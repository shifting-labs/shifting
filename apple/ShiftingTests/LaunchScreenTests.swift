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
@testable import Shifting
import SwiftUI
import Testing
import UIKit

@MainActor
struct LaunchScreenTests {
  /// iOS draws the launch screen before the app runs, in the iPhone's own style. In the page's color it meets the app's first
  /// frame without a step whenever Appearance matches the iPhone, as Automatic always does.
  @Test(arguments: [UIUserInterfaceStyle.light, .dark]) func theLaunchScreenIsThePageColor(style: UIUserInterfaceStyle) throws {
    let launch = try #require(Bundle.main.object(forInfoDictionaryKey: "UILaunchScreen") as? [String: Any])
    let name = try #require(launch["UIColorName"] as? String)
    let traits = UITraitCollection(userInterfaceStyle: style)
    let color = try #require(UIColor(named: name, in: .main, compatibleWith: traits))
    #expect(rgb(color.resolvedColor(with: traits)) == rgb(UIColor(Slate.background).resolvedColor(with: traits)))

    // Slate's colors as a browser shows its oklch values, with their alpha, and every face it uses in the app's bundle.
    let dark = style == .dark
    let slate = { (color: Color) in rgb(UIColor(color).resolvedColor(with: traits)) }
    #expect(slate(Slate.brand) == (dark ? [92, 92, 235, 255] : [80, 79, 213, 255]))
    #expect(slate(Slate.mutedForeground) == (dark ? [159, 159, 169, 255] : [113, 113, 123, 255]))
    #expect(slate(Slate.destructive) == (dark ? [255, 100, 103, 255] : [231, 0, 11, 255]))
    #expect(slate(Slate.border) == (dark ? [255, 255, 255, 26] : [228, 228, 231, 255]))
    #expect(slate(Slate.input)[3] == (dark ? 38 : 255) && slate(Slate.brandSubtle)[3] == (dark ? 36 : 255) && slate(Slate.glow)[3] == 71)
    for face in ["Geist-Light", "Geist-Regular", "Geist-Medium", "Geist-SemiBold", "Geist-ExtraBold", "Geist-Italic", "GeistMono-Regular", "GeistMono-Medium",
                 "GeistMono-SemiBold"]
    {
      let font = try #require(UIFont(name: face, size: 100))
      #expect(abs(font.lineHeight - 130) < 0.1)
    }
  }

  private func rgb(_ color: UIColor) -> [Int] {
    var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
    color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
    return [red, green, blue, alpha].map { Int(($0 * 255).rounded()) }
  }
}
