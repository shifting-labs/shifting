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
import { moveTab } from '../tabNavigation';
import { Button, TimelineItem, TimelineQuote } from '@shifting/ui/slate';
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import {
  AlarmClock, ArrowRight, ArrowUpRight, AtSign, Bot, Check, ChevronDown, ChevronLeft, ChevronRight, ChevronUp, CircleArrowRight, CircleCheck, CircleDot, CircleMinus,
  CirclePause, CircleX, Clock, Eye, EyeOff, FileDiff, FileSearch, FileText, GitMerge, GitPullRequest, GitPullRequestDraft, Info, Link, ListChecks, ListTodo, LoaderCircle,
  MessageCircleQuestion, MessageSquareReply, MessagesSquare, PackageCheck, RotateCcw, Scale, Send, ShieldAlert, Sparkle, SquareKanban, Sun, TriangleAlert, Undo2, Wrench,
  type LucideIcon,
} from 'lucide-react';
import { useRunningTasks } from '../agents/RunningTasks';
import type { RunningTask } from '../agents/runningTaskModel';
import { AnswerButtons, ApprovalCard, DeadlineTimer, HoldStatus, NoticeCard, StatePill, useAnswer } from '../assistant/Cards';
import { ResultCard, type CardHost } from '../assistant/ResultCards';
import { decisionOrder, waitingCards, type WaitingCard } from '../assistant/model';
import { headMoved } from '../assistant/results';
import { IconButton } from '../cards/Card';
import { RuleHistoryPanel, RuleSource, type RuleHistory } from '../cards/RuleSource';
import { AssistantRows } from '../assistant/AssistantRows';
import { useDigests } from '../assistant/useDigests';
import { GrowthPage } from '../assistant/Growth';
import { APPROVAL_NOTICE, noticeLabel, type AppNotice } from '../notices/contracts';
import type {
  AgendaCalendarDto, AgendaItemDto, AgendaTargetDto, AssistantFinishedDto, EventReadDto, HoldUntil, HomeDecisionDto, MedalKind, PullDecisionDto, RecapDto, SlackCardDto,
  WaitingDto,
} from '../types';
import { pollVisible } from '../ide/pollVisible';
import { useAsyncAction } from '../useAsyncAction';
import { useNow } from '../useNow';
import { isOwnWork, type WorkItem } from './work';
import type { AttentionItem } from './attention';
import { useAsk, useCardAsk } from './askInCard';
import { plainLine, renderMarkdown } from '../agents/markdown';
import { answeredIn, requireThreadSeen, saysSomething, threadOfComment, threadOfWords, threadSeen, threadStart, useStoredActivity, type StoredThread } from './storedThreads';
import { AI_DRAFT, YOU, dropWords, keepWords, useCommentWords } from './commentWords';
import { ReplyBox, caretAtEnd } from './ReplyBox';
import { DeskSlot, ResolveThread, ThreadDesk, type DeskHow } from './ThreadDesk';
import { cardAgents } from './cardAgents';
import { agendaEvent, linkedPulls, noticeEvent, pullTarget, workKey, type Trigger } from './decisionWork';
import { DecisionTimeline, TimelineList, isReview, useSaveEvents, receiptEvent, type PinnedRequest } from './DecisionTimeline';
import { ActivitySection, AiSummary, AnswerField, CardHead, DecisionHead, FailedChecks, FailTile, WaitingItem, eventTime, withPeople, type CardKind, type DecisionAsk } from './HomeCard';
import { CodeComment, DraftFacts, SinceReview, TicketFolds, changesAsked } from './KindFacts';
import { BACK_MS, HOLD_MS, HoldContext, LINGER_MS, holdState, shownHolds, undoSeconds, useHolds, useKept, type Acting, type Held, type HoldScope, type HoldSubject, type HoldWords,
  type Holding, type PartHold } from './hold';
import MyWorkCard from './MyWorkCard';
import WeekCard from './WeekCard';
import DayLine from './DayLine';
import UpdatesCard from './Updates';
import { fixStep, preparedStep } from './ownSteps';
import { requestAsk } from './requestAsk';
import { CoversLine, OpenQuestion } from './PullCovers';
import { usePullDecisions } from './usePullDecisions';
import { PickNote, REASONS, pickHistory } from './PickParts';
import PicksSheet from './PicksSheet';
import { StartItemDialog } from '../agents/StartItemDialog';
import { DayRecap } from './Recaps';
import { ItemFacts, PullFacts, RefChips, StoredMergeFacts, noticeRefs, openRef, pickRefs, repoKey, type RefItem } from './RefChips';
import { Fold } from './Folds';
import { PullFolds } from './PullFolds';
import { EventBody, PullParts, RequestLine, RequestThreads, type ThreadDesks } from './PullActivity';
import type { PullEvent } from './pullTimeline';
import { ItemKey, ItemLine, ItemState } from './ItemKey';
import { dayText, pickKey } from './today';
import { SlackDecideCard, slackKind, slackVerdict } from './SlackDecideCard';
import { handoffBack, handoffChip, handoffLive } from './SlackHandoffTalk';
import { useSlackCards } from './useSlackCards';
import { CloseDecideCard, closeVerb, useReadyToClose } from './CloseDecideCard';
import type { WorkItemDto } from '../workitems/contracts';
import { openTarget, pullTask, usePickStep, workState } from './TodayList';
import { ChoiceMenu } from './AttentionList';
import { MoreMenu } from './MoreMenu';
import type { TodayAgenda } from './useTodayAgenda';
import '../css/upfront.css';
import { usePointTarget } from '../assistant/pointTargets';

export type UpFrontTab = 'decide' | 'today' | 'work' | 'updates' | 'week';

const DECIDE_EVENT = 'shifting:upfront-decide';
const GROWTH_EVENT = 'shifting:upfront-growth';

/** The card an alert asked Decide to show first; it outlives the event, since the window mounts only once Home shows. */
let asked: string | null = null;
/** Decide was asked for while Home was away; the window opens on it once it mounts. */
let decideAsked = false;
/**
 * The card on screen, kept first while Decide shows; whatever arrives queues behind it. It outlives the window, so a page opened from a
 * card and left another way than Home, such as Back, still finds that card first when Home shows again.
 */
const onScreen: { current: string | null; work: string | null } = { current: null, work: null };

/** Starts Decide on its queue's own first card, as a test fixture does between mounts. */
export const forgetDecideCard = (): void => { onScreen.current = null; onScreen.work = null; };

/** Brings Home's Up front window to Decide, as a line elsewhere that counts what waits there does; an alert's card comes first. */
export const showDecide = (card?: string): void => {
  asked = card ?? null;
  decideAsked = true;
  window.dispatchEvent(new Event(DECIDE_EVENT));
};

/** The medal Growth was asked to open on, or null for Growth itself; it outlives the event, as `asked` does. */
let askedGrowth: { medal: MedalKind | null } | null = null;

/** Brings Home's Up front window to Week with Growth open there, on a medal when one is named. */
export const showGrowth = (medal?: MedalKind): void => {
  askedGrowth = { medal: medal ?? null };
  window.dispatchEvent(new Event(GROWTH_EVENT));
};

/** Where a decision waits in the queue: questions and approvals first, then results to decide, next steps, and news last. */
export type DecideGroup = 'wait' | 'results' | 'next' | 'fyi';

const GROUP_ORDER: readonly DecideGroup[] = ['wait', 'results', 'next', 'fyi'];

/**
 * A card's place in Decide; done work and running tasks have none. Nor has a review that new commits made out of date on someone else's
 * pull request: whether to review it again is the agenda's ask, which knows when its author answered, and two cards would ask it twice.
 */
export function decideGroup(card: WaitingCard): DecideGroup | null {
  if (card.group === 'running') return null;
  if (card.lane === undefined) return 'wait';
  const review = card.notice.kind === 'TURN_FINISHED' ? card.digest?.review ?? null : null;
  if (card.lane === 'done' || review !== null && headMoved(review) && review.fixTask === null && card.digest?.pull?.mine !== true) return null;
  if (card.lane === 'fyi') return 'fyi';
  return card.lane === 'decide' || card.notice.reviewId !== null ? 'results' : 'next';
}

/** Decide's queue, one card at a time: by group, the soonest deadline first among questions, else the longest waiting. */
export function decideQueue(cards: WaitingCard[]): WaitingCard[] {
  const decisions = decisionOrder(cards.map(card => card.group === 'finished' ? { ...card, group: 'decision' as const } : card));
  return GROUP_ORDER.flatMap(group => decisions.filter(card => decideGroup(card) === group));
}

/** An item of the queue the agenda holds: a person's ask, or the user's own pull request whose next step is theirs. */
export type AgendaCard = Trigger & { group: WaitingDto['group']; at: number; entry: WaitingDto; fyi: boolean };

/** A Slack thread or DM conversation with messages for the user; a person waits, so it queues with people's asks. */
export type SlackQueueCard = { key: string; at: number; slack: SlackCardDto };

/** Work whose issue or ticket waits on the user to close it, as its close rule asks. */
export type CloseQueueCard = { key: string; at: number; close: WorkItemDto };

/** Anything Decide queues: an agent's card, an agenda item, a Slack conversation, or a close. */
type Source = (WaitingCard | AgendaCard | SlackQueueCard | CloseQueueCard) & Trigger;
export type QueueCard = Source & { sources?: Source[];
  /** The requests on its pull request that it stands for, or that wait behind it, and what its answer settles. */
  behind?: Source[]; merged?: PullDecisionDto };

export const isAgendaCard = (card: QueueCard): card is AgendaCard => 'entry' in card;

export const isSlackCard = (card: QueueCard): card is SlackQueueCard => 'slack' in card;

export const isCloseCard = (card: QueueCard): card is CloseQueueCard => 'close' in card;

/** One live ask keeps the whole card in Decide, even when the user selects its FYI result. */
function sourceFyi(card: Source): boolean {
  return isAgendaCard(card) ? card.fyi : isSlackCard(card) || isCloseCard(card) ? false : decideGroup(card) === 'fyi';
}

export const sourcesOf = (card: QueueCard): Source[] => card.sources ?? [card];
export const isFyi = (card: QueueCard): boolean => sourcesOf(card).every(sourceFyi);
/** Every live request on the card's work, those it stands for included. */
const requestsOf = (card: QueueCard): Source[] => [...sourcesOf(card), ...card.behind ?? []];
const eventsOf = (card: QueueCard) => requestsOf(card).flatMap(source => source.event ?? []);
const contains = (card: QueueCard, key: string) => workKey(card) === key || requestsOf(card).some(source => source.key === key);

/** The requests that stay out of Decide: another on the same pull request speaks for them, or an agent is at work on it. A lead this window does not list speaks for none. */
function behindLeads(decisions: readonly PullDecisionDto[], live: ReadonlySet<string>): ReadonlySet<string> {
  return new Set(decisions.filter(({ lead }) => lead === null || live.has(lead)).flatMap(({ covered, held }) => [...covered, ...held]));
}

/** Queue live work once, with the request of each pull request that `decisions` lets through. What the user is asking about (`asking`) always shows. */
export function upFrontQueue(cards: WaitingCard[], waiting: WaitingDto[], decisions: readonly PullDecisionDto[] = [], asking: string | null = null,
  slack: readonly SlackCardDto[] = [], closing: readonly WorkItemDto[] = [], links = linkedPulls(cards, [], []), reads: Record<string, EventReadDto> = {}): QueueCard[] {
  const agents = decideQueue(cards).map(card => ({ ...card, event: 'notice' in card ? noticeEvent(card.notice, links) : undefined }));
  const items = waiting.map(entry => {
    const card: AgendaCard = { key: `wait:${entry.item.ref}`, group: entry.group, at: entry.item.at === null ? Number.MAX_SAFE_INTEGER : Date.parse(entry.item.at),
      entry, fyi: entry.item.status === 'fyi' };
    return { ...card, event: agendaEvent(entry, queueKind(card).label, reads[entry.item.ref], links) };
  });
  const open = (group: AgendaCard['group']) => items.filter(card => !card.fyi && card.group === group).sort((left, right) => left.at - right.at);
  // A hand-off that needs the user, answered or could not start brings its card back to the front.
  const back: SlackQueueCard[] = slack.filter(card => handoffBack(card.handoff)).map(card => ({ key: card.key, at: slackSince(card), slack: card }));
  const people: (AgendaCard | SlackQueueCard)[] = [...open('people'),
    ...slack.filter(card => !handoffBack(card.handoff)).map(card => ({ key: card.key, at: slackSince(card), slack: card }))];
  // A close the user asked to decide is a next step: after people and agents, before the user's own pull requests.
  const closes: CloseQueueCard[] = closing.map(work => ({ key: `close:${work.id}`, at: Date.parse(work.updatedAt), close: work }));
  const ordered = [...back, ...people.sort((left, right) => left.at - right.at), ...agents.filter(card => !isFyi(card)), ...closes, ...open('work'),
    ...agents.filter(isFyi), ...items.filter(card => card.fyi)];
  const groups = new Map<string, Source[]>();
  for (const source of ordered) {
    const key = workKey(source);
    const group = groups.get(key);
    if (group === undefined) groups.set(key, [source]);
    else if (!group.some(other => other.key === source.key)) group.push(source);
  }
  const positions = new Map(ordered.map((card, index) => [card.key, index]));
  const hidden = behindLeads(decisions, new Set(positions.keys()));
  return [...groups.values()].flatMap((all): QueueCard[] => {
    const sources = all.filter(source => source.key === asking || !hidden.has(source.key));
    if (sources.length === 0) return [];
    const first = sources.find(source => source.key === asking)
      ?? sources.find(source => 'notice' in source && !sourceFyi(source)) ?? sources[0];
    const merged = decisions.find(({ lead }) => lead === first.key);
    return [{ ...first, ...sources.length > 1 && { sources }, ...sources.length < all.length && { behind: all.filter(source => !sources.includes(source)) }, ...merged && { merged } }];
  }).sort((left, right) => (positions.get(left.key) ?? 0) - (positions.get(right.key) ?? 0));
}

/** When a Slack card's person started waiting: its first message for the user. */
const slackSince = (card: SlackCardDto): number => {
  const at = card.posts[0] === undefined ? NaN : Date.parse(card.posts[0].sentAt);
  return Number.isNaN(at) ? Number.MAX_SAFE_INTEGER : at;
};

/** The queue with the card the user is looking at kept first, so nothing that arrives moves it; with none, the queue's own order. */
export function pinnedHead(queue: QueueCard[], head: string | null): QueueCard[] {
  if (head === null) return queue;
  const shown = queue.find(card => contains(card, head));
  if (shown === undefined) return queue;
  const selected = shown.sources?.find(source => source.key === head);
  return [selected ? { ...selected, sources: shown.sources } : shown, ...queue.filter(card => card !== shown)];
}

/** The queue with the cards the user stepped past at its end, in the order they were passed; once every card was passed, its own order again. */
export function steppedQueue(queue: QueueCard[], passed: readonly string[]): QueueCard[] {
  const behind = passed.flatMap(key => queue.find(card => contains(card, key)) ?? []);
  return behind.length === 0 || behind.length >= queue.length ? queue : [...queue.filter(card => !behind.includes(card)), ...behind];
}

