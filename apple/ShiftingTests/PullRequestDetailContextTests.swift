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
@testable import Shifting
import ShiftingSync
import Testing

struct PullRequestDetailContextTests {
  let fixture = PRDetailFixture()

  @Test func branchReviewerAndNestedScopeContractIsBounded() throws {
    let detail = try fixture.detail()
    #expect(detail.headRef == "improve-search")
    #expect(detail.baseRef == "main")
    #expect(detail.requestedReviewers == ["reviewer"])
    #expect(detail.linkedTask?.taskID == fixture.taskID)
    #expect(detail.privateReview?.taskID == fixture.reviewTaskID)
    #expect(detail.linksComplete)
    for field in ["workspaceID", "hostingAccountID", "hostingRepositoryID", "number", "taskID", "state"] {
      for name in ["linkedTask", "privateReview"] {
        var link = try #require(fixture.json()[name] as? [String: Any])
        link[field] = ["hostingAccountID", "hostingRepositoryID", "number"].contains(field) ? 99 : "wrong"
        #expect(throws: (any Error).self) { try fixture.detail([name: link]) }
      }
    }
    #expect(throws: (any Error).self) { try fixture.detail(["headRef": String(repeating: "🙂", count: 251)]) }
    #expect(throws: (any Error).self) { try fixture.detail(["requestedReviewersComplete": NSNull()]) }
    #expect(throws: (any Error).self) { try fixture.detail(["linksComplete": NSNull()]) }
    let incomplete = try fixture.detail(["linksComplete": false, "privateReview": NSNull(), "requestedReviewersComplete": false])
    #expect(!incomplete.requestedReviewersComplete && incomplete.privateReview == nil && !incomplete.linksComplete)
  }

