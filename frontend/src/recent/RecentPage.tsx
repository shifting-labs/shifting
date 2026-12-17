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
import { moveTab } from '../tabNavigation';
import { Button } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { clock } from '@shifting/ui/displayText';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { ArrowUpRight, Calendar as CalendarIcon, Check, ChevronDown, ChevronRight, Copy, Layers, Link2, Search } from 'lucide-react';
import Avatar from '../Avatar';
import { getCached } from '../dataCache';
import { ATTENTION_SEED } from '../home/attention';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import PinButton from '../home/PinButton';
import { useLinkedWorkAcross } from '../agents/LinkedWorkspaceWork';
import { pullSplitMarks, taskSplitMarks } from '../agents/splitMarks';
import type {
  RecentChangeDto,
  RecentItemType,
  RecentReason,
  RecentRowDto,
  UserProfileDto,
  WorkspaceDto,
} from '../types';
import {
  dayParts,
  isoDay,
  mayLoad,
  RANGE_OPTIONS,
  rangeWindow,
  RETENTION_DAYS,
  roleTone,
  rowMarkdown,
  splitRepo,
  streamErrorMessage,
  TYPE_ICON,
  type RangeKey,
} from './model';
import '../css/recent.css';

/** What the user did, as the word a row leads with. */
const VERBS: Record<RecentReason, string> = {
  READ: 'Read', EDITED: 'Edited', PROMPTED: 'Prompted', PUSHED: 'Pushed to', COMMENTED: 'Commented on',
  CHANGES_REQUESTED: 'Requested changes on', APPROVED: 'Approved', MERGED: 'Merged',
};

