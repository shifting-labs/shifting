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
import type { AttentionItem } from './attention';
import { updateText } from './Updates';
import { workSentence } from './MyWorkCard';
import type { WaitingDto } from '../types';

const item = { title: 'Read the table log in parallel', reference: 'DEMO-12', number: 12 } as AttentionItem;
const said = (verb: string, actor: string | null = 'sam') => updateText(item, { actor: actor === null ? null : { name: actor, avatarUrl: null }, verb });
const step = (action: string) => ({ item: { action } }) as unknown as WaitingDto;
const lanes = { progress: 2, review: 3, needs: 0, ready: 0 };

describe('Home cards say', () => {
  it('an update as who did what, with its title where the verb points', () => {
    expect(said('approved these changes')).toBe('sam approved “Read the table log in parallel”');
    expect(said('merged this')).toBe('sam merged “Read the table log in parallel”');
    expect(said('reviewed')).toBe('sam reviewed “Read the table log in parallel”');
    expect(said('left a review comment')).toBe('sam left a review comment on “Read the table log in parallel”');
    expect(said('Moved to Done', null)).toBe('DEMO-12 moved to Done: “Read the table log in parallel”');
  });

  it('what My work’s next steps wait on, else where the work stands', () => {
    expect(workSentence([step('merge'), step('rerun'), step('reply')], lanes)).toBe('2 need you, and 1 is ready to merge.');
    expect(workSentence([step('reply')], lanes)).toBe('1 needs you.');
    expect(workSentence([step('merge')], lanes)).toBe('Nothing else needs you; 1 is ready to merge.');
    expect(workSentence([], lanes)).toBe('Nothing needs you: 3 in review, 2 in progress.');
    expect(workSentence([], { progress: 0, review: 0, needs: 0, ready: 0 })).toBe('Nothing of yours is open yet.');
  });
});
