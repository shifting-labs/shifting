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

/// How a computer reaches its phones through its Remote server, the part a Mac and a task host share: the server it's set to and
/// the join under way, the phones its grants trust, its state for the settings page, and alerts pushed through Apple. Its owner, an
/// actor, calls it from its own isolation only.
public final class ServerPath {
  /// The server a computer uses, kept so a restart goes on: its address and the key it pins, who asks, and the join still under
  /// way.
  public struct Settings: Codable, Equatable, Sendable {
    public var host: String
    /// The server's key hash in hex: the address's fingerprint at first, the whole hash once the server answered on it.
    public var pin: String?
    public var email: String
    public var name: String
    /// The setup code or the ask, until the server welcomes this computer.
    public var join: ServerLink.Join?
  }

  /// The connection while one runs.
  public private(set) var link: ServerLink?
  /// Phone access is on, so a server that is set runs; nil until a turn after the owner starts says which.
  public private(set) var serving: Bool?
  private var peers: [ServerLink.Peer] = []
  private var sealingCreatedAt: Date?
  /// Where the connection goes, when not at the server's own address.
  private let endpoint: URL?
  private let load: @Sendable () -> Settings?
  private let save: @Sendable (Settings?) -> Void
  private let signed: SignedFiles
  private let onInput: @Sendable () -> Void
  private let onServerLost: @Sendable () -> Void
  private let onChange: @Sendable () -> Void

  /// `load` and `save` keep the settings; `signed` keeps what phones signed. `onInput` hears that work or a phone arrived,
  /// `onServerLost` that the server restarted and lost what waited, and `onChange` that the connection's state changed, after
  /// which the owner calls `changed()`. `endpoint` is where a task host reaches its server inside Docker's network.
  public init(endpoint: URL? = nil, load: @escaping @Sendable () -> Settings?, save: @escaping @Sendable (Settings?) -> Void, signed: SignedFiles,
              onInput: @escaping @Sendable () -> Void, onServerLost: @escaping @Sendable () -> Void, onChange: @escaping @Sendable () -> Void)
  {
    self.endpoint = endpoint
    self.load = load
    self.save = save
    self.signed = signed
    self.onInput = onInput
    self.onServerLost = onServerLost
    self.onChange = onChange
  }

  public var settings: Settings? {
    load()
  }

  /// Phone access is on: the phones the active grants name are trusted, and a server that is set may run.
  public func trust(_ grants: [PairingGrant], now: Int64) {
    peers = Dictionary(grouping: grants.filter { $0.status == .active && $0.expiresAt > now }, by: \.phoneID).compactMap { phone, grants in
      grants.first.map { ServerLink.Peer(id: phone, publicKey: $0.phonePublicKey, grants: Set(grants.map(\.grantID)), expiresAt: grants.map(\.expiresAt).max() ?? $0.expiresAt) }
    }
    serving = true
  }

  /// Keeps the server running for the trusted phones; a weekly new sealing key goes to the server too.
  public func serve(identity: DeviceIdentity, keys: [SealingKeyPair]) {
    guard let settings else { return }
    if let link {
      if keys.first?.createdAt != sealingCreatedAt {
        link.update(sealing: keys)
      }
      sealingCreatedAt = keys.first?.createdAt
      link.trust(peers)
    } else {
      start(settings, identity: identity, keys: keys)
    }
  }

  /// A new server, joined by setting up as its admin or by asking, or none: this computer leaves the old one first. While phone
  /// access is off, the new one waits for it; while it's on, the owner starts it.
  public func configure(host: String?, fingerprint: String?, setupCode: String?, email: String?, name: String?) {
    guard let host, let email, let name else {
      link?.leave()
      link = nil
      save(nil)
      return
    }
    stop()
    save(Settings(host: host, pin: fingerprint?.replacingOccurrences(of: "-", with: ""), email: email, name: name,
                  join: setupCode.map { .setup(code: $0, email: email, name: name) } ?? .ask(email: email, name: name, again: true)))
  }

  public func start(_ settings: Settings, identity: DeviceIdentity, keys: [SealingKeyPair]) {
    let started = ServerLink(host: settings.host, endpoint: endpoint, identity: identity, isMac: true, sealing: keys, join: settings.join, pin: settings.pin,
                             onInput: onInput, onState: { [onChange] _ in onChange() },
                             // The owner learns a phone is on the server, and sends it each change while it is.
                             onReach: { [onInput] _ in onInput() },
                             onCaughtUp: {
                               [onServerLost] lost in if lost {
                                 onServerLost()
                               }
                             },
                             onAlertKinds: { [signed] in signed.save($0, as: SignedFiles.alertKinds) },
                             // The owner reads the follows in its next turn, so a new activity gets its first state at once.
                             onFollows: { [signed, onInput] in
                               signed.save($0, as: SignedFiles.follows)
                               onInput()
                             })
    started.trust(peers)
    started.restore(alertKinds: signed.load(SignedFiles.alertKinds))
    started.restore(follows: signed.load(SignedFiles.follows))
    started.start()
    link = started
    sealingCreatedAt = keys.first?.createdAt
  }

