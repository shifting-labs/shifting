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
}
