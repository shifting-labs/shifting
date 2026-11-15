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
import { countLevel, quartileLevel, yearWeeks } from './calendar';

describe('yearWeeks', () => {
  it('lays out a year of Sunday-first weeks ending today', () => {
    const today = new Date(2026, 10, 15); // a Sunday
    const weeks = yearWeeks({ '2026-11-14': 4, '2026-11-15': 1 }, countLevel, today);

    expect(weeks.every(week => new Date(week[0].date + 'T00:00:00').getDay() === 0)).toBe(true);
    expect(weeks.slice(0, -1).every(week => week.length === 7)).toBe(true);
    expect(weeks.at(-1)).toEqual([{ date: '2026-11-15', count: 1, level: 1 }]);
    expect(weeks.at(-2)?.at(-1)).toEqual({ date: '2026-11-14', count: 4, level: 2 });
    expect(weeks[0][0].date <= '2025-11-16').toBe(true);
    expect(weeks.length).toBe(53);
  });
});

describe('quartileLevel', () => {
  it('spreads non-zero values over levels 1 to 4 so one outlier leaves the rest visible', () => {
    const level = quartileLevel([0, 10, 20, 30, 40, 1_000_000]);

    expect([0, 10, 20, 30, 40, 1_000_000].map(value => level(value))).toEqual([0, 1, 1, 2, 3, 4]);
  });
});
