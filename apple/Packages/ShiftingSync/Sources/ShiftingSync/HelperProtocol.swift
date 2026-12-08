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

public enum HelperError: Error, Sendable {
  case invalidRequest
  /// Saved state names another helper identity, as after a lost Keychain item or a new bundle ID.
  case identityChanged
  /// The link's TLS identity or listener could not be made; iCloud carries everything meanwhile.
  case linkUnavailable
}

public struct HelperRequest: Decodable, Sendable {
  public let id: UUID
  public let operation: Operation

  public enum Operation: Sendable {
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
    /// The Remote server this Mac joins, as whose email and with which name: the admin's own Mac with the setup line's code, any
    /// other Mac by asking. A private address names its key's fingerprint. No host leaves the server and forgets it.
    case configureServer(host: String?, fingerprint: String?, setupCode: String?, email: String?, name: String?)
    case serverStatus
    /// Connect at once instead of waiting for the next try.
    case serverRetry
    /// The admin's answer to a Mac's request, or removing a Mac: approve, decline or remove.
    case serverDecide(macID: UUID, choice: String)
    /// Asks for the administrator's password to add or remove the rule that lets this user switch sleep off with the lid closed.
    case sleepPermission(allow: Bool, user: String)

    public var isControl: Bool {
      switch self {
      case .synchronize, .publishStatus, .publishReceipts, .publishReadResult, .publishSources, .cloudCheck, .linkInbox, .linkReceipts, .linkReadResult,
           .linkStatus: false
      default: true
      }
    }

    /// Link and server operations never wait behind an iCloud turn. Nor does the sleep permission, whose password sheet may
    /// stay open for minutes.
    public var isLink: Bool {
      switch self {
      case .linkInbox, .linkReceipts, .linkReadResult, .linkStatus, .configureServer, .serverStatus, .serverRetry, .serverDecide, .sleepPermission: true
      default: false
      }
    }
  }

  public init(id: UUID, operation: Operation) {
    self.id = id
    self.operation = operation
  }

