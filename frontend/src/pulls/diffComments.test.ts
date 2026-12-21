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
import { reviewDraftFixture, reviewFixture } from './agent-review/fixtures/review';
import { commentLines, diffComments, filterComments, stepComment } from './diffComments';
import { timelineActivity, timelineComment } from './fixtures/pullRequest';

const review = reviewFixture();
const [first, second] = review.findings;
const path = first.path ?? '';
const line = first.endLine ?? 0;
const thread = (remoteId: number, path: string, line: number, resolved: boolean, rootId = remoteId * 10) => timelineActivity({ remoteId },
  { path, line, startLine: null, side: 'RIGHT', resolved, comments: [timelineComment({ remoteId: rootId, actor: 'sam-lee', body: `On ${line}. More words.` })] });

describe('The comments on the Changes page', () => {
  it('draws a posted finding once, as the GitHub thread it became', () => {
    const posted = { ...review, draft: reviewDraftFixture({ items: [{ id: 'item-1', replyToCommentId: null, source: 'AGENT_FINDING', findingId: first.id,
      findingRevision: first.revision, commitId: null, path, side: 'RIGHT', line, startLine: first.startLine, body: first.body,
      included: true, published: true, publication: { state: 'PUBLISHED', remoteReviewId: 7, remoteCommentId: 501, url: null, at: '2026-09-06T16:40:00Z' } }] }) };
    const comments = diffComments({ activities: [thread(5, path, line, false, 501)], review: posted, localThreads: [], paths: [] });

    expect(comments.filter(comment => comment.key === `finding:${first.id}`)).toEqual([]);
    expect(comments.find(comment => comment.key === 'thread:5')).toMatchObject({ from: first.label, private: false, author: 'sam-lee', text: `On ${line}.` });
    // An unposted finding stays the viewer's own.
    expect(comments.find(comment => comment.key === `finding:${second.id}`)?.private).toBe(true);
  });

  it('lists the diff’s files in their order, then other files, each by line', () => {
    const comments = diffComments({ review: undefined, localThreads: [], paths: ['b.ts', 'a.ts'],
      activities: [thread(1, 'a.ts', 9, false), thread(2, 'z.ts', 1, false), thread(3, 'b.ts', 20, true), thread(4, 'b.ts', 3, false), thread(6, 'c.ts', 1, false)] });
    expect(comments.map(comment => comment.key)).toEqual(['thread:4', 'thread:3', 'thread:1', 'thread:6', 'thread:2']);
  });

  it('filters by state and steps round the list', () => {
    const comments = diffComments({ review: undefined, localThreads: [], paths: ['a.ts'],
      activities: [thread(1, 'a.ts', 1, false), thread(2, 'a.ts', 2, true), thread(3, 'a.ts', 3, false)] });
    const open = filterComments(comments, 'open');
    expect(open.map(comment => comment.key)).toEqual(['thread:1', 'thread:3']);
    expect(filterComments(comments, 'resolved').map(comment => comment.key)).toEqual(['thread:2']);
    expect(stepComment(open, 'thread:3', 1)?.key).toBe('thread:1');
    expect(stepComment(open, 'thread:1', -1)?.key).toBe('thread:3');
    // From a comment outside the list, Next starts at the top and Previous at the bottom.
    expect(stepComment(open, 'thread:2', 1)?.key).toBe('thread:1');
    expect(stepComment(open, null, -1)?.key).toBe('thread:3');
    expect(stepComment([], null, 1)).toBeNull();
  });

  it('names lines short', () => {
    expect(commentLines({ startLine: 128, line: 133 })).toBe('L128–133');
    expect(commentLines({ startLine: 42, line: 42 })).toBe('L42');
    expect(commentLines({ startLine: null, line: null })).toBe('File');
  });
});
