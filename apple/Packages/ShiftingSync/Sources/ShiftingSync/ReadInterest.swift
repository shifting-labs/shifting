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

/// A short-lived read request is replaceable and never consumes the durable action queue.
public struct ReadInterest: Codable, Equatable, Sendable {
  public let version: Int
  public let requestID: UUID
  public let grantID: UUID
  public let phoneID: UUID
  public let destinationMacID: UUID
  public let accountScope: String
  public let createdAt: Int64
  public let expiresAt: Int64
  public let query: ReadQuery

  public init(version: Int = 1, requestID: UUID = UUID(), grantID: UUID, phoneID: UUID, destinationMacID: UUID,
              accountScope: String, createdAt: Int64, expiresAt: Int64, query: ReadQuery) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.lifetime(issuedAt: createdAt, expiresAt: expiresAt, maximum: 300_000)
    try query.validate()
    // A task host answers pull requests from its own data; a Mac's phones read them from GitHub or GitLab themselves.
    guard query.isAnsweredByMac || accountScope == PairingAccount.scope(hostID: destinationMacID) else { throw PairingError.invalidData }
    self.version = version
    self.requestID = requestID
    self.grantID = grantID
    self.phoneID = phoneID
    self.destinationMacID = destinationMacID
    self.accountScope = accountScope
    self.createdAt = createdAt
    self.expiresAt = expiresAt
    self.query = query
  }

  private enum Field: String, CodingKey { case version, requestID, grantID, phoneID, destinationMacID, accountScope, createdAt, expiresAt, query }
  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: Field.self)
    try self.init(version: v.decode(Int.self, forKey: .version), requestID: v.decode(UUID.self, forKey: .requestID),
                  grantID: v.decode(UUID.self, forKey: .grantID), phoneID: v.decode(UUID.self, forKey: .phoneID),
                  destinationMacID: v.decode(UUID.self, forKey: .destinationMacID), accountScope: v.decode(String.self, forKey: .accountScope),
                  createdAt: v.decode(Int64.self, forKey: .createdAt), expiresAt: v.decode(Int64.self, forKey: .expiresAt), query: v.decode(ReadQuery.self, forKey: .query))
  }

  public var cacheID: UUID {
    get throws { try query.cacheID(accountScope: accountScope, macID: destinationMacID, phoneID: phoneID) }
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data)
  }

  public func check(grant: PairingGrant, accountScope: String, destinationMacID: UUID, now: Int64) throws {
    guard grant.status == .active else { throw PairingError.revoked }
    guard self.accountScope == accountScope, grant.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard grantID == grant.grantID, phoneID == grant.phoneID, self.destinationMacID == destinationMacID, grant.macID == destinationMacID else {
      throw PairingError.wrongDevice
    }
    try PairingValidation.current(issuedAt: createdAt, expiresAt: expiresAt, now: now)
  }
}

public extension DeviceIdentity {
  func sign(interest: ReadInterest) throws -> SignedPayload {
    guard interest.phoneID == id else { throw PairingError.wrongDevice }
    return try sign(payload: interest.encoded(), purpose: .readInterest)
  }
}

public extension SignedPayload {
  func verifiedReadInterest(grant: PairingGrant, accountScope: String, destinationMacID: UUID, now: Int64) throws -> ReadInterest {
    try verify(publicKey: grant.phonePublicKey, purpose: .readInterest)
    let interest = try ReadInterest.decode(payload)
    try interest.check(grant: grant, accountScope: accountScope, destinationMacID: destinationMacID, now: now)
    return interest
  }
}
