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
import ShiftingSync
import Testing

private let requestID = UUID(uuidString: "11111111-1111-4111-8111-111111111111")!
private let phoneID = UUID(uuidString: "22222222-2222-4222-8222-222222222222")!
private let macID = UUID(uuidString: "33333333-3333-4333-8333-333333333333")!
private let createdAt = Date(timeIntervalSince1970: 1_800_000_000)

private func request(
  _ operation: RemoteOperation = .assistantMessage(conversationID: "conversation", text: "Check the current task."),
  lifetime: TimeInterval? = nil
) throws -> RemoteRequest {
  try RemoteRequest(
    requestID: requestID, phoneID: phoneID, destinationMacID: macID,
    accountScope: String(repeating: "a", count: 64), createdAt: createdAt,
    expiresAt: createdAt.addingTimeInterval(lifetime ?? operation.maximumLifetime), operation: operation
  )
}

private func fixture(replacing old: String = "", with new: String = "") throws -> Data {
  let url = try #require(Bundle.module.url(forResource: "assistant-message", withExtension: "json", subdirectory: "Fixtures"))
  let text = try String(contentsOf: url, encoding: .utf8)
  return Data((old.isEmpty ? text : text.replacingOccurrences(of: old, with: new)).utf8)
}

@Test func fixtureRoundTripsWithStableIdentityAndUnixMilliseconds() throws {
  let decoded = try RemoteRequest.decode(fixture())
  #expect(decoded.requestID == requestID)
  #expect(decoded.phoneID == phoneID)
  #expect(decoded.destinationMacID == macID)
  #expect(decoded.createdAt == createdAt)
  #expect(decoded.expiresAt.timeIntervalSince(decoded.createdAt) == 86400)
  #expect(try RemoteRequest.decode(decoded.encoded()) == decoded)
}

@Test func malformedRecordsFailAtDecodeBoundary() throws {
  #expect(throws: (any Error).self) { try RemoteRequest.decode(Data("{".utf8)) }
  #expect(throws: (any Error).self) {
    try RemoteRequest.decode(fixture(replacing: phoneID.uuidString, with: "not-a-device-id"))
  }
  #expect(throws: (any Error).self) {
    try RemoteRequest.decode(fixture(replacing: "assistantMessage", with: "runShell"))
  }
  #expect(throws: (any Error).self) {
    try RemoteRequest.decode(fixture(replacing: "conversationID", with: "url"))
  }
}

@Test func decodingCannotBypassVersionOrFieldValidation() throws {
  #expect(throws: RequestError.unsupportedVersion) {
    try RemoteRequest.decode(fixture(replacing: "\"version\":1", with: "\"version\":2"))
  }
  #expect(throws: RequestError.unsupportedVersion) {
    try JSONDecoder().decode(RemoteRequest.self, from: fixture(replacing: "\"version\":1", with: "\"version\":2"))
  }
  #expect(throws: RequestError.invalidField("accountScope")) {
    try RemoteRequest.decode(fixture(replacing: String(repeating: "a", count: 64), with: " "))
  }
  #expect(throws: RequestError.invalidField("text")) {
    try RemoteRequest.decode(fixture(replacing: "Summarize the current task.", with: " "))
  }
}

@Test func userInputUsesUTF8ByteBoundsWithoutTruncation() throws {
  let exact = String(repeating: "🙂", count: RemoteRequest.maximumTextBytes / 4)
  let accepted = try request(.assistantMessage(conversationID: "conversation", text: exact))
  #expect(accepted.operation == .assistantMessage(conversationID: "conversation", text: exact))
  #expect(throws: RequestError.invalidField("text")) {
    try request(.assistantMessage(conversationID: "conversation", text: exact + "a"))
  }
  #expect(throws: RequestError.oversizedRecord) {
    try request(.assistantMessage(conversationID: "conversation", text: String(repeating: "\u{1}", count: 20000)))
  }
  #expect(throws: RequestError.oversizedRecord) {
    try RemoteRequest.decode(Data(repeating: 32, count: RemoteRequest.maximumRecordBytes + 1))
  }
}

@Test func admissionKeepsExistingWorkOnItsOriginalMacAndAccount() throws {
  let value = try request()
  try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: macID, now: createdAt)
  #expect(throws: RequestError.wrongMac) {
    try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: UUID(), now: createdAt)
  }
  #expect(throws: RequestError.wrongAccount) {
    try value.checkAdmission(accountScope: "another-account", destinationMacID: macID, now: createdAt)
  }
  #expect(value.destinationMacID == macID)
}

