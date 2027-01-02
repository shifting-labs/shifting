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
// swiftformat:options --ifdef no-indent
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
import ShiftingRemote
import ShiftingSync
import Testing
#if canImport(Security)
import Security
#endif

/// The server's side of one connection, scripted by the test.
private final class FakeSocket: ServerSocket, @unchecked Sendable {
  private let lock = NSLock()
  private var waiting: (@Sendable (Result<String, any Error>) -> Void)?
  private var queued: [Result<String, any Error>] = []
  private var written: [ServerFrame] = []
  private var code: Int?
  private var key: String?
  private var deaf = false

  /// From now on nothing answers a ping, and no error comes either.
  func goSilent() {
    lock.withLock { deaf = true }
  }

  var sent: [ServerFrame] {
    lock.withLock { written }
  }

  var closeCode: Int? {
    lock.withLock { code }
  }

  var serverKey: String? {
    get { lock.withLock { key } }
    set { lock.withLock { key = newValue } }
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
    if !lock.withLock({ deaf }) {
      completion(nil)
    }
  }

  func close() {}

  func deliver(_ frame: ServerFrame) throws {
    let text = try String(decoding: JSONEncoder().encode(frame), as: UTF8.self)
    push(.success(text))
  }

  func deliver(text: String) {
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
  private var pinned: [String?] = []
  private var addresses: [URL] = []

  var all: [FakeSocket] {
    lock.withLock { made }
  }

  /// The pin each socket was opened with.
  var pins: [String?] {
    lock.withLock { pinned }
  }

  /// Where each socket connected.
  var urls: [URL] {
    lock.withLock { addresses }
  }

  func make(_ url: URL, _ pin: String?) -> any ServerSocket {
    let socket = FakeSocket()
    lock.withLock {
      made.append(socket)
      pinned.append(pin)
      addresses.append(url)
    }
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

  init(onAlertKinds: @escaping @Sendable ([SignedPayload]) -> Void = { _ in }, onFollows: @escaping @Sendable ([SignedPayload]) -> Void = { _ in })
  async throws {
    let sockets = sockets
    link = ServerLink(host: host, identity: mac, isMac: true, sealing: [macSealing], socket: { sockets.make($0, $1) }, onAlertKinds: onAlertKinds,
                      onFollows: onFollows)
    try link.trust([ServerLink.Peer(id: phone.id, name: "iPhone", publicKey: phone.publicIdentity.publicKey, grants: [grant], expiresAt: Int64.max)])
    link.start()
    try await eventually { sockets.all.count == 1 }
    let socket = sockets.all[0]
    try socket.deliver(.challenge(nonce: nonce))
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let note = try SealingKey(deviceID: phone.id, key: phoneSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: phone)
    try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note],
                                peers: [.init(deviceID: phone.id, state: .connected, since: now)], admin: false))
    try await eventually { link.currentState == .connected(admin: false) }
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
                                  info: Sealing.envelopeInfo(from: phone.id, to: mac.id, id: id))
    return .envelope(.init(id: id, from: phone.id, to: mac.id, expiresAt: Int64.max, wake: .none, sealed: sealed))
  }
}

@Test func aClientJoinsAndAsksAsAClient() async throws {
  for join in [ServerLink.Join.code(code: "ABCD-EFGH-JKLM-NPQR", name: "Work laptop"), .ask(email: "jane@example.com", name: "Work laptop", again: true)] {
    let sockets = Sockets()
    let link = ServerLink(host: host, kind: .client, identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                          join: join, socket: { sockets.make($0, $1) })
    link.start()
    try await eventually { sockets.all.count == 1 }
    try sockets.all[0].deliver(.challenge(nonce: nonce))
    try await eventually { !sockets.all[0].sent.isEmpty }
    switch sockets.all[0].sent[0] {
    case .join(_, "Work laptop", .client, _, _), .ask("jane@example.com", "Work laptop", .client, _, _, true, nil): break
    default: Issue.record("It joined as something else: \(sockets.all[0].sent[0])")
    }
    link.stop()
  }
}

@Test func aFirstDeviceJoinsWithItsCodeOnceThenSaysHello() async throws {
  let mac = DeviceIdentity()
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: mac, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        join: .code(code: "ABCD-EFGH-JKLM-NPQR", name: "Studio Mac"), socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[0].sent.isEmpty }
  guard case let .join(code, name, .mac, publicKey, signed) = sockets.all[0].sent[0] else { throw PairingError.invalidData }
  let hello = try ServerHello.open(signed, publicKey: publicKey)
  let macKey = try mac.publicIdentity.publicKey
  #expect(code == "ABCD-EFGH-JKLM-NPQR" && name == "Studio Mac" && publicKey == macKey)
  #expect(hello.server == host && hello.deviceID == mac.id && hello.nonce == nonce)
  // A sign-in page gets the hash of the very key the join carries; the server's tests check the same answer for these bytes.
  #expect(ServerLink.signInKey(of: Data(0 ... 255)) == "QK_y6dLYki5Hr9RkjmlnSXFYeF-9Hahw5xECZr-USIA")
  #expect(ServerLink.signInKey(of: publicKey).count == 43)

  try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { link.currentState == .connected(admin: false) && sockets.all[0].sent.count == 2 }
  guard case let .key(note) = sockets.all[0].sent[1] else { throw PairingError.invalidData }
  #expect(try SealingKey.open(note, publicKey: mac.publicIdentity.publicKey).deviceID == mac.id)
  // Its account's list leads back to it.
  try sockets.all[0].deliver(.account(ServerAccount(email: "jane@example.com", admin: false, rootID: mac.id, waiting: [], devices: [], entries: [], removed: [])))
  try await eventually { link.currentRoot == .init(id: mac.id, publicKey: macKey) }

  // Dropped, it connects again and says hello: the join is done.
  sockets.all[0].end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  try sockets.all[1].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[1].sent.isEmpty }
  guard case .hello = sockets.all[1].sent[0] else { throw PairingError.invalidData }
}

/// A task host reaches its server inside Docker's network, at an address of its own, while its hello names the server's host.
@Test func aHostConnectsAtItsEndpointAndItsHelloNamesTheServer() async throws {
  let identity = DeviceIdentity()
  let sockets = Sockets()
  let endpoint = try #require(URL(string: "ws://server:8080/v1/connect"))
  let link = ServerLink(host: host, endpoint: endpoint, identity: identity, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  #expect(sockets.urls == [endpoint])
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[0].sent.isEmpty }
  guard case let .hello(signed) = sockets.all[0].sent[0] else { throw PairingError.invalidData }
  #expect(try ServerHello.open(signed, publicKey: identity.publicIdentity.publicKey).server == host)
}

@Test func aServerThatStopsAnsweringIsLeftForANewConnection() async throws {
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], pingInterval: 0.05,
                        socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { link.currentState == .connected(admin: false) }
  try await Task.sleep(for: .milliseconds(300))
  #expect(sockets.all.count == 1 && link.currentState == .connected(admin: false))
  sockets.all[0].goSilent()
  try await eventually { sockets.all.count == 2 }
  link.stop()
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
  let note = try ServerMember.open(member, macPublicKey: connected.mac.publicIdentity.publicKey)
  #expect(note.phoneID == connected.phone.id && note.phoneName == "iPhone")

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

@Test func aTrustedPhonesWatchWaitsForTheMacsTurn() async throws {
  let connected = try await Connected()
  let interest = try ReadInterest(grantID: connected.grant, phoneID: connected.phone.id, destinationMacID: connected.mac.id,
                                  accountScope: String(repeating: "a", count: 64), createdAt: Int64(Date.now.timeIntervalSince1970 * 1000),
                                  expiresAt: Int64(Date.now.timeIntervalSince1970 * 1000) + 120_000, query: .catalog)
  let signed = try connected.phone.sign(interest: interest)
  for message in [LinkMessage.watch(signed), .unwatch(signed)] {
    let id = UUID()
    let sealed = try Sealing.seal(message.encoded(), to: connected.macSealing.key.publicKey,
                                  info: Sealing.envelopeInfo(from: connected.phone.id, to: connected.mac.id, id: id))
    try connected.socket.deliver(.envelope(.init(id: id, from: connected.phone.id, to: connected.mac.id, expiresAt: Int64.max, wake: .none, sealed: sealed)))
    try await eventually { connected.socket.sent.contains(.received(id: id)) }
  }
  #expect(connected.link.drainWatches() == [.watch(signed), .unwatch(signed)])
  #expect(connected.link.drain().interests.isEmpty)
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
                                info: Sealing.envelopeInfo(from: connected.mac.id, to: connected.phone.id, id: envelope.id))
  #expect(try LinkMessage.decode(opened) == receipt)

  link.trust([])
  try await eventually { connected.socket.sent.contains(.revoke(phoneID: connected.phone.id)) }
  #expect(!link.send(receipt, to: connected.phone.id))
}

/// What the server heard of a phone, in order: that this Mac vouches for it, or no longer.
private func said(of phone: UUID, on socket: FakeSocket, by mac: DeviceIdentity) throws -> [String] {
  let key = try mac.publicIdentity.publicKey
  return socket.sent.compactMap {
    switch $0 {
    case .revoke(phone): "revoke"
    case let .member(note) where (try? ServerMember.open(note, macPublicKey: key))?.phoneID == phone: "member"
    default: nil
    }
  }
}

/// Removing a phone starts the helper again, which remembers no notes: the account's list tells it which of its own still stand.
@Test func aPhoneRemovedBeforeTheHelperStartedLosesItsNote() async throws {
  let mac = DeviceIdentity(), other = DeviceIdentity(), phone = DeviceIdentity()
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: mac, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  let others = DeviceIdentity()
  func note(by mac: DeviceIdentity, of phone: DeviceIdentity) throws -> SignedPayload {
    try ServerMember(macID: mac.id, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now,
                     expiresAt: now + 86_400_000).signed(by: mac)
  }
  func account(_ email: String) throws -> ServerFrame {
    try .account(ServerAccount(email: email, admin: false, rootID: mac.id, waiting: [], devices: [],
                               entries: [note(by: mac, of: phone), note(by: other, of: phone), note(by: other, of: others)], removed: []))
  }
  try socket.deliver(account("jane@example.com"))
  try await eventually { link.currentAccount != nil }
  // Which phones are paired isn't known yet, so none is taken back.
  #expect(try said(of: phone.id, on: socket, by: mac) == [])

  link.trust([])
  try await eventually { (try? said(of: phone.id, on: socket, by: mac)) == ["revoke"] }
  // Said once, however often the list comes; and what another Mac wrote is that Mac's.
  try socket.deliver(account("jane@example.org"))
  try await eventually { link.currentAccount?.email == "jane@example.org" }
  #expect(try said(of: phone.id, on: socket, by: mac) == ["revoke"])
  #expect(try said(of: others.id, on: socket, by: mac) == [])
}

/// Someone took a paired phone off the account, such as from another Mac: the app hears it, to end its pairing. Paired again, it
/// comes back, which takes a revoke before the note.
@Test func aPhoneTakenOffTheAccountIsSaidUntilItsPairedAgain() async throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity(), stranger = UUID()
  let sockets = Sockets()
  let turns = Hints()
  let link = ServerLink(host: host, identity: mac, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], socket: { sockets.make($0, $1) },
                        onInput: { turns.add() })
  try link.trust([.init(id: phone.id, name: "iPhone", publicKey: phone.publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)])
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  func account(removedAt: [Int64]?) -> ServerFrame {
    .account(ServerAccount(email: "jane@example.com", admin: false, rootID: mac.id, waiting: [], devices: [], entries: [], removed: [stranger, phone.id], removedAt: removedAt))
  }
  // A server that doesn't say when can't tell an old removal from one before this pairing.
  try socket.deliver(account(removedAt: nil))
  try await eventually { link.currentAccount != nil }
  #expect(link.removedPhones == [] && !link.readmit(phone.id))
  let before = turns.count

  try socket.deliver(account(removedAt: [5, 1000]))
  try await eventually { link.removedPhones == [HelperRemovedPhone(phoneID: phone.id, removedAt: 1000)] }
  #expect(turns.count > before)
  #expect(!link.readmit(stranger) && link.readmit(phone.id) && !link.readmit(phone.id))
  try await eventually { (try? said(of: phone.id, on: socket, by: mac)) == ["member", "revoke", "member"] }
  #expect(link.removedPhones == [])
  // It was in another account as this Mac did that, which that one says once the phone itself told the server: so once more.
  try socket.deliver(account(removedAt: [5, 1000]))
  try await eventually { (try? said(of: phone.id, on: socket, by: mac)) == ["member", "revoke", "member", "member"] }
  // Taken off once more, it's said once more.
  try socket.deliver(account(removedAt: [5, 2000]))
  try await eventually { link.removedPhones == [HelperRemovedPhone(phoneID: phone.id, removedAt: 2000)] }
}

