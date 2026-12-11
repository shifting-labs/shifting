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

public enum RequestError: Error, Equatable, Sendable {
  case unsupportedVersion
  case invalidField(String)
  case oversizedRecord
  case invalidExpiry
  case wrongAccount
  case wrongMac
  case notYetValid
  case expired
}

public struct PullRequestTarget: Codable, Equatable, Sendable {
  public let workspaceID: String
  public let hostingAccountID: String
  public let number: Int64
  public let expectedHead: String

  public init(workspaceID: String, hostingAccountID: String, number: Int64, expectedHead: String) {
    self.workspaceID = workspaceID
    self.hostingAccountID = hostingAccountID
    self.number = number
    self.expectedHead = expectedHead
  }

  fileprivate func validate() throws {
    try validateID(workspaceID, field: "workspaceID")
    try validateID(hostingAccountID, field: "hostingAccountID")
    // The Mac reads pull-request numbers as 32-bit integers; a larger one could never be admitted.
    guard (1 ... Int64(Int32.max)).contains(number) else { throw RequestError.invalidField("number") }
    let bytes = expectedHead.utf8
    guard [40, 64].contains(bytes.count), bytes.allSatisfy({
      (48 ... 57).contains($0) || (65 ... 70).contains($0) || (97 ... 102).contains($0)
    }) else { throw RequestError.invalidField("expectedHead") }
  }
}

/// References belong to the request's destination Mac, including heads actually displayed on the phone.
public struct AssistantContext: Codable, Equatable, Sendable {
  public let visible: [String]
  public let onScreen: String?
  public let observedPullRequests: [PullRequestTarget]

  public init(visible: [String] = [], onScreen: String? = nil, observedPullRequests: [PullRequestTarget] = []) {
    self.visible = visible
    self.onScreen = onScreen
    self.observedPullRequests = observedPullRequests
  }

  fileprivate func validate() throws {
    guard visible.count <= 32, observedPullRequests.count <= 16 else {
      throw RequestError.invalidField("context")
    }
    for ref in visible {
      try validateID(ref, field: "visible")
    }
    if let onScreen {
      try validateID(onScreen, field: "onScreen")
    }
    for (index, target) in observedPullRequests.enumerated() {
      try target.validate()
      guard !observedPullRequests.prefix(index).contains(where: {
        $0.workspaceID == target.workspaceID && $0.hostingAccountID == target.hostingAccountID && $0.number == target.number
      }) else { throw RequestError.invalidField("observedPullRequests") }
    }
  }
}

public enum ExecutionTarget: Codable, Equatable, Sendable {
  case task(taskID: String, turnID: String)
  case assistantReply(conversationID: String, replyID: String)

  private enum CodingKeys: String, CodingKey { case kind, taskID, turnID, conversationID, replyID }
  private enum Kind: String, Codable { case task, assistantReply }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    switch try values.decode(Kind.self, forKey: .kind) {
    case .task: self = try .task(taskID: values.decode(String.self, forKey: .taskID), turnID: values.decode(String.self, forKey: .turnID))
    case .assistantReply: self = try .assistantReply(conversationID: values.decode(String.self, forKey: .conversationID), replyID: values.decode(String.self, forKey: .replyID))
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var values = encoder.container(keyedBy: CodingKeys.self)
    switch self {
    case let .task(taskID, turnID):
      try values.encode(Kind.task, forKey: .kind)
      try values.encode(taskID, forKey: .taskID)
      try values.encode(turnID, forKey: .turnID)
    case let .assistantReply(conversationID, replyID):
      try values.encode(Kind.assistantReply, forKey: .kind)
      try values.encode(conversationID, forKey: .conversationID)
      try values.encode(replyID, forKey: .replyID)
    }
  }

  fileprivate func validate() throws {
    switch self {
    case let .task(taskID, turnID):
      try validateID(taskID, field: "taskID")
      try validateID(turnID, field: "turnID")
    case let .assistantReply(conversationID, replyID):
      try validateID(conversationID, field: "conversationID")
      try validateID(replyID, field: "replyID")
    }
  }
}

public enum DecisionAnswer: Codable, Equatable, Sendable {
  public enum Approval: String, Codable, Sendable { case allowOnce, deny }
  case approval(decision: Approval)
  case question(answers: [String: String])

  private enum CodingKeys: String, CodingKey { case kind, decision, answers }
  private enum Kind: String, Codable { case approval, question }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    switch try values.decode(Kind.self, forKey: .kind) {
    case .approval: self = try .approval(decision: values.decode(Approval.self, forKey: .decision))
    case .question: self = try .question(answers: values.decode([String: String].self, forKey: .answers))
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var values = encoder.container(keyedBy: CodingKeys.self)
    switch self {
    case let .approval(decision):
      try values.encode(Kind.approval, forKey: .kind)
      try values.encode(decision, forKey: .decision)
    case let .question(answers):
      try values.encode(Kind.question, forKey: .kind)
      try values.encode(answers, forKey: .answers)
    }
  }

  fileprivate func validate() throws {
    if case let .question(answers) = self {
      guard !answers.isEmpty, answers.count <= 16 else { throw RequestError.invalidField("answers") }
      var size = 0
      for (key, value) in answers {
        try validateID(key, field: "questionID")
        size += value.utf8.count
        guard size <= RemoteRequest.maximumTextBytes else { throw RequestError.invalidField("answers") }
      }
      // Required questions and permitted choices are checked against the current card on the Mac.
    }
  }
}

/// A change the phone asks a computer to make on a pull request, as the phone would make it on GitHub or GitLab itself, at the target's
/// `expectedHead`. Threads and comments are named by the host's own IDs, as the phone read them.
public enum PullRequestChange: Codable, Equatable, Sendable {
  /// `event` is `COMMENT`, `APPROVE` or `REQUEST_CHANGES`; Approve may go without words.
  case review(event: String, body: String)
  case merge, close, deleteBranch
  /// Runs a check's job again.
  case rerun(job: Int64)
  /// Brings the base branch's new commits in, by merge or by rebase.
  case updateBranch(rebase: Bool)
  case resolve(thread: String, resolved: Bool)
  case comment(body: String)
  case reply(thread: String, body: String)
  /// Marks a changed file viewed by the computer's sign-in, or not.
  case viewed(path: String, viewed: Bool)
  /// Adds or removes the sign-in's reaction on a comment.
  case react(subject: String, content: String, add: Bool)

