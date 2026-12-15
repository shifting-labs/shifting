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
import { afterEach, describe, expect, it, vi } from 'vitest';
import { EMPTY_TIMELINE_PAYLOAD } from '../pulls/model';
import type { AgendaTargetDto, PullTimelineCommentDto } from '../types';
import { pullTimeline } from './pullTimeline';

const target: AgendaTargetDto = { kind: 'PULL', repo: 'owner/repo', number: 12, workspaceId: 'ws', id: null, connectionId: null, cloudId: null };
const at = (minute: number) => `2026-02-02T09:0${minute}:00Z`;
const comment = (remoteId: number, minute: number, actor: string, body: string, inReplyToId: number | null): PullTimelineCommentDto =>
  ({ remoteId, actor, body, inReplyToId, actorAvatarUrl: null, actorBot: false, timestamp: at(minute), htmlUrl: null, reviewId: 5, reactions: [] });

afterEach(() => { vi.unstubAllGlobals(); });

describe('Pull request activity in Decide', () => {
  it('interleaves commits, reviews and individual replies at their own times, once per remote id', async () => {
    const review = { actor: 'sam', remoteId: 5, eventType: 'reviewed', timestamp: at(2), body: 'Please fix', payload: { ...EMPTY_TIMELINE_PAYLOAD, state: 'CHANGES_REQUESTED' } };
    const thread = { eventType: 'review_thread', remoteId: 5, payload: { ...EMPTY_TIMELINE_PAYLOAD, path: 'file.ts', originalLine: 7, comments: [
      comment(5, 3, 'sam', 'Which size?', null), comment(6, 5, 'dev', 'Three.', 5),
    ] } };
    const bridge = {
      findStoredPullRequest: vi.fn().mockResolvedValue({ author: 'dev', title: 'Check size', createdAt: at(0), reviewRequestedAt: at(1), headPushedAt: at(4) }),
      findStoredComments: vi.fn().mockResolvedValue([
        { ...review, remoteId: 7, body: '', payload: { ...EMPTY_TIMELINE_PAYLOAD, state: 'COMMENTED' } },
        { ...review, eventType: 'commented', body: 'Thanks!', timestamp: at(6) },
        review,
      ]),
      findStoredReviewThreads: vi.fn().mockResolvedValue([thread, thread]),
      fetchPrDiffCommits: vi.fn().mockResolvedValue([{ sha: '123456789', authoredAt: at(4), author: 'dev', message: 'Fix size' }]),
    };
    vi.stubGlobal('window', { bridge });
    const rows = await pullTimeline(target);
    for (const read of Object.values(bridge)) expect(read).toHaveBeenCalledWith('owner/repo', 12, 'ws');
    expect(rows.map(row => [row.at, row.label, row.text])).toEqual([
      [at(0), 'dev · Opened pull request', 'Check size'],
      [at(1), 'Review requested', ''],
      [at(2), 'sam · Changes requested', 'Please fix'],
      [at(3), 'sam · Comment on file.ts:7', 'Which size?'],
      [at(4), 'dev · Commit 1234567', 'Fix size'],
      [at(5), 'dev · Reply on file.ts:7', 'Three.'],
      [at(6), 'sam · Comment', 'Thanks!'],
    ]);
  });

  it('uses the account route and keeps dated facts even when the diff cache is missing', async () => {
    const bridge = {
      findStoredPullRequest: vi.fn().mockResolvedValue({ createdAt: null, headRef: 'feature', headPushedAt: at(1), mergedAt: at(3) }),
      findStoredComments: vi.fn().mockResolvedValue([{ eventType: 'commented', timestamp: null, body: 'No date' }]),
      findStoredReviewThreads: vi.fn().mockResolvedValue([]),
      fetchPrDiffCommits: vi.fn().mockRejectedValue(new Error('No stored diff')),
    };
    vi.stubGlobal('window', { bridge });
    const rows = await pullTimeline({ ...target, workspaceId: null, accountId: 9 });
    for (const read of Object.values(bridge)) expect(read).toHaveBeenCalledWith('owner/repo', 12, { accountId: 9 });
    expect(rows.map(row => [row.label, row.text])).toEqual([['Branch updated', 'feature'], ['Merged', '']]);
  });

  it('does not look up a pull request for a different kind of target with the same number', async () => {
    const read = vi.fn();
    vi.stubGlobal('window', { bridge: { findStoredPullRequest: read } });
    expect(await pullTimeline({ ...target, kind: 'ISSUE' })).toEqual([]);
    expect(read).not.toHaveBeenCalled();
  });
});
