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
@testable import Shifting
import Testing
import UIKit

@MainActor
struct CompanionBackgroundRefreshTests {
  @Test func coalescesHintsAndKeepsARefreshPendingForChangesDuringFetch() async {
    let latch = RefreshLatch()
    let refresh = CompanionBackgroundRefresh(isOpen: { false }) { _ in await latch.wait(); return .newData }
    let first = Task { await withCheckedContinuation { continuation in
      refresh.receive { continuation.resume(returning: $0) }
    } }
    await latch.waitForCall()
    let second = await withCheckedContinuation { continuation in
      refresh.receive { continuation.resume(returning: $0) }
    }
    #expect(second == .noData)
    await latch.resume()
    #expect(await first.value == .newData)
    #expect(refresh.needsRefresh)
    refresh.didRefresh(.noData)
    #expect(!refresh.needsRefresh)
  }

  @Test func deadlineCompletesOnceEvenWhenTheReadIgnoresCancellation() async {
    let latch = RefreshLatch()
    var completions = 0
    var returned = false
    let refresh = CompanionBackgroundRefresh(timeout: .milliseconds(5)) { _ in
      await latch.wait()
      returned = true
      return .newData
    }
    let result = await withCheckedContinuation { continuation in
      refresh.receive {
        completions += 1
        continuation.resume(returning: $0)
      }
    }
    #expect(result == .noData && refresh.needsRefresh)
    await latch.resume()
    #expect(await waitUntil { returned })
    #expect(completions == 1 && refresh.needsRefresh)
  }

  /// A push says only that something changed, so refreshes for pushes stay apart, each reads every push before it, and no push is
  /// left behind while the app is open. Gaps are measured between starts, so a busy main thread can't hide one.
  @Test func changesShareOneRefreshAtATimeAndNoneIsLeftBehind() async {
    let latch = RefreshLatch()
    let gap = Duration.seconds(2)
    var starts: [ContinuousClock.Instant] = []
    var ends: [ContinuousClock.Instant] = []
    let refresh = CompanionBackgroundRefresh(spacing: gap, isOpen: { true }) { end in
      starts.append(.now)
      ends.append(end)
      if starts.count == 3 {
        await latch.wait()
      }
      return .noData
    }
    // The first runs at once. Those just after it, such as one for each subscription, wait and share the next.
    #expect(await refresh.push().value == .noData)
    let arrived = ContinuousClock.now
    let waiting = refresh.push()
    let shared = (0 ..< 5).map { _ in refresh.push() }
    #expect(starts.count == 1 && refresh.needsRefresh)
    for push in shared {
      #expect(await push.value == .noData)
    }
    #expect(await waiting.value == .noData)
    #expect(starts.count == 2 && starts[1] - starts[0] >= gap && !refresh.needsRefresh)
    // Its 20 seconds began when it arrived, so the wait leaves less of them for the refresh.
    #expect((Duration.seconds(20) ..< .seconds(21)).contains(ends[1] - arrived))
    // One that comes while a refresh reads may be too late for it, so another follows with no further push.
    let running = refresh.push(isChange: false)
    await latch.waitForCall()
    #expect(await refresh.push().value == .noData)
    await latch.resume()
    #expect(await running.value == .noData)
    _ = await waitUntil(timeout: .seconds(20)) { !refresh.needsRefresh }
    #expect(starts.count == 4 && starts[3] - starts[2] >= gap && !refresh.needsRefresh)
    // Closed, or left as a refresh ends, the app keeps the hint for its next refresh instead.
    for isOpen in [false, true] {
      let late = RefreshLatch()
      var calls = 0
      let left = CompanionBackgroundRefresh(spacing: .milliseconds(50), isOpen: { isOpen }) { _ in
        calls += 1
        await late.wait()
        return .noData
      }
      var ended = false
      left.receive { _ in
        left.leave()
        ended = true
      }
      await late.waitForCall()
      #expect(await left.push().value == .noData)
      await late.resume()
      #expect(await waitUntil { ended })
      try? await Task.sleep(for: .milliseconds(500))
      #expect(calls == 1 && left.needsRefresh)
    }
  }

  @Test func aWaitingChangeStillMeetsTheDeadlineAndGivesWayToAnAlert() async {
    var calls = 0
    let late = CompanionBackgroundRefresh(timeout: .seconds(5), spacing: .seconds(60)) { _ in calls += 1; return .newData }
    _ = await late.push().value
    let before = calls
    let start = ContinuousClock.now
    #expect(await late.push().value == .noData)
    #expect(calls == before && late.needsRefresh && ContinuousClock.now - start < .seconds(30))
    // An alert, an unlock or an account change never waits, and its refresh reads the waiting change too.
    calls = 0
    let refresh = CompanionBackgroundRefresh(spacing: .seconds(60)) { _ in calls += 1; return .newData }
    #expect(await refresh.push().value == .newData)
    let waiting = refresh.push()
    #expect(await refresh.push(isChange: false).value == .newData)
    #expect(await waiting.value == .noData)
    #expect(calls == 2 && !refresh.needsRefresh)
    // Cancelling, as on an account change, ends the wait too and starts nothing.
    let cancelled = refresh.push()
    refresh.cancel()
    #expect(await cancelled.value == .noData)
    await Task.yield()
    #expect(calls == 2 && refresh.needsRefresh)
  }

  @Test func cancellationCannotCompleteOrClearALaterRefresh() async {
    let latch = RefreshLatch()
    var calls = 0
    var firstReturned = false
    let refresh = CompanionBackgroundRefresh { _ in
      calls += 1
      if calls == 1 {
        await latch.wait()
        firstReturned = true
      }
      return .newData
    }
    let first = Task { await withCheckedContinuation { continuation in
      refresh.receive { continuation.resume(returning: $0) }
    } }
    await latch.waitForCall()
    refresh.cancel()
    #expect(await first.value == .noData)
    let next = await withCheckedContinuation { continuation in
      refresh.receive { continuation.resume(returning: $0) }
    }
    #expect(next == .newData && !refresh.needsRefresh)
    await latch.resume()
    #expect(await waitUntil { firstReturned })
    #expect(!refresh.needsRefresh)
  }
}

private extension CompanionBackgroundRefresh {
  /// Hands over a push before it returns, with the completion iOS would get.
  func push(isChange: Bool = true) -> Task<UIBackgroundFetchResult, Never> {
    let (results, continuation) = AsyncStream.makeStream(of: UIBackgroundFetchResult.self)
    receive(isChange: isChange) {
      continuation.yield($0)
      continuation.finish()
    }
    return Task {
      for await result in results {
        return result
      }
      return .failed
    }
  }
}

private actor RefreshLatch {
  private var waiting: CheckedContinuation<Void, Never>?
  private var started: CheckedContinuation<Void, Never>?

  func wait() async {
    await withCheckedContinuation {
      waiting = $0
      started?.resume()
      started = nil
    }
  }

  func waitForCall() async {
    if waiting != nil {
      return
    }
    await withCheckedContinuation { started = $0 }
  }

  func resume() {
    waiting?.resume()
    waiting = nil
  }
}
