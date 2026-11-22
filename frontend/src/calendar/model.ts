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
import type { AgendaAction, AgendaCalendarDto, AgendaDto, AgendaItemDto, AgendaTargetDto, CalendarDayDto, CalendarEventDto, CalendarFinishedDto } from '../types';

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
export function viewSpan(view: CalendarView, cursor: string): { from: string; to: string } {
  if (view === 'day') return { from: cursor, to: cursor };
  if (view === 'week') {
    const from = weekStart(cursor);
    return { from, to: shiftDay(from, 6) };
  }
  const { year, month } = monthOf(cursor);
  return { from: weekStart(isoDay(new Date(year, month, 1))), to: shiftDay(weekStart(isoDay(new Date(year, month + 1, 0))), 6) };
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

/** A day group's label: TODAY for today, else its weekday, as MON. */
export const dayLabel = (day: string, today: string): string => day === today ? 'TODAY' : WEEKDAY_SHORT[weekday(day)].toUpperCase();

/** The month panel's label, which also names the days either side of today. */
export function peekLabel(day: string, today: string): string {
  const after = daysAfter(day, today);
  return after === 0 ? 'TODAY' : after === -1 ? 'YESTERDAY' : after === 1 ? 'TOMORROW' : WEEKDAY_SHORT[weekday(day)].toUpperCase();
}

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

const REVIEWS: ReadonlySet<RowKind> = new Set(['approved', 'changes', 'reviewed']);

export type Chip = { key: string; n: number; word: string; icon: LucideIcon; tone: Tone; tip: string };

const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

/** The counts by kind, zeros left out, each with its sentence for the tooltip. */
export function chips(rows: { kind: RowKind }[]): Chip[] {
  const count = (test: (kind: RowKind) => boolean) => rows.filter(row => test(row.kind)).length;
  return [
    { key: 'merged', n: count(kind => kind === 'merged'), word: 'merged', icon: GitMerge, tone: 'purple' as Tone, tip: (n: number) => `${plural(n, 'PR')} merged` },
    { key: 'reviewed', n: count(kind => REVIEWS.has(kind)), word: 'reviewed', icon: Eye, tone: 'blue' as Tone,
      tip: (n: number) => `${plural(n, 'review')} (approved, changes requested or commented)` },
    { key: 'task', n: count(kind => kind === 'task'), word: 'tasks done', icon: Bot, tone: 'blue' as Tone, tip: (n: number) => `${plural(n, 'agent task')} done` },
    { key: 'lesson', n: count(kind => kind === 'lesson'), word: 'lessons', icon: Lightbulb, tone: 'yellow' as Tone, tip: (n: number) => `${plural(n, 'lesson')} kept` },
  ].filter(chip => chip.n > 0).map(chip => ({ ...chip, tip: chip.tip(chip.n) }));
}

/** "repo#2184" from "owner/repo#2184"; nothing for a subject without a number. */
export const refShort = (subject: string | null): string => subject !== null && subject.includes('#') ? subject.slice(subject.lastIndexOf('/', subject.indexOf('#')) + 1) : '';

/** "11:02 AM". */
export function clock12(at: string | number | Date | null): string {
  if (at === null) return '';
  const date = new Date(at);
  const hours = date.getHours();
  return `${(hours + 11) % 12 + 1}:${`${date.getMinutes()}`.padStart(2, '0')} ${hours < 12 ? 'AM' : 'PM'}`;
}

/** "9:30" for 9.5 hours past midnight. */
export function hourText(hours: number): string {
  const whole = Math.floor(hours);
  return `${whole}:${`${Math.round((hours - whole) * 60)}`.padStart(2, '0')}`;
}

/** "45 min", "1 h" or "1 h 30 min". */
export function duration(hours: number): string {
  const minutes = Math.round(hours * 60);
  return minutes >= 60 ? `${Math.floor(minutes / 60)} h${minutes % 60 > 0 ? ` ${minutes % 60} min` : ''}` : `${minutes} min`;
}

/** A finished row's size for sorting: its changed lines, from additions and deletions or the older days' count. */
export const size = (row: CalendarFinishedDto): number => row.changedLines ?? (row.additions ?? 0) + (row.deletions ?? 0);

/** A day's finished work as the day lists it: the biggest first, lessons last. */
export const bySize = (rows: CalendarFinishedDto[]): CalendarFinishedDto[] =>
  [...rows].sort((a, b) => Number(a.kind === 'lesson') - Number(b.kind === 'lesson') || size(b) - size(a));

/** The week's top three areas by the effort its days added, named by folder. */
export function weekAreas(days: CalendarDayDto[], today: string): { area: string; name: string; added: number }[] {
  const totals = new Map<string, number>();
  days.filter(day => daysAfter(day.day, today) <= 0).forEach(day => day.recap?.grew.forEach(grew => totals.set(grew.area, (totals.get(grew.area) ?? 0) + grew.added)));
  return [...totals].sort((a, b) => b[1] - a[1]).slice(0, 3).map(([area, added]) => ({ area, name: areaFolder(area), added }));
}

/** The week as Markdown to paste into a chat or a doc as it is. */
export function weekReport(from: string, days: CalendarDayDto[], today: string): string {
  const all = days.filter(day => daysAfter(day.day, today) <= 0).flatMap(day => day.finished);
  const of = (...kinds: RowKind[]) => all.filter(row => kinds.includes(row.kind));
  const line = (row: CalendarFinishedDto) => `- ${row.title}${row.subject !== null && row.subject.includes('#') ? ` (${row.subject})` : ''}`;
  const reviewed: Partial<Record<RowKind, string>> = { approved: 'Approved', changes: 'Requested changes', reviewed: 'Commented' };
  let text = `# Week of ${viewTitle('week', from)}\n\n`;
  const merged = of('merged');
  const reviews = of('approved', 'changes', 'reviewed');
  const tasks = of('task');
  text += [merged.length > 0 && `${merged.length} merged`, reviews.length > 0 && `${reviews.length} reviewed`, tasks.length > 0 && `${tasks.length} agent tasks`]
    .filter(Boolean).join(' · ') + '\n';
  const section = (heading: string, rows: CalendarFinishedDto[], format: (row: CalendarFinishedDto) => string = line) => {
    if (rows.length > 0) text += `\n## ${heading}\n${rows.map(format).join('\n')}\n`;
  };
  section('Merged', merged);
  section('Reviewed', reviews, row => `- ${reviewed[row.kind]}: ${row.title} (${[row.subject, row.author].filter(Boolean).join(', ')})`);
  section('Opened', of('opened'));
  section('Closed', of('closed'));
  section('Agent tasks', tasks, row => `- ${row.title}${row.agent === null ? '' : ` (${row.agent})`}`);
  section('Also done', of('pick', 'work'));
  section('Learned', of('lesson'), row => `- ${row.title}`);
  const areas = weekAreas(days, today).map(area => area.name);
  if (areas.length > 0) text += `\nMost of the week went to ${areas.length > 1 ? `${areas.slice(0, -1).join(', ')} and ${areas[areas.length - 1]}` : areas[0]}.\n`;
  return text;
}

/** Hours past midnight from "09:30". */
const hoursOf = (clock: string): number => {
  const [hours, minutes] = clock.split(':').map(Number);
  return hours + minutes / 60;
};

export type Block = { s: number; e: number };

/** The working day the track draws, 9:00 to 18:00. */
export const DAY_START = 9;
export const DAY_END = 18;

/** A day's busy stretches inside the working day. */
export function busyBlocks(calendar: AgendaCalendarDto | undefined): Block[] {
  if (calendar === undefined || calendar.state !== 'used') return [];
  return calendar.busy.map(block => ({ s: Math.max(DAY_START, hoursOf(block.from)), e: Math.min(DAY_END, hoursOf(block.to)) })).filter(block => block.e > block.s);
}

/** Where on the track an hour falls, as a percentage of the working day. */
export const trackAt = (hours: number): string => `${(hours - DAY_START) / (DAY_END - DAY_START) * 100}%`;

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

export type Placed = { item: AgendaItemDto; s: number | null; e: number | null };

/**
 * Today's picks put into the free time between busy stretches, in the list's order, each at the start of the first gap it fits; a pick
 * that fits nowhere keeps no time. Placing from the start of the working day keeps a pick where it was as the day goes on.
 */
export function placePicks(items: AgendaItemDto[], busy: Block[]): Placed[] {
  const taken: Block[] = [...busy];
  return items.map(item => {
    const length = estimate(item);
    const stops = [DAY_START, ...taken.map(block => block.e)].filter(stop => stop < DAY_END).sort((a, b) => a - b);
    const start = stops.find(at => at + length <= DAY_END && taken.every(block => block.e <= at || block.s >= at + length));
    if (start === undefined) return { item, s: null, e: null };
    taken.push({ s: start, e: start + length });
    return { item, s: start, e: start + length };
  });
}

export type Segment = { type: 'busy'; s: number; e: number } | { type: 'free'; s: number; e: number } | { type: 'pick'; s: number | null; e: number | null; item: AgendaItemDto };

/** The day's plan in time order: busy stretches, timed picks and the free time between them, then the picks that kept no time. */
export function planSegments(placed: Placed[], busy: Block[]): Segment[] {
  const timed: Segment[] = [
    ...busy.map(block => ({ type: 'busy' as const, s: block.s, e: block.e })),
    ...placed.filter(pick => pick.s !== null).map(pick => ({ type: 'pick' as const, s: pick.s, e: pick.e, item: pick.item })),
  ].sort((a, b) => (a.s ?? 0) - (b.s ?? 0));
  const segments: Segment[] = [];
  let at = DAY_START;
  timed.forEach(segment => {
    const start = segment.s ?? at;
    if (start > at + 0.01) segments.push({ type: 'free', s: at, e: start });
    segments.push(segment);
    at = Math.max(at, segment.e ?? at);
  });
  if (at < DAY_END) segments.push({ type: 'free', s: at, e: DAY_END });
  return [...segments, ...placed.filter(pick => pick.s === null).map(pick => ({ type: 'pick' as const, s: null, e: null, item: pick.item }))];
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

/** Each coming day's dated things: snoozes that end on it, and for tomorrow, today's picks the user kept for it. */
export function datedDays(handled: Handled, agenda: AgendaDto | null, today: string): Map<string, Dated[]> {
  const days = new Map<string, Dated[]>();
  const add = (day: string, dated: Dated) => days.set(day, [...days.get(day) ?? [], dated]);
  Object.values(handled).forEach(entry => {
    const item = entry.snoozedItem;
    if (entry.kind !== 'snooze' || entry.until === null || item === undefined) return;
    const day = isoDay(new Date(entry.until));
    if (daysAfter(day, today) <= 0) return;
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
