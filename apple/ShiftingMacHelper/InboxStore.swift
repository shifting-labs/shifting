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
import ShiftingSync
import Foundation

enum InboxStore {
  private static func location() throws -> URL {
    let folder = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                             appropriateFor: nil, create: true).appendingPathComponent("ShiftingCompanion", isDirectory: true)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
    return folder.appendingPathComponent("inbox.json")
  }

  static func load(scope: String, macID: UUID) throws -> RequestInbox {
    let file = try location()
    if let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 64 * 1024,
       let bytes = try? Data(contentsOf: file), let checkpoint = try? RequestInbox.decode(bytes, accountScope: scope, macID: macID)
    {
      return checkpoint
    }
    return try RequestInbox(accountScope: scope, macID: macID)
  }

  static func save(_ checkpoint: RequestInbox) throws {
    let file = try location()
    try checkpoint.encoded().write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
  }
}
