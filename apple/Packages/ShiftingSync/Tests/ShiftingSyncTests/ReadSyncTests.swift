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
@testable import ShiftingSync
import Testing

@Test func readInterestsBindCurrentGrantMacPhoneAndDeadline() throws {
  let f = try ReadFixture()
  let interest = try f.interest(.catalog)
  let signed = try f.phone.sign(interest: interest)
  #expect(try signed.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: f.now) == interest)
  #expect(throws: PairingError.wrongAccount) {
    try signed.verifiedReadInterest(grant: f.grant, accountScope: String(repeating: "b", count: 64), destinationMacID: f.mac.id, now: f.now)
  }
  #expect(throws: PairingError.wrongDevice) {
    try signed.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: UUID(), now: f.now)
  }
  #expect(throws: PairingError.expired) {
    try signed.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: interest.expiresAt)
  }
  #expect(throws: PairingError.notYetValid) {
    try signed.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: f.now - 30001)
  }
  let confusion = try f.phone.sign(payload: interest.encoded(), purpose: .remoteRequest)
  #expect(throws: PairingError.invalidSignature) {
    try confusion.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: f.now)
  }
  let wrongPhone = try DeviceIdentity().sign(payload: interest.encoded(), purpose: .readInterest)
  #expect(throws: PairingError.invalidSignature) {
    try wrongPhone.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: f.now)
  }
}

@Test func readCacheIdentityIsStableWithoutAcceptingAnOldAttempt() throws {
  let f = try ReadFixture()
  let first = try f.interest(.workItems(workspaceID: "workspace"))
  let second = try f.interest(first.query)
  #expect(try first.cacheID == second.cacheID)
  #expect(first.requestID != second.requestID)
  #expect(try first.cacheID != first.query.cacheID(accountScope: f.scope, macID: UUID(), phoneID: f.phone.id))
  #expect(try first.cacheID != first.query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: UUID()))
  #expect(try first.cacheID != f.interest(.workItems(workspaceID: "other")).cacheID)
  let projection = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: first, generatedAt: f.now, status: .ok,
                                      data: JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": f.now, "workItems": []]))
  let signed = try f.mac.sign(payload: projection.encoded(), purpose: .readProjection)
  #expect(try signed.verifiedReadProjection(interest: first, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now) == projection)
  #expect(throws: PairingError.wrongDevice) {
    try signed.verifiedReadProjection(interest: second, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now)
  }
  #expect(throws: PairingError.expired) {
    try signed.verifiedReadProjection(interest: first, mac: f.mac.publicIdentity, accountScope: f.scope, now: projection.expiresAt)
  }
  // Binding can be revalidated for explicitly stale local display; it does not extend the cloud lease.
  try ReadProjection.decode(signed.payload).check(interest: first, mac: f.mac.publicIdentity, accountScope: f.scope)
}

@Test func readWireRejectsUnknownFieldsOversizedDataAndUnsafeQueries() throws {
  let f = try ReadFixture()
  let interest = try f.interest(.catalog)
  let wire = try interest.encoded()
  let duplicate = Data(("{\"version\":1," + String(decoding: wire, as: UTF8.self).dropFirst()).utf8)
  #expect(throws: PairingError.invalidData) { try ReadInterest.decode(duplicate) }
  var fields = try #require(JSONSerialization.jsonObject(with: wire) as? [String: Any])
  fields["query"] = ["kind": "catalog", "url": "https://example.com"]
  let unknown = try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys, .withoutEscapingSlashes])
  #expect(throws: PairingError.invalidData) { try ReadInterest.decode(unknown) }
  let head = String(repeating: "a", count: 40)
  // Pull requests come from GitHub or GitLab on the phone; neither side carries one between devices.
  for query in [ReadQuery.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30), .pullRequest(workspaceID: "workspace", number: 7),
                .pullRequestDiscussion(workspaceID: "workspace", number: 7, expectedHead: head, page: 1, pageSize: 20),
                .pullRequestFiles(workspaceID: "workspace", number: 7, expectedHead: head, page: 1, pageSize: 30),
                .pullRequestPatch(workspaceID: "workspace", number: 7, expectedHead: head, path: "file.swift"),
                .pullRequestReview(workspaceID: "workspace", number: 7, expectedHead: head, page: 0, pageSize: 20),
                .messages(conversationID: "../history", limit: 50), .messages(conversationID: UUID().uuidString, limit: 51),
                .workItems(workspaceID: "a\nsecond-field")]
  {
    #expect(throws: PairingError.invalidData) { try f.interest(query) }
  }
  // A task host answers them from its own pull request data.
  let host = UUID()
  for query in [ReadQuery.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30), .pullRequest(workspaceID: "workspace", number: 7),
                .pullRequestFiles(workspaceID: "workspace", number: 7, expectedHead: head, page: 1, pageSize: 30)]
  {
    let asked = try ReadInterest(grantID: interest.grantID, phoneID: interest.phoneID, destinationMacID: host, accountScope: PairingAccount.scope(hostID: host),
                                 createdAt: f.now, expiresAt: f.now + 60000, query: query)
    #expect(try ReadInterest.decode(asked.encoded()) == asked)
    #expect(throws: PairingError.invalidData) {
      try ReadInterest(grantID: interest.grantID, phoneID: interest.phoneID, destinationMacID: host, accountScope: interest.accountScope,
                       createdAt: f.now, expiresAt: f.now + 60000, query: query)
    }
  }
  #expect(throws: PairingError.invalidData) {
    try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .ok, data: Data(repeating: 0, count: ReadProjection.maximumDataBytes + 1))
  }
  #expect(throws: PairingError.invalidData) {
    try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .unavailable, data: Data("{}".utf8))
  }
  let large = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .ok,
                                 data: JSONSerialization.data(withJSONObject: ["text": String(repeating: "x", count: 128_000)]))
  let signed = try f.mac.sign(payload: large.encoded(), purpose: .readProjection)
  #expect(try signed.encoded().count < 384 * 1024)
  let document = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection,
                                   macID: f.mac.id, expiresAt: Date(timeIntervalSince1970: Double(large.expiresAt) / 1000), payload: signed.encoded())
  #expect(!document.retainWhileActive)
}

