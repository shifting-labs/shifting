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

/// How an account's phones read and write: through its Cloud host on the server (`server`), or each phone itself, reading GitHub,
/// GitLab and Jira and reaching its Macs by the Wi-Fi link, the server or iCloud. It changes only when someone taps, and every phone
/// and Mac follows the newest choice.
public struct AccountFlow: Codable, Equatable, Sendable {
  public let server: Bool
  /// When it was chosen, in milliseconds.
  public let chosenAt: Int64

  public init(server: Bool, chosenAt: Int64) {
    self.server = server
    self.chosenAt = chosenAt
  }

  /// The newer of two choices; nil only when neither is known.
  public static func newest(_ first: Self?, _ second: Self?) -> Self? {
    guard let first, let second else { return first ?? second }
    return second.chosenAt > first.chosenAt ? second : first
  }
}
