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
import type { BrowserWindow } from 'electron';
import type { RepositorySearchResultDto, WorkspaceDto } from '../types';
import { publicRepositories, startChat } from './chatMain';

const { shown } = vi.hoisted(() => ({ shown: [] as { title: string; body: string }[] }));
vi.mock('electron', () => ({ Notification: class {
  static isSupported = () => true;
  constructor(private readonly options: { title: string; body: string }) {}
  on = () => undefined;
  close = () => undefined;
  show() { shown.push(this.options); }
} }));
afterEach(() => { vi.useRealTimers(); });

it('names only repositories anyone on GitHub can see, asking about each once an hour', async () => {
  vi.useFakeTimers();
  const follow = (monitoredRepositoryId: number, monitoredRepo: string, webBaseUrl = 'https://github.com') =>
    ({ monitoredRepositoryId, monitoredOwner: 'example', monitoredRepo, hostingServer: { provider: 'GITHUB', webBaseUrl } }) as WorkspaceDto;
  const found: Record<string, { id: number; visibility: string }[]> = { open: [{ id: 1, visibility: 'public' }], closed: [{ id: 2, visibility: 'private' }],
    company: [{ id: 3, visibility: 'internal' }], unknown: [{ id: 4, visibility: 'unknown' }], replaced: [{ id: 99, visibility: 'public' }], gone: [] };
  const find = vi.fn(async (name: string) => {
    const repository = name.replace('example/', '');
    if (!(repository in found)) throw new Error('GitHub can’t be reached');
    return found[repository] as RepositorySearchResultDto[];
  });
  const named = publicRepositories(find);
  const here = [follow(1, 'open'), follow(2, 'closed'), follow(3, 'company'), follow(4, 'unknown'), follow(5, 'replaced'), follow(6, 'gone'), follow(7, 'unread'), follow(8, 'open', 'https://git.example.com')];
  expect(await named(here)).toEqual(['example/open']);
  expect(find).toHaveBeenCalledTimes(7);
  // The next connection asks only about the one that couldn't be read. An hour later each is asked about, since a repository can turn
  // private; while GitHub can't be reached, what it said last holds.
  find.mockClear();
  expect(await named(here)).toEqual(['example/open']);
  expect(find.mock.calls).toEqual([['example/unread']]);
  await vi.advanceTimersByTimeAsync(3_600_000);
  find.mockRejectedValueOnce(new Error('GitHub can’t be reached'));
  expect(await named(here)).toEqual(['example/open']);
  found.open[0].visibility = 'private';
  expect(await named(here)).toEqual([]);
});

it('opens what a link or notification names now, or once a page still loading listens', async () => {
  const page = { isDestroyed: () => false, isLoading: vi.fn(() => true), send: vi.fn() };
  const window = { isDestroyed: () => false, isFocused: () => true, webContents: page } as unknown as BrowserWindow;
  const { feed, open } = startChat({ helper: async () => ({}), workspaces: async () => [], find: async () => [], window: () => window, reveal: async () => undefined });
  try {
    open('join/AbCdEfGhIjKlMnOpQrStUv');
    await Promise.resolve();
    expect(page.send).not.toHaveBeenCalled();
    feed.snapshot();
    feed.snapshot();
    expect(page.send.mock.calls).toEqual([['chat:open', 'join/AbCdEfGhIjKlMnOpQrStUv']]);
    page.isLoading.mockReturnValue(false);
    open('general');
    await vi.waitFor(() => expect(page.send).toHaveBeenLastCalledWith('chat:open', 'general'));
  }
  finally { feed.close(); }
});

it('says who came with your invite even where notifications hide what messages say', async () => {
  const [jane, sam] = [{ id: 1002, login: 'jane-example' }, { id: 1003, login: 'sam-example' }];
  const TALK = '3f2504e0-4f89-41d3-9a0c-0305e82c3310';
  const message = (number: number, more: object) => ({ kind: 'messages', conversation: TALK, gap: false,
    messages: [{ id: `3f2504e0-4f89-41d3-9a0c-${String(number).padStart(12, '0')}`, number, change: number, from: sam, text: 'jane-example', reaches: [], sentAt: 1, deleted: false, reactions: [], ...more }] });
  const frames = [{ kind: 'state', privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: false },
    friends: [], incoming: [], outgoing: [], blocked: [] }, { kind: 'caughtUp' },
  { kind: 'conversation', id: TALK, status: 'open', members: [{ github: jane, read: 0 }, { github: sam, read: 0 }], unread: 1, mentions: 0, muted: false, pinned: false }];
  let waiting: object[] = [];
  const helper = async (operation: string) => operation !== 'chatInbox' ? {}
    : { chat: { state: 'connected', run: 'one', frames: Buffer.from(waiting.splice(0).map(frame => `${JSON.stringify({ type: 'chat', frame })}\n`).join('')).toString('base64') } };
  const { feed } = startChat({ helper, workspaces: async () => [], find: async () => [], window: () => null, reveal: async () => undefined });
  try {
    await feed.hint();
    waiting = [...frames, message(1, { event: 'joined' })];
    await feed.hint();
    waiting = [message(2, { text: 'Hi' })];
    await feed.hint();
    expect(shown).toEqual([{ title: 'sam-example', body: 'Joined with your invite' }, { title: 'sam-example', body: 'New message' }]);
  }
  finally { feed.close(); }
});
