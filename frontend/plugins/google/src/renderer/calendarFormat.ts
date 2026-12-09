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

export const isoDay = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
export const parseDay = (day: string) => new Date(`${day}T00:00:00`);
export const shiftDay = (day: string, days: number) => { const date = parseDay(day); date.setDate(date.getDate() + days); return isoDay(date); };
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
