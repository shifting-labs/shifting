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
import { displayActor } from '../pulls/model';
import type { PullRequestDetailDto } from '../types';
import { saysSomething, threadStart, type StoredThread } from './storedThreads';

/** What someone asked on the viewer's pull request and nobody answered for them yet. */
export type PullAsk = {
  key: string;
  who: string;
  avatarUrl: string | null;
  at: string | null;
  text: string;
  /** The file and line it is about; null for words on the pull request itself. */
  path: string | null;
  line: number | null;
  /** The review thread a reply goes to, and its first comment; without one the reply is a comment on the pull request. */
  thread: StoredThread | null;
  comment: number | null;
};

const time = (at: string | null) => at === null ? 0 : Date.parse(at);

/** Open threads where someone else spoke last, and comments newer than the viewer's own last one; newest first. */
export function pullAsks(activity: PullRequestDetailDto['recentActivity'], viewer: string | null): PullAsk[] {
  const mine = (actor: string | null) => actor !== null && actor.toLowerCase() === viewer?.toLowerCase();
  const said = activity.filter(each => each.eventType !== 'review_thread' && saysSomething(each));
  const answered = Math.max(0, ...said.filter(each => mine(each.actor)).map(each => time(each.timestamp)));
  const comments = said.filter(each => !mine(each.actor) && !each.payload.actorBot && time(each.timestamp) > answered).map((each, index): PullAsk => ({
    key: `comment:${each.remoteId ?? index}`, who: displayActor(each.actor), avatarUrl: each.payload.actorAvatarUrl, at: each.timestamp, text: each.body?.trim() ?? '',
    path: null, line: null, thread: null, comment: null,
  }));
  const threads = activity.filter(each => each.eventType === 'review_thread' && !each.payload.resolved).flatMap((thread): PullAsk[] => {
    const last = thread.payload.comments.at(-1);
    const comment = threadStart(thread);
    if (last === undefined || last.actor === null || last.actorBot || mine(last.actor) || comment === null) return [];
    return [{ key: `thread:${comment}`, who: displayActor(last.actor), avatarUrl: last.actorAvatarUrl, at: last.timestamp, text: last.body?.trim() ?? '',
      path: thread.payload.path, line: thread.payload.line ?? thread.payload.originalLine, thread, comment }];
  });
  return [...threads, ...comments].filter(each => each.text !== '').sort((left, right) => time(right.at) - time(left.at));
}