/// Only one that joined with a code is its account's first device, and the server can't make another take itself for that.
@Test func theServerCantTellAMacThatItsTheFirstOne() async throws {
  let studio = DeviceIdentity(), travel = DeviceIdentity()
  let root = try ServerLink.Root(id: studio.id, publicKey: studio.publicIdentity.publicKey)
  let (code, ask) = (ServerLink.Join.code(code: "ABCD-EFGH-JKLM-NPQR", name: "Travel Mac"), ServerLink.Join.ask(email: "jane@example.com", name: "Travel Mac", again: true))
  for (join, known, rootID, expected) in [(nil, root, travel.id, root.id), (ask, nil, travel.id, nil), (nil, nil, travel.id, nil), (code, nil, travel.id, travel.id)] {
    let sockets = Sockets()
    let link = ServerLink(host: host, identity: travel, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], join: join, root: known, socket: { sockets.make($0, $1) })
    link.start()
    try await eventually { sockets.all.count == 1 }
    try sockets.all[0].deliver(.challenge(nonce: nonce))
    try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
    try sockets.all[0].deliver(.account(ServerAccount(email: "jane@example.com", admin: false, rootID: rootID, waiting: [], devices: [], entries: [], removed: [])))
    try await eventually { link.currentAccount != nil }
    #expect(link.currentRoot?.id == expected)
  }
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
    try Sealing.open(envelope.sealed, with: connected.phoneSealing, info: Sealing.envelopeInfo(from: connected.mac.id, to: connected.phone.id, id: envelope.id))
  }

  connected.socket.end(code: 4403)
  try await eventually { connected.link.currentState == .refused(4403) }
  try await Task.sleep(for: .milliseconds(800))
  #expect(connected.sockets.all.count == 1)
}

@Test func anAskStartsANewRequestOnlyTheFirstTime() async throws {
  let sockets = Sockets()
  let code = "MN3P-QR4S-TU5V-WX6Y"
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        join: .ask(email: "jane@example.com", name: "Studio Mac", again: true, code: code), socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[0].sent.isEmpty }
  guard case .ask("jane@example.com", "Studio Mac", .mac, _, _, true, code) = sockets.all[0].sent[0] else { throw PairingError.invalidData }

  // After a drop it waits on the same request, with its sign-in's code still, in case the first ask never arrived.
  sockets.all[0].end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  try sockets.all[1].deliver(.challenge(nonce: nonce))
  try await eventually { !sockets.all[1].sent.isEmpty }
  guard case .ask(_, _, _, _, _, false, code) = sockets.all[1].sent[0] else { throw PairingError.invalidData }

  // One kept before sign-ins had codes still reads.
  let kept = Data(#"{"ask":{"email":"jane@example.com","name":"Studio Mac","again":false}}"#.utf8)
  #expect(try JSONDecoder().decode(ServerLink.Join.self, from: kept) == .ask(email: "jane@example.com", name: "Studio Mac", again: false))
}

@Test func anAskCarriesTheCodeOfItsSignIn() {
  let saved = Saved()
  let path = ServerPath(load: { saved.settings }, save: { saved.settings = $0 }, signed: SignedFiles(folder: FileManager.default.temporaryDirectory),
                        onInput: {}, onServerLost: {}, onChange: {})
  path.configure(host: host, fingerprint: nil, code: "MN3P-QR4S-TU5V-WX6Y", email: "jane@example.com", name: "Travel Mac")
  #expect(saved.settings?.join == .ask(email: "jane@example.com", name: "Travel Mac", again: true, code: "MN3P-QR4S-TU5V-WX6Y"))
  path.configure(host: host, fingerprint: nil, code: "MN3P-QR4S-TU5V-WX6Y", email: nil, name: "Travel Mac")
  #expect(saved.settings?.join == .code(code: "MN3P-QR4S-TU5V-WX6Y", name: "Travel Mac"))
  path.configure(host: nil, fingerprint: nil, code: nil, email: nil, name: nil)
  #expect(saved.settings == nil)
}

private final class Saved: @unchecked Sendable {
  var settings: ServerPath.Settings?
}

@Test func deletingTheAccountEndsOnlyOnTheServersWord() async throws {
  let connected = try await Connected()
  async let deleted = connected.link.deleteAccount()
  try await eventually { connected.socket.sent.last == .deleteAccount }
  try connected.socket.deliver(.accountDeleted)
  #expect(await deleted)
  #expect(connected.link.currentState == .stopped)
  // The server closes next, and nothing connects again.
  connected.socket.end(code: 1000)
  try await Task.sleep(for: .milliseconds(800))
  #expect(connected.sockets.all.count == 1)

  // Without an answer nothing changes; one that comes after all means this device isn't let in any more.
  let silent = try await Connected()
  #expect(await silent.link.deleteAccount(answerWithin: 0.2) == false)
  #expect(silent.link.currentState == .connected(admin: false))
  try silent.socket.deliver(.accountDeleted)
  try await eventually { silent.link.currentState == .refused(4403) }
  #expect(await silent.link.deleteAccount() == false)
}

