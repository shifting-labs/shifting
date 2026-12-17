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
import { useState, type CSSProperties } from 'react';
import { WindowBar } from '../AppSidebar';
import BrowserRail from '../BrowserRail';
import type { BrowserGroup } from '../BrowserGroup';
import { RailPlaces } from '../RailPlaces';
import { ClientHostContext } from '../clientWindow';
import { BrowserSpacesCard } from '../settings/BrowserSpacesCard';
import SlackPagesSettings from '../settings/SlackPagesSettings';
import { DefaultBrowserCard } from '../settings/DefaultBrowserCard';
import { PasswordsCard, PasswordsPage } from '../settings/PasswordsPages';
import { UpdateAction } from '../updates/UpdateButton';
import type { AppUpdateState } from '../updates/contracts';
import type { Bridge, BrowserPasswordImport, BrowserSpace, InAppBrowserState, InAppBrowserTab, SlackGroupWorkspaceDto } from '../types';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { assert, button, changeInput, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';
import '../css/assistant.css';
import '../css/settings-window.css';

const WORK: BrowserSpace = { id: 'default', name: 'Work' };
const PERSONAL: BrowserSpace = { id: 'personal', name: 'Personal' };
/** No groups, for the scenarios about pages and spaces. */
const NO_GROUPS = { groups: [], onOpenGroup: () => {}, onGroupBeside: () => {}, onGroupError: () => {}, onMoveToGroup: () => {}, onPageMenu: () => {} };

function page(id: string, pinned = false, sound: Partial<Pick<InAppBrowserTab, 'audible' | 'muted' | 'spaceId' | 'asleep' | 'private'>> = {}): InAppBrowserTab {
  return {
    id, url: `https://example.com/${id}`, title: `Page ${id}`, name: null, favicon: null, pinned,
    canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false, spaceId: 'default', type: 'plain', history: false, zoom: 1, ...sound,
  };
}

function mount(tabs: InAppBrowserTab[], spaces = [WORK], activeTabId: string | null = null) {
  const fixture = createFixtureRoot();
  const moves: [string, string | null, boolean][] = [];
  const mutes: [string, boolean][] = [];
  const newPages: (string | undefined)[] = [];
  let closedPrivate = 0;
  const render = (next: InAppBrowserTab[]) => flushSync(() => fixture.root.render(
    <BrowserRail {...NO_GROUPS} state={{ tabs: next, activeTabId, spaces, linksSpace: null }} peek onPeek={() => {}} error={null} places={null} tools={null}
      onClosePrivate={() => { closedPrivate++; }} onNewPage={space => newPages.push(space)}
      onSelect={() => {}} onClose={() => {}} onRename={() => {}}
      onMove={(id, before, pinned) => moves.push([id, before, pinned])} onMute={(id, muted) => mutes.push([id, muted])} />,
  ));
  render(tabs);
  return { render, moves, mutes, newPages, closedPrivate: () => closedPrivate, dispose: fixture.dispose };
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

async function sleepingPage() {
  const rail = mount([page('a'), page('b', false, { asleep: true })]);
  try {
    const sleeping = button('Page b, sleeping');
    const opacity = (row: Element, part: string) => getComputedStyle(row.querySelector(part) as Element).opacity;
    assert(opacity(sleeping, '.browser-rail__icon') === '1' && opacity(sleeping, '.browser-rail__label') === '0.5', 'A sleeping page fades its name, not its icon');
    assert(opacity(button('Page a'), '.browser-rail__label') === '1', 'An awake page is not');
    assert(sleeping.title.split('\n')[1].endsWith('sleeping'), 'Its tooltip says it is sleeping');
    rail.render([page('a'), page('b')]);
    await settle();
    assert(opacity(button('Page b'), '.browser-rail__icon') === '1', 'Picking it wakes it, and the fade goes');
  }
  finally { rail.dispose(); }
}

async function pageIconMenu() {
  const fixture = createFixtureRoot();
  const selected: string[] = [];
  const closed: string[] = [];
  const menus: string[] = [];
  const tabs = [page('pin', true), page('other', true), page('a', false, { asleep: true }), page('b', false, { private: true })];
  const render = (peek: boolean) => flushSync(() => fixture.root.render(
    <div className="browser-workspace" style={{ '--browser-rail-width': '40px' } as CSSProperties}>
      <BrowserRail {...NO_GROUPS} state={{ tabs, activeTabId: 'pin', spaces: [WORK], linksSpace: null }} peek={peek} onPeek={() => {}} error={null}
        places={null} tools={null} onClosePrivate={() => {}} onNewPage={() => {}} onSelect={id => selected.push(id)} onPageMenu={id => menus.push(id)} onClose={id => closed.push(id)}
        onRename={() => {}} onMove={() => {}} onMute={() => {}} />
    </div>,
  ));
  try {
    render(false);
    const icon = button('Page a, sleeping');
    assert(document.querySelector('.browser-rail__close') === null, 'Folded icons have no separate close button');
    const rightClick = (target: Element) => {
      const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true, button: 2 });
      target.dispatchEvent(event);
      assert(event.defaultPrevented, 'The page menu replaces the default context menu');
    };
    rightClick(element('.browser-rail__icon', icon));
    rightClick(button('Page other (pinned)'));
    assert(menus.join() === 'a,other' && !selected.length && !closed.length, 'Right-click targets sleeping and pinned pages without opening or closing them');
    icon.click();
    assert(selected.join() === 'a', 'A left click still selects the page');
    render(true);
    rightClick(element('.browser-rail__label', button('Page b')));
    assert(menus.join() === 'a,other,b', 'Right-click on the expanded name opens the same menu');
    button('Close Page a').click();
    button('Close Page b').click();
    assert(row('other').querySelector('.browser-rail__close') === null, 'A hidden pin cannot be minimized again');
    button('Minimize Page pin').click();
    assert(closed.join() === 'a,b,pin' && selected.join() === 'a', 'The expanded rows keep their Close and Minimize buttons');
  }
  finally { fixture.dispose(); }
}

