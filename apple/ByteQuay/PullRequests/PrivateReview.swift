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

/// The private review on the Mac: running, waiting to be delivered, or its open findings, each laid out like a line comment.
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
      let findings = review?.listed ?? []
      VStack(alignment: .leading, spacing: 10) {
        HStack(spacing: 8) {
          DesignIcon("sparkles", size: 17).foregroundStyle(BQ.brandText)
          Text("Private review").bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
          Spacer(minLength: 0)
          if review?.review?.active == false {
            Text(findings.count == 1 ? String(localized: "1 finding") : String(localized: "\(findings.count) findings"))
              .bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).lineLimit(1)
          }
        }
        if let summary = review?.review, !summary.active {
          let named = paths + findings.compactMap(\.path)
          VStack(spacing: 0) {
            ForEach(findings, id: \.id) { finding in
              FindingSection(finding: finding, place: finding.path.map { PullRequestScreen.place($0, line: finding.startLine, among: named) },
                             hunk: Self.hunk(finding, patch: finding.path.flatMap(patch)), open: open)
            }
          }
        } else if review?.review?.active == true {
          HStack(spacing: 8) {
            Spinner(size: 16).foregroundStyle(BQ.info)
            Text("Reviewing on \(mac.name)")
          }
          .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        } else if let pending {
          HStack { Delivery.of(pending, mac: mac).chip; Spacer() }
        }
      }
    }
  }

  /// The last 4 lines of the diff down to a finding's line, as a review comment shows them; without the diff, its one line of code.
  nonisolated static func hunk(_ finding: ReadPRFinding, patch: String?) -> [PatchView.Line] {
    guard let line = finding.endLine ?? finding.startLine else { return [] }
    let upTo = (patch.map(PatchView.lines) ?? []).filter { $0.kind != .hunk && ($0.number ?? .max) <= line + ($0.kind == .removed ? 1 : 0) }
    if !upTo.isEmpty {
      return Array(upTo.suffix(4))
    }
    return finding.code.map { [PatchView.Line(kind: .added, number: finding.startLine, text: $0)] } ?? []
  }
}

/// A finding laid out like a line comment, on a deeper fill: its severity and short place, which opens the code; the lines it is
/// on; then the Reviewer's words, its title and explanation, 2 lines each until tapped. Opened, the full path follows.
struct FindingSection: View {
  let finding: ReadPRFinding
  let place: String?
  let hunk: [PatchView.Line]
  let open: (String, Int?) -> Void
  @State private var expanded = false

  /// A finding's words with their inline Markdown, such as `code`, set as GitHub sets it.
  static func inline(_ text: String) -> AttributedString {
    (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
  }

  var body: some View {
    let severity = (finding.severity ?? "low").lowercased()
    let full = finding.path.map { path in finding.startLine.map { "\(path):\($0)" } ?? path }
    VStack(alignment: .leading, spacing: 10) {
      VStack(alignment: .leading, spacing: 0) {
        HStack(spacing: 6) {
          Text(severity.capitalized).bqFont(11.5, 18, weight: .medium, relativeTo: .caption2)
            .foregroundStyle(severity == "high" ? BQ.bad : severity == "medium" ? BQ.warn : BQ.fg2)
            .padding(.horizontal, 6).frame(minHeight: 18)
            .background(severity == "high" ? BQ.badTint : severity == "medium" ? BQ.warnTint : BQ.pill, in: RoundedRectangle(cornerRadius: 5))
          if let path = finding.path, let place {
            Button { open(path, finding.startLine) } label: {
              Text(verbatim: place).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.brandText).lineLimit(1)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: "View in code: \(full ?? path)"))
          } else {
            Spacer(minLength: 0).frame(minHeight: 44)
          }
        }
        .padding(.horizontal, 16).frame(minHeight: 44)
        .background(BQ.raised)
        .overlay(alignment: .bottom) { Rectangle().fill(BQ.color(0xE3E3E6, 0x353A43)).frame(height: 0.5) }
        if !hunk.isEmpty {
          HunkRows(lines: hunk)
        }
      }
      .padding(.horizontal, -16)
      Button { withAnimation(.easeOut(duration: 0.2)) { expanded.toggle() } } label: {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 10) {
            DesignIcon("sparkles", size: 14).foregroundStyle(BQ.brandText).frame(width: 28, height: 28).background(BQ.brandTint, in: Circle())
            (Text("Reviewer").fontWeight(.medium).foregroundColor(BQ.fg) + Text(" · private").foregroundColor(BQ.fg2)).bqFont(15, 20, relativeTo: .subheadline)
          }
          Text(Self.inline(finding.title)).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(expanded ? nil : 2)
          if !finding.body.isEmpty {
            Text(Self.inline(finding.body)).bqFont(15, 21, relativeTo: .subheadline).foregroundStyle(BQ.fg).lineLimit(expanded ? nil : 2)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel([severity.capitalized, finding.title, full].compactMap(\.self).joined(separator: ", "))
      .accessibilityHint(expanded ? "" : "Opens the whole finding")
      if expanded, let path = finding.path, let full {
        Button { open(path, finding.startLine) } label: {
          Text(verbatim: full).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.brandText).multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Opens the file at this line")
      }
    }
    .padding(.horizontal, 16).padding(.bottom, 14)
    .timelineSection(BQ.grouped)
    .accessibilityElement(children: .contain)
  }
}
