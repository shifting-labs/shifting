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

@Test func pairingClaimProvesInvitationAndDeviceWithoutUploadingSecret() throws {
  let fixture = try PairingFixture()
  let invitation = fixture.invitation
  let encoded = try fixture.claim.encoded()
  let decoded = try PairingClaim.decode(encoded)
  #expect(try decoded.verify(invitation: invitation, now: fixture.now) == fixture.payload)
  let fields = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
  #expect(Set(fields.keys) == ["payload", "signature", "authenticationCode"])
  #expect(!String(decoding: encoded + decoded.payload, as: UTF8.self).contains(invitation.secret.base64EncodedString()))
  #expect(!String(reflecting: invitation).contains(invitation.secret.base64EncodedString()))
}

@Test func pairingRejectsKeySubstitutionAndSignaturePurposeConfusion() throws {
  let fixture = try PairingFixture()
  let replacement = try DeviceIdentity().publicIdentity
  let tampered = try alteredJSON(fixture.claim.payload, changes: ["phonePublicKey": replacement.publicKey.base64EncodedString()])
  let substituted = try PairingClaim(payload: tampered, signature: fixture.claim.signature, authenticationCode: fixture.claim.authenticationCode)
  #expect(throws: PairingError.invalidInvitationProof) { try substituted.verify(invitation: fixture.invitation, now: fixture.now) }

  let hmac = Data(HMAC<SHA256>.authenticationCode(for: SignaturePurpose.pairingClaim.prefix + tampered,
                                                  using: SymmetricKey(data: fixture.invitation.secret)))
  let wrongSignature = try PairingClaim(payload: tampered, signature: fixture.claim.signature, authenticationCode: hmac)
  #expect(throws: PairingError.invalidSignature) { try wrongSignature.verify(invitation: fixture.invitation, now: fixture.now) }
  let signed = try SignedPayload(payload: fixture.claim.payload, signature: fixture.claim.signature)
  #expect(throws: PairingError.invalidSignature) { try signed.verify(publicKey: fixture.payload.phonePublicKey, purpose: .remoteRequest) }
}

@Test func pairingBindsMacInvitationAndExpiry() throws {
  let fixture = try PairingFixture()
  let other = try PairingInvitation.create(mac: fixture.mac.publicIdentity, name: "Other invitation", accountScope: fixture.scope, now: fixture.now)
  #expect(throws: PairingError.wrongDevice) { try fixture.claim.verify(invitation: other, now: fixture.now) }
  #expect(throws: PairingError.expired) { try fixture.claim.verify(invitation: fixture.invitation, now: fixture.invitation.expiresAt) }
  #expect(throws: PairingError.notYetValid) { try fixture.claim.verify(invitation: fixture.invitation, now: fixture.now - 30001) }
  let slightlyBehind = try PairingClaim.create(invitation: fixture.invitation, phone: fixture.phone, name: "Phone", now: fixture.now - 30000)
  #expect(try slightlyBehind.verify(invitation: fixture.invitation, now: fixture.now).expiresAt <= fixture.invitation.expiresAt)
}

@Test func pairingWireRejectsUnknownDuplicateAndMalformedFields() throws {
  let fixture = try PairingFixture()
  let unknown = try alteredJSON(fixture.claim.payload, changes: ["other": "ignored"])
  #expect(throws: PairingError.invalidData) { try PairingClaimPayload.decode(unknown) }
  let original = String(decoding: fixture.claim.payload, as: UTF8.self)
  let duplicate = Data(("{\"version\":1," + original.dropFirst()).utf8)
  #expect(throws: PairingError.invalidData) { try PairingClaimPayload.decode(duplicate) }
  #expect(throws: PairingError.unsupportedVersion) {
    try PairingClaimPayload.decode(alteredJSON(fixture.claim.payload, changes: ["version": 2]))
  }
  for value in ["phoneID": "1-1-1-1-1", "phoneName": String(repeating: "é", count: 61), "phonePublicKey": Data(repeating: 0, count: 91).base64EncodedString()] {
    #expect(throws: PairingError.invalidData) { try PairingClaimPayload.decode(alteredJSON(fixture.claim.payload, changes: [value.key: value.value])) }
  }
  #expect(throws: PairingError.invalidData) { try PairingClaim.decode(Data(repeating: 0, count: 12 * 1024 + 1)) }
}

@Test func grantReceiptsPinBothIdentitiesAndDistinguishRevocationFromLease() throws {
  let fixture = try PairingFixture()
  let grant = try fixture.grant()
  let signed = try fixture.mac.sign(payload: grant.encoded(), purpose: .pairingGrant)
  let verified = try signed.verifiedGrant(mac: fixture.mac.publicIdentity, phone: fixture.phone.publicIdentity, accountScope: fixture.scope, now: fixture.now)
  try verified.checkAcknowledgement(claim: fixture.payload)
  #expect(verified.status == .active)
  #expect(throws: PairingError.invalidSignature) {
    try signed.verifiedGrant(mac: DeviceIdentity().publicIdentity, phone: fixture.phone.publicIdentity, accountScope: fixture.scope, now: fixture.now)
  }
  #expect(throws: PairingError.expired) {
    try verified.checkReceipt(mac: fixture.mac.publicIdentity, phone: fixture.phone.publicIdentity, accountScope: fixture.scope, now: verified.expiresAt)
  }
  let revoked = try fixture.grant(status: .revoked)
  let receipt = try fixture.mac.sign(payload: revoked.encoded(), purpose: .pairingGrant)
  #expect(try receipt.verifiedGrant(mac: fixture.mac.publicIdentity, phone: fixture.phone.publicIdentity, accountScope: fixture.scope, now: fixture.now).status == .revoked)
}

