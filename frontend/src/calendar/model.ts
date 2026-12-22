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

import { AlarmClock, Bot, Check, Eye, FileDiff, GitMerge, GitPullRequestArrow, GitPullRequestClosed, Lightbulb, MessageSquare, Target, type LucideIcon } from 'lucide-react';
import type { Handled } from '../home/attention';
import { areaFolder } from '../home/today';
import { isoDay, parseDay, shiftDay } from '../recent/model';
import type { AgendaAction, AgendaDto, AgendaItemDto, AgendaTargetDto, CalendarDayDto, CalendarEventDto, CalendarFinishedDto } from '../types';

/** What the page draws from, read for the cursor's month; null until that read is back. */
export type CalendarData = {
  today: string;
  days: Map<string, CalendarDayDto>;
  dated: Map<string, Dated[]>;
  agenda: AgendaDto | null;
  viewer: string | null;
  /** Picks the user closed while on the page, which keep their place with Undo until they leave. */
  closedHere: ReadonlySet<string>;
};

/** A pick's change as owner/repo#number, or nothing for one without a number. */
export const pickRef = (item: AgendaItemDto): string => item.target.repo !== null && item.target.number !== null ? `${item.target.repo}#${item.target.number}` : '';

export type CalendarView = 'day' | 'week' | 'month';

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const MONTH_SHORT = MONTHS.map(month => month.slice(0, 3));
const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
export const WEEKDAY_SHORT = WEEKDAYS.map(day => day.slice(0, 3));

/** Monday 0 to Sunday 6. */
export const weekday = (day: string): number => (parseDay(day).getDay() + 6) % 7;
export const weekStart = (day: string): string => shiftDay(day, -weekday(day));
/** How many days `day` comes after `other`; negative before it. */
export const daysAfter = (day: string, other: string): number => Math.round((parseDay(day).getTime() - parseDay(other).getTime()) / 86_400_000);
const monthOf = (day: string): { year: number; month: number } => ({ year: parseDay(day).getFullYear(), month: parseDay(day).getMonth() });
export const sameMonth = (day: string, other: string): boolean => monthOf(day).year === monthOf(other).year && monthOf(day).month === monthOf(other).month;

/** The days a view reads around its cursor: the day, Monday to Sunday, or every week the month touches (at most six). */
/** The days a month's grid draws: every week the month touches, Monday first. */
export function monthCells(cursor: string): string[] {
  const { from } = viewSpan('month', cursor);
  const cells: string[] = [];
  for (let day = from; cells.length < 42 && (sameMonth(day, cursor) || daysAfter(day, cursor) < 0 || weekday(day) !== 0); day = shiftDay(day, 1)) cells.push(day);
  return cells;
}

export function viewSpan(view: CalendarView, cursor: string): { from: string; to: string } {
  if (view === 'day') return { from: cursor, to: cursor };
  if (view === 'week') {
    const from = weekStart(cursor);
    return { from, to: shiftDay(from, 6) };
  }
  const { year, month } = monthOf(cursor);
  return { from: weekStart(isoDay(new Date(year, month, 1))), to: shiftDay(weekStart(isoDay(new Date(year, month + 1, 0))), 6) };
}

/** The days a report covers: the day, Monday to Sunday, or the month's first to last day. */
export function reportSpan(view: CalendarView, cursor: string): { from: string; to: string } {
  if (view !== 'month') return viewSpan(view, cursor);
  const { year, month } = monthOf(cursor);
  return { from: isoDay(new Date(year, month, 1)), to: isoDay(new Date(year, month + 1, 0)) };
}

/** A report's span as the Summary card names it: "Nov 19", "Nov 16 – 22" or "November". */
export function spanLabel(view: CalendarView, cursor: string): string {
  if (view === 'day') return shortDate(cursor);
  if (view === 'month') return MONTHS[parseDay(cursor).getMonth()];
  return viewTitle('week', cursor).replace(/, \d{4}$/, '');
}

/** The cursor a step back or on: a day, a week, or the first of a month. */
export function stepCursor(view: CalendarView, cursor: string, steps: number): string {
  if (view === 'day') return shiftDay(cursor, steps);
  if (view === 'week') return shiftDay(cursor, 7 * steps);
  const { year, month } = monthOf(cursor);
  return isoDay(new Date(year, month + steps, 1));
}

/** "Nov 16 – 22, 2026", "Thursday, Nov 19, 2026" or "November 2026". */
export function viewTitle(view: CalendarView, cursor: string): string {
  const date = parseDay(cursor);
  if (view === 'day') return `${WEEKDAYS[weekday(cursor)]}, ${MONTH_SHORT[date.getMonth()]} ${date.getDate()}, ${date.getFullYear()}`;
  if (view === 'month') return `${MONTHS[date.getMonth()]} ${date.getFullYear()}`;
  const { from, to } = viewSpan('week', cursor);
  const a = parseDay(from);
  const b = parseDay(to);
  return a.getMonth() === b.getMonth()
    ? `${MONTH_SHORT[a.getMonth()]} ${a.getDate()} – ${b.getDate()}, ${b.getFullYear()}`
    : `${MONTH_SHORT[a.getMonth()]} ${a.getDate()} – ${MONTH_SHORT[b.getMonth()]} ${b.getDate()}, ${b.getFullYear()}`;
}

