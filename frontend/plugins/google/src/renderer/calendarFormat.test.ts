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
import { expect, it } from 'vitest';
import type { GoogleEvent } from '../contracts';
import { coversDay, onDay, rangeTitle, shownDays, weekStart, when } from './calendarFormat';

const event = (start: string, end: string, allDay = false): GoogleEvent => ({ id: 'e', calendarId: 'c', title: 'Sync', start, end, allDay, myReply: null, mine: true });

it('starts weeks on Monday, as Shifting\'s own Calendar does', () => {
  expect(weekStart('2026-12-06')).toBe('2026-11-30');
  expect(weekStart('2026-12-07')).toBe('2026-12-07');
  expect(shownDays('week', '2026-12-10')).toEqual(['2026-12-07', '2026-12-08', '2026-12-09', '2026-12-10', '2026-12-11', '2026-12-12', '2026-12-13']);
  expect(shownDays('day', '2026-12-12')).toEqual(['2026-12-12']);
});

it('names the range it shows', () => {
  expect(rangeTitle(shownDays('week', '2026-12-10'))).toBe('December 7 – 13, 2026');
  expect(rangeTitle(shownDays('week', '2026-12-01'))).toBe('Nov 30 – Dec 6, 2026');
  expect(rangeTitle(['2026-12-12'])).toBe('Saturday, December 12, 2026');
});

it('puts all-day events on their days and timed ones on the days they touch', () => {
  const week = event('2026-12-07', '2026-12-12', true);
  expect(coversDay(week, '2026-12-11')).toBe(true);
  expect(coversDay(week, '2026-12-12')).toBe(false);
  const late = event(new Date(2026, 11, 8, 23).toISOString(), new Date(2026, 11, 9, 1).toISOString());
  expect(onDay(late, '2026-12-08') && onDay(late, '2026-12-09')).toBe(true);
  expect(onDay(late, '2026-12-10')).toBe(false);
  expect(onDay(week, '2026-12-08')).toBe(false);
});

it('says when an event is', () => {
  expect(when(event('2026-12-10', '2026-12-11', true))).toBe('Thursday, December 10 · All day');
  expect(when(event('2026-12-07', '2026-12-12', true))).toBe('Monday, December 7 – Friday, December 11 · All day');
  expect(when(event(new Date(2026, 11, 10, 14).toISOString(), new Date(2026, 11, 10, 14, 45).toISOString()))).toMatch(/^Thursday, December 10 · 2:00 PM – 2:45 PM$/);
});
