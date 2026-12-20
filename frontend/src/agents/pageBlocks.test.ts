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
import { joinPages, PAGE_NOTE, pageDetail, savedPath, splitPages, uploadLine } from './pageBlocks';

const picture = `Picture of “release.yml · Run #42” from https://ci.example.com/runs/42, attached as release-yml-run-42.png. ${PAGE_NOTE}`;
const text = `Text of “release.yml · Run #42” from https://ci.example.com/runs/42. ${PAGE_NOTE}\n\`\`\`\`\nnpm ERR! code E403\n\`\`\`js\nx()\n\`\`\`\n\`\`\`\``;
const file = `Text of “Run #42 raw log” from https://ci.example.com/runs/42/raw, saved as .shifting-pages/run-42.txt (1.2 MB). Read the parts you need. ${PAGE_NOTE}`;

it('still shows pages sent before the note as chips', () => {
  const old = [
    'Picture of “a” from https://a.example.com/, attached as a.png',
    'Text of “b” from https://b.example.com/:\n```\nhello\n```',
    'Text of “c” from https://c.example.com/, saved as .shifting-pages/c.txt (2 KB). Read the parts you need.',
  ];
  expect(splitPages(`Look:\n\n${old.join('\n\n')}`).pages.map(page => [page.kind, page.url])).toEqual([
    ['picture', 'https://a.example.com/'], ['text', 'https://b.example.com/'], ['file', 'https://c.example.com/'],
  ]);
});

it('takes the page blocks off the end of a message as chips', () => {
  const draft = `Here's the failing run.\n\n${picture}\n\n${text}\n\n${file}`;
  const { words, pages } = splitPages(draft);
  expect(words).toBe('Here\'s the failing run.');
  expect(pages.map(page => [page.kind, page.title, pageDetail(page)])).toEqual([
    ['picture', 'release.yml · Run #42', 'Picture'],
    ['text', 'release.yml · Run #42', 'Page text · 32 characters'],
    ['file', 'Run #42 raw log', 'Page text · 1.2 MB · in the task\'s folder'],
  ]);
  expect(pages[1].kind === 'text' && pages[1].text).toBe('npm ERR! code E403\n```js\nx()\n```');
  expect(joinPages(words, pages)).toBe(draft);
  expect(joinPages('', pages.slice(2))).toBe(file);
  expect(splitPages(file)).toEqual({ words: '', pages: [pages[2]] });
});

it('takes the user’s own files off the end too, by the name they have on the Mac', () => {
  const lines = [uploadLine('Q4 “final” report.pdf', { path: '.shifting-pages/Q4-final-report.pdf', bytes: 1_500_000 }), uploadLine('报告.csv', { path: '.shifting-pages/file.csv', bytes: 12 })];
  expect(lines[0]).toBe('File “Q4 final report.pdf”, saved as .shifting-pages/Q4-final-report.pdf (1.4 MB). Read the parts you need.');
  const { words, pages } = splitPages(`Check these.\n\n${lines.join('\n\n')}\n\n${file}`);
  expect([words, pages.map(page => [page.title, pageDetail(page), savedPath(page)])]).toEqual(['Check these.', [
    ['Q4 final report.pdf', '1.4 MB', '.shifting-pages/Q4-final-report.pdf'], ['报告.csv', '1 KB', '.shifting-pages/file.csv'],
    ['Run #42 raw log', 'Page text · 1.2 MB · in the task\'s folder', '.shifting-pages/run-42.txt']]]);
});

it('keeps the words exactly as typed, blank lines included', () => {
  for (const words of ['', 'one\n', 'two\n\n', '  ', 'Text of “a” from b:']) {
    const { pages } = splitPages(picture);
    expect(splitPages(joinPages(words, pages))).toEqual({ words: words === '' ? '' : words, pages });
  }
});

it('never takes the user\'s own words for a page', () => {
  for (const draft of [
    `${picture} and then some`,
    `See this:\n\n${picture}\n\nwhat do you think?`,
    'Text of “notes” from https://example.com:\n```\nunclosed',
    'Text of “notes” from https://example.com:\n```\nclosed\n```\nand more',
    'Fix this:\n\n```\nPicture of “a” from b, attached as c\n```',
  ]) expect(splitPages(draft)).toEqual({ words: draft, pages: [] });
});
