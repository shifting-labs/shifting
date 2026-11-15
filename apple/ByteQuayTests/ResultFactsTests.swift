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
@testable import ByteQuay
import Testing

struct ResultFactsTests {
  private func findings(_ total: Int, critical: Int = 0, high: Int = 0, medium: Int = 0, low: Int = 0) -> ReadTaskLatestResult.Findings {
    .init(total: total, critical: critical, high: high, medium: medium, low: low)
  }

  @Test func aReviewSaysAllGoodOrItsCountWithTheWorstLevel() {
    #expect(Feed.findingsLine(findings(0)).text == "All good" && Feed.findingsLine(findings(0)).tone == .ok)
    #expect(Feed.findingsLine(findings(3, critical: 2, medium: 1)).text == "3 findings · 2 critical" && Feed.findingsLine(findings(3, critical: 2)).tone == .bad)
    #expect(Feed.findingsLine(findings(1, high: 1)).text == "1 finding · 1 high")
    #expect(Feed.findingsLine(findings(2, low: 1)).text == "2 findings · 1 low")
    #expect(Feed.findingsLine(findings(2)).text == "2 findings")
  }
}
