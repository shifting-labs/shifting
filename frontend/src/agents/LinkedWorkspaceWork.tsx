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
import { Button, buttonVariants } from '@shifting/ui/slate';
import { useAsyncAction } from '../useAsyncAction';
import { LayerCovered } from '../Zoom';
import { useContext, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Check, ChevronDown, CornerDownRight, CornerUpLeft, GitBranchPlus, GitMerge, GitPullRequest, Hourglass, Square, X } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { zoomReference } from '../githubReference';
import type { LinkedWorkspaceWorkDto } from '../types';
import { LaunchFields, launchReady, useLaunchChoice } from './StartDevelopmentDialog';
import { pullSplitMarks, type SplitMark } from './splitMarks';
import { settingsRoute } from '../settings/routes';
import { workspaceAgentTaskRoute } from '../workspaces/model';
import RepoAvatar from '../RepoAvatar';
import { renderMarkdown } from './markdown';
import { stamp } from './AgentConversation';
import { InstructionCard, InstructionPrompt, type InstructionLink } from './InstructionCard';
import { Card } from '../cards/Card';
import { CheckCounts, PrStateChip } from '../pulls/PrChips';
import { errorMessage } from '../errorMessage';
import '../css/linked-work.css';

const labels: Record<string, string> = { STARTING: 'Starting', RUNNING: 'Running', STOPPING: 'Stopping', NEEDS_YOU: 'Needs you',
  FAILED: 'Failed', UNAVAILABLE: 'Unavailable', FINISHED: 'Finished', STOPPED: 'Stopped', SUGGESTED: 'Suggested', DECLINED: 'Not started' };

/** A card's own action changed a link: every list showing links reads again now rather than at its next poll. */
const LINKED_WORK_CHANGED = 'shifting:linked-work-changed';

function linkedWorkChanged() {
  window.dispatchEvent(new Event(LINKED_WORK_CHANGED));
}

/** What became of a wait, on the split's card: the task it was split from continued, or stopped waiting. */
const WAIT_ENDS: Record<NonNullable<LinkedWorkspaceWorkDto['waitEnd']>, string> = {
  MERGED: 'Merged; this task continued', CONTINUED: 'This task went on without waiting',
  CLOSED: 'Closed without merging; this task stopped waiting', STOPPED: 'This task stopped waiting',
};

export function useLinkedWorkspaceWork(workspaceId?: string, taskId?: string) {
  const [links, setLinks] = useState<LinkedWorkspaceWorkDto[]>([]);
  const [incoming, setIncoming] = useState<LinkedWorkspaceWorkDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const covered = useContext(LayerCovered);
  useEffect(() => {
    setLinks([]); setIncoming(null); setError(null);
  }, [workspaceId, taskId]);
  useEffect(() => {
    if (!workspaceId || covered) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    const read = async () => {
      try {
        const [next, request] = await Promise.all([window.bridge.getLinkedWorkspaceWork(workspaceId),
          taskId ? window.bridge.getRelatedWorkspaceRequest(workspaceId, taskId) : Promise.resolve(null)]);
        if (active) { setLinks(next); setIncoming(request); setError(null); }
      } catch (failure) { if (active) setError(errorMessage(failure)); }
      finally { if (active) { clearTimeout(timer); timer = setTimeout(poll, 5000); } }
    };
    const poll = () => { if (!document.hidden) void read(); else timer = setTimeout(poll, 5000); };
    const refresh = () => { void read(); };
    void read();
    window.addEventListener(LINKED_WORK_CHANGED, refresh);
    return () => { active = false; clearTimeout(timer); window.removeEventListener(LINKED_WORK_CHANGED, refresh); };
  }, [covered, workspaceId, taskId]);
  return { links, incoming, error };
}

/**
 * Linked work in every workspace a page shows, for the PR page, Home and Recent. It reads when the workspaces change and when a card's
 * own action changes a link; a workspace whose read fails counts as having none.
 */
