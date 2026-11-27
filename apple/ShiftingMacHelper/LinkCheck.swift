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
import ShiftingSync
import Foundation
import Network

/// `--check-link`: loads or makes this Mac's link identity and completes one TLS 1.3 round trip with it over loopback, seeing
/// the certificate the hello and welcome sign, so a signed build is checked without a phone. An identity it made is removed.
enum LinkCheck {
  private final class Run: @unchecked Sendable {
    let lock = NSLock()
    var observed: Data?
    var continuation: CheckedContinuation<Bool, Never>?

    func finish(_ passed: Bool) {
      lock.lock()
      let waiting = continuation
      continuation = nil
      lock.unlock()
      waiting?.resume(returning: passed)
    }

    func observe(_ certificate: Data) {
      lock.lock()
      observed = certificate
      lock.unlock()
    }

    func saw(_ certificate: Data) -> Bool {
      lock.lock()
      defer { lock.unlock() }
      return observed == certificate
    }
  }

  static func run() async -> Bool {
    let existed = LinkIdentity.exists()
    defer {
      if !existed {
        LinkIdentity.remove()
      }
    }
    guard let (identity, certificate) = try? LinkIdentity.loadOrCreate(), let parameters = LinkTLS.serverParameters(identity: identity),
          let listener = try? NWListener(using: parameters), let nonce = try? LinkProtocol.nonce(),
          let frame = try? LinkFrames.encode(.challenge(nonce)) else { return false }
    let queue = DispatchQueue(label: "io.github.shifting-labs.shifting.companion.link-check")
    let run = Run()
    let passed = await withCheckedContinuation { continuation in
      run.continuation = continuation
      listener.newConnectionHandler = { connection in
        connection.start(queue: queue)
        connection.send(content: frame, completion: .idempotent)
      }
      listener.stateUpdateHandler = { state in
        if case .failed = state {
          run.finish(false)
        }
        guard case .ready = state, let port = listener.port else { return }
        let client = NWConnection(host: "127.0.0.1", port: port, using: LinkTLS.clientParameters { run.observe($0) })
        client.stateUpdateHandler = { state in
          if case .failed = state {
            run.finish(false)
          }
        }
        client.start(queue: queue)
        client.receive(minimumIncompleteLength: frame.count, maximumLength: frame.count) { data, _, _, _ in
          var frames = LinkFrames()
          run.finish((try? frames.receive(data ?? Data())) == [.challenge(nonce)] && run.saw(certificate))
          client.cancel()
        }
      }
      listener.start(queue: queue)
      queue.asyncAfter(deadline: .now() + 10) { run.finish(false) }
    }
    listener.cancel()
    return passed
  }
}
