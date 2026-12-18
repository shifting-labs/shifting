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
export const WORKING_MS = 8 * 3_600_000;

export type RunningTask = {
  id: string;
  workspaceId: string;
  title: string;
  repository: string;
  kind: 'TASK' | 'REVIEW' | 'CHERRY_PICK' | 'CI_FIX';
  targetId: string;
  status: 'RUNNING' | 'WAITING' | 'COMPLETED' | 'FAILED' | 'STOPPED' | 'BLOCKED';
  startedAt: string;
  expiresAt: string | null;
  pullRequestNumber: number | null;
  pullRequestTitle?: string | null;
  branch: string | null;
  /** The task this one was split from, when that one is listed too. */
  parentId: string | null;
  /** When its own last turn ended; {@code expiresAt} is its chain's. */
  endedAt: string | null;
  model: string | null;
  issueNumber: number | null;
  jiraKey: string | null;
  /** Handed a Slack thread: the Assistant's one line on what it does there. */
  slack?: string | null;
  /** Waits for a task split from it to merge. */
  waiting: boolean;
};

/** Home task pills, the Working sidebar and the Assistant show work as Review or Development. */
export function workingTaskType(kind: RunningTask['kind']): 'review' | 'dev' {
  return kind === 'REVIEW' ? 'review' : 'dev';
}

export const RUNNING_TASK_LABELS: Record<RunningTask['status'], string> = {
  RUNNING: 'Running', WAITING: 'Needs you', COMPLETED: 'Finished', FAILED: 'Failed', STOPPED: 'Stopped', BLOCKED: 'Needs recovery',
};

/** Leave room for the HTTP headers even when the user has many pins and quick visits. */
export function runningTaskQueries(pinned: unknown, pulls: unknown): string[] {
  const queries: string[] = [];
  let query = '';
  for (const [key, values] of [['pinned', pinned], ['pull', pulls]] as const) {
    if (!Array.isArray(values)) continue;
    for (const value of values.slice(0, 200)) {
      if (typeof value !== 'string' || !value.trim()) continue;
      const param = `${key}=${encodeURIComponent(value)}`;
      if (param.length >= 6000) continue;
      if (query.length + 1 + param.length > 6000) {
        queries.push(query);
        query = '';
      }
      query += (query ? '&' : '?') + param;
    }
  }
  return [...queries, query];
}

/** Copy only sidebar fields across IPC, never runtime paths or provider data. */
export function parseRunningTasks(value: unknown): RunningTask[] {
  if (!Array.isArray(value)) throw new Error('Invalid running tasks');
  return value.map(raw => {
    if (raw === null || typeof raw !== 'object') throw new Error('Invalid running task');
    const item = raw as Record<string, unknown>;
    for (const key of ['id', 'workspaceId', 'title', 'repository', 'targetId', 'startedAt']) {
      if (typeof item[key] !== 'string' || !(item[key] as string).trim()) throw new Error('Invalid running task field');
    }
    if (!['TASK', 'REVIEW', 'CHERRY_PICK', 'CI_FIX'].includes(String(item.kind))
      || !Object.hasOwn(RUNNING_TASK_LABELS, String(item.status))
      || item.kind === 'CI_FIX' && (!Number.isSafeInteger(Number(item.targetId)) || Number(item.targetId) < 1)
      || !Number.isFinite(Date.parse(item.startedAt as string))
      || item.expiresAt !== null && (typeof item.expiresAt !== 'string' || !Number.isFinite(Date.parse(item.expiresAt)))
      || item.pullRequestNumber !== null && (!Number.isSafeInteger(item.pullRequestNumber) || Number(item.pullRequestNumber) < 1)
      || item.pullRequestTitle !== undefined && !optionalText(item.pullRequestTitle)
      || item.slack !== undefined && !optionalText(item.slack)
      || item.branch !== null && (typeof item.branch !== 'string' || !item.branch.trim())
      || !optionalText(item.parentId) || !optionalText(item.model) || !optionalText(item.jiraKey)
      || item.endedAt !== null && (typeof item.endedAt !== 'string' || !Number.isFinite(Date.parse(item.endedAt)))
      || item.issueNumber !== null && (!Number.isSafeInteger(item.issueNumber) || Number(item.issueNumber) < 1)
      || typeof item.waiting !== 'boolean') {
      throw new Error('Invalid running task state');
    }
    const { id, workspaceId, title, repository, kind, targetId, status, startedAt, expiresAt, pullRequestNumber, pullRequestTitle, branch, parentId, endedAt, model, issueNumber,
      jiraKey, slack, waiting } = item;
    return { id, workspaceId, title, repository, kind, targetId, status, startedAt, expiresAt, pullRequestNumber, pullRequestTitle, branch, parentId, endedAt, model, issueNumber,
      jiraKey, slack, waiting } as RunningTask;
  });
}

function optionalText(value: unknown): boolean {
  return value === null || typeof value === 'string' && value.trim() !== '';
}

