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
import Foundation
#if canImport(ActivityKit) && os(iOS)
  import ActivityKit
#endif

/// A running task's changing part on the lock screen and in the Dynamic Island. It's what the task's Mac sends through a Remote
/// server, in plain form for Apple to draw, so it never holds the task's words: only a phase, a count and a time.
public struct TaskActivityState: Codable, Hashable, Sendable {
  public enum Phase: String, Codable, Sendable {
    case working, needsYou, done, failed, stopped

    /// Done, failed and stopped end the activity.
    public var ends: Bool {
      self == .done || self == .failed || self == .stopped
    }
  }

  public let phase: Phase
  /// Steps so far; nil while the Mac doesn't count them.
  public let steps: Int?
  /// When the task's run started, in milliseconds: the lock screen counts the time since by itself.
  public let startedAt: Int64

  public init(phase: Phase, steps: Int?, startedAt: Int64) {
    self.phase = phase
    self.steps = steps
    self.startedAt = startedAt
  }
}

#if canImport(ActivityKit) && os(iOS)
  /// A running task on the lock screen and in the Dynamic Island. Its fixed part, the title and the Mac's name, is set on the
  /// phone when it starts and never leaves it.
  public struct TaskActivityAttributes: ActivityAttributes {
    public typealias ContentState = TaskActivityState

    public let macID: UUID
    public let taskID: String
    public let title: String
    public let macName: String
    /// The task runs on a task host, whose mark goes before its name.
    public let isHost: Bool
    /// What the phone, its server and the Mac call this activity: an ID of the phone's own making, not ActivityKit's.
    public let activityID: UUID

    public init(macID: UUID, taskID: String, title: String, macName: String, isHost: Bool = false, activityID: UUID = UUID()) {
      self.activityID = activityID
      self.macID = macID
      self.taskID = taskID
      self.title = title
      self.macName = macName
      self.isHost = isHost
    }

    /// What a tap on the activity opens: its task's page.
    public var link: URL? {
      TaskLink.url(macID: macID, taskID: taskID)
    }
  }
#endif

/// The link a task's activity opens the app with: `shifting://task?mac=<id>&task=<id>`.
public enum TaskLink {
  public static func url(macID: UUID, taskID: String) -> URL? {
    var parts = URLComponents()
    parts.scheme = "shifting"
    parts.host = "task"
    parts.queryItems = [URLQueryItem(name: "mac", value: macID.uuidString), URLQueryItem(name: "task", value: taskID)]
    return parts.url
  }

  public static func task(in url: URL) -> (macID: UUID, taskID: String)? {
    guard let parts = URLComponents(url: url, resolvingAgainstBaseURL: false), parts.scheme == "shifting", parts.host == "task",
          let mac = parts.queryItems?.first(where: { $0.name == "mac" })?.value.flatMap(UUID.init(uuidString:)),
          let task = parts.queryItems?.first(where: { $0.name == "task" })?.value, !task.isEmpty else { return nil }
    return (mac, task)
  }
}

public extension SignaturePurpose {
  static let activityFollow = SignaturePurpose("activityFollow")
}

/// A Live Activity a phone started for one of a Mac's tasks, signed by the phone and sealed to that Mac: the Mac sends the activity's
/// state through their server until the task ends or this expires. The server sees only the activity ID.
public struct ActivityFollow: Codable, Equatable, Sendable {
  /// iOS keeps an activity at most 8 hours, and its last state on the lock screen 4 more.
  public static let maximumLifetime: Int64 = 12 * 3_600_000

  public let phoneID: UUID
  public let macID: UUID
  public let activityID: UUID
  public let taskID: String
  public let issuedAt: Int64
  public let expiresAt: Int64

  public init(phoneID: UUID, macID: UUID, activityID: UUID, taskID: String, issuedAt: Int64, expiresAt: Int64) {
    self.phoneID = phoneID
    self.macID = macID
    self.activityID = activityID
    self.taskID = taskID
    self.issuedAt = issuedAt
    self.expiresAt = expiresAt
  }

  public func signed(by phone: DeviceIdentity) throws -> SignedPayload {
    try phone.sign(payload: PairingCodec.encode(self), purpose: .activityFollow)
  }

  /// Only from this phone's key, for this Mac, before it expires.
  public static func open(_ signed: SignedPayload, phoneID: UUID, publicKey: Data, macID: UUID, now: Int64) throws -> ActivityFollow {
    let follow = try PairingCodec.decode(ActivityFollow.self, from: signed.verify(publicKey: publicKey, purpose: .activityFollow))
    guard follow.phoneID == phoneID, follow.macID == macID, follow.expiresAt > now, follow.expiresAt - follow.issuedAt <= maximumLifetime,
          !follow.taskID.isEmpty, follow.taskID.utf8.count <= 256,
          !follow.taskID.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains)
    else { throw PairingError.invalidData }
    return follow
  }
}

/// One Live Activity's new state, from the Mac to its server, which pushes it to the phone through Apple. Plain, so Apple can draw
/// it: the server sees an activity's phase, step count and start, never its task.
public struct ActivityUpdate: Codable, Equatable, Sendable {
  /// A phase change goes at high priority; a step count at low priority, which Apple spends no budget on.
  public enum Priority: String, Codable, Sendable {
    case high, low
  }

  public let phoneID: UUID
  public let activityID: UUID
  public let state: TaskActivityState
  public let priority: Priority

  public init(phoneID: UUID, activityID: UUID, state: TaskActivityState, priority: Priority) {
    self.phoneID = phoneID
    self.activityID = activityID
    self.state = state
    self.priority = priority
  }
}
