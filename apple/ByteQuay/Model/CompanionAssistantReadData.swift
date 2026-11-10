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
import Foundation

struct ReadAssistantToday: Decodable, Equatable, Sendable {
  let version: Int
  let generatedAt: Int64
  let day: String
  let state: String
  let enabled: Bool
  let agendaGeneratedAt: Int64?
  let summary: String?
  let failure: String?
  let items: [ReadAssistantTodayItem]
  let attention: [ReadAssistantAttention]
  let truncated: Bool

  func validate() throws {
    try ReadBounds.envelope(version, generatedAt)
    try ReadBounds.text(day, 32)
    guard ["NONE", "RUNNING", "READY", "FAILED"].contains(state) else { throw PairingError.invalidData }
    try ReadBounds.optionalTime(agendaGeneratedAt)
    try ReadBounds.text(summary ?? "", 8192)
    try ReadBounds.text(failure ?? "", 2000)
    try ReadBounds.count(items, 20)
    try ReadBounds.count(attention, 20)
    try ReadBounds.unique(items.map(\.id))
    try ReadBounds.unique(attention.map(\.id))
    try items.forEach { try $0.validate() }
    try attention.forEach { try $0.validate() }
  }
}

struct ReadAssistantTodayItem: Decodable, Equatable, Sendable {
  let id: String
  let title: String
  let action: String
  let reason: String
  let status: String
  let doneText: String?
  let reference: ReadAssistantReference?
  let truncated: Bool

  func validate() throws {
    try ReadBounds.text(id, 2000)
    guard !id.isEmpty, ["open", "done", "dismissed"].contains(status) else { throw PairingError.invalidData }
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(action, 256)
    try ReadBounds.text(reason, 2000)
    try ReadBounds.text(doneText ?? "", 2000)
    try reference?.validate()
  }
}

struct ReadAssistantAttention: Decodable, Equatable, Sendable {
  let id: String
  let title: String
  let message: String
  let state: String
  let occurredAt: Int64
  let expiresAt: Int64?
  let reference: ReadAssistantReference?
  let truncated: Bool

  func validate() throws {
    try ReadBounds.id(id)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(message, 4000)
    guard ["APPROVAL_REQUIRED", "ANSWER_REQUIRED", "PROPOSAL", "RESULT_READY", "COMPLETED", "ATTENTION", "PROGRESS"].contains(state) else { throw PairingError.invalidData }
    try ReadBounds.time(occurredAt)
    try ReadBounds.optionalTime(expiresAt)
    try reference?.validate()
  }
}

/// The signed read envelope supplies Mac, phone and grant; these fields preserve the owning workspace and hosting identity.
struct ReadAssistantReference: Decodable, Hashable, Sendable {
  let kind: String
  let workspaceID: String
  let hostingAccountID: Int64?
  let hostingRepositoryID: Int64?
  let taskID: String?
  let workItemID: String?
  let number: Int?
  let title: String
  let state: String?

  func validate() throws {
    try ReadBounds.id(workspaceID)
    try ReadBounds.text(title, 2000)
    try ReadBounds.text(state ?? "", 64)
    try ReadBounds.optionalPositive(hostingAccountID)
    try ReadBounds.optionalPositive(hostingRepositoryID)
    guard (hostingAccountID == nil) == (hostingRepositoryID == nil) else { throw PairingError.invalidData }
    switch kind {
    case "task":
      guard let taskID, UUID(uuidString: taskID) != nil, workItemID == nil, number == nil else { throw PairingError.invalidData }
    case "workItem":
      guard let workItemID, taskID == nil, number == nil else { throw PairingError.invalidData }
      try ReadBounds.id(workItemID)
    case "pullRequest":
      guard let number, hostingAccountID != nil, taskID == nil, workItemID == nil else { throw PairingError.invalidData }
      try ReadBounds.prNumber(number)
    default: throw PairingError.invalidData
    }
  }

  var label: String {
    switch kind {
    case "task": "Task"
    case "workItem": "Work item"
    default: "Pull request #\(number ?? 0)"
    }
  }
}

struct ReadAssistantProposal: Decodable, Equatable, Sendable {
  let kind: String
  let body: String
  let repository: String?
  let workspaceID: String?
  let workItemID: String?
  let truncated: Bool

  func validate() throws {
    guard ["DRAFT", "RULE"].contains(kind) else { throw PairingError.invalidData }
    try ReadBounds.text(body, 8192)
    try ReadBounds.text(repository ?? "", 1600)
    if let workspaceID {
      try ReadBounds.id(workspaceID)
    }
    if let workItemID {
      try ReadBounds.id(workItemID)
    }
  }
}

struct ReadAssistantResult: Decodable, Equatable, Sendable {
  let operation: String
  let outcome: String
  let detail: String?

  func validate() throws {
    try ReadBounds.id(operation)
    guard ["DONE", "REFUSED", "FAILED"].contains(outcome) else { throw PairingError.invalidData }
    try ReadBounds.text(detail ?? "", 2000)
  }
}

struct ReadAssistantReport: Decodable, Equatable, Sendable {
  let state: String
  let assessment: String?
  let outcome: String?
  let offer: String?
  let sourceTurnID: String?

  func validate() throws {
    try ReadBounds.text(state, 64)
    try ReadBounds.text(assessment ?? "", 4000)
    try ReadBounds.text(outcome ?? "", 2000)
    try ReadBounds.text(offer ?? "", 2000)
    if let sourceTurnID {
      try ReadBounds.id(sourceTurnID)
    }
  }
}
