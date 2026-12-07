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
import Observation
import os
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
struct CompanionReadServiceTests {
  @Test func anOlderSourceCannotRefillDeletedCacheEvenWithTheNewRequestID() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    let newer = try SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 1)
    service.adoptSource(newer, macID: f.mac.id)
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    try await f.publish(status: .ok, source: newer)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
  }

  /// A read's request says when it was made, when iCloud had it and when its Mac's answer came; a page that leaves forgets it.
  @Test func aReadRecordsWhereItsRequestIs() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    let address = ReadAddress(macID: f.mac.id, query: .catalog)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.progress[address]?.askedAt == f.now && service.progress[address]?.inICloudAt != nil && service.progress[address]?.answeredAt == nil)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.progress[address]?.answeredAt != nil)
    await service.release(.catalog, macID: f.mac.id, via: f.cloud)
    #expect(service.progress[address] == nil)
  }

  /// Step details that another build saved leave the disk a day after they were read, as every saved read does, although this
  /// build reads none.
  @Test func savedStepDetailsLeaveTheDiskADayAfterTheyWereRead() throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    func save(step: Int64, readAt: Date) throws -> UUID {
      let timestamp = Int64(readAt.timeIntervalSince1970 * 1000)
      let query = ReadQuery.taskStep(workspaceID: "workspace", taskID: UUID().uuidString, turnID: UUID().uuidString, step: step)
      let interest = try ReadInterest(grantID: f.grant.grantID, phoneID: f.phone.id, destinationMacID: f.mac.id, accountScope: f.scope, createdAt: timestamp,
                                      expiresAt: timestamp + 300_000, query: query)
      let projection = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0),
                                          interest: interest, generatedAt: timestamp, status: .ok, data: Data("{}".utf8))
      let signed = try f.mac.sign(payload: projection.encoded(), purpose: .readProjection)
      let stored = try JSONSerialization.data(withJSONObject: ["interest": JSONSerialization.jsonObject(with: interest.encoded()),
                                                               "projection": JSONSerialization.jsonObject(with: signed.encoded())])
      let id = try interest.cacheID
      cache.save(stored, documentID: id, scope: f.scope)
      return id
    }
    let old = try save(step: 1, readAt: f.now.addingTimeInterval(-86400))
    let recent = try save(step: 2, readAt: f.now.addingTimeInterval(-3600))
    let now = f.now
    let service = f.service(clock: { now })
    defer { service.suspend() }
    #expect(cache.load(documentID: old, scope: f.scope) == nil && cache.load(documentID: recent, scope: f.scope) != nil)
  }

  @Test func activationRemovesCacheWithOverflowingRetentionDeadline() throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let timestamp = Int64(f.now.timeIntervalSince1970 * 1000)
    let interest = try ReadInterest(grantID: f.grant.grantID, phoneID: f.phone.id, destinationMacID: f.mac.id,
                                    accountScope: f.scope, createdAt: timestamp, expiresAt: timestamp + 300_000, query: .catalog)
    let projection = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), interest: interest, generatedAt: Int64.max - 900_000, status: .unavailable)
    let signed = try f.mac.sign(payload: projection.encoded(), purpose: .readProjection)
    let stored = try JSONSerialization.data(withJSONObject: ["interest": JSONSerialization.jsonObject(with: interest.encoded()),
                                                             "projection": JSONSerialization.jsonObject(with: signed.encoded())])
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let id = try interest.cacheID
    try cache.save(stored, documentID: id, scope: f.scope)
    let service = f.service()
    defer { service.suspend() }
    #expect(cache.load(documentID: id, scope: f.scope) == nil)
    #expect(service.states.isEmpty)
  }

  @Test func cachedViewExpiresAt24HoursWithoutLoadAndActivationRemovesItsFile() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    defer { service.suspend() }
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let id = try ReadQuery.catalog.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let writes = await f.cloud.writes.count
    time.withLock { $0 = f.now.addingTimeInterval(86399.999) }
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    time.withLock { $0 = f.now.addingTimeInterval(86400) }
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    // Foreground activation cleans files even when the account has not changed.
    service.activate(accountScope: f.scope)
    #expect(cache.load(documentID: id, scope: f.scope) == nil)
    #expect(service.states[ReadAddress(macID: f.mac.id, query: .catalog)]?.data == nil)
    #expect(await f.cloud.writes.count == writes)
  }

  @Test func idleCacheTimerUpdatesObserversAndPreservesPendingRefresh() async throws {
    // A day old but for two minutes of real time, so a slow machine's setup never reaches its expiry; the service's clock stands two
    // seconds short of it while the view loads, and moves past it before the sweep, set for two seconds out, runs. Two minutes ahead of
    // real time, the clock still finds the refresh's request, good for five, current.
    let f = try ReadServiceFixture(now: Date.now.addingTimeInterval(-86400 + 120))
    defer { f.clean() }
    let generatedAt = f.now
    let original = f.service(clock: { generatedAt })
    await original.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await original.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    original.suspend()
    let expiry = f.now.addingTimeInterval(86400)
    let time = OSAllocatedUnfairLock(initialState: expiry.addingTimeInterval(-2))
    let service = f.service(clock: { time.withLock { $0 } })
    defer { service.suspend() }
    let refreshAt = Date.now
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: refreshAt)
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    #expect(service.state(.catalog, macID: f.mac.id).isWaiting)
    let observed = OSAllocatedUnfairLock(initialState: false)
    withObservationTracking { _ = service.state(.catalog, macID: f.mac.id) } onChange: {
      observed.withLock { $0 = true }
    }
    let writes = await f.cloud.writes
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let id = try ReadQuery.catalog.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    time.withLock { $0 = expiry.addingTimeInterval(1) }
    #expect(await waitUntil { cache.load(documentID: id, scope: f.scope) == nil })
    #expect(observed.withLock { $0 })
    #expect(service.states[ReadAddress(macID: f.mac.id, query: .catalog)]?.data == nil)
    #expect(service.state(.catalog, macID: f.mac.id).isWaiting)
    #expect(cache.load(documentID: id, scope: f.scope) == nil)
    #expect(await f.cloud.writes == writes)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud)
    #expect(await f.cloud.writes == writes)
    try await f.publish(status: .ok, now: .now)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud)
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting)
  }

  @Test func activationPrunesUnopenedExpiredFilesAndKeepsAnotherMacCache() async throws {
    let f = try ReadServiceFixture()
    let second = try ReadServiceFixture(phone: f.phone, directory: f.directory, now: f.now.addingTimeInterval(3600))
    defer { f.clean() }
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    for fixture in [f, second] {
      try service.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: fixture.mac.id)
      await service.load(.catalog, grant: fixture.grant, phone: fixture.phone, via: fixture.cloud, now: fixture.now)
      try await fixture.publish(status: .ok)
      await service.load(.catalog, grant: fixture.grant, phone: fixture.phone, via: fixture.cloud, now: fixture.now)
    }
    service.suspend()
    time.withLock { $0 = f.now.addingTimeInterval(86400) }
    let restarted = f.service(clock: { time.withLock { $0 } })
    defer { restarted.suspend() }
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let oldID = try ReadQuery.catalog.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    let newerID = try ReadQuery.catalog.cacheID(accountScope: second.scope, macID: second.mac.id, phoneID: second.phone.id)
    #expect(cache.load(documentID: oldID, scope: f.scope) == nil)
    #expect(cache.load(documentID: newerID, scope: f.scope) != nil)
    try restarted.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: second.mac.id)
    await restarted.load(.catalog, grant: second.grant, phone: second.phone, via: second.cloud, now: f.now.addingTimeInterval(86400))
    #expect(restarted.state(.catalog, macID: second.mac.id).data != nil)
    #expect(restarted.state(.catalog, macID: second.mac.id).isCached)
  }

  @Test func resultExpiryAppliesWithoutRefreshAndDeletesRawCacheOnRestore() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    let query = ReadQuery.taskResults(workspaceID: "workspace")
    let taskID = UUID().uuidString
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok, data: f.resultData(expiresAt: f.now.addingTimeInterval(60), taskID: taskID))
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let id = try query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    #expect(cache.load(documentID: id, scope: f.scope) != nil)
    let writes = await f.cloud.writes.count
    time.withLock { $0 = f.now.addingTimeInterval(60) }
    guard case let .taskResults(expired) = service.state(query, macID: f.mac.id).data else { Issue.record("Task identity lost"); return }
    #expect(expired.results[0].text == nil && expired.results[0].taskID == taskID)
    #expect(await f.cloud.writes.count == writes)
    // Restart discards the original signed payload instead of extending its embedded body deadline.
    let restored = f.service(clock: { time.withLock { $0 } })
    #expect(cache.load(documentID: id, scope: f.scope) == nil)
    await restored.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(60))
    #expect(restored.state(query, macID: f.mac.id).data == nil)
    service.suspend(); restored.suspend()
  }

  @Test func resultThatExpiresDuringDeliveryNeverEntersTheCache() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    let query = ReadQuery.taskResults(workspaceID: "workspace")
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok, data: f.resultData(expiresAt: f.now.addingTimeInterval(1)))
    time.withLock { $0 = f.now.addingTimeInterval(1) }
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(query, macID: f.mac.id).data == nil)
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let id = try query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    #expect(cache.load(documentID: id, scope: f.scope) == nil)
    service.suspend()
  }

  @Test func activeServicePurgesExpiredSignedBodyWithoutAnotherCloudRead() async throws {
    let f = try ReadServiceFixture(now: .now)
    defer { f.clean() }
    // The service's clock stays put while the result loads, however long that takes, so it is still showing when the cache is checked;
    // then it moves past the result's expiry, which the sweep, already set for three seconds out, finds when it runs.
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    defer { service.suspend() }
    let query = ReadQuery.taskResults(workspaceID: "workspace")
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok, data: f.resultData(expiresAt: f.now.addingTimeInterval(3)))
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let id = try query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    #expect(cache.load(documentID: id, scope: f.scope) != nil)
    let writes = await f.cloud.writes.count
    time.withLock { $0 = f.now.addingTimeInterval(4) }
    #expect(await waitUntil { cache.load(documentID: id, scope: f.scope) == nil })
    guard case let .taskResults(value) = service.state(query, macID: f.mac.id).data else { Issue.record("Task identity lost"); return }
    #expect(value.results[0].text == nil)
    #expect(await f.cloud.writes.count == writes)
  }

  @Test func assistantHistoryCannotSurviveItsSourceInactivityDeadlineInMemoryOrOnDisk() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let time = OSAllocatedUnfairLock(initialState: f.now)
    let service = f.service(clock: { time.withLock { $0 } })
    let id = UUID().uuidString
    let query = ReadQuery.messages(conversationID: id, limit: 50)
    let timestamp = Int64(f.now.timeIntervalSince1970 * 1000)
    let body: [String: Any] = ["version": 1, "generatedAt": timestamp, "truncated": false,
                               "conversation": ["id": id, "title": "Chat", "updatedAt": timestamp - 604_740_000, "expiresAt": timestamp + 60000],
                               "messages": [["id": "reply", "kind": "REPLY", "text": "Old Assistant display", "at": timestamp - 604_740_000, "truncated": false]]]
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok, data: JSONSerialization.data(withJSONObject: body))
    await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    time.withLock { $0 = f.now.addingTimeInterval(59) }
    let restored = f.service(clock: { time.withLock { $0 } })
    await restored.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(59))
    guard case let .messages(before) = restored.state(query, macID: f.mac.id).data else { Issue.record("Expected cached history"); return }
    #expect(before.messages.count == 1 && restored.state(query, macID: f.mac.id).isCached)
    time.withLock { $0 = f.now.addingTimeInterval(60) }
    guard case let .messages(after) = restored.state(query, macID: f.mac.id).data else { Issue.record("Lost conversation identity"); return }
    #expect(after.messages.isEmpty && after.conversation.id == id)
    let restarted = f.service(clock: { time.withLock { $0 } })
    let cache = CompanionSnapshotCache(directory: f.directory.appending(path: "views"))
    let cacheID = try query.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id)
    #expect(cache.load(documentID: cacheID, scope: f.scope) == nil)
    service.suspend(); restored.suspend(); restarted.suspend()
  }

  @Test func aLinkAnswerInTimeNeedsNoICloudAndAReadItLeavesUnansweredGoesToICloudOnce() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) { message, _ in
      guard case let .interest(signed) = message else { return nil }
      return try? f.answer(signed).2
    }
    #expect(await f.cloud.writes.isEmpty)
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting && service.state(.catalog, macID: f.mac.id).generatedAt == f.now)
    // An answer signed by another key is no answer: the read waits, and the next try goes to iCloud.
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(30)) { message, _ in
      guard case let .interest(signed) = message else { return nil }
      return try? f.answer(signed, signer: DeviceIdentity()).2
    }
    #expect(await f.cloud.writes.isEmpty)
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(60)) { _, _ in nil }
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(61)) { _, _ in
      Issue.record("A read already in iCloud is not sent by the link again")
      return nil
    }
    #expect(await f.cloud.writes.count == 1)
    try await f.publish(status: .ok, now: f.now.addingTimeInterval(62))
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(63))
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now.addingTimeInterval(62))
    #expect(await f.cloud.writes.count == 1)
  }

  @Test func aReadSentToICloudBeforeTheLinkCameUpIsAnsweredByItOnce() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    // At launch the first reads go to iCloud, where the Mac hasn't answered yet.
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    await service.load(.conversations, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(await f.cloud.writes.count == 2 && service.state(.catalog, macID: f.mac.id).isWaiting)
    // The link comes up: the next look asks the Mac over it, and the copy in iCloud is withdrawn.
    let answered = f.now.addingTimeInterval(3)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: answered) { message, _ in
      guard case let .interest(signed) = message else { return nil }
      return try? f.answer(signed, now: answered).2
    }
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting && service.state(.catalog, macID: f.mac.id).generatedAt == answered)
    let catalogInterest = try CloudDocument.key(.readInterest, id: ReadQuery.catalog.cacheID(accountScope: f.scope, macID: f.mac.id, phoneID: f.phone.id))
    let documents = await f.cloud.documents
    #expect(documents[catalogInterest] == nil && documents.count == 1)
    // A link that doesn't answer in time leaves the read in iCloud, and isn't asked again.
    await service.load(.conversations, grant: f.grant, phone: f.phone, via: f.cloud, now: answered) { _, _ in nil }
    await service.load(.conversations, grant: f.grant, phone: f.phone, via: f.cloud, now: answered.addingTimeInterval(3)) { _, _ in
      Issue.record("A read the link already left unanswered is not offered to it again")
      return nil
    }
    #expect(await f.cloud.writes.count == 2)
    #expect(await f.cloud.documents.count == 1)
  }

  @Test func manualRefreshBypassesCompletedThrottleButKeepsThePendingRequest() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(1))
    #expect(await f.cloud.writes.count == 1)

    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(2), forceRefresh: true)
    #expect(await f.cloud.writes.count == 2)
    #expect(service.state(.catalog, macID: f.mac.id).isWaiting)
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(3), forceRefresh: true)
    #expect(await f.cloud.writes.count == 2)
    try await f.publish(status: .ok, now: f.now.addingTimeInterval(4))
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(5), forceRefresh: true)
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting)
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now.addingTimeInterval(4))
  }

  @Test func waitingRetriesKeepExactInterestAndRejectPriorAttemptResponse() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(1))
    #expect(await f.cloud.writes.count == 1)
    #expect(service.state(.catalog, macID: f.mac.id).isWaiting)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(2))
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    #expect(service.state(.catalog, macID: f.mac.id).sourceGrant == f.grant)
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(23))
    let writes = await f.cloud.writes
    #expect(writes.count == 2 && writes[0].key == writes[1].key && writes[0].payload != writes[1].payload)
    #expect(service.state(.catalog, macID: f.mac.id).isWaiting)
    // The old projection still in CloudKit is not accepted for the second attempt.
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now)
    try await f.publish(status: .ok, now: f.now.addingTimeInterval(24))
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(25))
    #expect(!service.state(.catalog, macID: f.mac.id).isWaiting)
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now.addingTimeInterval(24))
  }

  @Test func replacementGrantCannotRebindPriorReadOrPendingInterest() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    var data = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(f.grant)) as? [String: Any])
    data["grantID"] = UUID().uuidString
    let replacement = try JSONDecoder().decode(PairingGrant.self, from: JSONSerialization.data(withJSONObject: data))
    await service.load(.catalog, grant: replacement, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(1))
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    #expect(service.state(.catalog, macID: f.mac.id).sourceGrant == nil)
    let writes = await f.cloud.writes
    #expect(writes.count == 2)
    let interest = try ReadInterest.decode(SignedPayload.decode(#require(writes.last).payload).payload)
    #expect(interest.grantID == replacement.grantID)
  }

  @Test func signatureFailureNeverReplacesValidDataAndUnavailableSurvivesRestart() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok, signer: DeviceIdentity())
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    #expect(service.state(.catalog, macID: f.mac.id).message != nil)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(service.state(.catalog, macID: f.mac.id).data != nil)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(21))
    try await f.publish(status: .unavailable, now: f.now.addingTimeInterval(22))
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(23))
    #expect(service.state(.catalog, macID: f.mac.id).isUnavailable)
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    let restored = f.service()
    await restored.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(60))
    #expect(restored.state(.catalog, macID: f.mac.id).isUnavailable)
    #expect(restored.state(.catalog, macID: f.mac.id).data == nil)
  }

  @Test func failedFirstReadShowsRetryWithoutInventingDataOrFreshness() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .failed)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let state = service.state(.catalog, macID: f.mac.id)
    #expect(state.data == nil && state.generatedAt == nil && state.sourceGrant == nil)
    #expect(state.message != nil && !state.isWaiting && !state.isUnavailable)
  }

  @Test(arguments: [false, true]) func cancelledRefreshPreservesReceivedDataWithoutShowingFailure(wrappedError: Bool) async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let received = service.state(.catalog, macID: f.mac.id)
    #expect(received.data != nil && received.message == nil && !received.isCached)

    await f.cloud.pauseNextWrite(failure: wrappedError ? .connectionFailed : nil)
    let loading = Task { await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(21)) }
    await f.cloud.waitForWrite()
    loading.cancel()
    await f.cloud.resumeWrite()
    await loading.value
    let cancelled = service.state(.catalog, macID: f.mac.id)
    #expect(cancelled.data == received.data && cancelled.generatedAt == received.generatedAt && cancelled.sourceGrant == received.sourceGrant)
    #expect(cancelled.message == nil && !cancelled.isWaiting && !cancelled.isUnavailable && !cancelled.isCached)

    await service.release(.catalog, macID: f.mac.id, via: f.cloud)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(22))
    try await f.publish(status: .ok, now: f.now.addingTimeInterval(23))
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(24))
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now.addingTimeInterval(23))
    #expect(service.state(.catalog, macID: f.mac.id).message == nil)
  }

  @Test func aReadSomeoneWaitsOnTakesABackgroundReadsSlotAndNoReadWaitsForever() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    let background = (0 ..< 9).map { _ in ReadQuery.task(workspaceID: "workspace", taskID: UUID().uuidString) }
    for (index, query) in background.prefix(8).enumerated() {
      await service.load(query, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(Double(index) / 10), background: true)
    }
    let first = try #require(await f.cloud.writes.first)
    #expect(await f.cloud.writes.count == 8)
    // A ninth background read waits for a slot, so its view asks again in seconds rather than a whole interval later.
    await service.load(background[8], grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(1), background: true)
    #expect(await f.cloud.writes.count == 8)
    #expect(service.state(background[8], macID: f.mac.id).isWaiting)

    // A decision's task read goes out at once, in place of the least recently touched background read.
    let decision = ReadQuery.task(workspaceID: "workspace", taskID: UUID().uuidString)
    await service.load(decision, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(2))
    #expect(await f.cloud.writes.count == 9)
    #expect(await waitUntil { await f.cloud.documents[first.key] == nil })
    await service.load(background[0], grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(3), background: true)
    #expect(await f.cloud.writes.count == 9)

    // An answered read holds no slot, so the waiting one goes out on its next try.
    try await f.publish(status: .failed, now: f.now.addingTimeInterval(4))
    await service.load(decision, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(5))
    #expect(!service.state(decision, macID: f.mac.id).isWaiting)
    await service.load(background[8], grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(6), background: true)
    #expect(await f.cloud.writes.count == 10)
  }

  @Test func leavingAViewWithdrawsItsReadEvenFromACancelledTask() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let interest = try #require(await f.cloud.writes.last)
    #expect(await f.cloud.documents[interest.key] != nil)
    let leaving = Task {
      try? await Task.sleep(for: .seconds(60))
      await service.release(.catalog, macID: f.mac.id, via: f.cloud)
    }
    leaving.cancel()
    await leaving.value
    #expect(await f.cloud.documents[interest.key] == nil)
  }

  @Test func uncancelledCloudFailureStillShowsRetry() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await f.cloud.pauseNextWrite(failure: .connectionFailed)
    let loading = Task { await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) }
    await f.cloud.waitForWrite()
    await f.cloud.resumeWrite()
    await loading.value
    let failed = service.state(.catalog, macID: f.mac.id)
    #expect(failed.message != nil && !failed.isWaiting && failed.data == nil && failed.generatedAt == nil)
  }

  @Test func staleCacheIsExplicitAndExpiresWithoutExtendingCloudAuthority() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let cached = f.service()
    await cached.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(3600))
    #expect(cached.state(.catalog, macID: f.mac.id).data != nil)
    #expect(cached.state(.catalog, macID: f.mac.id).isCached)
    #expect(cached.state(.catalog, macID: f.mac.id).sourceGrant == f.grant)
    #expect(cached.state(.catalog, macID: f.mac.id).isStale)
    let expired = f.service()
    await expired.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(86401))
    #expect(expired.state(.catalog, macID: f.mac.id).data == nil)
  }

  /// At launch a saved answer shows before iCloud is reached, marked cached; under a newer source it never shows.
  @Test func aSavedAnswerShowsAtLaunchOnlyForTheSourceItCameFrom() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let relaunched = f.service()
    #expect(relaunched.showSaved(.catalog, grant: f.grant, phoneID: f.phone.id, now: f.now))
    let shown = relaunched.state(.catalog, macID: f.mac.id)
    #expect(shown.data != nil && shown.isCached && shown.sourceGrant == f.grant)
    #expect(!relaunched.showSaved(.catalog, grant: f.grant, phoneID: f.phone.id, now: f.now))
    let newer = f.service()
    try newer.adoptSource(SourceRevision(epoch: UUID(), revision: 0), macID: f.mac.id)
    #expect(!newer.showSaved(.catalog, grant: f.grant, phoneID: f.phone.id, now: f.now))
    #expect(newer.state(.catalog, macID: f.mac.id).data == nil)
  }

  /// A repository's first page read from the host shows at the next launch, cached and without heads, only under the sign-in, grant
  /// and Mac source it was read with; a new source, signing out, forgetting the Mac or another account ends it.
  @Test func aSavedPullRequestPageShowsAtLaunchUnderItsSignInAndSource() throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let account = "GITHUB|github.com|octo"
    let query = ReadQuery.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30)
    let at = Int64(f.now.timeIntervalSince1970 * 1000)
    let row = ReadPullRequest(id: 7, number: 7, repository: "owner/repo", title: "Sample change", author: "octo", state: "open", draft: false, updatedAt: at,
                              expiresAt: nil, origin: "REVIEW_REQUESTED", requestedReviewers: [], reviewRequester: nil, ciStatus: nil,
                              expectedHead: String(repeating: "a", count: 40), truncated: false, comments: 2)
    let list = ReadPullRequests(version: 1, generatedAt: at, workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2, provider: "GITHUB",
                                serverHost: "github.com", lastMetadataSyncAt: nil, page: 1, pageSize: 30, pullRequests: [row], hasNext: false, truncated: false)
    func saved() -> Bool {
      f.service().showSavedList(query, grant: f.grant, account: account)
    }

    f.service().saveList(list, grant: f.grant, account: account)
    let relaunched = f.service()
    #expect(relaunched.showSavedList(query, grant: f.grant, account: account))
    let shown = relaunched.state(query, macID: f.mac.id)
    #expect(shown.isCached && shown.isHosted && shown.sourceGrant == f.grant)
    guard case let .pullRequests(page) = shown.data else { Issue.record("No saved page"); return }
    #expect(page.pullRequests.map(\.number) == [7] && page.pullRequests[0].expectedHead == nil)
    #expect(!relaunched.showSavedList(query, grant: f.grant, account: account))
    #expect(!f.service().showSavedList(query, grant: f.grant, account: "GITHUB|github.com|other"))
    #expect(!f.service().showSavedList(.pullRequests(workspaceID: "workspace", page: 2, pageSize: 30), grant: f.grant, account: account))

    try f.service().adoptSource(SourceRevision(epoch: UUID(), revision: 0), macID: f.mac.id)
    #expect(!saved())
    f.service().saveList(list, grant: f.grant, account: account)
    f.service().removeLists(account: account)
    #expect(!saved())
    f.service().saveList(list, grant: f.grant, account: account)
    f.service().clear(macID: f.mac.id)
    #expect(!saved())
    f.service().saveList(list, grant: f.grant, account: account)
    f.service().activate(accountScope: String(repeating: "b", count: 64))
    #expect(!saved())
  }

  /// A read sent to iCloud this moment has no answer there yet, so it isn't looked for until the view asks again; a waiting
  /// view looks again at 3, 3, 6 and 12 seconds, then at its own interval.
  @Test func aReadLooksForItsAnswerOnlyWhenItCouldBeThere() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    defer { service.suspend() }
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(await f.cloud.writes.count == 1)
    #expect(await f.cloud.answerReads == 0)
    try await f.publish(status: .ok)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    #expect(await f.cloud.answerReads == 1 && service.state(.catalog, macID: f.mac.id).data != nil)
    let waits = (0 ... 6).map { ReadPolling.wait(afterQuickCheck: $0, interval: .seconds(20)) }
    #expect(waits == [.seconds(20), .seconds(3), .seconds(3), .seconds(6), .seconds(12), .seconds(20), .seconds(20)])
  }

  @Test func aSavedPullRequestPageLeavesTheDiskADayAfterItWasRead() throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let account = "GITHUB|github.com|octo"
    let query = ReadQuery.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30)
    func list(readAt: Date) -> ReadPullRequests {
      ReadPullRequests(version: 1, generatedAt: Int64(readAt.timeIntervalSince1970 * 1000), workspaceID: "workspace", hostingAccountID: 1, hostingRepositoryID: 2,
                       provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: nil, page: 1, pageSize: 30, pullRequests: [], hasNext: false, truncated: false)
    }
    let now = f.now
    func service() -> CompanionReadService {
      f.service(clock: { now })
    }
    service().saveList(list(readAt: now.addingTimeInterval(-86400 + 60)), grant: f.grant, account: account)
    #expect(service().showSavedList(query, grant: f.grant, account: account))
    service().saveList(list(readAt: now.addingTimeInterval(-86400 - 60)), grant: f.grant, account: account)
    #expect(!service().showSavedList(query, grant: f.grant, account: account))
  }

  @Test func accountSwitchDiscardsLateWriteAndReleaseCannotDeleteNewerInterest() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let service = f.service()
    await f.cloud.pauseNextWrite()
    let loading = Task { await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) }
    await f.cloud.waitForWrite()
    service.activate(accountScope: String(repeating: "b", count: 64))
    await f.cloud.resumeWrite()
    await loading.value
    #expect(service.states.isEmpty)
    #expect(await f.cloud.documents.isEmpty)
    service.activate(accountScope: f.scope)
    try service.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: f.mac.id)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now)
    let old = try #require(await f.cloud.writes.last)
    let replacement = try CloudDocument(key: old.key, kind: .readInterest, macID: f.mac.id,
                                        expiresAt: old.expiresAt, payload: Data("newer signed request".utf8))
    await f.cloud.set(replacement)
    await service.release(.catalog, macID: f.mac.id, via: f.cloud)
    #expect(await f.cloud.documents[old.key] == replacement)
  }

  @Test func clearingOneMacPreservesAnotherMacCache() async throws {
    let f = try ReadServiceFixture()
    let second = try ReadServiceFixture(phone: f.phone, directory: f.directory)
    defer { f.clean() }
    let service = f.service()
    for fixture in [f, second] {
      try service.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: fixture.mac.id)
      await service.load(.catalog, grant: fixture.grant, phone: fixture.phone, via: fixture.cloud, now: fixture.now)
      try await fixture.publish(status: .ok)
      await service.load(.catalog, grant: fixture.grant, phone: fixture.phone, via: fixture.cloud, now: fixture.now)
    }
    service.clear(macID: f.mac.id)
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    #expect(service.state(.catalog, macID: second.mac.id).data != nil)
    let restarted = second.service()
    try restarted.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: second.mac.id)
    await restarted.load(.catalog, grant: second.grant, phone: second.phone, via: second.cloud, now: second.now.addingTimeInterval(60))
    #expect(restarted.state(.catalog, macID: second.mac.id).data != nil)
    #expect(restarted.state(.catalog, macID: second.mac.id).isCached)
    await restarted.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now.addingTimeInterval(60))
    #expect(restarted.state(.catalog, macID: f.mac.id).data == nil)
  }
}