export function useLinkedWorkAcross(workspaceIds: readonly string[]): LinkedWorkspaceWorkDto[] {
  const key = [...new Set(workspaceIds)].sort().join('\n');
  const [links, setLinks] = useState<LinkedWorkspaceWorkDto[]>([]);
  useEffect(() => {
    const ids = key === '' ? [] : key.split('\n');
    let active = true;
    const read = async () => {
      const lists = await Promise.all(ids.map(id => Promise.resolve().then(() => window.bridge.getLinkedWorkspaceWork(id))
        .catch((): LinkedWorkspaceWorkDto[] => [])));
      if (active) setLinks(lists.flat());
    };
    const refresh = () => { void read(); };
    refresh();
    window.addEventListener(LINKED_WORK_CHANGED, refresh);
    return () => { active = false; window.removeEventListener(LINKED_WORK_CHANGED, refresh); };
  }, [key]);
  return links;
}

/** The PR page's split row for this pull request, read from the workspace that watches it. */
export function PullSplitMarks({ workspaceId, repo, number }: { workspaceId?: string; repo: string; number: number }) {
  const links = useLinkedWorkAcross(workspaceId === undefined ? [] : [workspaceId]);
  return <SplitMarksRow marks={pullSplitMarks(links, repo, number)} />;
}

