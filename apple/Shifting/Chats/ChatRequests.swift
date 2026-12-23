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

/// Who asks to be your friend, who writes without being one, and whom you asked.
struct ChatRequestsPage: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  /// Whose words were asked for, and what they were kept back for.
  @State private var shown: [Int64: ChatKept] = [:]

  var body: some View {
    let incoming = chats.state.people?.incoming ?? []
    let outgoing = chats.state.people?.outgoing ?? []
    let messages = chats.state.messageRequests
    ChatsPage(title: String(localized: "Requests"), large: true) {
      if incoming.isEmpty, outgoing.isEmpty, messages.isEmpty {
        SlateEmpty(icon: "user-check", title: String(localized: "Nobody’s waiting")) {}
      }
      if !incoming.isEmpty {
        section(String(localized: "Friend requests · \(incoming.count)")) {
          ForEach(incoming) { request in
            card(request.person.github, "\(ChatText.inCommon(request.person.shared)) · \(Feed.age(Date(milliseconds: request.askedAt)))", note: request.note, kept: chats.state.covers(request.offensive, from: request.person.github.id) ? .offensive : nil) {
              Button("Accept") { chats.act(.answer(request.id, accept: true)) }.buttonStyle(SlateButtonStyle(wide: true))
              Button("Decline") { chats.act(.answer(request.id, accept: false)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            }
          }
        }
      }
      if !messages.isEmpty {
        section(String(localized: "Message requests · \(messages.count)")) {
          ForEach(messages) { conversation in
            if let person = conversation.other {
              let last = conversation.messages.last
              card(person, last.map { Feed.age(Date(milliseconds: $0.sentAt)) } ?? "", note: last.map { $0.deleted ? String(localized: "Message deleted") : $0.text },
                   kept: last.flatMap { chats.state.kept($0, in: conversation) }, message: last, open: .chat(conversation.id))
              {
                Button("Accept") { chats.act(.accept(conversation.id)) }.buttonStyle(SlateButtonStyle(wide: true))
                Button("Delete") { chats.act(.hide(conversation.id)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
              }
            }
          }
          Text("They don’t know you’ve seen a message request until you accept it.").slateCaption().padding(.horizontal, 16)
        }
      }
      if !outgoing.isEmpty {
        section(String(localized: "Sent · \(outgoing.count)")) {
          ForEach(outgoing) { request in
            card(request.person.github, "\(ChatText.inCommon(request.person.shared)) · \(Feed.age(Date(milliseconds: request.askedAt)))", note: request.note) {
              Button("Cancel request") { chats.act(.cancel(request.id)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
            }
          }
        }
      }
    }
  }

  private func section(_ title: String, @ViewBuilder content: () -> some View) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(title).slateText(.caption).foregroundStyle(Slate.mutedForeground).accessibilityAddTraits(.isHeader).padding(.horizontal, 16)
      content()
    }
  }

  /// Who it is, what they said and what to do about it. The whole of a message reads in its chat.
  private func card(_ person: GitHubUser, _ facts: String, note: String?, kept: ChatKept? = nil, message: ChatMessage? = nil, open: ChatsRoute? = nil, @ViewBuilder actions: () -> some View) -> some View {
    SlateCard {
      VStack(alignment: .leading, spacing: 12) {
        HStack(spacing: 12) {
          Avatar(repository: "", login: person.login, size: 32)
          VStack(alignment: .leading, spacing: 0) {
            Text(person.login).slateText(.ui).foregroundStyle(Slate.foreground)
            Text(facts).slateCaption()
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          SlateIconButton(icon: "ellipsis", size: 16, color: Slate.mutedForeground, label: String(localized: "More about \(person.login)")) {
            overlays.alert(person.login, actions: [.init(title: String(localized: "Open GitHub profile"), icon: "external-link") { ChatPerson.openProfile(person.login) }]
              + chats.reportActions(person, message: message?.deleted == true ? nil : message, overlays)
              + [.init(title: String(localized: "Block"), destructive: true, icon: "user-x") { chats.askToBlock(person, overlays) }])
          }
          .padding(.trailing, -12)
        }
        if let kept, shown[person.id] != kept {
          ChatKeptText(why: kept.words) { shown[person.id] = kept }.chatNote()
        } else if let note {
          let words = Text(note).slateText(.muted).foregroundStyle(Slate.foreground).multilineTextAlignment(.leading).lineLimit(open == nil ? nil : 3).chatNote()
          if let open {
            Button { shell.push(open) } label: { words }.buttonStyle(.plain)
          } else {
            words
          }
        }
        HStack(spacing: 8) { actions() }
      }
      .padding(.horizontal, 16).padding(.vertical, 12)
    }
  }
}

/// Finds a person by their GitHub username, and asks to be friends.
struct AddFriendPage: View {
  @Environment(Chats.self) private var chats
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @State private var typed = ""
  /// Someone GitHub knows by the whole username typed, whom this server doesn't.
  @State private var outside: (login: String, person: GitHubUser?)?

  var body: some View {
    let login = ChatText.login(typed)
    let here = login.map(chats.state.peopleHere) ?? []
    // GitHub knows the rest.
    let elsewhere = login.flatMap { login in
      chats.state.found?.query == login && !here.contains { $0.github.login.caseInsensitiveCompare(login) == .orderedSame } ? login : nil
    }
    ChatsPage(title: String(localized: "Add a friend")) {
      ChatField(prompt: String(localized: "GitHub username or profile link"), text: $typed, plain: true, icon: "search")
      if login == nil {
        Text(typed.isEmpty ? "Friends can always message each other. They find you by your GitHub username too." : "That isn’t a GitHub username.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      } else {
        VStack(spacing: 0) {
          ForEach(here) { person in
            Button { overlays.sheet { ChatPersonSheet(person: person) } } label: { row(person.github, person.shared.map(ChatText.inCommon) ?? "") }.buttonStyle(.plain)
          }
          if let elsewhere, let outside, outside.login == elsewhere {
            if let person = outside.person {
              row(person, String(localized: "Not on this server yet. An admin of \(chats.host ?? String(localized: "the server")) can invite them."))
            } else if here.isEmpty {
              Text("Nobody on GitHub has this username.").slateText(.muted).foregroundStyle(Slate.mutedForeground).frame(maxWidth: .infinity, alignment: .leading)
            }
          }
        }
      }
    }
    .task(id: login) {
      guard let login, await (try? Task.sleep(for: .milliseconds(250))) != nil else { return }
      chats.act(.find(login))
    }
    .task(id: elsewhere) {
      guard let elsewhere, let client = ChatGitHub.client(sync) else { return }
      do {
        let person = try await client.profile(login: elsewhere)
        outside = (elsewhere, GitHubUser(id: person.id, login: person.login))
      } catch HostingClientError.notFound {
        outside = (elsewhere, nil)
      } catch {}
    }
  }

  private func row(_ person: GitHubUser, _ facts: String) -> some View {
    HStack(spacing: 12) {
      Avatar(repository: "", login: person.login, size: 32)
      VStack(alignment: .leading, spacing: 0) {
        Text(person.login).slateText(.ui).foregroundStyle(Slate.foreground)
        if !facts.isEmpty {
          Text(facts).slateCaption()
        }
      }
      .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
  }
}

/// Someone as GitHub knows them, where you stand with them, and the next step from there.
struct ChatPersonSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  @Environment(Shell.self) private var shell
  let person: KnownPerson
  @State private var note = ""

  var body: some View {
    let login = person.github.login
    let profile = chats.github.people[login.lowercased()]
    HStack(spacing: 12) {
      Avatar(repository: "", login: login, size: 48)
      VStack(alignment: .leading, spacing: 0) {
        Text(profile?.name ?? login).slateText(.h4).foregroundStyle(Slate.foreground)
        if profile?.name != nil {
          Text(login).slateText(.muted).foregroundStyle(Slate.mutedForeground)
        }
      }
    }
    .task { _ = await chats.github.read(person: login, with: ChatGitHub.client(sync)) }
    if let bio = profile?.bio, !bio.isEmpty {
      Text(bio).slateText(.muted).foregroundStyle(Slate.foreground)
    }
    if let shared = person.shared {
      HStack(spacing: 8) {
        DesignIcon("book-marked", size: 16)
        Text(ChatText.inCommon(shared))
      }
      .slateText(.muted).foregroundStyle(Slate.mutedForeground)
    }
    standing(login)
  }

  @ViewBuilder private func standing(_ login: String) -> some View {
    let people = chats.state.people
    if chats.me?.id == person.id {
      line(String(localized: "This is you."))
    } else if people?.friends.contains(where: { $0.github.id == person.id }) == true {
      Button("Message") {
        overlays.dismiss()
        shell.open(chat: .person(person.id))
      }
      .buttonStyle(SlateButtonStyle(wide: true))
    } else if let theirs = people?.incoming.first(where: { $0.person.github.id == person.id }) {
      line(String(localized: "\(login) asked to be friends."))
      quote(theirs.note)
      HStack(spacing: 8) {
        Button("Accept") { chats.act(.answer(theirs.id, accept: true)) }.buttonStyle(SlateButtonStyle(wide: true))
        Button("Decline") { chats.act(.answer(theirs.id, accept: false)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
      }
    } else if let mine = people?.outgoing.first(where: { $0.person.github.id == person.id }) {
      line(String(localized: "Request sent. You can message each other once \(login) accepts."))
      quote(mine.note)
      Button("Cancel request") { chats.act(.cancel(mine.id)) }.buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
    } else if person.askable == false {
      line(String(localized: "\(login) takes requests only from people who share a repository with them."))
    } else {
      VStack(alignment: .leading, spacing: 8) {
        Text("Note").slateText(.ui).foregroundStyle(Slate.foreground)
        TextField("Note", text: $note, prompt: Text("Say hello, or what it’s about").foregroundStyle(Slate.mutedForeground), axis: .vertical).lineLimit(3 ... 6)
          .slateText(.muted).foregroundStyle(Slate.foreground).padding(.horizontal, 12).padding(.vertical, 8).slateField().measuredOnce()
        Text(note.utf16.count > ChatLimits.note ? String(localized: "Too long by \(note.utf16.count - ChatLimits.note) characters") : String(localized: "\(login) sees your GitHub profile and this note."))
          .slateCaption()
      }
      Button("Send friend request") {
        let words = ChatText.cleaned(note)
        chats.act(.ask(person.id, note: words.isEmpty ? nil : words))
      }
      .buttonStyle(SlateButtonStyle(wide: true)).disabled(note.utf16.count > ChatLimits.note)
    }
  }

  private func line(_ text: String) -> some View {
    Text(text).slateText(.muted).foregroundStyle(Slate.mutedForeground)
  }

  @ViewBuilder private func quote(_ note: String?) -> some View {
    if let note {
      Text(note).slateText(.muted).foregroundStyle(Slate.foreground).chatNote()
    }
  }
}

extension View {
  /// What someone wrote, in a quiet box.
  func chatNote() -> some View {
    padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
      .background(Slate.fill, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
  }
}
