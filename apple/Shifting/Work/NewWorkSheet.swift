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

/// New work item: where it goes, the person's words, then the Mac's draft with Ask for changes and Create. Nothing is created until Create;
/// a Jira ticket also needs its site, project and work type, picked here as on the Mac.
struct NewWorkSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let macID: UUID
  /// The repository it was opened from, which owns the work unless the draft names another.
  var workspaceID: String?
  @State private var destination = "LOCAL"
  @State private var words = ""
  @State private var changes = ""
  @State private var conversation: String?
  @State private var owner: String?
  @State private var site: ReadJiraSites.Site?
  @State private var project = ""
  @State private var asked = ""
  @State private var type: String?
  @State private var creating = false

  private static let places = [("LOCAL", String(localized: "Local")), ("ISSUE", String(localized: "GitHub issue")), ("JIRA", String(localized: "Jira ticket"))]

  var body: some View {
    let draft = conversation.flatMap { id -> ReadWorkDraft? in
      if case let .workDraft(value) = sync.reads.state(.workDraft(conversationID: id), macID: macID).data {
        value
      } else {
        nil
      }
    }
    let goes = draft?.draft?.destination ?? destination
    VStack(alignment: .leading, spacing: 12) {
      SheetTitle(text: title(goes))
      HStack(spacing: 8) {
        ForEach(Self.places, id: \.0) { value, label in
          Button(label) { destination = value }
            .buttonStyle(SlateButtonStyle(kind: goes == value ? .default : .outline))
            .accessibilityAddTraits(goes == value ? .isSelected : [])
            .disabled(draft?.draft != nil)
        }
      }
      if conversation == nil {
        // Without a site there is nowhere to make the ticket, so it says how to get one before the Mac drafts anything.
        let noSite = goes == "JIRA" && jiraSites.isEmpty
        if noSite, let note = sync.reads.state(.jiraSites, macID: macID).message {
          Text(note).slateCaption()
        }
        PromptField(text: $words, target: "new-work", placeholder: "Describe the work", send: start)
        Button(action: start) {
          Label { Text("Draft it") } icon: { DesignIcon("sparkles", size: 16) }
        }
        .buttonStyle(SlateButtonStyle(wide: true))
        .disabled(noSite || words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
      } else {
        talk(draft)
        if let found = draft?.draft, draft?.state != .drafting {
          details(found, goes: goes)
        }
      }
    }
    .modifier(ReadPolling(addresses: addresses(goes), interval: draft?.state == .drafting || draft == nil || creating ? .seconds(2) : .seconds(60)))
    .task(id: project) {
      do { try await Task.sleep(for: .milliseconds(500)) } catch { return }
      asked = project
    }
    // A refused Create says so in a toast; after a while the button is free again.
    .task(id: creating) {
      guard creating else { return }
      do { try await Task.sleep(for: .seconds(30)) } catch { return }
      creating = false
    }
    .onChange(of: draft?.state) { _, state in
      guard state == .created else { return }
      overlays.dismiss()
      overlays.show(toast: String(localized: "Created \(draft?.draft?.title ?? "")"))
      if let workspace = draft?.workspaceID {
        Task { await sync.load(.workItems(workspaceID: workspace), macID: macID, store: store, forceRefresh: true) }
      }
    }
  }

  @ViewBuilder private func talk(_ draft: ReadWorkDraft?) -> some View {
    let messages = draft?.messages ?? [.init(role: "user", text: words)]
    if let said = messages.last(where: { $0.role == "user" }) {
      Text(said.text).slateText(.muted).foregroundStyle(Slate.foreground)
        .padding(.horizontal, 12).padding(.vertical, 8)
        .background(Slate.muted, in: RoundedRectangle(cornerRadius: 12))
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
    HStack(spacing: 6) {
      DesignIcon("sparkles", size: 12).foregroundStyle(Slate.brandText)
      Text("Assistant").slateText(.caption).foregroundStyle(Slate.brandText)
    }
    switch draft?.state {
    case nil, .drafting?:
      HStack(spacing: 8) {
        ProgressView().controlSize(.small)
        Text("Drafting on the Mac").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      }
    case .failed?:
      Label { Text(draft?.error ?? String(localized: "The Mac couldn't draft it")) } icon: { DesignIcon("circle-x", size: 14) }
        .slateText(.muted).foregroundStyle(Slate.destructive)
    case .ready?, .created?:
      if let answer = draft?.messages.last(where: { $0.role == "agent" }), draft?.draft == nil {
        Text(answer.text).slateText(.muted).foregroundStyle(Slate.foreground)
      }
    }
  }

  @ViewBuilder private func details(_ found: ReadWorkDraft.Draft, goes: String) -> some View {
    let repositories = store.repositories.filter { $0.macID == macID }
    let chosen = owner ?? repositories.first { found.repositories.first?.caseInsensitiveCompare($0.name) == .orderedSame }?.id ?? workspaceID ?? repositories.first?.id
    SlateCard {
      VStack(alignment: .leading, spacing: 8) {
        Text(found.title).slateText(.ui).foregroundStyle(Slate.foreground)
        if !found.description.isEmpty {
          Text(found.description).slateText(.muted).foregroundStyle(Slate.foreground).lineLimit(4)
        }
        if !found.repositories.isEmpty {
          FlowRow(spacing: 8, lineSpacing: 8) {
            ForEach(found.repositories, id: \.self) { LabelChip(text: $0) }
          }
        }
        if goes != "LOCAL" {
          Label { Text("Asks you before it closes") } icon: { DesignIcon("circle-check", size: 12) }
            .slateCaption()
        }
      }
      .padding(16)
    }
    Menu {
      ForEach(repositories, id: \.id) { repository in
        Button(repository.name) { owner = repository.id }
      }
    } label: {
      choice(String(localized: "Repository"), repositories.first { $0.id == chosen }?.name)
    }
    if goes == "JIRA" {
      jira
    }
    HStack(spacing: 8) {
      TextField(String(localized: "Ask for changes…"), text: $changes)
        .slateText(.muted).padding(.horizontal, 12).frame(minHeight: 44)
        .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
        .submitLabel(.send).onSubmit(change)
      if !changes.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        SlateIconButton(icon: "arrow-up", label: String(localized: "Ask for changes"), action: change)
      }
    }
    Button(creating ? String(localized: "Creating…") : create(goes)) { make(owner: chosen, goes: goes) }
      .buttonStyle(SlateButtonStyle(wide: true))
      .disabled(creating || chosen == nil || goes == "JIRA" && (site == nil || type == nil || project.isEmpty))
  }

  /// The ticket's site, project and work type: the Mac's Jira sign-ins, the project's key, then the types that project takes.
  /// The Jira sites of the sign-ins this Mac handed to this iPhone; none until they are read.
  private var jiraSites: [ReadJiraSites.Site] {
    if case let .jiraSites(value) = sync.reads.state(.jiraSites, macID: macID).data {
      value.sites
    } else {
      []
    }
  }

  @ViewBuilder private var jira: some View {
    let sites = jiraSites
    let types = site.flatMap { site -> [ReadJiraTypes.Choice]? in
      guard !asked.isEmpty else { return nil }
      if case let .jiraIssueTypes(value) = sync.reads.state(.jiraIssueTypes(connectionID: site.connectionID, cloudID: site.cloudID, project: asked), macID: macID).data {
        return value.types
      }
      return nil
    } ?? []
    Menu {
      ForEach(sites, id: \.self) { value in
        Button(value.name) {
          site = value
          type = nil
        }
      }
    } label: {
      choice(String(localized: "Site"), site?.name)
    }
    if let note = sync.reads.state(.jiraSites, macID: macID).message {
      Text(note).slateCaption()
    }
    TextField(String(localized: "Project key, such as SHOP"), text: $project)
      .textInputAutocapitalization(.characters).autocorrectionDisabled()
      .slateText(.muted).padding(.horizontal, 12).frame(minHeight: 44)
      .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
      .onChange(of: project) { _, value in
        let key = String(value.uppercased().filter { $0.isLetter || $0.isNumber || $0 == "_" }.prefix(32))
        if key != value {
          project = key
        }
        type = nil
      }
      .accessibilityLabel(String(localized: "Jira project"))
    Menu {
      ForEach(types, id: \.self) { value in
        Button(value.name) { type = value.id }
      }
    } label: {
      choice(String(localized: "Work type"), types.first { $0.id == type }?.name)
    }
    .disabled(types.isEmpty)
  }

  private func choice(_ name: String, _ value: String?) -> some View {
    HStack(spacing: 8) {
      Text(name).slateText(.ui).foregroundStyle(Slate.foreground)
      Spacer(minLength: 8)
      Text(value ?? String(localized: "Choose")).slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
      DesignIcon("chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
    }
    .padding(.horizontal, 12).frame(minHeight: 44)
    .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(Slate.input, lineWidth: 1) }
    .contentShape(Rectangle())
  }

  private func addresses(_ goes: String) -> [ReadAddress] {
    guard !store.isPreview else { return [] }
    var reads = conversation.map { [ReadAddress(macID: macID, query: .workDraft(conversationID: $0))] } ?? []
    if goes == "JIRA" {
      reads.append(ReadAddress(macID: macID, query: .jiraSites))
      if let site, !asked.isEmpty {
        reads.append(ReadAddress(macID: macID, query: .jiraIssueTypes(connectionID: site.connectionID, cloudID: site.cloudID, project: asked)))
      }
    }
    return reads
  }

  private func title(_ goes: String) -> String {
    switch goes {
    case "ISSUE": String(localized: "New issue")
    case "JIRA": String(localized: "New Jira ticket")
    default: String(localized: "New work item")
    }
  }

  private func create(_ goes: String) -> String {
    switch goes {
    case "ISSUE": String(localized: "Create issue")
    case "JIRA": project.isEmpty ? String(localized: "Create ticket") : String(localized: "Create \(project) ticket")
    default: String(localized: "Create work item")
    }
  }

  private func start() {
    let text = words.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text.utf8.count <= 8000, destination != "JIRA" || !jiraSites.isEmpty else { return }
    // Sample data shows the design's draft, as nothing goes to a Mac.
    if store.isPreview {
      conversation = SampleData.draftConversation
      return
    }
    let id = UUID().uuidString.lowercased()
    Task {
      guard await CardSender(store: store, sync: sync, overlays: overlays).send(.draftWork(conversationID: id, destination: destination, text: text), to: macID)
      else { return }
      conversation = id
    }
  }

  private func change() {
    let text = changes.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let conversation, !text.isEmpty, text.utf8.count <= 8000 else { return }
    changes = ""
    Task { await CardSender(store: store, sync: sync, overlays: overlays).send(.draftWork(conversationID: conversation, destination: destination, text: text), to: macID) }
  }

  private func make(owner: String?, goes: String) {
    guard let conversation, let owner else { return }
    let jira = goes == "JIRA" ? site : nil
    creating = true
    Task {
      let sent = await CardSender(store: store, sync: sync, overlays: overlays).send(.createWork(conversationID: conversation, workspaceID: owner,
                                                                                                 connectionID: jira?.connectionID, cloudID: jira?.cloudID,
                                                                                                 project: jira == nil ? nil : project, issueTypeID: jira == nil ? nil : type),
                                                                                     to: macID)
      if !sent {
        creating = false
      }
    }
  }
}
