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
import { defaultName, instructionName, ruleLines, ruleText } from './AddRuleDialog';

const FORM = { name: '', event: 'REVIEW_REQUESTED' as const, job: 'REVIEW' as const, repositories: '', paths: '', labels: '', how: '' };

describe('Add a rule', () => {
  it('writes the form as a rule file, with a name and instructions when they are left blank', () => {
    expect(ruleText(FORM)).toBe(['---', 'name: Review it when a review is requested from you', 'when: review-requested', 'does: review', 'agrees-when: reviewed', '---',
      'Review it for correctness first, then tests and naming.'].join('\n'));
    expect(defaultName({ event: 'PULL_REQUEST_BEHIND', job: 'REBASE' })).toBe('Rebase the branch when your pull request falls behind its base');
  });

  it('lists each filter once, and leaves out folders for an event without a pull request', () => {
    const text = ruleText({ ...FORM, name: ' Mine ', event: 'ISSUE_ASSIGNED', job: 'TASK', repositories: 'acme/api, acme/api,, acme/web', paths: 'src/**', labels: 'bug',
      how: ' Write a failing test first. ' });
    expect(text).toBe(['---', 'name: Mine', 'when: issue-assigned', 'repositories: [acme/api, acme/web]', 'labels: [bug]', 'does: task', 'agrees-when: started-task', '---',
      'Write a failing test first.'].join('\n'));
    expect(ruleText({ ...FORM, event: 'PULL_REQUEST_UPDATED', paths: 'src/storage/**, docs/**' })).toContain('paths: [src/storage/**, docs/**]');
  });

  it('writes a check of a task called ready, with the instructions the task is sent back with', () => {
    expect(ruleText({ ...FORM, event: 'TASK_READY', job: 'CHECK', paths: 'src/**' })).toBe(['---', 'name: Check it against your rules when a task says its work is ready',
      'when: task-ready', 'does: check', 'agrees-when: asked-for-changes', '---',
      'Fix what makes each rule fail, then finish. If a rule does not fit this work, say why instead of changing it.'].join('\n'));
  });

  it('reads a list one rule a line, without blanks or repeats', () => {
    expect(ruleLines(' All CI checks pass \n\nAll CI checks pass\nUnder 500 changed lines')).toEqual(['All CI checks pass', 'Under 500 changed lines']);
  });

  it('names an instruction by its first line, without the closing period, at most 100 characters', () => {
    expect(instructionName('\n Run the tests first.\nThen commit.')).toBe('Run the tests first');
    expect(instructionName('x'.repeat(120))).toBe(`${'x'.repeat(99)}…`);
  });
});
