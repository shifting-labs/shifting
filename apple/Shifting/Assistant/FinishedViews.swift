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
import UIKit

/// Finished: today's handled picks, three then Show all, and the decisions of the last 24 hours, made here or on a Mac; each row
/// opens to what it was.
struct FinishedTab: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let home: HomeModel
  let actions: HomeActions
  @State private var all = false
  @State private var open: Set<String> = []

  var body: some View {
    if home.work.isEmpty, home.decisions.isEmpty {
      QueueNote(icon: "history", hue: .green, title: String(localized: "Nothing finished in the last day."))
    } else {
      if !home.work.isEmpty {
        group(String(localized: "Today’s work"), rows: (all ? home.work : Array(home.work.prefix(3))).map(row))
        if home.work.count > 3 {
          Button { withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { all.toggle() } } label: {
            Text(all ? String(localized: "Show fewer") : String(localized: "Show all \(home.work.count)"))
              .shFont(14, 18, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.brandText)
              .padding(.horizontal, 4).frame(minHeight: 44).contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .padding(.top, -6)
        }
      }
      if !home.decisions.isEmpty {
        group(String(localized: "Decisions · last 24 hours"), rows: home.decisions.map(row))
      }
    }
  }

  struct Row: Identifiable {
    let id: String
    let icon: String
    let hue: Hue
    let outcome: String
    let title: String
    let sub: String
    let when: String
    let detail: HoldDetail.Model
  }

  private func group(_ title: String, rows: [Row]) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      Text(title).shFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(SH.fg2)
        .padding(.horizontal, 2).padding(.top, 6).padding(.bottom, 2)
        .accessibilityAddTraits(.isHeader)
      VStack(spacing: 0) {
        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
          VStack(alignment: .leading, spacing: 0) {
            Button {
              withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) {
                if !open.insert(row.id).inserted {
                  open.remove(row.id)
                }
              }
            } label: {
              HStack(spacing: 10) {
                DesignIcon(row.icon, size: 15).foregroundStyle(row.hue.color)
                  .frame(width: 28, height: 28).background(row.hue.tint(0.18), in: RoundedRectangle(cornerRadius: 8))
                VStack(alignment: .leading, spacing: 0) {
                  (Text(row.outcome).foregroundStyle(SH.fg) + Text(verbatim: " ") + Text(row.title).foregroundStyle(SH.fg2))
                    .shFont(15, 20, relativeTo: .subheadline).lineLimit(1).truncationMode(.tail)
                  Text(row.sub).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).lineLimit(1).truncationMode(.tail)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Text(row.when).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2).fixedSize()
              }
              .padding(.horizontal, 12).padding(.vertical, 6).frame(minHeight: 52).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(row.outcome), \(row.title), \(row.when)")
            .accessibilityValue(open.contains(row.id) ? String(localized: "Expanded") : String(localized: "Collapsed"))
            if open.contains(row.id) {
              HoldDetail(detail: row.detail, actions: actions).padding(.leading, 50).padding(.trailing, 12).padding(.bottom, 12)
            }
          }
          .overlay(alignment: .top) {
            if index > 0 {
              Rectangle().fill(SH.sep).frame(height: 0.5)
            }
          }
        }
      }
      .background(SH.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(SH.line, lineWidth: 1) }
      .clipShape(RoundedRectangle(cornerRadius: 16))
    }
  }

  func row(_ item: HomeModel.Item<HomeHandled>) -> Row {
    let handled = item.value
    let links = [handled.subject].filter { Feed(store: actions.store, sync: actions.sync).canOpen($0, on: item.mac.id) }
    let look: (String, Hue) = switch handled.kind {
    case .done: handled.outcome.hasPrefix("Merged") ? ("git-merge", .purple) : ("check", .green)
    case .tomorrow: ("sunrise", .grey)
    case .less: ("thumbs-down", .grey)
    }
    let when = handled.at.map { Feed.clock(Date(milliseconds: $0)) } ?? String(localized: "earlier today")
    let place = handled.where == "phone" ? String(localized: " by you from this iPhone") : handled.where == "mac" ? String(localized: " by you on \(item.mac.name)") : ""
    return Row(id: item.id, icon: look.0, hue: look.1, outcome: handled.outcome, title: handled.subject.chipTitle ?? handled.title, sub: handled.subject.ref, when: when,
               detail: HoldDetail.Model(question: handled.title, options: [handled.outcome], chosen: 0, recommended: nil, by: "\(handled.outcome)\(place) · \(when)",
                                        links: links, mac: item.mac.id, tone: look.1))
  }

  private func row(_ item: HomeModel.Item<HomeDecided>) -> Row {
    let decided = item.value
    let look: (icon: String, hue: Hue) = if decided.failed != nil {
      ("circle-alert", .red)
    } else if let option = decided.option {
      // Got it and Mark read take a check, as their ✕ did; Dismiss an eye.
      option == "dismiss" && decided.outcome != String(localized: "Dismissed") ? ("check", .grey) : HomeHold.look(option)
    } else {
      switch decided.tone {
      case .success: ("check", .green)
      case .danger: ("shield-x", .red)
      case .neutral: ("check", .grey)
      case .info: ("info", .blue)
      }
    }
    let at = Date(milliseconds: decided.at)
    let onMac = decided.where == "mac"
    let place = onMac ? String(localized: "on \(item.mac.name)") : String(localized: "from this iPhone")
    return Row(id: item.id, icon: look.icon, hue: look.hue, outcome: decided.failed.map { _ in String(localized: "Couldn’t finish") } ?? decided.outcome,
               title: decided.verdict, sub: decided.key + (onMac ? " · " + String(localized: "on \(item.mac.name)") : ""), when: Feed.clock(at),
               detail: HoldDetail.Model(question: decided.verdict, options: decided.options.isEmpty ? [decided.outcome] : decided.options,
                                        chosen: decided.chosen ?? (decided.options.isEmpty ? 0 : nil), recommended: decided.options.count > 1 ? 0 : nil,
                                        by: String(localized: "\(decided.outcome) by you \(place) · \(Feed.clock(at))") + (decided.failed.map { " · \($0)" } ?? ""),
                                        links: [], mac: item.mac.id, tone: look.hue))
  }
}

