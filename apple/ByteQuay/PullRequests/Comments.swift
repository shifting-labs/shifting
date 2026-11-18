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
      MentionField(repository: repository, placeholder: "Leave a comment", label: "Comment", people: people, text: $text)
    }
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

/// A message field, focused when it shows, offering the conversation's people after "@", with an @ button below.
struct MentionField: View {
  let repository: String
  let placeholder: LocalizedStringKey
  let label: LocalizedStringKey
  let people: [String]
  @Binding var text: String
  var autofocus = true
  @FocusState private var focused: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      TextField(placeholder, text: $text, axis: .vertical)
        .lineLimit(4 ... 10).bqFont(17, 22).foregroundStyle(BQ.fg)
        .padding(12).background(BQ.page, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
        .focused($focused).accessibilityLabel(label)
      if let typed = CommentSheet.mention(text) {
        let matches = people.filter { $0.lowercased().hasPrefix(typed.lowercased()) }
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            if matches.isEmpty {
              Text("No match").bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
            }
            ForEach(matches, id: \.self) { name in
              Button { text = CommentSheet.mentioning(name, in: text) } label: {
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
    .onAppear { focused = autofocus }
  }
}

/// The host review, as GitHub's Finish review: a message, then Comment, Approve or Request changes, on the version read again
/// when it opened; new commits since the page opened ask for a refresh first. GitLab approves or comments. `submit` says whether
/// the host took it; the sheet stays open with the words otherwise.
struct ReviewSheet: View {
  @Environment(Overlays.self) private var overlays
  let request: PullRequestSummary
  let detail: ReadPullRequestDetail
  /// Such as "alex on GitHub".
  let signedIn: String
  let people: [String]
  let stale: Bool
  let refresh: () -> Void
  let submit: (HostingReview, String) async -> Bool
  @State private var text = ""
  @State private var choice = HostingReview.approve
  @State private var sending = false

  var body: some View {
    let message = text.trimmingCharacters(in: .whitespacesAndNewlines)
    // Comment and Request changes say something; Approve may go without words.
    let ready = !sending && !stale && (choice == .approve || !message.isEmpty)
    VStack(alignment: .leading, spacing: 12) {
      HStack {
        Button("Cancel") { overlays.dismiss() }
          .bqFont(17, 22, relativeTo: .headline).foregroundStyle(BQ.brandText).buttonStyle(.plain).frame(minHeight: 44)
        Spacer()
        Text("Review").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
        Spacer()
        Button { send(message) } label: {
          Group {
            if sending {
              Spinner(size: 16)
            } else {
              Text("Submit")
            }
          }
          .bqFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(ready ? .white : BQ.fg3)
          .padding(.horizontal, 14).frame(minHeight: 36).background(ready ? BQ.brand : BQ.pill, in: Capsule())
        }
        .buttonStyle(.plain).disabled(!ready)
      }
      VStack(alignment: .leading, spacing: 2) {
        Text(verbatim: "\(request.repository) #\(request.number) · as \(signedIn)").lineLimit(1)
        Text(version)
      }
      .bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      MentionField(repository: request.repository, placeholder: "Leave a message", label: "Review message", people: people, text: $text, autofocus: false)
      VStack(spacing: 0) {
        ForEach(choices, id: \.self, content: row)
      }
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(BQ.line, lineWidth: 1) }
      if stale {
        HStack(spacing: 8) {
          DesignIcon("git-commit-horizontal", size: 16)
          Text("New commits since you opened this")
        }
        .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.warn)
        Button(action: refresh) {
          Label { Text("Refresh") } icon: { DesignIcon("refresh-cw", size: 17) }
            .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
            .frame(maxWidth: .infinity, minHeight: 52).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
        }
        .buttonStyle(.plain)
      }
    }
  }

  private var choices: [HostingReview] {
    request.provider == "GITLAB" ? [.comment, .approve] : HostingReview.allCases
  }

  /// The head it reviews, as the old Approve sheet showed it.
  private var version: String {
    let commits = detail.facts?.commits.map { $0 == 1 ? String(localized: "1 commit") : String(localized: "\($0) commits") }
    return String(localized: "Version \([String((detail.expectedHead ?? "").prefix(7)), commits].compactMap(\.self).joined(separator: " · "))")
  }

  private func row(_ review: HostingReview) -> some View {
    let on = choice == review
    let (title, meaning) = switch review {
    case .comment: (String(localized: "Comment"), String(localized: "Feedback without approving"))
    case .approve: (String(localized: "Approve"), String(localized: "Ready to merge"))
    case .requestChanges: (String(localized: "Request changes"), String(localized: "Needs changes before it merges"))
    }
    return Button { choice = review } label: {
      HStack(spacing: 12) {
        Circle().strokeBorder(on ? BQ.brand : BQ.fg3, lineWidth: on ? 7 : 1.5).frame(width: 22, height: 22)
        VStack(alignment: .leading, spacing: 2) {
          Text(title).bqFont(16, 21, weight: .semibold, relativeTo: .callout).foregroundStyle(BQ.fg)
          Text(meaning).bqFont(13.5, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
      }
      .padding(.horizontal, 14).padding(.vertical, 9).frame(minHeight: 56)
      .background(BQ.surface)
      .overlay(alignment: .bottom) { Rectangle().fill(BQ.sep).frame(height: 0.5) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(title).accessibilityHint(meaning).accessibilityAddTraits(on ? .isSelected : [])
  }

  private func send(_ message: String) {
    guard !sending else { return }
    sending = true
    Task {
      if await submit(choice, message) {
        overlays.dismiss()
      } else {
        sending = false
      }
    }
  }
}
