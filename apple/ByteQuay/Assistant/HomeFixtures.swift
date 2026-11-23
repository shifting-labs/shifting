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
#if DEBUG
  import SwiftUI

  /// `--ui-home <board>` draws one of the Assistant Home design's boards on sample data; `--ui-cards <kind>` draws one card kind
  /// in each of its states, and `--ui-cards all` (or `all-ctx`) every kind idle (or with Context open), as the design's catalogs do. Times read 09:41 like the design's. `--ui-frozen` holds the answer's toast and
  /// the landing highlight still for screenshots.
  enum HomeFixture {
    static func argument(_ name: String) -> String? {
      let arguments = ProcessInfo.processInfo.arguments
      return arguments.firstIndex(of: name).flatMap { arguments.indices.contains($0 + 1) ? arguments[$0 + 1] : nil }
    }

    static var board: SampleHome.Board? {
      argument("--ui-home").flatMap(SampleHome.Board.init)
    }

    static var catalog: String? {
      argument("--ui-cards")
    }

    static var receiptTime: Date {
      SampleData.at(9, 41, now: .now)
    }

    @MainActor static func apply(memory: HomeMemory, store: AppStore, shell: Shell) {
      memory.frozen = ProcessInfo.processInfo.arguments.contains("--ui-frozen")
      if catalog != nil {
        store.previewMacStates[SampleData.studio] = .asleep
      }
      guard let board else { return }
      let studio = SampleData.studio.uuidString.lowercased()
      let state = SampleHome.phases(board, at: receiptTime)
      for (key, phase) in state.phases {
        memory.previewPhases["\(studio)/\(SampleHome.cardID(key))"] = phase
      }
      memory.highlighted = state.highlighted.map { "\(studio)/\(SampleHome.cardID($0))" }
      // The tapped question's toast; its card and the answered ones are off the page.
      if board == .acted, let card = SampleHome.card("q1", now: .now), let option = card.options.first {
        memory.answer = HomeMemory.Answer(key: "\(studio)/\(card.id)", mac: SampleData.studio, card: card.id, option: option.id, label: option.label,
                                          undoable: option.undoable)
      }
      // Landing comes from a tapped notification, which scrolls Home to its card.
      shell.jump = state.highlighted.map(SampleHome.cardID)
      memory.moreOpen = state.expanded
      memory.hidesStatus = board == .stressA || board == .stressB
      switch board {
      case .asleep: store.previewMacStates[SampleData.studio] = .asleep
      case .offline: store.previewMacStates[SampleData.studio] = .offline(since: SampleData.at(8, 52, now: .now))
      default: break
      }
    }
  }

  /// One card kind in each state it shows: idle, Context open, confirm inline when it has one, failed, and queued while its Mac
  /// sleeps. A tapped card leaves the page, so sending and answered show only in the toast.
  struct CardCatalog: View {
    @Environment(AppStore.self) private var store
    @Environment(CompanionSyncService.self) private var sync
    @Environment(Overlays.self) private var overlays
    @Environment(Shell.self) private var shell
    @Environment(HomeMemory.self) private var memory
    let key: String

    var body: some View {
      let feed = Feed(store: store, sync: sync)
      let actions = HomeActions(store: store, sync: sync, overlays: overlays, shell: shell, memory: memory)
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if key == "all" || key == "all-ctx" {
            // The design's "Every card kind" boards: each kind idle, or with Context open.
            ForEach(SampleHome.catalog, id: \.id) { entry in
              if let card = SampleHome.card(entry.id, now: .now) {
                Text(entry.label).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.brandText)
                  .padding(.horizontal, 4).padding(.top, 6)
                AssistantCard(item: HomeModel.Card(mac: feed.mac(SampleData.studio), card: card, answer: nil, phase: .idle), actions: actions,
                              contextOpen: key == "all-ctx")
              }
            }
          } else if let card = SampleHome.card(key, now: .now) {
            let mac = feed.mac(SampleData.studio)
            let confirm = card.options.firstIndex { $0.confirm != nil }
            ForEach(Array(states(confirm: confirm).enumerated()), id: \.offset) { index, state in
              Text(state.caption).bqFont(13, 18, weight: .semibold, relativeTo: .footnote).foregroundStyle(BQ.brandText)
                .padding(.horizontal, 4).padding(.top, 6)
              AssistantCard(item: HomeModel.Card(mac: mac, card: card, answer: nil, phase: state.phase), actions: actions,
                            contextOpen: state.context, confirming: state.confirm.map { card.options[$0].id })
                .id("\(key)-\(index)")
            }
          }
        }
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 16)
      }
      .background(BQ.page)
    }

    private func states(confirm: Int?) -> [(caption: String, phase: CardPhase, context: Bool, confirm: Int?)] {
      var states: [(caption: String, phase: CardPhase, context: Bool, confirm: Int?)] = [("Idle", .idle, false, nil), ("Context open", .idle, true, nil)]
      if let confirm {
        states.append(("Confirm inline", .idle, false, confirm))
      }
      states += [("Failed", .failed(option: "option.0", message: nil), false, nil), ("Queued · Mac asleep", .queued(option: "option.0"), false, nil)]
      return states
    }
  }
#endif
