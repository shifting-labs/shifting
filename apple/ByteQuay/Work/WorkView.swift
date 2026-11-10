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

struct WorkView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var filter = WorkFilter.active
  @State private var section = WorkSection.tasks
  @State private var showNewTask = false
  @State private var workspaceID = ""

  init(workspaceID: String = "", showItems: Bool = false) {
    _workspaceID = State(initialValue: workspaceID)
    _section = State(initialValue: showItems ? .items : .tasks)
  }

  private var showItems: Bool {
    section == .items
  }

  private var tasks: [TaskSummary] {
    store.visibleTasks.filter { task in
      if !store.isPreview, filter == .completed, !workspaceID.isEmpty, task.workspaceID != workspaceID {
        return false
      }
      return switch filter {
      case .active: task.status == .running || task.status == .needsInput
      case .needsYou: task.status == .needsInput || task.status == .failed
      case .completed: task.status == .completed || task.status == .stopped
      }
    }
  }

  var body: some View {
    ScrollView {
      if store.macs.isEmpty, store.attention.visible().isEmpty {
        UnpairedView().padding(.top, 28)
      } else {
        VStack(alignment: .leading, spacing: 14) {
          Picker("Work type", selection: $section) {
            Text("Tasks").tag(WorkSection.tasks)
            Text("Work items").tag(WorkSection.items)
            Text("Inbox").tag(WorkSection.inbox)
          }
          .pickerStyle(.segmented)
          if section == .tasks {
            Picker("Work status", selection: $filter) {
              ForEach(WorkFilter.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            .pickerStyle(.segmented)
          }
          if !store.isPreview, showItems || section == .tasks && filter == .completed {
            Picker("Repository", selection: $workspaceID) {
              Text("Choose a repository").tag("")
              ForEach(store.repositories.filter { $0.macID == store.selectedMacID }, id: \.scopedID) { Text($0.name).tag($0.id) }
            }
            if store.selectedMacID == nil {
              Text("Choose a Mac to load its work items and older task results.").foregroundStyle(.secondary)
            }
          }
          if section == .inbox {
            AttentionInboxView(macID: store.selectedMacID)
          } else if showItems {
            if !store.isPreview {
              if let id = store.selectedMacID, !workspaceID.isEmpty {
                ReadStatusView(state: sync.reads.state(.workItems(workspaceID: workspaceID), macID: id))
              }
            }
            ForEach(store.workItems(in: workspaceID), id: \.scopedID) { item in
              NavigationLink {
                if !store.isPreview, let workspaceID = item.workspaceID {
                  ConnectedWorkItemDetail(macID: item.macID, workspaceID: workspaceID, workItemID: item.id)
                } else {
                  WorkItemDetailView(item: item)
                }
              } label: {
                WorkStatusCard(color: CompanionStyle.accent) {
                  HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "checklist").foregroundStyle(CompanionStyle.accent).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 5) {
                      Text(item.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                      Text("\(item.sourceLabel) · \(item.repository)").font(.caption).foregroundStyle(.secondary)
                      Text(item.statusLabel).font(.caption).foregroundStyle(.secondary)
                      OriginLabel(macID: item.macID)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary).accessibilityHidden(true)
                  }
                }
                .accessibilityElement(children: .combine)
              }
              .buttonStyle(.plain)
            }
          } else {
            if tasks.isEmpty, olderResults.isEmpty {
              ContentUnavailableView("Nothing here yet", systemImage: "checkmark.circle", description: Text("Tasks for this Mac and status will appear here."))
            }
            taskGroup("NEEDS YOU", matching: [.needsInput, .failed])
            taskGroup("RUNNING", matching: [.running])
            taskGroup("RESULTS", matching: [.completed, .stopped])
            if !store.isPreview, filter == .completed, let macID = store.selectedMacID, !workspaceID.isEmpty {
              ReadStatusView(state: sync.reads.state(.taskResults(workspaceID: workspaceID), macID: macID))
              if !olderResults.isEmpty {
                WorkSectionHeading(title: "EARLIER RESULTS", count: olderResults.count)
              }
              ForEach(olderResults, id: \.taskID) { result in
                let originWorkspaceID = results?.workspaceID ?? workspaceID
                NavigationLink {
                  ConnectedTaskDetail(taskID: result.taskID, macID: macID, workspaceID: originWorkspaceID)
                } label: {
                  WorkStatusCard(color: .green) {
                    Label(result.title, systemImage: "checkmark.circle").font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                    if let text = result.text {
                      Text(text).font(.caption).foregroundStyle(.secondary).lineLimit(3)
                    }
                    Text(result.state == "OPEN" ? "Latest turn result" : "Finalized task").font(.caption).foregroundStyle(.secondary)
                    OriginLabel(macID: macID)
                    Text(Date(timeIntervalSince1970: Double(result.updatedAt) / 1000).formatted(.relative(presentation: .numeric)))
                      .font(.caption).foregroundStyle(.secondary)
                  }
                }.buttonStyle(.plain)
              }
              if results?.truncated == true {
                Text("Showing a bounded selection of recent results. Older work remains on your Mac.").font(.caption).foregroundStyle(.secondary)
              }
            }
          }
        }
        .padding(16)
      }
    }
    .background(CompanionStyle.background)
    .navigationTitle("Work")
    .toolbarTitleDisplayMode(.large)
    .toolbar {
      if !store.isPreview {
        ToolbarItem(placement: .topBarLeading) { NavigationLink("Requests") { RequestOutboxView(macID: store.selectedMacID) } }
      }
      if section != .inbox {
        ToolbarItem(placement: .principal) { MacScopePicker().environment(\.dynamicTypeSize, textSize) }
      }
      ToolbarItem(placement: .topBarTrailing) {
        Button("New task", systemImage: "plus") { showNewTask = true }
          .disabled(store.macs.isEmpty)
      }
    }
    .sheet(isPresented: $showNewTask) { NewTaskView() }
    .modifier(ReadPolling(addresses: workReads))
    .modifier(ReadRefresh(addresses: workReads))
    .onChange(of: store.selectedMacID) { _, _ in workspaceID = "" }
  }

  @ViewBuilder
  private func taskGroup(_ title: LocalizedStringKey, matching statuses: [TaskStatus]) -> some View {
    let rows = tasks.filter { statuses.contains($0.status) }
    if !rows.isEmpty {
      WorkSectionHeading(title: title, count: rows.count)
      VStack(spacing: 10) {
        ForEach(rows, id: \.scopedID) { task in
          NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
            .buttonStyle(.plain)
        }
      }
    }
  }

  private var workReads: [ReadAddress] {
    guard section != .inbox, let macID = store.selectedMacID else { return [] }
    var values = [ReadAddress(macID: macID, query: .catalog)]
    if showItems, !workspaceID.isEmpty {
      values.append(ReadAddress(macID: macID, query: .workItems(workspaceID: workspaceID)))
    } else if filter == .completed, !workspaceID.isEmpty {
      values.append(ReadAddress(macID: macID, query: .taskResults(workspaceID: workspaceID)))
    }
    return values
  }

  private var results: ReadTaskResults? {
    guard let macID = store.selectedMacID, !workspaceID.isEmpty,
          case let .taskResults(value) = sync.reads.state(.taskResults(workspaceID: workspaceID), macID: macID).data else { return nil }
    return value
  }

  private var olderResults: [ReadTaskResult] {
    guard filter == .completed, let macID = store.selectedMacID else { return [] }
    return results?.excludingSnapshotTasks(store.tasks, macID: macID) ?? []
  }
}

