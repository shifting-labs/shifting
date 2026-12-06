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

/// One message between a device and its Shifting Remote server: a JSON text frame named by `type`. A device proves itself with a
/// signed hello before anything else. Envelopes carry what devices seal for each other, which the server passes on without opening.
public enum ServerFrame: Equatable, Sendable {
  /// Server to device, first: sign this 32-byte nonce in a hello within 5 seconds.
  case challenge(nonce: Data)
  /// Device to server: a `ServerHello` signed with the device's pairing key.
  case hello(SignedPayload)
  /// A Mac's first hello: the invite code and the pairing key that signed the hello.
  case register(invite: String, publicKey: Data, hello: SignedPayload)
  /// Server to device once its hello checks out: the server's run, and the sealing-key notes of the account's other devices.
  case welcome(protocolVersion: Int, features: [String], run: UUID, keys: [SignedPayload])
  /// Mac to server: a `ServerMember` note that lets one phone use the server.
  case member(SignedPayload)
  /// Mac to server: a phone it no longer lets in.
  case revoke(phoneID: UUID)
  /// Device to server, and server to the device's peers: a `SealingKey` note.
  case key(SignedPayload)
  case envelope(Envelope)
  /// Recipient to server: the envelope arrived.
  case received(id: UUID)
  /// Server to sender: it has the envelope.
  case taken(id: UUID)
  /// Server to sender: the recipient confirmed the envelope.
  case delivered(id: UUID)
  /// Server to sender: the recipient isn't connected, so the sender uses iCloud.
  case away(id: UUID)
  /// A type from a newer server, skipped.
  case unknown(String)

  public static let protocolVersion = 1
  public static let maximumEnvelopeBytes = 4 * 1024 * 1024

  /// What one device sealed for another; the server reads only this header.
  public struct Envelope: Codable, Equatable, Sendable {
    public let id: UUID
    public let from: UUID
    public let to: UUID
    public let expiresAt: Int64
    public let wake: Wake
    public let sealed: Data

    public init(id: UUID, from: UUID, to: UUID, expiresAt: Int64, wake: Wake, sealed: Data) {
      self.id = id
      self.from = from
      self.to = to
      self.expiresAt = expiresAt
      self.wake = wake
      self.sealed = sealed
    }
  }

  /// Whether the server should wake a closed phone for an envelope it can't deliver.
  public enum Wake: String, Codable, Sendable {
    case none, silent, alert
  }

  /// Why the server closed a connection; a device does not reconnect after `connectedElsewhere` or `updateNeeded`.
  public enum CloseCode: Int, Sendable {
    case badFrame = 4400, badHello = 4401, notAdmitted = 4403, connectedElsewhere = 4409, updateNeeded = 4426
  }
}

extension ServerFrame: Codable {
  private enum Field: String, CodingKey {
    case type, nonce, signed, invite, publicKey, hello, features, run, keys, phoneID, id, from, to, expiresAt, wake, sealed
    case protocolVersion = "protocol"
  }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: Field.self)
    let type = try values.decode(String.self, forKey: .type)
    switch type {
    case "challenge": self = try .challenge(nonce: values.decode(Data.self, forKey: .nonce))
    case "hello": self = try .hello(values.decode(SignedPayload.self, forKey: .signed))
    case "register":
      self = try .register(invite: values.decode(String.self, forKey: .invite), publicKey: values.decode(Data.self, forKey: .publicKey),
                           hello: values.decode(SignedPayload.self, forKey: .hello))
    case "welcome":
      self = try .welcome(protocolVersion: values.decode(Int.self, forKey: .protocolVersion), features: values.decode([String].self, forKey: .features),
                          run: values.decode(UUID.self, forKey: .run), keys: values.decode([SignedPayload].self, forKey: .keys))
    case "member": self = try .member(values.decode(SignedPayload.self, forKey: .signed))
    case "revoke": self = try .revoke(phoneID: values.decode(UUID.self, forKey: .phoneID))
    case "key": self = try .key(values.decode(SignedPayload.self, forKey: .signed))
    case "envelope": self = try .envelope(Envelope(from: decoder))
    case "received": self = try .received(id: values.decode(UUID.self, forKey: .id))
    case "taken": self = try .taken(id: values.decode(UUID.self, forKey: .id))
    case "delivered": self = try .delivered(id: values.decode(UUID.self, forKey: .id))
    case "away": self = try .away(id: values.decode(UUID.self, forKey: .id))
    default: self = .unknown(type)
    }
  }

  public func encode(to encoder: any Encoder) throws {
    var values = encoder.container(keyedBy: Field.self)
    switch self {
    case let .challenge(nonce):
      try values.encode("challenge", forKey: .type)
      try values.encode(nonce, forKey: .nonce)
    case let .hello(signed):
      try values.encode("hello", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .register(invite, publicKey, hello):
      try values.encode("register", forKey: .type)
      try values.encode(invite, forKey: .invite)
      try values.encode(publicKey, forKey: .publicKey)
      try values.encode(hello, forKey: .hello)
    case let .welcome(protocolVersion, features, run, keys):
      try values.encode("welcome", forKey: .type)
      try values.encode(protocolVersion, forKey: .protocolVersion)
      try values.encode(features, forKey: .features)
      try values.encode(run, forKey: .run)
      try values.encode(keys, forKey: .keys)
    case let .member(signed):
      try values.encode("member", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .revoke(phoneID):
      try values.encode("revoke", forKey: .type)
      try values.encode(phoneID, forKey: .phoneID)
    case let .key(signed):
      try values.encode("key", forKey: .type)
      try values.encode(signed, forKey: .signed)
    case let .envelope(envelope):
      try values.encode("envelope", forKey: .type)
      try envelope.encode(to: encoder)
    case let .received(id): try Self.encode("received", id: id, into: &values)
    case let .taken(id): try Self.encode("taken", id: id, into: &values)
    case let .delivered(id): try Self.encode("delivered", id: id, into: &values)
    case let .away(id): try Self.encode("away", id: id, into: &values)
    case let .unknown(type): try values.encode(type, forKey: .type)
    }
  }

  private static func encode(_ type: String, id: UUID, into values: inout KeyedEncodingContainer<Field>) throws {
    try values.encode(type, forKey: .type)
    try values.encode(id, forKey: .id)
  }
}
