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
import { MakerZIP } from '@electron-forge/maker-zip';
import { MakerDMG } from '@electron-forge/maker-dmg';
import { VitePlugin } from '@electron-forge/plugin-vite';
import { FusesPlugin } from '@electron-forge/plugin-fuses';
import { FuseV1Options, FuseVersion } from '@electron/fuses';
import { execFileSync, execSync } from 'node:child_process';
import { chmodSync, cpSync } from 'node:fs';
import { join } from 'node:path';
import { APP_BUNDLE_ID, macSigningConfig } from './forge.signing';

// The Spring Boot uber-jar `mvn package` produces, which goes into the engine part and is spawned at runtime by
// frontend/src/backendProcess.ts. Repo root is one level up from this config (frontend/forge.config.ts).
const BACKEND_JAR = join(__dirname, '..', 'backend', 'app', 'target', 'shifting-backend.jar');
const DICTATION = join(__dirname, 'vendor', 'dictation');
const COMPANION = join(__dirname, 'vendor', 'companion');
// The small app named Shifting that asks for the administrator's password for the Lid closed setting.
const SLEEP_PERMISSION = join(__dirname, 'vendor', 'sleep-permission');
const PASSWORDS = join(__dirname, 'vendor', 'passwords');
// The script programs Shifting starts run, through BROWSER, to open a web address as a page here (src/main.ts).
const OPEN_LINK = join(__dirname, 'open-link');
// For what is copied into the app rather than installed, which the dependency license check cannot see: Geist and shadcn/ui.
const LICENSES = join(__dirname, 'licenses');
// The link helper a client of your account runs (scripts/client-link.mjs).
const CLIENT_LINK = join(__dirname, 'vendor', 'client-link');
// What work on a Mac needs beyond the app: the engine (the JAR and its Java runtime), the editor and Codex, as signed bundles that
// releases publish beside the app (scripts/part-bundles.mjs). The last full release carries them too, so an update from it copies
// the ones the next release didn't change; the releases after it leave them out.
const PARTS = join(__dirname, 'vendor', 'parts');
const CARRIED_PARTS = process.env.SHIFTING_CARRY_PARTS === '1'
  ? ['Engine.bundle', 'Editor.bundle', 'Codex.bundle', 'parts.json'].map(name => join(PARTS, name)) : [];
// A client of your account and nothing more, as Linux's app is: the link helper, no Mac helpers, parts or terminal.
const CLIENT_ONLY = process.env.SHIFTING_CLIENT_ONLY === '1';

