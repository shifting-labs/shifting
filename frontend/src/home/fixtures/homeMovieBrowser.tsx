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
import { flushSync } from 'react-dom';
import { controlClock, createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, controlTimers } from '../../fixtures/harness';
import { HOLD_MS } from '../hold';
import { AGENDA_CHANGED } from '../useTodayAgenda';
import { confirmStart, startItemFixture } from './startItem';
import '../../index.css';
import AppSidebar from '../../AppSidebar';
import HomePage from '../HomePage';
import TaskPills from '../../assistant/TaskPills';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { DigestRequest, ResultDigest } from '../../assistant/results';
import type { AppNotice } from '../../notices/contracts';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, EventReadDto, PullRequestDto, WaitingDto, WorkspaceDto } from '../../types';

// The website's Home animation. Up front brings what waits on the user one card at a time, people first: a reply to send, an agent's
// question and the user's own approved change. Each click waits five seconds with Undo, then runs. Once nothing waits, Today offers
// the day's next pick, and starting it puts its task under the composer.

const WS = 'ws1';
const REPO = 'example/harbor';
const WORKSPACE = {
  id: WS, name: REPO, selectedOwner: 'example', selectedRepo: 'harbor', monitoredOwner: 'example', monitoredRepo: 'harbor',
  hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, localRepositoryPath: '/managed/ws1/harbor',
  topology: 'DIRECT',
} as unknown as WorkspaceDto;
const target = (kind: AgendaTargetDto['kind'], extra: Partial<AgendaTargetDto>): AgendaTargetDto =>
  ({ kind, workspaceId: WS, repo: null, number: null, id: null, connectionId: null, cloudId: null, ...extra });
const pull = (number: number) => target('PULL', { repo: REPO, number });
const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
const pick = (fields: Pick<AgendaItemDto, 'ref' | 'reason' | 'action' | 'title' | 'why' | 'target'> & Partial<AgendaItemDto>): AgendaItemDto => ({
  at: null, workspaceId: WS, where: null, area: null, size: null, upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null,
  finish: null, ...fields,
});

/** sam's question in a mention, with the reply its read drafted. */
const MENTION: WaitingDto = { group: 'people', checks: 'passing', fixable: false, chore: false, item: pick({ ref: `pr:${REPO}#61`, reason: 'asked',
  action: 'reply', title: 'Cache tag lookups per connection', why: 'sam mentioned you', at: ago(26 * 60), target: pull(61) }) };
const MENTION_READ: EventReadDto = { subject: MENTION.item.ref, newest: ago(26 * 60), at: ago(26 * 60 - 1), needsYou: true,
  happening: 'sam asks whether the cache should be per connection.', why: 'sam asks you which way the cache should go.',
  intent: 'Caches tag lookups so a query stops reading the tag table for every split, which cuts metadata calls on large scans.',
  actions: [{ kind: 'REPLY', text: 'Per connection: a shared cache would leak tags across tenants.', thread: null }, { kind: 'OPEN', text: null, thread: null }] };
/** The user's own change, approved with its checks passing. */
const MERGE: WaitingDto = { group: 'work', checks: 'passing', fixable: false, chore: true, item: pick({ ref: `pr:${REPO}#55`, reason: 'unfinished',
  action: 'merge', title: 'Keep sessions signed in', why: 'Approved, and checks pass', at: ago(3 * 60), target: pull(55) }) };
/** An agent's question, which its task waits on. */
const QUESTION: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null, id: 'question:turn-retry',
  kind: 'QUESTION', taskId: 'task-retry', workspaceId: WS, turnId: 'turn-retry', reviewId: null, title: 'Rename the retry setting',
  pullRequest: `${REPO}#58`, pullRequestTitle: null, changes: null, message: 'Keep max_retries working for one more release?', repository: REPO,
  laneId: 'claude', occurredAt: ago(12) };
