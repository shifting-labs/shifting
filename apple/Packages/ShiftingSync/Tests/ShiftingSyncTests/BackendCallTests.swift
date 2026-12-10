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

private let mac = DeviceIdentity()
private let host = DeviceIdentity()

private func request(_ method: String = "GET", _ path: String = "/agent/providers/status", _ headers: [String: String] = [:]) -> BackendCall.Request {
  BackendCall.Request(method: method, path: path, headers: headers)
}

/// The biggest piece a computer may send, a full body after an 8 KB path, still signs as one payload; the host opens it with the
/// caller's key and no other.
@Test func aFullCallPieceSignsAndOpensOnlyWithItsSendersKey() throws {
  let path = "/agent/tasks?q=" + String(repeating: "a", count: 8192 - 15)
  let headers = ["content-type": "application/json", "idempotency-key": String(repeating: "k", count: 1024)]
  let piece = try BackendCall(callID: UUID(), from: mac.id, to: host.id, part: 0, request: request("POST", path, headers),
                              body: Data(repeating: 0xFF, count: BackendCall.maximumBodyBytes), end: false)
  let signed = try piece.signed(by: mac)
  #expect(try BackendCall.open(signed, publicKey: mac.publicIdentity.publicKey) == piece)
  #expect(throws: PairingError.self) { try BackendCall.open(signed, publicKey: host.publicIdentity.publicKey) }
  // An answer's signature is no call's.
  #expect(throws: PairingError.self) { try BackendAnswer.open(signed, publicKey: mac.publicIdentity.publicKey) }

  let answer = try BackendAnswer(callID: piece.callID, from: host.id, to: mac.id, part: 3, body: Data(repeating: 1, count: BackendAnswer.maximumBodyBytes),
                                 end: true)
  #expect(try BackendAnswer.open(answer.signed(by: host), publicKey: host.publicIdentity.publicKey) == answer)
}

/// A call reaches the backend's own paths only, with the headers the backend reads; anything else is refused before it's signed.
@Test func aCallNamesOnlyTheBackendsOwnPathsAndHeaders() throws {
  func piece(part: Int = 0, _ request: BackendCall.Request? = request(), body: Data? = nil, cancel: Bool = false) throws -> BackendCall {
    try BackendCall(callID: UUID(), from: mac.id, to: host.id, part: part, request: request, body: body, end: true, cancel: cancel)
  }
  _ = try piece(request("DELETE", "/api/workspaces/abc?force=true", ["if-none-match": "\"etag\""]))
  _ = try piece(part: 2, nil, body: Data([1]))
  _ = try piece(part: 5, nil, cancel: true)
  for refused in [request("TRACE"), request("GET", "//evil.example/x"), request("GET", "http://evil.example/x"), request("GET", "/a b"),
                  request("GET", "/a\\b"), request("GET", ""), request("GET", "/" + String(repeating: "a", count: 8192)),
                  request("GET", "/x", ["cookie": "a=b"]), request("GET", "/x", ["content-type": "text/plain\r\nx-evil: 1"]),
                  request("GET", "/x", ["Content-Type": "text/plain"])]
  {
    #expect(throws: PairingError.self) { try piece(refused) }
  }
  // Only the first piece names the request; a cancel carries nothing.
  #expect(throws: PairingError.self) { try piece(nil) }
  #expect(throws: PairingError.self) { try piece(part: 1, request()) }
  #expect(throws: PairingError.self) { try piece(part: 1, nil, body: Data(repeating: 0, count: BackendCall.maximumBodyBytes + 1)) }
  #expect(throws: PairingError.self) { try piece(part: 1, nil, body: Data([1]), cancel: true) }
  #expect(throws: PairingError.self) { try piece(part: 0, request(), cancel: true) }
}

@Test func anAnswerHasItsStatusFirstAndFailsOnlyAsItEnds() throws {
  func answer(part: Int = 0, _ response: BackendAnswer.Response? = .init(status: 200), end: Bool = true, failed: Bool = false) throws -> BackendAnswer {
    try BackendAnswer(callID: UUID(), from: host.id, to: mac.id, part: part, response: response, end: end, failed: failed)
  }
  _ = try answer(.init(status: 304, headers: ["etag": "\"7\"", "content-type": "application/json"]))
  _ = try answer(part: 9, nil, failed: true)
  for refused in [BackendAnswer.Response(status: 99), .init(status: 600), .init(status: 200, headers: ["set-cookie": "a=b"])] {
    #expect(throws: PairingError.self) { try answer(refused) }
  }
  #expect(throws: PairingError.self) { try answer(nil) }
  #expect(throws: PairingError.self) { try answer(part: 1) }
  #expect(throws: PairingError.self) { try answer(part: 1, nil, end: false, failed: true) }
}

