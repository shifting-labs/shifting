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

/// One Mac's way to this iPhone as a page's connection line draws it: the route's icon in its tone, and the route's word.
struct ConnectionMark: Equatable {
  enum Motion: Equatable {
    case still, turning, pulsing
  }

  let icon: String
  let tone: Tone
  let route: String
  var motion = Motion.still

  /// Green ways answer in under a second, iCloud is grey, asleep amber, and a phone with no network can't reach iCloud.
  static func of(_ reach: MacReach, unreachable: Bool, now: Date = .now) -> ConnectionMark {
    switch reach {
    case .needsUpdate: ConnectionMark(icon: "triangle-alert", tone: .warn, route: String(localized: "Update Shifting"))
    case .asleep: ConnectionMark(icon: "moon", tone: .warn, route: String(localized: "Asleep"))
    case let .offline(lastSeen): ConnectionMark(icon: "wifi-off", tone: .neutral, route: String(localized: "Offline · \(Feed.span(now.timeIntervalSince(lastSeen)))"))
    case .online(.link): ConnectionMark(icon: "wifi", tone: .ok, route: String(localized: "Wi-Fi link"))
    case .online(.server): ConnectionMark(icon: "server", tone: .ok, route: String(localized: "Your server"))
    case .online(.looking): ConnectionMark(icon: "loader", tone: .neutral, route: String(localized: "Connecting"), motion: .turning)
    case .online(.reconnecting): ConnectionMark(icon: "wifi", tone: .neutral, route: String(localized: "Reconnecting"), motion: .pulsing)
    case .online(.iCloud):
      unreachable ? ConnectionMark(icon: "cloud-off", tone: .bad, route: String(localized: "Can’t reach"))
        : ConnectionMark(icon: "cloud", tone: .neutral, route: String(localized: "iCloud"))
    }
  }
}

/// Which Mac a page talks to and which way, under its title. With one Mac: the route's icon, the Mac's name and the route; with
/// several, each Mac's icon and name, two at most and then a count. A task's meta row, `compact`, has the icon and the name. It
/// opens the Connection sheet.
struct ConnectionLine: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let macs: [MacBadge]
  var compact = false

  var body: some View {
    if !macs.isEmpty {
      let facts = LinkFacts(store: store, sync: sync)
      let unreachable = !store.isPreview && sync.isOffline
      let marks = macs.map { (mac: $0, mark: ConnectionMark.of(.of($0, store: store, facts: facts), unreachable: unreachable)) }
      Button {
        // A task's line on the Cloud host opens the host's page, its repositories and what it keeps.
        if compact, macs.count == 1, let host = macs.first, host.isHost {
          shell.show(SettingsRoute.mac(host.id))
        } else {
          overlays.sheet { ConnectionSheet(macs: macs) }
        }
      } label: {
        HStack(spacing: 4) {
          ForEach(Array(marks.prefix(2).enumerated()), id: \.element.mac.id) { index, item in
            // The Cloud host, always on its server, shows its mark where a Mac shows its route.
            if item.mac.isHost {
              CloudMark(size: 16).padding(.leading, index > 0 ? 6 : 0)
              Text(macs.count == 1 && !compact ? "\(item.mac.name) · \(item.mark.route)" : item.mac.name).lineLimit(1).foregroundStyle(Slate.foreground)
            } else {
              ConnectionIcon(mark: item.mark).padding(.leading, index > 0 ? 6 : 0)
              Text(macs.count == 1 && !compact ? "\(item.mac.name) · \(item.mark.route)" : item.mac.name).lineLimit(1)
            }
          }
          if macs.count > 2 {
            Text(verbatim: "+\(macs.count - 2)").padding(.leading, 2)
          }
          if !compact {
            DesignIcon("chevron-down", size: 12)
          }
        }
        // In a task's meta row, the weight of the words beside it.
        .slateText(compact ? .caption.weight(.regular) : .caption).foregroundStyle(Slate.mutedForeground)
        .frame(minHeight: 16)
        .contentShape(Rectangle().inset(by: -6))
      }
      .buttonStyle(.plain)
      .accessibilityLabel(String(localized: "Connection: \(marks.map { "\($0.mac.name), \($0.mark.route)" }.joined(separator: "; "))"))
      .accessibilityHint(String(localized: "Shows how this iPhone reaches each Mac"))
      .accessibilityIdentifier("connectionLine")
    }
  }
}

