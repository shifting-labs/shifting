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

struct AssistantView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var conversationIDs: [UUID: String] = [:]
  @State private var sending = false
  @State private var stopReply: AssistantStop?
  @State private var attachment: AssistantPRAttachment?
  @State private var voice = VoiceInputService()
  @State private var action: AssistantAction?

  init(attachment: AssistantPRAttachment? = nil) {
    _attachment = State(initialValue: attachment)
  }

  private var destination: CompanionMac? {
    store.macs.first { $0.id == store.selectedMacID }
  }

  var body: some View {
    ScrollView {
      if store.macs.isEmpty {
        UnpairedView().padding(.top, 28)
      } else {
        VStack(alignment: .leading, spacing: 20) {
          header
          if let destination {
            conversation(for: destination)
          } else {
            inbox
          }
        }
        .padding(16)
      }
    }
    .background(CompanionStyle.background)
    .navigationTitle("Assistant")
    .toolbar {
      ToolbarItem(placement: .topBarTrailing) { MacScopePicker() }
    }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if let destination {
        composer(for: destination)
      }
    }
    .modifier(ReadPolling(addresses: readAddresses))
    .onAppear { prepareConversation() }
    .onDisappear { voice.cancel() }
    .onChange(of: store.selectedMacID) { _, _ in voice.cancel(); attachment = nil; prepareConversation() }
    .onChange(of: sync.navigationID) { _, _ in attachment = nil }
    .onChange(of: store.isPreview) { _, _ in voice.cancel() }
    .confirmationDialog("Stop the observed Assistant reply?", isPresented: Binding(get: { stopReply != nil }, set: {
      if !$0 {
        stopReply = nil
      }
    }), titleVisibility: .visible) {
      if let stopReply {
        Button("Stop on \(store.macName(stopReply.macID))", role: .destructive) {
          Task { _ = await sync.send(.stop(target: stopReply.target), macID: stopReply.macID, store: store) }
        }
      }
    }
    .sheet(item: $action) { action in
      PreviewActionSheet(title: action.title, macName: action.macName, detail: action.detail)
    }
  }

  private var header: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(destination == nil ? "A little clarity for your day." : "What would you like to work on?")
        .font(.title2.weight(.semibold))
      Text(destination == nil
        ? "Updates from your Macs, together. Choose a Mac to start a conversation."
        : "Your conversation stays with this Mac, even when you switch to another.")
        .font(.subheadline)
        .foregroundStyle(.secondary)
    }
  }

  private var inbox: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("NEEDS YOUR ATTENTION")
        .font(.caption.weight(.semibold))
        .foregroundStyle(.secondary)
      ForEach(store.visibleTasks.filter { $0.status == .needsInput }, id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: {
          Surface {
            StatusLabel(title: store.isPreview ? "Answer required" : "Needs attention", symbol: "questionmark.circle", color: .orange)
            Text(task.title).font(.headline).foregroundStyle(.primary)
            Text(task.latestResult ?? task.currentRequest).font(.subheadline).foregroundStyle(.secondary)
            OriginLabel(macID: task.macID)
            Text(store.isPreview ? "Review question →" : "View task →").font(.subheadline.weight(.semibold))
          }
        }
        .buttonStyle(.plain)
      }
      Text("IN PROGRESS")
        .font(.caption.weight(.semibold))
        .foregroundStyle(.secondary)
        .padding(.top, 8)
      ForEach(store.visibleTasks.filter { $0.status == .running }, id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
          .buttonStyle(.plain)
      }
      Surface {
        Label("Start with your Assistant", systemImage: "sparkles").font(.headline)
        ForEach(store.macs) { mac in
          Button {
            store.selectedMacID = mac.id
          } label: {
            HStack {
              Label(mac.name, systemImage: "desktopcomputer")
              Spacer()
              Image(systemName: "chevron.right").font(.caption)
            }
            .frame(minHeight: 44)
          }
        }
      }
    }
  }

  private func conversation(for mac: CompanionMac) -> some View {
    VStack(alignment: .leading, spacing: 16) {
      Label("Last contact \(mac.lastContact.formatted(.relative(presentation: .numeric)))", systemImage: "clock")
        .font(.caption)
        .foregroundStyle(.secondary)
      if !store.isPreview {
        Picker("Conversation", selection: Binding(get: { conversationIDs[mac.id] ?? "" }, set: { conversationIDs[mac.id] = $0.isEmpty ? UUID().uuidString : $0 })) {
          Text("New conversation").tag(conversationIDs[mac.id].flatMap { id in conversations(mac.id).contains(where: { $0.id == id }) ? nil : id } ?? "")
          ForEach(conversations(mac.id), id: \.id) { Text($0.title).tag($0.id) }
        }
        HStack {
          Button("New conversation", systemImage: "square.and.pencil") { conversationIDs[mac.id] = UUID().uuidString }
          Spacer()
          NavigationLink("Requests") { RequestOutboxView(macID: mac.id) }
        }.font(.subheadline)
        ReadStatusView(state: sync.reads.state(.conversations, macID: mac.id))
      }
      ForEach(displayedMessages(mac.id), id: \.scopedID) { message in
        VStack(alignment: .leading, spacing: 8) {
          Label(message.role == .user ? "You" : "Assistant", systemImage: message.role == .user ? "person.crop.circle" : "sparkles")
            .font(.caption.weight(.semibold)).foregroundStyle(.secondary)
          Text(message.text).textSelection(.enabled)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
        .background(message.role == .user ? CompanionStyle.accent.opacity(0.07) : CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      }
      if !store.isPreview, let id = conversationIDs[mac.id] {
        ReadStatusView(state: sync.reads.state(.messages(conversationID: id, limit: 30), macID: mac.id))
      }
      if !store.isPreview, let conversationID = conversationIDs[mac.id] {
        ForEach(navigationMessages(mac.id), id: \.id) { message in
          if let navigation = message.navigation {
            NavigationLink { AssistantDestinationView(navigation: navigation, conversationID: conversationID) } label: {
              Label(message.text.isEmpty ? "Open on this iPhone" : message.text, systemImage: "arrow.up.forward.app")
                .font(.subheadline).frame(minHeight: 44)
            }
          }
        }
      }
      if !store.isPreview {
        ForEach(pendingMessages(mac.id)) { entry in
          Surface {
            Text("You · \(entry.statusTitle)").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            if case let .assistantMessage(_, text, _) = entry.request.operation {
              Text(text).textSelection(.enabled)
            }
          }
        }
      }
      ForEach(store.visibleTasks, id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
          .buttonStyle(.plain)
      }
      Text(store.isPreview ? "Only recent messages and the latest task results appear here." : "Recent messages and task summaries are requested from this Mac. Full logs remain on the Mac.")
        .font(.footnote)
        .foregroundStyle(.secondary)
    }
  }

  private var readAddresses: [ReadAddress] {
    guard let destination else { return [] }
    var values = [ReadAddress(macID: destination.id, query: .catalog), ReadAddress(macID: destination.id, query: .conversations)]
    if let id = conversationIDs[destination.id] {
      values.append(ReadAddress(macID: destination.id, query: .messages(conversationID: id, limit: 30)))
    }
    return values
  }

  private func prepareConversation() {
    if let attachment, attachment.macID != destination?.id {
      self.attachment = nil
    }
    if let id = destination?.id, conversationIDs[id] == nil {
      conversationIDs[id] = UUID().uuidString
    }
  }

  private func conversations(_ macID: UUID) -> [ReadConversation] {
    if case let .conversations(value) = sync.reads.state(.conversations, macID: macID).data {
      return value.conversations
    }
    return []
  }

  private func displayedMessages(_ macID: UUID) -> [AssistantMessage] {
    if store.isPreview {
      return store.messages.filter { $0.macID == macID }
    }
    guard let id = conversationIDs[macID], case let .messages(value) = sync.reads.state(.messages(conversationID: id, limit: 30), macID: macID).data else { return [] }
    return value.messages.filter { $0.kind == "USER" || $0.kind == "REPLY" || $0.kind == "RECEIPT" && $0.navigation == nil }.map {
      AssistantMessage(id: $0.id, macID: macID, role: $0.kind == "USER" ? .user : .assistant, text: $0.text + ($0.truncated ? "\n[Message shortened on iPhone]" : ""))
    }
  }

  private func navigationMessages(_ macID: UUID) -> [ReadMessage] {
    guard let id = conversationIDs[macID], let grant = sync.activeGrant(macID) else { return [] }
    let state = sync.reads.state(.messages(conversationID: id, limit: 30), macID: macID)
    guard !state.isStale, case let .messages(value) = state.data else { return [] }
    return value.messages.filter {
      guard let navigation = $0.navigation else { return false }
      return AssistantNavigation.target(navigation, grant: grant, entries: sync.outbox.visibleEntries, conversationID: id) != nil
    }
  }

  private func attachedContext(_ macID: UUID) -> AssistantContext? {
    guard let attachment, let scope = sync.activeGrant(macID)?.accountScope else { return nil }
    return try? attachment.context(macID: macID, accountScope: scope)
  }

  private func runningReply(_ macID: UUID) -> ExecutionTarget? {
    guard let id = conversationIDs[macID] else { return nil }
    let read = sync.reads.state(.messages(conversationID: id, limit: 30), macID: macID)
    guard !read.isStale, case let .messages(value) = read.data, let reply = value.conversation.runningReplyID else { return nil }
    return .assistantReply(conversationID: id, replyID: reply)
  }

  private func pendingMessages(_ macID: UUID) -> [OutboxEntry] {
    let displayed = Set(displayedMessages(macID).map(\.id))
    return Array(sync.outbox.visibleEntries.filter { entry in
      guard entry.request.destinationMacID == macID, case let .assistantMessage(id, _, _) = entry.request.operation,
            id == conversationIDs[macID] else { return false }
      return entry.receipt?.result.map { !displayed.contains($0.id) } ?? true
    }.prefix(5))
  }

  private func composer(for mac: CompanionMac) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      if let attachment {
        VStack(alignment: .leading, spacing: 4) {
          HStack {
            Label("\(attachment.repository) #\(attachment.target.number)", systemImage: "paperclip").font(.caption.weight(.semibold))
            Spacer()
            Button("Remove") { self.attachment = nil }.font(.caption)
          }
          Text("Attached from \(store.macName(attachment.macID)) · \(attachment.target.expectedHead.prefix(12))").font(.caption2).foregroundStyle(.secondary)
          if attachedContext(mac.id) == nil {
            Text("This context expired. Remove it or reopen the PR to attach its current version.").font(.caption).foregroundStyle(.orange)
          }
        }
      }
      Label("To \(mac.name)", systemImage: "desktopcomputer")
        .font(.caption).foregroundStyle(.secondary)
      if !store.isPreview, let target = runningReply(mac.id) {
        HStack {
          Text("Reply running").font(.caption).foregroundStyle(.secondary)
          Spacer()
          Button("Steer reply") {
            let text = store.draft(for: mac.id)
            sending = true
            Task {
              if await sync.send(.steer(target: target, text: text), macID: mac.id, store: store) != nil,
                 store.draft(for: mac.id) == text
              {
                store.setDraft("", for: mac.id)
              }
              sending = false
            }
          }.disabled(sending || store.draft(for: mac.id).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.draft(for: mac.id).utf8.count > 32 * 1024)
          Button("Stop reply", role: .destructive) { stopReply = AssistantStop(macID: mac.id, target: target) }
        }.font(.caption)
      }
      HStack(alignment: .bottom, spacing: 10) {
        TextEditor(text: Binding(
          get: { store.draft(for: mac.id) },
          set: { store.setDraft($0, for: mac.id) }
        ))
        .frame(height: 80)
        .scrollContentBackground(.hidden)
        .accessibilityLabel("Ask ByteQuay")
        .padding(12)
        .background(CompanionStyle.background, in: RoundedRectangle(cornerRadius: 14))
        .accessibilityIdentifier("assistantDraft")
        Button {
          if store.isPreview {
            action = AssistantAction(title: "Voice input", macName: mac.name,
                                     detail: "Voice input transcribes on this iPhone. Only the text you send goes to your Mac; recordings stay off iCloud.")
          } else if voice.isActive {
            voice.finish()
          } else {
            Task {
              await voice.start { text in
                guard store.selectedMacID == mac.id, !store.isPreview else { return }
                let existing = store.draft(for: mac.id)
                store.setDraft(existing.isEmpty ? text : existing + "\n" + text, for: mac.id)
              }
            }
          }
        } label: {
          Image(systemName: voice.isActive ? "stop.circle.fill" : "mic").frame(width: 44, height: 44)
        }
        .accessibilityLabel(store.isPreview ? "Voice input preview" : voice.isActive ? "Finish dictation" : "Dictate on this iPhone")
        .disabled(voice.phase == .requestingPermission || voice.phase == .finishing)
        Button {
          if store.isPreview {
            action = AssistantAction(title: "Send to Assistant", macName: mac.name, detail: store.draft(for: mac.id))
          } else if let id = conversationIDs[mac.id] {
            let capturedContext = attachedContext(mac.id)
            guard attachment == nil || capturedContext != nil else { return }
            let context = capturedContext ?? AssistantContext()
            let text = store.draft(for: mac.id)
            sending = true
            Task {
              if await sync.send(.assistantMessage(conversationID: id, text: text, context: context), macID: mac.id, store: store) != nil,
                 store.draft(for: mac.id) == text
              {
                store.setDraft("", for: mac.id)
              }
              sending = false
            }
          }
        } label: {
          Image(systemName: "arrow.up.circle.fill").font(.title).frame(width: 44, height: 44)
        }
        .disabled(sending || (attachment != nil && attachedContext(mac.id) == nil) || (!store.isPreview && sync.activeGrant(mac.id) == nil) || store.draft(for: mac.id).utf8.count > 32 * 1024 || store.draft(for: mac.id).utf16.count > 16 * 1024 || store.draft(for: mac.id).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        .accessibilityLabel(store.isPreview ? "Preview sending message" : "Send message")
      }
      if voice.isActive {
        HStack {
          Text(voice.phase == .requestingPermission ? "Requesting permission…" : voice.phase == .finishing ? "Finishing dictation…" : "Listening on this iPhone…")
          Spacer()
          Button("Cancel") { voice.cancel() }
        }.font(.caption)
        if !voice.interimText.isEmpty {
          Text(voice.interimText).font(.subheadline).foregroundStyle(.secondary).lineLimit(3)
        }
      }
      if let message = voice.message {
        Text(message).font(.caption).foregroundStyle(.secondary)
      }
      if store.draft(for: mac.id).utf8.count > 32 * 1024 || store.draft(for: mac.id).utf16.count > 16 * 1024 {
        Text("This message exceeds the Mac Assistant’s text limit. Shorten it before sending; your original text has been kept.")
          .font(.caption).foregroundStyle(.orange)
      }
      if !store.isPreview, let message = sync.message {
        Text(message).font(.caption).foregroundStyle(.secondary)
      }
      Text(store.isPreview ? "Preview draft · Nothing is sent" : "Only Send queues this text for the selected Mac.")
        .font(.caption2).foregroundStyle(.secondary)
    }
    .padding(12)
    .background(.regularMaterial)
  }
}

private struct AssistantAction: Identifiable {
  let id = UUID()
  let title: String
  let macName: String
  let detail: String
}

private struct AssistantStop {
  let macID: UUID
  let target: ExecutionTarget
}
