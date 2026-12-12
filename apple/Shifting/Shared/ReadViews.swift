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
  /// A page that needn't show the newest numbers, such as Usage, first waits until its oldest saved answer is this old.
  var freshFor: Duration?
  private var current: [ReadAddress] {
    store.isPreview || phase != .active || !shown || !sync.accountVerified ? [] : addresses
  }

  /// A Mac answers a new read in seconds, so while one is still on its way the view looks again soon, at 3, 3, 6 and 12 seconds,
  /// then at its own interval: each look is an iCloud request, and iCloud slows down a device that asks too often.
  static func wait(afterQuickCheck quick: Int, interval: Duration) -> Duration {
    guard quick > 0, quick <= 4 else { return interval }
    return min(interval, .seconds(3 << max(0, quick - 2)))
  }

  /// The wait before the next look, shorter when there is something to read sooner. A linked Mac pushes its snapshot when something
  /// changes there, so these views read again then, over the link, rather than an interval later; and again as soon as one of
  /// their Macs links, as at launch, where iCloud is slow. With none `waiting`, a read asked again meanwhile, as by Refresh, is
  /// looked for as soon as any new one is.
  static func pause(_ wait: Duration, before requested: [ReadAddress], waiting: Bool, linked: Set<UUID>, sync: CompanionSyncService) async throws {
    let macs = Set(requested.map(\.macID))
    let seen = requested.map { sync.snapshots[$0.macID]?.publishedAt }
    let deadline = ContinuousClock.now + wait
    repeat {
      try await Task.sleep(for: min(.seconds(1), wait))
    } while ContinuousClock.now < deadline && requested.map({ sync.snapshots[$0.macID]?.publishedAt }) == seen
      && sync.directMacs.intersection(macs).isSubset(of: linked)
      && (waiting || !requested.contains(where: sync.reads.isInICloud))
  }

  /// Waits up to two seconds for each watched read's Mac to answer it again on its own, which says the Mac answers watches.
  static func confirmed(_ requested: [ReadAddress], sync: CompanionSyncService) async -> Bool {
    for _ in 0 ..< 20 {
      if requested.allSatisfy(sync.reads.watched.contains) {
        return true
      }
      try? await Task.sleep(for: .milliseconds(100))
    }
    return requested.allSatisfy(sync.reads.watched.contains)
  }

  /// While watched, the page waits for the watch's renewal, or until a direct path to one of its Macs is lost.
  static func watching(_ wait: Duration, macs: Set<UUID>, sync: CompanionSyncService) async throws {
    let deadline = ContinuousClock.now + wait
    repeat {
      try await Task.sleep(for: min(.seconds(1), wait))
    } while ContinuousClock.now < deadline && sync.directMacs.isSuperset(of: macs)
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
        let saved = requested.map { sync.reads.state($0.query, macID: $0.macID).generatedAt }
        if let freshFor, saved.allSatisfy({ $0 != nil }), let oldest = saved.compactMap(\.self).min() {
          let left = freshFor - .seconds(Date.now.timeIntervalSince(oldest))
          if left > .zero {
            try? await Task.sleep(for: left)
          }
        }
        var renewing = false
        while !Task.isCancelled {
          // Taken before the reads, so a link that comes up while they wait in iCloud wakes the pause below.
          let linked = sync.directMacs.intersection(macs)
          let force = renewing
          // Up to four reads at once, so the last section doesn't wait for every one before it.
          await withTaskGroup(of: Void.self) { group in
            for (index, address) in requested.enumerated() where !Task.isCancelled {
              if index >= 4 {
                await group.next()
              }
              group.addTask { await sync.load(address.query, macID: address.macID, store: store, forceRefresh: force, background: background) }
            }
          }
          // The page in front, with a direct path to each of its Macs: they answer it again as it changes, so no timer runs, and the
          // watch is renewed every 90 s with a fresh read. A Mac that doesn't answer watches keeps the timer.
          if !background, linked == macs, sync.watch(requested), await Self.confirmed(requested, sync: sync) {
            renewing = true
            do {
              try await Self.watching(.seconds(90), macs: macs, sync: sync)
            } catch { break }
            continue
          }
          renewing = false
          let waiting = requested.contains { sync.reads.state($0.query, macID: $0.macID).isWaiting }
          quick = waiting ? quick + 1 : 0
          let wait = Self.wait(afterQuickCheck: quick, interval: interval)
          do {
            try await Self.pause(wait, before: requested, waiting: waiting, linked: linked, sync: sync)
          } catch { break }
        }
        if requested.contains(where: sync.reads.watched.contains) {
          sync.unwatch(requested)
        }
        for address in requested {
          await sync.release(address.query, macID: address.macID)
        }
      }
  }
}