@Test func admissionRejectsExpiredAndFutureRequestsWithoutPreventingReceiptDecoding() throws {
  let value = try request()
  #expect(throws: RequestError.expired) {
    try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: macID, now: value.expiresAt)
  }
  #expect(throws: RequestError.notYetValid) {
    try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: macID, now: createdAt.addingTimeInterval(-30.001))
  }
  try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: macID, now: createdAt.addingTimeInterval(-30))
  #expect(try RemoteRequest.decode(value.encoded()) == value)
}

@Test func lifetimesAreBoundedByOperationPolicy() throws {
  let operations: [RemoteOperation] = [
    .assistantMessage(conversationID: "conversation", text: "Hello"),
    .startTask(workspaceID: "workspace", prompt: "Fix the test"),
    .continueTask(workspaceID: "workspace", taskID: requestID.uuidString, expectedTaskVersion: 7, text: "Add a regression test"),
    .startReview(target: PullRequestTarget(
      workspaceID: "workspace", hostingAccountID: "hosting-account", number: 42,
      expectedHead: String(repeating: "c", count: 40)
    ), commits: []),
    .stop(target: .task(taskID: "task", turnID: "turn")),
    .steer(target: .assistantReply(conversationID: "conversation", replyID: "reply"), text: "Use the smaller change"),
  ]
  for operation in operations {
    _ = try request(operation)
    #expect(throws: RequestError.invalidExpiry) { try request(operation, lifetime: operation.maximumLifetime + 1) }
    #expect(throws: RequestError.invalidExpiry) { try request(operation, lifetime: 0) }
  }
  #expect(throws: RequestError.invalidExpiry) {
    try RemoteRequest.decode(fixture(replacing: "1800086400000", with: "1800086401000"))
  }
}

@Test func taskFollowUpPreservesExactIdentityVersionAndTextOnTheWire() throws {
  let operation = RemoteOperation.continueTask(workspaceID: "workspace", taskID: requestID.uuidString, expectedTaskVersion: 9_007_199_254_740_993, text: "Keep the current approach")
  let value = try request(operation)
  #expect(value.operation.maximumLifetime == 300)
  #expect(try RemoteRequest.decode(value.encoded()) == value)
  let wire = try String(decoding: value.encoded(), as: UTF8.self)
  #expect(wire.contains("\"expectedTaskVersion\":9007199254740993"))
  #expect(wire.contains("\"kind\":\"continueTask\""))
  for replacement in ["-1", "1.5", "true", "null", "9223372036854775808"] {
    #expect(throws: (any Error).self) {
      try RemoteRequest.decode(Data(wire.replacingOccurrences(of: "9007199254740993", with: replacement).utf8))
    }
  }
  #expect(throws: (any Error).self) {
    try RemoteRequest.decode(Data(wire.replacingOccurrences(of: "\"expectedTaskVersion\":9007199254740993", with: "\"expectedTaskVersion\":1,\"expectedTaskVersion\":2").utf8))
  }
  #expect(throws: RequestError.invalidField("taskID")) { try request(.continueTask(workspaceID: "workspace", taskID: "task", expectedTaskVersion: 0, text: "Continue")) }
  #expect(throws: RequestError.invalidField("expectedTaskVersion")) { try request(.continueTask(workspaceID: "workspace", taskID: requestID.uuidString, expectedTaskVersion: -1, text: "Continue")) }
  #expect(throws: RequestError.invalidField("text")) { try request(.continueTask(workspaceID: "workspace", taskID: requestID.uuidString, expectedTaskVersion: 0, text: " ")) }
}

@Test func decisionRepliesCannotExtendTheSourceDeadline() throws {
  let operation = RemoteOperation.replyToDecision(
    decisionID: "decision", taskID: "task", turnID: "turn",
    sourceDeadline: Int64(createdAt.addingTimeInterval(60).timeIntervalSince1970 * 1000), answer: .approval(decision: .allowOnce)
  )
  let accepted = try request(operation, lifetime: 60)
  #expect(try RemoteRequest.decode(accepted.encoded()) == accepted)
  #expect(throws: RequestError.invalidExpiry) { try request(operation, lifetime: 61) }
  #expect(throws: RequestError.invalidExpiry) { try request(operation, lifetime: 301) }
}

