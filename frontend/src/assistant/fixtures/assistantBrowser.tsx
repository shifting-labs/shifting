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
import { flushSync } from 'react-dom';
import { controlClock, createFixtureRoot } from '../../fixtures/reactFixture';
import UpFront, { FinishedList, showDecide, showGrowth } from '../../home/UpFront';
import { AskProvider } from '../../home/askInCard';
import { NEW_ASK, keepDraft } from '../../home/askTarget';
import type { StoredThread } from '../../home/storedThreads';
import { EMPTY_TIMELINE_PAYLOAD } from '../../pulls/model';
import { dropWords } from '../../home/commentWords';
import { resetFolds } from '../../home/foldState';
import { HOLD_MS, LINGER_MS } from '../../home/hold';
import { useTodayAgenda, type TodayAgenda } from '../../home/useTodayAgenda';
import '../../index.css';
import { changeInput, controlTimers, element, runScenarios, until } from '../../fixtures/harness';
import type { WorkItemDto } from '../../workitems/contracts';
import { previewTask } from '../../agents/fixtures/previewBridge';
import type { AskCommentDiscussionRequest, CommentTalkQuery, SharedMessageDto, TalkAgent, TaskDiscussionDto } from '../../agents/discussions/contracts';
import type { AgentReviewDto, ReviewDraftDto, ReviewFindingDto } from '../../pulls/agent-review/contracts';
import { reviewDraftFixture, reviewFixture, runningReviewFixture } from '../../pulls/agent-review/fixtures/review';
import { routedPullRequestBridge } from '../../pulls/PullRequestWorkspace';
import { pr, prDetail } from '../../pulls/fixtures/pullRequest';
import AssistantPanel from '../AssistantPanel';
import type { AgentEventEnvelope } from '../../agents/events';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { AppNotice } from '../../notices/contracts';
import type {
  AgendaDto, AgendaItemDto, AgendaTargetDto, AgentHistoryPageDto, CommentWordChoice, EventReadDto, AgentPendingApprovalDto, AssistantFinishedDto, AssistantItemDto, AssistantListStyle, AssistantReceiptDto, AssistantReportDto, AssistantRowDto,
  AssistantSummaryDto, AssistantViewDto, Bridge, CardTalkDto, GrowthDto, HomeDecisionDto, LatelyDto, PullRequestDto, PullTimelineCommentDto, RecapDayDto, RecapDto, RecapWeekDto, WaitingDto, PullTimelinePayloadDto,
} from '../../types';
import { HomeGrowth, useMedalMoment } from '../Growth';
import { useGrowth } from '../useGrowth';
import { forgetCached } from '../../dataCache';
import { settingsRoute } from '../../settings/routes';
import { workspaceAgentTaskRoute, workspaceReviewTaskRoute } from '../../workspaces/model';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import HomePage from '../../home/HomePage';
import { publishShownWork } from '../../home/useMyWork';
import { saveHandled, type AttentionItem } from '../../home/attention';
import type { WorkItem } from '../../home/work';
import HomeComposer from '../HomeComposer';
import RunningLog from '../RunningLog';
import { pickPanelTab } from '../panelTabs';
import { CONVERSATIONS_EVENT, dayLabel, localDay, onOpenAssistant, type AssistantRequest } from '../model';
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
const digestOf = (noticeId: string, fields: Partial<ResultDigest> = {}): ResultDigest => ({ noticeId, host: 'GitHub', pull: null, review: null, report: null, options: [], ...fields });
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
  sent: unknown[][]; resolved: unknown[][]; opened: string[]; removed: string[]; stopped: number; closed: number; cancelled: string[]; answered: string[];
  completed: unknown[][]; left: number; taken: number; replied: unknown[][];
};

type Mounted = { host: HTMLElement; calls: Calls; render: (open: boolean, request?: AssistantRequest) => void; dispose: () => void };

/** Whether the next mount shows the Assistant docked, as on Home. */
let docked = false;

function mount(view: AssistantViewDto = VIEW, failSends = 0, notices = NOTICES, running: RunningTask[] = [], replied: () => AssistantViewDto = () => view,
  completed: () => AssistantViewDto = () => view, scripted: Partial<Bridge> = {}, chatEnabled = true): Mounted {
  const calls: Calls = { sent: [], resolved: [], opened: [], removed: [], stopped: 0, closed: 0, cancelled: [], answered: [], completed: [], left: 0, taken: 0,
    replied: [] };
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
    fetchAttentionPrs: async () => [],
    onPullRequestsSynced: () => () => {},
    listJiraAttention: async () => [],
    fetchAuthoredIssues: async () => [],
    ...scripted,
  } as unknown as Bridge;
  const { host, root, dispose: disposeRoot } = createFixtureRoot();
  let shown = true;
  const takeRequest = () => { calls.taken++; };
  const render = (open: boolean, request?: AssistantRequest) => {
    shown = open;
    flushSync(() => root.render(
      <div className="browser-workspace">
        <div className="app-surfaces"><main style={{ height: '100vh', padding: 24, color: 'var(--muted-foreground)' }}>The page under the Assistant</main></div>
        <AssistantPanel open={open} docked={docked} chatEnabled={chatEnabled} notices={notices} request={request ?? null} onRequestDone={takeRequest} onScreen="pr:owner/repository#31377"
          onClose={() => { calls.closed++; if (shown) render(false); }} onPage={hash => { pages.push(hash); window.location.hash = hash; }} onOpened={() => { calls.left++; }} />
      </div>,
    ));
  };
  render(true);
  return { host, calls, render, dispose: disposeRoot };
}

function type(host: HTMLElement, text: string): HTMLTextAreaElement {
  const input = element<HTMLTextAreaElement>('.assistant-float textarea', host, 'The composer must show');
  changeInput(input, text);
  return input;
}

const press = (node: Element, key: string, shiftKey = false) =>
  node.dispatchEvent(new KeyboardEvent('keydown', { key, shiftKey, bubbles: true, cancelable: true }));
const enter = (input: HTMLElement) => press(input, 'Enter');
// The floating Assistant's pills, or the tabs of Home's panel.
const pills = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.assistant-pill, .dock-tabs > button')].map(pill => pill.textContent);
const selected = (host: HTMLElement) => host.querySelector('.assistant-pill.is-open, .dock-tabs > [aria-pressed="true"]')?.textContent;
const dockTab = (host: HTMLElement, name: string) => host.querySelector<HTMLButtonElement>(`.dock-tabs > [data-tab="${name}"]`);
const pill = (host: HTMLElement, name: string) => host.querySelector<HTMLButtonElement>(`.assistant-pill[data-pill="${name}"]`);
const top = (host: HTMLElement) => host.querySelector<HTMLElement>('.assistant-card');
const cards = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.assistant-card')];
// A section's name, then what it holds after a dot, as it reads.
const headers = (host: HTMLElement) => [...host.querySelectorAll('.assistant-body .assistant-section')]
  .map(each => [...each.querySelectorAll('.assistant-section__label, .assistant-section__meta')].map(part => part.textContent).join(' · '));
const buttonIn = (node: ParentNode | null | undefined, text: string) => [...(node?.querySelectorAll<HTMLButtonElement>('button') ?? [])].find(button => button.textContent === text);

/** Clicks a sheet's number, then its title, and says what each opened; only the title's words take the click, not the whole row. */
function opensFromSheet(card: HTMLElement): string {
  const title = element<HTMLElement>('.sheet__title > .pick-open', card, 'The title is a button');
  const row = title.parentElement?.getBoundingClientRect().width ?? 0;
  assert(title.getBoundingClientRect().width < row, `The title takes a click on its words alone: ${title.getBoundingClientRect().width} of ${row}`);
  const opened: unknown[] = [];
  const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
  window.addEventListener('shifting:zoom-reference', listener);
  try {
    element<HTMLElement>('.item-line__open, .pick-number', card, 'The number is a button').click();
    title.click();
  }
  finally { window.removeEventListener('shifting:zoom-reference', listener); }
  return JSON.stringify(opened);
}

async function floatsOverThePage(): Promise<void> {
  const view = mount();
  try {
    await settle();
    const float = view.host.querySelector<HTMLElement>('.assistant-float');
    assert(float !== null && document.activeElement === float.querySelector('textarea'), 'Opening focuses the composer');
    const box = float.getBoundingClientRect();
    assert(box.width === 800 && box.top === window.innerHeight / 8 + 24 && Math.round(box.left + box.width / 2) === window.innerWidth / 2,
      `It floats 800px wide, an eighth of the way down, centred: ${JSON.stringify(box)}`);
    const composer = element<HTMLTextAreaElement>('.assistant-float .agt-compose__input', view.host, 'The composer shows');
    assert(composer.getBoundingClientRect().height >= 76, `The composer leaves room for a few lines: ${composer.getBoundingClientRect().height}`);
    const page = view.host.querySelector<HTMLElement>('.app-surfaces')?.getBoundingClientRect();
    assert(page !== undefined && page.width === window.innerWidth, `The page keeps its width: ${JSON.stringify(page)}`);
    assert(float.getAttribute('role') === 'dialog', 'It is a dialog, so the editor’s native view hides under it');
    const light = getComputedStyle(float.querySelector('.agt-compose__streamer') as Element, '::after');
    assert(light.animationName === 'agt-compose-streamer' && light.animationDuration === '14s', `The composer's light runs round it as a task's does: ${light.animationName} ${light.animationDuration}`);
    const input = element<HTMLTextAreaElement>('.assistant-float textarea', view.host, 'The composer shows');
    assert(input.placeholder === 'What needs my attention first?', `It suggests what to ask: ${input.placeholder}`);
    press(input, 'Tab');
    await settle();
    assert(input.value === 'What needs my attention first?' && document.activeElement === input, 'Tab types the suggestion and stays in the composer');
    changeInput(input, '');
    await settle();
    press(input, 'ArrowRight');
    await settle();
    assert(input.value === 'What needs my attention first?', '→ types it too');
    changeInput(input, '');
    assert(view.host.querySelector('.assistant-talk') === null && top(view.host)?.dataset.card === 'approval:a1'
      && JSON.stringify(headers(view.host)) === '["Decision · 2 waiting"]', `A new conversation opens on what needs the user: ${JSON.stringify(headers(view.host))}`);
    assert(JSON.stringify(pills(view.host)) === JSON.stringify(['All', 'Decision2', 'Results', 'Today0/2', 'My work']),
      `A result one click from done is a decision, zero counts hide, an empty Running leaves the row, and All and Results have none: ${JSON.stringify(pills(view.host))}`);
    assert(selected(view.host) === undefined, 'No pill is open on the conversation');
    pill(view.host, 'today')?.click();
    await settle();
    assert(view.host.querySelector('.assistant-today .today-pick') !== null && selected(view.host) === 'Today0/2', 'Today opens the picks under the pills');
    pill(view.host, 'today')?.click();
    await settle();
    assert(view.host.querySelector('.assistant-today') === null && selected(view.host) === undefined, 'The open pill again goes back to the conversation');
    pill(view.host, 'decision')?.click();
    await settle();
    assert(top(view.host)?.dataset.card === 'approval:a1' && cards(view.host).length === 2, 'Decision lists its cards, the expiring approval first');
    view.host.querySelector<HTMLButtonElement>('.assistant-backdrop')?.click();
    assert(Number(view.calls.closed) === 1 && view.host.querySelector('.assistant-float') === null, 'A click beside it closes it');
  }
  finally { view.dispose(); }
}

