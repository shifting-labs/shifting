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
import UIKit

/// A sideways drag on a view inside Home's scroll: it takes a finger that moves more sideways than up or down, so the page still
/// scrolls under it, and never one that starts within 20 points of the screen's left edge (iOS's back) or in a box that scrolls
/// sideways itself. `began` gets the start in the view's own space and says whether this drag is the view's; a card's swipe and the
/// window's around it both see each drag, and the window leaves one that starts on a card.
struct SidewaysSwipe: ViewModifier {
  var enabled = true
  let began: (CGPoint) -> Bool
  let changed: (CGFloat) -> Void
  /// The distance and the speed, in points a second, at the lift.
  let ended: (CGFloat, CGFloat) -> Void
  /// Before iOS 18: whether this drag is the view's, decided on its first move.
  @State var taken: Bool?
  /// Before iOS 18: a drag is on, however it ends.
  @GestureState private var dragging = false

  func body(content: Content) -> some View {
    if #available(iOS 18.0, *) {
      content.gesture(SidewaysPan(enabled: enabled, began: began, changed: changed, ended: ended))
    } else {
      content.simultaneousGesture(fallback, including: enabled ? .all : .subviews)
        .onChange(of: dragging) { _, dragging in
          if !dragging {
            cancel()
          }
        }
        .onDisappear(perform: cancel)
    }
  }

  /// A drag that is cancelled, or whose view goes, never reaches `onEnded`; everything springs back. After `onEnded`, nothing is left.
  private func cancel() {
    if taken == true {
      ended(0, 0)
    }
    taken = nil
  }

  /// Before iOS 18 a SwiftUI drag beside the scroll, deciding its direction on the first move.
  private var fallback: some Gesture {
    DragGesture(minimumDistance: 10)
      .updating($dragging) { _, dragging, _ in dragging = true }
      .onChanged { value in
        if taken == nil {
          taken = abs(value.translation.width) > abs(value.translation.height) && began(value.startLocation)
        }
        if taken == true {
          changed(value.translation.width)
        }
      }
      .onEnded { value in
        if taken == true {
          ended(value.translation.width, value.velocity.width)
        }
        taken = nil
      }
  }
}

@available(iOS 18.0, *)
private struct SidewaysPan: UIGestureRecognizerRepresentable {
  let enabled: Bool
  let began: (CGPoint) -> Bool
  let changed: (CGFloat) -> Void
  let ended: (CGFloat, CGFloat) -> Void

  final class Recognizer: UIPanGestureRecognizer {
    /// This drag belongs to the view, as `began` said.
    var taken = false
  }

  final class Coordinator: NSObject, UIGestureRecognizerDelegate {
    /// The newest view's handlers: the recognizer outlives the body that made it, and the view's state moves on.
    var began: (CGPoint) -> Bool = { _ in false }
    var changed: (CGFloat) -> Void = { _ in }
    var ended: (CGFloat, CGFloat) -> Void = { _, _ in }

    func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
      guard let pan = recognizer as? UIPanGestureRecognizer, let view = pan.view else { return false }
      let velocity = pan.velocity(in: view)
      return abs(velocity.x) > abs(velocity.y)
    }

    func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
      if let window = touch.window, touch.location(in: window).x < 20 {
        return false
      }
      // A box that scrolls sideways, such as a finding's code, keeps its own scroll.
      var view = touch.view
      while let current = view, current !== recognizer.view {
        if let scroll = current as? UIScrollView, scroll.contentSize.width > scroll.bounds.width + 1 {
          return false
        }
        view = current.superview
      }
      return true
    }

    /// A card's swipe and the window's both see a drag; the window leaves one that starts on a card.
    func gestureRecognizer(_: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
      other is Recognizer
    }
  }

  func makeCoordinator(converter _: CoordinateSpaceConverter) -> Coordinator {
    Coordinator()
  }

  func makeUIGestureRecognizer(context: Context) -> Recognizer {
    let pan = Recognizer()
    pan.delegate = context.coordinator
    updateUIGestureRecognizer(pan, context: context)
    return pan
  }

  func updateUIGestureRecognizer(_ recognizer: Recognizer, context: Context) {
    recognizer.isEnabled = enabled
    context.coordinator.began = began
    context.coordinator.changed = changed
    context.coordinator.ended = ended
  }

  func handleUIGestureRecognizerAction(_ recognizer: Recognizer, context: Context) {
    // A card can go while a finger is on it, such as one answered on its Mac. The drag still ends, but reading the converter, which
    // needs the card, crashes; so only the start, when the card is there, reads it.
    let moved = recognizer.translation(in: recognizer.view)
    switch recognizer.state {
    case .began:
      let location = context.converter.localLocation ?? .zero
      recognizer.taken = context.coordinator.began(CGPoint(x: location.x - moved.x, y: location.y - moved.y))
      if recognizer.taken {
        context.coordinator.changed(moved.x)
      }
    case .changed:
      if recognizer.taken {
        context.coordinator.changed(moved.x)
      }
    case .ended:
      if recognizer.taken {
        context.coordinator.ended(moved.x, recognizer.velocity(in: recognizer.view).x)
      }
      recognizer.taken = false
    case .cancelled, .failed:
      // Taken away by the system, such as a call: everything springs back.
      if recognizer.taken {
        context.coordinator.ended(0, 0)
      }
      recognizer.taken = false
    default:
      break
    }
  }
}
