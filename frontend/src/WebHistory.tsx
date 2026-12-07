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
import { Search } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { PageIcon, SpaceTile } from './BrowserRail';
import { ItemRow } from './cards/Card';
import { ConfirmDialog } from './ConfirmDialog';
import WebChoices from './WebChoices';
import type { BrowserSpace, RecentWebPage } from './types';

type Range = 'hour' | 'today' | 'week' | 'all';
const EVERY_SPACE = 'every';

/** The start of a time range History can clear; null is all time. */
export function rangeStart(range: Range, now = new Date()): string | null {
  if (range === 'all') return null;
  if (range === 'today') return new Date(now.getFullYear(), now.getMonth(), now.getDate()).toISOString();
  return new Date(now.getTime() - (range === 'hour' ? 3_600_000 : 7 * 86_400_000)).toISOString();
}

/** Today, Yesterday, or the weekday and date on this Mac's calendar. */
export function dayLabel(at: string, now = new Date()): string {
  const day = new Date(at);
  const days = Math.round((new Date(now.toDateString()).getTime() - new Date(day.toDateString()).getTime()) / 86_400_000);
  if (days === 0) return 'Today';
  if (days === 1) return 'Yesterday';
  return day.toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' });
}

function ClearHistory({ spaces, onDone, onCancel }: { spaces: BrowserSpace[]; onDone: () => void; onCancel: () => void }) {
  const [range, setRange] = useState<Range>('today');
  const [space, setSpace] = useState(EVERY_SPACE);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const clear = () => {
    setBusy(true);
    void window.bridge.clearRecentWebPages({ since: rangeStart(range), spaceId: space === EVERY_SPACE ? null : space })
      .then(onDone, cause => { setError(cause instanceof Error ? cause.message : 'Unable to clear history.'); setBusy(false); });
  };
  return <ConfirmDialog title="Clear history" confirmLabel="Clear history" destructive busy={busy} onConfirm={clear} onCancel={onCancel}>
    <div className="web-history__clear">
      <WebChoices<Range> label="From" value={range} onChange={setRange} options={[
        { value: 'hour', label: 'Last hour' }, { value: 'today', label: 'Today' }, { value: 'week', label: '7 days' }, { value: 'all', label: 'All time' },
      ]} />
      {spaces.length > 1 && <WebChoices label="In" value={space} onChange={setSpace} options={[
        { value: EVERY_SPACE, label: 'Every space' },
        ...spaces.map(option => ({ value: option.id, label: <><SpaceTile space={option} spaces={spaces} />{option.name}</> })),
      ]} />}
      <p>The pages you visited leave History and the New page. You stay signed in.</p>
      {error !== null && <p className="web-history__error" role="alert">{error}</p>}
    </div>
  </ConfirmDialog>;
}

/** Shifting's History page: the last 30 days of pages, searchable, by day. */
export default function WebHistory({ spaces, run }: { spaces: BrowserSpace[]; run: (action: Promise<void>) => void }) {
  const [pages, setPages] = useState<RecentWebPage[] | null>(null);
  const [query, setQuery] = useState('');
  const [space, setSpace] = useState(EVERY_SPACE);
  const [clearing, setClearing] = useState(false);
  const load = useCallback(() => {
    let current = true;
    window.bridge.getRecentWebPages().catch((): RecentWebPage[] => []).then(next => { if (current) setPages(next); });
    return () => { current = false; };
  }, []);
  useEffect(load, [load]);

  const words = query.trim().toLowerCase();
  const shown = (pages ?? []).filter(page => (space === EVERY_SPACE || page.spaceId === space)
    && (!words || `${page.title} ${page.url}`.toLowerCase().includes(words)));
  const days: { label: string; pages: RecentWebPage[] }[] = [];
  for (const page of shown) {
    const label = dayLabel(page.visitedAt);
    if (days.at(-1)?.label === label) days.at(-1)?.pages.push(page);
    else days.push({ label, pages: [page] });
  }
  return (
    <div className="web-recent web-history">
      <section className="web-recent__content" aria-labelledby="web-history-title">
        <div className="web-recent__head">
          <h1 id="web-history-title">History</h1>
          <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" disabled={!pages?.length}
            onClick={() => setClearing(true)}>Clear history…</Button>
        </div>
        <div className="web-history__tools">
          <label className="web-history__search">
            <Search size={14} aria-hidden="true" />
            <input type="search" className="sh-input" placeholder="Search history" aria-label="Search history" value={query} autoFocus
              onChange={event => setQuery(event.target.value)} />
          </label>
          {spaces.length > 1 && <WebChoices label="Show" value={space} onChange={setSpace} options={[
            { value: EVERY_SPACE, label: 'All' },
            ...spaces.map(option => ({ value: option.id, label: <><SpaceTile space={option} spaces={spaces} />{option.name}</> })),
          ]} />}
        </div>
        <p className="web-history__note">Kept for 30 days on this Mac. Sign-in pages and addresses with one-time codes are never kept.</p>
        {pages !== null && shown.length === 0 && <p className="web-history__empty">{pages.length === 0 ? 'No pages yet.' : 'No pages match.'}</p>}
        {days.map(day => <section key={day.label} className="web-history__day" aria-label={day.label}>
          <h2>{day.label}</h2>
          <div className="item-list" role="list">
            {day.pages.map(page => {
              const host = new URL(page.url).host.replace(/^www\./, '');
              const title = page.title || page.url;
              const pageSpace = spaces.length > 1 ? spaces.find(option => option.id === page.spaceId) : undefined;
              return <div role="listitem" key={`${page.spaceId} ${page.visitedAt} ${page.url}`}>
                <ItemRow label={`${title}, ${host}`} onOpen={() => run(window.bridge.openInAppBrowser(page.url, page.spaceId))} icon={<PageIcon tab={page} />}
                  title={title} meta={<span className="web-recent__host" title={page.url}>{host}</span>}
                  marks={pageSpace && <SpaceTile space={pageSpace} spaces={spaces} />}
                  age={<time className="card-age" dateTime={page.visitedAt}>{new Date(page.visitedAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</time>} />
              </div>;
            })}
          </div>
        </section>)}
      </section>
      {clearing && <ClearHistory spaces={spaces} onCancel={() => setClearing(false)} onDone={() => { setClearing(false); load(); }} />}
    </div>
  );
}
