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

/// Slate's Button, 44 points tall on iPhone: one `default` per area for its main action, `outline` or `secondary` for the rest,
/// `ghost` for icons and quiet text, and `destructive` only for what can't be undone.
struct SlateButtonStyle: ButtonStyle {
  enum Kind { case `default`, secondary, outline, ghost, destructive }

  var kind = Kind.default
  /// Fills its row, as two buttons side by side do.
  var wide = false
  /// Holds only an icon, in a 44-point square.
  var icon = false
  /// Turned off but still easy to read: muted words on the secondary fill, with no border and no fading.
  var off = false
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.controlRadius)
    let pressed = configuration.isPressed
    configuration.label
      .slateText(.ui).multilineTextAlignment(.center).foregroundStyle(off ? Slate.mutedForeground : foreground)
      .padding(.horizontal, icon ? 0 : wide ? 8 : 16)
      .frame(minWidth: 44, maxWidth: wide ? .infinity : nil, minHeight: 44)
      .background {
        shape.fill(off ? Slate.secondary : fill(pressed: pressed)).shadow(color: .black.opacity(kind == .outline && !off ? 0.05 : 0), radius: 1, y: 1)
      }
      .overlay {
        if kind == .outline, !off {
          shape.strokeBorder(Slate.input, lineWidth: 1)
        }
      }
      .opacity(isEnabled || off ? 1 : 0.5)
      .contentShape(shape)
  }

  private var foreground: Color {
    switch kind {
    case .default: Slate.primaryForeground
    case .secondary: Slate.secondaryForeground
    case .outline, .ghost: Slate.foreground
    case .destructive: .white
    }
  }

  private func fill(pressed: Bool) -> Color {
    switch kind {
    case .default: Slate.primary.opacity(pressed ? 0.9 : 1)
    case .secondary: Slate.secondary.opacity(pressed ? 0.8 : 1)
    case .outline: pressed ? Slate.accent : Slate.outlineFill
    case .ghost: pressed ? Slate.accent : .clear
    case .destructive: Slate.destructiveFill.opacity(pressed ? 0.9 : 1)
    }
  }
}

/// Slate's Switch at iOS's size, after the label: the primary track when on. A tinted system switch keeps a white knob, which
/// vanishes on dark mode's light track, so this draws Slate's own; VoiceOver and tests still meet a switch.
struct SlateToggleStyle: ToggleStyle {
  func makeBody(configuration: Configuration) -> some View {
    Button { configuration.isOn.toggle() } label: {
      HStack(spacing: 12) {
        configuration.label.frame(maxWidth: .infinity, alignment: .leading)
        Capsule().fill(configuration.isOn ? Slate.primary : Slate.input)
          .frame(width: 51, height: 31)
          .overlay(alignment: configuration.isOn ? .trailing : .leading) {
            Circle().fill(configuration.isOn ? Slate.primaryForeground : Slate.switchThumb)
              .shadow(color: .black.opacity(0.15), radius: 1.5, y: 1)
              .padding(2)
          }
          .animation(.snappy(duration: 0.2), value: configuration.isOn)
      }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityRepresentation { Toggle(isOn: configuration.$isOn) { configuration.label } }
  }
}

/// A ghost button that is only an icon, named for VoiceOver.
struct SlateIconButton: View {
  let icon: String
  var size: CGFloat = 20
  var color = Slate.foreground
  let label: String
  let action: () -> Void

  var body: some View {
    Button(action: action) { DesignIcon(icon, size: size).foregroundStyle(color) }
      .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true))
      .accessibilityLabel(label)
  }
}

/// Slate's Badge: one or two words, with an icon when it is a status. The icon takes the status color, the words never do.
struct SlateBadge: View {
  enum Kind { case `default`, secondary, outline, destructive }

  let text: String
  var kind = Kind.outline
  var icon: String?
  var tint = Slate.mutedForeground

  var body: some View {
    HStack(spacing: 4) {
      if let icon {
        DesignIcon(icon, size: 12).foregroundStyle(kind == .outline ? tint : foreground)
      }
      Text(text).lineLimit(1)
    }
    .slateText(.caption).foregroundStyle(foreground)
    .padding(.horizontal, 8).padding(.vertical, 2).frame(minHeight: 20)
    .background(fill, in: Capsule())
    .overlay { Capsule().strokeBorder(kind == .outline ? Slate.border : .clear, lineWidth: 1) }
  }

