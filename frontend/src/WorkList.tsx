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
import { useCallback, useEffect, useRef, useState, type KeyboardEvent, type MouseEvent } from 'react';
import { X } from 'lucide-react';
import { WorkNav, type WorkInput, type WorkItemData, type WorkStatusValue, type WorkTask } from '@shifting/ui/slate';
import { useDeleteTask } from './agents/DeleteTasksDialog';
import { markOpened, pinItems, pinOf, pullPin, refreshRunningTasks, renameTask, runningTaskRoute, taskMenuItems, useAllRunningTasks, useOpenedTasks,
  useRunningTasks, workingMenuItems } from './agents/RunningTasks';
import { removedFromRunning, standsForPullRequest, taskTree, tasksOnPull, unreadResult, type RunningTask, type TaskNode } from './agents/runningTaskModel';
import { noteWorkingAccess } from './agents/workingAccess';
import { errorMessage } from './errorMessage';
import { openPinned, usePinnedItems, type PinnedItem } from './home/pinned';
import { pullRequestState, useStoredPullRequest } from './pulls/PullRequestStateIcon';
import { focusMenu, useFocusRows } from './recent/FocusList';
import { matchesFilter, pullKey, shownAbove, taskIdOf, type FocusRow } from './recent/focus';
import { removeFromList, useRemovedRows } from './recent/removedRows';
import { archiveTask, markTaskGone } from './recent/taskFacts';
import type { PullRequestDto, RecentItemType, RecentRowDto, WorkspaceDto } from './types';
import { hostOf, linkItems, RenameField, RowMenu, storedPullUrl, type RowMenuItem } from './WorkRowMenu';
import { useRepositoryAvatar } from './RepoAvatar';
import { openFromWorkList } from './workListOpening';
import { workspaceAgentTaskRoute } from './workspaces/model';

type Mode = 'sections' | 'repo' | 'attention';
type Density = 'detailed' | 'compact';
type PullState = WorkItemData['state'];

const MODE_KEY = 'shifting.work-nav-mode';
// Settings' old row style lives on here: Single line reads as Compact, Full and Detailed as Detailed.
const DENSITY_KEY = 'shifting.sidebar-row-style';
const SECTIONS = [{ id: 'pinned', title: 'Pinned' }, { id: 'working', title: 'Working' }, { id: 'focus', title: 'Focus' }];
const TASK_KIND = { TASK: 'code', REVIEW: 'review', CI_FIX: 'fix', CHERRY_PICK: 'task' } as const satisfies Record<RunningTask['kind'], WorkTask['kind']>;
/** A task's part in the pull request it works on: its chip's name, and where the work it started came from. */
const ROLE = { TASK: 'Dev', REVIEW: 'Review', CI_FIX: 'CI fix', CHERRY_PICK: 'Backport' } as const satisfies Record<RunningTask['kind'], string>;
const ROW_KIND = { PULL_REQUEST: 'pr', ISSUE: 'issue', JIRA: 'jira', TASK: 'task', COMMIT: 'commit' } as const satisfies Record<RecentItemType, WorkItemData['kind']>;

function readView(key: string): string | null {
  try { return window.localStorage.getItem(key); }
  catch { return null; }
}

function saveView(key: string, value: string): void {
  try { window.localStorage.setItem(key, value); }
  catch { /* Storage is optional; the nav keeps the choice until it closes. */ }
}

/** Amber needs you, blue and red are a result you haven't opened, the spinner runs; a result you've seen shows nothing. */
function statusOf(task: RunningTask, opened: ReadonlyMap<string, number>, now: number): WorkStatusValue | null {
  if (task.status === 'RUNNING') return 'running';
  if (task.status === 'WAITING' || task.status === 'BLOCKED') return 'needs-you';
  if (!unreadResult(task, opened, now)) return null;
  return task.status === 'FAILED' ? 'failed' : 'unseen';
}

function inputOf(task: RunningTask): WorkInput | undefined {
  if (task.issueNumber !== null) return { kind: 'issue', label: `#${task.issueNumber}` };
  if (task.jiraKey !== null) return { kind: 'jira', label: task.jiraKey };
  if (task.slack) return { kind: 'slack', label: 'Slack', title: task.slack };
  if (task.home) return { kind: 'assistant', label: 'Home', title: task.home };
  return undefined;
}

function stateOf(pr: Pick<PullRequestDto, 'state' | 'draft'> | null): PullState {
  const state = pullRequestState(pr);
  return state === null ? undefined : state === 'queued' ? 'open' : state;
}

