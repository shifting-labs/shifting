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
import Network
import Observation
import os
import ShiftingSync

/// One way to a Mac's link: TLS through Network in the app, a stand-in in tests.
@MainActor
protocol LinkChannel: AnyObject {
  func send(_ frame: Data)
  func cancel()
}

/// How a Mac is reached now, as Settings, the Mac's page and the Mac picker say it.
enum LinkRoute: Equatable {
  /// The app just opened and the link may still come up, so for 2 s nothing says iCloud.
  case looking
  case link
  /// The link dropped and is trying again; meanwhile a tap goes by iCloud.
  case reconnecting
  case iCloud
  /// Not on the link, but its Remote server reaches it.
  case server

  /// A tap goes straight to the Mac, by the link or its server, rather than waiting in iCloud.
  var isDirect: Bool {
    self == .link || self == .server
  }
}

/// The same-Wi-Fi link to each paired Mac while the app is open. It finds a Mac by its Bonjour tag, opens TLS 1.3, and trusts the
/// link only after the Mac's signed welcome; iCloud carries whatever the link can't, and everything while the app is closed.
@MainActor
@Observable
final class CompanionLink {
  /// Local Network is off for Shifting in Settings, so every Mac stays on iCloud.
  private(set) var isDenied = false
  /// Macs whose welcome checked out; sends to them go by the link.
  private(set) var linkedMacs: Set<UUID> = []
  /// When each Mac last left the link: it was there until then.
  @ObservationIgnored private(set) var leftAt: [UUID: Date] = [:]
  @ObservationIgnored private let clock: @MainActor () -> Date
  /// Paired Macs Bonjour shows on this network now.
  private(set) var foundMacs: Set<UUID> = []
  /// The user said Continue to the Local Network explainer, after pairing or on a Mac's page. Until then the app never looks for
  /// Macs, so iOS never asks.
  private(set) var isAsked: Bool
  /// Each Mac's route as shown. It changes at most once every 2 s, so it never flashes between the link and iCloud.
  private(set) var routes: [UUID: LinkRoute] = [:]
  /// The app opened, or the link started looking, under 2 s ago: a Mac not linked yet reads as looking.
  private(set) var isLooking = false

  /// A receipt, projection or snapshot a verified Mac sent.
  @ObservationIgnored var onMessage: ((UUID, LinkMessage) -> Void)?
  /// A verified link dropped, as when its Mac removes this iPhone or goes to sleep.
  @ObservationIgnored var onLost: ((UUID) -> Void)?
  @ObservationIgnored private var browser: NWBrowser?
  @ObservationIgnored private var phone: DeviceIdentity?
  @ObservationIgnored private var grants: [UUID: PairingGrant] = [:]
  @ObservationIgnored private var endpoints: [UUID: NWEndpoint] = [:]
  @ObservationIgnored private var links: [UUID: Link] = [:]
  @ObservationIgnored private var failures: [UUID: Int] = [:]
  /// Requests and reads waiting for their answer, by the request ID it carries.
  @ObservationIgnored private var answers: [UUID: CheckedContinuation<SignedPayload?, Never>] = [:]
  @ObservationIgnored private let log = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Link")
  @ObservationIgnored private let defaults: UserDefaults
  /// Macs whose verified link dropped, until it comes back or the next try fails.
  @ObservationIgnored private var reconnecting: Set<UUID> = []
  @ObservationIgnored private var changedAt: [UUID: Date] = [:]
  @ObservationIgnored private var settling: Set<UUID> = []
  @ObservationIgnored private var lookedAt: Date?

  static let askedKey = "linkAsked"

  init(defaults: UserDefaults = .standard, clock: @escaping @MainActor () -> Date = { .now }) {
    self.defaults = defaults
    self.clock = clock
    isAsked = defaults.bool(forKey: Self.askedKey)
  }

  private final class Link {
    let channel: LinkChannel
    var frames = LinkFrames()
    var session: LinkClientSession?

    init(channel: LinkChannel) {
      self.channel = channel
    }
  }

  /// The route a Mac shows: settled once it has one, until then what the link knows now.
  func route(_ macID: UUID) -> LinkRoute {
    routes[macID] ?? raw(macID)
  }

  /// The user agreed to look for Macs on this network; the next start asks iOS.
  func allow() {
    defaults.set(true, forKey: Self.askedKey)
    isAsked = true
  }

  /// The app came to the front: for 2 s, while the link comes up, a Mac reads as looking.
  func opening() {
    guard isAsked, !isDenied else { return }
    look()
  }

