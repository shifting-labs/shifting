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
import { useEffect, useSyncExternalStore } from 'react';
import type { AgentTaskPullRequestDto } from '../types';

/** What Focus needs to know about the task behind a row: whether it was archived or deleted, and the pull request it has. */
export type TaskFacts = { gone: boolean; pullRequest: Required<AgentTaskPullRequestDto> | null };

type Known = TaskFacts & { readAt: number };

// ponytail: each task row is read once, again after newer activity or ten minutes; a pushed "task changed" event would replace the timer.
const MAX_AGE_MS = 10 * 60_000;
const known = new Map<string, Known>();
const reading = new Set<string>();
const listeners = new Set<() => void>();
let version = 0;

function changed(): void {
  version += 1;
  for (const listener of listeners) listener();
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

async function readTaskFacts(taskId: string, workspaceId: string): Promise<TaskFacts> {
  const task = await window.bridge.getAgentTask(taskId, workspaceId);
  const gone = task.archivedAt !== null;
  const pull = task.pullRequest;
  if (pull == null) return { gone, pullRequest: null };
  let repo = pull.repo;
  if (repo === undefined) {
    // Older hosts only name the checkout in Recent. A fork's pull requests belong to the monitored repository.
    const workspace = await window.bridge.getWorkspace(workspaceId);
    repo = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
  }
  return { gone, pullRequest: { ...pull, repo } };
}

/** The facts of every task row in Focus, read from the local backend, never from the task's provider. */
export function useTaskFacts(rows: { taskId: string; workspaceId: string; activeAt: number }[]): ReadonlyMap<string, TaskFacts> {
  useSyncExternalStore(subscribe, () => version, () => version);
  const wanted = rows.map(row => `${row.taskId}\u0000${row.workspaceId}\u0000${row.activeAt}`).join('\u0001');
  useEffect(() => {
    const now = Date.now();
    for (const entry of wanted === '' ? [] : wanted.split('\u0001')) {
      const [taskId, workspaceId, activeAt] = entry.split('\u0000');
      const facts = known.get(taskId);
      if (reading.has(taskId) || facts !== undefined && (facts.gone || facts.readAt > Number(activeAt) && now - facts.readAt < MAX_AGE_MS)) continue;
      reading.add(taskId);
      // A failed read keeps the row as it was until the next one, rather than guessing the task is gone.
      readTaskFacts(taskId, workspaceId)
        .then(task => { known.set(taskId, { ...task, readAt: Date.now() }); },
          () => { known.set(taskId, { gone: false, pullRequest: facts?.pullRequest ?? null, readAt: Date.now() }); })
        .finally(() => { reading.delete(taskId); changed(); });
    }
  }, [wanted]);
  return known;
}

/** A task archived or deleted from the work list leaves Focus at once, before any read says so. */
export function markTaskGone(taskId: string): void {
  known.set(taskId, { gone: true, pullRequest: known.get(taskId)?.pullRequest ?? null, readAt: Date.now() });
  changed();
}

/** Archives a task from its Focus row; it stays in Tasks. */
export async function archiveTask(taskId: string, workspaceId: string): Promise<void> {
  const task = await window.bridge.getAgentTask(taskId, workspaceId);
  if (task.archivedAt === null) await window.bridge.archiveAgentTask(taskId, workspaceId, task.version, true);
  markTaskGone(taskId);
}