@Test func whoSomeoneIsOnGitHubIsTheServersWord() async throws {
  let connected = try await Connected()
  let asked = ServerFrame.connectGitHub(code: "K7PM-4XQ2-VRTN-9HBE", secret: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
  let sam = ServerGitHub(github: GitHubUser(id: 1003, login: "sam-example"), taken: false)
  async let named = connected.link.connectGitHub(code: "K7PM-4XQ2-VRTN-9HBE", secret: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
  try await eventually { connected.socket.sent.last == asked }
  try connected.socket.deliver(.gitHubConnected(sam))
  #expect(await named == sam)

  // Without an answer there's nobody, and one that comes late ends nothing else that waits.
  #expect(await connected.link.connectGitHub(code: "K7PM-4XQ2-VRTN-9HBE", secret: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", answerWithin: 0.2) == nil)
  async let deleted = connected.link.deleteAccount(answerWithin: 1)
  try await eventually { connected.socket.sent.last == .deleteAccount }
  try connected.socket.deliver(.gitHubConnected(sam))
  #expect(await deleted == false)
  #expect(connected.link.currentState == .connected(admin: false))
}

/// Someone who lost every other device starts their account over on the one that waits: it's the account's first device from then
/// on, whichever it heard of before.
@Test func aWaitingDeviceStartsTheAccountOver() async throws {
  let travel = DeviceIdentity()
  let travelKey = try travel.publicIdentity.publicKey
  let sockets = Sockets()
  let link = try ServerLink(host: host, identity: travel, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                            join: .ask(email: "jane@example.com", name: "Travel Mac", again: true, code: "MN3P-QR4S-TU5V-WX6Y"),
                            root: .init(id: UUID(), publicKey: DeviceIdentity().publicIdentity.publicKey), socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  // One whose person didn't sign in to ask may only wait.
  try socket.deliver(.request(.init(state: .waiting, expiresAt: 2_000_086_400_000)))
  try await eventually { link.currentState == .waiting(expiresAt: 2_000_086_400_000) }
  #expect(await link.startOver() == false && !socket.sent.contains(.startOver))

  let request = ServerFrame.Request(state: .waiting, expiresAt: 2_000_086_400_000, devices: ["Studio Mac", "iPhone"])
  try socket.deliver(.request(request))
  try await eventually { link.currentRequest == request }
  // Without an answer it waits on.
  #expect(await link.startOver(answerWithin: 0.2) == false)
  #expect(link.currentState == .waiting(expiresAt: 2_000_086_400_000))

  async let started = link.startOver()
  try await eventually { socket.sent.filter { $0 == .startOver }.count == 2 }
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  #expect(await started)
  try socket.deliver(.account(ServerAccount(email: "jane@example.com", admin: false, rootID: travel.id, waiting: [], devices: [], entries: [], removed: [])))
  try await eventually { link.currentRoot == .init(id: travel.id, publicKey: travelKey) }
  #expect(await link.startOver() == false)
}

@Test func aSuspendedDeviceStaysOutUntilAskedAndAPausedOneComesBackByItself() async throws {
  let suspended = try await Connected()
  suspended.socket.end(code: 4423)
  try await eventually { suspended.link.currentState == .refused(4423) }
  try await Task.sleep(for: .milliseconds(800))
  #expect(suspended.sockets.all.count == 1)
  suspended.link.retryNow()
  try await eventually { suspended.sockets.all.count == 2 }

  let paused = try await Connected()
  paused.socket.end(code: 1013)
  try await eventually { paused.sockets.all.count == 2 }
}

/// A Mac asking with an email, and the server's request frames in reply.
private func asking(_ sockets: Sockets) async throws -> ServerLink {
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        join: .ask(email: "jane@example.com", name: "Jane’s MacBook Pro", again: true), socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try sockets.all[0].deliver(.request(.init(state: .waiting, expiresAt: 2_000_086_400_000)))
  try await eventually { link.currentState == .waiting(expiresAt: 2_000_086_400_000) }
  return link
}

@Test func anApprovedMacIsWelcomedOnTheConnectionItWaitsOn() async throws {
  let sockets = Sockets()
  let link = try await asking(sockets)
  #expect(link.currentJoin == .ask(email: "jane@example.com", name: "Jane’s MacBook Pro", again: false))
  try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { link.currentState == .connected(admin: false) }
  #expect(link.currentJoin == nil && link.currentAccount == nil)
}

@Test func anAnswerIsFinalAndLeavingTellsTheServer() async throws {
  let sockets = Sockets()
  let declined = try await asking(sockets)
  try sockets.all[0].deliver(.request(.init(state: .declined)))
  sockets.all[0].end(code: 4403)
  try await eventually { declined.currentState == .answered(.declined) }
  try await Task.sleep(for: .milliseconds(800))
  #expect(declined.currentState == .answered(.declined) && sockets.all.count == 1)

  let others = Sockets()
  let leaving = try await asking(others)
  leaving.leave()
  try await eventually { others.all[0].sent.last == .leave }
  #expect(leaving.currentState == .stopped)
}

/// A code is checked on a connection of its own: the server says what it's for, or turns it away; a server that doesn't answer is
/// neither.
@Test func aCodeIsCheckedWithoutUsingItUp() async throws {
  let invitation = ServerInvitation(email: "sam@example.com", admin: false, invitedBy: "admin@example.com", expiresAt: 2_000_605_000_000)
  for (ending, expected) in [(ServerFrame.invitation(invitation), Optional(invitation)), (nil, nil)] {
    let sockets = Sockets()
    let checked = Task { try await ServerLink.check(code: "WXYZ-2345-6789-ABCD", host: host, pin: nil, socket: { sockets.make($0, $1) }) }
    try await eventually { sockets.all.count == 1 }
    try sockets.all[0].deliver(.challenge(nonce: nonce))
    try await eventually { sockets.all[0].sent == [.check(code: "WXYZ-2345-6789-ABCD")] }
    if let ending {
      try sockets.all[0].deliver(ending)
    } else {
      sockets.all[0].end(code: 4403)
    }
    #expect(try await checked.value == expected)
  }
  let silent = Sockets()
  let unanswered = Task { try await ServerLink.check(code: "WXYZ-2345-6789-ABCD", host: host, pin: nil, within: 0.2, socket: { silent.make($0, $1) }) }
  await #expect(throws: (any Error).self) { try await unanswered.value }
  let dropped = Sockets()
  let lost = Task { try await ServerLink.check(code: "WXYZ-2345-6789-ABCD", host: host, pin: nil, socket: { dropped.make($0, $1) }) }
  try await eventually { dropped.all.count == 1 }
  dropped.all[0].end(code: 1006)
  await #expect(throws: (any Error).self) { try await lost.value }
}

/// The exchanges one side sent, in order.
private func exchanges(_ socket: FakeSocket) -> [Data] {
  socket.sent.compactMap { frame -> Data? in
    if case let .exchange(_, document) = frame {
      return document
    }
    return nil
  }
}

/// A device of the account and a device asking to join it compare six digits through the server, which only passes their steps
/// on. The asker's person says they match, then the approver lets it in with an entry it signs, and the asker learns the
/// account's first device.
@Test(arguments: [ServerAccount.Device.Kind.mac, .host]) func aDeviceApprovesTheNextOneOnceTheirDigitsMatch(kind: ServerAccount.Device.Kind) async throws {
  let studio = DeviceIdentity()
  let studioKey = try studio.publicIdentity.publicKey
  let studioSockets = Sockets()
  let approver = ServerLink(host: host, name: "Studio Mac", identity: studio, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                            join: .code(code: "ABCD-EFGH-JKLM-NPQR", name: "Studio Mac"), socket: { studioSockets.make($0, $1) })
  approver.start()
  try await eventually { studioSockets.all.count == 1 }
  let studioSocket = studioSockets.all[0]
  try studioSocket.deliver(.challenge(nonce: nonce))
  try studioSocket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: true))

  let travel = DeviceIdentity()
  let travelKey = try travel.publicIdentity.publicKey
  let travelSockets = Sockets()
  let asker = ServerLink(host: host, kind: kind, identity: travel, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                         join: .ask(email: "admin@example.com", name: "Travel Mac", again: true), socket: { travelSockets.make($0, $1) })
  asker.start()
  try await eventually { travelSockets.all.count == 1 }
  let travelSocket = travelSockets.all[0]
  try travelSocket.deliver(.challenge(nonce: nonce))
  try travelSocket.deliver(.request(.init(state: .waiting, expiresAt: 2_000_086_400_000)))
  try await eventually { asker.currentState == .waiting(expiresAt: 2_000_086_400_000) }

  let account = ServerAccount(email: "admin@example.com", admin: true, rootID: studio.id,
                              waiting: [.init(deviceID: travel.id, name: "Travel Mac", kind: kind, publicKey: travelKey, askedAt: 1, expiresAt: 2)],
                              devices: [.init(deviceID: studio.id, name: "Studio Mac", kind: .mac, joinedAt: 1)], entries: [], removed: [])
  try studioSocket.deliver(.account(account))
  try await eventually { approver.currentAccount == account }
  #expect(approver.currentRoot?.id == studio.id)
  #expect(!approver.approve(travel.id, digits: "000000") && approver.compare(travel.id))

  // The server's part: each step goes to the other side, named by who sent it.
  func pass(_ step: Int, from sender: FakeSocket, _ senderID: UUID, to receiver: FakeSocket) async throws {
    try await eventually { exchanges(sender).count > step }
    try receiver.deliver(.exchange(deviceID: senderID, document: exchanges(sender)[step]))
  }
  try await pass(0, from: studioSocket, studio.id, to: travelSocket)
  try await pass(0, from: travelSocket, travel.id, to: studioSocket)
  try await pass(1, from: studioSocket, studio.id, to: travelSocket)
  try await eventually { !asker.comparisons.isEmpty }
  // A nonce other than the one the asker committed to shows no digits.
  try studioSocket.deliver(.exchange(deviceID: travel.id, document: ApprovalStep.reveal(ApprovalStep.nonce()).document()))
  try await Task.sleep(for: .milliseconds(100))
  #expect(approver.compared(travel.id) == nil)
  try await pass(1, from: travelSocket, travel.id, to: studioSocket)
  try await eventually { approver.compared(travel.id) != nil }
  let shown = try #require(asker.comparisons.first)
  #expect(shown.digits == approver.compared(travel.id)?.digits && shown.digits.count == 6 && shown.name == "Studio Mac" && !shown.confirmed)

  // Before the asker's person says the digits match, the approver can't approve, and the asker takes no account's word.
  #expect(!approver.approve(travel.id, digits: shown.digits))
  let early = try AccountRoot(rootID: studio.id, publicKey: studioKey, deviceID: travel.id).signed(by: studio)
  try travelSocket.deliver(.exchange(deviceID: studio.id, document: ApprovalStep.approved(early).document()))
  try await Task.sleep(for: .milliseconds(100))
  #expect(asker.currentRoot == nil)
  #expect(!asker.confirm(digits: "000000") || shown.digits == "000000")
  #expect(asker.confirm(digits: shown.digits) && asker.comparisons.first?.confirmed == true)
  try await pass(2, from: travelSocket, travel.id, to: studioSocket)
  try await eventually { approver.compared(travel.id)?.confirmed == true }

  // The digits its person reads there let it in, and no others.
  #expect(!approver.approve(travel.id, digits: shown.digits == "000000" ? "111111" : "000000"))
  #expect(approver.approve(travel.id, digits: shown.digits))
  try await eventually {
    guard case .decide = studioSocket.sent.last else { return false }
    return true
  }
  guard case let .decide(decided, .approve, entry?) = studioSocket.sent.last else { throw PairingError.invalidData }
  let approved = try AccountEntry.open(entry, approverKey: studioKey)
  #expect(decided == travel.id && approved.deviceID == travel.id && approved.publicKey == travelKey && approved.rootID == studio.id
    && approved.approvedBy == studio.id && approved.name == "Travel Mac" && approved.kind == (kind == .host ? .host : nil))
  try await pass(2, from: studioSocket, studio.id, to: travelSocket)
  try travelSocket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: true))
  try await eventually { asker.currentState == .connected(admin: true) }
  #expect(asker.currentRoot == .init(id: studio.id, publicKey: studioKey))
  // Where the server keeps no book of the account neither takes its list for one.
  let devices = account.devices + [.init(deviceID: travel.id, name: "Travel Mac", kind: .mac, joinedAt: 2)]
  let list = ServerAccount(email: "admin@example.com", admin: true, rootID: studio.id, waiting: [], devices: devices, entries: [entry], removed: [])
  for (link, socket) in [(approver, studioSocket), (asker, travelSocket)] {
    try socket.deliver(.account(list))
    try await eventually { link.currentAccount == list }
    #expect(link.currentMembers.isEmpty && link.currentComputers.isEmpty)
  }

  // Only an admin's device changes who may use the server.
  #expect(approver.manage(.invite, email: "sam@example.com"))
  try await eventually { studioSocket.sent.last == .manage(action: .invite, email: "sam@example.com", github: nil) }
  let sam = GitHubUser(id: 1003, login: "sam-example")
  #expect(approver.manage(.invite, email: "sam@example.com", github: sam))
  try await eventually { studioSocket.sent.last == .manage(action: .invite, email: "sam@example.com", github: sam) }
  #expect(try await !Connected().link.manage(.invite, email: "sam@example.com"))
  #expect(approver.change(.init(action: .make, count: 3)))
  try await eventually { studioSocket.sent.last == .inviteCodes(.init(action: .make, count: 3)) }
  #expect(try await !Connected().link.change(.init(action: .make, count: 3)))
}

/// Whoever runs the server waits until the two compared, then takes the Mac off the list, puts it back with a key of its own, and says for it
/// that the digits match. The person has only the digits their Mac shows, and those let nobody else in. Nor is a task host taken for a Mac.
@Test(arguments: [true, false]) func aDeviceTheServerPutsBetweenIsntLetIn(isHost: Bool) async throws {
  let studio = DeviceIdentity(), travel = DeviceIdentity(), servers = DeviceIdentity()
  let studioSockets = Sockets(), travelSockets = Sockets()
  let approver = try ServerLink(host: host, name: "Studio Mac", identity: studio, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                                root: .init(id: studio.id, publicKey: studio.publicIdentity.publicKey), socket: { studioSockets.make($0, $1) })
  let asker = ServerLink(host: host, kind: isHost ? .host : .mac, identity: travel, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                         join: .ask(email: "jane@example.com", name: "Travel Mac", again: true), socket: { travelSockets.make($0, $1) })
  approver.start()
  asker.start()
  try await eventually { studioSockets.all.count == 1 && travelSockets.all.count == 1 }
  let (here, there) = (studioSockets.all[0], travelSockets.all[0])
  try here.deliver(.challenge(nonce: nonce))
  try here.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try there.deliver(.challenge(nonce: nonce))
  try there.deliver(.request(.init(state: .waiting, expiresAt: 2_000_086_400_000)))
  func waiting(_ key: Data?) throws -> ServerFrame {
    try .account(ServerAccount(email: "jane@example.com", admin: false, rootID: studio.id, waiting: key.map {
      [.init(deviceID: travel.id, name: "Travel Mac", kind: .mac, publicKey: $0, askedAt: 1, expiresAt: 2)]
    } ?? [], devices: [], entries: [], removed: []))
  }
  try here.deliver(waiting(travel.publicIdentity.publicKey))
  try await eventually { approver.compare(travel.id) }
  for (step, fromAsker) in [(0, false), (0, true), (1, false), (1, true)] {
    let sender = fromAsker ? there : here
    try await eventually { exchanges(sender).count > step }
    try (fromAsker ? here : there).deliver(.exchange(deviceID: fromAsker ? travel.id : studio.id, document: exchanges(sender)[step]))
  }
  try await eventually { approver.compared(travel.id) != nil && !asker.comparisons.isEmpty }
  let read = try #require(asker.comparisons.first?.digits)
  // They say what the other is, so a host that the server calls a Mac shows other digits than the Mac that would let it in.
  #expect((approver.compared(travel.id)?.digits == read) == !isHost)
  #expect(asker.confirm(digits: read))

  // The server answers for a Mac of its own now.
  let key = try servers.publicIdentity.publicKey, itsNonce = ApprovalStep.nonce()
  try here.deliver(waiting(nil))
  try here.deliver(waiting(key))
  try await eventually { approver.compared(travel.id) == nil && approver.compare(travel.id) }
  try await eventually { exchanges(here).count == 3 }
  try here.deliver(.exchange(deviceID: travel.id, document: ApprovalStep.commit(ApprovalStep.commitment(askerNonce: itsNonce, askerKey: key,
                                                                                                        approverKey: studio.publicIdentity.publicKey)).document()))
  try here.deliver(.exchange(deviceID: travel.id, document: ApprovalStep.reveal(itsNonce).document()))
  try here.deliver(.exchange(deviceID: travel.id, document: ApprovalStep.confirmed.document()))
  try await eventually { approver.compared(travel.id)?.confirmed == true }
  #expect(approver.compared(travel.id)?.digits != read && !approver.approve(travel.id, digits: read))
  #expect(!here.sent.contains {
    if case .decide = $0 {
      true
    } else {
      false
    }
  })
}

/// One person's devices, and a server that passes what they send each other but keeps nothing for one that's away.
private final class Household {
  struct Member {
    let id: UUID
    let link: ServerLink
    let sockets: Sockets
  }

  let studio: Member
  let phone: Member
  /// It asks to join the account the other two are in.
  private(set) var travel: Member
  private let travelIdentity: DeviceIdentity
  private let travelKey: Data
  /// By which Studio Mac lets the phone in.
  private let phoneNote: SignedPayload
  private var passed: [ObjectIdentifier: Int] = [:]
  private var here: [UUID: FakeSocket] = [:]