/** Under a pull request's branches: what it waits on, or which pull request its merge lets continue, each opening over this page. */
export function SplitMarksRow({ marks }: { marks: SplitMark[] }) {
  if (marks.length === 0) return null;
  return <div className="pr-split">{marks.map(mark => <span key={mark.text} className={`pr-split__mark is-${mark.kind}`}>
    {mark.kind === 'waits-on' ? <Hourglass aria-hidden="true" /> : <GitBranchPlus aria-hidden="true" />}
    {mark.pull === null ? mark.text : <>{mark.text.replace(/#\d+$/, '')}<button type="button" className="pr-split__pull" title={`Open #${mark.pull.number} · Esc returns`}
      onClick={() => { if (mark.pull !== null) zoomReference({ kind: 'pull', repo: mark.pull.repo, number: mark.pull.number }); }}>#{mark.pull.number}</button></>}
    {mark.kind === 'waits-on' && <span className="pr-split__then">continues when it merges</span>}
  </span>)}</div>;
}

const LIVE = new Set(['STARTING', 'RUNNING', 'STOPPING']);
const ENDED = new Set(['FAILED', 'STOPPED', 'UNAVAILABLE']);
const DIRECTIONS = { UPSTREAM: 'Upstream', DOWNSTREAM: 'Downstream', DEPENDENCY: 'Dependency', DEPENDENT: 'Dependent' } as const;
export type Direction = keyof typeof DIRECTIONS;

/** Where the other repository sits, seen from the one asking; the sentence sits in the tooltip. */
export function DirectionChip({ direction, repository, from }: { direction: Direction; repository: string; from: string }): React.JSX.Element {
  const title = direction === 'UPSTREAM' ? `${repository} is upstream of ${from}` : direction === 'DOWNSTREAM' ? `${repository} is a fork of ${from}`
    : direction === 'DEPENDENCY' ? `${from} depends on ${repository}` : `${repository} depends on ${from}`;
  return <span className="linked-dir" title={title}>{DIRECTIONS[direction]}</span>;
}

/** Long text folded to about three lines, with Show more when it does not fit. */
export function FoldText({ children, className = '' }: { children: ReactNode; className?: string }): React.JSX.Element {
  const [open, setOpen] = useState(false);
  const [overflows, setOverflows] = useState(false);
  const body = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const node = body.current;
    if (node === null || open) return;
    const measure = () => setOverflows(node.scrollHeight > node.clientHeight + 1);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(node);
    return () => observer.disconnect();
  }, [open, children]);
  return <div className={`fold-text ${className}`.trim()}>
    <div ref={body} className={`fold-text__body${open ? '' : ' is-folded'}`}>{children}</div>
    {(overflows || open) && <button type="button" className="sh-quiet" aria-expanded={open} onClick={quiet(() => setOpen(value => !value))}>{open ? 'Show less' : 'Show more'}</button>}
  </div>;
}

/** A click on a control inside a card never also opens the card. */
function quiet(action: () => void) {
  return (event: React.MouseEvent) => { event.stopPropagation(); action(); };
}

function requestMeta(work: LinkedWorkspaceWorkDto): ReactNode {
  return <>{work.purpose === 'INVESTIGATE' ? 'Investigation' : 'Fix'} at {work.revision === 'default branch' ? 'default branch' : <code>{work.revision}</code>}
    {work.commit !== null && <> · commit <code title={work.commit}>{work.commit.slice(0, 12)}</code></>} · {stamp(work.createdAt, Date.now())}</>;
}

/** The starting task's card for work it handed to a related repository: the pull request first, the request folded away. */
export function LinkedWorkCard({ work, source = false }: { work: LinkedWorkspaceWorkDto; source?: boolean }) {
  const { busy, error, run } = useAsyncAction();
  const [requestOpen, setRequestOpen] = useState(false);
  const [commandsOpen, setCommandsOpen] = useState(false);
  const [owner, repo] = work.repository.split('/');
  const taskId = work.targetTaskId;
  const pr = work.pullRequest;
  const result = work.result?.split(/^#{1,6} Commands and limitations\s*$/m, 2);
  const tone = LIVE.has(work.state) ? 'live' : work.state === 'NEEDS_YOU' ? 'warn' : work.state === 'FAILED' ? 'err' : work.state === 'FINISHED' ? 'done' : 'quiet';
  const reason = ENDED.has(work.state) ? work.limitation ?? labels[work.state] : null;
  // Text selected inside the card is being read, not a request to leave for the task.
  const openTask = () => {
    if (taskId !== null && window.getSelection()?.isCollapsed !== false) zoomReference({ kind: 'task', workspaceId: work.targetWorkspaceId, taskId, from: work.sourceTitle });
  };
  const openPr = (number: number) => zoomReference({ kind: 'pull', repo: work.repository, number, workspaceId: work.targetWorkspaceId });
  const stop = async () => {
    if (!taskId) return;
    return run(async () => {
      const impact = await window.bridge.getAgentRuntimeStopImpact(taskId, work.targetWorkspaceId);
      await window.bridge.stopAgentRuntime(taskId, work.targetWorkspaceId, impact.generation);
    });
  };
  const head = <>
    {work.direction === null ? <span className="linked-dir">{work.kind === 'SAME' ? 'Same repo' : work.kind === 'FORK' ? 'Fork' : 'Dependency'}</span>
      : <DirectionChip direction={work.direction} repository={work.repository} from={work.sourceRepository} />}
    <RepoAvatar owner={owner} repo={repo} size={16} radius={4} />
    <span className="linked-card__repo" title={work.repository}>{work.repository}</span>
  </>;
  const prLink = pr !== null && <button type="button" className="linked-card__pr" title={`Open #${pr.number} here · Esc returns`} onClick={quiet(() => openPr(pr.number))}>
    #{pr.number} {pr.title}
  </button>;
  const sourceLine = source && <div className="linked-work-source">Requested in <a href={workspaceAgentTaskRoute(work.sourceWorkspaceId, work.sourceTaskId)}>“{work.sourceTitle}”</a> in {work.sourceRepository}</div>;
  const label = `${work.purpose === 'INVESTIGATE' ? 'Investigation' : 'Fix'} in ${work.repository}: ${work.targetTitle}`;
  if (work.state === 'SUGGESTED' || work.state === 'DECLINED') return <div className="linked-work-entry">{sourceLine}<SuggestedSplit work={work} /></div>;
  const waitLine = work.waiting ? <p className="linked-card__wait"><Hourglass aria-hidden="true" />This task waits for it to merge</p>
    : work.waitEnd !== null && work.waitEnd !== 'MERGED' ? <p className="linked-card__wait">{WAIT_ENDS[work.waitEnd]}</p> : null;
  if (pr !== null && pr.state.toLowerCase() === 'merged') return <div className="linked-work-entry">{sourceLine}
    <Card compact className="linked-card is-merged" label={label} onOpen={openTask}>
      {head}<GitMerge className="linked-card__pr-icon is-merged" aria-hidden="true" />{prLink}<PrStateChip state={pr.state} draft={pr.draft} />
      {work.waitEnd === 'MERGED' && <span className="linked-card__then">{WAIT_ENDS.MERGED}</span>}
    </Card>
  </div>;
  const stateText = work.state === 'RUNNING' ? `Running · ${relativeTime(work.createdAt, { suffix: false })}` : labels[work.state] ?? work.state;
  return <div className="linked-work-entry">{sourceLine}
    <Card compact className={`linked-card is-${tone}`} label={label} onOpen={openTask}>
      <div className="linked-card__head">
        {head}
        <span className={`linked-card__state is-${tone}`}>
          {tone === 'err' ? <X aria-hidden="true" /> : tone === 'done' ? <Check aria-hidden="true" /> : tone !== 'quiet' && <i aria-hidden="true" />}
          {stateText}
        </span>
      </div>
      {pr !== null && <div className="linked-card__pr-line">
        <GitPullRequest className={`linked-card__pr-icon is-${pr.state.toLowerCase() === 'closed' ? 'closed' : pr.draft ? 'draft' : 'open'}`} aria-hidden="true" />
        {prLink}
        <span className="linked-card__pr-facts"><PrStateChip state={pr.state} draft={pr.draft} /><CheckCounts checks={pr.checks} /></span>
      </div>}
      {pr === null && reason === null && <div className="linked-card__title">{work.targetTitle}</div>}
      {waitLine}
      {pr?.body != null && <FoldText className="linked-card__body agt-markdown">{renderMarkdown(pr.body, work.repository)}</FoldText>}
      {result && <div className="linked-card__result">
        <FoldText className="agt-markdown">{renderMarkdown(result[0], work.repository)}</FoldText>
        {result[1] && <>
          <button type="button" className="sh-quiet" aria-expanded={commandsOpen} onClick={quiet(() => setCommandsOpen(value => !value))}>
            Commands and limitations<ChevronDown aria-hidden="true" />
          </button>
          {commandsOpen && <div className="agt-markdown linked-card__commands">{renderMarkdown(result[1], work.repository)}</div>}
        </>}
      </div>}
      {reason === null && work.limitation !== null && <p className="linked-card__note">{work.limitation}</p>}
      {reason !== null ? <div className="linked-card__actions">
        <span className="linked-card__reason" title={reason}>{reason}</span>
        {work.state === 'UNAVAILABLE'
          ? <a data-slot="button" className={buttonVariants({ variant: 'outline', size: 'sm', className: 'sh-btn' })} href={settingsRoute('ws-repository', work.sourceWorkspaceId)} onClick={event => event.stopPropagation()}>Open repository settings</a>
          : taskId !== null && <Button variant="outline" size="sm" type="button" className="sh-btn" onClick={quiet(openTask)}>Open task</Button>}
      </div> : <div className="linked-card__actions">
        <button type="button" className="sh-quiet" aria-expanded={requestOpen} title={requestOpen ? 'Hide the request' : 'Show the exact request'}
          onClick={quiet(() => setRequestOpen(value => !value))}>Request<ChevronDown aria-hidden="true" /></button>
        <span className="linked-card__gap" />
        {(work.state === 'RUNNING' || work.state === 'NEEDS_YOU') && <Button variant="outline" size="sm" type="button" className="sh-btn" title="Stop the linked task" disabled={busy}
          onClick={quiet(() => void stop())}><Square aria-hidden="true" />Stop</Button>}
        {work.state === 'NEEDS_YOU' && taskId !== null && <Button size="sm" type="button" className="sh-btn is-primary" onClick={quiet(openTask)}>Answer</Button>}
        {taskId !== null && <Button variant="outline" size="sm" type="button" className="sh-btn" title="Open the linked task here · Esc returns" onClick={quiet(openTask)}>Open task</Button>}
      </div>}
      {error && <div role="alert" className="linked-card__note">{error}</div>}
      {requestOpen && <div className="linked-card__request"><InstructionPrompt meta={requestMeta(work)} prompt={work.question} /></div>}
    </Card>
  </div>;
}

/**
 * An agent's suggestion to split work off: the request, which agent takes it and whether this task waits for it, then Not now or Start
 * task. Nothing runs before the click. Not now folds it to one line that can still start it.
 */
function SuggestedSplit({ work }: { work: LinkedWorkspaceWorkDto }) {
  const [reopened, setReopened] = useState(false);
  const { busy, error, run } = useAsyncAction();
  const decline = () => run(async () => { await window.bridge.declineLinkedWork(work.sourceWorkspaceId, work.linkId); linkedWorkChanged(); });
  if (work.state === 'DECLINED' && !reopened) return <div className="linked-declined">
    <GitBranchPlus aria-hidden="true" />
    <span className="linked-declined__text" title={work.question}>Suggested task not started: {firstLine(work.question)}</span>
    <button type="button" className="sh-quiet" onClick={() => setReopened(true)}>Start task</button>
  </div>;
  // Not the shared Card: that is one button, and this one holds a form.
  return <div className="card is-compact linked-card is-offer" role="group" aria-label={`Suggested task: ${firstLine(work.question)}`}>
    <div className="linked-card__head">
      <span className="linked-dir">Same repo</span>
      <span className="linked-card__repo" title={work.repository}>{work.repository}</span>
      <span className="linked-card__state"><GitBranchPlus aria-hidden="true" />Suggested task</span>
    </div>
    <SplitChoice work={work} busy={busy} run={run} onDecline={work.state === 'SUGGESTED' ? () => void decline() : undefined} />
    {work.limitation !== null && <p className="linked-card__note">{work.limitation}</p>}
    {error && <div role="alert" className="linked-card__note">{error}</div>}
  </div>;
}

function SplitChoice({ work, busy, run, onDecline }: {
  work: LinkedWorkspaceWorkDto;
  busy: boolean;
  run: (action: () => Promise<unknown>) => Promise<void>;
  onDecline?: () => void;
}) {
  const choice = useLaunchChoice(work.targetWorkspaceId);
  const [waits, setWaits] = useState(work.waits);
  const [question, setQuestion] = useState(work.question);
  const [editing, setEditing] = useState(false);
  const start = () => run(async () => {
    await window.bridge.startLinkedWork(work.sourceWorkspaceId, work.linkId, { ...choice.launch, waits, question: question.trim() });
    linkedWorkChanged();
  });
  return <>
    {editing ? <textarea className="linked-card__edit" aria-label="Request" rows={5} value={question} onChange={event => setQuestion(event.target.value)} />
      : <FoldText className="linked-card__ask">{question}</FoldText>}
    <div className="linked-card__choices">
      <span>From the default branch</span>
      <LaunchFields {...choice} fieldClassName="linked-card__field" />
      <label className="linked-card__field"><span>This task</span>
        <select value={waits ? 'wait' : 'go'} onChange={event => setWaits(event.target.value === 'wait')}>
          <option value="wait">Waits for it to merge</option>
          <option value="go">Doesn’t wait</option>
        </select>
      </label>
    </div>
    <div className="linked-card__actions">
      <button type="button" className="sh-quiet" aria-pressed={editing} onClick={() => setEditing(value => !value)}>{editing ? 'Done editing' : 'Edit request'}</button>
      <span className="linked-card__gap" />
      {onDecline !== undefined && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} onClick={onDecline}>Not now</Button>}
      <Button size="sm" type="button" className="sh-btn is-primary" onClick={() => void start()}
        disabled={busy || question.trim() === '' || !launchReady(choice.providers, choice.laneId, choice.model)}>Start task</Button>
    </div>
  </>;
}

function firstLine(text: string): string {
  return text.split('\n', 1)[0].trim();
}

/** Above the composer while this task waits for a split's merge: what it waits on, Continue now, and Stop waiting. */
export function SplitWaitRows({ taskId, links }: { taskId: string | undefined; links: LinkedWorkspaceWorkDto[] }) {
  return <>{links.filter(work => work.sourceTaskId === taskId && work.waiting).map(work => <SplitWaitRow key={work.linkId} work={work} />)}</>;
}

function SplitWaitRow({ work }: { work: LinkedWorkspaceWorkDto }) {
  const { busy, error, run } = useAsyncAction();
  const end = (action: 'continue' | 'stop') => run(async () => {
    await (action === 'continue' ? window.bridge.continueLinkedWork : window.bridge.stopWaitingLinkedWork)(work.sourceWorkspaceId, work.linkId);
    linkedWorkChanged();
  });
  const what = work.pullRequest !== null ? `#${work.pullRequest.number}` : `“${work.targetTitle}”`;
  return <div className="agt-wait-row" role="status">
    <Hourglass aria-hidden="true" />
    <span className="agt-wait-row__text">Continues when {what} merges</span>
    <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} title="Run this task again now, without waiting for the merge"
      onClick={() => void end('continue')}>Continue now</Button>
    <button type="button" className="agt-wait-row__stop" aria-label="Stop waiting" title="Stop waiting" disabled={busy} onClick={() => void end('stop')}>
      <X aria-hidden="true" />
    </button>
    {error && <span role="alert" className="agt-wait-row__error">{error}</span>}
  </div>;
}

