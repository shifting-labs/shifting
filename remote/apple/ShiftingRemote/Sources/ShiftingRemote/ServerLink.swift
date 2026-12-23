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
// swiftformat:options --ifdef no-indent
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
import ShiftingSync

/// A device's way to its Shifting Remote server: one WebSocket, opened again with backoff when it drops, that proves the device with
/// a signed hello and carries sealed link frames to and from the devices it trusts. Requests and reads that arrive wait in a
/// `LinkInbox`, as the Wi-Fi link's do, until the Mac's turn takes them. All state lives on `queue`.
public final class ServerLink: @unchecked Sendable {
  public enum State: Equatable, Sendable {
    case stopped
    /// Opening a connection; after one failed, when the next try starts.
    case connecting(nextTry: Date?)
    /// Asked to join a person's account: none of its devices has answered yet.
    case waiting(expiresAt: Int64)
    case connected(admin: Bool)
    /// The request was declined, went unanswered for 24 hours, or this device was removed: final until it asks again.
    case answered(ServerFrame.Request.State)
    /// The server's key isn't the one its address names: final.
    case wrongKey
    /// The server closed with a code that means trying again won't help, as 4403 for a device it doesn't let in.
    case refused(Int)

    var isFinal: Bool {
      switch self {
      case .answered, .wrongKey, .refused: true
      default: false
      }
    }
  }

  /// A device this one may exchange envelopes with: the other side of an active grant, with its name and pairing key.
  public struct Peer: Equatable, Sendable {
    public let id: UUID
    public let name: String
    public let publicKey: Data
    public let grants: Set<UUID>
    public let expiresAt: Int64

    public init(id: UUID, name: String, publicKey: Data, grants: Set<UUID>, expiresAt: Int64) {
      self.id = id
      self.name = name
      self.publicKey = publicKey
      self.grants = grants
      self.expiresAt = expiresAt
    }
  }

  /// How a device the server doesn't know yet gets in: with a setup line's, an invite's or a sign-in's code as its account's first
  /// device, or by asking to join a person's account as its next device, with a sign-in's code where anyone may sign up.
  public enum Join: Codable, Equatable, Sendable {
    case code(code: String, name: String)
    case ask(email: String, name: String, again: Bool, code: String? = nil)
  }

  /// The account's first device, which every entry in its list leads back to, as this device learned it where the server couldn't
  /// change it: itself, joining with a code, or from the device that approved it.
  public struct Root: Codable, Equatable, Sendable {
    public let id: UUID
    public let publicKey: Data

    public init(id: UUID, publicKey: Data) {
      self.id = id
      self.publicKey = publicKey
    }
  }

  /// Comparing six digits with one other device: its key, this device's nonce, the asker's commitment, the digits once both
  /// nonces are in, and whether the asker's person said they match.
  public struct Comparing: Codable, Equatable, Sendable {
    let other: UUID
    let otherKey: Data
    let otherName: String
    let nonce: Data
    var startedAt = Date.now
    var commitment: Data?
    var digits: String?
    var confirmed = false
  }

  /// Bad hello, not let in, connected elsewhere, suspended, update needed, asked too often.
  public static let finalCodes: Set<Int> = [4401, 4403, 4409, 4423, 4426, 4429]
  /// How many comparisons this device takes part in within a day, asking to join or in: each is one more guess for a server in the
  /// middle, which can break one off once it knows the digits.
  private static let mostComparisons = 30

  public let host: String
  /// This device's name, as a device asking to join hears it when this one starts comparing digits.
  private let name: String
  /// What this computer joins as: a Mac, a task host or a client.
  private let kind: ServerAccount.Device.Kind
  /// Where to connect, when not at the host's own address: a task host reaches its server inside Docker's network, while its
  /// hello still names the host.
  private let endpoint: URL?
  private let identity: DeviceIdentity
  /// A Mac lets its phones in with member notes; a phone only says hello.
  private let isMac: Bool
  private let socketFor: @Sendable (URL, String?) -> any ServerSocket
  private let pingInterval: TimeInterval
  private let onInput: @Sendable () -> Void
  private let onState: @Sendable (State) -> Void
  private let onMessage: @Sendable (UUID, LinkMessage) -> Void
  private let onReach: @Sendable (Set<UUID>) -> Void
  private let onPresence: @Sendable ([UUID: ServerFrame.Presence]) -> Void
  private let onCaughtUp: @Sendable (Bool) -> Void
  /// On a Mac: every phone's alert kinds as they were signed, after each change, for keeping across restarts.
  private let onAlertKinds: @Sendable ([SignedPayload]) -> Void
  /// On a Mac: every Live Activity following its tasks as its phone signed it, after each change, for keeping across restarts.
  private let onFollows: @Sendable ([SignedPayload]) -> Void
  /// On a phone: a task host of its account handed it a grant, which it checks against the account's list.
  private let onGrant: @Sendable (UUID, SignedPayload) -> Void
  private let queue = DispatchQueue(label: "io.github.shifting-labs.shifting.remote.server")
  private var join: Join?
  /// The server's key hash in hex: the address's fingerprint at first, the whole hash once the server answered on it.
  private var pin: String?
  private var root: Root?
  /// What the server says of this device's account, and of everyone for an admin's device, while connected.
  private var account: ServerAccount?
  private var people: ServerPeople?
  /// How this device's request to join stands, as the server said last.
  private var request: ServerFrame.Request?
  /// The invite this device made last, whose code only this answer held.
  private var invited: (email: String, code: String, expiresAt: Int64)?
  /// While asking to join: the comparisons the account's devices started, one with each, kept when the connection breaks and over
  /// a restart. While in: the comparisons this device started, by the device asking.
  private var asked: [Comparing] = []
  private var comparing: [UUID: Comparing] = [:]
  private var comparedAt: [Date] = []
  private var sealing: [SealingKeyPair]
  private var socket: (any ServerSocket)?
  /// Callbacks from a socket that was replaced are ignored.
  private var generation = 0
  private var state = State.stopped
  private var attempts = 0
  private var ping: DispatchSourceTimer?
  /// Nothing came from the server since the last ping.
  private var silent = false
  private var peers: [UUID: Peer] = [:]
  /// Whom to trust was said; until then a computer takes nobody's note back.
  private var knowsPeers = false
  private var notes: [UUID: SignedPayload] = [:]
  private var peerKeys: [UUID: P256.KeyAgreement.PublicKey] = [:]
  private var membersSentAt: [UUID: Date] = [:]
  /// Phones this connection revoked, and phones it let back in after the removal at that time, so each is said once.
  private var revoked: Set<UUID> = []
  private var readmitted: [UUID: Int64] = [:]
  private var inbox = LinkInbox()
  /// Envelopes sent and not yet delivered, oldest first. They outlast a connection, so after a new run, whose server lost what
  /// waited, they go again.
  private var kept: [ServerFrame.Envelope] = []
  /// Who waits to hear whether the server took an envelope.
  private var outcomes: [UUID: @Sendable (Bool) -> Void] = [:]
  /// The outcome that waits to hear the person's account is gone, or started over.
  private var changing: UUID?
  /// The same for who this Mac's person is on GitHub, with the server's answer.
  private var naming: UUID?
  private var named: ServerGitHub?
  /// Where each peer is, as the server says while this device is connected to it.
  private var presence: [UUID: ServerFrame.Presence] = [:]
  private var reachable: Set<UUID> = []
  private var published: [UUID: ServerFrame.Presence] = [:]
  /// The server's run this device last connected in; a new one means the server restarted and lost what waited.
  private var run: UUID?
  private var lostRun = false
  private var pushToken: ServerFrame.PushToken?
  /// On a Mac: the alert kinds each phone last said it wants pushed, and as it signed them.
  private var alertKinds: [UUID: (kinds: AlertKinds, signed: SignedPayload)] = [:]
  /// On a phone: how Apple reaches each of its Live Activities, given to the server at each welcome while the activity lasts.
  private var activityTokens: [UUID: ServerFrame.ActivityToken] = [:]
  /// On a phone: activities that ended while it wasn't connected, which the server hears at the next welcome.
  private var endedActivities: Set<UUID> = []
  /// On a Mac: the Live Activities its phones started for its tasks, by activity, and as each phone signed it.
  private var follows: [UUID: (follow: ActivityFollow, signed: SignedPayload)] = [:]
  /// On a computer: the account's other computers, Macs and task hosts, as its checked list says. They may send it backend calls
  /// and their answers, and nothing else this way.
  private var computers: [UUID: AccountList.Member] = [:]
  /// Pieces of backend calls that arrived, checked, until the host part takes them; and pieces of answers, until the computer that
  /// called takes them. Each in the order it came.
  private var calls: [BackendCall] = []
  private var callBytes = 0
  private var answers: [BackendAnswer] = []
  private var answerBytes = 0
  /// Each call's pieces on their way, by call, until the server says the other computer took them.
  private var flows: [UUID: Flow] = [:]
  /// Which call each piece on its way belongs to, by envelope.
  private var flowOf: [UUID: UUID] = [:]
  /// Pieces of calls, on a task host, or of their answers, on the computer that called, are waiting to be taken.
  private let onCalls: @Sendable () -> Void
  /// The hello asks for chat, which this device then hears.
  private var chat: Bool
  /// Chat frames as the server wrote them, one a line, until the window takes them, and what they follow on from: each welcome, and
  /// each time too many waited, starts a new run, after which the window asks the server for what it missed.
  private var chatLines = Data()
  private var chatRun: UUID?
  /// The server speaks chat, as its welcome said.
  private var chatSpoken = false
  /// Chat frames wait to be taken, or chat connected or dropped.
  private let onChat: @Sendable () -> Void

