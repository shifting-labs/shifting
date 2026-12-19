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
import { useRef, useState, type ReactNode } from 'react';
import { getCached, setCached } from '../dataCache';
import { ArrowUp, Check, ChevronRight, LoaderCircle, MessagesSquare } from 'lucide-react';
import Avatar from '../Avatar';
import { relativeTime } from '@shifting/ui/relativeTime';
import { ANSWERING_ELSEWHERE, isSummaryRequest, parseCommentSummary, type CommentSummaryDto, type TalkAgent, type TalkOfferDto, type TaskDiscussionDto } from '../agents/discussions/contracts';
import { AGENT_NAMES, SharePanel, ShareButton, SharedCount, sharedIds, useTalkOffer } from '../agents/SharedTalk';
import { replyCount, retryTarget } from '../agents/discussions/DiscussionFooter';
import type { DiscussionBridgePort, TaskDiscussions } from '../agents/discussions/useTaskDiscussions';
import type { PullCommentTarget, PullRequestDto, PullRequestTaskLink } from '../types';
import ReviewComposer from './agent-review/ReviewComposer';
import MarkdownBody from './MarkdownBody';
import { errorMessage } from '../errorMessage';
import LocalCard, { LocalCardMessage } from './local-review/LocalCard';
import { AgentSetupNotice, useAgentAvailability } from '../agents/availability';
import { ProviderAvatar } from '../agents/ProviderIcon';
import type { FixableComment } from '../agents/taskFix';
import type { TaskLaunch } from '../agents/AgentTasksView';
import { LaunchFields, launchReady, useLaunchChoice } from '../agents/StartDevelopmentDialog';
import { ConfirmDialog } from '../ConfirmDialog';
import { zoomReference } from '../githubReference';

/**
 * What came of Fix with agent. A pull request's own page names the task the comment went to, which the card then opens. A pull request
 * without a task sends nothing yet: the card asks which agent starts one, then sends again with that choice.
 */
export type CommentFixResult = 'sent' | 'choose-agent' | PullRequestTaskLink;

/** What the conversation's host supplies; absent where the pull request has none, so nothing here renders there. */
export type PrivateThreadSource = {
  workspaceId?: string;
  /** The agent these conversations are with, and the task its questions go to, unless the first one makes it. */
  agent?: TalkAgent;
  taskId?: string | null;
  /** This pull request's comment threads, by comment key: with both agents, the one that spoke last. */
  threads: ReadonlyMap<string, TaskDiscussionDto>;
  /** A comment's conversations with each agent, which read as one talk, where it has any. */
  talks?: ReadonlyMap<string, TaskDiscussionDto[]>;
  /** Other retained conversations on a comment, when more than one task answered it. */
  earlierThreads?: ReadonlyMap<string, TaskDiscussionDto[]>;
  /** Both agents, where each can be asked. */
  agents?: readonly TalkAgent[];
  agentOf?: (thread: TaskDiscussionDto) => TalkAgent;
  /** Who a question goes to unless the user picks the other agent. */
  agentFor?: (key: string) => TalkAgent;
  /** What the next question would share of the talk with the other agent. */
  offer?: (key: string, to: TalkAgent) => Promise<TalkOfferDto>;
  statusFor?: (key: string, to?: TalkAgent) => Pick<PrivateThreadSource, 'busy' | 'busyReason' | 'disabledReason' | 'sendDisabledReason'>;
  busy: boolean;
  /** Why a send waits while another question on the host is answering. */
  busyReason: string;
  disabledReason: string | null;
  /** Setup blocks sending, while the comment's button and editable question stay available. */
  sendDisabledReason?: string | null;
  sendingLabel?: string;
  setup?: ReactNode;
  modelSettingsHref?: string;
  /** `shared` names the messages of the talk with the other agent that the question shares. */
  ask: (key: string, question: string, to?: TalkAgent, shared?: string[]) => Promise<void>;
  resolve: (thread: TaskDiscussionDto, resolved: boolean) => Promise<void>;
  retry: (thread: TaskDiscussionDto, messageId: string) => Promise<void>;
  draftReply: (thread: TaskDiscussionDto) => Promise<string>;
  /** The pull request's developer agent fixes the comment in a normal turn; hosts with no code to change leave it out. */
  fix?: (comment: FixableComment, launch?: TaskLaunch) => Promise<CommentFixResult>;
  fixDisabledReason?: string | null;
};