@Test func signedRequestsCannotMoveBetweenGrantsDevicesOrAccounts() throws {
  let fixture = try PairingFixture()
  let now = Date(timeIntervalSince1970: Double(fixture.now) / 1000)
  let request = try RemoteRequest(requestID: UUID(), phoneID: fixture.phone.id, destinationMacID: fixture.mac.id,
                                  accountScope: fixture.scope, createdAt: now, expiresAt: now.addingTimeInterval(300),
                                  operation: .stop(target: .task(taskID: "task", turnID: "turn")))
  let grant = try fixture.grant()
  let signed = try fixture.phone.sign(request: request, grantID: grant.grantID)
  #expect(try signed.verifiedRequest(grant: grant, accountScope: fixture.scope, destinationMacID: fixture.mac.id, now: now) == request)
  #expect(throws: PairingError.wrongDevice) {
    try signed.verifiedRequest(grant: fixture.grant(grantID: UUID()), accountScope: fixture.scope, destinationMacID: fixture.mac.id, now: now)
  }
  #expect(throws: PairingError.revoked) {
    try signed.verifiedRequest(grant: fixture.grant(status: .revoked), accountScope: fixture.scope, destinationMacID: fixture.mac.id, now: now)
  }
  #expect(throws: PairingError.wrongAccount) {
    try signed.verifiedRequest(grant: grant, accountScope: String(repeating: "b", count: 64), destinationMacID: fixture.mac.id, now: now)
  }
  #expect(throws: RequestError.expired) {
    try signed.verifiedRequest(grant: grant, accountScope: fixture.scope, destinationMacID: fixture.mac.id, now: request.expiresAt)
  }
}

@Test func pairingScopeSeparatesContainersEnvironmentsAndAccounts() throws {
  let scope = try PairingAccount.scope(containerIdentifier: "iCloud.com.example.app", environment: "Development", userRecordName: "opaque-account")
  #expect(scope.count == 64)
  #expect(try scope != (PairingAccount.scope(containerIdentifier: "iCloud.com.example.app", environment: "Production", userRecordName: "opaque-account")))
  #expect(try scope != (PairingAccount.scope(containerIdentifier: "iCloud.com.example.other", environment: "Development", userRecordName: "opaque-account")))
  #expect(try scope != (PairingAccount.scope(containerIdentifier: "iCloud.com.example.app", environment: "Development", userRecordName: "another-account")))
  #expect(throws: PairingError.invalidData) {
    try PairingAccount.scope(containerIdentifier: "iCloud.com.example.app\nProduction", environment: "Development", userRecordName: "opaque-account")
  }
}

@Test func javaClaimFixtureUsesDERKeysAndExactDomainBytes() throws {
  let url = try #require(Bundle.module.url(forResource: "pairing-claim", withExtension: "json", subdirectory: "Fixtures"))
  let claim = try PairingClaim.decode(Data(contentsOf: url))
  let payload = try PairingClaimPayload.decode(claim.payload)
  try SignedPayload(payload: claim.payload, signature: claim.signature).verify(publicKey: payload.phonePublicKey, purpose: .pairingClaim)
  #expect(HMAC<SHA256>.isValidAuthenticationCode(claim.authenticationCode, authenticating: SignaturePurpose.pairingClaim.prefix + claim.payload,
                                                 using: SymmetricKey(data: Data(repeating: 0x22, count: 32))))
  #expect(payload.phonePublicKey.count == 91)
  #expect(payload.issuedAt == 2_000_000_000_000)
}

private struct PairingFixture {
  let now: Int64 = 2_000_000_000_000
  let scope = String(repeating: "a", count: 64)
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let invitation: PairingInvitation
  let claim: PairingClaim
  let payload: PairingClaimPayload

  init() throws {
    invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "Test Mac", accountScope: scope, now: now)
    claim = try PairingClaim.create(invitation: invitation, phone: phone, name: "Test iPhone", now: now)
    payload = try PairingClaimPayload.decode(claim.payload)
  }

  func grant(status: PairingGrantStatus = .active, grantID: UUID? = nil) throws -> PairingGrant {
    try PairingGrant(grantID: grantID ?? invitation.invitationID, claimID: payload.claimID, macID: mac.id, accountScope: scope,
                     macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                     phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + PairingValidation.receiptLifetime,
                     revision: status == .active ? 1 : 2, status: status)
  }
}

private func alteredJSON(_ data: Data, changes: [String: Any]) throws -> Data {
  var fields = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
  for (key, value) in changes {
    fields[key] = value
  }
  return try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys, .withoutEscapingSlashes])
}

/// A task host has no iCloud account: its grants carry its own scope, made from its ID, so another device's ID or an iCloud
/// account's scope never passes for it.
@Test func aTaskHostsGrantCarriesItsOwnScope() throws {
  let host = DeviceIdentity()
  let phone = DeviceIdentity()
  func grant(_ scope: String) throws -> PairingGrant {
    try PairingGrant(grantID: UUID(), claimID: UUID(), macID: host.id, accountScope: scope, macName: "Cloud host", macPublicKey: host.publicIdentity.publicKey,
                     phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 1, expiresAt: 2, revision: 1, status: .active)
  }
  let scope = PairingAccount.scope(hostID: host.id)
  #expect(scope.count == 64 && scope == PairingAccount.scope(hostID: host.id) && scope != PairingAccount.scope(hostID: phone.id))
  #expect(try grant(scope).isHost)
  #expect(try !grant(PairingAccount.scope(hostID: phone.id)).isHost)
  #expect(try !grant(PairingAccount.scope(containerIdentifier: "iCloud.com.example.app", environment: "Development", userRecordName: "opaque-account")).isHost)
}
