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
import { execFileSync, spawnSync } from 'node:child_process';
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';

const darwin = { skip: process.platform !== 'darwin' };

async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'shifting-mac-apps-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const script = join(root, 'scripts', 'mac-apps.mjs');
  const source = join(root, 'frontend', 'sleep-permission', 'SleepPermission.swift');
  const tools = join(root, 'tools with spaces');
  const target = join(root, 'frontend', 'vendor', 'sleep-permission');
  const passwords = join(root, 'frontend', 'vendor', 'passwords');
  await mkdir(join(root, 'scripts'));
  await mkdir(join(root, 'frontend', 'sleep-permission'), { recursive: true });
  await mkdir(join(root, 'frontend', 'passwords'), { recursive: true });
  await mkdir(join(root, 'build'));
  await mkdir(tools);
  await copyFile(new URL('./mac-apps.mjs', import.meta.url), script);
  await writeFile(source, 'print("hello")\n');
  await writeFile(join(root, 'frontend', 'passwords', 'Passwords.swift'), 'print("passwords")\n');
  await writeFile(join(root, 'build', 'icon.icns'), 'icon');
  await writeFile(join(tools, 'xcrun'), `#!${process.execPath}
const fs = require('node:fs');
const path = require('node:path');
const args = process.argv.slice(2);
if (process.env.NO_SWIFT) process.exit(1);
if (args[0] === 'swiftc' && args[1] === '--version') { console.log('Apple Swift version 6.3.3'); process.exit(0); }
require('node:assert/strict').equal(args[args.indexOf('-target') + 1], process.env.EXPECT_TARGET);
fs.appendFileSync(path.join(process.env.FAKE_TOOLS, 'calls'), 'swiftc\\n');
fs.writeFileSync(args[args.indexOf('-o') + 1], 'app', { mode: 0o755 });
`, { mode: 0o755 });
  await writeFile(join(tools, 'codesign'), `#!${process.execPath}
require('node:fs').appendFileSync(require('node:path').join(process.env.FAKE_TOOLS, 'calls'), 'codesign ' + process.argv.slice(2).join(' ') + '\\n');
`, { mode: 0o755 });
  const run = (args = [], env = {}) => spawnSync(process.execPath, [script, ...args], {
    env: { ...process.env, PATH: tools, FAKE_TOOLS: tools, EXPECT_TARGET: `${process.arch === 'arm64' ? 'arm64' : 'x86_64'}-apple-macos14.0`, ...env },
    encoding: 'utf8',
  });
  const calls = async () => (await readFile(join(tools, 'calls'), 'utf8').catch(() => '')).split('\n').filter(Boolean);
  return { root, source, target, passwords, run, calls };
}

test('builds each app named Shifting and signed, reuses them, and rebuilds the one that changed', darwin, async t => {
  const { root, source, target, passwords, run, calls } = await fixture(t);
  const built = run();
  assert.equal(built.status, 0, built.stderr);
  const contents = join(target, 'Shifting Sleep.app', 'Contents');
  assert.equal(await readFile(join(contents, 'MacOS', 'shifting-sleep-permission'), 'utf8'), 'app');
  assert.equal(await readFile(join(contents, 'Resources', 'Shifting.icns'), 'utf8'), 'icon');
  const info = await readFile(join(contents, 'Info.plist'), 'utf8');
  assert.match(info, /<key>CFBundleDisplayName<\/key><string>Shifting<\/string>/);
  assert.match(info, /<key>CFBundleName<\/key><string>Shifting<\/string>/);
  assert.match(info, /<key>LSUIElement<\/key><true\/>/);
  assert.equal((await calls())[0], 'swiftc');
  assert.match((await calls())[1], /^codesign --force --sign - .*Shifting Sleep\.app$/);
  const passwordsInfo = await readFile(join(passwords, 'Shifting Passwords.app', 'Contents', 'Info.plist'), 'utf8');
  assert.match(passwordsInfo, /<key>CFBundleDisplayName<\/key><string>Shifting<\/string>/);
  assert.match(passwordsInfo, /<key>CFBundleIdentifier<\/key><string>io\.github\.shifting-labs\.shifting\.passwords<\/string>/);
  assert.equal(await readFile(join(passwords, 'Shifting Passwords.app', 'Contents', 'MacOS', 'shifting-passwords'), 'utf8'), 'app');
  assert.match((await calls())[3], /^codesign --force --sign - .*Shifting Passwords\.app$/);

  const cached = run();
  assert.equal(cached.status, 0, cached.stderr);
  assert.equal(cached.stdout.match(/already built/g)?.length, 2);
  assert.equal((await calls()).length, 4);
  await writeFile(source, 'print("changed")\n');
  assert.equal(run().status, 0);
  assert.equal((await calls()).filter(call => call === 'swiftc').length, 3);
  await writeFile(join(root, 'build', 'icon.icns'), 'new icon');
  assert.equal(run().status, 0);
  assert.equal((await calls()).filter(call => call === 'swiftc').length, 5);
});

