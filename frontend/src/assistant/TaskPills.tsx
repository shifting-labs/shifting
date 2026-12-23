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
import { useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { ArrowUpRight, Check, ChevronDown, ChevronRight, ChevronUp, CircleHelp, LoaderCircle, TriangleAlert, X } from 'lucide-react';
import AssistantNotes from '../agents/AssistantNotes';
import type { RunningTask } from '../agents/runningTaskModel';
import { taskTarget, useRunningTasks } from '../agents/RunningTasks';
import { TaskTypeIcon } from '../agents/TaskListCards';
import { TASK_TYPES, type TaskType } from '../agents/taskList';
import { IconButton } from '../cards/Card';
import { zoomReference } from '../githubReference';
import { openTarget } from '../home/TodayList';
import { repoName } from '../home/work';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import { laneLabel } from '../settings/model';
import { ago } from '@shifting/ui/relativeTime';
import { useNow } from '../useNow';
import { ApprovalCard, NoticeCard, ReplyBox, StopButton, SubjectIcon, sendToTask, useLive } from './Cards';
import { taskPills, type PillState, type TaskPill } from './model';
import { ResultCard, type CardHost } from './ResultCards';
import { inDecision, laneOf } from './results';
import { SmallCard, UnlessBeside } from './SmallCard';
import { useDigests } from './useDigests';
import '../css/assistant.css';

/** How many pills show beside the bar before the rest fold into +N. */
const SHOWN = 3;
// Under this, the pills would push into a page's own top bar, such as Home's tabs beside the work list, so they fold into one count.
const WIDE = '(min-width: 1800px)';
const NO_NOTICES: AppNotice[] = [];

/** A length of time as a clock shows it: m:ss, or h:mm:ss past an hour. */
export function clockLength(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  const pad = (value: number) => String(value).padStart(2, '0');
  const hours = Math.floor(seconds / 3600);
  return hours > 0 ? `${hours}:${pad(Math.floor(seconds / 60) % 60)}:${pad(seconds % 60)}` : `${Math.floor(seconds / 60)}:${pad(seconds % 60)}`;
}

const STATE_WORDS: Record<PillState, string> = { working: 'Working', waiting: 'Waiting on you', done: 'Done', failed: 'Failed' };

function StateIcon({ state, size = 14 }: { state: PillState; size?: number }) {
  switch (state) {
    case 'working': return <LoaderCircle size={size} className="is-spinning" aria-hidden="true" />;
    case 'waiting': return <CircleHelp size={size} aria-hidden="true" />;
    case 'done': return <Check size={size} aria-hidden="true" />;
    case 'failed': return <TriangleAlert size={size} aria-hidden="true" />;
  }
}

const subscribeWide = (changed: () => void) => {
  const query = window.matchMedia(WIDE);
  query.addEventListener('change', changed);
  return () => query.removeEventListener('change', changed);
};

/**
 * The tasks at work, waiting on the user, or ended with a report not read yet, beside the bar: in a wide window up to three pills, then +N;
 * otherwise one count that lists them. A pill opens its task's report or question, newest steps and a reply box under it.
 */
export default function TaskPills({ notices, onActive }: {
  notices: AppNotice[];
  /** Whether a pill's popover shows, so what is under it gives way as it does for the bar. */
  onActive: (active: boolean) => void;
}) {
  const tasks = useRunningTasks();
  const pills = useMemo(() => taskPills(tasks, notices), [notices, tasks]);
  const wide = useSyncExternalStore(subscribeWide, () => window.matchMedia(WIDE).matches, () => true);
  const shown = wide ? pills.slice(0, SHOWN) : [];
  const rest = wide ? pills.slice(SHOWN) : pills;
  // A task id, 'more' for the folded ones, or nothing.
  const [openId, setOpenId] = useState<string | null>(null);
  const open = pills.find(pill => pill.task.id === openId) ?? null;
  const showing = open !== null || (openId === 'more' && rest.length > 0);
  const root = useRef<HTMLDivElement>(null);

  // Page top bars leave the pills their room beside the bar's.
  useLayoutEffect(() => {
    const node = root.current;
    const page = node?.closest<HTMLElement>('.browser-workspace');
    if (node == null || page == null) return;
    const sized = new ResizeObserver(() => page.style.setProperty('--ask-pills-width', `${node.offsetWidth === 0 ? 0 : node.offsetWidth + 8}px`));
    sized.observe(node);
    return () => { sized.disconnect(); page.style.removeProperty('--ask-pills-width'); };
  }, []);

  useLayoutEffect(() => onActive(showing), [onActive, showing]);
  useEffect(() => {
    if (!showing) return;
    const outside = (event: PointerEvent) => { if (event.target instanceof Node && root.current?.contains(event.target) !== true) setOpenId(null); };
    window.addEventListener('pointerdown', outside, true);
    return () => window.removeEventListener('pointerdown', outside, true);
  }, [showing]);

  if (pills.length === 0) return <div ref={root} className="task-pills" />;
  const toggle = (id: string) => setOpenId(current => current === id ? null : id);
  return (
    <div ref={root} className="task-pills" role="group" aria-label="Tasks"
      onKeyDown={event => {
        if (event.key !== 'Escape' || event.defaultPrevented || !showing) return;
        event.preventDefault();
        setOpenId(null);
      }}>
      {shown.map(pill => (
        <button key={pill.task.id} type="button" className={`task-pill is-${pill.state}`} aria-expanded={openId === pill.task.id}
          title={`${STATE_WORDS[pill.state]} · ${pill.task.title} · ${pill.task.repository}`} onClick={() => toggle(pill.task.id)}>
          <StateIcon state={pill.state} />
          <span className="task-pill__title">{pill.task.title}</span>
          {pill.notice !== null && (pill.state === 'done' || pill.state === 'failed') && <span className="task-pill__dot" aria-label="Report not read yet" />}
        </button>
      ))}
      {rest.length > 0 && (
        <button type="button" className={`task-pill is-count${rest.some(pill => pill.state === 'waiting') ? ' is-waiting' : ''}`} aria-expanded={openId === 'more'}
          aria-label={`${rest.length} ${shown.length > 0 ? 'more ' : ''}${rest.length === 1 ? 'task' : 'tasks'}`} title={rest.map(pill => `${pill.task.title}: ${STATE_WORDS[pill.state]}`).join('\n')} onClick={() => toggle('more')}>
          {wide ? `+${rest.length}` : rest.length}
        </button>
      )}
      {openId === 'more' && rest.length > 0 && (
        <section className="task-pop is-list" aria-label="More tasks">
          {rest.map(pill => (
            <button key={pill.task.id} type="button" className={`task-pop__row is-${pill.state}`} title={`${pill.task.title} · ${pill.task.repository}`} onClick={() => setOpenId(pill.task.id)}>
              <StateIcon state={pill.state} size={16} />
              <span className="task-pop__title">{pill.task.title}</span>
              <span className="task-pop__state">{STATE_WORDS[pill.state]}</span>
            </button>
          ))}
        </section>
      )}
      {open !== null && <TaskPopover key={open.task.id} pill={open} onClose={() => setOpenId(null)} />}
    </div>
  );
}

const KINDS: Record<RunningTask['kind'], TaskType> = { TASK: 'dev', REVIEW: 'review', CHERRY_PICK: 'cherry', CI_FIX: 'ci' };

/** What a task works on: its pull request in its state's colour, else its Jira ticket or its issue, else its repository. */
function TaskPlace({ task: { repository, workspaceId, pullRequestNumber, issueNumber, jiraKey } }: { task: RunningTask }) {
  const [kind, number] = pullRequestNumber !== null ? ['PULL', pullRequestNumber] as const : jiraKey !== null ? ['JIRA', null] as const : ['ISSUE', issueNumber] as const;
  if (number === null && jiraKey === null) return repoName(repository);
  return <><SubjectIcon subject={{ kind, repo: repository, number, workspaceId, accountId: null }} />{kind === 'JIRA' ? jiraKey : `${repoName(repository)} #${number}`}</>;
}

/** One task under its pill: what it reported or asks, its newest steps, Stop, and a box for its next turn. */
function TaskPopover({ pill, onClose }: { pill: TaskPill; onClose: () => void }) {
  const { task, state, notice } = pill;
  const { steps, turnId, brief } = useLive(task.id);
  const [stepsOpen, setStepsOpen] = useState(state === 'working');
  const read = useMemo(() => notice === null ? NO_NOTICES : [notice], [notice]);
  const { digests } = useDigests(read);
  const now = useNow(state === 'working');
  // A review's own task is not interactive, so the task layer refuses it: a review opens its conversation instead.
  const openTask = () => {
    onClose();
    zoomReference(taskTarget(task));
  };
  const host: CardHost = {
    show: target => { onClose(); openTarget(target); },
    openNotice: openTask,
    openUrl: url => { onClose(); void window.bridge.openInAppBrowser(url); },
  };
  const digest = notice === null ? undefined : digests.get(notice.id);
  const type = KINDS[task.kind];
  const about = [notice === null ? null : laneLabel(notice.laneId), state === 'working' ? clockLength(now - Date.parse(task.startedAt))
    : notice === null ? STATE_WORDS[state] : state === 'waiting' ? null : `${STATE_WORDS[state].toLowerCase()} ${ago(notice.occurredAt)}`].filter(part => part !== null);
  return (
    <section className="task-pop" aria-label={task.title}>
      <header className="task-pop__head">
        <span className="task-pop__type" role="img" aria-label={`${TASK_TYPES[type].label} task`} title={`${TASK_TYPES[type].label} task`}><TaskTypeIcon type={type} size={16} /></span>
        <span className="task-pop__title" title={task.title}>{task.title}</span>
        <IconButton label="Open the task" title="Open the task" onClick={openTask}><ArrowUpRight size={16} aria-hidden="true" /></IconButton>
        <IconButton label="Close" title="Close (Esc)" onClick={onClose}><X size={16} aria-hidden="true" /></IconButton>
        <span className="task-pop__meta" title={task.repository}><TaskPlace task={task} />{about.map(part => ` · ${part}`)}</span>
      </header>
      {notice !== null && <UnlessBeside notice={notice} onAnswer={onClose}>
        <SmallCard notice={notice} place="corner">
          {notice.id.startsWith(APPROVAL_NOTICE) ? <ApprovalCard notice={notice} conversation={null} onAnswered={() => {}} onOpen={openTask} />
            : inDecision(notice) ? <NoticeCard notice={notice} digest={digest} onOpen={openTask} onClear={() => window.bridge.removeAppNotice(notice.id)} />
              : <ResultCard notice={notice} lane={laneOf(notice, digest)} digest={digest} host={host} />}
        </SmallCard>
      </UnlessBeside>}
      {steps.length > 0 && (
        <div className="task-pop__steps">
          <button type="button" className="task-pop__fold" aria-expanded={stepsOpen} onClick={() => setStepsOpen(value => !value)}>
            <span>Steps · {steps.length}</span>{stepsOpen ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
          </button>
          {stepsOpen && (
            <ol aria-label="Newest steps">
              {steps.map((each, index) => (
                <li key={index} className={each.endedAt === null ? 'is-live' : undefined} title={each.text}>
                  {each.endedAt === null ? <ChevronRight size={14} aria-hidden="true" /> : <Check size={14} aria-hidden="true" />}
                  <span>{each.text}</span>
                </li>
              ))}
            </ol>
          )}
        </div>
      )}
      {brief !== null && <AssistantNotes notes={brief} />}
      {state === 'working' && task.kind === 'TASK' && turnId !== null && <div className="task-pop__stop"><StopButton turnId={turnId} /></div>}
      {notice === null && task.kind === 'TASK' && <ReplyBox onSend={async (text, key) => { await sendToTask(task.id, text, key); }} onCancel={onClose} />}
    </section>
  );
}
