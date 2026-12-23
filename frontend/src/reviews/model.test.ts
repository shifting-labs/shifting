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
import { waitingCards } from '../assistant/model';
import type { DigestReview, ResultDigest } from '../assistant/results';
import type { RunningTask } from '../agents/runningTaskModel';
import type { StoredThread } from '../home/storedThreads';
import type { AppNotice } from '../notices/contracts';
import { EMPTY_TIMELINE_PAYLOAD } from '../pulls/model';
import type { AgendaItemDto, PullRequestDto, PullTimelineCommentDto, WaitingDto } from '../types';
import { askedLong, askedRow, askedShort, commentCounts, handledCount, nextReview, reminderOf, resultOf, resultWords, reviewOfCard, reviewsOf, runEnd, runEntries, sinceRange, sinceReview,
  toPrepare, withoutReviews, type Review, type RunResults } from './model';

const NOW = Date.parse('2026-12-23T12:00:00Z');
const hoursAgo = (hours: number) => new Date(NOW - hours * 3_600_000).toISOString();

const row = (number: number, fields: Partial<PullRequestDto> = {}): PullRequestDto => ({ id: number, repo: 'owner/repo', number, title: `Change ${number}`, author: 'sam', state: 'open', draft: false,
  origin: 'OTHER', requestedReviewers: [], reviewedAt: null, updatedAt: hoursAgo(1), htmlUrl: `https://github.com/owner/repo/pull/${number}`, additions: 3, deletions: 1, ...fields } as PullRequestDto);
const asks = (number: number, action: AgendaItemDto['action'], at: string | null, fields: Partial<AgendaItemDto> = {}): WaitingDto => ({ group: 'people', checks: null, fixable: false, chore: false,
  item: { ref: `pr:owner/repo#${number}`, reason: 'asked', action, title: `Change ${number}`, why: '', at, author: 'sam', status: 'open',
    target: { kind: 'PULL', repo: 'owner/repo', number, workspaceId: 'ws', id: null, connectionId: null, cloudId: null }, ...fields } as AgendaItemDto });
const notice = (id: string, number: number, fields: Partial<AppNotice> = {}): AppNotice => ({ id, kind: 'TURN_FINISHED', taskId: `task-${id}`, workspaceId: 'ws', turnId: 'turn', reviewId: `review-${id}`,
  title: 'Review', pullRequest: `Owner/repo#${number}`, pullRequestTitle: null, changes: null, message: '', repository: 'owner/repo', laneId: 'claude', occurredAt: hoursAgo(1),
  delivery: 'INTERRUPT', deliveryReason: '', report: null, ...fields });
const finding = (id: string, outdated = false) => ({ id, outdated }) as DigestReview['findings'][number];
const digest = (id: string, review: Partial<DigestReview>): ResultDigest => ({ noticeId: id, host: 'GitHub', pull: null, report: null, options: [], asked: null, answer: null,
  review: { reviewedHead: 'a', currentHead: 'a', filesRead: 1, filesChanged: 1, complete: true, omissions: [], warnings: [], commands: [], findings: [], handled: 0, fixTask: null, ...review } });
const cardsOf = (...found: [AppNotice, ResultDigest?][]) => waitingCards(found.map(([each]) => each), [], new Map(found.flatMap(([each, read]) => read === undefined ? [] : [[each.id, read]])));
const reviews = (input: Partial<Parameters<typeof reviewsOf>[0]>) => reviewsOf({ waiting: [], reads: {}, prs: [], cards: [], tasks: [], viewer: 'you', now: NOW, ...input });
const review = (number: number, fields: Partial<Review> = {}): Review => ({ key: `owner/repo#${number}`, ref: `pr:owner/repo#${number}`, repo: 'owner/repo', number, title: `Change ${number}`,
  author: 'sam', workspaceId: 'ws', at: hoursAgo(5), again: false, commits: 0, unasked: null, followed: false, ready: null, reading: false, result: null, pr: row(number), ...fields });

