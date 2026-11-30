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
import CloudKit
import Foundation

public enum CloudChangeClient: String, CaseIterable, Sendable {
  /// `phoneAlerts` is the phone's visible notification for a new decision, result or stopped task; the others are silent change hints.
  case phone, mac, phoneAlerts

  var subscriptionID: String {
    switch self {
    case .phone: "io.github.shifting-labs.shifting.iphone.documents.v1"
    case .mac: "io.github.shifting-labs.shifting.companion-helper.documents.v1"
    case .phoneAlerts: PhoneAlerts.subscriptionID
    }
  }

  /// `alerts` are the kinds a phone's alert subscription fires for; it needs at least one.
  func subscription(alerts: Set<PhoneAlerts.Kind> = PhoneAlerts.enabledKinds()) -> CKSubscription {
    if self == .phoneAlerts {
      let value = CKQuerySubscription(recordType: PhoneAlerts.recordType, predicate: PhoneAlerts.predicate(alerts), subscriptionID: subscriptionID,
                                      options: [.firesOnRecordCreation])
      value.zoneID = ProbeRecords.zoneID
      let notification = CKSubscription.NotificationInfo()
      // The record's title names only the Mac and the kind: a locked phone's notification never carries a decision's content.
      notification.alertLocalizationKey = "%@"
      notification.alertLocalizationArgs = ["title"]
      notification.soundName = "default"
      // Arrival also wakes the app to fetch the Mac's snapshot, so a tap opens what the alert names at once.
      notification.shouldSendContentAvailable = true
      // An unlocked phone's notification service adds the verdict from the Mac's signed status; the long-press shows the rest.
      notification.shouldSendMutableContent = true
      notification.category = AlertContent.category
      value.notificationInfo = notification
      return value
    }
    let value = CKRecordZoneSubscription(zoneID: ProbeRecords.zoneID, subscriptionID: subscriptionID)
    value.recordType = DocumentRecords.recordType
    let notification = CKSubscription.NotificationInfo()
    notification.shouldSendContentAvailable = true
    value.notificationInfo = notification
    return value
  }

  func matches(_ value: CKSubscription, alerts: Set<PhoneAlerts.Kind> = PhoneAlerts.enabledKinds()) -> Bool {
    if self == .phoneAlerts {
      guard let query = value as? CKQuerySubscription, let info = query.notificationInfo else { return false }
      return query.subscriptionID == subscriptionID && query.zoneID == ProbeRecords.zoneID && query.recordType == PhoneAlerts.recordType
        && query.predicate.predicateFormat == PhoneAlerts.predicate(alerts).predicateFormat && query.querySubscriptionOptions == [.firesOnRecordCreation]
        && info.alertBody == nil && info.alertLocalizationKey == "%@" && info.alertLocalizationArgs == ["title"] && info.soundName == "default"
        && info.shouldSendContentAvailable && (info.desiredKeys?.isEmpty ?? true) && !info.shouldBadge && info.shouldSendMutableContent
        && info.category == AlertContent.category
    }
    guard let zone = value as? CKRecordZoneSubscription, let info = zone.notificationInfo else { return false }
    let alerts = [info.alertBody, info.alertLocalizationKey, info.alertActionLocalizationKey, info.alertLaunchImage,
                  info.title, info.titleLocalizationKey, info.subtitle, info.subtitleLocalizationKey, info.soundName, info.category, info.collapseIDKey]
    return zone.subscriptionID == subscriptionID && zone.zoneID == ProbeRecords.zoneID
      && zone.recordType == DocumentRecords.recordType && info.shouldSendContentAvailable
      && (info.desiredKeys?.isEmpty ?? true) && alerts.allSatisfy { $0 == nil }
      && (info.alertLocalizationArgs?.isEmpty ?? true) && (info.titleLocalizationArgs?.isEmpty ?? true)
      && (info.subtitleLocalizationArgs?.isEmpty ?? true)
      && !info.shouldBadge && !info.shouldSendMutableContent
  }
}

