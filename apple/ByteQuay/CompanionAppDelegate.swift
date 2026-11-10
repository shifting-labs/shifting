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
import ByteQuaySync
import CloudKit
import Combine
import UIKit

@MainActor
final class CompanionAppDelegate: NSObject, UIApplicationDelegate {
  let store: AppStore
  let sync: CompanionSyncService
  let connection: CloudConnectionService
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
    super.init()
  }

  lazy var background = CompanionBackgroundRefresh { [weak self] in
    guard let self else { return .noData }
    return await sync.refresh(store: store, receiveOnly: true)
  }

  private var accountChanges: AnyCancellable?

  func application(_ application: UIApplication, didFinishLaunchingWithOptions _: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
    if sync.isEnabled, !isAssistantFixture {
      application.registerForRemoteNotifications()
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
  }

  func application(_: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any],
                   fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void)
  {
    guard sync.isEnabled, !store.isPreview, CloudKitConnection.acceptsChangeNotification(userInfo, client: .phone) else {
      completionHandler(.noData)
      return
    }
    background.receive(completion: completionHandler)
  }

  func applicationProtectedDataDidBecomeAvailable(_: UIApplication) {
    guard sync.isEnabled, !store.isPreview, background.needsRefresh else { return }
    background.receive { _ in }
  }
}
