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
import type { CSSProperties } from 'react';
import { WindowBar } from '../AppSidebar';
import BrowserRail from '../BrowserRail';
import { BrowserSpacesCard } from '../settings/BrowserSpacesCard';
import { DefaultBrowserCard } from '../settings/DefaultBrowserCard';
import { PasswordsPage } from '../settings/PasswordsPages';
import type { Bridge, BrowserSpace, InAppBrowserState, InAppBrowserTab } from '../types';
import { assert, button, changeInput, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';
import '../css/assistant.css';

const WORK: BrowserSpace = { id: 'default', name: 'Work' };
const PERSONAL: BrowserSpace = { id: 'personal', name: 'Personal' };

function page(id: string, pinned = false, sound: Partial<Pick<InAppBrowserTab, 'audible' | 'muted' | 'spaceId'>> = {}): InAppBrowserTab {
  return {
    id, url: `https://example.com/${id}`, title: `Page ${id}`, name: null, favicon: null, pinned,
    canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false, spaceId: 'default', history: false, zoom: 1, ...sound,
  };
}

function mount(tabs: InAppBrowserTab[], spaces = [WORK], activeTabId: string | null = null) {
  const fixture = createFixtureRoot();
  const moves: [string, string | null, boolean][] = [];
  const mutes: [string, boolean][] = [];
  const newPages: (string | undefined)[] = [];
  const render = (next: InAppBrowserTab[]) => flushSync(() => fixture.root.render(
    <BrowserRail state={{ tabs: next, activeTabId, spaces, linksSpace: null }} expanded error={null} onToggle={() => {}} places={null} tools={null}
      onNewPage={space => newPages.push(space)}
      onSelect={() => {}} onClose={() => {}} onRename={() => {}}
      onMove={(id, before, pinned) => moves.push([id, before, pinned])} onMute={(id, muted) => mutes.push([id, muted])} />,
  ));
  render(tabs);
  return { render, moves, mutes, newPages, dispose: fixture.dispose };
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

async function spacesInRail() {
  const rail = mount([page('a'), page('b', false, { spaceId: 'personal' }), page('c', true, { spaceId: 'personal' })], [WORK, PERSONAL]);
  try {
    const personal = element('[aria-label="Personal space"]');
    assert(element('[aria-label="Work space"]').textContent?.includes('Page a') === true, 'Work lists its own pages');
    assert(element('[aria-label="Personal: Pinned pages"]', personal) !== null && element('[aria-label="Personal: Open pages"]', personal) !== null,
      'Each space keeps its pinned and open groups');
    assert(element('.space-tile', personal).textContent === 'P', 'A space shows its letter');
    assert(getComputedStyle(element('.space-tile', personal)).color !== getComputedStyle(element('[aria-label="Work space"] .space-tile')).color,
      'Spaces have their own tint');
    button('New page in Personal').click();
    button('Open a new web page').click();
    assert(JSON.stringify(rail.newPages) === JSON.stringify(['personal', null]), 'A space opens a page in itself; the column button leaves the choice to the app');
    const data = drag('dragstart', row('a'));
    await settle();
    drag('dragover', row('b'), 'top', data);
    drag('drop', row('b'), 'top', data);
    await settle();
    assert(rail.moves.length === 0 && document.querySelector('.is-drop-before') === null, 'A page never drops into another space');
  }
  finally { rail.dispose(); }
}

async function spacesSettings() {
  const fixture = createFixtureRoot();
  const calls: string[] = [];
  let state: InAppBrowserState = { tabs: [page('a'), page('b', false, { spaceId: 'personal' })], activeTabId: null, spaces: [WORK], linksSpace: null };
  let push: (next: InAppBrowserState) => void = () => {};
  const update = (next: InAppBrowserState) => { state = next; push(next); };
  window.bridge = {
    getInAppBrowserState: async () => state,
    onInAppBrowserState: listener => { push = listener; return () => { push = () => {}; }; },
    addBrowserSpace: async name => { calls.push(`add ${name}`); update({ ...state, spaces: [WORK, { ...PERSONAL, name }] }); },
    renameBrowserSpace: async (id, name) => { calls.push(`rename ${id} ${name}`); },
    removeBrowserSpace: async id => { calls.push(`remove ${id}`); update({ ...state, spaces: [WORK] }); },
    setBrowserLinksSpace: async id => { calls.push(`links ${id}`); update({ ...state, linksSpace: id }); },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<BrowserSpacesCard />));
  try {
    await until(() => document.querySelector('[aria-label="Rename Work"]') !== null, 'The card lists the spaces');
    assert(document.querySelector('[aria-label="Delete Work"]') === null, 'The only space can not be deleted');
    button('Add a space').click();
    await until(() => document.querySelector('#browser-space-name') !== null, 'Add a space asks for a name');
    assert(button('Add space').disabled, 'A space needs a name');
    changeInput(element<HTMLInputElement>('#browser-space-name'), 'Personal');
    await settle();
    button('Add space').click();
    await until(() => document.querySelector('[aria-label="Delete Personal"]') !== null, 'The new space is listed and can be deleted');
    assert(element('.setw-row', element('[aria-label="Delete Personal"]').closest('.setw-card') ?? document).textContent?.includes('1 page') === true,
      'Each space counts its pages');
    button('Links open in').click();
    await settle();
    [...document.querySelectorAll<HTMLButtonElement>('[role="option"]')].find(option => option.textContent?.includes('Personal'))?.click();
    await until(() => button('Links open in').textContent?.includes('Personal') === true, 'Links can open in a chosen space');
    button('Delete Personal').click();
    await until(() => document.querySelector('.setw-dialog') !== null, 'Deleting asks first');
    assert(element('.setw-dialog').textContent?.includes('signed out of every site in it') === true, 'The dialog says the space signs out');
    button('Delete space').click();
    await until(() => document.querySelector('[aria-label="Delete Personal"]') === null, 'The deleted space leaves the card');
    assert(calls.join() === 'add Personal,links personal,remove personal', `Settings changes go through the browser: ${calls.join()}`);
  }
  finally { fixture.dispose(); }
}

async function defaultBrowser() {
  const fixture = createFixtureRoot();
  let state = { isDefault: false, canSet: true };
  let asked = 0;
  window.bridge = {
    getDefaultBrowser: async () => state,
    makeDefaultBrowser: async () => { asked++; state = { ...state, isDefault: true }; },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<DefaultBrowserCard />));
  try {
    await until(() => document.querySelector('.setw-row') !== null, 'The default browser row shows');
    button('Make Shifting the default').click();
    await until(() => document.body.textContent?.includes('Shifting is your default browser') === true, 'The row shows the new default');
    assert(asked === 1, 'The button asks macOS once');
  }
  finally { fixture.dispose(); }
  const dev = createFixtureRoot();
  window.bridge = { getDefaultBrowser: async () => ({ isDefault: false, canSet: false }) } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => dev.root.render(<DefaultBrowserCard />));
  try {
    await until(() => document.querySelector('.setw-row') !== null, 'The row shows in a development build');
    assert(button('Make Shifting the default').disabled && document.body.textContent?.includes('Works in the installed Shifting app') === true,
      'A development build can not become the default');
  }
  finally { dev.dispose(); }
}

