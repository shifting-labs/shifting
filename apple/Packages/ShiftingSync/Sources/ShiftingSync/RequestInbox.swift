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

/// A cursor and pending identifiers are one checkpoint. Prompts stay in their cloud records until admission.
public struct RequestInbox: Codable, Equatable, Sendable {
  public static let maximumPending = 128
  public let version: Int
  public let accountScope: String
  public let macID: UUID
  public private(set) var cursor: Data?
  public private(set) var lastSynchronizedAt: Date
  private var pending: [String: Date]

  public init(accountScope: String, macID: UUID, now: Date = .now) throws {
    try PairingValidation.account(accountScope)
    guard now.timeIntervalSince1970.isFinite else { throw PairingError.invalidData }
    version = 2
    self.accountScope = accountScope
    self.macID = macID
    cursor = nil
    lastSynchronizedAt = now
    pending = [:]
  }

  public func nextPageLimit(now: Date = .now) -> Int {
    min(100, Self.maximumPending - pending.filter { $0.value > now }.count)
  }

  public func pendingKeys(now: Date = .now) -> [String] {
    pending.filter { $0.value > now }.sorted {
      $0.value == $1.value ? $0.key < $1.key : $0.value < $1.value
    }.map(\.key)
  }

  /// What one sync fetches: up to 8 requests, oldest first, then up to 4 reads, newest first. A read someone just asked for,
  /// such as a new decision's task, goes before older ones; an older one waits at most until its interest expires.
  public func candidateKeys(now: Date = .now) -> [String] {
    let keys = pendingKeys(now: now)
    return Array(keys.filter { $0.hasPrefix(CloudDocument.Kind.remoteRequest.prefix) }.prefix(8))
      + Array(keys.filter { $0.hasPrefix(CloudDocument.Kind.readInterest.prefix) }.reversed().prefix(4))
  }

  public func applying(_ page: CloudDocumentPage, now: Date = .now) throws -> Self {
    var next = self
    next.pending = next.pending.filter { $0.value > now }
    for key in page.deletedKeys {
      next.pending.removeValue(forKey: key)
    }
    for document in page.documents where [.remoteRequest, .readInterest].contains(document.kind) && document.macID == macID {
      if document.expiresAt > now {
        // A sender cannot keep a key waiting longer than its kind allows.
        next.pending[document.key] = min(document.expiresAt, now.addingTimeInterval(document.kind.lifetime + 30))
      } else {
        next.pending.removeValue(forKey: document.key)
      }
    }
    for key in page.unreadableKeys {
      guard let kind = [CloudDocument.Kind.remoteRequest, .readInterest].first(where: { key.hasPrefix($0.prefix) }) else { continue }
      next.pending[key] = next.pending[key] ?? now.addingTimeInterval(kind.lifetime + 30)
    }
    guard next.pending.count <= Self.maximumPending, !page.cursor.isEmpty, page.cursor.count <= 32 * 1024,
          now.timeIntervalSince1970.isFinite else { throw PairingError.invalidData }
    next.cursor = page.cursor
    next.lastSynchronizedAt = now
    return next
  }

  /// After a failed fetch by key: false drops a malformed record, true keeps the key until its expiry.
  /// Only an account change or cancellation stops the whole inbox.
  public static func keepsKey(after error: any Error) throws -> Bool {
    switch error {
    case CloudKitConnectionError.accountChanged, is CancellationError: throw error
    case CloudKitConnectionError.invalidCloudData: false
    default: true
    }
  }

  public func removing(_ keys: [String]) -> Self {
    var next = self
    for key in keys {
      next.pending.removeValue(forKey: key)
    }
    return next
  }

  public func resettingCursor(now: Date = .now) throws -> Self {
    guard now.timeIntervalSince1970.isFinite else { throw PairingError.invalidData }
    var next = self
    next.cursor = nil
    next.pending = next.pending.filter { $0.value > now }
    next.lastSynchronizedAt = now
    return next
  }

  /// Commit each bounded page before advancing; a later failure keeps earlier pending work recoverable. Returns whether more
  /// changes wait, the documents the pages brought whole, so only keys left from earlier reads need a read by key, and the keys they
  /// said were removed.
  public mutating func refresh(fetch: @Sendable (Data?, Int) async throws -> CloudDocumentPage?,
                               save: @Sendable (Self) throws -> Void) async throws
    -> (moreComing: Bool, documents: [String: CloudDocument], removed: Set<String>)
  {
    let started = ContinuousClock.now
    var moreComing = false
    var documents: [String: CloudDocument] = [:]
    var removed: Set<String> = []
    for _ in 0 ..< 4 {
      try Task.checkCancellation()
      let limit = nextPageLimit()
      guard limit > 0, started.duration(to: .now) < .seconds(5) else { break }
      let page = try await fetch(cursor, limit)
      if let page, page.moreComing, page.cursor == cursor {
        throw CloudKitConnectionError.invalidCloudData
      }
      let hadCursor = cursor != nil
      let next = try page.map { try applying($0) } ?? resettingCursor()
      try Task.checkCancellation()
      try save(next)
      self = next
      for key in page?.deletedKeys ?? [] {
        documents.removeValue(forKey: key)
        removed.insert(key)
      }
      for document in page?.documents ?? [] {
        documents[document.key] = document
        removed.remove(document.key)
      }
      moreComing = page?.moreComing ?? false
      if page?.moreComing == false || page == nil && !hadCursor {
        break
      }
    }
    return (moreComing && nextPageLimit() > 0, documents, removed)
  }

  public func encoded() throws -> Data {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .millisecondsSince1970
    let data = try encoder.encode(self)
    guard data.count <= 64 * 1024 else { throw PairingError.invalidData }
    return data
  }

  /// Rebuild a stale checkpoint; never let a device's old cursor resurrect an expired command. A checkpoint of another version was
  /// for another zone, so it isn't read at all.
  public static func decode(_ data: Data, accountScope: String, macID: UUID, now: Date = .now) throws -> Self {
    guard data.count <= 64 * 1024 else { throw PairingError.invalidData }
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .millisecondsSince1970
    let value = try decoder.decode(Self.self, from: data)
    guard value.version == 2, value.accountScope == accountScope, value.macID == macID,
          value.cursor.map({ !$0.isEmpty && $0.count <= 32 * 1024 }) ?? true,
          value.pending.count <= maximumPending, value.lastSynchronizedAt.timeIntervalSince1970.isFinite,
          value.pending.allSatisfy({ key, expiry in
            guard expiry.timeIntervalSince1970.isFinite else { return false }
            return [CloudDocument.Kind.remoteRequest, .readInterest].contains { kind in
              guard key.hasPrefix(kind.prefix), let id = UUID(uuidString: String(key.dropFirst(kind.prefix.count))) else { return false }
              return key == CloudDocument.key(kind, id: id)
            }
          }) else { throw PairingError.invalidData }
    guard now >= value.lastSynchronizedAt, now.timeIntervalSince(value.lastSynchronizedAt) < 30 * 86400 else {
      return try value.resettingCursor(now: now)
    }
    return value
  }
}
