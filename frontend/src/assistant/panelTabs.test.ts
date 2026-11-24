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
import { describe, expect, it } from 'vitest';
import type { AgendaDto } from '../types';
import { defaultPanelTab, panelTabsAfter, shownPanelTab, type PanelTab, type PanelTabEvent, type PanelTabs } from './panelTabs';

const START: PanelTabs = { pick: null, pinned: false, auto: true };
const play = (events: PanelTabEvent[], from = START) => events.reduce(panelTabsAfter, from);
const runs = (before: number, after: number): PanelTabEvent => ({ type: 'running', before, after });
const shown = (tabs: PanelTabs, running: number, fallback: PanelTab = 'today') => shownPanelTab(tabs, running, fallback);
const agenda = (...statuses: string[]) => ({ items: statuses.map((status, index) => ({ ref: String(index), status })) }) as unknown as AgendaDto;

describe('The panel’s tab', () => {
  it('opens on Today while picks wait, then on My work while it holds work, then on Lately', () => {
    expect(defaultPanelTab(agenda('open', 'done'), 3)).toBe('today');
    expect(defaultPanelTab(agenda('done', 'tomorrow', 'fyi'), 3)).toBe('mywork');
    expect(defaultPanelTab(null, 3)).toBe('mywork');
    expect(defaultPanelTab(agenda('done'), 0)).toBe('lately');
  });

  it('shows that default until the user picks, and Running while tasks run', () => {
    expect(shown(START, 0)).toBe('today');
    expect(shown(START, 0, 'lately')).toBe('lately');
    expect(shown(START, 2)).toBe('running');
  });

  it('goes to Running when a task starts, and back to the user’s tab when the last one ends', () => {
    const lately = play([{ type: 'pick', tab: 'lately' }]);
    expect(shown(lately, 0)).toBe('lately');
    const started = play([runs(0, 1)], lately);
    expect(shown(started, 1)).toBe('running');
    const ended = play([runs(1, 0)], started);
    expect(shown(ended, 0)).toBe('lately');
  });

  it('never shows an empty Running: picked, it gives way to the default once the last task ends', () => {
    const picked = play([runs(0, 1), { type: 'pick', tab: 'running' }]);
    expect(shown(picked, 1)).toBe('running');
    expect(shown(play([runs(1, 0)], picked), 0)).toBe('today');
    expect(shown(play([runs(1, 0)], picked), 0, 'mywork')).toBe('mywork');
  });

  it('keeps a tab the user picks while tasks run, until the next task starts', () => {
    const picked = play([runs(0, 1), { type: 'pick', tab: 'growth' }]);
    expect(shown(picked, 1)).toBe('growth');
    expect(shown(play([runs(1, 1)], picked), 1)).toBe('growth');
    expect(shown(play([runs(1, 2)], picked), 2)).toBe('running');
  });

  it('stays on the fixed tab whatever starts or ends, and lets Running take it again once unfixed', () => {
    const fixed = play([{ type: 'pick', tab: 'lately' }, { type: 'pin', shown: 'lately' }]);
    expect(fixed.pinned).toBe(true);
    const after = play([runs(0, 1), runs(1, 3), runs(3, 0), runs(0, 1)], fixed);
    expect(shown(after, 1)).toBe('lately');
    const free = play([{ type: 'pin', shown: 'lately' }, runs(1, 2)], after);
    expect(shown(free, 2)).toBe('running');
  });

  it('fixes the tab it shows, Running included while tasks run, and shows the default once nothing runs', () => {
    const fixed = play([runs(0, 1), { type: 'pin', shown: 'running' }]);
    expect(fixed.pick).toBe('running');
    expect(shown(fixed, 1)).toBe('running');
    expect(shown(play([runs(1, 0)], fixed), 0)).toBe('today');
  });
});
