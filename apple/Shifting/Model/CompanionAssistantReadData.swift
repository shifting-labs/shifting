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
import ShiftingSync

/// The Mac's Assistant Home: the Decide queue, today's picks and how the day went, the tasks at work, and what was finished.
/// Display data only; every action names a card and option the Mac offered, and the Mac checks both again before acting.
struct ReadAssistantHome: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let day: String
  let cards: [HomeCard]
  let picks: [HomePick]
  let done: Int
  let tomorrow: Int
  let yourDay: HomeYourDay?
  let rows: [HomeRow]
  let work: [HomeHandled]
  let decisions: [HomeDecided]

  func validate() throws {
    try ReadBounds.time(generatedAt)
    guard version == 2, day.range(of: #"^\d{4}-\d{2}-\d{2}$"#, options: .regularExpression) != nil, (0 ... 100).contains(done), (0 ... 100).contains(tomorrow) else { throw PairingError.invalidData }
    try ReadBounds.count(cards, 100)
    try ReadBounds.count(picks, 12)
    try ReadBounds.count(rows, 20)
    try ReadBounds.count(work, 20)
    try ReadBounds.count(decisions, 40)
    try ReadBounds.unique(cards.map(\.id) + rows.map(\.id) + picks.map(\.id) + [yourDay?.id].compactMap(\.self))
    try cards.forEach { try $0.validate() }
    try picks.forEach { try $0.validate() }
    try yourDay?.validate()
    try rows.forEach { try $0.validate() }
    try work.forEach { try $0.validate() }
    try decisions.forEach { try $0.validate() }
  }
}

extension ReadAssistantHome {
  private enum CodingKeys: String, CodingKey { case version, generatedAt, day, cards, picks, done, tomorrow, yourDay, rows, work, decisions }

  init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    version = try v.decode(Int.self, forKey: .version)
    generatedAt = try v.decode(Int64.self, forKey: .generatedAt)
    day = try v.decode(String.self, forKey: .day)
    // A card this build can't read, such as a kind or a value a newer Mac added, is left out rather than failing the whole Home.
    cards = try v.decode([Readable<HomeCard>].self, forKey: .cards).compactMap(\.value)
    picks = try v.decode([HomePick].self, forKey: .picks)
    done = try v.decode(Int.self, forKey: .done)
    tomorrow = try v.decode(Int.self, forKey: .tomorrow)
    yourDay = try v.decodeIfPresent(HomeYourDay.self, forKey: .yourDay)
    rows = try v.decode([HomeRow].self, forKey: .rows)
    work = try v.decode([Readable<HomeHandled>].self, forKey: .work).compactMap(\.value)
    decisions = try v.decode([Readable<HomeDecided>].self, forKey: .decisions).compactMap(\.value)
  }
}

/// One item of a list, or nil when this build can't decode it.
private struct Readable<Value: Decodable>: Decodable {
  let value: Value?

  init(from decoder: any Decoder) throws {
    value = try? Value(from: decoder)
  }
}

/// A line a Mac's agent wrote in Markdown, kept as plain text, so it reads the same on a card, in its folded row and in Finished.
@propertyWrapper
struct PlainLine: Decodable, Hashable, Sendable {
  let wrappedValue: String

  init(wrappedValue: String) {
    self.wrappedValue = wrappedValue.plainLine
  }

  init(from decoder: any Decoder) throws {
    try self.init(wrappedValue: decoder.singleValueContainer().decode(String.self))
  }
}

extension String {
  /// Markdown as plain text for one line, as on the Mac: code keeps its characters, and bold marks and a link's address go, even
  /// where a cut left half of a pair.
  var plainLine: String {
    replacingOccurrences(of: #"(`[^`\n]+`)|\[([^\]\n]+)\]\([^)\s]+\)"#, with: "$1$2", options: .regularExpression)
      .replacingOccurrences(of: #"`([^`\n]+)`|\*\*"#, with: "$1", options: .regularExpression)
  }
}

struct HomeSubject: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case pullRequest, issue, task, jira, note }
  enum State: String, Decodable, Sendable { case open, draft, merged, closed, running, waiting, failed, done, planned, working, dropped }
  struct Ticket: Decodable, Hashable, Sendable {
    let cloudID: String
    let issueID: String
  }

