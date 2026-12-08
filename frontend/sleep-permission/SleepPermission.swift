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

/// Adds or removes the sudoers rule that lets one user's Shifting switch sleep off with the lid closed, and nothing else.
///
/// It is its own small app, named Shifting, because macOS titles the password sheet with the app that asks: Electron can
/// only ask through osascript, and the iPhone helper is sandboxed, which macOS never lets ask for an administrator.
///
/// `allow|remove <user>` exits 0 once macOS ran the script, 1 when it didn't (Cancel included; why goes to stderr), 2 on
/// bad use. `--source allow|remove <user>` prints the AppleScript instead.
@main
struct SleepPermission {
  static let rule = "/private/etc/sudoers.d/shifting-lid-closed"

  static func main() {
    var arguments = Array(CommandLine.arguments.dropFirst())
    let printOnly = arguments.first == "--source"
    if printOnly {
      arguments.removeFirst()
    }
    // The name goes into a root-owned sudoers rule: only a plain short user name, and \z since $ allows a final newline.
    guard arguments.count == 2, ["allow", "remove"].contains(arguments[0]),
          arguments[1].range(of: #"\A[a-z_][a-z0-9_.-]{0,31}\z"#, options: .regularExpression) != nil
    else {
      FileHandle.standardError.write(Data("usage: [--source] allow|remove <user>\n".utf8))
      exit(2)
    }
    let source = source(allow: arguments[0] == "allow", user: arguments[1])
    if printOnly {
      print(source)
      exit(0)
    }
    var error: NSDictionary?
    guard let script = NSAppleScript(source: source) else { exit(1) }
    _ = script.executeAndReturnError(&error)
    if let error {
      FileHandle.standardError.write(Data(((error[NSAppleScript.errorMessage] as? String) ?? "not run").utf8))
      exit(1)
    }
    exit(0)
  }

  static func source(allow: Bool, user: String) -> String {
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
