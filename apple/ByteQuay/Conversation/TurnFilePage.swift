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
      let counts = file.map { ($0.added, $0.removed) } ?? read.map { ($0.added, $0.removed) }
      NavHeader(title: (path as NSString).lastPathComponent, subtitle: counts.map { "+\($0.0) −\($0.1)" }) { BackButton() } trailing: {
        if let index, route.files.count > 1 {
          HStack(spacing: 8) {
            step(to: index - 1, icon: "chevron-up", label: String(localized: "Previous file"))
            step(to: index + 1, icon: "chevron-down", label: String(localized: "Next file"))
          }
        }
      }
      ScrollView {
        // Lazy: a long diff builds only the lines on screen.
        LazyVStack(alignment: .leading, spacing: 0) {
          Text(verbatim: path).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 10)
          if case let .taskTurnFile(value) = state.data {
            ForEach(Array(value.lines.enumerated()), id: \.offset) { _, line in
              if line.kind == .hunk {
                Text(verbatim: line.text).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.info)
                  .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 52).padding(.trailing, 16).padding(.vertical, 8).background(BQ.infoTint)
              } else {
                DiffLine(line: PatchView.Line(kind: line.kind == .add ? .added : line.kind == .del ? .removed : .context, number: line.number, text: line.text))
                  .accessibilityElement(children: .combine)
              }
            }
            if value.later > 0 {
              Text("\(value.later) more lines on the Mac").bqFont(13, 18, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.horizontal, 16).padding(.top, 12)
            }
          } else if let message = state.data == nil ? state.message : nil {
            Text(message).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2).multilineTextAlignment(.center)
              .frame(maxWidth: .infinity).padding(.top, 60).padding(.horizontal, 24)
          } else {
            HStack(spacing: 8) {
              Spinner(size: 16, color: BQ.fg2)
              Text("Loading the diff")
            }
            .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity).padding(.top, 60)
          }
        }
        .padding(.bottom, 40)
      }
      // Another file starts at its top.
      .id(path)
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.macID, query: query)]))
  }

  private func step(to index: Int, icon: String, label: String) -> some View {
    let there = route.files.indices.contains(index)
    return GlassButton(icon: icon, label: label) {
      guard there else { return }
      path = route.files[index].path
    }
    .disabled(!there).opacity(there ? 1 : 0.4)
  }
}
