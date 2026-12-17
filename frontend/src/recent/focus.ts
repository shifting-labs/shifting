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
import { removedFromRunning, RUNNING_TASK_LABELS, WORKING_MS, type RunningTask } from '../agents/runningTaskModel';
import type { PinnedItem } from '../home/pinned';
import type { RecentRowDto } from '../types';
import type { TaskFacts } from './taskFacts';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;
/** Work spends its last three hours in the list under Retiring before it leaves. */
const RETIRING_MS = 3 * HOUR;
export const DEFAULT_FOCUS_DAYS = 2;

export type FocusRow = {
  row: RecentRowDto;
  /** The task a pull request row stands for, when the row was that task's until it opened the pull request. */
  taskId?: string;
  /** Development tasks that led here, newest first, even when the pull request has its own Recent row. */
  linkedTasks?: { id: string; title: string; workspaceId: string }[];
  /** When it last changed: your latest action, others' move, or the task's reply. An item you only opened or read keeps the time it joined the list. */
  activeAt: number;
  /** Others moved it since you read it; it counts from when the list first saw that, and does not retire until you look. */
  moved: boolean;
  /** Any touch, a read included, keeps it listed. */
  leavesAt: number;
};

// The backend records an open only after a dwell, so an item opened from ⌘K or the list joins it from the click.
// Every click is kept, so an item opened again keeps the time it first joined; a week is the widest window.
const opened: { row: RecentRowDto; at: number }[] = [];
const openedListeners = new Set<() => void>();

export function noteOpened(row: RecentRowDto): void {
  const now = Date.now();
  while (opened.length > 0 && opened[0].at < now - 7 * DAY) opened.shift();
  opened.push({ row, at: now });
  for (const listener of openedListeners) listener();
}

export function onOpened(listener: () => void): () => void {
  openedListeners.add(listener);
  return () => { openedListeners.delete(listener); };
}

export function openedRows(): { row: RecentRowDto; at: number }[] {
  return [...opened];
}

export const taskIdOf = (row: Pick<RecentRowDto, 'type' | 'itemKey'>): string | undefined => row.type === 'TASK' ? /^task:(.+)$/.exec(row.itemKey)?.[1] : undefined;

/** How a pull request is told apart across rows, pins and tasks, whatever the letter case of its repository. */
export const pullKey = (repo: string, number: number, workspaceId?: string | null): string =>
  `${workspaceId == null ? '' : `${workspaceId}:`}${repo.toLowerCase()}#${number}`;

/** Until Recent records the pull request itself, Focus knows it by repository and number. */
const pendingPullKey = (repo: string, number: number, workspaceId?: string | null) => `pr:${pullKey(repo, number, workspaceId)}`;

/** Pinned rows and the tasks and pull requests in Working already show above Focus. */
export function shownAbove(row: RecentRowDto, pinned: PinnedItem[], runningTaskIds: ReadonlySet<string>, runningPulls: ReadonlySet<string> = new Set()): boolean {
  const taskId = taskIdOf(row);
  if (taskId !== undefined && runningTaskIds.has(taskId)) return true;
  if (row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null && runningPulls.has(pullKey(row.repo, row.number, row.workspaceId))) return true;
  return pinned.some(({ target }) => target.kind === 'task' ? target.taskId === taskId
    : (target.kind === 'pull' && row.type === 'PULL_REQUEST' || target.kind === 'issue' && row.type === 'ISSUE')
      && row.number === target.number && row.repo?.toLowerCase() === target.repo.toLowerCase()
      && (target.workspaceId == null || row.workspaceId == null || target.workspaceId === row.workspaceId));
}

