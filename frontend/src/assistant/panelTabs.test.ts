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
import { panelTabsAfter, shownPanelTab, type PanelTabEvent, type PanelTabs } from './panelTabs';

const START: PanelTabs = { pick: 'mywork', pinned: false, auto: true };
const play = (events: PanelTabEvent[], from = START) => events.reduce(panelTabsAfter, from);
const runs = (before: number, after: number): PanelTabEvent => ({ type: 'running', before, after });

describe('The panel’s tab', () => {
  it('opens on My work, and on Running while tasks run', () => {
    expect(shownPanelTab(START, 0)).toBe('mywork');
    expect(shownPanelTab(START, 2)).toBe('running');
  });

  it('goes to Running when a task starts, and back to the user’s tab when the last one ends', () => {
    const lately = play([{ type: 'pick', tab: 'lately' }]);
    expect(shownPanelTab(lately, 0)).toBe('lately');
    const started = play([runs(0, 1)], lately);
    expect(shownPanelTab(started, 1)).toBe('running');
    const ended = play([runs(1, 0)], started);
    expect(shownPanelTab(ended, 0)).toBe('lately');
  });

  it('keeps a tab the user picks while tasks run, until the next task starts', () => {
    const picked = play([runs(0, 1), { type: 'pick', tab: 'growth' }]);
    expect(shownPanelTab(picked, 1)).toBe('growth');
    expect(shownPanelTab(play([runs(1, 1)], picked), 1)).toBe('growth');
    expect(shownPanelTab(play([runs(1, 2)], picked), 2)).toBe('running');
  });

  it('stays on the fixed tab whatever starts or ends, and lets Running take it again once unfixed', () => {
    const fixed = play([{ type: 'pick', tab: 'lately' }, { type: 'pin', running: 0 }]);
    expect(fixed.pinned).toBe(true);
    const after = play([runs(0, 1), runs(1, 3), runs(3, 0), runs(0, 1)], fixed);
    expect(shownPanelTab(after, 1)).toBe('lately');
    const free = play([{ type: 'pin', running: 1 }, runs(1, 2)], after);
    expect(shownPanelTab(free, 2)).toBe('running');
  });

  it('fixes the tab it shows, Running included while tasks run', () => {
    const fixed = play([runs(0, 1), { type: 'pin', running: 1 }]);
    expect(fixed.pick).toBe('running');
    expect(shownPanelTab(play([runs(1, 0)], fixed), 0)).toBe('running');
  });
});
