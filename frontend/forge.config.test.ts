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
import { execFileSync, execSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, it, vi } from 'vitest';
import config from './forge.config';

vi.mock('node:child_process', async importOriginal => ({
  ...await importOriginal<typeof import('node:child_process')>(), execFileSync: vi.fn(), execSync: vi.fn(),
}));
it('names the app under the project, beside its iPhone app and helper', () => {
  expect(config.packagerConfig?.appBundleId).toBe('io.github.shifting-labs.shifting');
});

it('builds the current backend for packaging and skips it during desktop startup', async () => {
  const generate = config.hooks?.generateAssets;
  const prePackage = config.hooks?.prePackage;
  if (typeof generate !== 'function' || typeof prePackage !== 'function') throw new Error('Missing packaging hooks');
  vi.mocked(execSync).mockClear();
  await generate(config as Parameters<typeof generate>[0], 'darwin', 'arm64');
  expect(execSync).not.toHaveBeenCalled();
  await prePackage(config as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
  expect(execSync).toHaveBeenCalledWith(expect.stringMatching(/^mvn .* clean package$/), {
    cwd: join(__dirname, '..', 'backend'), stdio: 'inherit',
  });
});

it('builds the dictation helper when it can, requires it in a package, and ships it with a mic usage string', async () => {
  const generate = config.hooks?.generateAssets;
  const prePackage = config.hooks?.prePackage;
  if (typeof generate !== 'function' || typeof prePackage !== 'function') throw new Error('Missing packaging hooks');
  const helper = (...flags: string[]) => [process.execPath, ['scripts/dictation-helper.mjs', 'darwin-arm64', ...flags],
    { cwd: join(__dirname, '..'), stdio: 'inherit' }];
  await generate(config as Parameters<typeof generate>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...helper('--optional'));
  vi.mocked(execFileSync).mockClear();
  await prePackage(config as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...helper());
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'vendor', 'dictation'));
  expect(config.packagerConfig?.extendInfo).toMatchObject({ NSMicrophoneUsageDescription: expect.stringContaining('dictation'),
    NSLocalNetworkUsageDescription: expect.stringContaining('iPhone'), NSBonjourServices: ['_shifting._tcp'],
    CFBundleURLTypes: [{ CFBundleURLName: 'Web site URL', CFBundleURLSchemes: ['http', 'https'] }, { CFBundleURLName: 'Remote server invite', CFBundleURLSchemes: ['shifting'] }], NSLocationUsageDescription: expect.stringContaining('location') });
});

it('puts the recorded Codex, from a local install when one is named, in a part of its own with the engine and the editor', async () => {
  const prePackage = config.hooks?.prePackage;
  if (typeof prePackage !== 'function') throw new Error('Missing packaging hook');
  vi.mocked(execFileSync).mockClear();
  vi.stubEnv('SHIFTING_CODEX_FROM', '/opt/codex/vendor');
  try {
    await prePackage(config as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
  } finally {
    vi.unstubAllEnvs();
  }
  const script = (...args: string[]) => [process.execPath, args, { cwd: join(__dirname, '..'), stdio: 'inherit' }];
  const calls = vi.mocked(execFileSync).mock.calls.map(call => (call[1] as string[] | undefined)?.[0]);
  expect(execFileSync).toHaveBeenCalledWith(...script('scripts/codex-bundle.mjs', 'darwin-arm64', '--from', '/opt/codex/vendor'));
  expect(execFileSync).toHaveBeenCalledWith(...script('scripts/part-bundles.mjs', 'darwin-arm64'));
  expect(calls.indexOf('scripts/part-bundles.mjs')).toBeGreaterThan(calls.indexOf('scripts/codex-bundle.mjs'));
  expect(calls.indexOf('scripts/part-bundles.mjs')).toBeGreaterThan(calls.indexOf('scripts/java-runtime.mjs'));
  // The small app leaves the parts out, and carries the link helper a client of your account runs.
  expect(execFileSync).toHaveBeenCalledWith(...script('scripts/client-link.mjs', 'darwin-arm64'));
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'vendor', 'client-link'));
  expect((config.packagerConfig?.extraResource as string[]).filter(path => /vendor\/(parts|codex|jre|ide)/.test(path))).toEqual([]);
});

