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

struct WorkItemRequestTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)

  @Test func everySourcePreservesExactBindingAndIndependentRevision() throws {
    let sources: [WorkItemSource] = [.local, .issue(issueID: 9_007_199_254_740_993, number: 42, updatedAt: 2_000_000_000_001),
                                     .jira(connectionID: "connection", cloudID: "cloud", issueID: "10042", updatedAt: 2_000_000_000_002)]
    for source in sources {
      let operation = RemoteOperation.startWorkItem(workspaceID: "workspace", workItemID: "work-item", expectedRevision: 9_007_199_254_740_993, source: source)
      let value = try request(operation)
      #expect(operation.maximumLifetime == 300)
      #expect(try RemoteRequest.decode(value.encoded()) == value)
      #expect(throws: RequestError.invalidExpiry) { try request(operation, lifetime: 301) }
      let object = try #require(JSONSerialization.jsonObject(with: value.encoded()) as? [String: Any])
      let wire = try #require(object["operation"] as? [String: Any])
      #expect(Set(wire.keys) == ["kind", "workspaceID", "workItemID", "expectedRevision", "source"])
      #expect(wire["kind"] as? String == "startWorkItem")
    }
  }

  @Test func malformedSourcesCannotExpandTheStartAuthority() throws {
    for source in [WorkItemSource.issue(issueID: 0, number: 42, updatedAt: 0), .issue(issueID: 1, number: 0, updatedAt: 0),
                   .issue(issueID: 1, number: 42, updatedAt: -1), .jira(connectionID: " ", cloudID: "cloud", issueID: "1", updatedAt: 0),
                   .jira(connectionID: "connection", cloudID: String(repeating: "x", count: 257), issueID: "1", updatedAt: 0)]
    {
      #expect(throws: (any Error).self) { try request(.startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 1, source: source)) }
    }
    let value = try request(.startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .local))
    let wire = try String(decoding: value.encoded(), as: UTF8.self)
    for replacement in ["-1", "1.5", "true", "null"] {
      #expect(throws: (any Error).self) { try RemoteRequest.decode(Data(wire.replacingOccurrences(of: "\"expectedRevision\":7", with: "\"expectedRevision\":\(replacement)").utf8)) }
    }
    for source in ["{\"kind\":\"local\",\"issueID\":1}", "{\"kind\":\"other\"}", "{\"kind\":\"issue\",\"issueID\":1,\"number\":2,\"updatedAt\":null}"] {
      #expect(throws: (any Error).self) { try JSONDecoder().decode(WorkItemSource.self, from: Data(source.utf8)) }
    }
    #expect(throws: (any Error).self) { try RemoteRequest.decode(Data(wire.replacingOccurrences(of: "\"kind\":\"local\"", with: "\"kind\":\"local\",\"kind\":\"local\"").utf8)) }
  }

  @Test func anEditedPromptTravelsWithTheSameSourceAuthority() throws {
    let edited = try request(.startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .local, prompt: "Only the cart page"))
    #expect(try RemoteRequest.decode(edited.encoded()) == edited)
    let wire = try #require(JSONSerialization.jsonObject(with: edited.encoded()) as? [String: Any])["operation"] as? [String: Any]
    #expect(wire?["prompt"] as? String == "Only the cart page")
    for prompt in [" \n", String(repeating: "a", count: RemoteRequest.maximumTextBytes + 1)] {
      #expect(throws: (any Error).self) { try request(.startWorkItem(workspaceID: "workspace", workItemID: "item", expectedRevision: 7, source: .local, prompt: prompt)) }
    }
  }

  @Test func workItemReadUsesExactWorkspaceItemAndPhoneCacheIdentity() throws {
    let query = ReadQuery.workItem(workspaceID: "workspace", workItemID: "work-item")
    #expect(try JSONDecoder().decode(ReadQuery.self, from: query.encoded()) == query)
    let macID = UUID(), phoneID = UUID(), scope = String(repeating: "a", count: 64)
    let key = try query.cacheID(accountScope: scope, macID: macID, phoneID: phoneID)
    for other in [ReadQuery.workItem(workspaceID: "other", workItemID: "work-item"), .workItem(workspaceID: "workspace", workItemID: "other"), .workItems(workspaceID: "workspace")] {
      #expect(try key != other.cacheID(accountScope: scope, macID: macID, phoneID: phoneID))
    }
    #expect(try key != query.cacheID(accountScope: scope, macID: UUID(), phoneID: phoneID))
    #expect(throws: (any Error).self) { try ReadQuery.workItem(workspaceID: "workspace", workItemID: " ").encoded() }
    #expect(throws: (any Error).self) { try ReadQuery.workItem(workspaceID: "workspace", workItemID: String(repeating: "x", count: 257)).encoded() }
  }

  private func request(_ operation: RemoteOperation, lifetime: TimeInterval = 300) throws -> RemoteRequest {
    try RemoteRequest(requestID: UUID(), phoneID: UUID(), destinationMacID: UUID(), accountScope: String(repeating: "a", count: 64),
                      createdAt: now, expiresAt: now.addingTimeInterval(lifetime), operation: operation)
  }
}
