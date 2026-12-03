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

    /// A line on the rail rather than a section across the page.
    var isLine: Bool {
      switch self {
      case .event, .review: true
      default: false
      }
    }

    var isThread: Bool {
      if case .thread = self {
        return true
      }
      return false
    }
  }

  var body: some View {
    let all = Self.rows(events)
    let rows = !unfolded && all.count > 8 ? [all[0], .gap(all.count - 7)] + all.suffix(6) : all
    VStack(alignment: .leading, spacing: 0) {
      ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
        let previous = index > 0 ? rows[index - 1] : nil
        let next = index < rows.count - 1 ? rows[index + 1] : nil
        content(row)
          .padding(.top, Self.top(row, after: previous)).padding(.bottom, Self.bottom(row, before: next))
          .frame(maxWidth: .infinity, alignment: .leading)
          .background(alignment: .topLeading) { rail(first: index == 0, last: index == rows.count - 1) }
      }
    }
  }

  /// The rail through the marks, from the centre of the first to the centre of the last; sections cover it.
  private func rail(first: Bool, last: Bool) -> some View {
    GeometryReader { geometry in
      let top: CGFloat = first ? 18 : 0
      Rectangle().fill(SH.color(0xE3E3E6, 0x3A3F48))
        .frame(width: 1.5, height: max(0, (last ? 18 : geometry.size.height) - top))
        .offset(x: 13.25, y: top)
    }
  }

  /// Rows 32 points apart between events; 10 around a card; 12 between a review's line comments.
  static func top(_ row: Row, after previous: Row?) -> CGFloat {
    if row.isLine {
      return previous?.isLine == true ? 2 : 10
    }
    return row.isThread && previous?.isThread == true ? 6 : 10
  }

  static func bottom(_ row: Row, before next: Row?) -> CGFloat {
    if row.isLine {
      if case .review = row, next?.isThread == true {
        return 2
      }
      return next?.isLine == true ? 2 : 10
    }
    return row.isThread && next?.isThread == true ? 6 : 10
  }

  /// Each review's line comments follow it as their own sections; back-to-back review requests read as one line.
  static func rows(_ events: [ReadPREvent]) -> [Row] {
    let reviews = Set(events.filter(isReview).compactMap(\.review))
    return grouped(events).flatMap { event, reviewers -> [Row] in
      if isReview(event) {
        return [.review(event)] + events.filter { $0.event == "review_comment" && $0.review == event.review }.map(Row.thread)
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
      HStack(alignment: .top, spacing: 12) {
        mark(look(event, reviewers: []), merged: false)
        VStack(alignment: .leading, spacing: 6) {
          words(event, look: look(event, reviewers: []), verb: true)
          if !event.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            BotFold(bot: event.bot == true) {
              MarkdownView(text: event.body, size: 16, repository: request.repository).foregroundStyle(SH.fg).textSelection(.enabled)
            }
          }
        }
      }
    case let .comment(event):
      CommentSection(event: event, request: request, author: author, time: time(event), link: event.url.flatMap(URL.init(string:)))
    case let .thread(event):
      ThreadCard(event: event, request: request, time: time(event), paths: paths, openThread: openThread, reply: reply)
    case let .gap(count):
      Button { withAnimation(.easeOut(duration: 0.2)) { unfolded = true } } label: {
        Text(count == 1 ? String(localized: "Load 1 more item") : String(localized: "Load \(count) more items"))
          .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
          .padding(.horizontal, 18).frame(minHeight: 40)
          .background(SH.surface, in: Capsule())
          .overlay { Capsule().strokeBorder(SH.line, lineWidth: 0.5) }
          .shadow(color: .black.opacity(0.08), radius: 1.5, y: 1)
      }
      .buttonStyle(.plain)
      .frame(maxWidth: .infinity, minHeight: 52)
      .background {
        Line().stroke(SH.color(0xE3E3E6, 0x353A43), style: StrokeStyle(lineWidth: 1, dash: [3, 3])).frame(height: 1)
      }
      .background(SH.page)
      .padding(.horizontal, -16)
    }
  }

  /// An event as one line beside its mark: who did what, and when.
  private func line(_ event: ReadPREvent, look: (icon: String, color: Color, text: String)) -> some View {
    HStack(alignment: .top, spacing: 12) {
      mark(look, merged: event.event == "merged")
      words(event, look: look, verb: false)
    }
  }

  private func mark(_ look: (icon: String, color: Color, text: String), merged: Bool) -> some View {
    // A merge is filled in, as on GitHub; other marks sit on the page's own color over the rail.
    DesignIcon(look.icon, size: 16).foregroundStyle(merged ? .white : look.color)
      .frame(width: 28, height: 28).background(merged ? SH.color(0x8250DF, 0x8957E5) : SH.page, in: Circle())
  }

  /// "riley requested changes · 20h", the verb of a review in its color.
  private func words(_ event: ReadPREvent, look: (icon: String, color: Color, text: String), verb: Bool) -> some View {
    HStack(alignment: .top, spacing: 6) {
      if let actor = event.actor {
        Avatar(repository: request.repository, login: actor, size: 20).padding(.top, 4)
      }
      (Text(event.actor ?? "").fontWeight(.medium).foregroundColor(SH.fg) + Text(verbatim: " ")
        + Text(look.text).foregroundColor(verb ? look.color : SH.fg2) + Text(verbatim: " · \(time(event))"))
        .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2).padding(.top, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    .frame(minHeight: 28, alignment: .top)
    .accessibilityElement(children: .combine)
  }

  /// A review's own entry, which its line comments point back to.
  static func isReview(_ event: ReadPREvent) -> Bool {
    event.review != nil && event.review == event.subject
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
      return ("git-commit-horizontal", SH.fg2, count == 1 ? String(localized: "added 1 commit") : String(localized: "added \(count) commits"))
    case "opened": return ("git-pull-request", SH.ok, String(localized: "opened this"))
    case "approved": return ("circle-check", SH.ok, String(localized: "approved"))
    case "changes_requested": return ("circle-alert", SH.bad, String(localized: "requested changes"))
    case "review_requested": return ("eye", SH.fg2, Self.requested(reviewers))
    case "merged": return ("git-merge", SH.merged, String(localized: "merged into \(base)"))
    case "closed": return ("git-pull-request-closed", SH.bad, String(localized: "closed this"))
    case "reopened": return ("git-pull-request", SH.ok, String(localized: "reopened this"))
    case "commented": return ("message-square", SH.fg2, String(localized: "commented"))
    default: return ("message-square", SH.fg2, event.body.isEmpty ? String(localized: "updated this") : event.body)
    }
  }
}