  let kind: Kind
  let state: State
  let ref: String
  /// A pull request's, issue's or ticket's title; a task's or a note's ref already is its title.
  let title: String?
  /// Who opened the pull request or issue.
  let author: String?
  let workspaceID: String?
  let number: Int?
  let taskID: String?
  let workItemID: String?
  /// The Jira ticket, for its sheet.
  let ticket: Ticket?
  /// The page of a pull request or issue that its Mac watches no repository with; an older Mac sends none. Open only `page`, which
  /// checks it.
  var url: String?

  func validate() throws {
    try ReadBounds.text(ref, 512)
    try ReadBounds.text(title ?? "", 2000)
    try ReadBounds.text(author ?? "", 200)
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
    if let ticket {
      try ReadBounds.id(ticket.cloudID)
      try ReadBounds.id(ticket.issueID)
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
  /// The past tense the card folds into once done, such as "Allowed once".
  let done: String
  /// Asked inline before a deny, delete, force-push or merge runs.
  let confirm: Confirm?
  /// The phone opens the subject itself and nothing goes to the Mac; a pick's Merge the phone merges itself.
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

/// One finding of a review card, with the user's questions about it and the reviewer's answers.
struct HomeFinding: Decodable, Hashable, Sendable {
  struct Message: Decodable, Hashable, Sendable {
    let mine: Bool
    let text: String
    let at: Int64
  }

  /// Its first line of code, in the version it was last checked against; in another, its lines may have moved.
  struct Anchor: Decodable, Hashable, Sendable {
    /// The whole path, since another file may share its name.
    let path: String
    /// LEFT when the line counts in the old file, RIGHT in the new one.
    let side: String
    let line: Int
    let head: String
  }

  let id: String
  let label: String
  let severity: String?
  let title: String
  let body: String
  /// Where it is, such as "commit.py:212".
  let place: String?
  /// Where exactly, for View in Changes; nil for the whole change, and from an older Mac.
  let anchor: Anchor?
  let suggestion: String?
  let revision: Int
  let version: Int64
  let resolved: Bool
  /// On a line and not posted yet, so it starts in the user's review.
  let postable: Bool
  let messages: [Message]
  let replying: Bool

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(label, 40)
    try ReadBounds.text(severity ?? "", 40)
    try ReadBounds.text(title, 600)
    try ReadBounds.text(body, 4000)
    try ReadBounds.text(place ?? "", 300)
    if let anchor {
      try validatePath(anchor.path)
      try ReadBounds.head(anchor.head)
      guard ["LEFT", "RIGHT"].contains(anchor.side), anchor.line > 0 else { throw PairingError.invalidData }
    }
    try ReadBounds.text(suggestion ?? "", 4000)
    try ReadBounds.count(messages, 6)
    try messages.forEach {
      try ReadBounds.text($0.text, 4000)
      try ReadBounds.time($0.at)
    }
  }
}

/// A pull request's size as its Mac has it stored.
struct HomePull: Decodable, Hashable, Sendable {
  /// Nil until its Mac stores the count.
  let commits: Int?
  /// Nil when its host gave no exact count.
  let files: Int?
  let additions: Int
  let deletions: Int

  init(commits: Int?, files: Int?, additions: Int, deletions: Int) {
    self.commits = commits
    self.files = files
    self.additions = additions
    self.deletions = deletions
  }

  private enum CodingKeys: String, CodingKey { case commits, files, additions, deletions }

  /// A count below zero is no size, so its card can't be read and is left out like any other this build can't read.
  init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(commits: values.decodeIfPresent(Int.self, forKey: .commits), files: values.decodeIfPresent(Int.self, forKey: .files),
                  additions: values.decode(Int.self, forKey: .additions), deletions: values.decode(Int.self, forKey: .deletions))
    guard [commits ?? 0, files ?? 0, additions, deletions].allSatisfy({ $0 >= 0 }) else {
      throw DecodingError.dataCorrupted(DecodingError.Context(codingPath: decoder.codingPath, debugDescription: "A negative count"))
    }
  }
}

struct HomeCard: Decodable, Hashable, Sendable {
  /// An agent's card, or an item of the Mac's waiting queue: a person's ask, the user's own pull request, or what was assigned to them.
  enum Kind: String, Decodable, Sendable {
    case question, approval, mention, reply, failed, stuck, review, outdated, draft, delivered, fyi
    /// Work whose linked pull requests and tasks are done, asking before it closes its issue or ticket.
    case close
    case reviewRequest, reviewAgain, changesRequested, checkFailed, markReady, readyToMerge, yourPull, assigned
  }