private enum WorkSection { case tasks, items, inbox }

private enum WorkFilter: CaseIterable {
  case active, needsYou, completed

  var title: String {
    switch self {
    case .active: "Active"
    case .needsYou: "Needs you"
    case .completed: "Completed"
    }
  }
}

struct WorkSectionHeading: View {
  let title: LocalizedStringKey
  var count: Int?

  var body: some View {
    HStack(spacing: 6) {
      Text(title)
      if let count {
        Text("\(count)").monospacedDigit()
      }
    }
    .font(.caption.weight(.semibold))
    .foregroundStyle(.secondary)
    .padding(.horizontal, 4)
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isHeader)
  }
}

struct WorkStatusCard<Content: View>: View {
  let color: Color
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 6) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(14)
      .padding(.leading, 2)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Color(uiColor: .separator).opacity(0.35)) }
      .overlay(alignment: .leading) { Rectangle().fill(color).frame(width: 2).padding(.vertical, 12) }
      .contentShape(RoundedRectangle(cornerRadius: 14))
  }
}

struct TaskRow: View {
  @Environment(\.dynamicTypeSize) private var textSize
  let task: TaskSummary

  var body: some View {
    WorkStatusCard(color: task.status.color) {
      HStack(alignment: .top, spacing: 10) {
        Image(systemName: task.status.symbol).foregroundStyle(task.status.color)
          .accessibilityHidden(true)
        VStack(alignment: .leading, spacing: 5) {
          HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(task.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
              .frame(maxWidth: .infinity, alignment: .leading)
            if !textSize.isAccessibilitySize {
              Text(task.updatedAt, style: .relative).font(.caption2).foregroundStyle(.secondary)
            }
          }
          Text(task.currentRequest).font(.caption).foregroundStyle(.secondary).lineLimit(2)
          Text("\(task.status.title) · \(task.repository)").font(.caption).foregroundStyle(.secondary)
          OriginLabel(macID: task.macID)
          if textSize.isAccessibilitySize {
            Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))").font(.caption).foregroundStyle(.secondary)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary).accessibilityHidden(true)
      }
    }
    .accessibilityElement(children: .combine)
  }
}

