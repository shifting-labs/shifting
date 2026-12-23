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

/// A pull request or an issue on GitHub.com. GitHub answers /issues/{number} for a pull request too, so which one it is shows once
/// it's read.
struct ChatItem: Hashable {
  /// As typed; GitHub takes any case.
  let repository: String
  let number: Int

  var url: URL? {
    URL(string: "https://github.com/\(repository)/issues/\(number)")
  }

  /// A pull request's own page, once it's known to be one: the app opens each kind on its own screen.
  var pullURL: URL? {
    URL(string: "https://github.com/\(repository)/pull/\(number)")
  }

  /// `owner/repo#12`, the same for each way it's written.
  var key: String {
    "\(repository)#\(number)".lowercased()
  }
}

/// Something a message links, in the same rules as the Mac's `links.ts`: a pull request or issue, a review comment on one, or any
/// other page.
struct ChatLink: Equatable, Identifiable {
  enum Kind: Equatable {
    case item(ChatItem)
    case comment(ChatItem, id: Int64)
    case page(title: String, place: String)
  }

  let id: String
  let url: URL
  let kind: Kind

  /// What a message links, in order and each once, leaving out what stands in code.
  static func links(in text: String) -> [ChatLink] {
    let code = NSRange(text.startIndex..., in: text)
    let spoken = Self.code.stringByReplacingMatches(in: text, range: code, withTemplate: " ")
    var seen: Set<String> = []
    return found.matches(in: spoken, range: NSRange(spoken.startIndex..., in: spoken)).compactMap { match in
      guard let range = Range(match.range, in: spoken), let link = link(String(spoken[range])), seen.insert(link.id).inserted else { return nil }
      return link
    }
  }

  private static func link(_ words: String) -> ChatLink? {
    words.lowercased().hasPrefix("http") && words.contains("://") ? page(words) : item(written: words)
  }

  /// A text with each pull request, issue and comment it links as the number alone, where there's little room.
  static func withNumbers(_ text: String) -> String {
    let words = NSMutableString(string: text)
    // From the end, so the places before stay true.
    for match in found.matches(in: text, range: NSRange(text.startIndex..., in: text)).reversed() {
      switch link(words.substring(with: match.range))?.kind {
      case let .item(item)?, let .comment(item, _)?: words.replaceCharacters(in: match.range, with: "#\(item.number)")
      case .page?, nil: break
      }
    }
    return words as String
  }

  /// A topic about a pull request or issue is named `owner/repo#12 Its title`, which reads as `#12 Its title`; any other topic is its
  /// own words.
  static func topic(_ name: String) -> (item: ChatItem, short: String)? {
    guard case let .item(item) = links(in: name).first?.kind, name.lowercased().split(separator: " ").first.map(String.init) == item.key,
          let mark = name.firstIndex(of: "#") else { return nil }
    return (item, String(name[mark...]))
  }

  /// A message as Markdown for the screen: `owner/repo#12` becomes a link and `@name` stands out for the people `named`, but not in code
  /// or in an address.
  static func linked(_ text: String, named: Set<String> = [], url: (ChatItem) -> URL?) -> String {
    let all = NSRange(location: 0, length: text.utf16.count)
    let words = NSMutableString(string: text)
    let coded = code.matches(in: text, range: all).map(\.range)
    let links = found.matches(in: text, range: all).map(\.range)
    let changes = links.compactMap { range -> (NSRange, String)? in
      let word = words.substring(with: range)
      // Words already in a Markdown link stay as they are.
      guard range.location == 0 || words.substring(with: NSRange(location: range.location - 1, length: 1)) != "[", !word.contains("://"),
            case let .item(item)? = item(written: word)?.kind, let url = url(item) else { return nil }
      return (range, "[\(word)](\(url.absoluteString))")
    } + mention.matches(in: text, range: all).map(\.range).compactMap { range in
      let word = words.substring(with: range)
      return named.contains(word.dropFirst().lowercased()) && !links.contains { NSIntersectionRange($0, range).length > 0 } ? (range, "**\(word)**") : nil
    }
    // From the end, so the places before stay true.
    for (range, word) in changes.sorted(by: { $0.0.location > $1.0.location }) where !coded.contains(where: { NSIntersectionRange($0, range).length > 0 }) {
      words.replaceCharacters(in: range, with: word)
    }
    return words as String
  }

