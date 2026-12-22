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

/// One thing on a conversation's page, as it draws.
enum TalkItem: Identifiable {
  case earlier(loading: Bool, load: () -> Void)
  case bubble(id: String, text: String, generated: String?)
  case queued(id: String, text: String, status: String, icon: String = "clock", sendNow: (() -> Void)?, undo: () -> Void)
  case step(StepRowModel)
  /// How many of a turn's steps come before its newest rows.
  case earlierSteps(id: String, count: Int)
  /// When a running turn's rows last came from its Mac.
  case updated(id: String, at: Date)
  case summary(id: String, text: String, tone: TalkPiece.Tone)
  case reply(id: String, markdown: String)
  /// A task turn's line is `plain`; a chat's keeps its chevron.
  case meta(id: String, text: String, copy: String, plain: Bool = false, more: [Overlays.Action] = [])
  case files(id: String, files: [ReadTaskTurn.File], count: Int)
  case pullRequest(id: String, ref: String, title: String, draft: Bool, checks: (passed: Int, total: Int)?, open: () -> Void)
  case quiet(id: String, icon: String, text: String)
  /// A message that failed, under its bubble; Retry only where it can't run twice.
  case failed(id: String, text: String, retry: (() -> Void)?, dismiss: () -> Void)
  /// A chat's one line about the newest message or the reply on its way.
  case progress(ChatProgress.Line, mac: MacBadge, address: ReadAddress)
  case card(id: String, AnyView)
  /// A board's label above a part, as the design's catalog names them.
  case caption(id: String, text: String)

  var id: String {
    switch self {
    case .earlier: "earlier"
    case .progress: "progress"
    case let .failed(id, _, _, _): id
    case let .bubble(id, _, _), let .queued(id, _, _, _, _, _), let .summary(id, _, _), let .reply(id, _), let .meta(id, _, _, _, _), let .files(id, _, _),
         let .pullRequest(id, _, _, _, _, _), let .quiet(id, _, _), let .card(id, _), let .caption(id, _), let .earlierSteps(id, _), let .updated(id, _): id
    case let .step(step): step.id
    }
  }

  /// The design's gap above each kind of item; a step right after a step or a summary has none, the rows give the rhythm.
  func gap(after previous: Self?) -> CGFloat {
    guard let previous else { return 0 }
    switch self {
    case .earlier: return 0
    case .bubble:
      if case .earlier = previous {
        return 8
      }
      return 26
    case .queued: return 12
    case .failed, .progress: return 8
    case .step, .updated:
      switch previous {
      case .step, .summary, .earlierSteps: return 0
      default: return 8
      }
    case .earlierSteps: return 8
    case .summary, .files, .pullRequest: return 8
    case .reply: return 10
    case .meta, .quiet: return 2
    case .card: return 16
    case .caption: return 18
    }
  }
}