/** When a card's answer stops being waited for; null when it has no deadline. */
const deadlineOf = (card: QueueCard): number | null => {
  const deadlines = sourcesOf(card).flatMap(source => 'notice' in source && source.notice.expiresAt !== undefined ? [Date.parse(source.notice.expiresAt)] : []);
  return deadlines.length === 0 ? null : Math.min(...deadlines);
};

/**
 * The queue with the nearest deadline right behind the card on screen, which stays. Cards the user already stepped past do not count, or
 * two with deadlines would take turns and hide the rest.
 */
export function deadlineNext(queue: QueueCard[], passed: readonly string[]): QueueCard[] {
  const [first, ...rest] = queue;
  const [soonest] = rest.filter(card => deadlineOf(card) !== null && !passed.some(key => contains(card, key))).sort((left, right) => (deadlineOf(left) ?? 0) - (deadlineOf(right) ?? 0));
  return soonest === undefined ? queue : [first, soonest, ...rest.filter(card => card !== soonest)];
}

/** The cards passed once the user steps past `key`; past the queue's last card nothing is, so the queue starts over. */
export function passedAfter(queue: QueueCard[], passed: readonly string[], key: string): string[] {
  const next = [...passed.filter(each => each !== key), key];
  return queue.every(card => next.some(key => contains(card, key))) ? [] : next;
}

/** The card a step back shows and the cards then still passed: the last one passed, or with none passed the queue's last card. */
export function passedBefore(queue: QueueCard[], passed: readonly string[]): { head: string; passed: string[] } | null {
  const behind = passed.filter(key => queue.some(card => contains(card, key)));
  const last = behind.at(-1);
  if (last !== undefined) return { head: last, passed: behind.slice(0, -1) };
  const end = queue.at(-1);
  return end === undefined || queue.length < 2 ? null : { head: end.key, passed: queue.slice(0, -1).map(card => card.key) };
}

/** After an action, advance within this work if another ask is still live. An item held for later cannot fall back to its old review request. */
export function liveCard(card: QueueCard, hidden: ReadonlySet<string>, finished: (source: Source) => boolean): QueueCard[] {
  const all = sourcesOf(card);
  const later = all.filter(source => 'notice' in source && source.notice.reviewId !== null && hidden.has(source.key));
  const sources = all.filter(source => !hidden.has(source.key) && !finished(source)
    && !(isAgendaCard(source) && ['review', 're_review'].includes(source.entry.item.action)
      && later.some(review => source.entry.item.at === null || source.at <= review.at)));
  if (sources.length === 0) return [];
  if (sources.length === 1) return [sources[0].key === card.key ? { ...card, sources: undefined } : sources[0]];
  const first = sources.find(source => source.key === card.key) ?? sources.find(source => !isFyi(source)) ?? sources[0];
  return [{ ...first, sources }];
}

/** The window's own state between renders: the tab the user picked, the new-decision countdown, and how many decisions they saw. */
export type WindowState = {
  tab: UpFrontTab | null;
  back: { at: number; paused: boolean } | null;
  /** The last decision was just answered: Decide says so for a moment before Today takes over. */
  settling: boolean;
  seen: number;
};

export const INITIAL_WINDOW: WindowState = { tab: null, back: null, settling: false, seen: 0 };

/** The tab shown: the user's pick, else Today while a new decision counts down, else Decide while anything waits. */
export const shownTab = (state: WindowState, count: number): UpFrontTab =>
  state.tab ?? (state.back !== null ? 'today' : count > 0 || state.settling ? 'decide' : 'today');

/**
 * The window after the decision count moved from `previous` to `count`: a new decision while Today is open starts a countdown
 * instead of switching, which pauses while the user asks about a pick and restarts when they leave it; at its end Decide shows.
 */
export function nextWindow(state: WindowState, previous: number, count: number, asking: boolean, now: number): WindowState {
  let next = state;
  if (count > previous && state.back === null && !state.settling && (state.tab === 'today' || state.tab === null && previous === 0)) {
    next = { ...state, back: { at: now, paused: false }, tab: null };
  }
  else if (state.back !== null) {
    if (count === 0) next = { ...state, back: null };
    else if (asking && !state.back.paused) next = { ...state, back: { ...state.back, paused: true } };
    else if (!asking && state.back.paused) next = { ...state, back: { at: now, paused: false } };
    else if (!asking && now - state.back.at >= BACK_MS) next = { ...state, back: null, tab: null };
  }
  const tab = shownTab(next, count);
  return (tab === 'decide' || count < next.seen) && next.seen !== count ? { ...next, seen: count } : next;
}

/** A decision of the last day as Finished lists it: this Mac's own with the detail its row wrote, a phone's from the shared log. */
type FinishedDecision = Pick<Held, 'pending' | 'done' | 'verdict' | 'by' | 'options' | 'chosen' | 'recommended' | 'refs'> & {
  key: string;
  /** The short key; `key` is the log's own. */
  itemKey: string;
  tone: 'success' | 'muted' | 'link' | 'danger';
  at: number;
  failed: string | null;
  /** The card Shifting took back by itself, which the user can still ask for. */
  left?: string;
};

/** What this Mac's row keeps beside the shared log's fields, so it reads the same when it opens. */
type RowDetail = { by: string; pending: string; recommended: number | null; refs: RefItem[] };

function rowDetail(value: string | null): RowDetail | null {
  try {
    const parsed: unknown = value === null ? null : JSON.parse(value);
    if (parsed === null || typeof parsed !== 'object') return null;
    const row = parsed as Partial<RowDetail>;
    return typeof row.by === 'string' && typeof row.pending === 'string' && Array.isArray(row.refs)
      ? { by: row.by, pending: row.pending, recommended: typeof row.recommended === 'number' ? row.recommended : null, refs: row.refs } : null;
  }
  catch { return null; }
}

const TONES: Record<HomeDecisionDto['tone'], FinishedDecision['tone']> = { success: 'success', danger: 'danger', neutral: 'muted', info: 'link' };

const BY: Record<HomeDecisionDto['source'], string> = { MAC: 'on this Mac', PHONE: 'from iPhone', APP: 'checked by Shifting' };

function finishedOf(row: HomeDecisionDto): FinishedDecision {
  const detail = rowDetail(row.detail);
  return { key: row.id, itemKey: row.key, pending: detail?.pending ?? row.outcome, done: row.outcome, tone: TONES[row.tone], verdict: row.verdict,
    by: detail?.by ?? BY[row.source], options: row.options.length > 0 ? row.options : undefined, chosen: row.chosen ?? undefined,
    recommended: detail?.recommended ?? undefined, refs: detail?.refs, at: Date.parse(row.at), failed: row.failed,
    left: row.source === 'APP' ? row.card : undefined };
}

function submittedReviewRows(cards: WaitingCard[], now: number): FinishedDecision[] {
  const since = now - 24 * 60 * 60_000;
  return cards.flatMap(card => {
    if (card.group !== 'finished' || card.lane !== 'done' || card.notice.reviewId === null) return [];
    const submittedAt = card.digest?.review?.submittedAt;
    if (submittedAt == null) return [];
    const at = Date.parse(submittedAt);
    if (!(at >= since)) return [];
    const { notice } = card;
    const refs = noticeRefs(notice);
    const itemKey = refs.find(ref => ref.kind === 'pr')?.key ?? '';
    if (!refs.some(ref => ref.target.kind === 'REVIEW')) {
      refs.unshift({ kind: 'task', key: 'Open review', title: '', target: { kind: 'REVIEW', id: card.notice.reviewId, workspaceId: notice.workspaceId,
        repo: null, number: null, connectionId: null, cloudId: null } });
    }
    return [{ key: `submitted:${notice.id}`, itemKey, pending: 'Submitting review', done: 'Review submitted', verdict: notice.pullRequestTitle ?? notice.title,
      by: cardBy(notice), refs, tone: 'success' as const, at, failed: null }];
  });
}

const DECISIONS_EVENT = 'shifting:home-decisions';

/**
 * Puts each action this Home ran into the Mac's shared log of the last day's decisions, once, picks included so the phone can say where they
 * were handled. Finished, in the panel, reads them back.
 */
function useRecordDecisions(holds: Held[]): void {
  const logged = useRef(new Set<string>());
  useEffect(() => {
    const ran = holds.filter(each => (each.phase === 'done' || each.phase === 'failed' && each.stopped !== true) && !logged.current.has(`${each.key}:${each.at}`));
    if (ran.length === 0) return;
    ran.forEach(each => logged.current.add(`${each.key}:${each.at}`));
    void Promise.allSettled(ran.map(each => window.bridge.recordHomeDecision({
      card: each.key, outcome: each.done.slice(0, 400), tone: each.tone === 'muted' ? 'neutral' : each.tone === 'link' ? 'info' : 'success', verdict: each.verdict, key: each.itemKey,
      options: each.options ?? [], chosen: each.chosen ?? null, failed: each.error,
      detail: JSON.stringify({ by: each.by, pending: each.pending, recommended: each.recommended ?? null, refs: each.refs ?? [] } satisfies RowDetail),
    }))).then(() => window.dispatchEvent(new Event(DECISIONS_EVENT)));
  }, [holds]);
}

/** The last day's decisions from the Mac's shared log, which the phone's Finished lists too; Finished lists decisions only, not picks. */
function useDecisions(): FinishedDecision[] {
  const [rows, setRows] = useState<HomeDecisionDto[]>([]);
  const load = useCallback(async () => {
    try { setRows(await window.bridge.homeDecisions()); }
    catch { /* The rows on screen stay until the next read. */ }
  }, []);
  useEffect(() => pollVisible(load, 60_000), [load]);
  useEffect(() => {
    const reload = () => void load();
    window.addEventListener(DECISIONS_EVENT, reload);
    return () => window.removeEventListener(DECISIONS_EVENT, reload);
  }, [load]);
  return useMemo(() => rows.filter(row => !row.card.startsWith('pick:')).map(finishedOf), [rows]);
}

/** What the Assistant did on its own in the last day, read with Finished's other rows. */
function useAssistantFinished(): AssistantFinishedDto[] {
  const [rows, setRows] = useState<AssistantFinishedDto[]>([]);
  const load = useCallback(async () => {
    const read = window.bridge.assistantFinished;
    if (read === undefined) return;
    try { setRows(await read()); }
    catch { /* The rows on screen stay until the next read. */ }
  }, []);
  useEffect(() => pollVisible(load, 60_000), [load]);
  return rows;
}

const NO_NOTICES: AppNotice[] = [];
const NO_WAITING: WaitingDto[] = [];

/** What Decide and Updates both call one item: a Jira ticket's cloud and id, or the issue or pull request's repository and number. */
export function targetKey(target: AgendaTargetDto): string | null {
  if (target.kind === 'JIRA') return target.cloudId === null || target.id === null ? null : `jira:${target.cloudId}:${target.id}`;
  return target.repo === null || target.number === null ? null : `${target.repo}#${target.number}`.toLowerCase();
}

export function updateKey(item: AttentionItem): string | null {
  if (item.jira !== undefined) return `jira:${item.jira.cloudId}:${item.jira.id}`;
  return item.type === 'task' ? null : `${item.repo}#${item.number}`.toLowerCase();
}
const NO_ATTENTION: readonly AttentionItem[] = [];
const NO_KEYS: ReadonlySet<string> = new Set();
const UPDATES_HOLD = 'updates:';
const UPDATE_START = `${UPDATES_HOLD}start:`;
const WEEK_HOLD = 'week:report:';

/** The running tasks and the cards Decide queues, read from the notices and their digests; ready once both reads answered. */
function useDecisionCards(notices: AppNotice[] | null): { cards: WaitingCard[]; tasks: RunningTask[]; ready: boolean } {
  const tasks = useRunningTasks();
  const read = notices ?? NO_NOTICES;
  const { digests, ready } = useDigests(read);
  const cards = useMemo(() => waitingCards(read, tasks, digests), [read, tasks, digests]);
  return { cards, tasks, ready: notices !== null && ready };
}

/** Where a card's links go from Home: the item's own layer, or the notice's task. */
const HOST: CardHost = {
  show: openTarget,
  openNotice: id => void window.bridge.openAppNotice(id),
  openUrl: url => void window.bridge.openInAppBrowser(url),
};

/**
 * Home's card window: its tabs over one card frame, as tall as its card; Home scrolls as one page, never the card.
 * Decide shows what waits on the user one item at a time, people first, then the agents' cards, then the user's own pull requests, with the
 * next one behind it, a pull request's long parts folded under its facts; Today the day's picks; My work and Week what they say. What the user handled lists in the panel's
 * Finished. Every action waits five seconds before it runs: its card leaves Decide at once, and Undo beside the tabs takes
 * back the newest one still waiting. A card whose action failed comes back first and says why.
 */
