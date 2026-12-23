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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, button, changeInput, element, settle, until } from '../../fixtures/harness';
import { applyChat, CHAT_PAGE, NO_CHAT, type ChatAction, type ChatConversation, type ChatEvent, type ChatHit, type ChatMessage, type ChatPin, type ChatState, type ChatUpdate } from '@shifting/remote/contracts';
import { prDetail, timelineActivity } from '../../pulls/fixtures/pullRequest';
import ChatsPage from '../ChatsPage';
import '../../index.css';

const DANA = { id: 1002, login: 'dana-lee' };
const KENJI = { id: 1003, login: 'kenji-mori' };
const SAM = { id: 1004, login: 'sam-reyes' };
const MIRA = { id: 1005, login: 'mira-okafor' };
const ANA = { id: 1006, login: 'ana-silva' };
const LEO = { id: 1007, login: 'leo-brandt' };
const PEOPLE = [DANA, KENJI, SAM, MIRA, ANA, LEO];
const NOON = new Date('2026-12-22T09:55').getTime();
const DAY = 86_400_000;
const ID = (last: number) => `0b1c2d3e-1111-4222-8333-${String(last).padStart(12, '0')}`;
const [GROUP, GENERAL, WAIT, TALK, LEOS, ANAS] = [1, 2, 3, 4, 5, 6].map(ID);

let ids = 100;
const say = (number: number, from: typeof KENJI, when: string, text: string, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: ID(++ids), number, change: number, from, text, sentAt: new Date(when).getTime(), deleted: false, reaches: [], reactions: [], ...more });
const chat = (id: string, messages: ChatMessage[], more: Partial<ChatConversation>): ChatConversation => ({ id, status: 'open', members: [{ github: DANA, read: 9999 }], unread: 0, mentions: 0, muted: false, pinned: false, pins: [],
  messages, whole: true, loading: false, past: null, threads: {}, latest: messages.at(-1)?.number ?? 0, change: 0, heard: 0, listed: true, ...more });

// A long chat: message 1 to 400, of which the last fifty are held, and the one to find is far up.
const FOUND = 180;
const LONG = Array.from({ length: 400 }, (_, index) => {
  const at = NOON - DAY - (400 - index) * 11 * 60_000;
  return say(index + 1, index % 3 === 0 ? DANA : KENJI, new Date(at).toISOString(), index + 1 === FOUND ? 'One thing on the **backoff** before I approve harbor/mirror#482: it waits as long as the server says, so a bad mirror can hold us for a day.'
    : index + 1 === FOUND + 1 ? 'Capped at 30 s.' : `Nightly run ${index + 1} is green.`, index === FOUND ? { replyTo: ID(ids) } : {});
});
const HIT = LONG[FOUND - 1];
const RELEASE = say(20, SAM, '2026-12-22T09:02', 'Release 1.8 is cut tomorrow at **10:00 UTC**. Anything still open?', { reactions: [{ emoji: '👀', people: [KENJI, MIRA, ANA] }] });
const ASK = say(3, MIRA, '2026-12-15T14:10', 'Ask in Release 1.8 before you merge anything this week.');
const STATUS = say(1, ANA, '2026-12-03T10:26', 'Mirror status page: status.example.com. Check it before you open an issue about a slow download.');
const pin = (message: ChatMessage, by: typeof SAM): ChatPin => ({ message, by, at: message.sentAt + 60_000 });
const JITTER = say(30, KENJI, '2026-12-22T08:34', 'Agree, but I would put full jitter on top of the backoff, not instead', { thread: ID(900) });
const QUESTION = say(4, KENJI, '2026-12-22T08:31', 'Jitter or no jitter?', { id: ID(900), replies: { count: 1, lastNumber: 30, lastAt: JITTER.sentAt, people: [KENJI] } });

const STATE: ChatState = { ...NO_CHAT, link: 'connected', people: { privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: false },
  friends: [], incoming: [{ id: ID(50), person: { github: SAM, shared: 1 }, askedAt: NOON }], outgoing: [], blocked: [] },
