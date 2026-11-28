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
        Text("Add a comment").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2).frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("at-sign", size: 17).foregroundStyle(SH.fg2)
      }
      .padding(.leading, 8).padding(.trailing, 14).frame(minHeight: 48)
      .background(SH.raised, in: Capsule())
      .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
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
          .shFont(17, 22, relativeTo: .headline).foregroundStyle(SH.brandText).buttonStyle(.plain).frame(minHeight: 44)
        Spacer()
        Text("Comment").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.fg)
        Spacer()
        Button(action: submit) {
          Group {
            if sending {
              Spinner(size: 16, color: ready ? .white : SH.fg3)
            } else {
              Text("Comment")
            }
          }
          .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(ready ? .white : SH.fg3)
          .padding(.horizontal, 14).frame(minHeight: 36).background(ready ? SH.brand : SH.pill, in: Capsule())
        }
        .buttonStyle(.plain).disabled(!ready)
      }
      Text(verbatim: "\(reference) · as \(signedIn)").shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg2).lineLimit(1)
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

/// A message field, focused when it shows, offering the conversation's people after "@": Write and Preview as GitHub has them,
/// and a Markdown toolbar under the text.
struct MentionField: View {
  let repository: String
  let placeholder: LocalizedStringKey
  let label: LocalizedStringKey
  let people: [String]
  @Binding var text: String
  var autofocus = true
  @FocusState private var focused: Bool
  @State private var previewing = false

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 6) {
        tab("Write", on: !previewing) {
          previewing = false
          focused = true
        }
        tab("Preview", on: previewing) { previewing = true }
      }
      if previewing {
        Group {
          if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            Text("Nothing to preview").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg2)
          } else {
            MarkdownView(text: text, size: 16, repository: repository).foregroundStyle(SH.fg)
          }
        }
        .padding(12).frame(maxWidth: .infinity, minHeight: 110, alignment: .topLeading)
        .background(SH.page, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
      } else {
        writing
      }
    }
    .onOpen { focused = autofocus }
  }

  private var writing: some View {
    VStack(alignment: .leading, spacing: 12) {
      TextField(placeholder, text: $text, axis: .vertical)
        .lineLimit(4 ... 10).shFont(17, 22).foregroundStyle(SH.fg)
        .padding(12).background(SH.page, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
        .focused($focused).accessibilityLabel(label)
        .measuredOnce()
      if let typed = CommentSheet.mention(text) {
        let matches = people.filter { $0.lowercased().hasPrefix(typed.lowercased()) }
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 8) {
            if matches.isEmpty {
              Text("No match").shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg2)
            }
            ForEach(matches, id: \.self) { name in
              Button { text = CommentSheet.mentioning(name, in: text) } label: {
                HStack(spacing: 6) {
                  Avatar(repository: repository, login: name, size: 22)
                  Text(name).shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.fg)
                }
                .padding(.leading, 6).padding(.trailing, 12).frame(minHeight: 36)
                .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
              }
              .buttonStyle(.plain)
            }
          }
        }
        .accessibilityLabel("Mention")
      }
      HStack(spacing: 0) {
        ForEach(Self.marks, id: \.icon) { mark in
          let open = !mark.line && Self.isOpen(mark.text, in: text)
          // Typing goes on in the field after a mark.
          Button {
            text = Self.adding(mark, to: text)
            focused = true
          } label: {
            DesignIcon(mark.icon, size: 18).foregroundStyle(open ? SH.brandText : SH.fg2).frame(width: 40, height: 44)
              .background(open ? SH.brandTint : .clear, in: RoundedRectangle(cornerRadius: 8))
          }
          .buttonStyle(.plain).accessibilityLabel(mark.label).accessibilityAddTraits(open ? .isSelected : [])
        }
        Button {
          text += text.isEmpty || text.last?.isWhitespace == true ? "@" : " @"
          focused = true
        } label: {
          DesignIcon("at-sign", size: 18).foregroundStyle(SH.fg2).frame(width: 40, height: 44)
        }
        .buttonStyle(.plain).accessibilityLabel("Mention someone")
        Spacer(minLength: 0)
      }
    }
  }

  private func tab(_ title: LocalizedStringKey, on: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(title).shFont(14, 19, weight: .semibold, relativeTo: .subheadline).foregroundStyle(on ? SH.inverse : SH.fg)
        .padding(.horizontal, 13).frame(minHeight: 34).background(on ? SH.fg : SH.pill, in: Capsule())
    }
    .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
  }

  struct Mark {
    let icon: String
    let label: LocalizedStringKey
    let text: String
    /// Starts a line, such as a quote or a list item, instead of wrapping words.
    var line = false
  }

  // ponytail: a SwiftUI field on iOS 17 can't read its cursor, so marks go where typing goes, at the end; a pair's second tap
  // closes it. A link needs no button: GitHub and GitLab link a pasted URL.
  static let marks = [
    Mark(icon: "bold", label: "Bold", text: "**"), Mark(icon: "italic", label: "Italic", text: "_"), Mark(icon: "code", label: "Code", text: "`"),
    Mark(icon: "text-quote", label: "Quote", text: "> ", line: true), Mark(icon: "list", label: "Bulleted list", text: "- ", line: true),
    Mark(icon: "list-ordered", label: "Numbered list", text: "1. ", line: true),
  ]

  /// Whether a pair mark is open at the end: an odd number of them so far.
  static func isOpen(_ mark: String, in text: String) -> Bool {
    text.components(separatedBy: mark).count.isMultiple(of: 2)
  }

  /// The text with a mark added at its end: a line mark on a new line; a pair's opening after a space, its closing right after the words.
  static func adding(_ mark: Mark, to text: String) -> String {
    if mark.line {
      return text + (text.isEmpty || text.hasSuffix("\n") ? "" : "\n") + mark.text
    }
    return text + (isOpen(mark.text, in: text) || text.isEmpty || text.last?.isWhitespace == true ? "" : " ") + mark.text
  }
}

