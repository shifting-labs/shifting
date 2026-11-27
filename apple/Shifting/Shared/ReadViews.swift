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
import ShiftingSync
import SwiftUI

struct ReadPolling: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  @Environment(\.isShownTab) private var shown
  let addresses: [ReadAddress]
  /// A minute by default; running tasks, open decisions and chats ask for 20 seconds.
  var interval: Duration = .seconds(60)
  /// No one waits on these reads, so one someone does wait on takes their place when this iPhone has many in flight.
  var background = false
  private var current: [ReadAddress] {
    store.isPreview || phase != .active || !shown || !sync.accountVerified ? [] : addresses
  }

  /// A Mac answers a new read in seconds, so while one is still on its way the view looks again soon, at 3, 3, 6 and 12 seconds,
  /// then at its own interval: each look is an iCloud request, and iCloud slows down a device that asks too often.
  static func wait(afterQuickCheck quick: Int, interval: Duration) -> Duration {
    guard quick > 0, quick <= 4 else { return interval }
    return min(interval, .seconds(3 << max(0, quick - 2)))
  }

  func body(content: Content) -> some View {
    content
      // Saved answers show at once, before the account check and the Mac's new answer.
      .task(id: store.isPreview || !shown ? [] : addresses) {
        for address in addresses {
          sync.showSavedRead(address.query, macID: address.macID, store: store)
        }
      }
      .task(id: current) {
        let requested = current
        guard !requested.isEmpty else { return }
        let macs = Set(requested.map(\.macID))
        var quick = 0
        while !Task.isCancelled {
          // Taken before the reads, so a link that comes up while they wait in iCloud wakes the pause below.
          let linked = sync.link.linkedMacs.intersection(macs)
          // Up to four reads at once, so the last section doesn't wait for every one before it.
          await withTaskGroup(of: Void.self) { group in
            for (index, address) in requested.enumerated() where !Task.isCancelled {
              if index >= 4 {
                await group.next()
              }
              group.addTask { await sync.load(address.query, macID: address.macID, store: store, background: background) }
            }
          }
          let waiting = requested.contains { sync.reads.state($0.query, macID: $0.macID).isWaiting }
          quick = waiting ? quick + 1 : 0
          let wait = Self.wait(afterQuickCheck: quick, interval: interval)
          // A linked Mac pushes its snapshot when something changes there, so these views read again then, over the link,
          // rather than an interval later; and again as soon as one of their Macs links, as at launch, where iCloud is slow.
          let seen = requested.map { sync.snapshots[$0.macID]?.publishedAt }
          let deadline = ContinuousClock.now + wait
          do {
            repeat {
              try await Task.sleep(for: min(.seconds(1), wait))
            } while ContinuousClock.now < deadline && requested.map({ sync.snapshots[$0.macID]?.publishedAt }) == seen
              && sync.link.linkedMacs.intersection(macs).isSubset(of: linked)
          } catch { break }
        }
        for address in requested {
          await sync.release(address.query, macID: address.macID)
        }
      }
  }
}

/// What went wrong, titled by its kind with the reason under it, the same on the Assistant, Work and iCloud pages, with Retry.
/// When only signing in to iCloud again fixes it, it opens Settings instead. Its ✕ puts it away until something else goes wrong.
struct ICloudNotice: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Shell.self) private var shell
  @State private var closed: String?

  var body: some View {
    if let message = sync.message, message != closed, !store.isPreview {
      let kind = SyncNotice(message)
      SyncNoticeRow(kind: kind, reason: message, busy: sync.isRefreshing) {
        switch kind {
        case .signIn, .clock, .full: OpenSettingsButton.open()
        case .pairing:
          shell.area = .settings
          shell.settingsPath = NavigationPath([SettingsRoute.pair])
        default: Task { _ = await sync.refresh(store: store, asked: true) }
        }
      } close: {
        closed = message
      }
    }
  }
}

/// The notice itself: a tinted wash, the kind's tile, its title and reason, the one thing that fixes it, and a ✕.
struct SyncNoticeRow: View {
  let kind: SyncNotice
  let reason: String
  var busy = false
  let act: () -> Void
  let close: () -> Void

