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

/// A group: the strip of its topics, and the one picked under it.
struct GroupChat: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  @Environment(Overlays.self) private var overlays
  let group: ChatGroup
  /// The topic it opened at.
  let first: UUID
  @State private var picked: UUID?

  var body: some View {
    let topics = chats.state.topics(of: group)
    let topic = topics.first { $0.id == picked ?? first } ?? topics.first
    let name = topic?.topic?.name ?? ""
    let short = topic?.id == group.general ? group.name : ChatLink.topic(name)?.short ?? name
    ChatTalk(conversation: topic, people: group.people.map(\.github), admin: group.isAdmin(topic?.me), empty: topic?.id == group.general ? String(localized: "No messages yet.")
      : String(localized: "No messages about this yet."), prompt: String(localized: "Message \(short)"), deleting: String(localized: "It goes for everyone in the group."))
    {
      VStack(spacing: 0) {
        SlateHeader(title: group.name, subtitle: ChatText.people(group.people.count) + (group.muted ? String(localized: " · Muted") : "")) { SlateBackButton() } trailing: {
          SlateIconButton(icon: "users", label: String(localized: "Group details")) { shell.push(ChatsRoute.group(group.id)) }
        }
        strip(topics, on: topic?.id)
      }
    } instead: {}
      .id(topic?.id)
  }

  private func strip(_ topics: [ChatConversation], on: UUID?) -> some View {
    ScrollViewReader { scroller in
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 4) {
          ForEach(topics) { topic in
            Button { picked = topic.id } label: { TopicTab(topic: topic, on: topic.id == on) }
              .buttonStyle(.plain).accessibilityAddTraits(topic.id == on ? .isSelected : [])
          }
          SlateIconButton(icon: "plus", size: 16, label: String(localized: "New topic")) {
            overlays.sheet { NewTopicSheet(group: group) { picked = $0 } }
          }
        }
        .padding(.horizontal, 12).padding(.vertical, 4)
      }
      .onChange(of: on, initial: true) { _, on in scroller.scrollTo(on) }
    }
    .overlay(alignment: .bottom) { SlateDivider() }
  }
}

extension ChatGroup {
  func isAdmin(_ person: GitHubUser?) -> Bool {
    people.contains { $0.github.id == person?.id && $0.admin }
  }
}

private struct TopicTab: View {
  @Environment(Chats.self) private var chats
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let topic: ChatConversation
  let on: Bool

  var body: some View {
    let name = topic.topic?.name ?? ""
    let about = ChatLink.topic(name)
    let facts = about.flatMap { chats.github.item($0.item, store: store) }
    HStack(spacing: 6) {
      if about == nil {
        DesignIcon("hash", size: 14).foregroundStyle(Slate.mutedForeground)
      } else if facts?.isIssue == true {
        DesignIcon("circle-dot", size: 14).foregroundStyle(facts?.state == .open ? Slate.successText : Slate.mergedText)
      } else {
        DesignIcon(facts?.state == .merged ? "git-merge" : facts?.state == .closed ? "git-pull-request-closed" : facts?.draft == true ? "git-pull-request-draft" : "git-pull-request", size: 14)
          .foregroundStyle(facts?.state == .merged ? Slate.mergedText : facts?.state == .closed ? Slate.destructive : facts?.draft != false ? Slate.mutedForeground : Slate.successText)
      }
      // Its number only, so more topics fit; VoiceOver says the rest.
      Text(about.map { "#\($0.item.number)" } ?? name).lineLimit(1)
      UnreadCount(topic.calls)
    }
    .slateText(.ui).foregroundStyle(on ? Slate.foreground : Slate.mutedForeground)
    .frame(maxWidth: 220)
    .fixedSize(horizontal: true, vertical: false)
    .padding(.horizontal, 10).frame(minHeight: 32)
    .background(on ? Slate.secondary : .clear, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
    .frame(minHeight: 44).contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(name)
    .accessibilityValue(topic.calls > 0 ? UnreadCount.spoken(topic.calls) : "")
    .task(id: about?.item) {
      if let about, !store.isPreview {
        await chats.github.read(about.item, threads: false, with: ChatGitHub.client(sync))
      }
    }
  }
}

/// The replies under one message, which stay out of the topic. Under a review comment they can go to GitHub too.
struct ThreadPage: View {
  @Environment(Chats.self) private var chats
  @Environment(CompanionSyncService.self) private var sync
  let conversation: UUID
  let message: UUID
  /// The message as it was, for when it's no longer held after a long time away.
  @State private var kept: ChatMessage?

