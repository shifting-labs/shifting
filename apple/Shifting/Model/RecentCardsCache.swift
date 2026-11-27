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

/// Minimal local navigation cards. They never carry a description, patch, or head used to authorize a write.
struct RecentCardsCache {
  static let maximumBytes = 4 * 1024 * 1024
  static var defaultFile: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
      .appending(path: "CompanionRecent", directoryHint: .isDirectory).appending(path: "cards.json")
  }

  let file: URL?

  func load(scope: String, sources: [UUID: SourceRevision], now: Date = .now) -> [PullRequestSummary] {
    guard let file else { return [] }
    do {
      let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Self.maximumBytes + 1
      guard size <= Self.maximumBytes else { throw CocoaError(.fileReadCorruptFile) }
      let saved = try JSONDecoder().decode(Saved.self, from: Data(contentsOf: file))
      guard saved.version == 1, saved.scope == scope, saved.cards.count <= 500 else { return [] }
      return saved.cards.filter { card in
        sources[card.macID] != nil && saved.sources?[card.macID.uuidString] == sources[card.macID] && card.id.utf8.count <= 256 && card.workspaceID.utf8.count <= 256 && card.title.utf8.count <= 2000 && card.repository.utf8.count <= 1600
          && card.headSHA.isEmpty && card.summary.isEmpty && card.number > 0 && card.isRetained(at: now)
      }
    } catch { return [] }
  }

  func save(_ cards: [PullRequestSummary], scope: String, sources: [UUID: SourceRevision], now: Date = .now) {
    guard let file else { return }
    do {
      let data = try JSONEncoder().encode(Saved(version: 1, scope: scope, cards: cards.filter { $0.isRetained(at: now) }.prefix(500).map(\.recentCard), sources: Dictionary(uniqueKeysWithValues: sources.map { ($0.key.uuidString, $0.value) })))
      guard data.count <= Self.maximumBytes else { throw CocoaError(.fileWriteOutOfSpace) }
      var folder = file.deletingLastPathComponent()
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
      var values = URLResourceValues()
      values.isExcludedFromBackup = true
      try folder.setResourceValues(values)
    } catch { clear() }
  }

  func clear() {
    if let file {
      try? FileManager.default.removeItem(at: file)
    }
  }

  private struct Saved: Codable {
    let version: Int
    let scope: String
    let cards: [PullRequestSummary]
    let sources: [String: SourceRevision]?
  }
}

extension PullRequestSummary {
  var recentCard: Self {
    Self(id: id, macID: macID, workspaceID: workspaceID, repository: repository, hostingAccountID: hostingAccountID, provider: provider,
         serverHost: serverHost, number: number, title: title, author: author, reviewRequester: reviewRequester, requestedReviewers: [],
         reviewRequested: reviewRequested, isMine: isMine, isWatched: isWatched, state: state, summary: "", checksSummary: "Open to refresh", headSHA: "", updatedAt: updatedAt,
         // The row's check and comment counts as last seen, as the design's Recent rows show them.
         expiresAt: expiresAt, draft: draft, checks: checks, comments: comments)
  }
}
