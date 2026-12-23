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
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import type { RunningTask } from '../agents/runningTaskModel';
import type { WaitingCard } from '../assistant/model';
import { headMoved, openFindings } from '../assistant/results';
import { answeredIn, threadStart, type StoredThread } from '../home/storedThreads';
import type { AppNotice } from '../notices/contracts';
import type { EventReadDto, PullRequestDto, WaitingDto } from '../types';

/** Decide asks about a review only once its author has waited this long; until then the reviews line holds it. */
const OVERDUE_MS = 2 * 86_400_000;
/** A request of the user's team that nobody touched for this long is left out. */
const TEAM_QUIET_MS = 14 * 86_400_000;

/** Someone else's pull request that waits for the user's review, or that moved on without asking for one. */
export type Review = {
  /** `owner/name#12` in lower case. */
  key: string;
  /** The agenda's name for it, which Later and Dismiss go by. */
  ref: string;
  repo: string;
  number: number;
  title: string;
  author: string | null;
  workspaceId?: string;
  accountId?: number;
  /** Since when its author waits for the user; null when nobody does. */
  at: string | null;
  /** The user reviewed it before. */
  again: boolean;
  /** The commits pushed since that review, as far as they are stored. */
  commits: number;
  /** Why it is listed though nobody asked; null when someone did. */
  unasked: string | null;
  /** The user follows its updates and it was pushed since they said so, which counts as asking. */
  followed: boolean;
  /** How many comments the user's reviewer left to check; null until it has read the newest commits. */
  ready: number | null;
  /** The reviewer is reading it now. */
  reading: boolean;
  /** The notice of what the reviewer ended with there, a result or a failure. */
  result: string | null;
  /** Its stored row; null before the first read. */
  pr: PullRequestDto | null;
};

export type Reviews = { asked: Review[]; unasked: Review[] };

export const NO_REVIEWS: Reviews = { asked: [], unasked: [] };

export const pullKey = (repo: string, number: number): string => `${repo}#${number}`.toLowerCase();

/** The pull request a queue item asks the user to review; null for anything else. */
function reviewed({ group, item }: WaitingDto): string | null {
  const { kind, repo, number } = item.target;
  return group === 'people' && kind === 'PULL' && repo !== null && number !== null && (item.action === 'review' || item.action === 're_review') ? pullKey(repo, number) : null;
}

/** What the user's reviewer ended with, a result or a failure. An approval or a question it waits on is not one: only an answer lets it go on. */
const reviewResult = (notice: AppNotice): boolean => notice.reviewId !== null && (notice.kind === 'TURN_FINISHED' || notice.kind === 'FAILURE');

/** What the user's reviewer last ended with on each pull request, and how many of its comments are still to check. */
function readerResults(cards: readonly WaitingCard[]): Map<string, Pick<Review, 'result' | 'ready'>> {
  const results = new Map<string, Pick<Review, 'result' | 'ready'>>();
  for (const card of cards.toSorted((left, right) => left.at - right.at)) {
    if (!('notice' in card) || card.notice.pullRequest === null || !reviewResult(card.notice)) continue;
    const review = 'digest' in card ? card.digest?.review ?? null : null;
    results.set(card.notice.pullRequest.toLowerCase(), { result: card.notice.id,
      ready: review === null || headMoved(review) || review.submittedAt != null ? null : openFindings(review).length });
  }
  return results;
}

/** GitHub names a team it asks as owner/name. A host that names nobody, as GitLab, says nothing about a team. */
const team = (login: string): boolean => login.includes('/');

/** The pull requests the user's reviewer is reading now. */
export const readingNow = (tasks: readonly RunningTask[]): Set<string> => new Set(tasks
  .filter(task => task.kind === 'REVIEW' && task.pullRequestNumber !== null && (task.status === 'RUNNING' || task.status === 'WAITING'))
  .map(task => pullKey(task.repository, task.pullRequestNumber ?? 0)));

/**
 * Other people's pull requests, by whether someone asked the user for a review: by name and not answered since, the longest waiting first,
 * or not at all, such as commits after the user's review or a request of their team.
 */
