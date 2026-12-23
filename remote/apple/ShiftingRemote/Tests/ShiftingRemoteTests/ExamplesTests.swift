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
  let travelMac: Device
}

@Test func everyExampleReadsAndWritesBack() throws {
  let names = try FileManager.default.contentsOfDirectory(atPath: examples.path).filter { $0.hasSuffix(".json") && $0 != "devices.json" }
  #expect(names.count == 38)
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
        case let .join(code, name, .mac, publicKey, macHello) = try frame("join"), case let .member(member) = try frame("member"),
        case let .ask(email, askName, .mac, askKey, askHello, again, askCode?) = try frame("ask"), case let .key(phoneKey) = try frame("key"),
        case let .welcome(_, _, _, keys, peers, admin) = try frame("welcome"), case let .request(request) = try frame("request"),
        case let .account(account) = try frame("account"), case let .decide(decided, choice, entry?) = try frame("decide"),
        case let .exchange(other, document) = try frame("exchange"), case let .people(people) = try frame("people"),
        case let .manage(.invite, invitee, github?) = try frame("manage"), case let .invitation(invitation) = try frame("invitation")
  else { throw PairingError.invalidData }
  // An admin names who someone is on GitHub; the server says so to that person's devices and to the admins.
  #expect(invitee == "sam@example.com" && github == GitHubUser(id: 1003, login: "sam-example") && github.valid && invitation.github == github)
  #expect(try frame("inviteCodes") == .inviteCodes(.init(action: .make, count: 3)))
  #expect(people.total == 2 && people.codes?.left == 2 && people.codes?.used == 1 && people.codes?.newest.map(\.usedBy) == [nil, nil, "jane@example.com"]
    && people.codes?.newest[1].copiedAt == 2_000_000_150_000)
  #expect(account.github?.login == "admin-example" && people.people.map(\.github?.login) == ["admin-example", "jane-example"] && people.invites.first?.github == github)
  // Whose invite code made an account, until the two meet in chat, and who a Mac's person is on GitHub, as the server took it from there.
  #expect(account.invitedBy == GitHubUser(id: 1002, login: "jane-example") && account.connectsGitHub == false)
  #expect(people.codes?.newest.map(\.madeBy) == Array(repeating: "admin@example.com", count: 3) && people.codes?.newest.map(\.friend) == [nil, nil, account.invitedBy])
  #expect(try frame("connectGitHub") == .connectGitHub(code: "K7PM-4XQ2-VRTN-9HBE", secret: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
  #expect(try frame("gitHubConnected") == .gitHubConnected(ServerGitHub(github: github, taken: false)))
  let hello = try ServerHello.open(signed, publicKey: devices.phone.publicKey)
  #expect(hello.deviceID == devices.phone.id && hello.nonce == nonce && hello.server == "shifting.example.com")
  #expect(throws: (any Error).self) { try ServerHello.open(signed, publicKey: devices.mac.publicKey) }
  #expect(code == "ABCD-EFGH-JKLM-NPQR" && name == "Studio Mac" && publicKey == devices.mac.publicKey)
  #expect(try ServerHello.open(macHello, publicKey: publicKey).deviceID == devices.mac.id)
  #expect(try ServerHello.open(askHello, publicKey: askKey).deviceID == devices.travelMac.id && email == "admin@example.com" && askName == "Travel Mac" && askCode == "K7QF-2M9D-XW4H-PT6R")
  #expect(!again && !admin && request == ServerFrame.Request(state: .waiting, expiresAt: 2_000_086_400_000, devices: ["Studio Mac", "iPhone"]))
  // The Studio Mac compares digits with the Travel Mac asking to join its account, then lets it in with an entry it signs.
  #expect(other == devices.travelMac.id && ApprovalStep.read(document) == .start(publicKey: devices.mac.publicKey, name: "Studio Mac"))
  #expect(account.rootID == devices.mac.id && account.mostDevices == 10 && account.waiting.map(\.deviceID) == [decided] && account.entries == [member] && choice == .approve)
  let approved = try AccountEntry.open(entry, approverKey: devices.mac.publicKey)
  #expect(approved.deviceID == decided && approved.publicKey == devices.travelMac.publicKey && approved.rootID == devices.mac.id)
  let members = AccountList.verify(rootID: devices.mac.id, rootKey: devices.mac.publicKey, entries: account.entries + [entry], now: 2_000_000_000_000)
  #expect(Set(members.keys) == [devices.mac.id, devices.phone.id, devices.travelMac.id])
  let note = try ServerMember.open(member, macPublicKey: devices.mac.publicKey)
  #expect(note.phoneID == devices.phone.id && note.phoneName == "iPhone" && note.phonePublicKey == devices.phone.publicKey)
  // A signature for one purpose never passes for another.
  #expect(throws: (any Error).self) { try ServerHello.open(member, publicKey: devices.mac.publicKey) }
  #expect(try SealingKey.open(phoneKey, publicKey: devices.phone.publicKey).deviceID == devices.phone.id)
  #expect(try keys.map { try SealingKey.open($0, publicKey: devices.mac.publicKey).deviceID } == [devices.mac.id])
  #expect(peers == [.init(deviceID: devices.mac.id, state: .connected, since: 2_000_000_000_000)])
}

