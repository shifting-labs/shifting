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

/// A bounded sweep of replaced display copies. Requests and receipts never enter this cleanup.
public struct SourceViewCleanup: Sendable {
  public let source: SourceRevision
  public let mac: DevicePublicIdentity
  public let accountScope: String
  public private(set) var isComplete = false
  private var cursor: Data?

  public init(source: SourceRevision, mac: DevicePublicIdentity, accountScope: String) throws {
    try source.validate()
    try PairingValidation.account(accountScope)
    self.source = source
    self.mac = mac
    self.accountScope = accountScope
  }

  /// Keep the page cursor until every deletion settles; restarting only repeats exact-payload comparisons.
  public mutating func sweep(fetch: @Sendable (Data?) async throws -> CloudDocumentPage?,
                             load: @Sendable (String) async throws -> CloudDocument?,
                             current: @Sendable () async throws -> SourceRevision,
                             remove: @Sendable (String, Data) async throws -> Void) async throws
  {
    guard !isComplete else { return }
    guard let page = try await fetch(cursor) else {
      cursor = nil
      throw CloudKitConnectionError.cleanupPending
    }
    guard page.documents.count <= 100, !page.cursor.isEmpty, page.cursor.count <= 32 * 1024,
          !page.moreComing || page.cursor != cursor else { throw CloudKitConnectionError.invalidCloudData }
    var removed = 0
    for hint in page.documents where hint.kind == .readProjection && hint.macID == mac.id {
      try Task.checkCancellation()
      guard let document = try await load(hint.key), obsolete(document) else { continue }
      // A newer checkpoint may have appeared while the full record was fetched.
      guard try await current() == source else { throw CloudKitConnectionError.cleanupPending }
      try Task.checkCancellation()
      try await remove(document.key, document.payload)
      removed += 1
      if removed == 8 {
        return
      }
    }
    cursor = page.cursor
    isComplete = !page.moreComing
  }

  private func obsolete(_ document: CloudDocument) -> Bool {
    guard document.kind == .readProjection, document.macID == mac.id, !document.retainWhileActive,
          let signed = try? SignedPayload.decode(document.payload),
          (try? signed.verify(publicKey: mac.publicKey, purpose: .readProjection)) != nil,
          let projection = try? ReadProjection.decode(signed.payload), projection.macID == mac.id,
          projection.accountScope == accountScope,
          document.expiresAt == Date(timeIntervalSince1970: Double(projection.expiresAt) / 1000),
          let id = try? projection.query.cacheID(accountScope: accountScope, macID: mac.id, phoneID: projection.phoneID),
          document.key == CloudDocument.key(.readProjection, id: id) else { return false }
    return projection.source.epoch != source.epoch || projection.source.revision < source.revision
  }
}
