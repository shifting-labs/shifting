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
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
private final class StandInChannel: LinkChannel {
  var sent: [LinkMessage] = []
  var cancelled = false
  private var frames = LinkFrames(limit: LinkProtocol.maximumFrameBytes)

  func send(_ frame: Data) {
    sent += (try? frames.receive(frame)) ?? []
  }

  func cancel() {
    cancelled = true
  }
}

@MainActor
private struct LinkFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let certificate = LinkProtocol.certificateHash(Data("mac certificate".utf8))
  let link = CompanionLink()
  let channel = StandInChannel()
  let grant: PairingGrant

  init() throws {
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                             macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                             phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000, expiresAt: now + 86_400_000, revision: 1, status: .active)
    link.start(grants: [grant], phone: phone, browse: false)
    link.attach(channel, to: mac.id)
    link.opened(channel, to: mac.id, certificate: certificate)
  }

  /// The Mac's side: a challenge, then a welcome signed over `certificate`, which defaults to the one TLS showed.
  func handshake(welcomeCertificate: Data? = nil) throws {
    let nonce = try LinkProtocol.nonce()
    try link.received(LinkFrames.encode(.challenge(nonce)), on: channel, from: mac.id)
    guard case let .hello(signed) = channel.sent.last else { throw LinkError.invalidFrame }
    let hello = try signed.verifiedLinkHello(grants: [grant], macID: mac.id, nonce: nonce, certificate: certificate,
                                             now: Int64(Date.now.timeIntervalSince1970 * 1000)).0
    let welcome = try LinkWelcome(macID: mac.id, phoneID: phone.id, phoneNonce: hello.phoneNonce, certificate: welcomeCertificate ?? certificate)
    try link.received(LinkFrames.encode(.welcome(welcome.signed(by: mac))), on: channel, from: mac.id)
  }
}

@MainActor
struct CompanionLinkTests {
  @Test func aWelcomeForAnotherCertificateIsRefusedSoTheMacStaysOnICloud() throws {
    let fixture = try LinkFixture()
    let request = try fixture.phone.sign(payload: Data("{}".utf8), purpose: .remoteRequest)
    #expect(!fixture.link.send(.request(request), to: fixture.mac.id))
    try fixture.handshake(welcomeCertificate: LinkProtocol.certificateHash(Data("relay certificate".utf8)))
    #expect(fixture.channel.cancelled && fixture.link.linkedMacs.isEmpty)
    #expect(!fixture.link.send(.request(request), to: fixture.mac.id))
    #expect(fixture.channel.sent.count == 1)
  }

  @Test func aVerifiedLinkCarriesFramesBothWaysUntilTheAppLeavesTheForeground() throws {
    let fixture = try LinkFixture()
    var received: [LinkMessage] = []
    fixture.link.onMessage = { macID, message in
      if macID == fixture.mac.id {
        received.append(message)
      }
    }
    try fixture.handshake()
    #expect(fixture.link.linkedMacs == [fixture.mac.id] && !fixture.channel.cancelled)
    let signed = try fixture.mac.sign(payload: Data("{}".utf8), purpose: .readProjection)
    #expect(fixture.link.send(.interest(signed), to: fixture.mac.id))
    try fixture.link.received(LinkFrames.encode(.projection(signed)), on: fixture.channel, from: fixture.mac.id)
    #expect(received == [.projection(signed)] && fixture.channel.sent.last == .interest(signed))
    // Backgrounding drops the link, so the next send goes by iCloud.
    fixture.link.stop()
    #expect(fixture.channel.cancelled && fixture.link.linkedMacs.isEmpty)
    #expect(!fixture.link.send(.interest(signed), to: fixture.mac.id))
  }

  @Test func aRequestOverTheLinkGetsItsAnswerOrNothingInTime() async throws {
    let fixture = try LinkFixture()
    let request = try fixture.phone.sign(payload: Data("{}".utf8), purpose: .remoteRequest)
    #expect(await fixture.link.exchange(.request(request), to: fixture.mac.id, answer: UUID()) == nil)
    #expect(fixture.channel.sent.isEmpty)
    try fixture.handshake()
    let requestID = UUID()
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let receipt = try fixture.mac.sign(payload: RequestReceipt(requestID: requestID, grantID: fixture.grant.grantID, phoneID: fixture.phone.id, macID: fixture.mac.id,
                                                               accountScope: fixture.grant.accountScope, wireHash: RequestReceipt.hash(of: request),
                                                               requestExpiresAt: now + 300_000, revision: 1, status: .accepted, protectedOutcome: true,
                                                               message: "Accepted by the Mac", acceptedAt: now, updatedAt: now, expiresAt: now + 86_400_000,
                                                               result: nil).encoded(), purpose: .remoteReceipt)
    let waiting = Task { await fixture.link.exchange(.request(request), to: fixture.mac.id, answer: requestID) }
    while fixture.channel.sent.last != .request(request) {
      await Task.yield()
    }
    try fixture.link.received(LinkFrames.encode(.receipt(receipt)), on: fixture.channel, from: fixture.mac.id)
    #expect(await waiting.value == receipt)
    #expect(await fixture.link.exchange(.request(request), to: fixture.mac.id, answer: UUID(), timeout: .milliseconds(50)) == nil)
  }