/** Whom a comment's unsent question goes to, once picked, and whether it keeps to the user's own words. */
export type PrivateAsk = { to: TalkAgent | null; alone: boolean };

/** The source plus the client-only view state the pull-request tab owns. */
export type PrivateThreads = PrivateThreadSource & {
  /** At most one thread is forward per pull-request view. */
  forward: string | null;
  show: boolean;
  /**
   * Each thread's unsent text, by comment key. Held here, not in the card: the card remounts whenever
   * another comment comes forward.
   */
  drafts: ReadonlyMap<string, string>;
  /** Kept beside the draft it belongs to. */
  asks?: ReadonlyMap<string, PrivateAsk>;
  setAsk?: (key: string, change: Partial<PrivateAsk>) => void;
  setForward: (key: string | null) => void;
  setShow: (show: boolean) => void;
  /** An empty draft drops the key. */
  setDraft: (key: string, draft: string, ifUnchanged?: string) => void;
};

export function privateThreadKey(kind: PullCommentTarget, remoteId: number): string {
  return `${kind}:${remoteId}`;
}

export function hiddenThreadCount(threads: PrivateThreads): number {
  return threads.show ? 0 : [...threads.threads.values()].filter(thread => thread.messages.length > 0).length;
}

/** The host task's private threads on one pull request's comments, keyed by comment. */
export function privateThreadSource(discussions: TaskDiscussions, pr: Pick<PullRequestDto, 'repo' | 'number'>,
  busyReason = ANSWERING_ELSEWHERE, workspaceId?: string): PrivateThreadSource {
  return {
    workspaceId,
    threads: new Map(discussions.commentThreads.flatMap(thread => thread.comment !== null
      && thread.comment.repo.toLowerCase() === pr.repo.toLowerCase() && thread.comment.number === pr.number
      ? [[thread.comment.key, thread] as const] : [])),
    busy: discussions.busy,
    busyReason,
    disabledReason: discussions.disabledReason,
    ask: async (key, question, _to, shared = []) => {
      await discussions.askComment({ repo: pr.repo, number: pr.number, key, question, ...shared.length === 0 ? {} : { shared } });
    },
    resolve: (thread, resolved) => discussions.resolve(thread.id, resolved, thread.version),
    retry: (thread, messageId) => discussions.retry(thread.id, messageId),
    draftReply: thread => discussions.draftReply(thread.id),
  };
}

/** Private discussions through the review routes, which reach its workflow-owned task. */
export function reviewThreadBridge(reviewId: string): DiscussionBridgePort {
  return {
    listTaskDiscussions: () => window.bridge.listReviewDiscussions(reviewId),
    askTaskDiscussionComment: request => window.bridge.askReviewCommentThread(reviewId, request.key, request.question, ...request.shared === undefined ? [] : [request.shared]),
    resolveTaskDiscussion: request => window.bridge.resolveReviewDiscussion(reviewId, request.discussionId, request.resolved, request.expectedVersion),
    retryTaskDiscussion: request => window.bridge.retryReviewDiscussion(reviewId, request.discussionId, request.messageId),
    draftTaskDiscussionReply: request => window.bridge.draftReviewCommentReply(reviewId, request.discussionId),
    openTaskDiscussion: request => window.bridge.openReviewDiscussion(reviewId, { turnId: request.turnId, quote: request.quote, occurrence: request.occurrence, question: request.question }),
    askTaskDiscussion: request => window.bridge.askReviewDiscussion(reviewId, request.discussionId, request.question),
  };
}

