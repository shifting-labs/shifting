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
import { existsSync, writeFileSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, readdir, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const HELPER_ID = 'io.github.shifting-labs.shifting.companion-helper';
const CONTAINER = 'iCloud.io.github.shifting-labs.shifting';

/**
 * With a team, the helper is signed for development and reaches iCloud; without one it is unsigned with iCloud off.
 * A release builds the Production configuration unsigned; `signRelease` signs it with the team's Developer ID profile.
 */
export function buildArguments(root, arch, derived, team = null, release = false) {
  if (!['arm64', 'x86_64'].includes(arch)) throw new Error('Unsupported companion helper architecture');
  const common = ['build', '-project', join(root, 'apple', 'Shifting.xcodeproj'), '-scheme', 'ShiftingMacHelper', '-configuration', release ? 'Release' : 'Debug',
    '-destination', 'generic/platform=macOS', '-derivedDataPath', derived, `ARCHS=${arch}`, 'ONLY_ACTIVE_ARCH=NO'];
  if (release) return [...common, 'CODE_SIGNING_ALLOWED=NO', 'SHIFTING_CLOUDKIT_ENABLED=YES'];
  return team === null ? [...common, 'CODE_SIGNING_ALLOWED=NO', 'SHIFTING_CLOUDKIT_ENABLED=NO']
    : [...common, '-allowProvisioningUpdates', '-allowProvisioningDeviceRegistration', 'SHIFTING_CLOUDKIT_ENABLED=YES'];
}

/** A signed release ships a Production helper, so everything that signs it is required. */
export function releaseSigning(env) {
  if (env.SHIFTING_SIGN_RELEASE !== '1') return null;
  const required = name => {
    const value = env[name]?.trim();
    if (!value) throw new Error(`A signed release needs ${name} to sign the iPhone companion helper.`);
    return value;
  };
  return { identity: required('APPLE_SIGNING_IDENTITY'), team: required('APPLE_TEAM_ID'), keychain: required('SHIFTING_SIGNING_KEYCHAIN'),
    profile: required('SHIFTING_HELPER_PROFILE') };
}

/** A Developer ID profile for this team's helper that grants its iCloud container and push. */
export function checkHelperProfile(profile, team, now = new Date()) {
  const granted = profile.Entitlements ?? {};
  const problem = !profile.TeamIdentifier?.includes(team) ? `is not for team ${team}`
    : granted['com.apple.application-identifier'] !== `${team}.${HELPER_ID}` ? `is not for ${HELPER_ID}`
      : profile.ProvisionsAllDevices !== true ? 'is not a Developer ID profile'
        : !granted['com.apple.developer.icloud-container-identifiers']?.includes(CONTAINER) ? `does not grant ${CONTAINER}`
          : granted['com.apple.developer.aps-environment'] !== 'production' ? 'does not grant push notifications'
            : !(new Date(profile.ExpirationDate) > now) ? 'has expired' : null;
  if (problem !== null) throw new Error(`The helper's provisioning profile ${problem}. Create it again under Developer ID in your Apple Developer account.`);
}

/** A profile holds dates and certificate data, which plutil can't write as JSON, so only what the check needs is read. */
export function readProfile(file, run) {
  const value = (key, format) => {
    try { return run('/usr/bin/plutil', ['-extract', key, format, '-o', '-', file]).trim(); }
    catch { return null; }
  };
  const json = key => { const text = value(key, 'json'); return text === null ? undefined : JSON.parse(text); };
  return { TeamIdentifier: json('TeamIdentifier'), Entitlements: json('Entitlements'),
    ProvisionsAllDevices: value('ProvisionsAllDevices', 'raw') === 'true', ExpirationDate: value('ExpirationDate', 'raw') };
}

/** The helper's checked-in entitlements, moved to Production, plus the identifiers its profile grants. */
export function releaseEntitlements(base, team) {
  return { ...base, 'com.apple.developer.icloud-container-environment': 'Production', 'com.apple.developer.aps-environment': 'production',
    'com.apple.application-identifier': `${team}.${HELPER_ID}`, 'com.apple.developer.team-identifier': team };
}

/** The development team in apple/Local.xcconfig. A release is never signed with a development iCloud helper. */
export async function developmentTeam(root, env) {
  if (env.SHIFTING_SIGN_RELEASE === '1') return null;
  const local = await readFile(join(root, 'apple', 'Local.xcconfig'), 'utf8').catch(() => '');
  return local.match(/^\s*DEVELOPMENT_TEAM\s*=\s*([A-Z0-9]{10})\s*$/m)?.[1] ?? null;
}

export function prebuiltApp(env) {
  const selected = env.SHIFTING_COMPANION_HELPER_APP?.trim();
  if (!selected) return null;
  if (env.SHIFTING_SIGN_RELEASE === '1') throw new Error('A signed release builds its own Production helper; unset SHIFTING_COMPANION_HELPER_APP.');
  if (!selected.endsWith('.app')) throw new Error('SHIFTING_COMPANION_HELPER_APP must name the complete signed .app');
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
  const appName = 'ShiftingMacHelper.app';
  const supplied = prebuiltApp(env);
  const signing = releaseSigning(env);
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
      if (!optional || signing !== null) throw new Error('Packaging the companion helper requires full Xcode. Install Xcode or set DEVELOPER_DIR.');
      // Remove a previously copied signed helper so an ordinary build cannot silently inherit its capabilities.
      await rm(target, { recursive: true, force: true });
      await mkdir(target);
      console.warn('companion-helper: unavailable without full Xcode');
      return;
    }
    const hash = createHash('sha256').update(platform).update(version).update(team === null ? 'unsigned-cloudkit-disabled-v1' : `signed-cloudkit-${team}-v1`);
    // The helper links ShiftingRemote too, so its server path rebuilds with it.
    for (const folder of ['apple/ShiftingMacHelper', 'apple/Packages/ShiftingSync', 'apple/Shifting.xcodeproj', 'apple/Config', 'remote/apple/ShiftingRemote']) {
      await sourceDigest(join(root, folder), hash);
    }
    marker = signing === null ? hash.digest('hex') : undefined;
    if (marker !== undefined && await readFile(join(target, '.manifest'), 'utf8').catch(() => '') === marker && existsSync(join(target, appName))) {
      console.log(`companion-helper: current ${team === null ? 'unsigned' : 'signed'} helper already built`);
      return;
    }
  }
  else {
    const plist = join(supplied, 'Contents', 'Info.plist');
    if (run('/usr/libexec/PlistBuddy', ['-c', 'Print :CFBundleIdentifier', plist]).trim() !== 'io.github.shifting-labs.shifting.companion-helper'
      || run('/usr/libexec/PlistBuddy', ['-c', 'Print :ShiftingCloudKitEnabled', plist]).trim() !== 'YES') throw new Error('The supplied app is not a CloudKit-enabled Shifting helper.');
    run('/usr/bin/codesign', ['--verify', '--strict', supplied]);
    run('/usr/bin/lipo', [join(supplied, 'Contents', 'MacOS', 'ShiftingMacHelper'), '-verify_arch', arch]);
  }
  const staging = await mkdtemp(join(vendor, '.companion-'));
  try {
    const prepared = join(staging, 'companion');
    await mkdir(prepared);
    let source = supplied;
    if (source === null) {
      const derived = join(staging, 'build');
      try { run('xcodebuild', buildArguments(root, arch, derived, team, signing !== null), true); }
      catch (error) {
        if (team === null) throw error;
        // Falling back to an unsigned helper would quietly turn iPhone access off, so the start stops here instead.
        throw new Error(`The signed companion helper for team ${team} did not build. Sign in to that team in Xcode → Settings → Accounts, `
          + 'or remove DEVELOPMENT_TEAM from apple/Local.xcconfig to run without iPhone access.', { cause: error });
      }
      source = join(derived, 'Build', 'Products', signing === null ? 'Debug' : 'Release', appName);
    }
    run('/usr/bin/ditto', [source, join(prepared, appName)]);
    if (signing !== null) signRelease(join(prepared, appName), root, staging, signing, run);
    if (marker !== undefined) await writeFile(join(prepared, '.manifest'), marker);
    await rm(target, { recursive: true, force: true });
    await rename(prepared, target);
    console.log(`companion-helper: prepared ${signing !== null ? `Production (team ${signing.team}, Developer ID)` : supplied !== null ? 'explicit signed development'
      : team !== null ? `signed development (team ${team}, iCloud on)`
      : 'unsigned, iCloud disabled; set DEVELOPMENT_TEAM in apple/Local.xcconfig for iPhone access'} helper`);
  }
  finally { await rm(staging, { recursive: true, force: true }); }
}

