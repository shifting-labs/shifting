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
    #expect(rgb(color.resolvedColor(with: traits)) == rgb(UIColor(BQ.page).resolvedColor(with: traits)))
  }

  private func rgb(_ color: UIColor) -> [Int] {
    var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
    color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
    return [red, green, blue, alpha].map { Int(($0 * 255).rounded()) }
  }
}
