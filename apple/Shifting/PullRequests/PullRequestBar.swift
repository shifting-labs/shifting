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
    VStack(alignment: .leading, spacing: 8) {
      if let composing {
        if case let .reply(target) = composing {
          HStack(spacing: 6) {
            DesignIcon("corner-up-left", size: 12)
            Text(verbatim: [String(localized: "Reply to \(target.to)"), target.place].filter { !$0.isEmpty }.joined(separator: " · ")).lineLimit(1)
          }
          .slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
          .padding(.horizontal, 8).padding(.top, 4)
        }
        if let typed = CommentSheet.mention(draft), case let matches = people.filter({ $0.lowercased().hasPrefix(typed.lowercased()) }), !matches.isEmpty {
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
              ForEach(matches.prefix(8), id: \.self) { name in
                Button { draft = CommentSheet.mentioning(name, in: draft) } label: {
                  HStack(spacing: 8) {
                    Avatar(repository: request.repository, login: name, size: 24)
                    Text(name)
                  }
                }
                .buttonStyle(SlateButtonStyle(kind: .outline))
              }
            }
            .padding(.vertical, 2)
          }
          .accessibilityLabel("Mention")
        }
        writing(composing)
      } else {
        idle
      }
    }
    .slateBar()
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
    HStack(spacing: 8) {
      // One container, not a Group: a Group gives each child its own TalkHold, so the panel replacing the field ends the hold.
      ZStack(alignment: .leading) {
        if talk.target == talkTarget {
          TalkPanel(verb: "Writing", now: "Write")
        } else {
          Text("Add a comment").slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      .padding(.horizontal, 12)
      .slateField()
      .contentShape(Rectangle())
      // A tap types; a hold talks, and the words wait in the composer to send.
      .modifier(TalkHold(target: talkTarget, delay: .milliseconds(450), sends: false, tap: { open("") }, send: open, edit: open))
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("Add a comment, or press and hold to talk")
      .accessibilityAddTraits(.isButton)
      .accessibilityAction { open("") }
      if let review {
        if review.approved {
          HStack(spacing: 8) {
            DesignIcon("circle-check", size: 16).foregroundStyle(Slate.successText)
            Text("Approved")
          }
          .slateText(.ui).foregroundStyle(Slate.foreground).padding(.horizontal, 8).frame(minHeight: 44)
        } else {
          Button(action: review.open) {
            HStack(spacing: 8) {
              DesignIcon("eye", size: 16)
              Text("Review").lineLimit(1)
              if review.count > 0 {
                Text(verbatim: "\(review.count)").font(SlateText.caption.font).monospacedDigit()
              }
            }
          }
          .buttonStyle(SlateButtonStyle()).fixedSize()
          .accessibilityShowsLargeContentViewer()
          .accessibilityLabel(review.count > 0 ? String(localized: "Review, \(review.count) in your review") : String(localized: "Review"))
        }
      }
      if let aiReview {
        Button(action: aiReview) {
          HStack(spacing: 8) {
            DesignIcon("sparkles", size: 16).foregroundStyle(Slate.brandText)
            Text("AI review").lineLimit(1)
          }
        }
        .buttonStyle(SlateButtonStyle(kind: .outline)).fixedSize()
        .accessibilityShowsLargeContentViewer()
      }
      SlateIconButton(icon: "ellipsis", label: String(localized: "More actions"), action: more)
    }
    // One row: its words stop growing before they crowd out the field.
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
  }

  private func writing(_ composing: PullRequestCompose) -> some View {
    let ready = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !posting
    let prompt = if case .reply = composing {
      String(localized: "Reply")
    } else {
      String(localized: "Add a comment")
    }
    return HStack(alignment: .bottom, spacing: 0) {
      SlateIconButton(icon: "x", color: Slate.mutedForeground, label: String(localized: "Cancel")) {
        self.composing = nil
        draft = ""
      }
      TextField(prompt, text: $draft, prompt: Text(prompt).foregroundStyle(Slate.mutedForeground), axis: .vertical)
        .lineLimit(1 ... 8)
        .slateText(.muted).foregroundStyle(Slate.foreground)
        .padding(.vertical, 8)
        .focused($focused)
        .accessibilityLabel(prompt)
        .measuredOnce()
        .padding(.horizontal, 12)
        .slateField()
      SlateIconButton(icon: "at-sign", color: Slate.mutedForeground, label: String(localized: "Mention someone")) {
        draft += draft.isEmpty || draft.hasSuffix(" ") || draft.hasSuffix("\n") ? "@" : " @"
      }
      Button(action: post) {
        if posting {
          Spinner(size: 20, color: Slate.primaryForeground)
        } else {
          DesignIcon("arrow-up", size: 20)
        }
      }
      .buttonStyle(SlateButtonStyle(icon: true)).disabled(!ready)
      .accessibilityLabel("Post")
    }
  }

  private var talkTarget: String {
    "pr-comment:\(request.scopedID)"
  }

  private func open(_ words: String) {
    draft = words
    composing = .comment
  }
}
