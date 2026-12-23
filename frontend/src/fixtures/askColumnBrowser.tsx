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
import InAppBrowser from '../InAppBrowser';
import { ZOOM_REFERENCE, type ZoomedReference } from '../githubReference';
import { AskTicket, askTicket } from '../jira/askTicket';
import { jiraConnection, jiraIssue } from '../jira/fixtures/jira';
import type { AssistantAskDto, AssistantItemDto, AssistantLogLineDto, AssistantSummaryDto, AssistantViewDto, Bridge, InAppBrowserTab, ModelSettingsDto, WebPageRead } from '../types';
import { assert, button, changeInput, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';

const tab = (id: string, url: string, title: string, extra: Partial<InAppBrowserTab> = {}): InAppBrowserTab => ({
  id, url, title, name: null, favicon: null, pinned: false, canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false,
  spaceId: 'default', type: 'plain', history: false, zoom: 1, ...extra,
});
const DOCS = tab('docs', 'https://docs.example.com/guides/release-checklist', 'Release checklist');
const CI = tab('ci', 'https://ci.example.com/job/nightly', 'Nightly build');
const SSO = tab('sso', 'https://sso.example.com/login', 'Sign in · Example SSO');
const QUOTE = 'Tag the release only after the nightly build passes.';
/** What is selected on the page. */
let selection = QUOTE;
const PR = { kind: 'PULL' as const, workspaceId: 'w1', repo: 'owner/repo', number: 123, id: 'p1', connectionId: null, cloudId: null };

function item(kind: AssistantItemDto['kind'], text: string, extra: Partial<AssistantItemDto> = {}): AssistantItemDto {
  return { id: crypto.randomUUID(), conversationId: '', at: new Date().toISOString(), kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null,
    report: null, ...extra };
}

function mount({ front = DOCS, assistantOn = true, ready = true, summaries = [] as AssistantSummaryDto[] } = {}) {
  const fixture = createFixtureRoot();
  let mounted = false;
  let bounds: { width: number } | undefined;
  let askRequested: (ask: { tabId: string; quote: string; link: string | null; toggle?: boolean }) => void = () => {};
  const reads: [string, boolean][] = [];
  const sent: { conversation: string; text: string; ask?: AssistantAskDto }[] = [];
  const actions: string[] = [];
  let view: AssistantViewDto = { id: '', model: null, running: false, waiting: [], items: [], rows: {}, assessing: 0, steps: [], readsPages: false };
  const tabs = [front, CI, SSO];
  const settings = {
    agents: [{ type: 'BROWSER', explicit: false, configId: 'claude', label: 'Claude', model: 'sonnet', modelLabel: 'Sonnet' }],
    providers: [{ id: 'claude', label: 'Claude', readiness: ready ? 'READY' : 'AUTHENTICATION_REQUIRED' }], apiKeys: [], keyProviders: [],
  } as unknown as ModelSettingsDto;
  const bridge = {
    mountInAppBrowser: async (_id, value) => { bounds = value; mounted = true; },
    setInAppBrowserBounds: async (_id, value) => { bounds = value; },
    unmountInAppBrowser: async () => { mounted = false; },
    captureInAppPage: async () => 'data:image/gif;base64,R0lGODlhAQABAAAAACw=',
    getWebDownloads: async () => [],
    onWebDownloads: () => () => {},
    onInAppBrowserFind: () => () => {},
    onInAppBrowserFill: () => () => {}, onInAppBrowserBookmark: () => () => {}, setInAppBrowserAppFocus: async () => {},
    onInAppBrowserAsk: listener => { askRequested = listener; return () => { askRequested = () => {}; }; },
    onInAppBrowserAttach: () => () => {},
    onFindResult: () => () => {}, stopFindInPage: async () => {},
    getPageSelection: async () => selection,
    getRecentWebPages: async () => [],
    listBookmarks: async () => ({ items: [], lastFolder: null }),
    getModelSettings: async () => settings,
    readInAppPage: async (id, withText) => {
      reads.push([id, withText]);
      const page = tabs.find(each => each.id === id) ?? front;
      const read: WebPageRead = withText ? { url: page.url, title: page.title, read: 'WHOLE', text: `${page.title} text` } : { url: page.url, title: page.title, read: 'LEFT_OUT' };
      return read;
    },
    getAssistantConversation: async id => ({ ...view, id }),
    listAssistantConversations: async () => summaries,
    sendAssistantMessage: async (conversation, text, _visible, _onScreen, _key, _shared, ask) => {
      sent.push({ conversation, text, ask });
      const saved = ask?.jira ? { ...ask, jira: { ...ask.jira, issueId: jiraIssue.id, key: jiraIssue.key } } : ask;
      const user = item('USER', text, { ask: saved ?? null, id: `u${sent.length}` });
      view = { ...view, id: conversation, running: true, steps: ['Read this page'], items: [...view.items, user] };
      return { itemId: user.id };
    },
    stopAssistant: async () => { actions.push('stop'); },
    retryAssistant: async () => { actions.push('retry'); return { itemId: 'u1' }; },
  } satisfies Partial<Bridge>;
  window.bridge = bridge as unknown as Bridge;
  window.localStorage.setItem('shifting.browser-display-mode', 'fullscreen');
  const render = (page = front) => flushSync(() => fixture.root.render(<AskTicket value={askTicket(page, [jiraConnection])}>
    <InAppBrowser tab={page} tabs={tabs} spaces={[{ id: 'default', name: 'Work' }]}
      railPeek={false} beside={false} besideFits onBeside={() => {}} error={null} onError={message => { if (message !== null) throw new Error(message); }} onBack={() => actions.push('back')} assistantOn={assistantOn}
      onStartTask={draft => actions.push(`task ${draft}`)} />
  </AskTicket>));
  render();
  return {
    reads, sent, actions, render, dispose: fixture.dispose,
    mounted: () => mounted,
    width: () => bounds?.width ?? 0,
    ask: (ask: { tabId: string; quote: string; link: string | null; toggle?: boolean }) => askRequested(ask),
    log: (log: AssistantLogLineDto[]) => { view = { ...view, log }; },
    answer: (reply: AssistantItemDto) => { view = { ...view, running: false, steps: [], log: [], items: [...view.items, reply] }; },
  };
}

const column = () => document.querySelector<HTMLElement>('aside[aria-label="Ask about this page"]');
const question = () => element<HTMLTextAreaElement>('[aria-label="Your question"]');
const press = (target: EventTarget, key: string, init: KeyboardEventInit = {}) =>
  target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init }));

