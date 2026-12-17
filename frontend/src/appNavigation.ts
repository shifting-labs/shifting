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

export const APP_NAVIGATION_SHORTCUTS = [
  { page: 'home', label: 'Home', accelerator: 'Command+H', hint: '⌘H' },
  { page: 'work', label: 'All my work', accelerator: 'Command+M', hint: '⌘M' },
  { page: 'new-page', label: 'New web page', accelerator: 'Command+T', hint: '⌘T' },
  { page: 'settings', label: 'Settings', accelerator: 'Command+,', hint: '⌘,' },
  { page: 'new-task', label: 'New task', accelerator: 'Shift+Command+N', hint: '⇧⌘N' },
  { page: 'switch-task', label: 'Switch task', accelerator: 'Command+\\', hint: '⌘\\ / ⌃⌘T' },
  { page: 'work-list', label: 'Show or hide your work', accelerator: 'Control+Command+S', hint: '⌃⌘S' },
] as const;

/** A number is ⌘1–⌘9: the place at that position in the column, counted from 1. */
export type AppNavigationTarget = typeof APP_NAVIGATION_SHORTCUTS[number]['page'] | 'shortcuts' | number;
