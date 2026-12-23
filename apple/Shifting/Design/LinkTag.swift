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

/// What stands for a pull request or an issue among a message's words: its state's icon and its number, on a small tinted box.
struct LinkTag: Equatable {
  let icon: String
  let color: Color
  let text: String
}

/// A text in pieces of 50 lines, one under another. In one go the system takes minutes for the thousands of lines that a pasted log, or
/// someone who means to hold the app up, can have.
struct LongText<Piece: View>: View {
  let text: AttributedString
  /// Between two of its lines.
  var spacing: CGFloat = 0
  @ViewBuilder let piece: (AttributedString) -> Piece

  var body: some View {
    let pieces = Self.pieces(text)
    if pieces.count == 1 {
      piece(text)
    } else {
      VStack(alignment: .leading, spacing: spacing) { ForEach(pieces.indices, id: \.self) { piece(pieces[$0]) } }
    }
  }

  static func pieces(_ text: AttributedString, lines most: Int = 50) -> [AttributedString] {
    guard String(text.characters).utf8.count(where: { $0 == UInt8(ascii: "\n") }) >= most else { return [text] }
    var pieces: [AttributedString] = []
    var start = text.startIndex
    var lines = 0
    for index in text.characters.indices where text.characters[index] == "\n" {
      lines += 1
      if lines.isMultiple(of: most) {
        pieces.append(AttributedString(text[start ..< index]))
        start = text.index(afterCharacter: index)
      }
    }
    return pieces + [AttributedString(text[start...])]
  }
}

/// Words whose links to a pull request or an issue show as tags, and what a search found as marked. A tag is part of the line, so it wraps
/// with it and opens like any link.
struct TaggedText: View {
  @Environment(\.inBubble) private var inBubble
  let text: AttributedString
  let tags: [String: LinkTag]?
  @ScaledMetric(relativeTo: .subheadline) private var icon: CGFloat = 14

  var body: some View {
    if tags?.isEmpty == false || text.runs.contains(where: { $0.swiftUI.backgroundColor == Slate.mark }) {
      let words = joined
      if #available(iOS 18, *) {
        words.textRenderer(TagBoxes())
      } else {
        words
      }
    } else {
      Text(text)
    }
  }

  /// The words with their tags and marks. What has neither stays in one piece, and past the first 100 the rest is plain: each one put
  /// on goes a step deeper, and thousands would be more than the app can hold.
  private var joined: Text {
    var words = Text(verbatim: "")
    var plain = AttributedString()
    var left = 100
    for run in text.runs {
      let piece = AttributedString(text[run.range])
      let tag = run.link == nil ? nil : tags?[String(piece.characters).lowercased()]
      if left > 0, let special = tag.map({ tagged($0, as: piece) }) ?? marked(piece) {
        words = words + Text(plain) + special
        plain = AttributedString()
        left -= 1
      } else {
        plain += piece
      }
    }
    return words + Text(plain)
  }

  private func marked(_ piece: AttributedString) -> Text? {
    guard #available(iOS 18, *), piece.swiftUI.backgroundColor == Slate.mark else { return nil }
    var words = piece
    words.swiftUI.backgroundColor = nil
    return Text(words).customAttribute(TagBox(color: Slate.mark, corner: 3))
  }

  private func tagged(_ tag: LinkTag, as link: AttributedString) -> Text {
    var name = AttributedString(tag.text)
    if let run = link.runs.first {
      name.mergeAttributes(run.attributes)
    }
    name.swiftUI.underlineStyle = .init(pattern: .solid, color: Slate.chatAccent.opacity(0.4))
    let size = CGSize(width: icon, height: icon)
    let mark = UIGraphicsImageRenderer(size: size).image { _ in UIImage(named: "Design-\(tag.icon)")?.draw(in: CGRect(origin: .zero, size: size)) }
    // Spaces that keep it on one line, and end its box a little past the words.
    let space = Text(verbatim: "\u{00A0}")
    let whole = space + Text(Image(uiImage: mark).renderingMode(.template)).foregroundStyle(tag.color).baselineOffset(-2) + space + Text(name) + space
    if #available(iOS 18, *) {
      return whole.customAttribute(TagBox(color: inBubble ? Slate.bubbleFill : Slate.muted))
    }
    return whole
  }
}

@available(iOS 18, *)
private struct TagBox: TextAttribute, Equatable {
  let color: Color
  var corner: CGFloat = 6
}

/// Draws a rounded box behind each tag and marked word, then the words.
@available(iOS 18, *)
private struct TagBoxes: TextRenderer {
  func draw(layout: Text.Layout, in context: inout GraphicsContext) {
    for line in layout {
      var box = CGRect.null
      var look: TagBox?
      func fill() {
        if let look {
          context.fill(RoundedRectangle(cornerRadius: look.corner).path(in: box), with: .color(look.color))
        }
        box = .null
      }
      for run in line {
        if run[TagBox.self] != look {
          fill()
          look = run[TagBox.self]
        }
        if look != nil {
          box = box.union(run.typographicBounds.rect)
        }
      }
      fill()
      context.draw(line)
    }
  }
}
