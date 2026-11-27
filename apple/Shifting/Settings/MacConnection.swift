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
    let (icon, text, color, tint) = pill
    VStack(spacing: 8) {
      DesignIcon(mac.icon, size: 32).foregroundStyle(BQ.fg)
        .frame(width: 64, height: 64).background(BQ.surface, in: RoundedRectangle(cornerRadius: 18))
      Text(mac.name).bqFont(22, 28, weight: .semibold, relativeTo: .title2).foregroundStyle(BQ.fg).multilineTextAlignment(.center)
      HStack(spacing: 6) {
        DesignIcon(icon, size: 14)
        Text(text)
      }
      .bqFont(13.5, 18, weight: .medium, relativeTo: .footnote).foregroundStyle(color)
      .padding(.horizontal, 10).frame(minHeight: 26).background(tint, in: Capsule())
      .accessibilityElement(children: .ignore).accessibilityLabel(text)
    }
    .frame(maxWidth: .infinity).padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 10)
  }

  private var pill: (String, String, Color, Color) {
    switch reach {
    case .needsUpdate: ("triangle-alert", String(localized: "Update Shifting on this Mac"), BQ.warn, BQ.warnTint)
    case .asleep: ("moon", String(localized: "Asleep"), BQ.warn, BQ.warnTint)
    case .offline: ("wifi-off", String(localized: "Offline"), BQ.fg2, BQ.pill)
    case .online: ("circle-check", String(localized: "Online"), BQ.ok, BQ.okTint)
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
    let last = Feed.clock(mac.lastContact)
    GroupedSection(header: String(localized: "Connection")) {
      switch reach {
      case let .asleep(since):
        row(String(localized: "iCloud"), String(localized: "Asleep since \(Feed.clock(since)) · taps send when it wakes"), tile: ("moon", BQ.warn, BQ.warnTint))
      case let .offline(lastSeen):
        row(String(localized: "Not reachable"), String(localized: "Last reached \(Feed.clock(lastSeen)) · taps wait in iCloud"), tile: ("wifi-off", BQ.fg2, BQ.pill))
      case .online(.link):
        row(String(localized: "Wi-Fi link"), String(localized: "Connected now · taps show right away"), tile: ("wifi", BQ.ok, BQ.okTint))
      case .online(.looking):
        row(String(localized: "Looking for the Wi-Fi link"), String(localized: "Online · last reached \(last)"), tile: ("loader", BQ.fg2, BQ.pill), spinning: true)
      case .online(.reconnecting):
        row(String(localized: "iCloud"), String(localized: "Wi-Fi link lost · reconnecting"), tile: ("cloud", BQ.fg2, BQ.pill), reconnecting: true)
      case .needsUpdate, .online(.iCloud):
        row(String(localized: "iCloud"), String(localized: "Last reached \(last) · taps take 5–15 s"), tile: ("cloud", BQ.fg2, BQ.pill))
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
    note(String(localized: "Away from home, everything goes through iCloud."))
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

  private func row(_ title: String, _ subtitle: String, tile: (String, Color, Color), spinning: Bool = false, reconnecting: Bool = false) -> some View {
    HStack(spacing: 12) {
      TintTile(icon: tile.0, color: tile.1, tint: tile.2, spinning: spinning)
      VStack(alignment: .leading, spacing: 1) {
        Text(title).bqFont(17, 22).foregroundStyle(BQ.fg)
        HStack(spacing: 5) {
          if reconnecting {
            Spinner(size: 13, color: BQ.fg2)
          }
          Text(subtitle)
        }
        .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52).rowSeparator()
    .accessibilityElement(children: .combine)
    .accessibilityIdentifier("macConnection")
  }

  private func check(_ title: String, ok: Bool, why: String? = nil, fix: (String, () -> Void)? = nil) -> some View {
    HStack(spacing: 12) {
      TintTile(icon: ok ? "check" : "x", color: ok ? BQ.ok : BQ.bad, tint: ok ? BQ.okTint : BQ.badTint)
      VStack(alignment: .leading, spacing: 1) {
        Text(title).bqFont(17, 22).foregroundStyle(BQ.fg)
        if !ok, let why {
          Text(why).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .accessibilityElement(children: .combine)
      .accessibilityValue(ok ? String(localized: "Yes") : String(localized: "No"))
      if !ok, let fix {
        Button(action: fix.1) {
          Text(fix.0).bqFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.brandText)
            .padding(.horizontal, 14).frame(minHeight: 36).background(BQ.pill, in: Capsule()).contentShape(Capsule())
        }
        .buttonStyle(.plain).fixedSize()
      }
    }
    .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 52).rowSeparator()
  }

  private func note(_ text: String) -> some View {
    Text(text).bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.horizontal, 16).padding(.top, -6)
  }
}

/// Right after pairing, the moment before iOS asks for Local Network: what the Wi-Fi link is for. Continue asks; Not now leaves
/// everything on iCloud until Turn on on the Mac's page.
struct LinkExplainer: View {
  let macName: String
  let decide: (Bool) -> Void

  var body: some View {
    VStack(spacing: 12) {
      DesignIcon("wifi", size: 34).foregroundStyle(BQ.info)
        .frame(width: 72, height: 72).background(BQ.infoTint, in: RoundedRectangle(cornerRadius: 20))
      Text("Faster on the same Wi-Fi").bqFont(24, 30, weight: .semibold, relativeTo: .title2).foregroundStyle(BQ.fg)
      Text("When your iPhone and \(macName) share a Wi-Fi network, Shifting talks to the Mac directly, so taps show their result right away. iOS will ask to find devices on your local network.")
        .bqFont(16, 23, relativeTo: .callout).foregroundStyle(BQ.fg2)
      Text("Without it, everything still works through iCloud, just slower.").bqFont(14, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
    }
    .multilineTextAlignment(.center).frame(maxWidth: 320).frame(maxWidth: .infinity)
    .padding(.horizontal, 20).padding(.top, 40).padding(.bottom, 16)
    VStack(spacing: 8) {
      Button { decide(true) } label: {
        Text("Continue").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.inverse)
          .frame(maxWidth: .infinity, minHeight: 50).background(BQ.fg, in: Capsule()).contentShape(Capsule())
      }
      .buttonStyle(.plain)
      .accessibilityIdentifier("linkContinue")
      Button { decide(false) } label: {
        Text("Not now").bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.brandText).frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
    }
    .padding(.horizontal, 16).padding(.top, 12)
  }
}