type PrivateThreadView = Pick<PrivateThreads, 'forward' | 'show' | 'drafts' | 'asks'>;

/** A PR page keeps its drafts across navigation to setup; other hosts keep their existing local view state. */
export function usePrivateThreads(source: PrivateThreadSource | undefined, pullRequestKey?: string): PrivateThreads | undefined {
  const cacheKey = pullRequestKey === undefined ? null : `private-thread-drafts:${pullRequestKey}`;
  const [view, setView] = useState<PrivateThreadView>(() => (cacheKey === null ? undefined : getCached<PrivateThreadView>(cacheKey))
    ?? { forward: null, show: true, drafts: new Map() });
  const live = useRef(view);
  live.current = view;
  const update = (change: (current: PrivateThreadView) => PrivateThreadView) => {
    // A send can finish after navigation; update the saved draft even after this view unmounts.
    const next = change((cacheKey === null ? undefined : getCached<PrivateThreadView>(cacheKey)) ?? live.current);
    live.current = next;
    if (cacheKey !== null) setCached(cacheKey, next);
    setView(next);
  };
  return source === undefined ? undefined : {
    ...source, ...view,
    setDraft: (key, draft, ifUnchanged) => update(current => {
      if (ifUnchanged !== undefined && (current.drafts.get(key) ?? '') !== ifUnchanged) return current;
      const drafts = new Map(current.drafts);
      if (draft === '') drafts.delete(key);
      else drafts.set(key, draft);
      return { ...current, drafts };
    }),
    setAsk: (key, change) => update(current => ({ ...current, asks: new Map(current.asks).set(key, { ...NO_ASK, ...current.asks?.get(key), ...change }) })),
    setForward: forward => update(current => ({ ...current, forward, show: forward !== null || current.show })),
    setShow: show => update(current => ({ ...current, show, forward: show ? current.forward : null })),
  };
}

/**
 * One line of a comment, stripped of the markdown and HTML that read as noise when they cannot render. Emphasis marks go only at a word's
 * edge, so snake_case and a*b keep theirs; only HTML's own tag names count as tags, so List<String> stays, and a comment or tag a clipped
 * body cut short goes too.
 */
export function commentExcerpt(body: string): string {
  const line = body
    .replace(/<!--[\s\S]*?(?:-->|$)/g, ' ')
    .replace(/<\/?(?:a|b|i|em|strong|code|pre|br|p|img|sub|sup|div|span|kbd|h[1-6]|ul|ol|li|blockquote|hr|table|thead|tbody|tr|td|th|details|summary|picture|source)\b[^>]*(?:>|$)/gi, ' ')
    .replace(/```[^\n]*\n?/g, ' ')
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/^\s{0,3}(?:-{3,}|\*{3,}|_{3,})\s*$/gm, '')
    .replace(/^\s{0,3}(?:#{1,6}|>|[-*+]|\d+[.)])\s+/gm, '')
    .replace(/^\[[ xX]\]\s+/gm, '')
    .replace(/`/g, '')
    .replace(/(^|[^\p{L}\p{N}*_~])[*_~]+|[*_~]+(?=[^\p{L}\p{N}*_~]|$)/gu, '$1')
    .replace(/\s+/g, ' ')
    .trim();
  return line.length <= 160 ? line : `${line.slice(0, 159).trimEnd()}…`;
}

/** The agent's draft addressed to the commenter, after whatever the user already wrote. */
export function withMention(draft: string, text: string, login: string): string {
  const mentioned = new RegExp(`(^|[^\\w-])@${login.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\w-])`, 'i').test(text);
  const reply = mentioned || login === '' ? text : `@${login} ${text}`;
  return draft.trim() === '' ? reply : `${draft.trimEnd()}\n\n${reply}`;
}

function held(threads: PrivateThreads, threadKey: string): TaskDiscussionDto | null {
  const thread = threads.threads.get(threadKey);
  return thread !== undefined && thread.messages.length > 0 && threads.forward !== threadKey ? thread : null;
}

