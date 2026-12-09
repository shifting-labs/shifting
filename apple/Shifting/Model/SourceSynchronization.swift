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
import CryptoKit
import Foundation
import ShiftingSync

struct SourceProgress: Codable, Equatable {
  let source: SourceRevision
  let publishedAt: Int64
  let digest: Data
  let verifiedAt: Int64

  var isValid: Bool {
    (try? SourceRevision(epoch: source.epoch, revision: source.revision)) != nil && digest.count == 32
      && publishedAt >= 0 && publishedAt <= 253_402_300_799_999 && verifiedAt >= 0 && verifiedAt <= 253_402_300_799_999
  }

  func needsRebuild(at now: Int64) -> Bool {
    !isValid || now < verifiedAt || now - verifiedAt >= SourceDeletion.retention
  }
}

struct SourceUpdate {
  let progress: SourceProgress
  let deletions: [SourceDeletion]
  let rebuild: Bool

  /// `prefetched` holds the checkpoint when a refresh read it with the Mac's other documents.
  static func fetch(grant: PairingGrant, previous: SourceProgress?, via cloud: any CompanionCloud, now: Int64,
                    prefetched: [String: CloudDocument]? = nil) async throws -> Self
  {
    let mac = try DevicePublicIdentity(id: grant.macID, publicKey: grant.macPublicKey)
    let key = CloudDocument.key(.sourceCheckpoint, id: mac.id)
    let fetched = if let prefetched {
      prefetched[key]
    } else {
      try await cloud.document(for: key, macID: mac.id, accountScope: grant.accountScope)
    }
    guard let document = fetched, document.kind == .sourceCheckpoint, document.macID == mac.id else { throw PairingError.invalidData }
    let signed = try SignedPayload.decode(document.payload)
    let checkpoint = try signed.verifiedSourceCheckpoint(mac: mac, accountScope: grant.accountScope, now: now)
    guard document.expiresAt == date(checkpoint.expiresAt) else { throw PairingError.invalidData }
    let digest = Data(SHA256.hash(data: signed.payload))
    if let previous {
      guard checkpoint.publishedAt >= previous.publishedAt,
            checkpoint.source.epoch != previous.source.epoch || checkpoint.source.revision >= previous.source.revision,
            checkpoint.publishedAt != previous.publishedAt || checkpoint.source == previous.source && digest == previous.digest
      else { throw PairingError.invalidData }
    }
    let progress = SourceProgress(source: checkpoint.source, publishedAt: checkpoint.publishedAt, digest: digest, verifiedAt: now)
    guard previous?.needsRebuild(at: now) == false, let references = checkpoint.missing(after: previous?.source) else {
      return SourceUpdate(progress: progress, deletions: [], rebuild: true)
    }
    var markers: [SourceDeletion] = []
    for reference in references {
      guard let record = try await cloud.document(for: CloudDocument.key(.sourceDeletion, id: reference.deletionID), macID: mac.id,
                                                  accountScope: grant.accountScope)
      else {
        // Confirmed marker leases may have expired; rebuilding cannot resurrect their missing source.
        return SourceUpdate(progress: progress, deletions: [], rebuild: true)
      }
      guard record.kind == .sourceDeletion, record.macID == mac.id else { throw PairingError.invalidData }
      let marker: SourceDeletion
      do { marker = try SignedPayload.decode(record.payload).verifiedSourceDeletion(mac: mac, accountScope: grant.accountScope, now: now) }
      catch PairingError.expired { return SourceUpdate(progress: progress, deletions: [], rebuild: true) }
      guard marker.deletionID == reference.deletionID, marker.source.epoch == checkpoint.source.epoch,
            marker.source.revision == reference.revision, record.expiresAt == date(marker.expiresAt) else { throw PairingError.invalidData }
      markers.append(marker)
    }
    return SourceUpdate(progress: progress, deletions: markers, rebuild: false)
  }

  private static func date(_ milliseconds: Int64) -> Date {
    Date(milliseconds: milliseconds)
  }
}

extension MacSnapshot {
  func removing(_ markers: [SourceDeletion]) throws -> MacSnapshot {
    let tasks = snapshot.tasks.filter { task in
      !markers.contains { row in
        row.kind == .workspace && row.sourceID == task.workspaceID
          || row.kind == .task && UUID(uuidString: row.sourceID) == UUID(uuidString: task.id)
      }
    }
    let attention = snapshot.attention.filter { item in
      !markers.contains { row in
        row.kind == .workspace && row.sourceID == item.workspaceID
          || row.kind == .task && UUID(uuidString: row.sourceID) == UUID(uuidString: item.taskID)
      }
    }
    return try MacSnapshot(source: source, macID: macID, accountScope: accountScope, macName: macName, publishedAt: publishedAt, expiresAt: expiresAt,
                           snapshot: SnapshotProjection(tasks: tasks, truncated: snapshot.truncated, attention: attention, attentionTruncated: snapshot.attentionTruncated,
                                                        reminders: snapshot.reminders))
  }
}