async function opensBesideTheLivePage() {
  window.localStorage.removeItem('shifting.browser.askIntroduced');
  window.localStorage.removeItem('shifting.browser.askWidth');
  const browser = mount();
  try {
    await until(() => browser.mounted() && browser.width() > 0, 'The page shows');
    const full = browser.width();
    button('Ask about this page').click();
    await until(() => column() !== null, 'Ask opens');
    await until(() => browser.width() > 0 && browser.width() <= full - 400, 'The page narrows beside Ask and stays live');
    assert(browser.mounted() && document.querySelector('.inapp-browser__frozen') === null, 'No picture stands in for the page');
    await until(() => document.querySelector('.ask-quote')?.textContent?.includes(QUOTE) === true, 'The selected text waits above the question');
    await until(() => document.querySelector('[aria-label="Model and effort for web pages"]') !== null, 'The model that answers is under the question');
    assert(document.body.textContent?.includes('What Ask sends') === true, 'The first use says what Ask sends');
    button('Got it').click();
    await settle();
    assert(window.localStorage.getItem('shifting.browser.askIntroduced') === '1' && !document.body.textContent?.includes('What Ask sends'), 'Got it is remembered');
    assert(!button('Explain the selected text').disabled, 'With text selected it can be explained');
    assert(getComputedStyle(button('Explain the selected text')).borderTopWidth === '0px', 'The column’s own styles are read');
    // The handle's arrows size the column, which the page gives way to.
    const handle = element('[aria-label="Resize Ask"]');
    const before = browser.width();
    press(handle, 'ArrowLeft');
    await until(() => browser.width() === before - 10, 'The left arrow widens Ask by 10 px');
    assert(window.localStorage.getItem('shifting.browser.askWidth') === '410', 'The width is kept');
    press(window, 'A', { code: 'KeyA', metaKey: true, shiftKey: true });
    await until(() => column() === null && browser.width() === full, '⇧⌘A closes Ask and the page gets its width back');
    browser.ask({ tabId: DOCS.id, quote: '', link: null, toggle: true });
    await until(() => column() !== null, 'A ⇧⌘A pressed in the page opens it again');
  }
  finally { browser.dispose(); }
}

