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
import os

struct StubResponse {
  var status = 200
  var body: Data
  var headers: [String: String] = [:]
  /// Fails the request with this network error instead of answering.
  var failure: URLError.Code?

  init(failure: URLError.Code) {
    body = Data()
    self.failure = failure
  }

  init(status: Int = 200, json: String, headers: [String: String] = [:]) {
    self.status = status
    body = Data(json.utf8)
    self.headers = headers
  }
}

struct StubRequest: Sendable {
  let url: String
  let method: String
  let authorization: String?
  let body: Data?
  var range: String?
  var ifNoneMatch: String?

  var json: [String: Any]? {
    body.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
  }
}

/// Answers requests without a network. Each test routes by its own bearer token, so suites running in parallel stay
/// apart, and asserts on the recorded requests afterwards: an expectation inside a handler would run outside the test.
final class HostingStub: URLProtocol {
  private static let routes = OSAllocatedUnfairLock(initialState: [String: @Sendable (StubRequest) -> StubResponse]())
  private static let log = OSAllocatedUnfairLock(initialState: [String: [StubRequest]]())

  static var session: URLSession {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [HostingStub.self]
    return URLSession(configuration: configuration)
  }

  /// Answers requests carrying this bearer token; a fresh token by default.
  @discardableResult
  static func route(token: String = UUID().uuidString, _ handler: @escaping @Sendable (StubRequest) -> StubResponse) -> String {
    routes.withLock { $0[token] = handler }
    log.withLock { $0[token] = [] }
    return token
  }

  static func requests(_ token: String) -> [StubRequest] {
    log.withLock { $0[token] ?? [] }
  }

  static func forget(_ token: String) {
    _ = routes.withLock { $0.removeValue(forKey: token) }
    _ = log.withLock { $0.removeValue(forKey: token) }
  }

  override class func canInit(with _: URLRequest) -> Bool {
    true
  }

  override class func canonicalRequest(for request: URLRequest) -> URLRequest {
    request
  }

  override func startLoading() {
    guard let url = request.url else { return }
    let authorization = request.value(forHTTPHeaderField: "Authorization")
    let token = authorization.map { String($0.dropFirst("Bearer ".count)) } ?? ""
    guard let handler = Self.routes.withLock({ $0[token] }) else {
      client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
      return
    }
    let recorded = StubRequest(url: url.absoluteString, method: request.httpMethod ?? "GET", authorization: authorization, body: Self.body(of: request),
                               range: request.value(forHTTPHeaderField: "Range"), ifNoneMatch: request.value(forHTTPHeaderField: "If-None-Match"))
    Self.log.withLock { $0[token, default: []].append(recorded) }
    let response = handler(recorded)
    if let failure = response.failure {
      client?.urlProtocol(self, didFailWithError: URLError(failure))
      return
    }
    var headers = response.headers
    headers["Content-Type"] = "application/json"
    let http = HTTPURLResponse(url: url, statusCode: response.status, httpVersion: "HTTP/1.1", headerFields: headers)!
    client?.urlProtocol(self, didReceive: http, cacheStoragePolicy: .notAllowed)
    client?.urlProtocol(self, didLoad: response.body)
    client?.urlProtocolDidFinishLoading(self)
  }

  override func stopLoading() {}

  /// URLSession moves a request body into a stream before protocols see it.
  private static func body(of request: URLRequest) -> Data? {
    if let body = request.httpBody {
      return body
    }
    guard let stream = request.httpBodyStream else { return nil }
    stream.open()
    defer { stream.close() }
    var data = Data()
    var buffer = [UInt8](repeating: 0, count: 4096)
    while stream.hasBytesAvailable {
      let count = stream.read(&buffer, maxLength: buffer.count)
      guard count > 0 else { break }
      data.append(buffer, count: count)
    }
    return data
  }
}
