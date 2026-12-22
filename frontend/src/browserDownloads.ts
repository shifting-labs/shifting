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
import { randomUUID } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { app, shell, type DownloadItem, type Session } from 'electron';
import { writePrivateJson } from './privateFile';
import type { WebDownload } from './types';

const KEPT = 20;
const PROGRESS_MS = 250;

type Settings = { folder: string; ask: boolean };
type Entry = { download: WebDownload; item: DownloadItem | null; session: Session };

/** A name not taken in the folder: "report.pdf", then "report (1).pdf". */
export function freeName(folder: string, filename: string, exists: (file: string) => boolean = fs.existsSync): string {
  const { name, ext } = path.parse(filename || 'download');
  for (let copy = 0; ; copy++) {
    const candidate = path.join(folder, copy === 0 ? `${name}${ext}` : `${name} (${copy})${ext}`);
    if (!exists(candidate)) return candidate;
  }
}

/**
 * Marks a file as downloaded from the internet, so macOS checks it before it first opens. Electron leaves the mark
 * to the app.
 */
export function markDownloaded(file: string, from: string): void {
  // The flags say "downloaded"; the time is hexadecimal seconds, as Safari writes it.
  const value = `0081;${Math.floor(Date.now() / 1000).toString(16)};Shifting;`;
  execFile('/usr/bin/xattr', ['-w', 'com.apple.quarantine', value, file], error => {
    if (error) console.warn(`Unable to mark ${file} from ${from} as downloaded`, error);
  });
}

/** Files web pages download, in every space; the list lasts while Shifting runs. */
export class BrowserDownloads {
  private readonly entries = new Map<string, Entry>();
  private readonly watched = new WeakSet<Session>();
  private readonly asking = new Set<string>();
  private saved: Settings | null = null;
  private emitted = 0;

  constructor(private readonly file: () => string, private readonly changed: (downloads: WebDownload[]) => void) {}

  list(): WebDownload[] {
    return [...this.entries.values()].map(entry => ({ ...entry.download })).reverse();
  }

  settings(): Settings {
    if (this.saved) return this.saved;
    const fallback = { folder: app.getPath('downloads'), ask: false };
    try {
      const value = JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>;
      this.saved = {
        folder: typeof value.folder === 'string' && path.isAbsolute(value.folder) ? value.folder : fallback.folder,
        ask: value.ask === true,
      };
    }
    catch { this.saved = fallback; }
    return this.saved;
  }

  update(next: Partial<Settings>): void {
    if (next.folder !== undefined && !path.isAbsolute(next.folder)) throw new Error('Pick a folder.');
    const merged = { ...this.settings(), ...next };
    writePrivateJson(this.file(), merged);
    this.saved = merged;
  }

  /** The next download of this address asks where to save it, as Save Link As does. */
  askFor(url: string): void {
    this.asking.add(url);
  }

  watch(session: Session): void {
    if (this.watched.has(session)) return;
    this.watched.add(session);
    session.on('will-download', (_event, item) => this.start(item, session));
  }

  cancel(id: string): void {
    this.require(id).item?.cancel();
  }

  /** A failed or cancelled download starts again from its address. */
  retry(id: string): void {
    const entry = this.require(id);
    if (entry.download.state === 'progressing') return;
    this.entries.delete(id);
    entry.session.downloadURL(entry.download.url);
    this.emit(true);
  }

  async open(id: string): Promise<void> {
    const failure = await shell.openPath(this.finished(id));
    if (failure) throw new Error(failure);
  }

  show(id: string): void {
    shell.showItemInFolder(this.finished(id));
  }

  private start(item: DownloadItem, session: Session): void {
    const { folder, ask } = this.settings();
    const url = item.getURL();
    if (ask || this.asking.delete(url)) item.setSaveDialogOptions({ defaultPath: path.join(folder, item.getFilename()) });
    else item.setSavePath(freeName(folder, item.getFilename()));
    const id = randomUUID();
    const entry: Entry = {
      item, session,
      download: { id, filename: item.getFilename(), url, path: item.getSavePath(), state: 'progressing', received: 0, total: item.getTotalBytes(), perSecond: 0, startedAt: new Date().toISOString() },
    };
    this.entries.set(id, entry);
    const read = (state: WebDownload['state']) => {
      entry.download = {
        ...entry.download, state, path: item.getSavePath(), filename: path.basename(item.getSavePath()) || entry.download.filename,
        received: item.getReceivedBytes(), total: item.getTotalBytes(), perSecond: item.getCurrentBytesPerSecond(),
      };
    };
    item.on('updated', (_event, state) => {
      read(state === 'interrupted' ? 'interrupted' : 'progressing');
      this.emit(state === 'interrupted');
    });
    item.once('done', (_event, state) => {
      read(state);
      entry.item = null;
      if (state === 'completed') markDownloaded(entry.download.path, url);
      this.emit(true);
    });
    for (const old of [...this.entries.values()].filter(other => other.download.state !== 'progressing').slice(0, Math.max(0, this.entries.size - KEPT))) {
      this.entries.delete(old.download.id);
    }
    this.emit(true);
  }

  private require(id: string): Entry {
    const entry = this.entries.get(id);
    if (!entry) throw new Error('This download is no longer listed.');
    return entry;
  }

  private finished(id: string): string {
    const entry = this.require(id);
    if (entry.download.state !== 'completed') throw new Error('This download has not finished.');
    return entry.download.path;
  }

  // Progress arrives many times a second; a few updates a second are enough to draw.
  private emit(now: boolean): void {
    if (!now && Date.now() - this.emitted < PROGRESS_MS) return;
    this.emitted = Date.now();
    this.changed(this.list());
  }
}
