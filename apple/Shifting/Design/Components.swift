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

enum Tone {
  case neutral, info, ok, warn, bad, brand
}

extension EnvironmentValues {
  /// A page's groups of rows are quiet boxes without an edge, as Chats has them, instead of cards.
  @Entry var quietSections = false
  /// Words in a chat's bubble: as wide as they are, and what has a fill of its own stays apart from the bubble's.
  @Entry var inBubble = false
}

/// Settings' group of rows: a card with a header above it, large on Settings itself and small on a page it opens, and a note
/// under it.
struct GroupedSection<Content: View>: View {
  @Environment(\.quietSections) private var quiet
  var header: String?
  var footer: String?
  /// Settings' own sections, which take Work's section titles.
  var big = false
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: big ? 12 : 8) {
      if let header {
        Text(header).slateText(big ? .h4 : .caption).foregroundStyle(big ? Slate.foreground : Slate.mutedForeground).accessibilityAddTraits(.isHeader)
          .padding(.horizontal, quiet ? 16 : 0)
      }
      if quiet {
        rows.background(Slate.fill).clipShape(RoundedRectangle(cornerRadius: Slate.cardRadius))
      } else {
        SlateCard { rows }
      }
      if let footer {
        Text(footer).slateCaption().padding(.horizontal, quiet ? 16 : 4)
      }
    }
  }

  /// Each row draws its line above itself; the first one's is clipped.
  private var rows: some View {
    VStack(spacing: 0) { content }.padding(.top, -1)
  }
}

/// A row's glyph in a quiet tile.
struct IconTile: View {
  let icon: String
  var color = Slate.foreground

  var body: some View {
    DesignIcon(icon, size: 16).foregroundStyle(color).slateTile(32)
  }
}

/// A grouped list row: optional leading view, title, trailing value, and a chevron when it opens something. At the largest
/// text sizes the value goes under the title, as side by side both would split their words.
struct GroupedRow<Leading: View, Trailing: View>: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  let title: String
  var subtitle: String?
  var subtitleColor = Slate.mutedForeground
  var value: String?
  var valueColor = Slate.mutedForeground
  var chevron = false
  @ViewBuilder var leading: Leading
  @ViewBuilder var trailing: Trailing

  var body: some View {
    let stacked = typeSize.isAccessibilitySize
    HStack(spacing: 12) {
      leading
      (stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))) {
        VStack(alignment: .leading, spacing: 0) {
          Text(title).slateText(.ui).foregroundStyle(Slate.foreground)
          if let subtitle {
            Text(subtitle).slateText(.caption.weight(.regular)).foregroundStyle(subtitleColor)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        if let value {
          Text(value).slateText(.muted).foregroundStyle(valueColor).multilineTextAlignment(stacked ? .leading : .trailing)
        }
      }
      trailing
      if chevron {
        DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 8)
    .frame(minHeight: 52)
    .contentShape(Rectangle())
    .rowSeparator()
  }
}

extension View {
  /// The line between a card's rows: Slate's on a page that has moved to it, the old inset hairline elsewhere.
  func rowSeparator(inset: CGFloat = 16) -> some View {
    modifier(RowSeparator(inset: inset))
  }
}

private struct RowSeparator: ViewModifier {
  let inset: CGFloat

  func body(content: Content) -> some View {
    content.overlay(alignment: .top) {
      SlateDivider()
    }
  }
}

extension GroupedRow where Leading == EmptyView, Trailing == EmptyView {
  init(title: String, subtitle: String? = nil, value: String? = nil, chevron: Bool = false) {
    self.init(title: title, subtitle: subtitle, value: value, chevron: chevron, leading: { EmptyView() }, trailing: { EmptyView() })
  }
}

extension GroupedRow where Trailing == EmptyView {
  init(title: String, subtitle: String? = nil, subtitleColor: Color = Slate.mutedForeground, value: String? = nil, valueColor: Color = Slate.mutedForeground,
       chevron: Bool = false, @ViewBuilder leading: () -> Leading)
  {
    self.init(title: title, subtitle: subtitle, subtitleColor: subtitleColor, value: value, valueColor: valueColor, chevron: chevron, leading: leading,
              trailing: { EmptyView() })
  }
}

