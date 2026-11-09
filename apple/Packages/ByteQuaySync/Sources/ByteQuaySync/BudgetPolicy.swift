/**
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
public enum BudgetError: Error, Equatable, Sendable {
  case negativeByteCount
  case invalidReplacement
  case overflow
  case limitExceeded
}

public enum BudgetPolicy {
  public static let productLimitBytes: Int64 = 1_000_000_000
  public static let contentLimitBytes: Int64 = 750_000_000
  public static let cleanupThresholdBytes: Int64 = 500_000_000
  public static let detailCacheLimitBytes: Int64 = 100_000_000
  public static let detailCleanupThresholdBytes: Int64 = 90_000_000
  public static let commandReserveBytes: Int64 = 10_000_000

  /// All writers still need atomic CloudKit content/budget updates; this arithmetic is not shared quota enforcement.
  public static func admitting(currentBytes: Int64, replacingBytes: Int64 = 0, withBytes: Int64, preservingCommandReserve: Bool = false) throws -> Int64 {
    guard currentBytes >= 0, replacingBytes >= 0, withBytes >= 0 else { throw BudgetError.negativeByteCount }
    guard replacingBytes <= currentBytes else { throw BudgetError.invalidReplacement }
    let (next, overflow) = (currentBytes - replacingBytes).addingReportingOverflow(withBytes)
    guard !overflow else { throw BudgetError.overflow }
    guard next <= contentLimitBytes, !preservingCommandReserve || next <= currentBytes || next <= contentLimitBytes - commandReserveBytes else { throw BudgetError.limitExceeded }
    return next
  }
}
