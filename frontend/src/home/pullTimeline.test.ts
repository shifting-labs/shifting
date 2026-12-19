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
import { afterEach, describe, expect, it, vi } from 'vitest';
import { pr, timelineActivity, timelineComment } from '../pulls/fixtures/pullRequest';
import type { AgendaTargetDto, PullTimelineCommentDto } from '../types';
import { pullEvents, readStoredPull, type PullEvent } from './pullTimeline';

const target: AgendaTargetDto = { kind: 'PULL', repo: 'owner/repo', number: 12, workspaceId: 'ws', id: null, connectionId: null, cloudId: null };
const at = (minute: number) => new Date(Date.UTC(2026, 1, 2, 9, minute)).toISOString();
const said = (remoteId: number, minute: number, actor: string): PullTimelineCommentDto => timelineComment({ remoteId, actor, timestamp: at(minute), reviewId: 5 });
const thread = (remoteId: number, comments: PullTimelineCommentDto[], resolved = false) =>
  timelineActivity({ actor: comments[0].actor ?? 'sam', timestamp: comments[0].timestamp, remoteId }, { path: 'file.ts', line: 7, resolved, comments });
const review = timelineActivity({ actor: 'sam', eventType: 'reviewed', timestamp: at(2), remoteId: 5 }, { state: 'CHANGES_REQUESTED' });
const push = timelineActivity({ actor: 'dev', eventType: 'head_ref_force_pushed', timestamp: at(30), remoteId: 70 });
const pull = pr({ author: 'dev', createdAt: at(0) });

/** Each event as its kind, who did it and what it shows: a thread's id, with ↓ where only a line leads to it. */
const outline = (events: PullEvent[]) => events.map(event => {
  const threads = event.kind === 'replies' ? event.threads.map(each => `${each.remoteId}`)
    : event.kind === 'opened' ? [] : event.activities.filter(each => each.eventType === 'review_thread')
      .map(each => `${each.remoteId}${event.moved.some(moved => moved.thread === each) ? '↓' : ''}`);
  return [event.kind === 'group' ? event.activities[0].eventType : event.kind, event.actor, ...threads].join(' ');
});

afterEach(() => { vi.unstubAllGlobals(); });

describe('Pull request activity on a card', () => {
  it('reads only what is stored, with the account’s route, and shows what it finds when a read fails', async () => {
    const bridge = { findStoredPullRequest: vi.fn().mockRejectedValue(new Error('Not stored')), findStoredActivity: vi.fn().mockResolvedValue([push]) };
    vi.stubGlobal('window', { bridge });
    expect(await readStoredPull({ ...target, workspaceId: null, accountId: 9 })).toEqual({ pull: null, activity: [push] });
    for (const read of Object.values(bridge)) expect(read).toHaveBeenCalledWith('owner/repo', 12, { accountId: 9 });
    expect(await readStoredPull({ ...target, kind: 'ISSUE' })).toEqual({ pull: null, activity: [] });
    expect(bridge.findStoredActivity).toHaveBeenCalledTimes(1);
  });

  it('groups the events as the page does, after the pull request opened, and leaves undated ones out', () => {
    const undated = timelineActivity({ eventType: 'commented', timestamp: null, body: 'No date' });
    expect(outline(pullEvents({ pull, activity: [review, thread(60, [said(60, 2, 'sam')]), push, { ...push, remoteId: 71, timestamp: at(31) }, undated] })))
      .toEqual(['opened dev', 'reviewed sam 60', 'head_ref_force_pushed dev']);
  });

  it('starts with the pull request opened, before the commits it was opened with', () => {
    const first = timelineActivity({ actor: 'dev', eventType: 'committed', timestamp: at(-30), remoteId: null }, { commitSha: 'a1', commitMessage: 'Start' });
    const events = pullEvents({ pull, activity: [first, review] });
    expect(outline(events)).toEqual(['opened dev', 'committed dev', 'reviewed sam']);
    expect(events[1].at).toBe(at(-30));
  });

  it('moves an open thread to a reply that came after something else, and leaves a line behind', () => {
    const events = pullEvents({ pull, activity: [review, thread(60, [said(60, 2, 'sam'), said(61, 40, 'dev')]), push] });
    expect(outline(events)).toEqual(['opened dev', 'reviewed sam 60↓', 'head_ref_force_pushed dev', 'replies dev 60']);
    expect(events.at(-1)).toMatchObject({ at: at(40), to: 'sam' });
    expect(events[1]).toMatchObject({ moved: [{ reply: { actor: 'dev', at: at(40) } }] });
  });

  it('keeps a thread under its review when the reply came right after, or it is resolved', () => {
    const soon = thread(60, [said(60, 2, 'sam'), said(61, 20, 'dev')]);
    const done = thread(62, [said(62, 2, 'sam'), said(63, 40, 'dev')], true);
    expect(outline(pullEvents({ pull, activity: [review, soon, done, push] }))).toEqual(['opened dev', 'reviewed sam 60 62', 'head_ref_force_pushed dev']);
    // One of the card's own events in between counts as much as GitHub's.
    expect(outline(pullEvents({ pull: null, activity: [review, soon] }, [Date.parse(at(10))]))).toEqual(['reviewed sam 60↓', 'replies dev 60']);
  });

  it('joins replies sent together, and keeps apart those that were not', () => {
    const threads = [thread(60, [said(60, 2, 'sam'), said(61, 40, 'dev')]), thread(62, [said(62, 2, 'sam'), said(63, 43, 'dev')]),
      thread(64, [said(64, 2, 'sam'), said(65, 44, 'riley')]), thread(66, [said(66, 2, 'sam'), said(67, 59, 'sam')])];
    const events = pullEvents({ pull: null, activity: [review, ...threads, push] });
    expect(outline(events)).toEqual(['reviewed sam 60↓ 62↓ 64↓ 66↓', 'head_ref_force_pushed dev', 'replies dev 60 62', 'replies riley 64', 'replies sam 66']);
    // Adding to one's own comment answers no one.
    expect(events.at(-1)).toMatchObject({ to: null });
  });

  it('leaves only a line for a thread the request shows', () => {
    const asked = thread(60, [said(60, 2, 'sam')]);
    const answered = thread(62, [said(62, 2, 'sam'), said(63, 40, 'dev')]);
    const events = pullEvents({ pull: null, activity: [review, asked, answered, push] }, [], new Set([60, 62]));
    expect(outline(events)).toEqual(['reviewed sam 60↓ 62↓', 'head_ref_force_pushed dev']);
    expect(events[0]).toMatchObject({ moved: [{ reply: null }, { reply: { actor: 'dev' } }] });
    // One that no review heads is the request itself.
    expect(outline(pullEvents({ pull: null, activity: [asked, push] }, [], new Set([60])))).toEqual(['head_ref_force_pushed dev']);
  });
});
