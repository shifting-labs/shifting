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

/// Settings › Chat: your server, who can reach you there, and what notifies you. All but turning it off holds on every device.
struct ChatSettingsPage: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays

  var body: some View {
    let state = chats.state
    let off = state.link != .connected && !chats.isSample
    ChatsPage(title: String(localized: "Chat"), large: true, back: String(localized: "Settings")) {
      if chats.isOn {
        if let login = chats.me?.login {
          GroupedSection {
            GroupedRow(title: login, subtitle: String(localized: "Your GitHub username")) { Avatar(repository: "", login: login, size: 32) }
          }
        }
        GroupedSection(header: String(localized: "Server"),
                       footer: String(localized: "Only members of this server can reach you. It keeps your messages, so a new device shows them all, and whoever runs it can read them."))
        {
          GroupedRow(title: chats.host ?? String(localized: "No server"), value: reach(state.link))
        }
        if let people = state.people {
          Group {
            privacy(people)
            notifications(people)
          }
          .disabled(off)
          GroupedSection(header: String(localized: "Rules")) {
            GroupedRow(title: String(localized: "No insults, threats, hate, sexual content or spam. Admins can suspend your account."))
            if let mail = people.contact.flatMap({ URL(string: "mailto:\($0)") }) {
              Button { UIApplication.shared.open(mail) } label: { GroupedRow(title: String(localized: "Email the admins"), chevron: true) }.buttonStyle(.plain)
            }
          }
        }
        GroupedSection(footer: String(localized: "Your Mac and other devices keep theirs.")) {
          Button { chats.turnOff() } label: { GroupedRow(title: String(localized: "Turn off chat on this iPhone")) }.buttonStyle(.plain).disabled(chats.isSample)
        }
      } else {
        SlateEmpty(icon: "messages-square", title: String(localized: "Chat is off")) {
          Text("Message the people you work with on GitHub.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
          Button("Turn on chat") {
            shell.chatsPath = .init()
            shell.area = .chats
          }
          .buttonStyle(SlateButtonStyle())
        }
      }
    }
  }

  private func reach(_ link: ChatState.Link) -> String {
    switch link {
    case .connected: String(localized: "Connected")
    case .unsupported: String(localized: "Has no chat")
    case .suspended: String(localized: "Suspended")
    default: chats.host == nil ? String(localized: "Not joined yet") : String(localized: "Connecting…")
    }
  }

  private func privacy(_ people: ChatPeople) -> some View {
    GroupedSection(header: String(localized: "Privacy")) {
      ChatChoiceRow(title: String(localized: "Who can message you"), value: people.privacy.messages.short, options: ChatWho.allCases.map { who in
        (who.label, who.detail, people.privacy.messages == who, { change { $0.privacy.messages = who } })
      })
      ChatChoiceRow(title: String(localized: "Friend requests from"), value: asker(people.privacy.requests), options: [ChatWho.shared, .anyone].map { who in
        (asker(who), nil, people.privacy.requests == who, { change { $0.privacy.requests = who } })
      })
      toggle(String(localized: "Find me by GitHub username"), people.privacy.findable) { on in change { $0.privacy.findable = on } }
      toggle(String(localized: "Show when you’ve read a message"), people.privacy.receipts) { on in change { $0.privacy.receipts = on } }
      if let cover = people.privacy.cover {
        toggle(String(localized: "Cover offensive messages"), note: String(localized: "From people who aren’t friends"), cover) { on in change { $0.privacy.cover = on } }
      }
      if !people.blocked.isEmpty {
        Button { overlays.sheet { ChatBlockedSheet() } } label: { GroupedRow(title: String(localized: "Blocked"), value: "\(people.blocked.count)", chevron: true) }.buttonStyle(.plain)
      }
    }
  }

  private func notifications(_ people: ChatPeople) -> some View {
    GroupedSection(header: String(localized: "Notifications")) {
      toggle(String(localized: "Direct messages"), people.notifications.direct) { on in change { $0.notifications.direct = on } }
      toggle(String(localized: "Mentions and replies in groups"), note: String(localized: "They reach you in muted groups too."), people.notifications.mentions) { on in change { $0.notifications.mentions = on } }
      toggle(String(localized: "Every message in groups"), people.notifications.groups) { on in change { $0.notifications.groups = on } }
      toggle(String(localized: "Show message text"), people.notifications.showText) { on in change { $0.notifications.showText = on } }
    }
  }

  private func asker(_ who: ChatWho) -> String {
    who == .anyone ? String(localized: "Anyone on this server") : String(localized: "People who share a repository")
  }

  private func toggle(_ title: String, note subtitle: String? = nil, _ on: Bool, _ set: @escaping (Bool) -> Void) -> some View {
    Toggle(isOn: Binding(get: { on }, set: set)) {
      VStack(alignment: .leading, spacing: 0) {
        Text(title).slateText(.ui).foregroundStyle(Slate.foreground)
        if let subtitle {
          Text(subtitle).slateCaption()
        }
      }
    }
    .toggleStyle(SlateToggleStyle()).padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).rowSeparator()
  }

  private func change(_ change: (inout ChatPeople) -> Void) {
    guard var people = chats.state.people else { return }
    change(&people)
    chats.act(.settings(people.privacy, people.notifications))
  }
}

/// Who can't reach you, each with a way back.
private struct ChatBlockedSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays

  var body: some View {
    let blocked = chats.state.people?.blocked ?? []
    SheetTitle(text: String(localized: "Blocked"))
    GroupedSection {
      ForEach(blocked, id: \.github.id) { person in
        GroupedRow(title: person.github.login) {
          Avatar(repository: "", login: person.github.login, size: 32)
        } trailing: {
          Button("Unblock") { chats.act(.unblock(person.github.id)) }.buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
        }
      }
    }
    .onChange(of: blocked.isEmpty) { overlays.dismiss() }
  }
}

private extension ChatWho {
  /// On a row beside its question.
  var short: String {
    self == .shared ? String(localized: "Friends + shared repos") : label
  }
}
