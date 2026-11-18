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
import { clock } from '@bytequay/ui/displayText';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Activity, ArrowUpRight, Calendar as CalendarIcon, Check, ChevronDown, ChevronLeft, ChevronRight, CircleCheck, Copy, Layers, Search } from 'lucide-react';
import Avatar from '../Avatar';
import { getCached } from '../dataCache';
import { ATTENTION_SEED } from '../home/attention';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import type {
  RecentChangeDto,
  RecentItemType,
  RecentReason,
  RecentRowDto,
  UserProfileDto,
  WorkspaceDto,
} from '../types';
import { DoneBar, DoneList, useDone } from './DoneView';
import {
  calendarCells,
  dayParts,
  isoDay,
  mayLoad,
  parseDay,
  RANGE_OPTIONS,
  rangeWindow,
  roleTone,
  rowMarkdown,
  shiftDay,
  splitRepo,
  streamErrorMessage,
  TYPE_ICON,
  type RangeKey,
} from './model';
import '../css/recent.css';

type View = 'activity' | 'done';

const VIEW_KEY = 'bytequay.recent.view';

/** What the user did, as the word a row leads with. */
const VERBS: Record<RecentReason, string> = {
  READ: 'Read', EDITED: 'Edited', PROMPTED: 'Prompted', PUSHED: 'Pushed to', COMMENTED: 'Commented on',
  CHANGES_REQUESTED: 'Requested changes on', APPROVED: 'Approved', MERGED: 'Merged',
};

const KIND_OPTIONS: Array<{ type: RecentItemType | null; label: string }> = [
  { type: null, label: 'All' }, { type: 'PULL_REQUEST', label: 'PRs' }, { type: 'ISSUE', label: 'Issues' }, { type: 'JIRA', label: 'Tickets' },
];

function storedView(): View {
  try { return window.localStorage.getItem(VIEW_KEY) === 'done' ? 'done' : 'activity'; }
  catch { return 'activity'; }
}

type LoadedDay = { day: string; rows: RecentRowDto[] };

const ACTION_OPTIONS: Array<{ value: RecentReason | ''; label: string }> = [
  { value: '', label: 'Any action' },
  { value: 'READ', label: 'Read' },
  { value: 'COMMENTED', label: 'Commented' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'CHANGES_REQUESTED', label: 'Changes requested' },
  { value: 'MERGED', label: 'Merged' },
  { value: 'PUSHED', label: 'Pushed' },
  { value: 'EDITED', label: 'Edited' },
  { value: 'PROMPTED', label: 'You prompted' },
];

const MONTH_NAMES = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December',
];