/// A conversation's page: its items with the design's gaps, and everything but a waiting message greyed while its Mac is offline.
struct ConversationColumn: View {
  let items: [TalkItem]
  var dimmed = false
  /// Opens a turn's changes, from its files card's id.
  var viewChanges: ((_ item: String) -> Void)?
  /// The space after the last item, for what floats over the page's end.
  var bottom: CGFloat = 0
  /// An item to watch, and what to tell whether it shows above the `covered` points that float over the page's end.
  var watch: (id: String, covered: CGFloat, seen: (Bool) -> Void)?
  @Environment(Overlays.self) private var overlays

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      ForEach(items.indices, id: \.self) { index in
        let item = items[index]
        let away: Bool = {
          if case .queued = item {
            return false
          }
          return dimmed
        }()
        view(item)
          .padding(.top, item.gap(after: index == 0 ? nil : items[index - 1]))
          .opacity(away ? 0.5 : 1).grayscale(away ? 1 : 0)
          .modifier(Watched(watch: watch?.id == item.id ? watch : nil))
          .id(item.id)
      }
      Color.clear.frame(height: bottom).id(Self.end)
    }
    .environment(\.answersInPlace, true)
  }

  /// The column's end, after the space for what floats over it, which a screen scrolls to when its content first arrives and
  /// when that space grows.
  static let end = "conversation-end"

  /// The space under the column's last item, for the composer, dock and banner floating over it: the design's 110 for the
  /// composer, plus 62 for the dock, or what they measure when larger text makes them taller. The design counts from the screen's
  /// edge; the scroll ends at the home indicator's line.
  static func end(chrome: CGFloat, dock: Bool = false, banner: Bool = false) -> CGFloat {
    max(110 + (dock ? 62 : 0) + (banner ? 52 : 0) - Composer.homeIndicator, chrome + 12)
  }

  @ViewBuilder private func view(_ item: TalkItem) -> some View {
    switch item {
    case let .earlier(loading, load): EarlierTurns(loading: loading, action: load)
    case let .bubble(_, text, generated): RequestBubble(text: text, generated: generated)
    case let .queued(_, text, status, icon, sendNow, undo): QueuedBubble(text: text, status: status, icon: icon, sendNow: sendNow, undo: undo)
    case let .step(step): StepRow(step: step)
    case let .earlierSteps(_, count): EarlierSteps(count: count)
    case let .updated(_, at): StepsUpdated(at: at)
    case let .summary(_, text, tone): TurnSummary(text: text, tone: tone)
    case let .reply(_, markdown): ReplyText(markdown: markdown)
    case let .meta(_, text, copy, plain, more):
      MetaLine(text: text, plain: plain, copy: {
        UIPasteboard.general.string = copy
        overlays.show(toast: String(localized: "Copied"))
      }, more: more)
    case let .files(id, files, count): FilesCard(files: files, count: count, viewChanges: viewChanges.map { open in { open(id) } })
    case let .pullRequest(_, ref, title, draft, checks, open): DeliveredPullRequest(ref: ref, title: title, draft: draft, checks: checks, open: open)
    case let .quiet(_, icon, text): QuietLine(icon: icon, text: text)
    case let .failed(_, text, retry, dismiss): SendBanner(text: text, lines: nil, retry: retry, dismiss: dismiss)
    case let .progress(line, mac, address): ChatLineRow(line: line, mac: mac, address: address)
    case let .card(_, card): card
    case let .caption(_, text): Text(text).slateText(.caption).foregroundStyle(Slate.mutedForeground).padding(.horizontal, 2)
    }
  }
}

/// Tells whether an item's middle shows between the scroll view's top and what floats over its end.
private struct Watched: ViewModifier {
  let watch: (id: String, covered: CGFloat, seen: (Bool) -> Void)?

  func body(content: Content) -> some View {
    if let watch {
      content.onGeometryChange(for: Bool.self) { proxy in
        guard let shown = proxy.bounds(of: .scrollView) else { return true }
        let middle = proxy.size.height / 2
        return middle > shown.minY && middle < shown.maxY - watch.covered
      } action: { watch.seen($0) }
    } else {
      content
    }
  }
}

/// A conversation opens at its latest and stays there as it grows; one shorter than the screen starts at the top.
struct OpensAtTheEnd: ViewModifier {
  /// What stays in place as the conversation gets longer or shorter.
  var grows = UnitPoint.bottom

  func body(content: Content) -> some View {
    if #available(iOS 18.0, *) {
      content.defaultScrollAnchor(.bottom, for: .initialOffset).defaultScrollAnchor(grows, for: .sizeChanges)
    } else {
      // ponytail: iOS 17 can't tell the first offset from the alignment, so a short conversation sits at the bottom there.
      content.defaultScrollAnchor(.bottom)
    }
  }
}

extension View {
  /// Opens a conversation at its end once its items arrive, and keeps the end in view when what floats over it grows.
  func showsTheEnd(_ scroller: ScrollViewProxy, loaded: Bool, bottom: CGFloat) -> some View {
    onChange(of: loaded, initial: true) { _, now in
      guard now else { return }
      Task {
        // After the first layout of what just arrived.
        try? await Task.sleep(for: .milliseconds(100))
        scroller.scrollTo(ConversationColumn.end, anchor: .bottom)
      }
    }
    .onChange(of: bottom) { old, now in
      if now > old {
        scroller.scrollTo(ConversationColumn.end, anchor: .bottom)
      }
    }
  }
}

extension EnvironmentValues {
  /// Cards sit in a conversation, where an answer stays as a receipt row instead of a toast.
  @Entry var answersInPlace = false
}
