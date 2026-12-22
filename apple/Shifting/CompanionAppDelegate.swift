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
import Combine
import ShiftingSync
import UIKit
import UserNotifications

@MainActor
final class CompanionAppDelegate: NSObject, UIApplicationDelegate {
  let store: AppStore
  let sync: CompanionSyncService
  let connection: CloudConnectionService
  let chats: Chats
  #if DEBUG
    let assistantFixture: AssistantUIFixture?
  #endif

  override init() {
    #if DEBUG
      let fixture = AssistantUIFixture.requested()
      assistantFixture = fixture
      store = fixture?.store ?? AppStore()
      sync = fixture?.sync ?? CompanionSyncService()
      connection = fixture == nil ? CloudConnectionService() : CloudConnectionService(isEnabled: false, probeID: UUID())
    #else
      store = AppStore()
      sync = CompanionSyncService()
      connection = CloudConnectionService()
    #endif
    chats = Chats(server: sync.server)
    super.init()
    #if DEBUG
      // Screenshots and design comparisons start in "Explore with sample data".
      SampleData.fixtureBoard = HomeFixture.board ?? (HomeFixture.catalog != nil ? .first : nil)
      if ProcessInfo.processInfo.arguments.contains("--ui-sample") || SampleData.fixtureBoard != nil || TalkFixture.state != nil {
        sync.enterSample(store: store)
      }
    #endif
  }

  /// For tests, which supply their own service.
  init(store: AppStore, sync: CompanionSyncService, connection: CloudConnectionService) {
    #if DEBUG
      assistantFixture = nil
    #endif
    self.store = store
    self.sync = sync
    self.connection = connection
    chats = Chats(server: sync.server)
    super.init()
  }

  /// Alerts whose task reads the running or next push refresh loads once it has read their Macs.
  private var arrivedAlerts: [(macID: UUID, alertID: String)] = []

  lazy var background = CompanionBackgroundRefresh { [weak self] end in
    guard let self else { return .noData }
    let result = await sync.refreshAfterCurrent(store: store)
    let alerts = arrivedAlerts
    arrivedAlerts = []
    // A read is signed with this iPhone's key, which opens only while the phone is unlocked; a locked phone's card reads on the tap.
    if UIApplication.shared.isProtectedDataAvailable {
      // Before the wake's time is up, so it reports what the refresh found.
      await sync.loadAlertReads(alerts, store: store, until: end - .seconds(3))
    }
    return result
  }

  private var accountChanges: AnyCancellable?
  private var windowKeys: AnyCancellable?

  func application(_ application: UIApplication, didFinishLaunchingWithOptions _: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
    // The app's window becomes key before SwiftUI first draws in it.
    windowKeys = NotificationCenter.default.publisher(for: UIWindow.didBecomeKeyNotification).sink { note in
      MainActor.assumeIsolated {
        if let window = note.object as? UIWindow {
          Appearance.saved.shown.put(on: window)
        }
      }
    }
    if sync.isEnabled, !isAssistantFixture {
      sync.showSaved(store: store, phone: try? DeviceIdentityStore(role: .phone).loadPublicIdentity())
      application.registerForRemoteNotifications()
      UNUserNotificationCenter.current().delegate = self
      // The long-press view sets its own actions; this is the category it shows for.
      UNUserNotificationCenter.current().setNotificationCategories([UNNotificationCategory(identifier: AlertContent.category, actions: [], intentIdentifiers: [])])
    }
    accountChanges = NotificationCenter.default.publisher(for: .CKAccountChanged)
      .receive(on: DispatchQueue.main).sink { [weak self] _ in
        MainActor.assumeIsolated {
          self?.accountChanged()
        }
      }
    return true
  }

  private var isAssistantFixture: Bool {
    #if DEBUG
      assistantFixture != nil
    #else
      false
    #endif
  }

  private func accountChanged() {
    background.cancel()
    connection.accountChanged()
    sync.accountChanged(store: store)
    // Checked again now rather than on the next minute's refresh, since nothing is read or sent until then.
    if sync.isEnabled, !store.isPreview {
      background.receive { _ in }
    }
  }

  /// iOS registered this app for pushes, for iCloud's and a Remote server's alike.
  func application(_: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
    sync.server.adopt(deviceToken: deviceToken)
  }

