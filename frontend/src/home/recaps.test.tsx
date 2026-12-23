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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { RECAP_SEED, useRecap } from '../assistant/useRecap';
import { setCached } from '../dataCache';
import type { AgendaItemDto, PlanGroupDto, RecapDayDto, RecapLineDto, RecapWeekDto } from '../types';
import { FinishedDay, gainedToday, likelyTomorrow } from './Recaps';

const pick = (number: number, status: AgendaItemDto['status'], action: AgendaItemDto['action'], reason: AgendaItemDto['reason'] = 'asked'): AgendaItemDto => ({
  ref: `pr:owner/repo#${number}`, reason, action, title: `Change ${number}`, why: '', at: null, workspaceId: null, where: null, area: null, size: null,
  upNextOf: null, explore: null, status, byYou: false, doneText: null, doneAt: null, finish: null,
  target: { kind: 'PULL', workspaceId: null, repo: 'owner/repo', number, id: null, connectionId: null, cloudId: null },
});

const line = (kind: RecapLineDto['kind'], subject: string, effort: number, facts: RecapLineDto['facts'] = null): RecapLineDto => ({
  kind, title: `Title of ${subject}`, subject, effort, facts,
});

const day: RecapDayDto = {
  day: '2026-11-13', worth: true, lesson: null,
  finished: [
    line('shipped', 'owner/repo#12', 9, { changedLines: 640, daysOpen: 11, rounds: 2, repairs: 1 }), line('unblocked', 'owner/repo#34', 4), line('learned', 'memory:1', 1),
    line('closed', 'work:w1', 1), line('closed', 'work:w2', 1), line('closed', 'work:w3', 1),
  ],
  grew: [{ area: 'owner/repo:plugin/storage', before: 39, after: 48, level: 'regular', levelChanged: true }],
};

describe('the finished day', () => {
  const part = (name: string, level: number, fresh = false) => ({ name, level, done: null, merged: 0, reviews: 0, today: false, fresh });
  const group = (over: Partial<PlanGroupDto>): PlanGroupDto => ({ key: 'aim:owner/repo:planner', title: 'Know the planner', aim: true, parts: [], last: null, picks: [], next: null, ...over });

  it('names each thing the day gave under the work it belongs to', () => {
    const groups = [group({ parts: [part('Join order', 2), part('Sort order', 1, true)] }), group({ key: 'epic:e1', title: 'Compaction', aim: false, parts: [part('one', 3), part('two', 3, true), part('three', 0)] })];
    const reviewed = { ...pick(12, 'done', 'review'), author: 'leo', doneText: 'Review submitted' };
    // One marked done by hand, or merged before the user looked, got no review.
    const others = [{ ...reviewed, ref: 'b', author: 'sam', byYou: true }, { ...reviewed, ref: 'c', author: 'kim', doneText: 'Merged' }];
    expect(gainedToday(groups, [reviewed, ...others], day).map(({ text, under }) => `${text} (${under})`)).toEqual([
      'Sort order is now a part you know (Know the planner)', '2 of 3 pieces done (Compaction)', 'leo has your review (Change 12)', 'You reached Regular (plugin/storage)']);
    expect(gainedToday(groups.slice(0, 1).map(each => ({ ...each, parts: each.parts.slice(0, 1) })), [], null)).toEqual([]);
  });

  it('expects what was set aside first, then what comes next, two at most', () => {
    const groups = [group({ next: 'Limits' }), group({ key: 'epic:e1', title: 'Compaction', aim: false, picks: ['pr:owner/repo#41'], next: 'Allow writes' })];
    expect(likelyTomorrow(groups, [pick(57, 'done', 'review'), pick(41, 'tomorrow', 'review')])).toEqual([{ title: 'Change 41', under: 'Compaction' }, { title: 'Limits', under: 'Know the planner' }]);
  });

  it('ends with the stand-up notes and Worth it only once something finished', () => {
    const render = (recap: RecapDayDto | null) => renderToStaticMarkup(<FinishedDay groups={[]} picks={[pick(57, 'tomorrow', 'review')]} day={recap} work={[]} onRate={() => {}} onLesson={() => {}} />);
    expect(render(day)).toContain('aria-label="Worth it" aria-pressed="true"');
    expect(render(day)).toContain('Copy stand-up');
    expect(render(null)).toContain('Nothing left for today');
    expect(render(null)).not.toContain('Worth it');
  });
});

describe('the recap seed', () => {
  const week: RecapWeekDto = {
    from: '2026-11-09', to: '2026-11-13', shipped: 2, unblocked: 1, closed: 0,
    areas: [
      { area: 'owner/repo:plugin/storage', level: 'regular', finished: [line('shipped', 'owner/repo#12', 9), line('shipped', 'owner/repo#29', 4), line('unblocked', 'owner/repo#31', 3)] },
      { area: 'owner/repo:plugin/catalog', level: 'contributor', finished: [line('shipped', 'owner/repo#22', 3)] },
    ],
    milestones: [
      { kind: 'regular', area: 'owner/repo:plugin/storage', at: '2026-11-13T10:00:00Z', subject: 'owner/repo#12' },
      { kind: 'first-gain', area: 'owner/repo:plugin/catalog', at: '2026-11-11T10:00:00Z', subject: 'owner/repo#22' },
    ],
    lesson: { text: 'Read snapshot ids from committed metadata, not the staged copy', at: '2026-11-13T10:00:00Z', ref: 'pr:owner/repo#41' },
  };

  it('draws at once from the last recap read when Home is drawn again, before today\'s picks are read', () => {
    const Home = () => <>{useRecap(null).recap?.thisWeek?.from ?? 'nothing yet'}</>;
    setCached(RECAP_SEED, null);
    expect(renderToStaticMarkup(<Home />)).toBe('nothing yet');
    setCached(RECAP_SEED, { day: null, week: null, thisWeek: week, stories: {} });
    expect(renderToStaticMarkup(<Home />)).toBe(week.from);
  });
});
