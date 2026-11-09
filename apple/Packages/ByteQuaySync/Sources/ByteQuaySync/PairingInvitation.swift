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

public struct PairingInvitation: Codable, Sendable, CustomDebugStringConvertible {
  public let version: Int
  public let invitationID: UUID
  public let macID: UUID
  public let accountScope: String
  public let macName: String
  public let macPublicKey: Data
  public let secret: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(version: Int = 1, invitationID: UUID, macID: UUID, accountScope: String, macName: String,
              macPublicKey: Data, secret: Data, issuedAt: Int64, expiresAt: Int64) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(macName)
    try PairingValidation.publicKey(macPublicKey)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.invitationLifetime)
    guard secret.count == 32 else { throw PairingError.invalidData }
    self.version = version
    self.invitationID = invitationID
    self.macID = macID
    self.accountScope = accountScope
    self.macName = macName
    self.macPublicKey = macPublicKey
    self.secret = secret
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  private enum CodingKeys: String, CodingKey {
    case version, invitationID, macID, accountScope, macName, macPublicKey, secret, issuedAt, expiresAt
  }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), invitationID: v.decode(UUID.self, forKey: .invitationID),
                  macID: v.decode(UUID.self, forKey: .macID), accountScope: v.decode(String.self, forKey: .accountScope),
                  macName: v.decode(String.self, forKey: .macName), macPublicKey: v.decode(Data.self, forKey: .macPublicKey),
                  secret: v.decode(Data.self, forKey: .secret), issuedAt: v.decode(Int64.self, forKey: .issuedAt),
                  expiresAt: v.decode(Int64.self, forKey: .expiresAt))
  }

  public static func create(mac: DevicePublicIdentity, name: String, accountScope: String, now: Int64) throws -> Self {
    let (expiry, overflow) = now.addingReportingOverflow(PairingValidation.invitationLifetime)
    guard !overflow else { throw PairingError.invalidData }
    return try Self(invitationID: UUID(), macID: mac.id, accountScope: accountScope, macName: name,
                    macPublicKey: mac.publicKey, secret: PairingValidation.randomSecret(), issuedAt: now, expiresAt: expiry)
  }

  /// Only display/copy on the Mac after a direct user action. Never upload this value.
  public func encodedInvite() throws -> String {
    let data = try PairingCodec.encode(self)
    return "bytequay-pair:v1:" + data.base64EncodedString()
      .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
  }

  public static func decodeInvite(_ text: String, accountScope: String, now: Int64) throws -> Self {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    let prefix = "bytequay-pair:v1:"
    guard text.utf8.count <= 4096, text.hasPrefix(prefix) else { throw PairingError.invalidData }
    var base64 = String(text.dropFirst(prefix.count)).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    base64 += String(repeating: "=", count: (4 - base64.count % 4) % 4)
    guard let data = Data(base64Encoded: base64) else { throw PairingError.invalidData }
    let value = try PairingCodec.decode(Self.self, from: data, maximumBytes: 3072)
    guard try value.encodedInvite() == text else { throw PairingError.invalidData }
    guard value.accountScope == accountScope else { throw PairingError.wrongAccount }
    try PairingValidation.current(issuedAt: value.issuedAt, expiresAt: value.expiresAt, now: now)
    return value
  }

  public var debugDescription: String {
    "PairingInvitation(\(invitationID), secret: redacted)"
  }
}

