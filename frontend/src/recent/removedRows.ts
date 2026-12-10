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

const STORAGE_KEY = 'shifting:focus-removed';
// The longest Focus window: a removal older than that has nothing left to hide.
const KEEP_MS = 7 * 24 * 3_600_000;
const listeners = new Set<() => void>();
let removed: ReadonlyMap<string, number> = read();

function read(): ReadonlyMap<string, number> {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '{}');
    if (value === null || typeof value !== 'object' || Array.isArray(value)) return new Map();
    return new Map(Object.entries(value).filter((entry): entry is [string, number] => typeof entry[1] === 'number'));
  }
  catch { return new Map(); }
}

/** Hides a Focus row until something new happens on it, kept across restarts. */
export function removeFromList(itemKey: string, now = Date.now()): void {
  const next = new Map([...removed].filter(([, at]) => now - at < KEEP_MS));
  next.set(itemKey, now);
  removed = next;
  try { window.localStorage.setItem(STORAGE_KEY, JSON.stringify(Object.fromEntries(next))); }
  catch { /* A full store keeps the removal for this session. */ }
  for (const listener of listeners) listener();
}

/** When each removed row was removed, by item key. */
export function useRemovedRows(): ReadonlyMap<string, number> {
  return useSyncExternalStore(listener => { listeners.add(listener); return () => { listeners.delete(listener); }; }, () => removed, () => removed);
}
