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

/// The sheets, alerts, popovers and toasts the design draws over the whole app, tab bar included.
@MainActor @Observable
final class Overlays {
  struct Item: Identifiable {
    enum Kind { case sheet, alert, popover(Alignment, top: CGFloat) }

    let id = UUID()
    let kind: Kind
    let content: AnyView
  }

  struct Action: Identifiable {
    let id = UUID()
    let title: String
    var destructive = false
    /// With icons, the sheet is a menu: left-aligned rows under a quiet title.
    var icon: String?
    var detail: String?
    var disabled = false
    let perform: () -> Void
  }

  /// A line above the composer, with at most one action. `tail`, such as a time, stays whole when `text` has to shorten.
  struct Toast: Identifiable {
    let id = UUID()
    let text: String
    var tail: String?
    var action: Action?
  }

  private(set) var current: Item? {
    didSet {
      if oldValue != nil {
        closed?()
      }
    }
  }

  /// Called as soon as what shows closes or gives way to another: it takes a moment more to move away.
  @ObservationIgnored var closed: (() -> Void)?
  private(set) var toast: Toast?
  @ObservationIgnored private var toastTask: Task<Void, Never>?

  func sheet(@ViewBuilder _ content: () -> some View) {
    current = Item(kind: .sheet, content: AnyView(content().environment(\.talkPlace, .sheet)))
  }

  /// An action sheet: a title, an optional line, its actions, then Cancel.
  func alert(_ title: String, message: String? = nil, actions: [Action]) {
    current = Item(kind: .alert, content: AnyView(AlertBody(title: title, message: message, actions: actions, dismiss: { [weak self] in self?.dismiss() })))
  }

  /// A menu below its button, 16 points from the side `alignment` names.
  func popover(_ alignment: Alignment = .topTrailing, top: CGFloat, @ViewBuilder _ content: () -> some View) {
    current = Item(kind: .popover(alignment, top: top), content: AnyView(content()))
  }

  func dismiss() {
    current = nil
  }

  /// The system share sheet over whatever shows now.
  static func share(_ url: URL) {
    guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first(where: { $0.activationState == .foregroundActive }),
          var top = scene.keyWindow?.rootViewController else { return }
    while let next = top.presentedViewController {
      top = next
    }
    top.present(UIActivityViewController(activityItems: [url], applicationActivities: nil), animated: true)
  }

  /// `--ui-toasts-stay`: each toast stays until another takes its place, as a UI test's look can take longer than a toast shows.
  private static let toastsStay: Bool = {
    #if DEBUG
      ProcessInfo.processInfo.arguments.contains("--ui-toasts-stay")
    #else
      false
    #endif
  }()

  /// `SHIFTING_WAIT_SCALE`, which UI tests pass on a machine that runs them slower: a toast shows as many times longer, so a look that
  /// takes seconds still finds it.
  private static let shownFor: Double = {
    #if DEBUG
      max(1, Double(ProcessInfo.processInfo.environment["SHIFTING_WAIT_SCALE"] ?? "") ?? 1)
    #else
      1
    #endif
  }()

  /// Replaces any toast showing; one shown `for` nil stays until `hide(toast:)` or another toast takes its place.
  @discardableResult func show(toast text: String, tail: String? = nil, action: Action? = nil, for duration: Duration? = .seconds(2)) -> UUID {
    let shown = Toast(text: text, tail: tail, action: action)
    toast = shown
    toastTask?.cancel()
    if let duration, !Self.toastsStay {
      toastTask = Task { [weak self] in
        try? await Task.sleep(for: duration * Self.shownFor)
        guard !Task.isCancelled else { return }
        self?.toast = nil
      }
    }
    return shown.id
  }

  func hide(toast id: UUID) {
    if toast?.id == id {
      toast = nil
      toastTask?.cancel()
    }
  }
}

/// Hosts the current overlay above `content`.
struct OverlayHost<Content: View>: View {
  @Environment(Overlays.self) private var overlays
  @Environment(\.colorScheme) private var scheme
  @ViewBuilder var content: Content

