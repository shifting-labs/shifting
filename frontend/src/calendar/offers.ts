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

/** What the Assistant's Calendar cards and the open Calendar pass each other: they are drawn by different parts of the window. */

/** A new event's values for the event editor, as an offer has them. */
export type EventValues = { profile: string; calendarId: string; title: string; start: string; end: string; guests: string[]; description: string; meet: boolean };

/** Opens the event editor filled in; `onSaved` runs once Google took the event. */
export type EventEditor = (values: EventValues, onSaved: () => void) => void;

/** A time an offer proposes, drawn dashed on the grid while its card waits: a new event, or where a moved event would go. */
export type Ghost = { id: string; title: string; start: string; end: string; color: string };

let editor: EventEditor | null = null;
let ghosts: readonly Ghost[] = [];
let screen: string | null = null;
const listeners = new Set<() => void>();
const changed = () => { for (const listener of [...listeners]) listener(); };

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

/** The Calendar's editor while the Calendar is open; a card offers Edit only then. */
export function useEventEditor(): EventEditor | null {
  return useSyncExternalStore(subscribe, () => editor, () => null);
}

export function setEventEditor(next: EventEditor | null): void {
  editor = next;
  changed();
}

export const useGhosts = (): readonly Ghost[] => useSyncExternalStore(subscribe, () => ghosts, () => ghosts);

/** The offered times drawn now, outside React. */
export const currentGhosts = (): readonly Ghost[] => ghosts;

/** Draws an offer's proposed time on the grid, or takes it off when null. */
export function showGhost(id: string, ghost: Ghost | null): void {
  const kept = ghosts.filter(each => each.id !== id);
  if (ghost === null && kept.length === ghosts.length) return;
  ghosts = ghost === null ? kept : [...kept, ghost];
  changed();
}

/** What the Calendar shows, such as `calendar:week:2026-12-10`, which a message sent from it names; null when it is not open. */
export const useCalendarScreen = (): string | null => useSyncExternalStore(subscribe, () => screen, () => null);

export function setCalendarScreen(next: string | null): void {
  if (next === screen) return;
  screen = next;
  changed();
}
