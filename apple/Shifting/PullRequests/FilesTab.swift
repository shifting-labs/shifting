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

/// A changed file as GitHub's app lists it, across the page between hairlines: the chevron, the whole path cut at its start so
/// the name stays, +/−, ··· to open the file's page, and the Viewed circle. The chevron opens the diff in place; a viewed file
/// dims its path.
struct ChangedFileRow: View, Equatable {
  let file: ReadPRFile
  /// Its diff, once read.
  let patch: String?
  /// Its diff is still on its way, so there's nothing to load by hand yet.
  let loading: Bool
  let expanded: Bool
  let viewed: Bool
  /// Marks it viewed or not; nil where the host keeps no such mark.
  let mark: (() -> Void)?
  let toggle: () -> Void
  let open: () -> Void
  /// The head its actions act on.
  let scope: String

  /// A row is drawn again only when what it shows changes, or the head its actions act on. Drawing more files each frame drew
  /// every row above them again too.
  nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
    lhs.file == rhs.file && lhs.patch == rhs.patch && lhs.loading == rhs.loading && lhs.expanded == rhs.expanded && lhs.viewed == rhs.viewed
      && (lhs.mark == nil) == (rhs.mark == nil) && lhs.scope == rhs.scope
  }

  /// A long diff shows this many lines here; the file's page has the rest.
  private static let shownLines = 300

  var body: some View {
    let hairline = SH.color(0xE3E3E6, 0x353A43)
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 0) {
        Button(action: toggle) {
          HStack(spacing: 10) {
            DesignIcon(expanded ? "chevron-down" : "chevron-right", size: 18).foregroundStyle(SH.fg2)
            FilePath(path: file.path, viewed: viewed).frame(maxWidth: .infinity, alignment: .leading)
            (Text(verbatim: "+\(file.additions)").foregroundColor(SH.ok) + Text(verbatim: " −\(file.deletions)").foregroundColor(SH.bad))
              .shFont(12.5, 17, mono: true, relativeTo: .caption)
          }
          .padding(.leading, 14).padding(.trailing, 4).frame(maxWidth: .infinity, minHeight: 52).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(file.path), \(file.additions) additions, \(file.deletions) deletions")
        .accessibilityValue(file.status)
        .accessibilityHint(expanded ? "Hides the diff" : "Shows the diff")
        Button(action: open) {
          DesignIcon("ellipsis", size: 18).foregroundStyle(SH.fg2).frame(width: 44, height: 52)
        }
        .buttonStyle(.plain)
        .overlay(alignment: .leading) { Rectangle().fill(hairline).frame(width: 0.5) }
        .accessibilityLabel("Open file")
        .accessibilityIdentifier("open:\(file.path)")
        if let mark {
          Button(action: mark) {
            DesignIcon(viewed ? "circle-check" : "circle", size: 22).foregroundStyle(viewed ? SH.ok : SH.fg3).frame(width: 52, height: 52)
          }
          .buttonStyle(.plain)
          .overlay(alignment: .leading) { Rectangle().fill(hairline).frame(width: 0.5) }
          .accessibilityLabel("Viewed")
          .accessibilityAddTraits(viewed ? .isSelected : [])
        }
      }
      if expanded {
        let lines = patch.map(PatchView.lines) ?? []
        VStack(alignment: .leading, spacing: 0) {
          if lines.isEmpty, loading {
            LoadingLine().frame(maxWidth: .infinity, minHeight: 44)
          } else if lines.isEmpty {
            Button(action: open) {
              Text("Load diff").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.brandText).frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.plain)
          } else {
            ForEach(Array(lines.prefix(Self.shownLines).enumerated()), id: \.offset) { _, line in
              FileDiffLine(line: line)
            }
            if lines.count > Self.shownLines {
              Button(action: open) {
                Text("Show the whole diff").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.brandText).frame(maxWidth: .infinity, minHeight: 44)
              }
              .buttonStyle(.plain)
            }
          }
        }
        .overlay(alignment: .top) { Rectangle().fill(hairline).frame(height: 0.5) }
      }
    }
    .overlay(alignment: .bottom) { Rectangle().fill(hairline).frame(height: 0.5) }
  }
}

/// A diff line as GitHub's app draws it in place: hunk headers as blue bands, then a tinted number gutter, the sign and the
/// code, which wraps.
private struct FileDiffLine: View {
  let line: PatchView.Line

  var body: some View {
    if line.kind == .hunk {
      HStack(spacing: 10) {
        DesignIcon("fold-vertical", size: 15)
        Text(verbatim: line.text).frame(maxWidth: .infinity, alignment: .leading)
      }
      .shFont(12.5, 18, mono: true, relativeTo: .caption).foregroundStyle(SH.info)
      .padding(.horizontal, 14).frame(minHeight: 36)
      .background(SH.color(0xDDF4FF, 0x1B2D44))
    } else {
      HStack(alignment: .top, spacing: 0) {
        Text(line.number.map(String.init) ?? "").foregroundStyle(SH.fg2).frame(width: 36, alignment: .trailing).padding(.trailing, 8)
          .frame(maxHeight: .infinity, alignment: .top)
          .background(line.kind == .added ? SH.color(0xCCFFD8, 0x2B4A35) : line.kind == .removed ? SH.color(0xFFD7D5, 0x4D2F33) : SH.raised)
        Text(line.kind == .added ? "+" : line.kind == .removed ? "−" : " ").foregroundStyle(SH.fg).frame(width: 16)
        Text(verbatim: line.text).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 12)
      }
      .shFont(12.5, 20, mono: true, relativeTo: .caption)
      .fixedSize(horizontal: false, vertical: true)
      .background(line.kind == .added ? SH.okTint : line.kind == .removed ? SH.badTint : .clear)
    }
  }
}

/// A changed file's path that never loses its name: the folders, muted, shorten in the middle first; when the name alone
/// doesn't fit, it wraps at its words and the folders hide.
struct FilePath: View {
  let path: String
  var viewed = false

  var body: some View {
    let slash = path.lastIndex(of: "/").map { path.index(after: $0) } ?? path.startIndex
    let folders = String(path[..<slash])
    let name = String(path[slash...])
    ViewThatFits(in: .horizontal) {
      HStack(spacing: 0) {
        if !folders.isEmpty {
          // No ideal width, so this line is chosen whenever the whole name fits, however short the folders get.
          Text(verbatim: folders).foregroundStyle(viewed ? SH.fg3 : SH.fg2).lineLimit(1).truncationMode(.middle).frame(minWidth: 0, idealWidth: 0)
        }
        Text(verbatim: name).foregroundStyle(viewed ? SH.fg3 : SH.fg).lineLimit(1).fixedSize()
      }
      Text(verbatim: Self.breakable(name)).foregroundStyle(viewed ? SH.fg3 : SH.fg).fixedSize(horizontal: false, vertical: true)
    }
    .shFont(14, 19, mono: true, relativeTo: .subheadline)
  }

  /// A long Java-style name may break before each capital that follows a small letter or digit.
  static func breakable(_ name: String) -> String {
    var out = ""
    var previous: Character?
    for character in name {
      if character.isUppercase, previous.map({ $0.isLowercase || $0.isNumber }) == true {
        out.append("\u{200B}")
      }
      out.append(character)
      previous = character
    }
    return out
  }
}
