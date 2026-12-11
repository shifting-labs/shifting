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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation

public enum ReadQuery: Equatable, Hashable, Sendable, Codable {
  case catalog
  case conversations
  case assistantHome
  case messages(conversationID: String, limit: Int)
  case pullRequests(workspaceID: String, page: Int, pageSize: Int)
  case pullRequest(workspaceID: String, number: Int)
  case workItems(workspaceID: String)
  case workItem(workspaceID: String, workItemID: String)
  case taskResults(workspaceID: String)
  case task(workspaceID: String, taskID: String)
  /// A task's newest turns, or those just before `before`, as its conversation shows them.
  case taskTurns(workspaceID: String, taskID: String, before: String?)
  /// One step's details, read when its row opens.
  case taskStep(workspaceID: String, taskID: String, turnID: String, step: Int64)
  /// One file's diff over a turn, read when View changes opens it.
  case taskTurnFile(workspaceID: String, taskID: String, turnID: String, path: String)
  case pullRequestDiscussion(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int)
  case pullRequestFiles(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int)
  case pullRequestPatch(workspaceID: String, number: Int, expectedHead: String, path: String)
  case pullRequestReview(workspaceID: String, number: Int, expectedHead: String, page: Int, pageSize: Int)
  /// A linked Jira ticket as its Mac saved it, for the item sheet.
  case jiraTicket(cloudID: String, issueID: String)
  /// A page of the open tasks the Mac's snapshot leaves out, newest first; `search` asks the Mac for every one whose title or
  /// repository has those words.
  case openTasks(page: Int, pageSize: Int, search: String?)
  /// Every account's limits and balance on the Mac, and its tokens by day and hour in the phone's time zone (an IANA name).
  case usage(zone: String)
  /// GitHub repositories a task host may add, found with its own sign-in; an empty search lists the account's recently pushed ones.
  case repositorySearch(search: String)
  /// Pull requests and tasks in every repository that a work item could link.
  case workLinkCandidates(search: String)
  /// New work this phone is drafting with the Mac's model, by the conversation's ID.
  case workDraft(conversationID: String)
  /// The Jira sites the Mac is signed in to, for a new ticket.
  case jiraSites
  /// The work types a Jira project takes for a new ticket.
  case jiraIssueTypes(connectionID: String, cloudID: String, project: String)
  /// What adding one repository to a task host does, read again from GitHub when the phone picks it.
  case repositoryPreview(repositoryID: Int64)
  /// A task host's repositories, with GitHub's visibility and their tasks.
  case repositories
  /// Pull requests a Cloud host finds with its own GitHub sign-in in these GitHub.com repositories, as `owner/name`, newest first:
  /// `involvement` is any, authored or reviewRequested; `requester` also reads who asked for each review; `after` is the last page's cursor.
  case pullRequestSearch(repositories: [String], involvement: String, closed: Bool, text: String, requester: Bool, after: String?)
  /// Issues a Cloud host finds the same way: `involvement` is assigned, created or mentioned.
  case issueSearch(repositories: [String], involvement: String, closed: Bool, text: String, after: String?)
  /// An issue's page, read by a Cloud host.
  case issue(repository: String, number: Int)
  /// A pull request's commits, oldest first, read by a Cloud host.
  case pullRequestCommits(repository: String, number: Int)
  /// A check's job on a pull request, its steps and the end of its log, read by a Cloud host.
  case checkJob(repository: String, number: Int, job: Int64)
  /// Lines `first` through `last` of a file at a commit or branch, as a link to code names them, read by a Cloud host: at most 4.
  case codeLines(repository: String, path: String, ref: String, first: Int, last: Int)

  private enum Field: String, CodingKey {
    case kind, conversationID, limit, workspaceID, page, pageSize, number, taskID, expectedHead, path, workItemID, before, turnID, step, cloudID, issueID, search, zone,
         repositoryID, connectionID, project, repositories, involvement, closed, text, requester, after, repository, job, ref, first, last
  }

