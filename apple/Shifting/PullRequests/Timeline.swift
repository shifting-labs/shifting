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

/// Who a reply answers and on which line, for the line above the composer.
struct ReplyTarget: Equatable {
  /// GitHub's id for the thread.
  let thread: String
  let to: String
  let place: String
}

/// The pull request's timeline as GitHub's app draws it: events and review verdicts as lines on a rail, comments and each line
/// comment as cards the rail passes behind. More than 8 entries keep the first and the latest 6, the rest behind
/// "Load N more items".
struct PullRequestTimeline: View {
  let events: [ReadPREvent]
  let base: String
  let request: PullRequestSummary
  /// Who opened the pull request, badged Author.
  var author = ""
  /// Every file the conversation names, so a short file name gains its folder when two share it.
  var paths: [String] = []
  /// Opens a review comment's file at its line.
  var openThread: ((ReadPRThread) -> Void)?

  /// Opens the composer for a reply, with any words already spoken.
  var reply: ((ReplyTarget, String) -> Void)?
  @State private var unfolded = false

  enum Row {
    case event(ReadPREvent, reviewers: [String])
    case review(ReadPREvent)
    case comment(ReadPREvent)
    case thread(ReadPREvent)
    case gap(Int)

    var id: Int64 {
      switch self {
      case let .event(event, _), let .review(event), let .comment(event), let .thread(event): event.id
      case .gap: -1
      }
    }
  }

