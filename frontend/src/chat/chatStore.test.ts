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
import { afterEach, expect, it, vi } from 'vitest';
import { applyChat, NO_CHAT, type ChatEvent, type ChatSnapshot, type ChatUpdate } from '@shifting/remote/contracts';
import { turnOnChat } from './chatStore';

afterEach(() => { vi.unstubAllGlobals(); });

const people = (messages: 'friends' | 'shared'): ChatEvent => ({ kind: 'state', privacy: { messages, requests: 'anyone', findable: false, receipts: true },
  notifications: { direct: true, mentions: true, groups: false, showText: false }, friends: [], incoming: [], outgoing: [], blocked: [] });

it('starts from what main holds, takes no update twice, and says who may message you as soon as the server answers', async () => {
  let tell: (update: ChatUpdate) => void = () => undefined;
  const snapshot = Promise.withResolvers<ChatSnapshot>();
  const chat = vi.fn(() => Promise.resolve());
  vi.stubGlobal('window', { bridge: { chat, turnChat: () => Promise.resolve(null), getChat: () => snapshot.promise, onChat: (callback: typeof tell) => { tell = callback; return () => undefined; } } });
  await turnOnChat('friends');
  await Promise.resolve();
  // Main told of these while the window asked for its state: the first is in it already, so only the second adds to it.
  tell({ number: 4, events: [people('shared')] });
  tell({ number: 5, events: [{ kind: 'link', link: 'connected' }] });
  snapshot.resolve({ number: 4, state: applyChat(NO_CHAT, { kind: 'link', link: 'connecting' }) });
  await vi.waitFor(() => tell({ number: 5, events: [people('shared')] }));
  await new Promise(done => setTimeout(done, 0));
  expect(chat).not.toHaveBeenCalled();
  tell({ number: 6, events: [people('shared')] });
  expect(chat.mock.calls).toEqual([[{ kind: 'settings', privacy: { messages: 'friends', requests: 'anyone', findable: false, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: false } }]]);
  // Once said, a later change is the person's own.
  tell({ number: 7, events: [people('shared')] });
  expect(chat).toHaveBeenCalledOnce();
});
