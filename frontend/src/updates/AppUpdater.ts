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
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { app, autoUpdater, dialog, type BrowserWindow } from 'electron';
import { changedParts, DamagedDownload, downloadChecked, stageParts } from '../parts';
import { installedVersion, newerRelease, RELEASES_URL, type AppUpdateState } from './contracts';

declare const __SHIFTING_SIGNED_RELEASE__: boolean;
const CHECK_INTERVAL = 60 * 60_000;
const WORK_CHECK_INTERVAL = 10_000;
const STALL_AFTER = 30_000;

/** Metadata checks never start Squirrel: its check downloads, so only the user's click may call it. */
export class AppUpdater {
  private state: AppUpdateState = { status: 'idle' };
  private timer?: ReturnType<typeof setInterval>;
  private restartTimer?: ReturnType<typeof setTimeout>;
  private checking = false;
  private stopped = false;
  private downloaded = false;
  private shutdownStarted = false;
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
      || !['arm64', 'x64'].includes(process.arch) || !installedVersion(app.getVersion())) return;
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
    clearTimeout(this.restartTimer);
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
        this.publish(version === null ? { status: 'idle' } : { status: 'available', version, total: updateSize(entry) });
      }
    }
    catch (error) { console.warn('Unable to check for a Shifting update', error); }
    finally { this.checking = false; }
  }

  async install(): Promise<void> {
    if (!this.enabled || this.stopped || !['available', 'downloaded', 'error'].includes(this.state.status) || !('version' in this.state)) return;
    if (this.downloaded) return this.tryRestart('click');
    const { version, total } = this.state;
    this.publish({ status: 'downloading', version, progress: 0, total });
    try {
      const feed = await this.fetchRelease(version);
      if (this.stopped) return;
      // Squirrel reports nothing until its own download ends, so it gets the zip Shifting already counted and checked.
      // It still checks the app's code signature before anything is installed.
      autoUpdater.setFeedURL({ url: pathToFileURL(feed).href });
      autoUpdater.checkForUpdates();
    }
    catch (error) { this.failed(error); }
  }

  private async tryRestart(trigger: 'automatic' | 'click'): Promise<void> {
    if (this.stopped || this.state.status === 'idle') return;
    clearTimeout(this.restartTimer);
    const { version, total } = this.state;
    if (trigger === 'click' || this.state.status !== 'downloaded') this.publish({ status: 'confirming', version, total });
    // A click takes over from any background check still in flight, even if the user then cancels.
    const checking = this.state;
    try {
      // Once shutdown starts the backend may no longer be available to answer a retry.
      const running = this.shutdownStarted ? false : await this.hasRunningWork().catch(() => undefined);
      if (this.stopped || this.state !== checking) return;
      if (running === undefined) return this.waitForIdle(version, total, 'Couldn’t check running work. Shifting will try again.');
      if (running) {
        const interrupt = trigger === 'click' && await this.confirmRestart(version);
        if (this.stopped || this.state !== checking) return;
        if (!interrupt) return this.waitForIdle(version, total);
      }
      this.shutdownStarted = true;
      this.publish({ status: 'restarting', version });
      await this.prepareRestart();
      if (!this.stopped) autoUpdater.quitAndInstall();
    }
    catch (error) { this.failed(error); }
  }

  private waitForIdle(version: string, total?: number, message?: string): void {
    if (this.state.status !== 'downloaded' || this.state.message !== message) this.publish({ status: 'downloaded', version, total, message });
    this.restartTimer = setTimeout(() => { void this.tryRestart('automatic'); }, WORK_CHECK_INTERVAL);
    this.restartTimer.unref();
  }

  private async confirmRestart(version: string): Promise<boolean> {
    const window = this.window();
    if (!window || window.isDestroyed()) return false;
    const result = await dialog.showMessageBox(window, {
      type: 'warning', title: 'Update Shifting', message: 'Interrupt running work to update now?',
      detail: `Restarting to install Shifting ${version} will interrupt running tasks and terminal commands. Cancel to wait until they finish.`,
      buttons: ['Cancel', 'Update anyway'], defaultId: 0, cancelId: 0, noLink: true,
    });
    return result.response === 1;
  }

  /**
   * Downloads the release the user clicked and the new version of each part this Mac has, where it changed, checks each against the
   * size and SHA-256 the release names, and returns a local feed that points at the app.
   */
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
    const total = updateSize(entry);
    let stall: ReturnType<typeof setTimeout> | undefined;
    const waiting = () => {
      clearTimeout(stall);
      stall = setTimeout(() => { if (this.state.status === 'downloading') this.publish({ ...this.state, stalled: true }); }, STALL_AFTER);
    };
    const arrived = (received: number) => {
      waiting();
      // Whole percents only, so a large download sends at most a hundred updates.
      const progress = Math.min(Math.floor(received / total * 100), 99) / 100;
      if (this.state.status === 'downloading' && (this.state.progress !== progress || this.state.stalled)) {
        this.publish({ ...this.state, progress, received, total, stalled: false });
      }
    };
    const folder = this.folder = await mkdtemp(join(tmpdir(), 'shifting-update-'));
    const zip = join(folder, 'update.zip');
    waiting();
    try {
      await downloadChecked(url, zip, { sha256, size }, arrived, signal);
      await stageParts(version, entry, signal, received => arrived(size + received));
    }
    finally { clearTimeout(stall); }
    if (this.state.status === 'downloading') this.publish({ ...this.state, progress: 1, received: total });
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
    clearTimeout(this.restartTimer);
    this.discard();
    const state = this.state;
    if (this.stopped || state.status === 'idle') return;
    // At progress 1 Shifting's own checks have passed, so an error is Squirrel's signature check.
    const message = this.downloaded ? 'The update couldn’t be installed. Shifting is still running.'
      : error instanceof DamagedDownload ? 'The download was damaged. Retry gets a fresh copy.'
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
    void this.tryRestart('automatic');
  };
}

/** The app's download, and each part this Mac has that the release changed. */
function updateSize(entry: unknown): number {
  return (entry as { size: number }).size + changedParts(entry).reduce((sum, part) => sum + part.size, 0);
}
