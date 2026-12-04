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
import { describe, expect, it, vi } from 'vitest';
import type { TaskDiscussionDto } from '../agents/discussions/contracts';
import type { PrivateThreadSource } from './PrivateThread';
import { mergeReviewCommentHistory, type ReviewCommentHistory } from './useReviewCommentHistory';

const KEY = 'review_comment:4305473611';
const AT = '2026-10-18T01:00:00Z';

function thread(id = 'original', overrides: Partial<TaskDiscussionDto> = {}): TaskDiscussionDto {
  return {
    id, taskId: 'review-task', turnId: 'review-comment', quote: KEY, occurrence: 1, resolved: false, pending: false,
    providerLane: 'claude', version: 4, createdAt: AT, updatedAt: AT,
    comment: { repo: 'owner/repository', number: 31621, key: KEY }, replyDraft: null, replyDraftError: null,
    messages: [
      { id: 'q1', author: 'USER', body: 'Should this use BaseConnectorTest?', createdAt: AT, error: null },
      { id: 'a1', author: 'AGENT', body: 'Yes, with the Hive-specific cases retained.', createdAt: AT, error: null },
      { id: 'q2', author: 'USER', body: 'Why retain them?', createdAt: AT, error: null },
      { id: 'a2', author: 'AGENT', body: 'They cover additional Hive validation paths.', createdAt: AT, error: null },
    ],
    ...overrides,
  };
}

function history(id = 'original-review', discussions = [thread()], state: 'OPEN' | 'CLOSED' = 'OPEN'): ReviewCommentHistory {
  return { review: { id, state, task: { id: `${id}-task`, state: 'OPEN' } }, discussions };
}

function fixture(values: TaskDiscussionDto[] = []) {
  const source: PrivateThreadSource = {
    threads: new Map(values.flatMap(value => value.comment === null ? [] : [[value.comment.key, value] as const])),
    busy: false, busyReason: 'Current task is busy', disabledReason: null,
    ask: vi.fn(async () => {}), resolve: vi.fn(async () => {}), retry: vi.fn(async () => {}), draftReply: vi.fn(async () => 'Current draft'),
  };
  const bridge = {
    askReviewCommentThread: vi.fn(async () => thread()), resolveReviewDiscussion: vi.fn(async () => thread()),
    retryReviewDiscussion: vi.fn(async () => thread()), draftReviewCommentReply: vi.fn(async () => 'Original draft'),
  };
  const refresh = vi.fn(async () => {});
  return { source, bridge, refresh };
}

