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
import Observation
import ShiftingRemote
import ShiftingSync

/// Each paired Mac's Remote server while the app is open: one connection per server, with that server's Macs as its peers. It carries
/// the same frames as the Wi-Fi link, sealed for each Mac, so a tap reaches a Mac on its server in under a second; iCloud carries
/// what it can't, and everything while the app is closed. Macs name their server in iCloud, so there's nothing to type.
@MainActor
@Observable
final class CompanionServer {
  /// Macs reachable through their server now: this phone is connected to it, has the Mac's sealing key, and the server says the
  /// Mac is connected too.
  private(set) var reachableMacs: Set<UUID> = []
  /// Each server a paired Mac names, by address, and whether this phone is connected to it now.
  private(set) var connected: [String: Bool] = [:]

  /// A receipt, projection or snapshot a Mac sent over its server.
  @ObservationIgnored var onMessage: ((UUID, LinkMessage) -> Void)?
  /// Where each Mac's server says it is now, whenever that changes; only Macs on a server this phone is connected to.
  @ObservationIgnored var onPresence: (([UUID: ServerFrame.Presence]) -> Void)?
  /// A server restarted and lost what waited for this phone, so the app reads iCloud again.
  @ObservationIgnored var onLost: (() -> Void)?
  /// A task host of this phone's account handed it a grant that checked out against the account's list, with the server to reach
  /// the host on.
  @ObservationIgnored var onHostGrant: ((PairingGrant, ServerAddress) -> Void)?

  /// A device asking to join this phone's account, on the server where it asks: the six digits once compared, and whether the
  /// device's own person said they match, before this phone may approve it.
  struct Asking: Identifiable, Equatable {
    let id: UUID
    let server: String
    let name: String
    let kind: ServerAccount.Device.Kind
    let address: String?
    let askedAt: Date
    let digits: String?
    let confirmed: Bool
    /// How many devices the account has, once that's the most it can have: none is let in until a Mac removes one.
    let full: Int?
  }

  /// The server chat runs on: the first one a paired Mac names that has chat, whether chat is on or not. It stays while the app is
  /// closed.
  // ponytail: one server's chat; a choice once someone's Macs use two that have it.
  private(set) var chatServer: String?
  /// The servers without chat, as each said when this iPhone was last there.
  private var chatless: Set<String> = []
  @ObservationIgnored private var chat = false
  /// Where chat stands, with what its server said since the last time.
  @ObservationIgnored var onChat: ((HelperChat) -> Void)?

  /// Chat on or off: only its server's connection carries it.
  func update(chat on: Bool) {
    chat = on
    placeChat()
  }

  private func pickChatServer() {
    let named = addresses.keys.sorted()
    let first = named.first { !chatless.contains($0) } ?? named.first
    guard first != chatServer else { return }
    chatServer = first
    chatAccount = first.flatMap { links[$0] }?.currentAccount
    // Another server's people and chats are none of this one's.
    onChat?(HelperChat(state: .off))
  }

  private func placeChat() {
    for (key, link) in links {
      link.update(chat: chat && key == chatServer)
    }
    hearChat()
  }

  private func hearChat() {
    guard chat else {
      onChat?(HelperChat(state: .off))
      return
    }
    onChat?(chatServer.flatMap { links[$0] }?.drainChat(bytes: .max).chat ?? HelperChat(state: .connecting))
  }

  /// Sends one chat frame; false while chat isn't connected.
  func send(chat line: String) -> Bool {
    chatServer.flatMap { links[$0] }?.send(chat: line) ?? false
  }

  /// None of the servers has chat.
  var hasNoChat: Bool {
    chatServer.map(chatless.contains) ?? false
  }

  var chatHost: String? {
    chatServer.flatMap { addresses[$0]?.host }
  }

  /// This phone's account on the server chat runs on, as the server last told it.
  private(set) var chatAccount: ServerAccount?

