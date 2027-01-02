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
/// numbered and task lists, quotes, code blocks, tables, rules and folded `<details>` sections. Foundation parses it; HTML
/// comments are dropped and other HTML keeps its text and simple looks. Lines wrap rather than scroll sideways. Inline code
/// sits on a tinted background, a code block on a muted one in the desktop's code colors, a `diff` block and a review thread's
/// `suggestion` as removed lines in red and added ones in green, and a pasted GitHub link to a commit, pull request or issue
/// reads as GitHub shows it, such as `f91e967` or `#12`.
struct MarkdownView: View {
  @Environment(\.inBubble) private var inBubble
  let text: String
  var size: CGFloat = 17
  /// The repository the text belongs to, so its own links drop the repository name.
  var repository: String?
  /// A folded section's blocks, shown instead of `text`'s.
  var folded: [Block]?
  var style = Style.github
  /// The lines a `suggestion` block replaces, which it then shows as a change; without them it stays plain code.
  var replaced: [PatchView.Line]?
  /// Only for a chat, which also has the Mac's green links and plain code blocks: what stands in place of a link that reads as one of
  /// these, in small letters.
  var tags: [String: LinkTag]?
  /// The words of a search that found it, which are marked.
  var found: String?

  /// GitHub's look for pull requests and comments; a conversation's reply sets blocks closer, inline code smaller, and code
  /// blocks under their language with a copy button, scrolling sideways inside themselves.
  enum Style {
    case github, conversation
  }

  var body: some View {
    let blocks = folded ?? Self.blocks(text, repository: repository)
    VStack(alignment: .leading, spacing: 0) {
      ForEach(pieces(blocks), id: \.lowerBound) { piece in
        let index = piece.lowerBound
        Group {
          if case let .alert(kind) = blocks[index].kind {
            alertBox(kind, blocks[piece].dropFirst().map(\.unquoted))
          } else {
            block(blocks[index])
          }
        }
        .padding(.top, index == 0 ? 0 : blocks[index].slateGap(after: blocks[index - 1], style: style))
      }
    }
    .frame(maxWidth: inBubble ? nil : .infinity, alignment: .leading)
    .tint(tags == nil ? Slate.brandText : Slate.chatAccent)
  }

  private var codeFill: Color {
    inBubble ? Slate.bubbleFill : Slate.muted
  }

  /// Each block alone, or on a Slate page an alert with the quote under it, which share one box.
  private func pieces(_ blocks: [Block]) -> [Range<Int>] {
    var pieces: [Range<Int>] = []
    for index in blocks.indices {
      if let last = pieces.last, blocks[last.lowerBound].isAlert, blocks[index].quoted, !blocks[index].isAlert {
        pieces[pieces.count - 1] = last.lowerBound ..< index + 1
      } else {
        pieces.append(index ..< index + 1)
      }
    }
    return pieces
  }

