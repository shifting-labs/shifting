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

/// The work this takes, however long a busy machine makes it wait for its turn.
func cpuTime(_ run: () -> Void) -> Duration {
  let before = clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID)
  run()
  return .nanoseconds(clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID) - before)
}
