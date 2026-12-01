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
import { createElement, Fragment, useEffect } from 'react';
import type { TalkAgent, TalkOfferDto, TaskDiscussionDto } from '../agents/discussions/contracts';
import type { Bridge, PullRequestDto } from '../types';
import { useThreadSnapshot } from '../useThreadSnapshot';
import type { AgentReviewDto } from './agent-review/contracts';
import type { PrivateThreadSource } from './PrivateThread';
import { prepareReviewer } from './prepareReviewer';

export type ReviewCommentHistory = {
  review: Pick<AgentReviewDto, 'id' | 'state'> & { task: Pick<AgentReviewDto['task'], 'id' | 'state'> };
  discussions: TaskDiscussionDto[];
};
type HistoryBridge = Pick<Bridge, 'askReviewCommentThread' | 'resolveReviewDiscussion' | 'retryReviewDiscussion' | 'draftReviewCommentReply'>;
/** Where a comment can be talked over with both agents: how the one without a conversation here is asked first, and what a question would share. */
export type BothAgents = {
  ask: (key: string, question: string, shared: string[]) => Promise<void>;
  offer: (key: string, to: TalkAgent, taskId: string | null) => Promise<TalkOfferDto>;
};
type HistorySnapshot = { id: string; version: number; createdAt: string; histories: ReviewCommentHistory[] };

const answers = ({ review }: ReviewCommentHistory): boolean => review.state === 'OPEN' && review.task.state === 'OPEN';
const lastSaid = (thread: TaskDiscussionDto): number => Math.max(0, ...thread.messages.map(message => Date.parse(message.createdAt)));

/**
 * The current host owns new threads; retained conversations keep the host that already answered them. With both agents, each has its own
 * conversation about a comment, and the one that spoke last goes on unless the user picks the other.
 */
export function mergeReviewCommentHistory(source: PrivateThreadSource, histories: ReviewCommentHistory[], blockedReason: string | null,
  refresh: () => Promise<void>, bridge: HistoryBridge, both?: BothAgents): PrivateThreadSource {
  const host: TalkAgent = source.agent ?? 'REVIEWER';
  // The development task keeps its own conversations, and the reviewer's are beside them.
  const apart = both !== undefined && host === 'DEVELOPER';
  const threads = new Map(source.threads);
  const reviewed = apart ? new Map<string, TaskDiscussionDto>() : threads;
  const earlierThreads = new Map([...source.earlierThreads ?? []].map(([key, values]) => [key, [...values]]));
  const sourceIds = new Set([...source.threads.values(), ...[...earlierThreads.values()].flat()].map(thread => thread.id));
  const owners = new Map<string, ReviewCommentHistory>();
  const retained = histories.flatMap(history => history.discussions
    .filter(thread => thread.comment !== null && thread.messages.length > 0)
    .map(thread => ({ thread, history })))
    // Beside the task's, the conversation of a review that still answers is the one that goes on.
    .sort((left, right) => (apart ? Number(answers(right.history)) - Number(answers(left.history)) : 0)
      || left.thread.createdAt.localeCompare(right.thread.createdAt) || left.thread.id.localeCompare(right.thread.id));
  for (const { thread, history } of retained) {
    if (thread.comment === null) continue;
    owners.set(thread.id, history);
    const key = thread.comment.key;
    const selected = reviewed.get(key);
    if (selected === undefined || selected.messages.length === 0) reviewed.set(key, thread);
    else if (selected.id !== thread.id) {
      const earlier = earlierThreads.get(key) ?? [];
      if (!earlier.some(value => value.id === thread.id)) earlierThreads.set(key, [...earlier, thread]);
    }
  }
  const talks = new Map<string, TaskDiscussionDto[]>();
  if (apart) {
    for (const [key, thread] of reviewed) {
      const own = threads.get(key);
      const talk = own === undefined || own.messages.length === 0 ? [thread] : [own, thread];
      talks.set(key, talk);
      threads.set(key, talk.reduce((newest, each) => lastSaid(each) > lastSaid(newest) ? each : newest));
    }
  }
  const ownerOf = (thread: TaskDiscussionDto | undefined) => thread === undefined || sourceIds.has(thread.id) ? undefined : owners.get(thread.id);
  const agentOf = (thread: TaskDiscussionDto): TalkAgent => ownerOf(thread) === undefined ? host : 'REVIEWER';
  const agentFor = (key: string): TalkAgent => {
    const thread = threads.get(key);
    const owner = ownerOf(thread);
    // A review that ended does not go on by itself where the task can.
    return thread === undefined || thread.messages.length === 0 || apart && owner !== undefined && !answers(owner) ? host : agentOf(thread);
  };
  /** Beside the task's conversations, the review that a question goes to; without one, the first question prepares it. */
  const reviewFor = (key: string): ReviewCommentHistory | undefined => {
    const owner = ownerOf(reviewed.get(key));
    return owner !== undefined && answers(owner) ? owner : histories.find(answers);
  };

  type Status = ReturnType<NonNullable<PrivateThreadSource['statusFor']>>;
  const ready = ({ busy, busyReason, disabledReason, sendDisabledReason }: Status): Status =>
    ({ busy, busyReason, disabledReason, sendDisabledReason: blockedReason ?? sendDisabledReason });
  const answering = 'The agent is answering another question on this review';
  const statusForThread = (key: string, thread = threads.get(key)): Status => {
    const history = ownerOf(thread);
    return ready(history === undefined ? source.statusFor?.(key) ?? source : {
      busy: history.discussions.some(discussion => discussion.pending),
      busyReason: answering,
      disabledReason: answers(history) ? null : 'This review has ended, so its threads are read-only',
      sendDisabledReason: null,
    });
  };
  const statusFor = (key: string, to = agentFor(key)): Status => {
    if (!apart) return to === host ? statusForThread(key) : ready({ busy: false, busyReason: '', disabledReason: null, sendDisabledReason: null });
    return ready(to === host ? source.statusFor?.(key) ?? source
      : { busy: reviewFor(key)?.discussions.some(discussion => discussion.pending) === true, busyReason: answering, disabledReason: null, sendDisabledReason: null });
  };
  const requireReady = (status: Status) => {
    const reason = status.disabledReason ?? status.sendDisabledReason ?? (status.busy ? status.busyReason : null);
    if (reason) throw new Error(reason);
  };
  const owner = (thread: TaskDiscussionDto) => ownerOf(thread)?.review.id;
  const write = async <T,>(action: () => Promise<T>): Promise<T> => {
    const result = await action();
    await refresh();
    return result;
  };
  return {
    ...source,
    threads,
    earlierThreads,
    statusFor,
    sendDisabledReason: blockedReason ?? source.sendDisabledReason,
    ...both === undefined ? {} : {
      talks, agentOf, agentFor,
      agents: host === 'DEVELOPER' ? ['DEVELOPER', 'REVIEWER'] as const : ['REVIEWER', 'DEVELOPER'] as const,
      offer: (key: string, to: TalkAgent) => both.offer(key, to, to === host && apart ? source.taskId ?? null : to !== host && !apart ? null
        : (apart ? reviewFor(key) : ownerOf(threads.get(key)))?.review.task.id ?? (apart ? null : source.taskId ?? null)),
    },
    ask: async (key, question, to = agentFor(key), shared = []) => {
      requireReady(statusFor(key, to));
      const given = shared.length === 0 ? [] as const : [shared] as const;
      const review = apart ? to === host ? undefined : reviewFor(key) : to === host ? ownerOf(threads.get(key)) : undefined;
      await write(async () => {
        if (review !== undefined) await bridge.askReviewCommentThread(review.review.id, key, question, ...given);
        else if (to === host) await (shared.length === 0 ? source.ask(key, question) : source.ask(key, question, to, shared));
        else if (both !== undefined) await both.ask(key, question, shared);
        else throw new Error('That agent cannot be asked here');
      });
    },
    resolve: async (thread, resolved) => {
      const reviewId = owner(thread);
      await write(async () => { await (reviewId === undefined ? source.resolve(thread, resolved)
        : bridge.resolveReviewDiscussion(reviewId, thread.id, resolved, thread.version)); });
    },
    retry: async (thread, messageId) => {
      if (thread.comment === null) throw new Error('This discussion is not a comment thread.');
      requireReady(statusForThread(thread.comment.key, thread));
      const reviewId = owner(thread);
      await write(async () => { await (reviewId === undefined ? source.retry(thread, messageId) : bridge.retryReviewDiscussion(reviewId, thread.id, messageId)); });
    },
    draftReply: async thread => {
      if (thread.comment === null) throw new Error('This discussion is not a comment thread.');
      requireReady(statusForThread(thread.comment.key, thread));
      const reviewId = owner(thread);
      return write(() => reviewId === undefined ? source.draftReply(thread) : bridge.draftReviewCommentReply(reviewId, thread.id));
    },
  };
}

