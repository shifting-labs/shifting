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

/// One file's diff: the path, then each hunk with its header, line numbers, signs and wrapped code.
struct PatchView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let route: PatchRoute

  var body: some View {
    let state = sync.reads.state(query, macID: route.pullRequest.macID)
    VStack(spacing: 0) {
      NavHeader(title: (route.path as NSString).lastPathComponent, subtitle: "+\(route.additions) −\(route.deletions)") { BackButton() } trailing: { EmptyView() }
      ScrollView {
        // Lazy: a long diff builds only the lines on screen.
        LazyVStack(alignment: .leading, spacing: 0) {
          Text(route.path).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.fg2).padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 10)
          if case let .pullRequestPatch(value) = state.data, let patch = value.patch {
            ForEach(Array(Self.lines(patch).enumerated()), id: \.offset) { _, line in
              row(line)
            }
          } else if let message = (state.data == nil ? state.message : nil) ?? unavailable(state.data) {
            VStack(spacing: 12) {
              Text(message).bqFont(16, 21, relativeTo: .callout).foregroundStyle(BQ.fg2).multilineTextAlignment(.center)
              Button("Try again") {
                Task {
                  await sync.release(query, macID: route.pullRequest.macID)
                  await sync.load(query, macID: route.pullRequest.macID, store: store, forceRefresh: true)
                }
              }
              .buttonStyle(BQButtonStyle(fill: false))
            }
            .frame(maxWidth: .infinity).padding(.top, 60).padding(.horizontal, 24)
          } else {
            HStack(spacing: 8) {
              Spinner(size: 16)
              Text("Loading the diff")
            }
            .bqFont(15, 20, relativeTo: .subheadline).foregroundStyle(BQ.fg2).frame(maxWidth: .infinity).padding(.top, 60)
          }
        }
        .padding(.bottom, 40)
      }
    }
    .background(BQ.page)
    .toolbar(.hidden, for: .navigationBar)
    .hidesTabBar()
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: route.pullRequest.macID, query: query)]))
  }

  private var query: ReadQuery {
    .pullRequestPatch(workspaceID: route.pullRequest.workspaceID, number: route.pullRequest.number, expectedHead: route.head, path: route.path)
  }

  private func unavailable(_ data: ReadData?) -> String? {
    guard case let .pullRequestPatch(value) = data, value.patch == nil else { return nil }
    return value.unavailableReason ?? String(localized: "This file has no text diff.")
  }

  @ViewBuilder private func row(_ line: Line) -> some View {
    switch line.kind {
    case .hunk:
      Text(line.text).bqFont(13, 18, mono: true, relativeTo: .footnote).foregroundStyle(BQ.info)
        .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 52).padding(.trailing, 16).padding(.vertical, 8).background(BQ.infoTint)
    case .added, .removed, .context:
      HStack(alignment: .top, spacing: 8) {
        Text(line.number.map(String.init) ?? "").foregroundStyle(BQ.fg2).frame(width: 30, alignment: .trailing)
        Text(line.kind == .added ? "+" : line.kind == .removed ? "−" : " ").foregroundStyle(BQ.fg2).frame(width: 10)
        Text(verbatim: line.text).foregroundStyle(BQ.fg).frame(maxWidth: .infinity, alignment: .leading)
      }
      .bqFont(13, 20, mono: true, relativeTo: .footnote)
      .padding(.leading, 6).padding(.trailing, 12).padding(.vertical, 1)
      .background(line.kind == .added ? BQ.okTint : line.kind == .removed ? BQ.badTint : .clear)
      .accessibilityElement(children: .combine)
    }
  }

  struct Line: Equatable {
    enum Kind: Equatable { case hunk, added, removed, context }
    let kind: Kind
    /// The new file's line, or the old one's for a removed line.
    let number: Int?
    let text: String
  }

  /// Splits a unified diff into hunk headers and numbered lines.
  nonisolated static func lines(_ patch: String) -> [Line] {
    var old = 0
    var new = 0
    return patch.split(separator: "\n", omittingEmptySubsequences: false).compactMap { raw in
      let text = String(raw)
      if text.hasPrefix("@@") {
        let numbers = text.split(separator: " ").dropFirst().prefix(2).map { $0.dropFirst().split(separator: ",").first.flatMap { Int($0) } ?? 0 }
        old = numbers.first ?? 0
        new = numbers.dropFirst().first ?? 0
        return Line(kind: .hunk, number: nil, text: text)
      }
      if text.hasPrefix("\\") || (text.isEmpty && raw.endIndex == patch.endIndex) {
        return nil
      }
      let body = String(text.dropFirst())
      switch text.first {
      case "+":
        defer { new += 1 }
        return Line(kind: .added, number: new, text: body)
      case "-":
        defer { old += 1 }
        return Line(kind: .removed, number: old, text: body)
      default:
        defer { old += 1; new += 1 }
        return Line(kind: .context, number: new, text: body)
      }
    }
  }
}
