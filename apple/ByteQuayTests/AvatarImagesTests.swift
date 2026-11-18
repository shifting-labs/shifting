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
@testable import ByteQuay
import Foundation
import Testing
import UIKit

@MainActor
struct AvatarImagesTests {
  /// A downloaded face is saved, and a saved face draws without the network; each address downloads once a run, however many rows
  /// ask for it at the same time.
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
    try png.write(to: #require(AvatarImages.file(known)))
    #expect(AvatarImages.cached(known) != nil && requests(known) == 0)
    _ = await AvatarImages.load(known)
    _ = await AvatarImages.load(known)
    #expect(requests(known) == 1)
  }
}
