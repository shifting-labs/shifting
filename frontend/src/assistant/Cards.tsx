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
import { Button, TimelineItem, WorkLineage } from '@shifting/ui/slate';
import { useCallback, useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import {
  Activity, AlarmClock, ArrowDown, ArrowUpRight, Bot, Check, ChevronDown, ChevronRight, ChevronUp, Circle, CircleArrowUp, CircleCheck, CircleDot, CirclePause, CircleQuestionMark, Clock, Eye, EyeOff, FolderPen, GitCommitHorizontal, Globe, ListChecks, ListTodo, LoaderCircle, MessageCircle,
  MessageCircleQuestion, MessageSquareReply, Search, Send, ShieldAlert, ShieldCheck, ShieldOff, Sparkle, Square, SquareTerminal, Terminal, TriangleAlert, Undo2, Upload, X, XCircle,
  type LucideIcon,
} from 'lucide-react';
import { ActivitySection, AnswerField, Answers, AskLine, DecisionHead, DecisionNowItem, type DecisionNow, FailTile, MoveUp, RepoName, WaitingItem, eventTime,
  type CardKind, type DecisionAsk } from '../home/HomeCard';
import { MoreMenu, type MoreChoice } from '../home/MoreMenu';
import { CoversLine, withAlso } from '../home/PullCovers';
import { HOLD_MS, Stopped, useHoldScope, useKept, type Acting, type HoldSubject, type HoldWords, type Holding } from '../home/hold';
import { clock, plural } from '@shifting/ui/displayText';
import { ago, relativeTime } from '@shifting/ui/relativeTime';
import { latestStep, newestSteps, PendingApprovalCard, shellCommand, type ApprovalDecider, type TaskStep } from '../agents/AgentConversation';
import { DECIDE_FOR_ME } from '../agents/contracts';
import { useAssistantSuggestion } from '../agents/assistantSuggestion';
import { approvalDecisions, approvalQuestions } from '../agents/model';
import { TaskTypeIcon } from '../agents/TaskListCards';
import { TASK_TYPES, type TaskType } from '../agents/taskList';
import { currentPlan, projectTranscript, type PlanStep, type TranscriptTurn } from '../agents/transcript';
import { SourceIcon } from '../cards/Card';
import { RuleSource, type RuleHistory } from '../cards/RuleSource';
import { ThinComposer } from '../Composer';
import { ConfirmDialog } from '../ConfirmDialog';
import { plainLine, renderMarkdown } from '../agents/markdown';
import { pollVisible } from '../ide/pollVisible';
import { APPROVAL_NOTICE, ARTIFACT_NOTICE, DECIDE_NOTICE, NOTICE_ACTIONS, REPLIES_NOTICE, RULE_NOTICE, noticeLabel, type AppNotice } from '../notices/contracts';
import { errorMessage } from '../errorMessage';
import { StoredPullRequestIcon } from '../pulls/PullRequestStateIcon';
import { effortLabel, laneLabel } from '../settings/model';
import { ProviderIcon, providerBrand } from '../agents/ProviderIcon';
import { taskInputs, useAgentTask } from '../agents/lineage';
import { settingsRoute } from '../settings/routes';
import type { AgentEventEnvelope } from '../agents/events';
import type { AgendaTargetDto, AgentPendingApprovalDto, AssistantDecisionLevel, AssistantRuleActionDto, HeldReviewReplyDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { useNow, useTimeLeft } from '../useNow';
import { firstSentence, type ResultDigest } from './results';
import { ruleAsk } from './ruleAsk';
import { SmallAsk } from './SmallCard';
import { clearLater, clearingTitle, receiptOf, settle, undoClear, useSettled, type Receipt } from './settled';
import { usePointTarget } from './pointTargets';

const STEP_POLL_MS = 2000;
const TASK: CardKind = { label: 'Task', icon: ListChecks };
const REVIEW: CardKind = { label: 'Review', icon: Eye };
const MOVE_UP: CardKind = { label: 'Move up?', icon: CircleArrowUp };

export const heading = (notice: AppNotice): string => notice.pullRequestTitle ?? notice.title;

/** An agent's name for a card's source, or null when the card draws the agent's logo instead (CardRow's agent). */
export const laneWord = (laneId: string): string | null => providerBrand(laneId) === null ? laneLabel(laneId) : null;

/** Where a task's card lives, small: the task, its repository and the agent. */
export const taskSource = (notice: AppNotice, ...extra: (string | null)[]): string =>
  [notice.title, notice.repository, ...extra, laneWord(notice.laneId)].filter(part => part !== null && part !== '').join(' · ');

/** Where a decision comes from: the pull request it is about first, or else the task, so the user knows what they answer for; the line's icon says which. */
export const decisionSource = (notice: AppNotice): string =>
  notice.pullRequest === null ? taskSource(notice) : [notice.pullRequest, notice.title, laneWord(notice.laneId)].filter(part => part !== null).join(' · ');

/** The pull request a notice names as "owner/repo#number". */
export const pullOf = (notice: Pick<AppNotice, 'pullRequest'>): { repo: string; number: number } | null => {
  const at = notice.pullRequest?.lastIndexOf('#') ?? -1;
  return notice.pullRequest == null || at < 1 ? null : { repo: notice.pullRequest.slice(0, at), number: Number(notice.pullRequest.slice(at + 1)) };
};

type Subject = Pick<AgendaTargetDto, 'kind' | 'workspaceId' | 'repo' | 'number' | 'accountId'>;

function TaskSubjectIcon({ type }: { type: TaskType }) {
  const title = `${TASK_TYPES[type].label} task`;
  return <span className="assistant-card__subject" role="img" aria-label={title} title={title}><TaskTypeIcon type={type} size={14} /></span>;
}

/**
 * What a card is about, drawn as GitHub draws it: a pull request or an open issue in its state's colour; else a Jira ticket, a work item,
 * or a task by its type. A pull request's state comes from its stored row, never from GitHub.
 */
export function SubjectIcon({ subject }: { subject: Subject }) {
  const { kind, repo, number } = subject;
  if (kind === 'PULL' && repo !== null && number !== null) {
    return <span className="assistant-card__subject">
      <StoredPullRequestIcon repo={repo} number={number} workspaceId={subject.workspaceId ?? undefined} accountId={subject.accountId ?? undefined} size={14} />
    </span>;
  }
  const mark: [string, ReactNode] | null = kind === 'ISSUE' ? ['Open issue', <CircleDot size={14} aria-hidden="true" />]
    : kind === 'JIRA' ? ['Jira ticket', <SourceIcon source="jira" size={14} />]
      : kind === 'WORK' ? ['Work item', <ListTodo size={14} aria-hidden="true" />] : null;
  if (mark === null) return <TaskSubjectIcon type={kind === 'REVIEW' ? 'review' : 'dev'} />;
  const [title, icon] = mark;
  return <span className={`assistant-card__subject${kind === 'ISSUE' ? ' is-open' : ''}`} role="img" aria-label={title} title={title}>{icon}</span>;
}

/** A notice's subject: the pull request it names, else its task. */
export function NoticeSubject({ notice }: { notice: AppNotice }) {
  const pull = pullOf(notice);
  return <SubjectIcon subject={pull === null ? { kind: notice.reviewId === null ? 'TASK' : 'REVIEW', workspaceId: notice.workspaceId, repo: null, number: null }
    : { kind: 'PULL', workspaceId: notice.workspaceId, ...pull }} />;
}

/** The agent a task's card names: the reviewer of a review, else the dev agent. */
const agentOf = (notice: Pick<AppNotice, 'reviewId'>): string => notice.reviewId === null ? 'Dev agent' : 'Reviewer';

/** The agent as its card names it: its part in the work, or on a small card, which has no line of facts, its own name. */
export function useAgentName(notice: AppNotice): string {
  return useHoldScope()?.small === undefined ? agentOf(notice) : laneLabel(notice.laneId);
}

/** The agent on a card's facts line; its provider, model and effort are its tooltip. */
function AgentFact({ who, notice, model, effort }: { who: string; notice: AppNotice; model: string | null | undefined; effort: string | null }) {
  return <span className="decision-card__who" title={[laneLabel(notice.laneId), model, effort === null ? null : `${effortLabel(effort)} effort`].filter(Boolean).join(' · ')}>
    <Bot size={14} aria-hidden="true" />{who}</span>;
}

/** A task's facts on a Home card: its repository, the agent that works on it, and when it last did. */
export function TaskFacts({ notice, who, when }: { notice: AppNotice; who: string; when: string }) {
  const { task, model } = useAgentTask(notice.taskId.startsWith('rule:') ? null : notice.taskId, notice.workspaceId);
  const repo = pullOf(notice)?.repo ?? notice.repository;
  return <>
    <RepoName repo={repo} />
    <AgentFact who={who} notice={notice} model={model} effort={task?.defaults.effort ?? null} />
    <span>{when}</span>
  </>;
}

/** What Slate's decision card adds to a card: its kind and what opens it, where and who asks and when, and what it needs. */
export type Decision = {
  kind: CardKind; open: () => void; who: string; agent: ReactNode; at: string;
  /** The repository the work is in, as "owner/repo". */
  repo: string;
  /** Where the work came from, after who asks. */
  lineage?: ReactNode;
  /** What the decision needs from the user, as the Assistant read it. */
  needs?: string;
  /** The agent's last words in the turn that asked, for the question's context. */
  last?: ReactNode;
  /** The user's answer while it waits with Undo or runs; the card shows the decision in place of the question. */
  answered?: { answer: string; own: boolean; recommended: boolean };
  /** The people its words may name, such as the pull request's author; never the user. */
  people?: readonly string[];
  /** On a small card: what the task was asked and what it answered, each folded. */
  folds?: ReactNode;
};

/**
 * An agent's card on Home drawn as a request, as a pull request's card is: what it is about with its facts, the ask and what it needs, then
 * its activity, which ends in the event that waits on the user, with what that event holds over the answer.
 */
export type AgentRequest = {
  mark: LucideIcon;
  /** What the mark stands for, as its tooltip says it. */
  kind: string;
  yours?: boolean;
  title: string;
  open?: { label: string; run: () => void };
  facts?: ReactNode;
  ask: DecisionAsk;
  needs?: string;
  event: { icon: LucideIcon; actor?: string; action: ReactNode; at: string; body?: ReactNode };
};

/** The event a request card ends in: in its box while it waits on the user, its content, then the answer. */
function RequestEvent({ event, waits, children }: { event: AgentRequest['event']; waits: boolean; children: ReactNode }) {
  const now = useNow(waits);
  const Icon = event.icon;
  const says = { icon: <Icon />, actor: event.actor, action: event.action, time: eventTime(event.at),
    dateTime: event.at, children: <div className="request-body">{event.body}{children}</div> };
  return waits ? <WaitingItem {...says} since={event.at} now={now} /> : <TimelineItem {...says} />;
}

/** How long an answer stays in view before it arrives: history that loads over it first moves it away, unseen. */
const ARRIVE_DELAY_MS = 600;

/** The button to what waits on the user: the amber of its box, opaque over what scrolls under it. */
const JUMP_TO_ASK = 'rounded-full border border-warning bg-[color-mix(in_oklab,var(--warning)_14%,var(--card))] text-foreground hover:bg-[color-mix(in_oklab,var(--warning)_24%,var(--card))]';

/** The answers that have come into view since the app started, so each arrives once. */
const arrived = new Set<string>();

/**
 * A decision card's answer: `ref` goes on it, and `data-arrived` marks it once it has come into view, which draws its box's edge or fades
 * its tint. `key` tells one ask from another, also when its card is drawn again. While the answer is below the window, `jump` ends the card
 * with a button that takes the user to it and says what it asks, when something waits on the user.
 */
export function useAnswer(key: string): { ref: (element: HTMLDivElement | null) => void; jump: (ask?: Pick<DecisionAsk, 'icon' | 'text'>) => ReactNode } {
  const [answer, setAnswer] = useState<HTMLDivElement | null>(null);
  const [below, setBelow] = useState(false);
  const ref = useCallback((element: HTMLDivElement | null) => {
    element?.toggleAttribute('data-arrived', arrived.has(key));
    setAnswer(element);
  }, [key]);
  useEffect(() => {
    if (answer === null) { setBelow(false); return; }
    let arrival: number | undefined;
    let observer: IntersectionObserver;
    // Home's composer covers the window's bottom, and is measured only after the card first shows.
    const covered = () => parseFloat(getComputedStyle(answer).getPropertyValue('--home-composer')) || 0;
    const watch = (bottom: number) => {
      observer = new IntersectionObserver(entries => {
        // A busy page gets several changes in one call, oldest first; only the last still holds.
        const entry = entries[entries.length - 1];
        window.clearTimeout(arrival);
        if (covered() !== bottom) { observer.disconnect(); watch(covered()); return; }
        setBelow(!entry.isIntersecting && entry.boundingClientRect.top >= (entry.rootBounds?.bottom ?? window.innerHeight));
        if (entry.isIntersecting) arrival = window.setTimeout(() => { arrived.add(key); answer.toggleAttribute('data-arrived', true); }, ARRIVE_DELAY_MS);
      }, { rootMargin: `0px 0px -${bottom}px` });
      observer.observe(answer);
    };
    watch(covered());
    return () => { window.clearTimeout(arrival); observer.disconnect(); };
  }, [answer, key]);
  return { ref, jump: ask => {
    if (!below || answer === null) return null;
    const Icon = ask?.icon ?? ChevronDown;
    return <div className={`decision-jump${ask === undefined ? '' : ' is-ask'}`}>
      <Button size="sm" type="button" className={ask === undefined ? undefined : JUMP_TO_ASK} title="Go to your answer" onClick={() => {
        answer.scrollIntoView({ block: 'center' });
        answer.querySelector<HTMLTextAreaElement>('textarea')?.focus({ preventScroll: true });
      }}><Icon aria-hidden="true" />{ask === undefined ? 'Jump to your answer' : <><span>{plainLine(ask.text)}</span><ArrowDown aria-hidden="true" /></>}</Button>
    </div>;
  } };
}

/** Where a card sits in Results or Decision, as its `data-strip` names it. */
export type Strip = 'decide' | 'next' | 'fyi' | 'failed';

export type Tone = 'accent' | 'warn' | 'danger' | 'success' | 'muted' | 'purple';

/**
 * One card of the Assistant, its content the full width: a line led by its kind as a tinted badge and what it is about, its age or
 * deadline at the end; then the verdict, its evidence as chips, anything the card adds, and its footer of actions.
 */
export function CardRow({ strip, state, tip, verdict, source, agent, rule, subject, side, expiresAt, evidence, children, actions, decision, request, urgent = false, id }: {
  strip?: Strip;
  /** The card's kind, such as Question or Result, as a StatePill. */
  state?: ReactNode;
  tip?: string;
  verdict: string;
  source: string;
  /** The agent the card comes from, drawn as its logo after the source; an agent with no logo is named in the source instead. */
  agent?: string;
  /** The rule that made the card, named after its source and opening what the rule did. */
  rule?: RuleHistory;
  /** What the card is about, such as its pull request in its state's colour, before the source. */
  subject?: ReactNode;
  side?: ReactNode;
  /** When an answer stops being waited for, counted down at the line's end. */
  expiresAt?: string;
  evidence?: ReactNode;
  children?: ReactNode;
  /** The card's footer: an ActionBar or ActionRow. */
  actions?: ReactNode;
  /**
   * An agent's question on Home, drawn as Slate's decision card: where it comes from, the question, why, who asks and when, what it is
   * about, then its activity, which ends in the answer: the card's own middle and its actions.
   */
  decision?: Decision;
  /** An agent's card on Home as a request; `children` and `actions` are its answer. */
  request?: AgentRequest;
  urgent?: boolean;
  id?: string;
}) {
  const scope = useHoldScope();
  // A card on Home is one the bar can point at.
  const sheet = useRef<HTMLDivElement>(null);
  usePointTarget(sheet, scope?.point ?? null);
  const answer = useAnswer(`${id ?? request?.title ?? source}:${decision?.at ?? request?.event.at ?? ''}`);
  const made = <>
    {agent !== undefined && providerBrand(agent) !== null
      && <span className="assistant-card__agent" role="img" aria-label={laneLabel(agent)} title={laneLabel(agent)}><ProviderIcon id={agent} size={14} /></span>}
    {rule !== undefined && <RuleSource history={rule} />}
  </>;
  const aside = side === undefined && expiresAt === undefined ? null
    : <span className="assistant-card__side">{side}{expiresAt !== undefined && <DeadlineTimer expiresAt={expiresAt} />}</span>;
  if (scope?.small !== undefined && (decision !== undefined || request !== undefined)) {
    const says = request === undefined
      ? { icon: CircleQuestionMark, tone: 'needs' as const, who: decision?.who, action: 'needs your decision', at: decision?.at ?? '', text: verdict, needs: decision?.needs, body: decision?.folds, answered: decision?.answered }
      : { icon: request.event.icon, tone: request.ask.tone, who: request.event.actor, action: request.event.action, at: request.event.at, text: request.ask.text, needs: request.needs, body: request.event.body };
    return <SmallAsk {...says} id={id} text={plainLine(says.text)} waits={strip !== 'fyi'} actions={actions}
      side={expiresAt === undefined ? <time dateTime={says.at} title={new Date(says.at).toLocaleString()}>{eventTime(says.at)}</time> : <DeadlineTimer expiresAt={expiresAt} />}>{children}</SmallAsk>;
  }
  // On Home a card is a decision card, an agent's question, or a request, which ends in the event that waits on the user.
  if (scope !== null && decision !== undefined) {
    const { ask, failed, acting } = scope;
    const answered = decision.answered !== undefined && acting !== undefined ? { ...decision.answered, left: acting.left } : undefined;
    const now: DecisionNow = { who: decision.who, at: decision.at, question: plainLine(verdict), last: decision.last ?? null, answered,
      body: <div ref={answer.ref} className="decision-answer">
        {ask?.line}{ask?.thread}<CoversLine decision={scope.merged} />{children}{actions}
      </div> };
    return (
      <div ref={sheet} className={`assistant-card is-sheet is-decision${urgent ? ' is-urgent' : ''}${ask?.active === true ? ' is-asking' : ''}`}
        data-card={id} data-strip={strip} tabIndex={id === undefined ? undefined : -1}>
        <DecisionHead mark={decision.kind.icon} kind={decision.kind.label} title={source} tip={tip}
          open={{ label: `Open ${decision.kind.label.toLowerCase()}`, run: decision.open }}
          side={<>{rule !== undefined && <RuleSource history={rule} />}{aside}{ask?.back}</>}
          facts={<>
            {scope.pullFacts ?? <RepoName repo={decision.repo} />}
            {decision.agent}
            <span>{answered === undefined ? `asked ${ago(decision.at)}` : 'you answered just now'}</span>
            {answered === undefined && decision.lineage}
            {answered !== undefined && acting?.left != null && <button type="button" className="slate-tl-link decision-card__undo"
              title="Take it back before anything happens" onClick={acting.onUndo}>Undo · {acting.left}s</button>}
          </>}
          ask={{ icon: CircleQuestionMark, tone: 'needs', text: plainLine(verdict) }} needs={decision.needs} people={decision.people} />
        {failed !== undefined && <FailTile why={failed} />}
        <div className="assistant-card__main">
          {scope.timeline?.(now) ?? <ActivitySection pinned={<DecisionNowItem now={now} />} />}
        </div>
        {answer.jump({ icon: CircleQuestionMark, text: verdict })}
      </div>
    );
  }
  if (scope !== null && request !== undefined) {
    const { ask, failed } = scope;
    const pinned = <RequestEvent event={request.event} waits={strip !== 'fyi'}>
      <div ref={answer.ref} className="decision-answer">
        {ask?.line}{ask?.thread}<CoversLine decision={scope.merged} />{children}{actions ?? (scope.holdButton === undefined ? undefined : <ActionRow />)}
      </div>
    </RequestEvent>;
    return (
      <div ref={sheet} className={`assistant-card is-sheet is-request${urgent ? ' is-urgent' : ''}${ask?.active === true ? ' is-asking' : ''}`}
        data-card={id} data-strip={strip} tabIndex={id === undefined ? undefined : -1}>
        <DecisionHead mark={request.mark} kind={request.kind} yours={request.yours} title={request.title} tip={tip ?? source} open={request.open}
          side={<>{rule !== undefined && <RuleSource history={rule} />}{expiresAt !== undefined && <DeadlineTimer expiresAt={expiresAt} />}{ask?.back}</>}
          facts={request.facts} ask={request.ask} needs={request.needs} />
        {failed !== undefined && <FailTile why={failed} />}
        <div className="assistant-card__main">
          {scope.timeline?.(undefined, { item: () => pinned }) ?? <ActivitySection pinned={pinned} />}
        </div>
        {answer.jump(strip === 'fyi' ? undefined : request.ask)}
      </div>
    );
  }
  const line = <div className="assistant-card__line">{state}{subject}<span className="assistant-card__source" title={source}>{source}</span>{made}{aside}</div>;
  return (
    <div className={`assistant-card${urgent ? ' is-urgent' : ''}`} data-card={id} data-strip={strip} tabIndex={id === undefined ? undefined : -1}>
      <div className="assistant-card__main">
        {line}
        <div className="assistant-card__verdict" title={tip}>{plainLine(verdict)}</div>
        {evidence !== undefined && <div className="assistant-evidence">{evidence}</div>}
        {children}
      </div>
      {actions}
    </div>
  );
}

/**
 * A held action inside its card: what Shifting is about to do, the seconds left, Undo, and a line draining along the bottom. With reduced
 * motion the line steps down each second instead (upfront.css).
 */
export function HoldStatus({ label, left, onUndo }: Holding) {
  return (
    <div className="hold-status" role="status">
      <Clock size={14} className="hold-status__icon" aria-hidden="true" />
      <span className="hold-status__label" title={label}>{label}</span>
      <span className="hold-status__note">Shifting acts in {left}s</span>
      <button type="button" className="hold-status__undo" title="Cancel it before Shifting acts" onClick={onUndo}><Undo2 size={14} aria-hidden="true" />Undo {left}s</button>
      <span className="hold-status__bar" aria-hidden="true" style={{ '--left': `${left / (HOLD_MS / 1000) * 100}%` } as CSSProperties}><span /></span>
    </div>
  );
}

/**
 * A Decide card's buttons while its own action waits or runs: what it is doing, with Undo while it waits, then every button, off until it
 * ends, so nothing on the card can be clicked twice.
 */
export function ActingButtons({ acting, children }: { acting?: Acting; children: ReactNode }) {
  return <>
    {acting !== undefined && <span className="card-acting" role="status">
      <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span>{acting.label}
      {acting.left !== null && <button type="button" className="hold-status__undo" title="Take it back before anything happens" onClick={acting.onUndo}>
        <Undo2 size={14} aria-hidden="true" />Undo {acting.left}s
      </button>}
    </span>}
    <fieldset className="card-acting__buttons" disabled={acting !== undefined}>{children}</fieldset>
  </>;
}

/** How long ago a card's news came, as its right side shows it. */
export const Age = ({ at }: { at: string }) => <time className="assistant-age" dateTime={at} title={new Date(at).toLocaleString()}>{relativeTime(at, { suffix: false })}</time>;

/** The label on the cards that are not news, such as a drafted issue or an offered rule. */
/** The form an offer or a draft is answered in: its head, its fields with the last failure, a note, and the buttons. */
export function OfferForm({ className = 'assistant-draft', label, head, children, note, actions, busy, error, ready, save, saving = 'Saving…', onSave, onNotNow }: {
  className?: string; label: string; head: ReactNode; children: ReactNode; note: ReactNode; actions?: ReactNode;
  busy: boolean; error: string | null; ready: boolean; save: string; saving?: string; onSave: () => void; onNotNow?: () => void;
}) {
  return (
    <form className={className} aria-label={label} onSubmit={event => { event.preventDefault(); onSave(); }}>
      <span className="assistant-card__state">Proposal</span>
      {head}
      <div className="assistant-draft__fields">
        {children}
        {error !== null && <p className="assistant-draft__error" role="alert"><TriangleAlert size={14} aria-hidden="true" />{error}</p>}
      </div>
      <div className="assistant-draft__actions">
        {note}
        <span className="assistant-spacer" />
        {actions}
        {onNotNow && <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} onClick={onNotNow}>Not now</Button>}
        {/* Secondary: a conversation stacks offers, and only one filled action may share a screen. is-primary stays: ⌘↵ finds it. */}
        <Button variant="secondary" size="sm" type="submit" className="assistant-button is-primary" aria-busy={busy} disabled={busy || !ready}>
          {busy && <span className="sh-spinner is-spinning"><LoaderCircle className="agt-spin" size={12} aria-hidden="true" /></span>}
          {busy ? saving : save}
        </Button>
      </div>
    </form>
  );
}

/** The app's individual authorization receipts kept with a report: what each rule allowed. */
export function ReportEvidence({ report }: { report: { ruleActions: AssistantRuleActionDto[] } }) {
  const rules = new Map<string, AssistantRuleActionDto[]>();
  for (const action of report.ruleActions) {
    const key = JSON.stringify([action.ruleId, action.ruleVersion, action.outcome]);
    rules.set(key, [...rules.get(key) ?? [], action]);
  }
  return <>
    {[...rules].map(([id, actions]) => {
      const allowed = actions.every(action => action.outcome === 'ALLOWED');
      // The Assistant's own decisions name what the user asked for, not a rule revision.
      if (actions[0].ruleId === DECIDE_FOR_ME) {
        return <details className="assistant-rule-receipt" key={id}>
          <summary><ShieldCheck size={14} aria-hidden="true" />Decided {actions.length} {actions.length === 1 ? 'card' : 'cards'} for you</summary>
          <ul>{actions.map((action, index) => <li key={index}>{action.detail}</li>)}</ul>
        </details>;
      }
      return <details className="assistant-rule-receipt" key={id}>
        <summary><ShieldCheck size={14} aria-hidden="true" />
          {allowed ? `Allowed ${actions.length} ${actions.length === 1 ? 'request' : 'requests'}` : `${actions.length} rule ${actions.length === 1 ? 'action' : 'actions'}`} under {actions[0].ruleName}
        </summary>
        <ul>{actions.map((action, index) => <li key={index}>{action.outcome.toLowerCase().replaceAll('_', ' ')} · {action.detail} <span className="assistant-dim">(rule revision {action.ruleVersion})</span></li>)}</ul>
      </details>;
    })}
  </>;
}

/** Evidence as an icon and a short count or name; the sentence goes in the tooltip. */
export function Chip({ icon, tone, title, mono = false, children }: { icon?: ReactNode; tone?: Tone; title: string; mono?: boolean; children: ReactNode }) {
  return <span className={`assistant-chip-e${tone === undefined ? '' : ` is-${tone}`}`} title={title}>{icon}{mono ? <span className="assistant-mono">{children}</span> : <span className="assistant-chip-e__text">{children}</span>}</span>;
}

/** A failure's own error line or the watchdog's, verbatim. */
/** Decide for me's pick on a card it showed rather than answered: why it would pick that, and that the user still answers. */
export const decideHistory = (pick: string, because: string): RuleHistory => ({ rule: 'Decide for me', level: 'Suggest', steps: [
  { label: 'What happened', text: 'The task stopped to ask you' },
  { label: 'Why', text: because },
  { label: 'What it did', text: pick },
  { label: 'Your answer', text: 'Waiting for you' },
] });

export function EvidenceLine({ icon: Icon, children }: { icon: LucideIcon; children: ReactNode }) {
  return <div className="assistant-line-e"><Icon size={12} aria-hidden="true" /><span>{children}</span></div>;
}

/** One click a card offers; a confirm string makes the click ask in place first. */
export type CardAction = { id: string; label: string; icon?: LucideIcon; run: () => Promise<void>; confirm?: string;
  /** Why the action cannot run yet; the button shows it and stays off. */
  blocked?: string };

/** Actions that only open something, or a box on the card: Home's hold never delays them. */
const OPENS: ReadonlySet<string> = new Set(['open', 'open-review', 'open-pr', 'open-task', 'open-checks', 'continue', 'draft', 'activate']);

/** Those that open the work itself, as the arrow over a task's own card does. */
const OPENS_WORK: ReadonlySet<string> = new Set(['open', 'open-review', 'open-task']);

/** What a held action says while it waits and once it ran, by its id; any other keeps its own label. */
const HELD: Record<string, (label: string) => [string, string]> = {
  approve: () => ['Approving', 'Approved'], merge: () => ['Merging', 'Merged'], ready: () => ['Marking ready', 'Marked ready'],
  post: label => [label.replace(/^Post/, 'Posting'), label.replace(/^Post now$/, 'Posted').replace(/^Post/, 'Posted')],
  fix: () => ['Requesting fixes', 'Fix requested'], 're-review': () => ['Starting re-review', 'Re-review started'], 'fix-ci': () => ['Asking to fix CI', 'Fixing CI'],
  push: () => ['Asking to push', 'Asked to push'], close: () => ['Asking to close', 'Asked to close'], retry: () => ['Retrying', 'Retried'],
  'stop-telling': () => ['Turning this off', 'You will only be told when it needs you'], send: () => ['Sending your words', 'Sent your words'], 'move-up': () => ['Turning it on', 'Turned on'], keep: label => [`${label}…`, label], dismiss: () => ['Dismissing', 'Dismissed'],
};

export const heldWords = (action: CardAction): HoldWords => {
  const [pending, done] = HELD[action.id]?.(action.label) ?? [`${action.label}…`, action.label];
  return { pending, done, icon: action.id === 'dismiss' ? EyeOff : action.icon ?? Check, tone: action.id === 'dismiss' || action.id === 'keep' ? 'muted' : 'success' };
};

export const DISMISS_WORDS: HoldWords = { pending: 'Dismissing', done: 'Dismissed', icon: EyeOff, tone: 'muted' };
export const READ_WORDS: HoldWords = { pending: 'Marking read', done: 'Read', icon: Check, tone: 'muted' };

/** An answer sent to an agent, as its held row says it. */
export const sentWords = (label: string): HoldWords => ({ pending: `Sending: ${label}`, done: `Sent: ${label}`, icon: Send });

const decisionWords = (decision: string, label: string): HoldWords => decision === 'ALLOW' ? { pending: 'Approving', done: 'Approved', icon: Check }
  : decision === 'DENY' ? { pending: 'Denying', done: 'Denied', icon: X, tone: 'muted' } : { pending: `${label}…`, done: label, icon: Check };

/**
 * Runs a card's action at once, or through Home's hold when the card is in its Up front window: there it waits five seconds with Undo,
 * and only then does what it says.
 */
export function useCardAct(): (words: HoldWords, run: () => Promise<void>, subject?: Partial<HoldSubject>) => Promise<void> {
  const scope = useHoldScope();
  return (words, run, subject) => {
    if (scope === null) return run();
    scope.hold(words, run, subject);
    return Promise.resolve();
  };
}

/**
 * A card's footer: up to two secondary actions and Ask on the left; Dismiss and the one recommended primary on the right, the primary
 * last. An action that asks first swaps the row for its question; a failed action says why under the row. In Home's Up front window
 * every action but an open waits in the hold instead, which is its own chance to take it back, an FYI card's Dismiss reads Mark read, and
 * Home's composer asks in place of this Ask.
 */
export function ActionBar({ primary: given, secondary = [], onAsk, asking = false, onClear, extra, more = [] }: {
  primary?: CardAction | null;
  secondary?: CardAction[];
  onAsk?: () => void;
  asking?: boolean;
  onClear?: () => void;
  /** Buttons that keep their own state, such as Stop work. */
  extra?: ReactNode;
  /** On Home, what else the card can do, behind its ⋯. */
  more?: CardAction[];
}) {
  const { busy, error, run } = useAsyncAction();
  const [confirming, setConfirming] = useState<CardAction | null>(null);
  const scope = useHoldScope();
  const clear = onClear === undefined ? undefined : scope?.clear ?? onClear;
  const markRead = scope?.fyi === true && given == null && clear !== undefined;
  const primary: CardAction | null | undefined = markRead ? { id: 'read', label: 'Mark read', icon: Check, run: async () => clear() } : given;
  const click = (action: CardAction) => {
    if (scope !== null && !OPENS.has(action.id)) scope.hold(action.id === 'read' ? READ_WORDS : heldWords(action), action.run);
    else if (action.confirm === undefined) void run(action.run);
    else setConfirming(action);
  };
  const dismiss = clear === undefined || markRead ? undefined : scope === null ? clear : () => scope.hold(DISMISS_WORDS, async () => clear());
  if (confirming !== null) {
    return <div className="assistant-actions is-confirm" role="group" aria-label={confirming.confirm}>
      <TriangleAlert size={14} className="assistant-actions__warn" aria-hidden="true" />
      <span className="assistant-actions__ask">{confirming.confirm}</span>
      <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} onClick={() => setConfirming(null)}>Cancel</Button>
      <Button size="sm" type="button" className="assistant-button is-primary" disabled={busy} onClick={() => void run(confirming.run).then(() => setConfirming(null))}>
        {confirming.label}
      </Button>
      {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
    </div>;
  }
  // On Home what only opens something ends the row, after the other actions, which follow the main one.
  const opens = (action: CardAction) => scope !== null && action.id.startsWith('open');
  const button = (action: CardAction, main: boolean) => {
    const Icon = action.icon;
    const away = !main && opens(action);
    return <Button variant={main ? 'default' : scope === null ? 'outline' : 'ghost'} size="sm" key={action.id} type="button" className={`assistant-button${main ? ' is-primary' : ''}`} data-action={action.id} disabled={busy || action.blocked !== undefined}
      title={action.blocked} onClick={() => click(action)}>
      {Icon !== undefined && !away && <Icon size={14} aria-hidden="true" />}{action.label}{away && <ArrowUpRight size={14} aria-hidden="true" />}
    </Button>;
  };
  const shown = secondary.filter(action => scope?.small !== 'corner' || !OPENS_WORK.has(action.id)).slice(0, 2);
  const acts = scope === null ? [] : shown.filter(action => !opens(action));
  const others = scope === null ? [] : more.map((action): MoreChoice => {
    const Icon = action.icon;
    return { id: action.id, label: action.label, icon: Icon === undefined ? undefined : <Icon size={14} aria-hidden="true" />, hint: '', run: () => click(action) };
  });
  return <ActionRow error={error}
    start={<>
      {shown.filter(action => !acts.includes(action)).map(action => button(action, false))}
      {scope === null && extra}
      {onAsk !== undefined && scope?.ask === undefined && <button type="button" className="assistant-text-button" aria-expanded={asking} onClick={onAsk}><MessageCircleQuestion size={12} aria-hidden="true" />Ask</button>}
    </>}
    dismiss={dismiss !== undefined && (scope === null
      ? <button type="button" className="assistant-text-button is-dismiss" title="Hide it without acting" onClick={dismiss}><EyeOff size={14} aria-hidden="true" />Dismiss</button>
      : <Button variant="ghost" size="sm" type="button" className="assistant-button" title="Hide it without acting" onClick={dismiss}><EyeOff size={14} aria-hidden="true" />Dismiss</Button>)}
    more={others.length > 0 && <MoreMenu options={others} />}
    end={<>{scope !== null && extra}{primary != null && button(primary, true)}{acts.map(action => button(action, false))}</>} />;
}

/**
 * A Home card's buttons, every answer's one row: the filled action, then its ghosts and ⋯, then what opens the item at the row's end, all
 * one height and off while the card's own action waits or runs; a failure says why on a line of its own.
 */
export function AnswerButtons({ acting, end, error = null, children }: { acting?: Acting; end?: ReactNode; error?: string | null; children: ReactNode }) {
  return <div className="assistant-actions is-sheet">
    <ActingButtons acting={acting}>
      {children}
      <span className="assistant-spacer" />
      {end}
    </ActingButtons>
    {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
  </div>;
}

/**
 * A card's footer: what to look at on the left, Dismiss and the answer on the right; a failure says why on a line of its own. In Home's
 * Up front window the answer leads, Later and Dismiss follow it, and what to look at ends the row.
 */
export function ActionRow({ start, end, dismiss, more, error = null }: { start?: ReactNode; end?: ReactNode; dismiss?: ReactNode; more?: ReactNode; error?: string | null }) {
  const scope = useHoldScope();
  const fail = error !== null && <div className="assistant-card__fail" role="alert">{error}</div>;
  if (scope !== null) return <AnswerButtons acting={scope.acting} end={start} error={error}>{end}{scope.holdButton}{dismiss}{more}</AnswerButtons>;
  return <div className="assistant-actions">
    {start}
    <span className="assistant-spacer" />
    {dismiss}
    {end}
    {fail}
  </div>;
}

/** Opens the work a decision came from, where it can also be answered in words. */
function ViewConversation({ onOpen }: { onOpen: () => void }) {
  const scope = useHoldScope();
  const home = scope !== null;
  if (scope?.small === 'corner') return null;
  return <Button variant={home ? 'ghost' : 'outline'} size="sm" type="button" className="assistant-button" title={home ? 'View the conversation' : undefined} onClick={onOpen}>
    {home ? <>Open task<ArrowUpRight size={14} aria-hidden="true" /></> : 'View conversation'}
  </Button>;
}

/**
 * Sends the answer picked on a question card, or the user's own words when they typed some. On Home, the one answer an agent proposes
 * goes ahead with it.
 */
function SendAnswer({ own, single = false, anyway = false, disabled, onSend }: {
  own: boolean; single?: boolean; anyway?: boolean; disabled: boolean; onSend: () => void;
}) {
  const home = useHoldScope() !== null;
  const ahead = home && single && !own && !anyway;
  return <Button size="sm" type="button" className="assistant-button is-primary" title={home ? `${ahead ? 'Go ahead as it proposes' : 'Send your answer'} (⌘↵)` : undefined}
    disabled={disabled} onClick={onSend}>
    {ahead ? <Check size={14} aria-hidden="true" /> : <Send size={14} aria-hidden="true" />}{ahead ? 'Go ahead' : anyway ? 'Send anyway' : home ? 'Send answer' : own ? 'Send your answer' : 'Send choice'}
  </Button>;
}

/** The user's own words in place of the agent's answers, in the answer's one-line field: typing unpicks them, and Enter sends. */
function OwnAnswer({ value, disabled, placeholder = 'Or type your own answer', onChange, onSend }: {
  value: string; disabled: boolean; placeholder?: string; onChange: (text: string) => void; onSend: () => void;
}) {
  const acting = useHoldScope()?.acting !== undefined;
  return <AnswerField className={`own-answer${value.trim() === '' ? '' : ' is-picked'}`} label="Your own answer" placeholder={placeholder}
    // The backend drops a question's answer over 8 KiB, which would send the question back unanswered.
    maxLength={4000} value={value} disabled={disabled || acting} onChange={onChange} onEnter={() => { if (value.trim() !== '') onSend(); }} />;
}

/** What the held row shows of a sent answer: the agent's answers, with the user's own words as one more when they typed them. */
function answered(options: string[], text: string, recommended: number): Partial<HoldSubject> {
  const chosen = options.indexOf(text);
  return chosen < 0 ? { options: [...options, text], chosen: options.length, recommended } : { options, chosen, recommended };
}

/**
 * A long message under its headline: one line that peeks at it, past the headline when that is the message's own first sentence, and opens
 * to the whole text in a box that scrolls.
 */
export function ContextDrawer({ text, headline, repository, label = 'Context' }: { text: string; headline: string; repository: string; label?: string }) {
  const [open, setOpen] = useState(false);
  const small = useHoldScope()?.small !== undefined;
  const whole = text.trim();
  const lead = firstSentence(whole, Number.MAX_SAFE_INTEGER);
  const shown = headline.trim().replace(/…$/, '');
  const rest = shown !== '' && lead.startsWith(shown) ? whole.slice(whole.indexOf(lead) + lead.length).trim() : '';
  const peek = plainLine(firstSentence(rest === '' ? whole : rest));
  const Chevron = open ? small ? ChevronUp : ChevronDown : small ? ChevronDown : ChevronRight;
  const chevron = <Chevron size={14} className="assistant-drawer__chevron" aria-hidden="true" />;
  return <div className="assistant-drawer">
    <button type="button" className="assistant-drawer__head" aria-expanded={open} title={open ? `Hide the ${label.toLowerCase()}` : peek} onClick={() => setOpen(value => !value)}>
      {!small && chevron}
      <span className="assistant-drawer__label">{label}</span>
      {!open && <span className="assistant-drawer__peek">{peek}</span>}
      {small ? chevron : <span className="assistant-drawer__toggle">{open ? 'Hide' : 'Read'}</span>}
    </button>
    {open && <div className="assistant-drawer__body">{renderMarkdown(whole, repository)}</div>}
  </div>;
}

/**
 * The agent's answers to one question. The recommended one starts picked. A click picks, and the footer's button sends; on Home the
 * answers are numbered, ⌘↵ sends too, and each says what it means under it.
 */
export function Choices({ options, label, value, recommended = 0, disabled, who = 'the agent', onChange }: {
  options: { label: string; title?: string }[]; label: string; value: number;
  /** The agent's or the Assistant's pick, labelled Recommended. */
  recommended?: number;
  disabled: boolean;
  /** Who offers them, as Home names it under a single answer. */
  who?: string;
  onChange: (index: number) => void;
}) {
  const scope = useHoldScope();
  if (options.length === 0) return null;
  // While the card's own action waits or runs, the answer it sends is set.
  if (scope !== null) {
    return <Answers options={options} label={label} value={value} recommended={recommended} disabled={disabled || scope.acting !== undefined} who={who} onPick={onChange} />;
  }
  return <div className="assistant-choices" role="radiogroup" aria-label={label}>
    {options.map((option, index) => {
      const on = index === value;
      return <button key={option.label} type="button" role="radio" aria-checked={on} className={`assistant-choice${on ? ' is-picked' : ''}`} disabled={disabled}
        title={option.title} onClick={() => onChange(index)}>
        {on ? <CircleCheck size={16} className="assistant-choice__icon" aria-hidden="true" /> : <Circle size={16} className="assistant-choice__icon" aria-hidden="true" />}
        <span className="assistant-choice__label">{option.label}</span>
        {index === recommended && <span className="assistant-choice__tag">Recommended</span>}
      </button>;
    })}
  </div>;
}

/**
 * What an action did, on one line, with one link to where it happened; a private change also offers Undo. `extra` buttons go before the
 * link, and `children`, such as a reply box, on a line of their own under the text.
 */
export function ReceiptRow({ receipt, extra, children }: { receipt: Receipt; extra?: ReactNode; children?: ReactNode }) {
  const { busy, error, run } = useAsyncAction();
  const Icon = receipt.icon;
  const { link, undo } = receipt;
  return <div className={`assistant-receipt${receipt.tone === undefined ? '' : ` is-${receipt.tone}`}`} data-card={receipt.noticeId}>
    <Icon className="assistant-receipt__icon" size={14} aria-hidden="true" />
    <span className="assistant-receipt__text" title={`${receipt.lead} · ${receipt.rest}`}><span className="assistant-receipt__lead">{receipt.lead}</span> · {receipt.rest}</span>
    {undo !== undefined && <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} onClick={() => void run(undo)}>
      <Undo2 size={12} aria-hidden="true" />Undo
    </Button>}
    {extra}
    {link !== undefined && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={link.open}>{link.label}{link.external === true && <ArrowUpRight size={12} aria-hidden="true" />}</Button>}
    {error !== null && <span className="assistant-error" role="alert">{error}</span>}
    {children}
  </div>;
}

/**
 * A card the user acted on or cleared shows its receipt instead; a clear waits ten seconds for Undo. Wraps every news card, so each
 * collapses the same way.
 */
export function Settled({ notice, children }: { notice: AppNotice; children: ReactNode }) {
  useSettled();
  const receipt = receiptOf(notice.id);
  if (receipt !== undefined) return <ReceiptRow receipt={receipt} />;
  const cleared = clearingTitle(notice.id);
  if (cleared !== undefined) {
    return <div className="assistant-receipt is-muted" data-card={notice.id}>
      <X className="assistant-receipt__icon" size={14} aria-hidden="true" />
      <span className="assistant-receipt__text"><span className="assistant-receipt__lead">Dismissed</span> · {cleared}</span>
      <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => undoClear(notice.id)}><Undo2 size={12} aria-hidden="true" />Undo</Button>
    </div>;
  }
  return <>{children}</>;
}

