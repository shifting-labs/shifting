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
import ActivityKit
import ShiftingSync
import SwiftUI
import WidgetKit

@main
struct ShiftingLiveActivities: WidgetBundle {
  var body: some Widget {
    TaskActivityWidget()
  }
}

/// A running task on the lock screen and in the Dynamic Island: its title and Mac, set on the phone, and its phase, steps and time,
/// which its Mac keeps current through a Remote server. A tap opens the task.
struct TaskActivityWidget: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: TaskActivityAttributes.self) { context in
      LockScreenView(attributes: context.attributes, state: context.state)
        .widgetURL(context.attributes.link)
    } dynamicIsland: { context in
      let state = context.state
      return DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          PhaseIcon(phase: state.phase).font(.title3)
        }
        DynamicIslandExpandedRegion(.trailing) {
          Elapsed(state: state).font(.subheadline).frame(width: 72, alignment: .trailing)
        }
        DynamicIslandExpandedRegion(.center) {
          Text(context.attributes.title).font(.subheadline.weight(.semibold)).lineLimit(1)
        }
        DynamicIslandExpandedRegion(.bottom) {
          HStack {
            Detail(macName: context.attributes.macName, isHost: context.attributes.isHost, state: state)
            Spacer(minLength: 8)
            Steps(state: state)
          }
          .font(.caption).foregroundStyle(.secondary).padding(.horizontal, 8)
        }
      } compactLeading: {
        PhaseIcon(phase: state.phase)
      } compactTrailing: {
        Elapsed(state: state).frame(width: 44, alignment: .trailing)
      } minimal: {
        PhaseIcon(phase: state.phase)
      }
      .widgetURL(context.attributes.link)
    }
  }
}

private struct LockScreenView: View {
  let attributes: TaskActivityAttributes
  let state: TaskActivityState

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      PhaseIcon(phase: state.phase).font(.title2)
      VStack(alignment: .leading, spacing: 2) {
        Text(attributes.title).font(.headline).lineLimit(2)
        Detail(macName: attributes.macName, isHost: attributes.isHost, state: state).font(.subheadline).foregroundStyle(.secondary)
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        Elapsed(state: state).font(.subheadline).frame(width: 72, alignment: .trailing)
        Steps(state: state).font(.subheadline).foregroundStyle(.secondary)
      }
    }
    .padding(16)
  }
}

/// "Studio Mac · Working"; a task host's name after its mark, the cloud on a filled tile the app draws for it.
private struct Detail: View {
  let macName: String
  let isHost: Bool
  let state: TaskActivityState

  var body: some View {
    HStack(spacing: 6) {
      if isHost {
        Image(systemName: "cloud").font(.system(size: 9, weight: .semibold)).foregroundStyle(.black)
          .frame(width: 16, height: 16).background(.white, in: RoundedRectangle(cornerRadius: 4)).accessibilityHidden(true)
      }
      Text("\(macName) · \(state.phase.label)").lineLimit(1)
    }
  }
}

/// "12 steps", once the Mac counts them.
private struct Steps: View {
  let state: TaskActivityState

  var body: some View {
    if let steps = state.steps {
      Text("\(steps) steps").lineLimit(1)
    }
  }
}

/// The time since the run started, which iOS counts by itself; nothing once it has ended. A timer takes the width of the longest
/// time it could show, so each place gives it a fixed one.
private struct Elapsed: View {
  let state: TaskActivityState

  var body: some View {
    if !state.phase.ends {
      Text(timerInterval: Date(timeIntervalSince1970: Double(state.startedAt) / 1000) ... .distantFuture, countsDown: false)
        .monospacedDigit()
        .multilineTextAlignment(.trailing)
    }
  }
}

private struct PhaseIcon: View {
  let phase: TaskActivityState.Phase

  var body: some View {
    Image(systemName: phase.symbol).foregroundStyle(phase.tint)
  }
}

private extension TaskActivityState.Phase {
  var label: String {
    switch self {
    case .working: String(localized: "Working")
    case .needsYou: String(localized: "Needs you")
    case .done: String(localized: "Done")
    case .failed: String(localized: "Failed")
    case .stopped: String(localized: "Stopped")
    }
  }

  var symbol: String {
    switch self {
    case .working: "circle.dotted.circle"
    case .needsYou: "hand.raised.fill"
    case .done: "checkmark.circle.fill"
    case .failed: "exclamationmark.triangle.fill"
    case .stopped: "stop.circle.fill"
    }
  }

  var tint: Color {
    switch self {
    case .working: .blue
    case .needsYou: .orange
    case .done: .green
    case .failed: .red
    case .stopped: .secondary
    }
  }
}
