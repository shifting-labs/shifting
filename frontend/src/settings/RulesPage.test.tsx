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
import type { AgentRuleDto } from '../types';
import { decisionCounts, decisionLevels, ruleLevels } from './RulesPage';

describe('Decide for me on the Rules page', () => {
  it('offers each kind of decision only the levels it can reach', () => {
    expect(decisionLevels('ACT').map(level => level.label)).toEqual(['Watch', 'Suggest', 'Act']);
    expect(decisionLevels('SUGGEST').map(level => level.label)).toEqual(['Watch', 'Suggest']);
  });

  it('offers a check of tasks called ready only Watch and Act, as a chore hand-off is', () => {
    const check: AgentRuleDto = {
      id: 'builtin-check-tasks', version: 1, text: '', mode: 'OBSERVE', paused: false, recordSince: '2026-12-07T08:00:00Z', runs: 0, agreed: 0, edited: 0, disagreed: 0,
      builtIn: true, suggestable: false, answeredSince: 0, rule: { name: 'Check finished tasks', event: 'TASK_READY', repositories: [], paths: [], labels: [], authors: [],
        hosts: [], operations: [], ownedLines: false, action: 'CHECK', agreement: 'ASKED_FOR_CHANGES', withinDays: 2, body: 'Fix what makes each rule fail, then finish.' },
    };
    expect(ruleLevels(check).map(level => level.label)).toEqual(['Off', 'Watch', 'Act']);
  });

  it('counts what happened for a kind, with the sentence on hover, and hides what did not', () => {
    const record = { kind: 'PUSH', level: 'ACT' as const, cap: 'ACT' as const, compared: 0, agreed: 0, acted: 0, wrong: 0, ready: false };
    expect(decisionCounts(record)).toEqual([]);
    expect(decisionCounts({ ...record, acted: 3, wrong: 1, compared: 5, agreed: 4 })).toEqual([
      { mark: 'acted', text: '3', title: 'Decided for you 3 times' },
      { mark: 'wrong', text: '1', title: 'You marked 1 answer wrong' },
      { text: '4/5', title: 'Its pick matched your own answer 4 of 5 times' },
    ]);
  });
});
