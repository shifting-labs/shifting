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
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { copyFile, mkdir, mkdtemp, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

// The small app that asks macOS for the administrator's password for the Lid closed setting. macOS titles the sheet with
// the asking app's name, so it is its own unsandboxed app named Shifting. --optional lets `npm start` go on without
// Swift; the Lid closed setting then can't be allowed in that build.
const optional = process.argv.includes('--optional');
const platform = process.argv.slice(2).find(arg => !arg.startsWith('--')) ?? `${process.platform}-${process.arch}`;
const arch = { 'darwin-arm64': 'arm64', 'darwin-x64': 'x86_64' }[platform];
if (arch === undefined) throw new Error(`The sleep permission app builds only for macOS, not ${platform}`);

let swift;
try {
  swift = execFileSync('xcrun', ['swiftc', '--version'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
} catch {
  if (!optional) {
    console.error('Building the sleep permission app requires Swift; install the Command Line Tools');
    process.exit(1);
  }
  console.warn('sleep-permission-app: skipped. Swift is not installed');
  process.exit(0);
}

export const APP = 'Shifting Sleep.app';
export const EXECUTABLE = 'shifting-sleep-permission';
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const source = join(root, 'frontend', 'sleep-permission', 'SleepPermission.swift');
const icon = join(root, 'build', 'icon.icns');
const options = ['-O', '-parse-as-library', '-swift-version', '6', '-target', `${arch}-apple-macos14.0`];
const info = `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleExecutable</key><string>${EXECUTABLE}</string>
  <key>CFBundleIdentifier</key><string>io.github.shifting-labs.shifting.sleep-permission</string>
  <key>CFBundleName</key><string>Shifting</string>
  <key>CFBundleDisplayName</key><string>Shifting</string>
  <key>CFBundleIconFile</key><string>Shifting</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>CFBundleShortVersionString</key><string>1.0</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSMinimumSystemVersion</key><string>14.0</string>
  <key>LSUIElement</key><true/>
</dict>
</plist>
`;
const marker = createHash('sha256')
  .update(JSON.stringify({ platform, swift, options, info, source: await readFile(source, 'utf8') }))
  .update(await readFile(icon))
  .digest('hex');
const vendor = join(root, 'frontend', 'vendor');
const target = join(vendor, 'sleep-permission');
const current = await readFile(join(target, '.manifest'), 'utf8').catch(error => {
  if (error.code !== 'ENOENT') throw error;
});
if (current === marker && existsSync(join(target, APP, 'Contents', 'MacOS', EXECUTABLE))) {
  console.log(`sleep-permission-app: ${platform} app already built`);
  process.exit(0);
}

await mkdir(vendor, { recursive: true });
const staging = await mkdtemp(join(vendor, '.sleep-permission-'));
try {
  const built = join(staging, 'sleep-permission');
  const contents = join(built, APP, 'Contents');
  await mkdir(join(contents, 'MacOS'), { recursive: true });
  await mkdir(join(contents, 'Resources'));
  execFileSync('xcrun', ['swiftc', ...options, source, '-o', join(contents, 'MacOS', EXECUTABLE)], { stdio: 'inherit' });
  await writeFile(join(contents, 'Info.plist'), info);
  await copyFile(icon, join(contents, 'Resources', 'Shifting.icns'));
  // Ad hoc for development; a signed release signs it again with the app's Developer ID, still without a sandbox.
  execFileSync('codesign', ['--force', '--sign', '-', join(built, APP)], { stdio: 'inherit' });
  await writeFile(join(built, '.manifest'), marker);
  await rm(target, { recursive: true, force: true });
  await rename(built, target);
  console.log(`sleep-permission-app: built ${platform}`);
} finally {
  await rm(staging, { recursive: true, force: true });
}