groups: { [GROUP]: { id: GROUP, name: 'harbor/mirror', general: GENERAL, muted: false, pinned: true, listed: true, people: PEOPLE.map(github => ({ github, admin: github === DANA })) } },
conversations: Object.fromEntries([
  chat(TALK, LONG.slice(-CHAT_PAGE), { members: [{ github: DANA, read: 400 }, { github: KENJI, read: 400 }], pinned: true, whole: false, pins: [pin(say(90, KENJI, '2026-12-20T10:00', 'Ship the retry fix in 1.8, harbor/mirror#482'), KENJI)] }),
  chat(GENERAL, [RELEASE, say(21, SAM, '2026-12-22T09:03', '', { event: 'pinned', replyTo: RELEASE.id }), say(22, MIRA, '2026-12-22T09:05', 'Only harbor/mirror#482 and harbor/mirror#491 are left. Kenji, can you look at the first one?'),
    say(23, DANA, '2026-12-22T09:30', 'Fixed, the wait is capped at 30 s now.'), say(24, ANA, '2026-12-22T09:50', 'The nightly run is green with it.')],
  { topic: { group: GROUP, name: 'General', last: 24 }, pinned: true, unread: 3, pins: [pin(RELEASE, SAM), pin(ASK, MIRA), pin(STATUS, DANA)] }),
  chat(WAIT, [QUESTION], { topic: { group: GROUP, name: 'harbor/mirror#482 Retry with a capped backoff', last: 30 }, pinned: true }),
  chat(LEOS, [say(1, DANA, '2026-12-21T12:00', 'Sent you the benchmark script')], { members: [{ github: DANA, read: 1 }, { github: LEO }] }),
  chat(ANAS, [say(1, DANA, '2026-12-21T18:00', 'Thanks, `merged` it.')], { members: [{ github: DANA, read: 1 }, { github: ANA }], muted: true }),
].map(each => [each.id, each])) };
const HITS: ChatHit[] = [{ conversation: WAIT, message: JITTER, under: 4 }, { conversation: TALK, message: HIT },
  { conversation: LEOS, message: say(7, DANA, '2026-12-14T10:00', 'The numbers for each backoff are in the second tab') }, { conversation: TALK, message: say(12, KENJI, '2026-12-02T09:47', 'Exponential backoff with no cap is how we got the 3 h outage in spring.') }];

const review = (when: string, actor: string, state: string) => timelineActivity({ eventType: 'reviewed', actor, timestamp: new Date(when).toISOString() }, { state });
const PULL = prDetail({ repo: 'harbor/mirror', number: 482, title: 'Retry with a capped backoff', author: 'dana-lee', state: 'merged', mergedAt: new Date('2026-12-22T09:42').toISOString(), recentActivity: [
  review('2026-12-22T09:21', 'kenji-mori', 'CHANGES_REQUESTED'), review('2026-12-22T09:41', 'kenji-mori', 'APPROVED'), timelineActivity({ eventType: 'merged', actor: 'mira-okafor', timestamp: new Date('2026-12-22T09:42').toISOString() })] });

const did: ChatAction[] = [];
let hear: (update: ChatUpdate) => void = () => undefined;
let updates = 1;
let state = STATE;
const tell = async (...events: ChatEvent[]) => { state = events.reduce(applyChat, state); hear({ number: ++updates, events }); await settle(); };
const last = <K extends ChatAction['kind']>(kind: K) => did.findLast(action => action.kind === kind) as (ChatAction & { kind: K }) | undefined;
const texts = (selector: string) => [...document.querySelectorAll(selector)].map(each => each.textContent ?? '');
const press = (target: EventTarget, key: string, more: KeyboardEventInit = {}) => flushSync(() => { target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...more })); });
const log = () => element('.chat-pane .chat-log');
const marks = () => [...CSS.highlights.get('chat-found') ?? []].map(range => range.toString());
const row = (id: string) => document.getElementById(id);
const inView = (id: string) => {
  const [seen, view] = [row(id)?.getBoundingClientRect(), log().getBoundingClientRect()];
  return seen !== undefined && seen.top >= view.top && seen.bottom <= view.bottom;
};

