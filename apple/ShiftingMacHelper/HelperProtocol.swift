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
import ShiftingSync

enum HelperError: Error {
  case invalidRequest
  /// Saved state names another helper identity, as after a lost Keychain item or a new bundle ID.
  case identityChanged
  /// The link's TLS identity or listener could not be made; iCloud carries everything meanwhile.
  case linkUnavailable
}

struct HelperRequest: Decodable {
  let id: UUID
  let operation: Operation

  enum Operation {
    case checkConnection
    case identity(String)
    case createInvitation(HelperState)
    case synchronize(HelperState, SnapshotProjection?, SourceRevision?)
    /// Status, saved in iCloud with the alerts that name it, and sent to a linked phone.
    case publishStatus(HelperState, SnapshotProjection, SourceRevision)
    case publishReceipts(HelperState, [RequestReceipt])
    case publishSources(HelperState, HelperSources)
    case publishReadResult(HelperState, HelperReadResult)
    /// The link's requests and reads, checked against the account the last iCloud turn confirmed, with no iCloud call.
    /// Only iCloud's change feed, between turns while the phone is active; a full turn follows when phone work is new.
    case cloudCheck(HelperState)
    case linkInbox(HelperState)
    case linkReceipts(HelperState, [RequestReceipt])
    case linkReadResult(HelperState, HelperReadResult)
    /// Status for a linked phone only, between the iCloud saves Electron spaces out.
    case linkStatus(HelperState, SnapshotProjection, SourceRevision)

    var isControl: Bool {
      switch self {
      case .synchronize, .publishStatus, .publishReceipts, .publishReadResult, .publishSources, .cloudCheck, .linkInbox, .linkReceipts, .linkReadResult,
           .linkStatus: false
      default: true
      }
    }

    /// Link operations never wait behind an iCloud turn.
    var isLink: Bool {
      switch self {
      case .linkInbox, .linkReceipts, .linkReadResult, .linkStatus: true
      default: false
      }
    }
  }

  init(id: UUID, operation: Operation) {
    self.id = id
    self.operation = operation
  }

  init(from decoder: any Decoder) throws {
    let root = try decoder.container(keyedBy: Field.self)
    guard Set(root.allKeys.map(\.stringValue)).isSubset(of: ["id", "operation", "payload"]) else { throw HelperError.invalidRequest }
    id = try root.decode(UUID.self, forKey: Field("id"))
    let name = try root.decode(String.self, forKey: Field("operation"))
    if name == "checkConnection" {
      guard !root.contains(Field("payload")) else { throw HelperError.invalidRequest }
      operation = .checkConnection
      return
    }
    let payload = try root.nestedContainer(keyedBy: Field.self, forKey: Field("payload"))
    let keys = Set(payload.allKeys.map(\.stringValue))
    switch name {
    case "identity":
      guard keys == ["macName"] else { throw HelperError.invalidRequest }
      let name = try payload.decode(String.self, forKey: Field("macName"))
      guard !name.isEmpty, name == name.trimmingCharacters(in: .whitespacesAndNewlines), name.utf8.count <= 120,
            !name.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw HelperError.invalidRequest }
      operation = .identity(name)
    case "createInvitation":
      guard keys == ["state"] else { throw HelperError.invalidRequest }
      operation = try .createInvitation(payload.decode(HelperState.self, forKey: Field("state")))
    case "synchronize":
      guard keys.isSubset(of: ["state", "snapshot", "source"]) else { throw HelperError.invalidRequest }
      let snapshot = try payload.decodeIfPresent(SnapshotProjection.self, forKey: Field("snapshot"))
      let source = try payload.decodeIfPresent(SourceRevision.self, forKey: Field("source"))
      guard (snapshot == nil) == (source == nil) else { throw HelperError.invalidRequest }
      operation = try .synchronize(payload.decode(HelperState.self, forKey: Field("state")), snapshot, source)
    case "publishStatus", "linkStatus":
      guard keys == ["state", "snapshot", "source"] else { throw HelperError.invalidRequest }
      let state = try payload.decode(HelperState.self, forKey: Field("state"))
      let snapshot = try payload.decode(SnapshotProjection.self, forKey: Field("snapshot"))
      let source = try payload.decode(SourceRevision.self, forKey: Field("source"))
      operation = name == "linkStatus" ? .linkStatus(state, snapshot, source) : .publishStatus(state, snapshot, source)
    case "publishSources":
      guard keys == ["state", "sources"] else { throw HelperError.invalidRequest }
      let sources = try payload.decode(HelperSources.self, forKey: Field("sources"))
      try sources.validateStructure()
      operation = try .publishSources(payload.decode(HelperState.self, forKey: Field("state")), sources)
    case "publishReceipts", "linkReceipts":
      guard keys == ["state", "receipts"] else { throw HelperError.invalidRequest }
      let receipts = try payload.decode([RequestReceipt].self, forKey: Field("receipts"))
      guard receipts.count <= 32, Set(receipts.map(\.requestID)).count == receipts.count else { throw HelperError.invalidRequest }
      let state = try payload.decode(HelperState.self, forKey: Field("state"))
      operation = name == "linkReceipts" ? .linkReceipts(state, receipts) : .publishReceipts(state, receipts)
    case "publishReadResult", "linkReadResult":
      guard keys.isSubset(of: ["state", "request", "status", "data", "message", "source"]) else { throw HelperError.invalidRequest }
      let result = try HelperReadResult(source: payload.decode(SourceRevision.self, forKey: Field("source")), request: payload.decode(SignedPayload.self, forKey: Field("request")),
                                        status: payload.decode(ReadProjection.Status.self, forKey: Field("status")),
                                        data: payload.decodeIfPresent(Data.self, forKey: Field("data")),
                                        message: payload.decodeIfPresent(String.self, forKey: Field("message")))
      let state = try payload.decode(HelperState.self, forKey: Field("state"))
      operation = name == "linkReadResult" ? .linkReadResult(state, result) : .publishReadResult(state, result)
    case "cloudCheck":
      guard keys == ["state"] else { throw HelperError.invalidRequest }
      operation = try .cloudCheck(payload.decode(HelperState.self, forKey: Field("state")))
    case "linkInbox":
      guard keys == ["state"] else { throw HelperError.invalidRequest }
      operation = try .linkInbox(payload.decode(HelperState.self, forKey: Field("state")))
    default: throw HelperError.invalidRequest
    }
  }
}

