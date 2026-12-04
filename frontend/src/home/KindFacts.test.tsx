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
import { EMPTY_TIMELINE_PAYLOAD } from '../pulls/model';
import type { PullTimelineCommentDto } from '../types';
import { ChangesAsked, SinceReview, changesAsked } from './KindFacts';
import type { StoredThread } from './storedThreads';

const comment = (remoteId: number, actor: string, body: string): PullTimelineCommentDto =>
  ({ remoteId, actor, actorAvatarUrl: null, actorBot: false, timestamp: null, body, htmlUrl: null, reviewId: null, inReplyToId: null, reactions: [] });
const thread = (remoteId: number, path: string | null, comments: PullTimelineCommentDto[], more: { resolved?: boolean; outdated?: boolean; line?: number } = {}): StoredThread =>
  ({ actor: comments[0].actor ?? 'sam', eventType: 'review_thread', timestamp: null, body: null, remoteId, payload: { ...EMPTY_TIMELINE_PAYLOAD, path, comments, ...more } });
const text = (html: string) => html.replace(/<[^>]+>/g, '');

const spill = thread(1, 'src/SortBuffer.java', [comment(1, 'riley', 'Spill at 80%.'), comment(2, 'you', 'why?'), comment(3, 'riley', '> why?\n\nSo the last page fits.')], { line: 120 });
const tests = thread(4, null, [comment(4, 'riley', 'Cover the spill path.')]);
const done = thread(5, 'A.java', [comment(5, 'riley', 'Done one.')], { resolved: true });
const old = thread(6, 'B.java', [comment(6, 'riley', 'Old one.')], { outdated: true });
const mine = thread(7, 'C.java', [comment(7, 'You', 'My own note.'), comment(8, 'sam', 'agreed')]);

describe('A card’s kind facts', () => {
  it('lists each open change someone else asked for, with where it is and what they ask there now', () => {
    const asked = changesAsked([spill, tests, done, old, mine], 'you');
    expect(asked).toEqual([spill, tests]);
    expect(text(renderToStaticMarkup(<ChangesAsked asked={asked} viewer="you" />)))
      .toBe('riley asked for 2 changes:1SortBuffer.java · 120So the last page fits.2Cover the spill path.');
    expect(renderToStaticMarkup(<ChangesAsked asked={[]} viewer="you" />)).toBe('');
  });

  it('says what happened since the review, leaving out what did not', () => {
    const answered = thread(9, 'D.java', [comment(9, 'you', 'Why here?'), comment(10, 'sam', 'Because.')]);
    const waiting = thread(11, 'E.java', [comment(11, 'you', 'And here?')]);
    const solved = thread(12, 'F.java', [comment(12, 'you', 'Typo.')], { resolved: true });
    expect(text(renderToStaticMarkup(<SinceReview commits={3} threads={[answered, solved, spill]} viewer="you" />)))
      .toBe('3 commits were pushed since your review. 1 of your 2 comments was resolved, and 1 was answered.');
    expect(text(renderToStaticMarkup(<SinceReview commits={0} threads={[waiting]} viewer="you" />))).toBe('Your comment waits for an answer.');
    expect(text(renderToStaticMarkup(<SinceReview commits={1} threads={[solved]} viewer="you" />)))
      .toBe('1 commit was pushed since your review. Your comment was resolved.');
    expect(renderToStaticMarkup(<SinceReview commits={0} threads={[spill]} viewer="you" />)).toBe('');
  });
});
