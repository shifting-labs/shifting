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

extension Chats {
  /// Asks for something new and waits until it's here. The server gives no answer to what it won't make, so this long without it
  /// means no.
  func make<Made>(_ action: ChatAction, within wait: Duration = .seconds(8), _ find: () -> Made?) async -> Made? {
    guard act(action) else { return nil }
    let end = ContinuousClock.now + wait
    while ContinuousClock.now < end {
      if let made = find() {
        return made
      }
      try? await Task.sleep(for: .milliseconds(100))
    }
    say(String(localized: "The server didn’t make it. You can start 30 chats, groups and topics a day."))
    return nil
  }
}

/// One line to type, in a field's box.
struct ChatField: View {
  let prompt: String
  @Binding var text: String
  /// A username or an address, which the keyboard shouldn't correct.
  var plain = false
  var icon: String?
  var submit: () -> Void = {}
  @FocusState private var focused: Bool

  var body: some View {
    HStack(spacing: 8) {
      if let icon {
        DesignIcon(icon, size: 16).foregroundStyle(Slate.mutedForeground)
      }
      TextField(prompt, text: $text, prompt: Text(prompt).foregroundStyle(Slate.mutedForeground))
        .slateText(.muted).foregroundStyle(Slate.foreground).submitLabel(.done)
        .textInputAutocapitalization(plain ? .never : nil).autocorrectionDisabled(plain)
        .focused($focused).onSubmit(submit)
        .accessibilityLabel(prompt)
    }
    .padding(.horizontal, 12).slateField()
    .onOpen { focused = true }
  }
}

/// A sheet's title between Cancel and its one action.
private struct ChatSheetHead: View {
  @Environment(Overlays.self) private var overlays
  let title: String
  let confirm: String
  var busy = false
  /// Nil until there's enough to do it.
  let perform: (() -> Void)?

  var body: some View {
    SheetHead(title: title, centered: true) {
      Button("Cancel") { overlays.dismiss() }.buttonStyle(SlateButtonStyle(kind: .ghost)).fixedSize()
    } trailing: {
      Button { perform?() } label: {
        if busy {
          Spinner(size: 16, color: Slate.primaryForeground)
        } else {
          Text(confirm)
        }
      }
      .buttonStyle(SlateButtonStyle()).disabled(perform == nil || busy).fixedSize().accessibilityLabel(confirm)
    }
  }
}

/// A group's or topic's new name.
struct ChatNameSheet: View {
  @Environment(Overlays.self) private var overlays
  let title: String
  let confirm: String
  @State var name: String
  let done: (String) -> Void

  var body: some View {
    let words = ChatText.cleaned(name)
    let fits = !words.isEmpty && words.utf16.count <= ChatLimits.name
    ChatSheetHead(title: title, confirm: confirm, perform: fits ? { finish(words) } : nil)
    ChatField(prompt: String(localized: "Name"), text: $name) {
      if fits {
        finish(words)
      }
    }
  }

  private func finish(_ words: String) {
    overlays.dismiss()
    done(words)
  }
}

/// Your friends, to pick any of; those in `without` are there already.
private struct FriendPicker: View {
  @Environment(Chats.self) private var chats
  @Binding var picked: Set<Int64>
  let most: Int
  var without: [GitHubUser] = []
  @State private var typed = ""

