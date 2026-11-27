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

/// A deletion order belongs to one source database, not to a deleted task or workspace.
public struct SourceRevision: Codable, Equatable, Sendable {
  public let epoch: UUID
  public let revision: Int64

  public init(epoch: UUID, revision: Int64) throws {
    self.epoch = epoch
    self.revision = revision
    try validate()
  }

  func validate() throws {
    guard revision >= 0, revision <= 9_007_199_254_740_991 else { throw PairingError.invalidData }
  }
}

public struct SourceDeletion: Codable, Equatable, Sendable {
  public enum Kind: String, Codable, Sendable { case task, workspace, conversation }
  public static let retention: Int64 = 30 * 86_400_000
  public let version: Int
  public let macID: UUID
  public let accountScope: String
  public let deletionID: UUID
  public let source: SourceRevision
  public let kind: Kind
  public let sourceID: String
  public let workspaceID: String?
  public let deletedAt: Int64
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(macID: UUID, accountScope: String, deletionID: UUID, source: SourceRevision, kind: Kind,
              sourceID: String, workspaceID: String?, deletedAt: Int64, issuedAt: Int64, expiresAt: Int64) throws
  {
    version = 1
    self.macID = macID
    self.accountScope = accountScope
    self.deletionID = deletionID
    self.source = source
    self.kind = kind
    self.sourceID = sourceID
    self.workspaceID = workspaceID
    self.deletedAt = deletedAt
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
    try validate()
  }

  private func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try source.validate()
    try PairingValidation.lifetime(issuedAt: issuedAt, expiresAt: expiresAt, maximum: Self.retention)
    guard source.revision > 0, deletedAt >= 0, deletedAt <= issuedAt, expiresAt - issuedAt == Self.retention else { throw PairingError.invalidData }
    for value in [sourceID, workspaceID].compactMap(\.self) {
      guard !value.isEmpty, value.utf8.count <= 256, value == value.trimmingCharacters(in: .whitespacesAndNewlines),
            !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
    }
    switch kind {
    case .workspace: guard workspaceID == sourceID else { throw PairingError.invalidData }
    case .conversation: guard UUID(uuidString: sourceID) != nil, workspaceID == nil else { throw PairingError.invalidData }
    case .task: guard UUID(uuidString: sourceID) != nil else { throw PairingError.invalidData }
    }
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data, maximumBytes: 4096)
    try value.validate()
    return value
  }

  public func check(mac: DevicePublicIdentity, accountScope: String, now: Int64) throws {
    try validate()
    guard self.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard macID == mac.id else { throw PairingError.wrongDevice }
    try PairingValidation.current(issuedAt: issuedAt, expiresAt: expiresAt, now: now)
  }
}

/// Latest marker addresses make ordinary catch-up bounded; a missing range requires a display-cache rebuild.
public struct SourceCheckpoint: Codable, Equatable, Sendable {
  public struct Reference: Codable, Equatable, Sendable {
    public let deletionID: UUID
    public let revision: Int64

    public init(deletionID: UUID, revision: Int64) {
      self.deletionID = deletionID
      self.revision = revision
    }
  }

  public let version: Int
  public let macID: UUID
  public let accountScope: String
  public let source: SourceRevision
  public let recent: [Reference]
  public let publishedAt: Int64
  public let expiresAt: Int64

  public init(macID: UUID, accountScope: String, source: SourceRevision, recent: [Reference], publishedAt: Int64, expiresAt: Int64) throws {
    version = 1
    self.macID = macID
    self.accountScope = accountScope
    self.source = source
    self.recent = recent
    self.publishedAt = publishedAt
    self.expiresAt = expiresAt
    try validate()
  }

  private func validate() throws {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.lifetime(issuedAt: publishedAt, expiresAt: expiresAt, maximum: SourceDeletion.retention)
    try source.validate()
    guard recent.count <= 32, Set(recent.map(\.deletionID)).count == recent.count else { throw PairingError.invalidData }
    var previous: Int64 = 0
    for row in recent {
      guard row.revision > previous, row.revision <= source.revision else { throw PairingError.invalidData }
      previous = row.revision
    }
  }

  public func encoded() throws -> Data {
    try validate()
    return try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    let value = try PairingCodec.decode(Self.self, from: data, maximumBytes: 8192)
    try value.validate()
    return value
  }

  public func check(mac: DevicePublicIdentity, accountScope: String, now: Int64) throws {
    try validate()
    guard self.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard macID == mac.id else { throw PairingError.wrongDevice }
    try PairingValidation.current(issuedAt: publishedAt, expiresAt: expiresAt, now: now)
  }

  /// Reachability comes from the task snapshot; an unchanged deletion checkpoint only renews daily.
  public func needsRenewal(at now: Int64) -> Bool {
    now < publishedAt || now - publishedAt >= 86_400_000
  }

  /// Nil means there is no complete retained suffix for this client; never infer missing identities.
  public func missing(after previous: SourceRevision?) -> [Reference]? {
    guard let previous, previous.epoch == source.epoch, previous.revision <= source.revision else { return nil }
    guard previous.revision < source.revision else { return [] }
    let rows = recent.filter { $0.revision > previous.revision }
    guard rows.count == source.revision - previous.revision else { return nil }
    for (offset, row) in rows.enumerated() where row.revision != previous.revision + Int64(offset) + 1 {
      return nil
    }
    return rows
  }
}

public extension SignedPayload {
  func verifiedSourceDeletion(mac: DevicePublicIdentity, accountScope: String, now: Int64) throws -> SourceDeletion {
    try verify(publicKey: mac.publicKey, purpose: .sourceDeletion)
    let value = try SourceDeletion.decode(payload)
    try value.check(mac: mac, accountScope: accountScope, now: now)
    return value
  }

  func verifiedSourceCheckpoint(mac: DevicePublicIdentity, accountScope: String, now: Int64) throws -> SourceCheckpoint {
    try verify(publicKey: mac.publicKey, purpose: .sourceCheckpoint)
    let value = try SourceCheckpoint.decode(payload)
    try value.check(mac: mac, accountScope: accountScope, now: now)
    return value
  }
}