async function privateGroup() {
  const rail = mount([page('a'), page('b', false, { private: true }), page('c', false, { private: true })]);
  try {
    const group = element('[role="group"][aria-label="Private pages"]');
    const names = [...group.querySelectorAll('.browser-rail__label')].map(label => label.textContent);
    assert(JSON.stringify(names) === '["Page b","Page c"]', `Private pages sit in their own group: ${JSON.stringify(names)}`);
    const open = element('[role="group"][aria-label="Open pages"]');
    assert(!open.textContent?.includes('Page b') && Boolean(open.compareDocumentPosition(group) & Node.DOCUMENT_POSITION_FOLLOWING), 'The group comes after the open pages');
    assert(element('.browser-rail__private .browser-rail__space-count').textContent === '2', 'Its header counts them');
    assert(!row('b').draggable && row('a').draggable, 'A private page can\'t be dragged into another group');
    assert(button('Page b').title.split('\n')[1].startsWith('Private'), 'Its tooltip says it is private');
    button('Close all private pages').click();
    assert(rail.closedPrivate() === 1, 'Close all asks main to close them');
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
    never: ['https://intranet.example.com'], trusted: [] as string[], offers: true,
  };
  window.bridge = {
    listPasswords: async () => saved,
    revealPassword: async id => {
      calls.push(`reveal ${id}`);
      return calls.filter(call => call.startsWith('reveal')).length === 1 ? null : { password: 'hunter2', allowedUntil: Date.now() + 60_000 };
    },
    copyPassword: async id => { calls.push(`copy ${id}`); return { allowedUntil: Date.now() + 60_000 }; },
    lockPasswords: async () => { calls.push('lock'); },
    editPassword: async (id, username, password) => { calls.push(`edit ${id} ${username} ${password}`); },
    removePassword: async id => { calls.push(`remove ${id}`); saved = { ...saved, logins: saved.logins.filter(login => login.id !== id) }; },
    removeNeverSite: async origin => { calls.push(`never ${origin}`); saved = { ...saved, never: [] }; },
    getPasswordCheckUp: async () => ({ marks: {}, leaksCheckedAt: null }),
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<PasswordsPage />));
  try {
    await until(() => document.querySelectorAll('.setw-row').length === 4, 'The page has a check-up, and lists sign-ins and sites never saved');
    assert(document.querySelector('.setw-chip') === null, 'A check-up with nothing found shows no counts');
    assert(document.body.textContent?.includes('asks for Touch ID or your Mac password') === true, 'The page says what showing asks for');
    button('Show the password for wiki.example.com').click();
    await until(() => calls.includes('reveal l1'), 'Show asks main');
    await settle();
    assert(!document.body.textContent?.includes('hunter2') && document.querySelector('.setw-error') === null, 'A cancel in macOS\'s box shows nothing and says nothing');
    button('Show the password for wiki.example.com').click();
    await until(() => document.body.textContent?.includes('hunter2') === true, 'Show reveals the password once macOS allows it');
    assert(document.body.textContent?.includes('Allowed: showing and copying won’t ask again for 1 minute.') === true, 'The page says it won\'t ask again for a minute');
    button('Hide the password for wiki.example.com').click();
    await until(() => !document.body.textContent?.includes('hunter2'), 'Hide covers it again');
    button('Copy the password for sso.example.com').click();
    await until(() => document.body.textContent?.includes('Password for sso.example.com copied') === true, 'Copy says it copied');
    button('Show the password for wiki.example.com').click();
    await until(() => document.body.textContent?.includes('hunter2') === true, 'Shown again');
    button('Lock now').click();
    await until(() => calls.includes('lock') && !document.body.textContent?.includes('hunter2') && document.body.textContent?.includes('asks for Touch ID or your Mac password') === true,
      'Lock now hides passwords and asks again next time');
    changeInput(element<HTMLInputElement>('[aria-label="Search passwords"]'), 'ADMIN');
    await until(() => document.querySelectorAll('.setw-card')[1].querySelectorAll('.setw-row').length === 1, 'Search matches names');
    button('Delete the sign-in for sso.example.com').click();
    await until(() => document.querySelector('.setw-dialog') !== null, 'Delete asks first');
    button('Delete').click();
    await until(() => calls.includes('remove l2'), 'Delete removes the sign-in');
    button('Remove').click();
    await until(() => calls.includes('never https://intranet.example.com'), 'A site can be offered again');
    assert(calls.slice(0, 4).join() === 'reveal l1,reveal l1,copy l2,reveal l1', `Show and copy go through main: ${calls.join()}`);
  }
  finally { fixture.dispose(); }
}

