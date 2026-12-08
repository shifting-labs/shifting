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

public struct CloudDocument: Equatable, Sendable {
  public enum Kind: String, CaseIterable, Codable, Sendable {
    case pairingOffer, pairingExchange, pairingResponse, pairingClaim, pairingGrant, macSnapshot, remoteRequest, remoteReceipt, readInterest, readProjection, sourceDeletion, sourceCheckpoint, sessionMark
    /// The Remote server a Mac's phones reach it through. Its own document, so phones that don't read it skip it.
    case remoteServer

    var prefix: String {
      switch self {
      case .pairingOffer: "offer-"
      case .pairingExchange: "exchange-"
      case .pairingResponse: "pair-response-"
      case .pairingClaim: "claim-"
      case .pairingGrant: "grant-"
      case .macSnapshot: "mac-"
      case .remoteRequest: "request-"
      case .remoteReceipt: "receipt-"
      case .readInterest: "read-"
      case .readProjection: "view-"
      case .sourceDeletion: "deleted-"
      case .sourceCheckpoint: "sources-"
      case .sessionMark: "session-"
      case .remoteServer: "server-"
      }
    }

    var maximumBytes: Int {
      switch self {
      case .macSnapshot, .readProjection: 384 * 1024
      case .remoteRequest: 128 * 1024
      case .remoteReceipt, .sourceCheckpoint: 16 * 1024
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .pairingGrant, .readInterest, .sourceDeletion, .remoteServer: 8192
      case .sessionMark: 1024
      }
    }

    /// A signed claim or request keeps its first bytes: a retry of the same bytes succeeds, and new intent needs a new key.
    var isImmutable: Bool {
      [.pairingExchange, .pairingResponse, .pairingClaim, .remoteRequest].contains(self)
    }

    var lifetime: TimeInterval {
      switch self {
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim, .readInterest, .sessionMark: 300
      case .readProjection: 900
      case .remoteRequest: 86400
      case .pairingGrant, .macSnapshot, .remoteReceipt, .sourceDeletion, .sourceCheckpoint, .remoteServer: 30 * 86400
      }
    }

    /// What phones send a Mac goes to its inbox and what it answers to its outbox. Pairing stays in the shared zone, where a phone
    /// finds a Mac's code before it knows the Mac.
    func zone(_ macID: UUID) -> CloudZone {
      switch self {
      case .remoteRequest, .readInterest, .sessionMark: .inbox(macID)
      case .pairingGrant, .macSnapshot, .remoteReceipt, .readProjection, .sourceDeletion, .sourceCheckpoint, .remoteServer: .outbox(macID)
      case .pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim: .shared
      }
    }

    static func of(key: String) -> Self? {
      allCases.first { key.hasPrefix($0.prefix) && UUID(uuidString: String(key.dropFirst($0.prefix.count))) != nil }
    }
  }

  public let key: String
  public let kind: Kind
  public let macID: UUID
  public let expiresAt: Date
  public let retainWhileActive: Bool
  public let payload: Data

  public init(key: String, kind: Kind, macID: UUID, expiresAt: Date,
              retainWhileActive: Bool = false, payload: Data) throws
  {
    self.key = key
    self.kind = kind
    self.macID = macID
    self.expiresAt = expiresAt
    self.retainWhileActive = retainWhileActive
    self.payload = payload
    try validate()
  }

  var zone: CloudZone {
    kind.zone(macID)
  }

  public static func key(_ kind: Kind, id: UUID) -> String {
    kind.prefix + id.uuidString.lowercased()
  }

  func validate() throws {
    guard key.hasPrefix(kind.prefix),
          let id = UUID(uuidString: String(key.dropFirst(kind.prefix.count))),
          key == Self.key(kind, id: id),
          ![.pairingOffer, .macSnapshot, .sourceCheckpoint, .remoteServer].contains(kind) || id == macID,
          !payload.isEmpty, payload.count <= kind.maximumBytes,
          expiresAt.timeIntervalSince1970.isFinite, expiresAt.timeIntervalSince1970 > 0,
          !retainWhileActive || kind == .macSnapshot || kind == .remoteReceipt
    else { throw CloudKitConnectionError.invalidCloudData }
  }
}

/// Where a record lives. Each Mac has an inbox only phones write and an outbox only it writes, so a push names whom it's for;
/// pairing, alerts, presence marks and connection probes stay in the shared zone.
public enum CloudZone: Hashable, Sendable {
  case shared, inbox(UUID), outbox(UUID)

  var name: String {
    switch self {
    case .shared: "ShiftingCompanion"
    case let .inbox(mac): "inbox-" + mac.uuidString.lowercased()
    case let .outbox(mac): "outbox-" + mac.uuidString.lowercased()
    }
  }

  /// The zone a name is, or nil for a name this app never makes.
  init?(name: String) {
    let candidates: [Self] = [.shared] + [("inbox-", Self.inbox), ("outbox-", Self.outbox)].compactMap { prefix, make in
      name.hasPrefix(prefix) ? UUID(uuidString: String(name.dropFirst(prefix.count))).map(make) : nil
    }
    guard let zone = candidates.first(where: { $0.name == name }) else { return nil }
    self = zone
  }
}

/// One read of a zone's changes, with the changed documents whole; each still requires signature and authority checks.
public struct CloudDocumentPage: Sendable {
  public let documents: [CloudDocument]
  public let deletedKeys: [String]
  /// Changed records the page could not read; their keys are fetched again by name.
  public let unreadableKeys: [String]
  public let cursor: Data
  public let moreComing: Bool

  public init(documents: [CloudDocument], deletedKeys: [String], unreadableKeys: [String] = [], cursor: Data, moreComing: Bool) {
    self.documents = documents
    self.deletedKeys = deletedKeys
    self.unreadableKeys = unreadableKeys
    self.cursor = cursor
    self.moreComing = moreComing
  }
}
