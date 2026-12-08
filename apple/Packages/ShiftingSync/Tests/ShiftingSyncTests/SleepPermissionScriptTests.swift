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
#if os(macOS)
  import Foundation
  import ShiftingSync
  import Testing

  /// AppleScript reads back exactly the shell script meant for root: the rule for this one user, checked by visudo before it
  /// is installed, and a removal that turns sleep back on first. Each asks with Shifting's own line.
  @Test func sleepPermissionScriptsSayExactlyWhatRootRuns() throws {
    let allow = SleepPermissionScript.source(allow: true, user: "jack.chen")
    #expect(try shell(allow) == """
    set -e
    f=$(/usr/bin/mktemp /private/tmp/shifting-lid.XXXXXX)
    trap '/bin/rm -f "$f"' EXIT
    /usr/bin/printf '%s ALL=(root) NOPASSWD: /usr/bin/pmset -a disablesleep 0, /usr/bin/pmset -a disablesleep 1\\n' 'jack.chen' > "$f"
    /usr/sbin/visudo -cf "$f" > /dev/null
    /usr/bin/grep -q '^#includedir /private/etc/sudoers.d' /etc/sudoers
    /usr/bin/install -m 0440 -o root -g wheel "$f" /private/etc/sudoers.d/shifting-lid-closed
    """)
    #expect(allow.hasSuffix(#" with administrator privileges with prompt "Shifting wants to keep this Mac awake with the lid closed.""#))
    let remove = SleepPermissionScript.source(allow: false, user: "jack.chen")
    #expect(try shell(remove) == "/usr/bin/pmset -a disablesleep 0\n/bin/rm -f /private/etc/sudoers.d/shifting-lid-closed")
    #expect(remove.hasSuffix(#" with administrator privileges with prompt "Shifting wants to remove its permission to keep this Mac awake.""#))
  }

  /// The string AppleScript passes to `do shell script`, read by AppleScript itself rather than by this test's own parsing.
  private func shell(_ source: String) throws -> String {
    let start = try #require(source.range(of: "do shell script "))
    let end = try #require(source.range(of: " with administrator privileges"))
    var error: NSDictionary?
    let result = try #require(NSAppleScript(source: "return " + source[start.upperBound ..< end.lowerBound])).executeAndReturnError(&error)
    #expect(error == nil)
    return try #require(result.stringValue)
  }
#endif