async function passwordCheckUp() {
  const fixture = createFixtureRoot();
  const calls: string[] = [];
  const saved = {
    logins: [{ id: 'l1', origin: 'https://wiki.example.com', username: 'dev', savedAt: '2026-11-30T10:00:00Z', usedAt: null },
      { id: 'l2', origin: 'https://sso.example.com', username: 'dev', savedAt: '2026-10-12T10:00:00Z', usedAt: null },
      { id: 'l3', origin: 'https://jira.example.com', username: 'dev', savedAt: '2026-10-12T10:00:00Z', usedAt: null }],
    never: [], trusted: ['https://github-login.example'], offers: true,
  };
  const marks = { l1: { reusedOn: 2, weak: false, leaked: false }, l2: { reusedOn: 2, weak: false, leaked: false }, l3: { reusedOn: 0, weak: true, leaked: false } };
  window.bridge = {
    listPasswords: async () => saved,
    getPasswordCheckUp: async () => ({ marks, leaksCheckedAt: null }),
    checkPasswordLeaks: async () => { calls.push('check leaks'); return { marks: { ...marks, l3: { ...marks.l3, leaked: true } }, leaksCheckedAt: '2026-12-10T10:00:00Z' }; },
    openInAppBrowser: async url => { calls.push(`open ${url}`); },
    removeTrustedSite: async origin => { calls.push(`untrust ${origin}`); },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<PasswordsPage />));
  const chips = () => [...document.querySelectorAll('.setw-chip')].map(chip => chip.textContent);
  const rows = () => [...document.querySelectorAll('.setw-card')[1].querySelectorAll('.setw-row')].map(row => row.textContent ?? '');
  try {
    await until(() => chips().join() === 'Reused 2,Weak 1', 'The check-up counts reused and weak passwords, hiding zeros');
    assert(rows()[0].includes('dev · Same password on 2 sites'), `A reused password says on how many sites: ${rows()[0]}`);
    assert(document.querySelectorAll('[aria-label^="Change the password on"]').length === 3, 'Each marked sign-in can be changed');
    const wide = [...document.querySelectorAll<HTMLElement>('.setw-row')].filter(row => row.scrollWidth > row.clientWidth + 1).map(row => row.textContent);
    assert(wide.length === 0, `Rows fit without sideways scroll: ${wide.join(' / ')}`);
    button('Weak 1').click();
    await until(() => rows().length === 1 && rows()[0].includes('jira.example.com'), 'A count shows just those sign-ins');
    button('Change the password on jira.example.com').click();
    await until(() => calls.includes('open https://jira.example.com/.well-known/change-password'), 'Change opens the site\'s change-password page');
    button('Weak 1').click();
    await until(() => rows().length === 3, 'Clicking the count again shows every sign-in');
    assert(document.body.textContent?.includes('first 5 characters of each password\'s hash') === true, 'The check says what it sends before it runs');
    button('Check for leaks').click();
    await until(() => chips().join() === 'Reused 2,Weak 1,Leaked 1' && document.body.textContent?.includes('Last checked for leaks') === true,
      'Checking for leaks adds the leaked count and when it ran');
    assert(rows().some(row => row.includes('Weak · Leaked')), 'A leaked password says so on its row');
    assert(document.body.textContent?.includes('Allowed a password from another site') === true, 'Sites allowed by the warning are listed');
    button('Remove').click();
    await until(() => calls.includes('untrust https://github-login.example'), 'An allowed site can be removed');
  }
  finally { fixture.dispose(); }
}