  public static let reviewEvents: Set<String> = ["COMMENT", "APPROVE", "REQUEST_CHANGES"]
  public static let reactions: Set<String> = ["THUMBS_UP", "THUMBS_DOWN", "LAUGH", "HOORAY", "CONFUSED", "HEART", "ROCKET", "EYES"]

  private enum CodingKeys: String, CodingKey { case kind, event, body, job, rebase, thread, resolved, path, viewed, subject, content, add }
  private enum Kind: String, Codable { case review, merge, close, deleteBranch, rerun, updateBranch, resolve, comment, reply, viewed, react }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    switch try v.decode(Kind.self, forKey: .kind) {
    case .review: self = try .review(event: v.decode(String.self, forKey: .event), body: v.decode(String.self, forKey: .body))
    case .merge: self = .merge
    case .close: self = .close
    case .deleteBranch: self = .deleteBranch
    case .rerun: self = try .rerun(job: v.decode(Int64.self, forKey: .job))
    case .updateBranch: self = try .updateBranch(rebase: v.decode(Bool.self, forKey: .rebase))
    case .resolve: self = try .resolve(thread: v.decode(String.self, forKey: .thread), resolved: v.decode(Bool.self, forKey: .resolved))
    case .comment: self = try .comment(body: v.decode(String.self, forKey: .body))
    case .reply: self = try .reply(thread: v.decode(String.self, forKey: .thread), body: v.decode(String.self, forKey: .body))
    case .viewed: self = try .viewed(path: v.decode(String.self, forKey: .path), viewed: v.decode(Bool.self, forKey: .viewed))
    case .react:
      self = try .react(subject: v.decode(String.self, forKey: .subject), content: v.decode(String.self, forKey: .content), add: v.decode(Bool.self, forKey: .add))
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var v = encoder.container(keyedBy: CodingKeys.self)
    switch self {
    case let .review(event, body):
      try v.encode(Kind.review, forKey: .kind)
      try v.encode(event, forKey: .event)
      try v.encode(body, forKey: .body)
    case .merge: try v.encode(Kind.merge, forKey: .kind)
    case .close: try v.encode(Kind.close, forKey: .kind)
    case .deleteBranch: try v.encode(Kind.deleteBranch, forKey: .kind)
    case let .rerun(job):
      try v.encode(Kind.rerun, forKey: .kind)
      try v.encode(job, forKey: .job)
    case let .updateBranch(rebase):
      try v.encode(Kind.updateBranch, forKey: .kind)
      try v.encode(rebase, forKey: .rebase)
    case let .resolve(thread, resolved):
      try v.encode(Kind.resolve, forKey: .kind)
      try v.encode(thread, forKey: .thread)
      try v.encode(resolved, forKey: .resolved)
    case let .comment(body):
      try v.encode(Kind.comment, forKey: .kind)
      try v.encode(body, forKey: .body)
    case let .reply(thread, body):
      try v.encode(Kind.reply, forKey: .kind)
      try v.encode(thread, forKey: .thread)
      try v.encode(body, forKey: .body)
    case let .viewed(path, viewed):
      try v.encode(Kind.viewed, forKey: .kind)
      try v.encode(path, forKey: .path)
      try v.encode(viewed, forKey: .viewed)
    case let .react(subject, content, add):
      try v.encode(Kind.react, forKey: .kind)
      try v.encode(subject, forKey: .subject)
      try v.encode(content, forKey: .content)
      try v.encode(add, forKey: .add)
    }
  }

  fileprivate func validate() throws {
    switch self {
    case let .review(event, body):
      guard Self.reviewEvents.contains(event) else { throw RequestError.invalidField("event") }
      if event == "APPROVE" {
        guard body.utf8.count <= RemoteRequest.maximumTextBytes else { throw RequestError.invalidField("body") }
      } else {
        try validateText(body, field: "body")
      }
    case .merge, .close, .deleteBranch, .updateBranch: break
    case let .rerun(job):
      guard job > 0 else { throw RequestError.invalidField("job") }
    case let .resolve(thread, _):
      try validateID(thread, field: "thread")
    case let .comment(body):
      try validateText(body, field: "body")
    case let .reply(thread, body):
      try validateID(thread, field: "thread")
      try validateText(body, field: "body")
    case let .viewed(path, _):
      guard !path.isEmpty, path.utf8.count <= 4096, !path.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else {
        throw RequestError.invalidField("path")
      }
    case let .react(subject, content, _):
      try validateID(subject, field: "subject")
      guard Self.reactions.contains(content) else { throw RequestError.invalidField("content") }
    }
  }
}

/// A change the phone asks a computer to make on an issue, as the phone would make it on GitHub or GitLab itself.
public enum IssueChange: Codable, Equatable, Sendable {
  case comment(body: String)
  /// Closes the issue for a reason, `completed` or `not_planned`, or reopens it when nil.
  case state(close: String?)

  private enum CodingKeys: String, CodingKey { case kind, body, close }
  private enum Kind: String, Codable { case comment, state }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    switch try v.decode(Kind.self, forKey: .kind) {
    case .comment: self = try .comment(body: v.decode(String.self, forKey: .body))
    case .state: self = try .state(close: v.decodeIfPresent(String.self, forKey: .close))
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var v = encoder.container(keyedBy: CodingKeys.self)
    switch self {
    case let .comment(body):
      try v.encode(Kind.comment, forKey: .kind)
      try v.encode(body, forKey: .body)
    case let .state(close):
      try v.encode(Kind.state, forKey: .kind)
      try v.encodeIfPresent(close, forKey: .close)
    }
  }

