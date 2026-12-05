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
@testable import ShiftingSync
import Testing

@Test func inboxCommitsCursorWithOnlyLiveRequestsForItsMac() throws {
  let now = Date(timeIntervalSince1970: 1_000_000)
  let mac = UUID()
  let live = try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300))
  let other = try inboxDocument(mac: UUID(), expiresAt: now.addingTimeInterval(300))
  let expired = try inboxDocument(mac: mac, expiresAt: now)
  let snapshot = try pageDocument(CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot, mac: mac, expiresAt: now.addingTimeInterval(300))
  let empty = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac, now: now)
  let page = CloudDocumentPage(documents: [live, other, expired, snapshot], deletedKeys: [], cursor: Data([1]), moreComing: true)
  let updated = try empty.applying(page, now: now)
  #expect(updated.pendingKeys(now: now) == [live.key])
  #expect(updated.cursor == page.cursor)
  #expect(empty.cursor == nil)
  #expect(try RequestInbox.decode(updated.encoded(), accountScope: empty.accountScope, macID: mac, now: now) == updated)
  let json = try String(decoding: updated.encoded(), as: UTF8.self)
  #expect(!json.contains("test-prompt"))
  #expect(!json.contains("payload"))
  let removed = try updated.applying(CloudDocumentPage(documents: [], deletedKeys: [live.key], cursor: Data([2]), moreComing: false), now: now)
  #expect(removed.pendingKeys(now: now).isEmpty)
}

@Test func inboxRejectsOverflowWithoutAdvancingAndRebuildsStaleState() throws {
  let now = Date(timeIntervalSince1970: 1_000_000)
  let mac = UUID()
  let inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac, now: now)
  let documents = try (0 ..< 128).map { _ in try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(86400)) }
  let full = try inbox.applying(CloudDocumentPage(documents: documents, deletedKeys: [], cursor: Data([1]), moreComing: true), now: now)
  #expect(full.nextPageLimit(now: now) == 0)
  #expect(throws: PairingError.invalidData) {
    try full.applying(CloudDocumentPage(documents: [inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300))],
                                        deletedKeys: [], cursor: Data([2]), moreComing: false), now: now)
  }
  #expect(full.cursor == Data([1]))
  #expect(full.removing([documents[0].key]).nextPageLimit(now: now) == 1)
  #expect(throws: PairingError.invalidData) { try RequestInbox.decode(full.encoded(), accountScope: inbox.accountScope, macID: UUID(), now: now) }
  let rebuilt = try RequestInbox.decode(full.encoded(), accountScope: inbox.accountScope, macID: mac, now: now.addingTimeInterval(30 * 86400))
  #expect(rebuilt.cursor == nil)
  #expect(rebuilt.pendingKeys(now: now).isEmpty)
  #expect(full.pendingKeys(now: now.addingTimeInterval(86400)).isEmpty)
}

@Test func aSyncTakesRequestsOldestFirstAndUpToFourReadsNewestFirst() throws {
  let now = Date(timeIntervalSince1970: 1_000_000)
  let mac = UUID()
  let requests = try (0 ..< 9).map { try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300 + Double($0))) }
  // Home's background reads were asked first; a decision's task read, asked just now, goes before them.
  let reads = try (0 ..< 6).map {
    try pageDocument(CloudDocument.key(.readInterest, id: UUID()), kind: .readInterest, mac: mac, expiresAt: now.addingTimeInterval(200 + Double($0)))
  }
  let inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac, now: now)
    .applying(CloudDocumentPage(documents: reads + requests, deletedKeys: [], cursor: Data([1]), moreComing: false), now: now)
  #expect(inbox.candidateKeys(now: now) == requests.prefix(8).map(\.key) + reads.reversed().prefix(4).map(\.key))
  // A read that expired drops out rather than holding a place.
  #expect(inbox.candidateKeys(now: now.addingTimeInterval(204)) == requests.prefix(8).map(\.key) + [reads[5].key])
}

