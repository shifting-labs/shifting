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
@testable import HelperPairing
import ShiftingSync
import Testing

@Test func codeExchangeKeepsTheExistingClaimBehindConfirmedEncryptedDelivery() throws {
  let f = try PairingSessionFixture()
  #expect(f.session.code.count == 6)
  #expect(f.session.code.utf8.allSatisfy { (48 ... 57).contains($0) })
  let attempt = try f.attempt()
  let exchange = try f.document(attempt)
  try f.session.receive(exchange, now: f.now)
  let response = try #require(f.session.pendingResponse)
  #expect(f.session.acceptedPhone == nil)
  let delivered = try attempt.open(response: SignedPayload.decode(response.payload), now: f.now)
  #expect(delivered.secret == f.invitation.secret)
  #expect(!String(decoding: response.payload, as: UTF8.self).contains(f.invitation.secret.base64EncodedString()))
  let claim = try PairingClaim.create(invitation: delivered, phone: f.phone, name: "Test phone", now: f.now)
  #expect(throws: PairingError.invalidInvitationProof) { try f.session.verify(claim, now: f.now) }
  try f.session.responsePublished(now: f.now)
  #expect(try f.session.acceptedPhone == (f.phone.publicIdentity))
  #expect(f.session.offer == nil)
  #expect(f.session.pendingResponse == nil)
  #expect(try f.session.verify(claim, now: f.now).phoneID == f.phone.id)
}

@Test func lostResponseSaveKeepsTheExactCiphertextAndDoesNotConsumeAnotherAttempt() throws {
  let f = try PairingSessionFixture()
  let attempt = try f.attempt()
  let exchange = try f.document(attempt)
  try f.session.receive(exchange, now: f.now)
  let response = try #require(f.session.pendingResponse)
  try f.session.receive(exchange, now: f.now + 1000)
  #expect(f.session.pendingResponse == response)
  #expect(f.session.attempts == 1)
  #expect(f.session.awaitingOfferID == nil)
  try f.session.responsePublished(now: f.now + 2000)
  try f.session.receive(exchange, now: f.now + 3000)
  #expect(f.session.pendingResponse == nil)
  #expect(f.session.attempts == 1)
}

@Test func wrongCodesHaveFiveFreshOffersWithoutExtendingTheInvitation() throws {
  let f = try PairingSessionFixture()
  let wrongCode = f.session.code == "000000" ? "111111" : "000000"
  var offerIDs = Set<UUID>()
  for count in 1 ... HelperPairingSession.maximumAttempts {
    let attempt = try f.attempt(code: wrongCode)
    #expect(offerIDs.insert(attempt.offer.offerID).inserted)
    #expect(attempt.offer.expiresAt == f.invitation.expiresAt)
    try f.session.receive(f.document(attempt), now: f.now + Int64(count))
    let response = try #require(f.session.pendingResponse)
    #expect(throws: PairingError.codeRejected) {
      try attempt.open(response: SignedPayload.decode(response.payload), now: f.now + Int64(count))
    }
    #expect(f.session.attempts == min(count + 1, 5))
    try f.session.responsePublished(now: f.now + Int64(count))
  }
  #expect(f.session.exhausted)
  #expect(f.session.attempts == 5)
  #expect(f.session.offer == nil)
  #expect(f.session.acceptedPhone == nil)
}

@Test func aWrongCodePreparesTheNextOfferBeforeRejectionDelivery() throws {
  let f = try PairingSessionFixture()
  let wrong = try f.attempt(code: f.session.code == "000000" ? "111111" : "000000")
  let exchange = try f.document(wrong)
  try f.session.receive(exchange, now: f.now)
  let response = try #require(f.session.pendingResponse)
  let next = try f.attempt()
  #expect(next.offer.offerID != wrong.offer.offerID)
  #expect(f.session.awaitingOfferID == nil)
  try f.session.receive(exchange, now: f.now)
  #expect(f.session.pendingResponse == response)
  #expect(f.session.attempts == 2)
  try f.session.responsePublished(now: f.now)
  #expect(f.session.awaitingOfferID == next.offer.offerID)
  try f.session.receive(f.document(next), now: f.now)
  try f.session.responsePublished(now: f.now)
  #expect(try f.session.acceptedPhone == (f.phone.publicIdentity))
}

@Test func malformedExchangeRetiresItsContextAndCountsTowardTheSameLimit() throws {
  let f = try PairingSessionFixture()
  for count in 1 ... HelperPairingSession.maximumAttempts {
    let id = try #require(f.session.awaitingOfferID)
    let malformed = try CloudDocument(key: CloudDocument.key(.pairingExchange, id: id), kind: .pairingExchange,
                                      macID: f.mac.id, expiresAt: f.expiry, payload: Data("invalid".utf8))
    try f.session.receive(malformed, now: f.now)
    #expect(f.session.pendingResponse == nil)
    #expect(f.session.awaitingOfferID != id)
    #expect(f.session.attempts == min(count + 1, 5))
  }
  #expect(f.session.exhausted)
}

@Test func aConfirmedCodeExchangeCannotAuthorizeAnotherPhoneClaim() throws {
  let f = try PairingSessionFixture()
  try f.session.receive(f.document(f.attempt()), now: f.now)
  try f.session.responsePublished(now: f.now)
  let other = DeviceIdentity()
  let claim = try PairingClaim.create(invitation: f.invitation, phone: other, name: "Other phone", now: f.now)
  #expect(throws: PairingError.wrongDevice) { try f.session.verify(claim, now: f.now) }
}

@Test func anExpiredSessionCannotReleaseOrVerifyAnInvitation() throws {
  let f = try PairingSessionFixture()
  let exchange = try f.document(f.attempt())
  #expect(throws: PairingError.expired) { try f.session.receive(exchange, now: f.invitation.expiresAt) }
  try f.session.receive(exchange, now: f.now)
  #expect(throws: PairingError.expired) { try f.session.responsePublished(now: f.invitation.expiresAt) }
  let claim = try PairingClaim.create(invitation: f.invitation, phone: f.phone, name: "Test phone", now: f.now)
  #expect(throws: PairingError.expired) { try f.session.verify(claim, now: f.invitation.expiresAt) }
}

private struct PairingSessionFixture {
  let now: Int64 = 2_000_000_000_000
  let scope = String(repeating: "a", count: 64)
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let invitation: PairingInvitation
  let session: HelperPairingSession
  var expiry: Date {
    Date(timeIntervalSince1970: Double(invitation.expiresAt) / 1000)
  }

  init() throws {
    invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "Test Mac", accountScope: scope, now: now)
    session = try HelperPairingSession(invitation: invitation, mac: mac, now: now)
  }

  func attempt(code: String? = nil) throws -> PairingCodeAttempt {
    let offer = try #require(session.offer)
    return try PairingCodeAttempt.prepare(code: code ?? session.code, offer: SignedPayload.decode(offer.payload), phone: phone,
                                          phoneName: "Test phone", accountScope: scope, now: now)
  }

  func document(_ attempt: PairingCodeAttempt) throws -> CloudDocument {
    try CloudDocument(key: CloudDocument.key(.pairingExchange, id: attempt.offer.offerID), kind: .pairingExchange,
                      macID: mac.id, expiresAt: expiry, payload: attempt.exchange.encoded())
  }
}
