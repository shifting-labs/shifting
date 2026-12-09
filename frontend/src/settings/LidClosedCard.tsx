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
import { TriangleAlert } from 'lucide-react';
import { useEffect, useState } from 'react';
import { errorMessage, ipcFailure } from '../errorMessage';
import { lidClosedLine, type LidClosedMode, type LidClosedStatus } from './lidClosedModel';
import { Dialog, Segmented, SettingsCard, SettingsRow } from './primitives';

const MODES = [
  { value: 'SLEEP' as const, label: 'Sleep' },
  { value: 'FINISH_TASKS' as const, label: 'Finish tasks' },
  { value: 'STAY_AWAKE' as const, label: 'Stay awake' },
];

/** Reads the setting while visible; a missing bridge call (an older fixture) leaves the card out. */
export function useLidClosed(): [LidClosedStatus | null, (status: LidClosedStatus) => void] {
  const [status, setStatus] = useState<LidClosedStatus | null>(null);
  useEffect(() => {
    let active = true;
    const read = () => {
      if (document.visibilityState !== 'visible') return;
      try {
        void window.bridge.getLidClosed().then(next => { if (active) setStatus(next); }).catch(() => {});
      }
      catch { /* no bridge call: the card stays out */ }
    };
    read();
    // Running tasks and the battery change by themselves.
    const timer = setInterval(read, 5000);
    return () => { active = false; clearInterval(timer); };
  }, []);
  return [status, setStatus];
}

export function LidClosedLine({ status }: { status: LidClosedStatus }) {
  const line = lidClosedLine(status);
  if (line.tone === 'plain') return <>{line.text}</>;
  if (line.tone === 'warn') return <span className="setw-link-note is-warn"><TriangleAlert size={14} aria-hidden />{line.text}</span>;
  return <span className="setw-link-note"><span className={`setw-dot${line.tone === 'ok' ? ' is-ok' : ''}`} />{line.text}</span>;
}

/** The section as drawn; the card owns the reads, saves and dialogs. */
export function LidClosedContents({ status, busy, pick, remove }: {
  status: LidClosedStatus; busy: boolean; pick(mode: LidClosedMode): void; remove(): void;
}) {
  return <>
    <div className="setw-section"><span className="setw-section-title">Lid closed</span></div>
    <SettingsCard footer={status.mode === 'SLEEP' ? undefined : <div className="setw-foot-row">
      <span>Shifting lets this Mac sleep at 20% battery or when it gets too hot. A closed Mac in a bag still warms up.</span>
    </div>}>
      <SettingsRow title="When you close the lid" subtitle={<LidClosedLine status={status} />}>
        <Segmented label="When you close the lid" value={status.mode} onChange={pick}
          options={MODES.map(mode => ({ ...mode, disabled: busy && mode.value !== status.mode }))} />
      </SettingsRow>
      {status.permitted && <SettingsRow title="Sleep permission" subtitle="Shifting can change this Mac’s sleep setting without asking for your password.">
        <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={remove}>Remove…</Button>
      </SettingsRow>}
    </SettingsCard>
  </>;
}

export function LidClosedCard({ onError }: { onError: (message: string | null) => void }) {
  const [status, setStatus] = useLidClosed();
  const [busy, setBusy] = useState(false);
  const [asking, setAsking] = useState<LidClosedMode | null>(null);
  const [removing, setRemoving] = useState(false);
  if (status === null) return null;

  const run = (request: () => Promise<LidClosedStatus>) => {
    setBusy(true);
    onError(null);
    void request().then(setStatus).catch(failure => onError(errorMessage(ipcFailure(failure)))).finally(() => setBusy(false));
  };
  const pick = (mode: LidClosedMode) => {
    if (busy || mode === status.mode) return;
    if (mode !== 'SLEEP' && !status.permitted) setAsking(mode);
    else run(() => window.bridge.saveLidClosed(mode));
  };

  return <>
    <LidClosedContents status={status} busy={busy} pick={pick} remove={() => setRemoving(true)} />
    {asking !== null && <Dialog title="Keep this Mac awake with the lid closed?" confirmLabel="Continue" onCancel={() => setAsking(null)}
      onConfirm={() => { const mode = asking; setAsking(null); run(() => window.bridge.allowLidClosed(mode)); }}>
      <div className="setw-lid-dialog">
        <p>macOS asks for your password once. After that, Shifting can change this Mac’s sleep setting without asking.</p>
        <ul>
          <li>A closed Mac still warms up, more so in a bag. Shifting lets it sleep at 20% battery or when it gets too hot.</li>
          <li>Quitting Shifting puts sleep back to normal.</li>
        </ul>
      </div>
    </Dialog>}
    {removing && <Dialog title="Remove sleep permission?" confirmLabel="Remove permission" danger onCancel={() => setRemoving(false)}
      onConfirm={() => { setRemoving(false); run(() => window.bridge.removeLidClosedPermission()); }}>
      <div className="setw-lid-dialog">
        <p>This Mac goes back to sleeping when you close the lid, and Shifting can’t change that again until you allow it.</p>
        <p className="is-muted">macOS asks for your password to remove it.</p>
      </div>
    </Dialog>}
  </>;
}
