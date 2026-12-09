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

import { describe, expect, it } from 'vitest';
import type { CalendarDayDto, CalendarMeetingDto } from '../types';
import { coversDay, dayCounts, meetingBlocks, nextMeeting, placeMeetings, startsIn } from './day';

const meeting = (id: string, start: string, end: string, extra: Partial<CalendarMeetingDto> = {}): CalendarMeetingDto => ({
  calendarKey: 'a1|primary', color: 'blue', profile: 'p1', calendarId: 'primary', id, title: id, start, end, allDay: false, declined: false, mine: true, ...extra,
});
const at = (time: string) => new Date(`2026-12-09T${time}:00`).toISOString();

describe('the day grid', () => {
  it('puts overlapping meetings side by side and leaves other days out', () => {
    const placed = placeMeetings([meeting('a', at('10:00'), at('11:00')), meeting('b', at('10:30'), at('11:30')), meeting('c', at('14:00'), at('15:00')),
      meeting('d', new Date('2026-12-10T10:00:00').toISOString(), new Date('2026-12-10T11:00:00').toISOString())], '2026-12-09');

    expect(placed.map(item => [item.meeting.id, item.start, item.end, item.column, item.columns])).toEqual([
      ['a', 10, 11, 0, 2], ['b', 10.5, 11.5, 1, 2], ['c', 14, 15, 0, 1]]);
  });

  it('keeps picks out of the meetings the user goes to, inside the working day', () => {
    expect(meetingBlocks([meeting('a', at('07:30'), at('09:30')), meeting('b', at('14:00'), at('15:00'), { declined: true }), meeting('c', at('16:00'), at('17:00'))],
      '2026-12-09')).toEqual([{ s: 9, e: 9.5 }, { s: 16, e: 17 }]);
  });

  it('reads an all-day meeting up to the day before its end', () => {
    const offsite = meeting('o', '2026-12-09', '2026-12-11', { allDay: true });
    expect(['2026-12-08', '2026-12-09', '2026-12-10', '2026-12-11'].map(day => coversDay(offsite, day))).toEqual([false, true, true, false]);
  });

  it('names the next meeting today that the user is going to', () => {
    const now = new Date(at('13:40'));
    const meetings = [meeting('past', at('10:00'), at('10:30')), meeting('no', at('14:00'), at('15:00'), { declined: true }), meeting('next', at('15:30'), at('16:00')),
      meeting('later', at('16:00'), at('17:00'))];

    expect(nextMeeting(meetings, now)?.id).toBe('next');
    expect(startsIn(at('15:30'), now)).toBe('in 1 h 50 min');
    expect(startsIn(at('14:00'), now)).toBe('in 20 min');
    expect(nextMeeting([meeting('tomorrow', new Date('2026-12-10T09:00:00').toISOString(), new Date('2026-12-10T10:00:00').toISOString())], now)).toBeNull();
  });

  it('counts the day with icons and leaves the zeros out', () => {
    const day = { day: '2026-12-09', old: false, events: [], recap: null, commits: 14, tasksStarted: 0, finished: [
      { kind: 'merged' }, { kind: 'merged' }, { kind: 'approved' }, { kind: 'lesson' }] } as unknown as CalendarDayDto;

    expect(dayCounts(day).map(count => [count.key, count.n])).toEqual([['merged', 2], ['commits', 14], ['reviewed', 1]]);
    expect(dayCounts(day)[1].tip).toBe('14 commits on GitHub');
  });
});
