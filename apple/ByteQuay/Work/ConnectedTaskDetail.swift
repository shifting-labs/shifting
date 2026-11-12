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

struct ConnectedTaskDetail: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dynamicTypeSize) private var textSize
  let taskID: String
  let macID: UUID
  let title: String
  let repository: String
  let workspaceID: String

  init(task: TaskSummary, workspaceID: String) {
    taskID = task.id
    macID = task.macID
    title = task.title
    repository = task.repository
    self.workspaceID = workspaceID
  }

  init(taskID: String, macID: UUID, workspaceID: String) {
    self.taskID = taskID
    self.macID = macID
    self.workspaceID = workspaceID
    title = "Task"
    repository = ""
  }

  @State private var steer = ""
  @State private var guidanceContext: TaskGuidance?
  @State private var guidanceSaved = false
  @State private var followUp = ""
  @State private var followUpContext: TaskFollowUp?
  @State private var followUpSaved = false
  @State private var stopTarget: ExecutionTarget?
  @State private var sending = false
  @FocusState private var focusedComposer: TaskComposerField?

  private var query: ReadQuery {
    .task(workspaceID: workspaceID, taskID: taskID)
  }

  private var address: ReadAddress {
    ReadAddress(macID: macID, query: query)
  }

  private var followUpNeedsReview: Bool {
    guard let followUpContext else { return false }
    return followUpContext.needsReview(read: read, address: address, grant: sync.activeGrant(macID))
  }

  private var guidanceNeedsReview: Bool {
    guard let guidanceContext else { return !steer.isEmpty }
    return guidanceContext.needsReview(read: read, address: address, grant: sync.activeGrant(macID))
  }

  private var read: ReadViewState {
    sync.reads.state(query, macID: macID)
  }

  private var detail: ReadTaskDetail? {
    if case let .task(value) = read.data {
      return value
    }
    return nil
  }

  private var target: ExecutionTarget? {
    guard !read.isStale, let turn = detail?.currentTurn, !turn.cancellationRequested else { return nil }
    return .task(taskID: taskID, turnID: turn.turnID)
  }

  private var showsGuidance: Bool {
    detail?.currentTurn != nil || guidanceContext != nil || !steer.isEmpty
  }

  private var pinsFollowUp: Bool {
    followUpContext != nil || !showsGuidance
  }

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 14) {
        VStack(alignment: .leading, spacing: 6) {
          Text(detail?.title ?? title).designFont(24, weight: .bold, relativeTo: .title2).lineSpacing(2)
          ViewThatFits(in: .horizontal) {
            HStack(spacing: 6) {
              WorkOriginLabel(macID: macID, size: 14)
              Text("· \(detail?.repository ?? repository)").designFont(14, relativeTo: .subheadline)
            }
            VStack(alignment: .leading, spacing: 4) {
              WorkOriginLabel(macID: macID, size: 14)
              Text(detail?.repository ?? repository).designFont(14, relativeTo: .subheadline)
            }
          }
          .foregroundStyle(CompanionStyle.secondaryText)
        }
        ReadStatusView(state: read)
        if let detail {
          WorkSurface(spacing: 8, radius: 16) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
              DesignIcon(detail.currentTurn == nil ? "list-checks" : "loader-circle", size: 22)
                .foregroundStyle(detail.decisions.isEmpty ? CompanionStyle.accent : WorkStyle.attention)
              Text(detail.currentTurn?.state.capitalized ?? detail.state.capitalized)
                .designFont(18, weight: .semibold).frame(maxWidth: .infinity, alignment: .leading)
              if let turn = detail.currentTurn {
                Text("\(turn.elapsedMilliseconds / 60000) min").designFont(13, relativeTo: .caption)
                  .foregroundStyle(CompanionStyle.secondaryText)
              }
            }
            if let turn = detail.currentTurn {
              Text(detail.state.capitalized).designFont(15, relativeTo: .subheadline)
                .foregroundStyle(CompanionStyle.secondaryText).padding(.leading, 32)
              if turn.cancellationRequested {
                Label("Stop requested", systemImage: "stop.circle")
              }
            }
          }
          TaskRequestView(original: detail.originalRequest, turn: detail.currentTurn, isStale: read.isStale)
          if let turn = detail.currentTurn {
            TaskPlanView(turn: turn, isStale: read.isStale)
            TaskSubagentsView(turn: turn, isStale: read.isStale)
          }
          if let result = detail.latestResult {
            WorkSectionHeading(title: "LATEST RESULT")
            WorkSurface {
              Text(result.text).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
              if result.truncated {
                Text("Result shortened on iPhone.").font(.caption).foregroundStyle(.secondary)
              }
            }
          }
          if detail.decisionsUnavailable {
            Label("A decision needs the full details on your Mac.", systemImage: "exclamationmark.circle").foregroundStyle(.orange)
          }
          ForEach(detail.decisions, id: \.decisionID) { decision in
            TaskDecisionView(decision: decision, macID: macID, workspaceID: detail.workspaceID, current: !read.isStale)
          }
          if !detail.queuedInputs.isEmpty {
            Surface {
              Text("Queued inputs").font(.headline)
              ForEach(detail.queuedInputs, id: \.id) { input in
                Text("\(input.state.capitalized) · \(Date(timeIntervalSince1970: Double(input.createdAt) / 1000).formatted(.relative(presentation: .numeric)))")
              }
              if detail.queueTruncated {
                Text("More queued inputs remain on the Mac.").font(.caption)
              }
            }
          }
          if !detail.subagents.isEmpty {
            Surface {
              Text("Completed subagents").font(.headline)
              ForEach(detail.subagents, id: \.id) { agent in LabeledContent(agent.label, value: agent.state.capitalized) }
              if detail.subagentsTruncated {
                Text("Older subagents remain on the Mac.").font(.caption)
              }
            }
          }
          if detail.currentTurn == nil || followUpContext != nil, textSize.isAccessibilitySize || !pinsFollowUp {
            WorkComposerSurface { followUpComposer(detail) }
          }
        }
        if showsGuidance, textSize.isAccessibilitySize || pinsFollowUp {
          WorkComposerSurface { guidanceComposer }
        }
        if let number = store.tasks.first(where: { $0.macID == macID && $0.id == taskID })?.pullRequestNumber {
          NavigationLink("Pull request #\(number)") {
            NavigationPullRequestView(target: ReadNavigationTarget(kind: "pullRequest", page: nil, workspaceID: workspaceID, section: nil, taskID: nil,
                                                                   hostingAccountID: nil, hostingRepositoryID: nil, number: number), macID: macID)
          }
          .accessibilityIdentifier("taskPullRequest")
        }
        NavigationLink("Request status") { RequestOutboxView(macID: macID) }
        if let message = sync.message {
          Text(message).font(.footnote).foregroundStyle(.secondary)
        }
      }.padding(16)
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Task") }
    .toolbar(.hidden, for: .navigationBar)
    .scrollDismissesKeyboard(.interactively)
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if !textSize.isAccessibilitySize {
        VStack(spacing: 0) {
          if pinsFollowUp {
            if let detail {
              WorkComposerSurface { followUpComposer(detail) }
            }
          } else if showsGuidance {
            WorkComposerSurface { guidanceComposer }
          }
        }
        .padding(.horizontal, 10)
        .padding(.bottom, 4)
      }
    }
    .toolbar {
      ToolbarItemGroup(placement: .keyboard) {
        if focusedComposer != nil {
          Spacer()
          Button("Done") { focusedComposer = nil }
        }
      }
    }
    .modifier(ReadPolling(addresses: [ReadAddress(macID: macID, query: query)]))
    .modifier(ReadRefresh(addresses: [ReadAddress(macID: macID, query: query)]))
    .confirmationDialog("Stop the observed turn?", isPresented: Binding(get: { stopTarget != nil }, set: {
      if !$0 {
        stopTarget = nil
      }
    }), titleVisibility: .visible) {
      if let stopTarget {
        Button("Stop on \(store.macName(macID))", role: .destructive) { send(.stop(target: stopTarget)) {} }
      }
    } message: { Text(title) }
    .onChange(of: detail) { _, _ in observeDrafts() }
    .onChange(of: sync.activeGrant(macID)) { _, _ in observeDrafts() }
    .onChange(of: sync.navigationID) { _, _ in observeDrafts() }
  }

  private var guidanceComposer: some View {
    VStack(alignment: .leading, spacing: 4) {
      let sourceLayout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
      sourceLayout {
        HStack(spacing: 5) {
          DesignIcon("lock", size: 13)
          Text("To \(store.macName(macID))")
        }.designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
        if !textSize.isAccessibilitySize {
          Spacer(minLength: 8)
        }
        if detail?.currentTurn != nil {
          Button(role: .destructive) { stopTarget = target } label: {
            Label("Stop turn", systemImage: "stop")
          }
          .buttonStyle(WorkStopButtonStyle()).accessibilityLabel("Stop this turn")
          .disabled(target == nil || sending)
        }
      }
      HStack(alignment: textSize.isAccessibilitySize ? .top : .bottom, spacing: 8) {
        TextEditor(text: Binding(get: { steer }, set: { updateGuidance($0) }))
          .focused($focusedComposer, equals: .guidance)
          .designFont(17)
          .frame(height: textSize.isAccessibilitySize ? 140 : 44)
          .scrollContentBackground(.hidden)
          .overlay(alignment: .topLeading) {
            if steer.isEmpty {
              Text("Guide this turn…").designFont(17).foregroundStyle(CompanionStyle.secondaryText)
                .padding(.top, 8).padding(.leading, 5).allowsHitTesting(false).accessibilityHidden(true)
            }
          }
          .accessibilityLabel("Task guidance").accessibilityIdentifier("taskGuidance")
        Button { sendGuidance() } label: {
          DesignIcon("arrow-up", size: 22)
        }
        .buttonStyle(WorkSendButtonStyle())
        .accessibilityLabel("Send guidance")
        .disabled(sending || guidanceContext == nil || guidanceNeedsReview || read.isStale || steer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || steer.utf8.count > RemoteRequest.maximumTextBytes)
      }
      if guidanceNeedsReview {
        Text(guidanceContext == nil ? "Review the current task before sending this draft." : "The turn or pairing changed. Review the current task before sending your saved draft.")
          .font(.footnote).foregroundStyle(.orange)
        Button("Use current turn") { useCurrentTurn() }
          .frame(minHeight: 44)
          .disabled(sending || target == nil || sync.activeGrant(macID) == nil)
      }
      if read.isStale {
        Text("Waiting for current task details before sending.").font(.caption).foregroundStyle(.secondary)
      }
      if guidanceSaved {
        Label("Guidance saved on this iPhone. See Request status for updates.", systemImage: "tray").font(.caption)
      }
    }
  }

  private func updateGuidance(_ text: String) {
    if steer.isEmpty, guidanceContext == nil, !text.isEmpty {
      useCurrentTurn()
    }
    steer = text
    guidanceSaved = false
    if text.isEmpty {
      guidanceContext = nil
    }
  }

  private func useCurrentTurn() {
    guard let grant = sync.activeGrant(macID), let context = try? TaskGuidance(read: read, address: address, grant: grant) else { return }
    guidanceContext = context
    guidanceSaved = false
  }

  private func sendGuidance() {
    observeDrafts()
    guard let captured = guidanceContext,
          let operation = try? captured.operation(text: steer, read: read, address: address, grant: sync.activeGrant(macID)) else { return }
    let text = steer
    sending = true
    guidanceSaved = false
    Task {
      defer { sending = false }
      guard captured.matches(read: read, address: address, grant: sync.activeGrant(captured.macID)) else {
        observeDrafts()
        return
      }
      if await sync.send(operation, macID: captured.macID, store: store, inspectionOrigin: .taskWorkspace(captured.workspaceID)) != nil {
        guidanceSaved = true
        if steer == text {
          steer = ""
          guidanceContext = nil
        }
      }
    }
  }

  private func followUpComposer(_ detail: ReadTaskDetail) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 5) {
        DesignIcon("lock", size: 13)
        Text("Follow up on \(store.macName(macID))")
      }.designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
      Text(detail.followUpAvailability.explanation).designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
      if followUpContext != nil {
        HStack(alignment: textSize.isAccessibilitySize ? .top : .bottom, spacing: 8) {
          TextEditor(text: $followUp)
            .focused($focusedComposer, equals: .followUp)
            .designFont(17)
            .frame(height: textSize.isAccessibilitySize ? 140 : 44)
            .scrollContentBackground(.hidden)
            .overlay(alignment: .topLeading) {
              if followUp.isEmpty {
                Text("Add a follow-up…").designFont(17).foregroundStyle(CompanionStyle.secondaryText)
                  .padding(.top, 8).padding(.leading, 5).allowsHitTesting(false).accessibilityHidden(true)
              }
            }
            .accessibilityLabel("Task follow-up").accessibilityIdentifier("taskFollowUp")
          Button { sendFollowUp() } label: {
            DesignIcon("arrow-up", size: 22)
          }
          .buttonStyle(WorkSendButtonStyle())
          .accessibilityLabel("Send follow-up")
          .disabled(sending || followUpNeedsReview || read.isStale || followUp.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || followUp.utf8.count > RemoteRequest.maximumTextBytes)
        }
        if followUpNeedsReview {
          Text("The task or pairing changed while you were composing. Your draft is unchanged. Review the latest result above before using the current task state.")
            .font(.footnote).foregroundStyle(.orange)
          Button("Use current task state") { beginFollowUp() }
            .frame(minHeight: 44)
            .disabled(sending || read.isStale || detail.followUpAvailability != .available || sync.activeGrant(macID) == nil)
        }
      } else if detail.followUpAvailability == .available {
        Button("Begin follow-up", systemImage: "square.and.pencil") { beginFollowUp() }
          .frame(minHeight: 44).disabled(sending || read.isStale || sync.activeGrant(macID) == nil)
      }
      if read.isStale {
        Text("Waiting for current task details before sending.").font(.caption).foregroundStyle(.secondary)
      }
      if followUpSaved {
        Label("Previous follow-up saved on this iPhone. See Request status for updates.", systemImage: "tray").font(.caption)
      }
    }
  }

  private func beginFollowUp() {
    guard let grant = sync.activeGrant(macID), let context = try? TaskFollowUp(read: read, address: address, grant: grant) else { return }
    followUpContext = context
    followUpSaved = false
  }

  private func observeDrafts() {
    guidanceContext?.observe(read: read, address: address, grant: sync.activeGrant(macID))
    followUpContext?.observe(read: read, address: address, grant: sync.activeGrant(macID))
  }

  private func sendFollowUp() {
    observeDrafts()
    guard let captured = followUpContext,
          let operation = try? captured.operation(text: followUp, read: read, address: address, grant: sync.activeGrant(macID)) else { return }
    let text = followUp
    sending = true
    followUpSaved = false
    Task {
      defer { sending = false }
      guard captured.matches(read: read, address: address, grant: sync.activeGrant(captured.macID)) else {
        observeDrafts()
        return
      }
      if await sync.send(operation, macID: captured.macID, store: store) != nil {
        followUpSaved = true
        if followUp == text {
          followUp = ""
          followUpContext = nil
        }
      }
    }
  }

  private func send(_ operation: RemoteOperation, saved: @escaping @MainActor () -> Void) {
    sending = true
    Task {
      if await sync.send(operation, macID: macID, store: store, inspectionOrigin: .taskWorkspace(workspaceID)) != nil {
        saved()
      }
      sending = false
    }
  }
}

