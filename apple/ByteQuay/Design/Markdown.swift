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
import SwiftUI

/// A pull request description or comment as GitHub shows it: headings, paragraphs with links and inline styles, bullet,
/// numbered and task lists, quotes, code blocks, tables and rules. Foundation parses it; HTML comments are dropped and
/// other HTML tags keep only their text. Lines wrap rather than scroll sideways. Inline code sits on a tinted background,
/// and a pasted GitHub link to a commit, pull request or issue reads as GitHub shows it, such as `f91e967` or `#12`.
struct MarkdownView: View {
  let text: String
  var size: CGFloat = 17
  /// The repository the text belongs to, so its own links drop the repository name.
  var repository: String?

  var body: some View {
    let blocks = Self.blocks(text, repository: repository)
    VStack(alignment: .leading, spacing: 0) {
      ForEach(blocks.indices, id: \.self) { index in
        block(blocks[index]).padding(.top, index == 0 ? 0 : blocks[index].gap(after: blocks[index - 1]))
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .tint(BQ.brandText)
  }

  struct Block: Equatable {
    enum Kind: Equatable {
      case paragraph, heading(Int), code, rule
      /// `marker` is "•" or "3." on an item's first paragraph and empty on the rest; `task` is its box, if any.
      case item(marker: String, depth: Int, task: Bool?)
      case table(columns: Int)
    }

    var kind: Kind
    var text = AttributedString()
    var quoted = false
    /// Table rows, the header first.
    var rows: [[AttributedString]] = []

    func gap(after previous: Self) -> CGFloat {
      if case .item = kind, case .item = previous.kind {
        return 6
      }
      return 12
    }
  }

  @ViewBuilder private func block(_ block: Block) -> some View {
    let content = Group {
      switch block.kind {
      case .paragraph:
        Text(block.text).bqFont(size, size + 7)
      case let .heading(level):
        let heading: CGFloat = level == 1 ? size + 5 : level == 2 ? size + 3 : level == 3 ? size + 1 : size
        Text(block.text).bqFont(heading, heading + 6, weight: .semibold, relativeTo: .headline).padding(.top, 4)
      case .code:
        Text(block.text).font(.system(size: size - 3, design: .monospaced)).lineSpacing(3)
          .padding(12).frame(maxWidth: .infinity, alignment: .leading).background(BQ.raised, in: RoundedRectangle(cornerRadius: 10))
      case .rule:
        Rectangle().fill(BQ.line).frame(height: 1).padding(.vertical, 4)
      case let .item(marker, depth, task):
        HStack(alignment: .firstTextBaseline, spacing: 8) {
          if let task {
            DesignIcon(task ? "square-check" : "square", size: size - 1).foregroundStyle(task ? BQ.ok : BQ.fg2)
              .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
          } else {
            Text(marker).monospacedDigit().foregroundStyle(BQ.fg2).frame(minWidth: 14, alignment: .leading)
          }
          Text(block.text)
        }
        .bqFont(size, size + 7).padding(.leading, CGFloat(depth) * 18)
      case let .table(columns):
        TableLayout(columns: columns) {
          ForEach(block.rows.indices, id: \.self) { row in
            ForEach(0 ..< columns, id: \.self) { column in
              Text(column < block.rows[row].count ? block.rows[row][column] : "").fontWeight(row == 0 ? .semibold : .regular)
            }
          }
          Rectangle().fill(BQ.line)
        }
        .bqFont(size - 2, size + 3, relativeTo: .subheadline)
      }
    }
    if block.quoted {
      content.foregroundStyle(BQ.fg2).padding(.leading, 12).overlay(alignment: .leading) { Rectangle().fill(BQ.line).frame(width: 3) }
    } else {
      content
    }
  }

  /// A table's cells, row by row, then the rule under the header. Columns that fit keep their width and the others share
  /// what is left, and every cell wraps, so the table is as tall as it draws. SwiftUI's Grid measured wrapped cells but drew
  /// them on one line, and the comment card around it kept the difference as blank space.
  struct TableLayout: Layout {
    let columns: Int
    var spacing: CGFloat = 12
    var rowSpacing: CGFloat = 6

    /// Each column's width within `width`: its widest cell's when that fits an equal share, else an equal share of the rest.
    static func widths(_ ideal: [CGFloat], fitting width: CGFloat) -> [CGFloat] {
      var widths = ideal
      var open = Array(ideal.indices)
      var left = width
      while !open.isEmpty {
        let share = left / CGFloat(open.count)
        let fitting = open.filter { ideal[$0] <= share }
        guard !fitting.isEmpty else {
          open.forEach { widths[$0] = max(0, share) }
          break
        }
        fitting.forEach { left -= ideal[$0] }
        open.removeAll(where: fitting.contains)
      }
      return widths
    }

    private func measure(_ subviews: Subviews, width: CGFloat?) -> (widths: [CGFloat], heights: [CGFloat]) {
      let rows = (subviews.count - 1) / columns
      let cell = { (row: Int, column: Int) in subviews[row * columns + column] }
      let ideal = (0 ..< columns).map { column in (0 ..< rows).map { cell($0, column).sizeThatFits(.unspecified).width }.max() ?? 0 }
      let widths = width.map { Self.widths(ideal, fitting: $0 - spacing * CGFloat(columns - 1)) } ?? ideal
      let heights = (0 ..< rows).map { row in
        (0 ..< columns).map { cell(row, $0).sizeThatFits(ProposedViewSize(width: widths[$0], height: nil)).height }.max() ?? 0
      }
      return (widths, heights)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
      let (widths, heights) = measure(subviews, width: proposal.width)
      // The rule sits under the header, with row spacing on both sides.
      return CGSize(width: widths.reduce(0, +) + spacing * CGFloat(columns - 1), height: heights.reduce(0, +) + rowSpacing * CGFloat(heights.count) + 1)
    }

    func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
      let (widths, heights) = measure(subviews, width: bounds.width)
      var y = bounds.minY
      for (row, height) in heights.enumerated() {
        var x = bounds.minX
        for (column, width) in widths.enumerated() {
          subviews[row * columns + column].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(width: width, height: height))
          x += width + spacing
        }
        y += height + rowSpacing
        if row == 0 {
          subviews[subviews.count - 1].place(at: CGPoint(x: bounds.minX, y: y), proposal: ProposedViewSize(width: bounds.width, height: 1))
          y += 1 + rowSpacing
        }
      }
    }
  }

