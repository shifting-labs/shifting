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
import { X } from 'lucide-react';
import { forwardRef, useCallback, useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import type { ContributionDayDto, UserCommitDto } from './types';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { shortSha } from '@shifting/ui/displayText';
import { countLevel, useStoredRead, type HeatmapDay } from './home/calendar';
import HeatmapGrid, { contributions, formatHeatmapDate } from './home/HeatmapGrid';

const CONTRIBUTION_CACHE_TTL_MS = 8 * 60 * 60 * 1000;

/** GitHub's GraphQL palette hex → intensity level. GitHub buckets each
 *  day for us; we keep its bucketing but repaint with the warm ramp. */
const GITHUB_LEVEL: Record<string, number> = {
  '#ebedf0': 0,
  '#9be9a8': 1,
  '#40c463': 2,
  '#30a14e': 3,
  '#216e39': 4,
};

function levelFor(day: ContributionDayDto): number {
  // Unknown palette (theme change on GitHub's side): bucket by count.
  return GITHUB_LEVEL[day.color.toLowerCase()] ?? countLevel(day.contributionCount);
}

function cacheKey(login: string) {
  return `home:contribution-graph:${login}`;
}

/** GitHub's contribution calendar as a heatmap. Clicking a day unfolds the commits that produced it. */
export default function YearInCodeHeatmap({ login }: { login: string }) {
  const { data, failed: loadError, retry } = useStoredRead(cacheKey(login), CONTRIBUTION_CACHE_TTL_MS, () => window.bridge.getContributionCalendar(login)
    .then(calendar => {
      // GitHub can answer with no weeks, which would collapse the SVG's viewBox; nothing empty is ever cached or drawn.
      if (calendar.weeks.length === 0) throw new Error('GitHub sent an empty contribution calendar.');
      return calendar;
    }));

  // The commit list is cached per date for the session so re-opening a day doesn't re-hit GitHub's search-commits rate limit.
  const [selected, setSelected] = useState<{ day: HeatmapDay; clientX: number; clientY: number } | null>(null);
  const [commitsByDate, setCommitsByDate] = useState<Record<string, UserCommitDto[] | 'loading' | 'error'>>({});

  const closePopover = useCallback(() => setSelected(null), []);

  useEffect(() => {
    if (selected === null) return;
    const date = selected.day.date;
    const key = `${login}:${date}`;
    if (commitsByDate[key] !== undefined) return;
    setCommitsByDate(prev => ({ ...prev, [key]: 'loading' }));
    // Finish filling the session cache even if the popover closes or another day is selected.
    void window.bridge.getUserCommitsOnDate(login, date)
      .then((list) => {
        setCommitsByDate(prev => ({ ...prev, [key]: list }));
      })
      .catch(() => {
        setCommitsByDate(prev => ({ ...prev, [key]: 'error' }));
      });
  }, [selected, login, commitsByDate]);

  const popoverRef = usePopoverDismiss(closePopover, false, selected !== null);

  if (!data) {
    if (loadError) {
      return (
        <div className="home-heatmap home-heatmap--empty home-heatmap--error">
          <span>Contributions temporarily unavailable.</span>
          <button type="button" className="home-heatmap__retry" onClick={retry}>Retry</button>
        </div>
      );
    }
    return <div className="home-heatmap home-heatmap--loading" aria-hidden="true" />;
  }

  const weeks = data.weeks.map(week => week.days.map(day => ({ date: day.date, count: day.contributionCount, level: levelFor(day) })));

  return (
    <>
      <HeatmapGrid
        weeks={weeks}
        tone="github"
        total={data.totalContributions}
        suppressTip={selected !== null}
        status={loadError && (
          <div className="home-heatmap__status">
            <span>Contribution refresh failed. Showing the last successful graph.</span>
            <button type="button" className="home-heatmap__retry" onClick={retry}>Retry</button>
          </div>
        )}
        onCellClick={(day, e) => {
          // Empty days have nothing to unfold.
          if (day.count === 0) return;
          setSelected({ day, clientX: e.clientX, clientY: e.clientY });
        }}
      />
      {selected && createPortal(
        <CommitPopover
          ref={popoverRef}
          day={selected.day}
          clientX={selected.clientX}
          clientY={selected.clientY}
          state={commitsByDate[`${login}:${selected.day.date}`] ?? 'loading'}
          onClose={closePopover}
        />,
        document.body,
      )}
    </>
  );
}

type PopoverState = UserCommitDto[] | 'loading' | 'error';

/** Floating list of commits for one cube. Anchored by the click's
 *  viewport coords (position:fixed) and clamped to stay inside the
 *  window. Each row opens the commit on github.com in Shifting's
 *  browser overlay. */
const CommitPopover = forwardRef<HTMLDivElement, {
  day: HeatmapDay;
  clientX: number;
  clientY: number;
  state: PopoverState;
  onClose: () => void;
}>(function CommitPopover({ day, clientX, clientY, state, onClose }, ref) {
  // Keep the list on the side of the cell with more room so its actions stay reachable.
  const above = clientY > window.innerHeight / 2;
  const offset = (above ? window.innerHeight - clientY : clientY) + 8;
  return (
    <div
      ref={ref}
      className="home-heatmap__popover"
      style={{
        width: 'min(360px, 100vw - 16px)',
        left: `clamp(8px, ${clientX + 8}px, 100vw - 368px)`,
        [above ? 'bottom' : 'top']: offset,
        maxHeight: `min(320px, 100vh - ${offset + 8}px)`,
      }}
      role="dialog"
      aria-label={`Commits on ${formatHeatmapDate(day.date)}`}
    >
      <div className="home-heatmap__popover-head">
        <span className="home-heatmap__popover-title">
          {day.count} {contributions(day.count)}
        </span>
        <span className="home-heatmap__popover-date">{formatHeatmapDate(day.date)}</span>
        <button
          type="button"
          className="home-heatmap__popover-close"
          onClick={onClose}
          aria-label="Close"
        >
          <X size={16} aria-hidden="true" />
        </button>
      </div>
      {state === 'loading' && (
        <div className="home-heatmap__popover-empty">Loading commits…</div>
      )}
      {state === 'error' && (
        <div className="home-heatmap__popover-empty">
          Couldn't load commits — search-commits may be rate-limited.
        </div>
      )}
      {Array.isArray(state) && state.length === 0 && (
        <div className="home-heatmap__popover-empty">
          No commits visible to your PAT on this day.
          {/* The contribution graph counts more than commits — PRs,
              issues, code reviews — so a cube can be green even when
              /search/commits returns nothing for the same day. */}
        </div>
      )}
      {Array.isArray(state) && state.length > 0 && (
        <ul className="home-heatmap__popover-list">
          {state.map((c) => (
            <li key={c.sha}>
              <button
                type="button"
                className="home-heatmap__popover-row"
                onClick={() => { void window.bridge.openInAppBrowser(c.htmlUrl); }}
                title={`${c.repoFullName} · ${c.sha}`}
              >
                <span className="home-heatmap__popover-repo">{c.repoFullName}</span>
                <span className="home-heatmap__popover-msg">{c.shortMessage}</span>
                <span className="home-heatmap__popover-sha">{shortSha(c.sha)}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
});
