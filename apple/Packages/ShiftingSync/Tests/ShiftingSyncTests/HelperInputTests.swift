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

/// Electron sets the Remote server with an address as the setup line names it, who joins and, for the admin, the code; it
/// retries and decides with nothing else. Anything more is refused.
@Test func serverOperationsTakeAnAddressAndWhoJoins() throws {
  func decode(_ json: String) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data(json.utf8)).operation
  }
  func operation(_ name: String, _ payload: String? = nil) throws -> HelperRequest.Operation {
    try decode(#"{"id":"\#(UUID())","operation":"\#(name)""# + (payload.map { #","payload":\#($0)}"# } ?? "}"))
  }
  let setup = #"{"host":"10.0.4.20","fingerprint":"7F3A-91C2","setupCode":"ABCD-EFGH-JKLM-NPQR","email":"admin@example.com","name":"Studio Mac"}"#
  guard case let .configureServer(host, fingerprint, setupCode, email, name) = try operation("configureServer", setup) else { throw HelperError.invalidRequest }
  #expect(host == "10.0.4.20" && fingerprint == "7F3A-91C2" && setupCode == "ABCD-EFGH-JKLM-NPQR" && email == "admin@example.com" && name == "Studio Mac")
  let mac = UUID()
  guard case .configureServer("localhost:8443", nil, nil, "jane@example.com", "Jane’s MacBook Pro") =
    try operation("configureServer", #"{"host":"localhost:8443","email":"jane@example.com","name":"Jane’s MacBook Pro"}"#),
    case .configureServer(nil, nil, nil, nil, nil) = try operation("configureServer", "{}"),
    case .serverStatus = try operation("serverStatus"), case .serverRetry = try operation("serverRetry"),
    case .serverDecide(mac, "remove") = try operation("serverDecide", #"{"macID":"\#(mac)","choice":"remove"}"#)
  else { throw HelperError.invalidRequest }
  #expect(try operation("serverRetry").isLink && operation("serverDecide", #"{"macID":"\#(mac)","choice":"approve"}"#).isLink)
  for payload in [#"{"host":"Shifting.Example.com","email":"a@b","name":"Mac"}"#, #"{"email":"a@b"}"#, #"{"host":"a.example","name":"Mac"}"#,
                  #"{"host":"a.example","email":"a.b","name":"Mac"}"#, #"{"host":"a.example","email":"a@b","name":" "}"#,
                  #"{"host":"a.example","email":"a@b","name":"Mac","setupCode":"ABCD-EFGH-JKLM-NPQ1"}"#,
                  #"{"host":"a.example","email":"a@b","name":"Mac","fingerprint":"7f3a-91c2"}"#, #"{"fingerprint":"7F3A-91C2"}"#,
                  #"{"host":"a.example","email":"a@b","name":"Mac","more":1}"#]
  {
    #expect(throws: (any Error).self) { try operation("configureServer", payload) }
  }
  for (name, payload) in [("serverStatus", "{}"), ("serverRetry", "{}"), ("serverDecide", #"{"macID":"\#(mac)","choice":"ban"}"#),
                          ("serverDecide", #"{"macID":"\#(mac)"}"#), ("serverDecide", #"{"macID":"\#(mac)","choice":"approve","more":1}"#)]
  {
    #expect(throws: (any Error).self) { try operation(name, payload) }
  }
}

/// The sleep permission takes allow or remove and a plain user name, which goes into a root-owned sudoers rule, and never
/// waits behind iCloud. A name that could add a line, quote or path to that rule is refused.
@Test func sleepPermissionTakesAnActionAndAPlainUserName() throws {
  func operation(_ payload: String) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data(#"{"id":"\#(UUID())","operation":"sleepPermission","payload":\#(payload)}"#.utf8)).operation
  }
  guard case .sleepPermission(true, "jack.chen") = try operation(#"{"action":"allow","user":"jack.chen"}"#),
        case .sleepPermission(false, "_admin-2") = try operation(#"{"action":"remove","user":"_admin-2"}"#)
  else { throw HelperError.invalidRequest }
  #expect(try operation(#"{"action":"allow","user":"jack.chen"}"#).isLink)
  for payload in [#"{"action":"allow","user":"jack\n"}"#, #"{"action":"allow","user":"jack\nALL ALL=(ALL) ALL"}"#, #"{"action":"allow","user":"jack'x"}"#,
                  #"{"action":"allow","user":"Jack"}"#, #"{"action":"allow","user":""}"#, #"{"action":"allow","user":"a/b"}"#,
                  #"{"action":"allow","user":"abcdefghijklmnopqrstuvwxyz0123456"}"#, #"{"action":"grant","user":"jack"}"#,
                  #"{"action":"allow"}"#, #"{"action":"allow","user":"jack","more":1}"#]
  {
    #expect(throws: (any Error).self) { try operation(payload) }
  }
}
