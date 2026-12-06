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
import { clock } from '@shifting/ui/displayText';
import type { GoogleEvent } from '../contracts';

export const HOUR = 48;
/** Calendar colours, given to each calendar in list order: the calendar list has no colours of Google's. */
export const COLORS = ['--label-blue', '--label-teal', '--label-purple', '--label-amber', '--label-green', '--label-red', '--label-pink', '--label-gray'];

export const isoDay = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
export const parseDay = (day: string) => new Date(`${day}T00:00:00`);
export const shiftDay = (day: string, days: number) => { const date = parseDay(day); date.setDate(date.getDate() + days); return isoDay(date); };
/** Monday, as Shifting's own Calendar starts its weeks. */
export const weekStart = (day: string) => shiftDay(day, -((parseDay(day).getDay() + 6) % 7));

export function shownDays(view: 'day' | 'week', cursor: string): string[] {
  return view === 'day' ? [cursor] : Array.from({ length: 7 }, (_, index) => shiftDay(weekStart(cursor), index));
}

export function rangeTitle(days: string[]): string {
  const first = parseDay(days[0]);
  const last = parseDay(days[days.length - 1]);
  if (days.length === 1) return first.toLocaleDateString('en-US', { weekday: 'long', month: 'long', day: 'numeric', year: 'numeric' });
  const month = (date: Date) => date.toLocaleDateString('en-US', { month: first.getMonth() === last.getMonth() ? 'long' : 'short' });
  return first.getMonth() === last.getMonth()
    ? `${month(first)} ${first.getDate()} – ${last.getDate()}, ${last.getFullYear()}`
    : `${month(first)} ${first.getDate()} – ${month(last)} ${last.getDate()}, ${last.getFullYear()}`;
}

/** Whether an all-day event covers a day: its dates run from start to the day before end. */
export const coversDay = (event: GoogleEvent, day: string) => event.allDay && event.start <= day && day < event.end;

/** Whether a timed event is on a day's grid at all. */
export function onDay(event: GoogleEvent, day: string): boolean {
  if (event.allDay) return false;
  const start = parseDay(day);
  const end = parseDay(shiftDay(day, 1));
  return new Date(event.start) < end && new Date(event.end) > start;
}

export function when(event: GoogleEvent): string {
  const long = (date: Date) => date.toLocaleDateString('en-US', { weekday: 'long', month: 'long', day: 'numeric' });
  if (event.allDay) {
    const last = shiftDay(event.end, -1);
    return last === event.start ? `${long(parseDay(event.start))} · All day` : `${long(parseDay(event.start))} – ${long(parseDay(last))} · All day`;
  }
  const start = new Date(event.start);
  const end = new Date(event.end);
  return isoDay(start) === isoDay(end) ? `${long(start)} · ${clock(start)} – ${clock(end)}` : `${long(start)} ${clock(start)} – ${long(end)} ${clock(end)}`;
}

/** An RFC 3339 time for a local date and clock time. */
export const instant = (day: string, time: string) => new Date(`${day}T${time}:00`).toISOString();
export const clockOf = (value: string) => { const date = new Date(value); return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`; };