  /// The words without each line that is only a link in `ids`, for what already shows as a card under them.
  static func without(_ ids: Set<String>, in text: String) -> String {
    ids.isEmpty ? text : text.split(separator: "\n", omittingEmptySubsequences: false).filter { line in
      let word = line.trimmingCharacters(in: .whitespaces)
      return !(page(word).map { ids.contains($0.id) && $0.url.absoluteString == word } ?? false)
    }.joined(separator: "\n").trimmingCharacters(in: .newlines)
  }

  /// A web address, or `owner/repo#12`, which never starts inside an address or a word.
  /// The patterns are the Mac's own, which both apps' tests hold to the same examples.
  private static let found = pattern(
    #"https?://[^\s<>()\]]*[^\s<>()\].,!?;:'"*]|(?<![\p{L}\p{N}_&/.-])[a-z0-9][a-z0-9-]*/[a-z0-9_.-]+#[1-9][0-9]*(?![\p{L}\p{N}_])"#, .caseInsensitive
  )
  private static let mention = pattern(#"(?<![\w/@.-])@[a-z0-9][a-z0-9-]{0,38}"#, .caseInsensitive)
  // ponytail: fenced and inline code only; a link in code indented by four spaces still counts as one.
  private static let code = pattern(
    #"^ {0,3}(`{3,}|~{3,})[^\n]*(?:\n[\s\S]*?(?:^ {0,3}\1[`~]*[ \t]*$|\z)|$)|(?<!`)(`+)(?!`)[\s\S]*?(?<!`)\2(?!`)"#, .anchorsMatchLines
  )

  private static func pattern(_ pattern: String, _ options: NSRegularExpression.Options) -> NSRegularExpression {
    // Fixed patterns, which the tests compile.
    try! NSRegularExpression(pattern: pattern, options: options)
  }

  private static func item(written words: String) -> ChatLink? {
    let parts = words.split(separator: "#")
    return parts.count == 2 ? item(repository: String(parts[0]), number: String(parts[1])) : nil
  }

  private static func item(repository: String, number: String) -> ChatLink? {
    guard repository.wholeMatch(of: /[A-Za-z0-9][A-Za-z0-9-]*\/[A-Za-z0-9_.-]+/) != nil, number.wholeMatch(of: /[1-9][0-9]{0,8}/) != nil,
          let number = Int(number) else { return nil }
    let item = ChatItem(repository: repository, number: number)
    return item.url.map { ChatLink(id: item.key, url: $0, kind: .item(item)) }
  }

  private static func page(_ words: String) -> ChatLink? {
    guard let url = URL(string: words), let parts = URLComponents(url: url, resolvingAgainstBaseURL: false), let name = parts.host, !name.isEmpty else { return nil }
    let host = name.lowercased().replacing(/^www\./, with: "")
    let path = parts.path.split(separator: "/").map(String.init)
    func page(_ title: String, _ place: String) -> ChatLink {
      ChatLink(id: words, url: url, kind: .page(title: title, place: place))
    }
    if host == "github.com", path.count >= 4 {
      let repository = path[0] + "/" + path[1]
      let rest = path.dropFirst(4)
      // Any tab of a pull request is still that pull request, but for one commit of it.
      let sha = path[2] == "commit" ? path[3] : path[2] == "pull" && ["commits", "changes"].contains(rest.first) ? rest.dropFirst().first : nil
      let item = ["pull", "issues"].contains(path[2]) ? item(repository: repository, number: path[3]) : nil
      if path[2] == "pull", case let .item(about) = item?.kind, let comment = parts.fragment?.wholeMatch(of: /(?:discussion_)?r([1-9][0-9]{0,17})/),
         let id = Int64(comment.1)
      {
        return ChatLink(id: "comment:\(id)", url: url, kind: .comment(about, id: id))
      }
      if let sha, sha.wholeMatch(of: /[0-9a-fA-F]{7,40}/) != nil {
        return page(String(localized: "Commit \(String(sha.prefix(7)))"), repository)
      }
      if let item {
        return item
      }
      if path[2] == "blob", let file = rest.last {
        let lines = parts.fragment?.prefixMatch(of: /L([0-9]+)(?:-L([0-9]+))?/)
        return page(file + (lines.map { ":\($0.1)" + ($0.2.map { "–\($0)" } ?? "") } ?? ""), repository)
      }
    }
    return page(path.isEmpty ? host : path.joined(separator: "/"), host)
  }
}
