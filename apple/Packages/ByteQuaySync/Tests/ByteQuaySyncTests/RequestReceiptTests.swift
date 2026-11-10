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
import ByteQuaySync
import Foundation
import Testing

@Test func receiptPinsSignatureRequestHashGrantPhoneMacAndAccount() throws {
  let f = try ReceiptFixture()
  let receipt = try f.receipt(.accepted)
  let signed = try f.mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
  #expect(try signed.verifiedReceipt(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now) == receipt)
  #expect(throws: (any Error).self) {
    try signed.verifiedReceipt(request: f.signedRequest, mac: DeviceIdentity().publicIdentity, accountScope: f.scope, now: f.now)
  }
  #expect(throws: PairingError.wrongAccount) {
    try signed.verifiedReceipt(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: String(repeating: "b", count: 64), now: f.now)
  }
  let other = try f.phone.sign(request: f.request, grantID: UUID())
  #expect(throws: PairingError.wrongDevice) { try receipt.check(request: other, mac: f.mac.publicIdentity, accountScope: f.scope) }
  let altered = try RemoteRequest(requestID: f.request.requestID, phoneID: f.phone.id, destinationMacID: f.mac.id, accountScope: f.scope,
                                  createdAt: f.request.createdAt, expiresAt: f.request.expiresAt, operation: .startTask(workspaceID: "workspace", prompt: "A different request"))
  let replacement = try f.phone.sign(request: altered, grantID: f.grantID)
  #expect(throws: PairingError.invalidData) { try receipt.check(request: replacement, mac: f.mac.publicIdentity, accountScope: f.scope) }
  let wrongPurpose = try f.mac.sign(payload: receipt.encoded(), purpose: .macSnapshot)
  #expect(throws: PairingError.invalidSignature) { try wrongPurpose.verifiedReceipt(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now) }
}

@Test func receiptRevisionsAllowLeaseRenewalButNeverStatusRollback() throws {
  let f = try ReceiptFixture()
  let accepted = try f.receipt(.accepted)
  let renewed = try f.receipt(.accepted, expiresAt: f.now + 31 * 86_400_000)
  try renewed.checkSupersedes(accepted)
  try renewed.checkCurrent(now: f.now + 86_400_000)
  #expect(throws: PairingError.invalidData) { try accepted.checkSupersedes(renewed) }
  #expect(throws: PairingError.invalidData) { try f.receipt(.accepted, message: "Different same-revision content").checkSupersedes(accepted) }
  let uncertain = try f.receipt(.uncertain, revision: 2, updatedAt: f.now + 1)
  try uncertain.checkSupersedes(accepted)
  #expect(throws: PairingError.invalidData) { try f.receipt(.accepted, revision: 3, updatedAt: f.now + 2).checkSupersedes(uncertain) }
  let result = try RequestReceipt.Result(kind: .task, id: "task-1", workspaceID: "workspace")
  let completed = try f.receipt(.completed, revision: 3, updatedAt: f.now + 2, result: result)
  try completed.checkSupersedes(uncertain)
  try f.receipt(.completed, revision: 4, updatedAt: f.now + 3, result: result).checkSupersedes(completed)
  let protected = try f.receipt(.completed, revision: 4, updatedAt: f.now + 3, protectedOutcome: true, result: result)
  try protected.checkSupersedes(completed)
  try f.receipt(.completed, revision: 4, updatedAt: f.now + 3, expiresAt: f.now + 31 * 86_400_000, protectedOutcome: true, result: result).checkSupersedes(protected)
  #expect(throws: PairingError.invalidData) { try f.receipt(.completed, revision: 3, updatedAt: f.now + 2, protectedOutcome: true, result: result).checkSupersedes(completed) }
  #expect(throws: PairingError.invalidData) { try f.receipt(.rejected, revision: 4, updatedAt: f.now + 3).checkSupersedes(completed) }
  #expect(throws: PairingError.invalidData) {
    try f.receipt(.completed, revision: 4, updatedAt: f.now + 3, result: RequestReceipt.Result(kind: .task, id: "another-task")).checkSupersedes(completed)
  }
}

