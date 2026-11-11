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

/// Discovery is authenticated by the code exchange, not by this self-signed key alone.
public struct PairingCodeOffer: Codable, Equatable, Sendable {
  public let version: Int
  public let invitationID: UUID
  public let offerID: UUID
  public let macID: UUID
  public let accountScope: String
  public let macName: String
  public let macPublicKey: Data
  public let message: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data)
    try value.validate()
    return value
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(macName)
    try PairingValidation.publicKey(macPublicKey)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.invitationLifetime)
    guard message.count == 32 else { throw PairingError.invalidData }
  }

  func check(accountScope: String, now: Int64) throws {
    try validate()
    guard self.accountScope == accountScope else { throw PairingError.wrongAccount }
    try PairingValidation.current(issuedAt: issuedAt, expiresAt: expiresAt, now: now)
  }

  var binding: PairingCodeBinding {
    PairingCodeBinding(version: version, invitationID: invitationID, offerID: offerID, macID: macID,
                       accountScope: accountScope, macName: macName, macPublicKey: macPublicKey,
                       issuedAt: issuedAt, expiresAt: expiresAt)
  }
}

public struct PairingCodeExchange: Codable, Equatable, Sendable {
  public let version: Int
  public let offerID: UUID
  public let macID: UUID
  public let accountScope: String
  public let exchangeID: UUID
  public let phoneID: UUID
  public let phoneName: String
  public let phonePublicKey: Data
  public let message: Data
  public let clientConfirmation: Data
  public let issuedAt: Int64
  public let expiresAt: Int64

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data)
    try value.validate()
    return value
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(phoneName)
    try PairingValidation.publicKey(phonePublicKey)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.invitationLifetime)
    guard message.count == 32, clientConfirmation.count == 32 else { throw PairingError.invalidData }
  }

  func check(offer: PairingCodeOffer, now: Int64) throws {
    try validate()
    try offer.check(accountScope: accountScope, now: now)
    guard offerID == offer.offerID, macID == offer.macID else { throw PairingError.wrongDevice }
    guard expiresAt == offer.expiresAt,
          issuedAt >= offer.issuedAt || offer.issuedAt - issuedAt <= PairingValidation.clockSkew
    else { throw PairingError.invalidData }
    try PairingValidation.current(issuedAt: issuedAt, expiresAt: expiresAt, now: now)
  }

  func transcript(offer: PairingCodeOffer) throws -> Data {
    try PairingCodec.encode(PairingCodeTranscript(offer: offer, exchangeID: exchangeID,
                                                  phoneID: phoneID, phoneName: phoneName,
                                                  phonePublicKey: phonePublicKey, message: message,
                                                  issuedAt: issuedAt, expiresAt: expiresAt))
  }
}

public struct PairingCodeResponse: Codable, Equatable, Sendable {
  public enum Status: String, Codable, Sendable { case accepted, rejected }
  public let version: Int
  public let offerID: UUID
  public let macID: UUID
  public let accountScope: String
  public let exchangeID: UUID
  public let phoneID: UUID
  public let status: Status
  public let encryptedInvitation: Data?
  public let issuedAt: Int64
  public let expiresAt: Int64

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data)
    try value.validate()
    return value
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: PairingValidation.invitationLifetime)
    switch status {
    case .accepted:
      guard let encryptedInvitation, (29 ... 4096).contains(encryptedInvitation.count) else { throw PairingError.invalidData }
    case .rejected:
      guard encryptedInvitation == nil else { throw PairingError.invalidData }
    }
  }
}

public extension SignedPayload {
  func verifiedPairingCodeOffer(accountScope: String, now: Int64) throws -> PairingCodeOffer {
    let offer = try PairingCodeOffer.decode(payload)
    try offer.check(accountScope: accountScope, now: now)
    try verify(publicKey: offer.macPublicKey, purpose: .pairingOffer)
    return offer
  }
}

struct PairingCodeBinding: Codable {
  let version: Int
  let invitationID: UUID
  let offerID: UUID
  let macID: UUID
  let accountScope: String
  let macName: String
  let macPublicKey: Data
  let issuedAt: Int64
  let expiresAt: Int64

  func name(_ role: String) throws -> Data {
    try Data("ByteQuay.pairingCode.v1\n\(role)\n".utf8) + (PairingCodec.encode(self))
  }
}

private struct PairingCodeTranscript: Codable {
  let offer: PairingCodeOffer
  let exchangeID: UUID
  let phoneID: UUID
  let phoneName: String
  let phonePublicKey: Data
  let message: Data
  let issuedAt: Int64
  let expiresAt: Int64
}
