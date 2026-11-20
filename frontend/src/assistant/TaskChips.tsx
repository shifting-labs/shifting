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
import { useEffect, useState } from 'react';
import { Check, X } from 'lucide-react';
import { renderMarkdown } from '../agents/markdown';
import { approvalDecisions, approvalQuestions } from '../agents/model';
import { useRunningTasks } from '../agents/RunningTasks';
import type { RunningTask } from '../agents/runningTaskModel';
import type { AgentPendingApprovalDto, AgentTaskDto, AssistantItemDto, AssistantSummaryDto, AssistantViewDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { useNow } from '../useNow';
import { workspaceAgentTaskRoute } from '../workspaces/model';
import { approvalLines, plainLine, StopButton, useLive } from './Cards';
import { localDay, openAssistant } from './model';
import { firstSentence } from './results';

const DISMISSED_KEY = 'bytequay.assistant.dismissedTasks';
/** As many chips as the row shows, the ones that need the user first. */
const MOST = 6;
const TITLE = 60;

export type ChipState = 'waiting' | 'running' | 'done' | 'failed';
const ORDER: Record<ChipState, number> = { waiting: 0, running: 1, done: 2, failed: 2 };

/** What a conversation's latest request came to: the request, the task it started, and the newest answer or failure after it. */
export type Work = {
  prompt: string;
  since: number;
  last: number;
  /** The task the request started, with its first turn. */
  task: { id: string; workspaceId: string; repo: string | null; turnId: string | null } | null;
  answer: AssistantItemDto | null;
  failed: string | null;
  /** The newest item is a report that waits on the user's answer. */
  asks: boolean;
};

export function readWork(view: Pick<AssistantViewDto, 'items'>): Work | null {
  const at = view.items.findLastIndex(item => item.kind === 'USER');
  if (at < 0) return null;
  const request = view.items[at];
  const after = view.items.slice(at + 1);
  const receipt = after.findLast(item => item.receipt?.operation === 'START_TASK' && item.receipt.outcome === 'DONE')?.receipt ?? null;
  const started = receipt?.target ?? null;
  const newest = after.at(-1);
  return {
    prompt: request.text,
    since: Date.parse(request.at),
    last: Date.parse((newest ?? request).at),
    task: started?.kind === 'TASK' && started.id !== null && started.workspaceId !== null
      ? { id: started.id, workspaceId: started.workspaceId, repo: started.repo, turnId: receipt?.turnId ?? null } : null,
    answer: after.findLast(item => item.kind === 'REPLY' || item.kind === 'REPORT') ?? null,
    failed: newest?.kind === 'FAILURE' ? newest.text : null,
    asks: newest?.kind === 'REPORT' && (newest.report?.state === 'APPROVAL_REQUIRED' || newest.report?.state === 'ANSWER_REQUIRED'),
  };
}

/**
 * A chip's label, never the raw request when better is known: the task's pull request, then its issue, then the agent's own name for the
 * task; else the request's first line without its @commands, shortened.
 */
export function chipTitle(prompt: string, task: Pick<AgentTaskDto, 'title' | 'titleSource' | 'pullRequest' | 'issueSource'> | null): string {
  if (task?.pullRequest?.title) return task.pullRequest.title;
  if (task?.issueSource?.title) return task.issueSource.title;
  if (task !== null && task.titleSource !== 'PROVISIONAL') return task.title;
  const line = prompt.split('\n').map(each => each.replace(/(^|\s)@[\w-]+/g, ' ').replace(/\s+/g, ' ').trim()).find(each => each !== '') ?? '';
  return line.length <= TITLE ? line : `${line.slice(0, TITLE - 1).trimEnd()}…`;
}

export function chipState(summary: Pick<AssistantSummaryDto, 'running'>, work: Work | null, task: RunningTask | undefined): ChipState {
  if (task?.status === 'WAITING' || task?.status === 'BLOCKED' || work?.asks === true) return 'waiting';
  if (summary.running || task?.status === 'RUNNING') return 'running';
  return work?.failed != null || task?.status === 'FAILED' || task?.status === 'STOPPED' ? 'failed' : 'done';
}

/** A length of time as a clock shows it: m:ss, or h:mm:ss past an hour. */
export function clockLength(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  const pad = (value: number) => String(value).padStart(2, '0');
  const hours = Math.floor(seconds / 3600);
  return hours > 0 ? `${hours}:${pad(Math.floor(seconds / 60) % 60)}:${pad(seconds % 60)}` : `${Math.floor(seconds / 60)}:${pad(seconds % 60)}`;
}

function storedDismissed(): Record<string, string> {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(DISMISSED_KEY) ?? '{}');
    return typeof value === 'object' && value !== null ? value as Record<string, string> : {};
  }
  catch { return {}; }
}

