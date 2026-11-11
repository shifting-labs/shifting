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
struct RecentCardsCacheTests {
  @Test func cardsRestoreOnlyForVerifiedScopeAndMacWithoutActionAuthority() throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let file = directory.appending(path: "cards.json")
    let suite = "RecentCards.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { try? FileManager.default.removeItem(at: directory); defaults.removePersistentDomain(forName: suite) }
    let scope = String(repeating: "a", count: 64)
    let card = PreviewContent(now: .now).pullRequests[0]
    var history = RecentHistory()
    try history.confirmSource(SourceRevision(epoch: card.macID, revision: 0), macID: card.macID)
    history.record(card, now: .now.addingTimeInterval(-1), days: 14)
    try defaults.set(JSONEncoder().encode(history), forKey: "recentVisits")
    let cache = RecentCardsCache(file: file)
    try cache.save([card], scope: scope, sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)])
    #expect(cache.load(scope: String(repeating: "b", count: 64), sources: [:]).isEmpty)
    let restored = try #require(try cache.load(scope: scope, sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)]).first)
    #expect(restored.headSHA.isEmpty && restored.summary.isEmpty && restored.requestedReviewers.isEmpty)
    let store = AppStore(defaults: defaults, recentFile: file)
    #expect(store.pullRequests.isEmpty)
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: card.macID, accountScope: scope, macName: "Test Mac", publishedAt: now,
                                   expiresAt: now + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot])
    #expect(store.pullRequests.isEmpty)
    try store.activateAttention(scope: scope, macIDs: [card.macID], sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)])
    store.activateRecent(scope: scope)
    #expect(store.filteredPullRequests(section: .recent).map(\.scopedID) == [card.scopedID])
    store.removeSavedData(macID: card.macID)
    #expect(try cache.load(scope: scope, sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)]).isEmpty)
    #expect(store.filteredPullRequests(section: .recent).isEmpty)
  }

  @Test func staleCardsArePhysicallyPrunedAndPreviewNeverReplacesRealCards() throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let file = directory.appending(path: "cards.json")
    let suite = "RecentCards.\(UUID())"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { try? FileManager.default.removeItem(at: directory); defaults.removePersistentDomain(forName: suite) }
    let scope = String(repeating: "a", count: 64)
    let card = PreviewContent(now: .now).pullRequests[0]
    let cache = RecentCardsCache(file: file)
    try cache.save([card], scope: scope, sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)])
    let original = try Data(contentsOf: file)
    let store = AppStore(defaults: defaults, recentFile: file)
    store.enterPreview()
    store.visit(store.pullRequests[0])
    store.clearRecent()
    #expect(try Data(contentsOf: file) == original)
    store.exitPreview()
    try store.activateAttention(scope: scope, macIDs: [card.macID], sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)])
    store.activateRecent(scope: scope)
    #expect(try cache.load(scope: scope, sources: [card.macID: SourceRevision(epoch: card.macID, revision: 0)]).isEmpty)
  }
}
