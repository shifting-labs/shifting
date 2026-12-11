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
import { useEffect, useLayoutEffect, useRef, useState, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import {
  Activity, Bot, ChevronDown, ChevronLeft, ChevronRight, ChevronsUpDown, CircleDot, CircleUser, Gauge, Globe, KeyRound,
  Keyboard, LayoutGrid, ListChecks, ListFilter, PanelLeft, ScrollText, Search, Settings, SquareCheck,
  Pin, Plug, Server, Smartphone, Sparkles, Sun, Tags, ToggleRight, TriangleAlert, X,
} from 'lucide-react';
import { JiraIcon } from '@shifting/jira/renderer';
import { GoogleMark } from '@shifting/google/renderer';
import { SlackMark } from './slack/SlackMark';
import RepoAvatar, { HostMark, shortWorkspaceName } from './RepoAvatar';
import type { RecentRowDto, WorkspaceDto } from './types';
import { FocusSection, useFocusRows } from './recent/FocusList';
import { matchesFilter, pullKey, shownAbove } from './recent/focus';
import { useRemovedRows } from './recent/removedRows';
import { removedFromRunning, runningBranches, standsForPullRequest, taskTree, type RunningTask } from './agents/runningTaskModel';
import { StoredPullRequestIcon } from './pulls/PullRequestStateIcon';
import {
  SETTINGS_ENTRIES,
  SETTINGS_GROUPS,
  type SettingsSection,
  matchesSearch,
} from './settings/routes';
import { workspaceRoute } from './workspaces/model';
import { openPinned, usePinnedItems } from './home/pinned';
import { PinnedTaskBranch, pinIsWorking, pinItems, RunningTaskList, useAllRunningTasks, useRunningTasks } from './agents/RunningTasks';
import { NavRow, type NavRowProps } from './NavRow';
import { linkItems, storedPullUrl } from './WorkRowMenu';
import Avatar from './Avatar';
import { useUserProfile } from './settings/ProfilePage';

/** What the sidebar needs to be the settings window's nav. Absent on every other page. */
export type SettingsNav = {
  section: SettingsSection;
  /** A GitHub sign-in exists, so your row may read your GitHub profile; a GitLab-only setup never asks GitHub. */
  github: boolean;
  workspaces: WorkspaceDto[];
  workspaceId: string | null;
  onSection: (section: SettingsSection) => void;
  onWorkspace: (workspaceId: string) => void;
  onExit: () => void;
};

const SETTINGS_ICONS: Record<SettingsSection, ReactNode> = {
  profile: <CircleUser size={16} aria-hidden="true" />,
  usage: <Gauge size={16} aria-hidden="true" />,
  resources: <Activity size={16} aria-hidden="true" />,
  general: <Settings size={16} aria-hidden="true" />,
  'remote-access': <Smartphone size={16} aria-hidden="true" />,
  'remote-server': <Server size={16} aria-hidden="true" />,
  appearance: <Sun size={16} aria-hidden="true" />,
  browser: <Globe size={16} aria-hidden="true" />,
  shortcuts: <Keyboard size={16} aria-hidden="true" />,
  models: <Sparkles size={16} aria-hidden="true" />,
  workflow: <ListChecks size={16} aria-hidden="true" />,
  features: <ToggleRight size={16} aria-hidden="true" />,
  mcp: <Plug size={16} aria-hidden="true" />,
  rules: <ScrollText size={16} aria-hidden="true" />,
  jira: <JiraIcon size={16} />,
  slack: <SlackMark size={16} />,
  google: <GoogleMark size={16} />,
  gitlab: <HostMark gitlab size={16} />,
  github: <HostMark gitlab={false} size={16} />,
  'ws-repository': <Tags size={16} aria-hidden="true" />,
  'ws-agents': <Bot size={16} aria-hidden="true" />,
  'ws-account': <KeyRound size={16} aria-hidden="true" />,
  'ws-advanced': <TriangleAlert size={16} aria-hidden="true" />,
};

/** The window buttons: in the window row, and in onboarding's sidebar. Linux's title bar has its own, so `has-title-bar` hides these. */
export function WindowControls() {
  return (
    <div className="app-sidebar__lights" aria-label="Window controls">
      <button type="button" aria-label="Close" onClick={() => { void window.bridge.controlWindow('close'); }}>
        <svg viewBox="0 0 12 12" aria-hidden="true"><path d="M3.5 3.5l5 5m0-5l-5 5" stroke="currentColor" strokeWidth="1.3" /></svg>
      </button>
      <button type="button" aria-label="Minimize" onClick={() => { void window.bridge.controlWindow('minimize'); }}>
        <svg viewBox="0 0 12 12" aria-hidden="true"><path d="M2.5 6h7" stroke="currentColor" strokeWidth="1.3" /></svg>
      </button>
      <button type="button" aria-label="Full screen" onClick={() => { void window.bridge.controlWindow('zoom'); }}>
        <svg viewBox="0 0 12 12" aria-hidden="true"><path d="M3.3 3.3h3.9L3.3 7.2zM8.7 8.7H4.8l3.9-3.9z" fill="currentColor" /></svg>
      </button>
    </div>
  );
}

/** The window's own row at its top-left, outside both columns, so nothing in it moves when the work list hides. */
export function WindowBar({ fullScreen, settings = false, folded, onToggleWorkList, canGoBack, canGoForward, onBack, onForward }: {
  /** Full screen leaves the window buttons to macOS, which shows them with the menu bar when the pointer reaches the top. */
  fullScreen: boolean;
  /** In settings the list column is settings' own nav, so the button names that instead. */
  settings?: boolean;
  /** Whether the work list is hidden (in settings: whether settings' own nav is). */
  folded: boolean;
  onToggleWorkList: () => void;
  canGoBack: boolean;
  canGoForward: boolean;
  onBack: () => void;
  onForward: () => void;
}) {
  return (
    <div className="window-bar">
      {!fullScreen && <WindowControls />}
      <WorkListToggle hidden={folded} settings={settings} onToggle={onToggleWorkList} />
      <div className="app-sidebar__history" role="group" aria-label="View history">
        <button type="button" aria-label="Back" title="Back (⌘[)" disabled={!canGoBack} onClick={onBack}><ChevronLeft aria-hidden="true" /></button>
        <button type="button" aria-label="Forward" title="Forward (⌘])" disabled={!canGoForward} onClick={onForward}><ChevronRight aria-hidden="true" /></button>
      </div>
    </div>
  );
}

/** `work` is All my work, which opens from Home and keeps Home marked in the sidebar. */
export type AppPage = 'home' | 'work' | 'work-items' | 'recent' | 'calendar' | 'pulls' | 'workspaces' | 'teams' | 'jira' | 'gmail' | 'slack' | 'settings' | 'assistant';



export default function AppSidebar({
  workspace,
  onOpenRecent,
  pane: sidebar,
  settings,
}: {
  workspace: WorkspaceDto | null;
  onOpenRecent: (row: RecentRowDto) => void;
  /** The list's width, which App also uses to place a web page beside it. */
  pane: { width: number; resizing: boolean; startResize: (event: ReactMouseEvent) => void };
  /** Present only while settings is open, when the sidebar becomes its category nav. */
  settings?: SettingsNav;
}) {
  const [query, setQuery] = useState('');
  const [pickerOpen, setPickerOpen] = useState(false);
  const me = useUserProfile(settings?.github === true);
  const [pinsExpanded, setPinsExpanded] = useState(true);
  const pinnedItems = usePinnedItems();
  const runningTasks = useRunningTasks();
  const allRunningTasks = useAllRunningTasks();
  // Typing narrows every section to rows that hold each word, in their title, number or repository.
  const [filter, setFilter] = useState('');
  const shownPins = pinnedItems.filter(item => matchesFilter(filter, item.title, item.reference, 'repo' in item.target ? item.target.repo : null));
  const shownTasks = runningTasks.filter(task => matchesFilter(filter, task.title, task.repository, task.pullRequestNumber));
  // What Running lists, so Focus leaves it out: a finished task's pull request is Focus's to show.
  const listed = runningBranches(taskTree(runningTasks)).flatMap(function all(node): RunningTask[] { return [node.task, ...node.children.flatMap(all)]; });
  const runningIds = new Set(listed.map(task => task.id));
  const runningPulls = new Set(listed.filter(standsForPullRequest).map(task => pullKey(task.repository, task.pullRequestNumber)));
  const { focus, retiring, now } = useFocusRows(workspace?.id ?? null,
    row => shownAbove(row, pinnedItems, runningIds, runningPulls) || !matchesFilter(filter, row.title, row.number, row.repo));
  // Running leaves out a task with a row elsewhere: a pinned task or review, a task listed as a pinned pull request, and a finished review or
  // CI fix of a pull request with a row of its own, whose page holds its work. It also leaves out a finished row the user removed.
  const removed = useRemovedRows();
  const pinnedPulls = new Set(pinnedItems.flatMap(({ target }) => target.kind === 'pull' ? [pullKey(target.repo, target.number)] : []));
  const pullRows = new Set([...pinnedPulls, ...runningPulls, ...[...focus, ...retiring].flatMap(({ row }) =>
    row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? [pullKey(row.repo, row.number)] : [])]);
  const onRow = (task: RunningTask, pulls: ReadonlySet<string>) => task.pullRequestNumber !== null && pulls.has(pullKey(task.repository, task.pullRequestNumber));
  const leftOut = new Set(runningTasks.filter(task => pinnedItems.some(({ target }) => target.kind === 'task' ? target.taskId === task.id
    : target.kind === 'review' && task.kind === 'REVIEW' && target.reviewId === task.targetId)
    || standsForPullRequest(task) && onRow(task, pinnedPulls)
    || (task.kind === 'REVIEW' || task.kind === 'CI_FIX') && task.status === 'COMPLETED' && onRow(task, pullRows)
    || removedFromRunning(task, removed)).map(task => task.id));
  const found = shownPins.length + shownTasks.filter(task => runningIds.has(task.id) && !leftOut.has(task.id)).length + focus.length + retiring.length;
  const pickerMenu = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    if (pickerOpen) pickerMenu.current?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }, [pickerOpen]);

  const row = ({ key, ...props }: NavRowProps & { key: string }) => <NavRow key={key} {...props} />;

  const settingsBody = settings === undefined ? null : (() => {
    const visible = SETTINGS_ENTRIES.filter(entry => matchesSearch(entry, query));
    const picked = settings.workspaces.find(candidate => candidate.id === settings.workspaceId)
      ?? settings.workspaces[0]
      ?? null;
    return (
      <>
        {row({
          key: 'back',
          label: 'Back to app',
          icon: <ChevronLeft size={16} aria-hidden="true" />,
          active: false,
          onClick: settings.onExit,
        })}
        <div className="app-sidebar__search">
          <Search size={14} aria-hidden="true" />
          <input
            value={query}
            placeholder="Search"
            aria-label="Search account and settings"
            onChange={event => setQuery(event.target.value)}
          />
        </div>
        <nav className="app-sidebar__nav app-sidebar__nav--scroll" aria-label="Settings navigation">
          {SETTINGS_GROUPS.map(group => {
            const entries = visible.filter(entry => entry.group === group);
            if (entries.length === 0) return null;
            return (
              <div key={group}>
                {group !== 'Account' && <div className="app-sidebar__brand">{group}</div>}
                {group === 'Workspace' && (
                  <div className="app-sidebar__picker">
                    <button
                      type="button"
                      className="setw-ws-button"
                      aria-label="Workspace being edited"
                      aria-expanded={pickerOpen}
                      disabled={settings.workspaces.length === 0}
                      onClick={() => setPickerOpen(open => !open)}
                    >
                      {picked === null
                        ? <span className="setw-avatar" aria-hidden="true">?</span>
                        : <RepoAvatar github={picked.hostingServer.provider !== 'GITLAB'} owner={picked.selectedOwner} repo={picked.selectedRepo} size={19} />}
                      <span className="setw-ws-name">
                        {picked === null ? 'No workspace' : `${picked.selectedOwner}/${picked.selectedRepo}`}
                      </span>
                      <ChevronDown size={12} aria-hidden="true" />
                    </button>
                    {pickerOpen && (
                      <div className="setw-menu is-left is-full" role="listbox" ref={pickerMenu}>
                        {settings.workspaces.map(candidate => (
                          <button
                            type="button"
                            key={candidate.id}
                            role="option"
                            aria-selected={candidate.id === picked?.id}
                            className="setw-menu-item"
                            onClick={() => { setPickerOpen(false); settings.onWorkspace(candidate.id); }}
                          >
                            <RepoAvatar github={candidate.hostingServer.provider !== 'GITLAB'} owner={candidate.selectedOwner} repo={candidate.selectedRepo} size={19} />
                            <span className="setw-menu-label">{candidate.selectedOwner}/{candidate.selectedRepo}</span>
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                )}
                {entries.map(entry => entry.section === 'profile' ? (
                  // You head the list: your photo and name open Profile.
                  <button key="profile" type="button" className={`app-sidebar__item app-sidebar__me${settings.section === 'profile' ? ' is-active' : ''}`}
                    aria-label={me === null ? 'Profile' : `${me.name ?? me.login}, profile`} aria-current={settings.section === 'profile' ? 'page' : undefined}
                    onClick={() => settings.onSection('profile')}>
                    <span aria-hidden="true">{me === null ? <CircleUser size={16} /> : <Avatar login={me.login} avatarUrl={me.avatarUrl} size={28} />}</span>
                    <span className="app-sidebar__me-text">
                      <span className="app-sidebar__label">{me === null ? 'Profile' : me.name ?? me.login}</span>
                      <span className="app-sidebar__me-sub">{me === null ? 'On this Mac' : `@${me.login} · on this Mac`}</span>
                    </span>
                  </button>
                ) : row({
                  key: entry.section,
                  label: entry.label,
                  icon: SETTINGS_ICONS[entry.section],
                  active: entry.section === settings.section,
                  onClick: () => settings.onSection(entry.section),
                }))}
              </div>
            );
          })}
          {visible.length === 0 && (
            <div className="app-sidebar__empty">Nothing matches “{query}”.</div>
          )}
        </nav>
      </>
    );
  })();

  return (
    <aside
      className={`app-sidebar${sidebar.resizing ? ' is-resizing' : ''}`}
      style={{ width: sidebar.width, flexBasis: sidebar.width }}
    >
      {/* The window row sits over this band. */}
      <div className="app-sidebar__traffic" />
      {settingsBody !== null ? settingsBody : <>
      {workspace !== null && <div className="app-sidebar__head"><WorkspaceSwitcher workspace={workspace} /></div>}
      <div className="app-sidebar__search work-filter">
        <ListFilter size={14} aria-hidden="true" />
        <input value={filter} placeholder="Filter" aria-label="Filter your work" onChange={event => setFilter(event.target.value)}
          onKeyDown={event => { if (event.key === 'Escape' && filter !== '') { event.preventDefault(); setFilter(''); } }} />
        {filter !== '' && <>
          <span className="work-filter__count" aria-label={`${found} found`}>{found}</span>
          <button type="button" className="work-filter__clear" aria-label="Clear filter" onClick={() => setFilter('')}><X size={14} aria-hidden="true" /></button>
        </>}
      </div>
      <div className="app-sidebar__task-sections">
      {/* Pinned always heads the list, so there is a known place for pins; a filter hides it when no pin matches. */}
      {(shownPins.length > 0 || filter === '') && <section className="app-sidebar__pinned" aria-label="Pinned">
        <button type="button" className="app-sidebar__pinned-heading" aria-label="Pinned items"
          aria-expanded={pinsExpanded} aria-controls="pinned-items" onClick={() => setPinsExpanded(value => !value)}>
          <Pin size={14} aria-hidden="true" />
          <span className="app-sidebar__label">Pinned</span>
          {pinsExpanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
        </button>
        {pinsExpanded && <nav id="pinned-items" className="app-sidebar__nav app-sidebar__pinned-list" aria-label="Pinned navigation">
          {pinnedItems.length === 0 && <p className="app-sidebar__pinned-empty">Pin a row from its menu to keep it here.</p>}
          {shownPins.map(item => {
            // A pinned task the read knows draws as a Working row, with the tasks split from it under it.
            const facts = item.target.kind === 'task' ? allRunningTasks.find(task => item.target.kind === 'task' && task.id === item.target.taskId) : undefined;
            if (facts !== undefined) return <PinnedTaskBranch key={item.key} pinned={facts} tasks={runningTasks} />;
            const { target } = item;
            return row({
              key: item.key,
              label: item.title,
              title: item.reference ? `${item.reference} · ${item.title}` : item.title,
              icon: target.kind === 'pull' ? <StoredPullRequestIcon repo={target.repo} number={target.number} workspaceId={target.workspaceId} size={16} /> : target.kind === 'jira' ? <JiraIcon size={16} />
                : target.kind === 'task' || target.kind === 'review' ? <SquareCheck size={16} /> : <CircleDot size={16} />,
              active: false,
              working: pinIsWorking(target, runningTasks),
              menu: [...pinItems(item, true), ...target.kind === 'pull' ? linkItems('GitHub', storedPullUrl(target.repo, target.number, target.workspaceId)) : []],
              onClick: () => openPinned(item),
            });
          })}
        </nav>}
      </section>}
      <RunningTaskList tasks={shownTasks} leftOut={leftOut} />
      <FocusSection label="Focus" items={focus} now={now} filtering={filter !== ''} onOpenRow={onOpenRecent} />
      <FocusSection label="Retiring" items={retiring} now={now} onOpenRow={onOpenRecent} />
      {filter !== '' && found === 0 && <div className="app-sidebar__empty">Nothing matches “{filter}”.</div>}
      </div>
      </>}
      <div
        className="app-sidebar__resize"
        role="separator"
        aria-label="Resize sidebar"
        aria-orientation="vertical"
        title="Drag to resize"
        onMouseDown={sidebar.startResize}
      />
    </aside>
  );
}

/** The open workspace's name; it opens a list of the others and the Workspaces page. */
function WorkspaceSwitcher({ workspace }: { workspace: WorkspaceDto }) {
  const [open, setOpen] = useState(false);
  const [all, setAll] = useState<WorkspaceDto[] | null>(null);
  useEffect(() => {
    if (!open) return;
    let live = true;
    window.bridge.listWorkspaces().then(list => { if (live) setAll(list); }).catch(() => { if (live) setAll(null); });
    return () => { live = false; };
  }, [open]);
  const go = (hash: string) => { setOpen(false); window.location.hash = hash; };
  return (
    <div className="app-sidebar__picker app-sidebar__switcher"
      onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setOpen(false); }}
      onKeyDown={event => { if (event.key === 'Escape') setOpen(false); }}>
      <button type="button" className="app-sidebar__ws-head" aria-haspopup="listbox" aria-expanded={open}
        aria-label={`${workspace.name}, switch workspace`} title={workspace.localRepositoryPath} onClick={() => setOpen(value => !value)}>
        <HostMark className="app-sidebar__label" gitlab={workspace.hostingServer.provider === 'GITLAB'} />
        <RepoAvatar github={workspace.hostingServer.provider !== 'GITLAB'} owner={workspace.monitoredOwner} repo={workspace.monitoredRepo} size={18} />
        <span className="app-sidebar__ws-name app-sidebar__label" title={workspace.name}>{shortWorkspaceName(workspace.name)}</span>
        <ChevronsUpDown className="app-sidebar__fold" size={14} aria-hidden="true" />
      </button>
      {open && (
        <div className="setw-menu is-left is-full" role="listbox" aria-label="Workspaces">
          {(all ?? [workspace]).map(candidate => (
            <button type="button" key={candidate.id} role="option" aria-selected={candidate.id === workspace.id} className="setw-menu-item"
              onClick={() => go(workspaceRoute(candidate.id))}>
              <RepoAvatar github={candidate.hostingServer.provider !== 'GITLAB'} owner={candidate.monitoredOwner} repo={candidate.monitoredRepo} size={19} />
              <span className="setw-menu-label">{candidate.name}</span>
            </button>
          ))}
          <button type="button" role="option" aria-selected={false} className="setw-menu-item" onClick={() => go('#/workspaces')}>
            <LayoutGrid size={16} aria-hidden="true" />
            <span className="setw-menu-label">All workspaces</span>
          </button>
        </div>
      )}
    </div>
  );
}

/** Hides the work list or brings it back; while it is hidden, a dot says a task waits for you. */
function WorkListToggle({ hidden, settings, onToggle }: { hidden: boolean; settings: boolean; onToggle: () => void }) {
  const waiting = useRunningTasks().filter(task => task.status === 'WAITING' || task.status === 'BLOCKED').length;
  const list = settings ? 'the settings list' : 'your work';
  const label = `${hidden ? 'Show' : 'Hide'} ${list}${hidden && waiting > 0 ? `, ${waiting} need you` : ''}`;
  return (
    <button type="button" className="app-sidebar__toggle work-toggle" aria-label={label} title={`${label} (⌃⌘S)`} onClick={onToggle}>
      <PanelLeft aria-hidden="true" />
      {hidden && waiting > 0 && <span className="work-toggle__dot" aria-hidden="true" />}
    </button>
  );
}
