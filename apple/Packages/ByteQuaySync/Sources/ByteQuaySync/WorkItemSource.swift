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

/// The exact source observed on the phone. The Mac owns prompt construction and source refresh.
public enum WorkItemSource: Codable, Equatable, Sendable {
  case local
  case issue(issueID: Int64, number: Int, updatedAt: Int64)
  case jira(connectionID: String, cloudID: String, issueID: String, updatedAt: Int64)

  private enum Field: String, CodingKey { case kind, issueID, number, updatedAt, connectionID, cloudID }
  private enum Kind: String, Codable { case local, issue, jira }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: Field.self)
    let kind = try v.decode(Kind.self, forKey: .kind)
    let expected: Set<String> = switch kind {
    case .local: ["kind"]
    case .issue: ["kind", "issueID", "number", "updatedAt"]
    case .jira: ["kind", "connectionID", "cloudID", "issueID", "updatedAt"]
    }
    let all = try decoder.container(keyedBy: SourceKey.self)
    guard Set(all.allKeys.map(\.stringValue)) == expected else { throw RequestError.invalidField("source") }
    switch kind {
    case .local: self = .local
    case .issue: self = try .issue(issueID: v.decode(Int64.self, forKey: .issueID), number: v.decode(Int.self, forKey: .number), updatedAt: v.decode(Int64.self, forKey: .updatedAt))
    case .jira: self = try .jira(connectionID: v.decode(String.self, forKey: .connectionID), cloudID: v.decode(String.self, forKey: .cloudID), issueID: v.decode(String.self, forKey: .issueID), updatedAt: v.decode(Int64.self, forKey: .updatedAt))
    }
    try validate()
  }

  public func encode(to encoder: any Encoder) throws {
    try validate()
    var v = encoder.container(keyedBy: Field.self)
    switch self {
    case .local: try v.encode(Kind.local, forKey: .kind)
    case let .issue(issueID, number, updatedAt):
      try v.encode(Kind.issue, forKey: .kind)
      try v.encode(issueID, forKey: .issueID)
      try v.encode(number, forKey: .number)
      try v.encode(updatedAt, forKey: .updatedAt)
    case let .jira(connectionID, cloudID, issueID, updatedAt):
      try v.encode(Kind.jira, forKey: .kind)
      try v.encode(connectionID, forKey: .connectionID)
      try v.encode(cloudID, forKey: .cloudID)
      try v.encode(issueID, forKey: .issueID)
      try v.encode(updatedAt, forKey: .updatedAt)
    }
  }

  public func validate() throws {
    switch self {
    case .local: break
    case let .issue(issueID, number, updatedAt):
      guard issueID > 0, (1 ... 2_147_483_647).contains(number) else { throw RequestError.invalidField("source") }
      try Self.time(updatedAt)
    case let .jira(connectionID, cloudID, issueID, updatedAt):
      for id in [connectionID, cloudID, issueID] {
        guard !id.isEmpty, id.utf8.count <= 256,
              !id.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains)
        else { throw RequestError.invalidField("source") }
      }
      try Self.time(updatedAt)
    }
  }

  private static func time(_ value: Int64) throws {
    guard (0 ... 253_402_300_799_999).contains(value) else { throw RequestError.invalidField("source") }
  }
}

private struct SourceKey: CodingKey {
  let stringValue: String
  init?(stringValue: String) {
    self.stringValue = stringValue
  }

  var intValue: Int? {
    nil
  }

  init?(intValue _: Int) {
    nil
  }
}
