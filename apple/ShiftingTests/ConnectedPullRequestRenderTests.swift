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
import os
@testable import Shifting
import ShiftingSync
import SwiftUI
import XCTest

final class ConnectedPullRequestRenderTests: XCTestCase {
  @MainActor
  func testConnectedPRLightAndDarkLargeText() async throws {
    try await render(style: .light, largeText: false)
    try await render(style: .dark, largeText: true)
  }

  @MainActor
  func testAPairingTheMacNoLongerPublishesIsMarkedUnconfirmed() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "Pairing-unconfirmed-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity })
    _ = await sync.refresh(store: store)
    XCTAssertEqual(sync.paired.first?.statusText, "Approved by Mac")
    // As after the Mac dropped this iPhone or its iCloud data was reset.
    await cloud.removeDocument(CloudDocument.key(.pairingGrant, id: grant.grantID), macID: grant.macID, accountScope: fixture.scope,
                               matchingPayload: nil)
    _ = await sync.refresh(store: store)
    XCTAssertEqual(sync.paired.first?.statusText, "Not confirmed by Mac")
    XCTAssertNotNil(sync.paired.first?.unconfirmedSince)
    XCTAssertTrue(sync.message?.contains("forget that Mac here and pair again") == true)
    XCTAssertNil(sync.snapshots[fixture.mac.id])
    sync.accountChanged(store: store)
  }

  @MainActor
  func testMissingSignInNamesTheMacsAccountWithoutAskingTheMac() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-sign-in-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    _ = await sync.refresh(store: store)
    let query = ReadQuery.pullRequests(workspaceID: "workspace", page: 1, pageSize: 30)
    // The Mac's repository list goes to iCloud first; its answer is there when the screen asks again.
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    await sync.load(query, macID: fixture.mac.id, store: store)
    let state = sync.reads.state(query, macID: fixture.mac.id)
    XCTAssertNil(state.data)
    XCTAssertFalse(state.isUnavailable)
    XCTAssertEqual(state.message, "Sign in to github.com as example-user in Settings → GitHub and GitLab to read pull requests on this iPhone.")
    // The page offers GitHub's sign-in instead of a Retry that can't help.
    XCTAssertEqual(sync.signInNeeded(workspaceID: "workspace", macID: fixture.mac.id), .github)
    let interests = await cloud.interests
    XCTAssertEqual(interests.map(\.query), [.catalog])
    sync.accountChanged(store: store)
  }

  @MainActor
  func testFailedRefreshKeepsRecentAndStaleDataWithoutActionAuthority() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-failure-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let failing = OSAllocatedUnfairLock(initialState: false)
    let token = HostingStub.route { request in
      failing.withLock { $0 } ? StubResponse(status: 502, json: "{}") : PRRenderCloud.github(request, fixture: fixture)
    }
    defer { HostingStub.forget(token) }
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    _ = await sync.refresh(store: store)
    store.rememberOpenedPullRequest(fixture.request())
    store.visit(fixture.request())
    let query = ReadQuery.pullRequest(workspaceID: "workspace", number: 12)
    // The Mac's repository list goes to iCloud first; its answer is there when the screen asks again.
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    await sync.load(query, macID: fixture.mac.id, store: store)
    let received = sync.reads.state(query, macID: fixture.mac.id)
    _ = try PullRequestActionContext(read: received, request: fixture.request(), grant: grant, requiresWrite: true)

    failing.withLock { $0 = true }
    await sync.load(query, macID: fixture.mac.id, store: store, forceRefresh: true)
    let failed = sync.reads.state(query, macID: fixture.mac.id)
    XCTAssertEqual(failed.data, received.data)
    XCTAssertTrue(failed.isCached && failed.isStale && !failed.isUnavailable)
    XCTAssertNotNil(failed.message)
    XCTAssertThrowsError(try PullRequestActionContext(read: failed, request: fixture.request(), grant: grant, requiresWrite: true))
    XCTAssertEqual(store.filteredPullRequests(section: .recent).count, 1)
    sync.accountChanged(store: store)
  }

  /// A pull request reads its host with this iPhone's sign-in from its Mac's last list, kept when the Mac's data changes and after a
  /// relaunch: nothing waits for a new list, and the Mac is asked for none.
  @MainActor
  func testAPullRequestReadsItsHostWhileItsMacsListIsAway() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-kept-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let token = HostingStub.route { PRRenderCloud.github($0, fixture: fixture) }
    defer { HostingStub.forget(token) }
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    func service() -> CompanionSyncService {
      CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil, makeCloud: { cloud }, identity: { fixture.phone },
                           publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    }
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = service()
    _ = await sync.refresh(store: store)
    // The Mac's repository list goes to iCloud first; its answer is there when asked again, and this iPhone keeps it.
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    XCTAssertNotNil(sync.reads.state(.catalog, macID: fixture.mac.id).data)
    // As when the Mac's data changes: this iPhone's reads are cleared, and the Mac is asleep, so no new list comes.
    sync.reads.clear(macID: fixture.mac.id)
    let query = ReadQuery.pullRequest(workspaceID: "workspace", number: 12)
    await sync.load(query, macID: fixture.mac.id, store: store)
    let read = sync.reads.state(query, macID: fixture.mac.id)
    XCTAssertNil(read.message)
    XCTAssertNil(sync.reads.state(.catalog, macID: fixture.mac.id).data)
    _ = try PullRequestActionContext(read: read, request: fixture.request(), grant: grant, requiresWrite: true)

    // After a relaunch, before any list is read.
    let fresh = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let relaunched = service()
    XCTAssertNotNil(relaunched.repository("workspace", macID: fixture.mac.id))
    _ = await relaunched.refresh(store: fresh)
    await relaunched.load(query, macID: fixture.mac.id, store: fresh)
    XCTAssertNil(relaunched.reads.state(query, macID: fixture.mac.id).message)
    XCTAssertNil(relaunched.reads.state(.catalog, macID: fixture.mac.id).data)
    _ = try PullRequestActionContext(read: relaunched.reads.state(query, macID: fixture.mac.id), request: fixture.request(), grant: grant, requiresWrite: true)
    let interests = await cloud.interests
    XCTAssertEqual(interests.map(\.query), [.catalog])
    sync.accountChanged(store: store)
    relaunched.accountChanged(store: fresh)
  }

  /// A repository no Mac lists is read and acted on with this iPhone's own sign-in, and its ID never reaches a Mac: no read, request
  /// or outbox entry names it, even when one is asked for. The token goes only to its own account's host.
  @MainActor
  func testARepositoryNoMacListsNeverReachesAMac() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-phone-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let token = HostingStub.route { PRRenderCloud.github($0, fixture: fixture) }
    defer { HostingStub.forget(token) }
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil, makeCloud: { cloud }, identity: { fixture.phone },
                                    publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    _ = await sync.refresh(store: store)
    let macID = fixture.mac.id
    let workspaceID = try XCTUnwrap(PhoneRepository(provider: .github, serverHost: "github.com", name: "example/project")).workspaceID
    let pull = try XCTUnwrap(sync.pullRequest(macID: macID, workspaceID: workspaceID, number: 12, store: store))
    XCTAssertEqual(pull.hostingAccountID, "0")
    XCTAssertFalse(pull.isWatched)
    let query = ReadQuery.pullRequest(workspaceID: workspaceID, number: 12)
    await sync.load(query, macID: macID, store: store)
    let read = sync.reads.state(query, macID: macID)
    guard case let .pullRequest(detail) = read.data else { return XCTFail("no pull request: \(read.message ?? "")") }
    XCTAssertEqual(detail.workspaceID, workspaceID)
    let discussion = PullRequestScreen.discussionQuery(pull, head: fixture.head)
    await sync.load(discussion, macID: macID, store: store)
    XCTAssertNotNil(sync.reads.state(discussion, macID: macID).data)

    // Approve and comment go to the host, each once.
    let context = try PullRequestActionContext(read: read, request: pull, grant: grant, requiresWrite: false)
    let approved = await sync.write(.review(.approve, body: ""), context: context, store: store)
    XCTAssertEqual(try approved.get(), .reviewed(.approve))
    let failure = await sync.comment("Looks good.", number: 12, pullRequest: true, workspaceID: workspaceID, macID: macID)
    XCTAssertNil(failure)

    // What only a Mac has is never asked of it for this repository.
    await sync.load(.pullRequestReview(workspaceID: workspaceID, number: 12, expectedHead: fixture.head, page: 1, pageSize: 20), macID: macID, store: store)
    for operation: RemoteOperation in [.startReview(target: context.target, commits: []), .submitReview(target: context.target, reviewID: "review", event: "APPROVE"),
                                       .startTask(workspaceID: workspaceID, prompt: "Cap the upload size")]
    {
      let sent = await sync.send(operation, macID: macID, store: store)
      XCTAssertNil(sent)
    }
    let (interests, requests) = await (cloud.interests, cloud.remoteRequests)
    XCTAssertTrue(interests.isEmpty)
    XCTAssertEqual(requests, 0)
    XCTAssertTrue(sync.outbox.visibleEntries.isEmpty)
    let sentToHost = HostingStub.requests(token)
    XCTAssertTrue(sentToHost.allSatisfy { $0.url.hasPrefix("https://api.github.com/") }, "\(sentToHost.map(\.url))")
    XCTAssertEqual(sentToHost.filter { $0.method == "POST" && !$0.url.hasSuffix("/graphql") }.map(\.url),
                   ["https://api.github.com/repos/example/project/pulls/12/reviews", "https://api.github.com/repos/example/project/issues/12/comments"])
    sync.accountChanged(store: store)
  }

  /// A Mac-handed sign-in the host refuses is asked for again, once, and the read retried; a typed one is not.
  @MainActor
  func testARefusedMacSignInIsRenewedOnceAndTheReadRetried() async throws {
    for (handed, answers) in [(true, true), (true, false), (false, true)] {
      let fixture = PRDetailFixture(now: .now)
      let suite = "PR-renew-\(UUID().uuidString)"
      let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
      defer { defaults.removePersistentDomain(forName: suite) }
      let grant = try fixture.grant()
      struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
      try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
      let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
      let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
      // The old token still names its user but every read is refused, as an expired GitLab OAuth token is.
      let expired = HostingStub.route { request in
        request.url.hasSuffix("/user") ? PRRenderCloud.github(request, fixture: fixture) : StubResponse(status: 401, json: #"{"message": "Bad credentials"}"#)
      }
      let fresh = HostingStub.route { PRRenderCloud.github($0, fixture: fixture) }
      defer { HostingStub.forget(expired); HostingStub.forget(fresh) }
      let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
      _ = try await hosting.add(provider: .github, serverHost: "github.com", token: expired, from: handed ? fixture.mac.id : nil)
      let asked = TestBox<[UUID]>([])
      let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                      makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting,
                                      askForSignIn: { mac, provider in
                                        XCTAssertEqual(provider, .github)
                                        asked.value.append(mac)
                                        guard answers else { return false }
                                        _ = try? await hosting.add(provider: .github, serverHost: "github.com", token: fresh, from: mac)
                                        return true
                                      })
      _ = await sync.refresh(store: store)
      let query = ReadQuery.pullRequest(workspaceID: "workspace", number: 12)
      // The Mac's repository list goes to iCloud first; its answer is there when the screen asks again.
      await sync.load(.catalog, macID: fixture.mac.id, store: store)
      await sync.load(query, macID: fixture.mac.id, store: store)
      await sync.load(query, macID: fixture.mac.id, store: store, forceRefresh: true)
      let state = sync.reads.state(query, macID: fixture.mac.id)
      XCTAssertEqual(asked.value, handed ? [fixture.mac.id] : [])
      if handed, answers {
        XCTAssertNil(state.message)
        XCTAssertNotNil(state.data)
      } else {
        XCTAssertNil(state.data)
        XCTAssertEqual(state.message, handed ? "github.com refused this iPhone's sign-in from \(grant.macName). Open Shifting on \(grant.macName), then retry."
          : "github.com refused this iPhone's sign-in for example-user. Add the account again in Settings.")
      }
      sync.accountChanged(store: store)
    }
  }

  @MainActor
  func testWritesGoToTheHostAndReadThePullRequestAgain() async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-write-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let reviews = OSAllocatedUnfairLock(initialState: StubResponse(json: "{}"))
    let token = HostingStub.route { request in
      request.url.hasSuffix("/pulls/12/reviews") ? reviews.withLock { $0 } : PRRenderCloud.github(request, fixture: fixture)
    }
    defer { HostingStub.forget(token) }
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    _ = await sync.refresh(store: store)
    let query = ReadQuery.pullRequest(workspaceID: "workspace", number: 12)
    // The Mac's repository list goes to iCloud first; its answer is there when the screen asks again.
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    await sync.load(query, macID: fixture.mac.id, store: store)
    let context = try PullRequestActionContext(read: sync.reads.state(query, macID: fixture.mac.id), request: fixture.request(), grant: grant, requiresWrite: false)
    func detailReads() -> Int {
      HostingStub.requests(token).count { ($0.json?["query"] as? String)?.contains("viewerPermission") == true }
    }

    var before = detailReads()
    let approved = await sync.write(.review(.approve, body: ""), context: context, store: store)
    XCTAssertEqual(approved, .success(.reviewed(.approve)))
    XCTAssertEqual(detailReads(), before + 1)
    let review = try XCTUnwrap(HostingStub.requests(token).last { $0.url.hasSuffix("/reviews") })
    XCTAssertEqual(review.json?["commit_id"] as? String, fixture.head)

    // A lost answer is settled by reading the pull request again, never by sending the write twice.
    reviews.withLock { $0 = StubResponse(status: 502, json: "{}") }
    before = detailReads()
    let lost = await sync.write(.review(.approve, body: ""), context: context, store: store)
    XCTAssertEqual(lost, .failure(.unknown))
    XCTAssertEqual(detailReads(), before + 1)
    XCTAssertEqual(HostingStub.requests(token).count { $0.url.hasSuffix("/reviews") }, 2)
    let macRequests = await cloud.remoteRequests
    XCTAssertEqual(macRequests, 0)
    sync.accountChanged(store: store)
  }

  @MainActor
  func testRequestStatusLightAndDarkLargeText() async throws {
    for largeText in [false, true] {
      for uncertain in [false, true] {
        try await renderRequest(uncertain: uncertain, largeText: largeText)
      }
    }
  }

  @MainActor
  private func renderRequest(uncertain: Bool, largeText: Bool) async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "Request-render-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    let directory = FileManager.default.temporaryDirectory.appending(path: suite)
    defer { defaults.removePersistentDomain(forName: suite) }
    defer { try? FileManager.default.removeItem(at: directory) }
    let grant = try fixture.grant()
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: directory, outboxFile: directory.appending(path: "requests.json"),
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity })
    let snapshot = try MacSnapshot(source: SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0), macID: fixture.mac.id, accountScope: fixture.scope, macName: "Fixture Mac", publishedAt: fixture.milliseconds,
                                   expiresAt: fixture.milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    store.replaceConnectedSnapshots([snapshot])
    store.rememberOpenedPullRequest(fixture.request())
    sync.outbox.activate(accountScope: fixture.scope)
    let target = PullRequestTarget(workspaceID: "workspace", hostingAccountID: "2", number: 12, expectedHead: fixture.head)
    let id = try sync.outbox.enqueue(.startReview(target: target, commits: []), grant: grant, phone: fixture.phone)
    await sync.outbox.deliver(id, via: cloud, grant: grant)
    let entry = try XCTUnwrap(sync.outbox.visibleEntries.first)
    XCTAssertEqual(entry.delivery, .cloudSubmitted)
    try await cloud.reply(to: entry, uncertain: uncertain)
    let complete = await sync.outbox.refresh(via: cloud)
    XCTAssertTrue(complete)
    let received = try XCTUnwrap(sync.outbox.visibleEntries.first)
    XCTAssertNotNil(received.signedReceipt)
    let expected = uncertain ? "Outcome unknown" : "Dispatched by Mac"
    XCTAssertEqual(received.statusTitle, expected)

    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let controller = UIHostingController(rootView: NavigationStack {
      RequestsPage()
    }.environment(store).environment(sync).environment(Overlays()).environment(Shell()).environment(Talk()).environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
    window.overrideUserInterfaceStyle = largeText ? .dark : .light
    window.rootViewController = controller
    window.windowLevel = .alert + 1
    window.isHidden = false
    defer { window.isHidden = true; window.rootViewController = nil }
    controller.view.layoutIfNeeded()
    try await Task.sleep(for: .milliseconds(250))
    controller.view.layoutIfNeeded()
    let name = "Requests \(largeText ? "dark large" : "light") \(expected)"
    capture(window, name: name)
    if largeText {
      let scroll = try XCTUnwrap(scrollView(in: controller.view))
      scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
      try await Task.sleep(for: .milliseconds(150))
      capture(window, name: "\(name) details")
      // List measures its later rows as they become visible at accessibility sizes.
      for _ in 0 ..< 2 {
        scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
        try await Task.sleep(for: .milliseconds(100))
      }
      capture(window, name: "\(name) final rows")
    }
  }

  /// The screen reads the timeline and files itself from GitHub once it knows the head; only the private review is asked of the Mac.
  @MainActor
  private func render(style: UIUserInterfaceStyle, largeText: Bool) async throws {
    let fixture = PRDetailFixture(now: .now)
    let suite = "PR-render-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let grant = try fixture.grant()
    struct Saved: Encodable { let scope: String; let pending: [PendingPairing]; let paired: [PairedMac] }
    try defaults.set(JSONEncoder().encode(Saved(scope: fixture.scope, pending: [], paired: [PairedMac(grant: grant)])), forKey: "companionPairings")
    let cloud = try PRRenderCloud(fixture: fixture, grant: grant)
    let store = AppStore(defaults: defaults, recentFile: nil, attentionFile: nil)
    // The Mac answers only the catalog; the pull request comes from a stubbed GitHub account on this phone.
    let token = HostingStub.route { request in PRRenderCloud.github(request, fixture: fixture) }
    defer { HostingStub.forget(token) }
    let hosting = HostingAccounts(defaults: defaults, tokens: MemoryHostingTokens(), session: HostingStub.session)
    _ = try await hosting.add(provider: .github, serverHost: "github.com", token: token)
    let sync = CompanionSyncService(isEnabled: true, defaults: defaults, cacheDirectory: nil, outboxFile: nil,
                                    makeCloud: { cloud }, identity: { fixture.phone }, publicIdentity: { try fixture.phone.publicIdentity }, hosting: hosting)
    let refresh = await sync.refresh(store: store)
    XCTAssertEqual(refresh, .newData, sync.message ?? "Expected the fixture snapshot to be accepted")
    XCTAssertTrue(sync.accountVerified)
    XCTAssertNotNil(sync.paired.first { $0.id == fixture.mac.id }?.sources)
    let query = ReadQuery.pullRequest(workspaceID: "workspace", number: 12)
    // The Mac's repository list goes to iCloud first; its answer is there when the screen asks again.
    await sync.load(.catalog, macID: fixture.mac.id, store: store)
    await sync.load(query, macID: fixture.mac.id, store: store)
    XCTAssertNotNil(sync.reads.state(query, macID: fixture.mac.id).data)
    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    let controller = UIHostingController(rootView: NavigationStack {
      PullRequestScreen(request: fixture.request())
    }.environment(store).environment(sync).environment(Overlays()).environment(Shell()).environment(Talk()).environment(\.scenePhase, .active).environment(\.dynamicTypeSize, largeText ? .accessibility3 : .large))
    window.overrideUserInterfaceStyle = style
    window.rootViewController = controller
    window.windowLevel = .alert + 1
    window.isHidden = false
    defer { window.isHidden = true; window.rootViewController = nil }
    controller.view.layoutIfNeeded()
    try await Task.sleep(for: .milliseconds(250))
    controller.view.layoutIfNeeded()
    for section in [ReadQuery.pullRequestDiscussion(workspaceID: "workspace", number: 12, expectedHead: fixture.head, page: 1, pageSize: 20),
                    .pullRequestFiles(workspaceID: "workspace", number: 12, expectedHead: fixture.head, page: 1, pageSize: 30)]
    {
      for _ in 0 ..< 100 where sync.reads.state(section, macID: fixture.mac.id).data == nil {
        try await Task.sleep(for: .milliseconds(50))
      }
      XCTAssertNotNil(sync.reads.state(section, macID: fixture.mac.id).data)
    }
    let interests = await cloud.interests
    XCTAssertTrue(interests.allSatisfy {
      if case .pullRequestReview = $0.query {
        return true
      }
      return $0.query == .catalog
    })
    XCTAssertTrue(HostingStub.requests(token).contains { $0.url.hasPrefix("https://api.github.com/") })
    controller.view.layoutIfNeeded()
    let scroll = try XCTUnwrap(scrollView(in: controller.view))
    let name = "PR \(style == .dark ? "dark" : "light") \(largeText ? "large" : "default")"
    capture(window, name: name)
    if largeText {
      scroll.setContentOffset(CGPoint(x: 0, y: scroll.contentSize.height * 0.35), animated: false)
      try await Task.sleep(for: .milliseconds(100))
      capture(window, name: "\(name) scrolled")
    }
    scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
    try await Task.sleep(for: .milliseconds(100))
    capture(window, name: "\(name) final rows and actions")
    sync.accountChanged(store: store)
  }

  @MainActor
  private func scrollView(in view: UIView) -> UIScrollView? {
    if let scroll = view as? UIScrollView {
      return scroll
    }
    return view.subviews.lazy.compactMap { self.scrollView(in: $0) }.first
  }

  @MainActor
  private func capture(_ window: UIWindow, name: String) {
    let renderer = UIGraphicsImageRenderer(bounds: window.bounds)
    let image = renderer.image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
    let attachment = XCTAttachment(image: image)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }
}

