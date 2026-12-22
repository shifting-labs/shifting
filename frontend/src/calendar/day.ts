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

import { dayLayout, eventHours } from '@shifting/google/contracts';
import { plural } from '@shifting/ui/displayText';
import { Bot, CalendarClock, Eye, GitCommitHorizontal, GitMerge, GitPullRequestArrow, type LucideIcon } from 'lucide-react';
import { isoDay, shiftDay } from '../recent/model';
import type { CalendarDayDto, CalendarFinishedDto, CalendarMeetingDto, ReminderDto } from '../types';
import { DAY_END, DAY_START, datedVerb, type Block, type Dated, type Tone } from './model';

/** One hour of the day grid, in pixels. */
export const HOUR = 52;

const midnight = (day: string): Date => new Date(`${day}T00:00:00`);

/** "14:05", the grid's own 24-hour clock. */
export function clock24(at: string | number | Date): string {
  const date = new Date(at);
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
}

/** Hours past midnight of a moment, on the local clock. */
export const hoursOf = (at: string | number | Date): number => { const date = new Date(at); return date.getHours() + date.getMinutes() / 60; };

/** Whether a timed meeting is on a day's grid at all. */
export const meetingOnDay = (meeting: CalendarMeetingDto, day: string): boolean =>
  !meeting.allDay && new Date(meeting.start) < midnight(shiftDay(day, 1)) && new Date(meeting.end) > midnight(day);

/** Whether an all-day meeting covers a day; Google gives the day after its last as its end. */
export const coversDay = (meeting: CalendarMeetingDto, day: string): boolean => meeting.allDay && meeting.start <= day && day < meeting.end;

export type PlacedMeeting = { meeting: CalendarMeetingDto; start: number; end: number; column: number; columns: number };

/** A day's timed meetings with their hours and side-by-side columns, so overlapping ones stay readable. */
export function placeMeetings(meetings: CalendarMeetingDto[], day: string): PlacedMeeting[] {
  const timed = meetings.filter(meeting => meetingOnDay(meeting, day));
  const hours = timed.map(meeting => eventHours(meeting, day));
  const layout = dayLayout(hours);
  return timed.map((meeting, index) => ({ meeting, ...hours[index], ...layout[index] }));
}

/** The working day's busy stretches from its meetings, where picks can't go; a declined meeting leaves its time free. */
export const meetingBlocks = (meetings: CalendarMeetingDto[], day: string): Block[] =>
  placeMeetings(meetings.filter(meeting => !meeting.declined), day)
    .map(({ start, end }) => ({ start: Math.max(DAY_START, start), end: Math.min(DAY_END, end) }))
    .filter(block => block.end > block.start);

/**
 * The finished rows with a time, as markers down the work lane: rows of one kind in the same half hour (:00–:29 or :30–:59) share a marker,
 * and a marker too close to the one above moves down so both stay whole.
 */
export function workMarkers(rows: CalendarFinishedDto[]): { rows: CalendarFinishedDto[]; top: number }[] {
  const slots = new Map<string, CalendarFinishedDto[]>();
  for (const row of rows.filter(each => each.at !== null).sort((a, b) => hoursOf(a.at as string) - hoursOf(b.at as string))) {
    const slot = `${row.kind}:${Math.floor(hoursOf(row.at as string) * 2)}`;
    slots.set(slot, [...slots.get(slot) ?? [], row]);
  }
  let last = -Infinity;
  return [...slots.values()].map(group => {
    last = Math.max(hoursOf(group[0].at as string) * HOUR - 12, last + 26);
    return { rows: group, top: last };
  });
}

/** Today's next meeting that hasn't started and that the user didn't decline. */
export function nextMeeting(meetings: CalendarMeetingDto[], now: Date): CalendarMeetingDto | null {
  const end = midnight(shiftDay(isoDay(now), 1));
  return meetings.filter(meeting => !meeting.allDay && !meeting.declined && new Date(meeting.start) > now && new Date(meeting.start) < end)
    .sort((a, b) => Date.parse(a.start) - Date.parse(b.start))[0] ?? null;
}

/** "in 20 min", "in 1 h" or "in 1 h 5 min". */
export function startsIn(start: string, now: Date): string {
  const minutes = Math.max(1, Math.round((Date.parse(start) - now.getTime()) / 60_000));
  return minutes < 60 ? `in ${minutes} min` : `in ${Math.floor(minutes / 60)} h${minutes % 60 > 0 ? ` ${minutes % 60} min` : ''}`;
}

