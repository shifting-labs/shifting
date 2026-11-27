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
@testable import ShiftingSync
import Testing

private let codeScope = String(repeating: "b", count: 64)
private let codeTime: Int64 = 2_000_000_000_000

@Test func shortCodeUnlocksOnlyTheExistingInvitationAndClaim() throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "012345", now: codeTime)
  let attempt = try PairingCodeAttempt.prepare(code: "012345", offer: host.offer, phone: phone,
                                               phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  let response = try host.respond(to: attempt.exchange, now: codeTime)
  let decoded = try attempt.open(response: response, now: codeTime)
  #expect(decoded.secret == invitation.secret)
  #expect(decoded.invitationID == invitation.invitationID)
  #expect(try host.acceptedPhone == (phone.publicIdentity))
  let claim = try PairingClaim.create(invitation: decoded, phone: phone, name: "My iPhone", now: codeTime)
  #expect(try claim.verify(invitation: invitation, now: codeTime).phoneID == phone.id)
  #expect(try host.respond(to: attempt.exchange, now: codeTime) == response)
  for payload in [host.offer.payload, attempt.exchange.payload, response.payload] {
    #expect(!String(decoding: payload, as: UTF8.self).contains(invitation.secret.base64EncodedString()))
  }
}

@Test func wrongCodeConsumesOneOfferWithoutRevealingTheInvitation() throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "123456", now: codeTime)
  let wrong = try PairingCodeAttempt.prepare(code: "654321", offer: host.offer, phone: phone,
                                             phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  let rejected = try host.respond(to: wrong.exchange, now: codeTime)
  #expect(try PairingCodeResponse.decode(rejected.payload).status == .rejected)
  #expect(try PairingCodeResponse.decode(rejected.payload).encryptedInvitation == nil)
  #expect(host.acceptedPhone == nil)
  #expect(throws: PairingError.codeRejected) { try wrong.open(response: rejected, now: codeTime) }
  let secondGuess = try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone,
                                                   phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  #expect(throws: PairingError.invalidInvitationProof) { try host.respond(to: secondGuess.exchange, now: codeTime) }
}

@Test func codeProofBindsThePhoneKeyAndNameToTheExchange() throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity(), attacker = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "123456", now: codeTime)
  let attempt = try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone,
                                               phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  let value = try PairingCodeExchange.decode(attempt.exchange.payload)
  let changed = try PairingCodeExchange(version: value.version, offerID: value.offerID, macID: value.macID,
                                        accountScope: value.accountScope, exchangeID: value.exchangeID,
                                        phoneID: attacker.id, phoneName: "Another iPhone", phonePublicKey: attacker.publicIdentity.publicKey,
                                        message: value.message, clientConfirmation: value.clientConfirmation,
                                        issuedAt: value.issuedAt, expiresAt: value.expiresAt)
  let response = try host.respond(to: attacker.sign(payload: changed.encoded(), purpose: .pairingExchange), now: codeTime)
  #expect(try PairingCodeResponse.decode(response.payload).status == .rejected)
  #expect(host.acceptedPhone == nil)
}

@Test func codeExchangeCannotCrossMacsOffersOrResponses() throws {
  let mac = DeviceIdentity(), otherMac = DeviceIdentity(), phone = DeviceIdentity()
  let first = try PairingInvitation.create(mac: mac.publicIdentity, name: "Mac A", accountScope: codeScope, now: codeTime)
  let second = try PairingInvitation.create(mac: otherMac.publicIdentity, name: "Mac B", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: first, mac: mac, code: "123456", now: codeTime)
  let other = try PairingCodeHost(invitation: second, mac: otherMac, code: "123456", now: codeTime)
  let attempt = try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone,
                                               phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  #expect(throws: PairingError.wrongDevice) { try other.respond(to: attempt.exchange, now: codeTime) }
  let response = try host.respond(to: attempt.exchange, now: codeTime)
  let forged = try otherMac.sign(payload: response.payload, purpose: .pairingResponse)
  #expect(throws: PairingError.invalidSignature) { try attempt.open(response: forged, now: codeTime) }
  let laterAttempt = try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone,
                                                    phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  #expect(throws: PairingError.wrongDevice) { try laterAttempt.open(response: response, now: codeTime) }
}

