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
import ShiftingSync

/// A Mac's Usage page: each account's limits and balance, and the tokens its tasks used, in this iPhone's days and hours.
struct ReadUsage: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let accounts: [ReadUsageAccount]
  let tokens: ReadTokenUsage
  /// The Mac's name for each of `tokens.models`, in the same order.
  let modelNames: [String]
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.count(accounts, 20)
    try ReadBounds.unique(accounts.map(\.id))
    try accounts.forEach { try $0.validate() }
    try tokens.validate()
    guard modelNames.count == tokens.models.count else { throw PairingError.invalidData }
    try modelNames.forEach { try ReadBounds.text($0, 200) }
  }
}

/// One account as the Mac's popover shows it. `id` names its provider, for the mark.
struct ReadUsageAccount: Decodable, Equatable, Sendable {
  let id: String
  let label: String
  let usage: Usage

  struct Usage: Decodable, Equatable, Sendable {
    let plan: String?
    let windows: [ReadUsageLimit]
    let balances: [Balance]
    let checkedAt: Int64
    let message: String?
  }

  struct Balance: Decodable, Equatable, Sendable {
    let amount: Double
    let currency: String
  }

  /// An API key has a balance to spend rather than limits.
  var isKey: Bool {
    id.hasPrefix("api-key-")
  }

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(label, 200)
    try usage.plan.map { try ReadBounds.text($0, 64) }
    try usage.message.map { try ReadBounds.text($0, 500) }
    try ReadBounds.time(usage.checkedAt)
    try ReadBounds.count(usage.windows, 12)
    try ReadBounds.count(usage.balances, 4)
    try usage.windows.forEach { try $0.validate() }
    guard usage.balances.allSatisfy({ $0.amount.isFinite && $0.currency.utf8.count == 3 }) else { throw PairingError.invalidData }
  }
}

/// One limit and this Mac's reads of it since its span began, oldest first. Times are epoch milliseconds.
struct ReadUsageLimit: Decodable, Equatable, Sendable {
  let id: String
  let label: String
  let usedPercent: Double
  let startsAt: Int64?
  let resetsAt: Int64?
  let readings: [Reading]

  struct Reading: Decodable, Equatable, Sendable {
    let at: Int64
    let usedPercent: Double
  }

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(label, 200)
    try startsAt.map(ReadBounds.time)
    try resetsAt.map(ReadBounds.time)
    try ReadBounds.count(readings, 96)
    try readings.forEach { try ReadBounds.time($0.at) }
    guard ([usedPercent] + readings.map(\.usedPercent)).allSatisfy({ $0.isFinite && $0 >= 0 }) else { throw PairingError.invalidData }
  }
}

/// Tokens by the phone's local day for 30 days (one count per named model, then the rest) and by hour for the last 7.
struct ReadTokenUsage: Decodable, Equatable, Sendable {
  let models: [String]
  let days: [Row]
  let hours: [Row]

  struct Row: Decodable, Equatable, Sendable {
    let date: String
    let tokens: [Int64]
  }

  func validate() throws {
    try ReadBounds.count(models, 3)
    try models.forEach { try ReadBounds.text($0, 200) }
    try ReadBounds.count(days, 30)
    try ReadBounds.count(hours, 7)
    guard days.allSatisfy({ $0.tokens.count == models.count + 1 }), hours.allSatisfy({ $0.tokens.count == 24 }),
          (days + hours).allSatisfy({ $0.date.utf8.count == 10 && $0.tokens.allSatisfy { $0 >= 0 } }) else { throw PairingError.invalidData }
  }
}
