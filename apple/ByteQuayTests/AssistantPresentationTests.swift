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

struct AssistantPresentationTests {
  @Test func todayReadsAuthoritativeStatesAndBoundedReferences() throws {
    let data = Data(today.utf8)
    guard case let .assistantToday(value) = try ReadData.decode(data, query: .assistantToday) else { Issue.record("Expected Today"); return }
    #expect(value.items.first?.status == "dismissed")
    #expect(value.items.first?.reference?.workItemID == "work-1")
    #expect(value.attention.first?.state == "ANSWER_REQUIRED")
    #expect(value.attention.first?.reference?.taskID == taskID)
    #expect(value.truncated)
  }

  @Test func rejectsMalformedReferenceScopeAndUnboundedCards() throws {
    #expect(throws: (any Error).self) { try ReadData.decode(Data(today.replacingOccurrences(of: "\"hostingRepositoryID\":2", with: "\"hostingRepositoryID\":null").utf8), query: .assistantToday) }
    #expect(throws: (any Error).self) { try ReadData.decode(Data(today.replacingOccurrences(of: "ANSWER_REQUIRED", with: "invented").utf8), query: .assistantToday) }
    var object = try #require(JSONSerialization.jsonObject(with: Data(today.utf8)) as? [String: Any])
    let items = try #require(object["items"] as? [[String: Any]])
    object["items"] = (0 ..< 21).map { index in var item = items[0]; item["id"] = "work-\(index)"; return item }
    #expect(throws: (any Error).self) { try ReadData.decode(JSONSerialization.data(withJSONObject: object), query: .assistantToday) }
  }

  @Test func messagesKeepProposalResultFailureAndOriginalOrder() throws {
    let json = """
    {"version":1,"generatedAt":2000000000000,"conversation":{"id":"00000000-0000-4000-8000-000000000003","title":"Work","updatedAt":2000000000000,"expiresAt":2000604800000},"truncated":false,"messages":[
      {"id":"draft","kind":"DRAFT","text":"Proposed task","at":2000000000000,"truncated":false,"references":[],"proposal":{"kind":"DRAFT","body":"Stored acceptance criteria","repository":"sample/project","workspaceID":"workspace","workItemID":"work-1","truncated":false}},
      {"id":"result","kind":"RECEIPT","text":"Stopped named turn","at":2000000000001,"truncated":false,"references":[],"result":{"operation":"STOP","outcome":"DONE","detail":"Named turn stopped"}},
      {"id":"failure","kind":"FAILURE","text":"Provider unavailable","at":2000000000002,"truncated":false}
    ]}
    """
    guard case let .messages(value) = try ReadData.decode(Data(json.utf8), query: .messages(conversationID: "00000000-0000-4000-8000-000000000003", limit: 50)) else { Issue.record("Expected messages"); return }
    #expect(value.messages.map(\.kind) == ["DRAFT", "RECEIPT", "FAILURE"])
    #expect(value.messages[0].proposal?.body == "Stored acceptance criteria")
    #expect(value.messages[1].result?.operation == "STOP")
    #expect(throws: (any Error).self) { try ReadData.decode(Data(json.replacingOccurrences(of: "\"outcome\":\"DONE\"", with: "\"outcome\":\"INFERRED\"").utf8), query: .messages(conversationID: "00000000-0000-4000-8000-000000000003", limit: 50)) }
  }