/** Someone else's pull request names its author; yours names what started the work instead. */
function authorOf(pr: PullRequestDto | null): string | undefined {
  return pr !== null && pr.origin !== 'AUTHORED' ? pr.author ?? undefined : undefined;
}

/** Reads one stored pull request for the nav, which draws its rows from data and so cannot call a hook per row. */
function StoredPull({ id, repo, number, workspaceId, onRead }: {
  id: string; repo: string; number: number; workspaceId?: string; onRead: (id: string, pr: PullRequestDto | null) => void;
}) {
  const pr = useStoredPullRequest(repo, number, workspaceId);
  useEffect(() => onRead(id, pr), [id, pr, onRead]);
  return null;
}

/** Reads one owner's avatar for the nav's repo marks, as StoredPull reads a pull request. */
function OwnerAvatar({ owner, onRead }: { owner: string; onRead: (owner: string, source: string | null) => void }) {
  const source = useRepositoryAvatar(owner);
  useEffect(() => onRead(owner, source), [owner, source, onRead]);
  return null;
}

/** What a task's own page puts on screen, keyed as App keys it. A CI fix shows its pull request, whose row marks it. */
function screenOf(task: RunningTask): string | null {
  switch (task.kind) {
    case 'TASK': return `task:${task.targetId}`;
    case 'REVIEW': return `review:${task.targetId}`;
    case 'CHERRY_PICK': return `cherry:${task.targetId}`;
    case 'CI_FIX': return null;
  }
}

type Row = { label: string; open: () => void; menu: RowMenuItem[] };

/**
 * The sidebar's work: pull requests with the tasks working on them hanging underneath, in Pinned, Working and Focus or grouped by
 * repository or attention. A pinned task or pull request takes its tasks out of Working, and Focus leaves out what shows above it.
 */