/** Dismiss with ten seconds to take it back. */
export const clearCard = (notice: AppNotice): void => clearLater(notice.id, heading(notice), id => window.bridge.removeAppNotice(id, true));

/** Keeps the card's receipt and lets its notice go. */
export const settleCard = (receipt: Omit<Receipt, 'at'>): void => settle({ ...receipt, at: Date.now() }, id => window.bridge.removeAppNotice(id));

/** A card's kind as a badge tinted by it; a spinner leads it while the work runs. */
export function StatePill({ text, urgent = false, tone = 'warn', spinning = false }: { text: string; urgent?: boolean; tone?: Tone; spinning?: boolean }) {
  return <span className={`assistant-state${urgent ? ' is-danger' : tone === 'warn' ? '' : ` is-${tone}`}`}>
    {spinning && <span className="assistant-state__spin"><LoaderCircle size={12} aria-hidden="true" /></span>}{text}
  </span>;
}

/** A card waits 15 minutes for its answer; a ring empties over them, beside the minutes left, or m:ss in the last ten; red in the last two. */
const ANSWER_WAIT_MS = 15 * 60_000;

export function DeadlineTimer({ expiresAt }: { expiresAt: string }) {
  const left = Math.max(0, Date.parse(expiresAt) - useNow(true));
  const seconds = Math.ceil(left / 1000);
  const text = left <= 0 ? 'expired' : seconds >= 600 ? `${Math.ceil(seconds / 60)}m left` : `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')} left`;
  const ring = { '--left': `${Math.round(360 * Math.min(1, left / ANSWER_WAIT_MS))}deg` } as CSSProperties;
  return (
    <span className={`assistant-timer${left <= 0 ? ' is-over' : left < 120_000 ? ' is-urgent' : ''}`} role="timer" title="It waits for your answer until then">
      <span className="assistant-timer__ring" style={ring} aria-hidden="true" />{text}
    </span>
  );
}