export function showsToday(view: CalendarView, cursor: string, today: string): boolean {
  if (view === 'day') return cursor === today;
  if (view === 'week') return weekStart(cursor) === weekStart(today);
  return sameMonth(cursor, today);
}

/** "Nov 16". */
export const shortDate = (day: string): string => `${MONTH_SHORT[parseDay(day).getMonth()]} ${parseDay(day).getDate()}`;
/** "Mon Nov 16", a month cell's tooltip lead. */
export const weekdayDate = (day: string): string => `${WEEKDAY_SHORT[weekday(day)]} ${shortDate(day)}`;

export type Tone = 'purple' | 'green' | 'yellow' | 'red' | 'blue' | 'gray';
export type RowKind = CalendarFinishedDto['kind'] | 'snooze' | 'kept';

/** Each kind's icon, colour and the verb its row leads with; a merge leads with nothing. */
export const KINDS: Record<RowKind, { icon: LucideIcon; tone: Tone; verb: string }> = {
  merged: { icon: GitMerge, tone: 'purple', verb: '' },
  approved: { icon: Check, tone: 'green', verb: 'Approved' },
  changes: { icon: FileDiff, tone: 'yellow', verb: 'Requested changes' },
  reviewed: { icon: Eye, tone: 'blue', verb: 'Reviewed' },
  opened: { icon: GitPullRequestArrow, tone: 'green', verb: 'Opened' },
  closed: { icon: GitPullRequestClosed, tone: 'red', verb: 'Closed' },
  task: { icon: Bot, tone: 'blue', verb: 'Task done' },
  work: { icon: Check, tone: 'gray', verb: 'Finished' },
  pick: { icon: Target, tone: 'blue', verb: 'Pick done' },
  lesson: { icon: Lightbulb, tone: 'yellow', verb: 'Lesson kept' },
  finished: { icon: Check, tone: 'gray', verb: 'Finished' },
  snooze: { icon: AlarmClock, tone: 'gray', verb: 'Back' },
  kept: { icon: Target, tone: 'blue', verb: 'Kept for today' },
};

export const EVENTS: Record<CalendarEventDto['kind'], { icon: LucideIcon; tone: Tone; verb: string }> = {
  comment: { icon: MessageSquare, tone: 'gray', verb: 'Commented on' },
  reviewed: { icon: Eye, tone: 'blue', verb: 'Reviewed' },
  merged: { icon: GitMerge, tone: 'purple', verb: 'Merged' },
  closed: { icon: GitPullRequestClosed, tone: 'red', verb: 'Closed' },
};

/** "repo#2184" from "owner/repo#2184"; nothing for a subject without a number. */
export const refShort = (subject: string | null): string => subject !== null && subject.includes('#') ? subject.slice(subject.lastIndexOf('/', subject.indexOf('#')) + 1) : '';

/** "45 min", "1 h" or "1 h 30 min". */
export function duration(hours: number): string {
  const minutes = Math.round(hours * 60);
  return minutes >= 60 ? `${Math.floor(minutes / 60)} h${minutes % 60 > 0 ? ` ${minutes % 60} min` : ''}` : `${minutes} min`;
}

/** A finished row's size for sorting: its changed lines, from additions and deletions or the older days' count. */
export const size = (row: CalendarFinishedDto): number => row.changedLines ?? (row.additions ?? 0) + (row.deletions ?? 0);

/** A day's finished work as the day lists it: the biggest first, lessons last. */
export const bySize = (rows: CalendarFinishedDto[]): CalendarFinishedDto[] =>
  rows.toSorted((a, b) => Number(a.kind === 'lesson') - Number(b.kind === 'lesson') || size(b) - size(a));

/** The most finished items a story takes, as the story writer accepts them. */
export const STORY_ITEMS = 30;

/** What a week's story is told from: its finished changes, tasks and work up to today, the biggest first, as many as a story takes. */
export function storySubjects(days: CalendarDayDto[], today: string): string[] {
  const rows = bySize(days.filter(day => daysAfter(day.day, today) <= 0).flatMap(day => day.finished));
  return [...new Set(rows.flatMap(row => row.subject !== null && row.kind !== 'lesson' ? [row.subject] : []))].slice(0, STORY_ITEMS);
}

/** The span's top three areas by the effort its days added, named by folder. */
export function topAreas(days: CalendarDayDto[], today: string): { area: string; name: string; added: number }[] {
  const totals = new Map<string, number>();
  days.filter(day => daysAfter(day.day, today) <= 0).forEach(day => day.recap?.grew.forEach(grew => totals.set(grew.area, (totals.get(grew.area) ?? 0) + grew.added)));
  return [...totals].sort((a, b) => b[1] - a[1]).slice(0, 3).map(([area, added]) => ({ area, name: areaFolder(area), added }));
}

