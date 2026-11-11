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

enum CompanionStyle {
  static var isDesignCapture: Bool {
    #if DEBUG
      ProcessInfo.processInfo.arguments.contains("--ui-design-capture")
    #else
      false
    #endif
  }

  static let accent = color(0x0969DA, 0x80B6FF)
  static let background = color(0xF6F8FA, 0x1E2025)
  static let surface = color(0xFFFFFF, 0x292D35)
  static let primaryText = color(0x1F2328, 0xC9CDD4)
  static let secondaryText = color(0x57606A, 0xA9B2BF)
  static let border = color(0xE3E3E6, 0x414854)
  static let separator = color(0xEFEFF0, 0x333943)
  static let field = color(0xECEFF2, 0x30353E)
  static let success = color(0x1F883D, 0x287A43)
  static let successText = color(0x1A7F37, 0x7DCE96)
  static let successBackground = color(0xDAFBE1, 0x233B2C)
  static let teal = color(0x39757A, 0x7FC8CF)

  private static func color(_ light: UInt32, _ dark: UInt32) -> Color {
    Color(uiColor: UIColor { traits in
      let hex = traits.userInterfaceStyle == .dark ? dark : light
      return UIColor(red: CGFloat((hex >> 16) & 255) / 255,
                     green: CGFloat((hex >> 8) & 255) / 255,
                     blue: CGFloat(hex & 255) / 255, alpha: 1)
    })
  }
}

struct DesignIcon: View {
  let name: String
  var size: CGFloat

  init(_ name: String, size: CGFloat = 18) {
    self.name = name
    self.size = size
  }

  var body: some View {
    Image("Design-\(name)")
      .resizable()
      .renderingMode(.template)
      .frame(width: size, height: size)
      .accessibilityHidden(true)
  }
}

private struct DesignFont: ViewModifier {
  @ScaledMetric private var size: CGFloat
  let weight: Font.Weight

  init(size: CGFloat, weight: Font.Weight, relativeTo: Font.TextStyle) {
    _size = ScaledMetric(wrappedValue: size, relativeTo: relativeTo)
    self.weight = weight
  }

  func body(content: Content) -> some View {
    content.font(.system(size: size, weight: weight))
  }
}

extension View {
  func designFont(_ size: CGFloat, weight: Font.Weight = .regular, relativeTo: Font.TextStyle = .body) -> some View {
    modifier(DesignFont(size: size, weight: weight, relativeTo: relativeTo))
  }
}

struct CompanionRootHeader<Actions: View>: View {
  let title: String
  var horizontalPadding: CGFloat = 16
  @ViewBuilder var actions: Actions

  var body: some View {
    HStack(alignment: .bottom, spacing: 10) {
      Text(title)
        .designFont(34, weight: .bold, relativeTo: .largeTitle)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("screenTitle")
      actions.padding(.bottom, -2).offset(y: -2)
    }
    .foregroundStyle(CompanionStyle.primaryText)
    .padding(.horizontal, horizontalPadding)
    .padding(.top, -4)
    .padding(.bottom, 4)
    .background(CompanionStyle.background)
  }
}

extension CompanionRootHeader where Actions == EmptyView {
  init(title: String, horizontalPadding: CGFloat = 16) {
    self.title = title
    self.horizontalPadding = horizontalPadding
    actions = EmptyView()
  }
}

struct CompanionDetailHeader<Actions: View>: View {
  @Environment(\.dismiss) private var dismiss
  let title: String
  var subtitle: String?
  var background: Color
  var backBackground: Color
  @ViewBuilder var actions: Actions

  init(title: String, subtitle: String? = nil, background: Color = CompanionStyle.background, backBackground: Color = CompanionStyle.surface, @ViewBuilder actions: () -> Actions) {
    self.title = title
    self.subtitle = subtitle
    self.background = background
    self.backBackground = backBackground
    self.actions = actions()
  }

  var body: some View {
    HStack(spacing: 8) {
      Button { dismiss() } label: {
        DesignIcon("chevron-left", size: 22)
          .frame(width: 44, height: 44)
          .background(backBackground, in: Circle())
          .overlay { Circle().strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Back")
      .accessibilityIdentifier("designBack")
      VStack(spacing: 1) {
        Text(title).designFont(17, weight: .semibold)
          .accessibilityAddTraits(.isHeader)
          .accessibilityIdentifier("screenTitle")
        if let subtitle {
          Text(subtitle).designFont(13, relativeTo: .caption)
            .foregroundStyle(CompanionStyle.secondaryText)
        }
      }
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity)
      ZStack {
        Color.clear.frame(width: 44, height: 44).accessibilityHidden(true)
        actions
      }
    }
    .foregroundStyle(CompanionStyle.primaryText)
    .padding(.horizontal, 12)
    .padding(.top, -6)
    .padding(.bottom, 8)
    .background(background)
    .overlay(alignment: .bottom) { CompanionStyle.border.frame(height: 0.5) }
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("detailHeader")
  }
}

extension CompanionDetailHeader where Actions == EmptyView {
  init(title: String, subtitle: String? = nil, background: Color = CompanionStyle.background, backBackground: Color = CompanionStyle.surface) {
    self.title = title
    self.subtitle = subtitle
    self.background = background
    self.backBackground = backBackground
    actions = EmptyView()
  }
}

struct Surface<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 12) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(16)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay {
        RoundedRectangle(cornerRadius: 16).strokeBorder(CompanionStyle.border)
      }
  }
}