export default function UpFront({ notices, today, recap, rate, work, attention = NO_ATTENTION, onOpenUpdate, tabsHost = null }: {
  /** Null until the app's first read, so the decisions already waiting are not taken for new ones. */
  notices: AppNotice[] | null;
  today: TodayAgenda;
  recap: RecapDto | null;
  rate: (worth: boolean | null) => void;
  work: WorkItem[];
  /** What Needs attention already loaded, for what a person wrote and which checks fail. */
  attention?: readonly AttentionItem[];
  /** Opens Growth in the panel, from Week. */
  /** Opens what an update is about; without it, Updates opens nothing. */
  onOpenUpdate?: (item: AttentionItem) => void;
  /** Home's top row, which stays put while the page scrolls: the tabs go there. Without it they lead the section. */
  tabsHost?: HTMLElement | null;
}) {
  const { cards, tasks, ready } = useDecisionCards(notices);
  const { holds, hold: holdAction, undo, toggle, heldOf, ran } = useHolds();
  const { id: askId, writing, viewer, move: moveAsk, leave: leaveAsk } = useAsk();
  // A card whose own action waits or runs stays on screen with its buttons off until the action ends.
  const busyOf = useCallback((key: string) => holds.find(each => each.key === key && (each.phase === 'held' || each.phase === 'running')) ?? null, [holds]);
  // Resolving the card being asked about ends the asking; a card whose action waits or runs takes no second action.
  // The events of the requests each card stands for, which its own action settles too.
  const covers = useRef<ReadonlyMap<string, string[]>>(new Map());
  const hold = useCallback<typeof holdAction>((key, words, subject, run) => {
    if (busyOf(key) !== null) return;
    moveAsk({ type: 'resolve', key });
    holdAction(key, words, { ...subject, covers: covers.current.get(key) }, run);
  }, [moveAsk, holdAction, busyOf]);
  // What the user asks about, or holds words for, stays on screen.
  const engaged = askId ?? writing;
  const asking = engaged?.startsWith('pick:') === true;
  const [state, setState] = useState<WindowState>(INITIAL_WINDOW);
  const [sheet, setSheet] = useState(false);
  const [update, setUpdate] = useState<AttentionItem | null>(null);
  useRecordDecisions(holds);
  // Updates marked read and waiting out their holds, one row or all at once: they are gone until each runs or is undone.
  const [marking, setMarking] = useState<readonly { key: string; items: readonly string[] }[]>([]);
  const markingNow = useMemo(() => {
    const keys = marking.filter(each => heldOf(each.key) !== null).flatMap(each => each.items);
    return keys.length === 0 ? NO_KEYS : new Set(keys);
  }, [marking, heldOf]);
  const login = viewer?.login ?? null;
  const waiting = today.agenda?.waiting ?? NO_WAITING;
  const slackCards = useSlackCards();
  const closing = useReadyToClose();
  // Updates leaves out the user's own work, which My work lists, as Needs attention did, and what waits in Decide.
  const skipUpdate = useCallback((item: AttentionItem) => {
    const listed = new Set(work.flatMap(each => each.keys));
    const decided = new Set(waiting.map(entry => targetKey(entry.item.target)));
    const key = updateKey(item);
    return isOwnWork(item, login) || listed.has(item.key.toLowerCase()) || key !== null && decided.has(key);
  }, [work, login, waiting]);
  // My work's next steps: the user's own pull requests whose move is theirs, as Decide queues them, oldest wait first.
  const ownWaiting = waiting.filter(entry => entry.group === 'work' && entry.item.status !== 'fyi')
    .toSorted((left, right) => (left.item.at === null ? Infinity : Date.parse(left.item.at)) - (right.item.at === null ? Infinity : Date.parse(right.item.at)));
  const heldNotices = new Set(today.agenda?.heldNotices);
  // Group before applying holds so a snoozed review also covers the request that prompted it.
  // A Slack card whose question an agent works on leaves Decide once the user moves on; its chip in the bar brings it back.
  const [openedHandoff, setOpenedHandoff] = useState<string | null>(null);
  const handedOff = slackCards.filter(card => handoffLive(card.handoff));
  const links = linkedPulls(cards, tasks, work);
  const { decisions, ready: decided, worked } = usePullDecisions(JSON.stringify([
    (notices ?? NO_NOTICES).map(notice => notice.id), waiting.map(({ item }) => [item.ref, item.action, item.at, item.status]), today.agenda?.heldNotices,
    tasks.filter(task => task.pullRequestNumber !== null).map(task => [task.id, task.status]),
  ]));
  const all = upFrontQueue(cards, waiting, decisions, engaged, slackCards, closing, links, today.agenda?.reads);
  // A newer turn or an active agent may already have displaced a result from the live controls.
  const observations = (notices ?? NO_NOTICES).flatMap(notice => noticeEvent(notice, links) ?? []);
  const agendaEvents = all.flatMap(requestsOf).flatMap(source => isAgendaCard(source) ? source.event ?? [] : []);
  const saveFailed = useSaveEvents([...observations, ...agendaEvents, ...holds.flatMap(receiptEvent)]);
  // An answered request stays out until it changes, or until the agent that took it is done without settling it.
  const again = (source: Source, held: Held) => held.doneAt !== null && (worked.get(source.key) ?? 0) > held.doneAt;
  const natural = all.flatMap(card => liveCard(card, heldNotices, source => {
    if (source.event !== undefined && holds.some(held => (held.phase === 'running' || held.phase === 'done') && held.covers?.includes(source.event?.id ?? '') && !again(source, held))) return true;
    if (!ran(source.key) || busyOf(source.key) !== null) return false;
    const previous = holds.find(held => held.key === source.key);
    return previous === undefined || !again(source, previous) && (previous.event === undefined || previous.event.id === source.event?.id);
  })).filter(card => !isSlackCard(card) || !handoffLive(card.slack.handoff) || card.key === onScreen.current || card.key === openedHandoff);
  covers.current = new Map(natural.map(card => [card.key,
    (card.behind ?? []).flatMap(source => card.merged?.covered.includes(source.key) === true && source.event !== undefined ? [source.event.id] : [])]));
  // A work counts once while any of its requests is still unanswered.
  const counted = (card: QueueCard | undefined) => card !== undefined && sourcesOf(card).some(source => !isFyi(source) && busyOf(source.key) === null);
  const count = natural.filter(counted).length;
  const fyi = natural.filter(card => isFyi(card) && sourcesOf(card).some(source => busyOf(source.key) === null)).length;
  const tab = shownTab(state, count);
  // Next steps past the card on screen: it waits behind the others until they have had their turn.
  const [passed, setPassed] = useState<readonly string[]>([]);
  const ordered = steppedQueue(natural, passed);
  // An alert's card takes the place of the one on screen once it is in the queue, and is let go once shown or once the reads say it waits no more.
  const pinned = onScreen.current;
  const current = pinned !== null && ordered.some(card => contains(card, pinned)) ? pinned : onScreen.work;
  const queue = deadlineNext(tab === 'decide' ? pinnedHead(ordered, asked ?? current) : ordered, passed);
  // A thread open in the card keeps ⌘↵ for its own words.
  const desk = tab === 'decide' && askId?.includes(OPEN_THREAD) === true;
  const stepNext = () => {
    const [first, second] = queue;
    if (first === undefined || second === undefined) return;
    const next = passedAfter(natural, passed, workKey(first));
    // Past the last card the queue's own first card leads again.
    onScreen.current = workKey(next.length === 0 ? natural[0] : second);
    setPassed(next);
    setOpenedHandoff(null);
    leaveAsk();
  };
  const stepBack = () => {
    const back = passedBefore(queue, passed);
    if (back === null) return;
    onScreen.current = workKey(queue.find(card => contains(card, back.head)) ?? { key: back.head });
    setPassed(back.passed);
    setOpenedHandoff(null);
    leaveAsk();
  };
  const openHandoff = (key: string) => {
    setOpenedHandoff(key);
    onScreen.current = key;
    setPassed([]);
    pick('decide');
  };
  // Where the card on screen stands among the decisions; an FYI card says how many are left to read instead.
  const before = ordered === natural ? 0 : passed.filter(key => natural.some(card => contains(card, key) && !isFyi(card))).length;
  const position = queue[0] === undefined || (count === 1 && fyi === 0) ? null : isFyi(queue[0]) ? `${fyi} to read` : count === 0 ? null : `${Math.min(before + 1, count)} of ${count}`;
  const clock = Date.now();
  const now = useNow(holds.some(each => holdState(each, clock) !== 'gone') || state.back !== null);
  const decisionHolds = holds.filter(each => !each.key.startsWith('pick:'));
  // Today has Undo in the pick itself. Keep it in reach beside the tabs if the user leaves that pick.
  const waitingHold = (tab === 'today' ? decisionHolds : holds).findLast(each => each.phase === 'held');
  const recent = shownHolds(decisionHolds, clock).findLast(each => each.phase !== 'failed');
  const noted = waitingHold ?? recent;
  const decisionInProgress = decisionHolds.some(each => each.phase === 'held') || recent !== undefined;
  const acting = (key: string): Acting | undefined => {
    const held = busyOf(key);
    return held === null ? undefined : { label: held.pending, left: held.phase === 'held' ? undoSeconds(held, now) : null, onUndo: () => undo(key) };
  };
  // A part of a card, such as a comment being posted, holds under its card's key and its own name.
  const isPartOf = (card: QueueCard, key: string) => key.startsWith(`${card.key}:`);
  const failedOf = (key: string) => {
    const held = holds.find(each => (each.key === key || each.key.startsWith(`${key}:`)) && each.phase === 'failed');
    return held === undefined ? undefined : held.stopped === true && held.error !== null ? held.error : `Couldn’t finish “${held.pending.replace(/…$/, '')}”${held.error === null ? '.' : `: ${held.error}`}`;
  };
  // Unknown until the first reads answer: what waits then is not news. People's asks and the user's own pull requests come with the
  // agenda, which answers after the notices, so the window waits for it too or the app's first open counts them down from Today.
  const previous = useRef<number | null>(null);
  const loaded = ready && today.agenda !== null && decided;
  useEffect(() => {
    // Pin the work by default. Only an explicit choice or an alert pins a particular request within it.
    const head = tab === 'decide' ? queue[0] : undefined;
    const selected = asked ?? onScreen.current;
    onScreen.work = head === undefined ? null : workKey(head);
    onScreen.current = head?.key === selected ? selected : onScreen.work;
    const requested = asked;
    if (requested !== null && (queue[0] !== undefined && contains(queue[0], requested) || loaded && !natural.some(card => contains(card, requested)))) asked = null;
  });

  // The countdown, the seen count and Decide's moment after the last answer all follow the decision count and the clock.
  useEffect(() => {
    const before = previous.current;
    if (before === null && !loaded) return;
    previous.current = count;
    const paused = asking || document.querySelector('dialog:modal') !== null;
    setState(current => {
      const next = nextWindow(current, before ?? count, count, paused, Date.now());
      return next === current ? current : next;
    });
  }, [count, now, loaded, asking]);

  // Keep Decide open through the last decision's Undo window and until its action and the visible rows have finished.
  useEffect(() => {
    if (!state.settling) return;
    if (count > 0) {
      setState(current => ({ ...current, settling: false }));
      return;
    }
    if (decisionInProgress) return;
    const timer = window.setTimeout(() => setState(current => ({ ...current, settling: false, tab: current.tab === 'decide' ? null : current.tab })), 1400);
    return () => window.clearTimeout(timer);
  }, [state.settling, count, decisionInProgress]);
  // Decide picked by hand, or by an alert or a "to read" line, has nothing to release it once it empties some other way than the
  // user's last answer here (answered elsewhere, closed by the reads, taken by an agent), so an empty Decide hands over to Today too.
  const empty = loaded && tab === 'decide' && !state.settling && queue.length === 0 && !decisionInProgress;
  useEffect(() => {
    if (!empty) return;
    const timer = window.setTimeout(() => setState(current => ({ ...current, tab: current.tab === 'decide' ? null : current.tab })), 1400);
    return () => window.clearTimeout(timer);
  }, [empty]);
  const settle = useCallback(() => {
    if (count !== 1) return;
    setState(current => ({ ...current, settling: true }));
  }, [count]);
  const holdCard = useCallback((card: NoticeItem, refs: RefItem[]) => (words: HoldWords, run: () => Promise<void>, subject?: Partial<HoldSubject>) => {
    hold(card.key, words, { ...holdSubject(card, refs), ...subject }, run);
    settle();
  }, [hold, settle]);
  // A part's action leaves its card open, so it neither ends the asking nor counts as deciding the card.
  const holdPart = (card: string, about: HoldSubject) => (name: string): PartHold => {
    const key = `${card}:${name}`;
    const held = holds.find(each => each.key === key);
    return {
      hold: (words, subject, run) => { if (held?.phase !== 'held' && held?.phase !== 'running') holdAction(key, words, { ...about, ...subject }, run); },
      undo: () => undo(key),
      phase: held === undefined || held.phase === 'done' ? null : held.phase,
      failed: held?.phase === 'failed' ? held.error ?? undefined : undefined,
    };
  };
  const holdItem = useCallback<typeof holdAction>((key, words, subject, run) => {
    hold(key, words, subject, run);
    settle();
  }, [hold, settle]);

  // ⌘↵ sends the open decision's primary, or a question's picked answer, outside any text field.
  const head = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const send = (event: KeyboardEvent) => {
      if (!event.metaKey || event.key !== 'Enter' || event.defaultPrevented || tab !== 'decide' || desk) return;
      if (event.target instanceof HTMLElement && event.target.closest('textarea, input, [contenteditable="true"]') !== null) return;
      const primary = head.current?.querySelector<HTMLButtonElement>('.assistant-button.is-primary:not(:disabled)')
        ?? head.current?.querySelector<HTMLButtonElement>('.assistant-choice.is-picked:not(:disabled)');
      if (primary === null || primary === undefined) return;
      event.preventDefault();
      primary.click();
    };
    window.addEventListener('keydown', send);
    return () => window.removeEventListener('keydown', send);
  }, [tab, desk]);

  const agenda = today.agenda;
  // A pick the queue holds is answered there; it shows once.
  const queued = new Set(waiting.map(entry => entry.item.ref));
  const picks = (agenda?.items ?? []).filter(item => item.status !== 'fyi' && item.status !== 'seen' && !(item.status === 'open' && queued.has(item.ref)));
  const { handled, running } = todayProgress(picks, ran, item => pullTask(tasks, item.target)?.status === 'RUNNING');
  const done = picks.filter(item => item.status === 'done').length;
  const tomorrow = picks.filter(item => item.status === 'tomorrow').length;
  const progressTip = [`${handled} of today’s ${picks.length} picks handled`, done > 0 && `${done} done`, tomorrow > 0 && `${tomorrow} tomorrow`,
    running > 0 && `${running} running`].filter(Boolean).join(' · ');
  const pickHolds = holds.filter(each => each.key.startsWith('pick:'));
  const date = agenda === null ? dayText(new Date().toISOString().slice(0, 10)) : dayText(agenda.day);
  const pick = (next: UpFrontTab) => {
    setState(current => ({ ...current, tab: next, back: null, settling: false }));
    // A tab picked again starts at its top, so Week leaves Growth for the week.
    setGrowth(null);
    leaveAsk();
  };
  useEffect(() => {
    const decide = () => {
      decideAsked = false;
      setState(current => ({ ...current, tab: 'decide', back: null, settling: false }));
      leaveAsk();
    };
    if (asked !== null || decideAsked) decide();
    window.addEventListener(DECIDE_EVENT, decide);
    return () => window.removeEventListener(DECIDE_EVENT, decide);
  }, [leaveAsk]);
  // Growth opens inside Week, on the medal a pop-up named.
  const [growth, setGrowth] = useState<{ medal: MedalKind | null } | null>(null);
  useEffect(() => {
    const open = () => {
      if (askedGrowth === null) return;
      setGrowth(askedGrowth);
      askedGrowth = null;
      setState(current => ({ ...current, tab: 'week', back: null, settling: false }));
      leaveAsk();
    };
    open();
    window.addEventListener(GROWTH_EVENT, open);
    return () => window.removeEventListener(GROWTH_EVENT, open);
  }, [leaveAsk]);

  const tabs: { id: UpFrontTab; label: string; count: string | null; tip: string }[] = [
    { id: 'decide', label: 'Decide', count: count > 0 ? String(count) : null, tip: 'What waits on you: people first, then agents, then your own pull requests' },
    { id: 'today', label: 'Today', count: picks.length > 0 ? `${handled}/${picks.length}` : null, tip: picks.length > 0 ? progressTip : 'Today’s picks' },
    { id: 'work', label: 'My work', count: null, tip: 'Everything you are working on, by where its pull requests stand' },
    { id: 'updates', label: 'Updates', count: null, tip: 'What moved on the items that involve you, newest since your last visit first' },
    { id: 'week', label: 'Week', count: null, tip: 'This week, then your areas over 14 days' },
  ];
  // A card brought back leads: the one Undo took back, or one whose action failed, unless the user is asking about another.
  const undoNewest = () => {
    if (waitingHold === undefined) return;
    undo(waitingHold.key);
    // Its card never left for a part of it; what Updates, Week or My work held comes back where it was.
    if (waitingHold.key.startsWith('pick:') || waitingHold.key.startsWith(UPDATES_HOLD) || waitingHold.key.startsWith(WEEK_HOLD) || tab === 'work' && waitingHold.key.startsWith('wait:')
      || natural.some(card => sourcesOf(card).some(source => isPartOf(source, waitingHold.key)))) return;
    asked = waitingHold.key;
    pick('decide');
  };
  const failure = decisionHolds.findLast(each => each.phase === 'failed');
  const failureId = failure === undefined ? null : `${failure.key}:${failure.at}`;
  const failureSeen = useRef<string | null>(null);
  const failedUpdate = failure?.key.startsWith(UPDATE_START) ? attention.find(item => failure.key === `${UPDATE_START}${item.key}`) : undefined;
  if (failure !== undefined && !failure.key.startsWith(UPDATES_HOLD) && failureSeen.current !== failureId && engaged === null) {
    asked = natural.flatMap(sourcesOf).find(card => isPartOf(card, failure.key))?.key ?? failure.key;
  }
  useEffect(() => { failureSeen.current = failureId; }, [failureId]);
  const [, second] = queue;
  const next = tab === 'decide' && second !== undefined && (isAgendaCard(second) || isSlackCard(second) || isCloseCard(second) || 'notice' in second) ? second : undefined;
  // A Slack card reads its thread when it comes up; reading the next one now has it ready by then.
  const nextThread = next !== undefined && isSlackCard(next) && next.slack.channelName !== 'DM' ? `${next.slack.channelId} ${next.slack.threadTs} ${next.slack.serverId}` : null;
  useEffect(() => {
    if (nextThread === null) return;
    const [channel, ts, server] = nextThread.split(' ');
    void window.bridge.getSlackThread(channel, ts, server).catch(() => {});
  }, [nextThread]);

  const bar = (
    <div className="upfront__bar">
      <div className="upfront__tabs" role="tablist" aria-label="Up front" onKeyDown={moveTab}>
        {tabs.map(each => (
          <button key={each.id} type="button" role="tab" aria-selected={tab === each.id} tabIndex={tab === each.id ? 0 : -1} className={`upfront__tab is-${each.id}${tab === each.id ? ' is-on' : ''}`}
            title={each.tip} onClick={() => pick(each.id)}>
            {each.label}
            {each.count !== null && <span className="upfront__tab-count">{each.count}</span>}
            {each.id === 'decide' && tab === 'today' && count > state.seen && <span className="upfront__tab-dot" title="New since you looked" />}
          </button>
        ))}
      </div>
      <span className="upfront__spacer" />
      {handedOff.length > 0 && (() => {
        const [first] = handedOff;
        // Decide's clock ticks only while an action is held; the cards are read every five seconds while one works, so this render's time is fresh.
        const words = handedOff.length === 1 && first.handoff !== null ? handoffChip(first.handoff, clock) : `${handedOff.length} running`;
        const tip = handedOff.map(card => card.handoff === null ? '' : `${card.handoff.title}: ${handoffChip(card.handoff, clock)}`).join('\n');
        return (
          <button type="button" className="upfront__handoff" title={`${tip}\nOpens its Slack card`} onClick={() => openHandoff(first.key)}>
            <LoaderCircle size={14} className="agt-spin" aria-hidden="true" /><Bot size={14} aria-hidden="true" /><span className="upfront__handoff-text">{words}</span>
          </button>
        );
      })()}
      {noted !== undefined && (
        <span className="upfront__note" role="status">
          {noted.phase === 'held' && <HoldRing left={undoSeconds(noted, now)} />}
          <span className="upfront__note-text" title={`${noted.phase === 'held' ? `${noted.pending}. Nothing happens for ${undoSeconds(noted, now)} more seconds` : noted.phase === 'running' ? noted.pending : noted.done} · ${noted.verdict}`}>
            {noted.phase === 'done' ? noted.done : noted.pending}
          </span>
          {noted.itemKey !== '' && <span className="upfront__note-key">{noted.itemKey}</span>}
          {noted.phase === 'held' && <>
            <span className="upfront__note-left">{undoSeconds(noted, now)}s</span>
            <button type="button" className="upfront__undo" title="Take it back before anything happens" onClick={undoNewest}>
              <Undo2 size={14} aria-hidden="true" />Undo
            </button>
          </>}
        </span>
      )}
      <div className="upfront__navigation">
        {noted === undefined && tab === 'decide' && position !== null && (
          <span className="upfront__position" title={`${count > 0 && fyi > 0 ? `${fyi} to read · ` : ''}one at a time · people first`}>{position}</span>
        )}
        {next !== undefined && <>
          <IconButton label="Previous card" title="Previous card" onClick={stepBack}><ChevronLeft size={16} aria-hidden="true" /></IconButton>
          <IconButton label="Next card" title="Next card" onClick={stepNext}><ChevronRight size={16} aria-hidden="true" /></IconButton>
        </>}
      </div>
    </div>
  );

  return (
    <section className="upfront" aria-label="Up front">
      {tabsHost === null ? bar : createPortal(bar, tabsHost)}
      <div className="upfront__stack">
      {next !== undefined && <UpNext card={next} position={counted(next) ? `${Math.min(before + (counted(queue[0]) ? 2 : 1), count)} of ${count}` : null} onClick={stepNext} />}
      <div className={`upfront__body is-${tab}`} ref={head}>
        {tab === 'decide' && saveFailed && <div className="home-fold__note" role="status">Couldn’t save some timeline entries.</div>}
        {tab === 'decide' && <Decide queue={queue} now={now} settling={state.settling || decisionInProgress} failedOf={failedOf} acting={acting} onHold={holdCard} onPart={holdPart} onHoldItem={holdItem}
          today={today} attention={attention} openPicks={picks.length - handled} onTab={pick} />}
        {tab === 'today' && <>
          {state.back !== null && queue[0] !== undefined && (
            <BackBanner back={state.back} verdict={cardVerdict(queue[0])} now={now}
              onStay={() => pick('today')} onGo={() => setState(current => ({ ...current, back: null, tab: null }))} />
          )}
          <Today today={today} picks={picks} tasks={tasks} holds={pickHolds} now={now} hold={hold} undo={undo} toggle={toggle} heldOf={heldOf} ran={ran} recap={recap} rate={rate} work={work}
            date={date} quiet={count === 0} onWeek={() => pick('week')} onDecide={() => pick('decide')} onPlan={() => setSheet(true)} />
        </>}
        {tab === 'work' && <MyWorkCard work={work} steps={ownWaiting} holds={holds} reload={today.reload}
          onRun={(entry, step) => {
            const key = pickKey(entry.item.target, 'global', entry.item.where);
            hold(`wait:${entry.item.ref}`, step.words, { verdict: entry.item.title, itemKey: pickShort(entry.item, key), by: ['Your pull request', key].join(' · '),
              refs: pickRefs(entry.item, key), event: agendaEvent(entry, 'Your PR', agenda?.reads[entry.item.ref], links) }, step.run);
          }} onUndo={undo} onOpen={openTarget} onAll={() => { window.location.hash = '#/work'; }} />}
        {tab === 'updates' && failedUpdate && <FailTile why={failedOf(`${UPDATE_START}${failedUpdate.key}`) ?? 'Task could not start'}
          onRetry={() => setUpdate(failedUpdate)} />}
        {tab === 'updates' && <UpdatesCard attention={attention} skip={skipUpdate} viewerLogin={login} marking={markingNow} finished={<><TimelineList /><FinishedFold today={today} cards={cards} /></>}
          onOpen={item => onOpenUpdate?.(item)}
          onStart={setUpdate} onMarkRead={(items, words, run) => {
            const key = `${UPDATES_HOLD}read:${Date.now()}:${items[0]}`;
            setMarking(now => [...now.filter(each => heldOf(each.key) !== null), { key, items }]);
            hold(key, words, { verdict: items.length === 1 ? '1 update' : `${items.length} updates`, itemKey: '', by: 'Updates' }, run);
          }} />}
        {tab === 'week' && growth !== null && <GrowthPage today={today} medal={growth.medal} onMedal={medal => setGrowth({ medal })} back="Back to Week" onBack={() => setGrowth(null)}
          onShow={openTarget} />}
        {tab === 'week' && growth === null && <WeekCard today={today} recap={recap} onGrowth={() => setGrowth({ medal: null })} onOpen={openTarget}
          onReport={week => hold(`${WEEK_HOLD}${week}`,
          { pending: 'Starting the report', done: 'Report started', icon: FileText, tone: 'link' }, { verdict: 'Weekly report', itemKey: week, by: 'Week' },
          async () => { await window.bridge.writeReport('week', week); })} />}
      </div>
      </div>
      {update !== null && <StartItemDialog itemRef={update.key} title={update.title} onCancel={() => setUpdate(null)} onStart={choice => {
        setUpdate(null);
        hold(`${UPDATE_START}${update.key}`, { pending: 'Starting task', done: 'Task started', icon: Bot, tone: 'link' },
          { verdict: update.title, itemKey: update.reference ?? update.key, by: 'Updates' }, () => today.start(update.key, choice, true));
      }} />}
      {sheet && <PicksSheet onClose={() => setSheet(false)} onChanged={today.reload} />}
    </section>
  );
}

