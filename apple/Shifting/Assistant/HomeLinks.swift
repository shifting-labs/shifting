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
  /// Outside the app: its Mac watches no repository with it, and this iPhone has no sign-in for its host.
  case web(URL)
  /// Its Mac's repository list isn't here, and this iPhone kept none, so nothing says where it opens.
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
  /// open in the app: another Mac's repository of the same name may be on another host or read with another account. One no Mac
  /// lists opens in the app too when this iPhone has its own sign-in for that exact host.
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
        .issue(HostIssueRoute(macID: macID, workspaceID: repository.id, repository: repository.repository, number: number))
      }
    case .pullRequest:
      return hosted(subject, on: macID) { repository, number in
        sync.pullRequest(macID: macID, workspaceID: repository.id, number: number, store: store).map(HomeLink.pullRequest) ?? .unavailable
      }
    }
  }

  /// A link to a pull request or issue that is exactly its own page on the host of one of this iPhone's sign-ins, opened in the app
  /// for `macID`; nil for any other link.
  func phoneLink(_ url: URL, on macID: UUID) -> HomeLink? {
    guard let page = sync.phonePage(url, store: store) else { return nil }
    let workspaceID = page.repository.workspaceID
    if page.pullRequest {
      return sync.pullRequest(macID: macID, workspaceID: workspaceID, number: page.number, store: store).map(HomeLink.pullRequest)
    }
    return .issue(HostIssueRoute(macID: macID, workspaceID: workspaceID, repository: page.repository.name, number: page.number))
  }

  private func hosted(_ subject: HomeSubject, on macID: UUID, open: (ReadWorkspace, Int) -> HomeLink) -> HomeLink {
    guard let number = subject.number else { return .unavailable }
    // Only this iPhone names a repository no Mac lists.
    if let workspace = subject.workspaceID, PhoneRepository(workspaceID: workspace) == nil {
      // Its Mac's list decides once it is here; until then, the one this iPhone kept.
      if let repository = sync.repository(workspace, macID: macID) {
        return open(repository, number)
      }
      // Without its Mac's list, a repository it watches can't be told from one it doesn't.
      if catalog(macID) == nil {
        return .waiting(sync.versionNotes[macID] ?? String(localized: "Waiting for this Mac's repository list."))
      }
    }
    guard let page = subject.page else { return .unavailable }
    // Read here only when the page is that repository's very own, as the ref names it.
    if let found = sync.phonePage(page, store: store), let hash = subject.ref.lastIndex(of: "#"),
       found.repository.name.caseInsensitiveCompare(subject.ref[..<hash]) == .orderedSame
    {
      return open(found.repository.workspace, number)
    }
    return .web(page)
  }

  /// Its Mac's list as last read, whether or not the store shows it yet; nil until it is read, and once it expires.
  private func catalog(_ macID: UUID) -> ReadCatalog? {
    if case let .catalog(value) = sync.reads.state(.catalog, macID: macID).data {
      return value
    }
    return nil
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