extension Feed {
  /// Whether `HomeActions.open` reaches a subject on this Mac: it has the ids its page or sheet reads, and this iPhone knows the
  /// repository of a pull request or of an issue named by number. A chip for any other would do nothing, or bring up a sheet that
  /// never stops loading.
  func canOpen(_ subject: HomeSubject, on macID: UUID) -> Bool {
    switch subject.kind {
    case .task: return subject.taskID != nil
    case .jira: return subject.ticket != nil
    case .note: return subject.workspaceID != nil && subject.workItemID != nil
    case .issue:
      guard let workspace = subject.workspaceID else { return false }
      return subject.workItemID != nil || subject.number != nil && store.repositoryName(macID: macID, workspaceID: workspace) != nil
    case .pullRequest:
      guard let workspace = subject.workspaceID, let number = subject.number else { return false }
      return sync.pullRequest(macID: macID, workspaceID: workspace, number: number, store: store) != nil
    }
  }
}

/// The day once nothing is left open: how it went, what finished, what waits for tomorrow, Copy stand-up and "Worth it?".
struct YourDayCard: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(Overlays.self) private var overlays
  let item: HomeModel.Item<HomeYourDay>
  let actions: HomeActions
  @State private var worth: Bool??

  var body: some View {
    let day = item.value
    let rated = worth ?? day.worth
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        DesignIcon("calendar-check", size: 15).foregroundStyle(SH.fg)
          .frame(width: 28, height: 28).background(SH.pill, in: RoundedRectangle(cornerRadius: 8))
        Text("Your day").shFont(16, 21, weight: .medium, relativeTo: .callout).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
        Text(Self.date(day.day)).shFont(13, 17, relativeTo: .footnote).foregroundStyle(SH.fg2)
      }
      Text(day.verdict).shFont(15, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
      if !day.finished.isEmpty {
        lines(String(localized: "Finished"), day.finished)
      }
      if !day.open.isEmpty {
        lines(String(localized: "Still open"), day.open)
      }
      HStack(spacing: 4) {
        Button(action: copy) {
          HStack(spacing: 6) {
            DesignIcon("copy", size: 15)
            Text("Copy stand-up")
          }
          .shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        Spacer(minLength: 0)
        Text("Worth it?").shFont(14, 18, relativeTo: .subheadline).foregroundStyle(SH.fg2)
        rate(up: true, rated: rated)
        rate(up: false, rated: rated)
      }
      .padding(.leading, -8).padding(.trailing, -6)
      if !day.open.isEmpty {
        Text("Kept for tomorrow").shFont(15, 20, weight: .medium, relativeTo: .subheadline).foregroundStyle(SH.fg)
          .frame(maxWidth: .infinity, minHeight: 44).background(SH.pill, in: Capsule())
          .accessibilityAddTraits(.isStaticText)
      }
    }
    .padding(12)
    .background(SH.surface, in: RoundedRectangle(cornerRadius: 18))
    .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(SH.line, lineWidth: 1) }
  }

  private func lines(_ title: String, _ lines: [HomeYourDay.Line]) -> some View {
    VStack(alignment: .leading, spacing: 6) {
      Text(title).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
      ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
        let look = Self.look(line.kind)
        HStack(alignment: .top, spacing: 8) {
          DesignIcon(look.0, size: 15).foregroundStyle(look.1.color).padding(.top, 2)
          Text(line.key.map { "\(line.text) · \($0)" } ?? line.text).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
    }
  }

  private func rate(up: Bool, rated: Bool?) -> some View {
    let pressed = rated == up
    return Button {
      let next: Bool? = pressed ? nil : up
      worth = .some(next)
      actions.send(card: item.value.id, option: next.map { $0 ? "worth.up" : "worth.down" } ?? "worth.clear", mac: item.mac)
    } label: {
      DesignIcon(up ? "thumbs-up" : "thumbs-down", size: 18).foregroundStyle(pressed ? (up ? Hue.green.color : Hue.red.color) : SH.fg2)
        .frame(width: 44, height: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(up ? String(localized: "Worth it") : String(localized: "Not worth it"))
    .accessibilityAddTraits(pressed ? .isSelected : [])
  }

  /// The day as stand-up notes, copied for a chat.
  private func copy() {
    let day = item.value
    var text = [String(localized: "Done:")] + day.finished.map { "- \($0.text)" + ($0.key.map { " (\($0))" } ?? "") }
    if !day.open.isEmpty {
      text += [String(localized: "Next:")] + day.open.map { "- \($0.text)" + ($0.key.map { " (\($0))" } ?? "") }
    }
    UIPasteboard.general.string = text.joined(separator: "\n")
    overlays.show(toast: String(localized: "Stand-up copied"))
  }

  static func look(_ kind: HomeYourDay.Line.Kind) -> (String, Hue) {
    switch kind {
    case .shipped: ("git-merge", .purple)
    case .unblocked: ("eye", .blue)
    case .learned: ("lightbulb", .amber)
    case .closed: ("circle-check", .green)
    case .tomorrow: ("sunrise", .grey)
    }
  }

  /// "Mon 23 Nov".
  static func date(_ day: String) -> String {
    let parse = DateFormatter()
    parse.locale = Locale(identifier: "en_US_POSIX")
    parse.dateFormat = "yyyy-MM-dd"
    guard let date = parse.date(from: day) else { return day }
    return date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
  }
}