  var body: some View {
    let topic = chats.state.conversations[conversation]
    let under = topic?.messages.first { $0.id == message } ?? kept
    let group = topic?.topic.flatMap { chats.state.groups[$0.group] }
    if let topic, let under, let group {
      let name = topic.topic?.name ?? ""
      ChatTalk(conversation: topic, under: under, people: group.people.map(\.github), admin: group.isAdmin(topic.me), empty: String(localized: "No replies yet."),
               prompt: String(localized: "Reply in thread"), deleting: String(localized: "It goes for everyone in the group."), review: review(under))
      {
        SlateHeader(title: String(localized: "Thread"), subtitle: "\(group.name) · \(ChatLink.topic(name)?.short ?? name)") { SlateBackButton() } trailing: {
          Color.clear.frame(width: 44, height: 44)
        }
      } instead: {}
        .onChange(of: under, initial: true) { _, now in kept = now }
    } else {
      SettingsPage(title: String(localized: "Thread")) {
        SlateEmpty(icon: "messages-square", title: String(localized: "This thread isn’t here any more.")) {}
      }
    }
  }

  /// The one review comment the message links, when this iPhone can read it, since only then can it be answered.
  private func review(_ under: ChatMessage) -> (item: ChatItem, reply: (String) async throws -> String)? {
    let comments = (under.deleted ? [] : ChatLink.links(in: under.text)).compactMap { link -> (ChatItem, Int64)? in
      if case let .comment(item, id) = link.kind {
        return (item, id)
      }
      return nil
    }
    guard comments.count == 1, let (item, id) = comments.first, let thread = chats.github.comment(item, id: id)?.thread.id else { return nil }
    return (item, { [sync] text in
      guard let client = ChatGitHub.client(sync) else { throw HostingWriteError.refused(String(localized: "Sign in to GitHub on this iPhone first.")) }
      guard let url = try await client.reply(thread: thread, body: text) else { throw HostingWriteError.unknown }
      return url
    })
  }
}

/// Who is in a group, its link, and what each person can do about it: an admin adds and removes people, names admins, renames, and
/// gives out a link.
struct GroupPage: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let id: UUID

