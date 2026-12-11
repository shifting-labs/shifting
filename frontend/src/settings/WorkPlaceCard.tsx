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
import { Bot, CodeXml, Laptop, PackageCheck } from 'lucide-react';
import { useEffect, useState } from 'react';
import { CloudMark } from '../CloudMark';
import { errorMessage } from '../errorMessage';
import { bytes } from '../resources/model';
import type { PartInfo, PartName } from '../types';
import { Dialog, SettingsCard } from './primitives';

type Place = 'mac' | 'host';

const PLACES: ReadonlyArray<{ place: Place; title: string; sub: string }> = [
  { place: 'mac', title: 'On this Mac', sub: 'Tasks run here, with your code and agents' },
  { place: 'host', title: 'On your Cloud host', sub: 'Your server runs tasks; this Mac keeps only its keys' },
];

/** Settings › General: where this computer's work runs, and the switch to the other place, which starts Shifting again that way. */
export function WorkPlaceCard() {
  const here = window.bridge.workRuns ?? null;
  const [asking, setAsking] = useState<Place | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Nothing to switch where work can only run on your Cloud host.
  if (here === null || window.bridge.canWorkHere === false) return null;
  const switchTo = (where: Place) => {
    setBusy(true);
    setError(null);
    window.bridge.chooseWork(where).catch(failure => { setBusy(false); setAsking(null); setError(errorMessage(failure)); });
  };
  return <>
    <div className="setw-section"><span className="setw-section-title">Where work runs</span></div>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <SettingsCard footer={<div className="setw-foot-row"><span>Switching starts Shifting again the other way. What each keeps stays where it is.</span></div>}>
      {PLACES.map(({ place, title, sub }) => <div key={place} className="setw-row">
        {place === 'host' ? <CloudMark size={32} /> : <span className="setw-tile"><Laptop size={16} strokeWidth={1.7} aria-hidden="true" /></span>}
        <div className="setw-row-main"><div className="setw-row-title">{title}</div><div className="setw-row-sub">{sub}</div></div>
        <div className="setw-row-controls">{place === here ? <span className="setw-row-sub">In use</span>
          : <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => setAsking(place)}>Switch</Button>}</div>
      </div>)}
    </SettingsCard>
    {asking !== null && <Dialog title={asking === 'host' ? 'Run your work on your Cloud host?' : 'Run your work on this Mac?'} confirmLabel="Switch"
      confirmDisabled={busy} onCancel={() => setAsking(null)} onConfirm={() => switchTo(asking)}>
      <p>{asking === 'host'
        ? 'Shifting starts again as a client of your account. Tasks running on this Mac stop; what they did stays here for when you switch back.'
        : 'Shifting starts again with its own backend on this Mac. Your Cloud host keeps running its tasks.'}</p>
    </Dialog>}
  </>;
}

const PART_ROWS: ReadonlyArray<{ name: PartName; title: string; Icon: typeof Bot; here: (size: string) => string; later: string }> = [
  { name: 'engine', title: 'Engine', Icon: PackageCheck, here: size => `Java and the backend · ${size}`, later: 'Not downloaded · comes when Shifting starts' },
  { name: 'codex', title: 'Codex', Icon: Bot, here: size => `${size} · for Codex and DeepSeek`, later: 'Not downloaded · comes the first time you pick Codex or DeepSeek' },
  { name: 'editor', title: 'Editor', Icon: CodeXml, here: size => `${size} · for opening code`, later: 'Not downloaded · comes the first time you open code' },
];

/** The parts on this Mac: each one's size, or when it comes, and a download in progress; the engine stays, the others can go. */
export function PartRows({ parts, busy, onRemove }: { parts: PartInfo[]; busy: boolean; onRemove: (name: PartName) => void }) {
  return <SettingsCard footer={<div className="setw-foot-row"><span>Parts update with Shifting. Removing one frees its space; it downloads again when you use it.</span></div>}>
    {PART_ROWS.flatMap(({ name, title, Icon, here, later }) => {
      const part = parts.find(each => each.name === name);
      if (part === undefined) return [];
      const progress = part.progress;
      const sub = progress?.state === 'downloading' ? `Downloading${progress.total > 0 ? ` · ${bytes(progress.received) || '0 MB'} of ${bytes(progress.total)}` : '…'}`
        : progress?.state === 'checking' ? 'Checking…'
        : part.ready ? here(bytes(part.installed) || '—')
        : progress?.state === 'failed' ? progress.error ?? 'The download stopped.' : later;
      return [<div key={name} className="setw-row">
        <span className="setw-tile"><Icon size={16} strokeWidth={1.7} aria-hidden="true" /></span>
        <div className="setw-row-main"><div className="setw-row-title">{title}</div><div className="setw-row-sub">{sub}</div></div>
        {part.ready && <div className="setw-row-controls">{name === 'engine' ? <span className="setw-row-sub">In use</span>
          : <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => onRemove(name)}>Remove</Button>}</div>}
      </div>];
    })}
  </SettingsCard>;
}

/** Settings › General, for work on this Mac: the parts it downloaded, which a full copy of Shifting carries instead. */
export function PartsCard() {
  const mac = window.bridge.workRuns === 'mac';
  const [parts, setParts] = useState<PartInfo[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (!mac) return;
    const load = () => { window.bridge.parts.list().then(setParts).catch(() => { /* none to list */ }); };
    load();
    return window.bridge.parts.onChanged(load);
  }, [mac]);
  if (!mac || parts.length === 0) return null;
  const remove = (name: PartName) => {
    setBusy(true);
    setError(null);
    window.bridge.parts.remove(name).then(() => window.bridge.parts.list()).then(setParts)
      .catch(failure => setError(errorMessage(failure))).finally(() => setBusy(false));
  };
  return <>
    <div className="setw-section"><span className="setw-section-title">On this Mac</span></div>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <PartRows parts={parts} busy={busy} onRemove={remove} />
  </>;
}
