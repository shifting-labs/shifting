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

import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { PassThrough } from 'node:stream';
import electron from 'electron';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { buildBrowserFixture, deadline } from './browserFixture';
import { electronFixtureLifecycle, reapElectronAfterQuit } from './electronFixtureLifecycle';

it('returns results and exits when two fixtures finish together', async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-fixture-concurrent-'));
  try {
    const entry = join(directory, 'renderer.js');
    await writeFile(entry, 'export function run() { return "completed"; }');
    const fixture = await buildBrowserFixture({
      prefix: 'shifting-fixture-concurrent-app-', entry, global: 'Fixture', timeoutMs: 10_000,
    });
    try {
      const results = await Promise.allSettled([fixture.run<string>(), fixture.run<string>()]);
      expect(results).toEqual(Array(2).fill({ status: 'fulfilled', value: 'completed' }));
    }
    finally { await fixture.dispose(); }
  }
  finally { await rm(directory, { recursive: true, force: true }); }
}, deadline(20_000));

it.each(['parent exit', 'deadline'])('exits a real Electron fixture after %s', async (reason) => {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-fixture-cleanup-'));
  const environment = { ...process.env };
  delete environment.ELECTRON_RUN_AS_NODE;
  const script = join(directory, 'main.cjs');
  const executable = electron as unknown as string;
  const command = process.platform === 'linux' && !process.env.DISPLAY ? 'xvfb-run' : executable;
  const args = command === executable ? [script] : ['-a', executable, script];
  await writeFile(script, `
    const { app, BrowserWindow } = require('electron');
    app.setPath('userData', ${JSON.stringify(join(directory, 'profile'))});
    ${reason === 'parent exit' ? electronFixtureLifecycle(deadline(10_000)) : ''}
    app.whenReady().then(() => {
      new BrowserWindow({ show: false });
      ${reason === 'deadline' ? electronFixtureLifecycle(100) : ''}
      require('node:fs').writeSync(1, 'READY ' + process.pid + '\\n');
    });
  `);
  // A disposable parent lets the test exercise a killed worker without killing Vitest.
  const parent = spawn(process.execPath, ['-e', `
    const child = require('node:child_process').spawn(${JSON.stringify(command)}, ${JSON.stringify(args)}, {
      stdio: ['pipe', 'inherit', 'inherit']
    });
    child.on('exit', code => process.exit(code ?? 1));
  `], { env: environment, stdio: ['ignore', 'pipe', 'pipe'] });
  const closed = once(parent, 'close');
  let fixturePid: number | undefined;
  let stdout = '';
  let stderr = '';
  parent.stdout.on('data', chunk => { stdout += chunk; });
  parent.stderr.on('data', chunk => { stderr += chunk; });
  try {
    await vi.waitFor(() => expect(stdout).toMatch(/READY \d+/), { timeout: deadline(10_000) });
    fixturePid = Number(/READY (\d+)/.exec(stdout)?.[1]);
    if (reason === 'parent exit') parent.kill('SIGKILL');
    expect(await closed).toEqual(reason === 'parent exit' ? [null, 'SIGKILL'] : [1, null]);
    const pid = fixturePid;
    await vi.waitFor(() => expect(() => process.kill(pid, 0)).toThrowError(), { timeout: 5_000 });
    if (reason === 'deadline') expect(stderr).toContain('Electron fixture timed out');
    else expect(stderr).not.toContain('Electron fixture timed out');
  }
  finally {
    parent.kill('SIGKILL');
    if (fixturePid) forceExit(fixturePid);
    await rm(directory, { recursive: true, force: true });
  }
}, deadline(20_000));

