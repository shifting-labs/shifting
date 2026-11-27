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

/// Serialized: both tests swap the shared avatar folder and the stub that answers avatar requests.
@MainActor
@Suite(.serialized)
struct AvatarImagesTests {
  /// A downloaded face is saved, and a saved face draws without the network; an address downloads once however many rows ask for
  /// it at the same time, and a saved face is asked for again only once it is a week old.
  @Test func facesAreSavedAndDrawFromDiskOnTheFirstFrame() async throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let (savedDirectory, savedSession) = (AvatarImages.directory, AvatarImages.session)
    AvatarImages.directory = directory
    AvatarImages.session = HostingStub.session
    let png = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).pngData { context in
      UIColor.systemTeal.setFill()
      context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
    }
    // Avatar requests carry no sign-in, so they reach the stub's empty token.
    HostingStub.route(token: "") { _ in
      var response = StubResponse(json: "")
      response.body = png
      return response
    }
    defer {
      HostingStub.forget("")
      (AvatarImages.directory, AvatarImages.session) = (savedDirectory, savedSession)
      try? FileManager.default.removeItem(at: directory)
    }
    func requests(_ url: URL) -> Int {
      HostingStub.requests("").filter { $0.url == url.absoluteString }.count
    }

    let downloaded = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    async let first = AvatarImages.load(downloaded)
    async let second = AvatarImages.load(downloaded)
    let (a, b) = await (first, second)
    #expect(a != nil && b != nil && requests(downloaded) == 1)
    let file = try #require(AvatarImages.file(downloaded))
    for _ in 0 ..< 100 where !FileManager.default.fileExists(atPath: file.path) {
      try await Task.sleep(for: .milliseconds(20))
    }
    #expect(UIImage(contentsOfFile: file.path) != nil)

    let known = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let knownFile = try #require(AvatarImages.file(known))
    try png.write(to: knownFile)
    #expect(AvatarImages.cached(known) != nil && requests(known) == 0)
    _ = await AvatarImages.load(known)
    #expect(requests(known) == 0)

    let old = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    let oldFile = try #require(AvatarImages.file(old))
    try png.write(to: oldFile)
    try FileManager.default.setAttributes([.modificationDate: Date.now.addingTimeInterval(-AvatarImages.refreshAfter - 60)], ofItemAtPath: oldFile.path)
    _ = await AvatarImages.load(old)
    _ = await AvatarImages.load(old)
    #expect(requests(old) == 1)
  }

  /// The disk keeps the most recently downloaded faces only.
  @Test func theDiskKeepsAtMostItsLimitOfFaces() async throws {
    let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    let (savedDirectory, savedSession) = (AvatarImages.directory, AvatarImages.session)
    AvatarImages.directory = directory
    AvatarImages.session = HostingStub.session
    let png = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData { context in
      UIColor.systemTeal.setFill()
      context.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
    }
    HostingStub.route(token: "") { _ in
      var response = StubResponse(json: "")
      response.body = png
      return response
    }
    defer {
      HostingStub.forget("")
      (AvatarImages.directory, AvatarImages.session) = (savedDirectory, savedSession)
      try? FileManager.default.removeItem(at: directory)
    }
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let stale = directory.appending(path: "stale.png")
    for index in 0 ..< AvatarImages.maximumFiles {
      let file = index == 0 ? stale : directory.appending(path: "face-\(index).png")
      try png.write(to: file)
      try FileManager.default.setAttributes([.modificationDate: Date.now.addingTimeInterval(Double(index - AvatarImages.maximumFiles))], ofItemAtPath: file.path)
    }
    let downloaded = try #require(URL(string: "https://github.com/sample-\(UUID().uuidString).png?size=120"))
    _ = await AvatarImages.load(downloaded)
    let file = try #require(AvatarImages.file(downloaded))
    // The save and its cleanup run at utility priority, which a busy test run can hold back for seconds.
    for _ in 0 ..< 200 where FileManager.default.fileExists(atPath: stale.path) {
      try await Task.sleep(for: .milliseconds(50))
    }
    #expect(FileManager.default.fileExists(atPath: file.path) && !FileManager.default.fileExists(atPath: stale.path))
    #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path).count == AvatarImages.maximumFiles)
  }
}
