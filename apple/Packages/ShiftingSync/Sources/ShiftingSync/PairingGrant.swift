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

public enum PairingGrantStatus: String, Codable, Sendable {
  case active, revoked
}

/// A signed cloud receipt. The Mac's local active/revoked state remains the authority.
public struct PairingGrant: Codable, Equatable, Sendable {
  public let version: Int
  public let grantID: UUID
  public let claimID: UUID
  public let macID: UUID
  public let accountScope: String
  public let macName: String
  public let macPublicKey: Data
  public let phoneID: UUID
  public let phoneName: String
  public let phonePublicKey: Data
  public let issuedAt: Int64
  public let expiresAt: Int64
  public let revision: Int64
  public let status: PairingGrantStatus

  public init(version: Int = 1, grantID: UUID, claimID: UUID, macID: UUID, accountScope: String, macName: String,
              macPublicKey: Data, phoneID: UUID, phoneName: String, phonePublicKey: Data, issuedAt: Int64,
              expiresAt: Int64, revision: Int64, status: PairingGrantStatus) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(macName)
    try PairingValidation.name(phoneName)
    try PairingValidation.publicKey(macPublicKey)
    try PairingValidation.publicKey(phonePublicKey)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.receiptLifetime)
    guard revision > 0 else { throw PairingError.invalidData }
    self.version = version
    self.grantID = grantID
    self.claimID = claimID
    self.macID = macID
    self.accountScope = accountScope
    self.macName = macName
    self.macPublicKey = macPublicKey
    self.phoneID = phoneID
    self.phoneName = phoneName
    self.phonePublicKey = phonePublicKey
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
    self.revision = revision
    self.status = status
  }

  private enum CodingKeys: String, CodingKey {
    case version, grantID, claimID, macID, accountScope, macName, macPublicKey
    case phoneID, phoneName, phonePublicKey, issuedAt, expiresAt, revision, status
  }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), grantID: v.decode(UUID.self, forKey: .grantID),
                  claimID: v.decode(UUID.self, forKey: .claimID), macID: v.decode(UUID.self, forKey: .macID),
                  accountScope: v.decode(String.self, forKey: .accountScope), macName: v.decode(String.self, forKey: .macName),
                  macPublicKey: v.decode(Data.self, forKey: .macPublicKey), phoneID: v.decode(UUID.self, forKey: .phoneID),
                  phoneName: v.decode(String.self, forKey: .phoneName), phonePublicKey: v.decode(Data.self, forKey: .phonePublicKey),
                  issuedAt: v.decode(Int64.self, forKey: .issuedAt), expiresAt: v.decode(Int64.self, forKey: .expiresAt),
                  revision: v.decode(Int64.self, forKey: .revision), status: v.decode(PairingGrantStatus.self, forKey: .status))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data)
  }

  public func checkReceipt(mac: DevicePublicIdentity, phone: DevicePublicIdentity, accountScope: String, now: Int64) throws {
    guard self.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard macID == mac.id, macPublicKey == mac.publicKey, phoneID == phone.id, phonePublicKey == phone.publicKey else {
      throw PairingError.wrongDevice
    }
    try PairingValidation.current(issuedAt: issuedAt, expiresAt: expiresAt, now: now)
  }

  public func checkAcknowledgement(claim: PairingClaimPayload) throws {
    guard grantID == claim.invitationID, claimID == claim.claimID, macID == claim.macID,
          phoneID == claim.phoneID, phonePublicKey == claim.phonePublicKey,
          accountScope == claim.accountScope else { throw PairingError.wrongDevice }
  }
}

public extension SignedPayload {
  func verifiedGrant(mac: DevicePublicIdentity, phone: DevicePublicIdentity, accountScope: String, now: Int64) throws -> PairingGrant {
    try verify(publicKey: mac.publicKey, purpose: .pairingGrant)
    let grant = try PairingGrant.decode(payload)
    try grant.checkReceipt(mac: mac, phone: phone, accountScope: accountScope, now: now)
    return grant
  }
}

public struct RemoteRequestAuthorization: Codable, Equatable, Sendable {
  public let version: Int
  public let grantID: UUID
  public let request: Data

  public init(version: Int = 1, grantID: UUID, request: Data) throws {
    try PairingValidation.version(version)
    _ = try RemoteRequest.decode(request)
    self.version = version
    self.grantID = grantID
    self.request = request
  }

  private enum CodingKeys: String, CodingKey { case version, grantID, request }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), grantID: v.decode(UUID.self, forKey: .grantID),
                  request: v.decode(Data.self, forKey: .request))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data, maximumBytes: 90 * 1024)
  }
}

public extension DeviceIdentity {
  func sign(request: RemoteRequest, grantID: UUID) throws -> SignedPayload {
    guard request.phoneID == id else { throw PairingError.wrongDevice }
    return try sign(payload: RemoteRequestAuthorization(grantID: grantID, request: request.encoded()).encoded(), purpose: .remoteRequest)
  }
}

public extension SignedPayload {
  /// The caller supplies the current locally authorized grant, never an untrusted cloud receipt.
  /// Receipt expiry does not revoke local authority; request expiry and durable replay handling still apply.
  func verifiedRequest(grant: PairingGrant, accountScope: String, destinationMacID: UUID, now: Date) throws -> RemoteRequest {
    guard grant.status == .active else { throw PairingError.revoked }
    guard grant.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard grant.macID == destinationMacID else { throw PairingError.wrongDevice }
    try verify(publicKey: grant.phonePublicKey, purpose: .remoteRequest)
    let authorized = try RemoteRequestAuthorization.decode(payload)
    guard authorized.grantID == grant.grantID else { throw PairingError.wrongDevice }
    let request = try RemoteRequest.decode(authorized.request)
    guard request.phoneID == grant.phoneID else { throw PairingError.wrongDevice }
    try request.checkAdmission(accountScope: accountScope, destinationMacID: destinationMacID, now: now)
    return request
  }
}

public extension PairingGrant {
  /// A task host's grant. A host has no iCloud account, so its grants carry the host's own scope, made from its ID, and a phone
  /// checks the host's messages against that scope instead of its own iCloud account's.
  var isHost: Bool {
    accountScope == PairingAccount.scope(hostID: macID)
  }
}
