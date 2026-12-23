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
import { assert, button, changeInput, element, settle, textButton, until } from '../../fixtures/harness';
import { applyChat, NO_CHAT, type ChatAction, type ChatConversation, type ChatEvent, type ChatMessage, type ChatPeople, type ChatReport, type ChatState, type ChatUpdate } from '@shifting/remote/contracts';
import { prDetail } from '../../pulls/fixtures/pullRequest';
import ChatsPage from '../ChatsPage';
import ChatSettings from '../ChatSettings';
import '../../index.css';
import '../../css/settings-window.css';

const [DANA, KENJI, SAM, MIRA, ANA, LEO, GRUMPY, COINS, OWL, BOT] = ['dana-lee', 'kenji-mori', 'sam-reyes', 'mira-okafor', 'ana-silva', 'leo-brandt', 'grumpy-dev-99', 'fast-coin-offers', 'night-owl-x', 'old-spam-bot']
  .map((login, index) => ({ id: 1002 + index, login }));
const NOON = new Date('2026-12-22T09:41').getTime();
const [MINUTE, DAY] = [60_000, 86_400_000];
const ID = (last: number) => `0b1c2d3e-1111-4222-8333-${String(last).padStart(12, '0')}`;
const [GROUP, GENERAL, DOCS, TALK, COINED, NIGHT] = [1, 2, 3, 4, 5, 6].map(ID);
const RUDE = '@mira-okafor You never understand anything. Stop reviewing here, you only waste our time.';
const SCAM = 'Earn 3x on your tokens this week. Join at https://fastcoin.example/join';

let ids = 100;
const say = (number: number, from: typeof DANA, when: string, text: string, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: ID(++ids), number, change: number, from, text, sentAt: new Date(when).getTime(), deleted: false, reaches: [], reactions: [], ...more });
const chat = (id: string, messages: ChatMessage[], more: Partial<ChatConversation> = {}): ChatConversation => ({ id, status: 'open', members: [{ github: DANA, read: 9999 }], unread: 0, mentions: 0, muted: false, pinned: false, pins: [],
  messages, whole: true, loading: false, past: null, threads: {}, latest: messages.at(-1)?.number ?? 0, change: 0, heard: 0, listed: true, ...more });
const MESSAGES = [say(1, SAM, '2026-12-22T09:02', 'Release 1.8 is cut tomorrow at 10:00 UTC. Anything still open?'), say(2, DANA, '2026-12-22T09:05', 'harbor/mirror#482 is merged. Only harbor/mirror#491 is left, docs only.'),
  say(3, MIRA, '2026-12-22T09:08', 'I can review it today.'), say(4, GRUMPY, '2026-12-22T09:20', RUDE)];
const REPORTED = MESSAGES[3];
const ANSWER = say(5, KENJI, '2026-12-22T09:22', 'That’s not how we talk here. Mira, thanks for taking it.', { replyTo: REPORTED.id });

const PEOPLE: ChatPeople = { privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true, cover: true }, notifications: { direct: true, mentions: true, groups: false, showText: false },
  friends: [KENJI, SAM, MIRA, ANA].map(github => ({ github, shared: 3 })), incoming: [{ id: ID(50), person: { github: LEO, shared: 2 }, note: 'Hi! I maintain the S3 backend for harbor/mirror. Would love to sync on #470 before 1.8.', askedAt: NOON - 120 * MINUTE }],
  outgoing: [], blocked: [], admins: [MIRA.id], contact: 'admins@example.com', reported: [] };
const STATE: ChatState = { ...NO_CHAT, link: 'connected', people: PEOPLE,
  groups: { [GROUP]: { id: GROUP, name: 'harbor/mirror', general: GENERAL, muted: false, pinned: true, listed: true, people: [DANA, KENJI, SAM, MIRA, ANA, GRUMPY].map(github => ({ github, admin: github === SAM })) } },
  conversations: Object.fromEntries([
    chat(GENERAL, [...MESSAGES, ANSWER], { topic: { group: GROUP, name: 'General', last: 5 }, pinned: true, pins: [{ message: REPORTED, by: GRUMPY, at: NOON }] }),
    chat(DOCS, [say(1, KENJI, '2026-12-21T12:00', 'Draft is up.')], { topic: { group: GROUP, name: 'harbor/mirror#491 Retry docs', last: 1 }, pinned: true }),
    chat(TALK, [say(1, KENJI, '2026-12-22T09:41', 'Can you look at harbor/mirror#491 when you get to it?')], { members: [{ github: DANA, read: 0 }, { github: KENJI }], pinned: true, unread: 1 }),
  ].map(each => [each.id, each])) };