struct TaskDetailView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.dynamicTypeSize) private var textSize
  let task: TaskSummary
  @State private var showAction = false
  @State private var actionTitle = "Continue task"
  @State private var followUp = ""
  @FocusState private var composerFocused: Bool

  var body: some View {
    if let current = store.tasks.first(where: { $0.id == task.id && $0.macID == task.macID }) {
      if !store.isPreview, let workspaceID = current.workspaceID {
        ConnectedTaskDetail(task: current, workspaceID: workspaceID)
      } else {
        detail(task: current)
      }
    } else {
      ContentUnavailableView("Task no longer available", systemImage: "checklist", description: Text("The Mac's latest update no longer includes this task."))
    }
  }

  private func detail(task: TaskSummary) -> some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        Text(task.title).font(.title2.weight(.bold))
        HStack {
          OriginLabel(macID: task.macID)
          Text(task.repository).font(.caption).foregroundStyle(.secondary)
        }
        WorkStatusCard(color: task.status.color) {
          Label(task.status.title, systemImage: task.status.symbol).font(.subheadline.weight(.semibold)).foregroundStyle(task.status.color)
          Label("\(task.elapsedSeconds / 60) min elapsed", systemImage: "clock")
            .font(.caption).foregroundStyle(.secondary)
          Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))")
            .font(.caption).foregroundStyle(.secondary)
        }
        WorkSectionHeading(title: store.isPreview ? "YOUR REQUEST" : "CURRENT STATUS")
        Surface { Text(task.currentRequest).textSelection(.enabled) }
        if let result = task.latestResult {
          WorkSectionHeading(title: "LATEST RESULT")
          Surface {
            Text(result).textSelection(.enabled)
          }
        }
        if task.status == .needsInput {
          Surface {
            Label(store.isPreview ? "Answer required" : "Needs attention on Mac", systemImage: "questionmark.circle")
              .font(.headline).foregroundStyle(.orange)
            Text(store.isPreview ? "This sample question is read-only. A live decision will show its exact scope, available answers, and expiry before you respond." : "Open ByteQuay on this Mac to see and respond to the current request.")
              .foregroundStyle(.secondary)
          }
        }
        if store.isPreview, textSize.isAccessibilitySize {
          previewComposer(task)
        }
        Text(store.isPreview ? "Your Mac keeps the full task history. This view shows current status and the latest result." : "This view shows the last received task status. Task controls will be available when remote requests are enabled.")
          .font(.footnote).foregroundStyle(.secondary)
      }
      .padding(16)
    }
    .background(CompanionStyle.background)
    .scrollDismissesKeyboard(.interactively)
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if store.isPreview, !textSize.isAccessibilitySize {
        previewComposer(task).padding(12).background(.regularMaterial)
      }
    }
    .navigationTitle("Task")
    .navigationBarTitleDisplayMode(.inline)
    .toolbar {
      ToolbarItemGroup(placement: .keyboard) {
        if composerFocused {
          Spacer()
          Button("Done") { composerFocused = false }
        }
      }
    }
    .sheet(isPresented: $showAction) {
      PreviewActionSheet(title: actionTitle, macName: store.macName(task.macID),
                         detail: actionTitle == "Continue task" ? followUp : task.title)
    }
  }

  private func previewComposer(_ task: TaskSummary) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack {
        Text("Continue on \(store.macName(task.macID))").font(.caption).foregroundStyle(.secondary)
        Spacer()
        if task.status == .running {
          Button("Stop this turn", role: .destructive) {
            actionTitle = "Stop this turn"
            showAction = true
          }
          .font(.caption.weight(.semibold))
          .frame(minHeight: 44)
        }
      }
      HStack(alignment: .bottom, spacing: 8) {
        TextField("Add a follow-up…", text: $followUp, axis: .vertical)
          .focused($composerFocused)
          .lineLimit(2 ... 5)
          .padding(10)
          .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Color(uiColor: .separator).opacity(0.4)) }
          .accessibilityIdentifier("previewTaskFollowUp")
        Button {
          actionTitle = "Continue task"
          showAction = true
        } label: {
          Image(systemName: "arrow.up").font(.body.weight(.semibold)).frame(minWidth: 20, minHeight: 20)
        }
        .buttonStyle(.borderedProminent).buttonBorderShape(.circle)
        .accessibilityLabel("Preview follow-up")
        .disabled(followUp.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
      }
    }
  }
}