/** Stop, asked first, since it ends the turn's work. */
export function StopButton({ turnId, stop: plain = false }: {
  turnId: string;
  /** A running card's own Stop, in the danger colour; the confirmation is the same. */
  stop?: boolean;
}) {
  // On Home it is a stuck card's main button, yet ⌘↵ never presses it: it only opens the question below.
  const main = useHoldScope() !== null;
  const [asking, setAsking] = useState(false);
  const [state, setState] = useState<'idle' | 'stopping' | 'stopped'>('idle');
  const [error, setError] = useState<string | null>(null);
  if (state === 'stopped') return <span className="assistant-dim">Stopped</span>;
  const stop = () => {
    setState('stopping');
    setError(null);
    window.bridge.cancelAgentTurn(turnId).then(() => setState('stopped'))
      .catch((cause: unknown) => { setState('idle'); setError(errorMessage(cause)); }).finally(() => setAsking(false));
  };
  return <>
    {plain
      ? <Button variant="outline" size="sm" type="button" className="assistant-button is-stop text-destructive" disabled={state === 'stopping'} title={error ?? 'Stop this task; nothing it changed is merged'}
        onClick={() => setAsking(true)}><Square size={12} aria-hidden="true" />Stop</Button>
      : <Button variant={main ? 'default' : 'outline'} size="sm" type="button" className="assistant-button" disabled={state === 'stopping'} title={error ?? undefined} onClick={() => setAsking(true)}>Stop work…</Button>}
    {asking && (
      <ConfirmDialog title="Stop this work?" confirmLabel="Stop work" destructive busy={state === 'stopping'} onConfirm={stop} onCancel={() => setAsking(false)}>
        The current turn in this task stops. Its saved changes stay, and other work continues.
      </ConfirmDialog>
    )}
  </>;
}

