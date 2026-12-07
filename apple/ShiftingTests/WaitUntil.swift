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

/// Whether `condition` holds within `timeout`, looking every 20 milliseconds. A fast machine returns at once; a hosted runner, which can
/// be many times slower, gets the whole timeout. Waits for what a test checks, never for a fixed time.
@MainActor
func waitUntil(timeout: Duration = .seconds(15), _ condition: () async -> Bool) async -> Bool {
  let end = ContinuousClock.now + timeout
  while ContinuousClock.now < end {
    if await condition() {
      return true
    }
    try? await Task.sleep(for: .milliseconds(20))
  }
  return await condition()
}
