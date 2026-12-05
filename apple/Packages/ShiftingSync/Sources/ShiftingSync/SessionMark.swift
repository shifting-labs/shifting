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

/// A phone's word that its app is open, kept in each paired Mac's inbox while it is, renewed every 2 minutes and removed when the app
/// leaves. Like presence it is unsigned and never authority: it only has the Mac look more often and save fresh status, and says
/// how many Macs share the account's iCloud requests with the phone.
public struct SessionMark: Codable, Equatable, Sendable {
  public static let renewal: TimeInterval = 120
  static let maximumMacs = 16

  public let version: Int
  public let phoneID: UUID
  /// The Macs the phone is paired with.
  public let macCount: Int
  public let expiresAt: Int64

  public static func document(phoneID: UUID, macID: UUID, macCount: Int, now: Date = .now) throws -> CloudDocument {
    let expiresAt = Int64((now.timeIntervalSince1970 + CloudDocument.Kind.sessionMark.lifetime) * 1000)
    let mark = Self(version: 1, phoneID: phoneID, macCount: min(max(macCount, 1), maximumMacs), expiresAt: expiresAt)
    return try CloudDocument(key: CloudDocument.key(.sessionMark, id: phoneID), kind: .sessionMark, macID: macID,
                             expiresAt: Date(timeIntervalSince1970: Double(expiresAt) / 1000), payload: JSONEncoder().encode(mark))
  }

  /// The phone a mark's key names, or nil for any other key.
  public static func phoneID(key: String) -> UUID? {
    guard CloudDocument.Kind.of(key: key) == .sessionMark else { return nil }
    return UUID(uuidString: String(key.dropFirst(CloudDocument.Kind.sessionMark.prefix.count)))
  }

  /// A live mark, or a thrown error for one that is malformed, expired or claims to last too long.
  public static func read(_ document: CloudDocument, now: Date = .now) throws -> Self {
    guard document.kind == .sessionMark else { throw PairingError.invalidData }
    let mark = try JSONDecoder().decode(Self.self, from: document.payload)
    let expiresAt = Date(timeIntervalSince1970: Double(mark.expiresAt) / 1000)
    guard mark.version == 1, document.key == CloudDocument.key(.sessionMark, id: mark.phoneID), (1 ... maximumMacs).contains(mark.macCount),
          document.expiresAt == expiresAt, expiresAt <= now.addingTimeInterval(CloudDocument.Kind.sessionMark.lifetime + 30)
    else { throw PairingError.invalidData }
    guard expiresAt > now else { throw PairingError.expired }
    return mark
  }
}
