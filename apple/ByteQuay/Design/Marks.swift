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
  @State private var image: UIImage?

  private static let tiles: [(Color, Color)] = [(BQ.brandTint, BQ.brandText), (BQ.infoTint, BQ.info), (BQ.okTint, BQ.ok), (BQ.warnTint, BQ.warn),
                                                (BQ.mergedTint, BQ.merged), (BQ.badTint, BQ.bad), (BQ.pill, BQ.fg2)]

  var body: some View {
    let owner = login ?? repository.split(separator: "/").first.map(String.init) ?? repository
    let side = size * scale
    let tile = Self.tiles[Self.hash(owner) % Self.tiles.count]
    let shape = RoundedRectangle(cornerRadius: login == nil ? side * 0.28 : side / 2)
    let url = imageURL(owner, side: side)
    ZStack {
      shape.fill(tile.0)
      Text(owner.prefix(1).uppercased()).font(.system(size: side * 0.58, weight: .bold)).foregroundStyle(tile.1)
      if let shown = image ?? url.flatMap(AvatarImages.cached) {
        Image(uiImage: shown).resizable().scaledToFill().clipShape(shape)
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
    // AsyncImage keeps the tile for good once a scrolling list cancels its load; this loads again whenever the row returns.
    .task(id: url) {
      if let url {
        image = await AvatarImages.load(url)
      }
    }
  }

  /// The desktop's stable hash, so a repository keeps its tile color across launches.
  static func hash(_ owner: String) -> Int {
    owner.lowercased().unicodeScalars.reduce(0) { ($0 * 31 + Int($1.value)) % 997 }
  }

  /// GitHub.com owners only: other hosts keep the tile, and sample data never goes to the network. `github.com/‹name›.png`
  /// redirects to the owner's own avatar; `avatars.githubusercontent.com/‹name›` answers an organization with the default octocat.
  private func imageURL(_ owner: String, side: CGFloat) -> URL? {
    let watched = store.repositories.first { $0.name.caseInsensitiveCompare(repository) == .orderedSame }
    guard !store.isPreview, watched.map({ $0.provider == "GITHUB" && $0.accountLabel.hasPrefix("github.com") }) ?? true,
          let login = owner.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) else { return nil }
    return URL(string: "https://github.com/\(login).png?size=\(Int(side * 3))")
  }
}

/// Avatars loaded this run, kept in memory so rows that scroll back show them at once. Each one downloads once at a time, and a
/// row that leaves the screen doesn't cancel the download others are waiting for.
@MainActor
enum AvatarImages {
  private static let memory = NSCache<NSURL, UIImage>()
  private static var loading: [URL: Task<UIImage?, Never>] = [:]

  static func cached(_ url: URL) -> UIImage? {
    memory.object(forKey: url as NSURL)
  }

  /// Nil when it can't be read; the tile stays, and the next appearance tries again.
  static func load(_ url: URL) async -> UIImage? {
    if let image = cached(url) {
      return image
    }
    let download = loading[url] ?? Task {
      defer { loading[url] = nil }
      guard let (data, response) = try? await URLSession.shared.data(from: url), (response as? HTTPURLResponse)?.statusCode == 200,
            let image = UIImage(data: data) else { return nil }
      memory.setObject(image, forKey: url as NSURL)
      return image
    }
    loading[url] = download
    return await download.value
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
