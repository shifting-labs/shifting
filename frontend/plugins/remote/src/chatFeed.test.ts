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
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { applyChat, type ChatState, type ChatUpdate } from './chat';
import { ChatFeed, type ChatFeedHost } from './chatFeed';

const TALK = '3f2504e0-4f89-41d3-9a0c-0305e82c3310';
const WORDS = '3f2504e0-4f89-41d3-9a0c-0305e82c3399';
const JANE = { id: 1002, login: 'jane-example' };
const SAM = { id: 1003, login: 'sam-example' };
const people = { kind: 'state', privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: true },
  friends: [], incoming: [], outgoing: [], blocked: [] };
const talk = (more: object = {}) => ({ kind: 'conversation', id: TALK, status: 'open', members: [{ github: JANE, read: 0 }, { github: SAM, read: 0 }], unread: 1, mentions: 0, muted: false, pinned: false, ...more });
const messages = (number: number, from = SAM, more: object = {}) => ({ kind: 'messages', conversation: TALK, gap: false,
  messages: [{ id: `3f2504e0-4f89-41d3-9a0c-${String(number).padStart(12, '0')}`, number, change: number, from, text: `Message ${number} 👋`, reaches: [], sentAt: 1, deleted: false, reactions: [], ...more }] });

/** A helper that hands chat over as the real one does: what waits as bytes, a few at a time, so frames and characters are cut anywhere. */
function connect() {
  let waiting = Buffer.alloc(0);
  let state = 'connecting';
  let run: string | undefined;
  const sent: { kind: string; [field: string]: unknown }[] = [];
  const helper = vi.fn<Parameters<ChatFeedHost['helper']>, ReturnType<ChatFeedHost['helper']>>(async (operation, payload) => {
    if (operation === 'chatSend') {
      if (state !== 'connected') throw new Error('Chat isn’t connected now.');
      sent.push((JSON.parse((payload as { frame: string }).frame) as { frame: { kind: string } }).frame);
      return {};
    }
    const frames = waiting.subarray(0, 37);
    waiting = waiting.subarray(37);
    return { chat: { state, run, frames: frames.toString('base64') }, moreChanges: waiting.length > 0 };
  });
  const updates: ChatUpdate[] = [];
  const notify = vi.fn<Parameters<ChatFeedHost['notify']>, void>();
  const feed = new ChatFeed({ helper, changed: update => { updates.push(update); }, repositories: async () => ['Example/Harbor', 'example/harbor', 'not a name'], notify });
  const says = async (...frames: object[]) => {
    waiting = Buffer.concat([waiting, Buffer.from(frames.map(frame => `${JSON.stringify({ type: 'chat', frame })}\n`).join(''))]);
    await feed.hint();
  };
  const connected = async (id: string) => { state = 'connected'; run = id; waiting = Buffer.alloc(0); await feed.hint(); await vi.advanceTimersByTimeAsync(0); };
  return { feed, helper, sent, updates, notify, says, connected, drop: () => { state = 'connecting'; } };
}

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => { vi.useRealTimers(); });

