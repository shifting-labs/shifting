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

/// Where a finding stands as this iPhone knows it: what the Mac's review read says, with what this iPhone sent since that read.
struct FindingState: Equatable {
  var inReview = false
  var posting = false
  var posted = false
  var dismissed = false
  /// Questions sent since the read, which it doesn't carry yet.
  var asked: [String] = []
  /// Why the latest request about it failed.
  var failure: String?

  /// What the read says, then each request sent after it, oldest first: one on its way or done counts as done; one that failed
  /// says why and leaves the read's word.
  static func of(_ finding: ReadPRFinding, readAt: Int64, entries: [OutboxEntry], now: Date = .now) -> Self {
    var state = Self(inReview: finding.draft == "included", posting: finding.draft == "sending", posted: ["posted", "uncertain"].contains(finding.draft ?? ""))
    let read = Set((finding.messages ?? []).filter(\.mine).map(\.text))
    let sent = entries.filter { entry in
      guard case let .findingAction(_, _, findingID, _, _, _, _) = entry.request.operation else { return false }
      return findingID == finding.id && Int64(entry.request.createdAt.timeIntervalSince1970 * 1000) > readAt
    }.sorted { $0.request.createdAt < $1.request.createdAt }
    for entry in sent {
      guard case let .findingAction(_, _, _, action, _, _, text) = entry.request.operation else { continue }
      let phase = entry.state(now: now)
      if [.rejected, .uncertain, .expiredUnsent, .outcomeUnknown].contains(phase) {
        state.failure = entry.receipt?.message ?? String(localized: "The Mac didn’t take it")
        if action == "post" {
          state.posting = false
        }
        continue
      }
      state.failure = nil
      switch action {
      case "add": state.inReview = true
      case "remove": state.inReview = false
      case "post":
        state.inReview = false
        state.posting = phase != .completed
        state.posted = phase == .completed
      case "dismiss": state.dismissed = true
      default:
        if let text, !read.contains(text) {
          state.asked.append(text)
        }
      }
    }
    return state
  }
}

/// The private review on the Mac: running, waiting to be delivered, or its findings, each laid out like a line comment with what
/// you can do with it.
struct PrivateReviewCard: View {
  @Environment(CompanionSyncService.self) private var sync
  let request: PullRequestSummary
  let head: String
  let read: ReadData?
  let mac: MacBadge
  /// The changed files, so a finding's short file name gains its folder when two share it.
  var paths: [String] = []
  /// A changed file's diff, for the lines a finding is on.
  var patch: (String) -> String? = { _ in nil }
  /// Opens a file's diff at a line.
  var open: (String, Int?) -> Void = { _, _ in }
  /// Sends one of a finding's actions to the Mac: add, remove, post, ask (with words) or dismiss.
  var act: ((ReadPRFinding, String, String?) -> Void)?
  /// The finding whose Ask field is being typed in, which hides the page's bar.
  var asking: Binding<String?> = .constant(nil)
  /// How many findings are drawn: two with the page, then four more each frame. All 16 at once, each with its text field, held the
  /// phone's main thread for about 340 ms as the review arrived. A lazy stack draws only what's on screen, but guesses the height of
  /// the rest, so the page jumped as they came in.
  @State private var drawn = 2