@Test func aNewerServersFrameIsSkippedAndNotesKeepTheirLifetimes() throws {
  #expect(try JSONDecoder().decode(ServerFrame.self, from: Data(#"{"type":"later","more":1}"#.utf8)) == .unknown("later"))
  let mac = DeviceIdentity()
  let phone = try DeviceIdentity().publicIdentity
  let tooLong = try ServerMember(macID: mac.id, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phone.publicKey, issuedAt: 0,
                                 expiresAt: ServerMember.maximumLifetime + 1).signed(by: mac)
  #expect(throws: PairingError.invalidData) { try ServerMember.open(tooLong, macPublicKey: mac.publicIdentity.publicKey) }
}

@Test func aMacsServerAddressOpensOnlyWithItsKeyAndNamesAServerToPin() throws {
  let mac = DeviceIdentity()
  let macKey = try mac.publicIdentity.publicKey
  let whole = "7F3A91C2" + String(repeating: "AB", count: 28)
  for pin in [nil, "7F3A91C2", whole] {
    let note = ServerAddress(macID: mac.id, host: "10.0.4.20:8443", pin: pin, issuedAt: 1000, expiresAt: 1000 + ServerAddress.maximumLifetime)
    #expect(try ServerAddress.open(note.signed(by: mac), macPublicKey: macKey) == note)
  }
  // It names the account's first device too, which a phone checks a task host's grant against.
  let rooted = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, root: .init(id: mac.id, publicKey: macKey), issuedAt: 1000,
                             expiresAt: 2000)
  #expect(try ServerAddress.open(rooted.signed(by: mac), macPublicKey: macKey) == rooted)
  // And the newest choice of how the account's phones read and write, which the Mac's other phones follow.
  let chosen = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, flow: AccountFlow(server: true, chosenAt: 1500), issuedAt: 1000,
                             expiresAt: 2000)
  #expect(try ServerAddress.open(chosen.signed(by: mac), macPublicKey: macKey).flow == AccountFlow(server: true, chosenAt: 1500))
  let good = ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, issuedAt: 1000, expiresAt: 2000)
  #expect(throws: (any Error).self) { try ServerAddress.open(good.signed(by: DeviceIdentity()), macPublicKey: macKey) }
  // A member note never passes for an address.
  let member = try ServerMember(macID: mac.id, phoneID: UUID(), phoneName: "iPhone", phonePublicKey: macKey, issuedAt: 1000, expiresAt: 2000).signed(by: mac)
  #expect(throws: (any Error).self) { try ServerAddress.open(member, macPublicKey: macKey) }
  for bad in [ServerAddress(macID: mac.id, host: "Shifting.Example.com", pin: nil, issuedAt: 1000, expiresAt: 2000),
              ServerAddress(macID: mac.id, host: "a b", pin: nil, issuedAt: 1000, expiresAt: 2000),
              ServerAddress(macID: mac.id, host: "10.0.4.20", pin: "7f3a91c2", issuedAt: 1000, expiresAt: 2000),
              ServerAddress(macID: mac.id, host: "10.0.4.20", pin: "7F3A", issuedAt: 1000, expiresAt: 2000),
              ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, issuedAt: 1000, expiresAt: 1000 + ServerAddress.maximumLifetime + 1),
              ServerAddress(macID: mac.id, host: "shifting.example.com", pin: nil, flow: AccountFlow(server: false, chosenAt: 0), issuedAt: 1000, expiresAt: 2000)]
  {
    #expect(throws: PairingError.invalidData) { try ServerAddress.open(bad.signed(by: mac), macPublicKey: macKey) }
  }
}
