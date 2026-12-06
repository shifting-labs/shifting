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
import Foundation

/// Where a usage limit is heading if use goes on at its average rate since its span began: the Mac popover's `forecast.ts`.
/// Times are epoch milliseconds.
struct UsageForecast: Equatable {
  enum Tone: Equatable { case plain, warn, bad }

  /// The span, when it has begun and not yet reset.
  let span: (start: Double, reset: Double)?
  let used: Double
  /// When it runs out at this rate, only when that comes before the reset.
  let outAt: Double?
  /// The % used at the reset at this rate, when it lasts until then.
  let end: Double?
  let tone: Tone
  let verdict: String

  init(_ limit: ReadUsageLimit, now: Double, stale: Bool = false) {
    let start = limit.startsAt.map(Double.init)
    let reset = limit.resetsAt.map(Double.init)
    let used = max(0, limit.usedPercent)
    let expired = reset.map { $0 <= now } ?? false
    let span: (start: Double, reset: Double)? = if !expired, let start, let reset, start < now, now < reset {
      (start, reset)
    } else {
      nil
    }
    self.used = used
    self.span = span
    let rate = span.map { used / (now - $0.start) }
    let out: Double? = used >= 100 ? now : rate.flatMap { $0 > 0 ? now + (100 - used) / $0 : nil }
    let before = span.flatMap { span in out.map { $0 < span.reset } } ?? false
    end = before ? nil : span.flatMap { span in rate.map { used + $0 * (span.reset - now) } }
    outAt = before ? out : nil
    tone = used >= 100 ? .bad : before && !stale ? .warn : .plain
    verdict = if expired {
      String(localized: "Waiting for reset")
    } else if used >= 100 {
      String(localized: "Out now")
    } else if stale {
      String(localized: "Update needed")
    } else if before, let out {
      String(localized: "Out in \(Self.duration(out - now))")
    } else if let end {
      String(localized: "≈\(Int(end.rounded()))% at reset")
    } else {
      ""
    }
  }

  static func == (lhs: Self, rhs: Self) -> Bool {
    lhs.span?.start == rhs.span?.start && lhs.span?.reset == rhs.span?.reset && lhs.used == rhs.used && lhs.outAt == rhs.outAt && lhs.end == rhs.end
      && lhs.tone == rhs.tone && lhs.verdict == rhs.verdict
  }

  /// A span of time as people say it: "1d 22h", "15h", "2h 24m" or "41m".
  static func duration(_ milliseconds: Double) -> String {
    let minutes = max(1, Int((milliseconds / 60000).rounded()))
    if minutes >= 1440 {
      return "\(minutes / 1440)d \(Int((Double(minutes % 1440) / 60).rounded()))h"
    }
    if minutes >= 600 {
      return "\(Int((Double(minutes) / 60).rounded()))h"
    }
    if minutes >= 60 {
      return minutes % 60 == 0 ? "\(minutes / 60)h" : "\(minutes / 60)h \(minutes % 60)m"
    }
    return "\(minutes)m"
  }

  static func resetLabel(_ resetsAt: Int64?, now: Double) -> String {
    guard let resetsAt else { return String(localized: "Reset time unavailable") }
    let reset = Double(resetsAt)
    return reset <= now ? String(localized: "Reset · awaiting update") : String(localized: "Resets in \(duration(reset - now))")
  }
}