  var body: some View {
    let all = Self.rows(events)
    let rows = !unfolded && all.count > 8 ? [all[0], .gap(all.count - 7)] + all.suffix(6) : all
    VStack(alignment: .leading, spacing: 0) {
      ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
        content(row)
          .padding(.vertical, 8)
          .frame(maxWidth: .infinity, alignment: .leading)
          .background(alignment: .topLeading) { rail(first: index == 0, last: index == rows.count - 1) }
      }
    }
  }

  /// The rail through the marks, from the centre of the first to the centre of the last; sections cover it.
  private func rail(first: Bool, last: Bool) -> some View {
    GeometryReader { geometry in
      let top: CGFloat = first ? 18 : 0
      Rectangle().fill(Slate.border)
        .frame(width: 1, height: max(0, (last ? 18 : geometry.size.height) - top))
        .offset(x: 13.5, y: top)
    }
  }

  /// Each review's line comments follow it as their own sections; back-to-back review requests read as one line. A review that
  /// only comments, with words, reads as a comment.
  static func rows(_ events: [ReadPREvent]) -> [Row] {
    let reviews = Set(events.filter(isReview).compactMap(\.review))
    return grouped(events).flatMap { event, reviewers -> [Row] in
      if isReview(event) {
        let head: Row = event.event == "commented" && hasWords(event) ? .comment(event) : .review(event)
        return [head] + events.filter { $0.event == "review_comment" && $0.review == event.review }.map(Row.thread)
      }
      if event.event == "review_comment" {
        return event.review.map(reviews.contains) == true ? [] : [.thread(event)]
      }
      return comment(event) != nil ? [.comment(event)] : [.event(event, reviewers: reviewers)]
    }
  }

  @ViewBuilder private func content(_ row: Row) -> some View {
    switch row {
    case let .event(event, reviewers):
      line(event, look: look(event, reviewers: reviewers))
    case let .review(event):
      // The verdict on the rail, then its words as a comment card, as GitHub draws a review.
      VStack(alignment: .leading, spacing: 16) {
        line(event, look: look(event, reviewers: []))
        if Self.hasWords(event) {
          CommentSection(event: event, request: request, author: author, time: time(event))
        }
      }
    case let .comment(event):
      CommentSection(event: event, request: request, author: author, time: time(event), link: event.url.flatMap(URL.init(string:)))
    case let .thread(event):
      ThreadCard(event: event, request: request, time: time(event), paths: paths, openThread: openThread, reply: reply)
    case let .gap(count):
      Button { withAnimation(.easeOut(duration: 0.2)) { unfolded = true } } label: {
        Text(count == 1 ? String(localized: "Load 1 more item") : String(localized: "Load \(count) more items"))
      }
      .buttonStyle(SlateButtonStyle(kind: .outline))
      .frame(maxWidth: .infinity, minHeight: 52)
      .background(Slate.background)
    }
  }

  /// An event as one line beside its mark: who did what, and when.
  private func line(_ event: ReadPREvent, look: (icon: String, color: Color, text: String)) -> some View {
    HStack(alignment: .top, spacing: 12) {
      mark(look, merged: event.event == "merged")
      words(event, look: look)
    }
  }

  private func mark(_ look: (icon: String, color: Color, text: String), merged: Bool) -> some View {
    // A merge is filled in, as on GitHub; other marks sit on the page's own color over the rail.
    DesignIcon(look.icon, size: 16).foregroundStyle(merged ? .white : look.color)
      .frame(width: 28, height: 28).background(merged ? Slate.merged : Slate.background, in: Circle())
  }

  /// "riley requested changes · 20h"; its color is the mark's alone.
  private func words(_ event: ReadPREvent, look: (icon: String, color: Color, text: String)) -> some View {
    HStack(alignment: .top, spacing: 8) {
      if let actor = event.actor {
        Avatar(repository: request.repository, login: actor, size: 24).padding(.top, 2)
      }
      (Text(event.actor ?? "").font(SlateText.ui.font).foregroundColor(Slate.foreground) + Text(verbatim: " \(look.text) · \(time(event))"))
        .slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.top, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .frame(minHeight: 28, alignment: .top)
    .accessibilityElement(children: .combine)
  }

  /// A review's own entry, which its line comments point back to.
  static func isReview(_ event: ReadPREvent) -> Bool {
    event.review != nil && event.review == event.subject
  }

  static func hasWords(_ event: ReadPREvent) -> Bool {
    !event.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
  }

  static func comment(_ event: ReadPREvent) -> String? {
    if event.event == "review_comment" {
      return event.thread?.comments.first?.body
    }
    return ["commented"].contains(event.event) && !event.body.isEmpty && !isReview(event) ? event.body : nil
  }

  private func time(_ event: ReadPREvent) -> String {
    event.at.map { Feed.age(Date(milliseconds: $0)) } ?? ""
  }

  private func look(_ event: ReadPREvent, reviewers: [String]) -> (icon: String, color: Color, text: String) {
    switch event.event {
    case "committed":
      let count = Int(event.body) ?? 1
      return ("git-commit-horizontal", Slate.mutedForeground, count == 1 ? String(localized: "added 1 commit") : String(localized: "added \(count) commits"))
    case "opened": return ("git-pull-request", Slate.successText, String(localized: "opened this"))
    case "approved": return ("circle-check", Slate.successText, String(localized: "approved"))
    case "changes_requested": return ("circle-alert", Slate.destructive, String(localized: "requested changes"))
    case "review_requested": return ("eye", Slate.mutedForeground, Self.requested(reviewers))
    case "merged": return ("git-merge", Slate.mergedText, String(localized: "merged into \(base)"))
    case "closed": return ("git-pull-request-closed", Slate.destructive, String(localized: "closed this"))
    case "reopened": return ("git-pull-request", Slate.successText, String(localized: "reopened this"))
    case "commented": return ("message-square", Slate.mutedForeground, String(localized: "commented"))
    default: return ("message-square", Slate.mutedForeground, event.body.isEmpty ? String(localized: "updated this") : event.body)
    }
  }
}

extension PullRequestTimeline {
  /// GitHub's author association in words; none for someone outside the repository.
  static func association(_ value: String?) -> String? {
    switch value {
    case "OWNER": String(localized: "Owner")
    case "MEMBER": String(localized: "Member")
    case "COLLABORATOR": String(localized: "Collaborator")
    case "CONTRIBUTOR": String(localized: "Contributor")
    case "FIRST_TIME_CONTRIBUTOR", "FIRST_TIMER": String(localized: "First-time contributor")
    default: nil
    }
  }

