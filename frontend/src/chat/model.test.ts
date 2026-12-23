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
import { expect, it } from 'vitest';
import { NO_CHAT, type ChatConversation, type ChatMessage, type ChatPeople, type ChatState } from '@shifting/remote/contracts';
import { cpuTime } from '../fixtures/cpuTime';
import { topicAbout } from './links';
import { canReport, CHAT_ROUTE, chatList, cleaned, conversationWith, dayLabel, eventText, friendsWithout, groupLink, joinCode, keptWords, listTime, logRows, peopleHere, person, placeOf, preview, topicsOf, typedLogin, waitingCount, wordsOf, type ListFilter } from './model';
import type { ReviewLine } from './reviewLines';

const JANE = { id: 1002, login: 'jane-example' };
const SAM = { id: 1003, login: 'sam-example' };
const LEE = { id: 1005, login: 'lee-example' };
const NOON = new Date('2026-12-22T12:00').getTime();
const MINUTE = 60_000;
const message = (number: number, sentAt: number, from = SAM, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: `message-${number}`, number, change: number, from, text: `Message ${number}`, sentAt, deleted: false, reaches: [], reactions: [], ...more });
const talk = (withWhom: typeof SAM, messages: ChatMessage[], more: Partial<ChatConversation> = {}): ChatConversation => ({ id: `with-${withWhom.login}`, status: 'open',
  members: [{ github: JANE, read: 0 }, { github: withWhom }], unread: 0, mentions: 0, muted: false, pinned: false, pins: [], messages, whole: true, loading: false, past: null, threads: {}, latest: 0, change: 0, heard: 0, listed: true, ...more });
const state = (...conversations: ChatConversation[]): ChatState => ({ ...NO_CHAT, link: 'connected', conversations: Object.fromEntries(conversations.map(each => [each.id, each])),
  people: { privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: false },
    friends: [{ github: SAM, shared: 2 }, { github: LEE, shared: 0 }], incoming: [], outgoing: [], blocked: [] } });

it('lists chats newest first, apart from requests, and friends you have none with', () => {
  const held = state(talk(SAM, [message(1, NOON - MINUTE)], { unread: 2 }), talk({ id: 1007, login: 'kim-example' }, [message(1, NOON)], { muted: true, unread: 5 }),
    talk({ id: 1008, login: 'ann-example' }, [message(1, NOON)], { status: 'request', unread: 1 }));
  expect(chatList(held, 'all', '').map(each => each.name)).toEqual(['kim-example', 'sam-example']);
  expect(chatList(held, 'unread', ' SAM').map(each => each.name)).toEqual(['sam-example']);
  expect(friendsWithout(held, '').map(each => each.github.login)).toEqual(['lee-example']);
  // Two unread, and one request; a muted chat adds nothing.
  expect(waitingCount(held)).toBe(3);
  expect(preview(null, talk(SAM, [message(1, NOON, JANE, { text: 'Thanks,\nmerged' })]))).toBe('You: Thanks, merged');
  expect(preview(null, talk(SAM, [message(1, NOON, SAM, { text: '', deleted: true })]))).toBe('Message deleted');
  expect(preview(null, talk(SAM, [message(1, NOON, SAM, { event: 'added', text: 'lee-example, jane-example' })]))).toBe('sam-example added lee-example, you');
  // Between two, whoever joined came to the server with the other's invite. The list has their name right above.
  const [theirs, mine] = [message(1, NOON, SAM, { event: 'joined', text: 'jane-example' }), message(1, NOON, JANE, { event: 'joined', text: 'sam-example' })];
  expect([theirs, mine].map(each => preview(null, talk(SAM, [each])))).toEqual(['Joined with your invite', 'You joined with sam-example’s invite']);
  expect([theirs, mine].map(each => eventText(each, JANE, true))).toEqual(['sam-example joined with your invite', 'You joined with sam-example’s invite']);
});

