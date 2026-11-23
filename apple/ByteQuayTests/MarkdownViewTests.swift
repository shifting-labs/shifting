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
@testable import ByteQuay
import Foundation
import Testing

@MainActor
struct MarkdownViewTests {
  @Test func pullRequestBodiesBecomeGitHubLikeBlocks() {
    let text = """
    ### Purpose
    <!-- Linking this pull request to the issue -->
    Fixes the **rollback**, see https://example.com/a
    second line

    - first
      - nested
    1. one
    - [x] done
    - [ ] todo

    ```java
    long id = 1;
    ```

    > quoted

    | A | B |
    |---|---|
    | 1 | 2 |

    <details><summary>More</summary>

    ---
    """
    let blocks = MarkdownView.blocks(text)
    #expect(blocks.map(\.kind) == [
      .heading(3), .paragraph, .item(marker: "•", depth: 0, task: nil), .item(marker: "•", depth: 1, task: nil), .item(marker: "1.", depth: 0, task: nil),
      .item(marker: "•", depth: 0, task: true), .item(marker: "•", depth: 0, task: false), .code, .paragraph, .table(columns: 2), .paragraph, .rule,
    ])
    #expect(String(blocks[1].text.characters) == "Fixes the rollback, see https://example.com/a\nsecond line")
    #expect(blocks[1].text.runs.contains { $0.link == URL(string: "https://example.com/a") })
    #expect(String(blocks[5].text.characters) == "done")
    #expect(String(blocks[7].text.characters) == "long id = 1;")
    #expect(blocks[8].quoted)
    #expect(blocks[9].rows.map { $0.map { String($0.characters) } } == [["A", "B"], ["1", "2"]])
    #expect(String(blocks[10].text.characters) == "More")
  }

  @Test func pastedGitHubLinksReadAsGitHubShowsThem() throws {
    let sha = "f91e967da451917fbb1447d5dd4af2a4c857a663"
    let text = "Fixed in https://github.com/example/project/commit/\(sha) and https://github.com/other/lib/pull/7, see `code` or [the commit](https://github.com/example/project/commit/\(sha))."
    let line = String(MarkdownView.blocks(text, repository: "example/project")[0].text.characters)
    #expect(line == "Fixed in \u{202F}f91e967\u{202F} and other/lib#7, see \u{202F}code\u{202F} or the commit.")
    #expect(try MarkdownView.short(#require(URL(string: "https://github.com/example/project/pull/12/commits/\(sha)")), repository: "example/project")?.text == "f91e967")
    #expect(try MarkdownView.short(#require(URL(string: "https://github.com/example/project/issues/3")), repository: "example/project")?.text == "#3")
    #expect(try MarkdownView.short(#require(URL(string: "https://github.com/example/project/pull/12#discussion_r1")), repository: "example/project") == nil)
    #expect(try MarkdownView.short(#require(URL(string: "https://example.com/example/project/commit/\(sha)")), repository: "example/project") == nil)
  }

  /// Columns that fit keep their width and the rest share what is left, so no cell is cut to one line and the table is as tall
  /// as it draws.
  @Test func tableColumnsShareTheWidth() {
    #expect(MarkdownView.TableLayout.widths([40, 60], fitting: 300) == [40, 60])
    #expect(MarkdownView.TableLayout.widths([40, 500, 900], fitting: 300) == [40, 130, 130])
    #expect(MarkdownView.TableLayout.widths([400, 500], fitting: 300) == [150, 150])
  }

  /// Titles show backtick spans as code and keep everything else, an unpaired backtick and Markdown marks included, as typed.
  @Test func titlesShowOnlyBacktickSpansAsCode() {
    let title = MarkdownView.title("Support `AS OF` on *views* `x")
    let code = title.runs.filter { $0.inlinePresentationIntent == .code }.map { String(title[$0.range].characters) }
    #expect(code == ["\u{202F}AS OF\u{202F}"])
    #expect(String(title.characters) == "Support \u{202F}AS OF\u{202F} on *views* `x")
    #expect(String(MarkdownView.title("No code").characters) == "No code")
  }
}
