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
import { flushSync } from 'react-dom';
import AssistantPage from '../AssistantPage';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { AgendaTargetDto, AssistantItemDto, AssistantReceiptDto, AssistantSummaryDto, AssistantViewDto, Bridge } from '../../types';
import { uploadLine } from '../../agents/pageBlocks';
import { assert, changeInput, element, runScenarios, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import '../../index.css';

const now = () => new Date().toISOString();
const daysAgoAtNoon = (days: number) => {
  const day = new Date();
  day.setDate(day.getDate() - days);
  day.setHours(12, 0, 0, 0);
  return day.toISOString();
};

const task = (id: string): AgendaTargetDto => ({ kind: 'TASK', workspaceId: 'w1', repo: 'acme/web', number: null, id, connectionId: null, cloudId: null });

function item(kind: AssistantItemDto['kind'], text: string, extra: Partial<AssistantItemDto> = {}): AssistantItemDto {
  return { id: crypto.randomUUID(), conversationId: 'c1', at: now(), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null, ...extra };
}

const started = (target: AgendaTargetDto, text: string): AssistantItemDto => {
  const receipt: AssistantReceiptDto = {
    operation: 'START_TASK', outcome: 'DONE', detail: 'acme/web · new worktree', target, page: null, turnId: null, fix: null, words: 'help to fix it',
  };
  return item('RECEIPT', text, { receipt });
};

const homeSlow = (): AssistantItemDto[] => [
  item('USER', 'I feel the home page loading is slow, what’s happening? The cards take a while to show up.'),
  item('REPLY', 'Home waits for three card lists, one after another, so the cards show after about 3 s. A task is now loading the lists together.'),
  started(task('t1'), 'Started “Speed up the Home page cards”'),
];

const SUMMARIES: AssistantSummaryDto[] = [
  { id: 'c1', title: 'Home page loads slowly', updatedAt: now(), running: false },
  { id: 'c2', title: 'Why did the nightly checks fail?', updatedAt: now(), running: true },
  { id: 'c3', title: 'Draft the 2.4 release notes', updatedAt: daysAgoAtNoon(1), running: false },
  { id: 'c4', title: 'Which reviews am I late on?', updatedAt: daysAgoAtNoon(6), running: false },
];

const running = (targetId: string, title: string, status: RunningTask['status']): RunningTask => ({
  id: `run-${targetId}`, workspaceId: 'w1', title, repository: 'acme/web', kind: 'TASK', targetId, status, startedAt: now(), expiresAt: null,
  pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
});

function mount(hash: string, { items = { c1: homeSlow() } as Record<string, AssistantItemDto[]>, tasks = [running('t1', 'Speed up the Home page cards', 'RUNNING')] } = {}) {
  window.location.hash = hash;
  const fixture = createFixtureRoot();
  // As tall as the app gives a page, so the reply box sits at the bottom.
  fixture.host.style.height = '100vh';
  const sent: { conversation: string; text: string; files?: { id: string; title: string }[] }[] = [];
  const bridge = {
    getAssistantConversation: async id => ({ id, model: 'Opus', running: false, waiting: [], items: items[id] ?? [], rows: {}, assessing: 0 }) satisfies AssistantViewDto,
    listAssistantConversations: async () => SUMMARIES,
    sendAssistantMessage: async (conversation, text, _visible, _onScreen, _key, _shared, _ask, _intent, _target, files) => {
      sent.push({ conversation, text, files });
      items[conversation] = [...items[conversation] ?? [], item('USER', text, { conversationId: conversation })];
      return { itemId: 'u1' };
    },
    stopAssistant: async () => {},
    retryAssistant: async () => ({ itemId: 'u1' }),
    listRunningTasks: async () => tasks,
    pickAgentDraftAttachments: async () => ({ images: [], text: uploadLine('Q3 crash.log', { path: '.shifting-pages/Q3-crash.log', bytes: 12 * 1024 }), pageIds: ['log-1'] }),
    discardPageTextDrafts: async () => {},
    openAppNotice: async () => {},
    removeAppNotice: async () => {},
  } satisfies Partial<Bridge>;
  // The reply box's dictation reads the voice settings as it mounts, and the button under it the model.
  window.bridge = { ...composerReads, ...bridge, getVoiceSettings: async () => ({ enabled: false, spoken: null, written: null }), onVoiceChanged: () => () => {} } as unknown as Bridge;
  flushSync(() => fixture.root.render(<AssistantPage notices={[]} chatEnabled />));
  return { sent, dispose: fixture.dispose };
}

const pageText = () => document.querySelector('.assistant-page')?.textContent ?? '';
const rows = () => [...document.querySelectorAll<HTMLAnchorElement>('a.assistant-page__row')];

async function readsAConversationWhole() {
  const view = mount('#/assistant/c1');
  try {
    await until(() => document.querySelector('.assistant-page__title')?.textContent === 'Home page loads slowly', 'The page is titled by the conversation');
    await until(() => pageText().includes('The cards take a while to show up.') && pageText().includes('Home waits for three card lists'), 'The words and the answer read in the page');
    assert(document.querySelector('.assistant-page .assistant-zoom__turn') !== null, 'The Assistant’s turn stands beside its sparkle tile');
    assert(pageText().includes('Started “Speed up the Home page cards”'), 'The receipt for the task it started shows');
    const side = element('aside[aria-label="Started here"]');
    await until(() => side.textContent?.includes('Speed up the Home page cards') === true && side.textContent.includes('Working · acme/web'),
      `Started here lists the task and where it stands: ${side.textContent}`);
    assert(element('a.assistant-page__link').getAttribute('href') === '#/assistant', 'All conversations links to the list');
  }
  finally { view.dispose(); }
}

async function repliesInThatConversation() {
  const view = mount('#/assistant/c1');
  try {
    await until(() => document.querySelector('textarea[aria-label="Reply to the Assistant"]') !== null, 'The reply box shows');
    const box = element<HTMLTextAreaElement>('textarea[aria-label="Reply to the Assistant"]');
    changeInput(box, 'Do the same for Week.');
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await until(() => view.sent.length === 1, 'Enter sends the reply');
    assert(view.sent[0].conversation === 'c1' && view.sent[0].text === 'Do the same for Week.', `The reply goes to this conversation: ${JSON.stringify(view.sent)}`);
    await until(() => box.value === '', 'The box empties once the reply is taken');
    await until(() => pageText().includes('Do the same for Week.'), 'The reply shows in the page');

    element<HTMLButtonElement>('.agt-compose__add [aria-label="Add files or photos"]').click();
    await until(() => document.querySelector('.agt-compose__box .ctx-chip')?.textContent === 'Q3 crash.log12 KB', 'A file added shows over the words');
    changeInput(box, 'This is its log.');
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await until(() => view.sent.length === 2 && document.querySelector('.agt-compose__box .ctx-chip') === null, 'It goes with them');
    assert(JSON.stringify(view.sent[1].files) === JSON.stringify([{ id: 'log-1', title: 'Q3 crash.log' }]), `By its id: ${JSON.stringify(view.sent[1])}`);
  }
  finally { view.dispose(); }
}

async function listsConversationsByDay() {
  const view = mount('#/assistant');
  try {
    await until(() => [...document.querySelectorAll('.assistant-page__day')].map(each => each.textContent).join() === 'Today,Yesterday,Earlier',
      'Conversations stand under Today, Yesterday and Earlier');
    assert(rows().length === 4, `Every conversation is a row: ${rows().length}`);
    assert(rows().find(row => row.textContent?.includes('Why did the nightly checks fail?'))?.textContent?.includes('Running') === true,
      'A conversation still answering says Running');
    changeInput(element<HTMLInputElement>('input[aria-label="Search conversations"]'), 'release');
    await until(() => rows().length === 1 && rows()[0].textContent?.includes('Draft the 2.4 release notes') === true, 'Search keeps the titles that match');
    const search = element<HTMLInputElement>('input[aria-label="Search conversations"]');
    changeInput(search, 'missing title');
    await until(() => document.querySelector('.assistant-page__first button') !== null, 'A failed search can be cleared');
    element<HTMLButtonElement>('.assistant-page__first button').click();
    await until(() => rows().length === 4 && search.value === '', 'Clear search restores every conversation');
    changeInput(search, 'release');
    await until(() => rows().length === 1, 'Filtering again finds the release');
    rows()[0].click();
    await until(() => window.location.hash === '#/assistant/c3', 'A row opens its conversation');
    await until(() => document.querySelector('.assistant-page__title')?.textContent === 'Draft the 2.4 release notes', 'The page shows that conversation');
  }
  finally { view.dispose(); }
}

async function startsANewConversation() {
  const view = mount('#/assistant/c1');
  try {
    await until(() => pageText().includes('Home waits'), 'The conversation shows');
    element('.assistant-page').dispatchEvent(new KeyboardEvent('keydown', { key: 'n', metaKey: true, bubbles: true, cancelable: true }));
    await until(() => /^#\/assistant\/[0-9a-f-]{36}$/.test(window.location.hash), `⌘N opens a new conversation: ${window.location.hash}`);
    await until(() => pageText().includes('Ask a question or describe a task.'), 'A new conversation starts empty');
    assert(element('.assistant-page__title').textContent === 'New conversation', 'It is called New conversation until its first words');
  }
  finally { view.dispose(); }
}

export const run = () => runScenarios([
  ['A conversation reads whole as a page, with the tasks it started beside it', readsAConversationWhole],
  ['A reply on the page goes to that conversation', repliesInThatConversation],
  ['The list groups conversations by day, searches titles and opens one', listsConversationsByDay],
  ['⌘N starts a new conversation', startsANewConversation],
]);

let preview: (() => void) | null = null;

/** Leaves one state on screen for a screenshot, in the app's dark or light theme. */
export async function showPreview(name: 'page' | 'list', theme: 'green-dark' | 'green-light'): Promise<void> {
  preview?.();
  document.documentElement.dataset.theme = theme;
  const items = {
    c1: [
      ...homeSlow(),
      item('USER', 'Do the same for Week.'),
      item('REPLY', 'Started it. Week uses the same loader, so the brief reuses this change.'),
      started(task('t2'), 'Started “Make Week load lists together”'),
    ],
  };
  const tasks = [running('t2', 'Make Week load lists together', 'RUNNING')];
  const view = mount(name === 'page' ? '#/assistant/c1' : '#/assistant', { items, tasks });
  preview = view.dispose;
  await until(() => name === 'page' ? pageText().includes('Make Week load lists together') && pageText().includes('Working') : rows().length === 4, 'The preview is drawn');
}
