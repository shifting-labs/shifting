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

/// The alerts a Mac raises on its phones. Delivering them through iCloud and the notification center is Apple-only, in an extension.
public enum PhoneAlerts {
  /// The kinds Settings › Notifications turns on and off.
  public enum Kind: String, CaseIterable, Codable, Sendable {
    case decision, result, stopped, reminder
  }
}
