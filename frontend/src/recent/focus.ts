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
import type { RunningTask } from '../agents/runningTaskModel';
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
  /** The latest of your touch, an open not yet recorded, and the task's own last reply. */
  activeAt: number;
  /** Others moved it since you read it; it counts from when the list first saw that, and does not retire until you look. */
  moved: boolean;
  leavesAt: number;
};

// The backend records an open only after a dwell, so an item opened from ⌘K or the list counts from the click.
const opened = new Map<string, { row: RecentRowDto; at: number }>();
const openedListeners = new Set<() => void>();

export function noteOpened(row: RecentRowDto): void {
  opened.set(row.itemKey, { row, at: Date.now() });
  for (const listener of openedListeners) listener();
}

export function onOpened(listener: () => void): () => void {
  openedListeners.add(listener);
  return () => { openedListeners.delete(listener); };
}

export function openedRows(): { row: RecentRowDto; at: number }[] {
  return [...opened.values()];
}

export const taskIdOf = (row: Pick<RecentRowDto, 'type' | 'itemKey'>): string | undefined => row.type === 'TASK' ? /^task:(.+)$/.exec(row.itemKey)?.[1] : undefined;

/** How a pull request is told apart across rows, pins and tasks, whatever the letter case of its repository. */
export const pullKey = (repo: string, number: number): string => `${repo}#${number}`.toLowerCase();

/** Pinned rows, running tasks and the pull requests Running shows for its tasks already show above Focus. */
export function shownAbove(row: RecentRowDto, pinned: PinnedItem[], runningTaskIds: ReadonlySet<string>, runningPulls: ReadonlySet<string> = new Set()): boolean {
  const taskId = taskIdOf(row);
  if (taskId !== undefined && runningTaskIds.has(taskId)) return true;
  if (row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null && runningPulls.has(pullKey(row.repo, row.number))) return true;
  return pinned.some(({ target }) => target.kind === 'task' ? target.taskId === taskId
    : (target.kind === 'pull' && row.type === 'PULL_REQUEST' || target.kind === 'issue' && row.type === 'ISSUE')
      && row.number === target.number && row.repo?.toLowerCase() === target.repo.toLowerCase());
}

/** Focus and Retiring: work you touched, opened, or that moved or replied, inside the window, newest first. */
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
  const replies = new Map(tasks.flatMap(task => task.endedAt === null ? [] : [[task.id, Date.parse(task.endedAt)] as const]));
  const pulls = new Map(rows.flatMap(row => row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? [[pullKey(row.repo, row.number), row] as const] : []));
  const items = new Map<string, FocusRow>();
  const add = (source: RecentRowDto, at: number) => {
    const taskId = taskIdOf(source);
    const task = taskId === undefined ? undefined : facts.get(taskId);
    const pull = task?.pullRequest ?? null;
    // An archived or deleted task leaves; one that opened a pull request is listed as that pull request, merged with its own row.
    if (task?.gone === true && pull === null) return;
    const own = pull === null || source.repo === null ? undefined : pulls.get(pullKey(source.repo, pull.number));
    const row: RecentRowDto = pull === null || source.repo === null ? source : { ...source, type: 'PULL_REQUEST', itemKey: own?.itemKey ?? `pr:${source.repo}#${pull.number}`,
      number: pull.number, title: pull.title, htmlUrl: own?.htmlUrl ?? null, pullRequest: { state: pull.state, draft: pull.draft, queued: false } };
    const known = items.get(row.itemKey);
    const activeAt = Math.max(at, known?.activeAt ?? 0, taskId === undefined ? 0 : replies.get(taskId) ?? 0, moved.get(row.itemKey) ?? 0);
    const newer = known === undefined || Date.parse(row.touchedAt) > Date.parse(known.row.touchedAt);
    items.set(row.itemKey, { row: newer ? row : known.row, taskId: row === source ? known?.taskId : taskId, activeAt, moved: moved.has(row.itemKey),
      leavesAt: activeAt + days * DAY });
  };
  for (const row of rows) add(row, Date.parse(row.touchedAt));
  for (const { row, at } of opens) add(row, at);
  const window = [...items.values()]
    .filter(item => !hide(item.row) && item.activeAt > (removed.get(item.row.itemKey) ?? 0) && (item.moved || item.leavesAt > now))
    .toSorted((a, b) => b.activeAt - a.activeAt);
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