  var body: some View {
    let review: ReadPRReview? = if case let .pullRequestReview(value) = read {
      value
    } else {
      nil
    }
    let pending = sync.outbox.visibleEntries.filter { entry in
      guard entry.request.destinationMacID == request.macID, case let .startReview(target, _) = entry.request.operation else { return false }
      return target.number == Int64(request.number) && ![.accepted, .completed].contains(entry.state())
    }.last
    if review?.review != nil || pending != nil {
      let states = Self.states(review, entries: sync.outbox.visibleEntries, mac: request.macID)
      let findings = (review?.listed ?? []).filter { states[$0.id]?.dismissed != true }
      let inReview = findings.count { states[$0.id]?.inReview == true }
      VStack(alignment: .leading, spacing: 10) {
        HStack(spacing: 8) {
          DesignIcon("sparkles", size: 17).foregroundStyle(SH.brandText)
          Text("Private review").shFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(SH.fg)
          Spacer(minLength: 0)
          if review?.review?.active == false {
            Text([findings.count == 1 ? String(localized: "1 finding") : String(localized: "\(findings.count) findings"),
                  inReview > 0 ? String(localized: "\(inReview) in review") : nil].compactMap(\.self).joined(separator: " · "))
              .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1)
          }
        }
        if let summary = review?.review, !summary.active {
          let named = paths + findings.compactMap(\.path)
          let scope = "\(head) \(summary.id) \(act != nil)"
          VStack(spacing: 12) {
            ForEach(findings.prefix(drawn), id: \.id) { finding in
              FindingSection(macID: request.macID, workspaceID: request.workspaceID, finding: finding,
                             place: finding.path.map { PullRequestScreen.place($0, line: finding.startLine, among: named) },
                             hunk: Self.hunk(finding, lines: finding.path.flatMap(patch).map(Self.lines)), state: states[finding.id] ?? FindingState(),
                             scope: scope, open: open, act: act.map { act in { action, text in act(finding, action, text) } })
              { typing in
                if typing {
                  asking.wrappedValue = finding.id
                } else if asking.wrappedValue == finding.id {
                  asking.wrappedValue = nil
                }
              }
              .equatable()
            }
          }
          .task(id: findings.count > drawn) {
            while drawn < findings.count {
              do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
              drawn += 4
            }
          }
        } else if review?.review?.active == true {
          HStack(spacing: 8) {
            Spinner(size: 16, color: SH.info)
            Text("Reviewing on \(mac.name)")
          }
          .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg2)
        } else if let pending {
          HStack { Delivery.of(pending, mac: mac).chip; Spacer() }
        }
      }
    }
  }

  /// Each finding's state, from the read and this iPhone's requests to the same Mac.
  static func states(_ review: ReadPRReview?, entries: [OutboxEntry], mac: UUID) -> [String: FindingState] {
    guard let review else { return [:] }
    let mine = entries.filter { $0.request.destinationMacID == mac }
    return Dictionary(uniqueKeysWithValues: review.listed.map { ($0.id, FindingState.of($0, readAt: review.generatedAt, entries: mine)) })
  }

  /// The last 4 lines of the diff down to a finding's line, within its hunk, as a review comment shows them; without the diff, its
  /// one line of code. A removed line counts on the left side, any other on the right.
  nonisolated static func hunk(_ finding: ReadPRFinding, patch: String?) -> [PatchView.Line] {
    hunk(finding, lines: patch.map(PatchView.lines))
  }

  nonisolated static func hunk(_ finding: ReadPRFinding, lines: [PatchView.Line]?) -> [PatchView.Line] {
    guard let line = finding.endLine ?? finding.startLine else { return [] }
    let lines = lines ?? []
    let left = finding.side == "LEFT"
    if let at = lines.firstIndex(where: { $0.kind != .hunk && $0.number == line && ($0.kind == .removed) == left }) {
      let start = lines[..<at].lastIndex { $0.kind == .hunk }.map { $0 + 1 } ?? 0
      return Array(lines[max(start, at - 3) ... at])
    }
    return finding.code.map { [PatchView.Line(kind: .added, number: finding.startLine, text: $0)] } ?? []
  }

  /// Each changed file's diff in lines, by the diff itself. Each finding split its whole file's diff into lines again on every
  /// update of the page, about 24 ms for 16 findings on the phone.
  private static var parsed: [String: [PatchView.Line]] = [:]

  private static func lines(_ patch: String) -> [PatchView.Line] {
    if let lines = parsed[patch] {
      return lines
    }
    if parsed.count >= 32 {
      parsed = [:]
    }
    let lines = PatchView.lines(patch)
    parsed[patch] = lines
    return lines
  }
}

/// A finding as a card like a line comment's: its severity and short place, which opens the code, with ✓ once in your review or
/// Posted, and the fold; the lines it is on; the Reviewer's words, its title and explanation, 2 lines each until tapped, and the
/// full path once opened; your questions and the answers; Add to review and Post now; then the Ask field and ✕, which dismisses it.
struct FindingSection: View, Equatable {
  @Environment(Talk.self) private var talk
  let macID: UUID
  let workspaceID: String
  let finding: ReadPRFinding
  let place: String?
  let hunk: [PatchView.Line]
  let state: FindingState
  /// What its file link and actions act on: the head, the review and whether the Mac can act on it.
  let scope: String
  let open: (String, Int?) -> Void
  /// Nil where the Mac can't act on it, as in sample data.
  let act: ((String, String?) -> Void)?
  /// Whether its Ask field is being typed in, which hides the page's bar. A call, not a binding: SwiftUI draws a view again whenever
  /// it is handed a binding, so every finding was drawn again with each update of the page.
  let typing: (Bool) -> Void
  @State private var expanded = false
  @State private var folded = false
  @State private var question = ""
  @FocusState private var focused: Bool

