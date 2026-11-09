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
import Darwin
import Foundation

@main
struct ConnectionHelper {
  static let maximumFrameBytes = 512 * 1024

  static func main() async {
    signal(SIGPIPE, SIG_IGN)
    let transport = CompanionTransport()
    let arguments = Array(CommandLine.arguments.dropFirst())
    do {
      if arguments == ["--check-cloudkit"] {
        let response = await transport.perform(HelperRequest(id: UUID(), operation: .checkConnection))
        try write(response)
        if response.status != .ok {
          exit(EXIT_FAILURE)
        }
      } else if arguments.isEmpty {
        try await readRequests(transport)
      } else {
        try write(HelperResponse(status: .invalidRequest))
        exit(EXIT_FAILURE)
      }
    } catch { exit(EXIT_FAILURE) }
  }

  private static func readRequests(_ transport: CompanionTransport) async throws {
    var line = Data()
    var discarding = false
    for try await byte in FileHandle.standardInput.bytes {
      if byte == 10 {
        if !discarding {
          if let request = try? JSONDecoder().decode(HelperRequest.self, from: line) {
            if request.operation.isControl, line.count > 64 * 1024 {
              try write(HelperResponse(id: request.id, status: .requestTooLarge))
            } else {
              try await write(transport.perform(request))
            }
          } else {
            try write(HelperResponse(status: .invalidRequest))
          }
        }
        line.removeAll(keepingCapacity: true)
        discarding = false
      } else if !discarding {
        if line.count == maximumFrameBytes {
          try write(HelperResponse(status: .requestTooLarge))
          line.removeAll(keepingCapacity: true)
          discarding = true
        } else {
          line.append(byte)
        }
      }
    }
    // A truncated frame must not trigger an operation when its writer exits.
    if !line.isEmpty {
      try write(HelperResponse(status: .invalidRequest))
    }
  }

  private static func write(_ response: HelperResponse) throws {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .millisecondsSince1970
    encoder.outputFormatting = .sortedKeys
    var data = try encoder.encode(response)
    guard data.count <= maximumFrameBytes else { throw HelperError.invalidRequest }
    data.append(10)
    try FileHandle.standardOutput.write(contentsOf: data)
  }
}