@Test func pullRequestTargetsRequirePhoneVisibleHeadAndCompleteTarget() throws {
  let target = PullRequestTarget(
    workspaceID: "workspace", hostingAccountID: "hosting-account", number: 42,
    expectedHead: String(repeating: "c", count: 40)
  )
  let value = try request(.startReview(target: target, commits: []))
  #expect(value.operation.maximumLifetime == 300)
  #expect(try RemoteRequest.decode(value.encoded()) == value)
  let json = try String(decoding: value.encoded(), as: UTF8.self)
  #expect(throws: (any Error).self) {
    try RemoteRequest.decode(Data(json.replacingOccurrences(of: "expectedHead", with: "unknown").utf8))
  }
  #expect(throws: RequestError.invalidField("expectedHead")) {
    try RemoteRequest.decode(Data(json.replacingOccurrences(of: target.expectedHead, with: "head").utf8))
  }
  #expect(throws: RequestError.invalidField("number")) {
    try request(.startReview(target: PullRequestTarget(workspaceID: "workspace", hostingAccountID: "hosting-account",
                                                       number: Int64(Int32.max) + 1, expectedHead: target.expectedHead), commits: []))
  }
  let range = [String(repeating: "a", count: 40), String(repeating: "b", count: 40)]
  let ranged = try request(.startReview(target: target, commits: range))
  #expect(try RemoteRequest.decode(ranged.encoded()).operation == .startReview(target: target, commits: range))
  for commits in [[range[0], range[0]], ["main"], Array(repeating: range[0], count: 251)] {
    #expect(throws: RequestError.invalidField("commits")) { try request(.startReview(target: target, commits: commits)) }
  }
  let tap = try request(.homeAction(card: "decision:0b7e9a52-6d4c-4b8e-9a51-2f0c6e1d3a77", option: "allowOnce"))
  #expect(try RemoteRequest.decode(tap.encoded()).operation == .homeAction(card: "decision:0b7e9a52-6d4c-4b8e-9a51-2f0c6e1d3a77", option: "allowOnce"))
  #expect(try String(decoding: JSONEncoder().encode(tap.operation), as: UTF8.self).contains("\"findings\":[]"))
  // A request a phone saved before findings existed, with the Undo flag it then carried, still reads.
  let saved = Data(#"{"kind":"homeAction","card":"pick:pr:owner/repo#41","option":"tomorrow","undo":false}"#.utf8)
  #expect(try JSONDecoder().decode(RemoteOperation.self, from: saved) == .homeAction(card: "pick:pr:owner/repo#41", option: "tomorrow"))
  #expect(tap.operation.maximumLifetime == 86400)
  let reply = try request(.homeAction(card: "notice:replies-1", option: "post", text: "Yes, I'll read it from storage.retry.max."))
  #expect(try RemoteRequest.decode(reply.encoded()).operation == .homeAction(card: "notice:replies-1", option: "post", text: "Yes, I'll read it from storage.retry.max."))
  #expect(try RemoteRequest.decode(request(.homeAction(card: "result:review", option: "postFindings", findings: ["F-1", "F-3"])).encoded()).operation
    == .homeAction(card: "result:review", option: "postFindings", findings: ["F-1", "F-3"]))
  #expect(throws: RequestError.invalidField("findings")) { try request(.homeAction(card: "result:review", option: "postFindings", findings: ["F 1"])) }
  #expect(throws: RequestError.invalidField("card")) { try request(.homeAction(card: "two words", option: "done")) }
  #expect(throws: RequestError.invalidField("option")) { try request(.homeAction(card: "pick:1", option: "do it")) }
  #expect(throws: RequestError.invalidField("text")) { try request(.homeAction(card: "pick:1", option: "answer", text: " ")) }
  let key = P256.KeyAgreement.PrivateKey().publicKey.derRepresentation.base64EncodedString()
  let share = try request(.shareSignIn(publicKey: key, provider: "GITLAB"))
  #expect(try RemoteRequest.decode(share.encoded()).operation == .shareSignIn(publicKey: key, provider: "GITLAB"))
  #expect(share.operation.maximumLifetime == 300)
  #expect(throws: RequestError.invalidField("publicKey")) { try request(.shareSignIn(publicKey: "bm90IGEga2V5", provider: "GITHUB")) }
  #expect(throws: RequestError.invalidField("provider")) { try request(.shareSignIn(publicKey: key, provider: "BITBUCKET")) }
  #expect(try request(.shareSignIn(publicKey: key, provider: "JIRA")).operation == .shareSignIn(publicKey: key, provider: "JIRA"))
  // A choice of flow waits a day for a sleeping Mac, and was made before it was sent.
  let flow = try request(.chooseFlow(AccountFlow(server: true, chosenAt: 1_800_000_000_000)))
  #expect(try RemoteRequest.decode(flow.encoded()).operation == .chooseFlow(AccountFlow(server: true, chosenAt: 1_800_000_000_000)))
  #expect(flow.operation.maximumLifetime == 24 * 60 * 60)
  #expect(!flow.operation.isLiveOnly)
  #expect(throws: RequestError.invalidField("flow")) { try request(.chooseFlow(AccountFlow(server: false, chosenAt: 0))) }
  let open = try request(.openTask(workspaceID: "workspace", taskID: "0B4E4D7C-0D5C-4C5E-9D0A-3B1A2F6E7D81"))
  #expect(try RemoteRequest.decode(open.encoded()).operation == .openTask(workspaceID: "workspace", taskID: "0B4E4D7C-0D5C-4C5E-9D0A-3B1A2F6E7D81"))
  #expect(open.operation.maximumLifetime == 60)
  #expect(throws: RequestError.invalidField("taskID")) { try request(.openTask(workspaceID: "workspace", taskID: "task")) }
  let task = "0B4E4D7C-0D5C-4C5E-9D0A-3B1A2F6E7D81"
  let input = "6F1C2A3B-4D5E-4F60-8A7B-9C0D1E2F3A4B"
  for operation in [RemoteOperation.queueTask(workspaceID: "workspace", taskID: task, expectedTaskVersion: 3, text: "Also report the cache hit rate."),
                    .sendQueuedNow(workspaceID: "workspace", taskID: task, queuedInputID: input, turnID: "7A2D3B4C-5E6F-4A71-8B8C-9D0E1F2A3B4C"),
                    .removeQueued(workspaceID: "workspace", taskID: task, queuedInputID: input)]
  {
    #expect(try RemoteRequest.decode(request(operation).encoded()).operation == operation)
  }
  #expect(throws: RequestError.invalidField("queuedInputID")) { try request(.removeQueued(workspaceID: "workspace", taskID: task, queuedInputID: "next")) }
  #expect(throws: RequestError.invalidField("workspaceID")) {
    try request(.startTask(workspaceID: "", prompt: "Fix the test"))
  }
  #expect(throws: RequestError.invalidField("turnID")) {
    try request(.stop(target: .task(taskID: "task", turnID: "")))
  }
}

