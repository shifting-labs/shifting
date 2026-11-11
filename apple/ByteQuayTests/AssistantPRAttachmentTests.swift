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

struct AssistantPRAttachmentTests {
  let now = Date(timeIntervalSince1970: 2_000_000_000)
  let scope = String(repeating: "a", count: 64)

  @Test func explicitContextUsesMatchingWorkspaceAccountAndViewedHead() throws {
    let macID = UUID()
    let attachment = try make(macID: macID)
    let context = try attachment.context(macID: macID, accountScope: scope, now: now)
    #expect(context.visible == ["pr:sample/app#12"])
    #expect(context.onScreen == "pr:sample/app#12")
    #expect(context.observedPullRequests == [attachment.target])
    #expect(throws: PairingError.invalidData) { try make(macID: macID, workspaceAccount: 3) }
    #expect(throws: PairingError.invalidData) { try make(macID: macID, workspaceHost: "github.example.com") }
    #expect(throws: PairingError.invalidData) { try make(macID: macID, validatedAt: 1_999_999_600_000) }
  }

  @Test func contextCannotMoveBetweenMacsAccountsOrOutliveFiveMinutes() throws {
    let macID = UUID()
    let attachment = try make(macID: macID)
    #expect(throws: PairingError.wrongDevice) { try attachment.context(macID: UUID(), accountScope: scope, now: now) }
    #expect(throws: PairingError.wrongAccount) { try attachment.context(macID: macID, accountScope: String(repeating: "b", count: 64), now: now) }
    #expect(throws: PairingError.expired) { try attachment.context(macID: macID, accountScope: scope, now: now.addingTimeInterval(300)) }
  }

  @Test func signedRequestRetainsCapturedContextAfterAttachmentIsCleared() throws {
    let macID = UUID()
    var selected: AssistantPRAttachment? = try make(macID: macID)
    let context = try #require(selected).context(macID: macID, accountScope: scope, now: now)
    let phone = DeviceIdentity()
    let request = try RemoteRequest(requestID: UUID(), phoneID: phone.id, destinationMacID: macID, accountScope: scope,
                                    createdAt: now, expiresAt: now.addingTimeInterval(86400), operation: .assistantMessage(conversationID: UUID().uuidString, text: "Review this PR", context: context))
    let signed = try phone.sign(request: request, grantID: UUID())
    selected = nil
    let authorization = try RemoteRequestAuthorization.decode(signed.payload)
    let restored = try RemoteRequest.decode(authorization.request)
    #expect(restored == request)
    #expect(selected == nil)
    #expect(try restored.encoded() == request.encoded())
  }

  private func make(macID: UUID, workspaceAccount: Int64 = 2, workspaceHost: String = "github.com", validatedAt: Int64 = 2_000_000_000_000) throws -> AssistantPRAttachment {
    let detail = ReadPullRequestDetail(version: 1, generatedAt: 2_000_000_000_000, workspaceID: "workspace", hostingAccountID: 2, hostingRepositoryID: 9,
                                       provider: "GITHUB", serverHost: "github.com", id: 1, number: 12, title: "Make a small improvement", author: "someone", state: "open", draft: false,
                                       body: "Summary", expectedHead: String(repeating: "c", count: 40), requestedReviewers: [], requestedReviewersComplete: true, viewerCanWrite: true,
                                       validatedAt: validatedAt, permissionsValidatedAt: validatedAt, checksValidatedAt: nil, checks: [], checksComplete: false, stale: false, truncated: false,
                                       headRef: nil, baseRef: nil, linkedTask: nil, privateReview: nil, linksComplete: true, cardExpiresAt: nil)
    let workspace = ReadWorkspace(id: "workspace", name: "App", repository: "sample/app", watched: true, hostingAccountID: workspaceAccount,
                                  hostingRepositoryID: 9, provider: "GITHUB", serverHost: workspaceHost, lastMetadataSyncAt: validatedAt)
    return try AssistantPRAttachment(macID: macID, accountScope: scope, detail: detail, workspace: workspace, now: now)
  }
}