  @Test func confirmationRetainsViewedHeadAndChecksCurrentPermission() throws {
    let grant = try fixture.grant()
    let captured = try PullRequestActionContext(read: fixture.read(), request: fixture.request(), grant: grant, requiresWrite: true, now: fixture.now)
    #expect(captured.macID == fixture.mac.id)
    #expect(captured.target.expectedHead == fixture.head)
    #expect(captured.target.workspaceID == "workspace")
    #expect(try captured.matches(read: fixture.read(), request: fixture.request(), grant: grant, now: fixture.now))
    for changes: [String: Any] in [
      ["expectedHead": String(repeating: "b", count: 40)], ["draft": false], ["viewerCanWrite": false], ["viewerCanWrite": NSNull()],
      ["id": 99], ["id": NSNull()],
      ["permissionsValidatedAt": Int64(fixture.milliseconds - 300_000)], ["state": "closed"], ["state": "unknown"],
      ["hostingRepositoryID": 99, "linkedTask": NSNull(), "privateReview": NSNull()],
    ] {
      #expect(try !captured.matches(read: fixture.read(changes), request: fixture.request(), grant: grant, now: fixture.now))
    }
    #expect(try !fixture.detail(["id": 99]).matches(fixture.request()))
    #expect(try !fixture.detail(["id": NSNull()]).matches(fixture.request()))
    // A page opened before its account was known shows its pull request, and only that one; acting on it still needs the account.
    let unknown = fixture.request(account: "")
    #expect(try fixture.detail().shows(fixture.request()) && fixture.detail().shows(unknown) && !fixture.detail().matches(unknown))
    #expect(try !fixture.detail().shows(fixture.request(account: "3")))
    for changes: [String: Any] in [["id": 99], ["serverHost": "git.example.com"], ["provider": "GITLAB"]] {
      #expect(try !fixture.detail(changes).shows(unknown))
    }
    #expect(throws: (any Error).self) {
      try PullRequestActionContext(read: fixture.read(), request: unknown, grant: grant, requiresWrite: false, now: fixture.now)
    }
  }

  @Test func staleOrOtherOriginCannotEstablishActionAuthority() throws {
    let grant = try fixture.grant()
    for changes: [String: Any] in [
      ["stale": true], ["expectedHead": NSNull(), "viewerCanWrite": NSNull()],
      ["validatedAt": fixture.milliseconds - 300_000], ["validatedAt": fixture.milliseconds + 31000],
      ["provider": "OTHER"], ["serverHost": "git.example.com"],
    ] {
      #expect(throws: (any Error).self) { try PullRequestActionContext(read: fixture.read(changes), request: fixture.request(), grant: grant, requiresWrite: false, now: fixture.now) }
    }
    var read = try fixture.read()
    for age: TimeInterval in [-31, 60] {
      read.generatedAt = fixture.now.addingTimeInterval(-age)
      #expect(throws: (any Error).self) { try PullRequestActionContext(read: read, request: fixture.request(), grant: grant, requiresWrite: false, now: fixture.now) }
    }
    read = try fixture.read()
    read.isCached = true
    #expect(throws: (any Error).self) { try PullRequestActionContext(read: read, request: fixture.request(), grant: grant, requiresWrite: false, now: fixture.now) }
    read.isCached = false
    read.isUnavailable = true
    #expect(throws: (any Error).self) { try PullRequestActionContext(read: read, request: fixture.request(), grant: grant, requiresWrite: false, now: fixture.now) }
    #expect(throws: (any Error).self) { try PullRequestActionContext(read: fixture.read(), request: fixture.request(macID: UUID()), grant: grant, requiresWrite: false, now: fixture.now) }
  }

  @Test func leaseRenewalKeepsConfirmationButReplacementRevocationAndAccountChangeDoNot() throws {
    let captured = try PullRequestActionContext(read: fixture.read(), request: fixture.request(), grant: fixture.grant(), requiresWrite: true, now: fixture.now)
    #expect(try captured.matches(read: fixture.read(), request: fixture.request(), grant: fixture.grant(expiresAt: fixture.milliseconds + 172_800_000), now: fixture.now))
    for grant in try [fixture.grant(id: UUID()), fixture.grant(scope: String(repeating: "b", count: 64)), fixture.grant(status: .revoked)] {
      #expect(try !captured.matches(read: fixture.read(), request: fixture.request(), grant: grant, now: fixture.now))
    }
    #expect(try !captured.matches(read: fixture.read(), request: fixture.request(macID: UUID()), grant: fixture.grant(), now: fixture.now))
  }

  @Test func openingPrivateReviewDoesNotSilentlyNavigateToItsReplacement() throws {
    let link = try #require(fixture.detail().privateReview)
    let query = ReadQuery.pullRequestReview(workspaceID: "workspace", number: 12, expectedHead: fixture.head, page: 1, pageSize: 20)
    var review: [String: Any] = ["id": "review", "taskID": fixture.reviewTaskID, "state": "OPEN", "updatedAt": fixture.milliseconds,
                                 "observedHead": fixture.head, "active": true, "runState": "RUNNING"]
    func decoded() throws -> ReadPRReview {
      let value: [String: Any] = ["version": 1, "generatedAt": fixture.milliseconds, "workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9,
                                  "number": 12, "expectedHead": fixture.head, "validatedAt": fixture.milliseconds, "stale": false,
                                  "page": 1, "pageSize": 20, "review": review, "findings": [], "hasNext": false, "truncated": false]
      guard case let .pullRequestReview(result) = try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: query) else { throw PairingError.invalidData }
      return result
    }
    #expect(try link.matches(decoded()))
    review["id"] = "replacement"
    #expect(try !link.matches(decoded()))
    review["id"] = "review"
    review["taskID"] = fixture.taskID
    #expect(try !link.matches(decoded()))
  }

  /// A finding's card shows the code line its Mac sends; an older Mac sends none and the card goes without.
  @Test func aFindingReadsItsCodeLineWhenItsMacSendsOne() throws {
    let query = ReadQuery.pullRequestReview(workspaceID: "workspace", number: 12, expectedHead: fixture.head, page: 1, pageSize: 20)
    let finding: [String: Any] = ["id": "finding", "title": "Cache key ignores currency", "body": "Add it.", "severity": "medium", "state": "OPEN",
                                  "validatedHead": fixture.head, "outdated": false, "path": "src/tax/cache.ts", "side": "RIGHT", "startLine": 42, "endLine": 42,
                                  "truncated": false]
    func code(_ finding: [String: Any]) throws -> String? {
      let review: [String: Any] = ["id": "review", "taskID": fixture.reviewTaskID, "state": "OPEN", "updatedAt": fixture.milliseconds, "observedHead": fixture.head,
                                   "active": false]
      let value: [String: Any] = ["version": 1, "generatedAt": fixture.milliseconds, "workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9,
                                  "number": 12, "expectedHead": fixture.head, "validatedAt": fixture.milliseconds, "stale": false,
                                  "page": 1, "pageSize": 20, "review": review, "findings": [finding], "hasNext": false, "truncated": false]
      guard case let .pullRequestReview(result) = try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: query) else { throw PairingError.invalidData }
      return result.findings.first?.code
    }
    #expect(try code(finding.merging(["code": "const key = region.code"]) { $1 }) == "const key = region.code")
    #expect(try code(finding) == nil)
    #expect(throws: PairingError.self) { try code(finding.merging(["code": String(repeating: "x", count: 513)]) { $1 }) }
  }

  @Test func onlyOpenFindingsStayOnThePrivateReviewCard() throws {
    let query = ReadQuery.pullRequestReview(workspaceID: "workspace", number: 12, expectedHead: fixture.head, page: 1, pageSize: 20)
    let findings: [[String: Any]] = ["OPEN", "WITHDRAWN", "RESOLVED"].map { state in
      ["id": state, "title": "Cache key ignores currency", "body": "Add it.", "state": state, "validatedHead": fixture.head, "outdated": false, "truncated": false]
    }
    let review: [String: Any] = ["id": "review", "taskID": fixture.reviewTaskID, "state": "OPEN", "updatedAt": fixture.milliseconds, "observedHead": fixture.head,
                                 "active": false]
    let value: [String: Any] = ["version": 1, "generatedAt": fixture.milliseconds, "workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9,
                                "number": 12, "expectedHead": fixture.head, "validatedAt": fixture.milliseconds, "stale": false,
                                "page": 1, "pageSize": 20, "review": review, "findings": findings, "hasNext": false, "truncated": false]
    guard case let .pullRequestReview(result) = try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: query) else { throw PairingError.invalidData }
    #expect(result.listed.map(\.id) == ["OPEN"])
  }
}

