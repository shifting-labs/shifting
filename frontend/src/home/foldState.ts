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

const KEY = 'shifting.home-folds';
/** The items opened last keep their folds on this Mac; older ones start folded again. */
export const MAX_ITEMS = 200;

/** Reads what is kept; anything malformed is left out on its own. */
export function parseFolds(stored: string | null): Map<string, string[]> {
  try {
    const entries: unknown = JSON.parse(stored ?? '[]');
    return new Map((Array.isArray(entries) ? entries : []).filter((entry): entry is [string, string[]] =>
      Array.isArray(entry) && typeof entry[0] === 'string' && Array.isArray(entry[1]) && entry[1].every(name => typeof name === 'string')));
  }
  catch { return new Map(); }
}

let kept: Map<string, string[]> | null = null;
const listeners = new Set<() => void>();

function all(): Map<string, string[]> {
  if (kept === null) {
    try { kept = parseFolds(window.localStorage.getItem(KEY)); }
    catch { kept = new Map(); }
  }
  return kept;
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

const NONE: readonly string[] = [];

/** The folds open on one item, in the order they were opened. */
export const openFolds = (item: string): readonly string[] => all().get(item) ?? NONE;

/** Opens or closes one fold of an item; the item changed last is kept longest. Closing every fold forgets the item. */
export function setFold(item: string, name: string, open: boolean): void {
  const map = all();
  const now = map.get(item) ?? [];
  if (now.includes(name) === open) return;
  const next = open ? [...now.filter(each => each !== name), name] : now.filter(each => each !== name);
  map.delete(item);
  if (next.length > 0) map.set(item, next);
  for (const oldest of [...map.keys()].slice(0, Math.max(0, map.size - MAX_ITEMS))) map.delete(oldest);
  try { window.localStorage.setItem(KEY, JSON.stringify([...map])); }
  catch { /* They still hold while the app is open. */ }
  for (const listener of [...listeners]) listener();
}

/** Closes every fold of an item. */
export function foldAll(item: string): void {
  for (const name of openFolds(item)) setFold(item, name, false);
}

/** Whether one fold of an item is open, kept across cards, tabs and restarts, and a way to open or close it. */
export function useFold(item: string, name: string): [boolean, (open: boolean) => void] {
  const open = useSyncExternalStore(subscribe, () => openFolds(item).includes(name), () => false);
  return [open, (next: boolean) => setFold(item, name, next)];
}

/** For tests: forget what was read from storage. */
export function resetFolds(): void {
  kept = null;
}