/** Words to the task itself, from a card's button or reply box: one key per send, so a send repeated after its answer was lost arrives once. */
export async function sendToTask(taskId: string, text: string, key: string, asked?: string): Promise<{ queued: boolean }> {
  const sent = await window.bridge.sendWordsToTask(taskId, text, key, asked);
  if (sent.moved != null) throw new Stopped(`${sent.moved}. Nothing was sent.`);
  return sent;
}

/**
 * Sends the answer to a turn's question on the read the user saw. When its pull request moved since, the first send says what changed, and
 * the next one goes anyway, until the question is read again. `told` is whether the card still says what changed: without it, an answer is
 * checked again.
 */
function useTaskAnswer(notice: AppNotice, told: boolean): { anyway: boolean; send: (text: string, key: string) => Promise<void> } {
  const read = notice.check?.read;
  const [seen, setSeen] = useKept<string | null>(notice.id, 'moved', null);
  const anyway = told && read !== undefined && seen === read;
  return { anyway, send: async (text, key) => {
    try { await sendToTask(notice.taskId, text, key, anyway ? undefined : read); }
    catch (cause) {
      if (cause instanceof Stopped && read !== undefined) setSeen(read);
      throw cause;
    }
  } };
}

/** A reply box that goes to the task: Enter sends, Escape puts it away. */
export function ReplyBox({ onSend, onCancel }: { onSend: (text: string, key: string) => Promise<void>; onCancel: () => void }) {
  const [text, setText] = useState('');
  const [key, setKey] = useState(() => crypto.randomUUID());
  const { busy, error, run } = useAsyncAction();
  const input = useRef<HTMLTextAreaElement>(null);
  // Once, as it opens: a card drawn again, such as on every keystroke in the Assistant's composer, must not take the focus back.
  useEffect(() => { input.current?.focus(); }, []);
  const send = () => {
    const words = text.trim();
    if (words === '' || busy) return;
    void run(async () => {
      await onSend(words, key);
      setText('');
      setKey(crypto.randomUUID());
    });
  };
  return <ThinComposer className="assistant-reply-to" field={<textarea ref={input} className="agt-compose__input" aria-label="Continue this work" placeholder="Describe the next change" rows={1}
    maxLength={16 * 1024} value={text} disabled={busy} onChange={event => setText(event.target.value)}
    onKeyDown={event => {
      if (event.key === 'Escape') {
        event.preventDefault();
        onCancel();
      }
      else if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
        event.preventDefault();
        send();
      }
    }} />}
    notice={error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}>
    <Button size="sm" type="button" className="assistant-button is-primary" disabled={text.trim() === '' || busy} onClick={send}><Send size={14} aria-hidden="true" />Send</Button>
    <Button variant="ghost" size="sm" type="button" className="assistant-button" onClick={onCancel}>Cancel</Button>
  </ThinComposer>;
}