/** The server's answer to a page of the long chat, or to a search. */
async function serve(action: ChatAction): Promise<void> {
  did.push(action);
  if (action.kind === 'older' && action.conversation === TALK) {
    await tell({ kind: 'loading', conversation: TALK }, { kind: 'messages', conversation: TALK, messages: LONG.filter(({ number }) => number < action.before).slice(-CHAT_PAGE), gap: false, before: action.before });
  }
  if (action.kind === 'older' && action.thread !== undefined) await tell({ kind: 'loading', conversation: action.conversation, thread: action.thread }, { kind: 'messages', conversation: action.conversation, thread: action.thread, messages: [JITTER], gap: false, before: action.before });
  if (action.kind === 'search') {
    const hits = HITS.filter(({ conversation, message }) => (action.in === undefined || action.in === conversation) && message.text.toLowerCase().includes(action.query.toLowerCase()));
    await tell({ kind: 'searched', query: action.query, in: action.in, page: action.page, hits, more: false });
  }
}

export async function run(): Promise<{ passed: true }> {
  Date.now = () => NOON;
  document.hasFocus = () => true;
  const bridge: Record<string, unknown> = {
    getChat: async () => ({ number: 1, state: STATE }), onChat: (callback: typeof hear) => { hear = callback; return () => undefined; }, chat: async (action: ChatAction) => { void serve(action); },
    fetchPullRequestDetailByRef: async (_repo: string, asked: number) => { if (asked !== 482) throw new Error('Not Found'); return PULL; },
    refreshPullRequestDetailByRef: async () => ({ full: true, detail: PULL, status: null }),
    fetchGitHubIssuePreview: async (_owner: string, _repo: string, asked: number) => { if (asked !== 482) throw new Error('Not Found'); return { title: PULL.title, body: '', author: 'dana-lee', labels: [], updatedAt: '2026-12-22T09:20:00', state: 'closed', pullRequest: true, htmlUrl: '', authorAvatarUrl: '' }; },
    listWorkspaces: async () => [], searchComposerItems: async () => [], openInAppBrowser: async () => undefined, getGitHubUserProfile: async () => null,
  };
  Object.assign(window, { bridge: new Proxy(bridge, { get: (known, name) => name in known ? known[name as string]
    : String(name).startsWith('on') ? () => () => undefined : async () => { throw new Error(`No ${String(name)}`); } }) });
  window.location.hash = `#/chats/topic/${GENERAL}`;
  const { host, root } = createFixtureRoot('main');
  host.style.cssText = 'position:fixed;inset:0;display:block';
  flushSync(() => root.render(<ChatsPage />));

  // The pinned chats come first, under their own label.
  await until(() => host.querySelectorAll('.slate-convo').length === 4, 'The list');
  assert(JSON.stringify(texts('.chat-list__label, .slate-convo-name')) === JSON.stringify(['Pinned', 'harbor/mirror', 'kenji-mori', 'Recent', 'ana-silva', 'leo-brandt']), `Pinned first: ${JSON.stringify(texts('.chat-list__label, .slate-convo-name'))}`);
  assert(texts('.slate-convo-preview').includes('You: Thanks, merged it.'), 'A row says its last words without Markdown’s marks');

  // What happened on GitHub stands between the messages, in time.
  await until(() => host.querySelectorAll('.chat-did').length === 3, 'Three lines from GitHub');
  const lines = texts('.slate-msg-author, .slate-sysmsg-text').map(line => line.replace('Merged pull request', ''));
  assert(JSON.stringify(lines) === JSON.stringify(['sam-reyes', 'sam-reyes pinned a message', 'mira-okafor', 'kenji-mori asked for changes on #482', 'dana-lee', 'kenji-mori approved #482', 'mira-okafor merged #482', 'ana-silva']), `In order: ${JSON.stringify(lines)}`);
  return { passed: true };
}