  /// Keeps the join and the pinned key as they stand, so a restart goes on from there.
  public func changed() {
    guard let link, var settings, settings.host == link.host else { return }
    let before = settings
    settings.join = link.currentJoin
    settings.pin = link.currentPin
    if settings != before {
      save(settings)
    }
  }

  /// Stops the connection; what it's set to stays, so it starts again with phone access.
  public func stop() {
    link?.stop()
    link = nil
  }

  /// Phone access is off: the server waits for it.
  public func pause() {
    serving = false
    stop()
  }

  public func status() -> HelperServerStatus? {
    guard let settings else { return nil }
    let fingerprint = settings.pin.map { "\($0.prefix(4))-\($0.dropFirst(4).prefix(4))" }
    let setup = if case .setup = settings.join {
      true
    } else {
      false
    }
    var status = HelperServerStatus(host: settings.host, fingerprint: fingerprint, email: settings.email, name: settings.name, setup: setup)
    switch link?.currentState ?? .stopped {
    // Just after the owner starts, it doesn't know yet whether phone access is on.
    case .stopped: status.state = serving == false ? "paused" : "connecting"
    case let .connecting(nextTry):
      status.state = "connecting"
      status.nextTryAt = nextTry.map { Int64($0.timeIntervalSince1970 * 1000) }
    case let .waiting(code, expiresAt):
      status.state = "waiting"
      status.requestCode = code
      status.expiresAt = expiresAt
    case let .connected(admin):
      status.state = "connected"
      status.admin = admin
      status.roster = admin ? link?.currentRoster : nil
    case let .answered(answer): status.state = answer.rawValue
    case .wrongKey: status.state = "wrongKey"
    case let .refused(code):
      status.state = "refused"
      status.closeCode = code
    }
    return status
  }

  /// Pushes each new alert, sealed and signed, to each phone on the server that said it wants its kind, and waits for Apple's
  /// answers, at most 3 s: the alerts iCloud still carries.
  public static func push(_ alerts: [PhoneAlerts.Alert], via server: ServerLink?, projection: SnapshotProjection, name: String,
                          identity: DeviceIdentity, now: Int64) async -> [PhoneAlerts.Alert]
  {
    guard let server, !alerts.isEmpty else { return alerts }
    let kinds = Dictionary(uniqueKeysWithValues: server.currentPeers.map { ($0, server.wantedKinds(of: $0)) })
    var pushes: [(key: PhoneAlerts.Pushed, message: LinkMessage, expiresAt: Int64)] = []
    for alert in alerts {
      for (phone, wanted) in kinds where wanted?.contains(alert.kind) == true {
        let note = MacAlert(macID: identity.id, phoneID: phone, alertID: alert.id, kind: alert.kind, label: alert.label, macName: name,
                            content: AlertContent.make(alertID: alert.id, snapshot: projection, now: now), expiresAt: alert.expiresAt)
        if let signed = try? note.signed(by: identity) {
          pushes.append((PhoneAlerts.Pushed(alertID: alert.id, phone: phone), .alert(signed), alert.expiresAt))
        }
      }
    }
    let pushed = await withTaskGroup(of: PhoneAlerts.Pushed?.self) { group in
      for push in pushes {
        group.addTask { await server.push(push.message, to: push.key.phone, expiresAt: push.expiresAt) ? push.key : nil }
      }
      return await group.reduce(into: Set<PhoneAlerts.Pushed>()) { all, next in
        if let next {
          all.insert(next)
        }
      }
    }
    return PhoneAlerts.forCloud(alerts, kinds: kinds, pushed: pushed)
  }
}

/// What phones signed that a restarted computer needs before they next open the app: the alert kinds each phone wants pushed, and
/// the Live Activities following its tasks. Each is checked against its phone's key again when it's read back.
public struct SignedFiles: Sendable {
  public static let alertKinds = "alert-kinds.json"
  public static let follows = "activity-follows.json"

  /// A folder only this user reads.
  private let folder: URL

  public init(folder: URL) {
    self.folder = folder
  }

  public func load(_ name: String) -> [SignedPayload] {
    guard let bytes = try? Data(contentsOf: folder.appendingPathComponent(name)), bytes.count <= 64 * 1024 else { return [] }
    return (try? JSONDecoder().decode([SignedPayload].self, from: bytes)) ?? []
  }

  public func save(_ signed: [SignedPayload], as name: String) {
    guard let bytes = try? JSONEncoder().encode(signed) else { return }
    try? Self.write(bytes, to: folder.appendingPathComponent(name))
  }

  /// Readable by this user only, and on Apple platforms from the first unlock after a restart.
  public static func write(_ data: Data, to file: URL) throws {
    try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
    #if os(Linux)
      try data.write(to: file, options: .atomic)
    #else
      try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    #endif
    try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
  }
}
