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
// swiftformat:options --ifdef no-indent
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Security)
import CryptoKit
import Security
#endif

/// One connection to the server, as text frames and pings, so tests can stand in for the network.
public protocol ServerSocket: AnyObject, Sendable {
  func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void)
  func receive(_ completion: @escaping @Sendable (Result<String, any Error>) -> Void)
  func ping(_ completion: @escaping @Sendable ((any Error)?) -> Void)
  /// The code the server closed with, as 4403, once the connection has ended.
  var closeCode: Int? { get }
  /// With a pin, the SHA-256 of the key the server showed, in hex, whether or not it matched.
  var serverKey: String? { get }
  func close()
}

/// `URLSessionWebSocketTask` as a `ServerSocket`. With a pin, a server on a private address is accepted on its own certificate
/// only when its key's hash starts with the pin, before anything is sent. Linux's Foundation doesn't show a server's certificate,
/// so there a pinned server is never accepted.
public final class WebSocketTaskSocket: ServerSocket, @unchecked Sendable {
  private let task: URLSessionWebSocketTask
  private let check: KeyCheck?
  private let session: URLSession
  #if canImport(FoundationNetworking)
  /// The frame on its way, in pieces; receives come one at a time, so its pieces do too.
  private var pieces = FramePieces()
  #endif

  public init(url: URL, pin: String? = nil) {
    check = pin.map(KeyCheck.init(pin:))
    #if canImport(Security)
    session = check.map { URLSession(configuration: .ephemeral, delegate: $0, delegateQueue: nil) } ?? .shared
    task = session.webSocketTask(with: url)
    #else
    session = .shared
    // Linux's Foundation asks for Connection: keep-alive, which newer curl sends in place of the Upgrade a WebSocket handshake
    // needs, so servers refuse it.
    var request = URLRequest(url: url)
    request.setValue("Upgrade", forHTTPHeaderField: "Connection")
    task = session.webSocketTask(with: request)
    #endif
    task.maximumMessageSize = 6 * 1024 * 1024
    #if canImport(Security)
    task.resume()
    #else
    // Nothing here can check a pin, so a pinned server is refused: the connection ends before it starts.
    if check == nil {
      task.resume()
    } else {
      task.cancel(with: .normalClosure, reason: nil)
    }
    #endif
  }

  public func send(_ text: String, completion: @escaping @Sendable ((any Error)?) -> Void) {
    task.send(.string(text)) { completion($0) }
  }

  public func receive(_ completion: @escaping @Sendable (Result<String, any Error>) -> Void) {
    task.receive { result in
      switch result {
      #if canImport(FoundationNetworking)
      case let .success(.string(piece)):
        if let frame = self.pieces.take(piece) {
          completion(.success(frame))
        } else if self.pieces.count > self.task.maximumMessageSize {
          completion(.failure(URLError(.dataLengthExceedsMaximum)))
        } else {
          self.receive(completion)
        }
      #else
      case let .success(.string(text)): completion(.success(text))
      #endif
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

  public var serverKey: String? {
    check?.seen
  }

  public func close() {
    task.cancel(with: .normalClosure, reason: nil)
    if check != nil {
      session.finishTasksAndInvalidate()
    }
  }

  #if canImport(Security)
  /// The SHA-256 of a certificate's key as X.509 SubjectPublicKeyInfo, in hex, as the server's setup line counts it.
  public static func keyHash(of certificate: SecCertificate) -> String? {
    // ponytail: P-256 keys only, as the launch script makes; parse the certificate's own key info if another kind is needed.
    guard let key = SecCertificateCopyKey(certificate), let raw = SecKeyCopyExternalRepresentation(key, nil) as Data?,
          let info = try? P256.Signing.PublicKey(x963Representation: raw).derRepresentation else { return nil }
    return SHA256.hash(data: info).map { String(format: "%02X", $0) }.joined()
  }
  #endif
}

/// Whole server frames from the pieces Linux's Foundation hands over. It passes on what each of libcurl's 4 KB reads brought of a
/// frame as a message of its own, so a frame that didn't come in one read arrives as several pieces, in order, none with two
/// frames. Every server frame is one JSON object, whole once its outermost brace closes. The server writes frames in ASCII, so no
/// piece splits a character, which would stop Foundation.
struct FramePieces {
  private var held = ""
  private var depth = 0
  private var quoted = false
  private var escaped = false

  /// The bytes held for a frame still coming.
  var count: Int {
    held.utf8.count
  }

  /// The frame this piece ends, if it ends one.
  mutating func take(_ piece: String) -> String? {
    for byte in piece.utf8 {
      if escaped {
        escaped = false
      } else if quoted {
        if byte == UInt8(ascii: "\\") {
          escaped = true
        } else if byte == UInt8(ascii: "\"") {
          quoted = false
        }
      } else if byte == UInt8(ascii: "\"") {
        quoted = true
      } else if byte == UInt8(ascii: "{") {
        depth += 1
      } else if byte == UInt8(ascii: "}") {
        depth -= 1
      }
    }
    held += piece
    guard depth <= 0 else { return nil }
    defer {
      held = ""
      depth = 0
    }
    return held
  }
}

private final class KeyCheck: NSObject, URLSessionDelegate, @unchecked Sendable {
  private let pin: String
  private let lock = NSLock()
  private var key: String?

  init(pin: String) {
    self.pin = pin
  }

  var seen: String? {
    lock.withLock { key }
  }

  #if canImport(Security)
  func urlSession(_: URLSession, didReceive challenge: URLAuthenticationChallenge,
                  completionHandler: @escaping @Sendable (URLSession.AuthChallengeDisposition, URLCredential?) -> Void)
  {
    guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust, let trust = challenge.protectionSpace.serverTrust,
          let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first, let hash = WebSocketTaskSocket.keyHash(of: leaf)
    else {
      completionHandler(.cancelAuthenticationChallenge, nil)
      return
    }
    lock.withLock { key = hash }
    if hash.hasPrefix(pin) {
      completionHandler(.useCredential, URLCredential(trust: trust))
    } else {
      completionHandler(.cancelAuthenticationChallenge, nil)
    }
  }
  #endif
}