private func inboxDocument(mac: UUID, expiresAt: Date) throws -> CloudDocument {
  try pageDocument(CloudDocument.key(.remoteRequest, id: UUID()), kind: .remoteRequest, mac: mac, expiresAt: expiresAt)
}

/// A document as a zone's change feed returns it, whole, with a stand-in payload.
func pageDocument(_ key: String, kind: CloudDocument.Kind, mac: UUID, expiresAt: Date) throws -> CloudDocument {
  try CloudDocument(key: key, kind: kind, macID: mac, expiresAt: expiresAt, payload: Data([1]))
}

@Test func inboxResetsOnlyItsCursorAndContinuesFromTheBeginning() async throws {
  let now = Date.now
  let mac = UUID()
  let old = try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300))
  let new = try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300))
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac, now: now)
    .applying(CloudDocumentPage(documents: [old], deletedKeys: [], cursor: Data([9]), moreComing: false), now: now)
  let script = InboxPages([nil, CloudDocumentPage(documents: [new], deletedKeys: [], cursor: Data([1]), moreComing: false)])
  let result = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) })
  #expect(!result.moreComing)
  // The page brought the new request whole, so only the one from an earlier read needs reading by key.
  #expect(Array(result.documents.keys) == [new.key] && result.documents[new.key] == new)
  #expect(script.cursors == [Data([9]), nil])
  #expect(script.saved.first?.cursor == nil)
  #expect(script.saved.first?.pendingKeys(now: now) == [old.key])
  #expect(Set(inbox.pendingKeys(now: now)) == Set([old.key, new.key]))
  #expect(inbox.cursor == Data([1]))
}

@Test func inboxContinuesImmediatelyButStopsAtItsPageBudget() async throws {
  let script = InboxPages((1 ... 8).map { CloudDocumentPage(documents: [], deletedKeys: [], cursor: Data([UInt8($0)]), moreComing: true) })
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: UUID())
  let moreChanges = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) }).moreComing
  #expect(moreChanges)
  #expect(script.cursors == [nil, Data([1]), Data([2]), Data([3])])
  #expect(script.saved.count == 4)
  #expect(inbox.cursor == Data([4]))
}

@Test func inboxKeepsCommittedPagesWhenALaterFetchFails() async throws {
  let mac = UUID()
  let command = try inboxDocument(mac: mac, expiresAt: .now.addingTimeInterval(300))
  let script = InboxPages([CloudDocumentPage(documents: [command], deletedKeys: [], cursor: Data([1]), moreComing: true)], failFetchAt: 1)
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac)
  await #expect(throws: InboxPages.Failure.self) {
    _ = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) })
  }
  #expect(inbox.cursor == Data([1]))
  #expect(inbox.pendingKeys() == [command.key])
  #expect(script.saved.count == 1)
}

@Test func inboxDoesNotAdvanceWhenItsCheckpointCannotBeSaved() async throws {
  let script = InboxPages([CloudDocumentPage(documents: [], deletedKeys: [], cursor: Data([1]), moreComing: false)], failSaveAt: 0)
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: UUID())
  let original = inbox
  await #expect(throws: InboxPages.Failure.self) {
    _ = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) })
  }
  #expect(inbox == original)
  #expect(script.saved.isEmpty)
}

@Test func inboxDoesNotScheduleCatchUpWhenPendingWorkFillsItsCapacity() async throws {
  let mac = UUID()
  let documents = try (0 ..< 128).map { _ in try inboxDocument(mac: mac, expiresAt: .now.addingTimeInterval(300)) }
  let script = InboxPages([
    CloudDocumentPage(documents: Array(documents.prefix(100)), deletedKeys: [], cursor: Data([1]), moreComing: true),
    CloudDocumentPage(documents: Array(documents.suffix(28)), deletedKeys: [], cursor: Data([2]), moreComing: true),
  ])
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac)
  let moreChanges = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) }).moreComing
  #expect(!moreChanges)
  #expect(inbox.pendingKeys().count == 128)
  #expect(script.saved.count == 2)
  let full = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) }).moreComing
  #expect(!full)
  #expect(script.cursors.count == 2)
}

