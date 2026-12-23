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
  /// While the account's phones use its Cloud host: this Mac's active phones, which get status, receipts, read answers and source changes
  /// by the server, and nothing by iCloud but the pairing grants and the server note. Nil while they use iCloud. Set from each turn's state.
  private var serverFlowPhones: [UUID]?
  /// Whether the account has a Cloud host, as the server last said; kept while the server is away.
  private var accountHasHost = false
  /// What went by the server in flow 2 and isn't in iCloud yet: back in flow 1, iCloud gets it at once.
  private var statusOutOfCloud = false
  private var checkpointOutOfCloud = false
  private var publishedCheckpoint: SourceCheckpoint?
  private var publishedSource: SourceRevision? {
    publishedCheckpoint?.source
  }

  private var sourceViewCleanup: SourceViewCleanup?
  private var snapshotSource: SourceRevision?
  private var lastSnapshotAt = Date.distantPast
  private var lastPresenceAt = Date.distantPast
  /// Which alerts each saved status raises.
  private var alerts = PhoneAlerts.Raiser()
  private var snapshotAbsent = false
  private var lastCleanupAt = Date.distantPast
  /// What the last status was made of, so it can go out again marked asleep as the Mac goes to sleep.
  private var lastPublished: (projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity, scope: String)?
  /// The status in iCloud says the Mac is asleep; the first sync after waking replaces it.
  private var publishedAsleep = false

  /// Tells the server, then marks the Mac's status asleep, so a phone says so rather than "offline" and keeps its answers until
  /// the Mac wakes. Best effort: a Mac that sleeps before the write finishes simply shows as offline.
  func goingToSleep() async {
    server.link?.sleep()
    guard let last = lastPublished else { return }
    try? await publish(last.projection, source: last.source, name: last.name, identity: last.identity, scope: last.scope, cloud: connection(), sleeping: true)
  }

  /// The server connection closed for sleep opens again at once.
  func wokeUp() {
    server.link?.start()
  }

  private let link: LinkServer
  private let onInput: @Sendable () -> Void
  /// The answers to this Mac's backend calls wait for Electron, which carries them to the window that called.
  private let onCalls: @Sendable () -> Void
  /// The server restarted and lost what waited for this Mac; Electron looks at iCloud, where phones keep it too.
  private let onServerLost: @Sendable () -> Void
  /// Chat frames wait for Electron, which carries them to the window, or chat connected or dropped.
  private let onChat: @Sendable () -> Void
  /// The Remote server path, which runs while iPhone access or chat is on and a server is set; its settings stay in the helper's defaults.
  private lazy var server = ServerPath(load: {
    UserDefaults.standard.data(forKey: "remoteServer").flatMap { try? JSONDecoder().decode(ServerPath.Settings.self, from: $0) }
  }, save: {
    UserDefaults.standard.set($0.flatMap { try? JSONEncoder().encode($0) }, forKey: "remoteServer")
  }, signed: SignedFiles(folder: (try? companionFolder()) ?? FileManager.default.temporaryDirectory), onInput: onInput, onServerLost: onServerLost,
  onChange: { [weak self] in Task { await self?.serverChanged() } }, onCalls: onCalls, onChat: onChat)
  private var directPath = "link"
  /// Reads answered already, so the timing log tells a watched read's later answers from the first.
  private var answeredReads: Set<UUID> = []
  /// What iCloud tells this Mac's phones about its server; unknown until a turn after the helper starts.
  private var sharedServer = SharedServer.unknown
  /// The checks and memory every direct path to a phone shares.
  private var core = LinkCore()
  private let timing = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Timing")

  init(onLinkInput: @escaping @Sendable () -> Void = {}, onServerLost: @escaping @Sendable () -> Void = {}, onCalls: @escaping @Sendable () -> Void = {},
       onChat: @escaping @Sendable () -> Void = {})
  {
    link = LinkServer(onInput: onLinkInput)
    onInput = onLinkInput
    self.onServerLost = onServerLost
    self.onCalls = onCalls
    self.onChat = onChat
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
          await serveServer(state.grants, identity: identity)
          var note: String?
          // A server this Mac just joined reaches its phones within a look, not at the next full sync; unchanged, it writes nothing.
          try await deferrable("Your iPhones could not be told about the Remote server. It will retry.", to: &note) {
            try await shareServer(server.settings, flow: state.flow, identity: identity, scope: scope, cloud: cloud)
          }
          try await deferrable("Task status could not be published. It will retry.", to: &note) {
            try await markPresenceIfDue(identity: identity, scope: scope, cloud: cloud)
          }
          response.message = note
          presence(&response, authorized: true)
        }
      case .linkInbox, .linkReceipts, .linkReadResult, .linkStatus, .activityUpdates, .configureServer, .checkServerCode, .serverStatus, .serverRetry,
           .serverCompare, .serverConfirm, .serverDecide, .serverManage, .serverInviteCodes, .serverConnectGitHub, .serverSignIn, .serverStartOver, .serverDeleteAccount,
           .accountPhones, .linkCalls, .linkAnswer, .callBackend, .backendAnswers, .serverChat, .chatInbox, .chatSend:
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
    } catch is ServerAway {
      response = HelperResponse(status: .error, message: "Your server isn't reachable. Your iPhones get this Mac's updates when it's back.",
                                code: "serverAway")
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
        let byServer = server.link?.drain() ?? (requests: [], interests: [], more: false)
        let checked = core.inbox((byLink.requests + byServer.requests, byLink.interests + byServer.interests, byLink.more || byServer.more),
                                 state: state, identity: identity, scope: scope)
        core.watch(link.drainWatches() + (server.link?.drainWatches() ?? []), state: state, identity: identity, scope: scope)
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
        updates.forEach { server.link?.update(activity: $0) }
      case let .configureServer(host, fingerprint, code, email, name):
        try await configureServer(host: host, fingerprint: fingerprint, code: code, email: email, name: name)
        response.server = server.status()
      // No invitation when the server turns the code away.
      case let .checkServerCode(host, fingerprint, code):
        do {
          response.serverInvitation = try await ServerPath.check(code: code, host: host, fingerprint: fingerprint, endpoint: server.endpoint)
        } catch {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Can’t reach \(host). Check the address, then try again.")
        }
      case .serverStatus:
        // A helper that started again connects here, with iPhone access and chat off too.
        try await runServer()
        response.server = server.status()
      case .serverRetry:
        server.link?.retryNow()
        response.server = server.status()
      case let .serverCompare(deviceID):
        guard server.decide(deviceID, "compare") else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverConfirm(digits):
        guard server.confirm(digits: digits) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverDecide(deviceID, choice):
        guard server.decide(deviceID, choice) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverManage(action, email, github):
        guard server.manage(action, email: email, github: github) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverInviteCodes(action, count, code):
        guard server.inviteCodes(action, count: count, code: code) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverConnectGitHub(code, secret):
        if let answer = await server.link?.connectGitHub(code: code, secret: secret) {
          response.gitHub = answer
          response.server = server.status()
        } else {
          response = HelperResponse(id: request.id, status: .unavailable, message: "GitHub isn’t connected: the server didn’t answer. Try again.")
        }
      case .serverSignIn:
        response.signInKey = try await ServerLink.signInKey(of: identities.loadOrCreate().publicIdentity.publicKey)
      case .serverStartOver:
        if await server.link?.startOver() == true {
          response.server = server.status()
        } else {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Your account wasn’t started over: the server didn’t answer. Try again.")
        }
      // Nothing here changes until the server says the account is gone, so a person can try again.
      case .serverDeleteAccount:
        if await server.link?.deleteAccount() == true {
          try await configureServer(host: nil, fingerprint: nil, code: nil, email: nil, name: nil)
          response.server = server.status()
        } else {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Your account wasn’t deleted: the server didn’t answer. Try again.")
        }
      // Answered once the piece went, so Electron reads a window's request no faster than the host takes it.
      case let .callBackend(call):
        let link = server.link
        let piece = try call.call(from: link?.deviceID ?? UUID())
        if await link?.send(call: piece) != true {
          response = HelperResponse(id: request.id, status: .unavailable, message: "The Cloud host can’t be reached now.")
        }
      // Two full pieces fit one answer line.
      case .backendAnswers:
        let drained = server.link?.drainAnswers(bytes: 2 * BackendAnswer.maximumBodyBytes) ?? (answers: [], more: false)
        response.answers = drained.answers
        response.moreChanges = drained.more
        response.computersOnline = Array(server.link?.currentOnline ?? [])
      case let .serverChat(on):
        server.configure(chat: on)
        response.server = server.status()
      case .chatInbox:
        try await runServer()
        let drained = server.drainChat()
        response.chat = drained.chat
        response.moreChanges = drained.more
      case let .chatSend(frame):
        if server.link?.send(chat: frame) != true {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Chat isn’t connected now.")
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
    ownMacID = identity.id
    authorityRevision = state.revision
    follow(state)
    return (identity, scope)
  }

  /// Flow 2, when the account's newest choice is the server and the account has a Cloud host. While the server is down, what would go
  /// waits rather than go to iCloud, until someone chooses iCloud.
  private func follow(_ state: HelperState) {
    if let account = server.link?.currentAccount {
      accountHasHost = account.devices.contains { $0.kind == .host }
    }
    serverFlowPhones = state.flow?.server == true && accountHasHost ? state.grants.filter { $0.status == .active }.map(\.phoneID) : nil
  }

  private func synchronize(_ state: HelperState, snapshot: SnapshotProjection?, source: SourceRevision?, identity: DeviceIdentity,
                           scope: String, cloud: CloudKitConnection) async throws -> HelperResponse
  {
    let now = milliseconds()
    var maintenanceMessage: String?
    // First, as iCloud may be slow or refuse: the server cuts off a phone that was just removed.
    await serveServer(state.enabled ? state.grants : [], identity: identity)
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
      try await shareServer(authorized ? server.settings : nil, flow: state.flow, identity: identity, scope: scope, cloud: cloud)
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
    response.serverPhones = authorized ? Array(server.link?.currentReach ?? []) : []
    response.removedPhones = authorized ? server.link?.removedPhones ?? [] : []
    response.watchedReads = authorized ? core.watches() : []
    response.activityFollows = authorized ? server.link?.currentFollows ?? [] : []
    let heard = core.takeReached()
    response.reachedPhones = authorized ? heard : []
    response.localNetworkDenied = authorized && link.isLocalNetworkDenied
  }

  /// Serves the link to the active grants; a listener that failed, as after a network change, starts again.
  private func serveLink(_ state: HelperState, identity: DeviceIdentity) {
    let now = milliseconds()
    link.serve(LinkAuthority(mac: identity, grants: state.grants.filter { $0.status == .active && $0.expiresAt > now }))
  }

  /// In flow 2, a frame for a phone by the link, else the server, which keeps it while the phone is away. Throws only while the server
  /// is down, so it waits here; a phone the server doesn't know has no way but iCloud and gets nothing.
  private func serverFlow(_ message: LinkMessage, to phone: UUID) throws {
    guard !direct(message, to: phone) else { return }
    if case .connected = server.link?.currentState, server.link?.currentPeers.contains(phone) == false {
      return
    }
    throw ServerAway()
  }

  /// A frame for a phone goes by the link when the phone is on it, else by the server; `directPath` says which, for the timing log.
  private func direct(_ message: LinkMessage, to phone: UUID) -> Bool {
    if link.send(message, to: phone) {
      directPath = "link"
      return true
    }
    directPath = "server"
    return server.link?.send(message, to: phone) == true
  }

  /// Keeps the server path running once a server is set, trusting the phones the active grants name; a weekly new sealing key goes
  /// to the server too.
  private func serveServer(_ grants: [PairingGrant], identity: DeviceIdentity) async {
    server.trust(grants, now: milliseconds())
    guard server.settings != nil, let keys = try? await identities.sealingKeys() else { return }
    server.serve(identity: identity, keys: keys)
  }

  /// Keeps the join and the pinned key as they stand, so a restart goes on from there.
  private func serverChanged() {
    server.changed()
  }

  /// A new server, joined with a code or by asking to join a person's account, or none: this Mac leaves the old one first.
  private func configureServer(host: String?, fingerprint: String?, code: String?, email: String?, name: String?) async throws {
    server.configure(host: host, fingerprint: fingerprint, code: code, email: email, name: name)
    try await runServer()
  }

  /// Starts a server that is set and not running yet.
  private func runServer() async throws {
    guard server.link == nil, server.settings != nil else { return }
    let identity = try await identities.loadOrCreate()
    let keys = try await identities.sealingKeys()
    // Another request may have started it, or left it, by the time the Keychain answered.
    guard server.link == nil, let settings = server.settings else { return }
    server.start(settings, identity: identity, keys: keys)
  }

  /// Tells this Mac's phones its server once the server has let it in, with the account's newest choice of flow, renewing the note
  /// halfway through its life or when the choice changes, and takes it back when the Mac leaves, is turned away, or has no phone to
  /// tell. A link that hasn't started yet changes nothing.
  private func shareServer(_ settings: ServerPath.Settings?, flow: AccountFlow?, identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws {
    let key = CloudDocument.key(.remoteServer, id: identity.id)
    var wanted = settings.flatMap { $0.join == nil ? $0 : nil }
    switch server.link?.currentState {
    case .answered, .wrongKey, .refused: wanted = nil
    case nil where wanted != nil: return
    default: break
    }
    let now = milliseconds()
    if let wanted {
      if case let .address(shared) = sharedServer, shared.host == wanted.host, shared.pin == wanted.pin, shared.root == wanted.root, shared.flow == flow,
         shared.expiresAt - now > ServerAddress.maximumLifetime / 2
      {
        return
      }
      let note = ServerAddress(macID: identity.id, host: wanted.host, pin: wanted.pin, root: wanted.root, flow: flow, issuedAt: now,
                               expiresAt: now + ServerAddress.maximumLifetime)
      try await cloud.putDocument(CloudDocument(key: key, kind: .remoteServer, macID: identity.id, expiresAt: date(note.expiresAt),
                                                payload: note.signed(by: identity).encoded()), accountScope: scope)
      sharedServer = .address(note)
    } else if sharedServer != .none {
      try await cloud.removeDocument(key, macID: identity.id, accountScope: scope)
      sharedServer = .none
    }
  }

  /// About once a minute, from the inbox checks Electron runs every 5 to 20 seconds.
  private func markPresenceIfDue(identity: DeviceIdentity, scope: String, cloud: CloudKitConnection) async throws {
    // In flow 2 the server says where this Mac is.
    guard serverFlowPhones == nil, Date.now.timeIntervalSince(lastPresenceAt) >= 45 else { return }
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
    // In flow 2 a phone takes the source from the status itself, as from a Cloud host's, and drops what it kept when it changes.
    let byServer = serverFlowPhones != nil
    for marker in sources.pending where !byServer {
      let signed = try identity.sign(payload: marker.encoded(), purpose: .sourceDeletion)
      let document = try CloudDocument(key: CloudDocument.key(.sourceDeletion, id: marker.deletionID), kind: .sourceDeletion,
                                       macID: identity.id, expiresAt: date(marker.expiresAt), payload: signed.encoded())
      try await cloud.putDocument(document, accountScope: scope)
    }
    guard let checkpoint = sources.checkpoint, publishedSource != checkpoint.source || publishedCheckpoint?.needsRenewal(at: now) != false
      || !byServer && checkpointOutOfCloud else { return }
    let value = try SourceCheckpoint(macID: identity.id, accountScope: scope, source: checkpoint.source, recent: checkpoint.recent,
                                     publishedAt: now, expiresAt: now + SourceDeletion.retention)
    if byServer {
      publishedCheckpoint = value
      checkpointOutOfCloud = true
      return
    }
    let signed = try identity.sign(payload: value.encoded(), purpose: .sourceCheckpoint)
    let document = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: identity.id), kind: .sourceCheckpoint,
                                     macID: identity.id, expiresAt: date(value.expiresAt), payload: signed.encoded())
    try await cloud.putDocument(document, accountScope: scope)
    publishedCheckpoint = value
    checkpointOutOfCloud = false
    if sourceViewCleanup?.source != value.source {
      sourceViewCleanup = try SourceViewCleanup(source: value.source, mac: identity.publicIdentity, accountScope: scope)
    }
  }

  private func publishReceipts(_ receipts: [RequestReceipt], state: HelperState, identity: DeviceIdentity,
                               scope: String, cloud: CloudKitConnection) async throws
  {
    if serverFlowPhones != nil {
      // Flow 2: by the link or the server, which keeps a receipt for a phone that's away; with the server down it waits here.
      for receipt in receipts {
        try LinkCore.checkReceipt(receipt, state: state, identity: identity, scope: scope)
        let payload = try receipt.encoded()
        guard publishedReceipts[receipt.requestID] != payload else { continue }
        try serverFlow(.receipt(identity.sign(payload: payload, purpose: .remoteReceipt)), to: receipt.phoneID)
        publishedReceipts[receipt.requestID] = payload
        if let milliseconds = core.answered(receipt.requestID) {
          logAnswer(milliseconds, by: directPath)
        }
      }
      return
    }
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
    if serverFlowPhones != nil {
      // Flow 2: by the link or the server, never iCloud.
      try serverFlow(.projection(signed), to: interest.phoneID)
      logRead(interest, by: directPath)
    } else {
      let document = try CloudDocument(key: CloudDocument.key(.readProjection, id: cacheID), kind: .readProjection,
                                       macID: identity.id, expiresAt: date(projection.expiresAt), payload: signed.encoded())
      try await ReadAnswer.publish(document, accountScope: scope, via: cloud)
      logRead(interest, by: "iCloud")
    }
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
      guard data != core.linkedProjection, !link.linkedPhones.isEmpty || server.link?.currentReach.isEmpty == false else { return }
    } else {
      // Status changes wake the phone, so publish only real changes, renewing weekly before the 30-day expiry. A renamed Mac is one:
      // phones name it from this snapshot.
      guard sleeping || publishedAsleep || source != snapshotSource || data != lastProjection || name != lastPublished?.name
        || Date.now.timeIntervalSince(lastSnapshotAt) >= 7 * 86400 || statusOutOfCloud && serverFlowPhones == nil else { return }
    }
    let now = milliseconds()
    let (signed, expiry) = try LinkCore.signStatus(projection, source: source, name: name, identity: identity, scope: scope, sleeping: sleeping, now: now)
    // A phone on the link or the server has it first; the iCloud copy below is the same signed bytes. In flow 2 every phone gets it by
    // the server, which keeps it for one that's away, and iCloud gets none.
    link.broadcast(.snapshot(signed))
    let linked = Set(link.linkedPhones)
    var away = false
    if let phones = serverFlowPhones {
      for phone in phones where !linked.contains(phone) && (try? serverFlow(.snapshot(signed), to: phone)) == nil {
        away = true
      }
    } else {
      for phone in server.link?.currentReach.subtracting(linked) ?? [] {
        _ = server.link?.send(.snapshot(signed), to: phone)
      }
    }
    core.linkedProjection = data
    guard let cloud else { return }
    if away {
      throw ServerAway()
    }
    let document = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: identity.id), kind: .macSnapshot,
                                     macID: identity.id, expiresAt: date(expiry), retainWhileActive: projection.tasks.contains {
                                       ["RUNNING", "WAITING", "BLOCKED"].contains($0.status.rawValue)
                                     } || projection.attention.contains { $0.status == .pending && ($0.deadline ?? 0) > now }, payload: signed.encoded())
    // A pending decision or a ringing reminder alerts once while it stays; new results and stops alert once against the last saved status.
    let (raising, raised) = alerts.raising(projection, now: now)
    // A phone on the server that wants an alert's kind gets it pushed; iCloud carries the rest, so each phone gets one banner.
    let forCloud = await ServerPath.push(raising, via: server.link, projection: projection, name: name, identity: identity, now: now)
    if serverFlowPhones == nil {
      // One request, so a tapped alert always finds the status it names; a failed save leaves both for the next publish.
      // An alert is someone's news and never waits; status alone waits its turn.
      try await CloudBudget.$priority.withValue(raising.isEmpty ? .status : .urgent) {
        try await cloud.publishStatus(document, alerts: forCloud, macID: identity.id, macName: name, accountScope: scope)
      }
    }
    // In flow 2 an alert goes only as the server's push; a phone that takes none sees it in the status.
    statusOutOfCloud = serverFlowPhones != nil
    alerts = raised
    snapshotAbsent = false
    lastProjection = data
    snapshotSource = source
    lastSnapshotAt = .now
    publishedAsleep = sleeping
    lastPublished = (projection, source, name, identity, scope)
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
    alerts = PhoneAlerts.Raiser()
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

/// What iCloud tells a Mac's phones about its Remote server.
/// In flow 2, something for a phone that neither the link nor the server took: it waits for the next turn, never for iCloud.
private struct ServerAway: Error {}

private enum SharedServer: Equatable {
  case unknown, none
  case address(ServerAddress)
}