  /// The devices asking to join this phone's account now.
  private(set) var asking: [Asking] = []
  /// While one of them has no digits yet, looks again.
  @ObservationIgnored private var lookingAgain: Task<Void, Never>?
  /// Each server's address as the paired Macs name it, for a host found there.
  @ObservationIgnored private var addresses: [String: ServerAddress] = [:]
  @ObservationIgnored private var presence: [String: [UUID: ServerFrame.Presence]] = [:]
  @ObservationIgnored private var links: [String: ServerLink] = [:]
  @ObservationIgnored private var reach: [String: Set<UUID>] = [:]
  @ObservationIgnored private var sealingCreatedAt: Date?
  @ObservationIgnored private let socket: @Sendable (URL, String?) -> any ServerSocket
  /// Requests and reads waiting for their answer, by the request ID it carries, with the Mac they went to.
  @ObservationIgnored private var answers: [UUID: (mac: UUID, waiting: CheckedContinuation<SignedPayload?, Never>)] = [:]
  /// Posts waiting to hear whether the server took them.
  @ObservationIgnored private var posts: [UUID: CheckedContinuation<Bool?, Never>] = [:]
  /// The server each paired Mac names, by the address's key.
  @ObservationIgnored private var macServers: [UUID: String] = [:]
  /// How Apple reaches this app, as iOS last gave it: each server gets it, so a Mac's alerts reach the phone while the app is closed.
  @ObservationIgnored var pushToken: ServerFrame.PushToken? {
    didSet {
      links.values.forEach { $0.update(pushToken: pushToken) }
    }
  }

  /// The token iOS gave this app, with its bundle ID and whether this build reaches Apple's development or production push service.
  func adopt(deviceToken: Data) {
    guard let topic = Bundle.main.bundleIdentifier else { return }
    pushToken = ServerFrame.PushToken(token: deviceToken, topic: topic, environment: Self.pushEnvironment)
  }

  private static var pushEnvironment: ServerFrame.PushToken.Environment {
    Bundle.main.object(forInfoDictionaryKey: "ShiftingPushEnvironment") as? String == "production" ? .production : .development
  }

  /// A Live Activity this phone started for a task on a Mac with a server, and its push token once iOS gives one.
  private struct Following {
    let mac: UUID
    let task: String
    let expiresAt: Date
    var token: ServerFrame.ActivityToken?
  }

  @ObservationIgnored private var activities: [UUID: Following] = [:]

  /// A Live Activity started for one of a Mac's tasks: the Mac hears which task it follows, now if it can and again each time it's
  /// newly reachable, until `expiresAt`.
  func follow(activity: UUID, task: String, on mac: UUID, until expiresAt: Date) {
    guard activities[activity] == nil else { return }
    activities[activity] = Following(mac: mac, task: task, expiresAt: expiresAt)
    tellFollows([mac])
  }

  /// iOS gave the activity a push token, or a new one: its Mac's server gets it now and at each welcome.
  func activityToken(_ token: Data, for activity: UUID) {
    guard var following = activities[activity], let bundle = Bundle.main.bundleIdentifier else { return }
    let frame = ServerFrame.ActivityToken(activityID: activity, token: token, topic: bundle + ".push-type.liveactivity", environment: Self.pushEnvironment)
    following.token = frame
    activities[activity] = following
    macServers[following.mac].flatMap { links[$0] }?.update(activityToken: frame)
  }

  /// The activity ended: its server forgets the token.
  // ponytail: one that ends while the app is closed is forgotten when its server's 12 hours run out.
  func activityEnded(_ activity: UUID) {
    guard let following = activities.removeValue(forKey: activity) else { return }
    macServers[following.mac].flatMap { links[$0] }?.endActivity(activity)
  }

  /// Signs, for each of these Macs, which task each of this phone's activities follows; the Mac keeps the newest per activity.
  private func tellFollows(_ macs: Set<UUID>) {
    let now = clock()
    activities = activities.filter { $0.value.expiresAt > now }
    guard let phone = started?.phone, !macs.isEmpty else { return }
    let issuedAt = Int64(now.timeIntervalSince1970 * 1000)
    for (id, following) in activities where macs.contains(following.mac) {
      let expiresAt = min(Int64(following.expiresAt.timeIntervalSince1970 * 1000), issuedAt + ActivityFollow.maximumLifetime)
      guard let link = macServers[following.mac].flatMap({ links[$0] }),
            let signed = try? ActivityFollow(phoneID: phone.id, macID: following.mac, activityID: id, taskID: following.task, issuedAt: issuedAt,
                                             expiresAt: expiresAt).signed(by: phone) else { continue }
      _ = link.send(.activityFollow(signed), to: following.mac)
    }
  }

