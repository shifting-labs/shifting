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
import { hunkScope, lineCommentBlocker, parseUnifiedDiff } from './diffParse';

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

describe('hunkScope', () => {
  const file = Array.from({ length: 30 }, () => 'filler;');
  file.splice(0, 12, 'package x;', 'import y;', '', 'public class Example', '        implements Runnable', '{',
    '    private int run(', '            int a)', '    {', '        return a;', '    }', '}');
  const hunks = parseUnifiedDiff(['@@ -1,2 +1,3 @@', ' package x;', '+import y;', ' ',
    '@@ -19,1 +20,1 @@ public class Example', ' filler;', '@@ -24,1 +25,1 @@ private int run(', ' filler;'].join('\n'));

  it('draws the named head from the file up to its opening brace, numbered on both sides', () => {
    expect(hunkScope(hunks, 1, file, Infinity)).toEqual([
      { oldLine: 3, newLine: 4, text: 'public class Example' },
      { oldLine: 4, newLine: 5, text: '        implements Runnable' },
    ]);
    expect(hunkScope(hunks, 2, file, Infinity).map(line => line.newLine)).toEqual([7, 8]);
  });

  it('leaves out lines already drawn above the hunk, and falls back to the named text without the file', () => {
    expect(hunkScope(hunks, 1, file, 5).map(line => line.newLine)).toEqual([4]);
    expect(hunkScope(hunks, 1, [], Infinity)).toEqual([{ oldLine: null, newLine: null, text: 'public class Example' }]);
    expect(hunkScope(hunks, 0, file, Infinity)).toEqual([]);
  });
});
