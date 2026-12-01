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
import { YOU, alsoWorded, parseWords, withWording, type CommentWords } from './commentWords';

const theirs: CommentWords = { versions: [{ by: 'Reviewer', text: 'Could we keep the group?' }], at: 0, base: null };

describe('A comment’s words', () => {
  it('keep the agent’s wording, and take the user’s typing as one wording', () => {
    const first = withWording(theirs, { by: YOU, text: 'k' }, 'In the review');
    const typed = withWording(withWording(first, { by: YOU, text: 'keep' }, 'In the review'), { by: YOU, text: 'keep it?' }, 'In the review');
    expect(typed).toEqual({ versions: [theirs.versions[0], { by: YOU, text: 'keep it?' }], at: 1, base: 'In the review' });
  });

  it('never lose a wording that another one follows', () => {
    const typed = withWording(theirs, { by: YOU, text: 'keep it?' }, null);
    const reworded = withWording(typed, { by: 'Reviewer', text: 'can we keep it?' }, null);
    const edited = withWording(reworded, { by: YOU, text: 'can we keep it here?' }, null);
    expect(edited.versions.map(each => each.text)).toEqual(['Could we keep the group?', 'keep it?', 'can we keep it?', 'can we keep it here?']);
    expect(edited.at).toBe(3);
    // Back at an earlier wording, an edit becomes the newest one and the rest stay.
    const back = withWording({ ...edited, at: 1 }, { by: YOU, text: 'keep it, please?' }, null);
    expect(back.versions.map(each => each.text)).toEqual(['Could we keep the group?', 'keep it?', 'can we keep it?', 'can we keep it here?', 'keep it, please?']);
    expect(back.at).toBe(4);
  });

  it('take what comes from elsewhere without changing what is in the box', () => {
    const typed = withWording(theirs, { by: YOU, text: 'keep it?' }, 'In the review');
    const also = alsoWorded(typed, { by: 'Reviewer', text: 'Reworded after the talk' });
    expect(also).toEqual({ versions: [...typed.versions, { by: 'Reviewer', text: 'Reworded after the talk' }], at: 1, base: 'In the review' });
    expect(alsoWorded(also, { by: 'Reviewer', text: 'Reworded after the talk' })).toBe(also);
    expect(alsoWorded(also, { by: 'Reviewer', text: '  ' })).toBe(also);
  });

  it('are read back as they were kept, and nothing malformed is', () => {
    const typed = withWording(theirs, { by: YOU, text: 'keep it?' }, 'In the review');
    const stored = JSON.stringify([['review:f1', typed], ['review:f2', { ...typed, at: 2 }], ['review:f3', { versions: [], at: 0, base: null }],
      ['review:f4', { versions: [{ by: YOU }], at: 0, base: null }], ['review:f5', null], ['review:f7', { versions: typed.versions, at: 0 }], 'review:f6', [7, typed]]);
    expect([...parseWords(stored)]).toEqual([['review:f1', typed]]);
    for (const broken of [null, '', '{', '{}', '"words"']) expect(parseWords(broken).size).toBe(0);
  });
});
