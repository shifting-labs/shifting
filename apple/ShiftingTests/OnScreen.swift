/**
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
/// Tests that count what a window on screen does take turns: suites run side by side, and another test's window laying out
/// between the awaits lands in the same counters. `await OnScreen.take()`, then `defer { OnScreen.free() }` right after.
@MainActor
enum OnScreen {
  private static var busy = false
  private static var waiting: [CheckedContinuation<Void, Never>] = []

  static func take() async {
    if busy {
      await withCheckedContinuation { waiting.append($0) }
    } else {
      busy = true
    }
  }

  static func free() {
    if waiting.isEmpty {
      busy = false
    } else {
      waiting.removeFirst().resume()
    }
  }
}
