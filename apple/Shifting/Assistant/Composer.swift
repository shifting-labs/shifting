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

/// The one message composer, as Home draws it: a pill floating at the bottom, with "+" for more, the message, which a hold turns
/// into talking, and Send once there are words. While a reply or a task runs, an empty field offers Stop instead, and words typed
/// then guide it. It sets its `Shell.editingField` while typing, and talks into `id`.
struct Composer: View {
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  @Environment(\.isShownTab) private var shown
  let id: String
  let prompt: String
  @Binding var draft: String
  /// "+" and what it does, when there is more to offer.
  var more: (label: LocalizedStringKey, action: () -> Void)?
  /// A chat's # and @, on a line of their own under the words with Send, after which the field has the caret. The box then stands on
  /// the page's end instead of floating over it.
  var tools: [(icon: String, label: String, action: () -> Void)] = []
  /// Each change puts the caret in the field, as a tap on Reply does.
  var focus = 0
  /// The Mac whose "@" task commands show above the pill.
  var commands: UUID?
  /// Whose draft it shows, where one field has several, as Home's does for each Mac.
  var owner = ""
  /// In place of Send while the field is empty.
  var stop: (label: LocalizedStringKey, action: () -> Void)?
  var sendLabel: LocalizedStringResource = "Send"
  /// What shares the pill's row at its left, such as Home's areas; typing and talking take the whole row, and so do the areas
  /// while they are unfolded.
  var beside: AnyView?
  /// It ends what it hears as it goes; false for one that only hides while another field is typed in.
  var endsWithField = true
  /// Sends dictated words alone and leaves typed ones as they are; nil puts them in the field, after any typed there.
  var sendDictated: ((String) -> Void)?
  /// The most UTF-16 units its message can have for dictated words to join typed ones.
  var maximumUnits: () -> Int = { .max }
  let send: () -> Void
  @FocusState private var focused: Bool

  /// The longest Assistant message a Mac takes, in Java's `String.length()`, which is UTF-16 units. It must match
  /// `AssistantService.MAXIMUM_TEXT`, which the Mac's `CompanionCommandExecutor` checks before a new chat exists: a message it refuses
  /// there can't be read again once its chat is left. Both sides' tests use the same samples.
  static let maximumMessageUnits = 16 * 1024

  var body: some View {
    let talking = talk.target == id
    let backdrop = Slate.background
    VStack(alignment: .leading, spacing: 8) {
      if !talking, let commands {
        TaskCommandSuggestions(draft: $draft, macID: commands) { focused = true }
      }
      if talk.reviewing == id, !draft.isEmpty {
        DictatedLabel().padding(.leading, 16)
      }
      if tools.isEmpty {
        row(talking: talking).slateBar()
      } else {
        stacked(talking: talking)
      }
    }
    // This far above the screen's edge, as the design draws it, home indicator or not; just above the keyboard while typing.
    .padding(.horizontal, 12).padding(.top, tools.isEmpty ? 16 : 8).padding(.bottom, shell.keyboardVisible ? 8 : 28 - Self.homeIndicator)
    .background(LinearGradient(stops: [.init(color: backdrop, location: tools.isEmpty ? 0.6 : 1), .init(color: backdrop.opacity(0), location: 1)], startPoint: .bottom, endPoint: .top))
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = id
      }
    }
    .onChange(of: focus) { focused = true }
    .onDisappear { shell.shortcutsOpen = false }
    #if DEBUG
      // `--ui-typed <count>`: that many letters, which would take a UI test minutes to type.
      .onAppear {
        if let count = HomeFixture.argument("--ui-typed").flatMap(Int.init), draft.isEmpty {
          draft = String(repeating: "a", count: count)
        }
      }
    #endif
  }

  private func row(talking: Bool) -> some View {
    HStack(alignment: .bottom, spacing: 4) {
      let besideShown = beside != nil && !focused && !talking
      if let beside, besideShown {
        beside
      }
      if !besideShown || !shell.areasOpen {
        HStack(alignment: .bottom, spacing: 4) {
          moreButton
          HStack(alignment: .bottom, spacing: 2) {
            message(talking: talking)
            if !talking {
              ends
            }
          }
          .slateField()
        }
      }
    }
  }

  /// The words on top, then the tools and Send.
  private func stacked(talking: Bool) -> some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    return VStack(alignment: .leading, spacing: 0) {
      message(talking: talking)
      if !talking {
        HStack(spacing: 0) {
          ForEach(tools, id: \.icon) { tool in
            Button {
              tool.action()
              focused = true
            } label: {
              DesignIcon(tool.icon, size: 16).foregroundStyle(Slate.foreground).frame(width: 40, height: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(tool.label)
          }
          Spacer(minLength: 0)
          ends
        }
        .padding(.leading, 2).padding(.top, -8)
      }
    }
    .background { shape.fill(Slate.outlineFill).shadow(color: .black.opacity(0.05), radius: 1, y: 1) }
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  @ViewBuilder private var moreButton: some View {
    if let more {
      Button {
        focused = false
        more.action()
      } label: {
        DesignIcon("plus", size: 20).foregroundStyle(Slate.foreground).frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(more.label)
    }
  }

  /// Send or Stop.
  @ViewBuilder private var ends: some View {
    if let stop, draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      Button(action: stop.action) { DesignIcon("square", size: 16).foregroundStyle(Slate.foreground) }
        .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true)).accessibilityLabel(stop.label)
    } else {
      SendButton(text: draft, label: sendLabel, stays: !tools.isEmpty, action: send)
    }
  }

  /// The message or the talk panel.
  private func message(talking: Bool) -> some View {
    // One container, not a Group: a Group gives each child its own TalkHold, so the panel replacing the field ends the hold.
    ZStack(alignment: .leading) {
      if talking {
        TalkPanel(verb: "Sending", now: "Send").padding(.vertical, 4)
      } else if shown {
        // One line, as the design draws it, typing too; it grows only as the text wraps.
        SendsOnReturn(owner: id + owner, text: $draft, send: send) { text in
          TextField(prompt, text: text, prompt: Text(prompt).foregroundStyle(Slate.mutedForeground), axis: .vertical)
            .lineLimit(1 ... 12)
            .slateText(.muted).foregroundStyle(Slate.foreground)
            .padding(.vertical, 12)
            .focused($focused).submitLabel(.send)
            .accessibilityLabel("Message, or press and hold to talk")
            .measuredOnce()
        }
      } else {
        // An area kept alive behind the one showing must not answer for it, and a text field escapes the area's own
        // hiding, so a hidden area holds one line's room instead.
        Color.clear.frame(height: 44)
      }
    }
    .padding(.leading, 12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .contentShape(Rectangle())
    // As the design has it, holding the message talks; a tap types. While typing, touches are the field's.
    .modifier(TalkHold(target: id, delay: .milliseconds(450), active: !focused && (!talking || talk.isHeld), endsWithField: endsWithField,
                       typed: sendDictated == nil ? $draft : nil, units: maximumUnits, tap: { focused = true }, send: { text in
                         if let sendDictated {
                           sendDictated(text)
                         } else {
                           draft = text
                           send()
                         }
                       }, edit: { text in
                         draft = sendDictated == nil || draft.isEmpty ? text : "\(draft) \(text)"
                         focused = true
                       }))
  }

  /// The bottom inset a composer sits above: the home indicator's, or none on a phone with a Home button. A sheet that reaches
  /// the screen's edge gives it back.
  static var homeIndicator: CGFloat {
    UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first?.safeAreaInsets.bottom ?? 34
  }
}

