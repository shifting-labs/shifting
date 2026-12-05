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
import { afterEach, expect, it, vi } from 'vitest';
import { NOTICE_KINDS, approvalTimeLeft, parseNotices, shownAlert, type AppNotice } from './contracts';
import { NoticeStore } from './store';

const now = Date.parse('2026-09-27T10:00:00Z');
const notice = (id: string, kind: AppNotice['kind'] = 'TURN_FINISHED', taskId = 'task'): AppNotice => ({ delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
  id, kind, taskId, workspaceId: 'workspace', turnId: 'turn', reviewId: null, title: 'Fix recovery', pullRequest: null, pullRequestTitle: null, changes: null,
  message: 'Ready', repository: 'owner/repo', laneId: 'codex', occurredAt: new Date(now).toISOString(),
});
afterEach(() => { vi.restoreAllMocks(); });

it('retains recent completions at startup without replaying popups', () => {
  const store = new NoticeStore();
  const old = notice('old'); const question = notice('question', 'QUESTION', 'other');
  store.update([old, question], now);
  expect(store.snapshot(true)).toMatchObject({ notices: [question, old], popupIds: [], viewedIds: [question.id, old.id] });
  const fresh = notice('new'); store.update([fresh, question], now);
  expect(store.snapshot(true)).toMatchObject({ popupIds: ['new'], viewedIds: [question.id] });
  store.dismiss('new'); store.update([fresh, question], now);
  expect(store.snapshot(true).popupIds).toEqual([]);
  store.update([fresh], now);
  expect(store.snapshot(true).notices).toEqual([fresh]);
  store.update([fresh, question], now);
  expect(store.snapshot(true).popupIds).toEqual([]);
  expect(store.snapshot(true).notices).toContainEqual(question);
});

it('shows development and review completions on the first successful refresh', () => {
  const store = new NoticeStore();
  const development = { ...notice('development'), occurredAt: new Date(now - 4 * 3_600_000).toISOString() };
  const review = { ...notice('review', 'TURN_FINISHED', 'review-task'), reviewId: 'review' };
  store.update(parseNotices([development, review]), now);
  expect(store.snapshot(true)).toMatchObject({ notices: [review, development], popupIds: [] });
  store.update([development, review], now + 5000);
  expect(store.snapshot(true).notices).toEqual([review, development]);
  expect(store.snapshot(true).popupIds).toEqual([]);
});

it.each(NOTICE_KINDS)('takes a cleared %s notice off until the backend stops listing it, without suppressing the next turn', kind => {
  const store = new NoticeStore(); store.update([], now);
  const closed = notice('closed', kind);
  const other = notice('other', 'TURN_FINISHED', 'other-task');
  store.update([closed, other], now); store.update([closed, other], now + 10_000);
  store.markViewed(closed.id);
  expect(store.remove(closed.id)).toBe(true);
  expect(store.snapshot(true)).toMatchObject({ notices: [other], popupIds: [other.id], viewedIds: [] });
  store.update([closed, other], now + 15_000);
  expect(store.snapshot(true).notices).toEqual([other]);
  store.update([other], now + 20_000);
  // Listed again once it left, it was brought back.
  store.update([closed, other], now + 25_000);
  expect(store.snapshot(true).notices.map(item => item.id)).toEqual(['closed', 'other']);
  expect(store.remove('missing')).toBe(false);
  const next = { ...notice('next'), turnId: 'next-turn' };
  store.update([next, other], now + 45_000);
  expect(store.snapshot(true).notices).toContainEqual(next);
});

it('shows a notice again when the backend does not take its clear', () => {
  const store = new NoticeStore(); store.update([], now);
  const first = notice('first');
  store.update([first], now); store.remove(first.id);
  store.update([first], now + 1);
  expect(store.snapshot(true).notices).toEqual([]);
  store.keep(first.id); store.update([first], now + 2);
  expect(store.snapshot(true).notices).toEqual([first]);
});
it('retains dismissals after the delivery deduplication cache fills', () => {
  const store = new NoticeStore(); store.update([], now);
  const removed = notice('removed', 'APPROVAL');
  store.update([removed], now); store.remove(removed.id);
  for (let i = 0; i < 4100; i++) store.update([removed, notice(`later-${i}`)], now);
  store.update([removed], now);
  expect(store.snapshot(true).notices).not.toContainEqual(removed);
});

