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

/// This device's signing identity and sealing keys in files, for a device with no Keychain, such as a Linux host: one folder that
/// only its user can read. The same identity, keys and weekly rotation as the Keychain's `DeviceIdentityStore`.
public actor DeviceIdentityFileStore {
  private let role: DeviceRole
  private let folder: URL
  /// When set, each file is sealed with it: a client's are, with a key its system's key store keeps.
  private let seal: SymmetricKey?
  private var cached: DeviceIdentity?

  public init(role: DeviceRole, folder: URL, sealedWith seal: SymmetricKey? = nil) {
    self.role = role
    self.folder = folder
    self.seal = seal
  }

  /// Made once and kept: a file that exists but doesn't read is an error, never a reason to make a new identity.
  public func loadOrCreate() throws -> DeviceIdentity {
    if let cached {
      return cached
    }
    let identity = try read("identity-\(role.rawValue).json").map(DeviceIdentity.restore) ?? {
      let made = DeviceIdentity()
      try write(made.storedData(), to: "identity-\(role.rawValue).json")
      return made
    }()
    cached = identity
    return identity
  }

  public func sealingKeys(now: Date = .now) throws -> [SealingKeyPair] {
    let keys = try currentSealingKeys()
    guard let rotated = SealingKeyPair.rotated(keys, now: now) else { return keys }
    try write(SealingKeyPair.encode(rotated), to: "sealing-keys-\(role.rawValue).json")
    return rotated
  }

  /// The sealing keys as they are, never a new one.
  public func currentSealingKeys() throws -> [SealingKeyPair] {
    try read("sealing-keys-\(role.rawValue).json").map(SealingKeyPair.decode) ?? []
  }

  private func read(_ name: String) throws -> Data? {
    let file = folder.appendingPathComponent(name)
    guard FileManager.default.fileExists(atPath: file.path) else { return nil }
    do {
      let stored = try Data(contentsOf: file)
      return try seal.map { try AES.GCM.open(AES.GCM.SealedBox(combined: stored), using: $0) } ?? stored
    } catch { throw PairingError.keychainUnavailable }
  }

  private func write(_ data: Data, to name: String) throws {
    do {
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
      let file = folder.appendingPathComponent(name)
      let stored = try seal.map { key in
        guard let sealed = try AES.GCM.seal(data, using: key).combined else { throw PairingError.keychainUnavailable }
        return sealed
      } ?? data
      try stored.write(to: file, options: .atomic)
      try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
    } catch { throw PairingError.keychainUnavailable }
  }
}
