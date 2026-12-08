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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation
@testable import ShiftingSync
import Testing
#if canImport(Security)
  import Security
#endif

private let now: Int64 = 2_000_000_000_000
private let scope = String(repeating: "a", count: 64)

private struct LinkFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let macNonce: Data
  let phoneNonce: Data
  let certificate: Data

  init() throws {
    macNonce = try LinkProtocol.nonce()
    phoneNonce = try LinkProtocol.nonce()
    certificate = LinkProtocol.certificateHash(Data("certificate".utf8))
  }

  func grant(_ status: PairingGrantStatus = .active, expiresAt: Int64 = now + 86_400_000) throws -> PairingGrant {
    try PairingGrant(grantID: grantID, claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                     phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now - 1000,
                     expiresAt: expiresAt, revision: status == .active ? 1 : 2, status: status)
  }

  func hello(signedBy signer: DeviceIdentity? = nil, nonce: Data? = nil, certificate: Data? = nil) throws -> SignedPayload {
    try LinkHello(macID: mac.id, phoneID: phone.id, grantID: grantID, macNonce: nonce ?? macNonce, phoneNonce: phoneNonce,
                  certificate: certificate ?? self.certificate).signed(by: signer ?? phone)
  }
}

@Test func aHelloIsAcceptedOnlyFromAnActiveGrantsPhoneOverThisNonceAndCertificate() throws {
  let fixture = try LinkFixture()
  let active = try [fixture.grant()]
  let accepted = try fixture.hello().verifiedLinkHello(grants: active, macID: fixture.mac.id, nonce: fixture.macNonce, certificate: fixture.certificate, now: now)
  #expect(accepted.1.grantID == fixture.grantID && accepted.0.phoneNonce == fixture.phoneNonce)
  #expect(throws: PairingError.invalidSignature) {
    try fixture.hello(signedBy: DeviceIdentity()).verifiedLinkHello(grants: active, macID: fixture.mac.id, nonce: fixture.macNonce,
                                                                    certificate: fixture.certificate, now: now)
  }
  #expect(throws: PairingError.revoked) {
    try fixture.hello().verifiedLinkHello(grants: [fixture.grant(.revoked)], macID: fixture.mac.id, nonce: fixture.macNonce,
                                          certificate: fixture.certificate, now: now)
  }
  #expect(throws: PairingError.revoked) {
    try fixture.hello().verifiedLinkHello(grants: [fixture.grant(expiresAt: now)], macID: fixture.mac.id, nonce: fixture.macNonce,
                                          certificate: fixture.certificate, now: now)
  }
  // A hello signed for an earlier connection's challenge, or seen through another certificate, is a replay or a relay.
  #expect(throws: LinkError.staleNonce) {
    try fixture.hello(nonce: LinkProtocol.nonce()).verifiedLinkHello(grants: active, macID: fixture.mac.id, nonce: fixture.macNonce,
                                                                     certificate: fixture.certificate, now: now)
  }
  #expect(throws: LinkError.wrongCertificate) {
    try fixture.hello(certificate: LinkProtocol.certificateHash(Data("relay".utf8)))
      .verifiedLinkHello(grants: active, macID: fixture.mac.id, nonce: fixture.macNonce, certificate: fixture.certificate, now: now)
  }
  #expect(throws: PairingError.wrongDevice) {
    try fixture.hello().verifiedLinkHello(grants: active, macID: UUID(), nonce: fixture.macNonce, certificate: fixture.certificate, now: now)
  }
}

@Test func aWelcomeProvesThePairedMacOnThisCertificate() throws {
  let fixture = try LinkFixture()
  let grant = try fixture.grant()
  let welcome = try LinkWelcome(macID: fixture.mac.id, phoneID: fixture.phone.id, phoneNonce: fixture.phoneNonce, certificate: fixture.certificate)
  try welcome.signed(by: fixture.mac).verifyLinkWelcome(grant: grant, phoneNonce: fixture.phoneNonce, certificate: fixture.certificate)
  #expect(throws: PairingError.invalidSignature) {
    try welcome.signed(by: DeviceIdentity()).verifyLinkWelcome(grant: grant, phoneNonce: fixture.phoneNonce, certificate: fixture.certificate)
  }
  #expect(throws: LinkError.staleNonce) {
    try welcome.signed(by: fixture.mac).verifyLinkWelcome(grant: grant, phoneNonce: LinkProtocol.nonce(), certificate: fixture.certificate)
  }
  #expect(throws: LinkError.wrongCertificate) {
    try welcome.signed(by: fixture.mac).verifyLinkWelcome(grant: grant, phoneNonce: fixture.phoneNonce, certificate: LinkProtocol.certificateHash(Data()))
  }
  // The phone's own hello purpose can't stand in for the Mac's welcome.
  let hello = try fixture.hello()
  #expect(throws: (any Error).self) { try hello.verifyLinkWelcome(grant: grant, phoneNonce: fixture.phoneNonce, certificate: fixture.certificate) }
}