export async function pins(): Promise<void> {
  assert(texts('.chat-pin').join() === 'PinnedRelease 1.8 is cut tomorrow at 10:00 UTC. Anything still open?1 of 3', `The bar: ${texts('.chat-pin').join()}`);
  button('Pinned messages').click();
  await settle();
  assert(texts('.chat-hit .chat-hit__words + .chat-small').join() === 'Pinned by sam-reyes,Pinned by mira-okafor,Pinned by you', `Who pinned each: ${texts('.chat-hit').join()}`);
  element<HTMLButtonElement>('.chat-hit').click();
  await settle();
}

/** A right-click on a chat, and a message's own menu. */
export async function menus(): Promise<void> {
  const rowOf = element('.slate-convo');
  flushSync(() => { rowOf.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })); });
  await settle();
  const items = () => [...document.querySelectorAll<HTMLElement>('.work-menu:popover-open [role=menuitem]')];
  assert(items().map(each => each.textContent).join() === 'Unpin,Mute', `A group in the list: ${items().map(each => each.textContent).join()}`);
}

export async function unpin(): Promise<void> {
  const items = () => [...document.querySelectorAll<HTMLElement>('.work-menu:popover-open [role=menuitem]')];
  items()[0].click();
  await settle();
  assert(JSON.stringify(last('pinChat')) === JSON.stringify({ kind: 'pinChat', conversation: GROUP, pinned: false }), `Unpinned: ${JSON.stringify(last('pinChat'))}`);
  element<HTMLButtonElement>('.slate-msg [aria-label="More"]').click();
  await settle();
  const own = items().find(each => each.textContent === 'Unpin message');
  assert(own !== undefined, `The first message is pinned: ${items().map(each => each.textContent).join()}`);
  own.click();
  await settle();
  assert(last('pin')?.id === RELEASE.id && last('pin')?.pinned === false, 'Unpinned for everyone');
  // Everyone hears what's left; the bar shows the next one.
  await tell({ kind: 'pins', conversation: GENERAL, pins: [pin(ASK, MIRA)] });
  assert(texts('.chat-pin').join() === 'PinnedAsk in Release 1.8 before you merge anything this week.', `One left: ${texts('.chat-pin').join()}`);
  // Its message didn't change, so its row wasn't drawn again; its menu knows all the same.
  element<HTMLButtonElement>('.slate-msg [aria-label="More"]').click();
  await settle();
  assert(items().some(each => each.textContent === 'Pin message'), `It can be pinned again: ${items().map(each => each.textContent).join()}`);
  element<HTMLButtonElement>('.slate-msg [aria-label="More"]').click();
  await settle();
  button('Close pinned messages').click();
  await settle();
}

export async function search(): Promise<void> {
  const field = element<HTMLInputElement>('.chat-list input');
  changeInput(field, 'Back');
  await until(() => texts('.chat-list__label').join() === 'Chats,Messages', 'Chats by name, then messages');
  changeInput(field, 'backoff');
  await until(() => last('search')?.query === 'backoff' && texts('.chat-list mark').length === 5, `The found words: ${texts('.chat-list mark').join()}`);
  const rows = [...document.querySelectorAll('.chat-list .slate-convo')].map(each => [each.querySelector('.slate-convo-name')?.textContent, each.querySelector('.slate-convo-preview')?.textContent]);
  assert(JSON.stringify(rows.slice(0, 4)) === JSON.stringify([['harbor/mirror', '#482 Retry with a capped backoff'], ['harbor/mirror · #482', 'kenji-mori: …on top of the backoff, not instead'], ['kenji-mori', 'One thing on the backoff before I approve #482: it waits as long as the server says, so a bad mirror can hold us for a day.'],
    ['leo-brandt', 'You: …numbers for each backoff are in the second tab']]), `What it found: ${JSON.stringify(rows)}`);
  assert(document.querySelector('.chat-list [role=radiogroup], .chat-list .setw-seg') === null, 'The filters go while there’s something typed');

  // The keys go from the field through the rows; the third opens its chat far up, at the message.
  field.focus();
  press(field, 'ArrowDown');
  press(document.activeElement ?? field, 'ArrowDown');
  press(document.activeElement ?? field, 'ArrowDown');
  assert(document.activeElement?.textContent?.includes('One thing on the') === true, `The third row: ${document.activeElement?.textContent}`);
  (document.activeElement as HTMLElement).click();
  await until(() => row(HIT.id) !== null && inView(HIT.id), 'The message far up is on screen');
  assert(last('older')?.before === FOUND + CHAT_PAGE / 2 + 1, `One page around it: ${JSON.stringify(last('older'))}`);
  assert(marks().join() === 'backoff', `Its found word is marked: ${marks().join()}`);
  assert(field.value === 'backoff' && texts('.chat-list .slate-convo[aria-current]').length === 1, 'The search stays, with the row picked');
  assert(texts('.chat-latest').join() === 'Latest messages' && texts('.chat-pane .chat-log').join().includes('Capped at 30 s.'), 'And a way back down');
  // Nothing far up is taken for read.
  assert(last('read')?.conversation !== TALK, 'Not read');
}