  /// One call's side of the server's mailbox: its pieces not delivered yet, and the pieces waiting for room behind them.
  private struct Flow {
    var undelivered: [UUID: Int] = [:]
    var waiting: [(id: UUID, message: LinkMessage, to: UUID, sent: CheckedContinuation<Bool, Never>)] = []
    var failed = false
  }

  /// What a call's undelivered pieces may hold in the server's mailbox: a big call or a long answer fills neither side's box,
  /// which the server keeps at 32 MB for everything waiting for a device.
  public static let callWindow = 2 * 1024 * 1024
  /// What waits to be taken, calls or answers; past this a piece is dropped, and whoever takes the rest fails its call at the gap.
  static let mostCallBytes = 16 * 1024 * 1024
  /// What of chat waits to be taken, as with no window open; past this it's dropped for a new run.
  static let mostChatBytes = 16 * 1024 * 1024
  /// How long a piece may wait for the other computer: a call is answered now or not at all.
  static let pieceLifetime: Int64 = 60000
  /// How long a piece may wait for room: a computer that takes nothing for this long is gone, and a task host's part can't hold its
  /// helper's request open for longer than its helper's answers may take.
  static let roomWait: TimeInterval = 20

  public init(host: String, name: String = "", kind: ServerAccount.Device.Kind = .mac, endpoint: URL? = nil, identity: DeviceIdentity, isMac: Bool, sealing: [SealingKeyPair], join: Join? = nil,
              asked: [Comparing] = [], pin: String? = nil, root: Root? = nil, chat: Bool = false, pingInterval: TimeInterval = 25,
              socket: @escaping @Sendable (URL, String?) -> any ServerSocket = { WebSocketTaskSocket(url: $0, pin: $1) },
              onInput: @escaping @Sendable () -> Void = {}, onState: @escaping @Sendable (State) -> Void = { _ in },
              onMessage: @escaping @Sendable (UUID, LinkMessage) -> Void = { _, _ in }, onReach: @escaping @Sendable (Set<UUID>) -> Void = { _ in },
              onPresence: @escaping @Sendable ([UUID: ServerFrame.Presence]) -> Void = { _ in },
              onCaughtUp: @escaping @Sendable (_ lost: Bool) -> Void = { _ in },
              onAlertKinds: @escaping @Sendable ([SignedPayload]) -> Void = { _ in },
              onFollows: @escaping @Sendable ([SignedPayload]) -> Void = { _ in },
              onGrant: @escaping @Sendable (UUID, SignedPayload) -> Void = { _, _ in },
              onCalls: @escaping @Sendable () -> Void = {}, onChat: @escaping @Sendable () -> Void = {})
  {
    self.host = host
    self.name = name
    self.kind = kind
    self.endpoint = endpoint
    self.identity = identity
    self.isMac = isMac
    self.sealing = sealing
    self.join = join
    self.asked = asked
    self.pin = pin
    self.root = root
    self.chat = chat
    self.pingInterval = pingInterval
    socketFor = socket
    self.onInput = onInput
    self.onState = onState
    self.onMessage = onMessage
    self.onReach = onReach
    self.onPresence = onPresence
    self.onCaughtUp = onCaughtUp
    self.onAlertKinds = onAlertKinds
    self.onFollows = onFollows
    self.onGrant = onGrant
    self.onCalls = onCalls
    self.onChat = onChat
  }

  public func start() {
    queue.async { [self] in
      guard !state.isFinal else { return }
      connect()
    }
  }

  public func stop() {
    queue.async { [self] in
      drop()
      set(.stopped)
    }
  }

  public var currentState: State {
    queue.sync { state }
  }

  /// The join still under way, so a restart goes on with it: nil once welcomed.
  public var currentJoin: Join? {
    queue.sync { join }
  }

  /// While asking to join: the comparisons as they stand, so a restart shows the digits the account's devices still show.
  public var currentAsked: [Comparing] {
    queue.sync { asked }
  }

  public var currentPin: String? {
    queue.sync { pin }
  }

  /// Peers reachable through the server now.
  public var currentReach: Set<UUID> {
    queue.sync { reachable }
  }

  /// The devices this one may exchange envelopes with, reachable now or not.
  public var currentPeers: Set<UUID> {
    queue.sync { Set(peers.keys) }
  }

  /// On a Mac: the alert kinds a phone last said it wants pushed; nil until it says, as after this Mac restarts.
  public func wantedKinds(of phone: UUID) -> Set<PhoneAlerts.Kind>? {
    queue.sync { alertKinds[phone].map { Set($0.kinds.kinds) } }
  }

  /// On a Mac, after `trust`: the alert kinds phones said before it restarted, as it kept them. Each checks out against its
  /// phone's key again, and one from a phone no longer trusted is dropped.
  public func restore(alertKinds signed: [SignedPayload]) {
    queue.async { [self] in
      for kinds in signed {
        _ = take(alertKinds: kinds, from: nil)
      }
    }
  }

  /// On a Mac: the Live Activities its trusted phones started for its tasks, while each lasts.
  public var currentFollows: [ActivityFollow] {
    queue.sync {
      let now = Self.milliseconds()
      return follows.values.map(\.follow).filter { $0.expiresAt > now && peers[$0.phoneID] != nil }
    }
  }

  /// On a Mac, after `trust`: the Live Activities phones started before it restarted, as it kept them. Each checks out against its
  /// phone's key again; one from a phone no longer trusted, or past its time, is dropped.
  public func restore(follows signed: [SignedPayload]) {
    queue.async { [self] in
      for follow in signed {
        _ = take(follow: follow, from: nil)
      }
    }
  }

  /// Where each trusted peer is, as the server says; empty while this device isn't connected.
  public var currentPresence: [UUID: ServerFrame.Presence] {
    queue.sync { published }
  }

  /// This device's account as the server tells it, while connected.
  public var currentAccount: ServerAccount? {
    queue.sync { account }
  }

  /// Everyone on the server, on an admin's device while it's connected.
  public var currentPeople: ServerPeople? {
    queue.sync { people }
  }

