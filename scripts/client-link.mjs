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
//
//   node scripts/client-link.mjs darwin-arm64

import { execFileSync } from "node:child_process";
import { copyFileSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const platform = process.argv[2] ?? `${process.platform}-${process.arch}`;
const [system, arch] = platform.split("-");
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const target = join(root, "frontend", "vendor", "client-link");
const swiftArch = { arm64: "arm64", x64: "x86_64" }[arch];
if (system !== "darwin" || swiftArch === undefined) throw new Error(`The link helper builds for darwin-arm64 or darwin-x64, not ${platform}`);
const options = ["-c", "release", "--arch", swiftArch, "--product", "shifting-client-link", "--package-path", join(root, "remote", "apple", "ShiftingRemote")];
execFileSync("swift", ["build", ...options], { stdio: "inherit" });
const built = execFileSync("swift", ["build", ...options, "--show-bin-path"], { encoding: "utf8" }).trim();
mkdirSync(target, { recursive: true });
copyFileSync(join(built, "shifting-client-link"), join(target, "shifting-client-link"));