  /// Back-to-back review requests by one person within five minutes read as one line naming everyone asked, as on the host.
  static func grouped(_ events: [ReadPREvent]) -> [(event: ReadPREvent, reviewers: [String])] {
    var rows: [(event: ReadPREvent, reviewers: [String])] = []
    var previous: ReadPREvent?
    for event in events {
      defer { previous = event }
      let asked = event.event == "review_requested" && !event.body.isEmpty ? [event.body] : []
      if event.event == "review_requested", let previous, previous.event == event.event, previous.actor == event.actor,
         let then = previous.at, let now = event.at, (0 ... 300_000).contains(now - then), !rows.isEmpty
      {
        rows[rows.count - 1].reviewers += asked
      } else {
        rows.append((event, asked))
      }
    }
    return rows
  }

  /// "requested a review from alex, kim and 2 other reviewers".
  static func requested(_ reviewers: [String]) -> String {
    let names = Array(Set(reviewers)).sorted { $0.localizedCompare($1) == .orderedAscending }
    guard !names.isEmpty else { return String(localized: "requested a review") }
    let others = names.count - 3
    let shown = others > 0 ? Array(names.prefix(3)) + [others == 1 ? String(localized: "1 other reviewer") : String(localized: "\(others) other reviewers")] : names
    return String(localized: "requested a review from \(ListFormatter.localizedString(byJoining: shown))")
  }
}

extension View {
  /// Takes the drawn `width` × `height` in its row while a control 44 points each way keeps its whole tap and VoiceOver area,
  /// reaching past the drawing evenly; the design draws some controls smaller than a finger.
  func drawnAt(width: CGFloat = 44, height: CGFloat = 44) -> some View {
    padding(.horizontal, (width - 44) / 2).padding(.vertical, (height - 44) / 2)
  }
}

/// The chevron that folds a card to its header and opens it again.
struct CardFold: View {
  @Binding var folded: Bool
  /// What it folds, as VoiceOver names it, such as "comment".
  let what: String

  var body: some View {
    SlateIconButton(icon: folded ? "chevron-down" : "chevron-up", size: 16, color: Slate.mutedForeground,
                    label: folded ? String(localized: "Unfold \(what)") : String(localized: "Fold \(what)"))
    {
      withAnimation(.easeOut(duration: 0.2)) { folded.toggle() }
    }
  }
}

/// A comment as a card: the face, name, age and the author's badges with ··· and the fold beside them, the text, then its
/// reactions. A bot has a square face and a "bot" badge.
struct CommentSection: View {
  @Environment(Shell.self) private var shell
  let event: ReadPREvent
  let request: PullRequestSummary
  let author: String
  let time: String
  /// The comment on its host's page, for Copy link and Open on GitHub.
  var link: URL?
  @State private var folded = false

  var body: some View {
    let actor = event.actor ?? "?"
    let bot = event.bot == true
    let badges = [bot ? String(localized: "bot") : nil, !author.isEmpty && actor.caseInsensitiveCompare(author) == .orderedSame ? String(localized: "Author") : nil,
                  bot ? nil : PullRequestTimeline.association(event.association)].compactMap(\.self)
    let text = PullRequestTimeline.comment(event) ?? event.body
    SlateCard {
      HStack(spacing: 8) {
        if bot {
          DesignIcon("bot", size: 16).foregroundStyle(Slate.foreground).frame(width: 32, height: 32).background(Slate.muted, in: Circle())
        } else {
          Avatar(repository: request.repository, login: actor, size: 32)
        }
        VStack(alignment: .leading, spacing: 4) {
          (Text(actor).font(SlateText.ui.font).foregroundColor(Slate.foreground) + Text(verbatim: " · \(time)"))
            .slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
          if !badges.isEmpty {
            FlowRow(spacing: 4, lineSpacing: 4) {
              ForEach(badges, id: \.self) { SlateBadge(text: $0) }
            }
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Menu {
          Button { UIPasteboard.general.string = text } label: { Label { Text("Copy text") } icon: { DesignIcon("copy", size: 16) } }
          if let link {
            Button { UIPasteboard.general.url = link } label: { Label { Text("Copy link") } icon: { DesignIcon("link", size: 16) } }
            Button { shell.openOutside(link) } label: { Label { Text("Open on GitHub") } icon: { DesignIcon("arrow-up-right", size: 16) } }
          }
        } label: {
          DesignIcon("ellipsis", size: 20).foregroundStyle(Slate.mutedForeground).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("More")
        CardFold(folded: $folded, what: String(localized: "comment"))
      }
      .padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 8)
      .slateCardHeader(divider: !folded)
      .accessibilityElement(children: .contain)
      if !folded {
        VStack(alignment: .leading, spacing: 16) {
          BotFold(bot: bot) {
            Prose(text: text, repository: request.repository)
          }
          if !bot, let subject = event.subject {
            ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
          }
        }
        .padding(16)
      }
    }
  }
}

/// The last lines of a diff: the line number, the sign, then the code, which wraps under itself.
struct HunkRows: View {
  let lines: [PatchView.Line]

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      ForEach(lines.indices, id: \.self) { SlateDiffLine(line: lines[$0]) }
    }
    .padding(.vertical, 4)
    .accessibilityElement(children: .combine)
  }
}

