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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation
import ShiftingRemote
import ShiftingSync

// A client's link helper: the Mac helper's protocol, one JSON line each way on standard input and output, through the Remote server
// alone. SHIFTING_CLIENT_LINK_DIR names the folder for its keys and settings; SHIFTING_CLIENT_LINK_KEY is the key, in base64, that
// seals its keys there, which the client keeps in its system's key store; SHIFTING_SERVER_URL, when set, is where it reaches the
// server.

signal(SIGPIPE, SIG_IGN)
let environment = ProcessInfo.processInfo.environment
guard let path = environment["SHIFTING_CLIENT_LINK_DIR"], !path.isEmpty,
      let key = environment["SHIFTING_CLIENT_LINK_KEY"].flatMap({ Data(base64Encoded: $0) }), key.count == 32
else {
  FileHandle.standardError.write(Data("SHIFTING_CLIENT_LINK_DIR names no folder, or SHIFTING_CLIENT_LINK_KEY no 32-byte key.\n".utf8))
  exit(EXIT_FAILURE)
}

let output = HelperOutput()
let transport = ClientTransport(folder: URL(fileURLWithPath: path, isDirectory: true), key: SymmetricKey(data: key),
                                endpoint: environment["SHIFTING_SERVER_URL"].flatMap(URL.init(string:)), onCalls: { Task { try? await output.callsHint() } },
                                onChat: { Task { try? await output.chatHint() } })
do {
  try await HelperInput.serve(standardInputBytes(), perform: { await transport.perform($0) }, reply: { try await output.reply($0) })
} catch {
  exit(EXIT_FAILURE)
}
