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

extension ReadData {
  var nextDisplayExpiry: Int64? {
    switch self {
    case let .task(detail): detail.latestResult?.expiresAt
    case let .taskResults(page): (page.results.filter { $0.text != nil }.map(\.expiresAt) + page.results.compactMap(\.cardExpiresAt)).min()
    case let .pullRequests(page): page.pullRequests.compactMap(\.expiresAt).min()
    case let .conversations(page): page.conversations.map(\.expiresAt).min()
    case let .messages(page): page.messages.isEmpty ? nil : page.conversation.expiresAt
    default: nil
    }
  }

  func retainingDisplay(at now: Int64) -> Self {
    switch self {
    case var .task(detail):
      if let result = detail.latestResult, result.expiresAt <= now {
        detail.latestResult = nil
      }
      return .task(detail)
    case var .taskResults(page):
      page.results = page.results.filter { $0.cardExpiresAt.map { $0 > now } ?? true }.map { result in
        var value = result
        if value.expiresAt <= now {
          value.text = nil
        }
        return value
      }
      return .taskResults(page)
    case var .pullRequests(page):
      page.pullRequests.removeAll { $0.expiresAt.map { $0 <= now } ?? false }
      return .pullRequests(page)
    case var .conversations(page):
      page.conversations.removeAll { $0.expiresAt <= now }
      return .conversations(page)
    case var .messages(page):
      if page.conversation.expiresAt <= now {
        page.messages = []
      }
      return .messages(page)
    default: return self
    }
  }
}