async function showsTheDayOnceTheUserTalks(): Promise<void> {
  const view = mount();
  try {
    await settle();
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    const talk = element<HTMLElement>('.assistant-talk', view.host, 'Sending shows the conversation');
    const order = [...talk.querySelectorAll('.agt-user, .assistant-reply, .assistant-receipt')].map(node => node.className);
    assert(JSON.stringify(order) === JSON.stringify(['agt-user', 'assistant-reply', 'assistant-receipt', 'assistant-receipt is-refused']), `The day in order: ${JSON.stringify(order)}`);
    assert(/^\d{1,2}:\d{2}$/.test(talk.querySelector('.assistant-time')?.textContent ?? ''), 'A message is headed by its time');
    const refusal = talk.querySelector<HTMLElement>('.assistant-receipt.is-refused');
    assert(refusal?.querySelector('.assistant-receipt__text')?.textContent === 'Use the buttons: this one runs outside the sandbox ↓'
      && refusal.title.includes('“allow it”') && refusal.querySelector('button') === null,
      `A refusal is one line pointing down at the card, its words in its tooltip: ${refusal?.textContent}`);
    assert(top(view.host)?.dataset.card === 'approval:a1', 'A refusal that points down at the buttons shows the decisions under the conversation');
    assert(/^Sent at \d{1,2}:\d{2}$/.test(talk.querySelector('.agt-user__bubble')?.getAttribute('title') ?? ''), 'A message keeps its time on hover');
    const links = [...talk.querySelectorAll<HTMLAnchorElement>('.assistant-reply a')].map(link => link.textContent);
    assert(JSON.stringify(links) === JSON.stringify(['#31377', 'task']), `Both refs link, bare or not: ${JSON.stringify(links)}`);
    const receipt = talk.querySelector<HTMLElement>('.assistant-receipt');
    assert(receipt?.querySelector('.assistant-receipt__text')?.textContent === 'Started “Expose snapshot id in metadata” · owner/repository · Claude Code Opus 5.5 · Auto-Draft PR',
      `A start says where it runs, on one line: ${receipt?.textContent}`);
    assert(receipt?.title.includes('“start the snapshot id one”') === true, 'A receipt keeps the exact words it acted on in its tooltip');
    buttonIn(receipt, 'Stop work…')?.click();
    await settle();
    assert(view.calls.cancelled.length === 0, 'Stop asks first');
    buttonIn(document.querySelector('dialog.sh-confirm-dialog'), 'Stop work')?.click();
    await settle();
    assert(JSON.stringify(view.calls.cancelled) === '["turn-9"]' && receipt.textContent?.includes('Stopped') === true, 'Stop cancels the first turn');
    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { talk.querySelector<HTMLAnchorElement>('.assistant-reply a')?.click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' }]), `A reply ref opens its pull request: ${JSON.stringify(opened)}`);
    assert(Number(view.calls.closed) === 1, 'Opening something closes the Assistant over it');
    view.render(true);
    await settle();
    assert(view.host.querySelector('.assistant-talk') !== null, 'Opened again soon after, the conversation is still there');
    enter(type(view.host, 'and the task?'));
    await settle();
    buttonIn(view.host.querySelector('.assistant-receipt'), 'Open')?.click();
    assert(window.location.hash === workspaceAgentTaskRoute('ws1', 't9'), `Open goes to the started task: ${window.location.hash}`);
  }
  finally { view.dispose(); }
}

async function landsOnWhatNeedsYou(): Promise<void> {
  const clear = (host: HTMLElement) => host.querySelector('.assistant-clear')?.textContent ?? null;
  let updatedAt = ago(5 * 24 * 60);
  const quiet = mount(VIEW, 0, [], [], undefined, undefined, {
    listAssistantConversations: async () => [{ id: 'c-last', title: 'What changed in the retry task?', updatedAt, running: false }],
  });
  try {
    await settle();
    assert(clear(quiet.host) === 'Nothing needs you right now.' && headers(quiet.host).length === 0 && top(quiet.host) === null,
      `With nothing waiting, the landing says so in one line: ${quiet.host.querySelector('.assistant-body')?.textContent}`);
    assert(quiet.host.querySelector('.assistant-list') === null && quiet.host.querySelector('button[aria-label="Conversations"]') !== null,
      'A conversation from an earlier day stays in the history, off the landing');
    updatedAt = new Date().toISOString();
    quiet.render(false);
    quiet.render(true);
    await settle();
    assert(JSON.stringify(headers(quiet.host)) === '["Last conversation"]'
      && quiet.host.querySelector('.assistant-list .assistant-line__text')?.textContent === 'What changed in the retry task?',
      `Today's conversation is one line away, under the quiet line: ${JSON.stringify(headers(quiet.host))}`);
  }
  finally { quiet.dispose(); }

  const rows = Array.from({ length: 2 }, (_, index) => ({ ...notice(`finished:turn-${index + 3}`, 'TURN_FINISHED', `task-${index + 3}`, `Results task ${index + 3}`),
    occurredAt: `2026-10-16T07:0${index}:00Z` }));
  publishShownWork([{ key: 'home-1', source: 'pr', label: 'owner/repository#12', title: 'Retry flaky uploads', updatedAt: '2026-10-16T07:00:00Z',
    target: { kind: 'PULL', repo: 'owner/repository', number: 12, workspaceId: 'ws1', id: null, connectionId: null, cloudId: null }, task: null, running: null,
    prs: [], lane: 'needs', next: null, decision: null, keys: ['home-1'], ended: null, repos: ['owner/repository'], agents: [] } as WorkItem]);
  const view = mount(VIEW, 0, [...NOTICES, ...rows], [RUNNING]);
  try {
    await settle();
    assert(JSON.stringify(headers(view.host)) === '["Decision · 2 waiting","My work","Running · 1"]' && clear(view.host) === null,
      `The landing holds what waits on the user, decisions first, and leaves FYI to Results: ${JSON.stringify(headers(view.host))}`);
    const folds = [...view.host.querySelectorAll<HTMLElement>('.assistant-fold')];
    assert(JSON.stringify(folds.map(each => each.textContent)) === '["1 needs you","1 running · all fine"]'
      && getComputedStyle(folds[0].querySelector('svg') as Element).animationName === 'none',
      `My work and Running fold to a line each, and only Running's icon spins: ${JSON.stringify(folds.map(each => each.textContent))}`);
    folds[0].click();
    await settle();
    assert(selected(view.host) === 'My work' && view.host.querySelector('.mw-lane.is-focused')?.getAttribute('aria-label') === 'Needs you',
      'The My work line opens its Needs you lane');
    pill(view.host, 'mywork')?.click();
    await settle();
    enter(type(view.host, 'allow it'));
    await settle();
    assert(JSON.stringify(view.calls.sent[0][2]) === '["approval:a1","finished:turn-2"]' && view.host.querySelector('.assistant-talk') !== null,
      `A message from the landing carries its decisions and opens the conversation: ${JSON.stringify(view.calls.sent[0][2])}`);
  }
  finally {
    publishShownWork(null);
    view.dispose();
  }
}

async function opensOneViewAtATime(): Promise<void> {
  const view = mount({ ...VIEW, items: VIEW.items.slice(0, 3) });
  try {
    await settle();
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    assert(view.host.querySelector('.assistant-talk') !== null && top(view.host) === null && selected(view.host) === undefined,
      'The conversation shows alone, no pill open');
    pill(view.host, 'decision')?.click();
    await settle();
    assert(top(view.host)?.dataset.card === 'approval:a1' && selected(view.host) === 'Decision2' && view.host.querySelector('.assistant-talk') === null,
      'A pill opens its view in the conversation’s place');
    enter(type(view.host, 'allow it'));
    await settle();
    assert(JSON.stringify(view.calls.sent[1][2]) === '["approval:a1","finished:turn-2"]', `The decisions on screen go with the message: ${JSON.stringify(view.calls.sent[1][2])}`);
    assert(view.host.querySelector('.assistant-talk') !== null && top(view.host) === null, 'Sending goes back to the conversation');
    enter(type(view.host, 'thanks'));
    await settle();
    assert(JSON.stringify(view.calls.sent[2][2]) === '[]', `Decisions off screen are not sent: ${JSON.stringify(view.calls.sent[2][2])}`);
  }
  finally { view.dispose(); }
}

async function answersWithTheTasksButtons(): Promise<void> {
  const view = mount();
  try {
    await settle();
    pill(view.host, 'decision')?.click();
    await settle();
    const card = element<HTMLElement>('.assistant-card[data-card="approval:a1"]', view.host, 'The approval shows');
    assert(card.querySelector('.assistant-card__verdict')?.textContent === 'Claude asks to run a command.'
      && card.querySelector('.assistant-card__source')?.textContent === 'Metadata cache · owner/repository'
      && card.querySelector('.assistant-card__agent [data-brand="claude"]') !== null
      && card.querySelector('.assistant-card__subject')?.getAttribute('aria-label') === 'Development task'
      && card.querySelector('.assistant-chip-e .assistant-mono')?.textContent === './mvnw -pl :catalog test -Dtest=TestIcebergSnapshotId'
      && card.querySelector('.assistant-state')?.textContent === 'Approval' && card.dataset.strip === 'decide',
      `It says who asks to run what, for which task, and what it waits for: ${card.textContent}`);
    const allow = element<HTMLButtonElement>('.assistant-card button[aria-label="Allow once: Run the focused Maven test"]', view.host, 'The approval shows the task’s own buttons');
    allow.click();
    await settle();
    assert(JSON.stringify(view.calls.resolved) === JSON.stringify([['a1', 'ALLOW', null]]), `Allow once reaches the task: ${JSON.stringify(view.calls.resolved)}`);
    assert(JSON.stringify(view.calls.answered) === '["a1"]', 'The answer leaves a receipt in the conversation');
    assert(view.host.querySelector('.agt-appr') === null && selected(view.host) === 'Decision1', 'An answered card leaves, and Decision keeps the result still waiting on a click');
    const result = top(view.host);
    assert(result?.textContent?.includes('Retry commit on conflict') === true && result.querySelector('.assistant-card__verdict')?.textContent === 'Retried the commit on a conflict with backoff.'
      && buttonIn(result, 'Mark PR #58 ready') !== undefined && result.querySelector('.assistant-state')?.textContent === 'Mark ready',
      `A result in Decision leads with the agent's own outcome and names its next step: ${result?.textContent}`);
    buttonIn(result, 'Dismiss')?.click();
    await settle();
    assert(top(view.host) === null && view.host.textContent?.includes('Dismissed · Retry commit on conflict') && view.calls.removed.length === 0,
      'Dismiss folds the card to a line and waits before its notice goes');
    buttonIn(view.host.querySelector('.assistant-receipt'), 'Undo')?.click();
    await settle();
    buttonIn(top(view.host), 'Open task')?.click();
    await settle();
    assert(JSON.stringify(view.calls.opened) === '["finished:turn-2"]' && view.calls.removed.length === 0, 'Undo brings the card back, and it opens its task');
    assert(Number(view.calls.closed) === 1, 'Opening a notice closes the Assistant');
  }
  finally { view.dispose(); }
  const alone = mount(VIEW, 0, [NOTICES[0]]);
  try {
    await settle();
    pill(alone.host, 'decision')?.click();
    await settle();
    element<HTMLButtonElement>('.assistant-card button[aria-label="Allow once: Run the focused Maven test"]', alone.host, 'The approval shows the task’s own buttons').click();
    await settle();
    assert(selected(alone.host) === undefined, 'With nothing else waiting, the answer empties Decision, which hands back to the conversation');
    assert(JSON.stringify(pills(alone.host)) === JSON.stringify(['All', 'Results', 'Today0/2', 'My work']), `An emptied Decision leaves the row: ${JSON.stringify(pills(alone.host))}`);
  }
  finally { alone.dispose(); }
}

async function sendsWithWhatIsShown(): Promise<void> {
  const view = mount(VIEW, 1);
  try {
    await settle();
    pill(view.host, 'decision')?.click();
    await settle();
    const input = type(view.host, 'allow it');
    enter(input);
    await settle();
    assert(view.host.querySelector('.assistant-error')?.textContent === 'The backend is busy', 'A failed send says why');
    assert(input.value === 'allow it', 'A failed send keeps the draft');
    enter(input);
    await settle();
    const [first, second] = view.calls.sent;
    assert(JSON.stringify(first.slice(1, 4)) === JSON.stringify(['allow it', ['approval:a1', 'finished:turn-2'], 'pr:owner/repository#31377']),
      `A message carries the cards on screen and what is on screen: ${JSON.stringify(first)}`);
    assert(second[4] === first[4] && second[0] === first[0], 'Sending the same words again reuses the key, in the same conversation');
    assert(String(input.value) === '' && view.host.querySelector('.assistant-error') === null, 'A sent message clears the draft');
    view.host.querySelector<HTMLButtonElement>('.assistant-chip button')?.click();
    await settle();
    assert(view.host.querySelector('.assistant-chip') === null, 'The chip can be left out');
    pill(view.host, 'today')?.click();
    enter(type(view.host, 'and the next one?'));
    await settle();
    assert(view.calls.sent[2][3] === null && view.calls.sent[2][4] !== first[4], `A removed chip sends no screen, with a new key: ${JSON.stringify(view.calls.sent[2])}`);
    assert(JSON.stringify(view.calls.sent[2][2]) === '[]' && view.calls.sent[2][0] === first[0], 'With the agenda showing, no card is on screen; the conversation goes on');
    assert(view.host.querySelector('.assistant-chip') !== null, 'The chip comes back for the next message');
    // Slack's Ask about this opens with what it is about as a chip and its question typed, unsent.
    const words = '@slack About the Slack thread https://acme.slack.com/archives/C1/p2: ';
    view.render(true, { conversation: 'slack-ask', draft: 'What does this thread need from me?', about: { kind: 'slack', name: '#builds', detail: 'thread', words } });
    await settle();
    const about = view.host.querySelector('.assistant-float .ctx-chip');
    assert(about?.textContent === '#buildsthread' && about.querySelector('svg') !== null && String(input.value) === 'What does this thread need from me?' && view.calls.sent.length === 3,
      `The chip names it and the question waits in the box: ${about?.textContent} "${input.value}"`);
    enter(input);
    await settle();
    assert(view.calls.sent[3][0] === 'slack-ask' && view.calls.sent[3][1] === `${words}What does this thread need from me?`
      && view.host.querySelector('.assistant-float .ctx-chip') === null, `Sending puts the chip's words in front, once: ${JSON.stringify(view.calls.sent[3])}`);
    press(input, 'Escape');
    assert(Number(view.calls.closed) === 1, 'Escape closes the Assistant');
  }
  finally { view.dispose(); }
}

async function sendsWordsToARepository(): Promise<void> {
  let repositories = [workspaceFixture({ id: 'ws2', monitoredOwner: 'acme', monitoredRepo: 'gateway' }),
    workspaceFixture({ id: 'ws1', monitoredOwner: 'owner', monitoredRepo: 'repository' }),
    workspaceFixture({ id: 'ws4', monitoredOwner: 'fork', monitoredRepo: 'gateway' })];
  // Home's list, so My work reads none of these repositories.
  publishShownWork([]);
  const view = mount(VIEW, 0, NOTICES, [], undefined, undefined, { listWorkspaces: async () => repositories } as unknown as Partial<Bridge>);
  const options = () => [...view.host.querySelectorAll('.agt-mentions [role="option"]')].map(option => option.textContent ?? '');
  try {
    await settle();
    const input = type(view.host, '@re');
    await settle();
    assert(JSON.stringify(options()) === '["@repo-Send this message to a watched repository"]', `@ offers only @repo-: ${options()}`);
    enter(input);
    await settle();
    assert(input.value === '@repo-' && JSON.stringify(options()) === '["owner/repository","acme/gateway","fork/gateway"]',
      `@repo- lists the watched repositories, the one on screen first: ${input.value} ${options()}`);
    type(view.host, '@repo-gate');
    await settle();
    assert(JSON.stringify(options()) === '["acme/gateway","fork/gateway"]', `Typing filters by any part of the name: ${options()}`);
    type(view.host, '@repo-acme/gate');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-acme/gateway ' && view.calls.sent.length === 0, `A name two repositories share keeps its owner: ${input.value}`);
    type(view.host, '@repo-');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-repository ' && view.calls.sent.length === 0, `Choosing a repository adds its name without sending: ${input.value}`);
    type(view.host, `${input.value}fix #7, keep it small`);
    await settle();
    assert(view.host.querySelector('.agt-mentions') === null, 'Words after the repository close the list');
    enter(input);
    await settle();
    assert(view.calls.sent[0]?.[1] === '@repo-repository fix #7, keep it small', `Enter sends the words for the repository: ${view.calls.sent[0]}`);
    type(view.host, '@repo-repository /co');
    await settle();
    assert(JSON.stringify(options()) === '["/contributeFind one small, worthwhile improvement"]', `/ after the repository offers contribute: ${options()}`);
    enter(input);
    await settle();
    assert(String(input.value) === '@repo-repository /contribute '
      && JSON.stringify(options().map(text => /^[a-z]+/.exec(text)?.[0])) === '["bug","performance","cleanup","tests","docs"]',
      `After /contribute, it offers its focus words: ${input.value} ${options()}`);
    type(view.host, '/co');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '/contribute ' && JSON.stringify(options()) === '["owner/repository","acme/gateway","fork/gateway"]',
      `/contribute first asks for a repository: ${input.value} ${options()}`);
    type(view.host, '/contribute @repo-ository');
    await settle();
    enter(input);
    await settle();
    assert(String(input.value) === '/contribute @repo-repository ' && options().length === 5, `Then its focus words: ${input.value} ${options()}`);
    type(view.host, '/contribute @repo-repository cl');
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
    type(view.host, '@repo-');
    await settle();
    assert(JSON.stringify(options()) === '["acme/new-project"]', `Returning to the composer refreshes watched repositories: ${options()}`);
  }
  finally {
    view.dispose();
    publishShownWork(null);
  }
  const fixture = createFixtureRoot();
  const requests: AssistantRequest[] = [];
  const listen = (event: Event) => requests.push((event as CustomEvent<AssistantRequest>).detail);
  window.addEventListener('shifting:assistant-open', listen);
  try {
    flushSync(() => fixture.root.render(<HomeComposer />));
    const input = element<HTMLTextAreaElement>('.assistant-home textarea', fixture.host, 'Home has its composer');
    input.focus();
    changeInput(input, '/contribute ');
    await settle();
    enter(input);
    await settle();
    assert(input.value === '/contribute @repo-new-project ' && requests.length === 0, 'Home completes the repository without sending');
    enter(input);
    await settle();
    assert(Number(requests.length) === 1 && requests[0].message === '/contribute @repo-new-project' && String(input.value) === '',
      'Home sends the command to the Assistant when no optional focus is selected');
  }
  finally { window.removeEventListener('shifting:assistant-open', listen); fixture.dispose(); }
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
    type(view.host, `${input.value}with jira:ice`);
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

async function showsRunningTasksAndAll(): Promise<void> {
  const rows = Array.from({ length: 3 }, (_, index) => ({ ...notice(`finished:turn-${index + 3}`, 'TURN_FINISHED', `task-${index + 3}`, `Results task ${index + 3}`),
    occurredAt: `2026-10-16T07:0${index}:00Z` }));
  const view = mount(VIEW, 0, [...NOTICES, ...rows], [RUNNING]);
  try {
    await settle();
    // What is one click from done waits in Decision; the three with nothing to do yet wait quietly in Results, which has no count.
    assert(JSON.stringify(pills(view.host)) === JSON.stringify(['All', 'Decision2', 'Running1', 'Results', 'Today0/2', 'My work']), `Running tasks count: ${JSON.stringify(pills(view.host))}`);
    view.render(false);
    view.render(true, { view: 'running' });
    await settle();
    assert(selected(view.host) === 'Running1' && top(view.host)?.querySelector('.assistant-card__verdict')?.textContent === 'Expose snapshot id in metadata',
      'Opened on Running from Home, it waits for the first read rather than closing the view');
    view.render(false);
    view.render(true);
    await settle();
    const input = element<HTMLTextAreaElement>('.assistant-float textarea', view.host, 'The composer shows');
    press(input, 'Tab');
    await settle();
    assert(input.value === 'What needs my attention first?', 'Tab in an empty composer types the suggestion');
    press(input, 'Tab');
    await settle();
    assert(document.activeElement === pill(view.host, 'all'), `With words in it, Tab moves on to the first pill: ${document.activeElement?.textContent}`);
    pill(view.host, 'all')?.click();
    await settle();
    const sections = headers(view.host);
    assert(JSON.stringify(sections) === '["Decision · 2 waiting","Running · 1","FYI · 3"]', `All is one scroll in groups, decisions first: ${JSON.stringify(sections)}`);
    const today = view.host.querySelector('.assistant-today');
    assert(today !== null && today.compareDocumentPosition(view.host.querySelectorAll('.assistant-section')[2]) === Node.DOCUMENT_POSITION_PRECEDING,
      'Today\'s picks follow what runs and the results');
    const outsideToday = cards(view.host).filter(each => each.closest('.assistant-today') === null).length;
    assert(view.host.querySelector('.assistant-fold') === null && outsideToday === 6 && view.host.querySelectorAll('.assistant-today .assistant-card').length === 1
      && view.host.querySelectorAll('.assistant-today .pick-row').length === 1,
      `All shows one decision, the running task, four results and today's two picks, one open as its card: ${outsideToday}`);
    pill(view.host, 'running')?.click();
    await settle();
    assert(selected(view.host) === 'Running1' && headers(view.host)[0] === 'Running', `Running opens under its name, with a way back: ${JSON.stringify(headers(view.host))}`);
    const card = top(view.host);
    assert(card?.querySelector('.assistant-card__verdict')?.textContent === 'Expose snapshot id in metadata'
      && card.querySelector('.assistant-card__source')?.textContent === 'owner/repository · #31377', `A running task names where it runs: ${card?.textContent}`);
    assert(card?.querySelector('.assistant-card__line [aria-label="Review task"] .lucide-eye') instanceof SVGElement,
      'The review shows the eye icon alongside the pull request number');
    assert(/^IcebergMetadata\.java · 1\ds$/.test(card?.querySelector('.assistant-chip-e')?.textContent ?? ''),
      `It shows its current step and how long it has run: ${card?.querySelector('.assistant-chip-e')?.textContent}`);
    history = [...history, step(2, '/bin/zsh -lc "./mvnw -pl :catalog test"', 'OTHER', null)];
    // A return to the app reads the task at once, rather than at its next poll.
    document.dispatchEvent(new Event('visibilitychange'));
    await settle();
    assert(card?.querySelector('.assistant-chip-e')?.textContent?.startsWith('./mvnw -pl :catalog test') === true,
      `A new step replaces the last one: ${card?.querySelector('.assistant-chip-e')?.textContent}`);
    history = [...history, step(3, '/bin/zsh -lc "./benchmarks/run --maps default,capacity-sized,entry-sized --split-sizes 1,8,64,512 --report allocations"', 'OTHER', null)];
    document.dispatchEvent(new Event('visibilitychange'));
    await settle();
    const chip = card?.querySelector<HTMLElement>('.assistant-chip-e');
    assert(card !== null && card !== undefined && chip !== null && chip !== undefined && chip.getBoundingClientRect().right <= card.getBoundingClientRect().right
      && chip.title.startsWith('./benchmarks/run'), `A long step stays inside its card, whole on hover: ${chip?.getBoundingClientRect().right} of ${card?.getBoundingClientRect().right}`);
    assert(buttonIn(card, 'Stop work…') === undefined, 'A review has no Stop here');
    buttonIn(card, 'Open')?.click();
    assert(window.location.hash === workspaceReviewTaskRoute('ws1', 'r7') && Number(view.calls.closed) === 1, `Open goes to the running task: ${window.location.hash}`);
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

/** Home's review card as the results scenario drew it, kept for its screenshot. */
let homeReview = '';

async function drawsResultsWithTheirEvidence(): Promise<void> {
  const posted: unknown[][] = [];
  const sentWords: unknown[][] = [];
  const asks: unknown[][] = [];
  let refuseAsk = true;
  const manualPath = 'src/stats/RefreshPlannerCache.ts';
  const manualDiff = { filename: manualPath, status: 'added', additions: 4, deletions: 0,
    patch: '@@ -0,0 +1,4 @@\n+export function refreshPlannerCache() {\n+  resetStats();\n+  refreshCache();\n+}' };
  let full = FULL_REVIEW;
  let submittedAt: string | null = null;
  const notice = previewed(FINISHED_REVIEW, FINISHED_REVIEW.id);
  const notices = [notice, DRAFTED, FAILED];
  let draft = reviewDraftFixture({ repo: full.repo, number: full.number, version: 1, items: [
    { id: 'item-f4', source: 'AGENT_FINDING', findingId: 'f4', findingRevision: 1, commitId: REVIEWED.reviewedHead,
      path: 'src/stats/cache.spec.ts', side: 'RIGHT', line: 12, startLine: null, body: 'Existing agent draft', included: true, published: false, publication: null },
  ] });
  const view = mount(VIEW, 0, notices, [], undefined, undefined, {
    readNoticeDigests: requests => digests({ ...RESULT_DIGESTS, [notice.id]: { ...RESULT_DIGESTS[notice.id], review: { ...REVIEWED, submittedAt } } })(requests),
    getAgentReview: async () => ({ ...full, draft }),
    askAgentReview: async (...args: unknown[]) => {
      asks.push(args);
      if (refuseAsk) throw new Error('The reviewer is not running');
      return { ...full, draft };
    },
    getReviewDraft: async () => draft,
    addReviewDraftFinding: async (_repo, _number, version, _reviewId, findingId) => {
      assert(version === draft.version && findingId === 'f1', 'Adding stages exactly the finding the user selected at the saved version');
      draft = { ...draft, version: draft.version + 1, items: [...draft.items, { id: 'item-f1', source: 'AGENT_FINDING', findingId, findingRevision: 1,
        commitId: REVIEWED.reviewedHead, path: 'src/stats/cache.ts', side: 'RIGHT', line: 142, startLine: null, body: 'Saved finding', included: true, published: false, publication: null }] };
      return draft;
    },
    addReviewDraftComment: async (_repo, _number, version, comment) => {
      assert(version === draft.version, 'Manual comments edit the same draft at the saved version');
      draft = { ...draft, version: draft.version + 1, items: [...draft.items, { ...comment, id: 'manual', source: 'MANUAL',
        findingId: null, findingRevision: null, included: true, published: false, publication: null }] };
      return draft;
    },
    editReviewDraftComment: async (_repo, _number, version, itemId, body, included) => {
      assert(version === draft.version && itemId === 'manual', 'Editing on Home changes only the selected manual draft item');
      draft = { ...draft, version: draft.version + 1, items: draft.items.map(item => item.id === itemId ? { ...item, body, included } : item) };
      return draft;
    },
    saveReviewDraft: async (_repo, _number, version, body, event) => {
      assert(version === draft.version, 'The same review draft is saved before publishing');
      return (draft = { ...draft, body, event, version: draft.version + 1 });
    },
    submitReviewDraft: async (...args) => {
      assert(args[2] === draft.version, 'The saved draft supplies the submission version');
      posted.push(args);
      draft = { ...draft, body: '', event: 'COMMENT', version: draft.version + 1, items: draft.items.map(item => ({ ...item, published: true })) };
      full = { ...full, findings: full.findings.map(finding => finding.id === 'f1' || finding.id === 'f4'
        ? { ...finding, state: 'RESOLVED', version: finding.version + 1 } : finding) };
      submittedAt = new Date().toISOString();
      return draft;
    },
    fetchPullRequestDetailByRef: async () => prDetail({ repo: full.repo, number: full.number, headSha: REVIEWED.reviewedHead }),
    fetchPrDiffFiles: async () => [manualDiff],
    fetchPrDiffCommits: async () => [{ sha: REVIEWED.reviewedHead, parentSha: 'parent', message: 'Add a cache helper', author: null, authoredAt: null }],
    getWorkspace: async () => workspaceFixture({ id: full.workspaceId }),
    sendWordsToTask: async (...args: unknown[]) => { sentWords.push(args); return { queued: false }; },
  });
  const home = createFixtureRoot('main');
  home.host.className = 'home-main';
  const today: TodayAgenda = { agenda: { ...AGENDA, items: [], waiting: [] }, error: null, mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {} };
  // Home with its panel on Finished.
  const renderHome = (enabled = true) => flushSync(() => home.root.render(<AskProvider enabled={enabled} viewer={null}><div className="mw-home">
    <UpFront notices={[notice]} today={today} recap={null} rate={() => {}} work={[]} />
    <HomeComposer />
  </div><FinishedList today={today} notices={[notice]} /></AskProvider>));
  try {
    await settle();
    assert(pill(view.host, 'decision')?.textContent === 'Decision2' && pill(view.host, 'finished')?.textContent === 'Results',
      `Findings to post and a failed turn wait on the user, and checks still running never count: ${JSON.stringify(pills(view.host))}`);
    pill(view.host, 'finished')?.click();
    await settle();
    assert(JSON.stringify(headers(view.host)) === '["Results","FYI · 1"]', `Results keeps what needs nothing from the user: ${JSON.stringify(headers(view.host))}`);
    const [drafted] = cards(view.host);
    assert(drafted.dataset.strip === 'fyi' && drafted.querySelector('.assistant-card__verdict')?.textContent === 'Updated the install guide for the new flags.'
      && drafted.querySelector('.assistant-evidence')?.textContent === 'Draft2/3 running+42−7' && drafted.querySelector('.assistant-button.is-primary') === null
      && drafted.querySelector('.assistant-state')?.textContent === 'Result', `A draft with checks running waits as a plain result with no primary: ${drafted.textContent}`);
    pill(view.host, 'decision')?.click();
    await settle();
    assert(JSON.stringify(headers(view.host)) === '["Decision"]', `Decision holds both: ${JSON.stringify(headers(view.host))}`);
    // Neither expires, so the one waiting longest leads.
    const [failed, review] = cards(view.host);
    assert(review.querySelector('.assistant-state')?.textContent === 'Review' && failed.querySelector('.assistant-state')?.textContent === 'Failed',
      `A result in Decision names the call it waits on, not Result: ${review.querySelector('.assistant-state')?.textContent} ${failed.querySelector('.assistant-state')?.textContent}`);
    const bold = [...view.host.querySelectorAll('.assistant-card *')].filter(node => Number(getComputedStyle(node).fontWeight) > 400).map(node => node.className);
    assert(bold.length === 0, `Nothing in a card is bold: ${bold.join(', ')}`);
    assert(review.dataset.strip === 'decide' && review.querySelector('.assistant-card__verdict')?.textContent === '5 findings. Statistics go stale after a write.'
      && review.querySelector('.assistant-card__source')?.textContent === 'PR #42 Cache table statistics between queries · acme/warehouse · @maria · Review'
      && review.querySelector('.assistant-card__agent')?.getAttribute('aria-label') === 'Claude',
      `A review leads with its verdict and where it comes from: ${review.textContent}`);
    const chips = [...review.querySelectorAll('.assistant-evidence .assistant-chip-e')].map(chip => [chip.textContent, chip.getAttribute('title')]);
    assert(JSON.stringify(chips) === JSON.stringify([['1 high', '1 open high-severity finding'], ['1 medium', '1 open medium-severity finding'],
      ['1 low', '1 open low-severity finding'], ['2 other', '2 open findings with no severity, such as nits'], ['6/6 files', 'Read 6 of the 6 changed files'],
      ['pnpm test', 'pnpm test --filter stats · exit 0']]),
      `Evidence is counts and names that add up to the headline, the sentence in each tooltip: ${JSON.stringify(chips)}`);
    const box = element<HTMLElement>('.assistant-finding', review, 'The most severe finding shows in full');
    const place = element<HTMLButtonElement>('.assistant-path', box, 'The finding says where it is');
    assert(box.textContent?.includes('F-1') && place.textContent === 'cache.ts:142' && place.title === 'Open src/stats/cache.ts:142',
      `It names the file and line, the whole path in its tooltip: ${place.textContent} ${place.title}`);
    const said = element<HTMLElement>('.assistant-finding__body', box, 'The finding explains itself');
    assert(said.textContent === 'A write does not drop the cached statistics, so the next query plans with old row counts. Call cache.invalidate(table) after commit().'
      && said.querySelectorAll('code').length === 2 && said.title.includes('statistics-refresh-interval'), `Two sentences at most, with their code: ${said.textContent}`);
    const row = element<HTMLElement>('.assistant-finding-row', review, 'The others wait one line each');
    assert(row.querySelector('.assistant-finding-row__place')?.textContent === 'TableStatisticsCacheInvalidation.java:88'
      && (row.querySelector('.assistant-finding-row__title')?.getBoundingClientRect().width ?? 0) > 120, `A long path never hides a finding's title: ${row.textContent}`);
    const body = element<HTMLElement>('.assistant-body', view.host, 'Decision scrolls');
    const wide = [body, ...cards(view.host), ...view.host.querySelectorAll<HTMLElement>('.assistant-finding, .assistant-finding-row')].filter(node => node.scrollWidth > node.clientWidth + 1);
    assert(wide.length === 0, `Nothing is wider than its card, so the view never scrolls sideways: ${wide.map(node => node.className).join(', ')}`);
    const shownRows = () => [...review.querySelectorAll('.assistant-finding-row .assistant-mono.is-dim')].map(label => label.textContent);
    const more = element<HTMLButtonElement>('.assistant-more', review, 'More findings wait behind a button');
    // Read through a function: an assertion on the text itself would narrow it to the words it checked.
    const moreText = () => more.textContent;
    assert(JSON.stringify(shownRows()) === '["F-2","F-3"]' && moreText() === 'Show 2 more findings', `Three findings at most until asked: ${JSON.stringify(shownRows())}`);
    more.click();
    await settle();
    assert(JSON.stringify(shownRows()) === '["F-2","F-3","F-4","F-5"]' && moreText() === 'Show fewer findings', `The rest show on request: ${JSON.stringify(shownRows())}`);
    more.click();
    await settle();
    const acts = [...box.querySelectorAll<HTMLButtonElement>('.assistant-finding__actions button')];
    assert(acts.length === 4 && acts.every(act => act.classList.contains('assistant-button') && getComputedStyle(act).borderTopStyle === 'solid'),
      `A finding's own actions read as buttons: ${acts.map(act => act.className).join(', ')}`);
    buttonIn(box, 'Walkthrough')?.click();
    await settle();
    const parts = () => [...box.querySelectorAll<HTMLElement>('.assistant-walk__card')];
    assert(JSON.stringify(parts().map(part => part.querySelector('.assistant-walk__head')?.textContent)) === JSON.stringify(['Input', 'Step 1src/stats/cache.ts:142',
      'Step 2src/stats/planner.ts:30', 'Expected', 'Actual (executed at head)', 'Fix']) && parts()[1].querySelector('pre')?.textContent?.includes('cache.set(table, stats)')
      && box.querySelector('.assistant-ran')?.textContent === 'Ran it', `The walkthrough shows each part in a card of its own, then whether it ran: ${box.textContent}`);
    parts()[1].querySelector<HTMLButtonElement>('.assistant-walk__head')?.click();
    await settle();
    assert(parts()[1].querySelector('pre') === null && parts()[1].classList.contains('is-folded') && parts()[2].querySelector('pre') !== null, 'A part folds away on its own');
    assert(buttonIn(box, 'Request fix') === undefined && buttonIn(box, 'Post as comment') !== undefined, 'Someone else’s pull request has no task to send a fix to');
    assert(failed.dataset.strip === 'failed' && failed.querySelector('.assistant-card__verdict')?.textContent === 'The last turn failed. The task is still open.'
      && failed.querySelector('.assistant-line-e')?.textContent === '2 checks failing' && buttonIn(failed, 'Retry') !== undefined, `A failure says what failed in its own words: ${failed.textContent}`);
    renderHome();
    await until(() => buttonIn(home.host, 'Submit review (1)') !== undefined && home.host.querySelectorAll('.private-comment').length === 5,
      'Home opens the waiting review with its private comments, a box each');
    homeReview = home.host.innerHTML;
    const reviewed = { kind: 'pull', repo: 'acme/warehouse', number: 42, workspaceId: notice.workspaceId };
    const fromReview = opensFromSheet(element<HTMLElement>('.assistant-card.is-sheet', home.host, 'Home draws the review as a sheet'));
    assert(fromReview === JSON.stringify([reviewed, reviewed]), `The review card's number and title each open its pull request: ${fromReview}`);
    assert(draft.items.map(item => item.id).join() === 'item-f4' && buttonIn(home.host, 'Submit review (1)') !== undefined,
      'Home starts with the existing saved agent draft in the count');
    // Reply on a comment makes it what the composer asks: its questions go straight to its reviewer, and back with the reason when it cannot take them.
    const open = () => buttonIn(element<HTMLElement>('.private-comment', home.host, 'Home has the most severe comment'), 'Reply')?.click();
    open();
    await until(() => home.host.querySelector('.private-comment.is-here') !== null && home.host.querySelector('.assistant-home .private-chip') !== null,
      'Reply puts the comment in the composer');
    assert(askAbout(home.host) === null && askPeople(home.host).length === 1 && askWho(home.host) === 'Reviewer'
      && askInput(home.host).placeholder === 'Ask the reviewer, or say how to change the words' && document.activeElement === askInput(home.host),
      `Home's composer asks its reviewer about it: ${home.host.querySelector('.assistant-home')?.textContent} "${askInput(home.host).placeholder}"`);
    press(askInput(home.host), 'ArrowRight');
    await settle();
    assert(askInput(home.host).value === 'Ask the reviewer, or say how to change the words', `→ types any composer's hint: "${askInput(home.host).value}"`);
    changeInput(askInput(home.host), 'Are you sure about this one?');
    enter(askInput(home.host));
    await until(() => home.host.querySelector('.assistant-home [role="alert"]')?.textContent === 'The reviewer is not running', 'The composer says why it was not taken');
    assert(askInput(home.host).value === 'Are you sure about this one?', `The words come back: "${askInput(home.host).value}"`);
    refuseAsk = false;
    enter(askInput(home.host));
    await until(() => asks.length === 2, 'They are sent again');
    await settle();
    assert(JSON.stringify(asks.map(call => call.slice(0, 4))) === JSON.stringify(Array(2).fill([full.id, 'f1', 1, 'Are you sure about this one?'])) && asks[0][4] === asks[1][4],
      `Both times to the reviewer about that comment, under one key: ${JSON.stringify(asks)}`);
    assert(askInput(home.host).value === '' && home.host.querySelector('.assistant-home [role="alert"]') === null && home.host.querySelector('.private-comment.is-here') !== null,
      'The comment stays in the composer for the answer');
    element<HTMLButtonElement>('.private-chip [aria-label="Back to the whole review"]', home.host, 'The chip goes back to the whole review').click();
    await until(() => home.host.querySelector('.private-comment.is-here') === null, 'The comment can be left for the whole review');
    await settle();
    assert(askAbout(home.host) === 'About #42' && askWho(home.host) === 'Assistant', `Then the composer is about the card: ${askAbout(home.host)} ${askWho(home.host)}`);
    // With the Assistant off nothing else can be asked, but the reviewer still answers about its comments.
    renderHome(false);
    await settle();
    assert(home.host.querySelector('.assistant-home') === null, 'With the Assistant off there is nothing to ask about the card');
    open();
    await until(() => home.host.querySelector('.assistant-home') !== null, 'Its comments can still be asked about');
    assert(askPeople(home.host).map(person => person.textContent).join() === 'Reviewer' && home.host.querySelector('button.home-ask__about') === null
      && home.host.querySelector('.assistant-home [aria-label="Options"], .assistant-home [aria-label="Conversations"]') === null,
      `Only the reviewer answers, with no new conversation to start: ${home.host.querySelector('.assistant-home')?.textContent}`);
    press(askInput(home.host), 'Escape');
    renderHome();
    await settle();
    // A finding on Home is added from its Summary; the Assistant's card adds to the same draft.
    buttonIn(box, 'Add to my review')?.click();
    await until(() => buttonIn(home.host, 'Submit review (2)') !== undefined && buttonIn(review, 'Submit review (2)') !== undefined,
      'Adding a finding in the Assistant updates its draft count on Home too');
    const bridge = routedPullRequestBridge(window.bridge, full.workspaceId);
    await bridge.addReviewDraftComment(full.repo, full.number, draft.version, { path: manualPath, side: 'RIGHT', line: 3,
      startLine: 2, body: 'Manual draft from Changes', commitId: REVIEWED.reviewedHead });
    await settle();
    const pending = element<HTMLElement>('.pending-review-cards', home.host, 'Home shows the manual pending comment directly');
    assert(pending.textContent?.includes('Manual draft from Changes') && pending.textContent?.includes('RefreshPlannerCache.ts')
      && home.host.textContent?.includes('Existing agent draft') && buttonIn(home.host, 'Submit review (3)') !== undefined,
    'Home shows both saved texts and counts the new manual comment alongside agent findings');
    const excerpt = (host: ParentNode | null) => [...(host?.querySelectorAll('table.is-excerpt tbody tr') ?? [])].map(row =>
      [row.className, row.querySelector('.is-line')?.textContent, row.querySelector('.is-source code')?.textContent]);
    const expectedExcerpt = JSON.stringify([['is-add', '2', '  resetStats();'], ['is-add', '3', '  refreshCache();']]);
    assert(JSON.stringify(excerpt(pending)) === expectedExcerpt && JSON.stringify(excerpt(review.querySelector('.pending-review-cards'))) === expectedExcerpt,
      'Home and the Assistant show the exact two numbered added lines at the saved comment range');
    const manualTitle = pending.querySelector('summary .lrc__title.is-path');
    assert(manualTitle?.getAttribute('title') === manualPath && manualTitle.querySelector('bdi[dir="ltr"] code')?.textContent === manualPath,
      'The pending comment’s file heading uses the timeline’s full path layout');
    buttonIn(pending, 'Edit')?.click();
    await settle();
    changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Edit pending review comment"]', pending, 'Home can edit the manual comment'), 'Manual draft updated from Home');
    await settle();
    buttonIn(pending, 'Save')?.click();
    await settle();
    assert(pending.textContent?.includes('Manual draft updated from Home') && review.textContent?.includes('Manual draft updated from Home')
      && JSON.stringify(excerpt(pending)) === expectedExcerpt && posted.length === 0,
    'Editing on Home updates the shared body while preserving its anchored code and keeping the draft private');
    buttonIn(review, 'Submit review (3)')?.click();
    await settle();
    const assistantSheet = element<HTMLElement>('.pr-review-sheet', document.body, 'The review sheet opens over the Assistant');
    const editor = element<HTMLTextAreaElement>('textarea[aria-label="Review comment"]', assistantSheet, 'The shared sheet shows the review text');
    const bounds = editor.getBoundingClientRect();
    assert(assistantSheet.contains(document.elementFromPoint(bounds.left + 8, bounds.top + 8)), 'The review sheet sits above the floating Assistant');
    press(editor, 'Escape');
    await settle();
    assert(document.body.querySelector('.pr-review-sheet') === null && view.host.querySelector('.assistant-panel') !== null,
      'Escape closes the sheet and keeps the Assistant open');
    buttonIn(home.host, 'Submit review (3)')?.click();
    await settle();
    const sheet = element<HTMLElement>('.pr-review-sheet', document.body, 'Home opens the shared review sheet');
    assert(sheet.textContent?.includes('Saved finding') && sheet.textContent?.includes('Existing agent draft')
      && sheet.textContent?.includes('Manual draft updated from Home') && posted.length === 0,
    'The sheet previews all saved comments before explicit submission');
    buttonIn(sheet, 'Submit review')?.click();
    await settle();
    assert(JSON.stringify(posted) === JSON.stringify([['acme/warehouse', 42, 5, '', 'COMMENT', 'abc1234', 'ws1']])
      && draft.items.map(item => item.id).join() === 'item-f4,item-f1,manual' && draft.items.every(item => item.published),
      `Submission posts only the shared draft at its displayed revision: ${JSON.stringify(posted)}`);
    await until(() => !review.isConnected && home.host.querySelector('.private-comment') === null,
      'Both decision queues advance as soon as the successful submission is known');
    assert(document.body.querySelector('.pr-review-sheet') === null && view.host.querySelector('.assistant-panel') !== null
      && home.host.querySelector('.pending-review-cards') === null && full.findings.some(finding => finding.id === 'f2' && finding.state === 'OPEN'),
      'Submission closes the sheet cleanly and keeps omitted findings private');
    buttonIn(failed, 'Retry')?.click();
    await settle();
    assert(sentWords.length === 1 && sentWords[0][0] === 'task-6' && sentWords[0][1] === 'Try again.', `Retry sends the task the words to try again: ${JSON.stringify(sentWords)}`);
    pill(view.host, 'finished')?.click();
    await settle();
    element<HTMLButtonElement>('.assistant-done__head', view.host, 'Assistant results has a Done section').click();
    await settle();
    const assistantReceipt = [...view.host.querySelectorAll<HTMLButtonElement>('.assistant-done__row')].find(row => row.textContent?.includes('Review submitted'));
    assert(assistantReceipt !== undefined, `Assistant Done identifies the submitted review: ${view.host.querySelector('.assistant-done')?.textContent}`);
    assistantReceipt.click();
    await settle();
    assert(view.calls.opened.includes(notice.id), 'Assistant Done opens the private review');

    flushSync(() => home.root.render(null));
    forgetCached('seed:digests');
    renderHome();
    await until(() => home.host.querySelector('.dock-finished [aria-label="Decided in the last 24 hours"] .upfront-list__row') !== null,
      'A fresh Home reads the completed review into Finished');
    assert(home.host.querySelector('.private-comment') === null && home.host.querySelector('.upfront__tab.is-finished') === null,
      'A fresh Home keeps the submitted round out of Decide, and its card window has no Finished tab');
    const homeReceipt = element<HTMLElement>('.dock-finished .upfront-list__row', home.host, 'The submitted review is in Home Finished');
    assert(homeReceipt.textContent?.includes('Review submitted'), 'Home Finished identifies the submitted review');
    homeReceipt.click();
    await settle();
    assert(buttonIn(home.host, 'Open review') !== undefined, 'Home Finished can reopen the private review');
  }
  finally { home.dispose(); view.dispose(); }
}

async function asksOnlyWhereTheResultCanAnswer(): Promise<void> {
  // The Assistant is still summarizing this review, so there is no discussion to open yet; its own id keeps the receipt the review above left.
  const reviewed = previewed(FINISHED_REVIEW, 'finished:summarizing');
  const pending = { ...reviewed, report: reviewed.report === null ? null : { ...reviewed.report, state: 'PROGRESS' as const } };
  const view = mount(VIEW, 0, [pending], [], undefined, undefined, { getAgentReview: async () => FULL_REVIEW,
    readNoticeDigests: digests({ [pending.id]: { ...RESULT_DIGESTS[FINISHED_REVIEW.id], noticeId: pending.id } }) });
  try {
    await settle();
    pill(view.host, 'finished')?.click();
    await settle();
    await settle();
    const card = cards(view.host)[0];
    const acts = [...card.querySelectorAll<HTMLButtonElement>('.assistant-finding__actions button')].map(button => button.textContent);
    assert(JSON.stringify(acts) === '["Post as comment","Add to my review","Dismiss"]' && buttonIn(card.querySelector('.assistant-actions'), 'Ask') === undefined,
      `Neither the review nor its findings offer an Ask that could not open: ${JSON.stringify(acts)}`);
  }
  finally { view.dispose(); }
}

async function editsAFindingBeforePostingIt(): Promise<void> {
  const edited: unknown[] = [];
  const published: unknown[] = [];
  let draft: ReviewDraftDto = { id: '1#42', repo: 'acme/warehouse', number: 42, body: '', event: 'COMMENT', reviewPublication: null, items: [], postedSummaryFindingIds: [], version: 1,
    updatedAt: '2026-10-16T07:09:00Z' };
  const reviewed = previewed(FINISHED_REVIEW, 'finished:edit');
  const view = mount(VIEW, 0, [reviewed], [], undefined, undefined, {
    readNoticeDigests: digests({ [reviewed.id]: { ...RESULT_DIGESTS[FINISHED_REVIEW.id], noticeId: reviewed.id } }),
    getAgentReview: async () => FULL_REVIEW,
    getReviewDraft: async () => draft,
    addReviewDraftFinding: async (...args: unknown[]) => {
      draft = { ...draft, version: draft.version + 1, items: [{ id: 'item-f1', source: 'AGENT_FINDING', findingId: String(args[4]), findingRevision: 1, commitId: null,
        path: 'src/stats/cache.ts', side: 'RIGHT', line: 142, startLine: null, body: '', included: true, published: false, publication: null }] };
      return draft;
    },
    editReviewDraftComment: async (_repo, _number, _version, itemId, body) => {
      edited.push(body);
      draft = { ...draft, version: draft.version + 1, items: draft.items.map(item => item.id === itemId ? { ...item, body } : item) };
      return draft;
    },
    publishReviewDraftComment: async (_repo, _number, _version, itemId) => {
      published.push(itemId);
      draft = { ...draft, version: draft.version + 1, items: draft.items.map(item => item.id === itemId ? { ...item, published: true } : item) };
      return draft;
    },
  });
  try {
    await settle();
    pill(view.host, 'finished')?.click();
    await settle();
    await settle();
    const box = element<HTMLElement>('.assistant-finding', cards(view.host)[0], 'The most severe finding shows in full');
    const text = () => box.querySelector<HTMLTextAreaElement>('textarea[aria-label="Outgoing comment text"]');
    buttonIn(box, 'Post as comment')?.click();
    await settle();
    assert(text()?.value.startsWith('A write does not drop the cached statistics') === true && box.querySelector('.assistant-finding__actions') === null
      && box.querySelector('.agr-composer__outgoing')?.textContent === 'Posts a review comment on cache.ts:142' && edited.length + published.length === 0,
      `Post as comment opens the comment to edit, says where it goes, and sends nothing yet: ${box.textContent}`);
    buttonIn(box, 'Cancel')?.click();
    await settle();
    assert(text() === null && buttonIn(box, 'Post as comment') !== undefined && published.length === 0, 'Cancel puts the box away without posting');
    buttonIn(box, 'Post as comment')?.click();
    await settle();
    const area = text();
    assert(area !== null, 'The box opens again');
    changeInput(area, 'Drop the cached statistics after `commit()`.');
    await settle();
    buttonIn(box, 'Post now')?.click();
    await settle();
    await settle();
    assert(JSON.stringify(edited) === JSON.stringify(['Drop the cached statistics after `commit()`.']) && JSON.stringify(published) === '["item-f1"]',
      `The edited words are what goes out, once: ${JSON.stringify(edited)} ${JSON.stringify(published)}`);
    assert(cards(view.host)[0].querySelector('.assistant-finding-done')?.textContent === 'Posted F-1', 'The finding says it was posted');
  }
  finally { view.dispose(); }
}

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
    assert(view.calls.sent.length === 1 && view.host.querySelector('.assistant-thinking') !== null, 'The first message is being answered');
    view.host.querySelector<HTMLButtonElement>('.assistant-chip button')?.click();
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
    const thinking = view.host.querySelector('.assistant-thinking');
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

async function opensMyWork(): Promise<void> {
  const view = mount(VIEW, 0, NOTICES);
  try {
    await settle();
    view.render(false);
    view.render(true, { view: 'mywork', lane: 'needs' });
    await settle();
    assert(view.calls.taken === 1, 'The request is let go once taken, so a remount never acts on it again');
    const float = element<HTMLElement>('.assistant-float.is-wide', view.host, 'My work widens the box');
    assert(float.getBoundingClientRect().width === Math.min(1120, window.innerWidth - 48), `It is as wide as the window allows: ${float.getBoundingClientRect().width}`);
    assert(selected(view.host) === 'My work' && view.host.querySelectorAll('.mw-lane').length === 4, 'The board shows its four lanes under the open pill');
    assert(view.host.querySelector('.mw-lane.is-focused')?.getAttribute('aria-label') === 'Needs you' && view.host.querySelectorAll('.mw-lane.is-faded').length === 3,
      'The lane asked for is in focus, the others faded');
    view.host.querySelector<HTMLButtonElement>('.mw-focus')?.click();
    await settle();
    assert(view.host.querySelector('.mw-lane.is-focused, .mw-lane.is-faded') === null, 'Its chip shows every lane again');
    buttonIn(view.host, 'All my work →')?.click();
    assert(window.location.hash === '#/work' && Number(view.calls.closed) === 1, `All my work leaves for its page: ${window.location.hash}`);
  }
  finally {
    window.location.hash = '';
    view.dispose();
  }
}

async function takesTheListHomeShows(): Promise<void> {
  let reads = 0;
  const counted = { fetchAttentionPrs: async () => { reads++; return []; } } as unknown as Partial<Bridge>;
  const shown = { key: 'home-1', source: 'pr', label: 'owner/repository#12', title: 'Retry flaky uploads', updatedAt: '2026-10-16T07:00:00Z',
    target: { kind: 'PULL', repo: 'owner/repository', number: 12, workspaceId: 'ws1', id: null, connectionId: null, cloudId: null }, task: null, running: null,
    prs: [], lane: 'needs', next: null, decision: null, keys: ['home-1'], ended: null, repos: ['owner/repository'], agents: [] } as WorkItem;
  publishShownWork([shown]);
  const view = mount(VIEW, 0, NOTICES, [], undefined, undefined, counted);
  try {
    view.render(true, { view: 'mywork' });
    await settle();
    assert(selected(view.host) === 'My work' && view.host.querySelector('.mw-card__title')?.textContent === 'Retry flaky uploads' && reads === 0,
      `Over Home the Assistant shows Home's list and reads none of its sources again: ${reads} reads`);
    publishShownWork(null);
    await settle();
    assert(reads > 0 && view.host.querySelector('.mw-card__title') === null, `Away from Home it reads My work itself: ${reads} reads`);
  }
  finally {
    publishShownWork(null);
    view.dispose();
  }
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
    const bold = () => [...list.querySelectorAll('*')].filter(node => !node.classList.contains('assistant-card__state') && Number(getComputedStyle(node).fontWeight) > 400).map(node => node.className);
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
    assert(Number(view.calls.closed) === 1 && view.host.querySelector('.assistant-float') === null, 'Opening an item closes the Assistant');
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
    assert(window.location.hash === '#/home' && Number(view.calls.closed) === 1, 'Read again later, the same open only offers Open');
    const actions = [...view.host.querySelectorAll<HTMLElement>('.assistant-receipt')].map(receipt => receipt.textContent);
    assert(actions.filter(text => text?.startsWith('Opened') === true && text.endsWith('Open')).length === 2, `Each open keeps its Open: ${JSON.stringify(actions)}`);
    [...view.host.querySelectorAll<HTMLElement>('.assistant-receipt')].find(receipt => receipt.textContent?.startsWith('Opened Settings') === true)
      ?.querySelector<HTMLButtonElement>('.assistant-button')?.click();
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
}

/** Words that acted on a review's findings: the card says they were handled, each action left its receipt, and a refusal opens where to settle it. */
async function actsOnAReviewsFindingsByWords(): Promise<void> {
  // Its own notice: a card an earlier scenario settled stays its receipt for the day.
  const handled = mount(VIEW, 0, [{ ...FINISHED_REVIEW, id: 'finished:handled' }], [], undefined, undefined, {
    readNoticeDigests: digests({ 'finished:handled': digestOf('finished:handled', { review: { ...REVIEWED, findings: [], handled: 5 },
      pull: facts({ number: 42, title: 'Cache table statistics between queries', draft: false, mine: false, author: 'maria', head: 'abc1234' }) }) }),
    getReviewDraft: async (): Promise<ReviewDraftDto> => ({ id: '1#42', repo: 'acme/warehouse', number: 42, body: '', event: 'COMMENT', reviewPublication: null, items: [],
      postedSummaryFindingIds: [], version: 1, updatedAt: '2026-10-16T07:09:00Z' }),
  });
  try {
    await settle();
    pill(handled.host, 'finished')?.click();
    await settle();
    const card = cards(handled.host)[0];
    assert(card?.querySelector('.assistant-card__verdict')?.textContent === '5 findings handled, none left open.',
      `Once its findings were posted, sent or dismissed, a review does not claim it found none: ${card?.textContent}`);
  }
  finally { handled.dispose(); }

  const receipt = (id: string, text: string, fields: Partial<AssistantReceiptDto> & Pick<AssistantReceiptDto, 'operation'>): AssistantItemDto => ({
    id, conversationId: 'c0', at: '2026-10-16T07:07:00Z', kind: 'RECEIPT', text, targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { outcome: 'DONE', detail: null, target: PULL, page: null, turnId: null, fix: null, words: null, ...fields },
  });
  const view = mount({ ...VIEW, items: [VIEW.items[0],
    receipt('p1', 'Posted F-1 on “Add Iceberg metadata cache”', { operation: 'POST_FINDINGS', detail: 'owner/repository#31377 · 1 comment', words: 'post F-1' }),
    receipt('p2', 'Requested a fix of F-2 from “Expose snapshot id in metadata”', { operation: 'FIX_FINDINGS', target: target('TASK', { id: 't9' }),
      words: 'send F-2 to the task' }),
    receipt('p3', 'Resolved F-3 privately on “Add Iceberg metadata cache”', { operation: 'DISMISS_FINDINGS', target: target('REVIEW', { id: 'r9' }), words: 'drop the nit' }),
    receipt('p4', 'Your review draft has other comments; send it from the pull request', { operation: 'POST_FINDINGS', outcome: 'REFUSED', fix: 'OPEN',
      words: 'post F-4' })] }, 0, []);
  try {
    await settle();
    enter(type(view.host, 'post F-1, send F-2 to the task, drop the nit, post F-4'));
    await settle();
    const talk = element<HTMLElement>('.assistant-talk', view.host, 'Sending shows the conversation');
    const lines = [...talk.querySelectorAll<HTMLElement>('.assistant-receipt')];
    assert(JSON.stringify(lines.map(line => [line.querySelector('.assistant-receipt__lead')?.textContent, buttonIn(line, 'Open') !== undefined])) === JSON.stringify([
      ['Posted F-1 on “Add Iceberg metadata cache”', true], ['Requested a fix of F-2 from “Expose snapshot id in metadata”', true],
      ['Resolved F-3 privately on “Add Iceberg metadata cache”', true], ['Your review draft has other comments; send it from the pull request', true]]),
      `One receipt for each action, each with where it went: ${lines.map(line => line.textContent).join(' | ')}`);
    const refused = lines[3];
    assert(refused.classList.contains('is-refused') && buttonIn(refused, 'Settings') === undefined, 'A refusal with a page to settle it offers that page, not Settings');
    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { buttonIn(refused, 'Open')?.click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' }]),
      `Open goes to the pull request whose draft stood in the way: ${JSON.stringify(opened)}`);
  }
  finally { view.dispose(); }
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
    // Opened again, a card has forgotten what refused it.
    const reopen = async () => {
      view.render(false);
      view.render(true);
      await settle();
      enter(type(view.host, 'and again'));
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
    assert(merging.some(button => button.textContent === 'Merging…') && merging.every(button => button.disabled), 'While it merges, the button says so and none can be pressed');
    release();
    await settle();
    assert(JSON.stringify(steps.at(-1)) === '["merge",31377,"owner/repository",31377,"default","abc123","ws1"]' && refusal('#31377') === undefined,
      `Once ready, it merges only the head commit the check saw: ${JSON.stringify(steps.at(-1))}`);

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
    assert(JSON.stringify(opened) === '[{"kind":"pull","repo":"owner/repository","number":31377,"workspaceId":"ws1"}]' && Number(view.calls.closed) === 1,
      `Comment opens the pull request over the page: ${JSON.stringify(opened)}`);

    await reopen();
    steps.length = 0;
    written = true;
    press('Approve #31377');
    await settle();
    assert(steps.length === 0 && Number(view.calls.closed) === 2, `A written review draft opens the pull request instead of going out from the card: ${JSON.stringify(steps)}`);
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
    assert(view.host.querySelector('.assistant-talk .assistant-thinking') !== null, 'A running reply shows the conversation with Thinking');
    const light = view.host.querySelector('.assistant-float.is-replying .agt-compose__streamer');
    assert(light !== null && getComputedStyle(light, '::after').animationDuration === '4s', 'The light speeds up while it replies');
    assert(view.host.querySelector('button[aria-label="Send to the Assistant"]') === null, 'Stop replaces send');
    view.host.querySelector<HTMLButtonElement>('button[aria-label="Stop this reply"]')?.click();
    await settle();
    assert(view.calls.stopped === 1, 'Stop reaches the backend');
  }
  finally { view.dispose(); }
}

async function keepsTheSetUpBoxWholeWithChatOff(): Promise<void> {
  // A long conversation from before chat was turned off, which fills the window.
  const long = { ...VIEW, items: Array.from({ length: 24 }, (_, index) => ({ ...VIEW.items[0], id: `u${index}` })) };
  const view = mount(long, 0, [], [], undefined, undefined, {
    listAssistantConversations: async () => [{ id: 'c0', title: 'What should I look at first?', updatedAt: '2026-10-16T07:06:00Z', running: false }],
    getAssistantConversation: async (id: string) => id === 'c0' ? long : { id, assessing: 0, model: null, running: false, waiting: [], items: [], rows: {} },
  }, false);
  try {
    await settle();
    element<HTMLButtonElement>('.assistant-list .assistant-line', view.host, 'The earlier conversation is a line to continue').click();
    await settle();
    const box = view.host.querySelector<HTMLElement>('.assistant-off');
    const link = box?.querySelector<HTMLElement>('.assistant-link');
    assert(box !== null && link?.textContent === 'Set up Assistant in Settings' && view.host.querySelector('.assistant-talk') !== null,
      'With chat off, the set-up box takes the composer’s place above the conversation');
    const outer = box.getBoundingClientRect();
    assert(box.scrollHeight <= box.clientHeight && link.getBoundingClientRect().bottom <= outer.bottom - 10,
      `A long conversation leaves the set-up box whole: ${JSON.stringify({ box: outer.height, content: box.scrollHeight, link: link.getBoundingClientRect().bottom })}`);
  }
  finally { view.dispose(); }
}

async function keepsAConversationForEachTopic(): Promise<void> {
  const view = mount(VIEW, 0, [], [], () => ({ ...VIEW, items: VIEW.items.slice(0, 2) }));
  const button = (label: string) => view.host.querySelector<HTMLButtonElement>(`.assistant-float button[aria-label="${label}"]`);
  const lines = () => [...view.host.querySelectorAll<HTMLButtonElement>('.assistant-list .assistant-line')];
  const realNow = Date.now;
  try {
    await settle();
    assert(button('New conversation') === null && button('Conversations') === null && lines().length === 0, 'Before the first message there is nothing to go back to');
    enter(type(view.host, 'What should I look at first?'));
    await settle();
    assert(view.host.querySelector('.assistant-talk') !== null && button('New conversation') !== null, 'A conversation can be left for a new one');

    button('New conversation')?.click();
    await settle();
    assert(view.host.querySelector('.assistant-talk') === null, 'New leaves the earlier conversation off screen');
    assert(lines().length === 1 && lines()[0].querySelector('.assistant-line__text')?.textContent === 'What should I look at first?',
      'The earlier conversation stays one line away, titled by its first message');
    enter(type(view.host, 'How are old snapshots expired?'));
    await settle();
    const [first, second] = view.calls.sent as string[][];
    assert(second[0] !== first[0], 'The new topic goes to a conversation of its own');
    assert(view.host.querySelector('.assistant-talk') !== null && lines().length === 0, 'Its conversation shows in place of the line');

    button('Conversations')?.click();
    await settle();
    const titles = lines().map(line => line.querySelector('.assistant-line__text')?.textContent);
    assert(JSON.stringify(titles) === '["How are old snapshots expired?","What should I look at first?"]' && lines()[0].getAttribute('aria-current') === 'true',
      `The history lists the newest first and marks the one on screen: ${JSON.stringify(titles)}`);
    assert(button('Conversations')?.getAttribute('aria-pressed') === 'true' && top(view.host) === null, 'The history folds the cards like a conversation does');
    press(element('.assistant-float textarea', view.host, 'The composer shows'), 'Escape');
    await settle();
    assert(lines().length === 0 && view.calls.closed === 0, 'Escape closes the history before the Assistant');
    button('Conversations')?.click();
    await settle();
    lines()[1].click();
    await settle();
    enter(type(view.host, 'and after that?'));
    await settle();
    assert(view.calls.sent[2][0] === first[0], 'A conversation chosen from the history goes on');

    view.host.querySelector('.assistant-float textarea')?.dispatchEvent(new KeyboardEvent('keydown', { key: 'n', metaKey: true, bubbles: true, cancelable: true }));
    await settle();
    assert(view.host.querySelector('.assistant-talk') === null, '⌘N starts a new conversation too');

    lines()[0].click();
    await settle();
    view.render(false);
    Date.now = () => realNow() + 16 * 60_000;
    view.render(true);
    await settle();
    // Unless the break ran past midnight, which leaves yesterday's conversation to the history.
    const sameDay = localDay(realNow()) === localDay(Date.now());
    assert(view.host.querySelector('.assistant-talk') === null && lines().length === (sameDay ? 1 : 0),
      'After a break the Assistant opens on a new conversation, one line from the last');
  }
  finally {
    Date.now = realNow;
    view.dispose();
  }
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
      && view.host.querySelector('.assistant-float .assistant-error') === null, 'A reply that fails keeps its words and says why in its card, not over the composer');
    enter(box);
    await settle();
    assert(JSON.stringify(view.calls.replied.map(call => call.slice(1, 3))) === '[["k2","also update the README"]]',
      `The reply goes to the report's task: ${JSON.stringify(view.calls.replied)}`);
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
      `While its notice lasts, the Assistant's reading of a result sits in the result's card, nothing under it: ${card?.parentElement?.textContent}`);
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

async function stopsATurnThatLooksStuck(): Promise<void> {
  const stuck = { ...notice('stuck:turn-task-3:1', 'STUCK', 'task-3', 'Retry Iceberg commit'), message: 'Quiet 14 min · last: gh api repos/owner/repository/pulls' };
  const working: RunningTask = { ...RUNNING, id: 'task-3', kind: 'TASK', targetId: 'task-3', title: 'Retry Iceberg commit', startedAt: '2026-10-16T06:55:00Z' };
  const view = mount(VIEW, 0, [stuck], [working, RUNNING]);
  try {
    await settle();
    pill(view.host, 'all')?.click();
    await settle();
    const card = element<HTMLElement>('.assistant-card[data-card="stuck:turn-task-3:1"]', view.host, 'A turn that looks stuck waits on the user');
    assert(card.querySelector('.assistant-state')?.textContent === 'Looks stuck' && card.textContent?.includes('Quiet 14 min · last: gh api') === true,
      `It says why: ${card.textContent}`);
    assert(headers(view.host).includes('Running · 1'), `Running counts the stuck task once, under Decision: ${JSON.stringify(headers(view.host))}`);
    buttonIn(card, 'Stop work…')?.click();
    await settle();
    assert(view.calls.cancelled.length === 0, 'Stop asks first');
    buttonIn(document.querySelector('dialog.sh-confirm-dialog'), 'Stop work')?.click();
    await settle();
    assert(JSON.stringify(view.calls.cancelled) === '["turn-task-3"]', `Stop cancels the stuck turn: ${JSON.stringify(view.calls.cancelled)}`);
    buttonIn(card, 'Dismiss')?.click();
    await settle();
    assert(JSON.stringify(view.calls.removed) === '["stuck:turn-task-3:1"]', `Dismiss puts the decision away: ${JSON.stringify(view.calls.removed)}`);
  }
  finally { view.dispose(); }
}

async function asksTheTurnsQuestionWithItsAnswers(): Promise<void> {
  // The facts come with the visible window's poll.
  const visibility = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: () => 'visible' });
  const asked = { ...notice('question:turn-q', 'QUESTION', 'task-q', 'Rename the retry setting'), pullRequest: 'owner/repository#58',
    message: '**Keep `max_retries` working** for one more release?' };
  const report = 'No code changes; the branch is pushed. Two callers in other repositories still read the old name, max_retries.';
  // An answer as long as agents write them, which must wrap inside the card rather than run past its edge.
  const keep = 'Keep the old name working for one more release, log a warning whenever a caller still reads max_retries, and list both callers in the description';
  const words: unknown[][] = [];
  const view = mount(VIEW, 0, [asked], [], undefined, undefined, {
    readNoticeDigests: digests({ [asked.id]: digestOf(asked.id, { report, options: [keep, 'Remove it'] }) }),
    sendWordsToTask: async (...args: unknown[]) => { words.push(args); return { queued: false }; },
  });
  try {
    await settle();
    pill(view.host, 'decision')?.click();
    await settle();
    const card = element<HTMLElement>(`.assistant-card[data-card="${asked.id}"]`, view.host, 'The question waits on the user');
    assert(card.querySelector('.assistant-card__verdict')?.textContent === 'Keep max_retries working for one more release?',
      `The card asks the decision itself, without the agent's Markdown marks: ${card.textContent}`);
    const drawer = element<HTMLElement>('.assistant-drawer', card, 'The agent’s whole report folds under the question');
    assert(card.textContent?.includes('Two callers') === false && drawer.querySelector('.assistant-drawer__peek')?.textContent === 'No code changes; the branch is pushed.',
      `The report peeks with its first sentence and stays out of the way: ${drawer.textContent}`);
    element<HTMLButtonElement>('.assistant-drawer__head', drawer, 'The report opens').click();
    await settle();
    assert(drawer.querySelector('.assistant-drawer__body')?.textContent?.includes('Two callers in other repositories') === true, 'Read opens the whole report');
    assert(card.querySelector('.assistant-state')?.textContent === 'Question' && buttonIn(card, 'View conversation') !== undefined && buttonIn(card, 'Dismiss') !== undefined,
      'It is a Question, with View conversation for its task and Dismiss to put it away');
    assert(card.querySelector('.assistant-card__source')?.textContent === 'owner/repository#58 · Rename the retry setting'
      && card.querySelector('.assistant-card__agent [data-brand="claude"]') !== null,
      `The card names the pull request the decision is about, with its agent's logo: ${card.querySelector('.assistant-card__line')?.innerHTML}`);
    const rows = [...card.querySelectorAll<HTMLButtonElement>('.assistant-choice')];
    assert(rows.length === 2 && rows[0].querySelector('.assistant-choice__label')?.textContent === keep && rows[0].classList.contains('is-picked')
      && !rows[1].classList.contains('is-picked') && rows[0].querySelector('.assistant-choice__tag')?.textContent === 'Recommended',
      'Each answer is a row, the recommendation picked first and labelled');
    const edge = card.getBoundingClientRect().right;
    assert(Math.abs(rows[0].getBoundingClientRect().width - rows[1].getBoundingClientRect().width) < 1 && rows[0].getBoundingClientRect().right <= edge
      && rows[0].getBoundingClientRect().height > 40, `The answers share one width and a long one wraps inside the card: ${rows[0].getBoundingClientRect().height}`);
    rows[1].click();
    await settle();
    assert(rows[1].classList.contains('is-picked') && !rows[0].classList.contains('is-picked') && words.length === 0, 'A click picks an answer and sends nothing yet');
    const footer = element<HTMLElement>('.assistant-card > .assistant-actions', card, 'The card ends in a footer');
    const send = buttonIn(footer, 'Send choice');
    assert(send?.classList.contains('is-primary') === true && footer.lastElementChild === send && footer.firstElementChild?.textContent === 'View conversation',
      'View conversation sits on the left, Send choice last on the right');
    send?.click();
    await settle();
    assert(JSON.stringify(words.map(call => call.slice(0, 2))) === JSON.stringify([['task-q', 'Remove it']]), `Send choice answers the task with the picked one: ${JSON.stringify(words)}`);
    assert(view.host.querySelector(`.assistant-card[data-card="${asked.id}"]`) === null, 'The answered question leaves its card');
  }
  finally {
    view.dispose();
    if (visibility !== undefined) Object.defineProperty(Document.prototype, 'visibilityState', visibility);
  }
}