/** The top bar's split marks: that this task waits on a fix and how many tasks it split off, or the task this one was split from. */
export function SplitChips({ taskId, links, incoming, onShowSplits }: {
  taskId: string | undefined;
  links: LinkedWorkspaceWorkDto[];
  incoming: LinkedWorkspaceWorkDto | null;
  onShowSplits: () => void;
}) {
  const splits = links.filter(work => work.sourceTaskId === taskId && work.kind === 'SAME' && work.targetTaskId !== null);
  return <>
    {splits.some(work => work.waiting) && <span className="tb-split is-waiting"><Hourglass aria-hidden="true" /><span>Waiting on a fix</span></span>}
    {splits.length > 0 && <button type="button" className="tb-split" aria-label={`${splits.length} ${splits.length === 1 ? 'task' : 'tasks'} split from this one`}
      title="Tasks split from this one" onClick={onShowSplits}><GitBranchPlus aria-hidden="true" />{splits.length}</button>}
    {incoming !== null && incoming.kind === 'SAME' && <button type="button" className="tb-split is-from"
      title={`Open the task this was split from · Esc returns${incoming.waits ? ` · it continues when this task’s pull request merges` : ''}`}
      onClick={() => zoomReference({ kind: 'task', workspaceId: incoming.sourceWorkspaceId, taskId: incoming.sourceTaskId, from: incoming.targetTitle })}>
      <CornerUpLeft aria-hidden="true" /><span>From {incoming.sourceTitle}</span>
    </button>}
  </>;
}