/// A task host's repositories: one added by its GitHub ID and full name, with the name typed back when it isn't public, and one
/// removed by its workspace and name.
@Test func repositoriesAreAddedByIDAndNameAndRemovedByWorkspace() throws {
  for operation in [RemoteOperation.addRepository(repositoryID: 7, fullName: "owner/site-notes", confirm: "owner/site-notes", createFork: false),
                    .addRepository(repositoryID: 8, fullName: "example-org/site-docs", confirm: nil, createFork: true),
                    .removeRepository(workspaceID: "workspace", repository: "owner/site-notes")]
  {
    #expect(try RemoteRequest.decode(request(operation).encoded()).operation == operation)
    #expect(operation.maximumLifetime == 300)
  }
  #expect(throws: RequestError.invalidField("fullName")) { try request(.addRepository(repositoryID: 7, fullName: "site-notes", confirm: nil, createFork: false)) }
  #expect(throws: RequestError.invalidField("repositoryID")) {
    try request(.addRepository(repositoryID: 0, fullName: "owner/site-notes", confirm: nil, createFork: false))
  }
}

/// A work item's links, close rule and close answer name the item and, where it changes, the revision the page showed.
@Test func workItemChangesCarryTheRevisionShownAndRoundTrip() throws {
  for operation in [RemoteOperation.linkWorkItem(workspaceID: "workspace", workItemID: "work", expectedRevision: 3, link: "PULL_REQUEST", key: "other/templates#18", linked: true),
                    .linkWorkItem(workspaceID: "workspace", workItemID: "work", expectedRevision: 3, link: "TASK", key: "task", linked: false),
                    .setWorkItemCloseRule(workspaceID: "workspace", workItemID: "work", expectedRevision: 4, mode: "ASK", status: "In Review", comment: true),
                    .setWorkItemCloseRule(workspaceID: "workspace", workItemID: "work", expectedRevision: 4, mode: nil, status: nil, comment: false),
                    .answerWorkItemClose(workspaceID: "workspace", workItemID: "work", close: true),
                    .draftWork(conversationID: "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", destination: "JIRA", text: "Spanish copy for the refund emails"),
                    .createWork(conversationID: "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", workspaceID: "workspace", connectionID: nil, cloudID: nil, project: nil,
                                issueTypeID: nil),
                    .createWork(conversationID: "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", workspaceID: "workspace", connectionID: "connection", cloudID: "cloud",
                                project: "SHOP", issueTypeID: "10001")]
  {
    #expect(try RemoteRequest.decode(request(operation).encoded()).operation == operation)
    #expect(operation.maximumLifetime == 300)
  }
  let rule = try JSONSerialization.jsonObject(with: JSONEncoder().encode(RemoteOperation.setWorkItemCloseRule(workspaceID: "workspace", workItemID: "work",
                                                                                                              expectedRevision: 4, mode: nil, status: nil, comment: false))) as? [String: Any]
  #expect(rule?.keys.sorted() == ["comment", "expectedRevision", "kind", "workItemID", "workspaceID"])
  #expect(throws: RequestError.invalidField("link")) {
    try request(.linkWorkItem(workspaceID: "workspace", workItemID: "work", expectedRevision: 3, link: "ISSUE", key: "owner/app#1", linked: true))
  }
  #expect(throws: RequestError.invalidField("project")) {
    try request(.createWork(conversationID: "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", workspaceID: "workspace", connectionID: "connection", cloudID: "cloud",
                            project: nil, issueTypeID: "10001"))
  }
  #expect(throws: RequestError.invalidField("destination")) {
    try request(.draftWork(conversationID: "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", destination: "EPIC", text: "Work"))
  }
  #expect(throws: RequestError.invalidField("mode")) {
    try request(.setWorkItemCloseRule(workspaceID: "workspace", workItemID: "work", expectedRevision: 4, mode: "OFF", status: nil, comment: true))
  }
}