/** A card's verdict line for its rows: the question or result as the notice says it, or the agenda item's title. */
function cardVerdict(card: QueueCard): string {
  if (isAgendaCard(card)) return card.entry.item.title;
  if (isSlackCard(card)) return slackVerdict(card.slack);
  if (isCloseCard(card)) return closeVerb(card.close);
  if (!('notice' in card)) return card.task.title;
  const { notice } = card;
  return notice.kind === 'QUESTION' || notice.kind === 'APPROVAL' ? plainLine(notice.message.split('\n')[0]) || notice.title : notice.pullRequestTitle ?? notice.title;
}

/** A card about a notice, not a running task. */
type NoticeItem = Extract<QueueCard, { notice: AppNotice }>;

const cardBy = (notice: AppNotice): string => [notice.title, notice.repository].filter(part => part !== '').join(' · ');

/** A part of a card, such as one of its comments, holds its own action. */
type OnPart = (card: string, about: HoldSubject) => (name: string) => PartHold;

/** Between a card and its thread that is open, in what Home is asked about. */
const OPEN_THREAD = ':thread:';

/** What an action on a card answered, as its row says it. */
const holdSubject = (card: NoticeItem, refs: RefItem[]): HoldSubject => ({
  verdict: cardVerdict(card), by: cardBy(card.notice), refs, event: card.event,
  itemKey: refs.find(ref => ref.kind === 'pr')?.key ?? card.notice.repository.slice(card.notice.repository.lastIndexOf('/') + 1),
});

/** What a held action's card shows in place of its footer. */
const holdingOf = (held: Held | null, now: number, label: string, onUndo: () => void): Holding | undefined =>
  held === null ? undefined : { label, left: undoSeconds(held, now), onUndo };

/** How much of an action's five seconds is left, as a ring that empties. */
function HoldRing({ left }: { left: number }) {
  return (
    <svg className="upfront__ring" width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <circle cx="8" cy="8" r="6" pathLength="1" />
      <circle className="upfront__ring-left" cx="8" cy="8" r="6" pathLength="1" strokeDasharray={`${left * 1000 / HOLD_MS} 1`} transform="rotate(-90 8 8)" />
    </svg>
  );
}

/** Decide with nothing left: where the next things are, and the way there. */
function CaughtUp({ openPicks, onTab }: { openPicks: number; onTab: (tab: UpFrontTab) => void }) {
  return (
    <article className="upfront-pick is-sheet home-caught" aria-label="All caught up">
      <CardHead kind={{ label: 'All caught up', icon: Check, tone: 'good' }} />
      <p>{openPicks > 0 ? `${openPicks} ${openPicks === 1 ? 'pick remains' : 'picks remain'} for today.` : 'No decisions or picks left for today.'}</p>
      <div className="upfront-pick__foot">
        <Button size="sm" type="button" className="upfront-button is-primary" onClick={() => onTab('today')}>Go to Today</Button>
        <Button variant="ghost" size="sm" type="button" onClick={() => onTab('updates')}>View updates</Button>
      </div>
    </article>
  );
}

/** Decide: the open decision. */
function Decide({ queue, now, settling, failedOf, acting, onHold, onPart, onHoldItem, today, attention, openPicks, onTab }: {
  queue: QueueCard[];
  now: number;
  settling: boolean;
  /** Why a card's last action failed. */
  failedOf: (key: string) => string | undefined;
  /** A card's own action while it waits or runs. */
  acting: (key: string) => Acting | undefined;
  onHold: (card: NoticeItem, refs: RefItem[]) => HoldScope['hold'];
  onPart: OnPart;
  onHoldItem: ReturnType<typeof useHolds>['hold'];
  today: TodayAgenda;
  attention: readonly AttentionItem[];
  openPicks: number;
  onTab: (tab: UpFrontTab) => void;
}) {
  const [first] = queue;
  if (first === undefined) {
    return settling ? <div className="upfront-note" role="status"><Check size={14} aria-hidden="true" />All decided. Today is next.</div>
      : <CaughtUp openPicks={openPicks} onTab={onTab} />;
  }
  if (isCloseCard(first)) return <CloseDecideCard key={first.key} work={first.close} />;
  if (isAgendaCard(first)) {
    return <QueueItemCard key={`${workKey(first)}:${first.key}`} card={first} today={today} now={now} hold={onHoldItem} onPart={onPart} failed={failedOf(first.key)} acting={acting(first.key)}
      attention={attention} />;
  }
  if (isSlackCard(first)) {
    const link = first.slack.posts[0]?.permalink;
    const opens = link === undefined ? [] : [
      { id: 'open', label: 'Open in Slack', icon: <ArrowUpRight size={14} aria-hidden="true" />, hint: 'in the browser', run: () => { void window.bridge.openInAppBrowser(link); } },
      { id: 'copy', label: 'Copy link', icon: <Link size={14} aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(link); } },
    ];
    return <SlackDecideCard key={first.key} card={first.slack} now={now} hold={onHoldItem} failed={failedOf(first.key)} acting={acting(first.key)}
      more={own => own.length + opens.length === 0 ? null : <MoreMenu options={[...opens, ...own]} />} />;
  }
  return 'notice' in first ? <DecisionCard key={`${workKey(first)}:${first.key}`} card={first} today={today} onHold={onHold} onPart={onPart} failed={failedOf(first.key)}
    acting={acting(first.key)} /> : null;
}

/** The next decision, one bordered row above the card: what it is, its title, where it stands, and a click steps to it. */
function UpNext({ card, position, onClick }: { card: NoticeItem | AgendaCard | SlackQueueCard | CloseQueueCard; position: string | null; onClick: () => void }) {
  const kind = peekKind(card);
  const Icon = kind.icon;
  return (
    <button type="button" className="upfront-next" title={`Go to the next one: ${cardVerdict(card)}`} onClick={onClick}>
      <span className="upfront-next__label">Up next</span>
      <span className="upfront-next__kind"><Icon size={14} aria-hidden="true" />{kind.label}</span>
      <span className="upfront-next__title">{cardVerdict(card)}</span>
      {'notice' in card && card.notice.expiresAt !== undefined && <DeadlineTimer expiresAt={card.notice.expiresAt} />}
      {position !== null && <span className="upfront-next__position">{position}</span>}
      <ArrowRight size={16} className="upfront-next__arrow" aria-hidden="true" />
    </button>
  );
}

