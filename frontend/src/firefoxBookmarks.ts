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
import type { ImportedBookmark } from './browserBookmarks';
import { readCopy } from './chromiumPasswords';
import type { BookmarkSource } from './types';

const FIREFOX = path.join(os.homedir(), 'Library', 'Application Support', 'Firefox');
/** Firefox's top folders by their fixed ids, named as Firefox shows them; its tags and hidden root stay out. */
const ROOTS: [string, string][] = [
  ['toolbar_____', 'Bookmarks Toolbar'], ['menu________', 'Bookmarks Menu'], ['unfiled_____', 'Other Bookmarks'], ['mobile______', 'Mobile Bookmarks'],
];
const PAGE = 1;
const FOLDER = 2;

type Row = { id: number; parent: number; type: number; title: string | null; guid: string; url: string | null };

/** The Firefox profiles on this Mac with bookmarks, from its profiles.ini; with more than one, each is named after its profile. */
export function firefoxProfiles(base = FIREFOX): BookmarkSource[] {
  let ini: string;
  try { ini = fs.readFileSync(path.join(base, 'profiles.ini'), 'utf8'); }
  catch { return []; }
  const profiles = ini.split(/^\[/m).filter(section => /^Profile\d+\]/.test(section)).flatMap(section => {
    const field = (key: string) => new RegExp(`^${key}=(.*)$`, 'm').exec(section)?.[1]?.trim() ?? '';
    if (!field('Path')) return [];
    const dir = field('IsRelative') === '0' ? field('Path') : path.join(base, field('Path'));
    return fs.existsSync(path.join(dir, 'places.sqlite')) ? [{ dir, name: field('Name') || path.basename(dir) }] : [];
  });
  return profiles.map(({ dir, name }) => ({ id: `firefox/${dir}`, name: profiles.length === 1 ? 'Firefox' : `Firefox · ${name}` }));
}

/** One profile's bookmarks in Firefox's order, read from a private copy so Firefox can stay open; only web pages come over. */
export function firefoxBookmarks(id: string, base = FIREFOX): ImportedBookmark[] {
  if (!firefoxProfiles(base).some(profile => profile.id === id)) throw new Error('That Firefox profile has no bookmarks.');
  const rows = readCopy(path.join(id.slice('firefox/'.length), 'places.sqlite'), database => database.prepare(
    'SELECT b.id, b.parent, b.type, b.title, b.guid, p.url FROM moz_bookmarks b LEFT JOIN moz_places p ON p.id = b.fk ORDER BY b.parent, b.position',
  ).all() as Row[], []);
  const inside = new Map<number, Row[]>();
  for (const row of rows) {
    const siblings = inside.get(row.parent);
    if (siblings) siblings.push(row);
    else inside.set(row.parent, [row]);
  }
  const node = (row: Row): ImportedBookmark[] => {
    if (row.type === PAGE) return row.url !== null && /^https?:/i.test(row.url) ? [{ title: row.title ?? '', url: row.url }] : [];
    if (row.type !== FOLDER) return [];
    return [{ title: row.title ?? '', children: (inside.get(row.id) ?? []).flatMap(node) }];
  };
  return ROOTS.flatMap(([guid, name]) => {
    const root = rows.find(row => row.guid === guid);
    return root ? node(root).map(folder => ({ ...folder, title: name })) : [];
  }).filter(root => root.children?.length);
}
