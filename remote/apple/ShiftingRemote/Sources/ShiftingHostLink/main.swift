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
import ShiftingSync

// A task host's link helper: the Mac helper's protocol, one JSON line each way on standard input and output, answered through the
// Remote server alone. SHIFTING_HOST_LINK_DIR names the folder for its keys and settings; SHIFTING_SERVER_URL, when set, is where
// it reaches the server, as ws://server:8080/v1/connect inside Docker's network.

/// Standard input's bytes as they come, read on a thread of their own, since Linux's Foundation has no async bytes for a file.
func standardInput() -> AsyncStream<UInt8> {
  AsyncStream { continuation in
    Thread.detachNewThread {
      while case let data = FileHandle.standardInput.availableData, !data.isEmpty {
        data.forEach { continuation.yield($0) }
      }
      continuation.finish()
    }
  }
}

signal(SIGPIPE, SIG_IGN)
guard let path = ProcessInfo.processInfo.environment["SHIFTING_HOST_LINK_DIR"], !path.isEmpty else {
  FileHandle.standardError.write(Data("SHIFTING_HOST_LINK_DIR names no folder.\n".utf8))
  exit(EXIT_FAILURE)
}

let output = HelperOutput()
let endpoint = ProcessInfo.processInfo.environment["SHIFTING_SERVER_URL"].flatMap(URL.init(string:))
let transport = HostTransport(folder: URL(fileURLWithPath: path, isDirectory: true), endpoint: endpoint, onInput: { Task { try? await output.linkHint() } },
                              onServerLost: { Task { try? await output.changeHint() } }, onCalls: { Task { try? await output.callsHint() } })
do {
  try await HelperInput.serve(standardInput(), perform: { await transport.perform($0) }, reply: { try await output.reply($0) })
} catch {
  exit(EXIT_FAILURE)
}
