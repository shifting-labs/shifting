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

/// Cached display values never grant action authority. Their signed outer projection supplies Mac and account identity.
enum ReadData: Equatable, Sendable {
  case assistantHome(ReadAssistantHome)
  case catalog(ReadCatalog)
  case conversations(ReadConversations)
  case messages(ReadMessages)
  case pullRequests(ReadPullRequests)
  case pullRequest(ReadPullRequestDetail)
  case workItems(ReadWorkItems)
  case workItem(ReadWorkItemDetail)
  case taskResults(ReadTaskResults)
  case task(ReadTaskDetail)
  case taskTurns(ReadTaskTurns)
  case taskTurnFile(ReadTaskTurnFile)
  case pullRequestDiscussion(ReadPRDiscussion)
  case pullRequestFiles(ReadPRFiles)
  case pullRequestPatch(ReadPRPatch)
  case pullRequestReview(ReadPRReview)
  case jiraTicket(ReadJiraTicket)
  case openTasks(ReadOpenTasks)
  case usage(ReadUsage)
  case repositorySearch(ReadRepositorySearch)
  case workLinkCandidates(ReadWorkLinkCandidates)
  case workDraft(ReadWorkDraft)
  case jiraSites(ReadJiraSites)
  case jiraIssueTypes(ReadJiraTypes)
  case repositoryPreview(ReadRepositoryPreview)
  case repositories(ReadHostRepositories)
  case pullRequestSearch(ReadPullRequestSearch)
  case issueSearch(ReadIssueSearch)
  case issue(ReadIssue)
  case pullRequestCommits(ReadPullRequestCommits)
  case checkJob(ReadCheckJob)
  case codeLines(ReadCodeLines)