async function asksAboutPages() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const browser = mount();
  try {
    button('Ask about this page').click();
    await until(() => document.querySelector('.ctx-chip')?.textContent?.includes('This page') === true, 'This page is a chip in the question');
    changeInput(question(), 'Can we tag today? @nig');
    await until(() => document.querySelector('[role="dialog"][aria-label="Add pages"]') !== null, '@ opens the page picker');
    const rows = () => [...document.querySelectorAll<HTMLButtonElement>('[role="option"]')];
    assert(rows().length === 1 && rows()[0].textContent?.includes('Nightly build') === true, 'The picker filters by what follows @');
    press(question(), 'Enter');
    await until(() => [...document.querySelectorAll('.ctx-chip')].some(chip => chip.textContent?.includes('Nightly build')), 'Enter adds the page as a chip');
    assert(question().value === 'Can we tag today? ', `The @ and its words leave the question: ${question().value}`);
    button('Add pages').click();
    await until(() => rows().length === 2, 'Add pages lists the other open pages');
    assert(rows().find(row => row.textContent?.includes('Sign in'))?.disabled === true, 'A sign-in page can\'t be added');
    press(question(), 'Escape');
    await until(() => document.querySelector('[aria-label="Add pages"][role="dialog"]') === null, 'Esc closes the picker');
    assert(!browser.actions.includes('back'), 'Esc in the picker stays in the browser');
    changeInput(question(), 'Can we tag today?');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 1, 'Enter sends the question');
    const [{ text, ask }] = browser.sent;
    assert(text === 'Can we tag today?', text);
    assert(JSON.stringify(browser.reads) === JSON.stringify([[DOCS.id, true], [CI.id, true]]), `Both pages are read when sent: ${JSON.stringify(browser.reads)}`);
    assert(ask?.pages.map(each => each.url).join(' ') === `${DOCS.url} ${CI.url}` && ask.quote === QUOTE, `The question carries its pages and quote: ${JSON.stringify(ask)}`);
    await until(() => document.querySelector('.ask-quote') === null && question().value === '', 'Sending clears the question and the quote');
    assert([...document.querySelectorAll('.ctx-chip')].length === 2, 'The chips stay for a follow-up');
    await until(() => document.querySelector('.ask-steps')?.textContent?.includes('Thinking') === true && document.body.textContent?.includes('Read this page') === true, 'The reply shows what it reads');
    assert(document.querySelector('.ask-log') === null, 'With nothing to show yet there is no log');
    browser.log([{ kind: 'CALLED', text: 'assistant_context kind=lookup ref=pr:owner/repo#123' }, ...Array.from({ length: 12 }, (_, index) => ({ kind: 'CALLED' as const, text: `call ${index}` })),
      { kind: 'WRITING', text: 'Yes, after #123' }]);
    await until(() => document.querySelector('.ask-log')?.textContent?.includes('ref=pr:owner/repo#123') === true, 'The log shows each call with what it was given');
    assert(document.querySelector('.ask-steps')?.textContent?.includes('Writing the answer') === true, 'Once words come, it is writing');
    const log = element('.ask-log').getBoundingClientRect();
    const newest = element('.ask-log__line:last-child').getBoundingClientRect();
    assert(log.height <= 124 && newest.bottom <= log.bottom && newest.top >= log.top, `The log stays small, on its newest line: ${log.height}`);
    button('Stop this reply').click();
    await until(() => browser.actions.includes('stop'), 'Stop stops the reply');
    browser.answer(item('REPLY', 'Yes, after [#123](pr:owner/repo#123) merges.', { targets: { 'pr:owner/repo#123': PR }, read: 'Read 2 pages · Checked owner/repo#123' }));
    await until(() => document.querySelector('.ask-read')?.textContent === 'Read 2 pages · Checked owner/repo#123', 'The answer says what it read');
    assert(button('Open owner/repo#123') !== null, 'An answer naming a pull request opens it');
    button('Start a task with this').click();
    const draft = browser.actions.find(action => action.startsWith('task '));
    assert(draft === `task Can we tag today?\n\nYes, after [#123](pr:owner/repo#123) merges.\n\nPage: ${DOCS.url}`, `The task starts with the question, answer and page: ${draft}`);
  }
  finally { browser.dispose(); }
}

