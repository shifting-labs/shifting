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
import { app } from 'electron';
import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { mkdir, mkdtemp, open, rename, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { promisify } from 'node:util';
import { errorMessage } from './errorMessage';
import type { PartInfo, PartName, PartProgress } from './types';
import { installedVersion, RELEASES_URL, releaseVersion } from './updates/contracts';

declare const __SHIFTING_SIGNED_RELEASE__: boolean;

// What work on this Mac needs beyond the app. Each is a signed bundle of its own in every release, and the release's update manifest
// names its zip's size and SHA-256. Each downloads into the data folder the first time it's needed, and an update brings the new
// version of each this Mac has before it restarts. A full build carries the same bundles, with their zips' sizes and SHA-256s in its
// Resources' parts.json, so an update from it copies the ones the next release didn't change rather than downloading them.

const PARTS: Record<PartName, { bundle: string; file: string; label: string }> = {
  engine: { bundle: 'Engine.bundle', file: path.join('jre', 'bin', 'java'), label: 'the engine' },
  editor: { bundle: 'Editor.bundle', file: path.join('ide', 'runtimeManifest.json'), label: 'the editor' },
  codex: { bundle: 'Codex.bundle', file: path.join('codex', 'bin', 'codex'), label: 'Codex' },
};
export const PART_NAMES = Object.keys(PARTS) as PartName[];
// A connection that went quiet never errors by itself.
const GIVE_UP_AFTER = 5 * 60_000;

type Released = { sha256: string; size: number };
/** A part this Mac has: the release it's at, as that release's manifest named it, and the space it takes. */
type Kept = Released & { version: string; installed: number };
type Records = Partial<Record<PartName, Kept>>;

const run = promisify(execFile);
const signedRelease = () => typeof __SHIFTING_SIGNED_RELEASE__ !== 'undefined' && __SHIFTING_SIGNED_RELEASE__;
const store = () => path.join(app.getPath('userData'), 'Parts');
const bundleIn = (folder: string, name: PartName) => path.join(folder, PARTS[name].bundle);

function records(folder = store()): Records {
  try { return JSON.parse(readFileSync(path.join(folder, 'parts.json'), 'utf8')) as Records; }
  catch { return {}; }
}

/** A full build carries the part's bundle in its Resources. */
function carried(name: PartName): boolean {
  return app.isPackaged && existsSync(path.join(bundleIn(process.resourcesPath, name), 'Contents', 'Resources', PARTS[name].file));
}

/** Where the part's files are, whether or not they're here yet: in a full app's bundle of it, else in the data folder's. */
export function partHome(name: PartName): string {
  return path.join(bundleIn(carried(name) ? process.resourcesPath : store(), name), 'Contents', 'Resources');
}

/** The part this Mac has, as its release named it: what a full build carries, or what was downloaded. */
function had(name: PartName, kept: Records): Released | Kept | undefined {
  if (!carried(name)) return kept[name];
  try { return (JSON.parse(readFileSync(path.join(process.resourcesPath, 'parts.json'), 'utf8')) as Partial<Record<PartName, Released>>)[name]; }
  catch { return undefined; }
}

/** Packaged work on this Mac needs the part at this app's version and doesn't have it; development runs its own backend. */
export function needsPart(name: PartName): boolean {
  if (!app.isPackaged || carried(name)) return false;
  return records()[name]?.version !== app.getVersion() || !existsSync(path.join(partHome(name), PARTS[name].file));
}

/** Where releases are: GitHub's, or for an unsigned local build, a local copy of one that SHIFTING_RELEASES_URL names. */
function releases(): string {
  return !signedRelease() && process.env.SHIFTING_RELEASES_URL?.trim() || RELEASES_URL;
}

const partUrl = (name: PartName, version: string) => `${releases()}/download/v${version}/Shifting-${name}-darwin-${process.arch}-${version}.zip`;

/** The part as a release's update manifest names it. */
export function releasedPart(manifest: unknown, name: PartName): Released {
  const entry = (manifest as { parts?: Partial<Record<PartName, Partial<Released>>> } | null)?.parts?.[name];
  if (typeof entry?.sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(entry.sha256) || !Number.isSafeInteger(entry.size) || Number(entry.size) <= 0) {
    throw new Error(`The release doesn’t name ${PARTS[name].label}.`);
  }
  return { sha256: entry.sha256, size: Number(entry.size) };
}

/** Bytes that aren't what the release named, or a part that isn't signed as the app is. */
export class DamagedDownload extends Error {}

/** Streams url into file and checks it against the size and SHA-256 its release names; a connection quiet for five minutes gives up. */
export async function downloadChecked(url: string, file: string, expected: Released, onBytes: (received: number) => void, signal?: AbortSignal): Promise<void> {
  const quiet = new AbortController();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const waiting = () => { clearTimeout(timer); timer = setTimeout(() => quiet.abort(), GIVE_UP_AFTER); };
  const hash = createHash('sha256');
  let received = 0;
  waiting();
  try {
    const response = await fetch(url, { signal: signal === undefined ? quiet.signal : AbortSignal.any([signal, quiet.signal]) });
    if (!response.ok || !response.body) throw new Error(`The download returned ${response.status}`);
    const output = await open(file, 'w');
    try {
      const reader = response.body.getReader();
      for (let chunk = await reader.read(); !chunk.done; chunk = await reader.read()) {
        waiting();
        hash.update(chunk.value);
        await output.write(chunk.value);
        received += chunk.value.byteLength;
        onBytes(received);
      }
    }
    finally { await output.close(); }
  }
  finally { clearTimeout(timer); }
  if (received !== expected.size || hash.digest('hex') !== expected.sha256) throw new DamagedDownload('The download doesn’t match its release.');
}

let team: Promise<string> | undefined;
/** The team that signed this app, which must have signed every part it runs. */
function appTeam(): Promise<string> {
  team ??= run('/usr/bin/codesign', ['-d', '--verbose=2', path.resolve(process.resourcesPath, '..', '..')])
    .then(({ stderr }) => /^TeamIdentifier=([A-Z0-9]+)$/m.exec(stderr)?.[1], () => undefined)
    .then(found => {
      if (found !== undefined) return found;
      team = undefined;
      throw new Error('This copy of Shifting isn’t signed by a team.');
    });
  return team;
}

/** Unpacks a part's zip into folder and checks its bundle: in a signed release, signed by this app's team with every file as signed. */
async function unpack(name: PartName, zip: string, folder: string): Promise<string> {
  await run('/usr/bin/ditto', ['-x', '-k', zip, folder]);
  const bundle = bundleIn(folder, name);
  if (signedRelease()) {
    const requirement = `=anchor apple generic and certificate leaf[subject.OU] = "${await appTeam()}"`;
    await run('/usr/bin/codesign', ['--verify', '--deep', '--strict', '-R', requirement, bundle])
      .catch(() => { throw new DamagedDownload(`The download of ${PARTS[name].label} isn’t signed as Shifting is.`); });
  }
  if (!existsSync(path.join(bundle, 'Contents', 'Resources', PARTS[name].file))) throw new DamagedDownload(`The download doesn’t hold ${PARTS[name].label}.`);
  return bundle;
}

async function installedSize(folder: string): Promise<number> {
  const { stdout } = await run('/usr/bin/du', ['-sk', folder]);
  return Number.parseInt(stdout, 10) * 1024;
}

const progress = new Map<PartName, PartProgress>();
let report: (progress: PartProgress) => void = () => {};
/** Where each part's download is, for the screens that wait on one. */
export function onPartProgress(listener: (progress: PartProgress) => void): void { report = listener; }
function publish(next: PartProgress): void {
  progress.set(next.name, next);
  report(next);
}

const fetching = new Map<PartName, Promise<void>>();
/** Downloads the part at this app's version, checks it and puts it in place; a call while one runs waits for the same download. */
export function fetchPart(name: PartName): Promise<void> {
  const running = fetching.get(name);
  if (running) return running;
  const work = (async () => {
    const version = app.getVersion();
    publish({ name, state: 'downloading', received: 0, total: 0 });
    await mkdir(store(), { recursive: true });
    const folder = await mkdtemp(path.join(store(), '.download-'));
    try {
      const manifest = await fetch(`${releases()}/download/v${version}/update-darwin-${process.arch}.json`, { signal: AbortSignal.timeout(20_000), cache: 'no-store' });
      if (!manifest.ok) throw new Error(`The release’s list of parts returned ${manifest.status}.`);
      const entry = releasedPart(await manifest.json(), name);
      let shown = -1;
      await downloadChecked(partUrl(name, version), path.join(folder, 'part.zip'), entry, received => {
        // Whole percents only, so a large download sends at most a hundred updates.
        const percent = Math.floor(received / entry.size * 100);
        if (percent !== shown) publish({ name, state: 'downloading', received, total: entry.size });
        shown = percent;
      });
      publish({ name, state: 'checking', received: entry.size, total: entry.size });
      const bundle = await unpack(name, path.join(folder, 'part.zip'), folder);
      const target = bundleIn(store(), name);
      await rm(target, { recursive: true, force: true });
      await rename(bundle, target);
      await keep({ ...records(), [name]: { ...entry, version, installed: await installedSize(target) } });
      publish({ name, state: 'ready', received: entry.size, total: entry.size });
    }
    catch (failure) {
      // A connection that broke says only "fetch failed" or "terminated".
      const error = failure instanceof TypeError || failure instanceof DOMException ? 'The download stopped. Check your connection, then try again.'
        : errorMessage(failure);
      publish({ name, state: 'failed', received: 0, total: 0, error });
      throw failure instanceof DamagedDownload ? failure : new Error(error);
    }
    finally {
      fetching.delete(name);
      await rm(folder, { recursive: true, force: true });
    }
  })();
  fetching.set(name, work);
  return work;
}

function keep(kept: Records): Promise<void> {
  return writeFile(path.join(store(), 'parts.json'), JSON.stringify(kept));
}

/** Frees a part's space; it downloads again the next time it's needed. Work on this Mac always runs on the engine. */
export async function removePart(name: PartName): Promise<void> {
  if (name === 'engine') throw new Error('Work on this Mac runs on the engine, so it stays.');
  if (carried(name)) throw new Error(`This copy of Shifting comes with ${PARTS[name].label}.`);
  await rm(bundleIn(store(), name), { recursive: true, force: true });
  const kept = records();
  delete kept[name];
  await keep(kept);
  progress.delete(name);
}

/** The parts for Settings: whether each is here, the space it takes and a download in progress. A full build's own aren't listed. */
export function listParts(): PartInfo[] {
  if (!app.isPackaged) return [];
  const kept = records();
  return PART_NAMES.filter(name => !carried(name))
    .map(name => ({ name, ready: !needsPart(name), installed: kept[name]?.installed ?? null, progress: progress.get(name) ?? null }));
}

/** What updating to a release downloads beyond the app: the new version of each part this Mac has, where it changed. */
export function changedParts(manifest: unknown): Array<{ name: PartName; size: number }> {
  const kept = records();
  return PART_NAMES.flatMap(name => {
    const current = had(name, kept);
    if (current === undefined) return [];
    const released = releasedPart(manifest, name);
    return released.sha256 === current.sha256 ? [] : [{ name, size: released.size }];
  });
}

/**
 * Before an update restarts the app: the new version of each part this Mac has, where it changed, downloaded and checked beside the
 * ones in use, and every part's record moved to the new release; a full build's unchanged parts are copied out of it. That release's
 * first start puts them in place.
 */
export async function stageParts(version: string, manifest: unknown, signal: AbortSignal, onBytes: (received: number) => void): Promise<void> {
  const kept = records();
  const next = path.join(store(), 'next');
  await rm(next, { recursive: true, force: true });
  const staged: Records = {};
  let done = 0;
  for (const name of PART_NAMES) {
    const current = had(name, kept);
    if (current === undefined) continue;
    const released = releasedPart(manifest, name);
    await mkdir(next, { recursive: true });
    if (released.sha256 === current.sha256) {
      if (!carried(name)) {
        staged[name] = { ...current as Kept, version };
        continue;
      }
      await run('/usr/bin/ditto', [bundleIn(process.resourcesPath, name), bundleIn(next, name)]);
      staged[name] = { ...released, version, installed: await installedSize(bundleIn(next, name)) };
      continue;
    }
    const zip = path.join(next, `${name}.zip`);
    await downloadChecked(partUrl(name, version), zip, released, received => onBytes(done + received), signal);
    done += released.size;
    const bundle = await unpack(name, zip, next);
    await rm(zip, { force: true });
    staged[name] = { ...released, version, installed: await installedSize(bundle) };
  }
  if (Object.keys(staged).length === 0) return;
  await mkdir(next, { recursive: true });
  await writeFile(path.join(next, 'parts.json'), JSON.stringify({ version, parts: staged }));
}

function later(version: unknown, than: string): boolean {
  const next = releaseVersion(version);
  const current = installedVersion(than);
  const difference = next?.findIndex((part, index) => part !== current?.[index]) ?? -1;
  return next !== null && current !== null && difference >= 0 && next[difference] > current[difference];
}

/**
 * At start, before anything runs a part: once this app is the release an update staged parts for, they're put in place.
 * Parts staged for an earlier release are dropped; a later release's wait for its update to install.
 */
export function settleParts(): void {
  if (!app.isPackaged || !existsSync(store())) return;
  // What a download that stopped with the app left.
  for (const left of readdirSync(store()).filter(entry => entry.startsWith('.download-'))) rmSync(path.join(store(), left), { recursive: true, force: true });
  const next = path.join(store(), 'next');
  if (!existsSync(next)) return;
  let staged: { version?: unknown; parts?: Records } = {};
  try { staged = JSON.parse(readFileSync(path.join(next, 'parts.json'), 'utf8')) as typeof staged; }
  catch { /* an update stopped while staging */ }
  const version = app.getVersion();
  if (later(staged.version, version)) return;
  if (staged.version === version) {
    const kept = records();
    for (const name of PART_NAMES) {
      const record = staged.parts?.[name];
      // A release that carries the part runs its own.
      if (record === undefined || carried(name)) continue;
      if (existsSync(bundleIn(next, name))) {
        rmSync(bundleIn(store(), name), { recursive: true, force: true });
        renameSync(bundleIn(next, name), bundleIn(store(), name));
      }
      kept[name] = record;
    }
    writeFileSync(path.join(store(), 'parts.json'), JSON.stringify(kept));
  }
  rmSync(next, { recursive: true, force: true });
}