  static func decode(_ data: Data, query: ReadQuery) throws -> Self {
    guard !data.isEmpty, data.count <= 128 * 1024 else { throw PairingError.invalidData }
    try query.validate()
    let decoder = JSONDecoder()
    switch query {
    case .assistantHome:
      let value = try decoder.decode(ReadAssistantHome.self, from: data)
      try value.validate()
      return .assistantHome(value)
    case .catalog:
      let value = try decoder.decode(ReadCatalog.self, from: data)
      try value.validate()
      return .catalog(value)
    case .conversations:
      let value = try decoder.decode(ReadConversations.self, from: data)
      try value.validate()
      return .conversations(value)
    case let .messages(id, limit):
      let value = try decoder.decode(ReadMessages.self, from: data)
      try value.validate()
      guard value.conversation.id == id, value.messages.count <= limit else { throw PairingError.invalidData }
      return .messages(value)
    case let .pullRequests(id, page, pageSize):
      let value = try decoder.decode(ReadPullRequests.self, from: data)
      try value.validate()
      guard value.workspaceID == id, value.page == page, value.pageSize == pageSize else { throw PairingError.invalidData }
      return .pullRequests(value)
    case let .pullRequest(id, number):
      let value = try decoder.decode(ReadPullRequestDetail.self, from: data)
      try value.validate()
      guard value.workspaceID == id, value.number == number else { throw PairingError.invalidData }
      return .pullRequest(value)
    case let .task(workspaceID, taskID):
      let value = try decoder.decode(ReadTaskDetail.self, from: data)
      try value.validate()
      guard value.workspaceID == workspaceID, value.taskID == taskID else { throw PairingError.invalidData }
      return .task(value)
    case let .taskTurns(workspaceID, taskID, _):
      let value = try decoder.decode(ReadTaskTurns.self, from: data)
      try value.validate()
      guard value.workspaceID == workspaceID, value.taskID == taskID else { throw PairingError.invalidData }
      return .taskTurns(value)
    case .taskStep:
      // Only builds whose steps open ask for these; this one draws none.
      throw PairingError.invalidData
    case let .taskTurnFile(workspaceID, taskID, turnID, path):
      let value = try decoder.decode(ReadTaskTurnFile.self, from: data)
      try value.validate()
      guard value.workspaceID == workspaceID, value.taskID == taskID, value.turnID == turnID, value.path == path else { throw PairingError.invalidData }
      return .taskTurnFile(value)
    case let .pullRequestDiscussion(id, number, head, page, pageSize):
      let value = try decoder.decode(ReadPRDiscussion.self, from: data)
      try value.validate(workspaceID: id, number: number, expectedHead: head, page: page, pageSize: pageSize)
      return .pullRequestDiscussion(value)
    case let .pullRequestFiles(id, number, head, page, pageSize):
      let value = try decoder.decode(ReadPRFiles.self, from: data)
      try value.validate(workspaceID: id, number: number, expectedHead: head, page: page, pageSize: pageSize)
      return .pullRequestFiles(value)
    case let .pullRequestPatch(id, number, head, path):
      let value = try decoder.decode(ReadPRPatch.self, from: data)
      try value.validate(workspaceID: id, number: number, expectedHead: head, path: path)
      return .pullRequestPatch(value)
    case let .pullRequestReview(id, number, head, page, pageSize):
      let value = try decoder.decode(ReadPRReview.self, from: data)
      try value.validate(workspaceID: id, number: number, expectedHead: head, page: page, pageSize: pageSize)
      return .pullRequestReview(value)
    case let .workItems(id):
      let value = try decoder.decode(ReadWorkItems.self, from: data)
      try value.validate()
      guard value.workspaceID == id else { throw PairingError.invalidData }
      return .workItems(value)
    case let .workItem(workspaceID, workItemID):
      let value = try decoder.decode(ReadWorkItemDetail.self, from: data)
      try value.validate()
      guard value.workspaceID == workspaceID, value.workItemID == workItemID else { throw PairingError.invalidData }
      return .workItem(value)
    case let .jiraTicket(cloudID, issueID):
      let value = try decoder.decode(ReadJiraTicket.self, from: data)
      try value.validate()
      guard value.cloudID == cloudID, value.issueID == issueID else { throw PairingError.invalidData }
      return .jiraTicket(value)
    case let .taskResults(id):
      let value = try decoder.decode(ReadTaskResults.self, from: data)
      try value.validate()
      guard value.workspaceID == id else { throw PairingError.invalidData }
      return .taskResults(value)
    case let .openTasks(page, pageSize, search):
      let value = try decoder.decode(ReadOpenTasks.self, from: data)
      try value.validate()
      guard value.page == page, value.pageSize == pageSize, value.search == search, value.tasks.count <= pageSize else { throw PairingError.invalidData }
      return .openTasks(value)
    case .usage:
      let value = try decoder.decode(ReadUsage.self, from: data)
      try value.validate()
      return .usage(value)
    case let .repositorySearch(search):
      let value = try decoder.decode(ReadRepositorySearch.self, from: data)
      try value.validate()
      guard value.search == search else { throw PairingError.invalidData }
      return .repositorySearch(value)
    case let .workDraft(conversationID):
      let value = try decoder.decode(ReadWorkDraft.self, from: data)
      try value.validate()
      guard value.conversationID.lowercased() == conversationID.lowercased() else { throw PairingError.invalidData }
      return .workDraft(value)
    case .jiraSites:
      let value = try decoder.decode(ReadJiraSites.self, from: data)
      try value.validate()
      return .jiraSites(value)
    case let .jiraIssueTypes(connectionID, cloudID, project):
      let value = try decoder.decode(ReadJiraTypes.self, from: data)
      try value.validate()
      guard value.connectionID == connectionID, value.cloudID == cloudID, value.project == project else { throw PairingError.invalidData }
      return .jiraIssueTypes(value)
    case let .workLinkCandidates(search):
      let value = try decoder.decode(ReadWorkLinkCandidates.self, from: data)
      try value.validate()
      guard value.search == search else { throw PairingError.invalidData }
      return .workLinkCandidates(value)
    case let .repositoryPreview(repositoryID):
      let value = try decoder.decode(ReadRepositoryPreview.self, from: data)
      try value.validate()
      guard value.repositoryID == repositoryID else { throw PairingError.invalidData }
      return .repositoryPreview(value)
    case .repositories:
      let value = try decoder.decode(ReadHostRepositories.self, from: data)
      try value.validate()
      return .repositories(value)
    case .pullRequestSearch:
      let value = try decoder.decode(ReadPullRequestSearch.self, from: data)
      try value.validate()
      return .pullRequestSearch(value)
    case .issueSearch:
      let value = try decoder.decode(ReadIssueSearch.self, from: data)
      try value.validate()
      return .issueSearch(value)
    case let .issue(repository, number):
      let value = try decoder.decode(ReadIssue.self, from: data)
      try value.validate()
      guard value.repository == repository, value.number == number else { throw PairingError.invalidData }
      return .issue(value)
    case let .pullRequestCommits(repository, number):
      let value = try decoder.decode(ReadPullRequestCommits.self, from: data)
      try value.validate()
      guard value.repository == repository, value.number == number else { throw PairingError.invalidData }
      return .pullRequestCommits(value)
    case let .checkJob(repository, number, job):
      let value = try decoder.decode(ReadCheckJob.self, from: data)
      try value.validate()
      guard value.repository == repository, value.number == number, value.job == job else { throw PairingError.invalidData }
      return .checkJob(value)
    case let .codeLines(repository, path, ref, first, _):
      let value = try decoder.decode(ReadCodeLines.self, from: data)
      try value.validate()
      guard value.repository == repository, value.path == path, value.ref == ref, value.first == first else { throw PairingError.invalidData }
      return .codeLines(value)
    }
  }
}