/// A pull request or issue change carries what the phone would send GitHub itself, lives two minutes, and never waits in iCloud.
@Test func hostingChangesRoundTripAndGoLiveOnly() throws {
  let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "hosting-account", number: 41, expectedHead: String(repeating: "c", count: 40))
  let changes: [PullRequestChange] = [.review(event: "APPROVE", body: ""), .review(event: "REQUEST_CHANGES", body: "Keep the old name."), .merge, .close,
                                      .deleteBranch, .rerun(job: 77), .updateBranch(rebase: true), .resolve(thread: "PRRT_kwDOA1", resolved: false),
                                      .comment(body: "Looks good."), .reply(thread: "PRRT_kwDOA1", body: "Done."), .viewed(path: "src/app.ts", viewed: true),
                                      .react(subject: "IC_kwDOA2", content: "HEART", add: true)]
  let operations = changes.map { RemoteOperation.changePullRequest(target: target, change: $0) }
    + [.changeIssue(workspaceID: "workspace", number: 160, change: .comment(body: "Fixed in #41.")),
       .changeIssue(workspaceID: "workspace", number: 160, change: .state(close: "not_planned")),
       .changeIssue(workspaceID: "workspace", number: 160, change: .state(close: nil))]
  for operation in operations {
    #expect(try RemoteRequest.decode(request(operation).encoded()).operation == operation)
    #expect(operation.maximumLifetime == 120)
    #expect(operation.isLiveOnly)
  }
  #expect(!RemoteOperation.startTask(workspaceID: "workspace", prompt: "Fix it").isLiveOnly)
  let reopen = try JSONSerialization.jsonObject(with: JSONEncoder().encode(IssueChange.state(close: nil))) as? [String: Any]
  #expect(reopen?.keys.sorted() == ["kind"])
  #expect(throws: RequestError.invalidField("event")) { try request(.changePullRequest(target: target, change: .review(event: "DISMISS", body: "No"))) }
  #expect(throws: RequestError.invalidField("body")) { try request(.changePullRequest(target: target, change: .review(event: "COMMENT", body: " "))) }
  #expect(throws: RequestError.invalidField("content")) {
    try request(.changePullRequest(target: target, change: .react(subject: "IC_kwDOA2", content: "PARTY", add: true)))
  }
  #expect(throws: RequestError.invalidField("job")) { try request(.changePullRequest(target: target, change: .rerun(job: 0))) }
  #expect(throws: RequestError.invalidField("path")) { try request(.changePullRequest(target: target, change: .viewed(path: "", viewed: true))) }
  #expect(throws: RequestError.invalidField("close")) { try request(.changeIssue(workspaceID: "workspace", number: 160, change: .state(close: "duplicate"))) }
  #expect(throws: RequestError.invalidField("number")) { try request(.changeIssue(workspaceID: "workspace", number: 0, change: .comment(body: "Hi"))) }
}

