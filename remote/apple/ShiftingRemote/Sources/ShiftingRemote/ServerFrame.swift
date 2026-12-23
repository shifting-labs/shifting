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

/// One message between a device and its Shifting Remote server: a JSON text frame named by `type`. A device proves itself with a
/// signed hello before anything else. One the server doesn't know yet joins with a code, from the setup line or an admin's invite,
/// or asks to join its person's account and waits until one of that account's devices approves it. Envelopes carry what devices
/// seal for each other, which the server passes on without opening.
public enum ServerFrame: Equatable, Sendable {
  /// Server to device, first: sign this 32-byte nonce in a hello within 5 seconds.
  case challenge(nonce: Data)
  /// Device to server: a `ServerHello` signed with the device's pairing key.
  case hello(SignedPayload)
  /// A device the server doesn't know, instead of a hello: what a setup line's or an invite's code is for, without using it up.
  case check(code: String)
  /// Server to a checking device, before it closes: whose account the code makes, whether that's an admin's, and who invited them.
  case invitation(ServerInvitation)
  /// A device that joins with a code, which it uses up, as its account's first device, a Mac or a client: its name and the key that
  /// signed the hello.
  case join(code: String, name: String, kind: ServerAccount.Device.Kind, publicKey: Data, hello: SignedPayload)
  /// A person's next device, a Mac, a task host or a client: the email of the account it asks to join, its name and the key that
  /// signed the hello. It waits on the same connection until a device of that account approves it; `again` starts a new request where
  /// the last one was answered. Where anyone may sign up, a new request needs the code of a sign-in with that email.
  case ask(email: String, name: String, kind: ServerAccount.Device.Kind, publicKey: Data, hello: SignedPayload, again: Bool, code: String? = nil)
  /// Server to an asking device: its request waits until its expiry, or how it was answered.
  case request(Request)
  /// Device to server while its request waits and names the account's devices: they all leave the account, which goes on with this
  /// device alone. For someone who lost every device they had.
  case startOver
  /// Device to server: stop asking, or leave its account.
  case leave
  /// Mac to server: delete its person's account with everything kept about them. Every device of theirs is cut off.
  case deleteAccount
  /// Server to the Mac that asked, just before it closes: the account is gone.
  case accountDeleted
  /// Between a device asking to join an account and one of that account's devices, or between two devices of one account: a
  /// document the server passes on as it is. `deviceID` names the other side.
  case exchange(deviceID: UUID, document: Data)
  /// Server to each device of an account, on connecting and whenever it changes.
  case account(ServerAccount)
  /// Device to server: approve a device asking to join its account, with the `AccountEntry` that lets it in, or decline it; or
  /// remove one of its account's devices. An admin may remove anyone's.
  case decide(deviceID: UUID, choice: Choice, entry: SignedPayload?)
  /// Server to an admin's devices, on connecting and whenever it changes: everyone with an account here, the invites and the invite
  /// codes.
  case people(ServerPeople)
  /// An admin's device to server: invite someone, naming who they are on GitHub, or cancel their invite; say who someone with an
  /// account is on GitHub; make them an admin or a member; or remove them.
  case manage(action: Action, email: String, github: GitHubUser?)
  /// Server to the admin's device that invited someone, once: the invite's code; the server keeps only its hash.
  case invited(email: String, code: String, expiresAt: Int64)
  /// An admin's device to server, where a new account takes an invite code: make some, say it copied one, or delete one nobody has
  /// used.
  case inviteCodes(InviteCodes)
  /// Mac to server: its person is whom GitHub just named on the page this Mac opened. The page handed it the code, and only this Mac
  /// has the secret whose SHA-256 the page's address had.
  case connectGitHub(code: String, secret: String)
  /// Server to the Mac that asked: who its person is on GitHub now, or whom they can't be.
  case gitHubConnected(ServerGitHub)
  /// Server to device once its hello checks out: the server's run, the sealing-key notes of its own devices, where each of those
  /// devices is now, and whether its account is an admin's.
  case welcome(protocolVersion: Int, features: [String], run: UUID, keys: [SignedPayload], peers: [Presence], admin: Bool)
  /// Mac to server: a `ServerMember` note that lets one phone use the server.
  case member(SignedPayload)
  /// Mac to server: a phone it no longer lets in.
  case revoke(phoneID: UUID)
  /// Device to server, and server to the device's peers: a `SealingKey` note.
  case key(SignedPayload)
  case envelope(Envelope)
  /// Recipient to server: the envelope arrived.
  case received(id: UUID)
  /// Server to sender: it has the envelope.
  case taken(id: UUID)
  /// Server to sender: the recipient confirmed the envelope.
  case delivered(id: UUID)
  /// Server to device, once what waited for it has come: envelopes after this are live.
  case caughtUp
  /// Server to sender: what waits for the recipient is at its caps, so the server didn't take the envelope; the sender uses iCloud.
  case full(id: UUID)
  /// Mac to server, on the way to sleep, just before it closes its connection: its phones show it asleep rather than away.
  case asleep
  /// Server to device, whenever one of its peers connects, goes to sleep or goes away.
  case presence(Presence)
  /// Phone to server, after welcome and whenever iOS gives the phone a new one: how Apple reaches this phone's app.
  case pushToken(PushToken)
  /// Server to sender: Apple took the push for an alert envelope.
  case pushed(id: UUID)
  /// Server to sender: an alert envelope couldn't be pushed, so the sender uses iCloud.
  case pushFailed(id: UUID)
  /// Phone to server, when iOS gives a Live Activity a push token and whenever it changes: how Apple reaches that one activity.
  case activityToken(ActivityToken)
  /// Phone to server: the Live Activity ended, so its token goes.
  case activityEnded(activityID: UUID)
  /// Mac to server: a Live Activity's new state, which the server pushes to its phone through Apple.
  case activityUpdate(ActivityUpdate)
  /// A type from a newer server, skipped.
  case unknown(String)

