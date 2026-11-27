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
import ShiftingSync

/// One displayed code, with fresh single-use PAKE contexts and one fixed expiry.
final class HelperPairingSession {
  static let maximumAttempts = 5
  let invitation: PairingInvitation
  let code: String
  private let mac: DeviceIdentity
  private var host: PairingCodeHost?
  private var responsePhone: DevicePublicIdentity?
  private(set) var attempts = 1
  private(set) var offer: CloudDocument?
  private(set) var pendingResponse: CloudDocument?
  private(set) var acceptedPhone: DevicePublicIdentity?

  var awaitingOfferID: UUID? {
    pendingResponse == nil ? host?.offerID : nil
  }

  var exhausted: Bool {
    host == nil && pendingResponse == nil && acceptedPhone == nil
  }

  init(invitation: PairingInvitation, mac: DeviceIdentity, now: Int64) throws {
    self.invitation = invitation
    self.mac = mac
    code = String(format: "%06u", UInt32.random(in: 0 ..< 1_000_000))
    try createHost(now: now)
  }

  func receive(_ document: CloudDocument, now: Int64) throws {
    try requireCurrent(now)
    guard pendingResponse == nil, let host else { return }
    // Retire this context before inspecting a peer. Malformed records cannot reset the attempt limit.
    self.host = nil
    do {
      guard document.kind == .pairingExchange, document.macID == invitation.macID,
            document.key == CloudDocument.key(.pairingExchange, id: host.offerID), document.expiresAt == expiry
      else { throw PairingError.invalidData }
      let response = try host.respond(to: SignedPayload.decode(document.payload), now: now)
      let value = try PairingCodeResponse.decode(response.payload)
      responsePhone = value.status == .accepted ? host.acceptedPhone : nil
      guard value.status != .accepted || responsePhone != nil else { throw PairingError.invalidData }
      pendingResponse = try CloudDocument(key: CloudDocument.key(.pairingResponse, id: host.offerID), kind: .pairingResponse,
                                          macID: invitation.macID, expiresAt: expiry, payload: response.encoded())
    } catch {
      try advance(now: now)
      return
    }
    if responsePhone == nil {
      // The replacement offer must be visible before the phone receives a rejection and retries.
      try advance(now: now)
    }
  }

  /// Called only after the exact response has been confirmed in CloudKit.
  func responsePublished(now: Int64) throws {
    try requireCurrent(now)
    guard pendingResponse != nil else { return }
    pendingResponse = nil
    if let responsePhone {
      acceptedPhone = responsePhone
      self.responsePhone = nil
      offer = nil
    }
  }

  func verify(_ claim: PairingClaim, now: Int64) throws -> PairingClaimPayload {
    try requireCurrent(now)
    guard let acceptedPhone else { throw PairingError.invalidInvitationProof }
    let value = try claim.verify(invitation: invitation, now: now)
    guard value.phoneID == acceptedPhone.id, value.phonePublicKey == acceptedPhone.publicKey else { throw PairingError.wrongDevice }
    return value
  }

  private var expiry: Date {
    Date(timeIntervalSince1970: Double(invitation.expiresAt) / 1000)
  }

  private func requireCurrent(_ now: Int64) throws {
    guard now >= invitation.issuedAt, now < invitation.expiresAt else { throw PairingError.expired }
  }

  private func advance(now: Int64) throws {
    host = nil
    offer = nil
    responsePhone = nil
    guard attempts < Self.maximumAttempts else { return }
    attempts += 1
    try createHost(now: now)
  }

  private func createHost(now: Int64) throws {
    try requireCurrent(now)
    let created = try PairingCodeHost(invitation: invitation, mac: mac, code: code, now: now)
    offer = try CloudDocument(key: CloudDocument.key(.pairingOffer, id: invitation.macID), kind: .pairingOffer,
                              macID: invitation.macID, expiresAt: expiry, payload: created.offer.encoded())
    host = created
  }
}
