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
  private var core = LinkCore()
  private var authorityRevision: Int64 = -1
  /// The source the backend last checked out, which status and answers must name.
  private var publishedSource: SourceRevision?
  /// Receipts the server path took, by request, so each is acknowledged once it went.
  private var delivered: [UUID: Data] = [:]
  /// Which alerts each status raises.
  private var alerts = PhoneAlerts.Raiser()
  /// The six-digit code open now, its offer as the server has it, and the phone whose code matched.
  private var pairing: HelperPairingSession?
  private var offered: CloudDocument?
  private var pairingPhone: UUID?
  /// Grants given to their phones over the server, as they were signed.
  private var sentGrants: [UUID: Data] = [:]
  private let endpoint: URL?
  private lazy var server = ServerPath(endpoint: endpoint, load: { [settingsFile] in
    (try? Data(contentsOf: settingsFile)).flatMap { try? JSONDecoder().decode(ServerPath.Settings.self, from: $0) }
  }, save: { [settingsFile] in
    if let bytes = try? $0.map({ try JSONEncoder().encode($0) }) {
      try? SignedFiles.write(bytes, to: settingsFile)
    } else {
      try? FileManager.default.removeItem(at: settingsFile)
    }
  }, signed: signed, onInput: onInput, onServerLost: onServerLost, onChange: { [weak self] in Task { await self?.serverChanged() } })

  /// `endpoint`, when given, is where the server is reached, as inside Docker's network.
  init(folder: URL, endpoint: URL?, onInput: @escaping @Sendable () -> Void, onServerLost: @escaping @Sendable () -> Void) {
    self.endpoint = endpoint
    identities = DeviceIdentityFileStore(role: .mac, folder: folder.appendingPathComponent("keys", isDirectory: true))
    settingsFile = folder.appendingPathComponent("server.json")
    signed = SignedFiles(folder: folder)
    self.onInput = onInput
    self.onServerLost = onServerLost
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
        if state.enabled {
          await serve(state, identity: identity)
        } else {
          server.pause()
        }
        // As on a Mac, a pairing step that fails, as on a stranger's bad claim, waits for the next sync and fails nothing else.
        response.claim = (try? pair(state, identity: identity, scope: scope)) ?? nil
        sendGrants(state, identity: identity, scope: scope)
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
          await serve(state, identity: identity)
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
        // ponytail: a deleted source's marker reaches phones only through iCloud, so a host's phones keep its old views until they
        // expire; carry the markers on the server when a phone shows a host's deleted view.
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
      case let .configureServer(host, fingerprint, setupCode, email, name):
        server.configure(host: host, fingerprint: fingerprint, setupCode: setupCode, email: email, name: name)
        if server.serving == true, let settings = server.settings {
          try await server.start(settings, identity: identities.loadOrCreate(), keys: identities.sealingKeys())
        }
        response.server = server.status()
      case .serverStatus:
        response.server = server.status()
      case .serverRetry:
        server.link?.retryNow()
        response.server = server.status()
      case let .serverDecide(macID, choice):
        guard let choice = ServerFrame.Choice(rawValue: choice), server.link?.decide(macID, choice) == true else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .createInvitation(state):
        let (identity, scope) = try await validate(state)
        guard state.enabled, let name = state.macName else { throw HelperError.invalidRequest }
        let created = try PairingInvitation.create(mac: identity.publicIdentity, name: name, accountScope: scope, now: milliseconds())
        let session = try HelperPairingSession(invitation: created, mac: identity, now: milliseconds())
        pairing = session
        offered = nil
        pairingPhone = nil
        response.invitation = HelperInvitation(invitationID: created.invitationID, issuedAt: created.issuedAt, expiresAt: created.expiresAt, code: session.code)
      }
    } catch HelperError.identityChanged {
      response = HelperResponse(id: request.id, status: .error, message: "This host's phone connection changed.", code: "identityChanged")
    } catch {
      response = HelperResponse(id: request.id, status: .invalidRequest, message: "The companion request is invalid.")
    }
    return response
  }

  /// The code's turn, as each sync runs it while the code is open: the offer goes to the server, each phone's exchange gets its
  /// answer, and the claim of the phone whose code matched comes back for the backend, which waits for the owner's approval.
  private func pair(_ state: HelperState, identity: DeviceIdentity, scope _: String) throws -> PairingClaim? {
    let arrived = server.link?.drainPairing() ?? []
    guard let pairing, state.enabled, state.invitation?.invitationID == pairing.invitation.invitationID, pairing.invitation.expiresAt > milliseconds(),
          state.pendingClaim == nil, !state.grants.contains(where: { $0.grantID == pairing.invitation.invitationID })
    else {
      pairing = nil
      return nil
    }
    publishOffer()
    for (phone, frame) in arrived {
      guard let record = try? CloudDocument.pairing(frame) else { continue }
      switch record.kind {
      case .pairingExchange where pairing.acceptedPhone == nil:
        try pairing.receive(record, now: milliseconds())
        // A new offer, after a wrong code, is out before the phone hears no.
        publishOffer()
        if let response = pairing.pendingResponse, try server.link?.sendPairing(response.pairingFrame(), to: phone) == true {
          try pairing.responsePublished(now: milliseconds())
          if pairing.acceptedPhone != nil {
            pairingPhone = phone
          }
        }
      case .pairingClaim where phone == pairingPhone:
        guard record.key == CloudDocument.key(.pairingClaim, id: pairing.invitation.invitationID), record.macID == identity.id else { continue }
        let claim = try PairingClaim.decode(record.payload)
        let value = try pairing.verify(claim, now: milliseconds())
        guard record.expiresAt == Date(timeIntervalSince1970: Double(value.expiresAt) / 1000) else { continue }
        return claim
      default:
        continue
      }
    }
    if pairing.exhausted {
      self.pairing = nil
    }
    return nil
  }

  private func publishOffer() {
    guard let offer = pairing?.offer, offer != offered, let frame = try? offer.pairingFrame() else { return }
    server.link?.offer(frame, expiresAt: Int64((offer.expiresAt.timeIntervalSince1970 * 1000).rounded()))
    offered = offer
  }

  /// A grant the owner just approved goes to its phone, which is still pairing over the server and lets itself in with it.
  private func sendGrants(_ state: HelperState, identity: DeviceIdentity, scope _: String) {
    let now = milliseconds()
    for grant in state.grants where grant.status == .active && grant.expiresAt > now && grant.phoneID == pairingPhone {
      guard let payload = try? grant.encoded(), sentGrants[grant.grantID] != payload,
            let signed = try? identity.sign(payload: payload, purpose: .pairingGrant),
            let record = try? CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: identity.id,
                                            expiresAt: Date(timeIntervalSince1970: Double(grant.expiresAt) / 1000), payload: signed.encoded()),
            let frame = try? record.pairingFrame(), server.link?.sendPairing(frame, to: grant.phoneID) == true else { continue }
      sentGrants[grant.grantID] = payload
    }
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

  /// Keeps the server path running while phone access is on, trusting the phones the active grants name.
  private func serve(_ state: HelperState, identity: DeviceIdentity) async {
    server.trust(state.grants, now: milliseconds())
    guard server.settings != nil, let keys = try? await identities.sealingKeys() else { return }
    server.serve(identity: identity, keys: keys)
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