private struct NewTaskView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var sending = false
  @Environment(\.dismiss) private var dismiss
  @State private var macID: UUID?
  @State private var repositoryID = ""
  @State private var prompt = ""
  @State private var showAction = false

  var body: some View {
    NavigationStack {
      Form {
        Section("Destination") {
          Picker("Mac", selection: $macID) {
            Text("Choose a Mac").tag(nil as UUID?)
            ForEach(store.macs) { Text($0.name).tag(Optional($0.id)) }
          }
          Picker("Repository", selection: $repositoryID) {
            Text("Choose a repository").tag("")
            ForEach(store.repositories.filter { $0.macID == macID }, id: \.scopedID) { Text($0.name).tag($0.id) }
          }
          .disabled(macID == nil)
        }
        if !store.isPreview, let macID {
          ReadStatusView(state: sync.reads.state(.catalog, macID: macID))
        }
        if !store.isPreview, let message = sync.message {
          Text(message).font(.footnote).foregroundStyle(.secondary)
        }
        Section("What would you like done?") {
          TextEditor(text: $prompt).frame(minHeight: 140)
            .accessibilityLabel("Task prompt").accessibilityIdentifier("taskPrompt")
        }
        Section {
          Text("The task stays on the Mac you choose. It will not move to another Mac if that computer is unavailable.")
          Button(store.isPreview ? "Preview task request" : "Start task") {
            if store.isPreview {
              showAction = true
            } else if let macID {
              sending = true
              Task {
                if await sync.send(.startTask(workspaceID: repositoryID, prompt: prompt), macID: macID, store: store) != nil {
                  dismiss()
                }
                sending = false
              }
            }
          }
          .disabled(sending || prompt.utf8.count > 32 * 1024 || macID == nil || repositoryID.isEmpty || prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
      }
      .navigationTitle("New task")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
      .modifier(ReadPolling(addresses: macID.map { [ReadAddress(macID: $0, query: .catalog)] } ?? []))
      .modifier(ReadRefresh(addresses: macID.map { [ReadAddress(macID: $0, query: .catalog)] } ?? []))
      .onAppear { macID = store.selectedMacID }
      .onChange(of: macID) { _, _ in repositoryID = "" }
      .sheet(isPresented: $showAction) {
        if let macID {
          PreviewActionSheet(title: "Start task", macName: store.macName(macID),
                             detail: "\(store.repositories.first { $0.id == repositoryID && $0.macID == macID }?.name ?? repositoryID)\n\n\(prompt)")
        }
      }
    }
  }
}

private struct WorkItemDetailView: View {
  @Environment(AppStore.self) private var store
  let item: WorkItemSummary
  @State private var showStart = false

  var body: some View {
    List {
      Section {
        Text(item.title).font(.title2.weight(.semibold))
        Text("\(item.sourceLabel) · \(item.repository)").foregroundStyle(.secondary)
        OriginLabel(macID: item.macID)
        Text(item.statusLabel).font(.subheadline)
      }
      Section("Description") { Text(item.summary).textSelection(.enabled) }
      Section {
        Button("Start task") { showStart = true }
      }
    }
    .navigationTitle("Work item")
    .navigationBarTitleDisplayMode(.inline)
    .sheet(isPresented: $showStart) {
      PreviewActionSheet(title: "Start task", macName: store.macName(item.macID),
                         detail: "\(item.repository)\n\(item.title)\n\n\(item.summary)")
    }
  }
}

extension TaskStatus {
  var title: String {
    switch self {
    case .running: "Running"
    case .needsInput: "Needs you"
    case .completed: "Completed"
    case .failed: "Needs attention"
    case .stopped: "Stopped"
    }
  }

  var symbol: String {
    switch self {
    case .running: "circle.dotted"
    case .needsInput: "questionmark.circle"
    case .completed: "checkmark.circle"
    case .failed: "exclamationmark.circle"
    case .stopped: "stop.circle"
    }
  }

  var color: Color {
    switch self {
    case .running: .blue
    case .needsInput: .orange
    case .completed: .green
    case .failed: .red
    case .stopped: .secondary
    }
  }
}