  var body: some View {
    ZStack {
      content
      if let item = overlays.current {
        Slate.scrim.ignoresSafeArea().onTapGesture { overlays.dismiss() }
          .accessibilityLabel("Close").accessibilityAddTraits(.isButton)
          .transition(.opacity)
        switch item.kind {
        // Sheets sit 8 points from the screen's edge, over the home indicator, as in the design.
        case .sheet:
          SheetFrame { item.content }.ignoresSafeArea(.container, edges: .bottom).transition(.move(edge: .bottom))
        case .alert:
          item.content.padding(8).frame(maxHeight: .infinity, alignment: .bottom).ignoresSafeArea(.container, edges: .bottom).transition(.move(edge: .bottom))
        case let .popover(alignment, top):
          let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
          item.content
            .background(Slate.popover, in: shape)
            .clipShape(shape)
            .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
            .shadow(color: .black.opacity(0.1), radius: 3, y: 4)
            .padding(.horizontal, 16).padding(.top, top)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: alignment)
            .transition(.opacity.combined(with: .scale(scale: 0.95, anchor: alignment == .topLeading ? .topLeading : .topTrailing)))
        }
      }
      if let toast = overlays.toast {
        HStack(spacing: 14) {
          HStack(spacing: 0) {
            Text(toast.text).lineLimit(1)
            if let tail = toast.tail {
              Text(tail).fixedSize()
            }
          }
          .accessibilityElement(children: .ignore).accessibilityLabel(toast.text + (toast.tail ?? ""))
          .accessibilityAddTraits([.isStaticText, .updatesFrequently])
          .accessibilityIdentifier("toast")
          if let action = toast.action {
            Button(action: action.perform) {
              // A link's color as the other theme draws it, which reads on the toast's inverted fill.
              Text(action.title).foregroundStyle(Slate.brandText).environment(\.colorScheme, scheme == .dark ? .light : .dark)
                .fixedSize().contentShape(Rectangle().inset(by: -12))
            }
            .buttonStyle(.plain)
            .disabled(action.disabled).opacity(action.disabled ? 0.5 : 1)
          }
        }
        .slateText(.ui).foregroundStyle(Slate.primaryForeground)
        .padding(.horizontal, 16).frame(minHeight: 40).background(Slate.primary, in: Capsule())
        .shadow(color: .black.opacity(0.1), radius: 3, y: 2)
        .padding(.horizontal, 16)
        .frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 104)
        .transition(.opacity)
      }
    }
    .animation(.spring(duration: 0.3), value: overlays.current?.id)
    .animation(.easeOut(duration: 0.14), value: overlays.toast?.id)
  }
}

/// The bottom sheet: Slate's card 8 points from the screen's edges, with a grabber, rows 12 apart.
private struct SheetFrame<Content: View>: View {
  @Environment(Overlays.self) private var overlays
  @ViewBuilder var content: Content
  @State private var drag: CGFloat = 0
  @State private var height: CGFloat = 0

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Capsule().fill(Slate.input).frame(width: 36, height: 5).frame(maxWidth: .infinity).accessibilityHidden(true)
      // As tall as its content, and scrolling once that passes 70 points below the top of the screen. As wide as the sheet, so what
      // reaches past the content's sides isn't cut.
      ScrollView {
        VStack(alignment: .leading, spacing: 12) { content }
          .padding(.horizontal, 16)
          .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
      }
      .scrollBounceBehavior(.basedOnSize)
      .frame(maxHeight: height)
    }
    .padding(EdgeInsets(top: 8, leading: 0, bottom: 24, trailing: 0))
    // Only the sheet casts the shadow; on the whole view every bordered row inside would cast its own.
    .background {
      RoundedRectangle(cornerRadius: Slate.cardRadius).fill(Slate.popover).shadow(color: .black.opacity(0.12), radius: 12, y: -4)
        .overlay { RoundedRectangle(cornerRadius: Slate.cardRadius).strokeBorder(Slate.border, lineWidth: 1) }
    }
    .padding(.horizontal, 8)
    .padding(.bottom, 8)
    .padding(.top, 70)
    .offset(y: max(0, drag))
    .frame(maxHeight: .infinity, alignment: .bottom)
    .gesture(DragGesture().onChanged { drag = $0.translation.height }.onEnded { value in
      if value.translation.height > 120 {
        overlays.dismiss()
      }
      drag = 0
    })
  }
}

/// The design's sheet title.
struct SheetTitle: View {
  let text: String

  var body: some View {
    Text(text).slateText(.h4).foregroundStyle(Slate.foreground)
      .accessibilityAddTraits(.isHeader)
  }
}

/// An action sheet in Slate's look. With icons it is a menu: Dropdown Menu's panel, a quiet title, its destructive actions last after a
/// separator, and Cancel under it. Without, a confirm: a card with the title, a line, and its buttons stacked with the action on top.
private struct AlertBody: View {
  let title: String
  let message: String?
  let actions: [Overlays.Action]
  let dismiss: () -> Void

  var body: some View {
    VStack(spacing: 8) {
      if actions.contains(where: { $0.icon != nil }) {
        menu
        cancel
      } else {
        confirm
      }
    }
  }