  private var foreground: Color {
    switch kind {
    case .default: Slate.primaryForeground
    case .secondary: Slate.secondaryForeground
    case .outline: Slate.foreground
    case .destructive: .white
    }
  }

  private var fill: Color {
    switch kind {
    case .default: Slate.primary
    case .secondary: Slate.secondary
    case .outline: .clear
    case .destructive: Slate.destructiveFill
    }
  }

  /// A finding's severity, such as "high": its icon red when it is serious and amber for Medium, with none for the rest.
  static func severity(_ severity: String?, text: String) -> Self {
    switch severity {
    case "critical", "high": Self(text: text, icon: "circle-alert", tint: Slate.destructive)
    case "medium": Self(text: text, icon: "triangle-alert", tint: Slate.warningText)
    default: Self(text: text)
    }
  }
}

/// A pull request's or issue's state in GitHub's colors, with its icon; `small` in a list. The words are pure white: Slate's 99%
/// white on the light theme's green and the dark theme's purple falls just under 4.5:1.
struct StateBadge: View {
  let icon: String
  let label: String
  let fill: Color
  var small = false

  init(pull: PullRequestSummary, small: Bool = false) {
    let state = pull.stateIcon
    let fill = switch pull.state {
    case .merged: Slate.merged
    case .closed: Slate.closed
    default: pull.draft ? Slate.draft : Slate.success
    }
    self.init(icon: state.name, label: state.label, fill: fill, small: small)
  }

  /// A pull request as its host has it.
  init(state: HostingState, draft: Bool, small: Bool = false) {
    switch state {
    case .merged: self.init(icon: "git-merge", label: String(localized: "Merged"), fill: Slate.merged, small: small)
    case .closed: self.init(icon: "git-pull-request-closed", label: String(localized: "Closed"), fill: Slate.closed, small: small)
    case .open: self.init(draft: draft, small: small)
    }
  }

  /// A pull request a task opened, as a chat or task page knows it: Draft or Open.
  init(draft: Bool, small: Bool = false) {
    self.init(icon: draft ? "git-pull-request-draft" : "git-pull-request", label: draft ? String(localized: "Draft") : String(localized: "Open"),
              fill: draft ? Slate.draft : Slate.success, small: small)
  }

  /// An issue or work item, green while open and purple once closed, with its source's icon.
  init(issue icon: String, closed: Bool, small: Bool = false) {
    self.init(icon: icon, label: closed ? String(localized: "Closed") : String(localized: "Open"), fill: closed ? Slate.merged : Slate.success, small: small)
  }

  private init(icon: String, label: String, fill: Color, small: Bool) {
    self.icon = icon
    self.label = label
    self.fill = fill
    self.small = small
  }

  var body: some View {
    HStack(spacing: 4) {
      DesignIcon(icon, size: small ? 14 : 16)
      Text(label)
    }
    .slateText(small ? .caption : .ui).foregroundStyle(.white)
    .padding(.horizontal, small ? 10 : 12).frame(minHeight: small ? 24 : 32).background(fill, in: Capsule())
  }
}

/// A pull request's or issue's label. Its dot is gray while the app reads labels by name alone.
struct LabelChip: View {
  let text: String
  var color = Slate.labelGray

  var body: some View {
    HStack(spacing: 8) {
      Circle().fill(color).frame(width: 10, height: 10).accessibilityHidden(true)
      Text(text).lineLimit(1)
    }
    .slateText(.ui).foregroundStyle(Slate.foreground)
    .padding(.horizontal, 12).frame(minHeight: 28)
    .background(Slate.background, in: Capsule())
    .overlay { Capsule().strokeBorder(Slate.border, lineWidth: 1) }
  }
}

/// A line between rows and at a container's edges.
struct SlateDivider: View {
  var body: some View {
    Rectangle().fill(Slate.border).frame(height: 1)
  }
}

/// Slate's Card: radius 14, a 1-point border and a small shadow. Its parts stack without gaps and set their own padding.
struct SlateCard<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    VStack(alignment: .leading, spacing: 0) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .clipShape(shape)
      // The shadow is the shape's alone, so the rows inside cast none.
      .background { shape.fill(Slate.card).shadow(color: .black.opacity(0.1), radius: 1.5, y: 1) }
      .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }
}

extension View {
  /// A card's header row: a quiet fill with a line under it, unless nothing follows.
  func slateCardHeader(divider: Bool = true) -> some View {
    frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .background(Slate.muted.opacity(0.4))
      .overlay(alignment: .bottom) {
        if divider {
          SlateDivider()
        }
      }
  }