describe('retained review comment history', () => {
  it('keeps the original four messages when a later development task and task-bound review have none', async () => {
    const { source, bridge, refresh } = fixture();
    const value = mergeReviewCommentHistory(source, [history('new-task-review', []), history()], null, refresh, bridge);
    expect(value.threads.get(KEY)?.messages).toEqual(thread().messages);
    await value.ask(KEY, 'Would the nested case still be Hive-specific?');
    expect(bridge.askReviewCommentThread).toHaveBeenCalledWith('original-review', KEY, 'Would the nested case still be Hive-specific?');
    expect(source.ask).not.toHaveBeenCalled();
    expect(refresh).toHaveBeenCalledOnce();
  });

  it('routes retry, resolution, and reply drafting through the review that owns the history', async () => {
    const { source, bridge, refresh } = fixture();
    const saved = thread();
    const value = mergeReviewCommentHistory(source, [history('original-review', [saved])], null, refresh, bridge);
    await value.retry(saved, 'q2');
    await value.resolve(saved, true);
    expect(await value.draftReply(saved)).toBe('Original draft');
    expect(bridge.retryReviewDiscussion).toHaveBeenCalledWith('original-review', saved.id, 'q2');
    expect(bridge.resolveReviewDiscussion).toHaveBeenCalledWith('original-review', saved.id, true, saved.version);
    expect(bridge.draftReviewCommentReply).toHaveBeenCalledWith('original-review', saved.id);
    expect(refresh).toHaveBeenCalledTimes(3);
  });

  it('keeps the current source preferred and preserves distinct earlier histories without duplicates', async () => {
    const current = thread('current', { taskId: 'development-task' });
    const { source, bridge, refresh } = fixture([current]);
    const value = mergeReviewCommentHistory(source, [history('duplicate-source', [current]), history()], null, refresh, bridge);
    expect(value.threads.get(KEY)).toBe(current);
    expect(value.earlierThreads?.get(KEY)?.map(saved => saved.id)).toEqual(['original']);
    await value.ask(KEY, 'Continue here');
    await value.ask('review_comment:2', 'New comment');
    await value.resolve(current, true);
    expect(source.ask).toHaveBeenNthCalledWith(1, KEY, 'Continue here');
    expect(source.ask).toHaveBeenNthCalledWith(2, 'review_comment:2', 'New comment');
    expect(source.resolve).toHaveBeenCalledWith(current, true);
    expect(bridge.askReviewCommentThread).not.toHaveBeenCalled();
  });

  it('continues the oldest nonempty thread regardless of review listing order', () => {
    const { source, bridge, refresh } = fixture();
    const newer = thread('newer', { createdAt: '2026-10-19T01:00:00Z' });
    const empty = thread('empty', { createdAt: '2026-10-17T01:00:00Z', messages: [] });
    const value = mergeReviewCommentHistory(source, [history('newer-review', [newer]), history('empty-review', [empty]), history()], null, refresh, bridge);
    expect(value.threads.get(KEY)?.id).toBe('original');
    expect(value.earlierThreads?.get(KEY)?.map(saved => saved.id)).toEqual(['newer']);
  });

  it('shows retained history instead of an empty thread left by an interrupted first submission', async () => {
    const { source, bridge, refresh } = fixture([thread('empty-current', { messages: [] })]);
    const value = mergeReviewCommentHistory(source, [history()], null, refresh, bridge);
    expect(value.threads.get(KEY)?.id).toBe('original');
    expect(value.earlierThreads?.get(KEY)).toBeUndefined();
    await value.ask(KEY, 'Continue the existing conversation');
    expect(bridge.askReviewCommentThread).toHaveBeenCalledWith('original-review', KEY, 'Continue the existing conversation');
    expect(source.ask).not.toHaveBeenCalled();
  });

  it('keeps ended history readable and resolves it locally without allowing a new question', async () => {
    const { source, bridge, refresh } = fixture();
    const saved = thread();
    const value = mergeReviewCommentHistory(source, [history('ended', [saved], 'CLOSED')], null, refresh, bridge);
    expect(value.threads.get(KEY)?.messages).toHaveLength(4);
    expect(value.statusFor?.(KEY).disabledReason).toContain('read-only');
    await expect(value.ask(KEY, 'Follow up')).rejects.toThrow('read-only');
    await value.resolve(saved, true);
    expect(bridge.resolveReviewDiscussion).toHaveBeenCalledWith('ended', saved.id, true, saved.version);
    const removed = history();
    removed.review.task.state = 'COMPLETED';
    expect(mergeReviewCommentHistory(source, [removed], null, refresh, bridge).statusFor?.(KEY).disabledReason).toContain('read-only');
  });

  it('uses the selected history host busy state, including its other passage discussions', async () => {
    const { source, bridge, refresh } = fixture();
    source.busy = true;
    const idle = mergeReviewCommentHistory(source, [history()], null, refresh, bridge);
    expect(idle.statusFor?.(KEY).busy).toBe(false);
    expect(idle.statusFor?.('review_comment:2').busy).toBe(true);
    const pending = thread('passage', { comment: null, pending: true });
    const value = mergeReviewCommentHistory(source, [history('original-review', [thread(), pending])], null, refresh, bridge);
    expect(value.statusFor?.(KEY).busy).toBe(true);
    await expect(value.ask(KEY, 'Follow up')).rejects.toThrow('another question on this review');
    expect(bridge.askReviewCommentThread).not.toHaveBeenCalled();
  });

  it.each(['Loading private history…', 'Private history unavailable: connection failed'])(
    'keeps retained messages and blocks duplicate creation while %s', async reason => {
      const { source, bridge, refresh } = fixture();
      const value = mergeReviewCommentHistory(source, [history()], reason, refresh, bridge);
      expect(value.threads.get(KEY)?.messages).toHaveLength(4);
      expect(value.statusFor?.(KEY).sendDisabledReason).toBe(reason);
      await expect(value.ask(KEY, 'Follow up')).rejects.toThrow(reason);
      await expect(value.ask('review_comment:2', 'New comment')).rejects.toThrow(reason);
      expect(bridge.askReviewCommentThread).not.toHaveBeenCalled();
      expect(source.ask).not.toHaveBeenCalled();
    });

  describe('with both agents', () => {
    const said = (id: string, author: 'USER' | 'AGENT', body: string, minute: number) =>
      ({ id, author, body, createdAt: `2026-10-18T02:${String(minute).padStart(2, '0')}:00Z`, error: null });
    const own = (over: Partial<TaskDiscussionDto> = {}) => thread('developer', { taskId: 'development-task',
      messages: [said('dq', 'USER', 'Is this right?', 1), said('da', 'AGENT', 'Yes.', 2)], ...over });
    const reviewed = (id: string, minute: number, over: Partial<TaskDiscussionDto> = {}) => thread(id, { taskId: `${id}-task`,
      messages: [said(`${id}-q`, 'USER', 'Do you agree?', minute), said(`${id}-a`, 'AGENT', 'Partly.', minute + 1)], ...over });
    const both = () => ({ ask: vi.fn(async () => {}), offer: vi.fn(async () => ({ to: 'REVIEWER' as const, messages: [], total: 0, receiver: null })) });

    function merged(histories: ReviewCommentHistory[], values = [own()], blocked: string | null = null) {
      const made = fixture(values);
      const other = both();
      const source: PrivateThreadSource = { ...made.source, agent: 'DEVELOPER', taskId: 'development-task' };
      return { ...made, other, source, value: mergeReviewCommentHistory(source, histories, blocked, made.refresh, made.bridge, other) };
    }

    it('joins each agent’s conversation, and goes on with the one that spoke last', async () => {
      const { value, source, bridge, other } = merged([history('open', [reviewed('open', 5)])]);
      expect(value.agents).toEqual(['DEVELOPER', 'REVIEWER']);
      expect(value.talks?.get(KEY)?.map(talk => [talk.id, value.agentOf?.(talk)])).toEqual([['developer', 'DEVELOPER'], ['open', 'REVIEWER']]);
      expect(value.threads.get(KEY)?.id).toBe('open');
      expect(value.agentFor?.(KEY)).toBe('REVIEWER');
      expect(value.earlierThreads?.get(KEY)).toBeUndefined();

      await value.ask(KEY, 'Why partly?');
      expect(bridge.askReviewCommentThread).toHaveBeenLastCalledWith('open', KEY, 'Why partly?');
      await value.ask(KEY, 'And you?', 'DEVELOPER', ['open-q', 'open-a']);
      expect(source.ask).toHaveBeenLastCalledWith(KEY, 'And you?', 'DEVELOPER', ['open-q', 'open-a']);
      await value.ask(KEY, 'Settled?', 'REVIEWER', ['dq', 'da']);
      expect(bridge.askReviewCommentThread).toHaveBeenLastCalledWith('open', KEY, 'Settled?', ['dq', 'da']);
      expect(other.ask).not.toHaveBeenCalled();

      await value.offer?.(KEY, 'REVIEWER');
      await value.offer?.(KEY, 'DEVELOPER');
      expect(other.offer.mock.calls).toEqual([[KEY, 'REVIEWER', 'open-task'], [KEY, 'DEVELOPER', 'development-task']]);
      // Each is settled, asked again and drafted from where it is kept.
      await value.retry(reviewed('open', 5), 'open-q');
      await value.draftReply(own());
      expect(bridge.retryReviewDiscussion).toHaveBeenCalledWith('open', 'open', 'open-q');
      expect(source.draftReply).toHaveBeenCalledOnce();
    });

    it('asks the reviewer anew once its review ended, and keeps what that one said', async () => {
      const { value, bridge, other } = merged([history('ended', [reviewed('ended', 5)], 'CLOSED')]);
      expect(value.talks?.get(KEY)?.map(talk => talk.id)).toEqual(['developer', 'ended']);
      expect(value.agentFor?.(KEY)).toBe('DEVELOPER');
      expect(value.statusFor?.(KEY, 'REVIEWER').disabledReason).toBeNull();
      await value.offer?.(KEY, 'REVIEWER');
      expect(other.offer).toHaveBeenLastCalledWith(KEY, 'REVIEWER', null);
      await value.ask(KEY, 'Still?', 'REVIEWER', ['dq', 'da']);
      expect(other.ask).toHaveBeenCalledWith(KEY, 'Still?', ['dq', 'da']);
      expect(bridge.askReviewCommentThread).not.toHaveBeenCalled();
      await expect(value.retry(reviewed('ended', 5), 'ended-q')).rejects.toThrow('read-only');

      // A review that still answers goes on with its own conversation, before an older one that ended.
      const again = merged([history('ended', [reviewed('ended', 5)], 'CLOSED'), history('open', [reviewed('open', 9, { createdAt: '2026-10-20T01:00:00Z' })])]);
      expect(again.value.talks?.get(KEY)?.map(talk => talk.id)).toEqual(['developer', 'open']);
      expect(again.value.earlierThreads?.get(KEY)?.map(talk => talk.id)).toEqual(['ended']);
      // Without a conversation on this comment, the open review still takes the question.
      const other2 = merged([history('open', [])]);
      await other2.value.ask(KEY, 'What do you think?', 'REVIEWER');
      expect(other2.bridge.askReviewCommentThread).toHaveBeenCalledWith('open', KEY, 'What do you think?');
    });

    it('holds back only the agent that is busy, and both while the history loads', async () => {
      const busy = merged([history('open', [reviewed('open', 5, { pending: true })])]);
      expect(busy.value.statusFor?.(KEY, 'REVIEWER').busy).toBe(true);
      expect(busy.value.statusFor?.(KEY, 'DEVELOPER').busy).toBe(false);
      await expect(busy.value.ask(KEY, 'Now?', 'REVIEWER')).rejects.toThrow('another question on this review');
      await busy.value.ask(KEY, 'Meanwhile?', 'DEVELOPER');
      expect(busy.source.ask).toHaveBeenCalledWith(KEY, 'Meanwhile?');

      const loading = merged([], [own()], 'Loading private history…');
      for (const agent of ['DEVELOPER', 'REVIEWER'] as const) await expect(loading.value.ask(KEY, 'Now?', agent)).rejects.toThrow('Loading private history…');
      expect(loading.other.ask).not.toHaveBeenCalled();
    });

    it('makes the task only when the dev agent is asked, where the user’s pull request has none', async () => {
      const made = fixture([reviewed('open', 5)]);
      const other = both();
      const value = mergeReviewCommentHistory({ ...made.source, agent: 'REVIEWER', taskId: 'open-task' }, [], null, made.refresh, made.bridge, other);
      expect(value.agents).toEqual(['REVIEWER', 'DEVELOPER']);
      expect(value.agentFor?.(KEY)).toBe('REVIEWER');
      await value.offer?.(KEY, 'DEVELOPER');
      await value.offer?.(KEY, 'REVIEWER');
      expect(other.offer.mock.calls).toEqual([[KEY, 'DEVELOPER', null], [KEY, 'REVIEWER', 'open-task']]);
      await value.ask(KEY, 'More?');
      expect(made.source.ask).toHaveBeenCalledWith(KEY, 'More?');
      expect(other.ask).not.toHaveBeenCalled();
      await value.ask(KEY, 'Can you fix it?', 'DEVELOPER', ['open-q', 'open-a']);
      expect(other.ask).toHaveBeenCalledWith(KEY, 'Can you fix it?', ['open-q', 'open-a']);
    });

    it('offers and asks only the one there is without them', async () => {
      const made = fixture();
      const value = mergeReviewCommentHistory({ ...made.source, agent: 'REVIEWER' }, [], null, made.refresh, made.bridge);
      expect([value.agents, value.talks, value.offer]).toEqual([undefined, undefined, undefined]);
      await expect(value.ask(KEY, 'Fix it?', 'DEVELOPER')).rejects.toThrow('cannot be asked here');
      expect(made.source.ask).not.toHaveBeenCalled();
    });
  });
});
