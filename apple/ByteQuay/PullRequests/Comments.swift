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
import SwiftUI

/// The end of a pull request's or issue's conversation, as the design has it: your avatar and "Add a comment", which opens the
/// Comment sheet.
struct AddCommentRow: View {
  let repository: String
  let login: String?
  let open: () -> Void

  var body: some View {
    Button(action: open) {
      HStack(spacing: 10) {
        Avatar(repository: repository, login: login ?? "?", size: 32)
        Text("Add a comment").bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("at-sign", size: 17).foregroundStyle(BQ.fg2)
      }
      .padding(.leading, 8).padding(.trailing, 14).frame(minHeight: 48)
      .background(BQ.raised, in: Capsule())
      .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .padding(.top, 4)
  }
}

/// Writes a comment and posts it with this iPhone's own sign-in: Cancel and Comment above the text, what it goes on and as
/// whom, and the conversation's people to mention after "@". `post` says whether the host took it; the sheet stays open
/// with the words otherwise.
struct CommentSheet: View {
  @Environment(Overlays.self) private var overlays
  let repository: String
  /// Such as "owner/name #12".
  let reference: String
  /// Such as "alex on GitHub".
  let signedIn: String
  /// Who the conversation names, to mention.
  let people: [String]
  let post: (String) async -> Bool
  @State private var text = ""
  @State private var sending = false
  @FocusState private var focused: Bool

  var body: some View {
    let ready = !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !sending
    VStack(alignment: .leading, spacing: 12) {
      HStack {
        Button("Cancel") { overlays.dismiss() }
          .bqFont(17, 22, relativeTo: .headline).foregroundStyle(BQ.brandText).buttonStyle(.plain).frame(minHeight: 44)
        Spacer()
        Text("Comment").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
        Spacer()
        Button(action: submit) {
          Group {
            if sending {
              Spinner(size: 16)
            } else {
              Text("Comment")
            }
          }
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(ready ? .white : BQ.fg3)
          .padding(.horizontal, 14).frame(minHeight: 36).background(ready ? BQ.brand : BQ.pill, in: Capsule())
        }
        .buttonStyle(.plain).disabled(!ready)
      }
      Text(verbatim: "\(reference) · as \(signedIn)").bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2).lineLimit(1)
      TextField("Leave a comment", text: $text, axis: .vertical)
        .lineLimit(4 ... 10).bqFont(17, 22).foregroundStyle(BQ.fg)
        .padding(12).background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
        .focused($focused).accessibilityLabel("Comment")
      if let typed = Self.mention(text) {
        let matches = people.filter { $0.lowercased().hasPrefix(typed.lowercased()) }
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            if matches.isEmpty {
              Text("No match").bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
            }
            ForEach(matches, id: \.self) { name in
              Button { text = Self.mentioning(name, in: text) } label: {
                HStack(spacing: 6) {
                  Avatar(repository: repository, login: name, size: 22)
                  Text(name).bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(BQ.fg)
                }
                .padding(.leading, 6).padding(.trailing, 12).frame(minHeight: 36)
                .overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
              }
              .buttonStyle(.plain)
            }
          }
        }
        .accessibilityLabel("Mention")
      }
      HStack {
        Button { text += text.isEmpty || text.last?.isWhitespace == true ? "@" : " @" } label: {
          DesignIcon("at-sign", size: 18).foregroundStyle(BQ.fg2).frame(width: 44, height: 44)
        }
        .buttonStyle(.plain).accessibilityLabel("Mention someone")
        Spacer()
      }
    }
    .onAppear { focused = true }
  }

  private func submit() {
    let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !body.isEmpty, !sending else { return }
    sending = true
    Task {
      if await post(body) {
        overlays.dismiss()
        overlays.show(toast: String(localized: "Comment posted"))
      } else {
        sending = false
      }
    }
  }

  /// The name being typed after a trailing "@", as on GitHub; nil when none is.
  static func mention(_ text: String) -> String? {
    text.firstMatch(of: /(?:^|\s)@([\w-]*)$/).map { String($0.1) }
  }

  /// The text with its trailing "@…" completed to `name` and a space.
  static func mentioning(_ name: String, in text: String) -> String {
    text.replacing(/@[\w-]*$/, with: "@\(name) ")
  }

  /// What the host's refusal says, or that the outcome is unknown.
  static func failure(_ error: HostingWriteError) -> String {
    switch error {
    case let .refused(reason): reason
    case .unknown: String(localized: "The comment may not have posted. Pull to refresh before trying again.")
    }
  }
}