/** Focus and Retiring: work you touched, opened, or that moved or replied, inside the window, latest change first; opening or reading never moves a row. */
export function focusRows({ rows, opens, tasks, moved, facts = new Map(), removed = new Map(), days, now, hide }: {
  rows: RecentRowDto[];
  opens: { row: RecentRowDto; at: number }[];
  tasks: RunningTask[];
  /** When the list first saw each item moved by others since you read it. */
  moved: ReadonlyMap<string, number>;
  /** What is known of the tasks behind task rows: an archived or deleted one leaves the list. */
  facts?: ReadonlyMap<string, TaskFacts>;
  /** When each row was removed from the list; it comes back once something newer happens on it. */
  removed?: ReadonlyMap<string, number>;
  days: number;
  now: number;
  hide: (row: RecentRowDto) => boolean;
}): { focus: FocusRow[]; retiring: FocusRow[] } {
  const byId = new Map(tasks.map(task => [task.id, task]));
  const pulls = new Map<string, RecentRowDto>();
  for (const row of rows) {
    if (row.type !== 'PULL_REQUEST' || row.repo === null || row.number === null) continue;
    const key = pendingPullKey(row.repo, row.number, row.workspaceId);
    const prior = pulls.get(key);
    if (prior === undefined || Date.parse(prior.touchedAt) < Date.parse(row.touchedAt)) pulls.set(key, row);
  }
  type Link = { title: string; workspaceId: string; at: number };
  const links = new Map<string, Map<string, Link>>();
  // Per item: its latest change, when it joined as something you only read, and its latest touch of any kind.
  const items = new Map<string, { row: RecentRowDto; taskId?: string; changed: number; joined: number; last: number }>();
  const add = (source: RecentRowDto, at: number, last: number, read: boolean, fallback = false) => {
    const taskId = taskIdOf(source);
    const task = taskId === undefined ? undefined : facts.get(taskId);
    const working = taskId === undefined ? undefined : byId.get(taskId);
    const pull = task?.pullRequest ?? null;
    // An archived or deleted task leaves; one that opened a pull request is listed as that pull request, merged with its own row.
    if (task?.gone === true && pull === null) return;
    let row = source;
    const number = working?.pullRequestNumber ?? pull?.number;
    const repo = working?.pullRequestNumber != null ? working.repository : pull?.repo;
    if (taskId !== undefined && number !== undefined && repo !== undefined) {
      const key = pendingPullKey(repo, number, source.workspaceId);
      const own = pulls.get(key) ?? pulls.get(pendingPullKey(repo, number));
      row = own ?? { ...source, type: 'PULL_REQUEST', repo, itemKey: key, number, title: working?.pullRequestTitle ?? pull?.title ?? source.title,
        htmlUrl: null, pullRequest: pull === null ? null : { state: pull.state, draft: pull.draft, queued: false } };
      if (!task?.gone && source.workspaceId !== null) {
        const linked = links.get(row.itemKey) ?? new Map<string, Link>();
        const touched = Date.parse(source.touchedAt);
        if (touched > (linked.get(taskId)?.at ?? 0)) {
          linked.set(taskId, { title: working?.title ?? source.title, workspaceId: source.workspaceId, at: touched });
        }
        links.set(row.itemKey, linked);
      }
    }
    const known = items.get(row.itemKey);
    const reply = working?.endedAt == null ? 0 : Date.parse(working.endedAt);
    const newer = known === undefined || !fallback && Date.parse(row.touchedAt) > Date.parse(known.row.touchedAt);
    items.set(row.itemKey, { row: newer ? row : known.row, taskId: row === source ? known?.taskId : taskId,
      changed: Math.max(known?.changed ?? 0, read ? 0 : at, reply, moved.get(row.itemKey) ?? 0),
      joined: read ? Math.min(known?.joined ?? Infinity, at) : known?.joined ?? Infinity,
      last: Math.max(known?.last ?? 0, last, reply) });
  };
  for (const row of rows) add(row, Date.parse(row.actedAt ?? row.touchedAt), Date.parse(row.touchedAt), row.reason === 'READ');
  // A click before the first dwell still holds the temporary key after Recent gives the pull request its own row.
  for (const { row, at } of opens) if (at > now - days * DAY) add(pulls.get(row.itemKey) ?? row, at, at, true);
  // Recent records prompts and reads. A later reply or pull request change can keep a group in Working past its last Recent row.
  for (const task of tasks) {
    if (task.expiresAt === null || removedFromRunning(task, removed)) continue;
    const deadline = Date.parse(task.expiresAt);
    const last = deadline - WORKING_MS;
    if (deadline > now || last <= now - days * DAY) continue;
    const development = task.kind === 'TASK';
    const number = development ? null : task.pullRequestNumber;
    const key = number === null ? `task:${task.id}` : pendingPullKey(task.repository, number, task.workspaceId);
    const own = number === null ? undefined : pulls.get(key) ?? pulls.get(pendingPullKey(task.repository, number));
    const source: RecentRowDto = own ?? {
      id: task.id, itemKey: key, type: number === null ? 'TASK' : 'PULL_REQUEST', number, repo: task.repository, workspaceId: task.workspaceId,
      title: number === null ? task.title : task.pullRequestTitle ?? task.title, touchedAt: new Date(last).toISOString(), mine: development,
      reason: 'READ', reasonLabel: RUNNING_TASK_LABELS[task.status], htmlUrl: null, subtitle: null, snippet: null, textId: null, pullRequest: null,
    };
    add(source, task.endedAt === null ? last : Date.parse(task.endedAt), last, task.endedAt === null, true);
  }
  const window = [...items.values()].flatMap(({ row, taskId, changed, joined, last }) => {
    const activeAt = changed > 0 ? changed : joined;
    const seen = Math.max(activeAt, last);
    const linkedTasks = [...links.get(row.itemKey) ?? []].sort(([, a], [, b]) => b.at - a.at)
      .map(([id, { title, workspaceId }]) => ({ id, title, workspaceId }));
    const item: FocusRow = { row, taskId: linkedTasks[0]?.id ?? taskId, linkedTasks, activeAt, moved: moved.has(row.itemKey), leavesAt: seen + days * DAY };
    return !hide(row) && seen > (removed.get(row.itemKey) ?? 0) && (item.moved || item.leavesAt > now) ? [item] : [];
  }).toSorted((a, b) => b.activeAt - a.activeAt);
  return {
    focus: window.filter(item => item.moved || item.leavesAt - now > RETIRING_MS),
    retiring: window.filter(item => !item.moved && item.leavesAt - now <= RETIRING_MS),
  };
}

