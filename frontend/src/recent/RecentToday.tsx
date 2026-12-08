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
import { useEffect, useState } from 'react';
import { ChevronDown, ChevronRight, History } from 'lucide-react';
import { NavRow } from '../NavRow';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import type { RecentRowDto } from '../types';
import { isoDay, TYPE_ICON } from './model';

const SHOWN = 5;
// ponytail: a light poll of a local read; a pushed "recent changed" event would replace it if one appears.
const REFRESH_MS = 60_000;

/** The newest row per item, most recent first, at most `limit`. */
export function latestItems(rows: RecentRowDto[], limit = SHOWN): RecentRowDto[] {
  const seen = new Set<string>();
  const latest: RecentRowDto[] = [];
  for (const row of [...rows].sort((a, b) => b.touchedAt.localeCompare(a.touchedAt))) {
    if (seen.has(row.itemKey)) continue;
    seen.add(row.itemKey);
    latest.push(row);
  }
  return latest.slice(0, limit);
}

/** What you touched since midnight, in this workspace when one is open; the Recent page holds the rest. */
export default function RecentToday({ workspaceId, onOpenRow, onAll }: {
  workspaceId: string | null;
  onOpenRow: (row: RecentRowDto) => void;
  onAll: () => void;
}) {
  // Rows remember whose they are, so another workspace's never show while its own are read.
  const [read, setRead] = useState<{ workspaceId: string | null; rows: RecentRowDto[] } | null>(null);
  const [expanded, setExpanded] = useState(true);
  useEffect(() => {
    let live = true;
    const load = () => {
      const today = isoDay(new Date());
      // A failed read, even a synchronous one, keeps the last rows; the Recent page reports read failures.
      void Promise.resolve().then(() => window.bridge.fetchRecent({ from: today, to: today, workspace: workspaceId ?? undefined }))
        .then(page => { if (live) setRead({ workspaceId, rows: latestItems(page.rows) }); })
        .catch(() => {});
    };
    // A new scope always reads; later refreshes wait while the window is hidden.
    const refresh = () => { if (document.visibilityState === 'visible') load(); };
    load();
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
  const rows = read?.workspaceId === workspaceId ? read.rows : null;
  if (rows === null || rows.length === 0) return null;
  return (
    <section className="app-sidebar__recent" aria-label="Recent today">
      <button type="button" className="app-sidebar__pinned-heading" aria-label="Recent today" aria-expanded={expanded}
        aria-controls="recent-today" onClick={() => setExpanded(value => !value)}>
        <History size={14} aria-hidden="true" />
        <span className="app-sidebar__label">Recent</span>
        {expanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
      </button>
      {expanded && <nav id="recent-today" className="app-sidebar__nav" aria-label="Recent today navigation">
        {rows.map(row => {
          const Icon = TYPE_ICON[row.type];
          return <NavRow key={row.id} label={row.title} active={false} title={`${row.reasonLabel}: ${row.title}`}
            meta={new Date(row.touchedAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}
            icon={row.type === 'PULL_REQUEST' ? <PullRequestStateIcon pullRequest={row.pullRequest} size={16} /> : <Icon size={16} aria-hidden="true" />}
            onClick={() => onOpenRow(row)} />;
        })}
        <NavRow label="All recent" active={false} icon={<ChevronRight size={16} aria-hidden="true" />} title="All recent (⌥⌘4)" onClick={onAll} />
      </nav>}
    </section>
  );
}