/** The words an offer sends: the step the result left to the user, named so the task's own tool may do it at once. */
export const OFFERED: Record<'PUSH' | 'CLOSE', { label: string; words: string; icon: LucideIcon }> = {
  PUSH: { label: 'Let Shifting push it', words: "Push this task's committed branch with push_task_branch.", icon: Upload },
  CLOSE: { label: 'Let Shifting close it', words: "Close this task's pull request with close_task_pull_request.", icon: XCircle },
};

/** The commits a task made on its branch, read from its checkout once, for an offer that pushes them. */
export function useTaskCommits(notice: AppNotice, wanted: boolean): number | null {
  const [commits, setCommits] = useState<number | null>(null);
  useEffect(() => {
    if (!wanted) return;
    let live = true;
    window.bridge.listAgentTaskChanges(notice.workspaceId, [notice.taskId])
      .then(changes => { if (live) setCommits(changes[notice.taskId]?.commits ?? null); }, () => {});
    return () => { live = false; };
  }, [notice.workspaceId, notice.taskId, wanted]);
  return commits;
}


/** What an approval runs, the agent's own words for why, and what it needs; a line with nothing is left out. */
export type ApprovalLines = { runs: string | null; why: string | null; needs: { icon: LucideIcon; text: string }[] };

const OUTSIDE = 'Outside the sandbox';

export function approvalLines(approval: Pick<AgentPendingApprovalDto, 'approvalKind' | 'detail' | 'sandboxed'>): ApprovalLines {
  const needs: { icon: LucideIcon; text: string }[] = [];
  if (!approval.sandboxed && approval.approvalKind === 'COMMAND') needs.push({ icon: ShieldOff, text: OUTSIDE });
  // Claude's request is its tool's input, after a sentence when it would leave the sandbox.
  const outside = "Runs outside Claude's filesystem sandbox with host file access.\n";
  const json = approval.detail.startsWith(outside) ? approval.detail.slice(outside.length) : approval.detail;
  try {
    const input: unknown = JSON.parse(json);
    if (typeof input === 'object' && input !== null && !Array.isArray(input)) {
      const fields = input as Record<string, unknown>;
      const said = (name: string) => typeof fields[name] === 'string' && fields[name] !== '' ? fields[name] as string : null;
      if (approval.detail.startsWith(outside) && needs.length === 0) needs.push({ icon: ShieldOff, text: OUTSIDE });
      const path = said('file_path') ?? said('notebook_path');
      if (path !== null) needs.push({ icon: FolderPen, text: `Write to ${path}` });
      return { runs: said('command') ?? said('url'), why: said('description'), needs };
    }
  }
  catch {
    // Not a tool's input: Codex's own lines, the command first, then what it asked for.
  }
  // Shifting's own tools: the words are what gets sent, so the card shows them whole, whatever a line in them looks like.
  if (approval.approvalKind === 'TOOL') return { runs: null, why: null, needs };
  const lines = approval.detail.split('\n');
  const tagged = (tag: string) => lines.find(line => line.startsWith(tag))?.slice(tag.length).trim() || null;
  const network = tagged('Network approval:');
  if (network !== null) needs.push({ icon: Globe, text: 'Network access' });
  const permissions = tagged('Additional permissions:');
  if (permissions !== null) needs.push({ icon: ShieldOff, text: permissions });
  const root = tagged('Requested write root:');
  if (root !== null) needs.push({ icon: FolderPen, text: `Write to ${root}` });
  const command = approval.approvalKind === 'COMMAND' ? lines[0]?.trim() || null : null;
  const reason = tagged('Reason:') ?? (approval.approvalKind !== 'COMMAND' && lines[0] !== undefined && !lines[0].includes(':') ? lines[0].trim() || null : null);
  return { runs: command, why: reason, needs };
}

/** The approval's verdict: who asks to do what, and where. */
function approvalVerdict(agent: string, approval: AgentPendingApprovalDto, lines: ApprovalLines, asks = 'asks'): string {
  const what = approvalWants(approval, lines);
  return what === null ? approval.title.endsWith('.') ? approval.title : `${approval.title}.` : `${agent} ${asks} to ${what}.`;
}

/** What an approval would let the agent do, when it is one of the kinds a card names. */
function approvalWants(approval: AgentPendingApprovalDto, lines: ApprovalLines): string | null {
  const outside = lines.needs.some(need => need.icon === ShieldOff);
  if (approval.approvalKind === 'COMMAND') return `run a command${outside ? ' outside the sandbox' : ''}`;
  if (approval.approvalKind === 'FILE_CHANGE' || lines.needs.some(need => need.icon === FolderPen)) return 'write outside the project folder';
  return null;
}

/**
 * A decision, answered in place: an approval says what runs, why and what it needs; a question offers the agent's own options, one click
 * each, or its form when one click cannot answer it. Read fresh, never from the notice's text.
 */