/** The started task's first turn: one row naming where the request came from, unfolding to the exact prompt. */
export function LinkedWorkRequest({ work, prompt }: { work: LinkedWorkspaceWorkDto; prompt: string }) {
  const investigation = work.purpose === 'INVESTIGATE';
  const source = work.sourcePullRequest;
  const links: InstructionLink[] = [{ label: work.sourceTitle, title: `Open the starting task: ${work.sourceTitle}`,
    onActivate: () => zoomReference({ kind: 'task', workspaceId: work.sourceWorkspaceId, taskId: work.sourceTaskId, from: work.targetTitle }) }];
  if (source !== null) links.push({ label: `#${source.number}`, icon: GitPullRequest, title: `Open #${source.number} · ${source.title}`,
    onActivate: () => zoomReference({ kind: 'pull', repo: work.sourceRepository, number: source.number, workspaceId: work.sourceWorkspaceId }) });
  return <InstructionCard icon={CornerDownRight} action={work.kind === 'SAME' ? 'Split from' : investigation ? 'Investigation request from' : 'Fix request from'}
    topic={work.sourceRepository} links={links} prompt={prompt}
    meta={<>{requestMeta(work)}{work.waits && <> · when this task’s pull request merges, {work.sourceTitle} continues</>}</>} />;
}

export function LinkedWorkList({ links, error }: { links: LinkedWorkspaceWorkDto[]; error: string | null }) {
  const groups = [
    { label: 'Needs you', states: ['NEEDS_YOU', 'FAILED', 'UNAVAILABLE'] },
    { label: 'Suggested', states: ['SUGGESTED', 'DECLINED'] },
    { label: 'Running', states: ['STARTING', 'RUNNING', 'STOPPING'] },
    { label: 'Finished', states: ['FINISHED'] }, { label: 'Stopped', states: ['STOPPED'] },
  ];
  return <div className="linked-work-list">
    {error && <div role="alert">Could not load linked work: {error}</div>}
    {!error && links.length === 0 && <p>No linked work yet. Ask in a conversation to investigate or fix something in a related workspace.</p>}
    {groups.map(group => {
      const items = links.filter(work => group.states.includes(work.state));
      return items.length > 0 && <section key={group.label} aria-label={group.label}><h3>{group.label} <span>{items.length}</span></h3>
        {items.map(work => <LinkedWorkCard key={`${work.sourceTaskId}:${work.createdAt}`} work={work} source />)}</section>;
    })}
  </div>;
}