async function passwordImport() {
  const fixture = createFixtureRoot();
  const calls: string[] = [];
  const pending: { answer: { resolve: (value: BrowserPasswordImport) => void; reject: (error: Error) => void } | null } = { answer: null };
  const listing: { release: (() => void) | null; held: boolean } = { release: null, held: true };
  window.bridge = {
    listPasswords: async () => { calls.push('list'); return { logins: [], never: [], trusted: [], offers: true }; },
    getPasswordCheckUp: async () => ({ marks: {}, leaksCheckedAt: null }),
    setOfferPasswords: async () => {},
    listPasswordSources: async () => {
      if (listing.held) await new Promise<void>(resolve => { listing.release = resolve; });
      return [{ id: 'chrome/Default', name: 'Chrome · Work', account: true }, { id: 'arc/Default', name: 'Arc', account: false }];
    },
    importBrowserPasswords: id => { calls.push(`read ${id}`); return new Promise((resolve, reject) => { pending.answer = { resolve, reject }; }); },
    importPasswords: async () => { calls.push('file'); return { added: 87, skipped: 4, file: 'Passwords.csv' }; },
    trashImportedFile: async () => { calls.push('trash'); },
    openApplePasswords: async () => { calls.push('open passwords'); },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<PasswordsCard />));
  const title = () => document.querySelector('.setw-dialog-head')?.textContent ?? '';
  const waiting = () => [...document.querySelectorAll<HTMLButtonElement>('.setw-dialog-foot button')].some(each => each.textContent === 'Waiting for macOS…' && each.disabled);
  const radio = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('[role="radio"]')].find(each => each.querySelector('.pwimp-text > span')?.textContent === name);
  const start = async (name: string) => {
    button('Import from…').click();
    await until(() => radio(name) !== undefined, `${name} is offered`);
    radio(name)?.click();
    await until(() => radio(name)?.getAttribute('aria-checked') === 'true', `${name} is chosen`);
    button('Continue').click();
  };
  try {
    await until(() => document.body.textContent?.includes('From Chrome, Edge, Brave, Arc, Vivaldi or Safari, or a CSV file') === true, 'The row names where passwords come from');
    button('Import from…').click();
    await until(() => document.querySelector('.pwimp-group[role="status"]')?.textContent === 'Looking for browsers on this Mac…' && listing.release !== null,
      'While it looks, the dialog says so');
    listing.held = false;
    listing.release?.();
    await until(() => radio('Arc') !== undefined, 'The dialog lists the browsers on this Mac');
    assert(document.querySelector('.pwimp-group[role="status"]') === null, 'The looking line gives way to the browsers');
    assert(radio('Chrome · Work')?.textContent?.includes('Saved on this Mac and in your Google account') === true && radio('Arc')?.textContent?.includes('Saved on this Mac') === true,
      'Each profile says where its passwords are saved');
    assert(button('Continue').disabled, 'Continue waits for a choice');
    button('Cancel').click();
    await until(() => document.querySelector('.setw-dialog') === null, 'Cancel closes the dialog');

    await start('Chrome · Work');
    await until(() => title() === 'Import from Chrome · Work', 'A browser first shows what macOS will ask');
    assert(document.body.textContent?.includes('“Chrome Safe Storage”') === true, 'It names the key macOS asks about');
    button('Continue').click();
    await until(() => waiting() && calls.includes('read chrome/Default'), 'The import waits for macOS');
    pending.answer?.reject(new Error('macOS didn\'t let Shifting use Chrome\'s key, so nothing was imported.'));
    await until(() => title() === 'Chrome’s passwords weren’t read', 'A Deny says nothing was read');
    assert(document.body.textContent?.includes('macOS didn\'t let Shifting use Chrome\'s key') === true, 'It says why');
    button('Try again').click();
    await until(() => title() === 'Import from Chrome · Work', 'Try again goes back to the step before macOS asks');
    button('Continue').click();
    await until(() => calls.filter(call => call === 'read chrome/Default').length === 2 && waiting(), 'It asks again');
    pending.answer?.resolve({ name: 'Chrome · Work', added: 211, already: 9, notHttps: 3, unreadable: 3 });
    await until(() => document.body.textContent?.includes('211 added from Chrome · Work') === true, 'The result counts what came in');
    const lines = [...document.querySelectorAll('.pwimp-line')].map(line => line.textContent ?? '');
    assert(lines.length === 3 && lines[0].startsWith('9 already in Shifting') && lines[1].startsWith('3 not on https') && lines[2].startsWith('3 passwords couldn’t be read'),
      `And what didn't: ${lines.join(' | ')}`);
    button('Done').click();
    await until(() => document.querySelector('.setw-dialog') === null && calls.filter(call => call === 'list').length >= 2, 'Done closes, and the count reads again');

    await start('Safari');
    await until(() => title() === 'Import from Safari', 'Safari shows its three steps');
    button('Open Passwords').click();
    await until(() => calls.includes('open passwords'), 'Open Passwords opens the app');
    button('Choose file…').click();
    await until(() => document.body.textContent?.includes('87 added from Passwords.csv') === true, 'The file\'s sign-ins come in');
    assert(document.body.textContent?.includes('Passwords.csv still holds every password in plain text.') === true, 'It warns the file is still there');
    button('Move to Trash').click();
    await until(() => calls.includes('trash') && document.querySelector('.setw-dialog') === null, 'Move to Trash trashes that file and closes');

    await start('A CSV file…');
    await until(() => document.body.textContent?.includes('Keep the file') === true, 'A CSV file opens the picker, then the result');
    button('Keep the file').click();
    await until(() => document.querySelector('.setw-dialog') === null, 'Keep the file closes');
    assert(calls.filter(call => call === 'trash').length === 1, 'Keeping the file trashes nothing');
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
  // As App lays it out; App adds is-banded while the work list is hidden.
  const render = (hidden: boolean, fullScreen = false, inactive = false, floating = false) => flushSync(() => fixture.root.render(
    <div className={`browser-workspace${hidden ? ' is-banded' : ''}${fullScreen ? ' is-full-screen' : ''}${inactive ? ' is-inactive' : ''}`}
      style={{ '--browser-rail-width': '40px', '--work-list-width': hidden ? '0px' : '320px' } as CSSProperties}>
      <BrowserRail {...NO_GROUPS} state={{ tabs: [], activeTabId: null, spaces: [WORK], linksSpace: null }} peek={false} onPeek={() => {}} error={null}
        places={null} tools={null} onClosePrivate={() => {}} onNewPage={() => {}} onSelect={() => {}} onClose={() => {}} onRename={() => {}} onMove={() => {}} onMute={() => {}} />
      <div className="app-surfaces"><div className="app-shell">
        {!hidden && <aside className="app-sidebar" style={{ width: 320, flexBasis: 320 }}><div className="app-sidebar__traffic" /></aside>}
        <main className="app-content"><header className="ws-bar"><button type="button">Page action</button></header></main>
      </div></div>
      <div className="ask-dock"><div className="ask-bar"><div className="ask-bar__island">
        <button type="button" className="ask-bar__field is-resting" aria-label="Ask the Assistant">Ask</button>
      </div></div></div>
      {floating && <div className="inapp-browser-overlay is-zoomed"><button type="button" className="inapp-browser__backdrop" aria-label="Back to Shifting" /></div>}
      <WindowBar fullScreen={fullScreen} folded={hidden} onToggleWorkList={() => calls.push('toggle')} canGoBack canGoForward={false} onBack={() => {}} onForward={() => {}} />
    </div>,
  ));
  const onTop = (control: Element) => {
    const rect = control.getBoundingClientRect();
    assert(control.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)), `${control.getAttribute('aria-label')} is on top`);
    return rect;
  };
  const names = ['Close', 'Minimize', 'Full screen', 'Back', 'Forward'];
  const spots = () => [...names.map(name => button(name)), element('.window-bar .work-toggle')]
    .map(control => { const rect = onTop(control); return `${Math.round(rect.x)},${Math.round(rect.y)}`; }).join(' ');
  try {
    let first: string | null = null;
    for (const hidden of [false, true]) {
      render(hidden);
      const state = `Work list ${hidden ? 'hidden' : 'shown'}`;
      first ??= spots();
      assert(spots() === first, `${state}: the row's buttons stay where they were: ${spots()} vs ${first}`);
      const page = element('.app-content').getBoundingClientRect();
      // The Assistant's bar takes the page bar's right end; only the row could cover its left.
      const action = hidden ? onTop(button('Page action')) : button('Page action').getBoundingClientRect();
      const forward = button('Forward').getBoundingClientRect();
      assert(page.top === 0 && (hidden ? action.left - forward.right === 12 : forward.right <= page.left),
        `${state}: the page starts at the top, and its own bar starts after the row's buttons (action ${action.left}, Forward ends ${forward.right})`);
      if (hidden) assert(Math.abs((action.top + action.bottom) / 2 - (forward.top + forward.bottom) / 2) <= 1, `${state}: the page's bar lines up with the row`);
      const edgeTop = element('.browser-rail').getBoundingClientRect().top + parseFloat(getComputedStyle(element('.browser-rail'), '::after').top);
      assert(element('.browser-rail').getBoundingClientRect().width === 40 && edgeTop === 40,
        `${state}: the column stays 40 px and its edge starts under the row's buttons (${edgeTop})`);
      const railColor = getComputedStyle(element('.browser-rail')).backgroundColor;
      assert((railColor === getComputedStyle(document.body).backgroundColor) === hidden,
        `${state}: the column takes the page's colour only when it is all that is left beside the page (${railColor})`);
      assert(element('.browser-rail__pages').getBoundingClientRect().top >= 40, `${state}: the column starts under the row`);
      const bar = onTop(button('Ask the Assistant'));
      assert(Math.abs((bar.top + bar.bottom) / 2 - (forward.top + forward.bottom) / 2) <= 1,
        `${state}: the Assistant's bar lines up with the row (bar ${bar.top}-${bar.bottom}, Forward ${forward.top}-${forward.bottom})`);
      const colors = [...element('[aria-label="Window controls"]').querySelectorAll('button')].map(light => getComputedStyle(light).backgroundColor);
      assert(colors.join() === 'rgb(255, 95, 87),rgb(254, 188, 46),rgb(40, 200, 64)', `${state}: red, yellow and green: ${colors.join(' ')}`);
    }
    button('Minimize').click();
    element('.window-bar .work-toggle').click();
    assert(calls.join() === 'minimize,toggle', `The row's buttons reach main and the list: ${calls.join()}`);
    render(true, false, false, true);
    const backdrop = button('Back to Shifting');
    assert(document.elementFromPoint(300, 20) === backdrop && /^linear-gradient\(rgba\(0, 0, 0, 0\) 40px,/.test(getComputedStyle(backdrop).backgroundImage),
      `A floating page's backdrop still takes the row's clicks but leaves it light, like the column: ${getComputedStyle(backdrop).backgroundImage}`);
    render(true, false, true);
    assert(getComputedStyle(button('Close')).backgroundColor !== 'rgb(255, 95, 87)', 'A window in the background greys its buttons');
    render(true, true);
    assert(document.querySelector('[aria-label="Window controls"]') === null, 'Full screen has no window buttons, as in macOS');
    const fold = onTop(element('.window-bar .work-toggle'));
    const icon = element('.browser-rail__pages').getBoundingClientRect();
    assert(fold.left === 4 && Math.abs(fold.left + fold.width / 2 - (icon.left + icon.right) / 2) <= 1,
      `Full screen: the work list button lines up with the column (${fold.left})`);
    assert(button('Page action').getBoundingClientRect().left - button('Forward').getBoundingClientRect().right === 12, 'Full screen: the page bar follows the row');
    // Linux's title bar has the window's buttons, so the row draws none and sits as in full screen.
    document.documentElement.classList.add('has-title-bar');
    render(true);
    assert(getComputedStyle(element('[aria-label="Window controls"]')).display === 'none', 'Linux: the title bar has the window buttons, so the row draws none');
    assert(onTop(element('.window-bar .work-toggle')).left === 4, 'Linux: the work list button lines up with the column');
    assert(button('Page action').getBoundingClientRect().left - button('Forward').getBoundingClientRect().right === 12, 'Linux: the page bar follows the row');
  }
  finally {
    document.documentElement.classList.remove('has-title-bar');
    fixture.dispose();
  }
}