public extension CloudKitConnection {
  func ensureChangeSubscription(accountScope: String, client: CloudChangeClient) async throws {
    do {
      let account = try await boundAccount(accountScope)
      guard !subscriptions.isVerified(scope: accountScope, client: client) else { return }
      let key = CloudSubscriptionState.key(scope: accountScope, client: client)
      guard subscriptionsChecking.insert(key).inserted else { throw CloudKitConnectionError.busy }
      defer { subscriptionsChecking.remove(key) }
      try await ensureZone(account: account)
      if client == .phoneAlerts, PhoneAlerts.enabledKinds().isEmpty {
        // Every kind is off: no subscription is the only one that never fires.
        do {
          _ = try await database.modifySubscriptions(saving: [], deleting: [client.subscriptionID])
        } catch let error as CKError where error.code == .unknownItem {}
        try await verifyAccount(account)
        subscriptions.verified(scope: accountScope, client: client)
        return
      }
      if subscriptions.wasCreated(scope: accountScope, client: client) {
        do {
          let existing = try await database.subscription(for: client.subscriptionID)
          try await verifyAccount(account)
          if client.matches(existing) {
            subscriptions.verified(scope: accountScope, client: client)
            return
          }
        } catch let error as CKError where error.code == .unknownItem {}
      }
      try await verifyAccount(account)
      let result = try await database.modifySubscriptions(saving: [client.subscription()], deleting: [])
      guard result.saveResults.count == 1, result.deleteResults.isEmpty,
            let saved = result.saveResults[client.subscriptionID], try client.matches(saved.get())
      else {
        throw CloudKitConnectionError.invalidCloudData
      }
      try await verifyAccount(account)
      subscriptions.verified(scope: accountScope, client: client)
    } catch { throw safeError(error) }
  }

  nonisolated static func acceptsChangeNotification(_ userInfo: [AnyHashable: Any], client: CloudChangeClient) -> Bool {
    changeNotificationRefusal(userInfo, client: client) == nil
  }

  /// Nil when the push is a change for `client`; otherwise every check it failed, for the log, in fixed words and never a value it carries.
  nonisolated static func changeNotificationRefusal(_ userInfo: [AnyHashable: Any], client: CloudChangeClient) -> String? {
    guard let notification = CKNotification(fromRemoteNotificationDictionary: userInfo) else { return "not from iCloud" }
    guard let change = notification as? CKRecordZoneNotification else {
      return "type: \(notification is CKQueryNotification ? "query" : "other")"
    }
    return changeRefusal(container: change.containerIdentifier, subscription: change.subscriptionID,
                         zone: change.recordZoneID, database: change.databaseScope, client: client)
  }
}

extension CloudKitConnection {
  nonisolated static func changeRefusal(container: String?, subscription: String?, zone: CKRecordZone.ID?,
                                        database: CKDatabase.Scope, client: CloudChangeClient) -> String?
  {
    // Private-zone ownership is rechecked through the current account before fetching any data.
    var failed: [String] = []
    if container != containerIdentifier {
      failed.append("container")
    }
    if subscription != client.subscriptionID {
      let known = CloudChangeClient.allCases.first { $0.subscriptionID == subscription }?.rawValue
      failed.append("subscription: \(known ?? (subscription == nil ? "none" : "other"))")
    }
    if database != .private {
      failed.append("database")
    }
    if zone?.zoneName != ProbeRecords.zoneID.zoneName {
      failed.append("zone")
    }
    return failed.isEmpty ? nil : failed.joined(separator: ", ")
  }
}

struct CloudSubscriptionState {
  let defaults: UserDefaults
  private var checked: Set<String> = []

  init(defaults: UserDefaults = .standard) {
    self.defaults = defaults
  }

  static func key(scope: String, client: CloudChangeClient) -> String {
    "cloudSubscription.\(scope).\(client.subscriptionID)"
  }

  func wasCreated(scope: String, client: CloudChangeClient) -> Bool {
    defaults.bool(forKey: Self.key(scope: scope, client: client))
  }

  func isVerified(scope: String, client: CloudChangeClient) -> Bool {
    checked.contains(Self.key(scope: scope, client: client))
  }

  mutating func verified(scope: String, client: CloudChangeClient) {
    let key = Self.key(scope: scope, client: client)
    defaults.set(true, forKey: key)
    checked.insert(key)
  }

  mutating func forget(scope: String, client: CloudChangeClient) {
    let key = Self.key(scope: scope, client: client)
    defaults.removeObject(forKey: key)
    checked.remove(key)
  }

  mutating func invalidate(scope: String) {
    for client in CloudChangeClient.allCases {
      let key = Self.key(scope: scope, client: client)
      defaults.removeObject(forKey: key)
      checked.remove(key)
    }
  }
}
