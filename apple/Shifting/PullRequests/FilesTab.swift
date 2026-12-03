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
    VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 0) {
        Button(action: toggle) {
          HStack(spacing: 8) {
            DesignIcon(expanded ? "chevron-down" : "chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
            FilePath(path: file.path, viewed: viewed).frame(maxWidth: .infinity, alignment: .leading)
            (Text(verbatim: "+\(file.additions)").foregroundColor(Slate.successText) + Text(verbatim: " −\(file.deletions)").foregroundColor(Slate.destructive))
              .slateText(.caption.monospaced)
          }
          .padding(.leading, 16).padding(.trailing, 8).frame(maxWidth: .infinity, minHeight: 52).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(file.path), \(file.additions) additions, \(file.deletions) deletions")
        .accessibilityValue(file.status)
        .accessibilityHint(expanded ? "Hides the diff" : "Shows the diff")
        Button(action: open) {
          DesignIcon("ellipsis", size: 16).foregroundStyle(Slate.mutedForeground).frame(width: 44).frame(maxHeight: .infinity).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(alignment: .leading) { Rectangle().fill(Slate.border).frame(width: 1) }
        .accessibilityLabel("Open file")
        .accessibilityIdentifier("open:\(file.path)")
        if let mark {
          Button(action: mark) {
            DesignIcon(viewed ? "circle-check" : "circle", size: 20).foregroundStyle(viewed ? Slate.foreground : Slate.mutedForeground)
              .frame(width: 52).frame(maxHeight: .infinity).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .overlay(alignment: .leading) { Rectangle().fill(Slate.border).frame(width: 1) }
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
              Text("Load diff")
            }
            .buttonStyle(SlateButtonStyle(kind: .ghost, wide: true))
          } else {
            ForEach(Array(lines.prefix(Self.shownLines).enumerated()), id: \.offset) { _, line in
              FileDiffLine(line: line)
            }
            if lines.count > Self.shownLines {
              Button(action: open) {
                Text("Show the whole diff")
              }
              .buttonStyle(SlateButtonStyle(kind: .ghost, wide: true))
            }
          }
        }
        .overlay(alignment: .top) { SlateDivider() }
      }
    }
    .overlay(alignment: .bottom) { SlateDivider() }
  }
}

/// A diff line in place: a hunk header as a quiet band, or the number and the code, which wraps.
struct FileDiffLine: View {
  let line: PatchView.Line

  var body: some View {
    if line.kind == .hunk {
      HStack(spacing: 10) {
        DesignIcon("fold-vertical", size: 16)
        Text(verbatim: line.text).frame(maxWidth: .infinity, alignment: .leading)
      }
      .slateText(.diff).foregroundStyle(Slate.foreground)
      .padding(.horizontal, 16).frame(minHeight: 32)
      .background(Slate.muted)
    } else {
      SlateDiffLine(line: line)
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
          Text(verbatim: folders).foregroundStyle(Slate.mutedForeground).lineLimit(1).truncationMode(.middle).frame(minWidth: 0, idealWidth: 0)
        }
        Text(verbatim: name).foregroundStyle(viewed ? Slate.mutedForeground : Slate.foreground).lineLimit(1).fixedSize()
      }
      Text(verbatim: Self.breakable(name)).foregroundStyle(viewed ? Slate.mutedForeground : Slate.foreground).fixedSize(horizontal: false, vertical: true)
    }
    .slateText(.caption.monospaced)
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
