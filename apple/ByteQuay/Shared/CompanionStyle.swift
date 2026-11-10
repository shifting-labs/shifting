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
  static let accent = Color(uiColor: UIColor { traits in
    traits.userInterfaceStyle == .dark
      ? UIColor(red: 0.50, green: 0.71, blue: 1, alpha: 1)
      : UIColor(red: 0.035, green: 0.41, blue: 0.85, alpha: 1)
  })
  static let background = Color(uiColor: .systemGroupedBackground)
  static let surface = Color(uiColor: .secondarySystemGroupedBackground)
}

struct Surface<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: 12) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(16)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: 16))
      .overlay {
        RoundedRectangle(cornerRadius: 16).strokeBorder(.primary.opacity(0.06))
      }
  }
}

struct MacScopePicker: View {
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
        Image(systemName: store.selectedMacID == nil ? "square.grid.2x2" : "desktopcomputer")
        if !textSize.isAccessibilitySize {
          Text(store.selectedMacID.map(store.macName) ?? "All Macs")
            .truncationMode(.tail)
            .frame(maxWidth: 72)
          Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
        }
      }
      .font(.subheadline.weight(.medium))
      .lineLimit(1)
      .padding(.horizontal, 12)
      .frame(minWidth: 44, minHeight: 36)
      .foregroundStyle(.primary)
      .background(CompanionStyle.surface, in: Capsule())
      .overlay { Capsule().strokeBorder(.primary.opacity(0.08)) }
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
    Label(store.macName(macID), systemImage: "desktopcomputer")
      .font(.caption)
      .foregroundStyle(.secondary)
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
