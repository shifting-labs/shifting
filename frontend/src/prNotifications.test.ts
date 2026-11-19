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
import { attentionCandidates, handledEntry } from './home/attention';
import { notificationBody, notificationTitle, notificationVersion, parsePrNotificationState, pendingPrNotifications, type PrNotificationState } from './prNotifications';
import { pr as pullRequest } from './pulls/fixtures/pullRequest';

const baseline = '2026-09-06T10:00:00Z';
const activity = '2026-09-06T10:01:00Z';
const now = Date.parse(activity);
const pr = pullRequest({
  repo: 'owner/repo', title: 'A monitored PR', author: 'someone', htmlUrl: '',
  createdAt: baseline, updatedAt: baseline, origin: 'OTHER', ciStatus: 'FAILING', additions: 0, mergeable: false,
  mergeableState: 'unstable', headRef: 'branch', monitoredAt: baseline, activityAt: activity,
});
const empty = (): PrNotificationState => ({ handled: {}, delivered: {} });

describe('monitored PR notifications', () => {
  it('stays quiet at enable, notifies later CI activity even without updatedAt, and deduplicates restarts', () => {
    expect(pendingPrNotifications([{ ...pr, activityAt: baseline }], empty(), now)).toEqual([]);
    const [item] = pendingPrNotifications([pr], empty(), now);
    expect(item.number).toBe(42);
    const state = parsePrNotificationState(JSON.parse(JSON.stringify({
      handled: {}, delivered: { [item.key]: notificationVersion(item) },
    })));
    expect(pendingPrNotifications([pr], state, now)).toEqual([]);
    expect(pendingPrNotifications([{ ...pr, ciStatus: 'PASSING', activityAt: '2026-09-06T10:02:00Z' }], state, now)).toHaveLength(1);
  });

  it('keeps timed snoozes silent during changes, then delivers the pending change once the snooze expires', () => {
    const item = attentionCandidates([pr])[0];
    const state = { handled: { [item.key]: handledEntry(item, 'snooze', now + 60_000, '1 minute') }, delivered: {} };
    const changed = { ...pr, commentCount: 1, activityAt: '2026-09-06T10:02:00Z' };
    expect(pendingPrNotifications([changed], state, now)).toEqual([]);
    expect(pendingPrNotifications([changed], state, now + 60_000)).toHaveLength(1);
  });

  it('honors acknowledgment and activity snooze, ignores disabled monitors, and reports closure', () => {
    const item = attentionCandidates([pr])[0];
    for (const kind of ['ack', 'snooze'] as const) {
      const state = { handled: { [item.key]: handledEntry(item, kind, null, '') }, delivered: {} };
      expect(pendingPrNotifications([pr], state, now)).toEqual([]);
      expect(pendingPrNotifications([{ ...pr, state: 'closed', activityAt: '2026-09-06T10:02:00Z' }], state, now)).toHaveLength(1);
    }
    expect(pendingPrNotifications([{ ...pr, monitoredAt: null }], empty(), now)).toEqual([]);
    expect(pendingPrNotifications([{ ...pr, origin: 'AUTHORED', monitoredAt: null }], empty(), now)).toEqual([]);
  });

  it('discards invalid persisted snooze and delivery data', () => {
    expect(parsePrNotificationState(null)).toEqual(empty());
    expect(parsePrNotificationState({ handled: { bad: { kind: 'snooze', until: 'forever' } }, delivered: { bad: false } })).toEqual(empty());
  });

  it('reminds again at the snooze deadline without a source update and keeps pinned items quiet', () => {
    const item = attentionCandidates([pr])[0];
    const entry = handledEntry(item, 'snooze', now + 1000, 'later');
    const state: PrNotificationState = {
      handled: { [item.key]: entry }, delivered: { [item.key]: notificationVersion(item) },
    };
    expect(pendingPrNotifications([pr], state, now)).toEqual([]);
    expect(pendingPrNotifications([pr], state, now + 1000)).toHaveLength(1);
    state.delivered[item.key] = notificationVersion(item, entry);
    expect(pendingPrNotifications([pr], state, now + 2000)).toEqual([]);
    const pinned = parsePrNotificationState({ ...empty(), pinnedKeys: [item.key, 7] });
    expect(pinned.pinnedKeys).toEqual([item.key]);
    expect(pendingPrNotifications([pr], pinned, now)).toEqual([]);
  });
});

describe('review request and mention alerts', () => {
  const since = Date.parse(baseline);
  const asked = pullRequest({
    repo: 'owner/repo', title: 'Asks for your review', author: 'someone', htmlUrl: '', createdAt: baseline, updatedAt: activity,
    origin: 'REVIEW_REQUESTED', reviewRequestedAt: activity,
  });
  const asking = (): PrNotificationState => ({ ...empty(), asksSince: since });

  it('alerts once per round of review without a bell, and not for requests from before these alerts began', () => {
    const [item] = pendingPrNotifications([asked], asking(), now);
    expect(notificationTitle(item)).toBe('Review requested · owner/repo#42');
    const delivered = { ...asking(), delivered: { [item.key]: notificationVersion(item) } };
    expect(pendingPrNotifications([{ ...asked, commentCount: 2, updatedAt: '2026-09-06T10:05:00Z' }], delivered, now)).toEqual([]);
    const again = { ...asked, reviewedAt: '2026-09-06T10:02:00Z', handledAction: 'COMMENTED' as const, reviewRequestedAt: '2026-09-06T10:03:00Z' };
    expect(pendingPrNotifications([again], delivered, now)).toHaveLength(1);
    expect(pendingPrNotifications([{ ...asked, reviewRequestedAt: '2026-09-06T09:00:00Z' }], asking(), now)).toEqual([]);
    expect(pendingPrNotifications([asked], empty(), now)).toEqual([]);
  });

  const read = (needsYou: boolean) => ({
    subject: 'pr:owner/repo#42', newest: activity, at: activity, needsYou, actions: [],
    happening: needsYou ? 'riley asks whether deletes need the same retry limit.' : 'riley thanked you for the review.',
    why: needsYou ? 'It asks you directly.' : 'Only thanks; nothing is asked of you.',
  });

  it('alerts once when a pull request mentions the viewer, and keeps when these alerts began', () => {
    const mention = { ...asked, origin: 'OTHER' as const, reviewRequestedAt: null, mentioned: true, mentionRead: read(true) };
    const [item] = pendingPrNotifications([mention], asking(), now);
    expect(notificationTitle(item)).toBe('You were mentioned · owner/repo#42');
    expect(notificationBody(item)).toBe('riley asks whether deletes need the same retry limit.');
    const delivered = { ...asking(), delivered: { [item.key]: notificationVersion(item) } };
    expect(pendingPrNotifications([{ ...mention, updatedAt: '2026-09-06T10:05:00Z' }], delivered, now)).toEqual([]);
    expect(pendingPrNotifications([{ ...mention, mentioned: false }], asking(), now)).toEqual([]);
    expect(parsePrNotificationState(JSON.parse(JSON.stringify(delivered))).asksSince).toBe(since);
  });

  it('waits for a mention to be read, and sends nothing for one that asks nothing', () => {
    const mention = { ...asked, origin: 'OTHER' as const, reviewRequestedAt: null, mentioned: true };
    expect(pendingPrNotifications([mention], asking(), now)).toEqual([]);
    expect(pendingPrNotifications([{ ...mention, mentionRead: read(false) }], asking(), now)).toEqual([]);
    expect(pendingPrNotifications([{ ...mention, mentionRead: read(true) }], asking(), now)).toHaveLength(1);
  });
});
