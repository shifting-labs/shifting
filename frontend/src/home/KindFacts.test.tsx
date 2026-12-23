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
import { EMPTY_TIMELINE_PAYLOAD } from '../pulls/model';
import type { PullTimelineCommentDto } from '../types';
import { changesAsked } from './KindFacts';
import type { StoredThread } from './storedThreads';

const comment = (remoteId: number, actor: string, body: string): PullTimelineCommentDto =>
  ({ remoteId, actor, actorAvatarUrl: null, actorBot: false, timestamp: null, body, htmlUrl: null, reviewId: null, inReplyToId: null, reactions: [] });
const thread = (remoteId: number, path: string | null, comments: PullTimelineCommentDto[], more: { resolved?: boolean; outdated?: boolean; line?: number } = {}): StoredThread =>
  ({ actor: comments[0].actor ?? 'sam', eventType: 'review_thread', timestamp: null, body: null, remoteId, payload: { ...EMPTY_TIMELINE_PAYLOAD, path, comments, ...more } });

const spill = thread(1, 'src/SortBuffer.java', [comment(1, 'riley', 'Spill at 80%.'), comment(2, 'you', 'why?'), comment(3, 'riley', '> why?\n\nSo the last page fits.')], { line: 120 });
const tests = thread(4, null, [comment(4, 'riley', 'Cover the spill path.')]);
const done = thread(5, 'A.java', [comment(5, 'riley', 'Done one.')], { resolved: true });
const old = thread(6, 'B.java', [comment(6, 'riley', 'Old one.')], { outdated: true });
const mine = thread(7, 'C.java', [comment(7, 'You', 'My own note.'), comment(8, 'sam', 'agreed')]);

describe('A card’s kind facts', () => {
  it('asks for a change with each open thread someone else began', () => {
    expect(changesAsked([spill, tests, done, old, mine], 'you')).toEqual([spill, tests]);
  });
});