const KEEP = 'Keep it for one more release';
const DIGEST: ResultDigest = { noticeId: QUESTION.id, host: 'GitHub', pull: null, review: null, report: null, options: [KEEP, 'Remove it'], asked: null, answer: null };
const START = pick({ ref: 'work:w7', reason: 'unfinished', action: 'start', title: 'Paginate the audit log export', why: 'Next in Audit log',
  where: 'Audit log · 2/5', target: target('WORK', { id: 'w7' }) });
const REVIEW = pick({ ref: `pr:${REPO}#64`, reason: 'asked', action: 'review', title: 'Add a metadata cache', why: 'riley asked for your review',
  at: ago(2 * 24 * 60), target: pull(64), size: 'M' });
// The approved change as the merge reads it again before merging.
const DETAIL = { state: 'open', draft: false, viewerCanWrite: true, headSha: 'c0ffee1', baseRef: 'main', mergeableState: 'clean', checkRuns: [],
  recentActivity: [] };

const task = (id: string, title: string, status: RunningTask['status'], minutes: number, pullRequestNumber: number | null = null): RunningTask =>
  ({ id, workspaceId: WS, title, repository: REPO, kind: 'TASK', targetId: id, status, startedAt: ago(minutes), expiresAt: null, pullRequestNumber, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false });

// The agent's question arrives once the queue is on screen, so the person's ask stays first.
let notices: AppNotice[] = [];
let running: RunningTask[] = [task('task-webhook', 'Add retry backoff to the webhook client', 'RUNNING', 6),
  task('task-retry', 'Rename the retry setting', 'WAITING', 18, 58)];
let agenda: AgendaDto = { day: new Date().toLocaleDateString('en-CA'), generatedAt: ago(60), calendar: null, stepUp: null, lesson: null, lessons: {},
  stories: {}, reads: { [MENTION.item.ref]: MENTION_READ }, items: [START, REVIEW], waiting: [MENTION, MERGE] };
const without = (ref: string) => { agenda = { ...agenda, waiting: agenda.waiting?.filter(each => each.item.ref !== ref) }; };

/** Each pull request's stored row and what its last detail read kept, as the cards' chips and their hover cards read them. */
const STORED: Record<number, { title: string; author: string; additions: number; deletions: number; changedFiles: number; commits: number; body: string }> = {
  61: { title: MENTION.item.title, author: 'sam', additions: 84, deletions: 12, changedFiles: 4, commits: 3,
    body: 'Tag lookups read the tag table once for every split. This caches them, so a large scan asks for each tag once.\n\n'
      + 'Open question: one cache per connection, or one per server shared by all queries?' },
  58: { title: QUESTION.title, author: 'you', additions: 46, deletions: 31, changedFiles: 5, commits: 2,
    body: 'Renames `max_retries` to `retry.max-attempts` and reads the old name with a warning.' },
  55: { title: MERGE.item.title, author: 'you', additions: 120, deletions: 18, changedFiles: 6, commits: 4,
    body: 'Refreshes the session token before it expires, so a long review never signs the user out.' },
  64: { title: REVIEW.title, author: 'riley', additions: 210, deletions: 40, changedFiles: 9, commits: 5,
    body: 'Adds an in-memory cache for table metadata with a size bound and expiry on write.' },
};
const storedRow = (number: number): PullRequestDto | null => {
  const stored = STORED[number];
  return stored === undefined ? null : {
    id: number, repo: REPO, number, title: stored.title, author: stored.author, authorAvatarUrl: null, htmlUrl: `https://github.com/${REPO}/pull/${number}`,
    createdAt: ago(3 * 24 * 60), updatedAt: ago(60), origin: 'OTHER', labels: [], labelColors: null, draft: false, viewedAt: null, reviewedAt: null,
    handledAction: null, requestedReviewers: [], ciStatus: null, additions: stored.additions, deletions: stored.deletions, commentCount: 2, state: 'open',
    mergeable: true, mergeableState: 'clean', headPushedAt: null, headRef: null,
  };
};
const sent: string[] = [];
/** The words each start added to its task's brief, in the order the starts ran. */
const briefs: (string | undefined)[] = [];

