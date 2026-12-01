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
import { answeredIn, threadOfComment, threadOfWords, type StoredThread } from './storedThreads';

const comment = (remoteId: number, actor: string | null, timestamp: string, body: string | null = 'words'): PullTimelineCommentDto =>
  ({ remoteId, actor, actorAvatarUrl: null, actorBot: false, timestamp, body, htmlUrl: null, reviewId: null, inReplyToId: null, reactions: [] });
const thread = (remoteId: number, path: string, comments: PullTimelineCommentDto[]): StoredThread =>
  ({ actor: 'sam', eventType: 'review_thread', timestamp: null, body: null, remoteId, payload: { ...EMPTY_TIMELINE_PAYLOAD, path, comments } });

const cache = thread(1, 'Cache.java', [comment(1, 'sam', '2026-11-30T08:00:00Z'), comment(2, 'you', '2026-11-30T09:00:00Z'), comment(3, 'Sam', '2026-11-30T10:00:00Z', 'and then?')]);
const store = thread(7, 'Store.java', [comment(7, 'sam', '2026-11-30T10:00:00Z')]);

describe('A card’s review thread', () => {
  it('is found by its own id, or the id of any comment in it', () => {
    expect(threadOfComment([store, cache], 1)).toBe(cache);
    expect(threadOfComment([store, cache], 3)).toBe(cache);
    expect(threadOfComment([store, cache], 9)).toBeNull();
  });

  it('is found by the exact words’ file, author and time, and only when one thread holds them', () => {
    expect(threadOfWords([store, cache], { actor: 'sam', timestamp: '2026-11-30T10:00:00.000Z', path: 'Cache.java' })).toBe(cache);
    expect(threadOfWords([store, cache], { actor: 'sam', timestamp: '2026-11-30T10:00:01Z', path: 'Cache.java' })).toBeNull();
    expect(threadOfWords([store, cache], { actor: 'riley', timestamp: '2026-11-30T10:00:00Z', path: 'Cache.java' })).toBeNull();
    expect(threadOfWords([store, cache], { actor: 'sam', timestamp: '2026-11-30T10:00:00Z', path: null })).toBeNull();
    // A submitted review creates its comments at one instant, so two threads of a file can match.
    const twin = thread(8, 'Cache.java', [comment(8, 'sam', '2026-11-30T10:00:00Z')]);
    expect(threadOfWords([cache, twin], { actor: 'sam', timestamp: '2026-11-30T10:00:00Z', path: 'Cache.java' })).toBeNull();
  });

  it('is answered for the newest words someone else wrote in it', () => {
    expect(answeredIn(cache, 'You')?.remoteId).toBe(3);
    expect(answeredIn(thread(4, 'Cache.java', [comment(4, 'sam', '2026-11-30T08:00:00Z'), comment(5, 'you', '2026-11-30T09:00:00Z')]), 'you')?.remoteId).toBe(4);
    expect(answeredIn(thread(4, 'Cache.java', [comment(4, 'you', '2026-11-30T08:00:00Z'), comment(5, 'sam', '2026-11-30T09:00:00Z', ' ')]), 'you')).toBeNull();
  });
});
