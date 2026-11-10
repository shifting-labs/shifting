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
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var conversationIDs: [UUID: String] = [:]
  @State private var sending = false
  @State private var stopReply: AssistantStop?
  @State private var attachment: AssistantPRAttachment?
  @State private var voice = VoiceInputService()
  @State private var playback = VoicePlaybackService()
  @State private var action: AssistantAction?
  @State private var section = "Conversation"
  @State private var composerDestination: CompanionMac?
  @FocusState private var focusedComposer: UUID?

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
        VStack(alignment: .leading, spacing: 16) {
          if let destination {
            if !store.isPreview {
              Picker("Assistant section", selection: $section) {
                Text("Today").tag("Today")
                Text("Conversation").tag("Conversation")
              }.pickerStyle(.segmented)
            }
            if section == "Today", !store.isPreview {
              AssistantTodayView(mac: destination)
            } else {
              conversation(for: destination)
            }
          } else {
            if store.isPreview {
              inbox
            } else {
              ForEach(store.macs) { AssistantTodayView(mac: $0) }
              chats
              macChoices
            }
          }
        }
        .padding(16)
      }
    }
    .scrollDismissesKeyboard(.interactively)
    .background(destination != nil && section == "Conversation" ? CompanionStyle.surface : CompanionStyle.background)
    .navigationTitle(conversationTitle)
    .toolbarTitleDisplayMode(.inline)
    .toolbar {
      MacScopeToolbar()
    }
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if let destination, section == "Conversation" || store.isPreview {
        if textSize.isAccessibilitySize {
          Button("Message", systemImage: "square.and.pencil") { composerDestination = destination }
            .frame(maxWidth: .infinity, minHeight: 44).padding(12).background(.regularMaterial)
            .accessibilityLabel("Write a message to \(destination.name)")
            .accessibilityIdentifier("assistantWriteMessage")
        } else {
          composer(for: destination)
        }
      }
    }
    .modifier(ReadPolling(addresses: readAddresses))
    .modifier(ReadRefresh(addresses: readAddresses))
    .onAppear { prepareConversation() }
    .onDisappear { voice.cancel(); playback.stop() }
    .onChange(of: store.selectedMacID) { _, _ in voice.cancel(); playback.stop(); attachment = nil; prepareConversation() }
    .onChange(of: sync.navigationID) { _, _ in voice.cancel(); playback.stop(); attachment = nil }
    .onChange(of: conversationIDs) { _, _ in voice.cancel(); playback.stop() }
    .onChange(of: section) { _, _ in voice.cancel(); playback.stop() }
    .onChange(of: store.isPreview) { _, _ in voice.cancel(); playback.stop() }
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
    .sheet(item: $composerDestination, onDismiss: { voice.cancel() }) { mac in
      NavigationStack {
        VStack(spacing: 0) {
          #if DEBUG
            if AssistantUIFixture.launchScenario != nil {
              AssistantUIFixtureBadge()
            }
          #endif
          ScrollView { composer(for: mac) }
            .scrollDismissesKeyboard(.interactively)
        }
        .navigationTitle("Message")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .confirmationAction) { Button("Done") { composerDestination = nil } }
        }
      }
    }
    .sheet(item: $action) { action in
      PreviewActionSheet(title: action.title, macName: action.macName, detail: action.detail)
    }
  }

  private var conversationTitle: String {
    guard let destination, section == "Conversation", let id = conversationIDs[destination.id],
          let conversation = conversations(destination.id).first(where: { $0.id == id }) else { return String(localized: "Assistant") }
    return conversation.title
  }

  private var inbox: some View {
    VStack(alignment: .leading, spacing: 12) {
      previewTasks("Needs you", status: .needsInput)
      previewTasks("Running", status: .running)
      previewTasks("Results", status: .completed)
      macChoices
    }
  }

  @ViewBuilder
  private func previewTasks(_ title: LocalizedStringKey, status: TaskStatus) -> some View {
    let tasks = store.visibleTasks.filter { $0.status == status }
    if !tasks.isEmpty {
      AssistantSectionHeading(title: title, count: tasks.count)
      ForEach(tasks, id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: {
          AssistantCard(color: status == .needsInput ? .orange : status == .completed ? .green : CompanionStyle.accent,
                        symbol: status == .needsInput ? "questionmark.circle" : status == .completed ? "checkmark.circle" : "circle.dotted")
          {
            Text(task.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
            Text(task.latestResult ?? task.currentRequest).font(.subheadline).foregroundStyle(.secondary)
            OriginLabel(macID: task.macID)
          }
        }
        .buttonStyle(.plain)
      }
    }
  }

  private var chats: some View {
    VStack(alignment: .leading, spacing: 8) {
      AssistantSectionHeading(title: "Chats")
      VStack(spacing: 0) {
        ForEach(store.macs) { mac in
          ForEach(conversations(mac.id), id: \.id) { conversation in
            Button {
              conversationIDs[mac.id] = conversation.id
              section = "Conversation"
              store.selectedMacID = mac.id
            } label: {
              HStack(alignment: .top, spacing: 10) {
                Image(systemName: "bubble.left").foregroundStyle(.secondary)
                VStack(alignment: .leading, spacing: 5) {
                  Text(conversation.title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                  OriginLabel(macID: mac.id)
                  Text(Date(timeIntervalSince1970: Double(conversation.updatedAt) / 1000), style: .relative)
                    .font(.caption).foregroundStyle(.secondary)
                }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
              }
              .padding(12).frame(minHeight: 44)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("assistantChat-\(mac.id)-\(conversation.id)")
            Divider().padding(.leading, 42)
          }
          ReadStatusView(state: sync.reads.state(.conversations, macID: mac.id))
            .font(.caption).padding(.horizontal, 12)
        }
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(.primary.opacity(0.08)) }
    }
  }

  private var macChoices: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text("Choose a Mac").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
      ForEach(store.macs) { mac in
        Button {
          section = "Conversation"
          store.selectedMacID = mac.id
        } label: {
          HStack {
            Label(mac.name, systemImage: "desktopcomputer")
            Spacer()
            Image(systemName: "square.and.pencil")
          }.font(.subheadline).frame(minHeight: 44)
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
        Picker("Conversation", selection: Binding(get: { conversationIDs[mac.id] ?? "" }, set: { conversationIDs[mac.id] = $0.isEmpty ? UUID().uuidString.lowercased() : $0 })) {
          Text("New conversation").tag(conversationIDs[mac.id].flatMap { id in conversations(mac.id).contains(where: { $0.id == id }) ? nil : id } ?? "")
          ForEach(conversations(mac.id), id: \.id) { Text($0.title).tag($0.id) }
        }.accessibilityIdentifier("assistantConversation")
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout())
        layout {
          Button("New conversation", systemImage: "square.and.pencil") { conversationIDs[mac.id] = UUID().uuidString.lowercased() }
          if !textSize.isAccessibilitySize {
            Spacer()
          }
          NavigationLink("Requests") { RequestOutboxView(macID: mac.id) }
        }.font(.subheadline)
        ReadStatusView(state: sync.reads.state(.conversations, macID: mac.id))
        if case let .conversations(value) = sync.reads.state(.conversations, macID: mac.id).data, value.truncated {
          Text("Some conversations are omitted from this bounded view.").font(.caption).foregroundStyle(.secondary)
        }
      }
      Text("Recent messages only. Earlier history stays on \(mac.name).")
        .font(.caption).foregroundStyle(.secondary)
        .multilineTextAlignment(.center).frame(maxWidth: .infinity)
      if store.isPreview {
        ForEach(displayedMessages(mac.id), id: \.scopedID) { message in
          messageText(message.text, isUser: message.role == .user)
        }
      } else if let id = conversationIDs[mac.id] {
        let state = sync.reads.state(.messages(conversationID: id, limit: 50), macID: mac.id)
        if case let .messages(value) = state.data {
          ForEach(value.messages, id: \.id) { message in
            AssistantMessageView(message: message, macID: mac.id, conversationID: id, canNavigate: navigationMessages(mac.id).contains(where: { $0.id == message.id }), sourceGrant: state.sourceGrant, playback: playback, beforePlayback: { voice.cancel() })
          }
          if value.messages.isEmpty {
            Text("No messages in this conversation yet.").foregroundStyle(.secondary)
          }
          if value.truncated {
            Text("Showing a bounded window of up to 50 messages. Earlier messages remain on the Mac.").font(.footnote).foregroundStyle(.secondary)
          }
        } else if !conversations(mac.id).contains(where: { $0.id == id }), pendingMessages(mac.id).isEmpty {
          Text("Start a conversation with this Mac. Your message is sent only when you choose Send.").foregroundStyle(.secondary)
        }
        if conversations(mac.id).contains(where: { $0.id == id }) || !pendingMessages(mac.id).isEmpty {
          AssistantReadStatus(state: state, macID: mac.id, query: .messages(conversationID: id, limit: 50))
        }
      }
      if !store.isPreview {
        ForEach(pendingMessages(mac.id)) { entry in
          VStack(alignment: .trailing, spacing: 5) {
            if case let .assistantMessage(_, text, _) = entry.request.operation {
              messageText(text, isUser: true)
            }
            Text("You · \(entry.statusTitle)").font(.caption).foregroundStyle(.secondary)
          }.frame(maxWidth: .infinity, alignment: .trailing)
        }
      }
      ForEach(store.isPreview ? store.visibleTasks : [], id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
          .buttonStyle(.plain)
      }
      Text(store.isPreview ? "Only recent messages and the latest task results appear here." : "Recent messages and task summaries are requested from this Mac. Full logs remain on the Mac.")
        .font(.footnote)
        .foregroundStyle(.secondary)
    }
  }

  private var readAddresses: [ReadAddress] {
    guard !store.isPreview else { return [] }
    guard let destination else {
      return store.macs.flatMap { [ReadAddress(macID: $0.id, query: .assistantToday), ReadAddress(macID: $0.id, query: .conversations)] }
    }
    if section == "Today" {
      return [ReadAddress(macID: destination.id, query: .assistantToday)]
    }
    var values = [ReadAddress(macID: destination.id, query: .catalog), ReadAddress(macID: destination.id, query: .conversations)]
    if let id = conversationIDs[destination.id], conversations(destination.id).contains(where: { $0.id == id }) || !pendingMessages(destination.id).isEmpty {
      values.append(ReadAddress(macID: destination.id, query: .messages(conversationID: id, limit: 50)))
    }
    return values
  }

  private func prepareConversation() {
    if let attachment, attachment.macID != destination?.id {
      self.attachment = nil
    }
    if let id = destination?.id, conversationIDs[id] == nil {
      conversationIDs[id] = UUID().uuidString.lowercased()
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
    guard let id = conversationIDs[macID], case let .messages(value) = sync.reads.state(.messages(conversationID: id, limit: 50), macID: macID).data else { return [] }
    return value.messages.map {
      AssistantMessage(id: $0.id, macID: macID, role: $0.kind == "USER" ? .user : .assistant, text: $0.text + ($0.truncated ? "\n[Message shortened on iPhone]" : ""))
    }
  }

  private func navigationMessages(_ macID: UUID) -> [ReadMessage] {
    guard let id = conversationIDs[macID], let grant = sync.activeGrant(macID) else { return [] }
    let state = sync.reads.state(.messages(conversationID: id, limit: 50), macID: macID)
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
    let read = sync.reads.state(.messages(conversationID: id, limit: 50), macID: macID)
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
              if await sync.send(.steer(target: target, text: text), macID: mac.id, store: store) != nil {
                finishSend(text, to: mac.id)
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
        .focused($focusedComposer, equals: mac.id)
        .frame(height: textSize.isAccessibilitySize ? 120 : focusedComposer == mac.id || !store.draft(for: mac.id).isEmpty ? 72 : 44)
        .scrollContentBackground(.hidden)
        .accessibilityLabel("Ask ByteQuay")
        .padding(.horizontal, 4)
        .overlay(alignment: .topLeading) {
          if store.draft(for: mac.id).isEmpty {
            Text("Message the Assistant")
              .foregroundStyle(.tertiary).padding(.top, 8).padding(.leading, 8)
              .allowsHitTesting(false).accessibilityHidden(true)
          }
        }
        .accessibilityIdentifier("assistantDraft")
        Button {
          if store.isPreview {
            action = AssistantAction(title: "Voice input", macName: mac.name,
                                     detail: "Voice input transcribes on this iPhone. Only the text you send goes to your Mac; recordings stay off iCloud.")
          } else if voice.isActive {
            voice.finish()
          } else {
            playback.stop()
            let conversationID = conversationIDs[mac.id]
            let navigationID = sync.navigationID
            Task {
              guard store.selectedMacID == mac.id, !store.isPreview, sync.navigationID == navigationID,
                    conversationIDs[mac.id] == conversationID, section == "Conversation" else { return }
              await voice.start { text in
                guard store.selectedMacID == mac.id, !store.isPreview, sync.navigationID == navigationID,
                      conversationIDs[mac.id] == conversationID, section == "Conversation" else { return }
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
              if await sync.send(.assistantMessage(conversationID: id, text: text, context: context), macID: mac.id, store: store) != nil {
                finishSend(text, to: mac.id)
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
    .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 24))
    .overlay { RoundedRectangle(cornerRadius: 24).strokeBorder(.primary.opacity(0.08)) }
    .padding(.horizontal, 12)
    .padding(.vertical, 8)
    .background(.regularMaterial)
  }

  private func messageText(_ text: String, isUser: Bool) -> some View {
    Text(text)
      .textSelection(.enabled)
      .accessibilityHint(isUser ? "Message from you" : "Message from Assistant")
      .padding(isUser ? 12 : 0)
      .background(isUser ? Color.cyan.opacity(0.12) : Color.clear, in: RoundedRectangle(cornerRadius: 18))
      .frame(maxWidth: .infinity, alignment: isUser ? .trailing : .leading)
      .padding(.leading, isUser && !textSize.isAccessibilitySize ? 28 : 0)
  }

  private func finishSend(_ text: String, to macID: UUID) {
    guard store.draft(for: macID) == text else { return }
    store.setDraft("", for: macID)
    guard store.selectedMacID == macID else { return }
    focusedComposer = nil
    if composerDestination?.id == macID {
      composerDestination = nil
    }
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
