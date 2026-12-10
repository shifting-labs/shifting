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

/// The top of a Mac's page: its glyph, its name, and Online, Asleep or Offline as a pill.
struct MacHero: View {
  let mac: MacBadge
  let reach: MacReach

  var body: some View {
    let (icon, text, tint) = badge
    VStack(spacing: 8) {
      if mac.isHost {
        CloudMark(size: 64)
      } else {
        DesignIcon(mac.icon, size: 32).foregroundStyle(Slate.foreground).slateTile(64)
      }
      Text(mac.name).slateText(.h4).foregroundStyle(Slate.foreground).multilineTextAlignment(.center)
      HStack(spacing: 8) {
        // A task host runs on the person's own server, which the line under its name says.
        if mac.isHost {
          Text("On your server").slateText(.muted).foregroundStyle(Slate.mutedForeground)
        }
        SlateBadge(text: text, icon: icon, tint: tint)
          .accessibilityElement(children: .ignore).accessibilityLabel(text)
      }
    }
    .frame(maxWidth: .infinity)
  }

  private var badge: (String, String, Color) {
    switch reach {
    case .needsUpdate: ("triangle-alert", String(localized: "Update Shifting on this Mac"), Slate.warningText)
    case .asleep: ("moon", String(localized: "Asleep"), Slate.warningText)
    case .offline: ("wifi-off", String(localized: "Offline"), Slate.mutedForeground)
    case .online: ("circle-check", String(localized: "Online"), Slate.successText)
    }
  }
}