describe('Who asks for a review', () => {
  it('counts a request by name, and leaves new commits nobody asked about apart with their reason', () => {
    const { asked, unasked } = reviews({
      waiting: [asks(1, 'review', hoursAgo(30)), asks(2, 're_review', hoursAgo(5)), asks(3, 're_review', hoursAgo(4), { status: 'fyi' }), asks(4, 'reply', hoursAgo(3))],
      reads: { 'pr:owner/repo#3': { happening: 'Rebased, same change' } as never },
      prs: [row(1), row(2, { reviewedAt: hoursAgo(50), commitsSinceReview: [1, 2, 3].map(sha => ({ sha: `${sha}`, message: '', actor: null, committedAt: hoursAgo(5) })) }), row(3, { reviewedAt: hoursAgo(50) })],
    });
    expect(asked.map(each => each.number)).toEqual([1]);
    expect(unasked.map(each => [each.number, each.unasked, each.at])).toEqual([[2, '3 commits after your review', null], [3, 'Rebased, same change', null]]);
  });

  it('still counts a request by name that its newest activity says nothing about', () => {
    expect(reviews({ waiting: [asks(1, 'review', hoursAgo(3), { status: 'fyi' })], prs: [row(1)] }).asked).toHaveLength(1);
  });

  it('counts the next commits as asking once the user said to be told', () => {
    const { asked: [told], unasked } = reviews({ waiting: [asks(2, 're_review', hoursAgo(5))],
      prs: [row(2, { reviewedAt: hoursAgo(50), monitoredAt: hoursAgo(20), headPushedAt: hoursAgo(5), commitsSinceReview: [{ sha: '1', message: '', actor: null, committedAt: hoursAgo(5) }] })] });
    expect(unasked).toEqual([]);
    // The commits they were looking at when they said so are not the next ones.
    expect(reviews({ waiting: [asks(2, 're_review', hoursAgo(5))], prs: [row(2, { monitoredAt: hoursAgo(1), headPushedAt: hoursAgo(5) })] }).asked).toEqual([]);
    expect([askedShort(told, NOW), askedLong(told), askedRow(told, NOW)]).toEqual(['pushed 1 commit 5 hours ago', 'pushed 1 commit after your review', '1 commit after your review']);
  });

  it('lists a request of the user’s team last, unless it is quiet, a draft, answered, asks them by name too or names no team', () => {
    const team = { origin: 'REVIEW_REQUESTED' as const, requestedReviewers: ['owner/*'] };
    const { unasked } = reviews({ waiting: [asks(9, 're_review', hoursAgo(5))], prs: [row(1, team), row(2, { ...team, updatedAt: hoursAgo(24 * 15) }), row(3, { ...team, draft: true }),
      row(4, { ...team, reviewedAt: hoursAgo(9) }), row(5, { ...team, requestedReviewers: ['You', 'owner/core'] }), row(8, { ...team, requestedReviewers: [] }), row(6, { ...team, author: 'YOU' }), row(7, { ...team, state: 'merged' })] });
    expect(unasked.map(each => [each.number, each.unasked])).toEqual([[9, 'New commits after your review'], [1, 'Asked your team, not you']]);
  });

  it('says who waits, since when and after what', () => {
    expect(askedShort(review(1, { at: hoursAgo(30) }), NOW)).toBe('asked yesterday');
    expect(askedLong(review(1))).toBe('asked for your review on GitHub');
    expect(askedRow(review(1, { at: hoursAgo(4) }), NOW)).toBe('Asked 4 hours ago');
    const again = review(1, { again: true, commits: 2 });
    expect([askedShort(again, NOW), askedLong(again), askedRow(again, NOW)]).toEqual(['asked again 5 hours ago', 'asked you again on GitHub, after 2 new commits', 'Asked again, 2 new commits']);
    expect(askedLong(review(1, { pr: row(1, { htmlUrl: 'https://gitlab.example/group/repo/-/merge_requests/1' }) }))).toBe('asked for your review on GitLab');
  });
});

