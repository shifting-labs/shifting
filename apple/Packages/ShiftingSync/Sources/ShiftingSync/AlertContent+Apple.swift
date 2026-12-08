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
// swiftformat:options --ifdef no-indent
#if canImport(CloudKit)
import CloudKit
import Foundation

/// The keys live in the app group, which the notification extensions read too.
public extension AlertKeys {
  static var file: URL? {
    FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)?.appending(path: "alert-keys.json")
  }

  func save() throws {
    guard let file = Self.file else { return }
    try JSONEncoder().encode(self).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
  }

  /// Nil before the phone's first unlock, or with nothing paired.
  static func load() -> AlertKeys? {
    guard let file, let data = try? Data(contentsOf: file) else { return nil }
    return try? JSONDecoder().decode(AlertKeys.self, from: data)
  }

  static func remove() {
    if let file {
      try? FileManager.default.removeItem(at: file)
    }
  }
}

public extension CloudKitConnection {
  /// A Mac's current signed status, checked against the Mac's key: what an alert's content and the clearing of handled alerts read.
  func macStatus(macID: UUID, keys: AlertKeys, now: Int64) async -> MacSnapshot? {
    guard let mac = keys.macs.first(where: { $0.id == macID }), let identity = try? DevicePublicIdentity(id: mac.id, publicKey: mac.publicKey),
          let document = try? await document(for: CloudDocument.key(.macSnapshot, id: macID), macID: macID, accountScope: keys.accountScope)
    else { return nil }
    return try? SignedPayload.decode(document.payload).verifiedSnapshot(mac: identity, accountScope: keys.accountScope, now: now)
  }
}
#endif
