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
    /// A block with rounded corners fades to 50 % and back every 2 s.
    case block(radius: CGFloat)
    /// A bar shrinks to nothing at `start` plus `duration`, from what is left of it now.
    case drain(start: Date, duration: TimeInterval)
    /// A soft band of the colour, half as wide as the view, crosses it left to right every 2.4 s, half of that out of sight.
    case sweep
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
  private let band = CAGradientLayer()
  private var color = UIColor.clear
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
    band.startPoint = CGPoint(x: 0, y: 0.5)
    band.endPoint = CGPoint(x: 1, y: 0.5)
    band.isHidden = true
    layer.addSublayer(band)
    // A gradient's colours are fixed ones, so a switch to dark or light draws them again.
    registerForTraitChanges([UITraitUserInterfaceStyle.self]) { (view: LoopView, _) in view.paintBand() }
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
    self.color = color
    paintBand()
    guard kind != self.kind else { return }
    self.kind = kind
    band.isHidden = kind != .sweep
    switch kind {
    case let .turn(name), let .pulse(name):
      icon.image = UIImage(named: "Design-\(name)")?.withRenderingMode(.alwaysTemplate)
      icon.isHidden = false
      bar.isHidden = true
      clipsToBounds = false
    case .dot, .block, .drain:
      icon.isHidden = true
      bar.isHidden = false
      clipsToBounds = true
    case .sweep:
      icon.isHidden = true
      bar.isHidden = true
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
    case let .block(radius):
      bar.frame = bounds
      bar.layer.cornerRadius = radius
    case .drain:
      bar.layer.anchorPoint = CGPoint(x: 0, y: 0.5)
      bar.frame = bounds
    case .sweep:
      CATransaction.begin()
      CATransaction.setDisableActions(true)
      // Out of sight on the left until its loop moves it.
      band.frame = CGRect(x: -bounds.width, y: 0, width: bounds.width / 2, height: bounds.height)
      CATransaction.commit()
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
    band.removeAllAnimations()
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
    case .block:
      bar.layer.add(Self.forever(Self.fade(to: 0.5, every: 1)), forKey: "loop")
    case let .drain(start, duration):
      let left = max(0, min(1, 1 - Date.now.timeIntervalSince(start) / duration))
      let width = bounds.width
      bar.layer.bounds.size.width = 0
      let drain = CABasicAnimation(keyPath: "bounds.size.width")
      drain.fromValue = width * left
      drain.toValue = 0
      drain.duration = max(0.01, left * duration)
      bar.layer.add(drain, forKey: "loop")
    case .sweep:
      // Its middle goes from half a width before the view to half a width after it.
      let sweep = CABasicAnimation(keyPath: "position.x")
      sweep.fromValue = -bounds.width / 2
      sweep.toValue = bounds.width * 1.5
      sweep.duration = 2.4
      band.add(Self.forever(sweep), forKey: "loop")
    }
  }

  private func paintBand() {
    let solid = color.resolvedColor(with: traitCollection)
    band.colors = [solid.withAlphaComponent(0).cgColor, solid.cgColor, solid.withAlphaComponent(0).cgColor]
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

/// Words a light crosses while their work runs, as a running step's action and target: drawn muted, with a band of the
/// foreground colour crossing them that Core Animation plays. With Reduce Motion they stand still in their usual colours.
struct Sweep<Content: View>: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  var on = true
  /// The words, all muted when `sweeping`, since the band brings the foreground colour.
  @ViewBuilder let content: (_ sweeping: Bool) -> Content

  var body: some View {
    let sweeping = on && !reduceMotion
    content(sweeping).overlay {
      if sweeping {
        LayerLoop(kind: .sweep, color: Slate.foreground).mask { content(true) }.accessibilityHidden(true)
      }
    }
  }
}

/// A clock: `content` for the time, again every `every` seconds from `from`. Any text that changed on Home made SwiftUI lay all of
/// Home out again, so its once-a-second clocks took about 35 ms of the phone's main thread every second while tasks ran. So a clock
/// runs in a hosting controller of its own, sized to it, and a tick lays out only the clock; only a new size, as at 9:59 → 10:00,
/// reaches the screen around it. Under VoiceOver it stays in place, where VoiceOver reads it as it is now.
struct Clock<Content: View>: View {
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
  let from: Date
  var every: TimeInterval = 1
  @ViewBuilder let content: (Date) -> Content

  var body: some View {
    if voiceOver {
      TimelineView(.periodic(from: from, by: every)) { content($0.date) }
    } else {
      ClockHost(from: from, every: every, content: content).fixedSize()
    }
  }
}

/// A clock's own hosting controller. A main-thread timer moves it on: a timeline in a controller of its own can run on SwiftUI's
/// rendering thread, where the clock's main-actor content may not.
private struct ClockHost<Content: View>: UIViewControllerRepresentable {
  let from: Date
  let every: TimeInterval
  let content: (Date) -> Content

  func makeUIViewController(context _: Context) -> ClockController {
    ClockController()
  }

  func updateUIViewController(_ controller: ClockController, context: Context) {
    let environment = context.environment
    // The controller's size comes out in whole pixels; centred in it, the clock sits where it would in its row.
    controller.show(from: from, every: every) { AnyView(content($0).frame(maxWidth: .infinity, maxHeight: .infinity).environment(\.self, environment)) }
  }

  func sizeThatFits(_ proposal: ProposedViewSize, uiViewController controller: ClockController, context _: Context) -> CGSize? {
    controller.sizeThatFits(in: CGSize(width: proposal.width ?? .infinity, height: proposal.height ?? .infinity))
  }
}

private final class ClockController: UIHostingController<AnyView> {
  private var face: (Date) -> AnyView = { _ in AnyView(EmptyView()) }
  private var from = Date.now
  private var every: TimeInterval = 1
  private var timer: Timer?

  init() {
    super.init(rootView: AnyView(EmptyView()))
    sizingOptions = .intrinsicContentSize
    safeAreaRegions = []
    view.backgroundColor = .clear
    view.isUserInteractionEnabled = false
  }

  @available(*, unavailable)
  @MainActor dynamic required init?(coder _: NSCoder) {
    fatalError("init(coder:) has not been implemented")
  }

  func show(from: Date, every: TimeInterval, face: @escaping (Date) -> AnyView) {
    self.face = face
    rootView = face(.now)
    if every != self.every || timer == nil {
      self.from = from
      self.every = every
      schedule()
    }
  }

  override func viewDidAppear(_ animated: Bool) {
    super.viewDidAppear(animated)
    rootView = face(.now)
    schedule()
  }

  override func viewDidDisappear(_ animated: Bool) {
    super.viewDidDisappear(animated)
    timer?.invalidate()
    timer = nil
  }

  private func schedule() {
    timer?.invalidate()
    timer = nil
    guard viewIfLoaded?.window != nil else { return }
    // On the clock's own turns, as a timeline from `from` would be.
    let next = from.addingTimeInterval(((Date.now.timeIntervalSince(from) / every).rounded(.down) + 1) * every + 0.001)
    let timer = Timer(fire: next, interval: every, repeats: true) { [weak self] _ in
      MainActor.assumeIsolated {
        guard let self else { return }
        self.rootView = self.face(.now)
      }
    }
    timer.tolerance = min(0.05, every / 4)
    RunLoop.main.add(timer, forMode: .common)
    self.timer = timer
  }
}