export function reviewsOf({ waiting, reads, prs, cards, tasks, viewer, now }: {
  waiting: readonly WaitingDto[];
  reads: Record<string, EventReadDto>;
  prs: readonly PullRequestDto[];
  cards: readonly WaitingCard[];
  tasks: readonly RunningTask[];
  viewer: string | null;
  now: number;
}): Reviews {
  const rows = new Map(prs.map(pr => [pullKey(pr.repo, pr.number), pr]));
  const results = readerResults(cards);
  const reading = readingNow(tasks);
  const state = (key: string) => ({ ...results.get(key) ?? { result: null, ready: null }, reading: reading.has(key), pr: rows.get(key) ?? null });
  const asked: Review[] = [];
  const unasked: Review[] = [];
  const listed = new Set<string>();
  for (const entry of waiting) {
    const key = reviewed(entry);
    if (key === null || listed.has(key)) continue;
    listed.add(key);
    const { item } = entry;
    const { repo, number, workspaceId, accountId } = item.target;
    const pr = rows.get(key) ?? null;
    const commits = pr?.commitsSinceReview?.length ?? 0;
    const pushedAt = pr?.headPushedAt ?? null;
    const followed = item.action === 're_review' && pr?.monitoredAt != null && pushedAt !== null && Date.parse(pushedAt) > Date.parse(pr.monitoredAt);
    const wanted = item.action === 'review' || followed;
    const happening = item.status === 'fyi' ? reads[item.ref]?.happening ?? '' : '';
    (wanted ? asked : unasked).push({
      key, ref: item.ref, repo: repo ?? '', number: number ?? 0, title: item.title, author: item.author ?? pr?.author ?? null,
      ...workspaceId !== null && { workspaceId }, ...accountId != null && { accountId }, at: followed ? pushedAt : wanted ? item.at : null,
      again: item.action === 're_review' || pr?.reviewedAt != null, commits, followed,
      unasked: wanted ? null : happening !== '' ? happening : commits === 0 ? 'New commits after your review' : `${plural(commits, 'commit')} after your review`,
      ...state(key),
    });
  }
  const mine = (login: string | null) => viewer !== null && login?.toLowerCase() === viewer.toLowerCase();
  for (const [key, pr] of rows) {
    if (viewer === null || listed.has(key) || pr.origin !== 'REVIEW_REQUESTED' || pr.draft || pr.reviewedAt !== null || (pr.state ?? 'open').toLowerCase() !== 'open'
      || mine(pr.author) || pr.requestedReviewers.some(mine) || !pr.requestedReviewers.some(team) || now - Date.parse(pr.updatedAt) > TEAM_QUIET_MS) continue;
    unasked.push({ key, ref: `pr:${pr.repo}#${pr.number}`, repo: pr.repo, number: pr.number, title: pr.title, author: pr.author,
      ...pr.workspaceId != null && { workspaceId: pr.workspaceId }, ...pr.accountId != null && { accountId: pr.accountId },
      at: null, again: false, commits: 0, followed: false, unasked: 'Asked your team, not you', ...state(key) });
  }
  return { asked, unasked };
}

/**
 * The request Decide brings back: the longest waiting of those past two days. `kept`, once it was the day's, stays the only one, answered
 * too, so old requests never pile up there. Asked for again after that, it waits its two days like any other.
 */
export function reminderOf(asked: readonly Review[], now: number, kept: string | undefined): string | null {
  const late = asked.filter(({ at }) => at !== null && now - Date.parse(at) >= OVERDUE_MS);
  return (kept === undefined ? late[0] : late.find(({ key }) => key === kept))?.key ?? null;
}

/**
 * What Decide still asks once the reviews line holds the reviews: everything but the requests for a review and what the user's reviewer
 * found on them. The day's reminder keeps its request, as the one card about its pull request, whatever was last written there and also
 * when it is new commits the user asked to be told about.
 */
export function withoutReviews(cards: WaitingCard[], waiting: readonly WaitingDto[], asked: readonly Review[], reminder: string | null): { cards: WaitingCard[]; waiting: WaitingDto[] } {
  const held = new Set(asked.map(review => review.key));
  return {
    waiting: waiting.flatMap(entry => {
      const key = reviewed(entry);
      if (key === null) return [entry];
      return key === reminder && held.has(key) ? [{ ...entry, item: { ...entry.item, status: 'open' as const, action: 'review' as const } }] : [];
    }),
    cards: cards.filter(card => !('notice' in card) || !reviewResult(card.notice) || card.notice.pullRequest === null || !held.has(card.notice.pullRequest.toLowerCase())),
  };
}