  /// Where an item of the waiting queue stands in the Mac's Decide: people waiting on the user, or the user's own work.
  enum Group: String, Decodable, Sendable { case people, work }

  let id: String
  let kind: Kind
  let subject: HomeSubject
  /// The other items the subject is linked to.
  let links: [HomeSubject]
  let taskID: String?
  let deadline: Int64?
  /// When it became the user's; nil when the Mac doesn't know, and the card then shows no wait.
  let since: Int64?
  @PlainLine var verdict: String
  let command: String?
  let facts: [HomeFact]
  let options: [HomeOption]
  /// Dismiss, Got it or Mark read; none on the user's own pull request, which only Later sets aside.
  let dismiss: HomeOption?
  let context: [String]
  /// The context's Asked by row.
  let asked: String?
  let draft: String?
  let reviewID: String?
  let findings: [HomeFinding]
  /// The Assistant conversation the card's asks go to, once it has one.
  let thread: String?
  /// The size of the pull request the card is about, when its Mac has it stored; an older Mac sends none.
  var pull: HomePull?
  /// People or the user's own work, for an item of the waiting queue; none on an agent's card.
  var group: Group?
  /// S, M, L or XL, for an item of the waiting queue.
  var size: String?
  /// The login the verdict names, whose face goes before it.
  var by: String?
  /// When Later can bring an item of the waiting queue back, then Not interested; an older Mac sends none.
  var later: [HomeLater]?
  /// What the card's Context opens to; an older Mac sends none.
  var parts: [HomePart]?

  /// The first option is the one the Mac recommends, unless it only sets the card aside, as when Keep for tomorrow is all a card offers.
  var recommended: Int? {
    options.isEmpty || options[0].id == "tomorrow" ? nil : 0
  }

  /// Every option the card offers: its own, Dismiss, and Later's choices.
  var choices: [HomeOption] {
    options + [dismiss].compactMap(\.self) + (later ?? []).map(\.option)
  }

  func validate() throws {
    try ReadBounds.id(id)
    try subject.validate()
    try ReadBounds.count(links, 6)
    try links.forEach { try $0.validate() }
    try dismiss?.validate()
    try ReadBounds.count(later ?? [], 5)
    try (later ?? []).forEach { try $0.validate() }
    try ReadBounds.unique(options.map(\.id) + (later ?? []).map(\.id))
    try ReadBounds.count(parts ?? [], 12)
    try (parts ?? []).forEach { try $0.validate() }
    if let by {
      try HomePart.login(by)
    }
    if let size {
      guard ["S", "M", "L", "XL"].contains(size) else { throw PairingError.invalidData }
    }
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
    try ReadBounds.text(asked ?? "", 200)
    try ReadBounds.text(draft ?? "", 4000)
    if let reviewID {
      try ReadBounds.id(reviewID)
    }
    try ReadBounds.count(findings, 10)
    try findings.forEach { try $0.validate() }
    if let thread {
      try ReadBounds.id(thread)
    }
    try facts.forEach { try $0.validate() }
    try options.forEach { try $0.validate() }
  }
}

/// One way Later sets an item of the waiting queue aside, such as until its next push, or Not interested.
struct HomeLater: Decodable, Hashable, Sendable {
  let id: String
  let label: String
  /// When it comes back, such as "when new commits are pushed".
  let hint: String
  let done: String

  var option: HomeOption {
    HomeOption(id: id, label: label, done: done, confirm: nil, opens: false)
  }

  func validate() throws {
    try option.validate()
    try ReadBounds.text(hint, 200)
  }
}

/// One part of a card's Context: what the Mac's read made of it, a labelled row with its people, someone's words, a commit, or a
/// failing check.
struct HomePart: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case summary, row, quote, commit, check }
  let kind: Kind
  /// A row's label, or a commit's short revision.
  let label: String?
  let text: String
  /// The logins whose faces and names the part shows.
  let people: [String]
  /// Where quoted words are, such as "commit.py:212".
  let place: String?

  func validate() throws {
    try ReadBounds.text(label ?? "", 200)
    try ReadBounds.text(text, 1000)
    try ReadBounds.count(people, 6)
    try people.forEach { try Self.login($0) }
    try ReadBounds.text(place ?? "", 300)
  }

  static func login(_ value: String) throws {
    guard value.range(of: "^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$", options: .regularExpression) != nil else { throw PairingError.invalidData }
  }
}

