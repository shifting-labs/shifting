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

struct AssistantReferenceSelection: Hashable {
  let reference: ReadAssistantReference
  let macID: UUID
  let phoneID: UUID
  let grantID: UUID
  let accountScope: String
  let macPublicKey: Data
  let phonePublicKey: Data

  init(reference: ReadAssistantReference, grant: PairingGrant) {
    self.reference = reference
    macID = grant.macID
    phoneID = grant.phoneID
    grantID = grant.grantID
    accountScope = grant.accountScope
    macPublicKey = grant.macPublicKey
    phonePublicKey = grant.phonePublicKey
  }

  func matches(_ grant: PairingGrant?, now: Date = .now) -> Bool {
    guard let grant else { return false }
    return grant.status == .active && grant.expiresAt > Int64(now.timeIntervalSince1970 * 1000)
      && grant.macID == macID && grant.phoneID == phoneID && grant.grantID == grantID
      && grant.accountScope == accountScope && grant.macPublicKey == macPublicKey && grant.phonePublicKey == phonePublicKey
  }

  func matches(_ workspace: ReadWorkspace) -> Bool {
    workspace.watched && workspace.id == reference.workspaceID && workspace.hostingAccountID == reference.hostingAccountID
      && workspace.hostingRepositoryID == reference.hostingRepositoryID
  }

  func matches(catalog: ReadViewState, alreadyOpened: Bool) -> Bool {
    guard matches(catalog.sourceGrant), !catalog.isUnavailable, alreadyOpened || !catalog.isStale,
          case let .catalog(value) = catalog.data,
          let workspace = value.workspaces.first(where: { $0.id == reference.workspaceID }) else { return false }
    return matches(workspace)
  }
}
