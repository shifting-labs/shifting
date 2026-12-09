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
import type { AgendaCalendarDto, AgendaDto, AgendaItemDto, CalendarDayDto, CalendarFinishedDto, CalendarMeetingDto, WeeklyReportMarkDto } from '../types';
import { CalendarBody } from './CalendarPage';
import { DayView, PlanPick, type DayViewProps } from './DayView';
import type { CalendarData, Dated } from './model';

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
  for (let date = 16; date <= 22; date += 1) list.push({ day: `2026-11-${date}`, old: false, finished: [], events: [], recap: null, commits: 0, tasksStarted: 0 });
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

const render = (view: 'week' | 'month', cursor: string, from: string, shown: CalendarData | null, reports: WeeklyReportMarkDto[] = []) => renderToStaticMarkup(
  <CalendarBody view={view} cursor={cursor} from={from} data={shown} selected={null} reports={reports} onOpenReport={() => {}}
    onOpenDay={() => {}} onSelect={() => {}} />);

const local = (day: string, time: string) => new Date(`${day}T${time}:00`).toISOString();
const meeting = (id: string, title: string, start: string, end: string, extra: Partial<CalendarMeetingDto> = {}): CalendarMeetingDto => ({
  calendarKey: 'a1|you@example.com', color: 'blue', profile: 'p1', calendarId: 'you@example.com', id, title, start: local(TODAY, start), end: local(TODAY, end), allDay: false,
  declined: false, mine: true, ...extra,
});
const MEETINGS = [meeting('standup', 'Standup', '10:00', '10:30'), meeting('review', 'Design review: query planner', '14:00', '15:00'),
  meeting('pitch', 'Vendor pitch', '16:00', '17:00', { declined: true }),
  { ...meeting('oncall', 'On call: you', '00:00', '00:00'), allDay: true, start: TODAY, end: '2026-11-20', color: 'teal' }];

const day = (date: string, shown: CalendarData, extra: Partial<DayViewProps> = {}) => renderToStaticMarkup(
  <DayView day={date} data={shown} now={new Date(`${TODAY}T13:40:00`)} meetings={MEETINGS} problems={[]} showWork openMeeting={null} onPickMeeting={() => {}}
    onMark={() => {}} onStart={async () => {}} {...extra} />);

const planPick = (item: AgendaItemDto) => renderToStaticMarkup(<PlanPick item={item} viewer="you" onMark={() => {}} onStart={async () => {}} />);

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
    // Connected, but its busy times are turned off for the day's picks.
    expect(render('week', TODAY, '2026-11-16', data({ busy: { [TODAY]: turnedOff } }))).toContain('Your calendar&#x27;s busy times are turned off');
  });

  it('opens a past day with its finished work down the work lane, what others did on it, and its recap', () => {
    const html = day('2026-11-16', data(), { meetings: [] });
    expect(html).toContain('Finished · 5');
    expect(html).toContain('aria-label="Work finished"');
    expect(html.match(/class="cal-mark /g)).toHaveLength(5);
    expect(html).toContain('title="1 pull request merged"');
    expect(html).toContain('title="2 reviews (approved, changes requested or commented)"');
    expect(html).toContain('>On my work<');
    expect(html).toContain('>Recap<');
    expect(html).toContain('Mon Nov 16');
    // The list beside the grid puts the latest first.
    const list = html.slice(html.indexOf('Finished · 5'));
    expect(list.indexOf('Run the manifest migration on a copy of production')).toBeLessThan(list.indexOf(LONG));
    expect(html).not.toContain('cal-now');
  });

  it('says plainly when a day finished nothing, and what an older day still knows', () => {
    expect(day('2026-11-18', data(), { meetings: [] })).toContain('Nothing finished');
    const old: CalendarDayDto = { day: '2026-08-06', old: true, events: [], recap: null, commits: 0, tasksStarted: 0,
      finished: [finished('finished', 'Remove the v1 upload endpoint', { changedLines: 915 }), finished('lesson', 'Ask for the failing log first')] };
    const html = day('2026-08-06', data({ days: new Map([[old.day, old]]) }), { meetings: [] });
    expect(html).toContain('Older than 90 days: only finished work with its size, and lessons, are kept.');
    expect(html).toContain('Remove the v1 upload endpoint');
    expect(html).not.toContain('>Recap<');
  });

  it('puts today’s meetings on the grid and its picks in the free time around the ones the user goes to', () => {
    const today = data({ days: new Map([[TODAY, { ...days()[3], commits: 14, tasksStarted: 2 }]]) });
    const html = day(TODAY, today);
    expect(html).toContain('aria-label="Design review: query planner, 14:00–15:00"');
    expect(html).toContain('aria-label="Vendor pitch, 16:00–17:00, declined"');
    expect(html).toContain('class="cal-ev is-past is-short"');
    expect(html).toContain('>On call: you</button>');
    expect(html).toContain('aria-label="Now, 13:40"');
    // The 45-minute review fits before the standup; the 90-minute start waits until after it. The done pick stays off the grid.
    expect(html.match(/class="cal-pick"/g)).toHaveLength(2);
    expect(html).toContain('title="Review quota headers for storage responses 2215, today’s pick, about 45 min"');
    expect(html).toContain(`top:${9 * 52 + 1}px`);
    expect(html).toContain(`top:${10.5 * 52 + 1}px`);
    expect(html).not.toContain('responses 409');
    // Beside the grid: the next meeting, and the day as counts with the zeros left out.
    expect(html).toContain('Design review: query planner</div><div class="cal-muted cal-small">14:00 · in 20 min');
    expect(html).toContain('title="14 commits on GitHub"');
    expect(html).toContain('title="2 agent tasks started"');
    expect(html).not.toContain('opened');
  });

  it('leaves the user’s own work off the grid when My work is hidden, and names a calendar that could not be read', () => {
    const html = day(TODAY, data(), { showWork: false, problems: [{ email: 'you@example.com', calendar: 'Team on-call', message: 'Access to this calendar was denied.' }] });
    expect(html).not.toContain('cal-pick');
    expect(html).not.toContain('Work finished');
    expect(html).toContain('Team on-call could not be read: Access to this calendar was denied.');
  });

  it('gives each pick its next step, or its Undo once closed here', () => {
    const [review, start] = [pick(2215, 'review', 'L'), pick(2198, 'start', 'L')];
    expect(planPick(review)).toContain('>Review</button>');
    expect(planPick(start)).toContain('>Start</button>');
    expect(planPick(start)).toContain('>Done</button>');
    expect(planPick(start)).toContain('Less like this');
    expect(planPick(pick(409, 'reply', null, 'done'))).toContain('Undo');
    expect(planPick({ ...review, workspaceId: null, target: { ...review.target, workspaceId: null } })).toContain('>Open PR</button>');
  });

  it('shows what comes back on a coming day', () => {
    const html = day('2026-11-20', data(), { meetings: [] });
    expect(html).toContain('Coming back · 1');
    expect(html).toContain('Back: Add quota headers to storage responses');
    expect(html).toContain('Back 9:00');
    expect(html).not.toContain('Finished');
    expect(day('2026-11-21', data(), { meetings: [] })).toContain('Nothing dated');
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
