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

// Puts what work on a Mac needs beyond the app into frontend/vendor/parts, one bundle each, with the layout the app reads: the
// engine (the Java runtime and the backend's JAR), the editor, and Codex. A release signs each bundle as the app's signing would
// sign those files, leaving Codex as OpenAI signed it. Each bundle is zipped into frontend/out/parts, and vendor/parts/parts.json
// names each zip's size and SHA-256 and a key for the bundle's contents.
//
//   node scripts/part-bundles.mjs darwin-arm64 [--reuse]
//
// --reuse keeps the latest release's zip of a part whose contents haven't changed since it, so an update downloads only the
// parts that changed.

import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { closeSync, existsSync, lstatSync, mkdirSync, openSync, readFileSync, readSync, readdirSync, readlinkSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

// SHIFTING_RELEASES_URL names a local copy of the releases, for checking reuse.
const RELEASES_URL = process.env.SHIFTING_RELEASES_URL ?? "https://github.com/shifting-labs/shifting/releases";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");

/** Each part's bundle and what it holds: a file or folder from the build, and where it goes in the bundle's Resources. */
export const PARTS = {
  engine: { bundle: "Engine.bundle", title: "Shifting engine", from: [["frontend/vendor/jre", "jre"], ["backend/app/target/shifting-backend.jar", "shifting-backend.jar"]] },
  editor: { bundle: "Editor.bundle", title: "Shifting editor", from: [["frontend/vendor/ide", "ide"]] },
  codex: { bundle: "Codex.bundle", title: "Codex", from: [["frontend/vendor/codex", "codex"]] },
};

/** A key for what the bundle holds: every file's path, permissions and bytes, so equal keys mean the same contents. */
export function contentKey(bundle) {
  const hash = createHash("sha256");
  for (const file of readdirSync(bundle, { recursive: true }).map(String).sort()) {
    const path = join(bundle, file);
    const info = lstatSync(path);
    if (info.isDirectory()) continue;
    hash.update(`${file}\0${info.mode & 0o777}\0`);
    hash.update(info.isSymbolicLink() ? readlinkSync(path) : readFileSync(path));
    hash.update("\0");
  }
  return hash.digest("hex");
}

function sha256(file) {
  return createHash("sha256").update(readFileSync(file)).digest("hex");
}

/** Mach-O code, which a release signs; Java class files share the fat Mach-O magic but carry a version after it. */
function machO(file) {
  const handle = openSync(file, "r");
  try {
    const header = Buffer.alloc(8);
    if (readSync(handle, header, 0, 8, 0) < 8) return false;
    const magic = header.readUInt32BE(0);
    if (magic === 0xcafebabe || magic === 0xcafebabf) return header.readUInt32BE(4) <= 32;
    return [0xfeedface, 0xcefaedfe, 0xfeedfacf, 0xcffaedfe, 0xbebafeca, 0xbfbafeca].includes(magic);
  } finally {
    closeSync(handle);
  }
}

/** Signs the bundle's code the way the app's signing does, deepest first, then seals the bundle itself. */
function sign(name, bundle) {
  const required = key => {
    const value = process.env[key]?.trim();
    if (!value) throw new Error(`Signing the parts requires ${key}`);
    return value;
  };
  const identity = required("APPLE_SIGNING_IDENTITY");
  const keychain = required("SHIFTING_SIGNING_KEYCHAIN");
  const codesign = (path, entitlements) => execFileSync("codesign", ["--sign", identity, "--keychain", keychain, "--force", "--timestamp",
    "--options", "runtime", ...entitlements ? ["--entitlements", entitlements] : [], path], { stdio: "inherit" });
  const resources = join(bundle, "Contents", "Resources");
  const files = readdirSync(resources, { recursive: true }).map(String)
    .filter(file => !lstatSync(join(resources, file)).isSymbolicLink() && lstatSync(join(resources, file)).isFile() && machO(join(resources, file)))
    .sort((left, right) => right.split("/").length - left.split("/").length);
  // Codex ships exactly as OpenAI signed it: the agent SDK's checksums are of OpenAI's files.
  if (name !== "codex") {
    for (const file of files) {
      codesign(join(resources, file), file.startsWith("jre/") ? join(root, "build", "entitlements-java.plist")
        : join(root, "frontend", "node_modules", "@electron", "osx-sign", "entitlements", "default.darwin.plist"));
    }
  }
  codesign(bundle);
  execFileSync("codesign", ["--verify", "--deep", "--strict", bundle], { stdio: "inherit" });
}

function infoPlist(name) {
  // No version: a part that didn't change keeps a released zip, whatever release it came with.
  return `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleIdentifier</key>
  <string>io.github.shifting-labs.shifting.${name}</string>
  <key>CFBundleName</key>
  <string>${PARTS[name].title}</string>
  <key>CFBundlePackageType</key>
  <string>BNDL</string>
  <key>CFBundleInfoDictionaryVersion</key>
  <string>6.0</string>
</dict>
</plist>
`;
}

/** The latest release's update manifest, or none before the first. */
async function latestRelease(arch) {
  const response = await fetch(`${RELEASES_URL}/latest/download/update-darwin-${arch}.json`, { signal: AbortSignal.timeout(60_000) });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`The latest release's manifest returned ${response.status}`);
  return response.json();
}

