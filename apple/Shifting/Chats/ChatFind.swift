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
import SwiftUI

/// A message to go to, in a thread or not, with the words it was found by. One further back than what's held is asked for first,
/// with those around it.
struct ChatJump: Equatable {
  struct Place: Equatable {
    let id: UUID
    let number: Int
  }

  /// What shows it next: a page of messages, or the message once it's held, among the newest or in the stretch further back.
  enum Step: Equatable {
    case load(before: Int)
    case show(UUID, past: Bool)
    case gone
  }

  /// Going to the same message again is another jump.
  let id = UUID()
  let conversation: UUID
  let message: Place
  /// The message whose thread it's in.
  var thread: Place?
  var query: String?
  /// Its thread is open, so the topic under it has nothing left to do.
  var entered = false

  init(conversation: UUID, to message: ChatMessage, in thread: ChatMessage? = nil) {
    self.conversation = conversation
    self.message = Place(id: message.id, number: message.number)
    self.thread = thread.map { Place(id: $0.id, number: $0.number) }
    entered = thread != nil
  }

  init(_ hit: ChatHit, query: String) {
    conversation = hit.conversation
    message = Place(id: hit.message.id, number: hit.message.number)
    self.query = query
    if let thread = hit.message.thread, let under = hit.under {
      self.thread = Place(id: thread, number: under)
    }
  }

  /// What a chat looks for: the message, or in the topic of one in a thread the message that thread is under. Nil when it isn't there.
  func target(in conversation: UUID?, under: UUID?) -> Place? {
    guard conversation == self.conversation else { return nil }
    return under == nil ? entered ? nil : thread ?? message : under == thread?.id ? message : nil
  }

  func step(in conversation: ChatConversation, under: UUID?) -> Step? {
    guard let target = target(in: conversation.id, under: under) else { return nil }
    func has(_ messages: [ChatMessage]?) -> Bool {
      messages?.contains { $0.id == target.id } == true
    }
    guard let under else {
      return has(conversation.messages) ? .show(target.id, past: false) : has(conversation.past?.messages) ? .show(target.id, past: true)
        : .load(before: target.number + ChatLimits.page / 2 + 1)
    }
    // A thread is held from its newest reply back.
    guard let thread = conversation.threads[under], !thread.loading else { return nil }
    return target.id == under || has(thread.messages) ? .show(target.id, past: false) : thread.whole ? .gone : .load(before: thread.start)
  }
}

/// The words of a search, and where they stand in what it found.
enum ChatFind {
  /// What was typed as the server takes it.
  static func query(_ typed: String) -> String {
    String(ChatText.cleaned(typed.split(whereSeparator: \.isWhitespace).joined(separator: " ")).prefix(ChatLimits.search)).trimmingCharacters(in: .whitespaces)
  }

  static func hasAll(_ query: String, _ text: String) -> Bool {
    query.split(separator: " ").allSatisfy { text.localizedCaseInsensitiveContains($0) }
  }

  /// A text with each word found on the mark's color.
  static func marked(_ text: AttributedString, _ query: String) -> AttributedString {
    var marked = text
    for word in query.split(separator: " ") {
      var rest = text[text.startIndex...]
      while let found = rest.range(of: word, options: .caseInsensitive) {
        marked[found].swiftUI.backgroundColor = Slate.mark
        rest = text[found.upperBound...]
      }
    }
    return marked
  }

  /// What a message says from a little before the first word found, for a line too short for all of it.
  static func excerpt(_ message: ChatMessage, _ query: String, lead: Int) -> String {
    func first(_ text: String) -> String.Index? {
      query.split(separator: " ").compactMap { text.range(of: $0, options: .caseInsensitive)?.lowerBound }.min()
    }
    var words = message.words
    if first(words) == nil {
      // One found in a link's address alone shows only in what was written.
      words = message.text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }
    guard let at = first(words), let from = words.index(at, offsetBy: -lead, limitedBy: words.startIndex), from > words.startIndex else { return words }
    return "…" + words[(words[from ..< at].firstIndex(of: " ").map(words.index(after:)) ?? at)...]
  }
}

extension ChatState {
  /// What a search for these words has so far. Until its own answer comes, the messages held that have them all stay.
  func hits(_ query: String, within: UUID?) -> (hits: [ChatHit], waiting: Bool, next: Int?) {
    let held = within == nil ? searched : searchedWithin
    guard !query.isEmpty, let held, held.within == within else { return ([], !query.isEmpty, nil) }
    return held.query == query ? (held.hits, false, held.more ? held.page + 1 : nil) : (held.hits.filter { ChatFind.hasAll(query, $0.message.text) }, true, nil)
  }
}
