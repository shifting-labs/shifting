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
import './fixtures/asMac';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { BrowserDownloads, freeName } from './browserDownloads';

const shell = vi.hoisted(() => ({ openPath: vi.fn(async () => ''), showItemInFolder: vi.fn() }));
vi.mock('electron', () => ({ app: { getPath: () => '/Users/someone/Downloads' }, shell }));
const marks = vi.hoisted(() => ({ execFile: vi.fn() }));
vi.mock('node:child_process', () => marks);

let directory: string;
let changes: number;
beforeEach(() => {
  directory = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-downloads-'));
  changes = 0;
  shell.openPath.mockClear();
  marks.execFile.mockReset().mockImplementation((_command, _args, done) => done(null));
});
afterEach(() => { fs.rmSync(directory, { recursive: true, force: true }); });

function item(url: string, filename: string, total = 100) {
  let savePath = '';
  return Object.assign(new EventEmitter(), {
    received: 0,
    getURL: () => url, getFilename: () => filename, getTotalBytes: () => total, getCurrentBytesPerSecond: () => 10,
    getSavePath: () => savePath, setSavePath: (value: string) => { savePath = value; }, setSaveDialogOptions: vi.fn(), cancel: vi.fn(),
    getReceivedBytes(this: { received: number }) { return this.received; },
  });
}

function start(downloads: InstanceType<typeof BrowserDownloads>, download: ReturnType<typeof item>, contents?: { isDestroyed: () => boolean; downloadURL: (url: string) => void }) {
  const session = Object.assign(new EventEmitter(), { downloadURL: vi.fn() });
  downloads.watch(session as unknown as Electron.Session);
  downloads.watch(session as unknown as Electron.Session);
  session.emit('will-download', {}, download, contents);
  expect(session.listenerCount('will-download')).toBe(1);
  return session;
}

it('names a file that is free in the folder', () => {
  const taken = new Set(['/d/report.pdf', '/d/report (1).pdf']);
  expect(freeName('/d', 'report.pdf', file => taken.has(file))).toBe('/d/report (2).pdf');
  expect(freeName('/d', '', () => false)).toBe('/d/download');
});

it('saves to the folder without asking, reports progress, and opens or shows a finished file', async () => {
  const downloads = new BrowserDownloads(() => path.join(directory, 'downloads.json'), () => { changes++; });
  downloads.update({ folder: directory, ask: false });
  fs.writeFileSync(path.join(directory, 'notes.txt'), 'taken');
  const download = item('https://example.com/notes.txt', 'notes.txt');
  start(downloads, download);
  expect(download.getSavePath()).toBe(path.join(directory, 'notes (1).txt'));
  download.received = 40;
  download.emit('updated', {}, 'progressing');
  expect(downloads.list()[0]).toMatchObject({ filename: 'notes (1).txt', state: 'progressing', received: 40, total: 100, perSecond: 10 });
  const [{ id }] = downloads.list();
  await expect(downloads.open(id)).rejects.toThrow('This download has not finished.');
  download.received = 100;
  download.emit('done', {}, 'completed');
  await Promise.resolve();
  await downloads.open(id);
  downloads.show(id);
  expect(shell.openPath).toHaveBeenCalledWith(path.join(directory, 'notes (1).txt'));
  expect(shell.showItemInFolder).toHaveBeenCalledWith(path.join(directory, 'notes (1).txt'));
  expect(changes).toBeGreaterThanOrEqual(2);
  if (process.platform === 'darwin') expect(marks.execFile).toHaveBeenCalledWith('/usr/bin/xattr', ['-w', 'com.apple.quarantine', expect.stringMatching(/^0081;[0-9a-f]+;Shifting;$/),
    path.join(directory, 'notes (1).txt')], expect.any(Function));
});

it.runIf(process.platform === 'darwin')('refuses to open a file while its quarantine mark is pending or after marking failed', async () => {
  let finish: (error: Error) => void = () => {};
  marks.execFile.mockImplementationOnce((_command, _args, done) => { finish = done; });
  const downloads = new BrowserDownloads(() => path.join(directory, 'downloads.json'), () => {});
  const download = item('https://example.com/notes.txt', 'notes.txt');
  start(downloads, download);
  const [{ id }] = downloads.list();
  download.emit('done', {}, 'completed');
  await expect(downloads.open(id)).rejects.toThrow('This download has not finished.');
  finish(new Error('No extended attributes'));
  await Promise.resolve();
  expect(downloads.list()[0].state).toBe('interrupted');
  await expect(downloads.open(id)).rejects.toThrow('This download has not finished.');
  expect(shell.openPath).not.toHaveBeenCalled();
});

it('gives two of one name that start together each their own', () => {
  const downloads = new BrowserDownloads(() => path.join(directory, 'downloads.json'), () => {});
  downloads.update({ folder: directory, ask: false });
  const all = ['image.png', 'Image.png', 'image.png'].map(name => item(`https://example.com/${name}`, name));
  for (const each of all) start(downloads, each);
  expect(all.map(each => path.basename(each.getSavePath()))).toEqual(['image.png', 'Image (1).png', 'image (2).png']);
  all[0].emit('done', {}, 'cancelled');
  const again = item('https://example.com/image.png', 'image.png');
  start(downloads, again);
  expect(path.basename(again.getSavePath())).toBe('image.png');
});

it('asks where to save when Settings or Save As say so, cancels, and retries a failed one', () => {
  const downloads = new BrowserDownloads(() => path.join(directory, 'downloads.json'), () => {});
  downloads.update({ folder: directory, ask: false });
  downloads.askFor('https://example.com/a.png');
  const asked = item('https://example.com/a.png', 'a.png');
  start(downloads, asked);
  expect(asked.setSaveDialogOptions).toHaveBeenCalledWith({ defaultPath: path.join(directory, 'a.png') });
  downloads.cancel(downloads.list()[0].id);
  expect(asked.cancel).toHaveBeenCalledOnce();
  const failed = item('https://example.com/big.zip', 'big.zip');
  const session = start(downloads, failed);
  failed.emit('done', {}, 'interrupted');
  const [{ id }] = downloads.list();
  downloads.retry(id);
  expect(session.downloadURL).toHaveBeenCalledWith('https://example.com/big.zip');
  expect(downloads.list().some(entry => entry.id === id)).toBe(false);
  expect(() => downloads.retry(id)).toThrow('This download is no longer listed.');
  // Through the page that asked, as long as it's there: only it knows an address of Shifting's own.
  for (const gone of [false, true]) {
    const page = { isDestroyed: () => gone, downloadURL: vi.fn() };
    const file = item('shifting-chat:save/one?size=100&name=a.log', 'a.log');
    const own = start(downloads, file, page);
    file.emit('done', {}, 'interrupted');
    downloads.retry(downloads.list()[0].id);
    expect([page.downloadURL.mock.calls.length, own.downloadURL.mock.calls.length]).toEqual(gone ? [0, 1] : [1, 0]);
  }
  expect(new BrowserDownloads(() => path.join(directory, 'downloads.json'), () => {}).settings()).toEqual({ folder: directory, ask: false });
  expect(() => downloads.update({ folder: 'relative' })).toThrow('Pick a folder.');
});