  var body: some View {
    let friends = (chats.state.people?.friends ?? []).map(\.github)
    let left = friends.filter { friend in !without.contains { $0.id == friend.id } }
    let name = typed.trimmingCharacters(in: .whitespaces)
    let shown = left.filter { name.isEmpty || $0.login.localizedCaseInsensitiveContains(name) }
    if left.count > 8 {
      SlateSearchField(text: $typed, label: "Find a friend", prompt: String(localized: "Find a friend"))
    }
    if shown.isEmpty {
      Text(friends.isEmpty ? "You have no friends here yet. You can also let people in with a link." : left.isEmpty ? "All your friends are in it." : "No friend has this name.")
        .slateText(.muted).foregroundStyle(Slate.mutedForeground)
    } else {
      SlateCard {
        DividedRows(shown) { friend in
          let on = picked.contains(friend.id)
          Button {
            if on {
              picked.remove(friend.id)
            } else {
              picked.insert(friend.id)
            }
          } label: {
            HStack(spacing: 12) {
              Avatar(repository: "", login: friend.login, size: 24)
              Text(friend.login).slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
              if on {
                DesignIcon("check", size: 16)
              }
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 48).contentShape(Rectangle())
          }
          .buttonStyle(.plain).disabled(!on && picked.count >= most).accessibilityAddTraits(on ? .isSelected : [])
        }
      }
    }
  }
}

/// A group of friends, whose first admin is whoever makes it.
struct NewGroupSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @State private var name = ""
  @State private var picked: Set<Int64> = []
  @State private var busy = false

  var body: some View {
    let words = ChatText.cleaned(name)
    ChatSheetHead(title: String(localized: "New group"), confirm: String(localized: "Make"), busy: busy, perform: words.isEmpty || words.utf16.count > ChatLimits.name ? nil : { make(words) })
    ChatField(prompt: String(localized: "Group name"), text: $name)
    if chats.state.people?.friends.isEmpty == false {
      Text("Friends to add").slateText(.caption).foregroundStyle(Slate.mutedForeground).accessibilityAddTraits(.isHeader)
    }
    FriendPicker(picked: $picked, most: ChatLimits.people - 1)
  }

  private func make(_ words: String) {
    busy = true
    Task {
      let id = UUID()
      if let general = await chats.make(.newGroup(id, name: words, people: Array(picked)), { chats.state.groups[id].flatMap { chats.state.conversations[$0.general]?.id } }) {
        overlays.dismiss()
        shell.open(chat: .chat(general))
      }
      busy = false
    }
  }
}

struct AddPeopleSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  let group: ChatGroup
  @State private var picked: Set<Int64> = []

  var body: some View {
    ChatSheetHead(title: String(localized: "Add people"), confirm: picked.isEmpty ? String(localized: "Add") : String(localized: "Add \(picked.count)"), perform: picked.isEmpty ? nil : {
      if chats.act(.addPeople(group.id, Array(picked))) {
        overlays.dismiss()
      }
    })
    FriendPicker(picked: $picked, most: ChatLimits.people - group.people.count, without: group.people.map(\.github))
    Text("You can add your friends. They can read what was written before.").slateCaption()
  }
}