/** Embeds the checked profile and signs the helper itself; release signing then leaves it as signed here. */
function signRelease(app, root, staging, signing, run) {
  const profileXML = join(staging, 'profile.plist');
  const entitlementsJSON = join(staging, 'entitlements.json');
  const entitlements = join(staging, 'helper.entitlements');
  run('/usr/bin/security', ['cms', '-D', '-i', signing.profile, '-o', profileXML]);
  checkHelperProfile(readProfile(profileXML, run), signing.team);
  const base = JSON.parse(run('/usr/bin/plutil', ['-convert', 'json', '-o', '-', join(root, 'apple', 'Config', 'MacHelper.entitlements')]));
  run('/bin/cp', [signing.profile, join(app, 'Contents', 'embedded.provisionprofile')]);
  writeFileSync(entitlementsJSON, JSON.stringify(releaseEntitlements(base, signing.team)));
  run('/usr/bin/plutil', ['-convert', 'xml1', '-o', entitlements, entitlementsJSON]);
  run('/usr/bin/codesign', ['--force', '--options', 'runtime', '--timestamp', '--entitlements', entitlements,
    '--sign', signing.identity, '--keychain', signing.keychain, app], true);
  run('/usr/bin/codesign', ['--verify', '--strict', app]);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const root = join(dirname(fileURLToPath(import.meta.url)), '..');
  const platform = process.argv.slice(2).find(arg => !arg.startsWith('--')) ?? `${process.platform}-${process.arch}`;
  await prepareCompanion(root, platform, process.argv.includes('--optional'));
}