it('carries the parts in the last full release, and keeps the latest release’s zip of each part that didn’t change', async () => {
  vi.stubEnv('SHIFTING_CARRY_PARTS', '1');
  vi.stubEnv('SHIFTING_REUSE_PARTS', '1');
  try {
    vi.resetModules();
    const full = (await import('./forge.config')).default;
    expect(full.packagerConfig?.extraResource).toEqual(expect.arrayContaining(['Engine.bundle', 'Editor.bundle', 'Codex.bundle', 'parts.json']
      .map(name => join(__dirname, 'vendor', 'parts', name))));
    const prePackage = full.hooks?.prePackage;
    if (typeof prePackage !== 'function') throw new Error('Missing packaging hook');
    vi.mocked(execFileSync).mockClear();
    await prePackage(full as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
    expect(execFileSync).toHaveBeenCalledWith(process.execPath, ['scripts/part-bundles.mjs', 'darwin-arm64', '--reuse'], { cwd: join(__dirname, '..'), stdio: 'inherit' });
  } finally {
    vi.unstubAllEnvs();
  }
});

it('builds the optional development companion and includes the whole app bundle in packages', async () => {
  const generate = config.hooks?.generateAssets;
  const prePackage = config.hooks?.prePackage;
  if (typeof generate !== 'function' || typeof prePackage !== 'function') throw new Error('Missing packaging hooks');
  const helper = (...flags: string[]) => [process.execPath, ['scripts/companion-helper.mjs', 'darwin-arm64', ...flags],
    { cwd: join(__dirname, '..'), stdio: 'inherit' }];
  await generate(config as Parameters<typeof generate>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...helper('--optional'));
  vi.mocked(execFileSync).mockClear();
  await prePackage(config as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...helper());
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'vendor', 'companion'));
});

it('builds the small Mac apps when it can, requires them in a package, and ships them', async () => {
  const generate = config.hooks?.generateAssets;
  const prePackage = config.hooks?.prePackage;
  if (typeof generate !== 'function' || typeof prePackage !== 'function') throw new Error('Missing packaging hooks');
  const app = (...flags: string[]) => [process.execPath, ['scripts/mac-apps.mjs', 'darwin-arm64', ...flags],
    { cwd: join(__dirname, '..'), stdio: 'inherit' }];
  vi.mocked(execFileSync).mockClear();
  await generate(config as Parameters<typeof generate>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...app('--optional'));
  vi.mocked(execFileSync).mockClear();
  await prePackage(config as Parameters<typeof prePackage>[0], 'darwin', 'arm64');
  expect(execFileSync).toHaveBeenCalledWith(...app());
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'vendor', 'sleep-permission'));
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'vendor', 'passwords'));
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'open-link'));
});

it('ships the licenses of the fonts and components copied into the app', () => {
  expect(config.packagerConfig?.extraResource).toContain(join(__dirname, 'licenses'));
  for (const [name, text] of [['Geist-OFL.txt', 'SIL Open Font License'], ['Geist-Mono-OFL.txt', 'SIL Open Font License'], ['shadcn-ui-MIT.txt', 'MIT License']]) {
    expect(readFileSync(join(__dirname, 'licenses', name), 'utf8'), name).toContain(text);
  }
});

it('packages a client of your account alone, as Linux’s app: the link helper and the notices, without Mac helpers, parts or node-pty', async () => {
  vi.stubEnv('SHIFTING_CLIENT_ONLY', '1');
  try {
    vi.resetModules();
    const client = (await import('./forge.config')).default;
    expect(client.packagerConfig?.extraResource).toEqual([join(__dirname, 'vendor', 'client-link'), join(__dirname, 'licenses')]);
    const { prePackage, generateAssets, packageAfterCopy } = client.hooks ?? {};
    if (typeof prePackage !== 'function' || typeof generateAssets !== 'function' || typeof packageAfterCopy !== 'function') throw new Error('Missing packaging hooks');
    vi.mocked(execFileSync).mockClear();
    vi.mocked(execSync).mockClear();
    await generateAssets(client as Parameters<typeof generateAssets>[0], 'linux', 'x64');
    await prePackage(client as Parameters<typeof prePackage>[0], 'linux', 'x64');
    await packageAfterCopy(client as Parameters<typeof packageAfterCopy>[0], '/nowhere', '44.5.1', 'linux', 'x64');
    expect(vi.mocked(execFileSync).mock.calls).toEqual([[process.execPath, ['scripts/client-link.mjs', 'linux-x64'], { cwd: join(__dirname, '..'), stdio: 'inherit' }]]);
    expect(execSync).not.toHaveBeenCalled();
  } finally {
    vi.unstubAllEnvs();
  }
});
