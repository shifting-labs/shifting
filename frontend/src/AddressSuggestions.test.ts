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
import { pullShortcut, suggest } from './AddressSuggestions';
import type { Bookmark, InAppBrowserTab, RecentWebPage } from './types';

const tab = (id: string, url: string, title: string): InAppBrowserTab => ({
  id, url, title, name: null, favicon: null, pinned: false, canGoBack: false, canGoForward: false, loading: false, error: null,
  audible: false, muted: false, spaceId: 'default', type: 'plain', history: false, zoom: 1,
});
const visit = (url: string, title: string): RecentWebPage => ({ url, title, favicon: null, spaceId: 'default', visitedAt: '2026-01-10T09:00:00Z' });

it('offers matching open pages, then history it has not shown, then the search or address', () => {
  const tabs = [tab('here', 'https://docs.example.com/release', 'Release checklist'), tab('chat', 'https://chat.example.com/team/release', 'Release chat'),
    tab('mail', 'https://mail.example.com/', 'Inbox')];
  const history = [visit('https://chat.example.com/team/release', 'Release chat'), visit('https://docs.example.com/releases/0.5.8', 'Release 0.5.8 notes'),
    visit('https://wiki.example.com/runbooks/release', 'Release runbook'), visit('https://docs.example.com/releases/0.5.8', 'Release 0.5.8 notes')];
  const where = (item: ReturnType<typeof suggest>[number]) => item.kind === 'page' ? item.tab.id : item.kind === 'visit' ? item.page.url : item.kind === 'mark' ? item.bookmark.url : item.url;
  expect(suggest('release', tabs, history, 'here').map(where)).toEqual([
    'chat', 'https://docs.example.com/releases/0.5.8', 'https://wiki.example.com/runbooks/release', 'https://www.google.com/search?q=release',
  ]);
  expect(suggest('  ', tabs, history, 'here')).toEqual([]);
  expect(suggest('INBOX', tabs, [], 'here').map(item => item.kind)).toEqual(['page', 'go']);
  expect(suggest('example.com/x', [], [], 'here')).toEqual([{ kind: 'go', url: 'https://example.com/x', search: false }]);
  expect(suggest('ftp://example.com', [], [], 'here')).toEqual([]);
});

it('offers bookmarks after open pages and before history, without repeating an address', () => {
  const mark = (id: string, url: string, title: string): Bookmark => ({ id, parentId: null, kind: 'page', title, url, addedAt: '2026-12-10T10:00:00Z' });
  const folder: Bookmark = { id: 'f', parentId: null, kind: 'folder', title: 'Release notes', addedAt: '2026-12-10T10:00:00Z' };
  const tabs = [tab('chat', 'https://chat.example.com/team/release', 'Release chat')];
  const marks = [folder, mark('m1', 'https://chat.example.com/team/release', 'Release chat'), mark('m2', 'https://wiki.example.com/runbooks/release', 'Release runbook'),
    mark('m3', 'https://a.example.com/release', 'A'), mark('m4', 'https://b.example.com/release', 'B'), mark('m5', 'https://c.example.com/release', 'C')];
  const history = [visit('https://wiki.example.com/runbooks/release', 'Release runbook'), visit('https://docs.example.com/release', 'Release notes')];
  expect(suggest('release', tabs, history, 'here', marks).map(item => `${item.kind} ${item.kind === 'page' ? item.tab.id : item.kind === 'mark' ? item.bookmark.id
    : item.kind === 'visit' ? item.page.url : item.url}`)).toEqual([
    'page chat', 'mark m2', 'mark m3', 'mark m4', 'visit https://docs.example.com/release', 'go https://www.google.com/search?q=release',
  ]);
});

it('reads owner/repo#123 as a github.com pull request, offered before a search', () => {
  expect(pullShortcut(' owner/repo.js#4182 ')).toEqual({ kind: 'pull', repo: 'owner/repo.js', number: 4182, url: 'https://github.com/owner/repo.js/pull/4182' });
  expect([pullShortcut('owner/repo#0'), pullShortcut('owner#12'), pullShortcut('owner/repo/x#1')]).toEqual([null, null, null]);
  expect(suggest('owner/repo#7', [], [], 'here').map(item => item.kind)).toEqual(['pull', 'go']);
});