/** The review an alert's card is about once Decide no longer shows that card: its request, or what the reviewer found. */
export function reviewOfCard(card: string, asked: readonly Review[], notices: readonly AppNotice[]): Review | undefined {
  const notice = notices.find(each => each.id === card);
  return asked.find(review => card === `wait:${review.ref}` || notice !== undefined && reviewResult(notice) && notice.pullRequest?.toLowerCase() === review.key);
}

export const repoShort = (repo: string): string => repo.slice(repo.lastIndexOf('/') + 1);

const hostName = ({ pr }: Review): string => pr?.htmlUrl.includes('/-/merge_requests/') === true ? 'GitLab' : 'GitHub';

/** "yesterday", "5 hours ago", "just now". */
function when(at: string, now: number): string {
  const text = relativeTime(at, { now, style: 'long' });
  return text === 'now' ? 'just now' : text;
}

const newCommits = (count: number): string => plural(count, 'new commit');
const pushed = ({ commits }: Review): string => commits === 0 ? 'pushed new commits' : `pushed ${plural(commits, 'commit')}`;

/** Who waits and since when, after the author's name: "asked yesterday", "asked again 5 hours ago". */
export function askedShort(review: Review, now: number): string {
  const said = review.followed ? pushed(review) : review.again ? 'asked again' : 'asked';
  return review.at === null ? said : `${said} ${when(review.at, now)}`;
}

/** What the author did, after their name, with where: "asked for your review on GitHub". */
export function askedLong(review: Review): string {
  if (review.followed) return `${pushed(review)} after your review`;
  return review.again ? `asked you again on ${hostName(review)}${review.commits === 0 ? '' : `, after ${newCommits(review.commits)}`}` : `asked for your review on ${hostName(review)}`;
}

/** The same on its pull request's page, as the end of a sentence. */
export function askedOnPage(review: Review, now: number): string {
  const since = review.at === null ? '' : ` ${when(review.at, now)}`;
  if (review.followed) return `${pushed(review)} after your review${since}.`;
  return review.again ? `asked you again${since}${review.commits === 0 ? '' : `, after ${newCommits(review.commits)}`}.` : `asked for your review${since}.`;
}

/** A row's line in the run's list: "Asked yesterday", "Asked again, 2 new commits". */
export function askedRow(review: Review, now: number): string {
  if (review.followed) return review.commits === 0 ? 'New commits after your review' : `${plural(review.commits, 'commit')} after your review`;
  if (review.again && review.commits > 0) return `Asked again, ${newCommits(review.commits)}`;
  const words = askedShort(review, now);
  return `${words.charAt(0).toUpperCase()}${words.slice(1)}`;
}

/** How a review of the run ended: what the user submitted, set aside or dismissed, or no longer waiting, such as one merged meanwhile. */
export type RunResult = 'APPROVE' | 'COMMENT' | 'REQUEST_CHANGES' | 'LATER' | 'DISMISSED' | 'GONE';
export type RunResults = ReadonlyMap<string, { result: RunResult; at: number }>;

/**
 * The run's list: every review asked for since it began, in that order. One no longer asked for stays as it was, but for its stored row and
 * whether the reviewer is still on it (`reading`).
 */
export function runEntries(before: readonly Review[], asked: readonly Review[], prs: readonly PullRequestDto[], reading: ReadonlySet<string>): Review[] {
  const now = new Map(asked.map(review => [review.key, review]));
  const known = new Set(before.map(review => review.key));
  return [...before.map(review => now.get(review.key)
    ?? { ...review, reading: reading.has(review.key), pr: prs.find(pr => pullKey(pr.repo, pr.number) === review.key) ?? review.pr }), ...asked.filter(review => !known.has(review.key))];
}

/** How an entry ended; undefined while it waits for the user. One asked for again after it was submitted waits again. */
export function resultOf(entry: Review, results: RunResults, asked: readonly Review[]): RunResult | undefined {
  const listed = asked.some(review => review.key === entry.key);
  const done = results.get(entry.key);
  if (done === undefined) return listed ? undefined : 'GONE';
  return listed && done.result !== 'LATER' && entry.at !== null && Date.parse(entry.at) > done.at ? undefined : done.result;
}

const RESULT_WORDS = { APPROVE: 'Approved', COMMENT: 'Commented', REQUEST_CHANGES: 'Changes requested', LATER: 'Left for later', DISMISSED: 'Dismissed' } as const;