  /// When each Mac last left this phone's reach through its server: it was there until then.
  @ObservationIgnored private(set) var leftAt: [UUID: Date] = [:]
  @ObservationIgnored private let clock: @MainActor () -> Date
  /// Who this phone is and its sealing keys, from the last start while the app is open; nil once it stops.
  @ObservationIgnored private var started: (phone: DeviceIdentity, sealing: [SealingKeyPair])?

  init(socket: @escaping @Sendable (URL, String?) -> any ServerSocket = { WebSocketTaskSocket(url: $0, pin: $1) },
       clock: @escaping @MainActor () -> Date = { .now })
  {
    self.socket = socket
    self.clock = clock
  }

  /// Connects to the servers the paired Macs name, or follows a change in which Macs or servers there are.
  func start(_ addresses: [UUID: ServerAddress], grants: [PairingGrant], phone: DeviceIdentity, sealing: [SealingKeyPair]) {
    started = (phone, sealing)
    var peers: [String: (address: ServerAddress, macs: [ServerLink.Peer])] = [:]
    for grant in grants where grant.status == .active && grant.phoneID == phone.id {
      guard let address = addresses[grant.macID] else { continue }
      let peer = ServerLink.Peer(id: grant.macID, name: grant.macName, publicKey: grant.macPublicKey, grants: [grant.grantID], expiresAt: grant.expiresAt)
      peers[Self.key(address), default: (address, [])].macs.append(peer)
    }
    // The account's first device, as a paired Mac's signed address names it: what a host's grant is checked against.
    let roots = Dictionary(addresses.values.compactMap { address in address.root.map { (Self.key(address), $0) } }, uniquingKeysWith: { first, _ in first })
    self.addresses = peers.mapValues(\.address)
    macServers = Dictionary(peers.flatMap { key, server in server.macs.map { ($0.id, key) } }, uniquingKeysWith: { $1 })
    for (key, link) in links where peers[key] == nil {
      link.stop()
      links[key] = nil
      reach[key] = nil
      connected[key] = nil
      if presence.removeValue(forKey: key) != nil {
        publishPresence()
      }
    }
    pickChatServer()
    let renewed = sealing.first?.createdAt != sealingCreatedAt
    sealingCreatedAt = sealing.first?.createdAt
    // A device asking to join shows it as the one comparing digits: the name this phone paired with, as the account's list has it.
    let name = grants.first { $0.phoneID == phone.id }?.phoneName ?? ""
    for (key, server) in peers {
      if let link = links[key] {
        if renewed {
          link.update(sealing: sealing)
        }
        link.trust(server.macs)
        roots[key].map(link.update(root:))
        continue
      }
      let link = ServerLink(host: server.address.host, name: name, identity: phone, isMac: false, sealing: sealing, pin: server.address.pin, root: roots[key],
                            chat: chat && key == chatServer, socket: socket,
                            onState: { [weak self] state in Self.main { self?.changed(key, state: state) } },
                            onMessage: { [weak self] mac, message in Self.main { self?.received(message, from: mac) } },
                            onReach: { [weak self] macs in Self.main { self?.reached(key, macs) } },
                            onPresence: { [weak self] seen in Self.main { self?.saw(key, seen) } },
                            onCaughtUp: {
                              [weak self] lost in if lost {
                                Self.main { self?.onLost?() }
                              }
                            },
                            onGrant: { [weak self] host, signed in Self.main { self?.granted(key, host: host, signed: signed) } },
                            onChat: { [weak self] in
                              Self.main {
                                if self?.chatServer == key {
                                  self?.hearChat()
                                }
                              }
                            })
      link.trust(server.macs)
      link.update(pushToken: pushToken)
      for following in activities.values where macServers[following.mac] == key {
        following.token.map(link.update(activityToken:))
      }
      link.start()
      links[key] = link
      connected[key] = false
    }
    placeChat()
  }

  /// The app left the foreground: every server connection closes until it's back.
  /// A refresh read where the Macs' servers are now: while the app is open, they're followed at once, not at the next start.
  func follow(_ addresses: [UUID: ServerAddress], grants: [PairingGrant]) {
    guard let started else { return }
    start(addresses, grants: grants, phone: started.phone, sealing: started.sealing)
  }

  func stop() {
    started = nil
    for link in links.values {
      link.stop()
    }
    links = [:]
    reach = [:]
    connected = [:]
    asking = []
    lookingAgain?.cancel()
    reachable([])
    if !presence.isEmpty {
      presence = [:]
      publishPresence()
    }
    sealingCreatedAt = nil
    hearChat()
    for id in answers.keys {
      answer(id, with: nil)
    }
    for id in posts.keys {
      finish(id, taken: false)
    }
  }