test('goes on without Swift only when asked to, and builds only for macOS', darwin, async t => {
  const { run } = await fixture(t);
  const required = run([], { NO_SWIFT: '1' });
  assert.notEqual(required.status, 0);
  assert.match(required.stderr, /requires Swift/);
  const optional = run(['--optional'], { NO_SWIFT: '1' });
  assert.equal(optional.status, 0, optional.stderr);
  assert.match(optional.stderr, /skipped/);
  const linux = run(['linux-x64']);
  assert.notEqual(linux.status, 0);
  assert.match(linux.stderr, /only for macOS/);
});

// The real source, compiled, with AppleScript itself reading the shell script it would hand to root.
test('asks root to run exactly the rule for this one user, and refuses any other name', darwin, async t => {
  try { execFileSync('xcrun', ['--find', 'swiftc'], { stdio: 'ignore' }); }
  catch { t.skip('Swift is not installed'); return; }
  const folder = await mkdtemp(join(tmpdir(), 'shifting-sleep-permission-real-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const binary = join(folder, 'shifting-sleep-permission');
  execFileSync('xcrun', ['swiftc', '-parse-as-library', '-swift-version', '6', new URL('../frontend/sleep-permission/SleepPermission.swift', import.meta.url).pathname,
    '-o', binary]);
  const shell = action => {
    const source = execFileSync(binary, ['--source', action, 'someone'], { encoding: 'utf8' });
    const literal = source.slice('do shell script '.length, source.indexOf(' with administrator privileges'));
    assert.match(source, /with administrator privileges with prompt "Shifting wants to /);
    return execFileSync('osascript', ['-e', `return ${literal}`], { encoding: 'utf8' }).replace(/\n$/, '');
  };
  assert.equal(shell('allow'), [
    'set -e',
    'f=$(/usr/bin/mktemp /private/tmp/shifting-lid.XXXXXX)',
    'trap \'/bin/rm -f "$f"\' EXIT',
    '/usr/bin/printf \'%s ALL=(root) NOPASSWD: /usr/bin/pmset -a disablesleep 0, /usr/bin/pmset -a disablesleep 1\\n\' \'someone\' > "$f"',
    '/usr/sbin/visudo -cf "$f" > /dev/null',
    '/usr/bin/grep -q \'^#includedir /private/etc/sudoers.d\' /etc/sudoers',
    '/usr/bin/install -m 0440 -o root -g wheel "$f" /private/etc/sudoers.d/shifting-lid-closed',
  ].join('\n'));
  assert.equal(shell('remove'), '/usr/bin/pmset -a disablesleep 0\n/bin/rm -f /private/etc/sudoers.d/shifting-lid-closed');
  for (const name of ['tester\n', 'tester\nALL ALL=(ALL) ALL', "tester'x", 'Tester', '', 'a/b', 'abcdefghijklmnopqrstuvwxyz0123456']) {
    assert.equal(spawnSync(binary, ['allow', name]).status, 2, JSON.stringify(name));
  }
  assert.equal(spawnSync(binary, ['grant', 'tester']).status, 2);
});

// The real source, compiled: it refuses what isn't a browser's key or a reason to show, and says when a key isn't saved.
test('reads only a listed browser key and refuses bad use, without asking anyone', darwin, async t => {
  try { execFileSync('xcrun', ['--find', 'swiftc'], { stdio: 'ignore' }); }
  catch { t.skip('Swift is not installed'); return; }
  const folder = await mkdtemp(join(tmpdir(), 'shifting-passwords-real-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const binary = join(folder, 'shifting-passwords');
  execFileSync('xcrun', ['swiftc', '-parse-as-library', '-swift-version', '6', new URL('../frontend/passwords/Passwords.swift', import.meta.url).pathname, '-o', binary]);
  const status = (...args) => spawnSync(binary, args).status;
  assert.equal(status('--browser-key', 'Not A Browser'), 4);
  assert.equal(status('--browser-key', 'Chromium Safe Storage'), 2);
  assert.equal(status('--authenticate', ''), 4);
  assert.equal(status('--authenticate'), 4);
  assert.equal(status('--grant', 'x'), 4);
});