  /// Looks for the paired Macs, or follows a change in which are paired. The first look asks for Local Network access.
  func start(grants: [PairingGrant], phone: DeviceIdentity, browse: Bool = true) {
    self.phone = phone
    self.grants = Dictionary(grants.filter { $0.status == .active && $0.phoneID == phone.id }.map { ($0.macID, $0) }) { first, _ in first }
    for macID in links.keys where self.grants[macID] == nil {
      drop(macID)
    }
    defer { settleAll() }
    guard browse, !self.grants.isEmpty, browser == nil else { return connectFound() }
    // Opening the app already looked; looking again later would read looking, iCloud, looking.
    if lookedAt == nil {
      look()
    }
    let browser = NWBrowser(for: .bonjourWithTXTRecord(type: LinkProtocol.serviceType, domain: nil), using: NWParameters())
    browser.stateUpdateHandler = { [weak self] state in
      MainActor.assumeIsolated { self?.browsing(state) }
    }
    browser.browseResultsChangedHandler = { [weak self] results, _ in
      MainActor.assumeIsolated { self?.found(results) }
    }
    browser.start(queue: .main)
    self.browser = browser
  }

  /// The app left the foreground: every link closes and iCloud carries everything until it comes back.
  func stop() {
    browser?.cancel()
    browser = nil
    for macID in links.keys {
      drop(macID)
    }
    endpoints = [:]
    failures = [:]
    phone = nil
    for id in answers.keys {
      answer(id, with: nil)
    }
    // The next open starts over from looking.
    foundMacs = []
    reconnecting = []
    routes = [:]
    changedAt = [:]
    isLooking = false
    lookedAt = nil
  }

  /// The app left the foreground. On the way back iOS shows it a moment before it opens, so until then a Mac reads as
  /// looking, not iCloud then the link.
  func leave() {
    stop()
    isLooking = isAsked && !isDenied
  }

  /// False unless this Mac's link is verified; the caller then uses iCloud.
  @discardableResult
  func send(_ message: LinkMessage, to macID: UUID) -> Bool {
    guard linkedMacs.contains(macID), let link = links[macID], let frame = try? LinkFrames.encode(message) else { return false }
    link.channel.send(frame)
    return true
  }

  /// Sends a request or read and waits for the Mac's signed answer carrying `id`: nil when there is no link or no answer in time,
  /// and the caller then uses iCloud. The caller still checks the answer against the Mac's key.
  func exchange(_ message: LinkMessage, to macID: UUID, answer id: UUID, timeout: Duration = .seconds(2)) async -> SignedPayload? {
    guard send(message, to: macID) else { return nil }
    return await withCheckedContinuation { continuation in
      answer(id, with: nil)
      answers[id] = continuation
      Task { [weak self] in
        try? await Task.sleep(for: timeout)
        self?.answer(id, with: nil)
      }
    }
  }

  /// A channel to this Mac, from Bonjour or from a test.
  func attach(_ channel: LinkChannel, to macID: UUID) {
    drop(macID)
    links[macID] = Link(channel: channel)
  }

  /// TLS is up and showed this certificate; the link waits for the Mac's challenge.
  func opened(_ channel: LinkChannel, to macID: UUID, certificate: Data) {
    guard let link = current(channel, macID) else { return }
    guard let grant = grants[macID], let phone, let session = try? LinkClientSession(grant: grant, phone: phone, certificate: certificate) else {
      return failed(channel, to: macID)
    }
    link.session = session
  }

