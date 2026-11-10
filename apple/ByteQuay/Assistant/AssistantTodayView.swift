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
      Surface {
        Label(mac.name, systemImage: "desktopcomputer").font(.headline)
        Text("Last contact \(mac.lastContact.formatted(.relative(presentation: .numeric)))").font(.caption).foregroundStyle(.secondary)
        AssistantReadStatus(state: state, macID: mac.id, query: .assistantToday)
      }
      if case let .assistantToday(today) = state.data {
        Text("Updates and attention").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
        if today.attention.isEmpty {
          Text("No attention cards in this Mac's latest update.").foregroundStyle(.secondary)
        }
        ForEach(today.attention, id: \.id) { card in
          Surface {
            Text(card.state.replacingOccurrences(of: "_", with: " ").capitalized).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            Text(card.title).font(.headline)
            Text(card.message).textSelection(.enabled)
            OriginLabel(macID: mac.id)
            if let expires = card.expiresAt {
              let deadline = Date(timeIntervalSince1970: Double(expires) / 1000)
              Text(deadline <= .now ? "Decision deadline passed" : "Decision expires \(deadline.formatted(date: .abbreviated, time: .shortened))")
                .font(.caption).foregroundStyle(.secondary)
            }
            reference(card.reference)
            if ["APPROVAL_REQUIRED", "ANSWER_REQUIRED"].contains(card.state) {
              Text("Open the task to review the exact decision and its current deadline.").font(.footnote).foregroundStyle(.secondary)
            }
            if card.truncated {
              shortened
            }
          }
        }
        Text("Today").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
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
          Surface {
            Text(item.status.capitalized).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            Text(item.title).font(.headline)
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
