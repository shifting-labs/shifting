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
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PartName, PartProgress } from './types';
import { RELEASES_URL } from './updates/contracts';

const state = vi.hoisted(() => ({ packaged: true, version: '0.5.5', userData: '' }));
vi.mock('electron', () => ({ app: {
  get isPackaged() { return state.packaged; }, getVersion: () => state.version, getPath: () => state.userData,
}, net: { fetch: (url: string, init: RequestInit) => fetch(url, init) } }));

type BundleName = PartName | 'backend';
const FILES: Record<BundleName, string> = { engine: 'jre/bin/java', backend: 'shifting-backend.jar', editor: 'ide/runtimeManifest.json', codex: 'codex/bin/codex' };
const BUNDLES: Record<BundleName, string> = { engine: 'Engine.bundle', backend: 'Backend.bundle', editor: 'Editor.bundle', codex: 'Codex.bundle' };
let root = '';
let backend: Uint8Array<ArrayBuffer>;
/** A release's files, as its server would answer for them. */
let served = new Map<string, Uint8Array<ArrayBuffer>>();

/** A part's zip as a release has it: its bundle, holding what goes in a full app's Resources. */
function zip(name: BundleName, content: string): Uint8Array<ArrayBuffer> {
  const folder = fs.mkdtempSync(path.join(root, 'zip-'));
  const file = path.join(folder, BUNDLES[name], 'Contents', 'Resources', FILES[name]);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content);
  execFileSync('/usr/bin/ditto', ['-c', '-k', '--keepParent', path.join(folder, BUNDLES[name]), path.join(folder, 'part.zip')]);
  return new Uint8Array(fs.readFileSync(path.join(folder, 'part.zip')));
}

/** Publishes a release with these parts, its manifest naming each one's size and SHA-256. */
function release(version: string, parts: Partial<Record<BundleName, Uint8Array<ArrayBuffer>>>): Record<string, unknown> {
  const manifest = { version, parts: Object.fromEntries(Object.entries(parts).map(([name, bytes]) => [name,
    { sha256: createHash('sha256').update(bytes).digest('hex'), size: bytes.byteLength }])) };
  served.set(`${RELEASES_URL}/download/v${version}/update-darwin-${process.arch}.json`, new TextEncoder().encode(JSON.stringify(manifest)));
  for (const [name, bytes] of Object.entries(parts)) served.set(`${RELEASES_URL}/download/v${version}/Shifting-${name}-darwin-${process.arch}-${version}.zip`, bytes);
  return manifest;
}

const inStore = (name: BundleName) => path.join(state.userData, 'Parts', BUNDLES[name], 'Contents', 'Resources', FILES[name]);

/** The app names this zip as its own release's part. */
function own(name: BundleName, bytes: Uint8Array<ArrayBuffer>, size = bytes.byteLength): void {
  const resources = path.join(root, 'Resources');
  fs.mkdirSync(resources, { recursive: true });
  const list = path.join(resources, 'parts.json');
  const named = fs.existsSync(list) ? JSON.parse(fs.readFileSync(list, 'utf8')) as Record<string, unknown> : {};
  named[name] = { sha256: createHash('sha256').update(bytes).digest('hex'), size };
  fs.writeFileSync(list, JSON.stringify(named));
}

/** A full build: it carries the part's bundle from this zip, which it names. */
function carry(name: BundleName, bytes: Uint8Array<ArrayBuffer>): void {
  own(name, bytes);
  const file = path.join(root, `carried-${name}.zip`);
  fs.writeFileSync(file, bytes);
  execFileSync('/usr/bin/ditto', ['-x', '-k', file, path.join(root, 'Resources')]);
}

beforeEach(() => {
  vi.resetModules();
  root = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-parts-'));
  Object.assign(state, { packaged: true, version: '0.5.5', userData: path.join(root, 'userData') });
  fs.mkdirSync(state.userData);
  backend = zip('backend', 'jar 1');
  Object.defineProperty(process, 'resourcesPath', { configurable: true, value: path.join(root, 'Resources') });
  served = new Map();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => served.has(url) ? new Response(served.get(url)) : new Response('missing', { status: 404 })));
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
  fs.rmSync(root, { recursive: true, force: true });
});