  public init(from decoder: any Decoder) throws {
    let root = try decoder.container(keyedBy: Field.self)
    guard Set(root.allKeys.map(\.stringValue)).isSubset(of: ["id", "operation", "payload"]) else { throw HelperError.invalidRequest }
    id = try root.decode(UUID.self, forKey: Field("id"))
    let name = try root.decode(String.self, forKey: Field("operation"))
    if let bare = ["checkConnection": Operation.checkConnection, "serverStatus": .serverStatus, "serverRetry": .serverRetry][name] {
      guard !root.contains(Field("payload")) else { throw HelperError.invalidRequest }
      operation = bare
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
    case "configureServer":
      guard keys.isSubset(of: ["host", "fingerprint", "setupCode", "email", "name"]) else { throw HelperError.invalidRequest }
      let host = try payload.decodeIfPresent(String.self, forKey: Field("host"))
      let fingerprint = try payload.decodeIfPresent(String.self, forKey: Field("fingerprint"))
      let setupCode = try payload.decodeIfPresent(String.self, forKey: Field("setupCode"))
      let email = try payload.decodeIfPresent(String.self, forKey: Field("email"))
      let name = try payload.decodeIfPresent(String.self, forKey: Field("name"))
      // A host as shifting.example.com or localhost:8080, with the email and Mac name the server checks; nothing without a host.
      if host == nil {
        guard keys.isEmpty else { throw HelperError.invalidRequest }
      } else {
        guard let host, host.utf8.count <= 253, host.range(of: #"^[a-z0-9.-]+(:[0-9]{1,5})?$"#, options: .regularExpression) != nil,
              let email, email.count <= 254, email.range(of: #"^[^@\s]+@[^@\s]+$"#, options: .regularExpression) != nil,
              let name, name.range(of: #"^[^\p{Cc}]{1,64}$"#, options: .regularExpression) != nil, !name.allSatisfy(\.isWhitespace),
              fingerprint.map({ $0.range(of: #"^[0-9A-F]{4}-[0-9A-F]{4}$"#, options: .regularExpression) != nil }) ?? true,
              setupCode.map({ $0.range(of: #"^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$"#, options: .regularExpression) != nil }) ?? true
        else { throw HelperError.invalidRequest }
      }
      operation = .configureServer(host: host, fingerprint: fingerprint, setupCode: setupCode, email: email, name: name)
    case "serverDecide":
      guard keys == ["macID", "choice"] else { throw HelperError.invalidRequest }
      let choice = try payload.decode(String.self, forKey: Field("choice"))
      guard ["approve", "decline", "remove"].contains(choice) else { throw HelperError.invalidRequest }
      operation = try .serverDecide(macID: payload.decode(UUID.self, forKey: Field("macID")), choice: choice)
    case "sleepPermission":
      guard keys == ["action", "user"] else { throw HelperError.invalidRequest }
      let action = try payload.decode(String.self, forKey: Field("action"))
      let user = try payload.decode(String.self, forKey: Field("user"))
      // The name goes into a root-owned sudoers rule, so only a plain short user name passes; \z, as $ allows a final newline.
      guard ["allow", "remove"].contains(action), user.range(of: #"\A[a-z_][a-z0-9_.-]{0,31}\z"#, options: .regularExpression) != nil
      else { throw HelperError.invalidRequest }
      operation = .sleepPermission(allow: action == "allow", user: user)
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

public struct HelperState: Decodable, Sendable {
  public let version: Int
  public let enabled: Bool
  public let macID: UUID?
  public let accountScope: String?
  public let macName: String?
  public let macPublicKey: Data?
  public let revision: Int64
  public let invitation: HelperInvitation?
  public let pendingClaim: PairingClaim?
  public let grants: [PairingGrant]

  public func validate(identity: DevicePublicIdentity, scope: String) throws {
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

public struct HelperIdentity: Encodable, Sendable {
  public let macID: UUID
  public let accountScope: String
  public let macName: String
  public let macPublicKey: Data

  public init(macID: UUID, accountScope: String, macName: String, macPublicKey: Data) {
    self.macID = macID
    self.accountScope = accountScope
    self.macName = macName
    self.macPublicKey = macPublicKey
  }
}

public struct HelperInvitation: Codable, Sendable {
  public let invitationID: UUID
  public let issuedAt: Int64
  public let expiresAt: Int64
  public var code: String?

  public init(invitationID: UUID, issuedAt: Int64, expiresAt: Int64, code: String? = nil) {
    self.invitationID = invitationID
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
    self.code = code
  }
}

public struct HelperCheck: Encodable, Sendable {
  public let verifiedAt: Date
  public let roundTripMilliseconds: Int

  public init(verifiedAt: Date, roundTripMilliseconds: Int) {
    self.verifiedAt = verifiedAt
    self.roundTripMilliseconds = roundTripMilliseconds
  }
}

public struct ReceiptAcknowledgement: Encodable, Sendable {
  public let requestID: UUID
  public let revision: Int64
  public let expiresAt: Int64
  public let wireHash: String

  public init(requestID: UUID, revision: Int64, expiresAt: Int64, wireHash: String) {
    self.requestID = requestID
    self.revision = revision
    self.expiresAt = expiresAt
    self.wireHash = wireHash
  }
}

public struct HelperReadRequest: Encodable, Sendable {
  public let request: SignedPayload
  public let query: ReadQuery

  public init(request: SignedPayload, query: ReadQuery) {
    self.request = request
    self.query = query
  }
}

/// A read a phone watches: answered again whenever its answer changes, until `until`.
public struct HelperWatch: Encodable, Equatable, Sendable {
  public let request: SignedPayload
  public let query: ReadQuery
  public let until: Int64

  public init(request: SignedPayload, query: ReadQuery, until: Int64) {
    self.request = request
    self.query = query
    self.until = until
  }
}

public struct HelperReadResult: Sendable {
  public let source: SourceRevision
  public let request: SignedPayload
  public let status: ReadProjection.Status
  public let data: Data?
  public let message: String?

  public init(source: SourceRevision, request: SignedPayload, status: ReadProjection.Status, data: Data?, message: String?) throws {
    let interest = try ReadInterest.decode(request.payload)
    _ = try ReadProjection(source: source, interest: interest, generatedAt: 0, status: status, data: data, message: message)
    self.source = source
    self.request = request
    self.status = status
    self.data = data
    self.message = message
  }
}

public struct HelperResponse: Encodable, Sendable {
  public var id: UUID?
  public let status: Status
  public var message: String?
  public var code: String?
  public var identity: HelperIdentity?
  public var invitation: HelperInvitation?
  public var check: HelperCheck?
  public var claim: PairingClaim?
  public var contentBytes: Int64?
  public var retryAfterSeconds: Double?
  public var requests: [SignedPayload]?
  public var publishedReceipts: [ReceiptAcknowledgement]?
  public var publishedSources: [SourceAcknowledgement]?
  public var readRequests: [HelperReadRequest]?
  public var moreChanges: Bool?
  /// Phones whose same-Wi-Fi link is verified now; Electron pushes changes while there is one.
  public var linkedPhones: [UUID]?
  /// Phones whose request or read this Mac verified since its last answer, by iCloud or the link.
  public var reachedPhones: [UUID]?
  /// Phones connected to this Mac's Remote server now, with their sealing keys known.
  public var serverPhones: [UUID]?
  /// The reads phones watch now, on the link or the server.
  public var watchedReads: [HelperWatch]?
  /// macOS seems to keep Local Network off for Shifting, so phones reach this Mac only through iCloud.
  public var localNetworkDenied: Bool?
  /// A light check found phone work that the last turn didn't have.
  public var changed: Bool?
  /// Phones whose app is open now, by their session marks in this Mac's inbox.
  public var sessions: Int?
  /// The Remote server this Mac uses, and where joining it stands.
  public var server: HelperServerStatus?

  public enum Status: String, Encodable, Sendable { case ok, error, unavailable, invalidRequest, requestTooLarge }

  public init(id: UUID? = nil,
              status: Status,
              message: String? = nil,
              code: String? = nil,
              identity: HelperIdentity? = nil,
              invitation: HelperInvitation? = nil,
              check: HelperCheck? = nil,
              claim: PairingClaim? = nil,
              contentBytes: Int64? = nil,
              retryAfterSeconds: Double? = nil,
              requests: [SignedPayload]? = nil,
              publishedReceipts: [ReceiptAcknowledgement]? = nil,
              publishedSources: [SourceAcknowledgement]? = nil,
              readRequests: [HelperReadRequest]? = nil,
              moreChanges: Bool? = nil,
              linkedPhones: [UUID]? = nil,
              reachedPhones: [UUID]? = nil,
              localNetworkDenied: Bool? = nil,
              changed: Bool? = nil,
              sessions: Int? = nil,
              server: HelperServerStatus? = nil)
  {
    self.id = id
    self.status = status
    self.message = message
    self.code = code
    self.identity = identity
    self.invitation = invitation
    self.check = check
    self.claim = claim
    self.contentBytes = contentBytes
    self.retryAfterSeconds = retryAfterSeconds
    self.requests = requests
    self.publishedReceipts = publishedReceipts
    self.publishedSources = publishedSources
    self.readRequests = readRequests
    self.moreChanges = moreChanges
    self.linkedPhones = linkedPhones
    self.reachedPhones = reachedPhones
    self.localNetworkDenied = localNetworkDenied
    self.changed = changed
    self.sessions = sessions
    self.server = server
  }
}

/// The Remote server a Mac uses and where joining it stands. `state` is `paused` while iPhone access is off; `connecting`, with
/// the next try's time after a failure; `waiting` for the admin, with the request's code and expiry; `connected`, with the
/// admin's roster on the admin's Mac; `declined`, `expired` or `removed`; `wrongKey` when the server's key isn't the
/// fingerprint's; or `refused` with the server's close code.
public struct HelperServerStatus: Encodable, Equatable, Sendable {
  public let host: String
  /// `7F3A-91C2`, for a private address.
  public let fingerprint: String?
  public let email: String
  public let name: String
  /// Joining as the admin with a setup line, until the server welcomes this Mac.
  public let setup: Bool
  public var state = "paused"
  public var admin: Bool?
  public var requestCode: String?
  public var expiresAt: Int64?
  public var nextTryAt: Int64?
  public var closeCode: Int?
  public var roster: ServerRoster?

  public init(host: String, fingerprint: String?, email: String, name: String, setup: Bool) {
    self.host = host
    self.fingerprint = fingerprint
    self.email = email
    self.name = name
    self.setup = setup
  }
}

/// What the admin's Mac hears from its Remote server: the requests waiting for an answer and the Macs in.
public struct ServerRoster: Codable, Equatable, Sendable {
  public struct Pending: Codable, Equatable, Sendable {
    public let macID: UUID
    public let name: String
    public let email: String
    public let code: String
    public let askedAt: Int64
    public let expiresAt: Int64
  }

  public struct Joined: Codable, Equatable, Sendable {
    public let macID: UUID
    public let name: String
    public let email: String
    public let joinedAt: Int64
    public let admin: Bool
  }

  public let requests: [Pending]
  public let members: [Joined]
}
