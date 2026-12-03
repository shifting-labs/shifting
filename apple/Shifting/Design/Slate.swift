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

/// Slate's Light · Indigo and Dark · Indigo colors, named and valued as in its `tokens.json`. The accent (`brand`, `brandText`)
/// is for the AI sparkles and their label, links, and one highlighted action at most; everything else stays neutral.
enum Slate {
  static let background = color(oklch(1, 0, 0), oklch(0.141, 0.005, 285.823))
  static let foreground = color(oklch(0.141, 0.005, 285.823), oklch(0.985, 0, 0))
  static let card = color(oklch(1, 0, 0), oklch(0.21, 0.006, 285.885))
  static let cardForeground = color(oklch(0.141, 0.005, 285.823), oklch(0.985, 0, 0))
  static let popover = color(oklch(1, 0, 0), oklch(0.21, 0.006, 285.885))
  static let popoverForeground = color(oklch(0.141, 0.005, 285.823), oklch(0.985, 0, 0))
  static let primary = color(oklch(0.21, 0.006, 285.885), oklch(0.92, 0.004, 286.32))
  static let primaryForeground = color(oklch(0.985, 0, 0), oklch(0.21, 0.006, 285.885))
  static let secondary = color(oklch(0.967, 0.001, 286.375), oklch(0.274, 0.006, 286.033))
  static let secondaryForeground = color(oklch(0.21, 0.006, 285.885), oklch(0.985, 0, 0))
  static let muted = color(oklch(0.967, 0.001, 286.375), oklch(0.274, 0.006, 286.033))
  static let mutedForeground = color(oklch(0.552, 0.016, 285.938), oklch(0.705, 0.015, 286.067))
  static let accent = color(oklch(0.967, 0.001, 286.375), oklch(0.274, 0.006, 286.033))
  static let accentForeground = color(oklch(0.21, 0.006, 285.885), oklch(0.985, 0, 0))
  static let destructive = color(oklch(0.577, 0.245, 27.325), oklch(0.704, 0.191, 22.216))
  static let border = color(oklch(0.92, 0.004, 286.32), oklch(1, 0, 0, 0.1))
  static let input = color(oklch(0.92, 0.004, 286.32), oklch(1, 0, 0, 0.15))
  static let ring = brand
  static let brand = color(oklch(0.51, 0.2, 277), oklch(0.56, 0.21, 277))
  static let brandForeground = color(oklch(0.99, 0, 0))
  static let brandText = color(oklch(0.51, 0.2, 277), oklch(0.78, 0.12, 277))
  static let brandSubtle = color(oklch(0.97, 0.02, 277), oklch(0.56, 0.21, 277, 0.14))
  static let brandBorder = color(oklch(0.86, 0.06, 277), oklch(0.7, 0.16, 277, 0.4))
  static let stage = color(oklch(0.155, 0.03, 277))
  static let stageRaised = color(oklch(0.2, 0.04, 277))
  static let stageForeground = color(oklch(0.97, 0, 0))
  static let stageMuted = color(oklch(0.72, 0.02, 277))
  static let stageBorder = color(oklch(1, 0, 0, 0.12))
  static let stageBrand = color(oklch(0.56, 0.21, 277))
  static let stageBrandForeground = color(oklch(0.99, 0, 0))
  static let stageBrandText = color(oklch(0.78, 0.12, 277))
  static let glow = color(oklch(0.6, 0.21, 277, 0.28))
  static let success = color(rgb(0x1F883D), rgb(0x238636))
  static let successForeground = color(oklch(0.99, 0, 0))
  static let successText = color(rgb(0x1A7F37), oklch(0.78, 0.14, 145))
  static let warning = color(oklch(0.8, 0.16, 75))
  static let warningForeground = color(oklch(0.25, 0.06, 60))
  static let warningText = color(oklch(0.5, 0.12, 60), oklch(0.83, 0.14, 80))
  static let warningSubtle = color(oklch(0.97, 0.04, 85), oklch(0.8, 0.16, 75, 0.1))
  static let info = color(oklch(0.55, 0.19, 258))
  static let infoForeground = color(oklch(0.99, 0, 0))
  static let infoText = color(oklch(0.55, 0.19, 258), oklch(0.75, 0.13, 255))
  static let merged = color(rgb(0x8250DF), rgb(0x8957E5))
  static let mergedForeground = color(oklch(0.99, 0, 0))
  static let mergedText = color(oklch(0.55, 0.2, 300), oklch(0.75, 0.15, 300))
  static let draft = color(rgb(0x6E7781), rgb(0x6E7681))
  static let draftForeground = color(rgb(0xFFFFFF))
  static let closed = color(rgb(0xCF222E), rgb(0xDA3633))
  static let closedForeground = color(rgb(0xFFFFFF))
  static let labelGray = color(oklch(0.6, 0.01, 286))
  static let labelBlue = color(oklch(0.62, 0.17, 255))
  static let labelGreen = color(oklch(0.65, 0.15, 150))
  static let labelAmber = color(oklch(0.75, 0.15, 75))
  static let labelRed = color(oklch(0.62, 0.2, 25))
  static let labelPurple = color(oklch(0.6, 0.2, 300))
  static let labelPink = color(oklch(0.66, 0.19, 350))
  static let labelTeal = color(oklch(0.68, 0.12, 190))
  static let chart1 = color(oklch(0.871, 0.006, 286.286))
  static let chart2 = color(oklch(0.552, 0.016, 285.938))
  static let chart3 = color(oklch(0.442, 0.017, 285.786))
  static let chart4 = color(oklch(0.37, 0.013, 285.805))
  static let chart5 = color(oklch(0.274, 0.006, 286.033))
  static let sidebar = color(oklch(0.985, 0, 0), oklch(0.21, 0.006, 285.885))
  static let sidebarForeground = color(oklch(0.141, 0.005, 285.823), oklch(0.985, 0, 0))
  static let sidebarPrimary = color(oklch(0.21, 0.006, 285.885), oklch(0.488, 0.243, 264.376))
  static let sidebarPrimaryForeground = color(oklch(0.985, 0, 0))
  static let sidebarAccent = color(oklch(0.967, 0.001, 286.375), oklch(0.274, 0.006, 286.033))
  static let sidebarAccentForeground = color(oklch(0.21, 0.006, 285.885), oklch(0.985, 0, 0))
  static let sidebarBorder = color(oklch(0.92, 0.004, 286.32), oklch(1, 0, 0, 0.1))
  static let sidebarRing = color(oklch(0.705, 0.015, 286.067), oklch(0.552, 0.016, 285.938))