const KIND_OPTIONS: Array<{ type: RecentItemType | null; label: string }> = [
  { type: null, label: 'All' }, { type: 'PULL_REQUEST', label: 'PRs' }, { type: 'ISSUE', label: 'Issues' }, { type: 'JIRA', label: 'Tickets' },
];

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
  { value: 'PROMPTED', label: 'Prompted' },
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
  const links = useLinkedWorkAcross(days.flatMap(group => group.rows.flatMap(row => row.workspaceId === null ? [] : [row.workspaceId])));
  const [retentionDays, setRetentionDays] = useState(RETENTION_DAYS);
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
  const [menu, setMenu] = useState<'range' | 'workspace' | 'action' | null>(null);
  const menuRef = usePopoverDismiss(event => {
    const trigger = menuRef.current?.previousElementSibling;
    if (event instanceof KeyboardEvent && trigger instanceof HTMLButtonElement) trigger.focus();
    setMenu(null);
  }, true, active && menu !== null);
  // The signed-in account Home last read, so your own rows show your face beside "you"; read on each render, since Recent mounts first.
  const me = getCached<UserProfileDto>(ATTENTION_SEED.profile) ?? null;

  const searchRef = useRef<HTMLInputElement>(null);
  const streamRef = useRef<HTMLDivElement>(null);
  const request = useRef(0);
  const inFlight = useRef(false);
  const loaded = useRef(false);
  const oldestDay = useRef<string | null>(null);

  const window_ = rangeWindow(range, today);
  const rangeLabel = RANGE_OPTIONS.find(option => option.key === range)?.label ?? 'Last 7 days';
  const period = range === 'today' || range === 'yesterday' ? range : `in the ${rangeLabel.toLowerCase()}`;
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
    window.addEventListener('shifting:recent-cleared', clear);
    return () => window.removeEventListener('shifting:recent-cleared', clear);
  }, [active, load]);

  // Page a day at a time as the bottom comes into view, and end-cap rather
  // than spin once the window is spent.
  useEffect(() => {
    const node = streamRef.current;
    if (!active || !node || ended || loading || error) return;
    const onScroll = () => {
      if (node.scrollTop + node.clientHeight >= node.scrollHeight - 120 && cursor) {
        void load(cursor, false);
      }
    };
    node.addEventListener('scroll', onScroll);
    onScroll();
    return () => node.removeEventListener('scroll', onScroll);
  }, [active, cursor, ended, error, load, loading]);

  // Picking the type that is already showing goes back to All, so the filters
  // never dead-end on a selection you cannot leave.
  const pickType = (next: RecentItemType | null) =>
    setType(current => (current === next ? null : next));

  const menuButton = (id: 'range' | 'workspace', icon: ReactNode, label: string, extra?: string) => (
    <button type="button" className={`rc-tool${extra ? ` ${extra}` : ''}`} aria-haspopup="menu" aria-expanded={menu === id}
      onClick={() => setMenu(menu === id ? null : id)}>
      {icon}<span className="rc-tool__label" title={label}>{label}</span><ChevronDown size={14} className="rc-tool__chevron" aria-hidden="true" />
    </button>
  );

  return (
    <div className="rc-page" style={active ? undefined : { display: 'none' }}>
      <header className="rc-head">
        <div className="rc-head__row">
          <h1>Recent</h1>
          <div className="rc-head__tools">
            <span className="rc-menu-anchor">
              {menuButton('range', <CalendarIcon size={14} className="rc-tool__icon" aria-hidden="true" />,
                rangeLabel, 'rc-range')}
              {menu === 'range' && (
                <div ref={menuRef} className="rc-menu" role="menu">
                  {RANGE_OPTIONS.map(option => (
                    <button key={option.key} type="button" role="menuitemradio" aria-checked={range === option.key}
                      onClick={() => { setRange(option.key); setMenu(null); }}>
                      <span className="rc-menu__check">{range === option.key && <Check size={14} aria-hidden="true" />}</span>
                      {option.label}
                    </button>
                  ))}
                </div>
              )}
            </span>
            {(workspaces.length > 0 || workspace !== '') && <span className="rc-menu-anchor">
              {menuButton('workspace', <Layers size={14} className="rc-tool__icon" aria-hidden="true" />,
                workspaces.find(item => item.id === workspace)?.name ?? 'All workspaces')}
              {menu === 'workspace' && (
                <div ref={menuRef} className="rc-menu" role="menu">
                  <button type="button" role="menuitemradio" aria-checked={workspace === ''}
                    onClick={() => { setWorkspace(''); setMenu(null); }}>
                    <span className="rc-menu__check">{workspace === '' && <Check size={14} aria-hidden="true" />}</span>All workspaces
                  </button>
                  {workspaces.map(item => (
                    <button key={item.id} type="button" role="menuitemradio" aria-checked={workspace === item.id}
                      onClick={() => { setWorkspace(item.id); setMenu(null); }}>
                      <span className="rc-menu__check">{workspace === item.id && <Check size={14} aria-hidden="true" />}</span>{item.name}
                    </button>
                  ))}
                </div>
              )}
            </span>}
            <label className="rc-search">
              <Search size={14} aria-hidden="true" />
              <input ref={searchRef} type="search" placeholder="Search" aria-label="Search recent" value={narrow} onChange={event => setNarrow(event.target.value)} />
            </label>
          </div>
        </div>
        <div className="rc-filters">
            <span className="rc-seg" role="tablist" aria-label="Kind" onKeyDown={moveTab}>
              {KIND_OPTIONS.map(option => (
                <button key={option.label} type="button" role="tab" aria-selected={type === option.type} tabIndex={type === option.type ? 0 : -1} className="rc-seg__item"
                  onClick={() => pickType(option.type)}>{option.label}</button>
              ))}
            </span>
            <span className="rc-menu-anchor">
              <button type="button" className="rc-chip" aria-pressed={action !== ''} aria-haspopup="menu" aria-expanded={menu === 'action'}
                onClick={() => setMenu(menu === 'action' ? null : 'action')}>
                {ACTION_OPTIONS.find(option => option.value === action)?.label ?? 'Any action'}<ChevronDown size={14} className="rc-tool__chevron" aria-hidden="true" />
              </button>
              {menu === 'action' && (
                <div ref={menuRef} className="rc-menu is-left" role="menu">
                  {ACTION_OPTIONS.map(option => (
                    <button key={option.value || 'any'} type="button" role="menuitemradio" aria-checked={action === option.value}
                      onClick={() => { setAction(option.value); setMenu(null); }}>
                      <span className="rc-menu__check">{action === option.value && <Check size={14} aria-hidden="true" />}</span>
                      {option.label}
                    </button>
                  ))}
                </div>
              )}
            </span>
            <button type="button" role="switch" className="rc-chip is-check" aria-checked={changedOnly} title="Only show items updated since you last opened them"
              onClick={() => setChangedOnly(value => !value)}>
              <span className="rc-check" aria-hidden="true">{changedOnly && <Check size={14} />}</span>Changed since last read
            </button>
        </div>
      </header>

      <div className="rc-stream" ref={streamRef}>
        {error && <div className="rc-empty" role="alert">
          {error.message}{' '}
          <Button variant="outline" size="sm" type="button" className="sh-button"
            onClick={() => { void load(error.from, error.reset, error.quiet); }}>Retry</Button>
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
                    link={splitLine(links, row)}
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
          <div className="rc-empty" role="status">{type !== null || action !== '' || changedOnly || query !== '' || workspace !== '' ? <>
            Nothing matches these filters.
            <Button variant="outline" size="sm" type="button" onClick={() => {
              setType(null); setAction(''); setChangedOnly(false); setWorkspace(''); setNarrow(''); setQuery('');
              searchRef.current?.focus();
            }}>Clear filters</Button>
          </> : `No activity ${period}.`}</div>
        )}
        {loading && !refreshing && (
          <div className="rc-foot" role="status"><span className="rc-spin" aria-hidden="true" />
            {days.length === 0 ? 'Loading recent…' : 'Loading earlier days…'}
          </div>
        )}
        {ended && days.length > 0 && (
          <div className="rc-foot is-end">Recent keeps {retentionDays} days of history.</div>
        )}
        {(!loading || refreshing) && <div className="rc-note"><a href="#/calendar">View earlier days and finished work in Calendar</a></div>}
      </div>
    </div>
  );
}