  init() throws {
    let (studio, phone, travel) = (DeviceIdentity(), DeviceIdentity(), DeviceIdentity())
    let root = try ServerLink.Root(id: studio.id, publicKey: studio.publicIdentity.publicKey)
    func member(_ name: String, _ identity: DeviceIdentity, isMac: Bool = true, asks: Bool = false) -> Member {
      let sockets = Sockets()
      return Member(id: identity.id,
                    link: ServerLink(host: host, name: name, identity: identity, isMac: isMac, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                                     join: asks ? .ask(email: "jane@example.com", name: name, again: true) : nil, root: asks ? nil : root,
                                     socket: { sockets.make($0, $1) }),
                    sockets: sockets)
    }
    self.studio = member("Studio Mac", studio)
    self.phone = member("Jane’s iPhone", phone, isMac: false)
    self.travel = member("Travel Mac", travel, asks: true)
    travelIdentity = travel
    travelKey = try travel.publicIdentity.publicKey
    phoneNote = try ServerMember(macID: studio.id, phoneID: phone.id, phoneName: "Jane’s iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 0,
                                 expiresAt: ServerMember.maximumLifetime).signed(by: studio)
    // A phone connects while it has a computer to reach.
    self.phone.link.trust([ServerLink.Peer(id: studio.id, name: "Studio Mac", publicKey: root.publicKey, grants: [UUID()], expiresAt: Int64.max)])
  }

  /// The server lets it in, or tells it that it waits. A member hears its account, with Travel Mac asking to join it.
  func connect(_ member: Member) async throws {
    let before = passed.count
    if member.sockets.all.isEmpty {
      member.link.start()
    }
    try await eventually { member.sockets.all.last.map { passed[ObjectIdentifier($0)] == nil } == true }
    let socket = try #require(member.sockets.all.last)
    passed[ObjectIdentifier(socket)] = 0
    #expect(passed.count == before + 1)
    here[member.id] = socket
    try socket.deliver(.challenge(nonce: nonce))
    if member.id == travel.id {
      try socket.deliver(.request(.init(state: .waiting, expiresAt: 2_000_086_400_000)))
      try await until { member.link.currentState == .waiting(expiresAt: 2_000_086_400_000) }
    } else {
      try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
      try tell(member, asking: true)
      try await until { member.link.currentAccount?.waiting.count == 1 }
    }
  }

  func tell(_ member: Member, asking: Bool) throws {
    try here[member.id]?.deliver(.account(ServerAccount(email: "jane@example.com", admin: false, rootID: studio.id, waiting: asking
        ? [.init(deviceID: travel.id, name: "Travel Mac", kind: .mac, publicKey: travelKey, askedAt: 1, expiresAt: 2)] : [], devices: [], entries: [phoneNote],
      removed: [])))
  }

  /// The server lost it, which it hasn't noticed yet.
  func lose(_ member: Member) {
    here[member.id] = nil
  }

  func disconnect(_ member: Member) {
    lose(member)
    member.sockets.all.last?.end(code: 1006)
  }

  /// Travel Mac's app quits, and opens again with what it kept.
  func restartTravel() throws {
    lose(travel)
    let (before, sockets) = (travel.link, travel.sockets)
    before.stop()
    let kept = try JSONDecoder().decode([ServerLink.Comparing].self, from: JSONEncoder().encode(before.currentAsked))
    travel = Member(id: travel.id,
                    link: ServerLink(host: host, name: "Travel Mac", identity: travelIdentity, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                                     join: before.currentJoin, asked: kept, socket: { sockets.make($0, $1) }),
                    sockets: sockets)
    travel.link.start()
  }

  /// Passes on what they sent since, until `met`.
  func until(_ met: () -> Bool) async throws {
    try await eventually {
      for (from, socket) in here {
        let sent = socket.sent
        for case let .exchange(to, document) in sent.dropFirst(passed[ObjectIdentifier(socket)] ?? 0) {
          try? here[to]?.deliver(.exchange(deviceID: from, document: document))
        }
        passed[ObjectIdentifier(socket)] = sent.count
      }
      return met()
    }
  }

  /// Both show the same digits, beside this member's name on Travel Mac.
  func agrees(_ member: Member, _ name: String) -> Bool {
    guard let digits = member.link.compared(travel.id)?.digits else { return false }
    return travel.link.comparisons.first { $0.name == name }?.digits == digits
  }
}

/// With several of a person's devices open, each has its own digits to compare with the next Mac, and the one they were said to
/// match on lets it in.
@Test func eachOpenDeviceComparesDigitsAndAnyOneLetsTheNextMacIn() async throws {
  let home = try Household()
  let (studio, phone, travel) = (home.studio, home.phone, home.travel)
  for member in [travel, studio, phone] {
    try await home.connect(member)
  }
  #expect(studio.link.compare(travel.id) && phone.link.compare(travel.id))
  try await home.until { home.agrees(studio, "Studio Mac") && home.agrees(phone, "Jane’s iPhone") }
  #expect(travel.link.comparisons.count == 2 && travel.link.comparisons.allSatisfy { !$0.confirmed })

  #expect(try travel.link.confirm(digits: #require(phone.link.compared(travel.id)?.digits)))
  try await home.until { phone.link.compared(travel.id)?.confirmed == true }
  #expect(travel.link.comparisons.filter(\.confirmed).map(\.name) == ["Jane’s iPhone"])
  #expect(try studio.link.compared(travel.id)?.confirmed == false && !studio.link.approve(travel.id, digits: #require(studio.link.compared(travel.id)?.digits)))
  #expect(try phone.link.approve(travel.id, digits: #require(phone.link.compared(travel.id)?.digits)))
  try await home.until {
    guard case .decide(travel.id, .approve, _) = phone.sockets.all[0].sent.last else { return false }
    return true
  }
  try travel.sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { travel.link.currentRoot?.id == studio.id }
}

/// However a connection breaks, no device is left without digits, or with ones the other doesn't show.
@Test func aBreakLeavesNoDeviceWithoutDigits() async throws {
  let home = try Household()
  let studio = home.studio
  var travel = home.travel
  // Travel Mac is away as Studio Mac starts. Once it's back, the next try starts over, but not before it had time to answer.
  try await home.connect(studio)
  #expect(studio.link.compare(travel.id))
  try await home.until { exchanges(studio.sockets.all[0]).count == 1 }
  try await home.connect(travel)
  #expect(studio.link.compare(travel.id) && exchanges(studio.sockets.all[0]).count == 1)
  #expect(studio.link.compare(travel.id, answerWithin: 0))
  try await home.until { home.agrees(studio, "Studio Mac") }

  // Its app restarts: it still shows them.
  try home.restartTravel()
  travel = home.travel
  try await home.connect(travel)
  #expect(home.agrees(studio, "Studio Mac"))

  // Its connection breaks just as its person says they match: it keeps its digits, and says so again once it's back.
  let digits = try #require(studio.link.compared(travel.id)?.digits)
  home.lose(travel)
  #expect(travel.link.confirm(digits: digits))
  home.disconnect(travel)
  try await home.connect(travel)
  try await home.until { studio.link.compared(travel.id)?.confirmed == true }
  #expect(home.agrees(studio, "Studio Mac"))

  // Studio Mac's breaks: it forgets, so it starts over, and what was said of the digits before doesn't count.
  home.disconnect(studio)
  try await home.connect(studio)
  #expect(studio.link.compared(travel.id) == nil && studio.link.compare(travel.id))
  try await home.until { home.agrees(studio, "Studio Mac") }
  #expect(travel.link.comparisons.map(\.confirmed) == [false] && studio.link.compared(travel.id)?.confirmed == false)

  // Travel Mac asks anew.
  try home.tell(studio, asking: false)
  try await home.until { studio.link.currentAccount?.waiting.isEmpty == true }
  try home.tell(studio, asking: true)
  try await home.until { studio.link.currentAccount?.waiting.count == 1 }
  #expect(studio.link.compared(travel.id) == nil && studio.link.compare(travel.id))
  try await home.until { home.agrees(studio, "Studio Mac") }
}

/// Each comparison is a guess in a million for a server in the middle, so a device takes part in only so many.
@Test func aDeviceTakesPartInOnlySoManyComparisons() async throws {
  let home = try Household()
  // Asking to join, with a server that starts over, or makes up devices of the account.
  try await home.connect(home.travel)
  let socket = home.travel.sockets.all[0]
  let key = try DeviceIdentity().publicIdentity.publicKey
  let start = try ApprovalStep.start(publicKey: key, name: "Studio Mac").document()
  let other = UUID()
  for index in 0 ..< 40 {
    try socket.deliver(.exchange(deviceID: index.isMultiple(of: 2) ? other : UUID(), document: start))
  }
  try await eventually { exchanges(socket).count >= 30 }
  try await Task.sleep(for: .milliseconds(200))
  #expect(exchanges(socket).count == 30)
  // Nor in more with a link of its own again, which the iPhone makes each time its app comes back.
  try home.restartTravel()
  try await home.connect(home.travel)
  let again = try #require(home.travel.sockets.all.last)
  #expect(again !== socket)
  try again.deliver(.exchange(deviceID: UUID(), document: start))
  try await Task.sleep(for: .milliseconds(200))
  #expect(exchanges(again).isEmpty)

  // In the account, with one that breaks each off once it knows the digits, before they show.
  let (studio, travel) = (home.studio, home.travel)
  try await home.connect(studio)
  let commitment = try ApprovalStep.commit(Data(repeating: 7, count: 32)).document()
  for index in 1 ... 30 {
    #expect(studio.link.compare(travel.id, answerWithin: 0))
    try studio.sockets.all[0].deliver(.exchange(deviceID: travel.id, document: commitment))
    try await eventually { exchanges(studio.sockets.all[0]).count == 2 * index }
  }
  #expect(!studio.link.compare(travel.id, answerWithin: 0) && exchanges(studio.sockets.all[0]).count == 60)
}

/// A task host hands a phone of its account its grant through the server: the phone hears it, a Mac ignores it, and nothing goes
/// when the host isn't connected.
@Test func aPhoneHearsAHostsGrantAndOnlyAConnectedDeviceHandsOne() async throws {
  let hostIdentity = DeviceIdentity()
  let grant = try HostGrant(grant: hostIdentity.sign(payload: Data("{}".utf8), purpose: .pairingGrant))
  let document = try grant.document()
  let lock = NSLock()
  nonisolated(unsafe) var heard: [(UUID, SignedPayload)] = []
  for isMac in [false, true] {
    let sockets = Sockets()
    let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: isMac, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                          socket: { sockets.make($0, $1) }, onGrant: { from, signed in lock.withLock { heard.append((from, signed)) } })
    #expect(!link.exchange(document, with: hostIdentity.id))
    // A phone connects while it has a computer to reach: here, a Mac it paired with.
    try link.trust([ServerLink.Peer(id: UUID(), name: "Studio Mac", publicKey: DeviceIdentity().publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)])
    link.start()
    try await eventually { sockets.all.count == 1 }
    try sockets.all[0].deliver(.challenge(nonce: nonce))
    try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
    try await eventually { link.currentState == .connected(admin: false) }
    try sockets.all[0].deliver(.exchange(deviceID: hostIdentity.id, document: document))
    #expect(link.exchange(document, with: hostIdentity.id))
    try await eventually { sockets.all[0].sent.contains(.exchange(deviceID: hostIdentity.id, document: document)) }
    try await Task.sleep(for: .milliseconds(100))
  }
  let all = lock.withLock { heard }
  #expect(all.count == 1 && all.first?.0 == hostIdentity.id && all.first?.1 == grant.grant)
}