  /// The invite this device made last, with its code.
  public var currentInvited: (email: String, code: String, expiresAt: Int64)? {
    queue.sync { invited }
  }

  /// How this device's request to join stands: the devices that can let it in, or the one that turned it down.
  public var currentRequest: ServerFrame.Request? {
    queue.sync { request }
  }

  /// The account's first device, once this device knows it.
  public var currentRoot: Root? {
    queue.sync { root }
  }

  /// On a phone: the account's first device, as its Mac's signed address names it.
  public func update(root known: Root) {
    queue.async { [self] in
      guard root != known else { return }
      learn(known)
    }
  }

  /// While asking to join: the account's devices comparing with this one, each with the six digits both show, and whether this
  /// device's person said they match.
  public var comparisons: [HelperServerStatus.Comparison] {
    queue.sync { asked.compactMap { one in one.digits.map { .init(name: one.otherName, digits: $0, confirmed: one.confirmed) } } }
  }

  /// This device's ID on the server.
  public var deviceID: UUID {
    identity.id
  }

  /// The six digits this device compared with a device asking to join its account, once both nonces are in, and whether the asking
  /// device's person said they match.
  public func compared(_ asking: UUID) -> (digits: String, confirmed: Bool)? {
    queue.sync { comparing[asking].flatMap { compared in compared.digits.map { ($0, compared.confirmed) } } }
  }

  /// While asking to join: this device's person says the digits it shows match another device's. Only then does it trust what that
  /// device tells it, and may that device approve it. False unless it shows these digits for one device.
  public func confirm(digits: String) -> Bool {
    queue.sync {
      let same = asked.indices.filter { asked[$0].digits == digits }
      guard case .waiting = state, same.count == 1, let index = same.first else { return false }
      if !asked[index].confirmed {
        asked[index].confirmed = true
        write(.confirmed, to: asked[index].other)
        onState(state)
      }
      return true
    }
  }

  /// What a setup line's or an invite's code is for, asked on a connection of its own that closes after the answer, without using
  /// the code up: nil when the server turns the code away. Throws when no answer came within `within`.
  public static func check(code: String, host: String, endpoint: URL? = nil, pin: String?, within: TimeInterval = 10,
                           socket: @escaping @Sendable (URL, String?) -> any ServerSocket = { WebSocketTaskSocket(url: $0, pin: $1) }) async throws
    -> ServerInvitation?
  {
    guard let url = endpoint ?? URL(string: (pin == nil && isLoopback(host) ? "ws://" : "wss://") + host + "/v1/connect"),
          let text = text(.check(code: code)) else { throw URLError(.badURL) }
    let opened = socket(url, pin)
    let answer = Answer()
    let unanswered = Result<ServerInvitation?, any Error>.failure(URLError(.cannotConnectToHost))
    let answered = await withCheckedContinuation { continuation in
      answer.set(continuation)
      @Sendable func next() {
        opened.receive { result in
          guard case let .success(received) = result else {
            // The server closes on a code it doesn't hold as on any device it won't let in.
            return answer.give(opened.closeCode == 4403 ? .success(nil) : unanswered)
          }
          switch try? JSONDecoder().decode(ServerFrame.self, from: Data(received.utf8)) {
          case .challenge?:
            opened.send(text) { error in
              if error != nil {
                answer.give(unanswered)
              }
            }
            next()
          case let .invitation(invitation)?: answer.give(.success(invitation))
          default: next()
          }
        }
      }
      next()
      DispatchQueue.global().asyncAfter(deadline: .now() + within) { answer.give(unanswered) }
    }
    opened.close()
    return try answered.get()
  }

  /// How a device names its key to a server's sign-in page: the SHA-256 of the key it joins with, in base64url.
  public static func signInKey(of publicKey: Data) -> String {
    Data(SHA256.hash(data: publicKey)).base64EncodedString()
      .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
  }

  /// One answer, given once, to whoever waits for it.
  private final class Answer: @unchecked Sendable {
    private let lock = NSLock()
    private var waiting: CheckedContinuation<Result<ServerInvitation?, any Error>, Never>?

    func set(_ continuation: CheckedContinuation<Result<ServerInvitation?, any Error>, Never>) {
      lock.withLock { waiting = continuation }
    }

    func give(_ answer: Result<ServerInvitation?, any Error>) {
      lock.withLock {
        waiting?.resume(returning: answer)
        waiting = nil
      }
    }
  }

  /// "Try now": connects at once instead of waiting for the next try, or again after the server turned this device away.
  public func retryNow() {
    queue.async { [self] in
      switch state {
      case .connecting(nextTry: .some), .refused: connect()
      default: break
      }
    }
  }

  /// Deletes this person's account on the server with everything it keeps about them, and stops; false, going on as before, when the
  /// server didn't say it's gone.
  public func deleteAccount(answerWithin: TimeInterval = 10) async -> Bool {
    await change(.deleteAccount, answerWithin: answerWithin) { [self] in isMac && isConnected }
  }

  /// Starts the account this device waits to join over with this device alone; false, waiting on as before, when the server didn't
  /// let it in.
  public func startOver(answerWithin: TimeInterval = 10) async -> Bool {
    await change(.startOver, answerWithin: answerWithin) { [self] in
      if case .waiting = state {
        request?.devices != nil
      } else {
        false
      }
    }
  }

  /// Says GitHub named this Mac's person, with the code its page handed over and the secret this Mac asked with: who they are there
  /// from now on, or whom they can't be. Nil when the server didn't answer.
  public func connectGitHub(code: String, secret: String, answerWithin: TimeInterval = 10) async -> ServerGitHub? {
    await withCheckedContinuation { continuation in
      queue.async { [self] in
        guard isMac, isConnected else { return continuation.resume(returning: nil) }
        let id = UUID()
        naming = id
        outcomes[id] = { [self] in continuation.resume(returning: $0 ? named : nil) }
        write(.connectGitHub(code: code, secret: secret))
        queue.asyncAfter(deadline: .now() + answerWithin) { [self] in
          outcomes.removeValue(forKey: id)?(false)
        }
      }
    }
  }

  private func change(_ frame: ServerFrame, answerWithin: TimeInterval, if allowed: @escaping @Sendable () -> Bool) async -> Bool {
    await withCheckedContinuation { continuation in
      queue.async { [self] in
        guard allowed() else { return continuation.resume(returning: false) }
        let id = UUID()
        changing = id
        outcomes[id] = { continuation.resume(returning: $0) }
        write(frame)
        queue.asyncAfter(deadline: .now() + answerWithin) { [self] in
          outcomes.removeValue(forKey: id)?(false)
        }
      }
    }
  }

  /// Stops asking, or leaves the server, which then forgets this Mac; then stops.
  public func leave() {
    queue.async { [self] in stop(saying: .leave, if: isJoined) }
  }

  /// The Mac is going to sleep: the server hears so, and shows its phones it's asleep rather than away, before the connection
  /// closes. `start` opens it again on wake; a final state stays.
  public func sleep() {
    queue.async { [self] in
      guard !state.isFinal else { return }
      stop(saying: .asleep, if: isConnected)
    }
  }

  /// Compares six digits with a device asking to join this device's account; false unless it's connected and the device is waiting.
  /// The server keeps nothing for a device that's away, so asked again without digits after `answerWithin`, it starts over.
  public func compare(_ asking: UUID, answerWithin: TimeInterval = 5) -> Bool {
    queue.sync {
      guard isConnected, let waiting = account?.waiting.first(where: { $0.deviceID == asking }),
            let publicKey = try? identity.publicIdentity.publicKey else { return false }
      if let started = comparing[asking], started.digits != nil || started.startedAt.timeIntervalSinceNow > -answerWithin {
        return true
      }
      guard mayCompare else { return false }
      comparing[asking] = Comparing(other: asking, otherKey: waiting.publicKey, otherName: waiting.name, nonce: ApprovalStep.nonce())
      write(.start(publicKey: publicKey, name: name), to: asking)
      return true
    }
  }

