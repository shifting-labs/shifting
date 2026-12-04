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

/// What Home's header says in its middle. One state at a time, the one that most needs the user first.
enum Now: Equatable {
  /// Nothing in flight: the screen's name.
  case quiet
  /// Sends that failed and wait on their cards in Decide.
  case failed(Int)
  /// Requests this iPhone sent that no Mac has taken yet.
  case sending(Int)
  /// The one task running: its title and when it started.
  case running(title: String, since: Date)
  case runningMany(Int)
  /// A task that just ended, said for a moment.
  case ended(title: String, status: TaskStatus)

  static func of(failed: Int, sending: Int, running: [(title: String, since: Date)], ended: (title: String, status: TaskStatus)?) -> Now {
    if failed > 0 {
      return .failed(failed)
    }
    if sending > 0 {
      return .sending(sending)
    }
    if let ended {
      return .ended(title: ended.title, status: ended.status)
    }
    if running.count == 1, let only = running.first {
      return .running(title: only.title, since: only.since)
    }
    return running.isEmpty ? .quiet : .runningMany(running.count)
  }
}

/// The middle of Home's header: the screen's name, or a button while something of the user's is in flight. A send that failed has a
/// red icon and opens Decide, where its card is; requests on their way and tasks running on a Mac open a short list.
struct NowCapsule: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions
  /// The tasks running at the last look, so one that leaves can be named.
  @State private var titles: [String: String] = [:]
  @State private var ended: (title: String, status: TaskStatus)?
  /// The room "59:59" takes in the capsule's type.
  @ScaledMetric(relativeTo: .subheadline) private var minutes: CGFloat = 38

  /// How long a task that just ended is said.
  static let endedFor: Duration = .seconds(4)

  var body: some View {
    let failed = home.cards.count { card in
      if case .failed = card.phase {
        return true
      }
      return false
    }
    let now = Now.of(failed: failed, sending: Self.sending(store: store, sync: sync).count,
                     running: home.rows.map { ($0.row.title, Date(milliseconds: $0.row.startedAt)) }, ended: ended)
    Group {
      switch now {
      case .quiet:
        HeaderTitle(text: "Assistant")
      case let .failed(count):
        capsule(count == 1 ? String(localized: "1 didn’t go through") : String(localized: "\(count) didn’t go through"), opens: false,
                hint: String(localized: "Shows it in Decide"))
        {
          DesignIcon("circle-alert", size: 16).foregroundStyle(Slate.destructive)
        } action: {
          memory.tab = .decide
        }
      case let .sending(count):
        capsule(count == 1 ? String(localized: "Sending") : String(localized: "Sending \(count)"), opens: true, hint: String(localized: "Shows what is in flight")) {
          Spinner(size: 16, color: Slate.mutedForeground)
        } action: {
          list()
        }
      case let .running(title, since):
        capsule(title, opens: true, hint: String(localized: "Shows what is running")) {
          working
        } trailing: {
          // The time keeps its width, an hour's too; the title gives way.
          Ticker(start: since).foregroundStyle(Slate.mutedForeground).frame(minWidth: Date.now.timeIntervalSince(since) < 3600 ? minutes : minutes * 1.6).layoutPriority(1)
        } action: {
          list()
        }
      case let .runningMany(count):
        capsule(String(localized: "\(count) running"), opens: true, hint: String(localized: "Shows what is running")) { working } action: { list() }
      case let .ended(title, status):
        let look: (icon: String, hue: Hue, words: String) = switch status {
        case .failed: ("circle-alert", .red, String(localized: "\(title) failed"))
        case .stopped: ("circle-stop", .grey, String(localized: "\(title) stopped"))
        default: ("check", .green, String(localized: "\(title) finished"))
        }
        capsule(look.words, opens: false, hint: nil) {
          DesignIcon(look.icon, size: 16).foregroundStyle(look.hue.slate)
        } action: {}
      }
    }
    .onChange(of: home.rows.map(\.row.taskID), initial: true) { before, after in
      // A task that left the running ones is named for a moment, as its Mac's snapshot says it ended.
      if let gone = before.first(where: { !after.contains($0) }), let title = titles[gone], let status = store.tasks.first(where: { $0.id == gone })?.status,
         [.completed, .failed, .stopped].contains(status)
      {
        ended = (title, status)
        Task {
          try? await Task.sleep(for: Self.endedFor)
          ended = nil
        }
      }
      titles = Dictionary(home.rows.map { ($0.row.taskID, $0.row.title) }) { first, _ in first }
    }
  }

  private var working: some View {
    Pulse(size: 16, color: Slate.infoText)
  }

  private func capsule(_ words: String, opens: Bool, hint: String?, @ViewBuilder tile: () -> some View, @ViewBuilder trailing: () -> some View = { EmptyView() },
                       action: @escaping () -> Void) -> some View
  {
    Button(action: action) {
      HStack(spacing: 8) {
        tile()
        Text(words).lineLimit(1).truncationMode(.tail)
        trailing()
        if opens {
          DesignIcon("chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
        }
      }
    }
    .buttonStyle(SlateButtonStyle(kind: .outline))
    // The header's middle is narrow; past this size the words would no longer fit beside the buttons.
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .accessibilityLabel(words)
    .accessibilityHint(hint ?? "")
    .accessibilityIdentifier("nowCapsule")
  }

  private func list() {
    overlays.popover(.top, top: 48) { NowList(home: home, actions: actions) }
  }

  /// Requests this iPhone sent within the last minute that no Mac has taken yet; after that a card says what became of them.
  @MainActor static func sending(store: AppStore, sync: CompanionSyncService) -> [OutboxEntry] {
    guard !store.isPreview else { return [] }
    return sync.outbox.visibleEntries.filter {
      [.localUnsent, .deliveryUnconfirmed, .cloudSubmitted].contains($0.state()) && Date.now.timeIntervalSince($0.request.createdAt) < Feed.answerTimeout
    }
  }
}

