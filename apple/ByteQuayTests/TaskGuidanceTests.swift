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

struct TaskGuidanceTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let taskID = "11111111-1111-4111-8111-111111111111"
  let turnID = "22222222-2222-4222-8222-222222222222"
  let nextTurnID = "33333333-3333-4333-8333-333333333333"
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let grantID = UUID()

  @Test func composingCannotFollowANewTurnWithoutExplicitlyReplacingTheContext() throws {
    let original = try grant()
    var context = try TaskGuidance(read: read(grant: original), address: address(), grant: original, now: now)
    let refreshed = try read(grant: original, turn: nextTurnID)
    context.observe(read: refreshed, address: address(), grant: original)
    #expect(context.turnID == turnID && context.requiresReview)
    #expect(throws: (any Error).self) { try context.operation(text: "Keep the existing draft", read: refreshed, address: address(), grant: original, now: now) }
    context = try TaskGuidance(read: refreshed, address: address(), grant: original, now: now)
    var text = "Keep the draft and add the edge case"
    let operation = try context.operation(text: text, read: refreshed, address: address(), grant: original, now: now)
    text = "A later edit"
    #expect(operation == .steer(target: .task(taskID: taskID, turnID: nextTurnID), text: "Keep the draft and add the edge case"))
    #expect(text == "A later edit")
  }

  @Test func anInterveningTurnOrStopStaysLatchedEvenWhenOldDisplayDataReturns() throws {
    let original = try grant()
    let initial = try read(grant: original)
    for changed in try [read(grant: original, turn: nextTurnID), read(grant: original, hasTurn: false), read(grant: original, cancellationRequested: true)] {
      var context = try TaskGuidance(read: initial, address: address(), grant: original, now: now)
      context.observe(read: changed, address: address(), grant: original)
      context.observe(read: initial, address: address(), grant: original)
      #expect(context.requiresReview && context.turnID == turnID)
      #expect(!context.matches(read: initial, address: address(), grant: original, now: now))
      #expect(throws: (any Error).self) { try context.operation(text: "Old turn guidance", read: initial, address: address(), grant: original, now: now) }
    }
  }

  @Test func changedOriginOrPairingCannotReuseTheCapturedDraftAuthority() throws {
    let original = try grant()
    let initial = try read(grant: original)
    for changed in try [grant(id: UUID()), grant(scope: String(repeating: "b", count: 64)), grant(status: .revoked), grant(mac: DeviceIdentity()), grant(phone: DeviceIdentity()),
                        grant(macKey: DeviceIdentity().publicIdentity.publicKey), grant(phoneKey: DeviceIdentity().publicIdentity.publicKey)]
    {
      var context = try TaskGuidance(read: initial, address: address(), grant: original, now: now)
      context.observe(read: initial, address: address(), grant: changed)
      context.observe(read: initial, address: address(), grant: original)
      #expect(context.requiresReview && context.macID == mac.id)
      #expect(throws: (any Error).self) { try context.operation(text: "Guidance", read: initial, address: address(), grant: original, now: now) }
    }
    for changed in [ReadAddress(macID: UUID(), query: address().query), ReadAddress(macID: mac.id, query: .task(workspaceID: "other", taskID: taskID)),
                    ReadAddress(macID: mac.id, query: .task(workspaceID: "workspace", taskID: UUID().uuidString))]
    {
      var context = try TaskGuidance(read: initial, address: address(), grant: original, now: now)
      context.observe(read: initial, address: changed, grant: original)
      #expect(context.requiresReview)
      #expect(throws: (any Error).self) { try context.operation(text: "Guidance", read: initial, address: changed, grant: original, now: now) }
    }
    var unverified = try TaskGuidance(read: initial, address: address(), grant: original, now: now)
    unverified.observe(read: initial, address: address(), grant: nil)
    #expect(unverified.requiresReview)
  }

  @Test func cachedUnknownOrDifferentlySignedReadCannotEstablishGuidance() throws {
    let original = try grant()
    var cached = try read(grant: original)
    cached.isCached = true
    var missingSource = try read(grant: original)
    missingSource.sourceGrant = nil
    var wrongSource = try read(grant: original)
    wrongSource.sourceGrant = try grant(id: UUID())
    var unavailable = try read(grant: original)
    unavailable.isUnavailable = true
    for value in [cached, missingSource, wrongSource, unavailable] {
      #expect(throws: (any Error).self) { try TaskGuidance(read: value, address: address(), grant: original, now: now) }
    }
    #expect(throws: (any Error).self) { try TaskGuidance(read: read(grant: original), address: address(), grant: original, now: now.addingTimeInterval(60)) }
    #expect(throws: (any Error).self) { try TaskGuidance(read: read(grant: original), address: address(), grant: original, now: now.addingTimeInterval(-31)) }
  }

  @Test func sameTurnProgressAndGrantLeaseRenewalDoNotRebindTheDraft() throws {
    let original = try grant()
    var context = try TaskGuidance(read: read(grant: original, state: "ACCEPTED"), address: address(), grant: original, now: now)
    let renewed = try grant(expiresAt: 2_000_172_800_000)
    var current = try read(grant: original)
    context.observe(read: current, address: address(), grant: renewed)
    #expect(!context.requiresReview)
    current.isCached = true
    context.observe(read: current, address: address(), grant: renewed)
    #expect(!context.requiresReview && !context.matches(read: current, address: address(), grant: renewed, now: now))
    current.isCached = false
    #expect(!context.matches(read: current, address: address(), grant: renewed, now: now.addingTimeInterval(120)))
    current.generatedAt = now.addingTimeInterval(120)
    context.observe(read: current, address: address(), grant: renewed)
    #expect(!context.requiresReview)
    #expect(try context.operation(text: "Check the boundary", read: current, address: address(), grant: renewed, now: now.addingTimeInterval(120)) ==
      .steer(target: .task(taskID: taskID, turnID: turnID), text: "Check the boundary"))
  }

  @Test func textRemainsExactAndBoundedAtSend() throws {
    let original = try grant()
    let initial = try read(grant: original)
    let context = try TaskGuidance(read: initial, address: address(), grant: original, now: now)
    for text in [" ", String(repeating: "🙂", count: 8193)] {
      #expect(throws: (any Error).self) { try context.operation(text: text, read: initial, address: address(), grant: original, now: now) }
    }
    let text = "  Keep this detail\nwith its spacing.  "
    #expect(try context.operation(text: text, read: initial, address: address(), grant: original, now: now) == .steer(target: .task(taskID: taskID, turnID: turnID), text: text))
  }

  private func address() -> ReadAddress {
    ReadAddress(macID: mac.id, query: .task(workspaceID: "workspace", taskID: taskID))
  }

  private func grant(scope: String = String(repeating: "a", count: 64), id: UUID? = nil, status: PairingGrantStatus = .active,
                     mac: DeviceIdentity? = nil, phone: DeviceIdentity? = nil, macKey: Data? = nil, phoneKey: Data? = nil, expiresAt: Int64 = 2_000_086_400_000) throws -> PairingGrant
  {
    let mac = mac ?? self.mac
    let phone = phone ?? self.phone
    return try PairingGrant(grantID: id ?? grantID, claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: macKey ?? mac.publicIdentity.publicKey,
                            phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phoneKey ?? phone.publicIdentity.publicKey, issuedAt: 2_000_000_000_000,
                            expiresAt: expiresAt, revision: 1, status: status)
  }

  private func read(grant: PairingGrant, turn: String? = nil, hasTurn: Bool = true, state: String = "RUNNING", cancellationRequested: Bool = false) throws -> ReadViewState {
    let currentTurn: [String: Any] = ["turnID": turn ?? turnID, "state": state, "createdAt": 2_000_000_000_000, "startedAt": 2_000_000_000_000,
                                      "elapsedMilliseconds": 0, "cancellationRequested": cancellationRequested, "request": NSNull(), "plan": NSNull(), "planTruncated": false,
                                      "subagents": NSNull(), "subagentsTruncated": false]
    let value: [String: Any] = ["version": 1, "generatedAt": 2_000_000_000_000, "workspaceID": "workspace", "taskID": taskID, "title": "Task", "repository": "sample/app", "agent": "Codex",
                                "state": "OPEN", "taskVersion": 7, "interactive": true, "followUpAvailability": "running", "updatedAt": 2_000_000_000_000,
                                "currentTurn": hasTurn ? currentTurn as Any : NSNull(), "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false,
                                "decisions": [], "decisionsUnavailable": false, "truncated": false]
    let data = try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: address().query)
    return ReadViewState(sourceGrant: grant, data: data, generatedAt: now)
  }
}
