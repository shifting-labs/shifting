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
@testable import Shifting
import Testing
import UIKit

/// Each service here gets a still clock: its start and finish limits are TalkTests' subject, and on a slow machine the real clock
/// would trip them in the middle of these tests.
@MainActor
struct VoiceInputServiceTests {
  @Test func openingTheComposerDoesNotAskForPermission() {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver, clock: StillClock())
    #expect(service.phase == .idle)
    #expect(driver.calls.isEmpty)
  }

  @Test func unsupportedRecognitionNeverRequestsPermissionOrFallsBack() async {
    let driver = VoiceDriverStub { $0.supported = false }
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    #expect(service.phase == .unavailable)
    #expect(endings == [.failed(service.message ?? "")])
    #expect(driver.calls.first == .prepare && !driver.calls.contains { ![.prepare, .cancel].contains($0) })
  }

  @Test(arguments: [true, false])
  func deniedPermissionsNeverOpenTheMicrophone(speechDenied: Bool) async {
    let driver = VoiceDriverStub { $0.speechAllowed = !speechDenied; $0.microphoneAllowed = false }
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    #expect(service.phase == .unavailable)
    #expect(endings == [.failed(service.message ?? "")])
    #expect(driver.count(.microphone) == (speechDenied ? 0 : 1))
    #expect(driver.count(.open) == 0)
  }

  @Test func onlyFinalTextBecomesADraftAndItIsDeliveredOnce() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    let receive = driver.receive
    receive?(.transcript("Check the", isFinal: false))
    #expect(service.phase == .listening)
    #expect(service.interimText == "Check the")
    #expect(endings.isEmpty)
    service.finish()
    #expect(service.phase == .finishing)
    await until { driver.count(.finish) == 1 }
    receive?(.transcript(" Check the build. ", isFinal: true))
    #expect(endings == [.words("Check the build.")])
    #expect(service.phase == .idle)
    #expect(service.interimText.isEmpty)
    receive?(.transcript("Repeated result", isFinal: true))
    #expect(endings == [.words("Check the build.")])
    await until { driver.calls.last == .cancel }
  }

  @Test func cancellationDropsPartialsAndCannotAppendToANewDestination() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var oldEndings: [VoiceInputService.Ending] = []
    var newEndings: [VoiceInputService.Ending] = []
    await service.start { oldEndings.append($0) }.value
    let old = driver.receive
    old?(.transcript("Private partial", isFinal: false))
    service.cancel()
    #expect(service.interimText.isEmpty)
    await service.start { newEndings.append($0) }.value
    old?(.transcript("Stale final", isFinal: true))
    #expect(oldEndings.isEmpty)
    #expect(newEndings.isEmpty)
    #expect(service.phase == .listening)
    driver.receive?(.transcript("Current destination", isFinal: true))
    #expect(newEndings == [.words("Current destination")])
  }

  @Test func backgroundingStopsCaptureAndDiscardsText() async {
    let driver = VoiceDriverStub()
    let notifications = NotificationCenter()
    let service = VoiceInputService(driver: driver, notifications: notifications, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    driver.receive?(.transcript("Incomplete speech", isFinal: false))
    notifications.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    #expect(service.phase == .idle)
    #expect(service.interimText.isEmpty)
    #expect(endings == [.left])
    await until { !driver.isOn }
    #expect(driver.calls.last == .cancel)
  }

  @Test(arguments: [true, false])
  func cancellationDuringSpeechPermissionDoesNotRequestMicrophonePermission(cancelService: Bool) async {
    let driver = VoiceDriverStub { $0.asks = true; $0.holdsPrompts = true }
    let service = VoiceInputService(driver: driver, clock: StillClock())
    let start = service.start { _ in Issue.record("Cancelled permission ended") }
    await until { driver.isPrompting }
    if cancelService {
      service.cancel()
    } else {
      start.cancel()
    }
    driver.answer(true)
    await start.value
    #expect(driver.count(.microphone) == 0)
    #expect(driver.count(.open) == 0)
    #expect(service.phase == .idle)
  }

  @Test func failedAudioStartupReleasesCaptureAndKeepsTheErrorPrivate() async {
    let driver = VoiceDriverStub { $0.fails = true }
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    #expect(service.phase == .failed)
    #expect(endings == [.failed(service.message ?? "")])
    await until { driver.calls.last == .cancel }
    #expect(driver.count(.start) == 0)
    #expect(service.message?.contains("private-audio-route") == false)
  }

  @Test func failedAndOversizedRecognitionNeverPublishesPartials() async {
    let driver = VoiceDriverStub()
    let service = VoiceInputService(driver: driver, clock: StillClock())
    var endings: [VoiceInputService.Ending] = []
    await service.start { endings.append($0) }.value
    driver.receive?(.transcript(String(repeating: "a", count: 16385), isFinal: true))
    #expect(service.phase == .failed)
    #expect(service.interimText.isEmpty)
    #expect(endings == [.failed(service.message ?? "")])
    await service.start { endings.append($0) }.value
    driver.receive?(.transcript("Partial", isFinal: false))
    driver.receive?(.failed)
    #expect(service.phase == .failed)
    #expect(service.interimText.isEmpty)
    #expect(endings.count == 2 && endings.last == .failed(service.message ?? ""))
  }

  private func until(_ condition: () -> Bool) async {
    for _ in 0 ..< 200 where !condition() {
      try? await Task.sleep(for: .milliseconds(30))
    }
    #expect(condition())
  }
}
