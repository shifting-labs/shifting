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
import { daySegments, nowText } from './DayLine';

const at = (clock: string) => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5));
const shape = (segments: ReturnType<typeof daySegments>) => segments.map(each => [each.kind, each.from, each.to, each.pick ?? null, each.now ?? false]);

describe('The day line', () => {
  it('fills the free times after now with the picks in order, around the busy times', () => {
    const segments = daySegments({ busy: [{ from: '11:00', to: '12:00' }, { from: '14:30', to: '15:30' }] }, 3, at('09:40'));
    expect(shape(segments)).toEqual([
      ['past', at('09:00'), at('09:40'), null, false],
      ['pick', at('09:40'), at('11:00'), 1, true],
      ['busy', at('11:00'), at('12:00'), null, false],
      ['pick', at('12:00'), at('14:30'), 2, false],
      ['busy', at('14:30'), at('15:30'), null, false],
      ['pick', at('15:30'), at('18:00'), 3, false],
    ]);
    expect(nowText(segments)).toBe('You are free until 11');
  });

  it('gives no pick a gap too short for it, and leaves free time no pick needs', () => {
    const segments = daySegments({ busy: [{ from: '10:30', to: '10:40' }, { from: '10:45', to: '12:00' }] }, 1, at('10:20'));
    expect(shape(segments)).toEqual([
      ['past', at('09:00'), at('10:20'), null, false],
      ['free', at('10:20'), at('10:30'), null, true],
      ['busy', at('10:30'), at('10:40'), null, false],
      ['free', at('10:40'), at('10:45'), null, false],
      ['busy', at('10:45'), at('12:00'), null, false],
      ['pick', at('12:00'), at('18:00'), 1, false],
    ]);
    expect(nowText(segments)).toBe('You are free until 10:30');
    expect(shape(daySegments({ busy: [] }, 0, at('08:00')))).toEqual([['free', at('09:00'), at('18:00'), null, false]]);
  });

  it('says when a busy time that is on now ends', () => {
    const segments = daySegments({ busy: [{ from: '10:00', to: '12:00' }] }, 1, at('10:20'));
    expect(shape(segments)).toEqual([
      ['past', at('09:00'), at('10:20'), null, false],
      ['busy', at('10:20'), at('12:00'), null, true],
      ['pick', at('12:00'), at('18:00'), 1, false],
    ]);
    expect(nowText(segments)).toBe('Busy until 12');
  });

  it('says nothing of now once the day is over', () => {
    expect(nowText(daySegments({ busy: [] }, 2, at('19:00')))).toBeNull();
  });
});
