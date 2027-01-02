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
@testable import Shifting
import SwiftUI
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
      .item(marker: "•", depth: 0, task: true), .item(marker: "•", depth: 0, task: false), .code, .paragraph, .table(columns: 2), .details(open: false),
    ])
    #expect(String(blocks[1].text.characters) == "Fixes the rollback, see https://example.com/a\nsecond line")
    #expect(blocks[1].text.runs.contains { $0.link == URL(string: "https://example.com/a") })
    #expect(String(blocks[5].text.characters) == "done")
    #expect(String(blocks[7].text.characters) == "long id = 1;")
    // A code block, with or without a language, colors keywords, calls, numbers, strings and comments, and leaves other words.
    let code = MarkdownView.blocks("```\nfor (int i : List.of(512)) { run(\"a b\"); } // done\n```")[0].text
    let color = { (word: String) in code.runs.first { String(code[$0.range].characters) == word }?.swiftUI.foregroundColor }
    #expect(color("for") == Slate.codeKeyword)
    #expect(color("of") == Slate.codeFunction)
    #expect(color("512") == Slate.codeConstant)
    #expect(color("\"a b\"") == Slate.codeString)
    #expect(color("// done") == Slate.codeComment)
    #expect(code.runs.contains { String(code[$0.range].characters).contains("List") && $0.swiftUI.foregroundColor == nil })
    #expect(blocks[8].quoted)
    #expect(blocks[9].rows.map { $0.map { String($0.characters) } } == [["A", "B"], ["1", "2"]])
    #expect(String(blocks[10].text.characters) == "More")
    #expect(blocks[10].children.map(\.kind) == [.rule])

    typealias Line = PatchView.Line
    let hunk = "@@ -12,3 +12,3 @@\n export function f() {\n-  old()\n+  a()\n+  b()"
    let thread = ReadPRThread(path: "a.ts", line: 14, side: "RIGHT", resolved: false, outdated: false, comments: [], truncated: false,
                              hunk: hunk, originalLine: 14, originalStartLine: 13)
    // A suggestion replaces the thread's new-file lines, which end its hunk; its own lines count on from the first of them.
    #expect(thread.replaced == [Line(kind: .removed, number: 13, text: "  a()"), Line(kind: .removed, number: 14, text: "  b()")])
    #expect(MarkdownView.suggested("  c()\n  d()", from: 13) == [Line(kind: .added, number: 13, text: "  c()"), Line(kind: .added, number: 14, text: "  d()")])
    #expect(MarkdownView.suggested("", from: 13).isEmpty)
    // Lines the hunk doesn't reach, or the old file's side, leave a suggestion plain code.
    #expect(ReadPRThread(path: "a.ts", line: 14, side: "RIGHT", resolved: false, outdated: false, comments: [], truncated: false,
                         hunk: hunk, originalLine: 14, originalStartLine: 2).replaced == nil)
    #expect(ReadPRThread(path: "a.ts", line: 14, side: "LEFT", resolved: false, outdated: false, comments: [], truncated: false, hunk: hunk).replaced == nil)
    // A diff block drops its signs; a line without one keeps all its words.
    #expect(MarkdownView.diffLines("-a\n+b\n c\nd") == [Line(kind: .removed, number: nil, text: "a"), Line(kind: .added, number: nil, text: "b"),
                                                        Line(kind: .context, number: nil, text: "c"), Line(kind: .context, number: nil, text: "d")])
  }

  /// A bot's summary as GitHub shows it: each `<details>` folds behind its summary, nested ones inside, while a tag in a code
  /// block stays code; an image reads as its description, linked to it; small print and HTML links keep their look.
  @Test func botCommentsFoldDetailsAndKeepHTMLLooks() throws {
    let text = """
    <!-- hidden state -->
    <details>
    <summary>📝 <b>Walkthrough</b></summary>

    ## Walkthrough

    | File | Change |
    |---|---|
    | `a.ts` <br> `b.ts` | Adds a cache. |

    <details open><summary>Checks</summary>

    All passed.
    </details>
    </details>

    ```html
    <details>kept</details>
    ```

    <img src="https://example.com/badge.svg" alt="Status" width="16"> Done ![shot](https://example.com/a.png) <img src="https://example.com/logo.png">

    <sub>Reply with <a href="https://example.com/help">help</a>.</sub>
    """
    let blocks = MarkdownView.blocks(text)
    #expect(blocks.map(\.kind) == [.details(open: false), .code, .paragraph, .paragraph])
    let summary = blocks[0].text
    #expect(String(summary.characters) == "📝 Walkthrough")
    #expect(summary.runs.contains { $0.inlinePresentationIntent?.contains(.stronglyEmphasized) == true })
    #expect(blocks[0].children.map(\.kind) == [.heading(2), .table(columns: 2), .details(open: true)])
    #expect(blocks[0].children[1].rows[1].map { String($0.characters) } == ["\u{202F}a.ts\u{202F} \n \u{202F}b.ts\u{202F}", "Adds a cache."])
    #expect(blocks[0].children[2].children.map { String($0.text.characters) } == ["All passed."])
    #expect(String(blocks[1].text.characters) == "<details>kept</details>")
    let images = blocks[2].text
    #expect(String(images.characters) == "Status Done shot ")
    #expect(try images.runs.compactMap(\.link) == [#require(URL(string: "https://example.com/badge.svg")), #require(URL(string: "https://example.com/a.png"))])
    let small = blocks[3].text
    #expect(String(small.characters) == "Reply with help.")
    #expect(small.runs.allSatisfy { $0.swiftUI.font == .footnote })
    #expect(try small.runs.compactMap(\.link) == [#require(URL(string: "https://example.com/help"))])
  }

  @Test func pastedGitHubLinksReadAsGitHubShowsThem() {
    let sha = "f91e967da451917fbb1447d5dd4af2a4c857a663"
    let text = "Fixed in https://github.com/example/project/commit/\(sha) and https://github.com/other/lib/pull/7, see `code` or [the commit](https://github.com/example/project/commit/\(sha))."
    let line = String(MarkdownView.blocks(text, repository: "example/project")[0].text.characters)
    #expect(line == "Fixed in \u{202F}f91e967\u{202F} and other/lib#7, see \u{202F}code\u{202F} or the commit.")
    let short = { (url: String) in URL(string: url).flatMap { MarkdownView.short($0, repository: "example/project") }.map { String($0.characters) } }
    #expect(short("https://github.com/example/project/pull/12/commits/\(sha)") == "\u{202F}f91e967\u{202F}")
    #expect(short("https://github.com/example/project/issues/3") == "#3")
    #expect(short("https://github.com/example/project/pull/12#discussion_r1") == "#12 (comment)")
    #expect(short("https://example.com/a/b") == nil)
    #expect(short("https://example.com/example/project/commit/\(sha)") == "example.com/…/\(sha.prefix(31))…")
  }

  /// A pasted permalink to code reads as its file and lines at the commit, and any other long address as its site and last
  /// part, so neither runs across several lines.
  @Test func permalinksAndLongLinksReadShort() {
    let sha = "4f50ae66de7af866c8ad354499a2503c93027be5"
    let text = """
    See https://github.com/example/project/blob/\(sha)/plugin/storage/src/main/java/org/example/StorageConfig.java#L143 and \
    https://github.com/other/lib/blob/\(sha)/src/Main.java#L40-L52, or https://www.example.com/guides/caching/regional-tax-rates?version=4.
    """
    let line = MarkdownView.blocks(text, repository: "example/project")[0].text
    #expect(String(line.characters) == "See StorageConfig.java#L143 at \u{202F}4f50ae6\u{202F} and Main.java#L40-L52 at \u{202F}other/lib@4f50ae6\u{202F}, or example.com/…/regional-tax-rates.")
    #expect(line.runs.contains { $0.link?.fragment == "L143" && String(line[$0.range].characters) == "StorageConfig.java#L143" })
  }

  /// A quote that starts with GitHub's alert marker reads as the alert's title, never as the raw `[!NOTE]`; a plain quote stays.
  @Test func alertMarkersReadAsTheirTitle() {
    let blocks = MarkdownView.blocks("> [!NOTE]\n> Reviews are paused on this branch.\n\n> Just a quote.")
    #expect(blocks.map(\.kind) == [.alert("NOTE"), .paragraph, .paragraph] && blocks.allSatisfy(\.quoted))
    #expect(blocks.map { String($0.text.characters) } == ["", "Reviews are paused on this branch.", "Just a quote."])
    #expect(MarkdownView.blocks("> [!warning] Mind the cache.").map(\.kind) == [.alert("WARNING"), .paragraph])
    #expect(MarkdownView.alert("CAUTION").title == "Caution" && MarkdownView.alert("NOTE").title == "Note")
  }

  /// A permalink alone on its line becomes its own block, which embeds the lines it names; one inside a sentence stays a link.
  @Test func aPermalinkAloneOnItsLineEmbedsItsLines() throws {
    let sha = "4f50ae66de7af866c8ad354499a2503c93027be5"
    let text = """
    The backoff now uses the same cap:
    https://github.com/example/project/blob/\(sha)/src/ManifestReader.java#L141-L144
    The old loop is at https://github.com/example/project/blob/\(sha)/src/StorageClient.java#L1042.
    """
    let blocks = MarkdownView.blocks(text, repository: "example/project")
    #expect(try blocks.map(\.kind) == [.paragraph, .permalink(#require(URL(string: "https://github.com/example/project/blob/\(sha)/src/ManifestReader.java#L141-L144"))), .paragraph])
    #expect(String(blocks[0].text.characters) == "The backoff now uses the same cap:")
    #expect(try PermalinkSnippet.range(#require(URL(string: "https://github.com/a/b/blob/\(sha)/F.java#L141-L144"))) == 141 ... 144)
    #expect(PermalinkSnippet.cut((1 ... 200).map { "line \($0)" }.joined(separator: "\n"), range: 141 ... 150) == ["line 141", "line 142", "line 143", "line 144"])
  }

  /// Each is a file to read with this person's sign-in, so one comment can't use up what GitHub answers them in an hour.
  @Test func onlySomePermalinksOfATextEmbedTheirLines() {
    let links = (1 ... 300).map { "https://github.com/example/project/blob/4f50ae6/file\($0).java#L1" }
    for text in [links.joined(separator: "\n"), "<details><summary>More</summary>\n\n\(links.joined(separator: "\n"))\n\n</details>"] {
      let blocks = MarkdownView.blocks(text).flatMap { $0.children.isEmpty ? [$0] : $0.children }
      #expect(blocks.count == 300)
      #expect(blocks.count {
        if case .permalink = $0.kind {
          true
        } else {
          false
        }
      } == 10)
      #expect(blocks.last?.kind == .paragraph && blocks.last?.text.runs.contains { $0.link != nil } == true)
    }
  }

  /// A line no file has, and more lines than anyone counts, are only a link: `#L0` alone once closed the app.
  @Test func aPermalinkToNoLineIsOnlyALink() throws {
    let page = "https://github.com/example/project/blob/4f50ae66de7af866c8ad354499a2503c93027be5/README.md"
    for lines in ["L0", "L0-L\(Int.max)", "L9-L3", "L\(Int.max)0"] {
      #expect(try PermalinkSnippet.range(#require(URL(string: "\(page)#\(lines)"))) == nil, "\(lines)")
    }
    #expect(PermalinkSnippet.cut("one\ntwo", range: 1 ... Int.max) == ["one", "two"])
  }

  /// Whoever comments or writes to you chooses a link's words and where it goes. Words that are another site's address would mislead.
  @Test func aLinksWordsNameNoOtherSite() throws {
    let other = "https://evil.example/login"
    for link in ["[https://github.com/owner/repo](\(other))", "[github.com/owner/repo](\(other))", "[**github.com**](\(other))", "[Read https://github.com/owner/repo first](\(other))",
                 "[\u{200B}github.com](\(other))", "[\u{FF47}ithub.com](\(other))", "![github.com/owner/repo](\(other))", "<a href=\"\(other)\">https://<b>github.com</b>/owner/repo</a>"]
    {
      let line = MarkdownView.blocks("See \(link) today")[0].text
      #expect(String(line.characters) == "See \(other) today", "\(link)")
      #expect(try Set(line.runs.compactMap(\.link)) == [#require(URL(string: other))])
    }
    for (words, address) in [("https://example.com/a", "https://www.example.com/b"), ("the docs", other), ("README.md", other), ("Node.js", other), ("e.g. this", other)] {
      #expect(String(MarkdownView.blocks("[\(words)](\(address))")[0].text.characters) == words)
    }
  }

  /// A text made to hold the screen up is read at once, and nests no deeper than can be drawn.
  @Test(arguments: ["<details ", "<details>", "<details open>\n", "<details>a</details>", "a\n", "\n", "- ", "> ", "`a ", "[a](b) ", "```\na "]) func aTextMadeToBeSlowIsReadAtOnce(piece: String) {
    let text = String(repeating: piece, count: 8000 / piece.count)
    var blocks: [MarkdownView.Block] = []
    #expect(cpuTime { blocks = MarkdownView.blocks(text) } < .seconds(1))
    var depth = 0
    while let folded = blocks.first(where: { !$0.children.isEmpty })?.children {
      depth += 1
      blocks = folded
    }
    #expect(depth <= 10)
  }

  /// Laid out in one go, thousands of lines keep the app busy for minutes.
  @Test func aLongTextIsSetInPieces() async {
    let text = String(repeating: "a\n", count: 120)
    let pieces = LongText<Text>.pieces(AttributedString(text)).map { String($0.characters) }
    #expect(pieces.count == 3 && pieces.joined(separator: "\n") == text)
    #expect(LongText<Text>.pieces("a\nb").count == 1)

    await OnScreen.take()
    defer { OnScreen.free() }
    for text in [String(repeating: "a\n", count: 4000), String(repeating: "**a**\n", count: 1300), "```\n" + String(repeating: "1\n", count: 4000) + "```"] {
      let host = UIHostingController(rootView: MarkdownView(text: text, size: 14, style: .conversation, tags: [:]))
      #expect(cpuTime { _ = host.sizeThatFits(in: CGSize(width: 360, height: CGFloat.greatestFiniteMagnitude)) } < .seconds(5))
    }
  }

  /// Each cell is a view, made with all the others: 8,000 characters could ask for more than a million.
  @Test func aTableOfTooManyCellsReadsAsItsRows() async {
    let row = { (cells: Int) in "|" + String(repeating: "a|", count: cells) + "\n" }
    let table = { (columns: Int, rows: Int) in row(columns) + "|" + String(repeating: "-|", count: columns) + "\n" + String(repeating: row(columns), count: rows - 1) }
    #expect(MarkdownView.blocks(table(50, 40)).map(\.kind) == [.table(columns: 50)])
    let folded = MarkdownView.blocks(table(2, 600) + "\n<details>\n\n" + table(2, 600) + "\n</details>\n\n" + table(2, 3))
    #expect(folded.map(\.kind) == [.table(columns: 2), .details(open: false), .table(columns: 2)])
    #expect(folded[1].children.map(\.kind) == [.code])
    #expect(String(folded[1].children[0].text.characters).hasPrefix("a | a\na | a\n"))

    let wide = String(repeating: "|", count: 1001) + "\n" + String(repeating: "|-", count: 1000) + "|\n" + String(repeating: "a|\n", count: 1600)
    var blocks: [MarkdownView.Block] = []
    #expect(cpuTime { blocks = MarkdownView.blocks(wide) } < .seconds(1))
    // The parser itself ends a table that leaves out too many.
    #expect(blocks.map(\.kind) == [.code, .paragraph])

    await OnScreen.take()
    defer { OnScreen.free() }
    for text in [table(50, 40), table(2, 1000), wide] {
      let host = UIHostingController(rootView: MarkdownView(text: text, size: 14, style: .conversation, tags: [:]))
      #expect(cpuTime { _ = host.sizeThatFits(in: CGSize(width: 360, height: CGFloat.greatestFiniteMagnitude)) } < .seconds(5))
    }
  }

  /// One tap on a link in someone's words never starts a call, a payment or a shortcut.
  @Test func onlyLinksToPagesAndEmailLeaveTheApp() throws {
    for link in ["https://example.com", "HTTP://example.com", "mailto:jane@example.com"] {
      #expect(try Shell.leaves(#require(URL(string: link))), "\(link)")
    }
    for link in ["tel:123", "sms:123", "facetime:jane@example.com", "shortcuts://run-shortcut?name=a", "shifting://join?server=example.com", "app-settings:", "example.com"] {
      #expect(try !Shell.leaves(#require(URL(string: link))), "\(link)")
    }
  }

  /// A long log's words are found one after another, and each character stays as it was.
  @Test func aLongLogIsColoredAtOnce() {
    let log = String(repeating: "at org.example.Main.run(Main.java:42) // 👩‍👩‍👧‍👦 e\u{301}\n", count: 1000)
    var colored = AttributedString()
    #expect(cpuTime { colored = MarkdownView.colored(log) } < .seconds(1))
    #expect(String(colored.characters) == log)
    #expect(colored.runs.contains { $0.swiftUI.foregroundColor == Slate.codeComment } && colored.runs.contains { $0.swiftUI.foregroundColor == Slate.codeFunction })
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
