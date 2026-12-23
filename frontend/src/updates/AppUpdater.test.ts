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
import { createHash } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { existsSync, readFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AppUpdater } from './AppUpdater';
import { newerRelease, RELEASES_URL } from './contracts';

const mocks = vi.hoisted(() => ({
  app: { isPackaged: true, getVersion: () => '0.5.5' },
  native: { on: vi.fn(), setFeedURL: vi.fn(), checkForUpdates: vi.fn(), quitAndInstall: vi.fn() },
  confirm: vi.fn(),
  // A Mac whose parts this release didn't change, unless a test says otherwise.
  changedParts: vi.fn(), stageParts: vi.fn(),
}));
vi.mock('electron', () => ({ app: mocks.app, autoUpdater: mocks.native, dialog: { showMessageBox: mocks.confirm } }));
vi.mock('../parts', async original => ({ ...await original<typeof import('../parts')>(), changedParts: mocks.changedParts, stageParts: mocks.stageParts }));
const zip = new Uint8Array(1024).fill(7);
const manifest = (version = '0.6.0') => ({ version, name: version, url: `${RELEASES_URL}/download/v${version}/Shifting-darwin-arm64-${version}.zip`,
  sha256: createHash('sha256').update(zip).digest('hex'), size: zip.byteLength });