  /// Inline code on a tinted background, padded by narrow spaces that keep it on one piece of the line.
  private static func code(_ text: AttributedString) -> AttributedString {
    var padded = AttributedString("\u{202F}") + text + AttributedString("\u{202F}")
    padded.inlinePresentationIntent = .code
    padded.backgroundColor = BQ.pill
    return padded
  }

  /// A title as GitHub shows one: text between backticks as inline code, everything else as typed, an unpaired backtick
  /// included.
  static func title(_ text: String) -> AttributedString {
    let parts = text.split(separator: "`", omittingEmptySubsequences: false).map(String.init)
    let paired = parts.count % 2 == 1 ? parts.count : parts.count - 1
    var title = AttributedString()
    for (index, part) in parts.enumerated() {
      if index % 2 == 1, index < paired {
        title += code(AttributedString(part))
      } else {
        title += AttributedString(index % 2 == 1 ? "`" + part : part)
      }
    }
    return title
  }

  /// GitHub's short form for a pasted link: a commit as its first 7 characters, a pull request or issue as `#12`, with
  /// `owner/name` in front when it is another repository's.
  static func short(_ url: URL, repository: String?) -> (text: String, code: Bool)? {
    let parts = url.pathComponents.filter { $0 != "/" }
    guard url.host() == "github.com", url.fragment == nil, parts.count >= 4 else { return nil }
    let owner = "\(parts[0])/\(parts[1])"
    let prefix = owner.caseInsensitiveCompare(repository ?? "") == .orderedSame ? "" : owner
    let sha = parts.count == 4 && parts[2] == "commit" ? parts[3] : parts.count == 6 && parts[2] == "pull" && parts[4] == "commits" ? parts[5] : nil
    if let sha, sha.range(of: "^[0-9a-f]{7,40}$", options: .regularExpression) != nil {
      return (prefix.isEmpty ? String(sha.prefix(7)) : "\(prefix)@\(sha.prefix(7))", true)
    }
    if parts.count == 4, ["pull", "issues"].contains(parts[2]), Int(parts[3]) != nil {
      return ("\(prefix)#\(parts[3])", false)
    }
    return nil
  }

  private final class Parsed {
    let blocks: [Block]

    init(_ blocks: [Block]) {
      self.blocks = blocks
    }
  }

  /// Parsing is the costly part and a screen redraws its comments often, so each text is parsed once and kept.
  private static let parsed = NSCache<NSString, Parsed>()

  static func blocks(_ text: String, repository: String? = nil) -> [Block] {
    let key = "\(repository ?? "")\n\(text)" as NSString
    if let cached = parsed.object(forKey: key) {
      return cached.blocks
    }
    let blocks = parse(text, repository: repository)
    parsed.setObject(Parsed(blocks), forKey: key)
    return blocks
  }

