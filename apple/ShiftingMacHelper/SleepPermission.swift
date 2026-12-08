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

/// Runs the sleep permission's script in this process through `NSAppleScript`, so macOS titles the password sheet with
/// this helper's name rather than osascript's.
enum SleepPermission {
  /// Nil once macOS ran it; otherwise why not, Cancel included.
  @MainActor
  static func ask(allow: Bool, user: String) -> String? {
    var error: NSDictionary?
    guard let script = NSAppleScript(source: SleepPermissionScript.source(allow: allow, user: user)) else { return "The request could not be prepared." }
    _ = script.executeAndReturnError(&error)
    guard let error else { return nil }
    return error[NSAppleScript.errorMessage] as? String ?? "macOS didn't change the sleep setting."
  }
}
