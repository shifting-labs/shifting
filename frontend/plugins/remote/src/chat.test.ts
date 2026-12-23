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
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { expect, it } from 'vitest';
import { applyChat, checkedChatAction, NO_CHAT, receivedChat, type ChatEvent, type ChatMessage, type ChatPeople, type ChatState } from './chat';

const TALK = '3f2504e0-4f89-41d3-9a0c-0305e82c3310';
const JANE = { id: 1002, login: 'jane-example' };
const SAM = { id: 1003, login: 'sam-example' };
const id = (number: number) => `3f2504e0-4f89-41d3-9a0c-${String(number).padStart(12, '0')}`;
const message = (number: number, change = number, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: id(number), number, change, from: SAM, text: `Message ${number}`, reaches: [], sentAt: 1_000 + number, deleted: false, reactions: [], ...more });
const talk = (more: object = {}): ChatEvent => ({ kind: 'conversation', id: TALK, status: 'open', members: [{ github: JANE, read: 0 }, { github: SAM }], unread: 0, mentions: 0, muted: false, pinned: false, ...more });
const page = (messages: ChatMessage[], gap = false): ChatEvent => ({ kind: 'messages', conversation: TALK, messages, gap });
const asked = (messages: ChatMessage[], before: number, thread?: string): ChatEvent => ({ kind: 'messages', conversation: TALK, thread, messages, gap: false, before });
const run = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, index) => message(from + index));
const apply = (state: ChatState, ...events: ChatEvent[]) => events.reduce(applyChat, state);
const numbers = (state: ChatState) => state.conversations[TALK].messages.map(each => each.number);
/** Caught up with messages 11 to 60, of a longer conversation. */
const started = apply(NO_CHAT, { kind: 'link', link: 'connected' }, { kind: 'run' }, talk(), page(run(11, 60), true), { kind: 'caughtUp' });

const folder = path.resolve(__dirname, '../../../../remote/protocol/examples/chat');

it('reads every example of the protocol, and sends only what the server takes', () => {
  const fromServer = ['found', 'state', 'conversation', 'messages', 'caughtUp', 'group', 'gone', 'linked', 'looked', 'pins', 'searched'];
  const names = readdirSync(folder).map(name => name.replace('.json', ''));
  expect(names).toEqual(expect.arrayContaining([...fromServer, 'send', 'catchUp']));
  for (const name of names) {
    const { frame } = JSON.parse(readFileSync(path.join(folder, `${name}.json`), 'utf8')) as { frame: { kind: string } };
    const read = fromServer.includes(name) ? receivedChat(frame) : checkedChatAction(frame);
    // Main itself says what this Mac works in and holds, so the window can't.
    if (['repositories', 'catchUp'].includes(name)) expect(read, name).toBeNull();
    else expect(JSON.stringify(read).toLowerCase().length, name).toBe(JSON.stringify(frame).length);
  }
  // A field a later server adds is left out; one missing or of another kind drops the frame.
  expect(receivedChat({ kind: 'caughtUp', later: 1 })).toEqual({ kind: 'caughtUp' });
  for (const odd of [null, 'caughtUp', { kind: 'typing' }, { kind: 'constructor' }, { kind: 'conversation', id: TALK }, { kind: 'found', query: 'jane', people: [{ github: JANE }] }]) {
    expect(receivedChat(odd), JSON.stringify(odd)).toBeNull();
  }
  const send = { kind: 'send', id: id(1), conversation: TALK, text: 'Hi' };
  expect(checkedChatAction({ ...send, text: 'Two\nlines\tand 👍' })).not.toBeNull();
  for (const refused of [{ ...send, githubID: 1003 }, { kind: 'send', id: id(1), text: 'Hi' }, { ...send, text: ' \n' }, { ...send, text: 'a'.repeat(8001) }, { ...send, text: 'be\u0007ep' },
    { ...send, text: '\ud83d' }, { ...send, id: 'one' }, { ...send, later: 1 }, { kind: 'report', reason: 'spam', block: true }, { kind: 'report', message: id(1), githubID: 1003, reason: 'spam', block: true },
    { kind: 'report', message: id(1), reason: 'rude', block: true }, { kind: 'judge', report: id(1), verdict: 'ban' }, { kind: 'ask', githubID: 0 }, { kind: 'ask', githubID: 1003, note: '' }, { kind: 'read', conversation: TALK, number: 0 },
    { kind: 'find', query: 'a b' }, { kind: 'react', id: id(1), emoji: '👍 ', on: true }, { kind: 'settings', privacy: { messages: 'shared', requests: 'friends', findable: true, receipts: true },
      notifications: { direct: true, mentions: true, groups: false, showText: false } },
    { kind: 'rename', id: TALK, name: ' Harbor' }, { kind: 'rename', id: TALK, name: 'Har\nbor' }, { kind: 'addPeople', group: TALK, githubIDs: [] }, { kind: 'link', group: TALK, days: 31 },
    { kind: 'join', code: 'short' }, { kind: 'search', query: ' ', page: 0 }, { kind: 'search', query: 'a'.repeat(101), page: 0 }, { kind: 'search', query: 'wait', page: -1 }, { kind: 'posted', id: id(1), url: 'https://example.com/example/harbor/pull/482#discussion_r1' }]) {
    expect(checkedChatAction(refused), JSON.stringify(refused)).toBeNull();
  }
});

