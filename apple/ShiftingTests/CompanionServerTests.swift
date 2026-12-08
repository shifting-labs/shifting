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
@testable import Shifting
import ShiftingRemote
import ShiftingSync
import Testing

/// The server's side of the phone's connection, scripted by the test.
final class ScriptedServer: ServerSocket, @unchecked Sendable {
  private let lock = NSLock()
  private var waiting: (@Sendable (Result<String, any Error>) -> Void)?
  private var queued: [Result<String, any Error>] = []
  private var written: [ServerFrame] = []

  var sent: [ServerFrame] {
    lock.withLock { written }
  }

  var closeCode: Int? {
    nil
  }

  var serverKey: String? {
    nil
  }

  func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void) {
    let frame = try? JSONDecoder().decode(ServerFrame.self, from: Data(text.utf8))
    lock.withLock { frame.map { written.append($0) } }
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
    let text = try String(decoding: JSONEncoder().encode(frame), as: UTF8.self)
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
