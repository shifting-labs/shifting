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
import { mkdir, mkdtemp, readFile, readdir, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

/** With a team, the helper is signed for development and reaches iCloud; without one it is unsigned with iCloud off. */
export function buildArguments(root, arch, derived, team = null) {
  if (!['arm64', 'x86_64'].includes(arch)) throw new Error('Unsupported companion helper architecture');
  const common = ['build', '-project', join(root, 'apple', 'ByteQuay.xcodeproj'), '-scheme', 'ByteQuayMacHelper', '-configuration', 'Debug',
    '-destination', 'generic/platform=macOS', '-derivedDataPath', derived, `ARCHS=${arch}`, 'ONLY_ACTIVE_ARCH=NO'];
  return team === null ? [...common, 'CODE_SIGNING_ALLOWED=NO', 'BYTEQUAY_CLOUDKIT_ENABLED=NO']
    : [...common, '-allowProvisioningUpdates', '-allowProvisioningDeviceRegistration', 'BYTEQUAY_CLOUDKIT_ENABLED=YES'];
}

/** The development team in apple/Local.xcconfig. A release is never signed with a development iCloud helper. */
export async function developmentTeam(root, env) {
  if (env.BYTEQUAY_SIGN_RELEASE === '1') return null;
  const local = await readFile(join(root, 'apple', 'Local.xcconfig'), 'utf8').catch(() => '');
  return local.match(/^\s*DEVELOPMENT_TEAM\s*=\s*([A-Z0-9]{10})\s*$/m)?.[1] ?? null;
}

export function prebuiltApp(env) {
  const selected = env.BYTEQUAY_COMPANION_HELPER_APP?.trim();
  if (!selected) return null;
  if (env.BYTEQUAY_SIGN_RELEASE === '1') throw new Error('A development CloudKit helper cannot be included in a signed release. Production helper provisioning is not configured.');
  if (!selected.endsWith('.app')) throw new Error('BYTEQUAY_COMPANION_HELPER_APP must name the complete signed .app');
  return resolve(selected);
}

async function sourceDigest(folder, hash) {
  const entries = await readdir(folder, { withFileTypes: true });
  for (const entry of entries.sort((a, b) => a.name.localeCompare(b.name))) {
    if (entry.name.startsWith('.') || entry.name === 'xcuserdata' || entry.name === 'Local.xcconfig') continue;
    const file = join(folder, entry.name);
    if (entry.isDirectory()) await sourceDigest(file, hash);
    else if (/\.(swift|pbxproj|xcconfig|plist|entitlements|xcscheme)$/.test(entry.name)) hash.update(file).update(await readFile(file));
  }
}

export async function prepareCompanion(root, platform, optional, env = process.env) {
  const arch = { 'darwin-arm64': 'arm64', 'darwin-x64': 'x86_64' }[platform];
  if (arch === undefined) throw new Error(`The companion helper builds only for macOS, not ${platform}`);
  const vendor = join(root, 'frontend', 'vendor');
  const target = join(vendor, 'companion');
  const appName = 'ByteQuayMacHelper.app';
  const supplied = prebuiltApp(env);
  const team = supplied === null ? await developmentTeam(root, env) : null;
  const environment = { ...env };
  if (!environment.DEVELOPER_DIR && existsSync('/Applications/Xcode.app/Contents/Developer')) environment.DEVELOPER_DIR = '/Applications/Xcode.app/Contents/Developer';
  const run = (command, args, inherit = false) => execFileSync(command, args, { env: environment, encoding: 'utf8', stdio: inherit ? 'inherit' : ['ignore', 'pipe', 'pipe'] });
  await mkdir(vendor, { recursive: true });
  let marker;
  if (supplied === null) {
    let version;
    try { version = run('xcodebuild', ['-version']); }
    catch {
      if (!optional) throw new Error('Packaging the companion helper requires full Xcode. Install Xcode or set DEVELOPER_DIR.');
      // Remove a previously copied signed helper so an ordinary build cannot silently inherit its capabilities.
      await rm(target, { recursive: true, force: true });
      await mkdir(target);
      console.warn('companion-helper: unavailable without full Xcode');
      return;
    }
    const hash = createHash('sha256').update(platform).update(version).update(team === null ? 'unsigned-cloudkit-disabled-v1' : `signed-cloudkit-${team}-v1`);
    for (const folder of ['ByteQuayMacHelper', 'Packages/ByteQuaySync', 'ByteQuay.xcodeproj', 'Config']) await sourceDigest(join(root, 'apple', folder), hash);
    marker = hash.digest('hex');
    if (await readFile(join(target, '.manifest'), 'utf8').catch(() => '') === marker && existsSync(join(target, appName))) {
      console.log(`companion-helper: current ${team === null ? 'unsigned' : 'signed'} helper already built`);
      return;
    }
  }
  else {
    const plist = join(supplied, 'Contents', 'Info.plist');
    if (run('/usr/libexec/PlistBuddy', ['-c', 'Print :CFBundleIdentifier', plist]).trim() !== 'com.bytequay.companion-helper'
      || run('/usr/libexec/PlistBuddy', ['-c', 'Print :ByteQuayCloudKitEnabled', plist]).trim() !== 'YES') throw new Error('The supplied app is not a CloudKit-enabled ByteQuay helper.');
    run('/usr/bin/codesign', ['--verify', '--strict', supplied]);
    run('/usr/bin/lipo', [join(supplied, 'Contents', 'MacOS', 'ByteQuayMacHelper'), '-verify_arch', arch]);
  }
  const staging = await mkdtemp(join(vendor, '.companion-'));
  try {
    const prepared = join(staging, 'companion');
    await mkdir(prepared);
    let source = supplied;
    if (source === null) {
      const derived = join(staging, 'build');
      try { run('xcodebuild', buildArguments(root, arch, derived, team), true); }
      catch (error) {
        if (team === null) throw error;
        // Falling back to an unsigned helper would quietly turn iPhone access off, so the start stops here instead.
        throw new Error(`The signed companion helper for team ${team} did not build. Sign in to that team in Xcode → Settings → Accounts, `
          + 'or remove DEVELOPMENT_TEAM from apple/Local.xcconfig to run without iPhone access.', { cause: error });
      }
      source = join(derived, 'Build', 'Products', 'Debug', appName);
    }
    run('/usr/bin/ditto', [source, join(prepared, appName)]);
    if (marker !== undefined) await writeFile(join(prepared, '.manifest'), marker);
    await rm(target, { recursive: true, force: true });
    await rename(prepared, target);
    console.log(`companion-helper: prepared ${supplied !== null ? 'explicit signed development' : team !== null ? `signed development (team ${team}, iCloud on)`
      : 'unsigned, iCloud disabled; set DEVELOPMENT_TEAM in apple/Local.xcconfig for iPhone access'} helper`);
  }
  finally { await rm(staging, { recursive: true, force: true }); }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const root = join(dirname(fileURLToPath(import.meta.url)), '..');
  const platform = process.argv.slice(2).find(arg => !arg.startsWith('--')) ?? `${process.platform}-${process.arch}`;
  await prepareCompanion(root, platform, process.argv.includes('--optional'));
}
