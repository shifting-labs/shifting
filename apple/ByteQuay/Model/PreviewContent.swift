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

struct PreviewContent {
  let workItems: [WorkItemSummary]

  init(now _: Date) {
    let studio = SampleData.studio
    let travel = SampleData.travel
    workItems = [
      WorkItemSummary(
        id: "item-search", macID: studio, title: "Make search results easier to scan", repository: "sample/app",
        summary: "Group search results by repository and keep the selected row visible when navigating with the keyboard.",
        sourceLabel: "GitHub issue #58", statusLabel: "Ready to start", source: .github, ref: "#58", author: "jules", labels: ["feature"], comments: 2
      ),
      WorkItemSummary(
        id: "item-cache", macID: travel, title: "Document the cache refresh behavior", repository: "sample/app",
        summary: "Explain when data is refreshed and how people can request a fresh copy while working offline.",
        sourceLabel: "Private work item", statusLabel: "Open", source: .local, ref: nil, author: nil, labels: [], comments: nil
      ),
    ]
  }
}