it('replaces a completion with its question and prioritizes requests', () => {
  const store = new NoticeStore(); store.update([], now);
  store.update([notice('done'), notice('other', 'TURN_FINISHED', 'other')], now);
  const question = notice('question', 'QUESTION');
  store.update([question, notice('other', 'TURN_FINISHED', 'other')], now);
  expect(store.snapshot(true).notices.map(item => item.id)).toEqual(['question', 'other']);
  store.dismiss('question');
  expect(store.snapshot(true).notices[0]).toEqual(question);
  expect(store.snapshot(true).popupIds).toEqual(['other']);
});

it('waits for shutdown to remain blocked, without replaying startup or transient recovery', () => {
  const store = new NoticeStore(); store.update([], now);
  const blocked = notice('blocked', 'RECOVERY');
  store.update([blocked], now); store.update([blocked], now + 5000);
  expect(store.snapshot(true).notices).toEqual([]);
  store.update([], now + 8000); store.update([blocked], now + 9000); store.update([blocked], now + 19000);
  expect(store.snapshot(true).popupIds).toEqual(['blocked']);
  store.update([], now + 20000);
  expect(store.snapshot(true).notices).toEqual([]);
  const startup = new NoticeStore(); startup.update([blocked], now); startup.update([blocked], now + 10000);
  expect(startup.snapshot(true)).toMatchObject({ notices: [blocked], popupIds: [] });
});

it('keeps background popups pending for actionable requests', () => {
  const store = new NoticeStore(); store.update([], now);
  const waiting = notice('approval', 'APPROVAL');
  store.update([waiting, ...Array.from({ length: 70 }, (_, i) => ({ ...notice(`done-${i}`, 'TURN_FINISHED', `t-${i}`), delivery: 'PASSIVE' as const }))], now);
  expect(store.snapshot(false).active).toBe(false);
  expect(store.snapshot(true).popupIds).toContain('approval');
});

it('brings an unanswered approval back once in its last minute, even after it was read and closed', () => {
  const store = new NoticeStore(); store.update([], now);
  const approval = { ...notice('approval:one', 'APPROVAL'), expiresAt: new Date(now + 300_000).toISOString() };
  expect(store.update([approval], now)).toEqual([]);
  store.markViewed(approval.id);
  expect(store.update([approval], now + 239_000)).toEqual([]);
  expect(store.snapshot(true)).toMatchObject({ popupIds: [], viewedIds: [approval.id] });
  expect(store.update([approval], now + 241_000)).toEqual([approval.id]);
  expect(store.snapshot(true)).toMatchObject({ popupIds: [approval.id], viewedIds: [] });
  store.dismiss(approval.id);
  expect(store.update([approval], now + 250_000)).toEqual([]);
  expect(store.snapshot(true).popupIds).toEqual([]);
});

it('nudges an approval whose deadline passed while the Mac slept, as long as it is still listed', () => {
  const store = new NoticeStore(); store.update([], now);
  const slept = { ...notice('approval:slept', 'APPROVAL'), expiresAt: new Date(now - 120_000).toISOString() };
  expect(store.update([slept], now)).toEqual([slept.id]);
  expect(store.update([slept], now + 5_000)).toEqual([]);
});

it('alerts held review replies when ready and again for their countdown, with no last-minute nudge', () => {
  const store = new NoticeStore(); store.update([], now);
  const ready = notice('replies:task:1', 'APPROVAL');
  store.update([ready], now);
  expect(store.snapshot(false).popupIds).toEqual([ready.id]);
  const countdown = { ...notice('replies:task:1:last', 'APPROVAL'), expiresAt: new Date(now + 1_500_000).toISOString() };
  expect(store.update([countdown], now + 1_200_000)).toEqual([]);
  expect(store.snapshot(false).popupIds).toEqual([countdown.id]);
  expect(store.update([countdown], now + 1_470_000)).toEqual([]);
});

it('says how long an approval has left, to the nearest minute, and nothing once it expired', () => {
  const at = new Date(now + 300_000).toISOString();
  expect(approvalTimeLeft(at, now + 1_000)).toEqual({ text: '5 min', urgent: false });
  expect(approvalTimeLeft(at, now + 181_000)).toEqual({ text: '2 min', urgent: true });
  expect(approvalTimeLeft(at, now + 215_000)).toEqual({ text: '1 min', urgent: true });
  expect(approvalTimeLeft(at, now + 255_000)).toEqual({ text: '45 s', urgent: true });
  expect(approvalTimeLeft(at, now + 300_000)).toBeNull();
});

