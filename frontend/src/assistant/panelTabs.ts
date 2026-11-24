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
import { subscribeRunningTasks } from '../agents/RunningTasks';

export const PANEL_TABS = ['mywork', 'running', 'lately', 'growth'] as const;
export type PanelTab = typeof PANEL_TABS[number];

/** The user's last pick, whether it is fixed, and whether Running may take the panel while tasks run. */
export type PanelTabs = { pick: PanelTab; pinned: boolean; auto: boolean };

export type PanelTabEvent = { type: 'pick'; tab: PanelTab } | { type: 'pin'; running: number } | { type: 'running'; before: number; after: number };

/** The tab the panel shows: Running while tasks run, unless the tab is fixed or the user picked another since the last task started. */
export function shownPanelTab(tabs: PanelTabs, running: number): PanelTab {
  return !tabs.pinned && tabs.auto && running > 0 ? 'running' : tabs.pick;
}

/**
 * A pick is the user's and holds until the next task starts; a task starting hands the panel to Running, and the last one ending hands it
 * back to the pick. Fixing the tab keeps the one shown, whatever starts or ends after.
 */
export function panelTabsAfter(tabs: PanelTabs, event: PanelTabEvent): PanelTabs {
  switch (event.type) {
    case 'pick':
      return { ...tabs, pick: event.tab, auto: false };
    case 'pin':
      return tabs.pinned ? { ...tabs, pinned: false } : { ...tabs, pinned: true, pick: shownPanelTab(tabs, event.running) };
    case 'running':
      if (event.after > event.before) return tabs.auto ? tabs : { ...tabs, auto: true };
      return event.after === 0 && tabs.auto ? { ...tabs, auto: false } : tabs;
  }
}

const KEY = 'bytequay.assistant.panel';

function stored(): PanelTabs {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(KEY) ?? '{}');
    const { pick, pinned } = typeof value === 'object' && value !== null ? value as Record<string, unknown> : {};
    return { pick: PANEL_TABS.find(tab => tab === pick) ?? 'mywork', pinned: pinned === true, auto: true };
  }
  catch { return { pick: 'mywork', pinned: false, auto: true }; }
}

type Snapshot = { tabs: PanelTabs; running: number };

let snapshot: Snapshot | null = null;
const listeners = new Set<() => void>();
let stopReading: (() => void) | null = null;
/** The running count of the last read; null until one answers, so what already runs when the panel opens is no news. */
let seen: number | null = null;

const current = (): Snapshot => snapshot ??= { tabs: stored(), running: 0 };

function update(next: Snapshot): void {
  const saved = current().tabs;
  snapshot = next;
  if (next.tabs.pick !== saved.pick || next.tabs.pinned !== saved.pinned) {
    try { window.localStorage.setItem(KEY, JSON.stringify({ pick: next.tabs.pick, pinned: next.tabs.pinned })); }
    catch { /* The tab holds for this visit. */ }
  }
  listeners.forEach(listener => listener());
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  stopReading ??= subscribeRunningTasks(tasks => {
    const after = tasks.filter(task => task.status === 'RUNNING').length;
    const before = seen ?? after;
    seen = after;
    const now = current();
    update({ tabs: panelTabsAfter(now.tabs, { type: 'running', before, after }), running: after });
  });
  return () => {
    listeners.delete(listener);
    if (listeners.size > 0) return;
    stopReading?.();
    stopReading = null;
    seen = null;
    // Shown again, the panel starts from the saved pick, and Running may take it again.
    snapshot = null;
  };
}

/** Shows a tab in the panel, as the user's pick. */
export function pickPanelTab(tab: PanelTab): void {
  const now = current();
  update({ ...now, tabs: panelTabsAfter(now.tabs, { type: 'pick', tab }) });
}

/** Fixes the panel on the tab it shows, or lets Running take it again. */
export function togglePanelPin(): void {
  const now = current();
  update({ ...now, tabs: panelTabsAfter(now.tabs, { type: 'pin', running: now.running }) });
}

/** The panel's tabs as Home's row and the dock share them, with how many tasks run and the tab shown. */
export function usePanelTabs(): Snapshot & { shown: PanelTab } {
  const state = useSyncExternalStore(subscribe, current, current);
  return { ...state, shown: shownPanelTab(state.tabs, state.running) };
}
