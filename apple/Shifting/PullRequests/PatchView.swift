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

/// One file's diff: the path, then each hunk with its header, line numbers and wrapped code. Lines with review threads carry
/// their count, and a tap opens them under the line; threads whose line is gone sit above the diff.
struct PatchView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  let route: PatchRoute
  /// Another changed file, after Previous or Next.
  @State private var moved: PatchRoute?
  /// Lines whose threads show, by their place in the diff.
  @State private var open: Set<Int> = []
  @State private var placedLine = false

  /// The file showing: the one opened, or the one Previous or Next moved to, in place.
  private var file: PatchRoute {
    moved ?? route
  }

  var body: some View {
    let state = sync.reads.state(query, macID: file.pullRequest.macID)
    let threads = threads
    VStack(spacing: 0) {
      let files = changedFiles
      let index = files.firstIndex { $0.path == file.path }
      SlateHeader(title: (file.path as NSString).lastPathComponent, counts: (file.additions, file.deletions)) { SlateBackButton() } trailing: {
        if let index, files.count > 1 {
          HStack(spacing: 0) {
            step(files, to: index - 1, icon: "chevron-up", label: String(localized: "Previous file"))
            step(files, to: index + 1, icon: "chevron-down", label: String(localized: "Next file"))
          }
        }
      }
      ScrollViewReader { scroller in
        ScrollView {
          // Lazy: a long diff builds only the lines on screen.
          LazyVStack(alignment: .leading, spacing: 0) {
            FilePathLine(path: file.path)
            if case let .pullRequestPatch(value) = state.data, let patch = value.patch {
              let lines = Self.lines(patch)
              let placed = Self.place(threads, in: lines)
              if !placed.elsewhere.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                  Text("Comments on earlier code").slateText(.caption).foregroundStyle(Slate.mutedForeground)
                  ForEach(placed.elsewhere.indices, id: \.self) { index in
                    ReviewThreadCard(thread: placed.elsewhere[index], repository: file.pullRequest.repository)
                  }
                }
                .padding(.horizontal, 16).padding(.bottom, 16)
              }
              ForEach(Array(lines.enumerated()), id: \.offset) { index, line in
                let here = placed.byLine[index] ?? []
                VStack(alignment: .leading, spacing: 0) {
                  row(line, threads: here.count, open: open.contains(index)) {
                    if open.contains(index) {
                      open.remove(index)
                    } else {
                      open.insert(index)
                    }
                  }
                  if open.contains(index) {
                    VStack(alignment: .leading, spacing: 8) {
                      ForEach(here.indices, id: \.self) { item in
                        ReviewThreadCard(thread: here[item], repository: file.pullRequest.repository)
                      }
                    }
                    .padding(.horizontal, 12).padding(.vertical, 8)
                  }
                }
                .id(index)
              }
              .onAppear { reveal(lines: lines, placed: placed, scroller: scroller) }
              .onChange(of: placed.byLine.count) { reveal(lines: lines, placed: placed, scroller: scroller) }
            } else if let message = (state.data == nil ? state.message : nil) ?? unavailable(state.data) {
              SlateEmpty(icon: "file-x", title: message) {
                Button("Try again") {
                  Task {
                    await sync.release(query, macID: file.pullRequest.macID)
                    await sync.load(query, macID: file.pullRequest.macID, store: store, forceRefresh: true)
                  }
                }
                .buttonStyle(SlateButtonStyle(kind: .outline))
              }
              .padding(16)
            } else {
              DiffLoading()
            }
          }
          .padding(.bottom, 40)
        }
        // Another file starts at its top.
        .id(file.path)
      }
    }
    .background(Slate.background)
    .environment(\.slate, true)
    .toolbar(.hidden, for: .navigationBar)
    .modifier(ReadPolling(addresses: store.isPreview ? [] : [ReadAddress(macID: file.pullRequest.macID, query: query),
                                                             ReadAddress(macID: file.pullRequest.macID, query: discussion)]))
  }

  /// The pull request's changed files, as Files has read them.
  private var changedFiles: [ReadPRFile] {
    PullRequestScreen.filePages(file.pullRequest, head: file.head) { sync.reads.state($0, macID: file.pullRequest.macID).data }.flatMap(\.files)
  }

  private func step(_ files: [ReadPRFile], to index: Int, icon: String, label: String) -> some View {
    let there = files.indices.contains(index)
    return SlateIconButton(icon: icon, label: label) {
      guard there else { return }
      let next = files[index]
      moved = PatchRoute(pullRequest: file.pullRequest, head: file.head, path: next.path, additions: next.additions, deletions: next.deletions)
      open = []
      placedLine = true
    }
    .disabled(!there)
  }

  private var discussion: ReadQuery {
    PullRequestScreen.discussionQuery(file.pullRequest, head: file.head)
  }

  /// This file's review threads, from the conversation's first page.
  private var threads: [ReadPRThread] {
    guard case let .pullRequestDiscussion(value) = sync.reads.state(discussion, macID: file.pullRequest.macID).data else { return [] }
    return (value.threads ?? []).filter { $0.path == file.path }
  }

  /// Opened from a review comment or a finding: its line's threads show and the diff scrolls to them, once.
  private func reveal(lines: [Line], placed: Placed, scroller: ScrollViewProxy) {
    guard !placedLine, let line = file.line,
          let index = Self.index(of: line, side: file.side, in: lines, threads: placed.byLine.keys.sorted())
    else { return }
    placedLine = true
    if placed.byLine[index] != nil {
      open.insert(index)
    }
    Task { @MainActor in
      withAnimation { scroller.scrollTo(index, anchor: .center) }
    }
  }

  struct Placed {
    /// Threads under the diff line they sit on, by the line's place.
    var byLine: [Int: [ReadPRThread]] = [:]
    /// Threads on code the diff no longer has.
    var elsewhere: [ReadPRThread] = []
  }

  /// Where a line to open at is in the diff: on its side when that's known, since both sides can have its number, else its thread's
  /// line, else the new file's. Nil when the diff doesn't show it.
  nonisolated static func index(of line: Int, side: String?, in lines: [Line], threads: [Int]) -> Int? {
    if let side {
      return index(of: line, old: side == "LEFT", in: lines)
    }
    return threads.first { lines[$0].number == line } ?? index(of: line, old: false, in: lines)
  }

  private nonisolated static func index(of line: Int, old: Bool, in lines: [Line]) -> Int? {
    lines.firstIndex { $0.number == line && (old ? $0.kind == .removed : $0.kind == .added || $0.kind == .context) }
  }

  /// A thread sits on the new file's line, or on a removed line when it is on the old side.
  nonisolated static func place(_ threads: [ReadPRThread], in lines: [Line]) -> Placed {
    var placed = Placed()
    for thread in threads {
      let old = thread.side == "LEFT"
      if let line = thread.line, let index = index(of: line, old: old, in: lines) {
        placed.byLine[index, default: []].append(thread)
      } else {
        placed.elsewhere.append(thread)
      }
    }
    return placed
  }

  private var query: ReadQuery {
    .pullRequestPatch(workspaceID: file.pullRequest.workspaceID, number: file.pullRequest.number, expectedHead: file.head, path: file.path)
  }

  private func unavailable(_ data: ReadData?) -> String? {
    guard case let .pullRequestPatch(value) = data, value.patch == nil else { return nil }
    return value.unavailableReason ?? String(localized: "This file has no text diff.")
  }

  @ViewBuilder private func row(_ line: Line, threads: Int, open: Bool, toggle: @escaping () -> Void) -> some View {
    if line.kind == .hunk {
      FileDiffLine(line: line)
    } else if threads > 0 {
      Button(action: toggle) { SlateDiffLine(line: line, threads: threads, open: open).contentShape(Rectangle()) }
        .buttonStyle(.plain)
        .accessibilityHint(open ? "Hides the review comments" : "Shows the review comments")
    } else {
      SlateDiffLine(line: line)
    }
  }

  struct Line: Equatable {
    enum Kind: Equatable { case hunk, added, removed, context }
    let kind: Kind
    /// The new file's line, or the old one's for a removed line.
    let number: Int?
    let text: String
  }

  /// What VoiceOver says for a line, since no sign shows whether it was added or removed.
  nonisolated static func spoken(_ line: Line) -> String {
    let number = line.number.map { String(localized: "line \($0)") } ?? ""
    let kind = switch line.kind {
    case .added: String(localized: "Added")
    case .removed: String(localized: "Removed")
    default: ""
    }
    return [kind, number, line.text].filter { !$0.isEmpty }.joined(separator: ", ")
  }

  /// A review comment's last `count` lines of its diff hunk, numbered, as GitHub shows them above the comment.
  nonisolated static func tail(_ hunk: String, count: Int = 4) -> [Line] {
    Array(lines(hunk).filter { $0.kind != .hunk }.suffix(count))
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

/// A file's whole path, muted, which breaks after a slash rather than inside a folder's name.
struct FilePathLine: View {
  let path: String

  var body: some View {
    Text(verbatim: path.replacingOccurrences(of: "/", with: "/" + String(UnicodeScalar(0x200B)!)))
      .slateText(.caption.weight(.regular).monospaced).foregroundStyle(Slate.mutedForeground)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 12)
      .accessibilityLabel(path)
  }
}

