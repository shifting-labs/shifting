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
import { useEffect, useState } from 'react';
import type { AgendaTargetDto, PullRequestDetailDto, PullTimelineCommentDto } from '../types';
import { routeOf } from './RefChips';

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

/**
 * A pull request's stored review threads while a card needs them, read again when `version` changes. It never reaches the host or marks
 * the pull request viewed.
 */
export function useStoredThreads({ repo, number, workspaceId, accountId }: AgendaTargetDto, needed: boolean, version: string | undefined): StoredThread[] {
  const [threads, setThreads] = useState(NO_THREADS);
  useEffect(() => {
    let current = true;
    setThreads(NO_THREADS);
    if (needed && repo !== null && number !== null) {
      void Promise.resolve().then(() => window.bridge.findStoredReviewThreads(repo, number, routeOf(workspaceId ?? undefined, accountId ?? undefined)))
        .then(read => { if (current) setThreads(read); }, () => { /* The card shows the words without their code. */ });
    }
    return () => { current = false; };
  }, [repo, number, workspaceId, accountId, needed, version]);
  return threads;
}
