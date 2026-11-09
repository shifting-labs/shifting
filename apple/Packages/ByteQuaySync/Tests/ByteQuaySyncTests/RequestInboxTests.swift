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
@testable import ByteQuaySync
import Foundation
import Testing

@Test func inboxCommitsCursorWithOnlyLiveRequestsForItsMac() throws {
  let now = Date(timeIntervalSince1970: 1_000_000)
  let mac = UUID()
  let live = try inboxDocument(mac: mac, expiresAt: now.addingTimeInterval(300))
  let other = try inboxDocument(mac: UUID(), expiresAt: now.addingTimeInterval(300))
  let expired = try inboxDocument(mac: mac, expiresAt: now)
  let snapshot = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac), kind: .macSnapshot,
                                   macID: mac, expiresAt: now.addingTimeInterval(300), payload: Data("status".utf8))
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

private func inboxDocument(mac: UUID, expiresAt: Date) throws -> CloudDocument {
  try CloudDocument(key: CloudDocument.key(.remoteRequest, id: UUID()), kind: .remoteRequest, macID: mac,
                    expiresAt: expiresAt, payload: Data("test-prompt".utf8))
}
