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
import { keptMap } from './keptMap';

/** The items opened last keep their folds on this Mac; older ones start folded again. */
export const MAX_ITEMS = 200;

const folds = keptMap('shifting.home-folds', MAX_ITEMS, (value): value is string[] => Array.isArray(value) && value.every(name => typeof name === 'string'));

/** Reads what is kept; anything malformed is left out on its own. */
export const parseFolds = folds.parse;

const NONE: readonly string[] = [];

/** The folds open on one item, in the order they were opened. */
export const openFolds = (item: string): readonly string[] => folds.get(item) ?? NONE;

/** Opens or closes one fold of an item; the item changed last is kept longest. Closing every fold forgets the item. */
export function setFold(item: string, name: string, open: boolean): void {
  const now = folds.get(item) ?? [];
  if (now.includes(name) === open) return;
  const next = open ? [...now.filter(each => each !== name), name] : now.filter(each => each !== name);
  if (next.length > 0) folds.set(item, next);
  else folds.delete(item);
}

/** Whether one fold of an item is open, kept across cards, tabs and restarts, and a way to open or close it. */
export function useFold(item: string, name: string): [boolean, (open: boolean) => void] {
  const open = useSyncExternalStore(folds.subscribe, () => openFolds(item).includes(name), () => false);
  return [open, (next: boolean) => setFold(item, name, next)];
}

/** Whether every one of the items has this fold open, as Fold all reads it. */
export function useAllOpen(items: readonly string[], name: string): boolean {
  const all = () => items.length > 0 && items.every(item => openFolds(item).includes(name));
  return useSyncExternalStore(folds.subscribe, all, () => false);
}

/** For tests: forget what was read from storage. */
export const resetFolds = folds.reset;
