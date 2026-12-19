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
import { groupTimelineActivities } from '../pulls/PullOverview';
import type { AgendaTargetDto, PullRequestDto } from '../types';
import { routeOf, type StoredThread } from './storedThreads';

/** A pull request as a detail read stored it: what a card draws its activity from. */
export type StoredPull = { pull: PullRequestDto | null; activity: StoredThread[] };

/** A thread drawn elsewhere on the card: at its latest reply, or in the request. Its old place keeps a line that leads there. */
export type MovedThread = { thread: StoredThread; reply: { actor: string; at: string } | null };

/**
 * One event of a pull request's activity on a card: the pull request opened, a group as its page draws it, or the open threads someone
 * replied in after other things happened, which show at that reply.
 */
export type PullEvent = { id: string; at: string; actor: string;
  /** Its place in the history: what came before the pull request opened, such as its first commits, follows that, as on its page. */
  place: number } & (
  { kind: 'opened' }
  | { kind: 'group'; activities: StoredThread[]; moved: MovedThread[] }
  | { kind: 'replies'; threads: StoredThread[]; to: string | null }
);

/** Replies sent this close together, such as a review's, are one event. */
const TOGETHER_MS = 5 * 60_000;

const time = (at: string | null | undefined): number => at == null ? NaN : Date.parse(at);
const isThread = (activity: StoredThread): boolean => activity.eventType === 'review_thread';
const same = (one: string | null, other: string | null): boolean => one?.toLowerCase() === other?.toLowerCase();

// The activity can be stored while the pull request's row is not, or the other way around.
async function stored<T>(read: () => Promise<T>): Promise<T | null> {
  try { return await read(); }
  catch { return null; }
}

/** Reads the pull request and its activity from what is stored, and leaves it unviewed. */
export async function readStoredPull({ kind, repo, number, workspaceId, accountId }: AgendaTargetDto): Promise<StoredPull> {
  if (kind !== 'PULL' || repo === null || number === null) return { pull: null, activity: [] };
  const route = routeOf(workspaceId ?? undefined, accountId ?? undefined);
  const [pull, activity] = await Promise.all([
    stored(() => window.bridge.findStoredPullRequest(repo, number, route)),
    stored(() => window.bridge.findStoredActivity(repo, number, route)),
  ]);
  return { pull, activity: activity ?? [] };
}

/** The last reply in an open thread that came after something else happened. A reply right after its comment leaves the thread where it is. */
function lateReply({ payload }: StoredThread, startedAt: number, happened: readonly number[]): { actor: string; at: string } | null {
  const last = payload.comments.at(-1);
  if (payload.resolved || payload.comments.length < 2 || last?.actor == null || last.timestamp === null) return null;
  const at = time(last.timestamp);
  return happened.some(each => each > startedAt && each < at) ? { actor: last.actor, at: last.timestamp } : null;
}

/** Whose words the last reply in a thread answers; null where the user of its last words only added to their own. */
const answeredBy = ({ payload: { comments } }: StoredThread): string | null =>
  comments.slice(0, -1).findLast(each => !same(each.actor, comments.at(-1)?.actor ?? null))?.actor ?? null;

/**
 * A pull request's events in order, grouped as on its page. A thread is drawn once: where its review is, at its latest reply, or, for one
 * of `shown`, in the card's request. `others` are when the card's other events happened.
 */
export function pullEvents({ pull, activity }: StoredPull, others: readonly number[] = [], shown: ReadonlySet<number | null> = new Set()): PullEvent[] {
  const groups = groupTimelineActivities(activity).filter(([first]) => Number.isFinite(time(first.timestamp)));
  const happened = [...groups.map(([first]) => time(first.timestamp)), ...others];
  const events: PullEvent[] = [];
  const opened = time(pull?.createdAt);
  const placeOf = (at: string | null) => Number.isFinite(opened) ? Math.max(time(at), opened + 1) : time(at);
  if (pull?.createdAt != null && pull.author !== null) events.push({ kind: 'opened', id: 'pull:opened', at: pull.createdAt, place: opened, actor: pull.author });
  const late: { thread: StoredThread; actor: string; at: string }[] = [];
  groups.forEach((activities, index) => {
    const [first] = activities;
    const moved = activities.filter(isThread).flatMap((thread): MovedThread[] => {
      const reply = lateReply(thread, time(first.timestamp), happened);
      const below = shown.has(thread.remoteId);
      if (reply !== null && !below) late.push({ thread, ...reply });
      return reply !== null || below ? [{ thread, reply }] : [];
    });
    // A comment on its own that the request shows is the request itself.
    if (first.eventType === 'review_thread' && moved.length === activities.length && moved.every(each => each.reply === null)) return;
    events.push({ kind: 'group', id: `pull:${first.eventType}:${first.remoteId ?? first.payload.commitSha ?? index}`, at: first.timestamp ?? '', place: placeOf(first.timestamp), actor: first.actor,
      activities, moved });
  });
  late.sort((left, right) => time(left.at) - time(right.at));
  for (const { thread, actor, at } of late) {
    const previous = events.at(-1);
    if (previous?.kind === 'replies' && same(previous.actor, actor) && time(at) - time(previous.at) <= TOGETHER_MS) {
      previous.threads.push(thread);
      previous.at = at;
      previous.place = placeOf(at);
      previous.to = null;
    }
    else events.push({ kind: 'replies', id: `pull:reply:${thread.payload.comments.at(-1)?.remoteId ?? thread.remoteId}`, at, place: placeOf(at), actor, threads: [thread], to: answeredBy(thread) });
  }
  return events.sort((left, right) => left.place - right.place);
}
