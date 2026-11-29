/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import Foundation
import OSLog
import ShiftingSync

actor CompanionTransport {
  private let identities = DeviceIdentityStore(role: .mac)
  private var cloud: CloudKitConnection?
  private var pairing: HelperPairingSession?
  private var publishedPairingOffer: CloudDocument?
  private var pairingOfferAbsent = false
  private var currentScope: String?
  private var authorityRevision: Int64 = -1
  private var publishedGrants: [UUID: Data] = [:]
  private var publishedReceipts: [UUID: Data] = [:]
  private var inbox: RequestInbox?
  private var lastProjection: Data?
  private var publishedCheckpoint: SourceCheckpoint?
  private var publishedSource: SourceRevision? {
    publishedCheckpoint?.source
  }

  private var sourceViewCleanup: SourceViewCleanup?
  private var snapshotSource: SourceRevision?
  private var lastSnapshotAt = Date.distantPast
  private var lastPresenceAt = Date.distantPast
  /// Pending decisions whose alert record is saved; a decision drops out once it is answered or expires.
  private var alertedDecisions: Set<String> = []
  /// The snapshot new results and stops are compared with; nil after a start, so old news never alerts again.
  private var alertBaseline: SnapshotProjection?
  private var snapshotAbsent = false
  private var lastCleanupAt = Date.distantPast
  /// What the last status was made of, so it can go out again marked asleep as the Mac goes to sleep.
  private var lastPublished: (projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity, scope: String)?
  /// The status in iCloud says the Mac is asleep; the first sync after waking replaces it.
  private var publishedAsleep = false

  /// Marks the Mac's status asleep, so a phone says so rather than "offline" and keeps its answers until the Mac wakes. Best
  /// effort: a Mac that sleeps before the write finishes simply shows as offline.
  func goingToSleep() async {
    guard let last = lastPublished else { return }
    try? await publish(last.projection, source: last.source, name: last.name, identity: last.identity, scope: last.scope, cloud: connection(), sleeping: true)
  }

  private let link: LinkServer
  /// Receipts already sent over the link, so a receipt goes again only when it changes.
  private var linkedReceipts: [UUID: Data] = [:]
  /// When the phone made each request in flight, for the timing line its first receipt logs.
  private var requestMadeAt: [UUID: Date] = [:]
  /// Phones heard from since the last answer to Electron, which keeps when each phone last reached this Mac.
  private var reached: Set<UUID> = []
  private let timing = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Timing")

  init(onLinkInput: @escaping @Sendable () -> Void = {}) {
    link = LinkServer(onInput: onLinkInput)
  }

  func perform(_ request: HelperRequest) async -> HelperResponse {
    guard Bundle.main.object(forInfoDictionaryKey: "ShiftingCloudKitEnabled") as? String == "YES" else {
      return HelperResponse(id: request.id, status: .unavailable, message: "CloudKit is disabled in this build.")
    }
    if request.operation.isLink {
      return await performLink(request)
    }
    let cloud = connection()
    var response: HelperResponse
    do {
      switch request.operation {
      case .checkConnection:
        let defaults = UserDefaults.standard
        let probeID = defaults.string(forKey: "connectionProbeID").flatMap(UUID.init(uuidString:)) ?? UUID()
        defaults.set(probeID.uuidString, forKey: "connectionProbeID")
        let check = try await cloud.checkConnection(probeID: probeID)
        response = HelperResponse(status: .ok, check: HelperCheck(verifiedAt: check.verifiedAt, roundTripMilliseconds: check.roundTripMilliseconds))
      case let .identity(name):
        let scope = try await cloud.accountScope()
        let identity = try await identities.loadOrCreate().publicIdentity
        response = HelperResponse(status: .ok, identity: HelperIdentity(macID: identity.id,
                                                                        accountScope: scope, macName: name, macPublicKey: identity.publicKey))
      case let .createInvitation(state):
        let (identity, scope) = try await validate(state, cloud: cloud)
        guard state.enabled, let name = state.macName else { throw HelperError.invalidRequest }
        let created = try PairingInvitation.create(mac: identity.publicIdentity, name: name, accountScope: scope, now: milliseconds())
        let session = try HelperPairingSession(invitation: created, mac: identity, now: milliseconds())
        pairing = session
        response = HelperResponse(status: .ok, invitation: HelperInvitation(invitationID: created.invitationID,
                                                                            issuedAt: created.issuedAt, expiresAt: created.expiresAt, code: session.code))
      case let .synchronize(state, snapshot, source):
        let (identity, scope) = try await validate(state, cloud: cloud)
        response = try await synchronize(state, snapshot: snapshot, source: source, identity: identity, scope: scope, cloud: cloud)
      case let .publishSources(state, sources):
        let (identity, scope) = try await validate(state, cloud: cloud)
        guard state.enabled, state.grants.contains(where: { $0.status == .active }) else { throw HelperError.invalidRequest }
        try await publishSources(sources, identity: identity, scope: scope, cloud: cloud)
        response = HelperResponse(status: .ok, publishedSources: sources.pending.map {
          SourceAcknowledgement(deletionID: $0.deletionID, revision: $0.source.revision, issuedAt: $0.issuedAt, expiresAt: $0.expiresAt)
        })
      case let .publishReceipts(state, receipts):
        let (identity, scope) = try await validate(state, cloud: cloud)
        guard state.enabled, state.grants.contains(where: { $0.status == .active }) else { throw HelperError.invalidRequest }
        try await publishReceipts(receipts, state: state, identity: identity, scope: scope, cloud: cloud)
        response = HelperResponse(status: .ok, publishedReceipts: receipts.map {
          ReceiptAcknowledgement(requestID: $0.requestID, revision: $0.revision, expiresAt: $0.expiresAt, wireHash: $0.wireHash)
        })
      case let .publishReadResult(state, result):
        let (identity, scope) = try await validate(state, cloud: cloud)
        try await publishReadResult(result, state: state, identity: identity, scope: scope, cloud: cloud)
        response = HelperResponse(status: .ok)
      case let .cloudCheck(state):
        let (identity, scope) = try await validate(state, cloud: cloud)
        response = HelperResponse(status: .ok)
        // Off means off: with no active phone there is nothing to look for.
        if state.enabled, state.grants.contains(where: { $0.status == .active }) {
          response.changed = try await quickCheck(identity: identity, scope: scope, cloud: cloud)
        }
      case .linkInbox, .linkReceipts, .linkReadResult:
        throw HelperError.invalidRequest
      }
    } catch let error as CloudKitConnectionError {
      if error == .accountChanged {
        resetAccount()
      }
      response = HelperResponse(status: .error, message: error.errorDescription,
                                code: error == .accountChanged ? "accountChanged" : "cloudUnavailable")
    } catch let error as PairingError {
      response = HelperResponse(status: .error, message: error.errorDescription, code: "pairingInvalid")
    } catch HelperError.identityChanged {
      response = HelperResponse(status: .error, message: "This Mac's iPhone connection changed.", code: "identityChanged")
    } catch is HelperError {
      response = HelperResponse(status: .invalidRequest, message: "The companion request is invalid.")
    } catch {
      response = HelperResponse(status: .error, message: "Companion synchronization could not complete. Try again.")
    }
    response.id = request.id
    response.retryAfterSeconds = await cloud.retryAfterSeconds()
    return response
  }

  /// The link never waits for iCloud and never sets its cooldown; what it can't do waits for the next iCloud turn.
  private func performLink(_ request: HelperRequest) async -> HelperResponse {
    var response = HelperResponse(id: request.id, status: .ok)
    do {
      switch request.operation {
      case let .linkInbox(state):
        let (identity, scope) = try await validateLink(state)
        let drained = link.drain()
        // Electron takes as many as one iCloud turn returns, and asks again at once while more wait.
        response.moreChanges = drained.more
        response.requests = drained.requests.filter { signed in
          guard let request = try? verifyRequest(signed, state: state, identity: identity, scope: scope) else { return false }
          requestMadeAt[request.requestID] = requestMadeAt[request.requestID] ?? request.createdAt
          return true
        }
        response.readRequests = drained.interests.compactMap { signed in
          (try? verifyInterest(signed, state: state, identity: identity, scope: scope)).map { HelperReadRequest(request: signed, query: $0.query) }
        }
        presence(&response, authorized: true)
      case let .linkReceipts(state, receipts):
        let (identity, scope) = try await validateLink(state)
        for receipt in receipts {
          try checkReceipt(receipt, state: state, identity: identity, scope: scope)
          let payload = try receipt.encoded()
          if linkedReceipts[receipt.requestID] != payload,
             try link.send(.receipt(identity.sign(payload: payload, purpose: .remoteReceipt)), to: receipt.phoneID)
          {
            linkedReceipts[receipt.requestID] = payload
            logAnswer(receipt.requestID, by: "link")
          }
        }
        if linkedReceipts.count > 128 {
          let current = Set(receipts.map(\.requestID))
          linkedReceipts = linkedReceipts.filter { current.contains($0.key) }
        }
      case let .linkReadResult(state, result):
        let (identity, scope) = try await validateLink(state)
        guard result.source == publishedSource else { throw HelperError.invalidRequest }
        let interest = try verifyInterest(result.request, state: state, identity: identity, scope: scope)
        let projection = try projection(result, interest: interest)
        if try link.send(.projection(identity.sign(payload: projection.encoded(), purpose: .readProjection)), to: interest.phoneID) {
          logRead(interest, by: "link")
        }
      default:
        throw HelperError.invalidRequest
      }
    } catch HelperError.identityChanged {
      response = HelperResponse(id: request.id, status: .error, message: "This Mac's iPhone connection changed.", code: "identityChanged")
    } catch {
      response = HelperResponse(id: request.id, status: .invalidRequest, message: "The companion request is invalid.")
    }
    return response
  }

  /// Checked against the account the last iCloud turn confirmed; before one, the link has nothing to serve.
  private func validateLink(_ state: HelperState) async throws -> (DeviceIdentity, String) {
    guard let scope = currentScope else { throw HelperError.invalidRequest }
    let identity = try await identities.loadOrCreate()
    try state.validate(identity: identity.publicIdentity, scope: scope)
    guard state.revision >= authorityRevision else { throw HelperError.invalidRequest }
    authorityRevision = state.revision
    return (identity, scope)
  }

  private func connection() -> CloudKitConnection {
    if let cloud {
      return cloud
    }
    let created = CloudKitConnection()
    cloud = created
    return created
  }

  private func validate(_ state: HelperState, cloud: CloudKitConnection) async throws -> (DeviceIdentity, String) {
    let scope = try await cloud.accountScope()
    let identity = try await identities.loadOrCreate()
    try state.validate(identity: identity.publicIdentity, scope: scope)
    if let currentScope, currentScope != scope {
      throw CloudKitConnectionError.accountChanged
    }
    guard state.revision >= authorityRevision else { throw HelperError.invalidRequest }
    currentScope = scope
    authorityRevision = state.revision
    return (identity, scope)
  }

  private func synchronize(_ state: HelperState, snapshot: SnapshotProjection?, source: SourceRevision?, identity: DeviceIdentity,
                           scope: String, cloud: CloudKitConnection) async throws -> HelperResponse
  {
    let now = milliseconds()
    var maintenanceMessage: String?
    if state.enabled {
      do { try await cloud.ensureChangeSubscription(accountScope: scope, client: .mac) }
      catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
      catch {
        try Task.checkCancellation()
        maintenanceMessage = "Push updates are unavailable. Periodic sync remains enabled."
      }
    }
    for grant in state.grants where grant.expiresAt > now {
      try grant.checkReceipt(mac: identity.publicIdentity,
                             phone: DevicePublicIdentity(id: grant.phoneID, publicKey: grant.phonePublicKey), accountScope: scope, now: now)
      let payload = try grant.encoded()
      if publishedGrants[grant.grantID] != payload {
        let signed = try identity.sign(payload: payload, purpose: .pairingGrant)
        let document = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID),
                                         kind: .pairingGrant, macID: identity.id, expiresAt: date(grant.expiresAt), payload: signed.encoded())
        try await deferrable("Pairing status could not be published. It will retry.", to: &maintenanceMessage) {
          try await cloud.putDocument(document, accountScope: scope)
          // The signed acknowledgement replaces the short-lived claim after local approval.
          try await cloud.removeDocument(CloudDocument.key(.pairingClaim, id: grant.grantID), accountScope: scope)
          publishedGrants[grant.grantID] = payload
        }
      }
    }
    let currentGrantIDs = Set(state.grants.map(\.grantID))
    publishedGrants = publishedGrants.filter { currentGrantIDs.contains($0.key) }

    let authorized = state.enabled && state.grants.contains { $0.status == .active }
    if authorized {
      link.serve(LinkAuthority(mac: identity, grants: state.grants.filter { $0.status == .active && $0.expiresAt > now }))
    } else {
      // Off means off: nothing listens or advertises, and turning access off also drops the link's key.
      link.stop(removeIdentity: !state.enabled)
    }
    if authorized {
      if let snapshot, let source {
        guard source == publishedSource, let name = state.macName else { throw HelperError.invalidRequest }
        try await deferrable("Task status could not be published. It will retry.", to: &maintenanceMessage) {
          try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, cloud: cloud)
        }
        // After the snapshot, so the phone already has what its notification names when it is tapped.
        try await deferrable("An alert could not be sent to the iPhone. It will retry.", to: &maintenanceMessage) {
          try await raiseAlerts(snapshot, macID: identity.id, macName: name, scope: scope, cloud: cloud)
        }
        // About once a minute: an idle Mac syncs every minute, and a busy one every 20 seconds.
        if Date.now.timeIntervalSince(lastPresenceAt) >= 45 {
          try await deferrable("Task status could not be published. It will retry.", to: &maintenanceMessage) {
            try await cloud.markPresent(macID: identity.id, accountScope: scope)
            lastPresenceAt = .now
          }
        }
      } else {
        guard snapshot == nil, source == nil else { throw HelperError.invalidRequest }
      }
    } else {
      guard snapshot == nil, source == nil else { throw HelperError.invalidRequest }
      if !snapshotAbsent {
        try await deferrable("Task status could not be removed from iCloud. It will retry.", to: &maintenanceMessage) {
          try await cloud.removeDocument(CloudDocument.key(.macSnapshot, id: identity.id), accountScope: scope)
          snapshotAbsent = true
        }
      }
      lastProjection = nil
      lastPublished = nil
      lastSnapshotAt = .distantPast
    }

    if authorized, var cleanup = sourceViewCleanup, !cleanup.isComplete {
      do {
        try await cleanup.sweep(find: {
          try await cloud.documents(of: .readProjection, accountScope: scope)
        }, current: {
          guard let document = try await cloud.document(for: CloudDocument.key(.sourceCheckpoint, id: identity.id), accountScope: scope),
                document.kind == .sourceCheckpoint, document.macID == identity.id else { throw PairingError.invalidData }
          let value = try SignedPayload.decode(document.payload).verifiedSourceCheckpoint(mac: identity.publicIdentity, accountScope: scope,
                                                                                          now: Int64(Date.now.timeIntervalSince1970 * 1000))
          guard document.expiresAt == Date(timeIntervalSince1970: Double(value.expiresAt) / 1000) else { throw PairingError.invalidData }
          return value.source
        }, remove: { key, payload in
          try await cloud.removeDocument(key, accountScope: scope, matchingPayload: payload)
        })
        sourceViewCleanup = cleanup
      } catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
      catch {
        sourceViewCleanup = cleanup
        try Task.checkCancellation()
        maintenanceMessage = "Sync completed. Stale cloud data cleanup will retry."
      }
    }

    var claim: PairingClaim?
    try await deferrable("Pairing could not continue. It will retry.", to: &maintenanceMessage) {
      claim = try await synchronizePairing(state: state, scope: scope, identity: identity, cloud: cloud)
    }
    if pairing?.exhausted == true {
      maintenanceMessage = "Too many pairing attempts. Create a new six-digit code on this Mac."
    }
    if !state.enabled {
      var clearing = false
      try await deferrable("iPhone access is disabled. Cloud copies are still being cleared.", to: &maintenanceMessage) {
        clearing = try await cloud.cleanDisabledMacDocuments(macID: identity.id, accountScope: scope)
      }
      if clearing {
        maintenanceMessage = "iPhone access is disabled. Cloud copies are still being cleared."
      }
    }
    // A pass is a few queries, so a restart just runs one.
    if Date.now.timeIntervalSince(lastCleanupAt) >= 86400 {
      do {
        try await cloud.cleanExpiredDocuments(accountScope: scope)
        lastCleanupAt = .now
      } catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
      catch {
        try Task.checkCancellation()
        maintenanceMessage = "Sync completed. Stale cloud data cleanup will retry."
      }
    }
    let incoming = authorized ? try await incoming(state: state, identity: identity, scope: scope, cloud: cloud) : ([], [], false)
    var response = await HelperResponse(status: .ok, message: maintenanceMessage, claim: claim, contentBytes: cloud.contentBytes(accountScope: scope),
                                        requests: incoming.0, readRequests: incoming.1, moreChanges: incoming.2)
    presence(&response, authorized: authorized)
    return response
  }

  /// Which phones are on the link now, which were heard from, and whether macOS keeps the link off.
  private func presence(_ response: inout HelperResponse, authorized: Bool) {
    response.linkedPhones = authorized ? link.linkedPhones : []
    response.reachedPhones = authorized ? Array(reached) : []
    response.localNetworkDenied = authorized && link.isLocalNetworkDenied
    reached.removeAll()
  }

  /// Publishing can wait for the next sync; only an account change or cancellation stops delivery of phone requests.
  private func deferrable(_ note: String, to message: inout String?, _ work: () async throws -> Void) async throws {
    do { try await work() }
    catch let error as CloudKitConnectionError where error == .accountChanged { throw error }
    catch {
      try Task.checkCancellation()
      // The reason names the iCloud problem, never record names or contents.
      message = (error as? CloudKitConnectionError)?.errorDescription.map { "\(note) \($0)" } ?? note
    }
  }

  private func synchronizePairing(state: HelperState, scope: String, identity: DeviceIdentity, cloud: CloudKitConnection) async throws -> PairingClaim? {
    guard let pairing, state.enabled, state.invitation?.invitationID == pairing.invitation.invitationID,
          pairing.invitation.expiresAt > milliseconds(), state.pendingClaim == nil,
          !state.grants.contains(where: { $0.grantID == pairing.invitation.invitationID })
    else {
      pairing = nil
      try await removePairingOffer(macID: identity.id, scope: scope, cloud: cloud)
      return nil
    }
    // The offer is published only after the backend accepted this exact invitation.
    try await publishPairingOffer(pairing.offer, macID: identity.id, scope: scope, cloud: cloud)
    if let offerID = pairing.awaitingOfferID,
       let exchange = try await cloud.document(for: CloudDocument.key(.pairingExchange, id: offerID), accountScope: scope)
    {
      try pairing.receive(exchange, now: milliseconds())
    }
    try await publishPairingOffer(pairing.offer, macID: identity.id, scope: scope, cloud: cloud)
    if let response = pairing.pendingResponse {
      // A lost save reply retains these exact bytes; it does not process another PAKE peer.
      try await cloud.putDocument(response, accountScope: scope)
      try pairing.responsePublished(now: milliseconds())
    }
    try await publishPairingOffer(pairing.offer, macID: identity.id, scope: scope, cloud: cloud)
    guard pairing.acceptedPhone != nil,
          let document = try await cloud.document(for: CloudDocument.key(.pairingClaim, id: pairing.invitation.invitationID), accountScope: scope)
    else { return nil }
    guard document.kind == .pairingClaim, document.macID == identity.id else { throw PairingError.wrongDevice }
    let candidate = try PairingClaim.decode(document.payload)
    let payload = try pairing.verify(candidate, now: milliseconds())
    guard document.expiresAt == date(payload.expiresAt) else { throw PairingError.invalidData }
    return candidate
  }

  private func publishPairingOffer(_ offer: CloudDocument?, macID: UUID, scope: String, cloud: CloudKitConnection) async throws {
    guard let offer else {
      try await removePairingOffer(macID: macID, scope: scope, cloud: cloud)
      return
    }
    guard publishedPairingOffer != offer else { return }
    try await cloud.putDocument(offer, accountScope: scope)
    publishedPairingOffer = offer
    pairingOfferAbsent = false
  }

  private func removePairingOffer(macID: UUID, scope: String, cloud: CloudKitConnection) async throws {
    guard !pairingOfferAbsent else { return }
    try await cloud.removeDocument(CloudDocument.key(.pairingOffer, id: macID), accountScope: scope,
                                   matchingPayload: publishedPairingOffer?.payload)
    publishedPairingOffer = nil
    pairingOfferAbsent = true
  }

  private func publishSources(_ sources: HelperSources, identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws {
    let now = milliseconds()
    try sources.validate(mac: identity.publicIdentity, scope: scope, now: now)
    for marker in sources.pending {
      let signed = try identity.sign(payload: marker.encoded(), purpose: .sourceDeletion)
      let document = try CloudDocument(key: CloudDocument.key(.sourceDeletion, id: marker.deletionID), kind: .sourceDeletion,
                                       macID: identity.id, expiresAt: date(marker.expiresAt), payload: signed.encoded())
      try await cloud.putDocument(document, accountScope: scope)
    }
    guard let checkpoint = sources.checkpoint, publishedSource != checkpoint.source || publishedCheckpoint?.needsRenewal(at: now) != false else { return }
    let value = try SourceCheckpoint(macID: identity.id, accountScope: scope, source: checkpoint.source, recent: checkpoint.recent,
                                     publishedAt: now, expiresAt: now + SourceDeletion.retention)
    let signed = try identity.sign(payload: value.encoded(), purpose: .sourceCheckpoint)
    let document = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: identity.id), kind: .sourceCheckpoint,
                                     macID: identity.id, expiresAt: date(value.expiresAt), payload: signed.encoded())
    try await cloud.putDocument(document, accountScope: scope)
    publishedCheckpoint = value
    if sourceViewCleanup?.source != value.source {
      sourceViewCleanup = try SourceViewCleanup(source: value.source, mac: identity.publicIdentity, accountScope: scope)
    }
  }

  private func publishReceipts(_ receipts: [RequestReceipt], state: HelperState, identity: DeviceIdentity,
                               scope: String, cloud: CloudKitConnection) async throws
  {
    for receipt in receipts {
      try checkReceipt(receipt, state: state, identity: identity, scope: scope)
      let payload = try receipt.encoded()
      if publishedReceipts[receipt.requestID] == payload {
        continue
      }
      let signed = try identity.sign(payload: payload, purpose: .remoteReceipt)
      let document = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: receipt.requestID), kind: .remoteReceipt,
                                       macID: identity.id, expiresAt: date(receipt.expiresAt), retainWhileActive: receipt.protectedOutcome, payload: signed.encoded())
      try await cloud.putDocument(document, accountScope: scope)
      // Backend admission is durable and the cloud receipt is confirmed before the inbox copy is removed.
      let requestKey = CloudDocument.key(.remoteRequest, id: receipt.requestID)
      try await cloud.removeDocument(requestKey, accountScope: scope)
      if let inbox {
        try saveInbox(inbox.removing([requestKey]))
      }
      publishedReceipts[receipt.requestID] = payload
      logAnswer(receipt.requestID, by: "iCloud")
    }
    if publishedReceipts.count > 128 {
      let current = Set(receipts.map(\.requestID))
      publishedReceipts = publishedReceipts.filter { current.contains($0.key) }
    }
  }

  /// iCloud's change feed only, so a phone request or read that its held-back push didn't announce still starts a turn within
  /// seconds. The keys it finds wait in the inbox for that turn, as if the turn had fetched them.
  private func quickCheck(identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws -> Bool {
    var checkpoint = try inbox ?? InboxStore.load(scope: scope, macID: identity.id)
    let before = Set(checkpoint.pendingKeys())
    do {
      _ = try await checkpoint.refresh(fetch: { cursor, limit in
        try await cloud.documentChanges(since: cursor, limit: limit, accountScope: scope)
      }, save: { try InboxStore.save($0) })
    } catch {
      inbox = checkpoint
      throw error
    }
    inbox = checkpoint
    let changed = !Set(checkpoint.pendingKeys()).isSubset(of: before)
    timing.notice("Quick check, \(changed ? "new phone work" : "nothing new", privacy: .public)")
    return changed
  }

  private func checkReceipt(_ receipt: RequestReceipt, state: HelperState, identity: DeviceIdentity, scope: String) throws {
    guard receipt.macID == identity.id, receipt.accountScope == scope,
          state.grants.contains(where: { $0.status == .active && $0.grantID == receipt.grantID && $0.phoneID == receipt.phoneID })
    else { throw HelperError.invalidRequest }
    try receipt.checkCurrent(now: milliseconds())
  }

  private func incoming(state: HelperState, identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws -> ([SignedPayload], [HelperReadRequest], Bool) {
    var checkpoint = try inbox ?? InboxStore.load(scope: scope, macID: identity.id)
    let moreChanges: Bool
    do {
      moreChanges = try await checkpoint.refresh(fetch: { cursor, limit in
        try await cloud.documentChanges(since: cursor, limit: limit, accountScope: scope)
      }, save: { try InboxStore.save($0) })
    } catch {
      inbox = checkpoint
      throw error
    }
    inbox = checkpoint
    var requests: [SignedPayload] = []
    var reads: [HelperReadRequest] = []
    // A turn takes two requests. One skipped for that stays pending, and Electron runs the next turn at once rather than at the
    // next push or its 20-second check; one held back for another reason, such as a fast phone clock, waits as before.
    var skipped = false
    for key in checkpoint.candidateKeys() {
      if key.hasPrefix("request-"), requests.count == 2 {
        skipped = true
        continue
      }
      let found: CloudDocument?
      do { found = try await cloud.document(for: key, accountScope: scope) }
      catch {
        // A newer record version or a passing failure waits; a malformed record is dropped.
        if try !RequestInbox.keepsKey(after: error) {
          checkpoint = checkpoint.removing([key])
        }
        continue
      }
      guard let document = found else {
        checkpoint = checkpoint.removing([key])
        continue
      }
      do {
        guard document.macID == identity.id else { throw PairingError.wrongDevice }
        let signed = try SignedPayload.decode(document.payload)
        if document.kind == .readInterest {
          let interest = try verifyInterest(signed, state: state, identity: identity, scope: scope)
          guard try key == CloudDocument.key(.readInterest, id: interest.cacheID), document.expiresAt == date(interest.expiresAt) else {
            throw PairingError.invalidData
          }
          reads.append(HelperReadRequest(request: signed, query: interest.query))
          continue
        }
        guard document.kind == .remoteRequest else { throw PairingError.invalidData }
        let request = try verifyRequest(signed, state: state, identity: identity, scope: scope)
        requestMadeAt[request.requestID] = requestMadeAt[request.requestID] ?? request.createdAt
        guard key == CloudDocument.key(.remoteRequest, id: request.requestID), document.expiresAt == request.expiresAt else {
          throw PairingError.invalidData
        }
        requests.append(signed)
      } catch RequestError.notYetValid {
        // A slightly fast phone clock delays admission; it must not lose the queued request.
        continue
      } catch PairingError.notYetValid {
        continue
      } catch {
        // Invalid input never gains execution authority or stalls the bounded inbox.
        checkpoint = checkpoint.removing([key])
      }
    }
    try saveInbox(checkpoint)
    return (requests, reads, moreChanges && checkpoint.nextPageLimit() > 0 || skipped)
  }

  private func verifyRequest(_ signed: SignedPayload, state: HelperState, identity: DeviceIdentity, scope: String) throws -> RemoteRequest {
    let authorization = try RemoteRequestAuthorization.decode(signed.payload)
    guard let grant = state.grants.first(where: { $0.grantID == authorization.grantID && $0.status == .active }) else {
      throw PairingError.revoked
    }
    let request = try signed.verifiedRequest(grant: grant, accountScope: scope, destinationMacID: identity.id, now: .now)
    reached.insert(grant.phoneID)
    return request
  }

  private func verifyInterest(_ signed: SignedPayload, state: HelperState, identity: DeviceIdentity, scope: String) throws -> ReadInterest {
    guard state.enabled else { throw PairingError.revoked }
    let interest = try ReadInterest.decode(signed.payload)
    guard let grant = state.grants.first(where: { $0.grantID == interest.grantID && $0.status == .active }) else { throw PairingError.revoked }
    let verified = try signed.verifiedReadInterest(grant: grant, accountScope: scope, destinationMacID: identity.id, now: milliseconds())
    reached.insert(grant.phoneID)
    return verified
  }

  private func publishReadResult(_ result: HelperReadResult, state: HelperState, identity: DeviceIdentity,
                                 scope: String, cloud: CloudKitConnection) async throws
  {
    guard result.source == publishedSource else { throw HelperError.invalidRequest }
    let interest = try verifyInterest(result.request, state: state, identity: identity, scope: scope)
    let cacheID = try interest.cacheID
    let projection = try projection(result, interest: interest)
    let signed = try identity.sign(payload: projection.encoded(), purpose: .readProjection)
    let document = try CloudDocument(key: CloudDocument.key(.readProjection, id: cacheID), kind: .readProjection,
                                     macID: identity.id, expiresAt: date(projection.expiresAt), payload: signed.encoded())
    try await ReadAnswer.publish(document, accountScope: scope, via: cloud)
    logRead(interest, by: "iCloud")
    // After the save, from the inbox as it is then: answers publish side by side, and each takes its own read off.
    if let inbox {
      try saveInbox(inbox.removing([CloudDocument.key(.readInterest, id: cacheID)]))
    }
  }

  /// How long after the phone made a request its first receipt went out, by the link or iCloud: times only, never what it was.
  private func logAnswer(_ requestID: UUID, by path: String) {
    guard let made = requestMadeAt.removeValue(forKey: requestID) else { return }
    timing.notice("Answered a request by \(path, privacy: .public) \(Int(Date.now.timeIntervalSince(made) * 1000), privacy: .public) ms after the phone made it")
    if requestMadeAt.count > 128 {
      requestMadeAt.removeAll()
    }
  }

  private func logRead(_ interest: ReadInterest, by path: String) {
    let age = milliseconds() - interest.createdAt
    timing.notice("Answered a read by \(path, privacy: .public) \(age, privacy: .public) ms after the phone asked")
  }

  private func projection(_ result: HelperReadResult, interest: ReadInterest) throws -> ReadProjection {
    let message: String? = switch result.status {
    case .ok: nil
    case .unavailable: "This view is unavailable in its current Mac and repository scope."
    case .failed: "This view could not be refreshed. The last received data may still be available."
    }
    return try ReadProjection(source: result.source, interest: interest, generatedAt: milliseconds(), status: result.status, data: result.data, message: message)
  }

  private func saveInbox(_ checkpoint: RequestInbox) throws {
    try InboxStore.save(checkpoint)
    inbox = checkpoint
  }

  private func publish(_ projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity,
                       scope: String, cloud: CloudKitConnection, sleeping: Bool = false) async throws
  {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
    let data = try encoder.encode(projection)
    // Status changes wake the phone, so publish only real changes, renewing weekly before the 30-day expiry. A renamed Mac is one:
    // phones name it from this snapshot.
    guard sleeping || publishedAsleep || source != snapshotSource || data != lastProjection || name != lastPublished?.name
      || Date.now.timeIntervalSince(lastSnapshotAt) >= 7 * 86400 else { return }
    let defaults = UserDefaults.standard
    let key = "publishedAt.\(scope).\(identity.id.uuidString)"
    let previous = defaults.object(forKey: key) as? Int64 ?? 0
    let now = milliseconds()
    guard previous < Int64.max, previous <= now + 30000 else { throw PairingError.notYetValid }
    let publishedAt = max(now, previous + 1)
    let expiry = publishedAt + 30 * 86400 * 1000
    let snapshot = try MacSnapshot(source: source, macID: identity.id, accountScope: scope, macName: name,
                                   publishedAt: publishedAt, expiresAt: expiry, snapshot: projection, sleepingSince: sleeping ? publishedAt : nil)
    let signed = try identity.sign(payload: snapshot.encoded(), purpose: .macSnapshot)
    // Save the replay watermark before publishing; an interrupted write can safely leave a gap.
    defaults.set(publishedAt, forKey: key)
    guard defaults.synchronize() else { throw HelperError.invalidRequest }
    // A linked phone has it first; the iCloud copy below is the same signed bytes.
    link.broadcast(.snapshot(signed))
    let document = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: identity.id), kind: .macSnapshot,
                                     macID: identity.id, expiresAt: date(expiry), retainWhileActive: projection.tasks.contains {
                                       ["RUNNING", "WAITING", "BLOCKED"].contains($0.status.rawValue)
                                     } || projection.attention.contains { $0.status == .pending && ($0.deadline ?? 0) > now }, payload: signed.encoded())
    try await cloud.putDocument(document, accountScope: scope)
    snapshotAbsent = false
    lastProjection = data
    snapshotSource = source
    lastSnapshotAt = .now
    publishedAsleep = sleeping
    lastPublished = (projection, source, name, identity, scope)
  }

  private func raiseAlerts(_ projection: SnapshotProjection, macID: UUID, macName: String, scope: String, cloud: CloudKitConnection) async throws {
    let alerts = PhoneAlerts.alerts(in: projection, previous: alertBaseline, now: milliseconds())
    alertedDecisions.formIntersection(alerts.filter { $0.kind == .decision }.map(\.id))
    for alert in alerts where !alertedDecisions.contains(alert.id) {
      try await cloud.raiseAlert(alert, macID: macID, macName: macName, accountScope: scope)
      if alert.kind == .decision {
        alertedDecisions.insert(alert.id)
      }
    }
    // Only once every new result and stop is raised; a failed save tries them again with the next snapshot.
    alertBaseline = projection
  }

  private func resetAccount() {
    link.stop(removeIdentity: false)
    linkedReceipts.removeAll()
    pairing = nil
    publishedPairingOffer = nil
    pairingOfferAbsent = false
    currentScope = nil
    publishedCheckpoint = nil
    sourceViewCleanup = nil
    snapshotSource = nil
    authorityRevision = -1
    publishedGrants.removeAll()
    publishedReceipts.removeAll()
    inbox = nil
    lastProjection = nil
    lastPublished = nil
    lastSnapshotAt = .distantPast
    lastPresenceAt = .distantPast
    alertedDecisions.removeAll()
    alertBaseline = nil
    snapshotAbsent = false
    lastCleanupAt = .distantPast
  }

  private func milliseconds() -> Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }

  private func date(_ milliseconds: Int64) -> Date {
    Date(timeIntervalSince1970: Double(milliseconds) / 1000)
  }
}
