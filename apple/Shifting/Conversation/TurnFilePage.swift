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
import ShiftingSync
import SwiftUI

/// View changes for a turn without a pull request: one file the turn changed, its diff over the turn from the Mac's snapshots.
struct TurnFileRoute: Hashable {
  let macID: UUID
  let workspaceID: String
  let taskID: String
  let turnID: String
  /// The turn's changed files, in the order its files card lists them.
  let files: [ReadTaskTurn.File]
  let path: String
}

/// One file the turn changed, as the pull request's file page shows one: numbered diff lines, and the turn's other files a tap away.
struct TurnFilePage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let route: TurnFileRoute
  @State private var path: String?

  var body: some View {
    let path = path ?? route.path
    let file = route.files.first { $0.path == path }
    let index = route.files.firstIndex { $0.path == path }
    let query = ReadQuery.taskTurnFile(workspaceID: route.workspaceID, taskID: route.taskID, turnID: route.turnID, path: path)
    let state = sync.reads.state(query, macID: route.macID)
    VStack(spacing: 0) {
      let read: ReadTaskTurnFile? = if case let .taskTurnFile(value) = state.data {
        value
      } else {
        nil
      }
      let counts = file.map { (added: $0.added, removed: $0.removed) } ?? read.map { (added: $0.added, removed: $0.removed) }
      SlateHeader(title: (path as NSString).lastPathComponent, counts: counts) { SlateBackButton() } trailing: {
        if let index, route.files.count > 1 {
          HStack(spacing: 0) {
            step(to: index - 1, icon: "chevron-up", label: String(localized: "Previous file"))
            step(to: index + 1, icon: "chevron-down", label: String(localized: "Next file"))
          }
        }
      }
      ScrollView {
        // Lazy: a long diff builds only the lines on screen.
        LazyVStack(alignment: .leading, spacing: 0) {
          FilePathLine(path: path)
          if case let .taskTurnFile(value) = state.data {
            ForEach(Array(value.lines.enumerated()), id: \.offset) { _, line in
              FileDiffLine(line: PatchView.Line(kind: line.kind == .hunk ? .hunk : line.kind == .add ? .added : line.kind == .del ? .removed : .context,
                                                number: line.number, text: line.text))
            }
            if value.later > 0 {
              Text("\(value.later) more lines on the Mac").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
                .padding(.horizontal, 16).padding(.top, 12)
            }
          } else if let message = state.data == nil ? state.message : nil {
            SlateEmpty(icon: "cloud-off", title: message) {}.padding(16)
          } else {
            DiffLoading()
          }
        }
        .padding(.bottom, 40)
      }
      // Another file starts at its top.
      .id(path)
    }
    .background(Slate.background)
    .environment(\.slate, true)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: query)]))
  }

  private func step(to index: Int, icon: String, label: String) -> some View {
    let there = route.files.indices.contains(index)
    return SlateIconButton(icon: icon, label: label) {
      guard there else { return }
      path = route.files[index].path
    }
    .disabled(!there)
  }
}