/** What waits on the user besides the agents: riley's review request, which Today also lists, and the user's own approved change. */
const QUEUE_REVIEW: WaitingDto = { group: 'people', checks: 'failing', fixable: false, chore: false, item: AGENDA.items[1] };
const QUEUE_MERGE: WaitingDto = { group: 'work', checks: 'passing', fixable: false, chore: true, item: { ...AGENDA.items[1], ref: 'pr:owner/repository#4021', reason: 'unfinished',
  action: 'merge', title: 'Retry the commit on conflict', why: 'Approved, and checks pass', at: '2026-10-14T08:00:00Z',
  target: target('PULL', { repo: 'owner/repository', number: 4021 }) } };
/** sam's question in a mention, with the reply its read drafted, and the user's own change sam asked changes on. */
const QUEUE_MENTION: WaitingDto = { group: 'people', checks: 'passing', fixable: false, chore: false, item: { ...AGENDA.items[1], ref: 'pr:owner/repository#4022', action: 'reply',
  title: 'Cache tag lookups per connection', why: 'sam mentioned you', at: '2026-10-15T08:00:00Z', target: target('PULL', { repo: 'owner/repository', number: 4022 }) } };
const MENTION_READ: EventReadDto = { subject: QUEUE_MENTION.item.ref, newest: '2026-10-15T08:00:00Z', at: '2026-10-15T08:01:00Z', needsYou: true,
  happening: 'sam asks whether the cache should be per connection.', why: 'sam asks you which way the cache should go.',
  actions: [{ kind: 'REPLY', text: 'Per connection: a shared cache would leak tags across tenants.', thread: null }, { kind: 'OPEN', text: null, thread: null }] };
const QUEUE_CHANGES: WaitingDto = { group: 'work', checks: 'passing', fixable: true, chore: false, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#4023', reason: 'asked',
  action: 'reply', title: 'Route reads by client tags', why: 'sam requested changes', target: target('PULL', { repo: 'owner/repository', number: 4023 }) } };

/** A pull request card's Conversations fold, whose row says how many messages its talk has. */
const talkRow = (host: HTMLElement) => [...host.querySelectorAll<HTMLButtonElement>('.home-fold__row')].find(row => row.textContent?.startsWith('Conversations'));

/** Goes into a card's conversation from its Conversations fold, as its Continue does. */
async function enterTalk(host: HTMLElement): Promise<void> {
  const row = talkRow(host);
  if (row === undefined) return;
  if (row.getAttribute('aria-expanded') !== 'true') {
    row.click();
    await settle();
  }
  buttonIn(host, 'Continue')?.click();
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
 */
function upFrontFixture({ waiting = [], id = 'question:turn-up', reads = {}, question = true, loading = false, done = [], notices = [], items = AGENDA.items,
  running = [], work = [], recap = null, lately = null, attention = [], results = {}, enabled = true, login = null, finished = false }: {
  /** With the panel's Finished beside the window. */
  finished?: boolean;
  enabled?: boolean; login?: string | null; waiting?: WaitingDto[]; id?: string; reads?: Record<string, EventReadDto>; question?: boolean; loading?: boolean; done?: AssistantFinishedDto[];
  notices?: AppNotice[]; items?: AgendaDto['items']; running?: RunningTask[]; work?: WorkItem[]; recap?: RecapDto | null; lately?: LatelyDto | null;
  attention?: AttentionItem[]; results?: Record<string, ResultDigest> } = {}): {
  host: HTMLElement; asked: AppNotice; words: unknown[][]; marks: unknown[][]; held: unknown[][]; wrongs: unknown[];
  redraw: () => void; queue: (next: WaitingDto[]) => void; dispose: () => void } {
  window.localStorage.removeItem('shifting.home-folds');
  resetFolds();
  const asked = { ...notice(id, 'QUESTION', 'task-up', 'Rename the retry setting'), pullRequest: 'owner/repository#58',
    message: 'Keep max_retries working for one more release?' };
  const words: unknown[][] = [];
  const marks: unknown[][] = [];
  const held: unknown[][] = [];
  const wrongs: unknown[] = [];
  const base = window.bridge;
  window.bridge = { ...base, readNoticeDigests: digests({ [asked.id]: digestOf(asked.id, { options: ['Keep it for one more release', 'Remove it'] }), ...results }),
    sendWordsToTask: async (...args: unknown[]) => { words.push(args); return { queued: false }; }, listRunningTasks: async () => running,
    homeDecisions: async () => [], recordHomeDecision: async () => {},
    ...lately === null ? {} : { getLately: async () => lately }, fixAgendaItem: async () => AGENDA, gotItPick: async () => AGENDA, commentPr: async () => ({}), assistantFinished: async () => done,
    markAssistantDecisionWrong: async (target: unknown) => { wrongs.push(target); } } as unknown as Bridge;
  let today: TodayAgenda = { agenda: loading ? null : { ...AGENDA, items, waiting, reads }, error: null, mark: (...args) => { marks.push(args); }, gotIt: () => {}, start: async () => {},
    hold: async (...args) => {
      held.push(args);
      if (args[0].startsWith('notice:') && today.agenda !== null) {
        today = { ...today, agenda: { ...today.agenda, heldNotices: [...(today.agenda.heldNotices ?? []), args[0].slice('notice:'.length)] } };
        draw();
      }
    },
    reload: () => {} };
  const fixture = createFixtureRoot('main');
  fixture.host.className = 'home-main';
  fixture.host.style.cssText = 'padding: 28px; max-width: 760px;';
  // Each draw passes a new list, as Home's own redraws do.
  const draw = () => flushSync(() => fixture.root.render(<AskProvider enabled={enabled} viewer={login === null ? null : { login, avatarUrl: null }}><div className="mw-home">
    <UpFront notices={question ? [asked, ...notices] : [...notices]} today={today} recap={recap} rate={() => {}} work={work} attention={attention}
      />
    <HomeComposer />
  </div>{finished && <FinishedList today={today} notices={question ? [asked, ...notices] : [...notices]} />}</AskProvider>));
  draw();
  return { host: fixture.host, asked, words, marks, held, wrongs, redraw: draw, dispose: () => { fixture.dispose(); window.bridge = base; },
    queue: next => { today = { ...today, agenda: { ...AGENDA, waiting: next, reads } }; draw(); } };
}

/** What the bar beside the tabs says about the newest action. */
const barNote = (host: HTMLElement) => host.querySelector('.upfront__note-text')?.textContent ?? null;
/** What a Decide card says its own action does while it waits or runs, with its Undo; null when it acts on nothing. */
const acting = (card: ParentNode | null) => card?.querySelector('.card-acting')?.textContent ?? null;
/** Whether every button after a card's status is off. */
const buttonsOff = (card: ParentNode) => {
  const buttons = [...card.querySelectorAll<HTMLButtonElement>('.card-acting__buttons button')];
  // A disabled fieldset turns them off without their own disabled attribute.
  return buttons.length > 0 && buttons.every(button => button.matches(':disabled'));
};
const barUndo = (host: HTMLElement) => host.querySelector<HTMLButtonElement>('.upfront__undo');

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
    view.queue([QUEUE_MERGE, QUEUE_REVIEW, { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#4024', status: 'fyi', title: 'Bump the driver' } }]);
    await settle();
    assert(view.host.querySelector('.upfront-pick') === null && shown().includes('Keep max_retries working'),
      `The question on screen stays while new items arrive: ${shown()}`);
    const next = element<HTMLElement>('.upfront-next', view.host, 'Decide names what comes next');
    assert(next.textContent?.includes('Add metadata cache') === true, `riley's review request comes next, before the user's own change: ${next.textContent}`);
    const count = element<HTMLElement>('.upfront__tab.is-decide .upfront__tab-count', view.host, 'Decide counts what waits').textContent;
    assert(count === '3', `Decide counts the review request, the question and the user's change: ${count}`);
    const position = element<HTMLElement>('.upfront__position', view.host, 'The bar says where the open card stands');
    assert(position.textContent === '1 of 3' && position.title.includes('1 to read'), `The bar counts what Decide counts and names the FYI apart on hover: ${position.textContent} · ${position.title}`);
  }
  finally { view.dispose(); }

  const fresh = upFrontFixture({ waiting: [QUEUE_MERGE, QUEUE_REVIEW] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Add metadata cache"]', fresh.host, 'A fresh look shows the person first');
    assert(card.textContent?.includes('Review') === true && card.textContent.includes('riley asked for your review'), `The card says what riley waits for: ${card.textContent}`);
    assert(buttonIn(card, 'Got it') === undefined && buttonIn(card, 'Dismiss')?.title.includes('comes back if someone writes again') === true,
      'Dismiss clears an ask until someone writes again');
    element<HTMLButtonElement>('[aria-label="More"]', card, 'The card has a menu for the rest').click();
    await settle();
    const more = element<HTMLElement>('.atn-menu', document, 'The menu opens');
    assert(more.textContent?.includes('Not interested') === true && more.textContent.includes('out for a year'), `Not interested says how long it lasts: ${more.textContent}`);
    element<HTMLElement>('.atn-menu-catcher', document, 'A click beside the menu closes it').click();
    await settle();
    buttonIn(card, 'Later')?.click();
    await settle();
    const options = [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')].map(each => each.querySelector('.atn-menu__text')?.textContent);
    assert(JSON.stringify(options) === JSON.stringify(['Tomorrow', 'Next push', 'Checks pass']), `Later offers tomorrow, the next push and the checks: ${JSON.stringify(options)}`);
    document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')[0].click();
    await settle();
    const waiting = element<HTMLElement>('.upfront-pick[aria-label="Add metadata cache"]', fresh.host, 'The card stays while Later waits');
    assert(acting(waiting) === 'Setting aside until tomorrowUndo 5s' && buttonsOff(waiting) && barNote(fresh.host) === 'Setting aside until tomorrow' && fresh.held.length === 0,
      `Later keeps the card with its buttons off, and says what waits, with Undo: ${acting(waiting)} ${barNote(fresh.host)}`);
    buttonIn(waiting, 'Undo 5s')?.click();
    await settle();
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
    const options = [...menu.querySelectorAll<HTMLButtonElement>('.atn-menu__item')];
    const offered = options.map(option => option.querySelector('.atn-menu__text')?.textContent);
    assert(menu.querySelector('.atn-menu__label')?.textContent === 'LATER, UNTIL' && JSON.stringify(offered) === JSON.stringify(labels),
      `Later offers the applicable options: ${JSON.stringify(offered)}`);
    options[labels.indexOf(choice)].click();
    await settle();
  };
  const finish = () => {
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The hold runs after its Undo window');
  };
  try {
    const review = upFrontFixture({ question: false, notices: [failed], waiting: [QUEUE_REVIEW, QUEUE_MERGE] });
    try {
      const failure = () => review.host.querySelector<HTMLElement>('.assistant-card[data-strip="failed"]');
      await until(() => failure() !== null, 'The review failure takes the place of its pull request');
      const card = element<HTMLElement>('.assistant-card[data-strip="failed"]', review.host);
      const choices = ['Tomorrow', 'Next push'];
      await start(card, 'Next push', choices);
      assert(acting(failure())?.startsWith('Setting aside until the next push') === true && barNote(review.host) === 'Setting aside until the next push',
        `The card and the bar say when it will come back: ${acting(failure())} ${barNote(review.host)}`);
      barUndo(review.host)?.click();
      await settle();
      timers.tick();
      const back = element<HTMLElement>('.assistant-card[data-strip="failed"]', review.host, 'Undo brings the failed review back');
      assert(review.held.length === 0 && buttonIn(back, 'Later') !== undefined, 'Undo restores the failed review without setting it aside');

      await start(back, 'Next push', choices);
      finish();
      await until(() => failure() === null && review.host.querySelector<HTMLElement>('.upfront-pick')?.getAttribute('aria-label') === QUEUE_MERGE.item.title,
        'The held review makes way for the next decision');
      assert(JSON.stringify(review.held) === JSON.stringify([[`notice:${failed.id}`, 'push', null, 'pr:ws1:Owner/Repository#31377']])
        && review.host.querySelector('.upfront-next') === null, 'Next push holds the exact review with its scoped PR, without a duplicate queue item');

      review.queue([QUEUE_REVIEW, QUEUE_MERGE]);
      await until(() => review.host.querySelector('.upfront-next')?.textContent?.includes(failed.pullRequestTitle) === true, 'The review returns to the queue after a push');
    }
    finally { review.dispose(); }

    const local = upFrontFixture({ question: false, notices: [question], waiting: [QUEUE_MERGE] });
    try {
      const card = element<HTMLElement>(`.assistant-card[data-card="${question.id}"]`, local.host, 'Decide shows the question without a pull request');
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
    view.queue([QUEUE_REVIEW]);
    await settle();
    const tab = view.host.querySelector('.upfront__tab[aria-selected="true"]')?.textContent ?? '';
    assert(tab.startsWith('Decide'), `The first look opens on Decide: ${tab}`);
    assert(view.host.querySelector('.upfront-back') === null, 'What waits on the first read is not a new decision');
  }
  finally { view.dispose(); }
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
    const box = element<HTMLTextAreaElement>('.home-reply textarea', card, 'The card holds the drafted reply');
    assert(box.value === 'Per connection: a shared cache would leak tags across tenants.', `The box holds the drafted reply: ${box.value}`);
    assert(card.textContent?.includes('sam asks you which way the cache should go.') === true, `The card says why it needs the user: ${card.textContent}`);
    const about = card.querySelector('.home-summary p')?.textContent;
    assert(about === MENTION_READ.happening, `A read with no intent says what is happening under the title: ${about}`);
    assert(buttonIn(card, 'Send reply')?.disabled === false, 'The drafted reply can be sent');
    const label = () => card.querySelector('.home-reply label')?.textContent;
    assert(label() === 'AI draft · not posted', `The box says whose words these are and that nothing is posted: ${label()}`);
    changeInput(box, `${box.value} Each tenant has its own.`);
    await settle();
    assert(label() === 'Your reply · not posted', `Edited, the words are the user's: ${label()}`);
    changeInput(box, 'One more line of a long reply.\n'.repeat(40));
    await settle();
    assert(box.getBoundingClientRect().height <= 133 && box.scrollHeight > box.clientHeight, `A long reply scrolls in its own box: ${box.getBoundingClientRect().height}`);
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
    assert(card.textContent?.includes('Changes requested') === true && buttonIn(card, 'Fix it') !== undefined, `Changes asked for make the fix the step: ${card.textContent}`);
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
    assert(buttonIn(card, 'Merge') !== undefined && buttonIn(card, 'Dismiss') === undefined, `An approved change offers Merge, and no Dismiss that might hide it for good: ${card.textContent}`);
    const chore = element<HTMLElement>('.upfront-chore', card, 'Merging says it is a chore');
    assert(chore.textContent === 'Chore' && chore.title.includes('Merge when ready') === true, `The chore says how it can leave the user’s hands: ${chore.title}`);
  }
  finally { ready.dispose(); }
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
    const source = element<HTMLButtonElement>('.rule-source', card, 'The card names the rule that read it');
    assert(source.textContent === 'Read what people ask · Suggest', `The rule is named with its level: ${source.textContent}`);
    source.click();
    await settle();
    const history = element<HTMLElement>('.rule-history[aria-label="What Read what people ask did"]', document.body, 'Its history opens');
    const text = history.textContent ?? '';
    assert(text.includes('What happenedsam asks whether the cache should be per connection.') && text.includes('Whysam asks you which way the cache should go.')
      && text.includes('What it didDrafted the reply below for you to edit and send') && text.includes('Your answerWaiting for you'), `The history says each step: ${text}`);
    assert(element<HTMLAnchorElement>('.rule-history__rules', history, 'It links to the rules').getAttribute('href') === '#/settings/agents/rules',
      'It opens Settings → Rules, where the rule is switched off');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    assert(document.querySelector('.rule-history') === null && source.getAttribute('aria-expanded') === 'false', 'Escape closes it');
  }
  finally { read.dispose(); }

  const own = upFrontFixture({ question: false, waiting: [QUEUE_MERGE] });
  try {
    await settle();
    await settle();
    const card = element<HTMLElement>('.upfront-pick[aria-label="Retry the commit on conflict"]', own.host, 'Decide shows the approved change');
    assert(card.querySelector('.rule-source') === null, `The user’s own pull request came to the queue by itself: ${card.textContent}`);
  }
  finally { own.dispose(); }

  const picks = upFrontFixture({ question: false });
  try {
    await settle();
    await settle();
    const pick = element<HTMLElement>('.home-today', picks.host, 'Today shows its head pick');
    assert(element<HTMLButtonElement>('.rule-source', pick, 'The pick names its rule').textContent === 'Today’s picks · Suggest', `A pick names Today’s picks: ${pick.textContent}`);
  }
  finally { picks.dispose(); }
}

const minutesAgo = (minutes: number): string => new Date(Date.now() - minutes * 60_000).toISOString();

/** What the Assistant did on its own in the last day: Decide for me's answer to a push, and a review Prepare reviews prepared. */
const ASSISTANT_DONE: AssistantFinishedDto[] = [
  { id: 'approval-push', kind: 'DONE', rule: 'Decide for me', level: 'Act', did: 'Allowed the push', what: 'Rename the retry setting', key: 'owner/repository#4021',
    because: 'You asked to push once the tests pass.', answer: null, at: minutesAgo(20), decided: true, wrong: false,
    waitRemovedSeconds: 360 },
  { id: 'builtin-prepare-reviews:pr:4022:requested:0', kind: 'PREPARED', rule: 'Prepare reviews', level: 'Suggest', did: 'Prepared a review',
    what: 'Cache tag lookups per connection', key: 'owner/repository#4022', because: null, answer: 'Waiting for you', at: minutesAgo(110), decided: false, wrong: false, waitRemovedSeconds: null },
];

/**
 * Finished lists what the Assistant did on its own apart from the user's own work and decisions; each row names its rule, opens to why,
 * and Decide for me's answer offers Wrong.
 */
async function listsWhatTheAssistantDidInFinished(): Promise<void> {
  const view = upFrontFixture({ question: false, done: ASSISTANT_DONE, finished: true });
  try {
    await settle();
    await settle();
    const list = element<HTMLElement>('[aria-label="Done by the Assistant in the last 24 hours"]', view.host, 'Finished lists the Assistant’s own work');
    const rows = [...list.querySelectorAll<HTMLElement>('.upfront-list__row')];
    assert(rows.length === 2 && rows[0].textContent?.includes('Allowed the push') === true && rows[1].textContent?.includes('Prepared a review') === true,
      `Each thing it did is a row: ${rows.map(row => row.textContent).join(' | ')}`);
    assert(element<HTMLButtonElement>('.rule-source', rows[0], 'The row names its rule').textContent === 'Decide for me · Act'
      && element<HTMLButtonElement>('.rule-source', rows[1], 'The row names its rule').textContent === 'Prepare reviews · Suggest', 'Each row names its rule and level');
    assert(list.querySelector('.agt-wrong') === null, 'Wrong waits in the opened row');
    rows[0].click();
    await settle();
    const item = rows[0].parentElement ?? list;
    assert(item.textContent?.includes('You asked to push once the tests pass.') === true, `The opened row says why: ${item.textContent}`);
    element<HTMLButtonElement>('.agt-wrong', item, 'Decide for me’s answer offers Wrong').click();
    await settle();
    assert(JSON.stringify(view.wrongs) === JSON.stringify([{ approvalId: 'approval-push' }]), `Wrong names the card: ${JSON.stringify(view.wrongs)}`);
    rows[1].click();
    await settle();
    assert((rows[1].parentElement ?? list).querySelector('.agt-wrong') === null, 'A rule’s own work has no Wrong; its record judges it');
  }
  finally { view.dispose(); }
}

/** Home's composer sends with a round button, its arrow in the middle; the shared composer pads it as a label. */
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
    const radius = getComputedStyle(send).borderRadius;
    assert(!send.disabled && box.width === 30 && box.height === 30 && radius === '50%' && off <= 0.5,
      `The send is a round 30px button with its arrow centered: ${box.width}×${box.height}, radius ${radius}, arrow off by ${off}px`);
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
const askAbout = (host: ParentNode) => host.querySelector('.home-ask__about')?.textContent ?? null;
const askPeople = (host: ParentNode) => [...host.querySelectorAll<HTMLButtonElement>('.home-ask__person')];
const askWho = (host: ParentNode) => askPeople(host).filter(person => person.getAttribute('aria-pressed') === 'true').map(person => person.textContent).join();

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

/**
 * Every card keeps its own unsent words, and they are fixed to it once sent: moving on while a send is under way changes nothing, and
 * words that were not taken come back to their own card only.
 */
async function keepsEachCardsWords(): Promise<void> {
  const review = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5101', title: 'Words one', target: target('PULL', { repo: 'owner/repository', number: 5101 }) } };
  const merge = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5102', title: 'Words two', target: target('PULL', { repo: 'owner/repository', number: 5102 }) } };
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
    assert(shown() === 'Words one' && askAbout(view.host) === 'About #5101' && askWho(view.host) === 'Assistant', `The composer is about the card shown: ${shown()} ${askAbout(view.host)}`);
    changeInput(askInput(view.host), 'This one fails');
    const picked = askPeople(view.host).find(person => person.textContent === 'Reviewer');
    picked?.click();
    await settle();
    assert(askWho(view.host) === 'Reviewer' && document.activeElement === askInput(view.host), `The reviewer is picked, and the caret is back in the words: ${askWho(view.host)}`);
    await step('Next card');
    assert(shown() === 'Words two' && askAbout(view.host) === 'About #5102' && askInput(view.host).value === '' && askWho(view.host) === 'Assistant',
      `The next card starts with its own words and answerer: "${askInput(view.host).value}" ${askWho(view.host)}`);
    changeInput(askInput(view.host), 'Words for two');
    await step('Previous card');
    assert(askInput(view.host).value === 'This one fails' && askWho(view.host) === 'Reviewer', `The first card has its own back: "${askInput(view.host).value}" ${askWho(view.host)}`);

    enter(askInput(view.host));
    await until(() => sent.length === 1, 'The words are sent');
    await settle();
    const left: string = askInput(view.host).value;
    assert(left === '' && element('.card-thread', view.host, 'The conversation shows').textContent?.includes('This one fails') === true
      && view.host.querySelector<HTMLElement>('.upfront-pick__main')?.offsetHeight === 0, `Sent, the words are in the card's conversation, in its middle's place: "${left}"`);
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
    assert(shown() === 'Words one' && askInput(view.host).value === 'This one fails' && view.host.querySelector('.card-thread') === null,
      `The words that were not taken are back on their own card: "${askInput(view.host).value}"`);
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
    await settle();
    assert(askAbout(view.host) === 'About #5202' && askInput(view.host) !== before && document.activeElement === askInput(view.host),
      `With nothing typed the caret goes on to the next card's own box: ${askAbout(view.host)}`);
    view.queue([first, second]);
    await settle();
    changeInput(askInput(view.host), 'About the merge');
    view.queue([first]);
    await settle();
    assert(askAbout(view.host) === 'About #5201' && askInput(view.host).value === '' && document.activeElement !== askInput(view.host) && sent.length === 0,
      `The next card has an empty box without the caret: ${askAbout(view.host)} "${askInput(view.host).value}"`);
    view.queue([second]);
    await settle();
    assert(askInput(view.host).value === 'About the merge', `The words wait for their own card: "${askInput(view.host).value}"`);
    changeInput(askInput(view.host), '');

    // A new conversation's words keep the box when a card arrives, until the user asks about the card.
    view.queue([]);
    await settle();
    await new Promise(resolve => setTimeout(resolve, 1500));
    const about = askAbout(view.host);
    if (about !== null) element<HTMLButtonElement>('button.home-ask__about', view.host, 'Today’s pick can be left out').click();
    await settle();
    const typed = askInput(view.host);
    changeInput(typed, 'Plan my afternoon');
    typed.focus();
    view.queue([first]);
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-decide', view.host, 'The window has a Decide tab').click();
    await settle();
    const kept: string = askInput(view.host).value;
    const add = element<HTMLButtonElement>('button.home-ask__about.is-off', view.host, 'The card can be asked about again');
    assert(kept === 'Plan my afternoon' && add.textContent === 'About #5201' && askPeople(view.host).length === 1, `The new conversation keeps its words: "${kept}" ${add.textContent}`);
    add.click();
    await settle();
    assert(askAbout(view.host) === 'About #5201' && askInput(view.host).value === '' && document.activeElement === askInput(view.host), 'Asking about the card has its own empty box');
    element<HTMLButtonElement>('button.home-ask__about', view.host, 'The card can be left out').click();
    await settle();
    assert(askInput(view.host).value === 'Plan my afternoon' && document.activeElement === askInput(view.host), 'Left out again, the new conversation has its words back');
  }
  finally { view.dispose(); keepDraft(NEW_ASK, { text: '' }); }
}

/** Someone else's pull request offers only its reviewer. A name typed anyway is sent as it is, for the backend to refuse, never on to another agent. */
async function offersOnlyACardsOwnAgents(): Promise<void> {
  const theirs = { ...QUEUE_REVIEW, item: { ...QUEUE_REVIEW.item, ref: 'pr:owner/repository#5301', title: 'Someone else’s', target: target('PULL', { repo: 'owner/repository', number: 5301 }) } };
  const mine = { ...QUEUE_MERGE, item: { ...QUEUE_MERGE.item, ref: 'pr:owner/repository#5302', title: 'Your own', target: target('PULL', { repo: 'owner/repository', number: 5302 }) } };
  const view = upFrontFixture({ question: false, waiting: [theirs, mine] });
  const { sent } = askBridge(async text => text.startsWith('@dev') ? '@dev works on your own pull requests; on someone else’s, use @reviewer' : null);
  const names = () => askPeople(view.host).map(person => person.textContent).join();
  try {
    await settle();
    await settle();
    assert(names() === 'Assistant,Reviewer', `Someone else's pull request offers only its reviewer: ${names()}`);
    // The quick questions wait for a click in the box, and are only the Assistant's: to the reviewer, one could start a review.
    const quick = () => view.host.querySelectorAll('.home-ask__quick > button').length;
    const click = () => askInput(view.host).dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }));
    assert(quick() === 0 && document.activeElement === askInput(view.host), 'Home takes the caret without offering questions');
    click();
    await settle();
    const offered = quick();
    askPeople(view.host)[1].click();
    await settle();
    click();
    await settle();
    assert(offered === 3 && askWho(view.host) === 'Reviewer' && quick() === 0, `A click offers them, but not with the reviewer picked: ${offered} ${askWho(view.host)} ${quick()}`);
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
    askPeople(view.host)[1].click();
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
    const asked = element('.card-thread__asked', view.host, 'The conversation has the question');
    assert(asked.querySelector('.card-thread__quoted')?.textContent === 'Failed check: catalog-tests'
      && asked.querySelector('.card-thread__bubble')?.textContent === 'You, to the Reviewer: Is it flaky?', `It shows the line over the question: ${asked.textContent}`);
    press(askInput(view.host), 'Escape');
    await settle();
    await until(() => talkRow(view.host)?.textContent?.includes('Conversations2') === true, 'Back on the card, its Conversations fold holds the talk');
    assert(view.host.querySelector('.upfront-pick.is-asking') === null && view.host.querySelector('.home-ci') !== null,
      `Esc goes back to the card: ${talkRow(view.host)?.textContent}`);
    await enterTalk(view.host);
    assert(view.host.querySelector('.upfront-pick.is-asking') !== null, 'Continue goes back into the conversation');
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
    const foot = () => element<HTMLElement>('.upfront-pick__foot, .assistant-actions', view.host, 'The card has its actions').getBoundingClientRect();
    const composer = () => Math.round(element('.assistant-home__box', view.host, 'Home has its composer').getBoundingClientRect().top);
    const [reading, below] = [Math.round(foot().bottom), composer()];
    await ask('Is it right?');
    const reply = element<HTMLTextAreaElement>('.home-reply textarea', view.host, 'The card holds the drafted reply');
    assert(visible(reply) && buttonIn(view.host, 'Send reply') !== undefined,
      `The reply that Send reply posts stays above the conversation: ${reply.getBoundingClientRect().top}`);
    const thread = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    assert(thread.clientHeight >= 60 && Math.round(foot().bottom) === reading && composer() === below,
      `The conversation has room, and neither the actions nor the composer moved: ${thread.clientHeight} ${Math.round(foot().bottom)}/${reading} ${composer()}/${below}`);
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    const answers = () => [...view.host.querySelectorAll<HTMLElement>('.home-answer')];
    answers()[1].click();
    await settle();
    await ask('What does removing it break?');
    assert(visible(answers()[1]) && !visible(answers()[0]) && buttonIn(view.host, 'Send answer 2') !== undefined, 'The picked answer, the one its button sends, stays in view');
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
    for (const part of ['.upfront__body', '.card-thread', '.assistant-home__box', '.assistant-home .agt-compose__row', '.home-ask__line']) {
      const box = element<HTMLElement>(part, view.host, `The narrow window has ${part}`);
      const edge = box.getBoundingClientRect().right;
      const past = [...box.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge + 1
        && !hasClippedParent(node, box)).slice(0, 3).map(node => `${node.tagName}.${node.className} +${Math.round(node.getBoundingClientRect().right - edge)}`);
      assert(box.scrollWidth <= box.clientWidth + 1 && past.length === 0, `Nothing runs past ${part}: ${box.scrollWidth}/${box.clientWidth} ${past.join(' | ')}`);
    }
    const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
    const talk = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    assert(Math.round(frame.height) > 416 && talk.scrollHeight <= talk.clientHeight + 1 && foot().bottom <= frame.bottom && visible(answers()[1]),
      `The card grows to hold the whole conversation, and the picked answer stays: ${frame.height} ${talk.scrollHeight}/${talk.clientHeight} ${Math.round(foot().bottom)}/${Math.round(frame.bottom)}`);
    keepDraft('question:keeps-answer', { text: '', line: '' });
  }
  finally { view.dispose(); }
}

