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
import { plural } from '@shifting/ui/displayText';
import type { ResourceDiskDto, ResourcePeriod, ResourceTaskDto, ResourceTasksDto, TaskDiskDto } from './contracts';
import type { ProcessUse, ResourceNow } from './sampler';

export const PERIODS: Array<{ value: ResourcePeriod; label: string }> = [
  { value: 'TODAY', label: 'Today' },
  { value: 'D7', label: 'Last 7 days' },
  { value: 'D30', label: 'Last 30 days' },
  { value: 'ALL', label: 'All time' },
];

export type SortKey = 'cpu' | 'memory' | 'disk' | 'worked' | 'yourTime' | 'tokens' | 'cost';
export type Sort = { key: SortKey; descending: boolean } | null;
export type GroupId = 'running' | 'open' | 'finished' | 'app';

export type Row = {
  id: string;
  title: string;
  sub: string;
  state: ResourceTaskDto['state'] | 'APP';
  appPart?: 'backend' | 'windows' | 'web' | 'groups' | 'repositories';
  task?: ResourceTaskDto;
  disk?: TaskDiskDto;
  cpu: number | null;
  memory: number | null;
  diskBytes: number | null;
  worked: number;
  yourTime: number;
  tokens: number;
  cost: number | null;
  processes: ProcessUse[];
};
export type Group = { id: GroupId; name: string; rows: Row[]; cpu: number; memory: number; disk: number; worked: number; yourTime: number; tokens: number; cost: number };

const GROUP_NAMES: Record<GroupId, string> = { running: 'Running', open: 'Open', finished: 'Finished', app: 'Shifting' };

/** Bytes a task holds: its own worktree, editor data and agent files; a borrowed worktree counts on its owner. */
export function taskDiskBytes(disk: TaskDiskDto | undefined, editorStorage: number): number {
  return (disk ? disk.worktreeBytes + disk.editorBytes + disk.staleEditorBytes + disk.runtimeBytes : 0) + editorStorage;
}

function taskRow(task: ResourceTaskDto, now: ResourceNow | null, disk: ResourceDiskDto | null): Row {
  const use = now?.tasks[task.id];
  const own = disk?.tasks.find(item => item.taskId === task.id);
  const finished = task.state === 'FINISHED' && task.finishedAt ? ` · finished ${relativeDays(task.finishedAt)}` : '';
  return {
    id: task.id,
    title: task.title,
    sub: `${task.repository} · ${task.agent}${task.kind === 'REVIEW' ? ' · review' : ''}${finished}`,
    state: task.state,
    task,
    disk: own,
    cpu: now ? use?.cpu ?? 0 : null,
    memory: now ? use?.memoryBytes ?? 0 : null,
    diskBytes: disk ? taskDiskBytes(own, disk.editorStorageBytes[task.id] ?? 0) : null,
    worked: task.workedMillis,
    yourTime: task.pageSeconds + task.editorSeconds + task.terminalSeconds,
    tokens: task.inputTokens + task.outputTokens,
    cost: task.cost,
    processes: use?.processes ?? [],
  };
}

function appRows(now: ResourceNow | null, disk: ResourceDiskDto | null): Row[] {
  const row = (part: NonNullable<Row['appPart']>, title: string, sub: string, use: ProcessUse | null, diskBytes: number | null): Row => ({
    id: `app:${part}`, title, sub, state: 'APP', appPart: part, cpu: use?.cpu ?? (now ? 0 : null), memory: use?.memoryBytes ?? (now ? 0 : null), diskBytes,
    worked: 0, yourTime: 0, tokens: 0, cost: null, processes: [],
  });
  return [
    row('backend', 'Backend', 'Java · its database', now?.app.backend ?? null, disk ? disk.databaseBytes + disk.appDataBytes : null),
    row('windows', 'App windows', 'Electron', now?.app.windows ?? null, null),
    row('web', 'Web pages', 'In-app browser', now?.app.web ?? null, disk ? disk.webCacheBytes : null),
    row('groups', 'Group pages', 'Read for Home, never sleep', now?.app.groups ?? null, null),
    row('repositories', 'Repositories', 'Clones of the repositories you watch', null, disk ? disk.repositoryBytes : null),
  ].map(item => item.appPart === 'repositories' ? { ...item, cpu: null, memory: null } : item);
}

function sortValue(row: Row, key: SortKey): number {
  switch (key) {
    case 'cpu': return row.cpu ?? -1;
    case 'memory': return row.memory ?? -1;
    case 'disk': return row.diskBytes ?? -1;
    case 'worked': return row.worked;
    case 'yourTime': return row.yourTime;
    case 'tokens': return row.tokens;
    case 'cost': return row.cost ?? -1;
  }
}