  var body: some View {
    let look = kind.look
    HStack(alignment: .top, spacing: 10) {
      DesignIcon(look.icon, size: 15).foregroundStyle(look.hue.color)
        .frame(width: 28, height: 28).background(look.hue.tint(0.18), in: RoundedRectangle(cornerRadius: 8))
        .padding(.top, 4)
      VStack(alignment: .leading, spacing: 1) {
        Text(kind.title).shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
        Text(reason).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
        if let action = look.action {
          if busy {
            Spinner(size: 16, color: SH.fg2).frame(minHeight: 36)
          } else {
            Button(action: act) {
              Text(action).shFont(14.5, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
                .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.leading, -4).padding(.top, -4).padding(.bottom, -8)
          }
        }
      }
      .padding(.top, 3)
      .frame(maxWidth: .infinity, alignment: .leading)
      Button(action: close) {
        DesignIcon("x", size: 16).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(String(localized: "Close"))
    }
    .padding(.leading, 12).padding(.vertical, 8)
    .background(look.hue.tint(0.07), in: RoundedRectangle(cornerRadius: 16))
    .accessibilityElement(children: .contain)
  }
}

/// The kind of problem a shown sync message is about, which titles its notice.
enum SyncNotice: Equatable {
  /// A Mac too old for this iPhone's requests, or one that no longer knows this iPhone, by name when the message has it.
  case signIn, wait, full, offline, update(mac: String?), pairing(mac: String?), clock, locked, notSent, refresh

  init(_ message: String) {
    let pairing: [PairingError] = [.expired, .revoked, .wrongAccount, .wrongDevice, .invalidSignature, .invalidInvitationProof, .codeRejected]
    let notSent: [OutboxError] = [.storageUnavailable, .full, .unavailable, .expired, .invalidReceipt, .requestChanged]
    self = switch message {
    case _ where CloudKitConnectionError.isFixedInSettings(message): .signIn
    case CloudKitConnectionError.temporarilyUnavailable.localizedDescription, CloudKitConnectionError.busy.localizedDescription: .wait
    case _ where message.hasPrefix("iCloud asked Shifting to wait"): .wait
    case CloudKitConnectionError.storageFull.localizedDescription: .full
    case CloudKitConnectionError.connectionFailed.localizedDescription: .offline
    case CloudKitConnectionError.unsupportedVersion.localizedDescription, PairingError.unsupportedVersion.localizedDescription: .update(mac: nil)
    case _ where message.hasSuffix(CompanionSyncService.olderMac): .update(mac: String(message.dropLast(CompanionSyncService.olderMac.count)))
    case _ where message.hasPrefix("Update Shifting"): .update(mac: nil)
    case PairingError.notYetValid.localizedDescription: .clock
    case PairingError.keychainUnavailable.localizedDescription: .locked
    case _ where message.contains(Self.unconfirmed): .pairing(mac: message.components(separatedBy: Self.unconfirmed).first)
    case _ where pairing.contains(where: { $0.localizedDescription == message }) || message.hasPrefix("Remove an old pairing")
      || message.hasPrefix("This invitation already has") || message.hasSuffix("Approve this iPhone in Shifting on your Mac."):
      .pairing(mac: nil)
    case _ where notSent.contains(where: { $0.localizedDescription == message }) || message.hasSuffix(CompanionSyncService.choiceKept)
      || message.hasSuffix(CompanionSyncService.tryAgain): .notSent
    default: .refresh
    }
  }

  var title: String {
    switch self {
    case .signIn: String(localized: "Sign in to iCloud again")
    case .wait: String(localized: "iCloud asked Shifting to wait")
    case .full: String(localized: "iCloud storage is full")
    case .offline: String(localized: "Can’t reach iCloud")
    case let .update(mac): mac.map { String(localized: "Update Shifting on \($0)") } ?? String(localized: "Shifting needs an update")
    case let .pairing(mac): mac.map { String(localized: "\($0) doesn’t recognise this iPhone") } ?? String(localized: "Your Mac doesn’t recognise this iPhone")
    case .clock: String(localized: "Your iPhone’s date and time are off")
    case .locked: String(localized: "Unlock to load new updates")
    case .notSent: String(localized: "Couldn’t send to your Mac")
    case .refresh: String(localized: "Couldn’t refresh from iCloud")
    }
  }

  /// The tile and the one action; iCloud's wait, an update and a locked iPhone clear by themselves or elsewhere.
  var look: (icon: String, hue: Hue, action: String?) {
    switch self {
    case .notSent: ("circle-alert", .red, String(localized: "Retry"))
    case .refresh: ("cloud-off", .amber, String(localized: "Retry"))
    case .signIn: ("user-x", .amber, String(localized: "Open Settings"))
    case .update: ("circle-arrow-down", .blue, nil)
    case .wait: ("clock", .amber, nil)
    case .full: ("hard-drive", .red, String(localized: "Manage Storage"))
    case .offline: ("wifi-off", .grey, String(localized: "Retry"))
    case .pairing: ("link-2-off", .red, String(localized: "Pair again"))
    case .clock: ("clock-alert", .amber, String(localized: "Open Settings"))
    case .locked: ("lock", .grey, nil)
    }
  }

  /// How a Mac that no longer confirms this iPhone is named in its note.
  private static let unconfirmed = " isn't confirming this iPhone"
}

/// Opens Settings, for an iCloud sign-in only the user can renew there. iOS opens Shifting's own page; its Back leads to the
/// account at the top.
struct OpenSettingsButton: View {
  var body: some View {
    Button { Self.open() } label: {
      Label { Text("Open Settings") } icon: { DesignIcon("settings", size: 15) }
    }
    .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.brandText)
    .buttonStyle(.plain).frame(minHeight: 44)
  }

  static func open() {
    if let url = URL(string: UIApplication.openSettingsURLString) {
      UIApplication.shared.open(url)
    }
  }
}

extension CloudKitConnectionError {
  /// Whether a shown iCloud message is one only Settings fixes: no account, or a sign-in that expired.
  static func isFixedInSettings(_ message: String?) -> Bool {
    [notSignedIn, .signInNeeded].contains { $0.localizedDescription == message }
  }
}