it('leaves out what it can’t read, and nothing that came with it', () => {
  const lists = { state: ['friends', 'incoming', 'outgoing', 'blocked'], messages: ['messages'], pins: ['pins'], searched: ['hits'] };
  for (const [name, keys] of Object.entries(lists)) {
    const { frame } = JSON.parse(readFileSync(path.join(folder, `${name}.json`), 'utf8')) as { frame: Record<string, unknown[]> };
    const read = receivedChat(frame);
    for (const key of keys) {
      expect(receivedChat({ ...frame, [key]: [{ id: 'one' }, ...frame[key]] }), key).toEqual(name === 'messages' ? { ...read, skipped: 1 } : read);
      expect(receivedChat({ ...frame, [key]: { 0: frame[key][0] } }), key).toBeNull();
    }
  }
  // To an admin a report counts as long as one who made it can be read.
  const { frame: state } = JSON.parse(readFileSync(path.join(folder, 'state.json'), 'utf8')) as { frame: { reports: NonNullable<ChatPeople['reports']> } };
  const [first, ...rest] = state.reports.waiting;
  const odd = { id: 'one' } as never;
  expect(receivedChat({ ...state, reports: { waiting: [odd, { ...first, by: [odd] }, { ...first, by: [odd, ...first.by] }, ...rest], done: [odd, ...state.reports.done] } })).toEqual(receivedChat(state));
  // A no-break space isn't blank to every server.
  const request = (note: string) => ({ id: id(1), person: { github: SAM, shared: 0 }, note, askedAt: 1 });
  const { frame } = JSON.parse(readFileSync(path.join(folder, 'state.json'), 'utf8')) as { frame: object };
  expect(receivedChat({ ...frame, incoming: [request('\u00a0'), request('Hello')] })).toMatchObject({ incoming: [request('Hello')] });
  expect(receivedChat({ kind: 'messages', conversation: TALK, gap: false, messages: [message(1, 1, { text: '\u00a0' })] })).toMatchObject({ messages: [{ number: 1 }] });
});

it('still asks for older messages where it can’t read one of a full page', () => {
  const full = (from: number, more: object) => {
    const messages = run(from, from + 49).map(each => each.number === from + 9 ? { ...each, event: 'called' } : each);
    return receivedChat({ kind: 'messages', conversation: TALK, gap: false, messages, ...more }) as ChatEvent;
  };
  expect(apply(started, full(61, { gap: true })).conversations[TALK]).toMatchObject({ whole: false });
  const far = apply(started, page(run(111, 160), true));
  const older = apply(far, full(61, { before: 111 }));
  expect(numbers(older)).toHaveLength(99);
  expect(older.conversations[TALK].whole).toBe(false);
  const open = apply(far, { kind: 'loading', conversation: TALK, thread: id(120) }, full(61, { before: 111, thread: id(120) }));
  expect(open.conversations[TALK].threads[id(120)].whole).toBe(false);
});

it('keeps messages in order, each as its latest change left it', () => {
  const later = apply(started, page([message(62, 62)]), page([message(61, 61)]), page([message(20, 64, { text: 'Edited' })]), page([message(20, 63, { text: 'Older words' })]));
  expect(numbers(later).slice(-3)).toEqual([60, 61, 62]);
  expect(later.conversations[TALK].messages.find(each => each.number === 20)?.text).toBe('Edited');
  expect(later.conversations[TALK].change).toBe(64);
});

