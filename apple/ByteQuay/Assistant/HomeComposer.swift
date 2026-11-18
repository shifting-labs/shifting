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

/// The home composer, floating above the tab bar: the "@" task commands, the message, the destination Mac, and the full-width
/// hold-to-talk bar. The keyboard's send key starts a chat.
struct HomeComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  @Binding var destination: UUID?
  @FocusState private var focused: Bool
  /// Its `Shell.editingField` while typing in it.
  static let fieldID = "home-composer"

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let mac = destination.map { feed.mac($0) }
    VStack(alignment: .leading, spacing: 8) {
      if talk.target != "home", let macID = destination {
        TaskCommandSuggestions(draft: draft, macID: macID) { focused = true }
      }
      card(feed: feed, mac: mac)
    }
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = Self.fieldID
      }
    }
    .onDisappear { shell.shortcutsOpen = false }
  }

  private func card(feed: Feed, mac: MacBadge?) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      VStack(alignment: .leading, spacing: 0) {
        if talk.target == "home" {
          TalkPanel(verb: "Sending", now: "Send").padding(.vertical, 6).padding(.trailing, 6)
        } else {
          if talk.reviewing == "home", !draft.wrappedValue.isEmpty {
            DictatedLabel().padding(.top, 6)
          }
          TextField("Message the Assistant", text: draft.sendingOnReturn(send), axis: .vertical)
            .composerLines()
            .bqFont(17, 22).foregroundStyle(BQ.fg)
            .padding(.trailing, 6).padding(.top, 8).padding(.bottom, 4)
            .focused($focused).submitLabel(.send)
            .accessibilityLabel("Message the Assistant")
        }
      }
      .contentShape(Rectangle())
      // As the design has it, holding the message talks; a tap types. While typing, touches are the field's.
      .modifier(TalkHold(target: "home", delay: .milliseconds(450), active: destination != nil && !focused && (talk.target != "home" || talk.isRecording),
                         tap: { focused = true }, send: { text in
                           guard let macID = destination else { return }
                           store.setDraft(text, for: macID)
                           send()
                         }, edit: { text in
                           guard let macID = destination else { return }
                           store.setDraft(text, for: macID)
                           focused = true
                         }))
      HStack(spacing: 6) {
        if let mac {
          MacPill(mac: mac) { pickDestination(feed) }
        }
        if destination != nil {
          ShortcutsButton()
        }
        if let macID = destination {
          HoldToTalkButton(target: "home") { text in
            store.setDraft(text, for: macID)
            send()
          } edit: { text in
            store.setDraft(text, for: macID)
            focused = true
          }
          SendButton(text: draft.wrappedValue, action: send)
        }
      }
      .frame(minHeight: 44)
    }
    .padding(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 6))
    .background(BQ.surface, in: RoundedRectangle(cornerRadius: 26))
    .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(BQ.line, lineWidth: 1) }
    .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
  }

  private var draft: Binding<String> {
    Binding(get: { destination.map { store.draft(for: $0) } ?? "" }, set: {
      value in if let destination {
        store.setDraft(value, for: destination)
      }
    })
  }

  private func pickDestination(_ feed: Feed) {
    focused = false
    overlays.sheet {
      SendToSheet(macs: feed.macs, selected: destination) { id in
        destination = id
        overlays.dismiss()
      }
    }
  }

  private func send() {
    guard let macID = destination else { return }
    let text = store.draft(for: macID).trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty, text.utf8.count <= RemoteRequest.maximumTextBytes else { return }
    let conversation = UUID().uuidString.lowercased()
    // The words leave the field as they are sent, so a second Return or tap can't send them again as another conversation;
    // they come back if sending fails.
    store.setDraft("", for: macID)
    Task {
      if await CardSender(store: store, sync: sync, overlays: overlays).send(.assistantMessage(conversationID: conversation, text: text, context: AssistantContext()), to: macID) {
        talk.reviewing = nil
        shell.assistantPath.append(ChatRoute(macID: macID, conversationID: conversation))
      } else if store.draft(for: macID).isEmpty {
        store.setDraft(text, for: macID)
      }
    }
  }
}

/// The destination Mac: its glyph, name and a chevron that opens "Send to".
struct MacPill: View {
  let mac: MacBadge
  var locked = false
  let action: () -> Void

  var body: some View {
    if locked {
      HStack(spacing: 5) {
        DesignIcon(mac.icon, size: 15).foregroundStyle(mac.color)
        Text(mac.name).lineLimit(1)
      }
      .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      .accessibilityElement(children: .ignore).accessibilityLabel("Goes to \(mac.name)")
    } else {
      pill
    }
  }

  private var pill: some View {
    Button(action: action) {
      HStack(spacing: 5) {
        DesignIcon(mac.icon, size: 15).foregroundStyle(mac.color)
        Text(mac.name).lineLimit(1)
        DesignIcon("chevron-down", size: 13)
      }
      .bqFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
      .padding(.leading, 8).padding(.trailing, 10)
      .frame(minHeight: 34)
      .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .padding(.leading, -6)
    .accessibilityLabel("Send to \(mac.name)")
  }
}

/// "Send to": each paired Mac with its state, the chosen one checked.
struct SendToSheet: View {
  let macs: [MacBadge]
  let selected: UUID?
  let pick: (UUID) -> Void

  var body: some View {
    SheetTitle(text: "Send to")
    VStack(spacing: 8) {
      ForEach(macs) { mac in
        Button { pick(mac.id) } label: {
          HStack(spacing: 12) {
            DesignIcon(mac.icon, size: 22).foregroundStyle(mac.color)
              .frame(width: 40, height: 40).background(BQ.raised, in: RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 0) {
              Text(mac.name).bqFont(17, 22, weight: .semibold).foregroundStyle(BQ.fg)
              HStack(spacing: 6) {
                Circle().fill(mac.dot).frame(width: 7, height: 7)
                Text(mac.label())
              }
              .bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(mac.needsUpdate ? BQ.warn : BQ.fg2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if mac.id == selected {
              DesignIcon("check", size: 20).foregroundStyle(BQ.brandText)
            }
          }
          .padding(.horizontal, 14).padding(.vertical, 10)
          .frame(minHeight: 60)
          .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(BQ.line, lineWidth: 1) }
          .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(mac.id == selected ? .isSelected : [])
      }
    }
  }
}

/// Above a composer's text after Edit on dictated words: a reminder to check them before sending.
struct DictatedLabel: View {
  var body: some View {
    HStack(spacing: 6) {
      DesignIcon("mic", size: 13)
      Text("Dictated · check before sending")
    }
    .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
  }
}
