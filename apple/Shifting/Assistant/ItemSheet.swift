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

/// A linked Jira ticket or local note in a bottom sheet over Home: its kind, key and state, the title, a grid of details, the
/// description, one list (the ticket's comments, the note's linked tasks and pull requests), and Open in Jira for a ticket.
struct ItemSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.openURL) private var openURL
  @Environment(\.dismiss) private var dismiss
  @Environment(\.dynamicTypeSize) private var typeSize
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
    // At the largest sizes the key gets its own line and each detail's label sits over its value, so no word is cut.
    let large = typeSize.isAccessibilitySize
    let key = Text(model.key).slateText(.ui).foregroundStyle(Slate.mutedForeground).frame(maxWidth: .infinity, alignment: .leading)
    VStack(spacing: 0) {
      HStack(spacing: 8) {
        DesignIcon(model.icon, size: 16).foregroundStyle(Slate.foreground).slateTile(32)
        if large {
          Spacer(minLength: 0)
        } else {
          key.lineLimit(1).truncationMode(.tail)
        }
        SlateBadge(text: model.state.0, icon: model.state.1 == .purple ? nil : model.state.1 == .green ? "circle-check" : "circle-dot", tint: model.state.1.slate)
          .fixedSize()
        SlateIconButton(icon: "x", size: 16, label: String(localized: "Close")) { dismiss() }
      }
      .padding(.leading, 16).padding(.trailing, 4).padding(.top, 16)
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if large {
            key
          }
          Text(model.title).slateText(.h4).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
          if !model.grid.isEmpty {
            SlateCard {
              DividedRows(model.grid.map(\.self)) { row in
                SheetRow {
                  let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
                  layout {
                    Text(row.0).foregroundStyle(Slate.mutedForeground).frame(width: large ? nil : 92, alignment: .leading)
                    HStack(spacing: 8) {
                      if row.2 {
                        Face(name: row.1, size: 20)
                      }
                      Text(row.1).lineLimit(1).truncationMode(.tail)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                  }
                }
              }
            }
          }
          if !model.description.isEmpty {
            Text(model.description).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
          }
          if !model.list.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
              SheetLabel(verbatim: model.listTitle)
              ForEach(Array(model.list.enumerated()), id: \.offset) { _, item in
                HStack(alignment: .top, spacing: 12) {
                  if let face = item.face {
                    Face(name: face, size: 24)
                  } else if let icon = item.icon {
                    DesignIcon(icon.0, size: 16).foregroundStyle(icon.1 == .grey ? Slate.mutedForeground : icon.1.slate).padding(.top, 2)
                  }
                  VStack(alignment: .leading, spacing: 0) {
                    if let head = item.head {
                      Text(head).slateCaption()
                    }
                    Text(item.text).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
                  }
                }
              }
            }
          }
          if state?.data == nil {
            if state?.isUnavailable == true {
              Text(state?.message ?? String(localized: "Its Mac couldn’t show this item.")).slateText(.muted).foregroundStyle(Slate.mutedForeground)
            } else {
              Spinner(size: 16, color: Slate.mutedForeground).frame(maxWidth: .infinity)
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 16)
      }
      if let url = model.url {
        Button { openURL(url) } label: {
          HStack(spacing: 8) {
            Text("Open in Jira")
            DesignIcon("arrow-up-right", size: 16)
          }
        }
        .buttonStyle(SlateButtonStyle(wide: true))
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 12)
      }
    }
    .background(Slate.background)
    .modifier(ReadPolling(addresses: query.map { [ReadAddress(macID: sheet.mac, query: $0)] } ?? []))
    .presentationDetents([.fraction(0.86), .large])
    .presentationDragIndicator(.visible)
    .presentationCornerRadius(Slate.cardRadius)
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
                  ticket.priority.map { (String(localized: "Priority"), $0, false) }, (String(localized: "Status"), ticket.status, false)].compactMap(\.self)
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
          let links = item.taskLinks.map { Item(icon: ("bot", .grey), text: $0.title) }
            + item.pullRequestLinks.map { Item(icon: ("git-pull-request", .green), text: "#\($0.number) · \($0.title)") }
          listTitle = String(localized: "Linked · \(links.count)")
          list = links
        }
      }
    }
  }
}

/// A Jira person's or a note author's face: their name's first letters on Slate's muted circle. Not a GitHub login, so no picture.
private struct Face: View {
  let name: String
  let size: CGFloat

  var body: some View {
    Text(name.prefix(2).uppercased())
      .font(.custom("Geist-Regular", fixedSize: size * 0.42)).foregroundStyle(Slate.foreground)
      .frame(width: size, height: size).background(Slate.muted, in: Circle())
      .accessibilityHidden(true)
  }
}