const did: ChatAction[] = [];
const opened: string[] = [];
let tries = 0;
let hear: (update: ChatUpdate) => void = () => undefined;
let updates = 1;
let state = STATE;
const tell = async (...events: ChatEvent[]) => { state = events.reduce(applyChat, state); hear({ number: ++updates, events }); await settle(); };
const people = (more: Partial<ChatPeople>) => tell({ kind: 'state', ...PEOPLE, ...state.people, ...more });
const last = <K extends ChatAction['kind']>(kind: K) => did.findLast(action => action.kind === kind) as (ChatAction & { kind: K }) | undefined;
const texts = (selector: string) => [...document.querySelectorAll(selector)].map(each => each.textContent ?? '');
const said = (id: string) => document.getElementById(id)?.querySelector('.chat-bubble')?.textContent;
const same = (found: unknown, expected: unknown, what: string) => assert(JSON.stringify(found) === JSON.stringify(expected), `${what}: ${JSON.stringify(found)}`);
const click = async (target: HTMLElement) => { flushSync(() => target.click()); await settle(); };
const go = async (hash: string) => { window.location.hash = hash; await settle(); await settle(); };
const dialog = () => element<HTMLDialogElement>('dialog[open]');
const send = () => textButton('Send report', dialog());
let root: ReturnType<typeof createFixtureRoot>['root'];

export async function run(): Promise<{ passed: true }> {
  Date.now = () => NOON;
  document.hasFocus = () => true;
  const bridge: Record<string, unknown> = {
    getChat: async () => ({ number: 1, state: STATE }), onChat: (callback: typeof hear) => { hear = callback; return () => undefined; }, chat: async (action: ChatAction) => { did.push(action); },
    fetchPullRequestDetailByRef: async (_repo: string, number: number) => prDetail({ repo: 'harbor/mirror', number, title: 'Retry with a capped backoff', author: 'dana-lee', state: number === 482 ? 'merged' : 'open', draft: number === 491, recentActivity: [] }),
    refreshPullRequestDetailByRef: async () => { throw new Error('Offline'); },
    fetchGitHubIssuePreview: async () => { throw new Error('Not Found'); }, getRemoteServer: async () => ({ state: 'connected', host: 'chat.harbor.dev', email: 'dana@harbor.dev', hasChat: true, admin: false, account: { admin: false, github: DANA } }),
    retryRemoteServer: async () => { tries++; return null; }, listWorkspaces: async () => [], searchComposerItems: async () => [], openInAppBrowser: async () => undefined, openExternal: async (url: string) => { opened.push(url); }, getGitHubUserProfile: async () => null,
  };
  Object.assign(window, { bridge: new Proxy(bridge, { get: (known, name) => name in known ? known[name as string]
    : String(name).startsWith('on') ? () => () => undefined : async () => { throw new Error(`No ${String(name)}`); } }) });
  window.location.hash = `#/chats/topic/${GENERAL}`;
  const made = createFixtureRoot('main');
  root = made.root;
  made.host.style.cssText = 'position:fixed;inset:0;display:block';
  flushSync(() => root.render(<ChatsPage />));
  await until(() => document.querySelectorAll('.slate-msg').length === 5, 'The chat');
  same(texts('.chat-requests-row .chat-two > span:first-child'), ['Friend requests'], 'Someone who isn’t an admin has no reports');

  // Your own words can’t be reported, nor an admin’s where there’s no other.
  const menu = async (id: string) => {
    await click(button('More', document.getElementById(id) as HTMLElement));
    return texts('.work-menu:popover-open button');
  };
  same(await menu(MESSAGES[1].id), ['Copy text', 'Pin message', 'Edit', 'Delete'], 'Yours');
  await click(button('More', document.getElementById(MESSAGES[1].id) as HTMLElement));
  same(await menu(MESSAGES[2].id), ['Copy text', 'Pin message'], 'The only admin’s');
  await click(button('More', document.getElementById(MESSAGES[2].id) as HTMLElement));
  await people({ admins: [MIRA.id, LEO.id] });
  same(await menu(REPORTED.id), ['Copy text', 'Unpin message', 'Report message'], 'Someone else’s');
  return { passed: true };
}