/// A finding's action names its review, the finding and the revision and version the page showed; only a question carries words,
/// and a review goes out with a verdict GitHub knows.
@Test func findingActionsAndReviewSubmitsCarryWhatThePageShowed() throws {
  let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "hosting-account", number: 41, expectedHead: String(repeating: "c", count: 40))
  for operation in [RemoteOperation.findingAction(target: target, reviewID: "review", findingID: "finding", action: "ask", revision: 3, version: 5,
                                                  text: "Would this break the import?"),
                    .findingAction(target: target, reviewID: "review", findingID: "finding", action: "post", revision: 3, version: 5),
                    .submitReview(target: target, reviewID: "review", event: "COMMENT"),
                    .submitReview(target: target, reviewID: "review", event: "REQUEST_CHANGES", body: "Two things first.")]
  {
    let value = try request(operation)
    #expect(try RemoteRequest.decode(value.encoded()).operation == operation)
    #expect(operation.maximumLifetime == 300)
  }
  let wire = try String(decoding: request(.findingAction(target: target, reviewID: "review", findingID: "finding", action: "dismiss", revision: 3, version: 5)).encoded(),
                        as: UTF8.self)
  #expect(wire.contains("\"kind\":\"findingAction\"") && wire.contains("\"reviewID\":\"review\"") && !wire.contains("\"text\""))
  #expect(throws: RequestError.invalidField("text")) {
    try request(.findingAction(target: target, reviewID: "review", findingID: "finding", action: "dismiss", revision: 3, version: 5, text: "words"))
  }
  #expect(throws: RequestError.invalidField("text")) {
    try request(.findingAction(target: target, reviewID: "review", findingID: "finding", action: "ask", revision: 3, version: 5))
  }
  #expect(throws: RequestError.invalidField("action")) {
    try request(.findingAction(target: target, reviewID: "review", findingID: "finding", action: "merge", revision: 3, version: 5))
  }
  #expect(throws: RequestError.invalidField("event")) { try request(.submitReview(target: target, reviewID: "review", event: "MERGE")) }
}

@Test func assistantContextPreservesPhoneReferencesAndObservedHeads() throws {
  let target = PullRequestTarget(
    workspaceID: "workspace", hostingAccountID: "hosting-account", number: 42,
    expectedHead: String(repeating: "c", count: 40)
  )
  let context = AssistantContext(visible: ["pr:42"], onScreen: "pr:42", observedPullRequests: [target])
  let value = try request(.assistantMessage(conversationID: "conversation", text: "Merge this PR", context: context))
  #expect(try RemoteRequest.decode(value.encoded()) == value)
  let changedHead = PullRequestTarget(
    workspaceID: target.workspaceID, hostingAccountID: target.hostingAccountID, number: target.number,
    expectedHead: String(repeating: "b", count: 40)
  )
  let ambiguous = AssistantContext(observedPullRequests: [target, changedHead])
  #expect(throws: RequestError.invalidField("observedPullRequests")) {
    try request(.assistantMessage(conversationID: "conversation", text: "Merge this PR", context: ambiguous))
  }
  let json = try String(decoding: value.encoded(), as: UTF8.self)
  #expect(throws: RequestError.invalidField("expectedHead")) {
    try RemoteRequest.decode(Data(json.replacingOccurrences(of: target.expectedHead, with: "missing").utf8))
  }
  let duplicate = try String(decoding: JSONEncoder().encode(changedHead), as: UTF8.self)
  #expect(throws: RequestError.invalidField("observedPullRequests")) {
    try RemoteRequest.decode(Data(json.replacingOccurrences(
      of: "\"observedPullRequests\":[", with: "\"observedPullRequests\":[" + duplicate + ","
    ).utf8))
  }
}

@Test func assistantContextRejectsUnboundedOrMalformedReferences() {
  for context in [
    AssistantContext(visible: Array(repeating: "ref", count: 33)),
    AssistantContext(onScreen: " "),
    AssistantContext(visible: [String(repeating: "x", count: 257)]),
  ] {
    #expect(throws: (any Error).self) {
      try request(.assistantMessage(conversationID: "conversation", text: "Inspect this", context: context))
    }
  }
}

@Test func assistantDeliveryWindowDoesNotExtendPullRequestWriteIntent() throws {
  let target = PullRequestTarget(
    workspaceID: "workspace", hostingAccountID: "hosting-account", number: 42,
    expectedHead: String(repeating: "c", count: 40)
  )
  let operation = RemoteOperation.assistantMessage(
    conversationID: "conversation", text: "Merge this PR",
    context: AssistantContext(observedPullRequests: [target])
  )
  let value = try request(operation)
  try value.checkPullRequestWriteContext(target: target, now: createdAt.addingTimeInterval(-30))
  #expect(throws: RequestError.notYetValid) { try value.checkPullRequestWriteContext(target: target, now: createdAt.addingTimeInterval(-30.001)) }
  try value.checkPullRequestWriteContext(target: target, now: createdAt.addingTimeInterval(299))
  try value.checkAdmission(accountScope: String(repeating: "a", count: 64), destinationMacID: macID, now: createdAt.addingTimeInterval(3600))
  #expect(throws: RequestError.expired) {
    try value.checkPullRequestWriteContext(target: target, now: createdAt.addingTimeInterval(300))
  }
  let shorter = try request(operation, lifetime: 60)
  #expect(throws: RequestError.expired) {
    try shorter.checkPullRequestWriteContext(target: target, now: createdAt.addingTimeInterval(60))
  }
}