struct ReadCatalog: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaces: [ReadWorkspace]
  let circles: [ReadCircle]
  let truncated: Bool
  let mac: ReadMacFacts

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    if let model = mac.model {
      try ReadBounds.text(model, 64)
    }
    try ReadBounds.text(mac.version, 32)
    try ReadBounds.count(workspaces, 100)
    try ReadBounds.count(circles, 100)
    try ReadBounds.unique(workspaces.map(\.id))
    try ReadBounds.unique(circles.map { "\($0.hostingAccountID):\($0.id)" })
    try workspaces.forEach { try $0.validate() }
    try circles.forEach { try $0.validate() }
  }
}

/// What Settings shows about the Mac: its model when macOS reports one, and the Shifting version it runs.
struct ReadMacFacts: Decodable, Equatable, Sendable {
  let model: String?
  let version: String
}

struct ReadWorkspace: Codable, Equatable, Sendable {
  let id: String
  let name: String
  let repository: String
  let watched: Bool
  let hostingAccountID: Int64?
  let hostingRepositoryID: Int64?
  let provider: String
  let serverHost: String
  let lastMetadataSyncAt: Int64?
  /// The Mac's hosting login, so this phone can match its own sign-in for the same account.
  var hostingLogin: String?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    if let hostingLogin {
      try ReadBounds.id(hostingLogin)
    }
    try ReadBounds.text(name, 2000)
    try ReadBounds.text(repository, 1600)
    try ReadBounds.optionalPositive(hostingAccountID)
    try ReadBounds.optionalPositive(hostingRepositoryID)
    guard watched, (hostingAccountID == nil) == (hostingRepositoryID == nil) else { throw PairingError.invalidData }
    try ReadBounds.scope(provider, serverHost)
    try ReadBounds.optionalTime(lastMetadataSyncAt)
  }
}

struct ReadCircle: Decodable, Equatable, Sendable {
  let id: String
  let hostingAccountID: Int64
  let provider: String
  let serverHost: String
  let name: String
  let repositories: [String]
  let memberLogins: [String]
  var hostingLogin: String?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.positive(hostingAccountID)
    if let hostingLogin {
      try ReadBounds.id(hostingLogin)
    }
    try ReadBounds.scope(provider, serverHost)
    try ReadBounds.text(name, 400)
    try ReadBounds.count(repositories, 100)
    try ReadBounds.count(memberLogins, 200)
    try repositories.forEach { try ReadBounds.text($0, 1600) }
    try memberLogins.forEach(ReadBounds.id)
  }
}

struct ReadPullRequests: Codable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  var workspaceID: String
  var hostingAccountID: Int64
  var hostingRepositoryID: Int64
  var provider: String
  var serverHost: String
  let lastMetadataSyncAt: Int64?
  let page: Int
  let pageSize: Int
  var pullRequests: [ReadPullRequest]
  let hasNext: Bool
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try ReadBounds.positive(hostingAccountID)
    try ReadBounds.positive(hostingRepositoryID)
    try ReadBounds.scope(provider, serverHost)
    try ReadBounds.optionalTime(lastMetadataSyncAt)
    guard (1 ... 10000).contains(page), (1 ... 100).contains(pageSize) else { throw PairingError.invalidData }
    try ReadBounds.count(pullRequests, pageSize)
    try ReadBounds.unique(pullRequests.map(\.id))
    try pullRequests.forEach { try $0.validate() }
  }
}

