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
    /// A Cloud host, which joined this phone's computers through the server.
    public let isHost: Bool

    public init(id: UUID, name: String, publicKey: Data, grants: Set<UUID>, expiresAt: Int64, isHost: Bool = false) {
      self.id = id
      self.name = name
      self.publicKey = publicKey
      self.grants = grants
      self.expiresAt = expiresAt
      self.isHost = isHost
    }
  }

  /// How a device the server doesn't know yet gets in: with a setup line's, an invite's or a sign-in's code as its account's first
  /// device, or by asking to join a person's account as its next device, with a sign-in's code where anyone may sign up.
  public enum Join: Codable, Equatable, Sendable {
    case code(code: String, name: String)
    case ask(email: String, name: String, again: Bool, code: String? = nil)
  }

  /// The account's first device, as this device learned it where the server couldn't change it: itself, joining with a code, or from the
  /// device that approved it. The entries that this one signs name it.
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
    /// What the device asking to join is, as this one knows it: the digits depend on that.
    var kind: ServerAccount.Device.Kind?
    /// What stands for this comparison, once both nonces are in.
    var comparison: Data?

    /// The other one, as a device that asks to join.
    var device: AccountChange.Device {
      .init(id: other, name: otherName, publicKey: otherKey, kind: kind ?? .mac)
    }
  }

  /// Bad hello, not let in, connected elsewhere, suspended, update needed, asked too often.
  public static let finalCodes: Set<Int> = [4401, 4403, 4409, 4423, 4426, 4429]
  /// How many comparisons this device takes part in within a day, asking to join or in: each is one more guess for a server in the
  /// middle, which can break one off once it knows the digits.
  private static let mostComparisons = 30
  private static let compared = Compared()
  /// How many of them at once: any two digits that show at the same time are a chance that they match.
  private static let mostAtOnce = 3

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
  /// On a phone: a task host of its account handed it a grant, which it checks against the account's book.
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
  /// While asking to join, and until this device knows the account's first one: the comparisons the account's devices started, one with
  /// each, kept when the connection breaks and over a restart. While in: the comparisons this device started, by the device asking.
  private var asked: [Comparing] = []
  private var comparing: [UUID: Comparing] = [:]
  private var sealing: [SealingKeyPair]
  private var socket: (any ServerSocket)?
  /// Callbacks from a socket that was replaced are ignored.
  private var generation = 0
  private var state = State.stopped
  private var attempts = 0
  private var ping: DispatchSourceTimer?
  /// Nothing came from the server since the last ping.
  private var silent = false
  /// Whom this device is paired with, and those of them that it exchanges envelopes with: none that was taken off the account, and no host that
  /// the account's book doesn't have.
  private var trusted: [UUID: Peer] = [:]
  private var peers: [UUID: Peer] = [:]
  /// On a phone: each Mac that its person paired it with, on this server or not, by its key and its pairings.
  private var macs: [UUID: MemoRing.Pairing] = [:]
  /// Whom to trust was said; until then a computer takes nobody's note back.
  private var knowsPeers = false
  private var notes: [UUID: SignedPayload] = [:]
  private var peerKeys: [UUID: P256.KeyAgreement.PublicKey] = [:]
  private var membersSentAt: [UUID: Date] = [:]
  /// Phones this connection revoked, and phones it let back in after the server said they were removed at that time, so each is said once.
  private var revoked: Set<UUID> = []
  private var readmitted: [UUID: Int64] = [:]
  /// How often this connection put one back of itself: whoever takes one off again and again would otherwise use up what this computer may say there.
  private var putBacks = 0
  private static let mostPutBacks = 20
  /// Those that this connection told the server once more to take off.
  private var retold: Set<UUID> = []
  /// The server keeps the account's book, and this device has all of it that the server has, so its own changes fit.
  private var keepsBook = false
  private var isCurrent = false
  /// The change of its own that this device waits for, by its number.
  private var sent: Int?
  /// The book as this device follows it on its way out: whoever used this link may already begin another account.
  private var leaving: AccountBook?
  /// Devices its person let in, until the book has them.
  private var approving: [UUID: Comparing] = [:]
  /// The comparison by which a device that lets this one in told it who's in the account, as the server could say that again later; and the
  /// account's first device alone, as one tells it that knows of no book.
  private var toldBy: Data?
  private var toldRoot: Root?
  private var inbox = LinkInbox()
  /// Envelopes sent and not yet delivered, oldest first. They outlast a connection, so after a new run, whose server lost what
  /// waited, they go again.
  private var kept: [ServerFrame.Envelope] = []
  /// Who waits to hear whether the server took an envelope.
  private var outcomes: [UUID: @Sendable (Bool) -> Void] = [:]
  /// The outcome that waits to hear the person's account is gone, or started over.
  private var changing: UUID?
  /// This device's person starts the account over with it, so it's the first one from here on.
  private var startsOver = false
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
  /// The account's devices as its book says; nobody's while this device has none, whatever the server lists.
  private var members: [UUID: AccountBook.Member] = [:]
  /// On a computer: the account's other computers, Macs and task hosts. They may send it backend calls and their answers, and nothing else
  /// this way.
  private var computers: [UUID: AccountBook.Member] = [:]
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
  /// Chat frames wait to be taken, or chat connected or dropped, or the memo's keys changed.
  private let onChat: @Sendable () -> Void
  /// What this device knows of its person's account and memo itself, whatever the server says.
  private let keeper: MemoKeeper
  /// It has a memo to share, as a task host, which others may run, hasn't.
  private let hasMemo: Bool
  /// What each of the person's other devices was last told about the memo, whether the server has that, and until when it waits there: for
  /// ever once it has come.
  private var memoTold: [UUID: (word: MemoKeys, envelope: UUID, isTaken: Bool, until: Int64)] = [:]
  /// What goes along when this phone asks one of its Macs who's in, another one after each book that it took; and, on a Mac, what each phone asked
  /// with last. A book counts only with it, as whoever runs the server could hand out one from an earlier time again.
  private var question = UUID()
  private var questions: [UUID: UUID] = [:]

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
  /// Notes of devices that this one doesn't know yet, and changes in one frame: more than an account has, and as many as a server sends.
  private static let mostNotes = 64
  private static let mostChanges = 50
  /// How long a change of this device's may take to come back from the server.
  private static let changeWait: TimeInterval = 10
  private static let leaveWait: TimeInterval = 3

  public init(host: String, name: String = "", kind: ServerAccount.Device.Kind = .mac, endpoint: URL? = nil, identity: DeviceIdentity, isMac: Bool, sealing: [SealingKeyPair], join: Join? = nil,
              asked: [Comparing] = [], pin: String? = nil, root: Root? = nil, chat: Bool = false, memo: MemoKeeper? = nil, pingInterval: TimeInterval = 25,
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
    keeper = memo ?? MemoKeeper()
    hasMemo = memo != nil && kind != .host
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
    keeper.change { ring in
      ring.own = identity.id
      if case .ask(_, _, true, _) = join {
        ring.ask()
      }
    }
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

  #if canImport(Security)
  /// Where chat's files go to and come from beside this connection, held to the same key.
  public var files: (address: URL, session: URLSession)? {
    let pin = currentPin
    return URL(string: (pin == nil && Self.isLoopback(host) ? "http://" : "https://") + host + "/v1/files/").map { ($0, WebSocketTaskSocket.requests(pin: pin)) }
  }
  #endif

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

  /// The account's devices as its book says; none while this device has no book.
  public var currentMembers: [UUID: AccountBook.Member] {
    queue.sync { members }
  }

  /// The server keeps the account's book, so what one device changes reaches the others.
  public var hasBook: Bool {
    queue.sync { keepsBook }
  }

  /// What this device knows of who's in has a gap that nobody fills any more, so it has to be let in anew.
  public var missesChanges: Bool {
    ring.isCutOff
  }

  /// Who's in the account as this device knows it, whatever the server lists; nil while nobody told it.
  public var currentBook: AccountBook? {
    queue.sync { ring.book }
  }

  /// The account's devices that know it as this one does, or didn't say yet.
  public var currentFellows: Set<UUID> {
    queue.sync {
      let ring = ring
      return Set(ring.book?.members.map(\.id).filter { ring.counts($0) && !ring.disagrees($0) } ?? [])
    }
  }

  /// Those who didn't hear yet that someone was taken off, as far as they last said.
  public var currentLate: Set<UUID> {
    queue.sync {
      let ring = ring
      return Set(ring.book?.members.map(\.id).filter(ring.missesRemoval) ?? [])
    }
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
        keeper.change { $0.confirm(asked[index].other) }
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

  /// When each device of this app took part in a comparison within the last day. Not each link's own count: a phone makes a new link each time its
  /// app comes back, which a server in the middle can bring about by never answering. ponytail: in memory, so an app that starts anew counts again.
  private final class Compared: @unchecked Sendable {
    private let lock = NSLock()
    private var times: [UUID: [Date]] = [:]

    func add(_ device: UUID) {
      lock.withLock { times[device, default: []].append(.now) }
    }

    func count(_ device: UUID) -> Int {
      lock.withLock {
        times[device]?.removeAll { $0.timeIntervalSinceNow <= -86400 }
        return times[device]?.count ?? 0
      }
    }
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
  /// let it in. When its answer got lost, the next one says which it was.
  public func startOver(answerWithin: TimeInterval = 10) async -> Bool {
    await change(.startOver, answerWithin: answerWithin) { [self] in
      startsOver = if case .waiting = state {
        request?.devices != nil
      } else {
        false
      }
      return startsOver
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

  /// Stops asking, or leaves the server, which then forgets this Mac; then stops. The account's book says so first: that the server no longer
  /// lists it would change nothing for the others. A server that doesn't pass that on is left all the same.
  public func leave() {
    queue.async { [self] in
      leaving = isCurrent ? ring.book : nil
      sayLast()
      queue.asyncAfter(deadline: .now() + Self.leaveWait) { [self] in
        if leaving != nil {
          leaving = nil
          sayLast()
        }
      }
    }
  }

  /// That this device is out, again when another's change came first, until the book has it; then it's gone.
  private func sayLast() {
    guard let book = leaving, book.member(identity.id) != nil, let last = try? book.change(.takeOff([identity.id]), by: identity) else {
      leaving = nil
      return stop(saying: .leave, if: isJoined)
    }
    write(.change(book: book.id, number: book.number + 1, change: last))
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
            (try? DevicePublicIdentity(id: asking, publicKey: waiting.publicKey)) != nil, let publicKey = try? identity.publicIdentity.publicKey else { return false }
      if let started = comparing[asking], started.digits != nil || started.startedAt.timeIntervalSinceNow > -answerWithin {
        return true
      }
      guard mayCompare, comparing[asking] != nil || comparing.count < Self.mostAtOnce else { return false }
      comparing[asking] = Comparing(other: asking, otherKey: waiting.publicKey, otherName: waiting.name, nonce: ApprovalStep.nonce(), kind: waiting.kind)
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

  /// Lets a device asking to join this device's account in, once its person typed the digits it shows here. False until the asking device's
  /// person said the digits match, and for any others. That they match comes through the server, which could say so of a device of its own, as
  /// could the digits shown here after the first comparison: only the ones read from the asking device's screen tell. The account's book has
  /// the device first, so that what it's told then is the account it's in.
  public func approve(_ asking: UUID, digits: String) -> Bool {
    queue.sync {
      guard isConnected, let compared = comparing[asking], compared.digits == digits, compared.confirmed,
            let waiting = account?.waiting.first(where: { $0.deviceID == asking }), waiting.publicKey == compared.otherKey else { return false }
      guard keepsBook, let book = ring.book else {
        // Where the server keeps none, the list is all there is. Whoever has a book needs a server that does, and an iPhone that its Mac hasn't told
        // it yet would leave the new one out of it.
        return !keepsBook && ring.book == nil && letIn(compared)
      }
      // One is in the book already when the connection broke before the server heard that it may come in.
      guard isInBook, book.has(compared.device) || book.takes(compared.device, by: identity.id) else { return false }
      approving[asking] = compared
      keeper.change { $0.letIn(compared.device) }
      advance()
      return true
    }
  }

  /// The server gets the entry this device signs for one that it compared digits with, which hears the account first: so it's there before the
  /// server welcomes the device.
  private func letIn(_ one: Comparing) -> Bool {
    guard let root, let comparison = one.comparison, tell(one.other, by: comparison),
          let entry = try? AccountEntry(rootID: root.id, deviceID: one.other, name: one.otherName, publicKey: one.otherKey, approvedBy: identity.id,
                                        approvedAt: Self.milliseconds(), kind: one.device.kind).signed(by: identity) else { return false }
    write(.decide(deviceID: one.other, choice: .approve, entry: entry))
    // Only now: with a comparison begun anew before that, as an app does while digits are missing, the other one would forget the one it goes by.
    comparing[one.other] = nil
    keeper.change { $0.answer(one.other, comparison: comparison) }
    return true
  }

  /// Tells a device that this one let in who's in the account, and its first device, which an app from before the book goes by.
  private func tell(_ other: UUID, by comparison: Data) -> Bool {
    guard let root, let word = try? ApprovalStep.approved(AccountRoot(rootID: root.id, publicKey: root.publicKey, deviceID: other).signed(by: identity)).document() else { return false }
    if let book = ring.book {
      guard isInBook, book.member(other) != nil, let all = try? ApprovalStep.book(ToldBook(deviceID: other, comparison: comparison, root: root, book: book).signed(by: identity)).document(),
            all.count <= ServerFrame.maximumExchangeBytes else { return false }
      write(.exchange(deviceID: other, document: all))
    }
    write(.exchange(deviceID: other, document: word))
    return true
  }

  /// Turns down a device asking to join, or removes a device: one of this account's, or anyone's from an admin's device, and with it others
  /// that came in by it. For this device they're out right then, whenever the book has it; so is a phone's pairing with this Mac, and the other
  /// Macs end theirs once they see that a device of the account did this. False unless connected, and while this device isn't in the account's
  /// book: the server alone would hear of it.
  public func decide(_ deviceID: UUID, _ choice: ServerFrame.Choice, also others: [UUID] = []) -> Bool {
    queue.sync {
      let all = [deviceID] + others
      // An admin may remove someone else's too, which this account's book has nothing to do with.
      let own = all.filter { id in account?.devices.contains { $0.deviceID == id } == true || ring.book?.member(id) != nil }
      guard isConnected, choice != .approve, choice != .remove || own.isEmpty || !keepsBook || isInBook else { return false }
      comparing[deviceID] = nil
      if choice == .remove, !own.isEmpty {
        // The book first: what only the server took off, the others put back.
        amend { $0.takeOff(own) }
        advance()
      }
      all.forEach { write(.decide(deviceID: $0, choice: choice, entry: nil)) }
      moved()
      return true
    }
  }

  private var ring: MemoRing {
    keeper.ring
  }

  /// The window hears each time that another key seals, or none: until then it goes on with the one that whoever was just taken off may have.
  private func amend(_ edit: (inout MemoRing) -> Void) {
    let (seals, book) = (ring.seals, ring.known?.id)
    keeper.change(edit)
    if ring.known?.id != book {
      (isCurrent, sent) = (false, nil)
    }
    if chat, ring.seals != seals {
      onChat()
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
  /// are revoked. A phone says every Mac that it's `paired` with, as some may be on another server.
  public func trust(_ current: [Peer], paired: [Peer]? = nil) {
    queue.async { [self] in
      let before = trusted
      trusted = Dictionary(current.map { ($0.id, $0) }, uniquingKeysWith: { $1 })
      macs = Dictionary((paired ?? current).filter { !$0.isHost }.map { ($0.id, .init(key: $0.publicKey, ids: $0.grants)) }, uniquingKeysWith: { $1 })
      knowsPeers = true
      // One that was paired anew is told all of it once more, as it may have been in another account since.
      for (id, peer) in trusted where before[id].map({ $0.grants != peer.grants }) ?? false {
        memoTold[id] = nil
      }
      // First which of them are over.
      pair()
      sendMembers()
      sayPaired()
      moved()
    }
  }

  /// On a phone: the server has it in one account at a time, and takes another one's note of it only once the phone itself says that its person paired
  /// the two.
  private func sayPaired() {
    guard !isMac, keepsBook, isConnected else { return }
    let ring = ring
    for mac in trusted.keys where ring.waits(for: mac) {
      write(.paired(deviceID: mac))
    }
  }

  /// A Mac's phones are in its person's account; a phone hears of that from the Macs it's paired with.
  private func pair() {
    guard knowsPeers else { return }
    let phones = trusted.values.sorted { $0.id.uuidString < $1.id.uuidString }.map { (AccountChange.Device(id: $0.id, name: $0.name, publicKey: $0.publicKey, kind: .phone), $0.grants) }
    amend { ring in
      if isMac {
        ring.pair(with: phones)
      } else {
        ring.pair(withMacs: macs, now: Self.milliseconds())
      }
    }
  }

  /// Whom this device is paired with, but for those that the account's book says are out, and the hosts that it doesn't have.
  private func sift() {
    let ring = ring, ended = ring.ended
    peers = trusted.filter { id, peer in
      !ended.contains(id) && (!peer.isHost || ring.book?.member(id).map { $0.device.kind == .host && $0.device.publicKey == peer.publicKey } == true)
    }
  }

  /// On a phone: those of its Macs that another device took off the account since it was paired with them, and its task hosts that the account's
  /// book doesn't have. The app ends its pairing with each.
  public var endedMacs: Set<UUID> {
    queue.sync { endedPeers() }
  }

  private func endedPeers() -> Set<UUID> {
    let ring = ring
    // What a server tells beside the one with this phone's own account is about Macs there: a stolen one can tell anything on a server of its own.
    let ended = hasMemo ? ring.ended : ring.ended.filter { trusted[$0] != nil }
    return isMac ? [] : ended.union(ring.book == nil ? [] : trusted.values.filter { $0.isHost && peers[$0.id] == nil }.map(\.id))
  }

  /// On a computer: the trusted phones that one of the person's own devices took off the account, each with its pairings from before that, which
  /// the app ends; and those that only the server says were removed, with when.
  public var removedPhones: [HelperRemovedPhone] {
    queue.sync { removedPeers() }
  }

  /// Lets a phone back in that was paired again after the server says that it was removed. False for one that was taken off by the account's book and
  /// not paired again since, whatever the app went by.
  public func readmit(_ phone: UUID) -> Bool {
    queue.sync { putBack(phone) }
  }

  /// The server takes a new note for a phone that was removed only from a computer that revoked it first.
  private func putBack(_ phone: UUID) -> Bool {
    guard isConnected, trusted[phone] != nil, !ring.ended.contains(phone), let removedAt = removedByServer[phone], readmitted[phone] != removedAt else { return false }
    readmitted[phone] = removedAt
    write(.revoke(phoneID: phone))
    membersSentAt[phone] = nil
    sendMembers()
    return true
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
      let chatState: HelperChat.State = !chat ? .off : isConnected && !isAway ? chatSpoken ? .connected : .unsupported
        : state == .refused(ServerFrame.CloseCode.suspended.rawValue) ? .suspended : .connecting
      return (HelperChat(state: chatState, run: chatRun, frames: taken, memo: chatMemo), !chatLines.isEmpty)
    }
  }

  /// On a phone: the account it goes by, as this server knows it. Another one isn't told of it.
  private var home: ServerHello.Home? {
    let ring = ring
    guard !isMac, let home = ring.home, home.host == host, let book = ring.known else { return nil }
    return .init(account: home.account, book: book.id, number: book.number)
  }

  /// On a phone: the server has let it into another account than the one its book is of, or hasn't said into which. Whoever has one of its Macs can
  /// bring that about, so what its person writes doesn't go there.
  private var isAway: Bool {
    guard !isMac, let home = ring.home else { return false }
    return account.map { $0.id.map { $0 != home.account } ?? false } ?? true
  }

  private var chatMemo: HelperChat.Memo? {
    let ring = ring
    guard chat, hasMemo, ring.seals != nil, !isAway else { return nil }
    return .init(keys: ring.keys.map(\.key), devices: (account?.devices ?? []).compactMap { device in
      guard device.deviceID != identity.id else { return .init(name: device.name, kind: device.kind, thisDevice: true, hasKeys: true) }
      guard ring.lets(device.deviceID) else { return nil }
      return .init(name: device.name, kind: device.kind, thisDevice: false, hasKeys: trustedKey(of: device.deviceID) == nil ? nil : ring.hasAll(device.deviceID))
    })
  }

  /// Tells each device that may have the memo's keys what this one knows of the account, and of the memo if it has one. Once is enough: a connection
  /// that broke before the server had it says it again, and so does one that waited for its device for too long. A phone asks each of its Macs whose
  /// book it would go by now, as that one may have told it before.
  private func shareMemo() {
    let ring = ring
    guard isConnected, isInBook || !isMac, let account else { return }
    let now = Self.milliseconds()
    let listed = Set(account.devices.map(\.deviceID))
    for id in peerKeys.keys where listed.contains(id) {
      let asks = !isMac && peers[id]?.isHost == false && ring.wouldGoAlong(with: id)
      guard asks || isInBook && ring.lets(id), let word = asks ? .asking(from: identity.id, to: id, question: question)
        : ring.word(for: id, from: identity.id, withKeys: hasMemo, question: questions[id]) else { continue }
      if let told = memoTold[id], told.word.says(word), told.until > now {
        continue
      }
      guard let signed = try? word.signed(by: identity), let envelope = post(.memoKeys(signed), to: id) else { continue }
      memoTold[id] = (word, envelope.id, false, envelope.expiresAt)
    }
  }

  /// Another device's word about the memo counts when that device is in the account, and signed it. The others hear what's new, and so does
  /// the one it came from: this one has its keys now.
  private func take(memoKeys signed: SignedPayload, from other: UUID) {
    guard let publicKey = trustedKey(of: other), let from = try? DevicePublicIdentity(id: other, publicKey: publicKey), let own = try? identity.publicIdentity,
          let word = try? MemoKeys.open(signed, from: other, to: identity.id, publicKey: publicKey) else { return }
    if word.asks {
      // It's told what this one knows once more, all of it.
      keeper.change { $0.forget(other) }
      (memoTold[other], questions[other]) = (nil, word.question)
      return shareMemo()
    }
    let isAnswer = word.whole != nil && word.question == question
    let first = !isMac && peers[other]?.isHost == false && isAnswer ? root?.id : nil, (before, home) = (ring.known?.id, ring.home), wasNew = hasMemo && ring.waits(for: other)
    amend { $0.take(word, from: from, own: own, root: first, withKeys: hasMemo, now: Self.milliseconds()) }
    // A phone's account is where it took the book. Or, by the same book, where the Mac is that its person just paired it with: the server may have
    // another name by now.
    if !isMac, ring.known?.id != before || wasNew && !ring.waits(for: other) && ring.known?.id == word.book {
      keeper.change { $0.home = account?.id.map { .init(host: host, pin: pin, account: $0) } }
    }
    if !isMac, ring.known?.id != before || ring.home != home {
      question = UUID()
      if ring.home != nil {
        // It tells the server at once which account is its own, as it may be put out before it comes again.
        moved()
        drop()
        let current = generation
        queue.async { [weak self] in
          if let self, current == generation {
            connect()
          }
        }
        return
      }
    } else if !isMac, !isAnswer, ring.wouldGoAlong(with: other) {
      // It's no answer, as from a Mac that started again meanwhile, so this phone asks once more.
      memoTold[other] = nil
    }
    if word.book == ring.book?.id, word.number > ring.book?.number ?? 0 || !isCurrent {
      askChanges()
    }
    moved()
    if chat {
      onChat()
    }
  }

  /// Sends one chat frame as the window wrote it; false while chat isn't connected, and for anything that isn't chat.
  public func send(chat text: String) -> Bool {
    queue.sync {
      guard chat, chatSpoken, isConnected, !isAway, Self.isChat(text) else { return false }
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
      guard let envelope = post(message, to: peer) else { return false }
      outcomes[envelope.id] = taken
      return true
    }
  }

  private func post(_ message: LinkMessage, to peer: UUID) -> ServerFrame.Envelope? {
    guard isConnected, let key = peerKeys[peer], let payload = try? message.encoded() else { return nil }
    let id = UUID()
    guard let sealed = try? Sealing.seal(payload, to: key, info: Sealing.envelopeInfo(from: identity.id, to: peer, id: id)) else { return nil }
    let (lifetime, collapse) = Self.waiting(message)
    let envelope = ServerFrame.Envelope(id: id, from: identity.id, to: peer, expiresAt: Self.milliseconds() + lifetime, wake: .none, sealed: sealed,
                                        collapse: collapse)
    keep(envelope)
    write(.envelope(envelope))
    return envelope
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
    case .memoKeys: (86_400_000, "memoKeys")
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

  /// The account's other computers this one may send backend calls or answers to, as its book says.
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
          if !isAway {
            keep(chat: text)
          }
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
    if let book = leaving {
      if case let .change(book.id, number, signed) = frame, number == book.number + 1 {
        leaving?.follow(signed)
        sayLast()
      }
      return
    }
    switch frame {
    case let .challenge(nonce):
      guard let hello = try? ServerHello(server: host, deviceID: identity.id, nonce: nonce, features: chat ? ["chat"] : [], home: home).signed(by: identity),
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
      startsOver = false
      if request.state != .waiting {
        set(.answered(request.state))
      } else if let expiresAt = request.expiresAt {
        set(.waiting(expiresAt: expiresAt))
        // Said as the connection broke, it may not have come through.
        sayConfirmed()
      }
    case let .exchange(from, document):
      if let step = ApprovalStep.read(document) {
        take(step, from: from)
      } else if !isMac, let handed = HostGrant.read(document) {
        onGrant(from, handed.grant)
      }
    case let .account(current):
      // Whoever knows a phone could write a note for it, and so take it into an account of theirs: only one by a computer it trusts
      // counts. The server has the right one once that computer connects, so the phone tries again, as seldom as it ever does. In its own
      // account it stays whoever let it in: it wouldn't hear who is taken off otherwise.
      let isOwn = ring.home.map { $0.host == host && $0.account == current.id } == true
      guard isMac || isOwn || current.entries.contains(where: letsIn) else {
        drop()
        attempts = 6
        retry()
        return
      }
      // Or for a computer that's in no account any more: what its person then writes would be from whoever did.
      guard !isMac || !current.devices.contains(where: { $0.deviceID == identity.id && $0.kind == .phone }) else {
        drop()
        set(.refused(ServerFrame.CloseCode.notAdmitted.rawValue))
        return
      }
      let (before, wasAway) = (account?.id, isAway)
      account = current
      if before != nil, current.id != before {
        // Its account's changes come from there alone.
        (isCurrent, sent) = (false, nil)
        askChanges()
      }
      if chat, isAway != wasAway {
        onChat()
      }
      // The server keeps books since not long ago: the account's first device begins its own.
      if isMac, keepsBook, root?.id == identity.id, ring.book == nil {
        beginBook()
      }
      // A comparison with a device no longer waiting ends.
      comparing = comparing.filter { pair in current.waiting.contains { $0.deviceID == pair.key } }
      // A phone that the list doesn't have was in another account as this Mac noted it, and may not be any more. Not one that was taken off, but that
      // this Mac put it back.
      let putBack = readmitted.filter { $0.value == removedByServer[$0.key] }
      membersSentAt = membersSentAt.filter { phone, _ in
        current.removed.contains(phone) && putBack[phone] == nil || current.devices.contains { $0.deviceID == phone }
      }
      sendMembers()
      moved()
      onState(state)
    case let .change(id, number, signed):
      guard number > 0, id == ring.known?.id else { break }
      amend { $0.follow([signed], after: number - 1) }
      // Some before it didn't come.
      if let book = ring.known, number > book.number {
        askChanges()
      }
      moved()
    case let .changes(id, after, last, changes):
      guard last >= 0, changes.count <= Self.mostChanges, let before = ring.known, id == before.id else { break }
      amend {
        $0.follow(changes, after: after)
        $0.isCutOff = changes.isEmpty && after == $0.known?.number && last > after
      }
      guard let book = ring.known else { break }
      // In another account than its own a phone has nothing to say of its book, and hears only until somebody was taken off last.
      isCurrent = last <= book.number && !isAway
      if last < book.number, isInBook, !isAway {
        // A server that was set back to an earlier time has what it lost from here.
        for (index, one) in book.recent.enumerated() where book.number - book.recent.count + index >= last {
          write(.change(book: id, number: book.number - book.recent.count + index + 1, change: one))
        }
      } else if !isCurrent, book.number > before.number {
        askChanges()
      }
      moved()
    case let .people(current):
      people = current
      onState(state)
    case let .invited(email, code, expiresAt):
      invited = (email, code, expiresAt)
      onState(state)
    case let .welcome(_, features, run, keys, peers, admin):
      lostRun = self.run.map { $0 != run } ?? false
      self.run = run
      attempts = 0
      presence = Dictionary(peers.map { ($0.deviceID, $0) }, uniquingKeysWith: { $1 })
      chatSpoken = features.contains("chat")
      keepsBook = features.contains("book")
      welcomed()
      (isCurrent, sent) = (false, nil)
      chatLines = Data()
      chatRun = UUID()
      set(.connected(admin: admin))
      changing.flatMap { outcomes.removeValue(forKey: $0) }?(true)
      keys.forEach(take(note:))
      membersSentAt.removeAll()
      revoked.removeAll()
      readmitted.removeAll()
      putBacks = 0
      retold.removeAll()
      sendKey()
      sendMembers()
      sayPaired()
      pushToken.map { write(.pushToken($0)) }
      activityTokens.values.forEach { write(.activityToken($0)) }
      endedActivities.forEach { write(.activityEnded(activityID: $0)) }
      endedActivities.removeAll()
      memoTold = memoTold.filter(\.value.isTaken)
      askChanges()
      shareMemo()
      sayConfirmed()
      startPing()
    case let .key(signed):
      take(note: signed)
      shareMemo()
    case let .envelope(envelope):
      open(envelope)
    case let .presence(current):
      presence[current.deviceID] = current
      updateReach()
      shareMemo()
      if current.state == .connected {
        sayConfirmed()
      }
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
      if let device = memoTold.first(where: { $0.value.envelope == id })?.key {
        memoTold[device]?.isTaken = true
      }
    // The sender uses iCloud.
    case let .full(id):
      kept.removeAll { $0.id == id }
      memoTold = memoTold.filter { $0.value.envelope != id }
      outcomes.removeValue(forKey: id)?(false)
      settle(id, delivered: false)
    case let .delivered(id):
      kept.removeAll { $0.id == id }
      settle(id, delivered: true)
      if let device = memoTold.first(where: { $0.value.envelope == id })?.key {
        memoTold[device]?.until = .max
      }
    case let .pushed(id):
      outcomes.removeValue(forKey: id)?(true)
    case let .pushFailed(id):
      outcomes.removeValue(forKey: id)?(false)
    default:
      break
    }
  }

  /// Who's in the account that this device was let in to. With a code, or as it starts the account over, it's the first one, and trusts itself; one
  /// that another device let in heard it from that one, whatever the server says.
  private func welcomed() {
    var isFirst = startsOver
    if case .code = join {
      isFirst = true
    }
    (join, startsOver) = (nil, false)
    if isFirst, let publicKey = try? identity.publicIdentity.publicKey {
      root = Root(id: identity.id, publicKey: publicKey)
      if isMac, keepsBook {
        beginBook()
      }
    } else if root == nil, !keepsBook, ring.book == nil {
      root = toldRoot
    }
    toldRoot = nil
    if !isUntold {
      asked = []
    }
  }

  private func beginBook() {
    guard let publicKey = try? identity.publicIdentity.publicKey else { return }
    amend { $0.begin(AccountBook(first: .init(id: identity.id, name: name, publicKey: publicKey, kind: kind), gone: $0.knownGone)) }
    if isConnected {
      askChanges()
    }
  }

  /// It was let in, or is about to be, and nobody told it who else is: the device that let it in does, once both are on.
  private var isUntold: Bool {
    root == nil || isMac && keepsBook && ring.book == nil
  }

  /// One step of comparing digits: as the device asking, with the device of the account that started; as a device of the account,
  /// with a device it started comparing with.
  private func take(_ step: ApprovalStep, from other: UUID) {
    guard let publicKey = try? identity.publicIdentity.publicKey else { return }
    switch step {
    case let .start(otherKey, otherName):
      // Each of the account's devices has its own, and may start it over; the new digits then have to be said to match again.
      guard case .waiting = state, mayCompare else { return }
      Self.compared.add(identity.id)
      let started = Comparing(other: other, otherKey: otherKey, otherName: otherName, nonce: ApprovalStep.nonce(), kind: kind)
      if let index = asked.firstIndex(where: { $0.other == other }) {
        asked[index] = started
      } else {
        if asked.count >= Self.mostAtOnce, let oldest = asked.firstIndex(where: { !$0.confirmed }) {
          asked.remove(at: oldest)
        }
        asked.append(started)
      }
      write(.commit(ApprovalStep.commitment(askerNonce: started.nonce, askerKey: publicKey, approverKey: otherKey)), to: other)
      onState(state)
    case let .commit(commitment):
      guard var started = comparing[other], started.commitment == nil, isConnected, mayCompare else { return }
      Self.compared.add(identity.id)
      started.commitment = commitment
      comparing[other] = started
      write(.nonce(started.nonce), to: other)
    case let .nonce(approverNonce):
      guard case .waiting = state, let index = asked.firstIndex(where: { $0.other == other }), asked[index].digits == nil else { return }
      let started = asked[index]
      asked[index].digits = ApprovalStep.digits(approverNonce: approverNonce, askerNonce: started.nonce, approverKey: started.otherKey, askerKey: publicKey,
                                                askerKind: started.kind ?? kind)
      asked[index].comparison = ApprovalStep.comparison(approverNonce: approverNonce, askerNonce: started.nonce)
      write(.reveal(started.nonce), to: other)
      onState(state)
    case let .reveal(askerNonce):
      // The asker's nonce must be the one it committed to before it heard this device's.
      guard var started = comparing[other], let commitment = started.commitment, started.digits == nil,
            ApprovalStep.commitment(askerNonce: askerNonce, askerKey: started.otherKey, approverKey: publicKey) == commitment else { return }
      started.digits = ApprovalStep.digits(approverNonce: started.nonce, askerNonce: askerNonce, approverKey: publicKey, askerKey: started.otherKey,
                                           askerKind: started.kind ?? .mac)
      started.comparison = ApprovalStep.comparison(approverNonce: started.nonce, askerNonce: askerNonce)
      comparing[other] = started
      onState(state)
    case .confirmed:
      // Already let in, but the word that names the account's first device didn't reach it.
      if comparing[other] == nil, let comparison = ring.answered[other] {
        _ = tell(other, by: comparison)
      }
      guard var started = comparing[other], started.digits != nil, !started.confirmed else { return }
      started.confirmed = true
      comparing[other] = started
      onState(state)
    // Only after this device's person said the digits match: a server in the middle can't put it into an account of its making.
    case let .book(signed):
      guard let started = asked.first(where: { $0.other == other }), started.confirmed, let comparison = started.comparison,
            comparison != toldBy, let own = try? identity.publicIdentity, let approver = try? DevicePublicIdentity(id: other, publicKey: started.otherKey),
            let told = ToldBook.open(signed, own: own, approver: approver, comparison: comparison) else { return }
      toldBy = comparison
      amend { $0.begin(told.book, by: other, in: told.root.id) }
      learn(told.root)
    // It's all there is where the server keeps no book, which its welcome says.
    case let .approved(word):
      guard let started = asked.first(where: { $0.other == other }), started.confirmed,
            let root = try? AccountRoot.open(word, approverKey: started.otherKey), root.deviceID == identity.id else { return }
      toldRoot = Root(id: root.rootID, publicKey: root.publicKey)
    }
  }

  /// Its person said the digits match: said as the connection broke, it may not have come through, and nor may the answer, who's in the
  /// account. That one comes again until this device has it.
  private func sayConfirmed() {
    if case .waiting = state {} else if !isUntold {
      return
    }
    asked.filter(\.confirmed).forEach { write(.confirmed, to: $0.other) }
  }

  private var mayCompare: Bool {
    Self.compared.count(identity.id) < Self.mostComparisons
  }

  private func write(_ step: ApprovalStep, to other: UUID) {
    (try? step.document()).map { write(.exchange(deviceID: other, document: $0)) }
  }

  /// The owner keeps it, with the join, once it hears the state changed.
  private func learn(_ known: Root) {
    root = known
    if !isMac {
      // Whatever a Mac told it of the account before it knew this was lost on it, so it asks once more.
      memoTold = [:]
    }
    if isConnected {
      asked = []
      askChanges()
    }
    moved()
    onState(state)
  }

  private var isInBook: Bool {
    ring.book?.member(identity.id) != nil
  }

  /// Also those of a book that may let this device in again only.
  private func askChanges() {
    guard isConnected, keepsBook, let book = ring.known else { return }
    write(.changesAsked(book: book.id, after: book.number))
  }

  /// The account's book went on, or this device's person wants something of it: who's in is counted anew, and the others hear what's new.
  private func moved() {
    pair()
    advance()
    sift()
    countMembers()
    shareMemo()
    rightTheList()
    // On a phone: which of its Macs were taken off, or are in another account by now.
    if !isMac || !removedPeers().isEmpty {
      onInput()
    }
  }

  /// Who's in says the book, and the server's list follows it. A phone of this computer's that one of the account's devices took off goes back on it when
  /// the book says that this was before the two were paired again, or once that device is out itself: a stolen one does that on the server alone, to keep
  /// the phone from its person. Until then it stays off, as an app from before the book can't do it otherwise. Whoever was taken off goes from the list,
  /// once more if the one that did that was cut off before the server heard: it would get its person's chats. But not a phone that this computer is
  /// just letting in again, or that one has whose app is from before the book.
  private func rightTheList() {
    guard isMac, isCurrent, isInBook, let account, let book = ring.book else { return }
    for case let (phone, by?) in zip(account.removed, account.removedBy ?? []) where !book.gone.filter({ $0 == phone || $0 == by }).isEmpty {
      if ring.isPaired(with: phone), book.member(phone)?.by.contains(identity.id) == true, putBacks < Self.mostPutBacks, putBack(phone) {
        putBacks += 1
      }
    }
    let kept = Set(account.entries.compactMap { try? PairingCodec.decode(ServerMember.self, from: $0.payload) }.filter { book.member($0.macID) == nil }.map(\.phoneID))
    for one in account.devices where book.gone.contains(one.deviceID) && book.member(one.deviceID) == nil && !kept.contains(one.deviceID) && !ring.isPaired(with: one.deviceID)
      && !retold.contains(one.deviceID)
    {
      retold.insert(one.deviceID)
      write(.decide(deviceID: one.deviceID, choice: .remove, entry: nil))
    }
  }

  /// Makes the next change that this device's person wants, one after the other. Another device's may come first: then it's made again, to come
  /// after that one.
  private func advance() {
    if let number = sent, let book = ring.book, book.number >= number {
      sent = nil
    }
    for one in approving.values where ring.book?.has(one.device) == true {
      approving[one.other] = nil
      _ = letIn(one)
    }
    approving = approving.filter { ring.steps.contains(.letIn($0.value.device)) }
    guard sent == nil, isConnected, isCurrent, isInBook, let book = ring.book, let step = ring.steps.first, let signed = try? book.change(step, by: identity) else { return }
    let number = book.number + 1
    sent = number
    write(.change(book: book.id, number: number, change: signed))
    let current = generation
    queue.asyncAfter(deadline: .now() + Self.changeWait) { [weak self] in
      guard let self, current == generation, sent == number else { return }
      sent = nil
      isCurrent = false
      askChanges()
    }
  }

  /// The account's devices, by its book and nothing else, and, on a computer, its fellow computers from it. Their notes are checked again, since
  /// a key note that came first waited for them.
  private func countMembers() {
    let ring = ring
    members = Dictionary(uniqueKeysWithValues: (ring.book?.members ?? []).filter { ring.counts($0.id) || $0.id == identity.id }.map { ($0.id, $0) })
    if isMac {
      computers = members.filter { $0.value.device.kind != .phone && $0.key != identity.id }
    }
    peerKeys = peerKeys.filter { trustedKey(of: $0.key) != nil }
    notes.keys.forEach(verifyNote(of:))
    updateReach()
  }

  /// The key a device's notes and pieces are checked against: a trusted peer's, or, on a computer, a fellow computer's.
  private func trustedKey(of id: UUID) -> Data? {
    peers[id]?.publicKey ?? computers[id]?.device.publicKey
  }

  private func open(_ envelope: ServerFrame.Envelope) {
    let computer = computers[envelope.from]
    guard envelope.to == identity.id, peers[envelope.from] != nil || computer != nil else { return }
    let info = Sealing.envelopeInfo(from: envelope.from, to: envelope.to, id: envelope.id)
    guard let payload = sealing.lazy.compactMap({ try? Sealing.open(envelope.sealed, with: $0.key, info: info) }).first,
          let message = try? LinkMessage.decode(payload) else { return }
    write(.received(id: envelope.id))
    // A fellow computer sends backend calls and their answers, and its memo keys, and nothing else this way.
    if let computer {
      switch message {
      case let .call(signed): take(call: signed, from: computer)
      case let .answer(signed): take(answer: signed, from: computer)
      case let .memoKeys(signed): take(memoKeys: signed, from: computer.id)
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
    case let .memoKeys(signed): take(memoKeys: signed, from: peer.id)
    default: break
    }
  }

  /// A fellow computer's call piece waits for the host part when it checks out against that computer's key and names both; past
  /// what may wait, it's dropped, and the host part fails its call at the gap.
  private func take(call signed: SignedPayload, from computer: AccountBook.Member) {
    guard let piece = try? BackendCall.open(signed, publicKey: computer.device.publicKey), piece.from == computer.id, piece.to == identity.id else { return }
    let size = piece.body?.count ?? 0
    guard callBytes + size <= Self.mostCallBytes, calls.count < 1024 else { return }
    calls.append(piece)
    callBytes += size
    onCalls()
  }

  /// A fellow computer's answer piece waits for whoever called, when it checks out against that computer's key and names both; past
  /// what may wait, it's dropped, and the caller fails its call at the gap.
  private func take(answer signed: SignedPayload, from computer: AccountBook.Member) {
    guard let piece = try? BackendAnswer.open(signed, publicKey: computer.device.publicKey), piece.from == computer.id, piece.to == identity.id else { return }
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
    if let key = trustedKey(of: claimed.deviceID) {
      guard (try? SealingKey.open(signed, publicKey: key)) != nil else { return }
    } else if notes[claimed.deviceID] == nil, notes.count >= Self.mostNotes {
      guard let other = notes.keys.first(where: { trustedKey(of: $0) == nil }) else { return }
      notes[other] = nil
    }
    notes[claimed.deviceID] = signed
    verifyNote(of: claimed.deviceID)
  }

  /// A peer's sealing key counts only once its note checks out against the pairing key its grant names, and a fellow computer's
  /// against the key that the account's book names.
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
    let ended = ring.ended
    // One that was taken off gets none, until it's paired again.
    for (id, peer) in trusted where !ended.contains(id) && membersSentAt[id].map({ now.timeIntervalSince($0) >= 86400 }) ?? true {
      let issuedAt = Self.milliseconds()
      guard let note = try? ServerMember(macID: identity.id, phoneID: id, phoneName: peer.name, phonePublicKey: peer.publicKey, issuedAt: issuedAt,
                                         expiresAt: min(peer.expiresAt, issuedAt + ServerMember.maximumLifetime)).signed(by: identity) else { continue }
      write(.member(note))
      membersSentAt[id] = now
      revoked.remove(id)
    }
    let written = (account?.entries ?? []).compactMap { try? PairingCodec.decode(ServerMember.self, from: $0.payload) }.filter { $0.macID == identity.id }
    for id in Set(membersSentAt.keys).union(written.map(\.phoneID)) where trusted[id] == nil && !revoked.contains(id) {
      write(.revoke(phoneID: id))
      revoked.insert(id)
      membersSentAt[id] = nil
    }
  }

  /// Whether an entry of an account's list is the note by which a computer this phone trusts lets it in.
  private func letsIn(_ entry: SignedPayload) -> Bool {
    guard let note = try? PairingCodec.decode(ServerMember.self, from: entry.payload), note.phoneID == identity.id, let mac = trusted[note.macID] else { return false }
    return (try? ServerMember.open(entry, macPublicKey: mac.publicKey)) != nil
  }

  /// The server's word alone ends no pairing: whoever runs it could end them all, for good.
  private func removedPeers() -> [HelperRemovedPhone] {
    guard isMac else { return [] }
    let (ring, byServer) = (ring, removedByServer)
    return trusted.keys.sorted { $0.uuidString < $1.uuidString }.compactMap { phone in
      let over = ring.pairingsOver(with: phone)
      if !over.isEmpty {
        return HelperRemovedPhone(phoneID: phone, pairings: over.sorted { $0.uuidString < $1.uuidString })
      }
      guard let removedAt = byServer[phone], readmitted[phone] != removedAt else { return nil }
      return HelperRemovedPhone(phoneID: phone, removedAt: removedAt)
    }
  }

  private var removedByServer: [UUID: Int64] {
    Dictionary(zip(account?.removed ?? [], account?.removedAt ?? []), uniquingKeysWith: max)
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
    // The one asking waits on, and its person compares digits again.
    let unsaid = approving.values.map { AccountChange.Step.letIn($0.device) }
    if !unsaid.isEmpty {
      keeper.change { ring in unsaid.forEach { ring.finish($0) } }
    }
    (approving, isCurrent, sent) = ([:], false, nil)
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
    guard leaving == nil else {
      leaving = nil
      return set(.stopped)
    }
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