  /// Passes a document to another device of this account, through the server, which keeps none for later; false unless connected.
  public func exchange(_ document: Data, with deviceID: UUID) -> Bool {
    queue.sync {
      guard isConnected, document.count <= ServerFrame.maximumExchangeBytes else { return false }
      write(.exchange(deviceID: deviceID, document: document))
      return true
    }
  }

  /// Lets a device asking to join this device's account in, once their digits matched on both screens: it hears the account's first
  /// device, and the server gets the entry this device signs for it. False until the digits are in and the asking device's person
  /// said they match.
  public func approve(_ asking: UUID) -> Bool {
    queue.sync {
      guard isConnected, let root, let compared = comparing[asking], compared.digits != nil, compared.confirmed,
            let waiting = account?.waiting.first(where: { $0.deviceID == asking }), waiting.publicKey == compared.otherKey,
            let word = try? AccountRoot(rootID: root.id, publicKey: root.publicKey, deviceID: asking).signed(by: identity),
            let document = try? ApprovalStep.approved(word).document(),
            let entry = try? AccountEntry(rootID: root.id, deviceID: asking, name: waiting.name, publicKey: waiting.publicKey,
                                          approvedBy: identity.id, approvedAt: Self.milliseconds()).signed(by: identity) else { return false }
      // The word first, so it's there before the server welcomes the device.
      write(.exchange(deviceID: asking, document: document))
      write(.decide(deviceID: asking, choice: .approve, entry: entry))
      comparing[asking] = nil
      return true
    }
  }

  /// Turns down a device asking to join, or removes a device: one of this account's, or anyone's from an admin's device. False
  /// unless connected.
  public func decide(_ deviceID: UUID, _ choice: ServerFrame.Choice) -> Bool {
    queue.sync {
      guard isConnected, choice != .approve else { return false }
      write(.decide(deviceID: deviceID, choice: choice, entry: nil))
      comparing[deviceID] = nil
      return true
    }
  }

  /// An admin invites someone, naming who they are on GitHub, or cancels their invite; says who someone with an account is on
  /// GitHub; makes them an admin or a member; or removes them. False unless this is an admin's device and it's connected.
  public func manage(_ action: ServerFrame.Action, email: String, github: GitHubUser? = nil) -> Bool {
    queue.sync {
      guard state == .connected(admin: true) else { return false }
      write(.manage(action: action, email: email, github: github))
      return true
    }
  }

  /// An admin makes invite codes, says they copied one, or deletes one. False unless this is an admin's device and it's connected.
  public func change(_ codes: ServerFrame.InviteCodes) -> Bool {
    queue.sync {
      guard state == .connected(admin: true) else { return false }
      write(.inviteCodes(codes))
      return true
    }
  }

  /// The devices this one may exchange envelopes with now. A Mac's member notes follow: new phones get one, and phones that left
  /// are revoked.
  public func trust(_ current: [Peer]) {
    queue.async { [self] in
      peers = Dictionary(current.map { ($0.id, $0) }, uniquingKeysWith: { $1 })
      knowsPeers = true
      peerKeys = peerKeys.filter { peers[$0.key] != nil || computers[$0.key] != nil }
      for id in notes.keys {
        verifyNote(of: id)
      }
      sendMembers()
      updateReach()
    }
  }

  /// On a computer: the trusted phones someone took off the account, and when. The app ends its pairing with each, unless it paired
  /// that phone again since.
  public var removedPhones: [HelperRemovedPhone] {
    queue.sync { removedPeers() }
  }

  /// Lets a phone back in that was paired again after it was taken off the account: the server takes a new note for one only from a
  /// computer that revoked it first.
  public func readmit(_ phone: UUID) -> Bool {
    queue.sync {
      guard isConnected, let removal = removedPeers().first(where: { $0.phoneID == phone }) else { return false }
      readmitted[phone] = removal.removedAt
      write(.revoke(phoneID: phone))
      membersSentAt[phone] = nil
      sendMembers()
      return true
    }
  }

  /// This device's sealing keys after a weekly renewal; peers get the new one's note.
  public func update(sealing keys: [SealingKeyPair]) {
    queue.async { [self] in
      sealing = keys
      if isConnected {
        sendKey()
      }
    }
  }

  /// Chat on or off: the hello says it, so an open connection starts again.
  public func update(chat on: Bool) {
    queue.async { [self] in
      guard on != chat else { return }
      chat = on
      guard socket != nil else { return }
      drop()
      connect()
    }
  }

  /// The server has chat, whether this device asked for it or not, as its last welcome said.
  public var hasChat: Bool {
    queue.sync { chatSpoken }
  }

  /// Where chat stands, with at most `bytes` of what arrived; `more` says some still waits.
  public func drainChat(bytes budget: Int) -> (chat: HelperChat, more: Bool) {
    queue.sync {
      let taken = Data(chatLines.prefix(budget))
      chatLines = Data(chatLines.dropFirst(taken.count))
      let chatState: HelperChat.State = !chat ? .off : isConnected ? chatSpoken ? .connected : .unsupported
        : state == .refused(ServerFrame.CloseCode.suspended.rawValue) ? .suspended : .connecting
      return (HelperChat(state: chatState, run: chatRun, frames: taken), !chatLines.isEmpty)
    }
  }

  /// Sends one chat frame as the window wrote it; false while chat isn't connected, and for anything that isn't chat.
  public func send(chat text: String) -> Bool {
    queue.sync {
      guard chat, chatSpoken, isConnected, Self.isChat(text) else { return false }
      write(text)
      return true
    }
  }

  private static func isChat(_ text: String) -> Bool {
    (try? JSONDecoder().decode(ServerFrame.self, from: Data(text.utf8))) == .unknown("chat")
  }

  /// A chat frame waits as it came, for only the window reads it.
  private func keep(chat text: String) {
    guard chat else { return }
    if chatLines.count + text.utf8.count > Self.mostChatBytes {
      chatLines = Data()
      chatRun = UUID()
    }
    let first = chatLines.isEmpty
    // A line break in JSON stands between its parts, never inside a string.
    chatLines.append(Data((text.replacingOccurrences(of: "\n", with: " ") + "\n").utf8))
    if first {
      onChat()
    }
  }

  /// How Apple reaches this phone's app, given to the server at each welcome and again when it changes. Never set on a Mac.
  public func update(pushToken token: ServerFrame.PushToken?) {
    queue.async { [self] in
      guard token != pushToken else { return }
      pushToken = token
      if isConnected, let token {
        write(.pushToken(token))
      }
    }
  }

  /// On a phone: how Apple reaches one of its Live Activities, given to the server now if connected, and at each welcome until the
  /// activity ends.
  public func update(activityToken token: ServerFrame.ActivityToken) {
    queue.async { [self] in
      guard activityTokens[token.activityID] != token else { return }
      activityTokens[token.activityID] = token
      endedActivities.remove(token.activityID)
      if isConnected {
        write(.activityToken(token))
      }
    }
  }

  /// On a Mac: a Live Activity's new state, for the server to push through Apple; false when not connected, or when no trusted
  /// phone follows one of this Mac's tasks with that activity now. Not kept: the next update replaces a lost one.
  @discardableResult
  public func update(activity update: ActivityUpdate) -> Bool {
    queue.sync {
      let now = Self.milliseconds()
      guard isMac, isConnected, let follow = follows[update.activityID]?.follow, follow.phoneID == update.phoneID, follow.expiresAt > now,
            peers[follow.phoneID] != nil else { return false }
      write(.activityUpdate(update))
      return true
    }
  }

  /// On a phone: the Live Activity ended, so the server forgets its token, now or at the next welcome.
  public func endActivity(_ id: UUID) {
    queue.async { [self] in
      activityTokens[id] = nil
      if isConnected {
        write(.activityEnded(activityID: id))
      } else {
        endedActivities.insert(id)
      }
    }
  }