public struct PairingClaimPayload: Codable, Equatable, Sendable {
  public let version: Int
  public let invitationID: UUID
  public let claimID: UUID
  public let macID: UUID
  public let accountScope: String
  public let phoneID: UUID
  public let phoneName: String
  public let phonePublicKey: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(version: Int = 1, invitationID: UUID, claimID: UUID, macID: UUID, accountScope: String,
              phoneID: UUID, phoneName: String, phonePublicKey: Data, issuedAt: Int64, expiresAt: Int64) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(phoneName)
    try PairingValidation.publicKey(phonePublicKey)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.invitationLifetime)
    self.version = version
    self.invitationID = invitationID
    self.claimID = claimID
    self.macID = macID
    self.accountScope = accountScope
    self.phoneID = phoneID
    self.phoneName = phoneName
    self.phonePublicKey = phonePublicKey
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  private enum CodingKeys: String, CodingKey {
    case version, invitationID, claimID, macID, accountScope, phoneID, phoneName, phonePublicKey, issuedAt, expiresAt
  }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), invitationID: v.decode(UUID.self, forKey: .invitationID),
                  claimID: v.decode(UUID.self, forKey: .claimID), macID: v.decode(UUID.self, forKey: .macID),
                  accountScope: v.decode(String.self, forKey: .accountScope), phoneID: v.decode(UUID.self, forKey: .phoneID),
                  phoneName: v.decode(String.self, forKey: .phoneName), phonePublicKey: v.decode(Data.self, forKey: .phonePublicKey),
                  issuedAt: v.decode(Int64.self, forKey: .issuedAt), expiresAt: v.decode(Int64.self, forKey: .expiresAt))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data)
  }

  public func check(invitation: PairingInvitation, now: Int64) throws {
    guard invitationID == invitation.invitationID, macID == invitation.macID else { throw PairingError.wrongDevice }
    guard accountScope == invitation.accountScope else { throw PairingError.wrongAccount }
    guard expiresAt <= invitation.expiresAt,
          issuedAt >= invitation.issuedAt || invitation.issuedAt - issuedAt <= PairingValidation.clockSkew
    else {
      throw PairingError.invalidData
    }
    try PairingValidation.current(issuedAt: issuedAt, expiresAt: expiresAt, now: now)
    try PairingValidation.current(issuedAt: invitation.issuedAt, expiresAt: invitation.expiresAt, now: now)
  }
}

public struct PairingClaim: Codable, Equatable, Sendable {
  public let payload: Data
  public let signature: Data
  public let authenticationCode: Data

  public init(payload: Data, signature: Data, authenticationCode: Data) throws {
    guard payload.count <= 8192, authenticationCode.count == 32 else { throw PairingError.invalidData }
    _ = try SignedPayload(payload: payload, signature: signature)
    _ = try PairingClaimPayload.decode(payload)
    self.payload = payload
    self.signature = signature
    self.authenticationCode = authenticationCode
  }

  private enum CodingKeys: String, CodingKey { case payload, signature, authenticationCode }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(payload: v.decode(Data.self, forKey: .payload), signature: v.decode(Data.self, forKey: .signature),
                  authenticationCode: v.decode(Data.self, forKey: .authenticationCode))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data, maximumBytes: 12 * 1024)
  }

  public static func create(invitation: PairingInvitation, phone: DeviceIdentity, name: String, now: Int64) throws -> Self {
    let identity = try phone.publicIdentity
    let (latestExpiry, overflow) = now.addingReportingOverflow(PairingValidation.invitationLifetime)
    guard !overflow else { throw PairingError.invalidData }
    let claim = try PairingClaimPayload(invitationID: invitation.invitationID, claimID: UUID(), macID: invitation.macID,
                                        accountScope: invitation.accountScope, phoneID: identity.id, phoneName: name,
                                        phonePublicKey: identity.publicKey, issuedAt: now, expiresAt: min(invitation.expiresAt, latestExpiry))
    try claim.check(invitation: invitation, now: now)
    let signed = try phone.sign(payload: claim.encoded(), purpose: .pairingClaim)
    let code = HMAC<SHA256>.authenticationCode(for: SignaturePurpose.pairingClaim.prefix + signed.payload, using: SymmetricKey(data: invitation.secret))
    return try Self(payload: signed.payload, signature: signed.signature, authenticationCode: Data(code))
  }

  /// Verifies proof only. The Mac still requires explicit approval and atomic local invitation consumption.
  public func verify(invitation: PairingInvitation, now: Int64) throws -> PairingClaimPayload {
    let claim = try PairingClaimPayload.decode(payload)
    try claim.check(invitation: invitation, now: now)
    guard HMAC<SHA256>.isValidAuthenticationCode(authenticationCode, authenticating: SignaturePurpose.pairingClaim.prefix + payload,
                                                 using: SymmetricKey(data: invitation.secret)) else { throw PairingError.invalidInvitationProof }
    try SignedPayload(payload: payload, signature: signature).verify(publicKey: claim.phonePublicKey, purpose: .pairingClaim)
    return claim
  }
}

public enum PairingAccount {
  public static func scope(containerIdentifier: String, environment: String, userRecordName: String) throws -> String {
    guard ["Development", "Production"].contains(environment) else { throw PairingError.invalidData }
    for value in [containerIdentifier, userRecordName] {
      guard !value.isEmpty, value.utf8.count <= 256,
            !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
    }
    let bytes = Data("ByteQuay.account.v1\n\(containerIdentifier)\n\(environment)\n\(userRecordName)".utf8)
    return SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
  }
}