  public static let protocolVersion = 1
  public static let maximumEnvelopeBytes = 4 * 1024 * 1024
  /// An exchange's document at most: an approval's steps and a phone's grant are a few hundred bytes.
  public static let maximumExchangeBytes = 16 * 1024

  /// What one device sealed for another; the server reads only this header. While it waits for its recipient, a newer envelope
  /// from the same sender with the same `collapse` key replaces it, as a Mac's status does.
  public struct Envelope: Codable, Equatable, Sendable {
    public let id: UUID
    public let from: UUID
    public let to: UUID
    public let expiresAt: Int64
    public let wake: Wake
    public let sealed: Data
    public let collapse: String?

    public init(id: UUID, from: UUID, to: UUID, expiresAt: Int64, wake: Wake, sealed: Data, collapse: String? = nil) {
      self.id = id
      self.from = from
      self.to = to
      self.expiresAt = expiresAt
      self.wake = wake
      self.sealed = sealed
      self.collapse = collapse
    }
  }

  /// Where a device is, and since when: connected, asleep since it said so on the way to sleep, or away since its connection
  /// closed or the server started.
  public struct Presence: Codable, Equatable, Sendable {
    public enum State: String, Codable, Sendable {
      case connected, asleep, away
    }

    public let deviceID: UUID
    public let state: State
    public let since: Int64

    public init(deviceID: UUID, state: State, since: Int64) {
      self.deviceID = deviceID
      self.state = state
      self.since = since
    }
  }

  public struct Request: Codable, Equatable, Sendable {
    public enum State: String, Codable, Sendable {
      case waiting, declined, expired, removed
    }

    public let state: State
    /// Only while waiting.
    public let expiresAt: Int64?
    /// While waiting, where this device may start the account over: the account's devices by name, any of which can let it in.
    public let devices: [String]?
    /// The device that turned it down.
    public let declinedBy: String?

    public init(state: State, expiresAt: Int64? = nil, devices: [String]? = nil, declinedBy: String? = nil) {
      self.state = state
      self.expiresAt = expiresAt
      self.devices = devices
      self.declinedBy = declinedBy
    }
  }

  public enum Choice: String, Codable, Sendable {
    case approve, decline, remove
  }

  public enum Action: String, Codable, Sendable {
    case invite, uninvite, github, admin, member, remove
  }