/** Going down from there runs into the newest messages, a page at a time, without losing the place. */
export async function onward(): Promise<void> {
  const asked = did.length;
  const lowest = [...document.querySelectorAll('.chat-pane .slate-msg')].at(-1)?.id ?? '';
  log().scrollTop = 0;
  await until(() => did.length > asked, 'The next page is asked for');
  await settle();
  const [seen, view] = [row(lowest)?.getBoundingClientRect(), log().getBoundingClientRect()];
  assert(seen !== undefined && Math.abs(seen.bottom - view.bottom) < 40, `The last one seen stays: ${seen?.bottom} in ${view.bottom}`);
  await until(() => { log().scrollTop = 0; return row(LONG[399].id) !== null; }, 'It ends at the newest message');
  await until(() => document.querySelector('.chat-latest') === null, 'Where the way down goes');
  const numbers = [...document.querySelectorAll('.chat-pane .slate-msg')].map(each => LONG.findIndex(message => message.id === each.id));
  assert(numbers.every((number, index) => index === 0 || number === numbers[index - 1] + 1) && numbers[0] < FOUND, `None skipped or twice: ${numbers[0]} to ${numbers.at(-1)}, ${numbers.length}`);
}

/** ⌘F looks in the chat that's open; a quote goes to what it answers. */
export async function within(): Promise<void> {
  button('Clear').click();
  await settle();
  press(window, 'f', { metaKey: true });
  await until(() => document.querySelector('.chat-beside input') !== null && document.activeElement === document.querySelector('.chat-beside input'), 'The field beside the chat');
  const field = element<HTMLInputElement>('.chat-beside input');
  changeInput(field, 'backoff');
  await until(() => texts('.chat-hit').length === 2, 'What this chat has');
  assert(last('search')?.in === TALK, 'Only in this one');
  press(field, 'Enter');
  await until(() => inView(HIT.id) && marks().join() === 'backoff', 'Enter opens the first');
  // It stays there, and the list says which one it is.
  await new Promise(resolve => window.setTimeout(resolve, 300));
  assert(inView(HIT.id) && document.querySelector('.chat-hit[aria-current]')?.textContent?.includes('One thing on the') === true, 'Still at the first');
}

export async function quoted(): Promise<void> {
  const quote = element<HTMLButtonElement>(`[id="${LONG[FOUND].id}"] .chat-quote`);
  assert(quote.textContent === 'kenji-moriOne thing on the backoff before I approve #482: it waits as long as the server says, so a bad mirror can hold us for a day.', `The quote in plain words: ${quote.textContent}`);
  quote.click();
  await until(() => marks().length === 0 && inView(HIT.id), 'It goes to what it answers');
}

export async function latest(): Promise<void> {
  button('Close search').click();
  element<HTMLButtonElement>('.chat-latest button').click();
  await until(() => log().scrollTop === 0 && document.querySelector('.chat-latest') === null, 'Back at the newest');
}