window.bridge = new Proxy({
  getUserProfile: async () => null,
  getVoiceSettings: async () => ({ enabled: true, spoken: null, written: null }),
  ...startItemFixture(WS),
  listWorkspaces: async () => [WORKSPACE],
  fetchWorkspaceIssueAttention: async () => ({ snapshot: null, etag: null }),
  listAssistantConversations: async () => [],
  getAgendaToday: async () => agenda,
  readNoticeDigests: async (requests: DigestRequest[]) => requests.filter(request => request.noticeId === QUESTION.id).map(() => DIGEST),
  listRunningTasks: async () => running,
  homeDecisions: async () => [],
  saveDecisionEvents: async () => {},
  // The question's card opens on its activity, which reads the task's history.
  decisionTimeline: async () => [],
  readAgentHistory: async () => ({ events: [], firstSequence: null, lastSequence: null, beforeCursor: null, afterCursor: null, latestSequence: 0 }),
  recordHomeDecision: async () => {},
  assistantFinished: async () => [],
  commentPr: async (_repo: string, _number: number, text: string) => { sent.push(text); return {}; },
  gotItPick: async (ref: string) => without(ref),
  // The task takes the answer and works on; the app then drops its question.
  sendWordsToTask: async (taskId: string, text: string) => {
    sent.push(text);
    notices = notices.filter(each => each.taskId !== taskId);
    running = running.map(each => each.id === taskId ? { ...each, status: 'RUNNING' } : each);
    render();
    return { queued: false };
  },
  findStoredPullRequest: async (_repo: string, number: number) => storedRow(number),
  findStoredPullRequestDescription: async (_repo: string, number: number) => {
    const stored = STORED[number];
    return stored === undefined ? { body: null } : { body: stored.body, changedFiles: stored.changedFiles, commits: stored.commits };
  },
  refreshPullRequestDetailByRef: async () => {},
  fetchPullRequestDetailByRef: async () => DETAIL,
  fetchMergeMode: async () => ({ mergeQueue: false }),
  mergePr: async () => { sent.push('merge'); without(MERGE.item.ref); },
  startAgendaItem: async (ref: string, _choice: unknown, _update?: boolean, words?: string) => {
    sent.push(ref);
    briefs.push(words);
    agenda = { ...agenda, items: agenda.items.map(each => each.ref === ref ? { ...each, running: 'task-audit' } : each) };
    running = [task('task-audit', START.title, 'RUNNING', 0), ...running];
    // The running list reads again on focus, as when the window comes back.
    window.setTimeout(() => window.dispatchEvent(new Event('focus')), 0);
  },
}, {
  // Home reads more than the movie needs; the rest answers empty.
  get: (target, name: string) => (target as Record<string, unknown>)[name]
    ?? (name.startsWith('on') ? () => () => {} : /^(list|fetch)/.test(name) ? async () => [] : async () => null),
}) as unknown as typeof window.bridge;

const { host, root } = createFixtureRoot();

function render() {
  flushSync(() => root.render(
    <div className="browser-workspace is-web-rail-hidden">
      <div className="app-surfaces">
        <div className="app-shell">
          <AppSidebar onOpenRecent={() => {}} pane={{ width: 320, resizing: false, startResize: () => {} }} workspace={null} />
          <main className="app-content">
            <HomePage assistantChat notices={notices} onSelectRepo={() => {}} />
          </main>
        </div>
      </div>
      <div className="ask-dock"><TaskPills notices={notices} onActive={() => {}} /></div>
    </div>,
  ));
}

// A render that throws leaves Home empty; its error goes into the failure message.
const errors: string[] = [];
window.addEventListener('error', event => errors.push(event.message));
const wait = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
const until = async (done: () => boolean, what: string) => {
  for (const started = performance.now(); !done(); await wait(20)) {
    assert(performance.now() - started < 9000, `${what}: ${host.querySelector('.home-main')?.textContent?.slice(0, 1500)} ${errors.join(' | ')}`);
  }
};
const shown = () => host.querySelector('.upfront__body')?.textContent ?? '';
const upNext = () => host.querySelector('.upfront-next__title')?.textContent ?? null;
/** The seconds an action still waits, beside the tabs in Decide or in a pick's own card on Today. */
const waits = (seconds: number) => shown().includes(`acts in ${seconds}s`) || host.querySelector('.upfront__undo') !== null && host.querySelector('.upfront__note-left')?.textContent === `${seconds}s`;
const barNote = () => host.querySelector('.upfront__note-text')?.textContent ?? null;
const click = (label: string) => {
  const found = [...host.querySelectorAll<HTMLButtonElement>('.upfront__body button')].find(each => each.textContent?.startsWith(label));
  assert(found !== undefined, `Up front offers ${label}: ${shown()}`);
  found.click();
};

