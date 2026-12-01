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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { PullTimelinePayloadDto } from '../types';
import { reviewFixture } from './agent-review/fixtures/review';
import { CommentExcerpt } from './CodeExcerpt';
import { findingDiff, threadDiff, type CommentDiff } from './commentDiff';
import { EMPTY_TIMELINE_PAYLOAD } from './model';

const HUNK = ['@@ -84,4 +84,9 @@ class Cache', ' Footer get(Path file)', ' {', '-    return load(file);', '+    Footer footer = cache.get(file);',
  '+    if (footer == null) {', '+        footer = load(file);', '+        cache.put(file, footer);', '+    }', '+    return footer;', ' }'].join('\n');

const thread = (place: Partial<PullTimelinePayloadDto>): CommentDiff | null =>
  threadDiff({ ...EMPTY_TIMELINE_PAYLOAD, path: 'src/Cache.java', diffHunk: HUNK, side: 'RIGHT', ...place });

/** Each row as its old and new numbers, and the marked ones alone. */
const numbers = (diff: CommentDiff | null) => diff?.rows.map(row => `${row.oldLine ?? '-'} ${row.newLine ?? '-'}`);
const marked = (diff: CommentDiff | null) => diff?.rows.filter(row => row.covered).map(row => `${row.kind} ${row.oldLine ?? '-'} ${row.newLine ?? '-'}`);

describe('A review thread’s diff', () => {
  it('marks one line, and shows it among what changed around it', () => {
    const diff = thread({ originalLine: 87 });
    expect(diff?.range).toBe('Line 87');
    expect(marked(diff)).toEqual(['add - 87']);
    expect(numbers(diff)).toEqual(['84 84', '85 85', '86 -', '- 86', '- 87', '- 88', '- 89', '- 90', '- 91', '87 92']);
  });

  it('marks several lines, and removed ones by their old numbers', () => {
    const several = thread({ originalStartLine: 86, originalLine: 90, startSide: 'RIGHT' });
    expect(several?.range).toBe('Lines 86–90');
    expect(marked(several)).toEqual(['add - 86', 'add - 87', 'add - 88', 'add - 89', 'add - 90']);
    const removed = thread({ originalLine: 86, side: 'LEFT' });
    expect(removed?.range).toBe('Removed line 86');
    expect(marked(removed)).toEqual(['del 86 -']);
    // The old side of a line the change kept was not removed.
    expect(thread({ originalStartLine: 84, originalLine: 85, side: 'LEFT', startSide: 'LEFT' })?.range).toBe('Old lines 84–85');
  });

  it('marks a range from a removed line to an added one, with everything between', () => {
    const across = thread({ originalStartLine: 86, originalLine: 88, startSide: 'LEFT' });
    expect(across?.range).toBe('Removed line 86 to line 88');
    expect(marked(across)).toEqual(['del 86 -', 'add - 86', 'add - 87', 'add - 88']);
    // Both ends can have the same number, one on each side.
    const same = thread({ originalStartLine: 86, originalLine: 86, startSide: 'LEFT' });
    expect(same?.range).toBe('Removed line 86 to line 86');
    expect(marked(same)).toEqual(['del 86 -', 'add - 86']);
  });

  it('never guesses where a range starts', () => {
    // Stored before the start's side was read: line 86 exists on both sides.
    const unknown = thread({ originalStartLine: 86, originalLine: 90 });
    expect(unknown?.range).toBe('Ends on line 90');
    expect(marked(unknown)).toEqual(['add - 90']);
    // Its start is outside the stored diff.
    const outside = thread({ originalStartLine: 12, originalLine: 88, startSide: 'LEFT' });
    expect(outside?.range).toBe('Ends on line 88');
    expect(marked(outside)).toEqual(['add - 88']);
  });

  it('says a known range in full when the stored diff has only the end of it', () => {
    const cut = thread({ originalStartLine: 70, originalLine: 87, startSide: 'RIGHT' });
    expect(cut?.range).toBe('Lines 70–87');
    expect(marked(cut)).toEqual(['context 84 84', 'context 85 85', 'add - 86', 'add - 87']);
  });

  it('keeps an outdated thread on the code it was left on', () => {
    // Its current line is gone, or is another one: only the original numbers fit the recorded diff.
    for (const line of [null, 140]) {
      const diff = thread({ line, originalLine: 87, outdated: true });
      expect(diff?.range).toBe('Line 87');
      expect(marked(diff)).toEqual(['add - 87']);
    }
  });

  it('shows no code where none is stored for it, and has none for a whole file', () => {
    expect(thread({ originalLine: null, line: null })).toBeNull();
    for (const diff of [thread({ originalLine: 87, diffHunk: null }), thread({ originalLine: 400 })]) {
      expect(diff?.rows).toEqual([]);
      expect(renderToStaticMarkup(<CommentExcerpt diff={diff as CommentDiff} />)).toBe('<p class="comment-excerpt is-missing">No diff available</p>');
    }
    expect(thread({ originalLine: 87, diffHunk: null })?.range).toBe('Line 87');
    expect(thread({ originalLine: 87, diffHunk: null, side: 'LEFT' })?.range).toBe('Old line 87');
    expect(thread({ originalStartLine: 86, originalLine: 87, diffHunk: null, startSide: 'RIGHT' })?.range).toBe('Lines 86–87');
  });
});