/// One of today's picks: why it was picked, what it is, and the step its button takes.
struct HomePick: Decodable, Hashable, Sendable {
  enum Reason: String, Decodable, Sendable { case asked, unfinished, focus, explore }
  let id: String
  let reason: Reason
  let upNext: Bool
  let subject: HomeSubject
  let links: [HomeSubject]
  /// S, M, L or XL.
  let size: String?
  let since: Int64?
  let title: String
  @PlainLine var why: String
  let primary: HomeOption
  /// Less like this is offered; not on a pick someone waits on.
  let less: Bool
  let thread: String?

  func validate() throws {
    try ReadBounds.id(id)
    try subject.validate()
    try ReadBounds.count(links, 6)
    try links.forEach { try $0.validate() }
    guard size.map({ ["S", "M", "L", "XL"].contains($0) }) ?? true else { throw PairingError.invalidData }
    try ReadBounds.optionalTime(since)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(why, 600)
    try primary.validate()
    if let thread {
      try ReadBounds.id(thread)
    }
  }
}

struct HomeRow: Decodable, Hashable, Sendable {
  struct Stuck: Decodable, Hashable, Sendable {
    let since: Int64
    let action: HomeOption?
  }

  let id: String
  let taskID: String
  let workspaceID: String
  let title: String
  let step: String?
  let startedAt: Int64
  let stuck: Stuck?
  /// The pull request it works on, and the items it was started from.
  let links: [HomeSubject]

  func validate() throws {
    try ReadBounds.id(id)
    guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    try ReadBounds.id(workspaceID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(step ?? "", 300)
    try ReadBounds.time(startedAt)
    try ReadBounds.optionalTime(stuck?.since)
    try stuck?.action?.validate()
    try ReadBounds.count(links, 6)
    try links.forEach { try $0.validate() }
  }
}

/// The day once nothing is left open: what finished, what was set aside, and "Worth it?".
struct HomeYourDay: Decodable, Hashable, Sendable {
  struct Line: Decodable, Hashable, Sendable {
    enum Kind: String, Decodable, Sendable { case shipped, unblocked, learned, closed, tomorrow }
    let kind: Kind
    let text: String
    let key: String?
  }

  let id: String
  let day: String
  let verdict: String
  let finished: [Line]
  let open: [Line]
  let worth: Bool?

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(verdict, 400)
    try ReadBounds.count(finished, 6)
    try ReadBounds.count(open, 6)
    try (finished + open).forEach {
      try ReadBounds.text($0.text, 300)
      try ReadBounds.text($0.key ?? "", 512)
    }
  }
}

/// A pick handled today.
struct HomeHandled: Decodable, Hashable, Sendable {
  enum Kind: String, Decodable, Sendable { case done, tomorrow, less }
  let id: String
  let kind: Kind
  let outcome: String
  let subject: HomeSubject
  let title: String
  let at: Int64?
  /// Where on Home the user handled it: "mac" or "phone".
  let `where`: String?

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(outcome, 200)
    try subject.validate()
    try ReadBounds.text(title, 2000)
    try ReadBounds.optionalTime(at)
  }
}

/// A decision made on Home in the last 24 hours, on the Mac or one of its phones.
struct HomeDecided: Decodable, Hashable, Sendable {
  enum Tone: String, Decodable, Sendable { case success, danger, neutral, info }
  let id: String
  let card: String
  let outcome: String
  let option: String?
  let tone: Tone
  @PlainLine var verdict: String
  let key: String
  let options: [String]
  let chosen: Int?
  /// "mac" or "phone".
  let `where`: String
  let at: Int64
  let failed: String?

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(card, 512)
    try ReadBounds.text(outcome, 400)
    try ReadBounds.text(verdict, 600)
    try ReadBounds.text(key, 512)
    try ReadBounds.count(options, 4)
    try options.forEach { try ReadBounds.text($0, 200) }
    try ReadBounds.time(at)
    try ReadBounds.text(failed ?? "", 600)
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