it('says what this Mac works in and holds on each connection, and sends again what never came back', async () => {
  const { feed, sent, updates, says, connected, drop } = connect();
  // A frame of a later version is left out.
  const warned = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  await connected('one');
  expect(sent).toEqual([{ kind: 'catchUp', seen: [] }, { kind: 'repositories', repositories: ['example/harbor'] }]);
  await says(people, talk(), messages(1), { kind: 'later' }, { kind: 'caughtUp' });
  expect(feed.snapshot().state.conversations[TALK].messages[0].text).toBe('Message 1 👋');
  expect(warned).toHaveBeenCalledOnce();
  // Out of reach: the message waits, and goes once caught up again, under the same ID.
  drop();
  await feed.act({ kind: 'send', id: WORDS, conversation: TALK, text: 'Hi' });
  await vi.advanceTimersByTimeAsync(60_000);
  expect(feed.snapshot().state.outbox).toEqual([{ id: WORDS, conversation: TALK, text: 'Hi', sentAt: expect.any(Number) as number, unsent: false }]);
  await expect(feed.act({ kind: 'mute', conversation: TALK, muted: true })).rejects.toThrow('Chat isn’t connected now.');
  sent.length = 0;
  await connected('two');
  expect(sent[0]).toEqual({ kind: 'catchUp', seen: [{ conversation: TALK, change: 1 }] });
  await says(talk(), { kind: 'caughtUp' });
  await vi.advanceTimersByTimeAsync(0);
  expect(sent.at(-1)).toEqual({ kind: 'send', id: WORDS, conversation: TALK, text: 'Hi' });
  await says(messages(2, JANE, { id: WORDS }));
  expect(feed.snapshot().state.outbox).toEqual([]);
  // The window, which hears each event once, ends where main is.
  expect(updates.map(update => update.number)).toEqual(updates.map((_, index) => index + 1));
  const window = updates.flatMap(update => update.events).reduce<ChatState>(applyChat, { ...feed.snapshot().state, link: 'unknown', people: null, conversations: {}, outbox: [] });
  expect(window).toEqual(feed.snapshot().state);
  feed.close();
});

it('says a message didn’t go when the server never sends it back', async () => {
  const { feed, sent, says, connected } = connect();
  await connected('one');
  await says(people, talk(), { kind: 'caughtUp' });
  await feed.act({ kind: 'send', id: WORDS, githubID: 1005, text: 'Hi' });
  await vi.advanceTimersByTimeAsync(20_000);
  expect(feed.snapshot().state.outbox[0].unsent).toBe(true);
  // It waits for its person now, whatever the connection does.
  sent.length = 0;
  await connected('two');
  await says(people, talk(), { kind: 'caughtUp' });
  await vi.advanceTimersByTimeAsync(0);
  expect(sent.map(frame => frame.kind)).toEqual(['catchUp', 'repositories']);
  feed.discard(WORDS);
  expect(feed.snapshot().state.outbox).toEqual([]);
  await expect(feed.act({ kind: 'catchUp', seen: [] })).rejects.toThrow('Chat can’t send that.');
  feed.close();
});

it('notifies of new messages only, and as the person set it', async () => {
  const { feed, notify, says, connected } = connect();
  await connected('one');
  // What waited while Shifting was closed counts as unread, without a notification for each conversation.
  await says(people, talk(), messages(1), { kind: 'caughtUp' });
  expect(notify).not.toHaveBeenCalled();
  await says(messages(2));
  expect(notify.mock.calls).toEqual([[expect.objectContaining({ number: 2 }), expect.objectContaining({ id: TALK }), true]]);
  notify.mockClear();
  await says(messages(2, SAM, { change: 3, text: 'Edited' }), messages(4, JANE), talk({ muted: true }), messages(5), talk({ status: 'request' }), messages(6),
    talk({ members: [{ github: JANE, read: 7 }, { github: SAM }] }), messages(7), { ...people, notifications: { direct: false, mentions: true, groups: true, showText: false } }, talk(), messages(8));
  expect(notify).not.toHaveBeenCalled();
  // Missed while the connection was down, it's new when it comes.
  await says(people);
  await connected('two');
  await says(talk(), messages(9), { kind: 'caughtUp' });
  expect(notify.mock.calls).toEqual([[expect.objectContaining({ number: 9 }), expect.anything(), true]]);
  feed.close();
});

it('tells the person that someone came with their invite, once, and not of their own coming', async () => {
  const { feed, notify, says, connected } = connect();
  await connected('one');
  await says({ ...people, notifications: { ...people.notifications, showText: false } }, { kind: 'caughtUp' }, talk(), messages(1, SAM, { event: 'joined', text: 'jane-example' }));
  expect(notify.mock.calls).toEqual([[expect.objectContaining({ event: 'joined', from: SAM }), expect.objectContaining({ id: TALK }), false]]);
  await says(messages(1, SAM, { event: 'joined', text: 'jane-example', change: 2 }), messages(2, JANE, { event: 'joined', text: 'sam-example' }));
  expect(notify).toHaveBeenCalledTimes(1);
  feed.close();
});