@Test func receiptBoundsAndCanonicalWireCannotBeBypassed() throws {
  let f = try ReceiptFixture()
  let value = try f.receipt(.accepted)
  #expect(throws: PairingError.expired) { try value.checkCurrent(now: value.expiresAt) }
  #expect(throws: PairingError.notYetValid) { try value.checkCurrent(now: f.now - 30001) }
  #expect(throws: PairingError.invalidData) { try f.receipt(.accepted, expiresAt: f.now + 31 * 86_400_000).checkCurrent(now: f.now) }
  #expect(throws: PairingError.invalidData) { try f.receipt(.accepted, revision: 0) }
  #expect(throws: PairingError.invalidData) { try f.receipt(.accepted, message: String(repeating: "🙂", count: 513)) }
  #expect(throws: PairingError.invalidData) { try RequestReceipt.Result(kind: .task, id: " ") }
  let json = try String(decoding: value.encoded(), as: UTF8.self)
  for changed in [
    json.replacingOccurrences(of: "\"version\":1", with: "\"version\":1,\"version\":1"),
    json.replacingOccurrences(of: "\"status\":\"accepted\"", with: "\"status\":\"accepted\",\"result\":null"),
    json.replacingOccurrences(of: "\"status\":\"accepted\"", with: "\"status\":\"executed\""),
  ] {
    #expect(throws: (any Error).self) { try RequestReceipt.decode(Data(changed.utf8)) }
  }
  #expect(try RequestReceipt.decode(value.encoded()) == value)
}

@Test func confirmedPROutcomesMatchTheOriginalActionAndNeverPromoteAQueuedMerge() throws {
  let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "7", number: 42, expectedHead: String(repeating: "a", count: 40))
  for (action, outcome) in [(PullRequestAction.merge, RequestReceipt.Result.PullRequestOutcome.merged), (.merge, .mergeQueued), (.merge, .autoMergeEnabled), (.close, .closed), (.approve, .approved)] {
    let f = try ReceiptFixture(operation: .writePullRequest(action: action, target: target))
    let result = try RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: outcome)
    let receipt = try f.receipt(.completed, result: result)
    let signed = try f.mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
    #expect(try signed.verifiedReceipt(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: f.scope, now: f.now).result?.outcome == outcome)
    #expect(throws: PairingError.invalidData) { try f.receipt(.uncertain, result: result) }
    #expect(throws: PairingError.invalidData) { try RequestReceipt.Result(kind: .task, id: "42", workspaceID: "workspace", outcome: outcome) }
    #expect(throws: PairingError.invalidData) { try RequestReceipt.Result(kind: .pullRequest, id: "42", outcome: outcome) }
    let wrong = try f.receipt(.completed, result: RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "another-workspace", outcome: outcome))
    #expect(throws: PairingError.invalidData) { try wrong.check(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: f.scope) }
  }
  let f = try ReceiptFixture(operation: .writePullRequest(action: .merge, target: target))
  let queued = try f.receipt(.completed, result: RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: .mergeQueued))
  let merged = try f.receipt(.completed, revision: 2, updatedAt: f.now + 1, result: RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: .merged))
  #expect(throws: PairingError.invalidData) { try merged.checkSupersedes(queued) }
  let wrongAction = try f.receipt(.completed, result: RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: .closed))
  #expect(throws: PairingError.invalidData) { try wrongAction.check(request: f.signedRequest, mac: f.mac.publicIdentity, accountScope: f.scope) }
  let nonPR = try ReceiptFixture()
  let wrongOperation = try nonPR.receipt(.completed, result: RequestReceipt.Result(kind: .pullRequest, id: "42", workspaceID: "workspace", outcome: .merged))
  #expect(throws: PairingError.invalidData) { try wrongOperation.check(request: nonPR.signedRequest, mac: nonPR.mac.publicIdentity, accountScope: nonPR.scope) }
}

private struct ReceiptFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()
  let scope = String(repeating: "a", count: 64)
  let now: Int64 = 2_000_000_000_000
  let request: RemoteRequest
  let signedRequest: SignedPayload

  init(operation: RemoteOperation = .startTask(workspaceID: "workspace", prompt: "Inspect tests")) throws {
    request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: scope,
                                createdAt: Date(timeIntervalSince1970: Double(now) / 1000), expiresAt: Date(timeIntervalSince1970: Double(now) / 1000 + operation.maximumLifetime),
                                operation: operation)
    signedRequest = try phone.sign(request: request, grantID: grantID)
  }

  func receipt(_ status: RequestReceipt.Status, revision: Int64 = 1, updatedAt: Int64? = nil, expiresAt: Int64? = nil,
               message: String = "Request status", protectedOutcome: Bool? = nil, result: RequestReceipt.Result? = nil) throws -> RequestReceipt
  {
    try RequestReceipt(requestID: request.requestID, grantID: grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                       wireHash: RequestReceipt.hash(of: signedRequest), requestExpiresAt: Int64((request.expiresAt.timeIntervalSince1970 * 1000).rounded()), revision: revision, status: status, protectedOutcome: protectedOutcome ?? !status.isTerminal, message: message,
                       acceptedAt: now, updatedAt: updatedAt ?? now, expiresAt: expiresAt ?? now + 30 * 86_400_000, result: result)
  }
}