  /// Seals one link frame for a peer, which the server keeps until the peer is back if it isn't connected; false when there is no
  /// connection or no sealing key for it yet. `taken` hears whether the server took it.
  public func send(_ message: LinkMessage, to peer: UUID, taken: (@Sendable (Bool) -> Void)? = nil) -> Bool {
    queue.sync {
      guard isConnected, let key = peerKeys[peer], let payload = try? message.encoded() else { return false }
      let id = UUID()
      guard let sealed = try? Sealing.seal(payload, to: key, info: Sealing.envelopeInfo(from: identity.id, to: peer, id: id)) else { return false }
      let (lifetime, collapse) = Self.waiting(message)
      let envelope = ServerFrame.Envelope(id: id, from: identity.id, to: peer, expiresAt: Self.milliseconds() + lifetime, wake: .none, sealed: sealed,
                                          collapse: collapse)
      keep(envelope)
      write(.envelope(envelope))
      outcomes[id] = taken
      return true
    }
  }

  /// Pushes one alert to a phone through Apple, by the server, which doesn't keep it for later: true once Apple took it; false when
  /// there's no connection or key for the phone, Apple refused it, or no answer came within `answerWithin`.
  public func push(_ message: LinkMessage, to phone: UUID, expiresAt: Int64, answerWithin: TimeInterval = 3) async -> Bool {
    await withCheckedContinuation { continuation in
      queue.async { [self] in
        guard isConnected, let key = peerKeys[phone], let payload = try? message.encoded() else { return continuation.resume(returning: false) }
        let id = UUID()
        guard let sealed = try? Sealing.seal(payload, to: key, info: Sealing.envelopeInfo(from: identity.id, to: phone, id: id)) else {
          return continuation.resume(returning: false)
        }
        outcomes[id] = { continuation.resume(returning: $0) }
        write(.envelope(.init(id: id, from: identity.id, to: phone, expiresAt: expiresAt, wake: .alert, sealed: sealed)))
        queue.asyncAfter(deadline: .now() + answerWithin) { [self] in
          outcomes.removeValue(forKey: id)?(false)
        }
      }
    }
  }

  /// How long a frame may wait for its peer, and what a newer one replaces: requests, receipts and status wait up to a day, a phone
  /// that was away gets the newest status and the newest answer to each read only, reads and their answers go stale in ten
  /// minutes, and a watch outlives its two minutes nowhere.
  private static func waiting(_ message: LinkMessage) -> (lifetime: Int64, collapse: String?) {
    switch message {
    case .snapshot: (86_400_000, "status")
    case let .projection(signed): (600_000, (try? ReadProjection.decode(signed.payload)).map { "read:\($0.requestID.uuidString.lowercased())" })
    case .interest: (600_000, nil)
    case .watch, .unwatch: (120_000, nil)
    case .alertKinds: (86_400_000, "alertKinds")
    case let .activityFollow(signed):
      (ActivityFollow.maximumLifetime, (try? PairingCodec.decode(ActivityFollow.self, from: signed.payload)).map { "activity:\($0.activityID.uuidString.lowercased())" })
    default: (86_400_000, nil)
    }
  }

  private func keep(_ envelope: ServerFrame.Envelope) {
    let now = Self.milliseconds()
    kept.removeAll { $0.expiresAt <= now || envelope.collapse != nil && $0.collapse == envelope.collapse && $0.to == envelope.to }
    kept.append(envelope)
    // ponytail: past 500 the oldest go, which only a peer away for long with many changes reaches; iCloud has those too.
    if kept.count > 500 {
      kept.removeFirst(kept.count - 500)
    }
  }

  /// Requests and reads that arrived, oldest first, as many as one Mac turn takes.
  public func drain() -> (requests: [SignedPayload], interests: [SignedPayload], more: Bool) {
    queue.sync { inbox.drain() }
  }

  /// Watches and unwatches that arrived, oldest first.
  public func drainWatches() -> [LinkMessage] {
    queue.sync { inbox.drainWatches() }
  }

  /// The account's other computers this one may send backend calls or answers to, as its checked list says.
  public var currentComputers: Set<UUID> {
    queue.sync { Set(computers.keys) }
  }

  /// On a task host: pieces of backend calls that arrived, oldest first, while their bodies come to at most `bytes`, and always one
  /// when any waits; `more` says some still wait.
  public func drainCalls(bytes budget: Int) -> (calls: [BackendCall], more: Bool) {
    queue.sync {
      let taken = Self.prefix(calls.map { $0.body?.count ?? 0 }, within: budget)
      let drained = Array(calls.prefix(taken.count))
      calls.removeFirst(taken.count)
      callBytes -= taken.bytes
      return (drained, !calls.isEmpty)
    }
  }

  /// On the computer that called: pieces of answers that arrived, as `drainCalls` takes calls.
  public func drainAnswers(bytes budget: Int) -> (answers: [BackendAnswer], more: Bool) {
    queue.sync {
      let taken = Self.prefix(answers.map { $0.body?.count ?? 0 }, within: budget)
      let drained = Array(answers.prefix(taken.count))
      answers.removeFirst(taken.count)
      answerBytes -= taken.bytes
      return (drained, !answers.isEmpty)
    }
  }

  /// The account's other computers connected to the server now.
  public var currentOnline: Set<UUID> {
    queue.sync { Set(computers.keys.filter { presence[$0]?.state == .connected }) }
  }

  /// How many of the first pieces fit `budget` bytes of body, always one when any waits, and their bytes.
  private static func prefix(_ sizes: [Int], within budget: Int) -> (count: Int, bytes: Int) {
    var count = 0
    var bytes = 0
    for size in sizes {
      if count > 0, bytes + size > budget {
        break
      }
      count += 1
      bytes += size
    }
    return (count, bytes)
  }

  /// Sends one piece of a backend call to another computer of the account, signed as this one's.
  public func send(call piece: BackendCall) async -> Bool {
    guard piece.from == identity.id, let signed = try? piece.signed(by: identity) else { return false }
    return await send(.call(signed), to: piece.to, flow: piece.callID)
  }

  /// Sends one piece of this computer's backend answer to the computer that called.
  public func send(answer piece: BackendAnswer) async -> Bool {
    guard piece.from == identity.id, let signed = try? piece.signed(by: identity) else { return false }
    return await send(.answer(signed), to: piece.to, flow: piece.callID)
  }

  /// Sends a piece once its call's earlier pieces leave room in the server's mailbox: true once it went; false when not connected,
  /// when the other computer isn't in the account or its key isn't known, or when the call failed meanwhile, as when the connection
  /// dropped or the server's mailbox for the other computer was full. Never kept for a restart: the call is over then.
  private func send(_ message: LinkMessage, to computer: UUID, flow: UUID) async -> Bool {
    await withCheckedContinuation { sent in
      queue.async { [self] in
        guard let current = flows[flow] else {
          return sent.resume(returning: put(message, to: computer, flow: flow))
        }
        if current.failed {
          sent.resume(returning: false)
        } else if current.undelivered.values.reduce(0, +) >= Self.callWindow || !current.waiting.isEmpty {
          let waiter = UUID()
          flows[flow]?.waiting.append((waiter, message, computer, sent))
          queue.asyncAfter(deadline: .now() + Self.roomWait) { [self] in
            if flows[flow]?.waiting.contains(where: { $0.id == waiter }) == true {
              fail(flow)
            }
          }
        } else {
          sent.resume(returning: put(message, to: computer, flow: flow))
        }
      }
    }
  }

  private func put(_ message: LinkMessage, to computer: UUID, flow: UUID) -> Bool {
    guard isConnected, isMac, computers[computer] != nil, let key = peerKeys[computer], let payload = try? message.encoded() else { return false }
    let id = UUID()
    guard let sealed = try? Sealing.seal(payload, to: key, info: Sealing.envelopeInfo(from: identity.id, to: computer, id: id)) else { return false }
    write(.envelope(.init(id: id, from: identity.id, to: computer, expiresAt: Self.milliseconds() + Self.pieceLifetime, wake: .none, sealed: sealed)))
    flows[flow, default: Flow()].undelivered[id] = sealed.count
    flowOf[id] = flow
    return true
  }