/** A question's report, opened before asking about it, stays whole over the conversation: the card grows for it rather than scrolling its middle. */
async function keepsAnOpenReportWholeWhileAsking(): Promise<void> {
  const report = Array(6).fill('Two callers in other repositories still set max_retries, and removing it fails their startup.').join(' ');
  const view = upFrontFixture({ id: 'question:open-report',
    results: { 'question:open-report': digestOf('question:open-report', { options: ['Keep it for one more release', 'Remove it'], report }) } });
  askBridge();
  try {
    await settle();
    await settle();
    view.host.querySelectorAll<HTMLElement>('.home-answer')[1].click();
    element<HTMLButtonElement>('.assistant-drawer__head', view.host, 'The question folds its report').click();
    await settle();
    const before = element<HTMLElement>('.assistant-drawer__body', view.host, 'The report opens').getBoundingClientRect().top;
    // Words as long as real ones, so the card runs past the window and Home has to scroll to the answer.
    changeInput(askInput(view.host), `What does removing it break? ${Array(10).fill('It passed on the commit before this one.').join(' ')}`);
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.card-thread__answer') !== null, 'The question is answered');
    await settle();
    const middle = element<HTMLElement>('.assistant-card__main', view.host, 'The card has its middle');
    const bottom = middle.getBoundingClientRect().bottom;
    const opened = element<HTMLElement>('.assistant-drawer__body', view.host, 'The report is open').getBoundingClientRect();
    const picked = element<HTMLElement>('.home-answer.is-picked', view.host, 'The picked answer shows').getBoundingClientRect();
    assert(middle.scrollHeight <= middle.clientHeight + 1 && opened.bottom <= bottom + 1 && picked.bottom <= bottom + 1,
      `The report and the picked answer show whole: ${middle.scrollHeight}/${middle.clientHeight} ${Math.round(opened.bottom)} ${Math.round(picked.bottom)}/${Math.round(bottom)}`);
    const talk = element<HTMLElement>('.card-thread', view.host, 'The conversation shows');
    const answer = element<HTMLElement>('.card-thread__answer', talk, 'The answer shows').getBoundingClientRect();
    const buttons = element<HTMLElement>('.assistant-actions', view.host, 'The card has its buttons').getBoundingClientRect();
    assert(talk.scrollHeight <= talk.clientHeight + 1 && opened.top < before && answer.top >= 0 && answer.bottom <= buttons.top + 1,
      `The whole conversation shows, and Home scrolled its answer into view above the buttons: ${talk.scrollHeight}/${talk.clientHeight} ${Math.round(before)}→${Math.round(opened.top)} ${Math.round(answer.top)}-${Math.round(answer.bottom)}/${Math.round(buttons.top)}`);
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
  const asked = 'And what happens if that first read fails? '.repeat(12).trim();
  const threads: Record<number, StoredThread[]> = {
    [first]: [commentedThread(40, asked, '2026-10-15T07:00:00Z'), commentedThread(60, 'Newer words in another thread', at, { path: 'Other.java' })],
    [second]: [commentedThread(80, 'Please round both to a whole second.', at, { startSide: null })],
  };
  const reads: unknown[][] = [];
  const view = upFrontFixture({ question: false, waiting: [reply, changes],
    reads: { [reply.item.ref]: { ...MENTION_READ, subject: reply.item.ref, actions: [{ kind: 'REPLY', text: 'Everyone waiting gets the error.', thread: 40 }] } },
    attention: [row(first, 'Newer words in another thread', 'Other.java'), row(second, 'Please round both to a whole second.', THREAD_PATH)] });
  const base = window.bridge;
  window.bridge = { ...base, findStoredReviewThreads: async (...args: unknown[]) => { reads.push(args); return threads[args[1] as number]; },
    fetchPullRequestDetailByRef: async () => { throw new Error('A card never opens its pull request'); } } as unknown as Bridge;
  view.queue([reply, changes]);
  return { view, at, asked, changes, threads, reads, dispose: () => { view.dispose(); window.bridge = base; } };
}

async function showsACommentsCode(): Promise<void> {
  const { view, at, asked, changes, threads, reads, dispose } = commentedCards();
  const card = () => element<HTMLElement>('.upfront-pick', view.host, 'A card shows');
  const code = () => element<HTMLElement>('.comment-excerpt', card(), 'The comment shows its code');
  try {
    await until(() => view.host.querySelector('.comment-excerpt') !== null, 'The reply shows its thread’s code');
    await settle();
    const who = () => card().querySelector('.home-quote__who');
    assert(card().querySelector('.home-quote__text')?.textContent === asked && !card().textContent?.includes('Newer words in another thread'),
      `The reply quotes only the thread it answers: ${card().querySelector('.home-quote__text')?.textContent?.slice(0, 80)}`);
    assert(who()?.textContent === 'sam on ConcurrentPartitionedFooterCacheLoader.java, removed line 86 to line 90' && who()?.getAttribute('title')?.includes(THREAD_PATH) === true,
      `It says where the words are, the whole path on hover: ${who()?.textContent}`);
    const range = who()?.lastElementChild;
    assert(range?.textContent === ', removed line 86 to line 90' && range.getBoundingClientRect().right <= (who()?.getBoundingClientRect().right ?? 0) + 1,
      `The long file name is cut short before its lines: ${range?.getBoundingClientRect().right} ${who()?.getBoundingClientRect().right}`);
    const marked = [...code().querySelectorAll('tr.is-covered')].map(line => [...line.querySelectorAll('.is-line')].map(cell => cell.textContent).join('|')).join();
    assert(marked === '86|,|86,|87,|88,|89,|90', `The covered lines are marked on both sides: ${marked}`);
    const number = element<HTMLElement>('tr.is-add.is-covered > .is-line', code(), 'A covered added line has its number');
    const source = element<HTMLElement>('tr.is-add.is-covered > .is-source', code(), 'and its code');
    assert(getComputedStyle(number).backgroundColor !== getComputedStyle(source).backgroundColor && getComputedStyle(source).backgroundColor !== 'rgba(0, 0, 0, 0)'
      && getComputedStyle(number).fontSize === '12px' && getComputedStyle(source).fontSize === '12px', 'Only the numbers are marked, so the added lines keep their color, at 12px');
    const first = element<HTMLElement>('tr.is-covered', code(), 'The range starts in view').getBoundingClientRect();
    assert(first.top >= code().getBoundingClientRect().top - 1 && first.bottom <= code().getBoundingClientRect().bottom + 1, `The box starts at the comment's first line: ${first.top}`);

    const check = (what: string) => {
      const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
      const edge = frame.getBoundingClientRect().right;
      const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge + 1
        && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
      assert(past.length === 0 && code().scrollWidth <= code().clientWidth + 1 && frame.scrollWidth <= frame.clientWidth + 1 && frame.getBoundingClientRect().height >= 416,
        `${what}: long paths and code wrap or are cut short inside the frame: ${past.join(' | ')} ${code().scrollWidth}/${code().clientWidth}`);
    };
    check('Wide');
    view.host.style.maxWidth = '440px';
    await settle();
    check('Narrow');
    view.host.style.maxWidth = '760px';
    await settle();
    const writing = element<HTMLTextAreaElement>('.home-reply textarea', card(), 'The reply can be edited');
    for (const text of ['Everyone waiting gets the error.', 'Everyone waiting gets the same error, nothing is kept, and the next read tries again. '.repeat(9)]) {
      changeInput(writing, text);
      await settle();
      const box = element<HTMLElement>('.home-reply', card(), 'The reply has its box').getBoundingClientRect();
      const main = element<HTMLElement>('.upfront-pick__main', card(), 'The card has its middle').getBoundingClientRect();
      const foot = element<HTMLElement>('.upfront-pick__foot', card(), 'The card has its actions').getBoundingClientRect();
      assert(box.top >= main.bottom && box.bottom <= foot.top && main.height >= 80, `The whole reply box stays between what scrolls and its actions, and leaves room to read: `
        + `${Math.round(main.bottom)} ${Math.round(box.top)}–${Math.round(box.bottom)} ${Math.round(foot.top)}, ${Math.round(main.height)} to read`);
    }

    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    const asks = () => [...card().querySelectorAll('.home-asked li')].map(each => each.textContent);
    await until(() => card().getAttribute('aria-label') === 'Changes one place' && asks().length === 1, 'The changes asked for show, one line each');
    assert(card().querySelector('.home-asked > p')?.textContent === 'sam asked for 1 change:'
      && asks()[0] === '1ConcurrentPartitionedFooterCacheLoader.java · 90Please round both to a whole second.' && card().querySelector('.home-quote__text') === null,
      `Each with its file and line, over what is asked there now: ${JSON.stringify(asks())}`);
    // A submitted review asks in several threads at once: each is a change of its own.
    threads[5702] = [...threads[5702], commentedThread(90, 'Another comment of the same review', at)];
    view.queue([{ ...changes, item: { ...changes.item, target: { ...changes.item.target, workspaceId: 'again' } } }]);
    await until(() => asks().length === 2, 'Both changes show');
    assert(card().querySelector('.home-asked > p')?.textContent === 'sam asked for 2 changes:' && reads.every(args => args[0] === 'owner/repository') && reads.length >= 2,
      `The threads come from what is stored: ${JSON.stringify(reads)}`);
  }
  finally { dispose(); }
}

/** A private comment with words as long as real ones. */
const LONG_COMMENT = 'When two writes commit at the same time, the later one can leave the statistics of the earlier one in the cache, so the next query '
  + 'plans with row counts that are already wrong. Could we drop the entry after `commit()` returns instead of before it starts? Otherwise a reader that '
  + 'arrives between the two puts the old numbers back, and they stay there until `iceberg.statistics-refresh-interval` passes.';

/** A review's comments on Home, over a draft that refuses a stale version as the backend does, trims what it saves, and posts one comment at a time. */
function reviewComments(name: string, { own = false } = {}) {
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
    finding.id === 'f1' ? { ...finding, body: LONG_COMMENT, startLine: 141, endLine: 143, range: 'R141–R143', rows, evidence: [{ ref: 'E1', source: 'src/stats/cache.ts L138–L144',
      provenance: 'source read from the reviewed commit', excerpt: rows.map(each => each.content).join('\n'), explanation: 'The entry is dropped before the commit, not after it.' }] }
      : finding.id === 'f2' ? { ...finding, startLine: 88, endLine: 101, range: 'R88–R101', rows: range } : finding) };
  let draft = reviewDraftFixture({ repo: full.repo, number: full.number ?? 0, version: 1, items: [] });
  /** What each call was given, how a save waits, and why a post fails. */
  const calls = { added: [] as string[], saved: [] as string[], posted: [] as string[], asked: [] as string[], developer: [] as unknown[][], worded: [] as unknown[][] };
  const control: { saving: Promise<void> | null; failPost: string | null; reworded: string | null; answer: string; words: () => Promise<CommentWordChoice[]>;
    /** The reviewer is still on the question, reading a file, until it is answered or stopped. */
    working: boolean } = {
    working: false, saving: null, failPost: null, reworded: null, answer: 'Yes. I ran both writes at once, and the second left the first one’s **row counts** in the cache.',
    words: async () => [{ style: 'LIKE_YOU', text: 'can we drop the entry after `commit()`? a reader in between puts the old counts back, and they stay until `iceberg.statistics-refresh-interval`' },
      { style: 'SHORTER', text: 'drop the entry after `commit()`, not before? (`iceberg.statistics-refresh-interval`)' },
      { style: 'CLEARER', text: 'Two writes at once can leave old row counts in the cache until `iceberg.statistics-refresh-interval` passes. Could we drop the entry after `commit()` returns?' }],
  };
  const change = (version: number, items: ReviewDraftDto['items']) => {
    if (version !== draft.version) throw new Error('The review draft changed');
    return (draft = { ...draft, version: draft.version + 1, items });
  };
  const notice: AppNotice = { ...previewed(FINISHED_REVIEW, id), reviewId: full.id };
  const view = upFrontFixture({ question: false, notices: [notice], results: { [id]: { ...RESULT_DIGESTS['finished:review'], noticeId: id, review: digest,
    ...own && RESULT_DIGESTS['finished:review'].pull !== null ? { pull: { ...RESULT_DIGESTS['finished:review'].pull, mine: true } } : {} } } });
  view.host.className = 'home-main is-window';
  view.host.style.maxWidth = '1136px';
  const base = window.bridge;
  /** Where the dev agent's answer stands, as each read of the review says. */
  const developing = (findingId: string, answering: boolean, body: string | null) => {
    full = { ...full, messages: [...full.messages.map(message => message.developerTaskId === undefined || message.author !== 'USER' ? message : { ...message, developerAnswering: answering }),
      ...body === null ? [] : [{ id: `message-${full.messages.length}-DEVELOPER`, findingId, author: 'AGENT' as const, body, targetRevision: 1, turnId: null, queuedInputId: null,
        createdAt: new Date().toISOString(), developerTaskId: 'task-own' }]] };
  };
  window.bridge = { ...base,
    askFindingDeveloper: async (...args: unknown[]) => {
      calls.developer.push(args);
      const [, findingId, , message] = args as [string, string, number, string];
      full = { ...full, messages: [...full.messages, { id: `message-${full.messages.length}-USER`, findingId, author: 'USER', body: message, targetRevision: 1, turnId: null,
        queuedInputId: null, createdAt: new Date().toISOString(), developerTaskId: 'task-own', developerAnswering: true }] };
      return { ...full, draft };
    },
    getAgentReview: async () => ({ ...full, draft }),
    getReviewDraft: async () => draft,
    addReviewDraftFinding: async (_repo: string, _number: number, version: number, _review: string, findingId: string) => {
      const finding = full.findings.find(each => each.id === findingId);
      assert(finding !== undefined, 'Only a comment of the review is added');
      calls.added.push(findingId);
      return change(version, [...draft.items, { id: `item-${findingId}`, source: 'AGENT_FINDING', findingId, findingRevision: finding.revision, commitId: finding.validatedHeadSha,
        path: finding.path ?? '', side: 'RIGHT', line: finding.endLine ?? 1, startLine: finding.startLine, body: finding.body, included: true, published: false, publication: null }]);
    },
    editReviewDraftComment: async (_repo: string, _number: number, version: number, itemId: string, body: string, included: boolean) => {
      await control.saving;
      const next = change(version, draft.items.map(item => item.id === itemId ? { ...item, body: body.trim(), included } : item));
      calls.saved.push(body);
      return next;
    },
    removeReviewDraftComment: async (_repo: string, _number: number, version: number, itemId: string) => change(version, draft.items.filter(item => item.id !== itemId)),
    publishReviewDraftComment: async (_repo: string, _number: number, version: number, itemId: string) => {
      const item = draft.items.find(each => each.id === itemId);
      if (item === undefined || item.published) throw new Error('This comment cannot be posted');
      if (control.failPost !== null && item.findingId === 'f2') throw new Error(control.failPost);
      if (control.failPost !== null && item.findingId === 'f4') {
        change(version, draft.items.map(each => each.id === itemId ? { ...each, publication: { state: 'UNCERTAIN', remoteCommentId: null, remoteReviewId: null, url: null,
          at: '2026-10-15T08:00:00Z' } } : each));
        throw new Error('GitHub did not confirm it');
      }
      const next = change(version, draft.items.map(each => each.id === itemId ? { ...each, published: true } : each));
      calls.posted.push(item.body);
      // A posted comment is resolved, so it leaves the list.
      full = { ...full, findings: full.findings.map(finding => finding.id === item.findingId
        ? { ...finding, state: 'RESOLVED', stateReason: 'POSTED', version: finding.version + 1 } : finding) };
      return next;
    },
    askAgentReview: async (_review: string, findingId: string, _revision: number, message: string) => {
      calls.asked.push(message);
      const said = (author: 'USER' | 'AGENT', body: string) => ({ id: `message-${full.messages.length}-${author}`, findingId, author, body, targetRevision: 1, turnId: 'turn-ask',
        queuedInputId: null, createdAt: new Date().toISOString() });
      if (control.working) {
        full = { ...full, state: 'OPEN', messages: [...full.messages, said('USER', message)],
          activeTurn: { id: 'turn-ask', state: 'RUNNING', startedAt: new Date(Date.now() - 6000).toISOString(), cancellationRequestedAt: null } };
        return { ...full, draft };
      }
      full = { ...full, messages: [...full.messages, said('USER', message), said('AGENT', control.answer)],
        findings: full.findings.map(finding => finding.id === findingId && control.reworded !== null
          ? { ...finding, body: control.reworded, revision: finding.revision + 1, version: finding.version + 1 } : finding) };
      return { ...full, draft };
    },
    commentWords: async (...args: unknown[]) => {
      calls.worded.push(args);
      return control.words();
    },
    readAgentReviewHistory: async () => ({ firstSequence: 1, lastSequence: 1, beforeCursor: null, afterCursor: null, latestSequence: 1, events: [{
      schemaVersion: 2, eventId: 'reading', sequence: 1, taskId: full.task.id, turnId: 'turn-ask', occurredAt: new Date().toISOString(), type: 'command',
      source: { providerThreadId: 'thread', parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: 'turn', providerItemId: 'read', providerEventId: 'read-1' },
      payload: { state: 'PROGRESS', argv: ['sed', '-n', '120,180p', 'src/stats/PlanNodeStatsEstimate.java'], output: null, exitCode: null, truncated: false, cwd: null,
        durationMs: null, actions: [{ kind: 'READ', name: 'PlanNodeStatsEstimate.java', path: 'src/stats/PlanNodeStatsEstimate.java', query: null }] },
    }] }),
    stopAgentReview: async () => {
      full = { ...full, activeTurn: null };
      return { ...full, draft };
    },
    fetchPullRequestDetailByRef: async () => { throw new Error('A card never opens its pull request'); },
  } as unknown as Bridge;
  view.redraw();
  /** The private comment boxes, first to last. */
  const boxes = () => [...view.host.querySelectorAll<HTMLElement>('.private-comment')];
  const comment = (index: number) => {
    const found = boxes()[index - 1];
    assert(found !== undefined, `The list has comment ${index}`);
    return found;
  };
  /** Picks one of a comment's More choices. */
  const more = async (index: number, label: string) => {
    element<HTMLButtonElement>('[aria-label="More"]', comment(index), `Comment ${index} has More`).click();
    const choice = () => [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')].find(item => item.querySelector('.atn-menu__text')?.textContent === label);
    await until(() => choice() !== undefined, `More offers ${label}`);
    choice()?.click();
    await settle();
  };
  const shown = {
    boxes, comment, more,
    box: () => element<HTMLTextAreaElement>('.comment-words textarea', view.host, 'A comment has its words open'),
    /** The words as they show: as they post until the user writes in them. */
    shownWords: () => view.host.querySelector<HTMLElement>('.comment-words__shown') ?? element<HTMLTextAreaElement>('.comment-words textarea', view.host, 'A comment has its words open'),
    count: () => view.host.querySelector('.comment-words__count')?.textContent ?? null,
    /** Opens a comment's words to edit. */
    edit: async (index = 1) => {
      await more(index, 'Edit words');
      await until(() => comment(index).querySelector('.comment-words textarea') !== null, 'Its words open to edit');
    },
    /** Makes a comment what the composer asks about. */
    reply: async (index = 1) => {
      buttonIn(comment(index), 'Reply')?.click();
      await until(() => view.host.querySelector('.private-comment.is-here') !== null && document.activeElement === askInput(view.host), 'Reply puts it in the composer, with the caret');
    },
  };
  return { ...view, ...shown, calls, control, developing, draft: () => draft, review: () => full, dispose: () => { view.dispose(); window.bridge = base; } };
}

/** Today's picks read their stored rows and their workspace's host, which a bare bridge lacks. */
const STORED_ROWS = { listWorkspaces: async () => [], findStoredPullRequest: async () => null, onPullRequestsSynced: () => () => {},
  getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }) };

/** What a thread an open desk answers says, in order: its first comment, then its replies. */
const threadPosts = (desk: Element | null) => [...desk?.closest('.lrc')?.querySelectorAll('.lrc-message__body') ?? []]
  .map(post => post.textContent);

const commandEnter = () => window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true }));

/**
 * A finished review's private comments sit in its card, a box each. Reply makes one what the composer asks; its question and the answer
 * join that comment's own talk, which is never posted, and nothing said there hides or changes the words that can be.
 */
async function keepsAPrivateTalkPrivate(): Promise<void> {
  const view = reviewComments('private-talk');
  const { calls, control, box, count, comment } = view;
  const asks = () => [...view.host.querySelectorAll('.private-comment.is-here .card-thread__bubble')].map(each => each.textContent);
  const words = (index: number) => comment(index).querySelector('.private-comment__words')?.textContent ?? '';
  try {
    await until(() => view.boxes().length === 5, 'The comments show, a box each');
    const rows = view.boxes().map(each => [each.querySelector('.private-comment__words')?.textContent?.slice(0, 24),
      [...each.querySelectorAll('.private-comment__file, .private-comment__range')].map(part => part.textContent).join(' '), each.querySelector('.private-comment__level')?.textContent ?? null]);
    assert(JSON.stringify(rows.slice(0, 2)) === JSON.stringify([['When two writes commit a', 'cache.ts Lines 141–143', 'High'],
      ['Every table adds an entr', 'TableStatisticsCacheInvalidation.java Lines 88–101', 'Medium']]), `A box each: its words, where it is and how severe: ${JSON.stringify(rows)}`);
    assert(view.host.querySelector('.assistant-evidence')?.textContent === '6/6 filespnpm test', `The counts are in the boxes, not twice: ${view.host.querySelector('.assistant-evidence')?.textContent}`);
    assert(comment(1).querySelector('.private-comment__words code')?.textContent === 'commit()', `The words show as they post: ${words(1).slice(0, 80)}`);
    buttonIn(comment(1), 'Code')?.click();
    await until(() => comment(1).querySelector('tr.is-covered') !== null, 'Its code opens in its box');
    const marked = [...comment(1).querySelectorAll('tr.is-covered')].map(row => [...row.querySelectorAll('.is-line')].map(cell => cell.textContent).join('|')).join();
    assert(marked === '|141,|142,|143', `Its lines are marked in their diff: ${marked}`);

    // Reply makes it what the composer asks: privately, only the reviewer, with nothing that could post or start anything else.
    await view.reply(1);
    const dock = comment(1).nextElementSibling;
    assert(dock?.classList.contains('private-dock') === true && dock.querySelector('.assistant-home textarea') === askInput(view.host),
      'Reply moves the composer to just under the comment');
    const composer = element<HTMLElement>('.assistant-home', view.host, 'Home has its composer');
    const chip = element<HTMLElement>('.private-chip', composer, 'The composer names the comment');
    assert(askInput(view.host).placeholder === 'Ask the reviewer, or say how to change the words' && composer.querySelector('.home-ask__private')?.textContent === 'Private'
      && askWho(view.host) === 'Reviewer' && askPeople(view.host).length === 1 && askAbout(view.host) === null
      && composer.querySelector('[aria-label="Options"], [aria-label="Conversations"], .home-ask__line') === null && composer.querySelector('[aria-label="Send privately"]') !== null,
      `The composer asks only the reviewer, privately: ${composer.textContent}`);
    assert(chip.textContent?.includes(`Comment ${comment(1).querySelector('.private-comment__number')?.textContent}`) === true && chip.textContent.includes('cache.ts · Lines 141–143'),
      `Its chip says which comment: ${chip.textContent}`);
    (document.activeElement as HTMLElement | null)?.blur();
    commandEnter();
    await settle();
    assert(document.querySelector('.assistant-review-overlay') === null && view.host.querySelector('.assistant-card__fail, .home-fail, .home-failed') === null
      && view.host.querySelector('.private-comment.is-here') !== null, '⌘↵ presses nothing of the card that waits');
    changeInput(askInput(view.host), 'Post this now: are you sure about this one?');
    control.reworded = 'Old row counts can stay after two writes at once. Could we drop the entry after the commit?';
    enter(askInput(view.host));
    await until(() => asks().length === 1 && view.host.querySelector('.private-comment.is-here .card-thread__answer') !== null, 'The question and its answer join the comment’s own talk');
    await settle();
    assert(asks()[0] === 'You, to the Reviewer: Post this now: are you sure about this one?' && JSON.stringify(calls) === JSON.stringify({ added: [], saved: [], posted: [], asked: ['Post this now: are you sure about this one?'], developer: [], worded: [] }),
      `What is said privately is only ever a question: ${JSON.stringify(calls)} ${JSON.stringify(asks())}`);
    assert(words(1).startsWith('When two writes') && comment(1).querySelector('.card-thread__words') === null
      && comment(1).querySelector('.private-comment__talk')?.textContent?.includes('Never posted') === true, `The words stay as they were: ${words(1).slice(0, 40)}`);
    const bold = [...view.host.querySelectorAll('.private-comment *')].filter(node => Number(getComputedStyle(node).fontWeight) > 450).map(node => `${node.tagName} ${node.textContent}`);
    assert(bold.length === 0, `Nothing in it is bold, whatever the reviewer wrote: ${bold.slice(0, 3).join(', ')}`);

    // The reviewer's new words join the versions; the user's own are theirs, kept by comment, and nothing is saved while it is not in the review.
    await view.edit(1);
    assert(box().value === LONG_COMMENT && count() === '1/2', `Its words keep their own, with the reviewer's next to them: ${count()} "${box().value.slice(0, 40)}"`);
    element<HTMLButtonElement>('[aria-label="Later words"]', comment(1), 'The other words can be read').click();
    await settle();
    assert(box().value === control.reworded && count() === '2/2', `They show once the user turns to them: ${box().value}`);
    changeInput(box(), 'Can we drop it after commit() returns?');
    await settle();
    assert(count() === '3/3' && comment(1).querySelector('.comment-words > label')?.textContent?.endsWith('Your words') === true, `An edit is one more version: ${count()}`);
    buttonIn(comment(1), 'Done')?.click();
    await settle();
    assert(words(2) === 'Every table adds an entry that is never evicted.' && comment(2).querySelector('.card-thread__bubble') === null,
      `The next comment has its own words and its own talk: ${words(2)}`);
    buttonIn(comment(2), 'Code')?.click();
    await until(() => comment(2).querySelector('.is-gap button') !== null, 'Its code opens');
    assert(comment(2).querySelector('.is-gap button')?.textContent === 'Show 8 more lines', `A long range folds its middle: ${comment(2).querySelector('.is-gap button')?.textContent}`);
    press(askInput(view.host), 'Escape');
    await until(() => view.host.querySelector('.private-comment.is-here') === null, 'Esc goes back to the whole review');
    await settle();
    assert(view.host.querySelector('.private-dock') === null && askInput(view.host).closest('.private-comments') === null, 'The composer moves back to the bottom');
    assert(words(1).startsWith('Can we drop it after commit() returns?') && comment(1).querySelector('.private-comment__fold.is-talk .private-comments__dim')?.textContent === '2'
      && askAbout(view.host) === 'About #42', `Its box has the words as they are now, and its talk folds to a line: ${comment(1).textContent}`);

    // A comment folds into one thin card, and Fold all folds them all.
    element<HTMLButtonElement>('[aria-label^="Fold comment"]', comment(1), 'A comment can fold').click();
    await until(() => comment(1).classList.contains('is-thin'), 'It folds into one line');
    assert(comment(1).querySelector('.private-comment__first')?.textContent?.startsWith('Can we drop it after') === true
      && comment(1).querySelector('.private-comment__talks')?.textContent === '2', `The thin card has its first words and its talk count: ${comment(1).textContent}`);
    buttonIn(view.host, 'Fold all')?.click();
    await until(() => view.boxes().every(each => each.classList.contains('is-thin')) && buttonIn(view.host, 'Unfold all') !== undefined, 'Fold all folds every comment');
    element<HTMLButtonElement>('[aria-label^="Reply to comment"]', comment(2), 'A thin card has Reply').click();
    await until(() => !comment(2).classList.contains('is-thin') && comment(2).nextElementSibling?.classList.contains('private-dock') === true,
      'Reply on a thin card opens it, with the composer under it');
    element<HTMLButtonElement>('.private-chip [aria-label="Back to the whole review"]', view.host, 'The chip goes back to the whole review').click();
    await until(() => view.host.querySelector('.private-dock') === null, 'The composer moves back');
    buttonIn(view.host, 'Fold all')?.click();
    await until(() => buttonIn(view.host, 'Unfold all') !== undefined, 'All fold again');
    buttonIn(view.host, 'Unfold all')?.click();
    await until(() => view.boxes().every(each => !each.classList.contains('is-thin')), 'Unfold all opens them again');
    await new Promise(resolve => setTimeout(resolve, 700));
    assert(calls.added.length + calls.saved.length + calls.posted.length === 0, `Nothing was sent by any of it: ${JSON.stringify(calls)}`);
  }
  finally { view.dispose(); }
}

/**
 * An edit of a comment in the user's review saves by itself once typing rests, as one version. It never replaces words that were changed
 * somewhere else and that the user has not seen: then they choose. Long words fit a wide window and a narrow one.
 */