export type Count = { key: string; total: number; word: string; icon: LucideIcon; tone: Tone; tip: string };

/** A day's work as icons and counts, zeros left out: changes merged and opened, commits, reviews, and agent tasks started. */
export function dayCounts(day: CalendarDayDto): Count[] {
  const rows = (kinds: string[]) => day.finished.filter(row => kinds.includes(row.kind)).length;
  const counts: [string, number, string, LucideIcon, Tone, (total: number) => string][] = [
    ['merged', rows(['merged']), 'merged', GitMerge, 'purple', total => `${plural(total, 'pull request')} merged`],
    ['opened', rows(['opened']), 'opened', GitPullRequestArrow, 'green', total => `${plural(total, 'pull request')} opened`],
    ['commits', day.commits, 'commits', GitCommitHorizontal, 'gray', total => `${plural(total, 'commit')} on GitHub`],
    ['reviewed', rows(['approved', 'changes', 'reviewed']), 'reviewed', Eye, 'blue', total => `${plural(total, 'review')} (approved, changes requested or commented)`],
    ['tasks', day.tasksStarted, 'tasks', Bot, 'blue', total => `${plural(total, 'agent task')} started`],
  ];
  return counts.filter(([, total]) => total > 0).map(([key, total, word, icon, tone, tip]) => ({ key, total, word, icon, tone, tip: tip(total) }));
}

/** One line in a month cell or the picked day's list: an all-day event, something coming back, or a meeting. */
export type MonthItem = {
  key: string; title: string; time: string; color: string; meeting: CalendarMeetingDto | null; dated: Dated | null; reminder: ReminderDto | null;
};

/**
 * A day's things for its month cell, most worth seeing first: all-day events, then reminders still to come, then what comes back, then
 * meetings by time; on today, meetings that already ended come next, and reminders done or past come last. A declined meeting is left out.
 */
export function monthItems(day: string, meetings: CalendarMeetingDto[], dated: Dated[], reminders: ReminderDto[], now: Date): MonthItem[] {
  const allDay = meetings.filter(meeting => coversDay(meeting, day));
  const timed = meetings.filter(meeting => meetingOnDay(meeting, day) && !meeting.declined).sort((a, b) => Date.parse(a.start) - Date.parse(b.start));
  const ended = (meeting: CalendarMeetingDto) => isoDay(now) === day && new Date(meeting.end) <= now;
  const meeting = (each: CalendarMeetingDto): MonthItem =>
    ({ key: `${each.calendarKey}|${each.id}`, title: each.title || '(no title)', time: each.allDay ? 'All day' : clock24(each.start), color: each.color, meeting: each, dated: null,
      reminder: null });
  const mine = reminders.filter(each => isoDay(new Date(each.at)) === day);
  const coming = (each: ReminderDto) => each.doneAt === null && new Date(each.at) >= now;
  const reminder = (each: ReminderDto): MonthItem =>
    ({ key: `r:${each.id}|${each.at}`, title: each.title, time: clock24(each.at), color: 'amber', meeting: null, dated: null, reminder: each });
  return [
    ...allDay.map(meeting),
    ...mine.filter(coming).map(reminder),
    ...dated.map(each => ({ key: `${each.kind}:${each.subject ?? each.title}`, title: each.title, time: datedVerb(each), color: 'gray', meeting: null, dated: each,
      reminder: null })),
    ...timed.filter(each => !ended(each)).map(meeting),
    ...timed.filter(ended).map(meeting),
    ...mine.filter(each => !coming(each)).map(reminder),
  ];
}

/** A span's work and meetings so far as icons and counts, zeros left out. */
export function spanCounts(days: CalendarDayDto[], meetings: CalendarMeetingDto[], now: Date): Count[] {
  const total = { ...days[0], commits: days.reduce((sum, day) => sum + day.commits, 0), tasksStarted: days.reduce((sum, day) => sum + day.tasksStarted, 0),
    finished: days.flatMap(day => day.finished) } as CalendarDayDto;
  const held = meetings.filter(meeting => !meeting.allDay && !meeting.declined && new Date(meeting.start) <= now);
  const hours = held.reduce((sum, meeting) => sum + (Date.parse(meeting.end) - Date.parse(meeting.start)) / 3_600_000, 0);
  const counts = days.length === 0 ? [] : dayCounts(total);
  return held.length === 0 ? counts : [...counts, { key: 'meetings', total: held.length, word: 'meetings', icon: CalendarClock, tone: 'gray',
    tip: `${plural(held.length, 'meeting')}, ${Math.round(hours * 10) / 10} h` }];
}
