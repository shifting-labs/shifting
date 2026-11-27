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
@testable import Shifting
import Foundation
import Testing
import UIKit

@MainActor
struct VoiceInputServiceTests {
  @Test func openingTheComposerDoesNotAskForPermission() {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver)
    #expect(service.phase == .idle)
    #expect(driver.speechRequests == 0)
    #expect(driver.microphoneRequests == 0)
    #expect(driver.starts == 0)
  }

  @Test func unsupportedRecognitionNeverRequestsPermissionOrFallsBack() async {
    let driver = VoiceDriverStub()
    driver.supported = false
    let service = VoiceInputService(driver: driver)
    await service.start { _ in Issue.record("Unsupported recognition produced a draft") }
    #expect(service.phase == .unavailable)
    #expect(driver.speechRequests == 0)
    #expect(driver.microphoneRequests == 0)
    #expect(driver.starts == 0)
  }

  @Test(arguments: [true, false])
  func deniedPermissionsNeverOpenTheMicrophone(speechDenied: Bool) async {
    let driver = VoiceDriverStub()
    driver.speechAllowed = !speechDenied
    driver.microphoneAllowed = false
    let service = VoiceInputService(driver: driver)
    await service.start { _ in Issue.record("Denied permission produced a draft") }
    #expect(service.phase == .unavailable)
    #expect(driver.microphoneRequests == (speechDenied ? 0 : 1))
    #expect(driver.starts == 0)
  }

  @Test func onlyFinalTextBecomesADraftAndItIsDeliveredOnce() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver)
    var drafts: [String] = []
    await service.start { drafts.append($0) }
    let receive = driver.receive
    receive?(.transcript("Check the", isFinal: false))
    #expect(service.phase == .listening)
    #expect(service.interimText == "Check the")
    #expect(drafts.isEmpty)
    service.finish()
    #expect(driver.finishes == 1)
    #expect(service.phase == .finishing)
    receive?(.transcript(" Check the build. ", isFinal: true))
    #expect(drafts == ["Check the build."])
    #expect(service.phase == .idle)
    #expect(service.interimText.isEmpty)
    receive?(.transcript("Repeated result", isFinal: true))
    #expect(drafts == ["Check the build."])
  }

  @Test func cancellationDropsPartialsAndCannotAppendToANewDestination() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver)
    var oldDrafts: [String] = []
    var newDrafts: [String] = []
    await service.start { oldDrafts.append($0) }
    let old = driver.receive
    old?(.transcript("Private partial", isFinal: false))
    service.cancel()
    #expect(service.interimText.isEmpty)
    await service.start { newDrafts.append($0) }
    old?(.transcript("Stale final", isFinal: true))
    #expect(oldDrafts.isEmpty)
    #expect(newDrafts.isEmpty)
    #expect(service.phase == .listening)
    driver.receive?(.transcript("Current destination", isFinal: true))
    #expect(newDrafts == ["Current destination"])
  }

  @Test func backgroundingStopsCaptureAndDiscardsText() async {
    let driver = VoiceDriverStub()
    let notifications = NotificationCenter()
    let service = VoiceInputService(driver: driver, notifications: notifications)
    var drafts: [String] = []
    await service.start { drafts.append($0) }
    driver.receive?(.transcript("Incomplete speech", isFinal: false))
    notifications.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    for _ in 0 ..< 100 where service.isActive {
      await Task.yield()
    }
    #expect(service.phase == .idle)
    #expect(service.interimText.isEmpty)
    #expect(drafts.isEmpty)
    #expect(driver.cancels >= 2)
  }

  @Test(arguments: [true, false])
  func cancellationDuringSpeechPermissionDoesNotRequestMicrophonePermission(cancelService: Bool) async {
    let driver = VoiceDriverStub()
    driver.holdSpeechPermission = true
    let service = VoiceInputService(driver: driver)
    let start = Task { await service.start { _ in Issue.record("Cancelled permission produced a draft") } }
    for _ in 0 ..< 100 where driver.permission == nil {
      await Task.yield()
    }
    if cancelService {
      service.cancel()
    } else {
      start.cancel()
    }
    driver.permission?.resume(returning: true)
    await start.value
    #expect(driver.microphoneRequests == 0)
    #expect(driver.starts == 0)
    #expect(service.phase == .idle)
  }

  @Test func failedAudioStartupReleasesCaptureAndKeepsTheErrorPrivate() async {
    let driver = VoiceDriverStub()
    driver.failStart = true
    let service = VoiceInputService(driver: driver)
    await service.start { _ in Issue.record("Failed startup produced a draft") }
    #expect(service.phase == .failed)
    #expect(driver.cancels >= 2)
    #expect(service.message?.contains("private-audio-route") == false)
  }

  @Test func failedAndOversizedRecognitionNeverPublishesPartials() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver)
    var drafts: [String] = []
    await service.start { drafts.append($0) }
    driver.receive?(.transcript(String(repeating: "a", count: 16385), isFinal: true))
    #expect(service.phase == .failed)
    #expect(service.interimText.isEmpty)
    await service.start { drafts.append($0) }
    driver.receive?(.transcript("Partial", isFinal: false))
    driver.receive?(.failed)
    #expect(service.phase == .failed)
    #expect(service.interimText.isEmpty)
    #expect(drafts.isEmpty)
  }
}

@MainActor
private final class VoiceDriverStub: VoiceInputDriver {
  var supported = true
  var speechAllowed = true
  var microphoneAllowed = true
  var holdSpeechPermission = false
  var failStart = false
  var permission: CheckedContinuation<Bool, Never>?
  var speechRequests = 0
  var microphoneRequests = 0
  var starts = 0
  var finishes = 0
  var cancels = 0
  var receive: (@MainActor @Sendable (VoiceRecognitionEvent) -> Void)?

  func supportsOnDevice(locale _: Locale) -> Bool {
    supported
  }

  func speechPermission() async -> Bool {
    speechRequests += 1
    if holdSpeechPermission {
      return await withCheckedContinuation { permission = $0 }
    }
    return speechAllowed
  }

  func microphonePermission() async -> Bool {
    microphoneRequests += 1; return microphoneAllowed
  }

  func start(locale _: Locale, receive: @escaping @MainActor @Sendable (VoiceRecognitionEvent) -> Void) throws {
    starts += 1
    if failStart {
      throw NSError(domain: "private-audio-route", code: 1)
    }
    self.receive = receive
  }

  func finish() {
    finishes += 1
  }

  func cancel() {
    cancels += 1
  }
}