/// A diff line: green when added, red when removed, the tint taking in the line number, with no sign. A tinted line's number
/// uses the code's color, as the muted one is too faint on the tint. A line with review threads counts them at its end, filled
/// while they show, and is at least 44 points tall, as a tap on it shows or hides them.
struct SlateDiffLine: View {
  let line: PatchView.Line
  var threads = 0
  var open = false
  /// Off for a comment's `diff` block, which has no line numbers.
  var numbered = true
  /// Four digits at any text size.
  @ScaledMetric(relativeTo: .caption) private var gutter: CGFloat = 32

  var body: some View {
    let changed = line.kind == .added || line.kind == .removed
    HStack(alignment: .top, spacing: 0) {
      if numbered {
        Text(line.number.map(String.init) ?? "").foregroundStyle(changed ? Slate.foreground : Slate.mutedForeground)
          .lineLimit(1).frame(width: gutter, alignment: .trailing).padding(.trailing, 12)
      }
      Text(verbatim: line.text).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        .padding(.leading, numbered ? 0 : 12).padding(.trailing, 12)
      if threads > 0 {
        HStack(spacing: 3) {
          DesignIcon("message-square", size: 12)
          Text(verbatim: "\(threads)")
        }
        .slateText(.caption).foregroundStyle(open ? Slate.primaryForeground : Slate.secondaryForeground)
        .padding(.horizontal, 6).frame(minHeight: 20)
        .background(open ? Slate.primary : Slate.secondary, in: Capsule())
        .padding(.trailing, 12)
      }
    }
    // The line height's space is inside the tint, so tinted lines meet.
    .slateText(.diff)
    .frame(minHeight: threads > 0 ? 44 : nil)
    .background(line.kind == .added ? Slate.addedLine : line.kind == .removed ? Slate.removedLine : .clear)
    .fixedSize(horizontal: false, vertical: true)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(PatchView.spoken(line) + (threads > 0 ? ", " + String(localized: "has review comments") : ""))
  }
}