  var body: some View {
    if let group = chats.state.groups[id] {
      let me = chats.me
      let admin = group.isAdmin(me)
      SettingsPage(title: String(localized: "Group details")) {
        HStack(spacing: 12) {
          DesignIcon("users", size: 20).slateTile(48)
          VStack(alignment: .leading, spacing: 0) {
            Text(group.name).slateText(.h4).foregroundStyle(Slate.foreground)
            Text(ChatText.people(group.people.count)).slateText(.muted).foregroundStyle(Slate.mutedForeground)
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          if admin {
            SlateIconButton(icon: "pencil", size: 16, label: String(localized: "Rename group")) {
              overlays.sheet { ChatNameSheet(title: String(localized: "Rename group"), confirm: String(localized: "Rename"), name: group.name) { chats.act(.rename(group.id, $0)) } }
            }
          }
        }
        GroupedSection {
          Toggle(isOn: Binding(get: { group.muted }, set: { chats.act(.mute(group.id, $0)) })) { Text("Mute group").slateText(.ui).foregroundStyle(Slate.foreground) }
            .toggleStyle(SlateToggleStyle()).padding(.horizontal, 16).frame(minHeight: 52)
        }
        topics(group, admin: admin)
        if admin {
          GroupLink(group: group)
        }
        GroupedSection(header: String(localized: "People")) {
          if admin, group.people.count < ChatLimits.people {
            Button { overlays.sheet { AddPeopleSheet(group: group) } } label: {
              GroupedRow(title: String(localized: "Add people"), chevron: true) { IconTile(icon: "user-plus") }
            }
            .buttonStyle(.plain)
          }
          ForEach(group.people, id: \.github.id) { person in
            Button { menu(person, in: group, me: me, admin: admin) } label: {
              GroupedRow(title: person.github.login, value: [person.github.id == me?.id ? String(localized: "You") : nil, person.admin ? String(localized: "Admin") : nil].compactMap(\.self).joined(separator: " · ")) {
                Avatar(repository: "", login: person.github.login, size: 32)
              }
            }
            .buttonStyle(.plain)
          }
        }
        Button("Leave group") { leave(group, me: me) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
      }
    } else {
      SettingsPage(title: String(localized: "Group details")) {
        SlateEmpty(icon: "users", title: String(localized: "You aren’t in this group any more.")) {}
      }
    }
  }

  /// Every topic but General, to rename or hide.
  @ViewBuilder private func topics(_ group: ChatGroup, admin: Bool) -> some View {
    let topics = chats.state.topics(of: group).filter { $0.id != group.general }
    if !topics.isEmpty {
      GroupedSection(header: String(localized: "Topics")) {
        ForEach(topics) { topic in
          let name = topic.topic?.name ?? ""
          Button {
            overlays.alert(name, actions: (admin ? [.init(title: String(localized: "Rename topic"), icon: "pencil") {
              overlays.sheet { ChatNameSheet(title: String(localized: "Rename topic"), confirm: String(localized: "Rename"), name: name) { chats.act(.rename(topic.id, $0)) } }
            }] : []) + [.init(title: String(localized: "Hide until the next message"), icon: "eye-off") { chats.act(.hide(topic.id)) }])
          } label: {
            GroupedRow(title: ChatLink.topic(name)?.short ?? name) { EmptyView() } trailing: { DesignIcon("ellipsis", size: 16).foregroundStyle(Slate.mutedForeground) }
          }
          .buttonStyle(.plain)
        }
      }
    }
  }

  private func menu(_ person: ChatGroup.Member, in group: ChatGroup, me: GitHubUser?, admin: Bool) {
    let login = person.github.login
    let isMe = person.github.id == me?.id
    var actions: [Overlays.Action] = isMe ? [] : [.init(title: String(localized: "Message"), icon: "message-square") { shell.open(chat: .person(person.github.id)) }]
    actions.append(.init(title: String(localized: "Open GitHub profile"), icon: "external-link") { ChatPerson.openProfile(login) })
    if admin {
      let last = person.admin && group.people.count(where: \.admin) == 1
      actions.append(.init(title: person.admin ? String(localized: "Stop being an admin") : String(localized: "Make admin"), icon: "shield",
                           detail: last ? String(localized: "A group always has an admin") : nil, disabled: last) { chats.act(.admin(group.id, person.github.id, on: !person.admin)) })
      if !isMe {
        actions.append(.init(title: String(localized: "Remove from group"), destructive: true, icon: "user-minus") {
          overlays.alert(String(localized: "Remove \(login) from \(group.name)?"), message: String(localized: "Their messages stay. The group’s link stops working, so they can’t come back with it."),
                         actions: [.init(title: String(localized: "Remove"), destructive: true) { chats.act(.removePerson(group.id, person.github.id)) }])
        })
      }
    }
    overlays.alert(login, actions: actions)
  }

  private func leave(_ group: ChatGroup, me: GitHubUser?) {
    guard let me else { return }
    overlays.alert(String(localized: "Leave \(group.name)?"), message: group.people.count == 1 ? String(localized: "You’re the last one in it, so the group and its messages go too.")
      : String(localized: "Your messages stay. To come back you need a link, or an admin who adds you."), actions: [.init(title: String(localized: "Leave group"), destructive: true) {
        if chats.act(.removePerson(group.id, me.id)) {
          shell.back(2)
        }
      }])
  }
}

/// The group's one link. The server keeps only its hash, so whoever made it copies it on the device they made it on.
private struct GroupLink: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  let group: ChatGroup
  @State private var days = 7
  @State private var onePerson = false

  var body: some View {
    // ponytail: a link made since on another of your devices leaves this one's old one here to copy.
    let code = group.link != nil && chats.state.linked?.group == group.id ? chats.state.linked?.code : nil
    if let link = group.link {
      let until = Date(milliseconds: link.expiresAt).formatted(.dateTime.month(.abbreviated).day())
      let more = link.uses.map { $0 == 1 ? String(localized: "1 more person") : String(localized: "\($0) more people") }
      GroupedSection(header: String(localized: "Link to join"), footer: code == nil ? String(localized: "This link can’t be shown again. Stop it to make another.") : nil) {
        GroupedRow(title: String(localized: "Works until \(until)"), subtitle: [more, String(localized: "made by \(link.from.login)")].compactMap(\.self).joined(separator: " · "))
        if let code, let url = ChatText.groupLink(code) {
          Button {
            UIPasteboard.general.string = url.absoluteString
            overlays.show(toast: String(localized: "Copied"))
          } label: { GroupedRow(title: String(localized: "Copy link")) { IconTile(icon: "copy") } }.buttonStyle(.plain)
          Button { Overlays.share(url) } label: { GroupedRow(title: String(localized: "Share link")) { IconTile(icon: "send") } }.buttonStyle(.plain)
        }
        Button { chats.act(.unlink(group.id)) } label: { GroupedRow(title: String(localized: "Stop link")) { IconTile(icon: "x") } }.buttonStyle(.plain)
      }
    } else {
      GroupedSection(header: String(localized: "Link to join")) {
        choice(String(localized: "Works for"), days == 1 ? String(localized: "1 day") : String(localized: "\(days) days"), [1, 7, 30].map { count in
          (count == 1 ? String(localized: "1 day") : String(localized: "\(count) days"), days == count, { days = count })
        })
        choice(String(localized: "Who can use it"), onePerson ? String(localized: "One person") : String(localized: "Anyone who has it"),
               [(String(localized: "One person"), onePerson, { onePerson = true }), (String(localized: "Anyone who has it"), !onePerson, { onePerson = false })])
        Button { chats.act(.link(group.id, days: days, uses: onePerson ? 1 : nil)) } label: { GroupedRow(title: String(localized: "Make a link")) { IconTile(icon: "link") } }.buttonStyle(.plain)
      }
    }
  }

  private func choice(_ title: String, _ value: String, _ options: [(String, Bool, () -> Void)]) -> some View {
    ChatChoiceRow(title: title, value: value, options: options.map { ($0.0, nil, $0.1, $0.2) })
  }
}

/// A row that opens its choices, the chosen one checked.
struct ChatChoiceRow: View {
  @Environment(Overlays.self) private var overlays
  let title: String
  let value: String
  let options: [(label: String, detail: String?, on: Bool, pick: () -> Void)]

