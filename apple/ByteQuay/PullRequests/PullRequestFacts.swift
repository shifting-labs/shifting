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
    Surface {
      HStack {
        StatusLabel(title: detail.state.capitalized, symbol: "arrow.triangle.pull", color: .secondary)
        if detail.draft {
          StatusLabel(title: "Draft", symbol: "pencil", color: .secondary)
        }
      }
      LabeledContent("Author", value: detail.author.isEmpty ? "Unavailable" : "@\(detail.author)")
      VStack(alignment: .leading, spacing: 6) {
        Text("Branches").font(.headline)
        LabeledContent("Head", value: detail.headRef ?? "Unavailable")
        LabeledContent("Base", value: detail.baseRef ?? "Unavailable")
        Text("Viewed commit: \(detail.expectedHead ?? "Unavailable")").font(.caption.monospaced()).textSelection(.enabled)
      }
      if detail.stale {
        Text("Cached on the Mac. Refresh to request current details; actions stay unavailable until verified.")
          .font(.footnote).foregroundStyle(.orange)
      }
    }
    Surface {
      Text("Requested reviewers").font(.headline)
      if detail.requestedReviewers.isEmpty {
        Text(detail.requestedReviewersComplete ? "No reviewers requested." : "Reviewer information is unavailable.")
          .foregroundStyle(.secondary)
      } else {
        ForEach(Array(detail.requestedReviewers.enumerated()), id: \.offset) { _, reviewer in
          Label(reviewer, systemImage: "person")
        }
      }
      if !detail.requestedReviewersComplete {
        Text("This list may be incomplete. Refresh to request the current reviewers.").font(.caption).foregroundStyle(.secondary)
      }
    }
    Surface {
      Text("Overview").font(.headline)
      Text(detail.body.isEmpty ? "No description." : detail.body).textSelection(.enabled)
      if detail.truncated {
        Text("Some text or related work was shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
      }
    }
    Surface {
      Text("Checks").font(.headline)
      ForEach(Array(detail.checks.enumerated()), id: \.offset) { _, check in
        LabeledContent(check.name, value: check.conclusion ?? check.status ?? "Unknown")
      }
      if detail.checks.isEmpty, detail.checksComplete {
        Text("No checks reported.").foregroundStyle(.secondary)
      }
      if !detail.checksComplete {
        Text("The Mac has not cached every check.").font(.caption).foregroundStyle(.secondary)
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