it('draws an approval in its last minute over newer alerts, soonest deadline first, and otherwise the newest alert', () => {
  const at = (seconds: number) => new Date(now + seconds * 1000).toISOString();
  const early = { ...notice('approval:early', 'APPROVAL', 'early'), occurredAt: at(-250), expiresAt: at(50) };
  const later = { ...notice('approval:later', 'APPROVAL', 'later'), occurredAt: at(-245), expiresAt: at(55) };
  const calm = { ...notice('approval:calm', 'APPROVAL', 'calm'), occurredAt: at(-30), expiresAt: at(270) };
  const finished = { ...notice('finished', 'TURN_FINISHED', 'finished'), occurredAt: at(-1) };
  expect(shownAlert([], now)).toBeNull();
  expect(shownAlert([calm, finished], now)).toBe(finished);
  expect(shownAlert([calm, later, finished], now)).toBe(later);
  expect(shownAlert([later, early, finished], now)).toBe(early);
});

it('rejects malformed data at the desktop boundary', () => {
  expect(parseNotices([notice('one')])).toEqual([notice('one')]);
  const stuck = notice('stuck:turn-1:1', 'STUCK');
  expect(parseNotices([stuck])).toEqual([stuck]);
  const approval = { ...notice('approval:one', 'APPROVAL'), expiresAt: '2026-09-27T10:05:00Z' };
  expect(parseNotices([approval])).toEqual([approval]);
  expect(parseNotices([{ ...notice('one'), expiresAt: null }])).toEqual([notice('one')]);
  for (const expiresAt of ['', 'soon', 1]) expect(() => parseNotices([{ ...approval, expiresAt }])).toThrow();
  const review = { ...notice('review'), pullRequest: 'owner/repo#42', pullRequestTitle: 'Improve recovery', branch: 'author/recovery',
    changes: { update: false, commits: 2, files: 3, additions: 42, deletions: 12 } };
  expect(parseNotices([review])).toEqual([review]);
  expect(parseNotices([{ ...notice('one'), branch: null }])).toEqual([notice('one')]);
  for (const branch of ['', ' ', 1]) expect(() => parseNotices([{ ...review, branch }])).toThrow();
  const next = { ...notice('next', 'NEXT_WORK'), workItemId: 'work-2' };
  expect(parseNotices([next])).toEqual([next]);
  expect(parseNotices([{ ...notice('one'), workItemId: null }])).toEqual([notice('one')]);
  for (const workItemId of ['', ' ', 1, 'w'.repeat(201)]) expect(() => parseNotices([{ ...next, workItemId }])).toThrow();
  for (const value of [{}, [notice('one'), notice('one')], [{ ...notice('one'), kind: 'RAW_ERROR' }], [{ ...notice('one'), kind: 'MAIL' }], [{ ...notice('one'), occurredAt: 'unknown' }]]) {
    expect(() => parseNotices(value)).toThrow();
  }
  for (const reviewId of [undefined, '', ' ', 1, 'r'.repeat(201)]) expect(() => parseNotices([{ ...notice('one'), reviewId }])).toThrow();
  for (const field of ['pullRequest', 'pullRequestTitle']) {
    for (const value of [undefined, '', ' ', 1, {}, 'a'.repeat(1001)]) expect(() => parseNotices([{ ...review, [field]: value }])).toThrow();
  }
  for (const changes of [undefined, '2 commits', {}, { ...review.changes, update: 'no' }, { ...review.changes, files: -1 }, { ...review.changes, additions: 1.5 }]) {
    expect(() => parseNotices([{ ...review, changes }])).toThrow();
  }
});


it('keeps rule authorization and the verified action outcome across the desktop notice boundary', () => {
  const ruleRun = { subject: 'owner/repo#42', title: 'Improve recovery', occurredAt: '2026-11-01T10:00:00Z', verdict: 'PENDING' as const,
    suggestion: false, skipped: null, outcome: 'MERGED', authorization: { ruleId: 'merge', ruleName: 'Merge approved work', ruleVersion: 2 } };
  const result = { ...notice('rule-action:merge:pr:42'), taskId: 'rule:merge', ruleRun };
  expect(parseNotices([result])).toEqual([result]);
  expect(() => parseNotices([{ ...result, ruleRun: { ...ruleRun, authorization: { ...ruleRun.authorization, ruleVersion: '2' } } }])).toThrow();
});