/// Home's composer: "+" for a new task, the "@" shortcuts or another Mac, and a message that starts a chat with the chosen Mac.
struct HomeComposer: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  @Binding var destination: UUID?
  /// Home's areas, at the pill's left.
  var beside: AnyView?
  /// Its talk target and `Shell.editingField`.
  static let fieldID = "home"

  var body: some View {
    let feed = Feed(store: store, sync: sync)
    let destination = destination
    let mac = destination.map { feed.mac($0) }
    // The draft and Send stay this Mac's, so words said for it can't reach another.
    Composer(id: Self.fieldID, prompt: String(localized: "Ask \(mac?.name ?? "your Mac")"), draft: draft(for: destination),
             more: (label: "New task, attach, choose Mac", action: { more(feed) }), commands: destination, owner: destination?.uuidString ?? "",
             beside: beside, endsWithField: false,
             maximumUnits: { Composer.maximumMessageUnits }) { send(to: destination) }
      .onChange(of: destination) { talk.end(Self.fieldID, gone: true) }
  }

  /// "+": a new task, the "@" shortcuts, or another Mac to send to.
  private func more(_ feed: Feed) {
    var actions = [Overlays.Action(title: String(localized: "New task"), icon: "square-plus") { NewTaskSheet.present(overlays: overlays, feed: feed, store: store) },
                   Overlays.Action(title: String(localized: "Attach an issue or pull request"), icon: "at-sign") { shell.shortcutsOpen = true }]
    if feed.macs.count > 1 {
      actions.append(Overlays.Action(title: String(localized: "Choose Mac"), icon: "laptop", detail: destination.map { feed.mac($0).name }) { pickDestination(feed) })
    }
    overlays.alert(String(localized: "Ask"), actions: actions)
  }

  /// Each Mac keeps its own draft.
  private func draft(for mac: UUID?) -> Binding<String> {
    Binding(get: { mac.map { store.draft(for: $0) } ?? "" }, set: { value in
      if let mac {
        store.setDraft(value, for: mac)
      }
    })
  }

  private func pickDestination(_ feed: Feed) {
    overlays.sheet {
      SendToSheet(macs: feed.macs, selected: destination) { id in
        destination = id
        overlays.dismiss()
      }
    }
  }

  private func send(to mac: UUID?) {
    guard let macID = mac else { return }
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

/// "Send to": each paired Mac with its state, the chosen one checked.
struct SendToSheet: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let macs: [MacBadge]
  let selected: UUID?
  let pick: (UUID) -> Void

  var body: some View {
    let facts = LinkFacts(store: store, sync: sync)
    SheetTitle(text: "Send to")
    SlateCard {
      DividedRows(macs) { mac in
        Button { pick(mac.id) } label: {
          SheetRow {
            DesignIcon(mac.icon, size: 16).foregroundStyle(Slate.foreground).slateTile(32)
            VStack(alignment: .leading, spacing: 0) {
              Text(mac.name).slateText(.ui).foregroundStyle(Slate.foreground)
              ReachLine(reach: .of(mac, store: store, facts: facts), denied: facts.isDenied)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if mac.id == selected {
              DesignIcon("check", size: 16).foregroundStyle(Slate.foreground)
            }
          }
          .frame(minHeight: 60)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(mac.id == selected ? .isSelected : [])
      }
    }
  }
}

/// Above a composer's text after Edit on dictated words: a reminder to check them before sending.
struct DictatedLabel: View {
  static var words: String {
    String(localized: "Dictated · check before sending")
  }

  var body: some View {
    HStack(spacing: 4) {
      DesignIcon("mic", size: 12)
      Text(Self.words)
    }
    .slateCaption()
  }
}
