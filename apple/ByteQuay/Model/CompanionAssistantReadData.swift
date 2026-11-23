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
import ByteQuaySync
import Foundation

/// The Mac's Assistant Home: where things stand, cards that need the user, running work, what got done and what to start next.
/// Display data only; every action names a card and option the Mac offered, and the Mac checks both again before acting.
struct ReadAssistantHome: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let day: String
  let summary: String?
  let picksDone: Int
  let picksTotal: Int
  let doneToday: Int
  let cards: [HomeCard]
  let rows: [HomeRow]
  let recap: HomeRecap?
  let lines: [HomeLine]
  let focus: HomeFocus?
  let picks: [HomePick]

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    guard day.range(of: #"^\d{4}-\d{2}-\d{2}$"#, options: .regularExpression) != nil else { throw PairingError.invalidData }
    try ReadBounds.text(summary ?? "", 400)
    guard (0 ... 100).contains(picksTotal), (0 ... picksTotal).contains(picksDone), (0 ... 1000).contains(doneToday) else { throw PairingError.invalidData }
    try ReadBounds.count(cards, 24)
    try ReadBounds.count(rows, 20)
    try ReadBounds.count(lines, 20)
    try ReadBounds.count(picks, 12)
    try ReadBounds.unique(cards.map(\.id) + rows.map(\.id) + picks.map(\.id) + [focus?.id, recap?.id].compactMap(\.self))
    try cards.forEach { try $0.validate() }
    try rows.forEach { try $0.validate() }
    try recap?.validate()
    try lines.forEach { try $0.validate() }
    try focus?.validate()
    try picks.forEach { try $0.validate() }
  }
}

extension ReadAssistantHome {
  private enum CodingKeys: String, CodingKey { case version, generatedAt, day, summary, picksDone, picksTotal, doneToday, cards, rows, recap, lines, focus, picks }

  init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    version = try v.decode(Int.self, forKey: .version)
    generatedAt = try v.decode(Int64.self, forKey: .generatedAt)
    day = try v.decode(String.self, forKey: .day)
    summary = try v.decodeIfPresent(String.self, forKey: .summary)
    picksDone = try v.decode(Int.self, forKey: .picksDone)
    picksTotal = try v.decode(Int.self, forKey: .picksTotal)
    doneToday = try v.decode(Int.self, forKey: .doneToday)
    // A card this build can't read, such as a kind or a value a newer Mac added, is left out rather than failing the whole Home.
    cards = try v.decode([Readable<HomeCard>].self, forKey: .cards).compactMap(\.value)
    rows = try v.decode([HomeRow].self, forKey: .rows)
    recap = try v.decodeIfPresent(HomeRecap.self, forKey: .recap)
    lines = try v.decode([HomeLine].self, forKey: .lines)
    focus = try v.decodeIfPresent(HomeFocus.self, forKey: .focus)
    picks = try v.decode([HomePick].self, forKey: .picks)
  }
}

/// One item of a list, or nil when this build can't decode it.
private struct Readable<Value: Decodable>: Decodable {
  let value: Value?

  init(from decoder: any Decoder) throws {
    value = try? Value(from: decoder)
  }
}

struct HomeSubject: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case pullRequest, issue, task }
  enum State: String, Decodable, Sendable { case open, draft, merged, closed, running, waiting, failed, done }
  let kind: Kind
  let state: State
  let ref: String
  /// A pull request's or issue's title; a task's ref already is its title.
  let title: String?
  let workspaceID: String?
  let number: Int?
  let taskID: String?
  let workItemID: String?

  func validate() throws {
    try ReadBounds.text(ref, 512)
    try ReadBounds.text(title ?? "", 2000)
    if let workspaceID {
      try ReadBounds.id(workspaceID)
    }
    if let number {
      try ReadBounds.prNumber(number)
    }
    if let taskID {
      guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    }
    if let workItemID {
      try ReadBounds.id(workItemID)
    }
  }
}

