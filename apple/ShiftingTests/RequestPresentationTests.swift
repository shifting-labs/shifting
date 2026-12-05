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

@MainActor
struct RequestPresentationTests {
  @Test func completedRequestSurvivesReloadAsDispatched() throws {
    let f = ReceiptPresentationFixture()
    let restored = try JSONDecoder().decode(OutboxEntry.self, from: JSONEncoder().encode(f.entry()))
    #expect(RequestPresentation(entry: restored, now: f.now).title == "Dispatched by Mac")
  }

  @Test func refusedUnsentAndUnknownOutcomesStayDistinctAfterExpiry() throws {
    let f = ReceiptPresentationFixture()
    let later = f.now.addingTimeInterval(301)
    #expect(try RequestPresentation(entry: f.entry(status: .rejected), now: later).title == "Rejected by Mac")
    #expect(try RequestPresentation(entry: f.entry(status: .uncertain), now: later).title == "Outcome unknown")
    #expect(try RequestPresentation(entry: f.entry(status: nil), now: later).title == "Expired before sending")
    #expect(try RequestPresentation(entry: f.entry(status: nil, delivery: .cloudSubmitted), now: later).title == "Delivery expired · Outcome unknown")
    #expect(try RequestPresentation(entry: f.entry(status: .accepted), now: later).title == "Accepted by Mac")
    #expect(try RequestPresentation(entry: f.entry(), now: later).title == "Dispatched by Mac")
  }

  /// An answer tapped on a task's page says where it is on its way to the agent, until a step after it, or its turn's end, shows.
  @Test func anAnswerSaysWhereItIsUntilAStepAfterItShows() throws {
    let f = ReceiptPresentationFixture()
    let soon = f.now.addingTimeInterval(5)
    func stage(_ entry: OutboxEntry, linked: Bool = true, turns: [ReadTaskTurn] = []) -> TaskDelivery.Stage? {
      TaskDelivery(entry, linked: linked, turns: turns, now: soon)?.stage
    }
    #expect(try stage(f.entry(status: nil)) == .onPhone)
    #expect(try stage(f.entry(status: nil, delivery: .unconfirmed), linked: false) == .sending(iCloud: true))
    #expect(try stage(f.entry(status: nil, delivery: .unconfirmed)) == .sending(iCloud: false))
    #expect(try stage(f.entry(status: nil, delivery: .cloudSubmitted)) == .inICloud)
    #expect(try stage(f.entry(status: .accepted)) == .received)
    let handed = Int64(f.now.timeIntervalSince1970 * 1000)
    let working = try TaskDelivery(f.entry(), linked: true, turns: f.turns(stepAt: handed - 1), now: soon)
    #expect(working?.stage == .working && working?.receivedAt == f.now && working?.workingAt == f.now)
    #expect(try stage(f.entry(), turns: f.turns(stepAt: handed)) == nil)
    #expect(try stage(f.entry(), turns: f.turns(stepAt: handed - 1, endedAt: handed)) == nil)
    #expect(try stage(f.entry(status: .rejected)) == nil)
    #expect(try TaskDelivery(f.entry(status: .accepted), linked: true, turns: [], now: f.now.addingTimeInterval(600)) == nil)
    // Its card: Cancel until its Mac has it; a tap not saved yet already reads as sending; its card comes back once it waits or failed.
    let received = TaskDelivery(stage: .received, sentAt: f.now, receivedAt: f.now.addingTimeInterval(3))
    #expect(AnsweredReceipt.shown(.sending(option: "push"), delivery: TaskDelivery(stage: .inICloud, sentAt: f.now))?.cancellable == true)
    #expect(AnsweredReceipt.shown(.sending(option: "push"), delivery: received)?.cancellable == false)
    #expect(AnsweredReceipt.shown(.sending(option: "push"), delivery: nil)?.delivery?.stage == .sending(iCloud: false))
    #expect(AnsweredReceipt.shown(.sent(option: "push", at: f.now), delivery: received)?.cancellable == false)
    #expect(AnsweredReceipt.shown(.sent(option: "push", at: f.now), delivery: nil) == nil)
    #expect(AnsweredReceipt.shown(.queued(option: "push"), delivery: received) == nil)
    #expect(AnsweredReceipt.shown(.failed(option: "push", message: nil), delivery: received) == nil)
    #expect(AnswerCard.words(.inICloud, macName: "Studio Mac", away: false) == "In iCloud · waiting for Studio Mac")
    #expect(AnswerCard.words(.onPhone, macName: "Studio Mac", away: true) == "Waiting on this iPhone · sends when Studio Mac is back")
    #expect(AnswerCard.times(received, macName: "Studio Mac").map(\.0) == ["Sent from this iPhone", "Studio Mac had it"])
    #expect(AnswerCard.times(received, macName: "Studio Mac").last?.1 == "+3 s")
    #expect([TaskDelivery.Stage.onPhone, .sending(iCloud: true), .inICloud, .received, .working].map(\.rank) == [0, 1, 2, 3, 4])
  }
}

