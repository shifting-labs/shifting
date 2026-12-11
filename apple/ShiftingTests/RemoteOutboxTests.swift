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
@testable import Shifting
import ShiftingSync
import Testing

@MainActor
struct RemoteOutboxTests {
  @Test func requestIsSavedBeforeFirstCloudAttemptWithoutChangingTheWire() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let operation = RemoteOperation.startReview(target: PullRequestTarget(workspaceID: "workspace", hostingAccountID: "7", number: 12,
                                                                          expectedHead: String(repeating: "a", count: 40)), commits: [])
    let id = try outbox.enqueue(operation, grant: f.grant, phone: f.phone, now: f.now)
    let saved = try #require(f.outbox().visibleEntries.first)
    #expect(saved.request.operation == operation)
    // A request an earlier app saved with its page and a local review note still reads.
    var file = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: f.file)) as? [String: Any])
    var entries = try #require(file["entries"] as? [[String: Any]])
    entries[0]["inspection"] = ["wireHash": "earlier", "origin": ["pullRequest": ["hostingRepositoryID": 9, "pullRequestID": 21]]]
    entries[0]["review"] = ["wireHash": "earlier", "reviewedAt": 1]
    file["entries"] = entries
    try JSONSerialization.data(withJSONObject: file).write(to: f.file)
    #expect(f.outbox().visibleEntries.map(\.signedRequest) == [saved.signedRequest])
    #expect(await f.cloud.writes.isEmpty)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    #expect(try await f.cloud.writes.first?.payload == saved.signedRequest.encoded())
  }

  @Test func unknownOutcomeIsNeitherSettledResentNorDiscarded() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first), status: .uncertain)
    await outbox.refresh(via: f.cloud, now: f.now)
    let before = try #require(outbox.visibleEntries.first)
    let restored = try #require(f.outbox().visibleEntries.first)
    #expect(restored.state(now: f.now) == .uncertain && restored.receipt?.protectedOutcome == true)
    #expect(restored.signedRequest == before.signedRequest && restored.signedReceipt == before.signedReceipt && restored.delivery == before.delivery)
    #expect(throws: (any Error).self) { try outbox.discardUnsent(id) }
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    #expect(await f.cloud.writes.count == 1)
  }

  @Test func uncertainRequestStillConsumesProtectedCapacity() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Unknown task"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first), status: .uncertain)
    await outbox.refresh(via: f.cloud, now: f.now)
    for _ in 1 ..< RemoteOutbox.maximumCount {
      try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Pending task"), grant: f.grant, phone: f.phone, now: f.now)
    }
    #expect(throws: (any Error).self) { try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "No safe eviction"), grant: f.grant, phone: f.phone, now: f.now) }
    #expect(outbox.visibleEntries.contains { $0.id == id && $0.receipt?.protectedOutcome == true })
    #expect(outbox.visibleEntries.count == RemoteOutbox.maximumCount)
  }

  @Test func activationReloadsRequestsThatWereUnreadableAtColdLaunch() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let cold = RemoteOutbox(isEnabled: true, file: f.file)
    let writer = f.outbox()
    let id = try writer.enqueue(.startTask(workspaceID: "workspace", prompt: "Preserve pending input"), grant: f.grant, phone: f.phone, now: f.now)
    cold.activate(accountScope: f.scope)
    #expect(cold.visibleEntries.map(\.id) == [id])
    _ = try cold.enqueue(.startTask(workspaceID: "workspace", prompt: "New input"), grant: f.grant, phone: f.phone, now: f.now)
    #expect(f.outbox().visibleEntries.count == 2)
  }

  /// A launch that read the saved requests doesn't read them again when the account checks out. Every request is checked again
  /// as it is read, and the second read was most of the outbox's share of the phone's launch.
  @Test func aLaunchReadsTheSavedRequestsOnce() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let writer = f.outbox()
    let saved = try writer.enqueue(.startTask(workspaceID: "workspace", prompt: "Saved before launch"), grant: f.grant, phone: f.phone, now: f.now)
    let launched = RemoteOutbox(isEnabled: true, file: f.file)
    // Written behind its back, as nothing in the app does: activation shows what the launch read.
    _ = try writer.enqueue(.startTask(workspaceID: "workspace", prompt: "Written later"), grant: f.grant, phone: f.phone, now: f.now + 1)
    launched.activate(accountScope: f.scope)
    #expect(launched.visibleEntries.map(\.id) == [saved])
  }

  /// A task host has no iCloud: its request carries the host's own scope and goes by its server alone, its receipt comes back that
  /// way, and iCloud's looks for receipts pass it by.
  @Test func aTaskHostsRequestGoesByItsServerAloneUnderItsOwnScope() async throws {
    let f = try OutboxFixture(host: true)
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Run on the host"), grant: f.grant, phone: f.phone, now: f.now)
    let entry = try #require(outbox.visibleEntries.first)
    #expect(entry.request.accountScope == PairingAccount.scope(hostID: f.mac.id) && entry.request.accountScope != f.account)
    // The phone isn't on the host's server: nothing goes to iCloud instead, and the request stays unsent, so it can be discarded.
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now, viaServer: { _ in nil })
    #expect(await f.cloud.writes.isEmpty && outbox.message != nil && outbox.visibleEntries.first?.state(now: f.now) == .localUnsent)
    // The server didn't answer in time and may have it: no longer unsent.
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now, viaServer: { _ in false })
    #expect(await f.cloud.writes.isEmpty && outbox.visibleEntries.first?.state(now: f.now) == .deliveryUnconfirmed)
    var sent: [LinkMessage] = []
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now, viaServer: { sent.append($0); return true })
    #expect(sent == [.request(entry.signedRequest)] && outbox.visibleEntries.first?.onServer == true)
    #expect(await f.cloud.writes.isEmpty && outbox.message == nil)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(await f.cloud.reads == 0)
    // What the server took can't be taken back.
    await #expect(throws: (any Error).self) { try await outbox.withdraw(id, via: f.cloud, now: f.now) }
    try outbox.adoptLinkReceipt(f.signedReceipt(#require(outbox.visibleEntries.first), status: .completed), now: f.now)
    #expect(outbox.visibleEntries.first?.receipt?.status == .completed)
  }

  /// In flow 2 a Mac's request goes by its server alone, as a task host's does: nothing goes to iCloud.
  @Test func inFlowTwoAMacsRequestGoesByItsServerAlone() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Run on the Mac"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now, serverOnly: true, viaServer: { _ in nil })
    #expect(await f.cloud.writes.isEmpty && outbox.visibleEntries.first?.state(now: f.now) == .localUnsent)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now, serverOnly: true, viaServer: { _ in true })
    #expect(await f.cloud.writes.isEmpty && outbox.visibleEntries.first?.onServer == true && outbox.message == nil)
  }

  /// A grant under a scope the phone doesn't hold, such as a host it hasn't paired, sends nothing.
  @Test func aGrantUnderAScopeThePhoneDoesntHoldSendsNothing() throws {
    let host = try OutboxFixture(host: true)
    defer { host.clean() }
    let accountOnly = RemoteOutbox(isEnabled: true, file: host.file)
    accountOnly.activate(accountScope: host.account)
    #expect(throws: (any Error).self) { try accountOnly.enqueue(.startTask(workspaceID: "workspace", prompt: "Unpaired host"), grant: host.grant, phone: host.phone, now: host.now) }
    #expect(accountOnly.visibleEntries.isEmpty)
  }

  @Test func taskFollowUpRetriesOriginalVersionAndExpiresAfterFiveMinutes() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let operation = RemoteOperation.continueTask(workspaceID: "workspace", taskID: UUID().uuidString, expectedTaskVersion: 12, text: "Add a test")
    let id = try outbox.enqueue(operation, grant: f.grant, phone: f.phone, now: f.now)
    await f.cloud.loseNextReply()
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    let reloaded = f.outbox()
    await reloaded.deliver(id, via: f.cloud, grant: f.grant, now: f.now.addingTimeInterval(60))
    let writes = await f.cloud.writes
    #expect(writes.count == 2 && writes[0] == writes[1])
    #expect(reloaded.visibleEntries.first?.request.operation == operation)
    #expect(reloaded.visibleEntries.first?.request.destinationMacID == f.mac.id)
    #expect(reloaded.visibleEntries.first?.state(now: f.now.addingTimeInterval(301)) == .outcomeUnknown)
    await reloaded.deliver(id, via: f.cloud, grant: f.grant, now: f.now.addingTimeInterval(301))
    #expect(await f.cloud.writes.count == 2)
  }

  @Test func aLinkReceiptInTimeKeepsTheRequestOutOfICloudAndAnUnansweredOneGoesToICloudOnce() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    var sent: [LinkMessage] = []
    let linked = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    let entry = try #require(outbox.visibleEntries.first { $0.id == linked })
    let accepted = try f.signedReceipt(entry, status: .accepted)
    await outbox.deliver(linked, via: f.cloud, grant: f.grant, now: f.now) { message, id in
      sent.append(message)
      return id == linked ? accepted : nil
    }
    #expect(await f.cloud.writes.isEmpty && sent == [.request(entry.signedRequest)])
    #expect(outbox.visibleEntries.first { $0.id == linked }?.state(now: f.now) == .accepted)
    // Delivered once: asking again sends it by neither path.
    await outbox.deliver(linked, via: f.cloud, grant: f.grant, now: f.now) { message, _ in
      sent.append(message)
      return nil
    }
    #expect(await f.cloud.writes.isEmpty && sent.count == 1)
    let unanswered = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Run the build"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(unanswered, via: f.cloud, grant: f.grant, now: f.now) { message, _ in
      sent.append(message)
      return nil
    }
    #expect(await f.cloud.writes.count == 1 && sent.count == 2)
    #expect(outbox.visibleEntries.first { $0.id == unanswered }?.state(now: f.now) == .cloudSubmitted)
    // Each remembers its way, which its sending rows say; a saved one keeps it.
    let viaLink = try #require(outbox.visibleEntries.first { $0.id == linked })
    let viaICloud = try #require(outbox.visibleEntries.first { $0.id == unanswered })
    #expect(!viaLink.throughICloud(linked: false) && viaICloud.throughICloud(linked: true))
    let restored = try JSONDecoder().decode(OutboxEntry.self, from: JSONEncoder().encode(viaLink))
    #expect(restored.delivery == .link && restored.took() == viaLink.took())
    let mac = MacBadge(id: f.mac.id, name: "Studio Mac", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: f.now)
    #expect(RequestsPage.line(viaICloud, mac: mac, linked: true, now: f.now).text == "Waiting · through iCloud")
    // A later receipt over the link, such as the request completing, updates its entry; one for nothing waiting is ignored.
    try outbox.adoptLinkReceipt(f.signedReceipt(entry, status: .completed, revision: 2), now: f.now)
    #expect(outbox.visibleEntries.first { $0.id == linked }?.state(now: f.now) == .completed)
    let done = try #require(outbox.visibleEntries.first { $0.id == linked })
    #expect(RequestsPage.line(done, mac: mac, linked: true, now: f.now).text.hasPrefix("Done on Studio Mac · "))
    #expect(OutboxEntry.took(0.3) == "0.3 s" && OutboxEntry.took(11.2) == "11 s" && OutboxEntry.took(150) == "2 min")
    try outbox.adoptLinkReceipt(f.signedReceipt(entry, status: .accepted, revision: 1), now: f.now)
    #expect(outbox.visibleEntries.first { $0.id == linked }?.state(now: f.now) == .completed)
  }

  /// Cancel takes back a Home answer its Mac hasn't picked up: dropped here, and removed from iCloud when it went there; one the
  /// Mac has answered stays.
  @Test func anUnansweredHomeAnswerCanBeTakenBack() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let local = try outbox.enqueue(.homeAction(card: "decision:1", option: "allowOnce"), grant: f.grant, phone: f.phone, now: f.now)
    try await outbox.withdraw(local, via: f.cloud)
    let none = await f.cloud.removals
    #expect(outbox.visibleEntries.isEmpty && none.isEmpty)
    let sent = try outbox.enqueue(.homeAction(card: "decision:1", option: "allowOnce"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(sent, via: f.cloud, grant: f.grant, now: f.now)
    try await outbox.withdraw(sent, via: f.cloud)
    let removed = await f.cloud.removals
    #expect(outbox.visibleEntries.isEmpty && removed == [CloudDocument.key(.remoteRequest, id: sent)])
    let answered = try outbox.enqueue(.homeAction(card: "decision:1", option: "deny"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(answered, via: f.cloud, grant: f.grant, now: f.now)
    let entry = try #require(outbox.visibleEntries.first { $0.id == answered })
    try await f.publish(entry, status: .accepted)
    await outbox.refresh(via: f.cloud, now: f.now)
    await #expect(throws: (any Error).self) { try await outbox.withdraw(answered, via: f.cloud) }
    #expect(f.outbox().visibleEntries.contains { $0.id == answered })
  }

  /// A Cancel that races the Mac ends in one state: the Mac's receipt when it had the request, or nothing sent.
  @Test func aCancelThatRacesTheMacEndsInItsReceiptOrNothing() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    // The Mac answered in iCloud before the Cancel got there: the Cancel fails and the card shows the receipt.
    let raced = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#41", option: "review"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(raced, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first { $0.id == raced }), status: .accepted)
    await #expect(throws: (any Error).self) { try await outbox.withdraw(raced, via: f.cloud, now: f.now) }
    #expect(outbox.visibleEntries.first { $0.id == raced }?.state(now: f.now) == .accepted)

    // Taken back before the Mac answered: hidden and never sent again, but a Mac that fetched it just before still shows its receipt.
    let late = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#42", option: "review"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(late, via: f.cloud, grant: f.grant, now: f.now)
    let entry = try #require(outbox.visibleEntries.first { $0.id == late })
    try await outbox.withdraw(late, via: f.cloud, now: f.now)
    #expect(!outbox.visibleEntries.contains { $0.id == late } && !f.outbox().visibleEntries.contains { $0.id == late })
    let writes = await f.cloud.writes.count
    await outbox.deliver(late, via: f.cloud, grant: f.grant, now: f.now)
    #expect(await f.cloud.writes.count == writes)
    try await f.publish(entry, status: .accepted)
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(5))
    #expect(outbox.visibleEntries.first { $0.id == late }?.state(now: f.now) == .accepted)

    // No receipt within two minutes: it is gone, and one arriving after that is never shown.
    let gone = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#43", option: "review"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(gone, via: f.cloud, grant: f.grant, now: f.now)
    let goneEntry = try #require(outbox.visibleEntries.first { $0.id == gone })
    try await outbox.withdraw(gone, via: f.cloud, now: f.now)
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(RemoteOutbox.withdrawnFor + 1))
    try await f.publish(goneEntry, status: .accepted)
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(RemoteOutbox.withdrawnFor + 2))
    #expect(!outbox.visibleEntries.contains { $0.id == gone })
  }

  /// A Cancel tapped while the link is handing the request over waits for that answer, so it never claims back what the Mac took.
  @Test func aCancelWaitsForTheLinkToAnswer() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#41", option: "review"), grant: f.grant, phone: f.phone, now: f.now)
    let accepted = try f.signedReceipt(#require(outbox.visibleEntries.first { $0.id == id }), status: .accepted)
    var handing = false
    let delivery = Task {
      await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now) { _, _ in
        handing = true
        try? await Task.sleep(for: .milliseconds(300))
        return accepted
      }
    }
    while !handing {
      await Task.yield()
    }
    await #expect(throws: (any Error).self) { try await outbox.withdraw(id, via: f.cloud, now: f.now) }
    await delivery.value
    #expect(outbox.visibleEntries.first { $0.id == id }?.state(now: f.now) == .accepted)
    #expect(await f.cloud.removals.isEmpty)
  }

  /// An answer from an earlier day no longer hides a card the Mac offers again today, such as a pick kept for tomorrow.
  @Test func yesterdaysAnswerNoLongerHidesTodaysCard() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let card = "pick:pr:owner/repo#41"
    let answered = try outbox.enqueue(.homeAction(card: card, option: "tomorrow"), grant: f.grant, phone: f.phone, now: f.now)
    let entry = try #require(outbox.visibleEntries.first { $0.id == answered })
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.dateFormat = "yyyy-MM-dd"
    // The same day's read still hides the answered card; the next day's read offers it again.
    #expect(Feed.answer(entry, appliesOn: format.string(from: f.now))?.id == answered)
    #expect(Feed.answer(entry, appliesOn: format.string(from: f.now.addingTimeInterval(86400))) == nil)
  }

  /// The Home shows a card's newest answer: answering again shows that answer.
  @Test func aHomeCardShowsItsNewestAnswer() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let card = "pick:pr:owner/repo#41"
    let first = try outbox.enqueue(.homeAction(card: card, option: "tomorrow"), grant: f.grant, phone: f.phone, now: f.now)
    let mac = try #require(outbox.visibleEntries.first).request.destinationMacID
    #expect(Feed.latestAnswer(in: outbox.visibleEntries, mac: mac, card: card)?.id == first)
    let again = try outbox.enqueue(.homeAction(card: card, option: "less"), grant: f.grant, phone: f.phone, now: f.now + 2)
    #expect(Feed.latestAnswer(in: outbox.visibleEntries, mac: mac, card: card)?.id == again)
  }

  /// Every Home card and pull request finding looks its answer up in the visible requests, about 40 times in each Home update;
  /// they are worked out once per change, not filtered and sorted again for each look.
  @Test func theVisibleRequestsAreWorkedOutOncePerChange() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    _ = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#41", option: "tomorrow"), grant: f.grant, phone: f.phone, now: f.now)
    let first = outbox.visibleEntries.withUnsafeBufferPointer(\.baseAddress)
    #expect(first != nil && outbox.visibleEntries.withUnsafeBufferPointer(\.baseAddress) == first)
    let newer = try outbox.enqueue(.homeAction(card: "pick:pr:owner/repo#42", option: "tomorrow"), grant: f.grant, phone: f.phone, now: f.now + 2)
    #expect(outbox.visibleEntries.first?.id == newer && outbox.visibleEntries.count == 2)
  }

  @Test func persistsBeforeDeliveryAndRetainsUnknownOutcomeAfterLostReply() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    let reloaded = f.outbox()
    #expect(reloaded.visibleEntries.first?.id == id)
    #expect(reloaded.visibleEntries.first?.state(now: f.now) == .localUnsent)
    await f.cloud.loseNextReply()
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    #expect(await f.cloud.writes.count == 1)
    let afterLoss = f.outbox()
    #expect(afterLoss.visibleEntries.first?.state(now: f.now) == .deliveryUnconfirmed)
    #expect(afterLoss.visibleEntries.first?.state(now: f.now.addingTimeInterval(86400)) == .outcomeUnknown)
    #expect(throws: (any Error).self) { try afterLoss.discardUnsent(id) }
    await afterLoss.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    let writes = await f.cloud.writes
    #expect(writes.count == 2 && writes[0] == writes[1])
    #expect(afterLoss.visibleEntries.first?.state(now: f.now) == .cloudSubmitted)
  }

  /// What a chat says comes from its saved requests, so it is the same once the app reopens: on its way, taken by the Mac, or
  /// refused with the Mac's reason.
  @Test func aChatSaysTheSameAfterTheAppReopens() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.assistantMessage(conversationID: UUID().uuidString.lowercased(), text: "Is it ready?"), grant: f.grant, phone: f.phone, now: f.now)
    func progress(_ outbox: RemoteOutbox) -> ChatProgress {
      ChatProgress(outbox.visibleEntries.compactMap { SentMessage($0, linked: false, now: f.now) }, read: ReadViewState(), now: f.now.addingTimeInterval(1))
    }
    #expect(progress(outbox).line == .iCloud(slow: false) && progress(f.outbox()) == progress(outbox))
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    #expect(progress(outbox).line == .iCloud(slow: false) && progress(f.outbox()) == progress(outbox))
    let entry = try #require(outbox.visibleEntries.first)
    try await f.publish(entry, status: .accepted)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(progress(outbox).line == .replying && progress(f.outbox()) == progress(outbox))
    try await f.publish(entry, status: .rejected, revision: 2, message: "Enable Assistant on the Mac")
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(progress(outbox).unshown.map(\.delivery) == [.failed(.again)] && progress(outbox).line == nil && progress(f.outbox()) == progress(outbox))
    let mac = MacBadge(id: f.mac.id, name: "Studio Mac", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: f.now)
    #expect(progress(f.outbox()).spoken(mac: mac) == "Not sent · Enable Assistant on the Mac")
  }

  @Test func receiptMustMatchOriginalRequestAndSurvivesRestartWithoutClaimingAgentCompletion() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    let entry = try #require(outbox.visibleEntries.first)
    try await f.publish(entry, status: .accepted, wrongHash: true)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.state(now: f.now) == .cloudSubmitted)
    try await f.publish(entry, status: .accepted)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.state(now: f.now) == .accepted)
    let reloaded = f.outbox()
    #expect(reloaded.visibleEntries.first?.receipt?.status == .accepted)
    // The Mac started it: the phone says so, apart from only taken.
    try await f.publish(entry, status: .working, revision: 2)
    await reloaded.refresh(via: f.cloud, now: f.now)
    #expect(reloaded.visibleEntries.first?.state(now: f.now) == .working)
    let started = try #require(reloaded.visibleEntries.first)
    #expect(Delivery.of(started, mac: MacBadge(id: f.grant.macID, name: "Studio Mac", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false,
                                               lastContact: f.now), now: f.now).label == "Working")
    try await f.publish(entry, status: .completed, revision: 3)
    await reloaded.refresh(via: f.cloud, now: f.now)
    #expect(reloaded.visibleEntries.first?.receipt?.result?.id == "task-1")
    #expect(reloaded.visibleEntries.first?.state(now: f.now) == .completed)
    await reloaded.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    #expect(await f.cloud.writes.count == 1)
  }

  @Test func completedDispatchStillPollsForProtectedAssistantActions() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.assistantMessage(conversationID: "conversation", text: "Inspect the task"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    let entry = try #require(outbox.visibleEntries.first)
    try await f.publish(entry, status: .completed, revision: 2)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.receipt?.protectedOutcome == false)
    try await f.publish(entry, status: .completed, revision: 3, protectedOutcome: true, message: "The Assistant accepted the message; an action needs checking")
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.receipt?.protectedOutcome == true)
    #expect(outbox.visibleEntries.first?.receipt?.revision == 3)
    try await f.publish(entry, status: .completed, revision: 2)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.receipt?.protectedOutcome == true)
    #expect(f.outbox().visibleEntries.first?.receipt?.protectedOutcome == true)
  }

  @Test func admissionReservesSpaceForReceiptsAtTheByteLimit() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let prompt = String(repeating: "\u{1}", count: 10700)
    for _ in 0 ..< RemoteOutbox.maximumCount {
      do { try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: prompt), grant: f.grant, phone: f.phone, now: f.now) }
      catch OutboxError.full { break }
    }
    #expect(!outbox.visibleEntries.isEmpty && outbox.visibleEntries.count < RemoteOutbox.maximumCount)
    let entry = try #require(outbox.visibleEntries.first)
    await outbox.deliver(entry.id, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(entry, status: .accepted, message: String(repeating: "\u{1}", count: 1300))
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first(where: { $0.id == entry.id })?.receipt?.status == .accepted)
    #expect(try Data(contentsOf: f.file).count <= RemoteOutbox.maximumBytes)
  }

  @Test func accountSwitchHidesPendingInputAndDiscardsLateCompletion() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    await f.cloud.pauseNextWrite()
    let operation = Task { await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now) }
    await f.cloud.waitForWrite()
    outbox.suspend()
    #expect(outbox.visibleEntries.isEmpty)
    outbox.activate(accountScope: String(repeating: "b", count: 64))
    await f.cloud.resumeWrite()
    await operation.value
    #expect(outbox.visibleEntries.isEmpty)
    outbox.activate(accountScope: f.scope)
    #expect(outbox.visibleEntries.first?.state(now: f.now) == .deliveryUnconfirmed)
    #expect(outbox.visibleEntries.first?.request.destinationMacID == f.mac.id)
  }

  @Test func unreadableStorageAndFullQueueNeverLosePendingInputOrSendAnything() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    try FileManager.default.createDirectory(at: f.file.deletingLastPathComponent(), withIntermediateDirectories: true)
    try Data("{".utf8).write(to: f.file)
    let unreadable = f.outbox()
    #expect(throws: (any Error).self) { try unreadable.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now) }
    #expect(try Data(contentsOf: f.file) == Data("{".utf8))
    try FileManager.default.removeItem(at: f.file)
    let outbox = f.outbox()
    for _ in 0 ..< RemoteOutbox.maximumCount {
      try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    }
    let before = try Data(contentsOf: f.file)
    #expect(throws: (any Error).self) { try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Another request"), grant: f.grant, phone: f.phone, now: f.now) }
    #expect(try Data(contentsOf: f.file) == before)
    #expect(outbox.visibleEntries.count == RemoteOutbox.maximumCount)
    #expect(await f.cloud.writes.isEmpty)
  }

  @Test func pressureEvictsOnlySettledUnprotectedLocalCopies() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let settled = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Settled task"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(settled, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first), status: .completed, revision: 2)
    await outbox.refresh(via: f.cloud, now: f.now)
    let protected = try outbox.enqueue(.assistantMessage(conversationID: "conversation", text: "Pending Assistant work"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(protected, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first(where: { $0.id == protected })), status: .completed, revision: 2, protectedOutcome: true)
    await outbox.refresh(via: f.cloud, now: f.now)
    for _ in 0 ..< RemoteOutbox.maximumCount - 1 {
      try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Pending task"), grant: f.grant, phone: f.phone, now: f.now)
    }
    #expect(!outbox.visibleEntries.contains { $0.id == settled })
    #expect(outbox.visibleEntries.contains { $0.id == protected && $0.receipt?.protectedOutcome == true })
    #expect(outbox.visibleEntries.count == RemoteOutbox.maximumCount)
    let before = try Data(contentsOf: f.file)
    #expect(throws: (any Error).self) { try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "No safe eviction"), grant: f.grant, phone: f.phone, now: f.now) }
    #expect(try Data(contentsOf: f.file) == before)
  }

  @Test func requestsWithoutAReceiptLeaveOnceNoReceiptCanStillCome() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let stop = try outbox.enqueue(.stop(target: .task(taskID: "task", turnID: "turn")), grant: f.grant, phone: f.phone, now: f.now)
    let start = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(stop, via: f.cloud, grant: f.grant, now: f.now)
    await outbox.deliver(start, via: f.cloud, grant: f.grant, now: f.now)
    #expect(outbox.visibleEntries.first { $0.id == stop }?.state(now: f.now.addingTimeInterval(301)) == .outcomeUnknown)
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(RemoteOutbox.receiptWait + 301))
    #expect(outbox.visibleEntries.map(\.id) == [start])
    #expect(f.outbox().visibleEntries.map(\.id) == [start])
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(86400 + RemoteOutbox.receiptWait + 1))
    #expect(outbox.visibleEntries.isEmpty)
  }

  /// One entry an older app saved in a format this one no longer reads, such as a Home answer with a field since removed, must
  /// not stop every later send: it is dropped, and the rest stay.
  @Test func anEntryThatNoLongerReadsIsDroppedAndSendsGoOn() throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let kept = try f.outbox().enqueue(.startTask(workspaceID: "workspace", prompt: "Kept task"), grant: f.grant, phone: f.phone, now: f.now)
    var saved = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: f.file)) as? [String: Any])
    var entries = try #require(saved["entries"] as? [[String: Any]])
    var stale = entries[0]
    func decoded(_ base64: Any?) throws -> [String: Any] {
      let data = try #require((base64 as? String).flatMap { Data(base64Encoded: $0) })
      return try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
    var signed = try #require(stale["signedRequest"] as? [String: Any])
    var authorization = try decoded(signed["payload"])
    var request = try decoded(authorization["request"])
    var operation = try #require(request["operation"] as? [String: Any])
    operation["undo"] = false
    request["operation"] = operation
    request["requestID"] = UUID().uuidString
    authorization["request"] = try JSONSerialization.data(withJSONObject: request, options: [.sortedKeys]).base64EncodedString()
    signed["payload"] = try JSONSerialization.data(withJSONObject: authorization, options: [.sortedKeys]).base64EncodedString()
    stale["signedRequest"] = signed
    entries.append(stale)
    saved["entries"] = entries
    try JSONSerialization.data(withJSONObject: saved).write(to: f.file)

    let relaunched = f.outbox()
    #expect(relaunched.visibleEntries.map(\.id) == [kept] && relaunched.message == nil)
    let next = try relaunched.enqueue(.startTask(workspaceID: "workspace", prompt: "Next task"), grant: f.grant, phone: f.phone, now: f.now)
    #expect(Set(f.outbox().visibleEntries.map(\.id)) == [kept, next])
  }

  @Test func aProtectedRequestStillLeavesAfterItsHardLifetime() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.assistantMessage(conversationID: "conversation", text: "Pending Assistant work"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first), status: .completed, revision: 2, protectedOutcome: true)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.receipt?.protectedOutcome == true)
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(RemoteOutbox.hardLifetime - 60))
    #expect(outbox.visibleEntries.map(\.id) == [id])
    await outbox.refresh(via: f.cloud, now: f.now.addingTimeInterval(RemoteOutbox.hardLifetime))
    #expect(outbox.visibleEntries.isEmpty)
    #expect(f.outbox().visibleEntries.isEmpty)
  }

  @Test func refreshStopsReadingFinalReceipts() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.startTask(workspaceID: "workspace", prompt: "Settled task"), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
    try await f.publish(#require(outbox.visibleEntries.first), status: .completed, revision: 2)
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(outbox.visibleEntries.first?.state(now: f.now) == .completed)
    let reads = await f.cloud.reads
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(await f.cloud.reads == reads)
  }

  @Test func refreshReadsEveryOpenReceiptInOneRequest() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let outbox = f.outbox()
    for text in ["First question", "Second question", "Third question"] {
      let id = try outbox.enqueue(.assistantMessage(conversationID: "conversation", text: text), grant: f.grant, phone: f.phone, now: f.now)
      await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now)
      try await f.publish(#require(outbox.visibleEntries.first { $0.id == id }), status: .completed, revision: 2)
    }
    let reads = await f.cloud.reads
    await outbox.refresh(via: f.cloud, now: f.now)
    #expect(await f.cloud.batches == 1)
    #expect(await f.cloud.reads == reads)
    #expect(outbox.visibleEntries.count == 3 && outbox.visibleEntries.allSatisfy { $0.receipt?.status == .completed })
  }

  @Test func unsignedAndExpiredUnsentRequestsNeverReachCloud() async throws {
    let f = try OutboxFixture()
    defer { f.clean() }
    let disabled = RemoteOutbox(isEnabled: false, file: f.file)
    disabled.activate(accountScope: f.scope)
    #expect(throws: (any Error).self) { try disabled.enqueue(.startTask(workspaceID: "workspace", prompt: "Inspect tests"), grant: f.grant, phone: f.phone, now: f.now) }
    let outbox = f.outbox()
    let id = try outbox.enqueue(.stop(target: .task(taskID: "task", turnID: "turn")), grant: f.grant, phone: f.phone, now: f.now)
    await outbox.deliver(id, via: f.cloud, grant: f.grant, now: f.now.addingTimeInterval(300))
    #expect(outbox.visibleEntries.first?.state(now: f.now.addingTimeInterval(300)) == .expiredUnsent)
    #expect(await f.cloud.writes.isEmpty)
    try outbox.discardUnsent(id)
    #expect(f.outbox().visibleEntries.isEmpty)
  }
}

