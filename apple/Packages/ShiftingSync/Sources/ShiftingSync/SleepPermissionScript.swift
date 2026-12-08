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

/// The AppleScript that adds or removes the sudoers rule letting one user switch sleep off with the lid closed, and
/// nothing else. The Mac helper runs it with administrator privileges; the backend only checks that the rule exists.
public enum SleepPermissionScript {
  public static let rule = "/private/etc/sudoers.d/shifting-lid-closed"

  /// `user` is a name `HelperRequest` already checked to be a plain short user name.
  public static func source(allow: Bool, user: String) -> String {
    let shell = allow ? [
      "set -e",
      "f=$(/usr/bin/mktemp /private/tmp/shifting-lid.XXXXXX)",
      "trap '/bin/rm -f \"$f\"' EXIT",
      // Written to a temp file and checked by visudo first, so a bad rule can never break sudo.
      "/usr/bin/printf '%s ALL=(root) NOPASSWD: /usr/bin/pmset -a disablesleep 0, /usr/bin/pmset -a disablesleep 1\\n' '\(user)' > \"$f\"",
      "/usr/sbin/visudo -cf \"$f\" > /dev/null",
      "/usr/bin/grep -q '^#includedir /private/etc/sudoers.d' /etc/sudoers",
      "/usr/bin/install -m 0440 -o root -g wheel \"$f\" \(rule)",
    ] : [
      "/usr/bin/pmset -a disablesleep 0",
      "/bin/rm -f \(rule)",
    ]
    let prompt = allow ? "Shifting wants to keep this Mac awake with the lid closed." : "Shifting wants to remove its permission to keep this Mac awake."
    return "do shell script \(literal(shell.joined(separator: "\n"))) with administrator privileges with prompt \(literal(prompt))"
  }

  private static func literal(_ text: String) -> String {
    "\"" + text.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"").replacingOccurrences(of: "\n", with: "\\n") + "\""
  }
}