export async function ask(): Promise<void> {
  await click(textButton('Report message'));
  same([element('h2', dialog()).textContent, element('.chat-report__words', dialog()).textContent], ['Report this message', `grumpy-dev-99${RUDE}`], 'What it’s about');
  assert(send().disabled && document.activeElement?.textContent === 'Spam or a scam', 'It waits for what’s wrong, and the keys start there');
  await click(textButton('Insults, threats or hate', dialog()));
  assert(!send().disabled && element('[aria-checked="true"]', dialog()).textContent === 'Insults, threats or hate', 'One picked');
  assert(texts('dialog[open] .chat-small').join() === 'Sent only to server admins, with the 5 messages before it.', 'Who reads it');
  assert(dialog().scrollHeight <= dialog().clientHeight, 'All of it shows');
}

export async function sent(): Promise<void> {
  changeInput(element<HTMLTextAreaElement>('textarea', dialog()), ' Second time this week. ');
  await click(send());
  same(last('report'), { kind: 'report', message: REPORTED.id, reason: 'insult', note: 'Second time this week.', block: true }, 'The report');
  assert(document.querySelector('dialog[open]') === null, 'The dialog is gone');
  await people({ blocked: [{ github: GRUMPY, shared: 2 }], reported: [{ message: REPORTED.id, standing: 'waiting' }] });
  await tell({ kind: 'messages', conversation: GENERAL, gap: false, messages: [say(6, GRUMPY, '2026-12-22T09:24', 'And another one.', { id: ID(906) }), say(7, MIRA, '2026-12-22T09:31', 'Reviewed. Two small things, see harbor/mirror#491.', { id: ID(907) })] });
  const kept = 'You reported this message. An admin will look at it.';
  same([said(REPORTED.id), said(ID(906))], [`${kept} Show`, 'You blocked them. Show'], 'In their places');
  same([texts('.chat-pin .chat-cut:not(.chat-muted)').join(), texts('.slate-msg .chat-quote .chat-cut').join()], [kept, kept], 'Nor is it said where it’s pinned or answered');
  assert(document.getElementById(REPORTED.id)?.querySelector('.slate-msg-actions') === null, 'Nothing to do with it but read it');
}

export async function shown(): Promise<void> {
  await people({ reported: [{ message: REPORTED.id, standing: 'left' }] });
  assert(said(REPORTED.id) === 'You reported this message. An admin looked and left it. Show', 'How it stands follows');
  await click(textButton('Show', document.getElementById(REPORTED.id) as HTMLElement));
  assert(said(REPORTED.id) === RUDE, `Read anyway: ${said(REPORTED.id)}`);
  await click(button('More', document.getElementById(REPORTED.id) as HTMLElement));
  same(texts('.work-menu:popover-open button'), ['Copy text', 'Unpin message'], 'Reported once');
  await click(button('More', document.getElementById(REPORTED.id) as HTMLElement));
  // What was shown in spite of a block hides again once it’s reported.
  await click(textButton('Show', document.getElementById(ID(906)) as HTMLElement));
  assert(said(ID(906)) === 'And another one.', 'Shown in spite of the block');
  await people({ reported: [{ message: REPORTED.id, standing: 'left' }, { message: ID(906), standing: 'waiting' }] });
  assert(said(ID(906)) === 'You reported this message. An admin will look at it. Show', 'Hidden again');
  // The list says no more than the chat does.
  await tell({ kind: 'messages', conversation: GENERAL, gap: false, messages: [say(8, GRUMPY, '2026-12-22T09:36', 'More of it.', { id: ID(908) })] });
  assert(texts('.slate-convo-preview').includes('grumpy-dev-99: You blocked them.'), `The list: ${texts('.slate-convo-preview').join()}`);
}