describe('What the user’s reviewer has ready', () => {
  const waiting = [asks(1, 'review', hoursAgo(9))];
  const ready = (...found: [AppNotice, ResultDigest?][]) => reviews({ waiting, prs: [row(1)], cards: cardsOf(...found) }).asked[0].ready;

  it('counts the open comments of its newest result, and none while it has read only older commits', () => {
    expect(ready([notice('n', 1), digest('n', { findings: [finding('a'), finding('b', true), finding('c')] })])).toBe(2);
    expect(ready([notice('n', 1), digest('n', {})])).toBe(0);
    expect(ready([notice('n', 1), digest('n', { currentHead: 'b', findings: [finding('a')] })])).toBeNull();
    expect(ready([notice('n', 1), digest('n', { submittedAt: hoursAgo(1), findings: [finding('a')] })])).toBeNull();
    expect(ready([notice('old', 1, { occurredAt: hoursAgo(8) }), digest('old', { findings: [finding('a')] })], [notice('new', 1), digest('new', { currentHead: 'b' })])).toBeNull();
    expect(ready()).toBeNull();
  });

  it('knows its newest result or failure there, which leaves with the review', () => {
    const result = (...found: [AppNotice, ResultDigest?][]) => reviews({ waiting, prs: [row(1)], cards: cardsOf(...found) }).asked[0].result;
    expect(result([notice('old', 1, { occurredAt: hoursAgo(8) }), digest('old', {})], [notice('failed', 1, { kind: 'FAILURE' })])).toBe('failed');
    expect(result([notice('other', 2)], [notice('approval', 1, { kind: 'APPROVAL' })])).toBeNull();
  });

  it('shows a review at work', () => {
    const task = { kind: 'REVIEW', status: 'RUNNING', repository: 'Owner/Repo', pullRequestNumber: 1 } as RunningTask;
    expect(reviews({ waiting, tasks: [task] }).asked[0].reading).toBe(true);
    expect(reviews({ waiting, tasks: [{ ...task, kind: 'TASK' }] }).asked[0].reading).toBe(false);
  });
});

describe('Decide without reviews', () => {
  const waiting = [asks(1, 'review', hoursAgo(72)), asks(2, 'review', hoursAgo(5)), asks(3, 're_review', hoursAgo(5)), asks(4, 'reply', hoursAgo(5)), { ...asks(5, 'merge', null), group: 'work' as const }];
  const { asked } = reviews({ waiting });

  it('keeps everything but the reviews, and only the day’s reminder among them', () => {
    expect(withoutReviews([], waiting, asked, 'owner/repo#1').waiting.map(each => each.item.target.number)).toEqual([1, 4, 5]);
    expect(withoutReviews([], waiting, asked, null).waiting.map(each => each.item.target.number)).toEqual([4, 5]);
    const quiet = [asks(1, 'review', hoursAgo(72), { status: 'fyi' })];
    expect(withoutReviews([], quiet, reviews({ waiting: quiet }).asked, 'owner/repo#1').waiting[0].item.status).toBe('open');
    // New commits the user asked to be told about are a review to do as well, not words to answer.
    const told = [asks(2, 're_review', hoursAgo(72))];
    const { asked: followed } = reviews({ waiting: told, prs: [row(2, { monitoredAt: hoursAgo(90), headPushedAt: hoursAgo(72) })] });
    expect(withoutReviews([], told, followed, 'owner/repo#2').waiting[0].item.action).toBe('review');
  });

  it('takes what the reviewer found with it, but never what an agent cannot go on without, nor a review the user asked for themselves', () => {
    const cards = cardsOf([notice('found', 2)], [notice('failed', 2, { kind: 'FAILURE', taskId: 'other' })], [notice('stuck', 2, { kind: 'APPROVAL', taskId: 'third' })], [notice('own', 8)]);
    expect(withoutReviews(cards, waiting, asked, null).cards.map(card => card.key).toSorted()).toEqual(['own', 'stuck']);
  });

  it('opens the review an alert was about, now that Decide has no card for it', () => {
    const notices = [notice('found', 2), notice('stuck', 2, { kind: 'APPROVAL' })];
    expect(reviewOfCard('found', asked, notices)?.number).toBe(2);
    expect(reviewOfCard('wait:pr:owner/repo#2', asked, notices)?.number).toBe(2);
    expect(reviewOfCard('stuck', asked, notices)).toBeUndefined();
    expect(reviewOfCard('wait:pr:owner/repo#4', asked, notices)).toBeUndefined();
  });

  it('brings one late request back a day: the longest waiting, and no other once it is answered', () => {
    const late = [review(1, { at: hoursAgo(90) }), review(2, { at: hoursAgo(60) }), review(3, { at: hoursAgo(47) })];
    expect(reminderOf(late, NOW, undefined)).toBe('owner/repo#1');
    expect(reminderOf(late, NOW, 'owner/repo#2')).toBe('owner/repo#2');
    expect(reminderOf(late.slice(1), NOW, 'owner/repo#1')).toBeNull();
    // Asked for again the same day, it is no late request.
    expect(reminderOf([...late.slice(1), review(1, { at: hoursAgo(0) })], NOW, 'owner/repo#1')).toBeNull();
    expect(reminderOf(late.slice(2), NOW, undefined)).toBeNull();
  });
});

