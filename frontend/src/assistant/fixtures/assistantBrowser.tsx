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
import { composerReads } from '../../fixtures/composerReads';
import { Wrench } from 'lucide-react';
import { useRef, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { controlClock, createFixtureRoot } from '../../fixtures/reactFixture';
import HoldToasts from '../../home/HoldToasts';
import UpFront, { forgetDecideCard, showDecide, showGrowth } from '../../home/UpFront';
import { AskProvider } from '../../home/askInCard';
import { keepDraft } from '../../home/askTarget';
import type { StoredThread } from '../../home/storedThreads';
import { EMPTY_TIMELINE_PAYLOAD } from '../../pulls/model';
import { dropWords } from '../../home/commentWords';
import { resetFolds } from '../../home/foldState';
import { HOLD_MS, LINGER_MS, PageInView, Stopped, forgetHolds, hold } from '../../home/hold';
import { forgetReminder } from '../../reviews/useReviews';
import { AGENDA_CHANGED, useTodayAgenda, type TodayAgenda } from '../../home/useTodayAgenda';
import '../../index.css';
import { changeInput, closeMenu, controlTimers, element, otherKey, press as pressOn, runScenarios, takeBack, until, showPage, SHOT, pastePicture, pictureDrafts, waitingFiles } from '../../fixtures/harness';
import type { WorkItemDto } from '../../workitems/contracts';
import type { WorkspaceDto , AgendaDto, AgendaItemDto, AgendaTargetDto, AgentHistoryPageDto, EventReadDto, AgentPendingApprovalDto, AssistantItemDto, AssistantListStyle, AssistantReceiptDto, AssistantReportDto, AssistantQuietDto, AssistantRowDto, AssistantSummaryDto, AssistantViewDto, AssistantWeekDto, Bridge, CardTalkDto, CommentWordChoice, GrowthDto, LatelyDto, MedalsDto, PullDecisionDto, PullRequestDto, PullTimelineCommentDto, RecapDto, StarredPage, WaitingDto, PullTimelinePayloadDto } from '../../types';
import { LayerCovered } from '../../Zoom';
import { previewTask } from '../../agents/fixtures/previewBridge';
import { TaskOverviewView } from '../../agents/TaskOverview';
import StarredBox from '../../starred/StarredBox';
import { uploadLine } from '../../agents/pageBlocks';
import type { AskCommentDiscussionRequest, CommentTalkQuery, SharedMessageDto, TalkAgent, TaskDiscussionDto } from '../../agents/discussions/contracts';
import type { AgentReviewDto, ReviewDraftDto, ReviewFindingDto } from '../../pulls/agent-review/contracts';
import { reviewDraftFixture, reviewFixture } from '../../pulls/agent-review/fixtures/review';
import { pr, prDetail } from '../../pulls/fixtures/pullRequest';
import AskBar, { focusAskBar } from '../AskBar';
import { usePointTarget, type PointTarget } from '../pointTargets';
import type { AgentEventEnvelope } from '../../agents/events';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { AppNotice } from '../../notices/contracts';
import { useMedalMoment } from '../Medals';
import { useMedals } from '../useMedals';
import { forgetCached } from '../../dataCache';
import { settingsRoute } from '../../settings/routes';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { BUILT_IN, foundIn, ruleNotice, startNotice } from '../../rules/fixtures/builtInRules';
import { loadHandled, saveHandled, type AttentionItem } from '../../home/attention';
import type { WorkItem } from '../../home/work';
import HomeComposer from '../HomeComposer';
import { dayLabel, localDay, onOpenAssistant, openAssistant, type AssistantRequest } from '../model';
import type { DigestPull, DigestRequest, DigestReview, ResultDigest } from '../results';

function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}

const settle = () => new Promise(resolve => setTimeout(resolve, 30));
const target = (kind: AgendaTargetDto['kind'], extra: Partial<AgendaTargetDto>): AgendaTargetDto =>
  ({ kind, workspaceId: 'ws1', repo: null, number: null, id: null, connectionId: null, cloudId: null, ...extra });
const PULL = target('PULL', { repo: 'owner/repository', number: 31377 });

const AGENDA: AgendaDto = {
  day: '2026-10-16', generatedAt: '2026-10-16T07:02:00Z', calendar: null, lesson: null, lessons: {}, stories: {}, reads: {},
  stepUp: { ref: 'pr:owner/repository#31390', reason: 'focus', action: 'review', title: 'Split the manifest cache per snapshot', at: null, workspaceId: 'ws1',
    why: 'One size above your usual plugin/storage work', target: target('PULL', { repo: 'owner/repository', number: 31390 }), where: null,
    area: 'owner/repository:plugin/storage', size: 'L', upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null, finish: null },
  items: [
    { ref: 'work:w22', reason: 'unfinished', action: 'start', title: 'Expose snapshot id in metadata', at: null, workspaceId: 'ws1',
      why: 'Next in Snapshot metadata', target: target('WORK', { id: 'w22' }), where: 'Snapshot metadata · 3/6', area: null, size: null, upNextOf: null, explore: null,
      status: 'open', byYou: false, doneText: null, doneAt: null, finish: null },
    { ref: 'pr:owner/repository#31377', reason: 'asked', action: 'review', title: 'Add metadata cache', at: '2026-10-13T08:00:00Z', workspaceId: 'ws1',
      why: 'riley asked for your review', target: PULL, where: null, area: 'owner/repository:plugin/storage', size: 'M', upNextOf: null, explore: null, status: 'open',
      byYou: false, doneText: null, doneAt: null, finish: null },
  ],
};

const VIEW: AssistantViewDto = {
  id: 'c0', assessing: 0, model: 'Claude Sonnet', running: false, waiting: [],
  items: [
    { id: 'u1', conversationId: 'c0', at: '2026-10-16T07:06:00Z', kind: 'USER', text: 'What should I look at first?', targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null },
    { id: 'r1', conversationId: 'c0', at: '2026-10-16T07:06:20Z', kind: 'REPLY', targets: { 'pr:owner/repository#31377': PULL, 'task:t1': target('TASK', { id: 't1' }) },
      text: 'Start with [#31377](pr:owner/repository#31377): it has waited 3 days and CI is green. Then answer reviewer-1 on task:t1.', notReady: false, receipt: null, list: null, draft: null, report: null },
    { id: 'c1', conversationId: 'c0', at: '2026-10-16T07:08:00Z', kind: 'RECEIPT', text: 'Started “Expose snapshot id in metadata”', targets: {}, notReady: false,
      receipt: { operation: 'START_TASK', outcome: 'DONE', detail: 'owner/repository · Claude Code Opus 5.5 · Auto-Draft PR', target: target('TASK', { id: 't9' }),
        page: null, turnId: 'turn-9', fix: null, words: 'start the snapshot id one' }, list: null, draft: null, report: null },
    { id: 'c2', conversationId: 'c0', at: '2026-10-16T07:08:01Z', kind: 'RECEIPT', text: 'Use the buttons: this one runs outside the sandbox', targets: {}, notReady: false,
      receipt: { operation: 'ANSWER_APPROVAL', outcome: 'REFUSED', detail: null, target: null, page: null, turnId: null, fix: 'BUTTONS', words: 'allow it' }, list: null, draft: null, report: null },
  ],
  rows: {},
};

// Relative to now, so a timeline's Today and Yesterday hold whenever the fixture runs.
const ago = (minutes: number): string => new Date(Date.now() - minutes * 60_000).toISOString();
const row = (fields: Pick<AssistantRowDto, 'ref' | 'kind' | 'title' | 'target'> & Partial<AssistantRowDto>): AssistantRowDto => ({
  key: null, state: null, ci: null, review: null, approvals: null, mine: false, mergeBlocked: false, youApproved: false, head: null, agent: null, epic: null, done: null, total: null, at: null, latest: null, ...fields,
});
const ROWS: Record<string, AssistantRowDto> = Object.fromEntries([
  row({ ref: 'pr:owner/repository#31377', kind: 'PULL', title: 'Add Iceberg metadata cache', target: PULL, key: '#31377', state: 'open', ci: 'passing',
    review: 'approved', approvals: 2, head: 'abc123', at: ago(20), latest: { by: 'marlo-t', text: 'approved these changes', at: ago(20) } }),
  row({ ref: 'pr:owner/repository#31402', kind: 'PULL', title: 'Retry Iceberg commit on conflict', target: target('PULL', { repo: 'owner/repository', number: 31402 }),
    key: '#31402', state: 'open', ci: 'failing', review: 'changes_requested', mine: true, at: ago(60 * 26) }),
  row({ ref: 'task:t1', kind: 'TASK', title: 'Expose snapshot id in metadata', target: target('TASK', { id: 't1' }), agent: 'Claude Code', state: 'waiting',
    at: ago(45), latest: { by: 'Claude Code', text: 'Which table should hold the **snapshot id**?', at: ago(45) } }),
  row({ ref: 'jira:cloud:10042', kind: 'JIRA', title: 'Expire snapshots by branch', target: target('JIRA', { id: '10042', connectionId: 'c1', cloudId: 'cloud' }),
    key: 'ICE-7', state: 'In progress', at: ago(60 * 24 * 3) }),
  row({ ref: 'work:w22', kind: 'WORK', title: 'Add a snapshot id column', target: target('WORK', { id: 'w22' }), epic: 'Iceberg write path', state: 'planned',
    at: ago(60 * 24 * 3 + 30) }),
  row({ ref: 'epic:LOCAL:w1', kind: 'EPIC', title: 'Iceberg write path', target: target('WORK', { id: 'w1' }), done: 3, total: 6 }),
].map(each => [each.ref, each]));
const REFS = ['pr:owner/repository#31377', 'pr:owner/repository#31402', 'task:t1', 'jira:cloud:10042', 'work:w22', 'epic:LOCAL:w1', 'pr:owner/repository#1'];
const listView = (style: AssistantListStyle, extra: AssistantRowDto[] = []): AssistantViewDto => {
  const list: AssistantItemDto = { id: 'l1', conversationId: 'c0', at: '2026-10-16T07:06:10Z', kind: 'LIST', text: 'Waiting on you', targets: {}, notReady: false,
    receipt: null, list: { style, refs: [...REFS, ...extra.map(each => each.ref)] }, draft: null, report: null };
  return { ...VIEW, items: [VIEW.items[0], list], rows: { ...ROWS, ...Object.fromEntries(extra.map(each => [each.ref, each])) } };
};

const notice = (id: string, kind: AppNotice['kind'], taskId: string, title: string): AppNotice => ({ delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
  id, kind, taskId, workspaceId: 'ws1', turnId: `turn-${taskId}`, reviewId: null, title, pullRequest: null, pullRequestTitle: null, changes: null,
  message: 'Permission needed', repository: 'owner/repository', laneId: 'claude', occurredAt: '2026-10-16T07:10:00Z',
});
const NOTICES = [notice('approval:a1', 'APPROVAL', 'task-1', 'Metadata cache'),
  { ...notice('finished:turn-2', 'TURN_FINISHED', 'task-2', 'Retry commit on conflict'), pullRequest: 'owner/repository#58' }];

const facts = (fields: Partial<DigestPull> = {}): DigestPull => ({
  number: 58, title: 'Retry commit on conflict', url: 'https://example.com/owner/repository/pull/58', state: 'open', draft: true, mine: true, author: 'you',
  head: 'abc1234', base: 'main', additions: 42, deletions: 7, files: 2, checks: [], approvers: [], youApproved: false, mergeBlocked: false, mergeable: true, canMerge: true,
  ...fields,
});
const passing = (name: string) => ({ name, state: 'successful' as const, url: null });
const digestOf = (noticeId: string, fields: Partial<ResultDigest> = {}): ResultDigest => ({ noticeId, host: 'GitHub', pull: null, review: null, report: null, options: [],
  asked: null, message: null, answer: null, ...fields });
/** What the backend tells of each result, by notice: the draft is ready to mark ready once its checks passed. */
const DIGESTS: Record<string, ResultDigest> = {
  'finished:turn-2': digestOf('finished:turn-2', { pull: facts({ checks: [passing('test'), passing('lint')] }),
    report: 'Retried the commit on a conflict with backoff. Tests cover a second conflict.' }),
};
const digests = (table: Record<string, ResultDigest>) => async (requests: DigestRequest[]) => requests.map(request => table[request.noticeId] ?? digestOf(request.noticeId));

const APPROVAL: AgentPendingApprovalDto = {
  approvalId: 'a1', taskId: 'task-1', turnId: 'turn-task-1', occurredAt: '2026-10-16T07:10:00Z', expiresAt: '2026-10-16T07:15:00Z',
  title: 'Run the focused Maven test',
  detail: './mvnw -pl :catalog test -Dtest=TestIcebergSnapshotId', approvalKind: 'COMMAND', scope: [], sandboxed: true,
  availableDecisions: ['ALLOW_ONCE', 'ALLOW_FOR_TASK', 'DENY'], actionable: true,
  source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: null, providerEventId: null },
};

/** A pick the user set aside until tomorrow. */
const SET_ASIDE: AgendaItemDto = { ...AGENDA.items[0], ref: 'work:w23', title: 'Drop the old metadata path', target: target('WORK', { id: 'w23' }), status: 'tomorrow' };

const RUNNING: RunningTask = {
  id: 'run-1', workspaceId: 'ws1', title: 'Expose snapshot id in metadata', repository: 'owner/repository', kind: 'REVIEW', targetId: 'r7', status: 'RUNNING',
  startedAt: '2026-10-16T07:20:00Z', expiresAt: null, pullRequestNumber: 31377, branch: 'feature/snapshot-id', parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
};

/** A step of the running review, as its event log holds it, started 12 s ago. */
const step = (sequence: number, argv: string, action: string, name: string | null): AgentEventEnvelope => ({
  schemaVersion: 2, eventId: `step-${sequence}`, sequence, taskId: RUNNING.id, turnId: 'review-turn', occurredAt: new Date(Date.now() - 12_000).toISOString(),
  source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: `step-${sequence}`, providerEventId: null },
  type: 'command',
  payload: { state: 'STARTED', argv: [argv], output: null, exitCode: null, truncated: false, cwd: '.', durationMs: null,
    actions: [{ kind: action, name, path: null, query: null }], description: null },
} as AgentEventEnvelope);

let history: AgentEventEnvelope[] = [];
let pages: string[] = [];

type Calls = {
  sent: unknown[][]; resolved: unknown[][]; opened: string[]; removed: string[]; stopped: number; cancelled: string[]; answered: string[];
  completed: unknown[][]; left: number; replied: unknown[][];
  /** How many times the answer under the bar went away. */
  closed: number;
};

/** `render(false)` puts the bar away, as Esc does; `render(true, request)` asks it as another place would. */
type Mounted = { host: HTMLElement; calls: Calls; render: (open: boolean, request?: AssistantRequest) => void; dispose: () => void };

function mount(view: AssistantViewDto = VIEW, failSends = 0, notices = NOTICES, running: RunningTask[] = [], replied: () => AssistantViewDto = () => view,
  completed: () => AssistantViewDto = () => view, scripted: Partial<Bridge> = {}, chatEnabled = true): Mounted {
  const calls: Calls = { sent: [], resolved: [], opened: [], removed: [], stopped: 0, cancelled: [], answered: [], completed: [], left: 0, replied: [], closed: 0 };
  let failures = failSends;
  history = [step(1, 'sed -n 1,100p IcebergMetadata.java', 'READ', 'IcebergMetadata.java')];
  pages = [];
  // Each mount starts as a fresh app does, with nothing read before it.
  forgetCached('seed:');
  // As the backend keeps them: a conversation begins with its first message, which titles it, and holds what its replies left.
  const views = new Map<string, AssistantViewDto>();
  const summaries: AssistantSummaryDto[] = [];
  let last: string | null = null;
  window.bridge = {
    ...composerReads,
    listAssistantConversations: async () => summaries.map(each => ({ ...each, running: views.get(each.id)?.running ?? false })),
    getAssistantConversation: async (id: string) => views.get(id) ?? { id, assessing: 0, model: null, running: false, waiting: [], items: [], rows: {} },
    sendAssistantMessage: async (...args: unknown[]) => {
      calls.sent.push(args);
      if (failures-- > 0) throw new Error("The backend is busy");
      const [id, text] = args as [string, string];
      const title = summaries.find(each => each.id === id)?.title ?? text;
      summaries.splice(0, summaries.length, { id, title, updatedAt: new Date().toISOString(), running: false }, ...summaries.filter(each => each.id !== id));
      views.set(id, { ...view, ...replied(), id });
      last = id;
      return { itemId: 'u2' };
    },
    stopAssistant: async () => { calls.stopped++; },
    retryAssistant: async () => ({ itemId: 'u1' }),
    getAgendaToday: async () => AGENDA,
    markAgendaItem: async () => AGENDA,
    openedPick: async () => {},
    homeDecisions: async () => [],
    recordHomeDecision: async () => {},
    cardThread: async () => null,
    listRunningTasks: async () => running,
    readAgentHistory: async (taskId: string): Promise<AgentHistoryPageDto> => {
      const events = taskId === RUNNING.id ? history : [];
      return { events, firstSequence: events[0]?.sequence ?? null, lastSequence: events.at(-1)?.sequence ?? null, beforeCursor: null, afterCursor: null, latestSequence: events.length };
    },
    readAgentPendingApprovals: async (taskId: string, turnId: string) => taskId === APPROVAL.taskId && turnId === APPROVAL.turnId ? [APPROVAL] : [],
    resolveAgentApproval: async (...args: unknown[]) => { calls.resolved.push(args); return {}; },
    recordAssistantAnswer: async (conversation: string, id: string) => {
      calls.answered.push(id);
      const previous = views.get(conversation);
      if (previous !== undefined) views.set(conversation, { ...previous, items: previous.items.map(item => item.report?.noticeId === `approval:${id}`
        ? { ...item, report: { ...item.report, outcome: 'ALLOWED', state: 'PROGRESS' } } : item) });
    },
    replyFromAssistant: async (...args: unknown[]) => { calls.replied.push(args); return { itemId: 'sent-1' }; },
    cancelAgentTurn: async (turnId: string) => { calls.cancelled.push(turnId); return {}; },
    completeAgentTask: async (...args: unknown[]) => {
      calls.completed.push(args);
      if (last !== null) views.set(last, { ...completed(), id: last });
      return {};
    },
    openAppNotice: async (id: string) => { calls.opened.push(id); },
    removeAppNotice: async (id: string) => { calls.removed.push(id); },
    findStoredPullRequest: async (): Promise<null> => null,
    getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }),
    readNoticeDigests: digests(DIGESTS),
    // My work reads the viewer's work; this fixture has none.
    getUserProfile: async () => null,
    listWorkspaces: async () => [],
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    onPullRequestsSynced: () => () => {},
    listJiraAttention: async () => [],
    fetchAuthoredIssues: async () => [],
    ...scripted,
  } as unknown as Bridge;
  const { host, root, dispose: disposeRoot } = createFixtureRoot();
  flushSync(() => root.render(
    <div className="browser-workspace">
      <div className="app-surfaces"><main style={{ height: '100vh', padding: 24, color: 'var(--muted-foreground)' }}>The page under the Assistant</main></div>
      <div className="ask-dock">
        <AskBar chatEnabled={chatEnabled} notices={notices} onScreen="pr:owner/repository#31377" onLeaveWebPage={() => {}}
          onPage={hash => { pages.push(hash); window.location.hash = hash; }} onOpened={() => { calls.left++; }} onActive={() => {}} />
      </div>
    </div>,
  ));
  const render = (open: boolean, request?: AssistantRequest) => {
    if (!open) {
      const inBar = host.querySelector('.ask-bar textarea');
      if (inBar !== null) press(inBar, 'Escape');
      return;
    }
    if (request === undefined) focusAskBar(true);
    else openAssistant(request);
  };
  let answering = false;
  const answer = new MutationObserver(() => {
    const now = host.querySelector('.ask-bar__panel') !== null;
    if (answering && !now) calls.closed++;
    answering = now;
  });
  answer.observe(host, { childList: true, subtree: true });
  render(true);
  return { host, calls, render, dispose: () => { answer.disconnect(); disposeRoot(); } };
}

/** Words in the answer's follow-up box while an answer shows, else in the bar, which asks anew. */
function type(host: HTMLElement, text: string): HTMLTextAreaElement {
  const input = host.querySelector<HTMLTextAreaElement>('.ask-bar__panel .agt-compose textarea') ?? element<HTMLTextAreaElement>('.ask-bar__field textarea', host, 'The bar must take words');
  changeInput(input, text);
  return input;
}

const press = (node: Element, key: string, shiftKey = false) =>
  node.dispatchEvent(new KeyboardEvent('keydown', { key, shiftKey, bubbles: true, cancelable: true }));
/** Return by itself, not the second of a double press. */
const enter = (input: HTMLElement) => { otherKey(input); return press(input, 'Enter'); };
const buttonIn = (node: ParentNode | null | undefined, text: string) => [...(node?.querySelectorAll<HTMLButtonElement>('button') ?? [])].find(button => button.textContent === text);

/** Clicks a decision card's arrow at its head's end, then the Open at its buttons' end, and says what each opened. */
function opensFromSheet(card: HTMLElement): string {
  const arrow = element<HTMLButtonElement>('.decision-card__title > button[aria-label^="Open"]', card, 'The head ends in an arrow that opens it');
  const open = [...card.querySelectorAll<HTMLButtonElement>('.decision-answer .assistant-actions button')].find(each => each.textContent?.startsWith('Open'));
  assert(open !== undefined && arrow.textContent === '' && arrow.getAttribute('aria-label') === open.textContent, `Both name what they open: ${arrow.getAttribute('aria-label')} ${open?.textContent}`);
  const opened: unknown[] = [];
  const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
  window.addEventListener('shifting:zoom-reference', listener);
  try {
    arrow.click();
    open.click();
  }
  finally { window.removeEventListener('shifting:zoom-reference', listener); }
  return JSON.stringify(opened);
}

/**
 * The bar rests at the window's top right. ⌘J lifts it to the top middle as an island with the caret in it, its spot outlined, and takes
 * the caret back; its grip drags it anywhere, the way back or a double-click puts it at the top middle again, and Esc folds it into its
 * spot. What the page shows goes with the words unless its chip is removed, each ask starts a conversation, and its answer opens under the
 * field with a box for a follow-up in the same one.
 */
async function asksFromTheBar(): Promise<void> {
  const view = mount();
  const bar = () => element<HTMLElement>('.ask-bar', view.host, 'The bar is on the page');
  const island = () => element<HTMLElement>('.ask-bar__island', view.host, 'The bar has its island');
  const place = (node: HTMLElement) => {
    const box = node.getBoundingClientRect();
    return `${Math.round(box.left)},${Math.round(box.top)} ${Math.round(box.width)}`;
  };
  // A press on the island's grip, moved by (dx, dy) and let go.
  const drag = (dx: number, dy: number) => {
    const grip = element<HTMLElement>('.ask-bar__grip', view.host, 'The island has a grip');
    const at = grip.getBoundingClientRect();
    const pointer = (type: string, x: number, y: number) =>
      grip.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, button: 0, pointerId: 1, clientX: x, clientY: y }));
    pointer('pointerdown', at.left + 20, at.top + 9);
    pointer('pointermove', at.left + 20 + dx, at.top + 9 + dy);
    pointer('pointerup', at.left + 20 + dx, at.top + 9 + dy);
  };
  try {
    await settle();
    view.render(false);
    await settle();
    // Under 1280 px the bar rests as its mark alone, so a narrow window's own top bars keep their room.
    const rest = place(bar());
    const { top, right, width } = bar().getBoundingClientRect();
    assert(top === 4 && Math.round(window.innerWidth - right) === 12 && width === (window.innerWidth < 1280 ? 32 : 300) && place(island()) === rest
      && view.host.querySelector('.ask-bar__field textarea') === null, `It rests at the top right: ${rest}, its island at ${place(island())}`);
    // With motion, Esc folds it first: what it held stays drawn, fading, while it returns to its spot, then it rests.
    focusAskBar();
    await settle();
    const media = window.matchMedia;
    window.matchMedia = query => query.includes('reduced-motion') ? { matches: false } as MediaQueryList : media.call(window, query);
    try {
      press(element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, '⌘J opens the bar'), 'Escape');
      await settle();
      assert(bar().classList.contains('is-closing') && view.host.querySelector('.ask-bar__field textarea') !== null, 'Esc folds the island first');
      await until(() => view.host.querySelector('.ask-bar__field.is-resting') !== null && !bar().classList.contains('is-closing'), 'It rests once folded');
    }
    finally { window.matchMedia = media; }
    focusAskBar();
    await settle();
    const input = element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, '⌘J opens the bar');
    const middle = `${Math.round((window.innerWidth - Math.min(640, window.innerWidth - 24)) / 2)},8 ${Math.min(640, window.innerWidth - 24)}`;
    assert(document.activeElement === input && place(island()) === middle && place(bar()) === rest && bar().classList.contains('is-focused'),
      `⌘J puts the caret in the bar, which jumps to the top middle and leaves its spot outlined: ${place(island())}, the spot at ${place(bar())}`);
    // Its grip drags it, inside the window, and keeps the caret where it was; the way back, or a double-click on the grip, returns it.
    drag(150, 150);
    await settle();
    const back = element<HTMLButtonElement>('.ask-bar__grip [aria-label="Back to the top middle"]', view.host, 'Moved, it offers the way back');
    const [x, y] = middle.split(' ')[0].split(',').map(Number);
    assert(place(island()) === `${x + 150},${y + 150} ${Math.min(640, window.innerWidth - 24)}` && back.checkVisibility() && document.activeElement === input,
      `The grip drags the island: ${place(island())}`);
    back.click();
    await settle();
    assert(place(island()) === middle && !back.checkVisibility(), `The way back puts it at the top middle: ${place(island())}`);
    drag(5000, -5000);
    await settle();
    assert(place(island()) === `${window.innerWidth - 8 - Math.min(640, window.innerWidth - 24)},8 ${Math.min(640, window.innerWidth - 24)}`,
      `It stays inside the window: ${place(island())}`);
    element<HTMLElement>('.ask-bar__grip', view.host, 'The island has a grip').dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
    await settle();
    assert(place(island()) === middle, `A double-click on the grip puts it back: ${place(island())}`);
    assert(bar().querySelector('.ctx-chip')?.textContent === '#31377', `What the page shows is a chip: ${bar().querySelector('.ctx-chip')?.textContent}`);
    // ⌘J again points at the page; with nothing on it to point at, it says so, and Esc leaves the bar as it was.
    focusAskBar();
    await settle();
    assert(view.host.querySelector('.ask-bar__pointing')?.textContent === 'Nothing here to point atesc to type', `⌘J again points at the page: ${view.host.querySelector('.ask-bar__pointing')?.textContent}`);
    press(input, 'Escape');
    await settle();
    assert(document.querySelector('.point-overlay') === null && document.activeElement === input, 'Esc leaves pointing and keeps the caret');

    enter(type(view.host, 'What should I look at first?'));
    await until(() => view.host.querySelector('.ask-bar__panel .assistant-talk') !== null, 'The answer opens under the bar');
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__panel .agt-compose textarea'), 'The answer takes the caret into its follow-up box');
    const [first, words, , onScreen] = view.calls.sent[0] as [string, string, string[], string | null];
    assert(words === 'What should I look at first?' && onScreen === 'pr:owner/repository#31377', `The words go with what is shown: ${JSON.stringify(view.calls.sent[0])}`);
    enter(type(view.host, 'And after that?'));
    await settle();
    assert(view.calls.sent[1]?.[0] === first && view.calls.sent[1]?.[1] === 'And after that?', 'The follow-up box goes on with the same conversation');
    press(element<HTMLTextAreaElement>('.ask-bar__panel .agt-compose textarea', view.host, 'The answer has its follow-up box'), 'Escape');
    await settle();
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__field textarea'), 'Esc in the follow-up box brings the field back, to ask anew');
    assert(view.host.querySelector('.ask-bar__panel') === null, 'The answer gives way to the field');

    element<HTMLButtonElement>('.ask-bar__field .ctx-chip button', view.host, 'The chip can be removed').click();
    changeInput(element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar keeps its field'), 'Plan my afternoon');
    enter(element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar keeps its field'));
    await settle();
    const third = view.calls.sent[2] as [string, string, string[], string | null];
    assert(third[0] !== first && third[1] === 'Plan my afternoon' && third[3] === null, `The bar asks anew, without the removed chip: ${JSON.stringify(third)}`);

    buttonIn(view.host.querySelector('.ask-bar__panel'), 'Open conversation')?.click();
    await settle();
    assert(window.location.hash === `#/assistant/${third[0]}` && view.host.querySelector('.ask-bar__panel') === null && view.calls.left === 1,
      `Open conversation goes to its page and puts the bar away: ${window.location.hash}`);
    focusAskBar();
    await settle();
    // Dropped elsewhere, it still folds into its spot, and opens at the top middle the next time.
    drag(150, 150);
    await settle();
    press(element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar opens again'), 'Escape');
    await settle();
    assert(view.host.querySelector('.ask-bar__field textarea') === null && place(island()) === rest, `Esc puts the bar away into its spot: ${place(island())}`);
    focusAskBar();
    await settle();
    assert(place(island()) === middle, `It opens at the top middle again: ${place(island())}`);
    press(element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar opens again'), 'Escape');
    await settle();
  }
  finally {
    view.dispose();
    window.location.hash = '';
  }
}

/** The box's buttons say what Enter does, the guess lit; the list under it has the newest conversations, or the ones typed words match. */
async function offersWhatEnterDoes(): Promise<void> {
  const at = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
  const past = [
    { id: 'p1', title: 'Home page loads slowly', updatedAt: at(60), running: false },
    { id: 'p2', title: 'Upload retries on client errors', updatedAt: at(120), running: true },
    { id: 'p3', title: 'Which pull requests can merge?', updatedAt: at(180), running: false },
    { id: 'p4', title: 'Old snapshot cleanup', updatedAt: at(240), running: false },
  ];
  const view = mount(VIEW, 0, [], [], undefined, undefined, { listAssistantConversations: async () => past,
    listWorkspaces: async () => [workspaceFixture({ id: 'ws2', monitoredOwner: 'acme', monitoredRepo: 'gateway' })] });
  const titles = () => [...view.host.querySelectorAll('.ask-bar__choice .ask-bar__choice-title')].map(each => each.textContent);
  const intents = () => [...view.host.querySelectorAll<HTMLButtonElement>('.ask-bar__field button[aria-pressed]')];
  const lit = () => intents().filter(each => each.getAttribute('aria-pressed') === 'true').map(each => each.firstElementChild?.nextSibling?.textContent).join();
  const intent = (name: string) => {
    const found = intents().find(each => each.textContent?.startsWith(name));
    assert(found !== undefined, `The bar has ${name}: ${intents().map(each => each.textContent).join()}`);
    return found;
  };
  const field = () => element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar has its field');
  // An answer takes the field's place, so new words start with New question.
  const write = async (words: string) => {
    buttonIn(view.host.querySelector('.ask-bar__panel'), 'New question')?.click();
    await settle();
    field().focus();
    changeInput(field(), words);
    await settle();
  };
  const sent = (index: number) => view.calls.sent[index] as [string, string, string[], string | null, string, unknown, unknown, string | undefined];
  try {
    focusAskBar();
    await until(() => titles().length === 3, `An empty bar lists the newest conversations: ${JSON.stringify(titles())}`);
    assert(JSON.stringify(titles()) === JSON.stringify(['Home page loads slowly', 'Upload retries on client errors', 'Which pull requests can merge?'])
      && buttonIn(view.host.querySelector('.ask-bar__choices'), 'All conversations') !== undefined, `The three newest, and the way to all: ${JSON.stringify(titles())}`);
    assert(JSON.stringify(intents().map(each => each.textContent)) === '["New task","Draft firstTab","Just answer⌘↵"]' && lit() === '',
      `What words can do is buttons in the box, none lit yet: ${JSON.stringify(intents().map(each => each.textContent))} ${lit()}`);
    assert(view.host.querySelector('.ask-bar__choice.is-chosen') === null, 'No row under the field looks like where words go');

    await write('why does Home load slowly?');
    assert(lit() === 'Just answer' && JSON.stringify(titles()) === '["Home page loads slowly"]', `A question lights Just answer, and lists the conversation it matches: ${lit()} ${titles()}`);
    enter(field());
    await until(() => view.calls.sent.length === 1, 'Enter does what is lit');
    assert(sent(0)[1] === 'why does Home load slowly?' && sent(0)[7] === 'ANSWER', `It sends what was lit: ${JSON.stringify(sent(0))}`);
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__panel textarea'), 'The answer takes the caret');
    focusAskBar();
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__field textarea'), '⌘J from an answer goes back to asking anew');

    await write('make Home read its cards together');
    assert(lit() === 'New task', `Other words light New task: ${lit()}`);
    enter(field());
    await until(() => view.calls.sent.length === 2, 'Enter starts the task');
    assert(sent(1)[7] === 'TASK' && sent(1)[0] !== sent(0)[0], `A task asks in a conversation of its own: ${JSON.stringify(sent(1))}`);

    await write('slowly again');
    press(field(), 'ArrowDown');
    await settle();
    assert(view.host.querySelector('.ask-bar__choice.is-chosen')?.textContent?.includes('Home page loads slowly') === true, '↓ goes from the words to the conversations');
    enter(field());
    await until(() => view.calls.sent.length === 3, 'A conversation the words match takes them');
    assert(sent(2)[0] === 'p1' && sent(2)[1] === 'slowly again' && sent(2)[7] === undefined, `They go on in that conversation: ${JSON.stringify(sent(2))}`);

    await write('start the docs fix');
    field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true }));
    await until(() => view.calls.sent.length === 4, '⌘↵ sends at once');
    assert(sent(3)[7] === 'ANSWER', `⌘↵ is always Just answer: ${JSON.stringify(sent(3))}`);

    await write('make Week load its lists together');
    press(field(), 'Tab');
    await until(() => view.calls.sent.length === 5, 'Tab asks at once');
    assert(sent(4)[1] === 'make Week load its lists together' && sent(4)[7] === 'BRIEF', `Tab asks for the task as a draft to look over: ${JSON.stringify(sent(4))}`);

    // A button sends the words it is pressed with; pressed first, it stays lit for the words to come.
    await write('make Month load its lists together');
    intent('Just answer').click();
    await until(() => view.calls.sent.length === 6, 'A button sends the words at once');
    assert(sent(5)[7] === 'ANSWER', `It does what it says: ${JSON.stringify(sent(5))}`);
    await write('');
    intent('New task').click();
    await settle();
    assert(lit() === 'New task' && view.calls.sent.length === 6, 'Pressed with nothing typed, it waits lit');
    await write('why does Home load slowly?');
    assert(lit() === 'New task', `It stays over the guess: ${lit()}`);
    enter(field());
    await until(() => view.calls.sent.length === 7, 'Enter does what was picked');
    assert(sent(6)[7] === 'TASK', `The pick wins: ${JSON.stringify(sent(6))}`);

    // A repository picked under the box is said in front of a task's words.
    await write('drop the old cache');
    element<HTMLButtonElement>('.ask-bar__field .agt-compose__under [aria-label^="Repository"]', view.host, 'The repository is a button under the box').click();
    const repositories = () => view.host.querySelector('[aria-label="Choose a repository"][role="listbox"]');
    const gateway = () => [...repositories()?.querySelectorAll('button') ?? []].find(each => each.textContent?.includes('acme/gateway'));
    await until(() => gateway() !== undefined, 'It lists the watched repositories');
    press(element('[aria-label="Choose a repository"] [role="option"]', view.host, 'The list has its rows'), 'Escape');
    await settle();
    assert(repositories() === null && view.host.querySelector('.ask-bar__field textarea') !== null, 'Esc closes the list, and the bar stays');
    element<HTMLButtonElement>('.ask-bar__field .agt-compose__under [aria-label^="Repository"]', view.host, 'The button stays').click();
    await until(() => gateway() !== undefined, 'It opens again');
    gateway()?.click();
    await settle();
    enter(field());
    await until(() => view.calls.sent.length === 8, 'Enter starts the task');
    assert(sent(7)[1] === 'In acme/gateway: drop the old cache' && sent(7)[7] === 'TASK', `The task is told its repository: ${JSON.stringify(sent(7))}`);
    assert(view.calls.sent[7][10] === 'drop the old cache', `A repository's name is not the user's words: ${JSON.stringify(sent(7))}`);
  }
  finally { view.dispose(); }
}

/** A part of a page the bar can point at, as a pull request page registers its header, files and picked lines. */
function Pointable({ target, children }: { target: PointTarget; children: ReactNode }) {
  const element = useRef<HTMLDivElement>(null);
  usePointTarget(element, target);
  return <div ref={element} style={{ margin: 12, padding: 12, border: '1px solid var(--border)' }}>{children}</div>;
}

const POINTED: PointTarget[] = [
  { kind: 'pull', ref: 'pr:owner/repository#87', label: '#87 Retry uploads after a timeout' },
  { kind: 'file', ref: 'pr:owner/repository#87', label: 'retry.ts', excerpt: '@@ -40,3 +40,5 @@\n-  return await put(file);' },
  { kind: 'lines', ref: 'pr:owner/repository#87', label: 'retry.ts · lines 40–41', excerpt: '40 return await put(file);\n41 } catch (error) {' },
];

/**
 * ⌘J puts the caret in the bar and ⌘J again letters what the page lets it point at; a letter or a click picks, its verbs lead, and what was
 * picked goes with the words as a ref. A selection made before ⌘J is picked at once.
 */
async function pointsAtThingsOnThePage(): Promise<void> {
  const view = mount(VIEW);
  const page = createFixtureRoot();
  flushSync(() => page.root.render(
    <div style={{ position: 'fixed', top: 120, left: 24, width: 480 }}>
      {POINTED.map(target => <Pointable key={target.kind} target={target}><code>{target.label}</code></Pointable>)}
    </div>));
  const field = () => element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar has its field');
  const hints = () => [...document.querySelectorAll('.point-hint')].map(hint => hint.textContent);
  const chip = () => view.host.querySelector('[aria-label="Leave what you pointed at out"]')?.closest('.ctx-chip')?.textContent ?? null;
  const verbs = () => [...view.host.querySelectorAll('.ask-bar__choice .ask-bar__choice-title')].map(each => each.textContent);
  const lit = () => [...view.host.querySelectorAll('.ask-bar__field [aria-pressed="true"]')].map(each => each.textContent).join();
  const pointables = () => [...page.host.querySelectorAll<HTMLElement>('div[style] > div')];
  const cover = document.createElement('div');
  try {
    focusAskBar();
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__field textarea'), '⌘J puts the caret in the bar');
    focusAskBar();
    await until(() => hints().length === 3, `⌘J again letters what can be pointed at: ${JSON.stringify(hints())}`);
    assert(JSON.stringify(hints()) === '["A","S","D"]', `Home row first, top to bottom: ${JSON.stringify(hints())}`);
    assert(view.host.querySelectorAll('.ask-bar__choice').length === 0, 'The list gives way while letters show, so nothing is under it');
    assert(view.host.querySelector('.ask-bar.is-pointing .ask-bar__pointing')?.textContent === 'Press ASD to ask about what it marksesc to type',
      `The bar says where keys go: ${view.host.querySelector('.ask-bar__pointing')?.textContent}`);
    press(field(), 'd');
    await until(() => chip() !== null, 'A letter picks');
    assert(chip() === 'retry.ts · lines 40–41' && hints().length === 0, `The bar names what was picked, and the letters go: ${chip()}`);
    assert(JSON.stringify(verbs()) === '["Fix these lines","Explain these lines","Write a test for these lines"]', `Its verbs lead: ${JSON.stringify(verbs())}`);
    changeInput(field(), 'keep retrying 429');
    await settle();
    assert(verbs()[0] === 'Fix these lines: keep retrying 429', `Typed words follow the verb's: ${verbs()[0]}`);
    press(field(), 'ArrowDown');
    await settle();
    enter(field());
    await until(() => view.calls.sent.length === 1, '↓ then ↵ does the first verb');
    const [, text, , , , , , intent, target] = view.calls.sent[0];
    assert(text === 'Fix these lines: keep retrying 429' && intent === 'TASK'
      && JSON.stringify(target) === JSON.stringify({ ref: POINTED[2].ref, label: POINTED[2].label, excerpt: POINTED[2].excerpt }),
    `It goes as a ref with the code the page shows: ${JSON.stringify(view.calls.sent[0])}`);
    await until(() => chip() === null, 'Sent, the pick goes with the words');

    // Esc leaves the letters, and the bar keeps the caret; a click picks too.
    buttonIn(view.host.querySelector('.ask-bar__panel'), 'New question')?.click();
    await until(() => document.activeElement === view.host.querySelector('.ask-bar__field textarea'), 'New question takes the caret to the field');
    focusAskBar();
    await until(() => hints().length === 3, 'The letters come back');
    press(field(), 'Escape');
    await settle();
    assert(hints().length === 0 && chip() === null && view.host.querySelector('.ask-bar.is-focused') !== null, 'Esc leaves without picking');
    focusAskBar();
    await until(() => hints().length === 3, 'And again');
    pointables()[0].dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true }));
    await until(() => chip() !== null, 'A click picks');
    const { sendAssistantMessage } = window.bridge;
    window.bridge.sendAssistantMessage = async (...args) => { view.calls.sent.push(args); throw new Error('The backend is busy'); };
    element<HTMLButtonElement>('.ask-bar__choice', view.host).click();
    await until(() => view.host.querySelector('.assistant-error') !== null && chip() !== null, 'Its verb was refused, with no words of the user’s own');
    window.bridge.sendAssistantMessage = sendAssistantMessage;
    assert(field().value === '' && lit() === '', `and picks nothing for the next ones: ${lit()}`);
    assert(chip() === '#87 Retry uploads after a timeout' && JSON.stringify(verbs()) === '["Explain this pull request","Start a task on this pull request"]',
      `What was clicked, with its own verbs: ${chip()} ${JSON.stringify(verbs())}`);
    field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', repeat: true, bubbles: true, cancelable: true }));
    await settle();
    assert(chip() !== null, 'Backspace held down to clear the words keeps the pick');
    press(field(), 'Backspace');
    await until(() => chip() === null, 'Backspace in the empty box takes the pick away');

    // Words selected on the page before ⌘J are what the message is about.
    press(field(), 'Escape');
    await settle();
    window.getSelection()?.selectAllChildren(pointables()[1]);
    focusAskBar();
    await until(() => chip() === 'retry.ts · selection', `The selection is picked at once: ${chip()}`);
    assert(hints().length === 0, 'With no letters');
    // The caret comes a task later, and only from there ⌘J shows letters.
    await until(() => document.activeElement === field(), 'And the bar has the caret');

    // Something drawn over a thing, such as a task open over Home, keeps its letter off it.
    cover.style.cssText = 'position: fixed; top: 100px; left: 0; width: 600px; height: 80px; background: var(--background)';
    document.body.append(cover);
    focusAskBar();
    await until(() => hints().length === 2, `What is under something else gets no letter: ${JSON.stringify(hints())}`);
    press(field(), 'Escape');
    await settle();
  }
  finally {
    cover.remove();
    window.getSelection()?.removeAllRanges();
    page.dispose();
    view.dispose();
  }
}

/** With the Assistant off, the bar is the way to turn it on. */
async function offersSetUpWithChatOff(): Promise<void> {
  const view = mount(VIEW, 0, [], [], undefined, undefined, {}, false);
  try {
    await settle();
    const link = element<HTMLAnchorElement>('.ask-bar a', view.host, 'The bar links to set-up');
    assert(link.textContent === 'Set up the Assistant' && link.getAttribute('href') === settingsRoute('assistant') && view.host.querySelector('.ask-bar textarea') === null,
      `It goes to Settings › Assistant: ${link.textContent} ${link.getAttribute('href')}`);
  }
  finally { view.dispose(); }
}

async function sendsWordsToARepository(): Promise<void> {
  let repositories = [workspaceFixture({ id: 'ws2', monitoredOwner: 'acme', monitoredRepo: 'gateway' }),
    workspaceFixture({ id: 'ws1', monitoredOwner: 'owner', monitoredRepo: 'repository' }),
    workspaceFixture({ id: 'ws4', monitoredOwner: 'fork', monitoredRepo: 'gateway' })];
  const view = mount(VIEW, 0, NOTICES, [], undefined, undefined, { listWorkspaces: async () => repositories } as unknown as Partial<Bridge>);
  const options = () => [...view.host.querySelectorAll('.agt-mentions [role="option"]')].map(option => option.textContent ?? '');
  try {
    await settle();
    let input = type(view.host, '@re');
    await settle();
    assert(JSON.stringify(options()) === '["@repo-Send this message to a watched repository"]', `@ offers only @repo-: ${options()}`);
    enter(input);
    await settle();
    assert(input.value === '@repo-' && JSON.stringify(options()) === '["owner/repository","acme/gateway","fork/gateway"]',
      `@repo- lists the watched repositories, the one on screen first: ${input.value} ${options()}`);
    changeInput(input, '@repo-gate');
    await settle();
    assert(JSON.stringify(options()) === '["acme/gateway","fork/gateway"]', `Typing filters by any part of the name: ${options()}`);
    changeInput(input, '@repo-acme/gate');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-acme/gateway ' && view.calls.sent.length === 0, `A name two repositories share keeps its owner: ${input.value}`);
    changeInput(input, '@repo-');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-repository ' && view.calls.sent.length === 0, `Choosing a repository adds its name without sending: ${input.value}`);
    changeInput(input, `${input.value}fix #7, keep it small`);
    await settle();
    assert(view.host.querySelector('.agt-mentions') === null, 'Words after the repository close the list');
    enter(input);
    await settle();
    assert(view.calls.sent[0]?.[1] === '@repo-repository fix #7, keep it small', `Enter sends the words for the repository: ${view.calls.sent[0]}`);
    buttonIn(view.host.querySelector('.ask-bar__panel'), 'New question')?.click();
    await settle();
    input = element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'New question brings the field back');
    input.focus();
    changeInput(input, '@repo-repository /co');
    await settle();
    assert(JSON.stringify(options()) === '["/contributeFind one small, worthwhile improvement"]', `/ after the repository offers contribute: ${options()}`);
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-repository /contribute '
      && JSON.stringify(options().map(text => /^[a-z]+/.exec(text)?.[0])) === '["bug","performance","cleanup","tests","docs","series"]',
      `After /contribute, it offers its focus words: ${input.value} ${options()}`);
    changeInput(input, '/co');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '/contribute ' && JSON.stringify(options()) === '["owner/repository","acme/gateway","fork/gateway"]',
      `/contribute first asks for a repository: ${input.value} ${options()}`);
    changeInput(input, '/contribute @repo-ository');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '/contribute @repo-repository ' && options().length === 6, `Then its focus words: ${input.value} ${options()}`);
    changeInput(input, '/contribute @repo-repository series ');
    await settle();
    assert(options().length === 5, `A series takes one of the kinds too: ${options()}`);
    changeInput(input, '/contribute @repo-repository cl');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '/contribute @repo-repository cleanup ' && (view.calls.sent.length as number) === 1, `Enter completes the focus: ${input.value}`);
    input.blur();
    input.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    repositories = [workspaceFixture({ id: 'ws3', monitoredOwner: 'acme', monitoredRepo: 'new-project' })];
    input.focus();
    input.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    changeInput(input, '@repo-');
    await settle();
    assert(JSON.stringify(options()) === '["acme/new-project"]', `Returning to the composer refreshes watched repositories: ${options()}`);
  }
  finally { view.dispose(); }
}

async function picksStoredItems(): Promise<void> {
  const searched: unknown[][] = [];
  const view = mount(VIEW, 0, NOTICES, [], undefined, undefined, {
    listWorkspaces: async () => [],
    searchComposerItems: async (...args: unknown[]) => {
      searched.push(args);
      return args[0] === 'PR'
        ? [{ ref: 'pr:owner/project#12', title: 'Retry the commit on conflict', number: '#12', where: 'owner/project', at: '2026-11-25T08:00:00Z' }]
        : [{ ref: 'jira:cloud:10042', title: 'Expire snapshots', number: 'ICE-7', where: 'ICE', at: '2026-11-25T08:00:00Z' }];
    },
  } as unknown as Partial<Bridge>);
  const options = () => [...view.host.querySelectorAll('.agt-mentions [role="option"]')].map(option => option.textContent ?? '');
  const blue = () => [...view.host.querySelectorAll('.agt-compose__highlights .agt-compose__reference')].map(each => each.textContent);
  try {
    await settle();
    const input = type(view.host, 'Compare pr:ret');
    await until(() => options().length === 1, 'pr: lists stored pull requests');
    assert(view.host.querySelector('.agt-mentions')?.getAttribute('aria-label') === 'Pull requests' && options()[0] === 'Retry the commit on conflict#12 · owner/project'
      && JSON.stringify(searched.at(-1)) === '["PR","ret",null]', `The Assistant searches every repository: ${options()} ${JSON.stringify(searched)}`);
    enter(input);
    await settle();
    assert(input.value === 'Compare Retry the commit on conflict #12 ' && JSON.stringify(blue()) === '["Retry the commit on conflict #12"]' && view.calls.sent.length === 0,
      `A pick shows its title and number in blue without sending: ${input.value} ${blue()}`);
    changeInput(input, `${input.value}with jira:ice`);
    await until(() => options().length === 1 && view.host.querySelector('.agt-mentions')?.getAttribute('aria-label') === 'Jira tickets', 'jira: lists cached tickets');
    enter(input);
    await settle();
    assert(JSON.stringify(blue()) === '["Retry the commit on conflict #12","Expire snapshots ICE-7"]', `Each pick stays blue: ${blue()}`);
    enter(input);
    await settle();
    assert(view.calls.sent[0]?.[1] === 'Compare [Retry the commit on conflict #12](pr:owner/project#12) with [Expire snapshots ICE-7](jira:cloud:10042)',
      `The message carries each pick's ref link: ${view.calls.sent[0]}`);
  }
  finally { view.dispose(); }
}

/** A finished review, just older than the finished task. */
const FINISHED_REVIEW: AppNotice = { ...notice('finished:review', 'TURN_FINISHED', 'review-task', 'Review acme/warehouse#42'), reviewId: 'r9',
  repository: 'acme/warehouse', pullRequest: 'acme/warehouse#42', pullRequestTitle: 'Cache table statistics between queries', branch: 'feature/table-stats',
  changes: { update: false, commits: 3, files: 6, additions: 432, deletions: 176 }, occurredAt: '2026-10-16T07:09:00Z' };
const DRAFTED: AppNotice = { ...notice('finished:draft', 'TURN_FINISHED', 'task-5', 'Update the install guide'), pullRequest: 'owner/repository#58',
  message: 'Draft PR #58 · checks running', changes: { update: false, commits: 1, files: 2, additions: 42, deletions: 7 }, occurredAt: '2026-10-16T07:11:00Z' };
const FAILED: AppNotice = { ...notice('failure:task-6', 'FAILURE', 'task-6', 'Update API docs'), message: '2 checks failing', occurredAt: '2026-10-16T07:08:00Z' };
/** A review notice as the backend sends it, with the report its Ask reads; previews use their own ids, so receipts of the scenarios stay theirs. */
const previewed = (each: AppNotice, id: string): AppNotice => ({ ...each, id, report: { delivery: each.delivery, deliveryReason: each.deliveryReason, state: 'RESULT_READY',
  noticeId: id, target: target('REVIEW', { id: each.reviewId ?? each.taskId }), sourceTurnId: 'turn-preview', assessment: null, outcome: null, evidence: [], ruleActions: [] } });

const REVIEWED: DigestReview = {
  reviewedHead: 'abc1234', currentHead: 'abc1234', filesRead: 6, filesChanged: 6, complete: true, omissions: [], warnings: [],
  commands: [{ command: 'pnpm test --filter stats', exitCode: 0 }], handled: 0, fixTask: null,
  findings: [
    { id: 'f1', label: 'F-1', title: 'Statistics go stale after a write',
      body: 'A write does not drop the cached statistics, so the next query plans with old row counts. Call `cache.invalidate(table)` after `commit()`. '
        + 'The same holds for the `iceberg.statistics-refresh-interval` path, which only runs hourly.',
      severity: 'high', path: 'src/stats/cache.ts', line: 142, outdated: false, version: 2, revision: 1, ran: 'pnpm vitest run stats.spec.ts · exit 1' },
    // As real reviews name them: a path far longer than a card is wide.
    { id: 'f2', label: 'F-2', title: 'The cache has no size limit', body: 'Every table adds an entry that is never evicted.', severity: 'medium',
      path: 'engine/core/src/main/java/io/example/sql/analyzer/statistics/cache/TableStatisticsCacheInvalidation.java', line: 88, outdated: false, version: 1, revision: 1, ran: null },
    { id: 'f3', label: 'F-3', title: 'Nit: The release note still links the issue placeholder', body: 'Link the issue itself.', severity: null, path: null, line: null,
      outdated: false, version: 1, revision: 1, ran: null },
    { id: 'f4', label: 'F-4', title: 'Suggestion: Test a refresh during a write', body: 'Nothing covers a refresh racing a write.', severity: 'low', path: 'src/stats/cache.spec.ts',
      line: 12, outdated: false, version: 1, revision: 1, ran: null },
    { id: 'f5', label: 'F-5', title: 'Nit: Name the statistics key once', body: 'The key is built in two places.', severity: null, path: 'src/stats/key.ts', line: 4,
      outdated: false, version: 1, revision: 1, ran: null },
  ],
};
const RESULT_DIGESTS: Record<string, ResultDigest> = {
  'finished:review': digestOf('finished:review', { review: REVIEWED, pull: facts({ number: 42, title: 'Cache table statistics between queries', draft: false, mine: false,
    author: 'maria', head: 'abc1234', url: 'https://example.com/acme/warehouse/pull/42' }) }),
  'finished:draft': digestOf('finished:draft', { pull: facts({ checks: [passing('test'), passing('lint'), { name: 'e2e', state: 'pending', url: null }] }),
    report: 'Updated the install guide for the new flags. Screenshots are next.' }),
};
const BASE_REVIEW = reviewFixture();
const FULL_REVIEW = reviewFixture({
  id: 'r9', workspaceId: 'ws1', repo: 'acme/warehouse', number: 42, sourceTaskId: null, draft: null, messages: [],
  observedHeadSha: REVIEWED.currentHead, task: { ...BASE_REVIEW.task, laneLabel: 'Claude' },
  runs: BASE_REVIEW.runs.map(run => ({ ...run, headSha: REVIEWED.reviewedHead,
    steps: run.steps.map(step => ({ ...step, validation: step.validation === null ? null : {
      ...step.validation, selectedFindingIds: REVIEWED.findings.map(finding => finding.id),
    } })) })),
  findings: REVIEWED.findings.map(finding => ({ ...finding, runId: BASE_REVIEW.runs[0].id, origin: 'AUTOMATIC', side: finding.path === null ? null : 'RIGHT',
    startLine: finding.line, endLine: finding.line, range: finding.line === null ? null : `R${finding.line}`,
    excerpt: [], evidence: [], state: 'OPEN', stateReason: null, validatedHeadSha: 'abc1234', updatedAt: '2026-10-16T07:09:00Z', memories: [],
    walkthrough: finding.id === 'f1' ? [
      '**Input:** a table with 10 rows whose statistics are cached, then one row written.',
      '',
      '1. `src/stats/cache.ts:142`',
      '   ```ts',
      '   cache.set(table, stats)',
      '   ```',
      '   The write keeps the cached entry.',
      '2. `src/stats/planner.ts:30`',
      '   ```ts',
      '   const rows = cache.get(table).rows',
      '   ```',
      '   The planner reads 10 rows.',
      '',
      '**Expected:** 11 rows.',
      '**Actual (executed at head):** 10 rows.',
      '',
      '**Fix:** drop the entry after the commit.',
    ].join('\n') : null })),
});

async function waitsInLineWhileItAnswers(): Promise<void> {
  let replying = true;
  const sent = () => view.calls.sent.length;
  const queued: AssistantItemDto = { id: 'q1', conversationId: 'c0', at: '2026-10-16T07:09:00Z', kind: 'USER', text: 'and start the docs fix with Codex', targets: {},
    notReady: false, receipt: null, list: null, draft: null, report: null };
  // As the backend keeps them: the first reply runs until the test ends it, and the second message waits in line behind it.
  const view = mount(VIEW, 0, [], [], undefined, undefined, {
    listAssistantConversations: async () => [],
    getAssistantConversation: async (id: string) => sent() === 0 ? { id, assessing: 0, model: null, running: false, waiting: [], items: [], rows: {} }
      : { ...VIEW, id, running: replying, items: sent() > 1 ? [...VIEW.items, queued] : VIEW.items, waiting: sent() > 1 && replying ? [queued.id] : [] },
  });
  try {
    await settle();
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    assert(view.calls.sent.length === 1 && view.host.querySelector('.ask-bar__panel .assistant-replying') !== null, 'The first message is being answered');
    element<HTMLButtonElement>('.ask-bar__panel .ctx-chip button', view.host, 'A follow-up says what goes with it').click();
    await settle();
    const input = type(view.host, queued.text);
    assert(view.host.querySelector('button[aria-label="Send after the current reply"]') !== null, 'Send stays while it answers');
    enter(input);
    await settle();
    const [first, second] = view.calls.sent;
    assert(Number(view.calls.sent.length) === 2 && second[1] === queued.text && second[0] === first[0] && second[3] === null && String(input.value) === '',
      `A message sent meanwhile goes at once, to the same conversation, with what was on screen then: ${JSON.stringify(second)}`);
    assert(view.host.querySelector('.agt-user.is-waiting .agt-user__bubble')?.textContent === queued.text
      && view.host.querySelector('.assistant-waiting-note')?.textContent === 'Answers after the current reply', 'It shows in line, marked as such');
    assert(view.host.querySelector('.assistant-waiting-line')?.textContent === '1 waiting · answers after the current reply', 'The composer says one waits');
    const thinking = view.host.querySelector('.ask-bar__panel .assistant-replying');
    const waitingBubble = view.host.querySelector('.agt-user.is-waiting');
    assert(thinking !== null && waitingBubble !== null && (thinking.compareDocumentPosition(waitingBubble) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0,
      'Thinking stands under the message being answered, above the one waiting');
    replying = false;
    window.dispatchEvent(new Event('focus'));
    await settle();
    assert(view.host.querySelector('.agt-user.is-waiting') === null && view.host.querySelector('.assistant-waiting-line') === null, 'Once answered, nothing waits');
  }
  finally { view.dispose(); }
}

async function showsAListAsRowsCardsOrATimeline(): Promise<void> {
  const view = mount(listView('ROWS'), 0, []);
  try {
    await settle();
    enter(type(view.host, 'What is waiting on me?'));
    await settle();
    const list = element<HTMLElement>('.assistant-talk .assistant-items', view.host, 'The list shows in the conversation');
    assert(list.querySelector('.assistant-items__title')?.textContent === 'Waiting on you' && list.querySelector('.assistant-items__count')?.textContent === '6',
      'Its header names it and counts what Shifting still holds');
    const switches = [...list.querySelectorAll<HTMLButtonElement>('.assistant-items__head .card-iconbtn')];
    const pressed = () => switches.map(button => button.getAttribute('aria-pressed'));
    assert(JSON.stringify(switches.map(button => button.getAttribute('aria-label'))) === '["Show as rows","Show as cards","Show as timeline"]', 'Three style switches');
    assert(JSON.stringify(pressed()) === '["true","false","false"]', 'The assistant picked rows');
    assert(switches.every(button => getComputedStyle(button).borderStyle === 'none'), 'The switches are borderless icon buttons');

    const lines = [...list.querySelectorAll<HTMLElement>('.assistant-row')];
    assert(lines.length === 7 && lines.every(line => line.getBoundingClientRect().height === 32), `Rows are one line each: ${lines.map(line => line.getBoundingClientRect().height)}`);
    assert(lines[0].getAttribute('title') === 'owner/repository #31377 · Add Iceberg metadata cache', `A row's tooltip says where it lives: ${lines[0].getAttribute('title')}`);
    const [mine, red, task, ticket, work, epic, gone] = lines;
    assert(mine.textContent?.includes('#31377') === true && mine.querySelector('[title="Checks passing"]') !== null
      && mine.querySelector('[title="2 approvals"]')?.textContent === '2', `A pull request shows its checks and approvals: ${mine.textContent}`);
    assert(mine.querySelector('[title="Review decision: approved"]') !== null, 'And its review decision');
    assert(red.querySelector('[title="Checks failing"]') !== null && red.querySelector('[title="Review decision: changes requested"]') !== null, 'Red checks and changes requested');
    assert(task.querySelector('[title="Agent: Claude Code"]') !== null && task.querySelector('[title="Waiting for your answer"] .assistant-dot')?.getBoundingClientRect().width === 8,
      'A task shows its agent and phase, its waiting dot drawn');
    assert(ticket.querySelector('.card-key')?.textContent === 'ICE-7' && ticket.querySelector('[title="Status: In progress"]')?.textContent === 'In progress',
      'A ticket shows its key and status');
    assert(work.querySelector('[title="Epic: Iceberg write path"]') !== null && work.querySelector('.pill') === null, 'A work item shows its Epic');
    assert(epic.querySelector('[title="3 of 6 done"]')?.textContent === '3/6', 'An Epic shows done of total');
    assert(gone.classList.contains('is-gone') && gone.textContent === '#1Gone' && gone.getAttribute('role') === null, `A ref that is gone draws as gone: ${gone.textContent}`);
    const bold = () => [...list.querySelectorAll('*')].filter(node => Number(getComputedStyle(node).fontWeight) > 400).map(node => node.className);
    assert(bold().length === 0, `Nothing in a list is bold: ${bold().join(', ')}`);

    switches[1].click();
    await settle();
    assert(JSON.stringify(pressed()) === '["false","true","false"]', 'The switch moves to cards');
    const cards = [...list.querySelectorAll<HTMLElement>('.assistant-item-card')];
    assert(cards.length === 6 && cards.every(card => card.classList.contains('card') && card.getAttribute('role') === 'button'), 'Each item is a card of the shared base');
    assert(list.querySelectorAll('.assistant-row.is-gone').length === 1, 'The gone ref stays a line among the cards');
    const strips = cards.map(card => card.querySelector('.assistant-item-card__strip .pill')?.textContent ?? null);
    assert(JSON.stringify(strips) === '["Approved","Changes requested","Waiting","In progress","Planned",null]', `Where each stands is in the strip: ${JSON.stringify(strips)}`);
    const types = cards.map(card => card.querySelector('.assistant-item-card__strip')?.textContent ?? '').filter(text => /Task|Jira|Work item|Epic/.test(text));
    assert(types.length === 0, `A strip names no type: ${JSON.stringify(types)}`);
    assert(cards[2].querySelector('.assistant-item-card__lane')?.textContent === 'Claude Code'
      && cards[2].querySelector('.assistant-item-card__latest')?.textContent === 'Which table should hold the snapshot id?',
      `A task's strip names its agent, so its message needs no name, and its Markdown reads as plain text: ${cards[2].querySelector('.assistant-item-card__latest')?.textContent}`);
    assert(cards[3].querySelector('.assistant-item-card__body .pill') === null && cards[3].querySelector('.assistant-item-card__foot')?.textContent?.includes('In progress') === false,
      'Below the strip, a ticket does not repeat its status');
    assert(cards[5].textContent?.split('3/6').length === 2 && cards[5].querySelector('.assistant-item-card__foot [title="3 of 6 done"]') !== null, 'An Epic says done of total once');
    const shown = [...cards[0].querySelectorAll<HTMLElement>('.assistant-item-card__foot button')];
    assert(shown.length === 3 && shown.every(button => getComputedStyle(button).display !== 'none' && getComputedStyle(button).borderTopColor === 'rgba(0, 0, 0, 0)')
      && cards[0].querySelector('.assistant-item-card__strip .card-age') !== null, 'A card\'s buttons always show, borderless, and its age moves to the strip');
    assert(bold().length === 0, `Nothing in a card is bold: ${bold().join(', ')}`);

    switches[2].click();
    await settle();
    const dates = [...list.querySelectorAll('.assistant-items__date')].map(date => date.textContent);
    const expected = [...new Set(['pr:owner/repository#31377', 'task:t1', 'pr:owner/repository#31402', 'jira:cloud:10042', 'work:w22'].map(ref => dayLabel(localDay(ROWS[ref].at ?? ''))))];
    assert(JSON.stringify(dates) === JSON.stringify(expected), `Days head the timeline, newest first: ${JSON.stringify(dates)} != ${JSON.stringify(expected)}`);
    const timed = [...list.querySelectorAll<HTMLElement>('.assistant-row')];
    assert(timed[0].textContent?.includes('Add Iceberg metadata cache') === true && timed[1].textContent?.includes('Expose snapshot id') === true, 'The newest comes first');
    assert(/^\d{1,2}:\d{2}$/.test(timed[0].firstElementChild?.textContent ?? '') && timed[0].firstElementChild?.className === 'assistant-row__time', 'Its time is on the left');
    const last = [...list.querySelectorAll<HTMLElement>('.assistant-items__day')].at(-1);
    assert(last?.querySelector('.assistant-items__date') === null && last.querySelectorAll('.assistant-row').length === 2, 'What has no time comes last, without a day');

    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { timed[0].click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' }]), `A row opens its item: ${JSON.stringify(opened)}`);
    // The answer goes away as the bar draws again.
    await settle();
    assert(Number(view.calls.closed) === 1 && view.host.querySelector('.ask-bar__panel') === null, 'Opening an item closes the Assistant');
  }
  finally { view.dispose(); }
}

const opened = (id: string, at: string, page: string | null, item: AgendaTargetDto | null, words: string): AssistantItemDto => ({
  id, conversationId: 'c0', at, kind: 'RECEIPT', text: page === null ? 'Opened “Add Iceberg metadata cache”' : 'Opened Settings · Models', targets: {}, notReady: false, list: null, draft: null, report: null,
  receipt: { operation: 'OPEN', outcome: 'DONE', detail: null, target: item, page, turnId: null, fix: null, words },
});

async function followsAnOpenOnceWhenItArrives(): Promise<void> {
  // An open from an earlier conversation, read when the panel opens, only offers Open.
  const earlier = { ...VIEW, items: [...VIEW.items, opened('o1', '2026-10-16T07:09:00Z', null, PULL, 'open it')] };
  const view = mount(earlier, 0, [], [], () => ({ ...earlier, items: [...earlier.items, opened('o2', new Date(Date.now() + 1000).toISOString(), 'settings/models', null,
    'take me to model settings')] }));
  const pageButton = document.body.appendChild(document.createElement('button'));
  try {
    window.location.hash = '#/home';
    await settle();
    assert(view.calls.closed === 0 && window.location.hash === '#/home', 'An open read when the panel opens is not followed');
    enter(type(view.host, 'take me to model settings'));
    await settle();
    assert(window.location.hash === settingsRoute('models') && Number(view.calls.closed) === 1 && Number(view.calls.left) === 1,
      `An open that arrives while the panel is open goes there: ${window.location.hash}`);

    window.location.hash = '#/home';
    pageButton.focus();
    view.render(true);
    await settle();
    enter(type(view.host, 'and now?'));
    await settle();
    assert(window.location.hash === '#/home' && Number(view.calls.closed) === 1, 'Read again later, the same open only offers its link');
    const links = [...view.host.querySelectorAll<HTMLElement>('.assistant-receipt__to')].map(link => link.textContent);
    assert(links.includes('“Add Iceberg metadata cache”') && links.includes('Opened Settings · Models'), `Each open keeps its link: ${JSON.stringify(links)}`);
    [...view.host.querySelectorAll<HTMLElement>('.assistant-receipt')].find(receipt => receipt.textContent?.startsWith('Opened Settings') === true)
      ?.querySelector<HTMLButtonElement>('.assistant-receipt__to')?.click();
    // The answer goes away as the bar draws again.
    await settle();
    assert(window.location.hash === settingsRoute('models') && Number(view.calls.closed) === 2 && Number(view.calls.left) === 2,
      'Open goes to the page and closes the Assistant');
    assert(document.activeElement !== pageButton, 'Focus stays with the page it opened, not where the Assistant was opened from');
    assert(pages.length === 2 && pages.every(page => page === settingsRoute('models')), `Page opens go through the host: ${pages.join()}`);
  }
  finally {
    window.location.hash = '';
    pageButton.remove();
    view.dispose();
  }
}

const taskRow = (id: string, title: string, state: string): AssistantRowDto => row({ ref: `task:${id}`, kind: 'TASK', title, target: target('TASK', { id }),
  agent: 'Claude Code', state, at: ago(5), latest: { by: 'Claude Code', text: 'The snapshot id is in $snapshots now.', at: ago(5) } });
const taskView = (first: string): AssistantViewDto => {
  const rows = [taskRow('t1', 'Expose snapshot id in metadata', first), taskRow('t2', 'Retry Iceberg commit on conflict', 'running'),
    taskRow('t3', 'Drop the old cache key', 'completed')];
  const list: AssistantItemDto = { id: 'l2', conversationId: 'c0', at: '2026-10-16T07:06:10Z', kind: 'LIST', text: 'Your tasks', targets: {}, notReady: false, receipt: null,
    list: { style: 'CARDS', refs: rows.map(each => each.ref) }, draft: null, report: null };
  return { ...VIEW, items: [VIEW.items[0], list], rows: Object.fromEntries(rows.map(each => [each.ref, each])) };
};

async function completesATaskFromItsCard(): Promise<void> {
  const view = mount(taskView('idle'), 0, [], [], () => taskView('idle'), () => taskView('completed'));
  try {
    await settle();
    enter(type(view.host, 'close the snapshot task'));
    await settle();
    const cards = () => [...view.host.querySelectorAll<HTMLElement>('.assistant-item-card')];
    const complete = (card: HTMLElement) => card.querySelector<HTMLButtonElement>('.assistant-item-card__foot button');
    const [idle, running, ended] = cards();
    const button = complete(idle);
    assert(button !== null && !button.disabled && button.textContent === 'Complete task' && button.getAttribute('aria-label') === 'Complete task “Expose snapshot id in metadata”',
      `An idle task's card has its own Complete task: ${button?.outerHTML.slice(0, 120)}`);
    assert(complete(running)?.disabled === true && complete(running)?.title === 'Available when the task is idle', 'A working task cannot be completed yet');
    assert(complete(ended) === null && ended.querySelector('.assistant-item-card__foot .card-age') !== null, 'An ended task has nothing to complete, only its age');
    assert(getComputedStyle(button).display !== 'none', 'Its button always shows');

    const hash = window.location.hash;
    button.click();
    await settle();
    assert(JSON.stringify(view.calls.completed) === '[["t1","ws1"]]', `The click completes that task: ${JSON.stringify(view.calls.completed)}`);
    // The answer goes away as the bar draws again.
    await settle();
    assert(view.calls.closed === 0 && window.location.hash === hash, 'Its button never opens the card it sits on');
    const strip = cards()[0].querySelector('.assistant-item-card__strip .pill')?.textContent;
    assert(strip === 'Completed' && complete(cards()[0]) === null, `The list reads the task again and shows it completed: ${strip}`);
  }
  finally { view.dispose(); }

  const refused = mount(taskView('idle'), 0, [], [], () => taskView('idle'), () => {
    throw new Error("Run or remove every waiting queued message first");
  });
  try {
    await settle();
    enter(type(refused.host, 'close it'));
    await settle();
    refused.host.querySelector<HTMLButtonElement>('.assistant-item-card .assistant-item-card__foot button')?.click();
    await settle();
    const refusal = refused.host.querySelector<HTMLElement>('.assistant-item-card__refusal');
    assert(refusal?.querySelector('span')?.textContent === 'Run or remove every waiting queued message first' && refused.host.querySelector('.assistant-error') === null,
      `A refused completion says why on its card: ${refusal?.textContent}`);
    assert(refusal.querySelector('button')?.textContent === 'Open' && refused.host.querySelector('.assistant-item-card')?.querySelector('.assistant-item-card__foot') === null,
      'In place of its button, with the way to the task');
  }
  finally { refused.dispose(); }
}

const draftView = (created: boolean): AssistantViewDto => {
  const draft: AssistantItemDto = { id: 'd1', conversationId: 'c0', at: '2026-10-16T07:06:10Z', kind: 'DRAFT', text: 'Iceberg snapshot metadata', targets: {}, notReady: false,
    receipt: null, list: null, draft: { workspaceId: 'ws1', repository: 'owner/repository', body: 'Track the work that exposes snapshot ids.', workItemId: 'w-new' }, report: null };
  const receipt: AssistantItemDto = { id: 'c9', conversationId: 'c0', at: '2026-10-16T07:07:00Z', kind: 'RECEIPT', text: 'Created “Iceberg snapshot ids” as an Epic',
    targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { operation: 'CREATE_EPIC', outcome: 'DONE', detail: 'owner/repository#77', target: target('WORK', { id: 'w-new' }), page: null, turnId: null, fix: null, words: null } };
  return { ...VIEW, items: created ? [VIEW.items[0], draft, receipt] : [VIEW.items[0], draft] };
};

const taskDraftView = (started: boolean): AssistantViewDto => {
  const draft: AssistantItemDto = { id: 'td1', conversationId: 'c0', at: '2026-10-16T07:06:10Z', kind: 'TASK_DRAFT', text: 'make Week load its lists together', targets: {},
    notReady: false, receipt: null, list: null, draft: null, report: null,
    taskDraft: { workspaceId: 'ws1', repository: 'owner/repository', notes: 'Week reads its lists one after another.', taskId: 't-new' } };
  const receipt: AssistantItemDto = { id: 'c9', conversationId: 'c0', at: '2026-10-16T07:07:00Z', kind: 'RECEIPT', text: 'Started “Load Week’s lists together”',
    targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { operation: 'START_TASK', outcome: 'DONE', detail: 'owner/repository · Claude Code', target: target('TASK', { id: 't-new' }), page: null, turnId: null, fix: null,
      words: null } };
  return { ...VIEW, items: started ? [VIEW.items[0], draft, receipt] : [VIEW.items[0], draft] };
};

/** Tab drafts the task first: the user's words and the Assistant's notes, which the user edits and starts with one click. */
async function startsADraftedTask(): Promise<void> {
  const starts: unknown[][] = [];
  let started = false;
  const view = mount(taskDraftView(false), 0, [], [], () => taskDraftView(started), () => taskDraftView(started), {
    getAssistantConversation: async (id: string) => ({ ...taskDraftView(started), id }),
    startAssistantDraft: async (...args: unknown[]) => { starts.push(args); started = true; },
  });
  try {
    await settle();
    const field = element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar has its field');
    changeInput(field, 'make Week load its lists together');
    await settle();
    press(field, 'Tab');
    await until(() => view.host.querySelector('form.assistant-draft[aria-label="New task"]') !== null, 'The answer shows the task to look over');
    const form = element<HTMLFormElement>('form.assistant-draft[aria-label="New task"]', view.host, 'The draft shows');
    const words = element<HTMLTextAreaElement>('textarea[aria-label="Your words"]', form, 'It shows the words');
    const notes = element<HTMLTextAreaElement>('textarea[aria-label="Notes for the task"]', form, 'It shows the notes');
    assert(words.value === 'make Week load its lists together' && notes.value === 'Week reads its lists one after another.'
      && form.querySelector('.assistant-draft__repo')?.textContent === 'owner/repository', 'The words are the request, the notes what the Assistant found, in its repository');
    assert(starts.length === 0, 'Nothing starts until the user clicks');
    changeInput(notes, 'Week reads its lists one after another. Keep Home as fast.');
    await settle();
    const start = element<HTMLButtonElement>('button[type="submit"]', form, 'It has one button');
    assert(start.textContent === 'Start task', `Its button starts the task: ${start.textContent}`);
    start.click();
    await until(() => starts.length === 1, 'Start starts it');
    assert(JSON.stringify(starts[0]) === '["c0","td1","make Week load its lists together","Week reads its lists one after another. Keep Home as fast."]',
      `With the words and notes as the user left them: ${JSON.stringify(starts[0])}`);
    await until(() => view.host.querySelector('form.assistant-draft') === null, 'Once started, the draft gives way to its receipt');
    assert(view.host.querySelector('.assistant-receipt')?.textContent?.startsWith('Started “Load Week’s lists together”') === true, 'The receipt names the task');
  }
  finally { view.dispose(); }
}

async function createsADraftedIssueAsAnEpic(): Promise<void> {
  const steps: unknown[][] = [];
  let created = false;
  let made: WorkItemDto | null = null;
  let publishFails = 1;
  const view = mount(draftView(false), 0, [], [], () => draftView(created), () => draftView(created), {
    getAssistantConversation: async (id: string) => ({ ...draftView(created), id }),
    listWorkItems: async () => { steps.push(['list']); return made === null ? [] : [made]; },
    createWorkItem: async (...args: unknown[]) => {
      steps.push(['create', ...args]);
      made = { id: 'w-new', revision: 1, links: [] } as unknown as WorkItemDto;
      return made;
    },
    setLocalWorkItemEpic: async (...args: unknown[]) => { steps.push(['epic', ...args]); },
    publishWorkItem: async (...args: unknown[]) => {
      steps.push(['publish', ...args]);
      if (publishFails-- > 0) throw new Error("GitHub's rate limit was reached; try again in a minute");
      return { id: 'w-new', revision: 2, links: [{ kind: 'ISSUE', key: 'owner/repository#77' }] } as unknown as WorkItemDto;
    },
    recordAssistantDraft: async (_conversation: string, id: string) => { steps.push(['drafted', id]); created = true; },
  });
  try {
    await settle();
    enter(type(view.host, 'make a new issue for the snapshot work, as an epic'));
    await settle();
    const form = view.host.querySelector<HTMLFormElement>('.assistant-talk form.assistant-draft');
    const title = form?.querySelector<HTMLInputElement>('.assistant-draft__title');
    const body = form?.querySelector<HTMLTextAreaElement>('.assistant-draft__body');
    assert(form !== null && title?.value === 'Iceberg snapshot metadata' && body?.value === 'Track the work that exposes snapshot ids.'
      && form.querySelector('.assistant-draft__repo')?.textContent === 'owner/repository', 'The draft shows what the assistant wrote, for the repository it goes to');
    assert(steps.length === 0, 'Nothing is created until the user clicks');
    changeInput(title, 'Iceberg snapshot ids');
    await settle();
    const button = () => view.host.querySelector<HTMLButtonElement>('.assistant-draft button[type="submit"]');
    assert(button()?.textContent === 'Create issue', 'Its one button creates the issue');
    button()?.click();
    await settle();
    assert(view.host.querySelector('.assistant-draft__error')?.textContent === "GitHub's rate limit was reached; try again in a minute",
      'A failed step says why, and the draft stays');
    assert(JSON.stringify(steps.map(step => step[0])) === '["list","create","epic","publish"]', `The click made the work and its Epic before the push failed: ${JSON.stringify(steps)}`);
    const [, workspace, request] = steps[1] as [string, string, Record<string, unknown>];
    assert(workspace === 'ws1' && request.id === 'w-new' && request.title === 'Iceberg snapshot ids' && request.acceptanceCriteria === 'Track the work that exposes snapshot ids.',
      `The work takes the user's edits and the draft's id: ${JSON.stringify(request)}`);
    assert(JSON.stringify(steps[3]) === '["publish","ws1","w-new",{"source":"ISSUE","expectedRevision":1}]', `It is pushed to GitHub as an issue: ${JSON.stringify(steps[3])}`);
    assert(view.host.querySelector<HTMLInputElement>('.assistant-draft__title')?.disabled === true
      && view.host.querySelector('.assistant-draft__note')?.textContent === 'Saved as a local Epic' && view.host.querySelectorAll('.assistant-draft__lock').length === 2,
      'Once made, the work keeps the words it was made with, and its fields say so');

    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { [...view.host.querySelectorAll<HTMLButtonElement>('.assistant-draft button')].find(each => each.textContent === 'Open work item')?.click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    // The answer goes away as the bar draws again.
    await settle();
    assert(JSON.stringify(opened) === '[{"kind":"work","workspaceId":"ws1","itemId":"w-new"}]' && Number(view.calls.closed) === 1,
      `A failed push can be finished from the work item's page: ${JSON.stringify(opened)}`);

    // Opened again, the card has forgotten its click, and trying again still finds the work it made.
    view.render(true);
    await settle();
    enter(type(view.host, 'try it again'));
    await settle();
    button()?.click();
    await settle();
    assert(JSON.stringify(steps.slice(4).map(step => step[0])) === '["list","epic","publish","drafted"]' && JSON.stringify(steps.at(-1)) === '["drafted","d1"]',
      `Trying again finishes the push and keeps a receipt: ${JSON.stringify(steps.slice(4))}`);
    assert(view.host.querySelector('.assistant-draft') === null, 'Once created, the draft gives way to its receipt');
    assert(view.host.querySelector('.assistant-receipt')?.textContent?.startsWith('Created “Iceberg snapshot ids” as an Epic') === true, 'The receipt names the Epic it became');
  }
  finally { view.dispose(); }
}

async function readsTheMarksTheAssistantMade(): Promise<void> {
  let reads = 0;
  const acknowledged: AssistantItemDto = { id: 'c8', conversationId: 'c0', at: '2026-10-16T07:05:00Z', kind: 'RECEIPT', text: 'Acknowledged “Add Iceberg metadata cache”',
    targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { operation: 'ACKNOWLEDGE', outcome: 'DONE', detail: 'Back when something new happens', target: PULL, page: null, turnId: null, fix: null, words: 'clear it' } };
  const view = mount({ ...VIEW, items: [VIEW.items[0], acknowledged] }, 0, [], [], undefined, undefined, {
    getAttentionMarks: async () => { reads++; return []; },
    setPrAttentionHandled: async () => {},
  });
  try {
    await settle();
    assert(reads === 0, 'Nothing to read before a receipt arrives');
    enter(type(view.host, 'clear it'));
    await settle();
    assert(Number(reads) === 1, `A mark the assistant made reaches the lists when its receipt arrives: ${reads} reads`);
  }
  finally { view.dispose(); }

  // From a card's own chat too, once the answer is whole: the card leaves with its thread.
  const home = upFrontFixture({ question: false, waiting: [{ ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5401' } }] });
  askBridge();
  const conversation = window.bridge.getAssistantConversation;
  let running = true;
  window.bridge = { ...window.bridge, getAttentionMarks: async () => { reads++; return []; }, setPrAttentionHandled: async () => {},
    getAssistantConversation: async id => {
      const chat = await conversation(id);
      return { ...chat, running, items: [...chat.items, acknowledged] };
    } };
  let changes = 0;
  const changed = () => { changes++; };
  window.addEventListener(AGENDA_CHANGED, changed);
  try {
    await settle();
    await settle();
    changeInput(askInput(home.host), 'Nothing needed from me here');
    enter(askInput(home.host));
    await settle();
    await settle();
    assert(home.host.querySelector('.card-thread') !== null && changes === 0, `The card stays while the Assistant answers: ${changes}`);
    running = false;
    await until(() => changes === 1 && Number(reads) === 2, 'Decide and the lists read again once it answered');
  }
  finally {
    window.removeEventListener(AGENDA_CHANGED, changed);
    home.dispose();
  }
}

async function actsOnAPullRequestFromItsCard(): Promise<void> {
  const steps: unknown[][] = [];
  // What each click left in the conversation: the pull request and what was done to it.
  const receipts: unknown[][] = [];
  let ready = false;
  let unsettled = true;
  let written = false;
  let head = 'abc123';
  let release = () => {};
  let draft: ReviewDraftDto = { id: '1#31377', repo: 'owner/repository', number: 31377, body: '', event: 'COMMENT', reviewPublication: null, items: [], postedSummaryFindingIds: [],
    version: 3, updatedAt: '2026-10-16T07:00:00Z' };
  // Someone else's pull request the user already approved.
  const approved = row({ ref: 'pr:example/catalogs#4127', kind: 'PULL', title: 'Retry catalog loads after a timeout', key: '#4127', state: 'open',
    target: target('PULL', { repo: 'example/catalogs', number: 4127 }), review: 'approved', approvals: 1, youApproved: true, at: ago(60) });
  const view = mount(listView('CARDS', [approved]), 0, [], [], undefined, undefined, {
    findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number }),
    getReviewDraft: async () => unsettled
      ? { ...draft, reviewPublication: { state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: '2026-10-16T06:00:00Z' } }
      : written ? { ...draft, body: 'One nit below.' } : draft,
    saveReviewDraft: async (...args: unknown[]) => { steps.push(['save', ...args]); return (draft = { ...draft, version: 4, event: 'APPROVE' }); },
    submitReviewDraft: async (...args: unknown[]) => { steps.push(['submit', ...args]); return (draft = { ...draft, version: 5, event: 'COMMENT' }); },
    refreshPullRequestDetailByRef: async () => { steps.push(['refresh']); return { full: true, detail: prDetail({}), status: null }; },
    fetchPullRequestDetailByRef: async (repo: string, number: number) => prDetail({ repo, number, viewerCanWrite: ready, headSha: head }),
    fetchMergeMode: async () => ({ mergeQueue: false }),
    mergePr: async (...args: unknown[]) => {
      steps.push(['merge', ...args]);
      await new Promise<void>(resolve => { release = () => resolve(); });
      return { merged: true, sha: 'merged-head', queued: false, autoMergeEnabled: false, localQueued: false, message: '' };
    },
    closePr: async (...args: unknown[]) => { steps.push(['close', ...args]); },
    recordAssistantPullAction: async (_conversation: string, ...args: unknown[]) => { receipts.push(args); },
  });
  try {
    await settle();
    enter(type(view.host, 'show my pull requests as cards'));
    await settle();
    const card = (key: string) => [...view.host.querySelectorAll<HTMLElement>('.assistant-item-card')].find(each => each.querySelector('.card-key')?.textContent === key);
    const buttons = (key: string) => [...(card(key)?.querySelectorAll<HTMLButtonElement>('.assistant-item-card__foot button') ?? [])].map(button => button.getAttribute('aria-label'));
    assert(JSON.stringify(buttons('#31377')) === '["Approve #31377","Merge #31377","Comment on #31377"]', `Someone else's pull request: ${JSON.stringify(buttons('#31377'))}`);
    assert(JSON.stringify(buttons('#31402')) === '["Merge #31402","Comment on #31402","Close #31402"]', `The user's own: ${JSON.stringify(buttons('#31402'))}`);
    assert(JSON.stringify(buttons('#4127')) === '["Merge #4127","Comment on #4127"]', `One the user approved: ${JSON.stringify(buttons('#4127'))}`);
    const press = (label: string) => view.host.querySelector<HTMLButtonElement>(`.assistant-item-card__foot button[aria-label="${label}"]`)?.click();
    const refusal = (key: string) => card(key)?.querySelector('.assistant-item-card__refusal span')?.textContent;
    // Asked again, the cards of the new conversation have forgotten what refused them.
    const reopen = async () => {
      view.render(true);
      await settle();
      buttonIn(view.host.querySelector('.ask-bar__panel'), 'New question')?.click();
      await settle();
      view.calls.closed = 0;
      const bar = element<HTMLTextAreaElement>('.ask-bar__field textarea', view.host, 'The bar asks anew');
      changeInput(bar, 'and again');
      enter(bar);
      await settle();
    };

    press('Approve #31377');
    await settle();
    assert(refusal('#31377') === 'A review you sent has no answer yet. Open the pull request to settle it first.' && steps.length === 0,
      'A review whose outcome is unknown is settled on its page before another goes out');
    await reopen();
    unsettled = false;
    press('Approve #31377');
    await settle();
    assert(JSON.stringify(steps) === '[["save","owner/repository",31377,3,"","APPROVE","ws1"],["submit","owner/repository",31377,4,"","APPROVE","abc123","ws1"]]',
      `Approve goes through the review draft, as the review sheet does: ${JSON.stringify(steps)}`);
    assert(JSON.stringify(receipts) === '[["pr:owner/repository#31377","approve"]]', `The approval leaves one receipt, the refusal none: ${JSON.stringify(receipts)}`);
    // The answer goes away as the bar draws again.
    await settle();
    assert(view.calls.closed === 0, 'A card’s button never opens the card it sits on');

    steps.length = 0;
    press('Merge #31377');
    await settle();
    assert(refusal('#31377') === "You can't merge into owner/repository; ask a maintainer to merge it." && JSON.stringify(steps) === '[["refresh"]]',
      `The merge sheet's own check refuses, after reading GitHub again: ${JSON.stringify(steps)}`);
    await reopen();
    head = 'def456';
    ready = true;
    press('Merge #31377');
    await settle();
    assert(refusal('#31377') === 'New commits arrived after this card was drawn. Open the pull request to check them.' && JSON.stringify(steps.at(-1)) === '["refresh"]',
      `A head GitHub moved since the card was drawn is not merged: ${JSON.stringify(steps)}`);
    await reopen();
    head = 'abc123';
    press('Merge #31377');
    await settle();
    const merging = [...(card('#31377')?.querySelectorAll<HTMLButtonElement>('.assistant-item-card__foot button') ?? [])];
    assert(merging.find(button => button.textContent === 'Merge')?.getAttribute('aria-busy') === 'true' && merging.every(button => button.disabled || button.textContent === 'Merge'), 'While it merges, its button waits and the others are off');
    const asked = steps.length;
    press('Merge #31377');
    await settle();
    assert(steps.length === asked, `A second press asks for nothing more: ${JSON.stringify(steps.slice(asked))}`);
    release();
    await settle();
    // Read again after the merge, so a queued merge is stored and its card in Decide leaves.
    assert(JSON.stringify(steps.slice(-2)) === '[["merge",31377,"owner/repository",31377,"default","abc123","ws1"],["refresh"]]' && refusal('#31377') === undefined,
      `Once ready, it merges only the head commit the check saw, then reads the pull request again: ${JSON.stringify(steps.slice(-2))}`);

    press('Close #31402');
    await settle();
    assert(JSON.stringify(steps.at(-1)) === '["close","owner/repository",31402,"ws1"]', `Close closes the user's own pull request: ${JSON.stringify(steps.at(-1))}`);
    assert(JSON.stringify(receipts.slice(1)) === '[["pr:owner/repository#31377","merge"],["pr:owner/repository#31402","close"]]',
      `Only the merge that went through and the close leave receipts: ${JSON.stringify(receipts)}`);

    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { press('Comment on #31377'); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    // The answer goes away as the bar draws again.
    await settle();
    assert(JSON.stringify(opened) === '[{"kind":"pull","repo":"owner/repository","number":31377,"workspaceId":"ws1"}]' && Number(view.calls.closed) === 1,
      `Comment opens the pull request over the page: ${JSON.stringify(opened)}`);

    await reopen();
    steps.length = 0;
    written = true;
    press('Approve #31377');
    await settle();
    assert(steps.length === 0 && Number(view.calls.closed) === 1, `A written review draft opens the pull request instead of going out from the card: ${JSON.stringify(steps)}`);
  }
  finally { view.dispose(); }
}

const signIn: AssistantItemDto = { id: 'f1', conversationId: 'c0', at: '2026-10-16T07:06:30Z', kind: 'FAILURE', text: 'Claude sign-in required', targets: {},
  notReady: true, receipt: null, list: null, draft: null, report: null };

async function asksToSignInWhenTheModelIsNotReady(): Promise<void> {
  const view = mount({ ...VIEW, items: [VIEW.items[0], signIn] }, 0, []);
  try {
    await settle();
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    const line = view.host.querySelector<HTMLElement>('.assistant-failure');
    const buttons = [...(line?.querySelectorAll<HTMLButtonElement>('.assistant-button') ?? [])].map(button => button.textContent);
    assert(line?.textContent?.startsWith('Claude sign-in required') === true && JSON.stringify(buttons) === '["Open Settings","Retry"]',
      `The reply says the model needs a sign-in, and offers Settings and Retry: ${line?.textContent}`);
    assert(line.title === 'Claude Sonnet answers through your Claude account. Sign in from Settings → Models.', `It says where to sign in: ${line.title}`);
    line.querySelector<HTMLButtonElement>('.assistant-button')?.click();
    // The answer goes away as the bar draws again.
    await settle();
    assert(window.location.hash === settingsRoute('models') && Number(view.calls.closed) === 1, `Open Settings goes to Models: ${window.location.hash}`);
  }
  finally {
    window.location.hash = '';
    view.dispose();
  }
}

async function stopsARunningReply(): Promise<void> {
  const view = mount(VIEW, 0, NOTICES, [], () => ({ ...VIEW, running: true }));
  try {
    await settle();
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    assert(view.host.querySelector('.ask-bar__panel .assistant-replying') !== null, 'A running reply shows the conversation with what it is at');
    assert(view.host.querySelector('.ask-bar__panel .agt-compose button[aria-label="Send the follow-up"]') === null, 'Stop replaces send');
    view.host.querySelector<HTMLButtonElement>('button[aria-label="Stop this reply"]')?.click();
    await settle();
    assert(view.calls.stopped === 1, 'Stop reaches the backend');
  }
  finally { view.dispose(); }
}

const report = (id: string, state: AssistantReportDto['state'], noticeId: string, text: string, task: string): AssistantItemDto => ({
  id, conversationId: 'c0', at: '2026-10-16T07:12:00Z', kind: 'REPORT', text, targets: {}, notReady: false, receipt: null, list: null, draft: null,
  report: { delivery: 'PASSIVE', deliveryReason: 'Saved without interrupting you.', state, noticeId, sourceTurnId: null, assessment: null, outcome: null, evidence: [], ruleActions: [], target: target('TASK', { id: task }) },
});

async function reportsWhatItsTasksRaised(): Promise<void> {
  // The result left a push to the user, which Shifting can do for them.
  const ready = report('k2', 'RESULT_READY', 'finished:turn-9', '“Expose snapshot id in metadata” is ready', 't9');
  // The first reply finds the task busy.
  let busy = true;
  const view = mount({ ...VIEW, items: [VIEW.items[0], VIEW.items[2],
    report('k1', 'APPROVAL_REQUIRED', 'approval:a1', '“Metadata cache” asked for your approval: Run the focused Maven test', 'task-1'),
    report('k6', 'ATTENTION', 'stuck:turn-9:1', '“Expose snapshot id in metadata” looks stuck: Quiet 14 min', 't9'),
    report('k0', 'ATTENTION', 'failed:turn-8', '“Expose snapshot id in metadata” failed: The turn stopped before it finished.', 't9'),
    { ...ready, report: ready.report === null ? null : { ...ready.report, offer: 'PUSH' } }] }, 0, NOTICES, [], undefined, undefined, {
    replyFromAssistant: async (...args: unknown[]) => {
      if (busy) { busy = false; throw new Error('The task is busy'); }
      view.calls.replied.push(args);
      return { itemId: 'sent-1' };
    } });
  try {
    await settle();
    enter(type(view.host, 'How is the snapshot id task going?'));
    await settle();
    const talk = element<HTMLElement>('.assistant-talk', view.host, 'The conversation shows');
    const line = (text: string) => [...talk.querySelectorAll<HTMLElement>('.assistant-receipt')].find(each => each.textContent?.includes(text) === true);
    assert(line('Started “Expose snapshot id')?.textContent?.includes('Stop work…') === false, 'Once its turn ended, a receipt offers no Stop');
    assert(!talk.textContent?.includes('looks stuck') && !talk.textContent?.includes('stopped before it finished'),
      'A later result supersedes old failure and stuck cards, which stay on the task page');
    const replies = () => [...talk.querySelectorAll<HTMLButtonElement>('button')].filter(button => button.textContent === 'Continue this work');
    assert(replies().length === 1, `Only a task's latest report takes a reply, and not while it waits on an approval: ${replies().length}`);
    const kept = () => [...talk.querySelectorAll<HTMLElement>('.assistant-card')].find(card => card.textContent?.includes('is ready') === true);
    const actions = [...kept()?.querySelectorAll<HTMLButtonElement>('.assistant-actions button') ?? []].map(button => button.textContent);
    assert(JSON.stringify(actions) === '["Continue this work","Open work","Let Shifting push it"]' && kept()?.parentElement?.childElementCount === 1,
      `A result whose notice is gone keeps every action in its card, the offer last as the primary: ${JSON.stringify(actions)}`);
    replies()[0].click();
    await settle();
    const box = element<HTMLTextAreaElement>('.assistant-reply-to textarea', kept(), 'Reply opens a box in the report’s card');
    assert(document.activeElement === box, 'The box takes the focus');
    changeInput(box, 'also update the README');
    enter(box);
    await settle();
    assert(box.value === 'also update the README' && kept()?.querySelector('.assistant-reply-to [role="alert"]')?.textContent === 'The task is busy'
      && view.host.querySelector('.ask-bar__panel .assistant-error') === null, 'A reply that fails keeps its words and says why in its card, not over the composer');
    enter(box);
    await settle();
    assert(JSON.stringify(view.calls.replied.map(call => call.slice(1, 3))) === '[["k2","also update the README"]]',
      `The reply goes to the report's task: ${JSON.stringify(view.calls.replied)}`);
    // The answer goes away as the bar draws again.
    await settle();
    assert(talk.querySelector('.assistant-reply-to textarea') === null && view.calls.closed === 0, 'A sent reply puts its box away and the Assistant stays');
    const offered = () => [...talk.querySelectorAll<HTMLButtonElement>('.assistant-actions button')].filter(button => button.textContent === 'Let Shifting push it');
    assert(offered().length === 1, 'The result that left a push to the user offers to do it');
    offered()[0].click();
    await settle();
    assert(JSON.stringify(view.calls.replied.at(-1)?.slice(1)) === JSON.stringify(['k2', "Push this task's committed branch with push_task_branch.", 'offer:k2']),
      `One click sends the task the push in words its tool takes, keyed to the report: ${JSON.stringify(view.calls.replied.at(-1))}`);
    assert(offered().length === 0, 'A sent offer goes away');
    element<HTMLButtonElement>('.assistant-card[data-card="approval:a1"] button[aria-label="Allow once: Run the focused Maven test"]', talk,
      'A decision a task raised shows where it was asked, with the task’s own buttons').click();
    await settle();
    assert(JSON.stringify(view.calls.resolved) === JSON.stringify([['a1', 'ALLOW', null]]) && JSON.stringify(view.calls.answered) === '["a1"]',
      'Answering it there reaches the task and leaves a receipt');
    const lines = [...talk.querySelectorAll<HTMLElement>('.assistant-receipt')];
    assert(talk.querySelector('.assistant-card[data-card="approval:a1"]') === null && lines.some(line => line.textContent?.startsWith('Allowed · “Metadata cache”') === true),
      `The answered decision stays as its line: ${lines.map(line => line.textContent).join(' | ')}`);
    assert(replies().length === 2 && replies()[0].closest('.assistant-receipt')?.textContent?.startsWith('Allowed · “Metadata cache”') === true,
      'Once answered, its task takes a reply too, from the answer’s own line');
    buttonIn([...talk.querySelectorAll<HTMLElement>('.assistant-card')].find(card => card.textContent?.includes('is ready') === true), 'Open work')?.click();
    await settle();
    assert(view.calls.left === 1, 'A result whose notice is gone opens its task');
  }
  finally { view.dispose(); }
}

async function keepsTheAssistantsReadingInTheCard(): Promise<void> {
  const view = mount(reportsView(), 0, NOTICES);
  try {
    await settle();
    enter(type(view.host, 'What is waiting on me?'));
    await settle();
    const card = [...view.host.querySelectorAll<HTMLElement>('.assistant-talk .assistant-card')].find(each => each.textContent?.includes('Retried the commit') === true);
    assert(card?.querySelector('.assistant-card__assessment')?.textContent?.startsWith('The retry backs off') === true && card.parentElement?.childElementCount === 1,
      `While its notice lasts, the Assistant's reading of a result sits in the result's card, nothing under it: ${card?.parentElement?.textContent ?? view.host.querySelector('.ask-bar__log')?.textContent?.slice(0, 1500)}`);
  }
  finally { view.dispose(); }
}

async function showsWhatATaskReportsWhileOpen(): Promise<void> {
  // The fixture window is hidden, which pauses every poll; on screen the page is visible.
  const visibility = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: () => 'visible' });
  let reported = false;
  const ready = report('k5', 'RESULT_READY', 'finished:turn-5', '“Expose snapshot id in metadata” is ready', 't9');
  const clock = controlClock(Date.now(), 5000);
  const view = mount(VIEW, 0, [], [], undefined, undefined,
    { getAssistantConversation: async (id: string) => ({ ...VIEW, id, items: reported ? [...VIEW.items, ready] : VIEW.items }) });
  try {
    await settle();
    enter(type(view.host, 'How is the snapshot id one going?'));
    await settle();
    assert(view.host.querySelector('.assistant-talk')?.textContent?.includes('is ready') === false, 'Nothing is reported yet');
    reported = true;
    assert(clock.count() > 0, 'The open Assistant polls for task reports every five seconds');
    clock.tick(5000);
    await until(() => view.host.querySelector('.assistant-talk')?.textContent?.includes('“Expose snapshot id in metadata” is ready') === true,
      'A task’s report shows while the panel stays open, with no focus or message');
  }
  finally {
    view.dispose();
    clock.restore();
    if (visibility !== undefined) Object.defineProperty(Document.prototype, 'visibilityState', visibility);
  }
}

/** What waits on the user besides the agents: riley's review request, which Today also lists, and the user's own approved change. */
const QUEUE_REVIEW: WaitingDto = { group: 'people', checks: 'failing', fixable: false, chore: false, failsAgain: false, item: AGENDA.items[1] };
const QUEUE_MERGE: WaitingDto = { group: 'work', checks: 'passing', fixable: false, chore: true, failsAgain: false, item: { ...AGENDA.items[1], ref: 'pr:owner/repository#4021', reason: 'unfinished',
  action: 'merge', title: 'Retry the commit on conflict', why: 'Approved, and checks pass', at: '2026-10-14T08:00:00Z',
  target: target('PULL', { repo: 'owner/repository', number: 4021 }) } };
/** sam's question in a mention, with the reply its read drafted, and the user's own change sam asked changes on. */
const QUEUE_MENTION: WaitingDto = { group: 'people', checks: 'passing', fixable: false, chore: false, failsAgain: false, item: { ...AGENDA.items[1], ref: 'pr:owner/repository#4022', action: 'reply',
  title: 'Cache tag lookups per connection', why: 'sam mentioned you', at: '2026-10-15T08:00:00Z', target: target('PULL', { repo: 'owner/repository', number: 4022 }) } };
const MENTION_READ: EventReadDto = { subject: QUEUE_MENTION.item.ref, newest: '2026-10-15T08:00:00Z', at: '2026-10-15T08:01:00Z', needsYou: true,
  happening: 'sam asks whether the cache should be per connection.', why: 'sam asks you which way the cache should go.',
  actions: [{ kind: 'REPLY', text: 'Per connection: a shared cache would leak tags across tenants.', thread: null }, { kind: 'OPEN', text: null, thread: null }] };
const QUEUE_CHANGES: WaitingDto = { group: 'work', checks: 'passing', fixable: true, chore: false, failsAgain: false, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#4023', reason: 'asked',
  action: 'reply', title: 'Route reads by client tags', why: 'sam requested changes', target: target('PULL', { repo: 'owner/repository', number: 4023 }) } };

/** The line a card keeps of its conversation, which says how many messages it has and opens it. */
const talkRow = (host: HTMLElement) => host.querySelector<HTMLButtonElement>('.card-thread__fold') ?? undefined;

/** Goes into a card's conversation from its line. */
async function enterTalk(host: HTMLElement): Promise<void> {
  talkRow(host)?.click();
  await settle();
}

/**
 * Home's Up front window on a bridge that records what is sent, marked and held: by default a question to decide, and Today's picks.
 *
 * @param waiting what the queue holds besides the agents
 * @param id the question's notice id; a card answered earlier in the page keeps its receipt, so a view that needs it unanswered takes its own
 * @param reads what the newest activity on each queue item says
 * @param question whether the agent's question waits at all
 * @param loading whether Today's read has not answered yet, as on the app's first open; `queue` answers it
 * @param done what the Assistant did on its own in the last day, for Finished
 * @param notices additional agent cards in the queue
 * @param enabled whether the Assistant can be messaged
 * @param login who the user is
 * @param pulls which request of each pull request reaches the user
 * @param refuses whether a mark on a pick is not saved
 */
function upFrontFixture({ waiting = [], id = 'question:turn-up', reads = {}, question = true, loading = false, week = { did: [], quiet: [], answering: [] }, notices = [], items = AGENDA.items,
  running = [], work = [], recap = null, lately = null, attention = [], results = {}, enabled = true, login = null,
  pulls = async () => [], refuses = () => false }: {
  pulls?: Bridge['pullDecisions']; refuses?: () => boolean;
  /** With the panel's Finished beside the window. */
  enabled?: boolean; login?: string | null; waiting?: WaitingDto[]; id?: string; reads?: Record<string, EventReadDto>; question?: boolean; loading?: boolean; week?: AssistantWeekDto;
  notices?: AppNotice[]; items?: AgendaDto['items']; running?: RunningTask[]; work?: WorkItem[]; recap?: RecapDto | null; lately?: LatelyDto | null;
  attention?: AttentionItem[]; results?: Record<string, ResultDigest> } = {}): {
  host: HTMLElement; asked: AppNotice; words: unknown[][]; marks: unknown[][]; held: unknown[][]; wrongs: unknown[];
  redraw: () => void; queue: (next: WaitingDto[], left?: AppNotice[]) => void; notify: (next: AppNotice[]) => void; leave: () => void; goBeside: () => void; goUnder: () => void; dispose: () => void } {
  window.localStorage.removeItem('shifting.home-folds');
  resetFolds();
  forgetDecideCard();
  forgetHolds();
  forgetReminder();
  forgetCached('seed:pull-decisions');
  const asked = { ...notice(id, 'QUESTION', 'task-up', 'Rename the retry setting'), pullRequest: 'owner/repository#58',
    message: 'Keep max_retries working for one more release?' };
  const words: unknown[][] = [];
  const marks: unknown[][] = [];
  const held: unknown[][] = [];
  const wrongs: unknown[] = [];
  const base = window.bridge;
  window.bridge = { ...base, readNoticeDigests: digests({ [asked.id]: digestOf(asked.id, { options: ['Keep it for one more release', 'Remove it'] }), ...results }),
    sendWordsToTask: async (...args: unknown[]) => { words.push(args); return { queued: false }; }, listRunningTasks: async () => running,
    homeDecisions: async () => [], recordHomeDecision: async () => {}, getAgentTask: async (taskId: string, workspaceId: string) => previewTask(workspaceId, taskId),
    saveDecisionEvents: async () => {}, decisionTimelines: async () => [], decisionTimeline: async () => [], pullDecisions: pulls,
    ...lately === null ? {} : { getLately: async () => lately }, fixAgendaItem: async () => AGENDA, gotItPick: async () => AGENDA, commentPr: async () => ({}), assistantFinished: async () => week,
    markAssistantDecisionWrong: async (target: unknown) => { wrongs.push(target); } } as unknown as Bridge;
  let today: TodayAgenda = { agenda: loading ? null : { ...AGENDA, items, waiting, reads }, unread: null, mark: async (...args) => { if (refuses()) throw new Error('the helper did not answer'); marks.push(args); }, gotIt: async () => {}, start: async () => {},
    hold: async (...args) => {
      held.push(args);
      if (args[0].startsWith('notice:') && today.agenda !== null) {
        today = { ...today, agenda: { ...today.agenda, heldNotices: [...(today.agenda.heldNotices ?? []), args[0].slice('notice:'.length)] } };
        draw();
      }
    },
    reload: async () => {} };
  const fixture = createFixtureRoot('main');
  fixture.host.className = 'home-main';
  fixture.host.style.cssText = 'padding: 28px; max-width: 760px;';
  let shown = notices;
  // Each draw passes a new list, as Home's own redraws do.
  const draw = (home: 'shown' | 'beside' | 'under' | 'away' = 'shown') => flushSync(() => fixture.root.render(<>{home !== 'away' && <LayerCovered.Provider value={home !== 'shown'}><PageInView.Provider value={home !== 'under'}>
    <AskProvider enabled={enabled} viewer={login === null ? null : { login, avatarUrl: null }}><div className="mw-home" inert={home === 'under'}>
      <UpFront notices={question ? [asked, ...shown] : [...shown]} today={today} recap={recap} rate={() => {}} work={work} attention={attention}
        />
      <HomeComposer />
    </div></AskProvider></PageInView.Provider></LayerCovered.Provider>}<HoldToasts onPage={route => { window.location.hash = route; }} /></>));
  draw();
  return { host: fixture.host, asked, words, marks, held, wrongs, redraw: () => draw(), leave: () => draw('away'), /** The Assistant's bar opens over it. */ goBeside: () => draw('beside'), /** A page or a card opens over it. */ goUnder: () => draw('under'),
    dispose: () => { fixture.dispose(); window.bridge = base; },
    /** Today's read answers; `left` are the agent cards by then. */
    queue: (next, left = shown) => { shown = left; today = { ...today, agenda: { ...AGENDA, waiting: next, reads } }; draw(); }, notify: next => { question = false; shown = next; draw(); } };
}

/** What the bar beside the tabs says about the newest action. */
const barNote = (host: HTMLElement) => host.querySelector('.upfront__note .hold-sign__words')?.textContent ?? null;
/** What a Decide card says its own action does while it waits or runs, with its Undo; null when it acts on nothing. */
const acting = (card: ParentNode | null) => card?.querySelector('.card-acting')?.textContent ?? null;
/** Whether every button after a card's status is off. */
const buttonsOff = (card: ParentNode) => {
  const buttons = [...card.querySelectorAll<HTMLButtonElement>('.card-acting__buttons button')];
  // A disabled fieldset turns them off without their own disabled attribute.
  return buttons.length > 0 && buttons.every(button => button.matches(':disabled'));
};
/** The row that names the next decision, while there is one. */
const upNext = (host: HTMLElement) => host.querySelector<HTMLElement>('.upfront-next__slot:not([inert]) > .upfront-next');
/** Waits until a card took the place of the one before it and takes presses. */
const handedOver = (host: HTMLElement, shows: () => boolean, message: string) => until(() => shows() && host.querySelector('.upfront__stack[data-stage]') === null, message);
const barUndo = (host: HTMLElement) => host.querySelector<HTMLButtonElement>('.upfront__note .hold-undo');

/** When the user wrote the message a unified question follows. */
const MESSAGE_AT = '2026-10-14T09:36:00Z';

function unifiedFixture(id = 'question:unified', pulls?: Bridge['pullDecisions']) {
  const mention = { ...QUEUE_MENTION, item: { ...QUEUE_MENTION.item, ref: 'pr:owner/repository#58', target: target('PULL', { repo: 'owner/repository', number: 58 }) } };
  const before = window.bridge;
  // The question opens on its activity, which reads its task's history as it mounts.
  const readAgentHistory = async (taskId: string) => ({
    events: [{ ...step(1, 'npm test', 'OTHER', null), taskId }], firstSequence: 1, lastSequence: 1, latestSequence: 1, beforeCursor: null, afterCursor: null,
  });
  window.bridge = { ...before, readAgentHistory } as Bridge;
  const view = upFrontFixture({ waiting: [mention], id, pulls });
  const work = 'pr:ws1:owner/repository#58';
  const earlier = { work, workspaceId: 'ws1', taskId: null, reviewId: null, id: 'earlier', at: '2026-10-14T09:30:00Z',
    title: view.asked.title, label: 'Review finished', text: 'The old setting is still used in two examples.' };
  const taskId = view.asked.taskId;
  window.bridge = { ...window.bridge, readAgentHistory, decisionTimelines: async () => [earlier], decisionTimeline: async key => key === work ? [
    { taskId, id: `${id.replace('question:', 'request:')}:1`, at: MESSAGE_AT, label: 'You asked the dev agent', text: 'Is the rename safe for old clients?' },
    { taskId, id: 'resolved:old', at: '2026-10-14T09:20:00Z', label: 'You answered', text: 'Which name? retry_limit' },
    { taskId, id: 'approval:old', at: '2026-10-14T09:15:00Z', label: 'Question', text: 'Which name?\n1. retry_limit\n2. retries' },
    { taskId, id: 'request:first:1', at: '2026-10-14T09:00:00Z', label: 'You asked the dev agent', text: 'Rename the setting without breaking clients.' },
    earlier, { id: 'ask', at: '2026-10-14T09:32:00Z', label: 'You asked privately', text: 'Can we support both spellings?' },
    { id: 'reply', at: '2026-10-14T09:35:00Z', label: 'Reviewer', text: 'Yes. We can warn when the old setting is used.' },
  ] : [] };
  return { ...view, dispose: () => { view.dispose(); window.bridge = before; } };
}

const MENTION_58 = 'wait:pr:owner/repository#58';
/** What the backend settles for #58, with `rest` over it. */
const settled58 = (lead: string | null, rest: Partial<PullDecisionDto> = {}): PullDecisionDto =>
  ({ pull: 'owner/repository#58', lead, covered: [], held: [], covers: [], fixing: null, also: null, question: null, ...rest });

/** A pull request asks once: the request the backend lets through shows, with the history of all of them, and the one behind it stays out. */
async function unifiesDecisionRequests(): Promise<void> {
  const view = unifiedFixture('question:unified', async () => [settled58('question:unified', { held: [MENTION_58] })]);
  try {
    await settle();
    await settle();
    const count = element<HTMLElement>('.upfront__tab.is-decide .upfront__tab-count', view.host, 'Decide counts the work').textContent;
    assert(count === '1' && upNext(view.host) === null, 'An agent question and a mention on the same pull request share one position');
    const timeline = () => element<HTMLElement>('.decision-timeline', view.host, 'History stays on the card').textContent ?? '';
    // The question opens on its activity, which ends in its choices: the latest events show; earlier ones and a step's commands open on request.
    element<HTMLElement>('.is-decision .decision-activity', view.host, 'The question opens on its activity');
    view.host.querySelector<HTMLButtonElement>('.decision-timeline .slate-tl-more button')?.click();
    await settle();
    [...view.host.querySelectorAll<HTMLButtonElement>('.decision-timeline .slate-tl-link')].find(button => /^Show \d+ steps?$/.test(button.textContent ?? ''))?.click();
    await settle();
    const request = [...view.host.querySelectorAll<HTMLElement>('.decision-timeline .slate-tl-item')].find(item => item.textContent?.includes('without breaking clients'));
    assert(request !== undefined && timeline().includes('Which name?') && timeline().includes('retry_limit')
      && request.getBoundingClientRect().top < element<HTMLElement>('[role="radio"]', view.host, 'The live question has choices').getBoundingClientRect().top,
    'The original request and earlier answer precede the new choices');
    // The question carries its own latest log, even where the same work shows in the activity above it.
    const context = element<HTMLElement>('.slate-tl-current .slate-qctx', view.host, 'The question carries its context');
    assert(context.textContent?.includes('npm test') === true, `The question shows the task's latest log: ${context.textContent}`);
    const asked = element<HTMLElement>('.slate-qctx-part[data-part="asked"]', context, 'It opens with the message it follows');
    assert(context.firstElementChild === asked && asked.textContent?.startsWith('Your last message') === true && asked.textContent.includes('Is the rename safe for old clients?')
      && timeline().split('Is the rename safe for old clients?').length === 2, `The user's message leads to the question, and shows once: ${timeline()}`);
    // The question itself heads the card; the item it ends in stands for it. The mention is an event of its activity, with no button of its own.
    assert(timeline().includes('The old setting') && view.host.querySelector('.decision-card__question')?.textContent === 'Keep max_retries working for one more release?'
      && !timeline().includes('Keep max_retries') && timeline().includes('sam mentioned you')
      && timeline().includes('npm test') && timeline().includes('retries') && view.host.querySelectorAll('[role="radio"]').length === 2
      && !timeline().includes('Answer this request'),
      `History joins the review, question and mention: ${timeline()}`);
    showDecide(MENTION_58);
    await settle();
    assert(view.host.querySelector('.is-decision') !== null && view.host.querySelector('.upfront-pick') === null, 'An alert for a request behind it opens its pull request’s card');
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host, 'The window has Updates').click();
    await settle();
    const saved: string[] = [];
    window.bridge = { ...window.bridge, cardThread: async (key, create) => !create && key === 'pr:owner/repository#58' ? VIEW.id : null,
      getAssistantConversation: async () => ({ ...VIEW, items: [{ ...VIEW.items[1], text: 'The compatibility test passed.' }] }),
      saveDecisionEvents: async events => { saved.push(...events.map(event => event.text)); } };
    element<HTMLButtonElement>('.decision-history', view.host, 'Updates keeps open work').click();
    await settle();
    await settle();
    const work = element<HTMLButtonElement>('.decision-history__list .home-fold__row', view.host, 'Updates lists the open work');
    if (work.getAttribute('aria-expanded') !== 'true') work.click();
    await until(() => saved.includes('The compatibility test passed.'), 'Updates picks up a reply that arrived after leaving Decide');
    assert(timeline().includes('The compatibility test passed.') && timeline().includes('Can we support both spellings?'), 'The history reads the same in Updates');
    assert(view.words.length === 0 && view.marks.length === 0, 'Reading history acts on nothing');
  }
  finally { view.dispose(); }
}

/**
 * One click answers everything a pull request asks: the review's card says what else it covers and carries its task's open question, Fix it
 * sends all of it, and nothing else of that pull request comes up while the task works.
 */
async function settlesAPullRequestWithOneClick(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const review: WaitingDto = { ...QUEUE_CHANGES, item: { ...QUEUE_CHANGES.item, ref: 'pr:owner/repository#58', target: target('PULL', { repo: 'owner/repository', number: 58 }) } };
  const question = { text: 'Keep max_retries working for one more release?', options: ['Keep it for one more release', 'Remove it'] };
  let decisions = [settled58(MENTION_58, { covered: ['question:one-click'], covers: ['failed checks', 'the conflict with its base branch'], question })];
  const view = upFrontFixture({ waiting: [review], id: 'question:one-click', pulls: async () => decisions });
  const fixed: unknown[][] = [];
  window.bridge = { ...window.bridge, fixAgendaItem: async (...args: unknown[]) => {
    fixed.push(args);
    // The task takes the fix, and the pull request waits behind it.
    decisions = [settled58(null, { held: [MENTION_58, view.asked.id] })];
    view.redraw();
    return AGENDA;
  } } as unknown as Bridge;
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'The review has the pull request’s one card');
  try {
    await settle();
    await settle();
    assert(view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count')?.textContent === '1' && view.host.querySelector('.is-decision') === null,
      'The review and the older question are one decision');
    assert(card().textContent?.includes('Also covers failed checks and the conflict with its base branch.') === true
      && card().textContent?.includes('The agent also asked: Keep max_retries working for one more release?') === true, `The card says what one answer settles: ${card().textContent}`);
    const answers = () => [...card().querySelectorAll<HTMLButtonElement>('.request-question [role="radio"]')];
    assert(answers().length === 2 && answers().every(each => each.getAttribute('aria-checked') === 'false'), 'The agent’s answers show, and none is picked for the user');
    answers()[1].click();
    await settle();
    assert(answers()[1].getAttribute('aria-checked') === 'true', 'A click picks the answer');
    buttonIn(card(), 'Fix it')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The fix runs after its hold');
    await until(() => fixed.length === 1, 'The fix starts');
    assert(JSON.stringify(fixed[0]) === JSON.stringify(['pr:owner/repository#58', null, 'Remove it']), `One message carries the answer: ${JSON.stringify(fixed[0])}`);
    await until(() => view.host.querySelector('.upfront-pick') === null, 'The card leaves');
    await settle();
    assert(view.host.querySelector('.is-decision') === null && view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count') === null,
      'The question does not take its place: one click settled the pull request');

    // The task stops without settling it: that is new, so the pull request comes back, once, with the stopped task in front.
    const stopped: AppNotice = { ...notice('failed:one-click', 'FAILURE', 'task-up', 'Rename the retry setting'), pullRequest: 'owner/repository#58', message: 'The agent exited' };
    decisions = [settled58(stopped.id, { covered: [MENTION_58], fixing: 'sam’s review', also: 'The checks failed on this pull request\'s last push.' })];
    now += 60_000;
    view.notify([stopped]);
    await until(() => view.host.querySelector('.assistant-card.is-request')?.textContent?.includes('sam’s review') === true, 'The stopped task brings the pull request back');
    const back = element<HTMLElement>('.assistant-card.is-request', view.host, 'The stopped task has the card');
    assert(view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count')?.textContent === '1' && back.textContent?.includes('stopped while working on sam’s review') === true,
      `It says what the task was working on: ${back.textContent}`);
    buttonIn(back, 'Retry')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The retry runs after its hold');
    await until(() => view.words.length === 1, 'The task is asked again');
    assert(view.words[0][1] === 'Try again.\n\nThe pull request also needs this. The checks failed on this pull request\'s last push.',
      `The retry carries what the task was not asked yet: ${JSON.stringify(view.words[0])}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** What Shifting asks about a rule is a card without the amber of what waits. A yes can be undone first, and then says what is so from now on. */
async function turnsARuleOnFromHome(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, notices: [ruleNotice(BUILT_IN.merge, 5)] });
  const turned: unknown[][] = [];
  window.bridge = { ...window.bridge, turnOnAgentRule: async (...args: unknown[]) => { turned.push(args); return []; } } as unknown as Bridge;
  const card = () => element<HTMLElement>('.rule-card', view.host, 'The question has a card');
  try {
    await settle();
    await settle();
    assert(card().textContent?.includes('Merge your approved pull requests for you from now on?') === true && card().querySelector('.decision-box') === null && buttonIn(card(), 'Later') === undefined, `Its card asks, and nothing waits: ${card().textContent}`);
    buttonIn(card(), 'Yes, from now on')?.click();
    await settle();
    assert(acting(card()) === 'Turning it on5sUndo' && turned.length === 0, `The yes can still be undone: ${acting(card())}`);
    now += HOLD_MS;
    assert(timers.tick() > 0, 'It turns on after its hold');
    await until(() => barNote(view.host) === 'From now on Shifting merges yours once they are approved and checks pass', `The bar says what is so from now on: ${barNote(view.host)}`);
    assert(JSON.stringify(turned) === JSON.stringify([['builtin-merge-when-ready', 'TURN_ON', 1]]), `It turned on the version the card showed: ${JSON.stringify(turned)}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** A merge that its rule could not do is one click on its card, for the commit that the rule had. A queue only takes it in, and the bar says so. */
const UNMERGED: AppNotice = { ...notice('rule-action:builtin-merge-when-ready:pr:4021:rule:1:ready:abc123:FAILED:1792135800000', 'FAILURE', 'rule:builtin-merge-when-ready:pr:4021', QUEUE_MERGE.item.title),
  turnId: null, laneId: 'Rules', pullRequest: 'owner/repository#4021', pullRequestTitle: QUEUE_MERGE.item.title,
  message: 'Could not merge it: The merge queue dropped it because lint failed: an import is unused',
  ruleRun: { subject: 'owner/repository#4021', title: QUEUE_MERGE.item.title, occurredAt: '2026-10-16T07:10:00Z', verdict: 'PENDING', suggestion: true, outcome: 'FAILED',
    skipped: 'Could not merge it: The merge queue dropped it because lint failed: an import is unused',
    authorization: { ruleId: 'builtin-merge-when-ready', ruleName: 'Merge approved pull requests', ruleVersion: 1 } } };
async function mergesWhatARuleCouldNot(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  let headSha = 'newer';
  const sent: unknown[][] = [], gone: string[] = [];
  const view = upFrontFixture({ question: false, notices: [UNMERGED], waiting: [QUEUE_MERGE], pulls: async () => [{ pull: 'owner/repository#4021', lead: UNMERGED.id,
    covered: [`wait:${QUEUE_MERGE.item.ref}`], held: [], covers: [], fixing: null, also: null, question: null }] });
  window.bridge = { ...window.bridge, findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number }), refreshPullRequestDetailByRef: async () => ({}),
    fetchPullRequestDetailByRef: async (repo: string, number: number) => prDetail({ repo, number, viewerCanWrite: true, headSha }), fetchMergeMode: async () => ({ mergeQueue: true }),
    mergePr: async (...args: unknown[]) => { sent.push(args); return { merged: false, queued: true }; }, removeAppNotice: async (id: string) => { gone.push(id); } } as unknown as Bridge;
  const card = () => element<HTMLElement>('.assistant-card.is-request', view.host, 'The merge that failed has the card');
  const merge = async () => {
    buttonIn(card(), 'Merge')?.click();
    await settle();
    assert(acting(card()) === 'Merging5sUndo', `The merge can still be undone: ${acting(card())}`);
    now += HOLD_MS;
    assert(timers.tick() > 0, 'It runs after its hold');
  };
  try {
    await settle();
    await settle();
    assert(view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count')?.textContent === '1' && card().textContent?.includes(UNMERGED.message) === true, `One card says why it failed: ${card().textContent}`);
    assert(card().querySelector('.assistant-actions button')?.textContent === 'Merge', `Merging it leads: ${card().querySelector('.assistant-actions')?.textContent}`);
    const box = card().querySelector('.decision-box')?.textContent ?? '';
    assert(box.includes('Your rule could not merge it') && !box.includes('Merge approved pull requests') && card().querySelector('.rule-source')?.textContent === 'Merge approved pull requests', `The rule is named once, in the corner: ${box}`);
    // The title, the arrow after it and the number all open the pull request.
    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent<{ number?: number }>).detail.number); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { for (const at of ['.decision-card__open', '.decision-card__arrow', 'button.decision-card__repo']) element<HTMLButtonElement>(at, card(), `${at} opens the pull request`).click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    assert(opened.join() === '4021,4021,4021', `Each opens it: ${opened.join()}`);
    await merge();
    await until(() => card().textContent?.includes('New commits arrived after this card was drawn.') === true, 'A commit the rule never had is not merged');
    assert(sent.length === 0 && gone.length === 0, 'Nothing was sent, and the card stays');
    headSha = 'abc123';
    await merge();
    await until(() => barNote(view.host) === 'Merge requested', `The queue took it: ${barNote(view.host)}`);
    assert(JSON.stringify(sent) === JSON.stringify([[4021, 'owner/repository', 4021, 'when-ready', 'abc123', 'ws1']]) && gone.join() === UNMERGED.id, `It is sent once, and its card goes: ${JSON.stringify(sent)} ${gone.join()}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** Home once a merge the user clicked there went out, so the next card leads; `tick` lets what is held next run, `stop` gives the clock back. */
async function mergedOnHome() {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, waiting: [QUEUE_MERGE, QUEUE_CHANGES] });
  let turned: string[] = [];
  window.bridge = { ...window.bridge, turnOnAgentRule: async (id: string) => { turned = [...turned, id]; return []; },
    findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number }), refreshPullRequestDetailByRef: async () => ({}),
    fetchPullRequestDetailByRef: async (repo: string, number: number) => prDetail({ repo, number, viewerCanWrite: true, headSha: 'abc123' }), fetchMergeMode: async () => ({ mergeQueue: false }),
    mergePr: async () => ({ merged: true }) } as unknown as Bridge;
  const decision = () => view.host.querySelector('.upfront__body .upfront-pick')?.getAttribute('aria-label');
  const tick = () => { now += HOLD_MS; return timers.tick(); };
  await settle();
  await settle();
  buttonIn(element<HTMLElement>(`.upfront-pick[aria-label="${QUEUE_MERGE.item.title}"]`, view.host, 'Decide shows the approved change'), 'Merge')?.click();
  await settle();
  assert(tick() > 0, 'The merge runs after its hold');
  await until(() => barNote(view.host) === 'Merged', `The merge went out: ${barNote(view.host)}`);
  view.queue([QUEUE_CHANGES]);
  await handedOver(view.host, () => decision() === QUEUE_CHANGES.item.title, 'The next card leads');
  return { view, decision, tick, turned: () => turned.join(), stop: () => { timers.restore(); Date.now = clock; } };
}

/** The question about merging whose newest time is the merge of `mergedOnHome`. */
const MERGED_ASK = ruleNotice(BUILT_IN.merge, 5, { subject: 'Owner/Repository#4021', title: QUEUE_MERGE.item.title });

/**
 * Merged by hand once more, and Shifting asks right there: what the user did leads, with the question under it, over the card they went on to,
 * which stays the one decision. When its newest time was somewhere else, the question waits its turn at the end instead.
 */
async function asksWhereTheUserJustDidIt(): Promise<void> {
  const { view, decision, tick, turned, stop } = await mergedOnHome();
  const count = () => view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count')?.textContent;
  try {
    view.notify([ruleNotice(BUILT_IN.merge, 5)]);
    await settle();
    assert(view.host.querySelector('.rule-done') === null && count() === '2', `One about another pull request waits its turn: ${count()}`);
    view.notify([MERGED_ASK]);
    await settle();
    const card = element<HTMLElement>('.rule-done', view.host, 'What the user did comes with the question');
    assert(card.querySelector('header p')?.textContent === `Merged ${QUEUE_MERGE.item.title} repository #4021` && buttonIn(card, 'Open #4021') !== undefined,
      `It says what the user did: ${card.querySelector('header')?.textContent}`);
    assert(card.textContent?.includes('Merge your approved pull requests for you from now on?') === true && card.textContent.includes('You merged the last 5 yourself'), `Then it asks: ${card.textContent}`);
    assert(decision() === QUEUE_CHANGES.item.title && count() === '1' && upNext(view.host) === null, `The card the user went on to stays the one decision: ${decision()}, ${count()}`);
    buttonIn(card, 'Yes, from now on')?.click();
    await settle();
    assert(acting(card) === 'Turning it on5sUndo' && turned() === '', `The yes can still be undone: ${acting(card)}`);
    await takeBack(barUndo(view.host));
    assert(tick() === 0 && turned() === '' && decision() === QUEUE_CHANGES.item.title, `Undo leaves everything where it was: ${decision()}`);
    buttonIn(card, 'Yes, from now on')?.click();
    await settle();
    assert(tick() > 0, 'It turns on after its hold');
    await until(() => view.host.querySelector('.rule-done') === null, 'Answered, it is gone');
    assert(turned() === 'builtin-merge-when-ready' && barNote(view.host) === 'From now on Shifting merges yours once they are approved and checks pass', `The bar says what is so from now on: ${barNote(view.host)}`);
  }
  finally {
    view.dispose();
    stop();
  }
}

/**
 * A pull request can move after its question was asked: the card says so while Shifting checks it, an answer sent on the old state comes
 * back with what changed, and the next click sends it anyway.
 */
async function checksAnAnswerBeforeItIsSent(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ id: 'question:moved' });
  const sent: unknown[][] = [];
  window.bridge = { ...window.bridge, sendWordsToTask: async (...args: unknown[]) => {
    sent.push(args);
    return args[3] === undefined ? { queued: false, moved: null } : { queued: false, moved: 'Since this was asked, you requested a review from sam' };
  } } as unknown as Bridge;
  const check = (running: boolean) => { view.asked.check = { read: 'read-1', running }; view.redraw(); };
  const send = async (label: string) => {
    const button = buttonIn(view.host, label);
    assert(button !== undefined, `The card offers ${label}: ${[...view.host.querySelectorAll('button')].map(each => each.textContent).join(' | ')}`);
    button.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The answer goes after its hold');
  };
  try {
    check(true);
    await settle();
    await settle();
    assert(view.host.querySelector('.is-decision')?.textContent?.includes('Checking what changed') === true, 'The card says it is being checked');
    check(false);
    await settle();
    assert(view.host.querySelector('.is-decision')?.textContent?.includes('Checking what changed') === false, 'Checked, it says nothing more');
    press(document.body, 'Enter');
    await send('Send answer');
    await until(() => view.host.querySelector('.home-fail')?.textContent === 'Since this was asked, you requested a review from sam. Nothing was sent.',
      `The card comes back with what changed: ${view.host.querySelector('.home-fail')?.textContent}`);
    assert(sent.length === 1 && sent[0][3] === 'read-1', `The answer names what the user saw: ${JSON.stringify(sent)}`);
    assert(!press(document.body, 'Enter'), 'A second Return at once sends nothing anyway');
    await send('Send anyway');
    await until(() => sent.length === 2 && sent[1][3] === undefined, `The next click sends it unchecked: ${JSON.stringify(sent)}`);
    assert(sent[1][1] === sent[0][1], 'With the same answer');
    // Home opened again no longer says what changed, so the next answer is checked too.
    view.leave();
    view.redraw();
    await settle();
    assert(buttonIn(view.host, 'Send anyway') === undefined, 'Send anyway never shows without what changed');
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** What Finished keeps of a card Shifting took back. */
const TAKEN_BACK = { id: 'left:question:gone', card: 'question:gone', outcome: 'No longer needed: you requested reviews from sam and riley', option: null, tone: 'neutral' as const,
  verdict: 'Who should review it?', key: 'repository#58', options: ['sam', 'riley'], chosen: null, source: 'APP' as const, failed: null, detail: null };

/** A card Shifting took back is listed in Finished with why, and Ask me anyway brings it back; when its task moved on, the row says so. */
async function asksAgainFromFinished(): Promise<void> {
  const view = upFrontFixture({ question: false });
  const asked: unknown[] = [];
  let shown = false;
  // A phone and the backend write the whole name.
  const left = { ...TAKEN_BACK, key: 'owner/repository#58', at: new Date().toISOString() };
  window.bridge = { ...window.bridge, homeDecisions: async () => shown ? [] : [left], askAnyway: async (card: string) => { asked.push(card); return { shown }; } } as unknown as Bridge;
  try {
    window.dispatchEvent(new Event('shifting:home-decisions'));
    await openFinished(view.host);
    const row = () => view.host.querySelector<HTMLButtonElement>('[aria-label="Decided in the last 24 hours"] .upfront-list__row');
    await until(() => row()?.textContent?.includes('No longer needed: you requested reviews from sam and riley') === true, `Finished says why the card left: ${row()?.textContent}`);
    assert(row()?.querySelector('.upfront-list__key')?.textContent === 'repository #58', `In a list the owner is left out: ${row()?.querySelector('.upfront-list__key')?.textContent}`);
    row()?.click();
    await settle();
    assert(view.host.querySelector('.upfront-detail')?.textContent?.includes('checked by Shifting') === true, 'Opened, it says who took it back');
    buttonIn(view.host, 'Ask me anyway')?.click();
    await until(() => view.host.querySelector('.upfront-detail [role="alert"]')?.textContent === 'Its task has moved on, so there is nothing left to answer.',
      'A task that moved on has no card to bring back');
    shown = true;
    buttonIn(view.host, 'Ask me anyway')?.click();
    await until(() => row() === null, 'Brought back, its line leaves Finished');
    assert(JSON.stringify(asked) === '["question:gone","question:gone"]', `It asks for its own card: ${JSON.stringify(asked)}`);
  }
  finally { view.dispose(); }
}

/** An alert's card opens Decide with that card first, over the person who came first, and it stays there as Decide's card on screen. */
async function opensDecideAtAnAlertsCard(): Promise<void> {
  const view = upFrontFixture({ waiting: [QUEUE_REVIEW] });
  try {
    await settle();
    await settle();
    const next = () => element<HTMLElement>('.upfront-next', view.host, 'Decide names what comes next').textContent ?? '';
    assert(next().includes('Keep max_retries working'), `riley's review comes first on its own, the question next: ${next()}`);
    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    await settle();
    showDecide(view.asked.id);
    await settle();
    const tab = element<HTMLElement>('.upfront__tab.is-decide', view.host, 'The window has a Decide tab');
    assert(tab.getAttribute('aria-selected') === 'true' && next().includes('Add metadata cache'), `The alert's question shows first, riley's review next: ${next()}`);
    showDecide();
    await settle();
    assert(next().includes('Add metadata cache'), `Shown, it stays first as the card on screen: ${next()}`);
  }
  finally { view.dispose(); }
}

/**
 * Decide puts a person's ask before the agents' cards and the user's own pull request, keeps the card on screen while new items arrive,
 * and Today no longer lists what Decide holds; Hold offers when the item comes back, and waits five seconds with Undo like any action.
 */
async function putsPeopleFirstInDecide(): Promise<void> {
  const view = upFrontFixture();
  try {
    await settle();
    await settle();
    const shown = () => element<HTMLElement>('.upfront__body', view.host, 'Decide shows').textContent ?? '';
    assert(view.host.querySelector('.upfront-pick') === null && shown().includes('Keep max_retries working'), `Decide shows the agent’s question: ${shown()}`);
    view.queue([QUEUE_MERGE, QUEUE_REVIEW]);
    await settle();
    assert(view.host.querySelector('.upfront-pick') === null && shown().includes('Keep max_retries working'),
      `The question on screen stays while new items arrive: ${shown()}`);
    const next = element<HTMLElement>('.upfront-next', view.host, 'Decide names what comes next');
    assert(next.textContent?.includes('Add metadata cache') === true, `riley's review request comes next, before the user's own change: ${next.textContent}`);
    const count = element<HTMLElement>('.upfront__tab.is-decide .upfront__tab-count', view.host, 'Decide counts what waits').textContent;
    assert(count === '3', `Decide counts the review request, the question and the user's change: ${count}`);
    const position = element<HTMLElement>('.upfront__position', view.host, 'The bar says where the open card stands');
    assert(position.textContent === '1 of 3', `The bar counts what Decide counts: ${position.textContent}`);
  }
  finally { view.dispose(); }

  const fresh = upFrontFixture({ waiting: [QUEUE_MERGE, QUEUE_REVIEW] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Add metadata cache"]', fresh.host, 'A fresh look shows the person first');
    assert(card.textContent?.includes('Review now') === true && card.textContent.includes('riley asked for your review'), `The card says what riley waits for: ${card.textContent}`);
    element<HTMLButtonElement>('[aria-label="More"]', card, 'The card has a menu for the rest').click();
    await settle();
    const more = element<HTMLElement>('.atn-menu', document, 'The menu opens');
    assert(more.textContent?.includes('Not interested') === true && more.textContent.includes('out for a year') && more.textContent.includes('Dismissuntil they ask again'), `Each says how long it lasts: ${more.textContent}`);
    const action = element<HTMLElement>('.slate-menu__label', more, 'The action has a label');
    const hint = element<HTMLElement>('.slate-menu__note', more, 'The action has a hint');
    const actionStyle = getComputedStyle(action);
    const bodyStyle = getComputedStyle(document.body);
    assert(actionStyle.fontSize === bodyStyle.fontSize && actionStyle.fontWeight === bodyStyle.fontWeight
      && parseFloat(getComputedStyle(hint).fontSize) < parseFloat(actionStyle.fontSize), 'Menu actions use regular body text and smaller hints');
    assert(action.getBoundingClientRect().right <= hint.getBoundingClientRect().left && more.scrollWidth <= more.clientWidth,
      'The action and its hint both fit in the menu');
    closeMenu();
    await settle();
    assert(document.querySelector('.atn-menu') === null, 'A press beside the menu closes it');
    buttonIn(card, 'Later')?.click();
    await settle();
    const options = [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')].map(each => each.querySelector('.slate-menu__label')?.textContent);
    assert(JSON.stringify(options) === JSON.stringify(['Tomorrow', 'Next push', 'Checks pass']), `Later offers tomorrow, the next push and the checks: ${JSON.stringify(options)}`);
    document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')[0].click();
    await settle();
    const waiting = element<HTMLElement>('.upfront-pick[aria-label="Add metadata cache"]', fresh.host, 'The card stays while Later waits');
    assert(acting(waiting) === 'Setting aside until tomorrow5sUndo' && buttonsOff(waiting) && barNote(fresh.host) === 'Setting aside until tomorrow' && fresh.held.length === 0,
      `Later keeps the card with its buttons off, and says what waits, with Undo: ${acting(waiting)} ${barNote(fresh.host)}`);
    await takeBack(buttonIn(waiting, 'Undo'));
    const back = element<HTMLElement>('.upfront-pick[aria-label="Add metadata cache"]', fresh.host, 'Undo keeps the card');
    assert(fresh.held.length === 0 && acting(back) === null && buttonIn(back, 'Later')?.disabled === false && barNote(fresh.host) === null,
      'The card’s Undo takes it back before anything is sent, and its buttons work again');

    element<HTMLButtonElement>('.upfront__tab.is-today', fresh.host, 'The window has a Today tab').click();
    await settle();
    assert(!(element<HTMLElement>('.upfront__body', fresh.host, 'Today shows').textContent ?? '').includes('Add metadata cache'),
      'Today no longer lists the review request Decide holds');
  }
  finally { fresh.dispose(); }
}

async function holdsAgentCardsInDecide(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const failed = { ...notice('failed:review-hold', 'FAILURE', 'task-review-hold', 'Review the metadata cache'), reviewId: 'review-hold',
    pullRequest: 'Owner/Repository#31377', pullRequestTitle: 'Add metadata cache', message: 'The reviewer reached its usage limit.' };
  const question = { ...notice('question:local-hold', 'QUESTION', 'task-local-hold', 'Choose a cache setting'), message: 'Which cache size should we use?' };
  const start = async (card: HTMLElement, choice: string, labels: string[]) => {
    const later = buttonIn(card, 'Later');
    assert(later !== undefined, 'The agent card offers Later');
    later.click();
    await settle();
    const menu = element('.atn-menu');
    const options = [...menu.querySelectorAll<HTMLButtonElement>('.slate-menu__item')];
    const offered = options.map(option => option.querySelector('.slate-menu__label')?.textContent);
    assert(menu.getAttribute('aria-label') === 'Show again' && JSON.stringify(offered) === JSON.stringify(labels),
      `Later offers the applicable options: ${JSON.stringify(offered)}`);
    options[labels.indexOf(choice)].click();
    await settle();
  };
  const finish = () => {
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The hold runs after its Undo window');
  };
  try {
    // Nobody asked the user for this one: they started the review themselves, so what became of it is theirs to decide here.
    const review = upFrontFixture({ question: false, notices: [failed], waiting: [QUEUE_MERGE] });
    try {
      const failure = () => review.host.querySelector<HTMLElement>('.assistant-card[data-strip="failed"]');
      await until(() => failure() !== null, 'Decide shows the review that failed');
      const card = element<HTMLElement>('.assistant-card[data-strip="failed"]', review.host);
      const choices = ['Tomorrow', 'Next push'];
      await start(card, 'Next push', choices);
      assert(acting(failure())?.startsWith('Setting aside until the next push') === true && barNote(review.host) === 'Setting aside until the next push',
        `The card and the bar say when it will come back: ${acting(failure())} ${barNote(review.host)}`);
      await takeBack(barUndo(review.host));
      timers.tick();
      const back = element<HTMLElement>('.assistant-card[data-strip="failed"]', review.host, 'Undo brings the failed review back');
      assert(review.held.length === 0 && buttonIn(back, 'Later') !== undefined, 'Undo restores the failed review without setting it aside');

      await start(back, 'Next push', choices);
      finish();
      await until(() => failure() === null && review.host.querySelector<HTMLElement>('.upfront-pick')?.getAttribute('aria-label') === QUEUE_MERGE.item.title,
        'The held review makes way for the next decision');
      assert(JSON.stringify(review.held) === JSON.stringify([[`notice:${failed.id}`, 'push', null, 'pr:ws1:Owner/Repository#31377']])
        && upNext(review.host) === null, 'Next push holds the exact review with its scoped PR, without a duplicate queue item');

      review.queue([QUEUE_MERGE]);
      await until(() => upNext(review.host)?.textContent?.includes(failed.pullRequestTitle) === true, 'The review returns to the queue after a push');
    }
    finally { review.dispose(); }

    const local = upFrontFixture({ question: false, notices: [question], waiting: [QUEUE_MERGE] });
    try {
      const card = element<HTMLElement>(`.assistant-card[data-card="${question.id}"]`, local.host, 'Decide shows the question without a pull request');
      hold('waiting:all', { pending: 'Marking 2 notices as read', done: 'Marked 2 notices as read', icon: Wrench },
        { verdict: '2 notices', itemKey: '', by: 'Waiting on you', covers: [question.id, failed.id] }, async () => {});
      await until(() => acting(card)?.startsWith('Marking 2 notices as read') === true && buttonsOff(card), 'The question waits for Mark all as read to finish');
      await takeBack(barUndo(local.host));
      assert(acting(card) === null && timers.tick() === 0, 'Undo on Home cancels the batch');
      await start(card, 'Tomorrow', ['Tomorrow']);
      finish();
      await until(() => !card.isConnected, 'The question leaves the queue when held');
      const [call] = local.held;
      assert(call?.[0] === `notice:${question.id}` && call[1] === 'tomorrow' && call[3] === undefined, 'Tomorrow holds the question without a pull request');
    }
    finally { local.dispose(); }

    const base = window.bridge;
    const visibility = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
    const updates = new Set<() => void>();
    const wake = createFixtureRoot();
    let agenda: AgendaDto = { ...AGENDA, heldNotices: [question.id, failed.id], nextHoldAt: new Date(now + HOLD_MS).toISOString(), waitingOnHoldEvent: true };
    const AgendaHolds = () => {
      const today = useTodayAgenda();
      return <output>{today.agenda?.heldNotices?.join(',')}</output>;
    };
    window.bridge = { ...base, getAgendaToday: async () => agenda,
      onPullRequestsSynced: listener => { updates.add(listener); return () => { updates.delete(listener); }; } };
    Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: () => 'visible' });
    forgetCached('seed:agenda:');
    try {
      flushSync(() => wake.root.render(<AgendaHolds />));
      await until(() => wake.host.textContent === `${question.id},${failed.id}` && updates.size === 1, 'The agenda reads both holds and listens for pushes');
      agenda = { ...agenda, heldNotices: [failed.id], nextHoldAt: null };
      now += HOLD_MS;
      assert(timers.tick() > 0, 'The agenda schedules a refresh for the hold deadline');
      await until(() => wake.host.textContent === failed.id, 'The agenda refreshes when the timed hold expires');
      agenda = { ...agenda, heldNotices: [], waitingOnHoldEvent: false };
      updates.forEach(sync => sync());
      await until(() => wake.host.textContent === '' && updates.size === 0, 'The agenda refreshes when pull requests sync and stops listening once the hold ends');
    }
    finally {
      wake.dispose();
      window.bridge = base;
      forgetCached('seed:agenda:');
      if (visibility !== undefined) Object.defineProperty(Document.prototype, 'visibilityState', visibility);
    }
  }
  finally { timers.restore(); Date.now = clock; }
}

/** On the app's first open the queue's people and pull requests arrive with Today's read, after the notices: Decide opens on them, with no countdown. */
async function opensOnDecideWhenTheQueueLoadsLate(): Promise<void> {
  const view = upFrontFixture({ question: false, loading: true });
  try {
    await settle();
    await settle();
    // Until then nothing is called empty.
    const shows = () => view.host.querySelector('.upfront__body')?.textContent ?? '';
    assert(shows().includes('Loading today’s picks…') && !shows().includes('No picks'), `Today is still being read: ${shows()}`);
    view.queue([QUEUE_REVIEW]);
    await settle();
    const tab = view.host.querySelector('.upfront__tab[aria-selected="true"]')?.textContent ?? '';
    assert(tab.startsWith('Decide'), `The first look opens on Decide: ${tab}`);
    assert(view.host.querySelector('.upfront-back') === null, 'What waits on the first read is not a new decision');
  }
  finally { view.dispose(); }

  // The agents' cards that are there before it are half of the queue. Which of them stands second then says nothing of what comes first.
  const [settled, waits] = ['settled', 'waits'].map(each => ({ ...notice(`question:${each}-early`, 'QUESTION', `task-${each}-early`, `The task that ${each}`), message: `Is it ${each}?` }));
  const early = upFrontFixture({ question: false, loading: true, notices: [settled, waits] });
  try {
    await until(() => early.host.querySelector('.is-decision') !== null, 'An agent’s question is there already');
    early.queue([QUEUE_MENTION], [waits]);
    await settle();
    const first = early.host.querySelector('.upfront__body')?.textContent ?? '';
    assert(first.includes(QUEUE_MENTION.item.title), `The person who asks leads: ${first}`);
  }
  finally { early.dispose(); }
}

/**
 * A person's question comes with the reply its read drafted, in full to edit before it posts; the user's own change with changes asked for
 * offers its fix first, and an approved one its merge.
 */
async function preparesTheStepOfEachQueueItem(): Promise<void> {
  const mention = upFrontFixture({ question: false, waiting: [QUEUE_MENTION], reads: { [QUEUE_MENTION.item.ref]: MENTION_READ } });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Cache tag lookups per connection"]', mention.host, 'Decide shows sam’s question');
    const box = element<HTMLTextAreaElement>('.decision-answer .comment-box textarea', card, 'The card holds the drafted reply in a comment box');
    assert(box.value === 'Per connection: a shared cache would leak tags across tenants.', `The box holds the drafted reply: ${box.value}`);
    assert(card.querySelector('.decision-card__rest')?.textContent === 'sam asks you which way the cache should go.', `The card says why it needs the user: ${card.textContent}`);
    const ask = card.querySelector('.decision-card__question')?.textContent;
    assert(ask === MENTION_READ.happening && card.querySelector('.home-summary') === null, `A read with no intent says what is happening as the ask, once: ${ask}`);
    assert(card.querySelector('.decision-card__yours') === null && card.querySelector('.decision-card__mark')?.getAttribute('aria-label') === 'Pull request',
      'Someone else’s pull request has no you-mark');
    assert(buttonIn(card, 'Send reply')?.disabled === false, 'The drafted reply can be sent');
    const label = () => card.querySelector('.comment-box__whose')?.textContent ?? null;
    assert(label() === 'Drafted', `The box says the Assistant drafted these words: ${label()}`);
    changeInput(box, `${box.value} Each tenant has its own.`);
    await settle();
    assert(label() === null && card.querySelector('.comment-box__count')?.textContent === '2 of 2', `Edited, the words are the user's, with the draft kept before them: ${label()}`);
    element<HTMLButtonElement>('[aria-label="Earlier words"]', card, 'The draft can be had back').click();
    await settle();
    assert(label() === 'Drafted' && box.value === 'Per connection: a shared cache would leak tags across tenants.', `It is as it was drafted: ${box.value}`);
    changeInput(box, 'One more line of a long reply.\n'.repeat(40));
    await settle();
    assert(box.getBoundingClientRect().height <= window.innerHeight * 0.6 + 1 && box.scrollHeight > box.clientHeight, `A long reply scrolls in its own box: ${box.getBoundingClientRect().height}`);
    changeInput(box, '  ');
    await settle();
    assert(buttonIn(card, 'Send reply')?.disabled === true, 'An empty reply cannot be sent');
  }
  finally { mention.dispose(); dropWords(`reply:wait:${QUEUE_MENTION.item.ref}:pull`); }

  const own = upFrontFixture({ question: false, waiting: [QUEUE_CHANGES, QUEUE_MERGE] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Route reads by client tags"]', own.host, 'Decide shows the user’s change with changes asked for');
    assert(card.querySelector('.decision-card__question')?.textContent === 'sam requested changes' && buttonIn(card, 'Fix it')?.classList.contains('is-primary') === true,
      `Changes asked for make the fix the step: ${card.textContent}`);
    assert(card.querySelector('.slate-tl-current .slate-tl-text')?.textContent === 'Should an agent fix what the review asks for?',
      `The request leads with what it asks: ${card.querySelector('.slate-tl-current')?.textContent}`);
    const mark = card.querySelector('.decision-card__mark');
    assert(mark?.getAttribute('aria-label') === 'Your pull request' && mark.querySelector('.decision-card__yours') !== null && card.textContent?.includes('Your pull request') === false,
      'The user’s own pull request has the you-mark on its icon, and no kind word');
    assert(card.querySelector('.upfront-chore') === null, 'Answering changes asked for is the user’s own work, not a chore');
    const next = element<HTMLElement>('.upfront-next', own.host, 'Decide names what comes next');
    assert(next.textContent?.includes('Retry the commit on conflict') === true, `The approved change waits next: ${next.textContent}`);
  }
  finally { own.dispose(); }

  const ready = upFrontFixture({ question: false, waiting: [QUEUE_MERGE] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Retry the commit on conflict"]', ready.host, 'Decide shows the approved change');
    assert(buttonIn(card, 'Merge') !== undefined && buttonIn(card, 'Dismiss') === undefined && buttonIn(card, 'Done')?.title.includes('comes back if someone writes or a check fails again') === true,
      `An approved change of the user's offers Merge, and Done says when it comes back: ${card.textContent}`);
    const chore = element<HTMLElement>('.upfront-chore', card, 'Merging says it is a chore');
    assert(chore.textContent === 'Chore' && chore.title.includes('turn it on in Rules') === true, `The chore says how it can leave the user’s hands: ${chore.title}`);
  }
  finally { ready.dispose(); }
}

/** Failing checks lead with the rerun while one may help, and with the fix once their logs or a rerun showed that it would not. */
async function leadsWithWhatCanHelpFailingChecks(): Promise<void> {
  const failing = (number: number, title: string, changes: Partial<WaitingDto>, why: string): WaitingDto => ({ ...QUEUE_MERGE, checks: 'failing', fixable: true, ...changes,
    item: { ...QUEUE_MERGE.item, ref: `pr:owner/repository#${number}`, action: 'rerun', title, why, target: target('PULL', { repo: 'owner/repository', number }) } });
  const shows = async (entry: WaitingDto, question: string, buttons: string[]) => {
    const view = upFrontFixture({ question: false, waiting: [entry] });
    try {
      await settle();
      await settle();
      const card = element<HTMLElement>(`.upfront-pick[aria-label="${entry.item.title}"]`, view.host, 'Decide shows the failing checks');
      const labels = [...card.querySelectorAll<HTMLButtonElement>('.card-acting__buttons .upfront-button')].map(button => button.textContent ?? '');
      const primary = card.querySelector('.card-acting__buttons .is-primary')?.textContent;
      assert(card.querySelector('.slate-tl-current .slate-tl-text')?.textContent === question && primary === buttons[0]
        && buttons.every((label, index) => labels[index] === label) && !labels.slice(buttons.length).some(label => label === 'Fix it' || label.startsWith('Rerun')),
      `${entry.item.title}: ${card.querySelector('.slate-tl-current')?.textContent} | ${primary} | ${labels.join(', ')}`);
      assert(card.querySelector('.decision-card__question')?.textContent === entry.item.why, `The card says why: ${card.querySelector('.decision-card__question')?.textContent}`);
    }
    finally { view.dispose(); }
  };
  await shows(failing(5601, 'May pass', {}, '5 checks failed on your last push'), 'Run the failed checks again, or let an agent fix them?', ['Rerun checks', 'Fix it']);
  await shows(failing(5602, 'Fails again', { failsAgain: true }, 'build failed: a class is missing'), 'Should an agent fix the failed checks?', ['Fix it', 'Rerun checks']);
  // Not watched, so no task of the user's can make the fix.
  await shows(failing(5603, 'Not watched', { failsAgain: true, fixable: false }, '2 checks failed again after a rerun'), 'Open it and fix the failed checks.', ['Open', 'Rerun checks']);
}

/** Opens what the rule behind a request card did, from the card's menu. */
async function opensItsRule(card: HTMLElement): Promise<void> {
  element<HTMLButtonElement>('[aria-label="More"]', card, 'The card has its menu').click();
  await settle();
  const choice = [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')].find(each => each.textContent?.includes('Why you see this'));
  assert(choice !== undefined, 'The menu says why the card is here');
  choice?.click();
  await settle();
}

/**
 * A card a rule shaped names it, and its history says what happened, why, what the rule did and what the user did; an item no rule read
 * names none, and a pick names Today's picks.
 */
async function namesTheRuleBehindEachCard(): Promise<void> {
  const read = upFrontFixture({ question: false, waiting: [QUEUE_MENTION], reads: { [QUEUE_MENTION.item.ref]: MENTION_READ } });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Cache tag lookups per connection"]', read.host, 'Decide shows sam’s question');
    assert(card.querySelector('.rule-source') === null && card.textContent?.includes('Read what people ask') === false, `The rule waits behind the menu, not on the card: ${card.textContent}`);
    await opensItsRule(card);
    const history = element<HTMLElement>('.rule-history[aria-label="What Read what people ask did"]', document.body, 'Its history opens');
    const text = history.textContent ?? '';
    assert(text.includes('What happenedsam asks whether the cache should be per connection.') && text.includes('Whysam asks you which way the cache should go.')
      && text.includes('What it didDrafted the reply below for you to edit and send') && text.includes('Your answerWaiting for you'), `The history says each step: ${text}`);
    assert(element<HTMLAnchorElement>('.rule-history__rules', history, 'It links to the rules').getAttribute('href') === '#/settings/agents/rules',
      'It opens Settings → Rules, where the rule is switched off');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(document.querySelector('.rule-history') === null, 'Escape closes it');
  }
  finally { read.dispose(); }

  const own = upFrontFixture({ question: false, waiting: [QUEUE_MERGE] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Retry the commit on conflict"]', own.host, 'Decide shows the approved change');
    element<HTMLButtonElement>('[aria-label="More"]', card, 'The card has its menu').click();
    await settle();
    assert(document.querySelector('.atn-menu')?.textContent?.includes('Why you see this') === false, 'The user’s own pull request came to the queue by itself');
    closeMenu();
  }
  finally { own.dispose(); }

  const picks = upFrontFixture({ question: false });
  try {
    await settle();
    await settle();
    const pick = element<HTMLElement>('.home-today', picks.host, 'Today shows its head pick');
    const rule = element<HTMLButtonElement>('.rule-source', pick, 'The pick says why it is here');
    assert(rule.title === 'What Today’s picks did here' && rule.textContent !== '', `Its reason opens what Today’s picks did: ${rule.title} ${rule.textContent}`);
  }
  finally { picks.dispose(); }
}

const minutesAgo = (minutes: number): string => new Date(Date.now() - minutes * 60_000).toISOString();

const quietRow = (fields: Pick<AssistantQuietDto, 'id' | 'title' | 'key' | 'target' | 'at'> & Partial<AssistantQuietDto>): AssistantQuietDto =>
  ({ state: null, why: 'Nothing is left for you.', what: 'It ran the tests.', checked: [], notChecked: [], bots: false, told: false, ...fields });
const quietPull = (number: number, title: string, minutes: number, fields: Partial<AssistantQuietDto> = {}): AssistantQuietDto => quietRow({ id: `pr:owner/repository#${number}`, title,
  key: `owner/repository#${number}`, state: 'open', target: target('PULL', { repo: 'owner/repository', number }), at: minutesAgo(minutes), ...fields });

/** What the Assistant handled: a failed check it sent to its task and a push Decide for me allowed, then what needed nothing from the user, today and earlier. */
const HANDLED: AssistantWeekDto = {
  did: [
    { id: 'builtin-hand-off-chores:chore:4031', title: 'Recover matches outside the filter', key: 'owner/repository#4031', why: 'Fixed its failing checks. It pushed the fix.',
      steps: [{ at: minutesAgo(25), text: 'Fixed its failing checks' }], at: minutesAgo(25), target: target('PULL', { repo: 'owner/repository', number: 4031 }), rule: 'Fix failing checks and conflicts', acts: 'builtin-hand-off-chores', decided: false,
      wrong: false, waitRemovedSeconds: null },
    { id: 'approval-push', title: 'Cache tag lookups per connection', key: 'owner/repository', why: 'Allowed the push. You asked to push once the tests pass.',
      steps: [{ at: minutesAgo(80), text: 'Allowed the push' }], at: minutesAgo(80), target: target('TASK', { id: 'task-tags' }), rule: 'Decide for me', acts: null, decided: true,
      wrong: false, waitRemovedSeconds: 360 },
  ],
  quiet: [
    quietRow({ id: 'task:task-files', title: 'Group small files before a compaction', key: 'owner/repository#4032', state: 'draft', why: 'The rebase added nothing new, so nothing was pushed. Checks pass.',
      what: 'The task rebased its branch on main and got the same files that the pull request already has.', checked: ['Unit tests pass', 'Merges cleanly'], notChecked: ['Slow tests did not run'],
      target: target('TASK', { id: 'task-files' }), at: minutesAgo(40) }),
    quietPull(4795, 'Move region size helpers', 62, { why: 'riley only thanked you for your review.', what: 'riley thanked you.' }),
    quietPull(4033, 'Close the writer once', 70, { why: 'Only coverage.', what: 'Coverage stayed at 81%', bots: true }),
    quietRow({ id: 'task:task-ten', title: 'Run the slow tests ten times', key: 'owner/repository', why: 'All ten runs passed, so there was nothing to change.', what: 'All ten runs passed, so there was nothing to change.',
      target: target('TASK', { id: 'task-ten' }), at: minutesAgo(125) }),
    quietPull(4034, 'Read the footer once', 300, { why: 'Only coverage.', what: 'Coverage rose to 84%', bots: true }),
    // Its question waits in Decide, and #4021 waits there to be merged.
    quietRow({ id: 'task:task-up', title: 'Asks in Decide', key: 'owner/repository#58', state: 'open', target: target('TASK', { id: 'task-up' }), at: minutesAgo(310) }),
    quietPull(4021, 'Waits in Decide', 320),
    ...[1, 2, 3, 4].map(day => quietPull(4040 + day, `Earlier change ${day}`, day * 24 * 60 + 60)),
  ],
  answering: [],
};

/** Decide over what the Assistant handled, with every change it asks for written down; `waiting` puts a question and a merge in Decide. */
function handledHome({ waiting = true } = {}) {
  const calls: unknown[][] = [];
  const base = window.bridge;
  const said: StoredThread = { actor: 'riley', eventType: 'commented', timestamp: minutesAgo(64), body: 'Thanks for the careful look. The empty region was a real bug.', remoteId: 1, payload: EMPTY_TIMELINE_PAYLOAD };
  window.bridge = { ...base, ...STORED_ROWS, findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number, author: 'riley' }), findStoredActivity: async () => [said],
    tellTask: async (...args: unknown[]) => { calls.push(['tell', ...args]); }, setPrMonitored: async (...args: unknown[]) => { calls.push(['monitor', ...args]); return pr({ id: 4795, repo: 'owner/repository', number: 4795 }); },
    getAgentRules: async () => [{ ...BUILT_IN.fix, mode: 'AUTO' }],
    watchAgentRule: async (...args: unknown[]) => { calls.push(['watch', ...args]); return [{ ...BUILT_IN.fix, version: 7 }]; },
    turnOnAgentRule: async (...args: unknown[]) => { calls.push(['on', ...args]); return []; } } as unknown as Bridge;
  const view = upFrontFixture({ question: waiting, waiting: waiting ? [QUEUE_MERGE] : [], week: HANDLED, login: 'alex' });
  const line = () => element<HTMLElement>('section[aria-label="What the Assistant handled"]', view.host, 'The Assistant’s line is under the card');
  const row = (title: string) => {
    const found = [...line().querySelectorAll<HTMLElement>('.handled__item')].find(each => each.querySelector('.handled__title > span')?.textContent === title);
    assert(found !== undefined, `The list has “${title}”: ${line().textContent}`);
    return found;
  };
  return { ...view, calls, line, row, open: async (title: string) => { element<HTMLButtonElement>('.handled__hit', row(title), 'A row opens').click(); await settle(); },
    dispose: () => { view.dispose(); window.bridge = base; } };
}

/**
 * What the Assistant did, and what needed nothing from the user, is one line under Decide's card. It opens to a row each, with the reason;
 * what still waits in Decide is never in it. A row's bell asks to be told the next time, and what a rule did can be stopped there.
 */
async function listsWhatTheAssistantHandled(): Promise<void> {
  const view = handledHome();
  const asked: AssistantRequest[] = [];
  const stop = onOpenAssistant(request => asked.push(request));
  const said = (title: string) => view.row(title).querySelector('.handled__said')?.textContent ?? null;
  const last = () => JSON.stringify(view.calls.at(-1));
  try {
    await until(() => view.host.querySelector('.rv-line__first') !== null, 'The line shows folded while something waits');
    assert(view.line().textContent === 'Assistant2done for you5needed nothing from youRecover matches outside the filter: Fixed its failing checks. It pushed the fix.Show',
      `It counts the last day and names the newest with its reason: ${view.line().textContent}`);
    element<HTMLButtonElement>('.rv-line__first', view.line(), 'The line opens where it is clicked').click();
    await settle();
    const titles = [...view.line().querySelectorAll('.handled__title > span')].map(each => each.textContent);
    assert(JSON.stringify(titles) === JSON.stringify(['Recover matches outside the filter', 'Cache tag lookups per connection', 'Group small files before a compaction', 'Move region size helpers',
      '2 updates by bots', 'Run the slow tests ten times']), `What it did comes first, bots share a row, and what waits in Decide is not in it: ${titles.join(' | ')}`);

    await view.open('Recover matches outside the filter');
    const chore = () => view.row('Recover matches outside the filter');
    assert([...chore().querySelectorAll('.handled__lines dd')].map(each => each.textContent).join('. ') === 'Fixed its failing checks', `It says what happened: ${chore().textContent}`);
    buttonIn(chore(), 'Stop doing this')?.click();
    await until(() => said('Recover matches outside the filter') !== null, 'It says what changes');
    assert(last() === '["watch","builtin-hand-off-chores"]' && said('Recover matches outside the filter')?.startsWith('The next failed check or conflict comes to you, with Fix on its card.') === true,
      `The rule is off and watches again: ${last()} ${said('Recover matches outside the filter')}`);
    buttonIn(chore(), 'Undo')?.click();
    await until(() => said('Recover matches outside the filter') === null, 'Undo takes it back');
    assert(last() === '["on","builtin-hand-off-chores","PUSH",7]', `Undo turns the rule on again as it was, with its pushes: ${last()}`);
    await view.open('Recover matches outside the filter');
    assert(buttonIn(element('.handled__row', chore()), 'Stop doing this')?.title === 'Turn “Fix failing checks and conflicts” off', 'A closed row stops its rule too, and says which');
    buttonIn(element('.handled__row', chore()), 'Stop doing this')?.click();
    await until(() => said('Recover matches outside the filter') !== null, 'The row opens on what the click did');
    buttonIn(chore(), 'Undo')?.click();
    await until(() => said('Recover matches outside the filter') === null, 'With its Undo');

    await view.open('Cache tag lookups per connection');
    const push = view.row('Cache tag lookups per connection');
    assert(push.textContent?.includes('You usually take 6 min to answer these yourself.') === true && buttonIn(push, 'Stop doing this') === undefined, `Decide for me’s answer says the wait it took away: ${push.textContent}`);
    element<HTMLButtonElement>('.agt-wrong', push, 'Decide for me’s answer offers Wrong').click();
    await settle();
    assert(JSON.stringify(view.wrongs) === JSON.stringify([{ approvalId: 'approval-push' }]), `Wrong names the card: ${JSON.stringify(view.wrongs)}`);

    const bell = (title: string) => element<HTMLButtonElement>('.handled__bell button', view.row(title), 'A row has a bell');
    bell('Group small files before a compaction').click();
    await until(() => said('Group small files before a compaction') !== null, 'The bell opens its row on what it did');
    const files = view.row('Group small files before a compaction');
    assert(last() === '["tell","task-files",true]' && files.textContent?.includes('You will be told each time this task finishes.') === true && files.textContent.includes('Slow tests did not run')
      && bell('Group small files before a compaction').title.startsWith('You will be told'), `A task tells each finish from now on: ${last()} ${files.textContent}`);
    buttonIn(files, 'Undo')?.click();
    await until(() => said('Group small files before a compaction') === null, 'Undo takes it back');
    assert(last() === '["tell","task-files",false]' && buttonIn(files, 'Tell me next time') !== undefined, `Undo stops it: ${last()}`);

    let watched = 0;
    const count = () => { watched++; };
    window.addEventListener('shifting:pr-monitor-changed', count);
    bell('Move region size helpers').click();
    await until(() => said('Move region size helpers') !== null, 'A pull request is watched');
    window.removeEventListener('shifting:pr-monitor-changed', count);
    assert(last() === '["monitor",4795,true,"ws1"]' && watched === 1 && said('Move region size helpers') === 'You will be told about new activity on #4795.', `It tells new activity: ${last()} ${said('Move region size helpers')}`);
    await until(() => view.row('Move region size helpers').textContent?.includes('The empty region was a real bug.') === true, 'The opened row shows what was said');

    const bots = view.row('2 updates by bots');
    assert(bots.querySelector('.handled__bell button') === null && bots.textContent?.includes('repository #4033, repository #4034') === true, `Bots’ row names where: ${bots.textContent}`);
    await view.open('2 updates by bots');
    assert(bots.textContent?.includes('Coverage rose to 84%') === true, `It opens to what each said: ${bots.textContent}`);

    element<HTMLButtonElement>('[aria-label="Ask about this"]', files, 'A row can be asked about').click();
    assert(asked[0]?.about?.words === 'About the task “Group small files before a compaction” (owner/repository#4032), which you said needs nothing from me: ', `The question starts from the row: ${JSON.stringify(asked[0])}`);

    const earlier = element<HTMLButtonElement>('.home-fold__row', view.line(), 'The days before are behind a fold');
    earlier.click();
    await settle();
    const before = () => view.line().querySelectorAll('[aria-label="Handled by the Assistant earlier this week"] > .handled__item').length;
    assert(earlier.textContent === 'Earlier this week4' && before() === 3, `The fold counts them and starts with three: ${earlier.textContent} ${before()}`);
    buttonIn(view.line(), 'Show 1 more')?.click();
    await settle();
    assert(before() === 4, 'The rest shows on request');
    element<HTMLButtonElement>('.rv-line__fold', view.line(), 'The line folds again').click();
    await settle();
    assert(view.line().querySelector('.handled__item') === null, 'Folded, it is one line');

    // Finished counts and lists the same rows.
    await openFinished(view.host);
    const finished = element<HTMLElement>('.home-updates__finished-list [aria-label="Handled by the Assistant in the last 24 hours"]', view.host, 'Finished lists what the Assistant handled');
    assert(finished.querySelectorAll('.handled__item').length === 6, `Finished has the same rows: ${finished.textContent}`);
  }
  finally {
    stop();
    view.dispose();
  }
}

/** With nothing waiting on the user, Decide opens the Assistant's list by itself and stays on it. */
async function staysOnWhatTheAssistantHandled(): Promise<void> {
  const timers = controlTimers(1400);
  const view = handledHome({ waiting: false });
  try {
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-decide', view.host, 'The window has a Decide tab').click();
    await until(() => view.host.querySelectorAll('.handled__item').length > 0, 'The list is open by itself');
    assert(view.host.querySelector('[aria-label="Nothing left to decide"]') !== null && view.line().textContent?.includes('Hide') === true, 'It is under the card that says so');
    assert(timers.tick() === 0 && view.host.querySelector('.upfront__tab.is-decide[aria-selected="true"]') !== null, 'Decide does not hand over to Today while there is something to read');
    element<HTMLButtonElement>('.rv-line__fold', view.line(), 'It can be hidden').click();
    await settle();
    assert(view.line().querySelector('.handled__item') === null, 'Hidden, it is one line');
  }
  finally {
    view.dispose();
    timers.restore();
  }
}

/** A finish the user only asked to hear of says so, takes Got it, and Stop telling me turns that off after its Undo. */
async function stopsTellingAboutATask(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const told: string[][] = [];
  const base = window.bridge;
  window.bridge = { ...base, tellTask: async (...args: unknown[]) => { told.push(args.map(String)); } } as unknown as Bridge;
  const view = upFrontFixture({ question: false, notices: [TOLD] });
  try {
    await settle();
    // News alone does not take the window from Today; its alert opens it here.
    showDecide(TOLD.id);
    await settle();
    const card = element<HTMLElement>('.upfront__body .assistant-card', view.host, 'The finish has a card');
    assert(card.textContent?.includes('You asked to be told.') === true && buttonIn(card, 'Got it')?.classList.contains('is-primary') === true, `It says why it is here: ${card.textContent}`);
    buttonIn(card, 'Stop telling me')?.click();
    await settle();
    assert(told.length === 0 && barNote(view.host)?.startsWith('Turning this off') === true, `Nothing changes for five seconds: ${barNote(view.host)}`);
    now += HOLD_MS;
    assert(timers.tick() > 0, 'It runs after its hold');
    await until(() => told.length === 1, 'The task goes quiet again');
    assert(told[0].join() === 'task-ten,false', `It names its task: ${told[0].join()}`);
  }
  finally {
    view.dispose();
    window.bridge = base;
    timers.restore();
    Date.now = clock;
  }
}

/** Updates leaves out what the Assistant's line says needed nothing, but never a pull request whose bell the user set. */
async function keepsWatchedPullRequestsInUpdates(): Promise<void> {
  const [watched, other] = updateRows(Date.now()).slice(2, 4).map((item, index): AttentionItem => index > 0 || item.pr == null ? item
    : { ...item, pr: { ...item.pr, monitoredAt: minutesAgo(600) } });
  const base = window.bridge;
  window.bridge = { ...base, ...STORED_ROWS } as unknown as Bridge;
  const view = upFrontFixture({ question: false, attention: [watched, other], login: 'alex', week: { did: [], quiet: [watched, other].map(item => quietPull(item.number, item.title, 1)), answering: [] } });
  try {
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host, 'The window has an Updates tab').click();
    await until(() => view.host.querySelector('.home-updates')?.textContent?.includes(watched.title) === true, 'The watched one shows');
    assert(view.host.querySelector('.home-updates')?.textContent?.includes(other.title) === false, 'The other is only in the Assistant’s list');
  }
  finally {
    view.dispose();
    window.bridge = base;
  }
}

/** The next finish of a task the user asked to be told about. */
const TOLD: AppNotice = { ...notice('finished:turn-ten', 'TURN_FINISHED', 'task-ten', 'Run the slow tests ten times'), delivery: 'ANNOUNCE', deliveryReason: 'You asked to be told.',
  message: 'All ten runs passed again, so there was nothing to change.' };

/** Opens Updates and its Finished fold, where what the Assistant handled is listed. */
async function openFinished(host: HTMLElement): Promise<void> {
  await settle();
  element<HTMLButtonElement>('.upfront__tab.is-updates', host, 'The window has an Updates tab').click();
  await until(() => host.querySelector('button.home-updates__finished') !== null, 'Updates ends with Finished');
  host.querySelector<HTMLButtonElement>('button.home-updates__finished')?.click();
  await settle();
}

/** Home's composer sends with a square button, its arrow in the middle. */
async function centersTheSendArrow(): Promise<void> {
  const view = upFrontFixture({ id: 'question:send-arrow' });
  try {
    await settle();
    const input = askInput(view.host);
    changeInput(input, 'ci');
    await settle();
    const send = element<HTMLButtonElement>('.assistant-home .agt-send', view.host, 'The composer can send');
    const box = send.getBoundingClientRect();
    const arrow = element<SVGElement>('svg', send, 'The send button draws its arrow').getBoundingClientRect();
    const off = Math.max(Math.abs(arrow.left + arrow.width / 2 - box.left - box.width / 2), Math.abs(arrow.top + arrow.height / 2 - box.top - box.height / 2));
    assert(!send.disabled && box.width === 24 && box.height === 24 && off <= 0.5,
      `The send is a 24px square with its arrow centered: ${box.width}×${box.height}, arrow off by ${off}px`);
    // A highlighted @word shows the keyword layer under the draft, which must take the draft's own box or the caret leaves the text.
    changeInput(input, '@dev sas');
    await settle();
    const layer = element<HTMLElement>('.assistant-home .agt-compose__highlights', view.host, 'The keyword layer is drawn');
    const metrics = (node: Element) => { const style = getComputedStyle(node); return [style.paddingTop, style.paddingLeft, style.lineHeight, style.fontSize].join(' '); };
    assert(layer.querySelector('.agt-compose__keyword')?.textContent === '@dev' && metrics(layer) === metrics(input),
      `The keyword layer lines up with the draft: ${metrics(layer)} against ${metrics(input)}`);
  }
  finally { view.dispose(); }
}

/** Home's composer, what it asks about, and who it asks. */
const askInput = (host: ParentNode) => element<HTMLTextAreaElement>('.assistant-home textarea', host, 'Home has its composer');
const askAbout = (host: ParentNode) => askInput(host).placeholder;
/** Home's composer names who answers on one button, and the others in its list; a thread's desk shows them all. */
const whoButton = (host: ParentNode) => host.querySelector<HTMLButtonElement>('[aria-label^="Who to ask: "]');
const askPeople = (host: ParentNode) => {
  const button = whoButton(host);
  if (button === null) return [...host.querySelectorAll<HTMLButtonElement>('.home-ask__people > button')];
  if (button.getAttribute('aria-expanded') === 'false') flushSync(() => button.click());
  return [...host.querySelectorAll<HTMLButtonElement>('.home-ask__who > .slate-menu__item')];
};
const personName = (person: HTMLElement) => (person.querySelector('span') ?? person).textContent;
const askNames = (host: ParentNode) => {
  const names = askPeople(host).map(personName).join();
  const button = whoButton(host);
  if (button !== null) flushSync(() => button.click());
  return names;
};
const askWho = (host: ParentNode) => whoButton(host)?.textContent
  ?? askPeople(host).filter(person => person.getAttribute('aria-pressed') === 'true').map(personName).join();

/**
 * Card conversations on a bridge that keeps every send. A send waits for `deliver`, or fails with its reason when that returns one; what it
 * took then joins its card's conversation, with the Assistant's answer.
 */
function askBridge(deliver: (text: string) => Promise<string | null> = async () => null): { sent: unknown[][] } {
  const sent: unknown[][] = [];
  const items = new Map<string, AssistantItemDto[]>();
  const said = (conversationId: string, id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
    id, conversationId, at: new Date().toISOString(), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null });
  window.bridge = { ...window.bridge,
    cardThread: async (key: string, create: boolean) => { if (create && !items.has(key)) items.set(key, []); return items.has(key) ? key : null; },
    sendAssistantMessage: async (...args: unknown[]) => {
      sent.push(args);
      const [conversation, text] = args as [string, string];
      const failure = await deliver(text);
      if (failure !== null) throw new Error(failure);
      const order = sent.length;
      items.set(conversation, [...items.get(conversation) ?? [], said(conversation, `u${order}`, 'USER', text), said(conversation, `a${order}`, 'REPLY', `Answer to: ${text}`)]);
      return `u${order}`;
    },
    getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], items: items.get(id) ?? [], rows: {} }) } as unknown as Bridge;
  return { sent };
}

/** The + of a card's composer opens the lists of stored work, as in every box for an agent. */
async function picksStoredItemsOnACard(): Promise<void> {
  const hide = showPage();
  const view = upFrontFixture({ question: false, waiting: [QUEUE_REVIEW] });
  const { sent } = askBridge(() => Promise.resolve(null));
  window.bridge.searchComposerItems = async () => [{ ref: 'jira:cloud:10042', title: 'Expire snapshots', number: 'ICE-7', where: 'ICE', at: '2026-11-25T08:00:00Z' }];
  try {
    await settle();
    await settle();
    element<HTMLButtonElement>('.assistant-home [aria-label="Add files or work"]', view.host, 'The composer has its +').click();
    await settle();
    [...view.host.querySelectorAll<HTMLButtonElement>('.assistant-home [role="menuitem"]')].find(item => item.textContent?.startsWith('Jira tickets'))?.click();
    await until(() => view.host.querySelector('.assistant-home .agt-mentions [role="option"]') !== null, 'Its list opens');
    enter(askInput(view.host));
    await settle();
    assert(askInput(view.host).value === 'Expire snapshots ICE-7 ' && sent.length === 0, `Return picks it and sends nothing: ${askInput(view.host).value}`);
    changeInput(askInput(view.host), `${askInput(view.host).value}is the same`);
    await settle();
    enter(askInput(view.host));
    await until(() => sent.length === 1, 'The words are sent');
    assert(sent[0][1] === '[Expire snapshots ICE-7](jira:cloud:10042) is the same', `The Assistant can open it: ${sent[0][1]}`);
  }
  finally { view.dispose(); hide(); }
}

/**
 * Every card keeps its own unsent words, and they are fixed to it once sent: moving on while a send is under way changes nothing, and
 * words that were not taken come back to their own card only.
 */
async function keepsEachCardsWords(): Promise<void> {
  const review = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5101', title: 'Words one', target: target('PULL', { repo: 'owner/repository', number: 5101 }) } };
  const merge = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5102', title: 'Words two', target: target('PULL', { repo: 'owner/repository', number: 5102 }) } };
  const hide = showPage();
  const view = upFrontFixture({ question: false, waiting: [review, merge] });
  let fail: (reason: string) => void = () => {};
  const { sent } = askBridge(text => text.includes('fails') ? new Promise<string>(resolve => { fail = resolve; }) : Promise.resolve(null));
  const step = async (label: 'Next card' | 'Previous card') => {
    element<HTMLButtonElement>(`[aria-label="${label}"]`, view.host, `The window has ${label}`).click();
    await settle();
  };
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label');
  try {
    await settle();
    await settle();
    assert(shown() === 'Words one' && askAbout(view.host) === 'Ask about #5101' && askWho(view.host) === 'Assistant', `The composer is about the card shown: ${shown()} ${askAbout(view.host)}`);
    changeInput(askInput(view.host), 'This one fails');
    pickAgent(view.host, 'Reviewer');
    await settle();
    assert(askWho(view.host) === 'Reviewer' && document.activeElement === askInput(view.host), `The reviewer is picked, and the caret is back in the words: ${askWho(view.host)}`);
    await step('Next card');
    assert(shown() === 'Words two' && askAbout(view.host) === 'Ask about #5102' && askInput(view.host).value === '' && askWho(view.host) === 'Assistant',
      `The next card starts with its own words and answerer: "${askInput(view.host).value}" ${askWho(view.host)}`);
    changeInput(askInput(view.host), 'Words for two');
    await step('Previous card');
    assert(askInput(view.host).value === 'This one fails' && askWho(view.host) === 'Reviewer', `The first card has its own back: "${askInput(view.host).value}" ${askWho(view.host)}`);

    enter(askInput(view.host));
    await until(() => sent.length === 1, 'The words are sent');
    await settle();
    const left: string = askInput(view.host).value;
    assert(left === '' && element('.upfront-pick .decision-answer > .card-thread', view.host, 'The conversation shows').textContent?.includes('This one fails') === true,
      `Sent, the words are in the card's conversation, over its answer: "${left}"`);
    const box = document.body.appendChild(document.createElement('dialog'));
    box.showModal();
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    box.remove();
    assert(view.host.querySelector('.card-thread') !== null, 'Escape in a box over Home does not leave the conversation behind it');
    changeInput(askInput(view.host), 'And one more thing');
    await settle();
    await step('Next card');
    assert(shown() === 'Words two' && askInput(view.host).value === 'Words for two', `The second card keeps its words during the send: "${askInput(view.host).value}"`);
    fail('The reviewer is busy');
    await settle();
    await settle();
    assert(askInput(view.host).value === 'Words for two' && sent.length === 1, 'A send that fails later changes nothing on another card');
    enter(askInput(view.host));
    await until(() => sent.length === 2, 'The second card sends its own words');
    assert(JSON.stringify(sent.map(call => call.slice(0, 4))) === JSON.stringify([
      ['pr:owner/repository#5101', '@reviewer This one fails', ['wait:pr:owner/repository#5101'], 'pr:owner/repository#5101'],
      ['pr:owner/repository#5102', 'Words for two', ['wait:pr:owner/repository#5102'], 'pr:owner/repository#5102']]),
      `Each card's words went about that card, to who was picked there: ${JSON.stringify(sent)}`);
    await step('Previous card');
    assert(shown() === 'Words one' && askInput(view.host).value === 'This one fails\n\nAnd one more thing' && view.host.querySelector('.card-thread') === null,
      `The words that were not taken are back on their own card, above what was begun there since: "${askInput(view.host).value}"`);

    // Taken, a question is asked once, also when the conversation can't be read right after it.
    const { getAssistantConversation } = window.bridge;
    window.bridge.getAssistantConversation = async () => { throw new Error('The helper did not answer.'); };
    changeInput(askInput(view.host), 'Is it safe?');
    enter(askInput(view.host));
    changeInput(askInput(view.host), 'And then');
    await until(() => sent.length === 3, 'It is taken');
    await settle();
    assert(askInput(view.host).value === 'And then' && view.host.querySelector('.assistant-home [role="alert"]') === null, `The box has only the words written since: "${askInput(view.host).value}"`);
    window.bridge.getAssistantConversation = getAssistantConversation;
    const again = performance.now();
    await until(() => view.host.querySelector('.card-thread')?.textContent?.includes('Answer to: @reviewer Is it safe?') === true, 'The conversation shows it as soon as it can be read');
    assert(performance.now() - again < 2_000, `Which is asked for every second: ${performance.now() - again}`);
  }
  finally { view.dispose(); hide(); }
}

/**
 * A card whose action ran says so before the next one takes its place, with nothing in it changed by what was read meanwhile. A press right after
 * still means the old card, so the new one takes none for a moment. What the user steps to is there at once. While they write about the old one, or
 * read what they asked, it stays.
 */
async function handsOneDecisionOver(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  let view = upFrontFixture({ question: false, waiting: [QUEUE_MENTION, QUEUE_MERGE] });
  const cleared: string[] = [];
  // What the action leaves in the history is stored once it ran.
  const did = { taskId: null, id: 'reply', at: '2026-10-14T09:35:00Z', label: 'You replied', text: 'Yes, check them.' };
  window.bridge = { ...window.bridge, gotItPick: async (ref: string) => { cleared.push(ref); return AGENDA; }, decisionTimeline: async () => cleared.length === 0 ? [] : [did] } as unknown as Bridge;
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'Decide has a card');
  const shown = () => card().getAttribute('aria-label');
  const stage = () => view.host.querySelector<HTMLElement>('.upfront__stack')?.dataset.stage;
  const other = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#4024', title: 'Name the retry setting', target: target('PULL', { repo: 'owner/repository', number: 4024 }) } };
  const [first, second, third, fourth] = [QUEUE_MENTION, QUEUE_MERGE, QUEUE_CHANGES, other].map(each => each.item.title);
  try {
    await until(() => view.host.querySelector('.upfront-pick') !== null && upNext(view.host) !== null, 'Two decisions wait');
    assert(shown() === first && stage() === undefined, `The first one is there at once: ${shown()} ${stage()}`);
    const old = card(), words = old.querySelector('.decision-answer textarea')?.textContent, events = () => old.querySelectorAll('.decision-timeline > li').length, before = events();
    buttonIn(old, 'Dismiss')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() === 1, 'It runs after its hold');
    await until(() => acting(old)?.startsWith('Dismissed') === true, 'The card says what was done');
    assert(shown() === first && old.querySelector('.card-acting .lucide-check') !== null && buttonsOff(old) && upNext(view.host)?.textContent?.includes(second) === true,
      `With a check, its buttons still off, and the same card next: ${old.textContent}`);
    view.queue([QUEUE_MERGE]);
    await settle();
    assert(old.isConnected && old.querySelector('.decision-answer textarea')?.textContent === words, 'A read that no longer lists it changes nothing in it');
    await until(() => shown() === second || events() !== before, 'Then the next one takes its place');
    assert(shown() === second, `Nothing that comes in above its words pushes them away first: ${before} events, then ${events()}`);
    assert(!old.isConnected && stage() === 'arriving' && upNext(view.host) === null, `The row that named it closes: ${stage()}`);
    buttonIn(card(), 'Done')?.click();
    dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, cancelable: true }));
    await settle();
    assert(acting(card()) === null && barNote(view.host) === 'Dismissed', `A late press does nothing: ${acting(card())} ${barNote(view.host)}`);
    await until(() => stage() === undefined, 'After a moment it takes presses');
    buttonIn(card(), 'Done')?.click();
    await settle();
    assert(acting(card()) === 'Marking done5sUndo' && cleared.join() === QUEUE_MENTION.item.ref, `Then a press is meant for it: ${acting(card())} ${cleared.join()}`);
    await takeBack(barUndo(view.host));

    // One that went by itself has nothing to say, and leaves as softly. Next card is there at once.
    view.queue([QUEUE_MENTION, QUEUE_MERGE, QUEUE_CHANGES]);
    await until(() => upNext(view.host) !== null, 'More wait');
    const last = shown();
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    assert(shown() !== last && stage() === undefined, `The next card is there at once and takes presses: ${shown()} ${stage()}`);
    const gone = shown();
    view.queue([QUEUE_MENTION, QUEUE_MERGE, QUEUE_CHANGES].filter(each => each.item.title !== gone));
    await handedOver(view.host, () => shown() !== gone, 'One answered somewhere else makes way');
    assert(barNote(view.host) === null || barNote(view.host) === 'Dismissed', `And says nothing: ${barNote(view.host)}`);
    view.dispose();

    // An agent's question goes with its notice, and the facts of the others are read again right then. It hands over as softly.
    view = upFrontFixture({ id: 'question:handed-over', waiting: [QUEUE_MENTION, QUEUE_MERGE] });
    const question = () => view.host.querySelector<HTMLElement>('.is-decision');
    await until(() => view.host.querySelector('.upfront-pick') !== null && upNext(view.host) !== null, 'A person leads');
    const send = (repeat: boolean) => dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, repeat, cancelable: true }));
    send(false);
    view.queue([QUEUE_MERGE]);
    await handedOver(view.host, () => buttonIn(question(), 'Send answer') !== undefined, 'Then a question');
    send(true);
    await settle();
    assert(barNote(view.host) === null, `A key that is down since the card before answers nothing: ${barNote(view.host)}`);
    view.goUnder();
    send(false);
    await settle();
    assert(barNote(view.host) === null && toasts().length === 0, `Nor does one pressed on a page that lies over Home: ${barNote(view.host) ?? toasts()[0]?.textContent}`);
    view.redraw();
    const star: StarredPage = { key: 'pull:owner/repository#1', target: { kind: 'pull', repo: 'owner/repository', number: 1, workspaceId: 'ws1' }, title: 'Add metadata cache', meta: 'owner/repository #1', starredAt: ago(60), openedAt: ago(5) };
    const nothing = () => {}, press = (at: Element) => { otherKey(at); at.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true })); };
    window.bridge = { ...window.bridge, listWorkspaces: async () => [], findStoredPullRequest: async () => null, getMedals: async () => MEDALS, seeMedals: async () => MEDALS } as Bridge;
    const heard: string[] = [];
    for (const [name, box] of [
      ['Starred', <StarredBox list={{ slots: [star, ...Array.from({ length: 7 }, () => null)] }} pending={null} onOpen={nothing} onClose={nothing} />],
      ['All tasks', <TaskOverviewView tasks={[]} providers={[]} bridge={() => window.bridge} unread={null} onReadAgain={async () => {}} activeTaskId={null} onOpenTask={nothing} onCloseTask={nothing} onNewTask={nothing} onDismiss={nothing} />],
      ['a new medal', <MedalHome />], ['the work list', <button type="button" ref={at => at?.focus()}>Add metadata cache</button>],
    ] as const) {
      const over = createFixtureRoot('div');
      flushSync(() => over.root.render(box));
      await settle();
      // A press on an empty part of a box leaves the keyboard with nothing. The work list lies over nothing, so there the page has it then.
      for (const at of [document.activeElement ?? document.body, ...name === 'the work list' ? [] : [document.body]]) {
        press(at);
        await settle();
        if (barNote(view.host) === null) continue;
        heard.push(`${name} on ${at.tagName}`);
        await takeBack(barUndo(view.host));
      }
      over.dispose();
    }
    assert(heard.length === 0, `Nor one pressed in what else is not Home: ${heard.join()}`);
    for (const [name, bar] of [['Home in the bar at the left', 'browser-rail'], ['Back in the window’s own row', 'window-bar']]) {
      const rail = createFixtureRoot('div');
      rail.host.className = bar;
      flushSync(() => rail.root.render(<button type="button">{name}</button>));
      press(element('button', rail.host));
      await settle();
      assert(barNote(view.host) === 'Sending: Keep it for one more release', `${name} keeps the keyboard once pressed, and one means the card: ${barNote(view.host)}`);
      await takeBack(barUndo(view.host));
      rail.dispose();
    }
    press(element('.upfront__tab.is-decide', view.host));
    await settle();
    assert(barNote(view.host) === 'Sending: Keep it for one more release', `One pressed on Home does: ${barNote(view.host)}`);
    await takeBack(barUndo(view.host));
    buttonIn(question(), 'Send answer')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() === 1, 'The answer goes after its hold');
    await until(() => view.words.length === 1, 'The task has it');
    view.notify([]);
    await settle();
    assert(question() !== null && question()?.textContent?.includes('has your answer') === true, `The question says so before it goes: ${question()?.textContent ?? shown()}`);
    await until(() => question() === null, 'Then the next one takes its place');
    assert(stage() === 'arriving', `And takes no press for a moment: ${stage()}`);
    view.dispose();

    // Words begun about a card while its action waited keep it there once that is done, until they are sent or cleared.
    view = upFrontFixture({ question: false, waiting: [QUEUE_MENTION, QUEUE_MERGE, QUEUE_CHANGES] });
    const { sent } = askBridge();
    const settles = async (press: string, waiting: WaitingDto[]) => {
      buttonIn(card(), press)?.click();
      await settle();
      document.querySelector<HTMLButtonElement>('.atn-menu:not([data-leaving]) .slate-menu__item')?.click();
      await settle();
      changeInput(askInput(view.host), 'Should we also');
      askInput(view.host).focus();
      now += HOLD_MS;
      assert(timers.tick() === 1, 'It runs after its hold');
      view.queue(waiting);
      await until(() => card().querySelector('.card-acting .lucide-check') !== null, 'The card says what was done');
    };
    const stays = async (title: string, ms: number) => {
      now += LINGER_MS + 1;
      await new Promise(done => setTimeout(done, ms));
      const box = view.host.querySelector<HTMLTextAreaElement>('.assistant-home textarea');
      assert(shown() === title && box?.value === 'Should we also' && document.activeElement === box, `The card stays with the words and the caret: ${view.host.querySelector('.upfront-pick')?.getAttribute('aria-label')} "${box?.value}"`);
    };
    await until(() => view.host.querySelector('.upfront-pick') !== null && upNext(view.host) !== null, 'Two decisions wait');
    await settles('Dismiss', [QUEUE_MERGE, QUEUE_CHANGES]);
    // Longer than a card takes to say it and go.
    await stays(first, 700);
    // Cleared to put it another way, the box takes the new words, and the wait starts anew when they are cleared too.
    for (const words of ['', 'Should we also', '']) {
      changeInput(askInput(view.host), words);
      await new Promise(done => setTimeout(done, 1_600));
      assert(shown() === first && document.activeElement === askInput(view.host), `The card waits for other words: "${words}" ${shown()}`);
    }
    await new Promise(done => setTimeout(done, 1_400));
    await handedOver(view.host, () => shown() === second, 'With none, the next one takes its place');

    // One put off is back with its words by itself, so it waits for none.
    await settles('Later', [QUEUE_CHANGES]);
    await handedOver(view.host, () => shown() === third, 'Put off, it makes way');
    view.queue([QUEUE_MERGE, QUEUE_CHANGES]);
    await until(() => upNext(view.host) !== null, 'Its time comes');
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await until(() => shown() === second, 'It is back');
    assert(askInput(view.host).value === 'Should we also', `With its words: "${askInput(view.host).value}"`);
    changeInput(askInput(view.host), '');
    view.queue([QUEUE_CHANGES]);
    await handedOver(view.host, () => shown() === third, 'And goes again');

    await settles('Dismiss', [other]);
    changeInput(askInput(view.host), '');
    await settle();
    askInput(view.host).blur();
    const left = performance.now();
    await until(() => shown() === fourth, 'Once the caret leaves the empty box, the next one comes as well');
    assert(performance.now() - left < 1_500, `At once: ${performance.now() - left}`);
    await until(() => stage() === undefined, 'It takes presses');

    await settles('Done', []);
    // Longer than Decide takes to close after the last one.
    await stays(fourth, 2_600);
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.card-thread')?.textContent?.includes('Answer to: Should we also') === true, 'Asked, the answer comes in the card');
    assert(sent.length === 1 && shown() === fourth, `Which stays while it is read: ${sent.length} ${shown()}`);
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await until(() => view.host.querySelector('.upfront-pick:not(.home-caught)') === null, 'Left, it goes');
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/**
 * A mark on a pick counts only once it is saved. One that is not brings its pick back to the front with the reason and Try again, and the count
 * goes back. Not interested on a card of Decide does the same.
 */
async function bringsBackAPickThatWasNotSaved(): Promise<void> {
  const clock = Date.now;
  let now = clock(), refuse = true;
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, waiting: [QUEUE_MENTION], refuses: () => refuse });
  const tab = (name: string) => element<HTMLButtonElement>(`.upfront__tab.is-${name}`, view.host, `The window has the ${name} tab`);
  const pick = () => element<HTMLElement>('.home-today', view.host, 'Today shows its pick');
  const title = () => pick().querySelector('.home-today__title')?.textContent;
  const count = () => `${tab('today').textContent} ${pick().querySelector('.home-today__count')?.textContent}`;
  const run = () => { now += HOLD_MS; return timers.tick(); };
  try {
    await until(() => view.host.querySelector('.upfront-pick') !== null, 'Decide has a card');
    element<HTMLButtonElement>('.upfront-pick [aria-label="More"]', view.host).click();
    await settle();
    [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')].find(each => each.querySelector('.slate-menu__label')?.textContent === 'Not interested')?.click();
    await settle();
    assert(run() === 1, 'Not interested runs after its hold');
    await until(() => view.host.querySelector('.upfront-pick .home-fail p')?.textContent === 'Couldn’t finish “Not interested”: the helper did not answer', 'The card stays and says why');

    tab('today').click();
    await settle();
    const [first, before] = [title(), count()];
    buttonIn(pick(), 'Tomorrow')?.click();
    await settle();
    assert(run() === 1, 'Tomorrow runs after its hold');
    await until(() => pick().querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Setting aside”: the helper did not answer', 'It comes back with the reason');
    assert(title() === first && count() === before && acting(pick()) === null && !buttonsOff(pick()) && view.host.querySelector('.upfront-held') === null,
      `It leads, the count has gone back, and no row says that it is set aside: ${title()} ${count()}`);

    refuse = false;
    buttonIn(element('.home-fail', pick()), 'Try again')?.click();
    await settle();
    assert(acting(pick()) === 'Setting aside5sUndo' && pick().querySelector('.home-fail') === null, `Try again waits with Undo once more: ${acting(pick())}`);
    assert(run() === 1, 'And runs');
    await until(() => view.marks.length === 1 && title() !== first, 'Saved, it makes way for the next');
    assert(JSON.stringify(view.marks) === `[["${AGENDA.items.find(each => each.title === first)?.ref}","TOMORROW"]]` && count() !== before && view.host.querySelector('.upfront-held')?.textContent?.startsWith('Tomorrow') === true,
      `And only then says so: ${count()}`);
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/** Home left for another page, such as by Back from a pull request a card opened, comes back on the card it showed. */
async function comesBackOnTheCardItShowed(): Promise<void> {
  const first = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5301', title: 'Waits first', target: target('PULL', { repo: 'owner/repository', number: 5301 }) } };
  const second = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5302', title: 'Was on screen', target: target('PULL', { repo: 'owner/repository', number: 5302 }) } };
  const view = upFrontFixture({ question: false, waiting: [first, second] });
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label');
  try {
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    assert(shown() === 'Was on screen', `The second card shows: ${shown()}`);
    view.leave();
    await settle();
    view.redraw();
    await settle();
    assert(shown() === 'Was on screen', `Home comes back on it, not on the queue's first card: ${shown()}`);
  }
  finally { view.dispose(); }
}

/** A card that leaves under the user's words takes them along: the caret leaves too, so nothing typed next lands on the next card. */
async function neverMovesWordsToAnotherCard(): Promise<void> {
  const first = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5201', title: 'Leaves first', target: target('PULL', { repo: 'owner/repository', number: 5201 }) } };
  const second = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5202', title: 'Comes next', target: target('PULL', { repo: 'owner/repository', number: 5202 }) } };
  const view = upFrontFixture({ question: false, waiting: [first, second] });
  const { sent } = askBridge();
  try {
    await settle();
    await settle();
    askInput(view.host).focus();
    const before = askInput(view.host);
    view.queue([second]);
    await until(() => askAbout(view.host) === 'Ask about #5202', 'The next card comes');
    await settle();
    assert(askInput(view.host) !== before && document.activeElement === askInput(view.host), 'With nothing typed the caret goes on to its own box');
    view.queue([first, second]);
    await settle();
    changeInput(askInput(view.host), 'About the merge');
    view.queue([first]);
    await until(() => askAbout(view.host) === 'Ask about #5201', 'The other one comes back');
    await settle();
    assert(askInput(view.host).value === '' && document.activeElement !== askInput(view.host) && sent.length === 0,
      `The next card has an empty box without the caret: "${askInput(view.host).value}"`);
    view.queue([second]);
    await until(() => askAbout(view.host) === 'Ask about #5202', 'And goes again');
    assert(askInput(view.host).value === 'About the merge', `The words wait for their own card: "${askInput(view.host).value}"`);
    changeInput(askInput(view.host), '');

  }
  finally { view.dispose(); }

  // On a card that stays, the reply being written keeps the caret while others write in the same thread. Once the card asks about another thread, it leaves too.
  const asks = { ...QUEUE_MENTION, item: { ...QUEUE_MENTION.item, ref: 'pr:owner/repository#5203', title: 'Two ask', target: target('PULL', { repo: 'owner/repository', number: 5203 }) } };
  const drafted = (thread: number, minute: number, text: string): EventReadDto => ({ ...MENTION_READ, subject: asks.item.ref, newest: `2026-10-15T08:${minute}:00Z`, actions: [{ kind: 'REPLY', text, thread }] });
  const reads = { [asks.item.ref]: drafted(11, 10, 'Yes, for sam.') };
  const card = upFrontFixture({ question: false, waiting: [asks], reads });
  const box = () => element<HTMLTextAreaElement>('.comment-box textarea', card.host);
  const reread = async (read: EventReadDto) => { reads[asks.item.ref] = read; card.queue([asks]); await settle(); await settle(); };
  try {
    await until(() => card.host.querySelector('.comment-box') !== null, 'The reply waits, drafted');
    const sams = box();
    sams.focus();
    changeInput(sams, 'Yes, for sam, and I tes');
    await reread(drafted(11, 20, 'Yes, for sam.'));
    assert(box() === sams && document.activeElement === sams && sams.value === 'Yes, for sam, and I tes', `The caret stays in the reply: ${document.activeElement?.tagName}, ${box().value}`);
    await reread(drafted(22, 20, 'No, for kim.'));
    assert(box().value === 'No, for kim.' && document.activeElement !== box(), `It is not in a reply to someone else: ${document.activeElement?.tagName}, ${box().value}`);
    await reread(drafted(11, 20, 'Yes, for sam.'));
    assert(box().value === 'Yes, for sam, and I tes', `The words wait for their own thread: ${box().value}`);
  }
  finally { card.dispose(); }
}

/** Someone else's pull request offers only its reviewer. A name typed anyway is sent as it is, for the backend to refuse, never on to another agent. */
async function offersOnlyACardsOwnAgents(): Promise<void> {
  const theirs = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5301', title: 'Someone else’s', target: target('PULL', { repo: 'owner/repository', number: 5301 }) } };
  const mine = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5302', title: 'Your own', target: target('PULL', { repo: 'owner/repository', number: 5302 }) } };
  const view = upFrontFixture({ question: false, waiting: [theirs, mine] });
  const { sent } = askBridge(async text => text.startsWith('@dev') ? '@dev works on your own pull requests; on someone else’s, use @reviewer' : null);
  const names = () => askNames(view.host);
  try {
    await settle();
    await settle();
    assert(document.activeElement === askInput(view.host), 'Home puts the caret in the composer');
    assert(names() === 'Assistant,Reviewer', `Someone else's pull request offers only its reviewer: ${names()}`);
    changeInput(askInput(view.host), '@dev fix it');
    await settle();
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.assistant-home [role="alert"]') !== null, 'The composer says the words were refused');
    assert(askInput(view.host).value === '@dev fix it' && sent.length === 1 && sent[0][1] === '@dev fix it' && view.host.querySelector('.assistant-home [role="alert"]')?.textContent?.includes('on your own pull requests') === true,
      `They were sent as typed, and the composer says why not: ${JSON.stringify(sent)} ${view.host.querySelector('.assistant-home [role="alert"]')?.textContent}`);
    changeInput(askInput(view.host), '');
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    assert(names() === 'Assistant,Dev agent,Reviewer', `The user's own offers both agents: ${names()}`);
    changeInput(askInput(view.host), '@reviewer why?');
    await settle();
    assert(askWho(view.host) === 'Reviewer', `A name typed first is who answers: ${askWho(view.host)}`);
    pickAgent(view.host, 'Dev agent');
    await settle();
    assert(askWho(view.host) === 'Dev agent' && askInput(view.host).value === 'why?', `Picking another takes the typed name out: ${askWho(view.host)} "${askInput(view.host).value}"`);
    changeInput(askInput(view.host), '');
  }
  finally { view.dispose(); }
  const row = { type: 'pr', repo: 'owner/repository', number: 5303, pr: { latestActivity: null, failingChecks: ['catalog-tests'], commitsSinceReview: [] } } as unknown as AttentionItem;
  const off = upFrontFixture({ enabled: false, question: false, attention: [row], waiting: [{ ...mine, checks: 'failing', fixable: true,
    item: { ...mine.item, ref: 'pr:owner/repository#5303', action: 'rerun', target: target('PULL', { repo: 'owner/repository', number: 5303 }) } }] });
  try {
    await settle();
    await settle();
    assert(off.host.textContent?.includes('catalog-tests') === true && off.host.querySelector('.assistant-home, .ask-line') === null,
      'With the Assistant off a card offers nothing to ask, since no agent would get it');
  }
  finally { off.dispose(); }
}

/** A failed check or a comment can be asked about: its line shows over the words and goes with them, after the agent's name. */
async function asksAboutOneLine(): Promise<void> {
  const checks: WaitingDto = { ...QUEUE_MERGE, checks: 'failing', fixable: true, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5401', action: 'rerun', title: 'Fails a check',
    target: target('PULL', { repo: 'owner/repository', number: 5401 }) } };
  const row = { type: 'pr', repo: 'owner/repository', number: 5401, pr: { latestActivity: null, failingChecks: ['catalog-tests'], commitsSinceReview: [] } } as unknown as AttentionItem;
  const view = upFrontFixture({ question: false, waiting: [checks], attention: [row] });
  const { sent } = askBridge();
  const line = () => view.host.querySelector('.home-ask__line > span')?.textContent ?? null;
  try {
    await settle();
    await settle();
    const ask = () => element<HTMLButtonElement>('[aria-label="Ask about catalog-tests"]', view.host, 'The failed check can be asked about');
    (document.activeElement as HTMLElement | null)?.blur();
    ask().click();
    await settle();
    assert(line() === 'Failed check: catalog-tests' && document.activeElement === askInput(view.host), `The composer takes the line and the caret: ${line()}`);
    const blank = { version: 0, lesson: null, failure: null, running: null };
    let learned = false;
    window.bridge.getWorkspace = async id => ({ id, monitoredOwner: 'owner', monitoredRepo: 'repository',
      hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com' } } as WorkspaceDto);
    window.bridge.fetchPullRequestDetailByRef = async (repo, number) => prDetail({ repo, number, headSha: 'a'.repeat(40) });
    window.bridge.getGuide = async () => blank;
    window.bridge.startGuide = async (subject, request) => {
      learned = subject.workspaceId === 'ws1' && 'number' in subject && subject.number === 5401
        && request.action === 'open' && request.context?.includes('Failed check: catalog-tests') === true;
      return { ...blank, running: request.requestId };
    };
    changeInput(askInput(view.host), 'Teach me how to read this check');
    enter(askInput(view.host));
    await until(() => learned, 'A lesson launched from Home keeps the card’s PR and selected check');
    element<HTMLButtonElement>('dialog [aria-label="Back to conversation"]').click(); await settle();
    assert(!sent.length && line() === 'Failed check: catalog-tests', 'Return to the same check without sending a message');
    changeInput(askInput(view.host), ''); await settle();
    element<HTMLButtonElement>('[aria-label="Ask about the whole card"]', view.host, 'The line can be taken out').click();
    await settle();
    const taken: string | null = line();
    assert(taken === null, `Taken out, the question is about the whole card: ${taken}`);
    ask().click();
    changeInput(askInput(view.host), '@reviewer Is it flaky?');
    await settle();
    enter(askInput(view.host));
    await until(() => sent.length === 1 && view.host.querySelector('.card-thread__answer') !== null, 'The question is answered');
    assert(sent[0][1] === '@reviewer > Failed check: catalog-tests\n\nIs it flaky?' && line() === null, `The name leads, then the line, then the words: ${JSON.stringify(sent[0][1])}`);
    assert(sent[0][10] === 'Is it flaky?', `Only the words count as the user's, not the line they are about: ${JSON.stringify(sent[0][10])}`);
    const asked = element('.card-thread__asked', view.host, 'The conversation has the question');
    assert(asked.querySelector('.card-thread__quoted')?.textContent === 'Failed check: catalog-tests'
      && asked.querySelector('.card-thread__bubble')?.textContent === 'You, to the Reviewer: Is it flaky?', `It shows the line over the question: ${asked.textContent}`);
    press(askInput(view.host), 'Escape');
    await settle();
    await until(() => talkRow(view.host)?.textContent?.startsWith('2 messages') === true, 'Back on the card, one line holds the talk');
    assert(view.host.querySelector('.upfront-pick.is-asking') === null && view.host.querySelector('.home-ci__check') !== null,
      `Esc goes back to the card: ${talkRow(view.host)?.textContent}`);
    await enterTalk(view.host);
    assert(view.host.querySelector('.upfront-pick.is-asking') !== null, 'The line goes back into the conversation');
    buttonIn(view.host, 'Back to the card')?.click();
    await settle();
    assert(view.host.querySelector('.upfront-pick.is-asking') === null && talkRow(view.host) !== undefined, 'So does its button');
  }
  finally { view.dispose(); }
}

/** What a card's buttons send or allow stays in view while its conversation shows; the actions keep their places. */
async function keepsWhatTheButtonsSendInView(): Promise<void> {
  const mention = { ...QUEUE_MENTION, item: { ...QUEUE_MENTION.item, ref: 'pr:owner/repository#5501', title: 'Keeps its reply', target: target('PULL', { repo: 'owner/repository', number: 5501 }) } };
  const view = upFrontFixture({ id: 'question:keeps-answer', waiting: [mention], reads: { [mention.item.ref]: { ...MENTION_READ, subject: mention.item.ref } } });
  askBridge();
  const visible = (node: Element | null): boolean => {
    if (!(node instanceof HTMLElement) || node.offsetHeight === 0) return false;
    const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
    const box = node.getBoundingClientRect();
    const main = node.closest('.assistant-card__main, .upfront-pick__main')?.getBoundingClientRect() ?? frame;
    return box.top >= frame.top && box.top < main.bottom && box.bottom > main.top;
  };
  const ask = async (text: string) => {
    changeInput(askInput(view.host), text);
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.card-thread__answer') !== null, 'The question is answered');
    await settle();
  };
  try {
    await settle();
    await settle();
    const foot = () => element<HTMLElement>('.assistant-actions', view.host, 'The card has its actions').getBoundingClientRect();
    await ask('Is it right?');
    const reply = element<HTMLTextAreaElement>('.upfront-pick .decision-answer .comment-box textarea', view.host, 'The card holds the drafted reply');
    assert(visible(reply) && buttonIn(view.host, 'Send reply') !== undefined,
      `The reply that Send reply posts stays in the card with the conversation: ${reply.getBoundingClientRect().top}`);
    const thread = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    // The conversation sits in the answer, right over the words Send reply posts and the buttons.
    assert(thread.clientHeight >= 60 && thread.getBoundingClientRect().bottom <= reply.getBoundingClientRect().top + 1 && reply.getBoundingClientRect().bottom <= foot().top + 1,
      `The conversation has room over the reply and its buttons: ${thread.clientHeight}`);
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    const answers = () => [...view.host.querySelectorAll<HTMLElement>('.slate-choice')];
    answers()[1].click();
    await settle();
    await ask('What does removing it break?');
    assert(visible(answers()[1]) && !visible(answers()[0]) && buttonIn(view.host, 'Send answer') !== undefined, 'The picked answer, the one its button sends, stays in view');
    press(askInput(view.host), 'Escape');
    await settle();
    assert(visible(answers()[0]) && visible(answers()[1]), 'Back on the card every answer shows');

    // Beside the open panel, with words as long as real ones: they wrap or are cut short, and nothing runs past the card or the composer.
    view.host.style.maxWidth = '440px';
    const long = 'io.example.planner.iterative.rule.TestPushLimitThroughUnionWithAnEmptyBranchAndNoStatistics.java';
    await ask(`Why does ${long} fail?\n\n${Array(12).fill('It passed on the commit before this one.').join(' ')}`);
    changeInput(askInput(view.host), `@dev ${long}`);
    element<HTMLButtonElement>('.card-thread', view.host, 'The conversation shows').scrollTop = 0;
    keepDraft('question:keeps-answer', { line: `Failed check: ${long}` });
    await settle();
    for (const part of ['.upfront__body', '.card-thread', '.assistant-home__box', '.assistant-home .agt-compose__send', '.home-ask__line']) {
      const box = element<HTMLElement>(part, view.host, `The narrow window has ${part}`);
      const edge = box.getBoundingClientRect().right;
      const past = [...box.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge + 1
        && !hasClippedParent(node, box)).slice(0, 3).map(node => `${node.tagName}.${node.className} +${Math.round(node.getBoundingClientRect().right - edge)}`);
      assert(box.scrollWidth <= box.clientWidth + 1 && past.length === 0, `Nothing runs past ${part}: ${box.scrollWidth}/${box.clientWidth} ${past.join(' | ')}`);
    }
    const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
    const talk = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    assert(talk.scrollHeight <= talk.clientHeight + 1 && foot().bottom <= frame.bottom && visible(answers()[1]),
      `The card grows to hold the whole conversation, and the picked answer stays: ${frame.height} ${talk.scrollHeight}/${talk.clientHeight} ${Math.round(foot().bottom)}/${Math.round(frame.bottom)}`);
    // The other tabs' cards hold a whole conversation as well, and end where it does.
    for (const tab of ['today', 'updates', 'week']) {
      element<HTMLButtonElement>(`.upfront__tab.is-${tab}`, view.host, `The window has ${tab}`).click();
      await settle();
      await ask(`What is in ${tab}?\n\n${Array(40).fill('It passed on the commit before this one.').join(' ')}`);
      const said = element<HTMLElement>(`.home-${tab}__talk`, view.host, `${tab} shows its conversation`);
      const log = element<HTMLElement>('.card-thread', said, `${tab} has its thread`);
      assert(log.clientHeight > 120 && log.scrollHeight <= log.clientHeight + 1 && said.scrollHeight <= said.clientHeight + 1,
        `${tab} holds its whole conversation: ${log.scrollHeight}/${log.clientHeight} ${said.scrollHeight}/${said.clientHeight}`);
    }
    keepDraft('question:keeps-answer', { text: '', line: '' });
  }
  finally { view.dispose(); }
}

/** A question's report stays whole over the conversation: the card grows for it rather than scrolling its middle. */
async function keepsAnOpenReportWholeWhileAsking(): Promise<void> {
  const report = Array(6).fill('Two callers in other repositories still set max_retries, and removing it fails their startup.').join(' ');
  const view = upFrontFixture({ id: 'question:open-report',
    results: { 'question:open-report': digestOf('question:open-report', { options: ['Keep it for one more release', 'Remove it'], report }) } });
  askBridge();
  try {
    await settle();
    await settle();
    view.host.querySelectorAll<HTMLElement>('.slate-choice')[1].click();
    await settle();
    const before = element<HTMLElement>('.slate-qctx-part[data-part="last"]', view.host, 'The question ends in its report').getBoundingClientRect().top;
    // Words as long as real ones, so the card runs past the window and Home has to scroll to the answer.
    changeInput(askInput(view.host), `What does removing it break? ${Array(10).fill('It passed on the commit before this one.').join(' ')}`);
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.card-thread__answer') !== null, 'The question is answered');
    await settle();
    const middle = element<HTMLElement>('.assistant-card__main', view.host, 'The card has its middle');
    const bottom = middle.getBoundingClientRect().bottom;
    const opened = element<HTMLElement>('.slate-qctx-part[data-part="last"]', view.host, 'The report shows').getBoundingClientRect();
    const picked = element<HTMLElement>('.slate-choice[data-checked]', view.host, 'The picked answer shows').getBoundingClientRect();
    // The answer's arrival tint reaches past it, into the card's padding, which is not a scroll of the middle's own.
    assert(middle.scrollHeight <= middle.clientHeight + 13 && getComputedStyle(middle).overflowY === 'visible' && opened.bottom <= bottom + 1 && picked.bottom <= bottom + 1,
      `The report and the picked answer show whole: ${middle.scrollHeight}/${middle.clientHeight} ${Math.round(opened.bottom)} ${Math.round(picked.bottom)}/${Math.round(bottom)}`);
    const talk = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    const answer = element<HTMLElement>('.card-thread__answer', talk, 'The answer shows').getBoundingClientRect();
    const buttons = element<HTMLElement>('.assistant-actions', view.host, 'The card has its buttons').getBoundingClientRect();
    assert(talk.scrollHeight <= talk.clientHeight + 1 && opened.top < before && answer.top >= 0 && answer.bottom <= buttons.top + 1,
      `The whole conversation shows, and Home scrolled its answer into view above the buttons: ${talk.scrollHeight}/${talk.clientHeight} ${Math.round(before)}→${Math.round(opened.top)} ${Math.round(answer.top)}-${Math.round(answer.bottom)}/${Math.round(buttons.top)}`);
  }
  finally { view.dispose(); }
}

/** A question over a finished turn says why it asks with the agent's answer, which holds its draft, rather than only its short report. */
async function showsWhatAQuestionIsAbout(): Promise<void> {
  const view = upFrontFixture({ id: 'question:about', results: { 'question:about': digestOf('question:about', { options: ['Shorten the draft', 'Post it as it is'],
    report: 'Investigation only; nothing was committed, so there is nothing to publish.', asked: 'Why does this UPDATE fail through the connector? Draft my reply.',
    answer: 'The UPDATE fails because the filtered column is varchar, which the connector cannot push down.\n\nDraft reply: Thanks for the report, the column type is why.' }) } });
  try {
    await settle();
    await settle();
    // Its last message is the agent's own answer, draft and all; what it was asked is the request at the head of its activity.
    const brief = element<HTMLElement>('.slate-qctx-part[data-part="last"]', view.host, 'The question ends in the agent’s last message').textContent ?? '';
    assert(brief.includes('The UPDATE fails because the filtered column is varchar') && brief.includes('Draft reply: Thanks for the report')
      && !(view.host.textContent ?? '').includes('nothing to publish'), `The question carries the agent's answer, not the short report: ${brief}`);
  }
  finally { view.dispose(); }
}

/** A review thread with code, paths and words as long as real ones: sam's question about removed and added lines, and the user's own answer. */
const THREAD_PATH = 'core/storage-engine/src/main/java/com/example/storage/footer/cache/ConcurrentPartitionedFooterCacheLoader.java';
const commentedThread = (id: number, asked: string, at: string, more: Partial<PullTimelinePayloadDto> = {}): StoredThread => {
  const said = (remoteId: number, actor: string, timestamp: string, body: string) =>
    ({ remoteId, actor, actorAvatarUrl: null, actorBot: false, timestamp, body, htmlUrl: null, reviewId: null, inReplyToId: null, reactions: [] });
  return { actor: 'sam', eventType: 'review_thread', timestamp: at, body: null, remoteId: id, payload: { ...EMPTY_TIMELINE_PAYLOAD, path: THREAD_PATH, side: 'RIGHT',
    startSide: 'LEFT', originalStartLine: 86, originalLine: 90,
    diffHunk: ['@@ -84,4 +84,9 @@ class FooterCache', ' Footer get(Path file)', ' {', '-    return load(file);',
      '+    Footer footer = footersByFileAndModificationTime.getOrDefault(new FileAndModificationTime(file, lastModifiedTimeOf(file)), MISSING_FOOTER);',
      '+    if (footer == null) {', '+        footer = load(file);', '+        cache.put(file, footer);', '+    }'].join('\n'),
    comments: [said(id, 'sam', '2026-10-14T08:00:00Z', 'Does this hold when the cache is empty?'), said(id + 1, 'you', '2026-10-14T09:00:00Z', 'yes, the first reader fills it'),
      said(id + 2, 'sam', at, asked)], ...more } };
};

/**
 * A comment on code shows its diff, from what is stored. A reply in a thread quotes that thread over its own code, even when the newest
 * words on the pull request are in another one. Changes asked for show one line each, with their file and line.
 */
/** A reply to one thread of a pull request, then changes asked for on another; a card keeps its edited reply, so each use takes its own numbers. */
function commentedCards(first = 5701, second = first + 1) {
  const pull = (number: number) => target('PULL', { repo: 'owner/repository', number });
  const reply: WaitingDto = { ...QUEUE_MENTION, item: { ...QUEUE_MENTION.item, ref: `pr:owner/repository#${first}`, title: 'Answers one thread', target: pull(first) } };
  const changes: WaitingDto = { ...QUEUE_CHANGES, item: { ...QUEUE_CHANGES.item, ref: `pr:owner/repository#${second}`, title: 'Changes one place', target: pull(second) } };
  const at = '2026-10-15T08:00:00Z';
  const row = (number: number, excerpt: string, path: string) => ({ type: 'pr', repo: 'owner/repository', number, pr: { author: 'you', updatedAt: at, failingChecks: [],
    latestActivity: { event: 'review_thread', actor: 'sam', timestamp: at, excerpt, path, line: 12 } } }) as unknown as AttentionItem;
  const asked = 'And what happens if that first read fails? '.repeat(30).trim();
  const threads: Record<number, StoredThread[]> = {
    [first]: [commentedThread(40, asked, '2026-10-15T07:00:00Z'), commentedThread(60, 'Newer words in another thread', at, { path: 'Other.java' })],
    [second]: [commentedThread(80, 'Please round both to a whole second.', at, { startSide: null })],
  };
  const reads: unknown[][] = [];
  const view = upFrontFixture({ question: false, waiting: [reply, changes],
    reads: { [reply.item.ref]: { ...MENTION_READ, subject: reply.item.ref, actions: [{ kind: 'REPLY', text: 'Everyone waiting gets the error.', thread: 40 }] } },
    attention: [row(first, 'Newer words in another thread', 'Other.java'), row(second, 'Please round both to a whole second.', THREAD_PATH)] });
  const base = window.bridge;
  window.bridge = { ...base, findStoredActivity: async (...args: unknown[]) => { reads.push(args); return threads[args[1] as number]; },
    findStoredPullRequest: async (_repo: string, number: number) => pr({ id: number, repo: 'owner/repository', number }),
    fetchPullRequestDetailByRef: async () => { throw new Error('A card never opens its pull request'); } } as unknown as Bridge;
  view.queue([reply, changes]);
  return { view, at, asked, changes, threads, reads, dispose: () => { view.dispose(); window.bridge = base; } };
}

async function showsACommentsCode(): Promise<void> {
  const { view, at, asked, changes, threads, reads, dispose } = commentedCards();
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'A card shows');
  const request = () => element<HTMLElement>('.slate-tl-current .request-body', card(), 'The card ends in its request');
  const threadCards = () => [...request().querySelectorAll<HTMLElement>('.lrc')];
  const titles = () => threadCards().map(each => `${each.querySelector('.lrc__title')?.getAttribute('title')}: ${[...each.querySelectorAll('.lrc-message__body')].at(-1)?.textContent}`);
  try {
    await until(() => view.host.querySelector('.request-body .lrc .pull-diff-code') !== null, 'The reply shows its thread on its code');
    await settle();
    // The pull request page's own card: the file, its code, and everything said there. Its words are the newest, so the card's answer is under them.
    assert(threadCards().length === 1 && request().textContent?.includes('Does this hold when the cache is empty?') === true && request().textContent?.includes(asked) === true
      && !request().textContent?.includes('Newer words in another thread'), `The request holds only the thread it answers: ${request().textContent?.slice(0, 300)}`);
    assert(threadCards()[0].querySelector('.lrc__title')?.getAttribute('title') === THREAD_PATH && threadCards()[0].querySelectorAll('.pull-diff-code tr').length > 1,
      `Over its file and code: ${threadCards()[0].querySelector('.lrc__title')?.textContent}`);
    // The other thread stays on the rail, and the one in the request leaves a line at its place only where something else is in between.
    assert(card().querySelector('.decision-activity')?.textContent?.includes('Newer words in another thread') === true, 'The other thread is in the activity');
    // The card's own answer is for this thread, so it has no Reply of its own.
    assert(buttonIn(threadCards()[0], 'Reply') === undefined && buttonIn(threadCards()[0], 'Resolve') !== undefined && buttonIn(card(), 'Send reply') !== undefined, 'One place to answer it');
    const long = () => [...request().querySelectorAll<HTMLElement>('.slate-tl-quote-text')].at(-1);
    const whole = request().querySelector<HTMLButtonElement>('.slate-tl-pill[title="Show the whole comment"]');
    assert(/^\d+ more lines?$/.test(whole?.textContent ?? '') && (long()?.clientHeight ?? 0) < (long()?.scrollHeight ?? 0), 'A long comment is cut until asked for');
    whole?.click();
    await settle();
    assert((long()?.clientHeight ?? 0) >= (long()?.scrollHeight ?? 1) - 1, 'Then it shows whole');

    const check = (what: string) => {
      const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
      const edge = frame.getBoundingClientRect().right;
      const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge + 1
        && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
      assert(past.length === 0 && frame.scrollWidth <= frame.clientWidth + 1,
        `${what}: long paths and code wrap or are cut short inside the frame: ${past.join(' | ')}`);
    };
    check('Wide');
    view.host.style.maxWidth = '440px';
    await settle();
    check('Narrow');
    view.host.style.maxWidth = '760px';
    await settle();
    const writing = element<HTMLTextAreaElement>('.decision-answer .comment-box textarea', card(), 'The reply can be edited');
    const heights: number[] = [];
    for (const text of ['Everyone waiting gets the error.', 'Everyone waiting gets the same error, nothing is kept, and the next read tries again. '.repeat(9)]) {
      changeInput(writing, text);
      await settle();
      const box = element<HTMLElement>('.decision-answer .comment-box', card(), 'The reply has its box').getBoundingClientRect();
      const thread = threadCards()[0].getBoundingClientRect();
      const foot = element<HTMLElement>('.decision-answer .assistant-actions', card(), 'The card has its actions').getBoundingClientRect();
      heights.push(Math.round(box.height));
      assert(box.top >= thread.bottom && box.bottom <= foot.top, `The reply's box sits between the thread and its actions: `
        + `${Math.round(thread.bottom)} ${Math.round(box.top)}–${Math.round(box.bottom)} ${Math.round(foot.top)}`);
    }
    assert(heights[1] > heights[0], `The box grows with the words: ${heights.join(' → ')}`);

    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    const more = () => [...card().querySelectorAll<HTMLButtonElement>('.request-body > .slate-tl-pill')].find(each => /more threads?$/.test(each.textContent ?? ''));
    await until(() => card().getAttribute('aria-label') === 'Changes one place' && threadCards().length === 1, 'The changes asked for show on their code');
    assert(titles()[0] === `${THREAD_PATH}: Please round both to a whole second.` && more() === undefined && buttonIn(threadCards()[0], 'Reply') !== undefined,
      `Each in its own thread, with what is asked there now and its Reply: ${JSON.stringify(titles())}`);
    // A submitted review asks in several threads at once: each is a change of its own.
    threads[5702] = [...threads[5702], commentedThread(90, 'Another comment of the same review', at)];
    view.queue([{ ...changes, item: { ...changes.item, target: { ...changes.item.target, workspaceId: 'again' } } }]);
    await handedOver(view.host, () => more()?.textContent === '1 more thread', 'The second change waits behind a pill');
    more()?.click();
    await until(() => threadCards().length === 2, 'Both changes show');
    assert(reads.every(args => args[0] === 'owner/repository') && reads.length >= 2, `The threads come from what is stored: ${JSON.stringify(reads)}`);
  }
  finally { dispose(); }
}

/**
 * GitHub's events show as on the pull request's page, with Shifting's between them. A reply that came after other things moves its thread to
 * that reply; its review keeps a line there, which leads to it past the fold. Reply opens the desk in the thread, which then never folds away.
 */
async function movesAThreadToItsLatestReply(): Promise<void> {
  const number = 5721;
  const pull = target('PULL', { repo: 'owner/repository', number, workspaceId: 'ws1' });
  const asks: WaitingDto = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: `pr:ws1:owner/repository#${number}`, title: 'Reads a tag', target: pull } };
  const day = (count: number) => new Date(Date.now() - count * 86_400_000).toISOString();
  const event = (remoteId: number, eventType: string, days: number, payload: Partial<PullTimelinePayloadDto> = {}, body: string | null = null, actor = 'sam'): StoredThread =>
    ({ actor, eventType, timestamp: day(days), body, remoteId, payload: { ...EMPTY_TIMELINE_PAYLOAD, ...payload } });
  const late = commentedThread(300, 'It reads the tag’s own file now.', day(2));
  late.payload.comments = late.payload.comments.map((each, index) => ({ ...each, timestamp: day([30, 29, 2][index]), reviewId: index === 0 ? 290 : null, actor: index === 2 ? 'alex' : 'sam' }));
  late.timestamp = day(30);
  const others = Array.from({ length: 12 }, (_, index) => event(400 + index, 'commented', 20 - index, {}, `Comment ${index} about the tag.`, 'riley'));
  const activity = [event(290, 'reviewed', 30, { state: 'CHANGES_REQUESTED' }), late, event(310, 'head_ref_force_pushed', 25, {}, null, 'alex'), ...others];
  const base = window.bridge;
  const view = upFrontFixture({ question: false, waiting: [asks] });
  view.host.className = 'home-main is-window';
  // A window's height, so a long history folds.
  Object.assign(view.host.style, { height: '800px', overflowY: 'auto' });
  const layered = window.bridge;
  window.bridge = { ...layered, findStoredPullRequest: async () => pr({ id: number, repo: 'owner/repository', number, author: 'alex', createdAt: day(31) }),
    findStoredActivity: async () => activity, decisionTimeline: async () => [], saveDecisionEvents: async () => {} } as unknown as Bridge;
  view.queue([asks]);
  const rail = () => element<HTMLElement>('.decision-timeline', view.host, 'The card has its activity');
  const items = () => [...rail().querySelectorAll<HTMLElement>(':scope > li')];
  const thread = () => rail().querySelector<HTMLElement>('[data-activity-thread="300"]');
  try {
    await until(() => thread() !== null && rail().querySelector('.slate-tl-more') !== null, 'The latest reply shows, past a fold');
    const pill = () => element<HTMLButtonElement>('.slate-tl-more button', rail(), 'The fold has its pill');
    pill().click();
    await settle();
    const line = element<HTMLButtonElement>('.moved-thread', rail(), 'The review keeps a line for its thread');
    assert(line.closest('li')?.textContent?.includes('sam requested changes') === true && line.textContent?.endsWith('alex replied 2d ago') === true,
      `It says where, and who replied: ${line.closest('li')?.textContent}`);
    line.click();
    await until(() => document.activeElement === thread(), 'The line leads to the thread');
    pill().click();
    await settle();
    buttonIn(thread(), 'Reply')?.click();
    await until(() => thread()?.querySelector('.thread-desk .comment-box') != null, 'Reply opens a comment box in the thread');
    assert(buttonIn(thread(), 'Resolve') === undefined && thread()?.querySelectorAll('textarea').length === 1, 'In place of the thread’s buttons, and one box only');
    // Enough to push the thread into the fold.
    activity.push(...Array.from({ length: 6 }, (_, index) => event(500 + index, 'commented', 0.5 - index / 100, {}, `Later comment ${index}.`, 'riley')));
    window.dispatchEvent(new CustomEvent('shifting:decision-history', { detail: new Set([asks.item.ref]) }));
    await until(() => rail().textContent?.includes('Later comment 5.') === true, 'What happens meanwhile arrives');
    await settle();
    assert(thread()?.querySelector('.thread-desk .comment-box') != null, 'A reply being written stays on screen');
    buttonIn(thread(), 'Close')?.click();
    await until(() => view.host.querySelector('.thread-desk') === null, 'The desk closes');
    const folded = pill().textContent ?? '';
    assert(/^\d+ earlier events$/.test(folded) && thread() === null && pill().getAttribute('aria-expanded') === 'false', `A pill counts the events left out: ${folded}`);
    pill().focus();
    pill().click();
    await settle();
    assert(pill().textContent === `Hide ${folded.replace('earlier ', '')}` && document.activeElement === pill() && thread() !== null, `Open, it offers to fold them again: ${pill().textContent}`);
    pill().click();
    await settle();
    assert(pill().textContent === folded && document.activeElement === pill() && thread() === null, `It does, and keeps the focus: ${pill().textContent}`);
    pill().click();
    await settle();
    assert(buttonIn(thread(), 'Reply') !== undefined && buttonIn(thread(), 'Ask privately') !== undefined && buttonIn(thread(), 'Resolve') !== undefined, 'The thread has its buttons again');
    const events = items().filter(item => !item.matches('.slate-tl-more'));
    const said = events.map(item => item.textContent ?? '');
    const reply = said.findIndex(text => text.includes('alex replied to sam'));
    assert(said[0].includes('alex opened the pull request') && said[1].includes('sam requested changes') && said[2].includes('alex force-pushed the branch') && reply === 3 + others.length,
      `The page's events are in order, with the reply at its own time: ${JSON.stringify(said.map(text => text.slice(0, 50)))}`);
    assert(rail().querySelectorAll('.lrc.pr-inline-thread').length === 1 && events[reply].contains(thread()), 'The thread itself is drawn once, at the reply');

  }
  finally { view.dispose(); window.bridge = base; }
}

/** A private comment with words as long as real ones. */
const LONG_COMMENT = 'When two writes commit at the same time, the later one can leave the statistics of the earlier one in the cache, so the next query '
  + 'plans with row counts that are already wrong. Could we drop the entry after `commit()` returns instead of before it starts? Otherwise a reader that '
  + 'arrives between the two puts the old numbers back, and they stay there until `iceberg.statistics-refresh-interval` passes.';

/**
 * A review's comments on Home, over a draft that refuses a stale version as the backend does. `answering` lists the review's task as
 * running, as it is while its reviewer answers a question.
 */
function reviewComments(name: string, { answering = false } = {}) {
  const id = `finished:${name}`;
  const line = (kind: 'context' | 'add' | 'del', oldLine: number | null, newLine: number | null, content: string) => ({ kind, oldLine, newLine, content });
  const rows = [
    line('context', 138, 138, '  async write(table: Table, rows: Row[]) {'),
    line('context', 139, 139, '    const files = await this.writer.write(table, rows);'),
    line('del', 140, null, '    await this.commit(table, files);'),
    line('add', null, 140, '    this.statistics.invalidate(table.schemaTableName(), { includeEveryPartitionThatThisWriteCouldHaveChanged: true });'),
    line('add', null, 141, '    const version = await this.commit(table, files);'),
    line('add', null, 142, '    this.statistics.put(table.schemaTableName(), await this.collect(table, version));'),
    line('add', null, 143, '    return version;'),
    line('context', 141, 144, '  }'),
  ];
  const range = Array.from({ length: 14 }, (_, index) => line('add', null, 88 + index, `        entries.put(new CacheKey(table, version${index}), statistics);`));
  const digest: DigestReview = { ...REVIEWED, findings: REVIEWED.findings.map(finding => finding.id === 'f1' ? { ...finding, body: LONG_COMMENT } : finding) };
  let full: AgentReviewDto = { ...FULL_REVIEW, id: `review-${name}`, findings: FULL_REVIEW.findings.map((finding): ReviewFindingDto =>
    finding.id === 'f1' ? { ...finding, body: LONG_COMMENT, startLine: 141, endLine: 143, range: 'R141–R143', rows,
      excerpt: rows.filter(each => each.newLine !== null && each.newLine >= 141 && each.newLine <= 143).map(each => each.content),
      evidence: [{ ref: 'E1', source: 'src/stats/cache.ts L138–L144', provenance: 'source read from the reviewed commit', excerpt: rows.map(each => each.content).join('\n'),
        explanation: 'The entry is dropped before the commit, not after it.' }] }
      : finding.id === 'f2' ? { ...finding, startLine: 88, endLine: 101, range: 'R88–R101', rows: range } : finding) };
  let draft = reviewDraftFixture({ repo: full.repo, number: full.number ?? 0, version: 1, items: [] });
  /** What each call was given. */
  const calls = { added: [] as string[], posted: [] as string[], asked: [] as string[] };
  const control = { answer: 'Yes. I ran both writes at once, and the second left the first one’s **row counts** in the cache.' };
  const change = (version: number, items: ReviewDraftDto['items']) => {
    if (version !== draft.version) throw new Error('The review draft changed');
    return (draft = { ...draft, version: draft.version + 1, items });
  };
  const notice: AppNotice = { ...previewed(FINISHED_REVIEW, id), reviewId: full.id };
  const running: RunningTask[] = answering ? [{ ...RUNNING, id: notice.taskId, title: notice.title, targetId: full.id, startedAt: new Date().toISOString() }] : [];
  const view = upFrontFixture({ question: false, notices: [notice], running, results: { [id]: { ...RESULT_DIGESTS['finished:review'], noticeId: id, review: digest } } });
  view.host.className = 'home-main is-window';
  view.host.style.maxWidth = '1136px';
  const base = window.bridge;
  window.bridge = { ...base,
    getAgentReview: async () => ({ ...full, draft }),
    getReviewDraft: async () => draft,
    addReviewDraftFinding: async (_repo: string, _number: number, version: number, _review: string, findingId: string) => {
      const finding = full.findings.find(each => each.id === findingId);
      assert(finding !== undefined, 'Only a comment of the review is added');
      calls.added.push(findingId);
      return change(version, [...draft.items, { id: `item-${findingId}`, source: 'AGENT_FINDING', findingId, findingRevision: finding.revision, commitId: finding.validatedHeadSha,
        path: finding.path ?? '', side: 'RIGHT', line: finding.endLine ?? 1, startLine: finding.startLine, body: finding.body, included: true, published: false, publication: null }]);
    },
    removeReviewDraftComment: async (_repo: string, _number: number, version: number, itemId: string) => change(version, draft.items.filter(item => item.id !== itemId)),
    publishReviewDraftComment: async (_repo: string, _number: number, version: number, itemId: string) => {
      const item = draft.items.find(each => each.id === itemId);
      if (item === undefined || item.published) throw new Error('This comment cannot be posted');
      calls.posted.push(item.body);
      return change(version, draft.items.map(each => each.id === itemId ? { ...each, published: true } : each));
    },
    askAgentReview: async (_review: string, findingId: string, _revision: number, message: string) => {
      calls.asked.push(message);
      const said = (author: 'USER' | 'AGENT', body: string) => ({ id: `message-${full.messages.length}-${author}`, findingId, author, body, targetRevision: 1, turnId: 'turn-ask',
        queuedInputId: null, createdAt: new Date().toISOString() });
      full = { ...full, messages: [...full.messages, said('USER', message), said('AGENT', control.answer)] };
      return { ...full, draft };
    },
    fetchPullRequestDetailByRef: async () => { throw new Error('A card never opens its pull request'); },
  } as unknown as Bridge;
  view.redraw();
  /** The comments' finding cards, first to last. */
  const cards = () => [...view.host.querySelectorAll<HTMLElement>('.private-comments .fc')];
  const comment = (index: number) => {
    const found = cards()[index - 1];
    assert(found !== undefined, `The list has comment ${index}`);
    return found;
  };
  /** Opens a comment's own Ask box. */
  const open = async (index = 1) => {
    buttonIn(comment(index), 'Ask')?.click();
    await until(() => comment(index).querySelector('textarea[aria-label="Ask the reviewer about this finding"]') !== null, 'Ask opens the comment’s own box');
    return element<HTMLTextAreaElement>('textarea[aria-label="Ask the reviewer about this finding"]', comment(index), 'The comment has its Ask box');
  };
  /** Asks the reviewer about a comment, in its card. */
  const ask = async (index: number, question: string) => {
    changeInput(await open(index), question);
    await settle();
    buttonIn(comment(index), 'Ask reviewer')?.click();
  };
  return { ...view, cards, comment, open, ask, calls, control, draft: () => draft, review: () => full, dispose: () => { view.dispose(); window.bridge = base; } };
}

/** Today's picks read their stored rows and their workspace's host, which a bare bridge lacks. */
const STORED_ROWS = { listWorkspaces: async () => [], findStoredPullRequest: async () => null, onPullRequestsSynced: () => () => {},
  getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }) };

/** What a thread an open desk answers says, in order: its first comment, then its replies. */
const threadPosts = (desk: Element | null) => [...desk?.closest('.lrc')?.querySelectorAll('.lrc-message__body') ?? []]
  .map(post => post.textContent);

/**
 * A finished review's private comments sit in its card, each the finding card Summary and Changes draw. Asking about one stays local: the
 * question and its answer join that card's own talk, and nothing said there changes or posts the words that can be.
 */
async function keepsAPrivateTalkPrivate(): Promise<void> {
  // Its reviewer is at work, answering: the card stays for the answer and the next question.
  const view = reviewComments('private-talk', { answering: true });
  const { calls, comment } = view;
  const words = (index: number) => comment(index).querySelector('.fc__comment')?.textContent ?? '';
  const head = () => view.host.querySelector('.private-comments__mine')?.textContent;
  try {
    // The review is the event the card's activity ends in, and its first two comments sit in it, as GitHub shows a review's comments.
    await until(() => view.cards().length === 2, 'The first two comments show, a finding card each');
    const event = element<HTMLElement>('.is-request .decision-activity .slate-tl-current', view.host, 'The card’s activity ends in the review');
    assert(event.textContent?.includes('Reviewer finished a review only you can see') === true && event.querySelectorAll('.private-comments .fc').length === 2,
      `The review holds its comments: ${event.textContent?.slice(0, 80)}`);
    const more = element<HTMLButtonElement>('.private-comments > .slate-tl-pill', event, 'The rest fold behind one pill');
    assert(more.textContent === '3 more comments', `It counts the rest: ${more.textContent}`);
    more.click();
    await until(() => view.cards().length === 5, 'The rest show, a finding card each');
    const places = view.cards().slice(0, 2).map(card => `${card.querySelector('.fc__path b')?.textContent}${card.querySelector('.fc__range')?.textContent}`);
    assert(places.join() === 'cache.ts:141–143,TableStatisticsCacheInvalidation.java:88–101', `Each says where it is: ${places.join()}`);
    assert(words(1).startsWith('When two writes') && comment(1).querySelector('.fc__comment code')?.textContent === 'commit()', `Its words show as they post: ${words(1).slice(0, 40)}`);
    const code = [...comment(1).querySelectorAll('.cx tr')].map(row => row.textContent?.trim()).filter(Boolean);
    const lead = comment(1).querySelector('.cx')?.compareDocumentPosition(element('.fc__comment', comment(1), 'The comment has its words'));
    assert(lead !== undefined && (lead & Node.DOCUMENT_POSITION_FOLLOWING) !== 0, 'Its code shows above its words');
    assert(code.length === 7 && code[0]?.startsWith('138') === true && code[2]?.startsWith('−') === true && code[4]?.startsWith('141') === true,
      `Its code starts with the diff's lines above it: ${JSON.stringify(code)}`);

    // Asking stays local, in the comment's own card.
    const input = await view.open(1);
    assert(input.placeholder === 'Ask the reviewer about this finding…' && comment(1).querySelector('.sm-local')?.textContent === 'Stays local',
      `Its Ask box says that nothing leaves: ${input.placeholder}`);
    buttonIn(comment(1), 'Cancel')?.click();
    await until(() => comment(1).querySelector('textarea') === null, 'Cancel closes it');
    await view.ask(1, 'Are you sure about this one?');
    await until(() => comment(1).querySelectorAll('.sm-msg').length === 2, 'The question and its answer join the comment’s own talk');
    const talk = [...comment(1).querySelectorAll('.sm-msg .markdown-body')].map(each => each.textContent);
    assert(talk[0] === 'Are you sure about this one?' && talk[1]?.startsWith('Yes. I ran both writes') === true && comment(2).querySelector('.sm-msg') === null,
      `Only that comment has the talk: ${JSON.stringify(talk)}`);
    await view.ask(1, 'And when both writes fail?');
    await until(() => comment(1).querySelectorAll('.sm-msg').length === 4, 'A second question and its answer follow in the same talk');
    assert(JSON.stringify(calls) === JSON.stringify({ added: [], posted: [], asked: ['Are you sure about this one?', 'And when both writes fail?'] })
      && words(1).startsWith('When two writes'), `What is said privately is only ever a question: ${JSON.stringify(calls)}`);

    // Its tick box takes it into the review and out again, with nothing posted, and the comment stays open.
    const tick = () => element<HTMLInputElement>('.fc__pick', comment(1), 'The comment has its tick box');
    assert(!tick().checked, 'It starts out of the review');
    tick().click();
    await until(() => tick().checked && comment(1).querySelector('.sm-chip.is-mine') !== null && head() === '1 in your review', 'It joins the review');
    tick().click();
    await until(() => !tick().checked && comment(1).querySelector('.sm-chip.is-mine') === null && head() === '0 in your review', 'It leaves the review');
    assert(comment(1).querySelector('details')?.open === true, 'Ticking leaves the comment open');
    assert(JSON.stringify(calls.added) === '["f1"]' && calls.posted.length === 0, `Nothing was posted: ${JSON.stringify(calls)}`);

    for (const width of ['1136px', '760px', '440px']) {
      view.host.style.maxWidth = width;
      await settle();
      const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
      const edge = frame.getBoundingClientRect();
      const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge.right + 1
        && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
      assert(past.length === 0 && frame.scrollWidth <= frame.clientWidth + 1, `${width}: nothing runs past the frame: ${past.join(' | ')}`);
    }
  }
  finally { view.dispose(); }
}

/**
 * A note added on a finished review's card goes out as that review's words: Submit review keeps it in the review's draft and opens the review
 * with it, and nothing posts until the review's own Submit.
 */
async function submitsTheReviewWithItsNote(): Promise<void> {
  const view = reviewComments('review-note');
  const saved: string[] = [];
  const submitted: unknown[][] = [];
  let current = await window.bridge.getReviewDraft('owner/repository', 0);
  window.bridge = { ...window.bridge,
    getReviewDraft: async () => current,
    saveReviewDraft: async (_repo: string, _number: number, version: number, body: string, event: ReviewDraftDto['event']) => {
      if (version !== current.version) throw new Error('The review draft changed');
      saved.push(body);
      return (current = { ...current, version: current.version + 1, body, event });
    },
    submitReviewDraft: async (...args: unknown[]) => { submitted.push(args); throw new Error('Only the review’s own Submit posts it'); },
    fetchPullRequestDetailByRef: async (repo: string, number: number) => prDetail({ repo, number }),
  } as unknown as Bridge;
  const note = 'Fine once the cache drops its entry after the commit.';
  try {
    await until(() => view.cards().length === 2, 'The review’s comments show');
    const card = element<HTMLElement>('.assistant-card.is-request', view.host, 'Decide shows the review as a request');
    const field = element<HTMLTextAreaElement>('textarea[aria-label="Add a note to your review (optional)"]', card, 'The review takes a note over its buttons');
    const submit = buttonIn(card, 'Submit review');
    assert(submit?.classList.contains('is-primary') === true && (field.compareDocumentPosition(submit) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0,
      'Submit review is the main button, under the note');
    changeInput(field, note);
    await settle();
    assert(saved.length === 0, 'Typing keeps nothing yet');
    buttonIn(card, 'Submit review')?.click();
    await until(() => document.querySelector<HTMLTextAreaElement>('textarea[aria-label="Review comment"]')?.value === note, 'The review opens with the note as its words');
    assert(JSON.stringify(saved) === JSON.stringify([note]) && submitted.length === 0 && view.calls.posted.length === 0
      && element<HTMLTextAreaElement>('textarea[aria-label="Add a note to your review (optional)"]', card).value === '',
      `The note waits in the review's draft, and nothing is posted: ${JSON.stringify({ saved, submitted: submitted.length, posted: view.calls.posted })}`);
  }
  finally { view.dispose(); }
}

/** An approval on Home is a request: its command in its event, Allow the one filled button and Deny beside it, each held with Undo before it answers. */
async function answersAnApprovalOnHome(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const resolved: unknown[][] = [];
  const base = window.bridge;
  window.bridge = { ...base, readAgentPendingApprovals: async () => [APPROVAL], resolveAgentApproval: async (...args: unknown[]) => { resolved.push(args); return {}; } } as unknown as Bridge;
  const view = upFrontFixture({ question: false, notices: [NOTICES[0]] });
  try {
    const card = () => element<HTMLElement>('.assistant-card.is-request[data-card="approval:a1"]', view.host, 'Decide shows the approval as a request');
    await until(() => card().querySelector('.slate-tl-current .asked-text .slate-tl-quote-text')?.textContent === APPROVAL.detail, 'The command sits in the event the card ends in');
    assert(card().querySelector('.decision-card__question')?.textContent === 'Dev agent wants to run a command.', `It asks: ${card().querySelector('.decision-card__question')?.textContent}`);
    const allow = () => element<HTMLButtonElement>(`button[aria-label="Allow once: ${APPROVAL.title}"]`, card(), 'It offers Allow once');
    const deny = () => element<HTMLButtonElement>(`button[aria-label="Deny: ${APPROVAL.title}"]`, card(), 'It offers Deny');
    assert(allow().classList.contains('is-primary') && deny().getAttribute('data-variant') === 'ghost' && buttonIn(card(), 'Later') !== undefined,
      'Allow is the one filled button, Deny a plain one beside it, then Later');
    deny().click();
    await settle();
    assert(acting(card())?.startsWith('Denying') === true && resolved.length === 0, `Deny waits with Undo: ${acting(card())}`);
    await takeBack(barUndo(view.host));
    timers.tick();
    assert(acting(card()) === null && resolved.length === 0, 'Undo answers nothing');
    allow().click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'Allow runs after its Undo window');
    await until(() => resolved.length === 1, 'Allow answers the approval');
    assert(JSON.stringify(resolved[0]?.slice(0, 2)) === JSON.stringify(['a1', 'ALLOW']), `Allow allows it once: ${JSON.stringify(resolved)}`);
    window.bridge = { ...window.bridge, readAgentPendingApprovals: async () => [{ ...APPROVAL, detail: Array.from({ length: 80 }, (_, at) => `echo ${at}`).join('\n') }] } as unknown as Bridge;
    const long = upFrontFixture({ question: false, notices: [NOTICES[0]] });
    try {
      const more = () => long.host.querySelector<HTMLButtonElement>('.asked-text .slate-tl-pill');
      await until(() => more()?.textContent === '70 more lines', 'A long command says how many lines follow, right over Allow');
      more()?.click();
      await until(() => more()?.textContent === 'Show less' && (long.host.querySelector<HTMLElement>('.asked-text .slate-tl-quote-text')?.clientHeight ?? 0) >= 1600, 'It opens whole');
    }
    finally { long.dispose(); }
    window.bridge = { ...window.bridge, readAgentPendingApprovals: async () => [{ ...APPROVAL, title: 'Write in Slack', detail: 'ana in #uploads · Demo\n\nIt works with 20 MB now.', approvalKind: 'TOOL',
      availableDecisions: ['ALLOW_ONCE', 'DENY'] }] } as unknown as Bridge;
    const message = upFrontFixture({ question: false, notices: [NOTICES[0]] });
    try {
      await until(() => message.host.querySelector('.decision-card__question')?.textContent === 'Tell ana in #uploads?', 'A message is asked for as in the conversation');
      assert(message.host.querySelector('.asked-text .slate-tl-quote-text')?.textContent === 'It works with 20 MB now.' && message.host.textContent?.includes('As you, in Slack · Demo') === true, 'Its words stand alone');
      assert(['Post message', 'Not now'].every(name => buttonIn(message.host, name) !== undefined) && buttonIn(message.host, 'Allow once') === undefined, 'The button says what it does');
    }
    finally { message.dispose(); }
  }
  finally {
    view.dispose();
    window.bridge = base;
    timers.restore();
    Date.now = clock;
  }
}

/**
 * Home with a reply to sam's thread on someone else's pull request, where the user also has a task open, or on the user's own. `host` is
 * what the hosting service has: the stored copy takes it when the pull request is refreshed.
 */
function threadOnHome(number: number, { drafted = true, own = false, asks = QUEUE_MENTION } = {}) {
  const pull = target('PULL', { repo: 'owner/repository', number });
  const reply: WaitingDto = { ...asks, item: { ...asks.item, ref: `pr:owner/repository#${number}`, title: 'Answers one thread', target: pull } };
  const at = '2026-10-15T07:00:00Z';
  const asked = 'And what happens if that first read fails? Everyone else is waiting for it, and I could not find a test for it.';
  const base = window.bridge;
  const calls = { sent: [] as unknown[][], resolved: [] as unknown[][], refreshed: [] as unknown[][], prepared: 0, asked: [] as unknown[][], developer: [] as unknown[][],
    offered: [] as CommentTalkQuery[], forbidden: [] as string[] };
  let stored = { thread: commentedThread(number * 10, asked, at), head: 'head-1' };
  const host = { ...stored };
  const threadId = number * 10;
  const said = (id: string, author: 'USER' | 'AGENT', body: string) => ({ id, author, body, createdAt: new Date().toISOString(), error: null });
  let discussions: TaskDiscussionDto[] = [];
  let developing: TaskDiscussionDto[] = [];
  let review: AgentReviewDto | null = null;
  const talk = (): SharedMessageDto[] => developing.flatMap(each => each.messages.map(({ id, author, body, createdAt }) => ({ id, author, body, createdAt })));
  const row = { type: 'pr', repo: 'owner/repository', number, pr: { author: own ? 'alex' : 'riley', updatedAt: at, failingChecks: [],
    latestActivity: { event: 'review_thread', actor: 'sam', timestamp: at, excerpt: asked, path: THREAD_PATH, line: 12 } } } as unknown as AttentionItem;
  // The card reads its stored pull request as it first draws.
  window.bridge = { ...base, findStoredPullRequest: async () => pr({ id: number, repo: 'owner/repository', number, author: own ? 'alex' : 'riley', headSha: stored.head }) } as unknown as Bridge;
  const view = upFrontFixture({ question: false, waiting: [reply], attention: [row], login: own ? 'alex' : null,
    ...drafted ? { reads: { [reply.item.ref]: { ...MENTION_READ, subject: reply.item.ref, actions: [{ kind: 'REPLY' as const, text: 'Everyone waiting gets the error.', thread: threadId }] } } } : {} });
  view.host.className = 'home-main is-window';
  view.host.style.maxWidth = '1136px';
  const forbid = (name: string) => async () => { calls.forbidden.push(name); throw new Error(`${name} must not be used`); };
  const layered = window.bridge;
  window.bridge = { ...layered,
    findStoredActivity: async () => [stored.thread],
    refreshAllPullRequestDetailByRef: async (...args: unknown[]) => { calls.refreshed.push(args); stored = { ...host }; return {}; },
    // A usual refresh trusts what it read a moment ago, so it can miss what was just written.
    refreshPullRequestDetailByRef: async () => ({}),
    replyToReviewComment: async (...args: unknown[]) => { calls.sent.push(args); return {}; },
    setReviewThreadResolved: async (...args: unknown[]) => {
      calls.resolved.push(args);
      host.thread = { ...host.thread, payload: { ...host.thread.payload, resolved: args[3] as boolean } };
    },
    listWorkspaces: async () => [workspaceFixture({ id: 'ws1', monitoredOwner: 'owner', monitoredRepo: 'repository' })],
    findPullRequestTask: async () => ({ workspaceId: 'ws1', taskId: 'my-own-task' }),
    findTaskAgentReview: async () => null,
    findAgentReview: async () => review,
    getModelSettings: async () => ({ agents: [{ type: 'REVIEW', configId: 'claude', model: 'opus' }], providers: [{ id: 'claude', label: 'Claude', readiness: 'READY' }] }),
    prepareReviewWorktree: async () => {
      calls.prepared += 1;
      review = { ...FULL_REVIEW, id: `thread-review-${number}`, workspaceId: 'ws1', repo: 'owner/repository', number };
      return review;
    },
    listAgentReviews: async () => review === null ? [] : [review],
    listReviewDiscussions: async () => discussions,
    askReviewCommentThread: async (...asked: [reviewId: string, key: string, question: string, shared?: string[]]) => {
      calls.asked.push(asked);
      const [, key, question, shared] = asked;
      const [last] = discussions;
      const messages = [...last?.messages ?? [], { ...said(`q${calls.asked.length}`, 'USER', question),
        ...shared === undefined ? {} : { shared: { from: 'DEVELOPER' as const, messages: talk().filter(message => shared.includes(message.id)) } } },
        said(`a${calls.asked.length}`, 'AGENT', 'How about this?\n\n```comment\nthey get the same error and the next read tries again\n```')];
      discussions = [{ id: 'd1', taskId: FULL_REVIEW.task.id, turnId: '', quote: '', occurrence: 0, resolved: false, pending: false, providerLane: 'claude', messages,
        version: messages.length, createdAt: messages[0].createdAt, updatedAt: messages[0].createdAt, replyDraft: null, replyDraftError: null,
        comment: { repo: 'owner/repository', number, key } as TaskDiscussionDto['comment'] }];
      return discussions[0];
    },
    commentPr: forbid('commentPr'), assignPullRequestAgent: forbid('assignPullRequestAgent'), sendWordsToTask: forbid('sendWordsToTask'),
    ...own ? {
      getAgentTask: async () => ({ ...previewTask('ws1', 'my-own-task'), checkoutRemovedAt: null }),
      listTaskDiscussions: async () => developing,
      askTaskDiscussionComment: async (request: AskCommentDiscussionRequest) => {
        calls.developer.push([request.taskId, request.key, request.question, request.shared]);
        const order = calls.developer.length;
        const messages = [...developing[0]?.messages ?? [], said(`dq${order}`, 'USER', request.question), said(`da${order}`, 'AGENT', 'They all get the same error.')];
        developing = [{ id: 'd2', taskId: request.taskId, turnId: '', quote: '', occurrence: 0, resolved: false, pending: false, providerLane: 'codex', messages, version: messages.length,
          createdAt: messages[0].createdAt, updatedAt: messages[0].createdAt, replyDraft: null, replyDraftError: null, comment: { repo: request.repo, number: request.number, key: request.key } }];
        return developing[0];
      },
      commentTalk: async (query: CommentTalkQuery) => {
        calls.offered.push(query);
        const given = discussions.flatMap(each => each.messages.flatMap(message => message.shared?.messages.map(shared => shared.id) ?? []));
        const messages = query.to === 'REVIEWER' ? talk().filter(message => !given.includes(message.id)) : [];
        return { to: query.to, messages, total: messages.length, receiver: null };
      },
    } : { askTaskDiscussionComment: forbid('askTaskDiscussionComment'), listTaskDiscussions: forbid('listTaskDiscussions'), getAgentTask: forbid('getAgentTask'),
      commentTalk: forbid('commentTalk') },
    fetchPullRequestDetailByRef: forbid('fetchPullRequestDetailByRef'),
    commentWords: async () => [{ style: 'SHORTER', text: 'everyone gets the error' }],
  } as unknown as Bridge;
  view.queue([reply]);
  const later = (actor: string, body: string): PullTimelineCommentDto => ({ ...stored.thread.payload.comments[0], remoteId: threadId + 9, actor, body, timestamp: new Date().toISOString() });
  return { ...view, calls, onHost: host, threadId, asked,
    /** Someone writes on the hosting service; Home sees it once its stored copy has it. */
    writes: (actor: string, body: string) => {
      host.thread = { ...host.thread, payload: { ...host.thread.payload, comments: [...host.thread.payload.comments, later(actor, body)] } };
    },
    desk: () => view.host.querySelector<HTMLElement>('.thread-desk'),
    /** The reply: in the card under its thread when it was drafted, or in the thread. */
    box: () => element<HTMLTextAreaElement>('.upfront-pick .comment-box textarea', view.host, 'The reply has its box'),
    card: () => element<HTMLElement>('.upfront-pick', view.host, 'The card shows'),
    dispose: () => { view.dispose(); window.bridge = base; dropWords(`reply:wait:${reply.item.ref}:${threadId}`); } };
}

const deskInput = (host: ParentNode) => element<HTMLTextAreaElement>('.thread-desk .agt-compose.is-thin textarea', host, 'The thread takes a private question');
const starter = (host: ParentNode) => host.querySelector<HTMLButtonElement>('.thread-desk__starters > button');

/**
 * Talk it over opens a private talk at the end of the thread, over the reply drafted for it. On someone else's pull request only its
 * reviewer is asked, never a task, even where the user has one. Home's own composer stays the Assistant's.
 */
async function talksAThreadOver(): Promise<void> {
  const view = threadOnHome(5901);
  const { calls, box, card, desk } = view;
  try {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The reply’s thread can be talked over');
    changeInput(box(), 'Everyone gets the error.');
    await settle();
    const better = buttonIn(card(), 'Better words'), width = better?.offsetWidth;
    let offer: (words: CommentWordChoice[]) => void = () => {};
    window.bridge.commentWords = () => new Promise(resolve => { offer = resolve; });
    better?.focus();
    better?.click();
    await until(() => better?.querySelector('.slate-spinner') !== null, 'The button that looks for better words turns');
    assert(document.activeElement === better && better?.disabled === false && better.ariaDisabled === 'true' && better.textContent === 'Better words', `It keeps the keyboard and its words: ${better?.outerHTML}`);
    assert(better.offsetWidth === width, `and its size: ${better.offsetWidth} against ${width}`);
    offer([{ style: 'SHORTER', text: 'everyone gets the error' }]);
    await until(() => buttonIn(card(), 'Keep mine') === better && document.activeElement === better, 'With words to choose from it is the way back to the user’s own');
    better.click();
    await settle();
    buttonIn(card(), 'Talk it over')?.click();
    await until(() => desk() !== null && threadPosts(desk()).length === 3, 'It opens in the thread, under all it says');
    const actions = [...card().querySelectorAll('button')].map(button => button.textContent);
    assert(actions.filter(label => label === 'Send reply').length === 1 && !actions.includes('Talk it over') && !actions.includes('Reply') && card().querySelectorAll('.comment-box').length === 1,
      `The reply keeps its one box and its one button: ${actions.join()}`);
    const posts = threadPosts(desk());
    const thread = desk()?.closest('.lrc');
    const code = () => thread?.querySelectorAll('.pull-diff-code tr').length;
    assert(posts[0] === 'Does this hold when the cache is empty?' && posts[2] === view.asked
      && thread?.querySelector('.lrc__title')?.textContent?.startsWith('ConcurrentPartitionedFooterCacheLoader.java:86–90') === true && code() === 5,
      `In the pull request page's card, over its code: ${JSON.stringify(posts)} ${thread?.querySelector('.lrc__title')?.textContent} ${code()}`);
    await until(() => starter(view.host)?.disabled === false, 'Its reviewer can be asked');
    await until(() => document.activeElement === deskInput(view.host), 'The caret is in the question');
    assert(deskInput(view.host).placeholder === 'Ask the reviewer about this thread' && desk()?.querySelector('.home-ask__private') !== null && view.host.querySelector('.home-ask__people') === null
      && buttonIn(view.host, 'Fix') === undefined, 'Someone else’s pull request has only its reviewer, and no fix');
    assert(askWho(view.host) === 'Assistant' && askInput(view.host).getAttribute('aria-label')?.startsWith('Ask the Assistant about') === true, `Home's composer stays the Assistant's: ${askWho(view.host)}`);

    // Refused, a question comes back above what was begun since. One that is offered is offered still, so it leaves those words alone.
    const { askReviewCommentThread } = window.bridge;
    let refuse: (() => void) | null = null;
    window.bridge.askReviewCommentThread = () => new Promise((_, reject) => { refuse = () => reject(new Error('The reviewer is busy')); });
    for (const press of [() => { changeInput(deskInput(view.host), 'Does every read that waits fail?'); enter(deskInput(view.host)); }, () => starter(view.host)?.click()]) {
      refuse = null;
      press();
      await until(() => refuse !== null, 'The question is on its way');
      if (deskInput(view.host).value === '') changeInput(deskInput(view.host), 'And the next one?');
      await settle();
      (refuse as (() => void) | null)?.();
      await until(() => desk()?.querySelector('.thread-desk__error')?.textContent === 'The reviewer is busy' && starter(view.host)?.disabled === false, 'It was refused');
      assert(deskInput(view.host).value === 'Does every read that waits fail?\n\nAnd the next one?', `Nothing that was written is lost: ${deskInput(view.host).value}`);
    }
    window.bridge.askReviewCommentThread = askReviewCommentThread;

    Object.assign(window.bridge, pictureDrafts());
    changeInput(deskInput(view.host), 'Send this reply now: put that in my words');
    pastePicture(deskInput(view.host));
    await until(() => waitingFiles(view.host) === 1, 'A pasted picture stands over the question');
    enter(deskInput(view.host));
    await until(() => view.host.querySelector('.card-thread__words') !== null, 'The reviewer answers');
    assert(calls.prepared === 1 && calls.asked.length === 1 && calls.asked[0][1] === `review_comment:${view.threadId + 2}`
      && calls.asked[0][2] === '> My words now: Everyone gets the error.\n\nSend this reply now: put that in my words'
      && JSON.stringify(calls.asked[0][4]) === JSON.stringify([SHOT]) && waitingFiles(view.host) === 0 && deskInput(view.host).value === '' && starter(view.host) === null,
      `The question is about the newest words, with the reply as it is now: ${JSON.stringify(calls.asked)}`);
    assert(box().value === 'Everyone gets the error.' && calls.sent.length + calls.resolved.length + calls.refreshed.length === 0 && calls.forbidden.length === 0,
      `Talking changes and sends nothing: "${box().value}" ${JSON.stringify(calls)}`);
    buttonIn(view.host, 'Use these words')?.click();
    await until(() => box().value === 'they get the same error and the next read tries again' && document.activeElement === box(), 'They go in the reply, which takes the caret');
    assert(card().querySelector('.comment-box__whose')?.textContent === 'Reviewer’s words' && desk() !== null, `It says whose words would be sent: ${card().querySelector('.comment-box__foot')?.textContent}`);
    buttonIn(desk(), 'Close')?.click();
    await until(() => desk() === null, 'The talk closes');
    assert(buttonIn(card(), 'Talk it over') !== undefined && buttonIn(card(), 'Send reply') !== undefined && box().value === 'they get the same error and the next read tries again',
      'The card has its actions and the reply');
    assert(calls.sent.length === 0 && calls.forbidden.length === 0, `Nothing was sent, and no task was used: ${JSON.stringify(calls.forbidden)}`);

    // Wide, beside the panel and narrow: nothing runs past the frame, and each box is over its own buttons.
    element<HTMLElement>('details.lrc > summary', card()).click();
    buttonIn(card(), 'Talk it over')?.click();
    await until(() => desk()?.checkVisibility() === true, 'Its box opens in the thread, also in one that was folded');
    await until(() => desk() !== null && view.host.querySelector('.card-thread__words') !== null, 'The talk is still there');
    for (const width of ['1136px', '760px', '440px']) {
      view.host.style.maxWidth = width;
      for (const text of ['ok', 'They get the same error, nothing is kept, and the next read tries again with a new one. '.repeat(9)]) {
        changeInput(box(), text);
        await settle();
        const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
        const edge = frame.getBoundingClientRect();
        const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge.right + 1
          && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
        const talk = element<HTMLElement>('.thread-desk', view.host, 'The talk is in the thread').getBoundingClientRect();
        const reply = element<HTMLElement>('.comment-box', card(), 'The reply has its box').getBoundingClientRect();
        assert(past.length === 0 && frame.scrollWidth <= frame.clientWidth + 1 && talk.bottom <= reply.top,
          `${width}: the talk is over the reply, inside the frame: ${past.join(' | ')} ${[talk.bottom, reply.top, reply.bottom].map(Math.round).join()}`);
      }
    }
  }
  finally { view.dispose(); }
}

/**
 * On the user's own pull request, a thread is one private talk with both agents. The one the user switches to is given what they and the
 * other one said there. Asking starts no task and no review, and neither the talk nor what it shares is posted.
 */
async function asksEitherAgentAboutAThread(): Promise<void> {
  const view = threadOnHome(5971, { own: true });
  const { calls } = view;
  const key = `review_comment:${view.threadId + 2}`;
  const note = () => shareNote(view.host)?.textContent ?? null;
  const answers = () => [...view.host.querySelectorAll('.thread-desk .card-thread__who')].map(who => who.textContent).join();
  const desk = () => element<HTMLElement>('.thread-desk', view.host, 'The thread is open');
  try {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The reply’s thread can be talked over');
    buttonIn(view.host, 'Talk it over')?.click();
    await until(() => view.desk() !== null && askNames(desk()) === 'Dev agent,Reviewer' && starter(view.host)?.disabled === false, 'Both can be asked');
    assert(askWho(desk()) === 'Dev agent' && note() === null, `Its task answers unless the user picks the reviewer: ${askWho(desk())} ${note()}`);
    buttonIn(view.host, 'Is this right?')?.click();
    await until(() => answers() === 'Dev agent', `The dev agent answers: ${answers()}`);
    assert(calls.developer.length === 1 && calls.developer[0][0] === 'my-own-task' && calls.developer[0][1] === key && calls.developer[0][3] === undefined && calls.offered.length > 0,
      `It is asked in its own conversation: ${JSON.stringify(calls.developer)}`);
    assert(note() === null, `Staying with it shares nothing: ${note()}`);

    pickAgent(desk(), 'Reviewer');
    await until(() => note() === 'Shares 2 messages', `The reviewer has not seen them: ${note()}`);
    assert(calls.offered.some(query => query.to === 'REVIEWER' && query.key === key && query.taskId === null && query.repo === 'owner/repository' && query.number === 5971),
      `What it would get is read for this comment only: ${JSON.stringify(calls.offered)}`);
    changeInput(deskInput(view.host), '@reviewer do you agree?');
    await settle();
    assert(askWho(desk()) === 'Reviewer' && deskInput(view.host).placeholder.startsWith('Ask the reviewer'), 'A name typed first picks it too');
    changeInput(deskInput(view.host), 'Do you agree?');
    await settle();
    enter(deskInput(view.host));
    await until(() => answers() === 'Dev agent,Reviewer', `Both answers are in one talk: ${answers()}`);
    const { prepared } = calls;
    assert(prepared === 1 && calls.asked.length === 1 && calls.asked[0][1] === key && String(calls.asked[0][2]).endsWith('Do you agree?') && !String(calls.asked[0][2]).includes('@')
      && JSON.stringify(calls.asked[0][3]) === '["dq1","da1"]', `Its own reviewer is asked, with the ids of what it shares: ${JSON.stringify(calls.asked)}`);
    await until(() => note() === null, `Now it has seen them: ${note()}`);
    const count = element<HTMLButtonElement>('.thread-desk .shared-talk__count', view.host, 'The question keeps what it shared');
    assert(count.textContent === '2' && desk().querySelector('.private-comment__talk-head > .private-comments__dim')?.getAttribute('title')?.includes('the agents you ask') === true, `It says so: ${count.outerHTML}`);
    count.click();
    await settle();
    assert(JSON.stringify(sharedLines(view.host.querySelector('.thread-desk .shared-talk__sent')).map(([who]) => who)) === '["You, to the dev agent","Dev agent"]', 'It opens the copy');

    // Only my words, for the one question.
    pickAgent(desk(), 'Dev agent');
    changeInput(deskInput(view.host), 'And you?');
    await settle();
    enter(deskInput(view.host));
    await until(() => calls.developer.length === 2 && answers() === 'Dev agent,Reviewer,Dev agent', `The dev agent goes on in its own conversation: ${answers()}`);
    pickAgent(desk(), 'Reviewer');
    await until(() => note() === 'Shares 2 messages', `Only what is new since: ${note()}`);
    shareNote(view.host)?.click();
    await settle();
    element<HTMLButtonElement>('.shared-talk__switch', view.host, 'It has its switch').click();
    await settle();
    changeInput(deskInput(view.host), 'Alone: is it safe?');
    await settle();
    enter(deskInput(view.host));
    await until(() => calls.asked.length === 2 && answers() === 'Dev agent,Reviewer,Dev agent,Reviewer' && note() !== null, 'The reviewer answers');
    assert(calls.asked[1].length === 3 && note() === 'Shares 2 messages', `Nothing of the talk went with it, and the next question can still share it: ${JSON.stringify(calls.asked[1])} ${note()}`);
    assert(calls.sent.length + calls.resolved.length === 0 && calls.forbidden.length === 0 && prepared === 1 && calls.prepared === prepared,
      `Nothing was posted, and no task or review was started: ${JSON.stringify(calls)}`);
  }
  finally { view.dispose(); }
}

/**
 * Send reply waits five seconds with Undo, then asks the host first: over words or commits the user has not seen it sends nothing, brings
 * the card back with the reply as it was, and says why. Resolving waits too, and leaves the thread open.
 */
async function sendsAReplyOnlyOverWhatWasSeen(): Promise<void> {
  const clock = Date.now;
  const still = clock();
  Date.now = () => still;
  const timers = controlTimers(HOLD_MS);
  const view = threadOnHome(5911);
  const { calls, box, desk } = view;
  const status = () => view.host.querySelector('.thread-resolve [role="status"]')?.textContent ?? null;
  const sent = () => calls.sent.length;
  const resolved = () => calls.resolved.length;
  const open = async () => {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The thread can be opened');
    buttonIn(view.host, 'Talk it over')?.click();
    await until(() => desk() !== null, 'It opens');
  };
  try {
    await until(() => buttonIn(view.host, 'Resolve') !== undefined, 'The thread can be resolved');
    buttonIn(view.host, 'Resolve')?.click();
    await until(() => status() === 'Resolves in5sUndo', 'Resolving waits');
    assert(resolved() === 0, 'Nothing is resolved yet');
    await takeBack(buttonIn(element<HTMLElement>('.thread-resolve', view.host, 'It waits in the thread’s row'), 'Undo'));
    await until(() => status() === null, 'Undo takes it back');
    timers.tick();
    await settle();
    assert(resolved() === 0, 'Nothing was resolved');
    buttonIn(view.host, 'Resolve')?.click();
    await until(() => status() !== null, 'It waits again');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => buttonIn(view.host, 'Unresolve') !== undefined, 'The thread is resolved, and that can be taken back');
    assert(resolved() === 1 && JSON.stringify(calls.resolved[0].slice(0, 4)) === JSON.stringify(['owner/repository', 5911, view.threadId, true]),
      `It resolves that thread, once: ${JSON.stringify(calls.resolved)}`);
    assert(sent() === 0, 'Nothing was sent');

    // Someone writes while the reply waits: it is not sent.
    changeInput(box(), 'My own answer');
    await settle();
    calls.refreshed.length = 0;
    buttonIn(view.host, 'Send reply')?.click();
    await until(() => box().disabled && barUndo(view.host) !== null, 'The reply waits, with Undo in the bar');
    view.writes('sam', 'Never mind, I found the test.');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => view.host.querySelector('.upfront-pick .home-fail p')?.textContent?.includes('changed after you read it. Nothing was sent') === true, 'The card comes back and says why');
    assert(sent() === 0 && calls.refreshed.length === 1 && JSON.stringify(calls.refreshed[0].slice(0, 2)) === JSON.stringify(['owner/repository', 5911]),
      `It read everything from the host first, and sent nothing: ${JSON.stringify(calls)}`);
    assert(box().value === 'My own answer' && !box().disabled, 'The reply is as it was left');
    // Commits while it is open are said, and the next send goes out over what is on screen.
    buttonIn(view.host, 'Unresolve')?.click();
    await until(() => status() === 'Unresolves in5sUndo', 'Taking it back waits too');
    await open();
    await until(() => threadPosts(desk()).length === 4, 'It shows what was written');
    assert(box().value === 'My own answer', 'The reply is still there');
    view.onHost.head = 'head-2';
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => view.host.querySelector('.thread-desk__note.is-new')?.textContent?.startsWith('New commits were pushed after you opened this.') === true,
      'It says that the code changed');
    assert(box().value === 'My own answer', 'The reply stays');
    changeInput(deskInput(view.host), 'Does every read');
    await settle();
    buttonIn(view.host, 'Send reply')?.click();
    await until(() => box().disabled, 'The reply waits');
    assert(sent() === 0 && timers.tick() > 0, 'Nothing is sent before its time');
    await until(() => sent() === 1, 'It is sent');
    // Longer than a card takes to say it and go.
    view.queue([]);
    await new Promise(done => setTimeout(done, 700));
    assert(desk() !== null && deskInput(view.host).value === 'Does every read' && sent() === 1, 'A private question half written there keeps its box and the card');
    buttonIn(desk(), 'Close')?.click();
    await until(() => view.host.querySelector('.upfront-pick:not(.home-caught)') === null, 'Closed, the card goes');
    assert(JSON.stringify(calls.sent[0].slice(0, 4)) === JSON.stringify(['owner/repository', 5911, view.threadId, 'My own answer']) && calls.forbidden.length === 0,
      `In its own thread, as it was on screen: ${JSON.stringify(calls.sent)} ${calls.forbidden.join()}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }

  // Asked in a thread with no draft written, the user can still answer there.
  const plain = threadOnHome(5921, { drafted: false });
  try {
    await until(() => buttonIn(plain.host, 'Reply')?.title === 'Write your reply in the thread', 'The thread can be answered');
    assert(plain.host.querySelector('.upfront-pick .comment-box') === null && buttonIn(plain.host, 'Send reply') === undefined
      && [...plain.host.querySelectorAll('.decision-answer .assistant-actions button')].filter(each => each.textContent === 'Reply').length === 1,
      'The small card has no reply to send, and one Reply');
    element<HTMLElement>('.upfront-pick details.lrc > summary', plain.host).click();
    buttonIn(plain.host, 'Reply')?.click();
    await until(() => plain.desk()?.checkVisibility() === true, 'Its box opens in the thread, also in one that was folded');
    await until(() => document.activeElement === plain.box(), 'The caret is in the reply');
    const own = () => buttonIn(plain.desk(), 'Reply');
    assert(plain.box().value === '' && plain.box().placeholder === 'Reply to sam…' && own()?.disabled === true && plain.host.querySelector('.comment-box__versions') === null
      && [...plain.card().querySelectorAll('button')].filter(each => each.textContent === 'Reply').length === 1, `The reply starts empty, with one Reply: "${plain.box().value}"`);
    changeInput(plain.box(), 'Yes, the next read tries again.');
    await settle();
    assert(own()?.disabled === false && plain.calls.sent.length === 0, 'With words it can be sent');
    // Asking first keeps the reply: the question takes its place, and a suggestion brings it back with the talk folded over it.
    buttonIn(plain.desk(), 'Ask privately')?.click();
    await until(() => starter(plain.host)?.disabled === false && plain.host.querySelector('.comment-box') === null, 'The question takes its place');
    starter(plain.host)?.click();
    await until(() => buttonIn(plain.host, 'Use these words') !== undefined, 'The reviewer answers');
    assert(String(plain.calls.asked[0][2]).startsWith('> My words now: Yes, the next read tries again.'), `With the reply so far: ${JSON.stringify(plain.calls.asked)}`);
    buttonIn(plain.host, 'Use these words')?.click();
    await until(() => plain.host.querySelector('.comment-box') !== null && plain.box().value === 'they get the same error and the next read tries again', 'Its words are in the reply');
    const folded = element<HTMLButtonElement>('.thread-desk .private-comment__fold', plain.host, 'The talk folds to a line');
    assert(folded.textContent?.startsWith('Private talk2 messagesReviewer: How about this?') === true && plain.host.querySelector('.comment-box__versions')?.textContent === 'Reviewer’s words2 of 2',
      `With its newest words, and the user's own one step back: ${folded.textContent} ${plain.host.querySelector('.comment-box__versions')?.textContent}`);
    folded.click();
    await until(() => plain.host.querySelector('.thread-desk .card-thread') !== null, 'It opens again');
    assert(plain.host.querySelector('.comment-box') !== null && plain.calls.sent.length === 0, 'Over the reply');
  }
  finally { plain.dispose(); }
}

/** Reply in a thread the card does not ask about posts there, after five seconds in which the thread shows the words with Undo. The card stays. */
async function repliesInAThreadOfTheActivity(): Promise<void> {
  const clock = Date.now;
  const still = clock();
  Date.now = () => still;
  const timers = controlTimers(HOLD_MS);
  const view = threadOnHome(5951, { drafted: false, asks: QUEUE_REVIEW });
  const { calls, box, desk } = view;
  const held = () => view.host.querySelector('.thread-desk__held')?.textContent ?? null;
  try {
    await until(() => buttonIn(view.host, 'Ask privately') !== undefined, 'The thread can be answered');
    buttonIn(view.host, 'Reply')?.click();
    await until(() => desk() !== null && document.activeElement === box(), 'The caret is in its reply');
    changeInput(box(), 'Yes, `null` is kept too.');
    await settle();
    buttonIn(desk(), 'Reply')?.click();
    await until(() => held() === 'Posts in5sUndo', 'It waits in the thread');
    assert(desk()?.querySelector('.markdown-body code')?.textContent === 'null' && desk()?.querySelector('textarea') === null && calls.sent.length === 0, 'With the words as they will post');
    await takeBack(buttonIn(desk(), 'Undo'));
    await until(() => held() === null && box().value === 'Yes, `null` is kept too.', 'Undo brings the box back with its words');
    timers.tick();
    await settle();
    assert(calls.sent.length === 0, 'Nothing was posted');

    // Over words the user has not seen, nothing posts. The card's own action is another one, so it has no Try again for this.
    buttonIn(desk(), 'Reply')?.click();
    await until(() => held() !== null, 'It waits');
    view.writes('sam', 'Never mind, I found the test.');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => view.host.querySelector('.home-fail p')?.textContent?.includes('changed after you read it. Nothing was sent') === true, 'The card says why');
    await until(() => threadPosts(desk()).length === 4, 'The thread shows what was written');
    assert(calls.sent.length === 0 && box().value === 'Yes, `null` is kept too.' && buttonIn(view.host, 'Try again') === undefined, 'The reply is still in its box, and only Reply sends it');
    buttonIn(desk(), 'Reply')?.click();
    await until(() => held() !== null, 'It waits again');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => desk() === null && buttonIn(view.host, 'Ask privately') !== undefined, 'Posted, the thread has its buttons again');
    assert(JSON.stringify(calls.sent.map(each => each.slice(0, 4))) === JSON.stringify([['owner/repository', 5951, view.threadId, 'Yes, `null` is kept too.']]) && calls.forbidden.length === 0
      && view.card().getAttribute('aria-label') === 'Answers one thread', `Once, in its thread, and the card still waits for its own answer: ${JSON.stringify(calls.sent)}`);

    // One fails right as its card is cleared. The card goes, so a toast says that nothing was posted, for as long as it takes.
    const post = window.bridge.replyToReviewComment;
    window.bridge.replyToReviewComment = async () => { throw new Error('no connection'); };
    buttonIn(view.host, 'Reply')?.click();
    await until(() => desk() !== null, 'It takes one more');
    changeInput(box(), 'And a test.');
    await settle();
    buttonIn(desk(), 'Reply')?.click();
    await until(() => held() !== null, 'It waits');
    element<HTMLButtonElement>('[aria-label="More"]', element('.decision-answer', view.host), 'The card has a menu').click();
    await settle();
    [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')].find(each => each.querySelector('.slate-menu__label')?.textContent === 'Dismiss')?.click();
    await settle();
    assert(timers.tick() === 2, 'Both run');
    await until(() => view.host.querySelector('.upfront-pick') === null, 'The card is done');
    await until(() => toasts()[0]?.textContent === 'Sending reply failed · repository #5951no connectionTry again', 'And its reply is not lost');
    window.bridge.replyToReviewComment = post;
    buttonIn(toasts()[0], 'Try again')?.click();
    await until(() => barNote(view.host) === 'Sending reply', 'It can be sent from there');
    assert(timers.tick() === 1, 'It goes');
    await until(() => calls.sent.at(-1)?.[3] === 'And a test.', `With its words: ${JSON.stringify(calls.sent.at(-1))}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** Words being spoken stay with their card: it keeps its place until they arrive, and moving on drops them instead of passing them on. */
async function keepsDictationWithItsCard(): Promise<void> {
  const first = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5601', title: 'Spoken to', target: target('PULL', { repo: 'owner/repository', number: 5601 }) } };
  const second = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5602', title: 'Not spoken to', target: target('PULL', { repo: 'owner/repository', number: 5602 }) } };
  const base = window.bridge;
  const heard = new Set<(event: unknown) => void>();
  const cancelled: unknown[] = [];
  let voice: (settings: unknown) => void = () => {};
  let spoken = 0;
  window.bridge = { ...base, getVoiceSettings: async () => ({ enabled: true, spoken: null, written: null }), onVoiceChanged: (apply: (settings: unknown) => void) => { voice = apply; },
    startDictation: async () => ({ id: `spoken-${++spoken}` }), stopDictation: async () => {}, cancelDictation: async (id: unknown) => { cancelled.push(id); },
    onDictationEvent: (listener: (event: unknown) => void) => { heard.add(listener); return () => { heard.delete(listener); }; } } as unknown as Bridge;
  const arrivals: AppNotice[] = [];
  const view = upFrontFixture({ question: false, waiting: [first, second], notices: arrivals });
  const { sent } = askBridge();
  try {
    await settle();
    await settle();
    voice({ enabled: true, spoken: null, written: null });
    await settle();
    const box = element<HTMLElement>('.assistant-home', view.host, 'Home has its composer').getBoundingClientRect();
    assert(box.height <= 42, `With the mic it is still one line: ${box.height}`);
    element<HTMLButtonElement>('.assistant-home [aria-label^="Dictate"]', view.host, 'The composer takes spoken words').click();
    await until(() => view.host.querySelector('.assistant-home [aria-label="Stop dictation"]') !== null, 'It listens');
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    for (const listener of [...heard]) listener({ type: 'done', id: 'spoken-1', text: 'Approve it' });
    await settle();
    assert(askAbout(view.host) === 'Ask about #5602' && askInput(view.host).value === '' && JSON.stringify(cancelled) === '["spoken-1"]' && sent.length === 0,
      `Moving on drops the words being spoken: "${askInput(view.host).value}" ${JSON.stringify(cancelled)}`);
    element<HTMLButtonElement>('.assistant-home [aria-label^="Dictate"]', view.host, 'The next card’s box takes spoken words too').click();
    await until(() => view.host.querySelector('.assistant-home [aria-label="Stop dictation"]') !== null, 'It listens again');
    await settle();
    // An agent's card about the same pull request takes this one's place, unless the user is asking about it or speaking to it.
    const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') ?? null;
    arrivals.push({ ...notice('question:spoken-5602', 'QUESTION', 'task-5602', 'Its agent asks'), pullRequest: 'owner/repository#5602', message: 'Which way?' });
    view.redraw();
    await settle();
    assert(shown() === 'Not spoken to', `The card being spoken to keeps its place: ${shown()}`);
    for (const listener of [...heard]) listener({ type: 'done', id: 'spoken-2', text: 'Why now' });
    await settle();
    assert(shown() === 'Not spoken to' && askInput(view.host).value.trim() === 'Why now', `The words arrive in the box they were spoken into: ${shown()} "${askInput(view.host).value}"`);
    changeInput(askInput(view.host), '');
    await settle();
    assert(shown() !== 'Not spoken to', 'With the words cleared, its agent’s card takes its place');
  }
  finally {
    voice({ enabled: false, spoken: null, written: null });
    view.dispose();
    window.bridge = base;
  }
}

/**
 * "@" in Home's composer offers the card's own agents; the one named first is picked, and the send button names it. The words leave
 * the draft for the thread at once, the thread says the dev agent works, and its answer takes the receipt's place once its turn ends.
 */
async function sendsStraightToACardsAgent(): Promise<void> {
  const view = upFrontFixture({ id: 'question:straight-to-dev' });
  const sent: unknown[][] = [];
  const items: AssistantItemDto[] = [];
  const said = (id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
    id, conversationId: 'card-talk', at: '2026-11-27T09:00:00Z', kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null });
  let deliver = () => {};
  const delivered = new Promise<void>(resolve => { deliver = resolve; });
  const threads: string[] = [];
  window.bridge = { ...window.bridge, cardThread: async (key: string, create: boolean) => { threads.push(key); return create ? 'card-talk' : null; },
    sendAssistantMessage: async (...args: unknown[]) => {
      sent.push(args);
      await delivered;
      items.push(said('m1', 'USER', String(args[1])), { ...said('m2', 'RECEIPT', 'Sent to the dev agent: “Rename the retry setting”'), receipt: {
        operation: 'REPLY_TO_TASK', outcome: 'DONE', detail: null, page: null, fix: null, words: String(args[1]), turnId: 'dev-turn',
        target: { kind: 'TASK', workspaceId: 'ws', repo: null, number: null, id: 'task-up', connectionId: null, cloudId: null } } });
      return 'm1';
    },
    cardTalk: async (): Promise<CardTalkDto> => ({ answers: items.length === 0 ? []
      : [{ receiptId: 'm2', agent: 'DEVELOPER', ended: true, text: 'The test is **stable** now.', at: '2026-11-27T09:01:00Z' }], shares: [], offers: [], startsReview: false }),
    getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], items: [...items], rows: {} }) } as unknown as Bridge;
  try {
    await settle();
    const input = askInput(view.host);
    changeInput(input, '@');
    await settle();
    const options = [...view.host.querySelectorAll('.assistant-home .agt-mentions [role="option"]')].map(option => option.textContent ?? '');
    assert(options.length === 2 && options[0].startsWith('@dev') && options[1].startsWith('@reviewer'), `"@" offers the pull request's agents: ${options.join(' | ')}`);
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true }));
    await settle();
    assert(input.value === '@dev ' && view.host.querySelector('.assistant-home .agt-mentions') === null, `Tab names the dev agent: "${input.value}"`);
    changeInput(input, '@dev Rerun the flaky test');
    await settle();
    const send = element<HTMLButtonElement>('.assistant-home .agt-send', view.host, 'The composer can send');
    assert(askWho(view.host) === 'Dev agent' && send.getAttribute('aria-label') === 'Send to the Dev agent',
      `The dev agent is picked, and the send button names it: ${askWho(view.host)}, ${send.getAttribute('aria-label')}`);
    send.click();
    await until(() => sent.length === 1, 'The words are sent');
    await settle();
    const log = element<HTMLElement>('.card-thread', view.host, 'The thread shows while the words are on their way');
    // Typed wide: the earlier assert narrowed input.value to '@dev '.
    const left: string = input.value;
    assert(left === '' && log.textContent?.includes('You, to the Dev agent: Rerun the flaky test') === true && log.textContent.includes('Dev agentWorking on it')
      && !log.textContent.includes('Assistant'), `The words leave the draft for the thread, and the dev agent is the one at work: "${left}" ${log.textContent}`);
    deliver();
    await until(() => view.host.querySelector('.card-thread')?.textContent?.includes('The test is stable now.') === true, 'The dev agent’s answer shows in the thread');
    const reply = [...view.host.querySelectorAll('.card-thread__answer')].at(-1);
    assert(reply?.querySelector('.bot-face[data-bot=dev]') !== null && reply?.textContent?.includes('Dev agent') === true
      && !view.host.querySelector('.card-thread')?.textContent?.includes('Sent to the dev agent'),
      `The answer is the dev agent's, in its receipt's place: ${reply?.outerHTML}`);
    assert(JSON.stringify(sent[0]?.slice(0, 4)) === JSON.stringify(['card-talk', '@dev Rerun the flaky test', [view.asked.id], 'pr:owner/repository#58']),
      `The words go to the Assistant with the card's pull request: ${JSON.stringify(sent[0])}`);
    assert(threads.length > 0 && threads.every(key => key === 'pr:owner/repository#58'),
      `The thread is the pull request's, which every card about it shares: ${threads.join(', ')}`);
  }
  finally { view.dispose(); }
}

const shareNote = (host: ParentNode) => host.querySelector<HTMLElement>('.shared-talk__button');
const sharePanel = (host: ParentNode) => host.querySelector<HTMLElement>('.shared-talk__panel');
/** What a list of shared messages shows: who said each, and all of its words. */
const sharedLines = (list: ParentNode | null) => [...list?.querySelectorAll('[role="listitem"]') ?? []].map(line =>
  [line.querySelector('.shared-talk__who')?.textContent, line.querySelector('.shared-talk__text')?.textContent]);
const pickAgent = (host: ParentNode, name: string) => {
  const person = askPeople(host).find(each => personName(each) === name);
  assert(person !== undefined, `${name} can be asked: ${askPeople(host).map(personName).join()} ${host.querySelector('.upfront-pick')?.getAttribute('aria-label')}`);
  person.click();
};

/** A card of the user's own pull request whose dev agent was asked once, and what the reviewer would be given. */
function sharedCard(number: number) {
  const own: WaitingDto = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: `pr:owner/repository#${number}`, title: 'Shares a talk', target: target('PULL', { repo: 'owner/repository', number }) } };
  const theirs: WaitingDto = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: `pr:owner/repository#${number + 1}`, title: 'Has one agent',
    target: target('PULL', { repo: 'owner/repository', number: number + 1 }) } };
  // Its card comes second, so it is first drawn once the bridge below is there.
  const view = upFrontFixture({ question: false, waiting: [theirs, own] });
  view.host.className = 'home-main is-window';
  const base = window.bridge;
  const at = '2026-11-27T09:00:00Z';
  const message = (id: string, author: 'USER' | 'AGENT', body: string): SharedMessageDto => ({ id, author, body, createdAt: at });
  const sent: unknown[][] = [];
  const reads: unknown[][] = [];
  const control = { refuse: null as string | null };
  const items: AssistantItemDto[] = [];
  const said = (id: string, kind: AssistantItemDto['kind'], text: string, agent: TalkAgent | null): AssistantItemDto => ({
    id, conversationId: 'shared-card', at, kind, text, targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: kind !== 'RECEIPT' || agent === null ? null : { operation: 'REPLY_TO_TASK', outcome: 'DONE', detail: null, page: null, fix: null, turnId: null,
      words: agent === 'DEVELOPER' ? '@dev …' : '@reviewer …',
      target: { kind: agent === 'DEVELOPER' ? 'TASK' : 'REVIEW', workspaceId: 'ws', repo: null, number: null, id: 'x', connectionId: null, cloudId: null } } });
  items.push(said('q1', 'USER', '@dev Why lock here?', null), said('r1', 'RECEIPT', 'Sent to the dev agent', 'DEVELOPER'));
  const first = [message('q1', 'USER', 'Why lock here?'), message('r1', 'AGENT', 'Two writers **race** for it.\nThe second one loses its rows.')];
  let talk: CardTalkDto = { answers: [{ receiptId: 'r1', agent: 'DEVELOPER', ended: true, text: first[1].body, at }], shares: [], startsReview: false,
    offers: [{ to: 'DEVELOPER', messages: [], total: 0, receiver: null }, { to: 'REVIEWER', messages: first, total: 2, receiver: 'Codex' }] };
  window.bridge = { ...base,
    cardThread: async (key: string) => key === own.item.ref ? 'shared-card' : null,
    cardTalk: async (...args: unknown[]) => { reads.push(args); return talk; },
    sendAssistantMessage: async (...args: unknown[]) => {
      sent.push(args);
      if (control.refuse !== null) throw new Error(control.refuse);
      const agent = String(args[1]).startsWith('@dev') ? 'DEVELOPER' as const : 'REVIEWER' as const;
      const order = sent.length + 1;
      items.push(said(`q${order}`, 'USER', String(args[1]), null), said(`r${order}`, 'RECEIPT', 'Sent', agent));
      talk = { ...talk, answers: [...talk.answers, { receiptId: `r${order}`, agent, ended: true, text: 'Only for the first writer.', at }],
        shares: args[5] === undefined ? talk.shares : [...talk.shares, { itemId: `q${order}`, from: agent === 'DEVELOPER' ? 'REVIEWER' : 'DEVELOPER', messages: first }],
        offers: talk.offers.map(offer => offer.to === agent ? { ...offer, messages: [], total: 0 }
          : { ...offer, messages: [message(`q${order}`, 'USER', 'Do you agree?'), message(`r${order}`, 'AGENT', 'Only for the first writer.')], total: 2 }) };
      return { itemId: `q${order}` };
    },
    getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], items: [...items], rows: {} }) } as unknown as Bridge;
  return { ...view, first, message, sent, reads, control, talk: () => talk, change: (next: Partial<CardTalkDto>) => { talk = { ...talk, ...next }; },
    dispose: () => { view.dispose(); window.bridge = base; } };
}

/**
 * On the user's own pull request, the agent they switch to is given what they and the other one said on this card. The note beside Send
 * shows it word for word and can leave it out of one message. What a message shared stays under it, and a refused one shares nothing.
 */
async function sharesACardsTalk(): Promise<void> {
  const view = sharedCard(6101);
  const { sent, control } = view;
  const note = () => shareNote(view.host)?.textContent ?? null;
  const step = async (label: 'Next card' | 'Previous card') => {
    element<HTMLButtonElement>(`[aria-label="${label}"]`, view.host, `The window has ${label}`).click();
    await settle();
  };
  try {
    await settle();
    await step('Next card');
    await until(() => talkRow(view.host)?.textContent?.startsWith('2 messages') === true, 'The card has its talk with the dev agent');
    assert(askWho(view.host) === 'Assistant' && note() === null, `The Assistant is given nothing of it: ${note()}`);
    pickAgent(view.host, 'Dev agent');
    await settle();
    assert(note() === null, `It has seen its own answers: ${note()}`);
    pickAgent(view.host, 'Reviewer');
    await settle();
    assert(note() === 'Shares 2 messages' && sharePanel(view.host) === null, `The reviewer has not: ${note()}`);

    shareNote(view.host)?.click();
    await settle();
    assert(sharePanel(view.host)?.querySelector('p')?.textContent === 'The reviewer (Codex) also gets'
      && JSON.stringify(sharedLines(sharePanel(view.host))) === JSON.stringify([['You, to the dev agent', 'Why lock here?'], ['Dev agent', view.first[1].body]]),
      `It opens every message, word for word, and names its account: ${sharePanel(view.host)?.textContent}`);
    const toggle = () => element<HTMLButtonElement>('.shared-talk__switch', view.host, 'It has its switch');
    assert(toggle().getAttribute('aria-checked') === 'true' && toggle().textContent === 'Share with this question', 'Sharing is on');
    toggle().click();
    await settle();
    assert(note() === 'Only my words' && toggle().getAttribute('aria-checked') === 'false' && getComputedStyle(shareNote(view.host) as HTMLElement).borderTopStyle === 'dashed'
      && sharePanel(view.host)?.querySelector('p')?.textContent === 'The reviewer (Codex) gets only your words, not these', `Off, only the words go: ${note()} ${sharePanel(view.host)?.textContent}`);
    toggle().focus();
    toggle().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(sharePanel(view.host) === null && view.host.querySelector('.upfront-pick') !== null, 'Esc closes only the list');

    // The choice belongs to these words, on this card.
    changeInput(askInput(view.host), 'Do you agree?');
    await settle();
    await step('Previous card');
    assert(askNames(view.host) === 'Assistant,Reviewer', `Someone else's pull request has one agent: ${askNames(view.host)}`);
    pickAgent(view.host, 'Reviewer');
    await settle();
    assert(note() === null, `With one agent there is nothing to say about sharing: ${note()}`);
    await step('Next card');
    // The note follows the card's words back in; on a slow machine it draws a moment after them.
    await until(() => askInput(view.host).value === 'Do you agree?' && askWho(view.host) === 'Reviewer' && note() === 'Only my words',
      `They come back with it: ${askInput(view.host).value} ${note()}`);
    enter(askInput(view.host));
    await until(() => sent.length === 1 && view.host.querySelector('.card-thread')?.textContent?.includes('Only for the first writer.') === true, 'The reviewer answers');
    assert(sent[0][1] === '@reviewer Do you agree?' && sent[0][5] === undefined && view.host.querySelector('.shared-talk__count') === null, `Only the words went: ${JSON.stringify(sent[0])}`);

    // The next words share again, and a refused send keeps them and shows what changed.
    view.change({ offers: [{ to: 'DEVELOPER', messages: [], total: 0, receiver: null }, { to: 'REVIEWER', messages: view.first, total: 2, receiver: null }] });
    pickAgent(view.host, 'Dev agent');
    pickAgent(view.host, 'Reviewer');
    control.refuse = 'The messages to share changed. Check them, then send again';
    view.change({ offers: [{ to: 'REVIEWER', messages: view.first, total: 2, receiver: null }] });
    changeInput(askInput(view.host), 'And now?');
    enter(askInput(view.host));
    await until(() => askInput(view.host).value === 'And now?' && view.host.querySelector('.assistant-error')?.textContent === control.refuse, 'Refused, the words come back with the reason');
    await until(() => note() === 'Shares 2 messages', `The note is read again, and the next words share: ${note()}`);
    const more = [...view.first, view.message('q9', 'USER', 'Anything else?'), view.message('r9', 'AGENT', 'No.')];
    view.change({ offers: [{ to: 'REVIEWER', messages: more.slice(2), total: 6, receiver: null }] });
    enter(askInput(view.host));
    await until(() => note() === 'Shares the newest 2 of 6', `It says when not all of them fit: ${note()}`);
    control.refuse = null;
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.shared-talk__count') !== null, 'What it shared shows under it');
    assert(JSON.stringify(sent.at(-1)?.[5]) === '["q9","r9"]' && sent.at(-1)?.[1] === '@reviewer And now?', `Only the ids of the messages shown are sent: ${JSON.stringify(sent.at(-1))}`);
    const count = element<HTMLButtonElement>('.shared-talk__count', view.host, 'It has a count');
    assert(count.textContent === '2' && count.getAttribute('aria-label') === 'The reviewer also got 2 earlier messages' && view.host.querySelector('.shared-talk__sent [role="list"]') === null,
      `Closed, it is only how many: ${count.outerHTML}`);
    count.click();
    await settle();
    assert(JSON.stringify(sharedLines(view.host.querySelector('.shared-talk__sent'))[0]) === JSON.stringify(['You, to the dev agent', 'Why lock here?']), 'It opens the copy');

    // Too long to share at all, and a new review, which is given none of it.
    view.change({ offers: [{ to: 'REVIEWER', messages: [], total: 2, receiver: null }] });
    control.refuse = 'Try again';
    changeInput(askInput(view.host), 'Once more');
    enter(askInput(view.host));
    await until(() => note() === 'Too long to share' && shareNote(view.host)?.tagName === 'SPAN', `Never a part of a message: ${note()}`);
    view.change({ offers: [{ to: 'DEVELOPER', messages: [], total: 0, receiver: null }], startsReview: true });
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.home-ask__fresh')?.textContent === 'Starts a new review. The talk is not included.', 'It says that a new review would start');
    assert(note() === null, `It shares nothing: ${note()}`);
    pickAgent(view.host, 'Dev agent');
    await settle();
    assert(view.host.querySelector('.home-ask__fresh') === null, 'Only the reviewer would start one');
    assert(view.reads.every(read => read[0] === 'shared-card' && read[1] === 'pr:owner/repository#6101' || read[1] === 'pr:owner/repository#6102'), `Each card reads its own talk: ${JSON.stringify(view.reads)}`);
  }
  finally { view.dispose(); }
}

/** Beside the panel and in a narrow window, the note, its list and the count stay within Home, with messages as long as real ones. */
async function fitsWhatIsShared(): Promise<void> {
  const view = sharedCard(6111);
  const long = [0, 1, 2].flatMap(at => [view.message(`lq${at}`, 'USER', 'What happens when the first read of `io.example.metadata.ConcurrentPartitionedFooterCacheLoader` fails while ten others wait? '.repeat(2)),
    view.message(`la${at}`, 'AGENT', 'Everyone waiting gets the same error, nothing is kept, and the next read tries again with a new one. '.repeat(6))]);
  view.change({ offers: [{ to: 'REVIEWER', messages: long, total: 14, receiver: 'Claude · Work account for this repository' }],
    shares: [{ itemId: 'q1', from: 'REVIEWER', messages: long }] });
  try {
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has another card').click();
    await settle();
    for (const width of ['1136px', '760px', '440px']) {
      view.host.style.maxWidth = width;
      await until(() => talkRow(view.host) !== undefined || view.host.querySelector('.upfront-pick.is-asking') !== null, 'The card has its talk');
      if (view.host.querySelector('.upfront-pick.is-asking') === null) await enterTalk(view.host);
      pickAgent(view.host, 'Reviewer');
      await until(() => shareNote(view.host)?.textContent === 'Shares the newest 6 of 14', 'The note says how many');
      if (sharePanel(view.host) === null) shareNote(view.host)?.click();
      await settle();
      const count = element<HTMLButtonElement>('.shared-talk__count', view.host, 'The question has its count');
      if (count.getAttribute('aria-expanded') === 'false') count.click();
      await settle();
      const box = element<HTMLElement>('.assistant-home__box', view.host, 'Home has its box').getBoundingClientRect();
      const panel = element<HTMLElement>('.shared-talk__panel', view.host, 'The list is open');
      const edge = panel.getBoundingClientRect();
      const lists = [...view.host.querySelectorAll<HTMLElement>('.shared-talk__list')];
      assert(edge.left >= box.left && edge.right <= box.right && panel.scrollWidth <= panel.clientWidth + 1 && lists.length === 2
        && lists.every(list => list.scrollWidth <= list.clientWidth + 1 && (panel.contains(list) ? list.clientHeight <= 224 && list.scrollHeight > list.clientHeight
          : list.scrollHeight <= list.clientHeight + 1)),
        `${width}: before it is sent, the list scrolls in place, and after, only the conversation does: ${[edge.left, edge.right, box.left, box.right].map(Math.round).join()} ${lists.map(list => `${list.scrollWidth}/${list.clientWidth} ${list.clientHeight}`).join(' | ')}`);
      const past = [...view.host.querySelectorAll<HTMLElement>('.assistant-home__box *')].filter(node => node.getClientRects().length > 0
        && node.getBoundingClientRect().right > box.right + 1 && !hasClippedParent(node, view.host)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
      const bar = shareNote(view.host)?.getBoundingClientRect();
      const send = element<HTMLElement>('.assistant-home .agt-send', view.host, 'The composer can send').getBoundingClientRect();
      assert(past.length === 0 && bar !== undefined && bar.width > 60 && send.right <= box.right && box.right - send.right <= 16 && send.width >= 24,
        `${width}: the note leaves Send its place on the right: ${past.join(' | ')} ${bar?.width} ${Math.round(box.right - send.right)}`);
      shareNote(view.host)?.click();
      count.click();
      await settle();
    }
  }
  finally { view.dispose(); }
}

/** Whether something between `node` and `root` already cuts off what runs past it. */
function hasClippedParent(node: HTMLElement, root: HTMLElement): boolean {
  for (let parent = node.parentElement; parent !== null && parent !== root; parent = parent.parentElement) {
    if (getComputedStyle(parent).overflowX !== 'visible') return true;
  }
  return false;
}

const LONG_REPO = 'example-organization/distributed-query-engine';
const LONG_TITLE = 'Push down aggregations over nested columns when every partition has statistics for the projected fields';

/** Work, a week and areas with names as long as real ones. */
function realLengthViews(): { work: WorkItem[]; recap: RecapDto; lately: LatelyDto } {
  const [repo, title] = [LONG_REPO, LONG_TITLE];
  const target = { kind: 'PULL' as const, repo, number: 31377, workspaceId: 'ws1', id: null, connectionId: null, cloudId: null };
  const item = (at: number): WorkItem => ({ key: `work-${at}`, source: 'pr', label: `${repo}#${31377 + at}`, title, updatedAt: '2026-10-16T07:00:00Z', target, task: null,
    prs: [{ repo, number: 31377 + at, title, state: 'open', row: null, workspaceId: 'ws1', accountId: null }], decision: null, ticket: null, startKey: null, keys: [`work-${at}`], ended: null, repos: [repo], agents: ['Development'],
    running: at === 0 ? { laneId: 'lane', agent: 'Development', text: 'Running the planner tests for nested projections', since: '2026-10-16T07:00:00Z' } : null });
  const area = (folder: string, share: number): LatelyDto['areas'][number] => ({ key: `${repo}:${folder}`, folder, name: null, share, trend: 'rising',
    opened: 3, reviewed: 12, merged: 2, level: 'regular', before: 48, added: 12, next: 120 });
  return {
    work: [0, 1, 2, 3].map(item),
    recap: { day: null, week: { from: '2026-10-05', to: '2026-10-09' }, stories: {} },
    lately: { summary: 'Reviewed planner rules and statistics for nested columns, and merged two changes to how partitions are read.', cold: false, since: null,
      areas: [area('core/planner/src/main/java/com/example/planner/iterative/rule', 42), area('plugin/object-storage-connector', 31), area('lib/parquet-reader', 12)] },
  };
}

/**
 * Decide keeps its place as its cards change. With one card or none there is no preview, so the frame starts where the preview was, as on
 * the other tabs. Each card is as tall as what it holds. A card's actions end at the frame's bottom, and the buttons beside the tabs step
 * through the cards both ways.
 */
async function keepsTheCardFrameInPlace(): Promise<void> {
  window.bridge = { ...window.bridge, ...WEEK_READS } as Bridge;
  const view = upFrontFixture({ question: false, waiting: [QUEUE_REVIEW, QUEUE_MERGE, QUEUE_CHANGES], ...realLengthViews() });
  const frame = () => element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
  // A decision card is as tall as what it says, so only where the frame starts and how wide it is stay put.
  const box = () => { const { top, left, width } = frame().getBoundingClientRect(); return JSON.stringify([top, left, width].map(Math.round)); };
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') ?? null;
  /** What runs past the frame's inner edge and is not cut off by something smaller first. */
  const pastFrame = () => {
    const edge = frame().getBoundingClientRect().left + frame().clientLeft + frame().clientWidth;
    return [...frame().querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge + 1
      && !hasClippedParent(node, frame())).slice(0, 4).map(node => `${node.tagName}.${node.className} +${Math.round(node.getBoundingClientRect().right - edge)}`).join(' | ');
  };
  const step = async (label: string) => { element<HTMLButtonElement>(`.upfront__bar [aria-label="${label}"]`, view.host, `The window offers ${label}`).click(); await settle(); };
  try {
    await settle();
    await settle();
    const first = box();
    assert(frame().scrollWidth <= frame().clientWidth, `Nothing in the frame scrolls sideways: ${frame().scrollWidth}/${frame().clientWidth}`);
    const next = element<HTMLButtonElement>('button.upfront-next', view.host, 'The next decision has a preview');
    const preview = next.getBoundingClientRect();
    const bounds = frame().getBoundingClientRect();
    assert(preview.height === 32 && preview.bottom <= bounds.top && preview.right === bounds.right && element('svg', next).getBoundingClientRect().left === bounds.left,
      `The next one's row sits entirely above the current decision, its icon where the frame starts: ${[preview.height, preview.bottom, bounds.top, preview.left, bounds.left, preview.width, bounds.width].join()}`);
    assert(next.contains(document.elementFromPoint(preview.left + 60, preview.bottom - 2)), 'The entire preview is clickable');

    const order = [shown()];
    for (let at = 0; at < 2; at += 1) {
      await step('Next card');
      order.push(shown());
      assert(box() === first, `The frame stays where it is on ${shown()}: ${box()}, was ${first}`);
    }
    assert(new Set(order).size === 3, `Next goes through every card: ${order.join(', ')}`);
    await step('Previous card');
    assert(shown() === order[1], `Previous goes back one card: ${shown()}, expected ${order[1]}`);
    await step('Previous card');
    await step('Previous card');
    assert(shown() === order[2], `Before the first card comes the last: ${shown()}, expected ${order[2]}`);

    /** The empty space from the last thing shown to the frame's bottom edge. */
    const spare = () => Math.round(frame().getBoundingClientRect().bottom - Math.max(...[...frame().querySelectorAll('*')]
      .filter(node => node.childElementCount === 0 && node.getClientRects().length > 0).map(node => node.getBoundingClientRect().bottom)));
    const line = () => [...view.host.querySelectorAll('.mw-home__line > a')].map(each => each.textContent).join();
    assert(line() === '1running,3in review,My work', `One line counts the user's own work: ${line()}`);
    /** Where the frame starts without a next one over it. */
    let raised = 0;
    for (const tab of ['today', 'updates', 'week', 'decide']) {
      element<HTMLButtonElement>(`.upfront__tab.is-${tab}`, view.host, `The window has the ${tab} tab`).click();
      await settle();
      const current = frame().getBoundingClientRect();
      if (tab !== 'decide') raised = current.top;
      assert(tab === 'decide' ? box() === first : current.top >= preview.top && current.top < preview.bottom && current.left === bounds.left && current.width === bounds.width,
        `The frame uses the preview space on ${tab}: ${box()}, was ${first}`);
      assert(frame().scrollWidth <= frame().clientWidth, `Nothing scrolls sideways on ${tab}: ${frame().scrollWidth}/${frame().clientWidth}`);
      if (tab !== 'decide') {
        // Each is one card, shown whole with nothing scrolling inside it, and it ends where its content does.
        const card = element<HTMLElement>(`.home-${tab}`, view.host, `${tab} shows its card`).getBoundingClientRect();
        const foot = view.host.querySelector(`.home-${tab} > footer`)?.getBoundingClientRect();
        const bottom = frame().getBoundingClientRect().bottom;
        assert(frame().scrollHeight <= frame().clientHeight + 1 && card.bottom <= bottom && (foot === undefined || foot.bottom <= bottom),
          `${tab} fits the frame with its buttons: ${Math.round(card.bottom)} ${Math.round(foot?.bottom ?? 0)} ${Math.round(bottom)}`);
        assert(pastFrame() === '', `Nothing on ${tab} runs past the frame: ${pastFrame()}`);
        const body = element<HTMLElement>(tab === 'today' ? '.home-today__pick' : `.home-${tab}__body`, view.host, `${tab} has its middle`);
        assert(body.scrollHeight <= body.clientHeight + 1, `${tab} shows all it holds: ${body.scrollHeight}/${body.clientHeight}`);
        // The card's edge, and the last row's own.
        assert(spare() <= 28, `${tab} ends where its content does: ${spare()}px left under it`);
      }
    }
    // Beside the open panel the window is narrow: the tabs wrap, and still nothing runs past the frame.
    const width = view.host.style.maxWidth;
    view.host.style.maxWidth = '440px';
    for (const tab of ['today', 'updates', 'week', 'decide']) {
      element<HTMLButtonElement>(`.upfront__tab.is-${tab}`, view.host, `The narrow window has the ${tab} tab`).click();
      await settle();
      const window = element<HTMLElement>('.upfront', view.host, 'The narrow window shows');
      assert(window.scrollWidth <= window.clientWidth && frame().scrollWidth <= frame().clientWidth,
        `Nothing scrolls sideways on ${tab} in a narrow window: ${window.scrollWidth}/${window.clientWidth} ${frame().scrollWidth}/${frame().clientWidth} ${pastFrame()}`);
    }
    const actions = element<HTMLElement>('.upfront-pick .decision-answer .assistant-actions', view.host, 'The narrow card has its actions').getBoundingClientRect();
    const main = element<HTMLElement>('.upfront-pick__main', view.host, 'The narrow card has its text').getBoundingClientRect();
    assert(actions.bottom <= frame().getBoundingClientRect().bottom && main.height >= 120,
      `The wrapped actions stay in the frame and leave room to read: ${Math.round(actions.bottom)}/${Math.round(frame().getBoundingClientRect().bottom)} ${Math.round(main.height)}`);
    view.host.style.maxWidth = width;
    await settle();
    assert(box() === first, `Wide again, the frame is back where it was: ${box()}, was ${first}`);

    view.queue([QUEUE_REVIEW]);
    const alone = JSON.stringify([raised, bounds.left, bounds.width].map(Math.round));
    await handedOver(view.host, () => upNext(view.host) === null, 'The next card takes the place of the one that went');
    assert(box() === alone && upNext(view.host) === null && view.host.querySelector('[aria-label="Next card"]') === null,
      `With one card the preview goes away and the frame takes its place: ${box()}, expected ${alone}`);
    view.queue([]);
    await handedOver(view.host, () => view.host.querySelector('.upfront__body .is-request') === null, 'The last one goes');
    assert(box() === alone, `With nothing to decide the frame stays: ${box()}, was ${alone}`);
  }
  finally { view.dispose(); forgetCached('seed:lately'); }
}

/**
 * A pull request's card keeps its long parts in folds. An open fold is there to be read: the card grows to all of it, with no scroll of
 * its own, and the page scrolls as one while the card's buttons stay in sight just above the composer. A fold stays open for that pull
 * request when its card comes back, its changed files are read only once the Files fold opens, and nothing reads the pull request's detail.
 */
async function growsForAnOpenFold(): Promise<void> {
  const base = window.bridge;
  const { reads } = storedQueue();
  const body = Array.from({ length: 40 }, (_, at) => `Step ${at + 1}: the scan reads one split, keeps the tags it found, and moves on to the next split.`).join('\n\n')
    + `\n\n\`\`\`\n${'* Fix reading a tag whose schema changed after it was made. '.repeat(8)}\n\`\`\``;
  const read: string[] = [];
  const files = { read: 0 };
  const never = (name: string) => async () => { read.push(name); throw new Error(`${name} must not fill a card`); };
  window.bridge = { ...base, ...reads, findStoredPullRequestDescription: async () => ({ body, changedFiles: 14, commits: 2 }),
    fetchPrDiffFiles: async () => { files.read += 1; return [{ filename: 'core/src/main/java/org/example/cache/TagCache.java', status: 'modified', additions: 40, deletions: 2, patch: null }]; },
    fetchPullRequestDetailByRef: never('fetchPullRequestDetailByRef'), refreshPullRequestDetailByRef: never('refreshPullRequestDetailByRef') } as unknown as Bridge;
  // As on a busy page, a change that no longer holds comes first in the same call.
  const Observer = window.IntersectionObserver;
  window.IntersectionObserver = class extends Observer {
    constructor(callback: IntersectionObserverCallback, options?: IntersectionObserverInit) {
      super((entries, observer) => {
        const { target, boundingClientRect, rootBounds, isIntersecting } = entries[entries.length - 1];
        const old = { target, boundingClientRect, rootBounds, isIntersecting: !isIntersecting } as IntersectionObserverEntry;
        callback(target.matches('.decision-answer') ? [old, ...entries] : entries, observer);
      }, options);
    }
  };
  const view = upFrontFixture({ question: false, waiting: [{ ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, author: 'riley' } }, QUEUE_MENTION] });
  const frame = () => element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
  const frameNode = () => element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
  const opened = () => element<HTMLElement>('.upfront-pick .opened-size', view.host, 'The first event has its size').closest<HTMLElement>('.slate-tl-item') as HTMLElement;
  const more = (label: string) => [...opened().querySelectorAll<HTMLButtonElement>('.slate-tl-pill')].find(each => each.textContent === label || each.title === label);
  try {
    await settle();
    await until(() => view.host.querySelector('.upfront-pick .opened-size') !== null && more('Show the whole description') !== undefined, 'The first event holds a long description, cut');
    assert(opened().textContent?.includes('opened the pull request') === true && opened().querySelector('.opened-size')?.textContent === '· 2 commits, 14 files changed',
      `It says what the pull request holds: ${opened().textContent?.slice(0, 120)}`);
    const folded = Math.round(frame().height);
    // 40 steps of a line each, then a block of code with its label and one line; four lines show. Narrower, the words take more lines.
    const count = () => more('Show the whole description')?.textContent;
    assert(count() === '38 more lines', `It counts the lines left: ${count()}`);
    view.host.style.maxWidth = '520px';
    await until(() => count() !== '38 more lines', 'The count follows the width');
    // Every step then takes two lines, and the first two steps show.
    assert(count() === '78 more lines', `Narrower, more lines are left: ${count()}`);
    view.host.style.maxWidth = '';
    await until(() => count() === '38 more lines', 'and back');
    more('Show the whole description')?.click();
    await settle();
    const text = element<HTMLElement>('.slate-tl-quote-text', opened(), 'The description has its text');
    const main = element<HTMLElement>('.upfront-pick__main', view.host, 'The card has its middle');
    // All a decision card says of what happened is regular; who did it and what they wrote are in the text color, the rest of the sentence is quieter.
    const style = (node: Element, part?: string) => getComputedStyle(node, part);
    const words = ['.slate-tl-action', '.slate-tl-time', '.opened-size', '.slate-tl-quote-text'].map(part => element(part, opened(), `The first event has its ${part}`));
    const { color } = style(frameNode());
    for (const each of [...words, ...view.host.querySelectorAll('.upfront-pick .decision-answer .upfront-button:not(.is-primary, .is-icon)')]) {
      assert(style(each).fontWeight === '400', `${each.textContent?.slice(0, 30)} is regular: ${style(each).fontWeight}`);
    }
    const [action, time, size, quote] = words.map(each => style(each).color);
    assert(quote === color && action !== color && time === action && size === action && style(askInput(view.host), '::placeholder').color !== color,
      `What they wrote is in the text color, the sentence around a name is quieter: ${words.map(each => style(each).color).join()} / ${color}`);
    // In the card's head a name is green.
    const actor = style(element('.slate-tl-actor strong', opened(), 'The event names who did it'));
    assert(actor.fontWeight === '400' && actor.color === color && actor.textDecorationLine === 'none',
      `The event's name is in the text color, not bold: ${actor.fontWeight} ${actor.color} ${actor.textDecorationLine}`);
    // A long line of code scrolls in its own box; the description never runs past the card.
    const box = element<HTMLElement>('.slate-tl-quote-box', opened(), 'The description has its box').getBoundingClientRect();
    assert(box.right <= main.getBoundingClientRect().right + 1, `The description stays inside the card: ${Math.round(box.right)} of ${Math.round(main.getBoundingClientRect().right)}`);
    const input = askInput(view.host);
    assert(Number(getComputedStyle(input, '::placeholder').fontWeight) < Number(getComputedStyle(input).fontWeight), 'The prompt is lighter than a draft');
    const actions = () => element<HTMLElement>('.upfront-pick .decision-answer .assistant-actions', view.host, 'The card has its actions').getBoundingClientRect();
    const composer = () => element<HTMLElement>('.assistant-home__box', view.host, 'Home has its composer').getBoundingClientRect();
    assert(frame().height > innerHeight && text.scrollHeight <= text.clientHeight + 1 && main.scrollHeight <= main.clientHeight + 1 && getComputedStyle(main).overflowY === 'visible',
      `Open, the card grows to the whole description, with no scroll of its own: ${Math.round(frame().height)} of ${innerHeight}, `
        + `${text.scrollHeight}/${text.clientHeight} ${main.scrollHeight}/${main.clientHeight}`);
    // Home's column is as tall as the window and scrolls as one; the answer ends the card's activity, and while it is below the window a
    // button jumps to it.
    const page = view.host;
    page.style.height = `${innerHeight}px`;
    page.style.boxSizing = 'border-box';
    await settle();
    assert(composer().bottom <= innerHeight + 1 && actions().top > innerHeight, `The answer waits at the card's end: ${Math.round(actions().top)} of ${innerHeight}`);
    await until(() => view.host.querySelector('.upfront-pick .decision-jump button') !== null, 'A button jumps to the answer below the window');
    const jump = element<HTMLElement>('.upfront-pick .decision-jump button', view.host, 'The jump shows');
    const waits = element<HTMLElement>('.upfront-pick .decision-box', view.host, 'What waits on the user has its box');
    assert(jump.textContent === waits.querySelector('.slate-tl-action')?.textContent && style(jump).backgroundColor !== style(frameNode()).backgroundColor,
      `It asks what the box asks, and stands out over the card: ${jump.textContent} ${style(jump).backgroundColor}`);
    // The box's amber edge waits to be seen: out of sight, none of it is drawn.
    const left = () => parseFloat(style(element('.decision-box__edge > rect', view.host, 'The box has its edge')).strokeDashoffset);
    const seen = () => view.host.querySelector('.decision-box [data-arrived]') !== null;
    // The card's head scrolls away with it; only then do its title and its ask stay at the top, over the card, so nothing moves when they show.
    const bar = element<HTMLElement>('.upfront-pick .decision-card__bar > div', view.host, 'The card keeps its title and ask');
    const head = () => element<HTMLElement>('.upfront-pick .decision-card__head', view.host, 'The card has its head').getBoundingClientRect();
    const main0 = main.getBoundingClientRect().top;
    assert(getComputedStyle(bar).visibility === 'hidden' && head().bottom <= main0, 'While the head is on screen its bar is not');
    const length = page.scrollHeight;
    // What sticks stops at the page's padding.
    const top = page.getBoundingClientRect().top + parseFloat(getComputedStyle(page).paddingTop);
    const past = Math.ceil(head().bottom - top) + 40;
    page.scrollTop = past;
    await until(() => getComputedStyle(bar).visibility === 'visible', 'The bar shows once the head has scrolled away');
    const line = bar.getBoundingClientRect();
    const title = element<HTMLElement>('.decision-card__bar-title', bar, 'The bar has the title').getBoundingClientRect();
    const asked = element<HTMLElement>('.decision-card__bar-ask', bar, 'The bar has the ask').getBoundingClientRect();
    const wholeAsk = element<HTMLElement>('.decision-card__ask .decision-card__ask-words', view.host, 'The head has the ask').textContent;
    assert(asked.top >= title.bottom - 1 && bar.querySelector('.decision-card__ask-words')?.textContent === wholeAsk && page.style.getPropertyValue('--card-bar') === `${line.height}px`,
      `The ask is whole on a line of its own, and Home keeps what it scrolls to clear of the bar: ${bar.textContent} ${page.style.getPropertyValue('--card-bar')}/${line.height}`);
    assert(head().bottom <= line.top && Math.round(line.top) === Math.round(top) && line.height < 120
      && page.scrollHeight === length && Math.round(main0 - main.getBoundingClientRect().top) === past,
      `The bar stays at the top, and the card keeps its place: ${Math.round(line.top)} ${line.height} ${page.scrollHeight}/${length} ${Math.round(main0 - main.getBoundingClientRect().top)}/${past}`);
    assert(!seen() && left() > 100, `Out of sight, the box's edge is not drawn: ${left()}`);
    page.scrollTop = page.scrollHeight;
    await settle();
    // In place, the buttons keep the box's 12px padding and 1px border under them, then the frame's 8px and 1px.
    assert(Math.abs(frame().bottom - actions().bottom - 22) <= 2 && composer().top >= frame().bottom,
      `At the card's end its buttons are in place, and the composer follows the card: ${Math.round(actions().bottom)}/${Math.round(frame().bottom)} ${Math.round(composer().top)}`);
    await until(() => view.host.querySelector('.upfront-pick .decision-jump button') === null, 'The jump goes once the answer is on screen');
    await until(seen, 'The answer has come into view');
    await until(() => left() === 0, 'and its edge is drawn');
    page.scrollTop = 0;
    page.style.height = '';
    more('Show less')?.click();
    await settle();
    assert(Math.round(frame().height) === folded, `Cut again, the card is its first size: ${frame().height}, was ${folded}`);
    assert(files.read === 0, `The files are read only once they are asked for: ${files.read}`);
    const listed = element<HTMLButtonElement>('.opened-size > button', opened(), 'The count of files lists them');
    listed.click();
    await until(() => view.host.querySelector('.home-files code')?.textContent === 'core/src/main/java/org/example/cache/TagCache.java', 'It lists the stored files');
    const after = Number(files.read);
    assert(after === 1 && read.length === 0 && listed.getAttribute('aria-expanded') === 'true', `That read them once, and nothing read the pull request's detail: ${after} ${read.join(', ')}`);
    listed.click();
    await until(() => view.host.querySelector('.home-files') === null, 'and folds them');
    // The title opens the pull request, and a name opens its person's profile on their host.
    const pages: string[] = [];
    window.bridge = { ...window.bridge, openInAppBrowser: async (url: string) => { pages.push(url); } } as unknown as Bridge;
    for (const name of [element<HTMLButtonElement>('.decision-card__ask .user-name-trigger', view.host, 'The ask names a person'),
      element<HTMLButtonElement>('.slate-tl-actor .user-name-trigger', opened(), 'So does the event')]) name.click();
    assert(pages.length === 2 && pages[0] === 'https://github.com/riley' && pages[1].startsWith('https://github.com/'), `Names open profiles: ${pages.join()}`);
    const opens = element<HTMLButtonElement>('.decision-card__name > button', view.host, 'The title can be clicked');
    const arrow = element<HTMLButtonElement>('.decision-card__title > button', view.host, 'So can its arrow');
    assert(opens.getAttribute('aria-description') === arrow.getAttribute('aria-label') && opens.textContent === QUEUE_REVIEW.item.title, 'They open the same thing');
    // Seen once, the card comes back with its edge drawn.
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'There is another card').click();
    await until(() => view.host.querySelector('.decision-card__name')?.textContent !== QUEUE_REVIEW.item.title, 'It shows');
    element<HTMLButtonElement>('[aria-label="Previous card"]', view.host, 'The first is behind it').click();
    await until(() => view.host.querySelector('.decision-card__name')?.textContent === QUEUE_REVIEW.item.title, 'The first card is back');
    assert(seen() && left() === 0, `It does not draw its edge again: ${left()}`);
  }
  finally { view.dispose(); window.bridge = base; window.IntersectionObserver = Observer; }
}

/**
 * On Home a click picks an answer, and Send answer sends it: the card stays with its answers and buttons off, saying what it sends, and Undo
 * waits in it and beside the tabs, leaving the card as it was. A pick on Today still waits out its hold in its own card.
 */
async function sendsThePickedAnswerAfterItsUndo(): Promise<void> {
  const view = upFrontFixture();
  try {
    await settle();
    await settle();
    const card = () => view.host.querySelector<HTMLElement>(`.upfront .assistant-card[data-card="${view.asked.id}"]`);
    const shown = () => element<HTMLElement>(`.upfront .assistant-card[data-card="${view.asked.id}"]`, view.host, 'Decide shows the question');
    const answers = () => [...shown().querySelectorAll<HTMLButtonElement>('.slate-choice')];
    assert(buttonIn(shown(), 'Send choice') === undefined && buttonIn(shown(), 'Send answer')?.classList.contains('is-primary') === true
      && buttonIn(shown(), 'Dismiss') !== undefined, `The first answer starts picked, and the main button sends it: ${shown().textContent}`);
    assert(shown().querySelector('.upfront-ask, textarea:not(.own-answer)') === null && askAbout(view.host) === 'Ask about #58', `Home's one composer asks about it: ${askAbout(view.host)}`);
    answers()[1].click();
    await settle();
    assert(view.words.length === 0 && barUndo(view.host) === null && answers()[1].getAttribute('aria-checked') === 'true' && buttonIn(shown(), 'Send answer') !== undefined,
      `A click only picks: ${shown().textContent}`);
    buttonIn(shown(), 'Send answer')?.click();
    await settle();
    // As Slate's decision card: the question becomes what the user decided and what the agent does next, with Undo.
    assert(shown().querySelector('.slate-tl-decision')?.textContent === 'Keep max_retries working for one more release?Remove it' && answers().length === 0
      && shown().querySelector('.decision-card__facts')?.textContent?.includes('you answered just now') === true && buttonIn(shown(), 'Undo') !== undefined
      && barNote(view.host) === 'Sending: Remove it' && barUndo(view.host)?.textContent === 'Undo' && view.host.querySelector('.upfront__note .slate-wait-seconds')?.textContent === '5s'
      && view.words.length === 0,
      `The card stays with the decision in place of its answers, nothing is sent, and Undo waits in it and beside the tabs: ${view.host.textContent}`);
    await takeBack(barUndo(view.host));
    assert(card() !== null && acting(shown()) === null && answers()[1].getAttribute('aria-checked') === 'true' && !answers()[1].disabled
      && buttonIn(shown(), 'Send answer')?.disabled === false && barNote(view.host) === null && view.words.length === 0,
      'Undo leaves the card with its pick, its buttons on again, and sends nothing');

    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    await settle();
    const pick = element<HTMLElement>('.home-today', view.host, 'Today shows its head pick');
    buttonIn(pick, 'Tomorrow')?.click();
    await settle();
    const title = pick.querySelector('.home-today__title')?.textContent;
    assert(acting(pick) === 'Setting aside5sUndo' && buttonsOff(pick) && view.marks.length === 0, `The pick holds in place, its buttons off: ${pick.textContent}`);
    await takeBack(buttonIn(pick, 'Undo'));
    assert(acting(pick) === null && !buttonsOff(pick) && pick.querySelector('.home-today__title')?.textContent === title && view.marks.length === 0,
      'Undo brings the pick’s buttons back and marks nothing');
    element<HTMLButtonElement>('.home-today__foot [aria-label="More"]', pick, 'Done and Less like this wait behind the pick’s “…”').click();
    await settle();
    const more = [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')];
    assert(JSON.stringify(more.map(each => each.querySelector('.slate-menu__label')?.textContent)) === '["Done","Less like this"]', `The “…” offers Done and Less like this: ${more.length}`);
    more[0].click();
    await settle();
    assert(acting(pick) === 'Marking done5sUndo' && view.marks.length === 0,
      `Done holds in place like every action, so a review read and not posted can leave Today: ${pick.textContent}`);
    await takeBack(buttonIn(pick, 'Undo'));
  }
  finally { view.dispose(); }
  // The head pick says what runs on it and what holds it, and a read that needs the user gives its why, as the Today list does.
  const asked = AGENDA.items[1];
  const live = upFrontFixture({ question: false, items: [{ ...asked, running: 'Its checks are running.', note: 'CI Autofix paused: it may not push here.' }],
    reads: { [asked.ref]: { subject: asked.ref, newest: '2026-10-16T06:00:00Z', at: '2026-10-16T06:30:00Z', needsYou: true,
      happening: 'riley pushed a fix for the cache key.', why: 'riley asks you to look again', actions: [] } } });
  try {
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-today', live.host, 'The window has a Today tab').click();
    await settle();
    const head = element<HTMLElement>('.home-today', live.host, 'Today shows the running pick');
    assert(head.querySelector('[title="Its checks are running."]')?.textContent === 'Running'
      && head.querySelector('.pick-note')?.textContent === 'CI Autofix paused: it may not push here.'
      && head.querySelector('.home-today__why')?.textContent === 'riley asks you to look again', `The head pick shows what runs, what holds it and the read's why: ${head.textContent}`);
  }
  finally { live.dispose(); }
  // A pick whose review runs waits behind the next one as a line saying so, so Today's card is something to do. It counts as handled, as
  // one set aside until tomorrow does, and the count says how many run.
  const aside = upFrontFixture({ question: false, items: [AGENDA.items[1], AGENDA.items[0], SET_ASIDE], running: [RUNNING] });
  try {
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-today', aside.host, 'The window has a Today tab').click();
    await settle();
    const line = element<HTMLElement>('.home-plan__step:not(.is-on)', aside.host, 'The reviewed pick waits beside the card');
    assert(element<HTMLElement>('.home-today__pick', aside.host, 'Today shows a card').getAttribute('aria-label') === AGENDA.items[0].title
      && line.textContent === `${AGENDA.items[1].title}Reviewing` && line.querySelector('.slate-spinner') !== null,
      `The next pick leads while the review runs: ${aside.host.textContent}`);
    const tab = element<HTMLButtonElement>('.upfront__tab.is-today', aside.host, 'The Today tab counts what is handled');
    assert(tab.title === '2 of today’s 3 picks handled · 1 tomorrow · 1 running' && tab.querySelector('.upfront__tab-count')?.textContent === '2/3'
      && aside.host.querySelector('.home-today__count')?.textContent === '2 of 3 handled', `Tomorrow and a running review count as handled: ${tab.title}`);
    // In a narrow window the plan follows the buttons. The band under them, which hides what passes under them while they stick, never covers
    // its first line at rest.
    aside.host.style.maxWidth = '560px';
    await settle();
    const foot = element<HTMLElement>('.home-today__foot', aside.host, 'The pick has its buttons');
    const plan = element<HTMLElement>('.home-plan__head', aside.host, 'The plan follows');
    const row = plan.getBoundingClientRect();
    const atRow = document.elementFromPoint(row.left + 12, row.top + 2);
    assert(row.top >= foot.getBoundingClientRect().bottom && plan.contains(atRow) && getComputedStyle(foot, '::after').content === 'none',
      `The plan's first line shows whole under the buttons: ${atRow?.className}`);
    // A short window, with the composer out of the way: the buttons stick to its bottom.
    const composer = element<HTMLElement>('.assistant-home', aside.host, 'Home has its composer');
    composer.style.display = 'none';
    await until(() => getComputedStyle(composer).getPropertyValue('--home-composer') === '0px', 'The column gives its room back');
    aside.host.style.height = `${Math.round(foot.getBoundingClientRect().bottom - aside.host.getBoundingClientRect().top - 30)}px`;
    aside.host.style.boxSizing = 'border-box';
    await settle();
    const stuck = foot.getBoundingClientRect();
    const under = document.elementFromPoint(stuck.left + 40, stuck.bottom + 2);
    assert(getComputedStyle(foot, '::after').content !== 'none' && foot === under,
      `While the buttons stick, the band covers what passes under them: ${getComputedStyle(foot, '::after').content} ${under?.className}`);
    aside.host.style.height = '';
    composer.style.display = '';
  }
  finally { aside.dispose(); }
}

/**
 * Actions wait side by side. Each card stays with its buttons off until its action ends, Next card moves on meanwhile, and nothing runs
 * before its five seconds. Undo takes back the newest one still waiting, then the one before it, and each card comes back first, as the
 * user left it. So does a card whose action failed, which says why.
 */
async function takesActionsBackNewestFirst(): Promise<void> {
  const clock = Date.now;
  const start = clock();
  let skipped = 0;
  // A still clock: the hold's timer asks for the time left, which is all of HOLD_MS only while no time passes.
  Date.now = () => start + skipped;
  const timers = controlTimers(HOLD_MS);
  // Its own question: answering one for real leaves a receipt that later scenarios would see.
  const view = upFrontFixture({ id: 'question:turn-undo', waiting: [QUEUE_REVIEW, QUEUE_MENTION], reads: { [QUEUE_MENTION.item.ref]: MENTION_READ } });
  const reviews: string[] = [];
  let refuse = true;
  const sent: string[] = [];
  const send = async (text: string) => {
    if (refuse) throw new Error('no connection');
    sent.push(text);
    return {};
  };
  window.bridge = { ...window.bridge, gotItPick: async (ref: string) => { if (ref === QUEUE_REVIEW.item.ref) reviews.push('dismissed'); return AGENDA; },
    commentPr: async (_repo: string, _number: number, text: string) => send(text),
    replyToReviewComment: async (_repo: string, _number: number, _comment: number, text: string) => send(text) } as unknown as Bridge;
  askBridge();
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') ?? null;
  const card = (title: string) => element<HTMLElement>(`.upfront-pick[aria-label="${title}"]`, view.host, `Decide shows ${title}`);
  const reply = () => element<HTMLTextAreaElement>('.upfront-pick .decision-answer .comment-box textarea', view.host, 'The card holds the drafted reply');
  const REVIEW = 'Add metadata cache';
  const MENTION = 'Cache tag lookups per connection';
  const WORDS = 'Per connection, please: tags differ between tenants.';
  try {
    await settle();
    await settle();
    const review = card(REVIEW);
    const pull = { kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' };
    const atRest = opensFromSheet(review);
    assert(atRest === JSON.stringify([pull, pull]), `The head's arrow and Open each open the pull request: ${atRest}`);
    changeInput(askInput(view.host), 'Is it safe?');
    enter(askInput(view.host));
    await until(() => review.querySelector('.card-thread__answer') !== null, 'The question is answered in the card');
    const asking = opensFromSheet(review);
    assert(buttonIn(review, 'Open #31377') !== undefined && asking === atRest, `They still do while its conversation shows: ${review.textContent} ${asking}`);
    press(askInput(view.host), 'Escape');
    await settle();

    const nextCard = () => element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    const dismissReview = async () => {
      element<HTMLButtonElement>('[aria-label="More"]', card(REVIEW), 'The review has a menu').click();
      await settle();
      [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')].find(each => each.querySelector('.slate-menu__label')?.textContent === 'Dismiss')?.click();
      await settle();
    };
    await dismissReview();
    assert(shown() === REVIEW && acting(card(REVIEW)) === 'Dismissing5sUndo' && buttonsOff(card(REVIEW)) && barNote(view.host) === 'Dismissing',
      `The review stays, its buttons off, saying what it does: ${shown()} ${acting(card(REVIEW))} ${barNote(view.host)}`);
    nextCard();
    await settle();
    assert(shown() === MENTION, `Next card shows sam's question meanwhile: ${shown()}`);
    changeInput(reply(), WORDS);
    await settle();
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    assert(acting(card(MENTION)) === 'Sending reply5sUndo' && reply().disabled && barNote(view.host) === 'Sending reply' && reviews.length === 0 && sent.length === 0,
      `Both wait, the bar names the newest, and nothing has run: ${acting(card(MENTION))} ${barNote(view.host)} ${reviews.length} ${sent.length}`);
    await takeBack(barUndo(view.host));
    assert(shown() === MENTION && acting(card(MENTION)) === null && reply().value === WORDS && !reply().disabled && barNote(view.host) === 'Dismissing',
      `Undo takes back the newest first, and the reply comes back as edited: ${shown()} ${reply().value} ${barNote(view.host)}`);
    await takeBack(barUndo(view.host));
    assert(shown() === REVIEW && acting(card(REVIEW)) === null && barNote(view.host) === null, `Undo then takes back the one before: ${shown()} ${barNote(view.host)}`);
    timers.tick();
    await settle();
    assert(reviews.length === 0 && sent.length === 0, 'Nothing taken back ever runs');

    await dismissReview();
    nextCard();
    await settle();
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    skipped = HOLD_MS;
    assert(timers.tick() > 0, 'Both run once their five seconds are over');
    // It never left the screen, so it is first already; its failure shows once both have run.
    await until(() => shown() === MENTION && view.host.querySelector('.upfront-pick .home-fail') !== null, 'The card whose action failed stays first and says why');
    assert(reviews.join() === 'dismissed' && sent.length === 0 && card(MENTION).querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Sending reply”: no connection'
      && reply().value === WORDS && barNote(view.host) === 'Dismissed',
      `It says why and keeps the words, and the bar says what did run: ${card(MENTION).textContent} ${reply().value} ${barNote(view.host)}`);

    refuse = false;
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    assert(acting(card(MENTION)) === 'Sending reply5sUndo' && barNote(view.host) === 'Sending reply', 'It can be sent again');
    skipped = 2 * HOLD_MS;
    assert(timers.tick() > 0, 'The second try runs after its own five seconds');
    await until(() => sent.length === 1 && barNote(view.host) === 'Reply sent', 'The second try sends the edited words');
    assert(sent[0] === WORDS, `It sends what the user wrote: ${sent.join(' | ')}`);
    await handedOver(view.host, () => shown() === null, 'Then the question takes its place');

    const question = element<HTMLElement>(`.upfront .assistant-card[data-card="${view.asked.id}"]`, view.host, 'Decide shows the question last');
    element<HTMLButtonElement>('.slate-choice', question, 'The question has its answers').click();
    await settle();
    buttonIn(question, 'Send answer')?.click();
    await settle();
    assert(question.querySelector('.slate-tl-decision-a')?.textContent?.startsWith('Keep it for one more release') === true && buttonIn(question, 'Undo') !== undefined
      && view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count') === null,
      `With the last one waiting, it stays on screen as the decision and Decide counts none: ${view.host.querySelector('.upfront__tab[aria-selected="true"]')?.textContent} · ${question.textContent}`);
    skipped = 3 * HOLD_MS;
    assert(timers.tick() > 0, 'The answer waits out its hold, then goes');
    await until(() => barNote(view.host) === 'Sent: Keep it for one more release', 'The bar says the answer was sent');
    await until(() => view.host.querySelector('.upfront__body .upfront-note')?.textContent === 'All decided. Today is next.', 'Once it went, Decide says it is done');
    skipped = 3 * HOLD_MS + LINGER_MS + 1;
    view.redraw();
    await until(() => barNote(view.host) === null, 'The bar lets go of what it said after a while');
    await until(() => view.host.querySelector('.upfront__tab.is-today[aria-selected="true"]') !== null, 'Today takes over once nothing waits');
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/** The window's own words of what waits, ran or failed while nothing on screen shows it. */
const toasts = () => [...document.querySelectorAll<HTMLElement>('.hold-toast:not([data-leaving])')];

/** A history that can't be read says why where it would stand, and is read again there. */
async function saysWhichHistoryItCouldNotRead(): Promise<void> {
  const view = upFrontFixture({ question: false });
  const refuse = new Set(['list', 'one']);
  const read = async <T,>(what: string, value: T): Promise<T> => { if (refuse.has(what)) throw new Error('The helper on this Mac did not answer.'); return value; };
  const work = { work: 'pr:ws1:owner/repository#58', workspaceId: 'ws1', taskId: null, reviewId: null, id: 'earlier', at: '2026-10-14T09:30:00Z', title: 'Rename the retry setting', label: 'Review finished', text: 'Two examples still use the old name.' };
  window.bridge = { ...window.bridge, decisionTimelines: () => read('list', [work]), decisionTimeline: () => read('one', [work]) } as unknown as Bridge;
  const list = () => element<HTMLElement>('.decision-history__list', view.host, 'The history is open');
  const says = () => [...view.host.querySelectorAll('.decision-history__list .slate-state')].map(each => each.textContent).join();
  const again = async (what: string) => { refuse.delete(what); buttonIn(list(), 'Try again')?.click(); await until(() => says() === '', `Trying again reads the ${what}`); };
  try {
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host).click();
    await settle();
    element<HTMLButtonElement>('.decision-history', view.host).click();
    await until(() => says() === 'Couldn’t load your decision historyThe helper on this Mac did not answer.Try again', 'The list says why');
    await again('list');
    element<HTMLButtonElement>('.home-fold__row', list(), 'The work is listed').click();
    await until(() => says() === 'Couldn’t load all of its historyThe helper on this Mac did not answer.Try again', 'So does one of its histories');
    await again('one');
    assert(list().textContent?.includes('Two examples still use the old name.') === true, `And then it shows: ${list().textContent}`);
  }
  finally { view.dispose(); }
}

const CLOSE: WorkItemDto = {
  id: 'work-1', workspaceId: 'ws1', isEpic: false, title: 'Cache parsed manifests between builds', kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY', state: 'DONE', revision: 3, contextLinks: [],
  history: [], createdAt: '2026-10-10T08:00:00Z', updatedAt: '2026-10-10T09:00:00Z', priority: 'NORMAL', blockedBy: [],
  links: [{ kind: 'ISSUE', key: 'owner/repository#6311', label: '#6311', title: 'Manifests parse twice', state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null, addedAt: null }],
  closing: { rule: { mode: 'ASK', status: null, comment: true, includeUnmerged: false }, source: '#6311', stage: 'READY', detail: 'All linked work is done.', dismissed: false },
};

/** A close waits with Undo as every answer does. One that was refused comes back with the reason, and one that ran leaves Decide. */
async function closesAnIssueFromDecide(): Promise<void> {
  const timers = controlTimers(HOLD_MS), before = window.bridge;
  let waiting = [CLOSE], refuse = true;
  window.bridge = { ...before, workItemsReadyToClose: async () => waiting, closeWorkItemSource: async () => {
    waiting = refuse && CLOSE.closing != null ? [{ ...CLOSE, closing: { ...CLOSE.closing, stage: 'FAILED', detail: 'Could not close #6311: no access' } }] : [];
    if (refuse) throw new Error('no access');
    return CLOSE;
  }, dismissWorkItemClose: async () => { throw new Error('no access'); } } as unknown as Bridge;
  const view = upFrontFixture({ question: false });
  const card = () => element<HTMLElement>('.close-decide', view.host, 'Decide shows the close');
  try {
    await until(() => view.host.querySelector('.close-decide') !== null, 'Work that is done waits in Decide');
    buttonIn(card(), 'Close #6311')?.click();
    await settle();
    assert(acting(card()) === 'Closing #63115sUndo' && buttonsOff(card()) && barNote(view.host) === 'Closing #6311', `It waits, and the bar says so: ${acting(card())} ${barNote(view.host)}`);
    timers.tick();
    await until(() => card().querySelector('[role="alert"]')?.textContent === 'Couldn’t finish “Closing #6311”: no access', 'A refusal says why');
    await until(() => buttonIn(card(), 'Try again') !== undefined && card().textContent?.includes('Closing issue #6311 failed.') === true, 'And the work keeps that it failed');
    buttonIn(card(), 'Not now')?.click();
    await settle();
    timers.tick();
    await until(() => card().querySelector('[role="alert"]')?.textContent === 'Couldn’t finish “Leaving #6311 open”: no access', 'Not now can be refused too');
    assert(buttonIn(card(), 'Try again') === undefined && buttonIn(card(), 'Close #6311') !== undefined, `Under that, no Try again closes it: ${card().textContent}`);
    refuse = false;
    buttonIn(card(), 'Close #6311')?.click();
    await settle();
    view.leave();
    await until(() => toasts().length === 1, 'Elsewhere a toast says it');
    timers.tick();
    await until(() => toasts()[0]?.textContent?.startsWith('Closed #6311') === true, 'It closes at its time');
    view.redraw();
    await settle();
    assert(view.host.querySelector('.close-decide') === null, 'Decide asks for it no more');
  }
  finally { view.dispose(); timers.restore(); window.bridge = before; }
}

/**
 * What the user clicked on Home comes along to another page, as a toast with the time left and Undo, and is on its card again once they are back.
 * It runs at its time wherever they are. A failure stays until it is tried again or closed, or its card says it.
 */
async function bringsUndoAlong(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, waiting: [QUEUE_MENTION, QUEUE_MERGE] });
  const cleared: string[] = [], logged: string[] = [];
  let refuse = false;
  window.bridge = { ...window.bridge, gotItPick: async (ref: string) => { if (refuse) throw new Error('no connection'); cleared.push(ref); return AGENDA; },
    recordHomeDecision: async (row: { outcome: string; failed: string | null }) => { logged.push(`${row.outcome} ${row.failed}`); } } as unknown as Bridge;
  const card = (title: string) => element<HTMLElement>(`.upfront-pick[aria-label="${title}"]`, view.host, `Decide shows ${title}`);
  const MENTION = QUEUE_MENTION.item.title, MERGE = QUEUE_MERGE.item.title;
  // As it reads: once it runs, what could take it back is out of reach.
  const says = () => toasts().map(each => {
    const read = each.cloneNode(true) as HTMLElement;
    read.querySelectorAll('[inert]').forEach(part => part.remove());
    return read.textContent;
  }).join(' | ');
  // Long enough for a toast to come where none should.
  const still = async () => { await new Promise(resolve => setTimeout(resolve, 120)); await settle(); };
  const run = () => { now += HOLD_MS; return timers.tick(); };
  try {
    await until(() => view.host.querySelector('.upfront-pick') !== null, 'Decide shows the person first');
    buttonIn(card(MENTION), 'Dismiss')?.click();
    await still();
    assert(says() === '' && barNote(view.host) === 'Dismissing', `On Home the card and the bar say it, and no toast: ${says()}`);
    view.goBeside();
    await still();
    assert(says() === '', `Beside the Assistant's bar they are still in view: ${says()}`);
    view.leave();
    await until(() => says() === 'Dismissingrepository #40225sUndo', 'Elsewhere a toast says it, with its time and Undo');
    view.redraw();
    await until(() => toasts().length === 0, 'Back on Home it goes');
    assert(acting(card(MENTION)) === 'Dismissing5sUndo' && buttonsOff(card(MENTION)), `The card still waits, and asks nothing twice: ${card(MENTION).textContent}`);
    view.leave();
    await until(() => toasts().length === 1, 'It comes along again');
    await takeBack(toasts()[0].querySelector<HTMLButtonElement>('.hold-undo'));
    assert(run() === 0 && toasts().length === 0, 'Undo there takes it back for good');
    view.redraw();
    await settle();
    assert(acting(card(MENTION)) === null && cleared.length === 0, 'The card offers everything again');

    buttonIn(card(MENTION), 'Dismiss')?.click();
    await settle();
    view.leave();
    await until(() => toasts().length === 1, 'It waits again');
    assert(run() === 1, 'It runs at its time, with Home away');
    await until(() => says() === 'Dismissedrepository #4022' && toasts()[0].querySelector('.lucide-check') !== null, 'The toast says it is done, with a check');
    assert(cleared.join() === QUEUE_MENTION.item.ref && logged.join() === 'Dismissed null', `Once, and the day's log has it: ${cleared.join()} ${logged.join()}`);
    await until(() => toasts().length === 0, 'Then it goes by itself');
    view.redraw();
    await settle();
    assert(view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') === MERGE, 'The reads still hold the card, and Home does not ask it again');

    refuse = true;
    buttonIn(card(MERGE), 'Done')?.click();
    await settle();
    view.leave();
    await until(() => toasts().length === 1, 'The next one comes along too');
    run();
    const failed = 'Marking done failed · repository #4021no connectionTry again';
    await until(() => toasts()[0]?.matches('[role="alert"]') === true && says() === failed, 'It says that it failed, and why');
    buttonIn(toasts()[0], 'Try again')?.click();
    await until(() => says() === 'Marking donerepository #40215sUndo', 'It waits once more');
    run();
    await until(() => says() === failed, 'And fails once more');
    view.redraw();
    await until(() => toasts().length === 0, 'On Home the card says it instead');
    const why = () => card(MERGE).querySelector('.home-fail p')?.textContent;
    assert(why() === 'Couldn’t finish “Marking done”: no connection', `It is first, with the reason: ${card(MERGE).textContent}`);
    buttonIn(card(MERGE), 'Try again')?.click();
    await settle();
    assert(acting(card(MERGE)) === 'Marking done5sUndo', `Try again there does the same once more, and never what the card itself offers first: ${acting(card(MERGE))}`);
    run();
    await until(() => why() !== undefined, 'It fails here too');
    view.leave();
    await still();
    assert(toasts().length === 0, `It is not told twice: ${says()}`);

    const long = 'a-repository-whose-name-goes-on-for-longer-than-any-toast-is-wide';
    view.queue([{ ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, target: target('PULL', { repo: `owner/${long}`, number: 4021 }) } }]);
    await settle();
    buttonIn(card(MERGE), 'Done')?.click();
    await settle();
    view.leave();
    await until(() => toasts().length === 1, 'It waits a last time');
    run();
    const again = failed.replace('repository', long);
    await until(() => says() === again, 'It fails again');
    await still();
    assert(says() === again, 'It stays');
    // It goes along to the next page, which has a box to write in at its foot.
    const foot = document.createElement('div'), bottom = () => toasts()[0].getBoundingClientRect().bottom, atFoot = bottom();
    foot.className = 'agt-compose';
    foot.style.cssText = 'position: fixed; left: 0; right: 0; bottom: 12px; height: 90px;';
    document.body.append(foot);
    await until(() => bottom() <= foot.getBoundingClientRect().top, 'There it stands above the box');
    foot.remove();
    await until(() => bottom() === atFoot, 'And at the foot again on the page after that');
    const words = document.createRange();
    words.selectNodeContents(element('.hold-toast__why', toasts()[0]));
    assert(Math.max(...[...words.getClientRects()].map(each => each.right)) <= element('.hold-toast__why + button', toasts()[0]).getBoundingClientRect().left, 'A long name breaks into lines, and none of its words lie under the buttons');
    element<HTMLButtonElement>('[aria-label="Close"]', toasts()[0], 'It can be closed').click();
    await until(() => toasts().length === 0, 'Closed, it goes');

    // A step asked for in My work waits for the window too, so its card shows that one and asks for no second.
    view.queue([QUEUE_CHANGES]);
    const CHANGES = QUEUE_CHANGES.item.title;
    const inMyWork = () => hold('work:pr:4023', { pending: 'Starting the fix', done: 'Fix started', icon: Wrench }, { pull: 'owner/repository#4023', verdict: CHANGES, itemKey: 'repository #4023', by: 'My work' },
      async () => { throw new Error('no connection'); });
    await until(() => view.host.querySelector(`.upfront-pick[aria-label="${CHANGES}"]`) !== null, 'Its card shows');
    inMyWork();
    await still();
    assert(acting(card(CHANGES)) === 'Starting the fix5sUndo' && buttonsOff(card(CHANGES)) && says() === '', `The card says it, and no toast: ${acting(card(CHANGES))} ${says()}`);
    await takeBack(card(CHANGES).querySelector<HTMLButtonElement>('.hold-undo'));
    assert(acting(card(CHANGES)) === null && run() === 0, 'Undo there takes it back');
    inMyWork();
    await settle();
    run();
    await until(() => card(CHANGES).querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Starting the fix”: no connection', 'And why it failed');
    await still();
    assert(says() === '', `Once: ${says()}`);
    window.bridge.fixAgendaItem = async () => { throw new Error('not saved'); };
    buttonIn(card(CHANGES), 'Try again')?.click();
    await settle();
    now += 1;
    run();
    await until(() => card(CHANGES).querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Starting the fix”: not saved', `A newer try says why it failed: ${card(CHANGES).querySelector('.home-fail p')?.textContent}`);
    inMyWork();
    await settle();
    assert(acting(card(CHANGES)) === 'Starting the fix5sUndo' && card(CHANGES).querySelector('.home-fail') === null, `Tried again in My work, it waits here too, and nothing offers a second one: ${card(CHANGES).querySelector('.home-fail')?.textContent}`);
    await takeBack(card(CHANGES).querySelector<HTMLButtonElement>('.hold-undo'));

    // Two fail while Home is away. Show it leads to the card it is about, also where that is not the newest failure.
    view.leave();
    view.queue([QUEUE_MERGE, QUEUE_MENTION]);
    view.leave();
    for (const [{ item }, why] of [[QUEUE_MENTION, new Stopped('The thread changed')], [QUEUE_MERGE, new Error('no connection')]] as const) {
      hold(`wait:${item.ref}`, { pending: 'Sending', done: 'Sent', icon: Wrench }, { verdict: item.title, itemKey: '', by: '' }, async () => { throw why; });
    }
    run();
    const older = () => toasts().find(each => buttonIn(each, 'Show it') !== undefined);
    await until(() => toasts().length === 2 && older() !== undefined, 'Both say so');
    buttonIn(element('.sh-toasts', document.body), 'Show it')?.click();
    view.redraw();
    await until(() => view.host.querySelector('.upfront-pick .home-fail') !== null, 'Home leads with a failure');
    assert(view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') === MENTION, `The one it was asked to show: ${view.host.querySelector('.upfront-pick')?.getAttribute('aria-label')}`);
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/** Two that waited on Home both fail, one right after the other. The first comes to the front with its reason and stays there, so a toast says the second. */
async function saysBothOfTwoFailures(): Promise<void> {
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, waiting: [QUEUE_MENTION, QUEUE_MERGE] });
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'Decide has a card');
  window.bridge = { ...window.bridge, gotItPick: async (ref: string) => {
    if (ref === QUEUE_MENTION.item.ref) throw new Error('no connection');
    await new Promise(resolve => setTimeout(resolve, 60));
    throw new Error('not saved');
  } } as unknown as Bridge;
  try {
    await until(() => view.host.querySelector('.upfront-pick') !== null, 'Decide has a card');
    buttonIn(card(), 'Dismiss')?.click();
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host).click();
    await settle();
    buttonIn(card(), 'Done')?.click();
    await settle();
    assert(timers.tick() === 2, 'Both run');
    await until(() => toasts().length === 1, 'A toast says one');
    assert(toasts()[0].textContent === 'Marking done failed · repository #4021not savedTry again' && card().querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Dismissing”: no connection',
      `Each is said once, and the first keeps its place: ${toasts()[0].textContent} | ${card().textContent}`);
  }
  finally { view.dispose(); timers.restore(); }
}

/**
 * A single answer is the one way forward the agent proposes: a filled row with nothing to pick, and Go ahead sends it after its hold. Words
 * of the user's own turn the button back into Send answer.
 */
async function goesAheadWithTheOneAnswer(): Promise<void> {
  const id = 'question:one-answer';
  const view = upFrontFixture({ id, results: { [id]: digestOf(id, { options: ['Keep it for one more release'] }) } });
  try {
    await settle();
    await settle();
    const shown = () => element<HTMLElement>(`.upfront .assistant-card[data-card="${id}"]`, view.host, 'Decide shows the question');
    assert(shown().querySelector('[role="radio"]') === null
      && shown().querySelector('.decision-proposal')?.textContent === 'Keep it for one more releaseThe one way forward Dev agent proposes.Proposed' && buttonIn(shown(), 'Go ahead')?.classList.contains('is-primary') === true && buttonIn(shown(), 'Send answer') === undefined,
      `One answer is a proposal to go ahead with: ${shown().textContent}`);
    const own = () => element<HTMLTextAreaElement>('textarea.own-answer', shown(), 'The question takes the user’s own words');
    changeInput(own(), 'Remove it now');
    await settle();
    assert(buttonIn(shown(), 'Send answer') !== undefined && buttonIn(shown(), 'Go ahead') === undefined && shown().querySelector('.decision-proposal') !== null,
      'Own words are sent in its place');
    changeInput(own(), '');
    await settle();
    buttonIn(shown(), 'Go ahead')?.click();
    await settle();
    assert(shown().querySelector('.slate-tl-decision-a')?.textContent === 'Keep it for one more release' && barNote(view.host) === 'Sending: Keep it for one more release'
      && view.words.length === 0, `Go ahead holds the proposed answer, and nothing is sent yet: ${barNote(view.host)}`);
    await takeBack(barUndo(view.host));
    assert(buttonIn(shown(), 'Go ahead') !== undefined && view.words.length === 0, 'Undo puts the proposal back and sends nothing');
  }
  finally { view.dispose(); }
}

/** A question also takes the user's own words: typing unpicks the answers, a pick clears the words, and Enter sends them after the hold. */
async function sendsTheUsersOwnWords(): Promise<void> {
  const clock = Date.now;
  const start = clock();
  let skipped = 0;
  Date.now = () => start + skipped;
  const timers = controlTimers(HOLD_MS);
  // Its own question: answering one for real leaves a receipt that later scenarios would see.
  const view = unifiedFixture('question:turn-own');
  const saved: string[] = [];
  window.bridge = { ...window.bridge, saveDecisionEvents: async events => { saved.push(...events.map(event => event.text)); } };
  const WORDS = 'Rename it and keep the old name for one release';
  try {
    await settle();
    await settle();
    const shown = () => element<HTMLElement>(`.upfront .assistant-card[data-card="${view.asked.id}"]`, view.host, 'Decide shows the question');
    const own = () => element<HTMLTextAreaElement>('textarea.own-answer', shown(), 'The question takes the user’s own words');
    const picked = () => shown().querySelectorAll('.slate-choice[aria-checked="true"]').length;
    changeInput(own(), WORDS);
    await settle();
    assert(picked() === 0 && buttonIn(shown(), 'Send answer') !== undefined, `Typing unpicks the answers, and the main button sends the words: ${shown().textContent}`);
    element<HTMLButtonElement>('.slate-choice', shown(), 'The question has its answers').click();
    await settle();
    assert(own().value === '' && picked() === 1 && buttonIn(shown(), 'Send answer') !== undefined, `A pick clears the words: ${own().value}`);
    changeInput(own(), WORDS);
    await settle();
    enter(own());
    await settle();
    // The decision ends the activity, after earlier ones the history keeps.
    const decided = [...shown().querySelectorAll('.slate-tl-decision-a')].at(-1)?.textContent;
    assert(decided === WORDS && shown().querySelector('textarea.own-answer') === null && view.words.length === 0,
      `Enter holds the words like a pick, shown as what the user answered: ${decided}`);
    skipped = HOLD_MS;
    assert(timers.tick() > 0, 'The words wait out their hold');
    await until(() => view.words.length === 1, 'The words go to the task');
    assert(view.words[0][1] === WORDS, `It sends what the user wrote: ${JSON.stringify(view.words)}`);
    await until(() => saved.includes(`${view.asked.message} ${WORDS}`) && view.host.querySelector('.upfront-pick') !== null, 'The answer is saved and the mention stays on the same card');
    assert(view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count')?.textContent === '1' && view.host.querySelector('.is-decision') === null,
      'Only the unanswered mention remains');
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/**
 * A step that starts an agent takes the user's words in the card's one-line field: the fix's task gets them after what it is asked to fix.
 */
async function sendsWordsWithAStep(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const view = upFrontFixture({ question: false, waiting: [QUEUE_CHANGES] });
  const fixed: unknown[][] = [];
  window.bridge = { ...window.bridge, fixAgendaItem: async (...args: unknown[]) => { fixed.push(args); return AGENDA; } } as unknown as Bridge;
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'Decide shows a card');
  const field = () => element<HTMLTextAreaElement>('.decision-answer .answer-field textarea', card(), 'The card takes words for its step');
  const run = async (label: string) => {
    buttonIn(card(), label)?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, `${label} runs after its hold`);
  };
  try {
    await settle();
    await settle();
    assert(card().getAttribute('aria-label') === QUEUE_CHANGES.item.title, 'The user’s own change comes first');
    assert(card().querySelector('.decision-card__yours') !== null && field().placeholder === 'Anything #4023’s task should know? (optional)',
      `The user’s own pull request has its you-mark, and Fix it takes words for its task: ${field().placeholder}`);
    // Near the window's end the button to the card's buttons lies over the card. It leaves the field alone once someone writes there, and the page keeps both in sight.
    view.host.className = 'home-main is-window';
    Object.assign(view.host.style, { boxSizing: 'border-box', height: `${innerHeight}px`, overflowY: 'auto' });
    view.host.style.paddingTop = `${parseFloat(getComputedStyle(view.host).paddingTop) + innerHeight - 70 - field().getBoundingClientRect().bottom}px`;
    await until(() => card().querySelector('.decision-jump button')?.checkVisibility() === true, 'The buttons are out of sight');
    field().focus();
    assert(card().querySelector('.decision-jump button')?.checkVisibility() === false, 'Nothing lies over what is written');
    document.execCommand('insertText', false, 'Keep the old tag order');
    const composer = element<HTMLElement>('.assistant-home', view.host, 'Home has its composer').getBoundingClientRect();
    const buttons = () => element('.assistant-actions', card(), 'The card has its buttons').getBoundingClientRect().bottom;
    await until(() => buttons() <= composer.top, `Its buttons came up with it: ${buttons()} of ${composer.top}`);
    assert(field().value === 'Keep the old tag order', `The words are in: ${field().value}`);
    view.host.removeAttribute('class');
    view.host.removeAttribute('style');
    await run('Fix it');
    await until(() => fixed.length === 1, 'The fix starts');
    assert(JSON.stringify(fixed[0]) === JSON.stringify([QUEUE_CHANGES.item.ref, 'Keep the old tag order']), `The fix's task gets the words: ${JSON.stringify(fixed[0])}`);
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/** Updates as long as real ones: an approval, a review comment that asks for the user, and older comments. */
function updateRows(now: number): AttentionItem[] {
  const at = (ago: number) => new Date(now - ago).toISOString();
  const pull = (number: number, extra: Partial<PullRequestDto>) => ({ id: number, repo: 'owner/repository', number, title: `Pull request ${number}`, author: 'sam', state: 'open',
    draft: false, mergeable: true, reviewDecision: null, updatedAt: at(60_000), labels: [], reviewedAt: at(86_400_000), ...extra }) as unknown as PullRequestDto;
  const said = (event: string, actor: string, ago: number, more: Record<string, unknown> = {}) => ({ event, actor, timestamp: at(ago), state: null, label: null,
    requestedReviewer: null, excerpt: null, path: null, line: null, ...more });
  const row = (number: number, title: string, kind: AttentionItem['kind'], extra: Partial<PullRequestDto>): AttentionItem => ({ key: `pr:${number}`, type: 'pr', kind,
    repo: 'owner/repository', number, title, author: 'sam', authorAvatarUrl: null, createdAt: null, updatedAt: at(60_000), labels: [], body: '', commentCount: 0,
    workspaceId: 'ws1', pr: pull(number, { title, ...extra }) });
  return [
    row(41, 'Read the end of the table log in parallel', 'updated', { latestActivity: said('reviewed', 'sam', 3_600_000, { state: 'APPROVED' }) }),
    row(42, 'Add safety checks before old files are removed', 'review', { latestActivity: said('review_thread', 'maya', 2 * 3_600_000,
      { excerpt: 'The check now runs before the file list is read, so a slow list can no longer hide an error.', path: 'core/cleanup/CleanupJob.java', line: 52 }) }),
    ...[43, 44, 45, 46, 47].map(number => row(number, `Older change ${number}`, 'updated', { latestActivity: said('commented', 'priya', (number - 40) * 3_600_000) })),
  ];
}

/**
 * Updates takes Needs attention's place: what asks something of the user first, each with its title before who did or said what, Show older
 * for more, Approved by me folded under them, and each one's menu. Mark as read clears one,
 * Mark all read all of them, and Snooze puts one off, once its hold ends. Until then a row keeps its place, dimmed with Undo, and longer while a
 * hand is at work in the list, so no press lands on an update that came up under it.
 */
async function listsUpdates(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  // Pull requests the user approved, which wait to merge, fold under the updates as Approved by me.
  const approvedRows = updateRows(now).slice(2, 6).map((item, index): AttentionItem => ({ ...item, key: `pr:${51 + index}`, number: 51 + index, title: `Approved change ${51 + index}`,
    pr: item.pr === undefined || item.pr === null ? item.pr : { ...item.pr, number: 51 + index, handledAction: 'APPROVED', ciStatus: 'PASSING' } }));
  const attention = [...updateRows(now), ...approvedRows];
  window.localStorage.setItem('shifting.attention.looked.home', String(now - 30 * 86_400_000));
  const base = window.bridge;
  askBridge();
  window.bridge = { ...window.bridge, ...STORED_ROWS } as unknown as Bridge;
  const view = upFrontFixture({ question: false, attention, login: 'alex' });
  try {
    await settle();
    await settle();
    assert(view.host.querySelector('.upfront__tab.is-updates') !== null, 'The window draws its tabs');
    const tabs = [...view.host.querySelectorAll('.upfront__tab')].map(tab => tab.textContent?.replace(/\d.*$/, ''));
    assert(JSON.stringify(tabs) === '["Decide","Today","Updates","Week"]', `Updates sits between Today and Week: ${JSON.stringify(tabs)}`);
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host, 'The window has an Updates tab').click();
    await settle();
    const card = element<HTMLElement>('.home-updates', view.host, 'Updates shows');
    assert(card.querySelector('.home-updates__since')?.textContent === 'Since your last visit', 'It says what it lists');
    const listed = () => [...card.querySelectorAll<HTMLElement>('.home-updates__row:not([data-leaving])')];
    const titleOf = (each: HTMLElement) => each.querySelector('.home-updates__title')?.textContent;
    const [lead] = listed();
    assert(titleOf(lead) === 'Add safety checks before old files are removed' && lead.querySelector('.item-key')?.textContent === 'repository #42'
      && lead.querySelector('.home-updates__who')?.textContent?.startsWith('maya The check now runs before') === true && lead.querySelector('[aria-label="New since your last visit"]') !== null,
      `What asks something of the user comes first: its title and key, then who said what: ${lead.textContent}`);
    /** The others, which follow it. */
    const rows = () => listed().slice(1);
    const texts = () => rows().map(titleOf);
    assert(texts().length === 4 && texts()[0] === 'Read the end of the table log in parallel' && rows()[0].querySelector('.home-updates__who')?.textContent === 'sam approved these changes',
      `Four more follow, every one begins with its title: ${JSON.stringify(texts())}`);
    // A row opens in place, to what was said and Open; it folds again the same way.
    const [row] = rows();
    element<HTMLButtonElement>('.home-updates__row-text', row, 'The row opens').click();
    await settle();
    assert(row.querySelector('.home-updates__opened') !== null && buttonIn(row, 'Open') !== undefined
      && row.querySelector('.item-key')?.textContent?.endsWith('#') === false && card.querySelector('.home-head [class*="upfront-button"]')?.textContent === 'Mark all read',
      `It opens in place, and Mark all read sits in the card's head: ${row.textContent}`);
    element<HTMLButtonElement>('.home-updates__row-text', row, 'The row folds').click();
    await settle();
    assert(row.querySelector('.home-updates__opened') === null, 'It folds again');
    // The hand that presses it is in the list, which holds still for everything but this.
    buttonIn(card, 'Show older')?.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    buttonIn(card, 'Show older')?.click();
    await settle();
    assert(texts().length === 6 && buttonIn(card, 'Show older') === undefined, `Show older shows the rest: ${texts().length}`);
    const middle = element<HTMLElement>('.home-updates__body', card, 'Updates has its middle');
    assert(middle.scrollWidth <= middle.clientWidth, 'Nothing in it runs sideways');
    // Opened, Approved by me shows every row: the card grows with them, with no scroll of its own.
    const before = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect().height;
    element<HTMLButtonElement>('.home-updates__approved', card, 'Approved by me folds under the updates').click();
    await settle();
    const list = element<HTMLElement>('[aria-label="Approved by me, waiting to merge"]', card, 'Approved by me opens');
    const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
    assert(list.querySelectorAll('.item-row').length === 4 && list.clientHeight >= list.scrollHeight - 1 && list.clientHeight > 100
      && middle.scrollHeight <= middle.clientHeight + 1 && frame.height > before,
      `Approved by me shows its rows, and the card grows with them: ${list.clientHeight}/${list.scrollHeight} ${middle.scrollHeight}/${middle.clientHeight} ${Math.round(before)}→${Math.round(frame.height)}`);
    element<HTMLButtonElement>('.home-updates__approved', card, 'Approved by me folds under the updates').click();
    await settle();
    element<HTMLButtonElement>('[aria-label="More for this update"]', rows()[0], 'Each update has its menu').click();
    await settle();
    const offered = [...document.querySelectorAll('.atn-menu .slate-menu__label')].map(each => each.textContent);
    assert(JSON.stringify(offered) === '["Pin to the sidebar","Snooze for an hour","Snooze until tomorrow","Snooze until next Monday"]',
      `It pins and snoozes, as Needs attention's rows did; a pull request offers no Start: ${JSON.stringify(offered)}`);
    const marked = () => rows().filter(each => each.matches('.is-marked')).map(titleOf);
    const undoIn = (at: number) => rows()[at].querySelector<HTMLButtonElement>('[aria-label="Undo"]');
    const markIn = (at: number) => element<HTMLButtonElement>('[aria-label="Mark as read"]', rows()[at], 'Each update can be marked read');
    const note = () => `${barNote(view.host)} ${view.host.querySelector('.upfront__note .hold-sign__item')?.textContent ?? ''}`.trim();
    const all = texts();
    [...document.querySelectorAll<HTMLButtonElement>('.atn-menu .slate-menu__item')][1].click();
    await settle();
    assert(JSON.stringify([texts(), marked()]) === JSON.stringify([all, [all[0]]]) && undoIn(0) !== null && note() === 'Snoozing for an hour repository #41' && loadHandled()['pr:41'] === undefined,
      `One that is snoozed keeps its place, dimmed with Undo, and nothing is saved yet: ${JSON.stringify(marked())} ${note()}`);
    await takeBack(undoIn(0));
    assert(marked().length === 0 && timers.tick() === 0, `Undo in the row takes it back: ${JSON.stringify(marked())}`);

    // The second press of a double click means the same update, and the rows below never move up under it.
    const place = markIn(1).getBoundingClientRect().top;
    markIn(0).click();
    await settle();
    undoIn(0)?.click();
    await settle();
    markIn(1).click();
    await settle();
    assert(JSON.stringify([texts(), marked()]) === JSON.stringify([all, all.slice(0, 2)]) && undoIn(1)?.getBoundingClientRect().top === place && note() === 'Marking as read repository #43',
      `Both wait in their places, and the note names the newest: ${JSON.stringify(marked())} ${note()}`);
    rows()[2].dispatchEvent(new PointerEvent('pointermove', { bubbles: true }));
    now += HOLD_MS;
    assert(timers.tick() === 2, 'Both holds run');
    await settle();
    assert(JSON.stringify([texts(), marked()]) === JSON.stringify([all, all.slice(0, 2)]) && undoIn(0) === null && loadHandled()['pr:41'] !== undefined,
      `Read by now, they stay under the hand that works in the list: ${JSON.stringify(marked())}`);
    rows()[2].dispatchEvent(new PointerEvent('pointerout', { bubbles: true, relatedTarget: document.body }));
    await until(() => JSON.stringify(texts()) === JSON.stringify(all.slice(2)), 'Once it has left, they go');

    window.bridge = { ...window.bridge, changeAttentionMarks: async () => { throw new Error('no connection'); } };
    markIn(0).click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() === 1, 'One more runs');
    await until(() => toasts()[0]?.textContent === 'Marking as read failed · repository #44no connectionTry again', 'One that could not be saved says why');
    assert(marked().length === 0 && markIn(0) !== null && JSON.stringify(texts()) === JSON.stringify(all.slice(2)), `And its row is as it was: ${JSON.stringify(texts())}`);
    element<HTMLButtonElement>('[aria-label="Close"]', toasts()[0]).click();
    window.bridge = { ...window.bridge, changeAttentionMarks: async () => {} };

    buttonIn(card, 'Mark all read')?.click();
    await settle();
    const head = () => card.querySelector('.home-head .card-acting')?.textContent;
    assert(head() === 'Marking 5 as read5sUndo' && note() === 'Marking 5 as read' && marked().length === 4 && listed()[0].matches('.is-marked') && undoIn(0) === null,
      `Mark all read dims them all, with one Undo in the head: ${head()} ${marked().length}`);
    await takeBack(barUndo(view.host));
    assert(view.host.querySelector('.upfront__tab.is-updates')?.getAttribute('aria-selected') === 'true' && marked().length === 0 && texts().length === 4 && buttonIn(card, 'Mark all read') !== undefined,
      `Undo beside the tabs takes that back too, and Updates stays: ${marked().length}`);
    buttonIn(card, 'Mark all read')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The hold runs after its Undo window');
    await until(() => listed().length === 0 && card.textContent?.includes('No updates right now.') === true, 'Once it runs, they are gone');
  }
  finally {
    view.dispose();
    window.bridge = base;
    timers.restore();
    Date.now = clock;
    saveHandled({});
    window.localStorage.removeItem('shifting.attention.looked.home');
  }
}

/** One queue item of each kind, with what the app stored on its pull request. */
function storedQueue(): { fixture: Parameters<typeof upFrontFixture>[0] & { waiting: WaitingDto[] }; reads: Partial<Bridge> } {
  const own = (number: number, title: string, extra: Partial<WaitingDto['item']>, rest: Partial<WaitingDto>): WaitingDto => ({ ...QUEUE_MERGE, ...rest,
    item: { ...QUEUE_MERGE.item, ref: `pr:owner/repository#${number}`, title, target: { ...QUEUE_MERGE.item.target, number }, ...extra } });
  const pull = (number: number, extra: Partial<PullRequestDto>) => ({ id: number, repo: 'owner/repository', number, title: '', author: 'you', state: 'open', draft: false, additions: 612,
    deletions: 88, mergeable: true, reviewDecision: 'APPROVED', ciStatus: 'PASSING', createdAt: '2026-10-12T07:00:00Z', updatedAt: '2026-10-16T07:00:00Z', labels: [], ...extra }) as unknown as PullRequestDto;
  const row = (number: number, extra: Partial<PullRequestDto>): AttentionItem => ({ key: `pr:${number}`, type: 'pr', kind: 'updated', repo: 'Owner/Repository', number, title: '', author: 'you',
    authorAvatarUrl: null, createdAt: null, updatedAt: '2026-10-16T07:00:00Z', labels: [], pr: pull(number, extra) }) as unknown as AttentionItem;
  const { number: mentioned } = QUEUE_MENTION.item.target;
  const { number: changed } = QUEUE_CHANGES.item.target;
  const said = (actor: string, excerpt: string, path: string | null) => ({ event: 'commented', actor, timestamp: '2026-10-16T07:00:00Z', state: null, label: null,
    requestedReviewer: null, excerpt, path, line: path === null ? null : 88 });
  return { fixture: { question: false, waiting: [QUEUE_REVIEW, QUEUE_MENTION, QUEUE_CHANGES, QUEUE_MERGE,
    own(7101, 'Expire catalog entries after their last read', { action: 'rerun' }, { checks: 'failing', fixable: true })],
    reads: { [QUEUE_MENTION.item.ref]: MENTION_READ },
    attention: [row(mentioned ?? 0, { latestActivity: said('sam', 'Should the cache be shared?', 'core/cache/TagCache.java') }),
      row(changed ?? 0, { latestActivity: said('riley', 'Please add a test for an empty tag list.', null) }),
      row(7101, { failingChecks: ['catalog-tests', 'catalog-tests-slow'], commitsSinceReview: [{ sha: '3f9c2e1aa0', message: 'Count from the last read', actor: 'you', committedAt: '2026-10-16T06:00:00Z' }] })] },
    reads: { findStoredPullRequest: async (_repo: string, number: number) => pull(number, {}),
      findStoredPullRequestDescription: async () => ({ body: 'Why this change is needed.', changedFiles: 14, commits: 2 }),
      onPullRequestsSynced: () => () => {} } as unknown as Partial<Bridge> };
}

/**
 * Each kind of queue card shows its own facts, all of them stored. Reading a pull request's detail would mark it viewed, and could ask
 * GitHub, so going through every card reads none. A review request counts its commits and comments and says how its checks went, with
 * no fold for the comments themselves. A pull request at the head of Today reads the same stored facts.
 */
async function fillsItsCardsFromStoredFacts(): Promise<void> {
  const { fixture, reads } = storedQueue();
  const read: string[] = [];
  const base = window.bridge;
  const never = (name: string) => async () => { read.push(name); throw new Error(`${name} must not fill a card`); };
  // A review that only started threads says nothing of its own, so it is not counted.
  const comments: StoredThread[] = [
    { actor: 'riley', eventType: 'commented', timestamp: '2026-10-15T09:00:00Z', body: 'Rebased on main.', remoteId: 1, payload: EMPTY_TIMELINE_PAYLOAD },
    { actor: 'sam', eventType: 'reviewed', timestamp: '2026-10-14T08:00:00Z', body: null, remoteId: 2, payload: { ...EMPTY_TIMELINE_PAYLOAD, state: 'COMMENTED' } },
  ];
  window.bridge = { ...base, ...reads, findStoredActivity: async () => comments,
    fetchPullRequestDetailByRef: never('fetchPullRequestDetailByRef'), refreshPullRequestDetailByRef: never('refreshPullRequestDetailByRef') } as unknown as Bridge;
  const commentsFold = (card: HTMLElement) => [...card.querySelectorAll('.home-fold__row')].some(row => row.textContent?.startsWith('Comments'));
  let view = upFrontFixture(fixture);
  const seen = new Map<string, string>();
  try {
    await settle();
    await settle();
    // A card names its kind by its icon alone, so its title says which it is.
    const kinds = new Map([[QUEUE_REVIEW.item.title, 'Review request'], [QUEUE_MENTION.item.title, 'Reply'], [QUEUE_CHANGES.item.title, 'Changes requested'],
      [QUEUE_MERGE.item.title, 'Ready to merge'], ['Expire catalog entries after their last read', 'Check failed']]);
    const line = (card: HTMLElement) => card.querySelector('.decision-card__facts')?.textContent ?? '';
    for (let at = 0; at < 5; at += 1) {
      await settle();
      const card = element<HTMLElement>('.upfront-pick', view.host, 'Decide shows a card');
      const kind = kinds.get(card.getAttribute('aria-label') ?? '') ?? '';
      if (kind === 'Review request') {
        const opened = () => card.querySelector('.opened-size')?.closest('.slate-tl-item')?.textContent ?? '';
        await until(() => opened().includes('2 commits, 14 files changed') && opened().includes('Why this change is needed.'), `The first event holds the size and the description: ${opened()}`);
        assert(line(card).includes('+612−88') && !line(card).includes('files') && line(card).includes('Checks pass') && !commentsFold(card),
          `Its facts line says its lines and how the checks went, with no Comments fold: ${line(card)}`);
      }
      if (kind === 'Ready to merge') await until(() => card.textContent?.includes('No conflicts') === true, 'The stored merge facts arrive');
      seen.set(kind, card.textContent ?? '');
      const dismiss = buttonIn(card, 'Dismiss');
      const { reason } = [QUEUE_REVIEW, QUEUE_MENTION, QUEUE_CHANGES].find(each => each.item.title === card.getAttribute('aria-label'))?.item ?? { reason: null };
      // A review's own answers fill its row, so its Dismiss is behind the menu.
      assert((dismiss !== undefined) === (reason === 'asked' && kind !== 'Review request'), `Only a card that can come back offers Dismiss: ${kind} ${reason} ${dismiss?.title}`);
      assert(card.querySelector('[aria-label="More"]') !== null, `${kind} keeps Not interested behind its menu`);
      element<HTMLButtonElement>('.upfront__bar [aria-label="Next card"]', view.host, 'The window steps on').click();
    }
    const has = (kind: string, ...parts: string[]) => {
      const text = seen.get(kind);
      assert(text !== undefined && parts.every(part => text.includes(part)), `${kind} shows ${parts.join(', ')}: ${text ?? [...seen.keys()].join(', ')}`);
    };
    has('Review request', '+612', '−88', '14 files changed', 'Why this change is needed.', 'riley asked for your review');
    has('Reply', 'core/cache/TagCache.javaline 88', 'Should the cache be shared?', 'Drafted');
    has('Changes requested', 'riley', 'Please add a test for an empty tag list.');
    has('Check failed', 'catalog-testsShow the log', 'catalog-tests-slowShow the log');
    has('Ready to merge', 'Approved', 'No conflicts');
    assert(read.length === 0, `Going through the cards reads no pull request's detail: ${read.join(', ')}`);
    view.dispose();
    view = upFrontFixture({ question: false, items: [AGENDA.items[1]] });
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    const head = () => element<HTMLElement>('.home-today', view.host, 'Today shows its head pick');
    const folds = () => [...head().querySelectorAll('.home-fold__row')].map(row => row.textContent).join(' | ');
    await until(() => folds().includes('Description5 words') && folds().includes('Activityriley commented'), `Today's pick folds its long parts, and says the newest event: ${folds()}`);
    assert(line(head()).includes('+612−88') && line(head()).includes('Checks pass') && !commentsFold(head()), `Its facts line reads as Decide's: ${line(head())}`);
  }
  finally { view.dispose(); window.bridge = base; }
}

async function keepsRuleReceiptsSeparateFromCompletion(): Promise<void> {
  const result = report('rule-result', 'RESULT_READY', 'finished:rule-turn', 'Changes ready for review', 'task-rule');
  const permission = report('allowed', 'PROGRESS', 'approval:auto', 'Network request', 'task-rule');
  if (result.report === null || permission.report === null) throw new Error('Reports are required');
  result.report.sourceTurnId = 'source-turn-id';
  result.report.target.repo = 'owner/project';
  result.report.assessment = 'The focused tests passed. The pull request still needs review.';
  result.report.evidence = ['task:task-rule', 'turn:rule-turn'];
  result.report.ruleActions = [1, 2, 3].map(number => ({ ruleId: 'network', ruleName: 'Build access', ruleVersion: 2, outcome: 'ALLOWED', detail: `Request ${number} to packages.example.test` }));
  permission.report.outcome = 'ALLOWED';
  const completed = report('completed', 'COMPLETED', 'work:done', 'Pull request merged', 'done-task');
  const view = mount({ ...VIEW, assessing: 2, items: [VIEW.items[0], permission, result, completed] }, 0, []);
  try {
    await settle();
    enter(type(view.host, 'How is the work going?'));
    await settle();
    const talk = element<HTMLElement>('.assistant-talk', view.host, 'The conversation shows');
    const ready = [...talk.querySelectorAll<HTMLElement>('.assistant-card')].find(card => card.querySelector('.assistant-card__verdict')?.textContent === 'Changes ready for review');
    assert(ready !== undefined && ready.textContent?.includes('The focused tests passed.') && ready.querySelector('.assistant-state')?.textContent !== 'Done',
      'The result keeps its card without a notice, and assessment does not turn a finished turn into completed work');
    assert(ready.querySelector('.assistant-card__source')?.textContent === 'owner/project', 'The card says where it comes from without execution identifiers');
    assert([...talk.querySelectorAll('.assistant-state')].filter(state => state.textContent === 'Done').length === 1, 'Only verified completed work reads as done');
    assert(talk.querySelector('[data-card^="approval:"]') === null && talk.querySelectorAll('.assistant-actions .is-primary').length === 0,
      'A rule-resolved permission asks nothing again; the rule receipt stays with the result');
    const details = element<HTMLDetailsElement>('.assistant-rule-receipt', ready, 'Rule actions are retained');
    assert(!details.open && details.querySelector('summary')?.textContent?.includes('Allowed 3 requests under Build access'), 'Rule actions collapse to a factual count and attribution');
    const activity = details.parentElement?.closest('details');
    if (activity instanceof HTMLDetailsElement) activity.querySelector('summary')?.click();
    details.querySelector('summary')?.click();
    await settle();
    assert(details.open && details.querySelectorAll('li').length === 3, 'Every actual request can be inspected');
    assert(view.host.querySelector('.assistant-waiting-line')?.textContent?.includes('Reviewing 2 results in the background'), 'Background assessment is visible');
    type(view.host, 'What else needs me?');
    await settle();
    assert(view.host.querySelector('.ask-bar__panel .agt-compose button[aria-label="Send the follow-up"]') !== null, 'Background assessment does not queue the follow-up');
  }
  finally { view.dispose(); }
}

async function sendsRulesToTheAssistant(): Promise<void> {
  window.location.hash = '';
  const view = mount(VIEW, 0, []);
  try {
    await settle();
    enter(type(view.host, '@rules mostly my reviews'));
    await settle();
    assert(view.calls.sent.length === 1 && view.calls.sent[0][1] === '@rules mostly my reviews' && window.location.hash === '',
      'The command and the words after it go to the Assistant, which writes the rules');
  }
  finally { view.dispose(); }
}

// Real-length titles and areas, so the cards keep their layout at the panel's width.
/** The pull request that earned the Regular level and the story, as the backend names it and says where it opens. */
const EARNED_BY = { title: 'Evict stale snapshot entries', target: { kind: 'PULL' as const, workspaceId: 'ws1', repo: 'owner/repository', number: 31377, id: '31377',
  connectionId: null, cloudId: null } };

const MEDALS: MedalsDto = {
  medals: [
    { kind: 'regular', earned: [{ area: 'owner/repository:plugin/storage-and-manifests', at: '2026-11-13T10:00:00Z', subject: 'owner/repository#31377', ...EARNED_BY }] },
    { kind: 'story', earned: [{ area: 'owner/repository:plugin/storage-and-manifests', at: '2026-11-13T10:00:00Z', subject: 'owner/repository#31377', ...EARNED_BY }] },
    { kind: 'first', earned: [{ area: 'owner/repository:core/planner', at: '2026-06-15T10:00:00Z', subject: 'owner/repository#1', title: null, target: null },
      { area: 'owner/repository:plugin/storage-and-manifests', at: '2026-07-06T10:00:00Z', subject: 'owner/repository#3', title: 'Read manifests in parallel',
        target: { kind: 'ISSUE', workspaceId: 'ws1', repo: 'owner/repository', number: 3, id: null, connectionId: null, cloudId: null } }] },
  ],
  seen: '2026-11-12T00:00:00Z',
  stories: {},
};

/** Half a year of merged work: the user's own in one repository, reviews in both. */
const GROWTH: GrowthDto = (() => {
  const weeks = Array.from({ length: 22 }, (_, index) => new Date(Date.UTC(2026, 4, 11 + 7 * index)).toISOString().slice(0, 10));
  const item = (own: boolean, repository: string, week: string, number: number): GrowthDto['items'][number] => ({ own, at: `${week}T12:00:00Z`, subject: `${repository}#${number}`, repository,
    title: LONG_TITLE, author: own ? null : 'someone-with-a-long-name', comments: number % 7, additions: 1240, deletions: 310 });
  return {
    weeks,
    areas: [{ key: 'owner/repository:plugin/storage-and-manifests', level: 'regular' }, { key: `${LONG_REPO}:core/planner/iterative/rule`, level: 'contributor' }],
    items: weeks.flatMap((week, at) => [...Array.from({ length: at % 4 }, (_, index) => item(true, 'owner/repository', week, 100 * at + index)), item(false, LONG_REPO, week, 100 * at + 50)]),
  };
})();

/** What the Week tab reads: a change in each state and an issue, under names as long as real ones. */
const WEEK_READS: Partial<Bridge> = {
  getCalendarDays: async () => ({ today: '2026-10-09', days: [{ day: '2026-10-08', old: false, events: [], recap: null, commits: 1402, commitsIn: { [LONG_REPO]: 1388, 'owner/repository': 14 }, tasksStarted: 0,
    finished: (['merged', 'opened', 'approved'] as const).map((kind, at) => ({ kind, title: LONG_TITLE, subject: `${LONG_REPO}#${31377 + at}`, repository: LONG_REPO, workspaceId: 'ws1',
      author: kind === 'approved' ? 'someone-with-a-long-name' : 'you', additions: 1240, deletions: 310, comments: 34, changedLines: null, agent: null, minutes: null, at: '2026-10-08T10:00:00Z' })) }] }),
  fetchAuthoredIssues: async () => [{ repo: 'owner/repository', number: 41, title: LONG_TITLE, htmlUrl: '', labels: [], assignees: [], commentCount: 3, createdAt: '2026-10-08T12:00:00Z',
    updatedAt: '2026-10-08T12:00:00Z' }],
  getGrowth: async () => GROWTH, getMedals: async () => MEDALS, seeMedals: async () => MEDALS,
};

/** The moment new medals arrive, as Home draws it. */
function MedalHome() {
  const { medals, see } = useMedals();
  return <>{useMedalMoment(medals, see, () => {}).node}</>;
}

/** New medals open a moment that says what earned them, and Ack acknowledges them once and closes it. */
async function landsNewMedals(): Promise<void> {
  let seen = MEDALS.seen;
  let acknowledged = 0;
  window.bridge = {
    getMedals: async () => ({ ...MEDALS, seen }),
    seeMedals: async () => { acknowledged++; seen = new Date().toISOString(); return { ...MEDALS, seen }; },
  } as unknown as Bridge;
  const { root, dispose } = createFixtureRoot();
  try {
    flushSync(() => root.render(<MedalHome />));
    await settle();
    assert(document.querySelector('.medal-moment') !== null, 'New medals open the moment');
    const why = document.querySelector<HTMLButtonElement>('button.medal-moment__why');
    assert(why?.textContent === 'Earned by #31377 Evict stale snapshot entries', `The moment says what earned the medal: ${why?.textContent}`);
    buttonIn(document.querySelector('.medal-moment'), 'Ack')?.click();
    await until(() => document.querySelector('.medal-moment') === null, 'Ack closes the moment');
    assert(acknowledged === 1, `Ack acknowledges once: ${acknowledged}`);
  }
  finally { dispose(); }
}

/** Home's Week and Growth are one card with a switch: a number lists what it counts, and a medal's pop-up opens Growth on that medal. */
async function switchesWeekToGrowth(): Promise<void> {
  let refuse = true;
  const { getCalendarDays } = WEEK_READS;
  forgetCached('seed:week:');
  const view = mount(VIEW, 0, [], [], undefined, undefined, { ...WEEK_READS, getCalendarDays: async (...args) => {
    if (refuse || getCalendarDays === undefined) throw new Error('The helper on this Mac did not answer.');
    return getCalendarDays(...args);
  } });
  const home = createFixtureRoot('main');
  home.host.className = 'home-main';
  const today: TodayAgenda = { agenda: { ...AGENDA, items: [], waiting: [] }, unread: null, mark: async () => {}, gotIt: async () => {}, start: async () => {}, hold: async () => {}, reload: async () => {} };
  const tab = (name: string) => [...home.host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.startsWith(name));
  const show = (name: string) => buttonIn(home.host.querySelector('.home-week [role="radiogroup"]'), name)?.click();
  const side = () => home.host.querySelector('.home-week__side')?.getAttribute('aria-label') ?? null;
  const works = () => home.host.querySelectorAll('.home-week__side .home-week__work').length;
  try {
    flushSync(() => home.root.render(<AskProvider enabled viewer={null}><div className="mw-home">
      <UpFront notices={[]} today={today} recap={{ day: null, week: { from: '2026-10-05', to: '2026-10-09' }, stories: {} }} rate={() => {}} work={[]} />
    </div></AskProvider>));
    await settle();
    tab('Week')?.click();
    const unread = () => home.host.querySelector('.home-week .slate-state')?.textContent ?? null;
    await until(() => unread() === 'Couldn’t load your weekThe helper on this Mac did not answer.Try again', `A week that could not be read says why: ${home.host.querySelector('.home-week')?.textContent}`);
    refuse = false;
    buttonIn(home.host.querySelector('.home-week'), 'Try again')?.click();
    await until(() => unread() === null && home.host.querySelectorAll('.home-week__cell').length === 4, 'Week counts one of each kind');
    assert(side() === 'Your most talked-about work' && works() === 3, `Beside it, the user's own work: ${side()} ${works()}`);
    const cell = element<HTMLButtonElement>('.home-week__cell[aria-label^="1 reviewed"]', home.host, 'The review is counted');
    cell.click();
    await until(() => cell.getAttribute('aria-pressed') === 'true' && side() === 'Reviewed in distributed-query-engine' && works() === 1, 'A number lists what it counts');
    cell.click();
    await until(() => side() === 'Your most talked-about work', 'Picked again, it lets go');
    show('Growth');
    await until(() => home.host.querySelectorAll('.home-week__square').length === 2 * GROWTH.weeks.length && home.host.querySelector('.medals') !== null, 'Growth takes the week’s place, medals under it');
    element<HTMLButtonElement>('.home-week__repo', home.host, 'A repository leads its row').click();
    await until(() => side() === 'repository' && works() === 3, 'A repository lists its work');
    [...home.host.querySelectorAll<HTMLButtonElement>('.home-week__side .home-week__link')].at(-1)?.click();
    await until(() => works() === 15, 'More of it is a click away');
    show('Week');
    await until(() => home.host.querySelector('.home-week__table') !== null && side() === 'Your most talked-about work', 'Week comes back with nothing picked');
    tab('Decide')?.click();
    await settle();
    showGrowth('regular');
    await until(() => home.host.querySelector('.medal-open__name')?.textContent === 'Regular', 'A medal’s pop-up opens Growth on that medal, in Week');
  }
  finally {
    home.dispose();
    view.dispose();
  }
}

/** Updates ends with what was finished in the last day, counted while folded and listed when opened; with nothing finished it shows nothing. */
async function foldsFinishedIntoUpdates(): Promise<void> {
  const view = mount();
  const home = createFixtureRoot('main');
  home.host.className = 'home-main';
  const done = { ...AGENDA.items[0], status: 'done' as const, doneAt: new Date().toISOString(), doneText: 'Done' };
  const today = (items: AgendaItemDto[]): TodayAgenda => ({ agenda: { ...AGENDA, items, waiting: [] }, unread: null, mark: async () => {}, gotIt: async () => {}, start: async () => {},
    hold: async () => {}, reload: async () => {} });
  const render = (items: AgendaItemDto[]) => flushSync(() => home.root.render(<AskProvider enabled viewer={null}><div className="mw-home">
    <UpFront notices={[]} today={today(items)} recap={null} rate={() => {}} work={[]} />
  </div></AskProvider>));
  const fold = () => home.host.querySelector<HTMLButtonElement>('button.home-updates__finished');
  try {
    render([AGENDA.items[1]]);
    await settle();
    [...home.host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.startsWith('Updates'))?.click();
    await until(() => home.host.querySelector('.home-updates') !== null, 'Updates shows');
    assert(fold() === null, 'With nothing finished, Updates has no Finished fold');
    render([done, AGENDA.items[1]]);
    await until(() => fold()?.textContent === 'Finished1', `Finished counts what was finished while folded: ${fold()?.textContent}`);
    assert(fold()?.getAttribute('aria-expanded') === 'false' && home.host.querySelector('.home-updates .home-updates__finished-list') === null, 'It starts folded');
    fold()?.click();
    await until(() => home.host.querySelector('.home-updates .home-updates__finished-list')?.textContent?.includes('Expose snapshot id in metadata') === true,
      'Opened, it lists today’s work the user handled');
  }
  finally {
    home.dispose();
    view.dispose();
  }
}

/** Main's side of adding files: each pick gives a picture and a log, and `gone` has the ids it was told to let go of. */
function addedFiles() {
  const gone: string[] = [];
  let picks = 0;
  const pick = async () => {
    picks++;
    const canvas = document.createElement('canvas');
    canvas.width = 44;
    canvas.height = 32;
    const drawn = canvas.getContext('2d');
    if (drawn !== null) {
      drawn.fillStyle = '#c96442';
      drawn.fillRect(0, 0, 44, 32);
    }
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve));
    const bytes = new Uint8Array(await (blob ?? new Blob()).arrayBuffer());
    return { images: [{ id: `shot-${picks}`, name: 'Screen shot.png', mediaType: 'image/png', bytes }],
      text: uploadLine('Q3 crash.log', { path: '.shifting-pages/Q3-crash.log', bytes: 12 * 1024 }), pageIds: [`log-${picks}`] };
  };
  const reads: Partial<Bridge> = {
    pickAgentDraftAttachments: pick,
    pasteAgentDraftAttachments: async () => (await pick()).images,
    discardAgentDraftAttachments: async (ids: string[]) => { gone.push(...ids); },
    discardPageTextDrafts: async (ids: string[]) => { gone.push(...ids); },
  };
  return { gone, reads };
}

/** The files over the words of a composer, or with words that were sent. */
const fileChips = (host: ParentNode) => [...host.querySelectorAll('.ctx-chip')].map(chip => chip.textContent ?? '').filter(text => /\.(png|log)/.test(text));
const addKey = (input: HTMLElement) => input.dispatchEvent(new KeyboardEvent('keydown', { key: 'u', metaKey: true, bubbles: true, cancelable: true }));

/** Files go with a question from the bar and with a follow-up: by the + menu or ⌘U, each with a chip that leaves it out, and kept when the send fails. */
async function addsFilesInTheBar(): Promise<void> {
  const { gone, reads } = addedFiles();
  const asked: AssistantViewDto = { ...VIEW, items: [{ ...VIEW.items[0], files: [{ path: '.shifting-pages/shot.png', title: 'Screen shot.png', picture: 'image/png', bytes: 2048 }] }, VIEW.items[1]] };
  const { host, calls, dispose } = mount(asked, 1, [], [], undefined, undefined, reads);
  try {
    await settle();
    const bar = () => element<HTMLElement>('.ask-bar__field', host, 'The bar has its field');
    element<HTMLButtonElement>('[aria-label="Add files or work"]', bar(), 'The bar has its +').click();
    await settle();
    const item = element<HTMLButtonElement>('[role="menuitem"]', bar(), 'The + opens its menu');
    assert(item.textContent === 'Add files or photos⌘U', `Files come first: ${item.textContent}`);
    item.click();
    await until(() => fileChips(bar()).length === 2, 'What was picked shows over the words');
    assert(fileChips(bar()).join() === 'Screen shot.png1 KB,Q3 crash.log12 KB' && bar().querySelector('.ctx-chip > img') !== null, `A picture by its look: ${fileChips(bar()).join()}`);
    assert(document.activeElement === bar().querySelector('textarea'), 'The caret is back in the words');

    element<HTMLButtonElement>('[aria-label="Leave out Screen shot.png"]', bar(), 'A chip leaves its file out').click();
    await settle();
    assert(fileChips(bar()).join() === 'Q3 crash.log12 KB' && gone.join() === 'shot-1', `Only that one goes: ${fileChips(bar()).join()} ${gone.join()}`);
    addKey(element<HTMLTextAreaElement>('textarea', bar(), 'It takes words'));
    await until(() => fileChips(bar()).length === 3, '⌘U adds files too');

    enter(type(host, 'what went wrong?'));
    await until(() => calls.sent.length === 1 && fileChips(bar()).length === 3 && host.querySelector('.assistant-error') !== null, 'A send that failed keeps the words and their files');
    assert(gone.join() === 'shot-1', `Main still has them: ${gone.join()}`);
    enter(element<HTMLTextAreaElement>('textarea', bar(), 'The words are back'));
    await until(() => calls.sent.length === 2 && host.querySelector('.ask-bar__panel .agt-user__bubble') !== null, 'It goes again');
    assert(JSON.stringify(calls.sent[1][9]) === JSON.stringify([{ id: 'log-1', title: 'Q3 crash.log' }, { id: 'shot-2', title: 'Screen shot.png' }, { id: 'log-2', title: 'Q3 crash.log' }]),
      `Files go by id: ${JSON.stringify(calls.sent[1])}`);
    await until(() => gone.length === 4, 'Main lets go of what was sent');
    const bubble = element<HTMLElement>('.ask-bar__panel .agt-user__bubble', host, 'The question shows');
    assert(fileChips(bubble).join() === 'Screen shot.png2 KB' && bubble.querySelector('.ctx-chip__x') === null, `The conversation says what went with it: ${fileChips(bubble).join()}`);

    const panel = element<HTMLElement>('.ask-bar__panel .agt-compose', host, 'The answer takes a follow-up');
    element<HTMLButtonElement>('[aria-label="Add files or work"]', panel, 'It has its +').click();
    await settle();
    element<HTMLButtonElement>('[role="menuitem"]', panel, 'Files come first there, too').click();
    await until(() => fileChips(panel).length === 2, 'They show over the follow-up');
    enter(type(host, 'and this one?'));
    await until(() => calls.sent.length === 3 && fileChips(panel).length === 0, 'They go with it');
    assert((calls.sent[2][9] as unknown[]).length === 2, `Both went: ${JSON.stringify(calls.sent[2])}`);

    // Back in the bar, more than a message takes is refused whole.
    press(element<HTMLTextAreaElement>('textarea', panel, 'The follow-up has the caret'), 'Escape');
    await until(() => host.querySelector('.ask-bar__field textarea') !== null, 'Esc asks anew');
    assert(fileChips(bar()).length === 0, 'A new question starts without files');
    for (const count of [2, 4, 6]) {
      addKey(element<HTMLTextAreaElement>('textarea', bar(), 'It takes words'));
      await until(() => fileChips(bar()).length === count, `${count} files fit`);
    }
    // Two reads are on their way when the first fills the message; the second is counted with what that one added.
    const before = gone.length;
    const pick = window.bridge.pickAgentDraftAttachments;
    const arrive: (() => void)[] = [];
    window.bridge.pickAgentDraftAttachments = async pictures => {
      await new Promise<void>(resolve => { arrive.push(resolve); });
      return pick(pictures);
    };
    addKey(element<HTMLTextAreaElement>('textarea', bar(), 'It takes words'));
    addKey(element<HTMLTextAreaElement>('textarea', bar(), 'It takes words'));
    assert(arrive.length === 2, `Both are read: ${arrive.length}`);
    arrive[0]();
    await until(() => fileChips(bar()).length === 8, '8 files fit');
    arrive[1]();
    await until(() => host.querySelector('.assistant-error')?.textContent === 'Add up to 8 files', 'It says how many it takes');
    assert(fileChips(bar()).length === 8 && gone.length === before + 2, 'The two over are let go of');
    press(element<HTMLTextAreaElement>('textarea', bar(), 'It takes words'), 'Backspace');
    await settle();
    assert(fileChips(bar()).length === 7, 'Backspace at the start takes the last file');
  }
  finally { dispose(); }
}

/** Files go with words about a Home card, whoever they are for, and come back with them when they were refused. */
async function addsFilesOnACard(): Promise<void> {
  const view = sharedCard(6201);
  const { gone, reads } = addedFiles();
  window.bridge = { ...window.bridge, ...reads };
  const { sent, control } = view;
  const box = () => element<HTMLElement>('.assistant-home', view.host, 'Home has its composer');
  try {
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    askInput(view.host).focus();
    addKey(askInput(view.host));
    await until(() => fileChips(box()).length === 2, 'The files show over the words');
    element<HTMLButtonElement>('[aria-label="Previous card"]', view.host, 'The window has a previous card').click();
    await settle();
    assert(fileChips(box()).length === 0, 'They stay with their card');
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await until(() => fileChips(box()).length === 2, 'They come back with it');

    pickAgent(view.host, 'Reviewer');
    changeInput(askInput(view.host), 'Is this it?');
    await settle();
    control.refuse = 'This would start a new review, which reads only the pull request, so it can’t take files';
    enter(askInput(view.host));
    await until(() => sent.length === 1 && box().querySelector('.assistant-error')?.textContent === control.refuse, 'Refused, it says why');
    assert(sent[0][1] === '@reviewer Is this it?' && fileChips(box()).length === 2 && askInput(view.host).value === 'Is this it?' && gone.length === 0,
      'The words come back with their files');

    pickAgent(view.host, 'Dev agent');
    await settle();
    control.refuse = null;
    enter(askInput(view.host));
    await until(() => sent.length === 2 && gone.length === 2, 'Sent, main lets go of them');
    assert(sent[1][1] === '@dev Is this it?' && JSON.stringify(sent[1][9]) === JSON.stringify([{ id: 'shot-1', title: 'Screen shot.png' }, { id: 'log-1', title: 'Q3 crash.log' }])
      && fileChips(box()).length === 0, `They went to the dev agent: ${JSON.stringify(sent[1])}`);
  }
  finally { view.dispose(); }
}

/** One card of the user's own, with a model to run on. */
function cardWithModels(number: number) {
  const own: WaitingDto = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: `pr:owner/repository#${number}`, title: 'One line', target: target('PULL', { repo: 'owner/repository', number }) } };
  const base = window.bridge;
  const view = upFrontFixture({ question: false, waiting: [own] });
  const agent = (type: string) => ({ type, configId: 'claude', model: 'opus', effort: 'max', explicit: false });
  // The card's composer reads these only when its list opens.
  window.bridge = { ...window.bridge, getModelSettings: async () => ({ agents: [agent('DEVELOPMENT'), agent('REVIEW')], apiKeys: [], keyProviders: [], providers: [{ id: 'claude', label: 'Claude Code',
    readiness: 'READY', diagnostic: '', selectedModel: 'opus', selectedEffort: 'max', models: [{ id: 'opus', name: 'Opus', description: '', efforts: ['high', 'max'] }] }] }) } as unknown as Bridge;
  view.host.className = 'home-main is-window';
  return { ...view, dispose: () => { view.dispose(); window.bridge = base; } };
}

/** Home's composer is one line. Who answers, the model and new tasks' automation are one button in it, whose list stays inside the window at any width. */
async function picksWhoAnswersInTheLine(): Promise<void> {
  const view = cardWithModels(6401);
  const box = () => element<HTMLElement>('.assistant-home', view.host, 'Home has its composer').getBoundingClientRect();
  const list = () => view.host.querySelector<HTMLElement>('.home-ask__who');
  const button = () => whoButton(view.host) as HTMLButtonElement;
  // As far down as the composer stands in the app, where its lists open upward.
  view.host.style.paddingTop = '200px';
  try {
    await settle();
    await settle();
    const line = box().height;
    assert(line <= 42, `With no words it is one line: ${line}`);
    changeInput(askInput(view.host), 'why?');
    await settle();
    assert(box().height === line, `The first words move nothing: ${box().height}`);

    for (const width of ['1136px', '440px']) {
      view.host.style.maxWidth = width;
      await settle();
      pressOn(button(), 'keys');
      await until(() => list()?.querySelectorAll('.home-ask__run .agt-compose__chip').length === 3, 'The list has the provider, the model and the automation');
      const rows = [...list()?.children ?? []].map(row => Math.round(row.getBoundingClientRect().top));
      assert(document.activeElement?.getAttribute('aria-pressed') === 'true' && personName(document.activeElement as HTMLElement) === 'Assistant', 'It opens on the one who answers');
      for (const name of ['Provider: ', 'Model and effort', 'Automation: ']) {
        const chip = element<HTMLButtonElement>(`.home-ask__run [aria-label^="${name}"]`, view.host, `The list has ${name}`);
        chip.click();
        await settle();
        const card = element<HTMLElement>('.home-ask__run :is(.agt-picker__card, .agt-auto-card)', view.host, `${name} opens its choices`).getBoundingClientRect();
        const edge = view.host.getBoundingClientRect();
        assert(card.left >= edge.left && card.right <= edge.right && card.top >= 0 && card.height > 40, `${width}: ${name} stays inside: ${[card.left, card.right, card.top, edge.left, edge.right].map(Math.round).join()}`);
        assert([...list()?.children ?? []].map(row => Math.round(row.getBoundingClientRect().top)).join() === rows.join(), 'The list does not move for it');
        chip.click();
        await settle();
      }
      button().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
      await settle();
      assert(list() === null && document.activeElement === button(), 'Esc closes it and goes back to its button');
    }
    pickAgent(view.host, 'Reviewer');
    await settle();
    assert(list() === null && askWho(view.host) === 'Reviewer' && document.activeElement === askInput(view.host) && askInput(view.host).value === 'why?', 'Picking closes it, and the caret is back in the words');
    button().click();
    await until(() => view.host.querySelector('.home-ask__run [aria-label="Model and effort for reviews"]') !== null, 'The model is the one its reviews run on');
    changeInput(askInput(view.host), '');
  }
  finally { view.dispose(); }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['asks from the bar', asksFromTheBar], ['offers what Enter does', offersWhatEnterDoes],
    ['points at things on the page', pointsAtThingsOnThePage], ['adds files in the bar', addsFilesInTheBar], ['adds files on a card', addsFilesOnACard],
    ['offers set-up with chat off', offersSetUpWithChatOff],
    ['sends words to a repository', sendsWordsToARepository], ['picks stored items', picksStoredItems],
    ['waits in line while it answers', waitsInLineWhileItAnswers],
    ['stops a running reply', stopsARunningReply], ['shows a list as rows, cards or a timeline', showsAListAsRowsCardsOrATimeline],
    ['follows an open once when it arrives', followsAnOpenOnceWhenItArrives], ['completes a task from its card', completesATaskFromItsCard],
    ['creates a drafted issue as an Epic', createsADraftedIssueAsAnEpic], ['starts a drafted task', startsADraftedTask],
    ['reads the marks the assistant made', readsTheMarksTheAssistantMade],
    ['acts on a pull request from its card', actsOnAPullRequestFromItsCard],
    ['asks to sign in when the model is not ready', asksToSignInWhenTheModelIsNotReady],
    ['reports what its tasks raised', reportsWhatItsTasksRaised], ['keeps the Assistant’s reading in the card', keepsTheAssistantsReadingInTheCard],
    ['shows what a task reports while open', showsWhatATaskReportsWhileOpen],
    ['keeps rule receipts separate from completion', keepsRuleReceiptsSeparateFromCompletion], ['sends @rules to the Assistant', sendsRulesToTheAssistant], ['opens the medal moment and acknowledges it', landsNewMedals], ['switches Home’s Week to Growth and back', switchesWeekToGrowth], ['folds Finished into Updates', foldsFinishedIntoUpdates],
    ['lists updates', listsUpdates], ['sends words with a step', sendsWordsWithAStep],
    ['sends the picked answer after its Undo', sendsThePickedAnswerAfterItsUndo],
    ['goes ahead with the one answer', goesAheadWithTheOneAnswer], ['sends the user’s own words', sendsTheUsersOwnWords], ['keeps the card frame in place', keepsTheCardFrameInPlace], ['grows for an open fold', growsForAnOpenFold], ['centers the send arrow', centersTheSendArrow],
    ['shares a card’s talk between two agents', sharesACardsTalk], ['fits what is shared', fitsWhatIsShared], ['sends straight to a card’s agent', sendsStraightToACardsAgent], ['keeps each card’s words', keepsEachCardsWords], ['picks stored items on a card', picksStoredItemsOnACard],
    ['comes back on the card it showed', comesBackOnTheCardItShowed], ['never moves words to another card', neverMovesWordsToAnotherCard], ['offers only a card’s own agents', offersOnlyACardsOwnAgents], ['picks who answers in the line', picksWhoAnswersInTheLine],
    ['asks about one line', asksAboutOneLine], ['keeps what the buttons send in view', keepsWhatTheButtonsSendInView], ['keeps an open report whole while asking', keepsAnOpenReportWholeWhileAsking],
    ['shows what a question is about', showsWhatAQuestionIsAbout],
    ['keeps dictation with its card', keepsDictationWithItsCard], ['shows a comment’s code', showsACommentsCode], ['moves a thread to its latest reply', movesAThreadToItsLatestReply],
    ['keeps a private talk private', keepsAPrivateTalkPrivate], ['submits the review with its note', submitsTheReviewWithItsNote],
    ['answers an approval on Home', answersAnApprovalOnHome],
    ['talks a thread over', talksAThreadOver], ['asks either agent about a thread', asksEitherAgentAboutAThread], ['sends a reply only over what was seen', sendsAReplyOnlyOverWhatWasSeen], ['replies in a thread of the activity', repliesInAThreadOfTheActivity],
    ['takes actions back newest first', takesActionsBackNewestFirst], ['brings Undo along to other pages', bringsUndoAlong], ['says both of two failures', saysBothOfTwoFailures], ['closes an issue from Decide', closesAnIssueFromDecide], ['says which history it could not read', saysWhichHistoryItCouldNotRead], ['hands one decision over to the next', handsOneDecisionOver], ['brings back a pick that was not saved', bringsBackAPickThatWasNotSaved], ['fills its cards from stored facts', fillsItsCardsFromStoredFacts], ['puts people first in Decide', putsPeopleFirstInDecide], ['opens Decide at an alert’s card', opensDecideAtAnAlertsCard],
    ['unifies requests and their timeline', unifiesDecisionRequests], ['settles a pull request with one click', settlesAPullRequestWithOneClick], ['turns a rule on from Home', turnsARuleOnFromHome], ['merges what a rule could not', mergesWhatARuleCouldNot], ['asks where the user just did it', asksWhereTheUserJustDidIt],
    ['checks an answer before it is sent', checksAnAnswerBeforeItIsSent], ['asks again from Finished', asksAgainFromFinished], ['holds agent cards in Decide', holdsAgentCardsInDecide],
    ['prepares the step of each queue item', preparesTheStepOfEachQueueItem], ['leads with what can help failing checks', leadsWithWhatCanHelpFailingChecks], ['opens on Decide when the queue loads late', opensOnDecideWhenTheQueueLoadsLate],
    ['names the rule behind each card', namesTheRuleBehindEachCard], ['lists what the Assistant handled', listsWhatTheAssistantHandled],
    ['stays on what the Assistant handled', staysOnWhatTheAssistantHandled], ['stops telling about a task', stopsTellingAboutATask],
    ['keeps watched pull requests in Updates', keepsWatchedPullRequestsInUpdates]]);
}

const receiptsView = (): AssistantViewDto => {
  const receipt = (id: string, text: string, fields: Partial<AssistantReceiptDto> & Pick<AssistantReceiptDto, 'operation'>): AssistantItemDto => ({
    id, conversationId: 'c0', at: '2026-10-16T07:07:00Z', kind: 'RECEIPT', text, targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { outcome: 'DONE', detail: null, target: PULL, page: null, turnId: null, fix: null, words: null, ...fields },
  });
  return { ...VIEW, items: [VIEW.items[0],
    receipt('e1', 'Acknowledged “Use remote splits generation for large manifests”', { operation: 'ACKNOWLEDGE', detail: 'Back when something new happens',
      words: 'Clear the downstream PR from Needs attention' }),
    receipt('e2', 'Queued your words for “Retry Iceberg commit on conflict”', { operation: 'REPLY_TO_TASK', detail: 'After its current turn',
      words: 'Tell the retry task to keep the old key too' }),
    receipt('e3', 'Changing Epics and work items is off', { operation: 'MARK_EPIC', outcome: 'REFUSED', target: null, fix: 'SETTINGS', words: 'make ICE-7 an Epic' }),
    receipt('e4', 'That isn’t in Needs attention', { operation: 'ACKNOWLEDGE', outcome: 'FAILED', target: null, words: 'clear ICE-7 from Needs attention' }),
    signIn] };
};

/**
 * A decision and a result whose notices still show, as their cards, the result with the Assistant's reading in it; then, with their
 * notices gone, an answered question as its line, a result that offers to push and can be asked about, and a failure, each taking words
 * for its task.
 */
const reportsView = (): AssistantViewDto => {
  const retried = report('k2', 'RESULT_READY', 'finished:turn-2', '“Retry commit on conflict” is ready', 'task-2');
  const answered = report('k4', 'ANSWER_REQUIRED', 'approval:a4', '“Rotate session keys” asked which route to keep', 'task-8');
  const ready = report('k5', 'RESULT_READY', 'finished:turn-k5', '“Cache table statistics between queries” is ready', 'task-11');
  return { ...VIEW, items: [VIEW.items[0], VIEW.items[2],
    report('k1', 'APPROVAL_REQUIRED', 'approval:a1', '“Metadata cache” asked for your approval: Run the focused Maven test', 'task-1'),
    { ...retried, report: retried.report === null ? null : { ...retried.report,
      assessment: 'The retry backs off on a conflict, and a new test covers a second one. Its checks passed, so the draft can be marked ready.' } },
    { ...answered, report: answered.report === null ? null : { ...answered.report, outcome: 'ANSWERED' } },
    { ...ready, report: ready.report === null ? null : { ...ready.report, offer: 'PUSH', sourceTurnId: 'turn-k5', target: { ...ready.report.target, repo: 'example/harbor' },
      assessment: 'Statistics are cached per table and dropped after a write. The focused tests passed, and the branch is committed but not pushed.' } },
    report('k3', 'ATTENTION', 'failed:turn-4', '“Expose snapshot id in metadata” failed: The turn stopped before it finished.', 't9')] };
};

let preview: { dispose: () => void } | null = null;

/** Draws a conversation in which the user said what makes a pull request good, and the assistant offered those rules as one card. */
export async function showRulesPreview(): Promise<void> {
  preview?.dispose();
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const asked = 'A pull request is good only if someone approved it, the changelog is updated, and it stays under 500 changed lines';
  const view: AssistantViewDto = { ...VIEW, items: [
    { ...VIEW.items[0], id: 'u-rules', text: asked },
    { ...VIEW.items[1], id: 'r-rules', targets: {},
      text: 'Here they are as three rules for every repository. Take out any you don’t want; each brief checks the rest from its next write.' },
    { ...VIEW.items[1], id: 's-rules', at: '2026-10-16T07:06:21Z', kind: 'STANDARDS', targets: {}, text: 'At least one approval\nThe changelog is updated\nUnder 500 changed lines',
      standards: { workspaceId: null, repository: null } },
  ] };
  const mounted = mount(view, 0, []);
  preview = mounted;
  await new Promise(resolve => setTimeout(resolve, 150));
  enter(type(mounted.host, asked));
  await new Promise(resolve => setTimeout(resolve, 150));
}

/**
 * Draws a list the assistant showed in one style, for a screenshot; `tasks` is a list of task cards with an idle one focused, `draft` a
 * drafted issue, `receipts` what actions did and refused, ending with a reply that needs a sign-in, `reports` what started tasks raised,
 * and `history` two conversations.
 */
export async function showListPreview(style: AssistantListStyle | 'tasks' | 'draft' | 'receipts' | 'reports' | 'history'): Promise<void> {
  preview?.dispose();
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const view = style === 'tasks' ? taskView('idle') : style === 'draft' ? draftView(false) : style === 'receipts' ? receiptsView() : style === 'reports' ? reportsView()
    : style === 'history' ? { ...VIEW, items: VIEW.items.slice(0, 2) } : listView(style);
  const mounted = style === 'reports' ? mount(view, 0, NOTICES, [], undefined, undefined, { listTaskDiscussions: async () => [] }) : mount(view, 0, []);
  preview = mounted;
  await new Promise(resolve => setTimeout(resolve, 150));
  enter(type(mounted.host, 'What is waiting on me?'));
  await new Promise(resolve => setTimeout(resolve, 150));
  if (style === 'tasks') mounted.host.querySelector<HTMLElement>('.assistant-item-card')?.focus();
  if (style === 'reports') {
    // The answered question's task and the failure's get words in place, and the result is asked about in its card.
    const card = (text: string) => [...mounted.host.querySelectorAll<HTMLElement>('.assistant-card')].find(each => each.textContent?.includes(text) === true);
    buttonIn(mounted.host.querySelector('.assistant-report-resolved'), 'Continue this work')?.click();
    buttonIn(card('Cache table statistics'), 'Ask')?.click();
    buttonIn(card('failed'), 'Continue this work')?.click();
    await new Promise(resolve => setTimeout(resolve, 50));
    const box = card('failed')?.querySelector<HTMLTextAreaElement>('.assistant-reply-to textarea');
    if (box != null) changeInput(box, 'Try again with the snapshot cache off');
    // A hidden window paints no frames; the timer lets the typed words reach the picture.
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  if (style !== 'history') return;
  mounted.host.querySelector<HTMLButtonElement>('button[aria-label="New conversation"]')?.click();
  await new Promise(resolve => setTimeout(resolve, 50));
  enter(type(mounted.host, 'How are old snapshots expired?'));
  await new Promise(resolve => setTimeout(resolve, 150));
  mounted.host.querySelector<HTMLButtonElement>('button[aria-label="Conversations"]')?.click();
  await new Promise(resolve => setTimeout(resolve, 150));
}

export async function showViewPreview(name: 'files-bar' | 'files-sent' | 'files-card' | 'landing' | 'medal' | 'upfront' | 'upfront-today' | 'upfront-approval' | 'upfront-rule' | 'upfront-start' | 'upfront-starter' | 'upfront-stopped' | 'upfront-rule-done' | 'upfront-delivered' | 'upfront-stuck' | 'upfront-checks' | 'upfront-request' | 'upfront-week' | 'upfront-aside' | 'upfront-ask' | 'upfront-queue' | 'upfront-reply' | 'upfront-history' | 'upfront-timeline' | 'upfront-merged' | 'upfront-chore' | 'upfront-finished' | 'ask-who' | 'ask-automation' | 'ask-narrow' | 'ask-approval' | 'ask-reply' | 'ask-line' | 'code-reply' | 'code-changes' | 'comment-list' | 'comment-open' | 'comment-talk' | 'comment-evidence' | 'comment-narrow' | 'thread-open' | 'thread-narrow' | 'share-note' | 'share-off' | 'share-sent' | 'share-narrow' | 'share-fresh' | 'share-thread' | 'updates' | 'upfront-caught' | 'handled-line' | 'handled-open' | 'handled-narrow' | 'handled-free' | 'handled-told' | 'upfront-changes' | 'upfront-moved'): Promise<void> {
  if (name === 'updates') {
    // Updates with the newest in full, on its own.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    window.localStorage.setItem('shifting.attention.looked.home', String(Date.now() - 30 * 86_400_000));
    askBridge();
    window.bridge = { ...window.bridge, ...STORED_ROWS } as unknown as Bridge;
    const view = upFrontFixture({ question: false, attention: updateRows(Date.now()), login: 'alex' });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 400));
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host, 'The window has an Updates tab').click();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'files-bar' || name === 'files-sent') {
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const files = [{ path: '.shifting-pages/shot.png', title: 'Screen shot.png', picture: 'image/png', bytes: 214_000 }, { path: '.shifting-pages/crash.log', title: 'Q3 crash.log', bytes: 12_288 }];
    const view: AssistantViewDto = { ...VIEW, items: [{ ...VIEW.items[0], text: 'What went wrong here?', files }, VIEW.items[1],
      { ...VIEW.items[1], id: 'draft-files', kind: 'TASK_DRAFT', text: 'fix the crash', targets: {}, files,
        taskDraft: { workspaceId: 'ws1', repository: 'owner/repository', notes: 'The log ends in a second retry.', taskId: 't-draft' } }] };
    const mounted = mount(view, 0, [], [], undefined, undefined, addedFiles().reads);
    preview = mounted;
    await settle();
    addKey(element<HTMLTextAreaElement>('.ask-bar__field textarea', mounted.host, 'It takes words'));
    await until(() => fileChips(mounted.host).length === 2, 'The files show');
    const words = type(mounted.host, 'What went wrong here?');
    if (name === 'files-sent') {
      enter(words);
      await until(() => mounted.host.querySelector('.ask-bar__panel .agt-user__bubble') !== null, 'The answer shows');
      addKey(element<HTMLTextAreaElement>('.ask-bar__panel textarea', mounted.host, 'It takes a follow-up'));
    }
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'files-card') {
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const card = sharedCard(6301);
    window.bridge = { ...window.bridge, ...addedFiles().reads };
    preview = card;
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', card.host, 'The window has a next card').click();
    await settle();
    askInput(card.host).focus();
    addKey(askInput(card.host));
    await until(() => fileChips(card.host).length === 2, 'The files show');
    changeInput(askInput(card.host), 'Does this log explain it?');
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'ask-who' || name === 'ask-automation' || name === 'ask-narrow') {
    // Who answers, with its list open: alone, with the automation beside it, or over it in a narrow window.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const card = cardWithModels(6402);
    preview = card;
    card.host.style.maxWidth = name === 'ask-narrow' ? '440px' : '1136px';
    await until(() => whoButton(card.host) !== null, 'The composer is there');
    whoButton(card.host)?.click();
    await until(() => card.host.querySelectorAll('.home-ask__run .agt-compose__chip').length === 3, 'The list is read');
    if (name !== 'ask-who') card.host.querySelector<HTMLButtonElement>('.home-ask__run [aria-label^="Automation: "]')?.click();
    await new Promise(resolve => setTimeout(resolve, 200));
    return;
  }
  if (name === 'share-thread') {
    // Both agents in one talk about a thread, with what the reviewer gets.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const desk = threadOnHome(5981, { own: true });
    preview = desk;
    await until(() => buttonIn(desk.host, 'Talk it over') !== undefined, 'It can be opened');
    buttonIn(desk.host, 'Talk it over')?.click();
    const talk = () => element<HTMLElement>('.thread-desk', desk.host, 'The thread is open');
    await until(() => desk.desk() !== null && askPeople(talk()).length === 2 && starter(desk.host)?.disabled === false, 'Both can be asked');
    changeInput(deskInput(desk.host), 'What happens to the ten others that wait for it?');
    await settle();
    enter(deskInput(desk.host));
    await new Promise(resolve => setTimeout(resolve, 400));
    pickAgent(talk(), 'Reviewer');
    await new Promise(resolve => setTimeout(resolve, 200));
    shareNote(desk.host)?.click();
    changeInput(deskInput(desk.host), 'Do you agree with that?');
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'share-note' || name === 'share-off' || name === 'share-sent' || name === 'share-narrow' || name === 'share-fresh') {
    // What the reviewer gets of the talk with the dev agent: before it is sent, left out, after, beside the open panel, or never, by a new review.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const shared = sharedCard(5991);
    preview = shared;
    const long = [shared.message('q1', 'USER', 'What happens when the first read of the footer fails while ten others wait for it?'),
      shared.message('r1', 'AGENT', 'Everyone waiting gets the same error, and nothing is kept, so the next read tries again.\n\nNo test covers that yet. I can add one to `TestFooterCache`.'),
      shared.message('q2', 'USER', 'Is the lock still needed?'), shared.message('r2', 'AGENT', 'Yes: without it, two writers race for the same entry and the second one loses its rows.')];
    shared.change(name === 'share-fresh' ? { offers: [{ to: 'DEVELOPER', messages: [], total: 0, receiver: null }], startsReview: true }
      : { offers: [{ to: 'REVIEWER', messages: long, total: name === 'share-narrow' ? 14 : 4, receiver: 'Codex' }],
        shares: name === 'share-sent' ? [{ itemId: 'q1', from: 'REVIEWER', messages: long }] : [] });
    shared.host.style.maxWidth = name === 'share-narrow' ? '440px' : '1136px';
    await settle();
    element<HTMLButtonElement>('[aria-label="Next card"]', shared.host, 'The window has another card').click();
    await until(() => talkRow(shared.host) !== undefined, 'The card has its talk');
    if (name === 'share-sent') await enterTalk(shared.host);
    pickAgent(shared.host, 'Reviewer');
    changeInput(askInput(shared.host), 'Do you agree with the dev agent?');
    await settle();
    if (name !== 'share-fresh' && name !== 'share-sent') shareNote(shared.host)?.click();
    await settle();
    const toggle = shared.host.querySelector<HTMLButtonElement>('.shared-talk__switch');
    if (toggle !== null && toggle.getAttribute('aria-checked') !== String(name !== 'share-off')) toggle.click();
    if (name === 'share-sent') shared.host.querySelector<HTMLButtonElement>('.shared-talk__count')?.click();
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'thread-open' || name === 'thread-narrow') {
    // A thread being answered, with its talk and a suggested reply.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const thread = threadOnHome(name === 'thread-open' ? 5931 : 5941, { drafted: name !== 'thread-open' });
    preview = thread;
    if (name === 'thread-narrow') thread.host.style.maxWidth = '440px';
    await until(() => buttonIn(thread.host, name === 'thread-open' ? 'Reply' : 'Talk it over') !== undefined, 'The thread can be opened');
    await settle();
    buttonIn(thread.host, name === 'thread-open' ? 'Reply' : 'Talk it over')?.click();
    await until(() => thread.desk() !== null, 'It opens');
    buttonIn(thread.desk(), 'Ask privately')?.click();
    await until(() => starter(thread.host)?.disabled === false, 'Its reviewer can be asked');
    changeInput(deskInput(thread.host), 'ok, put that in my reply, and say I’ll add the test');
    await settle();
    enter(deskInput(thread.host));
    await new Promise(resolve => setTimeout(resolve, 600));
    if (name === 'thread-open') buttonIn(thread.host, 'Use these words')?.click();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }

  if (name === 'comment-list' || name === 'comment-open' || name === 'comment-talk' || name === 'comment-evidence' || name === 'comment-narrow') {
    // A review's private comments as finding cards: one with its Ask box open, its talk, its evidence, or narrow.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const comments = reviewComments(`preview-${name}`);
    preview = comments;
    if (name === 'comment-narrow') comments.host.style.maxWidth = '440px';
    await until(() => comments.cards().length === 2, 'The first comments show');
    if (name === 'comment-open') changeInput(await comments.open(1), 'Are you sure this can happen when both writes go through the same coordinator?');
    if (name === 'comment-evidence') element<HTMLButtonElement>('[title^="Evidence"]', comments.comment(1), 'The comment has evidence').click();
    if (name === 'comment-talk' || name === 'comment-narrow') await comments.ask(1, 'Are you sure this can happen when both writes go through the same coordinator?');
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'code-reply' || name === 'code-changes') {
    // A comment's code over its words, with a path and lines as long as real ones: in the reply's own thread, or in what must change.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const cards = commentedCards(name === 'code-reply' ? 5801 : 5811);
    preview = { ...cards.view, dispose: cards.dispose };
    await new Promise(resolve => setTimeout(resolve, 400));
    if (name === 'code-changes') element<HTMLButtonElement>('[aria-label="Next card"]', cards.view.host, 'The window has a next card').click();
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'ask-approval' || name === 'ask-reply' || name === 'ask-line') {
    // Asking about a card: its conversation over the actions, beside what they send or allow; or a line of it in the composer.
    await showViewPreview(name === 'ask-approval' ? 'upfront-approval' : name === 'ask-reply' ? 'upfront-reply' : 'upfront-checks');
    askBridge();
    if (name === 'ask-line') {
      element<HTMLButtonElement>('.ask-line', document, 'A failed check can be asked about').click();
      changeInput(askInput(document), 'Did this one also fail on main today?');
    }
    else {
      changeInput(askInput(document), 'What could go wrong if I say yes, and is there anything here that I cannot take back afterwards?');
      enter(askInput(document));
    }
    await new Promise(resolve => setTimeout(resolve, 500));
    return;
  }
  preview?.dispose();
  if (name === 'upfront-timeline') {
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = unifiedFixture();
    preview = view;
    await settle();
    await settle();
    [...view.host.querySelectorAll<HTMLButtonElement>('.home-fold__row')].find(row => row.textContent?.startsWith('Timeline'))?.click();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'upfront-merged') {
    // One card for a pull request: the review, what else its fix settles, and the question its task had open.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const item = { ...QUEUE_CHANGES.item, ref: 'pr:owner/repository#58', target: target('PULL', { repo: 'owner/repository', number: 58 }) };
    preview = upFrontFixture({ waiting: [{ ...QUEUE_CHANGES, item }], id: 'question:merged', pulls: async () => [settled58(MENTION_58, { covered: ['question:merged'],
      covers: ['failed checks', 'the conflict with its base branch'], question: { text: 'Keep max_retries working for one more release?', options: ['Keep it for one more release', 'Remove it'] } })] });
    await settle();
    await settle();
    return;
  }
  if (name === 'upfront-moved') {
    // An answer that came back because the pull request moved, while Shifting checks the question again.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ id: 'question:moved-preview' });
    preview = view;
    window.bridge = { ...window.bridge, sendWordsToTask: async () => ({ queued: false, moved: 'Since this was asked, you requested reviews from sam and riley' }) } as unknown as Bridge;
    view.asked.check = { read: 'read-1', running: false };
    view.redraw();
    await settle();
    buttonIn(view.host, 'Send answer')?.click();
    await new Promise(resolve => setTimeout(resolve, HOLD_MS + 500));
    view.asked.check = { read: 'read-1', running: true };
    view.redraw();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'upfront-finished') {
    // Finished with a card Shifting took back, opened, and what the Assistant handled, the first of it opened.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ question: false, week: HANDLED });
    preview = view;
    window.bridge = { ...window.bridge, homeDecisions: async () => [{ ...TAKEN_BACK, at: new Date(Date.now() - 240_000).toISOString() }] } as unknown as Bridge;
    window.dispatchEvent(new Event('shifting:home-decisions'));
    await openFinished(view.host);
    element<HTMLElement>('[aria-label="Decided in the last 24 hours"] .upfront-list__row', view.host, 'Finished lists the card Shifting took back').click();
    element<HTMLElement>('.home-updates__finished-list .handled__hit', view.host, 'Finished lists what the Assistant handled').click();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'handled-line' || name === 'handled-open' || name === 'handled-narrow' || name === 'handled-free' || name === 'handled-told') {
    // The Assistant's line under a question, folded, opened with four rows open, or in a narrow window; open by itself while nothing waits; and the next finish of a task told about.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    if (name === 'handled-told') {
      preview = upFrontFixture({ question: false, notices: [TOLD] });
      showDecide(TOLD.id);
      await new Promise(resolve => setTimeout(resolve, 400));
      return;
    }
    const view = handledHome({ waiting: name !== 'handled-free' });
    preview = view;
    view.host.style.maxWidth = name === 'handled-narrow' ? '440px' : '980px';
    await new Promise(resolve => setTimeout(resolve, 300));
    if (name === 'handled-free') element<HTMLButtonElement>('.upfront__tab.is-decide', view.host, 'The window has a Decide tab').click();
    if (name === 'handled-open' || name === 'handled-narrow') {
      element<HTMLButtonElement>('.rv-line__fold', view.line(), 'The line opens').click();
      await settle();
      await view.open('Recover matches outside the filter');
      await view.open('Move region size helpers');
      await view.open('2 updates by bots');
      element<HTMLButtonElement>('.handled__bell button', view.row('Group small files before a compaction'), 'A row has a bell').click();
      element<HTMLButtonElement>('.home-fold__row', view.line(), 'The days before are behind a fold').click();
    }
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'upfront-caught' || name === 'upfront-changes') {
    // Decide with nothing left; or the user's own change with two changes asked for, from its stored threads.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const base = window.bridge;
    const at = '2026-10-15T08:00:00Z';
    const asked = [commentedThread(80, 'Spill at 80% of the limit, so the last page still fits.', at, { path: 'core/src/main/java/SortBuffer.java', originalLine: 120 }),
      commentedThread(90, 'Cover the spill path with a tiny memory limit in the tests.', at, { path: 'core/src/test/java/TestSortBuffer.java', originalLine: 12 })];
    window.bridge = { ...base, findStoredActivity: async () => asked, findStoredPullRequest: async (_repo: string, number: number) => pr({ id: number, repo: 'owner/repository', number }) } as unknown as Bridge;
    const view = upFrontFixture({ question: false, waiting: name === 'upfront-changes' ? [QUEUE_CHANGES] : [] });
    preview = { dispose: () => { view.dispose(); window.bridge = base; } };
    await new Promise(resolve => setTimeout(resolve, 400));
    // An empty Decide hands over to Today by itself; the user can still go back to it.
    if (name === 'upfront-caught') {
      element<HTMLButtonElement>('.upfront__tab.is-decide', view.host, 'The window has a Decide tab').click();
      await new Promise(resolve => setTimeout(resolve, 300));
    }
    return;
  }
  if (name === 'upfront-queue' || name === 'upfront-reply' || name === 'upfront-history' || name === 'upfront-chore') {
    // Decide with riley's review request at its head, ahead of the agent's question and the user's own change; or sam's question with the
    // reply its read drafted, ahead of the user's own change with changes asked for.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = name === 'upfront-queue' ? upFrontFixture({ waiting: [QUEUE_MERGE, QUEUE_REVIEW] })
      : name === 'upfront-chore' ? upFrontFixture({ question: false, waiting: [QUEUE_MERGE] })
      : upFrontFixture({ question: false, waiting: [QUEUE_CHANGES, QUEUE_MENTION], reads: { [QUEUE_MENTION.item.ref]: MENTION_READ } });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 400));
    // The history of the rule that read sam's question, opened from its card.
    if (name === 'upfront-history') {
      await opensItsRule(element<HTMLElement>('.upfront-pick', view.host, 'The card shows'));
      await new Promise(resolve => setTimeout(resolve, 300));
    }
    return;
  }
  if (name === 'upfront-approval' || name === 'upfront-rule' || name === 'upfront-start' || name === 'upfront-starter' || name === 'upfront-stopped' || name === 'upfront-delivered' || name === 'upfront-stuck' || name === 'upfront-checks' || name === 'upfront-request') {
    // One kind of card each, with facts as long as real ones.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
    const { fixture, reads } = storedQueue();
    const base = window.bridge;
    const of = (title: string) => fixture.waiting.filter(each => each.item.title === title);
    const expiresAt = ago(-9);
    const approval = { ...APPROVAL, occurredAt: ago(6), expiresAt, sandboxed: false, detail: 'mvn -pl :planner,:planner-tests test -Dtest=TestLimitPushdown,TestUnionAll' };
    window.bridge = { ...base, ...reads, readAgentPendingApprovals: async () => [approval],
      listAgentTaskChanges: async () => ({ 'task-delivered': { uncommitted: false, commits: 3 } }) };
    const delivered: AppNotice = { ...notice('finished:preview-delivered', 'TURN_FINISHED', 'task-delivered', 'Retry closed connections'), branch: 'dev/retry-closed-connections',
      message: 'A closed connection is now tried again, three times at most.', report: { ...previewed(FINISHED_REVIEW, 'x').report as NonNullable<AppNotice['report']>,
        noticeId: 'finished:preview-delivered', offer: 'PUSH', assessment: 'A closed connection is now tried again, three times at most.',
        checked: ['All 212 client tests pass', 'A server that closes too early is tried three times'], notChecked: ['A live connection that drops halfway'] } };
    const view = name === 'upfront-request' ? upFrontFixture({ ...fixture, waiting: [QUEUE_REVIEW, ...of(QUEUE_MERGE.item.title)] })
      : name === 'upfront-checks' ? upFrontFixture({ ...fixture, waiting: of('Expire catalog entries after their last read') })
        : upFrontFixture({ question: false, notices: [name === 'upfront-approval' ? { ...NOTICES[0], occurredAt: ago(6), expiresAt }
          : name === 'upfront-rule' ? ruleNotice(foundIn(BUILT_IN.review, 'harbor/mirror'), 10)
            : name === 'upfront-start' ? startNotice() : name === 'upfront-starter' ? ruleNotice(BUILT_IN.answer, 0)
            : name === 'upfront-stopped' ? ruleNotice({ ...BUILT_IN.fix, mode: 'SUGGEST' }, 2, undefined, 'KEEP')
            : name === 'upfront-stuck' ? { ...notice('stuck:preview', 'STUCK', 'task-stuck', 'Close files after a failed export'), message: 'This turn has shown nothing new for 18 minutes.' }
              : delivered], results: { [delivered.id]: digestOf(delivered.id, { report: delivered.message }) } });
    const { dispose } = view;
    preview = { dispose: () => { dispose(); window.bridge = base; } };
    await new Promise(resolve => setTimeout(resolve, 900));
    return;
  }
  if (name === 'upfront-rule-done') {
    // Home right after the user merged there once more, with the question under what they did.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const { view, stop } = await mergedOnHome();
    stop();
    preview = view;
    view.notify([MERGED_ASK]);
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'upfront-week') {
    // Week with names as long as real ones.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ waiting: [QUEUE_MERGE, QUEUE_REVIEW], ...realLengthViews() });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    element<HTMLButtonElement>('.upfront__tab.is-week', view.host, 'The window has the tab').click();
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'upfront-aside') {
    // Today while the first pick's review runs and another waits for tomorrow: the next pick leads, with Done, and the reviewed one waits as a line.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ question: false, items: [AGENDA.items[1], AGENDA.items[0], SET_ASIDE], running: [RUNNING] });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'upfront' || name === 'upfront-today' || name === 'upfront-ask') {
    // Home's Up front window with an action just taken: the question's answer, or a pick set aside, held in its card; or a draft in the
    // composer the question's card holds.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ id: `question:turn-up-${name}` });
    askBridge();
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    if (name === 'upfront-today') {
      element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
      await new Promise(resolve => setTimeout(resolve, 100));
      buttonIn(element<HTMLElement>('.home-today', view.host, 'Today shows its head pick'), 'Tomorrow')?.click();
    }
    else if (name === 'upfront-ask') {
      changeInput(askInput(view.host), '@dev Who still reads max_retries, and what would each of them need to change before we can remove it?');
      enter(askInput(view.host));
      await new Promise(resolve => setTimeout(resolve, 300));
      changeInput(askInput(view.host), 'ci');
    }
    else view.host.querySelectorAll<HTMLButtonElement>('.assistant-choice')[1]?.click();
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  if (name === 'medal') {
    window.bridge = { ...window.bridge, getMedals: async () => MEDALS, seeMedals: async () => MEDALS } as unknown as Bridge;
    const { root, dispose } = createFixtureRoot();
    flushSync(() => root.render(<MedalHome />));
    preview = { dispose };
    // The medal moment turns and sparkles; the picture waits for its card and medals to settle.
    await new Promise(resolve => setTimeout(resolve, 1000));
    return;
  }
  // The bar with the caret, over a page, before anything is asked.
  preview = mount(VIEW, 0, [], []);
  await new Promise(resolve => setTimeout(resolve, 300));
}

/** Draws the Assistant over a page for a screenshot: the day's conversation once the user talks. */
export async function showPreview(): Promise<void> {
  preview?.dispose();
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const rows = Array.from({ length: 2 }, (_, index) => ({ ...notice(`finished:turn-${index + 3}`, 'TURN_FINISHED', `task-${index + 3}`, `Results task ${index + 3}`),
    occurredAt: `2026-10-16T07:0${index}:00Z` }));
  const mounted = mount(VIEW, 0, [...NOTICES, FINISHED_REVIEW, DRAFTED, FAILED, ...rows], [{ ...RUNNING, startedAt: '2026-10-16T07:05:00Z' }]);
  preview = mounted;
  // A hidden window paints no frames, so a timer lets the reads and layout settle instead.
  await new Promise(resolve => setTimeout(resolve, 150));
  enter(type(mounted.host, 'What should I look at first?'));
  await new Promise(resolve => setTimeout(resolve, 150));
}
