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
import type { AgendaCalendarDto, AgendaDto, AgendaItemDto, CalendarDayDto, CalendarFinishedDto, WeeklyReportMarkDto } from '../types';
import { CalendarBody, type CalendarData } from './CalendarPage';
import type { CalendarView, Dated } from './model';

const TODAY = '2026-11-19';

const finished = (kind: CalendarFinishedDto['kind'], title: string, extra: Partial<CalendarFinishedDto> = {}): CalendarFinishedDto => ({
  kind, title, subject: null, repository: null, workspaceId: null, author: null, additions: null, deletions: null, changedLines: null, agent: null, minutes: null,
  at: null, ...extra,
});

const pick = (number: number, action: AgendaItemDto['action'], size: AgendaItemDto['size'], status: AgendaItemDto['status'] = 'open'): AgendaItemDto => ({
  ref: `owner/repo#${number}`, reason: 'asked', action, title: `Review quota headers for storage responses ${number}`, why: '', at: null, workspaceId: 'ws1',
  target: { kind: action === 'start' ? 'ISSUE' : 'PULL', workspaceId: 'ws1', repo: 'owner/repo', number, id: null, connectionId: null, cloudId: null },
  where: null, area: null, size, upNextOf: null, explore: null, status, byYou: status !== 'open', doneText: null, doneAt: null, finish: null,
});

const used = (busy: [string, string][]): AgendaCalendarDto => ({ state: 'used', busyHours: 2, allDay: false, busy: busy.map(([from, to]) => ({ from, to })), free: [] });
const off: AgendaCalendarDto = { state: 'not_connected', busyHours: 0, allDay: false, busy: [], free: [] };
const turnedOff: AgendaCalendarDto = { ...off, state: 'off' };

const LONG = 'Handle 429 responses from the registry with exponential backoff and jitter, and surface the retry count in logs';

function days(): CalendarDayDto[] {
  const list: CalendarDayDto[] = [];
  for (let date = 16; date <= 22; date += 1) list.push({ day: `2026-11-${date}`, old: false, finished: [], events: [], recap: null });
  list[0].finished = [
    finished('merged', LONG, { subject: 'owner/repo#2184', repository: 'owner/repo', author: 'you', additions: 1204, deletions: 388, at: '2026-11-16T11:02:00' }),
    finished('approved', 'Rename StorageBackend.put to write', { subject: 'owner/repo#2190', repository: 'owner/repo', author: 'sam', additions: 96, deletions: 96,
      at: '2026-11-16T13:40:00' }),
    finished('task', 'Upgrade test fixtures to the new schema version', { subject: 'task:7f3c', repository: 'owner/repo', workspaceId: 'ws1', agent: 'Codex', minutes: 22,
      at: '2026-11-16T15:15:00' }),
    finished('reviewed', 'docs: explain how plugin hooks are ordered', { subject: 'owner/storage-plugins#409', repository: 'owner/storage-plugins', author: 'riley',
      at: '2026-11-16T16:20:00' }),
    finished('lesson', 'Run the manifest migration on a copy of production data first', { subject: 'memory:3', at: '2026-11-16T17:45:00' }),
  ];
  list[0].events = [{ kind: 'reviewed', actor: 'sam', title: LONG, subject: 'owner/repo#2184', repository: 'owner/repo', issue: false, at: '2026-11-16T10:31:00' }];
  list[0].recap = { grew: [{ area: 'owner/repo:plugin/storage', added: 14 }], lesson: 'Run the manifest migration on a copy first', worth: true };
  list[3].finished = [finished('merged', 'Lower default garbage-collection concurrency', { subject: 'owner/repo#2198', repository: 'owner/repo', author: 'you',
    at: '2026-11-19T09:12:00' })];
  return list;
}

function data(extra: Partial<CalendarData> = {}): CalendarData {
  const dated: Dated[] = [{ kind: 'snooze', title: 'Add quota headers to storage responses', subject: 'owner/repo#2215', repository: 'owner/repo', author: 'riley',
    at: new Date(2026, 10, 20, 9, 0).getTime(), target: null }];
  return {
    today: TODAY,
    days: new Map(days().map(day => [day.day, day])),
    busy: { [TODAY]: used([['09:30', '10:00'], ['11:30', '12:00'], ['14:00', '15:00']]), '2026-11-20': used([['10:00', '11:00']]), '2026-11-21': used([]), '2026-11-22': used([]) },
    dated: new Map([['2026-11-20', dated]]),
    agenda: { day: TODAY, items: [pick(2215, 'review', 'L'), pick(2198, 'start', 'L'), pick(409, 'reply', null, 'done')] } as AgendaDto,
    viewer: 'you',
    closedHere: new Set(),
    ...extra,
  };
}

const render = (view: CalendarView, cursor: string, from: string, shown: CalendarData | null, reports: WeeklyReportMarkDto[] = []) => renderToStaticMarkup(
  <CalendarBody view={view} cursor={cursor} from={from} data={shown} selected={null} reports={reports} onOpenReport={() => {}}
    onOpenDay={() => {}} onSelect={() => {}} onMark={() => {}} onStart={async () => {}} />);