async function peekAndTips() {
  const fixture = createFixtureRoot();
  const visits: string[] = [];
  function Host({ update }: { update: AppUpdateState }) {
    const [peek, setPeek] = useState(false);
    return (
      <div className="browser-workspace is-banded" style={{ '--browser-rail-width': '40px', '--work-list-width': '0px' } as CSSProperties}>
        <BrowserRail {...NO_GROUPS} state={{ tabs: [page('a')], activeTabId: null, spaces: [WORK], linksSpace: null }} peek={peek} onPeek={setPeek} error={null}
          places={<RailPlaces current="pulls" onNavigate={place => visits.push(place)} githubConnected jiraConnected={false} googleConnected={false} />}
          tools={<UpdateAction state={update} onClick={() => {}} />} onClosePrivate={() => {}} onNewPage={() => {}} onSelect={() => {}} onClose={() => {}} onRename={() => {}} onMove={() => {}} onMute={() => {}} />
        <div className="app-surfaces"><div className="app-shell">
          <main className="app-content"><header className="ws-bar"><button type="button">Page action</button></header></main>
        </div></div>
      </div>
    );
  }
  flushSync(() => fixture.root.render(<Host update={{ status: 'idle' }} />));
  const over = (target: Element, from: Element = document.body) => target.dispatchEvent(new PointerEvent('pointerover', { bubbles: true, relatedTarget: from }));
  const out = (target: Element, to: Element) => target.dispatchEvent(new PointerEvent('pointerout', { bubbles: true, relatedTarget: to }));
  const rail = () => element('.browser-rail');
  try {
    const home = button('Home');
    over(home);
    await settle();
    const tip = element('.browser-rail__tip');
    assert(tip.textContent?.startsWith('Home') === true && tip.getBoundingClientRect().left > rail().getBoundingClientRect().right,
      `Pointing at an icon shows its name beside the column at once: ${tip.textContent}`);
    assert(!home.hasAttribute('title'), 'The slow native tip does not show as well');
    const tipTop = tip.getBoundingClientRect();
    const homeRect = home.getBoundingClientRect();
    assert(Math.abs((tipTop.top + tipTop.bottom) / 2 - (homeRect.top + homeRect.bottom) / 2) <= 1, 'The name lines up with its icon');
    over(button('Page a'), home);
    await settle();
    assert(element('.browser-rail__tip').textContent === 'Page a', 'A web page shows its name, not its whole tooltip');

    const action = button('Page action').getBoundingClientRect();
    // A real pointer sends out then over; React reads entering from the element being left.
    out(button('Page a'), button('Show names'));
    await until(() => document.querySelector('.browser-rail.is-peek') !== null, 'Pointing at the column\'s foot pops its names out');
    assert(rail().getBoundingClientRect().width === 220 && getComputedStyle(element('.app-sidebar__label', home)).display !== 'none',
      'Popped out, the column shows every name');
    assert(button('Page action').getBoundingClientRect().left === action.left && document.querySelector('.browser-rail__tip') === null,
      'It floats over the page and moves nothing');
    out(rail(), button('Page action'));
    await until(() => document.querySelector('.browser-rail.is-peek') === null, 'Leaving it puts the column back');

    button('Show names').click();
    await until(() => document.querySelector('.browser-rail.is-peek') !== null, 'A click pops it out too');
    button('Home').click();
    await until(() => document.querySelector('.browser-rail.is-peek') === null && visits.join() === 'home', 'Picking a place goes there and puts the column back');
    button('Show names').click();
    await settle();
    button('Home').focus();
    button('Home').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await until(() => document.querySelector('.browser-rail.is-peek') === null && document.activeElement === button('Show names'), 'Escape puts it back');

    button('Home').focus();
    await settle();
    assert(element('.browser-rail__tip').textContent?.startsWith('Home') === true, 'Keyboard focus names an icon');
    button('Page action').focus();
    await settle();
    assert(document.querySelector('.browser-rail__tip') === null, 'Focus leaving the column takes the name down');
    // As when a page closes and focus comes back to the row that was clicked: no keyboard, so no name.
    button('Page a').focus({ focusVisible: false } as FocusOptions);
    await settle();
    assert(!button('Page a').matches(':focus-visible') && document.querySelector('.browser-rail__tip') === null,
      'Focus coming back to a clicked row names nothing');

    flushSync(() => fixture.root.render(<Host update={{ status: 'downloaded', version: '0.6.0' }} />));
    await until(() => document.querySelector('.browser-rail__tip')?.textContent?.startsWith('Restart to install v0.6.0') === true,
      'A downloaded update offers an early restart');
    assert(element('.browser-rail__tip-more').textContent?.includes('when tasks finish') === true, 'The tip explains why Shifting is waiting');
    flushSync(() => fixture.root.render(<Host update={{ status: 'error', version: '0.6.0', message: 'The download stopped. Shifting is still running.' }} />));
    await until(() => document.querySelector('.browser-rail__tip')?.textContent?.startsWith('Update failed') === true,
      'A failed update opens its tip without being pointed at');
    assert(element('.browser-rail__tip-more').textContent === 'The download stopped. Shifting is still running.', 'The tip\'s second line says why');
    flushSync(() => button('Home').dispatchEvent(new CustomEvent('rail-tip', { bubbles: true, detail: 400 })));
    assert(element('.browser-rail__tip').textContent?.startsWith('Home') === true, 'An item can open its own tip');
    await until(() => document.querySelector('.browser-rail__tip') === null, 'A tip that opened by itself closes after its time');
  }
  finally { fixture.dispose(); }
}