export default function RecentPage({ active = true, onOpenRow }: {
  active?: boolean;
  onOpenRow: (row: RecentRowDto) => void;
}) {
  const today = isoDay(new Date());
  const [range, setRange] = useState<RangeKey>('last7');
  const [type, setType] = useState<RecentItemType | null>(null);
  const [action, setAction] = useState<RecentReason | ''>('');
  const [workspace, setWorkspace] = useState<string>('');
  const [changedOnly, setChangedOnly] = useState(false);
  const [narrow, setNarrow] = useState('');
  const [query, setQuery] = useState('');
  const [days, setDays] = useState<LoadedDay[]>([]);
  const [activeDays, setActiveDays] = useState<string[]>([]);
  const [retentionDays, setRetentionDays] = useState(14);
  const [cursor, setCursor] = useState<string | null>(null);
  const [ended, setEnded] = useState(false);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState<{
    message: string; from: string | null; reset: boolean; quiet: boolean;
  } | null>(null);
  const [expanded, setExpanded] = useState<string | null>(null);
  const [changes, setChanges] = useState<Record<string, RecentChangeDto>>({});
  const [workspaces, setWorkspaces] = useState<WorkspaceDto[]>([]);
  const [menu, setMenu] = useState<'range' | 'calendar' | 'workspace' | 'action' | null>(null);
  const [calendarMonth, setCalendarMonth] = useState(today);
  const [scrollTo, setScrollTo] = useState<string | null>(null);
  const [view, setView] = useState<View>(storedView);
  // The signed-in account Home last read, so your own rows show your face beside "you"; read on each render, since Recent mounts first.
  const me = getCached<UserProfileDto>(ATTENTION_SEED.profile) ?? null;
  const done = useDone(active && view === 'done', query, workspace);

  const streamRef = useRef<HTMLDivElement>(null);
  const request = useRef(0);
  const inFlight = useRef(false);
  const loaded = useRef(false);
  const oldestDay = useRef<string | null>(null);

  const window_ = useMemo(() => rangeWindow(range, today), [range, today]);
  useEffect(() => {
    const timer = window.setTimeout(() => setQuery(narrow.trim()), 250);
    return () => window.clearTimeout(timer);
  }, [narrow]);

  useEffect(() => {
    if (!active) return;
    let cancelled = false;
    void window.bridge.listWorkspaces().then(list => {
      if (!cancelled) setWorkspaces(list);
    }).catch(() => {});
    return () => { cancelled = true; };
  }, [active]);

  useEffect(() => {
    if (!active) return;
    let cancelled = false;
    window.bridge.fetchRecentChanges()
      .then(list => {
        if (!cancelled) setChanges(Object.fromEntries(list.map(change => [change.itemKey, change])));
      })
      .catch(() => {});
    return () => { cancelled = true; };
  }, [active]);

  const load = useCallback(async (from: string | null, reset: boolean, quiet = false) => {
    // Only paging is allowed to be dropped when a request is already out —
    // stacking scroll loads would page past the day the user is reading. A
    // filter change must always re-run, or a second filter toggled while the
    // first is still in flight leaves its control selected and the stream stale.
    if (!mayLoad(reset, inFlight.current)) return;
    const current = ++request.current;
    inFlight.current = true;
    setLoading(true);
    setRefreshing(quiet);
    setError(null);
    try {
      const fetchDay = (cursor: string | null) => window.bridge.fetchRecent({
        from: window_.from,
        to: window_.to,
        types: type ? [type] : undefined,
        action: action || undefined,
        workspace: workspace || undefined,
        changedSinceRead: changedOnly || undefined,
        text: query || undefined,
        cursor: cursor ?? undefined,
      });
      const page = await fetchDay(from);
      if (request.current !== current) return;
      // Revalidate the loaded span together so returning never discards older
      // pages, and changed filters cannot leave stale rows in those pages.
      const pages = [page];
      const oldest = oldestDay.current;
      if (quiet && oldest !== null) {
        pages.push(...await Promise.all(page.activeDays
          .filter(day => day !== page.day && day >= oldest)
          .map(fetchDay)));
      }
      if (request.current !== current) return;
      setError(null);
      setActiveDays(page.activeDays);
      setRetentionDays(page.retentionDays);
      const last = pages[pages.length - 1];
      setCursor(last.nextCursor);
      setEnded(last.endOfWindow);
      const nextDays = pages.flatMap(result => result.day ? [{ day: result.day, rows: result.rows }] : []);
      setDays(previous => (reset ? nextDays : [...previous, ...nextDays]));
      oldestDay.current = last.day;
      loaded.current = true;
    }
    catch (failure) {
      if (request.current === current) setError({ message: streamErrorMessage(failure), from, reset, quiet });
    }
    finally {
      // Only the newest request clears the flag; an older one finishing late
      // must not hand the paging guard away while its successor is still out.
      if (request.current === current) {
        inFlight.current = false;
        setLoading(false);
        setRefreshing(false);
      }
    }
  }, [action, changedOnly, query, type, window_.from, window_.to, workspace]);

  const loadedFilter = useRef(load);
  useEffect(() => {
    if (!active) return;
    const filterChanged = loadedFilter.current !== load;
    if (!filterChanged && inFlight.current) return;
    loadedFilter.current = load;
    if (filterChanged) {
      setDays([]);
      setCursor(null);
      setEnded(false);
      loaded.current = false;
      oldestDay.current = null;
    }
    void load(null, true, loaded.current);
  }, [active, load]);

  useEffect(() => {
    const clear = () => {
      request.current++;
      inFlight.current = false;
      loaded.current = false;
      oldestDay.current = null;
      setDays([]);
      setChanges({});
      setCursor(null);
      setEnded(false);
      setError(null);
      setLoading(true);
      setRefreshing(false);
      if (active) void load(null, true);
    };
    window.addEventListener('bytequay:recent-cleared', clear);
    return () => window.removeEventListener('bytequay:recent-cleared', clear);
  }, [active, load]);

  // Page a day at a time as the bottom comes into view, and end-cap rather
  // than spin once the window is spent.
  useEffect(() => {
    const node = streamRef.current;
    if (!active || view !== 'activity' || !node || ended || loading || error) return;
    const onScroll = () => {
      if (node.scrollTop + node.clientHeight >= node.scrollHeight - 120 && cursor) {
        void load(cursor, false);
      }
    };
    node.addEventListener('scroll', onScroll);
    onScroll();
    return () => node.removeEventListener('scroll', onScroll);
  }, [active, view, cursor, ended, error, load, loading]);

  // Jumping to a date scrolls the stream to it; the days either side stay reachable.
  useEffect(() => {
    if (!active || !scrollTo || loading || error || inFlight.current) return;
    const target = document.getElementById(`rc-day-${scrollTo}`);
    if (target) {
      target.scrollIntoView({ behavior: 'smooth', block: 'start' });
      setScrollTo(null);
      return;
    }
    if (ended || !cursor) {
      // The day fell outside what the current filters keep; stop hunting for it.
      setScrollTo(null);
      return;
    }
    void load(cursor, false);
  }, [active, cursor, days, ended, error, load, loading, scrollTo]);

  // Picking the type that is already showing goes back to All, so the filters
  // never dead-end on a selection you cannot leave.
  const pickType = (next: RecentItemType) =>
    setType(current => (current === next ? null : next));

  const pickView = (next: View) => {
    setMenu(null);
    setView(next);
    try { window.localStorage.setItem(VIEW_KEY, next); } catch { /* the view still switches for this visit */ }
  };

  const pickDay = (day: string) => {
    pickView('activity');
    setRange('last14');
    setScrollTo(day);
  };

  const windowStart = shiftDay(today, -(retentionDays - 1));
  const menuButton = (id: 'range' | 'workspace', icon: ReactNode, label: string, extra?: string) => (
    <button type="button" className={`rc-tool${extra ? ` ${extra}` : ''}`} aria-haspopup="menu" aria-expanded={id === 'range' ? menu === 'range' || menu === 'calendar' : menu === id}
      onClick={() => setMenu(menu === null ? id : null)}>
      {icon}{label}<ChevronDown size={13} className="rc-tool__chevron" aria-hidden="true" />
    </button>
  );

  return (
    <div className="rc-page" style={active ? undefined : { display: 'none' }} onClick={() => setMenu(null)}>
      <header className="rc-head" onClick={event => event.stopPropagation()}>
        <div className="rc-head__row">
          <h1>Recent</h1>
          <span className="rc-head__spacer" />
          <div className="rc-head__tools">
            <span className="rc-menu-anchor">
              {menuButton('range', <CalendarIcon size={13} className="rc-tool__icon" aria-hidden="true" />,
                RANGE_OPTIONS.find(option => option.key === range)?.label ?? 'Last 7 days', 'rc-range')}
              {menu === 'range' && (
                <div className="rc-menu" role="menu">
                  {RANGE_OPTIONS.map(option => (
                    <button key={option.key} type="button" role="menuitemradio" aria-checked={range === option.key}
                      onClick={() => { setRange(option.key); setMenu(null); }}>
                      <span className="rc-menu__check">{range === option.key && <Check size={13} aria-hidden="true" />}</span>
                      {option.label}
                    </button>
                  ))}
                  <div className="rc-menu__rule" />
                  <button type="button" role="menuitem" onClick={() => { setCalendarMonth(today); setMenu('calendar'); }}>
                    <span className="rc-menu__check" />Jump to a date…
                  </button>
                </div>
              )}
              {menu === 'calendar' && (
                <Calendar
                  month={calendarMonth}
                  today={today}
                  windowStart={windowStart}
                  activeDays={activeDays}
                  onMonth={setCalendarMonth}
                  onPick={pickDay}
                />
              )}
            </span>
            <span className="rc-menu-anchor">
              {menuButton('workspace', <Layers size={13} className="rc-tool__icon" aria-hidden="true" />,
                workspaces.find(item => item.id === workspace)?.name ?? 'All workspaces')}
              {menu === 'workspace' && (
                <div className="rc-menu" role="menu">
                  <button type="button" role="menuitemradio" aria-checked={workspace === ''}
                    onClick={() => { setWorkspace(''); setMenu(null); }}>
                    <span className="rc-menu__check">{workspace === '' && <Check size={13} aria-hidden="true" />}</span>All workspaces
                  </button>
                  {workspaces.map(item => (
                    <button key={item.id} type="button" role="menuitemradio" aria-checked={workspace === item.id}
                      onClick={() => { setWorkspace(item.id); setMenu(null); }}>
                      <span className="rc-menu__check">{workspace === item.id && <Check size={13} aria-hidden="true" />}</span>{item.name}
                    </button>
                  ))}
                </div>
              )}
            </span>
            <label className="rc-search">
              <Search size={13} aria-hidden="true" />
              <input type="search" placeholder="Search" aria-label="Search recent" value={narrow} onChange={event => setNarrow(event.target.value)} />
            </label>
          </div>
        </div>
        <div className="rc-filters">
          <span className="rc-seg is-view" role="tablist" aria-label="Recent view">
            <button type="button" role="tab" aria-selected={view === 'activity'} className="rc-seg__item" onClick={() => pickView('activity')}>
              <Activity size={13} aria-hidden="true" />Activity
            </button>
            <button type="button" role="tab" aria-selected={view === 'done'} className="rc-seg__item" onClick={() => pickView('done')}>
              <CircleCheck size={13} aria-hidden="true" />Done
            </button>
          </span>
          {view === 'done' ? <DoneBar done={done} /> : <>
            <span className="rc-seg" role="tablist" aria-label="Kind">
              {KIND_OPTIONS.map(option => (
                <button key={option.label} type="button" role="tab" aria-selected={type === option.type} className="rc-seg__item"
                  onClick={() => (option.type === null ? setType(null) : pickType(option.type))}>{option.label}</button>
              ))}
            </span>
            <span className="rc-menu-anchor">
              <button type="button" className="rc-chip" aria-pressed={action !== ''} aria-haspopup="menu" aria-expanded={menu === 'action'}
                onClick={() => setMenu(menu === null ? 'action' : null)}>
                {ACTION_OPTIONS.find(option => option.value === action)?.label ?? 'Any action'}<ChevronDown size={12} className="rc-tool__chevron" aria-hidden="true" />
              </button>
              {menu === 'action' && (
                <div className="rc-menu is-left" role="menu">
                  {ACTION_OPTIONS.map(option => (
                    <button key={option.value || 'any'} type="button" role="menuitemradio" aria-checked={action === option.value}
                      onClick={() => { setAction(option.value); setMenu(null); }}>
                      <span className="rc-menu__check">{action === option.value && <Check size={13} aria-hidden="true" />}</span>
                      {option.label}
                    </button>
                  ))}
                </div>
              )}
            </span>
            <button type="button" role="switch" className="rc-chip is-check" aria-checked={changedOnly} title="Only items with something new since you last opened them"
              onClick={() => setChangedOnly(value => !value)}>
              <span className="rc-check" aria-hidden="true">{changedOnly && <Check size={10} />}</span>Changed since I looked
            </button>
          </>}
        </div>
      </header>

      <div className="rc-stream" ref={streamRef} hidden={view !== 'activity'}>
        {error && <div className="rc-empty" role="alert">
          {error.message}{' '}
          <button type="button" className="bq-button"
            onClick={() => { void load(error.from, error.reset, error.quiet); }}>Retry</button>
        </div>}
        {days.map(group => {
          const { label, date } = dayParts(group.day, today);
          return (
            <section key={group.day} id={`rc-day-${group.day}`} className="rc-day" aria-label={label}>
              <div className="rc-day__head"><span className="rc-day__label">{label}</span><span className="rc-day__date">{date}</span><span className="rc-day__count">{group.rows.length}</span></div>
              <div className="rc-day__list" role="list">
                {group.rows.map(row => (
                  <Row
                    key={row.id}
                    row={row}
                    change={changes[row.itemKey]}
                    me={me}
                    open={expanded === row.id}
                    onToggle={() => setExpanded(current => (current === row.id ? null : row.id))}
                    onOpen={() => onOpenRow(row)}
                  />
                ))}
              </div>
            </section>
          );
        })}
        {(!loading || refreshing) && !error && days.length === 0 && (
          <div className="rc-empty">{type !== null || action !== '' || changedOnly || query !== '' || workspace !== '' ? 'Nothing matches these filters.' : 'Nothing recorded in this window yet.'}</div>
        )}
        {loading && !refreshing && (
          <div className="rc-foot" role="status"><span className="rc-spin" aria-hidden="true" />
            {days.length === 0 ? 'Loading recent…' : 'Loading earlier days…'}
          </div>
        )}
        {ended && days.length > 0 && (
          <div className="rc-foot is-end">Nothing older — {retentionDays} days is everything kept.</div>
        )}
      </div>
      {view === 'done' && <div className="rc-stream"><DoneList done={done} /></div>}
    </div>
  );
}

