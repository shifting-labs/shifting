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
import { Button } from '@shifting/ui/slate';
import { useEffect, useState } from 'react';
import { Check, ChevronDown, ChevronRight, ChevronUp, LoaderCircle } from 'lucide-react';
import { subscribeRunningTasks } from '../agents/RunningTasks';
import { visibleRunningTasks, workingTaskType, type RunningTask } from '../agents/runningTaskModel';
import { TASK_TYPES } from '../agents/taskList';
import { useNow } from '../useNow';
import { useLive } from './Cards';
import { workspaceAgentTaskRoute } from '../workspaces/model';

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

/** The tasks at work under Home's composer, one line each, newest first. A click opens a line to its newest steps; one is open at a time. */
export default function RunningLog() {
  const tasks = useRunning();
  const [open, setOpen] = useState<string | null>(null);
  if (tasks === null || tasks.length === 0) return null;
  return (
    <section className="run-log" aria-label="Running tasks">
      {tasks.map(task => (
        <RunningLine key={task.id} task={task} open={open === task.id} onToggle={() => setOpen(current => current === task.id ? null : task.id)} />
      ))}
    </section>
  );
}

/** One task at work: its title, what it does now and how long it has run; open, its newest steps and Open, which shows all of it. */
export function RunningLine({ task, open, onToggle }: { task: RunningTask; open: boolean; onToggle: () => void }) {
  const { step, steps } = useLive(task.id);
  const now = useNow(true);
  const doing = step?.text ?? 'Working';
  const type = TASK_TYPES[workingTaskType(task.kind)].label;
  const shown = steps.length > 0 ? steps : [{ text: doing, startedAt: 0, endedAt: null }];
  return (
    <div className="run-log__task">
      <button type="button" className="run-log__line" aria-expanded={open} title={`${type} · ${task.title} · ${task.repository} · ${doing}`} onClick={onToggle}>
        <LoaderCircle size={16} className="run-log__spin" role="img" aria-label={`${type}, running`} />
        <span className="run-log__title">{task.title}</span>
        <span className="run-log__now">{open ? '' : doing}</span>
        <span role="timer" className="run-log__clock">{clockLength(now - Date.parse(task.startedAt))}</span>
        {open ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
      </button>
      {open && (
        <div className="run-log__open">
          <ol className="run-log__steps" aria-label="Newest steps">
            {shown.map((each, index) => (
              <li key={index} className={each.endedAt === null ? 'is-live' : undefined} title={each.text}>
                {each.endedAt === null ? <ChevronRight size={14} aria-hidden="true" /> : <Check size={14} aria-hidden="true" />}
                <span>{each.text}</span>
              </li>
            ))}
          </ol>
          <Button variant="ghost" size="sm" type="button" className="run-log__more" title="Every step, Stop, a message to the agent and its conversation"
            onClick={() => { window.location.hash = workspaceAgentTaskRoute(task.workspaceId, task.id); }}>Open</Button>
        </div>
      )}
    </div>
  );
}