private struct ReceiptPresentationFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let scope = String(repeating: "a", count: 64)
  let now = Date(timeIntervalSince1970: 2_000_000_000)

  func entry(status: RequestReceipt.Status? = .completed, delivery: OutboxEntry.Delivery = .localUnsent) throws -> OutboxEntry {
    let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "7", number: 42, expectedHead: String(repeating: "a", count: 40))
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: scope,
                                    createdAt: now, expiresAt: now.addingTimeInterval(300), operation: .startReview(target: target, commits: []))
    let signed = try phone.sign(request: request, grantID: grantID)
    var signedReceipt: SignedPayload?
    if let status {
      let time = Int64(now.timeIntervalSince1970 * 1000)
      let result = try status == .completed ? RequestReceipt.Result(kind: .review, id: "42", workspaceID: "workspace") : nil
      let receipt = try RequestReceipt(requestID: request.requestID, grantID: grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                                       wireHash: RequestReceipt.hash(of: signed), requestExpiresAt: time + 300_000, revision: 1, status: status,
                                       protectedOutcome: !status.isTerminal, message: "Mac response", acceptedAt: time, updatedAt: time,
                                       expiresAt: time + 30 * 86_400_000, result: result)
      signedReceipt = try mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
    }
    return try OutboxEntry(signedRequest: signed, macPublicKey: mac.publicIdentity.publicKey, phonePublicKey: phone.publicIdentity.publicKey,
                           delivery: delivery, signedReceipt: signedReceipt)
  }

  /// A running turn whose newest step began at `stepAt`, or, with `endedAt`, a turn that ended then.
  func turns(stepAt: Int64, endedAt: Int64? = nil) throws -> [ReadTaskTurn] {
    let task = "0b4e4d7c-0d5c-4c5e-9d0a-3b1a2f6e7d81"
    let steps: [[String: Any]] = endedAt == nil ? [["id": 1, "kind": "run", "tool": NSNull(), "target": "./gradlew test", "state": "running", "at": stepAt,
                                                    "durationMs": NSNull(), "added": NSNull(), "removed": NSNull()]] : []
    let turn: [String: Any] = ["turnID": "6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b", "state": endedAt == nil ? "running" : "completed", "startedAt": stepAt - 1000,
                               "endedAt": endedAt ?? NSNull() as Any, "request": NSNull(), "steps": steps, "stepCount": steps.count, "answer": NSNull(),
                               "files": [Any](), "fileCount": 0, "truncated": false, "stoppedByYou": false]
    let data = try JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": 1, "workspaceID": "workspace", "taskID": task, "turns": [turn],
                                                           "earlier": false, "truncated": false])
    guard case let .taskTurns(value) = try ReadData.decode(data, query: .taskTurns(workspaceID: "workspace", taskID: task, before: nil)) else {
      throw CocoaError(.coderInvalidValue)
    }
    return value.turns
  }
}
