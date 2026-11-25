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
import { decisionCounts, decisionLevels } from './RulesPage';

describe('Decide for me on the Rules page', () => {
  it('offers each kind of decision only the levels it can reach', () => {
    expect(decisionLevels('ACT').map(level => level.label)).toEqual(['Watch', 'Suggest', 'Act']);
    expect(decisionLevels('SUGGEST').map(level => level.label)).toEqual(['Watch', 'Suggest']);
  });

  it('counts what happened for a kind, with the sentence on hover, and hides what did not', () => {
    const record = { kind: 'PUSH', level: 'ACT' as const, cap: 'ACT' as const, compared: 0, agreed: 0, acted: 0, wrong: 0, ready: false };
    expect(decisionCounts(record)).toEqual([]);
    expect(decisionCounts({ ...record, acted: 3, wrong: 1, compared: 5, agreed: 4 })).toEqual([
      { text: '✓ 3', title: 'Decided for you 3 times' },
      { text: '✗ 1', title: 'You marked 1 answer wrong' },
      { text: '4/5', title: 'Its pick matched your own answer 4 of 5 times' },
    ]);
  });
});