@Test func framesSplitAcrossReadsAndALengthPastTheLimitEndsTheLink() throws {
  let fixture = try LinkFixture()
  let hello = try LinkMessage.hello(fixture.hello())
  let both = try LinkFrames.encode(.challenge(fixture.macNonce)) + LinkFrames.encode(hello)
  var frames = LinkFrames()
  #expect(try frames.receive(both.prefix(10)).isEmpty)
  #expect(try frames.receive(both.dropFirst(10)) == [.challenge(fixture.macNonce), hello])
  // An unknown frame from a newer peer is skipped, not a failure.
  let newer = try PairingCodec.encode(["type": "presence"])
  #expect(try frames.receive(withUnsafeBytes(of: UInt32(newer.count).bigEndian) { Data($0) } + newer) == [.unknown])
  // Before the hello a peer is unknown, so a frame bigger than the handshake limit is refused from its length alone.
  var handshake = LinkFrames()
  #expect(throws: LinkError.frameTooLarge) { try handshake.receive(Data([0, 0, 0x40, 0x01])) }
  var linked = LinkFrames(limit: LinkProtocol.maximumFrameBytes)
  #expect(try linked.receive(Data([0, 0, 0x40, 0x01])).isEmpty)
  var oversized = LinkFrames(limit: LinkProtocol.maximumFrameBytes)
  #expect(throws: LinkError.frameTooLarge) { try oversized.receive(Data([0, 0x40, 0, 0x01])) }
  var malformed = LinkFrames()
  #expect(throws: LinkError.invalidFrame) { try malformed.receive(Data([0, 0, 0, 2]) + Data("{}".utf8)) }
}

@Test func threeFailedHellosPauseNewLinksForAMinute() {
  var guardian = LinkGuard()
  let start = Date(timeIntervalSince1970: 1_000_000)
  guardian.fail(now: start)
  guardian.succeed()
  guardian.fail(now: start)
  guardian.fail(now: start)
  #expect(guardian.admits(now: start))
  guardian.fail(now: start)
  #expect(!guardian.admits(now: start.addingTimeInterval(59)))
  #expect(guardian.admits(now: start.addingTimeInterval(60)))
}

@Test func watchesTravelAndWaitInOrderBesideTheReads() throws {
  let fixture = try LinkFixture()
  let signed = try fixture.hello()
  for message in [LinkMessage.watch(signed), .unwatch(signed)] {
    #expect(try LinkMessage.decode(message.encoded()) == message)
  }
  // An older peer skips them.
  #expect(try LinkMessage.decode(Data(#"{"type":"later"}"#.utf8)) == .unknown)
  var inbox = LinkInbox()
  #expect(inbox.add(.watch(signed)) && inbox.add(.unwatch(signed)) && inbox.add(.watch(signed)))
  #expect(inbox.drain().interests.isEmpty)
  #expect(inbox.drainWatches() == [.watch(signed), .unwatch(signed), .watch(signed)] && inbox.drainWatches().isEmpty)
}

@Test func aFrameSentTwiceWaitsOnceAndTheInboxIsBounded() throws {
  let fixture = try LinkFixture()
  let signed = try fixture.hello()
  var inbox = LinkInbox()
  #expect(inbox.add(.request(signed)) && !inbox.add(.request(signed)) && inbox.add(.interest(signed)) && !inbox.add(.welcome(signed)))
  let drained = inbox.drain()
  #expect(drained.requests == [signed] && drained.interests == [signed] && !drained.more && inbox.requests.isEmpty)
  for _ in 0 ..< LinkInbox.capacity {
    #expect(try inbox.add(.request(fixture.hello(nonce: LinkProtocol.nonce()))))
  }
  #expect(try !inbox.add(.request(fixture.hello(nonce: LinkProtocol.nonce()))))
}

@Test func theServiceTagNamesNoMac() {
  let mac = UUID()
  let tag = LinkProtocol.macTag(mac)
  #expect(tag.count == 16 && tag == LinkProtocol.macTag(mac) && tag != LinkProtocol.macTag(UUID()))
  #expect(!mac.uuidString.lowercased().contains(tag))
}