@MainActor
private struct OutboxFixture {
  let mac = DeviceIdentity()
  let phone = DeviceIdentity()
  /// The phone's iCloud account.
  let account = String(repeating: "a", count: 64)
  /// The grant's: the account's, or with `host`, the task host's own.
  let scope: String
  let now = Date.now
  let file = FileManager.default.temporaryDirectory.appending(path: "outbox-\(UUID())", directoryHint: .isDirectory).appending(path: "requests.json")
  let cloud = OutboxCloud()
  let grant: PairingGrant

  init(host: Bool = false) throws {
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    scope = host ? PairingAccount.scope(hostID: mac.id) : account
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Test iPhone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: milliseconds,
                             expiresAt: milliseconds + 30 * 86_400_000, revision: 1, status: .active)
  }

  func outbox() -> RemoteOutbox {
    let value = RemoteOutbox(isEnabled: true, file: file)
    value.activate(accountScope: account, hostScopes: grant.isHost ? [scope] : [])
    return value
  }

  func clean() {
    try? FileManager.default.removeItem(at: file.deletingLastPathComponent())
  }

  func publish(_ entry: OutboxEntry, status: RequestReceipt.Status, revision: Int64 = 1, wrongHash: Bool = false, protectedOutcome: Bool? = nil,
               message: String = "Request dispatched", leaseExtension: Int64 = 0) async throws
  {
    let receipt = try receipt(entry, status: status, revision: revision, wrongHash: wrongHash, protectedOutcome: protectedOutcome, message: message,
                              leaseExtension: leaseExtension)
    let document = try CloudDocument(key: CloudDocument.key(.remoteReceipt, id: entry.id), kind: .remoteReceipt, macID: mac.id,
                                     expiresAt: Date(timeIntervalSince1970: Double(receipt.expiresAt) / 1000), retainWhileActive: !status.isTerminal,
                                     payload: mac.sign(payload: receipt.encoded(), purpose: .remoteReceipt).encoded())
    await cloud.publish(document)
  }

  /// The Mac's signed receipt, as the link carries it.
  func signedReceipt(_ entry: OutboxEntry, status: RequestReceipt.Status, revision: Int64 = 1) throws -> SignedPayload {
    try mac.sign(payload: receipt(entry, status: status, revision: revision).encoded(), purpose: .remoteReceipt)
  }

  private func receipt(_ entry: OutboxEntry, status: RequestReceipt.Status, revision: Int64, wrongHash: Bool = false, protectedOutcome: Bool? = nil,
                       message: String = "Request dispatched", leaseExtension: Int64 = 0) throws -> RequestReceipt
  {
    let milliseconds = Int64(now.timeIntervalSince1970 * 1000)
    return try RequestReceipt(requestID: entry.id, grantID: grant.grantID, phoneID: phone.id, macID: mac.id, accountScope: scope,
                              wireHash: wrongHash ? String(repeating: "b", count: 64) : RequestReceipt.hash(of: entry.signedRequest), requestExpiresAt: Int64((entry.request.expiresAt.timeIntervalSince1970 * 1000).rounded()),
                              revision: revision, status: status, protectedOutcome: protectedOutcome ?? !status.isTerminal, message: message, acceptedAt: milliseconds, updatedAt: milliseconds + revision,
                              expiresAt: milliseconds + 30 * 86_400_000 + leaseExtension, result: status == .completed ? RequestReceipt.Result(kind: .task, id: "task-1", workspaceID: "workspace") : nil)
  }
}

