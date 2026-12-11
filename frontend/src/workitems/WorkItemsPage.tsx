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
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ArrowUp, ChevronDown, ExternalLink, Layers, ListFilter, LockKeyhole, Plus, Search, Sparkles } from 'lucide-react';
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { anyJiraConnected } from '../jira/contracts';
import MarkdownBody from '../pulls/MarkdownBody';
import type { WorkspaceDto } from '../types';
import { GOALS_CHANGED } from './changes';
import { workItemRoute, type HostingProviderName, type UnifiedWorkItem, type UnifiedWorkItemPage, type WorkItemDto } from './contracts';
import { KIND_LABELS } from './model';
import { workspaceRoute } from '../workspaces/model';
import { appendNew, nearListEnd } from '../workspaces/WorkspaceIssuesScreen';
import { CloseRuleCard, LinkedWork } from './LinkedWork';
import { LocalWorkItems } from './WorkItemsScreen';
import NewWork, { type Destination } from './NewWork';
import '../css/issues.css';
import './work-items-page.css';

type Tab = 'ALL' | 'LOCAL' | 'GITHUB' | 'GITLAB' | 'JIRA';
type Group = 'open' | 'done' | 'closed';
/** What the detail pane shows: a row, a new item's form, or the agent drafting one from words. */
type Pane = { kind: 'row'; id: string; ref?: string } | { kind: 'new'; destination: Destination; words?: string } | null;

const PROVIDER: Record<HostingProviderName, string> = { GITHUB: 'GitHub', GITLAB: 'GitLab' };
const ISSUE_PAGE = 50;
const GROUPS: [Group, string][] = [['open', 'Open'], ['done', 'Done'], ['closed', 'Closed']];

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

/**
 * Work items in one list: local work, GitHub and GitLab issues, and Jira tickets. In a workspace (`workspace` set) the issue and Jira tabs show
 * those sources' own pages, `issues` and `jira`; on Home every tab is this list, across every repository.
 */
