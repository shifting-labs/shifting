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
import ByteQuaySync
import Testing

@Test func budgetAdmitsReplacementsAndRejectsGrowthPastContentCap() throws {
  #expect(try BudgetPolicy.admitting(currentBytes: 749_999_999, withBytes: 1) == 750_000_000)
  #expect(try BudgetPolicy.admitting(currentBytes: 750_000_000, replacingBytes: 100, withBytes: 50) == 749_999_950)
  #expect(throws: BudgetError.limitExceeded) {
    try BudgetPolicy.admitting(currentBytes: 750_000_000, withBytes: 1)
  }
}

@Test func budgetRejectsOverflowAndInvalidAccounting() {
  #expect(throws: BudgetError.overflow) {
    try BudgetPolicy.admitting(currentBytes: .max, withBytes: 1)
  }
  #expect(throws: BudgetError.negativeByteCount) {
    try BudgetPolicy.admitting(currentBytes: 10, withBytes: -1)
  }
  #expect(throws: BudgetError.invalidReplacement) {
    try BudgetPolicy.admitting(currentBytes: 10, replacingBytes: 11, withBytes: 0)
  }
}
