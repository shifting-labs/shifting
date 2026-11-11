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
@testable import ByteQuay
import ByteQuaySync
import Foundation
import Testing

@MainActor
struct ReadRetentionTests {
  @Test func historyExpiryKeepsOnlyTheConversationIdentityAndOtherActiveConversations() {
    let old = ReadConversation(id: UUID().uuidString, title: "Old chat", updatedAt: 1, expiresAt: 100, runningReplyID: nil)
    let pending = ReadConversation(id: UUID().uuidString, title: "Pending chat", updatedAt: 1, expiresAt: 200, runningReplyID: "pending")
    let index = ReadData.conversations(ReadConversations(version: 1, generatedAt: 1, conversations: [old, pending], truncated: false))
    guard case let .conversations(expired) = index.retainingDisplay(at: 100) else { Issue.record("Lost conversation index"); return }
    #expect(expired.conversations == [pending])
    let message = ReadMessage(id: "reply", kind: "REPLY", text: "Old display text", at: 1, truncated: false,
                              navigation: nil, references: nil, proposal: nil, result: nil, report: nil)
    let history = ReadData.messages(ReadMessages(version: 1, generatedAt: 1, conversation: old, messages: [message], truncated: false))
    #expect(history.retainingDisplay(at: 99) == history)
    guard case let .messages(cleaned) = history.retainingDisplay(at: 100) else { Issue.record("Lost conversation identity"); return }
    #expect(cleaned.messages.isEmpty && cleaned.conversation.id == old.id)
    #expect(ReadData.messages(cleaned).nextDisplayExpiry == nil)
  }

  @Test func terminalTaskCardExpiryDoesNotRemoveAnActiveTaskOrItsControlIdentity() {
    let old = ReadTaskResult(taskID: UUID().uuidString, title: "Completed", state: "COMPLETED", turnID: nil, text: nil,
                             updatedAt: 99, expiresAt: 1, cardExpiresAt: 100, readyForDelivery: nil, truncated: false)
    let active = ReadTaskResult(taskID: UUID().uuidString, title: "Active", state: "OPEN", turnID: nil, text: "Latest result",
                                updatedAt: 1, expiresAt: 200, cardExpiresAt: nil, readyForDelivery: nil, truncated: false)
    let page = ReadData.taskResults(ReadTaskResults(version: 1, generatedAt: 1, workspaceID: "workspace", results: [old, active], truncated: false))
    #expect(page.retainingDisplay(at: 99) == page)
    guard case let .taskResults(cleaned) = page.retainingDisplay(at: 100) else { Issue.record("Lost task page"); return }
    #expect(cleaned.results == [active])
  }

  @Test func recentCardsUseSourceDeadlineAcrossMacsRestartsAndLongerHistoryPreferences() throws {
    let suite = "ByteQuayTests.Retention.\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    let file = FileManager.default.temporaryDirectory.appending(path: suite).appending(path: "cards.json")
    defer {
      defaults.removePersistentDomain(forName: suite)
      try? FileManager.default.removeItem(at: file.deletingLastPathComponent())
    }
    let fixture = PRDetailFixture()
    let detail = try fixture.detail(["state": "closed", "cardExpiresAt": fixture.milliseconds + 1000])
    let deadline = try Date(timeIntervalSince1970: Double(#require(detail.cardExpiresAt)) / 1000)
    let closed = card(macID: UUID(), state: .closed, expiresAt: deadline)
    let open = card(macID: UUID(), state: .open, expiresAt: nil)
    let sources = try [closed.macID: SourceRevision(epoch: closed.macID, revision: 0), open.macID: SourceRevision(epoch: open.macID, revision: 0)]
    let cache = RecentCardsCache(file: file)
    cache.save([closed, open], scope: String(repeating: "a", count: 64), sources: sources, now: deadline.addingTimeInterval(-1))
    #expect(cache.load(scope: String(repeating: "a", count: 64), sources: sources, now: deadline.addingTimeInterval(-1)).count == 2)
    #expect(cache.load(scope: String(repeating: "a", count: 64), sources: sources, now: deadline).map(\.macID) == [open.macID])
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    store.recentDays = 90
    #expect(store.filteredPullRequests(section: .yours, now: deadline, from: [closed, open]).map(\.macID) == [open.macID])
    cache.save([closed, open], scope: String(repeating: "a", count: 64), sources: sources, now: deadline)
    let bytes = try Data(contentsOf: file)
    let cards = try #require((JSONSerialization.jsonObject(with: bytes) as? [String: Any])?["cards"] as? [[String: Any]])
    #expect(cards.count == 1 && cards.first?["macID"] as? String == open.macID.uuidString)
    let unverified = card(macID: UUID(), state: .closed, expiresAt: nil)
    #expect(!unverified.isRetained(at: deadline))
  }

  @Test func retainedRecentFileIsPrunedAtDeadlineWithoutRefreshingTheMac() async throws {
    let now = Date.now
    let scope = String(repeating: "a", count: 64)
    let suite = "ByteQuayTests.RecentExpiry.\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    let directory = FileManager.default.temporaryDirectory.appending(path: suite)
    let file = directory.appending(path: "cards.json")
    defer {
      defaults.removePersistentDomain(forName: suite)
      try? FileManager.default.removeItem(at: directory)
    }
    let macID = UUID()
    let closed = card(macID: macID, state: .closed, expiresAt: now.addingTimeInterval(3))
    let source = try SourceRevision(epoch: macID, revision: 0)
    var history = RecentHistory()
    history.confirmSource(source, macID: macID)
    history.record(closed, now: now, days: 90)
    defaults.set(90, forKey: "recentDays")
    try defaults.set(JSONEncoder().encode(history), forKey: "recentVisits")
    let cache = RecentCardsCache(file: file)
    cache.save([closed], scope: scope, sources: [macID: source], now: now)
    let store = AppStore(defaults: defaults, recentFile: file, attentionFile: nil)
    let timestamp = Int64(now.timeIntervalSince1970 * 1000)
    try store.replaceConnectedSnapshots([MacSnapshot(source: source, macID: macID, accountScope: scope, macName: "Example Mac", publishedAt: timestamp,
                                                     expiresAt: timestamp + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))], now: now)
    store.activateAttention(scope: scope, macIDs: [macID], sources: [macID: source])
    store.activateRecent(scope: scope, now: now)
    #expect(store.filteredPullRequests(section: .recent, now: now).count == 1)
    for _ in 0 ..< 60 where !store.pullRequests.isEmpty {
      try await Task.sleep(for: .milliseconds(100))
    }
    let cards = try #require((JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])?["cards"] as? [[String: Any]])
    #expect(cards.isEmpty)
    #expect(store.pullRequests.isEmpty)
    #expect(store.filteredPullRequests(section: .recent).isEmpty)
    store.clearConnectedData(clearHistory: true)
  }

  private func card(macID: UUID, state: PullRequestState, expiresAt: Date?) -> PullRequestSummary {
    PullRequestSummary(id: "42", macID: macID, workspaceID: "workspace", repository: "example/project", hostingAccountID: "1", provider: "GITHUB",
                       serverHost: "github.com", number: 7, title: "Recent change", author: "alex", reviewRequester: nil, requestedReviewers: [],
                       reviewRequested: false, isMine: true, isWatched: true, state: state, summary: "", checksSummary: "", headSHA: "",
                       updatedAt: Date(timeIntervalSince1970: 99), expiresAt: expiresAt)
  }
}
