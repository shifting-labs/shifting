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
import type { AttentionItem, Handled } from '../home/attention';
import type { AgendaDto, AgendaItemDto, CalendarDayDto, CalendarFinishedDto } from '../types';
import {
  chips, datedDays, datedVerb, duration, placePicks, planSegments, shade, showsToday, stepCursor, storySubjects, viewSpan, viewTitle, weekAreas,
} from './model';

const finished = (kind: CalendarFinishedDto['kind'], title: string, extra: Partial<CalendarFinishedDto> = {}): CalendarFinishedDto => ({
  kind, title, subject: null, repository: null, workspaceId: null, author: null, additions: null, deletions: null, changedLines: null, agent: null, minutes: null,
  at: null, ...extra,
});

const pick = (ref: string, action: AgendaItemDto['action'], size: AgendaItemDto['size'], status: AgendaItemDto['status'] = 'open'): AgendaItemDto => ({
  ref, reason: 'asked', action, title: `Pick ${ref}`, why: '', at: null, workspaceId: null,
  target: { kind: 'PULL', workspaceId: null, repo: 'owner/repo', number: Number(ref.slice(ref.indexOf('#') + 1)), id: null, connectionId: null, cloudId: null },
  where: null, area: null, size, upNextOf: null, explore: null, status, byYou: status !== 'open', doneText: null, doneAt: null, finish: null,
});

describe('calendar spans and titles', () => {
  it('reads a day, Monday to Sunday, or every week a month touches', () => {
    expect(viewSpan('day', '2026-11-19')).toEqual({ from: '2026-11-19', to: '2026-11-19' });
    expect(viewSpan('week', '2026-11-19')).toEqual({ from: '2026-11-16', to: '2026-11-22' });
    // November 2026 starts on a Sunday and ends on a Monday: six weeks, the most a span may hold.
    expect(viewSpan('month', '2026-11-19')).toEqual({ from: '2026-10-26', to: '2026-12-06' });
  });

  it('steps by the view and names it', () => {
    expect(stepCursor('day', '2026-11-19', 1)).toBe('2026-11-20');
    expect(stepCursor('week', '2026-11-19', -1)).toBe('2026-11-12');
    expect(stepCursor('month', '2026-11-19', 1)).toBe('2026-12-01');
    expect(viewTitle('week', '2026-11-19')).toBe('Nov 16 – 22, 2026');
    expect(viewTitle('week', '2026-12-02')).toBe('Nov 30 – Dec 6, 2026');
    expect(viewTitle('day', '2026-11-19')).toBe('Thursday, Nov 19, 2026');
    expect(viewTitle('month', '2026-11-19')).toBe('November 2026');
    expect(showsToday('week', '2026-11-16', '2026-11-19')).toBe(true);
    expect(showsToday('week', '2026-11-09', '2026-11-19')).toBe(false);
    expect(showsToday('month', '2026-11-02', '2026-11-19')).toBe(true);
  });
});

describe('calendar counts and the week report', () => {
  const days: CalendarDayDto[] = [
    { day: '2026-11-16', old: false, commits: 0, tasksStarted: 0, events: [], recap: { grew: [{ area: 'owner/repo:plugin/storage', added: 12 }, { area: 'owner/repo:ci', added: 3 }], lesson: null, worth: true },
      finished: [
        finished('merged', 'Stream large uploads', { subject: 'owner/repo#12' }),
        finished('approved', 'Add per-bucket quotas', { subject: 'owner/repo#40', author: 'sam' }),
        finished('task', 'Write a regression test', { subject: 'task:7f3c', agent: 'Claude', minutes: 38 }),
        finished('lesson', 'Size limits come before the first byte'),
      ] },
    { day: '2026-11-17', old: false, commits: 0, tasksStarted: 0, events: [], recap: { grew: [{ area: 'owner/repo:ci', added: 20 }], lesson: null, worth: null },
      finished: [finished('reviewed', 'Cache the dependency graph', { subject: 'owner/ci-workflows#77', author: 'riley' })] },
    // A coming day's rows never count.
    { day: '2026-11-20', old: false, commits: 0, tasksStarted: 0, events: [], recap: null, finished: [finished('merged', 'Not yet')] },
  ];

  it('counts each kind once, leaving out zeros', () => {
    expect(chips(days[0].finished).map(chip => `${chip.n} ${chip.word}`)).toEqual(['1 merged', '1 reviewed', '1 tasks done', '1 lessons']);
    expect(chips(days[1].finished).map(chip => chip.tip)).toEqual(['1 review (approved, changes requested or commented)']);
    expect(chips([])).toEqual([]);
  });

  it('tells the week as a story from its biggest finished items, as many as a story takes', () => {
    const change = (kind: CalendarFinishedDto['kind'], number: number) => finished(kind, `Change ${number}`, { subject: `owner/repo#${number}`, additions: number, deletions: 0 });
    const busy: CalendarDayDto[] = [
      { day: '2026-11-16', old: false, commits: 0, tasksStarted: 0, events: [], recap: null, finished: Array.from({ length: 20 }, (_, index) => change('merged', index)) },
      { day: '2026-11-17', old: false, commits: 0, tasksStarted: 0, events: [], recap: null, finished: [...Array.from({ length: 20 }, (_, index) => change('approved', 100 + index)),
        finished('lesson', 'Keep the migration small', { subject: 'memory:1' }), change('merged', 3)] },
      { day: '2026-11-20', old: false, commits: 0, tasksStarted: 0, events: [], recap: null, finished: [change('merged', 999)] },
    ];
    const subjects = storySubjects(busy, '2026-11-19');
    expect(subjects).toHaveLength(30);
    expect(subjects[0]).toBe('owner/repo#119');
    expect(new Set(subjects).size).toBe(30);
    // A coming day's and a lesson's rows are no story's items.
    expect(subjects).not.toContain('owner/repo#999');
    expect(subjects).not.toContain('memory:1');
    expect(storySubjects([], '2026-11-19')).toEqual([]);
  });

  it('names the top areas of the week by folder', () => {
    expect(weekAreas(days, '2026-11-19').map(area => area.name)).toEqual(['ci', 'plugin/storage']);
  });
});