  var body: some View {
    Button {
      overlays.sheet {
        SheetTitle(text: title)
        ChatChoiceList(options: options.map { option in
          (option.label, option.detail, option.on, {
            option.pick()
            overlays.dismiss()
          })
        })
      }
    } label: {
      GroupedRow(title: title, value: value, chevron: true)
    }
    .buttonStyle(.plain)
  }
}

struct ChatChoiceList: View {
  let options: [(label: String, detail: String?, on: Bool, pick: () -> Void)]

  var body: some View {
    SlateCard {
      DividedRows(options) { option in
        Button(action: option.pick) {
          HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 0) {
              Text(option.label).slateText(.ui).foregroundStyle(Slate.foreground)
              if let detail = option.detail {
                Text(detail).slateCaption()
              }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            if option.on {
              DesignIcon("check", size: 16)
            }
          }
          .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityAddTraits(option.on ? .isSelected : [])
      }
    }
  }
}

/// The group behind a link, before joining it. A link to a group you're in opens the group.
struct JoinPage: View {
  @Environment(Chats.self) private var chats
  @Environment(Shell.self) private var shell
  @Environment(\.dismiss) private var dismiss
  let code: String

  var body: some View {
    let state = chats.state
    let ready = state.link == .connected && !state.catching
    let looked = state.looked?.code == code ? state.looked : nil
    let general = looked?.invite.flatMap { state.groups[$0.group]?.general }
    SettingsPage(title: String(localized: "Join a group")) {
      if !chats.isOn {
        SlateEmpty(icon: "messages-square", title: String(localized: "Turn on chat to look at this group")) {
          Button("Open Chats") { shell.chatsPath = NavigationPath() }.buttonStyle(SlateButtonStyle())
        }
      } else if let invite = looked?.invite {
        if general == nil {
          card(invite)
        }
      } else if looked != nil {
        SlateEmpty(icon: "link", title: String(localized: "This link doesn’t work")) {
          Text("It may have ended or been used up, or it’s for a group on another server. Ask whoever sent it for a new one.")
            .slateText(.muted).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.center)
        }
      } else {
        ChatWaiting()
      }
    }
    .onChange(of: ready, initial: true) { _, ready in
      if ready {
        chats.act(.look(code))
      }
    }
    // In place of the link's page, so Back doesn't lead through it into the group again.
    .onChange(of: general, initial: true) { _, general in
      if let general {
        shell.open(chat: .chat(general))
      }
    }
  }

