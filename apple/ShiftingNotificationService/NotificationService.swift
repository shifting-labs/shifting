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
import ShiftingSync
import UserNotifications

/// Turns "Mac · kind" into "Mac · kind" over the verdict, when the phone is unlocked: the verdict comes from the Mac's signed
/// status in the private iCloud zone, checked against the Mac's key. A locked phone can't open the keys, so its notification
/// stays as the push sent it. Either way, before handing it over, it clears the decisions already handled.
final class NotificationService: UNNotificationServiceExtension {
  private var content: UNMutableNotificationContent?
  private var deliver: ((UNNotificationContent) -> Void)?

  override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
    guard let copy = request.content.mutableCopy() as? UNMutableNotificationContent else { return contentHandler(request.content) }
    self.content = copy
    deliver = contentHandler
    // The system hands both to one call and waits for the handler; nothing else touches them meanwhile.
    nonisolated(unsafe) let handler = contentHandler
    nonisolated(unsafe) let content = copy
    nonisolated(unsafe) let userInfo = request.content.userInfo
    Task {
      let now = Int64(Date.now.timeIntervalSince1970 * 1000)
      let alert = PhoneAlerts.alert(fromNotification: userInfo)
      var status: MacSnapshot?
      if let alert, let keys = AlertKeys.load() {
        status = await CloudKitConnection().macStatus(macID: alert.macID, keys: keys, now: now)
      }
      if let alert, let status, let found = AlertContent.make(alertID: alert.alertID, snapshot: status.snapshot, now: now),
         let encoded = try? JSONEncoder().encode(found)
      {
        content.title = content.body
        content.body = found.verdict
        content.userInfo[AlertContent.userInfoKey] = encoded.base64EncodedString()
      }
      // A new alert is the one wake iOS never rations, so the alerts its Mac's status, or their age, shows handled leave now.
      await PhoneAlerts.clearHandled(statuses: status.map { [$0] } ?? [])
      handler(content)
    }
  }

  override func serviceExtensionTimeWillExpire() {
    if let content, let deliver {
      deliver(content)
    }
  }
}