function taskField(label: string) {
  const field = [...host.querySelectorAll<HTMLSelectElement>('dialog label select')].find(select => select.parentElement?.textContent?.startsWith(label));
  assert(field, `Task dialog offers ${label}`);
  return field;
}

function choose(label: string, value: string) {
  const select = taskField(label);
  select.value = value;
  select.dispatchEvent(new Event('change', { bubbles: true }));
}

/** Drive each Undo window while the movie is paused at its five- and two-second frames. */
async function* home(): AsyncGenerator<number> {
  const clock = controlClock(Date.now());
  const holds = controlTimers(HOLD_MS);
  async function* act(label: string, after: () => boolean, what: string): AsyncGenerator<number> {
    const before = sent.length;
    click(label);
    if (label === 'Start') {
      await until(() => host.querySelector('dialog[open]') !== null, 'Start opens the task settings');
      assert(sent.length === before && !waits(5), 'Opening the dialog does not start a task or its Undo timer');
      await until(() => host.querySelector('dialog .sh-button--primary:enabled') !== null, 'Task defaults loaded');
      choose('Model', 'gpt-5.6-codex-mini');
      choose('Automation', 'REVIEW_FIX');
      await wait(20);
      await confirmStart(host);
    }
    await until(() => waits(5), `${label} waits with Undo`);
    yield 1000;
    clock.tick(HOLD_MS - 2000);
    await until(() => waits(2), `${label} counts down`);
    assert(sent.length === before, `${label} must still be undoable`);
    yield 700;
    clock.tick(2000);
    assert(holds.tick() > 0, `${label} scheduled its action`);
    await until(() => sent.length === before + 1 && after(), what);
  }
  try {
    yield* scenes(act);
    await undoTicketStart();
    clock.tick(HOLD_MS);
    holds.tick();
    assert(sent.length === 4, 'Undo prevents both ticket assignment and task creation');
    // Started again, the ticket's task gets the words the user added to its brief; Today's pick, with none, sent none.
    click('Start');
    await until(() => host.querySelector('dialog[open] select') !== null, 'The ticket starts once more');
    choose('Workspace', WS);
    await until(() => host.querySelector('dialog .sh-button--primary:enabled') !== null, 'The start is ready');
    await confirmStart(host);
    await until(() => waits(5), 'The start waits with Undo');
    clock.tick(HOLD_MS);
    assert(holds.tick() > 0, 'The start runs after its hold');
    await until(() => sent.length === 5, 'The ticket starts');
    assert(sent[4] === 'jira:cloud:7' && JSON.stringify(briefs) === JSON.stringify([undefined, 'Keep the filters per tab']) && briefs[0] === undefined,
      `Only the words typed for the brief go with a start: ${JSON.stringify(briefs)}`);
  } finally {
    holds.restore();
    clock.restore();
  }
}

