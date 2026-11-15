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

/** One heatmap cell: a yyyy-MM-dd day, its value, and its intensity level 0-4. */
export type HeatmapDay = { date: string; count: number; level: number };

export function isoDay(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** GitHub's own bucketing of daily contribution counts. */
export function countLevel(count: number): number {
  return count === 0 ? 0 : count < 3 ? 1 : count < 6 ? 2 : count < 10 ? 3 : 4;
}

/** Levels 1-4 by quartile of the non-zero values, so one heavy week doesn't wash out the rest of the year. */
export function quartileLevel(values: number[]): (value: number) => number {
  const sorted = values.filter(value => value > 0).sort((a, b) => a - b);
  const at = (fraction: number) => sorted[Math.floor((sorted.length - 1) * fraction)] ?? 0;
  const cuts = [at(0.25), at(0.5), at(0.75)];
  return value => value <= 0 ? 0 : 1 + cuts.filter(cut => value > cut).length;
}

/** The last year as Sunday-first week columns ending today, the shape GitHub's calendar uses. */
export function yearWeeks(values: Record<string, number>, level: (count: number) => number, today = new Date()): HeatmapDay[][] {
  const start = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 364);
  start.setDate(start.getDate() - start.getDay());
  const weeks: HeatmapDay[][] = [];
  for (let offset = 0; ; offset++) {
    // Day arithmetic through the constructor stays on local midnight across DST changes.
    const day = new Date(start.getFullYear(), start.getMonth(), start.getDate() + offset);
    if (day > today) return weeks;
    const date = isoDay(day);
    const count = values[date] ?? 0;
    if (day.getDay() === 0) weeks.push([]);
    weeks[weeks.length - 1].push({ date, count, level: level(count) });
  }
}

/** A value kept across launches; the in-memory cache still covers a session when storage is unavailable. */
export function readStored<T>(key: string): { value: T; storedAt: number } | undefined {
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return undefined;
    const parsed = JSON.parse(raw) as { value?: T; storedAt?: unknown };
    return parsed.value !== undefined && typeof parsed.storedAt === 'number' ? { value: parsed.value, storedAt: parsed.storedAt } : undefined;
  }
  catch {
    return undefined;
  }
}

export function writeStored<T>(key: string, value: T): void {
  try {
    window.localStorage.setItem(key, JSON.stringify({ value, storedAt: Date.now() }));
  }
  catch {
    // In-memory cache still covers the current app session.
  }
}
