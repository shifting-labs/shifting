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
import { useEffect, useState } from 'react';
import { getCached, getCachedFresh, setCached } from '../dataCache';

/** One heatmap cell: a yyyy-MM-dd day, its value, and its intensity level 0-4. */
export type HeatmapDay = { date: string; count: number; level: number };

export function isoDay(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** GitHub's own bucketing of daily contribution counts. */
export function countLevel(count: number): number {
  return count === 0 ? 0 : count < 3 ? 1 : count < 6 ? 2 : count < 10 ? 3 : 4;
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

/** A read kept for the session and across launches, read again once older than maxAge or on retry; a failed read keeps the last value. */
export function useStoredRead<T>(key: string, maxAge: number, read: () => Promise<T>): { data: T | null; failed: boolean; retry: () => void } {
  const [data, setData] = useState<T | null>(() => getCached<T>(key) ?? readStored<T>(key)?.value ?? null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let cancelled = false;
    setFailed(false);
    const stored = readStored<T>(key);
    if (attempt === 0 && (getCachedFresh<T>(key, maxAge) || stored && Date.now() - stored.storedAt <= maxAge)) return;
    void read().then(value => {
      if (cancelled) return;
      setCached(key, value);
      writeStored(key, value);
      setData(value);
    }).catch(() => { if (!cancelled) setFailed(true); });
    return () => { cancelled = true; };
    // The key names what `read` reads; the closure itself is new on every render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, attempt]);
  return { data, failed, retry: () => setAttempt(value => value + 1) };
}
