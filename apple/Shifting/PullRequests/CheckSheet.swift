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
      HStack(spacing: 10) {
        DesignIcon(look.icon, size: 20).foregroundStyle(look.color)
        Text(check.name).bqFont(18, 23, weight: .semibold, mono: true, relativeTo: .headline).foregroundStyle(BQ.fg)
          .frame(maxWidth: .infinity, alignment: .leading)
        Button("Done") { overlays.dismiss() }
          .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.brandText).buttonStyle(.plain).frame(minHeight: 44)
      }
      Text(PullRequestChecks.time(check)).bqFont(14, 19, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
      if let job {
        if !job.steps.isEmpty {
          header("Steps")
          PullRequestChecks(checks: job.steps.map(Self.read))
        }
        header("Log")
        if job.log.isEmpty {
          Text("No log yet").bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2)
        } else {
          // Wrapped, never scrolled sideways; its end is what matters.
          Text(job.log).bqFont(11.5, 15, mono: true, relativeTo: .caption2).foregroundStyle(BQ.fg).textSelection(.enabled)
            .padding(12).frame(maxWidth: .infinity, alignment: .leading)
            .background(BQ.page, in: RoundedRectangle(cornerRadius: 12))
            .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(BQ.line, lineWidth: 1) }
        }
      } else if let failure {
        NoticeRow(icon: "cloud-off", text: failure, tone: .bad, action: String(localized: "Retry")) { Task { await fetch() } }
      } else {
        LoadingLine()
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
          Label { Text("Re-run") } icon: { DesignIcon("refresh-cw", size: 17) }
            .bqFont(17, 22, weight: .semibold, relativeTo: .headline).foregroundStyle(BQ.fg)
            .frame(maxWidth: .infinity, minHeight: 52).overlay { Capsule().strokeBorder(BQ.line, lineWidth: 1) }
            .contentShape(Capsule())
        }
        .buttonStyle(.plain).disabled(running)
      }
    }
    .task { await fetch() }
  }

  private func header(_ title: LocalizedStringKey) -> some View {
    Text(title).textCase(.uppercase).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.fg2).kerning(0.3).padding(.top, 4)
  }

  private func fetch() async {
    do {
      job = try await load()
      failure = nil
    } catch {
      failure = (error as? HostingClientError ?? .unavailable).localizedDescription
    }
  }

  /// A step as a check row, so it shows the same icon and time.
  static func read(_ step: HostingCheck) -> ReadCheck {
    let millis = { (date: Date) in Int64(date.timeIntervalSince1970 * 1000) }
    return ReadCheck(id: nil, name: step.name, status: step.status, conclusion: step.conclusion, startedAt: step.startedAt.map(millis),
                     completedAt: step.completedAt.map(millis))
  }
}