export default function WorkItemsPage({ workspace, issues, jira }: { workspace: WorkspaceDto | null; issues?: ReactNode; jira?: ReactNode }) {
  const [rows, setRows] = useState<UnifiedWorkItem[] | null>(null);
  const [workspaces, setWorkspaces] = useState<WorkspaceDto[]>(workspace ? [workspace] : []);
  const [tab, setTabState] = useState<Tab>(() => workspace ? routeTab(workspace) : 'ALL');
  const [group, setGroup] = useState<Group>('open');
  const [query, setQuery] = useState('');
  const [filters, setFilters] = useState(false);
  const [epic, setEpic] = useState('');
  const [kind, setKind] = useState('');
  const [repository, setRepository] = useState('');
  const [pane, setPane] = useState<Pane>(null);
  const [menu, setMenu] = useState(false);
  const [words, setWords] = useState('');
  const [destination, setDestination] = useState<Destination>('LOCAL');
  const [error, setError] = useState<string | null>(null);
  const [jiraConnected, setJiraConnected] = useState(false);
  // On Home an issue tab pages every watched repository's stored open issues, as a repository's own issue tab pages its own.
  const [issuePages, setIssuePages] = useState<Partial<Record<HostingProviderName, UnifiedWorkItemPage>>>({});
  const loadingIssues = useRef(false);
  const composer = useRef<HTMLTextAreaElement>(null);
  // A repository's own open issues can run to thousands; its issue tab pages them, so this list holds the work and what it tracks.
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
      setTabState(routeTab(workspace));
      const query = new URLSearchParams(window.location.hash.split('?')[1] ?? '');
      const work = query.get('work');
      if (query.get('new') === 'issue') setPane({ kind: 'new', destination: workspace.hostingServer.provider });
      else if (work === 'new') setPane({ kind: 'new', destination: 'LOCAL' });
      else if (work) setPane({ kind: 'row', id: work });
    };
    read();
    window.addEventListener('hashchange', read);
    return () => window.removeEventListener('hashchange', read);
  }, [workspace]);
  const setTab = (value: Tab) => {
    if (workspace === null) { setTabState(value); return; }
    window.location.hash = value === 'LOCAL' ? workItemRoute(workspace.id) : value === 'JIRA' ? workspaceRoute(workspace.id, 'jira')
      : value === 'ALL' ? workspaceRoute(workspace.id, 'issues') : `${workspaceRoute(workspace.id, 'issues')}?source=issues`;
  };

  const providers = useMemo(() => [...new Set(workspaces.map(value => value.hostingServer.provider))].sort(), [workspaces]);
  useEffect(() => {
    if (workspace !== null) return;
    let active = true;
    for (const provider of providers) {
      void window.bridge.listEveryIssue(provider, 0, ISSUE_PAGE).then(first => { if (active) setIssuePages(current => ({ ...current, [provider]: first })); },
        cause => { if (active) setError(errorMessage(cause)); });
    }
    return () => { active = false; };
  }, [workspace, providers]);
  const loadMoreIssues = (provider: HostingProviderName) => {
    const loaded = issuePages[provider];
    if (!loaded?.hasMore || loadingIssues.current) return;
    loadingIssues.current = true;
    void window.bridge.listEveryIssue(provider, loaded.page + 1, ISSUE_PAGE).then(next => setIssuePages(current => current[provider] !== loaded ? current
      : { ...current, [provider]: { ...next, items: appendNew(loaded.items, next.items) } }),
    cause => setError(errorMessage(cause))).finally(() => { loadingIssues.current = false; });
  };
  // Jira shows once an account is connected; a link straight to a workspace's Jira page still opens it.
  const tabs: [Tab, string][] = [['ALL', 'All'], ['LOCAL', 'Local'], ...providers.map(value => [value, PROVIDER[value]] as [Tab, string]),
    ...(jiraConnected || tab === 'JIRA' ? [['JIRA', 'Jira'] as [Tab, string]] : [])];
  // In a workspace the issue and Jira tabs are those sources' own pages, which count and page their items themselves.
  const hasOwnPage = (value: Tab) => (value === 'GITHUB' || value === 'GITLAB') && issues !== undefined || value === 'JIRA' && jira !== undefined;
  const own = hasOwnPage(tab) ? tab === 'JIRA' ? jira : issues : null;
  const text = query.trim().toLowerCase();
  const filtering = text !== '' || epic !== '' || kind !== '' || repository !== '';
  const issueTab = (value: Tab) => workspace === null && (value === 'GITHUB' || value === 'GITLAB') ? value : null;
  const pagesOf = (value: Tab) => { const provider = issueTab(value); return provider === null ? undefined : issuePages[provider]; };
  const issueProvider = issueTab(tab);
  const issuePage = pagesOf(tab);
  // Only an issue tab lists its loaded pages; an issue that work tracks is already listed, as that work.
  const tracked = new Set((rows ?? []).map(row => row.reference?.key));
  const listedFor = (value: Tab) => {
    const pages = pagesOf(value);
    return pages === undefined ? rows ?? []
      : [...(rows ?? []), ...pages.items.filter(item => !tracked.has(item.reference?.key))].sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt));
  };
  const listed = listedFor(tab);
  const shown = (value: Tab) => listedFor(value).filter(row => `${row.title} ${keyOf(row)} ${(row.repositories ?? []).join(' ')}`.toLowerCase().includes(text)
    && (epic === '' || row.work?.epicId === epic) && (kind === '' || row.work?.kind === kind)
    && (repository === '' || (row.repositories ?? []).includes(repository))
    && groupOf(row) === group && (value === 'ALL' || tabOf(row) === value));
  // Unfiltered, an issue tab on Home counts every stored open issue, not only the pages loaded.
  const count = (value: Tab) => group === 'open' && !filtering && pagesOf(value) !== undefined ? pagesOf(value)?.totalItems ?? 0 : shown(value).length;
  const visible = shown(tab);
  const epics = (rows ?? []).filter(row => row.work?.isEpic || row.reference !== null && (rows ?? []).some(other => other.work?.epicId === row.id));
  const repositories = [...new Set(listed.flatMap(row => row.repositories ?? []))].sort();
  // An issue or ticket that became work on its first link is listed under its work's id since; its key still finds it.
  const selected = pane?.kind === 'row' ? listed.find(row => row.id === pane.id)
    ?? listed.find(row => pane.ref !== undefined && row.reference?.key === pane.ref) ?? null : null;
  const ownerOf = workspaces.find(value => value.id === selected?.work?.workspaceId) ?? null;
  const create = (value: Destination, from?: string) => { setPane({ kind: 'new', destination: value, ...(from ? { words: from } : {}) }); setMenu(false); };
  return <div className="wi-page">
    <header className="wi-head">
      <h1>Work items</h1>
      <span className="wi-muted">{workspace ? 'This repository' : 'All repositories'}</span>
      <span className="wi-spacer" />
      {own === null && <label className="wi-search"><Search size={16} aria-hidden="true" />
        <input type="search" aria-label="Search work items" placeholder="Search titles, keys and repositories" value={query} onChange={event => setQuery(event.target.value)} /></label>}
      <div className="wi-new">
        <Button size="sm" type="button" aria-haspopup="menu" aria-expanded={menu} onClick={() => setMenu(!menu)}><Plus size={16} aria-hidden="true" />New<ChevronDown size={16} aria-hidden="true" /></Button>
        {menu && <div role="menu" className="wi-menu" aria-label="New">
          <button type="button" role="menuitem" onClick={() => { setMenu(false); setTab(tab === 'GITHUB' || tab === 'GITLAB' || tab === 'JIRA' ? 'ALL' : tab); composer.current?.focus(); }}>
            <Sparkles size={16} aria-hidden="true" className="wi-ai" />Describe it to the agent</button>
          <hr />
          {providers.map(value => <button key={value} type="button" role="menuitem" onClick={() => create(value === 'GITLAB' ? 'GITLAB' : 'GITHUB')}>
            <SourceIcon source="issue" size={16} />{PROVIDER[value]} issue{workspace && <small>{workspace.monitoredOwner}/{workspace.monitoredRepo}</small>}</button>)}
          {jiraConnected && <button type="button" role="menuitem" onClick={() => create('JIRA')}><SourceIcon source="jira" size={16} />Jira ticket</button>}
          <button type="button" role="menuitem" onClick={() => create('LOCAL')}><LockKeyhole size={16} aria-hidden="true" />Local work item</button>
          <button type="button" role="menuitem" onClick={() => create('EPIC')}><Layers size={16} aria-hidden="true" />Epic<small>Local, kept in Shifting</small></button>
        </div>}
      </div>
    </header>
    <div className="wi-tabs" role="tablist" aria-label="Source">
      {tabs.map(([value, label]) => <button key={value} type="button" role="tab" aria-selected={tab === value} onClick={() => setTab(value)}>
        {label}{rows !== null && !hasOwnPage(value) && <span className="wi-count">{count(value)}</span>}
      </button>)}
      <span className="wi-spacer" />
      {own === null && <>
        <select className="wi-select is-quiet" aria-label="State" value={group} onChange={event => setGroup(event.target.value as Group)}>
          {GROUPS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <Button variant="ghost" size="icon-sm" type="button" aria-label="More filters" aria-expanded={filters} onClick={() => setFilters(!filters)}><ListFilter size={16} aria-hidden="true" /></Button>
      </>}
    </div>
    {filters && own === null && <div className="wi-filters">
      <label>Epic<select className="wi-select" value={epic} onChange={event => setEpic(event.target.value)}>
        <option value="">Any</option>{epics.map(row => <option key={row.id} value={row.work?.isEpic ? `LOCAL:${row.id}` : row.id}>{row.title}</option>)}</select></label>
      <label>Kind<select className="wi-select" value={kind} onChange={event => setKind(event.target.value)}>
        <option value="">Any</option>{Object.entries(KIND_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
      {workspace === null && <label>Repository<select className="wi-select" value={repository} onChange={event => setRepository(event.target.value)}>
        <option value="">Any</option>{repositories.map(value => <option key={value} value={value}>{value}</option>)}</select></label>}
    </div>}
    {own ?? <div className="wi-body">
      <section className="wi-list" aria-label="Work items">
        {error && <p className="wi-error" role="alert">{error}</p>}
        <div className="wi-rows" onScroll={issueProvider !== null && issuePage?.hasMore ? event => { if (nearListEnd(event.currentTarget)) loadMoreIssues(issueProvider); } : undefined}>
          {rows === null && <p className="wi-empty">Loading work items…</p>}
          {rows !== null && visible.length === 0 && <p className="wi-empty">{filtering ? 'Nothing matches these filters.'
            : group !== 'open' ? `No ${group} work.` : issuePage !== undefined ? 'No open issues in your watched repositories.' : 'No open work. Describe some below, or choose New.'}</p>}
          {visible.map(row => {
            const progress = linked(row);
            return <button key={row.id} type="button" className="wi-item" aria-current={pane?.kind === 'row' && pane.id === row.id} onClick={() => setPane({ kind: 'row', id: row.id, ...(row.reference ? { ref: row.reference.key } : {}) })}>
              <span className="wi-tile">{row.work?.isEpic ? <Layers size={16} aria-hidden="true" /> : row.source === 'LOCAL' ? <LockKeyhole size={16} aria-hidden="true" />
                : <SourceIcon source={row.source === 'JIRA' ? 'jira' : 'issue'} size={16} />}</span>
              <span className="wi-item__text">
                <span>{row.title || keyOf(row)}</span>
                <span className="wi-meta">
                  <span className="wi-mono">{keyOf(row)}</span>
                  {where(row) !== null && <span>{where(row)}</span>}
                  {row.work?.isEpic && <span>Epic</span>}
                  {progress.total > 0 && <span className={progress.done === progress.total ? 'is-done' : ''}>Linked {progress.done}/{progress.total}</span>}
                  <span>{row.work && row.source === 'LOCAL' ? STATES[row.work.state] : row.status}</span>
                </span>
              </span>
            </button>;
          })}
          {issueProvider !== null && issuePage?.hasMore && group === 'open'
            && <button type="button" className="issues-load-more" onClick={() => loadMoreIssues(issueProvider)}>Load more issues</button>}
        </div>
        <form className="wi-composer" aria-label="Ask the agent to create work" onSubmit={event => { event.preventDefault(); if (words.trim()) { create(destination, words.trim()); setWords(''); } }}>
          <textarea ref={composer} rows={2} aria-label="Describe the work" placeholder="Describe the work. The agent drafts it, and nothing is created until you confirm."
            value={words} onChange={event => setWords(event.target.value)}
            onKeyDown={event => { if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} />
          <div className="wi-composer__foot">
            <Sparkles size={16} aria-hidden="true" className="wi-ai" />
            <select className="wi-select is-quiet" aria-label="Create in" value={destination} onChange={event => setDestination(event.target.value as Destination)}>
              <option value="LOCAL">Create in: Local</option>
              {providers.map(value => <option key={value} value={value}>Create in: {PROVIDER[value]} issue</option>)}
              {jiraConnected && <option value="JIRA">Create in: Jira</option>}
            </select>
            <span className="wi-spacer" />
            <Button size="icon-sm" type="submit" aria-label="Send" disabled={!words.trim()}><ArrowUp size={16} aria-hidden="true" /></Button>
          </div>
        </form>
      </section>
      <section className="wi-detail" aria-label="Work item details">
        {pane?.kind === 'new'
          ? <NewWork key={`${pane.destination}:${pane.words ?? ''}`} destination={pane.destination} words={pane.words} workspace={workspace} workspaces={workspaces}
            epics={epics} onClose={() => setPane(null)} onCreated={async id => { await reload(); setPane({ kind: 'row', id }); }} />
          : selected === null
            ? <p className="wi-empty">Pick a work item to see what it links and when it closes.</p>
            : selected.work !== null && ownerOf !== null
              ? <LocalWorkItems key={selected.work.id} workspace={ownerOf} zoomedItemId={selected.work.id} />
              : <SourceSummary row={selected} workspaces={workspaces} onChanged={reload} />}
      </section>
    </div>}
  </div>;
}

/** An issue or ticket that no work holds yet: what it says, and the links and close rule that make it work on first use. */
function SourceSummary({ row, workspaces, onChanged }: { row: UnifiedWorkItem; workspaces: WorkspaceDto[]; onChanged: () => Promise<void> }) {
  const reference = row.reference;
  if (reference === null || reference.kind === 'PULL_REQUEST' || reference.kind === 'TASK') return null;
  const kind = reference.kind;
  const open = () => {
    if (kind === 'JIRA') {
      const [connectionId, cloudId, issueId] = reference.key.split(':');
      zoomReference({ kind: 'jira', connectionId, cloudId, issueId });
    }
    else {
      const split = reference.key.lastIndexOf('#');
      zoomReference({ kind: 'issue', workspaceId: row.workspaceId ?? '', repo: reference.key.slice(0, split), number: Number(reference.key.slice(split + 1)) });
    }
  };
  // A ticket no workspace has yet joins the first one there is; linking a pull request elsewhere still works, as the work's links span repositories.
  const owner = row.workspaceId ?? workspaces[0]?.id ?? null;
  const adopt = async (): Promise<WorkItemDto> => {
    if (owner === null) throw new Error('Add a workspace first: work lives in one, even when it links pull requests in others.');
    return window.bridge.adoptWorkItem(owner, kind, reference.key);
  };
  return <div className="wi-summary">
    <div className="wi-summary__key">
      <SourceIcon source={kind === 'JIRA' ? 'jira' : 'issue'} size={16} />
      <span className="wi-mono">{keyOf(row)}</span><span>·</span><span>{row.status}</span>
      <span className="wi-spacer" />
      <Button variant="ghost" size="icon-sm" type="button" aria-label={`Open ${reference.label}`} title={`Open ${reference.label}`} onClick={open}><ExternalLink size={16} aria-hidden="true" /></Button>
    </div>
    <h2>{row.title}</h2>
    <div className="wi-chips">{(row.repositories ?? []).length === 0 ? <span className="wi-chip">No repository yet</span>
      : (row.repositories ?? []).map(value => <span key={value} className="wi-chip wi-mono">{value}</span>)}</div>
    <LinkedWork work={null} adopt={adopt} onChanged={onChanged} />
    <CloseRuleCard work={null} source={{ kind, label: reference.label }} adopt={adopt} onChanged={onChanged} />
    {row.description && <section className="wi-section" aria-label="Description">
      <header className="wi-section__head"><h3>Description</h3></header>
      <MarkdownBody body={row.description} repository={row.repositories?.[0] ?? ''} />
    </section>}
  </div>;
}