type Read = { work: Work | null; task: AgentTaskDto | null };

/** Each shown conversation's latest request and the task it started, read again whenever the conversation or a task's state moves. */
function useWorks(shown: AssistantSummaryDto[], running: RunningTask[]): ReadonlyMap<string, Read> {
  const [works, setWorks] = useState<ReadonlyMap<string, Read>>(new Map());
  const key = [...shown.map(each => `${each.id}:${each.updatedAt}:${each.running}`), ...running.map(each => `${each.id}:${each.status}`)].join(',');
  useEffect(() => {
    let live = true;
    const ids = key === '' ? [] : shown.map(each => each.id);
    void Promise.all(ids.map(async (id): Promise<[string, Read]> => {
      const work = readWork(await window.bridge.getAssistantConversation(id));
      const task = work?.task == null ? null : await window.bridge.getAgentTask(work.task.id, work.task.workspaceId).catch(() => null);
      return [id, { work, task }];
    })).then(read => { if (live) setWorks(new Map(read)); }, () => undefined);
    return () => { live = false; };
    // The key holds everything a read depends on; the arrays are new on every render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return works;
}

/**
 * Home's work under the composer, a chip each: what it is, where it stands and for how long; a running one shows its step and a thin
 * line, one waiting on an approval offers Allow, a finished one can be dismissed. A click opens its details under the row.
 */
export default function TaskChips({ conversations }: { conversations: AssistantSummaryDto[] }) {
  const [dismissed, setDismissed] = useState(storedDismissed);
  const [open, setOpen] = useState<string | null>(null);
  const tasks = useRunningTasks();
  const today = localDay(Date.now());
  const candidates = conversations.filter(each => each.running || localDay(each.updatedAt) === today && dismissed[each.id] !== each.updatedAt);
  const works = useWorks(candidates, tasks);
  const chips = candidates.map(summary => {
    const read = works.get(summary.id) ?? { work: null, task: null };
    const task = tasks.find(each => each.id === read.work?.task?.id);
    return { summary, ...read, running: task, state: chipState(summary, read.work, task) };
  }).sort((left, right) => ORDER[left.state] - ORDER[right.state] || Date.parse(right.summary.updatedAt) - Date.parse(left.summary.updatedAt)).slice(0, MOST);
  if (chips.length === 0) return null;
  const dismiss = (summary: AssistantSummaryDto) => {
    const next = { ...dismissed, [summary.id]: summary.updatedAt };
    setDismissed(next);
    if (open === summary.id) setOpen(null);
    try { window.localStorage.setItem(DISMISSED_KEY, JSON.stringify(next)); }
    catch { /* Dismissed for this visit. */ }
  };
  return (
    <div className="task-chips" role="group" aria-label="Tasks">
      <span className="task-chips__label">Tasks</span>
      {chips.map(chip => {
        const props = { ...chip, open: open === chip.summary.id, onToggle: () => setOpen(current => current === chip.summary.id ? null : chip.summary.id),
          onDismiss: () => dismiss(chip.summary) };
        return chip.running !== undefined && (chip.state === 'running' || chip.running.status === 'WAITING')
          ? <LiveChip key={chip.summary.id} {...props} task={chip.task} running={chip.running} />
          : <Chip key={chip.summary.id} {...props} step={null} turnId={null} approval={null} />;
      })}
    </div>
  );
}

type ChipProps = {
  summary: AssistantSummaryDto;
  work: Work | null;
  task: AgentTaskDto | null;
  running: RunningTask | undefined;
  state: ChipState;
  open: boolean;
  onToggle: () => void;
  onDismiss: () => void;
};

/** A chip whose task is at work: its newest step, and the approval it waits on. */
function LiveChip(props: ChipProps & { running: RunningTask }) {
  const live = useLive(props.running.id);
  // Until its history is read, the task's first turn is the one it is in.
  const turnId = live.turnId ?? props.work?.task?.turnId ?? null;
  const step = live.step;
  const approval = usePendingApproval(props.running.id, turnId, props.state === 'waiting');
  return <Chip {...props} step={step?.text ?? null} turnId={turnId} approval={approval} />;
}

function usePendingApproval(taskId: string, turnId: string | null, waiting: boolean): AgentPendingApprovalDto | null {
  const [approval, setApproval] = useState<AgentPendingApprovalDto | null>(null);
  useEffect(() => {
    if (!waiting || turnId === null) { setApproval(null); return; }
    let live = true;
    void window.bridge.readAgentPendingApprovals(taskId, turnId).then(pending => { if (live) setApproval(pending.find(each => each.actionable) ?? null); }, () => undefined);
    return () => { live = false; };
  }, [taskId, turnId, waiting]);
  return approval;
}

const StateMark = ({ state }: { state: ChipState }) => state === 'running' ? <span className="assistant-spinner" aria-label="Running" />
  : state === 'waiting' ? <span className="task-mark is-waiting" aria-label="Needs you" />
    : state === 'done' ? <Check size={13} strokeWidth={2.6} className="task-mark is-done" aria-label="Done" />
      : <span className="task-mark is-failed" aria-label="Failed" />;

function Chip({ summary, work, task, running, state, open, onToggle, onDismiss, step, turnId, approval }: ChipProps & {
  step: string | null; turnId: string | null; approval: AgentPendingApprovalDto | null;
}) {
  const allowing = useAsyncAction();
  const now = useNow(state === 'running' || state === 'waiting');
  const title = chipTitle(work?.prompt ?? summary.title, task);
  const finished = state === 'done' || state === 'failed';
  const elapsed = work === null ? null : clockLength((finished ? work.last : now) - work.since);
  const answer = work?.answer?.text.trim() ?? '';
  const headline = plainLine(firstSentence(answer)) || 'Finished';
  // A question cannot be allowed; its answer waits in Decision.
  const allow = approval === null || approvalQuestions(approval).length > 0 ? undefined
    : approvalDecisions({ actionable: approval.actionable, outcome: null, decisions: approval.availableDecisions }).find(choice => choice.decision === 'ALLOW');
  const sub = state === 'running' ? `${step ?? 'Working'}…` : state === 'waiting' ? approval === null ? 'Needs your answer' : 'Needs approval to continue'
    : state === 'failed' ? plainLine(firstSentence(work?.failed ?? 'Failed')) || 'Failed' : headline;
  const taskRoute = work?.task == null ? null : workspaceAgentTaskRoute(work.task.workspaceId, work.task.id);
  const repo = [work?.task?.repo, task?.pullRequest == null ? null : `#${task.pullRequest.number}`].filter(Boolean).join('');
  const allowNow = (event: { stopPropagation: () => void }) => {
    event.stopPropagation();
    if (approval === null || allow === undefined) return;
    void allowing.run(async () => {
      await window.bridge.resolveAgentApproval(approval.approvalId, allow.decision);
      await window.bridge.recordAssistantAnswer(summary.id, approval.approvalId).catch((): void => undefined);
    });
  };
  const meta = state === 'running' ? `Running · ${elapsed ?? ''} elapsed` : state === 'waiting' ? `Waiting on you · ${elapsed ?? ''}`
    : state === 'done' ? `Finished in ${elapsed ?? ''}` : `Stopped after ${elapsed ?? ''}`;
  return <>
    <div className={`task-chip is-${state}${open ? ' is-open' : ''}`} title={work?.prompt ?? summary.title}>
      <button type="button" className="task-chip__open" aria-expanded={open} onClick={onToggle}>
        <span className="task-chip__mark"><StateMark state={state} /></span>
        <span className="task-chip__title">{title}</span>
        <span className="task-chip__sub">{sub}</span>
        {elapsed !== null && <span className="task-chip__time">{elapsed}</span>}
      </button>
      {state === 'waiting' && allow !== undefined && <button type="button" className="task-chip__allow" disabled={allowing.busy} onClick={allowNow}>Allow</button>}
      {finished && <button type="button" className="task-chip__dismiss" aria-label={`Dismiss ${title}`} title="Dismiss" onClick={onDismiss}><X size={14} aria-hidden="true" /></button>}
      {state === 'running' && <span className="task-chip__progress" aria-hidden="true" />}
    </div>
    {open && <div className="task-details" role="region" aria-label={title}>
      <div className="task-details__head">
        <span className="task-details__title">{title}</span>
        {repo !== '' && <span className="task-details__repo">{repo}</span>}
        <span className="assistant-spacer" />
        <button type="button" className="task-details__close" aria-label="Close" onClick={onToggle}><X size={15} aria-hidden="true" /></button>
      </div>
      <div className={`task-details__step is-${state}`}><span className="task-chip__mark"><StateMark state={state} /></span>{sub}</div>
      {state === 'waiting' && <div className="task-details__gate">
        {approval === null ? <span>Asks you a question</span> : <>
          <span>Wants to run</span><code>{approvalLines(approval).runs ?? approval.title}</code>
        </>}
        <span className="assistant-spacer" />
        {allow !== undefined
          ? <button type="button" className="task-details__allow" disabled={allowing.busy} onClick={allowNow}>Allow once</button>
          : <button type="button" className="task-details__allow" onClick={() => openAssistant({ view: 'decision' })}>Answer</button>}
        {turnId !== null && <StopButton turnId={turnId} />}
      </div>}
      {state === 'done' && answer !== '' && <div className="task-details__result">
        <div className="task-details__headline">{headline}</div>
        {answer !== firstSentence(answer, Number.MAX_SAFE_INTEGER) && <div className="assistant-drawer__body">{renderMarkdown(answer, work?.task?.repo ?? '')}</div>}
        <div className="task-details__actions">
          {taskRoute !== null && <button type="button" className="assistant-button is-primary" onClick={() => { window.location.hash = taskRoute; }}>Open result ↗</button>}
          <button type="button" className={`assistant-button${taskRoute === null ? ' is-primary' : ''}`} onClick={() => openAssistant({ conversation: summary.id })}>Continue in chat</button>
          <button type="button" className="assistant-text-button" onClick={onDismiss}>Dismiss</button>
        </div>
      </div>}
      {allowing.error !== null && <div className="assistant-card__fail" role="alert">{allowing.error}</div>}
      <div className="task-details__meta">
        <span>{meta}</span>
        <span className="assistant-spacer" />
        {state === 'running' && (running?.status === 'RUNNING' && turnId !== null ? <StopButton turnId={turnId} />
          : summary.running && <button type="button" className="assistant-button" onClick={() => void window.bridge.stopAssistant(summary.id)}>Stop</button>)}
      </div>
      {work !== null && <div className="task-details__prompt"><span>Prompt · </span>{work.prompt}</div>}
    </div>}
  </>;
}
