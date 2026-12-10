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
@testable import Shifting
import Testing

/// A repository Add finds says its visibility, its owner when that isn't you, and its last push, in days and weeks as GitHub says them.
@Test func aFoundRepositoryLineSaysItsVisibilityOwnerAndLastPush() throws {
  let calendar = Calendar.current
  let now = try #require(calendar.date(bySettingHour: 12, minute: 0, second: 0, of: Date()))
  func found(_ visibility: String, yours: Bool, daysAgo days: Int?) throws -> ReadFoundRepository {
    let pushed = try days.map { try #require(calendar.date(byAdding: .day, value: -$0, to: now)) }
    return ReadFoundRepository(repositoryID: 7, fullName: "example-org/site-api", owner: "example-org", description: nil, visibility: visibility, yours: yours,
                               workspaceID: nil, pushedAt: pushed.map { Int64($0.timeIntervalSince1970 * 1000) })
  }
  #expect(try AddRepositoryPage.line(found("public", yours: true, daysAgo: 2), now: now) == "Public · updated 2 days ago")
  #expect(try AddRepositoryPage.line(found("private", yours: false, daysAgo: 21), now: now) == "Private · example-org · updated 3 weeks ago")
  #expect(try AddRepositoryPage.line(found("internal", yours: false, daysAgo: 0), now: now) == "Internal · example-org · updated today")
  #expect(try AddRepositoryPage.line(found("private", yours: true, daysAgo: nil), now: now) == "Private")
}