export async function requests(): Promise<void> {
  const request = (id: string, from: typeof DANA, when: string, text: string, more: Partial<ChatMessage> = {}): ChatEvent[] => {
    const { messages, ...conversation } = chat(id, [say(1, from, when, text, more)], { status: 'request', members: [{ github: DANA, read: 0 }, { github: from }], unread: 1 });
    return [{ ...conversation, kind: 'conversation' } as ChatEvent, { kind: 'messages', conversation: id, messages, gap: false }];
  };
  await tell(...request(NIGHT, OWL, '2026-12-22T09:06', 'Something with a slur in it', { offensive: true }), ...request(COINED, COINS, '2026-12-22T08:41', SCAM));
  await go('#/chats/requests');
  same(texts('.chat-note'), [PEOPLE.incoming[0].note, 'This may be offensive. Show', SCAM], 'What they say');
  await click(textButton('Show', element('.chat-requests')));
  assert(texts('.chat-note')[1] === 'Something with a slur in it', 'Read anyway');
  await go('#/chats');
  await go('#/chats/requests');
  await click(element('.chat-request__who[aria-pressed="false"]:is(.chat-request:last-child > *)'));
  await click(button('More about fast-coin-offers'));
  same(texts('.work-menu:popover-open button'), ['Report', 'Block'], 'What the … offers');
}

export async function person(): Promise<void> {
  // Someone’s first words are reported as the message they are.
  await click(textButton('Report'));
  assert(element('h2', dialog()).textContent === 'Report this message' && texts('.chat-report__words').join() === `fast-coin-offers${SCAM}`, 'The message they sent');
  await click(textButton('Cancel', dialog()));
  await click(button('More about leo-brandt'));
  await click(textButton('Report'));
  same([element('h2', dialog()).textContent, texts('dialog[open] .chat-small').join()], ['Report leo-brandt', 'Sent only to server admins, with their request.'], 'A person');
  await click(textButton('Something else', dialog()));
  await click(element<HTMLInputElement>('input[type=checkbox]', dialog()));
  await click(send());
  same(last('report'), { kind: 'report', githubID: LEO.id, reason: 'other', block: false }, 'The report');
  assert(texts('.sh-toast').join() === 'You reported leo-brandt. An admin will look at it.', 'It says it went');
}

const line = ({ from, text, sentAt }: ChatMessage) => ({ from, text, sentAt });
const WAITING: ChatReport[] = [
  { id: ID(60), about: GRUMPY, joinedAt: new Date('2026-12-03T10:00').getTime(), groups: 2, suspended: false, subject: 'message', where: { group: 'harbor/mirror', topic: 'General' }, said: MESSAGES.map(line),
    by: [{ github: DANA, reason: 'insult', note: 'Second time this week.', at: NOON - 4 * MINUTE }] },
  { id: ID(61), about: COINS, joinedAt: NOON - DAY, groups: 0, suspended: false, subject: 'message', said: [{ from: COINS, text: SCAM, sentAt: NOON - 62 * MINUTE }],
    by: [{ github: LEO, reason: 'spam', at: NOON - 60 * MINUTE }, { github: ANA, reason: 'other', at: NOON - 50 * MINUTE }] },
];
const MINE = { id: ID(70), about: BOT, verdict: 'suspend' as const, by: MIRA, at: NOON - DAY, suspended: true };
const DONE = [MINE, { id: ID(71), about: LEO, verdict: 'dismiss' as const, by: SAM, at: new Date('2026-12-14T10:00').getTime(), suspended: false },
  { id: ID(72), about: GRUMPY, verdict: 'delete' as const, by: SAM, at: new Date('2026-12-12T10:00').getTime(), suspended: false }];

