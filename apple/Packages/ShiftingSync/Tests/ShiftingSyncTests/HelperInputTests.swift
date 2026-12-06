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

/// An answer to a line that is not a request carries no id, so it is paired by order and waits for read results still publishing.
@Test func anAnswerToABadLineWaitsForReadResultsStillPublishing() async throws {
  let state = #"{"version":1,"enabled":false,"macID":null,"accountScope":null,"macName":null,"macPublicKey":null,"revision":0,"# +
    #""invitation":null,"pendingClaim":null,"grants":[]}"#
  let phone = DeviceIdentity()
  let interest = try ReadInterest(grantID: UUID(), phoneID: phone.id, destinationMacID: UUID(), accountScope: String(repeating: "a", count: 64),
                                  createdAt: 1_800_000_000_000, expiresAt: 1_800_000_300_000, query: .catalog)
  let signed = try String(decoding: JSONEncoder().encode(phone.sign(interest: interest)), as: UTF8.self)
  let publish = UUID()
  let lines = #"{"id":"\#(publish)","operation":"publishReadResult","payload":{"state":\#(state),"# +
    #""source":{"epoch":"\#(UUID())","revision":1},"request":\#(signed),"status":"failed"}}"# + "\n{}\n"
  let (bytes, input) = AsyncStream.makeStream(of: UInt8.self)
  let (published, finishPublishing) = AsyncStream.makeStream(of: Void.self)
  let answered = Answers()
  let serving = Task {
    try await HelperInput.serve(bytes, perform: { request in
      for await _ in published {
        break
      }
      return HelperResponse(id: request.id, status: .ok)
    }, reply: { await answered.add($0.id) })
  }
  lines.utf8.forEach { input.yield($0) }
  input.finish()
  let deadline = ContinuousClock.now + .milliseconds(300)
  while await answered.ids.isEmpty, ContinuousClock.now < deadline {
    try await Task.sleep(for: .milliseconds(10))
  }
  finishPublishing.yield()
  try await serving.value
  #expect(await answered.ids == [publish, nil])
}

private actor Answers {
  private(set) var ids: [UUID?] = []

  func add(_ id: UUID?) {
    ids.append(id)
  }
}

/// Electron sets the Remote server with a host as the invite line names it and, once, the code; anything else is refused.
@Test func serverOperationsTakeAHostAndWhoJoins() throws {
  func decode(_ json: String) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data(json.utf8)).operation
  }
  let id = UUID().uuidString
  let setup = #"{"host":"shifting.example.com","setupCode":"ABCD-EFGH-JKLM-NPQR","email":"admin@example.com","name":"Studio Mac"}"#
  guard case let .configureServer(host, setupCode, email, name) = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":\#(setup)}"#)
  else { throw HelperError.invalidRequest }
  #expect(host == "shifting.example.com" && setupCode == "ABCD-EFGH-JKLM-NPQR" && email == "admin@example.com" && name == "Studio Mac")
  let ask = #"{"host":"localhost:8443","email":"jane@example.com","name":"Jane’s MacBook Pro"}"#
  guard case .configureServer("localhost:8443", nil, "jane@example.com", "Jane’s MacBook Pro") = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":\#(ask)}"#),
        case .configureServer(nil, nil, nil, nil) = try decode(#"{"id":"\#(id)","operation":"configureServer","payload":{}}"#),
        case .serverStatus = try decode(#"{"id":"\#(id)","operation":"serverStatus"}"#)
  else { throw HelperError.invalidRequest }
  #expect(try decode(#"{"id":"\#(id)","operation":"serverStatus"}"#).isLink)
  for payload in [#"{"host":"Shifting.Example.com","email":"a@b","name":"Mac"}"#, #"{"email":"a@b"}"#, #"{"host":"a.example","name":"Mac"}"#,
                  #"{"host":"a.example","email":"a.b","name":"Mac"}"#, #"{"host":"a.example","email":"a@b","name":" "}"#,
                  #"{"host":"a.example","email":"a@b","name":"Mac","setupCode":"ABCD-EFGH-JKLM-NPQ1"}"#,
                  #"{"host":"a.example","email":"a@b","name":"Mac","more":1}"#]
  {
    #expect(throws: (any Error).self) { try decode(#"{"id":"\#(id)","operation":"configureServer","payload":\#(payload)}"#) }
  }
  #expect(throws: (any Error).self) { try decode(#"{"id":"\#(id)","operation":"serverStatus","payload":{}}"#) }
}