  /// Sends a frame to a Mac reachable through its server, answered or not; false when it isn't reachable.
  func send(_ message: LinkMessage, to macID: UUID) -> Bool {
    guard reachableMacs.contains(macID), let (key, _) = reach.first(where: { $0.value.contains(macID) }) else { return false }
    return links[key]?.send(message, to: macID) == true
  }

  /// Hands a request to the server of a Mac that isn't connected, which keeps it until the Mac is back; true once the server took
  /// it. False when the server turned it down or doesn't answer in time, which it may still have. Nil when nothing left this phone:
  /// it isn't on that server or has no sealing key for the Mac yet.
  func post(_ message: LinkMessage, to macID: UUID, timeout: Duration = .seconds(2)) async -> Bool? {
    guard let key = macServers[macID], connected[key] == true, let link = links[key] else { return nil }
    let id = UUID()
    return await withCheckedContinuation { continuation in
      posts[id] = continuation
      guard link.send(message, to: macID, taken: { [weak self] taken in Self.main { self?.finish(id, taken: taken) } }) else {
        return finish(id, taken: nil)
      }
      Task { [weak self] in
        try? await Task.sleep(for: timeout)
        self?.finish(id, taken: false)
      }
    }
  }

  /// Sends a request or read and waits for the Mac's signed answer carrying `id`: nil when the Mac isn't reachable, is away, or
  /// doesn't answer in time, and the caller then uses iCloud. The caller still checks the answer against the Mac's key.
  func exchange(_ message: LinkMessage, to macID: UUID, answer id: UUID, timeout: Duration) async -> SignedPayload? {
    guard reachableMacs.contains(macID), let (key, _) = reach.first(where: { $0.value.contains(macID) }), links[key]?.send(message, to: macID) == true
    else { return nil }
    return await withCheckedContinuation { continuation in
      answer(id, with: nil)
      answers[id] = (macID, continuation)
      Task { [weak self] in
        try? await Task.sleep(for: timeout)
        self?.answer(id, with: nil)
      }
    }
  }

  private func changed(_ key: String, state: ServerLink.State) {
    guard links[key] != nil else { return }
    connected[key] = if case .connected = state {
      true
    } else {
      false
    }
    // Once on its server, each Mac there hears which task this phone's activities follow; the server keeps it for one that's away.
    if connected[key] == true {
      tellFollows(Set(macServers.filter { $0.value == key }.keys))
    }
    if let link = links[key], let account = link.currentAccount {
      if chatless.contains(key) == link.hasChat {
        chatless.formSymmetricDifference([key])
        pickChatServer()
        placeChat()
      }
      if key == chatServer, account != chatAccount {
        chatAccount = account
      }
    }
    lookForAsking()
  }

  /// The devices asking to join, from each server's word on the account, with the digits this phone compared; it compares with
  /// each, as the account's Macs do while their settings show it, unless the account has all the devices it can.
  private func lookForAsking() {
    var now: [Asking] = []
    for (key, link) in links {
      guard let account = link.currentAccount else { continue }
      let full = account.mostDevices.flatMap { account.devices.count < $0 ? nil : $0 }
      for waiting in account.waiting {
        if full == nil {
          _ = link.compare(waiting.deviceID)
        }
        let digits = link.compared(waiting.deviceID)
        now.append(Asking(id: waiting.deviceID, server: key, name: waiting.name, kind: waiting.kind, address: waiting.address,
                          askedAt: Date(milliseconds: waiting.askedAt), digits: digits?.digits, confirmed: digits?.confirmed ?? false, full: full))
      }
    }
    now.sort { $0.askedAt < $1.askedAt }
    if asking != now {
      asking = now
    }
    lookingAgain?.cancel()
    guard now.contains(where: { $0.digits == nil && $0.full == nil }) else { return }
    lookingAgain = Task { [weak self] in
      try? await Task.sleep(for: .seconds(1))
      guard !Task.isCancelled else { return }
      self?.lookForAsking()
    }
  }

  /// Lets a device asking to join in, once its person said the digits match; false when it can't be now.
  func approve(_ device: Asking) -> Bool {
    links[device.server]?.approve(device.id) ?? false
  }

