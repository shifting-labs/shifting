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
import ByteQuaySync
import Foundation
import Observation

struct AttentionEntry: Codable, Equatable, Identifiable {
  struct Display: Codable, Equatable {
    let macName: String
    let item: SnapshotProjection.Attention
  }

  let accountScope: String
  let macID: UUID
  let kind: SnapshotProjection.Attention.Kind
  let sourceID: String
  let taskID: String
  let workspaceID: String
  var revision: Int64
  var occurredAt: Int64
  var expiresAt: Int64
  var readAt: Int64?
  var display: Display?

  var id: String {
    "\(accountScope)/\(macID.uuidString)/\(kind.rawValue)/\(sourceID)"
  }

  var query: ReadQuery {
    .task(workspaceID: workspaceID, taskID: taskID)
  }

  func status(at now: Date) -> String {
    guard let item = display?.item else { return "Read" }
    if item.status == .pending, let deadline = item.deadline, deadline <= Self.milliseconds(now) {
      return "Deadline passed"
    }
    return switch item.status {
    case .available: "Result available"
    case .pending: "Decision needed"
    case .resolved: "Resolved"
    case .denied: "Denied"
    case .cancelled: "Cancelled"
    case .expired: "Expired"
    }
  }

  static func milliseconds(_ date: Date) -> Int64 {
    Int64(date.timeIntervalSince1970 * 1000)
  }
}

