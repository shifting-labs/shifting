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
import { Laptop } from 'lucide-react';
import { useState } from 'react';
import { CloudMark } from '../CloudMark';
import { errorMessage } from '../errorMessage';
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
  if (here === null) return null;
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
