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
import { useEffect, useRef, useState } from 'react';
import type { AppUpdateState } from './contracts';

export default function UpdateButton() {
  const [state, setState] = useState<AppUpdateState>({ status: 'idle' });
  useEffect(() => {
    // Test pages may lack the update bridge or answer it with nothing; like the mic without the voice bridge, they get no button.
    if (typeof window.bridge?.onAppUpdate !== 'function' || typeof window.bridge.readAppUpdate !== 'function') return;
    let live = true;
    let changed = false;
    const unsubscribe = window.bridge.onAppUpdate(next => { changed = true; if (live) setState(next); });
    void window.bridge.readAppUpdate().then(next => { if (live && !changed && next) setState(next); }).catch(() => {});
    return () => { live = false; unsubscribe(); };
  }, []);
  return <UpdateAction state={state} onClick={() => {
    void window.bridge.installAppUpdate().catch(() => setState(previous => previous.status === 'idle' ? previous
      : { status: 'error', version: previous.version, message: 'The update couldn’t start. Shifting is still running.' }));
  }} />;
}

type Mark = 'available' | 'down' | 'verify' | 'ready' | 'restart' | 'failed';
type View = { mark: Mark; percent: number; label: string; meta?: string; tip: string; name: string; said: string; busy: boolean; tone?: string };

const mb = (bytes: number) => `${Math.round(bytes / 1_000_000)} MB`;

/** What the row shows: a short label in the pop-out, the sentence in the rail's tip, and one line for screen readers per phase. */
function view(state: Exclude<AppUpdateState, { status: 'idle' }>): View {
  const v = `v${state.version}`;
  const percent = state.progress !== undefined && state.progress < 1 ? Math.floor(state.progress * 100) : null;
  switch (state.status) {
    case 'available': return { mark: 'available', percent: 0, label: `Update to ${v}`, meta: state.total ? mb(state.total) : undefined,
      tip: `Update to ${v}\n${state.total ? `${mb(state.total)}. ` : ''}Shifting restarts when it’s ready.`, name: `Update to ${v}`,
      said: `Shifting ${state.version} is available.`, busy: false };
    case 'confirming': return { mark: 'available', percent: 0, label: 'Checking running work…',
      tip: 'Checking running work…\nIf tasks are running, you’ll be asked first.', name: 'Checking running work…', said: '', busy: true };
    case 'downloaded': return { mark: 'ready', percent: 0, label: 'Restart to install', meta: v, tip: `Restart to install ${v}\nDownloaded and checked.`,
      name: `Restart to install ${v}`, said: 'Update ready. Restart to install.', busy: false, tone: 'ready' };
    case 'restarting': return { mark: 'restart', percent: 0, label: 'Restarting…', tip: 'Restarting…', name: 'Restarting…',
      said: 'Restarting to install the update.', busy: true };
    case 'error': return { mark: 'failed', percent: 0, label: `Retry ${v}`, tip: `Update failed. Click to retry.${state.message ? `\n${state.message}` : ''}`,
      name: `Retry ${v}`, said: '', busy: false, tone: 'failed' };
  }
  if (percent === null) return { mark: 'verify', percent: 100, label: 'Verifying', tip: 'Checking the download…\nSize, checksum, then signature.',
    name: 'Verifying the download', said: 'Download complete. Checking it.', busy: true };
  if (state.stalled) return { mark: 'down', percent, label: 'Download stalled', meta: `${percent}%`,
    tip: `Download stalled at ${percent}%\nNo data for over 30 s. Waiting for the network.`, name: `Download stalled at ${percent}%`,
    said: 'Download stalled.', busy: true, tone: 'stalled' };
  const amount = state.received !== undefined && state.total ? `${Math.round(state.received / 1_000_000)} of ${mb(state.total)}` : '';
  return { mark: 'down', percent, label: 'Downloading', meta: `${percent}%`, tip: `Downloading ${v} · ${percent}%${amount && `\n${amount}`}`,
    name: `Downloading ${percent}%${amount && `, ${amount}`}`, said: 'Downloading the update.', busy: true };
}

export function UpdateAction({ state, onClick }: { state: AppUpdateState; onClick: () => void }) {
  const button = useRef<HTMLButtonElement>(null);
  const failed = state.status === 'error';
  useEffect(() => {
    // The rail opens this icon's tip for a while: the person clicked Update and is waiting for a restart, not pointing at the rail.
    if (failed) button.current?.dispatchEvent(new CustomEvent('rail-tip', { bubbles: true, detail: 8000 }));
  }, [failed]);
  if (state.status === 'idle') return null;
  const row = view(state);
  // aria-disabled keeps a busy button reachable with Tab, so its name can be read with the percent in it.
  return <div className={`app-sidebar__update${row.tone ? ` is-${row.tone}` : ''}`}>
    <button ref={button} type="button" className="app-sidebar__item" aria-label={row.name} data-tip={row.tip}
      aria-disabled={row.busy || undefined} aria-busy={row.busy || undefined} onClick={row.busy ? undefined : onClick}>
      <UpdateGlyph mark={row.mark} percent={row.percent} />
      <span className="app-sidebar__label">{row.label}</span>
      {row.meta && <span className="app-sidebar__update-meta">{row.meta}</span>}
    </button>
    <span className="sr-only" role="status">{row.said}</span>
    {state.message && <p className="app-sidebar__update-error" role="alert">{state.message}</p>}
  </div>;
}

const ARC = 2 * Math.PI * 9;

/**
 * One drawing for every state, a ring and a mark, drawn like the Lucide icons beside it. Its layers stay mounted, so CSS
 * fades, turns and fills between states. The turning ring and the dots are HTML boxes, which animate on the compositor.
 */
function UpdateGlyph({ mark, percent }: { mark: Mark; percent: number }) {
  const turned = mark === 'ready' || mark === 'restart' || mark === 'failed';
  // Below 1% a short dash stays, so the ring shows a dot at the top once the download has started.
  const arc = mark === 'verify' ? 0 : ARC - Math.max(ARC * percent / 100, 0.3);
  return <span aria-hidden="true" className={`update-glyph is-${mark}`}>
    <svg className="lucide" width={16} height={16} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeLinecap="round" strokeLinejoin="round">
      <circle cx={12} cy={12} r={9} style={{ opacity: mark === 'down' ? 0.22 : mark === 'available' || mark === 'verify' ? 1 : 0 }} />
      <circle cx={12} cy={12} r={9} strokeDasharray={ARC} transform="rotate(-90 12 12)"
        style={{ opacity: mark === 'down' || mark === 'verify' ? 1 : 0, strokeDashoffset: Number(arc.toFixed(2)) }} />
      <g className="update-glyph__arrow" style={{ opacity: mark === 'verify' || mark === 'failed' ? 0 : 1 }}>
        <path d="M12 15.5v-7" /><path d="m8.5 12 3.5-3.5 3.5 3.5" />
      </g>
      <g style={{ opacity: mark === 'failed' ? 1 : 0 }}><path d="M12 8v4.5" /><path d="M12 16h.01" /></g>
    </svg>
    <span className="update-glyph__turn" style={{ opacity: turned ? 1 : 0 }}>
      <svg className="lucide" width={16} height={16} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeLinecap="round" strokeLinejoin="round">
        <path d="M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8" /><path d="M21 3v5h-5" />
      </svg>
    </span>
    <span className="update-glyph__dots" style={{ opacity: mark === 'verify' ? 1 : 0 }}><i /><i /><i /></span>
  </span>;
}