/** The next decision's kind, as its card names it. */
function peekKind(card: NoticeItem | AgendaCard | SlackQueueCard | CloseQueueCard): CardKind {
  if (isCloseCard(card)) return card.close.closing?.stage === 'FAILED' ? { label: 'Close failed', icon: CircleX } : { label: 'Ready to close', icon: CircleCheck };
  if (isAgendaCard(card)) {
    const { label, icon } = queueKind(card);
    return { label, icon };
  }
  if (isSlackCard(card)) return slackKind(card.slack);
  const { notice } = card;
  const group = decideGroup(card);
  return notice.kind === 'FAILURE' ? { label: noticeLabel(notice), icon: TriangleAlert } : notice.kind === 'QUESTION' ? { label: 'Question', icon: MessageCircleQuestion }
    : notice.kind === 'APPROVAL' ? { label: 'Approval', icon: ShieldAlert } : group === 'fyi' ? { label: 'FYI', icon: Info }
      : group === 'results' ? notice.reviewId === null ? { label: 'Work delivered', icon: PackageCheck } : { label: 'Review finished', icon: FileSearch }
        : group === 'next' ? { label: 'Next step', icon: CircleArrowRight } : { label: noticeLabel(notice), icon: CirclePause };
}

/** The open decision: the Assistant's own card for it, inside the window's hold, with what it links to under its verdict. */
function DecisionCard({ card, today, onHold, onPart, failed, acting }: {
  card: NoticeItem & QueueCard;
  today: TodayAgenda;
  onHold: (card: NoticeItem, refs: RefItem[]) => HoldScope['hold'];
  onPart: OnPart;
  failed?: string;
  acting?: Acting;
}) {
  const { notice } = card;
  const linked = card.event && pullTarget(card.event);
  const refs = noticeRefs(linked && !notice.pullRequest ? { ...notice, pullRequest: `${linked.repo}#${linked.number}` } : notice);
  const pull = refs.find(ref => ref.kind === 'pr');
  const pullKey = pull?.target.repo != null && pull.target.number !== null ? `${pull.target.repo}#${pull.target.number}` : undefined;
  const onScreen = pullKey === undefined ? `task:${notice.taskId}` : `pr:${pullKey.toLowerCase()}`;
  const pullRef = pullKey === undefined ? undefined : `pr:${notice.workspaceId ? `${notice.workspaceId}:` : ''}${pullKey}`;
  const reviewId = card.lane !== undefined ? notice.reviewId : null;
  const { viewer } = useAsk();
  const ask = useCardAsk({ id: card.key, itemRef: onScreen, visible: notice.id,
    // A task's pull request is the user's own; a review's may be anyone's, as its digest says.
    agents: cardAgents(onScreen, notice.reviewId === null || card.digest?.pull?.mine === true),
    // The whole review has no revisions, so the number sent is not checked.
    reviewer: reviewId === null ? undefined
      : words => window.bridge.askAgentReview(reviewId, null, 1, words, `review-ask:${crypto.randomUUID()}`).then(() => true, () => false),
    about: { label: pull?.target.number != null ? `#${pull.target.number}` : notice.kind === 'QUESTION' ? 'this question' : notice.kind === 'APPROVAL' ? 'this approval' : 'this task',
      tip: [pull?.key ?? notice.repository.slice(notice.repository.lastIndexOf('/') + 1), notice.pullRequestTitle ?? notice.title].join(' · ') } });
  const hold = onHold(card, refs);
  const open = () => HOST.openNotice(notice.id);
  const { event } = card;
  const scope: HoldScope = {
    hold, part: onPart(card.key, holdSubject(card, refs)), fyi: card.lane === 'fyi', failed, acting,
    pullFacts: pull === undefined || pullKey === undefined ? undefined
      : <ItemFacts target={pull.target} text={pullKey} viewer={viewer?.login} onOpen={() => openRef(pull)} />,
    holdButton: <QueueHold itemRef={`notice:${notice.id}`} pullRef={pullRef} canPush={pullRef !== undefined} checks={null} today={today} hold={hold}
      buttonClass="assistant-button" />,
    ask,
    timeline: event === undefined ? undefined : (now, request) => <DecisionTimeline selected={event} events={eventsOf(card)} messages={ask.messages}
      now={now} request={request} talking={ask.active} />,
    point: { kind: 'card', ref: onScreen, label: notice.pullRequestTitle ?? notice.title }, merged: card.merged,
  };
  return (
    <HoldContext.Provider value={scope}><PullParts target={pull?.target ?? null}>
      {card.lane !== undefined ? <ResultCard notice={notice} lane={card.lane} digest={card.digest} host={HOST} />
        : notice.id.startsWith(APPROVAL_NOTICE) ? <ApprovalCard notice={notice} conversation={null} onAnswered={() => {}} onOpen={open} />
          : <NoticeCard notice={notice} digest={card.digest} onOpen={open} onClear={() => void window.bridge.removeAppNotice(notice.id, true)} />}
    </PullParts></HoldContext.Provider>
  );
}

/** An action that ran, in the past tense, fading after a while, or still running once its hold ended; a click opens what it answered. */
function HeldRow({ held, onToggle }: { held: Held; onToggle: () => void }) {
  const waiting = held.phase === 'running';
  const failed = held.phase === 'failed';
  const Icon = waiting ? Clock : held.icon;
  // Returning to the tab resumes the row's animation at its current age.
  const style = useMemo(() => ({
    '--linger-ms': `${LINGER_MS}ms`,
    '--linger-delay': `${held.doneAt === null ? 0 : -Math.max(0, Date.now() - held.doneAt)}ms`,
  }) as CSSProperties, [held.doneAt]);
  return (
    <div className={`upfront-held${waiting ? ' is-running' : ' is-sent'}${held.open ? ' is-open' : ''}${failed ? ' is-failed' : ''}`} role="status" style={style}>
      <button type="button" className="upfront-held__row" disabled={waiting} onClick={onToggle} aria-expanded={waiting ? undefined : held.open}
        title={waiting ? undefined : held.open ? 'Fold' : 'See what you chose and what it links to'}>
        <Icon size={14} className={`upfront-held__icon${failed ? ' is-danger' : waiting ? '' : ` is-${held.tone ?? 'success'}`}`} aria-hidden="true" />
        <span className="upfront-held__outcome" title={failed ? held.error ?? undefined : waiting ? held.pending : held.done}>
          {failed ? held.stopped === true ? held.error : `Couldn’t finish: ${held.pending.replace(/…$/, '')}` : waiting ? held.pending : held.done}
        </span>
        <span className="upfront-held__verdict">{held.verdict}</span>
        <span className="upfront-held__key">{held.itemKey}</span>
        <span className="upfront__spacer" />
        {!waiting && <>
          <span className="upfront-held__when">just now</span>
          {held.open ? <ChevronUp size={14} className="upfront-held__chevron" aria-hidden="true" /> : <ChevronDown size={14} className="upfront-held__chevron" aria-hidden="true" />}
          {!held.open && <span className="upfront-held__bar is-linger" aria-hidden="true"><span /></span>}
        </>}
      </button>
      {held.open && <HeldDetail verdict={held.verdict} options={held.options} chosen={held.chosen} recommended={held.recommended}
        by={[failed ? held.error || 'Action failed' : held.done, held.by].join(' · ')} refs={held.refs ?? []} />}
    </div>
  );
}

/** What an action answered: the question, the options with the one chosen, who asked, and what it links to. */
function HeldDetail({ verdict, options, chosen, recommended, by, refs, children }: {
  verdict: string; options?: string[]; chosen?: number; recommended?: number; by: string; refs: RefItem[]; children?: ReactNode;
}) {
  return (
    <div className="upfront-detail">
      <span className="upfront-detail__question">{verdict}</span>
      {options !== undefined && options.length > 0 && (
        <div className="upfront-detail__options">
          {options.map((option, index) => (
            <div key={option} className={`upfront-detail__option${index === chosen ? ' is-chosen' : ''}`}>
              {index === chosen ? <Check size={14} aria-hidden="true" /> : <span className="upfront-detail__dot" aria-hidden="true" />}
              <span>{option}</span>
              <span className="upfront__spacer" />
              <span className="upfront-detail__tag">{[index === chosen ? 'your choice' : '', index === recommended ? 'recommended' : ''].filter(Boolean).join(' · ')}</span>
            </div>
          ))}
        </div>
      )}
      <span className="upfront-detail__by">{by}</span>
      <RefChips refs={refs} onOpen={openRef} />
      {children}
    </div>
  );
}

/** Brings back a card Shifting took off Home as no longer needed, and stops checking it. */
function AskAnyway({ card }: { card: string }) {
  const { busy, error, run } = useAsyncAction();
  return <div>
    <Button variant="outline" size="sm" type="button" className="upfront-button" disabled={busy} title="Put this question back in Decide" onClick={() => void run(async () => {
      if (!(await window.bridge.askAnyway(card)).shown) throw new Error('Its task has moved on, so there is nothing left to answer.');
      window.dispatchEvent(new Event(DECISIONS_EVENT));
    })}><RotateCcw size={14} aria-hidden="true" />Ask me anyway</Button>
    {error !== null && <p className="upfront-detail__by" role="alert">{error}</p>}
  </div>;
}

/** A new decision while Today is open: it waits ten seconds before Decide takes over, or the user stays or goes now. */
function BackBanner({ back, verdict, now, onStay, onGo }: {
  back: NonNullable<WindowState['back']>; verdict: string; now: number; onStay: () => void; onGo: () => void;
}) {
  const left = back.paused ? BACK_MS : Math.max(0, BACK_MS - (now - back.at));
  return (
    <div className="upfront-back" role="status">
      <Scale size={16} className="upfront-back__icon" aria-hidden="true" />
      <span className="upfront-back__lead">New decision waiting</span>
      <span className="upfront-back__verdict" title={verdict}>{verdict}</span>
      <span className="upfront-back__note">{back.paused ? 'paused while you ask' : `back to Decide in ${Math.ceil(left / 1000)}s`}</span>
      <Button variant="outline" size="sm" type="button" className="upfront-button" title="Stay on Today. The decision waits in Decide." onClick={onStay}>Stay here</Button>
      <Button size="sm" type="button" className="upfront-button is-primary" onClick={onGo}>Go now</Button>
      <span className="upfront-back__bar" aria-hidden="true"><span style={{ width: `${(left / BACK_MS * 100).toFixed(1)}%` }} className={back.paused ? 'is-paused' : undefined} /></span>
    </div>
  );
}

/** What a card's change does and why, as its read put it; a read without that says what is happening instead. */
const aboutOf = (read: EventReadDto | undefined): string => read?.intent || read?.happening || '';

/** Not interested on a queue card: unlike a pick's Less like this, it teaches nothing, since someone else may still wait on it. */
const NOT_INTERESTED: HoldWords = { pending: 'Not interested', done: 'Not interested', icon: CircleMinus, tone: 'muted' };

const PICK_WORDS: Record<'done' | 'tomorrow' | 'less', HoldWords> = {
  done: { pending: 'Marking done', done: 'Done', icon: Check, tone: 'success' },
  tomorrow: { pending: 'Setting aside', done: 'Tomorrow', icon: AlarmClock, tone: 'muted' },
  less: { pending: 'Fewer like this', done: 'Less like this', icon: CircleMinus, tone: 'muted' },
};

/**
 * The pick Today shows as its card: the one whose action waits out its hold, else the one the user chose, else the first nothing works on.
 * A pick under way, such as its review, steps behind the next so the card is always something to do; it leads again once the work ends.
 */
export function todayHead(open: AgendaItemDto[], held: (item: AgendaItemDto) => boolean, chosen: string | null,
  busy: (item: AgendaItemDto) => boolean): AgendaItemDto | undefined {
  return open.find(held) ?? open.find(item => item.ref === chosen) ?? open.find(item => !busy(item)) ?? open[0];
}

/**
 * The day's picks still open, and how many the user handled: every one answered, Tomorrow and Less like this too, and every open one an
 * agent runs, since starting it was the user's decision as well.
 */
export function todayProgress(picks: AgendaItemDto[], ran: (key: string) => boolean, busy: (item: AgendaItemDto) => boolean):
  { open: AgendaItemDto[]; handled: number; running: number } {
  const open = picks.filter(item => item.status === 'open' && !ran(`pick:${item.ref}`));
  const running = open.filter(busy).length;
  return { open, handled: picks.length - open.length + running, running };
}

const TODAY: CardKind = { label: 'Today', icon: Sun };

/** Today as one card: the head pick (held in place while its action waits out its hold), the day's line, the next picks as numbered rows, and
 * the day's wrap-up once nothing is left. */
function Today({ today, picks, tasks, holds, now, hold, undo, toggle, heldOf, ran, recap, rate, work, date, quiet, onWeek, onDecide, onPlan }: {
  today: TodayAgenda;
  picks: AgendaItemDto[];
  tasks: RunningTask[];
  holds: Held[];
  now: number;
  hold: ReturnType<typeof useHolds>['hold'];
  undo: (key: string) => void;
  toggle: (key: string) => void;
  heldOf: (key: string) => Held | null;
  ran: (key: string) => boolean;
  recap: RecapDto | null;
  rate: (worth: boolean | null) => void;
  work: WorkItem[];
  date: string;
  /** Nothing waits in Decide either. */
  quiet: boolean;
  onWeek: () => void;
  onDecide: () => void;
  /** Opens how picks are chosen. */
  onPlan: () => void;
}) {
  const [headRef, setHeadRef] = useState<string | null>(null);
  const busy = (item: AgendaItemDto) => pullTask(tasks, item.target)?.status === 'RUNNING';
  const { open, running } = todayProgress(picks, ran, busy);
  // A task waiting on the user keeps its pick in front.
  const head = todayHead(open, item => heldOf(`pick:${item.ref}`) !== null, headRef, busy);
  const ordered = head === undefined ? [] : [head, ...open.filter(item => item !== head)];
  const [shown] = shownHolds(holds, now).sort((left, right) => (right.doneAt ?? right.at) - (left.doneAt ?? left.at));
  // Open picks are numbered after every closed one.
  const closed = picks.length - open.length;
  const done = picks.filter(item => item.status === 'done').length;
  const tomorrow = picks.filter(item => item.status === 'tomorrow').length;
  const cardHead = (back?: ReactNode, rule?: ReactNode) => (
    <CardHead kind={TODAY} lead={<span className="home-today__date">{date}</span>} meta={back ?? <>
      {running > 0 && <span className="home-today__running"><span className="assistant-state__spin"><LoaderCircle size={14} aria-hidden="true" /></span>{running} running</span>}
      <Button variant="ghost" size="sm" type="button" aria-haspopup="dialog" title="Choose how picks are selected, pinned or muted" onClick={onPlan}>Customize picks</Button>
    </>}>
      {rule}
    </CardHead>
  );
  const heldRow = shown !== undefined && <HeldRow key={shown.key} held={shown} onToggle={() => toggle(shown.key)} />;
  if (head !== undefined) {
    const held = heldOf(`pick:${head.ref}`);
    return (
      <PickHead key={head.ref} item={head} number={closed + 1} today={today} hold={hold} cardHead={cardHead} heldRow={heldRow}
        holding={holdingOf(held, now, `${held?.pending ?? ''} · ${head.title}`, () => undo(`pick:${head.ref}`))}
        day={today.agenda?.calendar != null && <DayLine calendar={today.agenda.calendar} picks={open.length} now={new Date(now)} />}>
        {ordered.length > 1 && (
          <div className="home-today__rows" role="group" aria-label="Next today">
            {ordered.slice(1).map((item, index) => {
              const task = pullTask(tasks, item.target);
              return <PickRow key={item.ref} item={item} number={closed + index + 2} state={task === undefined ? undefined : workState(task)} onHead={() => setHeadRef(item.ref)} />;
            })}
          </div>
        )}
        <DoneFold date={date} picks={picks.filter(item => item.status === 'done')} />
      </PickHead>
    );
  }
  return (
    <article className="home-today" aria-label="Today">
      {cardHead()}
      <div className="home-today__body">
        {heldRow}
        {picks.length === 0 ? (
          <div className="upfront-quiet">
            <span className="upfront-quiet__title">No picks for today</span>
            {quiet ? <Button variant="outline" size="sm" type="button" onClick={onWeek}>See this week</Button>
              : <Button size="sm" type="button" onClick={onDecide}>View pending decisions</Button>}
          </div>
        ) : shown === undefined && <>
          <div className="upfront-caught" role="status">
            <span className="upfront-caught__tile" aria-hidden="true"><Check size={14} /></span>
            <span className="upfront-caught__title">All caught up</span>
            <span className="upfront-caught__facts">{[done > 0 ? `${done} finished` : '', tomorrow > 0 ? `${tomorrow} tomorrow` : ''].filter(Boolean).join(' · ')}</span>
          </div>
          {recap?.day != null && <DayRecap day={recap.day} today={today} work={work} onRate={rate} onOpen={openTarget} stories={recap.stories} />}
        </>}
      </div>
    </article>
  );
}