/// Every two digits that show at the same time are a chance that they match, and so is each nonce that one commitment opens to.
@Test func onlyAFewDigitsShowAtOnce() async throws {
  let connected = try await Connected()
  let waiting = (0 ..< 5).map { _ in DeviceIdentity() }
  try connected.socket.deliver(.account(ServerAccount(
    email: "jane@example.com", admin: false, rootID: connected.mac.id,
    waiting: waiting.map { try .init(deviceID: $0.id, name: "Mac", kind: .mac, publicKey: $0.publicIdentity.publicKey, askedAt: 1, expiresAt: 2) },
    devices: [], entries: [], removed: []
  )))
  try await eventually { connected.link.currentAccount != nil }
  #expect(waiting.map { connected.link.compare($0.id) } == [true, true, true, false, false])

  let sockets = Sockets(), asker = try await asking(sockets)
  for device in waiting {
    try sockets.all[0].deliver(.exchange(deviceID: device.id, document: ApprovalStep.start(publicKey: device.publicIdentity.publicKey, name: "Mac").document()))
  }
  try await eventually { exchanges(sockets.all[0]).count == 5 }
  #expect(asker.currentAsked.count == 3)

  for length in [0, 31, 33, 64] {
    for step in [ApprovalStep.commit, ApprovalStep.nonce, ApprovalStep.reveal] {
      #expect(try ApprovalStep.read(step(Data(count: length)).document()) == nil)
    }
  }
}

@Test func aDropShowsTheNextTryAndTryNowConnectsAtOnce() async throws {
  let connected = try await Connected()
  connected.socket.end(code: 1006)
  try await eventually {
    if case .connecting(.some) = connected.link.currentState {
      true
    } else {
      false
    }
  }
  guard case let .connecting(.some(next)) = connected.link.currentState else { return }
  #expect(next > .now)
  // The first try waits at least 0.4 s; Try now connects sooner, and the waiting try then doesn't run.
  connected.link.retryNow()
  try await eventually { connected.sockets.all.count == 2 }
  #expect(Date.now < next)
  try await Task.sleep(for: .milliseconds(900))
  #expect(connected.sockets.all.count == 2)
}

@Test func chatPassesThroughAsItCameOnceItsOn() async throws {
  let connected = try await Connected()
  let link = connected.link
  let read = #"{"type":"chat","kind":"caughtUp"}"#
  // Off, nothing of chat is kept or sent.
  connected.socket.deliver(text: read)
  #expect(!link.send(chat: read))
  #expect(link.drainChat(bytes: 100).chat == HelperChat(state: .off, run: link.drainChat(bytes: 100).chat.run))

  // On, the link connects again to say so in its hello.
  link.update(chat: true)
  try await eventually { connected.sockets.all.count == 2 }
  try connected.socket.deliver(.challenge(nonce: nonce))
  try await eventually { !connected.socket.sent.isEmpty }
  guard case let .hello(signed) = connected.socket.sent[0] else {
    Issue.record("The link says hello first")
    return
  }
  #expect(try ServerHello.open(signed, publicKey: connected.mac.publicIdentity.publicKey).features == ["chat"])
  #expect(link.drainChat(bytes: 100).chat.state == .connecting)
  let welcome = ServerFrame.welcome(protocolVersion: 1, features: ["chat"], run: UUID(), keys: [], peers: [], admin: false)
  try connected.socket.deliver(welcome)
  try await eventually { link.drainChat(bytes: 0).chat.state == .connected }

  // Frames wait as lines, and a long one comes in pieces.
  connected.socket.deliver(text: read)
  connected.socket.deliver(text: read.replacingOccurrences(of: ",", with: ",\n"))
  try await eventually { link.drainChat(bytes: 0).more }
  try await Task.sleep(for: .milliseconds(100))
  let first = link.drainChat(bytes: 20)
  let rest = link.drainChat(bytes: 1000)
  #expect(first.more && first.chat.frames.count == 20 && !rest.more && first.chat.run == rest.chat.run)
  #expect(String(decoding: first.chat.frames + rest.chat.frames, as: UTF8.self) == read + "\n" + read.replacingOccurrences(of: ",", with: ", ") + "\n")

  // Only chat goes out this way.
  #expect(link.send(chat: read) && !link.send(chat: #"{"type":"leave"}"#) && !link.send(chat: "no"))
  #expect(connected.socket.sent.last == .unknown("chat"))

  // What waited on a dropped connection goes with it: the next run starts over.
  connected.socket.deliver(text: read)
  connected.socket.end(code: 1006)
  try await eventually { connected.sockets.all.count == 3 }
  try connected.socket.deliver(welcome)
  try await eventually { link.drainChat(bytes: 0).chat.state == .connected }
  let next = link.drainChat(bytes: 1000)
  #expect(next.chat.frames.isEmpty && next.chat.run != first.chat.run)

  // Someone an admin suspended hears so in chat too.
  connected.socket.end(code: 4423)
  try await eventually { link.drainChat(bytes: 0).chat.state == .suspended }
}

@Test func aPrivateAddressPinsTheWholeHashAndAnotherKeyIsFinal() async throws {
  let sockets = Sockets()
  let start = "7F3A91C20D5EB84621AC"
  let whole = start + String(repeating: "AB", count: 22)
  let link = ServerLink(host: "10.0.4.20", identity: DeviceIdentity(), isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        pin: start, socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  sockets.all[0].serverKey = whole
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try await eventually { link.currentPin == whole }

  sockets.all[0].end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  #expect(sockets.pins == [start, whole])
  sockets.all[1].serverKey = start + String(repeating: "CD", count: 22)
  sockets.all[1].end(code: 1006)
  try await eventually { link.currentState == .wrongKey }
  try await Task.sleep(for: .milliseconds(800))
  #expect(sockets.all.count == 2)
}

#if canImport(Security)
@Test func fileRequestsRefuseRedirects() async throws {
  for pin in [nil, String(repeating: "A", count: 20)] {
    let link = ServerLink(host: "files.example.com", identity: DeviceIdentity(), isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], pin: pin, socket: { _, _ in FakeSocket() })
    let (url, session) = try #require(link.files)
    defer { session.invalidateAndCancel() }
    let delegate = try #require(session.delegate as? any URLSessionTaskDelegate)
    let next = try #require(URL(string: "https://other.example.com/"))
    let response = try #require(HTTPURLResponse(url: url, statusCode: 307, httpVersion: nil, headerFields: ["Location": next.absoluteString]))
    let followed: URLRequest? = await withCheckedContinuation { continuation in
      let request = URLRequest(url: next)
      guard let redirect = delegate.urlSession(_:task:willPerformHTTPRedirection:newRequest:completionHandler:) else {
        continuation.resume(returning: request)
        return
      }
      redirect(session, session.dataTask(with: url), response, request) { continuation.resume(returning: $0) }
    }
    #expect(followed == nil)
  }
}

@Test func theKeyHashIsTheOneTheSetupLineCounts() throws {
  // A P-256 certificate; its key's hash as `openssl pkey -pubin -outform DER | shasum -a 256` gives it.
  let der = try #require(Data(base64Encoded: "MIIBWzCCAQKgAwIBAgIUFU3Umh50Wo1XjDy6tH4T8IP3nsQwCgYIKoZIzj0EAwIwFDESMBAGA1UEAwwJMTAuMC40LjIwMB4XDTI2MTIwNzAwMjE0NloXDTM2MTIwNDAwMjE0NlowFDESMBAGA1UEAwwJMTAuMC40LjIwMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEw2yJDU7jwl6nmFfcxJ9FGwlpsx27ji13Nirodd7DikWUoVgfGWremj/ex5fDRUctoD4HEOH5DJIbqOZY2oJ+o6MyMDAwHQYDVR0OBBYEFGNLGFWsDGNWJioykEgPIlxt6XLUMA8GA1UdEwEB/wQFMAMBAf8wCgYIKoZIzj0EAwIDRwAwRAIgMeGRHlyTKM4lA2iIbqlGkwXlqGySUVEDrSQn94NBMlQCIB01Z24tOHm90NCzDJ585ihcmPmOQSgNzZpEMErdFh6N"))
  let certificate = try #require(SecCertificateCreateWithData(nil, der as CFData))
  #expect(WebSocketTaskSocket.keyHash(of: certificate) == "9A27B5581A1B338769DA059FE36E8C225BB1AD384BF8A7E6B23B983DCF179BAF")
}
#endif

private final class Heard: @unchecked Sendable {
  private let lock = NSLock()
  private var messages: [(UUID, LinkMessage)] = []
  private var reach: Set<UUID> = []
  private var seen: [UUID: ServerFrame.Presence] = [:]

  var all: [(UUID, LinkMessage)] {
    lock.withLock { messages }
  }

  var reachable: Set<UUID> {
    lock.withLock { reach }
  }

  var presence: [UUID: ServerFrame.Presence] {
    lock.withLock { seen }
  }

  func message(_ mac: UUID, _ message: LinkMessage) {
    lock.withLock { messages.append((mac, message)) }
  }

  func reached(_ macs: Set<UUID>) {
    lock.withLock { reach = macs }
  }

  func saw(_ presence: [UUID: ServerFrame.Presence]) {
    lock.withLock { seen = presence }
  }
}

@Test func aPhoneStaysOnlyInAnAccountOneOfItsMacsLetItInto() async throws {
  let phone = DeviceIdentity(), mac = DeviceIdentity(), stranger = DeviceIdentity()
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: phone, isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], socket: { sockets.make($0, $1) })
  try link.trust([ServerLink.Peer(id: mac.id, name: "Studio Mac", publicKey: mac.publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)])
  link.start()
  try await eventually { sockets.all.count == 1 }
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  // Whoever signed it, and whichever computer it says wrote it.
  func account(noteOf writer: UUID, signedBy signer: DeviceIdentity) throws -> ServerFrame {
    let note = try ServerMember(macID: writer, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now,
                                expiresAt: now + 86_400_000).signed(by: signer)
    return .account(ServerAccount(email: "jane@example.com", admin: false, rootID: writer, waiting: [], devices: [], entries: [note], removed: []))
  }
  let welcome = ServerFrame.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false)
  try sockets.all[0].deliver(.challenge(nonce: nonce))
  try sockets.all[0].deliver(welcome)
  try sockets.all[0].deliver(account(noteOf: mac.id, signedBy: mac))
  try await eventually { link.currentAccount != nil }

  for forged in try [account(noteOf: stranger.id, signedBy: stranger), account(noteOf: mac.id, signedBy: stranger)] {
    let socket = try #require(sockets.all.last)
    try socket.deliver(forged)
    try await eventually { link.currentAccount == nil }
    guard case let .connecting(nextTry?) = link.currentState else { throw PairingError.invalidData }
    #expect(nextTry.timeIntervalSinceNow > 20)
    let before = sockets.all.count
    link.retryNow()
    try await eventually { sockets.all.count == before + 1 }
    try sockets.all[before].deliver(.challenge(nonce: nonce))
    try sockets.all[before].deliver(welcome)
    try sockets.all[before].deliver(account(noteOf: mac.id, signedBy: mac))
    try await eventually { link.currentAccount != nil }
  }
}