/** The same flow on a Decide ticket with no workspace, after the last frame. */
async function undoTicketStart() {
  const ticket = pick({ ref: 'jira:cloud:7', action: 'start', reason: 'asked', title: 'Remember selected filters', why: 'Assigned to you in Jira',
    target: target('JIRA', { connectionId: 'site', cloudId: 'cloud', id: '7', workspaceId: null }), workspaceId: null });
  agenda = { ...agenda, waiting: [{ ...MENTION, item: ticket }] };
  window.bridge.listWorkspaces = async () => [WORKSPACE, { ...WORKSPACE, id: 'ws2', name: 'Other workspace' }];
  window.bridge.itemStartOptions = async ref => {
    assert(ref === ticket.ref, 'Decide requests settings for the right ticket');
    return { kind: 'JIRA', sourceId: 'JIRA:5:cloud:7', label: 'DEMO-7', workspaceId: null, revision: null, completionRule: 'MERGED_DELIVERY', closeRule: null };
  };
  window.dispatchEvent(new Event(AGENDA_CHANGED));
  await until(() => host.querySelector('.upfront__tab.is-decide')?.textContent?.includes('1') === true, 'The assigned ticket is in Decide');
  host.querySelector<HTMLButtonElement>('.upfront__tab.is-decide')?.click();
  await until(() => shown().includes(ticket.title), 'Decide shows the ticket');
  // Start takes words for the task's brief, kept through an Undo.
  const brief = host.querySelector<HTMLTextAreaElement>('.upfront-pick .answer-field textarea');
  assert(brief?.placeholder === 'Add to the brief (optional)', `Start takes words for the brief: ${brief?.placeholder}`);
  Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')?.set?.call(brief, 'Keep the filters per tab');
  brief.dispatchEvent(new Event('input', { bubbles: true }));
  click('Start');
  await until(() => host.querySelector('dialog[open] select') !== null, 'Start asks for a workspace before waiting');
  const picker = host.querySelector<HTMLSelectElement>('dialog select');
  assert(picker !== null && picker.value === '' && !waits(5), 'Starting is blocked until a workspace is picked');
  const ready = () => host.querySelector('dialog .sh-button--primary:enabled') !== null;
  choose('Workspace', WS);
  await until(ready, 'Saved workspace agent loaded');
  assert(taskField('Model').value === 'gpt-5.6-codex-mini' && taskField('Effort').value === 'medium'
    && taskField('Automation').value === 'REVIEW_FIX', 'A ticket reuses the model, effort and automation of the local start in its workspace');
  choose('Workspace', 'ws2');
  await until(() => ready() && taskField('Workspace').value === 'ws2' && taskField('Automation').value === 'DRAFT_PR', 'Switching workspace loads its own defaults');
  assert(taskField('Model').value === 'gpt-5.6-codex', 'The other workspace keeps its own default model');
  choose('Workspace', WS);
  await until(() => ready() && taskField('Automation').value === 'REVIEW_FIX', 'Switching back restores the last successful start');
  choose('Automation', 'CI_FIX');
  await wait(20);
  await confirmStart(host);
  await until(() => waits(5), 'The confirmed start can be undone');
  host.querySelector<HTMLButtonElement>('.upfront__undo')?.click();
  await until(() => !waits(5) && shown().includes(ticket.title), 'Undo keeps the card in Decide');
  click('Start');
  await until(() => host.querySelector('dialog[open] select') !== null, 'The ticket start can be reopened');
  choose('Workspace', WS);
  await until(ready, 'Reopened start is ready');
  assert(taskField('Automation').value === 'REVIEW_FIX', 'Undo leaves the previous automation unchanged');
  host.querySelector<HTMLButtonElement>('dialog .sh-confirm-dialog__actions button')?.click();
}

