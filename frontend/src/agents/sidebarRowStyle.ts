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

/** Full adds the row's references. Detailed also names the tasks linked to a pull request. */
export type SidebarRowStyle = 'full' | 'compact' | 'detailed';

const KEY = 'shifting.sidebar-row-style';
const CHANGED = 'shifting:sidebar-row-style-changed';

export function readSidebarRowStyle(): SidebarRowStyle {
  try {
    const style = window.localStorage.getItem(KEY);
    return style === 'compact' || style === 'detailed' ? style : 'full';
  }
  catch { return 'full'; }
}

export function saveSidebarRowStyle(value: SidebarRowStyle): void {
  try { window.localStorage.setItem(KEY, value); }
  catch { /* Storage is optional; rows keep the default. */ }
  window.dispatchEvent(new Event(CHANGED));
}

function subscribe(listener: () => void): () => void {
  window.addEventListener(CHANGED, listener);
  window.addEventListener('storage', listener);
  return () => { window.removeEventListener(CHANGED, listener); window.removeEventListener('storage', listener); };
}

export function useSidebarRowStyle(): SidebarRowStyle {
  return useSyncExternalStore(subscribe, readSidebarRowStyle, () => 'full');
}