  /// A finding is drawn again only when what it shows changes, or its own state does. Each piece of the page arriving drew every
  /// finding again, with its text field, about 450 ms with 16 findings on the phone.
  nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
    lhs.macID == rhs.macID && lhs.workspaceID == rhs.workspaceID && lhs.finding == rhs.finding && lhs.place == rhs.place && lhs.hunk == rhs.hunk
      && lhs.state == rhs.state && lhs.scope == rhs.scope
  }

  /// A finding's words with their inline Markdown, such as `code`, set as GitHub sets it; each read once.
  static func inline(_ text: String) -> AttributedString {
    if let set = inlined[text] {
      return set
    }
    if inlined.count >= 128 {
      inlined = [:]
    }
    let set = (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
    inlined[text] = set
    return set
  }

  private static var inlined: [String: AttributedString] = [:]

  var body: some View {
    let severity = (finding.severity ?? "low").lowercased()
    let full = finding.path.map { path in finding.startLine.map { "\(path):\($0)" } ?? path }
    VStack(alignment: .leading, spacing: 10) {
      VStack(alignment: .leading, spacing: 0) {
        HStack(spacing: 6) {
          SeverityTag(severity: severity)
          if let path = finding.path, let place {
            Button { open(path, finding.startLine) } label: {
              Text(verbatim: place).shFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(SH.fg).lineLimit(1)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .drawnAt(height: 34)
            .accessibilityLabel(String(localized: "View in code: \(full ?? path)"))
          } else {
            Spacer(minLength: 0).frame(minHeight: 34)
          }
          if state.posted {
            Label { Text("Posted") } icon: { DesignIcon("message-square", size: 13) }
              .shFont(12, 16, relativeTo: .caption).foregroundStyle(SH.fg2).labelStyle(.titleAndIcon)
          } else if state.inReview {
            DesignIcon("circle-check", size: 15).foregroundStyle(SH.ok).accessibilityLabel("In your review")
          }
          CardFold(folded: $folded, what: String(localized: "finding"), width: 40, height: 34)
        }
        .padding(.leading, 12).padding(.trailing, 2).frame(minHeight: 34)
        .background(SH.cardHeader)
        .overlay(alignment: .bottom) { Rectangle().fill(SH.cardHeaderLine).frame(height: 0.5) }
        if !hunk.isEmpty, !folded {
          HunkRows(lines: hunk)
        }
      }
      .padding(.horizontal, -12)
      if !folded {
        details(severity: severity, full: full)
      }
    }
    .padding(.horizontal, 12).padding(.bottom, folded ? 0 : 12)
    .timelineCard()
    .accessibilityElement(children: .contain)
    .onChange(of: focused) { _, now in typing(now) }
  }

  /// Everything under the header and its lines, which the fold hides.
  @ViewBuilder private func details(severity: String, full: String?) -> some View {
    Button { withAnimation(.easeOut(duration: 0.2)) { expanded.toggle() } } label: {
      VStack(alignment: .leading, spacing: 4) {
        HStack(spacing: 10) {
          DesignIcon("sparkles", size: 14).foregroundStyle(SH.brandText).frame(width: 28, height: 28).background(SH.brandTint, in: Circle())
          (Text("Reviewer").fontWeight(.medium).foregroundColor(SH.fg) + Text(" · private").foregroundColor(SH.fg2)).shFont(15, 20, relativeTo: .subheadline)
        }
        Text(Self.inline(finding.title)).shFont(15, 21, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(expanded ? nil : 2)
        if !finding.body.isEmpty {
          Text(Self.inline(finding.body)).shFont(15, 21, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(expanded ? nil : 2)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel([severity.capitalized, finding.title, full].compactMap(\.self).joined(separator: ", "))
    .accessibilityHint(expanded ? "" : "Opens the whole finding")
    if expanded, let path = finding.path, let full {
      Button { open(path, finding.startLine) } label: {
        Text(verbatim: full).shFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(SH.brandText).multilineTextAlignment(.leading)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
      .buttonStyle(.plain)
      .accessibilityHint("Opens the file at this line")
    }
    let messages = (finding.messages ?? []).enumerated().map { ThreadMessage(id: "\(finding.id)-\($0.offset)", mine: $0.element.mine, text: $0.element.text,
                                                                             at: Date(milliseconds: $0.element.at)) }
      + state.asked.enumerated().map { ThreadMessage(id: "\(finding.id)-asked-\($0.offset)", mine: true, text: $0.element, at: .now) }
    let replying = finding.replying == true || !state.asked.isEmpty
    if !messages.isEmpty || replying {
      ThreadList(messages: messages, answerer: String(localized: "Reviewer"), replying: replying, macID: macID, workspaceID: workspaceID)
    }
    if let failure = state.failure {
      Label { Text(failure) } icon: { DesignIcon("circle-alert", size: 14) }
        .shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.bad)
    }
    if let act {
      // A finding without a line joins the review's own text on the Mac, so the phone leaves it to the Mac.
      if !state.posted, finding.path != nil {
        HStack(spacing: 6) {
          Button { act(state.inReview ? "remove" : "add", nil) } label: {
            Label { state.inReview ? Text("In your review") : Text("Add to review") } icon: { DesignIcon(state.inReview ? "check" : "plus", size: 16) }
              .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(state.inReview ? SH.ok : SH.fg).lineLimit(1)
              .frame(maxWidth: .infinity, minHeight: 44)
              .background(state.inReview ? SH.okTint : SH.surface, in: Capsule())
              .overlay { Capsule().strokeBorder(state.inReview ? .clear : SH.line, lineWidth: 1) }
          }
          .buttonStyle(.plain).disabled(state.posting)
          .accessibilityAddTraits(state.inReview ? .isSelected : [])
          Button { act("post", nil) } label: {
            HStack(spacing: 6) {
              if state.posting {
                Spinner(size: 16, color: SH.fg2)
                Text("Posting…")
              } else {
                DesignIcon("send", size: 15)
                Text("Post now")
              }
            }
            .shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg).lineLimit(1)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(SH.surface, in: Capsule())
            .overlay { Capsule().strokeBorder(SH.line, lineWidth: 1) }
          }
          .buttonStyle(.plain).disabled(state.posting)
        }
      }
      HStack(spacing: 4) {
        HStack(spacing: 6) {
          DesignIcon("sparkles", size: 15).foregroundStyle(SH.brandText)
          Group {
            if talk.target == talkTarget {
              TalkPanel(verb: "Asking", now: "Ask")
            } else {
              TextField(String(localized: "Ask the agent about this…"), text: $question,
                        prompt: Text("Ask the agent about this…").foregroundStyle(SH.fg3), axis: .vertical)
                .lineLimit(1 ... 6)
                .shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
                .padding(.vertical, 8)
                .focused($focused)
                .submitLabel(.send)
                .onSubmit(ask)
                .accessibilityLabel("Ask the agent about this finding, press and hold to talk")
                .measuredOnce()
            }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          .contentShape(Rectangle())
          .modifier(TalkHold(target: talkTarget, delay: .milliseconds(450), active: !focused, sends: false, typed: $question, tap: { focused = true }, send: { words in
            question = words
            focused = true
          }, edit: { words in
            question = words
            focused = true
          }))
          if !question.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            Button(action: ask) {
              DesignIcon("arrow-up", size: 17).foregroundStyle(SH.inverse).frame(width: 30, height: 30).background(SH.fg, in: Circle())
                .frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain).drawnAt(width: 30, height: 30).accessibilityLabel("Ask")
          }
        }
        .padding(.leading, 12).padding(.trailing, 3).frame(minHeight: 36)
        .background(SH.field, in: RoundedRectangle(cornerRadius: 18))
        Button { act("dismiss", nil) } label: {
          DesignIcon("x", size: 18).foregroundStyle(SH.fg2).frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).drawnAt(width: 40, height: 36).accessibilityLabel("Dismiss finding")
      }
    }
  }

  private var talkTarget: String {
    "ask:\(finding.id)"
  }

  private func ask() {
    let words = question.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty, let act else { return }
    act("ask", words)
    question = ""
    focused = false
  }
}

/// A finding's severity as a small tinted tag: High red, Medium amber, anything else grey.
struct SeverityTag: View {
  let severity: String

  var body: some View {
    Text(severity.capitalized).shFont(11.5, 18, weight: .medium, relativeTo: .caption2)
      .foregroundStyle(severity == "high" ? SH.bad : severity == "medium" ? SH.warn : SH.fg2)
      .padding(.horizontal, 6).frame(minHeight: 18)
      .background(severity == "high" ? SH.badTint : severity == "medium" ? SH.warnTint : SH.pill, in: RoundedRectangle(cornerRadius: 5))
  }
}
