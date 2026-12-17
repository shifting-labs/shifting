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
import type { KeyboardEvent } from 'react';

/** Tab an arrow, Home, or End press moves to, or null when the key is not a move. */
export function tabKeyTarget(key: string, index: number, count: number, vertical = false): number | null {
  if (key === (vertical ? 'ArrowUp' : 'ArrowLeft')) return (index - 1 + count) % count;
  if (key === (vertical ? 'ArrowDown' : 'ArrowRight')) return (index + 1) % count;
  if (key === 'Home') return 0;
  if (key === 'End') return count - 1;
  return null;
}

export function moveTab(event: KeyboardEvent<HTMLElement>): void {
  focusTab(event)?.click();
}

/** Editors can change modes on arrows without invoking the click action that moves the caret. */
export function focusTab(event: KeyboardEvent<HTMLElement>): HTMLButtonElement | undefined {
  if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
  // Reviewer utility tabs are portalled into the tablist from their conversation.
  const list = event.currentTarget.closest('[role="tablist"]');
  if (!list) return;
  const tabs = [...list.querySelectorAll<HTMLButtonElement>('button[role="tab"]:not(:disabled, [aria-disabled="true"])')];
  const index = tabs.findIndex(tab => tab === event.target);
  if (index < 0) return;
  const target = tabKeyTarget(event.key, index, tabs.length, list.ariaOrientation === 'vertical');
  if (target === null) return;
  event.preventDefault();
  tabs[target].focus();
  if (target !== index) return tabs[target];
}
