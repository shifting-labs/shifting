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
import type { ForgeConfig } from '@electron-forge/shared-types';
import { closeSync, lstatSync, mkdtempSync, openSync, readFileSync, readSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// The project's own ID, beside its iPhone app and helper. The sidebar updater can't cross a change of it.
export const APP_BUNDLE_ID = 'io.github.shifting-labs.shifting';

/** The browser's Touch ID passkeys live in this keychain group; only a signed release is entitled to it. */
export function passkeyKeychainGroup(env: NodeJS.ProcessEnv = process.env): string {
  return env.SHIFTING_SIGN_RELEASE === '1' ? `${env.APPLE_TEAM_ID?.trim()}.${APP_BUNDLE_ID}.webauthn` : '';
}

/** osx-sign's own app entitlements plus the identity and keychain group the app's provisioning profile grants. */
function appEntitlements(team: string, group: string): string {
  const defaults = readFileSync(require.resolve('@electron/osx-sign/entitlements/default.darwin.plist'), 'utf8');
  const granted = `<key>com.apple.application-identifier</key><string>${team}.${APP_BUNDLE_ID}</string>`
    + `<key>com.apple.developer.team-identifier</key><string>${team}</string>`
    + `<key>keychain-access-groups</key><array><string>${group}</string></array>`;
  const file = join(mkdtempSync(join(tmpdir(), 'shifting-entitlements-')), 'app.plist');
  writeFileSync(file, defaults.replace('</dict>', `${granted}</dict>`));
  return file;
}

// osx-sign otherwise signs arbitrary binary resources (including JARs and ASARs)
// using extended attributes, which do not survive every distribution format.
export function ignoreSigningResource(path: string): boolean {
  // Codex keeps OpenAI's own signature, and the agent SDK's checksums of the files OpenAI built.
  if (path.includes('/Contents/Resources/codex/')) return true;
  // The iPhone helper is already signed with its own entitlements and profile (scripts/companion-helper.mjs); re-signing drops iCloud.
  if (path.includes('/Contents/Resources/companion/')) return true;
  const stat = lstatSync(path);
  if (stat.isSymbolicLink()) return true;
  if (stat.isDirectory()) return !/\.(app|framework)$/.test(path);
  const file = openSync(path, 'r');
  try {
    const header = Buffer.alloc(8);
    if (readSync(file, header, 0, 8, 0) < 8) return true;
    const magic = header.readUInt32BE(0);
    if (magic === 0xcafebabe || magic === 0xcafebabf) {
      // Java class files share the fat Mach-O magic, but have a version here.
      return header.readUInt32BE(4) > 32;
    }
    return ![0xfeedface, 0xcefaedfe, 0xfeedfacf, 0xcffaedfe, 0xbebafeca, 0xbfbafeca].includes(magic);
  } finally {
    closeSync(file);
  }
}

export function macSigningConfig(env: NodeJS.ProcessEnv = process.env): ForgeConfig['packagerConfig'] {
  if (env.SHIFTING_SIGN_RELEASE !== '1') return {};
  const required = (name: string): string => {
    const value = env[name]?.trim();
    if (!value) throw new Error(`Signed releases require ${name}`);
    return value;
  };
  const identity = required('APPLE_SIGNING_IDENTITY');
  if (!identity.startsWith('Developer ID Application: ')) throw new Error('A Developer ID Application identity is required');
  const keychain = required('SHIFTING_SIGNING_KEYCHAIN');
  const team = required('APPLE_TEAM_ID');
  if (!/^[A-Z0-9]{10}$/.test(team)) throw new Error('APPLE_TEAM_ID must be the 10-character team identifier');
  const entitlements = appEntitlements(team, passkeyKeychainGroup(env));
  return {
    osxSign: {
      identity,
      keychain,
      type: 'distribution',
      preAutoEntitlements: false,
      // macOS starts an app claiming a keychain group only when its embedded profile grants it.
      provisioningProfile: required('SHIFTING_APP_PROFILE'),
      ignore: ignoreSigningResource,
      optionsForFile: path => {
        if (path.includes('/Contents/Resources/jre/')) {
          return { entitlements: join(__dirname, '..', 'build', 'entitlements-java.plist') };
        }
        if (path.includes('/Contents/Resources/lab/')) {
          return { entitlements: join(__dirname, '..', 'build', 'entitlements-python.plist') };
        }
        // Only the app itself is covered by the profile; its helpers keep osx-sign's defaults.
        if (!path.includes('.app/')) return { entitlements };
        return {};
      },
    },
    osxNotarize: {
      keychain,
      keychainProfile: required('SHIFTING_NOTARY_PROFILE'),
    },
  };
}
