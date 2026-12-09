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
import SwiftUI
import Testing
import UIKit

/// Serialized: the tests swap the shared avatar folder and the stub that answers avatar requests.
@MainActor
@Suite(.serialized)
struct AvatarImagesTests {
  /// A downloaded face is saved, and a saved face draws without the network; an address downloads once however many rows ask for
  /// it at the same time, and a saved face is asked for again only once it is a week old.
  @Test func facesAreSavedAndDrawFromDiskOnTheFirstFrame() async throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let (savedDirectory, savedSession) = (AvatarImages.directory, AvatarImages.session)
    AvatarImages.directory = directory
    AvatarImages.session = HostingStub.session
    let png = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).pngData { context in
      UIColor.systemTeal.setFill()
      context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
    }
    // Avatar requests carry no sign-in, so they reach the stub's empty token.
    HostingStub.route(token: "") { _ in
      var response = StubResponse(json: "")
      response.body = png
      return response
    }
    defer {
      HostingStub.forget("")
      (AvatarImages.directory, AvatarImages.session) = (savedDirectory, savedSession)
      try? FileManager.default.removeItem(at: directory)
    }
    func requests(_ url: URL) -> Int {
      HostingStub.requests("").filter { $0.url == url.absoluteString }.count
    }

    let downloaded = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    async let first = AvatarImages.load(downloaded)
    async let second = AvatarImages.load(downloaded)
    let (a, b) = await (first, second)
    #expect(a != nil && b != nil && requests(downloaded) == 1)
    let file = try #require(AvatarImages.file(downloaded))
    // Saved at utility priority, which a busy machine can leave waiting for seconds.
    #expect(await waitUntil { UIImage(contentsOfFile: file.path) != nil })

    let known = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let knownFile = try #require(AvatarImages.file(known))
    try png.write(to: knownFile)
    #expect(AvatarImages.cached(known) != nil && requests(known) == 0)
    _ = await AvatarImages.load(known)
    #expect(requests(known) == 0)

    let old = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    let oldFile = try #require(AvatarImages.file(old))
    try png.write(to: oldFile)
    try FileManager.default.setAttributes([.modificationDate: Date.now.addingTimeInterval(-AvatarImages.refreshAfter - 60)], ofItemAtPath: oldFile.path)
    _ = await AvatarImages.load(old)
    _ = await AvatarImages.load(old)
    #expect(requests(old) == 1)
  }

  /// The user's own messages ask for the face of the account their card's repository has on its Mac, in a card's chat, a finding's
  /// thread and a pull request's private review alike. An account off GitHub.com asks for none.
  @Test func theUsersMessagesShowTheFaceOfTheirCardsAccount() async throws {
    let (savedDirectory, savedSession) = (AvatarImages.directory, AvatarImages.session)
    AvatarImages.directory = nil
    AvatarImages.session = HostingStub.session
    HostingStub.route(token: "") { _ in StubResponse(status: 404, json: "") }
    defer {
      HostingStub.forget("")
      (AvatarImages.directory, AvatarImages.session) = (savedDirectory, savedSession)
    }
    let now = Date.now
    let chat = try #require(SampleHome.card("q1", now: now)), finding = try #require(SampleHome.card("rv1", now: now))
    let pull = try #require(SampleData.pullRequests(now: now).first { $0.number == 142 })
    let review = try #require(SampleData.pullRequestReads(now: now).map(\.1).first {
      if case let .pullRequestReview(value) = $0 {
        value.number == pull.number
      } else {
        false
      }
    })

    // Each thread on a Mac of its own, whose other repository uses another account. Every login carries the run's id, as other tests'
    // avatars may reach the stub too.
    let run = UUID().uuidString.lowercased()
    let macs = [UUID(), UUID(), pull.macID]
    let store = try AppStore(defaults: #require(UserDefaults(suiteName: "faces-\(run)")), recentFile: nil)
    try store.replaceConnectedSnapshots(macs.map {
      try MacSnapshot(source: SourceRevision(epoch: UUID(), revision: 0), macID: $0, accountScope: String(repeating: "a", count: 64), macName: "Test Mac",
                      publishedAt: SampleData.ms(now), expiresAt: SampleData.ms(now) + 86_400_000, snapshot: SnapshotProjection(tasks: [], truncated: false))
    }, now: now)
    for (index, workspaceID) in try [#require(chat.subject.workspaceID), #require(finding.subject.workspaceID), pull.workspaceID].enumerated() {
      func workspace(_ id: String, _ login: String, host: String = "github.com") -> ReadWorkspace {
        ReadWorkspace(id: id, name: id, repository: "owner/\(id)", watched: true, hostingAccountID: 1, hostingRepositoryID: 1,
                      provider: host == "github.com" ? "GITHUB" : "GITLAB", serverHost: host, lastMetadataSyncAt: nil, hostingLogin: "\(login)-\(run)")
      }
      let catalog = ReadCatalog(version: 1, generatedAt: SampleData.ms(now), workspaces: [
        workspace("another", "another"), workspace(workspaceID, "me-\(index)"), workspace("elsewhere", "elsewhere", host: "gitlab.com"),
      ], circles: [], truncated: false, mac: ReadMacFacts(model: nil, version: "1.0.0"))
      store.apply(ReadViewState(data: .catalog(catalog)), query: .catalog, macID: macs[index])
    }

    let memory = HomeMemory(), sync = CompanionSyncService(isEnabled: false), shell = Shell(), overlays = Overlays()
    let cards = zip(macs, [chat, finding]).map { mac, card in
      HomeModel.Card(mac: MacBadge(id: mac, name: "Test Mac", icon: "laptop", colorIndex: 0, online: true, needsUpdate: false, lastContact: now), card: card,
                     answer: nil, phase: .idle)
    }
    let asked = [HomeMemory.Pending(text: "Why only the recent ones?", at: now)]
    memory.frozen = true
    memory.asking = HomeMemory.Asking(key: cards[0].id)
    memory.pendingAsks = [cards[0].id: asked, "\(cards[1].id)#\(finding.findings[0].id)": asked]
    let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: ScrollView {
      ForEach(cards) { QueueCard(source: .decision($0), actions: actions) }
      PrivateReviewCard(request: pull, head: "head", read: review, mac: cards[0].mac)
      ThreadList(messages: [ThreadMessage(id: "1", mine: true, text: "Hi", at: now)], answerer: "Assistant", replying: false, macID: macs[0], workspaceID: "elsewhere")
    }
    .environment(store).environment(sync).environment(shell).environment(overlays).environment(memory).environment(Talk()))
    window.isHidden = false
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    let faces = Set(macs.indices.map { "https://github.com/me-\($0)-\(run).png?size=120" })
    var requested: Set<String> {
      Set(HostingStub.requests("").map(\.url).filter { $0.contains(run) })
    }
    #expect(await waitUntil { requested.isSuperset(of: faces) })
    try await Task.sleep(for: .milliseconds(200))
    #expect(requested == faces)
  }

  /// The disk keeps the most recently downloaded faces only.
  @Test func theDiskKeepsAtMostItsLimitOfFaces() async throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let (savedDirectory, savedSession) = (AvatarImages.directory, AvatarImages.session)
    AvatarImages.directory = directory
    AvatarImages.session = HostingStub.session
    let png = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData { context in
      UIColor.systemTeal.setFill()
      context.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
    }
    HostingStub.route(token: "") { _ in
      var response = StubResponse(json: "")
      response.body = png
      return response
    }
    defer {
      HostingStub.forget("")
      (AvatarImages.directory, AvatarImages.session) = (savedDirectory, savedSession)
      try? FileManager.default.removeItem(at: directory)
    }
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let stale = directory.appending(path: "stale.png")
    for index in 0 ..< AvatarImages.maximumFiles {
      let file = index == 0 ? stale : directory.appending(path: "face-\(index).png")
      try png.write(to: file)
      try FileManager.default.setAttributes([.modificationDate: Date.now.addingTimeInterval(Double(index - AvatarImages.maximumFiles))], ofItemAtPath: file.path)
    }
    let downloaded = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    _ = await AvatarImages.load(downloaded)
    let file = try #require(AvatarImages.file(downloaded))
    // The save and its cleanup run at utility priority, which a busy test run can hold back for many seconds between the two. Faces
    // other suites' views download meanwhile land in this folder too and can clear the stale face first, so this waits for the whole
    // outcome.
    _ = await waitUntil(timeout: .seconds(60)) {
      FileManager.default.fileExists(atPath: file.path) && !FileManager.default.fileExists(atPath: stale.path)
        && (try? FileManager.default.contentsOfDirectory(atPath: directory.path).count) == AvatarImages.maximumFiles
    }
    #expect(FileManager.default.fileExists(atPath: file.path) && !FileManager.default.fileExists(atPath: stale.path))
    #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path).count == AvatarImages.maximumFiles)
  }
}
