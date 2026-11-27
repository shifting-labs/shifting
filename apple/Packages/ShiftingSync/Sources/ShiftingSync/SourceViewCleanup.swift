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

/// A bounded sweep of replaced display copies, found by query. Requests and receipts never enter this cleanup.
public struct SourceViewCleanup: Sendable {
  public let source: SourceRevision
  public let mac: DevicePublicIdentity
  public let accountScope: String
  public private(set) var isComplete = false

  public init(source: SourceRevision, mac: DevicePublicIdentity, accountScope: String) throws {
    try source.validate()
    try PairingValidation.account(accountScope)
    self.source = source
    self.mac = mac
    self.accountScope = accountScope
  }

  /// Up to eight removals a call. A call that removes fewer has seen every view, since removed ones leave the next query;
  /// one stopped partway only repeats exact-payload comparisons.
  public mutating func sweep(find: @Sendable () async throws -> [CloudDocument],
                             current: @Sendable () async throws -> SourceRevision,
                             remove: @Sendable (String, Data) async throws -> Void) async throws
  {
    guard !isComplete else { return }
    var removed = 0
    for document in try await find() where obsolete(document) {
      try Task.checkCancellation()
      // A newer checkpoint may have appeared since the query.
      guard try await current() == source else { throw CloudKitConnectionError.cleanupPending }
      try Task.checkCancellation()
      try await remove(document.key, document.payload)
      removed += 1
      if removed == 8 {
        return
      }
    }
    isComplete = true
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
