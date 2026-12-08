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

public extension SignaturePurpose {
  static let macAlert = SignaturePurpose("macAlert")
}

/// A Mac's alert for one phone, sealed to it and pushed through Apple by a Remote server: what its notification shows, signed by the
/// Mac so neither the server nor Apple can make one up.
public struct MacAlert: Codable, Equatable, Sendable {
  public let macID: UUID
  public let phoneID: UUID
  /// As `PhoneAlerts` names it: a decision's id, or `result-…` or `stopped-…`.
  public let alertID: String
  public let kind: PhoneAlerts.Kind
  /// Approval, Question, Delivered or Stopped.
  public let label: String
  public let macName: String
  /// The card's verdict and the rest the long-press shows; nil when the Mac's status has no card for it, as for a stop.
  public let content: AlertContent?
  public let expiresAt: Int64

  public init(macID: UUID, phoneID: UUID, alertID: String, kind: PhoneAlerts.Kind, label: String, macName: String, content: AlertContent?, expiresAt: Int64) {
    self.macID = macID
    self.phoneID = phoneID
    self.alertID = alertID
    self.kind = kind
    self.label = label
    self.macName = macName
    self.content = content
    self.expiresAt = expiresAt
  }

  public func signed(by mac: DeviceIdentity) throws -> SignedPayload {
    try mac.sign(payload: PairingCodec.encode(self), purpose: .macAlert)
  }

  /// Only from this Mac's key, for this phone, before it expires.
  public static func open(_ signed: SignedPayload, mac: AlertKeys.Mac, phoneID: UUID, now: Int64) throws -> MacAlert {
    let alert = try PairingCodec.decode(MacAlert.self, from: signed.verify(publicKey: mac.publicKey, purpose: .macAlert))
    guard alert.macID == mac.id, alert.phoneID == phoneID, alert.expiresAt > now else { throw PairingError.invalidData }
    return alert
  }
}

public extension SignaturePurpose {
  static let alertKinds = SignaturePurpose("alertKinds")
}

/// The alert kinds a phone wants, as Settings › Notifications says, signed by the phone: its Macs push only those through their
/// server. iCloud filters the same kinds by the phone's own subscription.
public struct AlertKinds: Codable, Equatable, Sendable {
  public let phoneID: UUID
  public let kinds: [PhoneAlerts.Kind]
  public let issuedAt: Int64

  public init(phoneID: UUID, kinds: Set<PhoneAlerts.Kind>, issuedAt: Int64) {
    self.phoneID = phoneID
    self.kinds = kinds.sorted { $0.rawValue < $1.rawValue }
    self.issuedAt = issuedAt
  }

  public func signed(by phone: DeviceIdentity) throws -> SignedPayload {
    try phone.sign(payload: PairingCodec.encode(self), purpose: .alertKinds)
  }

  /// Only from this phone's key.
  public static func open(_ signed: SignedPayload, phoneID: UUID, publicKey: Data) throws -> AlertKinds {
    let kinds = try PairingCodec.decode(AlertKinds.self, from: signed.verify(publicKey: publicKey, purpose: .alertKinds))
    guard kinds.phoneID == phoneID else { throw PairingError.invalidData }
    return kinds
  }
}
