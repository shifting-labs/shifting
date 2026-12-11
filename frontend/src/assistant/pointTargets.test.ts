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
import { screenRef } from './model';
import { letters, pullRef, verbText, VERBS } from './pointTargets';

describe('pointing from the bar', () => {
  it('gives each thing in view a letter, home row first, and pairs that start like no single once 26 run out', () => {
    expect(letters(4)).toEqual(['A', 'S', 'D', 'F']);
    expect(letters(26)).toHaveLength(26);
    const many = letters(30);
    expect(new Set(many).size).toBe(30);
    for (const label of many) expect(many.filter(other => other !== label && other.startsWith(label))).toEqual([]);
  });

  it("sends a verb's own words, then what was typed", () => {
    expect(verbText(VERBS.lines[0], '  ')).toBe('Fix these lines');
    expect(verbText(VERBS.lines[0], 'keep retrying 429 ')).toBe('Fix these lines: keep retrying 429');
  });

  it('names a pull request as the page on screen does', () => {
    expect(pullRef('Owner/Repo', 87)).toBe(screenRef(undefined, '#/pulls/Owner/Repo/87', null));
  });
});