it('puts an older page before what it holds, and leaves out news of a message it doesn’t hold', () => {
  // Message 3 changed while its page is asked for: without the ones between, it would hide that they're missing.
  const waiting = apply(started, { kind: 'loading', conversation: TALK }, page([message(3, 61, { text: 'Edited' })]));
  expect(numbers(waiting)[0]).toBe(11);
  expect(waiting.conversations[TALK]).toMatchObject({ loading: true, whole: false, change: 61 });
  // Message 5 changed too, before this Mac knew the chat: no news of it ever comes, and its page isn't news of it either.
  const answered = apply(waiting, asked([1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map(number => message(number, number === 3 ? 61 : number === 5 ? 70 : number)), 11));
  expect(numbers(answered)).toHaveLength(60);
  expect(answered.conversations[TALK]).toMatchObject({ loading: false, whole: true, change: 61 });
});

it('holds the messages around one far back until they meet the newest', () => {
  const far = apply(NO_CHAT, { kind: 'link', link: 'connected' }, { kind: 'run' }, talk(), page(run(501, 550), true), { kind: 'caughtUp' });
  const held = (state: ChatState) => {
    const { messages, past, whole, loading } = state.conversations[TALK];
    return [past && [past.messages[0].number, past.messages.at(-1)?.number, past.end, past.whole], messages[0].number, whole, loading];
  };
  // Jumped to 100: the page around it stands apart, grows both ways, and keeps up with news of what it holds.
  const jumped = apply(far, { kind: 'loading', conversation: TALK }, asked(run(76, 125), 126));
  expect(held(jumped)).toEqual([[76, 125, 126, false], 501, false, false]);
  const grown = apply(jumped, asked(run(26, 75), 76), asked(run(126, 175), 176), page([message(100, 560, { text: 'Edited' }), message(300, 561), message(551, 562)]));
  expect(held(grown)).toEqual([[26, 175, 176, false], 501, false, false]);
  expect(grown.conversations[TALK].past?.messages).toHaveLength(150);
  expect(grown.conversations[TALK].past?.messages.find(each => each.number === 100)?.text).toBe('Edited');
  expect(numbers(grown).at(-1)).toBe(551);
  // Another jump, out of its reach, takes its place; the start of the conversation is a page that isn't full.
  expect(held(apply(grown, asked(run(1, 20), 21)))).toEqual([[1, 20, 21, true], 501, false, false]);
  // Numbers skip where a thread's messages are, so a page can reach further than its last message.
  const met = apply(grown, asked([...run(152, 200), message(490)], 501));
  expect(held(met)).toEqual([null, 26, false, false]);
  expect(numbers(met).slice(-3)).toEqual([549, 550, 551]);
  // Too much missed: nothing says what changed in it.
  expect(held(apply(grown, { kind: 'run' }, talk(), page(run(701, 750), true), { kind: 'caughtUp' }))).toEqual([null, 701, false, false]);
});

it('keeps what’s pinned as it stands now, and what a search found a page at a time', () => {
  const pin = (number: number) => ({ message: message(number), by: SAM, at: number });
  const pinned = apply(started, { kind: 'pins', conversation: TALK, pins: [pin(40), pin(5)] });
  // Message 5 isn't held here, and is still pinned.
  const later = apply(pinned, page([message(5, 61, { text: 'Edited' }), message(40, 62, { text: '', deleted: true })]));
  expect(later.conversations[TALK].pins.map(each => each.message.text)).toEqual(['Edited']);
  expect(apply(later, { kind: 'pins', conversation: TALK, pins: [] }).conversations[TALK].pins).toEqual([]);

  const found = (query: string, page: number, messages: ChatMessage[], within?: string): ChatEvent =>
    ({ kind: 'searched', query, in: within, page, hits: messages.map(each => ({ conversation: TALK, message: each })), more: true });
  const searched = apply(started, found('wait', 0, [message(60), message(50)]), found('wait', 1, [message(50), message(40)]), found('other', 2, [message(1)]), found('wait', 0, [message(20)], TALK));
  expect(searched.searched.everywhere?.hits.map(hit => hit.message.number)).toEqual([60, 50, 40]);
  expect(searched.searched.within?.hits.map(hit => hit.message.number)).toEqual([20]);
});

it('catches up from the last change it surely holds', () => {
  // Message 70 comes before the server got to what was missed, and the connection drops again.
  const cut = apply(started, { kind: 'run' }, talk(), page([message(70, 70)]));
  expect(cut.conversations[TALK].change).toBe(60);
  const caught = apply(cut, { kind: 'run' }, talk(), page([message(5, 66, { text: 'Edited' }), message(61, 61), message(70, 70)]), { kind: 'caughtUp' });
  expect(numbers(caught).slice(0, 1)).toEqual([11]);
  expect(numbers(caught).slice(-3)).toEqual([60, 61, 70]);
  expect(caught.conversations[TALK].change).toBe(70);
  // Too much missed: what's held before the newest page goes, since the ones between aren't there.
  const far = apply(started, { kind: 'run' }, talk(), page(run(101, 150), true), { kind: 'caughtUp' });
  expect(numbers(far)[0]).toBe(101);
  // One the server no longer lists is gone, as is one hidden here or on another device.
  expect(apply(started, { kind: 'run' }, { kind: 'caughtUp' }).conversations).toEqual({});
  expect(apply(started, talk({ status: 'hidden' })).conversations).toEqual({});
  // Without members it's over: they left the server, whatever a search said before.
  const found = apply(started, { kind: 'found', query: 'sam', people: [{ github: SAM, shared: 1, askable: false }] });
  expect(apply(found, talk({ status: 'hidden' })).found).not.toBeNull();
  expect(apply(found, talk({ status: 'hidden', members: [] }))).toMatchObject({ conversations: {}, found: null });
});

it('holds a message until the server sends it back', () => {
  const sending = apply(started, { kind: 'sending', message: { id: id(61), conversation: TALK, text: 'Hi', sentAt: 1 } });
  expect(sending.outbox).toHaveLength(1);
  const unsent = apply(sending, { kind: 'unsent', id: id(61) });
  expect(unsent.outbox[0].unsent).toBe(true);
  // Trying again starts the wait again.
  expect(apply(unsent, { kind: 'sending', message: { id: id(61), conversation: TALK, text: 'Hi', sentAt: 1 } }).outbox).toEqual(sending.outbox);
  expect(apply(unsent, { kind: 'discard', id: id(61) }).outbox).toEqual([]);
  const echoed = apply(sending, page([message(61, 61, { from: JANE, text: 'Hi' })]));
  expect(echoed.outbox).toEqual([]);
  expect(numbers(echoed).at(-1)).toBe(61);
  expect(apply(echoed, { kind: 'link', link: 'off' })).toEqual({ ...NO_CHAT, link: 'off' });
});

it('keeps a topic apart from its threads, and a group until it’s gone', () => {
  const HARBOR = id(900);
  const topic = (last: number, more: object = {}): ChatEvent => talk({ members: [{ github: JANE, read: 0 }], topic: { group: HARBOR, name: 'example/harbor#482', last }, ...more });
  const group: ChatEvent = { kind: 'group', id: HARBOR, name: 'example/harbor', general: id(901), people: [{ github: JANE, admin: true }], muted: false, pinned: false };
  const under = (number: number, change = number, more: Partial<ChatMessage> = {}) => message(number, change, { thread: id(11), ...more });
  const caught = apply(NO_CHAT, { kind: 'link', link: 'connected' }, { kind: 'run' }, group, topic(63), page(run(11, 60), true), { kind: 'caughtUp' });
  expect(caught.conversations[TALK]).toMatchObject({ latest: 63, threads: {} });
  // News of a thread nobody opened here only counts as heard; the message it's under says how many replies it has.
  const replies = { count: 1, lastNumber: 64, lastAt: 1, people: [SAM] };
  const news = apply(caught, topic(64), page([message(11, 64, { replies }), under(64, 65)]));
  expect(numbers(news)).toHaveLength(50);
  expect(news.conversations[TALK]).toMatchObject({ change: 65, latest: 64, threads: {}, whole: false });
  expect(news.conversations[TALK].messages[0].replies).toEqual(replies);
  // Opened, it's asked for: what comes meanwhile and its page end up in order, and the topic's own page is untouched.
  const open = apply(news, { kind: 'loading', conversation: TALK, thread: id(11) }, page([under(65, 67)]), asked([under(64, 65)], 65, id(11)));
  expect(open.conversations[TALK].threads[id(11)]).toMatchObject({ whole: true, loading: false });
  expect(open.conversations[TALK].threads[id(11)].messages.map(each => each.number)).toEqual([64, 65]);
  expect(numbers(open)).toHaveLength(50);
  // A resend of a message in a thread says nothing about the topic's older messages.
  expect(apply(open, page([under(65, 67)])).conversations[TALK].whole).toBe(false);
  // A gap may have skipped replies, so the thread is asked for again.
  expect(apply(open, { kind: 'run' }, group, topic(200), page([message(200)], true), { kind: 'caughtUp' }).conversations[TALK].threads).toEqual({});
  // Left, here or on another device, or while away: the group and its topics go.
  expect(apply(open, { kind: 'gone', group: HARBOR })).toMatchObject({ groups: {}, conversations: {} });
  expect(apply(open, { kind: 'run' }, { kind: 'caughtUp' })).toMatchObject({ groups: {}, conversations: {} });
});