  /// A piece reached the other computer, which makes room for its call's next ones, or the server couldn't keep it, which fails
  /// the call.
  private func settle(_ id: UUID, delivered: Bool) {
    guard let flow = flowOf.removeValue(forKey: id), flows[flow] != nil else { return }
    flows[flow]?.undelivered[id] = nil
    if !delivered {
      fail(flow)
    }
    while var current = flows[flow], !current.failed, current.undelivered.values.reduce(0, +) < Self.callWindow, !current.waiting.isEmpty {
      let next = current.waiting.removeFirst()
      flows[flow] = current
      next.sent.resume(returning: put(next.message, to: next.to, flow: flow))
    }
    if let current = flows[flow], current.undelivered.isEmpty, current.waiting.isEmpty, !current.failed {
      flows[flow] = nil
    }
  }

  /// A failed call stays failed until the connection drops, so no later piece of it goes, and what waits for room hears so now.
  private func fail(_ flow: UUID) {
    guard var current = flows[flow] else { return }
    let waiting = current.waiting
    current.failed = true
    current.waiting = []
    flows[flow] = current
    waiting.forEach { $0.sent.resume(returning: false) }
  }

  /// What an envelope's sealing is bound to, so the server can't redirect one or pass it off as another.
  private func connect() {
    // A private address's own TLS is checked against its pin, even on this Mac.
    guard socket == nil, let url = endpoint ?? URL(string: (pin == nil && Self.isLoopback(host) ? "ws://" : "wss://") + host + "/v1/connect") else { return }
    generation += 1
    let current = generation
    socket = socketFor(url, pin)
    set(.connecting(nextTry: nil))
    receive(current)
  }

  private func receive(_ current: Int) {
    socket?.receive { [weak self] result in
      guard let self else { return }
      queue.async { self.received(result, current) }
    }
  }

  private func received(_ result: Result<String, any Error>, _ current: Int) {
    guard current == generation, let socket else { return }
    switch result {
    case let .success(text):
      silent = false
      // The key matched the fingerprint, so the whole hash is pinned from now on.
      if let pin, let seen = socket.serverKey, seen.count > pin.count, seen.hasPrefix(pin) {
        self.pin = seen
      }
      if let frame = try? JSONDecoder().decode(ServerFrame.self, from: Data(text.utf8)) {
        if frame == .unknown("chat") {
          keep(chat: text)
        } else {
          handle(frame)
        }
      }
      receive(current)
    case .failure:
      let code = socket.closeCode
      let seen = socket.serverKey
      drop()
      if case .answered = state {
        return
      }
      if let pin, let seen, !seen.hasPrefix(pin) {
        set(.wrongKey)
      } else if let code, Self.finalCodes.contains(code), isMac || code != ServerFrame.CloseCode.notAdmitted.rawValue {
        // A phone the server doesn't let in yet tries again: its Mac's note may come after it, as when the server restarted.
        set(.refused(code))
      } else {
        retry()
      }
    }
  }

  private func handle(_ frame: ServerFrame) {
    switch frame {
    case let .challenge(nonce):
      guard let hello = try? ServerHello(server: host, deviceID: identity.id, nonce: nonce, features: chat ? ["chat"] : []).signed(by: identity),
            let publicKey = try? identity.publicIdentity.publicKey else { return }
      switch join {
      case let .code(code, name): write(.join(code: code, name: name, kind: kind, publicKey: publicKey, hello: hello))
      case let .ask(email, name, again, code):
        write(.ask(email: email, name: name, kind: kind, publicKey: publicKey, hello: hello, again: again, code: code))
        // Only the first ask may start a new request; asking again after a drop waits on the same one.
        join = .ask(email: email, name: name, again: false, code: code)
      case nil: write(.hello(hello))
      }
    // A late answer finds nobody waiting: this device isn't let in any more, as the person's others aren't.
    case .accountDeleted:
      let told = changing.flatMap { outcomes.removeValue(forKey: $0) }
      drop()
      set(told == nil ? .refused(ServerFrame.CloseCode.notAdmitted.rawValue) : .stopped)
      told?(true)
    case let .gitHubConnected(answer):
      named = answer
      naming.flatMap { outcomes.removeValue(forKey: $0) }?(true)
    case let .request(request):
      self.request = request
      if request.state != .waiting {
        set(.answered(request.state))
      } else if let expiresAt = request.expiresAt {
        set(.waiting(expiresAt: expiresAt))
        // Said as the connection broke, it may not have come through.
        asked.filter(\.confirmed).forEach { write(.confirmed, to: $0.other) }
      }
    case let .exchange(from, document):
      if let step = ApprovalStep.read(document) {
        take(step, from: from)
      } else if !isMac, let handed = HostGrant.read(document) {
        onGrant(from, handed.grant)
      }
    case let .account(current):
      // Whoever knows a phone could write a note for it, and so take it into an account of theirs: only one by a computer it trusts
      // counts. The server has the right one once that computer connects, so the phone tries again, as seldom as it ever does.
      guard isMac || current.entries.contains(where: letsIn) else {
        drop()
        attempts = 6
        retry()
        return
      }
      account = current
      // The account's first device, as it joined with a code or started the account over, trusts itself.
      if current.rootID == identity.id, root?.id != identity.id, let publicKey = try? identity.publicIdentity.publicKey {
        root = Root(id: identity.id, publicKey: publicKey)
      }
      // A comparison with a device no longer waiting ends.
      comparing = comparing.filter { pair in current.waiting.contains { $0.deviceID == pair.key } }
      countComputers()
      sendMembers()
      if !removedPeers().isEmpty {
        onInput()
      }
      onState(state)
    case let .people(current):
      people = current
      onState(state)
    case let .invited(email, code, expiresAt):
      invited = (email, code, expiresAt)
      onState(state)
    case let .welcome(_, features, run, keys, peers, admin):
      lostRun = self.run.map { $0 != run } ?? false
      self.run = run
      join = nil
      asked = []
      attempts = 0
      presence = Dictionary(peers.map { ($0.deviceID, $0) }, uniquingKeysWith: { $1 })
      chatSpoken = features.contains("chat")
      chatLines = Data()
      chatRun = UUID()
      set(.connected(admin: admin))
      changing.flatMap { outcomes.removeValue(forKey: $0) }?(true)
      keys.forEach(take(note:))
      membersSentAt.removeAll()
      revoked.removeAll()
      readmitted.removeAll()
      sendKey()
      sendMembers()
      pushToken.map { write(.pushToken($0)) }
      activityTokens.values.forEach { write(.activityToken($0)) }
      endedActivities.forEach { write(.activityEnded(activityID: $0)) }
      endedActivities.removeAll()
      startPing()
    case let .key(signed):
      take(note: signed)
    case let .envelope(envelope):
      open(envelope)
    case let .presence(current):
      presence[current.deviceID] = current
      updateReach()
    // What waited has come; after a restart nothing did: what this device sent goes again, and the app starts over from iCloud.
    case .caughtUp:
      if lostRun {
        let now = Self.milliseconds()
        kept.removeAll { $0.expiresAt <= now }
        kept.forEach { write(.envelope($0)) }
      }
      onCaughtUp(lostRun)
      lostRun = false
    case let .taken(id):
      outcomes.removeValue(forKey: id)?(true)
    // The sender uses iCloud.
    case let .full(id):
      kept.removeAll { $0.id == id }
      outcomes.removeValue(forKey: id)?(false)
      settle(id, delivered: false)
    case let .delivered(id):
      kept.removeAll { $0.id == id }
      settle(id, delivered: true)
    case let .pushed(id):
      outcomes.removeValue(forKey: id)?(true)
    case let .pushFailed(id):
      outcomes.removeValue(forKey: id)?(false)
    default:
      break
    }
  }