struct HomeFact: Decodable, Hashable, Sendable {
  enum Tone: String, Decodable, Sendable { case risk, warn, neutral, ok }
  let icon: String
  let text: String
  let tone: Tone
  let mono: Bool

  func validate() throws {
    try ReadBounds.text(icon, 40)
    try ReadBounds.text(text, 300)
  }
}

struct HomeOption: Decodable, Hashable, Sendable {
  struct Confirm: Decodable, Hashable, Sendable {
    let question: String
    let button: String
  }

  let id: String
  let label: String
  /// The receipt's words once done, such as "Allowed once".
  let done: String
  /// Asked inline before a delete, force-push or merge runs.
  let confirm: Confirm?
  /// The Mac can really reverse it, so its receipt offers Undo.
  let undoable: Bool
  /// The phone opens the card's subject itself; nothing goes to the Mac.
  let opens: Bool

  func validate() throws {
    guard id.range(of: "^[A-Za-z0-9_.:-]{1,64}$", options: .regularExpression) != nil else { throw PairingError.invalidData }
    try ReadBounds.text(label, 200)
    try ReadBounds.text(done, 200)
    try ReadBounds.text(confirm?.question ?? "", 600)
    try ReadBounds.text(confirm?.button ?? "", 80)
    guard !label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw PairingError.invalidData }
  }
}

struct HomeCard: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case approval, question, needs, failed, stuck, review, rereview, reply, mention, delivered }
  let id: String
  let kind: Kind
  let subject: HomeSubject
  let taskID: String?
  let deadline: Int64?
  /// When it became the user's; nil when the Mac doesn't know, and the card then shows no wait.
  let since: Int64?
  let verdict: String
  let command: String?
  let facts: [HomeFact]
  let options: [HomeOption]
  let context: [String]
  let draft: String?
  /// Dismiss, or Got it for an ask or a result, with its receipt words; always undoable.
  let dismiss: HomeOption

  func validate() throws {
    try ReadBounds.id(id)
    try subject.validate()
    try dismiss.validate()
    if let taskID {
      guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    }
    try ReadBounds.optionalTime(deadline)
    try ReadBounds.optionalTime(since)
    try ReadBounds.text(verdict, 400)
    try ReadBounds.text(command ?? "", 4096)
    try ReadBounds.count(facts, 3)
    try ReadBounds.count(options, 3)
    try ReadBounds.unique(options.map(\.id))
    try ReadBounds.count(context, 6)
    try context.forEach { try ReadBounds.text($0, 1000) }
    try ReadBounds.text(draft ?? "", 4000)
    try facts.forEach { try $0.validate() }
    try options.forEach { try $0.validate() }
  }
}

struct HomeRow: Decodable, Hashable, Sendable {
  struct Stuck: Decodable, Hashable, Sendable {
    let since: Int64
    let action: HomeOption?
  }

  let id: String
  let taskID: String
  let title: String
  let step: String?
  let startedAt: Int64
  let stuck: Stuck?

  func validate() throws {
    try ReadBounds.id(id)
    guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(step ?? "", 300)
    try ReadBounds.time(startedAt)
    try ReadBounds.optionalTime(stuck?.since)
    try stuck?.action?.validate()
  }
}

struct HomeRecap: Decodable, Hashable, Sendable {
  struct Line: Decodable, Hashable, Sendable {
    enum Kind: String, Decodable, Sendable { case shipped, reviewed, unblocked, learned, closed }
    let kind: Kind
    let text: String
  }

  let id: String
  let title: String
  let at: Int64
  let lines: [Line]
  let button: HomeOption

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(title, 80)
    try ReadBounds.time(at)
    try ReadBounds.count(lines, 4)
    try lines.forEach { try ReadBounds.text($0.text, 300) }
    try button.validate()
  }
}

