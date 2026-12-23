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
import CryptoKit
import Foundation
import os
@testable import Shifting
import ShiftingRemote
import ShiftingSync
import Testing

/// The server's side of the phone's connection, scripted by the test.
final class ScriptedServer: ServerSocket, @unchecked Sendable {
  private let lock = NSLock()
  private var waiting: (@Sendable (Result<String, any Error>) -> Void)?
  private var queued: [Result<String, any Error>] = []
  private var written: [String] = []

  var sent: [ServerFrame] {
    lines.compactMap { try? JSONDecoder().decode(ServerFrame.self, from: Data($0.utf8)) }
  }

  /// Every frame as the phone wrote it, chat's too.
  var lines: [String] {
    lock.withLock { written }
  }

  var closeCode: Int? {
    nil
  }

  var serverKey: String? {
    nil
  }

  func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void) {
    lock.withLock { written.append(text) }
    completion(nil)
  }

  func receive(_ completion: @escaping @Sendable (Result<String, any Error>) -> Void) {
    let ready: Result<String, any Error>? = lock.withLock {
      if queued.isEmpty {
        waiting = completion
        return nil
      }
      return queued.removeFirst()
    }
    ready.map(completion)
  }

  func ping(_ completion: @escaping @Sendable ((any Error)?) -> Void) {
    completion(nil)
  }

  func close() {}

  func deliver(_ frame: ServerFrame) throws {
    try deliver(String(decoding: JSONEncoder().encode(frame), as: UTF8.self))
  }

  func deliver(_ text: String) {
    let receiver: (@Sendable (Result<String, any Error>) -> Void)? = lock.withLock {
      guard let receiver = waiting else {
        queued.append(.success(text))
        return nil
      }
      waiting = nil
      return receiver
    }
    receiver?(.success(text))
  }
}

final class Servers: @unchecked Sendable {
  private let lock = NSLock()
  private var made: [ScriptedServer] = []

  var all: [ScriptedServer] {
    lock.withLock { made }
  }

  func make() -> any ServerSocket {
    let server = ScriptedServer()
    lock.withLock { made.append(server) }
    return server
  }
}

@MainActor
func eventually(_ condition: () -> Bool) async throws {
  let met = await waitUntil { condition() }
  #expect(met)
}

/// An account as an iPhone hears of it: with the note by which its Mac lets it in, without which it wouldn't stay.
func account(of phone: DeviceIdentity, from mac: DeviceIdentity, github: GitHubUser? = nil) throws -> ServerAccount {
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  let note = try ServerMember(macID: mac.id, phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + 86_400_000).signed(by: mac)
  return ServerAccount(email: "jane@example.com", github: github, admin: false, rootID: mac.id, waiting: [], devices: [], entries: [note], removed: [])
}