  /// An icon's small tile, always neutral: any color is the icon's, when it says a status.
  func slateTile(_ size: CGFloat = 24) -> some View {
    // A big tile, as a Mac's on its page, rounds as a card does.
    let shape = RoundedRectangle(cornerRadius: size >= 48 ? Slate.cardRadius : 6)
    return frame(width: size, height: size).background(Slate.muted, in: shape).overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  /// A quiet box inside a card.
  func slateInset() -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    return background(Slate.muted.opacity(0.4), in: shape).overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  /// The bar that floats over a page's end.
  func slateBar() -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    return padding(8)
      .background { shape.fill(Slate.popover).shadow(color: .black.opacity(0.1), radius: 3, y: 4) }
      .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  /// A line along the bottom edge that drains over `duration`, cut to the corners; none without a start.
  func drains(from start: Date?, over duration: TimeInterval, color: Color, radius: CGFloat = Slate.controlRadius) -> some View {
    overlay {
      if let start {
        DrainBar(start: start, duration: duration, color: color.opacity(0.6)).frame(maxHeight: .infinity, alignment: .bottom)
          .clipShape(RoundedRectangle(cornerRadius: radius)).allowsHitTesting(false)
      }
    }
  }

  /// A text field's box: 44 points tall, with the control radius, edge and shadow.
  func slateField() -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.controlRadius)
    return frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .background { shape.fill(Slate.outlineFill).shadow(color: .black.opacity(0.05), radius: 1, y: 1) }
      .overlay { shape.strokeBorder(Slate.input, lineWidth: 1) }
  }
}

/// A neutral card for what AI wrote: the sparkles are its only color.
struct AICard<Content: View>: View {
  let title: String
  var detail: String?
  @ViewBuilder var content: Content

  var body: some View {
    SlateCard {
      HStack(spacing: 8) {
        DesignIcon("sparkles", size: 16).foregroundStyle(Slate.brandText)
        Text(title).slateText(.ui).foregroundStyle(Slate.foreground)
        Spacer(minLength: 0)
        if let detail {
          Text(detail).slateText(.caption.monospaced).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.trailing)
        }
      }
      .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
      content
    }
  }
}

/// A list row like Slate's Item: an icon, alone or on a tile, the words, what follows them, and a chevron when it opens something.
struct ListRow<Words: View, Trailing: View>: View {
  let icon: String
  var tint = Slate.mutedForeground
  var tile = false
  var chevron = false
  @ViewBuilder var words: Words
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 12) {
      if tile {
        DesignIcon(icon, size: 16).foregroundStyle(tint).slateTile(32)
      } else {
        DesignIcon(icon, size: 16).foregroundStyle(tint)
      }
      words.frame(maxWidth: .infinity, alignment: .leading)
      trailing
      if chevron {
        DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
      }
    }
    .slateText(.ui).foregroundStyle(Slate.foreground)
    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
    .contentShape(Rectangle())
  }
}

extension ListRow where Trailing == EmptyView {
  init(icon: String, tint: Color = Slate.mutedForeground, tile: Bool = false, chevron: Bool = false, @ViewBuilder words: () -> Words) {
    self.init(icon: icon, tint: tint, tile: tile, chevron: chevron, words: words, trailing: { EmptyView() })
  }
}

/// A row that starts with a small tile: its mark, the words, and what follows them.
struct TileRow<Mark: View, Words: View, Trailing: View>: View {
  @ViewBuilder var mark: Mark
  @ViewBuilder var words: Words
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 12) {
      mark.slateTile()
      VStack(alignment: .leading, spacing: 0) { words }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
      trailing
    }
    .slateText(.muted).foregroundStyle(Slate.foreground)
  }
}

/// What needs attention, for a card: its icon, what and why, then what to do about it.
struct NoticeLine<Actions: View>: View {
  let icon: String
  let tint: Color
  let title: String
  var detail: String?
  @ViewBuilder var actions: Actions

  var body: some View {
    TileRow {
      DesignIcon(icon, size: 14).foregroundStyle(tint)
    } words: {
      // Takes the lines it needs: cut short, it lost the words that say what happened.
      Text(title).fixedSize(horizontal: false, vertical: true)
      if let detail {
        Text(detail).slateCaption().fixedSize(horizontal: false, vertical: true)
      }
    } trailing: {
      HStack(spacing: 4) { actions }
    }
    .padding(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 8)).frame(minHeight: 60)
  }
}

