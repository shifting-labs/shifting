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
import Testing

struct ResultFactsTests {
  private func findings(_ total: Int, critical: Int = 0, high: Int = 0, medium: Int = 0, low: Int = 0) -> ReadTaskLatestResult.Findings {
    .init(total: total, critical: critical, high: high, medium: medium, low: low)
  }

  @Test func aReviewSaysAllGoodOrItsCountWithTheWorstLevel() {
    #expect(Feed.fact(findings(0)) == .init(icon: "circle-check", text: "All good", tone: .ok))
    #expect(Feed.fact(findings(3, critical: 2, medium: 1)) == .init(icon: "circle-alert", text: "3 findings · 2 critical", tone: .bad))
    #expect(Feed.fact(findings(1, high: 1)).text == "1 finding · 1 high" && Feed.fact(findings(1, high: 1)).tone == .bad)
    // Medium and low stay gray, as the design colors only good and bad.
    #expect(Feed.fact(findings(2, low: 1)) == .init(icon: "circle-alert", text: "2 findings · 1 low", tone: .neutral))
    #expect(Feed.fact(findings(2)).text == "2 findings")
  }
}
