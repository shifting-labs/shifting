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
import CloudKit
import CryptoKit
import Foundation
import os
@testable import Shifting
import ShiftingRemote
import ShiftingSync
import SwiftUI
import Testing
import XCTest

@MainActor
struct CompanionSyncServiceTests {
  @Test func upgradeRetiresOnlyTheUnusedAttentionCache() throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    try FileManager.default.createDirectory(at: fixture.cache, withIntermediateDirectories: true)
    let legacy = fixture.cache.appending(path: "inbox.json")
    let recent = fixture.cache.appending(path: "recent.json")
    try Data("previous inbox".utf8).write(to: legacy)
    try Data("recent history".utf8).write(to: recent)
    _ = AppStore(defaults: fixture.defaults, recentFile: recent, legacyAttentionFile: legacy)
    #expect(!FileManager.default.fileExists(atPath: legacy.path))
    #expect(try Data(contentsOf: recent) == Data("recent history".utf8))
  }

  @Test func aBackgroundRefreshFailureStaysSilentWhileMacDataShows() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(store.tasks.map(\.title) == ["Sample task"] && service.message == nil)
    await fixture.cloud.failAccountScope()
    #expect(await service.refresh(store: store) == .failed)
    #expect(service.message == nil && store.tasks.map(\.title) == ["Sample task"])
    // Kept for a developer to copy off the phone, with no IDs or names.
    let line = try String(contentsOf: fixture.failureLog, encoding: .utf8).split(separator: "\n").last.map(String.init)
    #expect(line?.hasSuffix(" refresh connectionFailed cloudkit=- linked=false shown=false") == true, "\(line ?? "no line")")
    #expect(await service.refresh(store: store, asked: true) == .failed)
    #expect(service.message != nil)
  }

  @Test func anExpiredICloudSignInShowsEvenWhileMacDataDoes() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let connection = CloudConnectionService(isEnabled: true, probeID: UUID())
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(CloudStatus.label(sync: service, connection: connection, preview: false) == "Connected")
    await fixture.cloud.failAccountScope(with: .signInNeeded)
    #expect(await service.refresh(store: store) == .failed)
    #expect(store.tasks.map(\.title) == ["Sample task"] && CloudKitConnectionError.isFixedInSettings(service.message))
    #expect(CloudStatus.label(sync: service, connection: connection, preview: false) == "Sign in needed")
    await fixture.cloud.failAccountScope(with: nil)
    await service.refresh(store: store)
    #expect(service.message == nil && CloudStatus.label(sync: service, connection: connection, preview: false) == "Connected")
  }

  @Test func aMacMarkingEveryMinuteReadsOfflineSooner() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let seen = fixture.hourLater
    let clock = TestClock(seen)
    let service = fixture.service(clock: clock)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    // A Mac that marks only every five minutes has a longer wait.
    for (everyMinute, after, online) in [(true, 150.0, true), (true, 240, false), (false, 240, true), (false, 540, false)] {
      await fixture.mark(at: seen, everyMinute: everyMinute)
      clock.now = seen + after
      await service.refresh(store: store)
      #expect(Feed(store: store, sync: service, now: clock.now).macs.map(\.online) == [online], "\(after) s")
    }
  }

  /// A Mac paired a moment ago is in Settings by its pairing's name before its first status comes, and reads offline only once a
  /// sync long after the pairing still found none.
  @Test func aPairedMacIsListedBeforeItsFirstStatus() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(Date(milliseconds: f.now))
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim, snapshot: false)
    await service.refresh(store: store)
    let feed = Feed(store: store, sync: service, now: clock.now)
    #expect(feed.macs.isEmpty && feed.paired.map(\.name) == ["Test Mac"] && feed.paired.map(\.online) == [true])
    clock.now = f.hourLater
    await service.refresh(store: store)
    #expect(Feed(store: store, sync: service, now: clock.now).paired.map(\.online) == [false])
  }

  /// A Mac's state as Home, its pages and chats tell it. Its dot, the pickers and Settings must never say otherwise.
  private func state(_ macID: UUID, _ store: AppStore, _ service: CompanionSyncService, at now: Date) -> MacState {
    let feed = Feed(store: store, sync: service, now: now)
    let mac = feed.mac(macID)
    let state = feed.macState(mac)
    var offline = false, unreachable = false
    if case .offline = state {
      offline = true
    }
    if case .offline = MacReach.of(mac, store: store, facts: LinkFacts(store: store, sync: service)) {
      unreachable = true
    }
    #expect(mac.online == !offline && unreachable == offline, "\(state), online \(mac.online), Settings offline \(unreachable)")
    return state
  }

  /// The app keeps each Mac's last server, so a launch reaches it before iCloud answers about the Mac; a forgotten Mac's goes.
  @Test func aMacsServerIsKeptForTheNextLaunch() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    let address = ServerAddress(macID: f.mac.id, host: "shifting.example.com", pin: nil, issuedAt: f.now, expiresAt: f.now + 86_400_000)
    try await f.cloud.set(CloudDocument(key: CloudDocument.key(.remoteServer, id: f.mac.id), kind: .remoteServer, macID: f.mac.id,
                                        expiresAt: Date(milliseconds: address.expiresAt), payload: address.signed(by: f.mac).encoded()))
    await service.refresh(store: store)
    #expect(f.service().serverAddresses == [f.mac.id: address])
    service.forget(f.mac.id, store: store)
    #expect(f.service().serverAddresses.isEmpty)
  }

  /// A choice of flow goes to each Mac on a server, by whatever reaches it now; another phone's later choice comes back in a Mac's
  /// note, and this phone follows it.
  @Test func aChoiceOfFlowReachesTheMacsOnAServerAndTheNewestWins() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    // A Mac on no server has only one way to reach this phone, so it isn't told; nor does this phone use a server it has no host on.
    await service.chooseFlow(server: true, store: store)
    let chosen = try #require(service.flow)
    #expect(chosen.server && !service.usesServer)
    #expect(service.outbox.visibleEntries.isEmpty)
    func note(_ flow: AccountFlow?) async throws {
      let address = ServerAddress(macID: f.mac.id, host: "shifting.example.com", pin: nil, flow: flow, issuedAt: f.now, expiresAt: f.now + 86_400_000)
      try await f.cloud.set(CloudDocument(key: CloudDocument.key(.remoteServer, id: f.mac.id), kind: .remoteServer, macID: f.mac.id,
                                          expiresAt: Date(milliseconds: address.expiresAt), payload: address.signed(by: f.mac).encoded()))
    }
    // On a server, a Mac whose note shows no choice yet hears this one, once.
    try await note(nil)
    await service.refresh(store: store)
    try await eventually { service.outbox.visibleEntries.contains { $0.request.operation == .chooseFlow(chosen) } }
    await service.refresh(store: store)
    #expect(service.outbox.visibleEntries.count { $0.request.operation == .chooseFlow(chosen) } == 1)
    // Another phone chose later, through this Mac: this phone follows, and keeps following after a launch.
    let later = AccountFlow(server: false, chosenAt: chosen.chosenAt + 1)
    try await note(later)
    await service.refresh(store: store)
    #expect(service.flow == later)
    #expect(f.service().flow == later)
    // An older choice in a note changes nothing here.
    try await note(chosen)
    await service.refresh(store: store)
    #expect(service.flow == later)
    // A tap here comes after the last choice, though the phone that made that one has a clock a minute ahead.
    let ahead = AccountFlow(server: false, chosenAt: chosen.chosenAt + 60000)
    try await note(ahead)
    await service.refresh(store: store)
    await service.chooseFlow(server: true, store: store)
    #expect(service.flow == AccountFlow(server: true, chosenAt: ahead.chosenAt + 1))
  }

  /// The app may start its connections before any refresh names a server, and its loop then waits a minute. A server a later
  /// refresh names, whichever refresh it is, is reached at once while the app is open, and not after it leaves.
  @Test func aServerARefreshNamesIsReachedAtOnce() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let servers = Servers()
    let service = f.service(servers: servers)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    await service.startLink(store: store)
    #expect(servers.all.isEmpty)
    func name(_ host: String) async throws {
      let address = ServerAddress(macID: f.mac.id, host: host, pin: nil, issuedAt: f.now, expiresAt: f.now + 86_400_000)
      try await f.cloud.set(CloudDocument(key: CloudDocument.key(.remoteServer, id: f.mac.id), kind: .remoteServer, macID: f.mac.id,
                                          expiresAt: Date(milliseconds: address.expiresAt), payload: address.signed(by: f.mac).encoded()))
    }
    try await name("shifting.example.com")
    await service.refresh(store: store)
    try await eventually { servers.all.count == 1 }

    service.server.stop()
    try await name("other.example.com")
    await service.refresh(store: store)
    #expect(servers.all.count == 1)
  }

  /// A Mac names its Remote server in its own signed note; a note another key signed, or none, names nothing.
  @Test func aRefreshTakesTheServerAMacNamesOnlyFromItsOwnKey() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    let address = ServerAddress(macID: f.mac.id, host: "10.0.4.20:8443", pin: "7F3A91C2", issuedAt: f.now, expiresAt: f.now + 86_400_000)
    func name(_ address: ServerAddress, signer: DeviceIdentity) async throws {
      try await f.cloud.set(CloudDocument(key: CloudDocument.key(.remoteServer, id: f.mac.id), kind: .remoteServer, macID: f.mac.id,
                                          expiresAt: Date(milliseconds: address.expiresAt), payload: address.signed(by: signer).encoded()))
    }
    await service.refresh(store: store)
    #expect(service.serverAddresses.isEmpty)
    try await name(address, signer: f.mac)
    await service.refresh(store: store)
    #expect(service.serverAddresses == [f.mac.id: address])
    try await name(address, signer: DeviceIdentity())
    await service.refresh(store: store)
    #expect(service.serverAddresses.isEmpty)
    await f.cloud.remove(CloudDocument.key(.remoteServer, id: f.mac.id))
    try await name(address, signer: f.mac)
    await service.refresh(store: store)
    service.forget(f.mac.id, store: store)
    #expect(service.serverAddresses.isEmpty)
  }

  /// A push's, an unlock's and an account check's refresh reads no presence, so it can't turn an old mark into an offline Mac.
  @Test func aRefreshWithoutPresenceNeverMakesAnAwakeMacOffline() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(f.hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await f.mark(at: clock.now)
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
    // Half an hour in the background, where only a push refreshed; then the app opens.
    clock.now += 1800
    await service.refreshAfterCurrent(store: store)
    #expect(service.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, store, service, at: clock.now + 5) == .normal)
    await f.mark(at: clock.now)
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
    // A push can also launch the app, which saves no mark, long after the Mac last published its status.
    let launched = f.service(clock: clock)
    let shown = f.store()
    try launched.showSaved(store: shown, phone: f.phone.publicIdentity)
    #expect(state(f.mac.id, shown, launched, at: clock.now) == .normal)
    await launched.refreshAfterCurrent(store: shown)
    #expect(launched.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, shown, launched, at: clock.now) == .normal)
  }

  /// iCloud's account notice on the way back ends the opening refresh, and its own account check reads no presence.
  @Test func theAccountNoticeOnReopeningNeverMakesAnAwakeMacOffline() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(f.hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await f.mark(at: clock.now)
    await service.refresh(store: store)
    clock.now += 1800
    await f.mark(at: clock.now)
    await f.cloud.pauseRead(CloudDocument.key(.macSnapshot, id: f.mac.id))
    let opening = Task { await service.refresh(store: store) }
    await f.cloud.waitForRead()
    service.accountChanged(store: store)
    await service.refreshAfterCurrent(store: store)
    #expect(service.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
    await f.cloud.resumeRead()
    #expect(await opening.value == .deferred)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
  }

  /// A failed read says nothing of the Mac, so its last mark stands; that iCloud has no mark is an answer.
  @Test func aFailedPresenceReadIsNotAQuietMac() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(f.hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    let seen = clock.now
    await f.mark(at: seen)
    await service.refresh(store: store)
    clock.now += 60
    await f.cloud.failPresence([f.mac.id])
    await service.refresh(store: store)
    #expect(service.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal && store.macs.map(\.lastContact) == [seen])
    // Still failing once the mark is old.
    clock.now += 240
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
    // A launch whose first read fails knows nothing either.
    let launched = f.service(clock: clock)
    let shown = f.store()
    await launched.refresh(store: shown)
    #expect(launched.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, shown, launched, at: clock.now) == .normal)
    await f.cloud.failPresence([])
    await f.cloud.setPresence(nil)
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .offline(since: Date(milliseconds: f.now)))
  }

  /// Back after four minutes, or while a read waited out a stay in the background, the last mark is old only because nothing looked.
  @Test func timeAwayNeverMakesAnAwakeMacOffline() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(f.hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await f.mark(at: clock.now)
    await service.refresh(store: store)
    let synced = clock.now
    clock.now += 240
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
    // Past five minutes this iPhone says how old its own news is.
    #expect(state(f.mac.id, store, service, at: synced + 300) == .stale(since: synced))
    await f.mark(at: clock.now)
    await f.cloud.pausePresence()
    let asked = Task { await service.refresh(store: store, asked: true) }
    await f.cloud.waitForRead()
    clock.now += 600
    await f.cloud.resumeRead()
    _ = await asked.value
    #expect(service.lastSyncedAt == clock.now)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
  }

  @Test func aQuietMacIsOfflineOnceALookFindsItSo() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(f.hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    let seen = clock.now
    await f.mark(at: seen)
    for (after, expected) in [(60.0, MacState.normal), (120, .normal), (180, .offline(since: seen))] {
      clock.now = seen + after
      await service.refresh(store: store)
      #expect(state(f.mac.id, store, service, at: clock.now) == expected, "\(after) s")
    }
    // It stays offline while that look is recent, even through a refresh without one; later, nothing is known.
    let looked = clock.now
    clock.now += 240
    await service.refreshAfterCurrent(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .offline(since: seen))
    #expect(state(f.mac.id, store, service, at: looked + 300) == .normal)
    // Reopened hours later, the first look says so again, and the next mark brings it back.
    clock.now += 7200
    #expect(state(f.mac.id, store, service, at: clock.now) == .stale(since: looked + 240))
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .offline(since: seen))
    await f.mark(at: clock.now)
    await service.refresh(store: store)
    #expect(state(f.mac.id, store, service, at: clock.now) == .normal)
  }

  /// One Mac's failed read neither makes it offline nor hides that the other went quiet.
  @Test func oneMacsFailedReadLeavesTheOtherAlone() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let clock = TestClock(first.hourLater)
    let service = first.service(clock: clock)
    let store = first.store()
    let seen = clock.now
    await first.mark(at: seen)
    for fixture in [first, second] {
      try await fixture.join(first, service: service, store: store)
    }
    #expect(store.macs.count == 2)
    await first.cloud.failPresence([first.mac.id])
    clock.now += 60
    await first.mark(at: clock.now)
    let marked = clock.now
    await service.refresh(store: store)
    #expect(state(first.mac.id, store, service, at: clock.now) == .normal && state(second.mac.id, store, service, at: clock.now) == .normal)
    clock.now += 200
    await service.refresh(store: store)
    #expect(state(first.mac.id, store, service, at: clock.now) == .normal)
    #expect(state(second.mac.id, store, service, at: clock.now) == .offline(since: marked))
    // Nor does one whose status can't be read, which keeps a refresh from completing, at a launch or later.
    await first.cloud.failPresence([])
    let launched = first.service(clock: clock)
    let shown = first.store()
    try launched.showSaved(store: shown, phone: first.phone.publicIdentity)
    for (sync, store) in [(service, store), (launched, shown)] {
      await first.cloud.setPresence(nil)
      await first.cloud.failRead(CloudDocument.key(.macSnapshot, id: first.mac.id))
      clock.now += 400
      #expect(await sync.refresh(store: store) == .failed)
      #expect(state(second.mac.id, store, sync, at: clock.now) == .offline(since: Date(milliseconds: second.now)))
    }
  }

  @Test func aMacOnAnotherProtocolAsksForAnUpdateAndHoldsRequests() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await fixture.cloud.setPresence(MacPresence(seenAt: .now, protocolVersion: CompanionProtocol.version + 1))
    await service.refresh(store: store)
    #expect(service.message == "Update Shifting on this iPhone to keep using Test Mac.")
    #expect(store.tasks.isEmpty)
    #expect(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Check the build"), macID: fixture.mac.id, store: store) == nil)
    #expect(service.outbox.visibleEntries.isEmpty)
    await fixture.cloud.setPresence(MacPresence(seenAt: .now, protocolVersion: CompanionProtocol.version - 1))
    await service.refresh(store: store)
    #expect(service.versionNotes[fixture.mac.id] == "Test Mac runs an older version that can’t read requests from this iPhone.")
    await fixture.cloud.setPresence(MacPresence(seenAt: .now, protocolVersion: CompanionProtocol.version))
    await service.refresh(store: store)
    #expect(service.versionNotes.isEmpty && store.tasks.count == 1)
    // Once readable, a Mac's documents are read as they arrive; a newer protocol in the mark that follows holds later reads.
    await fixture.cloud.setPresence(MacPresence(seenAt: .now, protocolVersion: CompanionProtocol.version + 1))
    await service.refresh(store: store)
    #expect(service.versionNotes[fixture.mac.id] == "Update Shifting on this iPhone to keep using Test Mac.")
  }

  @Test func workspaceDeletionClearsOnlyItsMacBeforeSnapshotRestore() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    for fixture in [first, second] {
      try await fixture.join(first, service: service, store: store)
    }
    #expect(Set(store.tasks.map(\.macID)) == [first.mac.id, second.mac.id])
    try await first.delete(workspace: "workspace-1")
    await service.refresh(store: store)
    #expect(store.tasks.map(\.macID) == [second.mac.id])
    let cache = CompanionSnapshotCache(directory: first.cache)
    #expect(cache.load(documentID: first.mac.id, scope: first.scope) == nil)
    #expect(cache.load(documentID: second.mac.id, scope: first.scope) != nil)
    await first.cloud.failReads(true)
    let restored = first.service()
    let restoredStore = first.store()
    await restored.refresh(store: restoredStore)
    #expect(restoredStore.tasks.map(\.macID) == [second.mac.id])
  }

  @Test func aRelaunchShowsTheLastVerifiedMacsBeforeAskingICloud() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    #expect(!store.macs.isEmpty && !store.tasks.isEmpty)
    await f.cloud.failReads(true)
    let relaunched = f.service()
    let shown = f.store()
    try relaunched.showSaved(store: shown, phone: f.phone.publicIdentity)
    #expect(shown.macs.map(\.id) == store.macs.map(\.id) && shown.tasks.map(\.id) == store.tasks.map(\.id))
    #expect(!Feed(store: shown, sync: relaunched).isWaitingForMacs)
    // Another phone's key cannot open this phone's cache.
    let other = f.store()
    try f.service().showSaved(store: other, phone: DeviceIdentity().publicIdentity)
    #expect(other.macs.isEmpty && Feed(store: other, sync: relaunched).isWaitingForMacs)
  }

  @Test func aRelaunchWhileICloudAsksToWaitStillReadsALinkedMac() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    // Relaunched inside a delay iCloud asked for: the account checks out, and every read waits.
    await f.cloud.failReads(true, with: .temporarilyUnavailable)
    let relaunched = f.service()
    let shown = f.store()
    await relaunched.refresh(store: shown)
    #expect(relaunched.accountVerified)
    let grant = try #require(relaunched.paired.first).grant
    let channel = AnsweringMac(mac: f.mac, link: relaunched.link)
    relaunched.link.start(grants: [grant], phone: f.phone, browse: false)
    relaunched.link.attach(channel, to: f.mac.id)
    relaunched.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    #expect(relaunched.link.linkedMacs == [f.mac.id])
    // The linked Mac still answers, under the checkpoint this iPhone last verified.
    await relaunched.load(.catalog, macID: f.mac.id, store: shown)
    #expect(relaunched.reads.state(.catalog, macID: f.mac.id).data != nil)
    #expect(channel.answered == 1)
  }

  @Test func anAccountCheckDoesNotWaitForTheRefreshItReplaced() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    // A read left hanging, as after a stay in the background, then iCloud's account notice on the way back.
    await f.cloud.pauseRead(CloudDocument.key(.macSnapshot, id: f.mac.id))
    let older = Task { await service.refresh(store: store) }
    await f.cloud.waitForRead()
    service.accountChanged(store: store)
    #expect(!service.accountVerified && !service.isRefreshing)
    #expect(await service.refresh(store: store) != .deferred)
    #expect(service.accountVerified)
    await f.cloud.resumeRead()
    #expect(await older.value == .deferred)
    #expect(service.accountVerified && !service.isRefreshing)
  }

  /// A pull request's review reads GitHub on the Mac first, in about two seconds; its answer comes by the link rather than by iCloud
  /// many seconds later.
  @Test func aReadTheMacAnswersInAFewSecondsStaysOnTheLink() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let channel = try f.linked(service)
    channel.delay = .milliseconds(2500)
    await service.load(.catalog, macID: f.mac.id, store: store)
    #expect(channel.answered == 1 && service.reads.state(.catalog, macID: f.mac.id).data != nil)
    #expect(await !f.cloud.writtenKinds.contains(.readInterest))
    service.link.stop()
  }

  /// On the link a Mac is online whatever its last check-in. Off it, it was there a moment ago, so it reads offline only once it has
  /// been quiet as long as any Mac may be.
  @Test func aMacOnTheLinkIsOnlineWhateverItsLastCheckIn() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let hourLater = f.hourLater
    let clock = TestClock(hourLater)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    #expect(Feed(store: store, sync: service, now: hourLater).macs.map(\.online) == [false])
    let grant = try #require(service.paired.first).grant
    let channel = AnsweringMac(mac: f.mac, link: service.link)
    service.link.start(grants: [grant], phone: f.phone, browse: false)
    service.link.attach(channel, to: f.mac.id)
    service.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    #expect(Feed(store: store, sync: service, now: hourLater).macs.map(\.online) == [true])
    service.link.stop()
    #expect(Feed(store: store, sync: service, now: hourLater).macs.map(\.online) == [true])
    clock.now = hourLater + 600
    await service.refresh(store: store)
    #expect(Feed(store: store, sync: service, now: clock.now).macs.map(\.online) == [false])
  }

  @Test func allMacsAreDirectOnlyWhileEveryActiveMacIsOnTheLink() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    #expect(!service.allMacsDirect)
    let grant = try #require(service.paired.first).grant
    let channel = AnsweringMac(mac: f.mac, link: service.link)
    service.link.start(grants: [grant], phone: f.phone, browse: false)
    service.link.attach(channel, to: f.mac.id)
    service.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    #expect(service.allMacsDirect && service.refreshesLessOften)
    // A failure shown on screen is checked again within the minute, even while linked.
    await f.cloud.failReads(true)
    await service.refresh(store: store, asked: true)
    #expect(service.message != nil && service.allMacsDirect && !service.refreshesLessOften)
    service.link.stop()
    #expect(!service.allMacsDirect)
  }

  @Test func aSendWhileICloudAsksToWaitStillGoesToALinkedMac() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    await f.cloud.failReads(true, with: .temporarilyUnavailable)
    let grant = try #require(service.paired.first).grant
    let channel = AnsweringMac(mac: f.mac, link: service.link)
    service.link.start(grants: [grant], phone: f.phone, browse: false)
    service.link.attach(channel, to: f.mac.id)
    service.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    let id = await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: f.mac.id, store: store)
    #expect(id != nil && service.message == nil)
    service.link.stop()
    // Without the link, the request waits for iCloud as before, and says why.
    #expect(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: f.mac.id, store: store) == nil)
    #expect(service.message.map(SyncNotice.init) == .wait)
  }

  /// Next to the Mac, a send goes over the link without first asking iCloud for the Mac's checkpoint, which a refresh fetched a
  /// moment ago, and whatever iCloud answers holds nothing up. Off the link, a send iCloud can't take says so in a send's words.
  @Test func aSendNextToTheMacGoesOverTheLinkWhateverICloudSays() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    let channel = AnsweringMac(mac: f.mac, link: service.link)
    service.link.start(grants: [grant], phone: f.phone, browse: false)
    service.link.attach(channel, to: f.mac.id)
    service.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    let reads = await f.cloud.readCount
    #expect(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: f.mac.id, store: store) != nil)
    #expect(await f.cloud.readCount == reads)
    await f.cloud.failReads(true, with: .connectionFailed)
    #expect(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: f.mac.id, store: store) != nil)
    #expect(service.message == nil)
    service.link.stop()
    #expect(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: f.mac.id, store: store) == nil)
    let message = try #require(service.message)
    #expect(SyncNotice(message) == .notSent && message.contains("Test Mac didn’t get your request") && message.contains("iCloud couldn’t be reached"))
  }

  /// With the Mac on the link, a refresh no one asked for that iCloud fails shows nothing, even before the first snapshot; it is
  /// kept in the failure log with iCloud's word for it. One the user asked for still says what went wrong.
  @Test func aBackgroundICloudHiccupIsQuietWhileTheMacIsLinked() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.grant(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    #expect(service.snapshots.isEmpty)
    let channel = AnsweringMac(mac: f.mac, link: service.link)
    service.link.start(grants: [grant], phone: f.phone, browse: false)
    service.link.attach(channel, to: f.mac.id)
    service.link.opened(channel, to: f.mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    #expect(service.allMacsDirect)
    await f.cloud.failReads(true, with: .connectionFailed)
    #expect(await service.refresh(store: store) == .failed)
    #expect(service.message == nil)
    let line = try String(contentsOf: f.failureLog, encoding: .utf8).split(separator: "\n").last.map(String.init)
    #expect(line?.hasSuffix("refresh connectionFailed cloudkit=- linked=true shown=false") == true, "\(line ?? "no line")")
    #expect(await service.refresh(store: store, asked: true) == .failed)
    #expect(service.message.map(SyncNotice.init) == .offline)
  }

  /// With nothing from the Mac on screen yet, a refresh nobody asked for shows iCloud being out of reach only once it has failed
  /// three times in a row; one the user asks for shows it at once.
  @Test func aPassingICloudProblemShowsOnlyOnceItLasts() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim, snapshot: false)
    await service.refresh(store: store)
    #expect(service.message == nil && service.snapshots.isEmpty)
    await f.cloud.failReads(true)
    await service.refresh(store: store)
    await service.refresh(store: store)
    #expect(service.message == nil)
    await service.refresh(store: store)
    #expect(service.message.map(SyncNotice.init) == .offline)
    await f.cloud.failReads(false)
    await service.refresh(store: store)
    #expect(service.message == nil)
    await f.cloud.failReads(true)
    await service.refresh(store: store, asked: true)
    #expect(service.message.map(SyncNotice.init) == .offline)
  }

  @Test func eachSyncMessageIsTitledByWhatWentWrong() {
    #expect(SyncNotice(CloudKitConnectionError.signInNeeded.localizedDescription) == .signIn)
    #expect(SyncNotice(CloudKitConnectionError.temporarilyUnavailable.localizedDescription) == .wait)
    #expect(SyncNotice(CompanionSyncService.waitMessage(130)) == .wait && CompanionSyncService.waitMessage(130).hasSuffix("about 3 min."))
    #expect(SyncNotice(CloudKitConnectionError.connectionFailed.localizedDescription) == .offline)
    #expect(SyncNotice(CloudKitConnectionError.storageFull.localizedDescription) == .full)
    #expect(SyncNotice(CompanionSyncService.versionNote(CompanionProtocol.version + 1, macName: "Studio Mac") ?? "") == .update(mac: nil))
    let older = SyncNotice(CompanionSyncService.versionNote(CompanionProtocol.version - 1, macName: "Studio Mac") ?? "")
    #expect(older == .update(mac: "Studio Mac") && older.title == "Update Shifting on Studio Mac")
    #expect(SyncNotice.update(mac: nil).look.action == "Open App Store" && older.look.action == nil)
    #expect(SyncNotice(PairingError.revoked.localizedDescription) == .pairing(mac: nil))
    let removed = SyncNotice("Studio Mac" + CompanionSyncService.removedPhone)
    #expect(removed == .pairing(mac: "Studio Mac") && removed.title == "Studio Mac doesn’t recognize this iPhone")
    #expect(SyncNotice("Studio Mac isn't confirming this iPhone. If its iPhone access settings don't list this iPhone, forget that Mac here and pair again.")
      == .pairing(mac: "Studio Mac"))
    #expect(SyncNotice(PairingError.notYetValid.localizedDescription) == .clock)
    #expect(SyncNotice(OutboxError.full.localizedDescription) == .notSent)
    #expect(SyncNotice(CompanionSyncService.notSent("Studio Mac", choice: "Only the 4 recent tables")) == .notSent)
    #expect(CompanionSyncService.notSent("Studio Mac", choice: "Only the 4 recent tables") == "Studio Mac didn’t get “Only the 4 recent tables”. Your choice is kept.")
    #expect(SyncNotice(CompanionSyncService.notSent("Studio Mac", choice: nil)) == .notSent)
    #expect(SyncNotice("What iCloud has for Studio Mac didn't check out. Shifting reads it again on the next refresh.") == .refresh)
    #expect(Set([SyncNotice.signIn, .wait, .full, .offline, .update(mac: nil), .pairing(mac: nil), .clock, .locked, .notSent, .refresh].map(\.title)).count == 10)
  }

  @Test func thirtyDaySourceRebuildPreservesEveryPendingRequest() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.activeGrant(f.mac.id))
    let id = try service.outbox.enqueue(.startTask(workspaceID: "workspace-1", prompt: "Preserve this pending request"), grant: grant, phone: f.phone)
    let signed = try #require(service.outbox.visibleEntries.first?.signedRequest)
    let data = try #require(f.defaults.data(forKey: "companionPairings"))
    var saved = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    var pairs = try #require(saved["paired"] as? [[String: Any]])
    var sources = try #require(pairs[0]["sources"] as? [String: Any])
    sources["verifiedAt"] = f.now - SourceDeletion.retention
    pairs[0]["sources"] = sources; saved["paired"] = pairs
    try f.defaults.set(JSONSerialization.data(withJSONObject: saved), forKey: "companionPairings")
    let restored = f.service()
    await restored.refresh(store: store)
    #expect(restored.outbox.visibleEntries.count == 1)
    #expect(restored.outbox.visibleEntries.first?.id == id)
    #expect(restored.outbox.visibleEntries.first?.signedRequest == signed)
    #expect(restored.paired.first?.sources?.verifiedAt ?? 0 > f.now - 1000)
  }

  @Test func leavingAViewWhileIdentityLoadsDoesNotCreateALateReadInterest() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let paired = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(paired, store: store)
    try await fixture.publish(claim: claim)
    await paired.refresh(store: store)

    let cloud = fixture.cloud
    let phone = fixture.phone
    let scope = fixture.scope
    let service = CompanionSyncService(isEnabled: true, defaults: fixture.defaults, cacheDirectory: fixture.cache, viewsDirectory: fixture.views, outboxFile: fixture.outboxFile,
                                       makeCloud: { cloud }, identity: {
                                         _ = try await cloud.document(for: "identity-barrier", macID: fixture.mac.id, accountScope: scope)
                                         return phone
                                       }, publicIdentity: { try phone.publicIdentity })
    await service.refresh(store: store, receiveOnly: true)
    #expect(service.activeGrant(fixture.mac.id) != nil)
    let writes = await cloud.writeCount
    await cloud.pauseRead("identity-barrier")
    let loading = Task { await service.load(.catalog, macID: fixture.mac.id, store: store, forceRefresh: true) }
    await cloud.waitForRead()
    loading.cancel()
    await cloud.resumeRead()
    await loading.value
    #expect(service.reads.states.isEmpty)
    #expect(await cloud.writeCount == writes)
  }

  /// Every read starts with a check of the Mac's deletions. When that fails, as with iCloud out of reach, the read was never
  /// asked: a page with nothing to show says so, what shows already stays quiet, and the next read that gets through clears it.
  /// Before the account is checked nothing is read, and only a check that failed says so.
  @Test func aReadThatCouldNotBeAskedSaysSoOnlyWithNothingToShow() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let (_, shown) = try await fixture.publishDecision(service, store: store)
    let mac = fixture.mac.id
    await service.load(shown, macID: mac, store: store)
    try await fixture.answer(shown)
    await service.load(shown, macID: mac, store: store)
    #expect(service.reads.state(shown, macID: mac).data != nil)
    let task = ReadAddress(macID: mac, query: .task(workspaceID: "workspace-1", taskID: UUID().uuidString.lowercased()))
    let checkpoint = CloudDocument.key(.sourceCheckpoint, id: mac)
    await fixture.cloud.failRead(checkpoint)
    let relaunched = fixture.service()
    let reopened = fixture.store()
    func gap() -> PageGap? {
      let feed = Feed(store: reopened, sync: relaunched)
      return feed.pageGap([task], mac: feed.mac(mac))
    }
    #expect(gap() == .loading, "The account check is about to run")
    await fixture.cloud.failAccountScope()
    await relaunched.refresh(store: reopened)
    #expect(gap() == .failed(CompanionReadService.notRefreshed), "The account check failed")
    await fixture.cloud.failAccountScope(with: nil)
    await relaunched.refresh(store: reopened)
    #expect(relaunched.accountVerified && gap() == .loading)
    await relaunched.load(task.query, macID: mac, store: reopened)
    #expect(gap() == .failed(CompanionReadService.notRefreshed))
    #expect(!relaunched.reads.state(task.query, macID: mac).isWaiting)
    // Its saved copy shows, and the check that failed leaves it as it is.
    await relaunched.load(shown, macID: mac, store: reopened)
    let saved = relaunched.reads.state(shown, macID: mac)
    #expect(saved.data != nil && saved.message == nil)
    await fixture.cloud.failRead(nil)
    await relaunched.load(task.query, macID: mac, store: reopened)
    #expect(gap() == .loading && relaunched.reads.state(task.query, macID: mac).isWaiting)
  }

  /// A view whose last look failed pauses for its whole interval. When Refresh asks again meanwhile, the pause ends at once.
  @Test func aReadAskedAgainDuringAPauseIsLookedForInSeconds() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let (_, query) = try await fixture.publishDecision(service, store: store)
    let read = ReadAddress(macID: fixture.mac.id, query: query)
    let answer = try CloudDocument.key(.readProjection, id: query.cacheID(accountScope: fixture.scope, macID: read.macID, phoneID: fixture.phone.id))
    await service.load(query, macID: read.macID, store: store)
    #expect(service.reads.isInICloud(read))
    await fixture.cloud.failRead(answer)
    await service.load(query, macID: read.macID, store: store)
    #expect(service.reads.state(query, macID: read.macID).message != nil && !service.reads.isInICloud(read))
    await fixture.cloud.failRead(nil)
    let start = ContinuousClock.now
    async let paused: Void = ReadPolling.pause(.seconds(20), before: [read], waiting: false, linked: [], sync: service)
    await service.reload([read], store: store)
    #expect(service.reads.isInICloud(read))
    try await paused
    // Well short of the whole 20-second pause, with room for a hosted runner, which can be ten times slower.
    #expect(ContinuousClock.now - start < .seconds(19))
  }

  /// Retry sends a failed request anew only when it never ran, and only once: not for a second tap, and not from its page once it
  /// reopens, also after a relaunch. One that is uncertain or unconfirmed may have run, so it is never sent again.
  @Test func aFailedRequestIsSentAgainOnceAndOnlyIfItNeverRan() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    _ = try await fixture.publishDecision(service, store: store)
    // Paired long enough ago for requests that have since expired.
    let current = try #require(service.paired.first).grant
    let grant = try PairingGrant(grantID: current.grantID, claimID: current.claimID, macID: current.macID, accountScope: current.accountScope, macName: current.macName,
                                 macPublicKey: current.macPublicKey, phoneID: current.phoneID, phoneName: current.phoneName, phonePublicKey: current.phonePublicKey,
                                 issuedAt: current.issuedAt - 600_000, expiresAt: current.expiresAt, revision: current.revision, status: current.status)
    let workspace = "workspace-1"
    let task = UUID().uuidString.lowercased()
    let sender = CardSender(store: store, sync: service, overlays: Overlays())
    let before = Date.now.addingTimeInterval(-400)
    func request(_ text: String, deliver: Bool) async throws -> UUID {
      let operation = RemoteOperation.queueTask(workspaceID: workspace, taskID: task, expectedTaskVersion: 1, text: text)
      let id = try service.outbox.enqueue(operation, grant: grant, phone: fixture.phone, now: before)
      if deliver {
        await service.outbox.deliver(id, via: fixture.cloud, grant: grant, now: before)
      }
      return id
    }
    func entry(_ id: UUID) throws -> OutboxEntry {
      try #require(service.outbox.visibleEntries.first { $0.id == id })
    }
    func failed(_ store: AppStore) -> [UUID] {
      let summary = TaskSummary(id: task, macID: fixture.mac.id, title: "Task", repository: "sample/app", agent: "Codex", status: .running, currentRequest: "",
                                latestResult: nil, updatedAt: .now, elapsedSeconds: 420, workspaceID: workspace)
      return TaskPage(task: summary, feed: Feed(store: store, sync: service), sync: service, memory: HomeMemory(), earlier: []).failed.map(\.id)
    }
    let unsent = try await request("Never left", deliver: false)
    let unconfirmed = try await request("May have run", deliver: true)
    let refused = try await request("Refused", deliver: true)
    let uncertain = try await request("Uncertain", deliver: true)
    try await fixture.receipt(entry(refused), status: .rejected, message: "The task changed")
    try await fixture.receipt(entry(uncertain), status: .uncertain, message: "Delivery needs checking")
    await service.outbox.refresh(via: fixture.cloud)
    #expect(try [unsent, unconfirmed, refused, uncertain].map { try entry($0).state() } == [.expiredUnsent, .outcomeUnknown, .rejected, .uncertain])
    #expect(Set(failed(store)) == [unsent, unconfirmed, refused, uncertain])

    let sent = service.outbox.visibleEntries.count
    for id in [unconfirmed, uncertain] {
      #expect(try await !sender.sendAgain(entry(id)))
    }
    #expect(service.outbox.visibleEntries.count == sent, "Neither may be sent again")
    for (index, id) in [unsent, refused].enumerated() {
      let entry = try entry(id)
      async let first = sender.sendAgain(entry)
      async let second = sender.sendAgain(entry)
      let taps = await [first, second]
      #expect(taps.filter(\.self).count == 1)
      #expect(await !sender.sendAgain(entry))
      #expect(service.outbox.visibleEntries.count == sent + index + 1, "Sent again once")
    }
    // Its page has nothing to retry once it reopens, or after a relaunch.
    #expect(Set(failed(store)) == [unconfirmed, uncertain] && Set(failed(fixture.store())) == [unconfirmed, uncertain])
  }

  /// What failed says why. One that may have run never says it wasn't sent, and only one that never ran has a Retry.
  @Test func aRequestThatMayHaveRunNeverSaysItWasNotSent() {
    let mac = MacBadge(id: UUID(), name: "Studio Mac", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: .now)
    let expected: [(OutboxEntry.State, String?, Bool, String)] = [
      (.rejected, "The task changed", true, "Not sent · The task changed"),
      (.rejected, nil, true, "Not sent"),
      (.expiredUnsent, nil, true, "Not sent · Studio Mac didn’t respond"),
      (.uncertain, "Delivery needs checking", false, "Delivery needs checking"),
      (.uncertain, nil, false, "Not confirmed"),
      (.outcomeUnknown, nil, false, "Not confirmed · Studio Mac didn’t respond"),
    ]
    for (state, reason, neverRan, text) in expected {
      #expect(state.neverRan == neverRan && state.failure(reason: reason, mac: mac) == text, "\(state)")
    }
  }

  @Test func discoveryAndSameCodePairOnlyTheSelectedMac() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    try await first.cloud.offer(first.invitation, mac: first.mac)
    try await first.cloud.offer(second.invitation, mac: second.mac)
    await service.discoverPairingMacs(store: store)
    #expect(Set(service.pairingMacs.map(\.id)) == [first.mac.id, second.mac.id])
    #expect(await service.pair(code: "123456", macID: second.mac.id, phoneName: "Test iPhone", store: store))
    let pending = try #require(service.pending.first)
    let claim = try PairingClaimPayload.decode(pending.claim.payload)
    #expect(pending.macID == second.mac.id && claim.invitationID == second.invitation.invitationID)
    #expect(claim.phoneID == first.phone.id && service.paired.isEmpty)
    #expect(await first.cloud.writtenKinds == [.pairingExchange, .pairingClaim])
    await first.cloud.remove(CloudDocument.key(.pairingOffer, id: first.mac.id))
    await service.discoverPairingMacs(store: store)
    #expect(service.pairingMacs.map(\.id) == [second.mac.id])
  }

  /// A host list that has nothing to search says why, such as a Mac's repository list still on its way, instead of showing
  /// an empty list; with no Mac there is nothing to explain.
  @Test func aHostListWithNothingToSearchSaysWhy() throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    #expect(service.hostListGap(searched: [], macs: [], store: store) == nil)
    #expect(service.hostListGap(searched: [], macs: [fixture.mac.id], store: store) == .loading)
  }

  /// Repositories no sign-in here reads name their paired Mac to ask for its own sign-in, on the host they are on; a Mac this
  /// iPhone isn't paired with is never asked.
  @Test func unreadRepositoriesAskTheirPairedMacForItsSignIn() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let repository = { (macID: UUID, provider: String) in
      WatchedRepository(id: "app", macID: macID, name: "example/app", provider: provider, accountLabel: "", serverHost: "github.com", hostingLogin: "example-user")
    }
    #expect(service.signInGap([repository(fixture.mac.id, "GITHUB")]) == nil)
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(service.signInGap([repository(UUID(), "GITHUB"), repository(fixture.mac.id, "GITLAB")]) == .signIn(macID: fixture.mac.id, provider: .gitlab))
  }

  /// A list the Macs read, such as Tracked issues, waits for each Mac's answer instead of saying it has nothing.
  @Test func aMacListBeforeItsFirstAnswerIsLoading() throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    #expect(service.macListGap([]) == nil)
    #expect(service.macListGap([ReadAddress(macID: fixture.mac.id, query: .workItems(workspaceID: "app"))]) == .loading)
  }

  /// The pair screen shows why no Mac was found, such as no iCloud account, rather than saying no code is waiting.
  @Test func discoveryKeepsItsFailureForThePairScreen() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    await service.discoverPairingMacs(store: store)
    #expect(service.pairingDiscoveryFailure == nil && service.pairingMacs.count == 1)
    await fixture.cloud.failAccountScope()
    await service.discoverPairingMacs(store: store)
    #expect(service.pairingDiscoveryFailure == CloudKitConnectionError.connectionFailed.localizedDescription)
  }

  @Test(arguments: ["", "12345", "1234567", "１２３４５６", "12a456", "shifting-pair:v1:sample"])
  func malformedCodeDoesNotPublishAnExchangeOrClaim(code: String) async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    #expect(await !service.pair(code: code, macID: fixture.mac.id, phoneName: "Test iPhone", store: store))
    #expect(service.pending.isEmpty && service.paired.isEmpty && !service.isPairing)
    #expect(await fixture.cloud.writeCount == 0)
  }

  @Test func wrongCodeDoesNotCreateAnApprovalClaim() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    #expect(await !service.pair(code: "654321", macID: fixture.mac.id, phoneName: "Test iPhone", store: store))
    #expect(service.pending.isEmpty && service.paired.isEmpty && !service.isPairing)
    #expect(service.message == PairingError.codeRejected.localizedDescription)
    #expect(await fixture.cloud.writtenKinds == [.pairingExchange])
  }

  @Test(arguments: [false, true])
  func cancelledOrChangedAccountCannotKeepALatePairingClaim(accountChanged: Bool) async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let offerID = try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    await fixture.cloud.pauseRead(CloudDocument.key(.pairingResponse, id: offerID))
    let pairing = Task { await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store) }
    await fixture.cloud.waitForRead()
    if accountChanged {
      service.accountChanged(store: store)
    } else {
      pairing.cancel()
    }
    await fixture.cloud.resumeRead()
    #expect(await !pairing.value)
    #expect(service.pending.isEmpty && service.paired.isEmpty && !service.isPairing)
    #expect(await fixture.cloud.writtenKinds == [.pairingExchange])
  }

  @Test func selectedMacMustMatchTheSignedOfferBeforeAnyExchange() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    try await second.cloud.offer(second.invitation, mac: second.mac)
    let other = try #require(try await second.cloud.document(for: CloudDocument.key(.pairingOffer, id: second.mac.id), macID: second.mac.id,
                                                             accountScope: first.scope))
    try await first.cloud.set(CloudDocument(key: CloudDocument.key(.pairingOffer, id: first.mac.id), kind: .pairingOffer, macID: first.mac.id,
                                            expiresAt: other.expiresAt, payload: other.payload))
    let service = first.service()
    #expect(await !service.pair(code: "123456", macID: first.mac.id, phoneName: "Test iPhone", store: first.store()))
    #expect(service.pending.isEmpty && service.paired.isEmpty)
    #expect(await first.cloud.writeCount == 0)
  }

  @Test func pairingRequiresMacApprovalAndNeverPersistsTheSecret() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    _ = try await fixture.pair(service, store: store)
    #expect(service.pending.count == 1 && service.pending[0].submitted)
    #expect(service.paired.isEmpty && store.tasks.isEmpty)
    let saved = try #require(fixture.defaults.data(forKey: "companionPairings"))
    #expect(!String(decoding: saved, as: UTF8.self).contains(fixture.invitation.secret.base64EncodedString()))
    #expect(!String(decoding: saved, as: UTF8.self).contains("\"123456\""))
    let claim = try PairingClaimPayload.decode(service.pending[0].claim.payload)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(service.pending.isEmpty && service.paired.count == 1)
    #expect(store.tasks.count == 1 && store.tasks[0].macID == fixture.mac.id)
    #expect(store.tasks[0].id == "task-1")
    store.selectedMacID = UUID()
    #expect(store.tasks[0].macID == fixture.mac.id)
  }

  @Test func pairingAnotherMacSupersedesASlowRefreshWithoutLosingEitherMac() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    let firstClaim = try await first.pair(service, store: store)
    try await first.publish(claim: firstClaim)
    await service.refresh(store: store)

    await first.cloud.pauseRead(CloudDocument.key(.macSnapshot, id: first.mac.id))
    let obsoleteRefresh = Task { await service.refresh(store: store) }
    await first.cloud.waitForRead()
    #expect(service.isRefreshing)
    var oldRead: CheckedContinuation<Void, Never>? = try #require(await first.cloud.takePausedRead())
    defer { oldRead?.resume() }

    let secondClaim = try await second.pair(service, store: store, via: first.cloud)
    let pending = try #require(service.pending.first)
    #expect(pending.macID == second.mac.id && pending.submitted)
    #expect(service.activeGrant(first.mac.id) != nil && !service.isRefreshing)
    let restored = first.service()
    #expect(restored.paired.first?.id == first.mac.id && restored.pending.first?.claim == pending.claim)

    try await second.publish(claim: secondClaim)
    let secondGrantKey = CloudDocument.key(.pairingGrant, id: secondClaim.invitationID)
    for key in [secondGrantKey, CloudDocument.key(.macSnapshot, id: second.mac.id), CloudDocument.key(.sourceCheckpoint, id: second.mac.id)] {
      let document = try #require(try await second.cloud.document(for: key, macID: second.mac.id, accountScope: second.scope))
      await first.cloud.set(document)
    }
    await first.cloud.pauseRead(secondGrantKey)
    let currentRefresh = Task { await service.refresh(store: store) }
    await first.cloud.waitForRead()
    oldRead?.resume()
    oldRead = nil
    #expect(await obsoleteRefresh.value == .deferred)
    #expect(service.isRefreshing)
    #expect(service.pending.first?.claim == pending.claim)
    await first.cloud.resumeRead()
    #expect(await currentRefresh.value == .newData)
    #expect(!service.isRefreshing && service.pending.isEmpty)
    #expect(Set(service.paired.map(\.id)) == [first.mac.id, second.mac.id])
    #expect(Set(store.tasks.map(\.macID)) == [first.mac.id, second.mac.id])
    #expect(first.service().paired.count == 2)
  }

  @Test func retryingPairingKeepsTheSameClaimWhileAStatusReadWaits() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    let firstClaim = try await first.pair(service, store: store)
    try await first.publish(claim: firstClaim)
    await service.refresh(store: store)
    _ = try await second.pair(service, store: store, via: first.cloud)
    let pending = try #require(service.pending.first)
    let writes = await first.cloud.writeCount

    await first.cloud.pauseRead(CloudDocument.key(.macSnapshot, id: first.mac.id))
    let refresh = Task { await service.refresh(store: store) }
    await first.cloud.waitForRead()
    await service.retry(pending, store: store)
    #expect(await first.cloud.writeCount == writes + 1)
    #expect(service.pending.first?.claim == pending.claim && service.pending.first?.submitted == true)
    #expect(service.activeGrant(first.mac.id) != nil && !service.isRefreshing)
    await first.cloud.resumeRead()
    #expect(await refresh.value == .deferred)
    #expect(first.service().pending.first?.claim == pending.claim)
  }

  @Test func cleanedUpRevokedPairingDoesNotReportExpiryForAnotherMac() async throws {
    let revoked = try SyncFixture()
    let active = try SyncFixture()
    defer { revoked.clean(); active.clean() }
    let service = revoked.service()
    let store = revoked.store()
    let revokedClaim = try await revoked.pair(service, store: store)
    try await revoked.publish(claim: revokedClaim)
    await service.refresh(store: store)
    try await revoked.grant(claim: revokedClaim, status: .revoked, revision: 2)
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.status == .revoked)
    #expect(service.snapshots.isEmpty && store.tasks.isEmpty)

    let revokedGrantKey = CloudDocument.key(.pairingGrant, id: revokedClaim.invitationID)
    await revoked.cloud.remove(revokedGrantKey)
    let revokedReads = await revoked.cloud.readKeys.filter { $0 == revokedGrantKey }.count
    let activeClaim = try await active.pair(service, store: store, via: revoked.cloud)
    try await active.publish(claim: activeClaim)
    for key in [CloudDocument.key(.pairingGrant, id: activeClaim.invitationID), CloudDocument.key(.sourceCheckpoint, id: active.mac.id),
                CloudDocument.key(.macSnapshot, id: active.mac.id)]
    {
      let document = try #require(try await active.cloud.document(for: key, macID: active.mac.id, accountScope: active.scope))
      await revoked.cloud.set(document)
    }
    #expect(await service.refresh(store: store) == .newData)
    #expect(service.message == nil)
    #expect(store.tasks.map(\.macID) == [active.mac.id])
    #expect(service.activeGrant(revoked.mac.id) == nil && service.activeGrant(active.mac.id) != nil)
    #expect(service.paired.first(where: { $0.id == revoked.mac.id })?.grant.status == .revoked)

    let restored = revoked.service()
    let restoredStore = revoked.store()
    await restored.refresh(store: restoredStore)
    #expect(restored.message == nil)
    #expect(restoredStore.tasks.map(\.macID) == [active.mac.id])
    #expect(restored.paired.first(where: { $0.id == revoked.mac.id })?.grant.status == .revoked)
    #expect(await revoked.cloud.readKeys.filter { $0 == revokedGrantKey }.count == revokedReads)
  }

  @Test func revokedReplacementPairingImmediatelyClearsThePreviousMacData() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    let turnID = UUID().uuidString
    let item = try SnapshotProjection.Attention(id: turnID, kind: .result, workspaceID: "workspace-1", taskID: UUID().uuidString,
                                                turnID: turnID, title: "A completed task", occurredAt: fixture.now, revision: 0,
                                                status: .available, expiresAt: fixture.now + 86_400_000)
    try await fixture.snapshot(publishedAt: fixture.now + 1, title: "Previous task", attention: [item])
    await service.refresh(store: store)
    #expect(store.tasks.count == 1 && store.attentionNow[fixture.mac.id]?.count == 1)
    let invitation = try PairingInvitation.create(mac: fixture.mac.publicIdentity, name: "Test Mac", accountScope: fixture.scope, now: fixture.now)
    try await fixture.cloud.offer(invitation, mac: fixture.mac)
    #expect(await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store))
    let replacementClaim = try PairingClaimPayload.decode(#require(service.pending.first).claim.payload)
    try await fixture.grant(claim: replacementClaim, status: .revoked)
    await service.refresh(store: store)
    #expect(service.pending.isEmpty && service.paired.count == 1)
    #expect(service.paired.first?.grant.grantID == replacementClaim.invitationID)
    #expect(service.paired.first?.grant.status == .revoked && service.activeGrant(fixture.mac.id) == nil)
    #expect(service.snapshots.isEmpty && store.tasks.isEmpty && store.attentionNow.isEmpty)
    #expect(CompanionSnapshotCache(directory: fixture.cache).load(documentID: fixture.mac.id, scope: fixture.scope) == nil)
    #expect(service.message == "Test Mac removed this iPhone. Create a pairing code on it to pair again.")
    await fixture.cloud.remove(CloudDocument.key(.pairingGrant, id: replacementClaim.invitationID))
    await service.refresh(store: store)
    #expect(service.message == nil && store.tasks.isEmpty)
  }

  /// The pair screen shows Pairing… while pairing and the Mac once it's newly paired: after the sixth digit one of them always
  /// shows, and the Mac's approval is taken at the next look rather than the app's next refresh.
  @Test func thePairScreenShowsPairingUntilTheMacApprovesThenTheMac() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    let pairing = Task { await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store, approvalLooks: .milliseconds(20)) }
    #expect(await waitUntil { service.pending.first?.submitted == true })
    // The claim is in iCloud and the Mac hasn't approved yet.
    for _ in 0 ..< 10 {
      #expect(service.isPairing && service.newlyPaired(since: []) == nil)
      try await Task.sleep(for: .milliseconds(10))
    }
    try await fixture.grant(claim: PairingClaimPayload.decode(#require(service.pending.first).claim.payload))
    _ = await waitUntil {
      guard service.newlyPaired(since: []) == nil else { return true }
      #expect(service.isPairing)
      return false
    }
    #expect(await pairing.value)
    #expect(!service.isPairing && service.pending.isEmpty && service.newlyPaired(since: [])?.id == fixture.mac.id)
  }

  /// A claim the Mac never approves ends Pairing… when its code expires, saying why.
  @Test func pairingStopsWaitingWhenTheCodeExpires() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let clock = TestClock(.now)
    let service = fixture.service(clock: clock)
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    let pairing = Task { await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store, approvalLooks: .milliseconds(10)) }
    #expect(await waitUntil { service.pending.first?.submitted == true })
    #expect(service.isPairing)
    clock.now = try #require(service.pending.first).expiresAt
    #expect(await pairing.value)
    #expect(!service.isPairing && service.paired.isEmpty && service.message == PairingError.expired.localizedDescription)
  }

  /// Leaving the pair screen ends Pairing… but keeps the claim, so the next refresh still takes the Mac's approval.
  @Test func leavingThePairScreenKeepsTheClaimForTheNextRefresh() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.cloud.offer(fixture.invitation, mac: fixture.mac)
    let pairing = Task { await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store, approvalLooks: .milliseconds(10)) }
    #expect(await waitUntil { service.pending.first?.submitted == true })
    pairing.cancel()
    #expect(await !pairing.value)
    let entry = try #require(service.pending.first)
    #expect(!service.isPairing)
    try await fixture.grant(claim: PairingClaimPayload.decode(entry.claim.payload))
    await service.refresh(store: store)
    #expect(service.pending.isEmpty && service.newlyPaired(since: [])?.id == fixture.mac.id)
  }

  /// Pairing a known Mac again gives it a new grant under the same Mac ID; the pair screen moves on once that grant arrives.
  @Test func aKnownMacPairedAgainCountsAsNewlyPaired() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    try await fixture.publish(claim: fixture.pair(service, store: store))
    await service.refresh(store: store)
    let before = Set(service.paired.map(\.grant.grantID))
    #expect(before.count == 1 && service.newlyPaired(since: before) == nil)
    let again = try PairingInvitation.create(mac: fixture.mac.publicIdentity, name: "Test Mac", accountScope: fixture.scope, now: fixture.now)
    _ = try await fixture.cloud.offer(again, mac: fixture.mac)
    #expect(await service.pair(code: "123456", macID: fixture.mac.id, phoneName: "Test iPhone", store: store))
    let claim = try PairingClaimPayload.decode(#require(service.pending.first).claim.payload)
    #expect(service.newlyPaired(since: before) == nil)
    try await fixture.grant(claim: claim)
    await service.refresh(store: store)
    #expect(service.paired.count == 1 && service.newlyPaired(since: before)?.id == fixture.mac.id)
  }

  /// A renamed Mac re-issues its grant at a higher revision and publishes its status under the new name; no new pairing.
  @Test func renamedMacShowsItsNewNameAfterTheNextRefresh() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.macName == "Test Mac" && store.macName(fixture.mac.id) == "Test Mac")
    try await fixture.grant(claim: claim, revision: 2, macName: "Studio Mac")
    try await fixture.snapshot(publishedAt: fixture.now + 1, title: "Sample task", macName: "Studio Mac")
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.macName == "Studio Mac" && service.paired.first?.grant.status == .active)
    #expect(store.macName(fixture.mac.id) == "Studio Mac" && store.tasks.first?.title == "Sample task")
    #expect(service.message == nil)
  }

  /// A rename re-issues the grant while a request checks the Mac's checkpoint: the same pairing, so the request still goes out.
  @Test func aGrantReissuedDuringASendStillSends() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    await fixture.cloud.pauseRead(CloudDocument.key(.sourceCheckpoint, id: fixture.mac.id))
    let send = Task { await service.send(.startTask(workspaceID: "workspace-1", prompt: "Check the build"), macID: fixture.mac.id, store: store) }
    await fixture.cloud.waitForRead()
    try await fixture.grant(claim: claim, revision: 2, macName: "Studio Mac")
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.macName == "Studio Mac")
    await fixture.cloud.resumeRead()
    #expect(await send.value != nil)
    #expect(service.message == nil)
  }

  @Test func missingSnapshotRevocationAndReplayNeverKeepFalseLiveStatus() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let accepted = try #require(service.paired.first?.lastPublishedAt)
    try await fixture.snapshot(publishedAt: accepted - 1, title: "Older replay")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "Sample task")
    try await fixture.snapshot(publishedAt: accepted, title: "Conflicting replay")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "Sample task")
    await fixture.cloud.remove(CloudDocument.key(.macSnapshot, id: fixture.mac.id))
    await service.refresh(store: store)
    #expect(store.tasks.isEmpty && service.snapshots.isEmpty)
    try await fixture.snapshot(publishedAt: accepted + 1, title: "New status")
    await service.refresh(store: store)
    #expect(store.tasks.first?.title == "New status")
    try await fixture.grant(claim: claim, status: .revoked, revision: 2)
    await service.refresh(store: store)
    #expect(service.paired.first?.grant.status == .revoked)
    #expect(store.tasks.isEmpty && service.snapshots.isEmpty)
    try await fixture.grant(claim: claim, status: .active, revision: 1)
    await service.refresh(store: store)
    #expect(store.tasks.isEmpty && service.paired.first?.grant.status == .revoked)
  }

  @Test func cacheRestoresOnlyAfterAccountVerificationAndClearsOnSwitch() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let restored = fixture.service()
    let restoredStore = fixture.store()
    #expect(!restored.accountVerified && restoredStore.tasks.isEmpty && restored.snapshots.isEmpty)
    await fixture.cloud.failReads(true)
    await restored.refresh(store: restoredStore)
    #expect(restored.accountVerified && restoredStore.tasks.count == 1)
    restored.accountChanged(store: restoredStore)
    #expect(!restored.accountVerified && restoredStore.tasks.count == 1 && restored.snapshots.count == 1)
    await fixture.cloud.setScope(String(repeating: "b", count: 64))
    await restored.refresh(store: restoredStore)
    #expect(restored.paired.isEmpty && restored.pending.isEmpty && restoredStore.tasks.isEmpty)
    #expect(!FileManager.default.fileExists(atPath: fixture.cache.path))
  }

  @Test func accountNoticeKeepsMacDataHistoryAndOpenScreensQuietlyForTheSameAccount() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    try fixture.defaults.set(JSONEncoder().encode(RecentHistory()), forKey: "recentVisits")
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let navigation = service.navigationID
    store.setDraft("Keep this draft", for: fixture.mac.id)
    let channel = try fixture.linked(service)
    await service.load(.catalog, macID: fixture.mac.id, store: store)
    #expect(channel.answered == 1)
    service.accountChanged(store: store)
    #expect(!service.accountVerified && store.tasks.count == 1 && service.snapshots.count == 1 && service.message == nil)
    #expect(!Feed(store: store, sync: service).isWaitingForMacs)
    // An open screen's read stays too, rather than Home saying there's nothing to decide until the check passes.
    #expect(service.reads.state(.catalog, macID: fixture.mac.id).data != nil)
    #expect(fixture.defaults.data(forKey: "recentVisits") != nil)
    await service.refresh(store: store)
    #expect(service.accountVerified && store.tasks.count == 1 && service.snapshots.count == 1 && service.message == nil)
    #expect(service.reads.state(.catalog, macID: fixture.mac.id).data != nil)
    #expect(service.navigationID == navigation)
    #expect(store.draft(for: fixture.mac.id) == "Keep this draft")
  }

  @Test(arguments: [CloudKitConnectionError.notSignedIn, .restricted])
  func aCheckThatFindsNoUsableAccountClearsMacDataAndSaysWhy(error: CloudKitConnectionError) async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    _ = try fixture.linked(service)
    await service.load(.catalog, macID: fixture.mac.id, store: store)
    service.accountChanged(store: store)
    await fixture.cloud.failAccountScope(with: error)
    #expect(await service.refresh(store: store) == .failed)
    #expect(!service.accountVerified && service.snapshots.isEmpty && store.tasks.isEmpty)
    #expect(service.reads.states.isEmpty)
    #expect(service.message == error.localizedDescription)
  }

  @Test func aDecisionTheMacPushesOverTheLinkShowsWithoutAPollAndAnOlderSnapshotCantTakeItBack() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let reads = await fixture.cloud.readCount
    let id = UUID().uuidString.lowercased()
    let decision = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace-1", taskID: UUID().uuidString.lowercased(),
                                                    turnID: UUID().uuidString, decisionID: id, title: "Allow a command", occurredAt: fixture.now,
                                                    revision: 0, status: .pending, expiresAt: fixture.now + 300_000 + 7 * 86_400_000,
                                                    deadline: fixture.now + 300_000, ask: .approval)
    let pushed = try await fixture.snapshot(publishedAt: fixture.now + 1, title: "Sample task", attention: [decision], lifetime: 8 * 86_400_000, publish: false)
    service.adoptLinkSnapshot(pushed, from: fixture.mac.id, store: store)
    #expect(store.attentionNow[fixture.mac.id]?.contains { $0.id == id } == true)
    #expect(await fixture.cloud.readCount == reads)
    let older = try await fixture.snapshot(publishedAt: fixture.now, title: "Sample task", publish: false)
    service.adoptLinkSnapshot(older, from: fixture.mac.id, store: store)
    #expect(service.snapshots[fixture.mac.id]?.publishedAt == fixture.now + 1)
    // Signed by anyone but this Mac, it is no snapshot.
    let forged = try DeviceIdentity().sign(payload: pushed.payload, purpose: .macSnapshot)
    service.adoptLinkSnapshot(forged, from: fixture.mac.id, store: store)
    #expect(service.snapshots[fixture.mac.id]?.publishedAt == fixture.now + 1)
  }

  /// A task host has no iCloud account: its grant carries the host's own scope and lives beside the phone's Macs, and nothing of
  /// it is read from iCloud. Its status comes by its server and names its source, which a newer revision replaces and an older one
  /// can't take back.
  @Test func aTaskHostsGrantHoldsItsOwnScopeAndItsStatusSetsItsSource() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let first = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(first, store: store)
    try await fixture.publish(claim: claim)
    await first.refresh(store: store)
    // Saved beside the Mac, as pairing through the server leaves it.
    let host = DeviceIdentity()
    let hostScope = PairingAccount.scope(hostID: host.id)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: host.id, accountScope: hostScope, macName: "Cloud host",
                                 macPublicKey: host.publicIdentity.publicKey, phoneID: fixture.phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: fixture.phone.publicIdentity.publicKey, issuedAt: fixture.now, expiresAt: fixture.now + 86_400_000,
                                 revision: 1, status: .active)
    let data = try #require(fixture.defaults.data(forKey: "companionPairings"))
    var saved = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    let hostEntry = try JSONSerialization.jsonObject(with: JSONEncoder().encode(["grant": grant]))
    saved["paired"] = try #require(saved["paired"] as? [Any]) + [hostEntry]
    try fixture.defaults.set(JSONSerialization.data(withJSONObject: saved), forKey: "companionPairings")

    let service = fixture.service()
    let before = await fixture.cloud.readKeys.count
    #expect(await service.refresh(store: store) != .failed)
    #expect(service.activeGrant(host.id) == grant && service.activeGrant(fixture.mac.id) != nil)
    #expect(await !fixture.cloud.readKeys.dropFirst(before).contains { $0.contains(host.id.uuidString.lowercased()) })
    #expect(service.snapshots[fixture.mac.id] != nil)

    let epoch = UUID()
    func status(_ revision: Int64, at publishedAt: Int64) throws -> SignedPayload {
      let task = try SnapshotProjection.Task(id: "task-1", workspaceID: "workspace-1", title: "On the host", repository: "sample/app",
                                             kind: .task, targetID: "target-1", status: .running, startedAt: fixture.now - 1000, agent: "Codex")
      let value = try MacSnapshot(source: SourceRevision(epoch: epoch, revision: revision), macID: host.id, accountScope: hostScope,
                                  macName: "Cloud host", publishedAt: publishedAt, expiresAt: publishedAt + 86_400_000,
                                  snapshot: SnapshotProjection(tasks: [task], truncated: false, attention: []))
      return try host.sign(payload: value.encoded(), purpose: .macSnapshot)
    }
    try service.adoptLinkSnapshot(status(3, at: fixture.now + 1), from: host.id, store: store)
    #expect(service.snapshots[host.id]?.source.revision == 3)
    #expect(service.paired.first { $0.id == host.id }?.sources?.source.revision == 3)
    try service.adoptLinkSnapshot(status(4, at: fixture.now + 2), from: host.id, store: store)
    #expect(service.snapshots[host.id]?.source.revision == 4)
    try service.adoptLinkSnapshot(status(2, at: fixture.now + 3), from: host.id, store: store)
    #expect(service.snapshots[host.id]?.source.revision == 4)
    #expect(service.paired.first { $0.id == host.id }?.sources?.source.revision == 4)
  }

  /// The first time this iPhone has a Cloud host it asks once, and Not now keeps iCloud here without choosing for the account. In server
  /// mode with the host out of reach the server is down; Use iCloud chooses iCloud, and once the host is back a line says so until closed.
  @Test func theChoiceIsAskedOnceAndTheServerLinesFollowTheHost() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let first = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(first, store: store)
    try await fixture.publish(claim: claim)
    await first.refresh(store: store)
    let host = try fixture.addHost()
    let service = fixture.service()
    await service.refresh(store: store)
    #expect(service.asksFlow && service.flow == nil)
    service.keepICloudForNow()
    #expect(!service.asksFlow && service.flow == nil && !fixture.service().asksFlow)

    await service.useServer(store: store)
    // No GitHub sign-in here, so iCloud can't stand in.
    #expect(service.usesServer && service.serverDown && !service.canUseICloud)
    await service.useICloud(store: store)
    #expect(!service.usesServer && !service.serverDown && !service.serverAvailable)
    _ = try fixture.linked(service, as: host)
    #expect(service.reachesHost && service.serverAvailable)
    service.closeServerAvailable()
    #expect(!service.serverAvailable && !fixture.service().serverAvailable)
    await service.useServer(store: store)
    #expect(service.usesServer && !service.serverDown)
  }

  /// In flow 2 a pull request read on a Mac's repository goes to the Cloud host by the repository's name and shows as the Mac's, with
  /// the task the host names; a change on it goes to the host under the host's own account. With the server down the page says so.
  @Test func inFlowTwoAMacsPullRequestIsReadAndChangedOnTheCloudHost() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let first = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(first, store: store)
    try await fixture.publish(claim: claim)
    await first.refresh(store: store)
    let host = DeviceIdentity()
    let hostScope = PairingAccount.scope(hostID: host.id)
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: host.id, accountScope: hostScope, macName: "Cloud host",
                                 macPublicKey: host.publicIdentity.publicKey, phoneID: fixture.phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: fixture.phone.publicIdentity.publicKey, issuedAt: fixture.now, expiresAt: fixture.now + 86_400_000,
                                 revision: 1, status: .active)
    let data = try #require(fixture.defaults.data(forKey: "companionPairings"))
    var saved = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    saved["paired"] = try #require(saved["paired"] as? [Any]) + [JSONSerialization.jsonObject(with: JSONEncoder().encode(["grant": grant]))]
    try fixture.defaults.set(JSONSerialization.data(withJSONObject: saved), forKey: "companionPairings")
    let service = fixture.service()
    await service.refresh(store: store)
    let epoch = try #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001"))
    let status = try MacSnapshot(source: SourceRevision(epoch: epoch, revision: 0), macID: host.id, accountScope: hostScope, macName: "Cloud host",
                                 publishedAt: fixture.now, expiresAt: fixture.now + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false, attention: []))
    try service.adoptLinkSnapshot(host.sign(payload: status.encoded(), purpose: .macSnapshot), from: host.id, store: store)
    await service.chooseFlow(server: true, store: store)
    #expect(service.cloudHost == host.id && service.usesServer)

    let page = ReadQuery.pullRequest(workspaceID: "workspace-1", number: 7)
    let mac = try fixture.linked(service)
    mac.workspaces = ["workspace-1"]
    mac.account = 9
    await service.load(page, macID: fixture.mac.id, store: store)
    #expect(service.reads.state(page, macID: fixture.mac.id).message == CompanionSyncService.serverUnreachable)

    let named = "phone|GITHUB|github.com|owner/workspace-1"
    let head = String(repeating: "a", count: 40)
    let taskID = UUID()
    let onHost = try fixture.linked(service, as: host)
    onHost.refusal = "Seen by the host"
    onHost.reply = { query in
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let issue: [String: Any] = ["repository": "owner/workspace-1", "number": 12, "title": "Uploads fail", "author": "ghost", "closed": false, "updatedAt": now,
                                  "labels": [], "comments": 1, "linkedPullRequests": NSNull()]
      switch query {
      case .pullRequestSearch(["owner/workspace-1"], "authored", false, "", false, nil):
        return ["version": 1, "generatedAt": now, "truncated": false, "viewer": "alex", "next": NSNull(), "pullRequests": [[
          "repository": "owner/workspace-1", "number": 7, "title": "Fix the upload", "author": "alex", "state": "open", "draft": false, "updatedAt": now,
          "endedAt": NSNull(), "headSha": head, "requestedReviewers": [], "viewerRequested": false, "reviewRequester": NSNull(), "checks": "passing",
          "checkCounts": ["passed": 2, "failed": 0, "pending": 0], "comments": 1, "labels": ["bug"], "reviewDecision": NSNull(),
        ]]]
      case .issue("owner/workspace-1", 12):
        return ["version": 1, "generatedAt": now, "truncated": false, "repository": "owner/workspace-1", "number": 12, "issue": issue, "body": "Large files fail.",
                "url": NSNull(), "comments": [["author": "sam", "at": now, "body": "Same here."]], "assignees": [], "milestone": NSNull(), "linked": []]
      case .pullRequestCommits("owner/workspace-1", 7):
        return ["version": 1, "generatedAt": now, "truncated": false, "repository": "owner/workspace-1", "number": 7,
                "commits": [["sha": head, "title": "Fix the upload", "author": "alex", "at": now]]]
      case .checkJob("owner/workspace-1", 7, 99):
        return ["version": 1, "generatedAt": now, "truncated": false, "repository": "owner/workspace-1", "number": 7, "job": 99,
                "steps": [["name": "Test", "status": "completed", "conclusion": "failure", "startedAt": now, "completedAt": NSNull()]],
                "log": "2026-12-11T10:00:00.0000000Z \u{1B}[31merror: tests failed\u{1B}[0m"]
      case .codeLines("owner/other", "src/Upload.java", "4f50ae6", 141, 142):
        return ["version": 1, "generatedAt": now, "truncated": false, "repository": "owner/other", "path": "src/Upload.java", "ref": "4f50ae6", "first": 141,
                "lines": ["try {", "  upload();"]]
      case .pullRequest(named, 7): break
      default: return nil
      }
      return ["version": 1, "generatedAt": now, "workspaceID": named, "hostingAccountID": 42, "hostingRepositoryID": 9_000_000_000, "provider": "GITHUB",
              "serverHost": "github.com", "id": 7, "number": 7, "title": "Fix the upload", "author": "alex", "state": "OPEN", "draft": false, "body": "",
              "expectedHead": head, "requestedReviewers": [], "requestedReviewersComplete": true, "viewerCanWrite": true, "validatedAt": now,
              "permissionsValidatedAt": now, "checksValidatedAt": now, "checks": [], "checksComplete": true, "stale": false, "truncated": false,
              "linksComplete": true, "linkedTask": ["workspaceID": named, "hostingAccountID": 42, "hostingRepositoryID": 9_000_000_000, "number": 7,
                                                    "taskID": taskID.uuidString, "title": "Fix the upload", "state": "OPEN",
                                                    "computerID": fixture.mac.id.uuidString]]
    }
    await service.load(page, macID: fixture.mac.id, store: store)
    #expect(onHost.asked == [.pullRequest(workspaceID: named, number: 7)])
    guard case let .pullRequest(detail) = service.reads.state(page, macID: fixture.mac.id).data else { Issue.record("No pull request shown"); return }
    #expect(detail.workspaceID == "workspace-1" && detail.hostingAccountID == 9 && detail.hostingRepositoryID == 70 && detail.title == "Fix the upload")
    #expect(detail.linkedTask?.workspaceID == "workspace-1" && detail.linkedTask?.computerID == fixture.mac.id)

    let refused = await service.comment("Looks good", number: 7, pullRequest: true, workspaceID: "workspace-1", macID: fixture.mac.id, store: store)
    #expect(refused == .refused("Seen by the host"))
    let target = PullRequestTarget(workspaceID: named, hostingAccountID: "42", number: 7, expectedHead: head)
    #expect(onHost.requests.map(\.operation) == [.changePullRequest(target: target, change: .comment(body: "Looks good"))] && mac.requests.isEmpty)

    // A list searches GitHub.com on the host and keeps the Mac's repository as the row's; an issue's page is the host's read too.
    let watched = WatchedRepository(id: "workspace-1", macID: fixture.mac.id, name: "owner/workspace-1", provider: "GITHUB", accountLabel: "github.com",
                                    serverHost: "github.com", hostingLogin: nil)
    let sources = service.hostSources(for: [watched], store: store)
    #expect(sources.map(\.macID) == [fixture.mac.id] && sources.first?.repositories.map(\.workspace.id) == ["workspace-1"])
    let found = try await #require(sources.first).client.searchPullRequests(HostingPullRequestSearch(repositories: ["owner/workspace-1"], involvement: .authored),
                                                                            after: nil)
    #expect(found.viewer == "alex" && found.pullRequests.map(\.pullRequest.number) == [7] && found.pullRequests.first?.pullRequest.checks == .passing)
    let issue = try await service.issue(12, workspaceID: "workspace-1", macID: fixture.mac.id, store: store)
    #expect(issue.issue.title == "Uploads fail" && issue.comments.map(\.body) == ["Same here."])

    // A private review's commits, a check's steps and log, and a link's lines are the host's reads too, with no sign-in on this iPhone.
    let commits = try await service.commits(workspaceID: "workspace-1", number: 7, macID: fixture.mac.id, store: store)
    #expect(commits.map(\.sha) == [head] && commits.first?.title == "Fix the upload")
    let job = try await service.job(99, number: 7, workspaceID: "workspace-1", macID: fixture.mac.id, store: store)
    #expect(job.steps.map(\.conclusion) == ["failure"] && job.log == "error: tests failed")
    let link = try #require(URL(string: "https://github.com/owner/other/blob/4f50ae6/src/Upload.java#L141-L142"))
    #expect(await service.codeLines(link, workspaceID: "workspace-1", macID: fixture.mac.id, store: store) == ["try {", "  upload();"])
  }

  /// In flow 2 a Mac's status and source come by the server, as a Cloud host's do, and iCloud's older copy changes nothing. Back on
  /// iCloud, the server's stays until the Mac writes to iCloud again, then the phone starts over from iCloud.
  @Test func inFlowTwoAMacsStatusComesByTheServerAndBackOnICloudWaitsForTheMac() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let first = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(first, store: store)
    try await fixture.publish(claim: claim)
    await first.refresh(store: store)
    let host = DeviceIdentity()
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: host.id, accountScope: PairingAccount.scope(hostID: host.id), macName: "Cloud host",
                                 macPublicKey: host.publicIdentity.publicKey, phoneID: fixture.phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: fixture.phone.publicIdentity.publicKey, issuedAt: fixture.now, expiresAt: fixture.now + 86_400_000,
                                 revision: 1, status: .active)
    let data = try #require(fixture.defaults.data(forKey: "companionPairings"))
    var saved = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    saved["paired"] = try #require(saved["paired"] as? [Any]) + [JSONSerialization.jsonObject(with: JSONEncoder().encode(["grant": grant]))]
    try fixture.defaults.set(JSONSerialization.data(withJSONObject: saved), forKey: "companionPairings")
    let service = fixture.service()
    await service.refresh(store: store)
    await service.chooseFlow(server: true, store: store)
    #expect(service.usesServer && service.serverOnly(fixture.mac.id))

    let next = try SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 1)
    let pushed = try await fixture.snapshot(publishedAt: fixture.now + 10, title: "By the server", publish: false, source: next)
    service.adoptLinkSnapshot(pushed, from: fixture.mac.id, store: store)
    #expect(service.snapshots[fixture.mac.id]?.snapshot.tasks.first?.title == "By the server")
    #expect(service.paired.first { $0.id == fixture.mac.id }?.sources?.source == next)
    await service.refresh(store: store)
    #expect(service.snapshots[fixture.mac.id]?.snapshot.tasks.first?.title == "By the server")

    await service.chooseFlow(server: false, store: store)
    #expect(!service.serverOnly(fixture.mac.id))
    await service.refresh(store: store)
    #expect(service.snapshots[fixture.mac.id]?.snapshot.tasks.first?.title == "By the server" && service.message == nil)
    try await fixture.checkpoint(next, publishedAt: fixture.now + 20)
    _ = try await fixture.snapshot(publishedAt: fixture.now + 20, title: "Back in iCloud", source: next)
    await service.refresh(store: store)
    #expect(service.snapshots[fixture.mac.id]?.snapshot.tasks.first?.title == "Back in iCloud" && service.message == nil)
    #expect(service.paired.first { $0.id == fixture.mac.id }?.sourceFromStatus == nil)
  }

  @Test func restoredPairingsForAnotherDeviceKeyAreDropped() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(service.paired.count == 1)
    let restoredPhone = DeviceIdentity()
    let cloud = fixture.cloud
    let restored = CompanionSyncService(isEnabled: true, defaults: fixture.defaults, cacheDirectory: fixture.cache, viewsDirectory: fixture.views, outboxFile: fixture.outboxFile,
                                        makeCloud: { cloud }, identity: { restoredPhone }, publicIdentity: { try restoredPhone.publicIdentity })
    #expect(restored.paired.count == 1)
    await restored.refresh(store: fixture.store())
    #expect(restored.paired.isEmpty && restored.pending.isEmpty)
    #expect(restored.activeGrant(fixture.mac.id) == nil)
  }

  @Test func phoneSweepsExpiredCloudCopiesOnceADayButNotFromPushes() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    _ = await service.refresh(store: store, receiveOnly: true)
    #expect(await fixture.cloud.sweeps == 0)
    await service.refresh(store: store)
    await service.refresh(store: store)
    #expect(await fixture.cloud.sweeps == 1)
  }

  /// A failed change subscription, as when iCloud is busy, leaves decisions and results alerting.
  @Test func aFailedChangeSubscriptionStillSetsUpAlertsAndAnAlertFailureEndsNothing() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await fixture.cloud.failSubscriptions(changes: true)
    #expect(await service.refresh(store: store) == .newData)
    #expect(await fixture.cloud.subscriptionCounts == [1, 1])
    await fixture.cloud.failSubscriptions(alerts: true)
    #expect(await service.refresh(store: store) == .noData)
    #expect(await fixture.cloud.subscriptionCounts == [2, 2])
    #expect(service.message == nil && service.lastSyncedAt != nil)
  }

  /// Every device of the account gets every zone's push; the phone refreshes for a Mac's outbox, and a Mac's inbox is other
  /// phones' work for that Mac.
  @Test func aPushForAMacsOutboxRefreshesAndAnyOtherAsksForNothing() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let store = fixture.store()
    let claim = try await fixture.pair(fixture.service(), store: store)
    try await fixture.publish(claim: claim)
    let delegate = CompanionAppDelegate(store: store, sync: fixture.service(), connection: CloudConnectionService(isEnabled: false, probeID: UUID()))
    let mac = fixture.mac.id.uuidString.lowercased()
    let subscription = "io.github.shifting-labs.shifting.outbox-\(mac).v1"
    let container = CloudKitConnection.containerIdentifier
    func receive(_ kind: String = "fet", container: String = container, subscription: String?, zone: String = "outbox-\(mac)",
                 database: Int = 1) async -> UIBackgroundFetchResult
    {
      var change: [String: Any] = ["dbs": database, "zid": zone, "zoid": CKCurrentUserDefaultName]
      change["sid"] = subscription
      let push: [AnyHashable: Any] = ["aps": ["content-available": 1], "ck": ["ce": 2, "cid": container, "nid": UUID().uuidString, kind: change]]
      return await withCheckedContinuation { continuation in
        delegate.application(.shared, didReceiveRemoteNotification: push) { continuation.resume(returning: $0) }
      }
    }
    let reads = await fixture.cloud.readCount
    for refused in await [receive(subscription: nil), receive(subscription: "other"), receive("qry", subscription: subscription),
                          receive(subscription: "io.github.shifting-labs.shifting.iphone.decision-alerts.v1"),
                          receive(container: "iCloud.com.example.other", subscription: subscription),
                          receive(subscription: subscription, zone: "OtherZone"), receive(subscription: subscription, database: 2),
                          receive(subscription: "io.github.shifting-labs.shifting.inbox-\(mac).v1", zone: "inbox-\(mac)")]
    {
      #expect(refused == .noData)
    }
    #expect(await fixture.cloud.readCount == reads && !delegate.background.needsRefresh)
    let writes = await fixture.cloud.writeCount
    #expect(await receive(subscription: subscription) == .newData)
    #expect(store.tasks.count == 1 && !delegate.background.needsRefresh)
    // Only reads: a push's refresh saves nothing, not even a subscription, so it can't cause another push.
    #expect(await fixture.cloud.writeCount == writes)
    #expect(await fixture.cloud.subscriptionCounts == [0, 0])
  }

  @Test func lateAccountCompletionDoesNotRepopulateTheOldAccount() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await fixture.cloud.pauseNextRead()
    let refresh = Task { await service.refresh(store: store) }
    await fixture.cloud.waitForRead()
    service.accountChanged(store: store)
    await fixture.cloud.resumeRead()
    await refresh.value
    #expect(!service.accountVerified && service.snapshots.isEmpty && store.tasks.isEmpty && service.paired.isEmpty)
  }

  @Test func previewAndUnsignedBuildCannotCreateCloudOrDeviceIdentity() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let store = fixture.store()
    let disabled = CompanionSyncService(isEnabled: false, defaults: fixture.defaults, cacheDirectory: nil, outboxFile: nil,
                                        makeCloud: { preconditionFailure("Unsigned builds must not create CloudKit") },
                                        identity: { preconditionFailure("Unsigned builds must not read Keychain") })
    #expect(await !disabled.pair(code: "123456", macID: fixture.mac.id, phoneName: "iPhone", store: store))
    await disabled.refresh(store: store)
    await disabled.markSession()
    await disabled.endSession()
    store.enterPreview()
    let service = fixture.service()
    #expect(await !service.pair(code: "123456", macID: fixture.mac.id, phoneName: "iPhone", store: store))
    await service.refresh(store: store)
    #expect(await fixture.cloud.readCount == 0)
    #expect(service.paired.isEmpty && service.pending.isEmpty)
    #expect(fixture.defaults.data(forKey: "companionPairings") == nil)
    store.exitPreview()
    #expect(store.tasks.isEmpty)
  }

  @Test func cacheEnforcesDiskLimitAndScopeSeparation() throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let cache = CompanionSnapshotCache(directory: fixture.cache)
    for _ in 0 ..< 35 {
      cache.save(Data(repeating: 1, count: 350 * 1024), documentID: UUID(), scope: fixture.scope)
    }
    let folder = fixture.cache.appending(path: fixture.scope)
    let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey])
    let bytes = try files.reduce(0) { try $0 + $1.resourceValues(forKeys: [.fileSizeKey]).fileSize! }
    #expect(bytes <= CompanionSnapshotCache.byteLimit && files.count <= 32)
    let id = UUID()
    cache.save(Data([1, 2, 3]), documentID: id, scope: fixture.scope)
    #expect(cache.load(documentID: id, scope: String(repeating: "b", count: 64)) == nil)
    cache.remove(documentID: id, scope: fixture.scope)
    #expect(cache.load(documentID: id, scope: fixture.scope) == nil)
  }

  @Test func coldBackgroundRefreshUsesOnlyThePublicIdentityAndReads() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let foreground = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(foreground, store: store)
    try await fixture.publish(claim: claim)
    await foreground.refresh(store: store)
    let cloud = fixture.cloud
    let phone = try fixture.phone.publicIdentity
    let writes = await cloud.writeCount
    let subscriptions = await cloud.subscriptionCount
    let background = CompanionSyncService(isEnabled: true, defaults: fixture.defaults, cacheDirectory: fixture.cache, viewsDirectory: fixture.views,
                                          makeCloud: { cloud }, identity: { preconditionFailure("Background must not load a signing key") },
                                          publicIdentity: { phone })
    let coldStore = fixture.store()
    #expect(await background.refresh(store: coldStore, receiveOnly: true) == .newData)
    #expect(coldStore.tasks.count == 1 && background.accountVerified)
    #expect(await cloud.writeCount == writes)
    #expect(await cloud.subscriptionCount == subscriptions)
    try await fixture.grant(claim: claim, status: .revoked, revision: 2)
    #expect(await background.refresh(store: coldStore, receiveOnly: true) == .newData)
    #expect(coldStore.tasks.isEmpty && background.activeGrant(fixture.mac.id) == nil)
  }

  @Test func backgroundWaitsForDeviceIdentityWithoutCreatingKeysOrCloud() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    _ = try await fixture.pair(fixture.service(), store: fixture.store())
    let background = CompanionSyncService(isEnabled: true, defaults: fixture.defaults, cacheDirectory: fixture.cache, viewsDirectory: fixture.views,
                                          makeCloud: { preconditionFailure("No background cloud before device identity") },
                                          identity: { preconditionFailure("No background signing key") }, publicIdentity: { nil })
    #expect(await background.refresh(store: fixture.store(), receiveOnly: true) == .deferred)
    #expect(!background.accountVerified)
  }

  @Test func cancelledBackgroundReadCannotRestoreLateData() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let foreground = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(foreground, store: store)
    try await fixture.publish(claim: claim)
    let cloud = fixture.cloud
    let phone = try fixture.phone.publicIdentity
    let background = CompanionSyncService(isEnabled: true, defaults: fixture.defaults, cacheDirectory: fixture.cache, viewsDirectory: fixture.views,
                                          makeCloud: { cloud }, identity: { preconditionFailure("No background signing key") }, publicIdentity: { phone })
    await cloud.pauseNextRead()
    let task = Task { await background.refresh(store: store, receiveOnly: true) }
    await cloud.waitForRead()
    task.cancel()
    await cloud.resumeRead()
    #expect(await task.value == .deferred)
    #expect(store.tasks.isEmpty && background.snapshots.isEmpty)
  }

  /// A request saved in iCloud is looked for soon after and then less often, whatever pushes do, until its receipt is final.
  @Test func aRequestInICloudIsLookedForUntilItsReceiptIsFinal() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.activeGrant(fixture.mac.id))
    let id = try service.outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(id, via: fixture.cloud, grant: grant)
    let key = CloudDocument.key(.remoteReceipt, id: id)
    let looks = { await fixture.cloud.readKeys.count(where: { $0 == key }) }
    let before = await looks()
    service.lookForReceipts(gaps: Array(repeating: .milliseconds(20), count: 50))
    #expect(await waitUntil { await looks() > before })
    try await fixture.receipt(#require(service.outbox.visibleEntries.first { $0.id == id }), status: .completed, message: "Done")
    #expect(await waitUntil { service.outbox.visibleEntries.first { $0.id == id }?.receipt?.status == .completed })
    // A look already on its way when the receipt landed may still count; after that, none starts.
    try await Task.sleep(for: .milliseconds(300))
    let settled = await looks()
    try await Task.sleep(for: .milliseconds(200))
    #expect(await looks() == settled)
  }

  /// A GitHub change gets one try by a live path and never goes to iCloud, so a sleeping Mac never makes it later.
  @Test func aChangeGetsOneTryByALivePathAndNeverGoesThroughICloud() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.activeGrant(fixture.mac.id))
    let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "1", number: 41, expectedHead: String(repeating: "a", count: 40))
    let before = await fixture.cloud.writtenKinds.count(where: { $0 == .remoteRequest })
    var tries = 0
    let accepted: @MainActor (LinkMessage, UUID) async -> SignedPayload? = { _, id in
      tries += 1
      let entry = service.outbox.visibleEntries.first { $0.id == id }!
      let at = Int64(Date.now.timeIntervalSince1970 * 1000)
      let receipt = try! RequestReceipt(requestID: id, grantID: entry.grantID, phoneID: fixture.phone.id, macID: fixture.mac.id, accountScope: entry.request.accountScope,
                                        wireHash: RequestReceipt.hash(of: entry.signedRequest),
                                        requestExpiresAt: Int64((entry.request.expiresAt.timeIntervalSince1970 * 1000).rounded()), revision: 1, status: .completed,
                                        protectedOutcome: false, message: "Done on GitHub", acceptedAt: at, updatedAt: at, expiresAt: at + 86_400_000,
                                        result: .init(kind: .change, id: "mergeQueued", workspaceID: "workspace"))
      return try! fixture.mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
    }
    let merge = try service.outbox.enqueue(.changePullRequest(target: target, change: .merge), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(merge, via: fixture.cloud, grant: grant, viaLink: accepted)
    #expect(service.outbox.receipt(merge)?.result?.id == "mergeQueued")
    // Without a live path it is never sent, then or later.
    let close = try service.outbox.enqueue(.changePullRequest(target: target, change: .close), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(close, via: fixture.cloud, grant: grant)
    await service.outbox.deliver(close, via: fixture.cloud, grant: grant, viaLink: accepted)
    #expect(tries == 1)
    #expect(service.outbox.receipt(close) == nil)
    #expect(await fixture.cloud.writtenKinds.count(where: { $0 == .remoteRequest }) == before)
  }

  /// Jira is read on this iPhone with the sign-in its Mac handed over: the sites are that Mac's own, a ticket comes from Jira, and
  /// nothing asks the Mac through iCloud. Without a sign-in, a read says where to get one.
  @Test func jiraIsReadHereWithTheSignInItsMacHandedOver() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let hosting = HostingAccounts(defaults: fixture.defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    let service = fixture.service(hosting: hosting)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let mac = fixture.mac.id
    let cloud = "11111111-2222-3333-4444-555555555555"
    await service.load(.jiraSites, macID: mac, store: store)
    #expect(service.reads.state(.jiraSites, macID: mac).message?.contains("Settings → Jira") == true)
    let secret = "api-\(UUID())"
    try hosting.setJira(JSONDecoder().decode([JiraSignIn].self, from: Data(#"""
    [{"connectionID":"token","name":"Sample User","email":"dev@example.com","broker":null,"token":"\#(secret)",
      "sites":[{"cloudID":"\#(cloud)","name":"Example","url":"https://example.atlassian.net"}]}]
    """#.utf8)), from: mac)
    let routed = String("Basic \(Data("dev@example.com:\(secret)".utf8).base64EncodedString())".dropFirst("Bearer ".count))
    HostingStub.route(token: routed) { _ in StubResponse(json: #"{"key":"SHOP-7","fields":{"summary":"Fix checkout","status":{"name":"To Do","statusCategory":{"key":"new"}}}}"#) }
    defer { HostingStub.forget(routed) }
    await service.load(.jiraSites, macID: mac, store: store, forceRefresh: true)
    guard case let .jiraSites(sites) = service.reads.state(.jiraSites, macID: mac).data else {
      Issue.record("no sites")
      return
    }
    #expect(sites.sites == [ReadJiraSites.Site(connectionID: "token", cloudID: cloud, name: "Example")])
    await service.load(.jiraTicket(cloudID: cloud, issueID: "10001"), macID: mac, store: store)
    guard case let .jiraTicket(ticket) = service.reads.state(.jiraTicket(cloudID: cloud, issueID: "10001"), macID: mac).data else {
      Issue.record("no ticket")
      return
    }
    #expect(ticket.title == "Fix checkout" && ticket.category == "new" && ticket.url == "https://example.atlassian.net/browse/SHOP-7")
    #expect(HostingStub.requests(routed).count == 1)
    #expect(await !fixture.cloud.writtenKinds.contains(.readInterest))
  }

  /// A Mac that removes this iPhone takes back what it handed over: its GitHub and Jira sign-ins leave, and one typed here stays.
  @Test func aMacThatRemovesThisIPhoneTakesItsSignInsBack() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let hosting = HostingAccounts(defaults: fixture.defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    let service = fixture.service(hosting: hosting)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let token = HostingStub.route { _ in StubResponse(json: #"{"login":"example-user"}"#) }
    defer { HostingStub.forget(token) }
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token, from: fixture.mac.id)
    _ = try await hosting.add(provider: .github, serverHost: "github.example.com", token: token)
    try hosting.setJira(JSONDecoder().decode([JiraSignIn].self, from: Data(#"""
    [{"connectionID":"token","name":"Sample User","email":"dev@example.com","broker":null,"token":"api-secret",
      "sites":[{"cloudID":"11111111-2222-3333-4444-555555555555","name":"Example","url":"https://example.atlassian.net"}]}]
    """#.utf8)), from: fixture.mac.id)
    #expect(hosting.accounts.count == 2 && hosting.jiraAccounts.count == 1)
    try await fixture.grant(claim: claim, status: .revoked, revision: 2)
    await service.refresh(store: store)
    #expect(service.activeGrant(fixture.mac.id) == nil)
    #expect(hosting.accounts.map(\.macID) == [nil] && hosting.jiraAccounts.isEmpty)
  }

  /// An open app tells each Mac off the link so, at most every 2 minutes, and takes the word back when it leaves.
  @Test func anOpenAppMarksItsMacsSessionAndTakesItBackWhenItLeaves() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let key = CloudDocument.key(.sessionMark, id: fixture.phone.id)
    let now = Date.now
    await service.markSession(now: now)
    let mark = try #require(await fixture.cloud.document(for: key, macID: fixture.mac.id, accountScope: fixture.scope))
    #expect(mark.kind == .sessionMark && mark.macID == fixture.mac.id && SessionMark.phoneID(key: mark.key) == fixture.phone.id)
    #expect(try SessionMark.read(mark, now: now).macCount == 1)
    let writes = await fixture.cloud.writeCount
    await service.markSession(now: now.addingTimeInterval(60))
    #expect(await fixture.cloud.writeCount == writes)
    await service.markSession(now: now.addingTimeInterval(115))
    #expect(await fixture.cloud.writeCount == writes + 1)
    await service.endSession()
    #expect(await fixture.cloud.removedKeys == [key])
    // Nothing marked, nothing to take back.
    await service.endSession()
    #expect(await fixture.cloud.removedKeys == [key])
  }

  /// A Mac this phone reaches through its server counts like one on the link: it sends its status as it changes, so iCloud is
  /// refreshed less often and the Mac gets no session mark. Asleep, it's off the server and gets one.
  @Test func aMacOnItsServerCountsLikeOneOnTheLink() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let servers = Servers()
    let service = fixture.service(servers: servers)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let macSealing = P256.KeyAgreement.PrivateKey()
    service.server.start([fixture.mac.id: ServerAddress(macID: fixture.mac.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)],
                         grants: [grant], phone: fixture.phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    let note = try SealingKey(deviceID: fixture.mac.id, key: macSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000)
      .signed(by: fixture.mac)
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note],
                                peers: [.init(deviceID: fixture.mac.id, state: .connected, since: now)], admin: false))
    try await eventually { service.allMacsDirect }
    #expect(service.refreshesLessOften)
    let key = CloudDocument.key(.sessionMark, id: fixture.phone.id)
    await service.markSession()
    #expect(try await fixture.cloud.document(for: key, macID: fixture.mac.id, accountScope: fixture.scope) == nil)

    try server.deliver(.presence(.init(deviceID: fixture.mac.id, state: .asleep, since: now + 1000)))
    try await eventually { !service.allMacsDirect }
    await service.markSession()
    #expect(try await fixture.cloud.document(for: key, macID: fixture.mac.id, accountScope: fixture.scope) != nil)
    service.server.stop()
  }

  /// A Mac marks nothing in iCloud while this phone reaches it directly. When it leaves its server, the moment it left counts as
  /// its last contact, not its old mark, so the phone doesn't call it offline until it has been quiet as long as any Mac may be.
  @Test func aMacThatJustLeftItsServerIsNotOffline() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let clock = TestClock(fixture.hourLater)
    let servers = Servers()
    let service = fixture.service(clock: clock, servers: servers)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    service.server.start([fixture.mac.id: ServerAddress(macID: fixture.mac.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)],
                         grants: [grant], phone: fixture.phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    let note = try SealingKey(deviceID: fixture.mac.id, key: P256.KeyAgreement.PrivateKey().publicKey.derRepresentation, issuedAt: now,
                              expiresAt: now + 86_400_000).signed(by: fixture.mac)
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note],
                                peers: [.init(deviceID: fixture.mac.id, state: .connected, since: now)], admin: false))
    try await eventually { service.allMacsDirect }
    await fixture.mark(at: clock.now - 240)

    try server.deliver(.presence(.init(deviceID: fixture.mac.id, state: .away, since: now + 1000)))
    try await eventually { !service.allMacsDirect }
    await service.refresh(store: store)
    let left = try #require(Feed(store: store, sync: service, now: clock.now).macs.first)
    #expect(left.online && left.lastContact == clock.now)
    clock.now += 240
    await service.refresh(store: store)
    #expect(Feed(store: store, sync: service, now: clock.now).macs.map(\.online) == [false])
    service.server.stop()
  }

  /// The page in front, watched on the link: the Mac answers it again on its own, which marks the read watched, and the page takes
  /// the Mac's newer answer as the read changes. Leaving, the page ends the watch.
  @Test func aWatchedReadTakesTheMacsNewerAnswers() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    await service.startLink(store: store)
    let channel = try fixture.linked(service)
    channel.workspaces = ["first"]
    await service.load(.catalog, macID: fixture.mac.id, store: store)
    #expect(channel.answered == 1)
    let address = ReadAddress(macID: fixture.mac.id, query: .catalog)
    #expect(!service.reads.watched.contains(address))
    #expect(service.watch([address]))
    try await eventually { service.reads.watched.contains(address) && channel.answered == 2 }

    func listed() -> Int {
      if case let .catalog(catalog) = service.reads.state(.catalog, macID: fixture.mac.id).data {
        catalog.workspaces.count
      } else {
        0
      }
    }
    #expect(listed() == 1)
    try await Task.sleep(for: .milliseconds(5))
    channel.workspaces = ["first", "second"]
    channel.changed()
    try await eventually { listed() == 2 }

    service.unwatch([address])
    #expect(!service.reads.watched.contains(address) && channel.unwatched == 1)
  }

  /// To a Mac asleep on its server, a request goes to the server, which keeps it for the Mac, and to iCloud at once; it shows
  /// "On your server" until the Mac's receipt.
  @Test func aRequestForAnAsleepMacWaitsOnItsServerAndInICloud() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let servers = Servers()
    let service = fixture.service(servers: servers)
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let macSealing = P256.KeyAgreement.PrivateKey()
    service.server.start([fixture.mac.id: ServerAddress(macID: fixture.mac.id, host: "shifting.example.com", pin: nil, issuedAt: now, expiresAt: now + 86_400_000)],
                         grants: [grant], phone: fixture.phone, sealing: [SealingKeyPair(key: .init(), createdAt: .now)])
    try await eventually { servers.all.count == 1 }
    let server = servers.all[0]
    try server.deliver(.challenge(nonce: Data(repeating: 7, count: 32)))
    let note = try SealingKey(deviceID: fixture.mac.id, key: macSealing.publicKey.derRepresentation, issuedAt: now, expiresAt: now + 86_400_000)
      .signed(by: fixture.mac)
    try server.deliver(.welcome(protocolVersion: 1, features: [], run: UUID(), keys: [note],
                                peers: [.init(deviceID: fixture.mac.id, state: .asleep, since: now)], admin: false))
    try await eventually { service.server.connected.values.contains(true) }
    #expect(!service.directMacs.contains(fixture.mac.id))

    // The server takes the envelope as it comes.
    let taking = Task { @MainActor in
      for _ in 0 ..< 200 {
        if case let .envelope(envelope) = server.sent.last(where: {
          if case .envelope = $0 {
            true
          } else {
            false
          }
        }) {
          try server.deliver(.taken(id: envelope.id))
          return envelope
        }
        try await Task.sleep(for: .milliseconds(10))
      }
      throw PairingError.invalidData
    }
    let id = try #require(await service.send(.startTask(workspaceID: "workspace-1", prompt: "Inspect the build"), macID: fixture.mac.id, store: store))
    let envelope = try await taking.value
    try await eventually { service.outbox.visibleEntries.first?.delivery == .cloudSubmitted }
    let entry = try #require(service.outbox.visibleEntries.first)
    #expect(entry.id == id && entry.onServer)
    #expect(try await fixture.cloud.document(for: CloudDocument.key(.remoteRequest, id: id), macID: fixture.mac.id, accountScope: fixture.scope) != nil)
    // It's the request, sealed for the Mac alone.
    let opened = try Sealing.open(envelope.sealed, with: macSealing, info: Sealing.envelopeInfo(from: fixture.phone.id, to: fixture.mac.id, id: envelope.id))
    #expect(try LinkMessage.decode(opened) == .request(entry.signedRequest))
    #expect(RequestPresentation(entry: entry).title == "On your server · Waiting for Mac")
    #expect(TaskDelivery(entry, linked: false, turns: [])?.stage == .onServer)
    service.server.stop()
  }

  /// A receipt that came with a push means pushes arrive, so a send then looks only a few times; one a look found first means they
  /// don't.
  @Test func receiptsThatComeWithPushesMakeASendsLooksFewer() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    #expect(!service.pushesTrusted)
    let grant = try #require(service.activeGrant(fixture.mac.id))
    let first = try service.outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(first, via: fixture.cloud, grant: grant)
    try await fixture.receipt(#require(service.outbox.visibleEntries.first { $0.id == first }), status: .completed, message: "Done")
    await service.refreshAfterCurrent(store: store)
    #expect(service.pushesTrusted)
    let second = try service.outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Run tests"), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(second, via: fixture.cloud, grant: grant)
    // The receipt is in iCloud before the one look starts, so the look finds it however slowly the receipt was written.
    try await fixture.receipt(#require(service.outbox.visibleEntries.first { $0.id == second }), status: .completed, message: "Done")
    service.lookForReceipts(gaps: [.milliseconds(20)])
    #expect(await waitUntil { service.outbox.visibleEntries.first { $0.id == second }?.receipt?.status == .completed })
    #expect(!service.pushesTrusted)
    #expect(CompanionSyncService.trustedReceiptLookGaps.reduce(.zero, +) == .seconds(15))
  }

  @Test func failedReceiptReadKeepsTheBackgroundRefreshIncomplete() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let claim = try await fixture.pair(service, store: store)
    try await fixture.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.activeGrant(fixture.mac.id))
    let id = try service.outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: grant, phone: fixture.phone)
    await service.outbox.deliver(id, via: fixture.cloud, grant: grant)
    await fixture.cloud.failRead(CloudDocument.key(.remoteReceipt, id: id))
    #expect(await service.refresh(store: store, receiveOnly: true) == .failed)
    await fixture.cloud.failRead(nil)
    #expect(await service.refresh(store: store, receiveOnly: true) == .noData)
  }

  @Test func partialMacFailureRetainsRetryAndRevocationIsVisibleBeforeAnotherReadFinishes() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    let firstClaim = try await first.pair(service, store: store)
    try await first.publish(claim: firstClaim)
    await service.refresh(store: store)
    let secondClaim = try await second.pair(service, store: store, via: first.cloud)
    try await second.publish(claim: secondClaim)
    let secondGrantKey = CloudDocument.key(.pairingGrant, id: secondClaim.invitationID)
    for key in [secondGrantKey, CloudDocument.key(.macSnapshot, id: second.mac.id), CloudDocument.key(.sourceCheckpoint, id: second.mac.id)] {
      let document = try #require(try await second.cloud.document(for: key, macID: second.mac.id, accountScope: second.scope))
      await first.cloud.set(document)
    }
    await service.refresh(store: store)
    #expect(store.tasks.count == 2)
    try await first.snapshot(publishedAt: first.now + 1, title: "Updated first task")
    await first.cloud.failRead(secondGrantKey)
    #expect(await service.refresh(store: store, receiveOnly: true) == .failed)
    #expect(store.tasks.contains { $0.macID == first.mac.id && $0.title == "Updated first task" })
    await first.cloud.failRead(nil)
    try await first.grant(claim: firstClaim, status: .revoked, revision: 2)
    await first.cloud.pauseRead(secondGrantKey)
    let refresh = Task { await service.refresh(store: store, receiveOnly: true) }
    await first.cloud.waitForRead()
    #expect(store.tasks.allSatisfy { $0.macID == second.mac.id })
    refresh.cancel()
    await first.cloud.resumeRead()
    #expect(await refresh.value == .deferred)
    #expect(store.tasks.allSatisfy { $0.macID == second.mac.id })
  }

  /// A tapped or arriving alert's Mac is read before the others, each Mac's grant, checkpoint and snapshot in one request.
  @Test func anAlertsMacIsReadFirstWithItsDocumentsInOneRequest() async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let service = first.service()
    let store = first.store()
    let firstClaim = try await first.pair(service, store: store)
    try await first.publish(claim: firstClaim)
    await service.refresh(store: store)
    let secondClaim = try await second.pair(service, store: store, via: first.cloud)
    try await second.publish(claim: secondClaim)
    let keys = { (mac: UUID, grant: UUID) in
      [CloudDocument.key(.pairingGrant, id: grant), CloudDocument.key(.sourceCheckpoint, id: mac), CloudDocument.key(.macSnapshot, id: mac),
       CloudDocument.key(.remoteServer, id: mac)]
    }
    // Neither Mac names a server, so there's no server note to copy; a refresh still asks for one.
    for key in keys(second.mac.id, secondClaim.invitationID).dropLast() {
      let document = try #require(try await second.cloud.document(for: key, macID: second.mac.id, accountScope: second.scope))
      await first.cloud.set(document)
    }
    service.urgentMacID = second.mac.id
    await service.refresh(store: store, receiveOnly: true)
    #expect(store.tasks.count == 2 && service.urgentMacID == nil)
    #expect(await first.cloud.batches.suffix(2) == [keys(second.mac.id, secondClaim.invitationID), keys(first.mac.id, firstClaim.invitationID)])
  }

  /// Once a Mac and its catalog are both here, its repositories and Circles show, whichever came first, with nothing read for it.
  /// Here the Mac's source starts over while its status in iCloud is still the old one, so the Mac leaves until that catches up.
  @Test(arguments: [true, false]) func aMacsListsShowOnceItAndItsCatalogAreHere(catalogFirst: Bool) async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(.now)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let channel = try f.linked(service)
    channel.workspaces = ["app"]
    let source = try SourceRevision(epoch: UUID(), revision: 0)
    channel.source = source
    try await f.checkpoint(source, publishedAt: f.now + 1)
    clock.now += 61
    if catalogFirst {
      // The refresh finds it first, and a page still open reads the catalog while the Mac is gone.
      #expect(await service.refresh(store: store) == .failed)
      #expect(store.macs.isEmpty)
      await service.load(.catalog, macID: f.mac.id, store: store)
    } else {
      // The catalog's own read finds it first, so its lists show until the refresh.
      await service.load(.catalog, macID: f.mac.id, store: store)
      #expect(store.repositories.map(\.id) == ["app"])
      #expect(await service.refresh(store: store) == .failed)
    }
    #expect(store.macs.isEmpty && store.repositories.isEmpty && store.circles.isEmpty)
    #expect(service.reads.state(.catalog, macID: f.mac.id).data != nil)
    let (answered, writes) = await (channel.answered, f.cloud.writeCount)
    try await f.snapshot(publishedAt: f.now + 1, title: "Sample task", source: source)
    await service.refresh(store: store)
    #expect(store.macs.map(\.id) == [f.mac.id] && store.repositories.map(\.id) == ["app"] && store.circles.map(\.id) == ["team"])
    #expect(service.pullRequest(macID: f.mac.id, workspaceID: "app", number: 41, store: store)?.repository == "owner/app")
    #expect(channel.answered == answered)
    #expect(await f.cloud.writeCount == writes)
    service.link.stop()
  }

  /// A catalog whose load ended before it reached the lists, as pairing another Mac ends it, still shows while the check before each
  /// new read fails: at the next refresh, even a failed one, or when a page asks for what is saved.
  @Test(arguments: [true, false]) func aCatalogWhoseLoadEndedEarlyShowsOnAFailingConnection(byRefresh: Bool) async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let clock = TestClock(.now)
    let service = f.service(clock: clock)
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let channel = try f.linked(service)
    channel.workspaces = ["app"]
    channel.delay = .milliseconds(300)
    let load = Task { await service.load(.catalog, macID: f.mac.id, store: store) }
    while !service.reads.state(.catalog, macID: f.mac.id).isWaiting {
      await Task.yield()
    }
    service.cancelRefresh()
    await load.value
    #expect(service.reads.state(.catalog, macID: f.mac.id).data != nil && store.repositories.isEmpty)
    service.link.stop()
    await f.cloud.failReads(true)
    clock.now += 61
    if byRefresh {
      #expect(await service.refresh(store: store) == .failed)
    } else {
      await service.load(.catalog, macID: f.mac.id, store: store)
      service.showSavedRead(.catalog, macID: f.mac.id, store: store)
    }
    #expect(store.repositories.map(\.id) == ["app"] && store.circles.map(\.id) == ["team"])
    #expect(channel.answered == 1)
  }

  enum Gone: CaseIterable {
    case account, pairing, workspace, source
  }

  /// What an account change, a revoked pairing, a deleted workspace or a source that started over clears stays gone, in memory and
  /// on disk, however often the saved catalog is asked for; another Mac's lists stay as they are.
  @Test(arguments: Gone.allCases) func listsThatWereClearedStayCleared(_ gone: Gone) async throws {
    let first = try SyncFixture()
    let second = try SyncFixture()
    defer { first.clean(); second.clean() }
    let clock = TestClock(.now)
    let service = first.service(clock: clock)
    let store = first.store()
    let claim = try await first.join(first, service: service, store: store)
    try await second.join(first, service: service, store: store)
    let own = try first.linked(service)
    (own.workspaces, own.account) = (["app", "library"], 7)
    let channel = try second.linked(service, phone: first.phone)
    channel.workspaces = ["app"]
    for fixture in [first, second] {
      await service.load(.catalog, macID: fixture.mac.id, store: store)
    }
    func listed(_ fixture: SyncFixture, _ store: AppStore) -> [String] {
      store.repositories.filter { $0.macID == fixture.mac.id }.map(\.id)
    }
    #expect(listed(first, store) == ["app", "library"] && listed(second, store) == ["app"])
    service.link.stop()
    var left: [String] = [], others = ["app"]
    let source = try SourceRevision(epoch: UUID(), revision: 0)
    switch gone {
    case .account:
      await first.cloud.setScope(String(repeating: "b", count: 64))
      others = []
    case .pairing: try await first.grant(claim: claim, status: .revoked, revision: 2)
    case .workspace:
      try await first.delete(workspace: "library")
      left = ["app"]
    case .source: try await first.checkpoint(source, publishedAt: Int64(Date.now.timeIntervalSince1970 * 1000) + 1)
    }
    for round in 0 ..< 3 {
      if round == 1, gone == .source {
        // The Mac is back, under its new source and with no catalog from it yet.
        try await first.snapshot(publishedAt: first.now + 1, title: "Sample task", source: source)
      }
      clock.now += 61
      await service.refresh(store: store)
      for fixture in [first, second] {
        service.showSavedRead(.catalog, macID: fixture.mac.id, store: store)
      }
      #expect(listed(first, store) == left && listed(second, store) == others, "round \(round)")
    }
    #expect(gone != .source || store.macs.contains { $0.id == first.mac.id })
    if gone == .workspace {
      // The repository that stays keeps its account while its Mac's list is read again, so a pull request opened there can be acted
      // on. A row without one, as Recent may have saved it, gets it too.
      #expect(service.reads.state(.catalog, macID: first.mac.id).data == nil)
      func opened() -> PullRequestSummary? {
        service.pullRequest(macID: first.mac.id, workspaceID: "app", number: 41, store: store)
      }
      var row = try #require(opened())
      #expect(row.hostingAccountID == "7")
      let subject = HomeSubject(kind: .pullRequest, state: .open, ref: "owner/app#42", title: nil, author: "riley", workspaceID: "app", number: 42, taskID: nil,
                                workItemID: nil, ticket: nil)
      guard case let .pullRequest(linked) = Feed(store: store, sync: service).link(subject, on: first.mac.id) else { throw CocoaError(.coderReadCorrupt) }
      #expect(linked.number == 42 && linked.hostingAccountID == "7")
      row.hostingAccountID = ""
      store.rememberOpenedPullRequest(row)
      #expect(store.pullRequests.contains(row) && opened()?.hostingAccountID == "7")
    }
    let relaunched = first.service()
    let shown = first.store()
    try relaunched.showSaved(store: shown, phone: first.phone.publicIdentity)
    for fixture in [first, second] {
      relaunched.showSavedRead(.catalog, macID: fixture.mac.id, store: shown)
    }
    #expect(listed(first, shown).isEmpty && listed(second, shown) == others)
  }

  /// A catalog or issue list held here shows only for the pairing that read it, from a Mac this iPhone can read, for a day, and never
  /// over a newer one; one already shown redraws nothing.
  @Test func aHeldListShowsOnlyForItsPairingAndNeverOverANewerOne() async throws {
    let f = try SyncFixture()
    defer { f.clean() }
    let service = f.service()
    let store = f.store()
    let claim = try await f.pair(service, store: store)
    try await f.publish(claim: claim)
    await service.refresh(store: store)
    let grant = try #require(service.paired.first).grant
    let other = try PairingGrant(grantID: UUID(), claimID: grant.claimID, macID: grant.macID, accountScope: grant.accountScope, macName: grant.macName,
                                 macPublicKey: grant.macPublicKey, phoneID: grant.phoneID, phoneName: grant.phoneName, phonePublicKey: grant.phonePublicKey,
                                 issuedAt: grant.issuedAt, expiresAt: grant.expiresAt, revision: grant.revision, status: .active)
    func hold(_ id: String, at: Int64, by grant: PairingGrant, since: Date = .now) {
      let workspace = ReadWorkspace(id: id, name: id, repository: "owner/\(id)", watched: true, hostingAccountID: nil, hostingRepositoryID: nil, provider: "GITHUB",
                                    serverHost: "github.com", lastMetadataSyncAt: nil)
      let catalog = ReadCatalog(version: 1, generatedAt: at, workspaces: [workspace], circles: [], truncated: false, mac: ReadMacFacts(model: nil, version: "1.0.0"))
      service.reads.adopt(ReadViewState(sourceGrant: grant, data: .catalog(catalog), generatedAt: since), query: .catalog, macID: f.mac.id)
      service.showSavedRead(.catalog, macID: f.mac.id, store: store)
    }
    hold("other", at: f.now, by: other)
    hold("expired", at: f.now, by: grant, since: .now.addingTimeInterval(-86401))
    #expect(store.repositories.isEmpty)
    hold("app", at: f.now + 1, by: grant)
    #expect(store.repositories.map(\.id) == ["app"])
    hold("older", at: f.now, by: grant)
    #expect(store.repositories.map(\.id) == ["app"])
    hold("newer", at: f.now + 2, by: grant)
    #expect(store.repositories.map(\.id) == ["newer"])
    let redrawn = OSAllocatedUnfairLock(initialState: false)
    withObservationTracking {
      _ = (store.repositories, store.circles, store.macFacts, store.workItems)
    } onChange: {
      redrawn.withLock { $0 = true }
    }
    hold("newer", at: f.now + 2, by: grant)
    await service.refresh(store: store)
    #expect(!redrawn.withLock { $0 })

    func issues(_ title: String) -> ReadViewState {
      let item = ReadWorkItem(id: "item", title: title, kind: "issue", state: "open", priority: "none", revision: 1, updatedAt: f.now, taskIDs: [], truncated: false,
                              source: .github, ref: "#41", author: nil, labels: [], comments: nil)
      return ReadViewState(sourceGrant: grant, data: .workItems(ReadWorkItems(version: 1, generatedAt: f.now, workspaceID: "newer", workItems: [item], truncated: false)),
                           generatedAt: .now)
    }
    let query = ReadQuery.workItems(workspaceID: "newer")
    for title in ["Held", "Held later"] {
      service.reads.adopt(issues(title), query: query, macID: f.mac.id)
      service.showSavedRead(query, macID: f.mac.id, store: store)
      #expect(store.workItems.map(\.title) == ["Held"])
    }

    await f.cloud.setPresence(MacPresence(seenAt: .now, protocolVersion: CompanionProtocol.version + 1))
    await service.refresh(store: store)
    #expect(service.versionNotes[f.mac.id] != nil)
    hold("unreadable", at: f.now + 3, by: grant)
    #expect(store.repositories.map(\.id) == ["newer"])
  }

  @Test func anArrivedAlertsTaskReadIsAnsweredAndShowsFromTheSavedCopyAfterARelaunch() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let (decision, query) = try await fixture.publishDecision(service, store: store)
    let mac = fixture.mac.id
    let answer = Task { try await fixture.answer(query) }
    let start = ContinuousClock.now
    // A deadline a hosted runner can't reach while the answer is on its way, which the read ends well before.
    await service.loadAlertReads([(mac, decision.uppercased())], store: store, until: start + .seconds(30), every: .milliseconds(50))
    try await answer.value
    #expect(ContinuousClock.now - start < .seconds(30))
    #expect(service.reads.state(query, macID: mac).data != nil && !service.reads.state(query, macID: mac).isWaiting)
    // The app ended before the tap: the saved answer shows with no new iCloud read.
    let relaunched = fixture.service()
    let reopened = fixture.store()
    try relaunched.showSaved(store: reopened, phone: fixture.phone.publicIdentity)
    let reads = await fixture.cloud.readCount
    relaunched.showSavedRead(query, macID: mac, store: reopened)
    #expect(relaunched.reads.state(query, macID: mac).data != nil)
    #expect(await fixture.cloud.readCount == reads)
  }

  @Test func aFollowUpOnATaskReadOverAMinuteOldReadsTheTaskAgainAndSends() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let (_, query) = try await fixture.publishDecision(service, store: store)
    guard case let .task(workspace, taskID) = query else { throw PairingError.invalidData }
    let mac = fixture.mac.id
    let grant = try #require(service.paired.first { $0.id == mac }).grant
    // The page's last read, as a minute's poll leaves it just before the next answer arrives.
    try service.reads.adopt(ReadViewState(sourceGrant: grant, data: ReadData.decode(fixture.taskRead(query), query: query), generatedAt: .now - 70),
                            query: query, macID: mac)
    let task = TaskSummary(id: taskID, macID: mac, title: "Task", repository: "sample/app", agent: "Codex", status: .completed, currentRequest: "",
                           latestResult: nil, updatedAt: .now, elapsedSeconds: 60, workspaceID: workspace)
    let answer = Task { try await fixture.answer(query) }
    let operation = await InlineField.operation(.continue, task: task, text: "Next", store: store, sync: service)
    try await answer.value
    #expect(operation == .continueTask(workspaceID: workspace, taskID: taskID, expectedTaskVersion: 1, text: "Next"))
  }

  @Test func anAlertsUnansweredReadEndsAtItsDeadlineAndAnUnknownAlertReadsNothing() async throws {
    let fixture = try SyncFixture()
    defer { fixture.clean() }
    let service = fixture.service()
    let store = fixture.store()
    let (decision, query) = try await fixture.publishDecision(service, store: store)
    let mac = fixture.mac.id
    let writes = await fixture.cloud.writeCount
    await service.loadAlertReads([(mac, "result-\(decision)"), (UUID(), decision)], store: store, until: .now + .seconds(5))
    #expect(await fixture.cloud.writeCount == writes)
    // The clock moves only at each wait, so the last ask is 250 ms in: one more would land past the deadline. Past a second it
    // ignored the deadline and is stopped.
    let clock = StillClock()
    let start = clock.now
    let reads = Task {
      await service.loadAlertReads([(mac, decision)], store: store, until: start.advanced(by: .milliseconds(300)), every: .milliseconds(50),
                                   clock: clock)
    }
    let ticks = Task {
      while clock.now < start.advanced(by: .seconds(1)) {
        while clock.waits == 0 {
          try await Task.sleep(for: .milliseconds(5))
        }
        clock.advance(by: .milliseconds(50))
      }
      reads.cancel()
    }
    await reads.value
    ticks.cancel()
    #expect(clock.now == start.advanced(by: .milliseconds(250)))
    let state = service.reads.state(query, macID: mac)
    #expect(state.isWaiting && state.data == nil)
    #expect(await fixture.cloud.writtenKinds.suffix(1) == [.readInterest])
  }
}

final class PairingCodeRenderTests: XCTestCase {
  @MainActor
  private func descendants<T: UIView>(of type: T.Type, in view: UIView) -> [T] {
    ((view as? T).map { [$0] } ?? []) + view.subviews.flatMap { descendants(of: type, in: $0) }
  }

  @MainActor
  private func capture(_ window: UIWindow, name: String) {
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
  }
}

/// A linked Mac that answers each read as it arrives.
@MainActor
private final class AnsweringMac: LinkChannel {
  let mac: DeviceIdentity
  let certificate = LinkProtocol.certificateHash(Data("mac certificate".utf8))
  weak var link: CompanionLink?
  /// How long the Mac takes to answer a read, as one that reads GitHub first.
  var delay: Duration = .zero
  /// The repositories its catalog lists, by workspace ID, with a Circle of them all.
  var workspaces: [String] = []
  /// The hosting account it reads them with.
  var account: Int64?
  var source: SourceRevision?
  /// Answers a read other than the catalog, as a Cloud host answers a pull request's.
  var reply: ((ReadQuery) -> [String: Any]?)?
  /// The reads asked of it, and the requests sent to it, which it refuses with this when set.
  private(set) var asked: [ReadQuery] = []
  private(set) var requests: [RemoteRequest] = []
  var refusal: String?
  private var grant: PairingGrant?
  private(set) var answered = 0
  /// The read the phone watches, answered again by `changed`; and how many watches ended.
  private(set) var watching: ReadInterest?
  private(set) var unwatched = 0
  private var sent: [LinkMessage] = []
  private var frames = LinkFrames(limit: LinkProtocol.maximumFrameBytes)

  init(mac: DeviceIdentity, link: CompanionLink) {
    self.mac = mac
    self.link = link
  }

  func send(_ frame: Data) {
    for message in (try? frames.receive(frame)) ?? [] {
      sent.append(message)
      switch message {
      case let .interest(signed):
        guard let interest = try? ReadInterest.decode(signed.payload) else { continue }
        asked.append(interest.query)
        answer(interest)
      case let .request(signed):
        guard let request = try? RemoteRequest.decode(RemoteRequestAuthorization.decode(signed.payload).request) else { continue }
        requests.append(request)
        refuse(request, signed: signed)
      // A Mac that answers watches answers a new one at once.
      case let .watch(signed):
        watching = try? ReadInterest.decode(signed.payload)
        watching.map(answer)
      case .unwatch:
        watching = nil
        unwatched += 1
      default: continue
      }
    }
  }

  /// The watched read changed: the Mac answers it again.
  func changed() {
    watching.map(answer)
  }

  private func refuse(_ request: RemoteRequest, signed: SignedPayload) {
    guard let refusal, let grantID = grant?.grantID else { return }
    Task { @MainActor in
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let receipt = try RequestReceipt(requestID: request.requestID, grantID: grantID, phoneID: request.phoneID, macID: mac.id, accountScope: request.accountScope,
                                       wireHash: RequestReceipt.hash(of: signed), requestExpiresAt: Int64((request.expiresAt.timeIntervalSince1970 * 1000).rounded()),
                                       revision: 1, status: .rejected, protectedOutcome: false, message: refusal, acceptedAt: now, updatedAt: now,
                                       expiresAt: now + 86_400_000, result: nil)
      try link?.received(LinkFrames.encode(.receipt(mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt))), on: self, from: mac.id)
    }
  }

  private func answer(_ interest: ReadInterest) {
    // After the phone starts waiting for it, as a real answer arrives.
    Task { @MainActor in
      try await Task.sleep(for: delay)
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      if let reply, let value = reply(interest.query) {
        let source = try self.source ?? SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0)
        let projection = try ReadProjection(source: source, interest: interest, generatedAt: now, status: .ok, data: JSONSerialization.data(withJSONObject: value))
        answered += 1
        return try link?.received(LinkFrames.encode(.projection(mac.sign(payload: projection.encoded(), purpose: .readProjection))), on: self, from: mac.id)
      }
      let hosting: [String: Any] = account.map { ["hostingAccountID": $0, "hostingRepositoryID": 70] } ?? [:]
      let listed: [[String: Any]] = workspaces.map {
        ["id": $0, "name": $0, "repository": "owner/\($0)", "watched": true, "provider": "GITHUB", "serverHost": "github.com"]
          .merging(hosting) { _, new in new }
      }
      let circles: [[String: Any]] = workspaces.isEmpty ? [] : [["id": "team", "hostingAccountID": 1, "provider": "GITHUB", "serverHost": "github.com", "name": "Team",
                                                                 "repositories": workspaces.map { "owner/\($0)" }, "memberLogins": ["alex"]]]
      let data = try JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": now, "truncated": false, "workspaces": listed,
                                                             "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": circles])
      let source = try self.source ?? SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0)
      let projection = try ReadProjection(source: source, interest: interest, generatedAt: now, status: .ok, data: data)
      answered += 1
      try link?.received(LinkFrames.encode(.projection(mac.sign(payload: projection.encoded(), purpose: .readProjection))), on: self, from: mac.id)
    }
  }

  func cancel() {}

  /// The Mac's side: a challenge, then a welcome once the phone's hello checks out.
  func handshake(grant: PairingGrant) throws {
    self.grant = grant
    let nonce = try LinkProtocol.nonce()
    try link?.received(LinkFrames.encode(.challenge(nonce)), on: self, from: mac.id)
    guard case let .hello(signed) = sent.last else { throw LinkError.invalidFrame }
    let hello = try signed.verifiedLinkHello(grants: [grant], macID: mac.id, nonce: nonce, certificate: certificate,
                                             now: Int64(Date.now.timeIntervalSince1970 * 1000)).0
    let welcome = try LinkWelcome(macID: mac.id, phoneID: grant.phoneID, phoneNonce: hello.phoneNonce, certificate: certificate)
    try link?.received(LinkFrames.encode(.welcome(welcome.signed(by: mac))), on: self, from: mac.id)
  }
}

/// The sync service's clock, moved by hand.
@MainActor
private final class TestClock {
  var now: Date

  init(_ now: Date) {
    self.now = now
  }
}

@MainActor
private struct SyncFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  let scope = String(repeating: "a", count: 64)
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  let suite = "ShiftingSyncTests.\(UUID())"
  let defaults: UserDefaults
  let cache = FileManager.default.temporaryDirectory.appending(path: "companion-cache-\(UUID())")
  var outboxFile: URL {
    cache.appendingPathExtension("outbox")
  }

  var failureLog: URL {
    cache.appendingPathExtension("failures")
  }

  /// Each fixture's own saved reads, so tests running side by side never share them.
  var views: URL {
    cache.appendingPathExtension("views")
  }

  let cloud: TestCompanionCloud
  let invitation: PairingInvitation

  init() throws {
    defaults = try #require(UserDefaults(suiteName: suite))
    cloud = TestCompanionCloud(scope: scope)
    invitation = try PairingInvitation.create(mac: mac.publicIdentity, name: "Test Mac", accountScope: scope, now: now)
  }

  /// An hour after the Mac published its status, so only its mark says it is awake.
  var hourLater: Date {
    Date(milliseconds: now + 3_600_000)
  }

  func service(clock: TestClock? = nil, servers: Servers? = nil, hosting: HostingAccounts? = nil) -> CompanionSyncService {
    let cloud = cloud
    let phone = phone
    return CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: cache, viewsDirectory: views, outboxFile: outboxFile, failureLog: failureLog,
                                makeCloud: { cloud }, identity: { phone }, publicIdentity: { try phone.publicIdentity },
                                sealing: { [SealingKeyPair(key: .init(), createdAt: .now)] }, hosting: hosting, serverSocket: { _, _ in servers?.make() ?? ScriptedServer() },
                                clock: { clock?.now ?? .now })
  }

  /// The Macs' presence mark, as one that marks every minute leaves it.
  func mark(at seen: Date, everyMinute: Bool = true) async {
    await cloud.setPresence(MacPresence(seenAt: seen, protocolVersion: CompanionProtocol.version, everyMinute: everyMinute))
  }

  /// Pairs this Mac with `service` in `first`'s iCloud, beside its own, and refreshes.
  @discardableResult
  func join(_ first: SyncFixture, service: CompanionSyncService, store: AppStore) async throws -> PairingClaimPayload {
    let claim = try await pair(service, store: store, via: first.cloud)
    try await publish(claim: claim)
    for key in [CloudDocument.key(.pairingGrant, id: claim.invitationID), CloudDocument.key(.sourceCheckpoint, id: mac.id),
                CloudDocument.key(.macSnapshot, id: mac.id)]
    {
      let document = try #require(try await cloud.document(for: key, macID: mac.id, accountScope: first.scope))
      await first.cloud.set(document)
    }
    await service.refresh(store: store)
    return claim
  }

  func store() -> AppStore {
    AppStore(defaults: defaults)
  }

  /// This paired Mac on the Wi-Fi link, beside any other, answering every read at once. `phone`: the service's, when another fixture's.
  func linked(_ service: CompanionSyncService, phone: DeviceIdentity? = nil, as computer: DeviceIdentity? = nil) throws -> AnsweringMac {
    let mac = computer ?? mac
    let grant = try #require(service.paired.first { $0.id == mac.id }).grant
    let channel = AnsweringMac(mac: mac, link: service.link)
    service.link.start(grants: service.paired.map(\.grant), phone: phone ?? self.phone, browse: false)
    service.link.attach(channel, to: mac.id)
    service.link.opened(channel, to: mac.id, certificate: channel.certificate)
    try channel.handshake(grant: grant)
    return channel
  }

  func clean() {
    defaults.removePersistentDomain(forName: suite)
    try? FileManager.default.removeItem(at: cache)
    try? FileManager.default.removeItem(at: outboxFile)
    try? FileManager.default.removeItem(at: failureLog)
    try? FileManager.default.removeItem(at: views)
    try? FileManager.default.removeItem(at: views.appendingPathExtension("lists"))
  }

  /// Saves a Cloud host's grant beside the Mac, as pairing through the server leaves it; a service made after sees it.
  func addHost() throws -> DeviceIdentity {
    let host = DeviceIdentity()
    let grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: host.id, accountScope: PairingAccount.scope(hostID: host.id), macName: "Cloud host",
                                 macPublicKey: host.publicIdentity.publicKey, phoneID: phone.id, phoneName: "Test iPhone",
                                 phonePublicKey: phone.publicIdentity.publicKey, issuedAt: now, expiresAt: now + 86_400_000, revision: 1, status: .active)
    let data = try #require(defaults.data(forKey: "companionPairings"))
    var saved = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    saved["paired"] = try #require(saved["paired"] as? [Any]) + [JSONSerialization.jsonObject(with: JSONEncoder().encode(["grant": grant]))]
    try defaults.set(JSONSerialization.data(withJSONObject: saved), forKey: "companionPairings")
    return host
  }

  func pair(_ service: CompanionSyncService, store: AppStore, via cloud: TestCompanionCloud? = nil) async throws -> PairingClaimPayload {
    try await (cloud ?? self.cloud).offer(invitation, mac: mac)
    #expect(await service.pair(code: "123456", macID: mac.id, phoneName: "Test iPhone", store: store))
    return try PairingClaimPayload.decode(#require(service.pending.first).claim.payload)
  }

  func publish(claim: PairingClaimPayload, snapshot published: Bool = true) async throws {
    try await grant(claim: claim)
    try await checkpoint(SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0), publishedAt: now)
    if published {
      try await snapshot(publishedAt: now, title: "Sample task")
    }
  }

  func checkpoint(_ source: SourceRevision, recent: [SourceCheckpoint.Reference] = [], publishedAt: Int64) async throws {
    let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: scope, source: source, recent: recent, publishedAt: publishedAt,
                                          expiresAt: publishedAt + SourceDeletion.retention)
    let signed = try mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint)
    try await cloud.set(CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                      expiresAt: Date(timeIntervalSince1970: Double(checkpoint.expiresAt) / 1000), payload: signed.encoded()))
  }

  /// The Mac deletes a workspace, as its first change since pairing.
  func delete(workspace: String) async throws {
    let now = Int64(Date.now.timeIntervalSince1970 * 1000) + 1
    let source = try SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 1)
    let marker = try SourceDeletion(macID: mac.id, accountScope: scope, deletionID: UUID(), source: source, kind: .workspace,
                                    sourceID: workspace, workspaceID: workspace, deletedAt: now, issuedAt: now, expiresAt: now + SourceDeletion.retention)
    try await cloud.set(CloudDocument(key: CloudDocument.key(.sourceDeletion, id: marker.deletionID), kind: .sourceDeletion, macID: mac.id,
                                      expiresAt: Date(timeIntervalSince1970: Double(now + SourceDeletion.retention) / 1000),
                                      payload: mac.sign(payload: marker.encoded(), purpose: .sourceDeletion).encoded()))
    try await checkpoint(source, recent: [SourceCheckpoint.Reference(deletionID: marker.deletionID, revision: 1)], publishedAt: now)
  }

  func grant(claim: PairingClaimPayload, status: PairingGrantStatus = .active, revision: Int64 = 1, macName: String = "Test Mac") async throws {
    let value = try PairingGrant(grantID: claim.invitationID, claimID: claim.claimID, macID: mac.id, accountScope: scope,
                                 macName: macName, macPublicKey: mac.publicIdentity.publicKey, phoneID: claim.phoneID, phoneName: "Test iPhone",
                                 phonePublicKey: claim.phonePublicKey, issuedAt: now, expiresAt: now + 86_400_000, revision: revision, status: status)
    let signed = try mac.sign(payload: value.encoded(), purpose: .pairingGrant)
    let document = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: value.grantID), kind: .pairingGrant, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), payload: signed.encoded())
    await cloud.set(document)
  }

  /// The Mac's signed receipt for this phone's request, as iCloud holds it.
  func receipt(_ entry: OutboxEntry, status: RequestReceipt.Status, message: String) async throws {
    let at = Int64(Date.now.timeIntervalSince1970 * 1000)
    let value = try RequestReceipt(requestID: entry.id, grantID: entry.grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                                   wireHash: RequestReceipt.hash(of: entry.signedRequest),
                                   requestExpiresAt: Int64((entry.request.expiresAt.timeIntervalSince1970 * 1000).rounded()), revision: 1, status: status,
                                   protectedOutcome: status == .uncertain, message: message, acceptedAt: at, updatedAt: at, expiresAt: at + 30 * 86_400_000, result: nil)
    let signed = try mac.sign(payload: value.encoded(), purpose: .remoteReceipt)
    try await cloud.set(CloudDocument(key: CloudDocument.key(.remoteReceipt, id: entry.id), kind: .remoteReceipt, macID: mac.id,
                                      expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), payload: signed.encoded()))
  }

  /// Pairs `service` and publishes a snapshot with one pending approval: the alert's id and the task read its card needs.
  func publishDecision(_ service: CompanionSyncService, store: AppStore) async throws -> (alertID: String, read: ReadQuery) {
    let id = UUID().uuidString.lowercased()
    let task = UUID().uuidString.lowercased()
    let decision = try SnapshotProjection.Attention(id: id, kind: .decision, workspaceID: "workspace-1", taskID: task, turnID: UUID().uuidString,
                                                    decisionID: id, title: "Allow a command", occurredAt: now, revision: 0, status: .pending,
                                                    expiresAt: now + 300_000 + 7 * 86_400_000, deadline: now + 300_000, ask: .approval)
    let claim = try await pair(service, store: store)
    try await publish(claim: claim)
    try await snapshot(publishedAt: now, title: "Sample task", attention: [decision], lifetime: 8 * 86_400_000)
    await service.refresh(store: store, receiveOnly: true)
    return (id, .task(workspaceID: "workspace-1", taskID: task))
  }

  /// The Mac's answer to this iPhone's read interest for a task, once the interest is in iCloud.
  func answer(_ query: ReadQuery) async throws {
    let key = try CloudDocument.key(.readInterest, id: query.cacheID(accountScope: scope, macID: mac.id, phoneID: phone.id))
    var stored = await cloud.stored(key)
    while stored == nil {
      try await Task.sleep(for: .milliseconds(10))
      stored = await cloud.stored(key)
    }
    let interest = try ReadInterest.decode(SignedPayload.decode(#require(stored).payload).payload)
    let data = try taskRead(query)
    let projection = try ReadProjection(source: SourceRevision(epoch: #require(UUID(uuidString: "00000000-0000-0000-0000-000000000001")), revision: 0),
                                        interest: interest, generatedAt: Int64(Date.now.timeIntervalSince1970 * 1000), status: .ok, data: data)
    try await cloud.set(CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                      expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000),
                                      payload: mac.sign(payload: projection.encoded(), purpose: .readProjection).encoded()))
  }

  /// The Mac's read of an idle task that takes a follow-up.
  func taskRead(_ query: ReadQuery) throws -> Data {
    guard case let .task(workspaceID, taskID) = query else { throw PairingError.invalidData }
    return try JSONSerialization.data(withJSONObject: [
      "version": 1, "generatedAt": now, "workspaceID": workspaceID, "taskID": taskID, "title": "Task", "repository": "sample/app", "agent": "Codex",
      "state": "OPEN", "taskVersion": 1, "interactive": true, "followUpAvailability": "available", "updatedAt": now, "currentTurn": NSNull(),
      "latestResult": NSNull(), "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [],
      "decisionsUnavailable": false, "truncated": false,
    ])
  }

  /// The Mac's signed snapshot, put in iCloud unless `publish` is false, as when the link carries it.
  @discardableResult
  func snapshot(publishedAt: Int64, title: String, attention: [SnapshotProjection.Attention] = [], lifetime: Int64 = 86_400_000,
                publish: Bool = true, macName: String = "Test Mac", source: SourceRevision? = nil) async throws -> SignedPayload
  {
    let task = try SnapshotProjection.Task(id: "task-1", workspaceID: "workspace-1", title: title, repository: "sample/app",
                                           kind: .task, targetID: "target-1", status: .running, startedAt: now - 1000, agent: "Codex")
    let value = try MacSnapshot(source: source ?? SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: mac.id, accountScope: scope, macName: macName, publishedAt: publishedAt,
                                expiresAt: publishedAt + lifetime, snapshot: SnapshotProjection(tasks: [task], truncated: false, attention: attention))
    let signed = try mac.sign(payload: value.encoded(), purpose: .macSnapshot)
    if publish {
      let document = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                       expiresAt: Date(timeIntervalSince1970: Double(value.expiresAt) / 1000), retainWhileActive: true, payload: signed.encoded())
      await cloud.set(document)
    }
    return signed
  }
}

private actor TestCompanionCloud: CompanionCloud {
  var scope: String
  private var presenceMark: MacPresence?
  private var failingPresence: Set<UUID> = []
  private var presencePaused = false
  private var documents: [String: CloudDocument] = [:]
  private var pairingHosts: [UUID: PairingCodeHost] = [:]
  private var failing = false
  private var failure = CloudKitConnectionError.connectionFailed
  private var accountScopeFailure: CloudKitConnectionError?
  private var pause = false
  private var pausedKey: String?
  private var failingKey: String?
  private var blocked: CheckedContinuation<Void, Never>?
  private var waiter: CheckedContinuation<Void, Never>?
  private(set) var readCount = 0
  private(set) var readKeys: [String] = []
  private(set) var writeCount = 0
  private(set) var subscriptionCount = 0
  private(set) var writtenKinds: [CloudDocument.Kind] = []

  init(scope: String) {
    self.scope = scope
  }

  private var alertSubscriptionCount = 0
  private var failingSubscriptions = (changes: false, alerts: false)

  /// How often the change subscription and the alert subscription were checked.
  var subscriptionCounts: [Int] {
    [subscriptionCount, alertSubscriptionCount]
  }

  func failSubscriptions(changes: Bool = false, alerts: Bool = false) {
    failingSubscriptions = (changes, alerts)
  }

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) throws {
    subscriptionCount += 1
    if failingSubscriptions.changes {
      throw CloudKitConnectionError.connectionFailed
    }
  }

  func ensureAlertSubscription(accountScope _: String) throws {
    alertSubscriptionCount += 1
    if failingSubscriptions.alerts {
      throw CloudKitConnectionError.connectionFailed
    }
  }

  func setPresence(_ value: MacPresence?) {
    presenceMark = value
  }

  func failPresence(_ macIDs: Set<UUID>) {
    failingPresence = macIDs
  }

  /// Holds the next presence answer, which keeps the mark it found, until `resumeRead`.
  func pausePresence() {
    presencePaused = true
  }

  func presence(macID: UUID, accountScope _: String) async throws -> MacPresence? {
    let mark = presenceMark
    if presencePaused {
      presencePaused = false
      await withCheckedContinuation { blocked = $0; waiter?.resume(); waiter = nil }
    }
    if failingPresence.contains(macID) {
      throw CloudKitConnectionError.connectionFailed
    }
    return mark
  }

  func accountScope() throws -> String {
    if let accountScopeFailure {
      throw accountScopeFailure
    }
    return scope
  }

  func failAccountScope(with error: CloudKitConnectionError? = .connectionFailed) {
    accountScopeFailure = error
  }

  func setScope(_ value: String) {
    scope = value
  }

  func failReads(_ value: Bool, with error: CloudKitConnectionError = .connectionFailed) {
    failing = value
    failure = error
  }

  func failRead(_ key: String?) {
    failingKey = key
  }

  func pauseRead(_ key: String) {
    pausedKey = key
  }

  func set(_ document: CloudDocument) {
    documents[document.key] = document
  }

  func remove(_ key: String) {
    documents.removeValue(forKey: key)
  }

  /// What a key holds, without counting as this iPhone's read.
  func stored(_ key: String) -> CloudDocument? {
    documents[key]
  }

  func pauseNextRead() {
    pause = true
  }

  func waitForRead() async {
    if blocked != nil {
      return
    }
    await withCheckedContinuation { waiter = $0 }
  }

  func resumeRead() {
    blocked?.resume(); blocked = nil
  }

  func takePausedRead() -> CheckedContinuation<Void, Never>? {
    defer { blocked = nil }
    return blocked
  }

  private(set) var batches: [[String]] = []

  func documents(for keys: [String], macID: UUID, accountScope: String) async throws -> [String: CloudDocument] {
    batches.append(keys)
    var found: [String: CloudDocument] = [:]
    for key in keys {
      found[key] = try await document(for: key, macID: macID, accountScope: accountScope)
    }
    return found
  }

  func document(for key: String, macID _: UUID, accountScope _: String) async throws -> CloudDocument? {
    readCount += 1
    readKeys.append(key)
    let value = documents[key]
    if pause || pausedKey == key {
      pause = false
      pausedKey = nil
      await withCheckedContinuation { blocked = $0; waiter?.resume(); waiter = nil }
    }
    if failing || failingKey == key {
      throw failing ? failure : CloudKitConnectionError.connectionFailed
    }
    return value
  }

  @discardableResult
  func offer(_ invitation: PairingInvitation, mac: DeviceIdentity, code: String = "123456") throws -> UUID {
    let host = try PairingCodeHost(invitation: invitation, mac: mac, code: code, now: Int64(Date.now.timeIntervalSince1970 * 1000))
    pairingHosts[host.offerID] = host
    let document = try CloudDocument(key: CloudDocument.key(.pairingOffer, id: mac.id), kind: .pairingOffer, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(invitation.expiresAt) / 1000), payload: host.offer.encoded())
    documents[document.key] = document
    return host.offerID
  }

  func documentHints(of kind: CloudDocument.Kind, limit: Int, accountScope _: String) -> [CloudDocumentChange] {
    documents.values.filter { $0.kind == kind }.sorted { $0.key < $1.key }.prefix(limit).map {
      CloudDocumentChange(key: $0.key, kind: $0.kind, macID: $0.macID, expiresAt: $0.expiresAt)
    }
  }

  func putDocument(_ document: CloudDocument, accountScope _: String) throws {
    writeCount += 1
    writtenKinds.append(document.kind)
    documents[document.key] = document
    if document.kind == .pairingExchange {
      let signed = try SignedPayload.decode(document.payload)
      let exchange = try PairingCodeExchange.decode(signed.payload)
      let host = try #require(pairingHosts[exchange.offerID])
      let response = try host.respond(to: signed, now: Int64(Date.now.timeIntervalSince1970 * 1000))
      let result = try CloudDocument(key: CloudDocument.key(.pairingResponse, id: exchange.offerID), kind: .pairingResponse,
                                     macID: document.macID, expiresAt: document.expiresAt, payload: response.encoded())
      documents[result.key] = result
    }
  }

  private(set) var removedKeys: [String] = []

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) async throws {
    removedKeys.append(key)
  }

  func contentBytes(accountScope _: String) -> Int64? {
    4096
  }

  private(set) var sweeps = 0

  func cleanExpiredDocuments(accountScope _: String) {
    sweeps += 1
  }
}