@Test func shortCodeRejectsExpiredWrongScopeAndNonCanonicalMessages() throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "123456", now: codeTime)
  #expect(throws: PairingError.expired) {
    try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone, phoneName: "My iPhone",
                                   accountScope: codeScope, now: invitation.expiresAt)
  }
  #expect(throws: PairingError.wrongAccount) {
    try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone, phoneName: "My iPhone",
                                   accountScope: String(repeating: "c", count: 64), now: codeTime)
  }
  #expect(throws: PairingError.invalidData) {
    try PairingCodeAttempt.prepare(code: "１２３４５６", offer: host.offer, phone: phone,
                                   phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  }
  var unknown = try #require(JSONSerialization.jsonObject(with: host.offer.payload) as? [String: Any])
  unknown["unknown"] = "extra"
  let bytes = try JSONSerialization.data(withJSONObject: unknown, options: [.sortedKeys, .withoutEscapingSlashes])
  #expect(throws: PairingError.invalidData) { try PairingCodeOffer.decode(bytes) }
}

@Test func codeResponseRequiresTheAuthenticatedCiphertext() throws {
  let mac = DeviceIdentity(), phone = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "123456", now: codeTime)
  let attempt = try PairingCodeAttempt.prepare(code: "123456", offer: host.offer, phone: phone,
                                               phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  let response = try PairingCodeResponse.decode(host.respond(to: attempt.exchange, now: codeTime).payload)
  var ciphertext = try #require(response.encryptedInvitation)
  ciphertext[ciphertext.startIndex] ^= 1
  let changed = PairingCodeResponse(version: response.version, offerID: response.offerID, macID: response.macID,
                                    accountScope: response.accountScope, exchangeID: response.exchangeID, phoneID: response.phoneID,
                                    status: .accepted, encryptedInvitation: ciphertext, issuedAt: response.issuedAt, expiresAt: response.expiresAt)
  let signed = try mac.sign(payload: changed.encoded(), purpose: .pairingResponse)
  #expect(throws: PairingError.invalidInvitationProof) { try attempt.open(response: signed, now: codeTime) }
  #expect(throws: PairingError.expired) { try attempt.open(response: signed, now: invitation.expiresAt) }
}

@Test func discoveryCannotSubstituteTheMacKeyAndRelayTheCodeProof() throws {
  let mac = DeviceIdentity(), attacker = DeviceIdentity(), phone = DeviceIdentity()
  let invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "My Mac", accountScope: codeScope, now: codeTime)
  let host = try PairingCodeHost(invitation: invitation, mac: mac, code: "123456", now: codeTime)
  let value = try PairingCodeOffer.decode(host.offer.payload)
  let substituted = try PairingCodeOffer(version: value.version, invitationID: value.invitationID, offerID: value.offerID,
                                         macID: value.macID, accountScope: value.accountScope, macName: value.macName,
                                         macPublicKey: attacker.publicIdentity.publicKey, message: value.message,
                                         issuedAt: value.issuedAt, expiresAt: value.expiresAt)
  let offer = try attacker.sign(payload: substituted.encoded(), purpose: .pairingOffer)
  let attempt = try PairingCodeAttempt.prepare(code: "123456", offer: offer, phone: phone,
                                               phoneName: "My iPhone", accountScope: codeScope, now: codeTime)
  let response = try host.respond(to: attempt.exchange, now: codeTime)
  #expect(try PairingCodeResponse.decode(response.payload).status == .rejected)
  #expect(host.acceptedPhone == nil)
  #expect(throws: PairingError.invalidSignature) { try attempt.open(response: response, now: codeTime) }
}
