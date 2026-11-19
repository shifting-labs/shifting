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

struct PairingMac: Identifiable, Sendable {
  let signed: SignedPayload
  let offer: PairingCodeOffer
  var id: UUID {
    offer.macID
  }

  var name: String {
    offer.macName
  }

  var expiresAt: Date {
    Date(milliseconds: offer.expiresAt)
  }
}

struct PairingDiscovery: Sendable {
  var macs: [UUID: PairingMac] = [:]
  var cursor: Data?

  /// Reads the change list to its end, since a new code is the latest change and a long history lies before it. Later calls go on
  /// from the cursor and read only what changed since.
  mutating func refresh(via cloud: any CompanionCloud, accountScope: String) async throws {
    macs = macs.filter { $0.value.expiresAt > .now }
    while true {
      try Task.checkCancellation()
      guard let page = try await cloud.documentChanges(since: cursor, limit: 100, accountScope: accountScope) else {
        // An expired cursor reads the list again from its start.
        guard cursor != nil else { throw CloudKitConnectionError.invalidCloudData }
        cursor = nil
        macs = [:]
        continue
      }
      guard !page.moreComing || page.cursor != cursor else { throw CloudKitConnectionError.invalidCloudData }
      for key in page.deletedKeys {
        macs = macs.filter { CloudDocument.key(.pairingOffer, id: $0.key) != key }
      }
      for hint in page.documents where hint.kind == .pairingOffer {
        guard hint.key == CloudDocument.key(.pairingOffer, id: hint.macID), hint.expiresAt > .now else {
          macs.removeValue(forKey: hint.macID)
          continue
        }
        guard macs[hint.macID] != nil || macs.count < 32 else { continue }
        if let mac = try await PhonePairing.mac(id: hint.macID, via: cloud, accountScope: accountScope) {
          macs[mac.id] = mac
        } else {
          macs.removeValue(forKey: hint.macID)
        }
      }
      cursor = page.cursor
      if !page.moreComing {
        return
      }
    }
  }
}

enum PhonePairing {
  static func mac(id: UUID, via cloud: any CompanionCloud, accountScope: String) async throws -> PairingMac? {
    let key = CloudDocument.key(.pairingOffer, id: id)
    guard let document = try await cloud.document(for: key, accountScope: accountScope), document.expiresAt > .now else { return nil }
    guard document.key == key, document.kind == .pairingOffer, document.macID == id else { throw PairingError.invalidData }
    let signed = try SignedPayload.decode(document.payload)
    let offer = try signed.verifiedPairingCodeOffer(accountScope: accountScope, now: now)
    guard offer.macID == id, document.expiresAt == Date(milliseconds: offer.expiresAt) else { throw PairingError.invalidData }
    return PairingMac(signed: signed, offer: offer)
  }

  static func invitation(code: String, macID: UUID, phone: DeviceIdentity, phoneName: String,
                         via cloud: any CompanionCloud, accountScope: String) async throws -> PairingInvitation
  {
    guard code.utf8.count == 6, code.utf8.allSatisfy({ (48 ... 57).contains($0) }) else { throw PairingError.invalidData }
    guard let mac = try await mac(id: macID, via: cloud, accountScope: accountScope) else { throw PairingError.expired }
    let attempt = try PairingCodeAttempt.prepare(code: code, offer: mac.signed, phone: phone,
                                                 phoneName: phoneName, accountScope: accountScope, now: now)
    let exchange = try CloudDocument(key: CloudDocument.key(.pairingExchange, id: mac.offer.offerID), kind: .pairingExchange,
                                     macID: macID, expiresAt: mac.expiresAt, payload: attempt.exchange.encoded())
    try await cloud.putDocument(exchange, accountScope: accountScope)
    let key = CloudDocument.key(.pairingResponse, id: mac.offer.offerID)
    while Date.now < mac.expiresAt {
      try Task.checkCancellation()
      if let response = try await cloud.document(for: key, accountScope: accountScope) {
        guard response.key == key, response.kind == .pairingResponse, response.macID == macID,
              response.expiresAt == mac.expiresAt else { throw PairingError.invalidData }
        return try attempt.open(response: SignedPayload.decode(response.payload), now: now)
      }
      try await Task.sleep(for: .seconds(2))
    }
    throw PairingError.expired
  }

  private static var now: Int64 {
    Int64(Date.now.timeIntervalSince1970 * 1000)
  }
}