  /// The components' own mixes of those tokens: an outline control's fill, and a destructive button's.
  static let outlineFill = color(oklch(1, 0, 0), oklch(1, 0, 0, 0.045))
  static let destructiveFill = color(oklch(0.577, 0.245, 27.325), oklch(0.704, 0.191, 22.216, 0.6))
  /// A switch's knob when off: the page's white in light, the text's in dark, as Slate's Switch draws it.
  static let switchThumb = color(oklch(1, 0, 0), oklch(0.985, 0, 0))
  /// A diff line's tints. Dark tints with the lighter green of `successText`, as `success` on the near-black page is too deep to
  /// read the changes on.
  static let addedLine = color(rgb(0x1F883D).withAlphaComponent(0.15), oklch(0.78, 0.14, 145, 0.2))
  static let removedLine = color(oklch(0.577, 0.245, 27.325, 0.15), oklch(0.704, 0.191, 22.216, 0.15))

  /// Under sheets, menus and confirms.
  static let scrim = Color.black.opacity(0.4)

  /// `radius-md` for controls, `radius-lg` for notices and code, `radius-xl` for cards.
  static let controlRadius: CGFloat = 8
  static let insetRadius: CGFloat = 10
  static let cardRadius: CGFloat = 14

  private static func color(_ light: UIColor, _ dark: UIColor? = nil) -> Color {
    guard let dark else { return Color(uiColor: light) }
    return Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? dark : light })
  }

  private static func rgb(_ hex: UInt32) -> UIColor {
    UIColor(red: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1)
  }

  /// An oklch color in sRGB. A few tokens lie just outside sRGB, so each channel is cut to its range.
  private static func oklch(_ lightness: Double, _ chroma: Double, _ hue: Double, _ alpha: Double = 1) -> UIColor {
    let angle = hue * .pi / 180
    let (a, b) = (chroma * cos(angle), chroma * sin(angle))
    let long = pow(lightness + 0.3963377774 * a + 0.2158037573 * b, 3)
    let medium = pow(lightness - 0.1055613458 * a - 0.0638541728 * b, 3)
    let short = pow(lightness - 0.0894841775 * a - 1.2914855480 * b, 3)
    func channel(_ linear: Double) -> Double {
      let value = min(1, max(0, linear))
      return value <= 0.0031308 ? 12.92 * value : 1.055 * pow(value, 1 / 2.4) - 0.055
    }
    return UIColor(red: channel(4.0767416621 * long - 3.3077115913 * medium + 0.2309699292 * short),
                   green: channel(-1.2684380046 * long + 2.6097574011 * medium - 0.3413193965 * short),
                   blue: channel(-0.0041960863 * long - 0.7034186147 * medium + 1.7076147010 * short), alpha: alpha)
  }
}

/// Slate's type: Geist for words, Geist Mono for code, branch names and IDs. A pixel in Slate is a point here, and each style
/// grows with Dynamic Type like its matching iOS text style.
struct SlateText {
  enum Weight: String {
    case light = "Light", regular = "Regular", medium = "Medium", semibold = "SemiBold", extraBold = "ExtraBold"
  }

