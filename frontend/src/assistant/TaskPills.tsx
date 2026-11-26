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
import { useEffect, useRef, useState } from 'react';
import { subscribeRunningTasks } from '../agents/RunningTasks';
import { visibleRunningTasks, workingTaskType, type RunningTask } from '../agents/runningTaskModel';
import { TaskTypeIcon } from '../agents/TaskListCards';
import { TASK_TYPES } from '../agents/taskList';
import { useNow } from '../useNow';
import { useLive } from './Cards';
import { openAssistant } from './model';

/** How long a task that just started keeps the accent border it arrives with. */
const FRESH_MS = 1600;

/** A length of time as a clock shows it: m:ss, or h:mm:ss past an hour. */
export function clockLength(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  const pad = (value: number) => String(value).padStart(2, '0');
  const hours = Math.floor(seconds / 3600);
  return hours > 0 ? `${hours}:${pad(Math.floor(seconds / 60) % 60)}:${pad(seconds % 60)}` : `${Math.floor(seconds / 60)}:${pad(seconds % 60)}`;
}

/** The tasks at work, newest first; null until the first read answers. */
function useRunning(): RunningTask[] | null {
  const [tasks, setTasks] = useState<RunningTask[] | null>(null);
  useEffect(() => subscribeRunningTasks(setTasks), []);
  return tasks === null ? null : visibleRunningTasks(tasks, Date.now()).filter(task => task.status === 'RUNNING');
}

/** Tasks that started since the first read, for a moment; what was already running when Home opened is not news. */
function useFresh(tasks: RunningTask[] | null): ReadonlySet<string> {
  const seen = useRef<Set<string> | null>(null);
  const [fresh, setFresh] = useState<ReadonlySet<string>>(new Set());
  const key = tasks?.map(task => task.id).join(',') ?? null;
  useEffect(() => {
    if (tasks === null) return;
    if (seen.current === null) { seen.current = new Set(tasks.map(task => task.id)); return; }
    const known = seen.current;
    const added = tasks.map(task => task.id).filter(id => !known.has(id));
    if (added.length === 0) return;
    added.forEach(id => known.add(id));
    setFresh(current => new Set([...current, ...added]));
    // Not cleared on the next change: a task that arrives meanwhile must not keep this one marked.
    window.setTimeout(() => setFresh(current => new Set([...current].filter(id => !added.includes(id)))), FRESH_MS);
    // The key holds every id the effect reads.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return fresh;
}

/**
 * The tasks at work under Home's composer, two to a row, with their type, current step, elapsed time, and a moving line.
 * A click opens the task in the Assistant's Running.
 */
export default function TaskPills() {
  const tasks = useRunning();
  const fresh = useFresh(tasks);
  if (tasks === null || tasks.length === 0) return null;
  return (
    <div className="task-pills">
      <span className="task-pills__label">Tasks</span>
      <div role="list" aria-label="Running tasks" className="task-pills__list">
        {tasks.map(task => <TaskPill key={task.id} task={task} fresh={fresh.has(task.id)} />)}
      </div>
    </div>
  );
}

export function TaskPill({ task, fresh }: { task: RunningTask; fresh: boolean }) {
  const { step } = useLive(task.id);
  const now = useNow(true);
  const doing = step?.text ?? 'Working';
  const type = workingTaskType(task.kind);
  return (
    <button type="button" role="listitem" className={`task-pill${fresh ? ' is-new' : ''}`} title={`${task.title} · ${task.repository} · ${doing}. Click for details.`}
      onClick={() => openAssistant({ view: 'running', card: task.id })}>
      <span className="task-pill__type" role="img" aria-label={TASK_TYPES[type].label}><TaskTypeIcon type={type} size={15} /></span>
      <span className="task-pill__title">{task.title}</span>
      <span className="task-pill__now">{doing}</span>
      <span role="timer" className="task-pill__clock">{clockLength(now - Date.parse(task.startedAt))}</span>
      <span className="task-pill__bar" aria-hidden="true"><span /></span>
    </button>
  );
}