export function ApprovalCard({ notice, conversation, onAnswered, onOpen }: {
  notice: AppNotice;
  /** The Assistant conversation that keeps the answer's receipt; Home's Up front window keeps none. */
  conversation: string | null;
  onAnswered: () => void;
  onOpen: () => void;
}) {
  const [approval, setApproval] = useState<AgentPendingApprovalDto | null | undefined>(undefined);
  const [error, setError] = useState<string | null>(null);
  const [answering, setAnswering] = useState(false);
  const [choice, setChoice] = useKept<number | null>(notice.id, 'choice', null);
  const [typed, setTyped] = useKept(notice.id, 'typed', '');
  const { taskId, turnId, reviewId } = notice;
  const approvalId = notice.id.slice(APPROVAL_NOTICE.length);
  const expiresAt = notice.expiresAt ?? approval?.expiresAt;
  const left = useTimeLeft(expiresAt);
  const suggestion = useAssistantSuggestion(approval == null ? null : approvalId);
  const scope = useHoldScope();
  const small = scope?.small !== undefined;
  const who = useAgentName(notice);
  const act = useCardAct();

  useEffect(() => {
    let live = true;
    if (turnId === null) {
      setApproval(null);
      return;
    }
    const read = reviewId === null ? window.bridge.readAgentPendingApprovals(taskId, turnId) : window.bridge.readAgentReviewApprovals(reviewId, taskId, turnId);
    void read.then(pending => { if (live) setApproval(pending.find(item => item.approvalId === approvalId) ?? null); })
      .catch(() => { if (live) { setError('Unable to check this request'); setApproval(null); } });
    return () => { live = false; };
  }, [approvalId, reviewId, taskId, turnId]);

  // A stale notice must never offer permission again after a rule or another surface answered it.
  if (approval === null) return <div className="assistant-receipt" data-card={notice.id}>
    <ShieldCheck className="assistant-receipt__icon" size={14} aria-hidden="true" />
    <span className="assistant-receipt__text">{error ?? 'Request no longer pending'} · {heading(notice)}</span>
    <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onOpen}>Open task</Button>
  </div>;
  const resolve = (id: string, decision: Parameters<ApprovalDecider>[1], answers?: Parameters<ApprovalDecider>[2]): Promise<void> => {
    const resolved = reviewId === null
      ? window.bridge.resolveAgentApproval(id, decision, answers)
      : window.bridge.resolveAgentReviewApproval(reviewId, id, decision, answers);
    // The answer stands whether or not its receipt is kept, so a lost receipt never brings the card back.
    return resolved.then(() => conversation === null ? undefined : window.bridge.recordAssistantAnswer(conversation, id).catch((): void => undefined)).then(onAnswered);
  };
  const decide: ApprovalDecider = (id, decision, answers) => {
    setError(null);
    setAnswering(true);
    void resolve(id, decision, answers).catch((cause: unknown) => setError(errorMessage(cause))).finally(() => setAnswering(false));
  };
  // Through Home's hold when the card is in its Up front window; a failure there shows on the held row.
  const answer = (words: HoldWords, id: string, decision: Parameters<ApprovalDecider>[1], answers?: Parameters<ApprovalDecider>[2], subject?: Partial<HoldSubject>) => {
    if (scope === null) decide(id, decision, answers);
    else void act(words, () => resolve(id, decision, answers), { ...subject, resolutionId: `resolved:${id}` });
  };
  const agent = laneLabel(notice.laneId);
  const source = decisionSource(notice);
  const questions = approval === undefined ? [] : approvalQuestions(approval);
  const decisions = approval === undefined ? [] : approvalDecisions({ actionable: approval.actionable, outcome: null, decisions: approval.availableDecisions });
  const urgent = left?.urgent === true;
  if (approval !== undefined && questions.length > 0) {
    const single = questions.length === 1 && !questions[0].multiSelect ? questions[0] : null;
    const allow = decisions.find(choice => choice.decision === 'ALLOW')?.decision;
    // The Assistant's pick fills the choice until the user makes one.
    const suggested = single === null || suggestion?.pick !== 'ANSWER' ? -1 : single.options.findIndex(option => option.label === suggestion.answers[single.question]);
    const chosen = choice ?? Math.max(suggested, 0);
    const at = single === null ? -1 : Math.min(chosen, single.options.length - 1);
    const own = typed.trim();
    const reply = own !== '' ? own : single?.options[at]?.label;
    const send = (label: string) => {
      if (single === null || allow === undefined) return;
      answer(sentWords(label), approval.approvalId, allow, { [single.question]: label }, answered(single.options.map(option => option.label), label, Math.max(suggested, 0)));
    };
    const verdict = single === null ? `${agent} has ${plural(questions.length, 'question')} before it goes on.` : single.question;
    const kind = notice.reviewId === null ? TASK : REVIEW;
    return (
      <CardRow strip="decide" id={notice.id} urgent={urgent} verdict={verdict} source={source} agent={notice.laneId}
        request={{ mark: kind.icon, kind: kind.label, title: notice.title, open: { label: notice.reviewId === null ? 'Open task' : 'Open review', run: onOpen },
          facts: <TaskFacts notice={notice} who={who} when={`asked ${ago(notice.occurredAt)}`} />, ask: { icon: CircleQuestionMark, tone: 'needs', text: verdict },
          event: { icon: CircleQuestionMark, actor: who, action: small ? 'needs your decision' : single === null ? `asked ${plural(questions.length, 'question')}` : 'asked a question', at: notice.occurredAt } }}
        subject={<NoticeSubject notice={notice} />} state={<StatePill text="Question" />} expiresAt={expiresAt}
        actions={<ActionRow start={<ViewConversation onOpen={onOpen} />}
          end={single !== null && allow !== undefined && reply !== undefined && <SendAnswer own={own !== ''} single={single.options.length === 1} disabled={answering}
            onSend={() => send(reply)} />} />}>
        {single !== null && allow !== undefined
          ? <Choices options={single.options.map(option => ({ label: option.label, title: option.description || undefined }))} label={single.question}
            value={own === '' ? at : -1} recommended={Math.max(suggested, 0)} disabled={answering} who={small ? who : undefined} onChange={index => { setTyped(''); setChoice(index); }} />
          : <div className="assistant-question-form"><PendingApprovalCard approval={approval} onDecide={decide} /></div>}
        {single !== null && suggested >= 0 && suggestion !== null && <EvidenceLine icon={Sparkle}>
          <RuleSource history={decideHistory(`Picked “${single.options[suggested].label}”; one click agrees`, suggestion.because)} />{suggestion.because}
        </EvidenceLine>}
        {/* The field sits right over the buttons, as every answer's does. */}
        {single !== null && allow !== undefined && <OwnAnswer value={typed} disabled={answering} placeholder={small ? `Or tell ${who} what to do instead` : undefined} onChange={setTyped} onSend={() => send(own)} />}
        {error !== null && <p className="assistant-card__fail" role="alert">{error}</p>}
      </CardRow>
    );
  }
  const lines = approval === undefined ? null : approvalLines(approval);
  const outside = approval !== undefined && !approval.sandboxed;
  // The command and what it needs as chips, the reason in the card's tooltip; its decisions in the footer, Allow last as the primary.
  const why = lines?.why ?? null;
  const allows = decisions.filter(choice => choice.decision === 'ALLOW');
  const others = decisions.filter(choice => choice.decision !== 'ALLOW');
  // Home's main button comes first and Deny last; elsewhere Allow ends the row.
  const ordered = scope === null ? [...others, ...allows]
    : [...allows, ...others.filter(choice => choice.decision !== 'DENY'), ...others.filter(choice => choice.decision === 'DENY')];
  // Codex's own lines that name nothing a card reads are shown as they are.
  const raw = approval !== undefined && lines !== null && lines.runs === null && why === null && lines.needs.length === 0 && approval.detail !== ''
    && <pre className="assistant-command is-block">{approval.detail}</pre>;
  const wants = approval === undefined || lines === null ? null : approvalWants(approval, lines);
  // A small card's question already says that it leaves the sandbox.
  const needed = (lines?.needs ?? []).filter(need => !small || wants === null || need.text !== OUTSIDE);
  const request: AgentRequest = { mark: (notice.reviewId === null ? TASK : REVIEW).icon, kind: (notice.reviewId === null ? TASK : REVIEW).label, title: notice.title,
    open: { label: notice.reviewId === null ? 'Open task' : 'Open review', run: onOpen },
    facts: <TaskFacts notice={notice} who={who} when={`asked ${ago(notice.occurredAt)}`} />,
    ask: { icon: ShieldAlert, tone: 'needs', text: approval === undefined || lines === null ? heading(notice) : small && wants !== null ? `Let ${who} ${wants}?` : approvalVerdict(who, approval, lines, 'wants') },
    // Only what no rule allows comes to the user.
    needs: approval === undefined ? undefined : small ? why ?? undefined : 'No allow rule covers it.',
    event: { icon: ShieldAlert, actor: who, action: small ? 'needs your approval' : wants === null ? 'asked for your approval' : `asked to ${wants}`, at: notice.occurredAt, body: lines === null ? undefined : <>
      {(lines.runs !== null || why !== null && !small || needed.length > 0) && <div className="home-approval__what">
        {lines.runs !== null && <code title="The exact command it asks to run">{lines.runs}</code>}
        {why !== null && !small && <p className="home-approval__why">“{why}”</p>}
        {needed.map(need => <span key={need.text} className="home-approval__need"><need.icon size={16} aria-hidden="true" />{need.text}</span>)}
      </div>}
      {raw}
    </> } };
  return (
    <CardRow strip="decide" id={notice.id} urgent={urgent} tip={outside ? approval?.title : why ?? undefined} request={request}
      verdict={approval === undefined || lines === null ? heading(notice) : approvalVerdict(agent, approval, lines)} source={source} agent={notice.laneId} subject={<NoticeSubject notice={notice} />}
      state={<StatePill text={outside ? 'Outside sandbox' : 'Approval'} />} expiresAt={expiresAt}
      evidence={lines !== null && (lines.runs !== null || lines.needs.length > 0) ? <>
        {lines.runs !== null && <Chip mono icon={<Terminal size={12} aria-hidden="true" />} title={why === null ? 'The exact command it asks to run' : `“${why}”`}>{lines.runs}</Chip>}
        {lines.needs.map(need => <Chip key={need.text} icon={<need.icon size={12} aria-hidden="true" />} title={need.text}>{need.text}</Chip>)}
      </> : undefined}
      actions={approval !== undefined && decisions.length > 0
        ? <ActionRow start={!small && <ViewConversation onOpen={onOpen} />}
          end={ordered.map(choice => <Button variant={choice.decision === 'ALLOW' ? 'default' : scope === null ? 'outline' : 'ghost'} size="sm" key={choice.offered} type="button" className={`assistant-button${choice.decision === 'ALLOW' ? ' is-primary' : ''}`} disabled={answering}
            aria-label={`${choice.label}: ${approval.title}`} onClick={() => answer(decisionWords(choice.decision, choice.label), approval.approvalId, choice.decision)}>
            {choice.decision === 'ALLOW' && <Check size={14} aria-hidden="true" />}{choice.label}
          </Button>)} /> : undefined}>
      {approval === undefined && <div className="assistant-dim">Loading…</div>}
      {scope === null && raw}
      {suggestion?.pick === 'ALLOW' && <EvidenceLine icon={Sparkle}>
        <RuleSource history={decideHistory('Would allow it once', suggestion.because)} />{suggestion.because}
      </EvidenceLine>}
      {approval !== undefined && !approval.actionable && <div className="assistant-dim">Waiting on the provider</div>}
      {error !== null && <p className="assistant-card__fail" role="alert">{error}</p>}
    </CardRow>
  );
}

type NoticeCardProps = { notice: AppNotice; digest?: ResultDigest; onOpen: () => void; onClear: () => void };

/** A decision waiting on the user that is not an approval: a rule ready to move up, or a notice that needs the task's page. */
export function NoticeCard(props: NoticeCardProps) {
  if (props.notice.id.startsWith(RULE_NOTICE)) return <RuleCard {...props} />;
  if (props.notice.id.startsWith(DECIDE_NOTICE)) return <DecideCard {...props} />;
  if (props.notice.id.startsWith(REPLIES_NOTICE)) return <RepliesCard {...props} />;
  if (props.notice.kind === 'REMINDER') return <ReminderCard {...props} />;
  return <Settled notice={props.notice}><TaskNoticeCard {...props} /></Settled>;
}

