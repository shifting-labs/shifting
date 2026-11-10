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

/// The typed inner DTO is validated by the phone before it enters any display model.
public struct ReadProjection: Codable, Equatable, Sendable {
  public enum Status: String, Codable, Sendable { case ok, unavailable, failed }
  public static let maximumDataBytes = 128 * 1024
  public let version: Int
  public let requestID: UUID
  public let grantID: UUID
  public let phoneID: UUID
  public let macID: UUID
  public let accountScope: String
  public let query: ReadQuery
  public let generatedAt: Int64
  public let expiresAt: Int64
  public let status: Status
  public let data: Data?
  public let message: String?

  public init(interest: ReadInterest, generatedAt: Int64, status: Status, data: Data? = nil, message: String? = nil) throws {
    guard generatedAt >= 0, generatedAt <= Int64.max - 900_000 else { throw PairingError.invalidData }
    version = 1
    requestID = interest.requestID
    grantID = interest.grantID
    phoneID = interest.phoneID
    macID = interest.destinationMacID
    accountScope = interest.accountScope
    query = interest.query
    self.generatedAt = generatedAt
    expiresAt = try min(generatedAt + 900_000, Self.resultExpiry(in: data, query: interest.query) ?? Int64.max)
    self.status = status
    self.data = data
    self.message = message
    try validate()
  }

  private func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.lifetime(issuedAt: generatedAt, expiresAt: expiresAt, maximum: 900_000)
    try query.validate()
    if let deadline = try resultExpiresAt, expiresAt > deadline {
      throw PairingError.invalidData
    }
    guard message.map({ !$0.isEmpty && $0.utf8.count <= 256 }) ?? true else { throw PairingError.invalidData }
    switch status {
    case .ok:
      guard let data, !data.isEmpty, data.count <= Self.maximumDataBytes, message == nil,
            (try? JSONSerialization.jsonObject(with: data)) is [String: Any] else { throw PairingError.invalidData }
    case .unavailable, .failed:
      guard data == nil else { throw PairingError.invalidData }
    }
  }

  /// The source deadline also limits the signed cloud record; a fresh transport lease cannot extend result retention.
  public var resultExpiresAt: Int64? {
    get throws { try Self.resultExpiry(in: data, query: query) }
  }

  private static func resultExpiry(in data: Data?, query: ReadQuery) throws -> Int64? {
    guard let data else { return nil }
    let envelope: ResultEnvelope
    do {
      switch query {
      case .task, .taskResults: envelope = try JSONDecoder().decode(ResultEnvelope.self, from: data)
      default: return nil
      }
      let results: [ResultDeadline]
      switch query {
      case .task: results = envelope.latestResult.map { [$0] } ?? []
      default:
        guard let values = envelope.results, values.count <= 100 else { throw PairingError.invalidData }
        results = values
      }
      guard envelope.generatedAt >= 0, envelope.generatedAt <= 253_402_300_799_999 else { throw PairingError.invalidData }
      for result in results {
        guard result.expiresAt >= 0, result.expiresAt <= 253_402_300_799_999,
              result.text == nil || result.expiresAt > envelope.generatedAt && result.expiresAt <= envelope.generatedAt + 604_800_000 else { throw PairingError.invalidData }
      }
      return results.filter { $0.text != nil }.map(\.expiresAt).min()
    } catch { throw PairingError.invalidData }
  }

  private struct ResultEnvelope: Decodable {
    let generatedAt: Int64
    let latestResult: ResultDeadline?
    let results: [ResultDeadline]?
  }

  private struct ResultDeadline: Decodable {
    let text: String?
    let expiresAt: Int64
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data, maximumBytes: SignedPayload.maximumPayloadBytes)
    try value.validate()
    return value
  }

  public func check(interest: ReadInterest, mac: DevicePublicIdentity, accountScope: String) throws {
    try validate()
    guard self.accountScope == accountScope, interest.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard macID == mac.id, macID == interest.destinationMacID, phoneID == interest.phoneID, grantID == interest.grantID,
          requestID == interest.requestID, query == interest.query else { throw PairingError.wrongDevice }
    guard generatedAt >= interest.createdAt - min(interest.createdAt, PairingValidation.clockSkew) else { throw PairingError.notYetValid }
  }

  public func checkCurrent(now: Int64) throws {
    try PairingValidation.current(issuedAt: generatedAt, expiresAt: expiresAt, now: now)
  }
}

public extension SignedPayload {
  func verifiedReadProjection(interest: ReadInterest, mac: DevicePublicIdentity, accountScope: String, now: Int64) throws -> ReadProjection {
    try verify(publicKey: mac.publicKey, purpose: .readProjection)
    let projection = try ReadProjection.decode(payload)
    try projection.check(interest: interest, mac: mac, accountScope: accountScope)
    try projection.checkCurrent(now: now)
    return projection
  }
}
