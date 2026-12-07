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
import OSLog
import ShiftingSync

/// Who may use the link, from the Mac's latest turn: this Mac's pairing key and its active grants.
struct LinkAuthority: Sendable {
  let mac: DeviceIdentity
  let grants: [PairingGrant]
}

/// Serves the same-Wi-Fi link while iPhone access is on and a phone is paired: TLS 1.3 accepted from the local network only,
/// advertised under a random service name whose TXT record holds only `LinkProtocol.macTag`. A connection first gets a
/// challenge; until its signed hello checks out it can send one small frame and nothing reaches the inbox. All state is
/// confined to `queue`, which Network also calls back on.
final class LinkServer: @unchecked Sendable {
  private final class Link {
    let connection: NWConnection
    let nonce: Data
    var frames = LinkFrames()
    var grant: PairingGrant?
    var strikes = 0

    init(connection: NWConnection, nonce: Data) {
      self.connection = connection
      self.nonce = nonce
    }
  }

  private static let maximumLinks = 8
  private let queue = DispatchQueue(label: "io.github.shifting-labs.shifting.companion.link")
  private let log = Logger(subsystem: "io.github.shifting-labs.shifting.companion", category: "Link")
  private let onInput: @Sendable () -> Void
  private var listener: NWListener?
  /// Bonjour confirmed the service; until Local Network is allowed it never does, and the listener starts over.
  private var advertised = false
  /// A listener went 15 seconds without its service announced, as while macOS keeps Local Network off for Shifting.
  private var unannounced = false
  private var listenedAt = Date.distantPast
  private var certificate = Data()
  private var authority: LinkAuthority?
  private var links: [ObjectIdentifier: Link] = [:]
  private var guardian = LinkGuard()
  private var inbox = LinkInbox()

  init(onInput: @escaping @Sendable () -> Void) {
    self.onInput = onInput
  }

  /// Starts serving, or updates who may connect; a link whose grant is no longer active closes.
  func serve(_ authority: LinkAuthority) {
    queue.async { [self] in
      self.authority = authority
      for (id, link) in links {
        if let grant = link.grant, !authority.grants.contains(where: { $0.grantID == grant.grantID }) {
          close(id)
        }
      }
      if let listener, !advertised, Date.now.timeIntervalSince(listenedAt) >= 15 {
        log.notice("The link's service was not advertised, as before Local Network is allowed; listening again")
        unannounced = true
        listener.cancel()
        self.listener = nil
      }
      guard listener == nil else { return }
      do {
        let (identity, certificate) = try LinkIdentity.loadOrCreate()
        self.certificate = certificate
        guard let parameters = LinkTLS.serverParameters(identity: identity) else { throw HelperError.linkUnavailable }
        let listener = try NWListener(using: parameters)
        listener.service = NWListener.Service(name: "Shifting-\(UUID().uuidString.prefix(8))", type: LinkProtocol.serviceType,
                                              domain: nil, txtRecord: NWTXTRecord(["m": LinkProtocol.macTag(authority.mac.id)]).data)
        listener.newConnectionHandler = { [weak self] connection in self?.accept(connection) }
        listener.serviceRegistrationUpdateHandler = { [weak self] change in
          if case .add = change {
            self?.advertised = true
            self?.unannounced = false
          }
        }
        listener.stateUpdateHandler = { [weak self] state in
          guard let self, case let .failed(error) = state else { return }
          // The next turn starts it again, as after a network change.
          log.error("The link stopped listening: \(String(describing: error), privacy: .public)")
          self.listener?.cancel()
          self.listener = nil
        }
        advertised = false
        listenedAt = .now
        listener.start(queue: queue)
        self.listener = listener
      } catch {
        log.error("The link could not start: \((error as NSError).domain, privacy: .public) \((error as NSError).code, privacy: .public)")
      }
    }
  }

  /// Off means off: no listener, no service and no links; with `removeIdentity` the TLS key goes too.
  func stop(removeIdentity: Bool) {
    queue.async { [self] in
      listener?.cancel()
      listener = nil
      for id in links.keys {
        close(id)
      }
      authority = nil
      unannounced = false
      inbox = LinkInbox()
      if removeIdentity {
        LinkIdentity.remove()
      }
    }
  }

  func drain() -> (requests: [SignedPayload], interests: [SignedPayload], more: Bool) {
    queue.sync { inbox.drain() }
  }

  func drainWatches() -> [LinkMessage] {
    queue.sync { inbox.drainWatches() }
  }

  /// The phones whose link is verified now; Electron pushes changes while there is one, and shows each on iPhone access.
  var linkedPhones: [UUID] {
    queue.sync { Array(Set(links.values.compactMap { $0.grant?.phoneID })) }
  }

