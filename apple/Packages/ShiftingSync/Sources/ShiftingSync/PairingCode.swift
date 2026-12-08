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
// The C module is internal to exact-pinned Swift Crypto; review this import when upgrading it.
import CCryptoBoringSSL
import Foundation
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif

/// One Mac offer accepts one password guess. The helper bounds the entire invitation to five offers.
public final class PairingCodeHost {
  public let offer: SignedPayload
  public let offerID: UUID
  public private(set) var acceptedPhone: DevicePublicIdentity?
  private let invitation: PairingInvitation
  private let mac: DeviceIdentity
  private let value: PairingCodeOffer
  private var spake: PairingSpake?
  private var completed: (exchange: SignedPayload, response: SignedPayload)?

  public init(invitation: PairingInvitation, mac: DeviceIdentity, code: String, now: Int64) throws {
    try checkPairingCode(code)
    try PairingValidation.current(issuedAt: invitation.issuedAt, expiresAt: invitation.expiresAt, now: now)
    let identity = try mac.publicIdentity
    guard identity.id == invitation.macID, identity.publicKey == invitation.macPublicKey else { throw PairingError.wrongDevice }
    offerID = UUID()
    let binding = PairingCodeBinding(version: 1, invitationID: invitation.invitationID, offerID: offerID,
                                     macID: invitation.macID, accountScope: invitation.accountScope,
                                     macName: invitation.macName, macPublicKey: invitation.macPublicKey,
                                     issuedAt: now, expiresAt: invitation.expiresAt)
    let spake = try PairingSpake(role: spake2_role_alice, mine: binding.name("mac"), theirs: binding.name("phone"))
    value = try PairingCodeOffer(version: 1, invitationID: invitation.invitationID, offerID: offerID,
                                 macID: invitation.macID, accountScope: invitation.accountScope, macName: invitation.macName,
                                 macPublicKey: invitation.macPublicKey, message: spake.message(code: code),
                                 issuedAt: now, expiresAt: invitation.expiresAt)
    offer = try mac.sign(payload: value.encoded(), purpose: .pairingOffer)
    self.invitation = invitation
    self.mac = mac
    self.spake = spake
  }

  public func respond(to signed: SignedPayload, now: Int64) throws -> SignedPayload {
    try value.check(accountScope: invitation.accountScope, now: now)
    if let completed {
      guard completed.exchange == signed else { throw PairingError.invalidInvitationProof }
      return completed.response
    }
    let exchange = try PairingCodeExchange.decode(signed.payload)
    try exchange.check(offer: value, now: now)
    try signed.verify(publicKey: exchange.phonePublicKey, purpose: .pairingExchange)
    guard let spake else { throw PairingError.invalidInvitationProof }
    self.spake = nil
    let transcript = try exchange.transcript(offer: value)
    let keys = try PairingCodeKeys(secret: spake.secret(peer: exchange.message), transcript: transcript)
    let accepted = HMAC<SHA256>.isValidAuthenticationCode(exchange.clientConfirmation,
                                                          authenticating: transcript, using: keys.confirmation)
    let encrypted: Data?
    if accepted {
      encrypted = try AES.GCM.seal(PairingCodec.encode(invitation), using: keys.encryption, authenticating: transcript).combined
      acceptedPhone = try DevicePublicIdentity(id: exchange.phoneID, publicKey: exchange.phonePublicKey)
    } else {
      encrypted = nil
    }
    let response = PairingCodeResponse(version: 1, offerID: offerID, macID: value.macID,
                                       accountScope: value.accountScope, exchangeID: exchange.exchangeID,
                                       phoneID: exchange.phoneID, status: accepted ? .accepted : .rejected,
                                       encryptedInvitation: encrypted, issuedAt: now, expiresAt: value.expiresAt)
    let result = try mac.sign(payload: response.encoded(), purpose: .pairingResponse)
    completed = (signed, result)
    return result
  }
}

public struct PairingCodeAttempt: Sendable {
  public let exchange: SignedPayload
  public let offer: PairingCodeOffer
  private let value: PairingCodeExchange
  private let keys: PairingCodeKeys
  private let transcript: Data

  public static func prepare(code: String, offer signed: SignedPayload, phone: DeviceIdentity, phoneName: String,
                             accountScope: String, now: Int64) throws -> Self
  {
    try checkPairingCode(code)
    let offer = try signed.verifiedPairingCodeOffer(accountScope: accountScope, now: now)
    let identity = try phone.publicIdentity
    let spake = try PairingSpake(role: spake2_role_bob, mine: offer.binding.name("phone"), theirs: offer.binding.name("mac"))
    let message = try spake.message(code: code)
    let initial = PairingCodeExchange(version: 1, offerID: offer.offerID, macID: offer.macID,
                                      accountScope: accountScope, exchangeID: UUID(), phoneID: identity.id,
                                      phoneName: phoneName, phonePublicKey: identity.publicKey, message: message,
                                      clientConfirmation: Data(repeating: 0, count: 32), issuedAt: now, expiresAt: offer.expiresAt)
    try initial.check(offer: offer, now: now)
    let transcript = try initial.transcript(offer: offer)
    let keys = try PairingCodeKeys(secret: spake.secret(peer: offer.message), transcript: transcript)
    let confirmation = Data(HMAC<SHA256>.authenticationCode(for: transcript, using: keys.confirmation))
    let value = PairingCodeExchange(version: initial.version, offerID: initial.offerID, macID: initial.macID,
                                    accountScope: initial.accountScope, exchangeID: initial.exchangeID,
                                    phoneID: initial.phoneID, phoneName: initial.phoneName, phonePublicKey: initial.phonePublicKey,
                                    message: initial.message, clientConfirmation: confirmation,
                                    issuedAt: initial.issuedAt, expiresAt: initial.expiresAt)
    return try Self(exchange: phone.sign(payload: value.encoded(), purpose: .pairingExchange),
                    offer: offer, value: value, keys: keys, transcript: transcript)
  }

