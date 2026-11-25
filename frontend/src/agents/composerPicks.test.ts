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
import { editPicks, insertPick, pickLabel, pickedText, removePickEndingAt, shownPicks } from './composerPicks';

const PR = { ref: 'pr:owner/project#12', title: 'Retry the commit on conflict', number: '#12' };
const TICKET = { ref: 'jira:cloud:10042', title: 'Expire [old] snapshots by branch, keeping the newest ones safe', number: 'ICE-7' };
const WORK = { ref: 'work:w1', title: 'Add a snapshot id column', number: null };

it('labels a pick by its title, cut to forty characters, and its number or key', () => {
  expect(pickLabel(PR)).toBe('Retry the commit on conflict #12');
  expect(pickLabel(TICKET)).toBe('Expire old snapshots by branch, keeping… ICE-7');
  expect(pickLabel(WORK)).toBe('Add a snapshot id column');
});

it('shows each pick as its label and keeps its ref link in the draft', () => {
  const { draft: first, caret } = insertPick('Compare pr:retr', 8, 15, PR);
  expect(first).toBe('Compare [Retry the commit on conflict #12](pr:owner/project#12) ');
  expect(caret).toBe(8 + 'Retry the commit on conflict #12 '.length);
  const { draft } = insertPick(`${first}with work:snap and more`, caret + 5, caret + 14, WORK);
  expect(draft).toBe('Compare [Retry the commit on conflict #12](pr:owner/project#12) with [Add a snapshot id column](work:w1) and more');
  const shown = shownPicks(draft);
  expect(shown.text).toBe('Compare Retry the commit on conflict #12 with Add a snapshot id column and more');
  expect(shown.picks.map(pick => shown.text.slice(pick.start, pick.end))).toEqual(['Retry the commit on conflict #12', 'Add a snapshot id column']);
  expect(pickedText(draft)).toBe(shown.text);
  // A pick put before another keeps the later one's ref.
  expect(insertPick(draft, 0, 0, TICKET).draft).toBe(`[Expire old snapshots by branch, keeping… ICE-7](jira:cloud:10042) ${draft}`);
});

it('keeps picks an edit leaves whole and turns one it changes into plain text', () => {
  const draft = 'A [Fix #1](pr:o/r#1) and [Docs](work:w2)';
  expect(shownPicks(draft).text).toBe('A Fix #1 and Docs');
  expect(editPicks(draft, 'A Fix #1 and Docs!')).toBe('A [Fix #1](pr:o/r#1) and [Docs](work:w2)!');
  expect(editPicks(draft, 'Then A Fix #1 and Docs')).toBe('Then A [Fix #1](pr:o/r#1) and [Docs](work:w2)');
  expect(editPicks(draft, 'A Fix #1, and Docs')).toBe('A [Fix #1](pr:o/r#1), and [Docs](work:w2)');
  expect(editPicks(draft, 'A Fox #1 and Docs')).toBe('A Fox #1 and [Docs](work:w2)');
  expect(editPicks(draft, '')).toBe('');
  expect(editPicks('no picks', 'no picks here')).toBe('no picks here');
});

it('takes a whole pick on Backspace right after its label', () => {
  const draft = 'A [Fix #1](pr:o/r#1) and [Docs](work:w2)';
  expect(removePickEndingAt(draft, 8)).toEqual({ draft: 'A  and [Docs](work:w2)', caret: 2 });
  expect(removePickEndingAt(draft, 17)).toEqual({ draft: 'A [Fix #1](pr:o/r#1) and ', caret: 13 });
  expect(removePickEndingAt(draft, 7)).toBeNull();
});
