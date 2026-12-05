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

/// One device's share of the account's iCloud requests. Apple publishes no limit and doesn't say whether it counts per device or per
/// account, so the whole account keeps to about 48 a minute, half the rate that brought throttling, split equally among the devices
/// in use, with bursts of up to 10. Nothing fails at the cap: a request waits, longer the less someone waits on it.
public struct CloudBudget: Sendable {
  public enum Priority: Int, Comparable, Sendable {
    /// Receipts, alerts and requests: someone waits on them, and they never wait.
    case urgent
    /// Looks and reads someone waits on.
    case waiting
    /// Status and published answers.
    case status
    /// Presence and session marks.
    case marks
    /// Background reads, cleanup and renewals.
    case background

    public static func < (lhs: Self, rhs: Self) -> Bool {
      lhs.rawValue < rhs.rawValue
    }

    /// What a request leaves in the bucket: each step down keeps two more for the requests above it.
    var reserve: Double {
      self == .urgent ? -.infinity : Double(rawValue - 1) * 2
    }
  }

  public static let accountPerMinute = 48.0
  public static let burst = 10.0

  /// The calling task's priority; a request asks at `.waiting` unless its caller says otherwise.
  @TaskLocal public static var priority = Priority.waiting

  private var tokens = burst
  private var updatedAt: ContinuousClock.Instant
  /// Devices in use on the account, this one included.
  public private(set) var devices = 1

  public init(now: ContinuousClock.Instant = .now) {
    updatedAt = now
  }

  var perSecond: Double {
    Self.accountPerMinute / Double(devices) / 60
  }

  public mutating func share(devices: Int, now: ContinuousClock.Instant = .now) {
    refill(now)
    self.devices = max(1, devices)
  }

  /// Takes one request's place and says how long it waits first. A waiting request holds its place, so the next waits after it.
  public mutating func take(_ priority: Priority, now: ContinuousClock.Instant = .now) -> Duration {
    refill(now)
    let short = priority.reserve + 1 - tokens
    tokens -= 1
    guard short > 0 else { return .zero }
    return .milliseconds(Int((short / perSecond * 1000).rounded(.up)))
  }

  private mutating func refill(_ now: ContinuousClock.Instant) {
    let elapsed = updatedAt.duration(to: now)
    guard elapsed > .zero else { return }
    let seconds = Double(elapsed.components.seconds) + Double(elapsed.components.attoseconds) / 1e18
    tokens = min(Self.burst, tokens + seconds * perSecond)
    updatedAt = now
  }
}
