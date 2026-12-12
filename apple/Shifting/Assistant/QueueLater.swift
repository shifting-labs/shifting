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

/// Later on an item of the waiting queue: when it comes back, each with its hint, then Not interested, set apart.
struct LaterSheet: View {
  let card: HomeCard
  let choose: (HomeOption) -> Void

  var body: some View {
    let choices = card.later ?? []
    VStack(alignment: .leading, spacing: 0) {
      VStack(alignment: .leading, spacing: 2) {
        Text("Later").slateText(SlateText(size: 16, line: 24, weight: .medium, relativeTo: .headline)).foregroundStyle(Slate.foreground)
        // The key without its owner, as line 1 shows it.
        Text("\(KeyText.fits(card.subject.ref).dropFirst().first ?? card.subject.ref) leaves Decide until").slateCaption()
      }
      .padding(.horizontal, 4).padding(.bottom, 8)
      ForEach(choices.filter { $0.id != "less" }, id: \.id) { row($0) }
      if let less = choices.first(where: { $0.id == "less" }) {
        Divider().overlay(Slate.border).padding(.vertical, 8)
        row(less)
      }
      Spacer(minLength: 0)
    }
    .padding(.horizontal, 16).padding(.top, 24)
    .presentationDetents([.medium])
    // Opaque like the app's own sheets: the system's see-through one shows the card behind it.
    .presentationBackground(Slate.popover)
    .presentationDragIndicator(.visible)
  }

  private func row(_ choice: HomeLater) -> some View {
    Button { choose(choice.option) } label: {
      HStack(spacing: 12) {
        DesignIcon(Self.icon(choice.id), size: 20).foregroundStyle(Slate.mutedForeground)
        Text(choice.label).slateText(.ui).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
        // The label gives way first, so the hint keeps its one line.
        Text(choice.hint).slateCaption().multilineTextAlignment(.trailing).layoutPriority(1)
      }
      .padding(.horizontal, 4)
      .frame(minHeight: 52).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel("\(choice.label), \(choice.hint)")
  }

  static func icon(_ id: String) -> String {
    switch id {
    case "later:tomorrow": "sun"
    case "later:push": "arrow-up-to-line"
    case "later:checks": "circle-check"
    case "later:time": "clock"
    case "less": "circle-minus"
    default: "alarm-clock"
    }
  }
}

/// One part of a card's Context: the read's summary with the AI mark, a labelled row with people's faces, someone's words with their
/// face and place, a commit, or a failing check.
struct ContextPart: View {
  let part: HomePart
  let repository: String