describe('A run over the reviews', () => {
  const [one, two, three] = [review(1), review(2), review(3)];
  const done = (...entries: [number, 'APPROVE' | 'COMMENT' | 'LATER', string?][]): RunResults =>
    new Map(entries.map(([number, result, at]) => [`owner/repo#${number}`, { result, at: Date.parse(at ?? hoursAgo(1)) }]));

  it('keeps what it began with in place and adds what is asked meanwhile at the end', () => {
    const entries = runEntries([one, two], [{ ...two, ready: 3 }, three], [row(1, { state: 'merged' }), row(2)], new Set());
    expect(entries.map(each => [each.number, each.ready, each.pr?.state])).toEqual([[1, null, 'merged'], [2, 3, 'open'], [3, null, 'open']]);
    // Whether the reviewer is still on one that is done with decides if it can read another.
    expect(runEntries([{ ...one, reading: true }], [], [], new Set())[0].reading).toBe(false);
    expect(runEntries([{ ...one, reading: true }], [], [], new Set([one.key]))[0].reading).toBe(true);
  });

  it('settles a review by what the user did, and opens it again only when its author asks again', () => {
    const results = done([1, 'APPROVE'], [2, 'LATER']);
    expect(resultOf(one, results, [])).toBe('APPROVE');
    expect(resultOf(one, results, [one])).toBe('APPROVE');
    expect(resultOf({ ...one, at: hoursAgo(0) }, results, [one])).toBeUndefined();
    expect(resultOf({ ...two, at: hoursAgo(0) }, results, [two])).toBe('LATER');
    expect(resultOf(three, results, [three])).toBeUndefined();
    expect(resultOf(three, results, [])).toBe('GONE');
  });

  it('says what became of one that left the list some other way', () => {
    expect(resultWords(one, 'REQUEST_CHANGES')).toBe('Changes requested');
    expect(resultWords(review(1, { pr: row(1, { state: 'merged' }) }), 'GONE')).toBe('Merged');
    expect(resultWords(review(1, { pr: row(1, { state: 'closed' }) }), 'GONE')).toBe('Closed');
    expect(resultWords(review(1, { pr: row(1, { handledAction: 'APPROVED', reviewedAt: hoursAgo(1) }) }), 'GONE')).toBe('Approved');
    expect(resultWords(review(1, { pr: row(1, { handledAction: 'COMMENTED', reviewedAt: hoursAgo(50) }) }), 'GONE')).toBe('No longer waiting');
    expect(resultWords(one, 'GONE')).toBe('No longer waiting');
  });

  it('goes on to the next one that waits, then back to one skipped, and ends when none does', () => {
    const waits = (open: number[]) => (each: Review) => open.includes(each.number);
    expect(nextReview([one, two, three], one.key, waits([1, 2, 3]))?.number).toBe(2);
    expect(nextReview([one, two, three], two.key, waits([1, 2]))?.number).toBe(1);
    expect(nextReview([one, two, three], three.key, waits([3]))).toBeNull();
    expect(nextReview([one, two, three], null, waits([2, 3]))?.number).toBe(2);
  });

  it('has the reviewer read one ahead at most, and only what it can read and has not', () => {
    const all = () => true;
    const next = (entries: Review[], waits: (each: Review) => boolean = all, ...tried: Review[]) => toPrepare(entries, one.key, waits, key => tried.some(each => each.key === key))?.number;
    expect(next([one, two, three])).toBe(1);
    expect(next([{ ...one, ready: 0 }, two, three])).toBe(2);
    expect(next([{ ...one, ready: 0 }, { ...two, ready: 2 }, three])).toBeUndefined();
    expect(next([{ ...one, ready: 0 }, { ...two, reading: true }, three])).toBeUndefined();
    expect(next([{ ...one, workspaceId: undefined }, { ...two, ready: 1 }])).toBeUndefined();
    expect(next([one, two], each => each.number === 2)).toBe(2);
    // When none can start, it asks for these two once and then leaves the rest alone.
    expect(next([one, two, three], all, one)).toBe(2);
    expect(next([one, two, three], all, one, two)).toBeUndefined();
  });

  it('ends with what was done', () => {
    expect(runEnd(['APPROVE', 'COMMENT', 'APPROVE', 'REQUEST_CHANGES'])).toEqual({ title: 'All 4 reviews are done', counts: '2 approved, 1 commented on, 1 sent back for changes.' });
    expect(runEnd(['APPROVE', 'LATER', 'COMMENT', 'COMMENT']).title).toBe('3 sent, 1 left for later');
    expect(runEnd(['GONE'])).toEqual({ title: 'The review is done', counts: '1 no longer waiting.' });
  });
});