export function Row({ row, change, me = null, open, onToggle, onOpen }: {
  row: RecentRowDto;
  change: RecentChangeDto | undefined;
  me?: UserProfileDto | null;
  open: boolean;
  onToggle: () => void;
  onOpen: () => void;
}) {
  const [copied, setCopied] = useState<string | null>(null);
  const copy = (label: string, value: string) => {
    void navigator.clipboard.writeText(value);
    setCopied(label);
    window.setTimeout(() => setCopied(null), 1200);
  };
  const repo = splitRepo(row.repo);
  const Icon = TYPE_ICON[row.type];
  // subtitle carries the author only for the two types that have one; on a ticket it is the key and site, on a task its lane (shown when
  // the task names no repository) and on a commit its sha.
  const author = row.type === 'PULL_REQUEST' || row.type === 'ISSUE' ? row.subtitle : null;
  const [ticket, site] = row.type === 'JIRA' ? (row.subtitle ?? '').split(' · ') : [];
  const key = row.number !== null ? `${repo?.name ?? ''}#${row.number}` : ticket || null;
  const where = row.type === 'JIRA' ? site || null : row.type === 'TASK' ? row.repo ?? row.subtitle : row.repo;
  const meta = [where, change?.summary].filter(Boolean).join(' · ');
  const person = row.mine ? { login: me?.login ?? null, avatarUrl: me?.avatarUrl ?? null, name: 'you' }
    : author === null ? null : { login: author, avatarUrl: null, name: author };
  // There is only something to expand into when the user wrote something here.
  const activate = row.snippet ? onToggle : onOpen;

  return (
    <>
      <div className={`rc-row${open ? ' is-open' : ''}`} role="button" tabIndex={0} title={`${row.reasonLabel}: ${row.title}`}
        aria-expanded={row.snippet ? open : undefined}
        onClick={activate}
        onKeyDown={event => {
          if (event.target === event.currentTarget && (event.key === 'Enter' || event.key === ' ')) {
            event.preventDefault();
            activate();
          }
        }}>
        <span className={`rc-row__icon is-${roleTone(row)}`}>
          {row.type === 'PULL_REQUEST'
            ? <PullRequestStateIcon pullRequest={row.pullRequest} size={16} className="rc-glyph" />
            : <Icon className="rc-glyph" size={16} aria-hidden="true" />}
        </span>
        <span className="rc-row__main">
          <span className="rc-row__title">
            <span className="rc-row__verb">{VERBS[row.reason]}</span>
            <span className="rc-row__text">{row.title}</span>
            {/* Outside the truncating span, so the key survives the ellipsis. */}
            {key !== null && <span className="rc-row__key">{key}</span>}
            {change?.moved === true && <span className="rc-row__changed" title="Changed since you looked" aria-label="Changed since you looked" />}
          </span>
          {(person !== null || meta !== '') && (
            <span className="rc-row__meta">
              {person !== null && <>
                {person.login !== null && <Avatar login={person.login} avatarUrl={person.avatarUrl} size={18} />}
                <span className="rc-row__who">{person.name}</span>
              </>}
              {person !== null && meta !== '' && <span className="rc-row__sep">·</span>}
              {meta !== '' && <span className="rc-row__where">{meta}</span>}
            </span>
          )}
        </span>
        <span className="rc-row__tail">
          <span className="rc-row__actions">
            <button type="button" className="rc-mini" onClick={event => {
              event.stopPropagation();
              copy('link', row.htmlUrl ?? '');
            }}><Copy size={12} aria-hidden="true" />{copied === 'link' ? 'Copied' : 'Link'}</button>
            <button type="button" className="rc-mini" onClick={event => {
              event.stopPropagation();
              copy('markdown', rowMarkdown(row));
            }}><Copy size={12} aria-hidden="true" />{copied === 'markdown' ? 'Copied' : 'Markdown'}</button>
            {row.htmlUrl && (
              <button type="button" className="rc-mini" aria-label="Open in browser" onClick={event => {
                event.stopPropagation();
                void window.bridge.openInAppBrowser(row.htmlUrl ?? '');
              }}><ArrowUpRight size={12} aria-hidden="true" /></button>
            )}
          </span>
          <span className="rc-row__time">{clock(row.touchedAt)}</span>
        </span>
      </div>
      {open && row.snippet && (
        <div className="rc-wrote">
          <div className="rc-wrote__head">WHAT YOU WROTE · {clock(row.touchedAt)}</div>
          <div className="rc-wrote__body">“{row.snippet}”</div>
          <div className="rc-wrote__actions">
            <button type="button" className="rc-mini"
              onClick={() => copy('text', row.snippet ?? '')}>
              <Copy size={12} aria-hidden="true" />{copied === 'text' ? 'Copied' : 'Copy this text'}
            </button>
            <button type="button" className="rc-mini is-plain" onClick={onOpen}>Open the thread</button>
          </div>
        </div>
      )}
    </>
  );
}