/// No sign-in on this iPhone reads a Mac's repositories: one tap asks that Mac for its own, as Settings does, with how it went.
struct MacSignInNotice: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let macID: UUID
  let provider: HostingAccount.Provider
  @State private var asking = false

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      SlateNotice(icon: "triangle-alert", text: String(localized: "Sign in to \(provider.title) on this iPhone to read pull requests and issues."),
                  action: asking ? nil : String(localized: "Use \(Feed(store: store, sync: sync).mac(macID).name)'s sign-in"))
      {
        Task {
          asking = true
          await sync.useSignIn(from: macID, provider: provider, store: store)
          asking = false
        }
      }
      if let note = sync.signInNotes[provider.rawValue] {
        Text(note).slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 4)
      }
    }
  }
}

/// Displays a failed page's retry where the next page would have appeared.
struct HostSearchFooter<Page: Sendable, Row>: View {
  let search: PagedSearch<Page, Row>
  let gap: HostListGap?
  let refresh: () async -> Void

  var body: some View {
    if let message = search.failure ?? gap?.message {
      SlateNotice(icon: "triangle-alert", text: message, action: String(localized: "Retry")) {
        Task {
          if search.failure != nil {
            await search.loadMore(retry: true)
          } else {
            await refresh()
          }
        }
      }
      .disabled(search.loading || search.retrying)
      .padding(16)
    } else if case let .signIn(macID, provider) = gap {
      MacSignInNotice(macID: macID, provider: provider).padding(16)
    }
    if search.hasMore {
      Spinner(size: 16, color: Slate.mutedForeground).frame(maxWidth: .infinity, minHeight: 64)
        .task(id: search.pageVersion) { await search.loadMore() }
    }
  }
}

/// What a page says where its content will appear, while none of it has loaded or was saved.
enum PageGap: Equatable {
  /// A read that can fill the page is on its way, or about to be.
  case loading
  /// Why the reads failed.
  case failed(String)
  /// The Mac is asleep or offline, so nothing answers yet.
  case away(MacReach)
  /// The Mac doesn't have it any more.
  case gone

  /// From the reads that can fill the page; nil once they have answered. One still on its way may fill it, so another's failure
  /// waits for it. An answer stays one while it is read again, but a saved "gone" may be out of date, so the Mac is asked first.
  init?(_ reads: [ReadViewState], away: MacReach? = nil) {
    let unanswered = reads.filter { $0.data == nil && ($0.isCached || !$0.isUnavailable) }
    if unanswered.contains(where: { $0.message == nil }) {
      self = away.map(Self.away) ?? .loading
    } else if reads.contains(where: \.isUnavailable) {
      self = .gone
    } else if let message = unanswered.first?.message {
      self = .failed(message)
    } else {
      return nil
    }
  }
}

extension Feed {
  /// What a page of this Mac's says while it has nothing to show, from the reads that can fill it.
  func pageGap(_ addresses: [ReadAddress], mac: MacBadge) -> PageGap? {
    // The sample reads nothing, so only what it holds counts.
    let addresses = store.isPreview ? addresses.filter { sync.reads.states[$0] != nil } : addresses
    guard !addresses.isEmpty else { return nil }
    if !store.isPreview, sync.readsStopped(macID: mac.id) {
      return .failed(CompanionReadService.notRefreshed)
    }
    return PageGap(addresses.map { sync.reads.state($0.query, macID: $0.macID) }, away: away(mac))
  }

  /// How an asleep or offline Mac reads, when nothing will answer.
  func away(_ mac: MacBadge) -> MacReach? {
    switch macState(mac) {
    case .asleep: .asleep(since: mac.lastContact)
    case let .offline(since): .offline(lastSeen: since)
    case .normal, .stale: nil
    }
  }
}

