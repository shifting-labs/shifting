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
import { runningTaskRoute, useRunningTasks } from '../agents/RunningTasks';
import { IconButton } from '../cards/Card';
import { zoomReference } from '../githubReference';
import { openTarget } from '../home/TodayList';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import { useNow } from '../useNow';
import { ApprovalCard, NoticeCard, ReplyBox, StopButton, sendToTask, useLive } from './Cards';
import { taskPills, type PillState, type TaskPill } from './model';
import { ResultCard, type CardHost } from './ResultCards';
import { inDecision, laneOf } from './results';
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
          title={rest.map(pill => `${pill.task.title}: ${STATE_WORDS[pill.state]}`).join('\n')} onClick={() => toggle('more')}>
          {wide ? `+${rest.length}` : `${rest.length} ${rest.length === 1 ? 'task' : 'tasks'}`}
        </button>
      )}
      {openId === 'more' && rest.length > 0 && (
        <section className="task-pop is-list" aria-label="More tasks">
          {rest.map(pill => (
            <button key={pill.task.id} type="button" className="task-pop__row" onClick={() => setOpenId(pill.task.id)}>
              <span className={`task-pop__tile is-${pill.state}`}><StateIcon state={pill.state} /></span>
              <span className="task-pop__name">
                <span className="task-pop__title">{pill.task.title}</span>
                <span className="task-pop__meta">{pill.task.repository} · {STATE_WORDS[pill.state]}</span>
              </span>
            </button>
          ))}
        </section>
      )}
      {open !== null && <TaskPopover key={open.task.id} pill={open} onClose={() => setOpenId(null)} />}
    </div>
  );
}

/** One task under its pill: what it reported or asks, its newest steps, Stop, and a box for its next turn. */
function TaskPopover({ pill, onClose }: { pill: TaskPill; onClose: () => void }) {
  const { task, state, notice } = pill;
  const { steps, turnId, brief } = useLive(task.id);
  const [stepsOpen, setStepsOpen] = useState(state === 'working');
  const [failure, setFailure] = useState<string | null>(null);
  const read = useMemo(() => notice === null ? NO_NOTICES : [notice], [notice]);
  const { digests } = useDigests(read);
  const now = useNow(state === 'working');
  // A review's own task is not interactive, so the task layer refuses it: a review opens its conversation instead.
  const openTask = () => {
    onClose();
    if (task.kind === 'TASK') zoomReference({ kind: 'task', taskId: task.id, workspaceId: task.workspaceId });
    else if (task.kind === 'REVIEW') zoomReference({ kind: 'review', reviewId: task.targetId, workspaceId: task.workspaceId });
    else window.location.hash = runningTaskRoute(task);
  };
  const host: CardHost = {
    show: target => { onClose(); openTarget(target); },
    openNotice: openTask,
    openUrl: url => { onClose(); void window.bridge.openInAppBrowser(url); },
  };
  const digest = notice === null ? undefined : digests.get(notice.id);
  return (
    <section className="task-pop" aria-label={task.title}>
      <header className="task-pop__head">
        <span className={`task-pop__tile is-${state}`}><StateIcon state={state} size={16} /></span>
        <span className="task-pop__name">
          <span className="task-pop__title" title={task.title}>{task.title}</span>
          <span className="task-pop__meta">
            {task.repository} · {STATE_WORDS[state]}{state === 'working' || state === 'waiting' ? ` · ${clockLength(now - Date.parse(task.startedAt))}` : ''}
          </span>
        </span>
        <IconButton label="Open the task" title="Open the task" onClick={openTask}><ArrowUpRight size={16} aria-hidden="true" /></IconButton>
        <IconButton label="Close" title="Close (Esc)" onClick={onClose}><X size={16} aria-hidden="true" /></IconButton>
      </header>
      {notice !== null && (notice.id.startsWith(APPROVAL_NOTICE)
        ? <ApprovalCard notice={notice} conversation={null} onAnswered={() => {}} onOpen={openTask} />
        : inDecision(notice) ? <NoticeCard notice={notice} digest={digest} onOpen={openTask}
          onClear={() => { void window.bridge.removeAppNotice(notice.id).catch(() => setFailure('Unable to clear this notice.')); }} />
          : <ResultCard notice={notice} lane={laneOf(notice, digest)} digest={digest} host={host} />)}
      {steps.length > 0 && (
        <div className="task-pop__steps">
          <button type="button" className="task-pop__fold" aria-expanded={stepsOpen} onClick={() => setStepsOpen(value => !value)}>
            Steps · {steps.length}{stepsOpen ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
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
      {failure !== null && <p className="assistant-error" role="alert">{failure}</p>}
    </section>
  );
}