/// The send button inside a field: drawn 32 points square, with a 44-point tap area.
struct SlateSendButton: View {
  let label: LocalizedStringResource
  var icon = "arrow-up"
  let action: () -> Void
  @Environment(\.isEnabled) private var isEnabled

  var body: some View {
    Button(action: action) {
      DesignIcon(icon, size: 16).foregroundStyle(Slate.primaryForeground).frame(width: 32, height: 32)
        .background(Slate.primary, in: RoundedRectangle(cornerRadius: 6))
        .frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .buttonStyle(PressedFade()).drawnAt(width: 32, height: 32).opacity(isEnabled ? 1 : 0.5)
    .accessibilityLabel(Text(label))
  }
}

/// Markdown in Slate's type: 16-point words on 28-point lines, with links in the accent.
struct Prose: View {
  let text: String
  let repository: String
  /// The lines a suggestion in it replaces, on a review thread.
  var replaced: [PatchView.Line]?
  /// A comment inside a chat is as small as the messages around it.
  var style = MarkdownView.Style.github

  var body: some View {
    MarkdownView(text: text, size: 16, repository: repository, style: style, replaced: replaced).foregroundStyle(Slate.foreground).textSelection(.enabled)
  }
}

/// A warning with its one action, if any.
struct SlateNotice: View {
  let icon: String
  let text: String
  var action: String?
  var perform: () -> Void = {}

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    HStack(spacing: 12) {
      DesignIcon(icon, size: 16).foregroundStyle(Slate.warningText)
      Text(text).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
      if let action {
        Button(action, action: perform).buttonStyle(SlateButtonStyle(kind: .outline))
      }
    }
    .padding(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: action == nil ? 16 : 8)).frame(minHeight: 44)
    .background(Slate.warningSubtle, in: shape)
    .overlay { shape.strokeBorder(Slate.warning.opacity(0.4), lineWidth: 1) }
    .accessibilityElement(children: .contain)
  }
}

/// Slate's Empty: what is missing, and the first thing to do about it.
struct SlateEmpty<Actions: View>: View {
  let icon: String
  let title: String
  /// The icon's color, a state's when the empty page is good news.
  var tint = Slate.foreground
  @ViewBuilder var actions: Actions

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    VStack(spacing: 16) {
      DesignIcon(icon, size: 20).foregroundStyle(tint)
        .frame(width: 40, height: 40).background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.insetRadius))
      Text(title).slateText(SlateText(size: 18, line: 28, weight: .medium, relativeTo: .headline)).foregroundStyle(Slate.foreground)
        .multilineTextAlignment(.center)
      actions
    }
    .padding(24).frame(maxWidth: .infinity)
    .overlay { shape.strokeBorder(Slate.border, style: StrokeStyle(lineWidth: 1, dash: [4, 4])) }
  }
}

/// A block in the shape of what is loading, fading to half and back; it stands still with Reduce Motion.
struct SlateSkeleton: View {
  var width: CGFloat?
  let height: CGFloat
  var radius = Slate.controlRadius
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    Group {
      if reduceMotion {
        RoundedRectangle(cornerRadius: radius).fill(Slate.accent)
      } else {
        LayerLoop(kind: .block(radius: radius), color: Slate.accent)
      }
    }
    .frame(maxWidth: width ?? .infinity, alignment: .leading).frame(height: height)
    .accessibilityHidden(true)
  }
}

/// A pushed page's header: icon buttons, a centered title with a line under it, and the page's top edge. Like a system bar, its
/// text stops growing at the largest ordinary size.
struct SlateHeader<Leading: View, Trailing: View>: View {
  let title: String
  var subtitle: String?
  /// A file's lines added and removed, under the title in place of a subtitle.
  var counts: (added: Int, removed: Int)?
  @ViewBuilder var leading: Leading
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 8) {
      leading.frame(minWidth: 44, alignment: .leading)
      VStack(spacing: 0) {
        Text(title).slateText(.ui).lineLimit(1).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
        if let counts {
          Counts(added: counts.added, removed: counts.removed)
        } else if let subtitle {
          Text(subtitle).slateText(.caption.weight(.regular)).lineLimit(1).foregroundStyle(Slate.mutedForeground)
        }
      }
      .frame(maxWidth: .infinity)
      trailing.frame(minWidth: 44, alignment: .trailing)
    }
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 4).frame(minHeight: 44)
    .padding(.top, -Slate.headerLift).padding(.bottom, 8)
    .overlay(alignment: .bottom) { SlateDivider() }
  }
}

