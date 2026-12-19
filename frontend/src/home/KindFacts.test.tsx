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

const commit = (sha: string, message: string) => ({ sha, message });

describe('A card’s kind facts', () => {
  it('shows each open change someone else asked for on its code, the first in full and the rest behind a link', () => {
    const asked = changesAsked([spill, tests, done, old, mine], 'you');
    expect(asked).toEqual([spill, tests]);
    const html = renderToStaticMarkup(<ChangesAsked asked={asked} viewer="you" onReply={() => {}} />);
    expect(text(html)).toContain('src/SortBuffer.javaline 120Reply');
    // What riley says there now, past what they quote, rendered as Markdown.
    expect(html).toContain('So the last page fits.');
    expect(text(html)).toContain('1 more comment on the code');
    expect(text(html)).not.toContain('Cover the spill path.');
    expect(renderToStaticMarkup(<ChangesAsked asked={[]} viewer="you" />)).toBe('');
  });

  it('says what happened since the review, a line each, leaving out what did not', () => {
    const answered = thread(9, 'D.java', [comment(9, 'you', 'Why here?'), comment(10, 'sam', 'Because.')]);
    const waiting = thread(11, 'E.java', [comment(11, 'you', 'And here?')]);
    const solved = thread(12, 'F.java', [comment(12, 'you', 'Typo.')], { resolved: true });
    const pushed = [commit('a1b2c3d4e5', 'Keep resets inside sequence groups\n\nbody'), commit('e5f6a7b8c9', 'Read first_value from the newest run')];
    expect(text(renderToStaticMarkup(<SinceReview commits={pushed} threads={[answered, solved, spill]} viewer="you" />)))
      .toBe('a1b2c3dKeep resets inside sequence groupse5f6a7bRead first_value from the newest run1 of your 2 comments resolved1 of your 2 comments answered, still open');
    expect(text(renderToStaticMarkup(<SinceReview commits={[]} threads={[waiting]} viewer="you" />))).toBe('Your comment still waiting for an answer');
    expect(text(renderToStaticMarkup(<SinceReview commits={[]} threads={[solved]} viewer="you" />))).toBe('Your comment resolved');
    expect(renderToStaticMarkup(<SinceReview commits={[]} threads={[spill]} viewer="you" />)).toBe('');
  });
});