/// What is in flight, under the header: each request still on its way, with a ✕ that takes it back, each running task as its row,
/// which opens the task, and a way to every task.
struct NowList: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(HomeMemory.self) private var memory
  let home: HomeModel
  let actions: HomeActions

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    VStack(alignment: .leading, spacing: 0) {
      ForEach(NowCapsule.sending(store: store, sync: sync)) { entry in
        let mac = feed.mac(entry.request.destinationMacID)
        TileRow {
          Spinner(size: 14, color: Slate.foreground)
        } words: {
          Text(words(entry)).lineLimit(1).truncationMode(.tail)
          Text("Sending to \(mac.name)").slateCaption().lineLimit(1)
        } trailing: {
          SlateIconButton(icon: "x", color: Slate.mutedForeground, label: String(localized: "Cancel")) {
            Task {
              if await !sync.withdraw(entry.id) {
                overlays.show(toast: String(localized: "Couldn’t take it back. \(mac.name) may already have it."))
              }
            }
          }
        }
        .padding(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 4))
      }
      ForEach(home.rows) { row in
        RunningRow(row: row) {
          overlays.dismiss()
          actions.openTask(row.row.taskID, mac: row.mac)
        }
      }
      Button {
        overlays.dismiss()
        shell.select(.work)
        shell.workPath.append(WorkListRoute.tasks)
      } label: {
        HStack(spacing: 8) {
          Text("All tasks").frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-right", size: 16).foregroundStyle(Slate.mutedForeground)
        }
        .slateText(.ui).foregroundStyle(Slate.foreground)
        .padding(.horizontal, 16).frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .overlay(alignment: .top) { SlateDivider() }
    }
    .frame(maxWidth: 420)
  }

  /// What a request on its way is: the action its card holds, or a message.
  private func words(_ entry: OutboxEntry) -> String {
    switch entry.request.operation {
    case let .homeAction(card, _, _, _):
      memory.holds.first { $0.item == card && $0.mac == entry.request.destinationMacID }?.present ?? String(localized: "Your answer")
    case .assistantMessage: String(localized: "Your message")
    default: String(localized: "Your request")
    }
  }
}