  var body: some View {
    switch part.kind {
    case .summary:
      VStack(alignment: .leading, spacing: 4) {
        HStack(spacing: 4) {
          DesignIcon("sparkles", size: 12)
          Text("AI summary")
        }
        .slateCaption().foregroundStyle(Slate.brandText)
        lines(part.text)
      }
    case .row:
      HStack(alignment: .firstTextBaseline, spacing: 12) {
        Text(part.label ?? "").frame(width: 84, alignment: .leading)
        FlowRow(spacing: 8, lineSpacing: 4) {
          ForEach(part.people, id: \.self) { PersonName(login: $0, repository: repository) }
          if !part.text.isEmpty {
            Text(part.text).foregroundStyle(Slate.foreground)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
      }
    case .quote:
      VStack(alignment: .leading, spacing: 4) {
        if let login = part.people.first {
          PersonName(login: login, repository: repository)
        }
        lines(part.text)
        if let place = part.place {
          Text(place).slateText(.caption.monospaced).foregroundStyle(Slate.mutedForeground)
        }
      }
      .padding(.horizontal, 12).padding(.vertical, 8)
      .frame(maxWidth: .infinity, alignment: .leading)
      .overlay { RoundedRectangle(cornerRadius: Slate.insetRadius).strokeBorder(Slate.border, lineWidth: 1) }
    case .commit:
      HStack(alignment: .firstTextBaseline, spacing: 8) {
        Text(part.label ?? "").slateText(.caption.monospaced).foregroundStyle(Slate.mutedForeground).fixedSize()
        lines(part.text)
      }
    case .check:
      HStack(alignment: .firstTextBaseline, spacing: 4) {
        DesignIcon("circle-x", size: 14).foregroundStyle(Slate.destructive).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
        Text(part.text).slateText(.caption.monospaced).foregroundStyle(Slate.foreground).fixedSize(horizontal: false, vertical: true)
      }
    }
  }

  private func lines(_ text: String) -> some View {
    Text(text).foregroundStyle(Slate.foreground).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
  }
}

/// An issue's Description row: a tap reads the issue with this iPhone's own sign-in, as Work's issue page does, and shows its text
/// under the row, folded past 150 points with Read all, which opens the issue.
struct IssueFacts: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let subject: HomeSubject
  let mac: MacBadge
  @Binding var open: Bool
  let readAll: () -> Void
  @State private var detail: HostingIssueDetail?
  @State private var failed = false
  @State private var height: CGFloat = 0

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Button { withAnimation(.easeOut(duration: 0.16)) { open.toggle() } } label: {
        HStack(spacing: 12) {
          if let detail {
            HStack(spacing: 4) {
              DesignIcon("message-square", size: 16)
              Text(verbatim: detail.comments.count.formatted())
            }
            .slateText(.caption.weight(.regular)).monospacedDigit().foregroundStyle(Slate.foreground)
            .accessibilityLabel(String(localized: "\(detail.comments.count) comments"))
          }
          Spacer(minLength: 4)
          HStack(spacing: 8) {
            Text(open ? "Hide" : "Description").fixedSize()
            DesignIcon(open ? "chevron-up" : "chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
          }
          .slateText(.ui).foregroundStyle(Slate.foreground)
        }
        .frame(minHeight: 44).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityValue(open ? String(localized: "Expanded") : String(localized: "Collapsed"))
      if open {
        text.padding(.bottom, 4)
      }
    }
    .task(id: open) {
      guard open, detail == nil, let workspace = subject.workspaceID, let number = subject.number else { return }
      do {
        detail = try await sync.issue(number, workspaceID: workspace, macID: mac.id, store: store)
        failed = false
      } catch {
        failed = !Task.isCancelled
      }
    }
  }

  @ViewBuilder private var text: some View {
    if let detail {
      let long = height > PullFacts.folded + 40
      if detail.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        Text("No description").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      } else {
        VStack(alignment: .leading, spacing: 8) {
          MarkdownView(text: detail.body, size: 14.5, repository: subject.repository, style: .conversation)
            .foregroundStyle(Slate.foreground)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
            .frame(maxHeight: long ? PullFacts.folded : nil, alignment: .top)
            .clipped()
            .overlay(alignment: .bottom) {
              if long {
                LinearGradient(colors: [Slate.card.opacity(0), Slate.card], startPoint: .top, endPoint: .bottom).frame(height: 32).allowsHitTesting(false)
              }
            }
          if long {
            Button("Read all", action: readAll).buttonStyle(SlateButtonStyle(kind: .ghost))
              .padding(.horizontal, -16).padding(.vertical, -8)
          }
        }
      }
    } else if failed {
      Text("Couldn’t read this issue.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
    } else {
      HStack(spacing: 8) {
        Spinner(size: 16, color: Slate.mutedForeground)
        Text("Reading the issue…").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      }
      .frame(minHeight: 32)
    }
  }
}

/// A person's face, then their name, as one line.
struct PersonName: View {
  let login: String
  let repository: String

  var body: some View {
    HStack(spacing: 4) {
      Avatar(repository: repository, login: login, size: 16)
      Text(login).foregroundStyle(Slate.foreground).lineLimit(1)
    }
  }
}
