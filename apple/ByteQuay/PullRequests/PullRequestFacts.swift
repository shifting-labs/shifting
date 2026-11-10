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
    VStack(alignment: .leading, spacing: 16) {
      VStack(spacing: 0) {
        fact("Checks", symbol: "checkmark.circle", value: detail.checksComplete ? "\(detail.checks.count) reported" : "Incomplete")
        Divider().padding(.leading, 44)
        fact("Review requested", symbol: "person.badge.clock", value: detail.requestedReviewers.isEmpty
          ? (detail.requestedReviewersComplete ? "None" : "Unavailable") : detail.requestedReviewers.joined(separator: ", "))
        Divider().padding(.leading, 44)
        fact("Version", symbol: "point.topleft.down.curvedto.point.bottomright.up", value: detail.expectedHead.map { String($0.prefix(8)) } ?? "Unavailable")
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(.primary.opacity(0.08)) }
      if detail.stale {
        Text("Cached on the Mac. Refresh to request current details; actions stay unavailable until verified.")
          .font(.footnote).foregroundStyle(.orange)
      }
      if !detail.requestedReviewersComplete {
        Text("This list may be incomplete. Refresh to request the current reviewers.").font(.caption).foregroundStyle(.secondary)
      }
      Surface {
        Text("Description").font(.caption.weight(.semibold)).textCase(.uppercase).foregroundStyle(.secondary)
        Text(detail.body.isEmpty ? "No description." : detail.body).textSelection(.enabled)
        if detail.truncated {
          Text("Some text or related work was shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
        }
      }
      DisclosureGroup("Viewed commit") {
        Text(detail.expectedHead ?? "Unavailable").font(.caption.monospaced()).textSelection(.enabled)
          .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6)
      }
      .font(.footnote).foregroundStyle(.secondary)
    }
  }

  private func fact(_ title: LocalizedStringKey, symbol: String, value: String) -> some View {
    ViewThatFits(in: .horizontal) {
      HStack(alignment: .firstTextBaseline, spacing: 16) {
        Label(title, systemImage: symbol)
        Spacer(minLength: 8)
        Text(value).foregroundStyle(.secondary).multilineTextAlignment(.trailing)
      }
      .fixedSize(horizontal: true, vertical: false)
      VStack(alignment: .leading, spacing: 6) {
        Label(title, systemImage: symbol)
        Text(value).foregroundStyle(.secondary).padding(.leading, 28)
      }
    }
    .font(.subheadline)
    .padding(.horizontal, 14).padding(.vertical, 13)
    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
  }
}

struct PullRequestChecks: View {
  let detail: ReadPullRequestDetail

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      VStack(spacing: 0) {
        ForEach(Array(detail.checks.enumerated()), id: \.offset) { index, check in
          if index > 0 {
            Divider().padding(.leading, 44)
          }
          ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
              checkName(check)
              Spacer(minLength: 8)
              Text(check.conclusion ?? check.status ?? "Unknown").foregroundStyle(.secondary)
            }
            .fixedSize(horizontal: true, vertical: false)
            VStack(alignment: .leading, spacing: 6) {
              checkName(check)
              Text(check.conclusion ?? check.status ?? "Unknown").foregroundStyle(.secondary).padding(.leading, 28)
            }
          }
          .font(.subheadline)
          .padding(14)
        }
        if detail.checks.isEmpty {
          Text(detail.checksComplete ? "No checks reported." : "Checks are unavailable.")
            .foregroundStyle(.secondary).padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(.primary.opacity(0.08)) }
      if !detail.checksComplete {
        Text("The Mac has not cached every check.").font(.caption).foregroundStyle(.secondary)
      }
      if detail.stale {
        Text("Cached on the Mac. Refresh to request current details.").font(.caption).foregroundStyle(.orange)
      }
    }
  }

  private func checkName(_ check: ReadCheck) -> some View {
    Label {
      Text(check.name).font(.subheadline.monospaced())
    } icon: {
      switch check.conclusion?.lowercased() {
      case "success": Image(systemName: "checkmark.circle").foregroundStyle(.green)
      case "failure", "timed_out", "action_required": Image(systemName: "xmark.circle").foregroundStyle(.red)
      default: Image(systemName: "clock").foregroundStyle(.secondary)
      }
    }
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
