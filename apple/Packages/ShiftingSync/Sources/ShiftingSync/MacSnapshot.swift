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

public struct SnapshotProjection: Codable, Equatable, Sendable {
  public let version: Int
  public let tasks: [Task]
  public let truncated: Bool
  public let attention: [Attention]
  public let attentionTruncated: Bool
  /// The reminders ringing on the phones now; each alerts once, with its own words, and leaves once done or snoozed.
  public let reminders: [Reminder]

  public init(version: Int = 1, tasks: [Task], truncated: Bool, attention: [Attention] = [], attentionTruncated: Bool = false,
              reminders: [Reminder] = []) throws
  {
    try PairingValidation.version(version)
    guard tasks.count <= 200, Set(tasks.map(\.id)).count == tasks.count else { throw PairingError.invalidData }
    self.version = version
    self.tasks = tasks
    self.truncated = truncated
    guard attention.count <= 200, Set(attention.map { "\($0.kind.rawValue):\($0.id)" }).count == attention.count,
          try PairingCodec.encode(attention).count <= 64 * 1024 else { throw PairingError.invalidData }
    self.attention = attention
    self.attentionTruncated = attentionTruncated
    guard reminders.count <= 20, Set(reminders.map(\.id)).count == reminders.count else { throw PairingError.invalidData }
    self.reminders = reminders
    guard try PairingCodec.encode(self).count <= 240 * 1024 else { throw PairingError.invalidData }
  }

  private enum CodingKeys: String, CodingKey { case version, tasks, truncated, attention, attentionTruncated, reminders }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: values.decode(Int.self, forKey: .version), tasks: values.decode([Task].self, forKey: .tasks),
                  truncated: values.decode(Bool.self, forKey: .truncated), attention: values.decode([Attention].self, forKey: .attention),
                  attentionTruncated: values.decode(Bool.self, forKey: .attentionTruncated),
                  reminders: values.decodeIfPresent([Reminder].self, forKey: .reminders) ?? [])
  }

  /// A reminder whose alarm is going off, in the user's own words.
  public struct Reminder: Codable, Equatable, Sendable {
    public let id: String
    public let title: String
    /// The time it is for, which Done names, so a late tap never marks a repeating reminder's next time.
    public let at: Int64
    /// When its alarm went off, which names its alert, so a snooze rings again as a new one.
    public let ringsAt: Int64

    public init(id: String, title: String, at: Int64, ringsAt: Int64) throws {
      guard let uuid = UUID(uuidString: id), !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, title.utf8.count <= 256,
            !title.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains), at >= 0, ringsAt >= 0 else { throw PairingError.invalidData }
      self.id = uuid.uuidString.lowercased()
      self.title = title
      self.at = at
      self.ringsAt = ringsAt
    }

    /// Its alert's id, which Done and Snooze answer and a later status no longer lists.
    public var alertID: String {
      "reminder-\(id)-\(ringsAt)"
    }

    public init(from decoder: any Decoder) throws {
      let v = try decoder.container(keyedBy: CodingKeys.self)
      try self.init(id: v.decode(String.self, forKey: .id), title: v.decode(String.self, forKey: .title), at: v.decode(Int64.self, forKey: .at),
                    ringsAt: v.decode(Int64.self, forKey: .ringsAt))
    }
  }

  public struct Task: Codable, Equatable, Sendable {
    public enum Kind: String, Codable, Sendable { case task = "TASK", review = "REVIEW", cherryPick = "CHERRY_PICK", ciFix = "CI_FIX" }
    public enum Status: String, Codable, Sendable {
      case running = "RUNNING", waiting = "WAITING", completed = "COMPLETED", failed = "FAILED", stopped = "STOPPED", blocked = "BLOCKED"
    }

    public let id: String
    public let workspaceID: String
    public let title: String
    public let repository: String
    public let kind: Kind
    public let targetID: String
    public let status: Status
    public let startedAt: Int64
    public let expiresAt: Int64?
    public let pullRequestNumber: Int?
    /// The product that runs the task, such as Codex or Claude.
    public let agent: String

    public init(id: String, workspaceID: String, title: String, repository: String, kind: Kind, targetID: String,
                status: Status, startedAt: Int64, expiresAt: Int64? = nil, pullRequestNumber: Int? = nil, agent: String) throws
    {
      for value in [id, workspaceID, targetID] {
        guard !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, value.utf8.count <= 256,
              !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
      }
      guard title.utf8.count <= 2000, repository.utf8.count <= 1600, startedAt >= 0,
            expiresAt.map({ $0 >= startedAt }) ?? true, pullRequestNumber.map({ $0 > 0 }) ?? true,
            !agent.isEmpty, agent.utf8.count <= 64 else { throw PairingError.invalidData }
      self.id = id
      self.workspaceID = workspaceID
      self.title = title
      self.repository = repository
      self.kind = kind
      self.targetID = targetID
      self.status = status
      self.startedAt = startedAt
      self.expiresAt = expiresAt
      self.pullRequestNumber = pullRequestNumber
      self.agent = agent
    }

    private enum CodingKeys: String, CodingKey { case id, workspaceID, title, repository, kind, targetID, status, startedAt, expiresAt, pullRequestNumber, agent }

    public init(from decoder: any Decoder) throws {
      let v = try decoder.container(keyedBy: CodingKeys.self)
      try self.init(id: v.decode(String.self, forKey: .id), workspaceID: v.decode(String.self, forKey: .workspaceID),
                    title: v.decode(String.self, forKey: .title), repository: v.decode(String.self, forKey: .repository),
                    kind: v.decode(Kind.self, forKey: .kind), targetID: v.decode(String.self, forKey: .targetID),
                    status: v.decode(Status.self, forKey: .status), startedAt: v.decode(Int64.self, forKey: .startedAt),
                    expiresAt: v.decodeIfPresent(Int64.self, forKey: .expiresAt), pullRequestNumber: v.decodeIfPresent(Int.self, forKey: .pullRequestNumber),
                    agent: v.decode(String.self, forKey: .agent))
    }
  }
}