const config: ForgeConfig = {
  packagerConfig: {
    ...macSigningConfig(),
    // node-pty execs spawn-helper beside pty.node, which cannot run from inside the archive.
    asar: { unpack: '**/node_modules/node-pty/**' },
    // Product name shown in Finder, the menu bar, About box, and the
    // dock — without this Electron defaults to its own name.
    name: 'Shifting',
    appBundleId: APP_BUNDLE_ID,
    // App icon embedded in the .app bundle. Extension is omitted on
    // purpose — electron-packager appends .icns on macOS.
    icon: '../build/icon',
    // extraResource copies each into Contents/Resources/, where process.resourcesPath resolves at runtime.
    extraResource: CLIENT_ONLY ? [CLIENT_LINK, LICENSES] : [DICTATION, COMPANION, SLEEP_PERMISSION, PASSWORDS, OPEN_LINK, CLIENT_LINK, LICENSES, ...CARRIED_PARTS],
    extendInfo: {
      NSMicrophoneUsageDescription: 'Shifting uses the microphone for dictation. Speech is turned into text on this Mac.',
      // The iPhone helper advertises the same-Wi-Fi link, and macOS asks the app that launched it, so the prompt names Shifting.
      NSLocalNetworkUsageDescription: 'Shifting answers your paired iPhone directly on this network, faster than iCloud.',
      NSBonjourServices: ['_shifting._tcp'],
      // macOS asks before a site gets the Mac's location; the user allowed that site in Shifting first.
      NSLocationUsageDescription: 'Shifting shares your location only with web pages you allow.',
      // Claiming web addresses lists Shifting as a default browser in macOS's settings; shifting:// links are invites to a Remote server.
      CFBundleURLTypes: [{ CFBundleURLName: 'Web site URL', CFBundleURLSchemes: ['http', 'https'] }, { CFBundleURLName: 'Remote server invite', CFBundleURLSchemes: ['shifting'] }],
    },
  },
  hooks: {
    prePackage: async (_config, platform, arch) => {
      const root = join(__dirname, '..');
      if (CLIENT_ONLY) {
        execFileSync(process.execPath, ['scripts/client-link.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
        return;
      }
      // A previous build can leave an old JAR or deleted classes in target. CI runs the backend gates separately.
      // skipTests still builds the test jars that other modules depend on.
      // eslint-disable-next-line no-console
      console.log('[forge] building backend JAR…');
      execSync('mvn -B -q -DskipTests -Dcheckstyle.skip=true -Dlicense.skip=true clean package', {
        cwd: join(root, 'backend'),
        stdio: 'inherit',
      });
      if (process.env.SHIFTING_SIGN_RELEASE === '1') {
        execFileSync('bash', ['scripts/sign-backend-macos.sh', BACKEND_JAR], { cwd: root, stdio: 'inherit' });
      }
      execFileSync(process.execPath, ['scripts/java-runtime.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
      // Asset generation may have skipped the helper for lack of the macOS 26 SDK; a package must not.
      execFileSync(process.execPath, ['scripts/dictation-helper.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/companion-helper.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/mac-apps.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
      // SHIFTING_CODEX_FROM names a local Codex install's vendor folder, so a local package needs no download.
      const from = process.env.SHIFTING_CODEX_FROM ? ['--from', process.env.SHIFTING_CODEX_FROM] : [];
      execFileSync(process.execPath, ['scripts/codex-bundle.mjs', `${platform}-${arch}`, ...from], { cwd: root, stdio: 'inherit' });
      // A release keeps the last release's zip of each part that didn't change, so updates download only what changed.
      const reuse = process.env.SHIFTING_REUSE_PARTS === '1' ? ['--reuse'] : [];
      execFileSync(process.execPath, ['scripts/part-bundles.mjs', `${platform}-${arch}`, ...reuse], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/client-link.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
    },
    // The Vite plugin ships only its bundles, so the one runtime native module is copied in: its JS, license and
    // this platform's N-API prebuild, without sources or other platforms.
    packageAfterCopy: async (_config, buildPath, _electronVersion, platform, arch) => {
      // A client-only build has a stand-in in its place (vite.main.config.ts).
      if (CLIENT_ONLY) return;
      const source = join(__dirname, 'node_modules', 'node-pty');
      const target = join(buildPath, 'node_modules', 'node-pty');
      const prebuild = join('prebuilds', `${platform}-${arch}`);
      for (const entry of ['package.json', 'LICENSE', 'lib', prebuild]) {
        cpSync(join(source, entry), join(target, entry), { recursive: true });
      }
      chmodSync(join(target, prebuild, 'spawn-helper'), 0o755);
    },
    generateAssets: async (_config, platform, arch) => {
      if (CLIENT_ONLY) return;
      const root = join(__dirname, '..');
      execFileSync(process.execPath, ['scripts/ide-bundle.mjs', `${platform}-${arch}`], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/dictation-helper.mjs', `${platform}-${arch}`, '--optional'], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/companion-helper.mjs', `${platform}-${arch}`, '--optional'], { cwd: root, stdio: 'inherit' });
      execFileSync(process.execPath, ['scripts/mac-apps.mjs', `${platform}-${arch}`, '--optional'], { cwd: root, stdio: 'inherit' });
    },
  },
  // N-API prebuilds load in any Electron, so nothing is rebuilt against its headers.
  rebuildConfig: { ignoreModules: ['node-pty'] },
  makers: [
    new MakerZIP({}, ['darwin']),
    // LZMA (ULMO) makes a download about 13% smaller than LZFSE (ULFO). appdmg and macOS 14 accept it;
    // the maker's format type predates it.
    new MakerDMG({ format: 'ULMO' as 'ULFO' }, ['darwin']),
  ],
  plugins: [
    new VitePlugin({
      build: [
        {
          entry: 'src/main.ts',
          config: 'vite.main.config.ts',
          target: 'main',
        },
        {
          entry: 'src/preload.ts',
          config: 'vite.main.config.ts',
          target: 'preload',
        },
        { entry: 'src/idePreload.ts', config: 'vite.main.config.ts', target: 'preload' },
        { entry: 'src/noticePreload.ts', config: 'vite.main.config.ts', target: 'preload' },
        // Runs in every web page, in the isolated world, for saved passwords.
        { entry: 'src/webPagePreload.ts', config: 'vite.main.config.ts', target: 'preload' },
      ],
      renderer: [
        { name: 'ide_window', config: 'vite.ide.config.ts' },
        {
          name: 'main_window',
          config: 'vite.renderer.config.ts',
        },
      ],
    }),
    new FusesPlugin({
      version: FuseVersion.V1,
      [FuseV1Options.RunAsNode]: false,
      [FuseV1Options.EnableCookieEncryption]: true,
      [FuseV1Options.EnableNodeOptionsEnvironmentVariable]: false,
      [FuseV1Options.EnableNodeCliInspectArguments]: false,
      [FuseV1Options.EnableEmbeddedAsarIntegrityValidation]: true,
      [FuseV1Options.OnlyLoadAppFromAsar]: true,
    }),
  ],
};

export default config;
