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

struct PullRequestDetailView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.dynamicTypeSize) private var textSize
  let request: PullRequestSummary
  @State private var action: PRPreviewAction?
  @State private var tab = PullRequestDetailTab.overview

  var body: some View {
    if store.isPreview {
      previewBody
    } else {
      ConnectedPullRequestDetail(request: request)
    }
  }

  private var previewBody: some View {
    VStack(spacing: 0) {
      CompanionDetailHeader(title: "#\(request.number)", subtitle: request.repository) { previewMoreActions }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          VStack(alignment: .leading, spacing: 0) {
            PullRequestStateBadge(state: request.state)
            Text(request.title).designFont(22, weight: .bold, relativeTo: .title2).lineSpacing(2).padding(.top, 8)
            Text(request.author).designFont(14, relativeTo: .subheadline)
              .foregroundStyle(CompanionStyle.secondaryText).padding(.top, 4)
            HStack(spacing: 6) {
              DesignIcon("monitor", size: 15)
              Text("Via \(store.macName(request.macID)) · \(request.repository)")
            }
            .designFont(13.5, relativeTo: .footnote).foregroundStyle(CompanionStyle.secondaryText).padding(.top, 8)
          }
          PullRequestDetailTabs(selection: $tab)
          previewSection
        }
        .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 16)
      }
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .toolbar(.hidden, for: .tabBar)
    .safeAreaInset(edge: .bottom, spacing: 0) { previewActions }
    .task(id: scenePhase) {
      guard scenePhase == .active else { return }
      do {
        try await Task.sleep(for: .seconds(20))
        store.visit(request)
      } catch is CancellationError {
        // A fleeting navigation does not count as a read.
      } catch {}
    }
    .sheet(item: $action) { action in
      PreviewActionSheet(title: action.title, macName: store.macName(request.macID),
                         detail: "\(request.repository) #\(request.number)\n\(request.title)\nViewed version: \(request.headSHA)")
    }
  }

  @ViewBuilder
  private var previewSection: some View {
    switch tab {
    case .overview:
      VStack(spacing: 0) {
        PullRequestFactRow(title: "Checks", icon: "circle-dot", value: request.checksSummary)
        CompanionStyle.separator.frame(height: 1)
        PullRequestFactRow(title: "Version", icon: "git-commit-horizontal", value: String(request.headSHA.prefix(8)))
      }
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border, lineWidth: 1) }
      PullRequestCard {
        Text("Description").designFont(13, weight: .semibold, relativeTo: .footnote).textCase(.uppercase).foregroundStyle(CompanionStyle.secondaryText)
        Text(request.summary).designFont(15, relativeTo: .subheadline).lineSpacing(3).textSelection(.enabled)
      }
      PullRequestCard {
        HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Private review") }
          .designFont(15, weight: .semibold, relativeTo: .subheadline)
        Text("A private review does not publish an approval or comment.")
          .designFont(14, relativeTo: .subheadline).foregroundStyle(CompanionStyle.secondaryText)
        NavigationLink {
          unavailableSection("Review findings", symbol: "text.magnifyingglass")
            .navigationTitle("Review findings").navigationBarTitleDisplayMode(.inline)
            .toolbar(.visible, for: .navigationBar)
        } label: {
          HStack {
            Text("Review findings")
            Spacer()
            DesignIcon("chevron-right", size: 16)
          }.frame(minHeight: 44)
        }
      }
      Text("Actions must apply to the version you reviewed.").font(.footnote).foregroundStyle(.secondary)
    case .checks:
      Surface {
        Label(request.checksSummary, systemImage: "checkmark.shield").font(.subheadline)
        Text("This preview includes the checks summary. Connect a Mac to load individual checks.").font(.footnote).foregroundStyle(.secondary)
      }
    case .discussion:
      unavailableSection("Discussion", symbol: "bubble.left.and.bubble.right")
    case .files:
      unavailableSection("Changed files", symbol: "doc.on.doc")
    }
  }

  private func unavailableSection(_ title: LocalizedStringKey, symbol: String) -> some View {
    ContentUnavailableView(title, systemImage: symbol,
                           description: Text("Detail not loaded in this preview. Connected Macs provide requested PR detail without syncing task logs."))
  }

  private var previewActions: some View {
    actionLayout {
      Button { action = .review } label: {
        HStack(spacing: 7) { DesignIcon("search-check", size: 17); Text("Review") }.frame(maxWidth: .infinity)
      }
      .buttonStyle(PullRequestActionButtonStyle())
      .accessibilityLabel("Start private review")
      if request.state == .open, !request.isMine {
        Button { action = .approve } label: {
          HStack(spacing: 7) { DesignIcon("check", size: 18); Text("Approve") }.frame(maxWidth: .infinity)
        }
        .buttonStyle(PullRequestActionButtonStyle(prominent: true))
        .accessibilityLabel("Approve pull request")
      }
    }
    .padding(8)
    .background(CompanionStyle.surface.opacity(0.90), in: RoundedRectangle(cornerRadius: 32))
    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 32))
    .overlay { RoundedRectangle(cornerRadius: 32).strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
    .shadow(color: .black.opacity(0.12), radius: 12, y: 6)
    .padding(.horizontal, 12).padding(.bottom, 4)
  }

  @ViewBuilder private var previewMoreActions: some View {
    if request.state == .open {
      Menu {
        Button("Merge pull request", systemImage: "arrow.triangle.merge") { action = .merge }
        Button("Close pull request", systemImage: "xmark.circle", role: .destructive) { action = .close }
      } label: {
        Image(systemName: "ellipsis").frame(width: 44, height: 44)
      }
      .buttonStyle(.plain)
      .accessibilityLabel("More pull request actions")
    }
  }

  private var actionLayout: AnyLayout {
    textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
  }
}

private enum PRPreviewAction: String, Identifiable {
  case review, approve, merge, close
  var id: String {
    rawValue
  }

  var title: String {
    switch self {
    case .review: "Start private review"
    case .approve: "Approve pull request"
    case .merge: "Merge pull request"
    case .close: "Close pull request"
    }
  }
}

extension PullRequestState {
  var title: String {
    switch self {
    case .open: "Open"
    case .merged: "Merged"
    case .closed: "Closed"
    case .unknown: "Unknown"
    }
  }

  var symbol: String {
    switch self {
    case .open: "arrow.triangle.pull"
    case .merged: "arrow.triangle.merge"
    case .closed: "xmark.circle"
    case .unknown: "questionmark.circle"
    }
  }

  var designIcon: String {
    switch self {
    case .open: "git-pull-request"
    case .merged: "git-merge"
    case .closed: "git-pull-request-closed"
    case .unknown: "circle-help"
    }
  }

  var color: Color {
    switch self {
    case .open: CompanionStyle.successText
    case .merged: .purple
    case .closed: .red
    case .unknown: .secondary
    }
  }
}
