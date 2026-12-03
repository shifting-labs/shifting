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
  @Environment(\.slate) private var slate
  let id: String
  let prompt: String
  @Binding var draft: String
  /// "+" and what it does, when there is more to offer.
  var more: (label: LocalizedStringKey, action: () -> Void)?
  /// The Mac whose "@" task commands show above the pill.
  var commands: UUID?
  /// In place of Send while the field is empty.
  var stop: (label: LocalizedStringKey, action: () -> Void)?
  var sendLabel: LocalizedStringResource = "Send"
  /// The page behind it, which its gradient fades into.
  var backdrop = SH.page
  /// What shares the pill's row at its left, such as Home's areas; typing and talking take the whole row, and so do the areas
  /// while they are unfolded.
  var beside: AnyView?
  /// Sends dictated words alone, where other words may be typed meanwhile; nil puts them in the field, in place of what's there.
  var sendDictated: ((String) -> Void)?
  let send: () -> Void
  @FocusState private var focused: Bool

  var body: some View {
    let talking = talk.target == id
    let backdrop = slate ? Slate.background : backdrop
    VStack(alignment: .leading, spacing: 8) {
      if !talking, let commands {
        TaskCommandSuggestions(draft: $draft, macID: commands) { focused = true }
      }
      if talk.reviewing == id, !draft.isEmpty {
        DictatedLabel().padding(.leading, 16)
      }
      if slate {
        row(talking: talking).slateBar()
      } else {
        row(talking: talking)
      }
    }
    // This far above the screen's edge, as the design draws it, home indicator or not; just above the keyboard while typing.
    .padding(.horizontal, 12).padding(.top, slate ? 16 : 14).padding(.bottom, shell.keyboardVisible ? 8 : (slate ? 28 : 30) - Self.homeIndicator)
    .background(LinearGradient(stops: [.init(color: backdrop, location: 0.6), .init(color: backdrop.opacity(0), location: 1)], startPoint: .bottom, endPoint: .top))
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = id
      }
    }
    .onDisappear { shell.shortcutsOpen = false }
  }

  private func row(talking: Bool) -> some View {
    HStack(alignment: .bottom, spacing: slate ? 4 : 8) {
      let besideShown = beside != nil && !focused && !talking
      if let beside, besideShown {
        beside
      }
      if !besideShown || !shell.areasOpen {
        if slate {
          HStack(alignment: .bottom, spacing: 4) {
            moreButton
            message(talking: talking).slateField()
          }
        } else {
          pill(talking: talking)
        }
      }
    }
  }

  @ViewBuilder private var moreButton: some View {
    if let more {
      Button {
        focused = false
        more.action()
      } label: {
        DesignIcon("plus", size: slate ? 20 : 22).foregroundStyle(slate ? Slate.foreground : SH.fg).frame(width: 44, height: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(more.label)
    }
  }

  /// The pill: "+", then the message.
  private func pill(talking: Bool) -> some View {
    HStack(alignment: .bottom, spacing: 2) {
      moreButton
      message(talking: talking).padding(.leading, more == nil ? 14 : 0)
    }
    .padding(.leading, 5).padding(.trailing, 19).padding(.vertical, 5)
    .frame(minHeight: 54)
    .background(SH.surface, in: RoundedRectangle(cornerRadius: 27))
    .overlay { RoundedRectangle(cornerRadius: 27).strokeBorder(SH.line, lineWidth: 1) }
    .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
  }

  /// The message or the talk panel, and Send or Stop.
  private func message(talking: Bool) -> some View {
    HStack(alignment: .bottom, spacing: 2) {
      Group {
        if talking {
          TalkPanel(verb: "Sending", now: "Send").padding(.vertical, 4)
        } else if shown {
          // One line, as the design draws it, typing too; it grows only as the text wraps.
          TextField(prompt, text: $draft.sendingOnReturn(send), prompt: Text(prompt).foregroundStyle(slate ? Slate.mutedForeground : SH.fg3), axis: .vertical)
            .lineLimit(1 ... 12)
            .slateText(.muted, if: slate, else: 17, 22).foregroundStyle(slate ? Slate.foreground : SH.fg)
            .padding(.vertical, slate ? 12 : 11)
            .focused($focused).submitLabel(.send)
            .accessibilityLabel("Message, or press and hold to talk")
            .measuredOnce()
        } else {
          // An area kept alive behind the one showing must not answer for it, and a text field escapes the area's own
          // hiding, so a hidden area holds one line's room instead.
          Color.clear.frame(height: 44)
        }
      }
      .padding(.leading, slate ? 12 : 0)
      .frame(maxWidth: .infinity, alignment: .leading)
      .contentShape(Rectangle())
      // As the design has it, holding the message talks; a tap types. While typing, touches are the field's.
      .modifier(TalkHold(target: id, delay: .milliseconds(450), active: !focused && (!talking || talk.isHeld),
                         tap: { focused = true }, send: { text in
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
      if !talking {
        if let stop, draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          if slate {
            Button(action: stop.action) { DesignIcon("square", size: 16).foregroundStyle(Slate.foreground) }
              .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true)).accessibilityLabel(stop.label)
          } else {
            Button(action: stop.action) {
              RoundedRectangle(cornerRadius: 3).fill(SH.inverse).frame(width: 12, height: 12)
                .frame(width: 44, height: 44).background(SH.fg, in: Circle())
            }
            .buttonStyle(.plain).accessibilityLabel(stop.label)
          }
        } else {
          SendButton(text: draft, label: sendLabel, action: send)
        }
      }
    }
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
    let mac = destination.map { feed.mac($0) }
    Composer(id: Self.fieldID, prompt: String(localized: "Ask \(mac?.name ?? "your Mac")"), draft: draft,
             more: (label: "New task, attach, choose Mac", action: { more(feed) }), commands: destination, beside: beside, send: send)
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
  private var draft: Binding<String> {
    Binding(get: { destination.map { store.draft(for: $0) } ?? "" }, set: {
      value in if let destination {
        store.setDraft(value, for: destination)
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
  var body: some View {
    HStack(spacing: 4) {
      DesignIcon("mic", size: 12)
      Text("Dictated · check before sending")
    }
    .slateCaption()
  }
}