/** One in a thread opens its topic, and the thread beside it. */
export async function inThread(): Promise<void> {
  const field = element<HTMLInputElement>('.chat-list input');
  changeInput(field, 'jitter');
  await until(() => texts('.chat-list__label').join() === 'Messages', 'One message');
  element<HTMLAnchorElement>('.chat-list .slate-convo').click();
  await until(() => document.querySelector('.chat-thread .slate-msg:nth-of-type(2)') !== null && marks().join() === 'jitter', `The reply, marked: ${marks().join()}`);
  assert(window.location.hash === `#/chats/topic/${WAIT}`, 'In its topic');
}

/** A busy chat draws only its newest messages, the others as you go up, and goes at once to one that isn't drawn yet. */
export async function busy(): Promise<void> {
  const many = Array.from({ length: 1000 }, (_, index) => say(index + 2, ANA, new Date(NOON - (1000 - index) * 1000).toISOString(), `Build ${index + 2} is green.`));
  await tell({ kind: 'messages', conversation: ANAS, messages: many, gap: false }, { kind: 'pins', conversation: ANAS, pins: [pin(many[9], ANA)] });
  window.location.hash = `#/chats/${ANA.id}`;
  await until(() => inView(many[999].id), 'Its newest message');
  const drawn = () => [...document.querySelectorAll('.chat-pane .slate-msg')].map(each => many.findIndex(message => message.id === each.id));
  const inARow = () => drawn().every((number, index, all) => index === 0 || number === all[index - 1] + 1) && drawn().at(-1) === 999;
  assert(drawn().length === 100 && inARow(), `Only the newest: ${drawn().length}`);
  log().scrollTop = -log().scrollHeight;
  await until(() => drawn().length > 100, 'More as their start comes near');
  assert(drawn().length < 500 && inARow(), `None skipped: ${drawn().length}`);
  element<HTMLButtonElement>('.chat-pin').click();
  await until(() => inView(many[9].id), 'The pinned one, far up');
  assert(inARow(), 'None skipped on the way there');
}

/** Someone who left the server is gone from the page that's open, with the message on its way to them. */
export async function gone(): Promise<void> {
  window.location.hash = `#/chats/${LEO.id}`;
  await until(() => texts('.chat-pane .slate-msg').join().includes('benchmark script'), 'The chat');
  await tell({ kind: 'found', query: 'leo', people: [{ github: LEO, shared: 1, askable: false }] });
  await tell({ kind: 'sending', message: { id: ID(++ids), conversation: LEOS, text: 'Did it run?', sentAt: NOON } });
  assert(texts('.chat-pane .slate-msg').at(-1)?.includes('Did it run?') === true, 'On its way');
  await tell({ kind: 'conversation', id: LEOS, status: 'hidden', members: [], unread: 0, mentions: 0, muted: false, pinned: false },
    { ...STATE.groups[GROUP], kind: 'group', people: PEOPLE.filter(each => each !== LEO).map(github => ({ github, admin: github === DANA })) });
  assert(element('.chat-pane').textContent === 'This person isn’t on your server.', `What's left: ${element('.chat-pane').textContent}`);
  assert(!texts('.chat-list .slate-convo-name').includes('leo-brandt'), 'Nor in the list');
}

/** With little room the list gives way to the chat, and a panel covers it until something in it is picked. */
export async function narrow(): Promise<void> {
  window.location.hash = `#/chats/${KENJI.id}`;
  await settle();
  press(window, 'f', { metaKey: true });
  await until(() => document.querySelector('.chat-beside input') !== null, 'The panel');
  const field = element<HTMLInputElement>('.chat-beside input');
  changeInput(field, 'backoff');
  await until(() => texts('.chat-hit').length === 2, 'What it found');
  assert(getComputedStyle(element('.chat-pane')).display === 'none', 'Over the chat');
  element<HTMLButtonElement>('.chat-hit').click();
  await until(() => document.querySelector('.chat-beside') === null && inView(HIT.id), 'The chat, at the message');
  assert(log().scrollWidth <= log().clientWidth, `Nothing scrolls sideways: ${log().scrollWidth} in ${log().clientWidth}`);
}
