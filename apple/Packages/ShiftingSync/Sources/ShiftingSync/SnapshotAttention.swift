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
  /// Small source references, plus a pending decision's lone question or approval so the phone can answer before its task read arrives.
  struct Attention: Codable, Equatable, Sendable {
    public enum Kind: String, Codable, Sendable { case result, decision }
    public enum Status: String, Codable, Sendable { case available, pending, resolved, denied, cancelled, expired }
    /// What a pending decision asks for; its alert names this, never the question.
    public enum Ask: String, Codable, Sendable { case approval, question }
    /// How long a decision waits on its Mac: its deadline is always this long after it occurred.
    public static let decisionWait: Int64 = 5 * 60 * 1000

    /// A pending question card's only question: the id an answer names, its text and the offered answers.
    public struct Question: Codable, Equatable, Sendable {
      public let id: String
      public let text: String
      public let options: [String]

      public init(id: String, text: String, options: [String]) throws {
        guard let uuid = UUID(uuidString: id), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, text.utf8.count <= 2048,
              options.count <= 16, Set(options).count == options.count,
              options.allSatisfy({ !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && $0.utf8.count <= 256 })
        else { throw PairingError.invalidData }
        self.id = uuid.uuidString.lowercased()
        self.text = text
        self.options = options
      }

      public init(from decoder: any Decoder) throws {
        let v = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(id: v.decode(String.self, forKey: .id), text: v.decode(String.self, forKey: .text), options: v.decode([String].self, forKey: .options))
      }
    }

    /// A pending approval's command and where it runs, as its task read shows them.
    public struct Approval: Codable, Equatable, Sendable {
      public let command: String?
      public let repository: String?
      public let hosts: [String]

      public init(command: String?, repository: String?, hosts: [String]) throws {
        func fits(_ text: String, _ maximum: Int) -> Bool {
          !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && text.utf8.count <= maximum
        }
        guard command.map({ fits($0, 2048) }) ?? true, repository.map({ fits($0, 256) }) ?? true,
              hosts.count <= 32, hosts.allSatisfy({ fits($0, 256) }) else { throw PairingError.invalidData }
        self.command = command
        self.repository = repository
        self.hosts = hosts
      }

      public init(from decoder: any Decoder) throws {
        let v = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(command: v.decodeIfPresent(String.self, forKey: .command), repository: v.decodeIfPresent(String.self, forKey: .repository),
                      hosts: v.decode([String].self, forKey: .hosts))
      }
    }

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
    public let question: Question?
    public let approval: Approval?
    /// What happened and what is needed, in one sentence: the unlocked notification's text, never the locked one's.
    public let verdict: String?
    /// When Home cleared this result, on its Mac or a phone; its notification then leaves the phone.
    public let clearedAt: Int64?

    public init(id: String, kind: Kind, workspaceID: String, taskID: String, turnID: String? = nil, decisionID: String? = nil,
                title: String, occurredAt: Int64, revision: Int64, status: Status, expiresAt: Int64, deadline: Int64? = nil, ask: Ask? = nil,
                question: Question? = nil, approval: Approval? = nil, verdict: String? = nil, clearedAt: Int64? = nil) throws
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
      self.question = question
      self.approval = approval
      guard verdict.map({ !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && $0.utf8.count <= 400 }) ?? true else { throw PairingError.invalidData }
      self.verdict = verdict
      guard clearedAt.map({ kind == .result && $0 >= occurredAt }) ?? true else { throw PairingError.invalidData }
      self.clearedAt = clearedAt
      guard (kind == .decision && status == .pending) == (ask != nil), question == nil || ask == .question,
            approval == nil || ask == .approval else { throw PairingError.invalidData }
      switch kind {
      case .result:
        guard status == .available, deadline == nil, decisionID == nil,
              self.turnID.map({ $0 == self.id && revision == 0 }) ?? (self.id == self.taskID && revision >= occurredAt)
        else { throw PairingError.invalidData }
      case .decision:
        guard status != .available, self.decisionID == self.id, self.turnID != nil,
              let deadline, deadline == occurredAt + Self.decisionWait,
              status == .pending ? revision == 0 : revision >= occurredAt,
              expiresAt == (revision == 0 ? deadline : revision) + 7 * 86400 * 1000 else { throw PairingError.invalidData }
      }
    }

    private static func uuid(_ value: String) throws -> String {
      guard let uuid = UUID(uuidString: value) else { throw PairingError.invalidData }
      return uuid.uuidString.lowercased()
    }

    private enum CodingKeys: String, CodingKey {
      case id, kind, workspaceID, taskID, turnID, decisionID, title, occurredAt, revision, status, expiresAt, deadline, ask, question, approval, verdict, clearedAt
    }

    public init(from decoder: any Decoder) throws {
      let v = try decoder.container(keyedBy: CodingKeys.self)
      try self.init(id: v.decode(String.self, forKey: .id), kind: v.decode(Kind.self, forKey: .kind),
                    workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                    turnID: v.decodeIfPresent(String.self, forKey: .turnID), decisionID: v.decodeIfPresent(String.self, forKey: .decisionID),
                    title: v.decode(String.self, forKey: .title), occurredAt: v.decode(Int64.self, forKey: .occurredAt),
                    revision: v.decode(Int64.self, forKey: .revision), status: v.decode(Status.self, forKey: .status),
                    expiresAt: v.decode(Int64.self, forKey: .expiresAt), deadline: v.decodeIfPresent(Int64.self, forKey: .deadline),
                    ask: v.decodeIfPresent(Ask.self, forKey: .ask), question: v.decodeIfPresent(Question.self, forKey: .question),
                    approval: v.decodeIfPresent(Approval.self, forKey: .approval), verdict: v.decodeIfPresent(String.self, forKey: .verdict),
                    clearedAt: v.decodeIfPresent(Int64.self, forKey: .clearedAt))
    }
  }
}