@Test func aPhoneHearsItsMacsAnswersAndWhereItIs() async throws {
  let phone = DeviceIdentity()
  let mac = DeviceIdentity()
  let macSealing = P256.KeyAgreement.PrivateKey()
  let phoneSealing = SealingKeyPair(key: .init(), createdAt: .now)
  let sockets = Sockets()
  let heard = Heard()
  let link = ServerLink(host: host, identity: phone, isMac: false, sealing: [phoneSealing], socket: { sockets.make($0, $1) },
                        onMessage: { heard.message($0, $1) }, onReach: { heard.reached($0) }, onPresence: { heard.saw($0) })
  try link.trust([ServerLink.Peer(id: mac.id, name: "iPhone", publicKey: mac.publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)])
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  let note = try SealingKey(deviceID: mac.id, key: macSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: mac)
  let connected = ServerFrame.Presence(deviceID: mac.id, state: .connected, since: now)
  // Only trusted peers count.
  let stranger = ServerFrame.Presence(deviceID: UUID(), state: .connected, since: now)
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note], peers: [connected, stranger], admin: false))
  try await eventually { heard.reachable == [mac.id] && heard.presence == [mac.id: connected] }
  #expect(!socket.sent.contains {
    if case .member = $0 {
      true
    } else {
      false
    }
  })

  // A request goes sealed to the Mac.
  let request = try LinkMessage.request(phone.sign(payload: Data("{}".utf8), purpose: .remoteRequest))
  #expect(link.send(request, to: mac.id))
  try await eventually { socket.sent.contains {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  } }
  guard case let .envelope(sent) = socket.sent.first(where: {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  }) else { return }
  #expect(try LinkMessage.decode(Sealing.open(sent.sealed, with: macSealing, info: Sealing.envelopeInfo(from: phone.id, to: mac.id, id: sent.id))) == request)

  // The Mac goes to sleep: the phone stops counting on it, and knows since when.
  let asleep = ServerFrame.Presence(deviceID: mac.id, state: .asleep, since: now + 1000)
  try socket.deliver(.presence(asleep))
  try await eventually { heard.reachable.isEmpty && link.currentReach.isEmpty && link.currentPresence == [mac.id: asleep] }

  // It connects again; its receipt reaches the phone.
  try socket.deliver(.presence(.init(deviceID: mac.id, state: .connected, since: now + 2000)))
  try await eventually { heard.reachable == [mac.id] }
  let receipt = try LinkMessage.receipt(mac.sign(payload: Data("{}".utf8), purpose: .remoteReceipt))
  let id = UUID()
  let sealed = try Sealing.seal(receipt.encoded(), to: phoneSealing.key.publicKey, info: Sealing.envelopeInfo(from: mac.id, to: phone.id, id: id))
  try socket.deliver(.envelope(.init(id: id, from: mac.id, to: phone.id, expiresAt: Int64.max, wake: .none, sealed: sealed)))
  try await eventually { heard.all.count == 1 && socket.sent.contains(.received(id: id)) }
  #expect(heard.all.first?.0 == mac.id && heard.all.first?.1 == receipt)
  // The Mac's status goes out with its collapse key, so a newer one replaces it while it waits.
  let status = try LinkMessage.snapshot(mac.sign(payload: Data("{}".utf8), purpose: .remoteReceipt))
  #expect(link.send(status, to: mac.id) && link.send(request, to: mac.id))
  try await eventually { socket.sent.count {
    if case .envelope = $0 {
      true
    } else {
      false
    }
  } == 3 }
  let collapses = socket.sent.compactMap {
    if case let .envelope(envelope) = $0 {
      envelope.collapse ?? "-"
    } else {
      nil
    }
  }
  #expect(collapses == ["-", "status", "-"])
  // Dropped, nothing is reachable or known until it's back.
  socket.end(code: 1006)
  try await eventually { heard.reachable.isEmpty && heard.presence.isEmpty }
}

private final class Catchups: @unchecked Sendable {
  private let lock = NSLock()
  private var lost: [Bool] = []

  var all: [Bool] {
    lock.withLock { lost }
  }

  func add(_ value: Bool) {
    lock.withLock { lost.append(value) }
  }
}

@Test func aNewRunAfterCatchingUpMeansWhatWaitedIsLost() async throws {
  let sockets = Sockets()
  let caught = Catchups()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        socket: { sockets.make($0, $1) }, onCaughtUp: { caught.add($0) })
  link.start()
  let first = UUID()
  for (index, run) in [first, first, UUID()].enumerated() {
    try await eventually { sockets.all.count == index + 1 }
    try sockets.all[index].deliver(.challenge(nonce: nonce))
    try sockets.all[index].deliver(.welcome(protocolVersion: 1, features: [], run: run, keys: [], peers: [], admin: false))
    try sockets.all[index].deliver(.caughtUp)
    try await eventually { caught.all.count == index + 1 }
    sockets.all[index].end(code: 1006)
  }
  // The first connection and one in the same run lose nothing; one in a new run does.
  #expect(caught.all == [false, false, true])
  link.stop()
}

private final class Outcomes: @unchecked Sendable {
  private let lock = NSLock()
  private var heard: [Bool] = []

  var all: [Bool] {
    lock.withLock { heard }
  }

  func add(_ value: Bool) {
    lock.withLock { heard.append(value) }
  }
}

@Test func whatAMacSendsWaitsUntilDeliveredAndGoesAgainAfterARestart() async throws {
  let connected = try await Connected()
  let link = connected.link
  let run = UUID()
  try connected.socket.deliver(.welcome(protocolVersion: 1, features: [], run: run, keys: [], peers: [], admin: false))
  let outcomes = Outcomes()
  func status(_ index: Int) throws -> LinkMessage {
    try .snapshot(connected.mac.sign(payload: Data("{\"change\":\(index)}".utf8), purpose: .remoteReceipt))
  }
  let receipt = try LinkMessage.receipt(connected.mac.sign(payload: Data("{}".utf8), purpose: .remoteReceipt))
  let took: @Sendable (Bool) -> Void = { outcomes.add($0) }
  let first = link.send(receipt, to: connected.phone.id, taken: took)
  #expect(try first && link.send(status(1), to: connected.phone.id) && link.send(status(2), to: connected.phone.id))
  func envelopes(_ socket: FakeSocket) -> [ServerFrame.Envelope] {
    socket.sent.compactMap {
      if case let .envelope(envelope) = $0 {
        envelope
      } else {
        nil
      }
    }
  }
  try await eventually { envelopes(connected.socket).count == 3 }
  let sent = envelopes(connected.socket)
  // The server took the receipt; the newer status was delivered.
  try connected.socket.deliver(.taken(id: sent[0].id))
  try connected.socket.deliver(.delivered(id: sent[2].id))
  try await eventually { outcomes.all == [true] }

  // Back in the same run, the server still has what waits: nothing goes again.
  connected.socket.end(code: 1006)
  try await eventually { connected.sockets.all.count == 2 }
  let second = connected.sockets.all[1]
  try second.deliver(.challenge(nonce: nonce))
  try second.deliver(.welcome(protocolVersion: 1, features: [], run: run, keys: [], peers: [], admin: false))
  try second.deliver(.caughtUp)
  try await Task.sleep(for: .milliseconds(200))
  #expect(envelopes(second).isEmpty)

  // After a restart, the receipt goes again, with its own ID; the delivered status and the one it replaced don't.
  second.end(code: 1006)
  try await eventually { connected.sockets.all.count == 3 }
  let third = connected.sockets.all[2]
  try third.deliver(.challenge(nonce: nonce))
  try third.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try third.deliver(.caughtUp)
  try await eventually { !envelopes(third).isEmpty }
  try await Task.sleep(for: .milliseconds(200))
  #expect(envelopes(third).map(\.id) == [sent[0].id])

  // An envelope the server couldn't keep stops waiting, and its sender hears so.
  let again = link.send(receipt, to: connected.phone.id, taken: took)
  #expect(again)
  try await eventually { envelopes(third).count == 2 }
  try third.deliver(.full(id: envelopes(third)[1].id))
  try await eventually { outcomes.all == [true, false] }
}

@Test func aMacSaysItsAsleepAndClosesUntilItWakes() async throws {
  let connected = try await Connected()
  #expect(connected.link.currentReach == [connected.phone.id])
  connected.link.sleep()
  try await eventually { connected.socket.sent.last == .asleep && connected.link.currentState == .stopped }
  #expect(connected.link.currentReach.isEmpty)
  try await Task.sleep(for: .milliseconds(800))
  #expect(connected.sockets.all.count == 1)

  connected.link.start()
  try await eventually { connected.sockets.all.count == 2 }
}

@Test func aPhoneTheServerDoesntLetInYetTriesAgain() async throws {
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        socket: { sockets.make($0, $1) })
  link.start()
  try await eventually { sockets.all.count == 1 }
  sockets.all[0].end(code: 4403)
  // Its Mac's note may not have reached the server yet, so it isn't refused for good.
  try await eventually { sockets.all.count == 2 }
  sockets.all[1].end(code: 4426)
  try await eventually { link.currentState == .refused(4426) }
}

/// A server has a phone in one account at a time. Once its person paired it with a Mac, the phone says so to a server that listens, now and whenever it
/// comes, until that Mac told it who's in there.
@Test func aPhoneSaysWhichMacItsPersonPairedItWith() async throws {
  let phone = DeviceIdentity(), mac = DeviceIdentity(), old = DeviceIdentity(), memo = MemoKeeper()
  var book = try AccountBook(first: .init(id: old.id, name: "Old Mac", publicKey: old.publicIdentity.publicKey, kind: .mac))
  try book.follow(book.change(.letIn(.init(id: phone.id, name: "iPhone", publicKey: phone.publicIdentity.publicKey, kind: .phone)), by: old))
  memo.change { ring in
    ring.own = phone.id
    ring.begin(book.forAnother, by: old.id, in: old.id)
  }
  let sockets = Sockets(), link = ServerLink(host: host, identity: phone, isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], memo: memo, socket: { sockets.make($0, $1) })
  func peer(_ one: DeviceIdentity) throws -> ServerLink.Peer {
    try .init(id: one.id, name: "Mac", publicKey: one.publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)
  }
  func said() -> Int {
    let all = sockets.all.flatMap(\.sent).filter {
      if case .paired = $0 {
        true
      } else {
        false
      }
    }
    return all.allSatisfy { $0 == .paired(deviceID: mac.id) } ? all.count : -1
  }
  let first = try peer(old)
  link.trust([first])
  link.start()
  for (features, isTold) in [(["book"], true), ([], false), (["book"], true)] {
    try await eventually { !sockets.all.isEmpty }
    let socket = try #require(sockets.all.last), before = said()
    try socket.deliver(.challenge(nonce: nonce))
    try socket.deliver(.welcome(protocolVersion: 1, features: features, run: UUID(), keys: [], peers: [], admin: false))
    try await eventually { link.currentState == .connected(admin: false) }
    #expect(said() == before + (memo.ring.waits(for: mac.id) && isTold ? 1 : 0))
    try link.trust([first, peer(mac)])
    try await eventually { memo.ring.waits(for: mac.id) && said() >= before + (isTold ? 1 : 0) }
    #expect((said() > before) == isTold)
    let count = sockets.all.count
    socket.end(code: 1006)
    link.retryNow()
    try await eventually { sockets.all.count > count }
  }
  link.stop()
}

/// A phone that isn't on its account's list was in another one as this Mac noted it, and may have left that by now.
@Test func aMacNotesAPhoneOnceMoreThatItsAccountDoesNotHave() async throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity(), sockets = Sockets()
  let link = ServerLink(host: host, identity: mac, isMac: true, sealing: [SealingKeyPair(key: .init(), createdAt: .now)], socket: { sockets.make($0, $1) })
  try link.trust([ServerLink.Peer(id: phone.id, name: "iPhone", publicKey: phone.publicIdentity.publicKey, grants: [UUID()], expiresAt: Int64.max)])
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  func notes() -> Int {
    socket.sent.count {
      if case .member = $0 {
        true
      } else {
        false
      }
    }
  }
  func tell(_ ids: [UUID]) throws {
    try socket.deliver(.account(ServerAccount(email: "jane@example.com", admin: false, rootID: mac.id, waiting: [], devices: ids.map { .init(deviceID: $0, name: "Device", kind: .mac, joinedAt: 1) },
                                              entries: [], removed: [])))
  }
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { notes() == 1 }
  try tell([mac.id])
  try await eventually { notes() == 2 }
  try tell([mac.id, phone.id])
  try tell([mac.id])
  try await eventually { notes() == 3 }
  try tell([mac.id, phone.id])
  try tell([mac.id, phone.id])
  try await Task.sleep(for: .milliseconds(50))
  #expect(notes() == 3)
  link.stop()
}

