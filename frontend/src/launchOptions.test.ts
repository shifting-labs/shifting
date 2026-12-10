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
import { execFile } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import electron from 'electron';
import { build } from 'esbuild';
import { expect, it, vi } from 'vitest';
import { deadline } from './fixtures/browserFixture';
import { refuseLaunchOptions } from './launchOptions';

it('lets a plain launch through and names the options it refuses', () => {
  const show = vi.fn();
  const exit = vi.spyOn(process, 'exit').mockImplementation((() => undefined) as never);
  try {
    refuseLaunchOptions(['/Applications/Shifting.app/Contents/MacOS/Shifting'], show);
    expect(show).not.toHaveBeenCalled();
    expect(exit).not.toHaveBeenCalled();
    refuseLaunchOptions(['/Applications/Shifting.app/Contents/MacOS/Shifting', '--remote-debugging-port=9333'], show);
    expect(show.mock.calls[0][1]).toContain('(--remote-debugging-port=9333)');
    expect(exit).toHaveBeenCalledWith(1);
  }
  finally { exit.mockRestore(); }
});

it('quits before Electron opens the debugging port a launch option asks for', async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-launch-options-'));
  try {
    await build({ entryPoints: [resolve('src/launchOptions.ts')], outfile: join(directory, 'launchOptions.cjs'), bundle: true,
      platform: 'node', format: 'cjs', external: ['electron'], logLevel: 'silent' });
    const script = (name: string, refuse: boolean) => writeFile(join(directory, name), `
      const { app } = require('electron');
      ${refuse ? "require('./launchOptions.cjs').refuseLaunchOptions(process.argv, () => undefined);" : ''}
      require('node:fs').writeFileSync(${JSON.stringify(join(directory, `${name}.ran`))}, '');
      app.whenReady().then(() => setTimeout(() => app.exit(0), 500));
    `);
    await script('open.cjs', false);
    await script('refused.cjs', true);
    const environment = { ...process.env };
    delete environment.ELECTRON_RUN_AS_NODE;
    const executable = electron as unknown as string;
    const run = (name: string) => {
      const args = [join(directory, name), '--remote-debugging-port=0', `--user-data-dir=${join(directory, `${name}.profile`)}`];
      const headless = process.platform === 'linux' && !process.env.DISPLAY;
      return promisify(execFile)(headless ? 'xvfb-run' : executable, headless ? ['-a', executable, ...args] : args,
        { env: environment, timeout: deadline(20_000), killSignal: 'SIGKILL' }).then(() => 0, (error: { code?: unknown }) => error.code);
    };
    // Without the check the port opens, and Electron says so in this file: the check below would see it.
    expect(await run('open.cjs')).toBe(0);
    expect(existsSync(join(directory, 'open.cjs.profile', 'DevToolsActivePort'))).toBe(true);
    expect(await run('refused.cjs')).toBe(1);
    expect(existsSync(join(directory, 'refused.cjs.ran'))).toBe(false);
    expect(existsSync(join(directory, 'refused.cjs.profile', 'DevToolsActivePort'))).toBe(false);
  }
  finally { await rm(directory, { recursive: true, force: true }); }
}, deadline(60_000));
