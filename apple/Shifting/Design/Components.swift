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

/// A card's tone in the design: a soft glow from the top right over a tinted base, its border, and its icon tile.
enum CardTone {
  case decision, running, result, neutral

  var base: Color {
    switch self {
    case .decision: SH.color(0xFFFDF6, 0x2A2820)
    case .running: SH.color(0xF8FBFF, 0x262C36)
    case .result: SH.color(0xF7FCF8, 0x25302A)
    case .neutral: SH.color(0xF6F8FA, 0x24272E)
    }
  }

  var glow: Color {
    switch self {
    case .decision: SH.color(0xD4A72C, 0.18, 0xEAC479, 0.13)
    case .running: SH.color(0x0969DA, 0.11, 0x80B6FF, 0.11)
    case .result: SH.color(0x1A7F37, 0.11, 0x7DCE96, 0.10)
    case .neutral: .clear
    }
  }

  var border: Color {
    switch self {
    case .decision: SH.color(0xEFE2B8, 0x4A4230)
    case .running: SH.color(0xD6E4F5, 0x3A4A63)
    case .result: SH.color(0xD3EAD9, 0x38503F)
    case .neutral: SH.line
    }
  }

  var tile: Color {
    switch self {
    case .decision: SH.color(0xFBEFC9, 0x463C22)
    case .running: SH.color(0xDCEBFD, 0x2B3D58)
    case .result: SH.color(0xD9F2DF, 0x2C4434)
    case .neutral: SH.pill
    }
  }
}

/// The design's card, its rows 10 apart: tinted by its tone, or plain with a 3-point state strip at the left.
struct SHCard<Content: View>: View {
  var strip: Color?
  var tone: CardTone?
  var border: Color?
  var background: Color = SH.surface
  @ViewBuilder var content: Content

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: tone == nil ? 18 : 20)
    VStack(alignment: .leading, spacing: 10) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(EdgeInsets(top: 14, leading: tone == nil ? 18 : 14, bottom: 14, trailing: 14))
      .background {
        if let tone {
          shape.fill(tone.base).overlay {
            EllipticalGradient(colors: [tone.glow, tone.glow.opacity(0)], center: .topTrailing, startRadiusFraction: 0, endRadiusFraction: 0.58).clipShape(shape)
          }
        } else {
          shape.fill(background)
        }
      }
      .overlay { shape.strokeBorder(border ?? tone?.border ?? SH.line, lineWidth: 1) }
      .overlay(alignment: .leading) {
        if let strip, tone == nil {
          RoundedRectangle(cornerRadius: 2).fill(strip).frame(width: 3).padding(.vertical, 16).padding(.leading, 7)
        }
      }
  }
}

/// A tinted card's first row: what it is as an icon tile, its title beside it, and a chevron that opens its source. A running
/// card's icon pulses a few times, then rests.
struct CardHead: View {
  let icon: String
  let color: Color
  let tone: CardTone
  /// What the tile stands for, for VoiceOver: Approval, Question, Running, Result.
  let kind: String
  let title: AttributedString
  var pulsing = false
  var open: (() -> Void)?
  var openLabel = "Open task"
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var dim = false

  var body: some View {
    HStack(alignment: .top, spacing: 10) {
      DesignIcon(icon, size: 16).foregroundStyle(color).opacity(dim ? 0.25 : 1)
        .frame(width: 28, height: 28).background(tone.tile, in: RoundedRectangle(cornerRadius: 9))
        .accessibilityLabel(kind)
        .task(id: pulsing) {
          guard pulsing, !reduceMotion else { return }
          withAnimation(.easeInOut(duration: 1.3).repeatCount(6, autoreverses: true)) { dim = true }
          do { try await Task.sleep(for: .seconds(7.8)) } catch { return }
          dim = false
        }
      Text(title).shTitle().foregroundStyle(SH.fg).lineLimit(2).padding(.top, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
      if let open {
        Button(action: open) { DesignIcon("chevron-right", size: 18).frame(width: 32, height: 32) }
          .buttonStyle(.plain).foregroundStyle(SH.fg3).padding(.trailing, -6)
          .accessibilityLabel(openLabel)
      }
    }
  }
}

/// A card's first row: what it is, a side chip such as a countdown, and a chevron that opens its source.
struct CardKicker: View {
  let icon: String
  let text: String
  let color: Color
  var spinning = false
  var side: StatusChip?
  var open: (() -> Void)?
  var openLabel = "Open task"