function replies(talk: readonly TaskDiscussionDto[]): string {
  const count = talk.reduce((sum, thread) => sum + replyCount(thread), 0);
  return count === 1 ? '1 reply' : `${count} replies`;
}

const NO_ASK: PrivateAsk = { to: null, alone: false };

/** A comment's conversations, which read as one talk. */
function talkOf(threads: PrivateThreadSource, threadKey: string): TaskDiscussionDto[] {
  const thread = threads.threads.get(threadKey);
  return threads.talks?.get(threadKey) ?? (thread === undefined ? [] : [thread]);
}

/** The question of a talk that has no answer and can be asked again. */
function unanswered(talk: readonly TaskDiscussionDto[]) {
  return talk.flatMap(thread => {
    const message = thread.pending ? null : retryTarget(thread);
    return message === null ? [] : [{ thread, message }];
  }).at(-1) ?? null;
}

export function PrivateThreadsToggle({ threads }: { threads: PrivateThreads }) {
  const hidden = hiddenThreadCount(threads);
  const title = threads.show ? 'Hide private threads' : `Show private threads${hidden > 0 ? ` (${hidden} hidden)` : ''}`;
  return (
    <button type="button" className="pr-private-toggle" aria-label="Private threads" aria-pressed={threads.show}
      title={title} onClick={() => threads.setShow(!threads.show)}>
      <MessagesSquare size={16} aria-hidden="true" />
    </button>
  );
}

export function FixWithAgent({ fix, comment, workspaceId, disabledReason }: {
  fix: NonNullable<PrivateThreadSource['fix']>;
  comment: FixableComment;
  workspaceId?: string;
  disabledReason: string | null;
}) {
  const [state, setState] = useState<'idle' | 'choosing' | 'sending' | 'starting' | 'sent'>('idle');
  const [task, setTask] = useState<PullRequestTaskLink | null>(null);
  const [error, setError] = useState<string | null>(null);
  const send = async (launch?: TaskLaunch): Promise<void> => {
    setState(launch === undefined ? 'sending' : 'starting');
    setError(null);
    try {
      const result = await fix(comment, launch);
      if (typeof result !== 'string') setTask(result);
      setState(result === 'choose-agent' ? 'choosing' : 'sent');
    }
    catch (cause) {
      setError(errorMessage(cause));
      setState('idle');
    }
  };
  if (task !== null) {
    return <button type="button" className="pr-ask-agent" title="Sent to the development task’s agent. Open the task."
      onClick={() => zoomReference({ kind: 'task', ...task })}>Open task</button>;
  }
  return <>
    {error !== null && <span className="pr-thread-reply__error" role="alert">{error}</span>}
    <button type="button" className="pr-ask-agent" disabled={state !== 'idle' || disabledReason !== null}
      title={disabledReason ?? (state === 'sent' ? 'Sent to this task’s agent' : 'The development task’s agent checks the comment and fixes it in a new turn.')}
      onClick={() => { void send(); }}>
      {state === 'sending' ? 'Sending…' : state === 'starting' ? 'Starting task…' : state === 'sent' ? 'Sent to agent' : 'Fix with agent'}
    </button>
    {state === 'choosing' && workspaceId !== undefined && <StartFixDialog workspaceId={workspaceId} author={comment.author}
      onConfirm={launch => { void send(launch); }} onCancel={() => setState('idle')} />}
  </>;
}

function StartFixDialog({ workspaceId, author, onConfirm, onCancel }: {
  workspaceId: string;
  author: string;
  onConfirm: (launch: TaskLaunch) => void;
  onCancel: () => void;
}) {
  const choice = useLaunchChoice(workspaceId);
  return <ConfirmDialog title="Start a task to fix this comment?" confirmLabel="Start task"
    confirmDisabled={!launchReady(choice.providers, choice.laneId, choice.model)}
    onConfirm={() => onConfirm(choice.launch)} onCancel={onCancel}>
    <p>Choose the agent for this pull request&rsquo;s development task. It starts with {author}&rsquo;s comment.</p>
    <LaunchFields {...choice} fieldClassName="sh-confirm-dialog__choice" />
  </ConfirmDialog>;
}