async function cloudHost() {
  const HOST = 'A3A3A3A3-0000-4000-8000-000000000001';
  const opened: string[] = [];
  let asked = 0;
  const status = (host: { online: boolean } | null): RemoteServerStatus => ({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac',
    joining: null, state: 'connected', admin: false, account: { email: 'jane@example.com', admin: false, waiting: [], devices: [
      { deviceID: '16FD2706-8BAF-433B-82EB-8C7FADA847DA', name: 'Studio Mac', kind: 'mac', joinedAt: 1, thisDevice: true, online: true },
      ...host === null ? [] : [{ deviceID: HOST, name: 'Cloud host', kind: 'host' as const, joinedAt: 2, thisDevice: false, online: host.online }]] } });
  const show = async (server: RemoteServerStatus, window: Partial<Pick<Bridge, 'client' | 'clientHost'>> = {}, expanded = true) => {
    globalThis.window.bridge = {
      getRemoteServer: async () => { asked++; return server; },
      openRemoteHost: async deviceID => { opened.push(deviceID); },
      client: false, clientHost: null, ...window,
    } satisfies Partial<Bridge> as unknown as Bridge;
    const fixture = createFixtureRoot();
    flushSync(() => fixture.root.render(<div className={`browser-rail${expanded ? ' is-expanded' : ''}`}>
      <RailPlaces current="pulls" onNavigate={() => {}} githubConnected jiraConnected={false} googleConnected={false} />
    </div>));
    await settle();
    return fixture;
  };
  let fixture = await show(status({ online: true }));
  try {
    await until(() => document.querySelector('.browser-rail__label')?.textContent === 'On your server', 'The Mac names what is on its server');
    const row = button('Cloud host');
    assert(row.querySelector('.cloud-mark') !== null && element('.app-sidebar__meta', row).textContent === 'Online' && !row.disabled,
      'The Cloud host shows with its cloud mark, online');
    row.click();
    await until(() => opened.join() === HOST, 'Its row opens its own window');
    fixture.dispose();

    fixture = await show(status({ online: false }));
    await until(() => element('.app-sidebar__meta', button('Cloud host')).textContent === 'Offline', 'An offline host says so');
    assert(button('Cloud host').disabled, 'Its window can not open while it is away');
    fixture.dispose();

    fixture = await show(status(null));
    await until(() => asked === 3, 'The rail asks the server again');
    assert(document.querySelector('.browser-rail__label') === null && document.querySelector('.cloud-mark') === null, 'Without a host, nothing shows');
    fixture.dispose();

    fixture = await show(status({ online: true }), { client: true, clientHost: { name: 'Cloud host', server: 'shifting.example.com' } });
    const card = element('.cloud-host-card');
    assert(card === document.querySelector('.browser-rail__places')?.firstElementChild, 'The host’s own window says whose it is at the top');
    assert(element('.cloud-host-card__name', card).textContent === 'Cloud host' && element('.cloud-host-card__server', card).textContent === 'shifting.example.com'
      && card.querySelector('.cloud-mark.is-32') !== null, 'The card shows the mark, the host and its server');
    assert(asked === 3 && document.querySelector('.browser-rail__label') === null, 'A host’s window does not list the host again');
    fixture.dispose();

    fixture = await show(status({ online: true }), {}, false);
    await until(() => document.querySelector('[aria-label="Cloud host"]') !== null, 'The folded column lists the host too');
    assert(getComputedStyle(element('.app-sidebar__meta', button('Cloud host'))).display === 'none', 'Folded, the host shows its mark alone');
    fixture.dispose();

    // A client of your account names the host its gate opened onto, and says when it's away.
    globalThis.window.bridge = { getRemoteServer: async () => null, client: true, clientHost: null } satisfies Partial<Bridge> as unknown as Bridge;
    fixture = createFixtureRoot();
    flushSync(() => fixture.root.render(<ClientHostContext.Provider value={{ name: 'Cloud host', server: 'shifting.example.com', online: false }}>
      <div className="browser-rail is-expanded"><RailPlaces current="pulls" onNavigate={() => {}} githubConnected jiraConnected={false} googleConnected={false} /></div>
    </ClientHostContext.Provider>));
    await settle();
    assert(element('.cloud-host-card__name').textContent === 'Cloud host' && element('.cloud-host-card__server').textContent === 'shifting.example.com · offline',
      'A client’s card names its host and says it’s offline');
  }
  finally { fixture.dispose(); }
}