  var body: some View {
    HStack(spacing: 6) {
      Group {
        if spinning {
          Spinner(size: 16, color: color)
        } else {
          DesignIcon(icon, size: 16)
        }
      }.foregroundStyle(color)
      Text(text).shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(color)
      Spacer(minLength: 0)
      side
      if let open {
        Button(action: open) { DesignIcon("chevron-right", size: 18).frame(width: 32, height: 32) }
          .buttonStyle(.plain).foregroundStyle(SH.fg3).padding(.vertical, -4).padding(.trailing, -6)
          .accessibilityLabel(openLabel)
      }
    }
    .frame(minHeight: 24)
  }
}

enum Tone {
  case neutral, info, ok, warn, bad, brand

  var foreground: Color {
    switch self {
    case .neutral: SH.fg2
    case .info: SH.info
    case .ok: SH.ok
    case .warn: SH.warn
    case .bad: SH.bad
    case .brand: SH.brandText
    }
  }

  var background: Color {
    switch self {
    case .neutral: SH.pill
    case .info: SH.infoTint
    case .ok: SH.okTint
    case .warn: SH.warnTint
    case .bad: SH.badTint
    case .brand: SH.brandTint
    }
  }
}

/// A delivery or state chip: Sending, Waiting · Mac, Delivered, a countdown.
struct StatusChip: View {
  var icon: String?
  let text: String
  var tone: Tone = .neutral
  var spinning = false
  /// A live countdown to this time instead of `text`, warning in its last minute. Only the chip ticks, not its card.
  var deadline: Date?

  init(icon: String? = nil, text: String, tone: Tone = .neutral, spinning: Bool = false) {
    self.icon = icon
    self.text = text
    self.tone = tone
    self.spinning = spinning
  }

  init(icon: String? = nil, until deadline: Date) {
    self.icon = icon
    text = ""
    self.deadline = deadline
  }

  var body: some View {
    if let deadline {
      TimelineView(.periodic(from: .now, by: 1)) { context in
        let left = deadline.timeIntervalSince(context.date)
        StatusChip(icon: icon, text: Feed.countdown(left), tone: left < 60 ? .warn : .neutral)
      }
    } else {
      chip
    }
  }

  private var chip: some View {
    HStack(spacing: 4) {
      if spinning {
        Spinner(size: 13, color: tone.foreground)
      } else if let icon {
        DesignIcon(icon, size: 13)
      }
      Text(text).shFont(13, 18, weight: .semibold, relativeTo: .footnote).monospacedDigit().lineLimit(1)
    }
    .foregroundStyle(tone.foreground)
    .padding(.horizontal, 9)
    .padding(.vertical, 2)
    .frame(minHeight: 24)
    .background(tone.background, in: Capsule())
  }
}

/// The design's card and sheet buttons: brand fill, raised outline, or outlined red.
struct SHButtonStyle: ButtonStyle {
  enum Kind { case primary, secondary, destructive, outline, tinted, quiet, onTint }

  var kind: Kind = .secondary
  var height: CGFloat = 44
  var size: CGFloat = 15
  var fill = true
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .shFont(size, size + 5, weight: .semibold, relativeTo: .subheadline)
      .multilineTextAlignment(.center)
      .foregroundStyle(foreground)
      .padding(.horizontal, 16)
      .frame(maxWidth: fill ? .infinity : nil, minHeight: height)
      .background(background, in: Capsule())
      .overlay {
        if kind == .secondary || kind == .destructive {
          Capsule().strokeBorder(SH.line, lineWidth: 1)
        }
      }
      .opacity(configuration.isPressed ? 0.7 : 1)
      .animation(.easeOut(duration: 0.08), value: configuration.isPressed)
      // A shorter button looks it but still takes taps 44 points tall.
      .padding(.vertical, max(0, (44 - height) / 2)).contentShape(Capsule()).padding(.vertical, -max(0, (44 - height) / 2))
  }

  private var foreground: Color {
    guard isEnabled else { return SH.fg3 }
    return switch kind {
    case .primary: .white
    case .secondary, .quiet, .onTint, .outline: SH.fg
    case .destructive: SH.bad
    case .tinted: SH.brandText
    }
  }

  private var background: Color {
    guard isEnabled else { return SH.pill }
    return switch kind {
    case .primary: SH.brand
    case .secondary: SH.raised
    case .destructive, .outline: .clear
    case .tinted, .quiet: SH.pill
    case .onTint: SH.surface
    }
  }
}

/// A question's answer choice: left-aligned, 46 tall, radius 14.
struct ChoiceButtonStyle: ButtonStyle {
  var selected = false
  /// Off, without the brand color; its text isn't faded, so it stays easy to read.
  var off = false

  func makeBody(configuration: Configuration) -> some View {
    let brand = selected && !off
    configuration.label
      .shFont(16, 21, weight: .medium, relativeTo: .callout)
      .foregroundStyle(off ? SH.fg2 : brand ? SH.brandText : SH.fg)
      .frame(maxWidth: .infinity, minHeight: 46, alignment: .leading)
      .padding(.horizontal, 14)
      .background(brand ? SH.brandTint : SH.raised, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(brand ? SH.brand : SH.line, lineWidth: 1) }
      .opacity(configuration.isPressed ? 0.7 : 1)
      .contentShape(RoundedRectangle(cornerRadius: 14))
  }
}