it('notifies of what reaches the person in a group, muted or not, and of the rest only when asked', async () => {
  const { feed, notify, says, connected } = connect();
  const GROUP = '3f2504e0-4f89-41d3-9a0c-0305e82c3320';
  const topic = (last: number, muted = true) => talk({ members: [{ github: JANE, read: 0 }], topic: { group: GROUP, name: 'General', last }, muted });
  await connected('one');
  await says(people, topic(1), messages(1, SAM, { reaches: [JANE.id] }), { kind: 'caughtUp' });
  await says(topic(2), messages(2), topic(3), messages(3, SAM, { reaches: [SAM.id] }));
  expect(notify).not.toHaveBeenCalled();
  await says(topic(4), messages(4, SAM, { reaches: [JANE.id], thread: WORDS }));
  expect(notify.mock.calls.map(([message]) => message.number)).toEqual([4]);
  // A reaction to it later says nothing new.
  await says(messages(4, SAM, { reaches: [JANE.id], thread: WORDS, change: 5 }));
  await says({ ...people, notifications: { direct: true, mentions: false, groups: true, showText: true } });
  await says(topic(5), messages(5), topic(6, false), messages(6), topic(7, false), messages(7, SAM, { thread: WORDS }), topic(8, false), messages(8, SAM, { reaches: [JANE.id] }),
    topic(9, false), messages(9, SAM, { event: 'joined' }));
  expect(notify.mock.calls.map(([message]) => message.number)).toEqual([4, 6]);
  feed.close();
});

it('says nothing of someone blocked in a group, and doesn’t say words it covers', async () => {
  const { feed, notify, says, connected } = connect();
  const topic = (last: number) => talk({ members: [{ github: JANE, read: 0 }], topic: { group: '3f2504e0-4f89-41d3-9a0c-0305e82c3320', name: 'General', last } });
  const reaching = (number: number, more: object = {}) => messages(number, SAM, { reaches: [JANE.id], ...more });
  await connected('one');
  await says({ ...people, blocked: [{ github: SAM, shared: 0 }] }, topic(1), reaching(1), { kind: 'caughtUp' }, topic(2), reaching(2));
  expect(notify).not.toHaveBeenCalled();
  await says(people, topic(3), reaching(3, { offensive: true }), topic(4), reaching(4), { ...people, privacy: { ...people.privacy, cover: false } }, topic(5), reaching(5, { offensive: true }));
  expect(notify.mock.calls.map(([message, , showText]) => [message.number, showText])).toEqual([[3, false], [4, true], [5, true]]);
  feed.close();
});

it('shows chat as off without a helper, and stops looking until it’s asked', async () => {
  const { feed, helper, updates } = connect();
  helper.mockRejectedValue(new Error('This build does not include the iPhone connection helper.'));
  await feed.hint();
  expect(updates).toEqual([{ number: 1, events: [{ kind: 'link', link: 'off' }] }]);
  helper.mockClear();
  await vi.advanceTimersByTimeAsync(120_000);
  expect(helper).not.toHaveBeenCalled();
  feed.close();
});

it('asks again for what it holds once an admin says who this person is on GitHub', async () => {
  const { sent, says, connected } = connect();
  await connected('one');
  sent.length = 0;
  await says(people);
  await vi.advanceTimersByTimeAsync(0);
  expect(sent.map(frame => frame.kind)).toEqual(['catchUp', 'repositories']);
  // A later change of who's who asks for nothing.
  await says(people);
  await vi.advanceTimersByTimeAsync(0);
  expect(sent).toHaveLength(2);
});
