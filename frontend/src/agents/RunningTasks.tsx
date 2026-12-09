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
import { useCallback, useEffect, useState, useSyncExternalStore, type CSSProperties, type RefObject } from 'react';
import { Archive, CheckCircle2, ChevronDown, ChevronRight, CircleDot, CirclePause, CircleX, Ellipsis, GitPullRequest, Hourglass, LoaderCircle,
  TriangleAlert } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { JiraIcon } from '@shifting/jira/renderer';
import { loadPinned, PINNED_CHANGED, setPinned, usePinnedItems, type PinnedItem } from '../home/pinned';
import { useRenameDraft } from '../renameDraft';
import { errorMessage } from '../errorMessage';
import { workspaceAgentTaskRoute, workspaceCherryPickRoute, workspacePullRequestRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { descendants, isLive, rollup, RUNNING_TASK_LABELS, settledBranch, taskTree, visibleRunningTasks, workingTaskType, type RunningTask,
  type TaskNode } from './runningTaskModel';
import { TaskTypeIcon } from './TaskListCards';
import { useSidebarRowStyle, type SidebarRowStyle } from './sidebarRowStyle';
import { TASK_TYPES } from './taskList';
import '../css/top-bar.css';
import '../css/running-tasks.css';

const POLL_MS = 5000;

const listeners = new Set<(tasks: RunningTask[]) => void>();
let latest: RunningTask[] | null = null;
let stopReading: (() => void) | null = null;
let readNow: (() => void) | null = null;

/** Reads again now, after the sidebar itself changed a task. */
export function refreshRunningTasks(): void {
  readNow?.();
}

/** Pinned tasks come back with their facts whatever their age; the Pinned rows draw them. */
function pinnedTaskIds(): string[] {
  return loadPinned().flatMap(item => item.target.kind === 'task' ? [item.target.taskId] : []);
}

/**
 * Every view in the window that lists running work (the sidebar, the pills and the Assistant) shares one read every five seconds.
 * The read stops with the last view, and a view mounted later starts from a fresh read.
 */
export function subscribeRunningTasks(listener: (tasks: RunningTask[]) => void): () => void {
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
      const found = await window.bridge.listRunningTasks(pinnedTaskIds());
      if (active) {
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
  const [tasks, setTasks] = useState<RunningTask[]>([]);
  const [now, setNow] = useState(Date.now);
  useEffect(() => subscribeRunningTasks(found => { setTasks(found); setNow(Date.now()); }), []);
  useEffect(() => {
    const deadlines = tasks.flatMap(task => task.expiresAt === null ? [] : [Date.parse(task.expiresAt)]).filter(at => at > now);
    if (deadlines.length === 0) return;
    const timer = window.setTimeout(() => setNow(Date.now()), Math.max(0, Math.min(...deadlines) - Date.now()));
    return () => window.clearTimeout(timer);
  }, [tasks, now]);
  return visibleRunningTasks(tasks, now);
}

/** The whole last read, pinned tasks past their eight hours included, for the Pinned rows' facts. */
export function useAllRunningTasks(): RunningTask[] {
  const [tasks, setTasks] = useState<RunningTask[]>([]);
  useEffect(() => subscribeRunningTasks(setTasks), []);
  return tasks;
}

/** A pinned task or review runs itself; a pinned pull request works while any task on it runs. */
export function pinIsWorking(target: PinnedItem['target'], tasks: RunningTask[]): boolean {
  return tasks.some(task => task.status === 'RUNNING' && (target.kind === 'task' ? task.id === target.taskId
    : target.kind === 'review' ? task.kind === 'REVIEW' && task.targetId === target.reviewId
    : target.kind === 'pull' && task.pullRequestNumber === target.number && task.repository.toLowerCase() === target.repo.toLowerCase()));
}

/** A working name carries a sweep of light; the copy under the moving window is what lights up. */
export function WorkingLabel({ text, className = '' }: { text: string; className?: string }) {
  return <span className={`app-sidebar__label is-working${className === '' ? '' : ` ${className}`}`}>
    {text}<span className="app-sidebar__shimmer" aria-hidden="true"><span>{text}</span></span>
  </span>;
}

export function runningTaskRoute(task: RunningTask): string {
  switch (task.kind) {
    case 'TASK': return workspaceAgentTaskRoute(task.workspaceId, task.targetId);
    case 'REVIEW': return workspaceReviewTaskRoute(task.workspaceId, task.targetId);
    case 'CHERRY_PICK': return workspaceCherryPickRoute(task.workspaceId, task.targetId);
    case 'CI_FIX': return workspacePullRequestRoute(task.workspaceId, Number(task.targetId));
  }
}

const NO_PINS: ReadonlySet<string> = new Set();

/**
 * The sidebar's Working rows: each task under the one it was split from, 14px further in per level. A task's finished nested tasks fold into
 * one line, and a branch can fold to its first row. Tasks pinned above are drawn there instead.
 */
export function RunningTaskList({ tasks, pinnedTaskIds: pinned = NO_PINS }: { tasks: RunningTask[]; pinnedTaskIds?: ReadonlySet<string> }) {
  const [expanded, setExpanded] = useState(true);
  const roots = taskTree(tasks).filter(node => !pinned.has(node.task.id));
  if (roots.length === 0) return null;
  return <section className="app-sidebar__running" aria-label="Running tasks">
    <div className="task-section-head">
      <button type="button" className="app-sidebar__pinned-heading" aria-label="Running tasks"
        aria-expanded={expanded} aria-controls="running-tasks" onClick={() => setExpanded(value => !value)}>
        <LoaderCircle size={14} aria-hidden="true" />
        <span className="app-sidebar__label">Running</span>
        {expanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
      </button>
      <WorkingMenu roots={roots} />
    </div>
    {expanded && <nav id="running-tasks" className="app-sidebar__nav app-sidebar__running-list" aria-label="Running task navigation">
      {roots.map(node => <TaskBranch key={node.task.id} node={node} depth={0} />)}
    </nav>}
  </section>;
}

/** A pinned task's row with the facts the read returned for it, and the tasks split from it still in Working under it. */
export function PinnedTaskBranch({ pinned, tasks }: { pinned: RunningTask; tasks: RunningTask[] }) {
  const node = findNode(taskTree([pinned, ...tasks.filter(task => task.id !== pinned.id)]), pinned.id);
  return node === undefined ? null : <TaskBranch node={node} depth={0} />;
}

function findNode(nodes: TaskNode[], id: string): TaskNode | undefined {
  for (const node of nodes) {
    const found = node.task.id === id ? node : findNode(node.children, id);
    if (found !== undefined) return found;
  }
  return undefined;
}

function TaskBranch({ node, depth }: { node: TaskNode; depth: number }) {
  const [foldedIds, setFolded] = useFoldedTasks();
  const [showFinished, setShowFinished] = useState(false);
  const folded = foldedIds.has(node.task.id);
  const open = node.children.filter(child => !settledBranch(child));
  const finished = node.children.filter(settledBranch);
  return <>
    <TaskRow node={node} depth={depth} folded={folded} onFold={() => setFolded([node.task.id], !folded)} />
    {!folded && <>
      {open.map(child => <TaskBranch key={child.task.id} node={child} depth={depth + 1} />)}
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
  return <div className="task-row task-finished" style={depthStyle(depth)}>
    <button type="button" className="app-sidebar__item task-finished__open" aria-label={`Show ${nodes.length} finished`} onClick={onOpen}>
      <span aria-hidden="true"><CheckCircle2 size={14} /></span>
      <span className="app-sidebar__label">{nodes.length} finished</span>
    </button>
    {archived.length > 0 && <span className="task-row__tools">
      <button type="button" className="task-row__menu" aria-label={`Archive ${archived.length} finished`} title={`Archive ${archived.length} finished`}
        onClick={() => { setError(null); archiveTasks(archived).catch((failure: unknown) => setError(errorMessage(failure))); }}><Archive aria-hidden="true" /></button>
    </span>}
    {error !== null && <span role="alert" className="task-row__error">{error}</span>}
  </div>;
}

/** Line 1: kind, title, state and time. Line 2: model and the pull request, issue or ticket by number. */
function TaskRow({ node, depth, folded, onFold }: { node: TaskNode; depth: number; folded: boolean; onFold: () => void }) {
  const { task } = node;
  const compact = useSidebarRowStyle() === 'compact';
  const [error, setError] = useState<string | null>(null);
  const act = (work: () => Promise<void>) => { setError(null); work().catch((failure: unknown) => setError(errorMessage(failure))); };
  const rename = useRenameDraft(task.title, title => act(() => renameTask(task, title)));
  const label = RUNNING_TASK_LABELS[task.status];
  const type = workingTaskType(task.kind);
  // The eye icon already says "Review".
  const name = type === 'review' ? task.title.replace(/^Review:? /, '') : task.title;
  const Icon = task.status === 'COMPLETED' ? CheckCircle2 : task.status === 'FAILED' ? CircleX : task.status === 'STOPPED' ? CirclePause : TriangleAlert;
  // Running: how long it has run. Otherwise: how long since it last changed.
  const since = task.status === 'RUNNING' ? task.startedAt : task.endedAt ?? task.startedAt;
  const sum = node.children.length > 0 ? rollup(node) : null;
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
  return <div className={`task-row${sum !== null ? ' has-fold' : ''}${compact ? ' is-compact' : ''}`} style={depthStyle(depth)}>
    {rename.editing ? <input className="task-row__rename" {...rename.inputProps} />
      : <button type="button" className={`app-sidebar__item app-sidebar__running-item is-${task.status.toLowerCase()}`}
        aria-label={`${name}, ${TASK_TYPES[type].label}, ${label}, ${task.repository}`} title={`${task.title} · ${task.repository} · ${label}`}
        onClick={() => { window.location.hash = runningTaskRoute(task); }}>
        <span aria-hidden="true"><TaskTypeIcon type={type} size={16} /></span>
        <span className="task-row__body">
          <span className="task-row__l1">
            {task.status === 'RUNNING' ? <WorkingLabel text={name} /> : <span className="app-sidebar__label">{name}</span>}
            {task.waiting && <span className="task-row__wait" title="Waits for a fix to merge"><Hourglass size={12} aria-label="Waits for a fix to merge" /></span>}
            {task.status !== 'RUNNING' && <span className="app-sidebar__running-status" role="status" aria-label={label}><Icon size={14} aria-hidden="true" /></span>}
            {!compact && <span className="task-row__time app-sidebar__label">{relativeTime(since, { suffix: false })}</span>}
          </span>
          {!compact && (facts.length > 0 || sum !== null) && <span className="task-row__l2 app-sidebar__label">{facts}</span>}
        </span>
      </button>}
    <span className="task-row__tools">
      {sum !== null && <button type="button" className="task-row__fold" aria-expanded={!folded}
        aria-label={`${folded ? 'Show' : 'Fold'} ${sum.total} ${sum.total === 1 ? 'task' : 'tasks'} under it`} onClick={onFold}>
        {folded ? <ChevronRight aria-hidden="true" /> : <ChevronDown aria-hidden="true" />}{sum.total}
      </button>}
      {task.kind === 'TASK' && <TaskRowMenu node={node} folded={folded} onFold={onFold} onRename={rename.start} act={act} />}
    </span>
    {error !== null && <span role="alert" className="task-row__error">{error}</span>}
  </div>;
}

const PREVIEW: { depth: number; title: string; running: boolean; waiting: boolean; time: string; model: string; pr: number; issue: number | null }[] = [
  { depth: 0, title: 'Add date filters to export', running: false, waiting: true, time: '12m', model: 'Opus 5.5', pr: 812, issue: 31 },
  { depth: 1, title: 'Fix time-zone parsing', running: true, waiting: false, time: '3m', model: 'GPT-5.6 Codex', pr: 915, issue: null },
];

/** Two sample rows the way the sidebar draws a row style, for its choice in Settings; nothing in it opens. */
export function SidebarRowPreview({ rowStyle }: { rowStyle: SidebarRowStyle }) {
  const compact = rowStyle === 'compact';
  return <span className="task-preview" aria-hidden="true">
    {PREVIEW.map(row => <span key={row.title} className={`task-row${row.depth === 0 ? ' has-fold' : ''}${compact ? ' is-compact' : ''}`}
      style={depthStyle(row.depth)}>
      <span className={`app-sidebar__item app-sidebar__running-item ${row.running ? 'is-running' : 'is-completed'}`}>
        <span><TaskTypeIcon type="dev" size={16} /></span>
        <span className="task-row__body">
          <span className="task-row__l1">
            {row.running ? <WorkingLabel text={row.title} /> : <span className="app-sidebar__label">{row.title}</span>}
            {row.waiting && <span className="task-row__wait"><Hourglass size={12} /></span>}
            {!row.running && <span className="app-sidebar__running-status"><CheckCircle2 size={14} /></span>}
            {!compact && <span className="task-row__time app-sidebar__label">{row.time}</span>}
          </span>
          {!compact && <span className="task-row__l2 app-sidebar__label">
            <span className="task-row__fact">{row.model}</span>
            <span className="task-row__fact"><GitPullRequest />{row.pr}</span>
            {row.issue !== null && <span className="task-row__fact"><CircleDot />{row.issue}</span>}
          </span>}
        </span>
      </span>
      {row.depth === 0 && <span className="task-row__fold"><ChevronDown />1</span>}
    </span>)}
  </span>;
}

/** Fewer choices than a task's title menu: pin, rename, fold, complete, and archive what is finished. */
function TaskRowMenu({ node, folded, onFold, onRename, act }: {
  node: TaskNode;
  folded: boolean;
  onFold: () => void;
  onRename: () => void;
  act: (work: () => Promise<void>) => void;
}) {
  const { task } = node;
  const [open, setOpen] = useState(false);
  const close = useCallback(() => setOpen(false), []);
  const menu = usePopoverDismiss<HTMLDivElement>(close, true, open);
  useTopLayer(menu, open);
  const pin: PinnedItem = { key: `task:${task.id}`, title: task.title, reference: 'Task', target: { kind: 'task', workspaceId: task.workspaceId, taskId: task.id } };
  const pinned = usePinnedItems().some(item => item.key === pin.key);
  const under = descendants(node);
  const liveUnder = under.filter(isLive).length;
  const finishedUnder = archivable(node.children.filter(settledBranch));
  const run = (action: () => void) => () => { setOpen(false); action(); };
  const archiveReason = isLive(task) ? 'It is still working' : liveUnder > 0 ? `${liveUnder} ${liveUnder === 1 ? 'task' : 'tasks'} under it ${liveUnder === 1 ? 'is' : 'are'} still working` : undefined;
  return <span className="task-row__menu-host">
    <button type="button" className="task-row__menu" aria-haspopup="menu" aria-expanded={open} aria-label={`More for ${task.title}`} title="More"
      onClick={() => setOpen(value => !value)}><Ellipsis aria-hidden="true" /></button>
    <div ref={menu} className="tb-menu task-row__popup" role="menu" aria-label={task.title} popover="manual">
      <button type="button" role="menuitem" onClick={run(() => setPinned(pin, !pinned))}>{pinned ? 'Unpin' : 'Pin'}</button>
      <button type="button" role="menuitem" onClick={run(onRename)}>Rename</button>
      {node.children.length > 0 && <button type="button" role="menuitem" onClick={run(onFold)}>{folded ? 'Show nested tasks' : 'Fold nested tasks'}</button>}
      <button type="button" role="menuitem" aria-disabled={isLive(task)} title={isLive(task) ? 'It is still working' : undefined}
        onClick={isLive(task) ? undefined : run(() => act(() => completeTask(task)))}>Mark complete</button>
      <hr />
      {finishedUnder.length > 0 && <button type="button" role="menuitem" onClick={run(() => act(() => archiveTasks(finishedUnder)))}>
        Archive {finishedUnder.length} finished under it</button>}
      <button type="button" role="menuitem" aria-disabled={archiveReason !== undefined} title={archiveReason}
        onClick={archiveReason !== undefined ? undefined : run(() => act(() => archiveTasks([task, ...under.filter(each => each.kind === 'TASK')])))}>
        {under.length > 0 ? `Archive with the ${under.length} under it` : 'Archive'}</button>
    </div>
  </span>;
}

/** The Working heading's menu: archive everything finished, or fold every branch. */
function WorkingMenu({ roots }: { roots: TaskNode[] }) {
  const [open, setOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [foldedIds, setFolded] = useFoldedTasks();
  const close = useCallback(() => setOpen(false), []);
  const menu = usePopoverDismiss<HTMLDivElement>(close, true, open);
  useTopLayer(menu, open);
  const nodes = roots.flatMap(function all(node): TaskNode[] { return [node, ...node.children.flatMap(all)]; });
  const finished = nodes.filter(node => node.task.kind === 'TASK' && settledBranch(node)).map(node => node.task);
  const branches = nodes.filter(node => node.children.length > 0).map(node => node.task.id);
  const allFolded = branches.length > 0 && branches.every(id => foldedIds.has(id));
  const run = (action: () => void) => () => { setOpen(false); action(); };
  return <span className="task-row__menu-host task-section-head__menu">
    <button type="button" className="task-row__menu" aria-haspopup="menu" aria-expanded={open} aria-label="More for Running" title="More"
      onClick={() => setOpen(value => !value)}><Ellipsis aria-hidden="true" /></button>
    <div ref={menu} className="tb-menu task-row__popup" role="menu" aria-label="Running menu" popover="manual">
      <button type="button" role="menuitem" aria-disabled={finished.length === 0}
        onClick={finished.length === 0 ? undefined : run(() => { setError(null); archiveTasks(finished).catch((failure: unknown) => setError(errorMessage(failure))); })}>
        Archive finished ({finished.length})</button>
      <button type="button" role="menuitem" aria-disabled={branches.length === 0}
        onClick={branches.length === 0 ? undefined : run(() => setFolded(branches, !allFolded))}>{allFolded ? 'Unfold all' : 'Fold all'}</button>
    </div>
    {error !== null && <span role="alert" className="task-row__error">{error}</span>}
  </span>;
}

/** Lifts an open menu into the top layer, where the sidebar's scrolling list cannot cut it off. */
function useTopLayer(menu: RefObject<HTMLElement | null>, open: boolean) {
  useEffect(() => { menu.current?.togglePopover(open); }, [menu, open]);
}

/** Only agent tasks archive here; a review or cherry-pick row leaves with its own work. */
function archivable(nodes: TaskNode[]): RunningTask[] {
  return nodes.flatMap(node => [node.task, ...descendants(node)]).filter(task => task.kind === 'TASK');
}

async function archiveTasks(tasks: RunningTask[]): Promise<void> {
  try {
    for (const task of tasks) {
      const current = await window.bridge.getAgentTask(task.targetId, task.workspaceId);
      if (current.archivedAt === null) await window.bridge.archiveAgentTask(task.targetId, task.workspaceId, current.version, true);
    }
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