/// A line comment as its own card: the short place, which opens the file at that line, Outdated when the line moved, and the
/// fold; the last 4 lines of the diff; the comments, the middle ones folded when there are more than 3; then reactions, Reply
/// and the ✓ that resolves it. A resolved one starts folded to a line; any folds and opens with a tap.
struct ThreadCard: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let event: ReadPREvent
  let request: PullRequestSummary
  let time: String
  let paths: [String]
  let openThread: ((ReadPRThread) -> Void)?
  let reply: ((ReplyTarget, String) -> Void)?
  /// Open or folded by a tap; until then, open while unresolved.
  @State private var opened: Bool?
  /// What a tap just made it, until the conversation is read again.
  @State private var resolvedNow: Bool?
  @State private var sending = false
  @State private var failed = false
  @State private var allReplies = false

  var body: some View {
    let thread = event.thread
    let resolved = resolvedNow ?? thread?.resolved ?? false
    // An outdated one has no line now, so it names the line it was written on, as its hunk's numbers do.
    let line = thread.flatMap { $0.line ?? $0.originalLine }
    let path = thread?.path ?? ""
    let place = PullRequestScreen.place(path, line: line, among: paths)
    let full = String(localized: "Conversation on \(path)") + (line.map { String(localized: ", line \($0)") } ?? "")
    Group {
      if opened ?? !resolved {
        card(thread, place: place, full: full, resolved: resolved)
      } else {
        fold(place: place, full: full, resolved: resolved)
      }
    }
    .onChange(of: thread?.resolved) { resolvedNow = nil }
  }

  private func fold(place: String, full: String, resolved: Bool) -> some View {
    SlateCard {
      Button { opened = true } label: {
        HStack(spacing: 8) {
          DesignIcon(resolved ? "circle-check" : "message-square", size: 16).foregroundStyle(resolved ? Slate.successText : Slate.mutedForeground)
          ((resolved ? Text("Resolved · ") : Text(verbatim: "")) + Text(verbatim: place).font(SlateText.caption.monospaced.font))
            .foregroundStyle(Slate.mutedForeground).lineLimit(1).truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
          DesignIcon("chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
        }
        .slateText(.muted)
        .padding(.horizontal, 16).frame(minHeight: 52)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      // The short name shows; VoiceOver reads the full path.
      .accessibilityLabel(resolved ? String(localized: "Resolved · \(full)") : full)
      .accessibilityHint(resolved ? "Shows the resolved conversation" : "Shows the conversation")
    }
  }

  private func card(_ thread: ReadPRThread?, place: String, full: String, resolved: Bool) -> some View {
    let comments = thread?.comments ?? []
    let shown = allReplies || comments.count <= 3 ? comments : [comments[0], comments[comments.count - 1]]
    let hidden = comments.count - shown.count
    return SlateCard {
      HStack(spacing: 8) {
        Button { thread.map { openThread?($0) } } label: {
          HStack(spacing: 8) {
            DesignIcon("file-code", size: 16).foregroundStyle(Slate.mutedForeground)
            Text(verbatim: place).slateText(.caption.monospaced).foregroundStyle(Slate.foreground).lineLimit(1).truncationMode(.middle)
          }
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(full)
        .accessibilityHint("Opens the file at this line")
        if thread?.outdated == true {
          SlateBadge(text: String(localized: "Outdated"))
        }
        SlateIconButton(icon: "chevron-up", size: 16, color: Slate.mutedForeground, label: String(localized: "Fold")) { opened = false }
      }
      .padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 4)
      .slateCardHeader()
      if let hunk = thread?.hunk {
        HunkRows(lines: PatchView.tail(hunk))
        SlateDivider()
      }
      VStack(alignment: .leading, spacing: 12) {
        ForEach(Array(shown.enumerated()), id: \.offset) { index, comment in
          if index == 1, hidden > 0 {
            Button { allReplies = true } label: {
              HStack(spacing: 8) {
                DesignIcon("unfold-vertical", size: 16)
                Text(hidden == 1 ? String(localized: "1 more reply") : String(localized: "\(hidden) more replies"))
              }
            }
            .buttonStyle(SlateButtonStyle(kind: .ghost)).padding(.leading, -16)
          }
          ThreadComment(comment: comment, repository: request.repository, time: comment.at.map { Feed.age(Date(milliseconds: $0)) } ?? (index == 0 ? time : ""),
                        replaced: thread?.replaced)
        }
        if allReplies, comments.count > 3 {
          Button { allReplies = false } label: {
            HStack(spacing: 8) {
              DesignIcon("fold-vertical", size: 16)
              Text("Fold replies")
            }
          }
          .buttonStyle(SlateButtonStyle(kind: .ghost)).padding(.leading, -16)
        }
        if let subject = event.subject {
          ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
        }
        if failed {
          Label { Text(resolved ? "Not unresolved on GitHub" : "Not resolved on GitHub") } icon: { DesignIcon("circle-alert", size: 16) }
            .slateText(.muted).foregroundStyle(Slate.destructive)
        }
        HStack(spacing: 4) {
          if let id = thread?.id, let reply {
            let target = ReplyTarget(thread: id, to: comments.first?.actor ?? "", place: place)
            Text("Reply").slateText(.muted).foregroundStyle(Slate.mutedForeground)
              .padding(.leading, 36)
              .overlay(alignment: .leading) { DesignIcon("corner-up-left", size: 16).foregroundStyle(Slate.mutedForeground).padding(.leading, 12) }
              .slateField()
              .contentShape(Rectangle())
              // A tap types the reply; a hold talks it, and the words wait in the composer.
              .modifier(TalkHold(target: "reply:\(id)", delay: .milliseconds(450), sends: false, tap: { reply(target, "") }, send: { reply(target, $0) }, edit: { reply(target, $0) }))
              .accessibilityElement(children: .ignore)
              .accessibilityLabel("Reply, or press and hold to talk")
              .accessibilityAddTraits(.isButton)
              .accessibilityAction { reply(target, "") }
          } else {
            Spacer(minLength: 0)
          }
          if let id = thread?.id, thread?.canResolve == true {
            resolveButton(id, resolved: resolved).padding(.trailing, -12)
          }
        }
      }
      .padding(16)
    }
    .accessibilityElement(children: .contain)
    .accessibilityLabel(full)
  }

  /// GitHub's Resolve conversation, or Unresolve once resolved, as a ✓ or ↺; it acts on the tap with this iPhone's sign-in.
  /// Done folds it; failed keeps it open with a red line, ready to try again.
  private func resolveButton(_ id: String, resolved: Bool) -> some View {
    Button {
      sending = true
      failed = false
      Task {
        if await PullRequestScreen.resolve(id, resolved: !resolved, request: request, sync: sync, store: store, overlays: overlays) {
          overlays.show(toast: resolved ? String(localized: "Conversation unresolved") : String(localized: "Conversation resolved"))
          resolvedNow = !resolved
          opened = nil
        } else if !store.isPreview {
          failed = true
          overlays.show(toast: resolved ? String(localized: "Couldn’t unresolve on GitHub") : String(localized: "Couldn’t resolve on GitHub"))
        }
        sending = false
      }
    } label: {
      Group {
        if sending {
          Spinner(size: 20, color: Slate.mutedForeground)
        } else {
          DesignIcon(resolved ? "rotate-ccw" : "check", size: 20)
        }
      }
    }
    .buttonStyle(SlateButtonStyle(kind: .ghost, icon: true)).disabled(sending)
    .accessibilityLabel(sending ? (resolved ? String(localized: "Unresolving…") : String(localized: "Resolving…"))
      : resolved ? String(localized: "Unresolve") : String(localized: "Resolve conversation"))
  }
}

/// One comment in a line-comment thread: a 24-point face with the name and age, the text across the full width under them.
struct ThreadComment: View {
  let comment: ReadPRComment
  let repository: String
  let time: String
  /// The lines a suggestion in it replaces.
  var replaced: [PatchView.Line]?
  var style = MarkdownView.Style.github

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 8) {
        Avatar(repository: repository, login: comment.actor, size: 24)
        (Text(comment.actor).font(SlateText.ui.font).foregroundColor(Slate.foreground) + Text(verbatim: time.isEmpty ? "" : " · \(time)"))
          .slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
      }
      BotFold(bot: comment.bot == true) {
        Prose(text: comment.body, repository: repository, replaced: replaced, style: style)
      }
    }
  }
}

