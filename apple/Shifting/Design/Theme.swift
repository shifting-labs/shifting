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

extension Date {
  /// A Mac's and host's Unix milliseconds.
  init(milliseconds: some BinaryInteger) {
    self.init(timeIntervalSince1970: Double(milliseconds) / 1000)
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
