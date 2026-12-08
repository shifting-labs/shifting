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

/// Shows "Mac · kind" over the verdict. A Remote server's push carries the alert sealed to this phone: opened with the phone's
/// sealing key and checked against the Mac's key, even while the phone is locked; unopened, it stays "Shifting". An iCloud push
/// names only the Mac and the kind: the verdict then comes from the Mac's signed status in the private iCloud zone, checked
/// against the Mac's key. Either way, before handing it over, it clears the alerts already handled.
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
      let keys = AlertKeys.load()
      if let keys, userInfo["envelope"] != nil {
        let sealing = await (try? DeviceIdentityStore(role: .phone).currentSealingKeys()) ?? []
        if let pushed = PhoneAlerts.open(pushed: userInfo, keys: keys, sealing: sealing.map(\.key), now: now) {
          let title = PhoneAlerts.title(macName: pushed.macName, label: pushed.label)
          content.title = pushed.content == nil ? "" : title
          content.body = pushed.content?.verdict ?? title
          content.userInfo[PhoneAlerts.pushedKey] = ["mac": pushed.macID.uuidString, "id": pushed.alertID]
          if let found = pushed.content, let encoded = try? JSONEncoder().encode(found) {
            content.categoryIdentifier = AlertContent.category
            content.userInfo[AlertContent.userInfoKey] = encoded.base64EncodedString()
          }
        }
        await PhoneAlerts.clearHandled(statuses: [])
        return handler(content)
      }
      let alert = PhoneAlerts.alert(fromNotification: userInfo)
      var status: MacSnapshot?
      if let alert, let keys {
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