it('lists a group once, for all its topics, and what calls for you in it', () => {
  const topic = (id: string, name: string, messages: ChatMessage[], more: Partial<ChatConversation> = {}) =>
    ({ ...talk(JANE, messages, more), id, members: [{ github: JANE, read: 0 }], topic: { group: 'harbor', name, last: messages.length } });
  const held = state(talk(SAM, [message(1, NOON - 5 * MINUTE)]), topic('general', 'General', [message(1, NOON - 9 * MINUTE, LEE, { event: 'joined', text: 'sam-example' })], { unread: 1 }),
    topic('pull', 'harbor/mirror#482 Cap the wait', [message(1, NOON - MINUTE, SAM, { text: 'Merged' })], { unread: 4, mentions: 1 }), topic('new', 'Release 1.8', []));
  held.groups = { harbor: { id: 'harbor', name: 'harbor/mirror', general: 'general', people: [{ github: { id: 1009, login: 'max-example' }, admin: true }], muted: false, pinned: false, listed: true } };
  const rows = (show: ListFilter, typed = '') => chatList(held, show, typed).map(each => [each.name, each.unread, preview(held.people, each.latest)]);
  expect(rows('all')).toEqual([['harbor/mirror', 5, 'sam-example: Merged'], ['sam-example', 0, 'Message 1']]);
  expect([rows('people'), rows('groups'), rows('unread'), rows('all', 'release')].map(each => each.map(([name]) => name))).toEqual([['sam-example'], ['harbor/mirror'], ['harbor/mirror'], ['harbor/mirror']]);
  expect(topicsOf(held, held.groups.harbor).map(each => each.id)).toEqual(['general', 'new', 'pull']);
  // Found by a topic's name, it's that topic; a message in one says which.
  expect(chatList(held, 'all', 'cap the')[0].named?.id).toBe('pull');
  expect(['general', 'pull', 'new'].map(each => placeOf(held, held.conversations[each]))).toEqual(['harbor/mirror · General', 'harbor/mirror · #482', 'harbor/mirror · Release 1.8']);
  // Muted, only what reaches you counts.
  for (const each of Object.values(held.conversations)) each.muted = true;
  expect([rows('groups')[0][1], waitingCount(held)]).toEqual([1, 1]);
  expect(preview(held.people, held.conversations.general)).toBe('lee-example joined with a link from sam-example');
  expect(preview(held.people, held.conversations.new)).toBe('No messages yet');
  // Its topics aren't chats with someone, and the people in it can be written to.
  expect(conversationWith(held, JANE.id)).toBeUndefined();
  expect(person(held, 1009)).toEqual({ github: { id: 1009, login: 'max-example' } });
});

it('keeps from you what you reported, who you blocked in a group, and a stranger’s offensive words, and says why', () => {
  const topic = { topic: { group: 'harbor', name: 'General', last: 9 }, members: [{ github: JANE }] };
  const known = { ...state().people as ChatPeople, friends: [{ github: LEE, shared: 0 }], blocked: [{ github: SAM, shared: 2 }], reported: [{ message: 'message-3', standing: 'left' as const }, { message: 'message-4', standing: 'waiting' as const }] };
  const kept = (from: typeof SAM, more: Partial<ChatMessage> = {}, number = 1, where = topic) => keptWords(known, where, message(number, NOON, from, more));
  expect([kept(SAM), kept(SAM, {}, 3), kept(LEE, {}, 4)]).toEqual(['You blocked them.', 'You reported this message. An admin looked and left it.', 'You reported this message. An admin will look at it.']);
  const stranger = { id: 1009, login: 'max-example' };
  expect([kept(stranger, { offensive: true }), kept(stranger), kept(LEE, { offensive: true }), kept(JANE, { offensive: true }), kept(SAM, { deleted: true })]).toEqual(['This may be offensive.', null, null, null, null]);
  expect(keptWords({ ...known, privacy: { ...known.privacy, cover: false } }, topic, message(1, NOON, stranger, { offensive: true }))).toBeNull();
  // With them alone what they wrote stays: they can't write more, and it's your chat.
  expect(kept(SAM, {}, 1, talk(SAM, []) as never)).toBeNull();
  expect(preview(known, { ...talk(JANE, [message(1, NOON)]), ...topic, members: [{ github: JANE }] })).toBe('sam-example: You blocked them.');

  // Reports need an admin who isn't the one reported, and one message is reported once.
  expect([canReport(known, SAM), canReport({ ...known, admins: [SAM.id] }, SAM), canReport({ ...known, admins: [SAM.id, LEE.id] }, SAM), canReport({ ...known, admins: [LEE.id] }, SAM, 'message-4')]).toEqual([false, false, true, false]);
  const report = { id: 'one', about: SAM, joinedAt: 0, groups: 1, suspended: false, subject: 'person' as const, said: [], by: [{ github: LEE, reason: 'spam' as const, at: 1 }] };
  expect(waitingCount({ ...state(), people: { ...known, reports: { waiting: [report], done: [] } } })).toBe(1);
});

it('reads a group’s link wherever it stands, and a topic’s pull request from its name', () => {
  const code = 'AbCdEfGhIjKlMnOpQrStUv';
  expect(joinCode(`Come in: ${groupLink(code)}.`)).toBe(code);
  for (const text of ['', code, `shifting://group/${code}x`, 'shifting://join?server=example.com']) expect(joinCode(text), text).toBeNull();
  expect(topicAbout('harbor/mirror#482 Cap the wait')).toMatchObject({ short: '#482 Cap the wait', reference: { owner: 'harbor', repo: 'mirror', number: 482 } });
  expect(['Release 1.8', 'After harbor/mirror#482', '#482'].map(topicAbout)).toEqual([null, null, null]);
});

it('finds people you know here who can’t be searched for, so none of them looks like they aren’t here', () => {
  const held = state(talk({ id: 1007, login: 'kim-example' }, []));
  held.found = { query: 'example', people: [{ github: SAM, shared: 2, askable: false }] };
  expect(peopleHere(held, 'example').map(each => [each.github.login, each.shared])).toEqual([['sam-example', 2], ['lee-example', 0], ['kim-example', undefined]]);
  expect(peopleHere(held, 'LEE')).toHaveLength(1);
});