  private func card(_ invite: ChatInvite) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("\(invite.from.login) invites you to a group").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      SlateCard {
        VStack(alignment: .leading, spacing: 12) {
          HStack(spacing: 12) {
            DesignIcon("users", size: 20).slateTile(48)
            VStack(alignment: .leading, spacing: 0) {
              Text(invite.name).slateText(.h4).foregroundStyle(Slate.foreground)
              Text(ChatText.people(invite.people)).slateText(.muted).foregroundStyle(Slate.mutedForeground)
            }
          }
          if let friend = invite.friends.first {
            HStack(spacing: 8) {
              HStack(spacing: -4) { ForEach(invite.friends.prefix(3), id: \.id) { Avatar(repository: "", login: $0.login, size: 20) } }
              Text(invite.friends.count == 1 ? String(localized: "Your friend \(friend.login) is in it") : invite.friends.count == 2 ? String(localized: "\(friend.login) and 1 other friend are in it")
                : String(localized: "\(friend.login) and \(invite.friends.count - 1) other friends are in it"))
            }
          }
          fact("shield", (invite.admins.count == 1 ? String(localized: "Admin: ") : String(localized: "Admins: ")) + invite.admins.map(\.login).joined(separator: ", "))
          fact("link", String(localized: "Link works until \(Date(milliseconds: invite.expiresAt).formatted(.dateTime.month(.abbreviated).day()))"))
          HStack(spacing: 8) {
            Button("Join group") { chats.act(.join(code)) }.buttonStyle(SlateButtonStyle(wide: true))
            Button("Not now") { dismiss() }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
          }
        }
        .slateText(.muted).foregroundStyle(Slate.foreground)
        .padding(16)
      }
    }
  }

  private func fact(_ icon: String, _ text: String) -> some View {
    HStack(spacing: 8) {
      DesignIcon(icon, size: 16).foregroundStyle(Slate.mutedForeground).frame(width: 20)
      Text(text)
    }
  }
}
