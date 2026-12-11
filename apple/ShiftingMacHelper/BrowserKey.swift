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
import Security

/**
 * Reads the key a Chrome-family browser keeps in the login Keychain, so Shifting can import that browser's saved passwords.
 * macOS asks the user first, naming this helper; only these browsers' keys are ever asked for.
 */
enum BrowserKey {
  static let services: Set<String> = [
    "Chrome Safe Storage", "Chromium Safe Storage", "Microsoft Edge Safe Storage", "Brave Safe Storage", "Arc Safe Storage", "Vivaldi Safe Storage",
  ]

  /** The exit code says what happened, so the app can say it: 0 the key is on stdout, 2 none saved, 3 the user said no, 4 not a browser's key. */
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
