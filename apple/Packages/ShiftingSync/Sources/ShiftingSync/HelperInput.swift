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

/// The helper's input: one JSON request per line, at most `maximumFrameBytes` before the newline. A link request starts as soon as
/// its line is read, beside any iCloud call still running, which can take a minute while iCloud is slow; the phone stops waiting for
/// a link answer after a few seconds. Everything else runs one at a time in the order it came, and so do the answers to lines that
/// are not requests.
public enum HelperInput {
  public static let maximumFrameBytes = 512 * 1024

  private enum Step {
    case perform(HelperRequest)
    case answer(HelperResponse)
  }

  public static func serve<Bytes: AsyncSequence>(_ bytes: Bytes, perform: @escaping @Sendable (HelperRequest) async -> HelperResponse,
                                                 reply: @escaping @Sendable (HelperResponse) async throws -> Void) async throws where Bytes.Element == UInt8
  {
    let (steps, queue) = AsyncStream.makeStream(of: Step.self)
    let inOrder = Task {
      // One sync's read results publish side by side; any other request or answer waits until they finish, so it still comes in order.
      var publishing: [Task<Void, any Error>] = []
      for await step in steps {
        if case let .perform(request) = step, case .publishReadResult = request.operation {
          if publishing.count == 4 {
            try await publishing.removeFirst().value
          }
          publishing.append(Task { try await reply(perform(request)) })
          continue
        }
        for task in publishing {
          try await task.value
        }
        publishing.removeAll()
        switch step {
        case let .answer(response):
          try await reply(response)
        case let .perform(request):
          try await reply(perform(request))
        }
      }
      for task in publishing {
        try await task.value
      }
    }
    var line = Data()
    var discarding = false
    for try await byte in bytes {
      if byte == 10 {
        if !discarding {
          if let request = try? JSONDecoder().decode(HelperRequest.self, from: line) {
            if request.operation.isControl, line.count > 64 * 1024 {
              queue.yield(.answer(HelperResponse(id: request.id, status: .requestTooLarge)))
            } else if request.operation.isLink {
              Task { try? await reply(perform(request)) }
            } else {
              queue.yield(.perform(request))
            }
          } else {
            queue.yield(.answer(HelperResponse(status: .invalidRequest)))
          }
        }
        line.removeAll(keepingCapacity: true)
        discarding = false
      } else if !discarding {
        if line.count == maximumFrameBytes {
          queue.yield(.answer(HelperResponse(status: .requestTooLarge)))
          line.removeAll(keepingCapacity: true)
          discarding = true
        } else {
          line.append(byte)
        }
      }
    }
    // A truncated frame must not trigger an operation when its writer exits.
    if !line.isEmpty {
      queue.yield(.answer(HelperResponse(status: .invalidRequest)))
    }
    queue.finish()
    try await inOrder.value
  }
}

/// Responses and push hints share one serialized writer; no concurrent frame can corrupt stdout.
public actor HelperOutput {
  public init() {}

  /// One for each push: Electron combines them, and only it knows which check covers which.
  public func changeHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"cloudChanged\"}\n".utf8))
  }

  /// The link brought a request or read; the Mac takes it without waiting for iCloud.
  public func linkHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"linkChanged\"}\n".utf8))
  }

  /// Pieces of backend calls wait, on a task host, or pieces of their answers, on the computer that called.
  public func callsHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"callsChanged\"}\n".utf8))
  }

  /// Chat frames wait, or chat connected or dropped.
  public func chatHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"chatChanged\"}\n".utf8))
  }

  public func reply(_ response: HelperResponse) throws {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .millisecondsSince1970
    encoder.outputFormatting = .sortedKeys
    var data = try encoder.encode(response)
    guard data.count <= HelperInput.maximumFrameBytes else { throw HelperError.invalidRequest }
    data.append(10)
    try FileHandle.standardOutput.write(contentsOf: data)
  }
}
