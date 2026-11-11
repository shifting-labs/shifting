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
import ByteQuaySync
import SwiftUI

struct AssistantReadStatus: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let state: ReadViewState
  let macID: UUID
  let query: ReadQuery

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      if state.isWaiting, state.data == nil {
        ProgressView("Waiting for Mac…")
      } else {
        ReadStatusView(state: state)
      }
      if !sync.accountVerified {
        Label("Connection not verified · Reconnect to refresh this view.", systemImage: "wifi.slash")
      } else if state.isStale {
        Text("No current update. The Mac may be asleep or disconnected; last contact does not confirm it is available.")
      }
      Button(state.message == nil ? "Refresh" : "Retry refresh", systemImage: "arrow.clockwise") {
        Task {
          await sync.refresh(store: store)
          await sync.load(query, macID: macID, store: store)
        }
      }
      .frame(minHeight: 44)
      .accessibilityLabel("Refresh \(store.macName(macID))")
      .accessibilityIdentifier("assistantRefresh")
    }.font(.caption).foregroundStyle(.secondary)
  }
}

struct AssistantTodayView: View {
  @Environment(CompanionSyncService.self) private var sync
  let mac: CompanionMac
  private var state: ReadViewState {
    sync.reads.state(.assistantToday, macID: mac.id)
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      VStack(alignment: .leading, spacing: 4) {
        Label(mac.name, systemImage: "desktopcomputer").font(.subheadline.weight(.semibold))
        Text("Last contact \(mac.lastContact.formatted(.relative(presentation: .numeric)))").font(.caption).foregroundStyle(.secondary)
        AssistantReadStatus(state: state, macID: mac.id, query: .assistantToday)
      }
      if case let .assistantToday(today) = state.data {
        if today.attention.isEmpty {
          Text("No attention cards in this Mac's latest update.").font(.subheadline).foregroundStyle(.secondary)
        }
        attention("Needs you", cards: today.attention.filter { ["APPROVAL_REQUIRED", "ANSWER_REQUIRED", "PROPOSAL", "ATTENTION"].contains($0.state) })
        attention("Running", cards: today.attention.filter { $0.state == "PROGRESS" })
        attention("Results", cards: today.attention.filter { ["RESULT_READY", "COMPLETED"].contains($0.state) })
        AssistantSectionHeading(title: "Today", count: today.items.count)
        Surface {
          Text(today.day).font(.caption).foregroundStyle(.secondary)
          if !today.enabled {
            Text("Today is disabled on this Mac.").foregroundStyle(.secondary)
          }
          switch today.state {
          case "NONE": Text("No agenda has been prepared on this Mac.")
          case "RUNNING": Label("The Mac is preparing Today…", systemImage: "clock")
          case "FAILED": Label("Today could not be prepared", systemImage: "exclamationmark.circle")
          default: EmptyView()
          }
          if let summary = today.summary, !summary.isEmpty {
            Text(summary).textSelection(.enabled)
          }
          if let failure = today.failure, !failure.isEmpty {
            Text(failure).foregroundStyle(.secondary)
          }
          if let generated = today.agendaGeneratedAt {
            Text("Agenda prepared \(Date(timeIntervalSince1970: Double(generated) / 1000).formatted(date: .abbreviated, time: .shortened))")
              .font(.caption).foregroundStyle(.secondary)
          }
          if today.items.isEmpty, today.state == "READY" {
            Text("No planned items in this Mac's agenda.")
          }
        }
        ForEach(today.items, id: \.id) { item in
          AssistantCard(color: item.status == "done" ? .green : CompanionStyle.accent, symbol: item.status == "done" ? "checkmark.circle" : "list.bullet") {
            Text(item.title).font(.subheadline.weight(.semibold))
            Text(item.status.capitalized).font(.caption).foregroundStyle(.secondary)
            if !item.action.isEmpty {
              Text(item.action).font(.subheadline.weight(.medium))
            }
            if !item.reason.isEmpty {
              Text(item.reason).foregroundStyle(.secondary)
            }
            if let done = item.doneText {
              Text(done)
            }
            OriginLabel(macID: mac.id)
            reference(item.reference)
            if item.truncated {
              shortened
            }
          }
        }
        if today.truncated {
          Text("This bounded view omits some cards or text. Open ByteQuay on the Mac for the complete view.").font(.footnote).foregroundStyle(.secondary)
        }
      } else if state.isUnavailable {
        ContentUnavailableView("Today unavailable", systemImage: "calendar.badge.exclamationmark", description: Text("The Mac could not supply this view. Refresh to request it again."))
      } else if state.message != nil {
        ContentUnavailableView("Could not load Today", systemImage: "exclamationmark.circle", description: Text("Retry when this iPhone and the Mac can reconnect."))
      }
    }
  }

  @ViewBuilder
  private func attention(_ title: LocalizedStringKey, cards: [ReadAssistantAttention]) -> some View {
    if !cards.isEmpty {
      AssistantSectionHeading(title: title, count: cards.count)
      ForEach(cards, id: \.id) { card in
        AssistantCard(color: card.state == "PROGRESS" ? CompanionStyle.accent : ["RESULT_READY", "COMPLETED"].contains(card.state) ? .green : .orange,
                      symbol: card.state == "PROGRESS" ? "circle.dotted" : ["RESULT_READY", "COMPLETED"].contains(card.state) ? "checkmark.circle" : "questionmark.circle")
        {
          ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline) {
              Text(card.title).font(.subheadline.weight(.semibold))
              Spacer(minLength: 8)
              time(card.occurredAt)
            }
            VStack(alignment: .leading, spacing: 4) {
              Text(card.title).font(.subheadline.weight(.semibold))
              time(card.occurredAt)
            }
          }
          Text(card.message).font(.subheadline).textSelection(.enabled)
          OriginLabel(macID: mac.id)
          Text(card.state.replacingOccurrences(of: "_", with: " ").capitalized).font(.caption).foregroundStyle(.secondary)
          if let expires = card.expiresAt {
            let deadline = Date(timeIntervalSince1970: Double(expires) / 1000)
            Text(deadline <= .now ? "Decision deadline passed" : "Decision expires \(deadline.formatted(date: .abbreviated, time: .shortened))")
              .font(.caption).foregroundStyle(.secondary)
          }
          reference(card.reference)
          if ["APPROVAL_REQUIRED", "ANSWER_REQUIRED"].contains(card.state) {
            Text("Open the task to review the exact decision and its current deadline.").font(.caption).foregroundStyle(.secondary)
          }
          if card.truncated {
            shortened
          }
        }
      }
    }
  }

  private func time(_ milliseconds: Int64) -> some View {
    Text(Date(timeIntervalSince1970: Double(milliseconds) / 1000), style: .relative)
      .font(.caption).foregroundStyle(.secondary)
  }

  @ViewBuilder
  private func reference(_ reference: ReadAssistantReference?) -> some View {
    if let reference {
      AssistantReferenceLink(reference: reference, macID: mac.id, sourceGrant: state.sourceGrant)
    } else {
      Text("Open this item on the Mac.").font(.footnote).foregroundStyle(.secondary)
    }
  }

  private var shortened: some View {
    Text("Card shortened for iPhone. Open its source for more detail.").font(.caption).foregroundStyle(.secondary)
  }
}