/// A feed section's title and count.
struct SectionHeader: View {
  let title: String
  var count: Int?

  var body: some View {
    HStack(alignment: .firstTextBaseline, spacing: 8) {
      Text(title).shFont(22, 28, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg)
      if let count {
        Text(String(count)).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
      }
      Spacer(minLength: 0)
    }
    .padding(.horizontal, 4)
    .padding(.top, 8)
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isHeader)
  }
}

/// A rounded group of rows in the page color on the grouped background, like Work's Recent, with an uppercase header and a
/// footer.
struct GroupedSection<Content: View>: View {
  var header: String?
  var footer: String?
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      if let header {
        Text(header.uppercased()).shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2)
          .padding(.horizontal, 16).padding(.top, 6).accessibilityAddTraits(.isHeader)
      }
      // Each row draws its separator above itself; the first one sits outside the clip.
      VStack(spacing: 0) { content }
        .padding(.top, -0.5)
        .background(SH.page)
        .clipShape(RoundedRectangle(cornerRadius: 14))
      if let footer {
        Text(footer).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).padding(.horizontal, 16)
      }
    }
  }
}

/// A colored square behind a row's glyph.
struct IconTile: View {
  let icon: String
  let color: Color

  var body: some View {
    DesignIcon(icon, size: 18).foregroundStyle(.white)
      .frame(width: 30, height: 30).background(color, in: RoundedRectangle(cornerRadius: 8))
  }
}

/// A grouped list row: optional leading view, title, trailing value, and a chevron when it opens something.
struct GroupedRow<Leading: View, Trailing: View>: View {
  let title: String
  var subtitle: String?
  var subtitleColor: Color = SH.fg2
  var value: String?
  var chevron = false
  @ViewBuilder var leading: Leading
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 12) {
      leading
      VStack(alignment: .leading, spacing: 1) {
        Text(title).shFont(17, 22).foregroundStyle(SH.fg)
        if let subtitle {
          Text(subtitle).shFont(13, 18, relativeTo: .footnote).foregroundStyle(subtitleColor)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if let value {
        Text(value).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2).multilineTextAlignment(.trailing)
      }
      trailing
      if chevron {
        DesignIcon("chevron-right", size: 17).foregroundStyle(SH.fg3)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 10)
    .frame(minHeight: 52)
    .contentShape(Rectangle())
    .rowSeparator()
  }
}

extension View {
  /// The hairline between grouped rows, inset with the row's text.
  func rowSeparator(inset: CGFloat = 16) -> some View {
    overlay(alignment: .top) { Rectangle().fill(SH.sep).frame(height: 0.5).padding(.leading, inset) }
  }
}

extension GroupedRow where Leading == EmptyView, Trailing == EmptyView {
  init(title: String, subtitle: String? = nil, value: String? = nil, chevron: Bool = false) {
    self.init(title: title, subtitle: subtitle, value: value, chevron: chevron, leading: { EmptyView() }, trailing: { EmptyView() })
  }
}

extension GroupedRow where Trailing == EmptyView {
  init(title: String, subtitle: String? = nil, subtitleColor: Color = SH.fg2, value: String? = nil, chevron: Bool = false, @ViewBuilder leading: () -> Leading) {
    self.init(title: title, subtitle: subtitle, subtitleColor: subtitleColor, value: value, chevron: chevron, leading: leading, trailing: { EmptyView() })
  }
}

/// A list filter: outlined when off, brand-tinted when it narrows the list.
struct FilterChip: View {
  let label: String
  var icon: String?
  var on = false
  var chevron = true
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: 5) {
        if let icon {
          DesignIcon(icon, size: 14)
        }
        Text(label).shFont(14, 19, weight: .medium, relativeTo: .subheadline).lineLimit(1)
        if chevron {
          DesignIcon("chevron-down", size: 14)
        }
      }
      .foregroundStyle(on ? SH.brandText : SH.fg)
      .padding(.leading, 12).padding(.trailing, chevron ? 10 : 12)
      .frame(minHeight: 34)
      .background(on ? SH.brandTint : .clear, in: Capsule())
      .overlay { Capsule().strokeBorder(on ? SH.brand : SH.line, lineWidth: 1) }
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .frame(minHeight: 44)
  }
}

/// A round 44-point glass button for a header.
struct GlassButton: View {
  let icon: String
  var size: CGFloat = 20
  let label: String
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      DesignIcon(icon, size: size).foregroundStyle(SH.fg)
        .frame(width: 44, height: 44).glass(in: Circle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(label)
  }
}

