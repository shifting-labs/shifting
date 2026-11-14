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

public extension SnapshotProjection {
  /// Small source references only. Task detail remains the authority for content and actions.
  struct Attention: Codable, Equatable, Sendable {
    public enum Kind: String, Codable, Sendable { case result, decision }
    public enum Status: String, Codable, Sendable { case available, pending, resolved, denied, cancelled, expired }
    /// What a pending decision asks for; its alert names this, never the question.
    public enum Ask: String, Codable, Sendable { case approval, question }

    public let id: String
    public let kind: Kind
    public let workspaceID: String
    public let taskID: String
    public let turnID: String?
    public let decisionID: String?
    public let title: String
    public let occurredAt: Int64
    public let revision: Int64
    public let status: Status
    public let expiresAt: Int64
    public let deadline: Int64?
    public let ask: Ask?

    public init(id: String, kind: Kind, workspaceID: String, taskID: String, turnID: String? = nil, decisionID: String? = nil,
                title: String, occurredAt: Int64, revision: Int64, status: Status, expiresAt: Int64, deadline: Int64? = nil, ask: Ask? = nil) throws
    {
      guard !workspaceID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, workspaceID.utf8.count <= 256,
            !workspaceID.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains), title.utf8.count <= 256,
            occurredAt >= 0, occurredAt <= Int64.max - 31 * 86400 * 1000, revision >= 0,
            revision <= Int64.max - 7 * 86400 * 1000, expiresAt > occurredAt else { throw PairingError.invalidData }
      self.id = try Self.uuid(id)
      self.kind = kind
      self.workspaceID = workspaceID
      self.taskID = try Self.uuid(taskID)
      self.turnID = try turnID.map(Self.uuid)
      self.decisionID = try decisionID.map(Self.uuid)
      self.title = title
      self.occurredAt = occurredAt
      self.revision = revision
      self.status = status
      self.expiresAt = expiresAt
      self.deadline = deadline
      self.ask = ask
      guard (kind == .decision && status == .pending) == (ask != nil) else { throw PairingError.invalidData }
      switch kind {
      case .result:
        guard status == .available, deadline == nil, decisionID == nil,
              self.turnID.map({ $0 == self.id && revision == 0 }) ?? (self.id == self.taskID && revision >= occurredAt)
        else { throw PairingError.invalidData }
      case .decision:
        guard status != .available, self.decisionID == self.id, self.turnID != nil,
              let deadline, deadline == occurredAt + 5 * 60 * 1000,
              status == .pending ? revision == 0 : revision >= occurredAt,
              expiresAt == (revision == 0 ? deadline : revision) + 7 * 86400 * 1000 else { throw PairingError.invalidData }
      }
    }

    private static func uuid(_ value: String) throws -> String {
      guard let uuid = UUID(uuidString: value) else { throw PairingError.invalidData }
      return uuid.uuidString.lowercased()
    }

    private enum CodingKeys: String, CodingKey {
      case id, kind, workspaceID, taskID, turnID, decisionID, title, occurredAt, revision, status, expiresAt, deadline, ask
    }

    public init(from decoder: any Decoder) throws {
      let v = try decoder.container(keyedBy: CodingKeys.self)
      try self.init(id: v.decode(String.self, forKey: .id), kind: v.decode(Kind.self, forKey: .kind),
                    workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                    turnID: v.decodeIfPresent(String.self, forKey: .turnID), decisionID: v.decodeIfPresent(String.self, forKey: .decisionID),
                    title: v.decode(String.self, forKey: .title), occurredAt: v.decode(Int64.self, forKey: .occurredAt),
                    revision: v.decode(Int64.self, forKey: .revision), status: v.decode(Status.self, forKey: .status),
                    expiresAt: v.decode(Int64.self, forKey: .expiresAt), deadline: v.decodeIfPresent(Int64.self, forKey: .deadline),
                    ask: v.decodeIfPresent(Ask.self, forKey: .ask))
    }
  }
}