it('retains passive results without popups and removes absent superseded results immediately', () => {
  const store = new NoticeStore();
  store.update([], now);
  const passive: AppNotice = { ...notice('finished:quiet'), delivery: 'PASSIVE', deliveryReason: 'Nothing needs your decision.' };
  store.update([passive], now);
  expect(store.snapshot(true)).toMatchObject({ notices: [passive], popupIds: [], viewedIds: [passive.id] });
  store.update([], now + 1);
  expect(store.snapshot(true).notices).toEqual([]);
  const replacement = { ...passive, id: 'finished:next' };
  store.update([replacement], now + 2);
  expect(store.snapshot(true)).toMatchObject({ notices: [replacement], popupIds: [] });
});

it('promotes a passive source to an interruption once and retracts its popup when it becomes passive', () => {
  const store = new NoticeStore();
  store.update([], now);
  const passive: AppNotice = { ...notice('result'), delivery: 'PASSIVE', deliveryReason: 'Reviewing the result.' };
  store.update([passive], now);
  const urgent: AppNotice = { ...passive, delivery: 'INTERRUPT', deliveryReason: 'A serious blocker needs your decision.' };
  store.update([urgent], now + 1);
  expect(store.snapshot(false)).toMatchObject({ popupIds: [urgent.id], viewedIds: [] });
  store.dismiss(urgent.id); store.update([urgent], now + 2);
  expect(store.snapshot(false).popupIds).toEqual([]);
  store.update([passive], now + 3);
  expect(store.snapshot(false)).toMatchObject({ notices: [passive], popupIds: [], viewedIds: [passive.id] });
});

it('announces delivered work once, unread until seen', () => {
  const store = new NoticeStore();
  store.update([], now);
  const delivered: AppNotice = { ...notice('finished:published'), delivery: 'ANNOUNCE', deliveryReason: 'The turn delivered its work.' };
  store.update([delivered], now);
  expect(store.snapshot(false)).toMatchObject({ notices: [delivered], popupIds: [delivered.id], viewedIds: [] });
  store.dismiss(delivered.id); store.update([delivered], now + 1);
  expect(store.snapshot(false).popupIds).toEqual([]);
});

it('preserves independent live decisions on the same task', () => {
  const store = new NoticeStore();
  store.update([], now);
  const requests = [notice('approval:a', 'APPROVAL'), notice('approval:b', 'QUESTION')];
  store.update(requests, now);
  expect(store.snapshot(false).notices).toEqual(requests);
});

it('validates delivery and report contracts before applying a notice snapshot', () => {
  for (const delivery of [null, undefined, 'SILENT', true]) expect(() => parseNotices([{ ...notice('one'), delivery }])).toThrow();
  for (const report of [undefined, {}, { state: 'PROGRESS' }]) expect(() => parseNotices([{ ...notice('one'), report }])).toThrow();
  const report = { delivery: 'PASSIVE', deliveryReason: 'Reviewing the result.', state: 'PROGRESS', noticeId: 'one', sourceTurnId: 'turn', assessment: null,
    outcome: null, evidence: [], ruleActions: [], target: { kind: 'TASK', id: 'task', workspaceId: 'workspace', repo: 'owner/repository', number: null, connectionId: null, cloudId: null } };
  expect(parseNotices([{ ...notice('one'), report }])[0].report).toEqual(report);
  expect(() => parseNotices([{ ...notice('one'), report: { ...report, ruleActions: [{ ruleVersion: -1 }] } }])).toThrow();
});


it('restores a temporarily absent result quietly without forgetting a serious result after a day', () => {
  const store = new NoticeStore();
  store.update([], now);
  const result = notice('finished:review');
  store.update([result], now); store.dismiss(result.id);
  store.update([], now + 1); store.update([result], now + 2);
  expect(store.snapshot(false)).toMatchObject({ notices: [result], popupIds: [] });
  store.update([result], now + 86_400_001);
  expect(store.snapshot(false).notices).toEqual([result]);
});

it('clearing a passive assessment cannot suppress its later serious finding', () => {
  const store = new NoticeStore();
  store.update([], now);
  const pending: AppNotice = { ...notice('finished:review'), delivery: 'PASSIVE', deliveryReason: 'Reviewing the result.' };
  store.update([pending], now); store.remove(pending.id);
  store.update([pending], now + 1);
  expect(store.snapshot(false).notices).toEqual([]);
  const serious: AppNotice = { ...pending, delivery: 'INTERRUPT', deliveryReason: 'A serious finding requires review.' };
  store.update([serious], now + 2);
  expect(store.snapshot(false)).toMatchObject({ notices: [serious], popupIds: [serious.id], viewedIds: [] });
});