async function groupsInRail() {
  const fixture = createFixtureRoot();
  const opened: string[] = [];
  const moved: string[] = [];
  const slack = { id: 'g-slack', name: 'Slack', group: true as const };
  const docs = { id: 'g-docs', name: 'Docs', group: true as const };
  const live = { ...page('acme', true, { spaceId: slack.id }), url: 'https://app.slack.com/client/T1/C1', title: '#release (Channel) - Acme - 2 new items - Slack',
    type: 'slack' as const, workspaceIcon: 'https://avatars.slack-edge.com/team.png' };
  const out = { ...page('side', true, { spaceId: slack.id }), url: 'https://slack.com/signin', title: 'Sign in | Slack', type: 'slack' as const };
  const render = (peek: boolean, groups: BrowserGroup[]) => flushSync(() => fixture.root.render(
    <BrowserRail groups={groups} onOpenGroup={id => opened.push(id)} onGroupBeside={() => {}} onGroupError={() => {}} onPageMenu={() => {}} onMoveToGroup={(id, group) => moved.push(`${id} ${group}`)}
      state={{ tabs: [page('a'), live, out], activeTabId: null, spaces: [WORK], linksSpace: null }} peek={peek} onPeek={() => {}} error={null} places={null} tools={null}
      onClosePrivate={() => {}} onNewPage={() => {}} onSelect={() => {}} onClose={() => {}} onRename={() => {}} onMove={() => {}} onMute={() => {}} />));
  const groups = [{ space: slack, pages: [live, out], loose: [] }, { space: docs, pages: [], loose: [] }];
  try {
    render(false, groups);
    const slackRow = button('Slack group, new messages, needs signing in');
    assert(slackRow.querySelectorAll('.group-tile__mini').length === 4, 'Folded, a group is a square of four page marks');
    assert(element<HTMLImageElement>('.group-tile__mini img', slackRow).src === live.workspaceIcon, 'The group preview shows its Slack workspace icon');
    assert(slackRow.querySelector('.group-row__icon.is-unread') !== null, 'New items in one of its pages ring it blue, ahead of the sign-in');
    assert(getComputedStyle(element('.group-row__icon.is-unread .group-tile')).boxShadow !== 'none', 'The ring is drawn');
    assert(!/\d/.test(slackRow.textContent ?? ''), 'The tile shows no number');
    assert((slackRow.getAttribute('title') ?? '').includes('Acme: 2 new'), `Its tooltip has the count: ${slackRow.getAttribute('title')}`);
    assert(button('Docs group').querySelector('.group-row__icon.is-unread, .group-row__icon.is-out') === null, 'A quiet group has no ring');
    assert(document.querySelector('[aria-label="#release (Channel) - Acme - 2 new items - Slack (pinned)"]') === null, 'A group\'s pages stay out of the column');
    assert(document.querySelector('[aria-label="Page a"]') !== null, 'Ordinary pages still show');
    const docsRow = button('Docs group').closest('.browser-rail__row') as HTMLElement;
    let data = drag('dragstart', row('a'));
    await settle();
    const over = new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: data });
    docsRow.dispatchEvent(over);
    await settle();
    assert(over.defaultPrevented && docsRow.classList.contains('is-drop'), 'A page dragged over a group outlines it as a place to drop');
    assert(getComputedStyle(docsRow).outlineStyle === 'solid', 'The outline is drawn');
    drag('drop', docsRow, 'top', data);
    await settle();
    assert(moved.join() === 'a g-docs', `Dropping it moves the page into the group: ${moved.join()}`);
    assert(!docsRow.classList.contains('is-drop'), 'The outline goes with the drop');
    render(false, [{ space: slack, pages: Array.from({ length: 8 }, (_, index) => ({ ...live, id: `full${index}` })), loose: [] }, groups[1]]);
    data = drag('dragstart', row('a'));
    await settle();
    const full = new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: data });
    button('Slack group, new messages').closest('.browser-rail__row')?.dispatchEvent(full);
    assert(!full.defaultPrevented, 'A full group takes no more pages');
    drag('dragend', row('a'), 'top', data);
    render(false, groups);
    render(true, groups);
    const unfolded = button('Slack group, new messages, needs signing in');
    assert(unfolded.querySelector('.browser-rail__label')?.textContent === 'Slack' && !/\d/.test(unfolded.textContent ?? ''), 'Unfolded, the name shows beside the tile, still with no number');
    button('Slack group, new messages, needs signing in').click();
    assert(opened.join() === slack.id, 'Picking the group opens it');
    button('Slack group menu').click();
    await settle();
    const remove = [...document.querySelectorAll<HTMLButtonElement>('.group-menu [role="menuitem"]')].find(item => item.textContent?.startsWith('Remove group'));
    assert(remove !== undefined, 'The group menu offers Remove group');
    assert(remove.disabled && remove.textContent?.includes('Remove its 2 pages first'), 'Remove group waits until its pages are gone, and says so');
    button('Docs group').click();
    assert(opened.join() === `${slack.id},${docs.id}`, 'An empty group opens too, where the app gives it a New page');
    assert(document.querySelector('[aria-label^="New group"]') === null, 'The column makes no groups');
    assert(getComputedStyle(element('.browser-rail__new .browser-rail__icon')).borderStyle === 'dashed', 'New page is a dashed tile');
    render(false, []);
    assert(document.querySelector('[aria-label="Groups"]') === null, 'With no groups, the column has no Groups section');
  }
  finally { fixture.dispose(); }
}