struct AssistantHomeTodayView: View {
  @Environment(CompanionSyncService.self) private var sync
  @State private var showAllResults = false
  let macs: [CompanionMac]

  private func cards(_ mac: CompanionMac, states: [String]) -> [ReadAssistantAttention] {
    guard case let .assistantToday(today) = sync.reads.state(.assistantToday, macID: mac.id).data else { return [] }
    return today.attention.filter { states.contains($0.state) }
  }

  private var resultCount: Int {
    macs.reduce(0) { $0 + cards($1, states: ["RESULT_READY", "COMPLETED"]).count }
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      ForEach(macs) { mac in
        let state = sync.reads.state(.assistantToday, macID: mac.id)
        if state.isStale || state.data == nil || !sync.accountVerified {
          VStack(alignment: .leading, spacing: 4) {
            AssistantOrigin(macID: mac.id)
            AssistantReadStatus(state: state, macID: mac.id, query: .assistantToday)
            if state.isUnavailable {
              Text("Today unavailable").designFont(16)
            } else if state.message != nil, state.data == nil {
              Text("Could not load Today").designFont(16)
            }
          }
        }
        if case let .assistantToday(today) = state.data, today.attention.isEmpty {
          Text("No attention cards in this Mac's latest update.")
            .designFont(14).foregroundStyle(CompanionStyle.secondaryText)
        }
      }
      group("Needs you", states: ["APPROVAL_REQUIRED", "ANSWER_REQUIRED", "PROPOSAL", "ATTENTION"])
      group("Running", states: ["PROGRESS"])
      group("Results", states: ["RESULT_READY", "COMPLETED"], previewLimit: showAllResults ? nil : 2)
      if resultCount > 2 {
        Button {
          showAllResults.toggle()
        } label: {
          if showAllResults {
            Text("Show fewer results")
          } else {
            Text("Show all \(resultCount) results")
          }
        }
        .designFont(14).frame(minHeight: 44).padding(.horizontal, 4)
        .accessibilityValue(showAllResults ? "Expanded" : "Collapsed")
        .accessibilityIdentifier("assistantResultsToggle")
      }
      ForEach(macs) { mac in
        if case let .assistantToday(today) = sync.reads.state(.assistantToday, macID: mac.id).data, today.truncated {
          VStack(alignment: .leading, spacing: 4) {
            AssistantOrigin(macID: mac.id)
            Text("This bounded view omits some cards or text. Open ByteQuay on the Mac for the complete view.")
              .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
          }
        }
      }
    }
  }

  @ViewBuilder
  private func group(_ title: LocalizedStringKey, states: [String], previewLimit: Int? = nil) -> some View {
    let matching = macs.flatMap { mac in cards(mac, states: states).map { (macID: mac.id, card: $0) } }
    let visible = Array(matching.prefix(previewLimit ?? matching.count))
    if !matching.isEmpty {
      AssistantSectionHeading(title: title, count: matching.count, isPartial: macs.contains { mac in
        if case let .assistantToday(today) = sync.reads.state(.assistantToday, macID: mac.id).data {
          return today.truncated
        }
        return false
      })
      ForEach(macs) { mac in
        ForEach(visible.filter { $0.macID == mac.id }.map(\.card), id: \.id) { card in
          let source = sync.reads.state(.assistantToday, macID: mac.id).sourceGrant
          if let reference = card.reference {
            AssistantReferenceButton(reference: reference, macID: mac.id, sourceGrant: source) {
              AssistantAttentionCard(card: card, macID: mac.id)
            }
          } else {
            AssistantAttentionCard(card: card, macID: mac.id)
              .accessibilityHint("Open this item on the Mac.")
          }
        }
      }
    }
  }
}