/// Answers checked off the main thread. One at a time: each holds a thread of the shared pool while its check waits.
@MainActor
@Suite(.serialized, .timeLimit(.minutes(1)))
struct ReadCheckTests {
  /// The Mac's answer is decoded, verified and checked off the main thread: on it, each answer held the phone's main thread for
  /// 10–25 ms as the read arrived.
  @Test func anAnswerIsCheckedOffTheMainThread() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let gate = CheckGate()
    defer { gate.release() }
    let service = f.service(clock: gate.now)
    let loading = Task {
      await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) { message, _ in
        guard case let .interest(signed) = message else { return nil }
        gate.arm()
        return try? f.answer(signed).2
      }
    }
    try #require(await gate.waitUntilHeld(), "the answer was checked on the main thread")
    gate.release()
    await loading.value
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == f.now)
  }

  /// An answer still being checked when a newer one has shown is dropped: a late older answer never replaces a newer one, in memory
  /// or on disk.
  @Test func aLateOlderAnswerNeverReplacesANewerOne() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let gate = CheckGate()
    defer { gate.release() }
    let service = f.service(clock: gate.now)
    let older = Task {
      await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) { message, _ in
        guard case let .interest(signed) = message else { return nil }
        gate.arm()
        return try? f.answer(signed).2
      }
    }
    try #require(await gate.waitUntilHeld())
    // Meanwhile the account comes back and the Mac answers again, newer.
    service.suspend()
    service.activate(accountScope: f.scope)
    try service.adoptSource(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), macID: f.mac.id)
    let later = f.now.addingTimeInterval(5)
    await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: later) { message, _ in
      guard case let .interest(signed) = message else { return nil }
      return try? f.answer(signed, now: later).2
    }
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == later)
    gate.release()
    await older.value
    #expect(service.state(.catalog, macID: f.mac.id).generatedAt == later)
    let restarted = f.service()
    #expect(restarted.showSaved(.catalog, grant: f.grant, phoneID: f.phone.id, now: later))
    #expect(restarted.state(.catalog, macID: f.mac.id).generatedAt == later)
  }

  /// An answer still being checked when its Mac is forgotten never shows, and never reaches the disk.
  @Test func anAnswerForAForgottenMacIsDropped() async throws {
    let f = try ReadServiceFixture()
    defer { f.clean() }
    let gate = CheckGate()
    defer { gate.release() }
    let service = f.service(clock: gate.now)
    let loading = Task {
      await service.load(.catalog, grant: f.grant, phone: f.phone, via: f.cloud, now: f.now) { message, _ in
        guard case let .interest(signed) = message else { return nil }
        gate.arm()
        return try? f.answer(signed).2
      }
    }
    try #require(await gate.waitUntilHeld())
    service.clear(macID: f.mac.id)
    gate.release()
    await loading.value
    #expect(service.state(.catalog, macID: f.mac.id).data == nil)
    #expect(!f.service().showSaved(.catalog, grant: f.grant, phoneID: f.phone.id, now: f.now))
  }
}

