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
import ShiftingRemote
import ShiftingSync

/// A task host's side of the Mac helper's protocol: the same requests, answered through the Remote server alone, since a host has
/// no iCloud and no Wi-Fi link. What a Mac saves in iCloud goes to the phones by the server here: status with its alerts, receipts
/// and answers. Its keys, its server settings and what phones signed live in one folder only its user reads.
actor HostTransport {
  private let identities: DeviceIdentityFileStore
  private let settingsFile: URL
  private let signed: SignedFiles
  private let onInput: @Sendable () -> Void
  private let onServerLost: @Sendable () -> Void
  private let onCalls: @Sendable () -> Void
  private var core = LinkCore()
  private var authorityRevision: Int64 = -1
  /// The source the backend last checked out, which status and answers must name.
  private var publishedSource: SourceRevision?
  /// Receipts the server path took, by request, so each is acknowledged once it went.
  private var delivered: [UUID: Data] = [:]
  /// Which alerts each status raises.
  private var alerts = PhoneAlerts.Raiser()
  /// The grant each phone was last handed, by its lease and the connection it came on.
  private var handedOut: [UUID: String] = [:]
  /// The status last sent, signed again for each phone as it connects: the server keeps what waits for a phone for a day at most,
  /// and a host has no iCloud to keep it.
  private var lastStatus: (projection: SnapshotProjection, source: SourceRevision, name: String)?
  private let endpoint: URL?
  private lazy var server = ServerPath(kind: .host, endpoint: endpoint, load: { [settingsFile] in
    (try? Data(contentsOf: settingsFile)).flatMap { try? JSONDecoder().decode(ServerPath.Settings.self, from: $0) }
  }, save: { [settingsFile] in
    if let bytes = try? $0.map({ try JSONEncoder().encode($0) }) {
      try? SignedFiles.write(bytes, to: settingsFile)
    } else {
      try? FileManager.default.removeItem(at: settingsFile)
    }
  }, signed: signed, onInput: onInput, onServerLost: onServerLost, onChange: { [weak self] in Task { await self?.serverChanged() } }, onCalls: onCalls)

  /// `endpoint`, when given, is where the server is reached, as inside Docker's network.
  init(folder: URL, endpoint: URL?, onInput: @escaping @Sendable () -> Void, onServerLost: @escaping @Sendable () -> Void,
       onCalls: @escaping @Sendable () -> Void)
  {
    self.endpoint = endpoint
    identities = DeviceIdentityFileStore(role: .mac, folder: folder.appendingPathComponent("keys", isDirectory: true))
    settingsFile = folder.appendingPathComponent("server.json")
    signed = SignedFiles(folder: folder)
    self.onInput = onInput
    self.onServerLost = onServerLost
    self.onCalls = onCalls
  }

  func perform(_ request: HelperRequest) async -> HelperResponse {
    var response = HelperResponse(id: request.id, status: .ok)
    do {
      switch request.operation {
      case .checkConnection:
        response.check = HelperCheck(verifiedAt: .now, roundTripMilliseconds: 0)
      case let .identity(name):
        let identity = try await identities.loadOrCreate().publicIdentity
        response.identity = HelperIdentity(macID: identity.id, accountScope: PairingAccount.scope(hostID: identity.id), macName: name,
                                           macPublicKey: identity.publicKey)
      case let .synchronize(state, snapshot, source):
        let (identity, scope) = try await validate(state)
        let authorized = Self.authorized(state)
        await serve(state.enabled ? state.grants : [], identity: identity)
        if authorized, let snapshot, let source {
          guard source == publishedSource, let name = state.macName else { throw HelperError.invalidRequest }
          try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, alerts: true)
        } else {
          guard snapshot == nil, source == nil else { throw HelperError.invalidRequest }
        }
        if !authorized {
          core.linkedProjection = nil
          alerts = PhoneAlerts.Raiser()
        }
        presence(&response, authorized: authorized)
      case let .cloudCheck(state):
        let (identity, _) = try await validate(state)
        if Self.authorized(state) {
          await serve(state.grants, identity: identity)
          response.changed = false
          presence(&response, authorized: true)
        }
      case let .publishStatus(state, snapshot, source):
        let (identity, scope) = try await validate(state)
        guard Self.authorized(state), let name = state.macName, source == publishedSource else { throw HelperError.invalidRequest }
        try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, alerts: true)
      case let .linkStatus(state, snapshot, source):
        let (identity, scope) = try await validate(state)
        guard Self.authorized(state), let name = state.macName, source == publishedSource else { throw HelperError.invalidRequest }
        try await publish(snapshot, source: source, name: name, identity: identity, scope: scope, alerts: false)
      case let .publishSources(state, sources):
        let (identity, scope) = try await validate(state)
        guard Self.authorized(state) else { throw HelperError.invalidRequest }
        try sources.validate(mac: identity.publicIdentity, scope: scope, now: milliseconds())
        // ponytail: a deleted source's marker reaches phones only through iCloud, so a host's phones drop everything they kept of
        // it when its status names a new source; carry the markers on the server if rebuilding a host's views costs too much.
        response.publishedSources = sources.pending.map {
          SourceAcknowledgement(deletionID: $0.deletionID, revision: $0.source.revision, issuedAt: $0.issuedAt, expiresAt: $0.expiresAt)
        }
        if let checkpoint = sources.checkpoint {
          publishedSource = checkpoint.source
        }
      case let .linkReceipts(state, receipts):
        let (identity, scope) = try await validate(state)
        _ = try send(receipts, state: state, identity: identity, scope: scope)
      case let .publishReceipts(state, receipts):
        let (identity, scope) = try await validate(state)
        guard Self.authorized(state) else { throw HelperError.invalidRequest }
        response.publishedReceipts = try send(receipts, state: state, identity: identity, scope: scope).map {
          ReceiptAcknowledgement(requestID: $0.requestID, revision: $0.revision, expiresAt: $0.expiresAt, wireHash: $0.wireHash)
        }
      case let .publishReadResult(state, result), let .linkReadResult(state, result):
        let (identity, scope) = try await validate(state)
        _ = try core.sendReadResult(result, state: state, identity: identity, scope: scope, publishedSource: publishedSource,
                                    send: { server.link?.send($0, to: $1) == true })
      case let .linkInbox(state):
        let (identity, scope) = try await validate(state)
        let checked = core.inbox(server.link?.drain() ?? (requests: [], interests: [], more: false), state: state, identity: identity, scope: scope)
        core.watch(server.link?.drainWatches() ?? [], state: state, identity: identity, scope: scope)
        response.moreChanges = checked.more
        response.requests = checked.requests
        response.readRequests = checked.reads
        presence(&response, authorized: true)
      // An update for an activity no trusted phone follows now, or one the server can't take now, goes nowhere: the next one replaces it.
      case let .activityUpdates(state, updates):
        _ = try await validate(state)
        updates.forEach { server.link?.update(activity: $0) }
      case let .configureServer(host, fingerprint, code, email, name):
        server.configure(host: host, fingerprint: fingerprint, code: code, email: email, name: name)
        if let settings = server.settings {
          try await server.start(settings, identity: identities.loadOrCreate(), keys: identities.sealingKeys())
        }
        response.server = server.status()
      // No invitation when the server turns the code away.
      case let .checkServerCode(host, fingerprint, code):
        do {
          response.serverInvitation = try await ServerPath.check(code: code, host: host, fingerprint: fingerprint, endpoint: server.endpoint)
        } catch {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Can’t reach \(host). Check the address, then try again.")
        }
      case .serverStatus:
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
      // None until the account's first device is known, so a host that hasn't joined revokes nothing.
      case .accountPhones:
        response.accountPhones = accountPhones()
      // Two full pieces fit one answer line.
      case .linkCalls:
        let drained = server.link?.drainCalls(bytes: 2 * BackendCall.maximumBodyBytes) ?? (calls: [], more: false)
        response.calls = drained.calls
        response.moreChanges = drained.more
      // Answered once the piece went, so the host part reads its backend no faster than the caller takes the answer.
      case let .linkAnswer(answer):
        let link = server.link
        let piece = try answer.answer(from: link?.deviceID ?? UUID())
        if await link?.send(answer: piece) != true {
          response = HelperResponse(id: request.id, status: .unavailable, message: "The computer that called can’t be reached now.")
        }
      // A phone pairs with a host through the server, not by an invitation an iCloud record carries; a host answers calls but
      // makes none; and it joins with its owner's code, never on a sign-in page.
      case .createInvitation, .callBackend, .backendAnswers, .serverConnectGitHub, .serverSignIn, .serverStartOver, .serverDeleteAccount, .serverChat, .chatInbox, .chatSend:
        throw HelperError.invalidRequest
      }
    } catch HelperError.identityChanged {
      response = HelperResponse(id: request.id, status: .error, message: "This host's phone connection changed.", code: "identityChanged")
    } catch {
      response = HelperResponse(id: request.id, status: .invalidRequest, message: "The companion request is invalid.")
    }
    return response
  }

  /// Checked against the host's own scope, which its grants carry.
  private func validate(_ state: HelperState) async throws -> (DeviceIdentity, String) {
    let identity = try await identities.loadOrCreate()
    let scope = PairingAccount.scope(hostID: identity.id)
    try state.validate(identity: identity.publicIdentity, scope: scope)
    guard state.revision >= authorityRevision else { throw HelperError.invalidRequest }
    authorityRevision = state.revision
    return (identity, scope)
  }

  private static func authorized(_ state: HelperState) -> Bool {
    state.enabled && state.grants.contains { $0.status == .active }
  }

  /// Keeps the server path running, trusting the phones the active grants name, and hands each its grant.
  private func serve(_ grants: [PairingGrant], identity: DeviceIdentity) async {
    server.trust(grants, now: milliseconds())
    guard server.settings != nil, let keys = try? await identities.sealingKeys() else { return }
    server.serve(identity: identity, keys: keys)
    handOut(grants, identity: identity)
  }

  /// The phones of this host's account, as its list says once checked back to the account's first device. The host's own notes don't
  /// count: they follow from this, so a phone its Macs took back leaves the host too.
  private func accountPhones() -> [HelperAccountPhone]? {
    guard let link = server.link, let root = link.currentRoot, let account = link.currentAccount else { return nil }
    let others = account.entries.filter { (try? PairingCodec.decode(ServerMember.self, from: $0.payload))?.macID != link.deviceID }
    return AccountList.verify(rootID: root.id, rootKey: root.publicKey, entries: others, now: milliseconds()).values
      .filter { $0.kind == .phone }.sorted { $0.id.uuidString < $1.id.uuidString }
      .map { HelperAccountPhone(phoneID: $0.id, phoneName: $0.name, phonePublicKey: $0.publicKey) }
  }

  /// Hands each phone its grant, signed, when it comes online and whenever the grant's lease renews: a phone of the account has no
  /// pairing to get one from. The phone checks it against its account's list before it trusts this host. The latest status follows,
  /// so the phone shows this host without waiting for its next change.
  private func handOut(_ grants: [PairingGrant], identity: DeviceIdentity) {
    guard let link = server.link else { return }
    let online = link.currentPresence.filter { $0.value.state == .connected }
    for grant in grants where grant.status == .active {
      guard let seen = online[grant.phoneID] else { continue }
      let handing = "\(grant.grantID) \(grant.issuedAt) \(seen.since)"
      guard handedOut[grant.phoneID] != handing, let payload = try? grant.encoded(),
            let signed = try? identity.sign(payload: payload, purpose: .pairingGrant),
            let document = try? HostGrant(grant: signed).document(), link.exchange(document, with: grant.phoneID) else { continue }
      handedOut[grant.phoneID] = handing
      if let status = lastStatus, status.source == publishedSource,
         let snapshot = try? LinkCore.signStatus(status.projection, source: status.source, name: status.name, identity: identity,
                                                 scope: grant.accountScope, sleeping: false, now: milliseconds()).signed
      {
        _ = link.send(.snapshot(snapshot), to: grant.phoneID)
      }
    }
  }

  private func serverChanged() {
    server.changed()
  }

  /// Sends each receipt that changed; the ones the server path took, now or before, come back for acknowledging.
  private func send(_ receipts: [RequestReceipt], state: HelperState, identity: DeviceIdentity, scope: String) throws -> [RequestReceipt] {
    var gone: [RequestReceipt] = []
    for receipt in receipts {
      let payload = try receipt.encoded()
      var took = false
      try core.sendReceipts([receipt], state: state, identity: identity, scope: scope, send: { message, phone in
        took = server.link?.send(message, to: phone) == true
        return took
      }, answeredAfter: { _ in })
      if took {
        delivered[receipt.requestID] = payload
      }
      if delivered[receipt.requestID] == payload {
        gone.append(receipt)
      }
    }
    if delivered.count > 256 {
      let current = Set(receipts.map(\.requestID))
      delivered = delivered.filter { current.contains($0.key) }
    }
    return gone
  }

  /// Status to every trusted phone: the server keeps the newest for one that's away. With `alerts`, the new alerts it raises are
  /// pushed through Apple, the only way they reach a closed phone, since a host has no iCloud.
  private func publish(_ projection: SnapshotProjection, source: SourceRevision, name: String, identity: DeviceIdentity, scope: String,
                       alerts: Bool) async throws
  {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
    let data = try encoder.encode(projection)
    guard alerts || data != core.linkedProjection else { return }
    let now = milliseconds()
    let (signed, _) = try LinkCore.signStatus(projection, source: source, name: name, identity: identity, scope: scope, sleeping: false, now: now)
    for phone in server.link?.currentPeers ?? [] {
      _ = server.link?.send(.snapshot(signed), to: phone)
    }
    core.linkedProjection = data
    lastStatus = (projection, source, name)
    guard alerts else { return }
    let (raising, raised) = self.alerts.raising(projection, now: now)
    _ = await ServerPath.push(raising, via: server.link, projection: projection, name: name, identity: identity, now: now)
    self.alerts = raised
  }

  /// Which phones are on the server now, and which were heard from. A host has no Wi-Fi link.
  private func presence(_ response: inout HelperResponse, authorized: Bool) {
    response.linkedPhones = []
    response.serverPhones = authorized ? Array(server.link?.currentReach ?? []) : []
    response.watchedReads = authorized ? core.watches() : []
    response.activityFollows = authorized ? server.link?.currentFollows ?? [] : []
    let heard = core.takeReached()
    response.reachedPhones = authorized ? heard : []
    response.localNetworkDenied = false
  }

  private func milliseconds() -> Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }
}