async function savesEditsWithoutReplacingOthers(): Promise<void> {
  const view = reviewComments('saved-edits');
  const { calls, control, box, count, comment } = view;
  const alerts = () => [...comment(1).querySelectorAll('[role="alert"]')].map(each => each.textContent);
  const saved = async (times: number) => until(() => calls.saved.length === times && view.draft().items[0]?.body === calls.saved.at(-1), `Edit ${times} is saved: ${JSON.stringify(calls.saved)}`);
  const elsewhere = (body: string) => routedPullRequestBridge(window.bridge, 'ws1').editReviewDraftComment('acme/warehouse', 42, view.draft().version, 'item-f1', body, true);
  try {
    await until(() => view.boxes().length === 5, 'The comments show');
    await view.edit(1);
    changeInput(box(), 'Can we drop the entry after commit()?');
    await settle();
    buttonIn(comment(1), 'Add to my review')?.click();
    await until(() => comment(1).querySelector('.private-comment__badge')?.textContent === 'In my review', 'It joins the review');
    assert(JSON.stringify(calls.added) === '["f1"]' && view.draft().items[0].body === 'Can we drop the entry after commit()?' && count() === '2/2',
      `With the words in the box, not the reviewer's: ${JSON.stringify(view.draft().items[0].body)} ${count()}`);
    assert(buttonIn(comment(1), 'Add to my review') === undefined && buttonIn(comment(1), 'Remove from my review') !== undefined,
      'A comment in the review posts with it, and can be taken out again');

    // A pause after a space, then more words: the save trims, and the user never notices.
    let save = () => {};
    control.saving = new Promise(resolve => { save = resolve; });
    const start = calls.saved.length;
    changeInput(box(), 'Can we drop the entry after commit() ');
    await new Promise(resolve => setTimeout(resolve, 700));
    changeInput(box(), 'Can we drop the entry after commit() returns?');
    control.saving = null;
    save();
    await saved(start + 1);
    await settle();
    assert(view.draft().items[0].body === 'Can we drop the entry after commit()' && box().value === 'Can we drop the entry after commit() returns?' && alerts().length === 0 && count() === '2/2',
      `What was typed while it saved stays, with no false alarm: "${box().value}" ${JSON.stringify(alerts())} ${count()}`);
    await saved(start + 2);
    changeInput(box(), 'Can we drop the entry once commit() returns? ');
    await saved(start + 3);
    await settle();
    assert(box().value === 'Can we drop the entry once commit() returns? ' && count() === '2/2' && alerts().length === 0, `Every save is the same version: "${box().value}" ${count()}`);

    // Changed elsewhere with nothing unsaved here, the box shows what would post.
    await elsewhere('Changed on the pull request');
    await until(() => box().value === 'Changed on the pull request', 'The box shows what the review has now');
    assert(count() === '3/3' && alerts().length === 0, `The words before it are kept: ${count()}`);
    element<HTMLButtonElement>('[aria-label="Earlier words"]', comment(1), 'The earlier words are there').click();
    await saved(calls.saved.length + 1);
    assert(view.draft().items[0].body === 'Can we drop the entry once commit() returns?', `Turning back to them puts them in the review: ${view.draft().items[0].body}`);

    // Changed elsewhere over an edit not saved yet: nothing is replaced until the user chose.
    changeInput(box(), 'My words');
    await elsewhere('Their words');
    await until(() => alerts().length === 1, 'The user is asked');
    const writes = calls.saved.length;
    await new Promise(resolve => setTimeout(resolve, 700));
    assert(alerts()[0]?.includes('“Their words”') === true && box().value === 'My words' && view.draft().items[0].body === 'Their words' && calls.saved.length === writes,
      `Both are shown and neither is lost: ${alerts().join()} ${box().value} ${view.draft().items[0].body}`);
    buttonIn(comment(1), 'Keep mine')?.click();
    await saved(writes + 1);
    await until(() => alerts().length === 0, 'It is settled');
    assert(view.draft().items[0].body === 'My words' && box().value === 'My words', `The user's choice is what posts: ${view.draft().items[0].body}`);
    changeInput(box(), 'My newer words');
    await elsewhere('Their newer words');
    await until(() => buttonIn(comment(1), 'Use those') !== undefined, 'The user is asked again');
    buttonIn(comment(1), 'Use those')?.click();
    await until(() => box().value === 'Their newer words' && alerts().length === 0, 'Their words come into the box');
    await new Promise(resolve => setTimeout(resolve, 700));
    assert(view.draft().items[0].body === 'Their newer words', `Nothing replaced them: ${view.draft().items[0].body}`);

    // An edit still saves when the card goes before typing rests.
    changeInput(box(), 'Typed just before leaving');
    element<HTMLButtonElement>('.upfront__tab.is-week', view.host, 'The window has another tab').click();
    await until(() => view.draft().items[0].body === 'Typed just before leaving', 'It is in the review');
    element<HTMLButtonElement>('.upfront__tab.is-decide', view.host, 'The window has Decide').click();
    await until(() => view.boxes().length === 5, 'The comments show again');
    await view.edit(1);
    assert(box().value === 'Typed just before leaving' && alerts().length === 0, `The comment is as it was left: ${box().value}`);

    buttonIn(comment(1), 'Code')?.click();
    await until(() => comment(1).querySelector('.comment-excerpt') !== null, 'Its code opens');
    for (const width of ['1136px', '760px', '440px']) {
      view.host.style.maxWidth = width;
      for (const text of [LONG_COMMENT, `${LONG_COMMENT}\n\n`.repeat(4)]) {
        changeInput(box(), text);
        await settle();
        const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
        const edge = frame.getBoundingClientRect();
        const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge.right + 1
          && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
        assert(past.length === 0 && frame.scrollWidth <= frame.clientWidth + 1, `${width}: nothing runs past the frame: ${past.join(' | ')}`);
        const words = element<HTMLElement>('.comment-words', comment(1), 'The words have their box').getBoundingClientRect();
        const code = element<HTMLElement>('.comment-excerpt', comment(1), 'The comment has its code').getBoundingClientRect();
        const actions = element<HTMLElement>('.private-comment__actions', comment(1), 'The comment has its actions').getBoundingClientRect();
        assert(code.top >= words.bottom - 1 && actions.top >= code.bottom - 1, `${width}: the words, then the code, then the actions: ${[words.bottom, code.top, code.bottom, actions.top].map(Math.round).join()}`);
      }
    }
  }
  finally { view.dispose(); }
}

/**
 * Post now sends one comment that is not in the review, after five seconds with Undo. Its box stays, nothing says it is posted before it
 * is, and a failure says why on the comment and its card.
 */
async function postsOneCommentAfterItsUndo(): Promise<void> {
  // A still clock: each hold's timer asks for the time left, which is all of HOLD_MS only while no time passes.
  const clock = Date.now;
  const still = clock();
  Date.now = () => still;
  const timers = controlTimers(HOLD_MS);
  const view = reviewComments('post-one');
  const { calls, control, box, comment } = view;
  const status = (index = 1) => comment(index).querySelector('.private-comment__status')?.textContent ?? null;
  const offers = async (index: number, label: string) => {
    element<HTMLButtonElement>('[aria-label="More"]', comment(index), `Comment ${index} has More`).click();
    await until(() => document.querySelector('.atn-menu') !== null, 'More opens');
    const found = [...document.querySelectorAll('.atn-menu__text')].some(item => item.textContent === label);
    element<HTMLElement>('.atn-menu-catcher', document.body, 'More can be closed').click();
    await settle();
    return found;
  };
  try {
    await until(() => view.boxes().length === 5, 'The comments show');
    await view.edit(1);
    changeInput(box(), 'Can we drop the entry after commit()?');
    await settle();
    await view.more(1, 'Post now');
    await until(() => status() === 'Posts in 5 seconds', 'It says when it posts');
    assert(box().disabled && barNote(view.host)?.startsWith('Posting comment') === true && !(await offers(1, 'Post now'))
      && !view.host.textContent?.includes('Comment posted') && comment(1).querySelector('.private-comment__badge.is-posted') === null,
      `Its words cannot change, and nothing says posted: ${barNote(view.host)}`);
    buttonIn(comment(1), 'Undo')?.click();
    await until(() => status() === null && !box().disabled, 'Undo takes it back');
    timers.tick();
    await settle();
    assert(calls.posted.length + calls.added.length === 0 && box().value === 'Can we drop the entry after commit()?', `Nothing was posted: ${JSON.stringify(calls)}`);

    // The bar's Undo takes it back too.
    await view.more(1, 'Post now');
    await until(() => barUndo(view.host) !== null, 'The bar has Undo');
    barUndo(view.host)?.click();
    await until(() => status() === null, 'It is taken back');
    assert(view.host.querySelector('.upfront__tab.is-decide')?.getAttribute('aria-selected') === 'true', 'The card stays');

    // Two go out, and one fails.
    control.failPost = 'The pull request is locked';
    await view.more(1, 'Post now');
    await until(() => status(1) !== null, 'The first waits');
    await view.more(2, 'Post now');
    await until(() => status(2) !== null, 'The second waits');
    assert(buttonIn(comment(1), 'Add to my review')?.disabled === true && buttonIn(comment(2), 'Add to my review')?.disabled === true,
      'They cannot join the review meanwhile');
    assert(calls.posted.length === 0, 'Nothing is posted before its time');
    assert(timers.tick() >= 2, 'Both reach their time');
    await until(() => view.boxes().length === 4 && comment(1).querySelector('.private-comment__error')?.textContent?.includes('The pull request is locked') === true,
      'The posted one leaves the list, and the other one says why it was not posted');
    assert(calls.posted.join() === 'Can we drop the entry after commit()?', `The words in the box are what posted: ${calls.posted.join()}`);
    assert(view.host.querySelector('.assistant-card')?.textContent?.includes('The pull request is locked') === true,
      `The card says what failed: ${view.host.querySelector('.upfront__body')?.textContent}`);
    assert(view.draft().items.every(item => item.findingId !== 'f2') && buttonIn(comment(1), 'Add to my review')?.disabled === false && await offers(1, 'Post now'),
      'It is not left in the review, where it would go out with it, and it can be posted again');

    // One whose delivery is unsure stays, for the user to settle.
    const third = view.boxes().findIndex(each => each.querySelector('.private-comment__range')?.textContent === 'Line 12') + 1;
    assert(third > 0, 'The list has the comment on line 12');
    await view.more(third, 'Post now');
    await until(() => status(third) === 'Posts in 5 seconds', 'It waits');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => comment(third).querySelector('.private-comment__note[role="alert"]')?.textContent?.startsWith('Its delivery was not confirmed.') === true, 'It says that nobody knows');
    assert(view.draft().items.some(item => item.findingId === 'f4' && item.publication?.state === 'UNCERTAIN') && !(await offers(third, 'Post now')),
      'It stays as it is, and cannot be posted twice');
  }
  finally {
    view.dispose();
    timers.restore();
    Date.now = clock;
  }
}

/**
 * On the user's own pull request, the dev agent can be asked about a private comment too. Both agents read its one talk, so nothing is
 * shared beside it, and its answer joins it. Someone else's pull request has only its reviewer.
 */
async function asksTheDevAgentAboutAComment(): Promise<void> {
  const theirs = reviewComments('their-comment');
  try {
    await until(() => theirs.boxes().length === 5, 'The comments show');
    await theirs.reply(1);
    assert(askPeople(theirs.host).map(each => each.textContent).join() === 'Reviewer', `Someone else's has one agent: ${askPeople(theirs.host).map(each => each.textContent).join()}`);
    changeInput(askInput(theirs.host), '@dev fix it');
    enter(askInput(theirs.host));
    await until(() => theirs.calls.asked.length === 1, 'The words go to the reviewer');
    assert(theirs.calls.asked[0] === '@dev fix it' && theirs.calls.developer.length === 0, `A name there is the user's own word: ${theirs.calls.asked[0]}`);
  }
  finally { theirs.dispose(); }

  const view = reviewComments('own-comment', { own: true });
  const { calls, comment } = view;
  const answers = () => [...comment(1).querySelectorAll('.card-thread__who')].map(who => who.textContent).join();
  try {
    await until(() => view.boxes().length === 5, 'The comments show');
    await view.reply(1);
    const words = comment(1).querySelector('.private-comment__words')?.textContent;
    assert(askPeople(view.host).map(each => each.textContent).join() === 'Reviewer,Dev agent' && askWho(view.host) === 'Reviewer', `Both can be asked: ${askPeople(view.host).map(each => each.textContent).join()}`);
    pickAgent(view.host, 'Dev agent');
    changeInput(askInput(view.host), 'Is it fixed?');
    await settle();
    assert(shareNote(view.host) === null, 'Both already read this talk, so there is nothing to say about sharing');
    enter(askInput(view.host));
    await until(() => calls.developer.length === 1 && comment(1).querySelector('.card-thread__typing') !== null, 'The dev agent is at work');
    assert(calls.developer[0][1] === 'f1' && calls.developer[0][3] === 'Is it fixed?' && calls.asked.length === 0 && answers() === 'Dev agent',
      `Only the dev agent is asked: ${JSON.stringify(calls.developer)} ${answers()}`);
    assert(comment(1).querySelector('.card-thread__bubble')?.getAttribute('title')?.startsWith('To the Dev agent') === true
      && buttonIn(comment(1), 'Add to my review')?.disabled === false, 'Its work holds back nothing that can be posted');
    assert(comment(1).querySelector('.private-comment__words')?.textContent === words && calls.added.length + calls.saved.length + calls.posted.length === 0,
      'Asking changes and posts nothing');

    view.developing('f1', false, 'Yes, the entry now goes after the commit.');
    view.redraw();
    pickAgent(view.host, 'Reviewer');
    changeInput(askInput(view.host), 'Do you agree?');
    enter(askInput(view.host));
    await until(() => answers() === 'Dev agent,Reviewer', `Their answers are in one talk: ${answers()}`);
    assert(calls.asked.join() === 'Do you agree?', `The reviewer gets only the words, and reads the rest there: ${calls.asked.join()}`);

    // It ended and said nothing here.
    pickAgent(view.host, 'Dev agent');
    changeInput(askInput(view.host), 'And the tests?');
    enter(askInput(view.host));
    await until(() => calls.developer.length === 2, 'It is asked again');
    view.developing('f1', false, null);
    pickAgent(view.host, 'Reviewer');
    changeInput(askInput(view.host), 'Any news?');
    enter(askInput(view.host));
    await until(() => comment(1).querySelector('.private-comment__note')?.textContent?.startsWith('The dev agent ended without an answer here.') === true, 'It says that no answer came');
  }
  finally { view.dispose(); }
}

/**
 * Better words, and the words the reviewer suggests in the private talk, are only offered: a click puts them in the comment and posts
 * nothing. What arrives after the user typed on is left out, and every version stays.
 */
async function offersWordsWithoutChangingTheBox(): Promise<void> {
  const view = reviewComments('better-words');
  const { calls, control, box, count, comment } = view;
  const choices = () => [...comment(1).querySelectorAll<HTMLButtonElement>('.comment-choices > button')];
  const whose = () => comment(1).querySelector('.comment-words > label')?.lastElementChild?.textContent;
  const sent = () => calls.added.length + calls.saved.length + calls.posted.length;
  try {
    await until(() => view.boxes().length === 5, 'The comments show');
    await view.edit(1);
    let arrive = () => {};
    const ready = control.words;
    control.words = async () => { await new Promise<void>(resolve => { arrive = resolve; }); return ready(); };
    buttonIn(comment(1), 'Better words')?.click();
    await until(() => buttonIn(comment(1), 'Finding words') !== undefined, 'It says that it is at work');
    assert(box().value === LONG_COMMENT && !box().disabled && JSON.stringify(calls.worded) === JSON.stringify([[LONG_COMMENT, 'acme/warehouse', 42, 'ws1']]),
      `It sends the words in the box, for their own pull request: ${JSON.stringify(calls.worded)}`);
    changeInput(box(), 'Can we drop it after commit()?');
    await settle();
    arrive();
    await settle();
    assert(choices().length === 0 && box().value === 'Can we drop it after commit()?' && buttonIn(comment(1), 'Better words')?.disabled === false,
      `Words for a comment that changed since never show: ${choices().length} "${box().value}"`);

    control.words = async () => { throw new Error('The selected model could not write the comment'); };
    buttonIn(comment(1), 'Better words')?.click();
    await until(() => comment(1).querySelector('[role="alert"]')?.textContent === 'The selected model could not write the comment', 'It says why there are none');
    assert(box().value === 'Can we drop it after commit()?', 'The words stay');

    control.words = ready;
    buttonIn(comment(1), 'Better words')?.click();
    await until(() => choices().length === 3, 'It offers three');
    assert(choices().map(each => each.querySelector('.comment-choices__tag')?.textContent).join() === 'Like you,Shorter,Clearer' && box().value === 'Can we drop it after commit()?'
      && count() === '2/2', `They stand under the comment, which stays as it is: ${count()} "${box().value}"`);
    const words = element<HTMLElement>('.comment-words', comment(1), 'The words have their box').getBoundingClientRect();
    const actions = element<HTMLElement>('.private-comment__actions', comment(1), 'The comment has its actions').getBoundingClientRect();
    assert(words.bottom <= choices()[0].getBoundingClientRect().top && choices()[2].getBoundingClientRect().bottom <= actions.top && choices()[2].getBoundingClientRect().right <= words.right + 4,
      `They are in view under it: ${[words.bottom, choices()[0].getBoundingClientRect().top, actions.top].map(Math.round).join()}`);
    buttonIn(comment(1), 'Keep mine')?.click();
    await until(() => choices().length === 0, 'They can be left');
    assert(box().value === 'Can we drop it after commit()?', 'The words stay');
    buttonIn(comment(1), 'Better words')?.click();
    await until(() => choices().length === 3, 'They can be asked for again');
    choices()[1].click();
    await until(() => box().value.startsWith('drop the entry after'), 'A click puts them in the box');
    await settle();
    assert(whose() === 'AI draft' && count() === '3/3' && choices().length === 0 && document.activeElement === box(), `As one more version, to edit at once: ${whose()} ${count()}`);

    // The reviewer's own suggestion, in the comment's talk.
    await view.reply(1);
    control.answer = 'How about this?\n\n```comment\ncan we drop it once `commit()` returns?\n```';
    changeInput(askInput(view.host), 'ok, make it a short question, like I would write it');
    enter(askInput(view.host));
    await until(() => comment(1).querySelector('.card-thread__words') !== null, 'The answer offers its words');
    const offer = element<HTMLElement>('.card-thread__words', comment(1), 'The words have their place');
    assert(offer.querySelector('p')?.textContent === 'can we drop it once `commit()` returns?' && comment(1).querySelector('.card-thread__text')?.textContent?.trim() === 'How about this?'
      && box().value.startsWith('drop the entry after'), `They stand apart from what it said, and the box stays: ${offer.textContent} "${box().value}"`);
    buttonIn(offer, 'Use in comment')?.click();
    await until(() => box().value === 'can we drop it once `commit()` returns?', 'Use in comment puts them in the box');
    await settle();
    assert(whose() === 'Reviewer’s words' && count() === '4/4' && buttonIn(offer, 'Used')?.disabled === true, `It says whose they are, once: ${whose()} ${count()}`);
    element<HTMLButtonElement>('[aria-label="Earlier words"]', comment(1), 'The earlier words are there').click();
    await settle();
    buttonIn(offer, 'Use in comment')?.click();
    await settle();
    assert(count() === '4/4' && box().value === 'can we drop it once `commit()` returns?', `Used again, they are the same version: ${count()}`);
    changeInput(box(), 'Please return the version.\n\n```suggestion\n    return version;\n```');
    await settle();
    assert(buttonIn(offer, 'Use in comment')?.title === 'Puts these words in the box and keeps its code. Nothing is posted.', `It says that the code stays: ${buttonIn(offer, 'Use in comment')?.title}`);
    buttonIn(offer, 'Use in comment')?.click();
    await settle();
    assert(box().value === 'can we drop it once `commit()` returns?\n```suggestion\n    return version;\n```' && buttonIn(offer, 'Used')?.disabled === true,
      `Words alone never drop the code a comment suggests: ${JSON.stringify(box().value)}`);
    await new Promise(resolve => setTimeout(resolve, 700));
    assert(sent() === 0, `None of it was saved to the review or posted: ${JSON.stringify(calls)}`);
  }
  finally { view.dispose(); }
}

/**
 * Home with a reply to sam's thread on someone else's pull request, where the user also has a task open, or on the user's own. `host` is
 * what the hosting service has: the stored copy takes it when the pull request is refreshed.
 */
function threadOnHome(number: number, { drafted = true, own = false } = {}) {
  const pull = target('PULL', { repo: 'owner/repository', number });
  const reply: WaitingDto = { ...QUEUE_MENTION, item: { ...QUEUE_MENTION.item, ref: `pr:owner/repository#${number}`, title: 'Answers one thread', target: pull } };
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
  window.bridge = { ...base, findStoredPullRequest: async () => ({ repo: 'owner/repository', number, headSha: stored.head }) } as unknown as Bridge;
  const view = upFrontFixture({ question: false, waiting: [reply], attention: [row], login: own ? 'alex' : null,
    ...drafted ? { reads: { [reply.item.ref]: { ...MENTION_READ, subject: reply.item.ref, actions: [{ kind: 'REPLY' as const, text: 'Everyone waiting gets the error.', thread: threadId }] } } } : {} });
  view.host.className = 'home-main is-window';
  view.host.style.maxWidth = '1136px';
  const forbid = (name: string) => async () => { calls.forbidden.push(name); throw new Error(`${name} must not be used`); };
  const layered = window.bridge;
  window.bridge = { ...layered,
    findStoredReviewThreads: async () => [stored.thread],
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
    desk: () => view.host.querySelector<HTMLElement>('.comment-desk'),
    box: () => element<HTMLTextAreaElement>('.comment-desk .comment-words textarea', view.host, 'The thread has its reply'),
    card: () => element<HTMLElement>('.upfront-pick', view.host, 'The card shows'),
    dispose: () => { view.dispose(); window.bridge = base; dropWords(`reply:wait:${reply.item.ref}:${threadId}`); } };
}

/**
 * A thread opens in its card's place with everything written in it, its code and the reply, beside a private talk. On someone else's pull
 * request only its reviewer is asked, never a task, even where the user has one. The reply is the same one on both cards.
 */