/// How this iPhone reaches the Mac now and when it last did; on iCloud, why not the Wi-Fi link, each failing reason with its fix.
struct MacConnection: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let mac: MacBadge
  let reach: MacReach
  let link: LinkFacts

  var body: some View {
    if mac.isHost {
      hostConnection
    } else {
      macConnection
    }
  }

  /// A task host has its server alone: no iCloud, no Wi-Fi link, and nothing to check about either.
  private var hostConnection: some View {
    GroupedSection(header: String(localized: "Connection")) {
      if case .online = reach {
        row(String(localized: "On your server"), String(localized: "Connected now · taps show right away"), tile: ("server", Slate.successText))
      } else {
        row(String(localized: "Not reachable"), String(localized: "Last reached \(Feed.clock(mac.lastContact)) · taps wait on your server"),
            tile: ("wifi-off", Slate.foreground))
      }
    }
  }

  @ViewBuilder private var macConnection: some View {
    let last = Feed.clock(mac.lastContact)
    GroupedSection(header: String(localized: "Connection")) {
      switch reach {
      case let .asleep(since):
        row(String(localized: "iCloud"), String(localized: "Asleep since \(Feed.clock(since)) · taps send when it wakes"), tile: ("moon", Slate.warningText))
      case let .offline(lastSeen):
        row(String(localized: "Not reachable"), String(localized: "Last reached \(Feed.clock(lastSeen)) · taps wait in iCloud"), tile: ("wifi-off", Slate.foreground))
      case .online(.link):
        row(String(localized: "Wi-Fi link"), String(localized: "Connected now · taps show right away"), tile: ("wifi", Slate.successText))
      case .online(.server):
        row(String(localized: "On your server"), String(localized: "Connected now · taps show right away"), tile: ("server", Slate.successText))
      case .online(.looking):
        row(String(localized: "Looking for the Wi-Fi link"), String(localized: "Online · last reached \(last)"), tile: ("loader", Slate.mutedForeground), spinning: true)
      case .online(.reconnecting):
        row(String(localized: "iCloud"), String(localized: "Wi-Fi link lost · reconnecting"), tile: ("cloud", Slate.foreground), reconnecting: true)
      case .needsUpdate, .online(.iCloud):
        row(String(localized: "iCloud"), String(localized: "Last reached \(last) · taps take 5–15 s"), tile: ("cloud", Slate.foreground))
      }
      // The server this Mac names, which carries taps when the Wi-Fi link can't.
      if let server {
        row(server.address, server.connected ? String(localized: "Remote server · connected") : String(localized: "Remote server · not connected"),
            tile: ("server", server.connected ? Slate.successText : Slate.foreground))
      }
    }
    if showsChecks {
      GroupedSection(header: String(localized: "Why not the Wi-Fi link?")) {
        let sameNetwork = link.found.contains(mac.id) || link.isOnWiFi && (link.isDenied || !link.isAsked)
        check(String(localized: "Same Wi-Fi network"), ok: sameNetwork,
              why: link.isOnWiFi ? String(localized: "\(mac.name) isn’t on this Wi-Fi") : String(localized: "iPhone is on cellular"))
        if link.isDenied {
          check(String(localized: "Local Network for Shifting"), ok: false, why: String(localized: "Off in iOS Settings"), fix: (String(localized: "Open Settings"), OpenSettingsButton.open))
        } else if !link.isAsked {
          check(String(localized: "Local Network for Shifting"), ok: false, why: String(localized: "Not turned on yet"), fix: (String(localized: "Turn on"), turnOn))
        } else {
          check(String(localized: "Local Network for Shifting"), ok: true)
        }
        check(String(localized: "iPhone access on, on the Mac"), ok: true)
        check(String(localized: "Mac awake"), ok: true)
      }
    }
    if case .asleep = reach {
      note(String(localized: "Taps wait in iCloud and send when the Mac wakes. Notifications still arrive."))
    }
    if let server {
      note(String(localized: "Away from home, taps go through \(server.address), and iCloud when it can’t reach \(mac.name)."))
    } else {
      note(String(localized: "Away from home, everything goes through iCloud."))
    }
  }

  private var server: (address: String, connected: Bool)? {
    link.server(mac.id)
  }

  private var showsChecks: Bool {
    switch reach {
    case .needsUpdate, .online(.iCloud): true
    default: false
    }
  }

  /// iOS asks once the app first looks for a Mac.
  private func turnOn() {
    guard !store.isPreview else { return }
    sync.link.allow()
    Task { await sync.startLink(store: store) }
  }

  private func row(_ title: String, _ subtitle: String, tile: (String, Color), spinning: Bool = false, reconnecting: Bool = false) -> some View {
    HStack(spacing: 12) {
      TintTile(icon: tile.0, color: tile.1, spinning: spinning)
      VStack(alignment: .leading, spacing: 0) {
        Text(title).slateText(.ui).foregroundStyle(Slate.foreground)
        HStack(spacing: 4) {
          if reconnecting {
            Spinner(size: 12, color: Slate.mutedForeground)
          }
          Text(subtitle)
        }
        .slateCaption()
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
    .accessibilityElement(children: .combine)
    .accessibilityIdentifier("macConnection")
  }

  private func check(_ title: String, ok: Bool, why: String? = nil, fix: (String, () -> Void)? = nil) -> some View {
    HStack(spacing: 12) {
      TintTile(icon: ok ? "check" : "x", color: ok ? Slate.successText : Slate.destructive)
      VStack(alignment: .leading, spacing: 0) {
        Text(title).slateText(.ui).foregroundStyle(Slate.foreground)
        if !ok, let why {
          Text(why).slateCaption()
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .accessibilityElement(children: .combine)
      .accessibilityValue(ok ? String(localized: "Yes") : String(localized: "No"))
      if !ok, let fix {
        Button(fix.0, action: fix.1).buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
  }

  private func note(_ text: String) -> some View {
    // Under the card before it, as a section's own note.
    Text(text).slateCaption().padding(.horizontal, 4).padding(.top, -16)
  }
}

/// Right after pairing, the moment before iOS asks for Local Network: what the Wi-Fi link is for. Continue asks; Not now leaves
/// everything on iCloud until Turn on on the Mac's page.
struct LinkExplainer: View {
  let macName: String
  let decide: (Bool) -> Void

  var body: some View {
    VStack(spacing: 12) {
      DesignIcon("wifi", size: 32).foregroundStyle(Slate.foreground).slateTile(64)
      Text("Faster on the same Wi-Fi").slateText(.h4).foregroundStyle(Slate.foreground)
      Text("When your iPhone and \(macName) share a Wi-Fi network, Shifting talks to the Mac directly, so taps show their result right away. iOS will ask to find devices on your local network.")
        .slateText(.p).foregroundStyle(Slate.mutedForeground)
      Text("Without it, everything still works through iCloud, just slower.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
    }
    .multilineTextAlignment(.center).frame(maxWidth: 340).frame(maxWidth: .infinity)
    .padding(.horizontal, 16).padding(.top, 32).padding(.bottom, 16)
    VStack(spacing: 8) {
      Button("Continue") { decide(true) }.buttonStyle(SlateButtonStyle(wide: true))
        .accessibilityIdentifier("linkContinue")
      Button("Not now") { decide(false) }.buttonStyle(SlateButtonStyle(kind: .ghost, wide: true))
    }
    .padding(.horizontal, 16).padding(.top, 8)
  }
}
