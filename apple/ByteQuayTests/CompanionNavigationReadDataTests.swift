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

struct CompanionNavigationReadDataTests {
  private let conversationID = "d8d2cb88-1636-48bd-8221-e45d0d3fdf9e"
  private let requestID = "11111111-1111-4111-8111-111111111111"
  private let grantID = "22222222-2222-4222-8222-222222222222"
  private let phoneID = "33333333-3333-4333-8333-333333333333"
  private let macID = "44444444-4444-4444-8444-444444444444"

  @Test(arguments: ["page", "workspace", "task", "pullRequest"])
  func keepsOriginalRecipientAndOnlyTypedNativeTargets(kind: String) throws {
    var origin = navigation(target: target(kind))
    origin["requestID"] = requestID.uppercased()
    guard case let .messages(messages) = try decode(origin), let value = messages.messages.first?.navigation else {
      Issue.record("Expected a typed navigation receipt"); return
    }
    #expect(value.requestID == UUID(uuidString: requestID))
    #expect(value.grantID == UUID(uuidString: grantID))
    #expect(value.phoneID == UUID(uuidString: phoneID))
    #expect(value.macID == UUID(uuidString: macID))
    #expect(value.target.kind == kind)
  }

  @Test func rejectsMixedDestinationsArbitraryRoutesAndInvalidSourceBindings() throws {
    var malformed = target("pullRequest")
    malformed["page"] = "settings"
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
    malformed = target("page")
    malformed["page"] = "/private/worktree"
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
    malformed = target("task")
    malformed["taskID"] = "../../other-task"
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
    malformed = target("pullRequest")
    malformed["hostingAccountID"] = 0
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
    malformed = target("pullRequest")
    malformed["number"] = 2_147_483_648 as Int64
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
    malformed = target("page")
    malformed["kind"] = "url"
    #expect(throws: (any Error).self) { try decode(navigation(target: malformed)) }
  }

  @Test func rejectsMalformedOriginsAndNavigationOnUntrustedMessageKinds() throws {
    var origin = navigation(target: target("page"))
    origin["phoneID"] = "not-a-device"
    #expect(throws: (any Error).self) { try decode(origin) }
    origin = navigation(target: target("page"))
    origin["accountScope"] = String(repeating: "A", count: 64)
    #expect(throws: (any Error).self) { try decode(origin) }
    origin = navigation(target: target("page"))
    #expect(throws: (any Error).self) { try decode(origin, kind: "USER") }
    #expect(throws: (any Error).self) { try decode(origin, kind: "REPLY") }
  }

  private func navigation(target: [String: Any]) -> [String: Any] {
    ["requestID": requestID, "grantID": grantID, "phoneID": phoneID, "macID": macID, "accountScope": String(repeating: "a", count: 64), "target": target]
  }

  private func target(_ kind: String) -> [String: Any] {
    var value: [String: Any] = ["kind": kind, "page": NSNull(), "workspaceID": NSNull(), "section": NSNull(), "taskID": NSNull(),
                                "hostingAccountID": NSNull(), "hostingRepositoryID": NSNull(), "number": NSNull()]
    switch kind {
    case "page": value["page"] = "recent"
    case "workspace": value["workspaceID"] = "workspace"; value["section"] = "workItems"
    case "task": value["workspaceID"] = "workspace"; value["taskID"] = "55555555-5555-4555-8555-555555555555"
    case "pullRequest": value["workspaceID"] = "workspace"; value["hostingAccountID"] = 8; value["hostingRepositoryID"] = 70; value["number"] = 7
    default: break
    }
    return value
  }

  private func decode(_ navigation: [String: Any], kind: String = "RECEIPT") throws -> ReadData {
    let value: [String: Any] = ["version": 1, "generatedAt": 3, "truncated": false,
                                "conversation": ["id": conversationID, "title": "Current work", "updatedAt": 2, "expiresAt": 86_400_000, "runningReplyID": NSNull()],
                                "messages": [["id": "receipt", "kind": kind, "text": "Open requested destination", "at": 2, "truncated": false, "navigation": navigation]]]
    return try ReadData.decode(JSONSerialization.data(withJSONObject: value), query: .messages(conversationID: conversationID, limit: 1))
  }
}
