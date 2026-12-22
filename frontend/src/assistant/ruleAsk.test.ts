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
import type { AppNotice } from '../notices/contracts';
import { ruleAsk } from './ruleAsk';

const asked = (taskId: string, message = 'Agreed 10 of 11 times. Activate it?') => ruleAsk({ taskId, title: 'Rebase docs', message } as AppNotice);

it('asks about a built-in rule by what it would do, and about the user’s own rule by its name', () => {
  expect(asked('rule:builtin-hand-off-chores:act:FIX')).toMatchObject({ rule: 'builtin-hand-off-chores', activates: true, stands: 'only watching now',
    question: 'Should an agent start fixing failed checks and conflicts on your pull requests by itself?', agreed: 10, answered: 11,
    record: '10 of the last 11 times, you pushed to the branch yourself.', now: 'It only takes notes. You start every fix.' });
  // The user's own rule may cover one repository only, so the built-in rule's words would say too much.
  expect(asked('rule:r1:act:FIX')?.question).toBe('Should “Rebase docs” start working by itself?');
  expect(asked('rule:r1:suggest:TASK')).toMatchObject({ activates: false, question: 'Should “Rebase docs” start preparing work for you?' });
});

it('has words for every step and job the backend asks about', () => {
  for (const step of ['suggest:REVIEW', 'suggest:TASK', 'activate:REVIEW', 'act:FIX', 'act:CHECK', 'act:MERGE', 'act:ALLOW']) {
    expect(asked(`rule:r1:${step}`), step).not.toBeNull();
  }
  // Shifting ships no permission rule; each rule it ships has a question of its own.
  for (const step of ['suggest:REVIEW', 'suggest:TASK', 'activate:REVIEW', 'act:FIX', 'act:CHECK', 'act:MERGE']) {
    expect(asked(`rule:builtin-x:${step}`)?.question, step).not.toContain('Rebase docs');
  }
  expect(asked('rule:r1:suggest:MERGE')).toBeNull();
});
