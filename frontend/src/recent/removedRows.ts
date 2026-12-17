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
import { useSyncExternalStore } from 'react';

/** Times by key, kept in local storage across restarts; each change drops entries older than `keepMs`. */
export function timedKeys(storageKey: string, keepMs: number) {
  const listeners = new Set<() => void>();
  let value: ReadonlyMap<string, number> = read(storageKey);
  const subscribe = (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; };
  return {
    get: () => value,
    useValue: (): ReadonlyMap<string, number> => useSyncExternalStore(subscribe, () => value, () => value),
    /** Sets the key's time, or removes the key for null. */
    set(key: string, at: number | null): void {
      const now = Date.now();
      const next = new Map([...value].filter(([, kept]) => now - kept < keepMs));
      if (at === null) next.delete(key);
      else next.set(key, at);
      value = next;
      try { window.localStorage.setItem(storageKey, JSON.stringify(Object.fromEntries(next))); }
      catch { /* A full store keeps the change for this session. */ }
      for (const listener of listeners) listener();
    },
  };
}

function read(storageKey: string): ReadonlyMap<string, number> {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(storageKey) ?? '{}');
    if (value === null || typeof value !== 'object' || Array.isArray(value)) return new Map();
    return new Map(Object.entries(value).filter((entry): entry is [string, number] => typeof entry[1] === 'number'));
  }
  catch { return new Map(); }
}

// The longest Focus window: a removal older than that has nothing left to hide.
const removed = timedKeys('shifting:focus-removed', 7 * 24 * 3_600_000);

/** Hides a Focus or Working row until something new happens on it, kept across restarts. */
export function removeFromList(itemKey: string): void {
  removed.set(itemKey, Date.now());
}

/** When each removed row was removed, by item key. */
export function useRemovedRows(): ReadonlyMap<string, number> {
  return removed.useValue();
}
