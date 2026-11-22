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

/// What an unlocked phone's notification adds to "Mac · kind": the verdict, the command, the facts and the recommended answer.
/// It comes from the Mac's signed status in the private iCloud zone, never from the push, which carries only the Mac and kind.
public struct AlertContent: Codable, Equatable, Sendable {
  public struct Fact: Codable, Equatable, Sendable {
    public enum Tone: String, Codable, Sendable { case risk, warn, neutral }
    public let icon: String
    public let text: String
    public let tone: Tone
  }

  /// The answer the Home card recommends, which the long-press action offers.
  public struct Option: Codable, Equatable, Sendable {
    public let id: String
    public let label: String
    public let reason: String?
  }

  /// Where the notification service leaves the content for the long-press view and the app.
  public static let userInfoKey = "byteQuayAlertContent"
  /// The notification category whose long-press shows it, and its two actions.
  public static let category = "ByteQuayAlert"
  public static let answerAction = "answer"
  public static let openAction = "open"

  public let verdict: String
  public let command: String?
  public let facts: [Fact]
  public let option: Option?
  /// The Home card it is about, which an answer names.
  public let card: String

  /// The alert's entry in the Mac's status as the Home card would say it; nil when the status no longer has it.
  public static func make(alertID: String, snapshot: SnapshotProjection, now: Int64) -> AlertContent? {
    let id = alertID.lowercased()
    if id.hasPrefix("result-") {
      guard let entry = snapshot.attention.first(where: { $0.kind == .result && id == "result-\($0.id)" }) else { return nil }
      return AlertContent(verdict: entry.verdict ?? entry.title, command: nil, facts: [], option: nil, card: "result:\(entry.id)")
    }
    guard let entry = snapshot.attention.first(where: { $0.kind == .decision && $0.status == .pending && $0.id == id }) else { return nil }
    var facts: [Fact] = []
    if let hosts = entry.approval?.hosts, !hosts.isEmpty {
      facts.append(Fact(icon: "globe", text: hosts.count == 1 ? "network: \(hosts[0])" : "network access", tone: .warn))
    }
    if let deadline = entry.deadline {
      let left = max(0, (deadline - now + 999) / 1000)
      facts.append(Fact(icon: "timer", text: String(format: "%d:%02d left", left / 60, left % 60), tone: left < 60 ? .risk : .warn))
    }
    let card = "decision:\(entry.id)"
    if let question = entry.question {
      return AlertContent(verdict: entry.verdict ?? question.text, command: nil, facts: facts,
                          option: question.options.first.map { Option(id: "choice.0", label: $0, reason: nil) }, card: card)
    }
    let agent = snapshot.tasks.first { $0.id.lowercased() == entry.taskID }?.agent ?? "The agent"
    return AlertContent(verdict: entry.verdict ?? (entry.approval?.command == nil ? entry.title : "\(agent) wants to run a command."),
                        command: entry.approval?.command, facts: facts,
                        option: Option(id: "allowOnce", label: "Allow once", reason: "only this command; asks again next time"), card: card)
  }
}

/// The paired Macs' public keys and the account they belong to, which the notification service reads to check a Mac's status.
/// The app saves it with complete file protection, so a locked phone can't open it and its notifications stay "Mac · kind".
public struct AlertKeys: Codable, Equatable, Sendable {
  public struct Mac: Codable, Equatable, Sendable {
    public let id: UUID
    public let publicKey: Data

    public init(id: UUID, publicKey: Data) {
      self.id = id
      self.publicKey = publicKey
    }
  }

  public let accountScope: String
  public let macs: [Mac]

  public init(accountScope: String, macs: [Mac]) {
    self.accountScope = accountScope
    self.macs = macs
  }

  public static let appGroup = "group.io.github.shifting-labs.bytequay"

  public static var file: URL? {
    FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)?.appending(path: "alert-keys.json")
  }

  public func save() throws {
    guard let file = Self.file else { return }
    try JSONEncoder().encode(self).write(to: file, options: [.atomic, .completeFileProtection])
  }

  /// Nil while the phone is locked, or with nothing paired.
  public static func load() -> AlertKeys? {
    guard let file, let data = try? Data(contentsOf: file) else { return nil }
    return try? JSONDecoder().decode(AlertKeys.self, from: data)
  }

  public static func remove() {
    if let file {
      try? FileManager.default.removeItem(at: file)
    }
  }
}

public extension CloudKitConnection {
  /// An alert's content from its Mac's current signed status, checked against the Mac's key.
  func alertContent(macID: UUID, alertID: String, keys: AlertKeys, now: Int64) async -> AlertContent? {
    guard let mac = keys.macs.first(where: { $0.id == macID }), let identity = try? DevicePublicIdentity(id: mac.id, publicKey: mac.publicKey),
          let document = try? await document(for: CloudDocument.key(.macSnapshot, id: macID), accountScope: keys.accountScope),
          let snapshot = try? SignedPayload.decode(document.payload).verifiedSnapshot(mac: identity, accountScope: keys.accountScope, now: now)
    else { return nil }
    return AlertContent.make(alertID: alertID, snapshot: snapshot.snapshot, now: now)
  }
}