@Test func pullRequestWriteContextCannotSubstituteAnotherPreview() throws {
  let original = PullRequestTarget(
    workspaceID: "workspace", hostingAccountID: "hosting-account", number: 42,
    expectedHead: String(repeating: "c", count: 40)
  )
  let refreshed = PullRequestTarget(
    workspaceID: original.workspaceID, hostingAccountID: original.hostingAccountID,
    number: original.number, expectedHead: String(repeating: "b", count: 40)
  )
  let value = try request(.assistantMessage(conversationID: "conversation", text: "Merge this PR", context: AssistantContext(observedPullRequests: [original])))
  try value.checkPullRequestWriteContext(target: original, now: createdAt)
  #expect(throws: RequestError.invalidField("target")) {
    try value.checkPullRequestWriteContext(target: refreshed, now: createdAt)
  }
  #expect(throws: RequestError.invalidField("operation")) {
    try request(.startReview(target: original, commits: [])).checkPullRequestWriteContext(target: original, now: createdAt)
  }
  #expect(throws: RequestError.invalidField("target")) {
    try request().checkPullRequestWriteContext(target: original, now: createdAt)
  }
  #expect(throws: RequestError.invalidField("operation")) {
    try request(.startTask(workspaceID: "workspace", prompt: "Inspect tests"))
      .checkPullRequestWriteContext(target: original, now: createdAt)
  }
}

@Test func remoteWireUsesExplicitKindsAndIntegralMilliseconds() throws {
  let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "account", number: 42, expectedHead: String(repeating: "c", count: 40))
  let operations: [RemoteOperation] = [
    .startReview(target: target, commits: []), .stop(target: .task(taskID: "task", turnID: "turn")),
    .steer(target: .assistantReply(conversationID: "conversation", replyID: "reply"), text: "Continue"),
    .replyToDecision(decisionID: "decision", taskID: "task", turnID: "turn", sourceDeadline: Int64(createdAt.addingTimeInterval(300).timeIntervalSince1970 * 1000), answer: .question(answers: ["question": "Choice", "optional": ""])),
  ]
  for operation in operations {
    let value = try request(operation)
    let data = try value.encoded()
    #expect(try RemoteRequest.decode(data) == value)
    let object = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    let wire = try #require(object["operation"] as? [String: Any])
    #expect(wire["kind"] is String)
    #expect(object["createdAt"] as? Int64 == 1_800_000_000_000)
    if let nested = wire["target"] as? [String: Any], nested["taskID"] != nil || nested["replyID"] != nil {
      #expect(nested["kind"] is String)
    }
  }
  for millis in 0 ..< 1000 {
    let data = try fixture().replacingBytes("1800000000000", with: "\(1_800_000_000_000 + millis)")
    let value = try RemoteRequest.decode(data)
    #expect(try value.encoded() == data)
  }
}

@Test func remoteWireRejectsAmbiguousFieldsAndDecisionBounds() throws {
  let source = try String(decoding: fixture(), as: UTF8.self)
  let malformed = [
    source.replacingOccurrences(of: "{", with: "{\"unknown\":1,", range: source.startIndex ..< source.index(after: source.startIndex)),
    source.replacingOccurrences(of: "\"version\":1", with: "\"version\":1,\"version\":1"),
    source.replacingOccurrences(of: "1800000000000", with: "1800000000000.5"),
    source.replacingOccurrences(of: "1800000000000", with: "true"),
    source.replacingOccurrences(of: "\"kind\":\"assistantMessage\"", with: "\"kind\":\"assistantMessage\",\"target\":null"),
    source.replacingOccurrences(of: "\"onScreen\":\"task:sample-task\"", with: "\"onScreen\":null"),
  ]
  for json in malformed {
    #expect(throws: (any Error).self) { try RemoteRequest.decode(Data(json.utf8)) }
  }
  for answers in [[:], Dictionary(uniqueKeysWithValues: (0 ..< 17).map { ("question-\($0)", "answer") }), ["question": String(repeating: "🙂", count: 8193)], [" ": "answer"]] {
    #expect(throws: (any Error).self) {
      try request(.replyToDecision(decisionID: "decision", taskID: "task", turnID: "turn", sourceDeadline: Int64(createdAt.addingTimeInterval(60).timeIntervalSince1970 * 1000), answer: .question(answers: answers)), lifetime: 60)
    }
  }
  #expect(throws: RequestError.invalidField("expectedHead")) {
    try request(.startReview(target: PullRequestTarget(workspaceID: "workspace", hostingAccountID: "account", number: 42, expectedHead: "missing"), commits: []))
  }
}