/** Running tasks first, then open, finished and Shifting's own parts, each sorted when a column is picked. */
export function groupRows(tasks: ResourceTasksDto | null, now: ResourceNow | null, disk: ResourceDiskDto | null, sort: Sort): Group[] {
  const rows = (tasks?.tasks ?? []).map(task => taskRow(task, now, disk));
  const byGroup: Record<GroupId, Row[]> = {
    running: rows.filter(row => row.state === 'RUNNING' || row.state === 'WAITING' || row.state === 'BLOCKED'),
    open: rows.filter(row => row.state === 'OPEN'),
    finished: rows.filter(row => row.state === 'FINISHED'),
    app: appRows(now, disk),
  };
  return (Object.keys(byGroup) as GroupId[]).filter(id => byGroup[id].length > 0).map(id => {
    const list = sort ? [...byGroup[id]].sort((a, b) => (sortValue(a, sort.key) - sortValue(b, sort.key)) * (sort.descending ? -1 : 1)) : byGroup[id];
    const sum = (pick: (row: Row) => number | null) => list.reduce((total, row) => total + (pick(row) ?? 0), 0);
    return { id, name: GROUP_NAMES[id], rows: list, cpu: sum(row => row.cpu), memory: sum(row => row.memory), disk: sum(row => row.diskBytes),
      worked: sum(row => row.worked), yourTime: sum(row => row.yourTime), tokens: sum(row => row.tokens), cost: sum(row => row.cost) };
  });
}

export type Cleanup = { id: 'finished' | 'old' | 'editor' | 'web'; name: string; sub: string; bytes: number; action: 'trash' | 'clear' };

/** What the page can free, largest first; empty kinds are left out. */
export function cleanups(tasks: ResourceTasksDto | null, disk: ResourceDiskDto | null): Cleanup[] {
  if (!disk) return [];
  const finished = (tasks?.tasks ?? []).filter(task => task.state === 'FINISHED' && task.worktree !== null);
  const finishedBytes = finished.reduce((total, task) => total + (disk.tasks.find(item => item.taskId === task.id)?.worktreeBytes ?? 0), 0);
  const editorBytes = disk.tasks.reduce((total, task) => total + task.clearableEditorBytes, 0);
  const items: Cleanup[] = [
    { id: 'finished', name: 'Worktrees of finished tasks', sub: `${plural(finished.length, 'task')} · each deletes by itself when its task's retention ends`, bytes: finishedBytes, action: 'trash' },
    { id: 'old', name: 'Old workspace folders', sub: `${plural(disk.oldFolders, 'folder')} an older database left`, bytes: disk.oldFolderBytes, action: 'trash' },
    { id: 'editor', name: 'Editor data of closed tasks', sub: 'Made again if you open the editor', bytes: editorBytes, action: 'clear' },
    { id: 'web', name: 'Web page cache', sub: 'In-app browser', bytes: disk.webCacheBytes, action: 'clear' },
  ];
  return items.filter(item => item.bytes > 0);
}

export type DiskSegment = { id: 'tasks' | 'repositories' | 'app' | 'free'; name: string; bytes: number };

/** Shifting's disk split four ways; "Can free" is what the clean-up card offers. */
export function diskSegments(tasks: ResourceTasksDto | null, disk: ResourceDiskDto | null): DiskSegment[] {
  if (!disk) return [];
  const offered = cleanups(tasks, disk);
  const freeable = offered.reduce((total, item) => total + item.bytes, 0);
  // Task folders that can be freed count once, under "Can free".
  const taskPart = offered.filter(item => item.id === 'finished' || item.id === 'editor').reduce((total, item) => total + item.bytes, 0);
  const allTasks = disk.tasks.reduce((total, task) => total + taskDiskBytes(task, disk.editorStorageBytes[task.taskId] ?? 0), 0);
  return [
    { id: 'tasks', name: 'Tasks', bytes: Math.max(0, allTasks - taskPart) },
    { id: 'repositories', name: 'Repositories', bytes: disk.repositoryBytes },
    { id: 'app', name: 'App data', bytes: disk.databaseBytes + disk.appDataBytes },
    { id: 'free', name: 'Can free', bytes: freeable },
  ];
}

export function relativeDays(iso: string, now = Date.now()): string {
  const days = Math.floor((now - Date.parse(iso)) / 86_400_000);
  return days <= 0 ? 'today' : days === 1 ? 'yesterday' : `${days} days ago`;
}

export function bytes(value: number | null): string {
  if (value === null || value <= 0) return '';
  const mb = value / 1024 / 1024;
  if (mb < 1) return `${Math.max(1, Math.round(value / 1024))} KB`;
  const gb = mb / 1024;
  return mb < 999.5 ? `${Math.round(mb)} MB` : gb < 99.95 ? `${gb.toFixed(1)} GB` : `${Math.round(gb)} GB`;
}

export function percent(value: number | null): string {
  if (value === null || value <= 0) return '';
  return value < 0.05 ? '<0.1%' : value < 10 ? `${value.toFixed(1)}%` : `${Math.round(value)}%`;
}

export function minutes(milliseconds: number): string {
  const total = Math.round(milliseconds / 60_000);
  if (total <= 0) return '';
  return total < 60 ? `${total}m` : `${Math.floor(total / 60)}h ${String(total % 60).padStart(2, '0')}m`;
}

export function tokens(value: number): string {
  if (value <= 0) return '';
  return value >= 1_000_000 ? `${(value / 1_000_000).toFixed(1)}M` : value >= 1000 ? `${Math.round(value / 1000)}K` : String(value);
}

export function cost(value: number | null, unpriced: boolean, hasTokens: boolean): string {
  if (value !== null && value > 0) return `$${value.toFixed(2)}`;
  return unpriced && hasTokens ? '—' : '';
}

/** Share of the largest value in its column, for the thin bar under a number; tiny values still show a sliver. */
export function share(value: number | null, largest: number): string {
  return value && largest > 0 ? `${Math.max(4, Math.round(value / largest * 100))}%` : '0%';
}