@Test func taskConversationReadsNameTheirTaskTurnAndStep() throws {
  let task = UUID().uuidString.lowercased()
  let turn = UUID().uuidString.lowercased()
  for query in [ReadQuery.taskTurns(workspaceID: "workspace", taskID: task, before: nil), .taskTurns(workspaceID: "workspace", taskID: task, before: turn),
                .taskStep(workspaceID: "workspace", taskID: task, turnID: turn, step: 42),
                .taskTurnFile(workspaceID: "workspace", taskID: task, turnID: turn, path: "src/Cache Reader.java")]
  {
    #expect(try JSONDecoder().decode(ReadQuery.self, from: query.encoded()) == query)
    #expect(query.isAnsweredByMac)
  }
  #expect(try String(decoding: ReadQuery.taskTurns(workspaceID: "workspace", taskID: task, before: nil).encoded(), as: UTF8.self).contains("before") == false)
  for unsafe in [ReadQuery.taskTurns(workspaceID: "workspace", taskID: task, before: "../x"), .taskStep(workspaceID: "workspace", taskID: task, turnID: turn, step: 0),
                 .taskStep(workspaceID: "workspace", taskID: "task", turnID: turn, step: 1),
                 .taskTurnFile(workspaceID: "workspace", taskID: task, turnID: turn, path: "src/../../secret"),
                 .taskTurnFile(workspaceID: "workspace", taskID: task, turnID: turn, path: "/etc/hosts")]
  {
    #expect(throws: (any Error).self) { try unsafe.encoded() }
  }
}

@Test func usageCarriesOnlyThePhonesTimeZone() throws {
  let f = try ReadFixture()
  for query in [ReadQuery.usage(zone: "Asia/Shanghai"), .usage(zone: "America/Argentina/Buenos_Aires"), .usage(zone: "Etc/GMT+8")] {
    #expect(try ReadInterest.decode(f.interest(query).encoded()).query == query)
    #expect(query.isAnsweredByMac)
  }
  // Dots never pass, so a zone can't climb out of the route the Mac puts it in.
  for unsafe in [ReadQuery.usage(zone: ""), .usage(zone: "Asia/Shanghai&x=1"), .usage(zone: "../etc"), .usage(zone: "Asia Shanghai"),
                 .usage(zone: String(repeating: "x", count: 65))]
  {
    #expect(throws: PairingError.invalidData) { try f.interest(unsafe) }
  }
}

/// A task host's Add sheet searches GitHub with the words as typed, or none for the account's recent repositories.
@Test func repositorySearchCarriesOnlyTrimmedWords() throws {
  let f = try ReadFixture()
  for query in [ReadQuery.repositorySearch(search: "owner/site"), .repositorySearch(search: ""), .repositoryPreview(repositoryID: 9), .repositories] {
    #expect(try ReadInterest.decode(f.interest(query).encoded()).query == query)
    #expect(query.isAnsweredByMac)
  }
  for unsafe in [ReadQuery.repositorySearch(search: " site"), .repositorySearch(search: "a\nb"), .repositorySearch(search: String(repeating: "x", count: 201)),
                 .repositoryPreview(repositoryID: 0)]
  {
    #expect(throws: PairingError.invalidData) { try f.interest(unsafe) }
  }
}