struct ReadPullRequest: Codable, Equatable, Sendable {
  let id: Int64
  let number: Int
  let repository: String
  let title: String
  let author: String
  let state: String
  let draft: Bool
  let updatedAt: Int64
  let expiresAt: Int64?
  let origin: String
  let requestedReviewers: [String]
  let reviewRequester: String?
  let ciStatus: String?
  let expectedHead: String?
  let truncated: Bool
  var checks: CheckCounts?
  var comments: Int?
  var labels: [String]?
  var reviewDecision: String?

  fileprivate func validate() throws {
    try ReadBounds.positive(id)
    try ReadBounds.prNumber(number)
    try ReadBounds.count(labels ?? [], 20)
    try labels?.forEach { try ReadBounds.text($0, 200) }
    if let reviewDecision {
      try ReadBounds.text(reviewDecision, 32)
    }
    try ReadBounds.text(repository, 1600)
    try ReadBounds.text(title, 2000)
    try ReadBounds.id(author)
    try ReadBounds.text(state, 32)
    try ReadBounds.time(updatedAt)
    try ReadBounds.optionalTime(expiresAt)
    guard !["closed", "merged"].contains(state.lowercased()) || expiresAt != nil else { throw PairingError.invalidData }
    try ReadBounds.text(origin, 32)
    try ReadBounds.count(requestedReviewers, 200)
    try requestedReviewers.forEach(ReadBounds.id)
    if let reviewRequester {
      try ReadBounds.id(reviewRequester)
    }
    if let ciStatus {
      try ReadBounds.text(ciStatus, 32)
    }
    try ReadBounds.head(expectedHead)
  }
}

struct ReadPullRequestDetail: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  var workspaceID: String
  var hostingAccountID: Int64
  var hostingRepositoryID: Int64
  var provider: String
  var serverHost: String
  let id: Int64?
  let number: Int
  let title: String
  let author: String
  let state: String
  let draft: Bool
  let body: String
  let expectedHead: String?
  let requestedReviewers: [String]
  let requestedReviewersComplete: Bool
  let viewerCanWrite: Bool?
  let validatedAt: Int64
  let permissionsValidatedAt: Int64?
  let checksValidatedAt: Int64?
  let checks: [ReadCheck]
  let checksComplete: Bool
  let stale: Bool
  let truncated: Bool
  let headRef: String?
  let baseRef: String?
  var linkedTask: ReadPullRequestTaskLink?
  let privateReview: ReadPullRequestReviewLink?
  let linksComplete: Bool
  let cardExpiresAt: Int64?
  var facts: HostingPullRequestFacts?
  /// Who asked for this phone's review, read with the detail; lists leave it out to stay fast.
  var reviewRequester: String?

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try ReadBounds.positive(hostingAccountID)
    try ReadBounds.positive(hostingRepositoryID)
    try ReadBounds.scope(provider, serverHost)
    try ReadBounds.optionalPositive(id)
    try ReadBounds.prNumber(number)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(author, 256)
    try ReadBounds.text(state, 32)
    try ReadBounds.text(body, 16 * 1024)
    try ReadBounds.optionalTime(cardExpiresAt)
    if let facts {
      // Host data is untrusted: a few short labels and an https link at most.
      guard facts.labels.count <= 50, facts.labels.allSatisfy({ $0.count <= 200 }), [facts.commits, facts.additions, facts.deletions, facts.approvals].allSatisfy({ ($0 ?? 0) >= 0 }),
            facts.url.map({ $0.hasPrefix("https://") && $0.count <= 2048 }) ?? true, (facts.mergedBy?.count ?? 0) <= 256, (facts.mergeCommit?.count ?? 0) <= 64
      else { throw PairingError.invalidData }
    }
    try ReadBounds.head(expectedHead)
    try ReadBounds.count(requestedReviewers, 200)
    try requestedReviewers.forEach(ReadBounds.id)
    try ReadBounds.time(validatedAt)
    try ReadBounds.optionalTime(permissionsValidatedAt)
    try ReadBounds.optionalTime(checksValidatedAt)
    try ReadBounds.count(checks, 100)
    try checks.forEach { try $0.validate() }
    for ref in [headRef, baseRef].compactMap(\.self) {
      try ReadBounds.text(ref, 1000)
    }
    try linkedTask?.validate(detail: self)
    try privateReview?.validate(detail: self)
    guard !checksComplete || checksValidatedAt != nil, viewerCanWrite == nil || expectedHead != nil else { throw PairingError.invalidData }
  }
}

struct ReadCheck: Decodable, Equatable, Sendable {
  let id: Int64?
  let name: String
  let status: String?
  let conclusion: String?
  let startedAt: Int64?
  let completedAt: Int64?

