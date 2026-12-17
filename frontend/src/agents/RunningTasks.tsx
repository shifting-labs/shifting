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
import { useEffect, useState, useSyncExternalStore, type CSSProperties } from 'react';
import { Archive, CheckCircle2, ChevronDown, ChevronRight, ChevronsDownUp, ChevronsUpDown, CircleDot, CirclePause, CircleX, GitPullRequest, Hourglass,
  LoaderCircle, Pencil, Pin, PinOff, SquareCheck, Trash2, TriangleAlert, X } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { JiraIcon } from '@shifting/jira/renderer';
import { loadPinned, PINNED_CHANGED, setPinned, usePinnedItems, type PinnedItem } from '../home/pinned';
import { useRenameDraft } from '../renameDraft';
import { errorMessage } from '../errorMessage';
import type { ZoomedReference } from '../githubReference';
import { workspaceAgentTaskRoute, workspaceCherryPickRoute, workspacePullRequestRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { openFromWorkList } from '../workListOpening';
import { descendants, hasUnreadResult, isLive, rollup, runningRowKey, RUNNING_TASK_LABELS, OPENED_KEPT_MS, OPENED_SINCE, settledBranch, standsForPullRequest, taskTree,
  unreadResult, visibleRunningTasks, workingTaskType, type RunningTask, type TaskNode } from './runningTaskModel';
import { noteWorkingAccess, rememberWorkingTasks, requestedPullKeys, requestedTaskIds, useWorkingDeadlines } from './workingAccess';
import { pullKey } from '../recent/focus';
import { archiveTask, markTaskGone } from '../recent/taskFacts';
import { NavRow, WorkingLabel } from '../NavRow';
import { removeFromList, timedKeys } from '../recent/removedRows';
import { useHash } from '../useHash';
import { PullRequestStateIcon, useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { TaskTypeIcon } from './TaskListCards';
import { useSidebarRowStyle, type SidebarRowStyle } from './sidebarRowStyle';
import { TASK_TYPES } from './taskList';
import { useDeleteTask } from './DeleteTasksDialog';
import { hostOf, linkItems, RowMenu, storedPullUrl, useRowMenu, type RowMenuItem } from '../WorkRowMenu';
import '../css/top-bar.css';
import '../css/running-tasks.css';

const POLL_MS = 5000;

const OPENED_KEY = 'shifting:opened-tasks';
/** The completion time of the latest result opened for each task. */
const openedTasks = timedKeys(OPENED_KEY, OPENED_KEPT_MS);
// The first time, results from before count as opened, so the list doesn't start out all blue.
try { if (window.localStorage.getItem(OPENED_KEY) === null) openedTasks.set(OPENED_SINCE, Date.now()); }
catch { /* Without a store, results count as new for this session. */ }

const listeners = new Set<(tasks: RunningTask[]) => void>();
let latest: RunningTask[] | null = null;
let stopReading: (() => void) | null = null;
let readNow: (() => void) | null = null;

/** Reads again now, after the sidebar itself changed a task. */
export function refreshRunningTasks(): void {
  readNow?.();
}

/**
 * Every view in the window that lists running work (the sidebar, the pills and the Assistant) shares one read every five seconds.
 * The read stops with the last view, and a view mounted later starts from a fresh read.
 */
function subscribeRunningTasks(listener: (tasks: RunningTask[]) => void): () => void {
  listeners.add(listener);
  if (latest !== null) listener(latest);
  stopReading ??= startReading();
  return () => {
    listeners.delete(listener);
    if (listeners.size > 0) return;
    stopReading?.();
    stopReading = null;
    latest = null;
  };
}

function startReading(): () => void {
  let active = true;
  let pending = false;
  const read = async () => {
    if (pending || document.hidden) return;
    pending = true;
    try {
      const pins = loadPinned();
      const ids = requestedTaskIds(pins.flatMap(({ target }) => target.kind === 'task' ? [target.taskId] : []));
      const pulls = requestedPullKeys(pins.flatMap(({ target }) => target.kind === 'pull' ? [pullKey(target.repo, target.number)] : []));
      const found = await window.bridge.listRunningTasks(ids, pulls);
      if (active) {
        rememberWorkingTasks(found);
        latest = found;
        listeners.forEach(listener => listener(found));
      }
    }
    catch { /* Keep the last snapshot through a failed read; completion deadlines still expire. */ }
    finally { pending = false; }
  };
  void read();
  const timer = window.setInterval(() => { void read(); }, POLL_MS);
  const refresh = () => { void read(); };
  window.addEventListener('focus', refresh);
  window.addEventListener(PINNED_CHANGED, refresh);
  document.addEventListener('visibilitychange', refresh);
  readNow = refresh;
  return () => {
    active = false;
    readNow = null;
    window.clearInterval(timer);
    window.removeEventListener('focus', refresh);
    window.removeEventListener(PINNED_CHANGED, refresh);
    document.removeEventListener('visibilitychange', refresh);
  };
}

/** The sidebar's Working rows; pinned rows read the same snapshot to mark their own work. */
export function useRunningTasks(): RunningTask[] {
  const tasks = useAllRunningTasks();
  const [, tick] = useState(0);
  const now = Date.now();
  useEffect(() => {
    const deadlines = tasks.flatMap(task => task.expiresAt === null ? [] : [Date.parse(task.expiresAt)]).filter(at => at > now);
    if (deadlines.length === 0) return;
    const timer = window.setTimeout(() => tick(value => value + 1), Math.max(0, Math.min(...deadlines) - Date.now()));
    return () => window.clearTimeout(timer);
  }, [tasks, now]);
  return visibleRunningTasks(tasks, now);
}

/** The same read also covers pins and settled work in the Focus window. */
export function useAllRunningTasks(): RunningTask[] {
  const [tasks, setTasks] = useState<RunningTask[]>([]);
  useEffect(() => subscribeRunningTasks(setTasks), []);
  return useWorkingDeadlines(tasks);
}

/** A pinned task or review runs itself; a pinned pull request works while any task on it runs. */
export function pinIsWorking(target: PinnedItem['target'], tasks: RunningTask[]): boolean {
  return tasks.some(task => task.status === 'RUNNING' && (target.kind === 'task' ? task.id === target.taskId
    : target.kind === 'review' ? task.kind === 'REVIEW' && task.targetId === target.reviewId
    : target.kind === 'pull' && task.pullRequestNumber === target.number && task.repository.toLowerCase() === target.repo.toLowerCase()
      && (target.workspaceId == null || task.workspaceId === target.workspaceId)));
}

export function runningTaskRoute(task: RunningTask): string {
  switch (task.kind) {
    case 'TASK': return workspaceAgentTaskRoute(task.workspaceId, task.targetId);
    case 'REVIEW': return workspaceReviewTaskRoute(task.workspaceId, task.targetId);
    case 'CHERRY_PICK': return workspaceCherryPickRoute(task.workspaceId, task.targetId);
    case 'CI_FIX': return workspacePullRequestRoute(task.workspaceId, Number(task.targetId));
  }
}

/** A task can be visible with its row folded away, or covered by a page that leaves its route unchanged. */
export function TaskResultReader({ layer }: { layer?: ZoomedReference }) {
  const hash = useHash();
  const route = layer === undefined ? hash
    : layer.kind === 'task' ? workspaceAgentTaskRoute(layer.workspaceId, layer.taskId)
    : layer.kind === 'review' ? workspaceReviewTaskRoute(layer.workspaceId, layer.reviewId) : null;
  const tasks = useAllRunningTasks();
  const opened = openedTasks.useValue();
  useEffect(() => {
    if (route === null || document.hidden) return;
    const now = Date.now();
    for (const task of tasks) {
      if (unreadResult(task, opened, now) && runningTaskRoute(task) === route) markOpened(task);
    }
  }, [route, tasks, opened]);
  return null;
}

function markOpened(task: RunningTask): void {
  // A remote host's clock can differ from this window's. Acknowledge only the result on screen.
  openedTasks.set(task.id, Date.parse(task.endedAt ?? task.startedAt));
}

function TaskDot({ kind, label }: { kind: 'waiting' | 'unread'; label: string }) {
  return <span className={`task-row__dot is-${kind}`} role="status" aria-label={label} />;
}

/**
 * The sidebar's Working rows: each task under the one it was split from, 14px further in per level. A task's finished nested tasks fold into
 * one line, and a branch can fold to its first row. The work list leaves out tasks with a row elsewhere, such as pinned ones, and rows removed from it.
 */
export function RunningTaskList({ tasks, leftOut }: { tasks: RunningTask[]; leftOut?: ReadonlySet<string> }) {
  const [expanded, setExpanded] = useState(true);
  const detailed = useSidebarRowStyle() === 'detailed';
  const roots = taskTree(tasks, { groupPulls: detailed, leftOut });
  if (roots.length === 0) return null;
  return <section className="app-sidebar__running" aria-label="Working tasks">
    <div className="task-section-head">
      <button type="button" className="app-sidebar__pinned-heading" aria-label="Working tasks"
        aria-expanded={expanded} aria-controls="working-tasks" onClick={() => setExpanded(value => !value)}>
        <span className="app-sidebar__label">Working</span>
        {expanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
      </button>
      <WorkingMenu roots={roots} />
    </div>
    {expanded && <nav id="working-tasks" className="app-sidebar__nav app-sidebar__running-list" aria-label="Working task navigation">
      <TaskBranches nodes={roots} depth={0} />
    </nav>}
  </section>;
}

/** A pinned task's row with the facts the read returned for it, and the tasks split from it still in Working under it. */
export function PinnedTaskBranch({ pinned, tasks }: { pinned: RunningTask; tasks: RunningTask[] }) {
  const detailed = useSidebarRowStyle() === 'detailed';
  const node = findNode(taskTree([pinned, ...tasks.filter(task => task.id !== pinned.id)], { groupPulls: detailed }), pinned.id);
  return node === undefined ? null : <TaskBranches nodes={[node]} depth={0} />;
}

function findNode(nodes: TaskNode[], id: string): TaskNode | undefined {
  for (const node of nodes) {
    const found = node.task.id === id ? node : findNode(node.children, id);
    if (found !== undefined) return found;
  }
  return undefined;
}

/** In Detailed a pull request leads once. Each task keeps its own status, route, menu and split work. */
function TaskBranches({ nodes, depth, parentPull }: { nodes: TaskNode[]; depth: number; parentPull?: number | null }) {
  const detailed = useSidebarRowStyle() === 'detailed';
  const groups = new Map<string, TaskNode[]>();
  for (const node of nodes) {
    const { task } = node;
    const key = detailed && task.pullRequestNumber !== null ? `pr:${task.workspaceId}#${task.pullRequestNumber}` : task.id;
    const group = groups.get(key);
    if (group === undefined) groups.set(key, [node]);
    else group.push(node);
  }
  return [...groups].map(([key, group]) => {
    const number = group[0].task.pullRequestNumber;
    if (!detailed || number === null) return <TaskBranch key={key} node={group[0]} depth={depth} />;
    if (number === parentPull) return group.map(node => <TaskBranch key={node.task.id} node={node} depth={depth} linked />);
    return <WorkingPull key={key} nodes={group} number={number} depth={depth} />;
  });
}

function WorkingPull({ nodes, number, depth }: { nodes: TaskNode[]; number: number; depth: number }) {
  const task = nodes.find(node => standsForPullRequest(node.task))?.task ?? nodes[0].task;
  const { repository, workspaceId } = task;
  const pr = useStoredPullRequest(repository, number, workspaceId);
  const name = pr?.title ?? task.pullRequestTitle ?? `Pull request #${number}`;
  const pin = pullPin(repository, number, name, workspaceId);
  const pinned = usePinnedItems().some(item => item.key === pin.key);
  const facts = [`#${number}`, repository, task.model, task.issueNumber === null ? null : `Issue #${task.issueNumber}`, task.jiraKey].filter(Boolean).join(' · ');
  return <div className="work-pull" style={depthStyle(depth)}>
    <NavRow label={name} detail={facts} icon={<PullRequestStateIcon pullRequest={pr} size={16} />} active={false}
      title={`${name} · ${facts}`} menu={[...pinItems(pin, pinned), ...linkItems(hostOf(pr?.htmlUrl ?? null), storedPullUrl(repository, number, workspaceId))]}
      onClick={() => {
        noteWorkingAccess(task);
        openFromWorkList({ kind: 'pull', repo: repository, number, workspaceId });
      }} />
    {nodes.map(node => <TaskBranch key={node.task.id} node={node} depth={depth + 1} linked />)}
  </div>;
}

/** The same compact task controls under a pinned, Focus or Retiring pull request. */
export function LinkedTaskRows({ tasks }: { tasks: RunningTask[] }) {
  return taskTree(tasks).map(node => <TaskBranch key={node.task.id} node={node} depth={1} linked />);
}

function TaskBranch({ node, depth, linked = false }: { node: TaskNode; depth: number; linked?: boolean }) {
  const [foldedIds, setFolded] = useFoldedTasks();
  const [showFinished, setShowFinished] = useState(false);
  const detailed = useSidebarRowStyle() === 'detailed';
  const folded = foldedIds.has(node.task.id);
  const open = detailed ? node.children : node.children.filter(child => !settledBranch(child));
  const finished = detailed ? [] : node.children.filter(settledBranch);
  return <>
    <TaskRow node={node} depth={depth} linked={linked} folded={folded} onFold={() => setFolded([node.task.id], !folded)} />
    {!folded && <>
      {open.length > 0 && <TaskBranches nodes={open} depth={depth + 1} parentPull={linked ? node.task.pullRequestNumber : null} />}
      {finished.length > 0 && (showFinished ? finished.map(child => <TaskBranch key={child.task.id} node={child} depth={depth + 1} />)
        : <FinishedLine nodes={finished} depth={depth + 1} onOpen={() => setShowFinished(true)} />)}
    </>}
  </>;
}

function depthStyle(depth: number): CSSProperties {
  return { '--task-depth': depth } as CSSProperties;
}

/** A task's finished nested tasks as one line; it opens them in place, and archives them on hover. */
function FinishedLine({ nodes, depth, onOpen }: { nodes: TaskNode[]; depth: number; onOpen: () => void }) {
  const [error, setError] = useState<string | null>(null);
  const archived = archivable(nodes);
  const unread = hasUnreadResult(nodes, openedTasks.useValue(), Date.now());
  return <div className="task-row task-finished" style={depthStyle(depth)}>
    <button type="button" className="app-sidebar__item task-finished__open" aria-label={`Show ${nodes.length} finished${unread ? ', unread results' : ''}`} onClick={onOpen}>
      <span aria-hidden="true"><CheckCircle2 size={14} /></span>
      <span className="app-sidebar__label">{nodes.length} finished</span>
      {unread && <TaskDot kind="unread" label="Unread results" />}
    </button>
    {archived.length > 0 && <span className="task-row__tools">
      <button type="button" className="task-row__menu" aria-label={`Archive ${archived.length} finished`} title={`Archive ${archived.length} finished`}
        onClick={() => { setError(null); archiveTasks(archived).catch((failure: unknown) => setError(errorMessage(failure))); }}><Archive aria-hidden="true" /></button>
    </span>}
    {error !== null && <span role="alert" className="task-row__error">{error}</span>}
  </div>;
}

/** Line 1: kind, title, state and time. Line 2: model and the pull request, issue or ticket by number. */
function TaskRow({ node, depth, linked, folded, onFold }: { node: TaskNode; depth: number; linked: boolean; folded: boolean; onFold: () => void }) {
  const { task } = node;
  const style = useSidebarRowStyle();
  const compact = linked || style === 'compact';
  const [error, setError] = useState<string | null>(null);
  const act = (work: () => Promise<void>) => { setError(null); work().catch((failure: unknown) => setError(errorMessage(failure))); };
  const rename = useRenameDraft(task.title, title => act(() => renameTask(task, title)));
  const label = RUNNING_TASK_LABELS[task.status];
  const type = linked && task.kind === 'CI_FIX' ? 'ci' : linked && task.kind === 'CHERRY_PICK' ? 'cherry' : workingTaskType(task.kind);
  // A task that opened a pull request is drawn as it, named and coloured by its stored row; it never asks the host.
  const pull = !linked && standsForPullRequest(task) ? task.pullRequestNumber : null;
  const pr = useStoredPullRequest(task.repository, pull, task.workspaceId);
  // The eye icon already says "Review".
  const name = pull !== null ? pr?.title ?? task.pullRequestTitle ?? task.title
    : linked && type === 'review' && task.title === task.pullRequestTitle ? `Review #${task.pullRequestNumber}`
    : type === 'review' ? task.title.replace(/^Review:? /, '') : task.title;
  const menu = useRowMenu();
  const pin = pull === null ? pinOf(task) : pullPin(task.repository, pull, name, task.workspaceId);
  const pinned = usePinnedItems().some(item => item.key === pin?.key);
  const deletion = useDeleteTask(id => { markTaskGone(id); refreshRunningTasks(); });
  const url = pr?.htmlUrl ?? null;
  const items = taskMenuItems(node, { pin, pinned, removable: depth === 0 || linked, folded, onFold, onRename: rename.start, act, onDelete: () => deletion.request(task.targetId, task.workspaceId),
    pull: pull === null ? null : { host: hostOf(url), url: url === null ? storedPullUrl(task.repository, pull, task.workspaceId) : () => Promise.resolve(url) } });
  const Icon = task.status === 'RUNNING' ? LoaderCircle : task.status === 'COMPLETED' ? CheckCircle2
    : task.status === 'FAILED' ? CircleX : task.status === 'STOPPED' ? CirclePause : TriangleAlert;
  const opened = openedTasks.useValue();
  const now = Date.now();
  const unread = unreadResult(task, opened, now);
  const state = unread ? 'Finished, not opened yet' : label;
  // Running: how long it has run. Otherwise: how long since it last changed.
  const since = task.status === 'RUNNING' ? task.startedAt : task.endedAt ?? task.startedAt;
  const sum = node.children.length > 0 ? rollup(node) : null;
  const hiddenDot = !folded || sum === null ? null : sum.needsYou > 0 ? 'waiting'
    : hasUnreadResult(node.children, opened, now) ? 'unread' : null;
  const hiddenState = hiddenDot === 'waiting' ? 'Needs you' : 'Unread results';
  const facts = [
    task.model !== null && <span key="model" className="task-row__fact">{task.model}</span>,
    task.pullRequestNumber !== null && <span key="pr" className="task-row__fact" title={`Pull request #${task.pullRequestNumber}`}>
      <GitPullRequest aria-hidden="true" />{task.pullRequestNumber}</span>,
    task.issueNumber !== null && <span key="issue" className="task-row__fact" title={`Issue #${task.issueNumber}`}><CircleDot aria-hidden="true" />{task.issueNumber}</span>,
    task.jiraKey !== null && <span key="jira" className="task-row__fact" title={task.jiraKey}><JiraIcon size={12} />{task.jiraKey}</span>,
    folded && sum !== null && sum.running > 0 && <span key="running" className="task-row__fact is-running" title={`${sum.running} running`}>
      <LoaderCircle aria-hidden="true" />{sum.running}</span>,
    folded && sum !== null && sum.needsYou > 0 && <span key="needs" className="task-row__fact is-waiting" title={`${sum.needsYou} need you`}>
      <TriangleAlert aria-hidden="true" />{sum.needsYou}</span>,
  ].filter(Boolean);
  return <div className={`task-row${sum !== null ? ' has-fold' : ''}${compact ? ' is-compact' : ''}${linked ? ' is-linked' : ''}`} style={depthStyle(depth)} {...menu.rowProps}>
    {rename.editing ? <input className="task-row__rename" {...rename.inputProps} />
      : <button type="button" className={`app-sidebar__item app-sidebar__running-item is-${task.status.toLowerCase()}`}
        aria-label={`${name}, ${pull === null ? TASK_TYPES[type].label : `pull request #${pull}`}, ${state}, ${task.repository}`}
        title={`${name} · ${task.repository} · ${state}`}
        onClick={() => {
          noteWorkingAccess(task);
          if (unread) markOpened(task);
          if (pull === null) window.location.hash = runningTaskRoute(task);
          else openFromWorkList({ kind: 'pull', repo: task.repository, number: pull, workspaceId: task.workspaceId });
        }}>
        <span aria-hidden="true">{pull === null ? <TaskTypeIcon type={type} size={16} /> : <PullRequestStateIcon pullRequest={pr} size={16} />}</span>
        <span className="task-row__body">
          <span className="task-row__l1">
            {task.status === 'RUNNING' ? <WorkingLabel text={name} /> : <span className="app-sidebar__label">{name}</span>}
            {task.waiting && <span className="task-row__wait" title="Waits for a fix to merge"><Hourglass size={12} aria-label="Waits for a fix to merge" /></span>}
            {unread || task.status === 'WAITING' ? <TaskDot kind={unread ? 'unread' : 'waiting'} label={state} />
              : <span className="app-sidebar__running-status" role="status" aria-label={label}><Icon size={14} aria-hidden="true" /></span>}
            <span className="task-row__time app-sidebar__label">{relativeTime(since, { suffix: false })}</span>
          </span>
          {!compact && (facts.length > 0 || sum !== null) && <span className="task-row__l2 app-sidebar__label">{facts}</span>}
          {!compact && style === 'detailed' && <span className="nav-row__detail">{[task.repository, task.branch].filter(Boolean).join(' · ')}</span>}
        </span>
      </button>}
    <span className="task-row__tools">
      {sum !== null && <button type="button" className="task-row__fold" aria-expanded={!folded}
        aria-label={`${folded ? 'Show' : 'Fold'} ${sum.total} ${sum.total === 1 ? 'task' : 'tasks'} under it${hiddenDot === null ? '' : `, ${hiddenState}`}`} onClick={onFold}>
        {folded ? <ChevronRight aria-hidden="true" /> : <ChevronDown aria-hidden="true" />}{sum.total}
        {hiddenDot !== null && <TaskDot kind={hiddenDot} label={hiddenState} />}
      </button>}
      <RowMenu label={task.title} items={items} open={menu.open} onOpenChange={menu.setOpen} />
    </span>
    {(error ?? deletion.error) !== null && <span role="alert" className="task-row__error">{error ?? deletion.error}</span>}
    {deletion.dialog}
  </div>;
}

const PREVIEW = [
  { depth: 0, title: 'Filter dates', running: false, model: 'Opus 5.5', pr: 812 },
  { depth: 1, title: 'Check time zones', running: true, model: 'GPT-5.6 Codex', pr: 915 },
];

/** Two sample rows the way the sidebar draws a row style, for its choice in Settings; nothing in it opens. */
export function SidebarRowPreview({ rowStyle }: { rowStyle: SidebarRowStyle }) {
  const detailed = rowStyle === 'detailed';
  const compact = rowStyle !== 'full';
  return <span className="task-preview" aria-hidden="true">
    {detailed && <span className="app-sidebar__item has-detail">
      <span><PullRequestStateIcon pullRequest={{ state: 'open', draft: false }} size={14} /></span>
      <span className="nav-row__body"><span className="app-sidebar__label">Filter exports by date</span>
        <span className="nav-row__detail">#812 · demo/reports</span></span>
    </span>}
    {PREVIEW.map(row => <span key={row.title} className={`task-row${detailed ? ' is-linked' : row.depth === 0 ? ' has-fold' : ''}${compact ? ' is-compact' : ''}`}
      style={depthStyle(detailed ? 1 : row.depth)}>
      <span className={`app-sidebar__item app-sidebar__running-item ${row.running ? 'is-running' : 'is-completed'}`}>
        <span><TaskTypeIcon type="dev" size={16} /></span>
        <span className="task-row__body">
          <span className="task-row__l1">
            {row.running ? <WorkingLabel text={row.title} /> : <span className="app-sidebar__label">{row.title}</span>}
            <span className="app-sidebar__running-status">{row.running ? <LoaderCircle size={14} /> : <CheckCircle2 size={14} />}</span>
          </span>
          {!compact && <span className="task-row__l2 app-sidebar__label">
            <span className="task-row__fact">{row.model}</span>
            <span className="task-row__fact"><GitPullRequest />{row.pr}</span>
          </span>}
        </span>
      </span>
      {!detailed && row.depth === 0 && <span className="task-row__fold"><ChevronDown />1</span>}
    </span>)}
  </span>;
}

/** What pins a Working row: a development task, or a review's conversation. Backports and CI fixes have no pin of their own. */
export function pinOf(task: RunningTask): PinnedItem | null {
  if (task.kind === 'TASK') return { key: `task:${task.id}`, title: task.title, reference: 'Task', target: { kind: 'task', workspaceId: task.workspaceId, taskId: task.id } };
  if (task.kind === 'REVIEW') return { key: `review:${task.targetId}`, title: task.title, reference: 'Review', target: { kind: 'review', workspaceId: task.workspaceId, reviewId: task.targetId } };
  return null;
}

/** A pull request's pin, keyed as Needs attention and the rest of the app key it. */
function pullPin(repo: string, number: number, title: string, workspaceId: string): PinnedItem {
  return { key: `${repo}#${number}`, title, reference: `#${number}`, target: { kind: 'pull', repo, number, workspaceId } };
}

/** Pin or Unpin, for every row a pin can hold. */
export function pinItems(pin: PinnedItem | null, pinned: boolean): RowMenuItem[] {
  if (pin === null) return [];
  return [pinned
    ? { label: 'Unpin', icon: <PinOff aria-hidden="true" />, run: () => setPinned(pin, false) }
    : { label: 'Pin', icon: <Pin aria-hidden="true" />, run: () => setPinned(pin, true) }];
}

/**
 * A Working row's menu. A development task can be renamed, folded, completed, archived and deleted; a review, backport or
 * CI fix leaves with its own work, so its menu pins it, reaches its pull request, and once finished takes it off the list.
 */
function taskMenuItems(node: TaskNode, { pin, pinned, removable, folded, onFold, onRename, act, onDelete, pull }: {
  pin: PinnedItem | null;
  pinned: boolean;
  /** A top row of Working; a nested one goes with its task. */
  removable: boolean;
  folded: boolean;
  onFold: () => void;
  onRename: () => void;
  act: (work: () => Promise<void>) => void;
  onDelete: () => void;
  /** Set when the row stands for the pull request the task opened: where it lives, and how to find its address. */
  pull: { host: 'GitHub' | 'GitLab'; url: () => Promise<string | null> } | null;
}): RowMenuItem[] {
  const { task } = node;
  const under = descendants(node);
  const liveUnder = under.filter(isLive).length;
  const working = isLive(task) ? 'It is still working' : undefined;
  const archiveReason = working ?? (liveUnder > 0 ? `${liveUnder} ${liveUnder === 1 ? 'task' : 'tasks'} under it ${liveUnder === 1 ? 'is' : 'are'} still working` : undefined);
  const fold: RowMenuItem[] = node.children.length > 0 ? [{ label: folded ? 'Show nested tasks' : 'Fold nested tasks', run: onFold,
    icon: folded ? <ChevronsUpDown aria-hidden="true" /> : <ChevronsDownUp aria-hidden="true" /> }] : [];
  const remove: RowMenuItem[] = removable && task.kind !== 'TASK' ? ['separator', { label: 'Remove from list', icon: <X aria-hidden="true" />,
    disabled: working, run: () => removeFromList(runningRowKey(task)) }] : [];
  if (pull !== null) {
    return [
      ...pinItems(pin, pinned),
      ...linkItems(pull.host, pull.url),
      { label: 'Open its task', icon: <SquareCheck aria-hidden="true" />, run: () => { noteWorkingAccess(task); window.location.hash = runningTaskRoute(task); } },
      ...fold,
      ...task.kind === 'TASK' ? ['separator' as const, { label: under.length > 0 ? `Archive the task with the ${under.length} under it` : 'Archive the task',
        icon: <Archive aria-hidden="true" />, disabled: archiveReason, run: () => act(() => archiveTasks([task, ...under.filter(each => each.kind === 'TASK')])) }] : remove,
    ];
  }
  if (task.kind !== 'TASK') {
    return [...pinItems(pin, pinned),
      ...task.pullRequestNumber === null ? [] : linkItems('GitHub', storedPullUrl(task.repository, task.pullRequestNumber, task.workspaceId)), ...remove];
  }
  const finishedUnder = archivable(node.children.filter(settledBranch));
  return [
    ...pinItems(pin, pinned),
    { label: 'Rename', icon: <Pencil aria-hidden="true" />, run: onRename },
    ...fold,
    { label: 'Mark complete', icon: <CheckCircle2 aria-hidden="true" />, disabled: working, run: () => act(() => completeTask(task)) },
    'separator',
    ...finishedUnder.length > 0 ? [{ label: `Archive ${finishedUnder.length} finished under it`, icon: <Archive aria-hidden="true" />,
      run: () => act(() => archiveTasks(finishedUnder)) }] : [],
    { label: under.length > 0 ? `Archive with the ${under.length} under it` : 'Archive', icon: <Archive aria-hidden="true" />, disabled: archiveReason,
      run: () => act(() => archiveTasks([task, ...under.filter(each => each.kind === 'TASK')])) },
    { label: 'Delete task…', icon: <Trash2 aria-hidden="true" />, destructive: true, disabled: working, run: onDelete },
  ];
}

/** The Working heading's menu: archive everything finished, or fold every branch. */
function WorkingMenu({ roots }: { roots: TaskNode[] }) {
  const [open, setOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [foldedIds, setFolded] = useFoldedTasks();
  const nodes = roots.flatMap(function all(node): TaskNode[] { return [node, ...node.children.flatMap(all)]; });
  const finished = nodes.filter(node => node.task.kind === 'TASK' && settledBranch(node)).map(node => node.task);
  const branches = nodes.filter(node => node.children.length > 0).map(node => node.task.id);
  const allFolded = branches.length > 0 && branches.every(id => foldedIds.has(id));
  const items: RowMenuItem[] = [
    { label: `Archive finished (${finished.length})`, icon: <Archive aria-hidden="true" />, disabled: finished.length === 0 ? 'Nothing has finished' : undefined,
      run: () => { setError(null); archiveTasks(finished).catch((failure: unknown) => setError(errorMessage(failure))); } },
    { label: allFolded ? 'Unfold all' : 'Fold all', icon: allFolded ? <ChevronsUpDown aria-hidden="true" /> : <ChevronsDownUp aria-hidden="true" />,
      disabled: branches.length === 0 ? 'No task has tasks under it' : undefined, run: () => setFolded(branches, !allFolded) },
  ];
  return <>
    <RowMenu label="Working" items={items} open={open} onOpenChange={setOpen} className="task-section-head__menu" />
    {error !== null && <span role="alert" className="task-row__error">{error}</span>}
  </>;
}

/** Only agent tasks archive here; a review or cherry-pick row leaves with its own work. */
function archivable(nodes: TaskNode[]): RunningTask[] {
  return nodes.flatMap(node => [node.task, ...descendants(node)]).filter(task => task.kind === 'TASK');
}

async function archiveTasks(tasks: RunningTask[]): Promise<void> {
  try {
    for (const task of tasks) await archiveTask(task.targetId, task.workspaceId);
  }
  finally { refreshRunningTasks(); }
}

async function renameTask(task: RunningTask, title: string): Promise<void> {
  const current = await window.bridge.getAgentTask(task.targetId, task.workspaceId);
  await window.bridge.renameAgentTask(task.targetId, task.workspaceId, current.version, title);
  refreshRunningTasks();
}

async function completeTask(task: RunningTask): Promise<void> {
  await window.bridge.completeAgentTask(task.targetId, task.workspaceId);
  refreshRunningTasks();
}

const FOLDED_KEY = 'shifting:sidebar-folded-tasks';
// ponytail: folded ids are never pruned; the cap keeps the list small without knowing which tasks still exist.
const MAX_FOLDED = 200;
const foldListeners = new Set<() => void>();
let foldedTasks: ReadonlySet<string> = readFolded();

function readFolded(): ReadonlySet<string> {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(FOLDED_KEY) ?? '[]');
    return new Set(Array.isArray(value) ? value.filter((id): id is string => typeof id === 'string') : []);
  }
  catch { return new Set(); }
}

/** Which branches are folded to their first row, kept across restarts. */
function useFoldedTasks(): [ReadonlySet<string>, (ids: string[], fold: boolean) => void] {
  const value = useSyncExternalStore(listener => { foldListeners.add(listener); return () => { foldListeners.delete(listener); }; },
    () => foldedTasks, () => foldedTasks);
  return [value, (ids, fold) => {
    const next = new Set(foldedTasks);
    ids.forEach(id => { if (fold) next.add(id); else next.delete(id); });
    foldedTasks = new Set([...next].slice(-MAX_FOLDED));
    try { window.localStorage.setItem(FOLDED_KEY, JSON.stringify([...foldedTasks])); } catch { /* A full store keeps folds for this session. */ }
    foldListeners.forEach(listener => listener());
  }];
}