/// A horizontal line across its frame, dashed by its stroke.
private struct Line: Shape {
  func path(in rect: CGRect) -> Path {
    Path { path in
      path.move(to: CGPoint(x: rect.minX, y: rect.midY))
      path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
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
  /// A card 6 points from the screen's edges, past the page's text: a hairline edge and a faint shadow, as the design sets
  /// comments, line comments and findings. Its content keeps 12 points inside, where a permalink's embed reaches the edges.
  func timelineCard() -> some View {
    frame(maxWidth: .infinity, alignment: .leading)
      .environment(\.snippetBleed, 12)
      .clipShape(.rect(cornerRadius: 14))
      // The shadow is the shape's alone, so the rows inside cast none.
      .background { RoundedRectangle(cornerRadius: 14).fill(SH.page).shadow(color: .black.opacity(0.05), radius: 1, y: 1) }
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.cardLine, lineWidth: 0.5) }
      .padding(.horizontal, -10)
  }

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
  var width: CGFloat = 44
  var height: CGFloat = 44

  var body: some View {
    Button { withAnimation(.easeOut(duration: 0.2)) { folded.toggle() } } label: {
      DesignIcon(folded ? "chevron-down" : "chevron-up", size: 17).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .drawnAt(width: width, height: height)
    .accessibilityLabel(folded ? String(localized: "Unfold \(what)") : String(localized: "Fold \(what)"))
  }
}

/// A comment as a card: the face, name, age and the author's badges with ··· and the fold beside them, the text, then its
/// reactions. A bot has a square face and a "bot" badge.
struct CommentSection: View {
  @Environment(\.openURL) private var openURL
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
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 10) {
        if bot {
          DesignIcon("bot", size: 18).foregroundStyle(SH.fg2).frame(width: 36, height: 36).background(SH.pill, in: RoundedRectangle(cornerRadius: 10))
        } else {
          Avatar(repository: request.repository, login: actor, size: 36)
        }
        VStack(alignment: .leading, spacing: 3) {
          (Text(actor).fontWeight(.medium).foregroundColor(SH.fg) + Text(verbatim: " · \(time)").foregroundColor(SH.fg2))
            .shFont(15, 20, relativeTo: .subheadline).lineLimit(1)
          if !badges.isEmpty {
            FlowRow(spacing: 5, lineSpacing: 5) {
              ForEach(badges, id: \.self) { Badge(text: $0) }
            }
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Menu {
          Button { UIPasteboard.general.string = text } label: { Label { Text("Copy text") } icon: { DesignIcon("copy", size: 16) } }
          if let link {
            Button { UIPasteboard.general.url = link } label: { Label { Text("Copy link") } icon: { DesignIcon("link", size: 16) } }
            Button { openURL(link) } label: { Label { Text("Open on GitHub") } icon: { DesignIcon("arrow-up-right", size: 16) } }
          }
        } label: {
          DesignIcon("ellipsis", size: 18).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("More")
        CardFold(folded: $folded, what: String(localized: "comment")).padding(.trailing, -12)
      }
      .accessibilityElement(children: .contain)
      if !folded {
        BotFold(bot: bot) {
          MarkdownView(text: text, size: 16, repository: request.repository).foregroundStyle(SH.fg).textSelection(.enabled)
        }
        if !bot, let subject = event.subject {
          ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
        }
      }
    }
    .padding(.horizontal, 12).padding(.top, 12).padding(.bottom, 14)
    .timelineCard()
  }
}

/// A small outlined badge, such as Author or Member.
struct Badge: View {
  let text: String

