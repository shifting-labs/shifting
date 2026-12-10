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
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { BrowserBookmarks } from './browserBookmarks';

let file: string;
beforeEach(() => { file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-bookmarks-')), 'bookmarks.json'); });
afterEach(() => { fs.rmSync(path.dirname(file), { recursive: true, force: true }); });

it('saves pages in the folder used last, nests folders, and keeps them across launches', () => {
  const bookmarks = new BrowserBookmarks(() => file);
  const first = bookmarks.addPage('example.com', 'Example');
  expect(first).toMatchObject({ parentId: null, kind: 'page', title: 'Example', url: 'https://example.com/' });
  expect(bookmarks.addPage('https://example.com/', 'Again').id).toBe(first.id);
  const runbooks = bookmarks.addFolder('Runbooks', null);
  const release = bookmarks.addFolder('Release', runbooks.id);
  bookmarks.edit(first.id, { parentId: release.id, title: 'Example site' });
  const second = bookmarks.addPage('https://wiki.example.com/release', '');
  expect(second).toMatchObject({ parentId: release.id, title: 'https://wiki.example.com/release' });
  expect(() => bookmarks.edit(runbooks.id, { parentId: release.id })).toThrow('A folder can\'t go inside itself.');
  expect(() => bookmarks.edit(first.id, { parentId: 'gone' })).toThrow('That folder no longer exists.');
  expect(() => bookmarks.edit(first.id, { url: 'javascript:alert(1)' })).toThrow();
  expect(() => bookmarks.addFolder('  ', null)).toThrow('A bookmark needs a name.');
  const reread = new BrowserBookmarks(() => file).list();
  expect(reread.items.map(item => item.title)).toEqual(['Example site', 'Runbooks', 'Release', 'https://wiki.example.com/release']);
  expect(reread.lastFolder).toBe(release.id);
  expect(fs.statSync(file).mode & 0o777).toBe(0o600);
});

it('removes a folder with everything in it, counting its pages', () => {
  const bookmarks = new BrowserBookmarks(() => file);
  const top = bookmarks.addFolder('Top', null);
  const inner = bookmarks.addFolder('Inner', top.id);
  bookmarks.edit(bookmarks.addPage('https://a.example.com/', 'A').id, { parentId: top.id });
  bookmarks.edit(bookmarks.addPage('https://b.example.com/', 'B').id, { parentId: inner.id });
  const kept = bookmarks.addPage('https://c.example.com/', 'C');
  bookmarks.edit(kept.id, { parentId: null });
  expect(bookmarks.remove(top.id)).toBe(2);
  expect(bookmarks.list()).toEqual({ items: [{ ...kept, parentId: null }], lastFolder: null });
});

it('imports another browser\'s tree under one folder, and again adds only pages not bookmarked yet', () => {
  const bookmarks = new BrowserBookmarks(() => file);
  bookmarks.addPage('https://kept.example.com/', 'Already here');
  const tree = [{ title: 'Bookmarks bar', children: [{ title: 'Docs', url: 'https://docs.example.com/' },
    { title: 'Team', children: [{ title: 'Board', url: 'https://board.example.com/' }, { title: 'Kept', url: 'https://kept.example.com/' }] },
    { title: 'Not a page', url: 'chrome://settings' }] }];
  expect(bookmarks.import('Chrome · Work', tree)).toEqual({ added: 2 });
  const titles = () => bookmarks.list().items.map(item => item.title);
  expect(titles()).toEqual(['Already here', 'Chrome · Work', 'Bookmarks bar', 'Docs', 'Team', 'Board']);
  tree[0].children.push({ title: 'New', url: 'https://new.example.com/' });
  expect(bookmarks.import('Chrome · Work', tree)).toEqual({ added: 1 });
  expect(titles()).toEqual(['Already here', 'Chrome · Work', 'Bookmarks bar', 'Docs', 'Team', 'Board', 'New']);
});
