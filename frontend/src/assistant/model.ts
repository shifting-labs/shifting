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
import type { AppPage } from '../AppSidebar';
import type { RunningTask } from '../agents/runningTaskModel';
import { pullRequestFromRoute, type ZoomedReference } from '../githubReference';
import { reviewFromRoute } from '../reviews/route';
import { issueAttentionKey } from '../home/attention';
import { clockTime, dayText } from '../home/today';
import { isoDay } from '../recent/model';
import { isDecision, type AppNotice } from '../notices/contracts';
import { SETTINGS_ENTRIES, isWorkspaceSection, settingsRoute } from '../settings/routes';
import type { AgendaTargetDto, AssistantIntent, AssistantItemDto, AssistantReceiptDto, AssistantRowDto, AssistantSummaryDto, ReportSpan } from '../types';
import { inDecision, laneOf, waitsOnUser, type Lane, type ResultDigest } from './results';
import { workspaceLocationFromRoute, workspaceRoute, type WorkspaceTab } from '../workspaces/model';
import type { About } from '../ContextChip';

/** What an empty composer suggests asking; Tab or → types it in. */
export const SUGGESTION = 'What needs my attention first?';

type KeyPress = { key: string; shiftKey: boolean; altKey: boolean; ctrlKey: boolean; metaKey: boolean };

/** Tab or → in an empty composer, without modifiers, as a shell takes its suggestion: it types the one the composer shows. */
export const takesSuggestion = (event: KeyPress, draft: string): boolean =>
  (event.key === 'Tab' || event.key === 'ArrowRight') && !event.shiftKey && !event.altKey && !event.ctrlKey && !event.metaKey && draft.trim() === '';

/** ⌘N alone starts a new conversation. */
export const newShortcut = (event: KeyPress): boolean => event.metaKey && !event.ctrlKey && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'n';

/** What to open the Assistant's bar on: a conversation to show under it, or words to put in it about something named. */
export type AssistantRequest = {
  conversation?: string;
  /** Words to put in the bar, unsent, such as a question to ask about what `about` names. */
  draft?: string;
  /** What the next message is about, as a chip in the bar; its words go in front of the message when it is sent. */
  about?: About;
};

const OPEN_EVENT = 'shifting:assistant-open';

/** Opens the Assistant's bar from anywhere in the window, such as a Slack thread's Ask. */
export function openAssistant(request: AssistantRequest): void {
  window.dispatchEvent(new CustomEvent<AssistantRequest>(OPEN_EVENT, { detail: request }));
}

export function onOpenAssistant(listener: (request: AssistantRequest) => void): () => void {
  const handle = (event: Event) => listener((event as CustomEvent<AssistantRequest>).detail);
  window.addEventListener(OPEN_EVENT, handle);
  return () => window.removeEventListener(OPEN_EVENT, handle);
}

/**
 * One card of a view: a task's notice, or a task still running. A result also says what it leaves the user, from its digest, and keeps
 * that lane when it waits in Decision; a turn's question reads its answers from one.
 */
export type WaitingCard = { key: string; group: 'decision'; at: number; notice: AppNotice; lane?: Lane; digest?: ResultDigest }
  | { key: string; group: 'finished'; at: number; notice: AppNotice; lane: Lane; digest?: ResultDigest }
  | { key: string; group: 'running'; at: number; task: RunningTask };

/**
 * Keep every pending decision, and the newest result or running card for each task. Decide groups different tasks on a PR after
 * their individual actions and deadlines are known. A task waiting on a decision
 * appears there instead of also counting as running. Rule actions without tasks are independent results. A result that waits on the
 * user's click, such as findings to post or a pull request to merge, then joins the decisions.
 */
