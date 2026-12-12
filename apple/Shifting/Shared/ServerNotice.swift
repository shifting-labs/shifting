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

/// The server's line, drawn as iCloud's: in server mode while the server is down, with Use iCloud when this iPhone could read without
/// it; after Use iCloud, once the server is back, with Switch to server. Nothing switches by itself.
struct ServerNotice: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  /// When the page last read from the server, which it says while the server is down.
  var readAt: Date?
  /// Space around the line while it shows, as a list's top needs.
  var inset: CGFloat = 0
  @State private var closed = false
  @State private var busy = false

  var body: some View {
    Group {
      if store.isPreview {
        EmptyView()
      } else if sync.serverDown, !closed {
        VStack(alignment: .leading, spacing: 24) {
          ClosableNotice(icon: "server-off", tint: Hue.amber.slate, title: String(localized: "Can’t reach your server"), reason: downReason,
                         action: sync.canUseICloud ? String(localized: "Use iCloud") : nil, busy: busy)
          {
            choose { await sync.useICloud(store: store) }
          } close: {
            closed = true
          }
          if let readAt {
            Text("Read from your server at \(readAt.formatted(date: .omitted, time: .shortened))").slateCaption().padding(.horizontal, 4)
          }
        }
        .padding(inset)
      } else if sync.serverAvailable {
        ClosableNotice(icon: "server", tint: Hue.green.slate, title: String(localized: "Your server is available"),
                       reason: String(localized: "Your iPhones read through iCloud now. Switch to have the Cloud host answer again."),
                       action: String(localized: "Switch to server"), busy: busy)
        {
          choose { await sync.useServer(store: store) }
        } close: {
          sync.closeServerAvailable()
        }
        .padding(inset)
      }
    }
    // Put away while the server is down; it shows again the next time it goes down.
    .onChange(of: sync.serverDown) { _, down in
      if !down {
        closed = false
      }
    }
  }

  private var downReason: String {
    let wait = String(localized: "Pages show what they last read, and changes wait until it’s back.")
    return sync.canUseICloud ? wait
      : wait + " " + String(localized: "Reading through iCloud needs a Mac paired over iCloud and a GitHub sign-in in Settings.")
  }

  private func choose(_ change: @escaping @MainActor () async -> Void) {
    busy = true
    Task {
      await change()
      busy = false
    }
  }
}

/// Asked once, the first time this iPhone has a Cloud host: Use server chooses for the whole account; Not now, or a swipe, keeps iCloud
/// on this iPhone alone, so another phone's choice still reaches it.
struct FlowSheet: View {
  let use: () -> Void
  let notNow: () -> Void

  var body: some View {
    VStack(spacing: 16) {
      VStack(spacing: 12) {
        CloudMark(size: 56)
        Text("Use your server for everything?").slateText(.h4).foregroundStyle(Slate.foreground).multilineTextAlignment(.center)
      }
      .padding(.top, 8)
      VStack(spacing: 8) {
        Text("Your Cloud host reads GitHub.com for this iPhone and brings your Macs’ work along with it, so this iPhone needs no GitHub sign-in.")
          .foregroundStyle(Slate.foreground)
        Text("If your server is down, pages keep what they showed and changes wait until you choose iCloud.").foregroundStyle(Slate.mutedForeground)
      }
      .slateText(.muted).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
      VStack(spacing: 8) {
        Button("Use server", action: use).buttonStyle(SlateButtonStyle(wide: true))
        Button("Not now", action: notNow).buttonStyle(SlateButtonStyle(kind: .ghost, wide: true))
      }
      .padding(.top, 4)
      Text("Every iPhone and Mac on your account follows this. Change it on the Cloud host’s page.").slateCaption().multilineTextAlignment(.center)
    }
    .padding(.horizontal, 24).padding(.top, 16).padding(.bottom, 8)
    .presentationDetents([.medium])
    // Opaque like the app's own sheets: the system's see-through one shows the card behind it.
    .presentationBackground(Slate.popover)
    .presentationDragIndicator(.visible)
  }
}

/// Brings up the question once over whatever is open; a swipe counts as Not now.
struct AsksFlow: ViewModifier {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync

  func body(content: Content) -> some View {
    content.sheet(isPresented: Binding(get: { sync.asksFlow && !store.isPreview }, set: { shown in
      if !shown {
        sync.keepICloudForNow()
      }
    })) {
      FlowSheet(use: { Task { await sync.useServer(store: store) } }, notNow: { sync.keepICloudForNow() })
    }
  }
}
