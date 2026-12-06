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
import ShiftingRemote
import ShiftingSync
import Testing

/// The server's side of one connection, scripted by the test.
private final class FakeSocket: ServerSocket, @unchecked Sendable {
  private let lock = NSLock()
  private var waiting: (@Sendable (Result<String, any Error>) -> Void)?
  private var queued: [Result<String, any Error>] = []
  private var written: [ServerFrame] = []
  private var code: Int?

  var sent: [ServerFrame] {
    lock.withLock { written }
  }

  var closeCode: Int? {
    lock.withLock { code }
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
    push(.success(text))
  }

  func end(code: Int) {
    lock.withLock { self.code = code }
    push(.failure(URLError(.networkConnectionLost)))
  }

  private func push(_ result: Result<String, any Error>) {
    let receiver: (@Sendable (Result<String, any Error>) -> Void)? = lock.withLock {
      guard let receiver = waiting else {
        queued.append(result)
        return nil
      }
      waiting = nil
      return receiver
    }
    receiver?(result)
  }
}

private final class Sockets: @unchecked Sendable {
  private let lock = NSLock()
  private var made: [FakeSocket] = []

  var all: [FakeSocket] {
    lock.withLock { made }
  }

  func make(_: URL) -> any ServerSocket {
    let socket = FakeSocket()
    lock.withLock { made.append(socket) }
    return socket
  }
}

private func eventually(_ condition: () -> Bool) async throws {
  for _ in 0 ..< 200 where !condition() {
    try await Task.sleep(for: .milliseconds(20))
  }
  #expect(condition())
}

private let host = "test.example"
private let nonce = Data(repeating: 7, count: 32)

/// A Mac connected and welcomed, with one trusted phone whose sealing key it has.
private struct Connected {
  let mac = DeviceIdentity()
  let macSealing = SealingKeyPair(key: P256.KeyAgreement.PrivateKey(), createdAt: .now)
  let phone = DeviceIdentity()
  let phoneSealing = P256.KeyAgreement.PrivateKey()
  let grant = UUID()
  let sockets = Sockets()
  let link: ServerLink

  init() async throws {
    let sockets = sockets
    link = ServerLink(host: host, identity: mac, isMac: true, sealing: [macSealing], socket: { sockets.make($0) })
    try link.trust([ServerLink.Peer(id: phone.id, publicKey: phone.publicIdentity.publicKey, grants: [grant], expiresAt: Int64.max)])
    link.start()
    try await eventually { sockets.all.count == 1 }
    let socket = sockets.all[0]
    try socket.deliver(.challenge(nonce: nonce))
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let note = try SealingKey(deviceID: phone.id, key: phoneSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: phone)
    try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note], admin: false))
    try await eventually { link.currentState == .connected }
  }

  var socket: FakeSocket {
    sockets.all.last!
  }

  /// A request from the phone, sealed for the Mac as the phone's own server path would.
  func envelope(grant: UUID, id: UUID = UUID()) throws -> ServerFrame {
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: String(repeating: "a", count: 64),
                                    createdAt: .now, expiresAt: .now.addingTimeInterval(60),
                                    operation: .assistantMessage(conversationID: "conversation", text: "Check the current task."))
    let authorization = try RemoteRequestAuthorization(grantID: grant, request: request.encoded())
    let signed = try phone.sign(payload: PairingCodec.encode(authorization), purpose: .remoteRequest)
    let sealed = try Sealing.seal(LinkMessage.request(signed).encoded(), to: macSealing.key.publicKey,
                                  info: ServerLink.envelopeInfo(from: phone.id, to: mac.id, id: id))
    return .envelope(.init(id: id, from: phone.id, to: mac.id, expiresAt: Int64.max, wake: .none, sealed: sealed))
  }
}

@Test func theAdminsMacSetsUpOnceThenSaysHello() async throws {
  let mac = DeviceIdentity()
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: mac, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        join: .setup(code: "ABCD-EFGH-JKLM-NPQR", email: "admin@example.com", name: "Studio Mac"),
                        socket: { sockets.make($0) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[0].sent.isEmpty }
  guard case let .setup(code, email, name, publicKey, signed) = sockets.all[0].sent[0] else { throw PairingError.invalidData }
  let hello = try ServerHello.open(signed, publicKey: publicKey)
  let macKey = try mac.publicIdentity.publicKey
  #expect(code == "ABCD-EFGH-JKLM-NPQR" && email == "admin@example.com" && name == "Studio Mac" && publicKey == macKey)
  #expect(hello.server == host && hello.deviceID == mac.id && hello.nonce == nonce)

  try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], admin: false))
  try await eventually { link.currentState == .connected && sockets.all[0].sent.count == 2 }
  guard case let .key(note) = sockets.all[0].sent[1] else { throw PairingError.invalidData }
  #expect(try SealingKey.open(note, publicKey: mac.publicIdentity.publicKey).deviceID == mac.id)

  // Dropped, it connects again and says hello: the setup is done.
  sockets.all[0].end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  try sockets.all[1].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[1].sent.isEmpty }
  guard case .hello = sockets.all[1].sent[0] else { throw PairingError.invalidData }
}

