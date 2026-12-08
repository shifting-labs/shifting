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
import type { RecentRowDto } from '../types';
import { latestItems } from './RecentToday';

const row = (id: string, itemKey: string, touchedAt: string) => ({ id, itemKey, touchedAt, title: id } as RecentRowDto);

describe('the sidebar\'s Recent', () => {
  it('keeps the newest touch of each item, newest first, at most five', () => {
    const rows = [
      row('a1', 'pr:1', '2026-12-08T09:00:00Z'),
      row('b1', 'pr:2', '2026-12-08T10:00:00Z'),
      row('a2', 'pr:1', '2026-12-08T11:00:00Z'),
      ...['3', '4', '5', '6', '7'].map((key, index) => row(`c${key}`, `pr:${key}`, `2026-12-08T0${index + 1}:00:00Z`)),
    ];
    expect(latestItems(rows).map(each => each.id)).toEqual(['a2', 'b1', 'c7', 'c6', 'c5']);
  });
});