async function passwordsSettings() {
  const fixture = createFixtureRoot();
  const calls: string[] = [];
  let saved = {
    logins: [{ id: 'l1', origin: 'https://wiki.example.com', username: 'dev@example.com', savedAt: '2026-11-30T10:00:00Z', usedAt: null },
      { id: 'l2', origin: 'https://sso.example.com', username: 'admin@example.com', savedAt: '2026-10-12T10:00:00Z', usedAt: null }],
    never: ['https://intranet.example.com'], offers: true,
  };
  window.bridge = {
    listPasswords: async () => saved,
    revealPassword: async id => { calls.push(`reveal ${id}`); return 'hunter2'; },
    copyPassword: async id => { calls.push(`copy ${id}`); },
    editPassword: async (id, username, password) => { calls.push(`edit ${id} ${username} ${password}`); },
    removePassword: async id => { calls.push(`remove ${id}`); saved = { ...saved, logins: saved.logins.filter(login => login.id !== id) }; },
    removeNeverSite: async origin => { calls.push(`never ${origin}`); saved = { ...saved, never: [] }; },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<PasswordsPage />));
  try {
    await until(() => document.querySelectorAll('.setw-row').length === 3, 'The page lists sign-ins and sites never saved');
    button('Show the password for wiki.example.com').click();
    await until(() => document.body.textContent?.includes('hunter2') === true, 'Show reveals the password after Touch ID');
    button('Hide the password for wiki.example.com').click();
    await until(() => !document.body.textContent?.includes('hunter2'), 'Hide covers it again');
    button('Copy the password for sso.example.com').click();
    changeInput(element<HTMLInputElement>('[aria-label="Search passwords"]'), 'ADMIN');
    await until(() => document.querySelectorAll('.setw-card')[0].querySelectorAll('.setw-row').length === 1, 'Search matches names');
    button('Delete the sign-in for sso.example.com').click();
    await until(() => document.querySelector('.setw-dialog') !== null, 'Delete asks first');
    button('Delete').click();
    await until(() => calls.includes('remove l2'), 'Delete removes the sign-in');
    button('Remove').click();
    await until(() => calls.includes('never https://intranet.example.com'), 'A site can be offered again');
    assert(calls.slice(0, 2).join() === 'reveal l1,copy l2', `Show and copy go through main: ${calls.join()}`);
  }
  finally { fixture.dispose(); }
}