const HANDLED_WORDS = { APPROVED: RESULT_WORDS.APPROVE, COMMENTED: RESULT_WORDS.COMMENT, CHANGES_REQUESTED: RESULT_WORDS.REQUEST_CHANGES, MERGED: 'Merged' } as const;

/** A review that left the list some other way, such as one submitted on the host, says what its stored row knows. */
export function resultWords({ at, pr }: Review, result: RunResult): string {
  if (result !== 'GONE') return RESULT_WORDS[result];
  if (pr?.mergedAt != null || pr?.state?.toLowerCase() === 'merged') return 'Merged';
  if (pr?.state?.toLowerCase() === 'closed') return 'Closed';
  const reviewed = pr?.handledAction != null && pr.reviewedAt !== null && at !== null && Date.parse(pr.reviewedAt) > Date.parse(at);
  return reviewed && pr.handledAction !== null ? HANDLED_WORDS[pr.handledAction] : 'No longer waiting';
}

/** The next review that waits after `from`, else the first that does; null once none does. */
export function nextReview(entries: readonly Review[], from: string | null, waits: (review: Review) => boolean): Review | null {
  const at = entries.findIndex(review => review.key === from);
  return [...entries.slice(at + 1), ...entries.slice(0, at + 1)].find(review => review.key !== from && waits(review)) ?? null;
}

/**
 * The review the user's reviewer reads next: the one on screen, then the one after it, each at most once a run (`tried`). None while it
 * reads one, so it is at most one ahead.
 */
export function toPrepare(entries: readonly Review[], shown: string | null, waits: (review: Review) => boolean, tried: (key: string) => boolean): Review | null {
  if (entries.some(review => review.reading)) return null;
  return [entries.find(review => review.key === shown), nextReview(entries, shown, waits)]
    .find(review => review != null && waits(review) && review.workspaceId !== undefined && review.ready === null && !tried(review.key)) ?? null;
}

const ENDINGS: [RunResult, (count: number) => string][] = [
  ['APPROVE', count => `${count} approved`], ['COMMENT', count => `${count} commented on`], ['REQUEST_CHANGES', count => `${count} sent back for changes`],
  ['LATER', count => `${count} left for later`], ['DISMISSED', count => `${count} dismissed`], ['GONE', count => `${count} no longer waiting`],
];

/** What a finished run says: its title, and the results behind it in one sentence. */
export function runEnd(results: readonly RunResult[]): { title: string; counts: string } {
  const count = (result: RunResult) => results.filter(each => each === result).length;
  const later = count('LATER');
  const sent = count('APPROVE') + count('COMMENT') + count('REQUEST_CHANGES');
  const parts = ENDINGS.flatMap(([result, words]) => count(result) === 0 ? [] : [words(count(result))]);
  return {
    title: later > 0 ? `${sent} sent, ${later} left for later` : results.length === 1 ? 'The review is done' : `All ${results.length} reviews are done`,
    counts: parts.length === 0 ? '' : `${parts.join(', ')}.`,
  };
}

/**
 * What became of one of the user's own comments: its thread was resolved with the code changed or without, its code changed but the thread
 * is still open, someone answered in words, or nothing yet.
 */
export type YourComment = {
  thread: StoredThread;
  /** The comment it began with, which a reply or a resolution names. */
  start: number | null;
  text: string;
  state: 'fixed' | 'resolved' | 'changed' | 'answered' | 'waiting';
  /** The commit that changed its code, where one can be told: the one an answer names, or the only one since it was written. */
  commit: { sha: string; message: string } | null;
  answer: { login: string; text: string } | null;
};

export type SinceReview = {
  at: string;
  /** The commit the review was made on, while it is still one of the pull request's; null once it is gone or when the host does not say. */
  read: string | null;
  commits: { sha: string; message: string }[];
  comments: YourComment[];
};

const same = (one: string | null | undefined, other: string | null | undefined): boolean => one != null && other != null && one.toLowerCase() === other.toLowerCase();
const plain = (body: string | null | undefined): string => (body ?? '').split('\n').map(line => line.trim()).find(line => line !== '' && !line.startsWith('>') && !line.startsWith('```')) ?? '';

/**
 * What happened since the user's last review: the commits pushed, and what became of the comments they left in it or that are still open.
 * Null when they never reviewed it.
 */
