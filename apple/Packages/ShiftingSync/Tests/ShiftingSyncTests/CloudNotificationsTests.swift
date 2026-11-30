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
@testable import ShiftingSync
import Testing

@Test func changeSubscriptionsAreStableSilentAndCarryNoDocumentFields() throws {
  for client in [CloudChangeClient.phone, .mac] {
    let subscription = try #require(client.subscription() as? CKRecordZoneSubscription)
    #expect(client.matches(subscription))
    #expect(subscription.recordType == "ShiftingDocument")
    #expect(subscription.zoneID == ProbeRecords.zoneID)
    #expect(subscription.subscriptionID == client.subscription().subscriptionID)
    #expect(subscription.notificationInfo?.shouldSendContentAvailable == true)
    #expect(subscription.notificationInfo?.desiredKeys?.isEmpty ?? true)
    #expect(subscription.notificationInfo?.soundName == nil)
  }
  #expect(CloudChangeClient.phone.subscriptionID != CloudChangeClient.mac.subscriptionID)
}

@Test func alertSubscriptionShowsTheRecordTitleForTheEnabledKinds() throws {
  let kinds: Set<PhoneAlerts.Kind> = [.decision, .result]
  let subscription = try #require(CloudChangeClient.phoneAlerts.subscription(alerts: kinds) as? CKQuerySubscription)
  #expect(CloudChangeClient.phoneAlerts.matches(subscription, alerts: kinds))
  #expect(!CloudChangeClient.phoneAlerts.matches(subscription, alerts: [.decision]))
  #expect(subscription.recordType == "ShiftingAlert" && subscription.zoneID == ProbeRecords.zoneID)
  #expect(subscription.querySubscriptionOptions == [.firesOnRecordCreation])
  #expect(subscription.predicate.predicateFormat == NSPredicate(format: "kind IN %@", ["decision", "result"]).predicateFormat)
  let info = try #require(subscription.notificationInfo)
  #expect(info.alertBody == nil && info.alertLocalizationKey == "%@" && info.alertLocalizationArgs == ["title"] && info.soundName == "default")
  // Arrival wakes the app to fetch the snapshot; an alert-only subscription saved before is replaced.
  #expect(info.shouldSendContentAvailable && (info.desiredKeys?.isEmpty ?? true))
  #expect(Set(CloudChangeClient.allCases.map(\.subscriptionID)).count == CloudChangeClient.allCases.count)
  info.shouldSendContentAvailable = false
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.phoneAlerts.matches(subscription, alerts: kinds))
  info.shouldSendContentAvailable = true
  info.desiredKeys = ["expiresAt"]
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.phoneAlerts.matches(subscription, alerts: kinds))
  // The notification service may add the verdict, and the long-press its category's view; one saved without them is replaced.
  info.desiredKeys = nil
  #expect(info.shouldSendMutableContent && info.category == AlertContent.category)
  info.shouldSendMutableContent = false
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.phoneAlerts.matches(subscription, alerts: kinds))
  #expect(!CloudChangeClient.phoneAlerts.matches(CloudChangeClient.phone.subscription(), alerts: kinds))
  #expect(!CloudChangeClient.phone.matches(CloudChangeClient.phoneAlerts.subscription(alerts: kinds)))
}

@Test func subscriptionValidationRejectsPayloadAlertsAndOtherRecordTypes() throws {
  let subscription = try #require(CloudChangeClient.phone.subscription() as? CKRecordZoneSubscription)
  let info = CKSubscription.NotificationInfo()
  info.shouldSendContentAvailable = true
  info.desiredKeys = ["payload"]
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.phone.matches(subscription))
  info.desiredKeys = nil
  info.alertLocalizationKey = "Unexpected alert"
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.phone.matches(subscription))
  info.alertLocalizationKey = nil
  subscription.notificationInfo = info
  subscription.recordType = "OtherRecord"
  #expect(!CloudChangeClient.phone.matches(subscription))
}

@Test func pushHintsRequireTheExpectedContainerPrivateZoneAndClientSubscription() {
  let container = CloudKitConnection.containerIdentifier
  let subscription = CloudChangeClient.phone.subscriptionID
  #expect(CloudKitConnection.changeRefusal(container: container, subscription: subscription,
                                           zone: ProbeRecords.zoneID, database: .private, client: .phone) == nil)
  #expect(CloudKitConnection.changeRefusal(container: "iCloud.com.example.other", subscription: subscription,
                                           zone: ProbeRecords.zoneID, database: .private, client: .phone) == "container")
  #expect(CloudKitConnection.changeRefusal(container: container, subscription: subscription,
                                           zone: ProbeRecords.zoneID, database: .public, client: .phone) == "database")
  #expect(CloudKitConnection.changeRefusal(container: container, subscription: subscription,
                                           zone: CKRecordZone.ID(zoneName: "OtherZone"), database: .private, client: .phone) == "zone")
  #expect(CloudKitConnection.changeRefusal(container: container, subscription: subscription,
                                           zone: ProbeRecords.zoneID, database: .private, client: .mac) == "subscription: phone")
  #expect(!CloudKitConnection.acceptsChangeNotification([:], client: .phone))
  #expect(!CloudKitConnection.acceptsChangeNotification(["aps": ["content-available": 1]], client: .phone))
}

