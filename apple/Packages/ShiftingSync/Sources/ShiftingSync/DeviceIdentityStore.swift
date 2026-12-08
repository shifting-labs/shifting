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
import CryptoKit
import Foundation
import Security

public enum DeviceRole: String, Sendable {
  case phone, mac
}

public actor DeviceIdentityStore {
  private let role: DeviceRole
  private var cached: DeviceIdentity?

  public init(role: DeviceRole) {
    self.role = role
  }

  public func loadOrCreate() throws -> DeviceIdentity {
    if let cached {
      return cached
    }
    if let identity = try existingIdentity() {
      try retainPublicIdentity(identity)
      cached = identity
      return identity
    }
    let identity = DeviceIdentity()
    var addition = keychainQuery
    addition[kSecValueData as String] = try identity.storedData()
    addition[kSecAttrAccessible as String] = role == .mac
      ? kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly : kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    switch SecItemAdd(addition as CFDictionary, nil) {
    case errSecSuccess:
      try retainPublicIdentity(identity)
      cached = identity
      return identity
    case errSecDuplicateItem:
      // Another process may have won creation; do not rotate an already paired identity.
      guard let existing = try existingIdentity() else { throw PairingError.keychainUnavailable }
      try retainPublicIdentity(existing)
      cached = existing
      return existing
    default: throw PairingError.keychainUnavailable
    }
  }

  /// Background reads can identify this phone without loading or creating its signing key.
  public func loadPublicIdentity() throws -> DevicePublicIdentity? {
    var query = publicIdentityQuery
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    var value: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &value)
    if status == errSecItemNotFound {
      return nil
    }
    guard status == errSecSuccess, let data = value as? Data else { throw PairingError.keychainUnavailable }
    let stored = try PairingCodec.decode(StoredPublicIdentity.self, from: data, maximumBytes: 1024)
    return try DevicePublicIdentity(id: stored.id, publicKey: stored.publicKey)
  }

  private func retainPublicIdentity(_ identity: DeviceIdentity) throws {
    guard role == .phone else { return }
    let phone = try identity.publicIdentity
    let data = try PairingCodec.encode(StoredPublicIdentity(id: phone.id, publicKey: phone.publicKey))
    var query = publicIdentityQuery
    query[kSecReturnData as String] = true
    var value: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &value)
    if status == errSecSuccess {
      if value as? Data == data {
        return
      }
      guard SecItemUpdate(publicIdentityQuery as CFDictionary, [kSecValueData as String: data] as CFDictionary) == errSecSuccess else {
        throw PairingError.keychainUnavailable
      }
    } else if status == errSecItemNotFound {
      var addition = publicIdentityQuery
      addition[kSecValueData as String] = data
      addition[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
      let added = SecItemAdd(addition as CFDictionary, nil)
      guard added == errSecSuccess || added == errSecDuplicateItem else { throw PairingError.keychainUnavailable }
    } else {
      throw PairingError.keychainUnavailable
    }
  }

  private struct StoredPublicIdentity: Codable {
    let id: UUID
    let publicKey: Data
  }

  /// This device's P-256 key-agreement keys for sealed envelopes, newest first: a new one each week, and the one before kept a week
  /// longer, so envelopes still on their way open. Readable after first unlock; a phone's are in its app group, so its notification
  /// service opens pushed alerts with them.
  public func sealingKeys(now: Date = .now) throws -> [SealingKeyPair] {
    let (keys, status) = try storedSealingKeys()
    guard keys.first.map({ now.timeIntervalSince($0.createdAt) >= SealingKeyPair.rotation }) ?? true else { return keys }
    let rotated = [SealingKeyPair(key: P256.KeyAgreement.PrivateKey(), createdAt: now)] + keys.prefix(1)
    let data = try PairingCodec.encode(rotated.map { StoredSealingKey(createdAt: Int64($0.createdAt.timeIntervalSince1970 * 1000), privateKey: $0.key.rawRepresentation) })
    if status == errSecSuccess {
      guard SecItemUpdate(sealingQuery as CFDictionary, [kSecValueData as String: data] as CFDictionary) == errSecSuccess else {
        throw PairingError.keychainUnavailable
      }
    } else {
      var addition = sealingQuery
      addition[kSecValueData as String] = data
      addition[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
      guard SecItemAdd(addition as CFDictionary, nil) == errSecSuccess else { throw PairingError.keychainUnavailable }
    }
    return rotated
  }

  /// The sealing keys as they are, never a new one: only the app makes keys, and tells its server.
  public func currentSealingKeys() throws -> [SealingKeyPair] {
    try storedSealingKeys().keys
  }

  private func storedSealingKeys() throws -> (keys: [SealingKeyPair], status: OSStatus) {
    var query = sealingQuery
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    var value: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &value)
    guard status == errSecSuccess, let data = value as? Data else {
      guard status == errSecItemNotFound else { throw PairingError.keychainUnavailable }
      return ([], status)
    }
    do {
      return try (PairingCodec.decode([StoredSealingKey].self, from: data, maximumBytes: 1024).map {
        try SealingKeyPair(key: P256.KeyAgreement.PrivateKey(rawRepresentation: $0.privateKey), createdAt: Date(timeIntervalSince1970: Double($0.createdAt) / 1000))
      }, status)
    } catch { throw PairingError.keychainUnavailable }
  }

  private struct StoredSealingKey: Codable {
    let createdAt: Int64
    let privateKey: Data
  }

  private var sealingQuery: [String: Any] {
    var query = keychainQuery
    query[kSecAttrService as String] = "io.github.shifting-labs.shifting.companion.sealing-keys.v1"
    if role == .phone {
      query[kSecAttrAccessGroup as String] = AlertKeys.appGroup
    }
    return query
  }

  private var publicIdentityQuery: [String: Any] {
    var query = keychainQuery
    query[kSecAttrService as String] = "io.github.shifting-labs.shifting.companion.public-identity.v1"
    return query
  }

  private func existingIdentity() throws -> DeviceIdentity? {
    var value: CFTypeRef?
    var query = keychainQuery
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    let status = SecItemCopyMatching(query as CFDictionary, &value)
    if status == errSecSuccess, let data = value as? Data {
      do {
        return try DeviceIdentity.restore(data)
      } catch { throw PairingError.keychainUnavailable }
    }
    guard status == errSecItemNotFound else { throw PairingError.keychainUnavailable }
    return nil
  }

  private var keychainQuery: [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: "io.github.shifting-labs.shifting.companion.identity.v1",
      kSecAttrAccount as String: role.rawValue,
      kSecAttrSynchronizable as String: false,
      kSecUseDataProtectionKeychain as String: true,
    ]
  }
}

/// One of this device's sealing keys and when it was made; others seal envelopes to its public key.
public struct SealingKeyPair: Sendable {
  /// A new key each week.
  public static let rotation: TimeInterval = 7 * 86400
  public let key: P256.KeyAgreement.PrivateKey
  public let createdAt: Date

  public init(key: P256.KeyAgreement.PrivateKey, createdAt: Date) {
    self.key = key
    self.createdAt = createdAt
  }
}