  private var menu: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.insetRadius)
    let destructive = actions.filter(\.destructive)
    return FitScroll {
      VStack(alignment: .leading, spacing: 0) {
        Text(title).slateText(.caption).foregroundStyle(Slate.mutedForeground).multilineTextAlignment(.leading)
          .padding(EdgeInsets(top: 12, leading: 12, bottom: 4, trailing: 12))
        ForEach(actions.filter { !$0.destructive }) { row($0) }
        if !destructive.isEmpty {
          SlateDivider()
          ForEach(destructive) { row($0) }
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .background(Slate.popover, in: shape)
    .clipShape(shape)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
    .shadow(color: .black.opacity(0.1), radius: 3, y: 4)
  }

  private func row(_ action: Overlays.Action) -> some View {
    Button {
      dismiss()
      action.perform()
    } label: {
      HStack(spacing: 12) {
        if let icon = action.icon {
          // The accent names AI.
          DesignIcon(icon, size: 16).foregroundStyle(action.destructive ? Slate.destructive : icon == "sparkles" ? Slate.brandText : Slate.mutedForeground)
        }
        Text(action.title).frame(maxWidth: .infinity, alignment: .leading)
        if let detail = action.detail {
          Text(detail).slateCaption()
        }
      }
      .slateText(.muted).foregroundStyle(action.destructive ? Slate.destructive : Slate.foreground)
      .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .disabled(action.disabled).opacity(action.disabled ? 0.5 : 1)
  }

  private var confirm: some View {
    let shape = RoundedRectangle(cornerRadius: Slate.cardRadius)
    return VStack(spacing: 16) {
      FitScroll {
        VStack(spacing: 8) {
          Text(title).slateText(.h4).foregroundStyle(Slate.foreground).accessibilityAddTraits(.isHeader)
          if let message {
            Text(message).slateText(.muted).foregroundStyle(Slate.mutedForeground)
          }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
      }
      VStack(spacing: 8) {
        ForEach(actions) { action in
          Button(action.title) {
            dismiss()
            action.perform()
          }
          .buttonStyle(SlateButtonStyle(kind: action.destructive ? .destructive : .default, wide: true))
          .disabled(action.disabled)
        }
        cancel
      }
      .fixedSize(horizontal: false, vertical: true)
    }
    .padding(24)
    .frame(maxWidth: .infinity)
    .background(Slate.popover, in: shape)
    .overlay { shape.strokeBorder(Slate.border, lineWidth: 1) }
    .shadow(color: .black.opacity(0.1), radius: 8, y: 10)
  }

  /// Over the dimmed page, an outline button's see-through dark fill would show the page through it.
  private var cancel: some View {
    Button("Cancel", action: dismiss).buttonStyle(SlateButtonStyle(kind: .outline, wide: true))
      .background(Slate.popover, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
      .fixedSize(horizontal: false, vertical: true)
  }
}

/// As tall as its content, scrolling once the screen is shorter, so the buttons under it keep their size at large text.
private struct FitScroll<Content: View>: View {
  @ViewBuilder var content: Content
  @State private var height: CGFloat = 0

  var body: some View {
    ScrollView {
      content.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
    }
    .scrollBounceBehavior(.basedOnSize)
    .frame(maxHeight: height)
  }
}

/// A popover's menu: a small title, rows with a check on the chosen one, and an optional footer.
struct MenuList: View {
  struct Option: Identifiable {
    let id: String
    var icon: String?
    let label: String
    var sub: String?
    /// `sub` says something to act on.
    var warns = false
    let checked: Bool
    /// The Cloud host's mark in place of the icon.
    var mark = false
    let pick: () -> Void
  }

  let title: String
  let options: [Option]
  var footer: String?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Text(title).slateCaption().padding(EdgeInsets(top: 12, leading: 12, bottom: 4, trailing: 12))
      ForEach(options) { option in
        Button(action: option.pick) {
          HStack(spacing: 12) {
            DesignIcon("check", size: 16).opacity(option.checked ? 1 : 0)
            if option.mark {
              CloudMark(size: 16)
            } else if let icon = option.icon {
              DesignIcon(icon, size: 16).foregroundStyle(Slate.mutedForeground)
            }
            VStack(alignment: .leading, spacing: 0) {
              Text(option.label)
              if let sub = option.sub {
                Text(sub).slateText(.caption.weight(.regular)).foregroundStyle(option.warns ? Slate.warningText : Slate.mutedForeground)
              }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
          }
          .slateText(.muted).foregroundStyle(Slate.foreground)
          .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(option.checked ? .isSelected : [])
      }
      if let footer {
        SlateDivider()
        HStack(spacing: 8) {
          DesignIcon("monitor", size: 12)
          Text(footer).frame(maxWidth: .infinity, alignment: .leading)
        }
        .slateCaption()
        .padding(12)
      }
    }
  }
}
