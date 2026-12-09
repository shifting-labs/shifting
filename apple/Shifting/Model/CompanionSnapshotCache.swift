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

/// Stores only verified signed snapshots; callers must revalidate pins and account scope before displaying a restored file.
struct CompanionSnapshotCache {
  static let byteLimit = 8 * 1024 * 1024
  static var defaultDirectory: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
      .appending(path: "CompanionSnapshots", directoryHint: .isDirectory)
  }

  let directory: URL?

  func load(documentID: UUID, scope: String) -> Data? {
    guard let file = file(documentID: documentID, scope: scope),
          let values = try? file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey]),
          values.isRegularFile == true, let size = values.fileSize, size <= 350 * 1024 else { return nil }
    return try? Data(contentsOf: file)
  }

  func save(_ data: Data, documentID: UUID, scope: String) {
    guard data.count <= 350 * 1024, let file = file(documentID: documentID, scope: scope) else { return }
    do {
      let folder = file.deletingLastPathComponent()
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
      var excluded = URLResourceValues()
      excluded.isExcludedFromBackup = true
      var protectedDirectory = folder
      try protectedDirectory.setResourceValues(excluded)
      let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])
      let entries = files.compactMap { url -> (URL, Int, Date)? in
        guard let value = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey]), let size = value.fileSize else { return nil }
        return (url, size, value.contentModificationDate ?? .distantPast)
      }.sorted { $0.2 < $1.2 }
      var bytes = entries.reduce(0) { $0 + $1.1 }
      var count = entries.count
      for entry in entries where bytes > Self.byteLimit || count > 32 {
        try FileManager.default.removeItem(at: entry.0)
        bytes -= entry.1
        count -= 1
      }
    } catch { /* A cache failure must not turn a verified cloud read into an execution or pairing failure. */ }
  }

  func remove(documentID: UUID, scope: String) {
    if let file = file(documentID: documentID, scope: scope) {
      try? FileManager.default.removeItem(at: file)
    }
  }

  func remove(scope: String, matching predicate: (Data) -> Bool) {
    guard let folder = directory?.appending(path: scope, directoryHint: .isDirectory),
          let files = try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey]) else { return }
    for file in files {
      guard let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 350 * 1024,
            let data = try? Data(contentsOf: file), predicate(data) else { continue }
      try? FileManager.default.removeItem(at: file)
    }
  }

  func retainOnly(scopes: Set<String>) {
    guard let directory, let folders = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return }
    for folder in folders where !scopes.contains(folder.lastPathComponent) {
      try? FileManager.default.removeItem(at: folder)
    }
  }

  func removeAll() {
    if let directory {
      try? FileManager.default.removeItem(at: directory)
    }
  }

  private func file(documentID: UUID, scope: String) -> URL? {
    guard scope.count == 64, scope.allSatisfy({ "0123456789abcdef".contains($0) }) else { return nil }
    return directory?.appending(path: scope, directoryHint: .isDirectory)
      .appending(path: documentID.uuidString.lowercased() + ".json")
  }
}
