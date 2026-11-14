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
  @State private var showInbox = false
  @State private var showRequests = false
  @State private var workspaceID = ""
  let showsBackButton: Bool

  init(workspaceID: String = "", showItems: Bool = false, showsBackButton: Bool = false) {
    _workspaceID = State(initialValue: workspaceID)
    _section = State(initialValue: showItems ? .items : .tasks)
    self.showsBackButton = showsBackButton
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
    VStack(spacing: 0) {
      if showsBackButton {
        CompanionDetailHeader(title: "Work") {
          HStack(spacing: 4) {
            MacScopePicker(compact: true)
            workOptions
          }
        }
      } else {
        CompanionRootHeader(title: "Work") {
          MacScopePicker()
          workOptions
        }
      }
      WorkSegmentedControl {
        WorkSegmentButton("Tasks", selected: section == .tasks) { section = .tasks }
          .accessibilityIdentifier("workTasks")
        WorkSegmentButton("Work items", selected: section == .items) { section = .items }
          .accessibilityIdentifier("workItems")
      }
      .padding(.horizontal, 16)
      .padding(.top, 3)
      .padding(.bottom, 1)
      ScrollView {
        if store.macs.isEmpty, store.attention.visible().isEmpty {
          UnpairedView().padding(.top, 28)
        } else {
          VStack(alignment: .leading, spacing: 10) {
            if !store.isPreview, showItems || section == .tasks && filter == .completed {
              Picker("Repository", selection: $workspaceID) {
                Text("Choose a repository").tag("")
                ForEach(store.repositories.filter { $0.macID == store.selectedMacID }, id: \.scopedID) { Text($0.name).tag($0.id) }
              }
              if store.selectedMacID == nil {
                Text("Choose a Mac to load its work items and older task results.").foregroundStyle(.secondary)
              }
            }
            if showItems {
              if !store.isPreview {
                if let id = store.selectedMacID, !workspaceID.isEmpty {
                  ReadStatusView(state: sync.reads.state(.workItems(workspaceID: workspaceID), macID: id))
                }
              }
              let items = store.workItems(in: workspaceID)
              VStack(spacing: 0) {
                ForEach(Array(items.enumerated()), id: \.element.scopedID) { index, item in
                  if index > 0 {
                    Rectangle().fill(CompanionStyle.separator).frame(height: 1)
                  }
                  NavigationLink {
                    Group {
                      if !store.isPreview, let workspaceID = item.workspaceID {
                        ConnectedWorkItemDetail(macID: item.macID, workspaceID: workspaceID, workItemID: item.id)
                      } else {
                        WorkItemDetailView(item: item)
                      }
                    }.hidesTabBar()
                  } label: {
                    WorkItemRow(item: item)
                  }
                  .buttonStyle(.plain)
                }
              }
              .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
              .clipShape(RoundedRectangle(cornerRadius: 16))
              .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border) }
              .padding(.top, 6)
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
                    ConnectedTaskDetail(taskID: result.taskID, macID: macID, workspaceID: originWorkspaceID).hidesTabBar()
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
          .padding(.horizontal, 16)
          .padding(.top, 6)
          .padding(.bottom, 24)
        }
      }
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .navigationDestination(isPresented: $showInbox) {
      ScrollView { AttentionInboxView(macID: store.selectedMacID).padding(16) }
        .background(CompanionStyle.background)
        .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Inbox") }
        .toolbar(.hidden, for: .navigationBar)
    }
    .navigationDestination(isPresented: $showRequests) {
      RequestOutboxView(macID: store.selectedMacID)
    }
    .sheet(isPresented: $showNewTask) { NewTaskView() }
    .modifier(ReadPolling(addresses: workReads))
    .modifier(ReadRefresh(addresses: workReads))
    .onChange(of: store.selectedMacID) { _, _ in workspaceID = "" }
    .onChange(of: store.openInbox, initial: true) { _, open in
      if open {
        showInbox = true
        store.openInbox = false
      }
    }
  }

  private var workOptions: some View {
    Menu {
      Button("New task", systemImage: "plus") { showNewTask = true }
        .disabled(store.macs.isEmpty)
      Button("Inbox", systemImage: "tray") { showInbox = true }
      if !store.isPreview {
        Button("Requests", systemImage: "tray.and.arrow.up") { showRequests = true }
      }
      if section == .tasks {
        Picker("Task status", selection: $filter) {
          ForEach(WorkFilter.allCases, id: \.self) { Text($0.title).tag($0) }
        }
      }
    } label: {
      Image(systemName: "ellipsis").designFont(18, weight: .semibold)
        .foregroundStyle(CompanionStyle.secondaryText)
        .frame(width: 44, height: 44)
    }
    .accessibilityLabel("Work options")
    .accessibilityIdentifier("workOptions")
  }

  @ViewBuilder
  private func taskGroup(_ title: LocalizedStringKey, matching statuses: [TaskStatus]) -> some View {
    let rows = tasks.filter { statuses.contains($0.status) }
    if !rows.isEmpty {
      VStack(alignment: .leading, spacing: 8) {
        WorkSectionHeading(title: title, count: rows.count).padding(.top, 8)
        ForEach(rows, id: \.scopedID) { task in
          NavigationLink { TaskDetailView(task: task).hidesTabBar() } label: { TaskRow(task: task) }
            .buttonStyle(.plain)
        }
      }
    }
  }

  private var workReads: [ReadAddress] {
    guard let macID = store.selectedMacID else { return [] }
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

private enum WorkSection { case tasks, items }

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
    .designFont(13, weight: .semibold, relativeTo: .caption)
    .tracking(0.2)
    .foregroundStyle(CompanionStyle.secondaryText)
    .frame(minHeight: 18)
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
      .padding(.vertical, 12)
      .padding(.leading, 18)
      .padding(.trailing, 14)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(CompanionStyle.border) }
      .overlay(alignment: .leading) { RoundedRectangle(cornerRadius: 2).fill(color).frame(width: 3).padding(.vertical, 12).padding(.leading, 6) }
      .contentShape(RoundedRectangle(cornerRadius: 14))
  }
}