  /// One step of comparing digits: as the device asking, with the device of the account that started; as a device of the account,
  /// with a device it started comparing with.
  private func take(_ step: ApprovalStep, from other: UUID) {
    guard let publicKey = try? identity.publicIdentity.publicKey else { return }
    switch step {
    case let .start(otherKey, otherName):
      // Each of the account's devices has its own, and may start it over; the new digits then have to be said to match again.
      guard case .waiting = state, mayCompare else { return }
      comparedAt.append(.now)
      let started = Comparing(other: other, otherKey: otherKey, otherName: otherName, nonce: ApprovalStep.nonce())
      if let index = asked.firstIndex(where: { $0.other == other }) {
        asked[index] = started
      } else {
        asked.append(started)
      }
      write(.commit(ApprovalStep.commitment(askerNonce: started.nonce, askerKey: publicKey, approverKey: otherKey)), to: other)
      onState(state)
    case let .commit(commitment):
      guard var started = comparing[other], started.commitment == nil, isConnected, mayCompare else { return }
      comparedAt.append(.now)
      started.commitment = commitment
      comparing[other] = started
      write(.nonce(started.nonce), to: other)
    case let .nonce(approverNonce):
      guard case .waiting = state, let index = asked.firstIndex(where: { $0.other == other }), asked[index].digits == nil else { return }
      let started = asked[index]
      asked[index].digits = ApprovalStep.digits(approverNonce: approverNonce, askerNonce: started.nonce, approverKey: started.otherKey, askerKey: publicKey)
      write(.reveal(started.nonce), to: other)
      onState(state)
    case let .reveal(askerNonce):
      // The asker's nonce must be the one it committed to before it heard this device's.
      guard var started = comparing[other], let commitment = started.commitment, started.digits == nil,
            ApprovalStep.commitment(askerNonce: askerNonce, askerKey: started.otherKey, approverKey: publicKey) == commitment else { return }
      started.digits = ApprovalStep.digits(approverNonce: started.nonce, askerNonce: askerNonce, approverKey: publicKey, askerKey: started.otherKey)
      comparing[other] = started
      onState(state)
    case .confirmed:
      guard var started = comparing[other], started.digits != nil, !started.confirmed else { return }
      started.confirmed = true
      comparing[other] = started
      onState(state)
    // Only after this device's person said the digits match: a server in the middle can't put it into an account of its making.
    case let .approved(word):
      guard let started = asked.first(where: { $0.other == other }), started.confirmed,
            let told = try? AccountRoot.open(word, approverKey: started.otherKey), told.deviceID == identity.id else { return }
      learn(Root(id: told.rootID, publicKey: told.publicKey))
    }
  }

  private var mayCompare: Bool {
    comparedAt.count { $0.timeIntervalSinceNow > -86400 } < Self.mostComparisons
  }

  private func write(_ step: ApprovalStep, to other: UUID) {
    (try? step.document()).map { write(.exchange(deviceID: other, document: $0)) }
  }

  /// The owner keeps it, with the join, once it hears the state changed.
  private func learn(_ known: Root) {
    root = known
    countComputers()
    onState(state)
  }

  /// A computer's fellow computers, from its account's checked list, once it knows the list's first device; their notes are checked
  /// again, since a key note that came first waited for them.
  private func countComputers() {
    guard isMac, let root, let account else { return }
    computers = AccountList.verify(rootID: root.id, rootKey: root.publicKey, entries: account.entries, now: Self.milliseconds())
      .filter { $0.value.kind == .mac && $0.key != identity.id }
    notes.keys.forEach(verifyNote(of:))
  }

  /// The key a device's notes and pieces are checked against: a trusted peer's, or, on a computer, a fellow computer's.
  private func trustedKey(of id: UUID) -> Data? {
    peers[id]?.publicKey ?? computers[id]?.publicKey
  }

  private func open(_ envelope: ServerFrame.Envelope) {
    let computer = computers[envelope.from]
    guard envelope.to == identity.id, peers[envelope.from] != nil || computer != nil else { return }
    let info = Sealing.envelopeInfo(from: envelope.from, to: envelope.to, id: envelope.id)
    guard let payload = sealing.lazy.compactMap({ try? Sealing.open(envelope.sealed, with: $0.key, info: info) }).first,
          let message = try? LinkMessage.decode(payload) else { return }
    write(.received(id: envelope.id))
    // A fellow computer sends backend calls and their answers, and nothing else this way.
    if let computer {
      switch message {
      case let .call(signed): take(call: signed, from: computer)
      case let .answer(signed): take(answer: signed, from: computer)
      default: break
      }
      return
    }
    guard let peer = peers[envelope.from] else { return }
    // Only a peer's own grant may queue work, as on the link; the Mac's turn then checks each one in full.
    let grant: UUID? = switch message {
    case let .request(signed): (try? RemoteRequestAuthorization.decode(signed.payload))?.grantID
    case let .interest(signed), let .watch(signed), let .unwatch(signed): (try? ReadInterest.decode(signed.payload))?.grantID
    default: nil
    }
    if let grant, peer.grants.contains(grant), inbox.add(message) {
      onInput()
    }
    // What a Mac sends its phone: answers, later receipts, and status. What a phone tells its Mac: the alerts it wants pushed.
    switch message {
    case .receipt, .projection, .snapshot: onMessage(peer.id, message)
    case let .alertKinds(signed):
      if take(alertKinds: signed, from: peer.id) {
        onAlertKinds(alertKinds.values.map(\.signed))
      }
    case let .activityFollow(signed):
      if take(follow: signed, from: peer.id) {
        onFollows(follows.values.map(\.signed))
      }
    default: break
    }
  }

  /// A fellow computer's call piece waits for the host part when it checks out against that computer's key and names both; past
  /// what may wait, it's dropped, and the host part fails its call at the gap.
  private func take(call signed: SignedPayload, from computer: AccountList.Member) {
    guard let piece = try? BackendCall.open(signed, publicKey: computer.publicKey), piece.from == computer.id, piece.to == identity.id else { return }
    let size = piece.body?.count ?? 0
    guard callBytes + size <= Self.mostCallBytes, calls.count < 1024 else { return }
    calls.append(piece)
    callBytes += size
    onCalls()
  }

  /// A fellow computer's answer piece waits for whoever called, when it checks out against that computer's key and names both; past
  /// what may wait, it's dropped, and the caller fails its call at the gap.
  private func take(answer signed: SignedPayload, from computer: AccountList.Member) {
    guard let piece = try? BackendAnswer.open(signed, publicKey: computer.publicKey), piece.from == computer.id, piece.to == identity.id else { return }
    let size = piece.body?.count ?? 0
    guard answerBytes + size <= Self.mostCallBytes, answers.count < 1024 else { return }
    answers.append(piece)
    answerBytes += size
    onCalls()
  }

  /// A phone's alert kinds replace older ones when they check out against that trusted phone's key; `from`, the phone an
  /// envelope came from, when there is one.
  private func take(alertKinds signed: SignedPayload, from sender: UUID?) -> Bool {
    guard isMac, let claimed = try? PairingCodec.decode(AlertKinds.self, from: signed.payload), sender.map({ $0 == claimed.phoneID }) ?? true,
          let peer = peers[claimed.phoneID], let kinds = try? AlertKinds.open(signed, phoneID: peer.id, publicKey: peer.publicKey),
          kinds.issuedAt >= alertKinds[peer.id]?.kinds.issuedAt ?? 0 else { return false }
    alertKinds[peer.id] = (kinds, signed)
    return true
  }

