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
  public let source: SourceRevision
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

  public init(source: SourceRevision, interest: ReadInterest, generatedAt: Int64, status: Status, data: Data? = nil, message: String? = nil) throws {
    guard generatedAt >= 0, generatedAt <= Int64.max - 900_000 else { throw PairingError.invalidData }
    version = 1
    self.source = source
    requestID = interest.requestID
    grantID = interest.grantID
    phoneID = interest.phoneID
    macID = interest.destinationMacID
    accountScope = interest.accountScope
    query = interest.query
    self.generatedAt = generatedAt
    expiresAt = try min(generatedAt + 900_000, Self.displayExpiry(in: data, query: interest.query) ?? Int64.max)
    self.status = status
    self.data = data
    self.message = message
    try validate()
  }

  private func validate() throws {
    try PairingValidation.version(version)
    try source.validate()
    try PairingValidation.account(accountScope)
    try PairingValidation.lifetime(issuedAt: generatedAt, expiresAt: expiresAt, maximum: 900_000)
    try query.validate()
    if let deadline = try displayExpiresAt, expiresAt > deadline {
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

  /// Source display deadlines also limit the signed cloud record; a fresh transport lease cannot extend retention.
  public var displayExpiresAt: Int64? {
    get throws { try Self.displayExpiry(in: data, query: query) }
  }

  private static func displayExpiry(in data: Data?, query: ReadQuery) throws -> Int64? {
    guard let data else { return nil }
    do {
      switch query {
      case .task, .taskResults, .conversations, .messages: break
      default: return nil
      }
      guard data.count <= maximumDataBytes else { throw PairingError.invalidData }
      let envelope = try JSONDecoder().decode(DisplayEnvelope.self, from: data)
      guard envelope.generatedAt >= 0, envelope.generatedAt <= 253_402_300_799_999 else { throw PairingError.invalidData }
      var deadlines: [Int64] = []
      func retain(_ deadline: Int64?, maximum: Int64) throws {
        guard let deadline else { return }
        guard deadline > envelope.generatedAt, deadline <= envelope.generatedAt + maximum else { throw PairingError.invalidData }
        deadlines.append(deadline)
      }
      switch query {
      case .task, .taskResults:
        let results: [ResultDeadline]
        if case .task = query {
          results = envelope.latestResult.map { [$0] } ?? []
        } else {
          guard let values = envelope.results, values.count <= 100 else { throw PairingError.invalidData }
          results = values
        }
        for result in results {
          guard result.expiresAt >= 0, result.expiresAt <= 253_402_300_799_999 else { throw PairingError.invalidData }
          if result.text != nil {
            try retain(result.expiresAt, maximum: 604_800_000)
          }
          try retain(result.cardExpiresAt, maximum: 2_592_000_000)
        }
      case .conversations:
        guard let rows = envelope.conversations, rows.count <= 50 else { throw PairingError.invalidData }
        for row in rows {
          try retain(row.expiresAt, maximum: 604_800_000)
        }
      case .messages:
        guard let conversation = envelope.conversation else { throw PairingError.invalidData }
        try retain(conversation.expiresAt, maximum: 604_800_000)
      default: break
      }
      return deadlines.min()
    } catch { throw PairingError.invalidData }
  }

  private struct DisplayEnvelope: Decodable {
    let generatedAt: Int64
    let latestResult: ResultDeadline?
    let results: [ResultDeadline]?
    let conversations: [ConversationDeadline]?
    let conversation: ConversationDeadline?
  }

  private struct ResultDeadline: Decodable {
    let text: String?
    let expiresAt: Int64
    let cardExpiresAt: Int64?
  }

  private struct ConversationDeadline: Decodable {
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

/// The document calls on the user's iCloud zones: CloudKitConnection, or a stand-in in tests.
public protocol CompanionDocuments: Sendable {
  func document(for key: String, macID: UUID, accountScope: String) async throws -> CloudDocument?
  func putDocument(_ document: CloudDocument, accountScope: String) async throws
  func removeDocument(_ key: String, macID: UUID, accountScope: String, matchingPayload: Data?) async throws
}

extension CloudKitConnection: CompanionDocuments {}

public enum ReadAnswer {
  /// How a Mac answers a phone's read that came through iCloud: one save of its signed answer, which wakes the phone once. The
  /// read stays in iCloud until the phone's next read replaces it, its screen lets it go, or it expires. Checking it again
  /// first and deleting it after took three more calls and woke the phone a second time. An answer to a read the phone
  /// replaced meanwhile is one it ignores, and the Mac answers the new read on its next turn.
  public static func publish(_ answer: CloudDocument, accountScope: String, via cloud: some CompanionDocuments) async throws {
    try await cloud.putDocument(answer, accountScope: accountScope)
  }
}