struct TaskRow: View {
  @Environment(\.dynamicTypeSize) private var textSize
  let task: TaskSummary

  var body: some View {
    WorkStatusCard(color: task.status == .needsInput ? Color(red: 212 / 255, green: 167 / 255, blue: 44 / 255) : task.status.color) {
      HStack(alignment: .top, spacing: 10) {
        DesignIcon(task.status.designIcon, size: 18).foregroundStyle(task.status.color)
          .frame(width: 22, alignment: .leading).padding(.top, 1)
          .accessibilityHidden(true)
        VStack(alignment: .leading, spacing: 3) {
          Text(task.title).designFont(16).foregroundStyle(CompanionStyle.primaryText)
            .lineSpacing(2).fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, minHeight: 21, alignment: .leading)
          Text("\(task.currentRequest) · \(task.repository)\(task.pullRequestNumber.map { " · PR #\($0)" } ?? "")")
            .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
            .frame(minHeight: 18).lineLimit(textSize.isAccessibilitySize ? nil : 1)
          WorkOriginLabel(macID: task.macID).padding(.top, 4)
          if textSize.isAccessibilitySize {
            Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))")
              .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        if !textSize.isAccessibilitySize {
          WorkAgeLabel(date: task.updatedAt)
        }
      }
    }
    .accessibilityElement(children: .combine)
    .accessibilityValue(task.status.title)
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
      VStack(alignment: .leading, spacing: 14) {
        VStack(alignment: .leading, spacing: 6) {
          Text(task.title).designFont(24, weight: .bold, relativeTo: .title2).lineSpacing(2)
          ViewThatFits(in: .horizontal) {
            HStack(spacing: 6) {
              WorkOriginLabel(macID: task.macID, size: 14)
              Text("· \(task.repository)").designFont(14, relativeTo: .subheadline)
            }
            VStack(alignment: .leading, spacing: 4) {
              WorkOriginLabel(macID: task.macID, size: 14)
              Text(task.repository).designFont(14, relativeTo: .subheadline)
            }
          }
          .foregroundStyle(CompanionStyle.secondaryText)
        }
        WorkSurface(spacing: 8, radius: 16) {
          HStack(alignment: .firstTextBaseline, spacing: 10) {
            DesignIcon(task.status.designIcon, size: 22).foregroundStyle(task.status.color)
            Text(task.status.title).designFont(18, weight: .semibold)
              .frame(maxWidth: .infinity, alignment: .leading)
            Text("\(task.elapsedSeconds / 60) min").designFont(13, relativeTo: .caption)
              .foregroundStyle(CompanionStyle.secondaryText)
          }
          Text("Updated \(task.updatedAt.formatted(.relative(presentation: .numeric)))")
            .designFont(15, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText).padding(.leading, 32)
        }
        VStack(alignment: .leading, spacing: 6) {
          WorkSectionHeading(title: store.isPreview ? "YOUR REQUEST" : "CURRENT STATUS")
          WorkSurface { Text(task.currentRequest).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled) }
        }
        if let result = task.latestResult {
          WorkSectionHeading(title: "LATEST RESULT")
          WorkSurface {
            Text(result).designFont(15, relativeTo: .subheadline).textSelection(.enabled)
          }
        }
        if task.status == .needsInput {
          WorkSurface {
            Label(store.isPreview ? "Answer required" : "Needs attention on Mac", systemImage: "questionmark.circle")
              .font(.headline).foregroundStyle(.orange)
            Text(store.isPreview ? "This sample question is read-only. A live decision will show its exact scope, available answers, and expiry before you respond." : "Open ByteQuay on this Mac to see and respond to the current request.")
              .foregroundStyle(.secondary)
          }
        }
        if store.isPreview, textSize.isAccessibilitySize {
          WorkComposerSurface { previewComposer(task) }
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
        WorkComposerSurface { previewComposer(task) }.padding(.horizontal, 10).padding(.bottom, 4)
      }
    }
    .foregroundStyle(CompanionStyle.primaryText)
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Task") }
    .toolbar(.hidden, for: .navigationBar)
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
    VStack(alignment: .leading, spacing: 4) {
      let sourceLayout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout())
      sourceLayout {
        HStack(spacing: 5) {
          DesignIcon("lock", size: 13)
          Text("To \(store.macName(task.macID))")
        }.designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
        if !textSize.isAccessibilitySize {
          Spacer()
        }
        if task.status == .running {
          Button(role: .destructive) {
            actionTitle = "Stop this turn"
            showAction = true
          } label: {
            Label("Stop turn", systemImage: "stop")
          }
          .buttonStyle(WorkStopButtonStyle())
          .accessibilityLabel("Stop this turn")
        }
      }
      HStack(alignment: textSize.isAccessibilitySize ? .top : .bottom, spacing: 8) {
        TextField("Add a follow-up…", text: $followUp, axis: .vertical)
          .focused($composerFocused)
          .lineLimit(1 ... (textSize.isAccessibilitySize ? 2 : 5))
          .designFont(17)
          .padding(.vertical, 9)
          .accessibilityIdentifier("previewTaskFollowUp")
        Button {
          actionTitle = "Continue task"
          showAction = true
        } label: {
          DesignIcon("arrow-up", size: 22)
        }
        .buttonStyle(WorkSendButtonStyle())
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
    ScrollView {
      VStack(alignment: .leading, spacing: 14) {
        VStack(alignment: .leading, spacing: 6) {
          Label(item.sourceLabel, systemImage: "doc.text").designFont(13, relativeTo: .caption)
            .foregroundStyle(CompanionStyle.secondaryText)
          Text(item.title).designFont(24, weight: .bold, relativeTo: .title2).lineSpacing(2)
          ViewThatFits(in: .horizontal) {
            HStack(spacing: 6) {
              WorkOriginLabel(macID: item.macID, size: 14)
              Text("· \(item.repository) · \(item.statusLabel)").designFont(14, relativeTo: .subheadline)
            }
            VStack(alignment: .leading, spacing: 4) {
              WorkOriginLabel(macID: item.macID, size: 14)
              Text("\(item.repository) · \(item.statusLabel)").designFont(14, relativeTo: .subheadline)
            }
          }
          .foregroundStyle(CompanionStyle.secondaryText)
        }
        WorkSurface { Text(item.summary).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled) }
      }
      .padding(16)
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Work item") }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      VStack(spacing: 8) {
        Text("Runs on \(store.macName(item.macID)) · \(item.repository)")
          .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
          .multilineTextAlignment(.center)
        Button { showStart = true } label: { Label("Start task", systemImage: "play") }
          .buttonStyle(WorkStartButtonStyle())
      }
      .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6)
      .background(CompanionStyle.background.opacity(0.96))
    }
    .toolbar(.hidden, for: .navigationBar)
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

  var designIcon: String {
    switch self {
    case .running: "loader-circle"
    case .needsInput: "message-circle-question"
    case .completed: "circle-check"
    case .failed: "circle-help"
    case .stopped: "circle-x"
    }
  }

  var color: Color {
    switch self {
    case .running: CompanionStyle.accent
    case .needsInput: WorkStyle.attention
    case .completed: CompanionStyle.success
    case .failed: .red
    case .stopped: .secondary
    }
  }
}
