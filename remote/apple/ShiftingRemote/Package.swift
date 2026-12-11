// swift-tools-version: 6.0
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
import PackageDescription

let package = Package(
  name: "ShiftingRemote",
  platforms: [.iOS(.v17), .macOS(.v14)],
  products: [
    .library(name: "ShiftingRemote", targets: ["ShiftingRemote"]),
    // A task host's link helper, for Linux.
    .executable(name: "shifting-host-link", targets: ["ShiftingHostLink"]),
    // A client's link helper, for macOS and Linux.
    .executable(name: "shifting-client-link", targets: ["ShiftingClientLink"]),
  ],
  dependencies: [
    .package(path: "../../../apple/Packages/ShiftingSync"),
    .package(url: "https://github.com/apple/swift-crypto.git", exact: "4.5.2"),
  ],
  targets: [
    .target(name: "ShiftingRemote", dependencies: [
      .product(name: "ShiftingSync", package: "ShiftingSync"),
      // CryptoKit on Apple platforms; the same API from swift-crypto on Linux.
      .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux])),
    ]),
    .executableTarget(name: "ShiftingHostLink", dependencies: ["ShiftingRemote", .product(name: "ShiftingSync", package: "ShiftingSync")]),
    .executableTarget(name: "ShiftingClientLink", dependencies: [
      "ShiftingRemote", .product(name: "ShiftingSync", package: "ShiftingSync"),
      .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux])),
    ]),
    .testTarget(name: "ShiftingRemoteTests", dependencies: [
      "ShiftingRemote", .product(name: "ShiftingSync", package: "ShiftingSync"),
      .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux])),
    ]),
  ]
)
