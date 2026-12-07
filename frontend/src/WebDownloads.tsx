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
import { Download, Folder, RotateCw, X } from 'lucide-react';
import { useEffect, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { relativeTime } from '@shifting/ui/relativeTime';
import type { WebDownload } from './types';

/** Bytes as people read them: 812 KB, 3.4 MB, 21 MB. */
export function fileSize(bytes: number): string {
  const units = ['bytes', 'KB', 'MB', 'GB'];
  let value = bytes;
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) { value /= 1000; unit++; }
  return `${unit === 0 || value >= 10 ? Math.round(value) : value.toFixed(1)} ${units[unit]}`;
}

/** What a download's line says under its name. */
export function downloadStatus(download: WebDownload, now = Date.now()): string {
  if (download.state === 'cancelled') return 'Cancelled';
  if (download.state === 'interrupted') return 'Failed. Try again.';
  if (download.state === 'completed') {
    let host = '';
    try { host = ` · ${new URL(download.url).host.replace(/^www\./, '')}`; }
    catch { /* A data or blob download has no site to name. */ }
    return `${fileSize(download.total || download.received)}${host} · ${relativeTime(download.startedAt, { now })}`;
  }
  if (download.total <= 0) return fileSize(download.received);
  const seconds = download.perSecond > 0 ? (download.total - download.received) / download.perSecond : 0;
  const left = seconds <= 0 ? '' : seconds < 60 ? ` · ${Math.ceil(seconds)} s left` : ` · ${Math.ceil(seconds / 60)} min left`;
  return `${fileSize(download.received)} of ${fileSize(download.total)}${left}`;
}

export function useWebDownloads(): WebDownload[] {
  const [downloads, setDownloads] = useState<WebDownload[]>([]);
  useEffect(() => {
    let current = true;
    void window.bridge.getWebDownloads().then(list => { if (current) setDownloads(list); }, () => {});
    const off = window.bridge.onWebDownloads(setDownloads);
    return () => { current = false; off(); };
  }, []);
  return downloads;
}

/** The toolbar's downloads button: a ring fills while files arrive. */
export function DownloadsButton({ downloads, open, onToggle }: { downloads: WebDownload[]; open: boolean; onToggle: () => void }) {
  const active = downloads.filter(download => download.state === 'progressing' && download.total > 0);
  const total = active.reduce((sum, download) => sum + download.total, 0);
  const progress = total === 0 ? 0 : active.reduce((sum, download) => sum + download.received, 0) / total;
  const circle = 2 * Math.PI * 7;
  return <button type="button" className={`inapp-browser__nav-btn inapp-browser__downloads${open ? ' is-open' : ''}`} aria-label="Downloads" aria-expanded={open}
    title={active.length > 0 ? `Downloading ${active.length === 1 ? '1 file' : `${active.length} files`}` : 'Downloads'} onClick={onToggle}>
    <Download size={14} />
    {active.length > 0 && <svg className="inapp-browser__ring" viewBox="0 0 18 18" aria-hidden="true">
      <circle cx="9" cy="9" r="7" strokeDasharray={`${circle * progress} ${circle}`} />
    </svg>}
  </button>;
}

/** The list of this session's downloads, over a picture of the page. */
export function DownloadsPanel({ downloads, run, onClose, onSettings }: {
  downloads: WebDownload[];
  run: (action: Promise<void>) => void;
  onClose: () => void;
  onSettings: () => void;
}) {
  const host = usePopoverDismiss<HTMLDivElement>(onClose, true);
  const [folder, setFolder] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getDownloadSettings().then(settings => { if (current) setFolder(settings.folder); }, () => {});
    return () => { current = false; };
  }, []);
  return <div ref={host} className="downloads-panel" role="dialog" aria-label="Downloads">
    <div className="downloads-panel__head">Downloads</div>
    {downloads.length === 0 && <p className="downloads-panel__empty">Files you download show here.</p>}
    <ul className="downloads-panel__list">
      {downloads.map(download => <li key={download.id} className={`downloads-panel__row is-${download.state}`}>
        <button type="button" className="downloads-panel__file" disabled={download.state !== 'completed'} title={download.path || download.filename}
          onClick={() => run(window.bridge.openWebDownload(download.id))}>
          <span className="downloads-panel__name">{download.filename}</span>
          <span className="downloads-panel__status">{downloadStatus(download)}</span>
          {download.state === 'progressing' && download.total > 0 && <span className="downloads-panel__bar" style={{ width: `${Math.round(100 * download.received / download.total)}%` }} />}
        </button>
        {download.state === 'progressing' && <button type="button" className="downloads-panel__tool" aria-label={`Cancel ${download.filename}`} title="Cancel"
          onClick={() => run(window.bridge.cancelWebDownload(download.id))}><X size={14} /></button>}
        {download.state === 'completed' && <button type="button" className="downloads-panel__tool" aria-label={`Show ${download.filename} in Finder`} title="Show in Finder"
          onClick={() => run(window.bridge.showWebDownload(download.id))}><Folder size={14} /></button>}
        {(download.state === 'interrupted' || download.state === 'cancelled') && <button type="button" className="downloads-panel__tool" aria-label={`Retry ${download.filename}`}
          title="Retry" onClick={() => run(window.bridge.retryWebDownload(download.id))}><RotateCw size={14} /></button>}
      </li>)}
    </ul>
    <div className="downloads-panel__foot">
      <span title={folder ?? undefined}>Saved to {folder === null ? '…' : folder.split('/').filter(Boolean).at(-1) ?? folder}</span>
      <button type="button" className="downloads-panel__change" onClick={() => { onClose(); onSettings(); }}>Change</button>
    </div>
  </div>;
}