  fileprivate func validate() throws {
    try ReadBounds.optionalPositive(id)
    try ReadBounds.text(name, 1000)
    if let status {
      try ReadBounds.text(status, 100)
    }
    if let conclusion {
      try ReadBounds.text(conclusion, 100)
    }
    try ReadBounds.optionalTime(startedAt)
    try ReadBounds.optionalTime(completedAt)
  }
}

struct ReadConversations: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  var conversations: [ReadConversation]
  let truncated: Bool

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.count(conversations, 50)
    try ReadBounds.unique(conversations.map(\.id))
    try conversations.forEach { try $0.validate() }
  }
}

struct ReadConversation: Decodable, Equatable, Sendable {
  let id: String
  let title: String
  let updatedAt: Int64
  let expiresAt: Int64
  let runningReplyID: String?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(title, 2000)
    try ReadBounds.time(updatedAt)
    try ReadBounds.time(expiresAt)
    if let runningReplyID {
      try ReadBounds.id(runningReplyID)
    }
  }
}

struct ReadMessages: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let conversation: ReadConversation
  var messages: [ReadMessage]
  let truncated: Bool

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try conversation.validate()
    try ReadBounds.count(messages, 50)
    try ReadBounds.unique(messages.map(\.id))
    try messages.forEach { try $0.validate() }
  }
}

struct ReadMessage: Decodable, Equatable, Sendable {
  let id: String
  let kind: String
  let text: String
  let at: Int64
  let truncated: Bool
  let navigation: ReadMessageNavigation?
  let references: [ReadAssistantReference]?
  let proposal: ReadAssistantProposal?
  let result: ReadAssistantResult?
  let report: ReadAssistantReport?

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(kind, 32)
    try ReadBounds.text(text, 16 * 1024)
    try ReadBounds.time(at)
    try ReadBounds.count(references ?? [], 10)
    try (references ?? []).forEach { try $0.validate() }
    try proposal?.validate()
    try result?.validate()
    try report?.validate()
    guard proposal == nil || proposal?.kind == kind,
          result == nil || kind == "RECEIPT", report == nil || kind == "REPORT" else { throw PairingError.invalidData }
    if let navigation {
      guard kind == "RECEIPT" else { throw PairingError.invalidData }
      try navigation.validate()
    }
  }
}

struct ReadWorkItems: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  let workItems: [ReadWorkItem]
  let truncated: Bool

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try ReadBounds.count(workItems, 100)
    try ReadBounds.unique(workItems.map(\.id))
    try workItems.forEach { try $0.validate() }
  }
}

struct ReadWorkItem: Decodable, Equatable, Sendable {
  let id: String
  let title: String
  let kind: String
  let state: String
  let priority: String
  let revision: Int64
  let updatedAt: Int64
  let taskIDs: [String]
  let truncated: Bool
  let source: Source
  /// The issue's #number or the ticket's key; nil for local work.
  let ref: String?
  let author: String?
  let labels: [String]
  let comments: Int?
  /// Linked pull requests from any repository, how many merged, and how many repositories they're in; nil from a Mac that doesn't send them.
  var pullRequests: Int? = nil
  var pullRequestsMerged: Int? = nil
  var repositories: Int? = nil
  /// WAITING, READY, CLOSED or FAILED while a close rule applies.
  var closeStage: String? = nil

  enum Source: String, Decodable, Sendable { case github, gitlab, jira, local }

  fileprivate func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(title, 2000)
    for value in [ref, author].compactMap(\.self) {
      try ReadBounds.text(value, 256)
    }
    try ReadBounds.count(labels, 16)
    try labels.forEach { try ReadBounds.text($0, 256) }
    guard comments.map({ $0 >= 0 }) ?? true, [pullRequests, pullRequestsMerged, repositories].allSatisfy({ ($0 ?? 0) >= 0 }),
          (pullRequestsMerged ?? 0) <= (pullRequests ?? 0) else { throw PairingError.invalidData }
    if let closeStage {
      try ReadBounds.text(closeStage, 32)
    }
    try ReadBounds.text(kind, 32)
    try ReadBounds.text(state, 32)
    try ReadBounds.text(priority, 32)
    guard revision >= 0 else { throw PairingError.invalidData }
    try ReadBounds.time(updatedAt)
    try ReadBounds.count(taskIDs, 100)
    try taskIDs.forEach(ReadBounds.id)
  }
}

