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

extension EnvironmentValues {
  /// Reads the lines a permalink to code names, with this iPhone's sign-in; nil where nothing can.
  @Entry var codeLines: (@MainActor @Sendable (URL) async -> [String]?)?
}

/// A permalink to code alone on its line, embedded as GitHub embeds it, across the page or card between hairlines: a header with the
/// file, its lines and the commit, which opens it, then up to 4 numbered lines that wrap. Until the lines are read, or without
/// a sign-in, its short link. On a Slate page it is a bordered box inside the text.
struct PermalinkSnippet: View {
  @Environment(\.codeLines) private var codeLines
  @Environment(\.openURL) private var openURL
  @Environment(\.slate) private var slate
  let url: URL
  let short: AttributedString
  let size: CGFloat
  @State private var lines: [String]?

  /// Each permalink's lines, read once.
  @MainActor private static var read: [URL: [String]] = [:]

  var body: some View {
    let parts = url.pathComponents.filter { $0 != "/" }
    let range = Self.range(url)
    let shown = lines ?? Self.read[url]
    Group {
      if let shown, !shown.isEmpty, let range, parts.count >= 5 {
        let name = (parts.last ?? "") + (range.count == 1 ? "#L\(range.lowerBound)" : "#L\(range.lowerBound)–L\(range.upperBound)")
        VStack(alignment: .leading, spacing: 0) {
          Button { openURL(url) } label: {
            HStack(spacing: 6) {
              DesignIcon("file-code", size: 14).foregroundStyle(slate ? Slate.mutedForeground : SH.fg2)
              Text(verbatim: name).foregroundStyle(slate ? Slate.brandText : SH.brandText).lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity, alignment: .leading)
              Text(verbatim: String(parts[3].prefix(7))).foregroundStyle(slate ? Slate.mutedForeground : SH.fg2)
            }
            .slateText(.caption.monospaced, if: slate, else: 13, 18, mono: true, relativeTo: .footnote)
            .padding(.horizontal, slate ? 12 : 10).frame(minHeight: slate ? 44 : 36)
            .background(slate ? .clear : SH.raised)
            .overlay(alignment: .bottom) { Rectangle().fill(slate ? Slate.border : SH.line).frame(height: 1) }
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityLabel(String(localized: "\(parts.last ?? "") lines \(range.lowerBound) to \(range.upperBound) at \(String(parts[3].prefix(7)))"))
          VStack(alignment: .leading, spacing: 0) {
            ForEach(shown.indices, id: \.self) { index in
              HStack(alignment: .top, spacing: 0) {
                Text(verbatim: "\(range.lowerBound + index)").foregroundStyle(slate ? Slate.mutedForeground : SH.fg3).frame(width: 34, alignment: .trailing).padding(.trailing, 10)
                Text(verbatim: shown[index]).foregroundStyle(slate ? Slate.foreground : SH.fg).frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 10)
              }
              .slateText(.diff, if: slate, else: 12.5, 19, mono: true, relativeTo: .caption)
            }
          }
          .padding(.vertical, 4)
          .accessibilityElement(children: .combine)
        }
        .overlay(alignment: .top) { Rectangle().fill(slate ? .clear : SH.color(0xE3E3E6, 0x353A43)).frame(height: 0.5) }
        .overlay(alignment: .bottom) { Rectangle().fill(slate ? .clear : SH.color(0xE3E3E6, 0x353A43)).frame(height: 0.5) }
        .overlay { RoundedRectangle(cornerRadius: Slate.insetRadius).strokeBorder(slate ? Slate.border : .clear, lineWidth: 1) }
        .padding(.horizontal, slate ? 0 : -16)
      } else {
        Text(slate ? MarkdownView.slate(short, .p) : short).slateText(.p, if: slate, else: size, size + 7)
      }
    }
    .task(id: url) {
      guard lines == nil, Self.read[url] == nil, let codeLines, let read = await codeLines(url) else { return }
      Self.read[url] = read
      lines = read
    }
  }

  /// The first and last line a permalink names, as `#L141-L144` or `#L141`.
  nonisolated static func range(_ url: URL) -> ClosedRange<Int>? {
    guard let match = url.fragment?.wholeMatch(of: /L(\d+)(?:-L(\d+))?/), let first = Int(match.output.1) else { return nil }
    let last = match.output.2.flatMap { Int($0) } ?? first
    return last >= first ? first ... last : nil
  }

  /// Up to 4 of the named lines from a file's text.
  nonisolated static func cut(_ text: String, range: ClosedRange<Int>) -> [String] {
    Array(text.split(separator: "\n", omittingEmptySubsequences: false).dropFirst(range.lowerBound - 1).prefix(min(4, range.count)).map(String.init))
  }
}
