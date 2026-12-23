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

/// Tells the server's admins about a message, or about a person when there's none, and blocks who it's about too unless you say no.
struct ChatReportSheet: View {
  @Environment(Chats.self) private var chats
  @Environment(Overlays.self) private var overlays
  let person: GitHubUser
  let message: ChatMessage?
  @State private var reason: ChatReason?
  @State private var typed = ""
  @State private var blocks = true

  var body: some View {
    let people = chats.state.people
    let asked = people?.incoming.first { $0.person.github.id == person.id }?.note
    let blocked = people?.blocked.contains { $0.github.id == person.id } == true
    let note = ChatText.cleaned(typed)
    SheetTitle(text: message == nil ? String(localized: "Report \(person.login)") : String(localized: "Report this message"))
    if let words = message?.text ?? asked {
      VStack(alignment: .leading, spacing: 0) {
        Text(person.login).slateText(.ui).foregroundStyle(Slate.foreground)
        Text(ChatText.words(words)).slateText(.muted).foregroundStyle(Slate.foreground).lineLimit(6)
      }
      .chatNote()
    }
    VStack(alignment: .leading, spacing: 4) {
      heading(message == nil ? String(localized: "What’s wrong?") : String(localized: "What’s wrong with it?"))
      ForEach(ChatReason.allCases, id: \.self, content: choice)
    }
    VStack(alignment: .leading, spacing: 8) {
      heading(String(localized: "Anything to add?"))
      TextField("Anything to add?", text: $typed, prompt: Text("In your own words").foregroundStyle(Slate.mutedForeground), axis: .vertical).lineLimit(2 ... 6)
        .slateText(.muted).foregroundStyle(Slate.foreground).padding(.horizontal, 12).padding(.vertical, 8).slateField().measuredOnce()
      if note.utf16.count > ChatLimits.note {
        Text("Too long by \(note.utf16.count - ChatLimits.note) characters").slateCaption()
      }
    }
    if !blocked {
      Toggle(isOn: $blocks) {
        VStack(alignment: .leading, spacing: 0) {
          Text("Block \(person.login) too").slateText(.ui).foregroundStyle(Slate.foreground)
          Text("Hides everything they write.").slateCaption()
        }
      }
      .toggleStyle(SlateToggleStyle())
    }
    Text(message != nil ? "Sent only to server admins, with the 5 messages before it." : asked != nil ? "Sent only to server admins, with their request." : "Sent only to server admins.").slateCaption()
    Button("Send report") {
      guard let reason, chats.act(.report(person, message: message?.id, reason, note: note.isEmpty ? nil : note, block: blocks && !blocked)) else { return }
      overlays.dismiss()
      // A message's own place says so; nothing on the page shows that a person was.
      if message == nil {
        overlays.show(toast: String(localized: "Reported to the server admins"))
      }
    }
    .buttonStyle(SlateButtonStyle(wide: true)).disabled(reason == nil || note.utf16.count > ChatLimits.note)
  }

  private func heading(_ text: String) -> some View {
    Text(text).slateText(.ui).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
  }

  private func choice(_ choice: ChatReason) -> some View {
    let on = reason == choice
    return Button { reason = choice } label: {
      HStack(spacing: 12) {
        Circle().strokeBorder(Slate.mutedForeground, lineWidth: 1).frame(width: 16, height: 16)
          .overlay { Circle().fill(on ? Slate.foreground : .clear).frame(width: 8, height: 8) }
        Text(choice.label).slateText(.ui).foregroundStyle(Slate.foreground)
      }
      .padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .background(on ? Slate.muted : .clear, in: RoundedRectangle(cornerRadius: Slate.controlRadius)).contentShape(Rectangle())
    }
    .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    .padding(.leading, -12)
  }
}

extension ChatReason {
  var label: String {
    switch self {
    case .spam: String(localized: "Spam or a scam")
    case .insult: String(localized: "Insults, threats or hate")
    case .sexual: String(localized: "Sexual content")
    case .other: String(localized: "Something else")
    }
  }
}

extension Chats {
  /// Report in the menu of a person, or of the message they wrote first; nothing where no admin could judge it.
  func reportActions(_ person: GitHubUser, message: ChatMessage? = nil, _ overlays: Overlays) -> [Overlays.Action] {
    guard state.canReport(person.id, message: message?.id) else { return [] }
    return [.init(title: String(localized: "Report"), icon: "flag") { overlays.sheet { ChatReportSheet(person: person, message: message) } }]
  }
}
