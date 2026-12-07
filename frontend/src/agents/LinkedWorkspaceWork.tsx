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
import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Check, ChevronDown, CornerDownRight, GitMerge, GitPullRequest, Square, X } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { zoomReference } from '../githubReference';
import type { LinkedWorkspaceWorkDto } from '../types';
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

export function useLinkedWorkspaceWork(workspaceId?: string, taskId?: string) {
  const [links, setLinks] = useState<LinkedWorkspaceWorkDto[]>([]);
  const [incoming, setIncoming] = useState<LinkedWorkspaceWorkDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    setLinks([]); setIncoming(null); setError(null);
    if (!workspaceId) return;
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
  }, [workspaceId, taskId]);
  return { links, incoming, error };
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
  // An agent's suggestion: nothing exists until the user's click starts it.
  const offered = work.state === 'SUGGESTED' || work.state === 'DECLINED';
  const answer = (action: 'start' | 'decline') => run(async () => {
    await (action === 'start' ? window.bridge.startLinkedWork : window.bridge.declineLinkedWork)(work.sourceWorkspaceId, work.linkId);
    window.dispatchEvent(new Event(LINKED_WORK_CHANGED));
  });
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
  if (pr !== null && pr.state.toLowerCase() === 'merged') return <div className="linked-work-entry">{sourceLine}
    <Card compact className="linked-card is-merged" label={label} onOpen={openTask}>
      {head}<GitMerge className="linked-card__pr-icon is-merged" aria-hidden="true" />{prLink}<PrStateChip state={pr.state} draft={pr.draft} />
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
      {pr === null && reason === null && (offered ? <FoldText className="linked-card__body">{work.question}</FoldText>
        : <div className="linked-card__title">{work.targetTitle}</div>)}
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
      </div> : offered ? <div className="linked-card__actions">
        <span className="linked-card__gap" />
        {work.state === 'SUGGESTED' && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy}
          onClick={quiet(() => void answer('decline'))}>Not now</Button>}
        <Button size="sm" type="button" className="sh-btn is-primary" disabled={busy} onClick={quiet(() => void answer('start'))}>Start task</Button>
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

/** The started task's first turn: one row naming where the request came from, unfolding to the exact prompt. */
export function LinkedWorkRequest({ work, prompt }: { work: LinkedWorkspaceWorkDto; prompt: string }) {
  const investigation = work.purpose === 'INVESTIGATE';
  const source = work.sourcePullRequest;
  const links: InstructionLink[] = [{ label: work.sourceTitle, title: `Open the starting task: ${work.sourceTitle}`,
    onActivate: () => zoomReference({ kind: 'task', workspaceId: work.sourceWorkspaceId, taskId: work.sourceTaskId, from: work.targetTitle }) }];
  if (source !== null) links.push({ label: `#${source.number}`, icon: GitPullRequest, title: `Open #${source.number} · ${source.title}`,
    onActivate: () => zoomReference({ kind: 'pull', repo: work.sourceRepository, number: source.number, workspaceId: work.sourceWorkspaceId }) });
  return <InstructionCard icon={CornerDownRight} action={investigation ? 'Investigation request from' : 'Fix request from'} topic={work.sourceRepository}
    links={links} prompt={prompt}
    meta={requestMeta(work)} />;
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