/**
 * The header chip of a thread behind its comment, then Ask agent and, where the host can fix it, Fix with agent, which sit right before
 * the comment's menu. Only other people's comments offer them; a thread already behind the user's own comment keeps its chip.
 */
export function PrivateThreadControls({ threads, threadKey, own, comment }: {
  threads: PrivateThreads;
  threadKey: string;
  own: boolean;
  comment: FixableComment;
}) {
  threads = { ...threads, ...threads.statusFor?.(threadKey) };
  const available = useAgentAvailability(threads.workspaceId);
  const thread = held(threads, threadKey);
  const talk = thread === null ? [] : talkOf(threads, threadKey);
  const pending = talk.some(each => each.pending);
  const resolved = talk.length > 0 && talk.every(each => each.resolved);
  const failed = !pending && unanswered(talk) !== null;
  return <>
    {thread !== null && !threads.show && (
      <button type="button" className="pr-private-chip is-hidden" onClick={() => threads.setShow(true)}>Private thread hidden</button>
    )}
    {thread !== null && threads.show && (
      <button type="button" className={`pr-private-chip${resolved && !pending && !failed ? ' is-resolved' : ''}`}
        title={resolved ? 'Open the resolved private thread' : 'Bring the private thread forward'}
        onClick={() => threads.setForward(threadKey)}>
        {pending ? 'Local · answering…'
          : failed ? 'Local · couldn’t answer'
            : resolved ? <><span className="pr-private-chip__check" aria-hidden="true"><Check size={12} /></span>Resolved · {replies(talk)}</>
              : `Local · ${replies(talk)}`}
        <ArrowUp size={14} aria-hidden="true" />
      </button>
    )}
    {!own && available.any && <button type="button" className="pr-ask-agent" disabled={threads.disabledReason !== null}
      title={threads.disabledReason ?? 'Ask the agent about this comment. Private.'} onClick={() => threads.setForward(threadKey)}>
      Ask agent
    </button>}
    {!own && threads.fix !== undefined
      && <FixWithAgent fix={threads.fix} comment={comment} workspaceId={threads.workspaceId} disabledReason={threads.fixDisabledReason ?? null} />}
  </>;
}

/** The green edge of a thread that sits behind its comment. */
export function PrivateThreadTab({ threads, threadKey }: { threads: PrivateThreads; threadKey: string }) {
  if (held(threads, threadKey) === null || !threads.show) return null;
  return <button type="button" className="pr-private-tab" aria-label="Open the local thread" title="Open the local thread"
    onClick={() => threads.setForward(threadKey)} />;
}

const VALID: Record<CommentSummaryDto['valid'], [string, string]> = {
  yes: ['Valid', 'is-ready'], partly: ['Partly valid', 'is-warn'], no: ['Not valid', 'is-neutral'], unsure: ['Unsure', 'is-neutral'],
};
const ACT: Record<CommentSummaryDto['do'], [string, string]> = {
  yes: ['Do', 'is-ready'], your_call: ['Your call', 'is-provisional'], no: ['Skip', 'is-neutral'],
};
const SIZE: Record<Exclude<CommentSummaryDto['size'], ''>, [string, string]> = {
  trivial: ['Trivial', 'is-neutral'], small: ['Small', 'is-neutral'], big: ['Big', 'is-warn'],
};