describe('the Calendar page', () => {
  it('shows a week of finished days, today with its picks, and what comes back on coming days', () => {
    const html = render('week', TODAY, '2026-11-16', data());
    expect(html).toContain('2</span><span class="cal-chip__word">merged');
    expect(html).toContain('>TODAY<');
    expect(html).toContain('+1 more');
    expect(html).toContain('Back 9:00');
    expect(html).toContain('Nothing finished');
    expect(html).toContain('Nothing dated');
    // Today's open picks get their place in the free time; the done one leaves the list.
    expect(html).toContain('cal-pickrow__lead">10:00<');
    expect(html).not.toContain('cal-pickrow__title">Review quota headers for storage responses 409');
    expect(html).not.toContain('isn&#x27;t connected');
  });

  it('draws the first open and a missing calendar', () => {
    expect(render('week', TODAY, '2026-11-16', null)).toContain('cal-skel-card');
    const missing = data({ busy: { [TODAY]: off, '2026-11-20': off, '2026-11-21': off, '2026-11-22': off } });
    const week = render('week', TODAY, '2026-11-16', missing);
    expect(week).toContain('Google Calendar isn&#x27;t connected, so busy time isn&#x27;t shown.');
    expect(week).toContain('cal-pickrow__lead">Pick<');
    const today = render('day', TODAY, TODAY, missing);
    expect(today).toContain('isn&#x27;t connected');
    expect(today).not.toContain('cal-plan__time');
    // Connected, but its busy times are turned off for the day's picks.
    expect(render('week', TODAY, '2026-11-16', data({ busy: { [TODAY]: turnedOff } }))).toContain('Your calendar&#x27;s busy times are turned off');
  });

  it('opens a past day with its finished work, what happened on it, and its recap', () => {
    const html = render('day', '2026-11-16', '2026-11-16', data());
    expect(html).toContain('>FINISHED<');
    expect(html).toContain('>ON MY WORK<');
    expect(html).toContain('>RECAP<');
    expect(html).toContain('>you<');
    expect(html).toContain('+1,204');
    expect(html).toContain('−388');
    expect(html).toContain('Codex · 22 min');
    expect(html).toContain('plugin/storage');
    expect(html).toContain('Worth it?');
    // The biggest change first, the lesson last.
    expect(html.indexOf(LONG)).toBeLessThan(html.indexOf('Rename StorageBackend'));
    expect(html.indexOf('Rename StorageBackend')).toBeLessThan(html.indexOf('Run the manifest migration on a copy of production'));
  });

  it('says plainly when a day finished nothing, and what an older day still knows', () => {
    expect(render('day', '2026-11-18', '2026-11-18', data())).toContain('Nothing finished');
    const old: CalendarDayDto = { day: '2026-08-06', old: true, events: [], recap: null,
      finished: [finished('finished', 'Remove the v1 upload endpoint', { changedLines: 915 }), finished('lesson', 'Ask for the failing log first')] };
    const html = render('day', '2026-08-06', '2026-08-06', data({ days: new Map([[old.day, old]]) }));
    expect(html).toContain('Older than 90 days: only finished work with its size, and lessons, are kept.');
    expect(html).toContain('915 lines');
    expect(html).not.toContain('>RECAP<');
  });

  it('plans today around the busy time, with each pick’s actions or its Undo', () => {
    // A pick closed before the page opened shows where it belongs, not in the plan.
    const fresh = render('day', TODAY, TODAY, data());
    expect(fresh).toContain('cal-section__count">2<');
    expect(fresh).not.toContain('Undo');
    const html = render('day', TODAY, TODAY, data({ closedHere: new Set(['owner/repo#409']) }));
    expect(html).toContain('>PICKS<');
    expect(html).toContain('cal-section__count">3<');
    expect(html).toContain('10:00–10:45');
    expect(html).toContain('12:00–13:30');
    expect(html).toContain('Free · ');
    expect(html).toContain('>Busy<');
    expect(html).toContain('>Review</button>');
    expect(html).toContain('>Start</button>');
    expect(html).toContain('>Done</button>');
    expect(html).not.toContain('>Reply</button>');
    expect(html).toContain('Less like this');
    expect(html).toContain('Undo');
    expect(html).toContain('>FINISHED SO FAR<');
  });

  it('offers Open PR for a review pick outside a workspace', () => {
    const review = pick(2215, 'review', 'L');
    const html = render('day', TODAY, TODAY, data({ agenda: { day: TODAY, items: [{
      ...review, workspaceId: null, target: { ...review.target, workspaceId: null },
    }] } as AgendaDto }));
    expect(html).toContain('>Open PR</button>');
    expect(html).not.toContain('>Review</button>');
  });

  it('shows what is dated on a coming day', () => {
    const html = render('day', '2026-11-20', '2026-11-20', data());
    expect(html).toContain('>DATED<');
    expect(html).toContain('Back 9:00');
    expect(html).toContain('>BUSY<');
    expect(html).not.toContain('>FINISHED<');
    expect(render('day', '2026-11-21', '2026-11-21', data())).toContain('Nothing dated');
  });

  it('shades the month and keeps the picked day in a panel that opens it', () => {
    const html = render('month', TODAY, '2026-10-26', data());
    expect(html.match(/class="cal-cell /g)).toHaveLength(42);
    expect(html).toContain('cal-cell is-h1 is-selected');
    expect(html).toContain('cal-cell is-h3 ');
    expect(html).toContain('cal-cell__dot');
    expect(html).toContain('More finished');
    expect(html).toContain('Open day');
    expect(html).toContain('>TODAY<');
  });

  it('ends each week of the month with its saved report, and none for one still being written', () => {
    const html = render('month', TODAY, '2026-10-26', data(), [{ week: '2026-11-02', drafting: false }, { week: '2026-11-16', drafting: true }]);
    expect(html.match(/class="cal-month__report"/g)).toHaveLength(1);
    expect(html).toContain('title="Report saved · Week of Nov 2 – 8, 2026"');
    expect(html).toContain('Report saved</span>');
  });
});
