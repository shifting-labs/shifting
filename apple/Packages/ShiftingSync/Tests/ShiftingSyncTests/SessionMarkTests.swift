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
@testable import ShiftingSync
import Testing

@Test func aSessionMarkLivesInTheMacsInboxForFiveMinutes() throws {
  let now = Date(timeIntervalSince1970: 1_800_000_000)
  let phone = UUID()
  let mac = UUID()
  let document = try SessionMark.document(phoneID: phone, macID: mac, macCount: 2, now: now)
  #expect(document.zone == .inbox(mac) && document.key == CloudDocument.key(.sessionMark, id: phone))
  #expect(document.expiresAt == now.addingTimeInterval(300))
  let mark = try SessionMark.read(document, now: now)
  #expect(mark.phoneID == phone && mark.macCount == 2)
  #expect(throws: PairingError.expired) { try SessionMark.read(document, now: now.addingTimeInterval(300)) }
  #expect(SessionMark.phoneID(key: document.key) == phone && SessionMark.phoneID(key: CloudDocument.key(.remoteRequest, id: phone)) == nil)
  // A phone paired with more Macs than a mark can say counts as the most.
  #expect(try SessionMark.read(SessionMark.document(phoneID: phone, macID: mac, macCount: 40, now: now), now: now).macCount == 16)
}

@Test func aSessionMarkThatDoesNotCheckOutIsRefused() throws {
  let now = Date(timeIntervalSince1970: 1_800_000_000)
  let phone = UUID()
  let mac = UUID()
  let mark = SessionMark(version: 1, phoneID: phone, macCount: 1, expiresAt: Int64((now.timeIntervalSince1970 + 300) * 1000))
  func document(_ mark: SessionMark, key: String? = nil, expiresAt: Date? = nil) throws -> CloudDocument {
    try CloudDocument(key: key ?? CloudDocument.key(.sessionMark, id: mark.phoneID), kind: .sessionMark, macID: mac,
                      expiresAt: expiresAt ?? Date(timeIntervalSince1970: Double(mark.expiresAt) / 1000), payload: JSONEncoder().encode(mark))
  }
  _ = try SessionMark.read(document(mark), now: now)
  // Under another phone's name, with an expiry that disagrees, lasting longer than a mark may, or a newer version.
  #expect(throws: PairingError.invalidData) { try SessionMark.read(document(mark, key: CloudDocument.key(.sessionMark, id: UUID())), now: now) }
  #expect(throws: PairingError.invalidData) { try SessionMark.read(document(mark, expiresAt: now.addingTimeInterval(200)), now: now) }
  let long = SessionMark(version: 1, phoneID: phone, macCount: 1, expiresAt: Int64((now.timeIntervalSince1970 + 3600) * 1000))
  #expect(throws: PairingError.invalidData) { try SessionMark.read(document(long), now: now) }
  let newer = SessionMark(version: 2, phoneID: phone, macCount: 1, expiresAt: mark.expiresAt)
  #expect(throws: PairingError.invalidData) { try SessionMark.read(document(newer), now: now) }
  let none = SessionMark(version: 1, phoneID: phone, macCount: 0, expiresAt: mark.expiresAt)
  #expect(throws: PairingError.invalidData) { try SessionMark.read(document(none), now: now) }
}
