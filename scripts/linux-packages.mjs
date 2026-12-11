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

// Makes Linux's packages of the client app Forge packaged into frontend/out/Shifting-linux-<arch>, into frontend/out/make:
// a .deb, which installs it with the libraries it needs and Chromium's sandbox helper, and an AppImage, which runs on any
// distribution that lets Chromium sandbox itself without that helper. Runs on Linux, with dpkg-deb. The AppImage tool and the
// runtime it puts in front of the image download once, from fixed releases, checked against their SHA-256.
//
//   node scripts/linux-packages.mjs linux-x64

import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { chmodSync, copyFileSync, cpSync, existsSync, mkdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const ARCHES = {
  x64: {
    deb: "amd64",
    appImage: "x86_64",
    tool: { url: "https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage",
      sha256: "ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0" },
    runtime: { url: "https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64",
      sha256: "2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d" },
  },
};
// Electron's own libraries, the secret service a client's keys are kept in, and what opens links.
const DEPENDS = ["libgtk-3-0", "libnss3", "libxss1", "libxtst6", "libatspi2.0-0", "libuuid1", "libsecret-1-0", "libgbm1",
  "libasound2 | libasound2t64", "libnotify4", "xdg-utils"];

/** A tool from a fixed release, downloaded once into frontend/vendor/.linux-tools and checked against its SHA-256. */
async function tool({ url, sha256 }) {
  const file = join(root, "frontend", "vendor", ".linux-tools", `${sha256.slice(0, 12)}-${url.split("/").pop()}`);
  if (!existsSync(file)) {
    const response = await fetch(url, { signal: AbortSignal.timeout(10 * 60_000) });
    if (!response.ok) throw new Error(`${url} returned ${response.status}`);
    const bytes = Buffer.from(await response.arrayBuffer());
    const actual = createHash("sha256").update(bytes).digest("hex");
    if (actual !== sha256) throw new Error(`${url} is ${actual}, not the pinned ${sha256}`);
    mkdirSync(dirname(file), { recursive: true });
    writeFileSync(file, bytes, { mode: 0o755 });
  }
  return file;
}

/** The packaged app, readable by everyone who runs it: Forge leaves its folder for its own user only. */
function copyApp(app, target) {
  cpSync(app, target, { recursive: true, verbatimSymlinks: true });
  execFileSync("chmod", ["-R", "u+rwX,go+rX,go-w", target]);
}

function desktopEntry(exec) {
  return ["[Desktop Entry]", "Type=Application", "Name=Shifting", "Comment=Your Cloud host's pull requests and tasks",
    `Exec=${exec} %U`, "Icon=shifting", "Terminal=false", "Categories=Development;",
    // Invites to your server open in it.
    "MimeType=x-scheme-handler/shifting;", "StartupWMClass=Shifting", ""].join("\n");
}

async function main() {
  const platform = process.argv[2] ?? `${process.platform}-${process.arch}`;
  const [system, arch] = platform.split("-");
  const target = ARCHES[arch];
  if (system !== "linux" || target === undefined) throw new Error(`Linux's packages are made for linux-x64, not ${platform}`);
  const { version } = JSON.parse(readFileSync(join(root, "frontend", "package.json"), "utf8"));
  const app = join(root, "frontend", "out", `Shifting-linux-${arch}`);
  if (!existsSync(join(app, "Shifting"))) throw new Error(`${app} holds no packaged app: run electron-forge package for ${platform} first`);
  const out = join(root, "frontend", "out", "make");
  const stage = join(root, "frontend", "out", "linux-stage");
  rmSync(stage, { recursive: true, force: true });
  mkdirSync(out, { recursive: true });
  const icon = join(root, "build", "icon.png");

  // The .deb: the app in /opt, its sandbox helper setuid as Chromium needs where user namespaces are restricted.
  const deb = join(stage, "deb");
  copyApp(app, join(deb, "opt", "Shifting"));
  chmodSync(join(deb, "opt", "Shifting", "chrome-sandbox"), 0o4755);
  mkdirSync(join(deb, "usr", "bin"), { recursive: true });
  symlinkSync("/opt/Shifting/Shifting", join(deb, "usr", "bin", "shifting"));
  mkdirSync(join(deb, "usr", "share", "applications"), { recursive: true });
  writeFileSync(join(deb, "usr", "share", "applications", "shifting.desktop"), desktopEntry("/opt/Shifting/Shifting"));
  mkdirSync(join(deb, "usr", "share", "icons", "hicolor", "512x512", "apps"), { recursive: true });
  copyFileSync(icon, join(deb, "usr", "share", "icons", "hicolor", "512x512", "apps", "shifting.png"));
  mkdirSync(join(deb, "DEBIAN"));
  writeFileSync(join(deb, "DEBIAN", "control"), [`Package: shifting`, `Version: ${version}`, `Architecture: ${target.deb}`,
    "Maintainer: Shifting Labs", `Depends: ${DEPENDS.join(", ")}`, "Section: devel", "Priority: optional",
    "Homepage: https://github.com/shifting-labs/shifting",
    "Description: Your Cloud host's pull requests and tasks",
    " Shifting on Linux is a client of your account: your Cloud host runs the work,", " and this computer keeps only its keys.", ""].join("\n"));
  execFileSync("dpkg-deb", ["--root-owner-group", "--build", deb, join(out, `shifting_${version}_${target.deb}.deb`)], { stdio: "inherit" });

  // The AppImage: the same app behind AppRun, with the runtime from a fixed release in front of it.
  const appDir = join(stage, "Shifting.AppDir");
  copyApp(app, join(appDir, "usr", "lib", "shifting"));
  writeFileSync(join(appDir, "AppRun"), '#!/bin/sh\nexec "$(dirname "$(readlink -f "$0")")/usr/lib/shifting/Shifting" "$@"\n', { mode: 0o755 });
  writeFileSync(join(appDir, "shifting.desktop"), desktopEntry("Shifting"));
  copyFileSync(icon, join(appDir, "shifting.png"));
  symlinkSync("shifting.png", join(appDir, ".DirIcon"));
  const appImage = join(out, `Shifting-${version}-${target.appImage}.AppImage`);
  // Where FUSE can't mount the tool itself, as in a container, it runs from an extracted copy.
  execFileSync(await tool(target.tool), ["--runtime-file", await tool(target.runtime), appDir, appImage],
    { stdio: "inherit", env: { ...process.env, ARCH: target.appImage, APPIMAGE_EXTRACT_AND_RUN: "1" } });
  rmSync(stage, { recursive: true, force: true });
}

await main();