/// A route's icon as the line draws it: turning while it connects, pulsing while the Wi-Fi link comes back.
private struct ConnectionIcon: View {
  let mark: ConnectionMark

  var body: some View {
    switch mark.motion {
    case .still: DesignIcon(mark.icon, size: 12).foregroundStyle(mark.tone.slate)
    case .turning: Spinner(size: 12, icon: mark.icon, color: mark.tone.slate)
    case .pulsing: Pulse(size: 12, icon: mark.icon, color: mark.tone.slate)
    }
  }
}

/// One of the three ways to a Mac in the Connection sheet, and why it is or isn't the one in use.
struct ConnectionWay: Identifiable, Equatable {
  enum Kind: Equatable {
    case link, server, iCloud
  }

  let kind: Kind
  let detail: String
  var inUse = false
  /// The detail is a fault the user may want to fix.
  var failing = false
  var id: Kind {
    kind
  }

  var icon: String {
    switch kind {
    case .link: "wifi"
    case .server: "server"
    case .iCloud: "cloud"
    }
  }

  var title: String {
    switch kind {
    case .link: String(localized: "Wi-Fi link")
    case .server: String(localized: "Your server")
    case .iCloud: String(localized: "iCloud")
    }
  }

  /// The Wi-Fi link, then the Mac's server if it names one, then iCloud, fastest first. Taps to an asleep Mac wait in iCloud; an
  /// offline one has no way in use.
  static func all(reach: MacReach, denied: Bool, asked: Bool, onWiFi: Bool, found: Bool, server: (address: String, connected: Bool)?,
                  unreachable: Bool) -> [ConnectionWay]
  {
    var route: LinkRoute?
    if case let .online(online) = reach {
      route = online
    }
    let offline = if case .offline = reach {
      true
    } else {
      false
    }
    let link = switch route {
    case .link: ConnectionWay(kind: .link, detail: String(localized: "Same network · answers in under a second"), inUse: true)
    case .reconnecting: ConnectionWay(kind: .link, detail: String(localized: "Lost · reconnecting"))
    case .looking: ConnectionWay(kind: .link, detail: String(localized: "Looking for it"))
    default:
      if denied {
        ConnectionWay(kind: .link, detail: String(localized: "Local Network is off for Shifting"), failing: true)
      } else if !asked {
        ConnectionWay(kind: .link, detail: String(localized: "Not turned on yet"))
      } else if !onWiFi {
        ConnectionWay(kind: .link, detail: String(localized: "iPhone is on cellular"))
      } else {
        ConnectionWay(kind: .link, detail: found ? String(localized: "On this network · not connected yet") : String(localized: "Not on this network"))
      }
    }
    let serverWay: ConnectionWay? = server.map { server in
      if route == .server {
        ConnectionWay(kind: .server, detail: String(localized: "Away from home · answers in under a second"), inUse: true)
      } else if server.connected {
        ConnectionWay(kind: .server, detail: String(localized: "Connected · used away from home"))
      } else {
        ConnectionWay(kind: .server, detail: String(localized: "Can’t reach it"), failing: true)
      }
    }
    let inICloud = !link.inUse && serverWay?.inUse != true && !offline
    let iCloud = if unreachable {
      ConnectionWay(kind: .iCloud, detail: String(localized: "Can’t reach iCloud · no network"), inUse: inICloud, failing: true)
    } else if case .asleep = reach {
      ConnectionWay(kind: .iCloud, detail: String(localized: "Taps wait here until it wakes"), inUse: true)
    } else if inICloud {
      ConnectionWay(kind: .iCloud, detail: String(localized: "Answers in about 30 s"), inUse: true)
    } else {
      ConnectionWay(kind: .iCloud, detail: String(localized: "Used when the others can’t · about 30 s"))
    }
    return [link] + (serverWay.map { [$0] } ?? []) + [iCloud]
  }
}