export type Block = { start: number; end: number };

/** The working day the track draws, 9:00 to 18:00. */
export const DAY_START = 9;
export const DAY_END = 18;

// ponytail: fixed minutes by a pick's step and size; learning them from the user's own finish times would fit each person better.
const MINUTES: Record<AgendaAction, Record<'S' | 'M' | 'L' | 'XL', number>> = {
  review: { S: 15, M: 30, L: 45, XL: 90 },
  re_review: { S: 15, M: 30, L: 45, XL: 90 },
  start: { S: 30, M: 60, L: 90, XL: 120 },
  reply: { S: 15, M: 15, L: 15, XL: 15 },
  merge: { S: 10, M: 10, L: 10, XL: 10 },
  rerun: { S: 10, M: 10, L: 10, XL: 10 },
  mark_ready: { S: 10, M: 10, L: 10, XL: 10 },
  open: { S: 15, M: 15, L: 15, XL: 15 },
};

/** How long a pick likely takes, in hours. */
export const estimate = (item: AgendaItemDto): number => MINUTES[item.action][item.size ?? 'M'] / 60;

export type Placed = { item: AgendaItemDto; start: number | null; end: number | null };

/**
 * Today's picks put into the free time between busy stretches, in the list's order, each at the start of the first gap it fits; a pick
 * that fits nowhere keeps no time. Placing from the start of the working day keeps a pick where it was as the day goes on.
 */
export function placePicks(items: AgendaItemDto[], busy: Block[]): Placed[] {
  const taken: Block[] = [...busy];
  return items.map(item => {
    const length = estimate(item);
    const stops = [DAY_START, ...taken.map(block => block.end)].filter(stop => stop < DAY_END).sort((a, b) => a - b);
    const start = stops.find(at => at + length <= DAY_END && taken.every(block => block.end <= at || block.start >= at + length));
    if (start === undefined) return { item, start: null, end: null };
    taken.push({ start, end: start + length });
    return { item, start, end: start + length };
  });
}

/** The picks a day plan shows: the list's own, not its FYI lines or the ones the user closed with Got it. */
export const planPicks = (agenda: AgendaDto | null): AgendaItemDto[] => agenda?.items.filter(item => ['open', 'done', 'tomorrow', 'less'].includes(item.status)) ?? [];

/** A month cell's shade from how much the day finished. */
export const shade = (finished: number): 0 | 1 | 2 | 3 | 4 => finished === 0 ? 0 : finished <= 2 ? 1 : finished <= 4 ? 2 : finished <= 7 ? 3 : 4;

/** Something already dated on a coming day: a snoozed item coming back, or a pick kept for tomorrow. */
export type Dated = {
  kind: 'snooze' | 'kept';
  title: string;
  subject: string | null;
  repository: string | null;
  author: string | null;
  /** When a snoozed item comes back. */
  at: number | null;
  target: AgendaTargetDto | null;
};

/** Each day's dated things from today on: snoozes that end on it, and for tomorrow, today's picks the user kept for it. */
export function datedDays(handled: Handled, agenda: AgendaDto | null, today: string): Map<string, Dated[]> {
  const days = new Map<string, Dated[]>();
  const add = (day: string, dated: Dated) => days.set(day, [...days.get(day) ?? [], dated]);
  Object.values(handled).forEach(entry => {
    const item = entry.snoozedItem;
    if (entry.kind !== 'snooze' || entry.until === null || item === undefined) return;
    const day = isoDay(new Date(entry.until));
    if (daysAfter(day, today) < 0) return;
    const subject = item.type === 'task' ? item.key : `${item.repo}#${item.number}`;
    add(day, { kind: 'snooze', title: item.title, subject, repository: item.repo, author: item.author, at: entry.until, target: null });
  });
  if (agenda !== null && agenda.day === today) {
    agenda.items.filter(item => item.status === 'tomorrow').forEach(item => add(shiftDay(today, 1), {
      kind: 'kept', title: item.title, subject: item.target.repo !== null && item.target.number !== null ? `${item.target.repo}#${item.target.number}` : null,
      repository: item.target.repo, author: null, at: null, target: item.target,
    }));
  }
  days.forEach(list => list.sort((a, b) => (a.at ?? Number.MAX_SAFE_INTEGER) - (b.at ?? Number.MAX_SAFE_INTEGER)));
  return days;
}

/** A dated row's verb: "Back 9:00" for a snooze, "Kept for today" for a kept pick. */
export const datedVerb = (dated: Dated): string => dated.kind === 'snooze' && dated.at !== null
  ? `Back ${new Date(dated.at).getHours()}:${`${new Date(dated.at).getMinutes()}`.padStart(2, '0')}` : KINDS[dated.kind].verb;
