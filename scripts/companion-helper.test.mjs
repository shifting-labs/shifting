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
import assert from 'node:assert/strict';
import test from 'node:test';
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { buildArguments, checkHelperProfile, developmentTeam, prebuiltApp, prepareCompanion, readProfile, releaseEntitlements, releaseSigning } from './companion-helper.mjs';

test('builds unsigned with iCloud disabled and never provisions an account', () => {
  const args = buildArguments('/source with spaces', 'arm64', '/tmp/build');
  assert.ok(args.includes('CODE_SIGNING_ALLOWED=NO'));
  assert.ok(args.includes('SHIFTING_CLOUDKIT_ENABLED=NO'));
  assert.ok(args.includes('ARCHS=arm64'));
  assert.ok(args.includes('/source with spaces/apple/Shifting.xcodeproj'));
  assert.ok(!args.some(value => /Provision|Registration/.test(value)));
  assert.throws(() => buildArguments('/source', 'unknown', '/tmp/build'));
});

test('a configured team builds a signed helper that reaches iCloud, never for a release', async t => {
  const args = buildArguments('/source', 'arm64', '/tmp/build', 'ABCDE12345');
  assert.ok(args.includes('SHIFTING_CLOUDKIT_ENABLED=YES') && args.includes('-allowProvisioningUpdates'));
  assert.ok(!args.includes('CODE_SIGNING_ALLOWED=NO'));
  const root = await mkdtemp(join(tmpdir(), 'shifting-companion-team-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  assert.equal(await developmentTeam(root, {}), null);
  await mkdir(join(root, 'apple'));
  await writeFile(join(root, 'apple', 'Local.xcconfig'), '// Personal signing\nDEVELOPMENT_TEAM = ABCDE12345\n');
  assert.equal(await developmentTeam(root, {}), 'ABCDE12345');
  assert.equal(await developmentTeam(root, { SHIFTING_SIGN_RELEASE: '1' }), null);
});

test('requires an explicit complete app and rejects development helper release packaging', () => {
  assert.equal(prebuiltApp({}), null);
  assert.equal(prebuiltApp({ SHIFTING_COMPANION_HELPER_APP: '/tmp/Signed Helper.app' }), '/tmp/Signed Helper.app');
  assert.throws(() => prebuiltApp({ SHIFTING_COMPANION_HELPER_APP: '/tmp/Helper' }), /complete signed/);
  assert.throws(() => prebuiltApp({ SHIFTING_COMPANION_HELPER_APP: '/tmp/Helper.app', SHIFTING_SIGN_RELEASE: '1' }), /builds its own Production helper/);
});

test('a signed release builds the Production helper unsigned and requires everything that signs it', () => {
  const args = buildArguments('/source', 'arm64', '/tmp/build', null, true);
  assert.equal(args[args.indexOf('-configuration') + 1], 'Release');
  assert.ok(args.includes('CODE_SIGNING_ALLOWED=NO') && args.includes('SHIFTING_CLOUDKIT_ENABLED=YES'));
  assert.ok(!args.some(value => /Provision|Registration/.test(value)));
  assert.equal(releaseSigning({}), null);
  const env = { SHIFTING_SIGN_RELEASE: '1', APPLE_SIGNING_IDENTITY: 'Developer ID Application: Example (ABCDE12345)', APPLE_TEAM_ID: 'ABCDE12345',
    SHIFTING_SIGNING_KEYCHAIN: '/tmp/release.keychain-db', SHIFTING_HELPER_PROFILE: '/tmp/helper.provisionprofile' };
  assert.deepEqual(releaseSigning(env), { identity: env.APPLE_SIGNING_IDENTITY, team: 'ABCDE12345', keychain: env.SHIFTING_SIGNING_KEYCHAIN, profile: env.SHIFTING_HELPER_PROFILE });
  assert.throws(() => releaseSigning({ ...env, SHIFTING_HELPER_PROFILE: ' ' }), /SHIFTING_HELPER_PROFILE/);
});

test('accepts only this team\'s Developer ID helper profile with iCloud and push', () => {
  const now = new Date('2026-11-13T00:00:00Z');
  const profile = { TeamIdentifier: ['ABCDE12345'], ProvisionsAllDevices: true, ExpirationDate: '2027-11-13T00:00:00Z',
    Entitlements: { 'com.apple.application-identifier': 'ABCDE12345.io.github.shifting-labs.shifting.companion-helper', 'com.apple.developer.aps-environment': 'production',
      'com.apple.developer.icloud-container-identifiers': ['iCloud.io.github.shifting-labs.shifting'] } };
  checkHelperProfile(profile, 'ABCDE12345', now);
  const granted = profile.Entitlements;
  for (const [change, reason] of [
    [{ TeamIdentifier: ['OTHER12345'] }, /team ABCDE12345/],
    [{ Entitlements: { ...granted, 'com.apple.application-identifier': 'ABCDE12345.com.shifting.other' } }, /io.github.shifting-labs.shifting.companion-helper/],
    [{ ProvisionsAllDevices: undefined }, /Developer ID/],
    [{ Entitlements: { ...granted, 'com.apple.developer.icloud-container-identifiers': [] } }, /iCloud.io.github.shifting-labs.shifting/],
    [{ Entitlements: { ...granted, 'com.apple.developer.aps-environment': 'development' } }, /push/],
    [{ ExpirationDate: '2026-11-12T00:00:00Z' }, /expired/],
  ]) assert.throws(() => checkHelperProfile({ ...profile, ...change }, 'ABCDE12345', now), reason);
});

test('reads a profile that holds dates and certificate data', { skip: process.platform !== 'darwin' }, async t => {
  const folder = await mkdtemp(join(tmpdir(), 'shifting-profile-test-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const file = join(folder, 'profile.plist');
  await writeFile(file, `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CreationDate</key><date>2026-11-14T02:17:26Z</date>
<key>DeveloperCertificates</key><array><data>AAEC</data></array>
<key>Entitlements</key><dict>
<key>com.apple.application-identifier</key><string>ABCDE12345.io.github.shifting-labs.shifting.companion-helper</string>
<key>com.apple.developer.aps-environment</key><string>production</string>
<key>com.apple.developer.icloud-container-identifiers</key><array><string>iCloud.io.github.shifting-labs.shifting</string></array>
</dict>
<key>ExpirationDate</key><date>2044-11-09T02:17:26Z</date>
<key>ProvisionsAllDevices</key><true/>
<key>TeamIdentifier</key><array><string>ABCDE12345</string></array>
</dict></plist>`);
  const run = (command, args) => execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  const profile = readProfile(file, run);
  assert.equal(profile.ExpirationDate, '2044-11-09T02:17:26Z');
  checkHelperProfile(profile, 'ABCDE12345', new Date('2026-11-14T00:00:00Z'));
  await writeFile(file, '<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>TeamIdentifier</key><array><string>ABCDE12345</string></array></dict></plist>');
  assert.throws(() => checkHelperProfile(readProfile(file, run), 'ABCDE12345'), /companion-helper/);
});

test('signs the helper for Production iCloud and push under the team\'s identifiers', () => {
  const base = { 'com.apple.security.app-sandbox': true, 'com.apple.developer.aps-environment': 'development',
    'com.apple.developer.icloud-container-environment': '$(SHIFTING_CLOUDKIT_ENVIRONMENT)' };
  assert.deepEqual(releaseEntitlements(base, 'ABCDE12345'), { 'com.apple.security.app-sandbox': true, 'com.apple.developer.aps-environment': 'production',
    'com.apple.developer.icloud-container-environment': 'Production', 'com.apple.application-identifier': 'ABCDE12345.io.github.shifting-labs.shifting.companion-helper',
    'com.apple.developer.team-identifier': 'ABCDE12345' });
});

async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'shifting-companion-build-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const tools = join(root, 'tools');
  await mkdir(tools);
  for (const folder of ['apple/ShiftingMacHelper', 'apple/Packages/ShiftingSync', 'apple/Shifting.xcodeproj', 'apple/Config', 'remote/apple/ShiftingRemote']) {
    await mkdir(join(root, folder), { recursive: true });
  }
  const source = join(root, 'apple', 'ShiftingMacHelper', 'Helper.swift');
  await writeFile(source, 'print("fixture")');
  await writeFile(join(tools, 'xcodebuild'), `#!${process.execPath}
const fs = require('node:fs');
const path = require('node:path');
const args = process.argv.slice(2);
if (process.env.FAKE_XCODE_MISSING) process.exit(1);
if (args[0] === '-version') { console.log('Xcode fixture'); process.exit(0); }
fs.appendFileSync(path.join(process.env.FAKE_ROOT, 'calls'), JSON.stringify(args) + '\\n');
if (process.env.FAKE_BUILD_FAILURE) process.exit(1);
const app = path.join(args[args.indexOf('-derivedDataPath') + 1], 'Build', 'Products', 'Debug', 'ShiftingMacHelper.app');
fs.mkdirSync(path.join(app, 'Contents'), { recursive: true });
fs.writeFileSync(path.join(app, 'Contents', 'Info.plist'), 'unsigned fixture');
`, { mode: 0o755 });
  const env = { PATH: tools, FAKE_ROOT: root, DEVELOPER_DIR: '/fixture' };
  return { root, source, env, target: join(root, 'frontend', 'vendor', 'companion') };
}

test('caches unsigned builds, rebuilds changed sources, and preserves the previous app if compilation fails', { skip: process.platform !== 'darwin' }, async t => {
  const { root, source, env, target } = await fixture(t);
  await prepareCompanion(root, 'darwin-arm64', false, env);
  const marker = await readFile(join(target, '.manifest'), 'utf8');
  await prepareCompanion(root, 'darwin-arm64', false, env);
  assert.equal((await readFile(join(root, 'calls'), 'utf8')).trim().split('\n').length, 1);
  await writeFile(source, 'changed source');
  await assert.rejects(prepareCompanion(root, 'darwin-arm64', true, { ...env, FAKE_BUILD_FAILURE: '1' }));
  assert.equal(await readFile(join(target, '.manifest'), 'utf8'), marker);
  assert.deepEqual(await readdir(join(root, 'frontend', 'vendor')), ['companion']);
  await prepareCompanion(root, 'darwin-arm64', false, env);
  const rebuilt = await readFile(join(target, '.manifest'), 'utf8');
  assert.notEqual(rebuilt, marker);
  // The server path lives in ShiftingRemote, which the helper links.
  await writeFile(join(root, 'remote', 'apple', 'ShiftingRemote', 'ServerLink.swift'), 'changed server path');
  await prepareCompanion(root, 'darwin-arm64', false, env);
  assert.notEqual(await readFile(join(target, '.manifest'), 'utf8'), rebuilt);
});

test('a team signs the build, keeps it apart from unsigned builds, and stops with a reason when signing fails', { skip: process.platform !== 'darwin' }, async t => {
  const { root, env, target } = await fixture(t);
  await prepareCompanion(root, 'darwin-arm64', true, env);
  const unsigned = await readFile(join(target, '.manifest'), 'utf8');
  await writeFile(join(root, 'apple', 'Local.xcconfig'), 'DEVELOPMENT_TEAM = ABCDE12345\n');
  await prepareCompanion(root, 'darwin-arm64', true, env);
  assert.notEqual(await readFile(join(target, '.manifest'), 'utf8'), unsigned);
  const calls = (await readFile(join(root, 'calls'), 'utf8')).trim().split('\n').map(line => JSON.parse(line));
  assert.ok(calls.at(-1).includes('SHIFTING_CLOUDKIT_ENABLED=YES'));
  await writeFile(join(root, 'apple', 'Local.xcconfig'), 'DEVELOPMENT_TEAM = FGHIJ67890\n');
  await assert.rejects(prepareCompanion(root, 'darwin-arm64', true, { ...env, FAKE_BUILD_FAILURE: '1' }), /Xcode → Settings → Accounts/);
});

test('missing optional Xcode removes a stale signed helper instead of silently retaining access', { skip: process.platform !== 'darwin' }, async t => {
  const { root, env, target } = await fixture(t);
  await mkdir(join(target, 'ShiftingMacHelper.app'), { recursive: true });
  await prepareCompanion(root, 'darwin-arm64', true, { ...env, FAKE_XCODE_MISSING: '1' });
  assert.deepEqual(await readdir(target), []);
  await assert.rejects(prepareCompanion(root, 'darwin-arm64', false, { ...env, FAKE_XCODE_MISSING: '1' }), /requires full Xcode/);
});
