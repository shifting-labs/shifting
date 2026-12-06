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

/// The phone's forecast matches the Mac popover's `forecast.test.ts` case for case, and several Macs' tokens add up by model.
struct UsageForecastTests {
  @Test func forecastsLikeTheMacAndAddsUpMacsTokens() {
    let hour = 3_600_000.0
    let now = 1_796_000_000_000.0
    func limit(_ used: Double, since: Double, until: Double) -> ReadUsageLimit {
      ReadUsageLimit(id: "w", label: "w", usedPercent: used, startsAt: Int64(now - since * hour), resetsAt: Int64(now + until * hour), readings: [])
    }
    let lasts = UsageForecast(limit(22, since: 2, until: 3), now: now)
    #expect(lasts.tone == .plain && lasts.verdict == "≈55% at reset" && lasts.outAt == nil)
    let runsOut = UsageForecast(limit(89, since: 122, until: 46), now: now)
    #expect(runsOut.tone == .warn && runsOut.verdict == "Out in 15h" && runsOut.end == nil)
    #expect((runsOut.outAt ?? .infinity) < now + 46 * hour)
    let usedUp = UsageForecast(limit(100, since: 4.3, until: 0.7), now: now)
    #expect(usedUp.tone == .bad && usedUp.verdict == "Out now")
    let unknown = ReadUsageLimit(id: "w", label: "w", usedPercent: 30, startsAt: nil, resetsAt: Int64(now + 4 * hour), readings: [])
    #expect(UsageForecast(unknown, now: now).span == nil && UsageForecast(unknown, now: now).verdict == "")
    #expect(UsageForecast(limit(30, since: 6, until: -1), now: now).verdict == "Waiting for reset")
    let stale = UsageForecast(limit(89, since: 122, until: 46), now: now, stale: true)
    #expect(stale.verdict == "Update needed" && stale.tone == .plain)
    #expect(UsageForecast.duration(46 * hour) == "1d 22h")
    #expect(UsageForecast.duration(15.08 * hour) == "15h")
    #expect(UsageForecast.duration(2.4 * hour) == "2h 24m")
    #expect(UsageForecast.duration(3 * hour) == "3h")
    #expect(UsageForecast.duration(41 * 60000) == "41m")
    #expect(UsageForecast.resetLabel(Int64(now + 3 * hour), now: now) == "Resets in 3h")
    #expect(UsageForecast.resetLabel(nil, now: now) == "Reset time unavailable")

    // Two Macs: the same model adds up across them, Codex's long name reads as the Mac shows it, and the fourth model joins Other.
    func usage(_ models: [String], names: [String], days: [[Int64]]) -> ReadUsage {
      ReadUsage(version: 1, generatedAt: 1, accounts: [], tokens: ReadTokenUsage(models: models, days: days.enumerated().map {
        ReadTokenUsage.Row(date: "2026-12-0\($0.offset + 5)", tokens: $0.element)
      }, hours: [ReadTokenUsage.Row(date: "2026-12-06", tokens: Array(repeating: 1, count: 24))]), modelNames: names, truncated: false)
    }
    let studio = usage(["opus", "codex"], names: ["Opus 5.5", "GPT-5.6-Codex"], days: [[10, 5, 1], [20, 0, 0]])
    let travel = usage(["opus", "haiku", "sonnet"], names: ["Opus 5.5", "Haiku 4.5", "Sonnet 5.5"], days: [[1, 2, 3, 0], [4, 0, 0, 7]])
    let sums = TokenSums([studio, travel])
    #expect(sums.days == [22, 31])
    #expect(sums.hours.map(\.tokens) == [Array(repeating: 2, count: 24)])
    #expect(sums.models == [TokenSums.Model(name: "Opus 5.5", tokens: 35), TokenSums.Model(name: "5.6 Codex", tokens: 5),
                            TokenSums.Model(name: "Sonnet 5.5", tokens: 3), TokenSums.Model(name: "Other", tokens: 10)])
    #expect(sums.squares.reduce(0, +) == 100)
    #expect(TokenSums([]).squares.isEmpty)
  }
}
