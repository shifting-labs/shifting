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
import { NO_CHAT, type ChatConversation, type ChatMessage, type ChatState } from '@shifting/remote/contracts';
import { topicAbout } from './links';
import { CHAT_ROUTE, chatList, cleaned, conversationWith, dayLabel, friendsWithout, groupLink, joinCode, listTime, logRows, peopleHere, person, preview, topicsOf, typedLogin, waitingCount, type ListFilter } from './model';

const JANE = { id: 1002, login: 'jane-example' };
const SAM = { id: 1003, login: 'sam-example' };
const LEE = { id: 1005, login: 'lee-example' };
const NOON = new Date('2026-12-22T12:00').getTime();
const MINUTE = 60_000;
const message = (number: number, sentAt: number, from = SAM, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: `message-${number}`, number, change: number, from, text: `Message ${number}`, sentAt, deleted: false, reaches: [], reactions: [], ...more });
const talk = (withWhom: typeof SAM, messages: ChatMessage[], more: Partial<ChatConversation> = {}): ChatConversation => ({ id: `with-${withWhom.login}`, status: 'open',
  members: [{ github: JANE, read: 0 }, { github: withWhom }], unread: 0, mentions: 0, muted: false, messages, whole: true, loading: false, threads: {}, latest: 0, change: 0, heard: 0, listed: true, ...more });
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
  expect(preview(talk(SAM, [message(1, NOON, JANE, { text: 'Thanks,\nmerged' })]))).toBe('You: Thanks, merged');
  expect(preview(talk(SAM, [message(1, NOON, SAM, { text: '', deleted: true })]))).toBe('Message deleted');
});

it('lists a group once, for all its topics, and what calls for you in it', () => {
  const topic = (id: string, name: string, messages: ChatMessage[], more: Partial<ChatConversation> = {}) =>
    ({ ...talk(JANE, messages, more), id, members: [{ github: JANE, read: 0 }], topic: { group: 'harbor', name, last: messages.length } });
  const held = state(talk(SAM, [message(1, NOON - 5 * MINUTE)]), topic('general', 'General', [message(1, NOON - 9 * MINUTE, LEE, { event: 'joined', text: 'sam-example' })], { unread: 1 }),
    topic('pull', 'harbor/mirror#482 Cap the wait', [message(1, NOON - MINUTE, SAM, { text: 'Merged' })], { unread: 4, mentions: 1 }), topic('new', 'Release 1.8', []));
  held.groups = { harbor: { id: 'harbor', name: 'harbor/mirror', general: 'general', people: [{ github: { id: 1009, login: 'max-example' }, admin: true }], muted: false, listed: true } };
  const rows = (show: ListFilter, typed = '') => chatList(held, show, typed).map(each => [each.name, each.unread, preview(each.latest)]);
  expect(rows('all')).toEqual([['harbor/mirror', 5, 'sam-example: Merged'], ['sam-example', 0, 'Message 1']]);
  expect([rows('people'), rows('groups'), rows('unread'), rows('all', 'release')].map(each => each.map(([name]) => name))).toEqual([['sam-example'], ['harbor/mirror'], ['harbor/mirror'], ['harbor/mirror']]);
  expect(topicsOf(held, held.groups.harbor).map(each => each.id)).toEqual(['general', 'new', 'pull']);
  // Muted, only what reaches you counts.
  for (const each of Object.values(held.conversations)) each.muted = true;
  expect([rows('groups')[0][1], waitingCount(held)]).toEqual([1, 1]);
  expect(preview(held.conversations.general)).toBe('lee-example joined with a link from sam-example');
  expect(preview(held.conversations.new)).toBe('No messages yet');
  // Its topics aren't chats with someone, and the people in it can be written to.
  expect(conversationWith(held, JANE.id)).toBeUndefined();
  expect(person(held, 1009)).toEqual({ github: { id: 1009, login: 'max-example' } });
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

it('reads a username however it’s pasted, and words without what the server turns away', () => {
  for (const typed of ['jane-example', ' @jane-example ', 'https://github.com/jane-example/', 'github.com/jane-example']) expect(typedLogin(typed), typed).toBe('jane-example');
  for (const typed of ['', 'Jane Example', 'https://github.com/example/harbor', '-jane']) expect(typedLogin(typed), typed).toBeNull();
  expect(cleaned('  \u001b[31mred\u0007\tand\nplain \ud83d')).toBe('[31mred\tand\nplain');
  expect(['#/chats', '#/chats/requests', '#/chats/1003', '#/chats/0', '#/chats/jane', '#/chats/join/short', '#/chats/topic/0b1c2d3e-1111-4222-8333-444455556666'].map(route => CHAT_ROUTE.exec(route)?.[1] ?? CHAT_ROUTE.test(route)))
    .toEqual([true, 'requests', '1003', false, false, false, 'topic/0b1c2d3e-1111-4222-8333-444455556666']);
});