/// A full-width notice at the top of a list: an error with Retry, or a warning with its one action.
struct NoticeRow: View {
  let icon: String
  let text: String
  /// The reason, in plain words, under the title.
  var detail: String?
  var tone: Tone = .bad
  var action: String?
  var busy = false
  var perform: () -> Void = {}

  var body: some View {
    SlateCard {
      NoticeLine(icon: icon, tint: tone.slate, title: text, detail: detail) {
        if busy {
          Spinner(size: 16, color: Slate.mutedForeground).frame(width: 44, height: 44)
        } else if let action {
          Button(action, action: perform).buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
        }
      }
    }
    .accessibilityElement(children: .contain)
  }
}

/// Gives its one child at most `fraction` of the offered width, at one edge of it, like a chat bubble.
struct WidthFraction: Layout {
  let fraction: CGFloat
  var edge = HorizontalEdge.trailing

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? 400
    let size = subviews.first?.sizeThatFits(ProposedViewSize(width: width * fraction, height: nil)) ?? .zero
    return CGSize(width: width, height: size.height)
  }

  func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    guard let view = subviews.first else { return }
    let size = view.sizeThatFits(ProposedViewSize(width: bounds.width * fraction, height: nil))
    view.place(at: CGPoint(x: edge == .leading ? bounds.minX : bounds.maxX - size.width, y: bounds.minY), proposal: ProposedViewSize(size))
  }
}

/// A multi-line field whose keyboard's Send key types a new line: this sends instead, as the design's keyboard does. SwiftUI can set
/// its binding twice for one edit, so sending there would store the words again once they had gone. The edit is only noted there,
/// and taken back and its words sent once it's over. Only the field's own edits are noted, never a draft or dictated words.
struct SendsOnReturn<Field: View>: View {
  /// Whose text it is. A Return typed for one is dropped once another's is shown, even if that has the same words.
  let owner: String
  @Binding var text: String
  let send: () -> Void
  @ViewBuilder let field: (Binding<String>) -> Field
  /// Whose text, and it before and after the Send key; emptied once handled, so the same words can be sent again.
  @State private var returned: [String] = []

  var body: some View {
    field(Binding(get: { text }, set: { value in
      if value.count == text.count + 1, value.hasSuffix("\n") {
        returned = [owner, text, value]
      }
      text = value
    }))
    .onChange(of: returned) { _, edit in
      guard !edit.isEmpty else { return }
      returned = []
      // What was typed since stays, unsent.
      guard owner == edit[0], text == edit[2] else { return }
      text = edit[1]
      send()
    }
  }
}

/// Answers each size question about a multi-line text field from the first answer, until the field changes. Such a field is a
/// UITextView, which SwiftUI asks again for every question of every layout pass, and each answer lays out all its text: a long
/// card asks several per pass, and a pass runs every frame while anything on screen moves, so each keystroke cost more than the
/// last.
struct MeasuredOnce: Layout {
  /// Sizes by proposal, until SwiftUI updates the field and so starts a new cache.
  typealias Cache = [(proposal: ProposedViewSize, size: CGSize)]

  func makeCache(subviews _: Subviews) -> Cache {
    []
  }

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) -> CGSize {
    guard let field = subviews.first else { return .zero }
    if let known = cache.first(where: { $0.proposal == proposal }) {
      return known.size
    }
    let size = field.sizeThatFits(proposal)
    cache.append((proposal, size))
    return size
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache _: inout Cache) {
    subviews.first?.place(at: bounds.origin, proposal: proposal)
  }

  /// No guides of its own, such as a text baseline, so an alignment never measures the field again.
  func explicitAlignment(of _: HorizontalAlignment, in _: CGRect, proposal _: ProposedViewSize, subviews _: Subviews, cache _: inout Cache) -> CGFloat? {
    nil
  }

  func explicitAlignment(of _: VerticalAlignment, in _: CGRect, proposal _: ProposedViewSize, subviews _: Subviews, cache _: inout Cache) -> CGFloat? {
    nil
  }
}

extension View {
  /// For a multi-line text field: see `MeasuredOnce`.
  func measuredOnce() -> some View {
    MeasuredOnce { self }
  }
}
