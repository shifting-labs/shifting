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
import Foundation
import Testing
import UIKit

@MainActor
struct CompanionBackgroundRefreshTests {
  @Test func coalescesHintsAndKeepsARefreshPendingForChangesDuringFetch() async {
    let latch = RefreshLatch()
    let refresh = CompanionBackgroundRefresh { await latch.wait(); return .newData }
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
    let refresh = CompanionBackgroundRefresh(timeout: .milliseconds(5)) { await latch.wait(); return .newData }
    let result = await withCheckedContinuation { continuation in
      refresh.receive {
        completions += 1
        continuation.resume(returning: $0)
      }
    }
    #expect(result == .noData && refresh.needsRefresh)
    await latch.resume()
    await Task.yield()
    #expect(completions == 1 && refresh.needsRefresh)
  }

  @Test func cancellationCannotCompleteOrClearALaterRefresh() async {
    let latch = RefreshLatch()
    var calls = 0
    let refresh = CompanionBackgroundRefresh {
      calls += 1
      if calls == 1 {
        await latch.wait()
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
    await Task.yield()
    #expect(!refresh.needsRefresh)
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