  /// `count` for making codes, and `code` for anything else.
  public struct InviteCodes: Codable, Equatable, Sendable {
    public enum Action: String, Codable, Sendable {
      case make, copied, delete
    }

    public let action: Action
    public let count: Int?
    public let code: String?

    public init(action: Action, count: Int? = nil, code: String? = nil) {
      self.action = action
      self.count = count
      self.code = code
    }
  }

  /// How Apple reaches a phone's app; the server keeps it a week, and again each time the phone sends it.
  public struct PushToken: Codable, Equatable, Sendable {
    /// A development build reaches Apple's development push service; an App Store build, the production one.
    public enum Environment: String, Codable, Sendable {
      case development, production
    }

    public let token: Data
    /// The app's bundle ID, which Apple calls the push topic.
    public let topic: String
    public let environment: Environment

    public init(token: Data, topic: String, environment: Environment) {
      self.token = token
      self.topic = topic
      self.environment = environment
    }
  }

  /// How Apple reaches one Live Activity, which the phone names with an ID of its own making; the server keeps it until the activity
  /// ends, at most 12 hours.
  public struct ActivityToken: Codable, Equatable, Sendable {
    public let activityID: UUID
    public let token: Data
    /// The app's bundle ID and `.push-type.liveactivity`.
    public let topic: String
    public let environment: PushToken.Environment

    public init(activityID: UUID, token: Data, topic: String, environment: PushToken.Environment) {
      self.activityID = activityID
      self.token = token
      self.topic = topic
      self.environment = environment
    }
  }

  /// An alert is pushed to the phone through Apple, open or closed, and not kept for later; anything else waits for its device.
  public enum Wake: String, Codable, Sendable {
    case none, alert
  }

  /// Why the server closed a connection; after any but `badFrame`, a device doesn't reconnect by itself.
  public enum CloseCode: Int, Sendable {
    case badFrame = 4400, badHello = 4401, notAdmitted = 4403, connectedElsewhere = 4409, suspended = 4423, updateNeeded = 4426, tooManyRequests = 4429
  }
}

