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
import { mkdir, mkdtemp, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, it } from 'vitest';
import { DiskImage } from './forge.dmg';

it('makes a verifiable macOS image with the release filename and cleans up staging', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'shifting-dmg-'));
  try {
    const contents = join(dir, 'Example.app', 'Contents');
    await mkdir(contents, { recursive: true });
    await writeFile(join(contents, 'sample'), 'example');
    const makeDir = join(dir, 'out');
    const name = 'Example-1.2.3-arm64.dmg';
    const images = await new DiskImage().make({
      appName: 'Example', packageJSON: { version: '1.2.3' }, dir, makeDir, targetArch: 'arm64',
    });
    expect(images).toEqual([join(makeDir, name)]);
    expect(await readdir(makeDir)).toEqual([name]);
    execFileSync('/usr/bin/hdiutil', ['verify', '-quiet', images[0]]);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
}, 60_000);
