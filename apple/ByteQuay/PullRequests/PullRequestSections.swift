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
  let hostingRepositoryID: Int64
  var reviewLink: ReadPullRequestReviewLink?
  var embedded = false
  var polls = true
  @State private var visible = false
  @State private var reviewTask: String?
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

  private var data: ReadData? {
    let scope: (any ReadPRSection)? = switch state.data {
    case let .pullRequestDiscussion(value): value
    case let .pullRequestFiles(value): value
    case let .pullRequestReview(value): value
    default: nil
    }
    guard let scope, String(scope.hostingAccountID) == request.hostingAccountID,
          scope.hostingRepositoryID == hostingRepositoryID else { return nil }
    return state.data
  }

  private var addresses: [ReadAddress] {
    visible ? [ReadAddress(macID: request.macID, query: query)] : []
  }

  private var hasNext: Bool {
    switch data {
    case let .pullRequestDiscussion(value): value.hasNext
    case let .pullRequestFiles(value): value.hasNext
    case let .pullRequestReview(value): value.hasNext
    default: false
    }
  }

  var body: some View {
    Group {
      if embedded {
        content
      } else {
        VStack(spacing: 0) {
          CompanionDetailHeader(title: section.rawValue, subtitle: "\(request.repository) #\(request.number)")
          ScrollView { content.padding(16) }
        }
        .background(CompanionStyle.background)
        .toolbar(.hidden, for: .navigationBar)
      }
    }
    .modifier(ReadPolling(addresses: polls ? addresses : []))
    .onAppear { visible = true }
    .onDisappear { visible = false }
    .navigationDestination(item: $reviewTask) { taskID in
      ConnectedTaskDetail(taskID: taskID, macID: request.macID, workspaceID: request.workspaceID)
    }
  }

  private var content: some View {
    VStack(alignment: .leading, spacing: 12) {
      if !embedded {
        OriginLabel(macID: request.macID)
        Text("\(request.repository) #\(request.number) · \(head.prefix(12))").font(.caption.monospaced())
      }
      if state.isWaiting || state.isUnavailable || state.isStale || state.message != nil {
        ReadStatusView(state: state)
      }
      if state.data != nil, data == nil {
        Text("The repository connection changed. Return to the pull request to load its current scope.").foregroundStyle(.orange)
      }
      switch data {
      case let .pullRequestDiscussion(value):
        if value.stale {
          staleNotice
        }
        if value.events.isEmpty {
          Text("No discussion on this page.").foregroundStyle(.secondary)
        }
        ForEach(value.events, id: \.id) { event in
          discussionEvent(event)
        }
        Text("Reply to comments on the Mac.").designFont(13, relativeTo: .footnote)
          .foregroundStyle(CompanionStyle.secondaryText).padding(.horizontal, 4)
        if value.truncated {
          shortened
        }
      case let .pullRequestFiles(value):
        if value.stale {
          staleNotice
        }
        Text("On this page · \(value.files.count) files · +\(value.files.reduce(0) { $0 + $1.additions }) −\(value.files.reduce(0) { $0 + $1.deletions })")
          .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText).padding(.horizontal, 4)
        VStack(spacing: 0) {
          ForEach(Array(value.files.enumerated()), id: \.element.path) { index, file in
            if index > 0 {
              CompanionStyle.separator.frame(height: 1)
            }
            NavigationLink { PullRequestPatchView(request: request, head: head, path: file.path, hostingRepositoryID: hostingRepositoryID) } label: {
              ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) {
                  fileName(file)
                  Spacer(minLength: 0)
                  fileChanges(file).fixedSize()
                  DesignIcon("chevron-right", size: 16).foregroundStyle(CompanionStyle.secondaryText)
                }
                VStack(alignment: .leading, spacing: 6) {
                  fileName(file)
                  HStack { fileChanges(file); Spacer(); DesignIcon("chevron-right", size: 16) }
                }
              }
              .padding(.horizontal, 14).padding(.vertical, 12)
              .frame(maxWidth: .infinity, minHeight: 70, alignment: .leading).contentShape(Rectangle())
            }.buttonStyle(.plain)
          }
          if value.files.isEmpty {
            Text("No changed files on this page.").foregroundStyle(CompanionStyle.secondaryText).padding(16)
          }
        }
        .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(CompanionStyle.border, lineWidth: 1) }
        Text("Patches load one file at a time from the originating Mac.").designFont(13, relativeTo: .footnote)
          .foregroundStyle(CompanionStyle.secondaryText).padding(.horizontal, 4)
        if value.truncated {
          shortened
        }
      case let .pullRequestReview(value):
        if value.stale {
          staleNotice
        }
        if let reviewLink, !reviewLink.matches(value) {
          Text("The private review changed or is no longer available. Return to the pull request to open its current review.")
            .foregroundStyle(.orange)
        } else {
          if let review = value.review {
            Surface {
              Text("Private review · \(review.state.capitalized)").font(.headline)
              Button("Open review task") { reviewTask = review.taskID }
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
        }
      default: EmptyView()
      }
      if page > 1 || hasNext {
        HStack {
          Button("Previous") { page -= 1 }.disabled(page <= 1).frame(minHeight: 44)
          Spacer()
          Text("Page \(page)").font(.caption)
          Spacer()
          Button("Next") { page += 1 }.disabled(!hasNext).frame(minHeight: 44)
        }
      }
      HStack(alignment: .top) {
        if let date = state.generatedAt {
          Text("Updated \(date.formatted(.relative(presentation: .numeric)))")
            .designFont(13, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText)
        }
        Spacer(minLength: 8)
        PullRequestRefreshControl(addresses: addresses).designFont(13, relativeTo: .footnote).frame(minHeight: 44)
      }
    }
  }

  private func discussionEvent(_ event: ReadPREvent) -> some View {
    HStack(alignment: .top, spacing: 10) {
      Text(String((event.actor ?? "GitHub").prefix(1)).uppercased())
        .designFont(14, weight: .semibold, relativeTo: .subheadline)
        .foregroundStyle(CompanionStyle.accent).frame(width: 32, height: 32)
        .background(CompanionStyle.accent.opacity(0.07), in: Circle()).accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 5) {
        ViewThatFits(in: .horizontal) {
          HStack(alignment: .firstTextBaseline, spacing: 6) {
            Text(event.actor ?? "GitHub").fontWeight(.semibold)
            eventTime(event)
          }.fixedSize(horizontal: true, vertical: false)
          VStack(alignment: .leading, spacing: 4) {
            Text(event.actor ?? "GitHub").fontWeight(.semibold)
            eventTime(event)
          }
        }.designFont(14, relativeTo: .subheadline)
        Text(event.event.replacingOccurrences(of: "_", with: " ").capitalized)
          .designFont(12, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
        if !event.body.isEmpty {
          Text(event.body).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
        }
        if let thread = event.thread {
          Text("\(thread.path)\(thread.line.map { ":\($0)" } ?? "")").monospaced().designFont(12, relativeTo: .caption)
            .foregroundStyle(CompanionStyle.secondaryText)
          if thread.outdated {
            Text("Outdated thread").font(.caption).foregroundStyle(.orange)
          }
          if thread.resolved {
            Text("Resolved").font(.caption).foregroundStyle(CompanionStyle.secondaryText)
          }
          ForEach(Array(thread.comments.enumerated()), id: \.offset) { _, comment in
            Divider()
            Text(comment.actor).designFont(14, weight: .semibold, relativeTo: .subheadline)
            Text(comment.body).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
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
      .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 12).padding(.vertical, 10)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(CompanionStyle.border, lineWidth: 1) }
    }
  }

  @ViewBuilder private func eventTime(_ event: ReadPREvent) -> some View {
    if let at = event.at {
      Text(Date(timeIntervalSince1970: Double(at) / 1000).formatted(.relative(presentation: .numeric)))
        .foregroundStyle(CompanionStyle.secondaryText)
    }
  }

  private func fileName(_ file: ReadPRFile) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(file.path).monospaced().designFont(13.5, relativeTo: .footnote)
        .foregroundStyle(CompanionStyle.primaryText).fixedSize(horizontal: false, vertical: true)
      Text(file.status.capitalized).designFont(12.5, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
      if !file.patchAvailable {
        Text("Patch is not cached on the Mac.").font(.caption).foregroundStyle(CompanionStyle.secondaryText)
      }
    }
  }

  private func fileChanges(_ file: ReadPRFile) -> some View {
    HStack(spacing: 10) {
      Text("+\(file.additions)").foregroundStyle(CompanionStyle.successText)
      Text("−\(file.deletions)").foregroundStyle(.red)
    }.monospaced().designFont(13, relativeTo: .footnote)
  }

  private var staleNotice: some View {
    Text("Cached on your Mac. Refresh requests newer details for this viewed commit. If the PR has changed, return to its overview to view the new version.").font(.footnote).foregroundStyle(.orange)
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
  let hostingRepositoryID: Int64
  @State private var visible = false
  private var query: ReadQuery {
    .pullRequestPatch(workspaceID: request.workspaceID, number: request.number, expectedHead: head, path: path)
  }

  private var addresses: [ReadAddress] {
    visible ? [ReadAddress(macID: request.macID, query: query)] : []
  }

  var body: some View {
    VStack(spacing: 0) {
      CompanionDetailHeader(title: "File patch", subtitle: "#\(request.number)")
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          Text(path).font(.headline)
          OriginLabel(macID: request.macID)
          ReadStatusView(state: sync.reads.state(query, macID: request.macID))
          PullRequestRefreshControl(addresses: addresses)
          if case let .pullRequestPatch(value) = sync.reads.state(query, macID: request.macID).data {
            if String(value.hostingAccountID) != request.hostingAccountID || value.hostingRepositoryID != hostingRepositoryID {
              Text("The repository connection changed. Return to the pull request to load its current scope.").foregroundStyle(.orange)
            } else {
              if value.stale {
                Text("Cached patch. Refresh requests this viewed commit from the Mac.").font(.caption).foregroundStyle(.orange)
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
          }
        }.padding(16)
      }
    }.background(CompanionStyle.background).toolbar(.hidden, for: .navigationBar)
      .modifier(ReadPolling(addresses: addresses))
      .onAppear { visible = true }
      .onDisappear { visible = false }
  }
}
