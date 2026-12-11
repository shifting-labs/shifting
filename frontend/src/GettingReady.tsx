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
import { Button } from '@shifting/ui/slate';
import { ArrowDown } from 'lucide-react';
import { useEffect, useState } from 'react';
import { WindowControls } from './AppSidebar';
import { errorMessage } from './errorMessage';
import { bytes } from './resources/model';
import { SettingsCard } from './settings/primitives';
import type { PartProgress } from './types';
import './css/settings-window.css';
import './onboarding/setup.css';

type Start = { at: number; received: number };

/** Where the engine's download is: its bytes, and how long the rest takes at the pace since start, once there's a pace to go by. */
export function engineStatus(progress: PartProgress | null, start: Start | null, now: number): string {
  if (progress === null || progress.state === 'downloading' && progress.total === 0) return 'Starting the download…';
  if (progress.state === 'checking') return 'Checking it…';
  if (progress.state === 'ready') return 'Starting Shifting with it…';
  if (progress.state === 'failed') return progress.error ?? 'The download stopped.';
  const seconds = start === null ? 0 : (now - start.at) / 1000;
  const pace = start === null ? 0 : (progress.received - start.received) / seconds;
  const left = (progress.total - progress.received) / pace;
  const time = seconds < 2 || pace <= 0 ? '' : left < 90 ? ` · about ${Math.max(1, Math.round(left))} s left` : ` · about ${Math.round(left / 60)} min left`;
  return `${bytes(progress.received) || '0 MB'} of ${bytes(progress.total)}${time}`;
}

/** Work on this Mac, before its first task: the engine downloads and is checked, then Shifting starts again with it. */
export default function GettingReady() {
  // The pace is measured from the first bytes this screen saw.
  const [{ progress, start, at }, setView] = useState<{ progress: PartProgress | null; start: Start | null; at: number }>({ progress: null, start: null, at: 0 });
  const [leaving, setLeaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    const show = (next: PartProgress) => setView(current => {
      const now = Date.now();
      const moving = next.state === 'downloading' && next.received > 0;
      return { progress: next, at: now, start: !moving ? null : current.start ?? { at: now, received: next.received } };
    });
    const stop = window.bridge.parts.onChanged(next => { if (next.name === 'engine') show(next); });
    // The download began with the app; its progress so far is in the list.
    void window.bridge.parts.list().then(parts => {
      const known = parts.find(part => part.name === 'engine')?.progress;
      if (known) setView(current => current.progress === null ? { progress: known, start: null, at: Date.now() } : current);
    });
    return stop;
  }, []);
  const retry = () => {
    setError(null);
    window.bridge.parts.fetch('engine').catch(() => { /* the row says why */ });
  };
  const useHost = () => {
    setLeaving(true);
    window.bridge.chooseWork('host').catch(failure => { setLeaving(false); setError(errorMessage(failure)); });
  };
  const failed = progress?.state === 'failed';
  const status = engineStatus(progress, start, at);
  return <div className="setup-shell">
    <aside className="setup-sidebar">
      <WindowControls />
      <div className="setup-brand">Shifting<span>Your work, together.</span></div>
      <p>You can change this any time in Settings › General.</p>
    </aside>
    <main className="setup-main">
      <header><span className="setup-eyebrow">ON THIS MAC</span><h1>Getting this Mac ready</h1>
        <p>Shifting downloads what runs your work here, once. Updates bring only what changed.</p></header>
      {error !== null && <div className="setup-error" role="alert">{error}</div>}
      <div className="setup-body getting-ready">
        <SettingsCard footer={<div className="setw-foot-row"><span>Codex and the editor download the first time you use them. Each part is checked before it first runs.</span></div>}>
          <div className="setw-row">
            <span className="setw-tile"><ArrowDown size={16} strokeWidth={1.7} aria-hidden="true" /></span>
            <div className="setw-row-main"><div className="setw-row-title">Java and the backend</div>
              <div className="setw-row-sub" role={failed ? 'alert' : 'status'}>{status}</div></div>
            {failed && <div className="setw-row-controls"><Button variant="outline" type="button" className="setw-btn" onClick={retry}>Try again</Button></div>}
          </div>
          {!failed && <progress className="getting-ready__bar" max={progress?.total || 1} value={progress?.state === 'downloading' ? progress.received : progress === null ? 0 : progress.total || 1}
            aria-label="Engine download" />}
        </SettingsCard>
        <Button variant="outline" type="button" className="setw-btn" disabled={leaving} onClick={useHost}>Use my Cloud host instead</Button>
      </div>
    </main>
  </div>;
}