@Test func callsAndAnswersTravelAsTheirOwnFrames() throws {
  let call = try BackendCall(callID: UUID(), from: mac.id, to: host.id, part: 0, request: request(), end: true).signed(by: mac)
  let answer = try BackendAnswer(callID: UUID(), from: host.id, to: mac.id, part: 0, response: .init(status: 200), end: true).signed(by: host)
  #expect(try LinkMessage.decode(LinkMessage.call(call).encoded()) == .call(call))
  #expect(try LinkMessage.decode(LinkMessage.answer(answer).encoded()) == .answer(answer))
}

/// The host part takes calls with nothing more, and hands back each answer piece without its sender, which the helper adds.
@Test func theHostPartTakesCallsAndHandsBackAnswerPieces() throws {
  func operation(_ name: String, _ payload: String? = nil) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data((#"{"id":"\#(UUID())","operation":"\#(name)""# + (payload.map { #","payload":\#($0)}"# } ?? "}")).utf8))
      .operation
  }
  let call = UUID()
  guard case .linkCalls = try operation("linkCalls"),
        case let .linkAnswer(piece) = try operation("linkAnswer", #"{"callID":"\#(call)","to":"\#(mac.id)","part":0,"response":{"status":200,"headers":{"etag":"\"1\""}},"body":"aGk=","end":false}"#)
  else { throw HelperError.invalidRequest }
  #expect(try piece.answer(from: host.id) == BackendAnswer(callID: call, from: host.id, to: mac.id, part: 0, response: .init(status: 200, headers: ["etag": "\"1\""]),
                                                           body: Data("hi".utf8), end: false))
  #expect(try operation("linkCalls").isLink && !operation("linkCalls").isControl)
  for (name, payload) in [("linkCalls", "{}"), ("linkAnswer", #"{"callID":"\#(call)","to":"\#(mac.id)","part":0,"response":{"status":700},"end":true}"#),
                          ("linkAnswer", #"{"callID":"\#(call)","to":"\#(mac.id)","part":1,"end":true,"from":"\#(host.id)"}"#),
                          ("linkAnswer", #"{"callID":"\#(call)","to":"\#(mac.id)","part":1,"end":false,"failed":true}"#)]
  {
    #expect(throws: (any Error).self) { try operation(name, payload) }
  }
}

/// Electron hands this computer's helper each piece of a window's call without its sender, which the helper adds, and takes the
/// answers with nothing more.
@Test func aComputerHandsItsHelperCallPiecesAndTakesAnswers() throws {
  func operation(_ name: String, _ payload: String? = nil) throws -> HelperRequest.Operation {
    try JSONDecoder().decode(HelperRequest.self, from: Data((#"{"id":"\#(UUID())","operation":"\#(name)""# + (payload.map { #","payload":\#($0)}"# } ?? "}")).utf8))
      .operation
  }
  let call = UUID()
  guard case .backendAnswers = try operation("backendAnswers"),
        case let .callBackend(piece) = try operation("callBackend", #"{"callID":"\#(call)","to":"\#(host.id)","part":0,"request":{"method":"GET","path":"/hello","headers":{}},"end":true}"#),
        case let .callBackend(cancel) = try operation("callBackend", #"{"callID":"\#(call)","to":"\#(host.id)","part":1,"end":true,"cancel":true}"#)
  else { throw HelperError.invalidRequest }
  #expect(try piece.call(from: mac.id) == BackendCall(callID: call, from: mac.id, to: host.id, part: 0, request: .init(method: "GET", path: "/hello"), end: true))
  #expect(try cancel.call(from: mac.id).cancel)
  #expect(try operation("backendAnswers").isLink && !operation("callBackend", #"{"callID":"\#(call)","to":"\#(host.id)","part":1,"end":true}"#).isControl)
  for (name, payload) in [("backendAnswers", "{}"),
                          ("callBackend", #"{"callID":"\#(call)","to":"\#(host.id)","part":0,"request":{"method":"GET","path":"//evil.example","headers":{}},"end":true}"#),
                          ("callBackend", #"{"callID":"\#(call)","to":"\#(host.id)","part":1,"end":true,"from":"\#(mac.id)"}"#)]
  {
    #expect(throws: (any Error).self) { try operation(name, payload) }
  }
}