export function WorkList({ workspace, shown = null, onOpenRecent }: {
  workspace: WorkspaceDto | null; /** What is on screen, as App keys it; its row is marked. */ shown?: string | null; onOpenRecent: (row: RecentRowDto) => void;
}) {
  const [filter, setFilter] = useState('');
  const [mode, setMode] = useState<Mode>(() => { const value = readView(MODE_KEY); return value === 'repo' || value === 'attention' ? value : 'sections'; });
  const [density, setDensity] = useState<Density>(() => readView(DENSITY_KEY) === 'compact' ? 'compact' : 'detailed');
  // Whose menu is open and what it hangs from; its choices are read fresh each render, so they follow the task.
  const [menu, setMenu] = useState<{ id: string; anchor: HTMLElement } | null>(null);
  const [renaming, setRenaming] = useState<{ task: RunningTask; anchor: HTMLElement } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [pulls, setPulls] = useState<ReadonlyMap<string, PullRequestDto | null>>(new Map());
  const onRead = useCallback((id: string, pr: PullRequestDto | null) => setPulls(current => current.get(id) === pr ? current : new Map(current).set(id, pr)), []);
  const [avatars, setAvatars] = useState<ReadonlyMap<string, string | null>>(new Map());
  const onAvatar = useCallback((owner: string, source: string | null) =>
    setAvatars(current => current.get(owner) === source ? current : new Map(current).set(owner, source)), []);
  const closeMenu = useCallback(() => setMenu(null), []);
  // The row whose menu opened last, which Rename puts its field over.
  const menuRow = useRef<HTMLElement | null>(null);
  const pinnedItems = usePinnedItems();
  const runningTasks = useRunningTasks();
  const allRunningTasks = useAllRunningTasks();
  const opened = useOpenedTasks();
  const removed = useRemovedRows();
  const deletion = useDeleteTask(id => { markTaskGone(id); refreshRunningTasks(); });
  const now = Date.now();
  const act = (work: () => Promise<void>) => { setError(null); work().catch((failure: unknown) => setError(errorMessage(failure))); };

  const available = allRunningTasks.filter(task => !removedFromRunning(task, removed));
  const listed = runningTasks.filter(task => !removedFromRunning(task, removed));
  const pinnedKeys = new Set(pinnedItems.map(item => item.key));
  // A pinned task takes the tasks split from it along.
  const branch = (task: RunningTask): TaskNode => ({ task, children: listed.filter(each => each.parentId === task.id && each.id !== task.id).map(branch) });
  const pins = pinnedItems.map(item => {
    const { target } = item;
    const linked = target.kind === 'pull' ? tasksOnPull(available, target.repo, target.number, target.workspaceId) : [];
    const task = target.kind === 'task' ? available.find(each => each.id === target.taskId)
      : target.kind === 'review' ? available.find(each => each.kind === 'REVIEW' && each.targetId === target.reviewId) : undefined;
    const title = linked.find(each => each.pullRequestTitle)?.pullRequestTitle ?? item.title;
    const node = task !== undefined && target.kind === 'task' ? branch(task) : undefined;
    return { item, linked, task, node, title };
  });
  const taken = new Set(pins.flatMap(({ linked, task, node }) => [...linked, ...task === undefined ? [] : [task], ...node === undefined ? [] : flatten(node.children)])
    .map(task => task.id));
  const runningIds = new Set([...listed.map(task => task.id), ...pins.flatMap(({ task }) => task ? [task.id] : [])]);
  const runningPulls = new Set(available.flatMap(task => task.pullRequestNumber !== null && runningIds.has(task.id)
    ? [pullKey(task.repository, task.pullRequestNumber, task.workspaceId), pullKey(task.repository, task.pullRequestNumber)] : []));
  const focus = useFocusRows(workspace?.id ?? null, row => shownAbove(row, pinnedItems, runningIds, runningPulls));

  const rows = new Map<string, Row>();
  const reads = new Map<string, { repo: string; number: number; workspaceId?: string }>();
  const stored = (repo: string, number: number, workspaceId?: string | null): PullRequestDto | null => {
    const id = pullKey(repo, number, workspaceId);
    reads.set(id, { repo, number, workspaceId: workspaceId ?? undefined });
    return pulls.get(id) ?? null;
  };
  const owners = new Set<string>();
  const repoOf = (name: string): { name: string; avatar?: string } => {
    const owner = name.slice(0, name.indexOf('/')).toLowerCase();
    if (owner !== '') owners.add(owner);
    return { name, avatar: avatars.get(owner) ?? undefined };
  };
  const onScreen = (key: string | null) => key !== null && key === shown;
  const pullShown = (repo: string, number: number) => onScreen(`pr:${pullKey(repo, number)}`);
  const openTask = (task: RunningTask) => {
    noteWorkingAccess(task);
    if (unreadResult(task, opened, Date.now())) markOpened(task);
    window.location.hash = runningTaskRoute(task);
  };
  const taskMenu = (node: TaskNode, removable: boolean, pin: PinnedItem | null, pull: Parameters<typeof taskMenuItems>[1]['pull'] = null) =>
    taskMenuItems(node, { pin, pinned: pin !== null && pinnedKeys.has(pin.key), removable,
      onRename: () => { if (menuRow.current !== null) setRenaming({ task: node.task, anchor: menuRow.current }); }, act,
      onDelete: () => deletion.request(node.task.targetId, node.task.workspaceId), pull });

  /** A task's chip on the pull request it works on; its click and menu stay the task's. */
  const chip = (node: TaskNode, removable: boolean): WorkTask & { id: string } => {
    const { task } = node;
    const id = `task:${task.id}`;
    // A review named after the pull request it sits on needs no name beyond its role.
    const name = task.kind === 'REVIEW' ? task.title.replace(/^Review:? /, '') : task.title;
    const title = task.kind === 'REVIEW' && name === task.pullRequestTitle ? ROLE.REVIEW : `${ROLE[task.kind]} · ${name}`;
    rows.set(id, { label: title, open: () => openTask(task), menu: taskMenu(node, removable, pinOf(task)) });
    return { id, kind: TASK_KIND[task.kind], title, status: statusOf(task, opened, now), selected: onScreen(screenOf(task)) };
  };
  /** A pull request's own tasks as chips, and the work they started under it. Only the first can be a sub-task; the rest head their own rows. */
  const onPull = (nodes: TaskNode[], section: string, removable: boolean) => ({ tasks: nodes.map((node, index) => chip(node, removable || index > 0)),
    children: nodes.flatMap(node => node.children.map(child => childItem(child, node.task, section))) });
  // A task shows once in the nav, so its item keeps the task's id, click and menu.
  const taskItem = (node: TaskNode, section: string, removable = true): WorkItemData => {
    const { task } = node;
    const id = `task:${task.id}`;
    const title = task.kind === 'REVIEW' ? task.title.replace(/^Review:? /, '') : task.title;
    rows.set(id, { label: title, open: () => openTask(task), menu: taskMenu(node, removable, pinOf(task)) });
    return { id, kind: 'task', taskKind: TASK_KIND[task.kind], title, repo: repoOf(task.repository), status: statusOf(task, opened, now), input: inputOf(task),
      note: task.kind === 'TASK' && task.pullRequestNumber === null ? 'no PR yet' : undefined, selected: onScreen(screenOf(task)),
      children: node.children.map(child => childItem(child, task, section)), section };
  };
  /** A pull request and the tasks on it; the task that opened it gives the row its click and menu. */
  const pullItem = (nodes: TaskNode[], number: number, section: string, removable = true): WorkItemData => {
    const lead = nodes.find(node => standsForPullRequest(node.task)) ?? nodes[0];
    const { repository: repo, workspaceId } = lead.task;
    const pr = stored(repo, number, workspaceId);
    const title = pr?.title ?? lead.task.pullRequestTitle ?? `Pull request #${number}`;
    const id = `${section}:pr:${pullKey(repo, number, workspaceId)}`;
    const pin = pullPin(repo, number, title, workspaceId);
    const url = pr?.htmlUrl ?? null;
    const links = { host: hostOf(url), url: url === null ? storedPullUrl(repo, number, workspaceId) : () => Promise.resolve(url) };
    const mine = standsForPullRequest(lead.task);
    rows.set(id, {
      label: title,
      open: () => {
        noteWorkingAccess(lead.task);
        if (mine && unreadResult(lead.task, opened, Date.now())) markOpened(lead.task);
        openFromWorkList({ kind: 'pull', repo, number, workspaceId });
      },
      menu: mine ? taskMenu(lead, removable, pin, links) : [...pinItems(pin, pinnedKeys.has(pin.key)), ...linkItems(links.host, links.url)],
    });
    return { id, kind: 'pr', title, state: stateOf(pr), repo: repoOf(repo), number, author: authorOf(pr), input: mine ? inputOf(lead.task) : undefined,
      selected: pullShown(repo, number), ...onPull(nodes, section, removable), section };
  };
  /**
   * Work a task started, under the item it hangs from: the pull request it opened, with it and any task on that pull request as chips, or the task itself
   * until it opens one.
   */
  const childItem = (node: TaskNode, parent: RunningTask, section: string): WorkItemData => {
    const { task } = node;
    const from = `from ${ROLE[parent.kind]}`;
    const own = ownPull(node, parent);
    if (own === null) return { ...taskItem(node, section, false), note: task.pullRequestNumber === null ? `no PR yet · ${from}` : from };
    return { ...pullItem([node, ...groups.get(pullKey(task.repository, own, task.workspaceId)) ?? []], own, section, false), note: from };
  };

  const roots = taskTree(listed.filter(task => !taken.has(task.id)
    && matchesFilter(filter, task.title, task.pullRequestTitle, task.repository, task.pullRequestNumber, task.jiraKey, task.issueNumber)));
  const groups = new Map<string, TaskNode[]>();
  for (const node of roots) {
    const { task } = node;
    const key = task.pullRequestNumber === null ? task.id : pullKey(task.repository, task.pullRequestNumber, task.workspaceId);
    groups.set(key, [...groups.get(key) ?? [], node]);
  }

  const pinned = pins.filter(({ item, linked, task, title }) => matchesFilter(filter, title, item.reference, 'repo' in item.target ? item.target.repo : null,
    task?.title, task?.pullRequestTitle, ...linked.map(each => each.title))).map(({ item, linked, task, node, title }): WorkItemData => {
    const { target } = item;
    if (node !== undefined) return standsForPullRequest(node.task) ? pullItem([node], node.task.pullRequestNumber, 'pinned') : taskItem(node, 'pinned');
    const trees = target.kind === 'pull' ? taskTree(linked) : [];
    const id = `pinned:${item.key}`;
    const pr = target.kind === 'pull' ? stored(target.repo, target.number, target.workspaceId) : null;
    const name = pr?.title ?? title;
    rows.set(id, {
      label: name,
      open: () => {
        const first = task ?? linked[0];
        if (first) noteWorkingAccess(first);
        if (task !== undefined && unreadResult(task, opened, Date.now())) markOpened(task);
        openPinned(item);
      },
      menu: [...pinItems(item, true), ...target.kind === 'pull' ? linkItems('GitHub', storedPullUrl(target.repo, target.number, target.workspaceId)) : []],
    });
    return { id, kind: target.kind === 'pull' ? 'pr' : target.kind === 'issue' || target.kind === 'jira' ? target.kind : 'task', title: name, state: stateOf(pr),
      repo: 'repo' in target ? repoOf(target.repo) : undefined, number: 'number' in target ? target.number : undefined, author: authorOf(pr),
      status: task === undefined ? null : statusOf(task, opened, now), input: task === undefined ? undefined : inputOf(task),
      selected: target.kind === 'pull' ? pullShown(target.repo, target.number) : onScreen(task === undefined ? null : screenOf(task)),
      ...onPull(trees, 'pinned', true), section: 'pinned' };
  });

  // A pull request a sub-task opened shows under that sub-task, so it leaves Working.
  const underTasks = new Set(subtaskPulls([...roots, ...pins.flatMap(({ node }) => node === undefined ? [] : [node])]));
  const working = [...groups].filter(([key]) => !underTasks.has(key)).map(([, nodes]) => {
    const number = nodes[0].task.pullRequestNumber;
    return number === null ? taskItem(nodes[0], 'working') : pullItem(nodes, number, 'working');
  });
  rows.set('section:working', { label: 'Working', open: () => {}, menu: workingMenuItems(roots, act) });

  const focused = focus.filter(({ row, linkedTasks = [] }) => {
    const linked = row.type === 'PULL_REQUEST' && row.repo && row.number ? tasksOnPull(available, row.repo, row.number, row.workspaceId) : [];
    return matchesFilter(filter, row.title, row.number, row.repo, ...linkedTasks.map(task => task.title), ...linked.flatMap(task => [task.title, task.pullRequestTitle]));
  }).map((item: FocusRow): WorkItemData => {
    const { row, linkedTasks = [] } = item;
    const id = `focus:${row.itemKey}`;
    const taskId = taskIdOf(row);
    const task = taskId === undefined ? undefined : available.find(each => each.id === taskId);
    // Reviews and backports can finish before a PR exists. They still open their own conversation.
    if (task && (task.kind === 'REVIEW' || task.kind === 'CHERRY_PICK')) {
      rows.set(id, { label: task.title, open: () => openTask(task),
        menu: [...pinItems(pinOf(task), false), { label: 'Remove from list', icon: <X aria-hidden="true" />, run: () => removeFromList(row.itemKey) }] });
      return { id, kind: 'task', title: task.title, repo: repoOf(task.repository), status: statusOf(task, opened, now), input: inputOf(task),
        selected: onScreen(screenOf(task)), section: 'focus' };
    }
    const pull = row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? { repo: row.repo, number: row.number } : null;
    const linked = pull === null ? [] : tasksOnPull(available, pull.repo, pull.number, row.workspaceId);
    const extra = linkedTasks.filter(link => !linked.some(each => each.id === link.id));
    // A stored read gives the state Recent lacks and the author of someone else's pull request.
    const pr = pull !== null && (row.pullRequest === null || !row.mine) ? stored(pull.repo, pull.number, row.workspaceId) : null;
    const title = linked.find(each => each.pullRequestTitle)?.pullRequestTitle ?? row.title;
    rows.set(id, {
      label: title,
      open: () => {
        const first = linked[0]?.id ?? linkedTasks[0]?.id ?? taskId;
        if (first) noteWorkingAccess({ id: first });
        onOpenRecent(row);
      },
      menu: focusMenu(item, (each, workspaceId) => act(() => archiveTask(each, workspaceId)), deletion.request),
    });
    const others = extra.map((link): WorkTask => {
      rows.set(`task:${link.id}`, { label: link.title, menu: [], open: () => {
        noteWorkingAccess(link);
        window.location.hash = workspaceAgentTaskRoute(link.workspaceId, link.id);
      } });
      return { id: `task:${link.id}`, kind: 'code', title: link.title, selected: onScreen(`task:${link.id}`) };
    });
    const trees = taskTree(linked);
    const own = onPull(trees, 'focus', true);
    return { id, kind: ROW_KIND[row.type], title, state: pull === null ? undefined : stateOf(row.pullRequest ?? pr), repo: row.repo === null ? undefined : repoOf(row.repo),
      number: row.number ?? undefined, author: row.mine ? undefined : authorOf(pr), status: task === undefined ? null : statusOf(task, opened, now),
      // A task's Recent key is the screen key its page has.
      selected: pull === null ? onScreen(row.itemKey) : pullShown(pull.repo, pull.number),
      tasks: [...own.tasks, ...others], children: own.children, section: 'focus' };
  });

  /** Opens `id`'s menu under `anchor`; `row` is where Rename puts its field. The … that opened a menu closes it again. */
  const openMenu = (id: string, row: HTMLElement, anchor: HTMLElement, toggle: boolean): boolean => {
    const entry = rows.get(id);
    if (entry === undefined || entry.menu.length === 0) return false;
    menuRow.current = row;
    setMenu(current => toggle && current?.anchor === anchor ? null : { id, anchor });
    return true;
  };
  // Right-click or Shift+F10 on a row opens the menu its … opens; a task chip opens its task's. The Working heading keeps its own menu.
  const fromRow = (event: MouseEvent | KeyboardEvent) => {
    const target = event.target instanceof Element ? event.target : null;
    const head = target?.closest<HTMLElement>('.slate-wnav-ghead');
    const holder = target?.closest<HTMLElement>('[data-id]') ?? null;
    // A task chip's menu hangs from the chip; Rename puts its field over the row the chip sits on.
    const chip = holder?.classList.contains('slate-wchip') === true ? holder : null;
    const line = chip?.closest('.slate-witem-row') ?? holder?.querySelector(':scope > .slate-witem-row') ?? null;
    const row = line?.querySelector<HTMLElement>(':scope > .slate-witem-main') ?? null;
    const opened = head?.parentElement?.getAttribute('aria-label') === 'Working' ? openMenu('section:working', head, head, false)
      : holder !== null && row !== null && openMenu(holder.dataset.id ?? '', row, chip ?? line?.querySelector<HTMLElement>(':scope > .slate-witem-more') ?? row, false);
    if (opened) event.preventDefault();
  };

  const open = menu === null ? undefined : rows.get(menu.id);

  return <div className="work-list" onContextMenu={fromRow}
    onKeyDown={event => { if (event.key === 'ContextMenu' || event.shiftKey && event.key === 'F10') fromRow(event); }}>
    <WorkNav items={[...pinned, ...working, ...focused]} sections={SECTIONS} mode={mode} density={density} filter={filter} onFilterChange={setFilter}
      onModeChange={next => { setMode(next); saveView(MODE_KEY, next); }} onDensityChange={next => { setDensity(next); saveView(DENSITY_KEY, next); }}
      onSelect={item => rows.get(item.id)?.open()} onSelectTask={task => rows.get(task.id ?? '')?.open()}
      onMore={(item, event) => {
        const row = event.currentTarget.parentElement?.firstElementChild;
        if (row instanceof HTMLElement) openMenu(item.id, row, event.currentTarget, true);
      }} />
    {(error ?? deletion.error) !== null && <p role="alert" className="work-list__error">{error ?? deletion.error}</p>}
    {[...reads].map(([id, pull]) => <StoredPull key={id} id={id} {...pull} onRead={onRead} />)}
    {[...owners].map(owner => <OwnerAvatar key={owner} owner={owner} onRead={onAvatar} />)}
    <RowMenu menu={open === undefined || menu === null ? null : { label: open.label, items: open.menu, anchor: menu.anchor }} onClose={closeMenu} />
    {renaming !== null && <RenameField key={renaming.task.id} title={renaming.task.title} anchor={renaming.anchor}
      onRename={title => act(() => renameTask(renaming.task, title))} onClose={() => setRenaming(null)} />}
    {deletion.dialog}
  </div>;
}

/** The pull request a sub-task opened, when it is not the one the task that started it works on. */
function ownPull(node: TaskNode, parent: RunningTask): number | null {
  const number = node.task.pullRequestNumber;
  return number !== null && (number !== parent.pullRequestNumber || node.task.repository.toLowerCase() !== parent.repository.toLowerCase()) ? number : null;
}

/** The pull requests that sub-tasks anywhere under these tasks opened, by pull key. */
function subtaskPulls(nodes: TaskNode[]): string[] {
  return nodes.flatMap(node => node.children.flatMap(child => {
    const own = ownPull(child, node.task);
    return [...own === null ? [] : [pullKey(child.task.repository, own, child.task.workspaceId)], ...subtaskPulls([child])];
  }));
}

function flatten(nodes: TaskNode[]): RunningTask[] {
  return nodes.flatMap(node => [node.task, ...flatten(node.children)]);
}
