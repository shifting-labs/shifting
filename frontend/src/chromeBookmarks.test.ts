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
import { chromeBookmarks, chromeProfiles } from './chromeBookmarks';

let base: string;
beforeEach(() => { base = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-chrome-')); });
afterEach(() => { fs.rmSync(base, { recursive: true, force: true }); });

// Shaped like Chrome's own files on a Mac: Local State names the profiles, each profile folder holds Bookmarks.
const write = (file: string, value: unknown) => { fs.mkdirSync(path.dirname(path.join(base, file)), { recursive: true }); fs.writeFileSync(path.join(base, file), JSON.stringify(value)); };
const folder = (name: string, children: unknown[]) => ({ type: 'folder', name, id: '1', guid: 'g', date_added: '1', date_modified: '1', date_last_used: '0', children });
const page = (name: string, url: string) => ({ type: 'url', name, url, id: '2', guid: 'g', date_added: '1', date_last_used: '0' });

it('lists the profiles that have bookmarks by Chrome\'s names, and reads one profile\'s folders', () => {
  write('Local State', { profile: { info_cache: { Default: { name: 'Work' }, 'Profile 1': { name: 'Personal' }, 'Profile 2': { name: 'Empty' } } } });
  write('Default/Bookmarks', { checksum: 'x', version: 1, roots: {
    bookmark_bar: folder('Bookmarks bar', [page('Docs', 'https://docs.example.com/'), folder('Team', [page('Board', 'https://board.example.com/')]),
      page('Settings', 'chrome://settings')]),
    other: folder('Other bookmarks', []),
    synced: folder('Mobile bookmarks', [page('Phone', 'http://m.example.com/')]),
  } });
  write('Profile 1/Bookmarks', { roots: {} });
  expect(chromeProfiles(base)).toEqual([{ dir: 'Profile 1', name: 'Personal' }, { dir: 'Default', name: 'Work' }]);
  expect(chromeBookmarks('Default', base)).toEqual([
    { title: 'Bookmarks bar', children: [{ title: 'Docs', url: 'https://docs.example.com/' }, { title: 'Team', children: [{ title: 'Board', url: 'https://board.example.com/' }] }] },
    { title: 'Mobile bookmarks', children: [{ title: 'Phone', url: 'http://m.example.com/' }] },
  ]);
  expect(chromeBookmarks('Profile 1', base)).toEqual([]);
  expect(() => chromeBookmarks('../../somewhere', base)).toThrow('That Chrome profile has no bookmarks.');
  expect(chromeProfiles(path.join(base, 'missing'))).toEqual([]);
});

it('tells profiles with one name apart by their account, else by their folder', () => {
  write('Local State', { profile: { info_cache: {
    Default: { name: 'Work', user_name: 'a@example.com' }, 'Profile 1': { name: 'Work', user_name: 'b@example.com' },
    'Profile 2': { name: 'Person', user_name: '' }, 'Profile 3': { name: 'Person', user_name: 'c@example.com' }, 'Profile 4': { name: 'Solo', user_name: 'd@example.com' },
  } } });
  for (const dir of ['Default', 'Profile 1', 'Profile 2', 'Profile 3', 'Profile 4']) write(`${dir}/Bookmarks`, { roots: {} });
  expect(chromeProfiles(base)).toEqual([
    { dir: 'Profile 3', name: 'Person (c@example.com)' },
    { dir: 'Profile 2', name: 'Person (Profile 2)' },
    { dir: 'Profile 4', name: 'Solo' },
    { dir: 'Default', name: 'Work (a@example.com)' },
    { dir: 'Profile 1', name: 'Work (b@example.com)' },
  ]);
});
