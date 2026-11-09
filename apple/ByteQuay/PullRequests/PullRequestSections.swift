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
import ByteQuaySync
import SwiftUI

enum PullRequestSection: String, CaseIterable, Identifiable {
  case discussion = "Discussion", files = "Changed files", review = "Review findings"
  var id: Self {
    self
  }
}

struct PullRequestSectionView: View {
  @Environment(CompanionSyncService.self) private var sync
  let request: PullRequestSummary
  let head: String
  let section: PullRequestSection
  @State private var page = 1
  private var query: ReadQuery {
    switch section {
    case .discussion: .pullRequestDiscussion(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: page, pageSize: 20)
    case .files: .pullRequestFiles(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: page, pageSize: 30)
    case .review: .pullRequestReview(workspaceID: request.workspaceID, number: request.number, expectedHead: head, page: page, pageSize: 20)
    }
  }

  private var state: ReadViewState {
    sync.reads.state(query, macID: request.macID)
  }

  private var hasNext: Bool {
    switch state.data {
    case let .pullRequestDiscussion(value): value.hasNext
    case let .pullRequestFiles(value): value.hasNext
    case let .pullRequestReview(value): value.hasNext
    default: false
    }
  }

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 16) {
        OriginLabel(macID: request.macID)
        Text("\(request.repository) #\(request.number) · \(head.prefix(12))").font(.caption.monospaced())
        ReadStatusView(state: state)
        switch state.data {
        case let .pullRequestDiscussion(value):
          if value.stale {
            staleNotice
          }
          ForEach(value.events, id: \.id) { event in
            Surface {
              Text("\(event.actor ?? "GitHub") · \(event.event.replacingOccurrences(of: "_", with: " ").capitalized)").font(.headline)
              if let at = event.at {
                Text(Date(timeIntervalSince1970: Double(at) / 1000).formatted()).font(.caption).foregroundStyle(.secondary)
              }
              if !event.body.isEmpty {
                Text(event.body).textSelection(.enabled)
              }
              if let thread = event.thread {
                Text("\(thread.path)\(thread.line.map { ":\($0)" } ?? "")").font(.caption.monospaced())
                if thread.outdated {
                  Text("Outdated thread").font(.caption).foregroundStyle(.orange)
                }
                if thread.resolved {
                  Text("Resolved").font(.caption).foregroundStyle(.secondary)
                }
                ForEach(Array(thread.comments.enumerated()), id: \.offset) { _, comment in
                  Divider()
                  Text(comment.actor).font(.caption.weight(.semibold))
                  Text(comment.body).textSelection(.enabled)
                  if comment.truncated {
                    shortened
                  }
                }
                if thread.truncated {
                  shortened
                }
              }
              if event.truncated {
                shortened
              }
            }
          }
          if value.truncated {
            shortened
          }
        case let .pullRequestFiles(value):
          if value.stale {
            staleNotice
          }
          ForEach(value.files, id: \.path) { file in
            NavigationLink { PullRequestPatchView(request: request, head: head, path: file.path) } label: {
              Surface {
                Text(file.path).font(.body.monospaced()).foregroundStyle(.primary)
                Text("\(file.status) · +\(file.additions) −\(file.deletions)").font(.caption).foregroundStyle(.secondary)
                if !file.patchAvailable {
                  Text("Patch is not cached on the Mac.").font(.caption).foregroundStyle(.secondary)
                }
              }
            }.buttonStyle(.plain)
          }
          if value.truncated {
            shortened
          }
        case let .pullRequestReview(value):
          if value.stale {
            staleNotice
          }
          if let review = value.review {
            Surface {
              Text("Private review · \(review.state.capitalized)").font(.headline)
              if let state = review.runState {
                Text(state.capitalized)
              }
              if review.observedHead != head {
                Text("This review observed an older version.").foregroundStyle(.orange)
              }
            }
          } else {
            Text("No cached private review for this pull request.").foregroundStyle(.secondary)
          }
          ForEach(value.findings, id: \.id) { finding in
            Surface {
              Text(finding.title).font(.headline)
              if let severity = finding.severity {
                Text(severity.capitalized).font(.caption)
              }
              Text(finding.body).textSelection(.enabled)
              if let path = finding.path {
                Text("\(path)\(finding.startLine.map { ":\($0)" } ?? "")").font(.caption.monospaced())
              }
              if finding.outdated || finding.validatedHead != head {
                Text("Finding is from an older version.").font(.caption).foregroundStyle(.orange)
              }
              if finding.truncated {
                shortened
              }
            }
          }
          if value.truncated {
            shortened
          }
        default: EmptyView()
        }
        HStack {
          Button("Previous") { page -= 1 }.disabled(page <= 1)
          Spacer()
          Text("Page \(page)").font(.caption)
          Spacer()
          Button("Next") { page += 1 }.disabled(!hasNext)
        }
      }.padding(16)
    }.background(CompanionStyle.background).navigationTitle(section.rawValue).navigationBarTitleDisplayMode(.inline)
      .modifier(ReadPolling(addresses: [ReadAddress(macID: request.macID, query: query)]))
  }

  private var staleNotice: some View {
    Text("Cached on your Mac. Refresh this section there to obtain newer details.").font(.footnote).foregroundStyle(.orange)
  }

  private var shortened: some View {
    Text("Content shortened for iPhone. The full version remains on your Mac.").font(.caption).foregroundStyle(.secondary)
  }
}

private struct PullRequestPatchView: View {
  @Environment(CompanionSyncService.self) private var sync
  let request: PullRequestSummary
  let head: String
  let path: String
  private var query: ReadQuery {
    .pullRequestPatch(workspaceID: request.workspaceID, number: request.number, expectedHead: head, path: path)
  }

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 12) {
        Text(path).font(.headline)
        OriginLabel(macID: request.macID)
        ReadStatusView(state: sync.reads.state(query, macID: request.macID))
        if case let .pullRequestPatch(value) = sync.reads.state(query, macID: request.macID).data {
          if value.stale {
            Text("Cached patch · Refresh on your Mac for newer details.").font(.caption).foregroundStyle(.orange)
          }
          if let patch = value.patch {
            ScrollView(.horizontal) { Text(patch).font(.footnote.monospaced()).textSelection(.enabled).fixedSize(horizontal: true, vertical: false) }
          } else {
            Text(value.unavailableReason ?? "Patch unavailable").foregroundStyle(.secondary)
          }
          if value.truncated {
            Text("Patch shortened on iPhone.").font(.caption).foregroundStyle(.secondary)
          }
        }
      }.padding(16)
    }.navigationTitle("File patch").navigationBarTitleDisplayMode(.inline)
      .modifier(ReadPolling(addresses: [ReadAddress(macID: request.macID, query: query)]))
  }
}