#if canImport(Security)
  /// Linux has no certificate parser here; the link's TLS is Apple-only.
  @Test func theCertificateCarriesTheKeyThatSignsIt() throws {
    let key = P256.Signing.PrivateKey()
    let der = try LinkCertificate.der(publicKey: key.publicKey.x963Representation, serial: Data(repeating: 0xFF, count: 8),
                                      notBefore: Date(timeIntervalSince1970: 1_700_000_000), notAfter: Date(timeIntervalSince1970: 4_000_000_000))
    {
      try key.signature(for: $0).derRepresentation
    }
    let certificate = try #require(SecCertificateCreateWithData(nil, der as CFData))
    #expect(SecCertificateCopySubjectSummary(certificate) as String? == "Shifting")
    // UTCTime before 2050, GeneralizedTime from then on.
    #expect(der.range(of: Data([0x17, 13]) + Data("231114221320Z".utf8)) != nil)
    #expect(der.range(of: Data([0x18, 15]) + Data("20961002070640Z".utf8)) != nil)
    let publicKey = try #require(SecCertificateCopyKey(certificate))
    #expect(SecKeyCopyExternalRepresentation(publicKey, nil) as Data? == key.publicKey.x963Representation)
  }
#endif

@Test func thePhoneTrustsALinkOnlyAfterItsMacsWelcomeOnTheCertificateTLSShowed() throws {
  let fixture = try LinkFixture()
  let grant = try fixture.grant()
  var session = try LinkClientSession(grant: grant, phone: fixture.phone, certificate: fixture.certificate)
  let projection = try SignedPayload(payload: Data("{}".utf8), signature: fixture.hello().signature)
  // Nothing the Mac's turn carries is taken before the welcome.
  #expect(throws: LinkError.invalidFrame) { try session.receive(.projection(projection)) }
  guard case let .hello(signed) = try session.receive(.challenge(fixture.macNonce)) else { throw LinkError.invalidFrame }
  let hello = try signed.verifiedLinkHello(grants: [grant], macID: fixture.mac.id, nonce: fixture.macNonce, certificate: fixture.certificate, now: now).0
  #expect(throws: LinkError.invalidFrame) { try session.receive(.challenge(fixture.macNonce)) }
  // A welcome for another certificate means TLS reached someone else: refused, so the phone stays on iCloud.
  var relayed = session
  let other = try LinkWelcome(macID: fixture.mac.id, phoneID: fixture.phone.id, phoneNonce: hello.phoneNonce,
                              certificate: LinkProtocol.certificateHash(Data("relay".utf8))).signed(by: fixture.mac)
  #expect(throws: LinkError.wrongCertificate) { try relayed.receive(.welcome(other)) }
  #expect(!relayed.isVerified)
  let welcome = try LinkWelcome(macID: fixture.mac.id, phoneID: fixture.phone.id, phoneNonce: hello.phoneNonce, certificate: fixture.certificate)
    .signed(by: fixture.mac)
  #expect(try session.receive(.welcome(welcome)) == nil && session.isVerified)
  #expect(try session.receive(.projection(projection)) == nil && session.receive(.unknown) == nil)
  #expect(throws: LinkError.invalidFrame) { try session.receive(.request(projection)) }
  #expect(throws: PairingError.wrongDevice) { try LinkClientSession(grant: grant, phone: DeviceIdentity(), certificate: fixture.certificate) }
}

/// A burst from the phone leaves the inbox no faster than one Mac turn takes it, oldest first, so none is dropped on the way.
@Test func aBurstLeavesTheInboxTwoRequestsAndFourReadsAtATimeInOrder() throws {
  let fixture = try LinkFixture()
  let requests = try (0 ..< 5).map { _ in try fixture.hello(nonce: LinkProtocol.nonce()) }
  let reads = try (0 ..< 5).map { _ in try fixture.hello(nonce: LinkProtocol.nonce()) }
  var inbox = LinkInbox()
  let added = requests.map { inbox.add(.request($0)) } + reads.map { inbox.add(.interest($0)) }
  #expect(!added.contains(false))
  let first = inbox.drain()
  #expect(first.requests == Array(requests[0 ..< 2]) && first.interests == Array(reads[0 ..< 4]) && first.more)
  let second = inbox.drain()
  #expect(second.requests == Array(requests[2 ..< 4]) && second.interests == [reads[4]] && second.more)
  let last = inbox.drain()
  #expect(last.requests == [requests[4]] && last.interests.isEmpty && !last.more)
}