  @Test func betweenItsHelloAndTheWelcomeThePhoneSendsAndTakesNothing() async throws {
    let fixture = try LinkFixture()
    var received: [LinkMessage] = []
    fixture.link.onMessage = { _, message in received.append(message) }
    try fixture.link.received(LinkFrames.encode(.challenge(LinkProtocol.nonce())), on: fixture.channel, from: fixture.mac.id)
    guard case .hello = fixture.channel.sent.last else { throw LinkError.invalidFrame }
    let read = try fixture.phone.sign(payload: Data("{}".utf8), purpose: .readInterest)
    #expect(!fixture.link.send(.interest(read), to: fixture.mac.id))
    #expect(await fixture.link.exchange(.request(read), to: fixture.mac.id, answer: UUID()) == nil)
    #expect(fixture.channel.sent.count == 1 && fixture.link.linkedMacs.isEmpty)
    // TLS took any certificate, so until the welcome nothing the Mac sends is real: a projection now ends the link unread.
    let projection = try fixture.mac.sign(payload: Data("{}".utf8), purpose: .readProjection)
    try fixture.link.received(LinkFrames.encode(.projection(projection)), on: fixture.channel, from: fixture.mac.id)
    #expect(received.isEmpty && fixture.channel.cancelled && fixture.link.linkedMacs.isEmpty)
  }

  @Test func aMacThatSendsWorkBeforeItsWelcomeLosesTheLink() throws {
    let fixture = try LinkFixture()
    let signed = try fixture.mac.sign(payload: Data("{}".utf8), purpose: .readProjection)
    try fixture.link.received(LinkFrames.encode(.projection(signed)), on: fixture.channel, from: fixture.mac.id)
    #expect(fixture.channel.cancelled && fixture.link.linkedMacs.isEmpty)
  }

  @Test func theRouteChangesAtMostOnceEveryTwoSecondsAndADropReconnectsBeforeICloud() async throws {
    let fixture = try LinkFixture()
    let route = { fixture.link.route(fixture.mac.id) }
    #expect(route() == .iCloud)
    try fixture.handshake()
    // It showed iCloud a moment ago, so the link shows once two seconds have passed: never iCloud, link, iCloud in a blink.
    #expect(route() == .iCloud)
    #expect(await eventually { route() == .link })
    fixture.link.failed(fixture.channel, to: fixture.mac.id)
    #expect(route() == .link)
    #expect(await eventually { route() == .reconnecting })
    // The next try fails too: the Mac stays on iCloud.
    let retry = StandInChannel()
    fixture.link.attach(retry, to: fixture.mac.id)
    fixture.link.failed(retry, to: fixture.mac.id)
    #expect(route() == .reconnecting)
    #expect(await eventually { route() == .iCloud })
  }

  @Test func onlyAfterContinueDoesOpeningTheAppLookForTwoSeconds() async throws {
    let defaults = try #require(UserDefaults(suiteName: "link-\(UUID().uuidString)"))
    let link = CompanionLink(defaults: defaults)
    let mac = UUID()
    link.opening()
    #expect(!link.isAsked && link.route(mac) == .iCloud)
    link.allow()
    #expect(CompanionLink(defaults: defaults).isAsked)
    link.opening()
    #expect(link.route(mac) == .looking)
    #expect(await eventually { link.route(mac) == .iCloud })
  }

  /// Leaving the app drops the link; on the way back the app shows a moment before it opens, and its Mac reads as looking,
  /// never iCloud then the link.
  @Test func afterLeavingTheForegroundAMacReadsAsLookingUntilTheNextOpen() async throws {
    let defaults = try #require(UserDefaults(suiteName: "link-\(UUID().uuidString)"))
    let link = CompanionLink(defaults: defaults)
    let mac = UUID()
    link.leave()
    #expect(link.route(mac) == .iCloud)
    link.allow()
    link.leave()
    #expect(link.route(mac) == .looking)
    link.opening()
    #expect(await eventually { link.route(mac) == .iCloud })
  }

  /// Waits for a route change a timer makes, a little over two seconds out, with room for a busy machine.
  private func eventually(_ condition: () -> Bool) async -> Bool {
    let end = Date.now.addingTimeInterval(8)
    while !condition(), Date.now < end {
      try? await Task.sleep(for: .milliseconds(50))
    }
    return condition()
  }
}
