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
import AppKit
import Darwin
import Foundation
import OSLog
import ShiftingSync

@main
@MainActor
struct ConnectionHelper {
  static func main() {
    signal(SIGPIPE, SIG_IGN)
    let output = HelperOutput()
    let transport = CompanionTransport(onLinkInput: { Task { try? await output.linkHint() } },
                                       onServerLost: { Task { try? await output.changeHint() } })
    let arguments = Array(CommandLine.arguments.dropFirst())
    if arguments.isEmpty, Bundle.main.object(forInfoDictionaryKey: "ShiftingCloudKitEnabled") as? String == "YES" {
      let application = NSApplication.shared
      let delegate = HelperApplication(output: output, transport: transport)
      application.setActivationPolicy(.prohibited)
      application.delegate = delegate
      // The phone shows "asleep" and holds its answers, rather than "offline".
      NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.willSleepNotification, object: nil, queue: nil) { _ in
        Task { await transport.goingToSleep() }
      }
      NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: nil) { _ in
        Task { await transport.wokeUp() }
      }
      Task {
        do { try await readRequests(transport, output: output) }
        catch { exit(EXIT_FAILURE) }
        application.terminate(nil)
      }
      withExtendedLifetime(delegate) { application.run() }
    } else {
      Task {
        do {
          if arguments == ["--check-cloudkit"] {
            let response = await transport.perform(HelperRequest(id: UUID(), operation: .checkConnection))
            try await output.reply(response)
            exit(response.status == .ok ? EXIT_SUCCESS : EXIT_FAILURE)
          } else if arguments == ["--check-link"] {
            let passed = await LinkCheck.run()
            print(passed ? "Link check passed." : "Link check failed.")
            exit(passed ? EXIT_SUCCESS : EXIT_FAILURE)
          } else if arguments.isEmpty {
            try await readRequests(transport, output: output)
          } else {
            try await output.reply(HelperResponse(status: .invalidRequest))
            exit(EXIT_FAILURE)
          }
          exit(EXIT_SUCCESS)
        } catch { exit(EXIT_FAILURE) }
      }
      dispatchMain()
    }
  }

  private nonisolated static func readRequests(_ transport: CompanionTransport, output: HelperOutput) async throws {
    try await HelperInput.serve(FileHandle.standardInput.bytes, perform: { await transport.perform($0) }, reply: { try await output.reply($0) })
  }
}

@MainActor
private final class HelperApplication: NSObject, NSApplicationDelegate {
  let output: HelperOutput
  let transport: CompanionTransport

  init(output: HelperOutput, transport: CompanionTransport) {
    self.output = output
    self.transport = transport
  }

  func applicationDidFinishLaunching(_: Notification) {
    NSApplication.shared.registerForRemoteNotifications()
  }

  func application(_ application: NSApplication, didReceiveRemoteNotification userInfo: [String: Any]) {
    let push = CloudKitConnection.changePush(userInfo)
    Task {
      let ours = if case let .change(client) = push {
        await transport.isOwnInbox(client)
      } else {
        false
      }
      // How often pushes reach this Mac, against its timed checks, and for each one not for it the zone kind or the checks it
      // failed, never what it carries.
      let outcome = switch push {
      case .change where ours: "a change for this Mac"
      case .change(.outbox): "not for this Mac (a Mac's outbox)"
      case .change: "not for this Mac (another Mac's inbox)"
      case let .refused(checks): "not for this Mac (\(checks))"
      }
      Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Timing").notice("Push arrived, \(outcome, privacy: .public)")
      guard ours else { return }
      do { try await output.changeHint() }
      catch { application.terminate(nil) }
    }
  }

  func application(_: NSApplication, didFailToRegisterForRemoteNotificationsWithError _: any Error) {
    Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "PushNotifications")
      .notice("Push registration is unavailable; periodic synchronization continues.")
  }
}

/// Responses and push hints share one serialized writer; no concurrent frame can corrupt stdout.
private actor HelperOutput {
  /// One for each push: Electron combines them, and only it knows which check covers which.
  func changeHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"cloudChanged\"}\n".utf8))
  }

  /// The link brought a request or read; the Mac takes it without waiting for iCloud.
  func linkHint() throws {
    try FileHandle.standardOutput.write(contentsOf: Data("{\"version\":1,\"event\":\"linkChanged\"}\n".utf8))
  }

  func reply(_ response: HelperResponse) throws {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .millisecondsSince1970
    encoder.outputFormatting = .sortedKeys
    var data = try encoder.encode(response)
    guard data.count <= HelperInput.maximumFrameBytes else { throw HelperError.invalidRequest }
    data.append(10)
    try FileHandle.standardOutput.write(contentsOf: data)
  }
}
