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
import type { StarredList } from '../types';

let current: StarredList | null = null;
let stop: (() => void) | null = null;
const listeners = new Set<() => void>();

function publish(list: StarredList): void {
  current = list;
  listeners.forEach(listener => listener());
}

// One read and one subscription however many stars are on screen; the main process sends every change.
function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (stop === null) {
    // Optional like the app's other bridge events, so a page shown with only its own calls stubbed still draws.
    stop = window.bridge?.onStarredPagesChanged?.(publish) ?? (() => {});
    void window.bridge?.listStarredPages?.().then(list => { if (current === null) publish(list); }).catch(() => {});
  }
  return () => {
    listeners.delete(listener);
    if (listeners.size > 0) return;
    stop?.();
    stop = null;
    current = null;
  };
}

/** The starred pages, the same list in every view that shows or changes them; null until the first read. */
export function useStarredPages(): StarredList | null {
  // Static renders (renderToString in tests) need a server snapshot too; they show the same list, null before the first read.
  return useSyncExternalStore(subscribe, () => current, () => current);
}