private actor PRRenderCloud: CompanionCloud {
  let scope: String
  let mac: DeviceIdentity
  let source: SourceRevision
  let catalog: Data
  private(set) var interests: [ReadInterest] = []
  private var documents: [String: CloudDocument] = [:]

  init(fixture: PRDetailFixture, grant: PairingGrant) throws {
    scope = fixture.scope
    mac = fixture.mac
    source = try SourceRevision(epoch: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, revision: 0)
    catalog = try JSONSerialization.data(withJSONObject: ["version": 1, "generatedAt": fixture.milliseconds, "truncated": false, "mac": ["model": "Mac Studio", "version": "0.6.0"], "circles": [], "workspaces": [
      ["id": "workspace", "name": "Project", "repository": "example/project", "watched": true, "hostingAccountID": 2, "hostingRepositoryID": 9,
       "provider": "GITHUB", "serverHost": "github.com", "hostingLogin": "example-user"],
    ]])
    let signedGrant = try mac.sign(payload: grant.encoded(), purpose: .pairingGrant)
    let grantDocument = try CloudDocument(key: CloudDocument.key(.pairingGrant, id: grant.grantID), kind: .pairingGrant, macID: mac.id,
                                          expiresAt: Date(timeIntervalSince1970: Double(grant.expiresAt) / 1000), payload: signedGrant.encoded())
    documents[grantDocument.key] = grantDocument
    let checkpoint = try SourceCheckpoint(macID: mac.id, accountScope: scope, source: source, recent: [],
                                          publishedAt: fixture.milliseconds, expiresAt: fixture.milliseconds + SourceDeletion.retention)
    let signedCheckpoint = try mac.sign(payload: checkpoint.encoded(), purpose: .sourceCheckpoint)
    let checkpointDocument = try CloudDocument(key: CloudDocument.key(.sourceCheckpoint, id: mac.id), kind: .sourceCheckpoint, macID: mac.id,
                                               expiresAt: Date(timeIntervalSince1970: Double(checkpoint.expiresAt) / 1000), payload: signedCheckpoint.encoded())
    documents[checkpointDocument.key] = checkpointDocument
    let task = try SnapshotProjection.Task(id: fixture.taskID, workspaceID: "workspace", title: "Improve keyboard navigation", repository: "example/project",
                                           kind: .task, targetID: fixture.taskID, status: .running, startedAt: fixture.milliseconds - 60000, pullRequestNumber: 12, agent: "Codex")
    let snapshot = try MacSnapshot(source: source, macID: mac.id, accountScope: scope, macName: "Fixture Mac", publishedAt: fixture.milliseconds,
                                   expiresAt: fixture.milliseconds + 86_400_000, snapshot: SnapshotProjection(tasks: [task], truncated: false))
    let signedSnapshot = try mac.sign(payload: snapshot.encoded(), purpose: .macSnapshot)
    let snapshotDocument = try CloudDocument(key: CloudDocument.key(.macSnapshot, id: mac.id), kind: .macSnapshot, macID: mac.id,
                                             expiresAt: Date(timeIntervalSince1970: Double(snapshot.expiresAt) / 1000), payload: signedSnapshot.encoded())
    documents[snapshotDocument.key] = snapshotDocument
  }

  func accountScope() -> String {
    scope
  }

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}
  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    documents[key]
  }

  func contentBytes(accountScope _: String) -> Int64? {
    8192
  }

  func cleanExpiredDocuments(accountScope _: String) {}

  func putDocument(_ document: CloudDocument, accountScope _: String) throws {
    // Test-only memory transport stores synthetic requests without executing anything.
    if document.kind == .remoteRequest {
      documents[document.key] = document
      return
    }
    guard document.kind == .readInterest else { throw PairingError.invalidData }
    let interest = try ReadInterest.decode(SignedPayload.decode(document.payload).payload)
    interests.append(interest)
    guard interest.query == .catalog else { throw PairingError.invalidData }
    let projection = try ReadProjection(source: source, interest: interest, generatedAt: Int64(Date.now.timeIntervalSince1970 * 1000), status: .ok, data: catalog)
    let signed = try mac.sign(payload: projection.encoded(), purpose: .readProjection)
    let result = try CloudDocument(key: CloudDocument.key(.readProjection, id: interest.cacheID), kind: .readProjection, macID: mac.id,
                                   expiresAt: Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000), payload: signed.encoded())
    documents[result.key] = result
  }

  /// GitHub's answers for the fixture pull request, matching the content the Mac used to send.
  nonisolated static func github(_ request: StubRequest, fixture: PRDetailFixture) -> StubResponse {
    if request.url == "https://api.github.com/user" {
      return StubResponse(json: #"{"login": "example-user"}"#)
    }
    if request.url.contains("/pulls/12/files") {
      return StubResponse(json: """
      [{"filename": "Sources/Search/SearchView.swift", "status": "modified", "additions": 24, "deletions": 8, "patch": "@@ -1 +1 @@\\n-old\\n+new"},
       {"filename": "Tests/SearchTests.swift", "status": "modified", "additions": 31, "deletions": 2}]
      """)
    }
    let query = request.json?["query"] as? String ?? ""
    let at = ISO8601DateFormatter().string(from: fixture.now)
    if query.contains("timelineItems(first: 30") {
      return StubResponse(json: """
      {"data": {"repository": {"pullRequest": {"reviewThreads": {"nodes": []}, "timelineItems": {"pageInfo": {"hasNextPage": false, "endCursor": null}, "nodes": [
        {"__typename": "IssueComment", "id": "comment-1", "author": {"login": "reviewer"}, "createdAt": "\(at)",
         "body": "Keyboard focus now remains on the selected result after refresh."}]}}}}}
      """)
    }
    return StubResponse(json: """
    {"data": {"viewer": {"login": "example-user"}, "repository": {"viewerPermission": "WRITE", "pullRequest": {
      "number": 12, "title": "Improve keyboard navigation", "isDraft": true, "state": "OPEN", "updatedAt": "\(at)", "closedAt": null, "mergedAt": null,
      "headRefOid": "\(fixture.head)", "author": {"login": "author"},
      "reviewRequests": {"nodes": [{"requestedReviewer": {"__typename": "User", "login": "reviewer"}}]}, "requests": {"nodes": []},
      "rollup": {"nodes": [{"commit": {"statusCheckRollup": {"state": "SUCCESS"}}}]},
      "body": "Adds keyboard navigation and preserves focus after refresh.", "headRefName": "improve-search", "baseRefName": "main",
      "checkSuites": {"nodes": [{"commit": {"statusCheckRollup": {"contexts": {"nodes": [
        {"__typename": "CheckRun", "name": "Tests", "status": "COMPLETED", "conclusion": "SUCCESS", "startedAt": "\(at)", "completedAt": "\(at)"}]}}}}]}}}}}
    """)
  }

  var remoteRequests: Int {
    documents.values.count { $0.kind == .remoteRequest }
  }

  func reply(to entry: OutboxEntry, uncertain: Bool) throws {
    let now = Int64(Date.now.timeIntervalSince1970 * 1000)
    let result = try uncertain ? nil : RequestReceipt.Result(kind: .review, id: "review", workspaceID: "workspace")
    let receipt = try RequestReceipt(requestID: entry.id, grantID: entry.grantID, phoneID: entry.request.phoneID, macID: mac.id, accountScope: scope,
                                     wireHash: RequestReceipt.hash(of: entry.signedRequest), requestExpiresAt: Int64((entry.request.expiresAt.timeIntervalSince1970 * 1000).rounded()),
                                     revision: 1, status: uncertain ? .uncertain : .completed, protectedOutcome: uncertain,
                                     message: uncertain ? "Fixture: the review start could not be confirmed." : "Fixture: the private review started.",
                                     acceptedAt: now, updatedAt: now, expiresAt: now + 30 * 86_400_000, result: result)
    let signed = try mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt)
    let document = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: entry.id), kind: .remoteReceipt, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(receipt.expiresAt) / 1000), retainWhileActive: receipt.protectedOutcome, payload: signed.encoded())
    documents[document.key] = document
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) {
    documents.removeValue(forKey: key)
  }
}
