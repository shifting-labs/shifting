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
import { afterEach, describe, expect, it } from 'vitest';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { ignoreSigningResource, macSigningConfig, passkeyKeychainGroup } from './forge.signing';

const env = {
  SHIFTING_SIGN_RELEASE: '1',
  APPLE_SIGNING_IDENTITY: 'Developer ID Application: Example (EXAMPLE123)',
  SHIFTING_SIGNING_KEYCHAIN: '/tmp/signing.keychain-db',
  SHIFTING_NOTARY_PROFILE: 'release',
  APPLE_TEAM_ID: 'EXAMPLE123',
  SHIFTING_APP_PROFILE: '/tmp/app.provisionprofile',
};

describe('release signing', () => {
  it('keeps ordinary development builds unsigned', () => {
    expect(macSigningConfig({})).toEqual({});
  });

  it.each(['APPLE_SIGNING_IDENTITY', 'SHIFTING_SIGNING_KEYCHAIN', 'SHIFTING_NOTARY_PROFILE', 'APPLE_TEAM_ID', 'SHIFTING_APP_PROFILE'])('fails closed without %s', name => {
    expect(() => macSigningConfig({ ...env, [name]: '' })).toThrow(name);
  });

  it('rejects development or ad-hoc signing for releases', () => {
    expect(() => macSigningConfig({ ...env, APPLE_SIGNING_IDENTITY: '-' })).toThrow('Developer ID Application');
  });

  it('refuses to import credentials or publish artifacts when secrets are absent', () => {
    for (const script of ['prepare-macos-signing.sh', 'sign-backend-macos.sh', 'verify-macos-release.sh']) {
      const result = spawnSync('/bin/bash', [join(__dirname, '..', 'scripts', script)], { env: { PATH: '/usr/bin:/bin' }, encoding: 'utf8' });
      expect(result.status).not.toBe(0);
      expect(result.stderr).toMatch(/Missing required release credential|Release (Team ID|signing identity) is required/);
    }
    const iphone = spawnSync('/bin/bash', [join(__dirname, '..', 'scripts', 'prepare-iphone-signing.sh')], { env: { PATH: '/usr/bin:/bin' }, encoding: 'utf8' });
    expect(iphone.status).not.toBe(0);
    expect(iphone.stderr).toMatch(/Missing required iPhone release value/);
  });

  it('uses the same isolated keychain for signing and notarization', () => {
    const config = macSigningConfig(env);
    expect(config?.osxSign).toMatchObject({ identity: env.APPLE_SIGNING_IDENTITY, keychain: env.SHIFTING_SIGNING_KEYCHAIN });
    expect(config?.osxNotarize).toEqual({ keychain: env.SHIFTING_SIGNING_KEYCHAIN, keychainProfile: 'release' });
    const sign = config?.osxSign;
    if (!sign || typeof sign !== 'object') throw new Error('Signing must be enabled');
    expect(sign.optionsForFile?.('/Shifting.app/Contents/Resources/jre/bin/java').entitlements).toMatch(/entitlements-java.plist$/);
    expect(sign.optionsForFile?.('/Shifting.app/Contents/Frameworks/Shifting Helper.app')).toEqual({});
  });

  it('entitles only a signed app to the passkey keychain group its embedded profile grants', () => {
    expect(passkeyKeychainGroup({})).toBe('');
    expect(passkeyKeychainGroup(env)).toBe('EXAMPLE123.io.github.shifting-labs.shifting.webauthn');
    expect(() => macSigningConfig({ ...env, APPLE_TEAM_ID: 'example' })).toThrow('10-character team identifier');
    const sign = macSigningConfig(env)?.osxSign;
    if (!sign || typeof sign !== 'object') throw new Error('Signing must be enabled');
    expect(sign.provisioningProfile).toBe(env.SHIFTING_APP_PROFILE);
    expect(sign.preEmbedProvisioningProfile).not.toBe(false);
    const entitlements = readFileSync(sign.optionsForFile?.('/out/Shifting.app').entitlements as string, 'utf8');
    const keys = (plist: string) => [...plist.matchAll(/<key>([^<]+)<\/key>/g)].map(match => match[1]);
    const defaults = readFileSync(require.resolve('@electron/osx-sign/entitlements/default.darwin.plist'), 'utf8');
    expect(keys(entitlements)).toEqual([...keys(defaults), 'com.apple.application-identifier', 'com.apple.developer.team-identifier', 'keychain-access-groups']);
    expect(entitlements).toContain('<string>EXAMPLE123.io.github.shifting-labs.shifting</string>');
    expect(entitlements).toContain('<array><string>EXAMPLE123.io.github.shifting-labs.shifting.webauthn</string></array>');
    expect(spawnSync('/usr/bin/plutil', ['-lint', sign.optionsForFile?.('/out/Shifting.app').entitlements as string]).status).toBe(0);
  });
});