@Test func aRequestFromATrustedPhoneWaitsInTheInboxOnce() async throws {
  let connected = try await Connected()
  let link = connected.link
  // Welcome: the Mac's key note, then the phone's member note.
  try await eventually { connected.socket.sent.contains {
    if case .member = $0 {
      true
    } else {
      false
    }
  } }
  guard case let .member(member) = connected.socket.sent.first(where: {
    if case .member = $0 {
      true
    } else {
      false
    }
  }) else { return }
  #expect(try ServerMember.open(member, macPublicKey: connected.mac.publicIdentity.publicKey).phoneID == connected.phone.id)

  let id = UUID()
  try connected.socket.deliver(connected.envelope(grant: connected.grant, id: id))
  try await eventually { connected.socket.sent.contains(.received(id: id)) }
  let drained = link.drain()
  #expect(drained.requests.count == 1 && !drained.more)

  // Another phone's grant can't queue work through this phone, and it's still confirmed so the sender stops.
  let stray = UUID()
  try connected.socket.deliver(connected.envelope(grant: UUID(), id: stray))
  try await eventually { connected.socket.sent.contains(.received(id: stray)) }
  #expect(link.drain().requests.isEmpty)
}

@Test func framesForAPhoneAreSealedToItsKeyAndRevokedPhonesLeave() async throws {
  let connected = try await Connected()
  let link = connected.link
  let receipt = try LinkMessage.request(connected.phone.sign(payload: Data("{}".utf8), purpose: .remoteReceipt))
  #expect(link.send(receipt, to: connected.phone.id))
  #expect(!link.send(receipt, to: UUID()))
  try await eventually { connected.socket.sent.contains {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  } }
  guard case let .envelope(envelope) = connected.socket.sent.first(where: {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  }) else { return }
  let opened = try Sealing.open(envelope.sealed, with: connected.phoneSealing,
                                info: ServerLink.envelopeInfo(from: connected.mac.id, to: connected.phone.id, id: envelope.id))
  #expect(try LinkMessage.decode(opened) == receipt)

  link.trust([])
  try await eventually { connected.socket.sent.contains(.revoke(phoneID: connected.phone.id)) }
  #expect(!link.send(receipt, to: connected.phone.id))
}

@Test func aKeyNoteSignedByAnotherDeviceIsIgnoredAndARefusalIsFinal() async throws {
  let connected = try await Connected()
  let stranger = DeviceIdentity()
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  // A note naming the phone but signed by someone else changes nothing: frames still seal to the phone's own key.
  let forged = try PairingCodec.encode(SealingKey(deviceID: connected.phone.id, key: P256.KeyAgreement.PrivateKey().publicKey.derRepresentation,
                                                  issuedAt: now, expiresAt: now + 86_400_000))
  try connected.socket.deliver(.key(stranger.sign(payload: forged, purpose: .sealingKey)))
  let frame = try LinkMessage.request(stranger.sign(payload: Data("{}".utf8), purpose: .remoteRequest))
  try await Task.sleep(for: .milliseconds(100))
  #expect(connected.link.send(frame, to: connected.phone.id))
  try await eventually { connected.socket.sent.contains {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  } }
  guard case let .envelope(envelope) = connected.socket.sent.first(where: {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  }) else { return }
  #expect(throws: Never.self) {
    try Sealing.open(envelope.sealed, with: connected.phoneSealing, info: ServerLink.envelopeInfo(from: connected.mac.id, to: connected.phone.id, id: envelope.id))
  }

  connected.socket.end(code: 4403)
  try await eventually { connected.link.currentState == .refused(4403) }
  try await Task.sleep(for: .milliseconds(800))
  #expect(connected.sockets.all.count == 1)
}

@Test func anAskStartsANewRequestOnlyTheFirstTime() async throws {
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        join: .ask(email: "jane@example.com", name: "Studio Mac", again: true), socket: { sockets.make($0) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[0].sent.isEmpty }
  guard case .ask("jane@example.com", "Studio Mac", _, _, true) = sockets.all[0].sent[0] else { throw PairingError.invalidData }

  // After a drop it waits on the same request.
  sockets.all[0].end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  try sockets.all[1].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[1].sent.isEmpty }
  guard case .ask(_, _, _, _, false) = sockets.all[1].sent[0] else { throw PairingError.invalidData }
}
