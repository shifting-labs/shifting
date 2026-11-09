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
import Foundation

public struct CloudDocumentPage: Sendable {
  public let documents: [CloudDocument]
  public let deletedKeys: [String]
  public let cursor: Data
  public let moreComing: Bool

  public init(documents: [CloudDocument], deletedKeys: [String], cursor: Data, moreComing: Bool) {
    self.documents = documents
    self.deletedKeys = deletedKeys
    self.cursor = cursor
    self.moreComing = moreComing
  }
}

public extension CloudKitConnection {
  /// The caller persists the returned cursor together with every pending request identifier.
  func documentChanges(since cursor: Data?, limit: Int = 20, accountScope: String) async throws -> CloudDocumentPage? {
    do {
      guard (1 ... 100).contains(limit), cursor.map({ $0.count <= 32 * 1024 }) ?? true else {
        throw CloudKitConnectionError.invalidCloudData
      }
      let account = try await boundAccount(accountScope)
      try await ensureZone(account: account)
      let token: CKServerChangeToken?
      if let cursor {
        token = try NSKeyedUnarchiver.unarchivedObject(ofClass: CKServerChangeToken.self, from: cursor)
        guard token != nil else { throw CloudKitConnectionError.invalidCloudData }
      } else {
        token = nil
      }
      let changes = try await database.recordZoneChanges(inZoneWith: ProbeRecords.zoneID, since: token, resultsLimit: limit)
      try await verifyAccount(account)
      var documents: [CloudDocument] = []
      for value in changes.modificationResultsByID.values {
        let record = try value.get().record
        guard record.recordType == DocumentRecords.recordType else { continue }
        // Malformed or newer documents are never executable and must not stall unrelated delivery.
        if let document = try? DocumentRecords.decode(record) {
          documents.append(document)
        }
      }
      let next = try NSKeyedArchiver.archivedData(withRootObject: changes.changeToken, requiringSecureCoding: true)
      guard next.count <= 32 * 1024 else { throw CloudKitConnectionError.invalidCloudData }
      return CloudDocumentPage(documents: documents,
                               deletedKeys: changes.deletions.map(\.recordID.recordName), cursor: next, moreComing: changes.moreComing)
    } catch let error as CKError where error.code == .changeTokenExpired {
      // A reset rebuilds only the bounded inbox; expired requests still cannot be admitted.
      return nil
    } catch { throw Self.safeError(error) }
  }
}