extension View {
  /// The design's glass: 84% surface over a blur, a hairline and a soft shadow.
  func glass(in shape: some InsettableShape) -> some View {
    background(SH.glass, in: shape)
      .background(.ultraThinMaterial, in: shape)
      .overlay { shape.strokeBorder(SH.line, lineWidth: 0.5) }
      .shadow(color: .black.opacity(0.08), radius: 6, y: 2)
  }
}

/// A pushed screen's header: glass buttons 12 points from the edges, a centered title, and 8 points below.
struct NavHeader<Leading: View, Trailing: View>: View {
  let title: String
  var subtitle: String?
  var titleSize: CGFloat = 16
  @ViewBuilder var leading: Leading
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(spacing: 8) {
      leading.frame(minWidth: 44, alignment: .leading)
      VStack(spacing: 1) {
        Text(title).shFont(titleSize, titleSize + 5, weight: .semibold, relativeTo: .headline).lineLimit(1).foregroundStyle(SH.fg)
          .accessibilityAddTraits(.isHeader)
        if let subtitle {
          Text(subtitle).shFont(12.5, 16, relativeTo: .caption).lineLimit(1).foregroundStyle(SH.fg2)
        }
      }
      .frame(maxWidth: .infinity)
      trailing.frame(minWidth: 44, alignment: .trailing)
    }
    .padding(.horizontal, 12)
    .frame(minHeight: 44)
    .padding(.top, -SH.headerLift).padding(.bottom, 8)
  }
}

/// The back button pushed screens show at the left of their header.
struct BackButton: View {
  @Environment(\.dismiss) private var dismiss
  /// Where it goes, such as "Task" or "#147", when the screen knows; the design names it beside the chevron.
  var label: String?

  var body: some View {
    if let label {
      Button { dismiss() } label: {
        HStack(spacing: 4) {
          DesignIcon("chevron-left", size: 20)
          Text(label).lineLimit(1)
        }
        .shFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(SH.fg)
        .padding(.leading, 10).padding(.trailing, 14).frame(maxWidth: 150, minHeight: 44)
        .glass(in: Capsule())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Back to \(label)")
    } else {
      GlassButton(icon: "chevron-left", size: 22, label: "Back") { dismiss() }
    }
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
    HStack(spacing: 10) {
      DesignIcon(icon, size: 17).foregroundStyle(tone.foreground)
      VStack(alignment: .leading, spacing: 2) {
        Text(text).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
        if let detail {
          Text(detail).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if busy {
        Spinner(size: 16, color: SH.fg2).padding(.horizontal, 10)
      } else if let action {
        Button(action, action: perform).buttonStyle(SHButtonStyle(kind: .onTint, height: 36, fill: false))
      }
    }
    .padding(EdgeInsets(top: 8, leading: 14, bottom: 8, trailing: 8))
    .frame(minHeight: 44)
    .background(tone.background, in: RoundedRectangle(cornerRadius: 14))
    .accessibilityElement(children: .contain)
  }
}

/// Children side by side in proportion to `weights`, like the design's 1fr 1.4fr button rows.
struct RatioRow: Layout {
  let weights: [CGFloat]
  var spacing: CGFloat = 8

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let widths = widths(proposal.width ?? 300, count: subviews.count)
    let height = zip(subviews, widths).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0
    return CGSize(width: proposal.width ?? widths.reduce(0, +), height: height)
  }

  func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    var x = bounds.minX
    for (view, width) in zip(subviews, widths(bounds.width, count: subviews.count)) {
      view.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: width, height: bounds.height))
      x += width + spacing
    }
  }

  private func widths(_ total: CGFloat, count: Int) -> [CGFloat] {
    let weights = (0 ..< count).map { $0 < self.weights.count ? self.weights[$0] : 1 }
    let available = max(0, total - spacing * CGFloat(max(0, count - 1)))
    let sum = weights.reduce(0, +)
    return weights.map { available * $0 / max(sum, 1) }
  }
}

/// Gives its one child at most `fraction` of the offered width, aligned to the trailing edge, like a chat bubble.
struct TrailingFraction: Layout {
  /// The design's 84% bubble measures 88% of the feed's width once its padding is counted.
  var fraction: CGFloat = 0.88

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
    let width = proposal.width ?? 400
    let size = subviews.first?.sizeThatFits(ProposedViewSize(width: width * fraction, height: nil)) ?? .zero
    return CGSize(width: width, height: size.height)
  }

  func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
    guard let view = subviews.first else { return }
    let size = view.sizeThatFits(ProposedViewSize(width: bounds.width * fraction, height: nil))
    view.place(at: CGPoint(x: bounds.maxX - size.width, y: bounds.minY), proposal: ProposedViewSize(size))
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