describe('native code selection', () => {
  const directories: string[] = [];
  afterEach(() => {
    for (const directory of directories.splice(0)) rmSync(directory, { recursive: true, force: true });
  });

  it('signs native helpers and libraries, but not binary resources or symlink aliases', () => {
    const directory = mkdtempSync(join(tmpdir(), 'shifting-signing-test-'));
    directories.push(directory);
    for (const [name, bytes, ignored] of [
      ['java', 'cffaedfe00000001', false],
      ['extension.so', 'feedfacf00000001', false],
      ['universal', 'cafebabe00000002', false],
      ['Example.class', 'cafebabe00000045', true],
      ['backend.jar', '504b030400000000', true],
      ['short', '00', true],
    ] as const) {
      const path = join(directory, name);
      writeFileSync(path, Buffer.from(bytes, 'hex'));
      expect(ignoreSigningResource(path), name).toBe(ignored);
    }
    const app = join(directory, 'Shifting.app');
    mkdirSync(app);
    expect(ignoreSigningResource(app)).toBe(false);
    expect(ignoreSigningResource(directory)).toBe(true);
    const alias = join(directory, 'java-alias');
    symlinkSync('java', alias);
    expect(ignoreSigningResource(alias)).toBe(true);
  });

  it('leaves the parts a full release carries as their bundles were signed, and signs the link helper', () => {
    const directory = mkdtempSync(join(tmpdir(), 'shifting-signing-test-'));
    directories.push(directory);
    const resources = join(directory, 'Shifting.app', 'Contents', 'Resources');
    for (const file of ['Engine.bundle/Contents/Resources/jre/bin/java', 'Codex.bundle/Contents/Resources/codex/bin/codex', 'client-link/shifting-client-link']) {
      mkdirSync(join(resources, file, '..'), { recursive: true });
      writeFileSync(join(resources, file), Buffer.from('cffaedfe00000001', 'hex'));
    }
    expect(ignoreSigningResource(join(resources, 'Engine.bundle', 'Contents', 'Resources', 'jre', 'bin', 'java'))).toBe(true);
    expect(ignoreSigningResource(join(resources, 'Codex.bundle', 'Contents', 'Resources', 'codex', 'bin', 'codex'))).toBe(true);
    expect(ignoreSigningResource(join(resources, 'Engine.bundle'))).toBe(true);
    expect(ignoreSigningResource(join(resources, 'client-link', 'shifting-client-link'))).toBe(false);
  });

  it('leaves the iPhone helper with the signature that carries its iCloud entitlements', () => {
    const directory = mkdtempSync(join(tmpdir(), 'shifting-signing-test-'));
    directories.push(directory);
    const helper = join(directory, 'Shifting.app', 'Contents', 'Resources', 'companion', 'ShiftingMacHelper.app');
    mkdirSync(join(helper, 'Contents', 'MacOS'), { recursive: true });
    writeFileSync(join(helper, 'Contents', 'MacOS', 'ShiftingMacHelper'), Buffer.from('cffaedfe00000001', 'hex'));
    expect(ignoreSigningResource(helper)).toBe(true);
    expect(ignoreSigningResource(join(helper, 'Contents', 'MacOS', 'ShiftingMacHelper'))).toBe(true);
  });
});
