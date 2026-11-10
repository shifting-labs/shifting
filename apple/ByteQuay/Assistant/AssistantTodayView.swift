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

struct AssistantSectionHeading: View {
  let title: LocalizedStringKey
  var count: Int?

  var body: some View {
    HStack(spacing: 6) {
      Text(title).textCase(.uppercase)
      if let count {
        Text(count, format: .number)
      }
    }
    .font(.caption.weight(.semibold))
    .foregroundStyle(.secondary)
    .padding(.top, 4)
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isHeader)
  }
}

struct AssistantCard<Content: View>: View {
  let color: Color
  let symbol: String
  @ViewBuilder var content: Content

  var body: some View {
    HStack(alignment: .top, spacing: 10) {
      Image(systemName: symbol).font(.system(size: 17)).foregroundStyle(color).frame(width: 20).accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 6) { content }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(12)
    .padding(.leading, 4)
    .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 12))
    .overlay(alignment: .leading) {
      RoundedRectangle(cornerRadius: 1).fill(color).frame(width: 2).padding(.vertical, 12).padding(.leading, 6)
    }
    .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(.primary.opacity(0.08)) }
  }
}