  /// Slate's Alert: the kind's icon and title, then its words at their smaller size, in a bordered box. Only a warning or a caution
  /// is colored.
  private func alertBox(_ kind: String, _ words: [Block]) -> some View {
    let look = Self.alert(kind)
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    return HStack(alignment: .top, spacing: 12) {
      DesignIcon(look.icon, size: 16).padding(.top, 2)
        .foregroundStyle(kind == "WARNING" ? Slate.warningText : kind == "CAUTION" ? Slate.destructive : Slate.foreground)
      VStack(alignment: .leading, spacing: 4) {
        Text(look.title).slateText(.ui).foregroundStyle(Slate.foreground)
        if !words.isEmpty {
          MarkdownView(text: "", size: size, repository: repository, folded: words, style: .conversation, tags: tags).foregroundStyle(Slate.mutedForeground)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 16).padding(.vertical, 12)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  struct Block: Equatable {
    enum Kind: Equatable {
      case paragraph, heading(Int), code, rule
      /// `marker` is "•" or "3." on an item's first paragraph and empty on the rest; `task` is its box, if any.
      case item(marker: String, depth: Int, task: Bool?)
      case table(columns: Int)
      /// A `<details>` section: `text` is its summary and `children` what it folds; `open` when it starts unfolded.
      case details(open: Bool)
      /// A line that is only a permalink to code, which GitHub embeds as the lines it names; `text` is its short link.
      case permalink(URL)
      /// A quote that starts `[!NOTE]`, `[!TIP]`, `[!IMPORTANT]`, `[!WARNING]` or `[!CAUTION]`: GitHub's alert, titled by its kind.
      case alert(String)
    }

    var kind: Kind
    var text = AttributedString()
    var quoted = false
    /// Table rows, the header first.
    var rows: [[AttributedString]] = []
    var children: [Block] = []
    /// A code block's language, as its fence names it.
    var language: String?

    /// Slate's Prose spacing; a conversation's blocks sit closer.
    func slateGap(after previous: Self, style: Style) -> CGFloat {
      if case .item = kind, case .item = previous.kind {
        return 4
      }
      if style == .conversation {
        return 8
      }
      if case .heading = kind {
        return 24
      }
      return 16
    }

    var isAlert: Bool {
      if case .alert = kind {
        return true
      }
      return false
    }

    var unquoted: Self {
      var block = self
      block.quoted = false
      return block
    }
  }

  /// The words' type on a Slate page.
  private var words: SlateText {
    style == .conversation ? .muted : .p
  }

  /// Slate's Prose headings, none larger than a page's title; a conversation's stay as small as its words.
  private func heading(_ level: Int) -> SlateText {
    guard style != .conversation else { return .ui }
    return switch level {
    case 1, 2: .h4
    default: SlateText(size: 16, line: 24, weight: .semibold, relativeTo: .headline)
    }
  }

  @ViewBuilder private func block(_ block: Block) -> some View {
    let content = Group {
      switch block.kind {
      case .paragraph:
        LongText(text: styled(block.text)) { TaggedText(text: $0, tags: tags).slateText(words) }
      case let .heading(level):
        let ruled = level == 2 && style == .github
        LongText(text: marked(Self.slate(block.text, heading(level)))) { TaggedText(text: $0, tags: nil).slateText(heading(level)) }
          .frame(maxWidth: ruled ? .infinity : nil, alignment: .leading).padding(.bottom, ruled ? 8 : 0)
          .overlay(alignment: .bottom) {
            if ruled {
              SlateDivider()
            }
          }
      case .code where tags != nil:
        ScrollView(.horizontal, showsIndicators: false) {
          LongText(text: marked(block.text)) { TaggedText(text: $0, tags: nil).slateText(.diff).fixedSize() }.padding(.horizontal, 12).padding(.vertical, 10)
        }
        .background(codeFill, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
      case .code where style == .conversation:
        CodeBlock(code: block.text, language: block.language)
      case .code where block.language?.lowercased() == "suggestion" && replaced != nil:
        changes((replaced ?? []) + Self.suggested(String(block.text.characters), from: replaced?.first?.number))
      case .code where block.language?.lowercased() == "diff":
        changes(Self.diffLines(String(block.text.characters)))
      case .code:
        LongText(text: block.text) { Text($0).slateText(SlateText(size: 14, line: 22, mono: true, relativeTo: .subheadline)) }
          .padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
          .background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.insetRadius))
      case .rule:
        Rectangle().fill(Slate.border).frame(height: 1).padding(.vertical, 4)
      case let .item(marker, depth, task):
        HStack(alignment: .firstTextBaseline, spacing: style == .conversation ? 10 : 8) {
          if let task {
            DesignIcon(task ? "square-check" : "square", size: size - 1).foregroundStyle(task ? Slate.foreground : Slate.mutedForeground)
              .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
          } else {
            Text(marker).monospacedDigit().foregroundStyle(Slate.mutedForeground).frame(minWidth: style == .conversation && marker == "•" ? 0 : 14, alignment: .leading)
          }
          LongText(text: styled(block.text), spacing: max(0, words.line - words.size * 1.3)) { TaggedText(text: $0, tags: tags) }
        }
        .slateText(words).padding(.leading, CGFloat(min(depth, Self.deepest)) * 18)
      case let .table(columns):
        TableLayout(columns: columns) {
          ForEach(block.rows.indices, id: \.self) { row in
            ForEach(0 ..< columns, id: \.self) { column in
              let cell = column < block.rows[row].count ? block.rows[row][column] : ""
              LongText(text: Self.slate(cell, row == 0 ? .ui : .muted)) { Text($0) }.font(row == 0 ? SlateText.ui.font : SlateText.muted.font)
                .foregroundStyle(row == 0 ? Slate.mutedForeground : Slate.foreground)
            }
          }
          Rectangle().fill(Slate.border)
        }
        .slateText(.muted)
      case let .details(open):
        Disclosure(block: block, open: open, size: size, tags: tags)
      case let .permalink(url):
        PermalinkSnippet(url: url, short: block.text, size: size)
      case .alert:
        // Drawn with the quote under it, in one box.
        EmptyView()
      }
    }
    if block.quoted {
      // Muted words on a bubble would be 4.4:1 in light.
      content.foregroundStyle(inBubble ? Slate.foreground.opacity(0.75) : Slate.mutedForeground).padding(.leading, 16)
        .overlay(alignment: .leading) { Rectangle().fill(Slate.border).frame(width: 2) }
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

  /// A conversation's inline code is set a step smaller than the words around it.
  private func styled(_ text: AttributedString) -> AttributedString {
    marked(Self.slate(text, words, code: codeFill))
  }

  private func marked(_ text: AttributedString) -> AttributedString {
    found.map { ChatFind.marked(text, $0) } ?? text
  }

  /// Text with Slate's faces where they differ from the words around them: code, bold, italic, links and small print. Each run
  /// names its face, since a bundled font has no bold or italic for iOS to switch to by itself.
  static func slate(_ text: AttributedString, _ words: SlateText, code: Color = Slate.muted) -> AttributedString {
    var styled = text
    for run in text.runs {
      var intent = run.inlinePresentationIntent ?? []
      if run.swiftUI.font != nil {
        styled[run.range].swiftUI.font = SlateText.caption.weight(.regular).font
      }
      if run.swiftUI.foregroundColor != nil {
        styled[run.range].swiftUI.foregroundColor = Slate.mutedForeground
      }
      if intent.contains(.code) {
        styled[run.range].swiftUI.font = SlateText(size: words.size * 0.875, line: words.line, mono: true, relativeTo: words.relativeTo).font
        styled[run.range].swiftUI.backgroundColor = code
        // Muted words on this fill would be 4.4:1 in light.
        if run.link == nil {
          styled[run.range].swiftUI.foregroundColor = Slate.foreground
        }
      } else if intent.contains(.stronglyEmphasized) {
        styled[run.range].swiftUI.font = words.weight(.semibold).font
      } else if intent.contains(.emphasized) {
        styled[run.range].swiftUI.font = words.italic
      }
      if run.link != nil {
        styled[run.range].swiftUI.underlineStyle = .single
      }
      intent.subtract([.code, .stronglyEmphasized, .emphasized])
      styled[run.range].inlinePresentationIntent = intent.isEmpty ? nil : intent
    }
    return styled
  }

  /// Inline code on a tinted background, padded by narrow spaces that keep it on one piece of the line.
  private static func code(_ text: AttributedString) -> AttributedString {
    var padded = AttributedString("\u{202F}") + text + AttributedString("\u{202F}")
    padded.inlinePresentationIntent = .code
    padded.backgroundColor = Slate.muted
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

  /// GitHub's short form for a pasted link: a commit as its first 7 characters, a pull request or issue as `#12`, a comment
  /// on one as `#12 (comment)`, and a permalink to code as its file and lines at the commit, `File.java#L143 4f50ae6`; another
  /// repository's name goes in front, as `owner/name#12` or `owner/name@4f50ae6`. Any other long address reads as its site and
  /// the last part of its path, never in full.
  static func short(_ url: URL, repository: String?) -> AttributedString? {
    let parts = url.pathComponents.filter { $0 != "/" }
    let commit = { (sha: String) in sha.range(of: "^[0-9a-f]{7,40}$", options: .regularExpression) != nil }
    if url.host() == "github.com", parts.count >= 4 {
      let owner = "\(parts[0])/\(parts[1])"
      let prefix = owner.caseInsensitiveCompare(repository ?? "") == .orderedSame ? "" : owner
      let at = { (sha: String) in code(AttributedString(prefix.isEmpty ? String(sha.prefix(7)) : "\(prefix)@\(sha.prefix(7))")) }
      if url.fragment == nil, parts.count == 4, parts[2] == "commit", commit(parts[3]) {
        return at(parts[3])
      }
      if url.fragment == nil, parts.count == 6, parts[2] == "pull", parts[4] == "commits", commit(parts[5]) {
        return at(parts[5])
      }
      if parts.count == 4, ["pull", "issues"].contains(parts[2]), Int(parts[3]) != nil {
        return AttributedString(url.fragment == nil ? "\(prefix)#\(parts[3])" : String(localized: "\(prefix)#\(parts[3]) (comment)"))
      }
      if parts.count >= 5, parts[2] == "blob", commit(parts[3]), let file = parts.last {
        // The file and lines are the link; "at" and the commit read beside it, as GitHub sets them.
        let lines = url.fragment.flatMap { $0.wholeMatch(of: /L\d+(-L\d+)?/) }.map { "#\($0.output.0)" } ?? ""
        var name = AttributedString("\(file)\(lines)")
        name.link = url
        var word = AttributedString(String(localized: " at "))
        word.foregroundColor = Slate.mutedForeground
        return name + word + at(parts[3])
      }
    }
    guard url.absoluteString.count > 40, let host = url.host() else { return nil }
    let site = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    guard let last = parts.last.map({ $0.count > 32 ? "\($0.prefix(31))…" : $0 }) else { return AttributedString(site) }
    return AttributedString(parts.count > 1 ? "\(site)/…/\(last)" : "\(site)/\(last)")
  }

  /// A paragraph cut around each line that is only a permalink to code, which then shows the lines it names.
  static func embeds(_ block: Block) -> [Block] {
    guard block.kind == .paragraph, !block.quoted, block.text.runs.contains(where: { $0.link.map(isPermalink) == true }) else { return [block] }
    var blocks: [Block] = []
    var paragraph = AttributedString()
    let text = block.text
    var start = text.startIndex
    while start < text.endIndex {
      let end = text.characters[start...].firstIndex(of: "\n") ?? text.endIndex
      let line = AttributedString(text[start ..< end])
      let links = Set(line.runs.compactMap(\.link))
      // Beside the link only its "at" and commit, as the short form reads, or spaces.
      let alone = line.runs.filter { $0.link == nil }.allSatisfy { run in
        let words = String(line[run.range].characters).trimmingCharacters(in: .whitespaces)
        return words.isEmpty || words == String(localized: "at") || run.inlinePresentationIntent?.contains(.code) == true
      }
      if links.count == 1, let url = links.first, alone, isPermalink(url) {
        if paragraph.characters.last == "\n" {
          paragraph.characters.removeLast()
        }
        if !paragraph.characters.isEmpty {
          blocks.append(Block(kind: .paragraph, text: paragraph))
        }
        paragraph = AttributedString()
        blocks.append(Block(kind: .permalink(url), text: line))
      } else {
        paragraph += line
        if end < text.endIndex {
          paragraph += AttributedString("\n")
        }
      }
      start = end < text.endIndex ? text.index(afterCharacter: end) : end
    }
    if !paragraph.characters.isEmpty {
      blocks.append(Block(kind: .paragraph, text: paragraph))
    }
    return blocks
  }

  /// Each quote that starts with GitHub's alert marker, such as `[!NOTE]`, gets the alert's title in place of the raw marker.
  static func alerts(_ blocks: [Block]) -> [Block] {
    var result: [Block] = []
    for (index, block) in blocks.enumerated() {
      let starts = index == 0 || !blocks[index - 1].quoted
      let text = String(block.text.characters)
      guard block.quoted, starts, block.kind == .paragraph,
            let marker = text.prefixMatch(of: /\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\][ \t]*\n?/.ignoresCase())
      else {
        result.append(block)
        continue
      }
      result.append(Block(kind: .alert(marker.output.1.uppercased()), quoted: true))
      var rest = block
      rest.text = AttributedString(block.text[block.text.index(block.text.startIndex, offsetByCharacters: marker.output.0.count)...])
      if !String(rest.text.characters).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        result.append(rest)
      }
    }
    return result
  }

  /// An alert's title and icon, as GitHub draws them.
  static func alert(_ kind: String) -> (title: String, icon: String) {
    switch kind {
    case "TIP": (String(localized: "Tip"), "lightbulb")
    case "IMPORTANT": (String(localized: "Important"), "info")
    case "WARNING": (String(localized: "Warning"), "triangle-alert")
    case "CAUTION": (String(localized: "Caution"), "octagon-alert")
    default: (String(localized: "Note"), "info")
    }
  }

  /// A link to lines of a file at a commit on GitHub, such as `…/blob/4f50ae6…/src/File.java#L141-L144`.
  static func isPermalink(_ url: URL) -> Bool {
    let parts = url.pathComponents.filter { $0 != "/" }
    return url.host() == "github.com" && parts.count >= 5 && parts[2] == "blob" && parts[3].wholeMatch(of: /[0-9a-f]{7,40}/) != nil
      && url.fragment?.wholeMatch(of: /L\d+(-L\d+)?/) != nil
  }

  /// Changed lines as a diff shows them, on a code block's background.
  private func changes(_ lines: [PatchView.Line]) -> some View {
    let numbered = lines.contains { $0.number != nil }
    return VStack(alignment: .leading, spacing: 0) {
      ForEach(lines.indices, id: \.self) { SlateDiffLine(line: lines[$0], numbered: numbered) }
    }
    .padding(.vertical, 4)
    .background(Slate.muted)
    .clipShape(RoundedRectangle(cornerRadius: Slate.insetRadius))
    .accessibilityElement(children: .combine)
  }

  /// A suggestion's lines, added from the first line it replaces, as the desktop numbers them; none when it deletes.
  // ponytail: a suggestion of exactly one blank line reads as a deletion too, as on the desktop.
  static func suggested(_ code: String, from start: Int?) -> [PatchView.Line] {
    guard !code.isEmpty else { return [] }
    return code.split(separator: "\n", omittingEmptySubsequences: false).enumerated().map { offset, line in
      PatchView.Line(kind: .added, number: start.map { $0 + offset }, text: String(line))
    }
  }

  /// A `diff` block's lines: green after a "+", red after a "-", without the sign; others keep their words.
  static func diffLines(_ code: String) -> [PatchView.Line] {
    code.split(separator: "\n", omittingEmptySubsequences: false).map { line in
      let kind: PatchView.Line.Kind = line.hasPrefix("+") ? .added : line.hasPrefix("-") ? .removed : .context
      return PatchView.Line(kind: kind, number: nil, text: String(kind == .context && !line.hasPrefix(" ") ? line : line.dropFirst()))
    }
  }

  /// Comments, strings, numbers, then words, with a call's opening parenthesis after its name.
  private static let token = try! NSRegularExpression(pattern: [
    #"(//.*|/\*[\s\S]*?(?:\*/|\z)|(?<!\S)(?:#|--)(?:[\s!].*|$))"#,
    #"("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`)"#,
    #"(\b(?:0[xX][\dA-Fa-f_]+|\d[\d_]*(?:\.\d+)?(?:[eE][+-]?\d+)?)[lLfFdDuU]?\b)"#,
    #"([A-Za-z_$][\w$]*)(\s*\()?"#,
  ].joined(separator: "|"), options: .anchorsMatchLines)

  /// The keywords of the languages pull requests mostly show, and SQL's as written in capitals.
  private static let keywords: Set<String> = [
    "abstract", "as", "assert", "async", "await", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "def",
    "default", "defer", "del", "do", "done", "double", "elif", "else", "enum", "esac", "except", "export", "extends", "extension", "fi",
    "final", "finally", "float", "fn", "for", "from", "fun", "func", "function", "guard", "if", "impl", "implements", "import", "in",
    "instanceof", "int", "interface", "is", "lambda", "let", "long", "mut", "new", "not", "override", "package", "pass", "private",
    "protected", "pub", "public", "raise", "return", "sealed", "self", "Self", "short", "static", "struct", "super", "switch",
    "synchronized", "then", "this", "throw", "throws", "trait", "try", "typeof", "use", "val", "var", "void", "when", "where", "while",
    "with", "yield",
    "ALL", "ALTER", "AND", "AS", "BETWEEN", "BY", "CASE", "CAST", "CREATE", "DELETE", "DISTINCT", "DROP", "ELSE", "END", "EXISTS", "FROM",
    "GROUP", "HAVING", "IN", "INNER", "INSERT", "INTO", "IS", "JOIN", "LEFT", "LIKE", "LIMIT", "NOT", "ON", "OR", "ORDER", "OUTER",
    "RIGHT", "SELECT", "SET", "TABLE", "THEN", "UNION", "UPDATE", "VALUES", "WHEN", "WHERE", "WITH",
  ]

  private static let literals: Set<String> = ["true", "false", "null", "nil", "None", "True", "False", "undefined", "NULL", "TRUE", "FALSE"]

  /// Code colored as the desktop colors it with highlight.js, whatever its language: comments, strings, numbers, keywords,
  /// constants and calls. Other words keep the text's color.
  // ponytail: one word list for every language, so a word that is a keyword elsewhere colors as one; key the lists by the
  // fence's language if that misleads.
  static func colored(_ code: String) -> AttributedString {
    let text = code as NSString
    var colored = AttributedString()
    var end = 0
    // Put together piece by piece: to find a word's place in the whole again for each one takes seconds in a long log.
    for match in token.matches(in: code, range: NSRange(location: 0, length: text.length)) {
      let group = (1 ... 4).first { match.range(at: $0).location != NSNotFound } ?? 4
      let range = match.range(at: group)
      let word = text.substring(with: range)
      let color: Color? = switch group {
      case 1: Slate.codeComment
      case 2: Slate.codeString
      case 3: Slate.codeConstant
      default:
        if keywords.contains(word) {
          Slate.codeKeyword
        } else if literals.contains(word) || word.wholeMatch(of: /[A-Z][A-Z\d_]+/) != nil {
          Slate.codeConstant
        } else {
          match.range(at: 5).location == NSNotFound ? nil : Slate.codeFunction
        }
      }
      guard let color else { continue }
      var piece = AttributedString(word)
      piece.swiftUI.foregroundColor = color
      colored += AttributedString(text.substring(with: NSRange(location: end, length: range.location - end))) + piece
      end = NSMaxRange(range)
    }
    return colored + AttributedString(text.substring(from: end))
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
    var left = (cells: mostCells, permalinks: mostPermalinks)
    let blocks = bounded(parse(text, repository: repository), &left)
    parsed.setObject(Parsed(blocks), forKey: key)
    return blocks
  }

  /// How many cells a text's tables may have: each is a view, made and measured with all the others, so that a few thousand characters of
  /// table can take a minute and all the memory. A table with more shows its rows as they're written.
  private static let mostCells = 2000

  /// How many permalinks a text shows with their lines: each is a file to read with this person's sign-in, which GitHub answers only so often an
  /// hour, and one comment has room for a thousand. The rest are links.
  private static let mostPermalinks = 10

  private static func bounded(_ blocks: [Block], _ left: inout (cells: Int, permalinks: Int)) -> [Block] {
    blocks.map { block in
      var block = block
      block.children = bounded(block.children, &left)
      if case .permalink = block.kind {
        left.permalinks -= 1
        return left.permalinks < 0 ? Block(kind: .paragraph, text: block.text, quoted: block.quoted) : block
      }
      guard case let .table(columns) = block.kind else { return block }
      let cells = columns * block.rows.count
      guard cells > left.cells else {
        left.cells -= cells
        return block
      }
      let rows = block.rows.map { $0.map { String($0.characters).replacing("\n", with: " ") }.joined(separator: " | ") }
      return Block(kind: .code, text: AttributedString(rows.joined(separator: "\n")), quoted: block.quoted)
    }
  }

  /// A text can nest thousands of sections or lists, too deep to draw: past this many the rest is words.
  private static let deepest = 10

  private static func parse(_ text: String, repository: String?, depth: Int = 0) -> [Block] {
    let source = text.replacingOccurrences(of: #"<!--[\s\S]*?(-->|$)"#, with: "", options: .regularExpression)
    return (depth < deepest ? disclosures(source) : [(source, nil, false)]).flatMap { part -> [Block] in
      guard let summary = part.summary else { return alerts(markdown(part.text, repository: repository).flatMap(embeds)) }
      let title = markdown(summary, repository: repository).first?.text ?? AttributedString(summary)
      return [Block(kind: .details(open: part.open), text: title, children: parse(part.text, repository: repository, depth: depth + 1))]
    }
  }

  /// Where a text's last tag ends, so that the end of one that's never closed isn't looked for through all the rest, again for each.
  private static func lastTag(_ text: some StringProtocol) -> String.Index {
    text.lastIndex(of: ">").map(text.index(after:)) ?? text.startIndex
  }

  /// The text cut at each outer `<details>` outside a code block: the Markdown before it, then the section's summary and what
  /// it folds, up to its matching `</details>` or, left open, the end. Foundation reads HTML only as text.
  static func disclosures(_ source: String) -> [(text: String, summary: String?, open: Bool)] {
    var parts: [(text: String, summary: String?, open: Bool)] = []
    var plain = ""
    var fence: Substring?
    let last = lastTag(source)
    // Made once: for each line again, they'd cost more than all the rest.
    let opening = /<details(\s[^>]*)?>/.ignoresCase()
    let either = /<(\/?)details(?:\s[^>]*)?>/.ignoresCase()
    var rest = source[...]
    while !rest.isEmpty {
      let line = rest.prefix { $0 != "\n" }
      let start = line.drop { $0 == " " }
      if let marker = fence {
        if start.hasPrefix(marker) {
          fence = nil
        }
      } else if start.hasPrefix("```") || start.hasPrefix("~~~") {
        fence = start.prefix(3)
      } else if let open = line[..<lastTag(line)].firstMatch(of: opening) {
        parts.append((plain + rest[..<open.range.lowerBound], nil, false))
        plain = ""
        var depth = 0
        var end = (inner: rest.endIndex, after: rest.endIndex)
        var tags = rest[open.range.lowerBound ..< last]
        while let tag = tags.firstMatch(of: either) {
          depth += tag.output.1.isEmpty ? 1 : -1
          if depth == 0 {
            end = (tag.range.lowerBound, tag.range.upperBound)
            break
          }
          tags = tags[tag.range.upperBound...]
        }
        var inner = rest[open.range.upperBound ..< end.inner]
        var summary = String(localized: "Details")
        if let found = inner.firstMatch(of: /^\s*<summary(?:\s[^>]*)?>([\s\S]*?)<\/summary>/.ignoresCase()) {
          summary = String(found.output.1)
          inner = inner[found.range.upperBound...]
        }
        parts.append((String(inner), summary, open.output.1?.localizedCaseInsensitiveContains("open") == true))
        rest = rest[end.after...]
        continue
      }
      plain += line
      rest = rest[line.endIndex...]
      if !rest.isEmpty {
        plain += "\n"
        rest = rest.dropFirst()
      }
    }
    parts.append((plain, nil, false))
    return parts.filter { $0.summary != nil || !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
  }

  /// The look an open HTML tag gives the text after it, until it closes or its block ends.
  private struct InlineStyle {
    var link: URL?
    var bold = false
    var italic = false
    var code = false
    var small = false

    func applied(to text: AttributedString) -> AttributedString {
      guard !text.characters.isEmpty else { return text }
      var text = code ? MarkdownView.code(text) : text
      var intent = text.inlinePresentationIntent ?? []
      if bold {
        intent.insert(.stronglyEmphasized)
      }
      if italic {
        intent.insert(.emphasized)
      }
      if !intent.isEmpty {
        text.inlinePresentationIntent = intent
      }
      if let link, text.link == nil {
        text.link = link
      }
      if small {
        text.swiftUI.font = .footnote
        text.swiftUI.foregroundColor = Slate.mutedForeground
      }
      return text
    }
  }

  /// HTML as GitHub shows it: `<br>` breaks the line, an image reads as its description, linked to it, links, bold, italics,
  /// code and small print keep their look, and other tags keep only their text. An image without a description is decoration
  /// and is left out.
  private static func html(_ fragment: String, style: inout InlineStyle) -> AttributedString {
    var result = AttributedString()
    let last = lastTag(fragment)
    let tags = /<(\/?)([A-Za-z][A-Za-z0-9]*)([^>]*)>/
    let named = /([\w-]{1,40})\s*=\s*["']([^"']*)["']/
    var rest = fragment[...]
    // ponytail: entities stay as typed; decode them if a host's HTML shows `&amp;` on screen.
    while let tag = rest[..<last].firstMatch(of: tags) {
      result += style.applied(to: AttributedString(String(rest[..<tag.range.lowerBound])))
      let closing = !tag.output.1.isEmpty
      let attributes = Dictionary(tag.output.3.matches(of: named).map { ($0.output.1.lowercased(), String($0.output.2)) }) { first, _ in first }
      switch tag.output.2.lowercased() {
      case "br": result += AttributedString("\n")
      case "img":
        if let alt = attributes["alt"], !alt.trimmingCharacters(in: .whitespaces).isEmpty {
          var image = style.applied(to: AttributedString(alt))
          image.link = attributes["src"].flatMap(URL.init(string:))
          result += image
        }
      case "a": style.link = closing ? nil : attributes["href"].flatMap(URL.init(string:))
      case "b", "strong": style.bold = !closing
      case "i", "em": style.italic = !closing
      case "code", "kbd", "tt": style.code = !closing
      case "sub", "sup", "small": style.small = !closing
      default: break
      }
      rest = rest[tag.range.upperBound...]
    }
    return result + style.applied(to: AttributedString(String(rest)))
  }

  /// With neither https:// nor a path only these endings make an address, since `README.md` and `main.rs` name files.
  private static let address = #/https?://\S*|^(?:[\p{L}\p{N}-]+\.)+(?:\p{L}{2,}/|(?:com|org|net|edu|gov|io|dev|app|ai|co|eu|uk|de|fr|nl|jp|cn)(?=[:?\#]|[^\p{L}\p{N}]*$))/#
    .ignoresCase()

  /// Each link whose words are the address of another site reads as where it goes: whoever wrote it chose both. The Mac's rule.
  private static func honest(_ text: AttributedString) -> AttributedString {
    guard text.runs.contains(where: { $0.link != nil }) else { return text }
    let host = { (url: URL?) in url?.host()?.lowercased().replacing(/^www\./, with: "") }
    var honest = AttributedString()
    for (link, range) in text.runs[\.link] {
      // Without what doesn't show, and letters of another shape as what they look like.
      let words = String(text[range].characters).precomposedStringWithCompatibilityMapping
        .replacingOccurrences(of: #"\p{Default_Ignorable_Code_Point}"#, with: "", options: .regularExpression).drop { !$0.isLetter && !$0.isNumber }
      guard let link, let address = words.firstMatch(of: address)?.output else {
        honest += text[range]
        continue
      }
      let named = host(URL(string: address.lowercased().hasPrefix("http") ? String(address) : "https://\(address)"))
      if named != nil, named == host(link) {
        honest += text[range]
      } else {
        var place = short(link, repository: nil) ?? AttributedString(link.absoluteString)
        place.link = link
        honest += place
      }
    }
    return honest
  }

  private static func markdown(_ source: String, repository: String?) -> [Block] {
    guard let parsed = try? AttributedString(markdown: source, options: .init(interpretedSyntax: .full, failurePolicy: .returnPartiallyParsedIfPossible))
    else { return [Block(kind: .paragraph, text: AttributedString(source))] }
    var blocks: [Block] = []
    var keys: [Int] = []
    var rowKeys: [Int] = []
    var startedItems = Set<Int>()
    var style = InlineStyle()
    var owner: Int?
    for run in parsed.runs {
      var piece = AttributedString(parsed[run.range])
      let inline = run.inlinePresentationIntent ?? []
      // An HTML tag's look ends with its paragraph, list item or table cell, as a browser closes it there.
      if run.presentationIntent?.components.first?.identity != owner {
        owner = run.presentationIntent?.components.first?.identity
        style = InlineStyle()
      }
      if inline.contains(.softBreak) || inline.contains(.lineBreak) {
        piece = AttributedString("\n")
      } else if inline.contains(.inlineHTML) || inline.contains(.blockHTML) {
        piece = Self.html(String(piece.characters), style: &style)
        if inline.contains(.blockHTML) {
          while piece.characters.first?.isWhitespace == true {
            piece.characters.removeFirst()
          }
          while piece.characters.last?.isWhitespace == true {
            piece.characters.removeLast()
          }
        }
        if piece.characters.isEmpty {
          continue
        }
      } else {
        if let image = run.imageURL {
          piece.link = image
        } else if inline.contains(.code) {
          piece = Self.code(piece)
        } else if let link = run.link, String(piece.characters) == link.absoluteString, let short = Self.short(link, repository: repository) {
          piece = short
          if !piece.runs.contains(where: { $0.link != nil }) {
            piece.link = link
          }
        }
        piece = style.applied(to: piece)
      }
      // Said by its block from here on. Left in, each line's break would look different from its words, which makes a long text slow to set.
      piece.presentationIntent = nil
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
          blocks[blocks.count - 1].rows.append([])
          rowKeys.append(row)
        }
        if cell < columns.count {
          let (table, last) = (blocks.count - 1, blocks[blocks.count - 1].rows.count - 1)
          // Only up to the last cell with words: a row of one under a thousand headers would keep a thousand.
          while blocks[table].rows[last].count <= cell {
            blocks[table].rows[last].append(AttributedString())
          }
          blocks[table].rows[last][cell].append(piece)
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
        case let .codeBlock(language):
          block.kind = .code
          block.language = language.flatMap { $0.isEmpty ? nil : $0 }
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
      block.text = honest(block.text)
      block.rows = block.rows.map { $0.map(honest) }
      if case .code = block.kind {
        while block.text.characters.last == "\n" {
          block.text.characters.removeLast()
        }
        block.text = colored(String(block.text.characters))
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

/// A `<details>` section as GitHub shows one: its summary beside an arrow, and what it folds once tapped.
private struct Disclosure: View {
  let block: MarkdownView.Block
  let open: Bool
  let size: CGFloat
  let tags: [String: LinkTag]?
  @State private var toggled = false

  var body: some View {
    let shown = open != toggled
    VStack(alignment: .leading, spacing: 8) {
      Button { toggled.toggle() } label: {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
          DesignIcon("chevron-right", size: size - 3).foregroundStyle(Slate.mutedForeground).rotationEffect(.degrees(shown ? 90 : 0))
            .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
          Text(MarkdownView.slate(block.text, .p)).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
        }
        .slateText(.p).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(shown ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if shown {
        MarkdownView(text: "", size: size, folded: block.children, tags: tags)
      }
    }
  }
}

/// A conversation's code block: its language and a copy button on top, the code below, scrolling sideways inside itself.
private struct CodeBlock: View {
  let code: AttributedString
  let language: String?
  @Environment(Overlays.self) private var overlays

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 0) {
        Text(language ?? "code").slateText(.caption).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        Button {
          UIPasteboard.general.string = String(code.characters)
          overlays.show(toast: String(localized: "Copied"))
        } label: {
          DesignIcon("copy", size: 15).foregroundStyle(Slate.foreground).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel("Copy code").padding(.vertical, -4)
      }
      .padding(.leading, 12).frame(minHeight: 36)
      ScrollView(.horizontal, showsIndicators: false) {
        LongText(text: code) { Text($0).slateText(.diff).fixedSize() }.padding(.horizontal, 12).padding(.bottom, 10)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.insetRadius))
  }
}
