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
// swiftformat:options --ifdef no-indent
#if canImport(CloudKit)
import CloudKit
import Foundation
@testable import ShiftingSync
import Testing

private let mac = UUID(uuidString: "6E8F1D6A-2B41-4C1D-9C0E-3F5A7B9D1E20")!

@Test func eachZoneHasOneStableSilentSubscriptionThatCarriesNoDocumentFields() throws {
  for client in [CloudChangeClient.inbox(mac), .outbox(mac)] {
    let subscription = try #require(client.subscription() as? CKRecordZoneSubscription)
    #expect(client.matches(subscription))
    #expect(subscription.recordType == "ShiftingDocument")
    #expect(subscription.zoneID == client.zone.id)
    #expect(subscription.subscriptionID == client.subscription().subscriptionID)
    #expect(subscription.notificationInfo?.shouldSendContentAvailable == true)
    #expect(subscription.notificationInfo?.desiredKeys?.isEmpty ?? true)
    #expect(subscription.notificationInfo?.soundName == nil)
    // Another Mac's zone of the same kind is a different subscription.
    #expect(!CloudChangeClient.inbox(UUID()).matches(subscription) && !CloudChangeClient.outbox(UUID()).matches(subscription))
  }
  // Both apps save under these names, so neither makes a second one.
  #expect(CloudChangeClient.inbox(mac).subscriptionID == "io.github.shifting-labs.shifting.inbox-6e8f1d6a-2b41-4c1d-9c0e-3f5a7b9d1e20.v1")
  #expect(CloudChangeClient.outbox(mac).subscriptionID == "io.github.shifting-labs.shifting.outbox-6e8f1d6a-2b41-4c1d-9c0e-3f5a7b9d1e20.v1")
}

@Test func zoneNamesRoundTripAndOthersAreNotOurs() {
  for zone in [CloudZone.shared, .inbox(mac), .outbox(mac)] {
    #expect(CloudZone(name: zone.name) == zone)
  }
  #expect(CloudZone(name: "inbox-6E8F1D6A-2B41-4C1D-9C0E-3F5A7B9D1E20") == nil)
  #expect(CloudZone(name: "inbox-") == nil && CloudZone(name: "outbox-not-a-mac") == nil && CloudZone(name: "OtherZone") == nil)
  // What a phone sends a Mac goes to its inbox, what the Mac answers to its outbox, and pairing to the shared zone.
  #expect(CloudDocument.Kind.remoteRequest.zone(mac) == .inbox(mac) && CloudDocument.Kind.readInterest.zone(mac) == .inbox(mac))
  for kind in [CloudDocument.Kind.remoteReceipt, .readProjection, .macSnapshot, .pairingGrant, .sourceCheckpoint, .sourceDeletion, .remoteServer] {
    #expect(kind.zone(mac) == .outbox(mac))
  }
  for kind in [CloudDocument.Kind.pairingOffer, .pairingExchange, .pairingResponse, .pairingClaim] {
    #expect(kind.zone(mac) == .shared)
  }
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
  #expect(Set([CloudChangeClient.phoneAlerts, .inbox(mac), .outbox(mac)].map(\.subscriptionID)).count == 3)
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
  #expect(!CloudChangeClient.phoneAlerts.matches(CloudChangeClient.outbox(mac).subscription(), alerts: kinds))
  #expect(!CloudChangeClient.outbox(mac).matches(CloudChangeClient.phoneAlerts.subscription(alerts: kinds)))
}

@Test func subscriptionValidationRejectsPayloadAlertsAndOtherRecordTypes() throws {
  let subscription = try #require(CloudChangeClient.outbox(mac).subscription() as? CKRecordZoneSubscription)
  let info = CKSubscription.NotificationInfo()
  info.shouldSendContentAvailable = true
  info.desiredKeys = ["payload"]
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.outbox(mac).matches(subscription))
  info.desiredKeys = nil
  info.alertLocalizationKey = "Unexpected alert"
  subscription.notificationInfo = info
  #expect(!CloudChangeClient.outbox(mac).matches(subscription))
  info.alertLocalizationKey = nil
  subscription.notificationInfo = info
  subscription.recordType = "OtherRecord"
  #expect(!CloudChangeClient.outbox(mac).matches(subscription))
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

/// Every device of the account gets every push, so the zone it names says whose it is.
@Test(arguments: [CloudChangeClient.inbox(mac), .outbox(mac)])
func aZonesPushNamesThatZone(client: CloudChangeClient) {
  let push = CloudKitConnection.changePush(push(subscription: client.subscriptionID, zone: client.zone.name))
  #expect(push == .change(client) && push.isChange)
}

/// The Mac's helper logs this, so it names only our own subscriptions and repeats nothing the push carries.
@Test func anyOtherPushIsRefusedWithEveryCheckItFailedInFixedWords() {
  func refusal(_ userInfo: [AnyHashable: Any]) -> String? {
    guard case let .refused(checks) = CloudKitConnection.changePush(userInfo) else { return nil }
    return checks
  }
  for client in [CloudChangeClient.inbox(mac), .outbox(mac)] {
    let subscription = client.subscriptionID
    let zone = client.zone.name
    #expect(refusal(push(container: "iCloud.com.example.other", subscription: subscription, zone: zone)) == "container")
    #expect(refusal(push(subscription: subscription, zone: zone, database: 2)) == "database")
    #expect(refusal(push(subscription: subscription, zone: "OtherZone")) == "zone")
    #expect(refusal(push("qry", subscription: subscription, zone: zone)) == "type: query")
    #expect(refusal(push(subscription: nil, zone: zone)) == "subscription: none")
    #expect(refusal(push(subscription: "", zone: zone)) == "subscription: other")
    #expect(refusal(push(subscription: subscription + ".other", zone: zone)) == "subscription: other")
  }
  // Another Mac's inbox subscription can't stand in for this zone's.
  #expect(refusal(push(subscription: CloudChangeClient.inbox(UUID()).subscriptionID, zone: CloudZone.inbox(mac).name)) == "subscription: other")
  // An alert is shown by its own path, and the shared zone holds nothing a change push wakes anyone for.
  #expect(refusal(push(subscription: CloudChangeClient.phoneAlerts.subscriptionID)) == "zone")
  #expect(refusal(push("qry", subscription: CloudChangeClient.phoneAlerts.subscriptionID)) == "type: query")
  #expect(refusal(push(container: "iCloud.com.example.private", subscription: "private-subscription", zone: "private-zone"))
    == "container, zone")
  #expect(refusal([:]) == "not from iCloud")
  #expect(refusal(["aps": ["content-available": 1]]) == "not from iCloud")
  #expect(!CloudKitConnection.changePush(push(subscription: nil, zone: CloudZone.inbox(mac).name)).isChange)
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
  state.verified(scope: development, client: .outbox(mac))
  state.verified(scope: development, client: .inbox(mac))
  state.verified(scope: production, client: .outbox(mac))
  #expect(state.isVerified(scope: development, client: .outbox(mac)))
  let restarted = CloudSubscriptionState(defaults: defaults)
  #expect(restarted.wasCreated(scope: development, client: .outbox(mac)))
  #expect(!restarted.isVerified(scope: development, client: .outbox(mac)))
  state.invalidate(scope: development)
  #expect(!state.wasCreated(scope: development, client: .outbox(mac)))
  #expect(!state.wasCreated(scope: development, client: .inbox(mac)))
  #expect(!state.isVerified(scope: development, client: .outbox(mac)))
  #expect(state.wasCreated(scope: production, client: .outbox(mac)))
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
#endif