async function asksAboutJira() {
  const front = tab('ticket', jiraIssue.url, jiraIssue.title);
  const browser = mount({ front });
  const opened: ZoomedReference[] = [];
  const open = (event: Event) => opened.push((event as CustomEvent<ZoomedReference>).detail);
  window.addEventListener(ZOOM_REFERENCE, open);
  try {
    button('Ask about this page').click();
    await until(() => document.querySelector('[aria-label="Remove Jira context"]') !== null, 'A ticket on the connected site adds Jira');
    assert(document.querySelector('.ask-foot')?.textContent?.includes('alex@example.com'), 'The chip shows which connected account will read it');
    button('Remove Jira context').click(); await settle();
    changeInput(question(), 'What does the page say?'); press(question(), 'Enter');
    await until(() => browser.sent.length === 1 && question().value === '', 'The ordinary page question goes');
    assert(!browser.sent[0].ask?.jira && browser.sent[0].ask?.pages[0].read === 'WHOLE', 'Removing Jira keeps the page');
    button(`Add Jira ${jiraIssue.key}`).click(); await settle();
    changeInput(question(), 'Check all the replies'); press(question(), 'Enter');
    await until(() => browser.sent.length === 2 && question().value === '', 'The ticket question goes');
    assert(document.querySelector('.ask-qchips [title="The connected Jira ticket was available to Ask"]')?.textContent === jiraIssue.key,
      'The saved question names the verified ticket');
    assert(JSON.stringify(browser.sent[1].ask?.jira) === JSON.stringify({ connectionId: jiraConnection.id, cloudId: jiraIssue.cloudId }),
      'Only the connected site is sent for resolution');
    button('Remove this page').click(); await settle();
    changeInput(question(), 'Which address?'); press(question(), 'Enter');
    await until(() => browser.sent.length === 3, 'An address-only follow-up is queued');
    assert(!browser.sent[2].ask?.jira && browser.sent[2].ask?.pages[0].read === 'LEFT_OUT', 'Address-only excludes Jira');
    browser.answer(item('REPLY', 'See another ticket instead.', { id: 'reply', questionId: 'u2' }));
    browser.render({ ...front, url: jiraIssue.url + '0' });
    const label = `Start task for ${jiraIssue.key}`;
    await until(() => document.querySelector('.ask-acts')?.textContent?.includes(label) === true, 'The answer names its original ticket');
    button(label).click();
    const [target] = opened;
    assert(target?.kind === 'jira' && target.start && !target.send && !target.draft && target.issueId === jiraIssue.id
      && target.connectionId === jiraConnection.id && target.cloudId === jiraIssue.cloudId, 'Only the verified ticket opens its normal launch flow');
    assert(target.browserNotes?.questionId === 'u2' && target.browserNotes.replyId === 'reply'
      && target.browserNotes.conversationId === browser.sent[1].conversation, 'A later question and navigation cannot replace the answered question');
  }
  finally { window.removeEventListener(ZOOM_REFERENCE, open); browser.dispose(); }
}

async function leavesThePageOut() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const browser = mount();
  try {
    button('Ask about this page').click();
    await until(() => document.querySelector('.ctx-chip') !== null, 'Ask opens');
    button('Remove this page').click();
    await until(() => document.querySelector('.ask-note')?.textContent?.includes('Only this page’s address goes.') === true, 'Without This page, only the address goes');
    changeInput(question(), 'What does it say about rollbacks?');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 1, 'The question goes');
    assert(JSON.stringify(browser.reads) === JSON.stringify([[DOCS.id, false]]), `The page is not read: ${JSON.stringify(browser.reads)}`);
    button('Add page text').click();
    await until(() => document.querySelector('.ask-note') === null, 'Add page text brings This page back');
  }
  finally { browser.dispose(); }
  const blank = mount({ front: tab('new', '', 'New page') });
  try {
    button('Ask about this page').click();
    await until(() => column() !== null, 'Ask opens on a New page');
    const summarize = [...document.querySelectorAll<HTMLButtonElement>('.ask-starter')].find(starter => starter.textContent?.startsWith('Summarize this page'));
    assert(document.querySelector('.ctx-chip') === null && summarize?.disabled === true, 'With no page there is nothing to summarize');
    assert(document.body.textContent?.includes('Open a web page first') === true, 'It says why');
  }
  finally { blank.dispose(); }
  for (const [front, note] of [[SSO, 'Sign-in pages are never read'], [tab('pdf', 'https://docs.example.com/notes.pdf', 'notes.pdf'), 'can’t read the text of a PDF'],
    [{ ...CI, error: 'Unable to load this page' }, 'didn’t load']] as const) {
    const other = mount({ front });
    try {
      button('Ask about this page').click();
      await until(() => document.querySelector('.ask-note')?.textContent?.includes(note) === true, `A page that can't be read says so: ${note}`);
    }
    finally { other.dispose(); }
  }
}

