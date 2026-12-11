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
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
@testable import ShiftingRemote
import ShiftingSync
import Testing

/// A frame as the server writes it: JSON in ASCII, every other character escaped.
private func wire(_ frame: ServerFrame) throws -> String {
  try String(decoding: JSONEncoder().encode(frame), as: UTF8.self).utf16
    .map { $0 < 0x80 ? String(UnicodeScalar(UInt8($0))) : String(format: "\\u%04x", UInt32($0)) }.joined()
}

/// Frames that came together, as Linux's Foundation hands them over: what each 4 KB read brought of a frame is a piece of its own.
private func linuxPieces(_ frames: [String], read: Int = 4096) -> [String] {
  var pieces: [String] = []
  var used = 0
  for frame in frames {
    var rest = Array(frame.utf8)[...]
    while !rest.isEmpty {
      let piece = rest.prefix(read - used)
      pieces.append(String(decoding: piece, as: UTF8.self))
      rest = rest.dropFirst(piece.count)
      used = (used + piece.count) % read
    }
  }
  return pieces
}

/// The account a connected host hears when a client is approved comes with the client's presence and key, and on Linux the frame a
/// read boundary cuts comes in pieces, none of which decodes alone: the host missed the client until it connected again. Joined,
/// each frame comes out whole, once and in order, wherever it was cut, inside a string's escapes too.
@Test func framesThatComeInPiecesComeOutWhole() throws {
  let root = DeviceIdentity()
  let client = DeviceIdentity()
  let name = "Jane’s \"work\" {laptop} \\ 2"
  let entry = try AccountEntry(rootID: root.id, deviceID: client.id, name: name, publicKey: client.publicIdentity.publicKey, approvedBy: root.id,
                               approvedAt: 1).signed(by: root)
  let account = ServerAccount(email: "jane@example.com", admin: true, rootID: root.id, waiting: [],
                              devices: [.init(deviceID: root.id, name: "Jane’s Mac", kind: .mac, joinedAt: 1),
                                        .init(deviceID: client.id, name: name, kind: .client, joinedAt: 2)],
                              entries: Array(repeating: entry, count: 8), removed: [])
  let note = try SealingKey(deviceID: client.id, key: P256.KeyAgreement.PrivateKey().publicKey.derRepresentation, issuedAt: 1, expiresAt: 2)
    .signed(by: client)
  let frames: [ServerFrame] = [.presence(.init(deviceID: client.id, state: .connected, since: 1)), .account(account), .key(note),
                               .envelope(.init(id: UUID(), from: client.id, to: root.id, expiresAt: 1, wake: .none, sealed: Data(repeating: 7, count: 9000)))]
  let texts = try frames.map(wire)
  let pieces = linuxPieces(texts)
  #expect(!pieces.contains(texts[1]) && pieces.count > texts.count)

  var joined = FramePieces()
  let whole = pieces.compactMap { joined.take($0) }
  #expect(whole == texts && joined.count == 0)
  #expect(try whole.map { try JSONDecoder().decode(ServerFrame.self, from: Data($0.utf8)) } == frames)

  let bytes = Array(texts[1].utf8)
  let missed = (1 ..< bytes.count).filter { cut in
    var pieces = FramePieces()
    return pieces.take(String(decoding: bytes[..<cut], as: UTF8.self)) != nil || pieces.take(String(decoding: bytes[cut...], as: UTF8.self)) != texts[1]
  }
  #expect(missed.isEmpty)
}
