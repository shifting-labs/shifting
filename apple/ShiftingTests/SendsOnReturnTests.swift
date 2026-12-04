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
@testable import Shifting
import SwiftUI
import Testing
import UIKit

/// A draft for each of two Macs, as Home keeps them, and what was sent from the one shown.
@MainActor @Observable
private final class ReturnModel {
  var drafts = ["first": "", "second": ""]
  var shown = "first"
  var sent: [String] = []
  /// A send takes the words, as every field's does; else it's refused.
  var takes = true

  var text: String {
    get { drafts[shown] ?? "" }
    set { drafts[shown] = newValue }
  }

  func send() {
    let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !words.isEmpty else { return }
    sent.append("\(shown): \(words)")
    if takes {
      text = ""
    }
  }
}

private struct ReturnField: View {
  @Bindable var model: ReturnModel

  var body: some View {
    SendsOnReturn(owner: model.shown, text: $model.text, send: model.send) { text in
      TextField("Message", text: text, axis: .vertical).lineLimit(1 ... 6).submitLabel(.send).measuredOnce()
    }
  }
}

@MainActor
struct SendsOnReturnTests {
  /// With SwiftUI's own field, as its keyboard types: Return sends once and empties the field, again for the same words, and a second
  /// Return sends nothing more. Refused, the words stay as they were, without the new line. With nothing to send, no new line stays.
  @Test func returnSendsOnceAndLeavesNothingBehind() async throws {
    try await withField { model, view in
      for count in 1 ... 2 {
        view.insertText("Typed words")
        view.insertText("\n")
        try await settle()
        #expect(model.sent == Array(repeating: "first: Typed words", count: count))
        #expect(model.text.isEmpty && view.text.isEmpty, "[\(model.text)] [\(view.text ?? "")]")
        view.insertText("\n")
        try await settle()
        #expect(model.sent.count == count && model.text.isEmpty && view.text.isEmpty, "[\(model.text)] [\(view.text ?? "")]")
      }
      view.insertText("Typed words")
      view.insertText("\n")
      view.insertText("\n")
      try await settle()
      #expect(model.sent.count == 3 && model.text.isEmpty && view.text.isEmpty, "two at once: \(model.sent) [\(model.text)]")
      model.takes = false
      view.insertText("Typed words ")
      view.insertText("\n")
      try await settle()
      #expect(model.sent.count == 4 && model.text == "Typed words " && view.text == "Typed words ", "refused: [\(model.text)] [\(view.text ?? "")]")
      model.text = "  "
      try await settle()
      view.insertText("\n")
      try await settle()
      #expect(model.sent.count == 4 && model.text == "  " && view.text == "  ", "only spaces: [\(model.text)]")
    }
  }

  /// Nothing else sends: a new line in the middle, pasted lines, words put in by the app, and what another Mac's draft has once it's
  /// shown, even as Return was typed for the first. Words typed right after Return aren't lost.
  @Test func onlyTheFieldsOwnReturnSends() async throws {
    try await withField { model, view in
      view.insertText("Typed words")
      view.selectedRange = NSRange(location: 5, length: 0)
      view.insertText("\n")
      try await settle()
      #expect(model.sent.isEmpty && model.text == "Typed\n words")
      model.text = ""
      try await settle()
      view.insertText("Pasted\nlines\n")
      try await settle()
      #expect(model.sent.isEmpty && model.text == "Pasted\nlines\n")
      for words in ["", "Restored", "Restored\n", "Dictated words"] {
        model.text = words
        try await settle()
        #expect(model.sent.isEmpty && model.text == words && view.text == words)
      }
      model.drafts = ["first": "First", "second": "First\n"]
      try await settle()
      model.shown = "second"
      try await settle()
      #expect(model.sent.isEmpty && model.drafts == ["first": "First", "second": "First\n"])
      model.shown = "first"
      try await settle()
      view.insertText("\n")
      model.shown = "second"
      try await settle()
      #expect(model.sent.isEmpty && model.drafts["second"] == "First\n" && model.drafts["first"]?.hasPrefix("First") == true, "\(model.drafts)")

      model.drafts = ["first": "", "second": ""]
      model.shown = "first"
      try await settle()
      view.insertText("Typed words")
      view.insertText("\n")
      view.insertText("more")
      try await settle()
      let sentOnce = model.sent == ["first: Typed words"] && model.text == "more"
      let keptAll = model.sent.isEmpty && model.text == "Typed words\nmore"
      #expect(sentOnce || keptAll, "\(model.sent) [\(model.text)]")
    }
  }

  /// Another Mac's draft shows before a Return is handled. The Return is dropped: that draft isn't changed or sent, the same words or
  /// not, and the first keeps its own. Return then works for either. Back on the first in time, only its own words can go, and once.
  @Test func aReturnIsOnlyForTheDraftItWasTypedIn() async throws {
    for other in ["First\n", "First", "Second", ""] {
      try await withField { model, view in
        model.drafts = ["first": "First", "second": other]
        try await settle()
        view.insertText("\n")
        model.shown = "second"
        try await settle()
        let kept = model.drafts["first"]?.trimmingCharacters(in: .newlines) == "First"
        #expect(model.sent.isEmpty && model.drafts["second"] == other && kept, "other [\(other)]: sent \(model.sent), drafts \(model.drafts)")

        model.drafts = ["first": "", "second": ""]
        model.sent = []
        for mac in ["second", "first"] {
          model.shown = mac
          try await settle()
          view.insertText("Typed words")
          view.insertText("\n")
          try await settle()
          #expect(model.sent.last == "\(mac): Typed words" && model.text.isEmpty && view.text.isEmpty, "\(mac) after [\(other)]: \(model.sent) [\(model.text)]")
        }
        #expect(model.sent.count == 2, "\(model.sent)")
      }
      try await withField { model, view in
        model.drafts = ["first": "First", "second": other]
        try await settle()
        view.insertText("\n")
        model.shown = "second"
        model.shown = "first"
        try await settle()
        let kept = model.sent.isEmpty ? model.drafts["first"]?.trimmingCharacters(in: .newlines) == "First" : model.drafts["first"]?.isEmpty == true
        #expect([[], ["first: First"]].contains(model.sent) && model.drafts["second"] == other && kept, "back, other [\(other)]: sent \(model.sent), drafts \(model.drafts)")
      }
    }
  }

  private func withField(_ body: (ReturnModel, UITextView) async throws -> Void) async throws {
    await OnScreen.take()
    defer { OnScreen.free() }
    let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let model = ReturnModel()
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: ReturnField(model: model))
    window.makeKeyAndVisible()
    defer { window.isHidden = true }
    try await settle()
    let view = try #require(textView(in: window))
    #expect(view.becomeFirstResponder())
    try await settle()
    try await body(model, view)
  }

  private func textView(in view: UIView) -> UITextView? {
    view as? UITextView ?? view.subviews.lazy.compactMap { textView(in: $0) }.first
  }

  /// Long enough for SwiftUI to take a change and give the field its text.
  private func settle() async throws {
    try await Task.sleep(for: .milliseconds(250))
  }
}