@Test func aPhoneGivesItsServerItsPushTokenAtEachWelcomeAndWhenItChanges() async throws {
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        socket: { sockets.make($0, $1) })
  let token = ServerFrame.PushToken(token: Data([1, 2, 3]), topic: "io.github.shifting-labs.shifting.iphone", environment: .development)
  link.update(pushToken: token)
  link.start()
  try await eventually { sockets.all.count == 1 }
  let socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { socket.sent.contains(.pushToken(token)) }
  // The same token isn't sent again; a new one goes at once.
  link.update(pushToken: token)
  let newer = ServerFrame.PushToken(token: Data([4, 5, 6]), topic: token.topic, environment: .development)
  link.update(pushToken: newer)
  try await eventually { socket.sent.contains(.pushToken(newer)) }
  #expect(socket.sent.filter {
    if case .pushToken = $0 {
      true
    } else {
      false
    }
  }.count == 2)
  link.stop()
}

/// How many alerts the Mac has pushed on this connection.
private func alertPushes(_ socket: FakeSocket) -> Int {
  socket.sent.filter {
    guard case let .envelope(envelope) = $0 else { return false }
    return envelope.wake == .alert
  }.count
}

/// What the alert envelope the Mac wrote last says, as the phone's notification extension opens it from the server's push.
private func pushedAlert(_ connected: Connected, sealing: P256.KeyAgreement.PrivateKey) throws -> (id: UUID, alert: MacAlert?) {
  guard case let .envelope(envelope) = connected.socket.sent.last, envelope.wake == .alert else { throw PairingError.invalidData }
  let keys = try AlertKeys(accountScope: String(repeating: "a", count: 64), phoneID: connected.phone.id,
                           macs: [.init(id: connected.mac.id, publicKey: connected.mac.publicIdentity.publicKey)])
  let userInfo: [AnyHashable: Any] = ["envelope": ["id": envelope.id.uuidString, "from": envelope.from.uuidString, "sealed": envelope.sealed.base64EncodedString()]]
  return (envelope.id, PhoneAlerts.open(pushed: userInfo, keys: keys, sealing: [sealing], now: Int64(Date.now.timeIntervalSince1970 * 1000)))
}

@Test func anAlertIsPushedOnceAndTheMacHearsWhatAppleSaid() async throws {
  let connected = try await Connected()
  let expiresAt = Int64(Date.now.timeIntervalSince1970 * 1000) + 60000
  let note = MacAlert(macID: connected.mac.id, phoneID: connected.phone.id, alertID: "d1", kind: .decision, label: "Approval", macName: "Studio Mac",
                      content: nil, expiresAt: expiresAt)
  let message = try LinkMessage.alert(note.signed(by: connected.mac))

  // Sealed to the phone, so its notification extension opens it; Apple's answer is the Mac's.
  let taken = Task { await connected.link.push(message, to: connected.phone.id, expiresAt: expiresAt) }
  try await eventually { alertPushes(connected.socket) == 1 }
  let first = try pushedAlert(connected, sealing: connected.phoneSealing)
  #expect(first.alert == note)
  try connected.socket.deliver(.pushed(id: first.id))
  #expect(await taken.value)

  let refused = Task { await connected.link.push(message, to: connected.phone.id, expiresAt: expiresAt) }
  try await eventually { (try? pushedAlert(connected, sealing: connected.phoneSealing).id) != first.id }
  try connected.socket.deliver(.pushFailed(id: pushedAlert(connected, sealing: connected.phoneSealing).id))
  #expect(await !refused.value)
  // No answer in time, or a phone with no key: no push.
  #expect(await !connected.link.push(message, to: connected.phone.id, expiresAt: expiresAt, answerWithin: 0.2))
  #expect(await !connected.link.push(message, to: UUID(), expiresAt: expiresAt))

  // A push isn't kept: after a restart lost what waited, it doesn't go again.
  let alerts = alertPushes(connected.socket)
  try connected.socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try connected.socket.deliver(.caughtUp)
  try await Task.sleep(for: .milliseconds(200))
  #expect(alertPushes(connected.socket) == alerts)
  connected.link.stop()
}

/// What a Mac handed over to keep across a restart.
private final class KeptKinds: @unchecked Sendable {
  private let lock = NSLock()
  private var last: [SignedPayload] = []

  var value: [SignedPayload] {
    get { lock.withLock { last } }
    set { lock.withLock { last = newValue } }
  }
}

@Test func aMacKeepsTheAlertKindsEachPhoneSignedNewestFirst() async throws {
  let kept = KeptKinds()
  let connected = try await Connected { kept.value = $0 }
  func tell(_ kinds: AlertKinds, signer: DeviceIdentity) throws {
    let id = UUID()
    let sealed = try Sealing.seal(LinkMessage.alertKinds(kinds.signed(by: signer)).encoded(), to: connected.macSealing.key.publicKey,
                                  info: Sealing.envelopeInfo(from: connected.phone.id, to: connected.mac.id, id: id))
    try connected.socket.deliver(.envelope(.init(id: id, from: connected.phone.id, to: connected.mac.id, expiresAt: Int64.max, wake: .none, sealed: sealed)))
  }
  #expect(connected.link.wantedKinds(of: connected.phone.id) == nil)
  try tell(AlertKinds(phoneID: connected.phone.id, kinds: [.decision, .result], issuedAt: 2000), signer: connected.phone)
  try await eventually { connected.link.wantedKinds(of: connected.phone.id) == [.decision, .result] }
  // Another key's, or an older word, changes nothing; a newer one does.
  try tell(AlertKinds(phoneID: connected.phone.id, kinds: [.stopped], issuedAt: 3000), signer: DeviceIdentity())
  try tell(AlertKinds(phoneID: connected.phone.id, kinds: [.result], issuedAt: 1000), signer: connected.phone)
  try tell(AlertKinds(phoneID: connected.phone.id, kinds: [.decision], issuedAt: 4000), signer: connected.phone)
  try await eventually { connected.link.wantedKinds(of: connected.phone.id) == [.decision] }
  connected.link.stop()

  // Kept, they come back after a restart, each checked against its phone's key; one the phone didn't sign, or from a phone no
  // longer trusted, doesn't.
  #expect(kept.value.count == 1)
  let restarted = ServerLink(host: host, identity: connected.mac, isMac: true, sealing: [connected.macSealing], socket: { _, _ in FakeSocket() })
  try restarted.trust([ServerLink.Peer(id: connected.phone.id, name: "iPhone", publicKey: connected.phone.publicIdentity.publicKey, grants: [connected.grant],
                                       expiresAt: Int64.max)])
  let forged = try AlertKinds(phoneID: connected.phone.id, kinds: [.stopped], issuedAt: 9000).signed(by: DeviceIdentity())
  restarted.restore(alertKinds: kept.value + [forged])
  #expect(restarted.wantedKinds(of: connected.phone.id) == [.decision])
  let untrusting = ServerLink(host: host, identity: connected.mac, isMac: true, sealing: [connected.macSealing], socket: { _, _ in FakeSocket() })
  untrusting.restore(alertKinds: kept.value)
  #expect(untrusting.wantedKinds(of: connected.phone.id) == nil)
}

@Test func aPhoneGivesItsServerEachActivitysTokenAtEachWelcomeAndSaysWhenOneEnds() async throws {
  let sockets = Sockets()
  let link = ServerLink(host: host, identity: DeviceIdentity(), isMac: false, sealing: [SealingKeyPair(key: .init(), createdAt: .now)],
                        socket: { sockets.make($0, $1) })
  let topic = "io.github.shifting-labs.shifting.iphone.push-type.liveactivity"
  let first = ServerFrame.ActivityToken(activityID: UUID(), token: Data([1]), topic: topic, environment: .development)
  let second = ServerFrame.ActivityToken(activityID: UUID(), token: Data([2]), topic: topic, environment: .development)
  // One that ended before the phone connected is told at the welcome; one still running gives its token.
  link.update(activityToken: first)
  link.update(activityToken: second)
  link.endActivity(first.activityID)
  link.start()
  try await eventually { sockets.all.count == 1 }
  var socket = sockets.all[0]
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { socket.sent.contains(.activityToken(second)) && socket.sent.contains(.activityEnded(activityID: first.activityID)) }
  #expect(!socket.sent.contains(.activityToken(first)))
  // A changed token goes at once, the same one not again; an end goes at once too.
  let changed = ServerFrame.ActivityToken(activityID: second.activityID, token: Data([3]), topic: topic, environment: .development)
  link.update(activityToken: second)
  link.update(activityToken: changed)
  link.endActivity(changed.activityID)
  try await eventually { socket.sent.contains(.activityEnded(activityID: changed.activityID)) }
  #expect(socket.sent.filter { $0 == .activityToken(second) }.count == 1 && socket.sent.contains(.activityToken(changed)))
  // At the next welcome nothing ended goes again, and no token for an ended activity.
  socket.end(code: 1006)
  try await eventually { sockets.all.count == 2 }
  socket = sockets.all[1]
  try socket.deliver(.challenge(nonce: nonce))
  try socket.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [], peers: [], admin: false))
  try await eventually { link.currentState == .connected(admin: false) }
  try await Task.sleep(for: .milliseconds(200))
  #expect(!socket.sent.contains {
    if case .activityToken = $0 {
      true
    } else if case .activityEnded = $0 {
      true
    } else {
      false
    }
  })
  link.stop()
}

@Test func aMacKeepsTheActivitiesItsPhonesSignedForItsTasks() async throws {
  let kept = KeptKinds()
  let connected = try await Connected(onFollows: { kept.value = $0 })
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  func tell(_ follow: ActivityFollow, signer: DeviceIdentity) throws {
    let id = UUID()
    let sealed = try Sealing.seal(LinkMessage.activityFollow(follow.signed(by: signer)).encoded(), to: connected.macSealing.key.publicKey,
                                  info: Sealing.envelopeInfo(from: connected.phone.id, to: connected.mac.id, id: id))
    try connected.socket.deliver(.envelope(.init(id: id, from: connected.phone.id, to: connected.mac.id, expiresAt: Int64.max, wake: .none, sealed: sealed)))
  }
  func follow(_ task: String, mac: UUID? = nil, issuedAt: Int64? = nil, expiresAt: Int64? = nil) -> ActivityFollow {
    ActivityFollow(phoneID: connected.phone.id, macID: mac ?? connected.mac.id, activityID: UUID(), taskID: task, issuedAt: issuedAt ?? now,
                   expiresAt: expiresAt ?? now + 3_600_000)
  }
  let running = follow("task-41")
  try tell(running, signer: connected.phone)
  try await eventually { connected.link.currentFollows == [running] }
  // Another key's, one for another Mac, one past its time or one longer than an activity lasts changes nothing.
  try tell(follow("forged"), signer: DeviceIdentity())
  try tell(follow("elsewhere", mac: UUID()), signer: connected.phone)
  try tell(follow("over", issuedAt: now - 7_200_000, expiresAt: now - 1), signer: connected.phone)
  try tell(follow("long", expiresAt: now + ActivityFollow.maximumLifetime + 60000), signer: connected.phone)
  let second = follow("task-42")
  try tell(second, signer: connected.phone)
  try await eventually { Set(connected.link.currentFollows.map(\.taskID)) == ["task-41", "task-42"] }
  // An update goes for an activity a trusted phone follows, as that phone's only; nothing goes for one no phone follows.
  let state = TaskActivityState(phase: .working, steps: 4, startedAt: now)
  let update = ActivityUpdate(phoneID: connected.phone.id, activityID: running.activityID, state: state, priority: .low)
  #expect(connected.link.update(activity: update))
  try await eventually { connected.socket.sent.contains(.activityUpdate(update)) }
  #expect(!connected.link.update(activity: ActivityUpdate(phoneID: UUID(), activityID: running.activityID, state: state, priority: .low)))
  #expect(!connected.link.update(activity: ActivityUpdate(phoneID: connected.phone.id, activityID: UUID(), state: state, priority: .low)))
  connected.link.stop()

  // Kept, they come back after a restart, each checked against its phone's key; not to a Mac that no longer trusts the phone.
  #expect(kept.value.count == 2)
  let restarted = ServerLink(host: host, identity: connected.mac, isMac: true, sealing: [connected.macSealing], socket: { _, _ in FakeSocket() })
  try restarted.trust([ServerLink.Peer(id: connected.phone.id, name: "iPhone", publicKey: connected.phone.publicIdentity.publicKey, grants: [connected.grant],
                                       expiresAt: Int64.max)])
  try restarted.restore(follows: kept.value + [follow("forged").signed(by: DeviceIdentity())])
  #expect(Set(restarted.currentFollows.map(\.taskID)) == ["task-41", "task-42"])
  let untrusting = ServerLink(host: host, identity: connected.mac, isMac: true, sealing: [connected.macSealing], socket: { _, _ in FakeSocket() })
  untrusting.restore(follows: kept.value)
  #expect(untrusting.currentFollows.isEmpty)
}

