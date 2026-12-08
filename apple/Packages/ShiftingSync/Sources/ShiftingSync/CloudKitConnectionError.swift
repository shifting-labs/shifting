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

public enum CloudKitConnectionError: Error, LocalizedError, Equatable, Sendable {
  case notSignedIn, restricted, temporarilyUnavailable, accountChanged
  /// The account's sign-in expired and only its password renews it, which waiting won't do.
  case signInNeeded
  case invalidCloudData, unsupportedVersion, storageFull, connectionFailed
  case notConfigured, busy, cleanupPending, uncertainOutcome, recordRejected

  public var errorDescription: String? {
    switch self {
    case .notSignedIn: String(localized: "Sign in to iCloud on this device, then try again.")
    case .restricted: String(localized: "iCloud access is restricted on this device.")
    case .temporarilyUnavailable: String(localized: "iCloud is temporarily unavailable. Try again later.")
    case .signInNeeded: String(localized: "Your iCloud sign-in has expired. Open Settings, tap your name, and sign in again.")
    case .accountChanged: String(localized: "Your iCloud account changed during the check. Start a new check.")
    case .invalidCloudData: String(localized: "The shared storage records could not be validated. Nothing else was uploaded.")
    case .unsupportedVersion: String(localized: "The shared storage format needs a newer version of Shifting.")
    case .storageFull: String(localized: "Your iCloud storage is full.")
    case .connectionFailed: String(localized: "iCloud could not be reached. Check this device's connection and try again.")
    case .notConfigured: String(localized: "This build is not configured for Shifting's iCloud container.")
    case .busy: String(localized: "A connection check is already running. Wait for it to finish.")
    case .cleanupPending: String(localized: "Cloud cleanup is not confirmed. Shifting will reconcile it when the connection returns.")
    case .uncertainOutcome: String(localized: "iCloud did not confirm the test write. A later check will reconcile the record before continuing.")
    case .recordRejected:
      String(localized: "iCloud refused Shifting's records. If a development build changed their format, reset the Development environment in CloudKit Console.")
    }
  }
}