const pickTitle = (item: AgendaItemDto) => item.title;

/** A pick's key without its owner, "repo#34", as rows show it; a key with no number stays whole. */
const pickShort = (item: AgendaItemDto, key: string): string => item.target.repo !== null && item.target.number !== null ? repoKey(item.target.repo, item.target.number) : key;

/** What the composer's About tag says of an item: its number, or its whole key when it has none. */
const aboutItem = (item: AgendaItemDto, key: string) =>
  ({ label: item.target.number === null ? key : `#${item.target.number}`, tip: `${key} · ${item.title}` });

/** Today's finished picks, folded at the card's end. */
function DoneFold({ date, picks }: { date: string; picks: AgendaItemDto[] }) {
  return (
    <Fold item={`today:${date}`} name="done" label="Done" count={picks.length}>
      {() => <ul className="home-today__done-list">{picks.map(item => (
        <li key={item.ref}><Check size={14} aria-hidden="true" /><ItemKey target={item.target} text={pickKey(item.target, 'global', item.where)} /><span>{item.title}</span></li>
      ))}</ul>}
    </Fold>
  );
}

/**
 * The pick at the head of Today, as the card: the day's line, then the pick with its number, state and key, why now, and its long parts
 * folded; then its step, held five seconds like every action here, and the rest of the day under it.
 */
function PickHead({ item, number, today, hold, holding, cardHead, heldRow, day, children }: {
  item: AgendaItemDto;
  /** Its place in the day, counting what is done. */
  number: number;
  today: TodayAgenda;
  hold: ReturnType<typeof useHolds>['hold'];
  /** The pick's action while it waits out its hold, in place of the footer. */
  holding?: Holding;
  /** The card's header, with Back while the user asks, and the pick's rule. */
  cardHead: (back?: ReactNode, rule?: ReactNode) => ReactNode;
  /** The pick an action just left, with its Undo. */
  heldRow: ReactNode;
  /** The day's line. */
  day: ReactNode;
  /** The next picks, and what is done. */
  children: ReactNode;
}) {
  const key = pickKey(item.target, 'global', item.where);
  const step = usePickStep(item, key, openTarget, today.start, today.agenda?.generatedAt);
  // A read that needs the user says why in place of the pick's own line.
  const read = today.agenda?.reads[item.ref];
  const running = step.rerunning ? 'Its checks are rerunning.' : item.running ?? null;
  const why = read?.why ?? item.why;
  const refs = pickRefs(item, key);
  const subject = { verdict: pickTitle(item), itemKey: pickShort(item, key), by: [REASONS[item.reason].label, item.size === null ? null : `size ${item.size}`, key].filter(Boolean).join(' · '), refs };
  const held = (words: HoldWords, run: () => Promise<void>) => hold(`pick:${item.ref}`, words, subject, run);
  const { viewer } = useAsk();
  const ask = useCardAsk({ id: `pick:${item.ref}`, itemRef: item.ref, visible: `pick:${item.ref}`,
    agents: cardAgents(item.ref, item.author != null && item.author.toLowerCase() === viewer?.login.toLowerCase()), about: aboutItem(item, key) });
  const primary = () => {
    if (step.opens) { step.run(); return; }
    // A started review keeps its pick: it waits behind the next one while the review runs, then leads again to open what it found.
    step.begin(run => held({ pending: step.reviews ? 'Starting review' : step.reruns ? 'Rerunning checks' : 'Starting', done: step.reviews ? 'Review started' : step.reruns ? 'Checks rerun' : 'Started',
      icon: step.icon, tone: 'link', returns: step.reviews }, run));
  };
  const state = step.working ? <StatePill text={step.state} spinning /> : running !== null && <span title={running}><StatePill text="Running" tone="accent" spinning /></span>;
  const pull = item.target.kind === 'PULL';
  const { activity } = useStoredActivity(item.target, pull, undefined);
  return (
    <article className={`home-today${ask.active ? ' is-asking' : ''}`} aria-label="Today">
      {step.dialog}
      {cardHead(ask.active ? ask.back : undefined, <RuleSource history={pickHistory(item, read)} />)}
      {heldRow}
      {!ask.active && day}
      {step.refusal !== null && <FailTile why={step.refusal} onRetry={primary} />}
      <div className="home-today__pick" role="group" aria-label={item.title}>
        <div className="home-today__lead">
          <span className="home-today__lead-number">{number}</span>
          <ItemLine target={item.target} text={key} onOpen={() => openTarget(item.target)} />
        </div>
        <h2 className="home-today__title"><button type="button" className="pick-open" title={`${key} · Open it here`} onClick={() => openTarget(item.target)}>{item.title}</button></h2>
        {pull && <PullFacts target={item.target} comments={activity.filter(saysSomething).length} />}
        {why !== '' && <p className="home-today__why">{why}</p>}
        {(state !== false || item.note != null) && <div className="home-today__state">{state}{item.note != null && <PickNote note={item.note} />}</div>}
      </div>
      {ask.active ? <div className="home-today__talk">{ask.thread}</div> : <>
        {pull ? <PullFolds item={item.ref} target={item.target} talk={ask.talk} />
          : <>{item.target.kind === 'JIRA' && <TicketFolds item={item.ref} target={item.target} />}{ask.line}</>}
      </>}
      {holding !== undefined ? <HoldStatus {...holding} /> : (
        <footer className="home-today__foot">
          <Button size="sm" type="button" disabled={step.starting || step.rerunning} title={step.title} onClick={primary}>{step.label}</Button>
          <Button variant="ghost" size="sm" type="button" title="Set aside until tomorrow" onClick={() => held(PICK_WORDS.tomorrow, async () => today.mark(item.ref, 'TOMORROW'))}>
            Tomorrow
          </Button>
          <span className="upfront__spacer" />
          <MoreMenu options={[
            { id: 'done', label: 'Done', icon: <Check size={14} aria-hidden="true" />, hint: 'leaves today',
              run: () => held(PICK_WORDS.done, async () => today.mark(item.ref, 'DONE')) },
            { id: 'less', label: 'Less like this', icon: <CircleMinus size={14} aria-hidden="true" />, hint: 'fewer like it',
              run: () => held(PICK_WORDS.less, async () => today.mark(item.ref, 'LESS')) },
          ]} />
          {!step.opens && (
            <Button variant="ghost" size="sm" type="button" title={`Open ${key}`} onClick={() => openTarget(item.target)}>Open<ArrowUpRight size={14} aria-hidden="true" /></Button>
          )}
        </footer>
      )}
      {!ask.active && <div className="home-today__body">{children}</div>}
    </article>
  );
}

/** An open pick after the head, as a numbered row with why it is here, or what works on it; a click makes it the head. */
function PickRow({ item, number, state, onHead }: { item: AgendaItemDto; number: number; state?: string; onHead: () => void }) {
  const key = pickKey(item.target, 'global', item.where);
  return (
    <button type="button" className="home-today__row" title={`${item.title} · ${key}`} onClick={onHead}>
      <span className="home-today__number">{number}</span>
      <ItemState target={item.target} withWord={false} />
      <span className="home-today__said">
        <span className="home-today__row-title"><ItemKey target={item.target} text={key} />{item.title}</span>
        {item.why !== '' && <span className="home-today__row-why">{item.why}</span>}
      </span>
      {state !== undefined && <StatePill text={state} spinning />}
    </button>
  );
}

/**
 * An agenda item's kind: what a person waits for, an issue or ticket assigned to the user, or the step the user's own pull request needs;
 * its icon and tone mark the card's ask, amber while it waits on the user.
 */
function queueKind(card: AgendaCard, drafted = false): { label: string; icon: LucideIcon; tone: DecisionAsk['tone'] } {
  const { item } = card.entry;
  if (card.fyi) return { label: 'FYI', icon: Info, tone: 'muted' };
  if (item.action === 'start') return { label: 'Assigned to you', icon: item.target.kind === 'JIRA' ? SquareKanban : CircleDot, tone: 'needs' };
  if (card.group === 'people') {
    return item.action === 'review' ? { label: 'Review request', icon: Eye, tone: 'needs' } : item.action === 're_review' ? { label: 'Review again', icon: RotateCcw, tone: 'needs' }
      : { label: drafted ? 'Reply' : 'Mention', icon: AtSign, tone: 'needs' };
  }
  return item.action === 'rerun' ? { label: 'Check failed', icon: CircleX, tone: 'bad' } : item.action === 'merge' ? { label: 'Ready to merge', icon: GitMerge, tone: 'good' }
    : item.action === 'mark_ready' ? { label: 'Draft ready', icon: GitPullRequestDraft, tone: 'muted' }
      : item.reason === 'asked' ? { label: 'Changes requested', icon: FileDiff, tone: 'needs' } : { label: 'Your PR', icon: GitPullRequest, tone: 'needs' };
}

/** Why a step of the user's own pull request is a chore, and how it can leave their hands. */
const CHORE_WHY: Partial<Record<AgendaItemDto['action'], string>> = {
  rerun: 'Rerun the checks, or let Fix hand the cause to the pull request’s task; the Hand off chores rule does that once you activate it.',
  open: 'Fix hands the rebase to the pull request’s task; the Hand off chores rule does that once you activate it.',
  merge: 'Merge it, or let the Merge when ready rule do it once you activate it.',
  mark_ready: 'Mark it ready for review.',
};

/** A step that brings the user no gain, said on hover. */
function ChoreMark({ action }: { action: AgendaItemDto['action'] }) {
  return <span className="upfront-chore" title={`A chore: it brings you no gain. ${CHORE_WHY[action] ?? ''}`.trim()}>Chore</span>;
}

/**
 * What Read what people ask made of a queue item, once it read the item's newest activity: what happened, why it needs the user, and the
 * reply it drafted. People's asks and the user's own pull requests come to the queue by themselves, so an item it never read names no rule.
 */
export function queueHistory(read: EventReadDto | undefined, why: string, drafted: boolean): RuleHistory | null {
  if (read === undefined) return null;
  return { rule: 'Read what people ask', level: 'Suggest', steps: [
    { label: 'What happened', text: read.happening || why },
    ...read.why === '' ? [] : [{ label: 'Why' as const, text: read.why }],
    ...drafted ? [{ label: 'What it did' as const, text: 'Drafted the reply below for you to edit and send' }] : [],
    { label: 'Your answer', text: 'Waiting for you' },
  ] };
}

/** One way an item can come back, as Later offers it. */
type HoldChoice = { id: HoldUntil; label: string; icon: ReactNode; hint: string; until: string; time?: string };

const minutesOf = (clock: string): number => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5));

/**
 * When an item can come back: tomorrow, after a push to its pull request, when failing or running checks pass, or after a calendar event.
 */
export function holdChoices(canPush: boolean, checks: string | null, calendar: AgendaCalendarDto | null, now: number): HoldChoice[] {
  const choices: HoldChoice[] = [{ id: 'tomorrow', label: 'Tomorrow', icon: <Sun />, hint: 'next morning', until: 'tomorrow' }];
  if (canPush) choices.push({ id: 'push', label: 'Next push', icon: <GitPullRequest />, hint: 'new commits', until: 'the next push' });
  if (checks !== null && checks !== 'passing') choices.push({ id: 'checks', label: 'Checks pass', icon: <Check />, hint: checks === 'failing' ? 'failing now' : 'running now', until: 'checks pass' });
  const at = new Date(now);
  const minutes = at.getHours() * 60 + at.getMinutes();
  const busy = calendar?.state === 'used' ? calendar.busy.find(block => minutesOf(block.from) <= minutes && minutes < minutesOf(block.to)) : undefined;
  if (busy !== undefined) {
    at.setHours(Number(busy.to.slice(0, 2)), Number(busy.to.slice(3, 5)), 0, 0);
    choices.push({ id: 'time', label: `After ${busy.to}`, icon: <Clock />, hint: 'this event ends', until: busy.to, time: at.toISOString() });
  }
  return choices;
}

function QueueHold({ itemRef, pullRef, canPush, checks, today, hold, buttonClass = 'upfront-button' }: {
  itemRef: string;
  pullRef?: string;
  canPush: boolean;
  checks: string | null;
  today: TodayAgenda;
  hold: HoldScope['hold'];
  buttonClass?: string;
}) {
  const [menu, setMenu] = useState<DOMRect | null>(null);
  const holdFor = (choice: HoldChoice) => {
    setMenu(null);
    hold({ pending: `Setting aside until ${choice.until}`, done: `Set aside until ${choice.until}`, icon: AlarmClock, tone: 'muted', returns: true },
      () => today.hold(itemRef, choice.id, choice.time, pullRef));
  };
  return <>
    <Button variant="ghost" size="sm" type="button" className={buttonClass} aria-haspopup="menu" aria-expanded={menu !== null} title="Set it aside, and choose when it comes back"
      onClick={event => setMenu(event.currentTarget.getBoundingClientRect())}>
      <AlarmClock size={14} aria-hidden="true" />Later
    </Button>
    {menu !== null && <ChoiceMenu anchor={menu} label="Show again" options={holdChoices(canPush, checks, today.agenda?.calendar ?? null, Date.now())}
      hint={choice => choice.hint} onPick={holdFor} onClose={() => setMenu(null)} />}
  </>;
}

/** What an agenda card is about, as its icon and its name: a pull request or its draft, an issue, a ticket, a work item or a task. */
function markOf(target: AgendaTargetDto, action: AgendaItemDto['action']): { icon: LucideIcon; label: string } {
  switch (target.kind) {
    case 'PULL': return action === 'mark_ready' ? { icon: GitPullRequestDraft, label: 'Draft pull request' } : { icon: GitPullRequest, label: 'Pull request' };
    case 'ISSUE': return { icon: CircleDot, label: 'Issue' };
    case 'JIRA': return { icon: SquareKanban, label: 'Jira ticket' };
    case 'WORK': return { icon: ListTodo, label: 'Work item' };
    default: return { icon: ListChecks, label: 'Task' };
  }
}

