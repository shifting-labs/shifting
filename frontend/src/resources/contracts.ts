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
// What the backend and Electron main report to the Resources page.

export type ProcessRootDto = { pid: number; taskId: string; role: 'EDITOR' | 'AGENT' };
export type ResourceProcessesDto = { backendPid: number; roots: ProcessRootDto[] };

export type TaskDiskDto = { taskId: string; worktreeBytes: number; buildBytes: number; editorBytes: number; staleEditorBytes: number; clearableEditorBytes: number; runtimeBytes: number };
export type ResourceDiskDto = {
  measuring: boolean;
  measuredAt: string | null;
  tasks: TaskDiskDto[];
  repositoryBytes: number;
  databaseBytes: number;
  appDataBytes: number;
  oldFolders: number;
  oldFolderBytes: number;
  freeBytes: number;
  volumeBytes: number;
  /** Electron's part: the in-app browser's cache and each task's editor window storage. */
  webCacheBytes: number;
  editorStorageBytes: Record<string, number>;
};

export type ResourceTaskState = 'RUNNING' | 'WAITING' | 'BLOCKED' | 'OPEN' | 'FINISHED';
export type ResourceTaskDto = {
  id: string;
  workspaceId: string;
  title: string;
  repository: string;
  agent: string;
  kind: 'TASK' | 'REVIEW' | 'CHERRY_PICK' | 'CI_FIX';
  state: ResourceTaskState;
  worktree: string | null;
  worktreeOwnerId: string | null;
  finishedAt: string | null;
  deleteAfter: string | null;
  workedMillis: number;
  inputTokens: number;
  cachedInputTokens: number;
  outputTokens: number;
  cost: number | null;
  unpriced: boolean;
  pageSeconds: number;
  editorSeconds: number;
  terminalSeconds: number;
  uncommitted: boolean;
  unpushed: number;
};
export type ResourcePeriod = 'TODAY' | 'D7' | 'D30' | 'ALL';
export type ResourceTasksDto = { tasks: ResourceTaskDto[]; days: Array<{ day: string; seconds: number }> };

const object = (value: unknown): Record<string, unknown> => value !== null && typeof value === 'object' ? value as Record<string, unknown> : {};
const number = (value: unknown): number => typeof value === 'number' && Number.isFinite(value) ? value : 0;
const text = (value: unknown): string | null => typeof value === 'string' ? value : null;
const list = (value: unknown): unknown[] => Array.isArray(value) ? value : [];

export function parseResourceProcesses(value: unknown): ResourceProcessesDto {
  const source = object(value);
  const roots = list(source.roots).map(object).flatMap((root): ProcessRootDto[] => {
    const pid = number(root.pid);
    const taskId = text(root.taskId);
    const role = root.role === 'EDITOR' ? 'EDITOR' : root.role === 'AGENT' ? 'AGENT' : null;
    return pid > 0 && taskId && role ? [{ pid, taskId, role }] : [];
  });
  return { backendPid: number(source.backendPid), roots };
}

/** Memory footprint bytes by process id; processes the backend may not read are missing. */
export function parseFootprints(value: unknown): Map<number, number> {
  const footprints = new Map<number, number>();
  for (const [pid, bytes] of Object.entries(object(value))) {
    if (/^\d+$/.test(pid) && typeof bytes === 'number' && Number.isFinite(bytes) && bytes >= 0) footprints.set(Number(pid), bytes);
  }
  return footprints;
}

export function parseResourceDisk(value: unknown): Omit<ResourceDiskDto, 'webCacheBytes' | 'editorStorageBytes'> {
  const source = object(value);
  return {
    measuring: source.measuring === true,
    measuredAt: text(source.measuredAt),
    tasks: list(source.tasks).map(object).flatMap(task => {
      const taskId = text(task.taskId);
      return taskId ? [{ taskId, worktreeBytes: number(task.worktreeBytes), buildBytes: number(task.buildBytes), editorBytes: number(task.editorBytes),
        staleEditorBytes: number(task.staleEditorBytes), clearableEditorBytes: number(task.clearableEditorBytes), runtimeBytes: number(task.runtimeBytes) }] : [];
    }),
    repositoryBytes: number(source.repositoryBytes),
    databaseBytes: number(source.databaseBytes),
    appDataBytes: number(source.appDataBytes),
    oldFolders: number(source.oldFolders),
    oldFolderBytes: number(source.oldFolderBytes),
    freeBytes: number(source.freeBytes),
    volumeBytes: number(source.volumeBytes),
  };
}

const STATES: ResourceTaskState[] = ['RUNNING', 'WAITING', 'BLOCKED', 'OPEN', 'FINISHED'];
const KINDS: ResourceTaskDto['kind'][] = ['TASK', 'REVIEW', 'CHERRY_PICK', 'CI_FIX'];

export function parseResourceTasks(value: unknown): ResourceTasksDto {
  const source = object(value);
  const tasks = list(source.tasks).map(object).flatMap((task): ResourceTaskDto[] => {
    const id = text(task.id);
    const workspaceId = text(task.workspaceId);
    const state = STATES.find(item => item === task.state);
    if (!id || !workspaceId || !state) return [];
    return [{
      id,
      workspaceId,
      title: text(task.title) ?? '',
      repository: text(task.repository) ?? '',
      agent: text(task.agent) ?? '',
      kind: KINDS.find(item => item === task.kind) ?? 'TASK',
      state,
      worktree: text(task.worktree),
      worktreeOwnerId: text(task.worktreeOwnerId),
      finishedAt: text(task.finishedAt),
      deleteAfter: text(task.deleteAfter),
      workedMillis: number(task.workedMillis),
      inputTokens: number(task.inputTokens),
      cachedInputTokens: number(task.cachedInputTokens),
      outputTokens: number(task.outputTokens),
      cost: typeof task.cost === 'number' && Number.isFinite(task.cost) ? task.cost : null,
      unpriced: task.unpriced === true,
      pageSeconds: number(task.pageSeconds),
      editorSeconds: number(task.editorSeconds),
      terminalSeconds: number(task.terminalSeconds),
      uncommitted: task.uncommitted === true,
      unpushed: number(task.unpushed),
    }];
  });
  const days = list(source.days).map(object).flatMap(day => {
    const date = text(day.day);
    return date ? [{ day: date, seconds: number(day.seconds) }] : [];
  });
  return { tasks, days };
}
