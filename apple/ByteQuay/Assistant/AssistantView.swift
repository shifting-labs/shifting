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
  private let conversationMacID: UUID?
  @State private var composeMacID: UUID?
  @State private var openedChat: AssistantChatRoute?
  @State private var composerDestination: CompanionMac?
  @FocusState private var focusedComposer: UUID?

  init(attachment: AssistantPRAttachment? = nil) {
    _attachment = State(initialValue: attachment)
    conversationMacID = attachment?.macID
    _conversationIDs = State(initialValue: attachment.map { [$0.macID: UUID().uuidString.lowercased()] } ?? [:])
  }

  private init(macID: UUID, conversationID: String) {
    conversationMacID = macID
    _conversationIDs = State(initialValue: [macID: conversationID])
  }

  private var isConversation: Bool {
    conversationMacID != nil
  }

  private var destination: CompanionMac? {
    store.macs.first { $0.id == (conversationMacID ?? composeMacID) }
  }

  private var visibleMacs: [CompanionMac] {
    store.macs.filter { store.selectedMacID == nil || store.selectedMacID == $0.id }
  }

  var body: some View {
    VStack(spacing: 0) {
      if isConversation {
        CompanionDetailHeader(title: conversationTitle, subtitle: destination?.name, background: AssistantPalette.conversation, backBackground: CompanionStyle.background) {
          conversationMenu
        }
      } else {
        CompanionRootHeader(title: "Assistant") { MacScopePicker() }
      }
      ScrollView {
        if store.macs.isEmpty {
          UnpairedView().padding(.top, 28)
        } else if isConversation {
          if let destination {
            conversation(for: destination).padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 16)
          } else {
            ContentUnavailableView("Mac unavailable", systemImage: "desktopcomputer", description: Text("This conversation stays with its original Mac. Reconnect that Mac to continue."))
          }
        } else {
          VStack(alignment: .leading, spacing: 10) {
            if store.isPreview {
              inbox
            } else {
              AssistantHomeTodayView(macs: visibleMacs)
              chats
            }
          }
          .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 16)
        }
      }
      .scrollDismissesKeyboard(.interactively)
      .modifier(ReadRefresh(addresses: readAddresses))
    }
    .foregroundStyle(CompanionStyle.primaryText)
    .background(isConversation ? AssistantPalette.conversation : CompanionStyle.background)
    .toolbar(.hidden, for: .navigationBar)
    .safeAreaInset(edge: .bottom, spacing: 0) {
      if !store.macs.isEmpty {
        if let destination {
          if textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
              if !isConversation {
                destinationPicker
              }
              Button("Message", systemImage: "square.and.pencil") { composerDestination = destination }
                .frame(maxWidth: .infinity, minHeight: 44)
                .accessibilityLabel("Write a message to \(destination.name)")
                .accessibilityIdentifier("assistantWriteMessage")
            }.padding(12).background(.regularMaterial)
          } else {
            composer(for: destination)
          }
        } else {
          unaddressedComposer
        }
      }
    }
    .modifier(ReadPolling(addresses: readAddresses))
    .onAppear { prepareConversation() }
    .onDisappear { voice.cancel(); playback.stop() }
    .onChange(of: store.selectedMacID) { _, _ in voice.cancel(); playback.stop() }
    .onChange(of: composeMacID) { _, _ in voice.cancel(); playback.stop(); prepareConversation() }
    .onChange(of: sync.navigationID) { _, _ in voice.cancel(); playback.stop(); attachment = nil }
    .onChange(of: conversationIDs) { _, _ in voice.cancel(); playback.stop() }
    .onChange(of: store.isPreview) { _, _ in voice.cancel(); playback.stop() }
    .navigationDestination(item: $openedChat) { route in
      AssistantView(macID: route.macID, conversationID: route.conversationID)
    }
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
            if AssistantUIFixture.launchScenario != nil, !CompanionStyle.isDesignCapture {
              AssistantUIFixtureBadge()
            }
          #endif
          ScrollView { composer(for: mac, locked: true) }
            .scrollDismissesKeyboard(.interactively)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
          HStack {
            if voice.isActive {
              Button("Cancel dictation") { voice.cancel() }
            }
            Spacer()
            composerActions(for: mac)
          }
          .padding(12)
          .background(.regularMaterial)
        }
        .navigationTitle("Message")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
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
    guard let destination, let id = conversationIDs[destination.id],
          let conversation = conversations(destination.id).first(where: { $0.id == id }) else { return String(localized: "Assistant") }
    return conversation.title
  }

  private var inbox: some View {
    VStack(alignment: .leading, spacing: 10) {
      previewTasks("Needs you", status: .needsInput)
      previewTasks("Running", status: .running)
      previewTasks("Results", status: .completed)
    }
  }

  @ViewBuilder
  private func previewTasks(_ title: LocalizedStringKey, status: TaskStatus) -> some View {
    let tasks = store.visibleTasks.filter { $0.status == status }
    if !tasks.isEmpty {
      AssistantSectionHeading(title: title, count: tasks.count)
      ForEach(tasks, id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: {
          AssistantCard(color: status == .needsInput ? AssistantPalette.warning : status == .completed ? CompanionStyle.success : CompanionStyle.accent,
                        symbol: status == .needsInput ? "message-circle-question" : status == .completed ? "circle-check" : "loader-circle",
                        rail: status == .needsInput ? Color(red: 212 / 255, green: 167 / 255, blue: 44 / 255) : nil)
          {
            HStack(alignment: .top, spacing: 10) {
              VStack(alignment: .leading, spacing: 3) {
                Text(task.title).designFont(16).foregroundStyle(CompanionStyle.primaryText)
                  .lineSpacing(2).padding(.vertical, 1).fixedSize(horizontal: false, vertical: true)
                Text(task.latestResult ?? task.currentRequest).designFont(13, relativeTo: .caption)
                  .foregroundStyle(CompanionStyle.secondaryText)
                  .lineLimit(textSize.isAccessibilitySize ? nil : 1).frame(minHeight: 18)
                AssistantOrigin(macID: task.macID).padding(.top, 4)
              }.frame(maxWidth: .infinity, alignment: .leading)
              if !textSize.isAccessibilitySize {
                AssistantRelativeTime(milliseconds: Int64(task.updatedAt.timeIntervalSince1970 * 1000))
              }
            }
            if textSize.isAccessibilitySize {
              AssistantRelativeTime(milliseconds: Int64(task.updatedAt.timeIntervalSince1970 * 1000))
            }
          }
        }
        .buttonStyle(.plain)
      }
    }
  }

  private var chats: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(alignment: .firstTextBaseline) {
        AssistantSectionHeading(title: "Chats")
        Spacer()
        Menu {
          ForEach(visibleMacs) { mac in
            NavigationLink("Today · \(mac.name)") {
              ScrollView { AssistantTodayView(mac: mac).padding(16) }
                .safeAreaInset(edge: .top, spacing: 0) { CompanionDetailHeader(title: "Today", subtitle: mac.name) }
                .toolbar(.hidden, for: .navigationBar)
                .modifier(ReadPolling(addresses: [ReadAddress(macID: mac.id, query: .assistantToday)]))
            }
            NavigationLink("Requests · \(mac.name)") { RequestOutboxView(macID: mac.id) }
          }
        } label: { Image(systemName: "ellipsis").frame(width: 44, height: 26) }
          .accessibilityLabel("Assistant options")
      }
      VStack(spacing: 0) {
        ForEach(visibleMacs) { mac in
          ForEach(conversations(mac.id), id: \.id) { conversation in
            Button { openedChat = AssistantChatRoute(macID: mac.id, conversationID: conversation.id) } label: {
              HStack(alignment: .top, spacing: 12) {
                DesignIcon("message-circle", size: 18)
                  .foregroundStyle(AssistantPalette.teal)
                  .frame(width: 34, height: 34)
                  .background(CompanionStyle.background, in: RoundedRectangle(cornerRadius: 10))
                VStack(alignment: .leading, spacing: 1) {
                  HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(conversation.title).designFont(16, weight: .semibold)
                      .lineLimit(textSize.isAccessibilitySize ? nil : 1)
                      .frame(maxWidth: .infinity, alignment: .leading)
                    if !textSize.isAccessibilitySize {
                      AssistantRelativeTime(milliseconds: conversation.updatedAt, clock: true)
                    }
                  }.frame(minHeight: 22)
                  if let preview = chatPreview(macID: mac.id, conversationID: conversation.id) {
                    Text(preview).designFont(14).lineLimit(textSize.isAccessibilitySize ? nil : 2)
                      .foregroundStyle(CompanionStyle.secondaryText)
                  }
                  AssistantOrigin(macID: mac.id).frame(minHeight: 22).padding(.top, 5)
                  if textSize.isAccessibilitySize {
                    AssistantRelativeTime(milliseconds: conversation.updatedAt, clock: true)
                  }
                }
              }
              .padding(.vertical, 13).padding(.horizontal, 15)
              .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
              .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("assistantChat-\(mac.id)-\(conversation.id)")
            if mac.id != visibleMacs.last?.id || conversation.id != conversations(mac.id).last?.id {
              CompanionStyle.separator.frame(height: 1).padding(.leading, 60)
            }
          }
        }
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border) }
      ForEach(visibleMacs) { mac in
        let state = sync.reads.state(.conversations, macID: mac.id)
        if state.isStale || state.data == nil {
          ReadStatusView(state: state).designFont(13, relativeTo: .caption)
        }
        if case let .conversations(value) = state.data, value.truncated {
          Text("Some conversations are omitted from this bounded view.").designFont(13, relativeTo: .caption)
            .foregroundStyle(CompanionStyle.secondaryText)
        }
      }
    }
  }

  private func chatPreview(macID: UUID, conversationID: String) -> String? {
    guard case let .messages(value) = sync.reads.state(.messages(conversationID: conversationID, limit: 50), macID: macID).data else { return nil }
    return value.messages.last(where: { !$0.text.isEmpty })?.text
  }

  private var conversationMenu: some View {
    Menu {
      if let destination {
        Button("New conversation", systemImage: "square.and.pencil") {
          conversationIDs[destination.id] = UUID().uuidString.lowercased()
          attachment = nil
        }
        Picker("Conversation", selection: Binding(get: { conversationIDs[destination.id] ?? "" }, set: { conversationIDs[destination.id] = $0 })) {
          if let id = conversationIDs[destination.id], !conversations(destination.id).contains(where: { $0.id == id }) {
            Text("New conversation").tag(id)
          }
          ForEach(conversations(destination.id), id: \.id) { Text($0.title).tag($0.id) }
        }.accessibilityIdentifier("assistantConversation")
        NavigationLink("Requests") { RequestOutboxView(macID: destination.id) }
        Text("Last contact \(destination.lastContact.formatted(.relative(presentation: .numeric)))")
      }
    } label: {
      Image(systemName: "ellipsis").frame(width: 44, height: 44)
        .foregroundStyle(CompanionStyle.secondaryText)
    }
    .accessibilityLabel("Conversation options")
    .accessibilityIdentifier("assistantConversationOptions")
  }

  private var destinationPicker: some View {
    Menu {
      ForEach(store.macs) { mac in
        Button(mac.name) {
          composeMacID = mac.id
          if store.isPreview {
            let id = conversationIDs[mac.id] ?? UUID().uuidString.lowercased()
            conversationIDs[mac.id] = id
            openedChat = AssistantChatRoute(macID: mac.id, conversationID: id)
          }
        }
      }
    } label: {
      HStack(spacing: 5) {
        Text("To").foregroundStyle(CompanionStyle.secondaryText)
        DesignIcon(destination == nil ? "circle-help" : "monitor", size: 15)
          .foregroundStyle(destination == nil ? AssistantPalette.warning : AssistantPalette.teal)
        Text(destination?.name ?? String(localized: "Choose a Mac")).fontWeight(.medium)
        DesignIcon("chevron-down", size: 13)
      }
      .designFont(13.5, relativeTo: .caption)
      .padding(.leading, 9).padding(.trailing, 11).frame(minHeight: 30)
      .overlay { Capsule().strokeBorder(CompanionStyle.border) }
      .offset(x: -6)
    }
    .buttonStyle(.plain)
    .accessibilityLabel(destination.map { "Send to \($0.name)" } ?? "Choose a Mac for this message")
    .accessibilityIdentifier("assistantDestination")
  }

  private var unaddressedComposer: some View {
    VStack(alignment: .leading, spacing: 4) {
      destinationPicker
      if !textSize.isAccessibilitySize {
        HStack(spacing: 6) {
          Text("Message the Assistant").designFont(17)
            .foregroundStyle(CompanionStyle.secondaryText).frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("mic", size: 22).frame(width: 40, height: 40)
          DesignIcon("arrow-up", size: 22).frame(width: 40, height: 40)
            .background(CompanionStyle.field, in: Circle())
        }
        .foregroundStyle(CompanionStyle.secondaryText)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Choose a Mac to write a message")
      }
    }
    .padding(.vertical, 9).padding(.leading, 15).padding(.trailing, 9)
    .background(CompanionStyle.surface.opacity(0.92), in: RoundedRectangle(cornerRadius: 26))
    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26))
    .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(CompanionStyle.border) }
    .shadow(color: .black.opacity(0.10), radius: 12, y: 6)
    .padding(.horizontal, 10).padding(.top, 8).padding(.bottom, -2)
  }

  private func conversation(for mac: CompanionMac) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("Recent messages only. Earlier history stays on \(mac.name).")
        .designFont(12.5, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
        .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.horizontal, 20).padding(.vertical, 2)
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
        if conversations(mac.id).contains(where: { $0.id == id }) || !pendingMessages(mac.id).isEmpty, state.isStale || state.data == nil {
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
      ForEach(store.isPreview ? store.tasks.filter { $0.macID == mac.id } : [], id: \.scopedID) { task in
        NavigationLink { TaskDetailView(task: task) } label: { TaskRow(task: task) }
          .buttonStyle(.plain)
      }
    }
  }

  private var readAddresses: [ReadAddress] {
    guard !store.isPreview else { return [] }
    guard isConversation, let destination else {
      return visibleMacs.flatMap { [ReadAddress(macID: $0.id, query: .assistantToday), ReadAddress(macID: $0.id, query: .conversations)] }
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

  private func composer(for mac: CompanionMac, locked: Bool = false) -> some View {
    VStack(alignment: .leading, spacing: 4) {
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
      if isConversation || locked {
        HStack(spacing: 5) {
          DesignIcon("lock", size: 13)
          Text("Sends to \(mac.name)").designFont(13, relativeTo: .caption)
            .accessibilityIdentifier("assistantComposerDestination")
        }.foregroundStyle(CompanionStyle.secondaryText).frame(minHeight: 30)
      } else {
        destinationPicker
      }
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
      HStack(alignment: .bottom, spacing: 6) {
        TextField("Message the Assistant", text: Binding(
          get: { store.draft(for: mac.id) },
          set: { store.setDraft($0, for: mac.id) }
        ), axis: .vertical)
          .designFont(17)
          .lineLimit(1 ... 5)
          .focused($focusedComposer, equals: mac.id)
          .padding(.vertical, 9)
          .frame(minHeight: 40)
          .accessibilityLabel("Ask ByteQuay")
          .accessibilityIdentifier("assistantDraft")
        if !locked {
          composerActions(for: mac)
        }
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
      if store.isPreview {
        Text("Preview draft · Nothing is sent").designFont(12, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
      }
    }
    .padding(.vertical, 9).padding(.leading, 15).padding(.trailing, 9)
    .background(CompanionStyle.surface.opacity(0.92), in: RoundedRectangle(cornerRadius: 26))
    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26))
    .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(CompanionStyle.border) }
    .shadow(color: .black.opacity(0.10), radius: 12, y: 6)
    .padding(.horizontal, 10).padding(.top, 8).padding(.bottom, isConversation || locked ? 8 : -2)
  }

  private func composerActions(for mac: CompanionMac) -> some View {
    HStack(spacing: 6) {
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
            guard destination?.id == mac.id, !store.isPreview, sync.navigationID == navigationID,
                  conversationIDs[mac.id] == conversationID else { return }
            await voice.start { text in
              guard destination?.id == mac.id, !store.isPreview, sync.navigationID == navigationID,
                    conversationIDs[mac.id] == conversationID else { return }
              let existing = store.draft(for: mac.id)
              store.setDraft(existing.isEmpty ? text : existing + "\n" + text, for: mac.id)
            }
          }
        }
      } label: {
        Group {
          if voice.isActive {
            Image(systemName: "stop.circle.fill").font(.system(size: 22))
          } else {
            DesignIcon("mic", size: 22)
          }
        }
        .foregroundStyle(CompanionStyle.secondaryText)
        .frame(width: 40, height: 40).contentShape(Rectangle().inset(by: -2))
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
        DesignIcon("arrow-up", size: 22)
          .foregroundStyle(canSend(to: mac) ? .white : CompanionStyle.secondaryText)
          .frame(width: 40, height: 40)
          .background(canSend(to: mac) ? CompanionStyle.success : CompanionStyle.field, in: Circle())
          .contentShape(Rectangle().inset(by: -2))
      }
      .disabled(!canSend(to: mac))
      .accessibilityLabel(store.isPreview ? "Preview sending message" : "Send message")
    }
  }

  private func canSend(to mac: CompanionMac) -> Bool {
    !sending && (attachment == nil || attachedContext(mac.id) != nil)
      && (store.isPreview || sync.activeGrant(mac.id) != nil)
      && store.draft(for: mac.id).utf8.count <= 32 * 1024
      && store.draft(for: mac.id).utf16.count <= 16 * 1024
      && !store.draft(for: mac.id).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
  }

  private func messageText(_ text: String, isUser: Bool) -> some View {
    Text(text)
      .designFont(16).textSelection(.enabled)
      .accessibilityHint(isUser ? "Message from you" : "Message from Assistant")
      .padding(.horizontal, isUser ? 14 : 0).padding(.vertical, isUser ? 10 : 0)
      .background(isUser ? AssistantPalette.bubble : Color.clear, in: UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6, topTrailingRadius: 20))
      .frame(maxWidth: .infinity, alignment: isUser ? .trailing : .leading)
      .padding(.leading, isUser && !textSize.isAccessibilitySize ? 28 : 0)
  }

  private func finishSend(_ text: String, to macID: UUID) {
    guard store.draft(for: macID) == text else { return }
    store.setDraft("", for: macID)
    guard destination?.id == macID else { return }
    focusedComposer = nil
    if !isConversation, let conversationID = conversationIDs[macID] {
      openedChat = AssistantChatRoute(macID: macID, conversationID: conversationID)
    }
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

private struct AssistantChatRoute: Hashable {
  let macID: UUID
  let conversationID: String
}