private actor OutboxCloud: CompanionCloud {
  private var documents: [String: CloudDocument] = [:]
  private var loseReply = false
  private var pauseWrite = false
  private var blocked: CheckedContinuation<Void, Never>?
  private var waiter: CheckedContinuation<Void, Never>?
  private(set) var writes: [CloudDocument] = []
  private(set) var removals: [String] = []

  func ensureChangeSubscription(accountScope _: String, macID _: UUID) {}

  func accountScope() -> String {
    String(repeating: "a", count: 64)
  }

  func removeDocument(_ key: String, macID _: UUID, accountScope _: String, matchingPayload _: Data?) async throws {
    removals.append(key)
  }

  func contentBytes(accountScope _: String) -> Int64? {
    4096
  }

  func cleanExpiredDocuments(accountScope _: String) {}

  private(set) var reads = 0

  func document(for key: String, macID _: UUID, accountScope _: String) -> CloudDocument? {
    reads += 1
    return documents[key]
  }

  private(set) var batches = 0

  func documents(for keys: [String], macID _: UUID, accountScope _: String) -> [String: CloudDocument] {
    batches += 1
    return documents.filter { keys.contains($0.key) }
  }

  func publish(_ document: CloudDocument) {
    documents[document.key] = document
  }

  func loseNextReply() {
    loseReply = true
  }

  func pauseNextWrite() {
    pauseWrite = true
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
    if loseReply {
      loseReply = false; throw CloudKitConnectionError.uncertainOutcome
    }
  }
}