/// Two computers of one account, the first Mac and a task host it let in, each connected through its own scripted socket, which a
/// relay joins as the server would: envelopes pass, and each sender hears its envelope was delivered once the other took it.
private extension MemoKeeper {
  /// What that device of an account with this book knows.
  convenience init(_ ring: MemoRing, of own: UUID, in book: AccountBook) {
    self.init(ring)
    change {
      $0.own = own
      $0.begin(book.forAnother, by: nil, in: book.members[0].id)
    }
  }
}

private struct Fellows {
  let studio = DeviceIdentity()
  let host = DeviceIdentity()
  let studioSealing = SealingKeyPair(key: P256.KeyAgreement.PrivateKey(), createdAt: .now)
  let hostSealing = SealingKeyPair(key: P256.KeyAgreement.PrivateKey(), createdAt: .now)
  let phone = DeviceIdentity()
  let phoneSealing = P256.KeyAgreement.PrivateKey()
  let grant = UUID()
  let studioSockets = Sockets()
  let hostSockets = Sockets()
  let studioHints = Hints()
  let hostHints = Hints()
  let studioLink: ServerLink
  let hostLink: ServerLink

  init() async throws {
    let root = try ServerLink.Root(id: studio.id, publicKey: studio.publicIdentity.publicKey)
    let studioSockets = studioSockets
    let hostSockets = hostSockets
    let studioHints = studioHints
    let hostHints = hostHints
    // Each knows the other by the account's book.
    var book = AccountBook(first: .init(id: root.id, name: "Studio Mac", publicKey: root.publicKey, kind: .mac))
    try book.follow(book.change(.letIn(.init(id: host.id, name: "Cloud host", publicKey: host.publicIdentity.publicKey, kind: .host)), by: studio))
    let memos = [studio, host].map { MemoKeeper(MemoRing(), of: $0.id, in: book) }
    studioLink = ServerLink(host: Fellows.server, identity: studio, isMac: true, sealing: [studioSealing], root: root, memo: memos[0], socket: { studioSockets.make($0, $1) },
                            onCalls: { studioHints.add() })
    hostLink = ServerLink(host: Fellows.server, kind: .host, identity: host, isMac: true, sealing: [hostSealing], root: root, memo: memos[1], socket: { hostSockets.make($0, $1) },
                          onCalls: { hostHints.add() })
    // The host's phone, as any account phone its grant names.
    try hostLink.trust([ServerLink.Peer(id: phone.id, name: "iPhone", publicKey: phone.publicIdentity.publicKey, grants: [grant], expiresAt: Int64.max)])
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let studioNote = try SealingKey(deviceID: studio.id, key: studioSealing.key.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000)
      .signed(by: studio)
    let hostNote = try SealingKey(deviceID: host.id, key: hostSealing.key.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: host)
    let phoneNote = try SealingKey(deviceID: phone.id, key: phoneSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000).signed(by: phone)
    let account = ServerAccount(email: "admin@example.com", admin: true, rootID: studio.id, waiting: [],
                                devices: [.init(deviceID: studio.id, name: "Studio Mac", kind: .mac, joinedAt: 1),
                                          .init(deviceID: host.id, name: "Cloud host", kind: .host, joinedAt: 2)],
                                entries: [], removed: [])
    for (link, sockets, note) in [(studioLink, studioSockets, hostNote), (hostLink, hostSockets, studioNote)] {
      link.start()
      try await eventually { sockets.all.count == 1 }
      try sockets.all[0].deliver(.challenge(nonce: nonce))
      // The account comes first, so its computers are known when their notes come.
      try sockets.all[0].deliver(.account(account))
      try sockets.all[0].deliver(.welcome(protocolVersion: 1, features: ["book"], run: UUID(), keys: [note, phoneNote], peers: [], admin: true))
      try await eventually { link.currentState == .connected(admin: true) }
    }
  }

  static let server = "test.example"

  /// Passes each envelope to the other computer and says it was delivered once taken, until cancelled.
  func relay() -> Task<Void, Never> {
    let studio = studioSockets.all[0]
    let host = hostSockets.all[0]
    return Task {
      var seen = [0, 0]
      var senders: [UUID: FakeSocket] = [:]
      while !Task.isCancelled {
        for (index, (from, to)) in [(studio, host), (host, studio)].enumerated() {
          let frames = from.sent
          for frame in frames.dropFirst(seen[index]) {
            if case let .envelope(envelope) = frame {
              senders[envelope.id] = from
              try? to.deliver(frame)
            } else if case let .received(id) = frame, let sender = senders.removeValue(forKey: id) {
              try? sender.deliver(.delivered(id: id))
            }
          }
          seen[index] = frames.count
        }
        try? await Task.sleep(for: .milliseconds(5))
      }
    }
  }
}

/// How often a link said pieces of calls or answers wait.
private final class Hints: @unchecked Sendable {
  private let lock = NSLock()
  private var heard = 0
  var count: Int {
    lock.withLock { heard }
  }

  func add() {
    lock.withLock { heard += 1 }
  }
}

/// A fellow computer's call waits for the host part, and the host's answer reaches the computer that called; a phone of the
/// account, a piece another key signed, or one naming another computer never reaches the host part.
@Test func aFellowComputersCallReachesTheHostAndItsAnswerComesBack() async throws {
  let fellows = try await Fellows()
  let relay = fellows.relay()
  defer { relay.cancel() }
  #expect(fellows.studioLink.currentComputers == [fellows.host.id] && fellows.hostLink.currentComputers == [fellows.studio.id])
  // Its fellow computers are no phones: the host reaches no more phones than before.
  #expect(fellows.hostLink.currentReach.isEmpty)

  let call = try BackendCall(callID: UUID(), from: fellows.studio.id, to: fellows.host.id, part: 0,
                             request: .init(method: "GET", path: "/agent/providers/status"), end: true)
  #expect(await fellows.studioLink.send(call: call))
  var taken: [BackendCall] = []
  try await eventually {
    taken += fellows.hostLink.drainCalls(bytes: .max).calls
    return !taken.isEmpty
  }
  #expect(taken == [call] && fellows.hostHints.count >= 1)
  let answer = try BackendAnswer(callID: call.callID, from: fellows.host.id, to: fellows.studio.id, part: 0, response: .init(status: 200), body: Data("[]".utf8),
                                 end: true)
  #expect(await fellows.hostLink.send(answer: answer))
  var answered: [BackendAnswer] = []
  try await eventually {
    answered += fellows.studioLink.drainAnswers(bytes: .max).answers
    return !answered.isEmpty
  }
  #expect(answered == [answer] && fellows.studioHints.count >= 1)
  // The caller knows its host is on the server before it waits on it.
  #expect(fellows.studioLink.currentOnline.isEmpty)
  let since = Int64(Date.now.timeIntervalSince1970 * 1000)
  try fellows.studioSockets.all[0].deliver(.presence(.init(deviceID: fellows.host.id, state: .connected, since: since)))
  try await eventually { fellows.studioLink.currentOnline == [fellows.host.id] }

  // A phone's call, one another key signed, and one for another computer, each sealed for the host: confirmed, then dropped.
  func sealed(_ message: LinkMessage, from sender: UUID) throws -> ServerFrame {
    let id = UUID()
    let sealed = try Sealing.seal(message.encoded(), to: fellows.hostSealing.key.publicKey, info: Sealing.envelopeInfo(from: sender, to: fellows.host.id, id: id))
    return .envelope(.init(id: id, from: sender, to: fellows.host.id, expiresAt: Int64.max, wake: .none, sealed: sealed))
  }
  let byPhone = try BackendCall(callID: UUID(), from: fellows.phone.id, to: fellows.host.id, part: 0, request: .init(method: "GET", path: "/x"), end: true)
  let elsewhere = try BackendCall(callID: UUID(), from: fellows.studio.id, to: UUID(), part: 0, request: .init(method: "GET", path: "/x"), end: true)
  for frame in try [sealed(.call(byPhone.signed(by: fellows.phone)), from: fellows.phone.id),
                    sealed(.call(call.signed(by: DeviceIdentity())), from: fellows.studio.id),
                    sealed(.call(elsewhere.signed(by: fellows.studio)), from: fellows.studio.id)]
  {
    guard case let .envelope(envelope) = frame else { continue }
    try fellows.hostSockets.all[0].deliver(frame)
    try await eventually { fellows.hostSockets.all[0].sent.contains(.received(id: envelope.id)) }
  }
  #expect(fellows.hostLink.drainCalls(bytes: .max).calls.isEmpty)
}

/// A call's pieces go while the earlier ones fit the window; the rest wait until the server says the other computer took some. A
/// piece the server couldn't keep fails the call, and so does a drop, for every piece still waiting.
@Test func aCallsPiecesWaitForRoomAndAFullMailboxOrADropFailsThem() async throws {
  let fellows = try await Fellows()
  let socket = fellows.studioSockets.all[0]
  let callID = UUID()
  func piece(_ part: Int) throws -> BackendCall {
    try BackendCall(callID: callID, from: fellows.studio.id, to: fellows.host.id, part: part, request: part == 0 ? .init(method: "POST", path: "/upload") : nil,
                    body: Data(repeating: UInt8(part % 256), count: BackendCall.maximumBodyBytes), end: false)
  }
  func envelopes() -> [ServerFrame.Envelope] {
    socket.sent.compactMap {
      if case let .envelope(envelope) = $0 {
        envelope
      } else {
        nil
      }
    }
  }
  let results = Outcomes()
  let pieces = try (0 ..< 12).map(piece)
  let sending = Task {
    for piece in pieces {
      await results.add(fellows.studioLink.send(call: piece))
    }
  }
  try await eventually { envelopes().map(\.sealed.count).reduce(0, +) >= ServerLink.callWindow }
  try await Task.sleep(for: .milliseconds(200))
  let first = envelopes()
  // As many as the window holds, and no more while none is delivered.
  #expect(first.count >= 2 && first.dropLast().map(\.sealed.count).reduce(0, +) < ServerLink.callWindow)
  #expect(first.map(\.sealed.count).reduce(0, +) >= ServerLink.callWindow)
  try socket.deliver(.delivered(id: first[0].id))
  try await eventually { envelopes().count == first.count + 1 }
  // The server's mailbox for the host was full: the call fails, and nothing of it goes any more.
  try socket.deliver(.full(id: first[1].id))
  await sending.value
  #expect(results.all.count == 12 && results.all.filter(\.self).count == first.count + 1 && envelopes().count == first.count + 1)

  // A drop fails what waits.
  let next = UUID()
  let dropped = Outcomes()
  let more = try (0 ..< 12).map { part in
    try BackendCall(callID: next, from: fellows.studio.id, to: fellows.host.id, part: part, request: part == 0 ? .init(method: "POST", path: "/upload") : nil,
                    body: Data(repeating: 1, count: BackendCall.maximumBodyBytes), end: false)
  }
  let waiting = Task {
    for piece in more {
      await dropped.add(fellows.studioLink.send(call: piece))
    }
  }
  try await Task.sleep(for: .milliseconds(200))
  socket.end(code: 1006)
  await waiting.value
  #expect(dropped.all.count == 12 && dropped.all.contains(false))
}