@MainActor
struct CompanionServerTests {
  @Test func aRequestGoesThroughTheMacsServerAndFallsBackAtOnceWhenTheMacSleeps() async throws {
    let mac = DeviceIdentity()
    let phone = DeviceIdentity()
    let macSealing = P256.KeyAgreement.PrivateKey()
    let phoneSealing = SealingKeyPair(key: .init(), createdAt: .now)
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                                 macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    let servers = Servers()
    let companion = CompanionServer(socket: { _, _ in servers.make() })
    var presence: [UUID: ServerFrame.Presence] = [:]
    companion.onPresence = { presence = $0 }
    let address = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)
    companion.start([mac.id: address], grants: [grant], phone: phone, sealing: [phoneSealing])
    #expect(companion.connected == ["shifting.example.com": false])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    let note = try SealingKey(deviceID: mac.id, key: macSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: mac)
    let connected = ServerFrame.Presence(deviceID: mac.id, state: .connected, since: now)
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note], peers: [connected], admin: false))
    try await eventually { companion.reachableMacs == [mac.id] && companion.connected == ["shifting.example.com": true] }
    #expect(presence == [mac.id: connected])

    // The request goes sealed to the Mac, and its receipt comes back as the answer.
    let request = try phone.sign(payload: Data("{}".utf8), purpose: .remoteRequest)
    let requestID = UUID()
    // Long enough for a hosted runner to seal, send and answer; the answer ends it sooner.
    let waiting = Task { await companion.exchange(.request(request), to: mac.id, answer: requestID, timeout: .seconds(30)) }
    try await eventually { server.sent.contains {
      if case .envelope = $0 {
        true
      } else {
        false
      }
    } }
    let receipt = try mac.sign(payload: RequestReceipt(requestID: requestID, grantID: grant.grantID, phoneID: phone.id, macID: mac.id,
                                                       accountScope: grant.accountScope, wireHash: RequestReceipt.hash(of: request),
                                                       requestExpiresAt: now + 300_000, revision: 1, status: .accepted, protectedOutcome: true,
                                                       message: "Accepted by the Mac", acceptedAt: now, updatedAt: now, expiresAt: now + 86_400_000,
                                                       result: nil).encoded(), purpose: .remoteReceipt)
    let id = UUID()
    let sealed = try Sealing.seal(LinkMessage.receipt(receipt).encoded(), to: phoneSealing.key.publicKey,
                                  info: Sealing.envelopeInfo(from: mac.id, to: phone.id, id: id))
    try server.deliver(.envelope(.init(id: id, from: mac.id, to: phone.id, expiresAt: Int64.max, wake: .none, sealed: sealed)))
    #expect(await waiting.value == receipt)

    // The next one: the server says the Mac went to sleep, so the request is handed to iCloud at once, not after the wait.
    let second = Task { await companion.exchange(.request(request), to: mac.id, answer: UUID(), timeout: .seconds(30)) }
    try await eventually { server.sent.filter {
      if case .envelope = $0 {
        true
      } else {
        false
      }
    }.count == 2 }
    let started = ContinuousClock.now
    let asleep = ServerFrame.Presence(deviceID: mac.id, state: .asleep, since: now + 1000)
    try server.deliver(.presence(asleep))
    #expect(await second.value == nil)
    // Well short of the exchange's 30 seconds, with room for a hosted runner, which can be ten times slower.
    #expect(ContinuousClock.now - started < .seconds(20) && companion.reachableMacs.isEmpty && presence == [mac.id: asleep])
    // Until it's back, nothing goes that way.
    #expect(await companion.exchange(.request(request), to: mac.id, answer: UUID(), timeout: .seconds(30)) == nil)

    companion.stop()
    #expect(companion.connected.isEmpty && companion.reachableMacs.isEmpty && presence.isEmpty)
  }

  /// A task host of the account hands this phone a grant: it counts only when the account's list, checked back to the first device
  /// a paired Mac names, lets the host in. A device asking to join shows, and the phone starts comparing digits with it at once.
  @Test func aHostsGrantCountsOnlyWhenTheAccountsListLetsTheHostIn() async throws {
    let mac = DeviceIdentity()
    let host = DeviceIdentity()
    let stranger = DeviceIdentity()
    let phone = DeviceIdentity()
    let phoneKey = try phone.publicIdentity.publicKey
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Studio Mac",
                                 macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phoneKey,
                                 issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    let servers = Servers()
    let companion = CompanionServer(socket: { _, _ in servers.make() })
    var granted: [(PairingGrant, ServerAddress)] = []
    companion.onHostGrant = { granted.append(($0, $1)) }
    let root = try ServerLink.Root(id: mac.id, publicKey: mac.publicIdentity.publicKey)
    let address = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, root: root, issuedAt: now, expiresAt: now + 86_400_000)
    companion.start([mac.id: address], grants: [grant], phone: phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
    // The account's list: the host, approved by the Mac; this phone, noted by it.
    let entry = try AccountEntry(rootID: mac.id, deviceID: host.id, name: "Cloud host", publicKey: host.publicIdentity.publicKey, approvedBy: mac.id,
                                 approvedAt: now).signed(by: mac)
    let note = try ServerMember(macID: mac.id, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phoneKey, issuedAt: now,
                                expiresAt: now + 86_400_000).signed(by: mac)
    let account = ServerAccount(email: "jane@example.com", admin: false, rootID: mac.id, waiting: [], devices: [], entries: [entry, note], removed: [])
    try server.deliver(.account(account))
    func handed(by signer: DeviceIdentity, as hostID: UUID) throws -> Data {
      let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: hostID, accountScope: PairingAccount.scope(hostID: hostID), macName: "Cloud host",
                                   macPublicKey: signer.publicIdentity.publicKey, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phoneKey,
                                   issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
      return try HostGrant(grant: signer.sign(payload: grant.encoded(), purpose: .pairingGrant)).document()
    }
    // A device outside the list, or another key under the host's name, counts for nothing.
    try server.deliver(.exchange(deviceID: stranger.id, document: handed(by: stranger, as: stranger.id)))
    try server.deliver(.exchange(deviceID: host.id, document: handed(by: stranger, as: host.id)))
    try await Task.sleep(for: .milliseconds(200))
    #expect(granted.isEmpty)
    try server.deliver(.exchange(deviceID: host.id, document: handed(by: host, as: host.id)))
    try await eventually { granted.count == 1 }
    #expect(granted.first?.0.macID == host.id && granted.first?.1.macID == host.id && granted.first?.1.host == "shifting.example.com"
      && granted.first?.1.root == root)

    let travel = DeviceIdentity()
    func asks(mostDevices: Int) throws {
      try server.deliver(.account(ServerAccount(email: account.email, admin: false, rootID: mac.id,
                                                waiting: [.init(deviceID: travel.id, name: "Travel Mac", kind: .mac, publicKey: travel.publicIdentity.publicKey,
                                                                askedAt: now, expiresAt: now + 86_400_000)],
                                                devices: [.init(deviceID: mac.id, name: "Studio Mac", kind: .mac, joinedAt: now)], entries: account.entries,
                                                removed: [], mostDevices: mostDevices)))
    }
    func starts() -> Int {
      server.sent.count { frame in
        guard case let .exchange(deviceID, document) = frame, case let .start(_, name)? = ApprovalStep.read(document) else { return false }
        return deviceID == travel.id && name == "iPhone"
      }
    }
    // With all the devices the account can have, it shows but there's nothing to compare until one is removed.
    try asks(mostDevices: 1)
    try await eventually { companion.asking.map(\.full) == [1] }
    #expect(starts() == 0)
    try asks(mostDevices: 2)
    try await eventually { companion.asking.map(\.id) == [travel.id] && companion.asking.first?.full == nil }
    // It names this phone as it paired, for the asking device to show beside the digits.
    try await eventually { starts() == 1 }
    // Until its digits are in and its own person says they match, nothing to approve.
    #expect(companion.asking.first?.confirmed == false && companion.asking.first.map(companion.approve) == false)
    // Travel Mac was away and heard nothing of it, so the phone starts over, for as long as there are no digits.
    try await eventually { starts() == 2 }
    companion.stop()
  }

  @Test func chatRunsOnAServerThatHasItWhateverAnotherMacsIsCalled() async throws {
    let phone = DeviceIdentity()
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    var addresses: [UUID: ServerAddress] = [:]
    let macs = [DeviceIdentity(), DeviceIdentity()]
    let grants = try zip(["cloud.example.com", "shifting.example.com"], macs).map { host, mac in
      addresses[mac.id] = ServerAddress(macID: mac.id, host: host, pin: nil, issuedAt: now, expiresAt: now + 86_400_000)
      return try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                              macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                              phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    }
    let made = OSAllocatedUnfairLock<[String: ScriptedServer]>(initialState: [:])
    let companion = CompanionServer(socket: { url, _ in
      let server = ScriptedServer()
      made.withLock { $0[url.host() ?? ""] = server }
      return server
    })
    func start() {
      companion.start(addresses, grants: grants, phone: phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    }
    // The server's current connection says hello back.
    func welcome(_ host: String, features: [String]) throws -> ScriptedServer {
      let server = try #require(made.withLock { $0[host] })
      try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
      try server.deliver(.welcome(protocolVersion: 1, features: features, run: UUID(), keys: [], peers: [], admin: false))
      return server
    }
    companion.update(chat: true)
    start()
    #expect(companion.chatHost == "cloud.example.com")
    try await eventually { made.withLock { $0.count } == 2 }

    // One that welcomes this iPhone without chat has none, so chat moves to the other.
    let quiet = try #require(made.withLock { $0["shifting.example.com"] })
    try welcome("cloud.example.com", features: []).deliver(.account(account(of: phone, from: macs[0])))
    try await eventually { companion.chatHost == "shifting.example.com" && made.withLock { $0["shifting.example.com"] } !== quiet }
    let talks = try welcome("shifting.example.com", features: ["chat"])
    let line = ChatAction.catchUp([]).line
    try await eventually { companion.send(chat: line) }
    try await eventually { talks.lines.contains(line) }

    // It stays there when the app closes and opens again.
    companion.stop()
    start()
    #expect(companion.chatHost == "shifting.example.com")
    companion.stop()
  }

  @Test func anActivitysTokenGoesToItsMacsServerAndItsMacHearsWhichTaskItFollows() async throws {
    let mac = DeviceIdentity()
    let phone = DeviceIdentity()
    let macSealing = P256.KeyAgreement.PrivateKey()
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                                 macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    let servers = Servers()
    let companion = CompanionServer(socket: { _, _ in servers.make() })
    // Started before the app reached the server: both wait for it.
    let activity = UUID()
    companion.follow(activity: activity, task: "task-41", on: mac.id, until: .now.addingTimeInterval(3600))
    companion.activityToken(Data([1]), for: activity)
    let address = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)
    companion.start([mac.id: address], grants: [grant], phone: phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    let note = try SealingKey(deviceID: mac.id, key: macSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: mac)
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note], peers: [.init(deviceID: mac.id, state: .connected, since: now)],
                                admin: false))

    // The server gets the token for Apple; the Mac, sealed, which task the activity follows, signed by this phone.
    func tokens() -> [ServerFrame.ActivityToken] {
      server.sent.compactMap {
        guard case let .activityToken(token) = $0 else { return nil }
        return token
      }
    }
    try await eventually { tokens().map(\.token) == [Data([1])] }
    #expect(tokens().first?.activityID == activity && tokens().first?.topic.hasSuffix(".push-type.liveactivity") == true)
    func follows() -> [ActivityFollow] {
      server.sent.compactMap {
        guard case let .envelope(envelope) = $0,
              let payload = try? Sealing.open(envelope.sealed, with: macSealing, info: Sealing.envelopeInfo(from: phone.id, to: mac.id, id: envelope.id)),
              case let .activityFollow(signed) = try? LinkMessage.decode(payload) else { return nil }
        return try? ActivityFollow.open(signed, phoneID: phone.id, publicKey: phone.publicIdentity.publicKey, macID: mac.id, now: now)
      }
    }
    try await eventually { !follows().isEmpty }
    #expect(follows().allSatisfy { $0.activityID == activity && $0.taskID == "task-41" })

    // A new token goes at once, and the end tells the server.
    companion.activityToken(Data([2]), for: activity)
    try await eventually { tokens().map(\.token) == [Data([1]), Data([2])] }
    companion.activityEnded(activity)
    try await eventually { server.sent.contains(.activityEnded(activityID: activity)) }
    companion.stop()
  }
}
