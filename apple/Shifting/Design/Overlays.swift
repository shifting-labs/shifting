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

  /// Replaces any toast showing; one shown `for` nil stays until `hide(toast:)` or another toast takes its place.
  @discardableResult func show(toast text: String, tail: String? = nil, action: Action? = nil, for duration: Duration? = .seconds(2)) -> UUID {
    let shown = Toast(text: text, tail: tail, action: action)
    toast = shown
    toastTask?.cancel()
    if let duration {
      toastTask = Task { [weak self] in
        try? await Task.sleep(for: duration)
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
        SH.scrim.ignoresSafeArea().onTapGesture { overlays.dismiss() }
          .accessibilityLabel("Close").accessibilityAddTraits(.isButton)
          .transition(.opacity)
        switch item.kind {
        // Sheets sit 8 points from the screen's edge, over the home indicator, as in the design.
        case .sheet:
          SheetFrame { item.content }.ignoresSafeArea(.container, edges: .bottom).transition(.move(edge: .bottom))
        case .alert:
          item.content.padding(8).frame(maxHeight: .infinity, alignment: .bottom).ignoresSafeArea(.container, edges: .bottom).transition(.move(edge: .bottom))
        case let .popover(alignment, top):
          item.content
            .background(SH.surface, in: RoundedRectangle(cornerRadius: 20))
            .clipShape(RoundedRectangle(cornerRadius: 20))
            .shadow(color: .black.opacity(0.24), radius: 25, y: 18)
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
          if let action = toast.action {
            Button(action: action.perform) {
              // The design's Undo colour, read on the toast's inverted fill.
              Text(action.title).foregroundStyle(SH.brandText).environment(\.colorScheme, scheme == .dark ? .light : .dark)
                .fixedSize().contentShape(Rectangle().inset(by: -12))
            }
            .buttonStyle(.plain)
            .disabled(action.disabled).opacity(action.disabled ? 0.4 : 1)
          }
        }
        .shFont(15, 20, weight: .semibold, relativeTo: .subheadline).foregroundStyle(SH.inverse)
        .padding(.horizontal, 16).frame(minHeight: 40).background(SH.fg, in: Capsule())
        .padding(.horizontal, 16)
        .frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 104)
        .transition(.opacity)
      }
    }
    .animation(.spring(duration: 0.3), value: overlays.current?.id)
    .animation(.easeOut(duration: 0.14), value: overlays.toast?.id)
  }
}

/// The bottom sheet: 8 points from the edges, radius 32, a grabber, rows 12 apart.
private struct SheetFrame<Content: View>: View {
  @Environment(Overlays.self) private var overlays
  @ViewBuilder var content: Content
  @State private var drag: CGFloat = 0
  @State private var height: CGFloat = 0

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Capsule().fill(SH.strip0).frame(width: 36, height: 5).frame(maxWidth: .infinity).accessibilityHidden(true)
      // As tall as its content, and scrolling once that passes 70 points below the top of the screen.
      ScrollView {
        VStack(alignment: .leading, spacing: 12) { content }
          .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
      }
      .scrollBounceBehavior(.basedOnSize)
      .frame(maxHeight: height)
    }
    .padding(EdgeInsets(top: 10, leading: 18, bottom: 22, trailing: 18))
    // Only the sheet casts the shadow; on the whole view every bordered row inside would cast its own.
    .background { RoundedRectangle(cornerRadius: 32).fill(SH.surface).shadow(color: .black.opacity(0.18), radius: 15, y: -4) }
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
    Text(text).shFont(20, 25, weight: .bold, relativeTo: .title3).foregroundStyle(SH.fg).accessibilityAddTraits(.isHeader)
  }
}

private struct AlertBody: View {
  let title: String
  let message: String?
  let actions: [Overlays.Action]
  let dismiss: () -> Void

  private var menu: Bool {
    actions.contains { $0.icon != nil }
  }

  var body: some View {
    VStack(spacing: 8) {
      VStack(spacing: 0) {
        VStack(spacing: 4) {
          Text(title).shFont(menu ? 13.5 : 15, menu ? 18 : 20, weight: menu ? .regular : .semibold, relativeTo: .subheadline).foregroundStyle(menu ? SH.fg2 : SH.fg)
          if let message {
            Text(message).shFont(13.5, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
          }
        }
        .multilineTextAlignment(.center)
        .padding(menu ? EdgeInsets(top: 12, leading: 16, bottom: 12, trailing: 16) : EdgeInsets(top: 16, leading: 20, bottom: 14, trailing: 20))
        ForEach(actions) { action in
          Button {
            dismiss()
            action.perform()
          } label: {
            if let icon = action.icon {
              HStack(spacing: 12) {
                DesignIcon(icon, size: 20)
                Text(action.title).shFont(18, 23, relativeTo: .body).frame(maxWidth: .infinity, alignment: .leading)
                if let detail = action.detail {
                  Text(detail).shFont(14, 19, relativeTo: .subheadline).foregroundStyle(SH.fg2)
                }
              }
              .foregroundStyle(action.destructive ? SH.bad : SH.fg)
              .padding(.horizontal, 20).frame(minHeight: 56).contentShape(Rectangle())
            } else {
              Text(action.title).shFont(19, 24, relativeTo: .title3).foregroundStyle(action.destructive ? SH.bad : SH.brandText)
                .frame(maxWidth: .infinity, minHeight: 56).contentShape(Rectangle())
            }
          }
          .buttonStyle(.plain)
          .disabled(action.disabled).opacity(action.disabled ? 0.4 : 1)
          .overlay(alignment: .top) { Rectangle().fill(SH.sep).frame(height: 0.5) }
        }
      }
      .background(SH.surface, in: RoundedRectangle(cornerRadius: 22))
      Button(action: dismiss) {
        Text("Cancel").shFont(19, 24, weight: .semibold, relativeTo: .title3).foregroundStyle(SH.brandText)
          .frame(maxWidth: .infinity, minHeight: 56).background(SH.surface, in: RoundedRectangle(cornerRadius: 22))
      }
      .buttonStyle(.plain)
    }
    .foregroundStyle(SH.fg)
  }
}

/// A popover's menu: a small title, rows with a check on the chosen one, and an optional footer.
struct MenuList: View {
  struct Option: Identifiable {
    let id: String
    var icon: String?
    var color: Color = SH.fg2
    let label: String
    var sub: String?
    var subColor: Color = SH.fg2
    let checked: Bool
    let pick: () -> Void
  }

  let title: String
  let options: [Option]
  var footer: String?

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      Text(title).shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
        .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 6)
      ForEach(options) { option in
        Button(action: option.pick) {
          HStack(spacing: 11) {
            DesignIcon("check", size: 18).foregroundStyle(SH.brandText).opacity(option.checked ? 1 : 0)
            if let icon = option.icon {
              DesignIcon(icon, size: 19).foregroundStyle(option.color)
            }
            VStack(alignment: .leading, spacing: 0) {
              Text(option.label).shFont(16, 21, relativeTo: .callout).foregroundStyle(SH.fg)
              if let sub = option.sub {
                Text(sub).shFont(13, 18, relativeTo: .footnote).foregroundStyle(option.subColor)
              }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
          }
          .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 50)
          .contentShape(Rectangle())
          .rowSeparator(inset: 0)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(option.checked ? .isSelected : [])
      }
      if let footer {
        HStack(spacing: 6) {
          DesignIcon("monitor", size: 13)
          Text(footer)
        }
        .shFont(13, 18, relativeTo: .footnote).foregroundStyle(SH.fg2)
        .padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .rowSeparator(inset: 0)
      }
    }
  }
}