/** Replies Auto-Review fix holds before they post: each under the comment it answers, then post them now or keep them back. */
function RepliesCard({ notice, onOpen, onClear }: NoticeCardProps) {
  const scope = useHoldScope();
  const home = scope !== null;
  const quote = scope?.ask?.quote;
  const who = useAgentName(notice);
  const [replies, setReplies] = useState<HeldReviewReplyDto[] | null>(null);
  const left = useTimeLeft(notice.expiresAt);
  const { taskId, workspaceId } = notice;
  useEffect(() => {
    let live = true;
    void window.bridge.readHeldReviewReplies(taskId, workspaceId).then(held => { if (live) setReplies(held); })
      .catch(() => { if (live) setReplies([]); });
    return () => { live = false; };
  }, [taskId, workspaceId, notice.id]);
  // Posted, kept back or answered elsewhere: a stale card must not offer the post again.
  if (replies !== null && replies.length === 0) return <div className="assistant-receipt" data-card={notice.id}>
    <MessageSquareReply className="assistant-receipt__icon" size={14} aria-hidden="true" />
    <span className="assistant-receipt__text">Replies no longer held · {heading(notice)}</span>
    <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onOpen}>Open work</Button>
  </div>;
  const answer = (act: (taskId: string, workspaceId: string) => Promise<unknown>) => async () => { await act(taskId, workspaceId); onClear(); };
  const postAt = replies?.[0]?.postAt;
  const posting = postAt !== undefined && notice.expiresAt === undefined ? postAt : undefined;
  const list = replies === null ? <div className="assistant-dim">Loading…</div> : <ul className="assistant-replies">
    {replies.map(reply => <li key={reply.commentId}>
      {reply.comment !== null && <a className="assistant-replies__comment" href={reply.url ?? undefined} target="_blank" rel="noreferrer"
        title={reply.comment}>{reply.author !== null && `${reply.author}: `}{reply.comment}</a>}
      <div className="assistant-replies__reply">
        {reply.fixed
          ? <CircleCheck size={14} aria-label="Fixed; the thread is resolved after the reply" />
          : <MessageCircle size={14} aria-label="Not changed; the thread stays open" />}
        <span>{reply.reply}</span>
        {quote !== undefined && <AskLine label="Ask about this reply" onAsk={() => quote(`Reply${reply.author === null ? '' : ` to ${reply.author}`}: ${reply.reply}`)} />}
      </div>
    </li>)}
  </ul>;
  const request: AgentRequest = { mark: MessageSquareReply, kind: noticeLabel(notice), title: notice.pullRequestTitle ?? notice.title, open: { label: 'Open task', run: onOpen },
    facts: <TaskFacts notice={notice} who={who} when={`held ${ago(notice.occurredAt)}`} />, ask: { icon: MessageSquareReply, tone: 'needs', text: notice.message },
    needs: posting === undefined ? undefined : `They post at ${clock(posting)} unless you keep them back.`,
    event: { icon: MessageSquareReply, actor: who, action: replies === null ? 'drafted replies' : `drafted ${plural(replies.length, 'reply', 'replies')}`,
      at: notice.occurredAt, body: list } };
  return (
    <CardRow strip="decide" id={notice.id} urgent={left?.urgent === true} verdict={notice.message} request={request}
      source={decisionSource(notice)} agent={notice.laneId} subject={<NoticeSubject notice={notice} />} state={<StatePill text={noticeLabel(notice)} />} expiresAt={notice.expiresAt}
      actions={replies === null ? undefined : <ActionBar primary={{ id: 'post', label: 'Post now', icon: MessageSquareReply, run: answer(window.bridge.postHeldReviewReplies) }}
        secondary={[{ id: 'keep', label: 'Don’t post', run: answer(window.bridge.keepHeldReviewReplies) }, { id: 'open', label: 'Open task', run: async () => onOpen() }]} />}>
      {!home && posting !== undefined && <EvidenceLine icon={Clock}>Posting at {clock(posting)}.</EvidenceLine>}
      {!home && list}
    </CardRow>
  );
}

/**
 * A rule whose record lets it do more: from Watch, let it start preparing work or keep it watching for now; from Suggest, or from Watch for
 * a rule that only acts, activate it in Settings, where the click that authorizes it stays, or not for now.
 */
function RuleCard({ notice, onClear }: NoticeCardProps) {
  const home = useHoldScope() !== null;
  const asks = ruleAsk(notice);
  if (asks === null) return null;
  const { rule, activates, question, stands, record } = asks;
  const answer = (choose: (id: string) => Promise<unknown>) => async () => { await choose(rule); onClear(); };
  const review = async () => { window.location.hash = `${settingsRoute('rules')}?activate=${encodeURIComponent(rule)}`; };
  return (
    <CardRow strip="decide" id={notice.id} verdict={question} source={`Rule: ${notice.title} · ${stands}`}
      request={moveUp(notice, `Rule · ${stands}`, question, <><span className="home-levels__count">{asks.agreed}/{asks.answered}</span> <span className="home-levels__record">{record}</span></>,
        <MoveUp now={asks.now} yes={activates ? 'If you activate it' : 'If you say yes'} then={asks.then} />)}
      state={<StatePill text={noticeLabel(notice)} tone="accent" />}
      actions={<ActionBar primary={activates ? { id: 'activate', label: 'Activate in Settings', icon: CircleArrowUp, run: review }
        : { id: 'move-up', label: 'Let it start', icon: CircleArrowUp, run: answer(id => window.bridge.moveAgentRuleUp(id)) }}
        secondary={[{ id: 'keep', label: stands === 'only watching now' ? 'Keep watching' : 'Keep asking me', run: answer(id => window.bridge.keepAgentRuleObserving(id)) }]} />}>
      {!home && <EvidenceLine icon={Activity}>{record}</EvidenceLine>}
    </CardRow>
  );
}

/** A rule's or Decide for me's card on Home: what would do more and where it stands, the question, then its record over what yes changes. */
const moveUp = (notice: AppNotice, where: string, question: string, record: ReactNode, change: ReactNode): AgentRequest => ({ mark: MOVE_UP.icon, kind: MOVE_UP.label,
  title: notice.title, facts: <span>{where}</span>, ask: { icon: MOVE_UP.icon, tone: 'needs', text: question },
  event: { icon: Activity, action: record, at: notice.occurredAt, body: change } });

const DECIDE_LEVELS: readonly AssistantDecisionLevel[] = ['WATCH', 'SUGGEST', 'ACT'];
const DECIDE_DOES: Record<AssistantDecisionLevel, string> = {
  WATCH: 'It only notes what it would pick. You decide.', SUGGEST: 'It shows its pick on the card. You decide.', ACT: 'It decides these for you.',
};

/** A kind of decision whose record lets the Assistant do more for the user: let it, or keep it where it is for now. */
function DecideCard({ notice, onClear }: NoticeCardProps) {
  const home = useHoldScope() !== null;
  // The notice names the kind and the level it would move to: `decide:REVIEW_REPLIES:ACT`.
  const [kind, next] = notice.taskId.slice(DECIDE_NOTICE.length).split(':');
  const to = DECIDE_LEVELS.find(level => level === next);
  const from = to === undefined ? undefined : DECIDE_LEVELS[DECIDE_LEVELS.indexOf(to) - 1];
  if (to === undefined || from === undefined) return null;
  const answer = (level: AssistantDecisionLevel) => async () => { await window.bridge.moveAssistantDecision?.(kind, level); onClear(); };
  // The notice asks, "Agreed with you 5 times in a row. Let it decide these for you?"; the record is the evidence, the question is the card.
  const record = notice.message.replace(/\s*(?:Let it decide these for you|Show its pick on these cards)\?\s*$/, '');
  const question = to === 'ACT' ? `Should the Assistant decide “${notice.title}” for you?` : `Should the Assistant show you its pick for “${notice.title}”?`;
  return (
    <CardRow strip="decide" id={notice.id} verdict={question} source="Decide for me"
      request={moveUp(notice, 'Decide for me', question, record, <MoveUp now={DECIDE_DOES[from]} yes="If you say yes" then={DECIDE_DOES[to]} />)}
      state={<StatePill text={noticeLabel(notice)} tone="accent" />}
      actions={<ActionBar primary={{ id: 'move-up', label: to === 'ACT' ? 'Let it decide' : 'Show its pick', icon: CircleArrowUp, run: answer(to) }}
        secondary={[{ id: 'keep', label: 'Not now', run: answer(from) }]} />}>
      {!home && record !== '' && <EvidenceLine icon={Activity}>{record}</EvidenceLine>}
    </CardRow>
  );
}

/** A reminder whose alarm went off; it waits here until Done or Snooze, and opens its day on the Calendar. */
function ReminderCard({ notice, onOpen, onClear }: NoticeCardProps) {
  const home = useHoldScope() !== null;
  const answer = (act: (id: string) => Promise<unknown>) => async () => { await act(notice.taskId); onClear(); };
  return (
    <CardRow strip="decide" id={notice.id} verdict={notice.title} source={notice.pullRequest ?? 'Calendar'}
      request={{ mark: AlarmClock, kind: 'Reminder', title: notice.title, open: { label: 'Open day', run: onOpen }, facts: <span>{notice.pullRequest ?? 'Calendar'}</span>,
        ask: { icon: AlarmClock, tone: 'needs', text: notice.message }, event: { icon: AlarmClock, action: 'Your reminder rang', at: notice.occurredAt } }}
      state={<StatePill text="Reminder" />}
      actions={<ActionBar primary={{ id: 'done', label: 'Done', icon: Check, run: answer(window.bridge.reminderDone) }}
        secondary={[{ id: 'snooze', label: 'Snooze 10 min', run: answer(window.bridge.snoozeReminder) }, { id: 'open', label: 'Open day', run: async () => onOpen() }]} />}>
      {!home && <EvidenceLine icon={AlarmClock}>{notice.message}</EvidenceLine>}
    </CardRow>
  );
}

/** The step a turn stopped on, while its task's history has one. */
function StoppedOn({ taskId }: { taskId: string }) {
  const { step } = useLive(taskId);
  return step === null ? null : <div className="home-approval__need" title={step.text}><CirclePause size={16} aria-hidden="true" />{step.text}</div>;
}

/**
 * A decision the task's own page answers: a question asked at the end of a turn, which takes the agent's offered answers or a reply here,
 * a turn that looks stuck, a recovery, a paused queue, or CI Autofix waiting on the user. The line is the notice's own, verbatim.
 */