/** Every word typed is somewhere in the title, number or repository. */
export function matchesFilter(filter: string, ...fields: (string | number | null | undefined)[]): boolean {
  const words = filter.toLowerCase().split(/\s+/).filter(Boolean);
  if (words.length === 0) return true;
  const text = fields.filter(field => field !== null && field !== undefined).join(' ').toLowerCase();
  return words.every(word => text.includes(word));
}

/** Focus's rows by the day of their latest activity, newest day first; only today's rows need no line above them. */
export function focusDays(items: FocusRow[], now: number): { key: string; label: string; today: boolean; items: FocusRow[] }[] {
  const days: { key: string; label: string; today: boolean; items: FocusRow[] }[] = [];
  for (const item of items) {
    const key = new Date(item.activeAt).toDateString();
    const last = days.at(-1);
    if (last?.key === key) last.items.push(item);
    else days.push({ key, label: dayLabel(item.activeAt, now), today: key === new Date(now).toDateString(), items: [item] });
  }
  return days;
}

export function dayLabel(at: number, now: number): string {
  const day = (value: number) => new Date(value).toDateString();
  if (day(at) === day(now)) return 'Today';
  if (day(at) === day(now - DAY)) return 'Yesterday';
  return new Date(at).toLocaleDateString([], { weekday: 'short', month: 'short', day: 'numeric' });
}

export function leftLabel(ms: number): string {
  return ms >= HOUR ? `${Math.round(ms / HOUR)}h left` : `${Math.max(1, Math.round(ms / MINUTE))}m left`;
}