  fileprivate func validate() throws {
    switch self {
    case let .comment(body): try validateText(body, field: "body")
    case let .state(close):
      guard close.map(["completed", "not_planned"].contains) ?? true else { throw RequestError.invalidField("close") }
    }
  }
}

public enum RemoteOperation: Codable, Equatable, Sendable {
  case assistantMessage(conversationID: String, text: String, context: AssistantContext = AssistantContext())
  case startTask(workspaceID: String, prompt: String)
  /// `prompt` is the user's own first message; nil sends the item's usual one.
  case startWorkItem(workspaceID: String, workItemID: String, expectedRevision: Int64, source: WorkItemSource, prompt: String? = nil)
  case continueTask(workspaceID: String, taskID: String, expectedTaskVersion: Int64, text: String)
  /// `commits` are consecutive pull-request commits, oldest first, to review instead of the whole change; empty reviews all of it.
  case startReview(target: PullRequestTarget, commits: [String])
  case stop(target: ExecutionTarget)
  case steer(target: ExecutionTarget, text: String)
  case replyToDecision(decisionID: String, taskID: String, turnID: String, sourceDeadline: Int64, answer: DecisionAnswer)
  /// Runs one of the options a Mac offered on its Assistant Home, once its hold on the phone ended: a card's, a pick's, a row's or the
  /// day's. The Mac checks the option is still offered; `text` is the user's words (an answer, or a question about the card or one of
  /// its findings); `findings` are the labels a review card's Post sends.
  case homeAction(card: String, option: String, text: String? = nil, findings: [String] = [])
  /// Asks the Mac for its sign-ins on one host, `GITHUB`, `GITLAB` or `JIRA`, sealed to this one-time key (base64 X.509 DER); see
  /// ``SignIn`` and ``JiraSignIn``.
  case shareSignIn(publicKey: String, provider: String)
  /// Brings a task up on the Mac's screen.
  case openTask(workspaceID: String, taskID: String)
  /// Queues words to run after the task's current turn, as the Mac's Run next does.
  case queueTask(workspaceID: String, taskID: String, expectedTaskVersion: Int64, text: String)
  /// Sends a queued input into the running turn now; `turnID` is the turn the phone showed running.
  case sendQueuedNow(workspaceID: String, taskID: String, queuedInputID: String, turnID: String)
  /// Takes a queued input out of the task's queue before it runs.
  case removeQueued(workspaceID: String, taskID: String, queuedInputID: String)
  /// Acts on a finding of the pull request's private review from its page: `add` puts it in your review draft and `remove` takes it
  /// out, `post` sends it now as one comment, `ask` asks the reviewer about it with `text`, and `dismiss` resolves it on the Mac.
  /// `revision` and `version` are the finding's as the page showed it.
  case findingAction(target: PullRequestTarget, reviewID: String, findingID: String, action: String, revision: Int64, version: Int64, text: String? = nil)
  /// Sends your review draft's comments as one review, with the verdict (`COMMENT`, `APPROVE` or `REQUEST_CHANGES`) and words the
  /// Review sheet chose.
  case submitReview(target: PullRequestTarget, reviewID: String, event: String, body: String? = nil)
  /// Adds a GitHub repository to a task host. One that isn't public carries its full name, typed back, as `confirm`; `createFork` is the
  /// person's consent to create their fork on GitHub, for a public repository they don't own.
  case addRepository(repositoryID: Int64, fullName: String, confirm: String?, createFork: Bool)
  /// Removes a repository from a task host: its copy, worktrees and tasks there. GitHub keeps the repository.
  case removeRepository(workspaceID: String, repository: String)
  /// Links a pull request (`PULL_REQUEST`, owner/repo#number) or a task (`TASK`, its ID) to a work item, or unlinks it, at the revision shown.
  case linkWorkItem(workspaceID: String, workItemID: String, expectedRevision: Int64, link: String, key: String, linked: Bool)
  /// Sets when a work item's issue or ticket closes: `mode` ASK or AUTO, or nil to turn the rule off; `status` is a Jira status to move a ticket to.
  case setWorkItemCloseRule(workspaceID: String, workItemID: String, expectedRevision: Int64, mode: String?, status: String?, comment: Bool)
  /// Closes a work item's issue or ticket now, or answers Not now.
  case answerWorkItemClose(workspaceID: String, workItemID: String, close: Bool)
  /// The person's words for new work, which the Mac's model drafts in this conversation: `destination` LOCAL, ISSUE or JIRA.
  case draftWork(conversationID: String, destination: String, text: String)
  /// Creates the conversation's drafted work in a repository; a Jira ticket names its site, project and work type.
  case createWork(conversationID: String, workspaceID: String, connectionID: String?, cloudID: String?, project: String?, issueTypeID: String?)
  /// Makes a change on a pull request with the computer's own sign-in.
  case changePullRequest(target: PullRequestTarget, change: PullRequestChange)
  /// Makes a change on an issue, by its number in the workspace's repository, with the computer's own sign-in.
  case changeIssue(workspaceID: String, number: Int64, change: IssueChange)
  /// Tells a Mac how the account's phones now read and write; it keeps the newest choice and tells its other phones.
  case chooseFlow(AccountFlow)

  /// What a finding's page can ask its Mac to do with it.
  public static let findingActions: Set<String> = ["add", "remove", "post", "ask", "dismiss"]

  private enum CodingKeys: String, CodingKey {
    case kind, conversationID, text, context, workspaceID, prompt, action, target, decisionID, taskID, turnID, sourceDeadline, answer, expectedTaskVersion, workItemID, expectedRevision, source, commits, card, option, findings, publicKey, provider, queuedInputID
    case reviewID, findingID, revision, version, event, body, repositoryID, fullName, confirm, repository, createFork
    case link, key, linked, mode, status, comment, close, destination, connectionID, cloudID, project, issueTypeID, change, number, flow
  }

