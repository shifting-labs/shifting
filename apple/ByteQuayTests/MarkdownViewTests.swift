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
}