/// "Loading the diff" with a spinner, centered under the path.
struct DiffLoading: View {
  var body: some View {
    HStack(spacing: 8) {
      Spinner(size: 16, color: Slate.mutedForeground)
      Text("Loading the diff")
    }
    .slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
    .frame(maxWidth: .infinity, minHeight: 44).padding(.top, 48)
  }
}

/// A review thread as GitHub shows it beside its code: every reply with its author and age, Resolved or Outdated marked. A
/// resolved thread folds to one line until tapped.
struct ReviewThreadCard: View {
  let thread: ReadPRThread
  let repository: String
  @State private var unfolded = false

  var body: some View {
    SlateCard {
      if thread.resolved, !unfolded {
        Button { unfolded = true } label: {
          HStack(spacing: 8) {
            DesignIcon("circle-check", size: 16).foregroundStyle(Slate.successText)
            Text(thread.comments.count == 1 ? String(localized: "Resolved · 1 comment") : String(localized: "Resolved · \(thread.comments.count) comments"))
              .foregroundStyle(Slate.mutedForeground)
            if let first = thread.comments.first {
              Text(verbatim: first.actor).foregroundStyle(Slate.foreground).lineLimit(1)
            }
            Spacer(minLength: 0)
            DesignIcon("chevron-down", size: 16).foregroundStyle(Slate.mutedForeground)
          }
          .slateText(.muted)
          .padding(.horizontal, 16).frame(minHeight: 44)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint("Shows the resolved comments")
      } else {
        VStack(alignment: .leading, spacing: 12) {
          if thread.resolved || thread.outdated {
            HStack(spacing: 8) {
              if thread.resolved {
                SlateBadge(text: String(localized: "Resolved"), icon: "circle-check", tint: Slate.successText)
              }
              if thread.outdated {
                SlateBadge(text: String(localized: "Outdated"), icon: "clock", tint: Slate.warningText)
              }
            }
          }
          ForEach(thread.comments.indices, id: \.self) { index in
            let comment = thread.comments[index]
            if index > 0 {
              SlateDivider()
            }
            VStack(alignment: .leading, spacing: 8) {
              HStack(spacing: 8) {
                Avatar(repository: repository, login: comment.actor, size: 24)
                (Text(comment.actor).font(SlateText.ui.font).foregroundColor(Slate.foreground)
                  + Text(verbatim: comment.at.map { " · \(Feed.age(Date(milliseconds: $0)))" } ?? ""))
                  .slateText(.muted).foregroundStyle(Slate.mutedForeground).lineLimit(1)
              }
              Prose(text: comment.body, repository: repository)
            }
          }
        }
        .padding(16)
      }
    }
  }
}
