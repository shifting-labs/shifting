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
import type { PullTimelinePayloadDto } from '../types';
import { threadRange } from './commentDiff';
import { EMPTY_TIMELINE_PAYLOAD } from './model';

const HUNK = ['@@ -84,4 +84,9 @@ class Cache', ' Footer get(Path file)', ' {', '-    return load(file);', '+    Footer footer = cache.get(file);',
  '+    if (footer == null) {', '+        footer = load(file);', '+        cache.put(file, footer);', '+    }', '+    return footer;', ' }'].join('\n');

const range = (place: Partial<PullTimelinePayloadDto>): string | null =>
  threadRange({ ...EMPTY_TIMELINE_PAYLOAD, path: 'src/Cache.java', diffHunk: HUNK, side: 'RIGHT', ...place });

describe('Where a review thread sits', () => {
  it('names one line or several, and removed ones by their old numbers', () => {
    expect(range({ originalLine: 87 })).toBe('Line 87');
    expect(range({ originalStartLine: 86, originalLine: 90, startSide: 'RIGHT' })).toBe('Lines 86–90');
    expect(range({ originalLine: 86, side: 'LEFT' })).toBe('Removed line 86');
    // The old side of a line the change kept was not removed.
    expect(range({ originalStartLine: 84, originalLine: 85, side: 'LEFT', startSide: 'LEFT' })).toBe('Old lines 84–85');
  });

  it('names a range from a removed line to an added one, also where both have the same number', () => {
    expect(range({ originalStartLine: 86, originalLine: 88, startSide: 'LEFT' })).toBe('Removed line 86 to line 88');
    expect(range({ originalStartLine: 86, originalLine: 86, startSide: 'LEFT' })).toBe('Removed line 86 to line 86');
  });

  it('names only where it ends when the side it starts on is not stored', () => {
    expect(range({ originalStartLine: 86, originalLine: 88 })).toBe('Ends on line 88');
  });

  it('keeps an outdated thread on the lines it was left on', () => {
    for (const line of [null, 140]) expect(range({ line, originalLine: 87, outdated: true })).toBe('Line 87');
  });

  it('keeps its place without a stored diff, and has none for a whole file', () => {
    expect(range({ originalLine: 87, diffHunk: null })).toBe('Line 87');
    expect(range({ originalLine: 87, diffHunk: null, side: 'LEFT' })).toBe('Old line 87');
    expect(range({ originalStartLine: 86, originalLine: 87, diffHunk: null, startSide: 'RIGHT' })).toBe('Lines 86–87');
    expect(range({ originalLine: null, line: null })).toBeNull();
  });
});