/** `startDeveloper` asks the task of the user's own pull request that has none yet. Someone else's never gets one from a question. */
export function useReviewCommentHistory(source: PrivateThreadSource | undefined, pr: Pick<PullRequestDto, 'repo' | 'number'> | null,
  workspaceId: string | undefined, active: boolean, startDeveloper?: BothAgents['ask']): PrivateThreadSource | undefined {
  const query = source === undefined || pr === null || workspaceId === undefined ? null : { workspaceId, repo: pr.repo.toLowerCase(), number: pr.number };
  const { items, error, setError, refresh } = useThreadSnapshot<NonNullable<typeof query>, HistorySnapshot>(query, active, async target => {
    const reviews = (await window.bridge.listAgentReviews(target.workspaceId))
      .filter(review => review.workspaceId === target.workspaceId && review.repo.toLowerCase() === target.repo
        && review.number === target.number && review.replay === undefined);
    const histories = await Promise.all(reviews.map(async review => ({ review, discussions: (await window.bridge.listReviewDiscussions(review.id))
      .filter(thread => thread.comment === null || (thread.comment.repo.toLowerCase() === target.repo && thread.comment.number === target.number)) })));
    return [{ id: 'review-comment-history', version: 0, createdAt: '', histories }];
  });
  const scope = JSON.stringify(query);
  useEffect(() => { setError(null); }, [scope, setError]);
  if (source === undefined || pr === null || query === null) return source;
  const blockedReason = error !== null ? `Private history unavailable: ${error}` : items.length === 0 ? 'Loading private history…' : null;
  const { bridge } = window;
  const ask: BothAgents['ask'] | undefined = source.agent !== 'DEVELOPER' ? startDeveloper : async (key, question, shared) => {
    const review = await prepareReviewer(query.workspaceId, pr.repo, pr.number);
    await bridge.askReviewCommentThread(review.id, key, question, ...shared.length === 0 ? [] : [shared]);
  };
  const result = mergeReviewCommentHistory(source, items[0]?.histories ?? [], blockedReason, refresh, bridge,
    ask === undefined ? undefined : { ask, offer: (key, to, taskId) => bridge.commentTalk({ ...query, key, to, taskId }) });
  return error === null ? result : { ...result, setup: createElement(Fragment, null, source.setup,
    createElement('button', { type: 'button', onClick: () => { void refresh(); } }, 'Retry private history')) };
}
