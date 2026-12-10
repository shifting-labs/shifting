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

public extension SignaturePurpose {
  static let backendCall = SignaturePurpose("backendCall")
  static let backendAnswer = SignaturePurpose("backendAnswer")
}

/// One piece of a call from a computer of an account to another one's backend, as a task host's, through their Remote server: the
/// first piece names the request, and a body follows in pieces of at most `maximumBodyBytes`, so neither a big call nor its answer
/// needs one envelope. The computer that sends a piece signs it, and it names both computers, so the server can't pass one off as
/// another's. Only computers send them: a phone keeps to its typed requests and reads.
public struct BackendCall: Codable, Equatable, Sendable {
  /// A piece's body, whose base64 stays inside a signed payload's 256 KB with room for the request.
  // ponytail: a body is base64'd three times on its way (payload, frame, envelope), about 2.4 times its size, for 2–4 MB/s through a
  // server on the same machine; binary envelopes or a wider window if big diffs feel slow.
  public static let maximumBodyBytes = 160 * 1024
  public static let methods: Set<String> = ["GET", "POST", "PUT", "PATCH", "DELETE"]
  /// The headers the backend reads besides its session, which the host adds itself.
  public static let headers: Set<String> = ["accept", "content-type", "idempotency-key", "if-none-match", "x-attachment-name"]

  public struct Request: Codable, Equatable, Sendable {
    public let method: String
    /// The backend's path with its query, as `/agent/providers/status`.
    public let path: String
    public let headers: [String: String]

    public init(method: String, path: String, headers: [String: String] = [:]) {
      self.method = method
      self.path = path
      self.headers = headers
    }
  }

  public let version: Int
  public let callID: UUID
  public let from: UUID
  public let to: UUID
  /// 0 for the piece that opens the call, the only one with its request.
  public let part: Int
  public let request: Request?
  public let body: Data?
  /// The call's body is complete, so the host calls its backend.
  public let end: Bool
  /// The caller stopped waiting, as when a page closes a task's stream, so the host stops its backend call.
  public let cancel: Bool

  public init(callID: UUID, from: UUID, to: UUID, part: Int, request: Request? = nil, body: Data? = nil, end: Bool, cancel: Bool = false) throws {
    version = 1
    self.callID = callID
    self.from = from
    self.to = to
    self.part = part
    self.request = request
    self.body = body
    self.end = end
    self.cancel = cancel
    try validate()
  }

  public func signed(by identity: DeviceIdentity) throws -> SignedPayload {
    try identity.sign(payload: PairingCodec.encode(self), purpose: .backendCall)
  }

  public static func open(_ signed: SignedPayload, publicKey: Data) throws -> BackendCall {
    let call = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: publicKey, purpose: .backendCall),
                                       maximumBytes: SignedPayload.maximumPayloadBytes)
    try call.validate()
    return call
  }

  func validate() throws {
    guard version == 1 else { throw PairingError.unsupportedVersion }
    guard (0 ... 1_000_000).contains(part), (part == 0) == (request != nil), (body?.count ?? 0) <= Self.maximumBodyBytes else { throw PairingError.invalidData }
    if cancel {
      guard part > 0, body == nil else { throw PairingError.invalidData }
    }
    if let request {
      guard Self.methods.contains(request.method), Self.isPath(request.path),
            Self.areHeaders(request.headers, allowed: Self.headers) else { throw PairingError.invalidData }
    }
  }

  /// A path on the backend itself, never another address: one slash first, then visible ASCII, as a URL's path and query are.
  static func isPath(_ path: String) -> Bool {
    path.utf8.count <= 8192 && path.hasPrefix("/") && !path.hasPrefix("//") && path.utf8.allSatisfy { (0x21 ... 0x7E).contains($0) && $0 != 0x5C }
  }

  static func areHeaders(_ headers: [String: String], allowed: Set<String>) -> Bool {
    headers.allSatisfy { name, value in
      allowed.contains(name) && value.utf8.count <= 1024 && !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)
    }
  }
}

/// One piece of a task host backend's answer to a computer's call: the first piece has the status and headers, and the body
/// follows in pieces as it comes, so an answer that keeps coming, as a task's steps do, reaches the caller as each part arrives.
public struct BackendAnswer: Codable, Equatable, Sendable {
  public static let maximumBodyBytes = BackendCall.maximumBodyBytes
  /// The headers a caller reads.
  public static let headers: Set<String> = ["content-type", "etag"]

  public struct Response: Codable, Equatable, Sendable {
    public let status: Int
    public let headers: [String: String]

    public init(status: Int, headers: [String: String] = [:]) {
      self.status = status
      self.headers = headers
    }
  }

  public let version: Int
  public let callID: UUID
  public let from: UUID
  public let to: UUID
  public let part: Int
  /// The first piece's: the backend's status and headers, or 502 when the host couldn't reach its backend.
  public let response: Response?
  public let body: Data?
  /// The answer is complete; an event stream's only once the stream ends.
  public let end: Bool
  /// It ends without the rest of its body, so the caller doesn't take what came for the whole.
  public let failed: Bool

  public init(callID: UUID, from: UUID, to: UUID, part: Int, response: Response? = nil, body: Data? = nil, end: Bool, failed: Bool = false) throws {
    version = 1
    self.callID = callID
    self.from = from
    self.to = to
    self.part = part
    self.response = response
    self.body = body
    self.end = end
    self.failed = failed
    try validate()
  }

  public func signed(by identity: DeviceIdentity) throws -> SignedPayload {
    try identity.sign(payload: PairingCodec.encode(self), purpose: .backendAnswer)
  }

  public static func open(_ signed: SignedPayload, publicKey: Data) throws -> BackendAnswer {
    let answer = try PairingCodec.decode(Self.self, from: signed.verify(publicKey: publicKey, purpose: .backendAnswer),
                                         maximumBytes: SignedPayload.maximumPayloadBytes)
    try answer.validate()
    return answer
  }

  func validate() throws {
    guard version == 1 else { throw PairingError.unsupportedVersion }
    guard (0 ... 1_000_000).contains(part), (part == 0) == (response != nil), (body?.count ?? 0) <= Self.maximumBodyBytes, !failed || end
    else { throw PairingError.invalidData }
    if let response {
      guard (100 ... 599).contains(response.status), BackendCall.areHeaders(response.headers, allowed: Self.headers) else { throw PairingError.invalidData }
    }
  }
}

/// One piece of an answer as the host part hands it to its helper, which sends it as this computer's.
public struct HelperAnswer: Decodable, Sendable {
  public let callID: UUID
  public let to: UUID
  public let part: Int
  public let response: BackendAnswer.Response?
  public let body: Data?
  public let end: Bool
  public let failed: Bool?

  public func answer(from: UUID) throws -> BackendAnswer {
    try BackendAnswer(callID: callID, from: from, to: to, part: part, response: response, body: body, end: end, failed: failed ?? false)
  }
}

/// One piece of a call as Electron hands it to this computer's helper, which sends it as this computer's.
public struct HelperCall: Decodable, Sendable {
  public let callID: UUID
  public let to: UUID
  public let part: Int
  public let request: BackendCall.Request?
  public let body: Data?
  public let end: Bool
  public let cancel: Bool?

  public func call(from: UUID) throws -> BackendCall {
    try BackendCall(callID: callID, from: from, to: to, part: part, request: request, body: body, end: end, cancel: cancel ?? false)
  }
}