/// The host review, as GitHub's Finish review: Comment, Approve or Request changes, a message, then the comments in your review,
/// each with ✕ to take it out; "Submit review · 2 comments" sends them together, on the version read again when it opened. New
/// commits since the page opened ask for a refresh first. GitLab approves or comments; your own pull request takes a comment.
/// `submit` says whether it was taken; the sheet stays open with the words otherwise.
struct ReviewSheet: View {
  @Environment(Overlays.self) private var overlays
  let request: PullRequestSummary
  let detail: ReadPullRequestDetail
  let stale: Bool
  let refresh: () -> Void
  /// The findings in your review, which go with it as line comments.
  var comments: [ReadPRFinding] = []
  /// Takes a finding out of your review.
  var remove: (ReadPRFinding) -> Void = { _ in }
  let submit: (HostingReview, String) async -> Bool
  @State private var text = ""
  @State private var choice: HostingReview?
  @State private var sending = false
  @State private var opened: Set<String> = []

  var body: some View {
    let message = text.trimmingCharacters(in: .whitespacesAndNewlines)
    let choice = choice ?? choices.first(where: { $0 == .approve }) ?? .comment
    // Approve may go without words, and so may a comment that carries comments; the rest say something.
    let ready = !sending && !stale && (choice == .approve || !message.isEmpty || choice == .comment && !comments.isEmpty)
    VStack(alignment: .leading, spacing: 12) {
      Text("Review #\(String(request.number))").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.fg)
      VStack(spacing: 0.5) {
        ForEach(choices, id: \.self) { row($0, on: $0 == choice) }
      }
      .background(SH.sep)
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
      TextField("Review comment", text: $text, prompt: Text("Leave a comment").foregroundStyle(SH.fg3), axis: .vertical)
        .lineLimit(3 ... 8)
        .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
        .padding(.horizontal, 14).padding(.vertical, 12)
        .background(SH.page, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
        .measuredOnce()
      if stale {
        HStack(spacing: 10) {
          DesignIcon("git-commit-horizontal", size: 16)
          Text("New commits since you opened this").frame(maxWidth: .infinity, alignment: .leading)
          Button(action: refresh) {
            Text("Refresh").shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.fg)
              .padding(.horizontal, 14).frame(minHeight: 36).overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
          }
          .buttonStyle(.plain)
        }
        .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.warn)
      }
      if !comments.isEmpty {
        VStack(alignment: .leading, spacing: 6) {
          Text(comments.count == 1 ? String(localized: "1 comment in this review") : String(localized: "\(comments.count) comments in this review"))
            .shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2)
          VStack(spacing: 0) {
            ForEach(comments, id: \.id) { comment($0) }
          }
          .clipShape(RoundedRectangle(cornerRadius: 14))
          .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.line, lineWidth: 1) }
        }
      }
      Button { send(choice, message) } label: {
        Group {
          if sending {
            Spinner(size: 18, color: ready ? .white : SH.fg3)
          } else {
            Text(comments.isEmpty ? String(localized: "Submit review")
              : comments.count == 1 ? String(localized: "Submit review · 1 comment") : String(localized: "Submit review · \(comments.count) comments"))
          }
        }
        .shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(ready ? .white : SH.fg3)
        .frame(maxWidth: .infinity, minHeight: 52).background(ready ? SH.brand : SH.pill, in: Capsule())
      }
      .buttonStyle(.plain).disabled(!ready)
    }
  }

  private var choices: [HostingReview] {
    // The host refuses a verdict on your own pull request's changes.
    request.isMine ? [.comment] : request.provider == "GITLAB" ? [.comment, .approve] : HostingReview.allCases
  }

  private func row(_ review: HostingReview, on: Bool) -> some View {
    let (title, icon, color) = switch review {
    case .comment: (String(localized: "Comment"), "message-square", SH.fg2)
    case .approve: (String(localized: "Approve"), "circle-check", SH.ok)
    case .requestChanges: (String(localized: "Request changes"), "circle-alert", SH.bad)
    }
    return Button { choice = review } label: {
      HStack(spacing: 12) {
        DesignIcon(icon, size: 19).foregroundStyle(color)
        Text(title).shFont(16.5, 21, relativeTo: .callout).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
        if on {
          DesignIcon("check", size: 19).foregroundStyle(SH.brandText)
        }
      }
      .padding(.horizontal, 14).frame(minHeight: 52)
      .background(SH.surface)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(title).accessibilityAddTraits(on ? .isSelected : [])
  }

  /// A comment in the review: its severity, place and title, the whole of it on a tap, and ✕ to take it out.
  private func comment(_ finding: ReadPRFinding) -> some View {
    let open = opened.contains(finding.id)
    let place = finding.path.map { path in PullRequestScreen.place(path, line: finding.startLine, among: comments.compactMap(\.path)) }
    return HStack(alignment: .top, spacing: 4) {
      Button {
        if open {
          opened.remove(finding.id)
        } else {
          opened.insert(finding.id)
        }
      } label: {
        VStack(alignment: .leading, spacing: 3) {
          HStack(spacing: 6) {
            SeverityTag(severity: (finding.severity ?? "low").lowercased())
            if let place {
              Text(verbatim: place).shFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(SH.fg2).lineLimit(1)
            }
          }
          Text(FindingSection.inline(finding.title)).shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(open ? nil : 2)
          if open {
            Text(FindingSection.inline(finding.body)).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
          }
        }
        .padding(.leading, 12).padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      Button { remove(finding) } label: {
        DesignIcon("x", size: 17).foregroundStyle(SH.fg2).frame(width: 44, height: 44)
      }
      .buttonStyle(.plain).padding(.top, 4).accessibilityLabel("Remove from review")
    }
    .background(SH.surface)
    .overlay(alignment: .top) { Rectangle().fill(SH.line).frame(height: 0.5) }
  }

  private func send(_ choice: HostingReview, _ message: String) {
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
