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

/// A repository's owner avatar as a rounded square, as on the desktop, or with `login` a person's as a circle: a colored
/// initial tile shows while the image loads and stays if it never arrives, so the line never reflows and an unreachable
/// avatar still reads as that owner. `repository` says which host the owner or person is on.
struct RepoAvatar: View {
  @Environment(AppStore.self) private var store
  let repository: String
  var login: String?
  var size: CGFloat = 16
  @ScaledMetric private var scale: CGFloat = 1

  private static let tiles: [(Color, Color)] = [(BQ.brandTint, BQ.brandText), (BQ.infoTint, BQ.info), (BQ.okTint, BQ.ok), (BQ.warnTint, BQ.warn),
                                                (BQ.mergedTint, BQ.merged), (BQ.badTint, BQ.bad), (BQ.pill, BQ.fg2)]

  var body: some View {
    let owner = login ?? repository.split(separator: "/").first.map(String.init) ?? repository
    let side = size * scale
    let tile = Self.tiles[Self.hash(owner) % Self.tiles.count]
    let shape = RoundedRectangle(cornerRadius: login == nil ? side * 0.28 : side / 2)
    ZStack {
      shape.fill(tile.0)
      Text(owner.prefix(1).uppercased()).font(.system(size: side * 0.58, weight: .bold)).foregroundStyle(tile.1)
      if let url = imageURL(owner, side: side) {
        AsyncImage(url: url) { $0.resizable().scaledToFill() } placeholder: { Color.clear }
          .clipShape(shape)
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
  }

  /// The desktop's stable hash, so a repository keeps its tile color across launches.
  static func hash(_ owner: String) -> Int {
    owner.lowercased().unicodeScalars.reduce(0) { ($0 * 31 + Int($1.value)) % 997 }
  }

  /// GitHub.com owners only: other hosts keep the tile, and sample data never goes to the network.
  private func imageURL(_ owner: String, side: CGFloat) -> URL? {
    let watched = store.repositories.first { $0.name.caseInsensitiveCompare(repository) == .orderedSame }
    guard !store.isPreview, watched.map({ $0.provider == "GITHUB" && $0.accountLabel.hasPrefix("github.com") }) ?? true,
          let login = owner.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) else { return nil }
    return URL(string: "https://avatars.githubusercontent.com/\(login)?s=\(Int(side * 3))")
  }
}

/// GitHub's or GitLab's mark, as the desktop shows a repository's host.
struct HostMark: View {
  let provider: String
  var size: CGFloat = 14
  @ScaledMetric private var scale: CGFloat = 1

  var body: some View {
    Image(provider == "GITLAB" ? "Host-gitlab" : "Host-github").resizable().scaledToFit().frame(width: size * scale, height: size * scale)
      .accessibilityLabel(provider == "GITLAB" ? "GitLab" : "GitHub")
  }
}

/// The agent's company mark, as the desktop shows it beside Claude, Codex or DeepSeek; nothing for an agent it doesn't know.
struct AgentMark: View {
  let agent: String
  var size: CGFloat = 14
  @ScaledMetric private var scale: CGFloat = 1

  var body: some View {
    if let brand = Self.brand(agent) {
      Image("Provider-\(brand)").resizable().scaledToFit().frame(width: size * scale, height: size * scale).accessibilityHidden(true)
    }
  }

  static func brand(_ agent: String) -> String? {
    let name = agent.lowercased()
    if name.hasPrefix("claude") {
      return "claude"
    }
    if name.hasPrefix("deepseek") {
      return "deepseek"
    }
    return name.hasPrefix("codex") || name.hasPrefix("openai") || name.hasPrefix("gpt") ? "openai" : nil
  }
}