/// Holds the next answer's check where it reads the service's clock, off the main thread, until let go.
private final class CheckGate: Sendable {
  private let state = OSAllocatedUnfairLock(initialState: (armed: false, held: false))
  private let gate = DispatchSemaphore(value: 0)

  func arm() {
    state.withLock { $0.armed = true }
  }

  func release() {
    gate.signal()
  }

  /// The service's clock: once armed, the first reading off the main thread waits until let go.
  func now() -> Date {
    let hold = pthread_main_np() == 0 && state.withLock { state in
      defer { state.armed = false }
      state.held = state.held || state.armed
      return state.armed
    }
    if hold {
      gate.wait()
    }
    return .now
  }

  /// Whether a check is held, waiting up to 15 seconds for one; when none comes, no later check is held either.
  @MainActor func waitUntilHeld() async -> Bool {
    _ = await waitUntil { state.withLock { $0.held } }
    return state.withLock { state in
      state.armed = false
      return state.held
    }
  }
}

@MainActor
private struct ReadServiceFixture {
  let mac: DeviceIdentity
  let phone: DeviceIdentity
  let scope = String(repeating: "a", count: 64)
  let now: Date
  let grant: PairingGrant
  let cloud = ReadServiceCloud()
  let directory: URL

  init(mac: DeviceIdentity = DeviceIdentity(), phone: DeviceIdentity = DeviceIdentity(), directory: URL? = nil, now: Date = Date(timeIntervalSince1970: 2_000_000_000)) throws {
    self.now = now
    self.mac = mac
    self.phone = phone
    self.directory = directory ?? FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Fixture Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Fixture phone", phonePublicKey: phone.publicIdentity.publicKey,
                             issuedAt: milliseconds, expiresAt: milliseconds + 30 * 86_400_000, revision: 1, status: .active)
  }

  func service(clock: @escaping @Sendable () -> Date = { .now }) -> CompanionReadService {
    let service = CompanionReadService(cacheDirectory: directory.appending(path: "views"), clock: clock)
    service.activate(accountScope: scope)
    service.adoptSource(try! SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: mac.id)
    return service
  }

  func resultData(expiresAt: Date, taskID: String = UUID().uuidString) throws -> Data {
    let timestamp = Int64(now.timeIntervalSince1970 * 1000)
    return try JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": timestamp, "workspaceID": "workspace", "truncated": false,
                                                       "results": [["taskID": taskID, "title": "Finished task", "state": "COMPLETED", "turnID": NSNull(),
                                                                    "text": "Expiring result body", "updatedAt": timestamp - 1000,
                                                                    "expiresAt": Int64(expiresAt.timeIntervalSince1970 * 1000), "cardExpiresAt": timestamp + 2_592_000_000, "readyForDelivery": NSNull(), "truncated": false]]])
  }

  func publish(status: ReadProjection.Status, source: SourceRevision? = nil, now: Date? = nil, signer: DeviceIdentity? = nil, data supplied: Data? = nil) async throws {
    let submitted = try #require(await cloud.writes.last)
    let (interest, projection, signed) = try answer(SignedPayload.decode(submitted.payload), status: status, source: source, now: now, signer: signer, data: supplied)
    let document = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000), payload: signed.encoded())
    await cloud.set(document)
  }

  /// The Mac's signed answer to a signed interest, as iCloud or the link carries it.
  func answer(_ submitted: SignedPayload, status: ReadProjection.Status = .ok, source: SourceRevision? = nil, now: Date? = nil, signer: DeviceIdentity? = nil,
              data supplied: Data? = nil) throws -> (ReadInterest, ReadProjection, SignedPayload)
  {
    let interest = try ReadInterest.decode(submitted.payload)
    let timestamp = Int64((now ?? self.now).timeIntervalSince1970 * 1000)
    let data = status == .ok ? try supplied ?? JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": timestamp, "truncated": false,
                                                                                       "workspaces": [], "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": []]) : nil
    let projection = try ReadProjection(source: source ?? SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), interest: interest, generatedAt: timestamp, status: status, data: data)
    return try (interest, projection, (signer ?? mac).sign(payload: projection.encoded(), purpose: .readProjection))
  }

  func clean() {
    try? FileManager.default.removeItem(at: directory)
  }
}

