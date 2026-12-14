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
import type { DatabaseSync } from 'node:sqlite';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { firefoxBookmarks, firefoxProfiles } from './firefoxBookmarks';

let base: string;
beforeEach(() => { base = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-firefox-')); });
afterEach(() => { fs.rmSync(base, { recursive: true, force: true }); });

const PAGE = 1;
const FOLDER = 2;
const SEPARATOR = 3;
const leftovers = () => fs.readdirSync(os.tmpdir()).filter(name => name.startsWith('shifting-browser-copy-')).length;

// Shaped like Firefox's places.sqlite, kept open in write-ahead mode as a running Firefox keeps it.
function places(dir: string): DatabaseSync {
  fs.mkdirSync(path.join(base, dir), { recursive: true });
  const db = new (process.getBuiltinModule('node:sqlite').DatabaseSync)(path.join(base, dir, 'places.sqlite'));
  db.exec(`PRAGMA journal_mode = WAL; PRAGMA wal_autocheckpoint = 0;
    CREATE TABLE moz_places (id INTEGER PRIMARY KEY, url TEXT);
    CREATE TABLE moz_bookmarks (id INTEGER PRIMARY KEY, type INTEGER, fk INTEGER, parent INTEGER, position INTEGER, title TEXT, guid TEXT)`);
  return db;
}

function add(db: DatabaseSync, id: number, type: number, parent: number, position: number, title: string | null, guid: string, url?: string): void {
  if (url !== undefined) db.prepare('INSERT INTO moz_places (id, url) VALUES (?, ?)').run(id, url);
  db.prepare('INSERT INTO moz_bookmarks VALUES (?, ?, ?, ?, ?, ?, ?)').run(id, type, url === undefined ? null : id, parent, position, title, guid);
}

it('names one profile Firefox, and several by their profile names', () => {
  fs.writeFileSync(path.join(base, 'profiles.ini'), '[Install4F96D1932A9F858E]\nDefault=Profiles/a.default-release\n\n'
    + '[Profile1]\nName=default\nIsRelative=1\nPath=Profiles/b.default\n\n[Profile0]\nName=default-release\nIsRelative=1\nPath=Profiles/a.default-release\nDefault=1\n');
  places('Profiles/a.default-release').close();
  expect(firefoxProfiles(base)).toEqual([{ id: `firefox/${path.join(base, 'Profiles/a.default-release')}`, name: 'Firefox' }]);
  places('Profiles/b.default').close();
  expect(firefoxProfiles(base).map(profile => profile.name)).toEqual(['Firefox · default', 'Firefox · default-release']);
  expect(firefoxProfiles(path.join(base, 'missing'))).toEqual([]);
});

it('reads a running Firefox\'s bookmarks in its order and folders, newest changes included, leaving no copy behind', () => {
  fs.writeFileSync(path.join(base, 'profiles.ini'), `[Profile0]\nName=default-release\nIsRelative=0\nPath=${path.join(base, 'elsewhere')}\n`);
  const db = places('elsewhere');
  try {
    add(db, 1, FOLDER, 0, 0, '', 'root________');
    add(db, 2, FOLDER, 1, 0, 'menu', 'menu________');
    add(db, 3, FOLDER, 1, 1, 'toolbar', 'toolbar_____');
    add(db, 4, FOLDER, 1, 2, 'tags', 'tags________');
    add(db, 5, FOLDER, 1, 3, 'unfiled', 'unfiled_____');
    add(db, 6, FOLDER, 1, 4, 'mobile', 'mobile______');
    add(db, 10, PAGE, 3, 0, 'Docs', 'g10', 'https://docs.example.com/');
    add(db, 11, FOLDER, 3, 1, 'Team', 'g11');
    add(db, 12, PAGE, 11, 0, null, 'g12', 'https://board.example.com/');
    add(db, 13, SEPARATOR, 3, 2, null, 'g13');
    add(db, 14, PAGE, 3, 3, 'Most Visited', 'g14', 'place:sort=8&maxResults=10');
    add(db, 20, PAGE, 2, 1, 'Mozilla', 'g20', 'https://www.mozilla.org/');
    add(db, 21, PAGE, 2, 0, 'About', 'g21', 'https://about.example.com/');
    add(db, 30, FOLDER, 4, 0, 'work', 'g30');
    add(db, 31, PAGE, 30, 0, null, 'g31', 'https://tagged.example.com/');
    add(db, 40, PAGE, 6, 0, 'Phone', 'g40', 'http://m.example.com/');
    expect(fs.statSync(path.join(base, 'elsewhere/places.sqlite-wal')).size).toBeGreaterThan(0);
    const before = leftovers();
    const id = `firefox/${path.join(base, 'elsewhere')}`;
    expect(firefoxBookmarks(id, base)).toEqual([
      { title: 'Bookmarks Toolbar', children: [{ title: 'Docs', url: 'https://docs.example.com/' }, { title: 'Team', children: [{ title: '', url: 'https://board.example.com/' }] }] },
      { title: 'Bookmarks Menu', children: [{ title: 'About', url: 'https://about.example.com/' }, { title: 'Mozilla', url: 'https://www.mozilla.org/' }] },
      { title: 'Mobile Bookmarks', children: [{ title: 'Phone', url: 'http://m.example.com/' }] },
    ]);
    expect(leftovers()).toBe(before);
    expect(() => firefoxBookmarks(`firefox/${path.join(base, 'other')}`, base)).toThrow('has no bookmarks');
  }
  finally { db.close(); }
});
