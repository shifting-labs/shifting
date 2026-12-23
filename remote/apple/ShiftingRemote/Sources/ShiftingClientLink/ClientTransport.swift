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

/// A client's side of the helper protocol: its Remote server alone, to join an account and call its Cloud host's backend. A client
/// has no phones, no iCloud and no Wi-Fi link, and its server path always runs once set. Its keys and server settings live in one
/// folder only its user reads, its keys sealed with a key its system's key store keeps.
actor ClientTransport {
  private let identities: DeviceIdentityFileStore
  private let settingsFile: URL
  private let signed: SignedFiles
  private let endpoint: URL?
  private let onCalls: @Sendable () -> Void
  private let onChat: @Sendable () -> Void
  private lazy var server = ServerPath(kind: .client, endpoint: endpoint, load: { [settingsFile] in
    (try? Data(contentsOf: settingsFile)).flatMap { try? JSONDecoder().decode(ServerPath.Settings.self, from: $0) }
  }, save: { [settingsFile] in
    if let bytes = try? $0.map({ try JSONEncoder().encode($0) }) {
      try? SignedFiles.write(bytes, to: settingsFile)
    } else {
      try? FileManager.default.removeItem(at: settingsFile)
    }
  }, signed: signed, onInput: {}, onServerLost: {}, onChange: { [weak self] in Task { await self?.serverChanged() } }, onCalls: onCalls, onChat: onChat)

  /// `endpoint`, when given, is where the server is reached.
  init(folder: URL, key: SymmetricKey, endpoint: URL?, onCalls: @escaping @Sendable () -> Void, onChat: @escaping @Sendable () -> Void) {
    identities = DeviceIdentityFileStore(role: .mac, folder: folder.appendingPathComponent("keys", isDirectory: true), sealedWith: key)
    settingsFile = folder.appendingPathComponent("server.json")
    signed = SignedFiles(folder: folder)
    self.endpoint = endpoint
    self.onCalls = onCalls
    self.onChat = onChat
  }

  func perform(_ request: HelperRequest) async -> HelperResponse {
    var response = HelperResponse(id: request.id, status: .ok)
    do {
      try await serve()
      switch request.operation {
      case .checkConnection:
        response.check = HelperCheck(verifiedAt: .now, roundTripMilliseconds: 0)
      case let .configureServer(host, fingerprint, code, email, name):
        server.configure(host: host, fingerprint: fingerprint, code: code, email: email, name: name)
        try await serve()
        response.server = server.status()
      // No invitation when the server turns the code away.
      case let .checkServerCode(host, fingerprint, code):
        do {
          response.serverInvitation = try await ServerPath.check(code: code, host: host, fingerprint: fingerprint, endpoint: endpoint)
        } catch {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Can’t reach \(host). Check the address, then try again.")
        }
      case .serverStatus:
        response.server = server.status()
      case .serverRetry:
        server.link?.retryNow()
        response.server = server.status()
      case let .serverCompare(deviceID):
        guard server.decide(deviceID, "compare") else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverConfirm(digits):
        guard server.confirm(digits: digits) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverDecide(deviceID, choice):
        guard server.decide(deviceID, choice) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverManage(action, email, github):
        guard server.manage(action, email: email, github: github) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .serverInviteCodes(action, count, code):
        guard server.inviteCodes(action, count: count, code: code) else { throw HelperError.invalidRequest }
        response.server = server.status()
      case let .callBackend(call):
        let link = server.link
        let piece = try call.call(from: link?.deviceID ?? UUID())
        if await link?.send(call: piece) != true {
          response = HelperResponse(id: request.id, status: .unavailable, message: "The Cloud host can’t be reached now.")
        }
      // Two full pieces fit one answer line.
      case .backendAnswers:
        let drained = server.link?.drainAnswers(bytes: 2 * BackendAnswer.maximumBodyBytes) ?? (answers: [], more: false)
        response.answers = drained.answers
        response.moreChanges = drained.more
        response.computersOnline = Array(server.link?.currentOnline ?? [])
      case let .serverChat(on):
        server.configure(chat: on)
        try await serve()
        response.server = server.status()
      case .chatInbox:
        let drained = server.drainChat()
        response.chat = drained.chat
        response.moreChanges = drained.more
      case let .chatSend(frame):
        if server.link?.send(chat: frame) != true {
          response = HelperResponse(id: request.id, status: .unavailable, message: "Chat isn’t connected now.")
        }
      // Phones, iCloud and the host's side of calls are a Mac's or a host's.
      default:
        throw HelperError.invalidRequest
      }
    } catch {
      response = HelperResponse(id: request.id, status: .invalidRequest, message: "The client's request is invalid.")
    }
    return response
  }

  /// Runs the server path once a server is set, with no phone access to wait for, and passes on each week's new sealing key.
  private func serve() async throws {
    server.trust([], now: Int64(Date.now.timeIntervalSince1970 * 1000))
    guard server.settings != nil else { return }
    try await server.serve(identity: identities.loadOrCreate(), keys: identities.sealingKeys())
  }

  private func serverChanged() {
    server.changed()
  }
}