it('says when, by how long ago', () => {
  const day = 24 * 60 * MINUTE;
  expect([0, 1, 3].map(days => dayLabel(NOON - days * day, NOON))).toEqual(['Today', 'Yesterday', 'Saturday']);
  expect(dayLabel(NOON - 30 * day, NOON)).toBe('Nov 22');
  expect(listTime(NOON, NOON)).toMatch(/^12:00/);
  expect([1, 3, 400].map(days => listTime(NOON - days * day, NOON))).toEqual(['Yesterday', 'Sat', 'Nov 17, 2025']);
});

it('puts days, new messages and one person’s run of messages in the log, and what’s on its way last', () => {
  const rows = logRows([message(1, NOON - 1440 * MINUTE), message(2, NOON - 1439 * MINUTE), message(3, NOON - 10 * MINUTE), message(4, NOON - 4 * MINUTE),
    message(5, NOON - 3 * MINUTE, SAM, { replyTo: 'message-1' })], [{ id: 'mine', text: 'On it', sentAt: NOON, unsent: true }], JANE, 3, NOON);
  expect(rows.map(row => [row.day, row.isNew, row.continued])).toEqual([['Yesterday', false, false], [undefined, false, true], ['Today', false, false],
    [undefined, true, false], [undefined, false, false], [undefined, false, false]]);
  expect(rows.at(-1)).toMatchObject({ message: { id: 'mine', from: JANE, text: 'On it' }, outgoing: { unsent: true } });
  // Your own words are never new to you.
  expect(logRows([message(9, NOON, JANE)], [], JANE, 3, NOON)[0].isNew).toBe(false);
});

it('puts what happened on GitHub between the messages around it', () => {
  const line = (id: string, at: number): ReviewLine => ({ id, who: 'sam-example', did: 'APPROVED', at, reference: { kind: 'pull', owner: 'harbor', repo: 'mirror', number: 482, href: '' }, pull: { state: 'open', draft: false }, uncounted: false });
  const rows = logRows([message(1, NOON - 9 * MINUTE), message(2, NOON - 6 * MINUTE), message(3, NOON - 5 * MINUTE)], [{ id: 'mine', text: 'On it', sentAt: NOON, unsent: false }], JANE, 9, NOON,
    [line('one', NOON - 8 * MINUTE), line('two', NOON - 7 * MINUTE), line('three', NOON - MINUTE)]);
  expect(rows.map(row => [row.message.id, row.continued])).toEqual([['message-1', false], ['one', false], ['two', false], ['message-2', false], ['message-3', true], ['three', false], ['mine', false]]);
});

it('says a message in plain words on one line', () => {
  for (const [text, words] of [['**One** thing on the `backoff`,\nsee [the *docs*](https://example.com/a_b)', 'One thing on the backoff, see the docs'], ['> quoted\n\n- first\n- second', 'quoted first second'],
    ['Cap `max_wait_ms` in harbor/mirror#482, not https://github.com/harbor/mirror/pull/9', 'Cap max_wait_ms in #482, not #9'], ['Before I approve:\nhttps://github.com/harbor/mirror/pull/482#discussion_r7', 'Before I approve: #482'], ['```ts\nconst a = b * c * d;\n```', 'const a = b * c * d;'], ['2 * 3 * 4 is __not__ a_b_c', '2 * 3 * 4 is not a_b_c'], ['# Plan\n1. ~~Wait~~ go', 'Plan 1. Wait go']]) {
    expect(wordsOf({ text })).toBe(words);
  }
  expect(wordsOf({ text: '', deleted: true })).toBe('Message deleted');
});

it.each(['\n', '[', '![', ' \n', '`a '])('says one made to be slow at once: %j', piece => {
  const text = `a${piece.repeat(32_000 / piece.length)}b`;
  expect(cpuTime(() => expect(wordsOf({ text })).toMatch(/^a.*b$/))).toBeLessThan(100);
});

it('reads a username however it’s pasted, and words without what the server turns away', () => {
  for (const typed of ['jane-example', ' @jane-example ', 'https://github.com/jane-example/', 'github.com/jane-example']) expect(typedLogin(typed), typed).toBe('jane-example');
  for (const typed of ['', 'Jane Example', 'https://github.com/example/harbor', '-jane']) expect(typedLogin(typed), typed).toBeNull();
  expect(cleaned('  \u001b[31mred\u0007\tand\nplain \ud83d')).toBe('[31mred\tand\nplain');
  expect(['#/chats', '#/chats/requests', '#/chats/1003', '#/chats/0', '#/chats/jane', '#/chats/join/short', '#/chats/topic/0b1c2d3e-1111-4222-8333-444455556666'].map(route => CHAT_ROUTE.exec(route)?.[1] ?? CHAT_ROUTE.test(route)))
    .toEqual([true, 'requests', '1003', false, false, false, 'topic/0b1c2d3e-1111-4222-8333-444455556666']);
});
