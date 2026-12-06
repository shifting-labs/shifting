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
import Testing

/// The server's frames as `remote/protocol/examples` holds them; the Java tests read the same files.
private let examples = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
  .deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("protocol/examples")

private func frame(_ name: String) throws -> ServerFrame {
  try JSONDecoder().decode(ServerFrame.self, from: Data(contentsOf: examples.appendingPathComponent("\(name).json")))
}

private struct Devices: Decodable {
  struct Device: Decodable { let id: UUID; let publicKey: Data }
  let mac: Device
  let phone: Device
}

@Test func everyExampleReadsAndWritesBack() throws {
  let names = try FileManager.default.contentsOfDirectory(atPath: examples.path).filter { $0.hasSuffix(".json") && $0 != "devices.json" }
  #expect(names.count == 17)
  for name in names {
    let value = try frame(String(name.dropLast(5)))
    if case .unknown = value {
      Issue.record("\(name) has an unknown type")
    }
    #expect(try JSONDecoder().decode(ServerFrame.self, from: JSONEncoder().encode(value)) == value)
  }
}

@Test func signedExamplesOpenOnlyWithTheirSignersKeys() throws {
  let devices = try JSONDecoder().decode(Devices.self, from: Data(contentsOf: examples.appendingPathComponent("devices.json")))
  guard case let .challenge(nonce) = try frame("challenge"), case let .hello(signed) = try frame("hello"),
        case let .setup(setupCode, email, name, publicKey, macHello) = try frame("setup"), case let .member(member) = try frame("member"),
        case let .ask(_, _, askKey, askHello, again) = try frame("ask"), case let .key(phoneKey) = try frame("key"),
        case let .welcome(_, _, _, keys, admin) = try frame("welcome"), case let .request(request) = try frame("request"),
        case let .roster(roster) = try frame("roster"), case let .decide(decided, choice) = try frame("decide")
  else { throw PairingError.invalidData }
  let hello = try ServerHello.open(signed, publicKey: devices.phone.publicKey)
  #expect(hello.deviceID == devices.phone.id && hello.nonce == nonce && hello.server == "shifting.example.com")
  #expect(throws: (any Error).self) { try ServerHello.open(signed, publicKey: devices.mac.publicKey) }
  #expect(setupCode == "ABCD-EFGH-JKLM-NPQR" && email == "admin@example.com" && name == "Studio Mac" && publicKey == devices.mac.publicKey)
  #expect(try ServerHello.open(macHello, publicKey: publicKey).deviceID == devices.mac.id)
  #expect(try ServerHello.open(askHello, publicKey: askKey).deviceID == devices.mac.id && !again && !admin)
  #expect(request == ServerFrame.Request(state: .waiting, code: "482913", expiresAt: 2_000_086_400_000))
  #expect(roster.requests.map(\.macID) == [decided] && roster.members.map(\.admin) == [true] && choice == .approve)
  let note = try ServerMember.open(member, macPublicKey: devices.mac.publicKey)
  #expect(note.phoneID == devices.phone.id && note.phonePublicKey == devices.phone.publicKey)
  // A signature for one purpose never passes for another.
  #expect(throws: (any Error).self) { try ServerHello.open(member, publicKey: devices.mac.publicKey) }
  #expect(try SealingKey.open(phoneKey, publicKey: devices.phone.publicKey).deviceID == devices.phone.id)
  #expect(try keys.map { try SealingKey.open($0, publicKey: devices.mac.publicKey).deviceID } == [devices.mac.id])
}

@Test func aNewerServersFrameIsSkippedAndNotesKeepTheirLifetimes() throws {
  #expect(try JSONDecoder().decode(ServerFrame.self, from: Data(#"{"type":"later","more":1}"#.utf8)) == .unknown("later"))
  let mac = DeviceIdentity()
  let phone = try DeviceIdentity().publicIdentity
  let tooLong = try ServerMember(macID: mac.id, phoneID: phone.id, phonePublicKey: phone.publicKey, issuedAt: 0,
                                 expiresAt: ServerMember.maximumLifetime + 1).signed(by: mac)
  #expect(throws: PairingError.invalidData) { try ServerMember.open(tooLong, macPublicKey: mac.publicIdentity.publicKey) }
}
