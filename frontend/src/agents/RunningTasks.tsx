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
import { useEffect, useState, useSyncExternalStore } from 'react';
import { Archive, CheckCircle2, ChevronsDownUp, ChevronsUpDown, Pencil, Pin, PinOff, SquareCheck, Trash2, X } from 'lucide-react';
import { loadPinned, PINNED_CHANGED, setPinned, type PinnedItem } from '../home/pinned';
import type { ZoomedReference } from '../githubReference';
import { workspaceAgentTaskRoute, workspaceCherryPickRoute, workspacePullRequestRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { descendants, isLive, runningRowKey, OPENED_KEPT_MS, OPENED_SINCE, settledBranch, unreadResult, visibleRunningTasks, type RunningTask,
  type TaskNode } from './runningTaskModel';
import { noteWorkingAccess, rememberWorkingTasks, requestedPullKeys, requestedTaskIds, useWorkingDeadlines } from './workingAccess';
import { pullKey } from '../recent/focus';
import { archiveTask } from '../recent/taskFacts';
import { removeFromList, timedKeys } from '../recent/removedRows';
import { useHash } from '../useHash';
import { linkItems, storedPullUrl, type RowMenuItem } from '../WorkRowMenu';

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

/** When each task's latest opened result ended; the work list's dots read it. */
export function useOpenedTasks(): ReadonlyMap<string, number> {
  return openedTasks.useValue();
}

export function markOpened(task: RunningTask): void {
  // A remote host's clock can differ from this window's. Acknowledge only the result on screen.
  openedTasks.set(task.id, Date.parse(task.endedAt ?? task.startedAt));
}

/** What pins a Working row: a development task, or a review's conversation. Backports and CI fixes have no pin of their own. */
export function pinOf(task: RunningTask): PinnedItem | null {
  if (task.kind === 'TASK') return { key: `task:${task.id}`, title: task.title, reference: 'Task', target: { kind: 'task', workspaceId: task.workspaceId, taskId: task.id } };
  if (task.kind === 'REVIEW') return { key: `review:${task.targetId}`, title: task.title, reference: 'Review', target: { kind: 'review', workspaceId: task.workspaceId, reviewId: task.targetId } };
  return null;
}

/** A pull request's pin, keyed as Needs attention and the rest of the app key it. */
export function pullPin(repo: string, number: number, title: string, workspaceId: string): PinnedItem {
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
export function taskMenuItems(node: TaskNode, { pin, pinned, removable, folded, onFold, onRename, act, onDelete, pull }: {
  pin: PinnedItem | null;
  pinned: boolean;
  /** A task that heads its own row or hangs from a pull request; a sub-task goes with its task. */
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
  const fold: RowMenuItem[] = node.children.length > 0 ? [{ label: folded ? 'Show sub-tasks' : 'Fold sub-tasks', run: onFold,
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

/** The Working heading's menu: archive everything finished, or fold or open every task's sub-tasks. */
export function workingMenuItems(roots: TaskNode[], isOpen: (node: TaskNode) => boolean, setOpen: (ids: string[], open: boolean) => void,
  act: (work: () => Promise<void>) => void): RowMenuItem[] {
  const nodes = roots.flatMap(function all(node): TaskNode[] { return [node, ...node.children.flatMap(all)]; });
  const finished = nodes.filter(node => node.task.kind === 'TASK' && settledBranch(node)).map(node => node.task);
  const branches = nodes.filter(node => node.children.length > 0);
  const allFolded = branches.length > 0 && branches.every(node => !isOpen(node));
  return [
    { label: `Archive finished (${finished.length})`, icon: <Archive aria-hidden="true" />, disabled: finished.length === 0 ? 'Nothing has finished' : undefined,
      run: () => act(() => archiveTasks(finished)) },
    { label: allFolded ? 'Unfold all' : 'Fold all', icon: allFolded ? <ChevronsUpDown aria-hidden="true" /> : <ChevronsDownUp aria-hidden="true" />,
      disabled: branches.length === 0 ? 'No task has sub-tasks' : undefined, run: () => setOpen(branches.map(node => node.task.id), allFolded) },
  ];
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

export async function renameTask(task: Pick<RunningTask, 'targetId' | 'workspaceId'>, title: string): Promise<void> {
  const current = await window.bridge.getAgentTask(task.targetId, task.workspaceId);
  await window.bridge.renameAgentTask(task.targetId, task.workspaceId, current.version, title);
  refreshRunningTasks();
}

async function completeTask(task: RunningTask): Promise<void> {
  await window.bridge.completeAgentTask(task.targetId, task.workspaceId);
  refreshRunningTasks();
}

const FOLDS_KEY = 'shifting:sidebar-folded-tasks';
// ponytail: choices are never pruned; the cap keeps the list small without knowing which tasks still exist.
const MAX_FOLDS = 200;
const foldListeners = new Set<() => void>();
let folds: ReadonlyMap<string, boolean> = readFolds();

function readFolds(): ReadonlyMap<string, boolean> {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(FOLDS_KEY) ?? '[]');
    // Each entry is [task id, whether its sub-tasks show]. A bare id, from when nested tasks showed unless folded, names what is now the default.
    return new Map(Array.isArray(value) ? value.filter((entry): entry is [string, boolean] =>
      Array.isArray(entry) && typeof entry[0] === 'string' && typeof entry[1] === 'boolean') : []);
  }
  catch { return new Map(); }
}

/** Which tasks' sub-tasks the user opened or folded, kept across restarts; a task without a choice keeps the nav's default. */
export function useSubtaskFolds(): [ReadonlyMap<string, boolean>, (ids: string[], open: boolean) => void] {
  const value = useSyncExternalStore(listener => { foldListeners.add(listener); return () => { foldListeners.delete(listener); }; },
    () => folds, () => folds);
  return [value, (ids, open) => {
    const next = new Map(folds);
    ids.forEach(id => { next.delete(id); next.set(id, open); });
    folds = new Map([...next].slice(-MAX_FOLDS));
    try { window.localStorage.setItem(FOLDS_KEY, JSON.stringify([...folds])); } catch { /* A full store keeps folds for this session. */ }
    foldListeners.forEach(listener => listener());
  }];
}