  public func open(response signed: SignedPayload, now: Int64) throws -> PairingInvitation {
    try offer.check(accountScope: value.accountScope, now: now)
    let response = try PairingCodeResponse.decode(signed.payload)
    try signed.verify(publicKey: offer.macPublicKey, purpose: .pairingResponse)
    guard response.offerID == offer.offerID, response.macID == offer.macID,
          response.phoneID == value.phoneID, response.exchangeID == value.exchangeID else { throw PairingError.wrongDevice }
    guard response.accountScope == offer.accountScope else { throw PairingError.wrongAccount }
    guard response.expiresAt == offer.expiresAt else { throw PairingError.invalidData }
    try PairingValidation.current(issuedAt: response.issuedAt, expiresAt: response.expiresAt, now: now)
    guard response.status == .accepted else { throw PairingError.codeRejected }
    guard let ciphertext = response.encryptedInvitation else { throw PairingError.invalidData }
    let plaintext: Data
    do {
      plaintext = try AES.GCM.open(AES.GCM.SealedBox(combined: ciphertext), using: keys.encryption, authenticating: transcript)
    } catch { throw PairingError.invalidInvitationProof }
    let invitation = try PairingCodec.decode(PairingInvitation.self, from: plaintext, maximumBytes: 3072)
    guard invitation.invitationID == offer.invitationID, invitation.macID == offer.macID,
          invitation.macPublicKey == offer.macPublicKey, invitation.macName == offer.macName,
          invitation.accountScope == offer.accountScope, invitation.expiresAt == offer.expiresAt
    else { throw PairingError.wrongDevice }
    try PairingValidation.current(issuedAt: invitation.issuedAt, expiresAt: invitation.expiresAt, now: now)
    return invitation
  }
}

private struct PairingCodeKeys: Sendable {
  let confirmation: SymmetricKey
  let encryption: SymmetricKey

  init(secret: Data, transcript: Data) {
    let key = SymmetricKey(data: secret)
    let salt = Data("Shifting.pairingCode.v1".utf8)
    confirmation = HKDF<SHA256>.deriveKey(inputKeyMaterial: key, salt: salt,
                                          info: Data("phone-confirmation\n".utf8) + transcript, outputByteCount: 32)
    encryption = HKDF<SHA256>.deriveKey(inputKeyMaterial: key, salt: salt,
                                        info: Data("mac-invitation\n".utf8) + transcript, outputByteCount: 32)
  }
}

private func checkPairingCode(_ code: String) throws {
  guard code.utf8.count == 6, code.utf8.allSatisfy({ (48 ... 57).contains($0) }) else { throw PairingError.invalidData }
}

private final class PairingSpake {
  private let context: OpaquePointer
  private var generated = false
  private var consumed = false

  init(role: spake2_role_t, mine: Data, theirs: Data) throws {
    let result = mine.withUnsafeBytes { mineBytes in
      theirs.withUnsafeBytes { theirBytes in
        CCryptoBoringSSL_SPAKE2_CTX_new(role, mineBytes.bindMemory(to: UInt8.self).baseAddress, mine.count,
                                        theirBytes.bindMemory(to: UInt8.self).baseAddress, theirs.count)
      }
    }
    guard let result else { throw PairingError.randomGenerationFailed }
    context = result
  }

  deinit { CCryptoBoringSSL_SPAKE2_CTX_free(context) }

  func message(code: String) throws -> Data {
    guard !generated else { throw PairingError.invalidInvitationProof }
    generated = true
    var message = [UInt8](repeating: 0, count: Int(SPAKE2_MAX_MSG_SIZE))
    var count = 0
    let password = Array(code.utf8)
    let success = password.withUnsafeBufferPointer { buffer in
      CCryptoBoringSSL_SPAKE2_generate_msg(context, &message, &count, message.count, buffer.baseAddress, buffer.count)
    }
    guard success == 1, count == 32 else { throw PairingError.invalidInvitationProof }
    return Data(message.prefix(count))
  }

  func secret(peer: Data) throws -> Data {
    guard generated, !consumed, peer.count == 32 else { throw PairingError.invalidInvitationProof }
    consumed = true
    var secret = [UInt8](repeating: 0, count: Int(SPAKE2_MAX_KEY_SIZE))
    defer { secret.withUnsafeMutableBytes { CCryptoBoringSSL_OPENSSL_cleanse($0.baseAddress, $0.count) } }
    var count = 0
    let success = peer.withUnsafeBytes { bytes in
      CCryptoBoringSSL_SPAKE2_process_msg(context, &secret, &count, secret.count, bytes.bindMemory(to: UInt8.self).baseAddress, peer.count)
    }
    guard success == 1, count == Int(SPAKE2_MAX_KEY_SIZE) else { throw PairingError.invalidInvitationProof }
    return Data(secret.prefix(count))
  }
}
