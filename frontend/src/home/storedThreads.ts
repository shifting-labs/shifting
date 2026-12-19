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
import { useCallback, useEffect, useState } from 'react';
import type { AgendaTargetDto, PullRequestDetailDto, PullRequestRoute, PullTimelineCommentDto } from '../types';

/** Where a pull request's reads go: its account, or its workspace. */
export const routeOf = (workspaceId?: string, accountId?: number): PullRequestRoute | undefined => accountId !== undefined ? { accountId } : workspaceId;

export type StoredThread = PullRequestDetailDto['recentActivity'][number];

const NO_THREADS: StoredThread[] = [];

/** The thread a comment is in, by its own id or its first comment's. */
export const threadOfComment = (threads: readonly StoredThread[], comment: number): StoredThread | null =>
  threads.find(thread => thread.remoteId === comment || thread.payload.comments.some(each => each.remoteId === comment)) ?? null;

/** The thread that holds exactly these words: same file, author and time. None when no thread does, or more than one. */
export function threadOfWords(threads: readonly StoredThread[], said: { actor: string | null; timestamp: string; path?: string | null }): StoredThread | null {
  if (said.actor === null || said.path == null) return null;
  const author = said.actor.toLowerCase();
  const at = Date.parse(said.timestamp);
  const found = threads.filter(thread => thread.payload.path === said.path
    && thread.payload.comments.some(each => each.actor?.toLowerCase() === author && each.timestamp !== null && Date.parse(each.timestamp) === at));
  return found.length === 1 ? found[0] : null;
}

/** The newest words in a thread that someone other than the user wrote, which a reply there answers. */
export const answeredIn = (thread: StoredThread, viewer: string | undefined): PullTimelineCommentDto | null =>
  thread.payload.comments.findLast(each => each.actor !== null && each.body !== null && each.body.trim() !== ''
    && each.actor.toLowerCase() !== viewer?.toLowerCase()) ?? null;

/** Whether a comment says something: a review that only started threads heads them and says nothing of its own. */
export const saysSomething = (comment: StoredThread): boolean => comment.eventType !== 'reviewed' || (comment.body?.trim() ?? '') !== '';

/** The comment a thread started with: replying there and resolving it both name it. */
export const threadStart = (thread: StoredThread): number | null => thread.payload.comments[0]?.remoteId ?? thread.remoteId;

/** A thread and the pull request's newest commit, as the user read them. The commit is null where none is stored. */
export type ThreadSeen = { thread: string; head: string | null };

export const threadSeen = ({ payload }: StoredThread, head: string | null): ThreadSeen =>
  ({ thread: JSON.stringify([payload.outdated, payload.resolved, payload.comments.map(each => [each.remoteId, each.body])]), head });

/** Whether a thread and its code are still as they were read. A commit that was not stored then says nothing about what changed. */
export const stillSeen = (seen: ThreadSeen, now: ThreadSeen): boolean =>
  seen.thread === now.thread && (seen.head === null || now.head === null || seen.head === now.head);

type PullTarget = Pick<AgendaTargetDto, 'repo' | 'number' | 'workspaceId' | 'accountId'>;

/** The stored threads and the newest stored commit. */
async function readThreads({ repo, number, workspaceId, accountId }: PullTarget): Promise<{ threads: StoredThread[]; head: string | null }> {
  if (repo === null || number === null) return { threads: NO_THREADS, head: null };
  const route = routeOf(workspaceId ?? undefined, accountId ?? undefined);
  const [threads, pull] = await Promise.all([window.bridge.findStoredReviewThreads(repo, number, route),
    Promise.resolve().then(() => window.bridge.findStoredPullRequest(repo, number, route)).catch((): null => null)]);
  return { threads: threads ?? NO_THREADS, head: pull?.headSha ?? null };
}

/**
 * A pull request's stored review threads while a card needs them, read again when `version` changes. It never reaches the host or marks
 * the pull request viewed. What was read stays until it is read again.
 */
export function useStoredThreads({ repo, number, workspaceId, accountId }: PullTarget, needed: boolean, version: string | undefined): {
  threads: StoredThread[];
  /** The pull request's newest commit, as stored. */
  head: string | null;
  reread: () => void;
} {
  const key = needed ? JSON.stringify([repo, number, workspaceId, accountId]) : null;
  const [read, setRead] = useState<{ key: string | null; threads: StoredThread[]; head: string | null }>({ key: null, threads: NO_THREADS, head: null });
  const [again, setAgain] = useState(0);
  useEffect(() => {
    if (key === null) return;
    let current = true;
    void Promise.resolve().then(() => readThreads({ repo, number, workspaceId, accountId }))
      .then(found => { if (current) setRead({ key, ...found }); }, () => { /* The card shows the words without their code. */ });
    return () => { current = false; };
  }, [key, repo, number, workspaceId, accountId, version, again]);
  const reread = useCallback(() => setAgain(value => value + 1), []);
  return key !== null && read.key === key ? { threads: read.threads, head: read.head, reread } : { threads: NO_THREADS, head: null, reread };
}

/**
 * The comments and worded reviews on the pull request itself, as stored, while a card needs them; read again when `version` changes, never
 * from the host.
 */
export function useStoredComments({ repo, number, workspaceId, accountId }: PullTarget, needed: boolean, version: string | undefined): StoredThread[] {
  const key = !needed || repo === null || number === null ? null : JSON.stringify([repo, number, workspaceId, accountId]);
  const [read, setRead] = useState<{ key: string | null; comments: StoredThread[] }>({ key: null, comments: NO_THREADS });
  useEffect(() => {
    if (key === null || repo === null || number === null) return;
    let current = true;
    void Promise.resolve().then(() => window.bridge.findStoredComments(repo, number, routeOf(workspaceId ?? undefined, accountId ?? undefined)))
      .then(comments => { if (current) setRead({ key, comments: comments ?? NO_THREADS }); }, () => { /* A card without its comments still shows the rest. */ });
    return () => { current = false; };
  }, [key, repo, number, workspaceId, accountId, version]);
  return read.key === key ? read.comments : NO_THREADS;
}

/**
 * Refuses to go on when the host has another thread or newer commits than the user read. It reads everything from the host: what is
 * stored can be minutes old, and a usual refresh trusts what it read a moment ago. It does not mark the pull request viewed.
 */
export async function requireThreadSeen(target: PullTarget, comment: number, seen: ThreadSeen): Promise<void> {
  const { repo, number, workspaceId, accountId } = target;
  if (repo === null || number === null) return;
  await window.bridge.refreshAllPullRequestDetailByRef(repo, number, routeOf(workspaceId ?? undefined, accountId ?? undefined));
  const { threads, head } = await readThreads(target);
  const now = threadOfComment(threads, comment);
  if (now === null || !stillSeen(seen, threadSeen(now, head))) {
    throw new Error('This thread or its code changed after you read it. Nothing was sent, and your reply is kept. Read what changed, then send it again.');
  }
}