/// How this iPhone reaches each Mac: whether it is awake, the way in use, and why each other way isn't. A Mac's name opens its page.
struct ConnectionSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let macs: [MacBadge]

  var body: some View {
    let facts = LinkFacts(store: store, sync: sync)
    let unreachable = !store.isPreview && sync.isOffline
    SheetTitle(text: String(localized: "Connection"))
    ForEach(macs) { mac in
      let reach = MacReach.of(mac, store: store, facts: facts)
      SlateCard {
        VStack(spacing: 0) {
          Button {
            overlays.dismiss()
            shell.show(SettingsRoute.mac(mac.id))
          } label: {
            HStack(spacing: 12) {
              MacTile(icon: mac.icon)
              VStack(alignment: .leading, spacing: 0) {
                Text(mac.name).slateText(.ui.weight(.medium)).foregroundStyle(Slate.foreground)
                // A quiet Mac publishes no new status, so its newest Home answer may be later news of it.
                let heard = max(mac.lastContact, sync.reads.state(.assistantHome, macID: mac.id).generatedAt ?? .distantPast)
                Text(Self.state(reach, heard: heard)).slateCaption()
              }
              .frame(maxWidth: .infinity, alignment: .leading)
              DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityHint(String(localized: "Opens the Mac’s page"))
          ForEach(ConnectionWay.all(reach: reach, denied: facts.isDenied, asked: facts.isAsked, onWiFi: facts.isOnWiFi, found: facts.found.contains(mac.id),
                                    server: facts.server(mac.id), unreachable: unreachable))
          { way in
            row(way)
          }
        }
      }
    }
    Text(macs.contains { facts.server($0.id) != nil } ? String(localized: "This iPhone uses the fastest way to each Mac: the Wi-Fi link, then its server, then iCloud.")
      : String(localized: "This iPhone uses the fastest way to each Mac: the Wi-Fi link, then iCloud.")).slateCaption()
  }

  private func row(_ way: ConnectionWay) -> some View {
    HStack(spacing: 12) {
      TintTile(icon: way.icon, color: way.inUse ? Slate.successText : Slate.mutedForeground)
      VStack(alignment: .leading, spacing: 0) {
        Text(way.title).slateText(.ui).foregroundStyle(Slate.foreground)
        Text(way.detail).slateText(.caption.weight(.regular)).foregroundStyle(way.failing ? Slate.destructive : Slate.mutedForeground)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if way.inUse {
        HStack(spacing: 4) {
          DesignIcon("check", size: 14)
          Text("In use")
        }
        .slateText(.caption).foregroundStyle(Slate.successText)
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
    .accessibilityElement(children: .combine)
  }

  /// The line under a Mac's name: awake, asleep, offline, or too old to talk to. `heard` is when this iPhone last heard from it.
  static func state(_ reach: MacReach, heard: Date, now: Date = .now) -> String {
    switch reach {
    case .needsUpdate: String(localized: "Update Shifting on this Mac")
    case let .asleep(since): String(localized: "Asleep since \(Feed.clock(since, now: now))")
    case let .offline(lastSeen): String(localized: "Offline · last seen \(Feed.ago(lastSeen, now: now))")
    case .online(.link), .online(.server): String(localized: "Awake · connected now")
    case .online: String(localized: "Awake · seen \(Feed.ago(heard, now: now))")
    }
  }
}