  private static func parse(_ text: String, repository: String?) -> [Block] {
    let source = text.replacingOccurrences(of: #"<!--[\s\S]*?(-->|$)"#, with: "", options: .regularExpression)
    guard let parsed = try? AttributedString(markdown: source, options: .init(interpretedSyntax: .full, failurePolicy: .returnPartiallyParsedIfPossible))
    else { return [Block(kind: .paragraph, text: AttributedString(source))] }
    var blocks: [Block] = []
    var keys: [Int] = []
    var rowKeys: [Int] = []
    var startedItems = Set<Int>()
    for run in parsed.runs {
      var piece = AttributedString(parsed[run.range])
      let inline = run.inlinePresentationIntent ?? []
      if inline.contains(.softBreak) || inline.contains(.lineBreak) {
        piece = AttributedString("\n")
      } else if inline.contains(.inlineHTML) || inline.contains(.blockHTML) {
        let html = String(piece.characters)
        let kept = html.replacingOccurrences(of: #"<br\s*/?>"#, with: "\n", options: [.regularExpression, .caseInsensitive])
          .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        piece = AttributedString(inline.contains(.blockHTML) ? kept.trimmingCharacters(in: .whitespacesAndNewlines) : kept)
        if piece.characters.isEmpty {
          continue
        }
      } else if inline.contains(.code) {
        piece = Self.code(piece)
      } else if let link = run.link, String(piece.characters) == link.absoluteString, let short = Self.short(link, repository: repository) {
        piece = short.code ? Self.code(AttributedString(short.text)) : AttributedString(short.text)
        piece.link = link
      }
      let components = run.presentationIntent?.components ?? []
      if let table = components.first(where: {
        if case .table = $0.kind {
          true
        } else {
          false
        }
      }), case let .table(columns) = table.kind {
        let row = components.first {
          if case .tableHeaderRow = $0.kind {
            true
          } else if case .tableRow = $0.kind {
            true
          } else {
            false
          }
        }?.identity ?? 0
        let cell = components.first.map {
          if case let .tableCell(column) = $0.kind {
            column
          } else {
            0
          }
        } ?? 0
        if keys.last != table.identity {
          blocks.append(Block(kind: .table(columns: columns.count)))
          keys.append(table.identity)
        }
        if rowKeys.last != row {
          blocks[blocks.count - 1].rows.append(Array(repeating: AttributedString(), count: columns.count))
          rowKeys.append(row)
        }
        if cell < columns.count {
          blocks[blocks.count - 1].rows[blocks[blocks.count - 1].rows.count - 1][cell].append(piece)
        }
        continue
      }
      // A run outside any block is HTML; each one stands alone.
      let key = components.first?.identity ?? -(blocks.count + 1)
      if keys.last == key {
        blocks[blocks.count - 1].text.append(piece)
        continue
      }
      var block = Block(kind: .paragraph, text: piece, quoted: components.contains { $0.kind == .blockQuote })
      if let first = components.first {
        switch first.kind {
        case let .header(level): block.kind = .heading(level)
        case .codeBlock: block.kind = .code
        case .thematicBreak: block.kind = .rule
        default: break
        }
      }
      let items = components.filter {
        if case .listItem = $0.kind {
          true
        } else {
          false
        }
      }
      if block.kind == .paragraph, let item = items.first, case let .listItem(ordinal) = item.kind {
        let ordered = components.first { $0.kind == .orderedList || $0.kind == .unorderedList }?.kind == .orderedList
        let first = startedItems.insert(item.identity).inserted
        block.kind = .item(marker: first ? (ordered ? "\(ordinal)." : "•") : "", depth: items.count - 1, task: nil)
      }
      blocks.append(block)
      keys.append(key)
    }
    return blocks.compactMap { block in
      var block = block
      if case .code = block.kind {
        while block.text.characters.last == "\n" {
          block.text.characters.removeLast()
        }
      }
      if case let .item(marker, depth, _) = block.kind, !marker.isEmpty {
        let line = String(block.text.characters)
        for (prefix, done) in [("[ ] ", false), ("[x] ", true), ("[X] ", true)] where line.hasPrefix(prefix) {
          block.text.removeSubrange(block.text.startIndex ..< block.text.index(block.text.startIndex, offsetByCharacters: prefix.count))
          block.kind = .item(marker: marker, depth: depth, task: done)
        }
      }
      return block.kind != .paragraph || !String(block.text.characters).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? block : nil
    }
  }
}
