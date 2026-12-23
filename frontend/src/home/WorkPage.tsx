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
import { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { Search, X } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { JiraConnect, JiraScopeBar, JiraSignedOut, JiraTicketPanel, JiraTicketStatus, jiraHasTickets, useJiraTickets, type JiraTickets } from '@shifting/jira/renderer';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { JiraIntegration } from '../jira/JiraHost';
import { jiraIssueKey, jiraIssueLocation, jiraLocation, notifyJiraChanged, type JiraIssue } from '../jira/contracts';
import { moveTab } from '../tabNavigation';
import { LayerCovered } from '../Zoom';
import '../css/upfront.css';
import '../css/my-work.css';
import { useKept } from './hold';
import { useMyWork } from './useMyWork';
import { useTodayAgenda } from './useTodayAgenda';
import { WORK_GROUPS, repoName, workRow, workRows, type WorkGroup, type WorkRow, type WorkTab } from './work';
import { DateFilter, EVERYTHING, RepositoryFilter, StatusFilter, changedWithin, type Narrow } from './WorkFilters';
import WorkPanel from './WorkPanel';
import { GROUPS, PullMark, TICKET_GROUPS, WorkGroups } from './WorkRows';
import { useWorkSteps, type RowStep } from './workSteps';

const TABS: { id: WorkTab; name: string }[] = [
  { id: 'all', name: 'All' }, { id: 'pr', name: 'Pull requests' }, { id: 'issue', name: 'Issues' }, { id: 'jira', name: 'Jira' }, { id: 'local', name: 'Local' },
];

/** What the page keeps while the app shows another, so coming back finds it as it was left. */
const PAGE = 'my-work-page';

/** The group a link asks for, as Home's line of counts does. */
export function askedGroup(hash: string): WorkGroup | null {
  const show = new URLSearchParams(hash.split('?')[1]).get('show');
  return WORK_GROUPS.find(group => group.id === show)?.id ?? null;
}

const NOT_FOUND = { busy: false, error: null };

/** Set by someone who does not use Jira, until they connect it. */
const JIRA_HIDDEN = 'shifting:my-work-jira-hidden';
const jiraHidden = () => { try { return localStorage.getItem(JIRA_HIDDEN) === 'true'; } catch { return false; } };

/** Tickets end in Done, whichever way their pull requests did. */
const ticketRow = (row: WorkRow): WorkRow => row.group === 'closed' ? { ...row, group: 'merged' } : row;

/** The open pull request of a ticket that asks for nothing, which its own status does not tell. */
function ticketPull({ pr, state }: WorkRow) {
  return pr === null || pr.state === 'merged' || pr.state === 'closed' ? null
    : <span className="mw-row__pull"><PullMark state={pr.state} /><span className="mw-cut">{repoName(pr.repo)} #{pr.number} · {state.text}</span></span>;
}

const words = (row: WorkRow) => [row.title, row.ref, row.item.title, row.item.label, ...row.item.repos, ...row.item.agents, ...row.item.prs.map(pr => `${pr.repo}#${pr.number} #${pr.number}`)].join(' ').toLowerCase();

/** Everything the viewer works on, by where it stands: one list, one row that filters it, and the details of what is picked. */
export default function WorkPage({ github }: { github: boolean }) {
  return <JiraIntegration><Work github={github} /></JiraIntegration>;
}

function Work({ github }: { github: boolean }) {
  const today = useTodayAgenda();
  const covered = useContext(LayerCovered);
  const [tab, setTab] = useKept<WorkTab>(PAGE, 'tab', 'all');
  const [only, setOnly] = useKept<WorkGroup | null>(PAGE, 'only', null);
  const [narrow, setNarrow] = useKept<Narrow>(PAGE, 'narrow', EVERYTHING);
  const [selected, setSelected] = useKept<string | null>(PAGE, 'selected', null);
  // The words looked for; null while the find box is away.
  const [find, setFind] = useState<string | null>(null);
  const [answering, setAnswering] = useState(0);
  const search = useRef<HTMLInputElement>(null);
  const [hidden, setHidden] = useState(jiraHidden);
  const onJira = tab === 'jira';
  const tickets = useJiraTickets(onJira, only === 'merged');
  const { profile, loading, work, ticketWork, jira, attentionError, issueAttentionError } = useMyWork({ ended: true, tickets: tickets.issues });
  // Why Jira refused a status, by row, until that ticket is moved again.
  const [refused, setRefused] = useState<Readonly<Record<string, string | null>>>({});
  const [found, setFound] = useState<{ busy: boolean; error: string | null }>(NOT_FOUND);

  const select = useCallback((key: string | null) => { setSelected(key); setAnswering(0); }, [setSelected]);
  const { stepOf, fixOf, dialog } = useWorkSteps({ today, onDetails: row => { setSelected(row.key); setAnswering(times => times + 1); } });

  useEffect(() => {
    const go = () => {
      if (/^#\/jira(\?|$)/.test(window.location.hash)) {
        setTab('jira'); setOnly(null); setFind(null); select(null);
        const ticket = jiraLocation(window.location.hash);
        if (ticket !== null) zoomReference({ kind: 'jira', ...ticket });
        return;
      }
      const show = askedGroup(window.location.hash);
      if (show === null) return;
      setTab('all'); setOnly(show); setNarrow(EVERYTHING); setFind(null); select(null);
    };
    go();
    window.addEventListener('hashchange', go);
    return () => window.removeEventListener('hashchange', go);
  }, [select, setNarrow, setOnly, setTab]);

  const all = useMemo(() => tab === 'jira' ? ticketWork.map(item => ticketRow(workRow(item, item.prs, true))).sort((left, right) => Date.parse(right.at) - Date.parse(left.at))
    : workRows(work, tab), [work, tab, ticketWork]);
  const needle = (find ?? '').trim().toLowerCase();
  // The Jira tab narrows by board, sprint and person instead of repository.
  const within = onJira ? { ...narrow, repo: '' } : narrow;
  const dated = within.days !== null || within.from !== '' || within.to !== '';
  const rows = all.filter(row => (needle === '' || needle.split(/\s+/).every(word => words(row).includes(word)))
    && (within.repo === '' || row.item.repos.includes(within.repo)) && (!dated || changedWithin(row.at, within)));
  // An issue closed in its details leaves the list with the next read; they stay until something else is picked.
  const last = useRef<WorkRow | null>(null);
  const open = all.find(row => row.key === selected) ?? (last.current?.key === selected && last.current.item.source === 'issue' ? last.current : null);
  last.current = open;
  const looking = needle !== '' || within.repo !== '' || dated;
  const unread = (github ? attentionError ?? issueAttentionError : null) ?? jira.error;

  const groups = onJira ? TICKET_GROUPS : GROUPS;
  // Nothing to list or find until an account is connected.
  const unconnected = onJira && tickets.connections !== null && !jiraHasTickets(tickets.connections) ? tickets.connections : null;
  const signedOut = onJira && tickets.connection !== null && tickets.connection.state !== 'connected';
  const key = onJira ? jiraIssueKey(find ?? '') : null;
  const finds = onJira ? 'Find a ticket' : 'Find in my work';
  // Words filter the tickets listed; a key or a link finds any ticket the account can read.
  const openKey = async () => {
    if (key === null || found.busy) return;
    const listed = all.find(row => row.item.label === key);
    if (listed !== undefined) { select(listed.key); return; }
    setFound({ busy: true, error: null });
    try {
      const issue = await tickets.find(key);
      if (issue !== null) zoomReference({ kind: 'jira', ...jiraIssueLocation(issue) });
      setFound(NOT_FOUND);
    }
    catch (cause) { setFound({ busy: false, error: errorMessage(cause) }); }
  };
  const ticketStep = (row: WorkRow): RowStep | null => {
    const step = stepOf(row);
    return step !== null && signedOut && row.action === 'done' ? { ...step, disabled: true, title: 'Sign in to Jira again first' } : step;
  };
  const ticketState = (row: WorkRow) => row.item.ticket !== null && (
    <JiraTicketStatus issue={row.item.ticket} disabled={signedOut} onChanged={tickets.update} onRefused={reason => setRefused(now => ({ ...now, [row.key]: reason }))} />
  );
  const panelTicket = (issue: JiraIssue): Parameters<typeof WorkPanel>[0]['ticket'] => own => (
    <JiraTicketPanel key={`${issue.cloudId}:${issue.id}`} issue={issue} tickets={onJira ? tickets : null} {...own}
      onChanged={onJira ? tickets.update : () => notifyJiraChanged()} />
  );

  // Opening the box puts the caret in it; `/` also returns to one left open.
  const startFinding = useCallback(() => { setFind(now => now ?? ''); search.current?.focus(); }, []);

  useEffect(() => {
    if (covered) return;
    const keys = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.metaKey || event.ctrlKey || event.altKey) return;
      const typing = event.target instanceof HTMLElement && (event.target.isContentEditable || event.target.closest('input, textarea, select') !== null);
      if (event.key === '/' && !typing) { event.preventDefault(); startFinding(); }
      // Words being written stay; the next Escape closes the details.
      else if (event.key === 'Escape' && open !== null) { if (typing) (event.target as HTMLElement).blur(); else select(null); }
    };
    window.addEventListener('keydown', keys);
    return () => window.removeEventListener('keydown', keys);
  }, [covered, open, select, startFinding]);

  return (
    <div className="mw-page">
      <header className="mw-bar">
        <h1>My work</h1>
        <div className="upfront__tabs" role="tablist" aria-label="Where work comes from" onKeyDown={moveTab}>
          {TABS.filter(({ id }) => id !== 'jira' || !hidden || jira.connected || onJira).map(({ id, name }) => (
            <button key={id} type="button" role="tab" aria-selected={tab === id} tabIndex={tab === id ? 0 : -1} className={`upfront__tab${tab === id ? ' is-on' : ''}`}
              onClick={() => { setTab(id); setOnly(null); select(null); }}>{name}</button>
          ))}
        </div>
      </header>
      {unconnected !== null ? <JiraConnect connections={unconnected} onHide={() => {
        try { localStorage.setItem(JIRA_HIDDEN, 'true'); } catch { /* The tab stays until the app can save this. */ }
        setHidden(true); setTab('all');
      }} /> : <>
      <div className="mw-strip" role="group" aria-label="Filters">
        <StatusFilter groups={groups} rows={rows} only={only} onOnly={setOnly} />
        <DateFilter narrow={narrow} onNarrow={setNarrow} />
        {onJira ? <JiraScopeBar tickets={tickets} /> : <RepositoryFilter rows={all} narrow={narrow} onNarrow={setNarrow} />}
        <div className="mw-strip__end">
          {find === null ? <Button variant="ghost" size="icon-sm" type="button" aria-label={finds} title={`${finds} (/)`} onClick={startFinding}><Search aria-hidden="true" /></Button>
            : <label className="mw-find"><Search size={14} aria-hidden="true" />
              <input ref={search} autoFocus type="search" placeholder={onJira ? 'Find by words, key or link' : 'Find in my work'} aria-label={finds} value={find} onBlur={() => { if (find === '') setFind(null); }}
                onChange={event => { setFind(event.target.value); setFound(NOT_FOUND); }} onKeyDown={event => {
                  if (event.key === 'Enter' && !event.nativeEvent.isComposing) void openKey();
                  else if (event.key === 'Escape') { event.preventDefault(); setFind(null); }
                }} />
              <button type="button" className="mw-filter__off" aria-label="Stop finding" title="Stop finding" onClick={() => setFind(null)}><X size={14} aria-hidden="true" /></button></label>}
        </div>
      </div>
      {onJira && <JiraSignedOut tickets={tickets} />}
      <div className="mw-cols">
        <div className={`mw-list${onJira ? ' is-tickets' : ''}`}>
          {key !== null && !all.some(row => row.item.label === key) && (
            <div className="mw-elsewhere"><Button variant="ghost" size="sm" type="button" disabled={found.busy} aria-busy={found.busy || undefined} onClick={() => { void openKey(); }}><Search aria-hidden="true" />Find {key} in Jira</Button>
              {found.error !== null && <span className="mw-row__note is-error" role="alert">{found.error}</span>}</div>
          )}
          {onJira && all.length === 0 ? <NoTickets tickets={tickets} onFind={startFinding} />
            : onJira ? <WorkGroups rows={rows} groups={groups} only={only} onOnly={setOnly} finding={looking} selected={open?.key ?? null} onSelect={row => select(row.key === selected ? null : row.key)}
              stepOf={ticketStep} stateOf={ticketState} underOf={ticketPull} errorOf={row => refused[row.key] ?? null} />
            : all.length === 0 && (loading || unread !== null)
            ? <p className="mw-none" role="status">{unread === null ? 'Loading your work…' : `Couldn’t load your work. ${unread}`}</p>
            : <WorkGroups rows={rows} groups={groups} only={only} onOnly={setOnly} finding={looking} selected={open?.key ?? null}
              onSelect={row => select(row.key === selected ? null : row.key)} stepOf={stepOf} />}
          {onJira && tickets.more !== null && <Button variant="ghost" size="sm" type="button" className="mw-more" disabled={tickets.loading} onClick={() => { void tickets.reload(true, tickets.more ?? undefined); }}>{tickets.loading ? 'Loading…' : 'Load more tickets'}</Button>}
          {onJira && tickets.more !== null && tickets.error !== null && all.length > 0 && <span className="mw-row__note is-error" role="alert">{tickets.error}</span>}
        </div>
        {open !== null && <WorkPanel key={open.key} row={open} step={stepOf(open)} fix={fixOf(open)} today={today} viewer={profile?.login ?? null} answering={answering} ticket={open.item.ticket === null ? null : panelTicket(open.item.ticket)} onClose={() => select(null)} />}
      </div></>}
      {dialog}
    </div>
  );
}

/** Why the Jira tab lists nothing, and what to do about it. */
function NoTickets({ tickets, onFind }: { tickets: JiraTickets; onFind: () => void }) {
  const { board, sprint, assignment, error, fetchedAt, reload, filter } = tickets;
  if (error !== null) return <div className="mw-none" role="alert"><p>Couldn’t load your tickets. {error}</p><Button variant="outline" size="sm" type="button" onClick={() => { void reload(); }}>Try again</Button></div>;
  if (fetchedAt === null) return <p className="mw-none" role="status">Loading your tickets…</p>;
  const where = sprint?.name ?? board?.name;
  return (
    <div className="mw-none" role="status">
      <p>No tickets {assignment === 'all' ? '' : 'for you '}{where === undefined ? 'right now' : `in ${where}`}</p>
      <div>{assignment !== 'all' && <Button variant="outline" size="sm" type="button" onClick={() => filter({ assignment: 'all' })}>Show everyone’s</Button>}
        <Button variant="ghost" size="sm" type="button" onClick={onFind}>Find a ticket</Button></div>
    </div>
  );
}