describe('the day plan', () => {
  const busy = [{ s: 9.5, e: 10 }, { s: 11.5, e: 12 }, { s: 14, e: 15 }, { s: 16.5, e: 17 }];

  it('puts each pick into the first free time it fits, in the list order', () => {
    const placed = placePicks([pick('owner/repo#1', 'review', 'L'), pick('owner/repo#2', 'start', 'L'), pick('owner/repo#3', 'reply', null)], busy);
    expect(placed.map(each => [each.s, each.e])).toEqual([[10, 10.75], [12, 13.5], [9, 9.25]]);
    expect(duration(0.75)).toBe('45 min');
    expect(duration(1.5)).toBe('1 h 30 min');
    expect(duration(1)).toBe('1 h');
  });

  it('keeps a pick that fits nowhere without a time, after the day', () => {
    const full = [{ s: 9, e: 18 }];
    const placed = placePicks([pick('owner/repo#1', 'review', 'M')], full);
    expect(placed[0].s).toBeNull();
    const segments = planSegments(placed, full);
    expect(segments.map(segment => segment.type)).toEqual(['busy', 'pick']);
  });

  it('lists the day in time order with the free time between', () => {
    const placed = placePicks([pick('owner/repo#1', 'review', 'L')], [{ s: 9.5, e: 10 }]);
    expect(planSegments(placed, [{ s: 9.5, e: 10 }]).map(segment => `${segment.type} ${segment.s}-${segment.e}`))
      .toEqual(['free 9-9.5', 'busy 9.5-10', 'pick 10-10.75', 'free 10.75-18']);
  });
});

describe('month shades and dated things', () => {
  it('shades a day by how much it finished', () => {
    expect([0, 1, 2, 3, 4, 5, 7, 8].map(shade)).toEqual([0, 1, 1, 2, 2, 3, 3, 4]);
  });

  it('dates snoozes on the day they end, today included, and picks kept for tomorrow', () => {
    const item = { key: 'owner/repo#2215', type: 'pr', title: 'Add quota headers to storage responses', repo: 'owner/repo', number: 2215, author: 'riley' } as AttentionItem;
    const back = new Date(2026, 10, 20, 9, 0).getTime();
    const handled: Handled = {
      'owner/repo#2215': { kind: 'snooze', until: back, seenUpdatedAt: '', label: 'tomorrow', snoozedItem: item },
      'owner/repo#1': { kind: 'snooze', until: new Date(2026, 10, 19, 15, 0).getTime(), seenUpdatedAt: '', label: 'in an hour', snoozedItem: { ...item, key: 'owner/repo#1' } },
      'owner/repo#2': { kind: 'ack', until: null, seenUpdatedAt: '', label: 'acknowledged' },
    };
    const agenda = { day: '2026-11-19', items: [pick('owner/repo#9', 'start', 'M', 'tomorrow'), pick('owner/repo#8', 'review', 'S')] } as AgendaDto;
    const dated = datedDays(handled, agenda, '2026-11-19');
    expect([...dated.keys()]).toEqual(['2026-11-20', '2026-11-19']);
    expect(dated.get('2026-11-19')?.map(each => datedVerb(each))).toEqual(['Back 15:00']);
    expect(dated.get('2026-11-20')?.map(each => `${datedVerb(each)}: ${each.title}`)).toEqual([
      'Back 9:00: Add quota headers to storage responses',
      'Kept for today: Pick owner/repo#9',
    ]);
  });
});
