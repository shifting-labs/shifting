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

export const PANEL_TABS = ['mywork', 'finished'] as const;
export type PanelTab = typeof PANEL_TABS[number];

// The panel opens on My work each time the app starts; the user's pick holds until then.
let shown: PanelTab = 'mywork';
const listeners = new Set<() => void>();

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Shows a tab in the panel. */
export function pickPanelTab(tab: PanelTab): void {
  if (shown === tab) return;
  shown = tab;
  listeners.forEach(listener => listener());
}

/** The tab the panel shows. */
export function usePanelTab(): PanelTab {
  return useSyncExternalStore(subscribe, () => shown, () => shown);
}