struct AssistantAttentionCard: View {
  @Environment(\.dynamicTypeSize) private var textSize
  let card: ReadAssistantAttention
  let macID: UUID

  private var color: Color {
    card.state == "PROGRESS" ? CompanionStyle.accent : ["RESULT_READY", "COMPLETED"].contains(card.state) ? CompanionStyle.success : AssistantPalette.warning
  }

  var body: some View {
    AssistantCard(color: color, symbol: card.state == "PROGRESS" ? "loader-circle" : ["RESULT_READY", "COMPLETED"].contains(card.state) ? "circle-check" : "message-circle-question", rail: card.state == "PROGRESS" || ["RESULT_READY", "COMPLETED"].contains(card.state) ? nil : Color(red: 212 / 255, green: 167 / 255, blue: 44 / 255)) {
      HStack(alignment: .top, spacing: 10) {
        VStack(alignment: .leading, spacing: 3) {
          Text(card.title).designFont(16).foregroundStyle(CompanionStyle.primaryText)
            .lineSpacing(2).padding(.vertical, 1)
            .fixedSize(horizontal: false, vertical: true)
          Text(card.message).designFont(13, relativeTo: .caption)
            .foregroundStyle(CompanionStyle.secondaryText)
            .lineLimit(textSize.isAccessibilitySize ? nil : 1).frame(minHeight: 18)
          AssistantOrigin(macID: macID).padding(.top, 4)
          if card.truncated {
            Text("Card shortened for iPhone.").designFont(12, relativeTo: .caption)
              .foregroundStyle(CompanionStyle.secondaryText)
          }
        }.frame(maxWidth: .infinity, alignment: .leading)
        if !textSize.isAccessibilitySize {
          time
        }
      }
      if textSize.isAccessibilitySize {
        time
      }
    }
    .accessibilityElement(children: .combine)
    .accessibilityValue(card.state.replacingOccurrences(of: "_", with: " ").capitalized)
  }