/** Got it on an FYI card: out until something newer happens on it. */
const GOT_IT: HoldWords = { pending: 'Marking read', done: 'Got it', icon: Check, tone: 'muted' };

/**
 * A person's ask, or the user's own pull request, at the head of Decide, as a decision card: what it is about and the ask in its head, the
 * AI summary and its long parts, then its activity, which ends in the request itself, amber while it waits, with the request's own content
 * and the answer: a field for the words an agent's step takes, or the reply drafted for it, over the buttons. Each action waits five seconds
 * with Undo, as every action here does.
 */
function QueueItemCard({ card, today, now, hold, onPart, failed, acting, attention }: {
  card: AgendaCard & QueueCard;
  today: TodayAgenda;
  now: number;
  hold: ReturnType<typeof useHolds>['hold'];
  onPart: OnPart;
  /** Why its last action failed, which brought it back. */
  failed?: string;
  /** Its own action while it waits or runs. */
  acting?: Acting;
  attention: readonly AttentionItem[];
}) {
  const { item, checks, fixable } = card.entry;
  // The bar can point at the card, which is about its item.
  const sheet = useRef<HTMLDivElement>(null);
  usePointTarget(sheet, { kind: 'card', ref: item.ref, label: item.title });
  const answer = useAnswer(`${card.key}:${item.at ?? ''}`);
  const key = pickKey(item.target, 'global', item.where);
  const step = usePickStep(item, key, openTarget, today.start);
  const read = today.agenda?.reads[item.ref];
  const { repo, number } = item.target;
  const route = item.target.accountId != null ? { accountId: item.target.accountId } : item.target.workspaceId ?? undefined;
  const replyAction = read?.actions.find(action => action.kind === 'REPLY');
  // A person's question comes with the reply the read drafted, to edit before it posts.
  const draft = card.group === 'people' && repo !== null && number !== null ? replyAction?.text ?? null : null;
  // Words in a review thread are answered in that thread.
  const replyIn = replyAction?.thread ?? null;
  const refs = pickRefs(item, key);
  const subject = { event: card.event, verdict: item.title, itemKey: pickShort(item, key), by: [card.group === 'people' ? 'Waiting on you' : 'Your pull request', key].join(' · '), refs };
  const held: HoldScope['hold'] = (words, run, extra) => hold(card.key, words, { ...subject, ...extra }, run);
  const { viewer, id: askId, enter, move } = useAsk();
  const ask = useCardAsk({ id: card.key, itemRef: item.ref, visible: card.key, agents: cardAgents(item.ref, card.group === 'work'), about: aboutItem(item, key) });
  // The user's own words for the agent its step starts: the review, the fix or the task.
  const [typed, setTyped] = useKept(card.key, 'words', '');
  const extra = typed.trim() === '' ? undefined : typed.trim();
  const primary = () => {
    if (step.opens) { step.run(); return; }
    step.begin(run => held({ pending: step.reviews ? 'Starting review' : step.reruns ? 'Rerunning checks' : 'Starting', done: step.reviews ? 'Review started' : step.reruns ? 'Checks rerun' : 'Started',
      icon: step.icon, tone: 'link' }, run), extra);
  };
  // Got it: out until the item is read again after newer activity.
  const gotIt = (words: HoldWords) => held(words, async () => {
    await window.bridge.gotItPick(item.ref);
    today.reload();
  });
  // What Needs attention stored on the same pull request: the newest words, when they are someone else's, and the checks that fail.
  const row = repo === null || number === null ? undefined
    : attention.find(each => each.type === 'pr' && each.number === number && each.repo.toLowerCase() === repo.toLowerCase())?.pr ?? undefined;
  const said = row?.latestActivity ?? null;
  const newest = said?.excerpt != null && said.actor !== null && said.actor.toLowerCase() !== viewer?.login.toLowerCase() ? { login: said.actor, text: said.excerpt,
    avatarUrl: said.actor === row?.author ? row.authorAvatarUrl : null, where: said.path == null ? null : said.line == null ? said.path : `${said.path}:${said.line}` } : null;
  // A reply in a review thread answers that thread, wherever the newest words are, so it quotes only that thread, over its code. Until
  // the thread is found, the card says why it is here instead: other words over this reply would be answered by mistake.
  // Its facts count the threads too, so a pull request's card always reads them; they are stored, never read from the host.
  const { threads, head, reread } = useStoredActivity(item.target, item.target.kind === 'PULL' || replyIn !== null || newest?.where != null, read?.newest ?? row?.updatedAt);
  const thread = replyIn !== null ? threadOfComment(threads, replyIn) : said !== null && newest !== null ? threadOfWords(threads, said) : null;
  // A thread that waits for the user's answer opens in full: the one a reply was drafted for, or the one a person asks them in.
  const answering = thread !== null && (draft !== null ? replyIn !== null : card.group === 'people' && item.action !== 'review' && item.action !== 're_review') ? thread : null;
  const replyTo = replyIn ?? (answering === null ? null : threadStart(answering));
  // The words are kept for what they answer, so they can never be sent anywhere else.
  const replyKey = `reply:${card.key}:${replyTo ?? 'pull'}`;
  const words = useCommentWords(replyKey, draft === null ? { by: YOU, text: '' } : { by: AI_DRAFT, text: draft }, null, true);
  const { text: reply } = words.versions[words.at];
  // A thread opens in the card with its desk at its end: the reply to write, or the private talk about it.
  const deskPrefix = `${card.key}${OPEN_THREAD}`;
  const deskStart = askId?.startsWith(deskPrefix) === true ? Number(askId.slice(deskPrefix.length)) : null;
  const deskThread = deskStart === null ? null : threads.find(each => threadStart(each) === deskStart) ?? null;
  const [how, setHow] = useState<DeskHow>('reply');
  const ownWords = deskStart !== null && deskStart === replyTo;
  // A drafted reply stays in the card's own box, right under its thread, so there the desk only asks about it.
  const ownReply = useRef<HTMLTextAreaElement>(null);
  const talkingOver = deskThread !== null && ownWords && draft !== null;
  const editingReply = deskThread !== null && ownWords && draft === null;
  const deskKey = deskStart === null || ownWords ? replyKey : `reply:${card.key}:${deskStart}`;
  const deskWords = useCommentWords(deskKey, { by: YOU, text: '' }, null, true);
  const openDesk = (to: StoredThread, next: DeskHow) => {
    const start = threadStart(to);
    if (start === null) return;
    setHow(next);
    enter(`${deskPrefix}${start}`);
  };
  // A thread that changed since it was read sends nothing; the card shows what changed, so the reply can be sent over it.
  const changed = (cause: unknown): never => {
    reread();
    throw cause;
  };
  const sendReply = () => {
    const body = reply.trim();
    const seen = thread === null ? null : threadSeen(thread, head);
    if (repo === null || number === null || body === '') return;
    held({ pending: 'Sending reply', done: 'Reply sent', icon: Send, tone: 'link' }, async () => {
      if (replyTo === null) await window.bridge.commentPr(repo, number, body, route);
      else {
        if (seen !== null) await requireThreadSeen(item.target, replyTo, seen).catch(changed);
        await window.bridge.replyToReviewComment(repo, number, replyTo, body, route);
      }
      dropWords(replyKey);
      // Answered, it stays out until someone writes again. It is posted by now, so no failure here may ask for it a second time.
      await window.bridge.gotItPick(item.ref).catch((): null => null);
      today.reload();
    }, { reply: body });
  };
  const replyInThread = (to: StoredThread, start: number) => {
    const body = deskWords.versions[deskWords.at].text.trim();
    const seen = threadSeen(to, head);
    if (repo === null || number === null || body === '') return;
    onPart(card.key, subject)(`reply:${start}`).hold({ pending: 'Sending reply', done: 'Reply sent', icon: Send, tone: 'link' }, { reply: body }, async () => {
      await requireThreadSeen(item.target, start, seen).catch(changed);
      await window.bridge.replyToReviewComment(repo, number, start, body, route);
      move({ type: 'resolve', key: `${deskPrefix}${start}` });
      dropWords(deskKey);
      await window.bridge.refreshAllPullRequestDetailByRef(repo, number, route).catch((): null => null);
      reread();
    });
  };
  // The prepared step of the user's own pull request, or a reply to send; anything else takes the pick's own step.
  const own = card.group === 'work' ? preparedStep(card.entry, key, today.reload) : null;
  const prepared: { label: string; icon: LucideIcon; title: string; run: () => void } | null = repo === null || number === null ? null
    : draft !== null ? { label: 'Send reply', icon: Send, title: replyIn === null ? `Post your reply on ${key}` : `Post your reply in its review thread on ${key}`,
      run: sendReply }
      : answering !== null && replyTo !== null ? { label: 'Reply', icon: MessageSquareReply, title: 'Write your reply in the thread', run: () => openDesk(answering, 'reply') }
      : own === null ? null : { label: own.label, icon: own.icon, title: own.title, run: () => held(own.words, own.run) };
  // The answer to the question its task had open, which the fix carries along.
  const [picked, setPicked] = useKept<string | null>(card.key, 'picked', null);
  const fixing = fixStep(card.entry, today.reload, extra, picked ?? undefined);
  const fix = () => held(fixing.words, fixing.run);
  // Failing checks keep Rerun first where the user may rerun them; changes asked for and a conflict make the fix the step.
  const fixFirst = fixable && item.action !== 'rerun';
  const Primary = prepared?.icon ?? (fixFirst ? Wrench : step.icon);
  const [opens] = refs;
  const open = () => openRef(opens);

  const answered = thread !== null ? answeredIn(thread, viewer?.login) : null;
  const saidThere = replyIn === null ? newest
    : answered?.actor == null ? null : { login: answered.actor, text: answered.body ?? '', avatarUrl: answered.actorAvatarUrl, where: null };
  // Everyone the card's words may name, drawn as people; never the user.
  const people = [item.author, row?.author, said?.actor, ...threads.flatMap(each => each.payload.comments.map(comment => comment.actor))]
    .filter((name): name is string => name != null && name !== '' && name.toLowerCase() !== viewer?.login.toLowerCase());
  const named = (text: string) => withPeople(text, people);
  // What they said: their thread as the pull request's page draws it, or their words alone.
  const quote = saidThere === null ? null : thread !== null ? <RequestThreads target={item.target} threads={[thread]} />
    // Words on the code whose thread is not stored yet still name their file and line.
    : replyIn === null && said?.path != null ? <CodeComment path={said.path} line={said.line} login={saidThere.login} avatarUrl={saidThere.avatarUrl} text={saidThere.text}
      repo={repo ?? undefined} onAsk={ask.quote} />
      : <TimelineQuote more="Show the whole comment">{renderMarkdown(saidThere.text, repo)}</TimelineQuote>;
  const kind = queueKind(card, draft !== null);
  const mark = markOf(item.target, item.action);
  const happening = read?.happening || item.why;
  const history = queueHistory(read, item.why, draft !== null);
  // Where the menu that opened the rule's history is.
  const [why, setWhy] = useState<DOMRect | null>(null);
  const about = aboutOf(read);
  const asked = changesAsked(threads, viewer?.login);
  // The request itself, by its kind: what was asked, on the code where it was, or what the step needs, as stored.
  const content: PinnedRequest['item'] = own => {
    if (card.fyi) return own === undefined ? null : <EventBody event={own.event} {...own.drawing} />;
    if (draft !== null) return quote;
    if (card.group === 'people') {
      return item.action === 're_review' ? <SinceReview commits={row?.commitsSinceReview ?? []} threads={threads} viewer={viewer?.login} />
        : item.action === 'review' ? null : quote;
    }
    if (item.action === 'rerun') return <FailedChecks checks={row?.failingChecks ?? []} onAsk={ask.quote} onLog={open} />;
    if (item.action === 'merge') return <>{own !== undefined && <EventBody event={own.event} {...own.drawing} />}<StoredMergeFacts target={item.target} checks={checks} /></>;
    if (item.action === 'mark_ready') return <DraftFacts target={item.target} now={now} />;
    if (item.reason === 'asked') {
      const [review, ...its] = own?.event.kind === 'group' ? own.event.activities : [];
      const said = review?.body?.trim() ?? '';
      return <>
        {said !== '' && <TimelineQuote more="Show the whole review">{renderMarkdown(said, repo)}</TimelineQuote>}
        {asked.length > 0 ? <RequestThreads target={item.target} threads={asked} limit={1} /> : own === undefined && quote}
        {/* The review leaves the rail, so its other threads, such as a resolved one, follow the open ones here. */}
        <RequestThreads target={item.target} threads={its.filter(each => !asked.some(other => other.remoteId === each.remoteId))} />
      </>;
    }
    return quote;
  };
  // The pull request's event the request stands for, which leaves the rail: the review that asked for changes, the review request, the
  // approval a merge waits on, the comment a person asks in, or what an FYI tells, its newest.
  const ownEvent = (events: PullEvent[]): PullEvent | undefined => {
    if (card.fyi) return events.find(each => each.kind !== 'opened');
    if (card.group === 'work' && item.reason === 'asked') return events.find(each => isReview(each, 'CHANGES_REQUESTED'));
    if (item.action === 'review') {
      return events.find(each => each.kind === 'group' && each.activities.some(({ payload }) => payload.requestedReviewer != null
        && payload.requestedReviewer.toLowerCase() === viewer?.login.toLowerCase()));
    }
    if (item.action === 'merge') return events.find(each => isReview(each, 'APPROVED') && each.kind === 'group' && each.activities.length === 1);
    // In a thread, the thread leaves a line at its place instead.
    const author = saidThere?.login.toLowerCase();
    return card.group === 'people' && thread === null && author !== undefined
      ? events.find(each => each.kind === 'group' && each.activities[0].eventType === 'commented' && each.actor.toLowerCase() === author) : undefined;
  };
  // The threads the request shows itself, on their code, which leave only a line on the rail.
  // A review request shows none: its newest thread stays there, where it can be answered.
  const asksReview = item.action === 'review' || item.action === 're_review';
  const shown = new Set((item.reason === 'asked' && card.group === 'work' ? asked : thread === null || asksReview ? [] : [thread]).map(each => each.remoteId));
  // The commits since the user's review show in the request to review again.
  const since = new Set(item.action === 're_review' ? row?.commitsSinceReview?.map(commit => commit.sha) : []);
  const leaves = (event: PullEvent) => event.kind === 'group' && event.activities[0].eventType === 'committed'
    && event.activities.every(({ payload }) => payload.commitSha !== null && since.has(payload.commitSha));
  // Try again repeats the card's own action, never a thread's: that one still has its words and its button.
  const threadFailed = threads.some(each => ['reply', 'resolve'].some(part => onPart(card.key, subject)(`${part}:${threadStart(each)}`).phase === 'failed'));
  // A thread's Reply opens its desk at its end. The one the card's own answer is for needs no Reply of its own.
  const desk: ThreadDesks = to => {
    const start = threadStart(to);
    return { onOpen: to.remoteId === answering?.remoteId ? undefined : next => openDesk(to, next), slot: start !== null && start === deskStart ? <DeskSlot /> : null,
      resolve: start === null || repo === null || number === null ? null : <ResolveThread resolved={to.payload.resolved} held={onPart(card.key, subject)(`resolve:${start}`)} onResolve={async () => {
        await window.bridge.setReviewThreadResolved(repo, number, start, !to.payload.resolved, route);
        await window.bridge.refreshAllPullRequestDetailByRef(repo, number, route).catch((): null => null);
        reread();
      }} /> };
  };
  const field = card.fyi || editingReply || prepared !== null ? null
    : fixFirst ? `Anything ${number === null ? 'its' : `#${number}’s`} task should know? (optional)`
      : step.reviews && !step.opensReview ? item.action === 're_review' ? 'Anything to check this time? (optional)' : 'What should the review look at? (optional)'
        : item.action === 'start' && !step.opens ? 'Add to the brief (optional)' : null;
  const busy = acting !== undefined;
  const buttons = (
    <AnswerButtons acting={acting}
      end={<Button variant="ghost" size="sm" type="button" className="upfront-button" title="Open it here" onClick={open}>
        {number === null ? 'Open' : `Open #${number}`}<ArrowUpRight size={14} aria-hidden="true" />
      </Button>}>
      {card.fyi ? (
        <Button size="sm" type="button" className="upfront-button is-primary" title="Nothing for you to do; it comes back if someone writes again" onClick={() => gotIt(GOT_IT)}>
          <Check size={14} aria-hidden="true" />Got it
        </Button>
      ) : prepared !== null ? !editingReply && (
        <Button size="sm" type="button" className="upfront-button is-primary" disabled={draft !== null && reply.trim() === ''} title={prepared.title} onClick={prepared.run}>
          <Primary size={14} aria-hidden="true" />{prepared.label}
        </Button>
      ) : fixFirst ? (
        <Button size="sm" type="button" className="upfront-button is-primary" title="Have the pull request's task make the fix, then push" onClick={fix}>
          <Primary size={14} aria-hidden="true" />Fix it
        </Button>
      ) : (
        <Button size="sm" type="button" className="upfront-button is-primary" disabled={step.starting || step.rerunning} title={step.title} onClick={primary}>
          <Primary size={14} aria-hidden="true" />{step.label}
        </Button>
      )}
      {!talkingOver && draft !== null && answering !== null && replyTo !== null && (
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Ask an agent about this thread. Nothing is posted."
          onClick={() => openDesk(answering, 'ask')}>
          <MessagesSquare size={14} aria-hidden="true" />Talk it over
        </Button>
      )}
      {!card.fyi && fixable && !fixFirst && (
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Have the pull request's task find the cause and fix it" onClick={fix}>
          <Wrench size={14} aria-hidden="true" />Fix it
        </Button>
      )}
      <QueueHold itemRef={item.ref} canPush={item.target.kind === 'PULL'} checks={checks} today={today} hold={held} />
      {/* Only an ask or the user's own pull request is read again, so only there can Dismiss or Done promise the card comes back. */}
      {card.fyi ? null : item.reason === 'asked' ? (
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Nothing for you to do; it comes back if someone writes again"
          onClick={() => gotIt({ pending: 'Dismissing', done: 'Dismissed', icon: EyeOff, tone: 'muted' })}>
          <EyeOff size={14} aria-hidden="true" />Dismiss
        </Button>
      ) : card.group === 'work' && (
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="You did this; it comes back if someone writes again"
          onClick={() => gotIt(PICK_WORDS.done)}>
          <Check size={14} aria-hidden="true" />Done
        </Button>
      )}
      <MoreMenu options={[
        ...read === undefined ? [] : [{ id: 'why', label: 'Why you see this', icon: <Sparkle size={14} aria-hidden="true" />, hint: `read ${eventTime(read.at)}`,
          run: (anchor?: DOMRect) => setWhy(anchor ?? null) }],
        { id: 'less', label: 'Not interested', icon: <CircleMinus size={14} aria-hidden="true" />, hint: 'out for a year', run: () => held(NOT_INTERESTED, async () => today.mark(item.ref, 'LESS')) },
      ]} />
      {why !== null && history !== null && <RuleHistoryPanel history={history} anchor={why} onClose={() => setWhy(null)} />}
    </AnswerButtons>
  );
  const asks = requestAsk(card.entry, { fyi: card.fyi, drafted: draft !== null, inThread: answering !== null && replyTo !== null, from: saidThere?.login,
    commits: row?.commitsSinceReview?.length, step });
  const pinned: PinnedRequest['item'] = own => {
    const Icon = kind.icon;
    const at = item.at ?? card.event?.at;
    const says = { icon: <Icon />, action: named(asks), children: (
      <div className="request-body">
        {own === undefined
          ? <p className="slate-tl-text">{named(item.why || kind.label)}{at != null && <>{' '}<time className="slate-tl-time" dateTime={at}>{eventTime(at)}</time></>}</p>
          : <RequestLine {...own.drawing} event={own.event} />}
        {content(own)}
        <div ref={answer.ref} className="decision-answer">
          {ask.thread}
          <CoversLine decision={card.merged} />
          {fixFirst && <OpenQuestion decision={card.merged} picked={picked} disabled={busy} onPick={setPicked} />}
          {step.refusal !== null && <span className="upfront-pick__refusal" role="alert">{step.refusal}</span>}
          {/* What Send reply posts sits over the buttons. */}
          {draft !== null && (
            <ReplyBox label="Your reply; it posts only when you send it" placeholder="Your reply…" target={item.target} words={words} onWords={next => keepWords(replyKey, next)}
              busy={busy} inputRef={ownReply} onSubmit={sendReply} />
          )}
          {field !== null && <AnswerField value={typed} label={field} placeholder={field} maxLength={4000} disabled={busy} onChange={setTyped}
            onEnter={fixFirst ? fix : primary} />}
          {buttons}
        </div>
      </div>
    ) };
    return card.fyi ? <TimelineItem {...says} /> : <WaitingItem {...says} since={item.at} now={now} />;
  };
  const sheetCard = (
    <div ref={sheet} className={`upfront-pick is-sheet is-request${step.working ? ' is-working' : ''}${ask.active ? ' is-asking' : ''}`} role="group" aria-label={item.title}>
      {step.dialog}
      {deskThread !== null && deskStart !== null && (
        <ThreadDesk key={askId} id={askId ?? ''} target={item.target} tip={key} thread={deskThread} head={head}
          answered={ownWords ? answered : answeredIn(deskThread, viewer?.login)}
          mine={card.group === 'work' || row != null && viewer !== null && row.author?.toLowerCase() === viewer.login.toLowerCase()}
          how={talkingOver ? 'ask' : how} onHow={next => { if (talkingOver) caretAtEnd(ownReply); else setHow(next); }}
          words={ownWords ? words : deskWords} onWords={next => keepWords(deskKey, next)}
          send={{ title: `Post your reply in its review thread on ${key}, after 5 seconds with Undo`, run: ownWords ? sendReply : () => replyInThread(deskThread, deskStart),
            held: onPart(card.key, subject)(`reply:${deskStart}`) }} />
      )}
      <DecisionHead mark={mark.icon} kind={mark.label} yours={card.group === 'work' && item.target.kind === 'PULL'} title={item.title} tip={key}
        open={{ label: number === null ? 'Open it here' : `Open #${number}`, run: open }} side={ask.back}
        facts={<><ItemFacts target={item.target} text={key} author={item.author} viewer={viewer?.login} />{card.entry.chore && <ChoreMark action={item.action} />}</>}
        ask={{ icon: kind.icon, tone: kind.tone, text: happening }} needs={card.fyi || !read?.why ? undefined : read.why} people={people} />
      {failed !== undefined && <FailTile why={failed} onRetry={threadFailed ? undefined : prepared?.run ?? (fixFirst ? fix : primary)} />}
      <div className="upfront-pick__main">
        {about !== '' && about !== happening && <AiSummary>{named(about)}</AiSummary>}
        {item.target.kind === 'JIRA' && <TicketFolds item={item.ref} target={item.target} />}
        {ask.line}
        {card.event !== undefined
          ? <DecisionTimeline selected={card.event} events={eventsOf(card)} messages={ask.messages} talking={ask.active}
            request={{ own: ownEvent, shown, leaves, item: pinned, open: deskThread !== null }} />
          : <ActivitySection pinned={pinned(undefined)} />}
      </div>
      {answer.jump(card.fyi ? undefined : { icon: kind.icon, text: asks })}
    </div>
  );
  return <PullParts target={item.target} desk={desk}>{sheetCard}</PullParts>;
}

