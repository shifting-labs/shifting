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
import CryptoKit
import SwiftUI

/// The one avatar view: a repository owner's as a rounded square, or a person's (`login`) as a circle, as on the desktop. A
/// colored initial tile shows while the image loads and stays if it never arrives, so the line never reflows. `repository` says
/// which host the name belongs to; only GitHub.com names load an image.
struct Avatar: View {
  @Environment(AppStore.self) private var store
  let repository: String
  var login: String?
  var size: CGFloat = 16
  @ScaledMetric private var scale: CGFloat = 1
  @State private var image: UIImage?

  private static let tiles: [(Color, Color)] = [(SH.brandTint, SH.brandText), (SH.infoTint, SH.info), (SH.okTint, SH.ok), (SH.warnTint, SH.warn),
                                                (SH.mergedTint, SH.merged), (SH.badTint, SH.bad), (SH.pill, SH.fg2)]

  var body: some View {
    let name = login ?? repository.split(separator: "/").first.map(String.init) ?? repository
    let side = size * scale
    let tile = Self.tiles[Self.hash(name) % Self.tiles.count]
    let shape = RoundedRectangle(cornerRadius: login == nil ? side * 0.28 : side / 2)
    // Sample data never goes to the network.
    let url = store.isPreview || !store.isOnGitHubCom(repository) ? nil : AvatarImages.url(name)
    ZStack {
      shape.fill(tile.0)
      Text(name.prefix(1).uppercased()).font(.system(size: side * 0.58, weight: .bold)).foregroundStyle(tile.1)
      if let shown = image ?? url.flatMap(AvatarImages.cached) {
        Image(uiImage: shown).resizable().scaledToFill().clipShape(shape)
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
    .task(id: url) {
      if let url {
        image = await AvatarImages.load(url)
      }
    }
  }

  /// The desktop's stable hash, so a name keeps its tile color across launches.
  static func hash(_ name: String) -> Int {
    name.lowercased().unicodeScalars.reduce(0) { ($0 * 31 + Int($1.value)) % 997 }
  }
}

/// Every avatar image: one address per name whatever size it shows at, downloaded at most once a week, decoded and shrunk off
/// the main thread, then kept in memory and on disk, so a face known from an earlier run draws on the first frame instead of its
/// letter tile. A row that leaves the screen doesn't cancel a download others wait for.
@MainActor
enum AvatarImages {
  /// A repository's people are few and their faces rarely change, so a saved face is asked for again only after this long.
  static let refreshAfter: TimeInterval = 7 * 86400
  /// The faces kept on disk; the least recently downloaded go first.
  static let maximumFiles = 500
  private static let memory = NSCache<NSURL, UIImage>()
  private static var loading: [URL: Task<UIImage?, Never>] = [:]
  /// Addresses downloaded this run.
  private static var fresh: Set<URL> = []
  static var directory = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?.appending(path: "Avatars", directoryHint: .isDirectory)
  static var session = URLSession.shared

  /// `github.com/‹name›.png` redirects to the name's own avatar; `avatars.githubusercontent.com/‹name›` answers an organization
  /// with the default octocat. 120 px covers the largest avatar at 3x.
  static func url(_ name: String) -> URL? {
    name.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed).flatMap { URL(string: "https://github.com/\($0).png?size=120") }
  }

  static func cached(_ url: URL) -> UIImage? {
    if let image = memory.object(forKey: url as NSURL) {
      return image
    }
    guard let file = file(url), let image = UIImage(contentsOfFile: file.path) else { return nil }
    memory.setObject(image, forKey: url as NSURL)
    return image
  }

  /// Nil when it can't be read; a saved face or the tile stays, and the next appearance tries again.
  static func load(_ url: URL) async -> UIImage? {
    if fresh.contains(url) || savedRecently(url), let image = cached(url) {
      return image
    }
    let download = loading[url] ?? Task {
      defer { loading[url] = nil }
      guard let (data, response) = try? await session.data(from: url), (response as? HTTPURLResponse)?.statusCode == 200,
            let (image, png) = await Task.detached(operation: { () -> (UIImage, Data)? in
              guard let image = UIImage(data: data)?.preparingThumbnail(of: CGSize(width: 120, height: 120)), let png = image.pngData() else { return nil }
              return (image, png)
            }).value
      else { return nil }
      memory.setObject(image, forKey: url as NSURL)
      fresh.insert(url)
      if let file = file(url) {
        let limit = maximumFiles
        Task.detached(priority: .utility) {
          let folder = file.deletingLastPathComponent()
          try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
          try? png.write(to: file, options: .atomic)
          let saved = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
          let oldest = saved.sorted { modified($0) < modified($1) }
          for extra in oldest.prefix(max(0, saved.count - limit)) {
            try? FileManager.default.removeItem(at: extra)
          }
        }
      }
      return image
    }
    loading[url] = download
    return await download.value ?? cached(url)
  }

  private static func savedRecently(_ url: URL) -> Bool {
    file(url).map { Date.now.timeIntervalSince(modified($0)) < refreshAfter } ?? false
  }

  nonisolated static func modified(_ file: URL) -> Date {
    (try? file.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
  }

  static func file(_ url: URL) -> URL? {
    directory?.appending(path: SHA256.hash(data: Data(url.absoluteString.utf8)).map { String(format: "%02x", $0) }.joined() + ".png")
  }
}

/// A Mac as rows name it: its glyph in its color, its name, and a dot while it's asleep or needs an update.
struct MacLabel: View {
  let mac: MacBadge
  var size: CGFloat = 14

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon(mac.icon, size: size).foregroundStyle(mac.color)
      Text(mac.name).lineLimit(1)
      if !mac.online || mac.needsUpdate {
        Circle().fill(mac.dot).frame(width: 7, height: 7)
      }
    }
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