export function sinceReview(activity: readonly StoredThread[], viewer: string | null | undefined): SinceReview | null {
  const reviews = activity.filter(each => each.eventType === 'reviewed' && same(each.actor, viewer) && each.timestamp !== null)
    .toSorted((left, right) => Date.parse(left.timestamp ?? '') - Date.parse(right.timestamp ?? ''));
  const began = new Set(activity.flatMap(({ eventType, payload }) => eventType === 'review_thread' ? payload.comments[0]?.reviewId ?? [] : []));
  // GitHub makes each reply in a thread a review of its own, which is not another look at the change.
  const mine = reviews.findLast(({ body, remoteId, payload }) => payload.state !== 'COMMENTED' || (body ?? '').trim() !== '' || remoteId !== null && began.has(remoteId)) ?? reviews.at(-1);
  if (mine?.timestamp == null) return null;
  const at = mine.timestamp;
  const pushed = activity.flatMap(({ eventType, timestamp, payload }) => eventType === 'committed' && payload.commitSha !== null
    ? [{ sha: payload.commitSha, message: (payload.commitMessage ?? '').split('\n')[0], timestamp }] : []);
  // What follows the commit they read is new to them, also when it was written before their review and pushed after it.
  const read = pushed.findIndex(commit => commit.sha === mine.payload.commitSha);
  const commits = pushed.filter(({ timestamp }, index) => read >= 0 ? index > read : timestamp !== null && Date.parse(timestamp) > Date.parse(at)).map(({ sha, message }) => ({ sha, message }));
  const comments = activity.flatMap((thread): YourComment[] => {
    const [first, ...replies] = thread.payload.comments;
    if (thread.eventType !== 'review_thread' || first === undefined || !same(first.actor ?? thread.actor, viewer)) return [];
    const { resolved, outdated } = thread.payload;
    // A comment of an earlier review that is resolved is history.
    if (resolved && first.reviewId !== mine.remoteId) return [];
    const answer = replies.length === 0 ? null : answeredIn(thread, viewer ?? undefined);
    const last = replies.at(-1);
    const named = commits.find(commit => answer?.body != null && new RegExp(`\\b${commit.sha.slice(0, 7)}`, 'i').test(answer.body));
    return [{
      thread, start: threadStart(thread), text: plain(first.body),
      state: resolved ? outdated || named !== undefined ? 'fixed' : 'resolved' : outdated ? 'changed' : last !== undefined && !same(last.actor, viewer) ? 'answered' : 'waiting',
      // A comment of an earlier review may have been out of date before this one.
      commit: named ?? (outdated && commits.length === 1 && first.reviewId === mine.remoteId ? commits[0] : null),
      answer: answer?.actor == null ? null : { login: answer.actor, text: plain(answer.body) },
    }];
  });
  return { at, read: read < 0 ? null : pushed[read].sha, commits, comments };
}

/** How many of the user's comments the author acted on: resolved, or with their code changed. */
export const handledCount = (comments: readonly YourComment[]): number => comments.filter(({ state }) => state !== 'answered' && state !== 'waiting').length;

/** "2 fixed, 1 answered": what became of the user's comments, zeros left out. */
export function commentCounts(comments: readonly YourComment[]): string {
  const count = (state: YourComment['state']) => comments.filter(comment => comment.state === state).length;
  return ([['fixed', 'fixed'], ['resolved', 'resolved'], ['changed', 'changed'], ['answered', 'answered'], ['waiting', 'not answered yet']] as const)
    .flatMap(([state, words]) => count(state) === 0 ? [] : [`${count(state)} ${words}`]).join(', ');
}

/**
 * What is new since the review among the pull request's own commits: the first and the last of them, and what to compare the last with, the
 * commit the user read or else the one before the first. Null when none of them is listed there any more.
 */
export function sinceRange({ read, commits }: Pick<SinceReview, 'read' | 'commits'>, all: readonly { sha: string; parentSha: string | null }[]): { base: string; first: string; last: string } | null {
  const since = new Set(commits.map(commit => commit.sha));
  const first = all.find(commit => since.has(commit.sha));
  const last = all.findLast(commit => since.has(commit.sha));
  const base = read !== null && all.some(commit => commit.sha === read) ? read : first?.parentSha ?? null;
  return first === undefined || last === undefined || base === null ? null : { base, first: first.sha, last: last.sha };
}