private struct Field: CodingKey {
  let stringValue: String
  var intValue: Int? {
    nil
  }

  init(_ value: String) {
    stringValue = value
  }

  init?(stringValue: String) {
    self.stringValue = stringValue
  }

  init?(intValue _: Int) {
    nil
  }
}

struct HelperState: Decodable {
  let version: Int
  let enabled: Bool
  let macID: UUID?
  let accountScope: String?
  let macName: String?
  let macPublicKey: Data?
  let revision: Int64
  let invitation: HelperInvitation?
  let pendingClaim: PairingClaim?
  let grants: [PairingGrant]

  func validate(identity: DevicePublicIdentity, scope: String) throws {
    guard version == 1, revision >= 0, grants.count <= 32,
          Set(grants.map(\.grantID)).count == grants.count,
          pendingClaim == nil || invitation != nil,
          enabled || (invitation == nil && pendingClaim == nil && !grants.contains(where: { $0.status == .active }))
    else { throw HelperError.invalidRequest }
    guard macID == identity.id, macPublicKey == identity.publicKey else { throw HelperError.identityChanged }
    guard accountScope == scope else { throw CloudKitConnectionError.accountChanged }
    guard let macName, !macName.isEmpty, macName.utf8.count <= 120,
          macName == macName.trimmingCharacters(in: .whitespacesAndNewlines),
          !macName.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { throw HelperError.invalidRequest }
    if let invitation {
      guard invitation.issuedAt >= 0, invitation.expiresAt > invitation.issuedAt,
            invitation.expiresAt - invitation.issuedAt <= 300_000 else { throw HelperError.invalidRequest }
    }
    for grant in grants {
      guard grant.macID == identity.id, grant.macPublicKey == identity.publicKey, grant.accountScope == scope,
            grant.revision <= revision else { throw HelperError.invalidRequest }
    }
  }
}

struct HelperIdentity: Encodable {
  let macID: UUID
  let accountScope: String
  let macName: String
  let macPublicKey: Data
}

struct HelperInvitation: Codable {
  let invitationID: UUID
  let issuedAt: Int64
  let expiresAt: Int64
  var code: String?
}

struct HelperCheck: Encodable {
  let verifiedAt: Date
  let roundTripMilliseconds: Int
}

struct ReceiptAcknowledgement: Encodable {
  let requestID: UUID
  let revision: Int64
  let expiresAt: Int64
  let wireHash: String
}

struct HelperReadRequest: Encodable {
  let request: SignedPayload
  let query: ReadQuery
}

struct HelperReadResult {
  let source: SourceRevision
  let request: SignedPayload
  let status: ReadProjection.Status
  let data: Data?
  let message: String?

  init(source: SourceRevision, request: SignedPayload, status: ReadProjection.Status, data: Data?, message: String?) throws {
    let interest = try ReadInterest.decode(request.payload)
    _ = try ReadProjection(source: source, interest: interest, generatedAt: 0, status: status, data: data, message: message)
    self.source = source
    self.request = request
    self.status = status
    self.data = data
    self.message = message
  }
}

struct HelperResponse: Encodable {
  var id: UUID?
  let status: Status
  var message: String?
  var code: String?
  var identity: HelperIdentity?
  var invitation: HelperInvitation?
  var check: HelperCheck?
  var claim: PairingClaim?
  var contentBytes: Int64?
  var retryAfterSeconds: Double?
  var requests: [SignedPayload]?
  var publishedReceipts: [ReceiptAcknowledgement]?
  var publishedSources: [SourceAcknowledgement]?
  var readRequests: [HelperReadRequest]?
  var moreChanges: Bool?
  /// Phones whose same-Wi-Fi link is verified now; Electron pushes changes while there is one.
  var linkedPhones: [UUID]?
  /// Phones whose request or read this Mac verified since its last answer, by iCloud or the link.
  var reachedPhones: [UUID]?
  /// macOS seems to keep Local Network off for Shifting, so phones reach this Mac only through iCloud.
  var localNetworkDenied: Bool?
  /// A light check found phone work that the last turn didn't have.
  var changed: Bool?
  /// Phones whose app is open now, by their session marks in this Mac's inbox.
  var sessions: Int?

  enum Status: String, Encodable { case ok, error, unavailable, invalidRequest, requestTooLarge }
}