export function waitingCards(notices: AppNotice[], tasks: RunningTask[], digests: ReadonlyMap<string, ResultDigest> = new Map()): WaitingCard[] {
  const cards: WaitingCard[] = notices.map(notice => {
    const at = Date.parse(notice.occurredAt);
    const digest = digests.get(notice.id);
    if (inDecision(notice)) return { key: notice.id, group: 'decision', at, notice, digest };
    return { key: notice.id, group: 'finished', at, notice, lane: laneOf(notice, digest), digest };
  });
  // A review's result stays while its reviewer answers a question about it; the notices drop it once a new review runs.
  const reviews = new Set(notices.flatMap(notice => notice.reviewId === null ? [] : [notice.taskId]));
  for (const task of tasks) {
    if (task.status === 'RUNNING' && !reviews.has(task.id)) cards.push({ key: `running:${task.id}`, group: 'running', at: Date.parse(task.startedAt), task });
  }
  const seen = new Set<string>();
  const decisions = new Set(cards.filter(card => card.group === 'decision').map(card => 'notice' in card ? card.notice.taskId : ''));
  return cards.sort((left, right) => right.at - left.at).filter(card => {
    const task = 'notice' in card && card.notice.ruleRun != null && card.notice.taskId.startsWith('rule:') ? card.key
      : `task:${'notice' in card ? card.notice.taskId : card.task.id}`;
    // Each pending request needs its own answer, even when a task asks more than one question.
    if (card.group === 'decision') {
      if (seen.has(card.key)) return false;
      seen.add(card.key);
      return true;
    }
    const replaced = decisions.has('notice' in card ? card.notice.taskId : card.task.id) || seen.has(task);
    seen.add(task);
    return !replaced;
  }).map(card => card.group === 'finished' && waitsOnUser(card.lane) ? { ...card, group: 'decision' as const } : card);
}

const deadline = (card: WaitingCard): number => 'notice' in card && card.notice.expiresAt !== undefined ? Date.parse(card.notice.expiresAt) : Infinity;

/** Decisions most urgent first: the soonest to expire, then the longest waiting. */
export function decisionOrder(cards: WaitingCard[]): WaitingCard[] {
  return cards.filter(card => card.group === 'decision').sort((left, right) => deadline(left) - deadline(right) || left.at - right.at);
}

/**
 * The ref of what the user is looking at, so "this one" in a message can resolve: the top layer first, then the page's route. Pages whose
 * open item lives outside the route send none.
 */
export function screenRef(layer: ZoomedReference | undefined, hash: string, workspaceRepo: string | null): string | null {
  if (layer !== undefined) {
    switch (layer.kind) {
      case 'pull': return `pr:${layer.repo.toLowerCase()}#${layer.number}`;
      case 'issue': return issueAttentionKey(layer.repo, layer.number, layer.workspaceId);
      case 'jira': return `jira:${layer.cloudId}:${layer.issueId}`;
      case 'work': return `work:${layer.itemId}`;
      case 'task': return `task:${layer.taskId}`;
    }
  }
  const pull = pullRequestFromRoute(hash) ?? reviewFromRoute(hash);
  if (pull !== null) return `pr:${pull.repo.toLowerCase()}#${pull.number}`;
  const location = workspaceLocationFromRoute(hash);
  if (location === null) return null;
  if (location.reviewId !== undefined) return `review:${location.reviewId}`;
  if (location.agentTaskId !== null) return `task:${location.agentTaskId}`;
  if (workspaceRepo === null) return null;
  if (location.pullRequestNumber !== null) return `pr:${workspaceRepo.toLowerCase()}#${location.pullRequestNumber}`;
  if (location.issueNumber !== null) return issueAttentionKey(workspaceRepo, location.issueNumber, location.workspaceId);
  return null;
}

const KIND_NAMES: Record<string, string> = { jira: 'Jira ticket', work: 'work item', epic: 'Epic', task: 'task', review: 'review', calendar: 'Calendar' };