private extension Data {
  func replacingBytes(_ old: String, with replacement: String) -> Data {
    Data(String(decoding: self, as: UTF8.self).replacingOccurrences(of: old, with: replacement).utf8)
  }
}

@Test func javaRemoteRequestFixtureVerifiesOriginalWrapperAndExplicitOperation() throws {
  let claimURL = try #require(Bundle.module.url(forResource: "pairing-claim", withExtension: "json", subdirectory: "Fixtures"))
  let requestURL = try #require(Bundle.module.url(forResource: "remote-request", withExtension: "json", subdirectory: "Fixtures"))
  let claim = try PairingClaimPayload.decode(PairingClaim.decode(Data(contentsOf: claimURL)).payload)
  let signed = try SignedPayload.decode(Data(contentsOf: requestURL))
  try signed.verify(publicKey: claim.phonePublicKey, purpose: .remoteRequest)
  let authorization = try RemoteRequestAuthorization.decode(signed.payload)
  let value = try RemoteRequest.decode(authorization.request)
  #expect(authorization.grantID == claim.invitationID)
  #expect(value.phoneID == claim.phoneID && value.destinationMacID == claim.macID)
  #expect(value.accountScope == claim.accountScope)
  #expect(value.operation == .assistantMessage(conversationID: "sample-conversation", text: "Summarize the current task."))
  #expect(throws: PairingError.invalidSignature) { try signed.verify(publicKey: claim.phonePublicKey, purpose: .pairingClaim) }
}

@Test func requestDateNormalizationRejectsNonfiniteOrOutOfRangeValues() throws {
  for date in [Date(timeIntervalSince1970: .infinity), Date(timeIntervalSince1970: .nan), Date(timeIntervalSince1970: -1), Date(timeIntervalSince1970: 1e16)] {
    #expect(throws: RequestError.invalidExpiry) {
      try RemoteRequest(requestID: requestID, phoneID: phoneID, destinationMacID: macID, accountScope: String(repeating: "a", count: 64), createdAt: date, expiresAt: date.addingTimeInterval(60), operation: .startTask(workspaceID: "workspace", prompt: "Inspect tests"))
    }
  }
  let value = try RemoteRequest(requestID: requestID, phoneID: phoneID, destinationMacID: macID, accountScope: String(repeating: "a", count: 64),
                                createdAt: createdAt.addingTimeInterval(0.1239), expiresAt: createdAt.addingTimeInterval(60.9879), operation: .startTask(workspaceID: "workspace", prompt: "Inspect tests"))
  let object = try #require(JSONSerialization.jsonObject(with: value.encoded()) as? [String: Any])
  #expect(object["createdAt"] as? Int64 == 1_800_000_000_123)
  #expect(object["expiresAt"] as? Int64 == 1_800_000_060_987)
}

@Test func decisionSourceMillisecondsRemainExactForEveryOffset() throws {
  for offset in 0 ..< 1000 {
    let deadline: Int64 = 2_000_000_060_000 + Int64(offset)
    let operation = RemoteOperation.replyToDecision(decisionID: "decision", taskID: "task", turnID: "turn", sourceDeadline: deadline, answer: .approval(decision: .deny))
    let value = try RemoteRequest(requestID: UUID(), phoneID: UUID(), destinationMacID: UUID(), accountScope: String(repeating: "a", count: 64),
                                  createdAt: Date(timeIntervalSince1970: 2_000_000_000), expiresAt: Date(timeIntervalSince1970: 2_000_000_030), operation: operation)
    let decoded = try RemoteRequest.decode(value.encoded())
    guard case let .replyToDecision(_, _, _, actual, _) = decoded.operation else { Issue.record("Expected a decision operation"); continue }
    #expect(actual == deadline)
  }
}

/// The phone checks every saved request again when it opens, ids character by character; the forbidden characters were built anew
/// for each character, about 60 ms of the iPhone's launch. Twenty requests full of long ids took seconds that way.
@Test func longIDsAreCheckedQuickly() throws {
  let context = AssistantContext(visible: (0 ..< 32).map { "pr:owner/repo#\($0)-" + String(repeating: "x", count: 230) })
  let started = ContinuousClock.now
  for _ in 0 ..< 20 {
    _ = try request(.assistantMessage(conversationID: "conversation", text: "Check these", context: context))
  }
  #expect(ContinuousClock.now - started < .milliseconds(400))
}