/// A Cloud host searches GitHub.com for a list, or reads an issue's page, a pull request's commits, a check's job or a link's lines,
/// with its own sign-in: only for a host, and only with `owner/name` repositories, a known involvement, words that carry no control
/// characters and a file path with no parent step.
@Test func searchesAndIssuePagesGoOnlyToACloudHost() throws {
  let f = try ReadFixture()
  let host = UUID()
  let queries = [ReadQuery.pullRequestSearch(repositories: ["owner/app", "owner/site.github.io"], involvement: "reviewRequested", closed: false, text: "fix upload",
                                             requester: true, after: nil),
                 .issueSearch(repositories: ["owner/app"], involvement: "mentioned", closed: true, text: "", after: "Y3Vyc29yOjI1"),
                 .issue(repository: "owner/app", number: 12), .pullRequestCommits(repository: "owner/app", number: 7),
                 .checkJob(repository: "owner/app", number: 7, job: 99), .codeLines(repository: "owner/app", path: "src/Upload.java", ref: "4f50ae6", first: 141, last: 144)]
  for query in queries {
    #expect(!query.isAnsweredByMac)
    let asked = try ReadInterest(grantID: UUID(), phoneID: f.phone.id, destinationMacID: host, accountScope: PairingAccount.scope(hostID: host),
                                 createdAt: f.now, expiresAt: f.now + 60000, query: query)
    #expect(try ReadInterest.decode(asked.encoded()).query == query)
    #expect(throws: PairingError.invalidData) { try f.interest(query) }
  }
  for unsafe in [ReadQuery.pullRequestSearch(repositories: [], involvement: "any", closed: false, text: "", requester: false, after: nil),
                 .pullRequestSearch(repositories: ["owner/../app"], involvement: "any", closed: false, text: "", requester: false, after: nil),
                 .pullRequestSearch(repositories: ["owner/app"], involvement: "everyone", closed: false, text: "", requester: false, after: nil),
                 .issueSearch(repositories: ["owner/app"], involvement: "assigned", closed: false, text: "a\nb", after: nil),
                 .issueSearch(repositories: ["owner/app"], involvement: "assigned", closed: false, text: "", after: ""),
                 .issue(repository: "owner", number: 1), .issue(repository: "owner/app", number: 0), .checkJob(repository: "owner/app", number: 7, job: 0),
                 .codeLines(repository: "owner/app", path: "../secrets", ref: "main", first: 1, last: 1),
                 .codeLines(repository: "owner/app", path: "src//a", ref: "main", first: 1, last: 1),
                 .codeLines(repository: "owner/app", path: "a", ref: "main\n", first: 1, last: 1),
                 .codeLines(repository: "owner/app", path: "a", ref: "main", first: 5, last: 4)]
  {
    #expect(throws: PairingError.invalidData) { try unsafe.validate() }
  }
}

@Test func openTaskPagesCarryOnlyTheirPageAndTrimmedSearch() throws {
  let f = try ReadFixture()
  for query in [ReadQuery.openTasks(page: 1, pageSize: 20, search: nil), .openTasks(page: 3, pageSize: 20, search: "plugin/storage reader")] {
    let interest = try f.interest(query)
    #expect(try ReadInterest.decode(interest.encoded()).query == query)
    #expect(query.isAnsweredByMac)
  }
  #expect(try String(decoding: ReadQuery.openTasks(page: 1, pageSize: 20, search: nil).encoded(), as: UTF8.self).contains("search") == false)
  // Each search is its own view, beside the unsearched pages.
  #expect(try f.interest(.openTasks(page: 1, pageSize: 20, search: "reader")).cacheID != f.interest(.openTasks(page: 1, pageSize: 20, search: nil)).cacheID)
  for unsafe in [ReadQuery.openTasks(page: 0, pageSize: 20, search: nil), .openTasks(page: 1, pageSize: 51, search: nil), .openTasks(page: 1, pageSize: 20, search: ""),
                 .openTasks(page: 1, pageSize: 20, search: " reader"), .openTasks(page: 1, pageSize: 20, search: "a\u{0}b"),
                 .openTasks(page: 1, pageSize: 20, search: String(repeating: "x", count: 201))]
  {
    #expect(throws: PairingError.invalidData) { try f.interest(unsafe) }
  }
}