describe('A private comment’s diff', () => {
  const [found] = reviewFixture().findings;
  const finding = { ...found, path: 'src/Filter.java', side: 'RIGHT' as const, startLine: 141, endLine: 142, range: 'R141-R142', rows: [
    { kind: 'context' as const, oldLine: 139, newLine: 139, content: '{' },
    { kind: 'del' as const, oldLine: 140, newLine: null, content: '    return matches();' },
    { kind: 'add' as const, oldLine: null, newLine: 140, content: '    Statistics statistics = statistics();' },
    { kind: 'add' as const, oldLine: null, newLine: 141, content: '    if (statistics.isEmpty()) {' },
    { kind: 'add' as const, oldLine: null, newLine: 142, content: '        return false;' },
  ] };

  it('marks its own side of the rows it came with', () => {
    expect(findingDiff(finding)?.range).toBe('Lines 141–142');
    expect(marked(findingDiff(finding))).toEqual(['add - 141', 'add - 142']);
    const removed = findingDiff({ ...finding, side: 'LEFT', startLine: 140, endLine: 140 });
    expect(removed?.range).toBe('Removed line 140');
    expect(marked(removed)).toEqual(['del 140 -']);
  });

  it('keeps its place without rows, and has none when it is about the whole change', () => {
    expect(findingDiff({ ...finding, rows: undefined })).toEqual({ path: 'src/Filter.java', range: 'Lines 141–142', rows: [] });
    expect(findingDiff({ ...finding, path: null, side: null, startLine: null, endLine: null, range: null })).toBeNull();
  });
});

describe('A comment’s code', () => {
  it('shows both numbers, marks the covered ones, and says each row in words', () => {
    const html = renderToStaticMarkup(<CommentExcerpt diff={thread({ originalStartLine: 86, originalLine: 86, startSide: 'LEFT' }) as CommentDiff} />);
    expect(html).toContain('aria-label="Code: Removed line 86 to line 86"');
    expect(html).toContain('<tr class="is-del is-covered"><td class="is-line">86</td><td class="is-line"></td><td class="is-source"><span>−</span><span class="sr-only">Removed, in this comment: </span>');
    expect(html).toContain('<tr class="is-add is-covered"><td class="is-line"></td><td class="is-line">86</td>');
    expect(html).toContain('<tr class="is-context"><td class="is-line">85</td><td class="is-line">85</td>');
    expect(html).not.toContain('more lines');
  });

  it('keeps three unchanged lines on each side, and folds the middle of a range longer than ten rows', () => {
    const patch = (added: number) => ['@@ -1,12 +1,40 @@', ...Array.from({ length: 6 }, (_, index) => ` before ${index + 1}`),
      ...Array.from({ length: added }, (_, index) => `+added ${index + 7}`), ...Array.from({ length: 6 }, (_, index) => ` after ${index}`)].join('\n');
    const long = thread({ diffHunk: patch(14), originalStartLine: 7, originalLine: 20, startSide: 'RIGHT' }) as CommentDiff;
    expect(numbers(long)?.slice(0, 4)).toEqual(['4 4', '5 5', '6 6', '- 7']);
    expect(long.rows).toHaveLength(3 + 14 + 3);
    const html = renderToStaticMarkup(<CommentExcerpt diff={long} />);
    expect(html).toContain('<tr class="is-gap"><td colSpan="3"><button type="button">Show 8 more lines</button></td></tr>');
    expect(html.match(/is-covered/g)).toHaveLength(6);
    for (const shown of [7, 8, 9, 10, 19, 20]) expect(html).toContain(`<td class="is-line">${shown}</td>`);
    const ten = thread({ diffHunk: patch(10), originalStartLine: 7, originalLine: 16, startSide: 'RIGHT' }) as CommentDiff;
    expect(renderToStaticMarkup(<CommentExcerpt diff={ten} />)).not.toContain('more lines');
  });

  it('shows only a few rows of a new file, which has no unchanged lines', () => {
    const file = ['@@ -0,0 +1,400 @@', ...Array.from({ length: 400 }, (_, index) => `+line ${index + 1}`)].join('\n');
    expect(numbers(thread({ diffHunk: file, originalLine: 200 }))).toEqual(Array.from({ length: 17 }, (_, index) => `- ${192 + index}`));
  });
});
