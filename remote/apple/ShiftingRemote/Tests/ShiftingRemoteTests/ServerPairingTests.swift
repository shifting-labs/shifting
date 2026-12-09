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

private let server = "shifting.example.com"

private func milliseconds() -> Int64 {
  Int64(Date.now.timeIntervalSince1970 * 1000)
}

/// The server and a task host, scripted: the host's own pairing session answers what the phone sends through the server.
private final class PairingHost: @unchecked Sendable {
  let identity = DeviceIdentity()
  let socket = FakeSocket()
  let session: HelperPairingSession
  let pairing: ServerPairing

  init() throws {
    let invitation = try PairingInvitation.create(mac: identity.publicIdentity, name: "Cloud host", accountScope: PairingAccount.scope(hostID: identity.id),
                                                  now: milliseconds())
    session = try HelperPairingSession(invitation: invitation, mac: identity, now: milliseconds())
    let socket = socket
    pairing = try ServerPairing(server: server, hostID: identity.id, socket: { _, _ in socket })
  }

  /// The phone's pair frame, then the host's offer as the server hands it on.
  func offer(phone: DeviceIdentity) async throws -> CloudDocument {
    try socket.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    async let opened = pairing.open(phone: phone)
    try await eventually { socket.sent.contains {
      if case .pair = $0 {
        true
      } else {
        false
      }
    } }
    guard case let .pair(hostID, publicKey, hello) = socket.sent.last else { throw PairingError.invalidData }
    let phoneKey = try phone.publicIdentity.publicKey
    #expect(hostID == identity.id && publicKey == phoneKey)
    #expect(try ServerHello.open(hello, publicKey: publicKey).server == server)
    try deliverOffer()
    return try #require(await opened)
  }

  func deliverOffer() throws {
    try socket.deliver(.offered(hostID: identity.id, document: #require(session.offer).pairingFrame()))
  }

  /// The pairing record the phone sent last.
  func lastRecord() throws -> CloudDocument {
    guard case let .pairing(deviceID, document) = socket.sent.last, deviceID == identity.id else { throw PairingError.invalidData }
    return try CloudDocument.pairing(document)
  }

  func answer() throws {
    let exchange = try lastRecord()
    try session.receive(exchange, now: milliseconds())
    let response = try #require(session.pendingResponse)
    // As the host does: the new offer is out before the phone hears no.
    if session.acceptedPhone == nil, let offer = session.offer {
      try socket.deliver(.offered(hostID: identity.id, document: offer.pairingFrame()))
    }
    try socket.deliver(.pairing(deviceID: identity.id, document: response.pairingFrame()))
    try session.responsePublished(now: milliseconds())
  }
}

/// A phone pairs with a task host through the server alone: the code exchange, the claim, then the grant once the owner approves,
/// all under the host's own scope.
@Test func aPhonePairsWithATaskHostThroughItsServer() async throws {
  let host = try PairingHost()
  let phone = DeviceIdentity()
  let offer = try await host.offer(phone: phone)
  #expect(try HostPairing.check(offer: offer, hostID: host.identity.id, now: milliseconds()).macName == "Cloud host")

  let paired = Task { try await HostPairing.pair(code: host.session.code, offer: offer, hostID: host.identity.id, phone: phone, phoneName: "Test iPhone",
                                                 through: host.pairing, now: milliseconds) }
  try await eventually { (try? host.lastRecord().kind) == .pairingExchange }
  try host.answer()
  try await eventually { (try? host.lastRecord().kind) == .pairingClaim }
  let claim = try host.session.verify(PairingClaim.decode(host.lastRecord().payload), now: milliseconds())
  #expect(claim.accountScope == PairingAccount.scope(hostID: host.identity.id) && claim.phoneID == phone.id)

  // Approved: the host signs the grant, which the server hands to the phone.
  let now = milliseconds()
  let grant = try PairingGrant(grantID: claim.invitationID, claimID: claim.claimID, macID: host.identity.id, accountScope: claim.accountScope,
                               macName: "Cloud host", macPublicKey: host.identity.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                               phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + 86_400_000, revision: 1, status: .active)
  let record = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: host.identity.id,
                                 expiresAt: Date(timeIntervalSince1970: Double(grant.expiresAt) / 1000),
                                 payload: host.identity.sign(payload: grant.encoded(), purpose: .pairingGrant).encoded())
  try host.socket.deliver(.pairing(deviceID: host.identity.id, document: record.pairingFrame()))
  let received = try await paired.value
  #expect(received == grant && received.isHost)
}

/// A wrong code is refused and leaves the host's next offer for another try; a stranger's offer never checks out.
@Test func aWrongCodeLeavesTheNextOfferAndAStrangersOfferIsRefused() async throws {
  let host = try PairingHost()
  let phone = DeviceIdentity()
  let offer = try await host.offer(phone: phone)
  let wrong = host.session.code == "000000" ? "111111" : "000000"
  let paired = Task { try await HostPairing.pair(code: wrong, offer: offer, hostID: host.identity.id, phone: phone, phoneName: "Test iPhone",
                                                 through: host.pairing, now: milliseconds) }
  try await eventually { (try? host.lastRecord().kind) == .pairingExchange }
  try host.answer()
  do {
    _ = try await paired.value
    Issue.record("A wrong code paired")
  } catch let HostPairing.Failure.wrongCode(next) {
    let next = try #require(next)
    let checked = try HostPairing.check(offer: next, hostID: host.identity.id, now: milliseconds())
    #expect(next != offer && checked.macID == host.identity.id)
  }
  // An offer another device signed doesn't pass for this host's.
  #expect(throws: (any Error).self) { try HostPairing.check(offer: offer, hostID: UUID(), now: milliseconds()) }
}

/// The link `shifting-host pair` shows names the server and the host; nothing else passes for one.
@Test func aPairingLinkNamesTheServerAndTheHost() throws {
  let host = UUID()
  let link = try #require(URL(string: "shifting://pair?server=shifting.example.com&host=\(host.uuidString.lowercased())"))
  let target = try #require(HostPairing.target(in: link))
  #expect(target.server == "shifting.example.com" && target.hostID == host)
  #expect(try HostPairing.target(in: #require(URL(string: "shifting://pair?server=localhost:8080&host=\(host)")))?.server == "localhost:8080")
  for other in ["shifting://task?server=shifting.example.com&host=\(host)", "https://pair?server=shifting.example.com&host=\(host)",
                "shifting://pair?server=Shifting.Example.com&host=\(host)", "shifting://pair?server=a%20b&host=\(host)",
                "shifting://pair?server=shifting.example.com&host=not-an-id"]
  {
    #expect(try HostPairing.target(in: #require(URL(string: other))) == nil)
  }
}
