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
#if canImport(CloudKit)
import CloudKit
import Foundation
@testable import ShiftingSync
import Testing

@Test func connectionProbeRoundTripsOnlyBoundedSyntheticData() throws {
  let probe = ConnectionProbe(now: Date(timeIntervalSince1970: 2_000_000_000.123456))
  let encoded = try probe.encoded()
  #expect(try ConnectionProbe.decode(encoded) == probe)
  #expect(probe.expiresAt.timeIntervalSince(probe.createdAt) == 86400)
  let fields = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
  #expect(Set(fields.keys) == ["version", "nonce", "createdAt", "expiresAt"])
  #expect(encoded.count < ConnectionProbe.maximumBytes)
  #expect(throws: CloudKitConnectionError.invalidCloudData) {
    try ConnectionProbe.decode(Data(repeating: 0, count: ConnectionProbe.maximumBytes + 1))
  }
}

@Test func connectionProbeRejectsUnknownVersionsAndExtendedLifetime() throws {
  let probe = ConnectionProbe(now: Date(timeIntervalSince1970: 2_000_000_000))
  var fields = try #require(JSONSerialization.jsonObject(with: probe.encoded()) as? [String: Any])
  fields["version"] = 2
  let unsupported = try JSONSerialization.data(withJSONObject: fields)
  #expect(throws: CloudKitConnectionError.unsupportedVersion) { try ConnectionProbe.decode(unsupported) }
  fields["version"] = 1
  fields["expiresAt"] = probe.expiresAt.addingTimeInterval(1).timeIntervalSince1970 * 1000
  let extended = try JSONSerialization.data(withJSONObject: fields)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ConnectionProbe.decode(extended) }
}

@Test func probeRecordsCarryTheirExpiryForCleanupAndRejectOtherFields() throws {
  let probe = ConnectionProbe(now: Date(timeIntervalSince1970: 2_000_000_000))
  let record = try ProbeRecords.record(probe, id: ProbeRecords.probeID(UUID()))
  #expect(try ProbeRecords.decode(record) == probe)
  #expect(record["expiresAt"] as? Date == probe.expiresAt)
  record["expiresAt"] = probe.expiresAt.addingTimeInterval(1)
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.decode(record) }
  record["expiresAt"] = probe.expiresAt
  record["unaccounted"] = "Unexpected content"
  #expect(throws: CloudKitConnectionError.invalidCloudData) { try ProbeRecords.decode(record) }
}
#endif
