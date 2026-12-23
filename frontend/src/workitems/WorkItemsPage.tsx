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
import { relativeTime } from '@shifting/ui/relativeTime';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { useCallback, useEffect, useId, useMemo, useRef, useState, type ReactNode } from 'react';
import { ChevronDown, CircleDot, Layers, LockKeyhole, Plus, RefreshCw, Search, SlidersHorizontal, Sparkle, SquarePen, X } from 'lucide-react';
import Avatar from '../Avatar';
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { anyJiraConnected } from '../jira/contracts';
import { useAgentAvailability } from '../agents/availability';
import { issueAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import type { NavigationMode } from '../navigationHistory';
import type { IssueFilter, WorkspaceDto } from '../types';
import { GOALS_CHANGED } from './changes';
import { workItemRoute, type HostingProviderName, type IssueCard, type UnifiedWorkItem, type WorkItemDto } from './contracts';
import { cardsOf, ISSUE_PAGE, nearListEnd, useIssuePages, type IssueSource } from './issuePages';
import { KIND_LABELS } from './model';
import { workspaceAgentTaskRoute, workspaceRoute } from '../workspaces/model';
import WorkspaceIssuesScreen, { IssueStartDialog } from '../workspaces/WorkspaceIssuesScreen';
import CreateEpicDialog from '../workspaces/CreateEpicDialog';
import { IssueDevelopmentActions, IssueRow, ListCard } from '../workspaces/IssueRow';
import { notifyIssueDevelopmentChanged } from '../workspaces/issueDevelopment';
import { useUnmarkEpic } from '../workspaces/useUnmarkEpic';
import { numberedKey, openGoalItem } from './open';
import { LocalWorkItems } from './WorkItemsScreen';
import NewWork from './NewWork';
import { draftName, isBlank, openDraft, placeIn, repositoryOf, useWorkDrafts, type Destination, type NewWorkDraft } from './workDrafts';
import '../css/issues.css';
import '../css/pulls.css';
import './work-items-page.css';

type Tab = 'ALL' | 'LOCAL' | 'GITHUB' | 'GITLAB' | 'JIRA';
type Group = 'open' | 'done' | 'closed';
/** What the detail pane shows: work, an issue, a new item's form, or the agent drafting one from words. */
type Pane = { kind: 'row'; id: string } | { kind: 'issue'; workspaceId: string; repository: string; number: number }
  | { kind: 'new'; id: string } | { kind: 'epic' } | null;
/** One row of the list: work, or an open issue no work tracks yet. */
type Entry = { kind: 'work'; row: UnifiedWorkItem; updatedAt: string } | { kind: 'issue'; issue: IssueCard; updatedAt: string };

const PROVIDER: Record<HostingProviderName, string> = { GITHUB: 'GitHub', GITLAB: 'GitLab' };
const GROUPS: [Group, string][] = [['open', 'Open'], ['done', 'Done'], ['closed', 'Closed']];
// The backend syncs every open issue only every few hours; opening a repository's work items syncs a copy older than this.
const SYNC_ON_OPEN_MS = 10 * 60_000;

/** A workspace's tab from the address: its Jira page, its issues, its local work, else everything. */
const routeTab = (workspace: WorkspaceDto): Tab => {
  const [path, search] = window.location.hash.split('?');
  const source = new URLSearchParams(search ?? '').get('source');
  if (path.endsWith('/jira')) return 'JIRA';
  if (source === 'issues' || /\/issues\/\d+$/.test(path)) return workspace.hostingServer.provider;
  return source === 'local' ? 'LOCAL' : 'ALL';
};
const tabOf = (row: UnifiedWorkItem): Tab => row.source === 'LOCAL' ? 'LOCAL' : row.source === 'JIRA' ? 'JIRA' : row.provider ?? 'GITHUB';
const groupOf = (row: UnifiedWorkItem): Group => row.work
  ? row.work.state === 'DONE' ? 'done' : row.work.state === 'DROPPED' ? 'closed' : 'open'
  : row.closed ? 'done' : 'open';
/** A row's linked pull requests and tasks, and how many are done. */
const linked = (row: UnifiedWorkItem) => {
  const links = (row.work?.links ?? []).filter(link => link.kind === 'PULL_REQUEST' || link.kind === 'TASK');
  return { total: links.length, done: links.filter(link => link.state === 'MERGED' || link.state === 'ENDED').length };
};
/** The repositories a row touches; only a ticket can have none yet. */
const where = (row: UnifiedWorkItem) => (row.repositories ?? []).length === 0 ? row.source === 'JIRA' ? 'No repository yet' : null
  : row.repositories?.length === 1 ? row.repositories[0] : `${row.repositories?.length} repositories`;
const STATES: Record<WorkItemDto['state'], string> = { PLANNED: 'Planned', WORKING: 'In progress', DONE: 'Done', DROPPED: 'Closed' };
const keyOf = (row: UnifiedWorkItem) => row.reference?.kind === 'ISSUE' ? `${row.reference.key.slice(0, row.reference.key.lastIndexOf('#'))}${row.reference.label}`
  : row.reference?.label ?? 'Local';

/** The same native choices sit inline or in the compact Filters popover. */
function FilterChip({ name, value, options, onChange }: { name: string; value: string; options: [string, string][]; onChange: (value: string) => void }) {
  const chosen = options.find(([option]) => option === value)?.[1] ?? value;
  return <span className={`wi-chip${value === '' ? '' : ' is-on'}`} title={chosen ? `${name}: ${chosen}` : name}>
    <span className="wi-chip__name">{name}</span>
    {chosen && <span className="wi-chip__value">{chosen}</span>}
    <ChevronDown size={14} aria-hidden="true" />
    <select aria-label={name} value={value} onChange={event => onChange(event.target.value)}>
      <option value="">Any {name.toLowerCase()}</option>
      {options.map(([option, label]) => <option key={option} value={option}>{label}</option>)}
    </select>
  </span>;
}

/**
 * Work items in one list: local work, GitHub and GitLab issues, and Jira tickets. In a workspace (`workspace` set) the list
 * holds that repository's alone and the Jira tab is the workspace's own Jira page; on Home it holds every repository's.
 */
export default function WorkItemsPage({ workspace, jira, issueNumber = null, onSelectIssue }: {
  workspace: WorkspaceDto | null;
  jira?: ReactNode;
  /** In a workspace: the issue the address names. */
  issueNumber?: number | null;
  onSelectIssue?: (number: number, mode: NavigationMode) => void;
}) {
  const [rows, setRows] = useState<UnifiedWorkItem[] | null>(null);
  const [workspaces, setWorkspaces] = useState<WorkspaceDto[]>(workspace ? [workspace] : []);
  const [tab, setTabState] = useState<Tab>(() => workspace ? routeTab(workspace) : 'ALL');
  const [group, setGroup] = useState<Group>('open');
  const [query, setQuery] = useState('');
  const [label, setLabel] = useState('');
  const [assignee, setAssignee] = useState('');
  const [epic, setEpic] = useState('');
  const [kind, setKind] = useState('');
  const [repository, setRepository] = useState('');
  const search = useRef<HTMLInputElement>(null);
  const filtersId = useId();
  const [compactFilters, setCompactFilters] = useState(false);
  const measureFilters = useCallback((bar: HTMLDivElement | null) => {
    if (!bar) return;
    // The work list and browser can both resize the pane without resizing the window.
    const observer = new ResizeObserver(([entry]) => setCompactFilters(entry.contentRect.width < 760));
    observer.observe(bar);
    return () => observer.disconnect();
  }, []);
  const [pane, setPane] = useState<Pane>(null);
  const openedIssue = useRef<number | null>(null);
  const [menu, setMenu] = useState(false);
  const newButton = useRef<HTMLButtonElement>(null);
  const newMenu = usePopoverDismiss(event => {
    setMenu(false);
    if (event.type === 'keydown') newButton.current?.focus();
  }, true, menu);
  const allDrafts = useWorkDrafts();
  const drafts = allDrafts.filter(draft => draft.scope === (workspace?.id ?? null));
  const openedDraft = pane?.kind === 'new' ? drafts.find(draft => draft.id === pane.id) ?? null : null;
  const [error, setError] = useState<string | null>(null);
  const [jiraConnected, setJiraConnected] = useState(false);
  const [syncing, setSyncing] = useState(false);
  // Each Sync also rereads the issue open in the pane.
  const [syncs, setSyncs] = useState(0);
  const [starting, setStarting] = useState<IssueCard | null>(null);
  const [changingEpic, setChangingEpic] = useState(false);
  const [metadata, setMetadata] = useState<Record<string, { labels: Record<string, string>; people: string[] }>>({});
  const askedMetadata = useRef(new Set<string>());
  const availability = useAgentAvailability(workspace?.id);
  const unmarkEpic = useUnmarkEpic();
  // A repository's own open issues can run to thousands; they come in pages, so this list holds the work and what it tracks.
  const reload = useCallback(async () => {
    setRows(workspace ? await window.bridge.listUnifiedWorkItems(workspace.id, true) : await window.bridge.listEveryWorkItem());
  }, [workspace]);
  useEffect(() => {
    let active = true;
    const read = () => { void reload().then(() => { if (active) setError(null); }, cause => { if (active) setError(errorMessage(cause)); }); };
    read();
    window.addEventListener(GOALS_CHANGED, read);
    return () => { active = false; window.removeEventListener(GOALS_CHANGED, read); };
  }, [reload]);
  useEffect(() => {
    if (workspace) setWorkspaces([workspace]);
    else void window.bridge.listWorkspaces().then(setWorkspaces, cause => setError(errorMessage(cause)));
  }, [workspace]);
  useEffect(() => { void window.bridge.listJiraConnections().then(found => setJiraConnected(anyJiraConnected(found)), () => {}); }, []);
  useEffect(() => {
    if (workspace === null) return;
    // The address names the tab, an item and a new issue, so links into a workspace's work items keep working.
    const read = () => {
      // An issue opened from this list keeps the tab it was opened in; a link to one opens its provider's.
      if (!window.location.hash.endsWith(`/issues/${openedIssue.current}`)) setTabState(routeTab(workspace));
      const search = new URLSearchParams(window.location.hash.split('?')[1] ?? '');
      const work = search.get('work');
      const byHand = (destination: Destination) => setPane({ kind: 'new', id: openDraft({ scope: workspace.id, byHand: true, destination, owner: workspace.id }) });
      if (search.get('new') === 'issue') byHand(workspace.hostingServer.provider);
      else if (work === 'new') byHand('LOCAL');
      else if (work) setPane({ kind: 'row', id: work });
    };
    read();
    window.addEventListener('hashchange', read);
    return () => window.removeEventListener('hashchange', read);
  }, [workspace]);
  useEffect(() => {
    if (workspace !== null && issueNumber !== null) setPane({ kind: 'issue', workspaceId: workspace.id, repository: repositoryOf(workspace), number: issueNumber });
  }, [workspace, issueNumber]);
  const setTab = (value: Tab) => {
    if (workspace === null) { setTabState(value); return; }
    window.location.hash = value === 'LOCAL' ? workItemRoute(workspace.id) : value === 'JIRA' ? workspaceRoute(workspace.id, 'jira')
      : value === 'ALL' ? workspaceRoute(workspace.id, 'issues') : `${workspaceRoute(workspace.id, 'issues')}?source=issues`;
  };

  const providers = useMemo(() => [...new Set(workspaces.map(value => value.hostingServer.provider))].sort(), [workspaces]);
  // On Home one repository reads that workspace's own issues; otherwise each provider pages every watched repository it hosts.
  const watching = workspace ?? workspaces.find(value => repositoryOf(value).toLowerCase() === repository) ?? null;
  const sources = useMemo((): IssueSource[] => watching !== null
    ? [{ provider: watching.hostingServer.provider, read: (page, filter) => window.bridge.fetchWorkspaceIssues(watching.id, page, ISSUE_PAGE, filter).then(found => cardsOf(watching.id, found)) }]
    : providers.map(provider => ({ provider, read: (page, filter) => window.bridge.listEveryIssue(provider, page, ISSUE_PAGE, filter) })), [watching, providers]);
  const filter = useMemo((): IssueFilter => ({ q: query.trim(), label, assignee }), [query, label, assignee]);
  const reading = (issue: IssueCard) => pane?.kind === 'issue' && pane.workspaceId === issue.workspaceId && pane.number === issue.number;
  const issuePages = useIssuePages(watching?.id ?? 'everywhere', sources, filter, reading);
  const { pages, reread, loadMore, patch } = issuePages;
  // Leaving an issue rereads the list, so one closed while it was read drops out once the reader moves on.
  const paneKey = pane?.kind === 'issue' ? `${pane.workspaceId}#${pane.number}` : pane?.kind ?? '';
  useEffect(() => { void reread(); }, [paneKey, reread]);
  const syncedOnOpen = useRef<string | null>(null);
  const ownPage = workspace === null ? undefined : pages[workspace.hostingServer.provider];
  useEffect(() => {
    if (workspace === null || ownPage === undefined || syncedOnOpen.current === workspace.id) return;
    syncedOnOpen.current = workspace.id;
    if (ownPage.syncedAt !== null && Date.now() - Date.parse(ownPage.syncedAt) < SYNC_ON_OPEN_MS) return;
    // Quiet, like other background refreshes: the stored list stays on screen and a failure says nothing.
    void window.bridge.refreshWorkspaceIssues(workspace.id).then(() => { notifyIssueDevelopmentChanged(); void reread(); }, () => {});
  }, [workspace, ownPage, reread]);
  const sync = async () => {
    setSyncing(true);
    try {
      const synced = workspaces.filter(value => watching === null || value.id === watching.id);
      await Promise.all(synced.map(value => window.bridge.refreshWorkspaceIssues(value.id)));
      setSyncs(value => value + 1);
      notifyIssueDevelopmentChanged();
      await Promise.all([reread(), reload()]);
      setError(null);
    }
    catch (cause) { setError(errorMessage(cause)); }
    finally { setSyncing(false); }
  };

  const loadedIssues = Object.values(pages).flatMap(page => page?.issues ?? []);
  const shownWorkspaces = [...new Set(loadedIssues.map(issue => issue.workspaceId)), ...(watching ? [watching.id] : [])].sort().join();
  useEffect(() => {
    for (const id of shownWorkspaces.split(',').filter(value => value !== '' && !askedMetadata.current.has(value))) {
      askedMetadata.current.add(id);
      void window.bridge.getWorkspaceMetadata(id).then(found => setMetadata(current => ({ ...current, [id]: {
        labels: Object.fromEntries(found.labels.map(entry => [entry.name, entry.color])),
        people: found.contributors.filter(person => !person.bot).map(person => person.login),
      } })), () => {});
    }
  }, [shownWorkspaces]);

  // Jira shows once an account is connected; a link straight to a workspace's Jira page still opens it.
  const tabs: [Tab, string][] = [['ALL', 'All'], ['LOCAL', 'Local'], ...providers.map(value => [value, PROVIDER[value]] as [Tab, string]),
    ...(jiraConnected || tab === 'JIRA' ? [['JIRA', 'Jira'] as [Tab, string]] : [])];
  // In a workspace the Jira tab is its own page, which counts and pages its tickets itself.
  const own = tab === 'JIRA' && jira !== undefined ? jira : null;
  const text = query.trim().toLowerCase();
  const filterCount = [label, assignee, epic, kind, repository].filter(Boolean).length;
  const filtering = text !== '' || filterCount > 0;
  // Issues are open, carry no kind or Epic, and come filtered by the backend.
  const issuesShown = group === 'open' && kind === '' && epic === '';
  const listedDrafts = drafts.filter(draft => !isBlank(draft));
  // A failed post leaves its local record, which shows as the draft it belongs to until that is created or dropped.
  const savedByDrafts = new Set(drafts.map(draft => draft.saved?.id));
  const tracked = new Set((rows ?? []).map(row => row.reference?.key.toLowerCase()));
  const issueKey = (issue: IssueCard) => `${issue.repository}#${issue.number}`.toLowerCase();
  const isTracked = (issue: IssueCard) => tracked.has(issueKey(issue));
  // Work carries no label, assignee or author of its own; it matches when the issue it tracks does.
  const found = new Set(loadedIssues.map(issueKey));
  const matches = (row: UnifiedWorkItem) => found.has(row.reference?.key.toLowerCase() ?? '')
    || label === '' && assignee === '' && `${row.title} ${keyOf(row)} ${(row.repositories ?? []).join(' ')}`.toLowerCase().includes(text);
  const issuesOf = (value: Tab): IssueCard[] => !issuesShown ? [] : Object.entries(pages)
    .filter(([provider]) => value === 'ALL' || value === provider)
    .flatMap(([, page]) => page?.issues ?? []).filter(issue => !isTracked(issue));
  const workOf = (value: Tab) => (rows ?? []).filter(row => matches(row)
    && (epic === '' || row.work?.epicId === epic) && (kind === '' || row.work?.kind === kind)
    && (repository === '' || (row.repositories ?? []).includes(repository))
    && groupOf(row) === group && (value === 'ALL' || tabOf(row) === value) && !savedByDrafts.has(row.id));
  const entriesOf = (value: Tab): Entry[] => [...workOf(value).map(row => ({ kind: 'work' as const, row, updatedAt: row.updatedAt })),
    ...issuesOf(value).map(issue => ({ kind: 'issue' as const, issue, updatedAt: issue.updatedAt }))]
    .sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt));
  // An issue that work tracks counts once, as its work.
  // ponytail: exact while tracked issues sit in the loaded pages; a stored count of them would cover the rest.
  const count = (value: Tab) => workOf(value).length + (!issuesShown ? 0 : Object.entries(pages)
    .filter(([provider]) => value === 'ALL' || value === provider)
    .reduce((sum, [, page]) => sum + (page === undefined ? 0 : page.totalIssues - page.issues.filter(isTracked).length), 0));
  const counted = rows !== null && (watching !== null || providers.every(provider => pages[provider] !== undefined));
  const visible = entriesOf(tab);
  const moreIn = Object.entries(pages).filter(([provider, page]) => (tab === 'ALL' || tab === provider) && page?.hasMore && issuesShown)
    .map(([provider]) => provider as HostingProviderName);
  const syncedAt = Object.values(pages).map(page => page?.syncedAt).filter((at): at is string => typeof at === 'string')
    .sort((a, b) => Date.parse(a) - Date.parse(b))[0] ?? null;
  const epics = (rows ?? []).filter(row => row.work?.isEpic || row.reference !== null && (rows ?? []).some(other => other.work?.epicId === row.id));
  const repositories = [...new Set((rows ?? []).flatMap(row => row.repositories ?? []).concat(workspaces.map(value => repositoryOf(value).toLowerCase())))].sort();
  const shownMetadata = shownWorkspaces.split(',').map(id => metadata[id]).filter(found => found !== undefined);
  const labels = [...new Set([...shownMetadata.flatMap(found => Object.keys(found.labels)), ...(label ? [label] : [])])].sort((a, b) => a.localeCompare(b));
  const people = [...new Set([...shownMetadata.flatMap(found => found.people), ...(assignee ? [assignee] : [])])].sort((a, b) => a.localeCompare(b));
  const epicHome = workspace?.id ?? workspaces[0]?.id;
  const selectedRow = pane?.kind === 'row' ? (rows ?? []).find(row => row.id === pane.id) ?? null : null;
  const ownerOf = workspaces.find(value => value.id === selectedRow?.work?.workspaceId) ?? null;
  const create = (pane: Pane) => {
    // The workspace's dedicated Jira view has no creation pane.
    if (own !== null) setTab('ALL');
    setPane(pane);
    setMenu(false);
  };
  const start = (destination: Destination, byHand: boolean) => create({ kind: 'new', id: openDraft({ scope: workspace?.id ?? null, byHand,
    ...placeIn(destination, watching?.id ?? workspaces[0]?.id ?? '', workspaces) }) });
  // The agent starts from the tab on screen, and moves the work where the user's words put it.
  const askAgentToDraft = () => start(tab === 'ALL' ? watching?.hostingServer.provider ?? providers[0] ?? 'LOCAL' : tab, false);
  const clear = () => {
    setQuery(''); setLabel(''); setAssignee(''); setEpic(''); setKind(''); setRepository('');
    search.current?.focus();
  };
  const openIssue = (issue: Pick<IssueCard, 'workspaceId' | 'repository' | 'number'>) => {
    setPane({ kind: 'issue', workspaceId: issue.workspaceId, repository: issue.repository, number: issue.number });
    openedIssue.current = issue.number;
    if (workspace !== null) onSelectIssue?.(issue.number, 'push');
  };
  const openRow = (row: UnifiedWorkItem) => {
    if (row.work === null && row.reference?.kind === 'JIRA') { openGoalItem(row.reference, '', () => {}); return; }
    if (row.work === null && row.reference?.kind === 'ISSUE' && row.workspaceId) {
      openIssue({ workspaceId: row.workspaceId, ...numberedKey(row.reference.key), repository: numberedKey(row.reference.key).repo });
      return;
    }
    setPane({ kind: 'row', id: row.id });
  };
  const toggleEpic = async (issue: IssueCard) => {
    setChangingEpic(true);
    try {
      const development = await window.bridge.setWorkspaceIssueEpic(issue.workspaceId, issue.number, !issue.isEpic);
      recordAttentionAction(issueAttentionKey(issue.repository, issue.number, issue.workspaceId), 'update');
      patch(issue.id, development);
      notifyIssueDevelopmentChanged(issue.id);
    }
    catch (cause) { setError(errorMessage(cause)); }
    finally { setChangingEpic(false); }
  };
  // Unmarking also removes the Epic's view, so an Epic with work asks first.
  const requestEpic = (issue: IssueCard) => {
    if (issue.isEpic) unmarkEpic.request(issue.workspaceId, issue.epicId, () => { void toggleEpic(issue); });
    else void toggleEpic(issue);
  };
  const shownError = error ?? issuePages.error;
  return <div className="wi-page">
    <header className="wi-head">
      <h1>Work items</h1>
      <div className="wi-tabs" role="tablist" aria-label="Source" onKeyDown={moveTab}>
        {tabs.map(([value, name]) => <button key={value} type="button" role="tab" aria-selected={tab === value} tabIndex={tab === value ? 0 : -1} onClick={() => setTab(value)}>
          {name}{counted && own === null && value !== 'JIRA' && count(value) > 0 && <span className="wi-count">{count(value).toLocaleString()}</span>}
        </button>)}
      </div>
      <select className="wi-source" aria-label="Source" value={tab} onChange={event => setTab(event.target.value as Tab)}>
        {tabs.map(([value, name]) => <option key={value} value={value}>{name}</option>)}
      </select>
      <div className="wi-head__actions">
        {own === null && syncedAt !== null && <span className="wi-muted" title={new Date(syncedAt).toLocaleString()}>Synced {relativeTime(syncedAt)}</span>}
        {own === null && <Button variant="ghost" size="icon-sm" type="button" className="wi-sync" aria-label="Sync now" title={syncedAt ? `Sync now · Synced ${relativeTime(syncedAt)}` : 'Sync now'} disabled={syncing}
          onClick={() => { void sync(); }}><RefreshCw size={16} aria-hidden="true" className={syncing ? 'is-spinning' : undefined} /></Button>}
        <div className="wi-new" onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setMenu(false); }}>
          <Button ref={newButton} size="sm" type="button" aria-haspopup="menu" aria-expanded={menu} onClick={() => setMenu(!menu)}
            onKeyDown={event => { if (event.key === 'ArrowDown') { event.preventDefault(); setMenu(true); } }}>
            <Plus size={16} aria-hidden="true" />New<ChevronDown size={14} aria-hidden="true" />
          </Button>
          {menu && <div ref={newMenu} role="menu" className="wi-menu" aria-label="New" onKeyDown={event => {
            if (!['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) return;
            event.preventDefault();
            const choices = [...event.currentTarget.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')];
            const current = choices.indexOf(document.activeElement as HTMLButtonElement);
            const next = event.key === 'Home' ? 0 : event.key === 'End' ? choices.length - 1 : current + (event.key === 'ArrowDown' ? 1 : -1);
            choices[(next + choices.length) % choices.length].focus();
          }}>
            <button type="button" role="menuitem" autoFocus onClick={askAgentToDraft}>
              <Sparkle size={16} aria-hidden="true" className="wi-ai" />Draft with agent</button>
            <hr />
            {providers.map(value => <button key={value} type="button" role="menuitem" onClick={() => start(value, true)}>
              <SourceIcon source="issue" size={16} />{PROVIDER[value]} issue{workspace && <small>{repositoryOf(workspace)}</small>}</button>)}
            {jiraConnected && <button type="button" role="menuitem" onClick={() => start('JIRA', true)}><SourceIcon source="jira" size={16} />Jira ticket</button>}
            <button type="button" role="menuitem" onClick={() => start('LOCAL', true)}><LockKeyhole size={16} aria-hidden="true" />Local work item</button>
            <button type="button" role="menuitem" onClick={() => create({ kind: 'epic' })}><Layers size={16} aria-hidden="true" />Epic<small>Local</small></button>
          </div>}
        </div>
      </div>
    </header>
    {own === null && <div className="wi-filters" role="group" aria-label="Filters" ref={measureFilters}>
      <label className="wi-search"><Search size={16} aria-hidden="true" />
        <input ref={search} type="search" aria-label="Search work items" placeholder="Title, #number or @author" value={query} onChange={event => setQuery(event.target.value)} /></label>
      <span className="wi-chip is-on"><CircleDot size={16} aria-hidden="true" className="wi-state" />{GROUPS.find(([value]) => value === group)?.[1]}
        <ChevronDown size={16} aria-hidden="true" className="wi-muted" />
        <select aria-label="State" value={group} onChange={event => setGroup(event.target.value as Group)}>
          {GROUPS.map(([value, name]) => <option key={value} value={value}>{name}</option>)}
        </select></span>
      {compactFilters && <button type="button" className={`wi-chip wi-more${filterCount ? ' is-on' : ''}`} popoverTarget={filtersId} aria-haspopup="dialog">
        <SlidersHorizontal size={14} aria-hidden="true" />Filters{filterCount > 0 && <span className="wi-count">{filterCount}</span>}
      </button>}
      <div className="wi-options" id={filtersId} popover={compactFilters ? 'auto' : undefined}
        role={compactFilters ? 'dialog' : 'group'} aria-label="More filters">
        {workspace === null && <FilterChip name="Repository" value={repository} options={repositories.map(value => [value, value])} onChange={setRepository} />}
        <FilterChip name="Label" value={label} options={labels.map(value => [value, value])} onChange={setLabel} />
        <FilterChip name="Assignee" value={assignee} options={people.map(value => [value, value])} onChange={setAssignee} />
        <FilterChip name="Kind" value={kind} options={Object.entries(KIND_LABELS)} onChange={setKind} />
        <FilterChip name="Epic" value={epic} options={epics.map(row => [row.work?.isEpic ? `LOCAL:${row.id}` : row.id, row.title])} onChange={setEpic} />
      </div>
      {filtering && (visible.length > 0 || shownError || pane?.kind === 'new') && <Button variant="ghost" size="icon-sm" type="button" className="wi-clear" aria-label="Clear filters" title="Clear filters" onClick={clear}><X size={16} aria-hidden="true" /></Button>}
    </div>}
    {own ?? <div className="wi-body">
      <section className="wi-list" aria-label="Work items">
        {shownError && <p className="wi-error" role="alert">{shownError}</p>}
        <div className="wi-rows" onScroll={moreIn.length > 0 ? event => { if (nearListEnd(event.currentTarget)) moreIn.forEach(loadMore); } : undefined}>
          {rows === null && <p className="wi-empty">Loading work items…</p>}
          {rows !== null && visible.length === 0 && !shownError && <div className="wi-empty">
            <span role="status">{filtering ? 'No matching work items.'
              : group === 'done' ? 'No completed work items.' : group === 'closed' ? 'No closed work items.'
                : tab === 'GITHUB' || tab === 'GITLAB' ? 'No open issues.' : tab === 'JIRA' ? 'No open Jira tickets.' : 'No open work items.'}</span>
            {filtering && pane?.kind !== 'new' && <Button type="button" size="sm" variant="outline" onClick={clear}>Clear filters</Button>}
          </div>}
          {listedDrafts.map(draft => <DraftRow key={draft.id} draft={draft} repository={workspaces.filter(value => value.id === draft.owner).map(repositoryOf)[0]}
            selected={openedDraft?.id === draft.id} onPick={() => setPane({ kind: 'new', id: draft.id })} />)}
          {visible.map(entry => entry.kind === 'issue'
            ? <IssueRow key={`${entry.issue.workspaceId}:${entry.issue.id}`} issue={entry.issue} repository={entry.issue.repository}
              labelColors={metadata[entry.issue.workspaceId]?.labels ?? {}} labelFilter={label} onFilterLabel={value => setLabel(current => current === value ? '' : value)}
              selected={reading(entry.issue)} onPick={() => openIssue(entry.issue)}
              actions={<IssueDevelopmentActions issue={entry.issue} changingEpic={changingEpic} onToggleEpic={() => requestEpic(entry.issue)}
                onStart={!availability.any ? undefined : () => setStarting(entry.issue)}
                onViewTask={link => { window.location.hash = workspaceAgentTaskRoute(link.workspaceId, link.taskId); }} />} />
            : <WorkRow key={entry.row.id} row={entry.row} selected={selectedRow?.id === entry.row.id || pane?.kind === 'issue' && entry.row.work === null
              && entry.row.reference?.kind === 'ISSUE' && entry.row.reference.key.toLowerCase() === `${pane.repository}#${pane.number}`.toLowerCase()}
              onPick={() => openRow(entry.row)} />)}
          {moreIn.length > 0 && <button type="button" className="issues-load-more" onClick={() => moreIn.forEach(loadMore)}>Load more issues</button>}
        </div>
      </section>
      {(pane !== null && pane.kind !== 'epic' || visible.length > 0) && <section className="wi-detail" aria-label="Work item details">
        {openedDraft !== null
          ? <NewWork key={openedDraft.id} draft={openedDraft} workspaces={workspaces} epics={epics} jiraConnected={jiraConnected} onBack={() => setPane(null)}
            onClose={kept => { setPane(kept === null ? null : { kind: 'row', id: kept }); newButton.current?.focus(); }}
            onCreated={async id => {
              await reload();
              setPane(now => now?.kind === 'new' && now.id === openedDraft.id ? { kind: 'row', id } : now);
            }} />
          : pane?.kind === 'issue'
            ? <WorkspaceIssuesScreen key={`${pane.workspaceId}#${pane.number}`} workspaceId={pane.workspaceId} repository={pane.repository} initialIssueNumber={pane.number}
              onChanged={() => { void reread(); }} synced={syncs}
              onViewTask={link => { window.location.hash = workspaceAgentTaskRoute(link.workspaceId, link.taskId); }} />
            : selectedRow?.work != null && ownerOf !== null
              ? <LocalWorkItems key={selectedRow.work.id} workspace={ownerOf} zoomedItemId={selectedRow.work.id} />
              : <p className="wi-empty">No work item selected.</p>}
      </section>}
    </div>}
    {pane?.kind === 'epic' && epicHome !== undefined && <CreateEpicDialog workspaceId={epicHome} marked={new Set(epics.map(row => row.id))} jiraConnected={jiraConnected}
      onClose={() => { setPane(null); newButton.current?.focus(); }}
      onCreated={created => { void reload().then(() => setPane(created.kind === 'local' ? { kind: 'row', id: created.itemId } : null), () => {}); }} />}
    {starting && <IssueStartDialog workspaceId={starting.workspaceId} repository={starting.repository} number={starting.number} title={starting.title} onCancel={() => setStarting(null)} />}
    {unmarkEpic.dialog}
  </div>;
}

/** New work not created yet, over the list until it is. */
function DraftRow({ draft, repository, selected, onPick }: { draft: NewWorkDraft; repository: string | undefined; selected: boolean; onPick: () => void }) {
  const name = draftName(draft);
  return <ListCard selected={selected} onPick={onPick} openLabel={`Open the draft ${name}`} tone="quiet" state={<SquarePen size={16} />} title={name}
    meta={<>{repository !== undefined && <><Avatar login={repository.split('/')[0]} size={16} /><span className="pull-row__meta-name" title={repository}>{repository}</span><span>·</span></>}
      <span>{draft.answering !== null ? 'Agent is writing' : 'Draft'}</span></>} />;
}

/** Work drawn with the issue card's frame: its icon, title and key, where it lives, its state and its linked progress. */
function WorkRow({ row, selected, onPick }: { row: UnifiedWorkItem; selected: boolean; onPick: () => void }) {
  const progress = linked(row);
  const place = where(row);
  const issue = row.source !== 'LOCAL' && row.source !== 'JIRA';
  return <ListCard selected={selected} onPick={onPick} openLabel={`Open ${row.title || keyOf(row)}`}
    tone={row.source === 'JIRA' ? 'info' : issue ? undefined : 'quiet'}
    state={row.work?.isEpic ? <Layers size={16} /> : row.source === 'LOCAL' ? <LockKeyhole size={16} /> : <SourceIcon source={row.source === 'JIRA' ? 'jira' : 'issue'} size={16} />}
    title={<>{row.title || keyOf(row)} {row.source !== 'LOCAL' && <small>{keyOf(row)}</small>}</>}
    meta={<>
      {place !== null && <>{row.repositories?.length === 1 && <Avatar login={place.split('/')[0] ?? place} size={16} />}
        <span className="pull-row__meta-name" title={place}>{place}</span><span>·</span></>}
      {row.work?.isEpic && <><span>Epic</span><span>·</span></>}
      <span>{row.work && row.source === 'LOCAL' ? STATES[row.work.state] : row.status}</span>
      {progress.total > 0 && <><span>·</span><span className={progress.done === progress.total ? 'is-done' : ''}>Linked {progress.done}/{progress.total}</span></>}
      <span>·</span>
      <span className="pull-row__meta-time">{relativeTime(row.updatedAt)}</span>
    </>} />;
}