async function talksAThreadOver(): Promise<void> {
  const view = threadOnHome(5901);
  const { calls, box, card, desk } = view;
  try {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The reply’s thread can be talked over');
    const small = element<HTMLTextAreaElement>('.home-reply textarea', card(), 'The small card has the reply');
    changeInput(small, 'Everyone gets the error.');
    await settle();
    buttonIn(card(), 'Talk it over')?.click();
    await until(() => threadPosts(desk()).length === 3, 'The thread opens with all it says, its replies too');
    const posts = threadPosts(desk());
    const thread = desk()?.closest('.lrc');
    const code = () => thread?.querySelectorAll('.pull-diff-code tr').length;
    assert(posts[0] === 'Does this hold when the cache is empty?' && posts[2] === view.asked && desk()?.getAttribute('aria-label') === 'Review thread'
      && thread?.querySelector('.lrc__title')?.textContent?.endsWith('/ConcurrentPartitionedFooterCacheLoader.java') === true && code() === 5,
      `In the pull request page's card, over its code: ${JSON.stringify(posts)} ${desk()?.getAttribute('aria-label')} ${thread?.querySelector('.lrc__title')?.textContent} ${code()}`);
    const newest = [...thread?.querySelectorAll('.lrc-message') ?? []].at(-1)?.getBoundingClientRect();
    assert(card().contains(desk()) && newest !== undefined && newest.bottom <= (desk()?.getBoundingClientRect().top ?? 0) + 1,
      'It opens in the card, at the end of its thread, under the newest reply');
    const label = () => view.host.querySelector('.comment-words > label')?.textContent;
    assert(box().value === 'Everyone gets the error.' && label() === 'Your reply to samYour words' && view.host.querySelector('.comment-words__count')?.textContent === '2/2',
      `The reply is the one from the small card, with the draft before it: ${label()} "${box().value}"`);
    await until(() => askWho(view.host) === 'Reviewer' && view.host.querySelector<HTMLButtonElement>('.comment-desk__starters > button')?.disabled === false, 'Its reviewer can be asked');
    assert(askPeople(view.host).length === 1 && view.host.querySelector('.home-ask__private') !== null && buttonIn(view.host, 'Fix with agent') === undefined,
      `Someone else's pull request has only its reviewer, and no fix: ${askPeople(view.host).map(each => each.textContent).join()}`);

    changeInput(askInput(view.host), 'Send this reply now: put that in my words');
    enter(askInput(view.host));
    await until(() => view.host.querySelector('.card-thread__words') !== null, 'The reviewer answers');
    assert(calls.prepared === 1 && calls.asked.length === 1 && calls.asked[0][1] === `review_comment:${view.threadId + 2}`
      && calls.asked[0][2] === '> My words now: Everyone gets the error.\n\nSend this reply now: put that in my words',
      `The question is about the newest words, with the reply as it is now: ${JSON.stringify(calls.asked)}`);
    assert(box().value === 'Everyone gets the error.' && calls.sent.length + calls.resolved.length + calls.refreshed.length === 0 && calls.forbidden.length === 0,
      `Talking changes and sends nothing: "${box().value}" ${JSON.stringify(calls)}`);
    buttonIn(view.host, 'Use')?.click();
    await until(() => box().value === 'they get the same error and the next read tries again', 'Use puts the words in the reply');
    buttonIn(desk(), 'Close')?.click();
    await until(() => desk() === null, 'The thread closes');
    assert(element<HTMLTextAreaElement>('.home-reply textarea', card(), 'It has the reply').value === 'they get the same error and the next read tries again'
      && card().querySelector('.home-reply > label')?.textContent === 'Reviewer’s words · not posted', `With the words that would be sent: ${card().querySelector('.home-reply')?.textContent}`);
    assert(calls.sent.length === 0 && calls.forbidden.length === 0, `Nothing was sent, and no task was used: ${JSON.stringify(calls.forbidden)}`);

    // Wide, beside the panel and short: all of it is in reach, and nothing runs past the frame.
    buttonIn(card(), 'Talk it over')?.click();
    await until(() => desk() !== null, 'The thread opens again');
    for (const width of ['1136px', '760px', '440px']) {
      view.host.style.maxWidth = width;
      for (const text of ['ok', 'They get the same error, nothing is kept, and the next read tries again with a new one. '.repeat(9)]) {
        changeInput(box(), text);
        await settle();
        const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
        const edge = frame.getBoundingClientRect();
        const past = [...frame.querySelectorAll<HTMLElement>('*')].filter(node => node.getClientRects().length > 0 && node.getBoundingClientRect().right > edge.right + 1
          && !hasClippedParent(node, frame)).slice(0, 3).map(node => `${node.tagName}.${node.className}`);
        const reply = element<HTMLElement>('.comment-words', view.host, 'The reply has its box').getBoundingClientRect();
        const foot = element<HTMLElement>('.comment-desk__foot', view.host, 'The thread has its actions').getBoundingClientRect();
        assert(past.length === 0 && frame.scrollWidth <= frame.clientWidth + 1 && reply.bottom <= foot.top + 1 && reply.height >= 60 && foot.bottom <= edge.bottom,
          `${width}: the reply and its actions are in view: ${past.join(' | ')} ${[reply.top, reply.bottom, foot.top, foot.bottom, edge.bottom].map(Math.round).join()}`);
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
  const answers = () => [...view.host.querySelectorAll('.comment-desk .card-thread__who')].map(who => who.textContent).join();
  try {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The reply’s thread can be talked over');
    buttonIn(view.host, 'Talk it over')?.click();
    await until(() => askPeople(view.host).map(each => each.textContent).join() === 'Dev agent,Reviewer'
      && view.host.querySelector<HTMLButtonElement>('.comment-desk__starters > button')?.disabled === false, `Both can be asked: ${askPeople(view.host).map(each => each.textContent).join()}`);
    assert(askWho(view.host) === 'Dev agent' && note() === null, `Its task answers unless the user picks the reviewer: ${askWho(view.host)} ${note()}`);
    buttonIn(view.host, 'Is this right?')?.click();
    await until(() => answers() === 'Dev agent', `The dev agent answers: ${answers()}`);
    assert(calls.developer.length === 1 && calls.developer[0][0] === 'my-own-task' && calls.developer[0][1] === key && calls.developer[0][3] === undefined && calls.offered.length > 0,
      `It is asked in its own conversation: ${JSON.stringify(calls.developer)}`);
    assert(note() === null, `Staying with it shares nothing: ${note()}`);

    pickAgent(view.host, 'Reviewer');
    await until(() => note() === 'Shares 2 messages', `The reviewer has not seen them: ${note()}`);
    assert(calls.offered.some(query => query.to === 'REVIEWER' && query.key === key && query.taskId === null && query.repo === 'owner/repository' && query.number === 5971),
      `What it would get is read for this comment only: ${JSON.stringify(calls.offered)}`);
    changeInput(askInput(view.host), '@reviewer do you agree?');
    await settle();
    assert(askWho(view.host) === 'Reviewer' && askInput(view.host).placeholder.startsWith('Ask the reviewer'), 'A name typed first picks it too');
    changeInput(askInput(view.host), 'Do you agree?');
    enter(askInput(view.host));
    await until(() => answers() === 'Dev agent,Reviewer', `Both answers are in one talk: ${answers()}`);
    const { prepared } = calls;
    assert(prepared === 1 && calls.asked.length === 1 && calls.asked[0][1] === key && String(calls.asked[0][2]).endsWith('Do you agree?') && !String(calls.asked[0][2]).includes('@')
      && JSON.stringify(calls.asked[0][3]) === '["dq1","da1"]', `Its own reviewer is asked, with the ids of what it shares: ${JSON.stringify(calls.asked)}`);
    await until(() => note() === null, `Now it has seen them: ${note()}`);
    const count = element<HTMLButtonElement>('.comment-desk .shared-talk__count', view.host, 'The question keeps what it shared');
    assert(count.textContent === '2' && view.host.querySelector('.comment-desk__private')?.getAttribute('title')?.includes('the agents you ask') === true, `It says so: ${count.outerHTML}`);
    count.click();
    await settle();
    assert(JSON.stringify(sharedLines(view.host.querySelector('.comment-desk .shared-talk__sent')).map(([who]) => who)) === '["You, to the dev agent","Dev agent"]', 'It opens the copy');

    // Only my words, for the one question.
    pickAgent(view.host, 'Dev agent');
    changeInput(askInput(view.host), 'And you?');
    enter(askInput(view.host));
    await until(() => calls.developer.length === 2 && answers() === 'Dev agent,Reviewer,Dev agent', `The dev agent goes on in its own conversation: ${answers()}`);
    pickAgent(view.host, 'Reviewer');
    await until(() => note() === 'Shares 2 messages', `Only what is new since: ${note()}`);
    shareNote(view.host)?.click();
    await settle();
    element<HTMLButtonElement>('.shared-talk__switch', view.host, 'It has its switch').click();
    await settle();
    changeInput(askInput(view.host), 'Alone: is it safe?');
    enter(askInput(view.host));
    await until(() => calls.asked.length === 2 && answers() === 'Dev agent,Reviewer,Dev agent,Reviewer', 'The reviewer answers');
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
  const { calls, box, card, desk } = view;
  const status = () => view.host.querySelector('.comment-desk__status')?.textContent ?? null;
  const sent = () => calls.sent.length;
  const resolved = () => calls.resolved.length;
  const open = async () => {
    await until(() => buttonIn(view.host, 'Talk it over') !== undefined, 'The thread can be opened');
    buttonIn(view.host, 'Talk it over')?.click();
    await until(() => desk() !== null, 'It opens');
  };
  try {
    await open();
    buttonIn(view.host, 'Resolve')?.click();
    await until(() => status() === 'Resolves in 5 seconds', 'Resolving waits');
    assert(desk() !== null && resolved() === 0, 'The thread stays open');
    buttonIn(element<HTMLElement>('.comment-desk__foot', view.host, 'The thread has its actions'), 'Undo')?.click();
    await until(() => status() === null, 'Undo takes it back');
    timers.tick();
    await settle();
    assert(resolved() === 0, 'Nothing was resolved');
    buttonIn(view.host, 'Resolve')?.click();
    await until(() => status() !== null, 'It waits again');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => buttonIn(view.host, 'Reopen') !== undefined, 'The thread is resolved, and can be reopened');
    assert(resolved() === 1 && JSON.stringify(calls.resolved[0].slice(0, 4)) === JSON.stringify(['owner/repository', 5911, view.threadId, true]),
      `It resolves that thread, once: ${JSON.stringify(calls.resolved)}`);
    assert(desk() !== null && sent() === 0, 'It is still open, and nothing was sent');

    // Someone writes while the reply waits: it is not sent.
    changeInput(box(), 'My own answer');
    await settle();
    calls.refreshed.length = 0;
    buttonIn(view.host, 'Send reply')?.click();
    await until(() => desk() === null && barUndo(view.host) !== null, 'The reply waits, with Undo in the bar');
    view.writes('sam', 'Never mind, I found the test.');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => view.host.querySelector('.upfront-pick .home-fail p')?.textContent?.includes('changed after you read it. Nothing was sent') === true, 'The card comes back and says why');
    assert(sent() === 0 && calls.refreshed.length === 1 && JSON.stringify(calls.refreshed[0].slice(0, 2)) === JSON.stringify(['owner/repository', 5911]),
      `It read everything from the host first, and sent nothing: ${JSON.stringify(calls)}`);
    assert(element<HTMLTextAreaElement>('.home-reply textarea', card(), 'The card has the reply').value === 'My own answer', 'The reply is as it was left');
    await open();
    await until(() => threadPosts(desk()).length === 4, 'It shows what was written');
    assert(box().value === 'My own answer', 'The reply is still there');

    // Commits while it is open are said, and the next send goes out over what is on screen.
    view.onHost.head = 'head-2';
    await window.bridge.refreshAllPullRequestDetailByRef('owner/repository', 5911);
    buttonIn(view.host, 'Reopen')?.click();
    await until(() => status() === 'Reopens in 5 seconds', 'Reopening waits');
    assert(timers.tick() > 0, 'Its time comes');
    await until(() => view.host.querySelector('.comment-desk__note.is-new')?.textContent?.startsWith('New commits were pushed after you opened this.') === true,
      'It says that the code changed');
    assert(box().value === 'My own answer', 'The reply stays');
    buttonIn(view.host, 'Send reply')?.click();
    await until(() => desk() === null, 'The reply waits');
    assert(sent() === 0 && timers.tick() > 0, 'Nothing is sent before its time');
    await until(() => sent() === 1, 'It is sent');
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
    await until(() => buttonIn(plain.host, 'Reply')?.title === 'Read the whole thread and write your reply here', 'The thread can be answered');
    assert(plain.host.querySelector('.home-reply') === null && buttonIn(plain.host, 'Send reply') === undefined
      && [...plain.host.querySelectorAll('.upfront-pick__foot button')].filter(each => each.textContent === 'Reply').length === 1,
      'The small card has no reply to send, and one Reply');
    buttonIn(plain.host, 'Reply')?.click();
    await until(() => plain.desk() !== null, 'It opens here, in place of the card');
    await until(() => document.activeElement === plain.box(), 'The caret is in the reply');
    assert(plain.box().value === '' && buttonIn(plain.host, 'Send reply')?.disabled === true && plain.host.querySelector('.comment-words__count') === null,
      `The reply starts empty: "${plain.box().value}"`);
    changeInput(plain.box(), 'Yes, the next read tries again.');
    await settle();
    assert(buttonIn(plain.host, 'Send reply')?.disabled === false && plain.calls.sent.length === 0, 'With words it can be sent');
  }
  finally { plain.dispose(); }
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
    element<HTMLButtonElement>('.assistant-home [aria-label^="Dictate"]', view.host, 'The composer takes spoken words').click();
    await until(() => view.host.querySelector('.assistant-home [aria-label="Stop dictation"]') !== null, 'It listens');
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    await settle();
    for (const listener of [...heard]) listener({ type: 'done', id: 'spoken-1', text: 'Approve it' });
    await settle();
    assert(askAbout(view.host) === 'About #5602' && askInput(view.host).value === '' && JSON.stringify(cancelled) === '["spoken-1"]' && sent.length === 0,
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
    assert(reply?.querySelector('.card-thread__mark.is-dev') !== null && reply?.textContent?.includes('Dev agent') === true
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
  const person = askPeople(host).find(each => each.textContent === name);
  assert(person !== undefined, `${name} can be asked: ${askPeople(host).map(each => each.textContent).join()} ${host.querySelector('.upfront-pick')?.getAttribute('aria-label')}`);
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
    await until(() => talkRow(view.host)?.textContent?.includes('Conversations2') === true, 'The card has its talk with the dev agent');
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
    assert(askPeople(view.host).map(each => each.textContent).join() === 'Assistant,Reviewer', `Someone else's pull request has one agent: ${askPeople(view.host).map(each => each.textContent).join()}`);
    pickAgent(view.host, 'Reviewer');
    await settle();
    assert(note() === null, `With one agent there is nothing to say about sharing: ${note()}`);
    await step('Next card');
    // The note follows the card's words back in; on a slow machine it draws a moment after them.
    await until(() => askInput(view.host).value === 'Do you agree?' && askWho(view.host) === 'Reviewer' && note() === 'Only my words',
      `They come back with it: ${askInput(view.host).value} ${note()}`);
    enter(askInput(view.host));
    await until(() => sent.length === 1 && view.host.querySelector('.card-thread')?.textContent?.includes('Only for the first writer.') === true, 'The reviewer answers');
    assert(sent[0][1] === '@reviewer Do you agree?' && sent[0].length === 5 && view.host.querySelector('.shared-talk__count') === null, `Only the words went: ${JSON.stringify(sent[0])}`);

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
      const past = [...view.host.querySelectorAll<HTMLElement>('.assistant-home__box *:not(.shared-talk__away)')].filter(node => node.getClientRects().length > 0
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

/** Work, a week and areas with names as long as real ones. */
function realLengthViews(): { work: WorkItem[]; recap: RecapDto; lately: LatelyDto } {
  const repo = 'example-organization/distributed-query-engine';
  const title = 'Push down aggregations over nested columns when every partition has statistics for the projected fields';
  const target = { kind: 'PULL' as const, repo, number: 31377, workspaceId: 'ws1', id: null, connectionId: null, cloudId: null };
  const item = (lane: WorkItem['lane'], at: number): WorkItem => ({ key: `work-${lane}-${at}`, source: 'pr', label: `${repo}#${31377 + at}`, title,
    updatedAt: '2026-10-16T07:00:00Z', target, task: null, prs: [], lane, decision: null, keys: [`work-${at}`], ended: null, repos: [repo], agents: ['Development'],
    next: 'Answer the review comments about partitions without statistics, then push the update',
    running: at === 0 ? { laneId: 'lane', agent: 'Development', text: 'Running the planner tests for nested projections', since: '2026-10-16T07:00:00Z' } : null });
  const area = (folder: string, share: number): LatelyDto['areas'][number] => ({ key: `${repo}:${folder}`, folder, name: null, share, trend: 'rising',
    opened: 3, reviewed: 12, merged: 2, level: 'regular', before: 48, added: 12, next: 120 });
  return {
    work: (['progress', 'review', 'needs', 'ready'] as const).flatMap(lane => [0, 1, 2, 3].map(at => item(lane, at))),
    recap: { day: null, week: null, thisWeek: WEEK_RECAP, stories: {} },
    lately: { summary: 'Reviewed planner rules and statistics for nested columns, and merged two changes to how partitions are read.', cold: false, since: null,
      areas: [area('core/planner/src/main/java/com/example/planner/iterative/rule', 42), area('plugin/object-storage-connector', 31), area('lib/parquet-reader', 12)] },
  };
}

/**
 * The frame keeps its place whatever it holds: several cards, one or none, and every tab. Each card is at least 416px and grows with what it
 * holds. A card's actions end at the frame's bottom, and the buttons beside the tabs step through the cards both ways.
 */
async function keepsTheCardFrameInPlace(): Promise<void> {
  const view = upFrontFixture({ question: false, waiting: [QUEUE_REVIEW, QUEUE_MERGE, QUEUE_CHANGES], ...realLengthViews() });
  const frame = () => element<HTMLElement>('.upfront__body', view.host, 'The window has its frame');
  const box = () => { const { top, left, width, height } = frame().getBoundingClientRect(); return JSON.stringify([top, left, width, height].map(Math.round)); };
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') ?? null;
  const foot = () => Math.round(frame().getBoundingClientRect().bottom - element<HTMLElement>('.upfront-pick__foot', view.host, 'The card has its actions').getBoundingClientRect().bottom);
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
    const firstFoot = foot();
    assert(Math.round(frame().getBoundingClientRect().height) === 416, `The frame is 416px tall: ${first}`);
    assert(frame().scrollWidth <= frame().clientWidth, `Nothing in the frame scrolls sideways: ${frame().scrollWidth}/${frame().clientWidth}`);
    const next = element<HTMLElement>('.upfront-next', view.host, 'The next card shows behind the open one');
    assert(next.getBoundingClientRect().top < frame().getBoundingClientRect().top && next.getBoundingClientRect().bottom > frame().getBoundingClientRect().top,
      'The next card shows above the frame and runs behind it');
    assert(document.elementFromPoint(next.getBoundingClientRect().left + 60, frame().getBoundingClientRect().top + 6)?.closest('.upfront__body') !== null,
      'The open card covers the next one');
    assert(view.host.querySelector('.upfront__beyond') !== null, 'The edge of the third card shows behind that');

    const order = [shown()];
    for (let at = 0; at < 2; at += 1) {
      await step('Next card');
      order.push(shown());
      assert(box() === first && foot() === firstFoot, `The frame and the actions stay where they are on ${shown()}: ${box()} ${foot()}, were ${first} ${firstFoot}`);
    }
    assert(new Set(order).size === 3, `Next goes through every card: ${order.join(', ')}`);
    await step('Previous card');
    assert(shown() === order[1], `Previous goes back one card: ${shown()}, expected ${order[1]}`);
    await step('Previous card');
    await step('Previous card');
    assert(shown() === order[2], `Before the first card comes the last: ${shown()}, expected ${order[2]}`);

    const place = (shape: string) => shape.slice(0, shape.lastIndexOf(','));
    const tall = () => Math.round(frame().getBoundingClientRect().height);
    for (const tab of ['today', 'work', 'updates', 'week', 'decide']) {
      element<HTMLButtonElement>(`.upfront__tab.is-${tab}`, view.host, `The window has the ${tab} tab`).click();
      await settle();
      // Decide's cards here fit its usual size; the other cards grow with what they hold.
      assert(tab === 'decide' ? box() === first : place(box()) === place(first) && tall() >= 416, `The frame keeps its place on ${tab}: ${box()}, was ${first}`);
      assert(frame().scrollWidth <= frame().clientWidth, `Nothing scrolls sideways on ${tab}: ${frame().scrollWidth}/${frame().clientWidth}`);
      if (tab !== 'decide') {
        // Each is one card in the frame: its long parts scroll inside it, and its buttons stay at its foot.
        const card = element<HTMLElement>(`.home-${tab}`, view.host, `${tab} shows its card`).getBoundingClientRect();
        const foot = view.host.querySelector(`.home-${tab} > footer`)?.getBoundingClientRect();
        const bottom = frame().getBoundingClientRect().bottom;
        assert(frame().scrollHeight <= frame().clientHeight + 1 && card.bottom <= bottom && (foot === undefined || foot.bottom <= bottom),
          `${tab} fits the frame with its buttons: ${Math.round(card.bottom)} ${Math.round(foot?.bottom ?? 0)} ${Math.round(bottom)}`);
        assert(tab !== 'work' || frame().textContent?.includes('1 needs you, and 1 is ready to merge.') === true, `My work says what its steps wait on: ${frame().textContent?.slice(0, 120)}`);
        assert(pastFrame() === '', `Nothing on ${tab} runs past the frame: ${pastFrame()}`);
      }
    }
    // Beside the open panel the window is narrow: the tabs wrap, and still nothing runs past the frame.
    const width = view.host.style.maxWidth;
    view.host.style.maxWidth = '440px';
    for (const tab of ['today', 'work', 'updates', 'week', 'decide']) {
      element<HTMLButtonElement>(`.upfront__tab.is-${tab}`, view.host, `The narrow window has the ${tab} tab`).click();
      await settle();
      const window = element<HTMLElement>('.upfront', view.host, 'The narrow window shows');
      assert(window.scrollWidth <= window.clientWidth && frame().scrollWidth <= frame().clientWidth && tall() >= 416 && (tab !== 'decide' || tall() === 416),
        `Nothing scrolls sideways on ${tab} in a narrow window: ${window.scrollWidth}/${window.clientWidth} ${frame().scrollWidth}/${frame().clientWidth} ${pastFrame()}`);
    }
    const actions = element<HTMLElement>('.upfront-pick__foot', view.host, 'The narrow card has its actions').getBoundingClientRect();
    const main = element<HTMLElement>('.upfront-pick__main', view.host, 'The narrow card has its text').getBoundingClientRect();
    assert(actions.bottom <= frame().getBoundingClientRect().bottom && main.height >= 120,
      `The wrapped actions stay in the frame and leave room to read: ${Math.round(actions.bottom)}/${Math.round(frame().getBoundingClientRect().bottom)} ${Math.round(main.height)}`);
    view.host.style.maxWidth = width;
    await settle();
    assert(box() === first, `Wide again, the frame is back where it was: ${box()}, was ${first}`);

    view.queue([QUEUE_REVIEW]);
    await settle();
    assert(box() === first && foot() === firstFoot && view.host.querySelector('.upfront-next') === null && view.host.querySelector('[aria-label="Next card"]') === null,
      `With one card nothing shows behind it and nothing moves: ${box()} ${foot()}`);
    view.queue([]);
    await settle();
    assert(box() === first, `With nothing to decide the frame stays: ${box()}, was ${first}`);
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
  const body = Array.from({ length: 40 }, (_, at) => `Step ${at + 1}: the scan reads one split, keeps the tags it found, and moves on to the next split.`).join('\n\n');
  const read: string[] = [];
  const opened = { files: 0 };
  const never = (name: string) => async () => { read.push(name); throw new Error(`${name} must not fill a card`); };
  window.localStorage.removeItem('shifting.home-folds');
  resetFolds();
  window.bridge = { ...base, ...reads, findStoredPullRequestDescription: async () => ({ body, changedFiles: 14, commits: 2 }),
    fetchPrDiffFiles: async () => { opened.files += 1; return [{ filename: 'core/src/main/java/org/example/cache/TagCache.java', status: 'modified', additions: 40, deletions: 2, patch: null }]; },
    fetchPullRequestDetailByRef: never('fetchPullRequestDetailByRef'), refreshPullRequestDetailByRef: never('refreshPullRequestDetailByRef') } as unknown as Bridge;
  const view = upFrontFixture({ question: false, waiting: [QUEUE_REVIEW, QUEUE_MENTION] });
  const frame = () => element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
  const row = (label: string) => [...view.host.querySelectorAll<HTMLButtonElement>('.upfront-pick .home-fold__row')].find(each => each.textContent?.startsWith(label));
  try {
    await settle();
    await until(() => row('Description') !== undefined && row('Files') !== undefined, 'The card folds its description and its files');
    const folded = Math.round(frame().height);
    assert(folded >= 416 && row('Description')?.getAttribute('aria-expanded') === 'false', `Folded, the card is as tall as what it says first: ${folded}`);
    row('Description')?.click();
    await until(() => view.host.querySelector('.home-fold__description .markdown-body') !== null, 'The opened fold draws the description');
    await settle();
    const text = element<HTMLElement>('.home-fold__description .markdown-body', view.host, 'The description has its text');
    const sheet = element<HTMLElement>('.home-fold__description > .pr-card', view.host, 'The description is drawn as its own page').getBoundingClientRect();
    const edge = (row('Description')?.getBoundingClientRect().left ?? 0) + 8;
    assert(Math.abs(sheet.left - edge) <= 1 && Math.abs(sheet.right - (frame().right - (edge - frame().left))) <= 1,
      `The description takes the card's whole width, not the fold's indent: ${Math.round(sheet.left)}-${Math.round(sheet.right)} in ${Math.round(frame().left)}-${Math.round(frame().right)}`);
    const main = element<HTMLElement>('.upfront-pick__main', view.host, 'The card has its middle');
    const actions = () => element<HTMLElement>('.upfront-pick__foot', view.host, 'The card has its actions').getBoundingClientRect();
    const composer = () => element<HTMLElement>('.assistant-home__box', view.host, 'Home has its composer').getBoundingClientRect();
    assert(frame().height > innerHeight && text.scrollHeight <= text.clientHeight + 1 && main.scrollHeight <= main.clientHeight + 1,
      `Open, the card grows to the whole description, with no scroll of its own: ${Math.round(frame().height)} of ${innerHeight}, `
        + `${text.scrollHeight}/${text.clientHeight} ${main.scrollHeight}/${main.clientHeight}`);
    // Home's column is as tall as the window and scrolls as one; the composer stays at its bottom and the buttons just above it.
    const page = view.host;
    page.style.height = `${innerHeight}px`;
    page.style.boxSizing = 'border-box';
    await settle();
    assert(composer().bottom <= innerHeight + 1 && actions().bottom <= composer().top + 1 && actions().top >= frame().top,
      `The buttons stay in sight above the composer: ${Math.round(actions().bottom)} ${Math.round(composer().top)} of ${innerHeight}`);
    page.scrollTop = page.scrollHeight;
    await settle();
    // In place, the buttons keep the frame's 24px padding and 1px border under them.
    assert(Math.abs(frame().bottom - actions().bottom - 25) <= 2 && composer().top >= frame().bottom,
      `At the card's end its buttons are back in place, and the composer follows the card: ${Math.round(actions().bottom)}/${Math.round(frame().bottom)} ${Math.round(composer().top)}`);
    page.scrollTop = 0;
    page.style.height = '';
    // Stepping to the next card and back: the description is still open there.
    element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window steps on').click();
    await until(() => view.host.querySelector('.home-fold__description') === null, 'The next card shows');
    element<HTMLButtonElement>('[aria-label="Previous card"]', view.host, 'The window steps back').click();
    await until(() => view.host.querySelector('.home-fold__description .markdown-body') !== null, 'The description is still open when the card comes back');
    element<HTMLButtonElement>('.home-fold__end', view.host, 'The description folds from its end').click();
    await settle();
    assert(Math.round(frame().height) === folded, `Folded again, the card is its folded size: ${frame().height}, was ${folded}`);
    assert(opened.files === 0, `The files are read only once their fold opens: ${opened.files}`);
    row('Files')?.click();
    await until(() => view.host.querySelector('.home-files code')?.textContent === 'core/src/main/java/org/example/cache/TagCache.java', 'The Files fold lists the stored files');
    const after = Number(opened.files);
    assert(after === 1 && read.length === 0, `Opening the files read them once, and nothing read the pull request's detail: ${after} ${read.join(', ')}`);
    row('Files')?.click();
  }
  finally { view.dispose(); window.bridge = base; window.localStorage.removeItem('shifting.home-folds'); resetFolds(); }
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
    const answers = () => [...shown().querySelectorAll<HTMLButtonElement>('.home-answer')];
    assert(buttonIn(shown(), 'Send choice') === undefined && buttonIn(shown(), 'Send answer 1')?.classList.contains('is-primary') === true
      && buttonIn(shown(), 'Dismiss') !== undefined, `The first answer starts picked, and the main button sends it: ${shown().textContent}`);
    assert(shown().querySelector('.upfront-ask, textarea') === null && askAbout(view.host) === 'About #58', `Home's one composer asks about it: ${askAbout(view.host)}`);
    answers()[1].click();
    await settle();
    assert(view.words.length === 0 && barUndo(view.host) === null && answers()[1].getAttribute('aria-checked') === 'true' && buttonIn(shown(), 'Send answer 2') !== undefined,
      `A click only picks: ${shown().textContent}`);
    buttonIn(shown(), 'Send answer 2')?.click();
    await settle();
    assert(acting(shown()) === 'Sending: Remove itUndo 5s' && buttonsOff(shown()) && answers().every(answer => answer.matches(':disabled')) && barNote(view.host) === 'Sending: Remove it'
      && barUndo(view.host)?.textContent === 'Undo' && view.host.querySelector('.upfront__note-left')?.textContent === '5s' && view.words.length === 0,
      `The card stays with its answers and buttons off, nothing is sent, and Undo waits in it and beside the tabs: ${view.host.textContent}`);
    barUndo(view.host)?.click();
    await settle();
    assert(card() !== null && acting(shown()) === null && answers()[1].getAttribute('aria-checked') === 'true' && !answers()[1].disabled
      && buttonIn(shown(), 'Send answer 2')?.disabled === false && barNote(view.host) === null && view.words.length === 0,
      'Undo leaves the card with its pick, its buttons on again, and sends nothing');

    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    await settle();
    const pick = element<HTMLElement>('.home-today', view.host, 'Today shows its head pick');
    const title = pick.querySelector('.home-today__title')?.textContent ?? '';
    buttonIn(pick, 'Tomorrow')?.click();
    await settle();
    assert(pick.querySelector('.hold-status__label')?.textContent === `Setting aside · ${title}` && pick.querySelector('.home-today__foot') === null
      && view.marks.length === 0, `The pick holds in place, saying what it sets aside: ${pick.textContent}`);
    buttonIn(element<HTMLElement>('.hold-status', pick, 'The pick says it is held'), 'Undo 5s')?.click();
    await settle();
    assert(pick.querySelector('.hold-status') === null && pick.querySelector('.home-today__foot') !== null && view.marks.length === 0,
      'Undo brings the pick’s footer back and marks nothing');
    element<HTMLButtonElement>('.home-today__foot [aria-label="More"]', pick, 'Done and Less like this wait behind the pick’s “…”').click();
    await settle();
    const more = [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')];
    assert(JSON.stringify(more.map(each => each.querySelector('.atn-menu__text')?.textContent)) === '["Done","Less like this"]', `The “…” offers Done and Less like this: ${more.length}`);
    more[0].click();
    await settle();
    assert(pick.querySelector('.hold-status__label')?.textContent === `Marking done · ${title}` && view.marks.length === 0,
      `Done holds in place like every action, so a review read and not posted can leave Today: ${pick.textContent}`);
    buttonIn(element<HTMLElement>('.hold-status', pick, 'The pick says it is held'), 'Undo 5s')?.click();
    await settle();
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
  // A pick whose review runs waits behind the next one as a line saying so, so Today's card is something to do.
  const aside = upFrontFixture({ question: false, items: [AGENDA.items[1], AGENDA.items[0]], running: [RUNNING] });
  try {
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-today', aside.host, 'The window has a Today tab').click();
    await settle();
    const line = element<HTMLElement>('.home-today__row', aside.host, 'The reviewed pick waits as a row');
    assert(element<HTMLElement>('.home-today__pick', aside.host, 'Today shows a card').getAttribute('aria-label') === AGENDA.items[0].title
      && line.textContent?.startsWith('2') === true && line.textContent.includes(AGENDA.items[1].title) && line.textContent.endsWith('Reviewing'),
      `The next pick leads while the review runs: ${aside.host.textContent}`);
    // The band under the buttons, which hides what passes under them while they stick, never covers the first row at rest.
    const foot = element<HTMLElement>('.home-today > footer', aside.host, 'The pick has its buttons');
    const row = line.getBoundingClientRect();
    const atRow = document.elementFromPoint(row.left + 40, row.top + 4);
    assert(line.contains(atRow) && getComputedStyle(foot, '::after').content === 'none', `The first row shows whole under the buttons: ${atRow?.className}`);
    // A short window, with the composer out of the way: the buttons stick to its bottom.
    const composer = element<HTMLElement>('.assistant-home', aside.host, 'Home has its composer');
    composer.style.display = 'none';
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
  window.bridge = { ...window.bridge, startAgentReview: async () => { reviews.push('started'); return runningReviewFixture(); },
    commentPr: async (_repo: string, _number: number, text: string) => send(text),
    replyToReviewComment: async (_repo: string, _number: number, _comment: number, text: string) => send(text) } as unknown as Bridge;
  askBridge();
  const shown = () => view.host.querySelector('.upfront-pick')?.getAttribute('aria-label') ?? null;
  const card = (title: string) => element<HTMLElement>(`.upfront-pick[aria-label="${title}"]`, view.host, `Decide shows ${title}`);
  const reply = () => element<HTMLTextAreaElement>('.home-reply textarea', view.host, 'The card holds the drafted reply');
  const REVIEW = 'Add metadata cache';
  const MENTION = 'Cache tag lookups per connection';
  const WORDS = 'Per connection, please: tags differ between tenants.';
  try {
    await settle();
    await settle();
    const review = card(REVIEW);
    const pull = { kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' };
    const atRest = opensFromSheet(review);
    assert(atRest === JSON.stringify([pull, pull]), `The number and the title each open the pull request: ${atRest}`);
    changeInput(askInput(view.host), 'Is it safe?');
    enter(askInput(view.host));
    await until(() => review.querySelector('.card-thread__answer') !== null, 'The question is answered in the card');
    const asking = opensFromSheet(review);
    assert(buttonIn(review, 'Open') !== undefined && asking === atRest, `They still do while its conversation shows, and so do its actions: ${review.textContent} ${asking}`);
    press(askInput(view.host), 'Escape');
    await settle();

    const nextCard = () => element<HTMLButtonElement>('[aria-label="Next card"]', view.host, 'The window has a next card').click();
    buttonIn(card(REVIEW), 'Review')?.click();
    await settle();
    assert(shown() === REVIEW && acting(card(REVIEW)) === 'Starting reviewUndo 5s' && buttonsOff(card(REVIEW)) && barNote(view.host) === 'Starting review',
      `The review stays, its buttons off, saying it starts: ${shown()} ${acting(card(REVIEW))} ${barNote(view.host)}`);
    nextCard();
    await settle();
    assert(shown() === MENTION, `Next card shows sam's question meanwhile: ${shown()}`);
    changeInput(reply(), WORDS);
    await settle();
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    assert(acting(card(MENTION)) === 'Sending replyUndo 5s' && reply().disabled && barNote(view.host) === 'Sending reply' && reviews.length === 0 && sent.length === 0,
      `Both wait, the bar names the newest, and nothing has run: ${acting(card(MENTION))} ${barNote(view.host)} ${reviews.length} ${sent.length}`);
    barUndo(view.host)?.click();
    await settle();
    assert(shown() === MENTION && acting(card(MENTION)) === null && reply().value === WORDS && !reply().disabled && barNote(view.host) === 'Starting review',
      `Undo takes back the newest first, and the reply comes back as edited: ${shown()} ${reply().value} ${barNote(view.host)}`);
    barUndo(view.host)?.click();
    await settle();
    assert(shown() === REVIEW && acting(card(REVIEW)) === null && barNote(view.host) === null, `Undo then takes back the one before: ${shown()} ${barNote(view.host)}`);
    timers.tick();
    await settle();
    assert(reviews.length === 0 && sent.length === 0, 'Nothing taken back ever runs');

    buttonIn(card(REVIEW), 'Review')?.click();
    await settle();
    nextCard();
    await settle();
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    skipped = HOLD_MS;
    assert(timers.tick() > 0, 'Both run once their five seconds are over');
    // It never left the screen, so it is first already; its failure shows once both have run.
    await until(() => shown() === MENTION && view.host.querySelector('.upfront-pick .home-fail') !== null, 'The card whose action failed stays first and says why');
    assert(reviews.join() === 'started' && sent.length === 0 && card(MENTION).querySelector('.home-fail p')?.textContent === 'Couldn’t finish “Sending reply”: no connection'
      && reply().value === WORDS && barNote(view.host) === 'Review started',
      `It says why and keeps the words, and the bar says what did run: ${card(MENTION).textContent} ${reply().value} ${barNote(view.host)}`);

    refuse = false;
    buttonIn(card(MENTION), 'Send reply')?.click();
    await settle();
    assert(acting(card(MENTION)) === 'Sending replyUndo 5s' && barNote(view.host) === 'Sending reply', 'It can be sent again');
    skipped = 2 * HOLD_MS;
    assert(timers.tick() > 0, 'The second try runs after its own five seconds');
    await until(() => sent.length === 1 && barNote(view.host) === 'Reply sent', 'The second try sends the edited words');
    assert(sent[0] === WORDS && shown() === null, `It sends what the user wrote: ${sent.join(' | ')}`);

    const question = element<HTMLElement>(`.upfront .assistant-card[data-card="${view.asked.id}"]`, view.host, 'Decide shows the question last');
    element<HTMLButtonElement>('.home-answer', question, 'The question has its answers').click();
    await settle();
    buttonIn(question, 'Send answer 1')?.click();
    await settle();
    assert(acting(question) === 'Sending: Keep it for one more releaseUndo 5s' && view.host.querySelector('.upfront__tab.is-decide .upfront__tab-count') === null,
      `With the last one waiting, it stays on screen and Decide counts none: ${view.host.querySelector('.upfront__tab[aria-selected="true"]')?.textContent} · ${acting(question)}`);
    skipped = 3 * HOLD_MS;
    assert(timers.tick() > 0, 'The answer waits out its hold, then goes');
    await until(() => barNote(view.host) === 'Sent: Keep it for one more release', 'The bar says the answer was sent');
    assert(view.host.querySelector('.upfront__body .upfront-note')?.textContent === 'All decided. Today is next.',
      `Once it went, Decide says it is done: ${view.host.querySelector('.upfront__body')?.textContent}`);
    skipped = 3 * HOLD_MS + LINGER_MS + 1;
    view.redraw();
    await until(() => barNote(view.host) === null, 'The bar lets go of what it said after a while');
    await until(() => view.host.querySelector('.upfront__tab.is-today[aria-selected="true"]') !== null, 'Today takes over once nothing waits');
  }
  finally { view.dispose(); timers.restore(); Date.now = clock; }
}

/** My work counts the user's work by stage and runs at most four next steps, each after its hold, with Undo in its place until then. */
async function runsMyWorkSteps(): Promise<void> {
  const clock = Date.now;
  let now = clock();
  Date.now = () => now;
  const timers = controlTimers(HOLD_MS);
  const base = window.bridge;
  askBridge();
  const fixed: string[] = [];
  // Decide shows the same pull requests first, from what the app stored.
  window.bridge = { ...window.bridge, ...storedQueue().reads, listWorkspaces: async () => [], getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }) } as unknown as Bridge;
  const view = upFrontFixture({ question: false, waiting: [QUEUE_MERGE, QUEUE_CHANGES], work: realLengthViews().work });
  window.bridge = { ...window.bridge, fixAgendaItem: async (ref: string) => { fixed.push(ref); return AGENDA; } } as unknown as Bridge;
  try {
    await settle();
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-work', view.host, 'The window has My work').click();
    await settle();
    const card = () => element<HTMLElement>('.home-work', view.host, 'My work shows');
    assert(card().querySelector('.home-work__line')?.textContent === '1 needs you, and 1 is ready to merge.'
      && JSON.stringify([...card().querySelectorAll('.home-work__count')].map(each => each.textContent)) === '["4","4","4","4"]',
      `It says what its steps wait on, and counts each stage: ${card().textContent?.slice(0, 160)}`);
    const rows = () => [...card().querySelectorAll<HTMLElement>('.home-work__step')].map(row => [row.querySelector('.home-work__title')?.textContent,
      row.querySelector('.home-work__why')?.textContent, row.querySelector(':scope > button:last-child')?.textContent]);
    assert(JSON.stringify(rows()) === JSON.stringify([['Route reads by client tags', 'sam requested changes', 'Fix it'], ['Retry the commit on conflict', 'Approved, and checks pass', 'Merge']]),
      `The user's own pull requests' next steps lead their stages, with what each needs: ${JSON.stringify(rows())}`);
    const lanes = [...card().querySelectorAll('.home-work__lane')].map(lane => [lane.getAttribute('aria-label'), lane.querySelectorAll('.home-work__item').length]);
    assert(JSON.stringify(lanes) === '[["In progress",4],["In review",4],["Needs you",4],["Ready to merge",4]]' && [...card().querySelectorAll('.home-work__more')].map(each => each.textContent).join() === '1 more,1 more',
      `Each stage lists its work, at most four, and says how many more the panel has: ${JSON.stringify(lanes)}`);
    const fix = () => [...card().querySelectorAll<HTMLButtonElement>('.home-work__step > button:last-child')][0];
    fix().click();
    await settle();
    assert(fix().textContent === 'Undo' && rows()[0][1] === 'Starting the fix' && barNote(view.host) === 'Starting the fix', `It waits, with Undo in its place: ${JSON.stringify(rows())}`);
    fix().click();
    await settle();
    assert(fix().textContent === 'Fix it' && fixed.length === 0 && view.host.querySelector('.upfront__tab.is-work')?.getAttribute('aria-selected') === 'true',
      'Undo takes it back before anything happens, and My work stays');
    fix().click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The hold runs after its Undo window');
    await until(() => fixed.length === 1 && fix().textContent === 'Fix started', `Then the fix starts, and says so: ${fix().textContent}`);
    assert(fixed[0] === QUEUE_CHANGES.item.ref && fix().disabled, `It ran once: ${JSON.stringify(fixed)}`);
  }
  finally {
    view.dispose();
    window.bridge = base;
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
 * Updates takes Needs attention's place: what asks something of the user first, with what it asks, the newest in full with its words and
 * file, a line for each other one, Older updates for more, Approved by me folded under them, and each one's menu. Mark as read clears one,
 * Mark all read all of them, once its hold ends; Undo keeps them.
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
    assert(JSON.stringify(tabs) === '["Decide","Today","My work","Updates","Week"]', `Updates sits between My work and Week: ${JSON.stringify(tabs)}`);
    element<HTMLButtonElement>('.upfront__tab.is-updates', view.host, 'The window has an Updates tab').click();
    await settle();
    const card = element<HTMLElement>('.home-updates', view.host, 'Updates shows');
    assert(card.querySelector('.home-updates__since')?.textContent === 'Since your last visit', 'It says what it lists');
    const lead = element<HTMLElement>('.home-updates__lead', card, 'The first update shows in full');
    assert(lead.querySelector('.home-updates__ask')?.textContent === 'Review requested'
      && lead.querySelector('.home-updates__title')?.textContent === 'maya left a review comment on “Add safety checks before old files are removed”'
      && lead.querySelector('.home-updates__quote')?.textContent?.startsWith('“The check now runs') === true
      && lead.querySelector('.home-updates__file')?.textContent === 'CleanupJob.java:52',
      `What asks something of the user comes first, with what it asks, who did what, their words and the file: ${lead.textContent}`);
    const texts = () => [...view.host.querySelectorAll('.home-updates__text')].map(each => each.textContent);
    assert(texts().length === 4 && texts()[0] === 'sam approved “Read the end of the table log in parallel”',
      `Four more follow, a line each, “this” as the title: ${JSON.stringify(texts())}`);
    // A row opens in place, to what was said and Open, under its item's key; it folds again the same way.
    const row = element<HTMLElement>('.home-updates__row', card, 'An update has its row');
    element<HTMLButtonElement>('.home-updates__text', row, 'The row opens').click();
    await settle();
    assert(row.querySelector('.home-updates__opened') !== null && buttonIn(row, 'Open') !== undefined
      && row.querySelector('.home-updates__where .item-key')?.textContent?.endsWith('#') === false && card.querySelector('.home-head [class*="upfront-button"]')?.textContent === 'Mark all read',
      `It opens in place, and Mark all read sits in the card's head: ${row.textContent}`);
    element<HTMLButtonElement>('.home-updates__text', row, 'The row folds').click();
    await settle();
    assert(row.querySelector('.home-updates__opened') === null, 'It folds again');
    buttonIn(card, 'Older updates')?.click();
    await settle();
    assert(texts().length === 6 && buttonIn(card, 'Older updates') === undefined, `Older updates shows the rest: ${texts().length}`);
    const width = card.scrollWidth <= card.clientWidth;
    assert(width, 'Nothing in it runs sideways');
    // Opened, Approved by me shows every row: the card grows with them, with no scroll of its own.
    const before = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect().height;
    element<HTMLButtonElement>('.home-updates__approved', card, 'Approved by me folds under the updates').click();
    await settle();
    const list = element<HTMLElement>('[aria-label="Approved by me, waiting to merge"]', card, 'Approved by me opens');
    const middle = element<HTMLElement>('.home-updates__body', card, 'Updates has its middle');
    const frame = element<HTMLElement>('.upfront__body', view.host, 'The window has its frame').getBoundingClientRect();
    assert(list.querySelectorAll('.item-row').length === 4 && list.clientHeight >= list.scrollHeight - 1 && list.clientHeight > 100
      && middle.scrollHeight <= middle.clientHeight + 1 && frame.height > before,
      `Approved by me shows its rows, and the card grows with them: ${list.clientHeight}/${list.scrollHeight} ${middle.scrollHeight}/${middle.clientHeight} ${Math.round(before)}→${Math.round(frame.height)}`);
    element<HTMLButtonElement>('.home-updates__approved', card, 'Approved by me folds under the updates').click();
    await settle();
    element<HTMLButtonElement>('.home-updates__row [aria-label="More for this update"]', card, 'Each update has its menu').click();
    await settle();
    const offered = [...document.querySelectorAll('.atn-menu .atn-menu__text')].map(each => each.textContent);
    assert(JSON.stringify(offered) === '["Pin to the sidebar","Snooze for an hour","Snooze until tomorrow","Snooze until next Monday"]',
      `It pins and snoozes, as Needs attention's rows did; a pull request offers no Start: ${JSON.stringify(offered)}`);
    [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')][1].click();
    await settle();
    assert(texts().length === 5 && !texts().includes('sam approved “Read the end of the table log in parallel”'), `A snoozed update leaves: ${JSON.stringify(texts())}`);
    // Mark as read takes one update; a second marked before the first runs keeps both away, and both stay read.
    const read = texts().slice(0, 2);
    element<HTMLButtonElement>('.home-updates__row [aria-label="Mark as read"]', card, 'Each update can be marked read').click();
    await settle();
    element<HTMLButtonElement>('.home-updates__row [aria-label="Mark as read"]', card, 'The next one too').click();
    await settle();
    assert(texts().length === 3 && read.every(text => !texts().includes(text)) && barNote(view.host) === 'Marking it as read',
      `Each leaves at once, the first still gone while the second waits: ${JSON.stringify(texts())} ${barNote(view.host)}`);
    now += HOLD_MS;
    assert(timers.tick() === 2, 'Both holds run');
    await settle();
    assert(texts().length === 3 && read.every(text => !texts().includes(text)), `Both stay read: ${JSON.stringify(texts())}`);
    buttonIn(card, 'Mark all read')?.click();
    await settle();
    assert(view.host.querySelector('.home-updates__lead') === null && barNote(view.host) === 'Marking 4 as read' && barUndo(view.host) !== null,
      `Mark all read takes them away at once and waits with Undo: ${barNote(view.host)}`);
    barUndo(view.host)?.click();
    await settle();
    assert(view.host.querySelector('.upfront__tab.is-updates')?.getAttribute('aria-selected') === 'true' && view.host.querySelector('.home-updates__lead') !== null
      && texts().length === 3, `Undo brings them back, unmarked, and Updates stays: ${texts().length}`);
    buttonIn(element<HTMLElement>('.home-updates', view.host), 'Mark all read')?.click();
    await settle();
    now += HOLD_MS;
    assert(timers.tick() > 0, 'The hold runs after its Undo window');
    await settle();
    assert(view.host.querySelector('.home-updates__lead') === null && view.host.querySelector('.home-updates')?.textContent?.includes('No updates right now.') === true,
      'Once it runs, they stay read');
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
    deletions: 88, mergeable: true, reviewDecision: 'APPROVED', ciStatus: 'PASSING', updatedAt: '2026-10-16T07:00:00Z', labels: [], ...extra }) as unknown as PullRequestDto;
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
 * no fold for the comments themselves, and so does a pull request at the head of Today.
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
  window.bridge = { ...base, ...reads, findStoredComments: async () => comments,
    fetchPullRequestDetailByRef: never('fetchPullRequestDetailByRef'), refreshPullRequestDetailByRef: never('refreshPullRequestDetailByRef') } as unknown as Bridge;
  const facts = (card: HTMLElement) => [...card.querySelectorAll('.home-facts > [role="listitem"]')].map(each => each.getAttribute('title') ?? each.textContent).join(' | ');
  const counted = '14 files changed | 612 lines added, 88 removed | 2 commits | Checks pass | 1 comment';
  const commentsFold = (card: HTMLElement) => [...card.querySelectorAll('.home-fold__row')].some(row => row.textContent?.startsWith('Comments'));
  let view = upFrontFixture(fixture);
  const seen = new Map<string, string>();
  try {
    await settle();
    await settle();
    for (let at = 0; at < 5; at += 1) {
      await settle();
      const card = element<HTMLElement>('.upfront-pick', view.host, 'Decide shows a card');
      const kind = card.querySelector('.home-head__kind')?.textContent ?? '';
      if (kind === 'Review request') {
        await until(() => card.textContent?.includes('Files14') === true && facts(card).includes('1 comment'), `The stored facts arrive: ${facts(card)}`);
        assert(facts(card) === counted && !commentsFold(card), `It counts the commits and comments and says how the checks went, with no Comments fold: ${facts(card)}`);
      }
      if (kind === 'Ready to merge') await until(() => card.textContent?.includes('No conflicts') === true, 'The stored merge facts arrive');
      seen.set(kind, [...card.querySelectorAll('.upfront-pick__main, .home-reply')].map(part => part.textContent).join(' '));
      const dismiss = buttonIn(card, 'Dismiss');
      const { reason } = [QUEUE_REVIEW, QUEUE_MENTION, QUEUE_CHANGES].find(each => each.item.title === card.getAttribute('aria-label'))?.item ?? { reason: null };
      assert((dismiss !== undefined) === (reason === 'asked'), `Only a card that can come back offers Dismiss: ${kind} ${reason} ${dismiss?.title}`);
      assert(card.querySelector('[aria-label="More"]') !== null, `${kind} keeps Not interested behind its menu`);
      element<HTMLButtonElement>('.upfront__bar [aria-label="Next card"]', view.host, 'The window steps on').click();
    }
    const has = (kind: string, ...parts: string[]) => {
      const text = seen.get(kind);
      assert(text !== undefined && parts.every(part => text.includes(part)), `${kind} shows ${parts.join(', ')}: ${text ?? [...seen.keys()].join(', ')}`);
    };
    has('Review request', '+612', '−88', 'Description', 'Files14', 'riley asked for your review');
    has('Reply', 'sam on TagCache.java:88', 'Should the cache be shared?', 'AI draft');
    has('Changes requested', 'riley', 'Please add a test for an empty tag list.');
    has('Check failed', '3f9c2e1', 'Count from the last read', 'catalog-tests', 'catalog-tests-slow');
    has('Ready to merge', 'Approved', 'No conflicts');
    assert(read.length === 0, `Going through the cards reads no pull request's detail: ${read.join(', ')}`);
    view.dispose();
    view = upFrontFixture({ question: false, items: [AGENDA.items[1]] });
    await settle();
    element<HTMLButtonElement>('.upfront__tab.is-today', view.host, 'The window has a Today tab').click();
    const head = () => element<HTMLElement>('.home-today', view.host, 'Today shows its head pick');
    await until(() => head().textContent?.includes('Files14') === true && facts(head()).includes('1 comment'), `Today's facts arrive: ${facts(head())}`);
    assert(facts(head()) === counted && !commentsFold(head()), `Today's pick counts them the same, with no Comments fold: ${facts(head())}`);
  }
  finally { view.dispose(); window.bridge = base; }
}

async function suggestsWhatToSendNext(): Promise<void> {
  const visibility = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: () => 'visible' });
  const read = (noticeId: string, task: string, assessment: string, options: string[]): AssistantReportDto => ({ delivery: 'INTERRUPT',
    deliveryReason: 'The user should see this now.', state: 'ANSWER_REQUIRED', noticeId, sourceTurnId: null, assessment, outcome: null, evidence: [], ruleActions: [],
    target: target('TASK', { id: task }), options });
  // A stop the Assistant found the user must see asks them, with its suggestions as the answers.
  const why = 'The description still shows the first benchmark numbers.';
  const stopped: AppNotice = { ...notice('question:turn-s', 'QUESTION', 'task-s', 'Update the benchmark'), message: why,
    report: read('question:turn-s', 'task-s', why, ['Update the description', 'Leave it']) };
  // A long stop leads with its whole first sentence, over two or three lines, and folds the rest into Context.
  const lead = 'The migration plan needs your call on whether the old cache keys stay readable for one more release, since two services still read '
    + 'them and their owners asked for a week of notice.';
  const long: AppNotice = { ...notice('question:turn-l', 'QUESTION', 'task-l', 'Plan the cache migration'),
    message: `${lead} Both services pass their tests with either choice.`, report: read('question:turn-l', 'task-l', lead, ['Keep them one more release']) };
  // Delivered work leads with the Assistant's sentence, and suggests what to send next.
  const delivered: AppNotice = { ...notice('finished:turn-d', 'TURN_FINISHED', 'task-d', 'Add the parser'), delivery: 'ANNOUNCE', deliveryReason: 'Its work was delivered.',
    message: 'It opened a draft pull request for the parser. Checks are running.',
    report: { ...read('finished:turn-d', 'task-d', 'It opened a draft pull request for the parser. Checks are running.', ['Add a test for empty input']),
      delivery: 'ANNOUNCE', state: 'RESULT_READY' } };
  const words: unknown[][] = [];
  const view = mount(VIEW, 0, [stopped, delivered, long], [], undefined, undefined, {
    readNoticeDigests: digests({ [delivered.id]: digestOf(delivered.id, { report: 'Created the draft pull request from the parser branch.' }) }),
    sendWordsToTask: async (...args: unknown[]) => { words.push(args); return { queued: false }; },
  });
  try {
    await settle();
    pill(view.host, 'decision')?.click();
    await settle();
    const card = element<HTMLElement>(`.assistant-card[data-card="${stopped.id}"]`, view.host, 'The stop waits on the user');
    assert(card.querySelector('.assistant-card__verdict')?.textContent === why, `It says why it stopped: ${card.textContent}`);
    const longVerdict = element<HTMLElement>(`.assistant-card[data-card="${long.id}"]`, view.host, 'The long stop waits on the user')
      .querySelector('.assistant-card__verdict')?.textContent;
    assert(longVerdict === lead, `A long stop leads with its whole first sentence, not a cut one: ${longVerdict}`);
    const answers = [...card.querySelectorAll('.assistant-choice')];
    assert(answers.map(row => row.querySelector('.assistant-choice__label')?.textContent).join('|') === 'Update the description|Leave it' && answers[0].classList.contains('is-picked'),
      'The Assistant’s suggestions are the answers, its recommendation picked first');
    buttonIn(card, 'Send choice')?.click();
    await settle();
    pill(view.host, 'finished')?.click();
    await settle();
    const [result] = cards(view.host);
    assert(result?.querySelector('.assistant-card__verdict')?.textContent === 'It opened a draft pull request for the parser.',
      `Delivered work leads with the Assistant’s sentence, not the agent’s: ${result?.textContent}`);
    buttonIn(result, 'Add a test for empty input')?.click();
    await settle();
    assert(JSON.stringify(words.map(call => call.slice(0, 2))) === JSON.stringify([['task-s', 'Update the description'], ['task-d', 'Add a test for empty input']]),
      `Each suggestion is one click to its task: ${JSON.stringify(words)}`);
  }
  finally {
    view.dispose();
    if (visibility !== undefined) Object.defineProperty(Document.prototype, 'visibilityState', visibility);
  }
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
    assert(view.host.querySelector('button[aria-label="Send to the Assistant"]') !== null, 'Background assessment does not queue the foreground composer');
    assert(view.host.querySelector('button[aria-label="Rules"]') !== null, 'The composer exposes active rules');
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
  const fixture = createFixtureRoot();
  const requests: AssistantRequest[] = [];
  const listen = (event: Event) => requests.push((event as CustomEvent<AssistantRequest>).detail);
  window.addEventListener('shifting:assistant-open', listen);
  try {
    flushSync(() => fixture.root.render(<HomeComposer />));
    await settle();
    const input = element<HTMLTextAreaElement>('.assistant-home textarea', fixture.host, 'Home has its composer');
    changeInput(input, '@rules');
    enter(input);
    await settle();
    assert(requests.length === 1 && requests[0].message === '@rules' && input.value === '' && window.location.hash === '', 'Home sends the command like any message');
  }
  finally { window.removeEventListener('shifting:assistant-open', listen); fixture.dispose(); }
}

// Real-length titles and areas, so the cards keep their layout at the panel's width.
const DAY_RECAP: RecapDayDto = {
  day: '2026-10-16', worth: null,
  lesson: { subject: 'owner/repository#31377', state: 'drafted',
    text: 'Read snapshot ids from committed table metadata, never from the staged manifest copy, since a concurrent commit can replace it mid-read.' },
  finished: [
    { kind: 'shipped', title: 'Expose snapshot id in table metadata for every storage plugin that keeps manifests', subject: 'owner/repository#31377', effort: 9,
      facts: { changedLines: 640, daysOpen: 11, rounds: 2, repairs: 1 } },
    { kind: 'unblocked', title: 'Evict stale snapshot entries from the metadata cache', subject: 'owner/repository#31403', effort: 4,
      facts: { changedLines: 210, daysOpen: 3, rounds: 1, repairs: 0 } },
    { kind: 'learned', title: 'Read snapshot ids from committed metadata, not the staged copy', subject: 'memory:12', effort: 1, facts: null },
  ],
  grew: [
    { area: 'owner/repository:plugin/storage-and-manifests', before: 39, after: 48, level: 'regular', levelChanged: true },
    { area: 'owner/repository:plugin/catalog', before: 22, after: 26, level: 'contributor', levelChanged: false },
  ],
};

const WEEK_RECAP: RecapWeekDto = {
  from: '2026-10-05', to: '2026-10-09', shipped: 2, unblocked: 1, closed: 1,
  areas: [
    { area: 'owner/repository:plugin/storage-and-manifests', level: 'regular', finished: [DAY_RECAP.finished[0], DAY_RECAP.finished[1]] },
    { area: 'owner/repository:plugin/catalog', level: 'contributor', finished: [{ kind: 'closed', title: 'Remove the legacy join planner flag', subject: 'work:w8', effort: 1,
      facts: null }] },
  ],
  milestones: [{ kind: 'regular', area: 'owner/repository:plugin/storage-and-manifests', at: '2026-10-09T10:00:00Z', subject: 'owner/repository#31377' }],
  lesson: { text: 'Read snapshot ids from committed metadata, not the staged copy', at: '2026-10-09T10:00:00Z', ref: 'pr:owner/repository#31377' },
};

/** The pull request that earned the Regular level and the story, as the backend names it and says where it opens. */
const EARNED_BY = { title: 'Evict stale snapshot entries', target: { kind: 'PULL' as const, workspaceId: 'ws1', repo: 'owner/repository', number: 31377, id: '31377',
  connectionId: null, cloudId: null } };

const GROWTH: GrowthDto = {
  weeks: Array.from({ length: 22 }, (_, index) => new Date(Date.UTC(2026, 5, 15 + 7 * index)).toISOString().slice(0, 10)),
  areas: [
    { key: 'owner/repository:plugin/storage-and-manifests', level: 'regular', mastery: 48, trend: 'rising',
      effort: [0, 0, 0, 1, 1, 2, 3, 3, 4, 5, 6, 8, 9, 12, 15, 18, 22, 25, 29, 33, 39, 48],
      milestones: [{ kind: 'first-gain', at: '2026-07-06T10:00:00Z', subject: 'owner/repository#3' }, { kind: 'regular', at: '2026-11-13T10:00:00Z', subject: 'owner/repository#31377' }] },
    { key: 'owner/repository:plugin/catalog', level: 'contributor', mastery: 27, trend: 'steady',
      effort: [0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 3, 4, 6, 7, 9, 11, 14, 17, 20, 22, 27], milestones: [] },
    { key: 'owner/repository:core/planner', level: 'contributor', mastery: 18, trend: 'fading',
      effort: [2, 3, 5, 6, 8, 10, 11, 12, 13, 14, 15, 16, 16, 17, 17, 18, 18, 18, 18, 18, 18, 18], milestones: [] },
  ],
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

/** Home's Growth card with the moment new medals arrive, as HomePage puts them together. */
function MedalHome() {
  const { growth, see } = useGrowth();
  const moment = useMedalMoment(growth, see, () => {});
  return (
    <main className="home-main" style={{ padding: 28, maxWidth: 760 }}>
      <div className="mw-home">
        {growth !== null && <HomeGrowth growth={growth} next={undefined} pending={moment.pending} popped={moment.popped} onOpen={() => {}} />}
        {moment.node}
      </div>
    </main>
  );
}

/** Growth opens as a view with its medals; on Home, new medals open a moment, and Ack lands them in their slots. */
async function showsGrowthAndLandsNewMedals(): Promise<void> {
  let seen = GROWTH.seen;
  let acknowledged = 0;
  const growthBridge = {
    getGrowth: async () => ({ ...GROWTH, seen }),
    seeMedals: async () => { acknowledged++; seen = new Date().toISOString(); return { ...GROWTH, seen }; },
  };
  const view = mount(VIEW, 0, [], [], undefined, undefined, growthBridge);
  try {
    await settle();
    view.render(true, { view: 'growth' });
    await settle();
    const block = element<HTMLElement>('.growth', view.host, 'Growth opens as a view');
    assert(block.querySelectorAll('.growth-area').length === 3 && block.querySelectorAll('.growth-area')[0].querySelectorAll('.growth-column').length === 22,
      'Each area has a column per week');
    const body = element<HTMLElement>('.assistant-body', view.host, 'The panel has a body');
    assert(body.scrollWidth <= body.clientWidth, `Nothing is wider than the panel: ${body.scrollWidth} > ${body.clientWidth}`);
    block.querySelector<HTMLButtonElement>('.medal-card')?.click();
    await settle();
    assert(block.querySelector('.medal-open__name')?.textContent === 'Regular', 'A medal opens on where it was earned');
    const row = element<HTMLButtonElement>('button.medal-open__row', block, 'The medal names what earned it, as a row that opens it');
    assert(row.querySelector('.medal-open__title')?.textContent === 'Evict stale snapshot entries' && row.title === 'Open #31377 Evict stale snapshot entries',
      `The row says which change earned it: ${row.title}`);
    const opened: unknown[] = [];
    const listener = (event: Event) => { opened.push((event as CustomEvent).detail); };
    window.addEventListener('shifting:zoom-reference', listener);
    try { row.click(); }
    finally { window.removeEventListener('shifting:zoom-reference', listener); }
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'pull', repo: 'owner/repository', number: 31377, workspaceId: 'ws1' }]),
      `The row opens the pull request that earned it: ${JSON.stringify(opened)}`);
  }
  finally { view.dispose(); }

  window.bridge = growthBridge as unknown as Bridge;
  const { root, dispose } = createFixtureRoot();
  try {
    flushSync(() => root.render(<MedalHome />));
    await settle();
    assert(document.querySelector('.medal-moment') !== null, 'New medals open the moment');
    assert(document.querySelector('[data-medal-slot="regular"]')?.classList.contains('is-pending') === true, 'Their slots wait for them');
    const why = document.querySelector<HTMLButtonElement>('button.medal-moment__why');
    assert(why?.textContent === 'Earned by #31377 Evict stale snapshot entries', `The moment says what earned the medal: ${why?.textContent}`);
    buttonIn(document.querySelector('.medal-moment'), 'Ack')?.click();
    await new Promise(resolve => setTimeout(resolve, 1200));
    assert(document.querySelector('.medal-moment') === null && acknowledged === 1, `Ack acknowledges once and closes the moment: ${acknowledged}`);
    assert(document.querySelector('[data-medal-slot="regular"]')?.classList.contains('is-pending') === false, 'The medals land in their slots');
  }
  finally { dispose(); }
}

/** Home's Week opens Growth in its place and Back returns to the week; a medal's pop-up opens Growth there, on that medal. */
async function opensGrowthInsideWeek(): Promise<void> {
  const view = mount(VIEW, 0, [], [], undefined, undefined, { getGrowth: async () => GROWTH, seeMedals: async () => GROWTH });
  const home = createFixtureRoot('main');
  home.host.className = 'home-main';
  const today: TodayAgenda = { agenda: { ...AGENDA, items: [], waiting: [] }, error: null, mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {} };
  const tab = (name: string) => [...home.host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.startsWith(name));
  try {
    flushSync(() => home.root.render(<AskProvider enabled viewer={null}><div className="mw-home">
      <UpFront notices={[]} today={today} recap={null} rate={() => {}} work={[]} />
    </div></AskProvider>));
    await settle();
    tab('Week')?.click();
    await until(() => buttonIn(home.host, 'Growth') !== undefined, 'Week offers Growth');
    buttonIn(home.host, 'Growth')?.click();
    await until(() => home.host.querySelector('.growth') !== null, 'Growth opens inside Week');
    const back = element<HTMLButtonElement>('button[aria-label="Back to Week"]', home.host, 'Growth goes back to the week');
    back.click();
    await until(() => home.host.querySelector('.growth') === null && buttonIn(home.host, 'Growth') !== undefined, 'Back shows the week again');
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
  const today = (items: AgendaItemDto[]): TodayAgenda => ({ agenda: { ...AGENDA, items, waiting: [] }, error: null, mark: () => {}, gotIt: () => {}, start: async () => {},
    hold: async () => {}, reload: () => {} });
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
    assert(fold()?.getAttribute('aria-expanded') === 'false' && home.host.querySelector('.home-updates .dock-finished') === null, 'It starts folded');
    fold()?.click();
    await until(() => home.host.querySelector('.home-updates .dock-finished')?.textContent?.includes('Expose snapshot id in metadata') === true,
      'Opened, it lists today’s work the user handled');
  }
  finally {
    home.dispose();
    view.dispose();
  }
}

/** On Home the Assistant docks in the side column's place, with its two tabs and no composer of its own. */
async function docksOnHome(): Promise<void> {
  docked = true;
  pickPanelTab('mywork');
  const view = mount();
  try {
    await settle();
    const panel = element<HTMLElement>('.assistant-panel', view.host, 'The Assistant shows');
    assert(panel.classList.contains('is-docked') && panel.querySelector('.assistant-backdrop') === null, 'On Home it docks, with nothing dimmed behind it');
    assert(panel.querySelector('textarea') === null && panel.querySelector('.assistant-pill') === null && panel.querySelector('[aria-label="Fix the panel tab"]') === null,
      'The dock has its tabs, no pills and no pin, and Home’s composer answers into it');
    // Running is under Home's composer, and Lately is Up front's Week, so the panel has My work and Finished, on My work.
    assert(selected(view.host) === 'My work' && JSON.stringify(pills(view.host)) === '["My work","Finished"]' && headers(view.host).length === 0,
      `The dock opens on My work, its tabs My work and Finished, with no section headers: ${selected(view.host)} ${JSON.stringify(pills(view.host))}`);
    const root = document.documentElement;
    assert(root.dataset.assistantDock === 'open' && root.style.getPropertyValue('--assistant-dock-width') === '400px', 'Home makes room for the dock’s 400 px while it shows');
    dockTab(view.host, 'finished')?.click();
    await settle();
    assert(selected(view.host) === 'Finished' && panel.querySelector('.dock-finished') !== null && headers(view.host).length === 0,
      `Finished lists what the user handled in the last day: ${selected(view.host)}`);
    // Growth, from Week or a medal, shows in the panel with no tab pressed; a tab, even the one picked before, brings the panel back.
    view.render(true, { view: 'growth' });
    await settle();
    assert(selected(view.host) === undefined && panel.querySelector('.dock-finished') === null, `Growth shows in place of a tab: ${selected(view.host)}`);
    dockTab(view.host, 'finished')?.click();
    await settle();
    assert(selected(view.host) === 'Finished' && panel.querySelector('.dock-finished') !== null, 'Finished comes back from Growth');
    dockTab(view.host, 'mywork')?.click();
    await settle();
    assert(selected(view.host) === 'My work', 'My work is the other tab');
    // Dragging the edge left widens the dock in steps of 10 px, no wider than 760 px, and the width stays once the drag ends.
    const edge = element<HTMLElement>('.assistant-dock-edge', panel, 'The dock’s edge can be dragged');
    edge.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, clientX: 600, buttons: 1 }));
    edge.dispatchEvent(new PointerEvent('pointermove', { clientX: 543, buttons: 1 }));
    await settle();
    assert(root.style.getPropertyValue('--assistant-dock-width') === '460px' && root.classList.contains('is-resizing-dock'), `57 px left is 60 more: ${root.style.getPropertyValue('--assistant-dock-width')}`);
    edge.dispatchEvent(new PointerEvent('pointermove', { clientX: 0, buttons: 1 }));
    edge.dispatchEvent(new PointerEvent('pointerup', { clientX: 0 }));
    await settle();
    assert(root.style.getPropertyValue('--assistant-dock-width') === '760px' && !root.classList.contains('is-resizing-dock')
      && window.localStorage.getItem('shifting.assistant.dock-width') === '760', 'It stops at 760 px and keeps the width');
    // A release the window never saw ends the drag at the next move without a button, so the edge never follows a free pointer.
    edge.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, clientX: 600, buttons: 1 }));
    edge.dispatchEvent(new PointerEvent('pointermove', { clientX: 620, buttons: 1 }));
    edge.dispatchEvent(new PointerEvent('pointermove', { clientX: 900, buttons: 0 }));
    edge.dispatchEvent(new PointerEvent('pointermove', { clientX: 300, buttons: 0 }));
    await settle();
    assert(root.style.getPropertyValue('--assistant-dock-width') === '740px' && !root.classList.contains('is-resizing-dock')
      && window.localStorage.getItem('shifting.assistant.dock-width') === '740', `A free pointer moves nothing: ${root.style.getPropertyValue('--assistant-dock-width')}`);
    press(edge, 'ArrowRight');
    await settle();
    assert(edge.getAttribute('aria-valuenow') === '730', 'The arrow keys size it too');
    window.localStorage.removeItem('shifting.assistant.dock-width');
    // Only its close button folds it: Esc leaves it open for the way back to Home. Decisions wait in Up front's Decide, so asking the dock
    // for them, or for All, which leads with them, keeps its tab.
    press(element<HTMLElement>('.assistant-float', panel, 'The dock has its body'), 'Escape');
    for (const asked of ['decision', 'all'] as const) {
      view.render(true, { view: asked, card: 'approval:a1' });
      await settle();
      assert(selected(view.host) === 'My work' && cards(view.host).length === 0 && headers(view.host).length === 0 && view.calls.closed === 0
        && view.host.querySelector('.assistant-panel.is-docked') !== null,
        `Asked for ${asked}, the dock stays open on its tab with no decision: ${selected(view.host)} ${cards(view.host).length} ${JSON.stringify(headers(view.host))}`);
    }
    element<HTMLButtonElement>('button[aria-label="Close the Assistant"]', panel, 'The dock closes from beside its pills').click();
    assert(Number(view.calls.closed) === 1, 'Its close button closes it');
    view.render(false);
    await settle();
    assert(root.dataset.assistantDock === undefined && root.style.getPropertyValue('--assistant-dock-width') === '', 'Closed, it gives the room back');
  }
  finally { docked = false; view.dispose(); pickPanelTab('mywork'); }
}