/// The back button in a `SlateHeader`.
struct SlateBackButton: View {
  @Environment(\.dismiss) private var dismiss
  /// Where it goes, such as "Task", when the screen knows.
  var label: String?

  var body: some View {
    if let label {
      Button { dismiss() } label: {
        HStack(spacing: 4) {
          DesignIcon("chevron-left", size: 20)
          Text(label).lineLimit(1)
        }
        .padding(.leading, 12).padding(.trailing, 8).frame(maxWidth: 150)
      }
      .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true))
      .accessibilityLabel("Back to \(label)")
    } else {
      SlateIconButton(icon: "chevron-left", label: String(localized: "Back")) { dismiss() }
    }
  }
}

/// A list's search field: the magnifier and the words, in a field's box.
struct SlateSearchField: View {
  @Binding var text: String
  /// What VoiceOver calls it, such as "Search pull requests".
  let label: LocalizedStringKey
  /// The words shown while it's empty, such as where it searches.
  var prompt: String?

  var body: some View {
    HStack(spacing: 8) {
      DesignIcon("search", size: 16).foregroundStyle(Slate.mutedForeground)
      TextField("Search", text: $text, prompt: Text(prompt ?? String(localized: "Search")).foregroundStyle(Slate.mutedForeground))
        .slateText(.muted).foregroundStyle(Slate.foreground).submitLabel(.search)
        .accessibilityLabel(label)
    }
    .padding(.horizontal, 12)
    .slateField()
  }
}

/// A page's lists as underlined names on one line, which slides sideways when they don't fit.
struct UnderlineTabs<Value: Hashable>: View {
  let tabs: [(Value, LocalizedStringKey)]
  @Binding var chosen: Value

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 0) {
        ForEach(tabs, id: \.0) { value, label in
          Button { chosen = value } label: {
            Text(label).slateText(.ui).foregroundStyle(chosen == value ? Slate.foreground : Slate.mutedForeground)
              .padding(.horizontal, 12).frame(minHeight: 44)
              .overlay(alignment: .bottom) { Rectangle().fill(chosen == value ? Slate.foreground : .clear).frame(height: 2) }
              .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(chosen == value ? .isSelected : [])
        }
      }
      .padding(.horizontal, 8)
    }
    // Behind the open list's underline, which it would cover half of.
    .background(alignment: .bottom) { SlateDivider() }
  }
}

/// A filter, outlined until it narrows the list; its words start 12 points from its edge. One of a few choices, such as Open or
/// Closed, fills like a primary button once picked, as a narrowing filter's quiet fill is hard to tell from outlined in dark mode.
struct FilterButton: View {
  let label: String
  var icon: String?
  var on = false
  var picked = false
  var chevron = true
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: 8) {
        if let icon {
          DesignIcon(icon, size: 16)
        }
        Text(label).lineLimit(1)
        if chevron {
          DesignIcon("chevron-down", size: 16)
        }
      }
      .padding(.horizontal, -4)
    }
    .buttonStyle(SlateButtonStyle(kind: picked ? .default : on ? .secondary : .outline))
  }
}

/// Slate's SegmentedControl: a few choices in one box, the picked one raised.
struct SlateSegments<Value: Hashable>: View {
  let options: [(value: Value, label: String)]
  @Binding var picked: Value

  var body: some View {
    // At the largest text sizes the choices take more than one line.
    FlowRow(spacing: 2, lineSpacing: 2) {
      ForEach(options, id: \.value) { option in
        let on = option.value == picked
        Button { picked = option.value } label: {
          Text(option.label).slateText(.caption).foregroundStyle(on ? Slate.foreground : Slate.mutedForeground).lineLimit(1)
            .padding(.horizontal, 12).frame(minHeight: 32)
            .background { RoundedRectangle(cornerRadius: 6).fill(on ? Slate.background : .clear).shadow(color: .black.opacity(on ? 0.05 : 0), radius: 1, y: 1) }
            .contentShape(Rectangle().inset(by: -6))
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
      }
    }
    .padding(2).frame(maxWidth: .infinity, alignment: .leading)
    .background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
  }
}

/// A list row for a pull request or an issue: its state, repository and reference, and time; the title; the labels; then the
/// facts, where only an icon takes a status color. Its list or card draws the lines between rows.
struct ItemRow<Badge: View, Facts: View>: View {
  @Environment(\.dynamicTypeSize) private var typeSize
  /// The repository whose owner's face leads the reference; none for a Mac's own item.
  var owner: String?
  let reference: String
  var unread = false
  var time: String?
  let title: String
  var labels: [String] = []
  /// Ends the first line, for a row that opens a page on its own rather than in a list.
  var chevron = false
  @ViewBuilder var badge: Badge
  @ViewBuilder var facts: Facts