  let size: CGFloat
  let line: CGFloat
  var weight = Weight.regular
  /// In thousandths of the size, as Slate's em values.
  var tracking: CGFloat = 0
  var mono = false
  let relativeTo: Font.TextStyle

  static let h1 = SlateText(size: 36, line: 40, weight: .extraBold, tracking: -25, relativeTo: .largeTitle)
  static let h2 = SlateText(size: 30, line: 36, weight: .semibold, tracking: -25, relativeTo: .title)
  /// A pull request's title, between `h2` and `h3`.
  static let title = SlateText(size: 28, line: 36, weight: .semibold, tracking: -25, relativeTo: .title)
  static let h3 = SlateText(size: 24, line: 32, weight: .semibold, tracking: -25, relativeTo: .title2)
  static let h4 = SlateText(size: 20, line: 28, weight: .semibold, tracking: -25, relativeTo: .title3)
  static let p = SlateText(size: 16, line: 28, relativeTo: .body)
  static let ui = SlateText(size: 14, line: 20, weight: .medium, relativeTo: .subheadline)
  static let small = SlateText(size: 14, line: 14, weight: .medium, relativeTo: .subheadline)
  static let muted = SlateText(size: 14, line: 20, relativeTo: .subheadline)
  static let caption = SlateText(size: 12, line: 16, weight: .medium, relativeTo: .caption)
  static let code = SlateText(size: 14, line: 20, weight: .semibold, mono: true, relativeTo: .subheadline)
  static let eyebrow = SlateText(size: 12, line: 16, weight: .medium, tracking: 140, mono: true, relativeTo: .caption)
  /// A line of a diff.
  static let diff = SlateText(size: 12, line: 20, mono: true, relativeTo: .caption)

  func weight(_ weight: Weight) -> Self {
    var text = self
    text.weight = weight
    return text
  }

  /// The same size in Geist Mono, at regular weight.
  var monospaced: Self {
    var text = self
    text.mono = true
    text.weight = .regular
    return text
  }

  /// Geist's regular italic; it bundles no other italic.
  var italic: Font {
    .custom("Geist-Italic", size: size, relativeTo: relativeTo)
  }

  var font: Font {
    .custom("\(mono ? "GeistMono" : "Geist")-\(weight.rawValue)", size: size, relativeTo: relativeTo)
  }
}

private struct SlateTextStyle: ViewModifier {
  let text: SlateText
  /// What the line height adds to the font's own, which is 1.3 times the size in every Geist face.
  @ScaledMetric private var extra: CGFloat

  init(_ text: SlateText) {
    self.text = text
    _extra = ScaledMetric(wrappedValue: max(0, text.line - text.size * 1.3), relativeTo: text.relativeTo)
  }

  func body(content: Content) -> some View {
    // ponytail: tracking stays at the default size's points; scale it if very large titles look tight.
    content.font(text.font).tracking(text.size * text.tracking / 1000).lineSpacing(extra).padding(.vertical, extra / 2)
  }
}

extension View {
  func slateText(_ text: SlateText) -> some View {
    modifier(SlateTextStyle(text))
  }

  /// A quieter line, as under a title.
  func slateCaption() -> some View {
    slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
  }

  /// Slate's type on a page that has moved to it; a shared view's old type elsewhere.
  @ViewBuilder func slateText(_ text: SlateText, if slate: Bool, else size: CGFloat, _ line: CGFloat, weight: Font.Weight = .regular, mono: Bool = false,
                              relativeTo: Font.TextStyle = .body) -> some View
  {
    if slate {
      slateText(text)
    } else {
      shFont(size, line, weight: weight, mono: mono, relativeTo: relativeTo)
    }
  }
}

extension EnvironmentValues {
  /// Whether the page has moved to Slate, so the views it shares with other pages draw Slate's look. It goes away once every
  /// page has moved.
  @Entry var slate = false
}

extension Hue {
  /// The same state on a page that has moved to Slate, where the accent is only for AI, so here it is neutral.
  var slate: Color {
    switch self {
    case .green: Slate.successText
    case .red: Slate.destructive
    case .amber: Slate.warningText
    case .blue: Slate.infoText
    case .purple: Slate.mergedText
    case .grey: Slate.mutedForeground
    case .accent, .ink: Slate.foreground
    }
  }
}

extension Tone {
  /// A status color as Slate sets it on `background` and `card`.
  var slate: Color {
    switch self {
    case .neutral: Slate.mutedForeground
    case .info: Slate.infoText
    case .ok: Slate.successText
    case .warn: Slate.warningText
    case .bad: Slate.destructive
    case .brand: Slate.brandText
    }
  }
}