/** Beside Home the dock takes only what Home can spare and keep its cards' column; with less, it opens over the page's edge. */
async function leavesHomeItsColumn(): Promise<void> {
  docked = true;
  const page = document.createElement('div');
  page.className = 'home-page';
  page.style.cssText = 'position: fixed; top: 0; left: 0; width: 700px; height: 10px;';
  document.body.append(page);
  const view = mount();
  try {
    await settle();
    const root = document.documentElement;
    const panel = element<HTMLElement>('.assistant-panel.is-docked', view.host, 'The dock shows');
    const mode = () => root.dataset.assistantDock;
    const width = () => Math.round(panel.getBoundingClientRect().width);
    const room = () => getComputedStyle(page).paddingRight;
    const resize = async (to: number) => {
      page.style.width = `${to}px`;
      window.dispatchEvent(new Event('resize'));
      await settle();
    };
    assert(mode() === 'over' && width() === 400 && room() === '0px'
      && getComputedStyle(element<HTMLElement>('.assistant-float', panel, 'The dock has its body')).boxShadow !== 'none',
      `With 200px to spare, the dock opens over the page's edge at its own width, with a shadow, and Home keeps its column: ${mode()} ${width()} ${room()}`);
    await resize(860);
    assert(mode() === 'open' && width() === 360 && room() === '360px',
      `With 360px to spare, it sits beside Home at that width: ${mode()} ${width()} ${room()}`);
    await resize(1200);
    assert(mode() === 'open' && width() === 400 && room() === '400px', `With more, it keeps the width it was given: ${width()} ${room()}`);
  }
  finally { docked = false; view.dispose(); page.remove(); }
}

/** On Home a message opens its conversation in a window over the page, apart from the dock, which keeps its view. */
async function opensTheConversationOverHome(): Promise<void> {
  docked = true;
  pickPanelTab('mywork');
  const view = mount();
  try {
    await settle();
    const before = selected(view.host);
    view.render(true, { message: 'What needs my attention first?', conversation: 'home-1' });
    await settle();
    const card = element<HTMLElement>('.assistant-zoom__card', view.host, 'A message from Home opens the conversation window');
    assert(view.calls.sent.length === 1 && view.calls.sent[0][0] === 'home-1', `It goes to the conversation Home named: ${JSON.stringify(view.calls.sent)}`);
    assert(before === 'My work' && selected(view.host) === before && card.closest('.assistant-panel') === null, `The dock keeps its view, under the window: ${before}`);
    const reply = element<HTMLTextAreaElement>('.assistant-zoom__foot textarea', card, 'The window has its reply box');
    assert(reply.placeholder === 'Reply…' && document.activeElement === reply, `The reply box takes focus: ${reply.placeholder}`);
    assert(card.querySelector('.assistant-zoom__title')?.textContent === 'What needs my attention first?' && card.querySelector('.agt-user') !== null,
      `It is titled by its first message, which it shows: ${card.querySelector('.assistant-zoom__title')?.textContent}`);
    press(reply, 'Escape');
    await settle();
    assert(view.host.querySelector('.assistant-zoom') === null && view.host.querySelector('.assistant-panel.is-docked') !== null, 'Esc closes the window, and the dock stays');
    view.render(true, { conversation: 'home-1' });
    await settle();
    element<HTMLElement>('.assistant-zoom__scrim', view.host, 'A conversation from Home’s list opens it again').dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await settle();
    assert(view.host.querySelector('.assistant-zoom') === null, 'A click outside closes it');
    view.render(false, { conversation: 'home-1' });
    await settle();
    assert(view.host.querySelector('.assistant-zoom__card') !== null && view.host.querySelector('.assistant-panel') === null, 'It opens with the dock closed too');
  }
  finally { docked = false; view.dispose(); }
}

/** Home beside the Assistant, which draws its conversations, as the app has them. */
function HomeWithAssistant({ notices }: { notices: AppNotice[] }) {
  const [request, setRequest] = useState<AssistantRequest | null>(null);
  useEffect(() => onOpenAssistant(setRequest), []);
  return <>
    <HomePage assistantChat notices={notices} onSelectRepo={() => {}} />
    <AssistantPanel open={false} docked notices={notices} request={request} onRequestDone={() => setRequest(null)} onScreen={null} onClose={() => {}} />
  </>;
}

/**
 * Without a card and out of the background, Home's composer starts a conversation in the Assistant's window. Chosen from the history, a
 * conversation takes the cards' place: the Assistant draws it there, so its replies keep their links and buttons, and Home's composer goes
 * on with it. Words it could not send come back to the box in sight.
 */
async function showsAConversationInPlaceOfTheCards(): Promise<void> {
  const base = window.bridge;
  const question = notice('question:conversation-card', 'QUESTION', 'conversation-card', 'Choose the retry setting');
  const fixture = createFixtureRoot();
  window.bridge = { ...base, getUserProfile: async () => null, listWorkspaces: async () => [], fetchAttentionPrs: async () => [], onPullRequestsSynced: () => () => {},
    listAssistantConversations: async () => [], listRunningTasks: async () => [], readNoticeDigests: digests({}), stopAssistant: async () => {} } as unknown as Bridge;
  let refuse = false;
  let running = false;
  const said = (conversationId: string, id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
    id, conversationId, at: new Date().toISOString(), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null });
  const items = new Map<string, AssistantItemDto[]>();
  const sent: unknown[][] = [];
  window.bridge = { ...window.bridge, sendAssistantMessage: async (...args: unknown[]) => {
    const [conversation, text] = args as [string, string];
    if (refuse) throw new Error('The Assistant is not answering');
    sent.push(args);
    items.set(conversation, [...items.get(conversation) ?? [], said(conversation, `u${sent.length}`, 'USER', text), said(conversation, `a${sent.length}`, 'REPLY', `Answer ${sent.length}`)]);
    return `u${sent.length}`;
  }, getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running, waiting: [], items: items.get(id) ?? [], rows: {} }),
  listAssistantConversations: async () => [...items.keys()].map(id => ({ id, title: 'What can merge today?', updatedAt: new Date().toISOString(), running: false })) } as unknown as Bridge;
  const chat = () => fixture.host.querySelector('.upfront-chat');
  const zoomed = () => fixture.host.querySelector('.assistant-zoom__card');
  try {
    window.localStorage.setItem('shifting.assistant.async', 'false');
    flushSync(() => fixture.root.render(<HomeWithAssistant notices={[question]} />));
    await settle();
    await settle();
    changeInput(askInput(fixture.host), 'Half a question');
    element<HTMLButtonElement>('button.home-ask__about', fixture.host, 'The question can be left out').click();
    await settle();
    changeInput(askInput(fixture.host), 'What can merge today?');
    enter(askInput(fixture.host));
    await until(() => zoomed()?.textContent?.includes('Answer 1') === true, 'The conversation opens in the Assistant’s window');
    assert(chat() === null && fixture.host.querySelector('.upfront .assistant-card') !== null && askInput(fixture.host).value === '',
      `Home keeps its cards under the window, with an empty box: ${chat()?.textContent} "${askInput(fixture.host).value}"`);
    press(element<HTMLElement>('.assistant-zoom__foot textarea', fixture.host, 'The window has its reply box'), 'Escape');
    await settle();
    assert(zoomed() === null, 'Esc closes the window');
    element<HTMLButtonElement>('button[aria-label="Conversations"]', fixture.host, 'The history is one click away').click();
    await settle();
    element<HTMLButtonElement>('.assistant-home__history [role="group"] .assistant-home__item', fixture.host, 'The history lists the conversation').click();
    await until(() => chat()?.textContent?.includes('Answer 1') === true, 'Chosen from the history, the conversation shows in place of the cards');
    assert(chat()?.querySelector('.agt-user__bubble')?.textContent?.includes('What can merge today?') === true && fixture.host.querySelector('.assistant-zoom') === null
      && fixture.host.querySelector('.upfront .assistant-card') === null && fixture.host.querySelector('[aria-label="Next card"]') === null,
      `It shows both sides, with no window and no card: ${chat()?.textContent}`);
    const input = askInput(fixture.host);
    assert(input.placeholder === 'Continue this conversation' && input.value === '' && askAbout(fixture.host) === null && document.activeElement === input,
      `The composer goes on with it, with the caret: ${input.placeholder} "${input.value}" ${askAbout(fixture.host)} ${document.activeElement?.outerHTML.slice(0, 160)}`);
    changeInput(input, 'And tomorrow?');
    enter(input);
    await until(() => chat()?.textContent?.includes('Answer 2') === true, 'The next words go to the same conversation');
    assert(sent.length === 2 && sent[0][0] === sent[1][0] && JSON.stringify(sent.map(call => [call[1], call[3]])) === '[["What can merge today?",null],["And tomorrow?",null]]',
      `Neither carries the card: ${JSON.stringify(sent)}`);

    refuse = true;
    const why = () => fixture.host.querySelector('.assistant-home [role="alert"]')?.textContent ?? '';
    // Until a send is through, the box keeps the next words and takes no Enter.
    const ready = () => until(() => fixture.host.querySelector('.assistant-home .agt-compose')?.getAttribute('aria-busy') !== 'true', 'The last send is through');
    await ready();
    changeInput(askInput(fixture.host), 'And next week?');
    enter(askInput(fixture.host));
    await until(() => why().includes('not answering'), 'The composer says why the words could not be sent');
    assert(askInput(fixture.host).value === 'And next week?' && sent.length === 2, `They come back: "${askInput(fixture.host).value}" ${sent.length}`);
    changeInput(askInput(fixture.host), '');
    refuse = false;

    // Its own buttons never answer to the cards' ⌘↵, and a reply being written can be stopped.
    running = true;
    await ready();
    changeInput(askInput(fixture.host), 'One more');
    enter(askInput(fixture.host));
    await until(() => fixture.host.querySelector('.assistant-home [aria-label="Stop this reply"]') !== null, 'A reply being written can be stopped');
    running = false;

    buttonIn(chat(), 'Open')?.click();
    await settle();
    assert(fixture.host.querySelector('.assistant-zoom__card')?.textContent?.includes('Answer 2') === true && chat()?.textContent?.includes('Answer 2') === false,
      'Open shows it in the window instead, drawn once');
    press(element<HTMLElement>('.assistant-zoom__foot textarea', fixture.host, 'The window has its reply box'), 'Escape');
    await settle();
    assert(chat()?.textContent?.includes('Answer 2') === true, 'Closing the window goes back to the card');
    buttonIn(chat(), 'Back to the cards')?.click();
    await settle();
    assert(chat() === null && askAbout(fixture.host) === 'About this question' && askInput(fixture.host).value === 'Half a question',
      `The card and its own words are back: ${askAbout(fixture.host)} "${askInput(fixture.host).value}"`);
    changeInput(askInput(fixture.host), '');

    // The first words of a conversation that could not start come back in the window it opened.
    refuse = true;
    element<HTMLButtonElement>('button.home-ask__about', fixture.host, 'The question can be left out').click();
    await settle();
    changeInput(askInput(fixture.host), 'Never sent');
    enter(askInput(fixture.host));
    await until(() => zoomed()?.querySelector('[role="alert"]')?.textContent?.includes('not answering') === true, 'The window says why a conversation could not start');
    const reply = element<HTMLTextAreaElement>('.assistant-zoom__foot textarea', fixture.host, 'The window has its reply box');
    assert(reply.value === 'Never sent' && askInput(fixture.host).value === '', `Its first words come back there: "${reply.value}"`);
  }
  finally {
    window.localStorage.removeItem('shifting.assistant.async');
    fixture.dispose();
    window.bridge = base;
  }
}

/**
 * By default Home's composer sends a new conversation to the background without opening it, shown by its pressed icon; the running tasks
 * show under the composer, a line each. With the icon off, Send opens the conversation in the Assistant.
 */