/** Running, needing the user, or blocked: work that keeps its chain in Working. */
export function isLive(task: RunningTask): boolean {
  return task.status === 'RUNNING' || task.status === 'WAITING' || task.status === 'BLOCKED';
}

export type TaskNode = { task: RunningTask; children: TaskNode[] };

/** Rows nested under the task they were split from, in the list's order; a row whose source is not listed is a root. */
export function taskTree(tasks: RunningTask[], { groupPulls, leftOut }: { groupPulls?: boolean; leftOut?: ReadonlySet<string> } = {}): TaskNode[] {
  const nodes = new Map<string, TaskNode>(tasks.map(task => [task.id, { task, children: [] }]));
  // In Detailed, a split's reviews and fixes sit beside it under its PR, even though they have no split parent themselves.
  const splitParents = new Map<string, TaskNode>();
  if (groupPulls) {
    for (const task of tasks) {
      if (!standsForPullRequest(task) || task.parentId === null) continue;
      const parent = nodes.get(task.parentId);
      if (parent) splitParents.set(`${task.workspaceId}#${task.pullRequestNumber}`, parent);
    }
  }
  const roots: TaskNode[] = [];
  for (const node of nodes.values()) {
    const { task } = node;
    if (leftOut?.has(task.id)) continue;
    const parent = task.parentId !== null ? nodes.get(task.parentId)
      : task.kind === 'REVIEW' || task.kind === 'CI_FIX' ? splitParents.get(`${task.workspaceId}#${task.pullRequestNumber}`) : undefined;
    (parent === undefined || parent === node ? roots : parent.children).push(node);
  }
  return roots;
}

/** A finished row the user removed from Working stays out until its work starts again or ends later. */
export function removedFromRunning(task: RunningTask, removed: ReadonlyMap<string, number>): boolean {
  const at = removed.get(runningRowKey(task));
  return at !== undefined && !isLive(task) && Date.parse(task.endedAt ?? task.startedAt) <= at;
}

/** A Working row's key in the list's removed rows, apart from Focus's item keys. */
export function runningRowKey(task: RunningTask): string {
  return `running:${task.id}`;
}

/** How long the list remembers opened results. Older results count as opened. */
export const OPENED_KEPT_MS = 7 * 24 * 3_600_000;
/** The opened times' entry for when they were first kept: results from before then count as opened. */
export const OPENED_SINCE = 'since';

/** Finished since the user last opened it: its row carries a blue dot until they do. */
export function unreadResult(task: RunningTask, opened: ReadonlyMap<string, number>, now: number): boolean {
  return task.status === 'COMPLETED'
    && Date.parse(task.endedAt ?? task.startedAt) > Math.max(opened.get(task.id) ?? 0, opened.get(OPENED_SINCE) ?? 0, now - OPENED_KEPT_MS);
}

/** A fold keeps the dot of any unread result it hides, including tasks nested more than one level down. */
export function hasUnreadResult(nodes: TaskNode[], opened: ReadonlyMap<string, number>, now: number): boolean {
  return nodes.some(node => unreadResult(node.task, opened, now) || hasUnreadResult(node.children, opened, now));
}

/** Every task under a node, depth first. */
export function descendants(node: TaskNode): RunningTask[] {
  return node.children.flatMap(child => [child.task, ...descendants(child)]);
}

/** A development task or backport that opened a pull request is listed as that pull request. */
export function standsForPullRequest(task: RunningTask): task is RunningTask & { pullRequestNumber: number } {
  return (task.kind === 'TASK' || task.kind === 'CHERRY_PICK') && task.pullRequestNumber !== null;
}

/** A workspace identifies the hosting connection when two remotes share a repository name. */
export function tasksOnPull(tasks: RunningTask[], repo: string, number: number, workspaceId?: string | null): RunningTask[] {
  const matches = tasks.filter(task => task.pullRequestNumber === number && task.repository.toLowerCase() === repo.toLowerCase()
    && (workspaceId == null || task.workspaceId === workspaceId));
  return workspaceId == null && matches.some(task => task.workspaceId !== matches[0].workspaceId) ? [] : matches;
}

/** Settled, with nothing under it still live: what folds into a branch's "N finished" line and what archive takes. */
export function settledBranch(node: TaskNode): boolean {
  return !isLive(node.task) && !descendants(node).some(isLive);
}

/** What a folded branch rolls up: how many tasks are under it, and how many of those run or need the user. */
export function rollup(node: TaskNode): { total: number; running: number; needsYou: number } {
  const under = descendants(node);
  return { total: under.length, running: under.filter(task => task.status === 'RUNNING').length,
    needsYou: under.filter(task => task.status === 'WAITING' || task.status === 'BLOCKED').length };
}

export function visibleRunningTasks(tasks: RunningTask[], now: number): RunningTask[] {
  return tasks.filter(task => task.expiresAt === null || Date.parse(task.expiresAt) > now)
    .sort((left, right) => Number(left.expiresAt !== null) - Number(right.expiresAt !== null)
      || Date.parse(right.startedAt) - Date.parse(left.startedAt) || left.id.localeCompare(right.id));
}