  @Test func referenceRetainsOriginThroughLeaseRenewalAndRejectsReplacedGrant() throws {
    let phone = DeviceIdentity()
    let mac = DeviceIdentity()
    let now = Date(timeIntervalSince1970: 2_000_000_000)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: String(repeating: "a", count: 64), macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                                 phoneID: phone.id, phoneName: "Test Phone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 2_000_000_000_000, expiresAt: 2_000_086_400_000, revision: 1, status: .active)
    let reference = ReadAssistantReference(kind: "task", workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2, taskID: taskID, workItemID: nil, number: nil, title: "Stored title", state: "RUNNING")
    let selected = AssistantReferenceSelection(reference: reference, grant: grant)
    #expect(selected.matches(grant, now: now))
    var renewal = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(grant)) as? [String: Any])
    renewal["expiresAt"] = 2_000_172_800_000 as Int64
    renewal["revision"] = 2
    let renewed = try JSONDecoder().decode(PairingGrant.self, from: JSONSerialization.data(withJSONObject: renewal))
    #expect(selected.matches(renewed, now: now))
    for field in ["grantID", "macID", "phoneID"] {
      var replaced = renewal
      replaced[field] = UUID().uuidString
      let changed = try JSONDecoder().decode(PairingGrant.self, from: JSONSerialization.data(withJSONObject: replaced))
      #expect(!selected.matches(changed, now: now))
    }
    #expect(!selected.matches(nil, now: now))
    #expect(!selected.matches(grant, now: now.addingTimeInterval(86400)))
    let workspace = ReadWorkspace(id: "workspace", name: "Project", repository: "sample/project", watched: true, hostingAccountID: 3, hostingRepositoryID: 2, provider: "github", serverHost: "github.com", lastMetadataSyncAt: nil)
    #expect(!selected.matches(workspace))
    let original = ReadWorkspace(id: "workspace", name: "Project", repository: "sample/project", watched: true, hostingAccountID: 1, hostingRepositoryID: 2,
                                 provider: "github", serverHost: "github.com", lastMetadataSyncAt: nil)
    var catalog = ReadViewState(sourceGrant: grant, data: .catalog(ReadCatalog(version: 1, generatedAt: 2_000_000_000_000, workspaces: [original], circles: [], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0"))),
                                generatedAt: .now)
    #expect(selected.matches(catalog: catalog, alreadyOpened: false))
    catalog.generatedAt = .now.addingTimeInterval(-61)
    #expect(!selected.matches(catalog: catalog, alreadyOpened: false))
    #expect(selected.matches(catalog: catalog, alreadyOpened: true))
    catalog.isCached = true
    #expect(selected.matches(catalog: catalog, alreadyOpened: true))
    catalog.sourceGrant = nil
    #expect(!selected.matches(catalog: catalog, alreadyOpened: true))
    catalog.sourceGrant = renewed
    catalog.isUnavailable = true
    #expect(!selected.matches(catalog: catalog, alreadyOpened: true))
    catalog.isUnavailable = false
    catalog.data = .catalog(ReadCatalog(version: 1, generatedAt: 2_000_000_000_000, workspaces: [workspace], circles: [], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0")))
    #expect(!selected.matches(catalog: catalog, alreadyOpened: true))
    catalog.data = .catalog(ReadCatalog(version: 1, generatedAt: 2_000_000_000_000, workspaces: [], circles: [], truncated: true, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0")))
    #expect(!selected.matches(catalog: catalog, alreadyOpened: true))
  }

  private var taskID: String {
    "00000000-0000-4000-8000-000000000001"
  }

  private var today: String {
    """
    {"version":1,"generatedAt":2000000000000,"day":"2033-05-18","state":"READY","enabled":true,"agendaGeneratedAt":2000000000000,"summary":"Stored agenda","failure":null,"truncated":true,
     "items":[{"id":"work:work-1","title":"Plan","action":"Review","reason":"Stored reason","status":"dismissed","doneText":null,"truncated":false,"reference":{"kind":"workItem","workspaceID":"workspace","hostingAccountID":1,"hostingRepositoryID":2,"workItemID":"work-1","title":"Plan"}}],
     "attention":[{"id":"question:1","title":"Question","message":"Choose a scope","state":"ANSWER_REQUIRED","occurredAt":2000000000000,"expiresAt":2000000300000,"truncated":false,"reference":{"kind":"task","workspaceID":"workspace","hostingAccountID":1,"hostingRepositoryID":2,"taskID":"\(taskID)","title":"Task"}}]}
    """
  }
}