async function takesThePageAreaWhenNarrow() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  // The rail's width leaves the browser 700 px, too narrow for the page's 480 and Ask's 360.
  document.documentElement.style.setProperty('--browser-rail-width', `${window.innerWidth - 700}px`);
  const browser = mount();
  try {
    await until(() => browser.mounted(), 'The page shows');
    button('Ask about this page').click();
    await until(() => column()?.classList.contains('is-takeover') === true && !browser.mounted(), 'Ask takes the page area and the page comes off');
    button('Back to page').click();
    await until(() => column() === null && browser.mounted(), 'Back to page closes Ask and shows the page');
  }
  finally {
    browser.dispose();
    document.documentElement.style.removeProperty('--browser-rail-width');
  }
}

const openAsk = async () => {
  button('Ask about this page').click();
  await until(() => column() !== null, 'Ask opens');
  await settle();
};
const closeAsk = async () => {
  button('Close Ask').click();
  await until(() => column() === null, 'Ask closes');
};
const quoted = () => document.querySelector('.ask-quote')?.textContent ?? '';
const chips = () => [...document.querySelectorAll('.ctx-chip')].map(chip => chip.textContent ?? '');
const pickPage = async (title: string) => {
  button('Add pages').click();
  await until(() => document.querySelector('[role="option"]') !== null, 'Add pages lists the open pages');
  [...document.querySelectorAll<HTMLButtonElement>('[role="option"]')].find(row => row.textContent?.includes(title))?.click();
  await until(() => chips().some(chip => chip.includes(title)), `${title} is added`);
};

async function keepsAHalfWrittenQuestion() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  selection = '';
  let browser = mount();
  try {
    await openAsk();
    button('Remove this page').click();
    await pickPage('Nightly build');
    changeInput(question(), 'Is the build');
    await settle();
    await closeAsk();
    await openAsk();
    assert(question().value === 'Is the build' && chips().length === 1 && chips()[0].includes('Nightly build'),
      `Closing Ask keeps the words, the added page and what was left out: ${question().value} · ${chips().join()}`);
    // Esc leaves the browser, which takes the whole page away.
    press(question(), 'Escape');
    assert(browser.actions.includes('back'), 'Esc leaves the browser');
    browser.dispose();
    browser = mount();
    await openAsk();
    assert(question().value === 'Is the build', 'Leaving the browser keeps the words too');
    changeInput(question(), 'Is the build green?');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 1 && question().value === '', 'The question goes');
    await closeAsk();
    await openAsk();
    assert(question().value === '' && chips().length === 1 && chips()[0].includes('This page'), 'Once sent, Ask opens fresh');
    changeInput(question(), 'Fix the release');
    button('Start a task').click();
    await closeAsk();
    await openAsk();
    assert(question().value === '', 'Words handed to a task do not come back');
  }
  finally { selection = QUOTE; browser.dispose(); }
}

async function quotesWhatIsSelectedNow() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const browser = mount();
  const pointAtAsk = async () => {
    column()?.dispatchEvent(new MouseEvent('mouseover', { bubbles: true, relatedTarget: document.body }));
    await settle();
  };
  try {
    await openAsk();
    await until(() => quoted().includes(QUOTE), 'The selection is quoted');
    button('Remove the selected text').click();
    await pointAtAsk();
    assert(quoted() === '', 'Text taken off stays off while it is still selected');
    selection = 'Announce it on Monday.';
    await pointAtAsk();
    assert(quoted() === selection, `Text selected while Ask is open is quoted: ${quoted()}`);
    changeInput(question(), 'Why Monday?');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 1, 'The question goes');
    assert(browser.sent[0].ask?.quote === selection, 'It goes with the text selected last');
    await until(() => question().value === '', 'The question clears');
    await pointAtAsk();
    assert(quoted() === '', 'Text already sent is not quoted again');
    await closeAsk();
    selection = '';
    browser.render(CI);
    await openAsk();
    await settle();
    assert(quoted() === '', 'Another page opens without the earlier page’s text');
    await closeAsk();
    // A right-click can select the link's own words.
    selection = 'the checklist';
    browser.ask({ tabId: CI.id, quote: '', link: 'https://docs.example.com/checklist' });
    await until(() => quoted() === 'https://docs.example.com/checklist', 'Ask about this link quotes its address');
    await pointAtAsk();
    assert(quoted() === 'https://docs.example.com/checklist', 'What the right-click selected does not replace it');
  }
  finally { selection = QUOTE; browser.dispose(); }
}