private enum TaskComposerField: Hashable { case guidance, followUp }

struct TaskSubagentsView: View {
  let turn: ReadTaskCurrentTurn
  let isStale: Bool

  var body: some View {
    Surface {
      Text(isStale ? "Subagents from cached turn" : "Subagents in this turn").font(.headline)
      if let children = turn.subagents {
        ForEach(children, id: \.id) { child in
          VStack(alignment: .leading, spacing: 4) {
            Text(child.label).font(.subheadline.weight(.medium))
            Text(child.state.label).font(.subheadline).foregroundStyle(.secondary)
          }
          .accessibilityElement(children: .combine)
        }
        if turn.subagentsTruncated {
          Text("Some subagents or labels are omitted on iPhone.").font(.caption).foregroundStyle(.secondary)
        }
      } else {
        Text("No subagent status has been received for this turn.").font(.subheadline).foregroundStyle(.secondary)
      }
    }
  }
}

struct TaskPlanView: View {
  let turn: ReadTaskCurrentTurn
  let isStale: Bool

  var body: some View {
    if let plan = turn.plan, !plan.isEmpty || turn.planTruncated {
      Surface {
        Text(isStale ? "Plan from cached turn" : "Current plan").font(.headline)
        ForEach(Array(plan.enumerated()), id: \.offset) { index, step in
          VStack(alignment: .leading, spacing: 4) {
            Text("\(index + 1). \(step.text)").textSelection(.enabled)
            Text(step.state.label).font(.caption).foregroundStyle(.secondary)
          }.accessibilityElement(children: .combine)
        }
        if turn.planTruncated {
          Text("Some plan steps or text are omitted on iPhone.").font(.caption).foregroundStyle(.secondary)
        }
      }
    }
  }
}