/** A ref's short name, as the On screen chip and an unlabelled reply link show it. */
export function refLabel(ref: string): string {
  const number = /^(?:pr|issue):[^#]+#(\d+)$/.exec(ref);
  return number !== null ? `#${number[1]}` : KIND_NAMES[ref.slice(0, ref.indexOf(':'))] ?? ref;
}

// The agent renderer opens only web links, so a ref travels as one that the panel catches before anything opens it.
const REF_LINK = 'https://shifting.invalid/ref?r=';

export function refFromHref(href: string): string | null {
  return href.startsWith(REF_LINK) ? decodeURIComponent(href.slice(REF_LINK.length)) : null;
}

const escape = (value: string): string => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * Turns the refs a reply names into links where it has a target, written as `[label](ref)` or bare; a ref link without one keeps
 * only its label, since nothing could open it.
 */
export function linkRefs(text: string, targets: Record<string, AgendaTargetDto>): string {
  const known = Object.keys(targets).sort((a, b) => b.length - a.length).map(escape);
  const bare = known.length === 0 ? '' : `|(?<![\\w:/#\`])(${known.join('|')})(?![\\w-])`;
  const pattern = new RegExp(`\\[([^\\]\\n]*)\\]\\(((?:pr|issue|jira|task|review|work|epic):[^)\\s]+)\\)${bare}`, 'g');
  return text.replace(pattern, (whole: string, label: string | undefined, linked: string | undefined, named: string | undefined) => {
    const ref = linked ?? named;
    if (ref === undefined) return whole;
    if (!(ref in targets)) return label ?? whole;
    return `[${label ?? refLabel(ref)}](${REF_LINK}${encodeURIComponent(ref)})`;
  });
}

/** The local day an instant falls on, as yyyy-mm-dd. */
export function localDay(at: string | number): string {
  return isoDay(new Date(at));
}

/** How a task shows beside the bar: at work, waiting on the user, or ended with a report not read yet. */
export type PillState = 'working' | 'waiting' | 'done' | 'failed';
export type TaskPill = { task: RunningTask; state: PillState; notice: AppNotice | null };

/**
 * The tasks shown as pills, in Running's order: those at work or waiting on the user, and those that ended with a report the user has not
 * read, which is the task's notice while it lasts. A task's decision comes before its other notices, then its newest.
 */
export function taskPills(tasks: RunningTask[], notices: AppNotice[]): TaskPill[] {
  return tasks.flatMap((task): TaskPill[] => {
    const own = notices.filter(notice => notice.taskId === task.id).toSorted((left, right) => Date.parse(right.occurredAt) - Date.parse(left.occurredAt));
    const notice = own.find(isDecision) ?? own[0] ?? null;
    if (task.status === 'WAITING' || task.status === 'BLOCKED' || (notice !== null && isDecision(notice))) return [{ task, state: 'waiting', notice }];
    if (task.status === 'RUNNING') return [{ task, state: 'working', notice }];
    if (notice === null) return [];
    return [{ task, state: task.status === 'FAILED' || notice.kind === 'FAILURE' ? 'failed' : 'done', notice }];
  });
}

// Words that open a question, so ↵ answers them instead of starting work.
const QUESTION = /^(?:what|why|how|when|where|who|which|whose|is|are|was|were|am|can|could|should|would|will|do|does|did|has|have|had)\b/i;
const LOOKUP_PREFIX = /^(?:please )?(?:check|show|list|find|tell)(?: me)? (?:(?:if|whether) i have )?/i;
const SCHEDULE = /^(?:my (?:google )?(?:calendar|schedule|availability)|(?:(?:any|my|next|upcoming|today['’]s|tomorrow['’]s) ){0,2}(?:meetings?|appointments?|stand-?ups?))\b/i;

/**
 * What the bar offers its words for, its guess first. The guess is made on this Mac with no model call: a question gets Just answer, words
 * on a task's page go on with that task, and anything else starts one.
 */
/** What the bar offers as rows; a brief is asked with Tab. */
export type IntentChoice = Exclude<AssistantIntent, 'BRIEF'>;

export function intentChoices(text: string, onScreen: string | null): IntentChoice[] {
  const words = text.trim();
  const choices: IntentChoice[] = onScreen?.startsWith('task:') === true ? ['THIS_TASK', 'TASK', 'ANSWER'] : ['TASK', 'ANSWER'];
  const question = words.endsWith('?') || QUESTION.test(words) || SCHEDULE.test(words.replace(/\s+/g, ' ').replace(LOOKUP_PREFIX, ''));
  return question ? ['ANSWER', ...choices.filter(each => each !== 'ANSWER')] : choices;
}

// Words too common to say two conversations are about the same thing.
const COMMON = new Set(['does', 'what', 'when', 'where', 'which', 'with', 'this', 'that', 'from', 'have', 'your', 'about', 'there', 'their', 'they', 'them',
  'then', 'than', 'into', 'been', 'were', 'will', 'would', 'could', 'should']);

/**
 * Past conversations whose titles have a word starting with one typed, of four or more letters and not a common one ("load" finds "loads",
 * not "upload"), newest first as the list comes.
 */
export function matchingConversations(text: string, conversations: AssistantSummaryDto[]): AssistantSummaryDto[] {
  const typed = (text.toLowerCase().match(/[\p{L}\p{N}]{4,}/gu) ?? []).filter(word => !COMMON.has(word));
  return typed.length === 0 ? [] : conversations.filter(each => {
    const words = each.title.toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? [];
    return typed.some(word => words.some(title => title.startsWith(word)));
  });
}

const WEEK_MS = 7 * 24 * 60 * 60 * 1000;

/** When a conversation last moved: the time today, the weekday this week, the date before that. */
export function conversationWhen(at: string, now = Date.now()): string {
  const time = Date.parse(at);
  if (localDay(time) === localDay(now)) return clockTime(at);
  return new Date(time).toLocaleDateString('en-US', now - time < WEEK_MS ? { weekday: 'short' } : { month: 'short', day: 'numeric' });
}

/** A timeline day's header: Today, Yesterday, or its date. */
export function dayLabel(day: string, now: number = Date.now()): string {
  const yesterday = new Date(now);
  yesterday.setDate(yesterday.getDate() - 1);
  return day === localDay(now) ? 'Today' : day === localDay(yesterday.getTime()) ? 'Yesterday' : dayText(day);
}

export type TimelineDay = { day: string | null; refs: string[] };

/** A list as a timeline: each ref under the local day it last moved, the newest first, then the refs with no time, gone ones too. */
export function timelineDays(refs: string[], rows: Record<string, AssistantRowDto>): TimelineDay[] {
  const at = (ref: string): number | null => {
    const row = rows[ref];
    return row === undefined || row.at === null ? null : Date.parse(row.at);
  };
  const days: TimelineDay[] = [];
  for (const ref of refs.filter(each => at(each) !== null).sort((left, right) => (at(right) ?? 0) - (at(left) ?? 0))) {
    const day = localDay(at(ref) ?? 0);
    const last = days.at(-1);
    if (last?.day === day) last.refs.push(ref);
    else days.push({ day, refs: [ref] });
  }
  const untimed = refs.filter(ref => at(ref) === null);
  return untimed.length === 0 ? days : [...days, { day: null, refs: untimed }];
}

const capital = (text: string): string => text.charAt(0).toUpperCase() + text.slice(1).replaceAll('_', ' ');

/** Where a row stands, as a card's strip names it: what needs doing on a pull request first, else its own state. */
export function rowState(row: AssistantRowDto): string | null {
  if (row.kind === 'PULL' && row.state === 'open') {
    if (row.review === 'changes_requested') return 'Changes requested';
    if (row.ci === 'failing') return 'Checks failing';
    if (row.mergeBlocked) return 'Merge blocked';
    if (row.review === 'approved') return 'Approved';
  }
  return row.state === null ? null : capital(row.state);
}

/** What a row's or a card's tooltip says it is: a pull request's or issue's repository and number, or else its kind or agent. */
export function rowTitle(row: AssistantRowDto): string {
  switch (row.kind) {
    case 'PULL':
    case 'ISSUE': return row.target.repo === null || row.key === null ? row.title : `${row.target.repo} ${row.key} · ${row.title}`;
    case 'JIRA': return row.key === null ? row.title : `Jira ${row.key} · ${row.title}`;
    case 'TASK':
    case 'REVIEW': return row.agent === null ? row.title : `${row.agent} · ${row.title}`;
    case 'WORK': return `Work item · ${row.title}`;
    case 'EPIC': return `Epic · ${row.title}`;
  }
}

// The pages the assistant may open: the sidebar's, each Settings section outside a workspace, and a repository's tabs. AssistantShow.java holds the twins.
const PAGES: readonly (AppPage | 'jira')[] = ['home', 'workspaces', 'teams', 'recent', 'pulls', 'calendar', 'jira', 'gmail', 'settings'];
const TABS: readonly WorkspaceTab[] = ['home', 'tasks', 'prs', 'issues', 'commits', 'context', 'artifacts'];

/**
 * Where a page the assistant opened lives: `settings/models` is a Settings section, `workspaces/<id>/tasks` a repository's tab, and the
 * rest are the sidebar's pages.
 */
export function pageRoute(page: string): string | null {
  const repository = /^workspaces\/([^/]+)(?:\/([^/]+))?$/.exec(page);
  if (repository !== null) {
    const tab = TABS.find(each => each === (repository[2] ?? 'home'));
    return tab === undefined ? null : workspaceRoute(repository[1], tab);
  }
  // Receipts a released version saved open the Skills page, whose instructions the Rules page now holds.
  const section = page === 'settings/skills' ? 'settings/rules' : page;
  const entry = SETTINGS_ENTRIES.find(each => `settings/${each.section}` === section);
  if (entry !== undefined) return isWorkspaceSection(entry.section) ? null : settingsRoute(entry.section);
  return PAGES.some(each => each === page) ? `#/${page}` : null;
}

/** Every conversation, newest first. */
export const CONVERSATIONS_ROUTE = '#/assistant';

/** A conversation's own page, where it reads whole. */
export const conversationRoute = (id: string): string => `${CONVERSATIONS_ROUTE}/${encodeURIComponent(id)}`;

/** The conversation a route opens, null for the list of conversations, and undefined for a route that is not the Assistant's. */
export function conversationFromRoute(hash: string): string | null | undefined {
  if (hash === CONVERSATIONS_ROUTE) return null;
  const match = /^#\/assistant\/([^/?#]+)$/.exec(hash);
  return match === null ? undefined : decodeURIComponent(match[1]);
}

/** Where a receipt opens: a calendar summary, an app page, or else the item it acted on. */
export function receiptPlace(receipt: AssistantReceiptDto): { summary: [ReportSpan, string] } | { hash: string } | { target: AgendaTargetDto } | null {
  const summary = receipt.page === null ? null : /^calendar\/summary\/(day|week|month)\/(\d{4}-\d{2}-\d{2})$/.exec(receipt.page);
  if (summary !== null) return { summary: [summary[1] as ReportSpan, summary[2]] };
  const hash = receipt.page === null ? null : pageRoute(receipt.page);
  if (hash !== null) return { hash };
  return receipt.target === null ? null : { target: receipt.target };
}

/**
 * The open the panel follows by itself: the newest done OPEN receipt that came in after the panel opened and was not followed yet.
 * One read later only offers its Open.
 */
export function arrivedOpen(items: AssistantItemDto[], openedAt: number, followed: ReadonlySet<string>): AssistantItemDto | null {
  return items.findLast(item => item.kind === 'RECEIPT' && item.receipt?.operation === 'OPEN' && item.receipt.outcome === 'DONE'
    && !item.key?.startsWith('companion:') && Date.parse(item.at) > openedAt && !followed.has(item.id)) ?? null;
}

/** What drafts' buttons made, named by the receipts the clicks left: the work items created and the tasks started. */
export function createdDrafts(items: AssistantItemDto[]): ReadonlySet<string> {
  return new Set(items.flatMap(item => (item.receipt?.operation === 'CREATE_EPIC' || item.receipt?.operation === 'START_TASK') && item.receipt.target?.id != null
    ? [item.receipt.target.id] : []));
}

// Twins of AssistantRules.ANSWER, AssistantSlack.ANSWER, AssistantCalendar.ANSWER, AssistantActions.COMMENT_ANSWER and AssistantService's
// PREFERENCE_ANSWER and STANDARDS_ANSWER: the key of the receipt that answers an offer, then the offer's id.
const OFFER_ANSWERS = ['rule-offer:', 'preference-offer:', 'standard-offer:', 'slack-offer:', 'calendar-offer:', 'comment-offer:'];

/** The offered rules, preferences, pull request rules, messages and comments the user already answered, by the receipts their answers left. */
export function answeredOffers(items: AssistantItemDto[]): ReadonlySet<string> {
  return new Set(items.flatMap(item => {
    const key = item.kind === 'RECEIPT' ? item.key ?? '' : '';
    const answer = OFFER_ANSWERS.find(prefix => key.startsWith(prefix));
    return answer === undefined ? [] : [key.slice(answer.length)];
  }));
}

/**
 * The conversation as it reads: a message sent while a reply was written is kept when sent, but shows after that reply, right above its
 * own answer. Each message gets one reply or failure, in the order the messages were sent.
 */
export function inAnswerOrder(items: AssistantItemDto[]): AssistantItemDto[] {
  const ordered: AssistantItemDto[] = [];
  const queued: AssistantItemDto[] = [];
  let unanswered = false;
  for (const item of items) {
    if (item.kind === 'USER' && unanswered) {
      queued.push(item);
      continue;
    }
    ordered.push(item);
    if (item.kind === 'USER') unanswered = true;
    else if (unanswered && (item.kind === 'REPLY' || item.kind === 'FAILURE')) {
      const next = queued.shift();
      if (next === undefined) unanswered = false;
      else ordered.push(next);
    }
  }
  return [...ordered, ...queued];
}

// A turn goes on after it waits on a card or looks stuck; any other report says how it ended. AssistantService.java holds the twin.
const GOES_ON = ['approval:', 'stuck:'];

/** The receipts whose turn has ended: a later report said how, or a later receipt started another turn of the same task. */
export function endedTurns(items: AssistantItemDto[]): ReadonlySet<string> {
  const ended = new Set<string>();
  const latest = new Map<string, string>();
  for (const item of items) {
    const { receipt, report } = item;
    const task = receipt?.target?.id ?? report?.target.id;
    if (task == null) continue;
    const previous = latest.get(task);
    if (receipt?.turnId != null) {
      if (previous !== undefined) ended.add(previous);
      latest.set(task, item.id);
    }
    else if (report !== null && previous !== undefined && !GOES_ON.some(prefix => report.noticeId.startsWith(prefix))) {
      ended.add(previous);
      latest.delete(task);
    }
  }
  return ended;
}

/** Routine reports update one work card. Earlier outcomes stay in its Activity; live decisions remain independently answerable. */
export function reportActivity(items: AssistantItemDto[], notices: AppNotice[]): Map<string, AssistantItemDto[]> {
  const pending = new Set(notices.filter(isDecision).map(notice => notice.id));
  const groups = new Map<string, AssistantItemDto[]>();
  for (const item of items) {
    const report = item.report;
    if (report === null || pending.has(report.noticeId)) continue;
    const target = report.target;
    const key = JSON.stringify(target.id === null ? [target.kind, target.workspaceId, target.repo, target.number] : [target.kind, target.workspaceId, target.id]);
    groups.set(key, [...groups.get(key) ?? [], item]);
  }
  return new Map([...groups.values()].flatMap(group => {
    const ordered = group.toSorted((left, right) => Date.parse(left.at) - Date.parse(right.at));
    const latest = ordered.at(-1);
    return latest === undefined ? [] : [[latest.id, ordered.slice(0, -1)]];
  }));
}