async function sendsWithEnter() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const browser = mount();
  const picker = () => document.querySelector('[role="dialog"][aria-label="Add pages"]');
  try {
    await openAsk();
    changeInput(question(), 'Is it green?');
    await pickPage('Nightly build');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 1, 'Enter sends once the page is added');
    assert(browser.sent[0].ask?.pages.length === 2 && picker() === null, 'The added page goes along and the picker closes');
    await until(() => question().value === '', 'The question clears');
    button('Remove Nightly build').click();
    button('Add pages').click();
    await until(() => picker() !== null, 'The picker opens');
    press(question(), 'ArrowUp');
    press(question(), 'ArrowDown');
    await settle();
    press(question(), 'Enter');
    await until(() => chips().some(chip => chip.includes('Nightly build')), 'The arrows and Enter still add a page');
    changeInput(question(), 'Summarize the comments by @alice');
    await until(() => picker()?.textContent?.includes('No open page matches') === true, 'No page is called alice');
    press(question(), 'Enter');
    await until(() => browser.sent.length === 2, 'A question can end with a name');
    assert(browser.sent[1].text === 'Summarize the comments by @alice', browser.sent[1].text);
  }
  finally { browser.dispose(); }
}

async function saysWhenItCannotAnswer() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const off = mount({ assistantOn: false });
  try {
    button('Ask about this page').click();
    await until(() => document.body.textContent?.includes('The Assistant is off') === true, 'With the Assistant off, Ask says so');
    assert(button('Open Settings') !== null, 'It leads to Settings');
  }
  finally { off.dispose(); }
  const signedOut = mount({ ready: false });
  try {
    button('Ask about this page').click();
    await until(() => document.body.textContent?.includes('No AI provider set up') === true, 'With no usable model, Ask says so');
  }
  finally { signedOut.dispose(); }
}

async function listsEarlierConversations() {
  window.localStorage.setItem('shifting.browser.askIntroduced', '1');
  const now = new Date().toISOString();
  const browser = mount({ summaries: [
    { id: 'a', title: 'Release checklist summary', updatedAt: now, running: false, page: { url: DOCS.url, title: DOCS.title, read: 'WHOLE' } },
    { id: 'b', title: 'Draft the announcement', updatedAt: now, running: false, page: null },
  ] });
  try {
    button('Ask about this page').click();
    await until(() => column() !== null, 'Ask opens');
    button('Earlier conversations').click();
    await until(() => document.body.textContent?.includes('Release checklist summary') === true, 'History lists conversations about pages');
    assert(!document.body.textContent?.includes('Draft the announcement'), 'About pages leaves the others out');
    button('All').click();
    await until(() => document.body.textContent?.includes('Draft the announcement') === true, 'All lists every conversation');
    [...document.querySelectorAll<HTMLButtonElement>('.ask-hrow')].find(row => row.textContent?.includes('Release checklist summary'))?.click();
    await until(() => document.querySelector('.ask-title')?.textContent === 'Release checklist summary', 'Choosing one shows it');
    browser.render(CI);
    await until(() => document.querySelector('.ask-title')?.textContent === 'Ask about this page', 'Another page starts its own conversation');
    browser.render(DOCS);
    await until(() => document.querySelector('.ask-title')?.textContent === 'Release checklist summary', 'Back on the first page, its conversation is there');
  }
  finally { browser.dispose(); }
}

export const run = () => runScenarios([
  ['Ask opens beside the live page, quotes the selection, resizes, and ⇧⌘A toggles it', opensBesideTheLivePage],
  ['A question reads its pages when sent, adds pages with @, shows what it reads, and its answer acts', asksAboutPages],
  ['A connected Jira page can include its ticket and open a task from the answered question', asksAboutJira],
  ['Leaving This page out sends the address; pages that can\'t be read say so', leavesThePageOut],
  ['Too narrow for both, Ask takes the page area until Back to page', takesThePageAreaWhenNarrow],
  ['A half-written question outlives closing Ask or the browser, and ends once sent or handed to a task', keepsAHalfWrittenQuestion],
  ['Ask quotes what is selected now, never what was taken off, sent or left on another page', quotesWhatIsSelectedNow],
  ['Enter sends after adding a page and after a name, and never takes a page off', sendsWithEnter],
  ['With the Assistant off or no model, Ask says why', saysWhenItCannotAnswer],
  ['History lists conversations about pages, or all, and each page keeps its own', listsEarlierConversations],
]);