/** Reviewer-derived text, so every field stays plain text: never markdown, never a link. */
function CommentSummary({ summary }: { summary: CommentSummaryDto }) {
  const pills = [VALID[summary.valid], ACT[summary.do], summary.do === 'no' || summary.size === '' ? null : SIZE[summary.size]];
  return (
    <div className="pr-private-summary">
      <p>{summary.ask}</p>
      <p className="pr-private-summary__pills">
        {pills.map(pill => pill !== null && <span key={pill[0]} className={`agr-pill ${pill[1]}`}>{pill[0]}</span>)}
      </p>
      <p><strong>Why:</strong> {summary.why}</p>
      {summary.plan !== '' && <p><strong>Plan:</strong> {summary.plan}</p>}
    </div>
  );
}

/**
 * A comment with its private thread brought forward: the comment folds to one line and the thread
 * opens in its place, so the comments before and after it keep their positions.
 */
export function PrivateThreadForward({ threads, threadKey, author, avatarUrl, timestamp, body, repository, viewerLogin, onDraftReply }: {
  threads: PrivateThreads;
  threadKey: string;
  author: string;
  avatarUrl: string | null;
  timestamp: string | null;
  body: string;
  repository: string;
  viewerLogin?: string;
  /** Review-thread comments only: their thread has a reply editor to fill. */
  onDraftReply?: (thread: TaskDiscussionDto) => void;
}) {
  const { to: picked, alone } = threads.asks?.get(threadKey) ?? NO_ASK;
  const agents = threads.agents ?? [];
  const to = agents.length < 2 ? undefined : picked ?? threads.agentFor?.(threadKey) ?? agents[0];
  threads = { ...threads, ...threads.statusFor?.(threadKey, to) };
  const available = useAgentAvailability(threads.workspaceId);
  const [unfolded, setUnfolded] = useState(true);
  const [sharing, setSharing] = useState(false);
  const draft = threads.drafts.get(threadKey) ?? '';
  const setDraft = (value: string): void => threads.setDraft(threadKey, value);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const talk = talkOf(threads, threadKey);
  const started = talk.some(each => each.messages.length > 0);
  const answering = talk.find(each => each.pending);
  const failure = answering === undefined ? unanswered(talk) : null;
  const resolved = started && talk.every(each => each.resolved);
  const said = talk.flatMap(each => each.messages.map(message => ({ thread: each, message })))
    .filter(each => !isSummaryRequest(each.message)).toSorted((left, right) => Date.parse(left.message.createdAt) - Date.parse(right.message.createdAt));
  const nameOf = (each: TaskDiscussionDto) => agents.length < 2 || threads.agentOf === undefined ? 'Agent' : AGENT_NAMES[threads.agentOf(each)];
  const { offer, reread } = useTalkOffer(to === undefined || threads.offer === undefined ? undefined : () => threads.offer?.(threadKey, to) ?? Promise.resolve(null),
    JSON.stringify([threadKey, to, talk.map(each => [each.id, each.version, each.pending])]));
  const settle = async (next: boolean): Promise<void> => {
    for (const each of talk) if (each.resolved !== next) await threads.resolve(each, next);
  };

  const run = async (action: () => Promise<void>): Promise<boolean> => {
    setSending(true);
    setError(null);
    try {
      await action();
      return true;
    }
    catch (cause) {
      setError(errorMessage(cause));
      return false;
    }
    finally {
      setSending(false);
    }
  };
  const send = async (): Promise<void> => {
    if (!available.any || sending || threads.busy || threads.sendDisabledReason || (started && draft.trim() === '')) return;
    const shared = alone ? [] : sharedIds(offer);
    setSharing(false);
    if (await run(() => to === undefined ? threads.ask(threadKey, draft.trim()) : threads.ask(threadKey, draft.trim(), to, shared))) {
      threads.setDraft(threadKey, '', draft);
      threads.setAsk?.(threadKey, { alone: false });
    }
    else reread();
  };
  const cancel = (): void => {
    setDraft('');
    if (!started) threads.setForward(null);
  };

  const errorNote = error !== null && <span className="pr-thread-reply__error" role="alert">{error}</span>;
  const controls = !available.any
    ? <footer className="lrc__foot"><AgentSetupNotice workspaceId={threads.workspaceId} /></footer>
    : threads.disabledReason !== null
    ? <footer className="lrc__foot"><span className="pr-local-review__note" role="status">{threads.disabledReason}</span></footer>
    : resolved
      ? <footer className="lrc__foot pr-private-resolved">
        <span>The posted thread is unchanged.</span>
        {errorNote}
        <button type="button" className="lrc__action" disabled={sending}
          onClick={() => { void run(() => settle(false)); }}>Reopen</button>
      </footer>
      : <footer className="lrc__foot is-composing pr-private-compose">
        {to !== undefined && <div className="pr-private-people" onKeyDown={event => {
          if (event.key !== 'Escape' || !sharing) return;
          event.preventDefault();
          event.stopPropagation();
          setSharing(false);
        }}>
          <span role="group" aria-label="Who to ask">
            {agents.map(agent => <button key={agent} type="button" aria-pressed={agent === to}
              onClick={() => threads.setAsk?.(threadKey, { to: agent })}>{AGENT_NAMES[agent]}</button>)}
          </span>
          {offer !== null && <ShareButton offer={offer} off={alone} open={sharing} onToggle={() => setSharing(now => !now)} />}
          {offer !== null && sharing && <SharePanel offer={offer} off={alone} onOff={off => threads.setAsk?.(threadKey, { alone: off })} onClose={() => setSharing(false)} />}
        </div>}
        <ReviewComposer repository={repository} value={draft} autoFocus busy={sending}
          ariaLabel="Private question to the agent"
          placeholder={to !== undefined ? `Ask the ${AGENT_NAMES[to].toLowerCase()}…` : started ? 'Reply to the agent…' : `Ask about ${author}’s comment…`}
          primaryLabel={started ? 'Reply' : 'Ask agent'} allowEmpty={!started} sendingLabel={threads.sendingLabel}
          disabledReason={threads.sendDisabledReason}
          waitingReason={threads.busy ? (answering !== undefined ? 'Wait for the agent’s answer' : threads.busyReason) : null}
          extra={threads.setup}
          secondary={started ? <Button variant="ghost" size="sm" type="button" disabled={sending}
            onClick={() => { void run(() => settle(true)).then(done => { if (done) threads.setForward(null); }); }}>
            <Check aria-hidden="true" />Resolve locally</Button> : undefined}
          onChange={setDraft} onSubmit={send} onCancel={cancel} />
        {errorNote}
        {(error !== null || failure !== null) && threads.modelSettingsHref && <p className="pr-local-review__note">
          <a href={threads.modelSettingsHref}>Model settings</a>
        </p>}
      </footer>;

  return (
    <div className="pr-private-forward">
      <div className="pr-private-fold">
        <div className="pr-private-fold__line">
          <button type="button" className="pr-private-fold__toggle" aria-expanded={unfolded}
            title={unfolded ? 'Fold comment' : 'Show comment'} onClick={() => setUnfolded(value => !value)}>
            <ChevronRight size={12} aria-hidden="true" className={unfolded ? 'is-open' : undefined} />
            <Avatar login={author} avatarUrl={avatarUrl} size={18} />
            <strong>{author}</strong>
            <time>{relativeTime(timestamp)}</time>
            {!unfolded && <span className="pr-private-fold__excerpt">{commentExcerpt(body)}</span>}
          </button>
          <button type="button" className="pr-private-fold__back" onClick={() => threads.setForward(null)}>Back to comment</button>
        </div>
        {unfolded && <div className="pr-private-fold__body"><MarkdownBody body={body} repository={repository} /></div>}
      </div>
      <div className="pr-private-thread">
        <LocalCard resolved={resolved} open chip="Private" controls={controls}
          title={<span className="lrc__title"><strong>Private thread</strong> · on {author}’s comment · only the {agents.length < 2 ? 'agent sees' : 'agents see'} this</span>}>
          {threads.earlierThreads?.get(threadKey)?.map(earlier => <details key={earlier.id} className="pr-private-history">
            <summary>Other saved conversation · {replies([earlier])}</summary>
            {earlier.messages.filter(message => !isSummaryRequest(message)).map(message => {
              const agent = message.author === 'AGENT';
              const summary = agent ? parseCommentSummary(message.body) : null;
              return <LocalCardMessage key={message.id} timestamp={message.createdAt} author={agent ? 'Agent' : 'You'}
                avatar={agent ? <ProviderAvatar id={earlier.providerLane} /> : <Avatar login={viewerLogin ?? 'You'} size={22} allowGitHubFallback={viewerLogin !== undefined} />}>
                {summary !== null ? <CommentSummary summary={summary} /> : <MarkdownBody body={message.body} repository={repository} />}
              </LocalCardMessage>;
            })}
            {earlier.replyDraft && <LocalCardMessage timestamp={earlier.updatedAt} author="Reply draft"
              avatar={<ProviderAvatar id={earlier.providerLane} />}>
              <MarkdownBody body={earlier.replyDraft} repository={repository} />
            </LocalCardMessage>}
          </details>)}
          {said.map(({ thread, message }) => {
            const agent = message.author === 'AGENT';
            const summary = agent ? parseCommentSummary(message.body) : null;
            return <LocalCardMessage key={message.id} timestamp={message.createdAt} author={agent ? nameOf(thread) : 'You'}
              avatar={agent
                ? <ProviderAvatar id={thread.providerLane} />
                : <Avatar login={viewerLogin ?? 'You'} size={22} allowGitHubFallback={viewerLogin !== undefined} className="pr-private-you" />}
              menu={onDraftReply !== undefined && (available.development || thread.replyDraft) && (
                <button type="button" className="pr-private-draft"
                  disabled={!thread.replyDraft && (threads.busy || thread.pending || threads.disabledReason !== null || replyCount(thread) === 0)}
                  title={thread.replyDraft ? 'Open the prepared draft in the reply editor. Nothing is posted.' : 'Agent drafts a reply from this thread. Nothing is posted.'} onClick={() => onDraftReply(thread)}>
                  {thread.replyDraft ? 'Use draft' : 'Draft with agent'}
                </button>)}>
              {summary !== null ? <CommentSummary summary={summary} /> : <MarkdownBody body={message.body} repository={repository} />}
              {message.shared !== undefined && <SharedCount share={message.shared} />}
            </LocalCardMessage>;
          })}
          {talk.map(each => each.replyDraft && <LocalCardMessage key={each.id} timestamp={each.updatedAt} author="Reply draft"
            avatar={<ProviderAvatar id={each.providerLane} />}>
            <MarkdownBody body={each.replyDraft} repository={repository} />
            <p className="pr-local-review__note">Private draft · review and edit before posting.</p>
          </LocalCardMessage>)}
          {talk.map(each => each.replyDraftError && <p key={each.id} className="pr-thread-reply__error" role="alert">
            Reply draft could not be prepared: {each.replyDraftError}. Choose Draft with agent to retry.
          </p>)}
          {failure !== null && (
            <div className="pr-private-retry" role="alert">
              <span>{failure.message.error ?? (isSummaryRequest(failure.message) ? 'The summary was interrupted.' : 'The answer was interrupted.')}</span>
              {available.any && <button type="button" disabled={threads.busy || sending || threads.disabledReason !== null}
                title={threads.busy ? threads.busyReason : undefined}
                onClick={() => { void run(() => threads.retry(failure.thread, failure.message.id)); }}>Retry</button>}
            </div>
          )}
          {answering !== undefined && (
            <LocalCardMessage timestamp={null} author={nameOf(answering)} avatar={<ProviderAvatar id={answering.providerLane} />}>
              <p className="pr-private-answering"><span className="sh-spinner is-spinning"><LoaderCircle className="pr-task-spinner" size={14} aria-hidden="true" /></span> {nameOf(answering)} is answering…</p>
            </LocalCardMessage>
          )}
        </LocalCard>
      </div>
    </div>
  );
}