async function foldSpaces() {
  window.localStorage.removeItem('shifting.web-spaces-folded');
  const rail = mount([page('a'), page('b', false, { spaceId: 'personal' }), page('c', false, { spaceId: 'personal' })], [WORK, PERSONAL], 'c');
  try {
    const fold = () => element<HTMLButtonElement>('[aria-label="Personal space"] .browser-rail__space-fold');
    const personal = () => element('[aria-label="Personal space"]').textContent ?? '';
    assert(fold().getAttribute('aria-expanded') === 'true' && element('.browser-rail__space-count', fold()).textContent === '2', 'An open space counts its pages');
    fold().click();
    await settle();
    assert(fold().getAttribute('aria-expanded') === 'false' && !personal().includes('Page b') && personal().includes('Page c'),
      'A folded space hides its pages but the one in front');
    assert(window.localStorage.getItem('shifting.web-spaces-folded') === '["personal"]', 'The fold is remembered');
    assert(element('[aria-label="Work space"]').textContent?.includes('Page a') === true, 'Other spaces stay open');
    fold().click();
    await settle();
    assert(personal().includes('Page b') && window.localStorage.getItem('shifting.web-spaces-folded') === '[]', 'Opening it again shows every page');
  }
  finally { rail.dispose(); }
}

async function windowRow() {
  const fixture = createFixtureRoot();
  const calls: string[] = [];
  window.bridge = {
    controlWindow: async action => { calls.push(action); },
    listRunningTasks: async () => [],
  } satisfies Partial<Bridge> as unknown as Bridge;
  // As App lays it out; App adds is-banded for a folded column with the list hidden.
  const render = (expanded: boolean, hidden: boolean) => flushSync(() => fixture.root.render(
    <div className={`browser-workspace${hidden && !expanded ? ' is-banded' : ''}`}
      style={{ '--browser-rail-width': expanded ? '220px' : '52px', '--work-list-width': hidden ? '0px' : '320px' } as CSSProperties}>
      <BrowserRail state={{ tabs: [], activeTabId: null, spaces: [WORK], linksSpace: null }} expanded={expanded} error={null} onToggle={() => {}}
        places={null} tools={null} onNewPage={() => {}} onSelect={() => {}} onClose={() => {}} onRename={() => {}} onMove={() => {}} onMute={() => {}} />
      <div className="app-surfaces"><div className="app-shell">
        {!hidden && <aside className="app-sidebar" style={{ width: 320, flexBasis: 320 }}><div className="app-sidebar__traffic" /></aside>}
        <main className="app-content"><button type="button">Page action</button></main>
      </div></div>
      <div className="assistant-panel is-docked"><button type="button">Dock tab</button></div>
      <WindowBar workListHidden={hidden} onToggleWorkList={() => calls.push('toggle')} canGoBack canGoForward={false} onBack={() => {}} onForward={() => {}} />
    </div>,
  ));
  const names = ['Close', 'Minimize', 'Toggle fullscreen', 'Back', 'Forward'];
  const spots = () => [...names.map(name => button(name)), element('.window-bar .work-toggle')].map(control => {
    const rect = control.getBoundingClientRect();
    assert(control.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)), `${control.getAttribute('aria-label')} is on top`);
    return `${Math.round(rect.x)},${Math.round(rect.y)}`;
  }).join(' ');
  try {
    let first: string | null = null;
    for (const [expanded, hidden] of [[false, false], [false, true], [true, false], [true, true]]) {
      render(expanded, hidden);
      const state = `${expanded ? 'Opened' : 'Folded'} column, list ${hidden ? 'hidden' : 'shown'}`;
      first ??= spots();
      assert(spots() === first, `${state}: the row's buttons stay where they were: ${spots()} vs ${first}`);
      const page = element('.app-content').getBoundingClientRect();
      const row = element('.window-bar').getBoundingClientRect();
      assert(hidden && !expanded ? page.top >= row.bottom : page.top === 0 && button('Forward').getBoundingClientRect().right <= page.left,
        `${state}: the row never covers the page (page ${page.left},${page.top}; row ends ${row.right},${row.bottom})`);
      assert(button(expanded ? 'Hide names' : 'Show names').getBoundingClientRect().top >= 40, `${state}: the column starts under the row`);
      const dock = button('Dock tab').getBoundingClientRect();
      assert(button('Dock tab').contains(document.elementFromPoint(dock.x + dock.width / 2, dock.y + dock.height / 2)) && dock.top === page.top,
        `${state}: the Home dock is not covered and lines up with the page (dock ${dock.top}, page ${page.top})`);
      if (hidden && !expanded) assert(element('.browser-rail').getBoundingClientRect().top >= row.bottom, `${state}: the column starts under the band, so the row sits on one colour`);
      const colors = [...element('[aria-label="Window controls"]').querySelectorAll('button')].map(light => getComputedStyle(light).backgroundColor);
      assert(colors.join() === 'rgb(255, 95, 87),rgb(254, 188, 46),rgb(40, 200, 64)', `${state}: red, yellow and green: ${colors.join(' ')}`);
    }
    button('Minimize').click();
    element('.window-bar .work-toggle').click();
    assert(calls.join() === 'minimize,toggle', `The row's buttons reach main and the list: ${calls.join()}`);
  }
  finally { fixture.dispose(); }
}

export const run = () => runScenarios([
  ['The window row keeps its buttons in one place in every column and list state, and never covers the page', windowRow],
  ['A space folds to one line, keeps the page in front and remembers the fold', foldSpaces],
  ['Settings lists saved passwords, shows and copies them through main, deletes one and forgets a never-saved site', passwordsSettings],
  ['Settings makes Shifting the default browser, only in the installed app', defaultBrowser],
  ['With two spaces, the rail groups pages by space and keeps a page in its space', spacesInRail],
  ['Settings adds, picks and deletes sign-in spaces', spacesSettings],
  ['Dragging a page moves it within and between the pinned and open groups', dragPages],
  ['With nothing pinned, dragging offers a place to pin', pinByDragging],
  ['⌥↑ and ⌥↓ move a page with the keyboard', moveWithKeys],
  ['A page playing sound shows a speaker that mutes it', soundMark],
]);
