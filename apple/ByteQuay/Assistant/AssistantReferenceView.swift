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
import ByteQuaySync
import SwiftUI

struct AssistantReferenceLink: View {
  let reference: ReadAssistantReference
  let macID: UUID
  let sourceGrant: PairingGrant?

  var body: some View {
    AssistantReferenceButton(reference: reference, macID: macID, sourceGrant: sourceGrant) {
      HStack(spacing: 6) {
        Text("Open \(reference.label): \(reference.title)")
        DesignIcon("chevron-right", size: 13)
      }
      .designFont(13, weight: .medium, relativeTo: .caption)
      .multilineTextAlignment(.leading).frame(minHeight: 44)
    }
  }
}

struct AssistantReferenceButton<Label: View>: View {
  @Environment(CompanionSyncService.self) private var sync
  let reference: ReadAssistantReference
  let macID: UUID
  let sourceGrant: PairingGrant?
  @ViewBuilder var label: Label
  @State private var selection: AssistantReferenceSelection?

  var body: some View {
    Button {
      guard let sourceGrant, sourceGrant.macID == macID else { return }
      let captured = AssistantReferenceSelection(reference: reference, grant: sourceGrant)
      guard captured.matches(sync.activeGrant(macID)) else { return }
      selection = captured
    } label: { label }
      .buttonStyle(.plain)
      .disabled(sourceGrant.map { $0.macID != macID || !AssistantReferenceSelection(reference: reference, grant: $0).matches(sync.activeGrant(macID)) } ?? true)
      .accessibilityLabel("Open \(reference.label): \(reference.title)")
      .accessibilityIdentifier("assistantReference-\(reference.kind)-\(reference.taskID ?? reference.workItemID ?? String(reference.number ?? 0))")
      .navigationDestination(item: $selection) { AssistantReferenceDestination(selection: $0) }
  }
}

struct AssistantReferenceDestination: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let selection: AssistantReferenceSelection
  @State private var openedSelection: AssistantReferenceSelection?
  private var reference: ReadAssistantReference {
    selection.reference
  }

  private var catalog: ReadViewState {
    sync.reads.state(.catalog, macID: selection.macID)
  }

  private var workspaceMatches: Bool {
    selection.matches(sync.activeGrant(selection.macID))
      && selection.matches(catalog: catalog, alreadyOpened: openedSelection == selection)
  }

  var body: some View {
    Group {
      if !selection.matches(sync.activeGrant(selection.macID)) {
        VStack(spacing: 0) {
          CompanionDetailHeader(title: reference.title, subtitle: store.macName(selection.macID))
          ContentUnavailableView("Reference unavailable", systemImage: "lock", description: Text("The original Mac or pairing is no longer available. Reopen the card after reconnecting."))
        }
      } else if workspaceMatches {
        switch reference.kind {
        case "task":
          ConnectedTaskDetail(taskID: reference.taskID ?? "", macID: selection.macID, workspaceID: reference.workspaceID)
        case "workItem":
          ConnectedWorkItemDetail(macID: selection.macID, workspaceID: reference.workspaceID, workItemID: reference.workItemID ?? "")
        case "pullRequest":
          NavigationPullRequestView(target: ReadNavigationTarget(kind: "pullRequest", page: nil, workspaceID: reference.workspaceID, section: nil, taskID: nil,
                                                                 hostingAccountID: reference.hostingAccountID, hostingRepositoryID: reference.hostingRepositoryID, number: reference.number), macID: selection.macID)
        default: EmptyView()
        }
      } else {
        VStack(spacing: 0) {
          CompanionDetailHeader(title: reference.title, subtitle: store.macName(selection.macID))
          ScrollView {
            Surface {
              Text("Checking the original workspace and hosting account before opening this reference.").font(.subheadline)
              AssistantReadStatus(state: catalog, macID: selection.macID, query: .catalog)
              if catalog.data != nil, !catalog.isStale {
                Text("The original workspace or hosting account is no longer available in this Mac's catalog.").foregroundStyle(.secondary)
              }
            }.padding()
          }
        }
      }
    }
    .background(CompanionStyle.background)
    .foregroundStyle(CompanionStyle.primaryText)
    .toolbar(.hidden, for: .navigationBar)
    .toolbar(.hidden, for: .tabBar)
    .modifier(ReadPolling(addresses: [ReadAddress(macID: selection.macID, query: .catalog)]))
    .onChange(of: workspaceMatches, initial: true) { _, matches in
      // Refreshing the same catalog must not unmount a task and discard its draft.
      openedSelection = matches ? selection : nil
    }
  }
}
