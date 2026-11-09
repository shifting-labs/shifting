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

/// Keep the server's full delay without overflowing a timer or depending on wall-clock changes.
struct CloudRetryGate {
  private var started: ContinuousClock.Instant?
  private var seconds = 0.0

  mutating func deferRequests(for delay: Double, now: ContinuousClock.Instant = .now) {
    guard delay.isFinite, delay >= 0 else { return }
    seconds = max(remainingSeconds(now: now) ?? 0, max(1, delay))
    started = now
  }

  func remainingSeconds(now: ContinuousClock.Instant = .now) -> Double? {
    guard let started else { return nil }
    let elapsed = started.duration(to: now).components
    let remaining = seconds - Double(elapsed.seconds) - Double(elapsed.attoseconds) / 1e18
    return remaining > 0 ? ceil(remaining) : nil
  }
}
