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
import Foundation
import ShiftingSync

/// Where a Home subject opens: its own page or sheet in the app, its page on its host, or nowhere, and why.
enum HomeLink: Equatable {
  case task(TaskRoute)
  case pullRequest(PullRequestSummary)
  case workItem(IssueRoute)
  case issue(HostIssueRoute)
  case sheet
  /// Outside the app: its Mac watches no repository with it.
  case web(URL)
  /// Its Mac's repository list isn't here yet, so nothing says where it opens.
  case waiting(String)
  case unavailable

  /// A button, link or chip for it opens something now.
  var opens: Bool {
    switch self {
    case .waiting, .unavailable: false
    default: true
    }
  }
}

extension Feed {
  /// The one rule for where a subject opens, so every button, link and chip agrees. Only its own Mac's list says which repositories
  /// open in the app: another Mac's repository of the same name may be on another host or read with another account.
  func link(_ subject: HomeSubject, on macID: UUID) -> HomeLink {
    switch subject.kind {
    case .task:
      return subject.taskID.map { .task(TaskRoute(macID: macID, taskID: $0)) } ?? .unavailable
    case .jira:
      return subject.ticket == nil ? .unavailable : .sheet
    case .note:
      return subject.workspaceID == nil || subject.workItemID == nil ? .unavailable : .sheet
    case .issue:
      if let workspace = subject.workspaceID, let id = subject.workItemID {
        return .workItem(IssueRoute(macID: macID, workspaceID: workspace, id: id))
      }
      return hosted(subject, on: macID) { repository, number in
        .issue(HostIssueRoute(macID: macID, workspaceID: repository.id, repository: repository.name, number: number))
      }
    case .pullRequest:
      return hosted(subject, on: macID) { repository, number in
        .pullRequest(sync.pullRequest(macID: macID, workspaceID: repository.id, number: number, store: store) ?? repository.pullRequest(number))
      }
    }
  }

  private func hosted(_ subject: HomeSubject, on macID: UUID, open: (ListedRepository, Int) -> HomeLink) -> HomeLink {
    guard let number = subject.number else { return .unavailable }
    if let workspace = subject.workspaceID {
      if let repository = listed(workspace, on: macID) {
        return open(repository, number)
      }
      // Without its Mac's list, a repository it watches can't be told from one it doesn't.
      if catalog(macID) == nil {
        return .waiting(sync.versionNotes[macID] ?? String(localized: "Waiting for this Mac's repository list."))
      }
    }
    return subject.page.map(HomeLink.web) ?? .unavailable
  }

  /// Its Mac's list as last read, whether or not the store shows it yet; nil until it is read, and once it expires.
  private func catalog(_ macID: UUID) -> ReadCatalog? {
    if case let .catalog(value) = sync.reads.state(.catalog, macID: macID).data {
      return value
    }
    return nil
  }

  /// The list decides once it is here. Until then, the repositories shown from the one before still open in the app.
  private func listed(_ workspace: String, on macID: UUID) -> ListedRepository? {
    if let catalog = catalog(macID) {
      return catalog.workspaces.first { $0.id == workspace }.map {
        ListedRepository(macID: macID, id: $0.id, name: $0.repository, provider: $0.provider, serverHost: $0.serverHost, account: $0.hostingAccountID)
      }
    }
    return store.repositories.first { $0.macID == macID && $0.id == workspace }.map {
      ListedRepository(macID: macID, id: $0.id, name: $0.name, provider: $0.provider, serverHost: $0.serverHost, account: nil)
    }
  }
}

/// A repository its Mac watches, enough to open one of its pull requests.
private struct ListedRepository {
  let macID: UUID
  let id: String
  let name: String
  let provider: String
  let serverHost: String
  let account: Int64?

  /// A pull request the store can't make yet, when it doesn't show this repository; its page fills in the rest as it reads the host.
  func pullRequest(_ number: Int) -> PullRequestSummary {
    PullRequestSummary(id: String(number), macID: macID, workspaceID: id, repository: name, hostingAccountID: account.map(String.init) ?? "", provider: provider,
                       serverHost: serverHost, number: number, title: "", author: "", reviewRequester: nil, requestedReviewers: [], reviewRequested: false,
                       isMine: false, isWatched: true, state: .unknown, summary: "", checksSummary: "", headSHA: "", updatedAt: .distantPast)
  }
}

extension HomeSubject {
  /// The page its Mac sent, checked again here: https, a host, no sign-in, search or redirect, and the very pull request or issue the
  /// subject names. Its host only ever comes from its Mac, as the ref doesn't say which one it is on.
  var page: URL? {
    guard let url, url.utf8.count <= 1024, !url.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains),
          let parts = URLComponents(string: url), parts.scheme?.lowercased() == "https", let host = parts.host, !host.isEmpty,
          parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
          let number, let hash = ref.lastIndex(of: "#"), ref[ref.index(after: hash)...] == String(number), hash != ref.startIndex
    else { return nil }
    let kinds = switch kind {
    case .pullRequest: ["pull", "-/merge_requests"]
    case .issue: ["issues", "-/issues"]
    case .task, .jira, .note: [String]()
    }
    let path = parts.path.lowercased()
    guard kinds.contains(where: { path.hasSuffix("/\(ref[..<hash])/\($0)/\(number)".lowercased()) }), !path.contains("/../"), !path.contains("/./") else { return nil }
    return parts.url
  }
}
