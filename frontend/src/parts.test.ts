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
} }));

const FILES: Record<PartName, string> = { engine: 'jre/bin/java', editor: 'ide/runtimeManifest.json', codex: 'codex/bin/codex' };
const BUNDLES: Record<PartName, string> = { engine: 'Engine.bundle', editor: 'Editor.bundle', codex: 'Codex.bundle' };
let root = '';
/** A release's files, as its server would answer for them. */
let served = new Map<string, Uint8Array<ArrayBuffer>>();

/** A part's zip as a release has it: its bundle, holding what goes in a full app's Resources. */
function zip(name: PartName, content: string): Uint8Array<ArrayBuffer> {
  const folder = fs.mkdtempSync(path.join(root, 'zip-'));
  const file = path.join(folder, BUNDLES[name], 'Contents', 'Resources', FILES[name]);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content);
  execFileSync('/usr/bin/ditto', ['-c', '-k', '--keepParent', path.join(folder, BUNDLES[name]), path.join(folder, 'part.zip')]);
  return new Uint8Array(fs.readFileSync(path.join(folder, 'part.zip')));
}

/** Publishes a release with these parts, its manifest naming each one's size and SHA-256. */
function release(version: string, parts: Partial<Record<PartName, Uint8Array<ArrayBuffer>>>): Record<string, unknown> {
  const manifest = { version, parts: Object.fromEntries(Object.entries(parts).map(([name, bytes]) => [name,
    { sha256: createHash('sha256').update(bytes).digest('hex'), size: bytes.byteLength }])) };
  served.set(`${RELEASES_URL}/download/v${version}/update-darwin-${process.arch}.json`, new TextEncoder().encode(JSON.stringify(manifest)));
  for (const [name, bytes] of Object.entries(parts)) served.set(`${RELEASES_URL}/download/v${version}/Shifting-${name}-darwin-${process.arch}-${version}.zip`, bytes);
  return manifest;
}

const inStore = (name: PartName) => path.join(state.userData, 'Parts', BUNDLES[name], 'Contents', 'Resources', FILES[name]);