describe('What happened since the user’s review', () => {
  const comment = (remoteId: number, actor: string, body: string, reviewId: number | null = null): PullTimelineCommentDto =>
    ({ remoteId, actor, actorAvatarUrl: null, actorBot: false, timestamp: null, body, htmlUrl: null, reviewId, inReplyToId: null, reactions: [] });
  const event = (eventType: string, actor: string, hours: number, payload: Partial<StoredThread['payload']> = {}, remoteId: number | null = null): StoredThread =>
    ({ actor, eventType, timestamp: hoursAgo(hours), body: null, remoteId, payload: { ...EMPTY_TIMELINE_PAYLOAD, ...payload } });
  const thread = (comments: PullTimelineCommentDto[], state: { resolved?: boolean; outdated?: boolean } = {}) => event('review_thread', comments[0].actor ?? '', 48, { comments, ...state }, comments[0].remoteId);
  const pushed = (sha: string, message: string, hours: number) => event('committed', 'sam', hours, { commitSha: sha, commitMessage: message });
  const activity = [
    event('reviewed', 'You', 90, {}, 1), pushed('0000000aaa', 'Before the review', 60), event('reviewed', 'you', 50, {}, 2), event('reviewed', 'riley', 49, {}, 3),
    pushed('4f1a2b9ccc', 'Keep the old method as deprecated\n\nbody', 6), pushed('8c7d6e5ddd', 'Test an empty region', 5),
    thread([comment(10, 'you', 'Keep the old method for one release.', 2), comment(11, 'sam', 'Done in 4f1a2b9.')], { resolved: true, outdated: true }),
    thread([comment(20, 'you', '> quoted\n\nPlease cover an empty region.', 2)], { outdated: true }),
    thread([comment(30, 'you', 'Why is this public now?', 2), comment(31, 'sam', 'Two connectors need it.')]),
    thread([comment(40, 'you', 'And here?', 2)]),
    thread([comment(50, 'you', 'Settled long ago.', 1)], { resolved: true }),
    thread([comment(60, 'riley', 'Not yours.', 3)]),
  ];

  it('names the commits after the last review and what became of each comment', () => {
    const since = sinceReview(activity, 'you');
    expect(since?.commits.map(commit => commit.message)).toEqual(['Keep the old method as deprecated', 'Test an empty region']);
    expect(since?.comments.map(({ text, state, commit, answer }) => [text, state, commit?.sha ?? null, answer?.text ?? null])).toEqual([
      ['Keep the old method for one release.', 'fixed', '4f1a2b9ccc', 'Done in 4f1a2b9.'],
      // Two commits could have changed it, so none is named.
      ['Please cover an empty region.', 'changed', null, null],
      ['Why is this public now?', 'answered', null, 'Two connectors need it.'],
      ['And here?', 'waiting', null, null],
    ]);
    expect(commentCounts(since?.comments ?? [])).toBe('1 fixed, 1 changed, 1 answered, 1 not answered yet');
    expect(handledCount(since?.comments ?? [])).toBe(2);
  });

  it('counts what was written before the review and pushed after it, once it knows the commit the review read', () => {
    const read = (commitSha: string | null) => sinceReview([event('reviewed', 'you', 50, { commitSha }, 2), pushed('read', 'What they read', 70), pushed('late', 'Pushed later', 60), pushed('new', 'New', 5)], 'you');
    expect(read('read')).toMatchObject({ read: 'read', commits: [{ sha: 'late' }, { sha: 'new' }] });
    expect(read('new')).toMatchObject({ read: 'new', commits: [] });
    // Rebased away, or unknown, only the time is left to go by.
    expect([read('gone'), read(null)].map(since => [since?.read, since?.commits.map(commit => commit.sha)])).toEqual([[null, ['new']], [null, ['new']]]);
  });

  it('names the only commit since as the one that changed the code, and knows nothing without a review', () => {
    const one = activity.filter(each => each.payload.commitSha !== '8c7d6e5ddd');
    expect(sinceReview(one, 'YOU')?.comments[1].commit?.sha).toBe('4f1a2b9ccc');
    // A comment of an earlier review can have been out of date all along.
    const [old] = sinceReview([...one, thread([comment(70, 'you', 'From the first review.', 1)], { outdated: true })], 'you')?.comments.slice(-1) ?? [];
    expect([old.state, old.commit]).toEqual(['changed', null]);
    expect(sinceReview(activity, 'someone')).toBeNull();
    expect(sinceReview(activity, null)).toBeNull();
  });

  it('does not take the user’s reply in a thread for another review', () => {
    const replied = [...activity, event('reviewed', 'you', 5.5, { state: 'COMMENTED' }, 9)];
    expect(sinceReview(replied, 'you')?.commits).toHaveLength(2);
    expect(sinceReview([...replied, event('reviewed', 'you', 5.2, { state: 'APPROVED' }, 12)], 'you')?.commits.map(commit => commit.message)).toEqual(['Test an empty region']);
    expect(sinceReview([event('reviewed', 'you', 5.5, { state: 'COMMENTED' }, 9)], 'you')?.commits).toEqual([]);
  });

  it('finds the new commits among the pull request’s own', () => {
    const all = [['a', 'base'], ['b', 'a'], ['c', 'b'], ['d', 'c']].map(([sha, parentSha]) => ({ sha, parentSha }));
    const commits = (...shas: string[]) => shas.map(sha => ({ sha, message: '' }));
    expect(sinceRange({ read: null, commits: commits('c', 'b') }, all)).toEqual({ base: 'a', first: 'b', last: 'c' });
    expect(sinceRange({ read: 'a', commits: commits('c', 'd') }, all)).toEqual({ base: 'a', first: 'c', last: 'd' });
    expect(sinceRange({ read: 'gone', commits: commits('b') }, all)).toEqual({ base: 'a', first: 'b', last: 'b' });
    expect(sinceRange({ read: null, commits: commits('x') }, all)).toBeNull();
  });
});
