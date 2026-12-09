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
import type { AgendaDto, AgendaItemDto, CalendarDayDto, CalendarFinishedDto, CalendarMeetingDto, ReminderDto } from '../types';
import { DayView, PlanPick, type DayViewProps } from './DayView';
import { MonthView } from './MonthView';
import { WeekView } from './WeekView';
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
    dated: new Map([['2026-11-20', dated]]),
    agenda: { day: TODAY, items: [pick(2215, 'review', 'L'), pick(2198, 'start', 'L'), pick(409, 'reply', null, 'done')] } as AgendaDto,
    viewer: 'you',
    closedHere: new Set(),
    ...extra,
  };
}

const month = (shown: CalendarData, reminders: ReminderDto[] = []) => renderToStaticMarkup(
  <MonthView day={TODAY} data={shown} now={new Date(`${TODAY}T13:40:00`)} meetings={MEETINGS} problems={[]} showWork openMeeting={null} onPickMeeting={() => {}}
    reminders={reminders} openReminder={null} onPickReminder={() => {}} onMark={() => {}} onStart={async () => {}} onSelect={() => {}} onOpenDay={() => {}} />);

const local = (day: string, time: string) => new Date(`${day}T${time}:00`).toISOString();
const meeting = (id: string, title: string, start: string, end: string, extra: Partial<CalendarMeetingDto> = {}): CalendarMeetingDto => ({
  calendarKey: 'a1|you@example.com', color: 'blue', profile: 'p1', calendarId: 'you@example.com', id, title, start: local(TODAY, start), end: local(TODAY, end), allDay: false,
  declined: false, invited: false, mine: true, ...extra,
});
const MEETINGS = [meeting('standup', 'Standup', '10:00', '10:30'), meeting('review', 'Design review: query planner', '14:00', '15:00'),
  meeting('pitch', 'Vendor pitch', '16:00', '17:00', { declined: true }),
  { ...meeting('oncall', 'On call: you', '00:00', '00:00'), allDay: true, start: TODAY, end: '2026-11-20', color: 'teal' }];

const reminder = (id: string, title: string, time: string, extra: Partial<ReminderDto> = {}): ReminderDto => ({ id, title, note: '', link: null, at: local(TODAY, time),
  alarmMinutes: 0, repeat: 'NEVER', notifyMac: true, notifyPhone: true, snoozedUntil: null, doneAt: null, ...extra });
const REMINDERS = [reminder('notes', 'Cut release notes', '17:00'), reminder('dana', 'Reply to Dana', '11:30', { doneAt: local(TODAY, '11:32') })];

const day = (date: string, shown: CalendarData, extra: Partial<DayViewProps> = {}) => renderToStaticMarkup(
  <DayView day={date} data={shown} now={new Date(`${TODAY}T13:40:00`)} meetings={MEETINGS} problems={[]} showWork openMeeting={null} onPickMeeting={() => {}}
    reminders={REMINDERS} openReminder={null} onPickReminder={() => {}} onMark={() => {}} onStart={async () => {}} {...extra} />);

const week = (shown: CalendarData) => renderToStaticMarkup(
  <WeekView from="2026-11-16" day={TODAY} data={shown} now={new Date(`${TODAY}T13:40:00`)} meetings={MEETINGS} problems={[]} showWork openMeeting={null}
    onPickMeeting={() => {}} reminders={REMINDERS} openReminder={null} onPickReminder={() => {}} onMark={() => {}} onStart={async () => {}} onSelect={() => {}}
    onOpenDay={() => {}} />);

const planPick = (item: AgendaItemDto) => renderToStaticMarkup(<PlanPick item={item} viewer="you" onMark={() => {}} onStart={async () => {}} />);

describe('the Calendar page', () => {
  it('heads each day of the week with what it merged and committed, and puts the meetings in their day', () => {
    const shown = data({ days: new Map(days().map(each => [each.day, each.day === '2026-11-16' ? { ...each, commits: 9 } : each])) });
    const html = week(shown);
    expect(html).toContain('title="1 merged, 9 commits"');
    expect(html).toContain('cal-week__number is-today">19<');
    expect(html.match(/class="cal-week__day/g)).toHaveLength(7);
    expect(html.match(/cal-day__plane is-weekend/g)).toHaveLength(2);
    expect(html).toContain('aria-label="Design review: query planner, 14:00–15:00"');
    // An all-day meeting covers its own day's cell in the row above the hours.
    expect(html).toContain('grid-column:4 / 5;grid-row:1">On call: you</button>');
    // Today's picks go into today's free time, and what comes back sits on its day.
    expect(html.match(/class="cal-pick"/g)).toHaveLength(2);
    expect(html).toContain('Back: Add quota headers to storage responses');
    // The picked day shows beside the week, with a way into its day.
    expect(html).toContain('Open day');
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

  it('draws reminders as pills at their time, struck through once done, and leaves them off a day they are not on', () => {
    const html = day(TODAY, data());
    expect(html).toContain('aria-label="Reminder: Cut release notes, 17:00"');
    expect(html).toContain('class="cal-rem is-done"');
    expect(html).toContain('aria-label="Reminder: Reply to Dana, 11:30, done"');
    expect(day('2026-11-20', data())).not.toContain('cal-rem');
    // In the month cell, a reminder still to come follows the all-day events; one done goes last, past the three shown.
    const today = month(data(), REMINDERS).split('cal-mcell__number is-today')[1].split('class="cal-mcell ')[0];
    expect(today.indexOf('On call: you')).toBeLessThan(today.indexOf('Cut release notes'));
    expect(today).not.toContain('Reply to Dana');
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

  it('shades each day by what it finished and shows its first things, all-day ones first', () => {
    const html = month(data());
    expect(html.match(/class="cal-mcell /g)).toHaveLength(42);
    expect(html).toContain('cal-mcell is-h3');
    expect(html).toContain('cal-mcell__number is-today">19<');
    expect(html).toContain('title="1 merged, 0 commits"');
    const today = html.slice(html.indexOf('cal-mcell__number is-today'));
    expect(today.indexOf('On call: you')).toBeLessThan(today.indexOf('Design review: query planner'));
    // The meeting that already ended today comes after the one still ahead; the declined one is left out.
    expect(today.indexOf('Design review: query planner')).toBeLessThan(today.indexOf('>Standup<'));
    expect(html).not.toContain('Vendor pitch');
    expect(html).toContain('cal-mchip is-back');
  });

  it('counts the month so far and lists the picked day around now, then what comes later in the month', () => {
    const html = month(data());
    expect(html).toContain('>November</h2><span class="cal-muted">so far');
    expect(html).toContain('title="2 pull requests merged"');
    expect(html).toContain('title="1 meeting, 0.5 h"');
    expect(html).toContain('title="Meetings earlier today"');
    expect(html).toContain('aria-label="Now, 13:40"');
    expect(html).toContain('Later this month');
    expect(html).toContain('Back: Add quota headers to storage responses');
  });
});
