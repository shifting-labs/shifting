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
    VStack(alignment: message.kind == "USER" ? .trailing : .leading, spacing: 6) {
      content
        .padding(message.kind == "USER" ? 12 : 0)
        .background(message.kind == "USER" ? Color.cyan.opacity(0.12) : Color.clear, in: RoundedRectangle(cornerRadius: 18))
      ViewThatFits(in: .horizontal) {
        HStack(spacing: 8) {
          OriginLabel(macID: macID)
          timestamp
        }
        VStack(alignment: .leading, spacing: 4) {
          OriginLabel(macID: macID)
          timestamp
        }
      }
    }
    .frame(maxWidth: .infinity, alignment: message.kind == "USER" ? .trailing : .leading)
    .padding(.leading, message.kind == "USER" && !textSize.isAccessibilitySize ? 28 : 0)
    .onDisappear { playback.stop(ifPlaying: spokenReply) }
    .onChange(of: spokenReply) { old, _ in playback.stop(ifPlaying: old) }
  }

  private var timestamp: some View {
    Text(Date(timeIntervalSince1970: Double(message.at) / 1000), format: .dateTime.month().day().hour().minute())
      .font(.caption2).foregroundStyle(.secondary)
  }

  private var content: some View {
    VStack(alignment: .leading, spacing: 8) {
      if message.kind != "USER", title != "Assistant" {
        Label(title, systemImage: symbol).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
      }
      if !message.text.isEmpty {
        Text(message.text).textSelection(.enabled)
          .accessibilityHint(message.kind == "USER" ? "Message from you" : "Message from Assistant")
      }
      if let reply = spokenReply {
        let speaking = playback.reply == reply && playback.isSpeaking
        Button(speaking ? "Stop playback" : "Play reply", systemImage: speaking ? "stop.fill" : "speaker.wave.2") {
          if speaking {
            playback.stop()
          } else {
            beforePlayback()
            playback.play(reply)
          }
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .frame(minHeight: 44)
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
        AssistantReferenceLink(reference: reference, macID: macID, sourceGrant: sourceGrant)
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