/// A bot's words, such as a review bot's summary or finding, as a compact card: cut to a few lines with Read more until opened.
/// Anyone else's show whole.
struct BotFold<Content: View>: View {
  let bot: Bool
  @ViewBuilder var content: Content

  var body: some View {
    if bot {
      ReadMore(folded: 160, ground: Slate.card) { content }
    } else {
      content
    }
  }
}

/// GitHub's reactions under a comment: ☺+, which opens a row of the 8 reactions in place, then a chip per emoji with its count,
/// yours tinted and outlined. A tap adds or takes back yours with this iPhone's sign-in; the chip changes at once and changes
/// back if GitHub refuses.
struct ReactionRow: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(Overlays.self) private var overlays
  let subject: String
  let reactions: [HostingReaction]
  let request: PullRequestSummary
  @State private var shown: [HostingReaction]?
  @State private var picking = false

  static let emoji = ["THUMBS_UP": "👍", "THUMBS_DOWN": "👎", "LAUGH": "😄", "HOORAY": "🎉", "CONFUSED": "😕", "HEART": "❤️", "ROCKET": "🚀", "EYES": "👀"]

  var body: some View {
    let list = shown ?? reactions
    FlowRow(spacing: 8, lineSpacing: 8) {
      Button { withAnimation(.easeOut(duration: 0.16)) { picking.toggle() } } label: {
        DesignIcon("smile-plus", size: 16).foregroundStyle(Slate.foreground).frame(width: 44, height: 44)
          .overlay { Circle().strokeBorder(Slate.border, lineWidth: 1) }.contentShape(Circle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Add reaction")
      .accessibilityValue(picking ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if picking {
        HStack(spacing: 0) {
          ForEach(GitHubClient.reactionNames, id: \.self) { name in
            let mine = list.first { $0.content == name }?.mine == true
            Button {
              picking = false
              toggle(name)
            } label: {
              Text(Self.emoji[name] ?? "").font(.system(size: 20)).frame(width: 36, height: 44).contentShape(Rectangle())
                .overlay { RoundedRectangle(cornerRadius: Slate.controlRadius).strokeBorder(mine ? Slate.foreground : .clear, lineWidth: 1) }
            }
            .buttonStyle(.plain)
          }
        }
        .padding(4)
        .background {
          RoundedRectangle(cornerRadius: Slate.insetRadius).fill(Slate.popover).shadow(color: .black.opacity(0.1), radius: 3, y: 4)
        }
        .overlay { RoundedRectangle(cornerRadius: Slate.insetRadius).strokeBorder(Slate.border, lineWidth: 1) }
        .accessibilityElement(children: .contain).accessibilityLabel("Reactions")
      }
      ForEach(list, id: \.content) { reaction in
        Button { toggle(reaction.content) } label: {
          HStack(spacing: 6) {
            Text(Self.emoji[reaction.content] ?? "").font(.system(size: 16))
            Text(verbatim: "\(reaction.count)").monospacedDigit()
          }
          .slateText(.muted).foregroundStyle(Slate.foreground)
          .padding(.horizontal, 12).frame(minWidth: 44, minHeight: 44)
          .background(reaction.mine ? Slate.secondary : .clear, in: Capsule())
          .overlay { Capsule().strokeBorder(reaction.mine ? Slate.foreground : Slate.border, lineWidth: 1) }
          .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(Self.emoji[reaction.content] ?? "") \(reaction.count)\(reaction.mine ? String(localized: ", you reacted") : "")")
      }
    }
  }

  private func toggle(_ content: String) {
    if store.isPreview {
      overlays.show(toast: String(localized: "Sample data · nothing was sent"))
      return
    }
    let before = shown
    var list = shown ?? reactions
    let add = list.first { $0.content == content }?.mine != true
    if let index = list.firstIndex(where: { $0.content == content }) {
      let count = list[index].count + (add ? 1 : -1)
      if count > 0 {
        list[index] = HostingReaction(content: content, count: count, mine: add)
      } else {
        list.remove(at: index)
      }
    } else {
      list.append(HostingReaction(content: content, count: 1, mine: true))
    }
    shown = list.sorted { (GitHubClient.reactionNames.firstIndex(of: $0.content) ?? 8) < (GitHubClient.reactionNames.firstIndex(of: $1.content) ?? 8) }
    Task {
      if let failure = await sync.react(subject, content: content, add: add, number: request.number, workspaceID: request.workspaceID, macID: request.macID, store: store) {
        shown = before
        overlays.show(toast: failure)
      }
    }
  }
}

extension ReadPRThread {
  /// The new file's lines a suggestion in it replaces, from its hunk, which ends on the last of them; nil when the hunk doesn't
  /// hold them all, or on the old file's side.
  var replaced: [PatchView.Line]? {
    guard side == "RIGHT", let hunk, let end = originalLine ?? line else { return nil }
    let start = originalStartLine ?? end
    guard start <= end else { return nil }
    let lines = PatchView.lines(hunk).filter { $0.kind != .removed && $0.kind != .hunk && (start ... end).contains($0.number ?? 0) }
    guard lines.count == end - start + 1 else { return nil }
    return lines.map { PatchView.Line(kind: .removed, number: $0.number, text: $0.text) }
  }
}