/**
 * Days outside the kept window are greyed and unpickable, so retention
 * explains itself without a sentence.
 */
function Calendar({ month, today, windowStart, activeDays, onMonth, onPick }: {
  month: string;
  today: string;
  windowStart: string;
  activeDays: string[];
  onMonth: (month: string) => void;
  onPick: (day: string) => void;
}) {
  const cells = calendarCells(month, activeDays, windowStart, today);
  const date = parseDay(month);
  return (
    <div className="rc-menu rc-cal" role="dialog" aria-label="Jump to a date">
      <div className="rc-cal__title">
        <button type="button" aria-label="Previous month"
          onClick={() => onMonth(isoDay(new Date(date.getFullYear(), date.getMonth() - 1, 1)))}><ChevronLeft size={14} aria-hidden="true" /></button>
        <span>{MONTH_NAMES[date.getMonth()]} {date.getFullYear()}</span>
        <button type="button" aria-label="Next month"
          onClick={() => onMonth(isoDay(new Date(date.getFullYear(), date.getMonth() + 1, 1)))}><ChevronRight size={14} aria-hidden="true" /></button>
      </div>
      <div className="rc-cal__grid is-head">
        {['S', 'M', 'T', 'W', 'T', 'F', 'S'].map((label, index) => (
          <span key={index} className="rc-cal__weekday">{label}</span>
        ))}
      </div>
      <div className="rc-cal__grid">
        {cells.map((cell, index) => cell === null
          ? <span key={`pad-${index}`} />
          : (
            <button
              key={cell.iso}
              type="button"
              className={`rc-cal__day${cell.active ? ' has-activity' : ''}${cell.iso === today ? ' is-today' : ''}`}
              disabled={!cell.inWindow || !cell.active}
              onClick={() => onPick(cell.iso)}
            >
              {cell.day}
              <span className="rc-cal__mark" />
            </button>
          ))}
      </div>
    </div>
  );
}
