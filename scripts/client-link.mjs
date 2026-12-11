#!/usr/bin/env node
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

// Puts the link helper a client of your account runs into frontend/vendor/client-link, built by Swift for the app's platform.
// Linux's builds in Swift's container image with the Swift SDK for static Linux, so it runs on any distribution; the SDK installs
// into a Docker volume the first time, checked against swift.org's checksum. A Mac build's checkouts of the pinned dependencies,
// when there is one, save fetching them again.
//
//   node scripts/client-link.mjs darwin-arm64 | linux-x64

import { execFileSync } from "node:child_process";
import { copyFileSync, cpSync, existsSync, mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const SWIFT_IMAGE = "swift:6.3.3";
const STATIC_SDK = {
  id: "swift-6.3.3-RELEASE_static-linux-0.1.0",
  url: "https://download.swift.org/swift-6.3.3-release/static-sdk/swift-6.3.3-RELEASE/swift-6.3.3-RELEASE_static-linux-0.1.0.artifactbundle.tar.gz",
  checksum: "87c3eaf908e67c0e13a84367119e12273cec1d2cd3d81f7d74bb36722d6b607b",
};
const SDK_VOLUME = "shifting-swift-sdks:/root/.swiftpm";

const platform = process.argv[2] ?? `${process.platform}-${process.arch}`;
const [system, arch] = platform.split("-");
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const remote = join(root, "remote", "apple", "ShiftingRemote");
const target = join(root, "frontend", "vendor", "client-link");
mkdirSync(target, { recursive: true });

if (system === "darwin") {
  const swiftArch = { arm64: "arm64", x64: "x86_64" }[arch];
  if (swiftArch === undefined) throw new Error(`A Mac's link helper builds for arm64 or x64, not ${arch}`);
  const options = ["-c", "release", "--arch", swiftArch, "--product", "shifting-client-link", "--package-path", remote];
  execFileSync("swift", ["build", ...options], { stdio: "inherit" });
  const built = execFileSync("swift", ["build", ...options, "--show-bin-path"], { encoding: "utf8" }).trim();
  copyFileSync(join(built, "shifting-client-link"), join(target, "shifting-client-link"));
} else if (system === "linux") {
  const triple = { x64: "x86_64", arm64: "aarch64" }[arch];
  if (triple === undefined) throw new Error(`Linux's link helper builds for x64 or arm64, not ${arch}`);
  if (!execFileSync("docker", ["run", "--rm", "-v", SDK_VOLUME, SWIFT_IMAGE, "swift", "sdk", "list"], { encoding: "utf8" }).includes(STATIC_SDK.id)) {
    execFileSync("docker", ["run", "--rm", "-v", SDK_VOLUME, SWIFT_IMAGE, "swift", "sdk", "install", STATIC_SDK.url, "--checksum", STATIC_SDK.checksum],
      { stdio: "inherit" });
  }
  const scratch = mkdtempSync(join(tmpdir(), "shifting-client-link-"));
  try {
    for (const kept of ["checkouts", "repositories", "workspace-state.json"]) {
      if (existsSync(join(remote, ".build", kept))) cpSync(join(remote, ".build", kept), join(scratch, kept), { recursive: true });
    }
    const seeded = existsSync(join(scratch, "checkouts"));
    execFileSync("docker", ["run", "--rm", "-v", SDK_VOLUME, "-v", `${root}:/src:ro`, "-v", `${scratch}:/build`, SWIFT_IMAGE,
      "swift", "build", "-c", "release", ...seeded ? ["--skip-update"] : [], "--swift-sdk", `${triple}-swift-linux-musl`, "-Xlinker", "-s",
      "--product", "shifting-client-link", "--package-path", "/src/remote/apple/ShiftingRemote", "--scratch-path", "/build"], { stdio: "inherit" });
    copyFileSync(join(scratch, `${triple}-swift-linux-musl`, "release", "shifting-client-link"), join(target, "shifting-client-link"));
  } finally {
    // On a Linux runner the container's files belong to root; a temporary folder left behind does no harm.
    try { rmSync(scratch, { recursive: true, force: true }); } catch { /* left for the system to clear */ }
  }
} else {
  throw new Error(`The link helper builds for macOS and Linux, not ${platform}`);
}
