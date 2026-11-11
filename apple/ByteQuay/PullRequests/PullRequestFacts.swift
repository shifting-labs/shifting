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

struct PullRequestFacts: View {
  let detail: ReadPullRequestDetail

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      VStack(spacing: 0) {
        PullRequestFactRow(title: "Checks", icon: "circle-dot", value: checksSummary)
        CompanionStyle.separator.frame(height: 1)
        PullRequestFactRow(title: "Review requested", icon: "user-check", value: detail.requestedReviewers.isEmpty
          ? (detail.requestedReviewersComplete ? "None" : "Unavailable") : detail.requestedReviewers.joined(separator: ", "))
        CompanionStyle.separator.frame(height: 1)
        PullRequestFactRow(title: "Version", icon: "git-commit-horizontal", value: detail.expectedHead.map { String($0.prefix(8)) } ?? "Unavailable")
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1) }
      if detail.stale {
        Text("Cached on the Mac. Refresh to request current details; actions stay unavailable until verified.")
          .font(.footnote).foregroundStyle(.orange)
      }
      if !detail.requestedReviewersComplete {
        Text("This list may be incomplete. Refresh to request the current reviewers.").font(.caption).foregroundStyle(CompanionStyle.secondaryText)
      }
      PullRequestCard {
        Text("Description").designFont(13, weight: .semibold, relativeTo: .footnote)
          .textCase(.uppercase).foregroundStyle(CompanionStyle.secondaryText)
        Text(detail.body.isEmpty ? "No description." : detail.body)
          .designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
        if detail.truncated {
          Text("Some text or related work was shortened for iPhone.").font(.caption).foregroundStyle(CompanionStyle.secondaryText)
        }
      }
      DisclosureGroup("Viewed commit") {
        Text(detail.expectedHead ?? "Unavailable").font(.caption.monospaced()).textSelection(.enabled)
          .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6)
      }
      .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
    }
  }

  private var checksSummary: String {
    guard detail.checksComplete else { return "Incomplete" }
    let passed = detail.checks.filter { $0.conclusion?.lowercased() == "success" }.count
    let running = detail.checks.filter { $0.conclusion == nil && $0.status?.lowercased() != "completed" }.count
    let other = detail.checks.count - passed - running
    let parts = [passed > 0 ? "\(passed) passed" : nil, running > 0 ? "\(running) running" : nil, other > 0 ? "\(other) other" : nil]
      .compactMap(\.self)
    return parts.isEmpty ? "None reported" : parts.joined(separator: " · ")
  }
}

struct PullRequestCard<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 8) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(14)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1) }
  }
}

struct PullRequestFactRow: View {
  let title: LocalizedStringKey
  let icon: String
  let value: String

  var body: some View {
    ViewThatFits(in: .horizontal) {
      HStack(spacing: 10) {
        label.fixedSize(horizontal: true, vertical: false)
        Spacer(minLength: 8)
        Text(value).designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText)
          .fixedSize(horizontal: true, vertical: false)
      }
      VStack(alignment: .leading, spacing: 6) {
        label
        Text(value).designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText).padding(.leading, 28)
      }
    }
    .padding(.horizontal, 14).padding(.vertical, 11)
    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
  }

  private var label: some View {
    HStack(spacing: 10) {
      DesignIcon(icon, size: 18).foregroundStyle(CompanionStyle.secondaryText)
      Text(title).designFont(15, relativeTo: .subheadline)
    }
  }
}

struct PullRequestChecks: View {
  let detail: ReadPullRequestDetail

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      VStack(spacing: 0) {
        ForEach(Array(detail.checks.enumerated()), id: \.offset) { index, check in
          if index > 0 {
            CompanionStyle.separator.frame(height: 1)
          }
          ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) {
              checkName(check).fixedSize(horizontal: true, vertical: false)
              Spacer(minLength: 8)
              checkValue(check).fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 6) {
              checkName(check)
              checkValue(check).padding(.leading, 28)
            }
          }
          .padding(.horizontal, 14).padding(.vertical, 12)
          .frame(maxWidth: .infinity, minHeight: 46, alignment: .leading)
        }
        if detail.checks.isEmpty {
          Text(detail.checksComplete ? "No checks reported." : "Checks are unavailable.")
            .foregroundStyle(CompanionStyle.secondaryText).padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1) }
      if !detail.checksComplete {
        Text("The Mac has not cached every check.").font(.caption).foregroundStyle(CompanionStyle.secondaryText)
      }
      if detail.stale {
        Text("Cached on the Mac. Refresh to request current details.").font(.caption).foregroundStyle(.orange)
      }
      Text("Logs stay on GitHub and the Mac.").designFont(13, relativeTo: .footnote)
        .foregroundStyle(CompanionStyle.secondaryText).padding(.horizontal, 4)
    }
  }

  private func checkName(_ check: ReadCheck) -> some View {
    HStack(spacing: 10) {
      switch check.conclusion?.lowercased() {
      case "success": DesignIcon("circle-check", size: 17).foregroundStyle(CompanionStyle.successText)
      case "failure", "timed_out", "action_required": DesignIcon("circle-x", size: 17).foregroundStyle(.red)
      default: DesignIcon("circle-dot", size: 17).foregroundStyle(CompanionStyle.secondaryText)
      }
      Text(check.name).monospaced().designFont(14, relativeTo: .subheadline)
    }
    .accessibilityLabel("\(check.name), \(check.conclusion ?? check.status ?? "Unknown")")
  }

  private func checkValue(_ check: ReadCheck) -> some View {
    let status = (check.conclusion ?? check.status ?? "Unknown").replacingOccurrences(of: "_", with: " ").capitalized
    let value: String
    if let started = check.startedAt, let completed = check.completedAt, completed >= started {
      let duration = Duration.milliseconds(completed - started).formatted(.units(allowed: [.minutes, .seconds], width: .narrow))
      value = check.conclusion?.lowercased() == "success" ? duration : "\(status) · \(duration)"
    } else {
      value = status
    }
    return Text(value).designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
  }
}

struct PullRequestRefreshControl: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.scenePhase) private var phase
  let addresses: [ReadAddress]
  @State private var attempt = 0
  @State private var checking = false

  var body: some View {
    Button {
      attempt += 1
    } label: {
      Label(checking ? "Checking…" : "Refresh", systemImage: "arrow.clockwise")
    }
    .disabled(addresses.isEmpty || !sync.accountVerified || store.isPreview || checking || phase != .active)
    .accessibilityHint("Requests current details from the originating Mac.")
    .task(id: RefreshAttempt(addresses: addresses, attempt: attempt, active: phase == .active)) {
      guard attempt > 0, phase == .active, !addresses.isEmpty else { return }
      checking = true
      defer { checking = false }
      for address in addresses where !Task.isCancelled {
        await sync.load(address.query, macID: address.macID, store: store)
      }
    }
  }
}

private struct RefreshAttempt: Equatable {
  let addresses: [ReadAddress]
  let attempt: Int
  let active: Bool
}
