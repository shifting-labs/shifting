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

/// A check's job: its steps, as GitHub Actions lists them, the end of its log, and Re-run while the pull request is open and
/// this sign-in can write. `rerun` says whether the host took it.
struct CheckSheet: View {
  @Environment(Overlays.self) private var overlays
  let check: ReadCheck
  let load: () async throws -> HostingJob
  let rerun: (() async -> Bool)?
  @State private var job: HostingJob?
  @State private var failure: String?
  @State private var running = false

  var body: some View {
    let look = PullRequestChecks.look(check)
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 8) {
        DesignIcon(look.icon, size: 16).foregroundStyle(look.tone.slate)
        Text(check.name).font(SlateText.h4.monospaced.font).foregroundStyle(Slate.foreground).frame(maxWidth: .infinity, alignment: .leading)
          .accessibilityAddTraits(.isHeader)
        SheetDone()
      }
      .frame(minHeight: 44)
      Text(PullRequestChecks.time(check)).slateText(.muted).foregroundStyle(Slate.mutedForeground).padding(.top, -8)
      if let job {
        if !job.steps.isEmpty {
          VStack(alignment: .leading, spacing: 8) {
            SheetLabel("Steps")
            PullRequestChecks(checks: job.steps.map(Self.read))
          }
        }
        VStack(alignment: .leading, spacing: 8) {
          SheetLabel("Log")
          if job.log.isEmpty {
            Text("No log yet").slateText(.muted).foregroundStyle(Slate.mutedForeground)
          } else {
            // Wrapped, never scrolled sideways; its end is what matters.
            Text(job.log).slateText(.diff).foregroundStyle(Slate.foreground).textSelection(.enabled)
              .padding(12).frame(maxWidth: .infinity, alignment: .leading)
              .background(Slate.muted, in: RoundedRectangle(cornerRadius: Slate.insetRadius))
              .overlay { RoundedRectangle(cornerRadius: Slate.insetRadius).strokeBorder(Slate.border, lineWidth: 1) }
          }
        }
      } else if let failure {
        SlateNotice(icon: "cloud-off", text: failure, action: String(localized: "Retry")) { Task { await fetch() } }
      } else {
        SlateSkeleton(height: 176, radius: Slate.cardRadius)
      }
      if let rerun {
        Button {
          running = true
          Task {
            if await rerun() {
              overlays.dismiss()
            } else {
              running = false
            }
          }
        } label: {
          HStack(spacing: 8) {
            DesignIcon("refresh-cw", size: 16)
            Text("Re-run")
          }
        }
        .buttonStyle(SlateButtonStyle(kind: .outline, wide: true)).disabled(running)
      }
    }
    .task { await fetch() }
  }

  private func fetch() async {
    do {
      job = try await load()
      failure = nil
    } catch {
      failure = (error as? LocalizedError)?.errorDescription ?? HostingClientError.unavailable.localizedDescription
    }
  }

  /// A step as a check row, so it shows the same icon and time.
  static func read(_ step: HostingCheck) -> ReadCheck {
    let millis = { (date: Date) in Int64(date.timeIntervalSince1970 * 1000) }
    return ReadCheck(id: nil, name: step.name, status: step.status, conclusion: step.conclusion, startedAt: step.startedAt.map(millis),
                     completedAt: step.completedAt.map(millis))
  }
}