beforeEach(() => {
  vi.resetModules();
  root = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-parts-'));
  Object.assign(state, { packaged: true, version: '0.5.5', userData: path.join(root, 'userData') });
  fs.mkdirSync(state.userData);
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
  it('needs nothing in development or from a full build, and a part only until it’s here at this version', async () => {
    let parts = await import('./parts');
    state.packaged = false;
    expect(parts.needsPart('engine')).toBe(false);
    state.packaged = true;
    expect(parts.needsPart('engine')).toBe(true);
    fs.mkdirSync(path.join(root, 'Resources', 'jre', 'bin'), { recursive: true });
    fs.writeFileSync(path.join(root, 'Resources', 'jre', 'bin', 'java'), '');
    expect([parts.needsPart('engine'), parts.partHome('engine'), parts.needsPart('editor')]).toEqual([false, path.join(root, 'Resources'), true]);
    expect(parts.listParts().map(part => part.name)).toEqual(['editor', 'codex']);
    release('0.5.5', { editor: zip('editor', 'editor 1') });
    await parts.fetchPart('editor');
    expect([parts.needsPart('editor'), parts.partHome('editor')]).toEqual([false, path.join(state.userData, 'Parts', 'Editor.bundle', 'Contents', 'Resources')]);
    state.version = '0.6.0';
    parts = await import('./parts');
    expect(parts.needsPart('editor')).toBe(true);
  });

  it('downloads the part its release names, checks it and puts it in place, saying how far it got', async () => {
    const parts = await import('./parts');
    const seen: PartProgress[] = [];
    parts.onPartProgress(progress => seen.push(progress));
    release('0.5.5', { engine: zip('engine', 'java 17') });
    await Promise.all([parts.fetchPart('engine'), parts.fetchPart('engine')]);
    expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).endsWith('.zip'))).toHaveLength(1);
    expect(fs.readFileSync(inStore('engine'), 'utf8')).toBe('java 17');
    expect(seen.map(progress => progress.state)).toEqual(expect.arrayContaining(['downloading', 'checking', 'ready']));
    expect(seen.at(-1)).toMatchObject({ name: 'engine', state: 'ready' });
    expect(parts.listParts().find(part => part.name === 'engine')).toMatchObject({ ready: true, installed: expect.any(Number), progress: { state: 'ready' } });
    expect(fs.readdirSync(path.join(state.userData, 'Parts')).sort()).toEqual(['Engine.bundle', 'parts.json']);
  });

  it('keeps nothing that isn’t what its release named, nor a part its release doesn’t name', async () => {
    const parts = await import('./parts');
    const seen: PartProgress[] = [];
    parts.onPartProgress(progress => seen.push(progress));
    release('0.5.5', { engine: zip('engine', 'java 17') });
    served.set(`${RELEASES_URL}/download/v0.5.5/Shifting-engine-darwin-${process.arch}-0.5.5.zip`, zip('engine', 'java 18'));
    await expect(parts.fetchPart('engine')).rejects.toBeInstanceOf(parts.DamagedDownload);
    expect(seen.at(-1)).toMatchObject({ state: 'failed', error: 'The download doesn’t match its release.' });
    await expect(parts.fetchPart('codex')).rejects.toThrow('The release doesn’t name Codex.');
    vi.mocked(fetch).mockImplementation(async url => {
      if (String(url).endsWith('.zip')) throw new TypeError('terminated');
      return new Response(served.get(String(url)));
    });
    await expect(parts.fetchPart('engine')).rejects.toThrow('The download stopped. Check your connection, then try again.');
    expect(seen.at(-1)).toMatchObject({ state: 'failed', error: 'The download stopped. Check your connection, then try again.' });
    expect([parts.needsPart('engine'), fs.readdirSync(path.join(state.userData, 'Parts'))]).toEqual([true, []]);
  });

  it('brings only the parts that changed with an update, put in place by the new release’s first start', async () => {
    const parts = await import('./parts');
    const editor = zip('editor', 'editor 1');
    release('0.5.5', { engine: zip('engine', 'java 17'), editor });
    await parts.fetchPart('engine');
    await parts.fetchPart('editor');
    const next = release('0.6.0', { engine: zip('engine', 'java 21'), editor, codex: zip('codex', 'codex') });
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

  it('drops an update’s parts once a release at or past theirs starts, and what a stopped download left', async () => {
    const parts = await import('./parts');
    fs.mkdirSync(path.join(state.userData, 'Parts', 'next', 'Engine.bundle'), { recursive: true });
    fs.writeFileSync(path.join(state.userData, 'Parts', 'next', 'parts.json'), JSON.stringify({ version: '0.5.4', parts: {} }));
    fs.mkdirSync(path.join(state.userData, 'Parts', '.download-x1'));
    parts.settleParts();
    expect(fs.readdirSync(path.join(state.userData, 'Parts'))).toEqual([]);
  });

  it('fetches from a local copy of a release only when unsigned, and a signed release runs only parts its own team signed', async () => {
    const parts = await import('./parts');
    release('0.5.5', { engine: zip('engine', 'java 17') });
    vi.stubEnv('SHIFTING_RELEASES_URL', 'http://127.0.0.1:9/releases');
    await expect(parts.fetchPart('engine')).rejects.toThrow('The release’s list of parts returned 404.');
    expect(vi.mocked(fetch).mock.calls[0][0]).toBe(`http://127.0.0.1:9/releases/download/v0.5.5/update-darwin-${process.arch}.json`);
    // This test's app isn't signed by any team, so nothing it downloads can be checked against one.
    vi.stubGlobal('__SHIFTING_SIGNED_RELEASE__', true);
    await expect(parts.fetchPart('engine')).rejects.toThrow('This copy of Shifting isn’t signed by a team.');
    expect(vi.mocked(fetch).mock.calls.at(-1)?.[0]).toBe(`${RELEASES_URL}/download/v0.5.5/Shifting-engine-darwin-${process.arch}-0.5.5.zip`);
    expect(parts.needsPart('engine')).toBe(true);
  });

  it('frees a part’s space until it’s needed again, but keeps the engine work on this Mac runs on', async () => {
    const parts = await import('./parts');
    release('0.5.5', { engine: zip('engine', 'java 17'), codex: zip('codex', 'codex') });
    await parts.fetchPart('engine');
    await parts.fetchPart('codex');
    await expect(parts.removePart('engine')).rejects.toThrow('Work on this Mac runs on the engine, so it stays.');
    await parts.removePart('codex');
    expect([parts.needsPart('engine'), parts.needsPart('codex'), fs.existsSync(path.join(state.userData, 'Parts', 'Codex.bundle'))]).toEqual([false, true, false]);
    expect(parts.listParts().find(part => part.name === 'codex')).toEqual({ name: 'codex', ready: false, installed: null, progress: null });
  });
});
