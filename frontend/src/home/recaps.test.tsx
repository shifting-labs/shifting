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
import type { AgendaItemDto, RecapDayDto, RecapLineDto, RecapWeekDto } from '../types';
import { DayRecap, WeekRecap } from './Recaps';
import type { TodayAgenda } from './useTodayAgenda';

const pick = (number: number, status: AgendaItemDto['status'], action: AgendaItemDto['action'], reason: AgendaItemDto['reason'] = 'asked'): AgendaItemDto => ({
  ref: `pr:owner/repo#${number}`, reason, action, title: `Change ${number}`, why: '', at: null, workspaceId: null, where: null, area: null, size: null,
  upNextOf: null, explore: null, status, byYou: false, doneText: null, doneAt: null, finish: null,
  target: { kind: 'PULL', workspaceId: null, repo: 'owner/repo', number, id: null, connectionId: null, cloudId: null },
});

const today = (items: AgendaItemDto[]): TodayAgenda => ({
  agenda: { day: '2026-11-13', generatedAt: '2026-11-13T09:00:00Z', items, calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {} }, error: null, mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {},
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

describe('the day recap', () => {
  it('leads with the hardest of at most five items, a tick per unit of effort, and tallies all of them', () => {
    const html = renderToStaticMarkup(<DayRecap day={day} today={today([])} work={[]} onRate={() => {}} onOpen={() => {}} />);
    expect(html).toContain('<span class="your-day__pill">Your day</span><span class="your-day__date">Fri 13 Nov</span>');
    expect(html).toContain('6 finished, hardest first. 1 lesson kept.');
    expect(html.match(/class="your-day__row"/g)).toHaveLength(5);
    expect(html.indexOf('Title of owner/repo#12')).toBeLessThan(html.indexOf('Title of owner/repo#34'));
    expect(html).toContain('title="Shipped: Title of owner/repo#12 (#12) · Effort 9 of 14 · size L, 640 lines · 2 review rounds after the first · 11 days open · 1 failed check fixed"');
    expect(html).toContain('<span class="your-day__lead">Merged</span> Title of owner/repo#12</span><span class="your-day__key">repo#12</span>');
    expect(html).toContain('<span class="your-day__lead">Review merged</span>');
    expect(html.match(/title="Effort 9 of 14">((<span><\/span>)+)/)?.[1].match(/<span>/g)).toHaveLength(9);
    expect(html).toContain('3 closed</span>');
    expect(html).toContain('1 lesson kept</span>');
    expect(html).toContain('title="plugin/storage reached Regular"');
    expect(html).toContain('plugin/storage · Regular</span>');
    expect(html).toContain('aria-label="Worth it" aria-pressed="true"');
    expect(html).not.toContain('Still open');
    expect(html).not.toContain('Keep for tomorrow');
    expect(html).toContain('Copy stand-up');
    expect(html).not.toContain('<b>');
  });

  it('lists what is still open, with one click to carry it to tomorrow', () => {
    const html = renderToStaticMarkup(<DayRecap day={day} today={today([pick(57, 'open', 'reply'), pick(41, 'tomorrow', 'rerun', 'unfinished'), pick(8, 'less', 'review')])}
      work={[]} onRate={() => {}} onOpen={() => {}} />);
    expect(html.match(/class="your-day__still"/g)).toHaveLength(2);
    expect(html).toContain('title="Reply: Change 57"');
    expect(html).toContain('class="your-day__still-kept"');
    expect(html).toContain('Keep for tomorrow');
  });
});

describe('the day\'s drafted lesson in the recap', () => {
  const lesson = { subject: 'owner/repo#12', text: 'Read snapshot ids from committed metadata, not the staged copy.', state: 'drafted' as const };
  const recap = (items: AgendaItemDto[]) =>
    renderToStaticMarkup(<DayRecap day={{ ...day, lesson }} today={today(items)} work={[]} onRate={() => {}} onOpen={() => {}} />);

  it('sits under what finished once its change\'s done card has gone', () => {
    const html = recap([]);
    expect(html).toContain('<div class="recap-draft"><span class="recap-label">Lesson</span>');
    expect(html).toContain('Read snapshot ids from committed metadata, not the staged copy.');
    expect(html.indexOf('your-day__list')).toBeLessThan(html.indexOf('recap-draft'));
  });

  it('stays on the done card while that card is fresh', () => {
    const done: AgendaItemDto = { ...pick(12, 'done', 'review'), doneAt: new Date(Date.now() - 5 * 60_000).toISOString(),
      finish: { kind: 'shipped', effort: 9, lines: 640, rounds: 2, repairs: 1, daysOpen: 11, unblocked: null, area: null, story: [] } };
    expect(recap([done])).not.toContain('recap-draft');
    expect(recap([{ ...done, doneAt: new Date(Date.now() - 90 * 60_000).toISOString() }])).toContain('recap-draft');
  });
});

describe('the week look-back', () => {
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

  it('draws each area as blocks as wide as their effort, the most worked area the longest', () => {
    const html = renderToStaticMarkup(<WeekRecap week={week} items={[pick(41, 'open', 'rerun', 'unfinished')]} onOpen={() => {}} />);
    expect(html).toContain('Last week · 9–13 Nov');
    expect(html).toContain('style="width:100%"');
    expect(html).toContain('style="width:18.75%"');
    expect(html).toContain('class="recap-block is-unblocked" style="flex-grow:3"');
    // A count of zero is left out.
    expect(html).not.toContain('closed"');
    expect(html).toContain('Regular</span>');
    expect(html).toContain('First step</span>');
    expect(html.match(/class="recap-diamond"/g)).toHaveLength(1);
    expect(html).toContain('Read snapshot ids from committed metadata');
    expect(html).toContain('title="Touches open work: #41 Change 41"');
    // Its report is written from the card, or opened beside the week once it has one.
    expect(html).toContain('title="The Assistant drafts a status update for your team from this week">');
    expect(html).toContain('Write report</button>');
  });

  it('leaves the lesson out when the work it touches is no longer open', () => {
    const html = renderToStaticMarkup(<WeekRecap week={week} items={[]} onOpen={() => {}} />);
    expect(html).not.toContain('Lesson for open work');
  });

  it('draws at once from the last recap read when Home is drawn again, before today\'s picks are read', () => {
    const Home = () => <>{useRecap(null).recap?.thisWeek?.from ?? 'nothing yet'}</>;
    setCached(RECAP_SEED, null);
    expect(renderToStaticMarkup(<Home />)).toBe('nothing yet');
    setCached(RECAP_SEED, { day: null, week: null, thisWeek: week, stories: {} });
    expect(renderToStaticMarkup(<Home />)).toBe(week.from);
  });
});