  @ViewBuilder
  private var time: some View {
    if let expires = card.expiresAt {
      let deadline = Date(timeIntervalSince1970: Double(expires) / 1000)
      if deadline > .now {
        HStack(spacing: 3) {
          Text(timerInterval: Date.now ... deadline, countsDown: true).monospacedDigit()
          Text("left")
        }
        .designFont(13, relativeTo: .caption).fixedSize()
        .foregroundStyle(CompanionStyle.secondaryText)
      } else {
        Text("Expired").designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
      }
    } else {
      AssistantRelativeTime(milliseconds: card.occurredAt)
    }
  }
}

struct AssistantSectionHeading: View {
  let title: LocalizedStringKey
  var count: Int?
  var isPartial = false

  var body: some View {
    HStack(spacing: 6) {
      Text(title).textCase(.uppercase).designFont(13, weight: .semibold, relativeTo: .caption)
      if let count {
        Text(count, format: .number).designFont(13, weight: .medium, relativeTo: .caption)
        if isPartial {
          Text("shown").designFont(13, relativeTo: .caption)
        }
      }
    }
    .frame(minHeight: 18)
    .tracking(0.2)
    .foregroundStyle(CompanionStyle.secondaryText)
    .padding(.top, 8).padding(.horizontal, 4)
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isHeader)
  }
}

struct AssistantCard<Content: View>: View {
  let color: Color
  let symbol: String
  var rail: Color?
  @ViewBuilder var content: Content

  var body: some View {
    HStack(alignment: .top, spacing: 10) {
      Group {
        if ["loader-circle", "circle-check", "message-circle-question", "list-checks", "git-pull-request", "circle-dot"].contains(symbol) {
          DesignIcon(symbol, size: 18)
        } else {
          Image(systemName: symbol).font(.system(size: 18))
        }
      }
      .foregroundStyle(color).frame(width: 22, height: 21, alignment: .leading).accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 4) { content }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.vertical, 13).padding(.leading, 19).padding(.trailing, 15)
    .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
    .overlay(alignment: .leading) {
      RoundedRectangle(cornerRadius: 2).fill(rail ?? color).frame(width: 3).padding(.vertical, 13).padding(.leading, 7)
    }
    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(CompanionStyle.border) }
  }
}

struct AssistantOrigin: View {
  @Environment(AppStore.self) private var store
  let macID: UUID

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon("monitor", size: 14).foregroundStyle(AssistantPalette.teal)
      Text(store.macName(macID)).designFont(13, relativeTo: .caption)
        .foregroundStyle(CompanionStyle.secondaryText)
    }.frame(minHeight: 18)
  }
}

struct AssistantRelativeTime: View {
  let milliseconds: Int64
  var clock = false

  var body: some View {
    Group {
      if clock {
        Text(Date(timeIntervalSince1970: Double(milliseconds) / 1000), format: .dateTime.hour(.defaultDigits(amPM: .omitted)).minute())
      } else {
        Text(Date(timeIntervalSince1970: Double(milliseconds) / 1000), style: .relative)
      }
    }
    .designFont(13, relativeTo: .caption).monospacedDigit()
    .foregroundStyle(CompanionStyle.secondaryText).fixedSize().frame(minHeight: 21)
  }
}

enum AssistantPalette {
  static let bubble = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 37 / 255, green: 53 / 255, blue: 76 / 255, alpha: 1) : UIColor(red: 221 / 255, green: 244 / 255, blue: 255 / 255, alpha: 1) })
  static let warning = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 234 / 255, green: 196 / 255, blue: 121 / 255, alpha: 1) : UIColor(red: 154 / 255, green: 103 / 255, blue: 0, alpha: 1) })
  static let teal = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 118 / 255, green: 201 / 255, blue: 194 / 255, alpha: 1) : UIColor(red: 27 / 255, green: 124 / 255, blue: 131 / 255, alpha: 1) })
  static let conversation = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 30 / 255, green: 32 / 255, blue: 37 / 255, alpha: 1) : .white })
}
