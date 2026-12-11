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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation
@testable import ShiftingSync
import Testing

private func folder() -> URL {
  FileManager.default.temporaryDirectory.appendingPathComponent("identity-\(UUID().uuidString)")
}

@Test func aFileStoreKeepsOneIdentityInFilesOnlyItsUserReads() async throws {
  let place = folder()
  defer { try? FileManager.default.removeItem(at: place) }
  let made = try await DeviceIdentityFileStore(role: .mac, folder: place).loadOrCreate()
  // Another start reads the same identity back.
  let again = try await DeviceIdentityFileStore(role: .mac, folder: place).loadOrCreate()
  #expect(try again.publicIdentity == made.publicIdentity)
  let attributes = try FileManager.default.attributesOfItem(atPath: place.appendingPathComponent("identity-mac.json").path)
  #expect((attributes[.posixPermissions] as? NSNumber)?.intValue == 0o600)
  let folderAttributes = try FileManager.default.attributesOfItem(atPath: place.path)
  #expect((folderAttributes[.posixPermissions] as? NSNumber)?.intValue == 0o700)

  // A file that doesn't read is an error, never a new identity.
  try Data("{}".utf8).write(to: place.appendingPathComponent("identity-mac.json"))
  await #expect(throws: (any Error).self) { try await DeviceIdentityFileStore(role: .mac, folder: place).loadOrCreate() }
}

@Test func aFileStoresSealingKeysTurnWeeklyKeepingTheOneBefore() async throws {
  let place = folder()
  defer { try? FileManager.default.removeItem(at: place) }
  let store = DeviceIdentityFileStore(role: .mac, folder: place)
  let start = Date(timeIntervalSince1970: 1_800_000_000)
  #expect(try await store.currentSealingKeys().isEmpty)
  let first = try await store.sealingKeys(now: start)
  #expect(first.count == 1)
  // Within the week the same key; after it a new one, with the old one kept.
  #expect(try await store.sealingKeys(now: start.addingTimeInterval(86400)).map(\.key.publicKey.rawRepresentation) == first.map(\.key.publicKey.rawRepresentation))
  let turned = try await DeviceIdentityFileStore(role: .mac, folder: place).sealingKeys(now: start.addingTimeInterval(SealingKeyPair.rotation))
  #expect(turned.count == 2 && turned[1].key.publicKey.rawRepresentation == first[0].key.publicKey.rawRepresentation)
  #expect(try await store.currentSealingKeys().count == 2)
}

@Test func aSealedFileStoreReadsBackOnlyWithItsKey() async throws {
  let place = folder()
  defer { try? FileManager.default.removeItem(at: place) }
  let key = SymmetricKey(size: .bits256)
  let made = try await DeviceIdentityFileStore(role: .mac, folder: place, sealedWith: key).loadOrCreate()
  let keys = try await DeviceIdentityFileStore(role: .mac, folder: place, sealedWith: key).sealingKeys()
  let again = DeviceIdentityFileStore(role: .mac, folder: place, sealedWith: key)
  #expect(try await again.loadOrCreate().publicIdentity == made.publicIdentity)
  #expect(try await again.currentSealingKeys().map(\.key.publicKey.rawRepresentation) == keys.map(\.key.publicKey.rawRepresentation))
  // On disk they don't read as what they keep.
  for name in ["identity-mac.json", "sealing-keys-mac.json"] {
    #expect((try? JSONSerialization.jsonObject(with: Data(contentsOf: place.appendingPathComponent(name)))) == nil)
  }
  // Another key, or none, reads nothing: an error, never a new identity.
  await #expect(throws: (any Error).self) { try await DeviceIdentityFileStore(role: .mac, folder: place, sealedWith: SymmetricKey(size: .bits256)).loadOrCreate() }
  await #expect(throws: (any Error).self) { try await DeviceIdentityFileStore(role: .mac, folder: place).loadOrCreate() }
  await #expect(throws: (any Error).self) {
    try await DeviceIdentityFileStore(role: .mac, folder: place, sealedWith: SymmetricKey(size: .bits256)).currentSealingKeys()
  }
}