/// A page's gap, at the top of where its content will appear. Refresh asks for its reads again.
struct PageGapView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let gap: PageGap
  let mac: MacBadge
  let addresses: [ReadAddress]
  /// What says the Mac doesn't have it any more.
  var gone: String?
  @State private var refreshing = false

  var body: some View {
    switch gap {
    case .loading:
      LoadingLine()
    case let .failed(message):
      NoticeRow(icon: "circle-alert", text: message, tone: .warn, action: String(localized: "Refresh"), busy: refreshing) {
        refreshing = true
        Task {
          await sync.reload(addresses, store: store)
          refreshing = false
        }
      }
    case let .away(reach):
      let line = reach.line(denied: false)
      NoticeRow(icon: line.icon ?? "wifi-off", text: mac.name, detail: line.text, tone: .neutral)
    case .gone:
      if let gone {
        SlateEmpty(icon: "square-terminal", title: gone) {}.padding(.top, 64)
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
        case .update: shell.openOutside(SyncNotice.appStore)
        default: Task { _ = await sync.refresh(store: store, asked: true) }
        }
      } close: {
        closed = message
      }
    }
  }
}

/// The notice itself: the kind's tile, its title and reason, the one thing that fixes it, and a ✕.
struct SyncNoticeRow: View {
  let kind: SyncNotice
  let reason: String
  var busy = false
  let act: () -> Void
  let close: () -> Void

  var body: some View {
    let look = kind.look
    ClosableNotice(icon: look.icon, tint: look.hue.slate, title: kind.title, reason: reason, action: look.action, busy: busy, act: act, close: close)
  }
}

/// A notice with its tile, title and reason, a ✕, and the one thing that fixes it under a line, if anything does.
struct ClosableNotice: View {
  let icon: String
  let tint: Color
  let title: String
  let reason: String
  var action: String?
  var busy = false
  let act: () -> Void
  let close: () -> Void

  var body: some View {
    SlateCard {
      NoticeLine(icon: icon, tint: tint, title: title, detail: reason) {
        SlateIconButton(icon: "x", color: Slate.mutedForeground, label: String(localized: "Close"), action: close)
      }
      if let action {
        SlateDivider()
        if busy {
          Spinner(size: 16, color: Slate.mutedForeground).padding(.horizontal, 16).frame(minHeight: 44)
        } else {
          Button(action, action: act).buttonStyle(SlateButtonStyle(kind: .ghost))
        }
      }
    }
    .accessibilityElement(children: .contain)
  }
}

/// The kind of problem a shown sync message is about, which titles its notice.
enum SyncNotice: Equatable {
  /// A Mac too old for this iPhone's requests, or one that no longer knows this iPhone, by name when the message has it.
  case signIn, wait, full, offline, update(mac: String?), pairing(mac: String?), clock, locked, notSent, refresh

  init(_ message: String) {
    let pairing: [PairingError] = [.expired, .revoked, .wrongAccount, .wrongDevice, .invalidSignature, .invalidInvitationProof, .codeRejected]
    let notSent: [OutboxError] = [.storageUnavailable, .full, .unavailable, .expired, .invalidReceipt]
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
    case _ where message.hasSuffix(CompanionSyncService.removedPhone): .pairing(mac: String(message.dropLast(CompanionSyncService.removedPhone.count)))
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
    case let .pairing(mac): mac.map { String(localized: "\($0) doesn’t recognize this iPhone") } ?? String(localized: "Your Mac doesn’t recognize this iPhone")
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
    // Only this iPhone's own update has a fix here; an older Mac updates from its own sidebar.
    case .update(mac: nil): ("circle-arrow-down", .blue, String(localized: "Open App Store"))
    case .update: ("circle-arrow-down", .blue, nil)
    case .wait: ("clock", .amber, nil)
    case .full: ("hard-drive", .red, String(localized: "Manage Storage"))
    case .offline: ("wifi-off", .grey, String(localized: "Retry"))
    case .pairing: ("link-2-off", .red, String(localized: "Pair again"))
    case .clock: ("clock-alert", .amber, String(localized: "Open Settings"))
    case .locked: ("lock", .grey, nil)
    }
  }

  /// The app's App Store page, which iOS opens in the App Store app.
  static let appStore = URL(string: "https://apps.apple.com/app/id6834653549")!

  /// How a Mac that no longer confirms this iPhone is named in its note.
  private static let unconfirmed = " isn't confirming this iPhone"
}

/// Opens Settings, for an iCloud sign-in only the user can renew there. iOS opens Shifting's own page; its Back leads to the
/// account at the top.
struct OpenSettingsButton: View {
  var body: some View {
    Button("Open Settings") { Self.open() }.buttonStyle(SlateButtonStyle(kind: .outline))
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
