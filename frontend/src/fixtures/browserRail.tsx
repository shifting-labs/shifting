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
import { flushSync } from 'react-dom';
import BrowserRail from '../BrowserRail';
import type { InAppBrowserTab } from '../types';
import { assert, button, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';

function page(id: string, pinned = false, sound: Partial<Pick<InAppBrowserTab, 'audible' | 'muted'>> = {}): InAppBrowserTab {
  return {
    id, url: `https://example.com/${id}`, title: `Page ${id}`, name: null, favicon: null, pinned,
    canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false, ...sound,
  };
}

function mount(tabs: InAppBrowserTab[]) {
  const fixture = createFixtureRoot();
  const moves: [string, string | null, boolean][] = [];
  const mutes: [string, boolean][] = [];
  const render = (next: InAppBrowserTab[]) => flushSync(() => fixture.root.render(
    <BrowserRail state={{ tabs: next, activeTabId: null }} expanded error={null} onToggle={() => {}} onApp={() => {}} onNewPage={() => {}}
      onSelect={() => {}} onClose={() => {}} onRename={() => {}}
      onMove={(id, before, pinned) => moves.push([id, before, pinned])} onMute={(id, muted) => mutes.push([id, muted])} />,
  ));
  render(tabs);
  return { render, moves, mutes, dispose: fixture.dispose };
}

const row = (id: string) => button(`Page ${id}${document.querySelector(`[aria-label="Page ${id} (pinned)"]`) ? ' (pinned)' : ''}`).closest('.browser-rail__row') as HTMLElement;

function drag(type: string, target: Element, half: 'top' | 'bottom' = 'top', data = new DataTransfer()) {
  const rect = target.getBoundingClientRect();
  target.dispatchEvent(new DragEvent(type, {
    bubbles: true, cancelable: true, dataTransfer: data, clientX: rect.left + 8, clientY: half === 'top' ? rect.top + 2 : rect.bottom - 2,
  }));
  return data;
}

async function dragPages() {
  const rail = mount([page('a', true), page('b'), page('c')]);
  try {
    const data = drag('dragstart', row('c'));
    await settle();
    drag('dragover', row('a'), 'top', data);
    await until(() => row('a').classList.contains('is-drop-before'), 'A line marks where the page lands');
    drag('drop', row('a'), 'top', data);
    await settle();
    assert(JSON.stringify(rail.moves) === JSON.stringify([['c', 'a', true]]), 'Dropping on a pinned page pins the dragged page before it');
    assert(document.querySelector('.is-drop-before') === null, 'The line goes once the page is dropped');

    drag('dragstart', row('b'), 'top', data);
    await settle();
    drag('dragover', row('c'), 'bottom', data);
    await until(() => element('[aria-label="Open pages"]').classList.contains('is-drop-end'), 'The lower half of the last page marks the group end');
    drag('drop', row('c'), 'bottom', data);
    await settle();
    assert(JSON.stringify(rail.moves[1]) === JSON.stringify(['b', null, false]), 'Dropping below the last open page moves it to the end');
  }
  finally { rail.dispose(); }
}

async function pinByDragging() {
  const rail = mount([page('a'), page('b')]);
  try {
    assert(document.querySelector('.browser-rail__pin-zone') === null, 'No pin area shows until a page is dragged');
    const data = drag('dragstart', row('b'));
    await until(() => document.querySelector('.browser-rail__pin-zone') !== null, 'Dragging with no pinned pages offers a place to pin');
    drag('dragover', element('.browser-rail__pin-zone'), 'top', data);
    drag('drop', element('.browser-rail__pin-zone'), 'top', data);
    await settle();
    assert(JSON.stringify(rail.moves) === JSON.stringify([['b', null, true]]), 'Dropping there pins the page');
    assert(document.querySelector('.browser-rail__pin-zone') === null, 'The pin area goes after the drop');
  }
  finally { rail.dispose(); }
}

async function moveWithKeys() {
  const rail = mount([page('a'), page('b'), page('c')]);
  try {
    const keyDown = (id: string, key: string) => button(`Page ${id}`).dispatchEvent(new KeyboardEvent('keydown', { key, altKey: true, bubbles: true, cancelable: true }));
    keyDown('a', 'ArrowDown');
    keyDown('c', 'ArrowUp');
    keyDown('a', 'ArrowUp');
    keyDown('c', 'ArrowDown');
    await settle();
    assert(JSON.stringify(rail.moves) === JSON.stringify([['a', 'c', false], ['c', 'b', false]]), '⌥↓ and ⌥↑ move a page one place, and stop at the ends');
  }
  finally { rail.dispose(); }
}

async function soundMark() {
  const rail = mount([page('a'), page('b', false, { audible: true })]);
  try {
    assert(document.querySelector('[aria-label="Mute Page a"]') === null, 'A quiet page has no speaker');
    const mute = button('Mute Page b');
    assert(getComputedStyle(mute).opacity === '1', 'The speaker shows without hovering');
    mute.click();
    rail.render([page('a'), page('b', false, { audible: true, muted: true })]);
    await settle();
    assert(button('Unmute Page b').getAttribute('aria-pressed') === 'true', 'A muted page offers Unmute');
    assert(JSON.stringify(rail.mutes) === JSON.stringify([['b', true]]), 'Clicking the speaker mutes that page');
  }
  finally { rail.dispose(); }
}

export const run = () => runScenarios([
  ['Dragging a page moves it within and between the pinned and open groups', dragPages],
  ['With nothing pinned, dragging offers a place to pin', pinByDragging],
  ['⌥↑ and ⌥↓ move a page with the keyboard', moveWithKeys],
  ['A page playing sound shows a speaker that mutes it', soundMark],
]);
