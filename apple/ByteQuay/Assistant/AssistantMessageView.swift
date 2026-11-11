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

struct AssistantMessageView: View {
  @Environment(AppStore.self) private var store
  @Environment(\.dynamicTypeSize) private var textSize
  let message: ReadMessage
  let macID: UUID
  let conversationID: String
  let canNavigate: Bool
  let sourceGrant: PairingGrant?
  let playback: VoicePlaybackService
  let beforePlayback: () -> Void

  private var spokenReply: VoicePlaybackService.Reply? {
    VoicePlaybackService.Reply(message: message, macID: macID, conversationID: conversationID)
  }

  var body: some View {
    VStack(alignment: message.kind == "USER" ? .trailing : .leading, spacing: 5) {
      content
        .padding(.horizontal, message.kind == "USER" ? 14 : 0)
        .padding(.vertical, message.kind == "USER" ? 10 : 0)
        .background(message.kind == "USER" ? AssistantPalette.bubble : Color.clear,
                    in: UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6, topTrailingRadius: 20))
      if message.kind == "USER" {
        HStack(spacing: 4) {
          DesignIcon("check", size: 13)
          Text("Received by \(store.macName(macID))").designFont(12.5, weight: .medium, relativeTo: .caption)
        }
        .foregroundStyle(CompanionStyle.accent)
        .padding(.horizontal, 8).padding(.vertical, 3)
        .background(AssistantPalette.bubble, in: Capsule())
      }
    }
    .foregroundStyle(CompanionStyle.primaryText)
    .frame(maxWidth: .infinity, alignment: message.kind == "USER" ? .trailing : .leading)
    .padding(.leading, message.kind == "USER" && !textSize.isAccessibilitySize ? 31 : 0)
    .accessibilityValue(Date(timeIntervalSince1970: Double(message.at) / 1000).formatted(date: .abbreviated, time: .shortened))
    .onDisappear { playback.stop(ifPlaying: spokenReply) }
    .onChange(of: spokenReply) { old, _ in playback.stop(ifPlaying: old) }
  }

  private var content: some View {
    VStack(alignment: .leading, spacing: 8) {
      if message.kind != "USER", title != "Assistant" {
        Label(title, systemImage: symbol).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
      }
      if !message.text.isEmpty {
        Text(message.text).designFont(16).lineSpacing(2).textSelection(.enabled)
          .padding(.trailing, message.kind == "USER" ? 0 : 24)
          .accessibilityHint(message.kind == "USER" ? "Message from you" : "Message from Assistant")
      }
      if let reply = spokenReply {
        let speaking = playback.reply == reply && playback.isSpeaking
        Button {
          if speaking {
            playback.stop()
          } else {
            beforePlayback()
            playback.play(reply)
          }
        } label: {
          HStack(spacing: 5) {
            if speaking {
              Image(systemName: "stop.fill").font(.system(size: 14))
            } else {
              DesignIcon("volume-2", size: 14)
            }
            Text(speaking ? "Stop" : "Listen").designFont(13, relativeTo: .caption)
          }
          .foregroundStyle(CompanionStyle.secondaryText)
          .padding(.horizontal, 8).frame(minHeight: 30)
          .contentShape(Rectangle().inset(by: -7))
        }
        .buttonStyle(.plain).padding(.leading, -8)
        .accessibilityLabel(speaking ? "Stop playback" : "Play reply")
        .accessibilityHint(speaking ? "Stops reading this reply." : "Reads this reply aloud on this iPhone.")
        .accessibilityIdentifier("assistantPlayback-\(message.id)")
        if playback.reply == reply, let status = playback.message {
          Text(status).font(.caption).foregroundStyle(.secondary)
        }
      }
      if let proposal = message.proposal {
        if let repository = proposal.repository {
          Text(repository).font(.subheadline.weight(.medium))
        }
        if !proposal.body.isEmpty {
          Text(proposal.body).textSelection(.enabled)
        }
        Text(proposal.kind == "RULE" ? "Review and save this rule on the Mac." : "Proposal only. Review it on the Mac, or discuss it with the Assistant. Any existing work item is linked below.")
          .font(.footnote).foregroundStyle(.secondary)
        if proposal.truncated {
          Text("Proposal shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
        }
      }
      if let result = message.result {
        detail("Action", value: result.operation.replacingOccurrences(of: "_", with: " ").capitalized)
        detail("Outcome", value: result.outcome == "DONE" ? (result.operation == "OPEN" ? "Destination offered by Mac" : "Mac reported done") : result.outcome.capitalized)
        if let detail = result.detail, !detail.isEmpty {
          Text(detail).foregroundStyle(.secondary)
        }
      }
      if let report = message.report {
        detail("Reported state", value: report.state.replacingOccurrences(of: "_", with: " ").capitalized)
        if let assessment = report.assessment {
          Text(assessment)
        }
        if let outcome = report.outcome {
          Text(outcome)
        }
        if let offer = report.offer {
          Text("The Mac offers \(offer.lowercased()). Open the task to review the next step.").font(.footnote).foregroundStyle(.secondary)
        }
      }
      ForEach(Array((message.references ?? []).enumerated()), id: \.offset) { _, reference in
        AssistantReferenceButton(reference: reference, macID: macID, sourceGrant: sourceGrant) {
          AssistantCard(color: reference.state == "COMPLETED" ? CompanionStyle.success : CompanionStyle.accent,
                        symbol: reference.state == "COMPLETED" ? "circle-check" : ["RUNNING", "PROGRESS"].contains(reference.state ?? "") ? "loader-circle" : reference.kind == "workItem" ? "list-checks" : reference.kind == "pullRequest" ? "git-pull-request" : "circle-dot")
          {
            Text(reference.title).designFont(16).foregroundStyle(CompanionStyle.primaryText)
            if let state = reference.state {
              Text(state.replacingOccurrences(of: "_", with: " ").capitalized)
                .designFont(13, relativeTo: .caption).foregroundStyle(CompanionStyle.secondaryText)
            }
          }
        }
      }
      if canNavigate, let navigation = message.navigation {
        NavigationLink { AssistantDestinationView(navigation: navigation, conversationID: conversationID) } label: {
          Label("Open on this iPhone", systemImage: "arrow.up.forward.app").frame(minHeight: 44)
        }
      }
      if message.truncated {
        Text("Message shortened for iPhone.").font(.caption).foregroundStyle(.secondary)
      }
    }
  }

  @ViewBuilder
  private func detail(_ label: LocalizedStringKey, value: String) -> some View {
    if textSize.isAccessibilitySize {
      VStack(alignment: .leading, spacing: 4) {
        Text(label).font(.caption.weight(.semibold))
        Text(value).foregroundStyle(.secondary)
      }.accessibilityElement(children: .combine)
    } else {
      LabeledContent(label, value: value)
    }
  }

  private var title: String {
    switch message.kind {
    case "USER": "You"
    case "DRAFT": "Task proposal"
    case "RULE": "Rule proposal"
    case "RECEIPT": "Action result"
    case "REPORT": "Task report"
    case "FAILURE": "Assistant could not finish"
    case "LIST": "Linked work"
    default: "Assistant"
    }
  }

  private var symbol: String {
    switch message.kind {
    case "USER": "person.crop.circle"
    case "DRAFT", "RULE": "doc.text"
    case "RECEIPT", "REPORT": "text.badge.checkmark"
    case "FAILURE": "exclamationmark.circle"
    case "LIST": "list.bullet"
    default: "sparkles"
    }
  }
}
