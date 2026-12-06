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

/// The phone stops waiting for a link answer after a few seconds, so a link request is answered while an iCloud call still runs.
@Test func aLinkRequestIsAnsweredWhileAnICloudCallRuns() async throws {
  let state = #"{"version":1,"enabled":false,"macID":null,"accountScope":null,"macName":null,"macPublicKey":null,"revision":0,"# +
    #""invitation":null,"pendingClaim":null,"grants":[]}"#
  let (iCloud, link) = (UUID(), UUID())
  let lines = ["cloudCheck", "linkInbox"].enumerated().map { index, operation in
    #"{"id":"\#(index == 0 ? iCloud : link)","operation":"\#(operation)","payload":{"state":\#(state)}}"# + "\n"
  }
  let (bytes, input) = AsyncStream.makeStream(of: UInt8.self)
  let (iCloudReturns, returnICloud) = AsyncStream.makeStream(of: Void.self)
  let answered = Answers()
  let serving = Task {
    try await HelperInput.serve(bytes, perform: { request in
      if !request.operation.isLink {
        for await _ in iCloudReturns {
          break
        }
      }
      return HelperResponse(id: request.id, status: .ok)
    }, reply: { await answered.add($0.id) })
  }
  lines.joined().utf8.forEach { input.yield($0) }
  let deadline = ContinuousClock.now + .seconds(5)
  while await answered.ids.isEmpty, ContinuousClock.now < deadline {
    try await Task.sleep(for: .milliseconds(10))
  }
  #expect(await answered.ids == [link])
  returnICloud.yield()
  input.finish()
  try await serving.value
  #expect(await answered.ids == [link, iCloud])
}

private actor Answers {
  private(set) var ids: [UUID?] = []

  func add(_ id: UUID?) {
    ids.append(id)
  }
}

/// Electron sets the Remote server with a host as the invite line names it and, once, the code; anything else is refused.
@Test func serverOperationsTakeOnlyAHostAndItsCode() throws {
  func decode(_ json: String) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data(json.utf8)).operation
  }
  let id = UUID().uuidString
  guard case let .configureServer(host, invite) = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":{"host":"shifting.example.com","invite":"ABCD-EFGH-JKLM-NPQR"}}"#)
  else { throw HelperError.invalidRequest }
  #expect(host == "shifting.example.com" && invite == "ABCD-EFGH-JKLM-NPQR")
  guard case .configureServer("localhost:8443", nil) = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":{"host":"localhost:8443"}}"#),
        case .configureServer(nil, nil) = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":{}}"#),
        case .serverStatus = try decode(#"{"id":"\#(id)","operation":"serverStatus"}"#)
  else { throw HelperError.invalidRequest }
  #expect(try decode(#"{"id":"\#(id)","operation":"serverStatus"}"#).isLink)
  for payload in [#"{"host":"Shifting.Example.com"}"#, #"{"invite":"ABCD-EFGH-JKLM-NPQR"}"#, #"{"host":"a.example","invite":"ABCD-EFGH-JKLM-NPQ1"}"#,
                  #"{"host":"a.example","more":1}"#]
  {
    #expect(throws: (any Error).self) { try decode(#"{"id":"\#(id)","operation":"configureServer","payload":\#(payload)}"#) }
  }
  #expect(throws: (any Error).self) { try decode(#"{"id":"\#(id)","operation":"serverStatus","payload":{}}"#) }
}
