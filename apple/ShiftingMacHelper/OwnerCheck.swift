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
import LocalAuthentication

/**
 * Asks whether the Mac's owner is here before Shifting shows, copies or fills a saved password: macOS's own box, with Touch ID, an
 * Apple Watch, or the Mac's password. Electron can ask for Touch ID alone, so a Mac without it could not be asked at all.
 */
enum OwnerCheck {
  /** 0 the owner allowed it, 3 they cancelled, 4 no reason to show, 1 macOS couldn't ask. */
  static func run(_ reason: String) async -> Int32 {
    guard !reason.isEmpty, reason.count <= 200 else { return 4 }
    let context = LAContext()
    var problem: NSError?
    guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &problem) else { return 1 }
    do {
      return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) ? 0 : 1
    } catch let error as LAError where [.userCancel, .appCancel, .systemCancel].contains(error.code) {
      return 3
    } catch {
      return 1
    }
  }
}