function TaskNoticeCard({ notice, digest, onOpen, onClear }: NoticeCardProps) {
  const answering = useAsyncAction();
  const [answerKey] = useState(() => crypto.randomUUID());
  const left = useTimeLeft(notice.expiresAt);
  const [choice, setChoice] = useKept<number | null>(notice.id, 'choice', null);
  const [typed, setTyped] = useKept(notice.id, 'typed', '');
  // Edited words are another send, so they never take the key of words that went before.
  const [ownKey, setOwnKey] = useState(() => crypto.randomUUID());
  const offer = notice.report?.offer ?? null;
  const commits = useTaskCommits(notice, offer === 'PUSH');
  const stuck = notice.kind === 'STUCK';
  const asked = notice.kind === 'QUESTION' && !notice.id.startsWith(ARTIFACT_NOTICE);
  // A question a turn ended with is kept under the same id as the notice.
  const suggestion = useAssistantSuggestion(asked ? notice.id : null);
  const scope = useHoldScope();
  const act = useCardAct();
  const small = scope?.small !== undefined;
  const who = useAgentName(notice);
  const { task, model } = useAgentTask(asked && scope !== null && !small ? notice.taskId : null, notice.workspaceId);
  const { anyway, send: deliver } = useTaskAnswer(notice, scope === null ? answering.error !== null : scope.failed !== undefined);
  // What the user sent, shown as their decision while it waits with Undo or runs.
  const [sent, setSent] = useKept<Decision['answered'] | null>(notice.id, 'sent', null);
  const open: CardAction = { id: 'open', label: NOTICE_ACTIONS[notice.kind] === 'View task' ? 'Open task' : NOTICE_ACTIONS[notice.kind], icon: stuck ? SquareTerminal
    : notice.kind === 'RECOVERY' ? Search : undefined, run: async () => onOpen() };
  if (asked) {
    // The notice asks the agent's decision itself, or starts its report when it named none: a long one shows its first sentence as the
    // headline. What the task was asked and the agent's answer, or else its whole report, fold under it.
    const verdict = notice.message.length <= LONG_MESSAGE ? notice.message : firstSentence(notice.message, HEADLINE);
    const agentAnswer = digest?.answer ?? null;
    const details = agentAnswer ?? digest?.report ?? notice.message;
    // The agent's own answers, or else the next steps the Assistant suggests for a finish it found the user must see.
    const options = digest !== undefined && digest.options.length > 0 ? digest.options : notice.report?.options ?? [];
    const suggested = suggestion?.pick === 'ANSWER' ? options.findIndex(option => Object.values(suggestion.answers).includes(option)) : -1;
    const picked = Math.min(choice ?? Math.max(suggested, 0), options.length - 1);
    const own = typed.trim();
    const answer = async (text: string, key: string) => {
      await deliver(withAlso(text, scope?.merged?.also), key);
      settleCard({ noticeId: notice.id, icon: MessageSquareReply, lead: `Answered “${firstSentence(text, 60)}”`, rest: notice.title,
        link: { label: 'Open task', open: onOpen } });
    };
    const send = (text: string) => {
      const index = options.indexOf(text);
      const run = () => answer(text, index < 0 ? ownKey : `${answerKey}:${index}`);
      if (scope === null) void answering.run(run);
      else {
        // A single answer is a proposal to go ahead with, not one recommended among others.
        setSent({ answer: text, own: index < 0, recommended: options.length > 1 && index >= 0 && index === Math.max(suggested, 0) });
        void act(sentWords(text), run, answered(options, text, Math.max(suggested, 0)));
      }
    };
    // What it needs from the user, as the Assistant read the turn; the agent's own words, which may hold what the answers act on, such
    // as a draft, close the question's context.
    const assessment = notice.report?.assessment?.trim() ?? '';
    // A report that asks nothing itself: on a small card its one next step is the question, which Go ahead answers.
    const proposed = small && options.length === 1 && !/\?\s*$/.test(verdict) ? `${options[0].replace(/[.!?…\s]+$/, '')}?` : null;
    // What the card already says over its folds.
    const said = proposed !== null && assessment !== '' ? '' : verdict;
    const drawers = <>
      {digest?.asked != null && <ContextDrawer label={small ? 'You asked' : 'Request'} text={digest.asked} headline="" repository={notice.repository} />}
      {details.trim() !== said.trim() && <ContextDrawer label={small ? 'Its answer' : agentAnswer === null ? 'Context' : 'Answer'} text={details} headline={said} repository={notice.repository} />}
    </>;
    // The question heads the card, so the words leave it out.
    const words = details.replace(verdict.replace(/…$/, ''), '').trim();
    const pull = digest?.pull ?? null;
    const inputs = task === null ? [] : taskInputs(task);
    const decision: Decision = { kind: notice.reviewId === null ? TASK : REVIEW, open: onOpen, who, at: notice.occurredAt, repo: pullOf(notice)?.repo ?? notice.repository,
      needs: assessment !== '' ? assessment : proposed === null ? undefined : verdict, last: words === '' ? undefined : renderMarkdown(words, notice.repository),
      answered: sent == null ? undefined : proposed !== null && sent.answer === options[0] ? { ...sent, answer: 'Go ahead' } : sent,
      folds: small && drawers,
      agent: <AgentFact who={who} notice={notice} model={model} effort={task?.defaults.effort ?? null} />,
      // Where the work came from, by its key alone, so the facts keep to one line; what it made is the pull request among them.
      lineage: inputs.length === 0 ? undefined : <WorkLineage variant="inline" inputs={inputs.map(input => ({ ...input, title: undefined }))} />,
      people: pull === null || pull.mine ? [] : [pull.author] };
    return (
      <CardRow strip="decide" id={notice.id} urgent={left?.urgent === true} verdict={proposed ?? verdict} source={scope === null ? decisionSource(notice) : notice.title}
        tip={scope === null ? undefined : taskSource(notice)} agent={notice.laneId} decision={decision}
        subject={<NoticeSubject notice={notice} />} state={<StatePill text="Question" />} expiresAt={notice.expiresAt}
        actions={<ActionRow error={answering.error} start={<ViewConversation onOpen={onOpen} />}
          dismiss={scope === null ? <button type="button" className="assistant-text-button is-dismiss" title="Hide it without acting" onClick={onClear}>
            <EyeOff size={14} aria-hidden="true" />Dismiss</button>
            : <Button variant="ghost" size="sm" type="button" className="assistant-button" title="Hide it without acting"
              onClick={() => { setSent(null); void act(DISMISS_WORDS, async () => onClear()); }}><EyeOff size={14} aria-hidden="true" />Dismiss</Button>}
          end={(own !== '' || picked >= 0) && <SendAnswer own={own !== ''} single={options.length === 1} anyway={anyway} disabled={answering.busy}
            onSend={() => send(own !== '' ? own : options[picked])} />} />}>
        {scope === null && drawers}
        {notice.check?.running === true && <div role="status" title="Its pull request changed after this was asked"><StatePill text="Checking what changed" tone="muted" spinning /></div>}
        <Choices options={proposed === null ? options.map(label => ({ label })) : []} label={verdict} value={own === '' ? picked : -1} recommended={Math.max(suggested, 0)} disabled={answering.busy}
          who={who} onChange={index => { setTyped(''); setChoice(index); }} />
        {suggested >= 0 && suggestion !== null && <EvidenceLine icon={Sparkle}>
          <RuleSource history={decideHistory(`Picked “${options[suggested]}”; one click agrees`, suggestion.because)} />{suggestion.because}
        </EvidenceLine>}
        {offer !== null && <OfferLine notice={notice} offer={offer} commits={commits} />}
        {/* The field sits right over the buttons, as every answer's does. */}
        <OwnAnswer value={typed} disabled={answering.busy} placeholder={scope === null ? undefined : `Or tell ${who} what to do instead`}
          onChange={text => { setTyped(text); setOwnKey(crypto.randomUUID()); }} onSend={() => send(own)} />
      </CardRow>
    );
  }
  const held = notice.kind === 'QUEUE_PAUSED' || notice.kind === 'CI_ATTENTION';
  const verdict = stuck ? 'This turn looks stuck.' : notice.kind === 'QUEUE_PAUSED' ? 'Queued messages are paused.' : notice.kind === 'CI_ATTENTION' ? 'CI Autofix needs you.'
    : firstSentence(notice.message, 200);
  const line = stuck || held ? notice.message : notice.message.slice(verdict.length).trim();
  // Home's header already says what kind it is, so there what happened is the title.
  const told = scope !== null && (stuck || held) && line !== '' ? firstSentence(line, HEADLINE) : null;
  const rest = told === null ? line : line.slice(told.replace(/…$/, '').length).trim();
  const kind = notice.reviewId === null ? TASK : REVIEW;
  const Mark = notice.kind === 'RECOVERY' ? TriangleAlert : notice.kind === 'QUESTION' ? CircleQuestionMark : CirclePause;
  return (
    <CardRow strip="decide" id={notice.id} urgent={left?.urgent === true} verdict={told ?? verdict}
      request={{ mark: kind.icon, kind: kind.label, title: notice.title, open: { label: open.label, run: onOpen },
        facts: <TaskFacts notice={notice} who={who} when={ago(notice.occurredAt)} />,
        ask: { icon: Mark, tone: stuck || notice.kind === 'RECOVERY' ? 'bad' : 'needs', text: told ?? verdict },
        event: { icon: Mark, actor: who, action: noticeLabel(notice).toLowerCase(), at: notice.occurredAt, body: <>
          {stuck && <StoppedOn taskId={notice.taskId} />}
          {rest !== '' && <EvidenceLine icon={Activity}>{rest}</EvidenceLine>}
        </> } }}
      source={decisionSource(notice)} agent={notice.laneId} subject={<NoticeSubject notice={notice} />}
      state={<StatePill text={noticeLabel(notice)} urgent={stuck || notice.kind === 'RECOVERY'} />} expiresAt={notice.expiresAt}
      actions={<ActionBar primary={held || stuck && scope !== null ? null : open} secondary={held || stuck && scope !== null ? [open] : []} onClear={onClear}
        extra={stuck && notice.turnId !== null ? <StopButton turnId={notice.turnId} /> : undefined} />}>
      {scope === null && rest !== '' && <EvidenceLine icon={Activity}>{rest}</EvidenceLine>}
    </CardRow>
  );
}

/**
 * A message past this many characters no longer fits the card's two lines: its first sentence heads it, up to about three lines on Home's
 * card, and the whole message folds into Context.
 */
const LONG_MESSAGE = 180;
const HEADLINE = 280;

/** The answers or next steps a card offers, one click each and all the same width; the first is the recommendation and looks like it. */
export function Options({ options, label, busy, onPick }: { options: string[]; label: string; busy: boolean; onPick: (option: string, index: number) => void }) {
  if (options.length === 0) return null;
  return <div className="assistant-options" role="group" aria-label={label}>
    {options.map((option, index) => <button key={option} type="button" className={`assistant-option${index === 0 ? ' is-recommended' : ''}`}
      title={index === 0 ? 'Recommended' : undefined} disabled={busy} onClick={() => onPick(option, index)}>{option}</button>)}
  </div>;
}

/** An offer that applies to the task, kept apart from the answer: one click sends the task the words for its own tool. */
export function OfferLine({ notice, offer, commits }: { notice: AppNotice; offer: 'PUSH' | 'CLOSE'; commits: number | null }) {
  const { busy, error, run } = useAsyncAction();
  const [key] = useState(() => crypto.randomUUID());
  const { anyway, send } = useTaskAnswer(notice, error !== null);
  const { label, words, icon: Icon } = OFFERED[offer];
  const branch = notice.branch ?? 'its branch';
  const text = offer === 'CLOSE' ? 'Its pull request is still open.' : commits !== null && commits > 0 ? `${plural(commits, 'commit')} on ${branch} ${commits === 1 ? 'is' : 'are'} not pushed.`
    : `${branch} is not pushed.`;
  return <div className="assistant-offer">
    <GitCommitHorizontal size={14} aria-hidden="true" />
    <span>{text}</span>
    <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} onClick={() => void run(async () => {
      await send(words, key);
      settleCard({ noticeId: notice.id, icon: Icon, lead: offer === 'PUSH' ? `Asked to push ${branch}` : 'Asked to close the pull request', rest: notice.title,
        link: { label: 'Open task', open: () => void window.bridge.openAppNotice(notice.id) } });
    })}><Icon size={14} aria-hidden="true" />{anyway ? 'Send anyway' : label}</Button>
    {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
  </div>;
}

/** brief: the notes the Assistant wrote when it started the task, which the task read before the user's words. */
type Live = { step: TaskStep | null; steps: TaskStep[]; turnId: string | null; plan: PlanStep[] | null; output: string[] | null; brief: string | null };

/** How many of a task's newest steps its line under Home's composer opens to. */
const SHOWN_STEPS = 5;

/** The newest command of the current turn and the last lines it printed. */
function latestOutput(turns: TranscriptTurn[]): string[] | null {
  const command = turns.at(-1)?.blocks.flatMap(block => block.kind === 'activity' ? block.members : []).findLast(member => member.kind === 'command');
  if (command?.kind !== 'command') return null;
  const lines = (command.output ?? '').split('\n').map(line => line.trimEnd()).filter(line => line !== '').slice(-2);
  return [`$ ${shellCommand(command.command)}`, ...lines];
}

/** The task's newest step and its few before it, its current turn, its plan and its latest output, from its latest history page. */
export function useLive(taskId: string): Live {
  const [live, setLive] = useState<Live>({ step: null, steps: [], turnId: null, plan: null, output: null, brief: null });
  useEffect(() => pollVisible(async () => {
    try {
      const events: AgentEventEnvelope[] = (await window.bridge.readAgentHistory(taskId)).events;
      // ponytail: latestStep projects the same events again; fold the two into one projection if many tasks run at once.
      const turns = projectTranscript(events);
      setLive({ step: latestStep(events), steps: newestSteps(turns, events, SHOWN_STEPS), turnId: events.findLast(event => event.turnId !== null)?.turnId ?? null,
        plan: currentPlan(turns)?.steps ?? null, output: latestOutput(turns), brief: turns[0]?.users[0]?.brief ?? null });
    }
    catch { /* The last step stays through a failed read. */ }
  }, STEP_POLL_MS), [taskId]);
  return live;
}
