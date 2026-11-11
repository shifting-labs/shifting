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

struct AttentionTaskRoute: Hashable {
  let macID: UUID
  let workspaceID: String
  let taskID: String

  init(_ entry: AttentionEntry) {
    macID = entry.macID; workspaceID = entry.workspaceID; taskID = entry.taskID
  }
}

struct AttentionInboxView: View {
  @Environment(AppStore.self) private var store
  @State private var unreadOnly = true
  @State private var macID: UUID?
  @State private var destination: AttentionTaskRoute?

  init(macID: UUID? = nil, unreadOnly: Bool = true) {
    _macID = State(initialValue: macID)
    _unreadOnly = State(initialValue: unreadOnly)
  }

  var body: some View {
    TimelineView(.periodic(from: .now, by: 30)) { context in
      let rows = store.isPreview ? [] : store.attention.visible(macID: macID, unreadOnly: unreadOnly, now: context.date)
      let unreadCount = store.isPreview ? 0 : store.attention.visible(macID: macID, unreadOnly: true, now: context.date).count
      LazyVStack(alignment: .leading, spacing: 10) {
        Menu {
          Picker("Inbox Mac", selection: $macID) {
            Text("All Macs").tag(UUID?.none)
            ForEach(macOptions, id: \.id) { mac in Text(mac.name).tag(Optional(mac.id)) }
          }
        } label: {
          HStack(spacing: 6) {
            DesignIcon(macID == nil ? "layout-grid" : "monitor", size: 16)
            Text(macOptions.first(where: { $0.id == macID })?.name ?? "All Macs")
            DesignIcon("chevron-down", size: 14)
          }
          .designFont(14, weight: .semibold, relativeTo: .subheadline)
          .padding(.horizontal, 12).frame(minHeight: 44)
          .foregroundStyle(CompanionStyle.primaryText)
          .background(CompanionStyle.surface, in: Capsule())
          .overlay { Capsule().strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
        }
        .accessibilityIdentifier("inboxMacScope")
        WorkSegmentedControl {
          WorkSegmentButton("Unread (\(unreadCount))", selected: unreadOnly) { unreadOnly = true }
            .accessibilityIdentifier("inboxUnread")
          WorkSegmentButton("All", selected: !unreadOnly) { unreadOnly = false }
            .accessibilityIdentifier("inboxAll")
        }
        Text("Results and decisions from your Macs. Open a task to see its current details.")
          .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
        if !store.isPreview, store.attention.isTruncated(macID: macID) {
          Label("Some inbox items could not be included. Existing items and read marks have been kept.", systemImage: "exclamationmark.circle")
            .font(.footnote).foregroundStyle(.orange)
        }
        if let message = store.attention.message, !store.isPreview {
          Text(message).font(.footnote).foregroundStyle(.orange)
        }
        if rows.isEmpty {
          ContentUnavailableView(unreadOnly ? "No unread items" : "No inbox items", systemImage: "tray",
                                 description: Text(store.isPreview ? "Results and decisions will appear here after pairing a Mac." : "Task results and decisions will appear here. Read and resolved items leave the list after seven days."))
        }
        if !rows.isEmpty {
          WorkSectionHeading(title: "INBOX", count: rows.count)
        }
        ForEach(rows) { entry in
          if let display = entry.display {
            Button {
              destination = AttentionTaskRoute(entry)
              store.attention.markRead(entry)
            } label: {
              WorkStatusCard(color: entry.kind == .decision ? WorkStyle.attention : CompanionStyle.success) {
                HStack(alignment: .top, spacing: 10) {
                  DesignIcon(entry.kind == .decision ? "message-circle-question" : "circle-check", size: 18)
                    .frame(width: 22, alignment: .leading).padding(.top, 1)
                    .foregroundStyle(entry.kind == .decision ? WorkStyle.attention : CompanionStyle.success)
                    .accessibilityHidden(true)
                  VStack(alignment: .leading, spacing: 3) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                      Text(display.item.title).designFont(16).lineSpacing(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                      if entry.readAt == nil {
                        Image(systemName: "circle.fill").font(.caption2).foregroundStyle(CompanionStyle.accent).accessibilityLabel("Unread")
                      }
                    }
                    Text(entry.status(at: context.date)).designFont(13, relativeTo: .caption)
                      .foregroundStyle(entry.kind == .decision ? WorkStyle.attention : CompanionStyle.success)
                    HStack(spacing: 5) {
                      DesignIcon("monitor", size: 14).foregroundStyle(WorkStyle.mac)
                      Text(display.macName).designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                    }.padding(.top, 4)
                    let occurred = Date(timeIntervalSince1970: Double(entry.occurredAt) / 1000)
                    Text(occurred, style: .relative).designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                      .accessibilityLabel(occurred.formatted())
                    if let deadline = display.item.deadline, display.item.status == .pending, deadline > AttentionEntry.milliseconds(context.date) {
                      Text("Decision deadline: \(Date(timeIntervalSince1970: Double(deadline) / 1000).formatted(date: .omitted, time: .standard))")
                        .designFont(13, relativeTo: .caption).foregroundStyle(WorkStyle.attention)
                    }
                    if let contact = store.macs.first(where: { $0.id == entry.macID })?.lastContact {
                      Text("Mac update \(contact.formatted(.relative(presentation: .numeric)))").designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                    } else {
                      Text("Saved on this iPhone · Mac status unavailable").designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
                    }
                  }
                  .frame(maxWidth: .infinity, alignment: .leading)
                }
              }
              .foregroundStyle(CompanionStyle.primaryText)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("attention-\(entry.id)")
            .accessibilityHint("Opens this task on its original Mac and marks this inbox item read on this iPhone.")
          }
        }
      }
    }
    .navigationDestination(item: $destination) { route in
      ConnectedTaskDetail(taskID: route.taskID, macID: route.macID, workspaceID: route.workspaceID)
    }
  }

  private var macOptions: [(id: UUID, name: String)] {
    var names = Dictionary(uniqueKeysWithValues: store.macs.map { ($0.id, $0.name) })
    if !store.isPreview {
      for entry in store.attention.visible() where names[entry.macID] == nil {
        names[entry.macID] = entry.display?.macName
      }
    }
    return names.map { (id: $0.key, name: $0.value) }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
  }
}
