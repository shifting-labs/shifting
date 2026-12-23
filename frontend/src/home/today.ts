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
import type { AgendaCalendarDto, AgendaDto, AgendaItemDto, AgendaTargetDto } from '../types';
import { issueAttentionKey, pullRequestAttentionKey, type Handled } from './attention';

export type TodayScope = 'global' | 'workspace';

/** A pick the user finished or cleared with Got it. */
export function handled(item: AgendaItemDto): boolean {
  return item.status === 'done' || item.status === 'seen';
}

/** Whether a Home draws the section at all: a workspace Home only once it has picks of its own. */
export function showsToday(agenda: AgendaDto | null, scope: TodayScope): agenda is AgendaDto {
  if (agenda === null) return false;
  return scope === 'global' || agenda.items.length > 0;
}

/** Where an item lives, as its row names it: a workspace Home drops the repository it already is. */
export function whereText(target: AgendaTargetDto, scope: TodayScope, where: string | null = null): string {
  if (where !== null) return scope === 'workspace' ? where.replace(/^[\w.-]+\/[\w.-]+ (?=#\d+$)/, '') : where;
  switch (target.kind) {
    case 'PULL':
    case 'ISSUE':
      return scope === 'workspace' || target.repo === null ? `#${target.number ?? ''}` : `${target.repo} #${target.number ?? ''}`;
    case 'JIRA':
      return 'Jira';
    case 'TASK':
      return 'Task';
    case 'REVIEW':
      return 'Review';
    case 'WORK':
      return 'Work item';
  }
}

/** A pick's key as its card names it: "owner/repo#34" on Home, "#34" on a workspace Home, else what whereText says. */
export function pickKey(target: AgendaTargetDto, scope: TodayScope, where: string | null = null): string {
  return whereText(target, scope, where).replace(' #', '#');
}

/** "#34" for a key that ends in an issue or pull request number, such as "owner/repo#34"; any other key as it is. */
export const shortKey = (key: string): string => key.replace(/^.*(?=#\d+$)/, '');

/** The "#34" a subject such as "Fix the cache #34" ends in, or nothing. */
export const subjectNumber = (subject: string): string => /#\d+$/.exec(subject)?.[0] ?? '';

/** A day as "20 Nov". */
export const shortDay = (at: string): string => new Date(at).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });

/** The folder an area key names, "plugin/storage" for "owner/repo:plugin/storage", or the repository's own name. */
export function areaFolder(area: string): string {
  const colon = area.indexOf(':');
  return colon >= 0 ? area.slice(colon + 1) : area.slice(area.indexOf('/') + 1);
}

/**
 * Names for areas shown together: each by its folder, but where two share one, such as a fork's and its upstream's, the repository
 * comes first ("engine_fork:plugin/storage"), or the whole owner/repo for a repository's own area.
 */
export function areaNames(keys: readonly string[]): (area: string) => string {
  const folders = keys.map(areaFolder);
  const shared = new Set(folders.filter((folder, index) => folders.indexOf(folder) !== index));
  return area => {
    const folder = areaFolder(area);
    if (!shared.has(folder)) return folder;
    const colon = area.indexOf(':');
    return colon < 0 ? area : `${area.slice(area.indexOf('/') + 1, colon)}:${folder}`;
  };
}

/** How long someone has waited, compact: "5h", "2d"; nothing under an hour. */
export function waitedText(at: string, now: number): string | null {
  const hours = Math.floor((now - Date.parse(at)) / 3_600_000);
  if (hours < 1) return null;
  return hours < 24 ? `${hours}h` : `${Math.floor(hours / 24)}d`;
}

/**
 * The Needs attention key of the thing an item opens, so that list can mark what is on Today. A pull request has its row's
 * key; an issue has its workspace's issue key.
 */
export function attentionKey(target: AgendaTargetDto): string | null {
  switch (target.kind) {
    case 'PULL':
      return target.id === null ? null : pullRequestAttentionKey({ id: Number(target.id) });
    case 'ISSUE':
      return target.repo === null || target.number === null || target.workspaceId === null ? null : issueAttentionKey(target.repo, target.number, target.workspaceId);
    case 'TASK':
      return target.id === null ? null : `task:${target.id}`;
    case 'JIRA':
      return target.cloudId === null || target.id === null ? null : `jira:${target.cloudId}:${target.id}`;
    default:
      return null;
  }
}

/** A snoozed item leaves Today until its snooze ends, whatever happens to it meanwhile, as its Needs attention card does. */
export function withoutSnoozed(agenda: AgendaDto, handled: Handled, now: number): AgendaDto {
  const snoozed = new Set(Object.entries(handled).filter(([, entry]) => entry.kind === 'snooze' && entry.until !== null && now < entry.until)
    .map(([key]) => key.toLowerCase()));
  return snoozed.size === 0 ? agenda : { ...agenda, items: agenda.items.filter(item => !snoozed.has(attentionKey(item.target)?.toLowerCase() ?? '')) };
}

/** The keys of today's open items, for the Today tag beside a My work card or Needs attention row. */
export function todayKeys(agenda: AgendaDto | null): ReadonlySet<string> {
  if (agenda === null) return new Set();
  return new Set(agenda.items.filter(item => item.status === 'open').map(item => attentionKey(item.target)).filter((key): key is string => key !== null));
}

/** What closed a done row, with its local time when known: "Merged 00:14". */
export function doneText(item: AgendaItemDto): string {
  const text = item.doneText ?? 'Done';
  return item.doneAt === null ? text : `${text} ${clockTime(item.doneAt)}`;
}

/** The header's calendar: hours booked with the free time on hover, a dimmed clock when it was not read, nothing when it is off. */
export function calendarFact(calendar: AgendaCalendarDto | null): { text: string; title: string; dim: boolean } | null {
  if (calendar === null) return null;
  if (calendar.state === 'unavailable') return { text: '', title: 'Calendar not checked', dim: true };
  if (calendar.state !== 'used') return null;
  const free = calendar.free.map(block => `${block.from}–${block.to}`).join(', ');
  const title = [calendar.allDay ? 'All-day event today' : null, free === '' ? 'No free time between 9:00 and 18:00' : `Free ${free}`]
    .filter(part => part !== null).join(' · ');
  return { text: `${calendar.busyHours} h`, title, dim: false };
}

/** What the calendar says of now: busy until this event ends, or free until the next one starts; nothing without a calendar or after hours. */
export function freeText(calendar: AgendaCalendarDto | null, now: number): string | null {
  if (calendar?.state !== 'used' || calendar.allDay) return null;
  const clock = clockTime(now);
  const current = calendar.busy.find(block => block.from <= clock && clock < block.to);
  if (current !== undefined) return `Busy until ${current.to}`;
  const next = calendar.busy.map(block => block.from).filter(from => from > clock).toSorted()[0];
  return next !== undefined ? `Free until ${next}` : clock < WORK_ENDS ? 'Free for the rest of the day' : null;
}

/** When a working day ends. */
const WORK_ENDS = '18:00';

/** A local 24-hour time, as the header and done rows show it. */
export function clockTime(value: string | number): string {
  const date = new Date(value);
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
}

/** When a step happened, as the question's context lists it: the time today, else the day and the time, "Dec 18 · 18:37". */
export function stepTime(at: string, now = Date.now()): string {
  const date = new Date(at);
  return new Date(now).toDateString() === date.toDateString() ? clockTime(at)
    : `${date.toLocaleDateString('en-US', { month: 'short', day: 'numeric' })} · ${clockTime(at)}`;
}

/** The header's date, "Fri 16 Oct". */
export function dayText(day: string): string {
  const [year, month, date] = day.split('-').map(Number);
  const value = new Date(year, month - 1, date);
  return `${value.toLocaleDateString('en-GB', { weekday: 'short' })} ${date} ${value.toLocaleDateString('en-GB', { month: 'short' })}`;
}
