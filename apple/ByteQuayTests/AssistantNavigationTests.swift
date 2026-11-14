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

struct AssistantNavigationTests {
  @Test func opensOnlyForKnownOriginalAssistantRequestAndConversation() throws {
    let f = try NavigationFixture()
    #expect(AssistantNavigation.target(f.navigation, grant: f.grant, entries: [f.entry], conversationID: f.conversationID.lowercased(), now: f.now) == f.navigation.target)
    #expect(AssistantNavigation.target(f.navigation, grant: f.grant, entries: [], conversationID: f.conversationID, now: f.now) == nil)
    #expect(AssistantNavigation.target(f.navigation, grant: f.grant, entries: [f.entry], conversationID: UUID().uuidString, now: f.now) == nil)
  }

  @Test func navigationNeverRedirectsAcrossMacPhoneGrantOrAccount() throws {
    let f = try NavigationFixture()
    let original = f.navigation
    let variants = [
      ReadMessageNavigation(requestID: UUID(), grantID: original.grantID, phoneID: original.phoneID, macID: original.macID, accountScope: original.accountScope, target: original.target),
      ReadMessageNavigation(requestID: original.requestID, grantID: UUID(), phoneID: original.phoneID, macID: original.macID, accountScope: original.accountScope, target: original.target),
      ReadMessageNavigation(requestID: original.requestID, grantID: original.grantID, phoneID: UUID(), macID: original.macID, accountScope: original.accountScope, target: original.target),
      ReadMessageNavigation(requestID: original.requestID, grantID: original.grantID, phoneID: original.phoneID, macID: UUID(), accountScope: original.accountScope, target: original.target),
      ReadMessageNavigation(requestID: original.requestID, grantID: original.grantID, phoneID: original.phoneID, macID: original.macID, accountScope: String(repeating: "b", count: 64), target: original.target),
    ]
    for value in variants {
      #expect(AssistantNavigation.target(value, grant: f.grant, entries: [f.entry], conversationID: f.conversationID, now: f.now) == nil)
    }
    #expect(AssistantNavigation.target(original, grant: f.grant, entries: [f.entry], conversationID: f.conversationID, now: f.now.addingTimeInterval(86400)) == nil)
  }

  @Test func requestSignedForAnotherMacKeyCannotEnableNavigation() throws {
    let f = try NavigationFixture()
    let other = DeviceIdentity()
    let wrongPin = try OutboxEntry(signedRequest: f.entry.signedRequest, macPublicKey: other.publicIdentity.publicKey, phonePublicKey: f.entry.phonePublicKey)
    #expect(AssistantNavigation.target(f.navigation, grant: f.grant, entries: [wrongPin], conversationID: f.conversationID, now: f.now) == nil)
  }
}

private struct NavigationFixture {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let conversationID = UUID().uuidString
  let grant: PairingGrant
  let entry: OutboxEntry
  let navigation: ReadMessageNavigation

  init() throws {
    let phone = DeviceIdentity()
    let mac = DeviceIdentity()
    let scope = String(repeating: "a", count: 64)
    grant = try PairingGrant(grantID: UUID(), claimID: UUID(), macID: mac.id, accountScope: scope, macName: "Test Mac", macPublicKey: mac.publicIdentity.publicKey,
                             phoneID: phone.id, phoneName: "Test Phone", phonePublicKey: phone.publicIdentity.publicKey, issuedAt: 2_000_000_000_000,
                             expiresAt: 2_000_086_400_000, revision: 1, status: .active)
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: mac.id, accountScope: scope,
                                    createdAt: now, expiresAt: now.addingTimeInterval(86400), operation: .assistantMessage(conversationID: conversationID, text: "Open recent PRs"))
    entry = try OutboxEntry(signedRequest: phone.sign(request: request, grantID: grant.grantID), macPublicKey: mac.publicIdentity.publicKey, phonePublicKey: phone.publicIdentity.publicKey)
    let target = ReadNavigationTarget(kind: "page", page: "recent", workspaceID: nil, section: nil, taskID: nil, hostingAccountID: nil, hostingRepositoryID: nil, number: nil)
    navigation = ReadMessageNavigation(requestID: request.requestID, grantID: grant.grantID, phoneID: phone.id, macID: mac.id, accountScope: scope, target: target)
  }
}

@MainActor
@Test func taskPullRequestLinkIsBoundByItsWorkspaceCatalogEntry() {
  let mac = UUID()
  let detail = ReadPullRequestDetail(version: 1, generatedAt: 2_000_000_000_000, workspaceID: "workspace", hostingAccountID: 2, hostingRepositoryID: 9,
                                     provider: "GITHUB", serverHost: "github.com", id: 1, number: 12, title: "Make a small improvement", author: "someone", state: "open", draft: false,
                                     body: "Summary", expectedHead: String(repeating: "c", count: 40), requestedReviewers: [], requestedReviewersComplete: true, viewerCanWrite: true,
                                     validatedAt: 2_000_000_000_000, permissionsValidatedAt: nil, checksValidatedAt: nil, checks: [], checksComplete: false, stale: false, truncated: false,
                                     headRef: nil, baseRef: nil, linkedTask: nil, privateReview: nil, linksComplete: true, cardExpiresAt: nil)
  let workspace = ReadWorkspace(id: "workspace", name: "App", repository: "sample/app", watched: true, hostingAccountID: 2,
                                hostingRepositoryID: 9, provider: "GITHUB", serverHost: "github.com", lastMetadataSyncAt: nil)
  let catalog = ReadCatalog(version: 1, generatedAt: 2_000_000_000_000, workspaces: [workspace], circles: [], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0"))
  func target(account: Int64?, number: Int = 12) -> ReadNavigationTarget {
    ReadNavigationTarget(kind: "pullRequest", page: nil, workspaceID: "workspace", section: nil, taskID: nil,
                         hostingAccountID: account, hostingRepositoryID: account.map { _ in 9 }, number: number)
  }
  #expect(NavigationPullRequestView.summary(target: target(account: nil), macID: mac, detail: detail, catalog: catalog)?.number == 12)
  #expect(NavigationPullRequestView.summary(target: target(account: 2), macID: mac, detail: detail, catalog: catalog)?.repository == "sample/app")
  #expect(NavigationPullRequestView.summary(target: target(account: 3), macID: mac, detail: detail, catalog: catalog) == nil)
  #expect(NavigationPullRequestView.summary(target: target(account: nil, number: 13), macID: mac, detail: detail, catalog: catalog) == nil)
  let moved = ReadCatalog(version: 1, generatedAt: 2_000_000_000_000, workspaces: [ReadWorkspace(id: "workspace", name: "App", repository: "sample/app", watched: true,
                                                                                                 hostingAccountID: 2, hostingRepositoryID: 10, provider: "GITHUB",
                                                                                                 serverHost: "github.com", lastMetadataSyncAt: nil)],
                          circles: [], truncated: false, mac: ReadMacFacts(model: "Mac Studio", version: "0.6.0"))
  #expect(NavigationPullRequestView.summary(target: target(account: nil), macID: mac, detail: detail, catalog: moved) == nil)
}
