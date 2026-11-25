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
import { describe, expect, it } from 'vitest';
import { lineCommentBlocker, parseUnifiedDiff } from './diffParse';

describe('parseUnifiedDiff', () => {
  it('parses hunks with old and new line numbers', () => {
    const patch = [
      '@@ -10,3 +10,4 @@ function run()',
      ' unchanged',
      '-removed',
      '+added one',
      '+added two',
      ' trailing',
    ].join('\n');

    expect(parseUnifiedDiff(patch)[0]).toEqual({
      header: '@@ -10,3 +10,4 @@ function run()',
      oldStart: 10,
      oldCount: 3,
      newStart: 10,
      newCount: 4,
      rows: [
        { kind: 'context', oldLine: 10, newLine: 10, content: 'unchanged' },
        { kind: 'del', oldLine: 11, newLine: null, content: 'removed' },
        { kind: 'add', oldLine: null, newLine: 11, content: 'added one' },
        { kind: 'add', oldLine: null, newLine: 12, content: 'added two' },
        { kind: 'context', oldLine: 12, newLine: 13, content: 'trailing' },
      ],
    });
  });

  it('drops the carriage returns of a CRLF file', () => {
    expect(parseUnifiedDiff('@@ -1,2 +1,2 @@\r\n keep\r\n-old\r\n+new\r\n')[0].rows.slice(0, 3)).toEqual([
      { kind: 'context', oldLine: 1, newLine: 1, content: 'keep' },
      { kind: 'del', oldLine: 2, newLine: null, content: 'old' },
      { kind: 'add', oldLine: null, newLine: 2, content: 'new' },
    ]);
  });

  it('ignores missing patches and no-newline markers', () => {
    expect(parseUnifiedDiff(null)).toEqual([]);
    expect(parseUnifiedDiff('')).toEqual([]);
    expect(parseUnifiedDiff([
      '@@ -1 +1 @@',
      '-old',
      '\\ No newline at end of file',
      '+new',
    ].join('\n'))[0].rows).toHaveLength(2);
  });
});

describe('lineCommentBlocker', () => {
  const hunks = parseUnifiedDiff(['@@ -10,3 +10,4 @@', ' unchanged', '-removed', '+added one', '+added two', ' trailing',
    '@@ -40,1 +41,1 @@', ' later'].join('\n'));
  const outside = "Line comments go only on lines in this pull request's diff";

  it('allows old-side lines of a hunk, including deleted ones', () => {
    expect(lineCommentBlocker(hunks, 'LEFT', 10, 12)).toBeNull();
  });

  it('refuses old-side lines revealed between hunks', () => {
    expect(lineCommentBlocker(hunks, 'LEFT', 20, 20)).toBe(outside);
  });

  it('refuses a new-side range that crosses hunks', () => {
    expect(lineCommentBlocker(hunks, 'RIGHT', 13, 41)).toBe(outside);
  });
});
