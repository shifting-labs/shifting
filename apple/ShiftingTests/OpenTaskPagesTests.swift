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
import ShiftingSync
import Foundation
import Testing

struct OpenTaskPagesTests {
  private let studio = SampleData.studio
  private let travel = SampleData.travel

  @Test func mergesEachMacsPagesNewestFirstAndAsksOnlyForPagesThatExist() {
    let pages = [ReadAddress(macID: studio, query: .openTasks(page: 1, pageSize: 20, search: "reader")): page(1, ages: (1 ... 20).map(Double.init), total: 23),
                 ReadAddress(macID: studio, query: .openTasks(page: 2, pageSize: 20, search: "reader")): page(2, ages: [21, 22, 23], total: 23),
                 ReadAddress(macID: travel, query: .openTasks(page: 1, pageSize: 20, search: "reader")): page(1, ages: [4.5], total: 1, mac: "T")]
    let open = OpenTaskPages(macs: [studio, travel], pages: 3, search: "reader", shown: ["\(studio.uuidString)/\(SampleData.id(10))"]) { pages[$0] }
    // Studio's third page and Travel's second aren't there, so neither is asked for.
    #expect(open.addresses == [ReadAddress(macID: studio, query: .openTasks(page: 1, pageSize: 20, search: "reader")),
                               ReadAddress(macID: studio, query: .openTasks(page: 2, pageSize: 20, search: "reader")),
                               ReadAddress(macID: travel, query: .openTasks(page: 1, pageSize: 20, search: "reader"))])
    #expect(open.total == 24)
    // Studio's newest is already in its status; Travel's falls between Studio's by age.
    #expect(open.rows.prefix(5).map(\.task.line) == ["S2", "S3", "S4", "T4.5", "S5"])
    #expect(open.rows.count == 23)
  }

  @Test func asksForTheFirstPageUntilItAnswers() {
    let open = OpenTaskPages(macs: [studio], pages: 2, search: nil, shown: []) { _ in nil }
    #expect(open.addresses == [ReadAddress(macID: studio, query: .openTasks(page: 1, pageSize: 20, search: nil))])
    #expect(open.rows.isEmpty && open.total == 0)
  }

  @Test func theSampleIsSearchedOnThisIPhone() {
    let address = ReadAddress(macID: studio, query: .openTasks(page: 1, pageSize: 20, search: nil))
    let open = OpenTaskPages(macs: [studio], pages: 1, search: nil, shown: [], matching: "TASK 3") { $0 == address ? page(1, ages: [2, 3], total: 2) : nil }
    #expect(open.rows.map(\.task.line) == ["S3"] && open.total == 1)
  }

  @Test func aSearchKeepsTypedWordsWithinTheMacsBound() {
    #expect(OpenTaskPages.search("  plugin/storage\t ") == "plugin/storage")
    #expect(OpenTaskPages.search(" \n ") == nil)
    #expect(OpenTaskPages.search("a\u{0}b") == "ab")
    let long = OpenTaskPages.search(String(repeating: "é", count: 150))
    #expect(long.map { $0.utf8.count <= 200 && $0.allSatisfy { $0 == "é" } } == true)
    #expect(throws: Never.self) { try ReadQuery.openTasks(page: 1, pageSize: 20, search: long).validate() }
  }

  /// A page whose rows are `ages` hours old, each line naming its Mac and age.
  private func page(_ number: Int, ages: [Double], total: Int, mac: String = "S") -> ReadOpenTasks {
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    return ReadOpenTasks(version: 1, generatedAt: now, page: number, pageSize: 20, search: nil, tasks: ages.map { age in
      let hours = String(format: "%g", age)
      return ReadOpenTask(workspaceID: "app", taskID: SampleData.id(Int(age * 10)), title: "Task \(hours)", repository: "sample/app", agent: "Codex",
                          line: "\(mac)\(hours)", at: now - Int64(age * 3_600_000))
    }, total: total, hasNext: total > number * 20, truncated: false)
  }
}