async function* scenes(act: (label: string, after: () => boolean, what: string) => AsyncGenerator<number>): AsyncGenerator<number> {
  document.body.style.margin = '0';
  render();
  await until(() => shown().includes(MENTION.item.title) && shown().includes('leak tags'), 'Decide shows sam’s question first, with the drafted reply');
  assert(host.querySelector('.home-summary p')?.textContent === MENTION_READ.intent, 'The card says what the change does and why');
  notices = [QUESTION];
  render();
  await until(() => upNext() === QUESTION.message, 'The agent’s question waits behind the person');
  assert(host.querySelector('.upfront-pick .decision-card__mark')?.getAttribute('aria-label') === 'Pull request'
    && host.querySelector('.upfront-pick .decision-card__facts > .item-state') !== null && host.querySelector('.upfront-pick .decision-card__mark .decision-card__yours') === null,
    'The head marks what the card is about, someone else’s pull request, and its facts lead with its state');
  yield 2800;

  // The Description fold under the reply opens in place to the pull request's description, as the last detail read stored it.
  const descriptionRow = () => [...host.querySelectorAll<HTMLButtonElement>('.upfront-pick .home-fold__row')].find(row => row.textContent?.startsWith('Description'));
  await until(() => descriptionRow() !== undefined, 'The card folds its pull request’s description under the reply');
  const fold = descriptionRow()?.closest<HTMLElement>('.home-fold');
  assert(fold != null && fold.querySelector('.home-fold__description') === null, 'A closed description draws nothing, so its links reach no host');
  descriptionRow()?.click();
  await until(() => fold.querySelector('.home-fold__description') !== null, 'It is drawn once it is opened');
  const described = fold.querySelector<HTMLElement>('.home-fold__description > .pr-card');
  assert(described?.textContent?.includes('caches them') === true, 'The opened fold shows the description');
  // Opening the fold brings the description's start into view, under the card's sticky head.
  await until(() => {
    const head = host.querySelector('.upfront-pick .decision-card__head')?.getBoundingClientRect();
    const bounds = described.getBoundingClientRect();
    return head !== undefined && bounds.top >= head.bottom - 1 && bounds.top < window.innerHeight;
  }, 'The opened description must start in view');
  const [card, body] = [described.getBoundingClientRect(), fold.querySelector<HTMLElement>('.home-fold__body')?.getBoundingClientRect()];
  assert(described.matches('article.pr-card.pr-description') && described.querySelector('.pr-card__header') !== null && body !== undefined
    && Math.abs(card.left - body.left) < 40 && card.width > body.width - 40,
    `The description is the card its own page draws, across the fold's width: ${card.left} ${card.width} in ${body?.left} ${body?.width}`);
  yield 2600;
  descriptionRow()?.click();

  yield* act('Send reply', () => upNext() === MERGE.item.title, 'The agent’s question comes next, the user’s own change after it');
  assert(sent[0] === MENTION_READ.actions[0].text, `The drafted reply is what was sent: ${sent[0]}`);
  yield 2400;

  yield* act('Send answer', () => upNext() === null && shown().includes(MERGE.item.why), 'The user’s own approved change comes last');
  assert(sent[1] === KEEP, `The task gets the chosen answer: ${sent[1]}`);
  yield 2200;

  yield* act('Merge', () => barNote() === 'Merge requested', 'The bar confirms the merge request');
  assert(sent[2] === 'merge', `The change merged: ${sent.join(', ')}`);
  yield 1800;
  host.querySelector<HTMLButtonElement>('.upfront__tab.is-today')?.click();
  await until(() => shown().includes(START.why), 'With nothing left to decide, Today offers the next pick');
  yield 2400;

  click('Start');
  await confirmStart(host);
  await until(() => waits(5), 'The pick waits on Today');
  host.querySelector<HTMLButtonElement>('.upfront__tab.is-work')?.click();
  await until(() => host.querySelector('.home-work') !== null && waits(5), 'Undo remains available on My work');
  host.querySelector<HTMLButtonElement>('.upfront__undo')?.click();
  await until(() => host.querySelector('.home-work') !== null && !waits(5), 'Undo cancels the pick without opening Decide');
  host.querySelector<HTMLButtonElement>('.upfront__tab.is-today')?.click();
  await until(() => shown().includes(START.why) && !waits(5), 'The cancelled pick is ready to start again');
  assert(sent.length === 3, 'The cancelled pick never started');

  // The movie's window is under 1800 px, where the tasks beside the bar fold into one count that names them.
  yield* act('Start', () => host.querySelector('.task-pill')?.getAttribute('title')?.includes(START.title) === true, 'The started work shows beside the bar');
  assert(sent[3] === START.ref, `Start started the pick: ${sent.join(', ')}`);
  yield 3200;
}

let movie: AsyncGenerator<number> | null = null;

/** Draws the next frame of the story and returns how long it holds, or null after the last one. */
export async function next(): Promise<number | null> {
  movie ??= home();
  const frame = await movie.next();
  return frame.done === true ? null : frame.value;
}
