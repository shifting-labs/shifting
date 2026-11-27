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
import ShiftingSync
import Foundation

struct HelperSources: Decodable {
  let version: Int
  let macID: UUID
  let accountScope: String
  let current: SourceRevision
  let pending: [SourceDeletion]
  let checkpoint: Checkpoint?

  struct Checkpoint: Decodable {
    let version: Int
    let macID: UUID
    let accountScope: String
    let source: SourceRevision
    let recent: [SourceCheckpoint.Reference]
  }

  func validateStructure() throws {
    guard version == 1, pending.count <= 32,
          Set(pending.map(\.deletionID)).count == pending.count,
          Set(pending.map(\.source.revision)).count == pending.count else { throw HelperError.invalidRequest }
    _ = try SourceCheckpoint(macID: macID, accountScope: accountScope, source: current, recent: [], publishedAt: 0, expiresAt: 1)
    for row in pending {
      _ = try row.encoded()
      guard row.macID == macID, row.accountScope == accountScope,
            row.source.epoch == current.epoch, row.source.revision <= current.revision else { throw HelperError.invalidRequest }
    }
    if let checkpoint {
      guard pending.isEmpty, checkpoint.version == 1, checkpoint.macID == macID,
            checkpoint.accountScope == accountScope, checkpoint.source == current else { throw HelperError.invalidRequest }
      _ = try SourceCheckpoint(macID: macID, accountScope: accountScope, source: current, recent: checkpoint.recent, publishedAt: 0, expiresAt: 1)
    }
  }

  func validate(mac: DevicePublicIdentity, scope: String, now: Int64) throws {
    try validateStructure()
    guard macID == mac.id, accountScope == scope else { throw HelperError.invalidRequest }
    for row in pending {
      try row.check(mac: mac, accountScope: scope, now: now)
    }
  }
}

struct SourceAcknowledgement: Encodable {
  let deletionID: UUID
  let revision: Int64
  let issuedAt: Int64
  let expiresAt: Int64
}