const SHOWN_WORK = 3;

/** What was finished in the last day: today's picks the user handled, their decisions and submitted reviews, and what the Assistant did. */
function useFinishedRows(today: TodayAgenda, cards: WaitingCard[]): { picks: AgendaItemDto[]; decisions: FinishedDecision[]; assistant: AssistantFinishedDto[]; now: number } {
  const now = useNow(true);
  const decisions = [...useDecisions(), ...submittedReviewRows(cards, now)].sort((left, right) => right.at - left.at);
  const assistant = useAssistantFinished();
  const picks = (today.agenda?.items ?? []).filter(item => item.status === 'done' || item.status === 'tomorrow' || item.status === 'less');
  return { picks, decisions, assistant, now };
}

/** Updates' last fold: what was finished in the last day, counted when folded and listed when open; nothing when there is none. */
function FinishedFold({ today, cards }: { today: TodayAgenda; cards: WaitingCard[] }) {
  const rows = useFinishedRows(today, cards);
  const [open, setOpen] = useState(false);
  const count = rows.picks.length + rows.decisions.length + rows.assistant.length;
  if (count === 0) return null;
  return <>
    <button type="button" className="home-updates__finished" aria-expanded={open} onClick={() => setOpen(shown => !shown)}
      title="What you and the Assistant finished in the last day">
      <span>Finished</span><span className="home-updates__count">{count}</span><span className="upfront__spacer" />
      {open ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
    </button>
    {open && <div className="home-updates__finished-list"><Finished {...rows} /></div>}
  </>;
}

/**
 * Finished: today's picks the user handled, newest first, then the decisions of the last day, then what the Assistant did on its own; each
 * row opens to what it was.
 */
function Finished({ picks, decisions, assistant, now }: { picks: AgendaItemDto[]; decisions: FinishedDecision[]; assistant: AssistantFinishedDto[]; now: number }) {
  const [all, setAll] = useState(false);
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set());
  const flip = (key: string) => setOpen(current => {
    const next = new Set(current);
    if (!next.delete(key)) next.add(key);
    return next;
  });
  const work = picks.toSorted((left, right) => (right.doneAt === null ? 0 : Date.parse(right.doneAt)) - (left.doneAt === null ? 0 : Date.parse(left.doneAt)));
  const shownWork = all ? work : work.slice(0, SHOWN_WORK);
  const when = (at: number | null) => at === null ? 'earlier today' : now - at < 60_000 ? 'now' : `${Math.floor((now - at) / 60_000)}m`;
  const ago = (at: number) => now - at < 60_000 ? 'now' : now - at < 3_600_000 ? `${Math.floor((now - at) / 60_000)}m` : `${Math.floor((now - at) / 3_600_000)}h`;
  if (work.length === 0 && decisions.length === 0 && assistant.length === 0) return <div className="upfront-note" role="status">Nothing finished in the last day.</div>;
  return <>
    {work.length > 0 && <>
      <div className="upfront-group"><span className="upfront-group__label">Today’s work</span><span className="upfront-group__count">{work.length}</span></div>
      <div className="upfront-list" role="list" aria-label="Today’s work you handled">
        {shownWork.map(item => {
          const key = pickKey(item.target, 'global', item.where);
          const out = item.status === 'tomorrow' ? 'Tomorrow' : item.status === 'less' ? 'Less like this'
            : item.finish?.kind === 'review' ? 'Review merged' : item.finish?.kind === 'shipped' ? 'Merged' : item.doneText ?? 'Done';
          const Icon = item.status === 'tomorrow' ? AlarmClock : item.status === 'less' ? CircleMinus : Check;
          const rowKey = `pick:${item.ref}`;
          const why = item.why === '' ? '' : `${item.why.charAt(0).toUpperCase()}${item.why.slice(1)}.`;
          return (
            <div key={item.ref} role="listitem" className="upfront-list__item">
              <button type="button" className="upfront-list__row" onClick={() => flip(rowKey)} aria-expanded={open.has(rowKey)} title={`${out} · ${item.title} · ${key}`}>
                <Icon size={14} className={item.status === 'done' ? 'is-success' : 'is-muted'} aria-hidden="true" />
                <span className="upfront-list__text"><span className="upfront-list__out">{out}</span><span className="upfront-list__what">{item.title}</span>
                  <span className="upfront-list__key">{pickShort(item, key)}</span></span>
                <span className="upfront-list__when">{when(item.doneAt === null ? null : Date.parse(item.doneAt))}</span>
                {open.has(rowKey) ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
              </button>
              {open.has(rowKey) && <HeldDetail verdict={why || item.title} by={[REASONS[item.reason].label, item.size === null ? null : `size ${item.size}`, key].filter(Boolean).join(' · ')}
                refs={pickRefs(item, key)} />}
            </div>
          );
        })}
      </div>
      {work.length > SHOWN_WORK && (
        <button type="button" className="upfront-link is-small" onClick={() => setAll(value => !value)}>
          {all ? 'Show fewer' : `Show all ${work.length}`}{all ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
        </button>
      )}
    </>}
    {decisions.length > 0 && <>
      <div className="upfront-group"><span className="upfront-group__label">Decisions</span><span className="upfront-group__count">{decisions.length}</span></div>
      <div className="upfront-list" role="list" aria-label="Decided in the last 24 hours">
        {decisions.map(row => (
          <div key={row.key} role="listitem" className="upfront-list__item">
            <button type="button" className="upfront-list__row" onClick={() => flip(row.key)} aria-expanded={open.has(row.key)} title={`${row.failed ?? row.done} · ${row.verdict} · ${row.itemKey}`}>
              {row.failed === null ? <Check size={14} className={`is-${row.tone}`} aria-hidden="true" /> : <Clock size={14} className="is-danger" aria-hidden="true" />}
              <span className="upfront-list__text"><span className="upfront-list__out">{row.failed === null ? row.done : `Couldn’t finish: ${row.pending}`}</span>
                <span className="upfront-list__what">{row.verdict}</span><span className="upfront-list__key">{row.itemKey}</span></span>
              <span className="upfront-list__when">{ago(row.at)}</span>
              {open.has(row.key) ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
            </button>
            {open.has(row.key) && <HeldDetail verdict={row.verdict} options={row.options} chosen={row.chosen} recommended={row.recommended} by={[row.failed ?? row.done, row.by].join(' · ')}
              refs={row.refs ?? []}>{row.left !== undefined && <AskAnyway card={row.left} />}</HeldDetail>}
          </div>
        ))}
      </div>
    </>}
    {assistant.length > 0 && <>
      <div className="upfront-group"><span className="upfront-group__label">The Assistant</span><span className="upfront-group__count">{assistant.length}</span></div>
      <AssistantRows rows={assistant} label="Done by the Assistant in the last 24 hours" now={now} />
    </>}
  </>;
}