  /// Whether macOS seems to keep Local Network off for Shifting: it gives no direct answer, so this is a listener whose
  /// service went unannounced.
  var isLocalNetworkDenied: Bool {
    queue.sync { unannounced }
  }

  /// Sends to every verified link, all of which belong to this Mac's active grants.
  func broadcast(_ message: LinkMessage) {
    guard let frame = try? LinkFrames.encode(message) else { return }
    queue.sync {
      for (id, link) in links where link.grant != nil {
        send(frame, on: link.connection, id)
      }
    }
  }

  /// Sends to every verified link of this phone; false when it has none.
  @discardableResult
  func send(_ message: LinkMessage, to phoneID: UUID) -> Bool {
    guard let frame = try? LinkFrames.encode(message) else { return false }
    return queue.sync {
      let targets = links.filter { $0.value.grant?.phoneID == phoneID }
      for (id, link) in targets {
        send(frame, on: link.connection, id)
      }
      return !targets.isEmpty
    }
  }

  private func accept(_ connection: NWConnection) {
    guard authority != nil, guardian.admits(), links.count < Self.maximumLinks, let nonce = try? LinkProtocol.nonce(),
          let challenge = try? LinkFrames.encode(.challenge(nonce))
    else {
      connection.cancel()
      return
    }
    let link = Link(connection: connection, nonce: nonce)
    let id = ObjectIdentifier(link)
    links[id] = link
    connection.stateUpdateHandler = { [weak self] state in
      switch state {
      case .failed, .cancelled: self?.close(id)
      default: break
      }
    }
    connection.start(queue: queue)
    send(challenge, on: connection, id)
    // A peer that never says hello counts as a failed one.
    queue.asyncAfter(deadline: .now() + 10) { [weak self] in
      if let self, links[id] != nil, links[id]?.grant == nil {
        reject(id)
      }
    }
    receive(id)
  }

  private func receive(_ id: ObjectIdentifier) {
    links[id]?.connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { [weak self] data, _, complete, error in
      guard let self, let link = links[id] else { return }
      if let data, !data.isEmpty {
        do {
          for message in try link.frames.receive(data) {
            handle(message, id)
          }
        } catch {
          if link.grant == nil {
            reject(id)
          } else {
            close(id)
          }
          return
        }
      }
      if complete || error != nil {
        close(id)
      } else {
        receive(id)
      }
    }
  }

  private func handle(_ message: LinkMessage, _ id: ObjectIdentifier) {
    guard let link = links[id], let authority else { return }
    guard let grant = link.grant else {
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      guard case let .hello(signed) = message,
            let verified = try? signed.verifiedLinkHello(grants: authority.grants, macID: authority.mac.id, nonce: link.nonce,
                                                         certificate: certificate, now: now),
            let welcome = try? LinkWelcome(macID: authority.mac.id, phoneID: verified.1.phoneID, phoneNonce: verified.0.phoneNonce,
                                           certificate: certificate).signed(by: authority.mac),
            let frame = try? LinkFrames.encode(.welcome(welcome))
      else {
        reject(id)
        return
      }
      guardian.succeed()
      link.grant = verified.1
      link.frames.limit = LinkProtocol.maximumFrameBytes
      send(frame, on: link.connection, id)
      // Electron learns a phone is linked, and pushes changes while it is.
      onInput()
      return
    }
    // Only this phone's own grant may queue work; the Mac's turn verifies each one in full, as it does from iCloud.
    let owned = switch message {
    case let .request(signed): (try? RemoteRequestAuthorization.decode(signed.payload))?.grantID == grant.grantID
    case let .interest(signed), let .watch(signed), let .unwatch(signed): (try? ReadInterest.decode(signed.payload))?.grantID == grant.grantID
    case .unknown: true
    default: false
    }
    guard owned else {
      link.strikes += 1
      if link.strikes >= LinkGuard.failures {
        close(id)
      }
      return
    }
    if inbox.add(message) {
      onInput()
    }
  }

  private func send(_ frame: Data, on connection: NWConnection, _ id: ObjectIdentifier) {
    connection.send(content: frame, completion: .contentProcessed { [weak self] error in
      if error != nil {
        self?.close(id)
      }
    })
  }

  private func reject(_ id: ObjectIdentifier) {
    guardian.fail()
    close(id)
  }

  private func close(_ id: ObjectIdentifier) {
    if let link = links.removeValue(forKey: id) {
      link.connection.cancel()
      if link.grant != nil {
        onInput()
      }
    }
  }
}
