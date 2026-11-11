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
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, readdir, rm, stat, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';

const FILES = { 'bin/codex': 'codex', 'bin/codex-code-mode-host': 'host', 'codex-path/rg': 'rg' };

async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'bytequay-codex-bundle-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const scripts = join(root, 'scripts');
  await mkdir(scripts);
  for (const name of ['codex-bundle.mjs', 'codex-release.mjs']) {
    await cp(new URL(`./${name}`, import.meta.url), join(scripts, name));
  }
  await cp(new URL('./codex-notices', import.meta.url), join(scripts, 'codex-notices'), { recursive: true });
  await writeFile(join(root, 'LICENSE'), 'Apache License\n');
  await mkdir(join(root, 'backend'));
  await writeFile(join(root, 'backend', 'pom.xml'), '<properties>\n  <shifting-codej.version>9.9.9-1</shifting-codej.version>\n</properties>\n');

  const source = join(root, 'codex install');
  const contents = { 'codex-package.json': JSON.stringify({ version: '9.9.9', entrypoint: 'bin/codex', pathDir: 'codex-path' }), ...FILES };
  const lines = ['# test checksums'];
  for (const [file, text] of Object.entries(contents)) {
    await mkdir(join(source, file, '..'), { recursive: true });
    await writeFile(join(source, file), text);
    lines.push(`osx-aarch_64/${file}=${createHash('sha256').update(text).digest('hex')}`);
  }
  // The checksums come from the shifting-codej jar in the local Maven repository of HOME, which the test points at root.
  const classes = join(root, 'classes');
  const recorded = join(classes, 'io', 'github', 'shiftinglabs', 'codej', 'sdk', 'impl');
  await mkdir(recorded, { recursive: true });
  await writeFile(join(recorded, 'codex-checksums.properties'), `${lines.join('\n')}\n`);
  const release = join(root, '.m2', 'repository', 'io', 'github', 'shifting-labs', 'shifting-codej', '9.9.9-1');
  await mkdir(release, { recursive: true });
  assert.equal(spawnSync('zip', ['-q', '-r', join(release, 'shifting-codej-9.9.9-1.jar'), 'io'], { cwd: classes }).status, 0);
  return { root, script: join(scripts, 'codex-bundle.mjs'), source, target: join(root, 'frontend', 'vendor', 'codex') };
}

function bundle({ root, script }, ...args) {
  return spawnSync(process.execPath, [script, ...args], { encoding: 'utf8', env: { ...process.env, HOME: root } });
}

test('copies the recorded Codex files with their notices, runnable, and reuses them', async t => {
  const setup = await fixture(t);

  const first = bundle(setup, 'darwin-arm64', '--from', setup.source);
  assert.equal(first.status, 0, first.stderr);
  assert.match(first.stdout, /ready Codex 9\.9\.9 for darwin-arm64/);
  for (const [file, text] of Object.entries(FILES)) {
    assert.equal(await readFile(join(setup.target, file), 'utf8'), text);
    assert.equal((await stat(join(setup.target, file))).mode & 0o777, 0o755, file);
  }
  assert.deepEqual((await readdir(join(setup.target, 'notices'))).sort(),
    ['LICENSE.codex.txt', 'LICENSE.ratatui.txt', 'LICENSE.ripgrep.txt', 'NOTICE.codex.txt']);
  assert.equal(await readFile(join(setup.target, 'notices', 'LICENSE.codex.txt'), 'utf8'), 'Apache License\n');

  const again = bundle(setup, 'darwin-arm64');
  assert.equal(again.status, 0, again.stderr);
  assert.match(again.stdout, /already present/);
});

test('checks a bundled Codex against the recorded files', async t => {
  const setup = await fixture(t);
  assert.equal(bundle(setup, 'darwin-arm64', '--from', setup.source).status, 0);
  assert.equal(bundle(setup, 'darwin-arm64', '--check', setup.target).status, 0);

  await writeFile(join(setup.target, 'codex-path', 'rg'), 'resigned');
  const changed = bundle(setup, 'darwin-arm64', '--check', setup.target);

  assert.equal(changed.status, 1);
  assert.match(changed.stderr, /is not Codex 9\.9\.9 as the agent SDK records it/);
});

test('refuses a file the agent SDK does not record and leaves no bundle', async t => {
  const setup = await fixture(t);
  await writeFile(join(setup.source, 'bin', 'codex'), 'changed');

  const result = bundle(setup, 'darwin-arm64', '--from', setup.source);

  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /bin\/codex .* is not the file the agent SDK records/);
  await assert.rejects(stat(setup.target));
  assert.deepEqual(await readdir(join(setup.root, 'frontend', 'vendor')), []);
});

test('refuses an architecture the agent SDK records no checksums for', async t => {
  const setup = await fixture(t);

  const result = bundle(setup, 'darwin-x64', '--from', setup.source);

  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /records no checksums for Codex 9\.9\.9 on osx-x86_64/);
});