  func decline(_ device: Asking) -> Bool {
    links[device.server]?.decide(device.id, .decline) ?? false
  }

  /// A host's grant, taken only when the host is in the account's list, checked back to the first device a paired Mac names, and
  /// the grant is this host's for this phone.
  private func granted(_ key: String, host: UUID, signed: SignedPayload) {
    guard let link = links[key], let phone = started?.phone, let root = link.currentRoot, let account = link.currentAccount,
          let address = addresses[key] else { return }
    let now = Int64(clock().timeIntervalSince1970 * 1000)
    guard let member = AccountList.verify(rootID: root.id, rootKey: root.publicKey, entries: account.entries, now: now)[host],
          member.kind == .mac, let hostIdentity = try? DevicePublicIdentity(id: host, publicKey: member.publicKey),
          let grant = try? signed.verifiedGrant(mac: hostIdentity, phone: phone.publicIdentity, accountScope: PairingAccount.scope(hostID: host), now: now)
    else { return }
    onHostGrant?(grant, ServerAddress(macID: host, host: address.host, pin: address.pin, root: root, issuedAt: now, expiresAt: grant.expiresAt))
  }

  private func received(_ message: LinkMessage, from macID: UUID) {
    switch message {
    case let .receipt(signed):
      if !answer((try? RequestReceipt.decode(signed.payload))?.requestID, with: signed) {
        onMessage?(macID, message)
      }
    case let .projection(signed):
      if !answer((try? ReadProjection.decode(signed.payload))?.requestID, with: signed) {
        onMessage?(macID, message)
      }
    case .snapshot: onMessage?(macID, message)
    default: break
    }
  }

  private func reached(_ key: String, _ macs: Set<UUID>) {
    guard let link = links[key] else { return }
    // A Mac newly reachable hears which alerts this phone wants pushed; it pushes none until it does.
    tellAlertKinds(macs.subtracting(reach[key] ?? []), on: link)
    tellFollows(macs.subtracting(reach[key] ?? []))
    reach[key] = macs
    reachable(reach.values.reduce(into: []) { $0.formUnion($1) })
    // A Mac the server just said is away answers nothing: its waiting requests go by iCloud now.
    for (id, waiting) in answers where !reachableMacs.contains(waiting.mac) {
      answer(id, with: nil)
    }
  }

  /// Settings › Notifications changed: every Mac on a server hears the kinds now wanted.
  func tellAlertKinds() {
    for (key, macs) in reach {
      links[key].map { tellAlertKinds(macs, on: $0) }
    }
  }

  private func tellAlertKinds(_ macs: Set<UUID>, on link: ServerLink) {
    guard let phone = started?.phone, !macs.isEmpty,
          let signed = try? AlertKinds(phoneID: phone.id, kinds: PhoneAlerts.enabledKinds(), issuedAt: Int64(clock().timeIntervalSince1970 * 1000))
            .signed(by: phone) else { return }
    for mac in macs {
      _ = link.send(.alertKinds(signed), to: mac)
    }
  }

  private func reachable(_ macs: Set<UUID>) {
    let now = clock()
    for mac in reachableMacs.subtracting(macs) {
      leftAt[mac] = now
    }
    reachableMacs = macs
  }

  private func saw(_ key: String, _ current: [UUID: ServerFrame.Presence]) {
    guard links[key] != nil else { return }
    presence[key] = current
    publishPresence()
  }

  private func publishPresence() {
    onPresence?(presence.values.reduce(into: [:]) { $0.merge($1) { $1 } })
  }

  private func finish(_ id: UUID, taken: Bool?) {
    posts.removeValue(forKey: id)?.resume(returning: taken)
  }

  @discardableResult
  private func answer(_ id: UUID?, with signed: SignedPayload?) -> Bool {
    guard let id, let waiting = answers.removeValue(forKey: id) else { return false }
    waiting.waiting.resume(returning: signed)
    return true
  }

  /// The address as people share it, which also tells servers apart.
  static func key(_ address: ServerAddress) -> String {
    address.pin.map { "\(address.host) · \($0.prefix(4))-\($0.dropFirst(4).prefix(4))" } ?? address.host
  }

  /// A server connection's events arrive on its own queue; they're handled on the main actor, in order.
  private nonisolated static func main(_ work: @escaping @MainActor @Sendable () -> Void) {
    DispatchQueue.main.async { MainActor.assumeIsolated(work) }
  }
}