  var body: some View {
    // At the largest sizes each has a line of its own, and the reference wraps, as a cut line would lose its number.
    let large = typeSize.isAccessibilitySize
    let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
    VStack(alignment: .leading, spacing: 8) {
      layout {
        badge.fixedSize()
        HStack(spacing: 8) {
          if let owner {
            Avatar(repository: owner, size: 16)
          }
          Text(verbatim: reference).lineLimit(large ? nil : 1)
            .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
        }
        if unread || time != nil || chevron {
          HStack(spacing: 8) {
            if unread {
              Circle().fill(Slate.info).frame(width: 8, height: 8)
            }
            if let time {
              Text(time).lineLimit(1).fixedSize()
            }
            if chevron {
              DesignIcon("chevron-right", size: 12)
            }
          }
        }
      }
      Text(MarkdownView.slate(MarkdownView.title(title), .ui)).slateText(.ui).foregroundStyle(Slate.foreground)
        .multilineTextAlignment(.leading)
      if !labels.isEmpty {
        FlowRow(spacing: 8, lineSpacing: 8) {
          ForEach(labels, id: \.self) { LabelChip(text: $0) }
        }
      }
      FlowRow(spacing: 12, lineSpacing: 4) { facts }
    }
    .slateCaption()
    .padding(.horizontal, 16).padding(.vertical, 12)
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}

/// One of a row's facts: its icon, colored only for a status, and its words.
struct RowFact: View {
  let icon: String
  var text: String?
  var tint = Slate.mutedForeground

  var body: some View {
    HStack(spacing: 4) {
      DesignIcon(icon, size: 16).foregroundStyle(tint)
      if let text {
        Text(text)
      }
    }
  }
}

/// The Mac a row came through, as its icon alone, filling a caption's line so it sits level with the words beside it.
struct MacGlyph: View {
  let mac: MacBadge
  @ScaledMetric(relativeTo: .caption) private var line: CGFloat = 16

  var body: some View {
    DesignIcon(mac.icon, size: 16).frame(minHeight: line)
  }
}

/// A card's labels row: the tag, up to `limit` labels, then how many more.
struct LabelsRow: View {
  let labels: [String]
  var limit = Int.max

  var body: some View {
    ListRow(icon: "tag") {
      FlowRow(spacing: 8, lineSpacing: 8) {
        ForEach(labels.prefix(limit), id: \.self) { LabelChip(text: $0) }
        if labels.count > limit {
          Text(labels.count == limit + 1 ? String(localized: "and +1 label") : String(localized: "and +\(labels.count - limit) labels"))
            .slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.vertical, 4)
        }
      }
      .accessibilityElement(children: .combine).accessibilityLabel(String(localized: "Labels: \(labels.joined(separator: ", "))"))
    }
  }
}

/// A list's rows while it loads.
struct ListLoadingRows: View {
  var body: some View {
    VStack(spacing: 0) {
      ForEach(0 ..< 3, id: \.self) { _ in
        VStack(alignment: .leading, spacing: 8) {
          SlateSkeleton(width: 180, height: 16)
          SlateSkeleton(width: 320, height: 20)
          SlateSkeleton(width: 220, height: 16)
        }
        .padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
        SlateDivider()
      }
    }
    .accessibilityElement().accessibilityLabel("Loading")
  }
}

/// A pull request's or issue's page while it loads: the repository, a two-line title, its author and a card.
struct PageSkeleton: View {
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      SlateSkeleton(width: 120, height: 20)
      VStack(alignment: .leading, spacing: 8) {
        SlateSkeleton(width: 340, height: 28)
        SlateSkeleton(width: 220, height: 28)
      }
      HStack(spacing: 12) {
        SlateSkeleton(width: 40, height: 40, radius: 20).frame(width: 40)
        VStack(alignment: .leading, spacing: 4) {
          SlateSkeleton(width: 96, height: 18)
          SlateSkeleton(width: 160, height: 18)
        }
      }
      SlateSkeleton(height: 120, radius: Slate.cardRadius)
    }
    .accessibilityElement().accessibilityLabel("Loading")
  }
}
