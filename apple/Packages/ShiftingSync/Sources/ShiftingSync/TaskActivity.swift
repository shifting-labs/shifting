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

    public init(macID: UUID, taskID: String, title: String, macName: String) {
      self.macID = macID
      self.taskID = taskID
      self.title = title
      self.macName = macName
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
