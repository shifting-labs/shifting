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
import { forgetCached, getCached, sameJson, setCached } from './dataCache';

describe('the read cache', () => {
  it('says when a refresh read the same, so what is shown can stay', () => {
    const shown = { items: [{ ref: 'pr:owner/repo#1', status: 'open' }], day: '2026-11-23' };
    expect(sameJson(shown, { items: [{ ref: 'pr:owner/repo#1', status: 'open' }], day: '2026-11-23' })).toBe(true);
    expect(sameJson(shown, { items: [{ ref: 'pr:owner/repo#1', status: 'done' }], day: '2026-11-23' })).toBe(false);
    expect(sameJson(null, shown)).toBe(false);
  });

  it('forgets only the entries under a prefix, as a fixture does between mounts', () => {
    setCached('seed:recap', 1);
    setCached('seed:agenda:', 2);
    setCached('home:profile', 3);
    forgetCached('seed:');
    expect([getCached('seed:recap'), getCached('seed:agenda:'), getCached('home:profile')]).toEqual([undefined, undefined, 3]);
  });
});