struct MacScopePicker: View {
  var compact = false
  @Environment(AppStore.self) private var store
  @Environment(\.dynamicTypeSize) private var textSize

  var body: some View {
    @Bindable var store = store
    Menu {
      Picker("Mac", selection: $store.selectedMacID) {
        Text("All Macs").tag(nil as UUID?)
        ForEach(store.macs) { mac in
          Text(mac.name).tag(Optional(mac.id))
        }
      }
    } label: {
      HStack(spacing: 6) {
        DesignIcon(store.selectedMacID == nil ? "layout-grid" : "monitor", size: 16)
        if !compact, !textSize.isAccessibilitySize {
          Text(store.selectedMacID.map(store.macName) ?? "All Macs")
            .truncationMode(.tail)
            .frame(maxWidth: 72)
          DesignIcon("chevron-down", size: 13)
        }
      }
      .designFont(14, weight: .semibold, relativeTo: .subheadline)
      .lineLimit(1)
      .padding(.horizontal, 12)
      .frame(minWidth: 44, minHeight: 40)
      .foregroundStyle(CompanionStyle.primaryText)
      .background(CompanionStyle.surface.opacity(0.85), in: Capsule())
      .overlay { Capsule().strokeBorder(CompanionStyle.border, lineWidth: 0.5) }
      .frame(minHeight: 44)
    }
    .buttonStyle(.plain)
    .tint(.primary)
    .disabled(store.macs.isEmpty)
    .accessibilityLabel("Mac: \(store.selectedMacID.map(store.macName) ?? "All Macs")")
    .accessibilityHint("Filters the view. Existing work stays on its original Mac.")
    .accessibilityIdentifier("macScope")
  }
}

struct MacScopeToolbar: ToolbarContent {
  var body: some ToolbarContent {
    if #available(iOS 26, *) {
      ToolbarItem(placement: .topBarTrailing) { MacScopePicker() }
        .sharedBackgroundVisibility(.hidden)
    } else {
      ToolbarItem(placement: .topBarTrailing) { MacScopePicker() }
    }
  }
}

struct OriginLabel: View {
  @Environment(AppStore.self) private var store
  let macID: UUID

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon("monitor", size: 14).foregroundStyle(CompanionStyle.teal)
      Text(store.macName(macID)).designFont(13, relativeTo: .caption)
    }
    .foregroundStyle(CompanionStyle.secondaryText)
  }
}

struct StatusLabel: View {
  let title: String
  let symbol: String
  var color: Color = CompanionStyle.accent

  var body: some View {
    Label(title, systemImage: symbol)
      .font(.caption.weight(.semibold))
      .foregroundStyle(color)
      .padding(.horizontal, 9)
      .padding(.vertical, 5)
      .background(color.opacity(0.09), in: Capsule())
  }
}

struct UnpairedView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  var body: some View {
    VStack(spacing: 24) {
      Image(systemName: "laptopcomputer.and.iphone")
        .font(.system(size: 54, weight: .light))
        .foregroundStyle(CompanionStyle.accent)
        .accessibilityHidden(true)
      VStack(spacing: 10) {
        Text("Your work, within reach")
          .font(.title2.weight(.semibold))
        Text("Talk to your Assistant, follow tasks, and review pull requests from your iPhone.")
          .font(.body)
          .foregroundStyle(.secondary)
          .multilineTextAlignment(.center)
      }
      Surface {
        Label("Connect your Macs", systemImage: "desktopcomputer")
          .font(.headline)
        Text("Each Mac runs your work. Your iPhone will use your private iCloud account to reach the Macs you pair.")
          .foregroundStyle(.secondary)
        Text(sync.hasLinks ? "Waiting for a verified update from your Mac. Open ByteQuay on the Mac, then refresh." : "Create an invitation in ByteQuay on each Mac, then approve this iPhone there.")
          .font(.footnote)
          .foregroundStyle(.secondary)
      }
      NavigationLink("Connect a Mac") { PairingView() }
        .buttonStyle(.borderedProminent)
        .accessibilityIdentifier("connectMac")
      if sync.hasLinks {
        Button("Refresh status") { Task { await sync.refresh(store: store) } }
          .disabled(sync.isRefreshing)
      }
      if let message = sync.message {
        Text(message).font(.footnote).foregroundStyle(.secondary)
      }
      Button("Explore preview") { store.enterPreview() }
        .buttonStyle(.borderedProminent)
        .controlSize(.large)
        .accessibilityIdentifier("enterPreview")
    }
    .padding(24)
    .frame(maxWidth: 540)
  }
}

struct PreviewActionSheet: View {
  @Environment(\.dismiss) private var dismiss
  let title: String
  let macName: String
  let detail: String

  var body: some View {
    NavigationStack {
      List {
        Section {
          Label(macName, systemImage: "desktopcomputer")
          Text(detail).textSelection(.enabled)
        } header: {
          Text("Destination and scope")
        }
        Section {
          Label("Preview only", systemImage: "eye")
          Text("No request will be sent. Connect a Mac to perform this action when remote access is available.")
            .foregroundStyle(.secondary)
        }
      }
      .navigationTitle(title)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("Done") { dismiss() }
        }
      }
    }
    .presentationDetents([.medium, .large])
  }
}