let events: EventEmitter;
let send = vi.fn();
let download = vi.fn((): BodyInit => zip);
let fetcher = vi.fn<[string, RequestInit?], Promise<Response>>();
let updater: AppUpdater;
let running = vi.fn<[], Promise<boolean>>();
let shutdown = vi.fn<[], Promise<void>>();
beforeEach(() => {
  vi.useFakeTimers(); vi.clearAllMocks();
  vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
  vi.stubGlobal('process', { ...process, platform: 'darwin', arch: 'arm64', mas: false });
  mocks.app.isPackaged = true;
  mocks.confirm.mockResolvedValue({ response: 1 });
  mocks.changedParts.mockReturnValue([]);
  mocks.stageParts.mockResolvedValue(undefined);
  events = new EventEmitter();
  mocks.native.on.mockImplementation((event, handler) => events.on(event, handler));
  download = vi.fn((): BodyInit => zip);
  fetcher = vi.fn(async (url: string) => new Response(url.endsWith('.zip') ? download() : JSON.stringify(manifest())));
  vi.stubGlobal('fetch', fetcher);
  running = vi.fn<[], Promise<boolean>>().mockResolvedValue(false);
  shutdown = vi.fn<[], Promise<void>>().mockResolvedValue(undefined);
  send = vi.fn();
  updater = new AppUpdater(() => ({ isDestroyed: () => false, webContents: { send } }) as never, running, shutdown);
});
afterEach(() => { updater.stop(); vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
async function start() { updater.start(); await vi.advanceTimersByTimeAsync(0); }
async function downloadWhileBusy() {
  running.mockResolvedValue(true);
  await start(); await updater.install();
  events.emit('update-downloaded'); await vi.advanceTimersByTimeAsync(0);
  expect(updater.read().status).toBe('downloaded');
}
/** The local feed Squirrel was given, and the zip it names. */
function feed() {
  const path = fileURLToPath(mocks.native.setFeedURL.mock.calls[0][0].url);
  return { path, zip: readFileSync(fileURLToPath(JSON.parse(readFileSync(path, 'utf8')).url)) };
}

it('checks metadata on startup and hourly without downloading, and hides equal or older versions', async () => {
  await start();
  expect(updater.read()).toEqual({ status: 'available', version: '0.6.0', total: 1024 });
  expect(mocks.native.checkForUpdates).not.toHaveBeenCalled();
  fetcher.mockResolvedValueOnce(new Response(JSON.stringify(manifest('0.5.5'))));
  await vi.advanceTimersByTimeAsync(60 * 60_000);
  expect(updater.read()).toEqual({ status: 'idle' });
  expect(newerRelease(manifest('0.5.4'), '0.5.5', 'arm64')).toBeNull();
  expect(newerRelease(manifest('0.10.0'), '0.9.9', 'arm64')).toBe('0.10.0');
  // A test version takes its own release and any later one, and never the release before it.
  expect(['0.6.9', '0.7.0', '0.7.1', '0.8.0'].map(version => newerRelease(manifest(version), '0.7.0-rc.4', 'arm64'))).toEqual([null, '0.7.0', '0.7.1', '0.8.0']);
  expect(newerRelease(manifest('0.7.0'), '0.7.1-rc.1', 'arm64')).toBeNull();
  expect(() => newerRelease(manifest('0.7.0'), 'test', 'arm64')).toThrow();
});
it.each(['0.6.0-beta.1', '01.6.0', '0.6', '9007199254740992.0.0'])('rejects a non-stable or invalid version %s', version => {
  expect(() => newerRelease(manifest(version), '0.5.5', 'arm64')).toThrow();
});
it('rejects foreign downloads, a wrong architecture, absent checksums, and an inconsistent name', () => {
  for (const change of [{ url: 'https://example.test/update.zip' }, { sha256: null }, { size: -1 }, { name: '0.7.0' }]) {
    expect(() => newerRelease({ ...manifest(), ...change }, '0.5.5', 'arm64')).toThrow();
  }
  expect(() => newerRelease(manifest(), '0.5.5', 'x64')).toThrow();
});
it.each(['development', 'unsigned', 'linux', 'mas'])('does not check from %s builds', async mode => {
  if (mode === 'development') mocks.app.isPackaged = false;
  if (mode === 'unsigned') vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', false);
  if (mode === 'linux') vi.stubGlobal('process', { ...process, platform: 'linux' });
  if (mode === 'mas') vi.stubGlobal('process', { ...process, mas: true });
  await start(); await updater.install();
  expect(fetcher).not.toHaveBeenCalled();
  expect(mocks.native.checkForUpdates).not.toHaveBeenCalled();
});
it('downloads only after a click, pins the release, ignores repeat clicks, and restarts after shutdown', async () => {
  await start(); await Promise.all([updater.install(), updater.install()]);
  expect(mocks.confirm).not.toHaveBeenCalled();
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([`${RELEASES_URL}/latest/download/update-darwin-arm64.json`,
    `${RELEASES_URL}/download/v0.6.0/update-darwin-arm64.json`, manifest().url]);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  const { path, zip: handed } = feed();
  expect(handed.equals(zip)).toBe(true);
  let finish!: () => void;
  shutdown.mockReturnValue(new Promise<void>(resolve => { finish = resolve; }));
  events.emit('update-downloaded'); events.emit('update-downloaded');
  await vi.advanceTimersByTimeAsync(0);
  expect(updater.read().status).toBe('restarting');
  expect(shutdown).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).not.toHaveBeenCalled();
  finish(); await vi.advanceTimersByTimeAsync(0);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
  await vi.waitFor(() => expect(existsSync(dirname(path))).toBe(false));
});
it('reports download progress in whole percents and holds 100% until the checksum passes', async () => {
  download.mockImplementation(() => new ReadableStream({
    start(controller) { for (let at = 0; at < zip.byteLength; at += 256) controller.enqueue(zip.slice(at, at + 256)); controller.close(); },
  }));
  await start(); await updater.install();
  const progress = send.mock.calls.map(([, state]) => (state as { progress?: number }).progress).filter(value => value !== undefined);
  expect(progress).toEqual([0, 0.25, 0.5, 0.75, 0.99, 1]);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
});
it('marks a quiet download stalled after 30 s, clears it at the next byte, and gives up after five minutes', async () => {
  let push!: ReadableStreamDefaultController<Uint8Array>;
  fetcher.mockImplementation(async (url, init) => new Response(url.endsWith('.zip') ? new ReadableStream({ start(controller) {
    push = controller;
    init?.signal?.addEventListener('abort', () => controller.error(new DOMException('Aborted', 'AbortError')));
  } }) : JSON.stringify(manifest())));
  await start(); const installing = updater.install();
  // The zip is written to disk, so each chunk lands after real file I/O, not after a timer.
  await vi.waitFor(() => expect(push).toBeDefined());
  push.enqueue(zip.slice(0, 256));
  await vi.waitFor(() => expect(updater.read()).toMatchObject({ progress: 0.25, received: 256, total: 1024 }));
  await vi.advanceTimersByTimeAsync(30_000);
  expect(updater.read()).toMatchObject({ status: 'downloading', progress: 0.25, stalled: true });
  push.enqueue(zip.slice(256, 512));
  await vi.waitFor(() => expect(updater.read()).toMatchObject({ progress: 0.5, stalled: false }));
  await vi.advanceTimersByTimeAsync(5 * 60_000); await installing;
  expect(updater.read()).toMatchObject({ status: 'error', message: 'The download stopped. Shifting is still running.' });
  expect(mocks.native.checkForUpdates).not.toHaveBeenCalled();
});
it('brings the parts this Mac has that the release changed, counted in its size and progress, before Squirrel installs', async () => {
  mocks.changedParts.mockReturnValue([{ name: 'engine', size: 3072 }]);
  let staged!: () => void;
  mocks.stageParts.mockImplementation(async (_version: string, _manifest: unknown, _signal: AbortSignal, received: (count: number) => void) => {
    received(1536);
    await new Promise<void>(resolve => { staged = resolve; });
    received(3072);
  });
  await start();
  expect(updater.read()).toEqual({ status: 'available', version: '0.6.0', total: 4096 });
  const installing = updater.install();
  await vi.waitFor(() => expect(updater.read()).toMatchObject({ status: 'downloading', progress: 0.62, received: 2560, total: 4096 }));
  expect(mocks.stageParts).toHaveBeenCalledWith('0.6.0', manifest(), expect.any(AbortSignal), expect.any(Function));
  expect(mocks.native.checkForUpdates).not.toHaveBeenCalled();
  staged(); await installing;
  expect(updater.read()).toMatchObject({ status: 'downloading', progress: 1, received: 4096, total: 4096 });
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
});
it('never hands Squirrel a download that does not match its manifest, and deletes it', async () => {
  download.mockImplementation(() => new Uint8Array(1024).fill(8));
  await start(); await updater.install();
  expect(updater.read()).toMatchObject({ status: 'error', message: 'The download was damaged. Retry gets a fresh copy.' });
  expect(mocks.native.setFeedURL).not.toHaveBeenCalled(); expect(mocks.native.checkForUpdates).not.toHaveBeenCalled();
});
it('downloads first, waits silently for work to finish, then restarts once', async () => {
  running.mockResolvedValue(true);
  await start(); await updater.install();
  expect(running).not.toHaveBeenCalled();
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  events.emit('update-downloaded');
  await vi.advanceTimersByTimeAsync(0);
  expect(updater.read()).toEqual({ status: 'downloaded', version: '0.6.0', total: 1024 });
  send.mockClear();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(running).toHaveBeenCalledTimes(3);
  expect(send).not.toHaveBeenCalled();
  expect(mocks.confirm).not.toHaveBeenCalled();
  expect(shutdown).not.toHaveBeenCalled();
  running.mockResolvedValue(false);
  await vi.advanceTimersByTimeAsync(30_000);
  expect(mocks.confirm).not.toHaveBeenCalled();
  expect(shutdown).toHaveBeenCalledTimes(1);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('asks only on a restart click, including for work started during the download, and keeps waiting on Cancel', async () => {
  await start(); await updater.install();
  running.mockResolvedValue(true);
  events.emit('update-downloaded'); await vi.advanceTimersByTimeAsync(0);
  expect(mocks.confirm).not.toHaveBeenCalled();
  mocks.confirm.mockResolvedValueOnce({ response: 0 });
  await Promise.all([updater.install(), updater.install()]);
  expect(mocks.confirm).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({
    buttons: ['Cancel', 'Update anyway'], defaultId: 0, cancelId: 0,
  }));
  expect(updater.read().status).toBe('downloaded');
  await vi.advanceTimersByTimeAsync(10_000);
  expect(mocks.confirm).toHaveBeenCalledTimes(1);
  expect(shutdown).not.toHaveBeenCalled();
  running.mockResolvedValue(false);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('rechecks work on a restart click and skips the prompt if it just finished', async () => {
  await downloadWhileBusy();
  running.mockResolvedValue(false);
  await updater.install();
  expect(mocks.confirm).not.toHaveBeenCalled();
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('waits for Update anyway before interrupting work and cancels the automatic check', async () => {
  await downloadWhileBusy();
  const answer = Promise.withResolvers<{ response: number }>();
  mocks.confirm.mockReturnValueOnce(answer.promise);
  const restart = updater.install();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(running).toHaveBeenCalledTimes(2);
  expect(shutdown).not.toHaveBeenCalled();
  answer.resolve({ response: 1 }); await restart;
  await vi.advanceTimersByTimeAsync(20_000);
  expect(mocks.confirm).toHaveBeenCalledTimes(1);
  expect(shutdown).toHaveBeenCalledTimes(1);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('ignores a stale idle result after a manual restart was cancelled', async () => {
  await downloadWhileBusy();
  const pending = Promise.withResolvers<boolean>();
  running.mockReturnValueOnce(pending.promise);
  await vi.advanceTimersByTimeAsync(10_000);
  mocks.confirm.mockResolvedValueOnce({ response: 0 });
  await updater.install();
  pending.resolve(false); await vi.advanceTimersByTimeAsync(0);
  expect(updater.read().status).toBe('downloaded');
  expect(shutdown).not.toHaveBeenCalled();
});
it('keeps a verified download and retries if running work cannot be checked', async () => {
  await start(); await updater.install();
  running.mockRejectedValue(new Error('Backend offline'));
  events.emit('update-downloaded'); await vi.advanceTimersByTimeAsync(0);
  await updater.install();
  expect(updater.read()).toMatchObject({ status: 'downloaded', message: expect.stringContaining('try again') });
  expect(mocks.confirm).not.toHaveBeenCalled();
  expect(shutdown).not.toHaveBeenCalled();
  running.mockResolvedValue(false);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('leaves the staged update to the next launch on ordinary quit', async () => {
  await downloadWhileBusy();
  updater.stop();
  running.mockResolvedValue(false);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(running).toHaveBeenCalledTimes(1);
  expect(shutdown).not.toHaveBeenCalled();
  expect(mocks.native.quitAndInstall).not.toHaveBeenCalled();
});
it('ignores a check that finishes after quit', async () => {
  await downloadWhileBusy();
  const pending = Promise.withResolvers<boolean>();
  running.mockReturnValueOnce(pending.promise);
  await vi.advanceTimersByTimeAsync(30_000);
  expect(running).toHaveBeenCalledTimes(2);
  updater.stop();
  pending.resolve(false); await vi.advanceTimersByTimeAsync(0);
  expect(shutdown).not.toHaveBeenCalled();
});
it('keeps the installed app running on a native download or signature error and allows retry', async () => {
  await start(); await updater.install(); events.emit('error', new Error('Invalid signature'));
  expect(updater.read()).toMatchObject({ status: 'error', message: 'macOS couldn’t verify the update. Shifting is still running.' });
  expect(shutdown).not.toHaveBeenCalled();
  events.emit('update-downloaded');
  expect(mocks.native.quitAndInstall).not.toHaveBeenCalled();
  await updater.install(); expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(2);
});
it('retries a failed shutdown without downloading or confirming again', async () => {
  await downloadWhileBusy();
  shutdown.mockRejectedValueOnce(new Error('Backend still stopping'));
  await updater.install();
  expect(updater.read()).toMatchObject({ status: 'error', message: 'The update couldn’t be installed. Shifting is still running.' });
  expect(mocks.native.quitAndInstall).not.toHaveBeenCalled();
  await updater.install();
  expect(mocks.native.checkForUpdates).toHaveBeenCalledTimes(1); expect(mocks.confirm).toHaveBeenCalledTimes(1);
  expect(mocks.native.quitAndInstall).toHaveBeenCalledTimes(1);
});
it('does not let a late metadata response replace a download or restart after quit', async () => {
  await start();
  let response!: (value: Response) => void;
  fetcher.mockReturnValueOnce(new Promise<Response>(resolve => { response = resolve; }));
  const pending = updater.check();
  await updater.install(); response(new Response(JSON.stringify(manifest('0.7.0')))); await pending;
  expect(updater.read()).toEqual({ status: 'downloading', version: '0.6.0', progress: 1, total: 1024, received: 1024, stalled: false });
  updater.stop(); events.emit('update-downloaded'); expect(shutdown).not.toHaveBeenCalled();
});
it('stays quiet when a metadata check fails or the first updater release does not exist yet', async () => {
  fetcher.mockResolvedValueOnce(new Response(null, { status: 404 })); await start();
  expect(updater.read()).toEqual({ status: 'idle' });
  fetcher.mockRejectedValueOnce(new Error('Offline')); await updater.check();
  expect(updater.read()).toEqual({ status: 'idle' });
});