async function slackPagesSettings() {
  const fixture = createFixtureRoot();
  const team = { id: 'g-team', name: 'Team chat', group: true as const };
  const acme = { ...page('acme', true, { spaceId: team.id }), url: 'https://app.slack.com/client/T1/C1', title: '#release (Channel) - Acme - Slack', type: 'slack' as const };
  const initech = { ...page('initech'), url: 'https://app.slack.com/client/T3/C1', title: '#ops (Channel) - Initech - Slack', type: 'slack' as const };
  const workspace = (id: string, name: string, live: boolean): SlackGroupWorkspaceDto => ({ team: id, name, url: `https://${name.toLowerCase()}.slack.com/`, userId: 'U1', live, mentions: [],
    everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS', channels: {}, checkedAt: null });
  const acmeView = { ...workspace('T1', 'Acme', true), mentions: [{ id: 'S1', handle: 'release-crew' }] };
  const changes: string[] = [];
  window.bridge = {
    getInAppBrowserState: async () => ({ tabs: [acme, initech, page('a')], activeTabId: null, spaces: [WORK, team], linksSpace: null }),
    onInAppBrowserState: () => () => {},
    getSlackGroupSettings: async () => [acmeView, workspace('T2', 'Globex', false), workspace('T3', 'Initech', true)],
    listSlackGroupChannels: async (id: string) => id === 'T1'
      ? [{ id: 'C1', name: 'release', private: false }, { id: 'C2', name: 'random', private: false }, { id: 'C3', name: 'oncall', private: true }] : [],
    updateSlackGroupSettings: async (id, change) => {
      changes.push(`${id} ${JSON.stringify(change)}`);
      Object.assign(acmeView.channels, change.channels ?? {});
    },
  } satisfies Partial<Bridge> as unknown as Bridge;
  flushSync(() => fixture.root.render(<div className="setw-page"><SlackPagesSettings /></div>));
  try {
    await until(() => document.querySelector('.sgs-trow [aria-label="Select release"]') !== null, 'Settings reads the workspaces and channels');
    const places = [...document.querySelectorAll('.sgs-place')].map(place => place.textContent).join(', ');
    assert(places === 'Team chat, Pages outside groups, Without a page', `Workspaces sit under the group of their Slack page: ${places}`);
    const under = (place: string) => {
      const heading = [...document.querySelectorAll('.sgs-place')].find(found => found.textContent === place);
      return heading?.nextElementSibling?.querySelector('.sgs-workspace__name')?.textContent;
    };
    assert(under('Team chat') === 'Acme' && under('Pages outside groups') === 'Initech' && under('Without a page') === 'Globex', 'Each workspace is under its own heading');
    assert(element('.sgs-workspace.is-on').textContent?.includes('Live'), 'A workspace with a Slack page is live');
    assert(document.querySelector('[aria-label="Check Globex every"]') !== null, 'A workspace without a page has its schedule');
    assert(element('.sgs-detail').textContent?.includes('@release-crew'), 'Team mentions read from Slack show');
    const reach = element<HTMLSelectElement>('select[aria-label="release reaches Home"]');
    reach.value = 'CATCH_UP';
    reach.dispatchEvent(new Event('change', { bubbles: true }));
    await until(() => changes.length === 1, 'A channel\'s rule is saved');
    assert(changes[0] === 'T1 {"channels":{"C1":{"reach":"CATCH_UP","days":["MONDAY"]}}}', `A catch-up starts on Mondays: ${changes[0]}`);
    await until(() => document.querySelector('[aria-label="release on monday"]') !== null, 'A catch-up shows its days');
    element<HTMLInputElement>('[aria-label="Select random"]').click();
    element<HTMLInputElement>('[aria-label="Select oncall"]').click();
    await settle();
    [...element('[aria-label="Set to"]').querySelectorAll<HTMLButtonElement>('button')].find(entry => entry.textContent === 'Off')?.click();
    await settle();
    button('Apply to 2').click();
    await until(() => changes.length === 2, 'Set to saves the selected channels at once');
    assert(changes[1] === 'T1 {"channels":{"C2":{"reach":"OFF","days":[]},"C3":{"reach":"OFF","days":[]}}}', `Both turn off: ${changes[1]}`);
    assert([...document.querySelectorAll('.sgs button')].every(entry => getComputedStyle(entry).borderTopStyle !== 'outset'), 'Its buttons keep no native frame');
  }
  finally { fixture.dispose(); }
}

export const run = () => runScenarios([
  ['The window row keeps its buttons in one place, and a page\'s own bar moves up beside them when the list is hidden', windowRow],
  ['The column names an icon at once, and pops all its names out over the page from its foot', peekAndTips],
  ['A space folds to one line, keeps the page in front and remembers the fold', foldSpaces],
  ['Settings lists saved passwords, shows and copies them through main, deletes one and forgets a never-saved site', passwordsSettings],
  ['The password check-up counts reused, weak and leaked passwords, filters by them, and opens a change-password page', passwordCheckUp],
  ['Import from… reads a browser profile after macOS asks, tries again after a Deny, walks Safari\'s export, and trashes an imported file', passwordImport],
  ['Settings makes Shifting the default browser, only in the installed app', defaultBrowser],
  ['With two spaces, the rail groups pages by space and keeps a page in its space', spacesInRail],
  ['Settings adds, picks and deletes sign-in spaces', spacesSettings],
  ['Dragging a page moves it within and between the pinned and open groups', dragPages],
  ['With nothing pinned, dragging offers a place to pin', pinByDragging],
  ['⌥↑ and ⌥↓ move a page with the keyboard', moveWithKeys],
  ['A page playing sound shows a speaker that mutes it', soundMark],
  ['A sleeping page fades its name and says so in its tooltip', sleepingPage],
  ['Right-clicking a page icon or name opens its menu without selecting the page', pageIconMenu],
  ['Private pages sit in their own group at the end, with a count and Close all', privateGroup],
  ['A group is a square of its pages in the column, ringed for new items or a sign-in, with a menu, opens even when empty, and takes a page dropped on it', groupsInRail],
  ['The Mac lists its Cloud host under its server and opens the host’s own window; that window names the host at the top', cloudHost],
  ['Settings → Slack lists each workspace under the group of its Slack page, shows its schedule and saves channel rules one at a time or many', slackPagesSettings],
]);
