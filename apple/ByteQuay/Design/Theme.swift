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

/// The design's colors, each with its light and dark value.
enum BQ {
  static let page = color(0xFFFFFF, 0x1E2025)
  /// GitHub's page color, behind a pull request.
  static let canvas = color(0xFFFFFF, 0x0D1117)
  static let grouped = color(0xF2F3F5, 0x16181C)
  static let surface = color(0xFFFFFF, 0x292D35)
  static let raised = color(0xF6F8FA, 0x24272E)
  static let line = color(0xE3E3E6, 0x414854)
  static let sep = color(0xECECEF, 0x353A43)
  static let fg = color(0x1F2328, 0xE2E5E9)
  static let fg2 = color(0x57606A, 0xA9B2BF)
  static let fg3 = color(0x8C959F, 0x7D8794)
  static let inverse = color(0xFFFFFF, 0x1E2025)
  static let brand = color(0x7C3AED, 0x7C3AED)
  static let brandText = color(0x6D28D9, 0xC4B5FD)
  static let brandTint = color(0xF3EEFE, 0x2E2645)
  static let info = color(0x0969DA, 0x80B6FF)
  static let infoTint = color(0xDDF4FF, 0x25354C)
  static let ok = color(0x1A7F37, 0x7DCE96)
  static let okTint = color(0xDAFBE1, 0x233B2C)
  static let warn = color(0x9A6700, 0xEAC479)
  static let warnTint = color(0xFFF8C5, 0x3D3424)
  static let bad = color(0xCF222E, 0xFF8589)
  static let badTint = color(0xFFEBE9, 0x42292E)
  static let merged = color(0x8250DF, 0xC3A1F7)
  static let mergedTint = color(0xFBEFFF, 0x342C46)
  static let gold = color(0xD4A72C, 0xD4A72C)
  static let pill = color(0xEFF1F3, 0x30353E)
  static let strip0 = color(0xD0D7DE, 0x596372)
  /// The edge of a comment, line comment or finding card.
  static let cardLine = color(0xD0D3D8, 0x3A3F48)
  /// The tinted header of a line comment or finding card, with the file's place, and the line under it.
  static let cardHeader = color(0xDDF4FF, 0x1B2A40)
  static let cardHeaderLine = color(0xB6E3FF, 0x2A4366)
  /// A text field's fill inside a card.
  static let field = color(0xF2F3F5, 0x292D35)
  /// GitHub's green primary button.
  static let primary = color(0x1F883D, 0x238636)
  /// The glass behind floating bars and round header buttons, over a blur.
  static let glass = Color(uiColor: UIColor { traits in
    traits.userInterfaceStyle == .dark ? UIColor(red: 41 / 255, green: 45 / 255, blue: 53 / 255, alpha: 0.86) : UIColor(white: 1, alpha: 0.84)
  })
  static let switchOn = color(0x34C759, 0x30D158)
  /// The design puts headers 54 points from the top; the Dynamic Island's safe area is 62.
  static let headerLift: CGFloat = 8
  static let scrim = Color.black.opacity(0.32)

  /// A color with its own opacity in each appearance, such as a card's glow.
  static func color(_ light: UInt32, _ lightAlpha: CGFloat, _ dark: UInt32, _ darkAlpha: CGFloat) -> Color {
    Color(uiColor: UIColor { traits in
      let (hex, alpha) = traits.userInterfaceStyle == .dark ? (dark, darkAlpha) : (light, lightAlpha)
      return UIColor(red: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: alpha)
    })
  }

  static func color(_ light: UInt32, _ dark: UInt32) -> Color {
    Color(uiColor: UIColor { traits in
      let hex = traits.userInterfaceStyle == .dark ? dark : light
      return UIColor(red: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1)
    })
  }
}

extension Date {
  /// A Mac's and host's Unix milliseconds.
  init(milliseconds: some BinaryInteger) {
    self.init(timeIntervalSince1970: Double(milliseconds) / 1000)
  }
}

/// A size and line height from the design's type ramp, scaled with Dynamic Type.
private struct BQFont: ViewModifier {
  @ScaledMetric private var size: CGFloat
  @ScaledMetric private var line: CGFloat
  let weight: Font.Weight
  let mono: Bool

  init(size: CGFloat, line: CGFloat, weight: Font.Weight, mono: Bool, relativeTo: Font.TextStyle) {
    _size = ScaledMetric(wrappedValue: size, relativeTo: relativeTo)
    _line = ScaledMetric(wrappedValue: line, relativeTo: relativeTo)
    self.weight = weight
    self.mono = mono
  }

  /// Every piece of text asks for its font's natural line height; the font lookup runs once per size and weight.
  @MainActor private static var lineHeights: [String: CGFloat] = [:]

  func body(content: Content) -> some View {
    let key = "\(size)|\(weight.uiWeight.rawValue)"
    let natural = Self.lineHeights[key] ?? {
      let height = UIFont.systemFont(ofSize: size, weight: weight.uiWeight).lineHeight
      Self.lineHeights[key] = height
      return height
    }()
    let extra = max(0, line - natural)
    content
      .font(.system(size: size, weight: weight, design: mono ? .monospaced : .default))
      .lineSpacing(extra)
      .padding(.vertical, extra / 2)
  }
}

private extension Font.Weight {
  var uiWeight: UIFont.Weight {
    switch self {
    case .bold: .bold
    case .semibold: .semibold
    case .medium: .medium
    case .heavy: .heavy
    default: .regular
    }
  }
}

extension View {
  /// The design's `size/line` type, such as 17/22, scaled with Dynamic Type like `relativeTo`.
  func bqFont(_ size: CGFloat, _ line: CGFloat, weight: Font.Weight = .regular, mono: Bool = false, relativeTo: Font.TextStyle = .body) -> some View {
    modifier(BQFont(size: size, line: line, weight: weight, mono: mono, relativeTo: relativeTo))
  }

  /// A row's or card's title, set like GitHub's lists: a little smaller and lighter than a heading.
  func bqTitle() -> some View {
    bqFont(16, 21, weight: .medium)
  }
}

/// One of the bundled Lucide outline icons the design draws, tinted by the foreground style.
struct DesignIcon: View {
  let name: String
  var size: CGFloat
  @ScaledMetric private var scale: CGFloat = 1

  init(_ name: String, size: CGFloat = 18) {
    self.name = name
    self.size = size
  }

  /// A name a Mac sent, if this app bundles that icon; otherwise a neutral one, so a newer Mac's icon never draws blank.
  static func bundled(_ name: String) -> String {
    UIImage(named: "Design-\(name)") == nil ? "info" : name
  }

  var body: some View {
    Image("Design-\(name)")
      .resizable()
      .renderingMode(.template)
      .frame(width: size * min(scale, 1.6), height: size * min(scale, 1.6))
      .accessibilityHidden(true)
  }
}

/// The design's turning loader; it stands still with Reduce Motion.
struct Spinner: View {
  var size: CGFloat = 16
  var icon = "loader"
  let color: Color
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @ScaledMetric private var scale: CGFloat = 1

  var body: some View {
    // Core Animation turns it, so no frame wakes the main thread or lays out the screen around it.
    if reduceMotion {
      DesignIcon(icon, size: size).foregroundStyle(color)
    } else {
      LayerLoop(kind: .turn(icon: icon), color: color).frame(width: size * min(scale, 1.6), height: size * min(scale, 1.6)).accessibilityHidden(true)
    }
  }
}