/// Compact source references and local read marks; action bodies always load from the owning Mac.
@MainActor
@Observable
final class AttentionInbox {
  static let maximumPerMac = 512
  static let maximumCount = 4096
  static let maximumBytes = 8 * 1024 * 1024
  static let retainedAfterReading: Int64 = 7 * 86_400_000
  static var defaultFile: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
      .appending(path: "CompanionAttention", directoryHint: .isDirectory).appending(path: "inbox.json")
  }

  private struct Saved: Codable { let version: Int; let scope: String; let entries: [AttentionEntry]; let sources: [String: SourceRevision]? }

  /// The saved file read entry by entry; one that no longer reads is nil.
  private struct Stored: Decodable {
    struct Readable: Decodable {
      let entry: AttentionEntry?

      init(from decoder: any Decoder) throws {
        entry = try? AttentionEntry(from: decoder)
      }
    }

    let version: Int
    let scope: String
    let entries: [Readable]
    let sources: [String: SourceRevision]?
  }

  private func valid(_ entry: AttentionEntry, scope: String) -> Bool {
    guard entry.accountScope == scope, UUID(uuidString: entry.sourceID) != nil, UUID(uuidString: entry.taskID) != nil,
          entry.revision >= 0, entry.occurredAt >= 0, entry.expiresAt > entry.occurredAt,
          entry.readAt.map({ $0 >= entry.occurredAt - 30000 }) ?? true, (entry.display?.macName.utf8.count ?? 0) <= 120,
          (try? ReadBounds.id(entry.workspaceID)) != nil, (try? ReadBounds.time(entry.occurredAt)) != nil,
          (try? ReadBounds.time(entry.expiresAt)) != nil, (try? ReadBounds.optionalTime(entry.readAt)) != nil else { return false }
    guard let item = entry.display?.item else { return true }
    return key(item, macID: entry.macID) == entry.id && item.taskID.lowercased() == entry.taskID && item.workspaceID == entry.workspaceID
      && item.revision == entry.revision && item.occurredAt == entry.occurredAt && item.expiresAt == entry.expiresAt
  }

  private var scope: String?
  private var sources: [String: SourceRevision] = [:]
  private var entries: [AttentionEntry] = []
  private var readable = true
  private var truncatedMacs: Set<UUID> = []
  private var capacityLimited: Set<UUID> = []
  private(set) var message: String?
  @ObservationIgnored private let file: URL?

  init(file: URL? = AttentionInbox.defaultFile) {
    self.file = file
  }

  func visible(macID: UUID? = nil, unreadOnly: Bool = false, now: Date = .now) -> [AttentionEntry] {
    guard scope != nil else { return [] }
    return compacted(entries, now: now).filter {
      $0.display != nil && (macID == nil || $0.macID == macID) && (!unreadOnly || $0.readAt == nil)
    }.sorted { ($0.occurredAt, $0.id) > ($1.occurredAt, $1.id) }
  }

  func isTruncated(macID: UUID? = nil) -> Bool {
    macID.map { truncatedMacs.contains($0) || capacityLimited.contains($0) } ?? (!truncatedMacs.isEmpty || !capacityLimited.isEmpty)
  }

  func activate(scope next: String, now: Date = .now) {
    guard next.count == 64, next.allSatisfy({ "0123456789abcdef".contains($0) }) else { suspend(); return }
    guard scope != next else { prune(now: now); return }
    scope = next
    entries = []; sources = [:]; readable = true; message = nil; capacityLimited = []; truncatedMacs = []
    guard let file, FileManager.default.fileExists(atPath: file.path) else { return }
    do {
      let bytes = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Self.maximumBytes + 1
      guard bytes <= Self.maximumBytes else { throw PairingError.invalidData }
      let saved = try JSONDecoder().decode(Stored.self, from: Data(contentsOf: file))
      // An entry an older app saved in a form this one no longer reads, or that no longer checks out, is dropped rather than
      // making the whole inbox unreadable, which would refuse every later save; the file is saved again without it.
      let kept = saved.entries.compactMap(\.entry).filter { valid($0, scope: next) }
      guard saved.version == 1, saved.entries.count <= Self.maximumCount, Set(kept.map(\.id)).count == kept.count else { throw PairingError.invalidData }
      guard saved.scope == next else { try save([]); return }
      guard Dictionary(grouping: kept, by: \.macID).values.allSatisfy({ $0.count <= Self.maximumPerMac }) else { throw PairingError.invalidData }
      entries = kept
      sources = saved.sources ?? [:]
      if kept.count < saved.entries.count {
        try? save(kept)
      }
      prune(now: now)
    } catch {
      entries = []; readable = false
      message = "The saved inbox could not be read. Existing read marks have been preserved on disk."
    }
  }

  func suspend() {
    scope = nil; sources = [:]; entries = []; truncatedMacs = []; capacityLimited = []; message = nil
  }

  func remove(macID: UUID) {
    truncatedMacs.remove(macID)
    capacityLimited.remove(macID)
    retain(macs: Set(entries.map(\.macID)).subtracting([macID]))
  }

  func retainSources(_ expected: [UUID: SourceRevision]) {
    let kept = entries.filter { row in expected[row.macID] != nil && sources[row.macID.uuidString] == expected[row.macID] }
    sources = Dictionary(uniqueKeysWithValues: expected.map { ($0.key.uuidString, $0.value) })
    do { try save(kept) }
    catch { entries = kept; message = "Older source caches are hidden until they can be refreshed." }
  }

  func confirmSource(_ source: SourceRevision, macID: UUID) {
    guard sources[macID.uuidString] != source else { return }
    sources[macID.uuidString] = source
    do { try save(entries) }
    catch { message = "The source cache could not be saved. It will be rebuilt on restart." }
  }

  func remove(source: SourceDeletion) {
    let kept = entries.filter { row in
      guard row.macID == source.macID else { return true }
      return switch source.kind {
      case .task: UUID(uuidString: row.taskID) != UUID(uuidString: source.sourceID)
      case .workspace: row.workspaceID != source.sourceID
      case .conversation: true
      }
    }
    guard kept != entries else { return }
    do { try save(kept) }
    catch { entries = kept; message = "Deleted items are hidden. Their saved cache could not be cleared yet." }
  }

  func retain(macs: Set<UUID>) {
    truncatedMacs.formIntersection(macs)
    capacityLimited.formIntersection(macs)
    let kept = entries.filter { macs.contains($0.macID) }
    guard kept != entries else { return }
    do { try save(kept) }
    catch {
      // Revocation hides cached references even when protected storage is temporarily unwritable.
      entries = kept
      message = "Removed Mac items are hidden. Their saved cache could not be cleared yet."
    }
  }

  func merge(_ snapshot: MacSnapshot, now: Date = .now) {
    if sources[snapshot.macID.uuidString] == nil {
      sources[snapshot.macID.uuidString] = snapshot.source
    }
    guard scope == snapshot.accountScope else { return }
    if snapshot.snapshot.attentionTruncated {
      truncatedMacs.insert(snapshot.macID)
    } else {
      truncatedMacs.remove(snapshot.macID)
    }
    capacityLimited.remove(snapshot.macID)
    var updated = compacted(entries, now: now)
    let milliseconds = AttentionEntry.milliseconds(now)
    let incoming = snapshot.snapshot.attention.sorted {
      let firstPending = $0.status == .pending && ($0.deadline ?? 0) > milliseconds
      let secondPending = $1.status == .pending && ($1.deadline ?? 0) > milliseconds
      return firstPending != secondPending ? firstPending : $0.occurredAt > $1.occurredAt
    }
    for item in incoming where item.expiresAt > milliseconds {
      let id = key(item, macID: snapshot.macID)
      if let index = updated.firstIndex(where: { $0.id == id }) {
        var previous = updated[index]
        guard previous.taskID == item.taskID.lowercased(), previous.workspaceID == item.workspaceID,
              item.revision >= previous.revision, item.occurredAt >= previous.occurredAt else { continue }
        if item.revision == previous.revision {
          guard item.occurredAt == previous.occurredAt else { continue }
          if let old = previous.display?.item, old.status != item.status || old.deadline != item.deadline {
            continue
          }
          previous.expiresAt = item.expiresAt
          if previous.display != nil {
            previous.display = .init(macName: snapshot.macName, item: item)
          }
        } else {
          previous.revision = item.revision; previous.occurredAt = item.occurredAt; previous.expiresAt = item.expiresAt
          previous.readAt = nil; previous.display = .init(macName: snapshot.macName, item: item)
        }
        updated[index] = previous
      } else {
        guard updated.count < Self.maximumCount, updated.filter({ $0.macID == snapshot.macID }).count < Self.maximumPerMac else {
          capacityLimited.insert(snapshot.macID); continue
        }
        updated.append(AttentionEntry(accountScope: snapshot.accountScope, macID: snapshot.macID, kind: item.kind, sourceID: item.id.lowercased(), taskID: item.taskID.lowercased(),
                                      workspaceID: item.workspaceID, revision: item.revision, occurredAt: item.occurredAt, expiresAt: item.expiresAt,
                                      display: .init(macName: snapshot.macName, item: item)))
      }
    }
    // Only an explicitly newer result from this task supersedes a previously observed result.
    var newest: [String: Int64] = [:]
    for entry in updated where entry.kind == .result {
      let task = "\(entry.macID)/\(entry.taskID)"
      newest[task] = max(newest[task] ?? 0, entry.occurredAt)
    }
    for index in updated.indices where updated[index].kind == .result {
      if let latest = newest["\(updated[index].macID)/\(updated[index].taskID)"], latest > updated[index].occurredAt {
        updated[index].display = nil
      }
    }
    commit(compacted(updated, now: now))
  }

  func markRead(_ observed: AttentionEntry, now: Date = .now) {
    guard scope == observed.accountScope, let index = entries.firstIndex(where: { $0.id == observed.id && $0.revision == observed.revision }),
          entries[index].display != nil, entries[index].readAt == nil else { return }
    var updated = entries
    updated[index].readAt = AttentionEntry.milliseconds(now)
    commit(compacted(updated, now: now))
  }

  func prune(now: Date = .now) {
    commit(compacted(entries, now: now))
  }

  private func compacted(_ values: [AttentionEntry], now: Date) -> [AttentionEntry] {
    let milliseconds = AttentionEntry.milliseconds(now)
    return values.filter { $0.expiresAt > milliseconds }.map { value in
      var entry = value
      if let item = entry.display?.item {
        let resolved = item.status != .pending && item.status != .available ? item.revision : item.deadline
        if [entry.readAt, resolved].compactMap(\.self).contains(where: { $0 + Self.retainedAfterReading <= milliseconds }) {
          entry.display = nil
        }
      }
      return entry
    }
  }

  private func key(_ item: SnapshotProjection.Attention, macID: UUID) -> String {
    "\(scope ?? "")/\(macID.uuidString)/\(item.kind.rawValue)/\(item.id.lowercased())"
  }

  private func commit(_ values: [AttentionEntry]) {
    guard values != entries else { return }
    do { try save(values); message = nil }
    catch { message = "The inbox update could not be saved. Existing items and read marks have been kept." }
  }

  private func save(_ values: [AttentionEntry]) throws {
    guard readable, let scope else { throw PairingError.invalidData }
    let data = try JSONEncoder().encode(Saved(version: 1, scope: scope, entries: values, sources: sources))
    guard values.count <= Self.maximumCount, data.count <= Self.maximumBytes else { throw PairingError.invalidData }
    if let file {
      var folder = file.deletingLastPathComponent()
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
      var resource = URLResourceValues(); resource.isExcludedFromBackup = true
      try? folder.setResourceValues(resource)
    }
    entries = values
  }
}