  func received(_ data: Data, on channel: LinkChannel, from macID: UUID) {
    guard let link = current(channel, macID) else { return }
    do {
      for message in try link.frames.receive(data) {
        guard var session = link.session else { throw LinkError.invalidFrame }
        let reply = try session.receive(message)
        let verified = session.isVerified && link.session?.isVerified == false
        link.session = session
        if let reply {
          try link.channel.send(LinkFrames.encode(reply))
        }
        if verified {
          link.frames.limit = LinkProtocol.maximumFrameBytes
          failures[macID] = nil
          linkedMacs.insert(macID)
          reconnecting.remove(macID)
          settle(macID)
        }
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
    } catch {
      failed(channel, to: macID)
    }
  }

  /// The link broke or was refused: iCloud carries this Mac, and the link tries again after 1, 2, 4… up to 30 seconds.
  func failed(_ channel: LinkChannel, to macID: UUID) {
    guard current(channel, macID) != nil else { return }
    // A verified link that drops says it is reconnecting; a try that fails after that leaves the Mac on iCloud.
    let verified = linkedMacs.contains(macID)
    if verified {
      reconnecting.insert(macID)
    } else {
      reconnecting.remove(macID)
    }
    drop(macID)
    settle(macID)
    if verified {
      onLost?(macID)
    }
    guard phone != nil else { return }
    let count = (failures[macID] ?? 0) + 1
    failures[macID] = count
    Task { [weak self] in
      try? await Task.sleep(for: .seconds(min(30, 1 << min(count - 1, 5))))
      guard let self, phone != nil, links[macID] == nil, let endpoint = endpoints[macID] else { return }
      connect(macID, endpoint)
    }
  }

  @discardableResult
  private func answer(_ id: UUID?, with signed: SignedPayload?) -> Bool {
    guard let id, let waiting = answers.removeValue(forKey: id) else { return false }
    waiting.resume(returning: signed)
    return true
  }

  private func current(_ channel: LinkChannel, _ macID: UUID) -> Link? {
    links[macID].flatMap { $0.channel === channel ? $0 : nil }
  }

  private func browsing(_ state: NWBrowser.State) {
    switch state {
    case let .waiting(error), let .failed(error):
      if case let .dns(code) = error, code == DNSServiceErrorType(kDNSServiceErr_PolicyDenied) {
        isDenied = true
        settleAll()
      }
      if case .failed = state {
        log.error("Looking for Macs on this network stopped: \(String(describing: error), privacy: .public)")
        browser?.cancel()
        browser = nil
      }
    case .ready:
      isDenied = false
      settleAll()
    default:
      break
    }
  }

  private func found(_ results: Set<NWBrowser.Result>) {
    var found: [UUID: NWEndpoint] = [:]
    for result in results {
      guard case let .bonjour(record) = result.metadata, let tag = record["m"],
            let macID = grants.keys.first(where: { LinkProtocol.macTag($0) == tag }) else { continue }
      found[macID] = result.endpoint
    }
    endpoints = found
    foundMacs = Set(found.keys)
    // A Mac gone from this network is not coming back by the link soon.
    for macID in reconnecting where found[macID] == nil {
      reconnecting.remove(macID)
      settle(macID)
    }
    connectFound()
  }

  private func connectFound() {
    for (macID, endpoint) in endpoints where links[macID] == nil && grants[macID] != nil {
      connect(macID, endpoint)
    }
  }

  private func connect(_ macID: UUID, _ endpoint: NWEndpoint) {
    let channel = NetworkLinkChannel(endpoint: endpoint)
    attach(channel, to: macID)
    channel.start(macID: macID, link: self)
  }

  private func drop(_ macID: UUID) {
    links.removeValue(forKey: macID)?.channel.cancel()
    if linkedMacs.remove(macID) != nil {
      leftAt[macID] = clock()
    }
  }

  private func look() {
    let started = Date.now
    lookedAt = started
    isLooking = true
    Task { [weak self] in
      try? await Task.sleep(for: .seconds(2))
      guard let self, lookedAt == started else { return }
      isLooking = false
      settleAll()
    }
  }

  private func raw(_ macID: UUID) -> LinkRoute {
    if linkedMacs.contains(macID) {
      return .link
    }
    if reconnecting.contains(macID) {
      return .reconnecting
    }
    return isLooking && !isDenied ? .looking : .iCloud
  }

  /// Shows a Mac's route now, or once 2 s have passed since it last changed; leaving "looking" may come at once.
  private func settle(_ macID: UUID) {
    let next = raw(macID)
    guard routes[macID] != next else { return }
    let wait = changedAt[macID].map { 2 - clock().timeIntervalSince($0) } ?? 0
    if wait <= 0 || routes[macID] == nil || routes[macID] == .looking {
      routes[macID] = next
      changedAt[macID] = clock()
    } else if settling.insert(macID).inserted {
      Task { [weak self] in
        try? await Task.sleep(for: .seconds(wait))
        self?.settling.remove(macID)
        self?.settle(macID)
      }
    }
  }

  private func settleAll() {
    for macID in grants.keys {
      settle(macID)
    }
  }
}

/// A Mac's link over TLS 1.3, on the main queue so its events reach `CompanionLink` in order.
@MainActor
private final class NetworkLinkChannel: LinkChannel {
  private final class Certificate: @unchecked Sendable {
    private let lock = NSLock()
    private var hash: Data?

    var value: Data? {
      lock.withLock { hash }
    }

    func set(_ value: Data) {
      lock.withLock { hash = value }
    }
  }

  private let connection: NWConnection
  private let certificate = Certificate()

  init(endpoint: NWEndpoint) {
    let certificate = certificate
    connection = NWConnection(to: endpoint, using: LinkTLS.clientParameters { certificate.set($0) })
  }

  func start(macID: UUID, link: CompanionLink) {
    let certificate = certificate
    connection.stateUpdateHandler = { [weak self, weak link] state in
      MainActor.assumeIsolated {
        guard let self, let link else { return }
        switch state {
        case .ready:
          if let hash = certificate.value {
            link.opened(self, to: macID, certificate: hash)
          } else {
            link.failed(self, to: macID)
          }
        case .waiting, .failed: link.failed(self, to: macID)
        default: break
        }
      }
    }
    connection.start(queue: .main)
    receive(macID: macID, link: link)
  }

  func send(_ frame: Data) {
    connection.send(content: frame, completion: .idempotent)
  }

  func cancel() {
    connection.stateUpdateHandler = nil
    connection.cancel()
  }

  private func receive(macID: UUID, link: CompanionLink) {
    connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { [weak self, weak link] data, _, complete, error in
      MainActor.assumeIsolated {
        guard let self, let link else { return }
        if let data, !data.isEmpty {
          link.received(data, on: self, from: macID)
        }
        if complete || error != nil {
          link.failed(self, to: macID)
        } else {
          self.receive(macID: macID, link: link)
        }
      }
    }
  }
}