@Test func failedReadsAreAuthenticatedBoundedAndNeverCarryFreshData() throws {
  let f = try ReadFixture()
  let interest = try f.interest(.catalog)
  let failed = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .failed, message: "Refresh failed")
  let signed = try f.mac.sign(payload: failed.encoded(), purpose: .readProjection)
  #expect(try signed.verifiedReadProjection(interest: interest, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now).status == .failed)
  #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .failed, data: Data("{}".utf8)) }
  #expect(throws: PairingError.invalidData) { try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: f.now, status: .failed, message: String(repeating: "x", count: 257)) }
  #expect(throws: PairingError.wrongDevice) {
    try signed.verifiedReadProjection(interest: f.interest(.catalog), mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now)
  }
}

@Test func assistantHomeIsARecipientScopedReadWithoutActionParameters() throws {
  let f = try ReadFixture()
  let interest = try f.interest(.assistantHome)
  #expect(try String(decoding: interest.query.encoded(), as: UTF8.self) == "{\"kind\":\"assistantHome\"}")
  let signed = try f.phone.sign(interest: interest)
  #expect(try signed.verifiedReadInterest(grant: f.grant, accountScope: f.scope, destinationMacID: f.mac.id, now: f.now).query == .assistantHome)
  #expect(try interest.cacheID != f.interest(.conversations).cacheID)
  #expect(try interest.cacheID != interest.query.cacheID(accountScope: f.scope, macID: UUID(), phoneID: f.phone.id))
  #expect(try interest.cacheID != interest.query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: UUID()))
  var fields = try #require(JSONSerialization.jsonObject(with: interest.encoded()) as? [String: Any])
  fields["query"] = ["kind": "assistantHome", "operation": "execute"]
  let unknown = try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys, .withoutEscapingSlashes])
  #expect(throws: PairingError.invalidData) { try ReadInterest.decode(unknown) }
}

@Test func readInterestCheckpointIncludesReplacementAndDeletionWithoutContent() throws {
  let f = try ReadFixture()
  let interest = try f.interest(.conversations)
  let now = Date(timeIntervalSince1970: Double(f.now) / 1000)
  let key = try CloudDocument.key(.readInterest, id: interest.cacheID)
  let document = try CloudDocument(key: key, kind: .readInterest, macID: f.mac.id, expiresAt: now.addingTimeInterval(300),
                                   payload: f.phone.sign(interest: interest).encoded())
  let initial = try RequestInbox(accountScope: f.scope, macID: f.mac.id, now: now)
  let checkpoint = try initial.applying(CloudDocumentPage(documents: [document], deletedKeys: [], cursor: Data([1]), moreComing: false), now: now)
  #expect(checkpoint.pendingKeys(now: now) == [key])
  #expect(try RequestInbox.decode(checkpoint.encoded(), accountScope: f.scope, macID: f.mac.id, now: now) == checkpoint)
  #expect(try !String(decoding: checkpoint.encoded(), as: UTF8.self).contains("conversations"))
  let deleted = try checkpoint.applying(CloudDocumentPage(documents: [], deletedKeys: [key], cursor: Data([2]), moreComing: false), now: now)
  #expect(deleted.pendingKeys(now: now).isEmpty)
  #expect(checkpoint.pendingKeys(now: now.addingTimeInterval(300)).isEmpty)
}

private struct ReadFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let now: Int64 = 1_800_000_000_000
  let grant: PairingGrant

  init() throws {
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Fixture Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Fixture phone", phonePublicKey: phone.publicIdentity.publicKey,
                             issuedAt: now, expiresAt: now + 86_400_000, revision: 1, status: .active)
  }

  func interest(_ query: ReadQuery) throws -> ReadInterest {
    try ReadInterest(grantID: grant.grantID, phoneID: phone.id, destinationMacID: mac.id, accountScope: scope, createdAt: now, expiresAt: now + 300_000, query: query)
  }
}

/// A Mac answers a phone's read from iCloud with one save: it neither checks the read again nor deletes it, each another call,
/// and the delete another push to the phone.
@Test func aMacAnswersAReadFromICloudWithOneSave() async throws {
  let cloud = RecordedDocuments()
  let answer = try CloudDocument(key: CloudDocument.key(.readProjection, id: UUID()), kind: .readProjection, macID: UUID(),
                                 expiresAt: .now.addingTimeInterval(600), payload: Data("signed answer".utf8))
  try await ReadAnswer.publish(answer, accountScope: String(repeating: "a", count: 64), via: cloud)
  #expect(await cloud.calls == ["save \(answer.key)"])
}

private actor RecordedDocuments: CompanionDocuments {
  private(set) var calls: [String] = []

  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    calls.append("read \(key)")
    return nil
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) {
    calls.append("save \(document.key)")
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) {
    calls.append("delete \(key)")
  }
}