extension ServerFrame: Codable {
  private enum Field: String, CodingKey {
    case type, nonce, signed, code, email, name, kind, publicKey, hello, again, features, run, keys, peers, admin, deviceID, document, choice, entry, action,
         github, phoneID, id, from, to, expiresAt, wake, sealed, activityID, secret
    case protocolVersion = "protocol"
  }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: Field.self)
    let type = try values.decode(String.self, forKey: .type)
    switch type {
    case "challenge": self = try .challenge(nonce: values.decode(Data.self, forKey: .nonce))
    case "hello": self = try .hello(values.decode(SignedPayload.self, forKey: .signed))
    case "check": self = try .check(code: values.decode(String.self, forKey: .code))
    case "invitation": self = try .invitation(ServerInvitation(from: decoder))
    case "join":
      self = try .join(code: values.decode(String.self, forKey: .code), name: values.decode(String.self, forKey: .name),
                       kind: values.decode(ServerAccount.Device.Kind.self, forKey: .kind), publicKey: values.decode(Data.self, forKey: .publicKey),
                       hello: values.decode(SignedPayload.self, forKey: .hello))
    case "ask":
      self = try .ask(email: values.decode(String.self, forKey: .email), name: values.decode(String.self, forKey: .name),
                      kind: values.decode(ServerAccount.Device.Kind.self, forKey: .kind), publicKey: values.decode(Data.self, forKey: .publicKey),
                      hello: values.decode(SignedPayload.self, forKey: .hello), again: values.decode(Bool.self, forKey: .again),
                      code: values.decodeIfPresent(String.self, forKey: .code))
    case "request": self = try .request(Request(from: decoder))
    case "startOver": self = .startOver
    case "leave": self = .leave
    case "deleteAccount": self = .deleteAccount
    case "accountDeleted": self = .accountDeleted
    case "exchange": self = try .exchange(deviceID: values.decode(UUID.self, forKey: .deviceID), document: values.decode(Data.self, forKey: .document))
    case "account": self = try .account(ServerAccount(from: decoder))
    case "decide":
      self = try .decide(deviceID: values.decode(UUID.self, forKey: .deviceID), choice: values.decode(Choice.self, forKey: .choice),
                         entry: values.decodeIfPresent(SignedPayload.self, forKey: .entry))
    case "people": self = try .people(ServerPeople(from: decoder))
    case "manage":
      self = try .manage(action: values.decode(Action.self, forKey: .action), email: values.decode(String.self, forKey: .email),
                         github: values.decodeIfPresent(GitHubUser.self, forKey: .github))
    case "invited":
      self = try .invited(email: values.decode(String.self, forKey: .email), code: values.decode(String.self, forKey: .code),
                          expiresAt: values.decode(Int64.self, forKey: .expiresAt))
    case "inviteCodes": self = try .inviteCodes(InviteCodes(from: decoder))
    case "connectGitHub": self = try .connectGitHub(code: values.decode(String.self, forKey: .code), secret: values.decode(String.self, forKey: .secret))
    case "gitHubConnected": self = try .gitHubConnected(ServerGitHub(from: decoder))
    case "welcome":
      self = try .welcome(protocolVersion: values.decode(Int.self, forKey: .protocolVersion), features: values.decode([String].self, forKey: .features),
                          run: values.decode(UUID.self, forKey: .run), keys: values.decode([SignedPayload].self, forKey: .keys),
                          peers: values.decode([Presence].self, forKey: .peers), admin: values.decode(Bool.self, forKey: .admin))
    case "member": self = try .member(values.decode(SignedPayload.self, forKey: .signed))
    case "revoke": self = try .revoke(phoneID: values.decode(UUID.self, forKey: .phoneID))
    case "key": self = try .key(values.decode(SignedPayload.self, forKey: .signed))
    case "envelope": self = try .envelope(Envelope(from: decoder))
    case "received": self = try .received(id: values.decode(UUID.self, forKey: .id))
    case "taken": self = try .taken(id: values.decode(UUID.self, forKey: .id))
    case "delivered": self = try .delivered(id: values.decode(UUID.self, forKey: .id))
    case "caughtUp": self = .caughtUp
    case "full": self = try .full(id: values.decode(UUID.self, forKey: .id))
    case "asleep": self = .asleep
    case "presence": self = try .presence(Presence(from: decoder))
    case "pushToken": self = try .pushToken(PushToken(from: decoder))
    case "pushed": self = try .pushed(id: values.decode(UUID.self, forKey: .id))
    case "pushFailed": self = try .pushFailed(id: values.decode(UUID.self, forKey: .id))
    case "activityToken": self = try .activityToken(ActivityToken(from: decoder))
    case "activityEnded": self = try .activityEnded(activityID: values.decode(UUID.self, forKey: .activityID))
    case "activityUpdate": self = try .activityUpdate(ActivityUpdate(from: decoder))
    default: self = .unknown(type)
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var values = encoder.container(keyedBy: Field.self)
    switch self {
    case let .challenge(nonce):
      try values.encode("challenge", forKey: .type)
      try values.encode(nonce, forKey: .nonce)
    case let .hello(signed):
      try values.encode("hello", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .check(code):
      try values.encode("check", forKey: .type)
      try values.encode(code, forKey: .code)
    case let .invitation(invitation):
      try values.encode("invitation", forKey: .type)
      try invitation.encode(to: encoder)
    case let .join(code, name, kind, publicKey, hello):
      try values.encode("join", forKey: .type)
      try values.encode(code, forKey: .code)
      try values.encode(name, forKey: .name)
      try values.encode(kind, forKey: .kind)
      try values.encode(publicKey, forKey: .publicKey)
      try values.encode(hello, forKey: .hello)
    case let .ask(email, name, kind, publicKey, hello, again, code):
      try values.encode("ask", forKey: .type)
      try values.encode(email, forKey: .email)
      try values.encode(name, forKey: .name)
      try values.encode(kind, forKey: .kind)
      try values.encode(publicKey, forKey: .publicKey)
      try values.encode(hello, forKey: .hello)
      try values.encode(again, forKey: .again)
      try values.encodeIfPresent(code, forKey: .code)
    case let .request(request):
      try values.encode("request", forKey: .type)
      try request.encode(to: encoder)
    case .startOver: try values.encode("startOver", forKey: .type)
    case .leave:
      try values.encode("leave", forKey: .type)
    case .deleteAccount: try values.encode("deleteAccount", forKey: .type)
    case .accountDeleted: try values.encode("accountDeleted", forKey: .type)
    case let .exchange(deviceID, document):
      try values.encode("exchange", forKey: .type)
      try values.encode(deviceID, forKey: .deviceID)
      try values.encode(document, forKey: .document)
    case let .account(account):
      try values.encode("account", forKey: .type)
      try account.encode(to: encoder)
    case let .decide(deviceID, choice, entry):
      try values.encode("decide", forKey: .type)
      try values.encode(deviceID, forKey: .deviceID)
      try values.encode(choice, forKey: .choice)
      try values.encodeIfPresent(entry, forKey: .entry)
    case let .people(people):
      try values.encode("people", forKey: .type)
      try people.encode(to: encoder)
    case let .manage(action, email, github):
      try values.encode("manage", forKey: .type)
      try values.encode(action, forKey: .action)
      try values.encode(email, forKey: .email)
      try values.encodeIfPresent(github, forKey: .github)
    case let .invited(email, code, expiresAt):
      try values.encode("invited", forKey: .type)
      try values.encode(email, forKey: .email)
      try values.encode(code, forKey: .code)
      try values.encode(expiresAt, forKey: .expiresAt)
    case let .inviteCodes(codes):
      try values.encode("inviteCodes", forKey: .type)
      try codes.encode(to: encoder)
    case let .connectGitHub(code, secret):
      try values.encode("connectGitHub", forKey: .type)
      try values.encode(code, forKey: .code)
      try values.encode(secret, forKey: .secret)
    case let .gitHubConnected(answer):
      try values.encode("gitHubConnected", forKey: .type)
      try answer.encode(to: encoder)
    case let .welcome(protocolVersion, features, run, keys, peers, admin):
      try values.encode("welcome", forKey: .type)
      try values.encode(protocolVersion, forKey: .protocolVersion)
      try values.encode(features, forKey: .features)
      try values.encode(run, forKey: .run)
      try values.encode(keys, forKey: .keys)
      try values.encode(peers, forKey: .peers)
      try values.encode(admin, forKey: .admin)
    case let .member(signed):
      try values.encode("member", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .revoke(phoneID):
      try values.encode("revoke", forKey: .type)
      try values.encode(phoneID, forKey: .phoneID)
    case let .key(signed):
      try values.encode("key", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .envelope(envelope):
      try values.encode("envelope", forKey: .type)
      try envelope.encode(to: encoder)
    case let .received(id): try Self.encode("received", id: id, into: &values)
    case let .taken(id): try Self.encode("taken", id: id, into: &values)
    case let .delivered(id): try Self.encode("delivered", id: id, into: &values)
    case .caughtUp: try values.encode("caughtUp", forKey: .type)
    case let .full(id): try Self.encode("full", id: id, into: &values)
    case .asleep: try values.encode("asleep", forKey: .type)
    case let .presence(presence):
      try values.encode("presence", forKey: .type)
      try presence.encode(to: encoder)
    case let .pushToken(token):
      try values.encode("pushToken", forKey: .type)
      try token.encode(to: encoder)
    case let .pushed(id): try Self.encode("pushed", id: id, into: &values)
    case let .pushFailed(id): try Self.encode("pushFailed", id: id, into: &values)
    case let .activityToken(token):
      try values.encode("activityToken", forKey: .type)
      try token.encode(to: encoder)
    case let .activityEnded(activityID):
      try values.encode("activityEnded", forKey: .type)
      try values.encode(activityID, forKey: .activityID)
    case let .activityUpdate(update):
      try values.encode("activityUpdate", forKey: .type)
      try update.encode(to: encoder)
    case let .unknown(type): try values.encode(type, forKey: .type)
    }
  }

  private static func encode(_ type: String, id: UUID, into values: inout KeyedEncodingContainer<Field>) throws {
    try values.encode(type, forKey: .type)
    try values.encode(id, forKey: .id)
  }
}
