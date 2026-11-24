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

/// A linked Jira ticket or local note in a bottom sheet over Home: its kind, key and state, the title, a grid of details, the
/// description, one list (the ticket's comments, the note's linked tasks and pull requests), and Open in Jira for a ticket.
struct ItemSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.openURL) private var openURL
  @Environment(\.dismiss) private var dismiss
  let sheet: HomeMemory.Sheet

  private var query: ReadQuery? {
    switch sheet.subject.kind {
    case .jira: sheet.subject.ticket.map { .jiraTicket(cloudID: $0.cloudID, issueID: $0.issueID) }
    case .note: sheet.subject.workspaceID.flatMap { workspace in sheet.subject.workItemID.map { .workItem(workspaceID: workspace, workItemID: $0) } }
    default: nil
    }
  }

  var body: some View {
    let state = query.map { sync.reads.state($0, macID: sheet.mac) }
    let model = Model(subject: sheet.subject, data: state?.data)
    VStack(spacing: 0) {
      HStack(spacing: 8) {
        DesignIcon(model.icon, size: 16).foregroundStyle(model.hue.color)
          .frame(width: 30, height: 30).background(model.hue.tint(0.18), in: RoundedRectangle(cornerRadius: 9))
        Text(model.key).bqFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(1).truncationMode(.tail)
          .frame(maxWidth: .infinity, alignment: .leading)
        Text(model.state.0).bqFont(12.5, 22, weight: .medium, relativeTo: .caption).foregroundStyle(model.state.1.color)
          .padding(.horizontal, 9).frame(height: 22).background(model.state.1.tint(0.18), in: Capsule()).fixedSize()
        Button { dismiss() } label: {
          DesignIcon("x", size: 20).foregroundStyle(BQ.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Close")
      }
      .padding(.leading, 16).padding(.trailing, 8).padding(.top, 14)
      ScrollView {
        VStack(alignment: .leading, spacing: 14) {
          Text(model.title).bqFont(20, 26, weight: .medium, relativeTo: .title3).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          if !model.grid.isEmpty {
            VStack(spacing: 0) {
              ForEach(Array(model.grid.enumerated()), id: \.offset) { index, row in
                HStack(spacing: 10) {
                  Text(row.0).bqFont(14, 18, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(width: 92, alignment: .leading)
                  HStack(spacing: 6) {
                    if row.2 {
                      InitialAvatar(login: row.1, size: 20)
                    }
                    Text(row.1).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(1).truncationMode(.tail)
                  }
                  .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(minHeight: 38)
                .overlay(alignment: .top) {
                  if index > 0 {
                    Rectangle().fill(BQ.line).frame(height: 0.5)
                  }
                }
              }
            }
            .padding(.horizontal, 12).padding(.vertical, 2)
            .background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
          }
          if !model.description.isEmpty {
            Text(model.description).bqFont(15, 22, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
          }
          if !model.list.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
              Text(model.listTitle).bqFont(13, 17, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2)
              ForEach(Array(model.list.enumerated()), id: \.offset) { _, item in
                HStack(alignment: .top, spacing: 10) {
                  if let face = item.face {
                    InitialAvatar(login: face, size: 24)
                  } else if let icon = item.icon {
                    DesignIcon(icon.0, size: 19).foregroundStyle(icon.1.color).padding(.top, 1)
                  }
                  VStack(alignment: .leading, spacing: 2) {
                    if let head = item.head {
                      Text(head).bqFont(13, 17, relativeTo: .footnote).foregroundStyle(BQ.fg2)
                    }
                    Text(item.text).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
                  }
                }
              }
            }
          }
          if state?.data == nil {
            if state?.isUnavailable == true {
              Text(state?.message ?? String(localized: "Its Mac couldn’t show this item.")).bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
            } else {
              Spinner(size: 18).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity)
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16)
      }
      if let url = model.url {
        Button { openURL(url) } label: {
          HStack(spacing: 8) {
            Text("Open in Jira")
            DesignIcon("arrow-up-right", size: 17)
          }
          .bqFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(BQ.inverse)
          .frame(maxWidth: .infinity, minHeight: 50).background(BQ.fg, in: Capsule())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 12)
      }
    }
    .background(BQ.raised)
    .modifier(ReadPolling(addresses: query.map { [ReadAddress(macID: sheet.mac, query: $0)] } ?? []))
    .presentationDetents([.fraction(0.86), .large])
    .presentationDragIndicator(.visible)
    .presentationCornerRadius(28)
  }

  /// What the sheet draws, from the item's read once it arrives, else from the chip it was opened from.
  private struct Model {
    struct Item {
      var face: String?
      var icon: (String, Hue)?
      var head: String?
      let text: String
    }

    var icon = "ticket"
    var hue = Hue.blue
    var key = ""
    var title = ""
    var state = ("", Hue.grey)
    var grid: [(String, String, Bool)] = []
    var description = ""
    var listTitle = ""
    var list: [Item] = []
    var url: URL?

    init(subject: HomeSubject, data: ReadData?) {
      title = subject.chipTitle ?? subject.ref
      switch subject.kind {
      case .jira:
        key = String(localized: "\(subject.ref) · Jira")
        state = (String(localized: "Open"), .blue)
        if case let .jiraTicket(ticket) = data {
          key = String(localized: "\(ticket.key) · Jira")
          title = ticket.title
          state = (ticket.category == "done" ? String(localized: "Done") : ticket.category == "new" ? String(localized: "Open") : ticket.status,
                   ticket.category == "done" ? .green : .blue)
          grid = [ticket.reporter.map { (String(localized: "Reporter"), $0.name, true) }, ticket.assignee.map { (String(localized: "Assignee"), $0.name, true) },
                  ticket.priority.map { (String(localized: "Priority"), $0, false) },
                  (String(localized: "Updated"), Feed.ago(Date(milliseconds: ticket.updatedAt)), false)].compactMap(\.self)
          description = ticket.description
          listTitle = String(localized: "Comments · \(ticket.comments.count)")
          list = ticket.comments.map { Item(face: $0.author, head: "\($0.author) · \(Feed.waited(Date(milliseconds: $0.at)))", text: $0.body) }
          url = URL(string: ticket.url)
        }
      default:
        icon = "notebook-pen"
        hue = .purple
        key = String(localized: "\(subject.ref) · Local note")
        state = (String(localized: "Local"), .purple)
        if case let .workItem(item) = data {
          title = item.title
          grid = [item.author.map { (String(localized: "Created by"), $0, true) }, (String(localized: "Updated"), Feed.ago(Date(milliseconds: item.updatedAt)), false),
                  (String(localized: "Priority"), item.priority.capitalized, false)].compactMap(\.self)
          description = item.acceptanceCriteria
          let links = item.taskLinks.map { Item(icon: ("bot", .grey), head: String(localized: "Task"), text: $0.title) }
            + item.pullRequestLinks.map { Item(icon: ("git-pull-request", .green), head: String(localized: "Pull request #\($0.number)"), text: $0.title) }
          listTitle = String(localized: "Linked items · \(links.count)")
          list = links
        }
      }
    }
  }
}
