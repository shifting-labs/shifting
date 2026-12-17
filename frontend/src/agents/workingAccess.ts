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
import { useEffect, useMemo } from 'react';
import { DAY, pullKey } from '../recent/focus';
import { timedKeys } from '../recent/removedRows';
import { WORKING_MS, type RunningTask } from './runningTaskModel';

// A quick look can end before Recent's dwell. Keep its actual time separate from unread results, which track turn end times.
const MAX_FOCUS_WINDOW = 7 * DAY;
const opened = timedKeys('shifting:working-access', MAX_FOCUS_WINDOW);
const screens = new Map<string, RunningTask | null>();
const retainedUntil = new Map<string, number>();
const TASK_ID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;

/** A card can open before the first read tells us which task its pull request or review belongs to. */
export function rememberWorkingTasks(tasks: RunningTask[]): void {
  screens.clear();
  retainedUntil.clear();
  for (const task of tasks) {
    // Even the shortest Focus window returns a day of work. Keep a minute's margin for the poll crossing that boundary.
    retainedUntil.set(task.id, task.expiresAt === null ? Infinity : Date.parse(task.expiresAt) - WORKING_MS + DAY - 60_000);
    if (task.pullRequestNumber !== null) {
      const key = `pr:${pullKey(task.repository, task.pullRequestNumber)}`;
      const known = screens.get(key);
      // Two workspaces can watch the same repository. A direct click knows the task, but a global reference cannot disambiguate it.
      if (known === undefined) screens.set(key, task);
      else if (known?.workspaceId !== task.workspaceId) screens.set(key, null);
    }
    if (task.kind === 'REVIEW') screens.set(`review:${task.targetId}`, task);
    if (task.kind === 'CHERRY_PICK') screens.set(`cherry:${task.targetId}`, task);
  }
  const cutoff = Date.now() - MAX_FOCUS_WINDOW;
  for (const [key, at] of opened.get()) {
    const id = screens.get(key)?.id;
    if (id !== undefined && at > cutoff && at > (opened.get().get(id) ?? 0)) opened.set(id, at);
  }
}

/** Only navigation starts a visit. Rereading the same page while it stays on screen never extends its time. */
export function useWorkingAccess(screen: string | null): void {
  useEffect(() => {
    if (screen === null || !/^(task|pr|review|cherry):/.test(screen)) return;
    if (screen.startsWith('task:')) {
      const id = screen.slice(5);
      if (TASK_ID.test(id) || retainedUntil.has(id)) opened.set(id, Date.now());
    }
    else {
      const task = screens.get(screen);
      if (task !== null) opened.set(task?.id ?? screen, Date.now());
    }
  }, [screen]);
}

/** A second click on the same row need not cause any navigation. */
export function noteWorkingAccess(task: Pick<RunningTask, 'id'>): void {
  opened.set(task.id, Date.now());
}

/** The server returns a whole linked group for any requested task ID. A malformed route must never fail that shared read. */
export function requestedTaskIds(pinned: string[]): string[] {
  const now = Date.now();
  const ids = new Set(pinned);
  const recent = [...opened.get()].filter(([id, at]) => TASK_ID.test(id) && at > now - MAX_FOCUS_WINDOW && at <= now
    && !ids.has(id) && (retainedUntil.get(id) ?? 0) <= now);
  // Bound the query even after restarting, before the first read tells us which tasks need requesting.
  for (const [id] of recent.sort((a, b) => b[1] - a[1]).slice(0, 100)) ids.add(id);
  return [...ids].slice(0, 200);
}

/** A brief visit from outside the work list can be the first sign of an older PR's tasks. */
export function requestedPullKeys(pinned: string[]): string[] {
  const now = Date.now();
  const keys = new Set(pinned);
  for (const [screen, at] of opened.get()) {
    if (screen.startsWith('pr:') && !screens.has(screen) && at > now - WORKING_MS && at <= now) keys.add(screen.slice(3));
  }
  return [...keys].slice(0, 200);
}

/** A split can have its own pull request. Follow both links so the entire group keeps the latest visit. */
export function useWorkingDeadlines(tasks: RunningTask[]): RunningTask[] {
  const visits = opened.useValue();
  return useMemo(() => {
    if (visits.size === 0 || tasks.length === 0) return tasks;
    const groups = new Map<string, Set<string>>();
    for (const task of tasks) {
      const keys = [task.id];
      if (task.parentId !== null) keys.push(task.parentId);
      if (task.pullRequestNumber !== null) keys.push(`pr:${task.workspaceId}#${task.pullRequestNumber}`);
      const group = new Set(keys.flatMap(key => Array.from(groups.get(key) ?? [key])));
      for (const key of group) groups.set(key, group);
    }
    const deadlines = new Map<string, number>();
    const now = Date.now();
    for (const task of tasks) {
      const at = visits.get(task.id);
      // Keep the original visit for Focus after it stops qualifying for Working.
      if (at === undefined || at <= now - MAX_FOCUS_WINDOW || at > now) continue;
      for (const id of groups.get(task.id) ?? []) deadlines.set(id, Math.max(deadlines.get(id) ?? 0, at + WORKING_MS));
    }
    return tasks.map(task => {
      const deadline = deadlines.get(task.id);
      return deadline === undefined || task.expiresAt === null || Date.parse(task.expiresAt) >= deadline ? task
        : { ...task, expiresAt: new Date(deadline).toISOString() };
    });
  }, [tasks, visits]);
}