private actor ReadServiceCloud: CompanionCloud {
  var documents: [String: CloudDocument] = [:]
  var writes: [CloudDocument] = []
  private var pauseWrite = false
  private var writeFailure: CloudKitConnectionError?
  private var blocked: CheckedContinuation<Void, Never>?
  private var waiter: CheckedContinuation<Void, Never>?

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}

  func accountScope() -> String {
    String(repeating: "a", count: 64)
  }

  func contentBytes(accountScope _: String) -> Int64? {
    4096
  }

  func cleanExpiredDocuments(accountScope _: String) {}

  private(set) var answerReads = 0

  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    if key.hasPrefix("view-") {
      answerReads += 1
    }
    return documents[key]
  }

  func set(_ document: CloudDocument) {
    documents[document.key] = document
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload: Data?) throws {
    // Like CloudKitConnection, refuse work from a cancelled task.
    try Task.checkCancellation()
    if matchingPayload == nil || documents[key]?.payload == matchingPayload {
      documents.removeValue(forKey: key)
    }
  }

  func pauseNextWrite(failure: CloudKitConnectionError? = nil) {
    pauseWrite = true
    writeFailure = failure
  }

  func waitForWrite() async {
    if blocked != nil {
      return
    }
    await withCheckedContinuation { waiter = $0 }
  }

  func resumeWrite() {
    blocked?.resume(); blocked = nil
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) async throws {
    writes.append(document)
    documents[document.key] = document
    if pauseWrite {
      pauseWrite = false
      await withCheckedContinuation { blocked = $0; waiter?.resume(); waiter = nil }
    }
    if let failure = writeFailure {
      writeFailure = nil
      throw failure
    }
    try Task.checkCancellation()
  }
}
