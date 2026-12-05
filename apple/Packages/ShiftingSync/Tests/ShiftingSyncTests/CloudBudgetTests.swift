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

@Test func aBurstOfTenGoesAtOnceThenRequestsWaitTheirShare() {
  let now = ContinuousClock.now
  var budget = CloudBudget(now: now)
  for _ in 0 ..< 10 {
    #expect(budget.take(.waiting, now: now) == .zero)
  }
  // Alone on the account: 48 a minute, one every 1.25 seconds, and each waiting request queues behind the last.
  #expect(budget.take(.waiting, now: now) == .milliseconds(1250))
  #expect(budget.take(.waiting, now: now) == .milliseconds(2500))
  // A minute later the bucket is full again.
  #expect(budget.take(.waiting, now: now.advanced(by: .seconds(60))) == .zero)
}

@Test func lowerPrioritiesLeaveRoomForHigherOnesAndUrgentWorkNeverWaits() {
  let now = ContinuousClock.now
  var budget = CloudBudget(now: now)
  // Background work keeps six of the ten for everything above it.
  for _ in 0 ..< 4 {
    #expect(budget.take(.background, now: now) == .zero)
  }
  #expect(budget.take(.background, now: now) > .zero)
  #expect(budget.take(.waiting, now: now) == .zero)
  for _ in 0 ..< 20 {
    #expect(budget.take(.urgent, now: now) == .zero)
  }
  // What urgent work took, the others wait out: 19 short of a status save's reserve, about 24 seconds.
  #expect(budget.take(.status, now: now) == .milliseconds(23750))
}

@Test func theShareSplitsAmongTheDevicesInUse() {
  let now = ContinuousClock.now
  var alone = CloudBudget(now: now)
  var shared = CloudBudget(now: now)
  shared.share(devices: 3, now: now)
  for _ in 0 ..< 10 {
    _ = alone.take(.waiting, now: now)
    _ = shared.take(.waiting, now: now)
  }
  // Three devices: 16 a minute each, one every 3.75 seconds.
  #expect(alone.take(.waiting, now: now) == .milliseconds(1250))
  #expect(shared.take(.waiting, now: now) == .milliseconds(3750))
  shared.share(devices: 0, now: now)
  #expect(shared.devices == 1)
}
