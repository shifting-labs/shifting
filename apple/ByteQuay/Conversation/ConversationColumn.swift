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
  case fold(id: String, text: String, tone: TalkPiece.Tone, steps: [StepRowModel])
  case reply(id: String, markdown: String)
  case meta(id: String, text: String, copy: String, fold: String?, more: [Overlays.Action] = [])
  case files(id: String, files: [ReadTaskTurn.File], count: Int)
  case pullRequest(id: String, ref: String, title: String, draft: Bool, checks: (passed: Int, total: Int)?, open: () -> Void)
  case quiet(id: String, icon: String, text: String)
  case card(id: String, AnyView)
  /// A board's label above a part, as the design's catalog names them.
  case caption(id: String, text: String)

  var id: String {
    switch self {
    case .earlier: "earlier"
    case let .bubble(id, _, _), let .queued(id, _, _, _, _, _), let .fold(id, _, _, _), let .reply(id, _), let .meta(id, _, _, _, _), let .files(id, _, _),
         let .pullRequest(id, _, _, _, _, _), let .quiet(id, _, _), let .card(id, _), let .caption(id, _): id
    case let .step(step): step.id
    }
  }

  /// The design's gap above each kind of item; a step right after a step or a fold has none, the rows give the rhythm.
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
    case .step:
      switch previous {
      case .step, .fold: return 0
      default: return 8
      }
    case .fold, .files, .pullRequest: return 8
    case .reply: return 10
    case .meta, .quiet: return 2
    case .card: return 16
    case .caption: return 18
    }
  }
}

/// A conversation's page: its items with the design's gaps, steps and folds that open in place, and everything but a waiting
/// message greyed while its Mac is offline.
struct ConversationColumn: View {
  let items: [TalkItem]
  var dimmed = false
  /// Opens a turn's changes, for View changes.
  /// Opens a turn's changes: the item's id (a files card's or a step's) and, from a step, its file's path.
  var viewChanges: ((_ item: String, _ path: String?) -> Void)?
  /// The space after the last item, for what floats over the page's end.
  var bottom: CGFloat = 0
  @State private var open: Set<String>
  @Environment(Overlays.self) private var overlays
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  init(items: [TalkItem], dimmed: Bool = false, viewChanges: ((_ item: String, _ path: String?) -> Void)? = nil, bottom: CGFloat = 0, initiallyOpen: Set<String> = []) {
    self.items = items
    self.dimmed = dimmed
    self.viewChanges = viewChanges
    self.bottom = bottom
    _open = State(initialValue: initiallyOpen)
  }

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
  /// composer, plus 62 for the dock and 26 more with a plan, or what they measure when larger text makes them taller. The design
  /// counts from the screen's edge; the scroll ends at the home indicator's line.
  static func end(chrome: CGFloat, dock: Bool = false, plan: Bool = false, banner: Bool = false) -> CGFloat {
    max(110 + (dock ? 62 + (plan ? 26 : 0) : 0) + (banner ? 52 : 0) - Composer.homeIndicator, chrome + 12)
  }

  @ViewBuilder private func view(_ item: TalkItem) -> some View {
    switch item {
    case let .earlier(loading, load): EarlierTurns(loading: loading, action: load)
    case let .bubble(_, text, generated): RequestBubble(text: text, generated: generated)
    case let .queued(_, text, status, icon, sendNow, undo): QueuedBubble(text: text, status: status, icon: icon, sendNow: sendNow, undo: undo)
    case let .step(step): row(step)
    case let .fold(id, text, tone, steps):
      VStack(alignment: .leading, spacing: 0) {
        TurnFold(text: text, tone: tone, open: binding(id))
        if open.contains(id) {
          ForEach(steps) { row($0) }
        }
      }
    case let .reply(_, markdown): ReplyText(markdown: markdown)
    case let .meta(_, text, copy, fold, more):
      MetaLine(text: text, open: fold.map { id in { withAnimation(reduceMotion ? nil : .snappy(duration: 0.16)) { _ = open.insert(id) } } }, copy: {
        UIPasteboard.general.string = copy
        overlays.show(toast: String(localized: "Copied"))
      }, more: more)
    case let .files(id, files, count): FilesCard(files: files, count: count, viewChanges: viewChanges.map { open in { open(id, nil) } })
    case let .pullRequest(_, ref, title, draft, checks, open): DeliveredPullRequest(ref: ref, title: title, draft: draft, checks: checks, open: open)
    case let .quiet(_, icon, text): QuietLine(icon: icon, text: text)
    case let .card(_, card): card
    case let .caption(_, text): Text(text).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(Hue.accent.color).padding(.horizontal, 2)
    }
  }

  private func row(_ step: StepRowModel) -> some View {
    StepRow(step: step, open: binding(step.id), details: step.detail == nil ? nil
      : AnyView(StepDetails(step: step, viewChanges: [.edit, .create, .delete, .rename].contains(step.kind) ? viewChanges.map { open in { open(step.id, $0) } } : nil)))
  }

  private func binding(_ id: String) -> Binding<Bool> {
    Binding(get: { open.contains(id) }, set: { now in
      if now {
        open.insert(id)
      } else {
        open.remove(id)
      }
    })
  }
}

/// A conversation opens at its latest and stays there as it grows; one shorter than the screen starts at the top.
struct OpensAtTheEnd: ViewModifier {
  func body(content: Content) -> some View {
    if #available(iOS 18.0, *) {
      content.defaultScrollAnchor(.bottom, for: .initialOffset).defaultScrollAnchor(.bottom, for: .sizeChanges)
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