/** A task's or pull request's place in a split, on its Recent line: rows stay in time order, so the line names the link instead. */
export function splitLine(links: Parameters<typeof taskSplitMarks>[0], row: Pick<RecentRowDto, 'type' | 'itemKey' | 'repo' | 'number'>): string | null {
  const taskId = row.type === 'TASK' ? /^task:(.+)$/.exec(row.itemKey)?.[1] : undefined;
  const marks = taskId !== undefined ? taskSplitMarks(links, taskId)
    : row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? pullSplitMarks(links, row.repo, row.number) : [];
  return marks.length === 0 ? null : marks.map(mark => mark.text.charAt(0).toLowerCase() + mark.text.slice(1)).join(' · ');
}

export function Row({ row, change, link = null, me = null, open, onToggle, onOpen }: {
  row: RecentRowDto;
  change: RecentChangeDto | undefined;
  /** Its place in a split, when it has one. */
  link?: string | null;
  me?: UserProfileDto | null;
  open: boolean;
  onToggle: () => void;
  onOpen: () => void;
}) {
  const [copied, setCopied] = useState<'link' | 'markdown' | 'text' | 'failed' | null>(null);
  const copyTimer = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(copyTimer.current), []);
  const copy = async (label: 'link' | 'markdown' | 'text', value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(label);
    }
    catch {
      setCopied('failed');
    }
    window.clearTimeout(copyTimer.current);
    copyTimer.current = window.setTimeout(() => setCopied(null), 1800);
  };
  const url = row.htmlUrl;
  const repo = splitRepo(row.repo);
  const Icon = TYPE_ICON[row.type];
  // subtitle carries the author only for the two types that have one; on a ticket it is the key and site, on a task its lane (shown when
  // the task names no repository) and on a commit its sha.
  const author = row.type === 'PULL_REQUEST' || row.type === 'ISSUE' ? row.subtitle : null;
  const [ticket, site] = row.type === 'JIRA' ? (row.subtitle ?? '').split(' · ') : [];
  const key = row.number !== null ? `${repo?.name ?? ''}#${row.number}` : ticket || null;
  const where = row.type === 'JIRA' ? site || null : row.type === 'TASK' ? row.repo ?? row.subtitle : row.repo;
  const meta = [where, link, change?.summary].filter(Boolean).join(' · ');
  const taskId = row.type === 'TASK' ? /^task:(.+)$/.exec(row.itemKey)?.[1] : undefined;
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
            {change?.moved === true && <span className="rc-row__changed" title="Changed since last read" aria-label="Changed since last read" />}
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
            {/* Pin puts a task back in the sidebar, whatever its age. */}
            {taskId !== undefined && row.workspaceId !== null && <PinButton item={{ key: `task:${taskId}`, title: row.title, reference: 'Task',
              target: { kind: 'task', workspaceId: row.workspaceId, taskId } }} />}
            {url && <Button variant="ghost" size="icon-sm" className="rc-copy" type="button" title="Copy link" aria-label={copied === 'link' ? 'Link copied' : 'Copy link'} onClick={event => {
              event.stopPropagation();
              void copy('link', url);
            }}>{copied === 'link' ? <Check size={14} aria-hidden="true" /> : <Link2 size={14} aria-hidden="true" />}</Button>}
            <Button variant="ghost" size="sm" className="rc-copy" type="button" title={url ? 'Copy as Markdown' : 'Copy title'} onClick={event => {
              event.stopPropagation();
              void copy('markdown', rowMarkdown(row));
            }}><Copy size={14} aria-hidden="true" />{copied === 'markdown' ? 'Copied' : url ? 'Markdown' : 'Copy title'}</Button>
            {url && (
              <Button variant="ghost" size="icon-sm" type="button" aria-label="Open in browser" title="Open in browser" onClick={event => {
                event.stopPropagation();
                void window.bridge.openInAppBrowser(url);
              }}><ArrowUpRight size={14} aria-hidden="true" /></Button>
            )}
          </span>
          <span className="rc-row__time">{clock(row.touchedAt)}</span>
          {row.snippet && <ChevronRight className="rc-row__disclosure" size={14} aria-hidden="true" />}
        </span>
      </div>
      {copied === 'failed' && <div className="rc-copy-error" role="alert">Couldn’t copy to the clipboard. Try again.</div>}
      {open && row.snippet && (
        <div className="rc-wrote">
          <div className="rc-wrote__head">What you wrote · {clock(row.touchedAt)}</div>
          <div className="rc-wrote__body">“{row.snippet}”</div>
          <div className="rc-wrote__actions">
            <Button variant="ghost" size="sm" type="button"
              onClick={() => { void copy('text', row.snippet ?? ''); }}>
              <Copy size={14} aria-hidden="true" />{copied === 'text' ? 'Copied' : 'Copy this text'}
            </Button>
            <Button variant="ghost" size="sm" type="button" onClick={onOpen}>Open the thread<ArrowUpRight size={14} aria-hidden="true" /></Button>
          </div>
        </div>
      )}
    </>
  );
}
