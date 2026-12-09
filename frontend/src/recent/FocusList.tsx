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
import { Fragment, useEffect, useRef, useState } from 'react';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { useAllRunningTasks } from '../agents/RunningTasks';
import { NavRow } from '../NavRow';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import type { RecentRowDto } from '../types';
import { DEFAULT_FOCUS_DAYS, dayLabel, focusRows, leftLabel, onOpened, openedRows, type FocusRow } from './focus';
import { isoDay, TYPE_ICON } from './model';

// ponytail: a light poll of local reads; a pushed "recent changed" event would replace it if one appears.
const REFRESH_MS = 60_000;
const DAY = 24 * 60 * 60_000;

type Read = { workspaceId: string | null; rows: RecentRowDto[]; moved: Map<string, number>; days: number };

/** The window's work, read day by day back to the window's start, with what others moved since you looked. */
export function useFocusRows(workspaceId: string | null, hide: (row: RecentRowDto) => boolean): { focus: FocusRow[]; retiring: FocusRow[]; now: number } {
  const tasks = useAllRunningTasks();
  // Rows remember whose they are, so another workspace's never show while its own are read.
  const [read, setRead] = useState<Read | null>(null);
  const [, setOpens] = useState(0);
  // An item others moved counts from when the list first saw it, so what you open after that still goes above it.
  const movedSeen = useRef(new Map<string, number>());
  useEffect(() => onOpened(() => setOpens(count => count + 1)), []);
  useEffect(() => {
    let live = true;
    const load = async () => {
      const days = await window.bridge.getAppPreferences().then(preferences => preferences.focusWindowDays, () => DEFAULT_FOCUS_DAYS);
      const to = isoDay(new Date());
      const from = isoDay(new Date(Date.now() - days * DAY));
      const rows: RecentRowDto[] = [];
      let cursor: string | undefined;
      // One day per read, so the window's days bound the reads.
      for (let page = 0; page <= days + 1; page++) {
        const result = await window.bridge.fetchRecent({ from, to, workspace: workspaceId ?? undefined, cursor });
        rows.push(...result.rows);
        if (result.endOfWindow || result.nextCursor === null) break;
        cursor = result.nextCursor;
      }
      const changes = await window.bridge.fetchRecentChanges().catch(() => []);
      const moved = new Set(changes.filter(change => change.moved).map(change => change.itemKey));
      const seen = movedSeen.current;
      for (const key of seen.keys()) if (!moved.has(key)) seen.delete(key);
      for (const key of moved) if (!seen.has(key)) seen.set(key, Date.now());
      if (live) setRead({ workspaceId, rows, days, moved: new Map(seen) });
    };
    // A failed read keeps the last rows; the Recent page reports read failures. Later refreshes wait while the window is hidden.
    const refresh = () => { if (document.visibilityState === 'visible') void load().catch(() => {}); };
    void load().catch(() => {});
    const timer = window.setInterval(refresh, REFRESH_MS);
    window.addEventListener('focus', refresh);
    window.addEventListener('hashchange', refresh);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      live = false;
      window.clearInterval(timer);
      window.removeEventListener('focus', refresh);
      window.removeEventListener('hashchange', refresh);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [workspaceId]);
  const now = Date.now();
  if (read === null || read.workspaceId !== workspaceId) return { focus: [], retiring: [], now };
  const opens = openedRows().filter(open => workspaceId === null || open.row.workspaceId === workspaceId);
  return { ...focusRows({ rows: read.rows, opens, tasks, moved: read.moved, days: read.days, now, hide }), now };
}

const time = (at: number) => new Date(at).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });

/** Focus, grouped by day, or Retiring, each row saying how long it has left. */
export function FocusSection({ label, items, now, retiring = false, onOpenRow }: {
  label: 'Focus' | 'Retiring';
  items: FocusRow[];
  now: number;
  retiring?: boolean;
  onOpenRow: (row: RecentRowDto) => void;
}) {
  const [expanded, setExpanded] = useState(true);
  if (items.length === 0) return null;
  const id = `work-${label.toLowerCase()}`;
  return (
    <section className={`app-sidebar__focus${retiring ? ' is-retiring' : ''}`} aria-label={label}>
      <button type="button" className="app-sidebar__pinned-heading" aria-label={`${label} items`} aria-expanded={expanded}
        aria-controls={id} onClick={() => setExpanded(value => !value)}>
        <span className="app-sidebar__label">{label}</span>
        {expanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
      </button>
      {expanded && <nav id={id} className="app-sidebar__nav" aria-label={`${label} navigation`}>
        {items.map((item, index) => {
          const { row } = item;
          const Icon = TYPE_ICON[row.type];
          const day = dayLabel(item.activeAt, now);
          return <Fragment key={row.itemKey}>
            {!retiring && (index === 0 || dayLabel(items[index - 1].activeAt, now) !== day) && <div className="app-sidebar__day">{day}</div>}
            <NavRow label={row.title} active={false} title={item.moved ? `${row.title}: moved since you looked` : `${row.reasonLabel}: ${row.title}`}
              meta={retiring ? leftLabel(item.leavesAt - now) : time(item.activeAt)}
              icon={row.type === 'PULL_REQUEST' ? <PullRequestStateIcon pullRequest={row.pullRequest} size={16} /> : <Icon size={16} aria-hidden="true" />}
              onClick={() => onOpenRow(row)} />
          </Fragment>;
        })}
      </nav>}
    </section>
  );
}
