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
import LocalAuthentication
import Security

/// Shifting's two Keychain and Touch ID jobs for saved passwords.
///
/// It is its own small unsandboxed app, named Shifting, because macOS names the asking app in its boxes, Electron can't ask
/// either way, and the iPhone helper is sandboxed, which macOS never lets read another app's Keychain item.
///
/// `--browser-key <Safe Storage name>` prints a Chrome-family browser's Keychain key, after macOS asks the user: exit 0 with the
/// key on stdout, 2 none saved, 3 the user said no, 4 not a browser's key, 5 not asked by Shifting, 1 anything else.
/// `--authenticate <reason>` asks for Touch ID, an Apple Watch or the Mac's password in macOS's own box: exit 0 allowed,
/// 3 cancelled, 4 no reason to show, 5 not asked by Shifting, 1 macOS couldn't ask.
@main
struct Passwords {
  static func main() async {
    let arguments = Array(CommandLine.arguments.dropFirst())
    guard arguments.count == 2 else { exit(4) }
    guard Caller.isShifting() else { exit(5) }
    switch arguments[0] {
    case "--browser-key": exit(BrowserKey.run(arguments[1]))
    case "--authenticate": exit(await OwnerCheck.run(arguments[1]))
    default: exit(4)
    }
  }
}

/// Only the browsers whose saved passwords Shifting imports.
enum BrowserKey {
  static let services: Set<String> = [
    "Chrome Safe Storage", "Chromium Safe Storage", "Microsoft Edge Safe Storage", "Brave Safe Storage", "Arc Safe Storage", "Vivaldi Safe Storage",
  ]

  static func run(_ service: String) -> Int32 {
    guard services.contains(service) else { return 4 }
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecReturnData as String: true,
      kSecMatchLimit as String: kSecMatchLimitOne,
    ]
    var item: CFTypeRef?
    switch SecItemCopyMatching(query as CFDictionary, &item) {
    case errSecSuccess:
      guard let key = item as? Data, !key.isEmpty else { return 1 }
      FileHandle.standardOutput.write(key)
      return 0
    case errSecItemNotFound: return 2
    case errSecUserCanceled, errSecAuthFailed, errSecInteractionNotAllowed: return 3
    default: return 1
    }
  }
}

/// Whether the Mac's owner is here, before Shifting shows, copies or fills a saved password.
enum OwnerCheck {
  static func run(_ reason: String) async -> Int32 {
    guard !reason.isEmpty, reason.count <= 200 else { return 4 }
    let context = LAContext()
    var problem: NSError?
    guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &problem) else { return 1 }
    do {
      return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) ? 0 : 1
    } catch let error as LAError where [.userCancel, .appCancel, .systemCancel].contains(error.code) {
      return 3
    } catch {
      return 1
    }
  }
}

/// Whether the process that started this app is Shifting itself: the main app, by its identifier, signed by the same team as
/// this app. Without it, any program on the Mac could run this app to get a browser's key under Shifting's name; the team alone
/// isn't enough, since a release signs other programs with it, such as its Java, which runs any code it is given. A build signed
/// only for development, with no team, skips the check; such a copy is a different program to macOS, so no "Always Allow" given
/// to a release reaches it.
// ponytail: the parent is found by its process id, so a program that starts this app and at once replaces itself with Shifting's
// own binary still passes (a socket's audit token names the replacement too, checked on macOS 26); closing that needs an XPC
// service only the app can reach.
enum Caller {
  static let app = "io.github.shifting-labs.shifting"

  static func isShifting() -> Bool {
    var own: SecCode?
    var ownStatic: SecStaticCode?
    var information: CFDictionary?
    guard SecCodeCopySelf([], &own) == errSecSuccess, let own,
          SecCodeCopyStaticCode(own, [], &ownStatic) == errSecSuccess, let ownStatic,
          SecCodeCopySigningInformation(ownStatic, SecCSFlags(rawValue: kSecCSSigningInformation), &information) == errSecSuccess else { return false }
    guard let team = (information as? [String: Any])?[kSecCodeInfoTeamIdentifier as String] as? String, !team.isEmpty else { return true }
    var parent: SecCode?
    var requirement: SecRequirement?
    let attributes = [kSecGuestAttributePid as String: NSNumber(value: getppid())] as CFDictionary
    guard SecCodeCopyGuestWithAttributes(nil, attributes, [], &parent) == errSecSuccess, let parent,
          SecRequirementCreateWithString("identifier \"\(app)\" and anchor apple generic and certificate leaf[subject.OU] = \"\(team)\"" as CFString, [],
                                         &requirement) == errSecSuccess,
          let requirement else { return false }
    return SecCodeCheckValidity(parent, [], requirement) == errSecSuccess
  }
}