private struct TaskDecisionView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let decision: ReadTaskDecision
  let macID: UUID
  let workspaceID: String
  let current: Bool
  @State private var answers: [String: String] = [:]
  @State private var choices: [String: Set<String>] = [:]
  @State private var sending = false
  @State private var saved = false
  @State private var allowConfirmation = false

  private var available: Bool {
    current && !saved && !sending && Double(decision.sourceDeadline) > Date.now.timeIntervalSince1970 * 1000
  }

  private var completeAnswers: Bool {
    decision.questions.allSatisfy { !$0.required || !(answers[$0.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
      && answers.values.reduce(0) { $0 + $1.utf8.count } <= 32 * 1024
  }

  var body: some View {
    WorkStatusCard(color: .orange) {
      Label(decision.title, systemImage: "questionmark.circle").font(.headline)
      if decision.kind == "approval" {
        Text(decision.detail).textSelection(.enabled)
      }
      if let command = decision.command {
        Text(command).font(.body.monospaced()).textSelection(.enabled)
      }
      if !decision.requestedPermissions.isEmpty {
        Text("Permissions: \(decision.requestedPermissions.joined(separator: ", "))").font(.subheadline)
      }
      if let scope = decision.scope {
        Text("\(scope.operation) · \(scope.hosts.joined(separator: ", "))").font(.subheadline)
        if let repository = scope.repository {
          Text(repository).font(.subheadline)
        }
      }
      Text(decision.sandboxed ? "Runs within the requested sandbox" : "May run outside the sandbox").font(.caption).foregroundStyle(.secondary)
      Text("Expires \(Date(timeIntervalSince1970: Double(decision.sourceDeadline) / 1000).formatted(date: .omitted, time: .shortened))").font(.caption)
      ForEach(decision.questions, id: \.id) { question in
        Text(question.text).font(.headline)
        ForEach(question.options, id: \.label) { option in
          Button {
            if question.multiSelect {
              var selected = choices[question.id, default: []]
              if selected.contains(option.label) {
                selected.remove(option.label)
              } else {
                selected.insert(option.label)
              }
              choices[question.id] = selected
              answers[question.id] = question.options.map(\.label).filter { selected.contains($0) }.joined(separator: ", ")
            } else {
              answers[question.id] = option.label
            }
          } label: {
            VStack(alignment: .leading) {
              Label(option.label, systemImage: question.multiSelect && choices[question.id, default: []].contains(option.label) ? "checkmark.square" : "square")
              if !option.description.isEmpty {
                Text(option.description).font(.caption).foregroundStyle(.secondary)
              }
            }
          }.disabled(!available)
        }
        TextField(question.multiSelect ? "Your choices or another answer" : "Your answer", text: Binding(get: { answers[question.id] ?? "" }, set: { answers[question.id] = $0 }), axis: .vertical)
          .textFieldStyle(.roundedBorder).disabled(!available)
      }
      if saved {
        Label("Response saved on this iPhone. See Request status for updates.", systemImage: "tray")
      }
      if decision.kind == "question" {
        Button("Send answers") { send(.question(answers: answers)) }.disabled(!available || !completeAnswers)
      } else if decision.availableDecisions.contains("allowOnce") {
        Button("Allow once") { allowConfirmation = true }.disabled(!available)
      }
      if decision.availableDecisions.contains("deny") {
        Button("Deny", role: .destructive) { send(.approval(decision: .deny)) }.disabled(!available)
      }
    }
    .confirmationDialog("Allow this request once?", isPresented: $allowConfirmation, titleVisibility: .visible) {
      Button("Allow once on \(store.macName(macID))") { send(.approval(decision: .allowOnce)) }.disabled(!available)
    } message: { Text(decision.title) }
  }

  private func send(_ answer: DecisionAnswer) {
    sending = true
    Task {
      saved = await sync.send(.replyToDecision(decisionID: decision.decisionID, taskID: decision.taskID, turnID: decision.turnID,
                                               sourceDeadline: decision.sourceDeadline, answer: answer), macID: macID, store: store, inspectionOrigin: .taskWorkspace(workspaceID)) != nil
      sending = false
    }
  }
}

struct TaskRequestView: View {
  let original: ReadTaskOriginalRequest?
  let turn: ReadTaskCurrentTurn?
  let isStale: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      WorkSectionHeading(title: "YOUR REQUEST")
      WorkSurface {
        if let original {
          Text(original.text).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
          if original.truncated {
            Text("Request shortened on iPhone. Full text remains on the Mac.").font(.caption).foregroundStyle(.secondary)
          }
        } else {
          Text("Original request text is unavailable.").foregroundStyle(.secondary)
        }
        if let turn {
          Divider()
          if let request = turn.request {
            Text(request.kind.label).font(.headline)
            Text(request.text).textSelection(.enabled)
            if request.truncated {
              Text("Input shortened on iPhone. Full text remains on the Mac.").font(.caption).foregroundStyle(.secondary)
            }
          } else {
            Text("Current turn input is unavailable.").foregroundStyle(.secondary)
          }
          if isStale {
            Text("Input from the cached turn. Refresh to see the latest confirmed input.").font(.caption).foregroundStyle(.secondary)
          }
        }
      }
    }
  }
}