  var body: some View {
    Text(text).shFont(12, 18, relativeTo: .caption).foregroundStyle(SH.fg2).lineLimit(1)
      .padding(.horizontal, 7).frame(minHeight: 20)
      .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
  }
}

/// The last lines of a diff in the patch view's colors: the line number, the sign, then the code, which wraps under itself.
struct HunkRows: View {
  let lines: [PatchView.Line]

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      ForEach(lines.indices, id: \.self) { index in
        let line = lines[index]
        HStack(alignment: .top, spacing: 0) {
          Text(line.number.map(String.init) ?? "").foregroundStyle(SH.fg3).frame(width: 32, alignment: .trailing).padding(.trailing, 6).padding(.leading, 8)
          Text(line.kind == .added ? "+" : line.kind == .removed ? "−" : " ").foregroundStyle(line.kind == .added ? SH.ok : line.kind == .removed ? SH.bad : SH.fg3)
            .frame(width: 14, alignment: .leading)
          Text(verbatim: line.text).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 10)
        }
        .shFont(12.5, 19, mono: true, relativeTo: .caption)
        .background(line.kind == .added ? SH.okTint : line.kind == .removed ? SH.badTint : .clear)
      }
    }
    .padding(.vertical, 3)
    .accessibilityElement(children: .combine)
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
    Button { opened = true } label: {
      HStack(spacing: 8) {
        DesignIcon(resolved ? "circle-check" : "message-square", size: 15).foregroundStyle(resolved ? SH.ok : SH.fg2)
        ((resolved ? Text("Resolved · ") : Text(verbatim: "")) + Text(verbatim: place).font(.system(size: 13.5, design: .monospaced)))
          .foregroundStyle(SH.fg2).lineLimit(1).truncationMode(.tail)
          .frame(maxWidth: .infinity, alignment: .leading)
        DesignIcon("chevron-down", size: 15).foregroundStyle(SH.fg2)
      }
      .shFont(14.5, 19, relativeTo: .subheadline)
      .padding(.horizontal, 12).frame(minHeight: 44)
      // Filled, so the timeline's rail passes behind it.
      .background(SH.raised, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(SH.cardLine, lineWidth: 0.5) }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    // As wide as the cards, with 10 points more below it.
    .padding(.horizontal, -10).padding(.bottom, 10)
    // The short name shows; VoiceOver reads the full path.
    .accessibilityLabel(resolved ? String(localized: "Resolved · \(full)") : full)
    .accessibilityHint(resolved ? "Shows the resolved conversation" : "Shows the conversation")
  }

  private func card(_ thread: ReadPRThread?, place: String, full: String, resolved: Bool) -> some View {
    let comments = thread?.comments ?? []
    let shown = allReplies || comments.count <= 3 ? comments : [comments[0], comments[comments.count - 1]]
    let hidden = comments.count - shown.count
    return VStack(alignment: .leading, spacing: 12) {
      VStack(alignment: .leading, spacing: 0) {
        HStack(spacing: 6) {
          Button { thread.map { openThread?($0) } } label: {
            HStack(spacing: 6) {
              DesignIcon("file-code", size: 14).foregroundStyle(SH.fg2)
              Text(verbatim: place).shFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(SH.fg).lineLimit(1).truncationMode(.middle)
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .drawnAt(height: 34)
          .accessibilityLabel(full)
          .accessibilityHint("Opens the file at this line")
          if thread?.outdated == true {
            Badge(text: String(localized: "Outdated"))
          }
          Button { opened = false } label: {
            DesignIcon("chevron-up", size: 16).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
          }
          .buttonStyle(.plain).drawnAt(width: 40, height: 34).accessibilityLabel("Fold")
        }
        .padding(.leading, 12).padding(.trailing, 2).frame(minHeight: 34)
        .background(SH.cardHeader)
        .overlay(alignment: .bottom) { Rectangle().fill(SH.cardHeaderLine).frame(height: 0.5) }
        if let hunk = thread?.hunk {
          HunkRows(lines: PatchView.tail(hunk)).opacity(thread?.outdated == true ? 0.75 : 1)
        }
      }
      .padding(.horizontal, -12)
      VStack(alignment: .leading, spacing: 14) {
        ForEach(Array(shown.enumerated()), id: \.offset) { index, comment in
          if index == 1, hidden > 0 {
            Button { allReplies = true } label: {
              HStack(spacing: 10) {
                DesignIcon("unfold-vertical", size: 16).foregroundStyle(SH.fg2).frame(width: 28)
                Text(hidden == 1 ? String(localized: "1 more reply") : String(localized: "\(hidden) more replies")).foregroundStyle(SH.brandText)
              }
              .shFont(15, 20, relativeTo: .subheadline).frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
          }
          ThreadComment(comment: comment, repository: request.repository, time: comment.at.map { Feed.age(Date(milliseconds: $0)) } ?? (index == 0 ? time : ""))
        }
        if allReplies, comments.count > 3 {
          Button { allReplies = false } label: {
            Label { Text("Fold replies") } icon: { DesignIcon("fold-vertical", size: 15) }
              .shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg2).frame(minHeight: 36)
          }
          .buttonStyle(.plain)
        }
      }
      if let subject = event.subject {
        ReactionRow(subject: subject, reactions: event.reactions ?? [], request: request)
      }
      VStack(alignment: .leading, spacing: 4) {
        if failed {
          Label { Text(resolved ? "Not unresolved on GitHub" : "Not resolved on GitHub") } icon: { DesignIcon("circle-alert", size: 14) }
            .shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.bad)
        }
        HStack(spacing: 4) {
          if let id = thread?.id, let reply {
            let target = ReplyTarget(thread: id, to: comments.first?.actor ?? "", place: place)
            Text("Reply").shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg3)
              .frame(maxWidth: .infinity, alignment: .leading)
              .padding(.leading, 35).frame(minHeight: 36)
              .overlay(alignment: .leading) { DesignIcon("corner-up-left", size: 15).foregroundStyle(SH.fg2).padding(.leading, 12) }
              .background(SH.pill, in: Capsule())
              // Drawn 36 high; tapped across 44.
              .padding(.vertical, 4)
              .contentShape(Rectangle())
              // A tap types the reply; a hold talks it, and the words wait in the composer.
              .modifier(TalkHold(target: "reply:\(id)", delay: .milliseconds(450), sends: false, tap: { reply(target, "") }, send: { reply(target, $0) }, edit: { reply(target, $0) }))
              .accessibilityElement(children: .ignore)
              .accessibilityLabel("Reply, or press and hold to talk")
              .accessibilityAddTraits(.isButton)
              .accessibilityAction { reply(target, "") }
              .padding(.vertical, -4)
          } else {
            Spacer(minLength: 0)
          }
          if let id = thread?.id, thread?.canResolve == true {
            resolveButton(id, resolved: resolved)
          }
        }
      }
    }
    .padding(.horizontal, 12).padding(.bottom, 12)
    .timelineCard()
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
          Spinner(size: 16, color: SH.fg2)
        } else {
          DesignIcon(resolved ? "rotate-ccw" : "check", size: 19).foregroundStyle(SH.fg)
        }
      }
      .frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain).disabled(sending)
    .drawnAt(width: 40, height: 36)
    .accessibilityLabel(sending ? (resolved ? String(localized: "Unresolving…") : String(localized: "Resolving…"))
      : resolved ? String(localized: "Unresolve") : String(localized: "Resolve conversation"))
  }
}