/** Downloads a released zip and checks it against what its manifest names. */
async function download(url, file, expected) {
  const response = await fetch(url, { signal: AbortSignal.timeout(30 * 60_000) });
  if (!response.ok) throw new Error(`${url} returned ${response.status}`);
  writeFileSync(file, Buffer.from(await response.arrayBuffer()));
  if (lstatSync(file).size !== expected.size || sha256(file) !== expected.sha256) throw new Error(`${url} doesn't match its manifest`);
}

async function main() {
  const { values, positionals } = parseArgs({ allowPositionals: true, options: { reuse: { type: "boolean" } } });
  const platform = positionals[0] ?? `${process.platform}-${process.arch}`;
  const [system, arch] = platform.split("-");
  if (system !== "darwin" || !["arm64", "x64"].includes(arch)) throw new Error(`The parts are built for darwin-arm64 or darwin-x64, not ${platform}`);
  const { version } = JSON.parse(readFileSync(join(root, "frontend", "package.json"), "utf8"));
  const parts = join(root, "frontend", "vendor", "parts");
  const zips = join(root, "frontend", "out", "parts");
  rmSync(parts, { recursive: true, force: true });
  rmSync(zips, { recursive: true, force: true });
  mkdirSync(parts, { recursive: true });
  mkdirSync(zips, { recursive: true });
  const latest = values.reuse ? await latestRelease(arch) : null;
  const latestVersion = /^\d+\.\d+\.\d+$/.test(latest?.version ?? "") ? latest.version : null;
  const listed = {};
  for (const [name, part] of Object.entries(PARTS)) {
    const bundle = join(parts, part.bundle);
    const resources = join(bundle, "Contents", "Resources");
    mkdirSync(resources, { recursive: true });
    for (const [source, target] of part.from) {
      if (!existsSync(join(root, source))) throw new Error(`${source} isn't built yet`);
      execFileSync("ditto", [join(root, source), join(resources, target)]);
    }
    writeFileSync(join(bundle, "Contents", "Info.plist"), infoPlist(name));
    const source = contentKey(bundle);
    const zip = join(zips, `Shifting-${name}-darwin-${arch}-${version}.zip`);
    const released = latest?.parts?.[name];
    if (latestVersion !== null && released?.source === source) {
      await download(`${RELEASES_URL}/download/v${latestVersion}/Shifting-${name}-darwin-${arch}-${latestVersion}.zip`, zip, released);
      // The bundle a full build carries is the one in the kept zip.
      rmSync(bundle, { recursive: true });
      execFileSync("ditto", ["-x", "-k", zip, parts]);
      console.log(`[parts] ${name} is unchanged since ${latestVersion}: keeping its zip`);
    } else {
      if (process.env.SHIFTING_SIGN_RELEASE === "1") sign(name, bundle);
      execFileSync("ditto", ["-c", "-k", "--keepParent", bundle, zip]);
    }
    listed[name] = { sha256: sha256(zip), size: lstatSync(zip).size, source };
  }
  writeFileSync(join(parts, "parts.json"), JSON.stringify(listed, null, 2) + "\n");
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await main();
