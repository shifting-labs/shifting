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
import { useCallback, useRef, useState } from 'react';


type Entry = { value: unknown; storedAt: number };

const cache = new Map<string, Entry>();

export function getCached<T>(key: string): T | undefined {
  const entry = cache.get(key);
  return entry ? (entry.value as T) : undefined;
}

/**
 * Like {@link getCached} but evicts the entry — and returns undefined —
 * once it's older than {@code maxAgeMs}. For data that's expensive to
 * fetch but acceptable to refresh on a fixed cadence.
 */
export function getCachedFresh<T>(key: string, maxAgeMs: number): T | undefined {
  const entry = cache.get(key);
  if (!entry) return undefined;
  if (Date.now() - entry.storedAt > maxAgeMs) {
    cache.delete(key);
    return undefined;
  }
  return entry.value as T;
}

export function setCached<T>(key: string, value: T): void {
  cache.set(key, { value, storedAt: Date.now() });
}

/**
 * Shares one in-flight request per key, and forgets a failed one so the next caller retries.
 *
 * The caller owns the map, so two callers with the same key never collide.
 */
export function once<T>(pending: Map<string, Promise<T | null>>, key: string, load: () => Promise<T | null>): Promise<T | null> {
  const existing = pending.get(key);
  if (existing) return existing;
  const request = load().catch((): null => null);
  pending.set(key, request);
  void request.then(value => {
    if (value === null) pending.delete(key);
  });
  return request;
}

/** Whether two reads say the same, so a refresh that changed nothing keeps what is shown and renders nothing. */
export function sameJson(left: unknown, right: unknown): boolean {
  return left === right || JSON.stringify(left) === JSON.stringify(right);
}

/**
 * State that first draws the last value stored under `seed`. Each `run` reads or acts and takes the newest ticket: only the newest
 * call's value shows and is stored, and one equal to what is shown keeps it. Resolves whether its value showed.
 */
export function useSeeded<T>(seed: string) {
  const [value, setValue] = useState<T | null>(() => getCached<T>(seed) ?? null);
  const request = useRef(0);
  const run = useCallback(async (step: () => Promise<T>): Promise<boolean> => {
    const ticket = ++request.current;
    const next = await step();
    if (ticket !== request.current) return false;
    setCached(seed, next);
    setValue(shown => sameJson(shown, next) ? shown : next);
    return true;
  }, [seed]);
  return { value, setValue, run, request };
}

/** Forgets every entry whose key starts with the prefix, as a test fixture does between mounts to start like a fresh app. */
export function forgetCached(prefix: string): void {
  for (const key of [...cache.keys()]) if (key.startsWith(prefix)) cache.delete(key);
}
