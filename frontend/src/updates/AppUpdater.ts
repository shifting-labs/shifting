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
import { mkdtemp, open, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { app, autoUpdater, dialog, type BrowserWindow } from 'electron';
import { newerRelease, RELEASES_URL, releaseVersion, type AppUpdateState } from './contracts';

declare const __SHIFTING_SIGNED_RELEASE__: boolean;
const CHECK_INTERVAL = 60 * 60_000;
const STALL_AFTER = 30_000;
// A connection that went quiet never errors by itself, and a busy button cannot be clicked to retry.
const GIVE_UP_AFTER = 5 * 60_000;

class DamagedUpdate extends Error {}

/** Metadata checks never start Squirrel: its check downloads, so only the user's click may call it. */
export class AppUpdater {
  private state: AppUpdateState = { status: 'idle' };
  private timer?: ReturnType<typeof setInterval>;
  private checking = false;
  private stopped = false;
  private downloaded = false;
  private restartConfirmed = false;
  private enabled = false;
  private download?: AbortController;
  private folder?: string;

  constructor(
    private readonly window: () => BrowserWindow | null,
    private readonly hasRunningWork: () => Promise<boolean>,
    private readonly prepareRestart: () => Promise<void>,
  ) {}

  read(): AppUpdateState { return this.state; }

  start(): void {
    if (this.enabled || !app.isPackaged || process.platform !== 'darwin' || process.mas
      || typeof __SHIFTING_SIGNED_RELEASE__ === 'undefined' || !__SHIFTING_SIGNED_RELEASE__
      || !['arm64', 'x64'].includes(process.arch) || !releaseVersion(app.getVersion())) return;
    this.enabled = true;
    autoUpdater.on('error', this.failed);
    autoUpdater.on('update-not-available', this.unavailable);
    autoUpdater.on('update-downloaded', this.ready);
    void this.check();
    this.timer = setInterval(() => { void this.check(); }, CHECK_INTERVAL);
    this.timer.unref();
  }

  stop(): void {
    this.stopped = true;
    clearInterval(this.timer);
    this.discard();
  }

  private publish(state: AppUpdateState): void {
    this.state = state;
    const window = this.window();
    if (window && !window.isDestroyed()) window.webContents.send('app:update-changed', state);
  }

  async check(): Promise<void> {
    if (!this.enabled || this.stopped || this.checking || !['idle', 'available'].includes(this.state.status)) return;
    this.checking = true;
    try {
      const response = await fetch(`${RELEASES_URL}/latest/download/update-darwin-${process.arch}.json`, {
        signal: AbortSignal.timeout(20_000), cache: 'no-store',
      });
      if (response.status === 404) return;
      if (!response.ok) throw new Error(`Update check returned ${response.status}`);
      const entry: unknown = await response.json();
      const version = newerRelease(entry, app.getVersion(), process.arch);
      // A click while the request was in flight owns the state until it finishes.
      if (!this.stopped && ['idle', 'available'].includes(this.state.status)) {
        this.publish(version === null ? { status: 'idle' } : { status: 'available', version, total: (entry as { size: number }).size });
      }
    }
    catch (error) { console.warn('Unable to check for a Shifting update', error); }
    finally { this.checking = false; }
  }

  async install(): Promise<void> {
    if (!this.enabled || this.stopped || !['available', 'downloaded', 'error'].includes(this.state.status) || !('version' in this.state)) return;
    if (!this.downloaded) this.restartConfirmed = false;
    await this.confirmAndProceed(this.state.version);
  }

  private async confirmAndProceed(version: string): Promise<void> {
    const total = this.state.status === 'idle' ? undefined : this.state.total;
    this.publish({ status: 'confirming', version, total });
    try {
      const running = !this.restartConfirmed && await this.hasRunningWork();
      if (this.stopped) return;
      if (running) {
        const window = this.window();
        if (!window || window.isDestroyed()) throw new Error('Open Shifting to start the update.');
        const result = await dialog.showMessageBox(window, {
          type: 'warning', title: 'Update Shifting', message: 'Update and interrupt running work?',
          detail: this.downloaded ? `Shifting ${version} is ready. Restarting now will interrupt running tasks and terminal commands.`
            : `Shifting ${version} will download and restart automatically. Running tasks and terminal commands will be interrupted when it restarts, including work started during the download.`,
          buttons: ['Cancel', 'Update and restart'], defaultId: 0, cancelId: 0, noLink: true,
        });
        if (result.response !== 1) { this.publish({ status: this.downloaded ? 'downloaded' : 'available', version, total }); return; }
        this.restartConfirmed = true;
      }
      if (this.stopped) return;
      if (this.downloaded) {
        // Shutdown may already have stopped the backend when preparation fails and the user retries.
        this.restartConfirmed = true;
        this.publish({ status: 'restarting', version });
        await this.prepareRestart();
        if (!this.stopped) autoUpdater.quitAndInstall();
        return;
      }
      this.publish({ status: 'downloading', version, progress: 0, total });
      const feed = await this.fetchRelease(version);
      if (this.stopped) return;
      // Squirrel reports nothing until its own download ends, so it gets the zip Shifting already counted and checked.
      // It still checks the app's code signature before anything is installed.
      autoUpdater.setFeedURL({ url: pathToFileURL(feed).href });
      autoUpdater.checkForUpdates();
    }
    catch (error) { this.failed(error); }
  }

  /** Downloads the release the user clicked, checks its size and SHA-256, and returns a local feed that points at it. */
  private async fetchRelease(version: string): Promise<string> {
    this.discard();
    const controller = this.download = new AbortController();
    const { signal } = controller;
    // Pin the manifest to the version the user clicked, even if a newer release appears during the download.
    const manifest = await fetch(`${RELEASES_URL}/download/v${version}/update-darwin-${process.arch}.json`, { signal, cache: 'no-store' });
    if (!manifest.ok) throw new Error(`Update manifest returned ${manifest.status}`);
    const entry: unknown = await manifest.json();
    if (newerRelease(entry, app.getVersion(), process.arch) !== version) throw new Error('The update manifest names another version');
    const { url, sha256, size } = entry as { url: string; sha256: string; size: number };
    let stall: ReturnType<typeof setTimeout> | undefined;
    let quiet: ReturnType<typeof setTimeout> | undefined;
    const waiting = () => {
      clearTimeout(stall);
      clearTimeout(quiet);
      stall = setTimeout(() => { if (this.state.status === 'downloading') this.publish({ ...this.state, stalled: true }); }, STALL_AFTER);
      quiet = setTimeout(() => controller.abort(), GIVE_UP_AFTER);
    };
    const folder = this.folder = await mkdtemp(join(tmpdir(), 'shifting-update-'));
    const zip = join(folder, 'update.zip');
    const hash = createHash('sha256');
    let received = 0;
    waiting();
    try {
      const response = await fetch(url, { signal });
      if (!response.ok || !response.body) throw new Error(`Update download returned ${response.status}`);
      const file = await open(zip, 'w');
      try {
        const reader = response.body.getReader();
        for (let chunk = await reader.read(); !chunk.done; chunk = await reader.read()) {
          waiting();
          hash.update(chunk.value);
          await file.write(chunk.value);
          received += chunk.value.byteLength;
          // Whole percents only, so a large download sends at most a hundred updates.
          const progress = Math.min(Math.floor(received / size * 100), 99) / 100;
          if (this.state.status === 'downloading' && (this.state.progress !== progress || this.state.stalled)) {
            this.publish({ ...this.state, progress, received, total: size, stalled: false });
          }
        }
      }
      finally { await file.close(); }
    }
    finally {
      clearTimeout(stall);
      clearTimeout(quiet);
    }
    if (received !== size || hash.digest('hex') !== sha256) throw new DamagedUpdate('The downloaded update does not match its manifest');
    if (this.state.status === 'downloading') this.publish({ ...this.state, progress: 1, received });
    const feed = join(folder, 'update.json');
    await writeFile(feed, JSON.stringify({ url: pathToFileURL(zip).href, name: version }));
    return feed;
  }

  /** Stops a download in flight and deletes its files; Squirrel keeps its own copy once it has one. */
  private discard(): void {
    this.download?.abort();
    this.download = undefined;
    if (this.folder) void rm(this.folder, { recursive: true, force: true });
    this.folder = undefined;
  }

  private failed = (error: unknown): void => {
    console.warn('Shifting update failed', error);
    this.discard();
    const state = this.state;
    if (this.stopped || state.status === 'idle') return;
    // At progress 1 Shifting's own checks have passed, so an error is Squirrel's signature check.
    const message = this.downloaded ? 'The update couldn’t be installed. Shifting is still running.'
      : error instanceof DamagedUpdate ? 'The download was damaged. Retry gets a fresh copy.'
      : state.status === 'confirming' ? 'The update couldn’t start. Shifting is still running.'
      : state.status === 'downloading' && state.progress === 1 ? 'macOS couldn’t verify the update. Shifting is still running.'
      : 'The download stopped. Shifting is still running.';
    this.publish({ status: 'error', version: state.version, total: state.total, message });
  };

  private unavailable = (): void => {
    this.discard();
    if (this.state.status === 'downloading') this.publish({ status: 'idle' });
  };

  private ready = (): void => {
    if (this.stopped || this.state.status !== 'downloading') return;
    // Squirrel emits this only after verifying the downloaded application's code signature.
    this.downloaded = true;
    this.discard();
    void this.confirmAndProceed(this.state.version);
  };
}
