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
@testable import ByteQuay
import ByteQuaySync
import Foundation
import Testing

@MainActor
struct CloudConnectionServiceTests {
  @Test func disabledBuildNeverCallsTheProbe() async {
    let calls = ProbeCalls()
    let service = CloudConnectionService(isEnabled: false, probeID: UUID()) { id in
      await calls.record(id)
      throw PrivateProbeFailure()
    }

    await service.check()

    #expect(await calls.ids.isEmpty)
    guard case let .failed(error) = service.state else {
      Issue.record("An unconfigured build must explain why the check is unavailable.")
      return
    }
    guard case .notConfigured = error else {
      Issue.record("The build guard must report its configuration state.")
      return
    }
  }

  @Test func unknownErrorsNeverExposeTheirPayload() async {
    let service = CloudConnectionService(isEnabled: true, probeID: UUID()) { _ in
      throw PrivateProbeFailure()
    }

    await service.check()

    guard case let .failed(error) = service.state else {
      Issue.record("A failed probe must produce a failure state.")
      return
    }
    guard case .connectionFailed = error else {
      Issue.record("Unknown errors must become the safe connection failure.")
      return
    }
    #expect(!error.localizedDescription.contains(PrivateProbeFailure.payload))
  }

  @Test(arguments: [CloudKitConnectionError.notSignedIn, .storageFull, .cleanupPending, .uncertainOutcome])
  func knownFailuresKeepTheirRecoveryMessage(_ expected: CloudKitConnectionError) async {
    let service = CloudConnectionService(isEnabled: true, probeID: UUID()) { _ in
      throw expected
    }

    await service.check()

    guard case let .failed(error) = service.state else {
      Issue.record("The probe's recovery state must reach the screen.")
      return
    }
    #expect(error.errorDescription == expected.errorDescription)
  }

  @Test(.timeLimit(.minutes(1)))
  func concurrentChecksShareTheRunningProbe() async {
    let gate = ProbeGate()
    let probeID = UUID()
    let service = CloudConnectionService(isEnabled: true, probeID: probeID) { id in
      try await gate.run(id)
    }
    let first = Task { await service.check() }
    await gate.waitForStarts(1)

    #expect(service.isChecking)
    await service.check()
    #expect(await gate.ids == [probeID])
    #expect(service.isChecking)

    let result = ConnectionCheck(verifiedAt: Date(timeIntervalSince1970: 2_000_000_000), contentBytes: 4096, roundTripMilliseconds: 12)
    await gate.succeedNext(result)
    await first.value
    #expect(!service.isChecking)
    guard case let .verified(check) = service.state else {
      Issue.record("The original check must settle after the duplicate call returns.")
      return
    }
    #expect(check.verifiedAt == result.verifiedAt)
    #expect(check.contentBytes == result.contentBytes)
    #expect(check.roundTripMilliseconds == result.roundTripMilliseconds)
  }

  @Test(.timeLimit(.minutes(1)))
  func accountChangeInvalidatesThePreviousCompletion() async {
    let gate = ProbeGate()
    let service = CloudConnectionService(isEnabled: true, probeID: UUID()) { id in
      try await gate.run(id)
    }
    let oldCheck = Task { await service.check() }
    await gate.waitForStarts(1)

    service.accountChanged()
    guard case .unchecked = service.state else {
      await gate.failNext(.storageFull)
      await oldCheck.value
      Issue.record("An account change must discard the previous account's status.")
      return
    }

    let newCheck = Task { await service.check() }
    await gate.waitForStarts(2)
    await gate.succeedNext(ConnectionCheck(verifiedAt: .now, contentBytes: 4096, roundTripMilliseconds: 12))
    await oldCheck.value
    #expect(service.isChecking)

    await gate.failNext(.notSignedIn)
    await newCheck.value
    guard case .failed(.notSignedIn) = service.state else {
      Issue.record("Only the current account's check may update the screen.")
      return
    }
  }
}

private struct PrivateProbeFailure: LocalizedError {
  static let payload = "private-probe-payload"
  var errorDescription: String? {
    Self.payload
  }
}

private actor ProbeCalls {
  private(set) var ids: [UUID] = []

  func record(_ id: UUID) {
    ids.append(id)
  }
}

private actor ProbeGate {
  private(set) var ids: [UUID] = []
  private var pending: [CheckedContinuation<ConnectionCheck, any Error>] = []
  private var startWaiters: [(Int, CheckedContinuation<Void, Never>)] = []

  func run(_ id: UUID) async throws -> ConnectionCheck {
    try await withCheckedThrowingContinuation { continuation in
      ids.append(id)
      pending.append(continuation)
      let ready = startWaiters.filter { ids.count >= $0.0 }
      startWaiters.removeAll { ids.count >= $0.0 }
      ready.forEach { $0.1.resume() }
    }
  }

  func waitForStarts(_ count: Int) async {
    guard ids.count < count else { return }
    await withCheckedContinuation { startWaiters.append((count, $0)) }
  }

  func failNext(_ error: CloudKitConnectionError) {
    pending.removeFirst().resume(throwing: error)
  }

  func succeedNext(_ result: ConnectionCheck) {
    pending.removeFirst().resume(returning: result)
  }
}
