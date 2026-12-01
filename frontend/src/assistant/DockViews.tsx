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
import { useState } from 'react';
import { ArrowUp, Bot, Check, Circle, CircleCheck, CircleDot, GitBranch, GitPullRequest, GitPullRequestDraft, LoaderCircle, MessageCircleQuestion, MessageSquare,
  NotebookPen, Pin, type LucideIcon } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { workingTaskType, type RunningTask } from '../agents/runningTaskModel';
import type { PlanStep } from '../agents/transcript';
import { IconButton, SourceIcon } from '../cards/Card';
import { RefChips, openRef, repoKey, type RefItem } from '../home/RefChips';
import { WORK_LANES, WORK_SOURCES, workPrStatus, type WorkItem, type WorkLane } from '../home/work';
import type { AgendaTargetDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { useNow } from '../useNow';
import { sendToTask, StatePill, StopButton, TaskSubjectIcon, useLive } from './Cards';
import { PANEL_TABS, pickPanelTab, togglePanelPin, usePanelTabs, type PanelTab } from './panelTabs';
import '../css/upfront.css';

const LABELS: Record<PanelTab, string> = { mywork: 'My work', running: 'Running', lately: 'Lately', growth: 'Growth' };
const TITLES: Record<PanelTab, string> = {
  mywork: 'My work', running: 'Agent tasks at work', lately: 'This week, then your areas over 14 days',
  growth: 'Growth: every area over time, with medals',
};

/**
 * The dock's pills, its tabs: My work, Running while tasks run or while it is open, Lately and Growth. An empty pill is
 * dim and opens nothing; My work shows a dot while Needs you holds work.
 */
export function DockPills({ open, work, needsYou }: { open: PanelTab | null; work: number; needsYou: boolean }) {
  const { running } = usePanelTabs();
  return (
    <div className="assistant-pills" role="group" aria-label="Assistant views">
      {PANEL_TABS.map(tab => {
        const none = tab === 'running' ? running === 0 : tab === 'mywork' && work === 0;
        if (tab === 'running' && none && open !== tab) return null;
        const count = tab === 'running' && running > 0 ? String(running) : null;
        return (
          <button key={tab} type="button" data-pill={tab} aria-disabled={none} aria-pressed={open === tab}
            aria-label={tab === 'running' ? [LABELS[tab], count].filter(Boolean).join(' ') : undefined}
            className={`assistant-pill${open === tab ? ' is-open' : ''}${none ? ' is-empty' : ''}`}
            title={none ? 'Nothing here' : tab === 'mywork' && needsYou ? 'Needs you has work' : TITLES[tab]}
            onClick={() => { if (!none) pickPanelTab(tab); }}>
            {tab === 'running' && <LoaderCircle size={13} className="assistant-pill__icon" aria-hidden="true" />}
            <span className="assistant-pill__label">{LABELS[tab]}</span>
            {count !== null && <span className="assistant-pill__count">{count}</span>}
            {tab === 'mywork' && needsYou && <span className="assistant-pill__dot" aria-label="Needs you has work" />}
          </button>
        );
      })}
    </div>
  );
}

/** Fixes the panel on the tab it shows, so a task that starts or finishes never switches it. */
export function PanelPin() {
  const { pinned } = usePanelTabs().tabs;
  return (
    <IconButton label={pinned ? 'Unfix the panel tab' : 'Fix the panel tab'} tone={pinned ? 'selected' : undefined} pressed={pinned} onClick={togglePanelPin}
      title={pinned ? 'Fixed: the panel stays on the tab you pick, even when tasks start or finish. Click to switch back to Auto.'
        : 'Auto: the panel switches to Running while tasks run, then back to your tab, or to My work or Lately. Click to fix the panel on this tab.'}>
      <Pin size={14} aria-hidden="true" />
    </IconButton>
  );
}

type RowType = 'pr' | 'draft' | 'issue' | 'jira' | 'local' | 'task';
const TYPES: Record<RowType, { icon: LucideIcon | 'jira'; name: string }> = {
  pr: { icon: GitPullRequest, name: 'Pull request' }, draft: { icon: GitPullRequestDraft, name: 'Draft pull request' }, issue: { icon: CircleDot, name: 'GitHub issue' },
  jira: { icon: 'jira', name: 'Jira ticket' }, local: { icon: NotebookPen, name: 'Local work item' }, task: { icon: Bot, name: 'Agent task' },
};

/** One row of My work in the dock. */
export type WorkRow = {
  key: string;
  type: RowType;
  /** A task at work on it spins in place of the type's icon. */
  spinning: boolean;
  title: string;
  /** The item's short key, such as #57 or a Jira key. */
  label: string;
  repo: string;
  event: string;
  age: string;
  today: boolean;
  links: RefItem[];
  target: AgendaTargetDto;
};

const none = { workspaceId: null, repo: null, number: null, id: null, connectionId: null, cloudId: null };

/**
 * A piece of work as the dock lists it: its open pull request leads, titled by it, with the issue, ticket or note it came from and its task
 * as links; work without one is its own item. The second line says where and what happened last, from what My work already read.
 */
export function workRow(item: WorkItem, today: ReadonlySet<string>): WorkRow {
  const pr = item.prs.find(each => each.state === 'open' || each.state === 'draft') ?? null;
  const own: RefItem | null = pr === null || item.source === 'pr' ? null
    : { kind: item.source === 'local' ? 'local' : item.source, key: item.source === 'local' ? 'Note' : item.label, title: item.title, target: item.target };
  const task: RefItem | null = item.task === null ? null
    : { kind: 'task', key: 'Task', title: item.task.title, target: { ...none, kind: 'TASK', id: item.task.id, workspaceId: item.task.workspaceId } };
  const title = pr?.title ?? item.title;
  // The local work started from this issue or ticket; its title says nothing new when it repeats the row's.
  const note: RefItem | null = item.note === undefined ? null : { kind: 'local', key: 'Note', title: item.note.title === title ? '' : item.note.title,
    target: { ...none, kind: 'WORK', id: item.note.id, workspaceId: item.note.workspaceId } };
  const event = item.next ?? (item.running !== null ? `agent task at work · ${item.running.text}` : null) ?? (pr === null ? null : workPrStatus(pr).text)
    ?? item.decision ?? 'updated';
  const issueKey = item.target.number === null ? item.label : `#${item.target.number}`;
  return {
    key: item.key,
    type: pr !== null ? (pr.state === 'draft' ? 'draft' : 'pr') : item.source === 'pr' ? 'pr' : item.source,
    spinning: item.running !== null,
    title,
    label: pr !== null ? `#${pr.number}` : item.source === 'jira' ? item.label : item.source === 'local' ? '' : issueKey,
    repo: pr?.repo ?? item.repos[0] ?? WORK_SOURCES[item.source].label,
    event,
    age: relativeTime(item.updatedAt, { suffix: false }),
    today: item.keys.some(key => today.has(key)),
    links: [own, note, task].filter((each): each is RefItem => each !== null),
    target: pr === null ? item.target : { ...none, kind: 'PULL', repo: pr.repo, number: pr.number, workspaceId: pr.workspaceId, accountId: pr.accountId ?? undefined },
  };
}

/** The design's order: what needs the user first. */
const LANE_ORDER: WorkLane[] = ['needs', 'progress', 'review', 'ready'];
/** How many rows a lane shows before Show more. */
export const LANE_ROWS = 4;

function TypeIcon({ icon: Icon, size, className }: { icon: LucideIcon | 'jira'; size: number; className?: string }) {
  return Icon === 'jira' ? <SourceIcon source="jira" size={size} /> : <Icon size={size} className={className} aria-hidden="true" />;
}

/**
 * My work in the dock: each lane that holds work, its dot, name and count, over its first rows and Show more for the rest. A row opens its
 * item; a link opens that one.
 */
export function MyWorkList({ items, today, onOpen }: { items: WorkItem[]; today: ReadonlySet<string>; onOpen: (target: AgendaTargetDto) => void }) {
  const [opened, setOpened] = useState<ReadonlySet<WorkLane>>(new Set());
  const lanes = LANE_ORDER.flatMap(id => {
    const rows = items.filter(item => item.lane === id).map(item => workRow(item, today));
    return rows.length === 0 ? [] : [{ id, name: WORK_LANES.find(lane => lane.id === id)?.name ?? id, rows }];
  });
  if (lanes.length === 0) return <div className="dock-empty">Nothing of yours is open yet</div>;
  return (
    <div className="dock-work">
      {lanes.map(lane => (
        <div key={lane.id} className="dock-work__lane">
          <div className="dock-work__head"><span className={`mw-dot is-${lane.id}`} aria-hidden="true" /><span>{lane.name}</span><span className="dock-work__count">{lane.rows.length}</span></div>
          <div role="list" aria-label={lane.name} className="dock-work__rows">
            {(opened.has(lane.id) ? lane.rows : lane.rows.slice(0, LANE_ROWS)).map(row => {
              const type = TYPES[row.type];
              return (
                <div key={row.key} role="listitem" className="dock-work__row" title={`${row.title} · ${row.repo}${row.label === '' ? '' : ` ${row.label}`} · ${row.event}`}
                  onClick={() => onOpen(row.target)}>
                  <span className={`dock-work__type is-${row.spinning ? 'running' : row.type}`} title={row.spinning ? 'An agent task is at work on it' : type.name}>
                    {row.spinning ? <LoaderCircle size={15} className="dock-work__spin" aria-hidden="true" /> : <TypeIcon icon={type.icon} size={15} />}
                  </span>
                  <div className="dock-work__main">
                    <div className="dock-work__line">
                      <span className="dock-work__title">{row.title}</span>
                      {row.label !== '' && <span className="dock-work__key">{row.label}</span>}
                      {row.today && <span className="dock-work__today">Today</span>}
                    </div>
                    <div className="dock-work__where"><span>{row.repo}</span><span className="dock-work__sep">·</span><span className="dock-work__event">{row.event}</span></div>
                    {row.links.length > 0 && (
                      <div className="dock-work__links">
                        {row.links.map(link => (
                          <button key={`${link.kind}:${link.key}`} type="button" className={`dock-work__link is-${link.kind}`}
                            title={`${TYPES[link.kind].name} ${link.key} · ${link.title}`} onClick={event => { event.stopPropagation(); openRef(link); }}>
                            <TypeIcon icon={TYPES[link.kind].icon} size={12} className="dock-work__link-icon" />
                            <span className="dock-work__link-key">{link.key}</span><span className="dock-work__link-title">{link.title}</span>
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                  <span className="dock-work__age">{row.age}</span>
                </div>
              );
            })}
          </div>
          {lane.rows.length > LANE_ROWS && (
            <button type="button" className="dock-work__more" aria-expanded={opened.has(lane.id)} onClick={() => setOpened(current => {
              const next = new Set(current);
              if (!next.delete(lane.id)) next.add(lane.id);
              return next;
            })}>
              {opened.has(lane.id) ? 'Show less' : `Show ${lane.rows.length - LANE_ROWS} more`}
            </button>
          )}
        </div>
      ))}
    </div>
  );
}

const STEP_ICONS: Record<PlanStep['state'], { icon: LucideIcon; tone: string }> = {
  COMPLETED: { icon: CircleCheck, tone: 'is-done' }, IN_PROGRESS: { icon: LoaderCircle, tone: 'is-running' }, PENDING: { icon: Circle, tone: 'is-pending' },
};

/** "step 2 of 3" for the plan's step in progress, or its last finished one. */
export function stepOf(plan: PlanStep[] | null): string | null {
  if (plan === null || plan.length === 0) return null;
  const at = plan.findIndex(step => step.state === 'IN_PROGRESS');
  return `step ${at >= 0 ? at + 1 : Math.max(1, plan.filter(step => step.state === 'COMPLETED').length)} of ${plan.length}`;
}

/**
 * A task at work in the dock: how long it has run, what it is doing and on which step, the pull request it works on, its plan, the last
 * command it ran, its branch, and what the user said to it here. Under it, a box that messages the agent, Stop, and its conversation.
 */
export function DockRunningCard({ task, onOpen }: { task: RunningTask; onOpen: () => void }) {
  const { step, turnId, plan, output } = useLive(task.id);
  const [sent, setSent] = useState<{ text: string; at: number }[]>([]);
  const now = useNow(true);
  const elapsed = relativeTime(task.startedAt, { suffix: false, now });
  const current = plan?.find(each => each.state === 'IN_PROGRESS')?.text ?? null;
  const doing = step?.text ?? current ?? 'Working';
  const meta = stepOf(plan);
  const refs: RefItem[] = task.pullRequestNumber === null ? [] : [{ kind: 'pr', key: repoKey(task.repository, task.pullRequestNumber), title: '',
    target: { ...none, kind: 'PULL', repo: task.repository, number: task.pullRequestNumber, workspaceId: task.workspaceId } }];
  return (
    <div className="dock-run" role="group" aria-label={`${task.title}, running`} data-card={task.id} tabIndex={-1}>
      <div className="dock-run__main">
        <div className="dock-run__top">
          <StatePill text="Running" tone="accent" />
          <TaskSubjectIcon type={workingTaskType(task.kind)} />
          <span className="dock-run__key" title={task.repository}>{task.repository}</span>
          <span className="dock-run__spacer" />
          <span className="dock-run__elapsed" title={`Running for ${elapsed}`}>{elapsed}</span>
        </div>
        <div className="dock-run__head">
          <span className="dock-run__title" title={task.title}>{task.title}</span>
          <span className="dock-run__now" title={doing}>{meta === null ? doing : `${doing} · ${meta}`}</span>
        </div>
        {refs.length > 0 && <RefChips refs={refs} onOpen={openRef} />}
        {plan !== null && plan.length > 0 && (
          <ol className="dock-run__steps" aria-label="Steps">
            {plan.map((each, index) => {
              const { icon: Icon, tone } = STEP_ICONS[each.state];
              return (
                <li key={index} className={`dock-run__step ${tone}`}>
                  <span className="dock-run__rail"><Icon size={16} className="dock-run__step-icon" aria-hidden="true" />{index < plan.length - 1 && <span className="dock-run__line" />}</span>
                  <span className="dock-run__step-text">{each.text}</span>
                </li>
              );
            })}
          </ol>
        )}
        {output !== null && (
          <div className="dock-run__output" aria-label="Latest output">
            {output.map((line, index) => <span key={index} className={index === 0 ? 'is-command' : undefined} title={line}>{line}</span>)}
          </div>
        )}
        {task.branch !== null && (
          <div className="dock-run__chips"><span className="dock-run__chip" title={task.branch}><GitBranch size={13} aria-hidden="true" /><span>{task.branch}</span></span></div>
        )}
        {sent.length > 0 && (
          <div className="dock-run__sent" aria-label="Sent to the agent">
            {sent.map((each, index) => (
              <div key={index} className="dock-run__said" title={each.text}>
                <Check size={13} className="dock-run__said-mark" aria-hidden="true" /><span className="dock-run__said-lead">Sent to the agent</span>
                <span className="dock-run__said-text">{each.text}</span><span className="dock-run__spacer" /><span className="dock-run__said-when">{relativeTime(each.at, { now })}</span>
              </div>
            ))}
          </div>
        )}
      </div>
      <div className="dock-run__foot">
        {task.kind === 'TASK' && <MessageAgent taskId={task.id} onSent={text => setSent(list => [...list, { text, at: Date.now() }])} />}
        {task.kind === 'TASK' && turnId !== null && <StopButton turnId={turnId} stop />}
        <Button size="sm" type="button" className="assistant-button is-primary" onClick={onOpen}><MessageSquare size={14} aria-hidden="true" />View conversation</Button>
      </div>
    </div>
  );
}

/** A box that sends the user's words to the task; the agent reads them at its next step. One key per message, so a retry arrives once. */
function MessageAgent({ taskId, onSent }: { taskId: string; onSent: (text: string) => void }) {
  const [text, setText] = useState('');
  const [key, setKey] = useState(() => crypto.randomUUID());
  const { busy, error, run } = useAsyncAction();
  const send = () => {
    const words = text.trim();
    if (words === '' || busy) return;
    void run(async () => {
      await sendToTask(taskId, words, key);
      onSent(words);
      setText('');
      setKey(crypto.randomUUID());
    });
  };
  return (
    <div className={`dock-run__ask${error === null ? '' : ' has-error'}`} title={error ?? undefined}>
      <MessageCircleQuestion size={14} className="dock-run__ask-icon" aria-hidden="true" />
      <input type="text" aria-label="Message the agent on this task" placeholder="Message the agent…" value={text} disabled={busy}
        onChange={event => setText(event.target.value)}
        onKeyDown={event => { if (event.key === 'Enter' && !event.nativeEvent.isComposing) { event.preventDefault(); send(); } }} />
      <button type="button" className="dock-run__send" aria-label="Send to the agent" title="Send to the agent (Enter). It reads it at its next step."
        disabled={busy || text.trim() === ''} onClick={send}><ArrowUp size={13} aria-hidden="true" /></button>
    </div>
  );
}