  private enum Kind: String, Codable {
    case assistantMessage, startTask, startWorkItem, continueTask, startReview, stop, steer, replyToDecision, homeAction, shareSignIn, openTask, queueTask, sendQueuedNow, removeQueued
    case findingAction, submitReview, addRepository, removeRepository
    case linkWorkItem, setWorkItemCloseRule, answerWorkItemClose, draftWork, createWork, changePullRequest, changeIssue, chooseFlow
  }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    switch try v.decode(Kind.self, forKey: .kind) {
    case .assistantMessage:
      self = try .assistantMessage(conversationID: v.decode(String.self, forKey: .conversationID), text: v.decode(String.self, forKey: .text), context: v.decode(AssistantContext.self, forKey: .context))
    case .startTask:
      self = try .startTask(workspaceID: v.decode(String.self, forKey: .workspaceID), prompt: v.decode(String.self, forKey: .prompt))
    case .startWorkItem:
      self = try .startWorkItem(workspaceID: v.decode(String.self, forKey: .workspaceID), workItemID: v.decode(String.self, forKey: .workItemID),
                                expectedRevision: v.decode(Int64.self, forKey: .expectedRevision), source: v.decode(WorkItemSource.self, forKey: .source),
                                prompt: v.decodeIfPresent(String.self, forKey: .prompt))
    case .continueTask:
      self = try .continueTask(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                               expectedTaskVersion: v.decode(Int64.self, forKey: .expectedTaskVersion), text: v.decode(String.self, forKey: .text))
    case .startReview:
      self = try .startReview(target: v.decode(PullRequestTarget.self, forKey: .target), commits: v.decode([String].self, forKey: .commits))
    case .stop:
      self = try .stop(target: v.decode(ExecutionTarget.self, forKey: .target))
    case .steer:
      self = try .steer(target: v.decode(ExecutionTarget.self, forKey: .target), text: v.decode(String.self, forKey: .text))
    case .replyToDecision:
      self = try .replyToDecision(decisionID: v.decode(String.self, forKey: .decisionID), taskID: v.decode(String.self, forKey: .taskID), turnID: v.decode(String.self, forKey: .turnID),
                                  sourceDeadline: v.decode(Int64.self, forKey: .sourceDeadline), answer: v.decode(DecisionAnswer.self, forKey: .answer))
    case .homeAction:
      // A request saved before findings existed reads with none.
      self = try .homeAction(card: v.decode(String.self, forKey: .card), option: v.decode(String.self, forKey: .option),
                             text: v.decodeIfPresent(String.self, forKey: .text), findings: v.decodeIfPresent([String].self, forKey: .findings) ?? [])
    case .shareSignIn:
      self = try .shareSignIn(publicKey: v.decode(String.self, forKey: .publicKey), provider: v.decode(String.self, forKey: .provider))
    case .openTask:
      self = try .openTask(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID))
    case .queueTask:
      self = try .queueTask(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                            expectedTaskVersion: v.decode(Int64.self, forKey: .expectedTaskVersion), text: v.decode(String.self, forKey: .text))
    case .sendQueuedNow:
      self = try .sendQueuedNow(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                                queuedInputID: v.decode(String.self, forKey: .queuedInputID), turnID: v.decode(String.self, forKey: .turnID))
    case .removeQueued:
      self = try .removeQueued(workspaceID: v.decode(String.self, forKey: .workspaceID), taskID: v.decode(String.self, forKey: .taskID),
                               queuedInputID: v.decode(String.self, forKey: .queuedInputID))
    case .findingAction:
      self = try .findingAction(target: v.decode(PullRequestTarget.self, forKey: .target), reviewID: v.decode(String.self, forKey: .reviewID),
                                findingID: v.decode(String.self, forKey: .findingID), action: v.decode(String.self, forKey: .action),
                                revision: v.decode(Int64.self, forKey: .revision), version: v.decode(Int64.self, forKey: .version), text: v.decodeIfPresent(String.self, forKey: .text))
    case .submitReview:
      self = try .submitReview(target: v.decode(PullRequestTarget.self, forKey: .target), reviewID: v.decode(String.self, forKey: .reviewID),
                               event: v.decode(String.self, forKey: .event), body: v.decodeIfPresent(String.self, forKey: .body))
    case .addRepository:
      self = try .addRepository(repositoryID: v.decode(Int64.self, forKey: .repositoryID), fullName: v.decode(String.self, forKey: .fullName),
                                confirm: v.decodeIfPresent(String.self, forKey: .confirm), createFork: v.decode(Bool.self, forKey: .createFork))
    case .removeRepository:
      self = try .removeRepository(workspaceID: v.decode(String.self, forKey: .workspaceID), repository: v.decode(String.self, forKey: .repository))
    case .linkWorkItem:
      self = try .linkWorkItem(workspaceID: v.decode(String.self, forKey: .workspaceID), workItemID: v.decode(String.self, forKey: .workItemID),
                               expectedRevision: v.decode(Int64.self, forKey: .expectedRevision), link: v.decode(String.self, forKey: .link),
                               key: v.decode(String.self, forKey: .key), linked: v.decode(Bool.self, forKey: .linked))
    case .setWorkItemCloseRule:
      self = try .setWorkItemCloseRule(workspaceID: v.decode(String.self, forKey: .workspaceID), workItemID: v.decode(String.self, forKey: .workItemID),
                                       expectedRevision: v.decode(Int64.self, forKey: .expectedRevision), mode: v.decodeIfPresent(String.self, forKey: .mode),
                                       status: v.decodeIfPresent(String.self, forKey: .status), comment: v.decode(Bool.self, forKey: .comment))
    case .answerWorkItemClose:
      self = try .answerWorkItemClose(workspaceID: v.decode(String.self, forKey: .workspaceID), workItemID: v.decode(String.self, forKey: .workItemID),
                                      close: v.decode(Bool.self, forKey: .close))
    case .draftWork:
      self = try .draftWork(conversationID: v.decode(String.self, forKey: .conversationID), destination: v.decode(String.self, forKey: .destination),
                            text: v.decode(String.self, forKey: .text))
    case .createWork:
      self = try .createWork(conversationID: v.decode(String.self, forKey: .conversationID), workspaceID: v.decode(String.self, forKey: .workspaceID),
                             connectionID: v.decodeIfPresent(String.self, forKey: .connectionID), cloudID: v.decodeIfPresent(String.self, forKey: .cloudID),
                             project: v.decodeIfPresent(String.self, forKey: .project), issueTypeID: v.decodeIfPresent(String.self, forKey: .issueTypeID))
    case .changePullRequest:
      self = try .changePullRequest(target: v.decode(PullRequestTarget.self, forKey: .target), change: v.decode(PullRequestChange.self, forKey: .change))
    case .changeIssue:
      self = try .changeIssue(workspaceID: v.decode(String.self, forKey: .workspaceID), number: v.decode(Int64.self, forKey: .number),
                              change: v.decode(IssueChange.self, forKey: .change))
    case .chooseFlow:
      self = try .chooseFlow(v.decode(AccountFlow.self, forKey: .flow))
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var v = encoder.container(keyedBy: CodingKeys.self)
    switch self {
    case let .assistantMessage(conversationID, text, context):
      try v.encode(Kind.assistantMessage, forKey: .kind)
      try v.encode(conversationID, forKey: .conversationID)
      try v.encode(text, forKey: .text)
      try v.encode(context, forKey: .context)
    case let .startTask(workspaceID, prompt):
      try v.encode(Kind.startTask, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(prompt, forKey: .prompt)
    case let .startWorkItem(workspaceID, workItemID, expectedRevision, source, prompt):
      try v.encode(Kind.startWorkItem, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(workItemID, forKey: .workItemID)
      try v.encode(expectedRevision, forKey: .expectedRevision)
      try v.encode(source, forKey: .source)
      try v.encodeIfPresent(prompt, forKey: .prompt)
    case let .continueTask(workspaceID, taskID, expectedTaskVersion, text):
      try v.encode(Kind.continueTask, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(expectedTaskVersion, forKey: .expectedTaskVersion)
      try v.encode(text, forKey: .text)
    case let .startReview(target, commits):
      try v.encode(Kind.startReview, forKey: .kind)
      try v.encode(target, forKey: .target)
      try v.encode(commits, forKey: .commits)
    case let .stop(target):
      try v.encode(Kind.stop, forKey: .kind)
      try v.encode(target, forKey: .target)
    case let .steer(target, text):
      try v.encode(Kind.steer, forKey: .kind)
      try v.encode(target, forKey: .target)
      try v.encode(text, forKey: .text)
    case let .replyToDecision(decisionID, taskID, turnID, sourceDeadline, answer):
      try v.encode(Kind.replyToDecision, forKey: .kind)
      try v.encode(decisionID, forKey: .decisionID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(turnID, forKey: .turnID)
      try v.encode(sourceDeadline, forKey: .sourceDeadline)
      try v.encode(answer, forKey: .answer)
    case let .homeAction(card, option, text, findings):
      try v.encode(Kind.homeAction, forKey: .kind)
      try v.encode(card, forKey: .card)
      try v.encode(option, forKey: .option)
      try v.encodeIfPresent(text, forKey: .text)
      try v.encode(findings, forKey: .findings)
    case let .shareSignIn(publicKey, provider):
      try v.encode(Kind.shareSignIn, forKey: .kind)
      try v.encode(publicKey, forKey: .publicKey)
      try v.encode(provider, forKey: .provider)
    case let .openTask(workspaceID, taskID):
      try v.encode(Kind.openTask, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
    case let .queueTask(workspaceID, taskID, expectedTaskVersion, text):
      try v.encode(Kind.queueTask, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(expectedTaskVersion, forKey: .expectedTaskVersion)
      try v.encode(text, forKey: .text)
    case let .sendQueuedNow(workspaceID, taskID, queuedInputID, turnID):
      try v.encode(Kind.sendQueuedNow, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(queuedInputID, forKey: .queuedInputID)
      try v.encode(turnID, forKey: .turnID)
    case let .removeQueued(workspaceID, taskID, queuedInputID):
      try v.encode(Kind.removeQueued, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(taskID, forKey: .taskID)
      try v.encode(queuedInputID, forKey: .queuedInputID)
    case let .findingAction(target, reviewID, findingID, action, revision, version, text):
      try v.encode(Kind.findingAction, forKey: .kind)
      try v.encode(target, forKey: .target)
      try v.encode(reviewID, forKey: .reviewID)
      try v.encode(findingID, forKey: .findingID)
      try v.encode(action, forKey: .action)
      try v.encode(revision, forKey: .revision)
      try v.encode(version, forKey: .version)
      try v.encodeIfPresent(text, forKey: .text)
    case let .submitReview(target, reviewID, event, body):
      try v.encode(Kind.submitReview, forKey: .kind)
      try v.encode(target, forKey: .target)
      try v.encode(reviewID, forKey: .reviewID)
      try v.encode(event, forKey: .event)
      try v.encodeIfPresent(body, forKey: .body)
    case let .addRepository(repositoryID, fullName, confirm, createFork):
      try v.encode(Kind.addRepository, forKey: .kind)
      try v.encode(repositoryID, forKey: .repositoryID)
      try v.encode(fullName, forKey: .fullName)
      try v.encodeIfPresent(confirm, forKey: .confirm)
      try v.encode(createFork, forKey: .createFork)
    case let .removeRepository(workspaceID, repository):
      try v.encode(Kind.removeRepository, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(repository, forKey: .repository)
    case let .linkWorkItem(workspaceID, workItemID, expectedRevision, link, key, linked):
      try v.encode(Kind.linkWorkItem, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(workItemID, forKey: .workItemID)
      try v.encode(expectedRevision, forKey: .expectedRevision)
      try v.encode(link, forKey: .link)
      try v.encode(key, forKey: .key)
      try v.encode(linked, forKey: .linked)
    case let .setWorkItemCloseRule(workspaceID, workItemID, expectedRevision, mode, status, comment):
      try v.encode(Kind.setWorkItemCloseRule, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(workItemID, forKey: .workItemID)
      try v.encode(expectedRevision, forKey: .expectedRevision)
      try v.encodeIfPresent(mode, forKey: .mode)
      try v.encodeIfPresent(status, forKey: .status)
      try v.encode(comment, forKey: .comment)
    case let .answerWorkItemClose(workspaceID, workItemID, close):
      try v.encode(Kind.answerWorkItemClose, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(workItemID, forKey: .workItemID)
      try v.encode(close, forKey: .close)
    case let .draftWork(conversationID, destination, text):
      try v.encode(Kind.draftWork, forKey: .kind)
      try v.encode(conversationID, forKey: .conversationID)
      try v.encode(destination, forKey: .destination)
      try v.encode(text, forKey: .text)
    case let .createWork(conversationID, workspaceID, connectionID, cloudID, project, issueTypeID):
      try v.encode(Kind.createWork, forKey: .kind)
      try v.encode(conversationID, forKey: .conversationID)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encodeIfPresent(connectionID, forKey: .connectionID)
      try v.encodeIfPresent(cloudID, forKey: .cloudID)
      try v.encodeIfPresent(project, forKey: .project)
      try v.encodeIfPresent(issueTypeID, forKey: .issueTypeID)
    case let .changePullRequest(target, change):
      try v.encode(Kind.changePullRequest, forKey: .kind)
      try v.encode(target, forKey: .target)
      try v.encode(change, forKey: .change)
    case let .changeIssue(workspaceID, number, change):
      try v.encode(Kind.changeIssue, forKey: .kind)
      try v.encode(workspaceID, forKey: .workspaceID)
      try v.encode(number, forKey: .number)
      try v.encode(change, forKey: .change)
    case let .chooseFlow(flow):
      try v.encode(Kind.chooseFlow, forKey: .kind)
      try v.encode(flow, forKey: .flow)
    }
  }

  public var maximumLifetime: TimeInterval {
    switch self {
    // A Home answer waits on the phone while its Mac sleeps; the Mac still refuses one its card no longer offers.
    // A choice of flow waits on the phone while its Mac sleeps, as the server may be down; the newest still wins when it arrives.
    case .assistantMessage, .startTask, .homeAction, .chooseFlow: 24 * 60 * 60
    case .startWorkItem, .continueTask, .startReview, .stop, .steer, .replyToDecision, .shareSignIn, .queueTask, .sendQueuedNow, .removeQueued, .findingAction,
         .submitReview, .addRepository, .removeRepository, .linkWorkItem, .setWorkItemCloseRule, .answerWorkItemClose, .draftWork, .createWork: 5 * 60
    // Opening a task is only worth it while the user is still looking at it.
    case .openTask: 60
    case .changePullRequest, .changeIssue: 2 * 60
    }
  }

  /// Made now or not at all: these go by the Wi-Fi link or the server only, never through iCloud, so a sleeping Mac never makes one
  /// hours later.
  public var isLiveOnly: Bool {
    switch self {
    case .changePullRequest, .changeIssue: true
    default: false
    }
  }

  fileprivate func validate(expiresAt: Date) throws {
    switch self {
    case let .assistantMessage(conversationID, text, context):
      try validateID(conversationID, field: "conversationID")
      try validateText(text, field: "text")
      try context.validate()
    case let .startTask(workspaceID, prompt):
      try validateID(workspaceID, field: "workspaceID")
      try validateText(prompt, field: "prompt")
    case let .startWorkItem(workspaceID, workItemID, expectedRevision, source, prompt):
      try validateID(workspaceID, field: "workspaceID")
      if let prompt {
        try validateText(prompt, field: "prompt")
      }
      try validateID(workItemID, field: "workItemID")
      guard expectedRevision >= 0 else { throw RequestError.invalidField("expectedRevision") }
      try source.validate()
    case let .continueTask(workspaceID, taskID, expectedTaskVersion, text):
      try validateID(workspaceID, field: "workspaceID")
      guard let id = UUID(uuidString: taskID), id.uuidString.caseInsensitiveCompare(taskID) == .orderedSame else { throw RequestError.invalidField("taskID") }
      guard expectedTaskVersion >= 0 else { throw RequestError.invalidField("expectedTaskVersion") }
      try validateText(text, field: "text")
    case let .startReview(target, commits):
      try target.validate()
      guard commits.count <= 250, Set(commits).count == commits.count,
            commits.allSatisfy({ $0.range(of: "^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$", options: .regularExpression) != nil }) else { throw RequestError.invalidField("commits") }
    case let .stop(target):
      try target.validate()
    case let .openTask(workspaceID, taskID):
      try validateID(workspaceID, field: "workspaceID")
      try validateUUID(taskID, field: "taskID")
    case let .queueTask(workspaceID, taskID, expectedTaskVersion, text):
      try validateID(workspaceID, field: "workspaceID")
      try validateUUID(taskID, field: "taskID")
      guard expectedTaskVersion >= 0 else { throw RequestError.invalidField("expectedTaskVersion") }
      try validateText(text, field: "text")
    case let .sendQueuedNow(workspaceID, taskID, queuedInputID, turnID):
      try validateID(workspaceID, field: "workspaceID")
      try validateUUID(taskID, field: "taskID")
      try validateUUID(queuedInputID, field: "queuedInputID")
      try validateUUID(turnID, field: "turnID")
    case let .removeQueued(workspaceID, taskID, queuedInputID):
      try validateID(workspaceID, field: "workspaceID")
      try validateUUID(taskID, field: "taskID")
      try validateUUID(queuedInputID, field: "queuedInputID")
    case let .steer(target, text):
      try target.validate()
      try validateText(text, field: "text")
    case let .replyToDecision(decisionID, taskID, turnID, sourceDeadline, answer):
      try validateID(decisionID, field: "decisionID")
      try validateID(taskID, field: "taskID")
      try validateID(turnID, field: "turnID")
      try answer.validate()
      guard (0 ... 253_402_300_799_999).contains(sourceDeadline),
            try requestMilliseconds(expiresAt) <= sourceDeadline
      else {
        throw RequestError.invalidExpiry
      }
    case let .homeAction(card, option, text, findings):
      try validateID(card, field: "card")
      guard option.range(of: "^[A-Za-z0-9_.:-]{1,64}$", options: .regularExpression) != nil else { throw RequestError.invalidField("option") }
      guard findings.count <= 10, findings.allSatisfy({ $0.range(of: "^[A-Za-z0-9_.:-]{1,64}$", options: .regularExpression) != nil })
      else { throw RequestError.invalidField("findings") }
      if let text {
        try validateText(text, field: "text")
      }
    case let .findingAction(target, reviewID, findingID, action, revision, version, text):
      try target.validate()
      try validateID(reviewID, field: "reviewID")
      try validateID(findingID, field: "findingID")
      guard Self.findingActions.contains(action) else { throw RequestError.invalidField("action") }
      guard (0 ... Int64(Int32.max)).contains(revision) else { throw RequestError.invalidField("revision") }
      guard version >= 0 else { throw RequestError.invalidField("version") }
      // Only a question carries words.
      guard (text != nil) == (action == "ask") else { throw RequestError.invalidField("text") }
      if let text {
        try validateText(text, field: "text")
      }
    case let .submitReview(target, reviewID, event, body):
      try target.validate()
      try validateID(reviewID, field: "reviewID")
      guard ["COMMENT", "APPROVE", "REQUEST_CHANGES"].contains(event) else { throw RequestError.invalidField("event") }
      if let body {
        try validateText(body, field: "body")
      }
    case let .shareSignIn(publicKey, provider):
      guard publicKey.utf8.count <= 256, let der = Data(base64Encoded: publicKey),
            (try? P256.KeyAgreement.PublicKey(derRepresentation: der)) != nil else { throw RequestError.invalidField("publicKey") }
      guard ["GITHUB", "GITLAB", "JIRA"].contains(provider) else { throw RequestError.invalidField("provider") }
    case let .addRepository(repositoryID, fullName, confirm, _):
      guard repositoryID > 0 else { throw RequestError.invalidField("repositoryID") }
      try validateID(fullName, field: "fullName")
      guard fullName.split(separator: "/", omittingEmptySubsequences: false).count == 2, !fullName.hasPrefix("/"), !fullName.hasSuffix("/")
      else { throw RequestError.invalidField("fullName") }
      if let confirm {
        try validateID(confirm, field: "confirm")
      }
    case let .removeRepository(workspaceID, repository):
      try validateID(workspaceID, field: "workspaceID")
      try validateID(repository, field: "repository")
    case let .linkWorkItem(workspaceID, workItemID, expectedRevision, link, key, _):
      try validateID(workspaceID, field: "workspaceID")
      try validateID(workItemID, field: "workItemID")
      guard expectedRevision >= 0 else { throw RequestError.invalidField("expectedRevision") }
      guard ["PULL_REQUEST", "TASK"].contains(link) else { throw RequestError.invalidField("link") }
      try validateID(key, field: "key")
    case let .setWorkItemCloseRule(workspaceID, workItemID, expectedRevision, mode, status, _):
      try validateID(workspaceID, field: "workspaceID")
      try validateID(workItemID, field: "workItemID")
      guard expectedRevision >= 0 else { throw RequestError.invalidField("expectedRevision") }
      guard mode.map({ ["ASK", "AUTO"].contains($0) }) ?? true else { throw RequestError.invalidField("mode") }
      if let status {
        guard !status.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, status.utf8.count <= 256,
              !status.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw RequestError.invalidField("status") }
      }
    case let .answerWorkItemClose(workspaceID, workItemID, _):
      try validateID(workspaceID, field: "workspaceID")
      try validateID(workItemID, field: "workItemID")
    case let .draftWork(conversationID, destination, text):
      try validateUUID(conversationID, field: "conversationID")
      guard ["LOCAL", "ISSUE", "JIRA"].contains(destination) else { throw RequestError.invalidField("destination") }
      try validateText(text, field: "text")
      // The Mac's model takes up to 8,000 characters a message.
      guard text.utf8.count <= 8000 else { throw RequestError.invalidField("text") }
    case let .createWork(conversationID, workspaceID, connectionID, cloudID, project, issueTypeID):
      try validateUUID(conversationID, field: "conversationID")
      try validateID(workspaceID, field: "workspaceID")
      let jira = [connectionID, cloudID, project, issueTypeID]
      guard jira.allSatisfy({ $0 == nil }) || jira.allSatisfy({ $0 != nil }) else { throw RequestError.invalidField("project") }
      for (value, field) in [(connectionID, "connectionID"), (cloudID, "cloudID"), (issueTypeID, "issueTypeID")] {
        if let value {
          try validateID(value, field: field)
        }
      }
      if let project {
        guard (1 ... 32).contains(project.utf8.count), project.first?.isUppercase == true,
              project.utf8.allSatisfy({ (65 ... 90).contains($0) || (48 ... 57).contains($0) || $0 == UInt8(ascii: "_") }) else { throw RequestError.invalidField("project") }
      }
    case let .changePullRequest(target, change):
      try target.validate()
      try change.validate()
    case let .changeIssue(workspaceID, number, change):
      try validateID(workspaceID, field: "workspaceID")
      guard (1 ... Int64(Int32.max)).contains(number) else { throw RequestError.invalidField("number") }
      try change.validate()
    case let .chooseFlow(flow):
      guard flow.chosenAt > 0, Double(flow.chosenAt) <= expiresAt.timeIntervalSince1970 * 1000 else { throw RequestError.invalidField("flow") }
    }
  }
}

public struct RemoteRequest: Codable, Equatable, Sendable {
  public static let currentVersion = 1
  public static let maximumTextBytes = 32 * 1024
  public static let maximumRecordBytes = 64 * 1024

  public let version: Int
  public let requestID: UUID
  public let phoneID: UUID
  public let destinationMacID: UUID
  public let accountScope: String
  public let createdAt: Date
  public let expiresAt: Date
  public let operation: RemoteOperation

  public init(
    version: Int = currentVersion, requestID: UUID, phoneID: UUID, destinationMacID: UUID,
    accountScope: String, createdAt: Date, expiresAt: Date, operation: RemoteOperation
  ) throws {
    try self.init(version: version, requestID: requestID, phoneID: phoneID, destinationMacID: destinationMacID,
                  accountScope: accountScope, createdMilliseconds: requestMilliseconds(createdAt, rounding: .down),
                  expiryMilliseconds: requestMilliseconds(expiresAt, rounding: .down), operation: operation)
  }

  private init(version: Int, requestID: UUID, phoneID: UUID, destinationMacID: UUID, accountScope: String,
               createdMilliseconds: Int64, expiryMilliseconds: Int64, operation: RemoteOperation) throws
  {
    guard version == Self.currentVersion else { throw RequestError.unsupportedVersion }
    guard accountScope.count == 64, accountScope.allSatisfy({ "0123456789abcdef".contains($0) }) else { throw RequestError.invalidField("accountScope") }
    let createdAt = try requestDate(createdMilliseconds)
    let expiresAt = try requestDate(expiryMilliseconds)
    guard expiryMilliseconds > createdMilliseconds, expiryMilliseconds - createdMilliseconds <= Int64(operation.maximumLifetime * 1000)
    else { throw RequestError.invalidExpiry }
    try operation.validate(expiresAt: expiresAt)
    self.version = version
    self.requestID = requestID
    self.phoneID = phoneID
    self.destinationMacID = destinationMacID
    self.accountScope = accountScope
    self.createdAt = createdAt
    self.expiresAt = expiresAt
    self.operation = operation
    _ = try encoded()
  }

  private enum CodingKeys: String, CodingKey {
    case version, requestID, phoneID, destinationMacID, accountScope, createdAt, expiresAt, operation
  }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(
      version: values.decode(Int.self, forKey: .version),
      requestID: values.decode(UUID.self, forKey: .requestID),
      phoneID: values.decode(UUID.self, forKey: .phoneID),
      destinationMacID: values.decode(UUID.self, forKey: .destinationMacID),
      accountScope: values.decode(String.self, forKey: .accountScope),
      createdMilliseconds: values.decode(Int64.self, forKey: .createdAt),
      expiryMilliseconds: values.decode(Int64.self, forKey: .expiresAt),
      operation: values.decode(RemoteOperation.self, forKey: .operation)
    )
  }

  public func encode(to encoder: any Encoder) throws {
    var values = encoder.container(keyedBy: CodingKeys.self)
    try values.encode(version, forKey: .version)
    try values.encode(requestID, forKey: .requestID)
    try values.encode(phoneID, forKey: .phoneID)
    try values.encode(destinationMacID, forKey: .destinationMacID)
    try values.encode(accountScope, forKey: .accountScope)
    try values.encode(requestMilliseconds(createdAt), forKey: .createdAt)
    try values.encode(requestMilliseconds(expiresAt), forKey: .expiresAt)
    try values.encode(operation, forKey: .operation)
  }

  /// Use this wire boundary before accepting CloudKit data; timestamps are Unix milliseconds.
  public static func decode(_ data: Data) throws -> Self {
    guard data.count <= maximumRecordBytes else { throw RequestError.oversizedRecord }
    let value = try JSONDecoder().decode(Self.self, from: data)
    guard try value.encoded() == data else { throw RequestError.invalidField("record") }
    return value
  }

  public func encoded() throws -> Data {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
    let data = try encoder.encode(self)
    guard data.count <= Self.maximumRecordBytes else { throw RequestError.oversizedRecord }
    return data
  }

  /// Check before first admission only. Accepted work continues after expiry; this does not verify a pairing grant.
  public func checkAdmission(accountScope: String, destinationMacID: UUID, now: Date) throws {
    guard self.accountScope == accountScope else { throw RequestError.wrongAccount }
    guard self.destinationMacID == destinationMacID else { throw RequestError.wrongMac }
    guard now.timeIntervalSince1970.isFinite, now.timeIntervalSince(createdAt) >= -30 else { throw RequestError.notYetValid }
    guard now < expiresAt else { throw RequestError.expired }
  }

  /// Before first admitting an Assistant PR action, also check the backend's grant, user intent, and current revision.
  /// An Assistant message's longer delivery window cannot extend its permission to act on a phone preview.
  public func checkPullRequestWriteContext(target: PullRequestTarget, now: Date) throws {
    guard now.timeIntervalSince1970.isFinite, now.timeIntervalSince(createdAt) >= -30 else { throw RequestError.notYetValid }
    let deadline = min(expiresAt, createdAt.addingTimeInterval(5 * 60))
    guard now < deadline else { throw RequestError.expired }
    guard case let .assistantMessage(_, _, context) = operation else { throw RequestError.invalidField("operation") }
    guard context.observedPullRequests.contains(target) else { throw RequestError.invalidField("target") }
  }
}

private func validateID(_ value: String, field: String) throws {
  guard !value.isEmpty, value.utf8.count <= 256,
        !value.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains)
  else { throw RequestError.invalidField(field) }
}

private func validateUUID(_ value: String, field: String) throws {
  guard let id = UUID(uuidString: value), id.uuidString.caseInsensitiveCompare(value) == .orderedSame else { throw RequestError.invalidField(field) }
}

private func validateText(_ value: String, field: String) throws {
  guard !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
        value.utf8.count <= RemoteRequest.maximumTextBytes
  else { throw RequestError.invalidField(field) }
}

private func requestMilliseconds(_ date: Date, rounding: FloatingPointRoundingRule = .toNearestOrAwayFromZero) throws -> Int64 {
  let value = (date.timeIntervalSince1970 * 1000).rounded(rounding)
  guard value.isFinite, value >= 0, value <= 253_402_300_799_999 else { throw RequestError.invalidExpiry }
  return Int64(value)
}

private func requestDate(_ milliseconds: Int64) throws -> Date {
  guard milliseconds >= 0, milliseconds <= 253_402_300_799_999 else { throw RequestError.invalidExpiry }
  return Date(timeIntervalSince1970: Double(milliseconds) / 1000)
}