/// A topic about a pull request or an issue, picked or pasted, or about any subject.
struct NewTopicSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(Overlays.self) private var overlays
  let group: ChatGroup
  /// Shows the topic, new or known.
  let open: (UUID) -> Void
  @State private var typed = ""
  @State private var busy = false

  var body: some View {
    let pasted = ChatLink.links(in: typed).lazy.compactMap { link -> ChatItem? in
      switch link.kind {
      case let .item(item), let .comment(item, _): item
      case .page: nil
      }
    }.first
    let words = ChatText.cleaned(pasted.map { "\($0.repository)#\($0.number)" } ?? typed)
    let wanted = typed.trimmingCharacters(in: .whitespaces)
    let items = pasted.map { item in ChatPick.matching(String(item.number), store: store).filter { $0.name.lowercased() == item.key } }
      ?? Array(ChatPick.matching(wanted.hasPrefix("#") ? String(wanted.dropFirst()) : wanted, store: store).prefix(5))
    ChatSheetHead(title: String(localized: "New topic"), confirm: String(localized: "Start"), busy: busy, perform: words.isEmpty || words.utf16.count > ChatLimits.name ? nil : { start(words) })
    ChatField(prompt: String(localized: "A pull request, an issue or a subject"), text: $typed)
    if items.isEmpty {
      Text(wanted.isEmpty ? "Pull requests and issues you can pick show here." : pasted == nil ? "Start makes a topic with these words." : "Start makes a topic about \(words).").slateCaption()
    } else {
      SlateCard {
        DividedRows(items) { item in
          Button { start(ChatText.cleaned(String("\(item.name) \(item.title)".prefix(ChatLimits.name)))) } label: {
            HStack(spacing: 12) {
              item.icon
              VStack(alignment: .leading, spacing: 0) {
                Text(item.title).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(1)
                Text(item.name).slateCaption().lineLimit(1)
              }
              .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
          }
          .buttonStyle(.plain).disabled(busy)
        }
      }
    }
  }

  /// The topic a name already has here: the same words, or one about the same pull request or issue.
  private func known(_ name: String) -> UUID? {
    let about = ChatLink.topic(name)?.item.key
    return chats.state.topics(of: group).first { topic in
      let other = topic.topic?.name ?? ""
      return other.lowercased() == name.lowercased() || about != nil && ChatLink.topic(other)?.item.key == about
    }?.id
  }

  private func start(_ name: String) {
    if let known = known(name) {
      overlays.dismiss()
      open(known)
      return
    }
    busy = true
    Task {
      let id = UUID()
      // The server gives back one that has the name already.
      if let made = await chats.make(.newTopic(id, group: group.id, name: name), { chats.state.conversations[id]?.id ?? known(name) }) {
        overlays.dismiss()
        open(made)
      }
      busy = false
    }
  }
}

/// Whom to write to: your friends, a new group, or a group someone sent a link to.
struct NewChatSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  @State private var typed = ""
  @State private var joining = false

  var body: some View {
    if joining {
      let code = ChatText.joinCode(typed)
      ChatSheetHead(title: String(localized: "Join a group"), confirm: String(localized: "Look"), perform: code.map { code in { open(.join(code: code)) } })
      ChatField(prompt: String(localized: "Paste the link you got"), text: $typed, plain: true)
      if code == nil, !typed.trimmingCharacters(in: .whitespaces).isEmpty {
        Text(verbatim: String(localized: "A group’s link starts with shifting://group/")).slateText(.muted).foregroundStyle(Slate.destructive)
      }
    } else {
      let name = typed.trimmingCharacters(in: .whitespaces)
      let friends = (chats.state.people?.friends ?? []).filter { name.isEmpty || $0.github.login.localizedCaseInsensitiveContains(name) }
      SheetTitle(text: String(localized: "New chat"))
      if chats.state.people?.friends.count ?? 0 > 6 {
        SlateSearchField(text: $typed, label: "Search friends", prompt: String(localized: "Who do you want to message?"))
      }
      SlateCard {
        row("users", String(localized: "New group")) { overlays.sheet { NewGroupSheet() } }
        SlateDivider()
        row("link", String(localized: "Join a group with a link")) {
          typed = ""
          joining = true
        }
        SlateDivider()
        row("user-plus", String(localized: "Add a friend")) { open(.add) }
        ForEach(friends, id: \.github.id) { friend in
          SlateDivider()
          Button { open(.person(friend.github.id)) } label: {
            HStack(spacing: 12) {
              Avatar(repository: "", login: friend.github.login, size: 32)
              VStack(alignment: .leading, spacing: 0) {
                Text(friend.github.login).slateText(.ui).foregroundStyle(Slate.foreground)
                Text(ChatText.inCommon(friend.shared)).slateCaption()
              }
              .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
        }
      }
    }
  }

  private func row(_ icon: String, _ title: String, _ perform: @escaping () -> Void) -> some View {
    Button(action: perform) { ListRow(icon: icon, tile: true) { Text(title) } }.buttonStyle(.plain)
  }

  private func open(_ route: ChatsRoute) {
    overlays.dismiss()
    shell.open(chat: route)
  }
}
