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

  var body: some View {
    let name = login ?? repository.split(separator: "/").first.map(String.init) ?? repository
    let side = size * scale
    // Faces are all round, with one or two neutral letters until the image shows.
    let shape = Circle()
    // Sample data never goes to the network.
    let url = store.isPreview || !store.isOnGitHubCom(repository) ? nil : AvatarImages.url(name)
    ZStack {
      shape.fill(Slate.muted)
      // Not under the image, which may be partly transparent.
      if let shown = image ?? url.flatMap(AvatarImages.cached) {
        Image(uiImage: shown).resizable().scaledToFill().clipShape(shape)
      } else {
        Text(name.prefix(login != nil ? 2 : 1).uppercased())
          .font(.custom("Geist-Regular", fixedSize: side * 0.42)).foregroundStyle(Slate.foreground)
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
          // Each file's date is read once: a sort that reads them as it compares makes thousands of reads for a full folder.
          let oldest = saved.map { ($0, modified($0)) }.sorted { $0.1 < $1.1 }.map(\.0)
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

/// The host's mark in a row tile, as the desktop's settings show it: GitHub's in the text colour, GitLab's in its orange.
struct HostTile: View {
  let provider: HostingAccount.Provider
  @ScaledMetric private var scale: CGFloat = 1

  var body: some View {
    Image("Host-\(provider.rawValue.lowercased())").resizable().scaledToFit().frame(width: 16 * min(scale, 1.6), height: 16 * min(scale, 1.6))
      .foregroundStyle(Slate.foreground).accessibilityHidden(true).slateTile(32)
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
