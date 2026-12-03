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

/// What the pull request's composer writes: a comment on it, or a reply in a line comment's thread.
enum PullRequestCompose: Equatable {
  case comment
  case reply(ReplyTarget)
}

/// The pull request's one floating bar: the comment field, which a hold turns into talking, Review with the count of findings in
/// your review, AI review while there is no private review, and ···. Typing turns it into the one-line composer above the
/// keyboard: ✕, the field, @ and send, with the reply's target and the people to mention above them.
struct PullRequestBar: View {
  @Environment(Shell.self) private var shell
  @Environment(Talk.self) private var talk
  let request: PullRequestSummary
  @Binding var composing: PullRequestCompose?
  @Binding var draft: String
  /// The conversation's people, to mention.
  let people: [String]
  /// Review, with how many findings wait in your review; nil hides it. Approved shows once approved.
  let review: (count: Int, approved: Bool, open: () -> Void)?
  /// Starts a private review; nil while there is one.
  let aiReview: (() -> Void)?
  let more: () -> Void
  let posting: Bool
  let post: () -> Void
  @FocusState private var focused: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      if let composing {
        if case let .reply(target) = composing {
          HStack(spacing: 6) {
            DesignIcon("corner-up-left", size: 13)
            Text(verbatim: [String(localized: "Reply to \(target.to)"), target.place].filter { !$0.isEmpty }.joined(separator: " · ")).lineLimit(1)
          }
          .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
          .padding(.leading, 12).padding(.trailing, 4).padding(.top, 2)
        }
        if let typed = CommentSheet.mention(draft), case let matches = people.filter({ $0.lowercased().hasPrefix(typed.lowercased()) }), !matches.isEmpty {
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
              ForEach(matches.prefix(8), id: \.self) { name in
                Button { draft = CommentSheet.mentioning(name, in: draft) } label: {
                  HStack(spacing: 6) {
                    Avatar(repository: request.repository, login: name, size: 28)
                    Text(name).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
                  }
                  .padding(.leading, 4).padding(.trailing, 12).frame(minHeight: 36)
                  .background(SH.surface, in: Capsule())
                  .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
                }
                .buttonStyle(.plain)
              }
            }
            .padding(.horizontal, 4)
          }
          .accessibilityLabel("Mention")
        }
        writing(composing)
      } else {
        idle
      }
    }
    .padding(4)
    .glass(in: RoundedRectangle(cornerRadius: 26))
    .padding(.horizontal, 12).padding(.bottom, shell.keyboardVisible ? 8 : 28)
    .frame(maxHeight: .infinity, alignment: .bottom)
    .ignoresSafeArea(.container, edges: .bottom)
    .onChange(of: composing) { _, now in focused = now != nil }
    .onChange(of: focused) { _, now in
      if now {
        shell.editingField = "pr-comment:\(request.scopedID)"
      }
    }
  }

  private var idle: some View {
    HStack(spacing: 6) {
      Group {
        if talk.target == talkTarget {
          TalkPanel(verb: "Writing", now: "Write")
        } else {
          Text("Add a comment").shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg3).lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      .padding(.horizontal, 14).frame(maxWidth: .infinity, minHeight: 40)
      .background(SH.pill, in: Capsule())
      .contentShape(Capsule())
      // A tap types; a hold talks, and the words wait in the composer to send.
      .modifier(TalkHold(target: talkTarget, delay: .milliseconds(450), sends: false, tap: { open("") }, send: open, edit: open))
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("Add a comment, or press and hold to talk")
      .accessibilityAddTraits(.isButton)
      .accessibilityAction { open("") }
      if let review {
        if review.approved {
          Label { Text("Approved") } icon: { DesignIcon("circle-check", size: 16) }
            .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.ok)
            .padding(.horizontal, 14).frame(minHeight: 40).background(SH.okTint, in: Capsule())
        } else {
          Button(action: review.open) {
            HStack(spacing: 6) {
              DesignIcon("file-check", size: 16)
              Text("Review")
              if review.count > 0 {
                Text(verbatim: "\(review.count)").shFont(12, 18, relativeTo: .caption).monospacedDigit()
                  .padding(.horizontal, 5).frame(minWidth: 18, minHeight: 18).background(.white.opacity(0.24), in: Capsule())
              }
            }
            .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(.white).lineLimit(1)
            .padding(.horizontal, 14).frame(minHeight: 40).background(SH.primary, in: Capsule())
          }
          .buttonStyle(.plain)
          .accessibilityLabel(review.count > 0 ? String(localized: "Review, \(review.count) in your review") : String(localized: "Review"))
        }
      }
      if let aiReview {
        Button(action: aiReview) {
          HStack(spacing: 6) {
            DesignIcon("sparkles", size: 17)
            Text("AI review")
          }
          .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1)
          .padding(.horizontal, 14).frame(minHeight: 40).background(SH.surface, in: Capsule())
          .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
        }
        .buttonStyle(.plain)
      }
      Button(action: more) {
        DesignIcon("ellipsis", size: 20).foregroundStyle(SH.fg).frame(width: 36, height: 36).contentShape(Rectangle())
      }
      .buttonStyle(.plain).accessibilityLabel("More actions")
    }
  }

  private func writing(_ composing: PullRequestCompose) -> some View {
    let ready = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !posting
    let prompt = if case .reply = composing {
      String(localized: "Reply")
    } else {
      String(localized: "Add a comment")
    }
    return HStack(alignment: .bottom, spacing: 2) {
      Button {
        self.composing = nil
        draft = ""
      } label: {
        DesignIcon("x", size: 18).foregroundStyle(SH.fg2).frame(width: 40, height: 40)
      }
      .buttonStyle(.plain).accessibilityLabel("Cancel")
      TextField(prompt, text: $draft, prompt: Text(prompt).foregroundStyle(SH.fg3), axis: .vertical)
        .lineLimit(1 ... 8)
        .shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
        .padding(.horizontal, 4).padding(.vertical, 10)
        .focused($focused)
        .accessibilityLabel(prompt)
        .measuredOnce()
      Button {
        draft += draft.isEmpty || draft.hasSuffix(" ") || draft.hasSuffix("\n") ? "@" : " @"
      } label: {
        DesignIcon("at-sign", size: 18).foregroundStyle(SH.fg2).frame(width: 40, height: 40)
      }
      .buttonStyle(.plain).accessibilityLabel("Mention someone")
      Button(action: post) {
        Group {
          if posting {
            Spinner(size: 16, color: ready ? SH.inverse : SH.fg3)
          } else {
            DesignIcon("arrow-up", size: 18)
          }
        }
        .foregroundStyle(ready ? SH.inverse : SH.fg3)
        .frame(width: 38, height: 38).background(ready ? SH.fg : SH.pill, in: Circle())
      }
      .buttonStyle(.plain).disabled(!ready)
      .accessibilityLabel("Post")
      .padding(.bottom, 1)
    }
    .padding(.horizontal, 2).frame(minHeight: 48)
  }

  private var talkTarget: String {
    "pr-comment:\(request.scopedID)"
  }

  private func open(_ words: String) {
    draft = words
    composing = .comment
  }
}
