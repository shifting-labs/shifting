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
import { useState } from 'react';
import { SpaceTile } from './BrowserTiles';
import { ConfirmDialog } from './ConfirmDialog';
import WebChoices from './WebChoices';
import type { BrowserSpace } from './types';

export type Range = 'hour' | 'today' | 'week' | 'all';
const EVERY_SPACE = 'every';

/** The start of a time range to clear; null is all time. */
export function rangeStart(range: Range, now = new Date()): string | null {
  if (range === 'all') return null;
  if (range === 'today') return new Date(now.getFullYear(), now.getMonth(), now.getDate()).toISOString();
  return new Date(now.getTime() - (range === 'hour' ? 3_600_000 : 7 * 86_400_000)).toISOString();
}

/** Clears history, site data and sign-ins, or cached files, from History or Settings. */
export default function ClearBrowsingData({ spaces, onDone, onCancel }: { spaces: BrowserSpace[]; onDone: () => void; onCancel: () => void }) {
  const [range, setRange] = useState<Range>('today');
  const [space, setSpace] = useState(EVERY_SPACE);
  const [what, setWhat] = useState({ history: true, siteData: false, cache: false });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const clear = () => {
    setBusy(true);
    void window.bridge.clearBrowsingData({ since: rangeStart(range), spaceId: space === EVERY_SPACE ? null : space, ...what })
      .then(onDone, cause => { setError(cause instanceof Error ? cause.message : 'Unable to clear browsing data.'); setBusy(false); });
  };
  const box = (key: keyof typeof what, label: string, sub: string) => <label className="clear-data__check">
    <input type="checkbox" checked={what[key]} onChange={event => setWhat({ ...what, [key]: event.target.checked })} />
    <span><span>{label}</span><span className="clear-data__sub">{sub}</span></span>
  </label>;
  return <ConfirmDialog title="Clear browsing data" confirmLabel="Clear data" destructive busy={busy} onConfirm={clear} onCancel={onCancel}
    confirmDisabled={!what.history && !what.siteData && !what.cache}>
    <div className="clear-data">
      <WebChoices<Range> label="From" value={range} onChange={setRange} options={[
        { value: 'hour', label: 'Last hour' }, { value: 'today', label: 'Today' }, { value: 'week', label: '7 days' }, { value: 'all', label: 'All time' },
      ]} />
      {spaces.length > 1 && <WebChoices label="In" value={space} onChange={setSpace} options={[
        { value: EVERY_SPACE, label: 'Every space' },
        ...spaces.map(option => ({ value: option.id, label: <><SpaceTile space={option} spaces={spaces} />{option.name}</> })),
      ]} />}
      {box('history', 'History', 'The pages you visited, in History and on the New page.')}
      {box('siteData', 'Site data and sign-ins', 'Signs you out of most sites.')}
      {box('cache', 'Cached images and files', 'Pages load them again.')}
      {(what.siteData || what.cache) && range !== 'all' && <p className="clear-data__note">Site data and cached files clear for all time.</p>}
      <p className="clear-data__note">Saved passwords and passkeys stay.</p>
      {error !== null && <p className="clear-data__error" role="alert">{error}</p>}
    </div>
  </ConfirmDialog>;
}