export async function admin(): Promise<void> {
  await people({ admins: [DANA.id, MIRA.id], reports: { waiting: WAITING, done: DONE }, incoming: [] });
  same(texts('.chat-requests-row .chat-two').at(-1), 'Reportsgrumpy-dev-99 and fast-coin-offers', 'Its row');
  await go('#/chats/reports');
  same(texts('.chat-request__who .chat-small'), ['Insults, threats or hate · harbor/mirror, General · 4m ago', 'Spam or a scam, Something else · a message to leo-brandt · 1h ago'], 'What, where and when');
  same(texts('.chat-reports__words'), MESSAGES.map(each => each.text), 'The words, as they were written');
  assert(texts('.chat-reports__said summary').join() === '3 messages before it' && element('.chat-reports__said [aria-current]').textContent?.includes(RUDE) === true, 'The reported one stands out');
  same(texts('.chat-reports__by > span'), ['Reported by dana-lee: “Second time this week.”', 'Reported by leo-brandt', 'Reported by ana-silva'], 'Who');
  same(texts('.chat-reports__facts .chat-two'), ['Joined Dec 3', 'In 2 groups', 'Reported once beforeAn admin deleted that message on Dec 12'], 'About them');
  same(texts('.chat-reports__done .chat-two'), ['old-spam-bot · mira-okafor suspended them yesterday', 'leo-brandt · sam-reyes dismissed it on Dec 14', 'grumpy-dev-99 · sam-reyes deleted the message on Dec 12'], 'What was decided');
  same(texts('.chat-reports__done button'), ['Let back in', 'Suspend account'], 'What can still be done');
}

export async function suspend(): Promise<void> {
  await click(textButton('Suspend account', element('.chat-request')));
}

export async function decide(): Promise<void> {
  assert(element('.sh-confirm-dialog__body').textContent === 'They’re signed out everywhere until you let them back in. What they wrote stays.', 'What it does');
  await click(textButton('Suspend account', dialog()));
  same(last('judge'), { kind: 'judge', report: ID(60), verdict: 'suspend' }, 'Suspended');
  await click(textButton('Delete message', element('.chat-request')));
  await click(textButton('Delete', dialog()));
  same(last('judge'), { kind: 'judge', report: ID(60), verdict: 'delete' }, 'Deleted');
  await click(textButton('Dismiss', element('.chat-request')));
  same(last('judge'), { kind: 'judge', report: ID(60), verdict: 'dismiss' }, 'Dismissed');
  await click(textButton('Let back in'));
  same(last('judge'), { kind: 'judge', report: ID(70), verdict: 'letIn' }, 'Let back in');
  // Another admin is only to be reported, and a message gone already only to be read.
  await people({ admins: [DANA.id, MIRA.id, GRUMPY.id], reports: { waiting: [{ ...WAITING[0], subject: 'deleted' }], done: [] } });
  same(texts('.chat-request__actions button'), ['Dismiss'], 'All that’s left to do');
  await people({ reports: { waiting: [], done: [MINE] } });
  assert(texts('.chat-requests-row .chat-two').at(-1) === 'ReportsNothing waiting' && texts('.chat-requests').join().includes('No report is waiting.'), 'With none waiting the ones suspended are still there');
}

export async function settings(): Promise<void> {
  flushSync(() => root.render(<div className="settings-fixture" style={{ height: '100%', overflow: 'auto' }}><ChatSettings /></div>));
  await until(() => document.querySelector('.chat-server .chat-good') !== null, 'The server');
  await click(textButton('Email the admins'));
  same(opened, ['mailto:admins@example.com'], 'Whom it goes to');
  await click(element('[aria-label="Cover offensive messages from people who aren’t friends"]'));
  assert(last('settings')?.privacy.cover === false, 'Not covered any more');
}

export async function suspended(): Promise<void> {
  flushSync(() => root.render(<ChatsPage />));
  await tell({ kind: 'link', link: 'suspended' });
  await click(textButton('Try again'));
  assert(element('.chat-none > p').textContent === 'An admin suspended your account. If that’s a mistake, write to admins@example.com.' && tries === 1, 'Someone suspended is told so, and may try again');
  await tell({ kind: 'link', link: 'connected' });
  assert(document.querySelector('.chat-list') !== null, 'Let back in, their chats are there');
}