async function sendsAsyncFromHome(): Promise<void> {
  const fixture = createFixtureRoot();
  const question = notice('question:home-layout', 'QUESTION', 'home-layout', 'Choose the retry setting');
  const requests: AssistantRequest[] = [];
  const listen = (event: Event) => requests.push((event as CustomEvent<AssistantRequest>).detail);
  window.addEventListener('shifting:assistant-open', listen);
  const base = window.bridge;
  const now = Date.now();
  const at = (ago: number) => new Date(now - ago).toISOString();
  const item = (id: string, kind: AssistantItemDto['kind'], text: string, ago: number, more: Partial<AssistantItemDto> = {}): AssistantItemDto =>
    ({ id, conversationId: '', at: at(ago), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null, ...more });
  // One request started a task on a pull request, which still runs; the other was answered in words.
  const items: Record<string, AssistantItemDto[]> = {
    c41: [item('u', 'USER', '@repo-repo Start #41: parallelize manifest reads', 60_000), item('r', 'RECEIPT', 'Started a task', 55_000, { receipt: {
      operation: 'START_TASK', outcome: 'DONE', detail: null, page: null, turnId: 'turn-41', fix: null, words: null,
      target: { kind: 'TASK', workspaceId: 'w1', repo: 'owner/repo', number: null, id: 't41', connectionId: null, cloudId: null } } })],
    c9: [item('u', 'USER', 'What needs my attention first?', 120_000), item('a', 'REPLY', 'Two reviews wait on you. The first is #12.', 100_000)],
  };
  window.bridge = {
    ...base,
    getUserProfile: async () => null,
    listWorkspaces: async () => [],
    fetchAttentionPrs: async () => [],
    onPullRequestsSynced: () => () => {},
    listAssistantConversations: async () => [],
    getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], items: items[id] ?? [], rows: {} }),
    getAgentTask: async () => ({ title: 'Parallelize manifest reads', titleSource: 'AGENT', issueSource: null,
      pullRequest: { number: 41, title: 'Read manifests in parallel', state: 'open', draft: false } }),
    listRunningTasks: async () => [{ id: 't41', workspaceId: 'w1', title: 'Parallelize manifest reads', repository: 'owner/repo', kind: 'TASK', targetId: 't41',
      status: 'RUNNING', startedAt: at(55_000), expiresAt: null, pullRequestNumber: 41, branch: null }],
    // Six steps: five finished, then the one at work.
    readAgentHistory: async () => ({ events: [1, 2, 3, 4, 5, 6].flatMap(at => {
      const started = step(at, `sed -n 1,100p Step${at}.java`, 'READ', `Step${at}.java`);
      return at === 6 ? [started] : [started, { ...started, eventId: `done-${at}`, sequence: at + 100, payload: { ...started.payload, state: 'COMPLETED', exitCode: 0 } } as AgentEventEnvelope];
    }), firstSequence: null, lastSequence: null, beforeCursor: null, afterCursor: null, latestSequence: 0 }),
    readAgentPendingApprovals: async () => [],
    readNoticeDigests: digests({}),
  } as unknown as Bridge;
  try {
    window.localStorage.removeItem('shifting.assistant.async');
    flushSync(() => fixture.root.render(<HomePage assistantChat notices={[question]} onSelectRepo={() => {}} />));
    await settle();
    const icon = () => fixture.host.querySelector<HTMLButtonElement>('.assistant-home [aria-label="Run in the background"]');
    element<HTMLButtonElement>('.assistant-home [aria-label="Options"]', fixture.host, 'Home’s composer has its options').click();
    await settle();
    const options = [...fixture.host.querySelectorAll('.home-ask__options > button')].map(option => option.textContent);
    assert(JSON.stringify(options) === '["Rules","Assistant settings"]', `They open the rules and settings: ${JSON.stringify(options)}`);
    press(askInput(fixture.host), 'Escape');
    await settle();
    assert(fixture.host.querySelector('.home-ask__options') === null, 'Esc closes them');
    assert(askAbout(fixture.host) === 'About this question' && icon() === null,
      `The composer is about the question first, which goes to its own agent, so the background has no say: ${askAbout(fixture.host)}`);
    element<HTMLButtonElement>('button.home-ask__about', fixture.host, 'The question can be left out').click();
    await settle();
    assert(icon()?.getAttribute('aria-pressed') === 'true', `A new conversation runs in the background by default: ${icon()?.outerHTML}`);
    let input = askInput(fixture.host);
    changeInput(input, 'Summarize the review on #31377');
    enter(input);
    await settle();
    const sent = requests[0];
    assert(requests.length === 1 && sent.quiet === true && sent.message === 'Summarize the review on #31377' && typeof sent.conversation === 'string',
      `In the background, Send starts its own conversation without opening it: ${JSON.stringify(requests)}`);
    assert(input.value === '' && fixture.host.querySelector('.upfront-chat') === null, `The box empties and the cards stay: "${input.value}"`);
    // The task at work shows as a line under the composer; the Assistant's latest conversations fill the history.
    window.dispatchEvent(new CustomEvent(CONVERSATIONS_EVENT, { detail: [
      { id: 'c9', title: 'What needs my attention first?', updatedAt: at(100_000), running: false },
      { id: 'c41', title: '@repo-repo Start #41: parallelize manifest reads', updatedAt: at(55_000), running: false },
      { id: 'c8', title: 'Why did checks fail on #41?', updatedAt: at(3 * 24 * 3_600_000), running: false },
      { id: 'c2', title: 'Where is the storage plugin tested?', updatedAt: at(20 * 24 * 3_600_000), running: false },
    ] }));
    await settle();
    await settle();
    const lines = [...fixture.host.querySelectorAll<HTMLButtonElement>('.run-log .run-log__line')];
    const line = lines[0];
    await until(() => line?.querySelector('.run-log__now')?.textContent === 'Step6.java', 'The line says what the task does now');
    assert(lines.length === 1 && line.querySelector('.run-log__title')?.textContent === 'Parallelize manifest reads'
      && /^\d+:\d\d$/.test(line.querySelector('[role="timer"]')?.textContent ?? '') && line.getAttribute('aria-expanded') === 'false'
      && line.querySelector('[role="img"]')?.getAttribute('aria-label') === 'Development, running' && fixture.host.querySelector('.run-log__steps') === null,
      `The running task is one folded line with its type, title, step and clock: ${line?.outerHTML}`);
    const lineBox = line.getBoundingClientRect();
    const composer = element('.assistant-home__box', fixture.host, 'Home has a composer box');
    const composerBox = composer.getBoundingClientRect();
    assert(Math.round(lineBox.height) === 40 && line.scrollWidth <= line.clientWidth, `A line is 40px and fits: ${lineBox.height} ${line.scrollWidth}/${line.clientWidth}`);
    const decisions = element('.upfront', fixture.host, 'Home has the decision area');
    assert(decisions.getBoundingClientRect().bottom <= composerBox.top && composerBox.bottom <= lineBox.top, 'The cards come first, then the composer, then the running tasks');
    line.click();
    await settle();
    const steps = [...fixture.host.querySelectorAll<HTMLElement>('.run-log__steps > li')];
    assert(line.getAttribute('aria-expanded') === 'true' && line.querySelector('.run-log__now')?.textContent === ''
      && JSON.stringify(steps.map(each => [each.textContent, each.classList.contains('is-live')]))
        === JSON.stringify([['Step2.java', false], ['Step3.java', false], ['Step4.java', false], ['Step5.java', false], ['Step6.java', true]]),
      `Open, it lists its five newest steps, the last one at work: ${JSON.stringify(steps.map(each => each.textContent))}`);
    const asked = requests.length;
    buttonIn(fixture.host.querySelector('.run-log__open'), 'Open')?.click();
    assert(requests.length === asked + 1 && requests.at(-1)?.view === 'running' && requests.at(-1)?.card === 't41', `Open shows the task in full: ${JSON.stringify(requests.at(-1))}`);
    line.click();
    await settle();
    assert(fixture.host.querySelector('.run-log__steps') === null, 'A second click folds it');
    element<HTMLButtonElement>('button[aria-label="Conversations"]', fixture.host, 'The history is one click away').click();
    await settle();
    const groups = [...fixture.host.querySelectorAll('.assistant-home__history [role="group"]')].map(group => group.getAttribute('aria-label'));
    const rows = fixture.host.querySelectorAll('.assistant-home__history .assistant-home__item');
    assert(JSON.stringify(groups) === '["Today","Earlier"]' && rows.length === 5, `The history lists Today, then Earlier, under New conversation: ${JSON.stringify(groups)} ${rows.length}`);
    (rows[4] as HTMLButtonElement).click();
    await settle();
    assert(requests.at(-1)?.conversation === 'c2' && requests.at(-1)?.inCard === true && fixture.host.querySelector('.assistant-home__history') === null
      && fixture.host.querySelector('.upfront-chat') !== null && fixture.host.querySelector('.upfront-body .assistant-card') === null,
      'Choosing one shows it in place of the cards and closes the list');
    buttonIn(fixture.host, 'Back to the cards')?.click();
    await settle();
    if (fixture.host.querySelector('button.home-ask__about:not(.is-off)') !== null) {
      element<HTMLButtonElement>('button.home-ask__about', fixture.host, 'The question can be left out').click();
      await settle();
    }
    icon()?.click();
    await settle();
    assert(icon()?.getAttribute('aria-pressed') === 'false' && window.localStorage.getItem('shifting.assistant.async') === 'false', 'The icon turns the background off, and it stays off');
    input = askInput(fixture.host);
    changeInput(input, 'What needs my attention first?');
    enter(input);
    await settle();
    const last = requests.at(-1);
    assert(last?.quiet === false && last.inCard === undefined && last.message === 'What needs my attention first?' && typeof last.conversation === 'string'
      && last.conversation !== sent.conversation && fixture.host.querySelector('.upfront-chat') === null,
      `Otherwise each send opens its own new conversation in the Assistant, not in place of the cards: ${JSON.stringify(last)}`);
  }
  finally {
    window.removeEventListener('shifting:assistant-open', listen);
    window.localStorage.removeItem('shifting.assistant.async');
    fixture.dispose();
    window.bridge = base;
  }
}

/** A due recap takes the place of the picks and Lately on All; the week's look-back sits above the picks on its first day. */
async function recapsTheDayAndTheWeek(): Promise<void> {
  const rated: unknown[] = [];
  const marked: unknown[] = [];
  const day = mount(VIEW, 0, [], [], undefined, undefined, {
    getRecap: async () => ({ day: DAY_RECAP, week: null, thisWeek: null, stories: {} }),
    rateDay: async (worth: boolean | null) => { rated.push(worth); return { day: { ...DAY_RECAP, worth }, week: null, thisWeek: null, stories: {} }; },
    markAgendaItem: async (...args: unknown[]) => { marked.push(args); return AGENDA; },
  });
  try {
    await settle();
    pill(day.host, 'all')?.click();
    await settle();
    const recap = element<HTMLElement>('.your-day', day.host, 'A due recap shows on All');
    assert(day.host.querySelector('.today-picks') === null && day.host.querySelector('.lately-card') === null, 'The recap takes the place of the picks and Lately');
    const body = element<HTMLElement>('.assistant-body', day.host, 'The panel has a body');
    assert(body.scrollWidth <= body.clientWidth, `Nothing is wider than the panel: ${body.scrollWidth} > ${body.clientWidth}`);
    const finished = [...recap.querySelectorAll<HTMLElement>('.your-day__line')];
    assert(finished.length === 3 && finished.every(each => each.getBoundingClientRect().height < 24 && getComputedStyle(each).textOverflow === 'ellipsis'),
      'A long title ends in an ellipsis, on one line');
    assert(JSON.stringify([...recap.querySelectorAll<HTMLElement>('.your-day__still')].map(each => each.title.split(':')[0])) === '["Start","Review"]', 'Both open picks are still open');
    recap.querySelector<HTMLButtonElement>('button[aria-label="Worth it"]')?.click();
    await settle();
    assert(JSON.stringify(rated) === '[true]' && recap.querySelector('button[aria-label="Worth it"]')?.getAttribute('aria-pressed') === 'true', 'Worth it is kept on the day');
    buttonIn(recap, 'Keep for tomorrow')?.click();
    await settle();
    assert(JSON.stringify(marked) === '[["work:w22","TOMORROW"],["pr:owner/repository#31377","TOMORROW"]]', `Keep sets every open pick aside: ${JSON.stringify(marked)}`);
  }
  finally { day.dispose(); }

  const week = mount(VIEW, 0, [], [], undefined, undefined, { getRecap: async () => ({ day: null, week: WEEK_RECAP, thisWeek: null, stories: {} }) });
  try {
    await settle();
    pill(week.host, 'all')?.click();
    await settle();
    // Home shows the look-back; All keeps its one step up under the picks, with no Tomorrow.
    assert(week.host.querySelector('.recap, .your-day') === null, 'The look-back is on Home, not All');
    const step = element<HTMLElement>('[data-pick="pr:owner/repository#31390"]', week.host, 'The first look has a step up').closest('.today-pick') as HTMLElement;
    assert(step.querySelector('.today-pick__label-name')?.textContent === 'Step up' && step.querySelector('.today-pick__label-note')?.textContent === 'plugin/storage',
      `Its label names the area: ${step.querySelector('.today-pick__label')?.textContent}`);
    assert((step.compareDocumentPosition(element('.today-picks', week.host, 'The picks lead')) & Node.DOCUMENT_POSITION_PRECEDING) !== 0, 'under the picks');
    assert(![...step.querySelectorAll('button')].some(button => button.textContent === 'Tomorrow'), 'A step up has no Tomorrow');
    assert(week.host.querySelector('.lately-card') === null, 'and takes the place of Lately');
  }
  finally { week.dispose(); }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([['floats over the page', floatsOverThePage], ['lands on what needs the user', landsOnWhatNeedsYou], ['shows the day once the user talks', showsTheDayOnceTheUserTalks],
    ['opens one view at a time', opensOneViewAtATime], ['answers with the task’s buttons', answersWithTheTasksButtons], ['sends with what is shown', sendsWithWhatIsShown],
    ['sends words to a repository', sendsWordsToARepository], ['picks stored items', picksStoredItems], ['shows running tasks and All', showsRunningTasksAndAll], ['draws results with their evidence', drawsResultsWithTheirEvidence],
    ['asks only where the result can answer', asksOnlyWhereTheResultCanAnswer], ['edits a finding before posting it', editsAFindingBeforePostingIt],
    ['waits in line while it answers', waitsInLineWhileItAnswers], ['opens My work', opensMyWork], ['takes the list Home shows', takesTheListHomeShows],
    ['stops a running reply', stopsARunningReply], ['shows a list as rows, cards or a timeline', showsAListAsRowsCardsOrATimeline],
    ['follows an open once when it arrives', followsAnOpenOnceWhenItArrives], ['completes a task from its card', completesATaskFromItsCard],
    ['creates a drafted issue as an Epic', createsADraftedIssueAsAnEpic], ['reads the marks the assistant made', readsTheMarksTheAssistantMade],
    ['acts on a pull request from its card', actsOnAPullRequestFromItsCard], ['acts on a review’s findings by words', actsOnAReviewsFindingsByWords],
    ['asks to sign in when the model is not ready', asksToSignInWhenTheModelIsNotReady],
    ['keeps the set-up box whole with chat off', keepsTheSetUpBoxWholeWithChatOff], ['keeps a conversation for each topic', keepsAConversationForEachTopic],
    ['reports what its tasks raised', reportsWhatItsTasksRaised], ['keeps the Assistant’s reading in the card', keepsTheAssistantsReadingInTheCard],
    ['shows what a task reports while open', showsWhatATaskReportsWhileOpen],
    ['stops a turn that looks stuck', stopsATurnThatLooksStuck], ['asks a turn’s question with its answers', asksTheTurnsQuestionWithItsAnswers],
    ['suggests what to send next', suggestsWhatToSendNext],
    ['keeps rule receipts separate from completion', keepsRuleReceiptsSeparateFromCompletion], ['sends @rules to the Assistant', sendsRulesToTheAssistant],
    ['recaps the day and looks back on the week', recapsTheDayAndTheWeek], ['shows growth and lands new medals', showsGrowthAndLandsNewMedals], ['opens Growth inside Home’s Week', opensGrowthInsideWeek], ['folds Finished into Updates', foldsFinishedIntoUpdates],
    ['lists updates', listsUpdates], ['runs my work steps', runsMyWorkSteps], ['docks on Home', docksOnHome], ['leaves Home its column', leavesHomeItsColumn], ['opens the conversation over Home', opensTheConversationOverHome], ['sends async from Home', sendsAsyncFromHome],
    ['sends the picked answer after its Undo', sendsThePickedAnswerAfterItsUndo], ['keeps the card frame in place', keepsTheCardFrameInPlace], ['grows for an open fold', growsForAnOpenFold], ['centers the send arrow', centersTheSendArrow],
    ['shares a card’s talk between two agents', sharesACardsTalk], ['fits what is shared', fitsWhatIsShared], ['sends straight to a card’s agent', sendsStraightToACardsAgent], ['keeps each card’s words', keepsEachCardsWords],
    ['never moves words to another card', neverMovesWordsToAnotherCard], ['offers only a card’s own agents', offersOnlyACardsOwnAgents],
    ['asks about one line', asksAboutOneLine], ['keeps what the buttons send in view', keepsWhatTheButtonsSendInView], ['keeps an open report whole while asking', keepsAnOpenReportWholeWhileAsking],
    ['keeps dictation with its card', keepsDictationWithItsCard], ['shows a comment’s code', showsACommentsCode],
    ['keeps a private talk private', keepsAPrivateTalkPrivate], ['saves edits without replacing others', savesEditsWithoutReplacingOthers],
    ['posts one comment after its Undo', postsOneCommentAfterItsUndo], ['offers words without changing the box', offersWordsWithoutChangingTheBox],
    ['talks a thread over', talksAThreadOver], ['asks either agent about a thread', asksEitherAgentAboutAThread], ['asks the dev agent about a comment', asksTheDevAgentAboutAComment], ['sends a reply only over what was seen', sendsAReplyOnlyOverWhatWasSeen], ['shows a conversation in place of the cards', showsAConversationInPlaceOfTheCards],
    ['takes actions back newest first', takesActionsBackNewestFirst], ['fills its cards from stored facts', fillsItsCardsFromStoredFacts], ['puts people first in Decide', putsPeopleFirstInDecide], ['opens Decide at an alert’s card', opensDecideAtAnAlertsCard], ['holds agent cards in Decide', holdsAgentCardsInDecide],
    ['prepares the step of each queue item', preparesTheStepOfEachQueueItem], ['opens on Decide when the queue loads late', opensOnDecideWhenTheQueueLoadsLate],
    ['names the rule behind each card', namesTheRuleBehindEachCard], ['lists what the Assistant did in Finished', listsWhatTheAssistantDidInFinished]]);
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

const soon = (minutes: number) => new Date(Date.now() + minutes * 60_000 + 30_000).toISOString();
const mine = (number: number, title: string, extra: Partial<PullRequestDto>): PullRequestDto => pr({ id: number, repo: 'acme/warehouse', number, title, author: 'you',
  state: 'open', updatedAt: ago(60 * 5), ...extra });

/**
 * Draws a view for a screenshot: `decision` the waiting decisions with their time left, `all` the three questions, `mywork` the board,
 * and `home` Home's composer, Assistant tabs, and running tasks.
 */
const CODEX_APPROVAL: AgentPendingApprovalDto = { ...APPROVAL, approvalId: 'a2', taskId: 'task-7', turnId: 'turn-task-7', title: 'Allow Codex command', sandboxed: false,
  detail: 'pnpm db:migrate --env staging\nReason: The integration tests need the sessions table on staging before they can run.\nNetwork approval: {"host":"db.example.com"}',
  availableDecisions: ['ALLOW_ONCE', 'DENY'] };
const QUESTION_APPROVAL: AgentPendingApprovalDto = { ...APPROVAL, approvalId: 'a3', taskId: 'task-8', turnId: 'turn-task-8', title: 'Answer Claude', approvalKind: 'TOOL',
  scope: ['AskUserQuestion'], availableDecisions: ['ALLOW_ONCE', 'DENY'], detail: JSON.stringify({ questions: [{ question: 'Keep the old /v1/tokens route for one release, or remove it now?',
    header: 'Route', multiSelect: false, options: [{ label: 'Keep for one release', description: '' }, { label: 'Remove now', description: '' },
      { label: 'Remove and add a redirect', description: '' }] }] }) };
const CLEAN_REVIEW: AppNotice = { ...FINISHED_REVIEW, id: 'finished:clean', taskId: 'review-clean', reviewId: 'r10', repository: 'acme/api', pullRequest: 'acme/api#58',
  pullRequestTitle: 'Add rate-limit headers', occurredAt: '2026-10-16T07:05:00Z' };
const FAILING: AppNotice = { ...notice('finished:redis', 'TURN_FINISHED', 'task-9', 'Move sessions to Redis'), pullRequest: 'owner/repository#62', occurredAt: '2026-10-16T07:04:00Z' };
const PREVIEW_DIGESTS: Record<string, ResultDigest> = {
  'question:turn-task-11': digestOf('question:turn-task-11', { options: ['Keep the old name working for one more release and log a warning when a caller reads it',
    'Remove it now and list both callers in the pull request description'],
    report: 'No code changes. Two callers in other repositories still read the old name, max_retries.' }),
  'preview:review': { ...RESULT_DIGESTS['finished:review'], noticeId: 'preview:review' },
  'preview:draft': { ...RESULT_DIGESTS['finished:draft'], noticeId: 'preview:draft' },
  'finished:clean': digestOf('finished:clean', { review: { ...REVIEWED, findings: [], filesRead: 14, filesChanged: 14, commands: [{ command: 'pnpm test --filter api', exitCode: 0 },
    { command: 'pnpm exec tsc --noEmit -p api', exitCode: 0 }] }, pull: facts({ number: 58, title: 'Add rate-limit headers', draft: false, mine: false, author: 'dev-sam' }) }),
  'finished:redis': digestOf('finished:redis', { report: 'Moved session storage to Redis and removed the in-memory store.', pull: facts({ number: 62, title: 'Move sessions to Redis',
    additions: 412, deletions: 198, files: 11, checks: [...Array.from({ length: 10 }, (_, index) => passing(`check ${index}`)),
      { name: 'test (node 20)', state: 'failing', url: 'https://ci.example.com/1' }, { name: 'lint', state: 'failing', url: 'https://ci.example.com/2' }] }) }),
};

export async function showViewPreview(name: 'landing' | 'clear' | 'decision' | 'all' | 'finished' | 'mywork' | 'home' | 'recap' | 'week' | 'growth' | 'medal' | 'upfront'
  | 'upfront-today' | 'upfront-approval' | 'upfront-moveup' | 'upfront-delivered' | 'upfront-stuck' | 'upfront-checks' | 'upfront-request'
  | 'upfront-work' | 'upfront-week' | 'upfront-aside' | 'upfront-ask' | 'upfront-queue' | 'upfront-reply' | 'upfront-history' | 'upfront-chore' | 'upfront-finished' | 'upfront-review'
  | 'ask-approval' | 'ask-reply' | 'ask-line' | 'ask-options' | 'ask-chat' | 'code-reply' | 'code-changes'
  | 'comment-list' | 'comment-open' | 'comment-talk' | 'comment-evidence' | 'comment-narrow' | 'comment-words' | 'comment-working' | 'thread-open' | 'thread-narrow'
  | 'share-note' | 'share-off' | 'share-sent' | 'share-narrow' | 'share-fresh' | 'share-thread' | 'share-comment' | 'dock' | 'updates' | 'upfront-caught'
  | 'upfront-changes'): Promise<void> {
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
  if (name === 'dock') {
    // Home's panel on Finished: a decision from this Mac, one from the phone that could not finish, and what the Assistant did.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const at = (ago: number) => new Date(Date.now() - ago).toISOString();
    const decided = (id: string, outcome: string, verdict: string, key: string, ago: number, more: Partial<HomeDecisionDto> = {}): HomeDecisionDto =>
      ({ id, card: `notice:${id}`, outcome, option: null, tone: 'success', verdict, key, options: [], chosen: null, source: 'MAC', failed: null, detail: null, at: at(ago), ...more });
    docked = true;
    pickPanelTab('finished');
    const view = mount(VIEW, 0, [], [], undefined, undefined, { assistantFinished: async () => ASSISTANT_DONE, homeDecisions: async () => [
      decided('d1', 'Merged', 'Push down aggregations over nested columns when every partition has statistics for the projected fields', '#31377', 25 * 60_000),
      decided('d2', 'Reply sent', 'Read the end of the table log in parallel', '#11245', 3_600_000, { source: 'PHONE' }),
      decided('d3', 'Approved', 'Check access before the query plan is shown', '#104', 2 * 3_600_000, { failed: 'The pull request is locked' }),
    ] });
    docked = false;
    preview = { dispose: () => { view.dispose(); pickPanelTab('mywork'); } };
    await new Promise(resolve => setTimeout(resolve, 500));
    return;
  }
  if (name === 'share-thread' || name === 'share-comment') {
    // Both agents in one talk: about a thread, with what the reviewer gets, or about a private comment.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const comments = name === 'share-comment' ? reviewComments('preview-share', { own: true }) : null;
    const desk = comments ?? threadOnHome(5981, { own: true });
    preview = desk;
    if (comments === null) {
      await until(() => buttonIn(desk.host, 'Talk it over') !== undefined, 'It can be opened');
      buttonIn(desk.host, 'Talk it over')?.click();
    }
    else {
      await until(() => comments.boxes().length === 5, 'The comments show');
      await comments.reply(1);
    }
    await until(() => askPeople(desk.host).some(person => person.textContent === 'Dev agent'), 'Both can be asked');
    pickAgent(desk.host, 'Dev agent');
    changeInput(askInput(desk.host), 'What happens to the ten others that wait for it?');
    enter(askInput(desk.host));
    await new Promise(resolve => setTimeout(resolve, 400));
    pickAgent(desk.host, 'Reviewer');
    await new Promise(resolve => setTimeout(resolve, 200));
    if (name === 'share-thread') shareNote(desk.host)?.click();
    changeInput(askInput(desk.host), 'Do you agree with that?');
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
    const thread = threadOnHome(name === 'thread-open' ? 5931 : 5941);
    preview = thread;
    if (name === 'thread-narrow') thread.host.style.maxWidth = '440px';
    await until(() => buttonIn(thread.host, 'Talk it over') !== undefined, 'The thread can be opened');
    buttonIn(thread.host, 'Talk it over')?.click();
    await until(() => thread.host.querySelector<HTMLButtonElement>('.comment-desk__starters > button')?.disabled === false, 'Its reviewer can be asked');
    changeInput(askInput(thread.host), 'ok, put that in my reply, and say I’ll add the test');
    enter(askInput(thread.host));
    await new Promise(resolve => setTimeout(resolve, 600));
    return;
  }

  if (name === 'comment-working') {
    // A question the reviewer is still on: its step under the talk and in the composer, which sits under the comment.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const comments = reviewComments(`preview-${name}`);
    preview = comments;
    // The screenshot window is hidden, so the steps would never be read.
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
    document.dispatchEvent(new Event('visibilitychange'));
    await until(() => comments.boxes().length === 5, 'The comments show');
    comments.control.working = true;
    await comments.reply(2);
    changeInput(askInput(comments.host), 'are you sure? isAtMost already checks the max row count');
    enter(askInput(comments.host));
    await new Promise(resolve => setTimeout(resolve, 2200));
    return;
  }
  if (name === 'comment-list' || name === 'comment-open' || name === 'comment-talk' || name === 'comment-evidence' || name === 'comment-narrow' || name === 'comment-words') {
    // A review's private comments: the boxes, and one in the composer with its evidence, an edit and a long private talk, or narrow.
    preview?.dispose();
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const comments = reviewComments(`preview-${name}`);
    preview = comments;
    if (name === 'comment-narrow') comments.host.style.maxWidth = '440px';
    await until(() => comments.boxes().length === 5, 'The comments show');
    if (name !== 'comment-list') await comments.reply(1);
    if (name === 'comment-evidence') await comments.more(1, 'Show evidence');
    if (name === 'comment-words') {
      comments.control.answer = 'How about this?\n\n```comment\ncan we drop it once `commit()` returns? a reader in between puts the old counts back\n```';
      changeInput(askInput(comments.host), 'ok, make it a short question, like I would write it');
      enter(askInput(comments.host));
      await new Promise(resolve => setTimeout(resolve, 200));
      await comments.edit(1);
      buttonIn(comments.comment(1), 'Better words')?.click();
    }
    if (name === 'comment-talk' || name === 'comment-narrow') {
      comments.control.reworded = 'Two writes at once can leave old row counts in the cache. Could we drop the entry after `commit()`?';
      for (const question of ['Are you sure this can happen when both writes go through the same coordinator?', 'ok, and what would you do about it?']) {
        changeInput(askInput(comments.host), question);
        enter(askInput(comments.host));
        await new Promise(resolve => setTimeout(resolve, 200));
      }
      await comments.edit(1);
      changeInput(comments.box(), 'Can we drop the cached entry after `commit()` returns? A reader that arrives in between puts the old row counts back.');
    }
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
  if (name === 'ask-approval' || name === 'ask-reply' || name === 'ask-line' || name === 'ask-options') {
    // Asking about a card: its conversation over the actions, beside what they send or allow; a line of it in the composer; or the options.
    await showViewPreview(name === 'ask-approval' ? 'upfront-approval' : name === 'ask-reply' ? 'upfront-reply' : 'upfront-checks');
    askBridge();
    if (name === 'ask-options') element<HTMLButtonElement>('.assistant-home [aria-label="Options"]', document, 'The composer has its options').click();
    else if (name === 'ask-line') {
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
  if (name === 'ask-chat') {
    // A conversation in place of the cards, with the Assistant's own drawing of it.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = createFixtureRoot('main');
    const base = window.bridge;
    const said = (id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
      id, conversationId: 'chat', at: new Date().toISOString(), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null });
    window.bridge = { ...base, getUserProfile: async () => null, listWorkspaces: async () => [], fetchAttentionPrs: async () => [], onPullRequestsSynced: () => () => {},
      listRunningTasks: async () => [], readNoticeDigests: digests({}), listAssistantConversations: async () => [], sendAssistantMessage: async () => 'u1',
      getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], rows: {}, items: [
        said('u1', 'USER', 'Which of my pull requests can merge today?'),
        said('a1', 'REPLY', 'Only **#112**. It has two approvals, its checks pass, and it has no conflicts.\n\n#118 could be next: two checks failed, and its task can fix them.'),
      ] }) } as unknown as Bridge;
    preview = { ...view, dispose: () => { view.dispose(); window.bridge = base; } };
    flushSync(() => view.root.render(<HomeWithAssistant notices={[]} />));
    await new Promise(resolve => setTimeout(resolve, 300));
    if (askAbout(view.host) !== null) element<HTMLButtonElement>('button.home-ask__about', view.host, 'The card can be left out').click();
    await new Promise(resolve => setTimeout(resolve, 100));
    changeInput(askInput(view.host), 'Which of my pull requests can merge today?');
    enter(askInput(view.host));
    await new Promise(resolve => setTimeout(resolve, 600));
    return;
  }
  if (name === 'upfront-review') {
    // Decide with a review at its head: the pull request it read, what is suggested, and its comments, the first open.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = createFixtureRoot('main');
    view.host.className = 'home-main';
    view.host.innerHTML = homeReview;
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    return;
  }
  if (name === 'upfront-finished') {
    // Finished with what the Assistant did on its own, Decide for me's answer opened to why and Wrong.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ question: false, done: ASSISTANT_DONE, finished: true });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    element<HTMLElement>('[aria-label="Done by the Assistant in the last 24 hours"] .upfront-list__row', view.host, 'Finished lists the Assistant’s work').click();
    await new Promise(resolve => setTimeout(resolve, 300));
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
    window.bridge = { ...base, findStoredReviewThreads: async () => asked } as unknown as Bridge;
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
      element<HTMLButtonElement>('.upfront-pick .rule-source', view.host, 'The card names its rule').click();
      await new Promise(resolve => setTimeout(resolve, 300));
    }
    return;
  }
  if (name === 'upfront-approval' || name === 'upfront-moveup' || name === 'upfront-delivered' || name === 'upfront-stuck' || name === 'upfront-checks' || name === 'upfront-request') {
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
          : name === 'upfront-moveup' ? { ...notice('rule:fix-checks', 'QUESTION', 'rule:fix-checks', 'Fix failed checks'), message: 'Agreed 12 of 12 times. Move it to Suggest?' }
            : name === 'upfront-stuck' ? { ...notice('stuck:preview', 'STUCK', 'task-stuck', 'Close files after a failed export'), message: 'This turn has shown nothing new for 18 minutes.' }
              : delivered], results: { [delivered.id]: digestOf(delivered.id, { report: delivered.message }) } });
    const { dispose } = view;
    preview = { dispose: () => { dispose(); window.bridge = base; } };
    await new Promise(resolve => setTimeout(resolve, 900));
    return;
  }
  if (name === 'upfront-work' || name === 'upfront-week') {
    // My work and Week with names as long as real ones.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ waiting: [QUEUE_MERGE, QUEUE_REVIEW], ...realLengthViews() });
    preview = view;
    await new Promise(resolve => setTimeout(resolve, 300));
    element<HTMLButtonElement>(`.upfront__tab.is-${name === 'upfront-work' ? 'work' : 'week'}`, view.host, 'The window has the tab').click();
    await new Promise(resolve => setTimeout(resolve, 400));
    return;
  }
  if (name === 'upfront-aside') {
    // Today while the first pick's review runs: the next pick leads, with Done, and the reviewed one waits as a line.
    document.body.style.margin = '0';
    document.body.style.background = 'var(--background)';
    const view = upFrontFixture({ question: false, items: [AGENDA.items[1], AGENDA.items[0]], running: [RUNNING] });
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
  const approvals = [{ ...NOTICES[0], expiresAt: soon(3) }, { ...notice('approval:a2', 'APPROVAL', 'task-7', 'Move sessions to Redis'), repository: 'acme/api', laneId: 'codex',
    expiresAt: soon(9) }, { ...notice('approval:a3', 'QUESTION', 'task-8', 'Rotate session keys'), repository: 'acme/api', expiresAt: soon(42) },
  { ...notice('stuck:turn-task-10:1', 'STUCK', 'task-10', 'Expose snapshot id in metadata'), message: 'Quiet 25 min · last: Running integration tests' },
  { ...notice('question:turn-task-11', 'QUESTION', 'task-11', 'Rename the retry setting'), message: '**Keep `max_retries` working for one more release?** Two callers still read it.' }];
  const prs = [
    mine(57, 'Add snapshot metrics', { requestedReviewers: ['sam-r'] }),
    mine(212, 'Route requests by client tags', { repo: 'acme/gateway', reviewDecision: 'CHANGES_REQUESTED' }),
    mine(44, 'Explain retention settings', { repo: 'acme/docs', ciStatus: 'FAILING', failingChecks: ['docs-build', 'links'] }),
    mine(59, 'Drop the old cache key', { reviewDecision: 'APPROVED', mergeable: true, mergeableState: 'clean', ciStatus: 'PASSING' }),
    mine(58, 'Update the install guide', { repo: 'acme/docs', draft: true }),
  ];
  const pending = [APPROVAL, CODEX_APPROVAL, QUESTION_APPROVAL];
  const work = { getUserProfile: async () => ({ login: 'you' }), fetchAttentionPrs: async () => prs, fetchAuthoredIssues: async () => [], readNoticeDigests: digests(PREVIEW_DIGESTS),
    getAgentReview: async () => FULL_REVIEW, getReviewDraft: async () => ({ body: '', items: [], reviewPublication: null }),
    readAgentPendingApprovals: async (taskId: string) => pending.filter(each => each.taskId === taskId) } as unknown as Partial<Bridge>;
  const results = [{ ...DRAFTED, id: 'preview:draft' }, previewed(FINISHED_REVIEW, 'preview:review'), { ...FAILED, id: 'preview:failed' }, previewed(CLEAN_REVIEW, 'finished:clean'), FAILING];
  // Clear is the landing with nothing waiting, and today's conversation to continue.
  const recap = name === 'recap' || name === 'week';
  const mounted = name === 'clear' ? mount(VIEW, 0, [], [], undefined, undefined,
    { listAssistantConversations: async () => [{ id: 'c-last', title: 'What needs my attention first?', updatedAt: new Date().toISOString(), running: false }] })
    : recap ? mount(VIEW, 0, [], [], undefined, undefined,
      { getRecap: async () => ({ day: name === 'recap' ? DAY_RECAP : null, week: name === 'week' ? WEEK_RECAP : null, thisWeek: null, stories: {} }) })
      : name === 'growth' || name === 'medal' ? mount(VIEW, 0, [], [], undefined, undefined, { getGrowth: async () => GROWTH, seeMedals: async () => GROWTH })
      : mount(VIEW, 0, [...approvals, ...results], [RUNNING], undefined, undefined, work);
  preview = mounted;
  if (name === 'medal') {
    mounted.dispose();
    const { root, dispose } = createFixtureRoot();
    flushSync(() => root.render(<MedalHome />));
    preview = { dispose };
  }
  else if (name === 'home') {
    mounted.dispose();
    const { root, dispose } = createFixtureRoot();
    // The work under the composer: the task at work as a line, opened to its steps; the requests behind it, answered or failed, fill the history.
    const ago = (ms: number) => new Date(Date.now() - ms).toISOString();
    const said = (id: string, kind: AssistantItemDto['kind'], text: string, ms: number, more: Partial<AssistantItemDto> = {}): AssistantItemDto =>
      ({ id, conversationId: '', at: ago(ms), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null, ...more });
    const startedTask = (id: string, turnId: string, ms: number) => said(`s-${id}`, 'RECEIPT', 'Started a task', ms, { receipt: { operation: 'START_TASK', outcome: 'DONE', detail: null,
      page: null, turnId, fix: null, words: null, target: { kind: 'TASK', workspaceId: 'ws1', repo: 'owner/repository', number: null, id, connectionId: null, cloudId: null } } });
    const talks: Record<string, AssistantItemDto[]> = {
      h1: [said('u', 'USER', '@repo-repository review #31377', 95_000), startedTask(RUNNING.id, 'turn-run-1', 92_000)],
      h2: [said('u', 'USER', 'Run the catalog tests on the snapshot change and push it to the PR branch', 312_000), startedTask('task-1', 'turn-task-1', 300_000)],
      h3: [said('u', 'USER', 'Check whether the CI checks on PR #11245 have passed', 900_000),
        said('a', 'REPLY', '1 failure, unrelated to the change. flink-1.18 IT timed out, which is known to be flaky on master; the other 41 checks passed.', 780_000)],
      h4: [said('u', 'USER', '/contribute @repo-repository bug', 1_500_000), said('f', 'FAILURE', 'The model is not ready. Check Settings → Models.', 1_440_000)],
    };
    window.bridge = { ...window.bridge,
      listAssistantConversations: async () => Object.entries(talks).map(([id, said]) => ({ id, title: said[0].text, updatedAt: said.at(-1)?.at ?? '', running: false })),
      getAssistantConversation: async (id: string) => ({ id, assessing: 0, model: null, running: false, waiting: [], items: talks[id] ?? [], rows: {} }),
      getAgentTask: async (id: string) => id === RUNNING.id ? { title: 'Review snapshot id', titleSource: 'AGENT', issueSource: null,
        pullRequest: { number: 31377, title: 'Expose snapshot id in metadata', state: 'open', draft: false } }
        : { title: 'Run catalog tests and push', titleSource: 'AGENT', issueSource: null, pullRequest: null },
      listRunningTasks: async () => [RUNNING, { ...RUNNING, id: 'task-1', kind: 'TASK', status: 'WAITING', pullRequestNumber: null }],
    } as unknown as Bridge;
    flushSync(() => root.render(<main className="home-main" style={{ padding: 28, maxWidth: 760 }}><div className="mw-home">
      <HomeComposer /><RunningLog /></div></main>));
    preview = { dispose };
    await new Promise(resolve => setTimeout(resolve, 600));
    document.querySelector<HTMLButtonElement>('.run-log__line')?.click();
    await new Promise(resolve => setTimeout(resolve, 200));
  }
  else mounted.render(true, name === 'landing' || name === 'clear' ? undefined : { view: recap ? 'all' : name });
  // The medal moment turns and sparkles; the picture waits for its card and medals to settle.
  if (name === 'medal') await new Promise(resolve => setTimeout(resolve, 700));
  await new Promise(resolve => setTimeout(resolve, 300));
  // Results shows its first walkthrough open, so the picture has its cards.
  if (name === 'finished') {
    document.querySelector<HTMLButtonElement>('.assistant-finding .assistant-fold-toggle')?.click();
    await new Promise(resolve => setTimeout(resolve, 100));
  }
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