  func application(_: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any],
                   fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void)
  {
    // An alert's arrival also wakes the app, which fetches the Mac it names first and then the alert's task, so a tap shows its card at once.
    let alert = PhoneAlerts.alert(fromNotification: userInfo)
    // A Mac's outbox changed: its answers come first. Pushes for a Mac's inbox are other phones' work for that Mac.
    let outbox: UUID? = if case let .change(.outbox(mac)) = CloudKitConnection.changePush(userInfo) {
      mac
    } else {
      nil
    }
    guard sync.isEnabled, !store.isPreview, alert != nil || outbox != nil else {
      completionHandler(.noData)
      return
    }
    // While the app is open and every Mac is on the link, the link already brought what iCloud announces; the app's own
    // refresh covers the rest.
    if alert == nil, UIApplication.shared.applicationState == .active, sync.refreshesLessOften {
      completionHandler(.noData)
      return
    }
    if let alert {
      sync.urgentMacID = alert.macID
      arrivedAlerts.append(alert)
    } else if let outbox {
      sync.urgentMacID = outbox
    }
    background.receive(isChange: alert == nil, completion: completionHandler)
  }

  func applicationProtectedDataDidBecomeAvailable(_: UIApplication) {
    guard sync.isEnabled, !store.isPreview, background.needsRefresh else { return }
    background.receive { _ in }
  }

  /// Decision alerts are asked for once a Mac is paired, so the request has a reason the person can see.
  var asksForDecisionAlerts: Bool {
    sync.isEnabled && !isAssistantFixture
  }

  private func open(alert: String, macID: UUID) {
    guard !store.isPreview else { return }
    store.selectedMacID = macID
    store.openAlert = alert
    // Not here yet, as when the app was open or its wake was skipped: that Mac is read first, now or after the running refresh,
    // then the alert's task.
    if sync.snapshots[macID].flatMap({ PhoneAlerts.task(alertID: alert, in: $0.snapshot) }) == nil {
      sync.urgentMacID = macID
      arrivedAlerts.append((macID, alert))
      background.receive { _ in }
    }
  }
}

extension CompanionAppDelegate: UNUserNotificationCenterDelegate {
  nonisolated func userNotificationCenter(_: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
    let userInfo = notification.request.content.userInfo
    return PhoneAlerts.macID(fromNotification: userInfo) == nil && Chats.conversation(fromNotification: userInfo) == nil ? [] : [.banner, .list, .sound]
  }

  /// UIKit aborts when a tap's completion runs off the main thread, which the async form of this method does; so both steps run there.
  nonisolated func userNotificationCenter(_: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                          withCompletionHandler completionHandler: @escaping () -> Void)
  {
    let userInfo = response.notification.request.content.userInfo
    let alert = PhoneAlerts.alert(fromNotification: userInfo)
    let chat = Chats.conversation(fromNotification: userInfo)
    // The long-press's recommended answer, or a reminder's Snooze, which iOS let through only once the phone was unlocked.
    let content = (userInfo[AlertContent.userInfoKey] as? String).flatMap { Data(base64Encoded: $0) }.flatMap { try? JSONDecoder().decode(AlertContent.self, from: $0) }
    let answer = [AlertContent.answerAction, AlertContent.secondaryAction].contains(response.actionIdentifier) ? content : nil
    let chosen = response.actionIdentifier == AlertContent.secondaryAction ? answer?.secondary : answer?.option
    nonisolated(unsafe) let done = completionHandler
    Task { @MainActor in
      if let alert, let answer, let option = chosen {
        _ = await sync.send(.homeAction(card: answer.card, option: option.id), macID: alert.macID, store: store)
      } else if let alert {
        open(alert: alert.alertID, macID: alert.macID)
      } else if let chat {
        chats.open(notified: chat)
      }
      done()
    }
  }
}

enum DecisionAlertPermission {
  static func askIfNeeded() async {
    let center = UNUserNotificationCenter.current()
    guard await center.notificationSettings().authorizationStatus == .notDetermined else { return }
    _ = try? await center.requestAuthorization(options: [.alert, .sound])
  }

  static func isDenied() async -> Bool {
    await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .denied
  }
}