struct HomeLine: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case shipped, unblocked, learned, closed, fyi }
  let kind: Kind
  let text: String
  let fact: String?
  let subject: HomeSubject?

  func validate() throws {
    try ReadBounds.text(text, 600)
    try ReadBounds.text(fact ?? "", 200)
    try subject?.validate()
  }
}

struct HomeFocus: Decodable, Hashable, Sendable {
  let id: String
  let kind: String
  let subject: HomeSubject
  let since: Int64
  let title: String
  let why: String
  let button: HomeOption
  let icon: String

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(kind, 40)
    try subject.validate()
    try ReadBounds.time(since)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(why, 600)
    try button.validate()
    try ReadBounds.text(icon, 40)
  }
}

struct HomePick: Decodable, Hashable, Sendable {
  let id: String
  let kind: String
  let subject: HomeSubject?
  let title: String
  let why: String
  let upNext: Bool

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(kind, 40)
    try subject?.validate()
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(why, 600)
  }
}

/// The signed read envelope supplies Mac, phone and grant; these fields preserve the owning workspace and hosting identity.
struct ReadAssistantReference: Decodable, Hashable, Sendable {
  let kind: String
  let workspaceID: String
  let hostingAccountID: Int64?
  let hostingRepositoryID: Int64?
  let taskID: String?
  let workItemID: String?
  let number: Int?
  let title: String
  let state: String?

  func validate() throws {
    try ReadBounds.id(workspaceID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(state ?? "", 64)
    try ReadBounds.optionalPositive(hostingAccountID)
    try ReadBounds.optionalPositive(hostingRepositoryID)
    guard (hostingAccountID == nil) == (hostingRepositoryID == nil) else { throw PairingError.invalidData }
    switch kind {
    case "task":
      guard let taskID, UUID(uuidString: taskID) != nil, workItemID == nil, number == nil else { throw PairingError.invalidData }
    case "workItem":
      guard let workItemID, taskID == nil, number == nil else { throw PairingError.invalidData }
      try ReadBounds.id(workItemID)
    case "pullRequest":
      guard let number, hostingAccountID != nil, taskID == nil, workItemID == nil else { throw PairingError.invalidData }
      try ReadBounds.prNumber(number)
    default: throw PairingError.invalidData
    }
  }

  var label: String {
    switch kind {
    case "task": "Task"
    case "workItem": "Work item"
    default: "Pull request #\(number ?? 0)"
    }
  }
}

struct ReadAssistantProposal: Decodable, Equatable, Sendable {
  let kind: String
  let body: String
  let repository: String?
  let workspaceID: String?
  let workItemID: String?
  let truncated: Bool

  func validate() throws {
    guard ["DRAFT", "RULE"].contains(kind) else { throw PairingError.invalidData }
    try ReadBounds.text(body, 8192)
    try ReadBounds.text(repository ?? "", 1600)
    if let workspaceID {
      try ReadBounds.id(workspaceID)
    }
    if let workItemID {
      try ReadBounds.id(workItemID)
    }
  }
}

struct ReadAssistantResult: Decodable, Equatable, Sendable {
  let operation: String
  let outcome: String
  let detail: String?

  func validate() throws {
    try ReadBounds.id(operation)
    guard ["DONE", "REFUSED", "FAILED"].contains(outcome) else { throw PairingError.invalidData }
    try ReadBounds.text(detail ?? "", 2000)
  }
}

struct ReadAssistantReport: Decodable, Equatable, Sendable {
  let state: String
  let assessment: String?
  let outcome: String?
  let offer: String?
  let sourceTurnID: String?

  func validate() throws {
    try ReadBounds.text(state, 64)
    try ReadBounds.text(assessment ?? "", 4000)
    try ReadBounds.text(outcome ?? "", 2000)
    try ReadBounds.text(offer ?? "", 2000)
    if let sourceTurnID {
      try ReadBounds.id(sourceTurnID)
    }
  }
}