/// One comment in a line-comment thread: a 28-point face with the name and age, the text across the full width under them.
struct ThreadComment: View {
  let comment: ReadPRComment
  let repository: String
  let time: String

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 10) {
        Avatar(repository: repository, login: comment.actor, size: 28)
        (Text(comment.actor).fontWeight(.medium).foregroundColor(SH.fg) + Text(verbatim: time.isEmpty ? "" : " · \(time)").foregroundColor(SH.fg2))
          .shFont(15, 20, relativeTo: .subheadline).lineLimit(1)
      }
      BotFold(bot: comment.bot == true) {
        MarkdownView(text: comment.body, size: 16, repository: repository).foregroundStyle(SH.fg).textSelection(.enabled)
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
      ReadMore(folded: 160) { content }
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
    FlowRow(spacing: 6, lineSpacing: 6) {
      Button { withAnimation(.easeOut(duration: 0.16)) { picking.toggle() } } label: {
        DesignIcon("smile-plus", size: 18).foregroundStyle(SH.fg2).frame(width: 36, height: 36).background(SH.pill, in: Circle())
          .padding(4).contentShape(Rectangle()).padding(-4)
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Add reaction")
      .accessibilityValue(picking ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if picking {
        HStack(spacing: 2) {
          ForEach(GitHubClient.reactionNames, id: \.self) { name in
            let mine = list.first { $0.content == name }?.mine == true
            Button {
              picking = false
              toggle(name)
            } label: {
              Text(Self.emoji[name] ?? "").font(.system(size: 19)).frame(width: 36, height: 36).background(mine ? SH.brandTint : .clear, in: Circle())
            }
            .buttonStyle(.plain)
          }
        }
        .padding(.horizontal, 4).padding(.vertical, 2)
        .background(SH.surface, in: Capsule())
        .overlay { Capsule().strokeBorder(SH.line, lineWidth: 0.5) }
        .shadow(color: .black.opacity(0.12), radius: 8, y: 4)
        .accessibilityElement(children: .contain).accessibilityLabel("Reactions")
      }
      ForEach(list, id: \.content) { reaction in
        Button { toggle(reaction.content) } label: {
          HStack(spacing: 6) {
            Text(Self.emoji[reaction.content] ?? "").font(.system(size: 16))
            Text(verbatim: "\(reaction.count)").monospacedDigit()
          }
          .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
          .padding(.horizontal, 12).frame(height: 36)
          .background(reaction.mine ? SH.brandTint : SH.raised, in: Capsule())
          .overlay { Capsule().strokeBorder(reaction.mine ? SH.brand : .clear, lineWidth: 1) }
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
      if let failure = await sync.react(subject, content: content, add: add, workspaceID: request.workspaceID, macID: request.macID) {
        shown = before
        overlays.show(toast: failure)
      }
    }
  }
}
