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
    VStack(spacing: 6) {
      ForEach(card.findings, id: \.id) { finding in
        let asking = memory.asking?.key == key && memory.asking?.finding == finding.id
        VStack(alignment: .leading, spacing: 0) {
          header(finding, open: shown.contains(finding.id), shown: shown)
          if shown.contains(finding.id) {
            detail(finding, asking: asking).padding(.horizontal, 10).padding(.bottom, 6)
          }
        }
        .background(SH.raised, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(asking ? SH.brandText : SH.line, lineWidth: 1) }
      }
    }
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
        Text(resolved ? String(localized: "Resolved") : Self.severity(finding))
          .shFont(12, 20, weight: .medium, relativeTo: .caption).foregroundStyle(Self.hue(finding, resolved: resolved).color)
          .padding(.horizontal, 7).frame(height: 20).background(Self.hue(finding, resolved: resolved).tint(0.17), in: Capsule()).fixedSize()
        Text(finding.title).shFont(14.5, 19, relativeTo: .subheadline).foregroundStyle(resolved ? SH.fg2 : SH.fg).lineLimit(2)
          .frame(maxWidth: .infinity, alignment: .leading).multilineTextAlignment(.leading)
        if memory.inReview(finding, key: key) {
          DesignIcon("check", size: 15).foregroundStyle(Hue.green.color).accessibilityLabel("In my review")
        }
        DesignIcon("chevron-down", size: 15).foregroundStyle(SH.fg2).rotationEffect(.degrees(isOpen ? 180 : 0))
      }
      .padding(.leading, 10).padding(.trailing, 6).padding(.vertical, 6).frame(minHeight: 44).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityValue(isOpen ? String(localized: "Expanded") : String(localized: "Collapsed"))
  }

  private func detail(_ finding: HomeFinding, asking: Bool) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Text([finding.label, finding.place].compactMap(\.self).joined(separator: " · ")).shFont(12.5, 17, mono: true, relativeTo: .caption).foregroundStyle(SH.fg2)
      if !finding.body.isEmpty {
        Text(finding.body).shFont(14.5, 20, relativeTo: .subheadline).foregroundStyle(SH.fg).frame(maxWidth: .infinity, alignment: .leading)
      }
      if let code = finding.suggestion {
        ScrollView(.horizontal, showsIndicators: false) {
          Text(code).shFont(12.5, 18, mono: true, relativeTo: .caption).foregroundStyle(SH.fg).fixedSize().padding(.horizontal, 10).padding(.vertical, 8)
        }
        .background(SH.surface, in: RoundedRectangle(cornerRadius: 10))
        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(SH.line, lineWidth: 1) }
        // The code keeps its lines and scrolls inside its box, as in the design.
        .accessibilityIdentifier("code")
      }
      FindingThread(finding: finding, key: key, mac: mac, card: card, asking: asking, actions: actions)
      if !asking {
        let resolved = memory.resolved(finding)
        let inReview = memory.inReview(finding, key: key)
        Grid(horizontalSpacing: 0, verticalSpacing: 0) {
          GridRow {
            action(String(localized: "Ask the reviewer"), icon: "sparkles", tint: SH.brandText) {
              memory.asking = HomeMemory.Asking(key: key, finding: finding.id)
            }
            action(String(localized: "View in Changes"), icon: "file-diff", tint: SH.fg2) { actions.viewInChanges(finding, of: card.subject, mac: mac) }
          }
          GridRow {
            action(resolved ? String(localized: "Reopen") : String(localized: "Resolve"), icon: "circle-check-big", tint: SH.fg2) {
              memory.resolvedHere[finding.id] = !resolved
              actions.send(card: card.id, option: "finding.\(resolved ? "reopen" : "resolve"):\(finding.label)", mac: mac)
            }
            action(inReview ? String(localized: "In my review") : String(localized: "Add to my review"), icon: inReview ? "check" : "plus",
                   tint: inReview ? Hue.green.color : SH.fg)
            {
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
        .padding(.horizontal, -8).padding(.top, -4).padding(.bottom, -2)
      }
    }
  }

  private func action(_ label: String, icon: String, tint: Color, tap: @escaping () -> Void) -> some View {
    Button(action: tap) {
      HStack(spacing: 6) {
        DesignIcon(icon, size: 15)
        Text(label).lineLimit(1).truncationMode(.tail)
      }
      .shFont(14, 18, relativeTo: .subheadline).foregroundStyle(tint)
      .padding(.horizontal, 8).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
    }
    .buttonStyle(.plain)
  }

  static func severity(_ finding: HomeFinding) -> String {
    finding.severity.map { $0.prefix(1).uppercased() + $0.dropFirst() } ?? String(localized: "Note")
  }

  static func hue(_ finding: HomeFinding, resolved: Bool) -> Hue {
    guard !resolved else { return .grey }
    switch finding.severity {
    case "critical", "high": return .red
    case "medium": return .amber
    default: return .grey
    }
  }
}