public struct MacSnapshot: Codable, Equatable, Sendable {
  public let version: Int
  public let macID: UUID
  public let accountScope: String
  public let macName: String
  public let publishedAt: Int64
  public let expiresAt: Int64
  public let snapshot: SnapshotProjection
  public let source: SourceRevision
  /// Set when the Mac republished its status on its way to sleep; the next status after it wakes has none.
  public let sleepingSince: Int64?

  public init(source: SourceRevision, version: Int = 1, macID: UUID, accountScope: String, macName: String, publishedAt: Int64,
              expiresAt: Int64, snapshot: SnapshotProjection, sleepingSince: Int64? = nil) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.name(macName)
    try PairingValidation.lifetime(issuedAt: publishedAt, expiresAt: expiresAt, maximum: PairingValidation.receiptLifetime)
    guard snapshot.tasks.allSatisfy({ $0.startedAt <= publishedAt || $0.startedAt - publishedAt <= PairingValidation.clockSkew }), snapshot.attention.allSatisfy({ row in
      (row.occurredAt <= publishedAt || row.occurredAt - publishedAt <= PairingValidation.clockSkew)
        && (row.revision <= publishedAt || row.revision - publishedAt <= PairingValidation.clockSkew)
        && row.expiresAt <= expiresAt
    }) else { throw PairingError.invalidData }
    self.version = version
    self.macID = macID
    self.accountScope = accountScope
    self.macName = macName
    self.publishedAt = publishedAt
    self.expiresAt = expiresAt
    self.snapshot = snapshot
    guard sleepingSince.map({ $0 >= 0 && $0 <= publishedAt }) ?? true else { throw PairingError.invalidData }
    self.sleepingSince = sleepingSince
    try source.validate()
    self.source = source
    guard try PairingCodec.encode(self).count <= SignedPayload.maximumPayloadBytes else { throw PairingError.invalidData }
  }

  private enum CodingKeys: String, CodingKey { case version, macID, accountScope, macName, publishedAt, expiresAt, snapshot, source, sleepingSince }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(source: v.decode(SourceRevision.self, forKey: .source), version: v.decode(Int.self, forKey: .version), macID: v.decode(UUID.self, forKey: .macID),
                  accountScope: v.decode(String.self, forKey: .accountScope), macName: v.decode(String.self, forKey: .macName),
                  publishedAt: v.decode(Int64.self, forKey: .publishedAt), expiresAt: v.decode(Int64.self, forKey: .expiresAt),
                  snapshot: v.decode(SnapshotProjection.self, forKey: .snapshot), sleepingSince: v.decodeIfPresent(Int64.self, forKey: .sleepingSince))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data, maximumBytes: SignedPayload.maximumPayloadBytes)
  }
}

public extension SignedPayload {
  func verifiedSnapshot(mac: DevicePublicIdentity, accountScope: String, now: Int64) throws -> MacSnapshot {
    try verify(publicKey: mac.publicKey, purpose: .macSnapshot)
    let value = try MacSnapshot.decode(payload)
    guard value.macID == mac.id else { throw PairingError.wrongDevice }
    guard value.accountScope == accountScope else { throw PairingError.wrongAccount }
    try PairingValidation.current(issuedAt: value.publishedAt, expiresAt: value.expiresAt, now: now)
    return value
  }
}
