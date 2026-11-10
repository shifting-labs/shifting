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
        VStack(spacing: 16) {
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
                Surface {
                  Text(item.title).font(.headline).foregroundStyle(.primary)
                  Text("\(item.sourceLabel) · \(item.repository)").font(.caption).foregroundStyle(.secondary)
                  Text(item.statusLabel).font(.subheadline).foregroundStyle(.secondary)
                  OriginLabel(macID: item.macID)
                }
              }
              .buttonStyle(.plain)
            }
          } else {
            if tasks.isEmpty, olderResults.isEmpty {
              ContentUnavailableView("Nothing here yet", systemImage: "checkmark.circle", description: Text("Tasks for this Mac and status will appear here."))
            }
            ForEach(tasks, id: \.scopedID) { task in
              NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
                .buttonStyle(.plain)
            }
            if !store.isPreview, filter == .completed, let macID = store.selectedMacID, !workspaceID.isEmpty {
              ReadStatusView(state: sync.reads.state(.taskResults(workspaceID: workspaceID), macID: macID))
              ForEach(olderResults, id: \.taskID) { result in
                let originWorkspaceID = results?.workspaceID ?? workspaceID
                NavigationLink {
                  ConnectedTaskDetail(taskID: result.taskID, macID: macID, workspaceID: originWorkspaceID)
                } label: {
                  Surface {
                    Text(result.title).font(.headline).foregroundStyle(.primary)
                    if let text = result.text {
                      Text(text).font(.subheadline).foregroundStyle(.secondary).lineLimit(3)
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
    .toolbar {
      if !store.isPreview {
        ToolbarItem(placement: .topBarLeading) { NavigationLink("Requests") { RequestOutboxView(macID: store.selectedMacID) } }
      }
      if section != .inbox {
        ToolbarItem(placement: .topBarTrailing) { MacScopePicker() }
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

struct TaskRow: View {
  let task: TaskSummary

  var body: some View {
    Surface {
      HStack(alignment: .top) {
        StatusLabel(title: task.status.title, symbol: task.status.symbol, color: task.status.color)
        Spacer()
        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
      }
      Text(task.title).font(.headline).foregroundStyle(.primary)
      Text(task.repository).font(.subheadline).foregroundStyle(.secondary)
      Text(task.currentRequest).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
      OriginLabel(macID: task.macID)
      Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))").font(.caption).foregroundStyle(.secondary)
    }
    .accessibilityElement(children: .combine)
  }
}

struct TaskDetailView: View {
  @Environment(AppStore.self) private var store
  let task: TaskSummary
  @State private var showAction = false
  @State private var actionTitle = "Continue task"
  @State private var followUp = ""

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
        StatusLabel(title: task.status.title, symbol: task.status.symbol, color: task.status.color)
        Text(task.title).font(.title2.weight(.semibold))
        Text(task.repository).foregroundStyle(.secondary)
        OriginLabel(macID: task.macID)
        Surface {
          Text(store.isPreview ? "Current request" : "Current status").font(.headline)
          Text(task.currentRequest).textSelection(.enabled)
          Label("\(task.elapsedSeconds / 60) min elapsed", systemImage: "clock")
            .font(.caption).foregroundStyle(.secondary)
          Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))")
            .font(.caption).foregroundStyle(.secondary)
        }
        if let result = task.latestResult {
          Surface {
            Text("Latest result").font(.headline)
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
        if store.isPreview {
          Surface {
            Text("Continue on \(store.macName(task.macID))").font(.headline)
            TextField("Add a follow-up…", text: $followUp, axis: .vertical)
              .lineLimit(3 ... 6)
              .textFieldStyle(.roundedBorder)
            Button("Preview follow-up") {
              actionTitle = "Continue task"
              showAction = true
            }
            .buttonStyle(.borderedProminent)
            .disabled(followUp.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
          }
        }
        Text(store.isPreview ? "Your Mac keeps the full task history. This view shows current status and the latest result." : "This view shows the last received task status. Task controls will be available when remote requests are enabled.")
          .font(.footnote).foregroundStyle(.secondary)
        if store.isPreview, task.status == .running {
          Button("Stop this turn", role: .destructive) {
            actionTitle = "Stop this turn"
            showAction = true
          }
          .frame(minHeight: 44)
        }
      }
      .padding(16)
    }
    .background(CompanionStyle.background)
    .navigationTitle("Task")
    .navigationBarTitleDisplayMode(.inline)
    .sheet(isPresented: $showAction) {
      PreviewActionSheet(title: actionTitle, macName: store.macName(task.macID),
                         detail: actionTitle == "Continue task" ? followUp : task.title)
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