@Test func inboxDoesNotLoopWhenAnEmptyCursorCannotBeFetched() async throws {
  let script = InboxPages([nil])
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: UUID())
  let moreChanges = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) }).moreComing
  #expect(!moreChanges)
  #expect(script.cursors.count == 1)
}

@Test func inboxRejectsContinuationWithoutCursorProgress() async throws {
  let page = CloudDocumentPage(documents: [], deletedKeys: [], cursor: Data([1]), moreComing: true)
  let script = InboxPages([page, page])
  var inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: UUID())
  await #expect(throws: CloudKitConnectionError.invalidCloudData) {
    _ = try await inbox.refresh(fetch: { try script.fetch($0, limit: $1) }, save: { try script.save($0) })
  }
  #expect(script.saved.count == 1)
  #expect(inbox.cursor == Data([1]))
}

/// Sendable closures exercise the production checkpoint boundary; the lock protects their observations.
private final class InboxPages: @unchecked Sendable {
  enum Failure: Error { case interrupted }
  private let lock = NSLock()
  private let pages: [CloudDocumentPage?]
  private let failFetchAt: Int?
  private let failSaveAt: Int?
  private var requested: [Data?] = []
  private var committed: [RequestInbox] = []

  init(_ pages: [CloudDocumentPage?], failFetchAt: Int? = nil, failSaveAt: Int? = nil) {
    self.pages = pages
    self.failFetchAt = failFetchAt
    self.failSaveAt = failSaveAt
  }

  var cursors: [Data?] {
    lock.withLock { requested }
  }

  var saved: [RequestInbox] {
    lock.withLock { committed }
  }

  func fetch(_ cursor: Data?, limit: Int) throws -> CloudDocumentPage? {
    try lock.withLock {
      let index = requested.count
      requested.append(cursor)
      guard index != failFetchAt, index < pages.count, (1 ... 100).contains(limit) else { throw Failure.interrupted }
      return pages[index]
    }
  }

  func save(_ inbox: RequestInbox) throws {
    try lock.withLock {
      guard committed.count != failSaveAt else { throw Failure.interrupted }
      committed.append(inbox)
    }
  }
}

@Test func inboxBoundsSenderExpiryAndKeepsUnreadableCommandKeys() throws {
  let now = Date(timeIntervalSince1970: 1_000_000)
  let mac = UUID()
  let farFuture = try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(365 * 86400))
  let request = CloudDocument.key(.remoteRequest, id: UUID())
  let read = CloudDocument.key(.readInterest, id: UUID())
  let receipt = CloudDocument.key(.remoteReceipt, id: UUID())
  let page = CloudDocumentPage(documents: [farFuture], deletedKeys: [], unreadableKeys: [request, read, receipt],
                               cursor: Data([1]), moreComing: false)
  let inbox = try RequestInbox(accountScope: String(repeating: "a", count: 64), macID: mac, now: now).applying(page, now: now)
  #expect(Set(inbox.pendingKeys(now: now)) == Set([farFuture.key, request, read]))
  #expect(inbox.pendingKeys(now: now.addingTimeInterval(331)).sorted() == [farFuture.key, request].sorted())
  #expect(inbox.pendingKeys(now: now.addingTimeInterval(86400 + 31)).isEmpty)
}

@Test func inboxFetchFailuresDropOnlyMalformedRecordsAndStopOnAccountChange() throws {
  #expect(try !RequestInbox.keepsKey(after: CloudKitConnectionError.invalidCloudData))
  #expect(try RequestInbox.keepsKey(after: CloudKitConnectionError.unsupportedVersion))
  #expect(try RequestInbox.keepsKey(after: CloudKitConnectionError.temporarilyUnavailable))
  #expect(try RequestInbox.keepsKey(after: CloudKitConnectionError.connectionFailed))
  #expect(throws: CloudKitConnectionError.accountChanged) { try RequestInbox.keepsKey(after: CloudKitConnectionError.accountChanged) }
  #expect(throws: CancellationError.self) { try RequestInbox.keepsKey(after: CancellationError()) }
}
