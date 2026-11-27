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

/// A loop Core Animation plays on its own. SwiftUI's repeating animations and per-frame timelines wake the main thread every
/// frame, and on Home each such frame laid the whole screen out again: about a sixth of the main thread while a task ran, with
/// nothing else happening. A UIKit view can't read SwiftUI's foreground style, so the colour comes in.
struct LayerLoop: UIViewRepresentable {
  enum Kind: Equatable {
    /// The icon turns once every 0.9 s.
    case turn(icon: String)
    /// The icon fades to 30 % and back every 2.4 s.
    case pulse(icon: String)
    /// A filled circle fades to 25 % and back every 2 s.
    case dot
    /// A bar 35 % of the width sweeps across and back every 1.8 s.
    case slide
    /// A bar shrinks to nothing at `start` plus `duration`, from what is left of it now.
    case drain(start: Date, duration: TimeInterval)
  }

  let kind: Kind
  let color: Color

  func makeUIView(context _: Context) -> LoopView {
    LoopView()
  }

  func updateUIView(_ view: LoopView, context _: Context) {
    view.show(kind, color: UIColor(color))
  }
}

/// The view `LayerLoop` animates: an icon or a bar. Its animation stops when it leaves a window, so nothing, UI tests' wait for the
/// app to settle included, counts a loop that no longer shows; it starts again when the view returns or changes size.
final class LoopView: UIView {
  private let icon = UIImageView()
  private let bar = UIView()
  private var kind: LayerLoop.Kind?
  /// The size the bar's animation was made for.
  private var laidOut = CGSize.zero

  override init(frame: CGRect) {
    super.init(frame: frame)
    isUserInteractionEnabled = false
    isAccessibilityElement = false
    clipsToBounds = false
    icon.contentMode = .scaleToFill
    addSubview(icon)
    addSubview(bar)
    // The app's return from the background brings no layout, and iOS took the loop away when it left.
    NotificationCenter.default.addObserver(self, selector: #selector(becameActive), name: UIApplication.didBecomeActiveNotification, object: nil)
  }

  @objc private func becameActive() {
    restart()
  }

  @available(*, unavailable)
  required init?(coder _: NSCoder) {
    fatalError("init(coder:) has not been implemented")
  }

  func show(_ kind: LayerLoop.Kind, color: UIColor) {
    icon.tintColor = color
    bar.backgroundColor = color
    guard kind != self.kind else { return }
    self.kind = kind
    switch kind {
    case let .turn(name), let .pulse(name):
      icon.image = UIImage(named: "Design-\(name)")?.withRenderingMode(.alwaysTemplate)
      icon.isHidden = false
      bar.isHidden = true
      clipsToBounds = false
    case .dot, .slide, .drain:
      icon.isHidden = true
      bar.isHidden = false
      // The sliding bar runs past both ends, as the running row's clip cut it before.
      clipsToBounds = true
    }
    laidOut = .zero
    setNeedsLayout()
  }

  override func layoutSubviews() {
    super.layoutSubviews()
    icon.frame = bounds
    switch kind {
    case .dot:
      bar.frame = bounds
      bar.layer.cornerRadius = min(bounds.width, bounds.height) / 2
    case .slide:
      bar.frame = CGRect(x: 0, y: 0, width: bounds.width * 0.35, height: bounds.height)
    case .drain:
      bar.layer.anchorPoint = CGPoint(x: 0, y: 0.5)
      bar.frame = bounds
    case .turn, .pulse, nil:
      break
    }
    // A pass that keeps the size leaves a running loop alone; a new kind or width needs a new animation. The drain always
    // starts again, from what is left of it now, so a pass can never leave its bar whole.
    if bounds.size != laidOut || draining {
      laidOut = bounds.size
      restart()
    }
  }

  private var draining: Bool {
    if case .drain = kind {
      return true
    }
    return false
  }

  override func didMoveToWindow() {
    super.didMoveToWindow()
    restart()
  }

  private func restart() {
    icon.layer.removeAllAnimations()
    bar.layer.removeAllAnimations()
    guard window != nil, bounds.width > 0, let kind else { return }
    switch kind {
    case .turn:
      let turn = CABasicAnimation(keyPath: "transform.rotation.z")
      turn.fromValue = 0
      turn.toValue = 2 * Double.pi
      turn.duration = 0.9
      icon.layer.add(Self.forever(turn), forKey: "loop")
    case .pulse:
      icon.layer.add(Self.forever(Self.fade(to: 0.3, every: 1.2)), forKey: "loop")
    case .dot:
      bar.layer.add(Self.forever(Self.fade(to: 0.25, every: 1)), forKey: "loop")
    case .slide:
      // The bar's left edge goes from 0.385 of the width before the start to just past the end, easing at both ends.
      let step = bounds.width * 0.35
      let slide = CABasicAnimation(keyPath: "position.x")
      slide.fromValue = step * -1.1 + step / 2
      slide.toValue = step * 2.9 + step / 2
      slide.duration = 0.9
      slide.autoreverses = true
      slide.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
      bar.layer.add(Self.forever(slide), forKey: "loop")
    case let .drain(start, duration):
      let left = max(0, min(1, 1 - Date.now.timeIntervalSince(start) / duration))
      let width = bounds.width
      bar.layer.bounds.size.width = 0
      let drain = CABasicAnimation(keyPath: "bounds.size.width")
      drain.fromValue = width * left
      drain.toValue = 0
      drain.duration = max(0.01, left * duration)
      bar.layer.add(drain, forKey: "loop")
    }
  }

  private static func fade(to opacity: Float, every half: TimeInterval) -> CABasicAnimation {
    let fade = CABasicAnimation(keyPath: "opacity")
    fade.fromValue = 1
    fade.toValue = opacity
    fade.duration = half
    fade.autoreverses = true
    fade.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
    return fade
  }

  private static func forever(_ animation: CABasicAnimation) -> CABasicAnimation {
    animation.repeatCount = .infinity
    return animation
  }
}
