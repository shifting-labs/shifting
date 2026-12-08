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
import ShiftingRemote
import ShiftingSync

actor CompanionTransport {
  private let identities = DeviceIdentityStore(role: .mac)
  private var cloud: CloudKitConnection?
  private var pairing: HelperPairingSession?
  private var publishedPairingOffer: CloudDocument?
  private var pairingOfferAbsent = false
  private var currentScope: String?
  /// Known once a sync loaded this Mac's identity; until then any inbox's push counts as this Mac's.
  private var ownMacID: UUID?
  /// Paired phones whose app is open, by their session marks: when each mark ends and how many Macs that phone has.
  private var sessions: [UUID: (expiresAt: Date, macCount: Int)] = [:]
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

  /// Tells the server, then marks the Mac's status asleep, so a phone says so rather than "offline" and keeps its answers until
  /// the Mac wakes. Best effort: a Mac that sleeps before the write finishes simply shows as offline.
  func goingToSleep() async {
    server?.sleep()
    guard let last = lastPublished else { return }
    try? await publish(last.projection, source: last.source, name: last.name, identity: last.identity, scope: last.scope, cloud: connection(), sleeping: true)
  }

  /// The server connection closed for sleep opens again at once.
  func wokeUp() {
    server?.start()
  }

  private let link: LinkServer
  private let onInput: @Sendable () -> Void
  /// The server restarted and lost what waited for this Mac; Electron looks at iCloud, where phones keep it too.
  private let onServerLost: @Sendable () -> Void
  /// The Remote server path, while iPhone access is on and a server is set.
  private var server: ServerLink?
  /// iPhone access is on, so a server that is set runs; nil until an iCloud turn after the helper starts says which.
  private var serving: Bool?
  private var serverPeers: [ServerLink.Peer] = []
  private var serverSealingCreatedAt: Date?
  private var directPath = "link"
  /// Reads answered already, so the timing log tells a watched read's later answers from the first.
  private var answeredReads: Set<UUID> = []
  /// What iCloud tells this Mac's phones about its server; unknown until a turn after the helper starts.
  private var sharedServer = SharedServer.unknown
  /// The checks and memory every direct path to a phone shares.
  private var core = LinkCore()
  private let timing = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Timing")

  init(onLinkInput: @escaping @Sendable () -> Void = {}, onServerLost: @escaping @Sendable () -> Void = {}) {
    link = LinkServer(onInput: onLinkInput)
    onInput = onLinkInput
    self.onServerLost = onServerLost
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
      case let .publishStatus(state, snapshot, source):
        let (identity, scope) = try await validate(state, cloud: cloud)
        guard state.enabled, state.grants.contains(where: { $0.status == .active }), let name = state.macName, source == publishedSource else {
          throw HelperError.invalidRequest
        }
        try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, cloud: cloud)
        response = HelperResponse(status: .ok)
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
        try await CloudBudget.$priority.withValue(.urgent) {
          try await publishReceipts(receipts, state: state, identity: identity, scope: scope, cloud: cloud)
        }
        response = HelperResponse(status: .ok, publishedReceipts: receipts.map {
          ReceiptAcknowledgement(requestID: $0.requestID, revision: $0.revision, expiresAt: $0.expiresAt, wireHash: $0.wireHash)
        })
      case let .publishReadResult(state, result):
        let (identity, scope) = try await validate(state, cloud: cloud)
        try await CloudBudget.$priority.withValue(.status) {
          try await publishReadResult(result, state: state, identity: identity, scope: scope, cloud: cloud)
        }
        response = HelperResponse(status: .ok)
      case let .cloudCheck(state):
        let (identity, scope) = try await validate(state, cloud: cloud)
        response = HelperResponse(status: .ok)
        // Off means off: with no active phone there is nothing to look for.
        if state.enabled, state.grants.contains(where: { $0.status == .active }) {
          // The phone work it finds comes back in this answer, so a request needs no full sync to reach the Mac.
          let found = try await incoming(state: state, identity: identity, scope: scope, cloud: cloud)
          response.requests = found.0
          response.readRequests = found.1
          response.moreChanges = found.2
          response.changed = !found.0.isEmpty || !found.1.isEmpty
          response.sessions = sessions.count
          timing.notice("Quick check, \(response.changed == true ? "new phone work" : "nothing new", privacy: .public)")
          serveLink(state, identity: identity)
          await serveServer(state, identity: identity)
          var note: String?
          // A server this Mac just joined reaches its phones within a look, not at the next full sync; unchanged, it writes nothing.
          try await deferrable("Your iPhones could not be told about the Remote server. It will retry.", to: &note) {
            try await shareServer(ServerSettings.saved, identity: identity, scope: scope, cloud: cloud)
          }
          try await deferrable("Task status could not be published. It will retry.", to: &note) {
            try await markPresenceIfDue(identity: identity, scope: scope, cloud: cloud)
          }
          response.message = note
          presence(&response, authorized: true)
        }
      case .linkInbox, .linkReceipts, .linkReadResult, .linkStatus, .activityUpdates, .configureServer, .serverStatus, .serverRetry, .serverDecide:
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
        // The server's arrivals wait beside the link's, and pass the same checks.
        let byLink = link.drain()
        let byServer = server?.drain() ?? (requests: [], interests: [], more: false)
        let checked = core.inbox((byLink.requests + byServer.requests, byLink.interests + byServer.interests, byLink.more || byServer.more),
                                 state: state, identity: identity, scope: scope)
        core.watch(link.drainWatches() + (server?.drainWatches() ?? []), state: state, identity: identity, scope: scope)
        // Electron takes as many as one iCloud turn returns, and asks again at once while more wait.
        response.moreChanges = checked.more
        response.requests = checked.requests
        response.readRequests = checked.reads
        presence(&response, authorized: true)
      case let .linkReceipts(state, receipts):
        let (identity, scope) = try await validateLink(state)
        try core.sendReceipts(receipts, state: state, identity: identity, scope: scope, send: { direct($0, to: $1) },
                              answeredAfter: { logAnswer($0, by: directPath) })
      case let .linkStatus(state, snapshot, source):
        let (identity, scope) = try await validateLink(state)
        guard state.grants.contains(where: { $0.status == .active }), let name = state.macName, source == publishedSource else {
          throw HelperError.invalidRequest
        }
        try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, cloud: nil)
      case let .linkReadResult(state, result):
        let (identity, scope) = try await validateLink(state)
        if let interest = try core.sendReadResult(result, state: state, identity: identity, scope: scope, publishedSource: publishedSource,
                                                  send: { direct($0, to: $1) })
        {
          logRead(interest, by: directPath)
        }
      // An update for an activity no trusted phone follows now, or one the server can't take now, goes nowhere: the next one replaces it.
      case let .activityUpdates(state, updates):
        _ = try await validateLink(state)
        updates.forEach { server?.update(activity: $0) }
      case let .configureServer(host, fingerprint, setupCode, email, name):
        try await configureServer(host: host, fingerprint: fingerprint, setupCode: setupCode, email: email, name: name)
        response.server = serverStatus()
      case .serverStatus:
        response.server = serverStatus()
      case .serverRetry:
        server?.retryNow()
        response.server = serverStatus()
      case let .serverDecide(macID, choice):
        guard let choice = ServerFrame.Choice(rawValue: choice), server?.decide(macID, choice) == true else { throw HelperError.invalidRequest }
        response.server = serverStatus()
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
    ownMacID = identity.id
    authorityRevision = state.revision
    return (identity, scope)
  }

  private func synchronize(_ state: HelperState, snapshot: SnapshotProjection?, source: SourceRevision?, identity: DeviceIdentity,
                           scope: String, cloud: CloudKitConnection) async throws -> HelperResponse
  {
    let now = milliseconds()
    var maintenanceMessage: String?
    if state.enabled {
      do { try await CloudBudget.$priority.withValue(.background) { try await cloud.ensureChangeSubscription(accountScope: scope, client: .inbox(identity.id)) } }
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
          try await cloud.removeDocument(CloudDocument.key(.pairingClaim, id: grant.grantID), macID: identity.id, accountScope: scope)
          publishedGrants[grant.grantID] = payload
        }
      }
    }
    let currentGrantIDs = Set(state.grants.map(\.grantID))
    publishedGrants = publishedGrants.filter { currentGrantIDs.contains($0.key) }

    let authorized = state.enabled && state.grants.contains { $0.status == .active }
    if authorized {
      serveLink(state, identity: identity)
    } else {
      // Off means off: nothing listens or advertises, and turning access off also drops the link's key.
      link.stop(removeIdentity: !state.enabled)
    }
    if state.enabled {
      await serveServer(state, identity: identity)
    } else {
      serving = false
      stopServer()
    }
    if authorized {
      if let snapshot, let source {
        guard source == publishedSource, let name = state.macName else { throw HelperError.invalidRequest }
        try await deferrable("Task status could not be published. It will retry.", to: &maintenanceMessage) {
          try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, cloud: cloud)
        }
        try await deferrable("Task status could not be published. It will retry.", to: &maintenanceMessage) {
          try await markPresenceIfDue(identity: identity, scope: scope, cloud: cloud)
        }
      } else {
        guard snapshot == nil, source == nil else { throw HelperError.invalidRequest }
      }
    }
    // Phones need the server only while they may reach this Mac.
    try await deferrable("Your iPhones could not be told about the Remote server. It will retry.", to: &maintenanceMessage) {
      try await shareServer(authorized ? ServerSettings.saved : nil, identity: identity, scope: scope, cloud: cloud)
    }
    if !authorized {
      guard snapshot == nil, source == nil else { throw HelperError.invalidRequest }
      if !snapshotAbsent {
        try await deferrable("Task status could not be removed from iCloud. It will retry.", to: &maintenanceMessage) {
          try await cloud.removeDocument(CloudDocument.key(.macSnapshot, id: identity.id), macID: identity.id, accountScope: scope)
          snapshotAbsent = true
        }
      }
      lastProjection = nil
      lastPublished = nil
      lastSnapshotAt = .distantPast
    }

    if authorized, var cleanup = sourceViewCleanup, !cleanup.isComplete {
      do {
        try await CloudBudget.$priority.withValue(.background) { try await cleanup.sweep(find: {
          try await cloud.documents(of: .readProjection, macID: identity.id, accountScope: scope)
        }, current: {
          guard let document = try await cloud.document(for: CloudDocument.key(.sourceCheckpoint, id: identity.id), macID: identity.id, accountScope: scope),
                document.kind == .sourceCheckpoint, document.macID == identity.id else { throw PairingError.invalidData }
          let value = try SignedPayload.decode(document.payload).verifiedSourceCheckpoint(mac: identity.publicIdentity, accountScope: scope,
                                                                                          now: Int64(Date.now.timeIntervalSince1970 * 1000))
          guard document.expiresAt == Date(timeIntervalSince1970: Double(value.expiresAt) / 1000) else { throw PairingError.invalidData }
          return value.source
        }, remove: { key, payload in
          try await cloud.removeDocument(key, macID: identity.id, accountScope: scope, matchingPayload: payload)
        }) }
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
        clearing = try await CloudBudget.$priority.withValue(.background) {
          try await cloud.cleanDisabledMacDocuments(macID: identity.id, accountScope: scope)
        }
      }
      if clearing {
        maintenanceMessage = "iPhone access is disabled. Cloud copies are still being cleared."
      }
    }
    // A pass is a few queries, so a restart just runs one.
    if Date.now.timeIntervalSince(lastCleanupAt) >= 86400 {
      do {
        try await CloudBudget.$priority.withValue(.background) { try await cloud.cleanExpiredDocuments(accountScope: scope) }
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
    response.sessions = authorized ? sessions.count : nil
    presence(&response, authorized: authorized)
    return response
  }

  /// Whether a push is for this Mac: one for its own inbox. Every device of the account gets every zone's push.
  func isOwnInbox(_ client: CloudChangeClient) -> Bool {
    guard case let .inbox(mac) = client else { return false }
    return ownMacID.map { $0 == mac } ?? true
  }

  /// Which phones are on the link or the server now, which were heard from, and whether macOS keeps the link off.
  private func presence(_ response: inout HelperResponse, authorized: Bool) {
    response.linkedPhones = authorized ? link.linkedPhones : []
    response.serverPhones = authorized ? Array(server?.currentReach ?? []) : []
    response.watchedReads = authorized ? core.watches() : []
    response.activityFollows = authorized ? server?.currentFollows ?? [] : []
    let heard = core.takeReached()
    response.reachedPhones = authorized ? heard : []
    response.localNetworkDenied = authorized && link.isLocalNetworkDenied
  }

  /// Serves the link to the active grants; a listener that failed, as after a network change, starts again.
  private func serveLink(_ state: HelperState, identity: DeviceIdentity) {
    let now = milliseconds()
    link.serve(LinkAuthority(mac: identity, grants: state.grants.filter { $0.status == .active && $0.expiresAt > now }))
  }

  /// A frame for a phone goes by the link when the phone is on it, else by the server; `directPath` says which, for the timing log.
  private func direct(_ message: LinkMessage, to phone: UUID) -> Bool {
    if link.send(message, to: phone) {
      directPath = "link"
      return true
    }
    directPath = "server"
    return server?.send(message, to: phone) == true
  }

  /// Keeps the server path running while iPhone access is on, trusting the phones the active grants name; a weekly new sealing
  /// key goes to the server too.
  private func serveServer(_ state: HelperState, identity: DeviceIdentity) async {
    let now = milliseconds()
    serverPeers = Dictionary(grouping: state.grants.filter { $0.status == .active && $0.expiresAt > now }, by: \.phoneID).compactMap { phone, grants in
      grants.first.map { ServerLink.Peer(id: phone, publicKey: $0.phonePublicKey, grants: Set(grants.map(\.grantID)), expiresAt: grants.map(\.expiresAt).max() ?? $0.expiresAt) }
    }
    serving = true
    guard let settings = ServerSettings.saved, let keys = try? await identities.sealingKeys() else { return }
    if let server {
      if keys.first?.createdAt != serverSealingCreatedAt {
        server.update(sealing: keys)
      }
      serverSealingCreatedAt = keys.first?.createdAt
      server.trust(serverPeers)
    } else {
      startServer(settings, identity: identity, keys: keys)
    }
  }

  /// A new server, joined by setting up as its admin or by asking, or none: this Mac leaves the old one first. While iPhone
  /// access is off, the new one waits for it.
  private func configureServer(host: String?, fingerprint: String?, setupCode: String?, email: String?, name: String?) async throws {
    guard let host, let email, let name else {
      server?.leave()
      server = nil
      ServerSettings.saved = nil
      return
    }
    stopServer()
    let settings = ServerSettings(host: host, pin: fingerprint?.replacingOccurrences(of: "-", with: ""), email: email, name: name,
                                  join: setupCode.map { .setup(code: $0, email: email, name: name) } ?? .ask(email: email, name: name, again: true))
    ServerSettings.saved = settings
    if serving == true {
      try await startServer(settings, identity: identities.loadOrCreate(), keys: identities.sealingKeys())
    }
  }

  private func startServer(_ settings: ServerSettings, identity: DeviceIdentity, keys: [SealingKeyPair]) {
    let started = ServerLink(host: settings.host, identity: identity, isMac: true, sealing: keys, join: settings.join, pin: settings.pin,
                             onInput: onInput, onState: { [weak self] _ in Task { await self?.serverChanged() } },
                             // Electron learns a phone is on the server, and sends it each change while it is.
                             onReach: { [onInput] _ in onInput() },
                             onCaughtUp: {
                               [onServerLost] lost in if lost {
                                 onServerLost()
                               }
                             },
                             onAlertKinds: { SignedStore.save($0, as: SignedStore.alertKinds) },
                             // Electron reads the follows in its next link turn, so a new activity gets its first state at once.
                             onFollows: { [onInput] in
                               SignedStore.save($0, as: SignedStore.follows)
                               onInput()
                             })
    started.trust(serverPeers)
    started.restore(alertKinds: SignedStore.load(SignedStore.alertKinds))
    started.restore(follows: SignedStore.load(SignedStore.follows))
    started.start()
    server = started
    serverSealingCreatedAt = keys.first?.createdAt
  }

  /// Keeps the join and the pinned key as they stand, so a restart goes on from there.
  private func serverChanged() {
    guard let server, var settings = ServerSettings.saved, settings.host == server.host else { return }
    let before = settings
    settings.join = server.currentJoin
    settings.pin = server.currentPin
    if settings != before {
      ServerSettings.saved = settings
    }
  }

  /// Tells this Mac's phones its server once the server has let it in, renewing the note halfway through its life, and takes it back
  /// when the Mac leaves, is turned away, or has no phone to tell. A link that hasn't started yet changes nothing.
  private func shareServer(_ settings: ServerSettings?, identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws {
    let key = CloudDocument.key(.remoteServer, id: identity.id)
    var wanted = settings.flatMap { $0.join == nil ? $0 : nil }
    switch server?.currentState {
    case .answered, .wrongKey, .refused: wanted = nil
    case nil where wanted != nil: return
    default: break
    }
    let now = milliseconds()
    if let wanted {
      if case let .address(shared) = sharedServer, shared.host == wanted.host, shared.pin == wanted.pin,
         shared.expiresAt - now > ServerAddress.maximumLifetime / 2
      {
        return
      }
      let note = ServerAddress(macID: identity.id, host: wanted.host, pin: wanted.pin, issuedAt: now, expiresAt: now + ServerAddress.maximumLifetime)
      try await cloud.putDocument(CloudDocument(key: key, kind: .remoteServer, macID: identity.id, expiresAt: date(note.expiresAt),
                                                payload: note.signed(by: identity).encoded()), accountScope: scope)
      sharedServer = .address(note)
    } else if sharedServer != .none {
      try await cloud.removeDocument(key, macID: identity.id, accountScope: scope)
      sharedServer = .none
    }
  }

  /// Stops the server path; what it's set to stays, so it starts again with iPhone access.
  private func stopServer() {
    server?.stop()
    server = nil
  }

  private func serverStatus() -> HelperServerStatus? {
    guard let settings = ServerSettings.saved else { return nil }
    let fingerprint = settings.pin.map { "\($0.prefix(4))-\($0.dropFirst(4).prefix(4))" }
    let setup = if case .setup = settings.join {
      true
    } else {
      false
    }
    var status = HelperServerStatus(host: settings.host, fingerprint: fingerprint, email: settings.email, name: settings.name, setup: setup)
    switch server?.currentState ?? .stopped {
    // Just after the helper starts, it doesn't know yet whether iPhone access is on.
    case .stopped: status.state = serving == false ? "paused" : "connecting"
    case let .connecting(nextTry):
      status.state = "connecting"
      status.nextTryAt = nextTry.map { Int64($0.timeIntervalSince1970 * 1000) }
    case let .waiting(code, expiresAt):
      status.state = "waiting"
      status.requestCode = code
      status.expiresAt = expiresAt
    case let .connected(admin):
      status.state = "connected"
      status.admin = admin
      status.roster = admin ? server?.currentRoster : nil
    case let .answered(answer): status.state = answer.rawValue
    case .wrongKey: status.state = "wrongKey"
    case let .refused(code):
      status.state = "refused"
      status.closeCode = code
    }
    return status
  }

  /// About once a minute, from the inbox checks Electron runs every 5 to 20 seconds.
  private func markPresenceIfDue(identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws {
    guard Date.now.timeIntervalSince(lastPresenceAt) >= 45 else { return }
    try await CloudBudget.$priority.withValue(.marks) { try await cloud.markPresent(macID: identity.id, accountScope: scope) }
    lastPresenceAt = .now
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
       let exchange = try await cloud.document(for: CloudDocument.key(.pairingExchange, id: offerID), macID: identity.id, accountScope: scope)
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
          let document = try await cloud.document(for: CloudDocument.key(.pairingClaim, id: pairing.invitation.invitationID), macID: identity.id,
                                                  accountScope: scope)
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
    try await cloud.removeDocument(CloudDocument.key(.pairingOffer, id: macID), macID: macID, accountScope: scope,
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
    var changed: [(receipt: RequestReceipt, payload: Data, document: CloudDocument)] = []
    for receipt in receipts {
      try LinkCore.checkReceipt(receipt, state: state, identity: identity, scope: scope)
      let payload = try receipt.encoded()
      if publishedReceipts[receipt.requestID] == payload {
        continue
      }
      let signed = try identity.sign(payload: payload, purpose: .remoteReceipt)
      let document = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: receipt.requestID), kind: .remoteReceipt, macID: identity.id,
                                       expiresAt: date(receipt.expiresAt), retainWhileActive: receipt.protectedOutcome, payload: signed.encoded())
      changed.append((receipt, payload, document))
    }
    if !changed.isEmpty {
      // Backend admission is durable, so each request's inbox copy leaves in the same request that saves its receipt.
      let requestKeys = changed.map { CloudDocument.key(.remoteRequest, id: $0.receipt.requestID) }
      try await cloud.replaceDocuments(changed.map(\.document), removing: requestKeys, of: identity.id, accountScope: scope)
      if let inbox {
        try saveInbox(inbox.removing(requestKeys))
      }
      for item in changed {
        publishedReceipts[item.receipt.requestID] = item.payload
        if let milliseconds = core.answered(item.receipt.requestID) {
          logAnswer(milliseconds, by: "iCloud")
        }
      }
    }
    if publishedReceipts.count > 128 {
      let current = Set(receipts.map(\.requestID))
      publishedReceipts = publishedReceipts.filter { current.contains($0.key) }
    }
  }

  private func incoming(state: HelperState, identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws -> ([SignedPayload], [HelperReadRequest], Bool) {
    var checkpoint = try inbox ?? InboxStore.load(scope: scope, macID: identity.id)
    let moreChanges: Bool
    let arrived: [String: CloudDocument]
    let removed: Set<String>
    do {
      (moreChanges, arrived, removed) = try await checkpoint.refresh(fetch: { cursor, limit in
        try await cloud.documentChanges(in: .inbox(identity.id), since: cursor, limit: limit, accountScope: scope)
      }, save: { try InboxStore.save($0) })
    } catch {
      inbox = checkpoint
      throw error
    }
    inbox = checkpoint
    await noteSessions(arrived: arrived, removed: removed, state: state, cloud: cloud)
    var requests: [SignedPayload] = []
    var reads: [HelperReadRequest] = []
    // A check reads at most two requests' prompts. One skipped for that stays pending, and Electron checks again at once rather than
    // at its next look; one held back for another reason, such as a fast phone clock, waits as before.
    var skipped = false
    var selected: [String] = []
    for key in checkpoint.candidateKeys() {
      if key.hasPrefix("request-"), selected.count(where: { $0.hasPrefix("request-") }) == 2 {
        skipped = true
        continue
      }
      selected.append(key)
    }
    // The inbox read brought new work whole. What an earlier read left pending comes in one more request; a record that can't be
    // read fails that request, so then each is read on its own.
    var fetched: [String: Result<CloudDocument?, any Error>] = arrived.mapValues { .success($0) }
    let unread = selected.filter { arrived[$0] == nil }
    if !unread.isEmpty, let batch = try? await cloud.documents(for: unread, macID: identity.id, accountScope: scope) {
      for key in unread {
        fetched[key] = .success(batch[key])
      }
    } else {
      for key in unread {
        do { fetched[key] = try await .success(cloud.document(for: key, macID: identity.id, accountScope: scope)) }
        catch { fetched[key] = .failure(error) }
      }
    }
    for key in selected {
      let found: CloudDocument?
      switch fetched[key] {
      case let .success(document)?:
        found = document
      case let .failure(error)?:
        // A newer record version or a passing failure waits; a malformed record is dropped.
        if try !RequestInbox.keepsKey(after: error) {
          checkpoint = checkpoint.removing([key])
        }
        continue
      case nil:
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
          let interest = try core.verifyInterest(signed, state: state, identity: identity, scope: scope)
          guard try key == CloudDocument.key(.readInterest, id: interest.cacheID), document.expiresAt == date(interest.expiresAt) else {
            throw PairingError.invalidData
          }
          reads.append(HelperReadRequest(request: signed, query: interest.query))
          continue
        }
        guard document.kind == .remoteRequest else { throw PairingError.invalidData }
        let request = try core.verifyRequest(signed, state: state, identity: identity, scope: scope)
        core.noteMade(request)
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

  /// Which paired phones have their app open, from the session marks the inbox read brought or removed; and the share of the
  /// account's iCloud requests this Mac takes: equal among it, those phones, and the other Macs they're paired with.
  private func noteSessions(arrived: [String: CloudDocument], removed: Set<String>, state: HelperState, cloud: CloudKitConnection) async {
    for phone in removed.compactMap(SessionMark.phoneID(key:)) {
      sessions.removeValue(forKey: phone)
    }
    for document in arrived.values where document.kind == .sessionMark {
      guard let mark = try? SessionMark.read(document),
            state.grants.contains(where: { $0.status == .active && $0.phoneID == mark.phoneID }) else { continue }
      sessions[mark.phoneID] = (document.expiresAt, mark.macCount)
      core.noteReached(mark.phoneID)
    }
    sessions = sessions.filter { $0.value.expiresAt > .now }
    await cloud.share(devices: 1 + sessions.count + max(0, (sessions.values.map(\.macCount).max() ?? 1) - 1))
  }

  private func publishReadResult(_ result: HelperReadResult, state: HelperState, identity: DeviceIdentity,
                                 scope: String, cloud: CloudKitConnection) async throws
  {
    guard result.source == publishedSource else { throw HelperError.invalidRequest }
    let interest = try core.verifyInterest(result.request, state: state, identity: identity, scope: scope)
    let cacheID = try interest.cacheID
    let projection = try LinkCore.projection(result, interest: interest)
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
  private func logAnswer(_ milliseconds: Int, by path: String) {
    timing.notice("Answered a request by \(path, privacy: .public) \(milliseconds, privacy: .public) ms after the phone made it")
  }

  private func logRead(_ interest: ReadInterest, by path: String) {
    // A watched read goes again as it changes, long after the phone asked.
    guard answeredReads.insert(interest.requestID).inserted else {
      return timing.notice("Sent a watched read again by \(path, privacy: .public)")
    }
    // ponytail: forgets all once 256 are kept; a watched read answered before then logs once more as answered.
    if answeredReads.count > 256 {
      answeredReads = [interest.requestID]
    }
    let age = milliseconds() - interest.createdAt
    timing.notice("Answered a read by \(path, privacy: .public) \(age, privacy: .public) ms after the phone asked")
  }

  private func saveInbox(_ checkpoint: RequestInbox) throws {
    try InboxStore.save(checkpoint)
    inbox = checkpoint
  }

  /// A phone on the link or the server gets status first. With `cloud`, iCloud gets the same signed bytes and the alerts that name
  /// them in one request; without, only those phones do, for a change Electron holds back from iCloud for a few seconds.
  private func publish(_ projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity,
                       scope: String, cloud: CloudKitConnection?, sleeping: Bool = false) async throws
  {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
    let data = try encoder.encode(projection)
    if cloud == nil {
      guard data != core.linkedProjection, !link.linkedPhones.isEmpty || server?.currentReach.isEmpty == false else { return }
    } else {
      // Status changes wake the phone, so publish only real changes, renewing weekly before the 30-day expiry. A renamed Mac is one:
      // phones name it from this snapshot.
      guard sleeping || publishedAsleep || source != snapshotSource || data != lastProjection || name != lastPublished?.name
        || Date.now.timeIntervalSince(lastSnapshotAt) >= 7 * 86400 else { return }
    }
    let now = milliseconds()
    let (signed, expiry) = try LinkCore.signStatus(projection, source: source, name: name, identity: identity, scope: scope, sleeping: sleeping, now: now)
    // A phone on the link or the server has it first; the iCloud copy below is the same signed bytes.
    link.broadcast(.snapshot(signed))
    let linked = Set(link.linkedPhones)
    for phone in server?.currentReach.subtracting(linked) ?? [] {
      _ = server?.send(.snapshot(signed), to: phone)
    }
    core.linkedProjection = data
    guard let cloud else { return }
    let document = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: identity.id), kind: .macSnapshot,
                                     macID: identity.id, expiresAt: date(expiry), retainWhileActive: projection.tasks.contains {
                                       ["RUNNING", "WAITING", "BLOCKED"].contains($0.status.rawValue)
                                     } || projection.attention.contains { $0.status == .pending && ($0.deadline ?? 0) > now }, payload: signed.encoded())
    // A pending decision alerts once while it stays pending; new results and stops alert once against the last saved status.
    let alerts = PhoneAlerts.alerts(in: projection, previous: alertBaseline, now: now)
    let pending = Set(alerts.filter { $0.kind == .decision }.map(\.id))
    let raising = alerts.filter { !alertedDecisions.intersection(pending).contains($0.id) }
    // A phone on the server that wants an alert's kind gets it pushed; iCloud carries the rest, so each phone gets one banner.
    let forCloud = await push(raising, projection: projection, name: name, identity: identity, now: now)
    // One request, so a tapped alert always finds the status it names; a failed save leaves both for the next publish.
    // An alert is someone's news and never waits; status alone waits its turn.
    try await CloudBudget.$priority.withValue(raising.isEmpty ? .status : .urgent) {
      try await cloud.publishStatus(document, alerts: forCloud, macID: identity.id, macName: name, accountScope: scope)
    }
    alertedDecisions = alertedDecisions.intersection(pending).union(raising.filter { $0.kind == .decision }.map(\.id))
    alertBaseline = projection
    snapshotAbsent = false
    lastProjection = data
    snapshotSource = source
    lastSnapshotAt = .now
    publishedAsleep = sleeping
    lastPublished = (projection, source, name, identity, scope)
  }

  /// Pushes each new alert, sealed and signed, to each phone on the server that said it wants its kind, and waits for Apple's
  /// answers, at most 3 s: the alerts iCloud still carries.
  private func push(_ alerts: [PhoneAlerts.Alert], projection: SnapshotProjection, name: String, identity: DeviceIdentity,
                    now: Int64) async -> [PhoneAlerts.Alert]
  {
    guard let server, !alerts.isEmpty else { return alerts }
    let kinds = Dictionary(uniqueKeysWithValues: server.currentPeers.map { ($0, server.wantedKinds(of: $0)) })
    var pushes: [(key: PhoneAlerts.Pushed, message: LinkMessage, expiresAt: Int64)] = []
    for alert in alerts {
      for (phone, wanted) in kinds where wanted?.contains(alert.kind) == true {
        let note = MacAlert(macID: identity.id, phoneID: phone, alertID: alert.id, kind: alert.kind, label: alert.label, macName: name,
                            content: AlertContent.make(alertID: alert.id, snapshot: projection, now: now), expiresAt: alert.expiresAt)
        if let signed = try? note.signed(by: identity) {
          pushes.append((PhoneAlerts.Pushed(alertID: alert.id, phone: phone), .alert(signed), alert.expiresAt))
        }
      }
    }
    let pushed = await withTaskGroup(of: PhoneAlerts.Pushed?.self) { group in
      for push in pushes {
        group.addTask { await server.push(push.message, to: push.key.phone, expiresAt: push.expiresAt) ? push.key : nil }
      }
      return await group.reduce(into: Set<PhoneAlerts.Pushed>()) { all, next in
        if let next {
          all.insert(next)
        }
      }
    }
    return PhoneAlerts.forCloud(alerts, kinds: kinds, pushed: pushed)
  }

  private func resetAccount() {
    link.stop(removeIdentity: false)
    core.forgetReceipts()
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

/// The Remote server this Mac uses, in the helper's defaults so a restart keeps waiting: its address and the key it pins, who
/// asks, and the join still under way.
private struct ServerSettings: Codable, Equatable {
  var host: String
  /// The server's key hash in hex: the address's fingerprint at first, the whole hash once the server answered on it.
  var pin: String?
  var email: String
  var name: String
  /// The setup code or the ask, until the server welcomes this Mac.
  var join: ServerLink.Join?

  static var saved: ServerSettings? {
    get { UserDefaults.standard.data(forKey: "remoteServer").flatMap { try? JSONDecoder().decode(ServerSettings.self, from: $0) } }
    set { UserDefaults.standard.set(newValue.flatMap { try? JSONEncoder().encode($0) }, forKey: "remoteServer") }
  }
}

/// What iCloud tells a Mac's phones about its Remote server.
private enum SharedServer: Equatable {
  case unknown, none
  case address(ServerAddress)
}
