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
    /// New states of Live Activities phones follow this Mac's tasks with, for the Remote server to push through Apple.
    case activityUpdates(HelperState, [ActivityUpdate])
    /// The Remote server this Mac joins, with which name: with a setup line's or an invite's code as its account's first device, or
    /// by asking to join the account with this email as its next device. A private address names its key's fingerprint. No host
    /// leaves the server and forgets it.
    case configureServer(host: String?, fingerprint: String?, code: String?, email: String?, name: String?)
    /// What a setup line's or an invite's code is for, before joining with it.
    case checkServerCode(host: String, fingerprint: String?, code: String)
    case serverStatus
    /// Connect at once instead of waiting for the next try.
    case serverRetry
    /// Start comparing six digits with a device asking to join this Mac's account.
    case serverCompare(deviceID: UUID)
    /// While asking to join: this Mac's person says the digits it shows match the other device's.
    case serverConfirm(digits: String)
    /// Approve or decline a device asking to join this Mac's account, or remove one of its devices; an admin may remove anyone's. An
    /// approval comes with the digits the asking device shows.
    case serverDecide(deviceID: UUID, choice: String, digits: String?, also: [UUID] = [])
    /// An admin invites someone, naming who they are on GitHub, or cancels their invite; says who someone with an account is on
    /// GitHub; makes them an admin or a member; or removes them.
    case serverManage(action: String, email: String, github: GitHubUser?)
    /// An admin makes invite codes, says they copied one to give it to someone, or deletes one nobody has used.
    case serverInviteCodes(action: String, count: Int?, code: String?)
    /// Say who this Mac's person is on GitHub, with the code of the page GitHub sent them back to and the secret Shifting opened it with.
    case serverConnectGitHub(code: String, secret: String)
    /// The hash of this Mac's key, which a server with open sign-up gets on its sign-in page: the code the page hands back works only
    /// with that key.
    case serverSignIn
    /// While asking to join: every other device leaves the account, which goes on with this Mac alone.
    case serverStartOver
    /// Delete this person's account on the server, with everything it keeps about them, then forget the server.
    case serverDeleteAccount
    /// A task host's phones: the phones of its owner's account, as its list says once checked back to the account's first device.
    case accountPhones
    /// A task host's backend calls from its account's computers, oldest first, as many as one answer line holds.
    case linkCalls
    /// One piece of a task host backend's answer to a computer's call, sent once the call's earlier pieces have room.
    case linkAnswer(HelperAnswer)
    /// One piece of this computer's call to a task host's backend, sent once the call's earlier pieces have room.
    case callBackend(HelperCall)
    /// Pieces of the answers to this computer's calls, oldest first, as many as one answer line holds.
    case backendAnswers
    /// Chat on this computer's Remote server, on or off: on, the server runs with iPhone access off too.
    case serverChat(on: Bool)
    /// Chat frames that arrived, as the server wrote them, as many as one answer line holds.
    case chatInbox
    /// One chat frame for the server, as its JSON text; unavailable while chat isn't connected.
    case chatSend(String)

    public var isControl: Bool {
      switch self {
      case .synchronize, .publishStatus, .publishReceipts, .publishReadResult, .publishSources, .cloudCheck, .linkInbox, .linkReceipts, .linkReadResult,
           .linkStatus, .activityUpdates, .linkCalls, .linkAnswer, .callBackend, .backendAnswers, .chatInbox, .chatSend: false
      default: true
      }
    }

    /// Link and server operations never wait behind an iCloud turn.
    public var isLink: Bool {
      switch self {
      case .linkInbox, .linkReceipts, .linkReadResult, .linkStatus, .activityUpdates, .configureServer, .checkServerCode, .serverStatus, .serverRetry,
           .serverCompare, .serverConfirm, .serverDecide, .serverManage, .serverInviteCodes, .serverConnectGitHub, .serverSignIn, .serverStartOver, .serverDeleteAccount,
           .accountPhones, .linkCalls, .linkAnswer, .callBackend, .backendAnswers, .serverChat, .chatInbox, .chatSend: true
      default: false
      }
    }
  }

  public init(id: UUID, operation: Operation) {
    self.id = id
    self.operation = operation
  }

  /// A server's host as shifting.example.com or localhost:8080.
  static func isHost(_ host: String) -> Bool {
    host.utf8.count <= 253 && host.range(of: #"^[a-z0-9.-]+(:[0-9]{1,5})?$"#, options: .regularExpression) != nil
  }

  static func isDigits(_ digits: String) -> Bool {
    digits.range(of: #"^[0-9]{6}$"#, options: .regularExpression) != nil
  }

  static func isFingerprint(_ fingerprint: String) -> Bool {
    fingerprint.range(of: #"^[0-9A-F]{4}(-[0-9A-F]{4}){4}$"#, options: .regularExpression) != nil
  }

  /// A device's name, as the server takes it.
  static func isName(_ name: String) -> Bool {
    name.range(of: #"^[^\p{Cc}]{1,64}$"#, options: .regularExpression) != nil && !name.allSatisfy(\.isWhitespace)
  }

  /// A setup line's or an invite's code.
  static func isCode(_ code: String) -> Bool {
    code.range(of: #"^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$"#, options: .regularExpression) != nil
  }

  static func isEmail(_ email: String) -> Bool {
    email.count <= 254 && email.range(of: #"^[^@\s]+@[^@\s]+$"#, options: .regularExpression) != nil
  }

  public init(from decoder: any Decoder) throws {
    let root = try decoder.container(keyedBy: Field.self)
    guard Set(root.allKeys.map(\.stringValue)).isSubset(of: ["id", "operation", "payload"]) else { throw HelperError.invalidRequest }
    id = try root.decode(UUID.self, forKey: Field("id"))
    let name = try root.decode(String.self, forKey: Field("operation"))
    if let bare = ["checkConnection": Operation.checkConnection, "serverStatus": .serverStatus, "serverRetry": .serverRetry,
                   "serverSignIn": .serverSignIn, "serverStartOver": .serverStartOver, "serverDeleteAccount": .serverDeleteAccount,
                   "accountPhones": .accountPhones, "linkCalls": .linkCalls, "backendAnswers": .backendAnswers, "chatInbox": .chatInbox][name]
    {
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
    case "activityUpdates":
      guard keys == ["state", "updates"] else { throw HelperError.invalidRequest }
      let updates = try payload.decode([ActivityUpdate].self, forKey: Field("updates"))
      guard updates.count <= 16, Set(updates.map(\.activityID)).count == updates.count,
            updates.allSatisfy({ $0.state.startedAt >= 0 && ($0.state.steps.map { (0 ... 1_000_000).contains($0) } ?? true) })
      else { throw HelperError.invalidRequest }
      operation = try .activityUpdates(payload.decode(HelperState.self, forKey: Field("state")), updates)
    case "cloudCheck":
      guard keys == ["state"] else { throw HelperError.invalidRequest }
      operation = try .cloudCheck(payload.decode(HelperState.self, forKey: Field("state")))
    case "linkInbox":
      guard keys == ["state"] else { throw HelperError.invalidRequest }
      operation = try .linkInbox(payload.decode(HelperState.self, forKey: Field("state")))
    case "configureServer":
      guard keys.isSubset(of: ["host", "fingerprint", "code", "email", "name"]) else { throw HelperError.invalidRequest }
      let host = try payload.decodeIfPresent(String.self, forKey: Field("host"))
      let fingerprint = try payload.decodeIfPresent(String.self, forKey: Field("fingerprint"))
      let code = try payload.decodeIfPresent(String.self, forKey: Field("code"))
      let email = try payload.decodeIfPresent(String.self, forKey: Field("email"))
      let name = try payload.decodeIfPresent(String.self, forKey: Field("name"))
      // A host with this Mac's name, and a code to join with or the email of the account to ask; nothing without a host.
      if host == nil {
        guard keys.isEmpty else { throw HelperError.invalidRequest }
      } else {
        guard let host, Self.isHost(host), fingerprint.map(Self.isFingerprint) ?? true, let name, Self.isName(name),
              code.map(Self.isCode) ?? (email.map(Self.isEmail) ?? false), email.map(Self.isEmail) ?? true
        else { throw HelperError.invalidRequest }
      }
      operation = .configureServer(host: host, fingerprint: fingerprint, code: code, email: email, name: name)
    case "checkServerCode":
      guard keys.isSubset(of: ["host", "fingerprint", "code"]) else { throw HelperError.invalidRequest }
      let host = try payload.decode(String.self, forKey: Field("host"))
      let fingerprint = try payload.decodeIfPresent(String.self, forKey: Field("fingerprint"))
      let code = try payload.decode(String.self, forKey: Field("code"))
      guard Self.isHost(host), fingerprint.map(Self.isFingerprint) ?? true, Self.isCode(code) else { throw HelperError.invalidRequest }
      operation = .checkServerCode(host: host, fingerprint: fingerprint, code: code)
    case "serverCompare":
      guard keys == ["deviceID"] else { throw HelperError.invalidRequest }
      operation = try .serverCompare(deviceID: payload.decode(UUID.self, forKey: Field("deviceID")))
    case "serverConfirm":
      guard keys == ["digits"] else { throw HelperError.invalidRequest }
      let digits = try payload.decode(String.self, forKey: Field("digits"))
      guard Self.isDigits(digits) else { throw HelperError.invalidRequest }
      operation = .serverConfirm(digits: digits)
    case "serverDecide":
      guard keys.isSubset(of: ["deviceID", "choice", "digits", "also"]) else { throw HelperError.invalidRequest }
      let choice = try payload.decode(String.self, forKey: Field("choice"))
      let digits = try payload.decodeIfPresent(String.self, forKey: Field("digits"))
      let also = try payload.decodeIfPresent([UUID].self, forKey: Field("also")) ?? []
      guard ["approve", "decline", "remove", "readmit"].contains(choice), (choice == "approve") == (digits != nil), digits.map(Self.isDigits) ?? true,
            also.isEmpty || choice == "remove", also.count <= 64 else { throw HelperError.invalidRequest }
      operation = try .serverDecide(deviceID: payload.decode(UUID.self, forKey: Field("deviceID")), choice: choice, digits: digits, also: also)
    case "serverManage":
      guard keys == ["action", "email"] || keys == ["action", "email", "github"] else { throw HelperError.invalidRequest }
      let action = try payload.decode(String.self, forKey: Field("action"))
      let email = try payload.decode(String.self, forKey: Field("email"))
      let github = try payload.decodeIfPresent(GitHubUser.self, forKey: Field("github"))
      guard ["invite", "uninvite", "github", "admin", "member", "remove"].contains(action), Self.isEmail(email), github?.valid ?? true,
            action == "github" ? github != nil : github == nil || action == "invite"
      else { throw HelperError.invalidRequest }
      operation = .serverManage(action: action, email: email, github: github)
    case "serverInviteCodes":
      let action = try payload.decode(String.self, forKey: Field("action"))
      let count = try payload.decodeIfPresent(Int.self, forKey: Field("count"))
      let code = try payload.decodeIfPresent(String.self, forKey: Field("code"))
      guard action == "make" ? keys == ["action", "count"] && (1 ... 50).contains(count ?? 0)
        : ["copied", "delete"].contains(action) && keys == ["action", "code"] && Self.isCode(code ?? "")
      else { throw HelperError.invalidRequest }
      operation = .serverInviteCodes(action: action, count: count, code: code)
    case "serverConnectGitHub":
      guard keys == ["code", "secret"] else { throw HelperError.invalidRequest }
      let code = try payload.decode(String.self, forKey: Field("code"))
      let secret = try payload.decode(String.self, forKey: Field("secret"))
      guard Self.isCode(code), secret.range(of: #"^[A-Za-z0-9_-]{43}$"#, options: .regularExpression) != nil else { throw HelperError.invalidRequest }
      operation = .serverConnectGitHub(code: code, secret: secret)
    case "linkAnswer":
      guard keys.isSubset(of: ["callID", "to", "part", "response", "body", "end", "failed"]) else { throw HelperError.invalidRequest }
      let answer = try root.decode(HelperAnswer.self, forKey: Field("payload"))
      // Checked as the piece it becomes, whose sender the helper adds.
      _ = try answer.answer(from: answer.to)
      operation = .linkAnswer(answer)
    case "callBackend":
      guard keys.isSubset(of: ["callID", "to", "part", "request", "body", "end", "cancel"]) else { throw HelperError.invalidRequest }
      let call = try root.decode(HelperCall.self, forKey: Field("payload"))
      // Checked as the piece it becomes, whose sender the helper adds.
      _ = try call.call(from: call.to)
      operation = .callBackend(call)
    case "serverChat":
      guard keys == ["on"] else { throw HelperError.invalidRequest }
      operation = try .serverChat(on: payload.decode(Bool.self, forKey: Field("on")))
    case "chatSend":
      guard keys == ["frame"] else { throw HelperError.invalidRequest }
      operation = try .chatSend(payload.decode(String.self, forKey: Field("frame")))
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
  /// How the account's phones read and write, as the newest phone's choice this Mac has; nil until one chose.
  public let flow: AccountFlow?

  public func validate(identity: DevicePublicIdentity, scope: String) throws {
    guard version == 1, revision >= 0, grants.count <= 32,
          Set(grants.map(\.grantID)).count == grants.count,
          pendingClaim == nil || invitation != nil,
          enabled || (invitation == nil && pendingClaim == nil && !grants.contains(where: { $0.status == .active })),
          (flow?.chosenAt ?? 1) > 0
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
  public let phoneID: UUID
  public let until: Int64

  public init(request: SignedPayload, query: ReadQuery, phoneID: UUID, until: Int64) {
    self.request = request
    self.query = query
    self.phoneID = phoneID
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
  /// Paired phones someone took off this Mac's server account: Electron ends each pairing, unless it is newer than that.
  public var removedPhones: [HelperRemovedPhone]?
  /// The reads phones watch now, on the link or the server.
  public var watchedReads: [HelperWatch]?
  /// The Live Activities phones follow this Mac's tasks with now, through its Remote server.
  public var activityFollows: [ActivityFollow]?
  /// macOS seems to keep Local Network off for Shifting, so phones reach this Mac only through iCloud.
  public var localNetworkDenied: Bool?
  /// A light check found phone work that the last turn didn't have.
  public var changed: Bool?
  /// Phones whose app is open now, by their session marks in this Mac's inbox.
  public var sessions: Int?
  /// The Remote server this Mac uses, and where joining it stands.
  public var server: HelperServerStatus?
  /// What a server's code checked is for.
  public var serverInvitation: ServerInvitation?
  /// The hash of this Mac's key, for a server's sign-in page.
  public var signInKey: String?
  /// Who this Mac's person is on GitHub, as its server answered.
  public var gitHub: ServerGitHub?
  /// A task host's phones, once its account's list is checked; each gets a grant from the host's backend.
  public var accountPhones: [HelperAccountPhone]?
  /// Pieces of backend calls from the account's computers, checked, for a task host's backend.
  public var calls: [BackendCall]?
  /// Pieces of the answers to this computer's calls, checked.
  public var answers: [BackendAnswer]?
  /// The account's other computers connected to the server now, so a caller knows a host is there before it waits on one.
  public var computersOnline: [UUID]?
  /// Where chat stands, with what arrived.
  public var chat: HelperChat?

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

/// Where chat with the Remote server stands: `off`, `connecting`, `connected`, `unsupported` by a server without it, or `suspended`
/// while an admin keeps this account off it; and the frames that arrived, one a line, of which a long one may go on in the next
/// answer. A new `run` means some may be missing, as after each connect: a line cut short before it never ends, and the window asks
/// the server for what it missed. And `memo`, on a device that keeps its person's.
public struct HelperChat: Encodable, Equatable, Sendable {
  public enum State: String, Encodable, Sendable {
    case off, connecting, connected, unsupported, suspended
  }

  /// The keys the memo is sealed with, of which the first one seals now, and the devices that read it, while the server says which there are.
  public struct Memo: Encodable, Equatable, Sendable {
    public struct Device: Encodable, Equatable, Sendable {
      public let name: String
      public let kind: ServerAccount.Device.Kind
      public let thisDevice: Bool
      /// It's known to have all of these keys. Nil for one this device doesn't talk to, as a phone that's paired with another computer: it gets
      /// them from another of its person's devices, and this one never hears that it did.
      public let hasKeys: Bool?

      public init(name: String, kind: ServerAccount.Device.Kind, thisDevice: Bool, hasKeys: Bool?) {
        self.name = name
        self.kind = kind
        self.thisDevice = thisDevice
        self.hasKeys = hasKeys
      }
    }

    public let keys: [Data]
    public let devices: [Device]

    public init(keys: [Data], devices: [Device]) {
      self.keys = keys
      self.devices = devices
    }
  }

  public let state: State
  public let run: UUID?
  public let frames: Data
  public let memo: Memo?

  public init(state: State, run: UUID? = nil, frames: Data = Data(), memo: Memo? = nil) {
    self.state = state
    self.run = run
    self.frames = frames
    self.memo = memo
  }
}

/// The Remote server a Mac uses and where joining it stands. `state` is `connecting`, with the next try's time after a failure;
/// `waiting` until a device of its account approves it, with the six digits once some compare; `connected`, with its account, and
/// the people on an admin's Mac; `declined`, `expired` or `removed`; `wrongKey` when the server's key isn't the fingerprint's; or
/// `refused` with the server's close code.
public struct HelperServerStatus: Encodable, Equatable, Sendable {
  /// A device of the account comparing with this Mac: its name, the six digits both show, and whether this Mac's person said
  /// they match.
  public struct Comparison: Encodable, Equatable, Sendable {
    public let name: String
    public let digits: String
    public let confirmed: Bool

    public init(name: String, digits: String, confirmed: Bool) {
      self.name = name
      self.digits = digits
      self.confirmed = confirmed
    }
  }

  public let host: String
  /// `7F3A-91C2-0D5E-B846-21AC`, for a private address.
  public let fingerprint: String?
  /// The hash of that server's key in hex, whole once it answered: files go to it beside this connection, held to the same key.
  public var key: String?
  public let email: String
  public let name: String
  /// How it joins until the server welcomes this Mac: `code` with a setup line's or an invite's code, `ask` as a next device.
  public let joining: String?
  public var state = "connecting"
  public var admin: Bool?
  public var expiresAt: Int64?
  /// While waiting, where this Mac may start the account over: the account's devices by name, any of which can let it in.
  public var devices: [String]?
  /// While waiting; any one of them can let this Mac in.
  public var comparisons: [Comparison]?
  /// Once declined, the device that did so.
  public var declinedBy: String?
  public var nextTryAt: Int64?
  public var closeCode: Int?
  public var account: HelperServerAccount?
  public var people: ServerPeople?
  /// The invite this Mac made last, with its link, which the server keeps only as a hash.
  public var invited: HelperServerInvite?
  /// Chat is on.
  public var chat = false
  /// Once connected: the server has chat.
  public var hasChat: Bool?

  public init(host: String, fingerprint: String?, email: String, name: String, joining: String?) {
    self.host = host
    self.fingerprint = fingerprint
    self.email = email
    self.name = name
    self.joining = joining
  }
}

/// This Mac's account as its settings show it: the devices asking to join, with the six digits once compared and whether each
/// says they match, and its devices.
public struct HelperServerAccount: Encodable, Equatable, Sendable {
  public struct Waiting: Encodable, Equatable, Sendable {
    public let deviceID: UUID
    public let name: String
    public let kind: ServerAccount.Device.Kind
    public let askedAt: Int64
    public let expiresAt: Int64
    public let address: String?
    public let digits: String?
    /// The asking device's person said the digits match.
    public let confirmed: Bool

    public init(deviceID: UUID, name: String, kind: ServerAccount.Device.Kind, askedAt: Int64, expiresAt: Int64, address: String?, digits: String?,
                confirmed: Bool)
    {
      self.deviceID = deviceID
      self.name = name
      self.kind = kind
      self.askedAt = askedAt
      self.expiresAt = expiresAt
      self.address = address
      self.digits = digits
      self.confirmed = confirmed
    }
  }

  public struct Device: Encodable, Equatable, Sendable {
    public let deviceID: UUID
    public let name: String
    public let kind: ServerAccount.Device.Kind
    public let joinedAt: Int64
    /// The device that let it in, by name.
    public let approvedBy: String?
    public let thisDevice: Bool
    /// On the server now, as this device hears it: a task host's window opens only onto a host that's there.
    public let online: Bool
    /// Which let it in, as the account's book says: none for the first one, and for a phone each computer it's paired with. Nil when it isn't in
    /// the book, or this device has none.
    public let letInBy: [UUID]?
    /// Whether this device counts it as its person's: the book has it, and it knows the book as this one does. None while this device has no book.
    public let counts: Bool?
    /// Only the book has it, not the server's list, as when whoever runs the server hides it.
    public let hidden: Bool?
    /// It didn't hear yet that a device was taken off, as far as it last said, so it may still let that one in.
    public let late: Bool?

    public init(deviceID: UUID, name: String, kind: ServerAccount.Device.Kind, joinedAt: Int64, approvedBy: String?, thisDevice: Bool, online: Bool = false,
                letInBy: [UUID]? = nil, counts: Bool? = nil, hidden: Bool? = nil, late: Bool? = nil)
    {
      self.deviceID = deviceID
      self.name = name
      self.kind = kind
      self.joinedAt = joinedAt
      self.approvedBy = approvedBy
      self.thisDevice = thisDevice
      self.online = online
      self.letInBy = letInBy
      self.counts = counts
      self.hidden = hidden
      self.late = late
    }
  }

  public let email: String
  /// Who its person is on GitHub; chat needs it.
  public let github: GitHubUser?
  public let admin: Bool
  public let waiting: [Waiting]
  public let devices: [Device]
  public let mostDevices: Int?
  /// Whose invite code made the account, until the two meet in chat.
  public let invitedBy: GitHubUser?
  /// Its person can say who they are on GitHub through GitHub itself.
  public let connectsGitHub: Bool?
  /// How many days the server keeps what's said in chat; none where that's for good.
  public let chatDays: Int?
  /// The server keeps the account's book, without which the others don't hear whom this device took off.
  public let hasBook: Bool

  public init(email: String, github: GitHubUser? = nil, admin: Bool, waiting: [Waiting], devices: [Device], mostDevices: Int? = nil,
              invitedBy: GitHubUser? = nil, connectsGitHub: Bool? = nil, chatDays: Int? = nil, hasBook: Bool = false)
  {
    self.email = email
    self.github = github
    self.admin = admin
    self.waiting = waiting
    self.devices = devices
    self.mostDevices = mostDevices
    self.invitedBy = invitedBy
    self.connectsGitHub = connectsGitHub
    self.chatDays = chatDays
    self.hasBook = hasBook
  }
}

public struct HelperServerInvite: Encodable, Equatable, Sendable {
  public let email: String
  public let code: String
  public let expiresAt: Int64
  /// `shifting://join?server=…&invite=…`, with `key=` for a private address.
  public let link: String

  public init(email: String, code: String, expiresAt: Int64, link: String) {
    self.email = email
    self.code = code
    self.expiresAt = expiresAt
    self.link = link
  }
}

/// Who a person is on GitHub, as an admin or GitHub itself named them: the ID GitHub gave their account, which a rename keeps, and
/// their username when it was looked up.
public struct GitHubUser: Codable, Equatable, Sendable {
  public let id: Int64
  public let login: String

  public init(id: Int64, login: String) {
    self.id = id
    self.login = login
  }

  /// GitHub's usernames: letters, digits and hyphens, at most 39, not starting with a hyphen.
  public var valid: Bool {
    id > 0 && login.range(of: #"^[A-Za-z0-9][A-Za-z0-9-]{0,38}$"#, options: .regularExpression) != nil
  }
}

/// The server's answer to who a Mac's person is on GitHub: them, from now on, or someone they can't be, as that account at GitHub is
/// `taken` by someone's here. Nobody when the code was over.
public struct ServerGitHub: Codable, Equatable, Sendable {
  public let github: GitHubUser?
  public let taken: Bool

  public init(github: GitHubUser?, taken: Bool) {
    self.github = github
    self.taken = taken
  }
}

/// What a setup line's, an invite's or a sign-in's code is for: whose account it makes, whether that's an admin's, who invited them,
/// when an invite or a sign-in's code ends, and who the invite says they are on GitHub. `nextDevice` when a sign-in's email has an
/// account with devices already, so this Mac asks one of them to let it in; servers before open sign-up leave it out.
public struct ServerInvitation: Codable, Equatable, Sendable {
  public let email: String
  public let admin: Bool
  public let invitedBy: String?
  public let expiresAt: Int64?
  public let github: GitHubUser?
  public let nextDevice: Bool?

  public init(email: String, admin: Bool, invitedBy: String? = nil, expiresAt: Int64? = nil, github: GitHubUser? = nil, nextDevice: Bool? = nil) {
    self.email = email
    self.admin = admin
    self.invitedBy = invitedBy
    self.expiresAt = expiresAt
    self.github = github
    self.nextDevice = nextDevice
  }
}

/// What the server tells each device of an account: its email, who its person is on GitHub, and whether it's an admin's, its first
/// device, the devices asking to join it, its devices, the signed entries that let them in (approvals and the notes that let phones
/// in), and the devices removed from it: the others this past week, phones until they're paired again.
public struct ServerAccount: Codable, Equatable, Sendable {
  public struct Waiting: Codable, Equatable, Sendable {
    public let deviceID: UUID
    public let name: String
    public let kind: Device.Kind
    public let publicKey: Data
    public let askedAt: Int64
    public let expiresAt: Int64
    public let address: String?

    public init(deviceID: UUID, name: String, kind: Device.Kind, publicKey: Data, askedAt: Int64, expiresAt: Int64, address: String? = nil) {
      self.deviceID = deviceID
      self.name = name
      self.kind = kind
      self.publicKey = publicKey
      self.askedAt = askedAt
      self.expiresAt = expiresAt
      self.address = address
    }
  }

  public struct Device: Codable, Equatable, Sendable {
    /// A Mac or a task host, which run work; a client, which uses a task host's; or a phone, which a Mac's or a host's note lets in.
    public enum Kind: String, Codable, Sendable {
      case mac, host, client, phone
    }

    public let deviceID: UUID
    public let name: String
    public let kind: Kind
    public let joinedAt: Int64

    public init(deviceID: UUID, name: String, kind: Kind, joinedAt: Int64) {
      self.deviceID = deviceID
      self.name = name
      self.kind = kind
      self.joinedAt = joinedAt
    }
  }

  public let email: String
  public let github: GitHubUser?
  public let admin: Bool
  public let rootID: UUID
  public let waiting: [Waiting]
  public let devices: [Device]
  public let entries: [SignedPayload]
  public let removed: [UUID]
  /// When each of those was removed, in the same order; none from a server that doesn't say.
  public let removedAt: [Int64]?
  /// How many devices it can have at most, where anyone may sign up.
  public let mostDevices: Int?
  /// Whose invite code made it, until the two meet in chat; and whether its person can say who they are on GitHub through GitHub
  /// itself. None from a server that doesn't say.
  public let invitedBy: GitHubUser?
  public let connectsGitHub: Bool?
  /// How many days what's said in chat is kept; none where that's for good, and from a server that doesn't say.
  public let chatDays: Int?
  /// Which account this is, whatever its email is by now; and which of its own devices took each of the removed off, nil when an admin's did. None
  /// from a server that doesn't say.
  public let id: UUID?
  public let removedBy: [UUID?]?

  public init(email: String, github: GitHubUser? = nil, admin: Bool, rootID: UUID, waiting: [Waiting], devices: [Device], entries: [SignedPayload],
              removed: [UUID], removedAt: [Int64]? = nil, mostDevices: Int? = nil,
              invitedBy: GitHubUser? = nil, connectsGitHub: Bool? = nil, chatDays: Int? = nil, id: UUID? = nil, removedBy: [UUID?]? = nil)
  {
    self.email = email
    self.github = github
    self.admin = admin
    self.rootID = rootID
    self.waiting = waiting
    self.devices = devices
    self.entries = entries
    self.removed = removed
    self.removedAt = removedAt
    self.mostDevices = mostDevices
    self.invitedBy = invitedBy
    self.connectsGitHub = connectsGitHub
    self.chatDays = chatDays
    self.id = id
    self.removedBy = removedBy
  }
}

/// What an admin's devices hear: everyone with an account on the server and their devices, and the invites, of each the newest; how
/// many people there are in all; and the invite codes, where a new account takes one. Servers before invite codes leave out the last two.
public struct ServerPeople: Codable, Equatable, Sendable {
  public struct Person: Codable, Equatable, Sendable {
    public let email: String
    public let github: GitHubUser?
    public let admin: Bool
    public let joinedAt: Int64
    public let devices: [ServerAccount.Device]
  }

  public struct Invite: Codable, Equatable, Sendable {
    public let email: String
    public let github: GitHubUser?
    public let madeAt: Int64
    public let expiresAt: Int64
    public let usedAt: Int64?
  }

  /// How many codes nobody has used and how many made an account, and the newest of each, the unused first.
  public struct Codes: Codable, Equatable, Sendable {
    public let left: Int
    public let used: Int
    public let newest: [Code]
  }

  /// An invite code, the admin who made it, when one last copied it, and, once used, whose account it made and when; and that
  /// person, once they and whoever made it have met in chat.
  public struct Code: Codable, Equatable, Sendable {
    public let code: String
    public let madeBy: String?
    public let copiedAt: Int64?
    public let usedBy: String?
    public let usedAt: Int64?
    public let friend: GitHubUser?
  }

  public let people: [Person]
  public let invites: [Invite]
  public let total: Int?
  public let codes: Codes?
}

/// A paired phone that was taken off its person's account.
public struct HelperRemovedPhone: Encodable, Equatable, Sendable {
  public let phoneID: UUID
  /// The grants that are over, as one of the person's own devices took it off since they were made; none when only the server says that it was
  /// removed, at this time.
  public let pairings: [UUID]
  public let removedAt: Int64?

  public init(phoneID: UUID, pairings: [UUID] = [], removedAt: Int64? = nil) {
    self.phoneID = phoneID
    self.pairings = pairings
    self.removedAt = removedAt
  }
}

/// A phone of a task host's account, which the host's backend gives a grant as a Mac gives one to a phone it paired.
public struct HelperAccountPhone: Encodable, Equatable, Sendable {
  public let phoneID: UUID
  public let phoneName: String
  public let phonePublicKey: Data

  public init(phoneID: UUID, phoneName: String, phonePublicKey: Data) {
    self.phoneID = phoneID
    self.phoneName = phoneName
    self.phonePublicKey = phonePublicKey
  }
}
