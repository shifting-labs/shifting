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

/// One connection to the server, as text frames and pings, so tests can stand in for the network.
public protocol ServerSocket: AnyObject, Sendable {
  func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void)
  func receive(_ completion: @escaping @Sendable (Result<String, any Error>) -> Void)
  func ping(_ completion: @escaping @Sendable ((any Error)?) -> Void)
  /// The code the server closed with, as 4403, once the connection has ended.
  var closeCode: Int? { get }
  func close()
}

/// `URLSessionWebSocketTask` as a `ServerSocket`.
public final class WebSocketTaskSocket: ServerSocket, @unchecked Sendable {
  private let task: URLSessionWebSocketTask

  public init(url: URL, session: URLSession = .shared) {
    task = session.webSocketTask(with: url)
    task.maximumMessageSize = 6 * 1024 * 1024
    task.resume()
  }

  public func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void) {
    task.send(.string(text)) { completion($0) }
  }

  public func receive(_ completion: @escaping @Sendable (Result<String, any Error>) -> Void) {
    task.receive { result in
      switch result {
      case let .success(.string(text)): completion(.success(text))
      case .success: completion(.failure(URLError(.cannotParseResponse)))
      case let .failure(error): completion(.failure(error))
      }
    }
  }

  public func ping(_ completion: @escaping @Sendable ((any Error)?) -> Void) {
    task.sendPing { completion($0) }
  }

  public var closeCode: Int? {
    task.closeCode == .invalid ? nil : task.closeCode.rawValue
  }

  public func close() {
    task.cancel(with: .normalClosure, reason: nil)
  }
}
