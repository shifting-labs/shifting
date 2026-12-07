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

/// Home's waits for the Macs it asks through iCloud while nothing fresh from them shows: one row a Mac, at the step it is on.
struct HomeWaitRows: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  /// When Home came into view, where a wait's clock starts.
  let shownAt: Date

  var body: some View {
    let waits = Feed(store: store, sync: sync).homeWaits(shownAt: shownAt)
    if !waits.isEmpty {
      // Drawn again when a wait turns late, which nothing it observes would change.
      // Now first, so the first drawing isn't dated at a wait's late time.
      TimelineView(.explicit([.now] + waits.filter(\.step.moving).map { $0.since.addingTimeInterval(HomeWait.lateAfter) })) { context in
        VStack(spacing: 8) {
          ForEach(Feed(store: store, sync: sync, now: context.date).homeWaits(shownAt: shownAt)) { HomeWaitRow(wait: $0) }
        }
      }
    }
  }
}

/// One Mac's wait: the step in words with a spinner and a clock, opening onto the four steps and how long each took. Asleep says
/// when it will answer; late or failed offers Try again.
struct HomeWaitRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let wait: HomeWait
  @State private var open = false

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.controlRadius + 4)
    VStack(spacing: 0) {
      HStack(spacing: 8) {
        Button {
          withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { open.toggle() }
        } label: {
          HStack(spacing: 8) {
            icon
            Sweep(on: wait.step.moving) { sweeping in
              Text(words).slateText(.ui).foregroundStyle(sweeping ? Slate.mutedForeground : Slate.foreground).lineLimit(1)
            }
            .id(words)
            Spacer(minLength: 0)
            if wait.step.moving {
              Ticker(start: wait.since).slateText(.caption).foregroundStyle(Slate.mutedForeground)
              DesignIcon(open ? "chevron-up" : "chevron-down", size: 14).foregroundStyle(Slate.mutedForeground)
            }
          }
          .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!wait.step.moving)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(words)
        .accessibilityValue(wait.step.moving ? Talk.timer(Date.now.timeIntervalSince(wait.since)) : "")
        .accessibilityHint(wait.step.moving ? String(localized: "Shows each step") : "")
        if wait.step == .late || wait.step == .failed {
          Button(String(localized: "Try again"), action: retry).buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
        }
      }
      // Try again keeps an iPhone button's 44 points, inside the row's edge.
      .padding(.leading, 14).padding(.trailing, wait.step.moving ? 12 : 4).padding(.vertical, wait.step == .late || wait.step == .failed ? 4 : 0)
      if open, wait.step.moving {
        VStack(alignment: .leading, spacing: 0) {
          ForEach(0 ..< 4, id: \.self) { index in
            stepRow(index)
          }
        }
        .padding(.horizontal, 14).padding(.vertical, 2)
        .overlay(alignment: .top) { SlateDivider() }
        Text("Through iCloud this takes about 35 s. On the same Wi-Fi it takes under a second.")
          .slateCaption().frame(maxWidth: .infinity, alignment: .leading)
          .padding(EdgeInsets(top: 8, leading: 14, bottom: 12, trailing: 14))
          .overlay(alignment: .top) { SlateDivider() }
      }
    }
    .background(Slate.muted.opacity(0.6), in: shape)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
    .clipShape(shape)
    .accessibilityIdentifier("homeWait")
  }

  @ViewBuilder private var icon: some View {
    switch wait.step {
    case .asleep: DesignIcon("moon", size: 16).foregroundStyle(Slate.warningText)
    case .late: DesignIcon("clock", size: 16).foregroundStyle(Slate.warningText)
    case .failed: DesignIcon("cloud-off", size: 16).foregroundStyle(Slate.destructive)
    case .checking, .sending, .waiting, .reading: Spinner(size: 16, color: Slate.mutedForeground)
    }
  }

  private var words: String {
    let mac = wait.mac.name
    return switch wait.step {
    case .checking: String(localized: "Checking iCloud")
    case .sending: String(localized: "Sending to iCloud")
    case .waiting: String(localized: "Waiting for \(mac) to answer")
    case .reading: String(localized: "Reading \(mac)’s answer")
    case .asleep: String(localized: "\(mac) is asleep · answers when it wakes")
    case .late: String(localized: "No answer from \(mac) yet")
    case .failed: String(localized: "Couldn’t reach iCloud")
    }
  }

  /// Step `index` of four: done with how long it took, the one under way with its own clock, or still to come.
  private func stepRow(_ index: Int) -> some View {
    let titles = [String(localized: "Check iCloud"), String(localized: "Send the request"), String(localized: "\(wait.mac.name) answers"),
                  String(localized: "Show the new list")]
    let current = switch wait.step {
    case .checking: 0
    case .sending: 1
    case .waiting: 2
    default: 3
    }
    let took = index < wait.took.count ? wait.took[index] : nil
    let started = wait.since.addingTimeInterval(wait.took.prefix(index).compactMap(\.self).reduce(0, +))
    return HStack(spacing: 10) {
      if let took, index < current {
        DesignIcon("check", size: 16).foregroundStyle(Slate.successText)
        Text(titles[index]).slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        Text(Talk.span(took)).slateText(.caption).foregroundStyle(Slate.mutedForeground).monospacedDigit()
      } else if index == current {
        Spinner(size: 16, color: Slate.mutedForeground)
        Sweep { sweeping in
          Text(titles[index]).slateText(.ui).foregroundStyle(sweeping ? Slate.mutedForeground : Slate.foreground)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Clock(from: started) { date in
          Text(Talk.span(date.timeIntervalSince(started))).slateText(.caption).foregroundStyle(Slate.mutedForeground).monospacedDigit()
        }
      } else {
        DesignIcon("circle-dashed", size: 16).foregroundStyle(Slate.mutedForeground)
        Text(titles[index]).slateText(.ui).foregroundStyle(Slate.mutedForeground).frame(maxWidth: .infinity, alignment: .leading)
      }
    }
    .frame(minHeight: 36)
    .accessibilityElement(children: .combine)
  }

  private func retry() {
    guard !store.isPreview else { return }
    let mac = wait.mac.id
    Task {
      // A new request rather than another look at the old one, which the Mac may never have seen.
      await sync.release(.assistantHome, macID: mac)
      await sync.reload([ReadAddress(macID: mac, query: .assistantHome)], store: store)
    }
  }
}

extension View {
  /// A list saved hours ago, while Home waits for a new one: faded and grey, its buttons waiting until the new list arrives.
  func savedFaded(_ on: Bool) -> some View {
    opacity(on ? 0.55 : 1).grayscale(on ? 1 : 0).disabled(on)
  }
}

extension EnvironmentValues {
  /// When the saved list Home shows faded was made; nil while Home's list is fresh.
  @Entry var homeSavedAt: Date?
}