struct PRDetailFixture {
  let now: Date
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let scope = String(repeating: "a", count: 64)
  let head = String(repeating: "c", count: 40)
  let taskID = "11111111-1111-4111-8111-111111111111"
  let reviewTaskID = "22222222-2222-4222-8222-222222222222"
  var milliseconds: Int64 {
    Int64(now.timeIntervalSince1970 * 1000)
  }

  init(now: Date = Date(timeIntervalSince1970: 2_000_000_000)) {
    self.now = now
  }

  func json(_ changes: [String: Any] = [:]) -> [String: Any] {
    var value: [String: Any] = ["version": 1, "generatedAt": milliseconds, "workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9,
                                "provider": "GITHUB", "serverHost": "github.com", "id": 12, "number": 12, "title": "Improve keyboard navigation", "author": "author", "state": "open", "draft": true,
                                "body": "Adds keyboard navigation and preserves focus after refresh.", "expectedHead": head, "requestedReviewers": ["reviewer"], "requestedReviewersComplete": true,
                                "viewerCanWrite": true, "validatedAt": milliseconds, "permissionsValidatedAt": milliseconds, "checksValidatedAt": milliseconds,
                                "checks": [["id": 1, "name": "Tests", "status": "completed", "conclusion": "success", "startedAt": milliseconds, "completedAt": milliseconds]],
                                "checksComplete": true, "stale": false, "truncated": false, "headRef": "improve-search", "baseRef": "main", "linksComplete": true,
                                "linkedTask": ["workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9, "number": 12, "taskID": taskID, "title": "Improve keyboard navigation", "state": "OPEN"],
                                "privateReview": ["workspaceID": "workspace", "hostingAccountID": 2, "hostingRepositoryID": 9, "number": 12, "reviewID": "review", "taskID": reviewTaskID,
                                                  "state": "OPEN", "observedHead": head, "updatedAt": milliseconds]]
    value.merge(changes) { _, new in new }
    return value
  }

  func read(_ changes: [String: Any] = [:]) throws -> ReadViewState {
    try ReadViewState(data: ReadData.decode(JSONSerialization.data(withJSONObject: json(changes)), query: .pullRequest(workspaceID: "workspace", number: 12)), generatedAt: now)
  }

  func detail(_ changes: [String: Any] = [:]) throws -> ReadPullRequestDetail {
    guard case let .pullRequest(value) = try read(changes).data else { throw PairingError.invalidData }
    return value
  }

  func request(macID: UUID? = nil, account: String = "2") -> PullRequestSummary {
    // The phone keys a pull request by its number within the Mac's workspace.
    PullRequestSummary(id: "12", macID: macID ?? mac.id, workspaceID: "workspace", repository: "example/project", hostingAccountID: account, provider: "GITHUB", serverHost: "github.com",
                       number: 12, title: "Improve keyboard navigation", author: "author", reviewRequester: nil, requestedReviewers: ["reviewer"], reviewRequested: true,
                       isMine: false, isWatched: true, state: .open, summary: "", checksSummary: "", headSHA: head, updatedAt: now)
  }

  func grant(id: UUID? = nil, scope: String? = nil, status: PairingGrantStatus = .active, expiresAt: Int64? = nil) throws -> PairingGrant {
    try PairingGrant(grantID: id ?? grantID, claimID: UUID(), macID: mac.id, accountScope: scope ?? self.scope, macName: "Fixture Mac", macPublicKey: mac.publicIdentity.publicKey,
                     phoneID: phone.id, phoneName: "Fixture iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: milliseconds,
                     expiresAt: expiresAt ?? milliseconds + 86_400_000, revision: 1, status: status)
  }
}