it.skipIf(process.platform !== 'darwin')('reaps a real Electron fixture after its final quit callback', async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-fixture-native-exit-'));
  try {
    const entry = join(directory, 'renderer.js');
    await writeFile(entry, 'export function run() { return "completed"; }');
    const fixture = await buildBrowserFixture({ prefix: 'shifting-fixture-native-exit-app-', entry, global: 'Fixture',
      body: 'const results = { pid: process.pid, value: await window.webContents.executeJavaScript("Fixture.run()") };',
    });
    // Simulate native teardown blocking after window destruction and the quit event have completed.
    const stalledExit = `app.on('window-all-closed', () => {});
    Object.defineProperty(app, 'exit', { value: code => {
      for (const window of BrowserWindow.getAllWindows()) window.destroy();
      app.emit('quit', {}, code);
      while (true) {}
    } });`;
    try {
      const result = await fixture.run<{ pid: number; value: string }>({ beforeReady: stalledExit });
      expect(result.value).toBe('completed');
      expect(() => process.kill(result.pid, 0)).toThrowError();

      const exitWithFailure = `const exit = app.exit.bind(app);
      Object.defineProperty(app, 'exit', { value: code => {
        if (code !== 0) return exit(code);
        app.emit('quit', {}, code);
        throw new Error('failed after quit');
      } });`;
      await expect(fixture.run({ beforeReady: exitWithFailure })).rejects.toThrow('failed after quit');
      await expect(fixture.run({ beforeReady: exitWithFailure, setup: 'app.once("quit", () => { throw new Error("quit handler failed"); });' }))
        .rejects.toThrow('quit handler failed');
    }
    finally { await fixture.dispose(); }
  }
  finally { await rm(directory, { recursive: true, force: true }); }
}, deadline(30_000));

describe('macOS shutdown handling', () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it('reaps a successful quit only after the grace period', async () => {
    const { result, stderr, kill, stdout } = simulatedFixture();
    stderr.write('\nquit:');
    stderr.write('0\n');
    vi.advanceTimersByTime(999);
    expect(kill).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    await expect(result).resolves.toEqual({ stdout });
    expect(kill.mock.calls).toEqual([['SIGKILL']]);
  });

  it.each([
    [[1]],
    [[0, 1]],
    [[1, 0]],
  ])('rejects acknowledged stalls with quit codes %j', async (codes) => {
    const { result, stderr, kill, killed } = simulatedFixture();
    const rejected = expect(result).rejects.toBe(killed);
    for (const code of codes) stderr.write(`\nquit:${code}\n`);
    vi.advanceTimersByTime(1000);
    await rejected;
    expect(kill.mock.calls).toEqual([['SIGKILL']]);
  });

  it('reports a failed acknowledgement even after a clean process exit', async () => {
    const { result, stderr, complete, kill, stdout } = simulatedFixture();
    const rejected = expect(result).rejects.toThrow('failed after quit');
    stderr.write('\nquit:0\nfailed after quit\nquit:1\n');
    complete({ stdout });
    await rejected;
    vi.advanceTimersByTime(1000);
    expect(kill).not.toHaveBeenCalled();
  });

  it('rejects a hard kill without a quit acknowledgement even with valid results', async () => {
    const { result, fail, kill, killed } = simulatedFixture();
    const rejected = expect(result).rejects.toBe(killed);
    vi.advanceTimersByTime(1000);
    expect(kill).not.toHaveBeenCalled();
    fail(killed);
    await rejected;
  });
});

function simulatedFixture() {
  const stdout = '"completed"\n';
  const killed = Object.assign(new Error('fixture killed'), { code: null, signal: 'SIGKILL', killed: true, stdout });
  const { promise, resolve: complete, reject: fail } = Promise.withResolvers<{ stdout: string }>();
  const stderr = new PassThrough();
  const kill = vi.fn(() => {
    fail(killed);
    return true;
  });
  const running = Object.assign(promise, { child: { stderr, kill, exitCode: null, signalCode: null, killed: false } });
  return { result: reapElectronAfterQuit(running, 'quit:', 1000), stderr, kill, killed, complete, fail, stdout };
}

function forceExit(pid: number): void {
  try { process.kill(pid, 'SIGKILL'); }
  catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ESRCH') throw error; }
}
