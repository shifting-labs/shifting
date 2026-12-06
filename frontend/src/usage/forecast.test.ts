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
import type { ProviderUsageWindowDto } from '../types';
import { duration, forecast, resetLabel } from './forecast';

const hour = 3_600_000;
const now = Date.parse('2026-12-06T10:00:00Z');
const window = (usedPercent: number, sinceHours: number, untilHours: number): ProviderUsageWindowDto => ({
  id: 'w', label: 'w', usedPercent, amount: null, readings: [],
  startsAt: new Date(now - sinceHours * hour).toISOString(), resetsAt: new Date(now + untilHours * hour).toISOString(),
});

describe('usage forecast', () => {
  it('says where a limit ends when the rate so far lasts until the reset', () => {
    expect(forecast(window(22, 2, 3), now)).toMatchObject({ tone: '', verdict: '≈55% at reset', outAt: null });
  });
  it('says when a limit runs out before its reset', () => {
    const result = forecast(window(89, 122, 46), now);
    expect(result).toMatchObject({ tone: 'warn', verdict: 'Out in 15h', end: null });
    expect(result.outAt).toBeLessThan(now + 46 * hour);
  });
  it('marks a used-up limit and leaves unknown or finished spans without a guess', () => {
    expect(forecast(window(100, 4.3, 0.7), now)).toMatchObject({ tone: 'bad', verdict: 'Out now' });
    expect(forecast({ ...window(30, 1, 4), startsAt: null }, now)).toMatchObject({ span: null, verdict: '' });
    expect(forecast(window(30, 6, -1), now)).toMatchObject({ verdict: 'Waiting for reset', tone: '' });
    expect(forecast(window(89, 122, 46), now, true)).toMatchObject({ verdict: 'Update needed', tone: '' });
  });
  it('writes spans of time briefly', () => {
    expect(duration(46 * hour)).toBe('1d 22h');
    expect(duration(15.08 * hour)).toBe('15h');
    expect(duration(2.4 * hour)).toBe('2h 24m');
    expect(duration(3 * hour)).toBe('3h');
    expect(duration(41 * 60_000)).toBe('41m');
    expect(resetLabel(new Date(now + 3 * hour).toISOString(), now)).toBe('Resets in 3h');
    expect(resetLabel(null, now)).toBe('Reset time unavailable');
  });
});
