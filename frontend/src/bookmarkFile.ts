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
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import { promisify } from 'node:util';
import type { ImportedBookmark } from './browserBookmarks';

const run = promisify(execFile);
const NAMED: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: '\'', nbsp: ' ' };

function decode(value: string): string {
  return value.trim().replace(/&(#x[0-9a-f]+|#\d+|amp|lt|gt|quot|apos|nbsp);/gi, (whole, name: string) => {
    if (!name.startsWith('#')) return NAMED[name.toLowerCase()] ?? whole;
    const code = name[1].toLowerCase() === 'x' ? parseInt(name.slice(2), 16) : parseInt(name.slice(1), 10);
    return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : whole;
  });
}

/**
 * The bookmarks in the HTML file every browser exports: an `<H3>` names a folder whose pages follow in the next `<DL>`, and an
 * `<A HREF>` is a page. Only web pages come over.
 */
export function bookmarksHtml(html: string): ImportedBookmark[] {
  const top: ImportedBookmark = { title: '', children: [] };
  const open = [top];
  let named: ImportedBookmark | null = null;
  for (const [, close, tag, attributes, text] of html.matchAll(/<(\/?)(dl|h3|a)\b([^>]*)>([^<]*)/gi)) {
    const here = open[open.length - 1];
    const kind = tag.toLowerCase();
    if (kind === 'dl' && close) {
      if (open.length > 1) open.pop();
    } else if (kind === 'dl') {
      // The outermost list belongs to no folder, so it fills the one it sits in.
      open.push(named ?? here);
      named = null;
    } else if (kind === 'h3' && !close) {
      named = { title: decode(text), children: [] };
      here.children?.push(named);
    } else if (kind === 'a' && !close) {
      const href = /\bhref\s*=\s*(?:"([^"]*)"|'([^']*)')/i.exec(attributes);
      const url = decode(href?.[1] ?? href?.[2] ?? '');
      if (/^https?:/i.test(url)) here.children?.push({ title: decode(text), url });
    }
  }
  return (top.children ?? []).filter(node => node.url !== undefined || node.children?.length);
}

/**
 * Reads a bookmarks file a browser exported: its .html, or the .zip Safari's Export Browsing Data saves with one inside. `more` says
 * that .zip also holds other things the user exported, such as passwords, in plain text.
 */
export async function bookmarkFile(file: string): Promise<{ bookmarks: ImportedBookmark[]; more: boolean }> {
  if (!/\.zip$/i.test(file)) return { bookmarks: bookmarksHtml(fs.readFileSync(file, 'utf8')), more: false };
  let entries: string[];
  try { entries = (await run('/usr/bin/unzip', ['-Z1', file])).stdout.split('\n').filter(entry => entry && !entry.endsWith('/')); }
  catch { throw new Error('This file couldn\'t be opened. Choose the .zip Safari saved.'); }
  const inside = entries.find(entry => /(^|\/)bookmarks\.html$/i.test(entry));
  if (inside === undefined) throw new Error('This file holds no bookmarks. In Safari, tick Bookmarks when you export.');
  // ponytail: unzip reads the name as a pattern; Safari's names carry no wildcards.
  const html = (await run('/usr/bin/unzip', ['-p', file, inside], { maxBuffer: 64 * 1024 * 1024 })).stdout;
  return { bookmarks: bookmarksHtml(html), more: entries.length > 1 };
}