  /// A phone's Live Activity follows one of this Mac's tasks when it checks out against that trusted phone's key, names this Mac and
  /// hasn't run out; ones that have are dropped meanwhile. `from`, the phone an envelope came from, when there is one.
  private func take(follow signed: SignedPayload, from sender: UUID?) -> Bool {
    let now = Self.milliseconds()
    guard isMac, let claimed = try? PairingCodec.decode(ActivityFollow.self, from: signed.payload), sender.map({ $0 == claimed.phoneID }) ?? true,
          let peer = peers[claimed.phoneID],
          let follow = try? ActivityFollow.open(signed, phoneID: peer.id, publicKey: peer.publicKey, macID: identity.id, now: now) else { return false }
    follows = follows.filter { $0.value.follow.expiresAt > now }
    follows[follow.activityID] = (follow, signed)
    return true
  }

  /// A trusted peer's note replaces its key only when it checks out, so a note the server made up changes nothing. Notes from
  /// devices not trusted yet wait until they are.
  private func take(note signed: SignedPayload) {
    guard let claimed = try? PairingCodec.decode(SealingKey.self, from: signed.payload), claimed.deviceID != identity.id else { return }
    if let key = trustedKey(of: claimed.deviceID), (try? SealingKey.open(signed, publicKey: key)) == nil {
      return
    }
    notes[claimed.deviceID] = signed
    verifyNote(of: claimed.deviceID)
  }

  /// A peer's sealing key counts only once its note checks out against the pairing key its grant names, and a fellow computer's
  /// against the key the account's list names.
  private func verifyNote(of id: UUID) {
    guard let key = trustedKey(of: id), let signed = notes[id], let note = try? SealingKey.open(signed, publicKey: key),
          note.expiresAt > Self.milliseconds(), let key = try? P256.KeyAgreement.PublicKey(derRepresentation: note.key)
    else {
      peerKeys[id] = nil
      return updateReach()
    }
    peerKeys[id] = key
    updateReach()
  }

  /// Peers this device can reach now: it's connected, has their sealing key, and the server says they're connected too. Where
  /// trusted peers are goes out with it.
  private func updateReach() {
    let current = isConnected ? Set(peerKeys.keys.filter { peers[$0] != nil && presence[$0]?.state == .connected }) : []
    if current != reachable {
      reachable = current
      onReach(current)
    }
    let seen = isConnected ? presence.filter { peers[$0.key] != nil } : [:]
    if seen != published {
      published = seen
      onPresence(seen)
    }
  }

  private func sendKey() {
    guard let newest = sealing.first else { return }
    let issuedAt = Int64(newest.createdAt.timeIntervalSince1970 * 1000)
    guard let note = try? SealingKey(deviceID: identity.id, key: newest.key.publicKey.derRepresentation, issuedAt: issuedAt,
                                     expiresAt: issuedAt + SealingKey.maximumLifetime).signed(by: identity) else { return }
    write(.key(note))
  }

  /// A note for each phone, renewed daily, and a revoke for each phone that left: one this connection noted, or one the account still
  /// lists by a note this computer wrote before the phone left.
  private func sendMembers() {
    guard isMac, isConnected, knowsPeers else { return }
    let now = Date.now
    for (id, peer) in peers where membersSentAt[id].map({ now.timeIntervalSince($0) >= 86400 }) ?? true {
      let issuedAt = Self.milliseconds()
      guard let note = try? ServerMember(macID: identity.id, phoneID: id, phoneName: peer.name, phonePublicKey: peer.publicKey, issuedAt: issuedAt,
                                         expiresAt: min(peer.expiresAt, issuedAt + ServerMember.maximumLifetime)).signed(by: identity) else { continue }
      write(.member(note))
      membersSentAt[id] = now
      revoked.remove(id)
    }
    let written = (account?.entries ?? []).compactMap { try? PairingCodec.decode(ServerMember.self, from: $0.payload) }.filter { $0.macID == identity.id }
    for id in Set(membersSentAt.keys).union(written.map(\.phoneID)) where peers[id] == nil && !revoked.contains(id) {
      write(.revoke(phoneID: id))
      revoked.insert(id)
      membersSentAt[id] = nil
    }
  }

  /// Whether an entry of an account's list is the note by which a computer this phone trusts lets it in.
  private func letsIn(_ entry: SignedPayload) -> Bool {
    guard let note = try? PairingCodec.decode(ServerMember.self, from: entry.payload), note.phoneID == identity.id, let mac = peers[note.macID] else { return false }
    return (try? ServerMember.open(entry, macPublicKey: mac.publicKey)) != nil
  }

  private func removedPeers() -> [HelperRemovedPhone] {
    guard isMac, let account, let times = account.removedAt else { return [] }
    return zip(account.removed, times).filter { peers[$0.0] != nil && readmitted[$0.0] != $0.1 }.map { HelperRemovedPhone(phoneID: $0.0, removedAt: $0.1) }
  }

  private func write(_ frame: ServerFrame) {
    Self.text(frame).map(write)
  }

  private func write(_ text: String) {
    guard let socket else { return }
    let current = generation
    socket.send(text) { [weak self] error in
      guard error != nil, let self else { return }
      queue.async { self.failed(current) }
    }
  }

  private func startPing() {
    ping?.cancel()
    let timer = DispatchSource.makeTimerSource(queue: queue)
    let current = generation
    silent = false
    timer.schedule(deadline: .now() + pingInterval, repeating: pingInterval)
    timer.setEventHandler { [weak self] in
      guard let self else { return }
      // A path can die without an error, as when a Mac changes networks: then no ping is ever answered.
      guard !silent else { return failed(current) }
      silent = true
      socket?.ping { error in
        self.queue.async {
          if error != nil {
            self.failed(current)
          } else if current == self.generation {
            self.silent = false
          }
        }
      }
    }
    timer.resume()
    ping = timer
  }

  private func failed(_ current: Int) {
    guard current == generation, socket != nil else { return }
    drop()
    retry()
  }

  /// Stops, saying `last` first when the server should hear it on the open connection.
  private func stop(saying last: ServerFrame, if open: Bool) {
    let closing = open ? socket : nil
    if closing != nil {
      socket = nil
    }
    drop()
    set(.stopped)
    guard let closing, let text = Self.text(last) else { return }
    closing.send(text) { _ in closing.close() }
  }

  private func drop() {
    generation += 1
    ping?.cancel()
    ping = nil
    socket?.close()
    socket = nil
    account = nil
    people = nil
    comparing = [:]
    presence = [:]
    let waiting = outcomes.values
    outcomes = [:]
    waiting.forEach { $0(false) }
    // Calls on their way are over: nothing of theirs goes again after a restart.
    let stuck = flows.values.flatMap(\.waiting)
    flows = [:]
    flowOf = [:]
    stuck.forEach { $0.sent.resume(returning: false) }
  }

  /// Again after 0.5, 1, 2, 4… seconds, at most 30, with jitter.
  private func retry() {
    let delay = min(30, 0.5 * pow(2, Double(attempts))) * Double.random(in: 0.8 ... 1.2)
    set(.connecting(nextTry: .now + delay))
    attempts += 1
    let current = generation
    queue.asyncAfter(deadline: .now() + delay) { [weak self] in
      guard let self, current == generation, case .connecting = state else { return }
      connect()
    }
  }

  private var isConnected: Bool {
    if case .connected = state {
      return true
    }
    return false
  }

  /// Waiting to be approved, or in: the server keeps this device until it leaves.
  private var isJoined: Bool {
    switch state {
    case .waiting, .connected: true
    default: false
    }
  }

  private func set(_ new: State) {
    guard state != new else { return }
    state = new
    onState(new)
    updateReach()
    if chat {
      onChat()
    }
  }

  private static func text(_ frame: ServerFrame) -> String? {
    (try? JSONEncoder().encode(frame)).flatMap { String(data: $0, encoding: .utf8) }
  }

  private static func isLoopback(_ host: String) -> Bool {
    let name = host.split(separator: ":").first.map(String.init) ?? host
    return name == "localhost" || name == "127.0.0.1"
  }

  private static func milliseconds() -> Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }
}
