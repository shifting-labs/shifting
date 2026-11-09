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

/// An Open button is still bound to its original request and current device grant before the UI can follow it.
struct ReadMessageNavigation: Decodable, Equatable, Sendable {
  let requestID: UUID
  let grantID: UUID
  let phoneID: UUID
  let macID: UUID
  let accountScope: String
  let target: ReadNavigationTarget

  func validate() throws {
    guard accountScope.utf8.count == 64, accountScope.utf8.allSatisfy({ (48 ... 57).contains($0) || (97 ... 102).contains($0) }) else {
      throw PairingError.invalidData
    }
    try target.validate()
  }
}

struct ReadNavigationTarget: Decodable, Equatable, Sendable {
  let kind: String
  let page: String?
  let workspaceID: String?
  let section: String?
  let taskID: String?
  let hostingAccountID: Int64?
  let hostingRepositoryID: Int64?
  let number: Int?

  fileprivate func validate() throws {
    if let workspaceID {
      try ReadBounds.id(workspaceID)
    }
    switch kind {
    case "page":
      guard let page, ["pullRequests", "recent", "settings", "circles", "macs"].contains(page), workspaceID == nil, section == nil,
            taskID == nil, hostingAccountID == nil, hostingRepositoryID == nil, number == nil else { throw PairingError.invalidData }
    case "workspace":
      guard workspaceID != nil, let section, ["tasks", "workItems", "pullRequests"].contains(section), page == nil,
            taskID == nil, hostingAccountID == nil, hostingRepositoryID == nil, number == nil else { throw PairingError.invalidData }
    case "task":
      guard workspaceID != nil, let taskID, UUID(uuidString: taskID) != nil, page == nil, section == nil,
            hostingAccountID == nil, hostingRepositoryID == nil, number == nil else { throw PairingError.invalidData }
    case "pullRequest":
      guard workspaceID != nil, let hostingAccountID, let hostingRepositoryID, let number, page == nil, section == nil, taskID == nil else {
        throw PairingError.invalidData
      }
      try ReadBounds.positive(hostingAccountID)
      try ReadBounds.positive(hostingRepositoryID)
      try ReadBounds.prNumber(number)
    default:
      throw PairingError.invalidData
    }
  }
}
