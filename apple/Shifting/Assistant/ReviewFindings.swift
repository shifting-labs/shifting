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

/// A review card's findings, compact: a 44-point header each (severity, title, ✓ when in the user's review, chevron); the first
/// starts open with its place, body, suggested code, its thread with the reviewer, and four actions: Ask the reviewer, View in
/// Changes, Resolve, In my review.
struct FindingsList: View {
  @Environment(HomeMemory.self) private var memory
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let card: HomeCard
  let key: String
  let mac: MacBadge
  let actions: HomeActions
  @State private var open: Set<String>?

  var body: some View {
    let shown = open ?? Set(card.findings.prefix(1).map(\.id))
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    VStack(spacing: 0) {
      ForEach(Array(card.findings.enumerated()), id: \.element.id) { index, finding in
        if index > 0 {
          SlateDivider()
        }
        header(finding, open: shown.contains(finding.id), shown: shown)
        if shown.contains(finding.id) {
          SlateDivider()
          let asking = memory.asking?.key == key && memory.asking?.finding == finding.id
          detail(finding, asking: asking).padding(EdgeInsets(top: 12, leading: 12, bottom: asking ? 12 : 4, trailing: 12))
        }
      }
    }
    .clipShape(shape)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
  }

  private func header(_ finding: HomeFinding, open isOpen: Bool, shown: Set<String>) -> some View {
    let resolved = memory.resolved(finding)
    return Button {
      withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) {
        // While the composer is in another of these findings, a header carries it here.
        if memory.asking?.key == key, memory.asking?.finding != nil, memory.asking?.finding != finding.id {
          memory.asking = HomeMemory.Asking(key: key, finding: finding.id)
          open = shown.union([finding.id])
        } else {
          open = isOpen ? shown.subtracting([finding.id]) : shown.union([finding.id])
        }
      }
    } label: {
      HStack(spacing: 8) {
        (resolved ? SlateBadge(text: String(localized: "Resolved")) : SlateBadge.severity(finding.severity, text: Self.severity(finding))).fixedSize()
        Text(finding.title).slateText(.muted).foregroundStyle(resolved ? Slate.mutedForeground : Slate.foreground).lineLimit(2)
          .frame(maxWidth: .infinity, alignment: .leading).multilineTextAlignment(.leading)
        if memory.inReview(finding, key: key) {
          DesignIcon("check", size: 16).foregroundStyle(Slate.mutedForeground).accessibilityLabel("In my review")
        }
        DesignIcon("chevron-down", size: 16).foregroundStyle(Slate.mutedForeground).rotationEffect(.degrees(isOpen ? 180 : 0))
      }
      .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
      .background(Slate.muted.opacity(isOpen ? 0.4 : 0)).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityValue(isOpen ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }

  private func detail(_ finding: HomeFinding, asking: Bool) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text([finding.label, finding.place].compactMap(\.self).joined(separator: " · ")).slateText(.caption.monospaced).foregroundStyle(Slate.mutedForeground)
      if !finding.body.isEmpty {
        Text(finding.body).slateText(.muted).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
      }
      if let code = finding.suggestion {
        let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
        ScrollView(.horizontal, showsIndicators: false) {
          Text(code).slateText(.diff).foregroundStyle(Slate.foreground).fixedSize().padding(.horizontal, 12).padding(.vertical, 8)
        }
        .background(Slate.muted, in: shape)
        .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
        // The code keeps its lines and scrolls inside its box, as in the design.
        .accessibilityIdentifier("code")
      }
      FindingThread(finding: finding, key: key, mac: mac, card: card, asking: asking, actions: actions)
      if !asking {
        let resolved = memory.resolved(finding)
        let inReview = memory.inReview(finding, key: key)
        Grid(horizontalSpacing: 0, verticalSpacing: 0) {
          GridRow {
            action(String(localized: "Ask the reviewer"), icon: "sparkles", tint: Slate.brandText) {
              memory.asking = HomeMemory.Asking(key: key, finding: finding.id)
            }
            action(String(localized: "View in Changes"), icon: "file-diff") { actions.viewInChanges(finding, of: card.subject, mac: mac) }
          }
          GridRow {
            action(resolved ? String(localized: "Reopen") : String(localized: "Resolve"), icon: "circle-check") {
              memory.resolvedHere[finding.id] = !resolved
              actions.send(card: card.id, option: "finding.\(resolved ? "reopen" : "resolve"):\(finding.label)", mac: mac)
            }
            action(inReview ? String(localized: "In my review") : String(localized: "Add to my review"), icon: inReview ? "check" : "plus") {
              var out = memory.outOfReview[key] ?? []
              if inReview {
                out.insert(finding.id)
              } else {
                out.remove(finding.id)
              }
              memory.outOfReview[key] = out
            }
            .disabled(!finding.postable || resolved)
            .accessibilityAddTraits(inReview ? .isSelected : [])
          }
        }
        .padding(.horizontal, -8)
      }
    }
  }

  private func action(_ label: String, icon: String, tint: Color = Slate.foreground, tap: @escaping () -> Void) -> some View {
    Button(action: tap) {
      HStack(spacing: 8) {
        DesignIcon(icon, size: 16).foregroundStyle(tint)
        Text(label).font(SlateText.muted.font).lineLimit(1).truncationMode(.tail)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .buttonStyle(SlateButtonStyle(kind: .ghost, wide: true))
  }

  static func severity(_ finding: HomeFinding) -> String {
    finding.severity.map { $0.prefix(1).uppercased() + $0.dropFirst() } ?? String(localized: "Note")
  }
}