struct ReadTaskResults: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let workspaceID: String
  var results: [ReadTaskResult]
  let truncated: Bool

  fileprivate func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.id(workspaceID)
    try ReadBounds.count(results, 100)
    try ReadBounds.unique(results.map(\.taskID))
    try results.forEach { try $0.validate() }
  }
}

struct ReadTaskResult: Decodable, Equatable, Sendable {
  let taskID: String
  let title: String
  let state: String
  let turnID: String?
  var text: String?
  let updatedAt: Int64
  let expiresAt: Int64
  let cardExpiresAt: Int64?
  let readyForDelivery: Bool?
  let truncated: Bool

  fileprivate func validate() throws {
    try ReadBounds.id(taskID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(state, 32)
    if let turnID {
      try ReadBounds.id(turnID)
    }
    if let text {
      try ReadBounds.text(text, 16 * 1024)
    }
    try ReadBounds.time(updatedAt)
    try ReadBounds.time(expiresAt)
    try ReadBounds.optionalTime(cardExpiresAt)
    guard !["COMPLETED", "FAILED"].contains(state) || cardExpiresAt != nil else { throw PairingError.invalidData }
  }
}

enum ReadBounds {
  static func envelope(_ version: Int, _ generatedAt: Int64) throws {
    guard version == 1 else { throw PairingError.invalidData }
    try time(generatedAt)
  }

  static func count(_ values: [some Any], _ maximum: Int) throws {
    guard values.count <= maximum else { throw PairingError.invalidData }
  }

  static func unique(_ values: [some Hashable]) throws {
    guard Set(values).count == values.count else { throw PairingError.invalidData }
  }

  static func text(_ value: String, _ maximum: Int) throws {
    guard value.utf8.count <= maximum else { throw PairingError.invalidData }
  }

  static func id(_ value: String) throws {
    try text(value, 256)
    guard !value.isEmpty, !value.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains) else {
      throw PairingError.invalidData
    }
  }

  static func positive(_ value: Int64) throws {
    guard value > 0, value <= 9_007_199_254_740_991 else { throw PairingError.invalidData }
  }

  static func optionalPositive(_ value: Int64?) throws {
    if let value {
      try positive(value)
    }
  }

  static func time(_ value: Int64) throws {
    guard (0 ... 253_402_300_799_999).contains(value) else { throw PairingError.invalidData }
  }

  static func optionalTime(_ value: Int64?) throws {
    if let value {
      try time(value)
    }
  }

  static func scope(_ provider: String, _ serverHost: String) throws {
    try text(provider, 32)
    try id(serverHost)
  }

  static func prNumber(_ value: Int) throws {
    guard (1 ... 2_147_483_647).contains(value) else { throw PairingError.invalidData }
  }

  static func head(_ value: String?) throws {
    if let value {
      guard [40, 64].contains(value.utf8.count), value.utf8.allSatisfy({ (48 ... 57).contains($0) || (65 ... 70).contains($0) || (97 ... 102).contains($0) }) else {
        throw PairingError.invalidData
      }
    }
  }
}

/// A linked Jira ticket as its Mac saved it, for the item sheet; nothing here came from Jira just now.
struct ReadJiraTicket: Decodable, Equatable, Sendable {
  struct Person: Decodable, Equatable, Sendable {
    let name: String
  }

  struct Comment: Decodable, Equatable, Sendable {
    let author: String
    let body: String
    let at: Int64
  }

  let version: Int
  let generatedAt: Int64
  let cloudID: String
  let issueID: String
  let key: String
  let url: String
  let title: String
  let status: String
  /// Jira's status category: new, indeterminate or done.
  let category: String
  let reporter: Person?
  let assignee: Person?
  let priority: String?
  let description: String
  let comments: [Comment]
  let updatedAt: Int64

  fileprivate func validate() throws {
    guard version == 1 else { throw PairingError.invalidData }
    try ReadBounds.time(generatedAt)
    try ReadBounds.id(cloudID)
    try ReadBounds.id(issueID)
    try ReadBounds.text(key, 64)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(status, 100)
    try ReadBounds.text(description, 4000)
    try ReadBounds.count(comments, 10)
    try comments.forEach {
      try ReadBounds.text($0.author, 200)
      try ReadBounds.text($0.body, 2000)
    }
    guard let link = URL(string: url), link.scheme == "https" else { throw PairingError.invalidData }
  }
}
