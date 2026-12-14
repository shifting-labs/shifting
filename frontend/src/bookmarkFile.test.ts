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
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { bookmarkFile, bookmarksHtml } from './bookmarkFile';

let folder: string;
beforeEach(() => { folder = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-bookmark-file-')); });
afterEach(() => { fs.rmSync(folder, { recursive: true, force: true }); });

// Shaped like Safari's Bookmarks.html: one outer list, a folder per <H3>, pages as links.
const SAFARI = `<!DOCTYPE NETSCAPE-Bookmark-file-1>
<HTML><META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8"><Title>Bookmarks</Title><H1>Bookmarks</H1>
<DT><H3 FOLDED>Favorites</H3>
<DL><p>
  <DT><A HREF="https://docs.example.com/?a=1&amp;b=2">Docs &amp; guides</A>
  <DT><H3 FOLDED>Team</H3>
  <DL><p>
    <DT><A HREF='https://board.example.com/'>Board &#8212; Q4</A>
    <DT><A HREF="javascript:alert(1)">A bookmarklet</A>
  </DL><p>
</DL><p>
<DT><H3 FOLDED>Empty</H3>
<DL><p>
</DL><p>
<DT><H3 id="com.apple.ReadingList">Reading List</H3>
<DL><p>
  <DT><A HREF="http://read.example.com/later">Read later</A>
</DL><p>
<DT><A HREF="https://loose.example.com/">Loose page</A>
</HTML>`;

it('reads an exported bookmarks file: folders, pages, decoded names, web pages only', () => {
  expect(bookmarksHtml(SAFARI)).toEqual([
    { title: 'Favorites', children: [
      { title: 'Docs & guides', url: 'https://docs.example.com/?a=1&b=2' },
      { title: 'Team', children: [{ title: 'Board — Q4', url: 'https://board.example.com/' }] },
    ] },
    { title: 'Reading List', children: [{ title: 'Read later', url: 'http://read.example.com/later' }] },
    { title: 'Loose page', url: 'https://loose.example.com/' },
  ]);
  // Firefox's and Chrome's exports wrap everything in one outer list.
  expect(bookmarksHtml('<H1>Bookmarks Menu</H1><DL><p><DT><H3>Toolbar</H3><DL><p><DT><A HREF="https://a.example.com/">A</A></DL><p></DL>'))
    .toEqual([{ title: 'Toolbar', children: [{ title: 'A', url: 'https://a.example.com/' }] }]);
});

const zipTools = fs.existsSync('/usr/bin/zip') && fs.existsSync('/usr/bin/unzip');

it.skipIf(!zipTools)('reads the bookmarks inside Safari\'s .zip and says when it holds more than bookmarks', async () => {
  const zip = (name: string, files: Record<string, string>) => {
    const source = path.join(folder, name.replace('.zip', ''));
    for (const [file, text] of Object.entries(files)) {
      fs.mkdirSync(path.dirname(path.join(source, file)), { recursive: true });
      fs.writeFileSync(path.join(source, file), text);
    }
    execFileSync('/usr/bin/zip', ['-qr', path.join(folder, name), '.'], { cwd: source });
    return path.join(folder, name);
  };
  const all = await bookmarkFile(zip('all.zip', { 'Bookmarks.html': SAFARI, 'Passwords.csv': 'Title,URL,Username,Password\n', 'History.json': '{}' }));
  expect(all.more).toBe(true);
  expect(all.bookmarks.map(node => node.title)).toEqual(['Favorites', 'Reading List', 'Loose page']);
  expect(await bookmarkFile(zip('only.zip', { 'Safari Export/Bookmarks.html': SAFARI }))).toMatchObject({ more: false });
  await expect(bookmarkFile(zip('none.zip', { 'History.json': '{}' }))).rejects.toThrow('holds no bookmarks');
  fs.writeFileSync(path.join(folder, 'broken.zip'), 'not a zip');
  await expect(bookmarkFile(path.join(folder, 'broken.zip'))).rejects.toThrow('couldn\'t be opened');
  fs.writeFileSync(path.join(folder, 'Safari Bookmarks.html'), SAFARI);
  expect(await bookmarkFile(path.join(folder, 'Safari Bookmarks.html'))).toMatchObject({ more: false });
});
