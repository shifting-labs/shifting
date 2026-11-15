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

/** GitHub's own bucketing of daily contribution counts. */
export function countLevel(count: number): number {
  return count === 0 ? 0 : count < 3 ? 1 : count < 6 ? 2 : count < 10 ? 3 : 4;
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