  private enum Kind: String, Codable { case catalog, conversations, assistantHome, messages, pullRequests, pullRequest, workItems, workItem, taskResults, task, taskTurns, taskStep, taskTurnFile, pullRequestDiscussion, pullRequestFiles, pullRequestPatch, pullRequestReview, jiraTicket, openTasks, usage, repositorySearch, repositoryPreview, repositories, workLinkCandidates, workDraft, jiraSites, jiraIssueTypes, pullRequestSearch, issueSearch, issue, pullRequestCommits, checkJob, codeLines }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: Field.self)
    switch try v.decode(Kind.self, forKey: .kind) {
    case .catalog: self = .catalog
    case .conversations: self = .conversations
    case .assistantHome: self = .assistantHome
    case .messages: self = try .messages(conversationID: v.decode(String.self, forKey: .conversationID), limit: v.decode(Int.self, forKey: .limit))
    case .pullRequests: self = try .pullRequests(workspaceID: v.decode(String.self, forKey: .workspaceID), page: v.decode(Int.self, forKey: .page), pageSize: v.decode(Int.self, forKey: .pageSize))
    case .pullRequest: self = try .pullRequest(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int.self, forKey: .number))
    case .workItems: self = try .workItems(workspaceID: v.decode(String.self, forKey: .workspaceID))
    case .workItem: self = try .workItem(workspaceID: v.decode(String.self, forKey: .workspaceID), workItemID: v.decode(String.self, forKey: .workItemID))
    case .taskResults: self = try .taskResults(workspaceID: v.decode(String.self, forKey: .workspaceID))
    case .task: self = try .task(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID))
    case .taskTurns:
      self = try .taskTurns(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                            before: v.decodeIfPresent(String.self, forKey: .before))
    case .taskStep:
      self = try .taskStep(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                           turnID: v.decode(String.self, forKey: .turnID), step: v.decode(Int64.self, forKey: .step))
    case .taskTurnFile:
      self = try .taskTurnFile(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                               turnID: v.decode(String.self, forKey: .turnID), path: v.decode(String.self, forKey: .path))
    case .pullRequestDiscussion:
      self = try .pullRequestDiscussion(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int.self, forKey: .number),
                                        expectedHead: v.decode(String.self, forKey: .expectedHead), page: v.decode(Int.self, forKey: .page), pageSize: v.decode(Int.self, forKey: .pageSize))
    case .pullRequestFiles:
      self = try .pullRequestFiles(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int.self, forKey: .number),
                                   expectedHead: v.decode(String.self, forKey: .expectedHead), page: v.decode(Int.self, forKey: .page), pageSize: v.decode(Int.self, forKey: .pageSize))
    case .pullRequestPatch:
      self = try .pullRequestPatch(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int.self, forKey: .number),
                                   expectedHead: v.decode(String.self, forKey: .expectedHead), path: v.decode(String.self, forKey: .path))
    case .pullRequestReview:
      self = try .pullRequestReview(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int.self, forKey: .number),
                                    expectedHead: v.decode(String.self, forKey: .expectedHead), page: v.decode(Int.self, forKey: .page), pageSize: v.decode(Int.self, forKey: .pageSize))
    case .jiraTicket: self = try .jiraTicket(cloudID: v.decode(String.self, forKey: .cloudID), issueID: v.decode(String.self, forKey: .issueID))
    case .openTasks:
      self = try .openTasks(page: v.decode(Int.self, forKey: .page), pageSize: v.decode(Int.self, forKey: .pageSize), search: v.decodeIfPresent(String.self, forKey: .search))
    case .usage: self = try .usage(zone: v.decode(String.self, forKey: .zone))
    case .repositorySearch: self = try .repositorySearch(search: v.decode(String.self, forKey: .search))
    case .workLinkCandidates: self = try .workLinkCandidates(search: v.decode(String.self, forKey: .search))
    case .repositoryPreview: self = try .repositoryPreview(repositoryID: v.decode(Int64.self, forKey: .repositoryID))
    case .repositories: self = .repositories
    case .pullRequestSearch:
      self = try .pullRequestSearch(repositories: v.decode([String].self, forKey: .repositories), involvement: v.decode(String.self, forKey: .involvement),
                                    closed: v.decode(Bool.self, forKey: .closed), text: v.decode(String.self, forKey: .text), requester: v.decode(Bool.self, forKey: .requester),
                                    after: v.decodeIfPresent(String.self, forKey: .after))
    case .issueSearch:
      self = try .issueSearch(repositories: v.decode([String].self, forKey: .repositories), involvement: v.decode(String.self, forKey: .involvement),
                              closed: v.decode(Bool.self, forKey: .closed), text: v.decode(String.self, forKey: .text), after: v.decodeIfPresent(String.self, forKey: .after))
    case .issue: self = try .issue(repository: v.decode(String.self, forKey: .repository), number: v.decode(Int.self, forKey: .number))
    case .pullRequestCommits: self = try .pullRequestCommits(repository: v.decode(String.self, forKey: .repository), number: v.decode(Int.self, forKey: .number))
    case .checkJob:
      self = try .checkJob(repository: v.decode(String.self, forKey: .repository), number: v.decode(Int.self, forKey: .number), job: v.decode(Int64.self, forKey: .job))
    case .codeLines:
      self = try .codeLines(repository: v.decode(String.self, forKey: .repository), path: v.decode(String.self, forKey: .path), ref: v.decode(String.self, forKey: .ref),
                            first: v.decode(Int.self, forKey: .first), last: v.decode(Int.self, forKey: .last))
    case .workDraft: self = try .workDraft(conversationID: v.decode(String.self, forKey: .conversationID))
    case .jiraSites: self = .jiraSites
    case .jiraIssueTypes:
      self = try .jiraIssueTypes(connectionID: v.decode(String.self, forKey: .connectionID), cloudID: v.decode(String.self, forKey: .cloudID),
                                 project: v.decode(String.self, forKey: .project))
    }
    try validate()
  }

  public func encode(to encoder: any Encoder) throws {
    try validate()
    var v = encoder.container(keyedBy: Field.self)
    switch self {
    case .catalog: try v.encode(Kind.catalog, forKey: .kind)
    case .conversations: try v.encode(Kind.conversations, forKey: .kind)
    case .assistantHome: try v.encode(Kind.assistantHome, forKey: .kind)
    case let .messages(id, limit):
      try v.encode(Kind.messages, forKey: .kind)
      try v.encode(id, forKey: .conversationID)
      try v.encode(limit, forKey: .limit)
    case let .pullRequests(id, page, pageSize):
      try v.encode(Kind.pullRequests, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(page, forKey: .page)
      try v.encode(pageSize, forKey: .pageSize)
    case let .pullRequest(id, number):
      try v.encode(Kind.pullRequest, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(number, forKey: .number)
    case let .workItems(id):
      try v.encode(Kind.workItems, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
    case let .workItem(id, workItemID):
      try v.encode(Kind.workItem, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(workItemID, forKey: .workItemID)
    case let .taskResults(id):
      try v.encode(Kind.taskResults, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
    case let .task(id, taskID):
      try v.encode(Kind.task, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
    case let .taskTurns(id, taskID, before):
      try v.encode(Kind.taskTurns, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encodeIfPresent(before, forKey: .before)
    case let .taskStep(id, taskID, turnID, step):
      try v.encode(Kind.taskStep, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(turnID, forKey: .turnID)
      try v.encode(step, forKey: .step)
    case let .taskTurnFile(id, taskID, turnID, path):
      try v.encode(Kind.taskTurnFile, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(turnID, forKey: .turnID)
      try v.encode(path, forKey: .path)
    case let .pullRequestDiscussion(id, number, head, page, pageSize), let .pullRequestFiles(id, number, head, page, pageSize),
         let .pullRequestReview(id, number, head, page, pageSize):
      let kind: Kind = switch self {
      case .pullRequestDiscussion: .pullRequestDiscussion
      case .pullRequestFiles: .pullRequestFiles
      default: .pullRequestReview
      }
      try v.encode(kind, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(number, forKey: .number)
      try v.encode(head, forKey: .expectedHead)
      try v.encode(page, forKey: .page)
      try v.encode(pageSize, forKey: .pageSize)
    case let .jiraTicket(cloudID, issueID):
      try v.encode(Kind.jiraTicket, forKey: .kind)
      try v.encode(cloudID, forKey: .cloudID)
      try v.encode(issueID, forKey: .issueID)
    case let .openTasks(page, pageSize, search):
      try v.encode(Kind.openTasks, forKey: .kind)
      try v.encode(page, forKey: .page)
      try v.encode(pageSize, forKey: .pageSize)
      try v.encodeIfPresent(search, forKey: .search)
    case let .usage(zone):
      try v.encode(Kind.usage, forKey: .kind)
      try v.encode(zone, forKey: .zone)
    case let .repositorySearch(search):
      try v.encode(Kind.repositorySearch, forKey: .kind)
      try v.encode(search, forKey: .search)
    case let .workLinkCandidates(search):
      try v.encode(Kind.workLinkCandidates, forKey: .kind)
      try v.encode(search, forKey: .search)
    case let .repositoryPreview(repositoryID):
      try v.encode(Kind.repositoryPreview, forKey: .kind)
      try v.encode(repositoryID, forKey: .repositoryID)
    case .repositories: try v.encode(Kind.repositories, forKey: .kind)
    case let .pullRequestSearch(repositories, involvement, closed, text, requester, after):
      try v.encode(Kind.pullRequestSearch, forKey: .kind)
      try v.encode(repositories, forKey: .repositories)
      try v.encode(involvement, forKey: .involvement)
      try v.encode(closed, forKey: .closed)
      try v.encode(text, forKey: .text)
      try v.encode(requester, forKey: .requester)
      try v.encodeIfPresent(after, forKey: .after)
    case let .issueSearch(repositories, involvement, closed, text, after):
      try v.encode(Kind.issueSearch, forKey: .kind)
      try v.encode(repositories, forKey: .repositories)
      try v.encode(involvement, forKey: .involvement)
      try v.encode(closed, forKey: .closed)
      try v.encode(text, forKey: .text)
      try v.encodeIfPresent(after, forKey: .after)
    case let .issue(repository, number):
      try v.encode(Kind.issue, forKey: .kind)
      try v.encode(repository, forKey: .repository)
      try v.encode(number, forKey: .number)
    case let .pullRequestCommits(repository, number):
      try v.encode(Kind.pullRequestCommits, forKey: .kind)
      try v.encode(repository, forKey: .repository)
      try v.encode(number, forKey: .number)
    case let .checkJob(repository, number, job):
      try v.encode(Kind.checkJob, forKey: .kind)
      try v.encode(repository, forKey: .repository)
      try v.encode(number, forKey: .number)
      try v.encode(job, forKey: .job)
    case let .codeLines(repository, path, ref, first, last):
      try v.encode(Kind.codeLines, forKey: .kind)
      try v.encode(repository, forKey: .repository)
      try v.encode(path, forKey: .path)
      try v.encode(ref, forKey: .ref)
      try v.encode(first, forKey: .first)
      try v.encode(last, forKey: .last)
    case let .workDraft(conversationID):
      try v.encode(Kind.workDraft, forKey: .kind)
      try v.encode(conversationID, forKey: .conversationID)
    case .jiraSites: try v.encode(Kind.jiraSites, forKey: .kind)
    case let .jiraIssueTypes(connectionID, cloudID, project):
      try v.encode(Kind.jiraIssueTypes, forKey: .kind)
      try v.encode(connectionID, forKey: .connectionID)
      try v.encode(cloudID, forKey: .cloudID)
      try v.encode(project, forKey: .project)
    case let .pullRequestPatch(id, number, head, path):
      try v.encode(Kind.pullRequestPatch, forKey: .kind)
      try v.encode(id, forKey: .workspaceID)
      try v.encode(number, forKey: .number)
      try v.encode(head, forKey: .expectedHead)
      try v.encode(path, forKey: .path)
    }
  }

  /// Pull requests are read by the phone from GitHub or GitLab, or answered by a task host; only a private review's findings come from a Mac.
  public var isAnsweredByMac: Bool {
    switch self {
    case .pullRequests, .pullRequest, .pullRequestDiscussion, .pullRequestFiles, .pullRequestPatch, .pullRequestSearch, .issueSearch, .issue, .pullRequestCommits, .checkJob, .codeLines: false
    default: true
    }
  }

  public func validate() throws {
    switch self {
    case .catalog, .conversations, .assistantHome, .repositories, .jiraSites: break
    case let .workDraft(conversationID):
      guard UUID(uuidString: conversationID)?.uuidString.lowercased() == conversationID.lowercased() else { throw PairingError.invalidData }
    case let .jiraIssueTypes(connectionID, cloudID, project):
      try readID(connectionID)
      try readID(cloudID)
      guard (1 ... 32).contains(project.utf8.count), project.first?.isUppercase == true,
            project.utf8.allSatisfy({ (65 ... 90).contains($0) || (48 ... 57).contains($0) || $0 == UInt8(ascii: "_") }) else { throw PairingError.invalidData }
    case let .messages(id, limit):
      guard UUID(uuidString: id) != nil, (1 ... 50).contains(limit) else { throw PairingError.invalidData }
    case let .pullRequests(id, page, pageSize):
      try readID(id)
      guard (1 ... 10000).contains(page), (1 ... 100).contains(pageSize) else { throw PairingError.invalidData }
    case let .pullRequest(id, number):
      try readID(id)
      guard (1 ... 2_147_483_647).contains(number) else { throw PairingError.invalidData }
    case let .workItems(id), let .taskResults(id): try readID(id)
    case let .workItem(id, workItemID):
      try readID(id)
      try readID(workItemID)
    case let .task(id, taskID):
      try readID(id)
      guard UUID(uuidString: taskID) != nil else { throw PairingError.invalidData }
    case let .taskTurns(id, taskID, before):
      try readID(id)
      guard UUID(uuidString: taskID) != nil, before.map({ UUID(uuidString: $0) != nil }) ?? true else { throw PairingError.invalidData }
    case let .taskStep(id, taskID, turnID, step):
      try readID(id)
      guard UUID(uuidString: taskID) != nil, UUID(uuidString: turnID) != nil, step > 0 else { throw PairingError.invalidData }
    case let .taskTurnFile(id, taskID, turnID, path):
      try readID(id)
      // A repository path the turn changed: relative, without parent steps or control characters.
      guard UUID(uuidString: taskID) != nil, UUID(uuidString: turnID) != nil, !path.isEmpty, path.utf8.count <= 1024, !path.hasPrefix("/"),
            !path.split(separator: "/").contains(".."), !path.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
    case let .pullRequestDiscussion(id, number, head, page, pageSize), let .pullRequestFiles(id, number, head, page, pageSize),
         let .pullRequestReview(id, number, head, page, pageSize):
      try readPullRequest(id, number: number, head: head)
      guard (1 ... 10000).contains(page), (1 ... 50).contains(pageSize) else { throw PairingError.invalidData }
    case let .jiraTicket(cloudID, issueID):
      try readID(cloudID)
      try readID(issueID)
    case let .openTasks(page, pageSize, search):
      // Words as typed, trimmed; the Mac matches them, so they carry nothing it could take for a path or command.
      guard (1 ... 10000).contains(page), (1 ... 50).contains(pageSize), search.map({ !$0.isEmpty && $0.utf8.count <= 200 && $0 == $0.trimmingCharacters(in: .whitespacesAndNewlines)
          && !$0.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) }) ?? true else { throw PairingError.invalidData }
    case let .pullRequestPatch(id, number, head, path):
      try readPullRequest(id, number: number, head: head)
      guard !path.isEmpty, path.utf8.count <= 2048, !path.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
    case let .usage(zone):
      // A zone name such as "America/Argentina/Buenos_Aires" or "Etc/GMT+8"; the Mac checks it names a real zone.
      guard (1 ... 64).contains(zone.utf8.count), zone.utf8.allSatisfy({ (48 ... 57).contains($0) || (65 ... 90).contains($0) || (97 ... 122).contains($0)
          || [UInt8(ascii: "_"), UInt8(ascii: "+"), UInt8(ascii: "-"), UInt8(ascii: "/")].contains($0) }) else { throw PairingError.invalidData }
    case let .repositorySearch(search), let .workLinkCandidates(search):
      guard search.utf8.count <= 200, search == search.trimmingCharacters(in: .whitespacesAndNewlines),
            !search.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw PairingError.invalidData }
    case let .repositoryPreview(repositoryID):
      guard repositoryID > 0 else { throw PairingError.invalidData }
    case let .pullRequestSearch(repositories, involvement, _, text, _, after):
      try Self.search(repositories, involvement, ["any", "authored", "reviewRequested"], text, after)
    case let .issueSearch(repositories, involvement, _, text, after):
      try Self.search(repositories, involvement, ["assigned", "created", "mentioned"], text, after)
    case let .issue(repository, number), let .pullRequestCommits(repository, number):
      guard Self.isRepository(repository), (1 ... 2_147_483_647).contains(number) else { throw PairingError.invalidData }
    case let .checkJob(repository, number, job):
      guard Self.isRepository(repository), (1 ... 2_147_483_647).contains(number), job > 0 else { throw PairingError.invalidData }
    case let .codeLines(repository, path, ref, first, last):
      let control = { (text: String) in text.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) }
      guard Self.isRepository(repository), (1 ... 1024).contains(path.utf8.count), !control(path),
            path.split(separator: "/", omittingEmptySubsequences: false).allSatisfy({ !$0.isEmpty && $0 != "." && $0 != ".." }),
            (1 ... 256).contains(ref.utf8.count), !control(ref), (1 ... 2_147_483_647).contains(first), (first ... 2_147_483_647).contains(last)
      else { throw PairingError.invalidData }
    }
  }

  /// GitHub.com's `owner/name`: letters, digits, `-`, `_` and `.`, never a parent step.
  private static func isRepository(_ name: String) -> Bool {
    let parts = name.split(separator: "/", omittingEmptySubsequences: false)
    return name.utf8.count <= 200 && parts.count == 2 && parts.allSatisfy { !$0.isEmpty && $0 != "." && $0 != ".." && $0.utf8.allSatisfy {
      (48 ... 57).contains($0) || (65 ... 90).contains($0) || (97 ... 122).contains($0) || [UInt8(ascii: "-"), UInt8(ascii: "_"), UInt8(ascii: ".")].contains($0)
    } }
  }

  /// Words as typed go to GitHub's search with the repositories; a cursor is GitHub's own.
  private static func search(_ repositories: [String], _ involvement: String, _ involvements: Set<String>, _ text: String, _ after: String?) throws {
    guard (1 ... 50).contains(repositories.count), repositories.allSatisfy(isRepository), involvements.contains(involvement), text.utf8.count <= 256,
          !text.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains),
          after.map({ (1 ... 200).contains($0.utf8.count) && !$0.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) }) ?? true
    else { throw PairingError.invalidData }
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  /// Stable per-phone copies replace the same view without mixing identically named work on different Macs.
  public func cacheID(accountScope: String, macID: UUID, phoneID: UUID) throws -> UUID {
    try PairingValidation.account(accountScope)
    let prefix = "Shifting.readCache.v1\n\(accountScope)\n\(macID.uuidString.lowercased())\n\(phoneID.uuidString.lowercased())\n"
    var bytes = try Array(SHA256.hash(data: Data(prefix.utf8) + encoded()).prefix(16))
    bytes[6] = (bytes[6] & 0x0F) | 0x50
    bytes[8] = (bytes[8] & 0x3F) | 0x80
    return UUID(uuid: (bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
                       bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15]))
  }
}

private func readPullRequest(_ workspaceID: String, number: Int, head: String) throws {
  try readID(workspaceID)
  guard (1 ... 2_147_483_647).contains(number), [40, 64].contains(head.utf8.count),
        head.utf8.allSatisfy({ (48 ... 57).contains($0) || (65 ... 70).contains($0) || (97 ... 102).contains($0) }) else { throw PairingError.invalidData }
}

private func readID(_ value: String) throws {
  guard !value.isEmpty, value.utf8.count <= 256,
        !value.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains) else { throw PairingError.invalidData }
}
