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
import SwiftUI

/// Sample data's link facts, set by the sample and by UI fixtures.
struct PreviewLink {
  var routes: [UUID: LinkRoute] = [SampleData.studio: .link]
  var isDenied = false
  var isAsked = true
  var isOnWiFi = true
  var found: Set<UUID> = [SampleData.studio]
}

/// What the phone knows about reaching its Macs, live from the link or from sample data.
@MainActor
struct LinkFacts {
  let isDenied: Bool
  let isAsked: Bool
  let isOnWiFi: Bool
  let found: Set<UUID>
  private let route: (UUID) -> LinkRoute
  private let servers: (UUID) -> (address: String, connected: Bool)?

  init(store: AppStore, sync: CompanionSyncService) {
    if store.isPreview {
      let preview = store.previewLink
      isDenied = preview.isDenied
      isAsked = preview.isAsked
      isOnWiFi = preview.isOnWiFi
      found = preview.found
      route = { preview.routes[$0] ?? .iCloud }
      let previewServers = store.previewServers
      servers = { previewServers[$0] }
    } else {
      let link = sync.link
      let server = sync.server
      isDenied = link.isDenied
      isAsked = link.isAsked
      isOnWiFi = sync.isOnWiFi
      found = link.foundMacs
      route = { macID in
        let route = link.route(macID)
        return route != .link && server.reachableMacs.contains(macID) ? .server : route
      }
      let addresses = sync.serverAddresses
      servers = { macID in
        addresses[macID].map { address in
          let key = CompanionServer.key(address)
          return (key, server.connected[key] == true)
        }
      }
    }
  }

  /// The Remote server a Mac names, and whether this iPhone is connected to it now.
  func server(_ macID: UUID) -> (address: String, connected: Bool)? {
    servers(macID)
  }

  func route(_ macID: UUID) -> LinkRoute {
    route(macID)
  }
}

/// How a Mac is reached, as Settings › Computers, the Mac’s page and the Mac picker say it. Asleep and offline keep their own words;
/// an awake Mac shows its route.
enum MacReach: Equatable {
  case needsUpdate
  case asleep(since: Date)
  case offline(lastSeen: Date)
  case online(LinkRoute)

  @MainActor static func of(_ mac: MacBadge, store: AppStore, facts: LinkFacts) -> MacReach {
    if mac.needsUpdate {
      return .needsUpdate
    }
    let route = facts.route(mac.id)
    // A task host has no iCloud and no Wi-Fi link: it's on its server, or out of reach.
    if mac.isHost {
      return route == .server || store.isPreview ? .online(.server) : .offline(lastSeen: mac.lastContact)
    }
    // A Mac on the link is plainly there, whatever its last status said.
    if route == .link {
      return .online(.link)
    }
    let state = store.isPreview ? store.previewMacStates[mac.id] : nil
    if state == .asleep || !store.isPreview && store.sleeping[mac.id] != nil {
      return .asleep(since: store.sleeping[mac.id] ?? mac.lastContact)
    }
    if case let .offline(since) = state {
      return .offline(lastSeen: since)
    }
    if !store.isPreview, !mac.online {
      return .offline(lastSeen: mac.lastContact)
    }
    return .online(route)
  }

  /// The line under a Mac's name, with the tone of its words.
  func line(denied: Bool, now: Date = .now) -> (icon: String?, text: String, tone: Tone) {
    switch self {
    case .needsUpdate: ("triangle-alert", String(localized: "Update Shifting on this Mac"), .warn)
    case .asleep: ("moon", String(localized: "Asleep · iCloud"), .warn)
    case let .offline(lastSeen): ("wifi-off", String(localized: "Offline · last seen \(Feed.ago(lastSeen, now: now))"), .neutral)
    case .online(.looking): (nil, String(localized: "Online"), .neutral)
    case .online(.link): ("wifi", String(localized: "Wi-Fi link"), .ok)
    case .online(.server): ("server", String(localized: "On your server"), .ok)
    case .online(.reconnecting), .online(.iCloud):
      ("cloud", denied ? String(localized: "iCloud · Local Network off") : String(localized: "iCloud"), .neutral)
    }
  }
}

/// A Mac's reach as one quiet line: its icon and words in the state's color.
struct ReachLine: View {
  let reach: MacReach
  let denied: Bool

  var body: some View {
    let line = reach.line(denied: denied)
    HStack(spacing: 4) {
      if let icon = line.icon {
        DesignIcon(icon, size: 12)
      }
      Text(line.text)
    }
    .slateText(.caption.weight(.regular)).foregroundStyle(line.tone.slate)
    .accessibilityElement(children: .ignore).accessibilityLabel(line.text)
  }
}

/// A state's glyph in its color in a quiet tile, as a row's leading tile.
struct TintTile: View {
  let icon: String
  var color = Slate.foreground
  var spinning = false

  var body: some View {
    Group {
      if spinning {
        Spinner(size: 16, icon: icon, color: color)
      } else {
        DesignIcon(icon, size: 16)
      }
    }
    .foregroundStyle(color)
    .slateTile(32)
  }
}

/// A Mac's glyph in a quiet tile, before its name.
struct MacTile: View {
  let icon: String

  var body: some View {
    TintTile(icon: icon)
  }
}
