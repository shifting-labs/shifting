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
  private var refusals = 0
  private var refusedAt: ContinuousClock.Instant?
  private var lastBackOff = 0.0

  /// For a refusal that names no delay: 30 seconds, doubling with each refusal in a row up to 15 minutes, and up to a fifth more at
  /// random so devices refused together don't come back together. ponytail: a row ends after five quiet minutes past its last wait,
  /// not at the first request that succeeds, which this gate never hears about.
  mutating func backOff(now: ContinuousClock.Instant = .now, random: Double = .random(in: 0 ... 1)) -> Double {
    if let refusedAt, refusedAt.duration(to: now) > .seconds(lastBackOff + 300) {
      refusals = 0
    }
    lastBackOff = min(30 * pow(2, Double(refusals)), 900) * (1 + random / 5)
    refusals += 1
    refusedAt = now
    return lastBackOff
  }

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

/// The same delay kept across launches for each account scope, as a wall-clock time, so a relaunch inside it waits too rather
/// than starting a full refresh that keeps iCloud's limit going. A wall clock set back never stretches it past the delay asked
/// for, and one that has passed is cleared when next read.
struct SavedCloudRetry {
  private static let key = "cloudRetryUntil"
  let defaults: UserDefaults

  func save(_ seconds: Double, scope: String, now: Date = .now) {
    var saved = current(now: now)
    saved[scope] = [now.addingTimeInterval(seconds).timeIntervalSince1970, seconds]
    defaults.set(saved, forKey: Self.key)
  }

  func remainingSeconds(scope: String, now: Date = .now) -> Double? {
    let stored = defaults.dictionary(forKey: Self.key) as? [String: [Double]] ?? [:]
    let saved = current(now: now)
    if saved.count != stored.count {
      defaults.set(saved.isEmpty ? nil : saved, forKey: Self.key)
    }
    return saved[scope].map { ceil(min($0[0] - now.timeIntervalSince1970, $0[1])) }
  }

  private func current(now: Date) -> [String: [Double]] {
    (defaults.dictionary(forKey: Self.key) as? [String: [Double]] ?? [:]).filter { $0.value.count == 2 && $0.value[0] > now.timeIntervalSince1970 }
  }
}
