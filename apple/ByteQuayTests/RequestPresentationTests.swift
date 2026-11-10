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
@testable import ByteQuay
import ByteQuaySync
import Foundation
import Testing

@MainActor
struct RequestPresentationTests {
  @Test func signedQueuedMergeSurvivesReloadWithoutClaimingMerged() throws {
    let f = ReceiptPresentationFixture()
    let queued = try f.entry(outcome: .mergeQueued)
    let restored = try JSONDecoder().decode(OutboxEntry.self, from: JSONEncoder().encode(queued))
    #expect(RequestPresentation(entry: restored, now: f.now).title == "Merge queued")
    #expect(RequestPresentation(entry: restored, now: f.now).detail.contains("current merge status"))
    #expect(try RequestPresentation(entry: f.entry(outcome: .autoMergeEnabled), now: f.now).title == "Automatic merge enabled")
    #expect(try RequestPresentation(entry: f.entry(outcome: .merged), now: f.now).title == "Pull request merged")
    #expect(try RequestPresentation(entry: f.entry(action: .close, outcome: .closed), now: f.now).title == "Pull request closed")
    #expect(try RequestPresentation(entry: f.entry(action: .approve, outcome: .approved), now: f.now).title == "Pull request approved")
  }

  @Test func refusedUnsentAndUnknownOutcomesStayDistinctAfterExpiry() throws {
    let f = ReceiptPresentationFixture()
    let later = f.now.addingTimeInterval(301)
    #expect(try RequestPresentation(entry: f.entry(status: .rejected), now: later).title == "Rejected by Mac")
    #expect(try RequestPresentation(entry: f.entry(status: .uncertain), now: later).title == "Outcome unknown")
    #expect(try RequestPresentation(entry: f.entry(status: nil), now: later).title == "Expired before sending")
    #expect(try RequestPresentation(entry: f.entry(status: nil, delivery: .cloudSubmitted), now: later).title == "Delivery expired · Outcome unknown")
    #expect(try RequestPresentation(entry: f.entry(status: .accepted), now: later).title == "Accepted by Mac")
    #expect(try RequestPresentation(entry: f.entry(outcome: .merged), now: later).title == "Pull request merged")
  }

  @Test func requestNavigationKeepsItsMacWorkspaceAccountAndNumber() throws {
    let f = ReceiptPresentationFixture()
    let entry = try f.entry(outcome: .mergeQueued)
    let wrong = [f.row(mac: UUID()), f.row(workspace: "another-workspace"), f.row(account: "8"), f.row(number: 43), f.row(id: "another-repository-pr")]
    #expect(entry.pullRequest(in: wrong) == nil)
    #expect(entry.pullRequest(in: wrong + [f.row()]) == f.row())
    #expect(try f.entry(status: nil).pullRequest(in: [f.row()]) == nil)
  }
}

private struct ReceiptPresentationFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let scope = String(repeating: "a", count: 64)
  let now = Date(timeIntervalSince1970: 2_000_000_000)

  func entry(action: PullRequestAction = .merge, status: RequestReceipt.Status? = .completed,
             outcome: RequestReceipt.Result.PullRequestOutcome? = nil, delivery: OutboxEntry.Delivery = .localUnsent) throws -> OutboxEntry
  {
    let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "7", number: 42, expectedHead: String(repeating: "a", count: 40))
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: scope,
                                    createdAt: now, expiresAt: now.addingTimeInterval(300), operation: .writePullRequest(action: action, target: target))
    let signed = try phone.sign(request: request, grantID: grantID)
    var signedReceipt: SignedPayload?
    if let status {
      let time = Int64(now.timeIntervalSince1970 * 1000)
      let result = try outcome.map { try RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: $0) }
      let receipt = try RequestReceipt(requestID: request.requestID, grantID: grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                                       wireHash: RequestReceipt.hash(of: signed), requestExpiresAt: time + 300_000, revision: 1, status: status,
                                       protectedOutcome: !status.isTerminal, message: "Mac response", acceptedAt: time, updatedAt: time,
                                       expiresAt: time + 30 * 86_400_000, result: result)
      signedReceipt = try mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
    }
    return try OutboxEntry(signedRequest: signed, macPublicKey: mac.publicIdentity.publicKey, phonePublicKey: phone.publicIdentity.publicKey,
                           delivery: delivery, signedReceipt: signedReceipt)
  }

  func row(mac: UUID? = nil, workspace: String = "workspace", account: String = "7", number: Int = 42, id: String = "42") -> PullRequestSummary {
    PullRequestSummary(id: id, macID: mac ?? self.mac.id, workspaceID: workspace, repository: "sample/project", hostingAccountID: account,
                       provider: "GITHUB", serverHost: "github.com", number: number, title: "Fix pagination", author: "alex", reviewRequester: nil,
                       requestedReviewers: [], reviewRequested: false, isMine: false, isWatched: true, state: .open, summary: "", checksSummary: "",
                       headSHA: String(repeating: "a", count: 40), updatedAt: now)
  }
}
