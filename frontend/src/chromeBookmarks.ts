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
import type { ChromeProfile } from './types';

const CHROME = path.join(os.homedir(), 'Library', 'Application Support', 'Google', 'Chrome');
const ROOTS: [string, string][] = [['bookmark_bar', 'Bookmarks bar'], ['other', 'Other bookmarks'], ['synced', 'Mobile bookmarks']];

function json(file: string): Record<string, unknown> | null {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')) as Record<string, unknown>; }
  catch { return null; }
}

/**
 * The browser's profiles that hold `file`, by the names the browser gives them. Profiles may share a name; those get the
 * account signed in to each, or, without one, the profile's folder.
 */
export function chromeProfiles(base = CHROME, file = 'Bookmarks'): ChromeProfile[] {
  const profile = json(path.join(base, 'Local State'))?.profile;
  const cache = profile && typeof profile === 'object' ? (profile as Record<string, unknown>).info_cache : null;
  if (!cache || typeof cache !== 'object') return [];
  const profiles = Object.entries(cache as Record<string, unknown>)
    .filter(([dir]) => fs.existsSync(path.join(base, dir, file)))
    .map(([dir, info]) => {
      const fields = info && typeof info === 'object' ? info as Record<string, unknown> : {};
      const name = typeof fields.name === 'string' && fields.name ? fields.name : dir;
      return { dir, name, account: typeof fields.user_name === 'string' ? fields.user_name : '' };
    });
  return profiles
    .map(({ dir, name, account }) => {
      const twins = profiles.filter(other => other.name === name);
      if (twins.length === 1) return { dir, name };
      const unique = account !== '' && twins.filter(other => other.account === account).length === 1;
      return { dir, name: `${name} (${unique ? account : dir})` };
    })
    .sort((left, right) => left.name.localeCompare(right.name));
}

function node(value: unknown): ImportedBookmark[] {
  const item = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  const title = typeof item.name === 'string' ? item.name : '';
  if (item.type === 'url') return typeof item.url === 'string' && /^https?:/i.test(item.url) ? [{ title, url: item.url }] : [];
  if (item.type !== 'folder') return [];
  return [{ title, children: (Array.isArray(item.children) ? item.children : []).flatMap(node) }];
}

/** One profile's bookmarks, its bar, other and mobile folders named as Chrome names them; only web pages come over. */
export function chromeBookmarks(dir: string, base = CHROME): ImportedBookmark[] {
  if (!chromeProfiles(base).some(profile => profile.dir === dir)) throw new Error('That Chrome profile has no bookmarks.');
  const roots = json(path.join(base, dir, 'Bookmarks'))?.roots;
  if (!roots || typeof roots !== 'object') throw new Error('Chrome\'s bookmarks file could not be read.');
  return ROOTS.flatMap(([key, name]) => node((roots as Record<string, unknown>)[key]).map(root => ({ ...root, title: name })))
    .filter(root => root.children?.length);
}