describe('what work on this Mac needs beyond the app', () => {
  it('requires the signed app’s own list even when another manifest or a local record names a part', async () => {
    const parts = await import('./parts');
    release(state.version, { backend, engine: zip('engine', 'java 17') });
    await parts.fetchPart('engine');
    expect(parts.needsPart('engine')).toBe(false);
    vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
    vi.mocked(fetch).mockClear();
    expect(parts.needsPart('engine')).toBe(true);
    await expect(parts.fetchPart('engine')).rejects.toThrow('The release doesn’t name the engine.');
    expect(fetch).not.toHaveBeenCalled();
  });

  it('cancels an oversized update before writing more than the declared size', async () => {
    const { downloadChecked, DamagedDownload } = await import('./parts');
    const cancel = vi.fn();
    vi.mocked(fetch).mockResolvedValueOnce(new Response(new ReadableStream({
      start(controller) { controller.enqueue(Uint8Array.of(1, 2)); controller.enqueue(Uint8Array.of(3)); },
      cancel,
    })));
    const target = path.join(root, 'download.zip');
    await expect(downloadChecked('https://example.com/download.zip', target, { sha256: '0'.repeat(64), size: 2 }, vi.fn())).rejects.toBeInstanceOf(DamagedDownload);
    expect(fs.statSync(target).size).toBe(2);
    expect(cancel).toHaveBeenCalledOnce();
  });

  it('needs nothing in development or from a full build, and scopes a downloaded manifest to its app version', async () => {
    let parts = await import('./parts');
    state.packaged = false;
    expect(parts.needsPart('engine')).toBe(false);
    state.packaged = true;
    expect(parts.needsPart('engine')).toBe(true);
    carry('engine', zip('engine', 'java 17'));
    carry('backend', backend);
    expect([parts.needsPart('engine'), parts.partHome('engine'), parts.needsPart('editor')])
      .toEqual([false, path.join(root, 'Resources', 'Engine.bundle', 'Contents', 'Resources'), true]);
    expect(parts.listParts().map(part => part.name)).toEqual(['editor', 'codex']);
    release('0.5.5', { editor: zip('editor', 'editor 1') });
    await parts.fetchPart('editor');
    expect([parts.needsPart('editor'), parts.partHome('editor')]).toEqual([false, path.join(state.userData, 'Parts', 'Editor.bundle', 'Contents', 'Resources')]);
    state.version = '0.6.0';
    parts = await import('./parts');
    expect(parts.needsPart('editor')).toBe(true);
  });

  it('reuses the exact parts named by an app installed from a disk image without a staged update', async () => {
    const parts = await import('./parts');
    const editor = zip('editor', 'editor 1');
    own('editor', editor);
    release(state.version, { editor });
    await parts.fetchPart('editor');

    state.version = '0.6.0';
    vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
    vi.mocked(fetch).mockClear();
    parts.settleParts();
    expect(parts.needsPart('editor')).toBe(false);
    expect(fetch).not.toHaveBeenCalled();

    own('editor', zip('editor', 'editor 2'), editor.byteLength);
    expect(parts.needsPart('editor')).toBe(true);
    own('editor', editor, editor.byteLength + 1);
    expect(parts.needsPart('editor')).toBe(true);
    own('editor', editor);
    fs.unlinkSync(inStore('editor'));
    expect(parts.needsPart('editor')).toBe(true);
  });

  it('downloads both engine bundles once and reports their combined progress and installed size', async () => {
    const parts = await import('./parts');
    const seen: PartProgress[] = [];
    parts.onPartProgress(progress => seen.push(progress));
    const engine = zip('engine', 'java 17');
    release('0.5.5', { backend, engine });
    await Promise.all([parts.fetchPart('engine'), parts.fetchPart('engine')]);
    expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).endsWith('.zip'))).toHaveLength(2);
    expect(fs.readFileSync(inStore('engine'), 'utf8')).toBe('java 17');
    expect(fs.readFileSync(inStore('backend'), 'utf8')).toBe('jar 1');
    const total = engine.byteLength + backend.byteLength;
    expect(seen).toContainEqual({ name: 'engine', state: 'downloading', received: engine.byteLength, total });
    expect(seen.slice(-2)).toEqual([{ name: 'engine', state: 'checking', received: total, total }, { name: 'engine', state: 'ready', received: total, total }]);
    const kept = JSON.parse(fs.readFileSync(path.join(state.userData, 'Parts', 'parts.json'), 'utf8')) as Record<'engine' | 'backend', { installed: number }>;
    expect(parts.listParts().find(part => part.name === 'engine')).toMatchObject({ ready: true, installed: kept.engine.installed + kept.backend.installed, progress: { state: 'ready' } });
    expect(fs.readdirSync(path.join(state.userData, 'Parts')).sort()).toEqual(['Backend.bundle', 'Engine.bundle', 'parts.json']);
  });

  it('gets just the backend after an earlier updater staged Java alone, and retries only the missing bundle', async () => {
    const parts = await import('./parts');
    const engine = zip('engine', 'java 25');
    own('engine', engine);
    own('backend', backend);
    const next = release(state.version, { engine, backend });
    // An updater from before the split copies only the bundles it knows to next.
    const staging = path.join(state.userData, 'Parts', 'next');
    fs.mkdirSync(staging, { recursive: true });
    fs.writeFileSync(path.join(root, 'engine.zip'), engine);
    execFileSync('/usr/bin/ditto', ['-x', '-k', path.join(root, 'engine.zip'), staging]);
    const record = { version: state.version, installed: 1024, sha256: createHash('sha256').update(engine).digest('hex'), size: engine.byteLength };
    fs.writeFileSync(path.join(staging, 'parts.json'), JSON.stringify({ version: state.version, parts: { engine: record } }));
    parts.settleParts();
    expect(parts.needsPart('engine')).toBe(true);
    expect(parts.changedParts(next)).toEqual([{ name: 'backend', size: backend.byteLength }]);
    expect(parts.listParts().map(part => part.name)).toEqual(['engine', 'editor', 'codex']);

    vi.mocked(fetch).mockResolvedValueOnce(new Response(zip('backend', 'other jar')));
    await expect(parts.fetchPart('engine')).rejects.toBeInstanceOf(parts.DamagedDownload);
    expect(parts.listParts()[0]).toMatchObject({ ready: false, progress: { state: 'failed' } });
    await parts.fetchPart('engine');
    const url = `${RELEASES_URL}/download/v${state.version}/Shifting-backend-darwin-${process.arch}-${state.version}.zip`;
    expect(vi.mocked(fetch).mock.calls.map(([request]) => request)).toEqual([url, url]);
    expect(parts.listParts()[0]).toMatchObject({ ready: true, progress: { state: 'ready', total: backend.byteLength } });
    expect(fs.readFileSync(inStore('backend'), 'utf8')).toBe('jar 1');
    fs.unlinkSync(inStore('backend'));
    expect(parts.needsPart('engine')).toBe(true);
  });

  it('rejects a signed app missing its own backend entry before downloading either engine bundle', async () => {
    const parts = await import('./parts');
    const engine = zip('engine', 'java 25');
    release(state.version, { backend, engine });
    own('engine', engine);
    vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
    await expect(parts.fetchPart('engine')).rejects.toThrow('The release doesn’t name the backend.');
    expect(fetch).not.toHaveBeenCalled();
  });

  it('updates the JAR independently and keeps running the current backend until restart', async () => {
    const parts = await import('./parts');
    const engine = zip('engine', 'java 25');
    release(state.version, { backend, engine });
    await parts.fetchPart('engine');
    const jar = zip('backend', 'jar 2');
    const next = release('0.6.0', { backend: jar, engine });
    expect(parts.changedParts(next)).toEqual([{ name: 'backend', size: jar.byteLength }]);
    const received = vi.fn();
    vi.mocked(fetch).mockClear();
    await parts.stageParts('0.6.0', next, new AbortController().signal, received);
    expect(fetch).toHaveBeenCalledExactlyOnceWith(expect.stringContaining('Shifting-backend-darwin-'), expect.anything());
    expect(received).toHaveBeenLastCalledWith(jar.byteLength);
    expect(fs.readFileSync(inStore('backend'), 'utf8')).toBe('jar 1');
    state.version = '0.6.0';
    parts.settleParts();
    expect(fs.readFileSync(inStore('backend'), 'utf8')).toBe('jar 2');
    expect(fs.readFileSync(inStore('engine'), 'utf8')).toBe('java 25');
    expect(parts.needsPart('engine')).toBe(false);
    expect(parts.changedParts(next)).toEqual([]);
  });

  it('keeps nothing that isn’t what its release named, nor a part its release doesn’t name', async () => {
    const parts = await import('./parts');
    const seen: PartProgress[] = [];
    parts.onPartProgress(progress => seen.push(progress));
    release('0.5.5', { backend, engine: zip('engine', 'java 17') });
    served.set(`${RELEASES_URL}/download/v0.5.5/Shifting-engine-darwin-${process.arch}-0.5.5.zip`, zip('engine', 'java 18'));
    await expect(parts.fetchPart('engine')).rejects.toBeInstanceOf(parts.DamagedDownload);
    expect(seen.at(-1)).toMatchObject({ state: 'failed', error: 'The download doesn’t match its release.' });
    await expect(parts.fetchPart('codex')).rejects.toThrow('The release doesn’t name Codex.');
    vi.mocked(fetch).mockImplementation(async url => {
      if (String(url).endsWith('.zip')) throw new Error('net::ERR_CONNECTION_CLOSED');
      return new Response(served.get(String(url)));
    });
    await expect(parts.fetchPart('engine')).rejects.toThrow('The download stopped. Check your connection, then try again.');
    expect(seen.at(-1)).toMatchObject({ state: 'failed', error: 'The download stopped. Check your connection, then try again.' });
    expect([parts.needsPart('engine'), fs.readdirSync(path.join(state.userData, 'Parts'))]).toEqual([true, []]);
  });

  it('takes no other part than the one it names itself, though an older one is signed all the same', async () => {
    let parts = await import('./parts');
    const [older, current, newer] = [zip('engine', 'java 17'), zip('engine', 'java 21'), zip('engine', 'java 25')];
    own('engine', current);
    own('backend', backend);
    release('0.5.5', { backend, engine: current });
    await parts.fetchPart('engine');
    // Its own list is enough: nobody is asked for another.
    expect(vi.mocked(fetch).mock.calls.map(([url]) => String(url)).filter(url => url.endsWith('.json'))).toEqual([]);
    // Whoever answers for GitHub names an older one for the next release, before the update and after it.
    const forged = release('0.6.0', { backend, engine: older });
    await parts.stageParts('0.6.0', forged, new AbortController().signal, () => undefined);
    state.version = '0.6.0';
    own('engine', newer);
    vi.resetModules();
    parts = await import('./parts');
    parts.settleParts();
    expect([parts.needsPart('engine'), fs.readFileSync(inStore('engine'), 'utf8')]).toEqual([true, 'java 21']);
    await expect(parts.fetchPart('engine')).rejects.toBeInstanceOf(parts.DamagedDownload);
    release('0.6.0', { backend, engine: newer });
    await parts.fetchPart('engine');
    expect([parts.needsPart('engine'), fs.readFileSync(inStore('engine'), 'utf8')]).toEqual([false, 'java 25']);
  });

  it('brings only the parts that changed with an update, put in place by the new release’s first start', async () => {
    const parts = await import('./parts');
    const editor = zip('editor', 'editor 1');
    release('0.5.5', { backend, engine: zip('engine', 'java 17'), editor });
    await parts.fetchPart('engine');
    await parts.fetchPart('editor');
    const next = release('0.6.0', { backend, engine: zip('engine', 'java 21'), editor, codex: zip('codex', 'codex') });
    expect(parts.changedParts(next)).toEqual([{ name: 'engine', size: expect.any(Number) }]);
    const received: number[] = [];
    await parts.stageParts('0.6.0', next, new AbortController().signal, count => received.push(count));
    expect(received.at(-1)).toBe(parts.changedParts(next)[0].size);
    expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).includes('v0.6.0') && String(url).endsWith('.zip'))).toHaveLength(1);
    // Until the update installs, this release keeps running its own.
    parts.settleParts();
    expect([fs.readFileSync(inStore('engine'), 'utf8'), parts.needsPart('engine')]).toEqual(['java 17', false]);
    state.version = '0.6.0';
    parts.settleParts();
    expect([fs.readFileSync(inStore('engine'), 'utf8'), parts.needsPart('engine'), parts.needsPart('editor'), parts.needsPart('codex')])
      .toEqual(['java 21', false, false, true]);
    expect(fs.existsSync(path.join(state.userData, 'Parts', 'next'))).toBe(false);
  });

  it('takes from a part’s zip only that part, never one over another it checked before', async () => {
    const parts = await import('./parts');
    release('0.5.5', { backend, engine: zip('engine', 'java 17'), codex: zip('codex', 'codex 1') });
    await parts.fetchPart('engine');
    await parts.fetchPart('codex');
    const folder = fs.mkdtempSync(path.join(root, 'zip-'));
    for (const [name, content] of [['codex', 'codex 2'], ['engine', 'not java']] as const) {
      const file = path.join(folder, BUNDLES[name], 'Contents', 'Resources', FILES[name]);
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, content);
    }
    execFileSync('/usr/bin/ditto', ['-c', '-k', folder, path.join(root, 'both.zip')]);
    const next = release('0.6.0', { backend, engine: zip('engine', 'java 21'), codex: new Uint8Array(fs.readFileSync(path.join(root, 'both.zip'))) });
    await parts.stageParts('0.6.0', next, new AbortController().signal, () => {});
    expect(fs.readdirSync(path.join(state.userData, 'Parts', 'next')).sort()).toEqual(['Codex.bundle', 'Engine.bundle', 'parts.json']);
    state.version = '0.6.0';
    parts.settleParts();
    expect([fs.readFileSync(inStore('engine'), 'utf8'), fs.readFileSync(inStore('codex'), 'utf8')]).toEqual(['java 21', 'codex 2']);
  });

  it('copies a full build’s parts that the next release didn’t change out of it at update, and downloads the ones it did', async () => {
    const parts = await import('./parts');
    const codex = zip('codex', 'codex 1');
    carry('engine', zip('engine', 'java 17'));
    carry('backend', backend);
    carry('codex', codex);
    expect(parts.listParts()).toEqual([{ name: 'editor', ready: false, installed: null, progress: null }]);
    const next = release('0.6.0', { backend, engine: zip('engine', 'java 21'), editor: zip('editor', 'editor 1'), codex });
    expect(parts.changedParts(next)).toEqual([{ name: 'engine', size: expect.any(Number) }]);
    await parts.stageParts('0.6.0', next, new AbortController().signal, () => {});
    expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).endsWith('.zip')).map(([url]) => path.basename(String(url))))
      .toEqual([`Shifting-engine-darwin-${process.arch}-0.6.0.zip`]);
    // The next release is the small app: it carries none of them.
    fs.rmSync(path.join(root, 'Resources'), { recursive: true });
    state.version = '0.6.0';
    parts.settleParts();
    expect([fs.readFileSync(inStore('engine'), 'utf8'), fs.readFileSync(inStore('codex'), 'utf8')]).toEqual(['java 21', 'codex 1']);
    expect([parts.needsPart('engine'), parts.needsPart('codex'), parts.needsPart('editor')]).toEqual([false, false, true]);
    expect(parts.changedParts(next)).toEqual([]);
  });

  it('leaves what an update staged when the release it starts carries the parts itself', async () => {
    const parts = await import('./parts');
    release('0.5.5', { backend, engine: zip('engine', 'java 17') });
    await parts.fetchPart('engine');
    await parts.stageParts('0.6.0', release('0.6.0', { backend, engine: zip('engine', 'java 21') }), new AbortController().signal, () => {});
    carry('engine', zip('engine', 'java 21'));
    carry('backend', backend);
    state.version = '0.6.0';
    parts.settleParts();
    expect([fs.readFileSync(inStore('engine'), 'utf8'), fs.existsSync(path.join(state.userData, 'Parts', 'next'))]).toEqual(['java 17', false]);
    expect(parts.partHome('engine')).toBe(path.join(root, 'Resources', 'Engine.bundle', 'Contents', 'Resources'));
  });

  it('drops an update’s parts once a release at or past theirs starts, and what a stopped download left', async () => {
    const parts = await import('./parts');
    // Those of the next test version stay until it's installed.
    fs.mkdirSync(path.join(state.userData, 'Parts', 'next', 'Engine.bundle'), { recursive: true });
    fs.writeFileSync(path.join(state.userData, 'Parts', 'next', 'parts.json'), JSON.stringify({ version: '0.7.0-rc.10', parts: {} }));
    state.version = '0.7.0-rc.9';
    parts.settleParts();
    expect(fs.readdirSync(path.join(state.userData, 'Parts'))).toEqual(['next']);
    state.version = '0.5.5';
    fs.writeFileSync(path.join(state.userData, 'Parts', 'next', 'parts.json'), JSON.stringify({ version: '0.5.4', parts: {} }));
    fs.mkdirSync(path.join(state.userData, 'Parts', '.download-x1'));
    parts.settleParts();
    expect(fs.readdirSync(path.join(state.userData, 'Parts'))).toEqual([]);
  });

  it('fetches from a local copy of a release only when unsigned, and a signed release runs only parts its own team signed', async () => {
    const parts = await import('./parts');
    const engine = zip('engine', 'java 17');
    release('0.5.5', { backend, engine });
    vi.stubEnv('SHIFTING_RELEASES_URL', 'http://127.0.0.1:9/releases');
    await expect(parts.fetchPart('engine')).rejects.toThrow('The release’s list of parts returned 404.');
    expect(vi.mocked(fetch).mock.calls[0][0]).toBe(`http://127.0.0.1:9/releases/download/v0.5.5/update-darwin-${process.arch}.json`);
    // This test's app isn't signed by any team, so nothing it downloads can be checked against one.
    own('engine', engine);
    own('backend', backend);
    vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
    await expect(parts.fetchPart('engine')).rejects.toThrow('This copy of Shifting isn’t signed by a team.');
    expect(vi.mocked(fetch).mock.calls.at(-1)?.[0]).toBe(`${RELEASES_URL}/download/v0.5.5/Shifting-engine-darwin-${process.arch}-0.5.5.zip`);
    expect(parts.needsPart('engine')).toBe(true);
  });

  it('frees a part’s space until it’s needed again, but keeps the engine work on this Mac runs on', async () => {
    const parts = await import('./parts');
    release('0.5.5', { backend, engine: zip('engine', 'java 17'), codex: zip('codex', 'codex') });
    await parts.fetchPart('engine');
    await parts.fetchPart('codex');
    await expect(parts.removePart('engine')).rejects.toThrow('Work on this Mac runs on the engine, so it stays.');
    await parts.removePart('codex');
    expect([parts.needsPart('engine'), parts.needsPart('codex'), fs.existsSync(path.join(state.userData, 'Parts', 'Codex.bundle'))]).toEqual([false, true, false]);
    expect(parts.listParts().find(part => part.name === 'codex')).toEqual({ name: 'codex', ready: false, installed: null, progress: null });
  });
});
