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
import { forwardRef, useCallback, useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { getCached, getCachedFresh, setCached } from './dataCache';
import type { ContributionCalendarDto, ContributionDayDto, UserCommitDto } from './types';
import { usePopoverDismiss } from '@bytequay/ui/usePopoverDismiss';
import { countLevel, readStored, writeStored, type HeatmapDay } from './home/calendar';
import HeatmapGrid, { formatHeatmapDate } from './home/HeatmapGrid';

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

function contributions(count: number): string {
  return `contribution${count === 1 ? '' : 's'}`;
}

/**
 * GitHub's contribution calendar as a heatmap. Clicking a day unfolds the commits that produced it; onSelectDay hears every
 * clicked day, so Home's Done can open it even when no commit was made. onTotal hears the year's total for the deck's edge.
 */
export default function YearInCodeHeatmap({ login, onSelectDay, onTotal }: {
  login: string;
  onSelectDay?: (date: string) => void;
  onTotal?: (total: number) => void;
}) {
  const [data, setData] = useState<ContributionCalendarDto | null>(
    () => getCached<ContributionCalendarDto>(cacheKey(login)) ?? readStored<ContributionCalendarDto>(cacheKey(login))?.value ?? null,
  );
  const [loadError, setLoadError] = useState(false);
  const [refreshCount, setRefreshCount] = useState(0);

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

  useEffect(() => {
    let cancelled = false;
    setLoadError(false);
    const key = cacheKey(login);
    const stored = readStored<ContributionCalendarDto>(key);
    const storedFresh = stored && Date.now() - stored.storedAt <= CONTRIBUTION_CACHE_TTL_MS;
    if (refreshCount === 0 && (getCachedFresh<ContributionCalendarDto>(key, CONTRIBUTION_CACHE_TTL_MS) || storedFresh)) return;
    void window.bridge.getContributionCalendar(login)
      .then((c) => {
        if (cancelled) return;
        // GitHub can answer with no weeks, which would collapse the SVG's viewBox; nothing empty is ever cached or drawn.
        if (c.weeks.length === 0) {
          setLoadError(true);
          return;
        }
        setData(c);
        setCached(key, c);
        writeStored(key, c);
      })
      .catch(() => {
        if (!cancelled) setLoadError(true);
      });
    return () => { cancelled = true; };
  }, [login, refreshCount]);

  const total = data?.totalContributions;
  useEffect(() => {
    if (total !== undefined) onTotal?.(total);
  }, [total, onTotal]);

  const retry = () => setRefreshCount(count => count + 1);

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
  const totalLabel = `${data.totalContributions.toLocaleString()} ${contributions(data.totalContributions)} in the last year`;

  return (
    <>
      <HeatmapGrid
        weeks={weeks}
        tone="github"
        totalLabel={totalLabel}
        tip={day => <><strong className="home-heatmap__tip-count">{day.count}</strong> {contributions(day.count)}</>}
        cellTitle={day => `${day.count} ${contributions(day.count)} on ${day.date}`}
        suppressTip={selected !== null}
        status={loadError && (
          <div className="home-heatmap__status">
            <span>Contribution refresh failed. Showing the last successful graph.</span>
            <button type="button" className="home-heatmap__retry" onClick={retry}>Retry</button>
          </div>
        )}
        onCellClick={(day, e) => {
          onSelectDay?.(day.date);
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
 *  window. Each row opens the commit on github.com in ByteQuay's
 *  browser overlay. */
const CommitPopover = forwardRef<HTMLDivElement, {
  day: HeatmapDay;
  clientX: number;
  clientY: number;
  state: PopoverState;
  onClose: () => void;
}>(function CommitPopover({ day, clientX, clientY, state, onClose }, ref) {
  // Anchor below-and-right of the click, then clamp to the viewport
  // so a click near the right edge of the card doesn't render the
  // popover off-screen.
  const WIDTH = 360;
  const left = Math.max(8, Math.min(window.innerWidth - WIDTH - 8, clientX + 8));
  const top = Math.min(window.innerHeight - 80, clientY + 12);
  return (
    <div
      ref={ref}
      className="home-heatmap__popover"
      style={{ left, top, width: WIDTH }}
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
          ×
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
                <span className="home-heatmap__popover-sha">{c.sha.slice(0, 7)}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
});