/// The push CloudKit sends for a zone subscription (`fet`) or a query subscription (`qry`), with `dbs` 1 for the private database.
private func push(_ kind: String = "fet", container: String = CloudKitConnection.containerIdentifier, subscription: String?,
                  zone: String = ProbeRecords.zoneID.zoneName, database: Int = 1) -> [AnyHashable: Any]
{
  var change: [String: Any] = ["dbs": database, "zid": zone, "zoid": CKCurrentUserDefaultName]
  change["sid"] = subscription
  if kind == "qry" {
    change["fo"] = 1
    change["rid"] = "private-record"
  }
  return ["aps": ["content-available": 1], "ck": ["ce": 2, "cid": container, "nid": UUID().uuidString, kind: change]]
}

/// The helper logs this, so it names only our own subscriptions and repeats nothing the push carries.
@Test func aRefusedPushNamesEveryCheckItFailedInFixedWords() {
  func refusal(_ userInfo: [AnyHashable: Any]) -> String? {
    CloudKitConnection.changeNotificationRefusal(userInfo, client: .mac)
  }
  #expect(refusal(push(subscription: CloudChangeClient.mac.subscriptionID)) == nil)
  #expect(CloudKitConnection.acceptsChangeNotification(push(subscription: CloudChangeClient.mac.subscriptionID), client: .mac))
  #expect(refusal(push(subscription: CloudChangeClient.phone.subscriptionID)) == "subscription: phone")
  #expect(!CloudKitConnection.acceptsChangeNotification(push(subscription: CloudChangeClient.phone.subscriptionID), client: .mac))
  #expect(refusal(push(subscription: CloudChangeClient.phoneAlerts.subscriptionID)) == "subscription: phoneAlerts")
  #expect(refusal(push("qry", subscription: CloudChangeClient.phoneAlerts.subscriptionID)) == "type: query")
  #expect(refusal(push(subscription: nil)) == "subscription: none")
  #expect(refusal(push(subscription: CloudChangeClient.mac.subscriptionID, database: 2)) == "database")
  #expect(refusal(push(container: "iCloud.com.example.private", subscription: "private-subscription", zone: "private-zone"))
    == "container, subscription: other, zone")
  #expect(refusal([:]) == "not from iCloud")
}

@Test func subscriptionMarkersSurviveRestartAndResetOnlyTheRecreatedAccountZone() throws {
  let suite = "Shifting.CloudSubscriptionTests.\(UUID().uuidString)"
  let defaults = try #require(UserDefaults(suiteName: suite))
  defer { defaults.removePersistentDomain(forName: suite) }
  let development = try PairingAccount.scope(containerIdentifier: CloudKitConnection.containerIdentifier,
                                             environment: "Development", userRecordName: "synthetic-user")
  let production = try PairingAccount.scope(containerIdentifier: CloudKitConnection.containerIdentifier,
                                            environment: "Production", userRecordName: "synthetic-user")
  var state = CloudSubscriptionState(defaults: defaults)
  state.verified(scope: development, client: .phone)
  state.verified(scope: development, client: .mac)
  state.verified(scope: production, client: .phone)
  #expect(state.isVerified(scope: development, client: .phone))
  let restarted = CloudSubscriptionState(defaults: defaults)
  #expect(restarted.wasCreated(scope: development, client: .phone))
  #expect(!restarted.isVerified(scope: development, client: .phone))
  state.invalidate(scope: development)
  #expect(!state.wasCreated(scope: development, client: .phone))
  #expect(!state.wasCreated(scope: development, client: .mac))
  #expect(!state.isVerified(scope: development, client: .phone))
  #expect(state.wasCreated(scope: production, client: .phone))
}

@Test func refusedRecordsAreNamedInsteadOfReportedAsAConnectionFailure() {
  let id = CKRecord.ID(recordName: "document", zoneID: ProbeRecords.zoneID)
  let partial = CKError(.partialFailure, userInfo: [CKPartialErrorsByItemIDKey: [id: CKError(.invalidArguments)]])
  for error in [CKError(.invalidArguments), CKError(.serverRejectedRequest), partial] {
    #expect(CloudKitConnection.sanitizedError(error) as? CloudKitConnectionError == .recordRejected)
  }
  #expect(CloudKitConnection.sanitizedError(CKError(.networkFailure)) as? CloudKitConnectionError == .connectionFailed)
  #expect(CloudKitConnectionError.recordRejected.errorDescription?.contains("CloudKit Console") == true)
}

/// An expired sign-in renews only in Settings, so it isn't reported as a wait like a busy or rate-limited iCloud.
@Test func anExpiredSignInSaysToSignInAgainInsteadOfToWait() {
  #expect(CloudKitConnection.sanitizedError(CKError(.accountTemporarilyUnavailable)) as? CloudKitConnectionError == .signInNeeded)
  for code in [CKError.Code.serviceUnavailable, .requestRateLimited, .zoneBusy] {
    #expect(CloudKitConnection.sanitizedError(CKError(code)) as? CloudKitConnectionError == .temporarilyUnavailable)
  }
  #expect(CloudKitConnectionError.signInNeeded.errorDescription?.contains("Settings") == true)
}
