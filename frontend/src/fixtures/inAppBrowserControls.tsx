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
import InAppBrowser from '../InAppBrowser';
import type { BookmarkList, Bridge, BrowserSpace, FindResult, InAppBrowserTab, RecentWebPage, WebDownload } from '../types';
import { LeaveGroup, type BrowserGroup } from '../BrowserGroup';
import { assert, button, changeInput, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';
// The main window loads Settings' styles too, which the import picker uses.
import '../css/settings-window.css';

const BOOKMARKS: BookmarkList = { lastFolder: null, items: [
  { id: 'f1', parentId: null, kind: 'folder', title: 'Runbooks', addedAt: '2026-12-01T10:00:00Z' },
  { id: 'b1', parentId: null, kind: 'page', title: 'Release checklist', url: 'https://wiki.example.com/release', addedAt: '2026-12-10T10:00:00Z' },
  { id: 'f3', parentId: 'f1', kind: 'folder', title: 'Release', addedAt: '2026-12-01T10:00:00Z' },
] };

const page: InAppBrowserTab = {
  id: 'docs', url: 'https://example.com/docs', title: 'Docs', name: null, favicon: null,
  pinned: false, canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false, spaceId: 'default', type: 'plain', history: false, zoom: 1,
};
type Bounds = Parameters<Bridge['mountInAppBrowser']>[1];
/** Pages open beside the one shown, for the address bar's suggestions. */
let otherTabs: InAppBrowserTab[] = [];
/** Whether the page shows beside the app, and whether focus is in the app beside it. */
let besideNow = false;
let appFocused = false;
/** Downloads the browser starts with. */
let downloads: WebDownload[] = [];
/** The group the page is in, for the scenarios about a group's toolbar. */
let groupNow: BrowserGroup | null = null;
let groupsNow: BrowserGroup[] = [];

function mount(initial: InAppBrowserTab, recent: RecentWebPage[] = [], spaces: BrowserSpace[] = [{ id: 'default', name: 'Work' }], attachTo: string | null = null) {
  const fixture = createFixtureRoot();
  let tab = initial;
  let back = 0;
  let bounds: Bounds | undefined;
  let mounted = false;
  let findRequested: (id: string) => void = () => {};
  let downloadsChanged: (list: WebDownload[]) => void = () => {};
  let fillRequested: (id: string) => void = () => {};
  let bookmarkRequested: (id: string) => void = () => {};
  let askRequested: (ask: { tabId: string; quote: string; link: string | null }) => void = () => {};
  let attachRequested: (attach: { tabId: string; kind: 'picture' | 'text' }) => void = () => {};
  // The page held still: a red first screen, then blue, running 3 screens, as wide as the page area.
  const tallPicture = () => {
    const slot = element('.inapp-browser__slot').getBoundingClientRect();
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(slot.width);
    canvas.height = Math.round(slot.height) * 3;
    const draw = canvas.getContext('2d');
    if (draw) {
      draw.fillStyle = '#d1242f'; draw.fillRect(0, 0, canvas.width, slot.height);
      draw.fillStyle = '#0969da'; draw.fillRect(0, slot.height, canvas.width, canvas.height);
    }
    return { picture: canvas.toDataURL('image/png'), width: canvas.width, height: canvas.height, screen: Math.round(slot.height) };
  };
  let found: (result: FindResult) => void = () => {};
  const searches: Parameters<Bridge['findInPage']>[] = [];
  const stopped: (string | undefined)[] = [];
  const navigated: [string, string][] = [];
  const actions: string[] = [];
  const onBack = () => { back++; };
  const onError = (message: string | null) => { if (message !== null) throw new Error(message); };
  const render = (next: InAppBrowserTab) => {
    tab = next;
    flushSync(() => fixture.root.render(<InAppBrowser tab={tab} group={groupNow} tabs={[tab, ...otherTabs]} spaces={spaces} railPeek={false} beside={besideNow} besideFits
      onBeside={on => { actions.push(`beside ${on}`); }} error={null} onError={onError} onBack={onBack} backTo="Pull requests" groups={groupsNow} onOpenGroup={id => actions.push(`open group ${id}`)}
      assistantOn onStartTask={draft => actions.push(`task ${draft}`)} attachTo={attachTo} onAttach={async kind => { actions.push(`attach ${kind}`); }} />));
  };
  const bridge = {
    mountInAppBrowser: async (_id, value) => { bounds = value; mounted = true; },
    setInAppBrowserBounds: async (_id, value) => { bounds = value; },
    unmountInAppBrowser: async () => { mounted = false; },
    captureInAppPage: async () => 'data:image/gif;base64,R0lGODlhAQABAAAAACw=',
    zoomInAppPage: async (id, direction) => { actions.push(`zoom ${id} ${direction}`); },
    openBlockedPopup: async id => { actions.push(`popup ${id}`); },
    printInAppPage: async id => { actions.push(`print ${id}`); },
    inAppPopOut: async id => { actions.push(`pop out ${id}`); },
    reopenClosedInAppPage: async () => { actions.push('reopen'); },
    newPrivateInAppBrowserPage: async () => { actions.push('new private'); },
    selectInAppBrowserTab: async id => { actions.push(`select ${id}`); },
    listOtherBrowsers: async () => [{ name: 'Chrome', path: '/Applications/Google Chrome.app' }, { name: 'Safari', path: '/Applications/Safari.app' }],
    openInOtherBrowser: async (url, path) => { actions.push(`outside ${url} ${path}`); },
    inAppStop: async id => { actions.push(`stop ${id}`); },
    onInAppBrowserFind: listener => { findRequested = listener; return () => { findRequested = () => {}; }; },
    getWebDownloads: async () => downloads,
    onWebDownloads: listener => { downloadsChanged = listener; return () => { downloadsChanged = () => {}; }; },
    cancelWebDownload: async id => { actions.push(`cancel ${id}`); },
    retryWebDownload: async id => { actions.push(`retry ${id}`); },
    openWebDownload: async id => { actions.push(`open file ${id}`); },
    showWebDownload: async id => { actions.push(`show ${id}`); },
    getDownloadSettings: async () => ({ folder: '/Users/someone/Downloads', ask: false }),
    answerSitePermission: async (id, choice) => { actions.push(`answer ${id} ${choice}`); },
    answerPasswordOffer: async (id, choice, username) => { actions.push(`password ${id} ${choice} ${username ?? ''}`); },
    answerPasswordWarning: async (id, choice) => { actions.push(`password warning ${id} ${choice}`); },
    getPageLogins: async () => [{ id: 'l1', origin: 'https://sso.example.com', username: 'dev@example.com', savedAt: '2026-11-30T10:00:00Z', usedAt: null }],
    fillPassword: async (id, loginId) => { actions.push(`fill ${id} ${loginId}`); },
    answerPasskey: async (id, credentialId) => { actions.push(`passkey ${id} ${credentialId}`); },
    answerLogin: async (id, answer) => { actions.push(`login ${id} ${JSON.stringify(answer)}`); },
    continueWithCertificate: async id => { actions.push(`continue ${id}`); },
    inAppGoBack: async id => { actions.push(`back ${id}`); },
    getPageSelection: async () => 'Tag the release only after the nightly build passes.',
    onInAppBrowserAsk: listener => { askRequested = listener; return () => { askRequested = () => {}; }; },
    onInAppBrowserAttach: listener => { attachRequested = listener; return () => { attachRequested = () => {}; }; },
    holdInAppPicture: async id => { actions.push(`hold ${id}`); return tallPicture(); },
    pictureInAppArea: async (id, area) => {
      actions.push(`area ${id} ${area === null ? 'null' : [area.x, area.y, area.width, area.height].map(Math.round).join(',')}`);
      return { name: 'docs.png', bytes: 1 };
    },
    dropInAppPicture: async () => { actions.push('drop'); },
    readInAppPageText: async id => { actions.push(`read ${id}`); return { name: 'docs.txt', characters: 540 }; },
    onInAppBrowserFill: listener => { fillRequested = listener; return () => { fillRequested = () => {}; }; },
    onInAppBrowserBookmark: listener => { bookmarkRequested = listener; return () => { bookmarkRequested = () => {}; }; },
    setInAppBrowserAppFocus: async focused => { appFocused = focused; },
    bookmarkInAppPage: async id => { actions.push(`bookmark ${id}`); return BOOKMARKS.items[1]; },
    listBookmarks: async () => BOOKMARKS,
    editBookmark: async (id, changes) => { actions.push(`edit ${id} ${JSON.stringify(changes)}`); },
    removeBookmark: async id => { actions.push(`remove ${id}`); return 1; },
    addBookmarkFolder: async (title, parentId) => { actions.push(`folder ${title} ${parentId}`); return { ...BOOKMARKS.items[0], id: 'f2', title }; },
    listBookmarkSources: async () => [
      { id: 'chrome/Default', name: 'Chrome · Work' }, { id: 'chrome/Profile 1', name: 'Chrome · Personal' }, { id: 'firefox/abc.default-release', name: 'Firefox' },
    ],
    importBookmarks: async id => { actions.push(`import ${id}`); return { added: 2 }; },
    importBookmarkFile: async () => {
      actions.push('choose file');
      if (actions.filter(action => action === 'choose file').length === 1) {
        throw new Error("Error invoking remote method 'bookmarks:import-file': Error: This file holds no bookmarks. In Safari, tick Bookmarks when you export.");
      }
      return { added: 3, folder: 'Safari', file: 'Safari Export.zip', more: true };
    },
    openSafari: async () => { actions.push('open safari'); },
    trashImportedFile: async () => { actions.push('trash'); },
    getSitePermissions: async () => ({ notifications: 'allow', geolocation: 'ask' }),
    setSitePermission: async (origin, permission, choice) => { actions.push(`site ${origin} ${permission} ${choice}`); },
    onFindResult: listener => { found = listener; return () => { found = () => {}; }; },
    findInPage: async (...args) => { searches.push(args); },
    stopFindInPage: async id => { stopped.push(id); },
    inAppNavigate: async (id, url) => { navigated.push([id, url]); render({ ...tab, url, title: 'Docs' }); },
    getRecentWebPages: async () => recent,
    clearRecentWebPages: async ({ since, spaceId }) => { actions.push(`clear ${since === null ? 'all' : 'since'} ${spaceId ?? 'every'}`); },
    clearBrowsingData: async ({ since, spaceId, history, siteData, cache }) => {
      actions.push(`clear ${since === null ? 'all' : 'since'} ${spaceId ?? 'every'}${history ? ' history' : ''}${siteData ? ' data' : ''}${cache ? ' cache' : ''}`);
    },
    clearSiteData: async id => { actions.push(`clear site ${id}`); },
    openInAppHistory: async () => { actions.push('history'); },
    openInAppBrowser: async (url, space) => { actions.push(`open ${url}${space === undefined || space === 'default' ? '' : ` in ${space}`}`); },
    setInAppBrowserTabSpace: async (id, space) => { actions.push(`space ${id} ${space}`); render({ ...tab, spaceId: space }); },
    closeInAppBrowserTab: async id => { actions.push(`close ${id}`); },
  } satisfies Partial<Bridge>;
  window.bridge = bridge as unknown as Bridge;
  window.localStorage.setItem('shifting.browser-display-mode', 'fullscreen');
  render(tab);
  return {
    render, dispose: fixture.dispose, searches, stopped, navigated, actions,
    requestFind: (id: string) => findRequested(id),
    setDownloads: (list: WebDownload[]) => downloadsChanged(list),
    requestFill: (id: string) => fillRequested(id),
    requestBookmark: (id: string) => bookmarkRequested(id),
    requestAsk: (ask: { tabId: string; quote: string; link: string | null }) => askRequested(ask),
    requestAttach: (attach: { tabId: string; kind: 'picture' | 'text' }) => attachRequested(attach),
    found: (result: FindResult) => found(result),
    bounds: () => bounds,
    mounted: () => mounted,
    back: () => back,
  };
}

/** True when no shown button in the browser keeps the native outset border; each button class must clear it. */
function bareButtons(): boolean {
  return [...document.querySelectorAll('.inapp-browser button')].every(entry => entry.getClientRects().length === 0 || getComputedStyle(entry).borderTopStyle !== 'outset');
}

function key(target: EventTarget, value: string, options: KeyboardEventInit = {}) {
  target.dispatchEvent(new KeyboardEvent('keydown', { key: value, bubbles: true, cancelable: true, ...options }));
}

async function browserFind() {
  const browser = mount(page);
  try {
    await until(() => browser.bounds() !== undefined, 'The web page has native bounds');
    const initial = browser.bounds();
    assert(initial !== undefined, 'Initial bounds exist');
    key(window, 'f', { metaKey: true });
    await until(() => document.querySelector('[aria-label="Find in page"]') !== null, 'Cmd-F opens browser Find');
    const input = element<HTMLInputElement>('[aria-label="Find in page"]');
    assert(document.activeElement === input, 'Find receives keyboard focus');
    await until(() => (browser.bounds()?.y ?? 0) > initial.y, 'The native page moves below Find');
    const findBottom = element('.find-bar').getBoundingClientRect().bottom;
    const resized = browser.bounds();
    assert(resized !== undefined && resized.y >= findBottom && resized.height < initial.height, 'Find remains above the resized native surface');

    changeInput(input, 'needle');
    await settle();
    key(input, 'Enter');
    await settle();
    assert(JSON.stringify(browser.searches[0]) === JSON.stringify(['needle', { forward: true, findNext: true }, page.id]), 'Enter searches the active browser tab');
    browser.found({ tabId: page.id, activeMatchOrdinal: 1, matches: 3 });
    await until(() => element('.find-bar__count').textContent === '1/3', 'The active page reports its match count');
    browser.found({ tabId: 'other', activeMatchOrdinal: 99, matches: 99 });
    browser.found({ activeMatchOrdinal: 88, matches: 88 });
    await settle();
    assert(element('.find-bar__count').textContent === '1/3', 'App and other-tab search results are ignored');
    button('Next match').click();
    await settle();
    button('Previous match').click();
    await settle();
    assert(JSON.stringify(browser.searches.slice(1)) === JSON.stringify([
      ['needle', { forward: true, findNext: false }, page.id], ['needle', { forward: false, findNext: false }, page.id],
    ]), 'Next and previous step through the browser search');
    key(input, 'Escape');
    await until(() => document.querySelector('.find-bar') === null, 'Escape closes Find');
    assert(browser.back() === 0 && browser.stopped.includes(page.id), 'Closing Find clears browser matches without leaving the page');
    await until(() => browser.bounds()?.y === initial.y, 'Closing Find restores the native page height');

    browser.requestFind(page.id);
    await until(() => document.querySelector('.find-bar') !== null, 'A shortcut from the native page opens Find');
    const stopsBeforeNavigation = browser.stopped.length;
    browser.render({ ...page, url: 'https://example.com/next-document' });
    await settle();
    assert(document.querySelector('.find-bar') === null && browser.stopped.length > stopsBeforeNavigation, 'Navigation in the same tab clears the old search');
    browser.requestFind(page.id);
    await until(() => document.querySelector('.find-bar') !== null, 'The new document can open Find');
    assert(element<HTMLInputElement>('[aria-label="Find in page"]').value === '', 'A new document starts a fresh query');
    browser.render({ ...page, id: 'second', url: 'https://example.com/second' });
    await settle();
    assert(document.querySelector('.find-bar') === null, 'Switching pages closes the old search');
    browser.requestFind(page.id);
    await settle();
    assert(document.querySelector('.find-bar') === null, 'A stale shortcut cannot search another page');
    browser.requestFind('second');
    await until(() => document.querySelector('.find-bar') !== null, 'The new page has its own Find');
    assert(element<HTMLInputElement>('[aria-label="Find in page"]').value === '', 'The old query does not leak into another tab');
  }
  finally { browser.dispose(); }
}

async function blankPage() {
  const browser = mount({ ...page, id: 'new', url: '', title: 'New page' });
  try {
    await settle();
    const address = element<HTMLInputElement>('[aria-label="Web address"]');
    assert(document.activeElement === address && address.value === '', 'A new page focuses an empty address field');
    assert(element('.web-recent__empty').textContent?.includes('Search Google or enter a web address') === true && document.querySelector('.web-groups__card.is-new') !== null,
      'A new page with no history prompts for an address and offers New group');
    for (const label of ['Reload', 'Pin page']) assert(button(label).disabled, `${label} waits for a web address`);
    changeInput(address, 'example.com/docs');
    await settle();
    element<HTMLFormElement>('[aria-label="Open web page"]').requestSubmit();
    await until(() => browser.navigated.length === 1, 'Submitting the address opens this tab');
    assert(JSON.stringify(browser.navigated[0]) === JSON.stringify(['new', 'https://example.com/docs']), 'Navigation keeps the new tab and normalizes its address');
    assert(!button('Reload').disabled && !button('Pin page').disabled, 'Page controls become available after navigation');
    changeInput(element<HTMLInputElement>('[aria-label="Web address"]'), 'release notes');
    await settle();
    element<HTMLFormElement>('[aria-label="Open web page"]').requestSubmit();
    await until(() => browser.navigated.length === 2, 'Submitting plain words opens a search');
    assert(browser.navigated[1][1] === 'https://www.google.com/search?q=release%20notes', 'Plain words search Google');
  }
  finally { browser.dispose(); }
}

async function recentPages() {
  const recent = Array.from({ length: 10 }, (_, index): RecentWebPage => ({
    url: `https://www.example.com/page/${index}`, title: index === 1 ? '' : `Page ${index} ${'with a long title '.repeat(12)}`, favicon: null, spaceId: 'default',
    visitedAt: new Date(Date.now() - index * 7 * 3_600_000).toISOString(),
  }));
  const browser = mount({ ...page, id: 'new', url: '', title: 'New page' }, recent);
  try {
    const rows = () => [...document.querySelectorAll<HTMLElement>('.web-recent .item-row')];
    await until(() => rows().length > 0, 'A new page lists the pages opened lately');
    assert(document.activeElement === element('[aria-label="Web address"]'), 'The list leaves the address field focused');
    assert(rows().length === 8, 'A long list starts folded');
    assert(rows()[1].querySelector('.item-row__title')?.textContent === recent[1].url, 'A page without a title goes by its address');
    assert(getComputedStyle(button('Clear')).backgroundColor === 'rgba(0, 0, 0, 0)', 'Clear is drawn by the base styles every page loads');
    assert(rows()[2].querySelector('.card-age')?.textContent === '14h', 'Each page says how long ago it was open');
    const list = element('.web-recent');
    button('Show 2 more').click();
    await settle();
    assert(rows().length === 10 && button('Show less').getAttribute('aria-expanded') === 'true', 'The rest unfolds');
    assert(list.scrollWidth === list.clientWidth && list.getBoundingClientRect().bottom <= window.innerHeight, 'Long titles and lists stay inside the page');
    key(rows()[9], 'Enter');
    await until(() => browser.actions.length === 2, 'Choosing a page opens it and closes the empty one');
    assert(browser.actions.join() === 'open https://www.example.com/page/9,close new', 'The empty page closes only after the chosen one opens');
    button('Clear').click();
    await until(() => document.querySelector('#web-recent-title') === null && document.querySelector('.web-recent__empty') !== null, 'Clear empties the list');
    assert(browser.actions[2] === 'clear since every' && (element('.web-recent__empty').textContent?.includes('Search Google') ?? false), 'A cleared list returns the start prompt');
  }
  finally { browser.dispose(); }
}

async function spaces() {
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const recent: RecentWebPage[] = [{ url: 'https://example.com/mail', title: 'Mail', favicon: null, spaceId: 'personal', visitedAt: new Date().toISOString() }];
  const browser = mount({ ...page, id: 'new', url: '', title: 'New page' }, recent, spaces);
  try {
    // A space's button reads as its name; its letter tile is hidden from screen readers.
    const pick = (name: string) => [...element('[aria-label="Open in"]').querySelectorAll('button')].find(choice => choice.textContent?.endsWith(name));
    await until(() => document.querySelector('[aria-label="Open in"]') !== null, 'A New page offers its spaces');
    assert(pick('Work')?.getAttribute('aria-pressed') === 'true', 'It starts in its own space');
    pick('Personal')?.click();
    await until(() => pick('Personal')?.getAttribute('aria-pressed') === 'true', 'Picking a space moves the New page there');
    assert(element('.inapp-browser__space').textContent === 'PPersonal', 'The toolbar names the page\'s space');
    element('.web-recent .item-row').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await until(() => browser.actions.length === 3, 'Choosing a recent page opens it');
    assert(browser.actions.join() === 'space new personal,open https://example.com/mail in personal,close new', `A recent page opens in its own space: ${browser.actions.join()}`);
  }
  finally { browser.dispose(); }
  const single = mount(page);
  try {
    await settle();
    assert(document.querySelector('.inapp-browser__space') === null, 'With one space, nothing names it');
  }
  finally { single.dispose(); }
}

async function historyPage() {
  const noon = (daysAgo: number) => { const day = new Date(); day.setDate(day.getDate() - daysAgo); day.setHours(12, 0, 0, 0); return day.toISOString(); };
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const visits: RecentWebPage[] = [
    { url: 'https://docs.example.com/a', title: 'Release checklist', favicon: null, spaceId: 'default', visitedAt: noon(0) },
    { url: 'https://mail.example.com/', title: 'Mail', favicon: null, spaceId: 'personal', visitedAt: noon(1) },
    { url: 'https://docs.example.com/b', title: 'Rollback', favicon: null, spaceId: 'default', visitedAt: noon(5) },
    { url: 'https://docs.example.com/old', title: 'Old', favicon: null, spaceId: 'default', visitedAt: noon(5) },
  ];
  const browser = mount({ ...page, id: 'history', url: '', title: 'History', history: true }, visits, spaces);
  const titles = () => [...document.querySelectorAll('.web-history .item-row')].map(row => row.getAttribute('aria-label')?.split(',')[0]);
  try {
    await until(() => titles().length === 4, 'History lists the visits');
    const days = [...document.querySelectorAll('.web-history__day')].map(day => day.getAttribute('aria-label'));
    assert(JSON.stringify(days) === JSON.stringify(['Today', 'Yesterday', new Date(noon(5)).toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' })]),
      `Visits group by day: ${days.join()}`);
    assert(document.activeElement === element('[aria-label="Search history"]'), 'The search box has focus, not the address');
    assert(element<HTMLInputElement>('[aria-label="Web address"]').placeholder === 'History', 'The address names the page');
    changeInput(element<HTMLInputElement>('[aria-label="Search history"]'), 'MAIL.example');
    await until(() => titles().join() === 'Mail', 'Search matches titles and addresses');
    changeInput(element<HTMLInputElement>('[aria-label="Search history"]'), '');
    const show = (name: string) => [...element('[aria-label="Show"]').querySelectorAll('button')].find(choice => choice.textContent?.endsWith(name));
    show('Personal')?.click();
    await until(() => titles().join() === 'Mail', 'A space shows only its visits');
    element('.web-history .item-row').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await until(() => browser.actions.length === 1, 'Choosing a visit opens it');
    assert(browser.actions[0] === 'open https://mail.example.com/ in personal', `A visit opens in its own space: ${browser.actions[0]}`);
    button('Clear history…').click();
    await until(() => document.querySelector('.sh-confirm-dialog') !== null, 'Clear history asks first');
    assert(!element<HTMLInputElement>('.clear-data__check input').disabled && element<HTMLInputElement>('.clear-data__check input').checked, 'History is ticked');
    const boxes = [...document.querySelectorAll<HTMLInputElement>('.clear-data__check input')];
    boxes[2].click();
    await until(() => element('.sh-confirm-dialog').textContent?.includes('Site data and cached files clear for all time.') === true, 'The dialog says files clear for all time');
    const choose = (group: string, name: string) => [...element(`.sh-confirm-dialog [aria-label="${group}"]`).querySelectorAll('button')]
      .find(choice => choice.textContent?.endsWith(name))?.click();
    choose('From', 'All time');
    choose('In', 'Personal');
    await settle();
    button('Clear data', element('.sh-confirm-dialog')).click();
    await until(() => browser.actions.length === 2 && document.querySelector('.sh-confirm-dialog') === null, 'Clearing closes the dialog');
    assert(browser.actions[1] === 'clear all personal history cache', `Clearing sends the range, space and kinds: ${browser.actions[1]}`);
  }
  finally { browser.dispose(); }
}

function pointer(target: Element, type: string, clientX: number, clientY: number) {
  target.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, pointerId: 1, button: 0, clientX, clientY }));
}

async function attachPage() {
  const browser = mount(page, [], undefined, 'Fix the release script');
  try {
    await until(() => browser.mounted(), 'The page is shown');
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens');
    const pictureItem = [...document.querySelectorAll<HTMLButtonElement>('.page-menu__item')].find(item => item.textContent?.startsWith('Attach picture to a task…'));
    assert(pictureItem?.textContent?.includes('To Fix the release script') === true, 'The picture item names the task: ' + pictureItem?.textContent);
    pictureItem.click();
    await until(() => document.querySelector('.picture-area') !== null && !browser.mounted(), 'The page holds still as a picture, with the live page off');
    assert(element('.picture-area__hint').textContent?.includes('Fix the release script') === true, 'The hint names where the picture goes');

    // Drag a box over part of the page.
    const still = element('.picture-area__page');
    const origin = still.getBoundingClientRect();
    pointer(still, 'pointerdown', origin.left + 20, origin.top + 40);
    pointer(still, 'pointermove', origin.left + 200, origin.top + 120);
    pointer(still, 'pointerup', origin.left + 200, origin.top + 120);
    await until(() => document.querySelector('.picture-area__bar') !== null, 'The box offers Attach');
    assert(element('.picture-area__size').textContent === '180 × 80', 'The box shows its size: ' + element('.picture-area__size').textContent);
    button('Attach to Fix the release script').click();
    await until(() => browser.actions.includes('attach picture'), 'Attach hands the picture to the task');
    assert(browser.actions.includes('area docs 20,40,180,80'), 'The picked area reaches main: ' + browser.actions.join(' | '));
    await until(() => document.querySelector('.picture-area') === null && browser.mounted(), 'The live page comes back');

    // The right-click menu picks too; Return takes what is on screen, and Return again attaches it.
    browser.actions.length = 0;
    browser.requestAttach({ tabId: page.id, kind: 'picture' });
    await until(() => document.querySelector('.picture-area__hint') !== null, 'Right-click starts picking');
    key(window, 'Enter');
    await until(() => document.querySelector('.picture-area__bar') !== null, 'Return boxes the visible part');
    const screen = Math.round(element('.picture-area__scroll').getBoundingClientRect().height);
    key(window, 'Enter');
    await until(() => browser.actions.includes('attach picture'), 'Return again attaches it');
    const width = Math.round(element('.inapp-browser__slot').getBoundingClientRect().width);
    assert(browser.actions.includes(`area docs 0,0,${width},${screen}`), 'The visible part is the first screen: ' + browser.actions.join(' | '));

    // Held at the bottom edge, the picture scrolls to its end at 3 screens, which offers the page's text instead.
    browser.actions.length = 0;
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens again');
    button('Attach picture to a task…To Fix the release script').click();
    await until(() => document.querySelector('.picture-area__page') !== null, 'Picking starts again');
    const scroller = element('.picture-area__scroll');
    const view = scroller.getBoundingClientRect();
    const again = element('.picture-area__page');
    pointer(again, 'pointerdown', view.left + 30, view.top + 60);
    pointer(again, 'pointermove', view.left + 300, view.bottom - 4);
    await until(() => scroller.scrollTop + scroller.clientHeight >= scroller.scrollHeight - 1, 'Holding at the edge scrolls to the end of the picture');
    pointer(again, 'pointerup', view.left + 300, view.bottom - 4);
    await until(() => document.querySelector('.picture-area__cap') !== null, 'The end of 3 screens says so');
    assert(element('.picture-area__size').textContent?.endsWith('3 screens, the most') === true, 'The box says it is at the most');
    button('Attach page text').click();
    await until(() => browser.actions.includes('attach text'), 'Attach page text takes the text instead');
    assert(browser.actions.includes('drop') && browser.actions.includes('read docs'), 'The picture is let go and the text read: ' + browser.actions.join(' | '));

    // Escape cancels picking and stays on the page.
    browser.actions.length = 0;
    browser.requestAttach({ tabId: page.id, kind: 'picture' });
    await until(() => document.querySelector('.picture-area') !== null, 'Picking starts once more');
    key(window, 'Escape');
    await until(() => document.querySelector('.picture-area') === null && browser.mounted(), 'Escape cancels picking');
    assert(browser.actions.includes('drop') && browser.back() === 0 && !browser.actions.includes('attach picture'), `Nothing is attached and the page stays: ${browser.actions.join(' | ')}, back ${browser.back()}`);

    // The text item reads the whole page and hands it over.
    browser.actions.length = 0;
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens for text');
    button('Attach page text to a taskTo Fix the release script').click();
    await until(() => browser.actions.join(' | ') === 'read docs | attach text', 'Page text is read and attached: ' + browser.actions.join(' | '));
  }
  finally { browser.dispose(); }

  const nowhere = mount(page);
  try {
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens without a workspace');
    const items = [...document.querySelectorAll<HTMLButtonElement>('.page-menu__item')].filter(item => item.textContent?.startsWith('Attach'));
    assert(items.length === 2 && items.every(item => item.disabled && item.textContent?.includes('Add a workspace first')), 'With nowhere to attach, both items say why they are off');
  }
  finally { nowhere.dispose(); }
}

async function privatePage() {
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const browser = mount({ ...page, private: true }, [], spaces);
  try {
    await until(() => browser.mounted(), 'The page shows');
    assert(element('.inapp-browser__space.is-private').textContent === 'Private', 'The toolbar names the page private, not its space');
    assert(button('Pin page').disabled && document.querySelector('[aria-label="Ask about this page"]') === null, 'A private page has no Pin and no Ask');
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens');
    const item = (label: string) => [...document.querySelectorAll<HTMLButtonElement>('.page-menu__item')].find(entry => entry.textContent?.includes(label));
    assert(item('Pop out')?.disabled === true, 'A private page can\'t pop out');
    assert(item('Open in Work') !== undefined && item('Open in Personal') !== undefined, 'It can open in either space');
    item('New private page')?.click();
    await until(() => browser.actions.includes('new private'), 'The page menu opens a new private page');
    browser.render({ ...page, id: 'fresh', url: '', title: 'New private page', private: true });
    await until(() => document.querySelector('.inapp-browser__start h1')?.textContent === 'Private page', 'A new private page says what it keeps');
    assert(document.querySelector('.web-recent') === null && document.body.textContent?.includes('your internet provider can still see') === true,
      'It lists no History and says who can still see what you visit');
  }
  finally { browser.dispose(); }
}

async function pageMenu() {
  const copied: string[] = [];
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (text: string) => { copied.push(text); } } });
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const browser = mount({ ...page, title: 'Docs [beta]', zoom: 1.1, blockedPopup: 'https://example.com/report' }, [], spaces);
  try {
    await until(() => browser.mounted(), 'The page shows');
    assert(button('Pop-up blocked').title.includes('https://example.com/report'), 'A blocked pop-up shows in the address with its address');
    // The address measures its tools a frame after it shows.
    await until(() => parseFloat(getComputedStyle(element('.web-address__input')).paddingRight) >= element('.web-address__extras').getBoundingClientRect().width,
      'The address stays readable beside the notice');
    button('Pop-up blocked').click();
    await until(() => browser.actions.includes('popup docs'), 'Clicking the notice opens the blocked pop-up');
    assert(button('Zoom 110%, reset').textContent === '110%', 'A zoomed page shows its zoom in the address');
    button('Zoom 110%, reset').click();
    await until(() => browser.actions.includes('zoom docs reset'), 'Clicking the zoom resets it');
    button('Copy link').click();
    await until(() => copied[0] === page.url, 'The address copies with one click');
    await until(() => document.querySelector('[aria-label="Link copied"]') !== null, 'The button says the link is copied');
    button('Page menu').click();
    await until(() => document.querySelector('[role="menu"]') !== null, 'The page menu opens');
    await until(() => !browser.mounted() && document.querySelector('.inapp-browser__frozen') !== null, 'A picture of the page stands in while the menu covers it');
    const item = (label: string) => [...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')]
      .find(entry => entry.querySelector('.page-menu__label')?.textContent?.startsWith(label));
    assert(item('Open in Personal') !== undefined && item('Open in Work') === undefined, 'The menu opens the page in the other space only');
    assert(bareButtons(), 'Menu items draw without the native button border');
    (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await until(() => document.querySelector('[role="menu"]') === null && browser.mounted(), 'Escape closes the menu and brings the live page back');
    assert(browser.back() === 0, 'Escape on the menu stays in the browser');
    button('Page menu').click();
    await until(() => document.querySelector('[role="menu"]') !== null, 'The menu opens again');
    item('Copy as Markdown link')?.click();
    await until(() => copied.length === 2, 'The menu copies a Markdown link');
    assert(copied[1] === '[Docs \\[beta\\]](https://example.com/docs)', `The title can't break the link: ${copied[1]}`);
    for (const [label, action] of [['Chrome', 'outside https://example.com/docs /Applications/Google Chrome.app'], ['Print', 'print docs'], ['Pop out', 'pop out docs'], ['Reopen closed page', 'reopen'], ['Open in Personal', 'open https://example.com/docs in personal']]) {
      button('Page menu').click();
      await until(() => item(label) !== undefined, `${label} is in the menu`);
      item(label)?.click();
      await until(() => browser.actions.includes(action), `${label} acts on the page`);
    }
    button('Page menu').click();
    await until(() => item('Find in page') !== undefined, 'Find is in the menu');
    item('Find in page')?.click();
    await until(() => document.querySelector('[aria-label="Find in page"]') !== null && browser.mounted(), 'Find opens with the page live again');
  }
  finally { browser.dispose(); }
}

async function suggestions() {
  otherTabs = [{ ...page, id: 'chat', url: 'https://chat.example.com/team/release', title: 'Release chat' }];
  const visits: RecentWebPage[] = [{ url: 'https://wiki.example.com/release', title: 'Release runbook', favicon: null, spaceId: 'default', visitedAt: new Date().toISOString() }];
  const browser = mount({ ...page, loading: true }, visits);
  try {
    await until(() => browser.mounted(), 'The page shows');
    assert(document.querySelector('.inapp-browser__progress') !== null, 'A loading page shows the moving line');
    button('Stop loading').click();
    await until(() => browser.actions.includes('stop docs'), 'Stop stops the load');
    browser.render({ ...page });
    await settle();
    assert(document.querySelector('.inapp-browser__progress') === null && button('Reload') !== null, 'A loaded page offers Reload again');
    const address = element<HTMLInputElement>('[aria-label="Web address"]');
    address.focus();
    changeInput(address, 'release');
    await until(() => document.querySelector('[role="listbox"]') !== null, 'Typing offers suggestions');
    const rows = () => [...document.querySelectorAll('[role="option"]')].map(row => row.querySelector('.address-suggest__title')?.textContent);
    // The bookmark and the visit share an address, so the visit isn't repeated.
    await until(() => rows().join() === 'Release chat,Release checklist,release', 'Open pages, then bookmarks and history once they arrive, then the search');
    assert([...document.querySelectorAll('.address-suggest__heading')].map(heading => heading.textContent).join() === 'Open pages,Bookmarks',
      'Each kind has its heading');
    assert(document.querySelector('.web-address__extras') === null, 'The copy and zoom buttons hide while typing');
    await until(() => !browser.mounted() && document.querySelector('.inapp-browser__frozen') !== null, 'The page is pictured under the list');
    const key = (value: string) => address.dispatchEvent(new KeyboardEvent('keydown', { key: value, bubbles: true, cancelable: true }));
    key('ArrowDown');
    await settle();
    assert(address.getAttribute('aria-activedescendant')?.endsWith('-0') === true, 'The arrows pick a suggestion');
    element<HTMLFormElement>('[aria-label="Open web page"]').requestSubmit();
    await until(() => browser.actions.includes('select chat'), 'Enter on an open page shows it');
    await until(() => document.querySelector('[role="listbox"]') === null && browser.mounted(), 'The list closes and the live page returns');
    address.focus();
    changeInput(address, 'release');
    await until(() => document.querySelector('[role="listbox"]') !== null, 'Typing again offers suggestions');
    key('ArrowUp');
    await settle();
    element<HTMLFormElement>('[aria-label="Open web page"]').requestSubmit();
    await until(() => browser.navigated.length === 1, 'Enter on the last suggestion searches');
    assert(browser.navigated[0][1] === 'https://www.google.com/search?q=release', `The search opens in this page: ${browser.navigated[0][1]}`);
  }
  finally { browser.dispose(); otherTabs = []; }
}

async function downloadsPanel() {
  const at = new Date(Date.now() - 3 * 60_000).toISOString();
  const file = (id: string, filename: string, state: WebDownload['state'], received: number, total: number): WebDownload =>
    ({ id, filename, url: `https://docs.example.com/${filename}`, path: `/Users/someone/Downloads/${filename}`, state, received, total, perSecond: 2_000_000, startedAt: at });
  downloads = [file('d1', 'build-logs.zip', 'progressing', 36_000_000, 120_000_000), file('d2', 'release-notes.pdf', 'completed', 21_000_000, 21_000_000),
    file('d3', 'installer.dmg', 'interrupted', 5_000_000, 90_000_000)];
  const browser = mount(page);
  try {
    await until(() => browser.mounted() && document.querySelector('.inapp-browser__ring') !== null, 'A download in progress fills the ring');
    button('Downloads').click();
    await until(() => document.querySelector('[role="dialog"][aria-label="Downloads"]') !== null, 'The downloads panel opens');
    await until(() => !browser.mounted(), 'The page is pictured under the panel');
    const status = (name: string) => [...document.querySelectorAll('.downloads-panel__row')].find(row => row.textContent?.includes(name))?.querySelector('.downloads-panel__status')?.textContent;
    assert(status('build-logs.zip') === '36 MB of 120 MB · 42 s left', `A download says how far it is: ${status('build-logs.zip')}`);
    assert(status('release-notes.pdf')?.startsWith('21 MB · docs.example.com · ') === true, `A finished one says its size and site: ${status('release-notes.pdf')}`);
    assert(status('installer.dmg') === 'Failed. Try again.', 'A failed one says so');
    button('Cancel build-logs.zip').click();
    button('Retry installer.dmg').click();
    button('Show release-notes.pdf in Finder').click();
    [...document.querySelectorAll<HTMLButtonElement>('.downloads-panel__file')].find(entry => entry.textContent?.includes('release-notes.pdf'))?.click();
    await until(() => browser.actions.length >= 4, 'Each action reaches the browser');
    assert(browser.actions.slice(-4).join() === 'cancel d1,retry d3,show d2,open file d2', `Downloads act on their file: ${browser.actions.join()}`);
    assert(element('.downloads-panel__foot').textContent?.startsWith('Saved to Downloads') === true, 'The panel says where files go');
    browser.setDownloads([file('d1', 'build-logs.zip', 'completed', 120_000_000, 120_000_000)]);
    await until(() => document.querySelector('.inapp-browser__ring') === null, 'The ring empties when nothing downloads');
    (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await until(() => document.querySelector('.downloads-panel') === null && browser.mounted() && browser.back() === 0, 'Escape closes the panel and keeps the page');
  }
  finally { browser.dispose(); downloads = []; }
}

async function sitePermissions() {
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const browser = mount({ ...page, url: 'https://chat.example.com/team', ask: { permission: 'notifications', origin: 'https://chat.example.com' } }, [], spaces);
  try {
    await until(() => document.querySelector('[role="alertdialog"]') !== null && browser.mounted(), 'The question shows as a bar with the page live');
    const top = browser.bounds()?.y ?? 0;
    assert(top >= element('.inapp-browser__bar').getBoundingClientRect().bottom, 'The bar pushes the page down instead of covering it');
    assert(element('[role="alertdialog"]').textContent?.includes('chat.example.com wants to show notifications') === true, 'The bar names the site and the question');
    button('Allow this time').click();
    await until(() => browser.actions.includes('answer docs once'), 'Allow this time answers for this page');
    browser.render({ ...page, url: 'https://chat.example.com/team', ask: null });
    await settle();
    assert(document.querySelector('[role="alertdialog"]') === null, 'The bar goes once answered');
    button('Site information').click();
    await until(() => document.querySelector('[role="dialog"][aria-label="Site information"]') !== null, 'The site button opens its panel');
    await until(() => !browser.mounted(), 'The page is pictured under the panel');
    const choice = (group: string, value: string) => [...element(`[aria-label="${group}"]`).querySelectorAll<HTMLButtonElement>('button')].find(entry => entry.textContent === value);
    await until(() => choice('Notifications', 'Allow')?.getAttribute('aria-pressed') === 'true', 'The panel shows the site\'s answers');
    choice('Location', 'Block')?.click();
    await until(() => browser.actions.includes('site https://chat.example.com geolocation block'), 'A new answer is kept for the site');
    assert(element('.site-panel').textContent?.includes('Camera and microphoneAlways blocked') === true, 'Camera and microphone stay blocked');
    assert(bareButtons(), 'Site panel buttons draw without the native button border');
    assert([...document.querySelectorAll('.site-panel .web-choices__label')].every(label => label.getClientRects().length === 0), 'A permission row names itself once');
    assert(element('.site-panel').textContent?.includes('Work space') === true, 'The panel names the page\'s space');
    assert(element('.site-panel__clear').textContent?.includes('Signs you out of chat.example.com in the Work space') === true, 'Clearing says what it signs out of');
    element<HTMLButtonElement>('.site-panel__clear').click();
    await until(() => browser.actions.includes('clear site docs') && document.querySelector('.site-panel') === null, 'Clear this site\'s data acts and closes the panel');
  }
  finally { browser.dispose(); }
  const plain = mount({ ...page, url: 'http://intranet.example.com/' });
  try {
    await until(() => document.querySelector('[aria-label="Not secure: site information"]') !== null, 'A page without https says it is not secure');
  }
  finally { plain.dispose(); }
  const local = mount({ ...page, url: 'http://localhost:3118/callback' });
  try {
    await until(() => document.querySelector('.web-address__site')?.getAttribute('aria-label') === 'Site information', 'A page on this Mac is not called not secure');
    assert(!element('.web-address__site').classList.contains('is-bad') && !document.body.textContent?.includes('Not secure'), 'A page on this Mac shows no warning');
  }
  finally { local.dispose(); }
}

async function passwords() {
  const browser = mount({ ...page, url: 'https://sso.example.com/sign-in', logins: 1, passwordOffer: { origin: 'https://sso.example.com', username: 'dev', update: false } });
  try {
    await until(() => document.querySelector('[aria-label="Save your password for sso.example.com?"]') !== null && browser.mounted(), 'A sign-in offers to save it, with the page live');
    assert(element('.inapp-browser__bar-secret').textContent === '••••••••', 'The password stays hidden');
    changeInput(element<HTMLInputElement>('.inapp-browser__bar input[aria-label="Name"]'), 'dev@example.com');
    await settle();
    button('Save').click();
    await until(() => browser.actions.includes('password docs save dev@example.com'), 'Save keeps the name as edited');
    browser.render({ ...page, url: 'https://sso.example.com/sign-in', logins: 1, passwordOffer: { origin: 'https://sso.example.com', username: 'dev', update: true } });
    await until(() => document.querySelector('[aria-label="Update your password for sso.example.com?"]') !== null, 'A changed password offers Update');
    assert(!document.body.textContent?.includes('Never for this site'), 'Update has no Never');
    browser.render({ ...page, url: 'http://github-login.example.com/sign-in', passwordWarning: { origin: 'http://github-login.example.com', savedFor: 'https://github.com' } });
    await until(() => document.querySelector('[aria-label="You used your github.com password on github-login.example.com"]') !== null && browser.mounted(),
      'A password saved for another site warns, with the page live');
    assert(document.body.textContent?.includes('If github-login.example.com only looked like github.com, change that password now.') === true, 'The warning says what to do');
    button('Change password on github.com').click();
    await until(() => browser.actions.includes('password warning docs change'), 'Change goes to the saved site');
    button('This site is fine').click();
    await until(() => browser.actions.includes('password warning docs trust'), 'This site is fine answers it');
    browser.render({ ...page, url: 'https://sso.example.com/sign-in', logins: 1, passwordOffer: null });
    button('Fill a saved password').click();
    await until(() => document.querySelector('.fill-list__login') !== null && !browser.mounted(), 'The key lists the site\'s sign-ins over a picture of the page');
    assert(element('.fill-list').textContent?.includes('Touch ID before filling') === true, 'The list says Touch ID comes first');
    element<HTMLButtonElement>('.fill-list__login').click();
    await until(() => browser.actions.includes('fill docs l1') && browser.mounted(), 'Picking a sign-in fills it and brings the page back');
    browser.requestFill(page.id);
    await until(() => document.querySelector('.fill-list') !== null, '⌥⌘\\ opens the list');
  }
  finally { browser.dispose(); }
}

async function bookmarks() {
  const browser = mount({ ...page, url: 'https://wiki.example.com/release', title: 'Release checklist', bookmarked: false });
  try {
    button('Bookmark this page').click();
    await until(() => browser.actions.includes('bookmark docs') && document.querySelector('.bookmark-box input[aria-label="Name"]') !== null && !browser.mounted(),
      'The star saves the page at once and opens its box over a picture of the page');
    await until(() => element<HTMLInputElement>('.bookmark-box input[aria-label="Name"]').value === 'Release checklist', 'The box shows the saved name');
    const folders = [...element<HTMLSelectElement>('.bookmark-box select').options].map(option => option.textContent?.trim());
    assert(folders.join() === 'Bookmarks,Runbooks,Release,New folder…', `The folder list nests and offers a new one: ${folders.join()}`);
    changeInput(element<HTMLInputElement>('.bookmark-box input[aria-label="Name"]'), 'Release steps');
    const folder = element<HTMLSelectElement>('.bookmark-box select');
    Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set?.call(folder, 'f1');
    folder.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
    button('Done').click();
    await until(() => browser.actions.includes('edit b1 {"title":"Release steps","parentId":"f1"}') && document.querySelector('.bookmark-box') === null && browser.mounted(),
      'Done keeps the new name and folder and brings the page back');
    browser.render({ ...page, url: 'https://wiki.example.com/release', title: 'Release checklist', bookmarked: true });
    assert(button('Edit bookmark').classList.contains('is-marked'), 'A saved page has a filled star');
    browser.requestBookmark(page.id);
    await until(() => document.querySelector('.bookmark-box') !== null, '⌘D opens the box');
    const navigatedBefore = browser.navigated.length;
    element<HTMLInputElement>('.bookmark-box input[aria-label="Name"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await until(() => document.querySelector('.bookmark-box') === null, 'Enter in the box closes it');
    assert(browser.navigated.length === navigatedBefore, 'Enter in the box doesn\'t send the address bar');
    browser.requestBookmark(page.id);
    await until(() => document.querySelector('.bookmark-box') !== null, '⌘D opens the box again');
    button('Remove').click();
    await until(() => browser.actions.includes('remove b1') && document.querySelector('.bookmark-box') === null, 'Remove deletes the bookmark');
  }
  finally { browser.dispose(); }
}

async function bookmarksPage() {
  const spaces = [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }];
  const browser = mount({ ...page, id: 'marks', url: '', title: 'Bookmarks', bookmarks: true }, [], spaces);
  const rows = () => [...document.querySelectorAll('.web-bookmarks .item-row')].map(row => row.getAttribute('aria-label'));
  const dialog = () => element('dialog[open]');
  try {
    await until(() => rows().join() === 'Runbooks, folder,Release checklist, wiki.example.com', 'Bookmarks lists folders first, then pages');
    element('.web-bookmarks .item-row').click();
    await until(() => rows().join() === 'Release, folder' && element('.web-bookmarks__path').textContent === 'BookmarksRunbooks', 'A folder opens with its path');
    assert(getComputedStyle(element('.web-bookmarks__path button')).backgroundColor === 'rgba(0, 0, 0, 0)', 'The path is text, not native buttons');
    button('Bookmarks', element('.web-bookmarks__path')).click();
    changeInput(element<HTMLInputElement>('[aria-label="Search bookmarks"]'), 'checklist');
    await until(() => rows().join() === 'Release checklist, wiki.example.com', 'Search finds pages in every folder');
    [...element('.web-bookmarks [aria-label="Open in"]').querySelectorAll('button')].find(choice => choice.textContent?.endsWith('Personal'))?.click();
    await settle();
    [...document.querySelectorAll<HTMLElement>('.web-bookmarks .item-row')][0].click();
    await until(() => browser.actions.includes('open https://wiki.example.com/release in personal'), 'A page opens in the space picked under Open in');
    button('Edit Release checklist').click();
    await until(() => document.querySelector('dialog[open] [aria-label="Address"]') !== null, 'Edit shows the name, address and folder');
    changeInput(element<HTMLInputElement>('[aria-label="Name"]', dialog()), 'Release steps');
    await settle();
    button('Save', dialog()).click();
    await until(() => browser.actions.includes('edit b1 {"title":"Release steps","url":"https://wiki.example.com/release","parentId":null}'), 'Save keeps the edits');
    changeInput(element<HTMLInputElement>('[aria-label="Search bookmarks"]'), '');
    await until(() => rows().length === 2, 'Clearing the search shows the top again');
    button('Delete Runbooks').click();
    await until(() => document.querySelector('dialog[open]')?.textContent?.includes('The folder is empty.') === true, 'Deleting a folder says what goes with it');
    button('Delete', dialog()).click();
    await until(() => browser.actions.includes('remove f1'), 'Delete removes the folder');
    const sources = () => [...document.querySelectorAll<HTMLElement>('dialog[open] [role="radio"]')];
    const sourceNames = () => sources().map(source => source.querySelector('.pwimp-text > span')?.textContent).join();
    button('Import from…').click();
    await until(() => sourceNames() === 'Chrome · Work,Chrome · Personal,Firefox,Safari', 'Import lists Chrome and Firefox profiles, then Safari');
    assert(sources()[0].getAttribute('aria-checked') === 'true', 'The first profile is picked');
    button('Import', dialog()).click();
    await until(() => browser.actions.includes('import chrome/Default') && document.body.textContent?.includes('Added 2 bookmarks to Chrome · Work.') === true,
      'Import brings a profile over and says how many came');
    button('Import from…').click();
    await until(() => sourceNames().endsWith('Safari'), 'Import lists the sources again');
    sources().find(source => source.textContent?.startsWith('Safari'))?.click();
    await settle();
    button('Continue', dialog()).click();
    await until(() => dialog()?.textContent?.includes('Export Browsing Data to File') === true, 'Safari shows the steps for its export');
    button('Open Safari', dialog()).click();
    await until(() => browser.actions.includes('open safari'), 'Open Safari opens it');
    button('Choose file…', dialog()).click();
    await until(() => dialog()?.querySelector('[role="alert"]')?.textContent === 'This file holds no bookmarks. In Safari, tick Bookmarks when you export.',
      'A file without bookmarks says so, without the channel name');
    button('Choose file…', dialog()).click();
    await until(() => dialog()?.textContent?.includes('Safari Export.zip also holds the other things you exported') === true,
      'A .zip holding more than bookmarks offers the Trash');
    button('Move to Trash', dialog()).click();
    await until(() => browser.actions.includes('trash') && document.body.textContent?.includes('Added 3 bookmarks to Safari.') === true,
      'Move to Trash removes the file and says how many came');
    button('New folder').click();
    await until(() => document.querySelector('dialog[open] [aria-label="Name"]') !== null, 'New folder asks for a name');
    changeInput(element<HTMLInputElement>('[aria-label="Name"]', dialog()), 'Team');
    await settle();
    button('Save', dialog()).click();
    await until(() => browser.actions.includes('folder Team null'), 'New folder goes where you are');
  }
  finally { browser.dispose(); }
}

async function besideTheApp() {
  besideNow = true;
  const outside = document.createElement('button');
  outside.textContent = 'App control';
  document.body.append(outside);
  const browser = mount({ ...page });
  try {
    await until(() => browser.mounted(), 'The page shows');
    assert(button('Show over the app').getAttribute('aria-pressed') === 'true' && document.querySelector('.inapp-browser__size') === null,
      'Beside the app, the button says so and the zoom view is gone');
    // At the page side's narrowest, the toolbar still fits one row.
    Object.assign(element('.inapp-browser-overlay').style, { left: 'auto', right: '0', width: '480px' });
    await settle();
    assert(element('.inapp-browser__toolbar').getBoundingClientRect().height < 60, `The toolbar keeps one row at 480 px (${element('.inapp-browser__toolbar').getBoundingClientRect().height}px)`);
    assert(getComputedStyle(element('.inapp-browser__back-to-app .inapp-browser__label')).display === 'none', 'Back to app shows its arrow only');
    // The fixture's window never has system focus, so focus() moves focus without firing focusin; send it as the app would.
    const focusOn = (target: HTMLElement) => { target.focus(); target.dispatchEvent(new FocusEvent('focusin', { bubbles: true })); };
    focusOn(outside);
    await until(() => appFocused, 'Main hears that focus is in the app');
    focusOn(element<HTMLInputElement>('[aria-label="Web address"]'));
    await until(() => !appFocused, 'Main hears that focus is on the page\'s side');
    focusOn(outside);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'f', metaKey: true, bubbles: true, cancelable: true }));
    await settle();
    assert(document.querySelector('.find-bar') === null, '⌘F in the app leaves the page\'s Find closed');
    const menu = document.createElement('div');
    menu.setAttribute('role', 'menu');
    const slot = element('.inapp-browser__slot').getBoundingClientRect();
    Object.assign(menu.style, { position: 'fixed', left: `${slot.left - 40}px`, top: `${slot.top + 20}px`, width: '120px', height: '80px' });
    document.body.append(menu);
    await until(() => !browser.mounted() && document.querySelector('.inapp-browser__frozen') !== null, 'An app menu over the page pictures it');
    menu.remove();
    await until(() => browser.mounted(), 'The live page comes back when the menu goes');
    button('Page menu').click();
    await until(() => document.querySelector('.page-menu') !== null, 'The page menu opens');
    button('Show over the app').click();
    await until(() => browser.actions.includes('beside false'), 'The page menu switches back over the app');
  }
  finally { besideNow = false; outside.remove(); browser.dispose(); }
}

async function pageDialogs() {
  const browser = mount({ ...page, url: 'https://accounts.example.com/signin',
    passkeyPick: { site: 'accounts.example.com', space: 'Work', accounts: [{ id: 'k1', name: 'dev@example.com', detail: '' }, { id: 'k2', name: 'release-bot', detail: '' }] } });
  try {
    await until(() => document.querySelector('[role="dialog"][aria-label="Sign in to accounts.example.com"]') !== null && !browser.mounted(), 'The passkey picker covers a picture of the page');
    assert(document.body.textContent?.includes('Passkeys saved in the Work space') === true, 'The picker names the space its passkeys are in');
    [...document.querySelectorAll<HTMLButtonElement>('.page-dialog__account')][1].click();
    await until(() => browser.actions.includes('passkey docs k2'), 'Picking a passkey answers the site');
    button('Use another way').click();
    await until(() => browser.actions.includes('passkey docs null'), 'Another way answers with no passkey');
    browser.render({ ...page, url: 'https://ci.example.com/job', passkeyPick: null, loginPrompt: { host: 'ci.example.com', realm: 'Jenkins', proxy: false, secure: true, saved: [{ id: 'l1', name: 'ci-viewer' }] } });
    await until(() => document.querySelector('[aria-label="Sign in to ci.example.com"]') !== null, 'A site\'s sign-in box shows as a dialog');
    assert(document.body.textContent?.includes('It says: “Jenkins”.') === true, 'The dialog quotes what the site says');
    element<HTMLButtonElement>('.page-dialog__account').click();
    await until(() => browser.actions.includes('login docs {"loginId":"l1"}'), 'A saved sign-in answers after Touch ID');
    const fields = [...document.querySelectorAll<HTMLInputElement>('.page-dialog__field input')];
    changeInput(fields[0], 'admin');
    changeInput(fields[1], 'secret');
    await settle();
    button('Sign in').click();
    await until(() => browser.actions.includes('login docs {"username":"admin","password":"secret","save":true}'), 'Signing in sends the name, password and Save');
    browser.render({ ...page, url: 'https://ci.example.com/job', loginPrompt: { host: 'ci.example.com', realm: '', proxy: false, secure: false, saved: [] } });
    await until(() => document.querySelector('.page-dialog__note.is-bad')?.textContent === 'Not secure: sent without encryption', 'A plain-http sign-in box warns, even on an https page');
    assert(!document.body.textContent?.includes('Save to Passwords'), 'A plain-http sign-in is not offered for saving');
    browser.render({ ...page, url: 'https://repo.internal.example.com/', loginPrompt: null, error: 'Unable to load this page: ERR_CERT_DATE_INVALID',
      certError: { host: 'repo.internal.example.com', error: 'net::ERR_CERT_DATE_INVALID', issuer: 'Example Internal CA', validUntil: '2026-11-30T00:00:00Z', fingerprint: 'x' } });
    await until(() => document.querySelector('.cert-warning') !== null, 'A bad certificate shows the warning page');
    assert(document.querySelector('.inapp-browser__start') === null, 'The warning replaces the plain error');
    assert(document.querySelector('[aria-label="Not secure: site information"]') !== null, 'The address says not secure');
    assert(!document.body.textContent?.includes('Continue to repo.internal.example.com'), 'Continuing hides under Details');
    button('Details').click();
    await until(() => document.body.textContent?.includes('Example Internal CA') === true, 'Details show the issuer and dates');
    button('Continue to repo.internal.example.com').click();
    await until(() => browser.actions.includes('continue docs'), 'Continue trusts the certificate');
    button('Go back').click();
    await until(() => browser.back() === 1, 'Go back leaves when there is nothing to go back to');
  }
  finally { browser.dispose(); }
}


async function groupRail() {
  const team = { id: 'g-team', name: 'Team chat', group: true as const };
  const slack = (id: string, url: string, title: string) => ({ ...page, id, spaceId: team.id, pinned: true, url, title, type: 'slack' as const });
  const workspaceIcon = 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" width="88" height="88"><circle cx="44" cy="44" r="44"/></svg>';
  const acme = { ...slack('acme', 'https://app.slack.com/client/T1/C1', '#release (Channel) - Acme - Slack'), workspaceIcon };
  const north = slack('north', 'https://app.slack.com/client/T2/C1', '#design (Channel) - Northwind - 3 new items - Slack');
  const side = slack('side', 'https://slack.com/signin', 'Sign in | Slack');
  const docs = { ...page, spaceId: team.id, pinned: true };
  groupNow = { space: team, pages: [acme, north, side, docs], loose: [] };
  const browser = mount(acme);
  const asked: string[] = [];
  Object.assign(window.bridge, {
    newInAppBrowserPage: async (space: string) => { asked.push(`new ${space}`); },
    addPageToGroup: async (id: string, type: string) => { asked.push(`add ${id} ${type}`); },
    removeBrowserGroupPage: async (id: string) => { asked.push(`remove ${id}`); },
    setInAppPageType: async (id: string, type: string) => { asked.push(`type ${id} ${type}`); },
  });
  const item = (host: string, label: string) => [...document.querySelectorAll<HTMLButtonElement>(`${host} [role="menuitem"]`)].find(entry => entry.textContent?.startsWith(label));
  try {
    assert(document.querySelector('.web-address') !== null, 'A group page keeps the address bar');
    assert(document.querySelector('[aria-label="Ask about this page"]') !== null && document.querySelector('[aria-label="Page menu"]') !== null, 'A group page has Ask and the page menu');
    assert(document.querySelector('[aria-label="Pin page"], [aria-label="Unpin page"], [aria-label="Close page"], [aria-label="Minimize page"]') === null,
      'A group page has no Pin and no Close');
    const tiles = [...document.querySelectorAll<HTMLButtonElement>('.group-rail__page')];
    const avatar = element<HTMLImageElement>('img', tiles[0]);
    await avatar.decode();
    assert(element('.group-rail').offsetWidth === 56 && tiles[0].offsetWidth === 40, 'The narrower rail keeps full-size workspace buttons');
    assert(avatar.getAttribute('src') === workspaceIcon && avatar.width === tiles[0].clientWidth && avatar.height === tiles[0].clientHeight, 'The workspace icon fills its tile');
    assert(tiles[1].textContent === 'N', 'A workspace without an icon uses its letter');
    avatar.dispatchEvent(new Event('error'));
    await until(() => tiles[0].textContent === 'A', 'A failed workspace image falls back to its letter');
    const names = tiles.map(tile => tile.getAttribute('aria-label')).join(' | ');
    assert(names === 'Acme · Slack · Live | Northwind · Slack · Live · 3 new | Sign in to Slack · Slack · Signed out | Docs · Plain',
      `Each tile says its name, type, state and new items: ${names}`);
    assert(tiles[0].classList.contains('is-on') && !tiles[0].classList.contains('is-unread'), 'The page in front has its dark ring');
    assert(tiles[1].classList.contains('is-unread') && tiles[2].classList.contains('is-out') && !/is-/.test(tiles[3].className), 'New items ring blue, a sign-in amber, a plain page nothing');
    assert(tiles.every(tile => !/\d/.test(tile.textContent ?? '')), 'No tile shows a number');
    assert(getComputedStyle(tiles[1]).boxShadow !== 'none', 'The ring is drawn');
    assert(element('.group-rail__count').textContent === '4 of 8', 'The rail counts its pages against the limit');
    assert(tiles.filter(tile => tile.tabIndex === 0).length === 1 && tiles[0].tabIndex === 0, 'Only the active page is in the Tab order');
    tiles[0].focus();
    tiles[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    assert(document.activeElement === tiles[1] && browser.actions.at(-1) === 'select north', 'Down moves to and opens the next page');
    button('Type: Slack, Live. Change the type').click();
    await settle();
    assert(!browser.mounted(), 'The type menu covers the page, so the native page comes down');
    item('.type-chip__menu', 'Plain')?.click();
    await until(() => asked.length === 1, 'Picking Plain changes the type');
    assert(asked[0] === 'type acme plain', `The page in front becomes plain: ${asked[0]}`);
    button('Page menu').click();
    await settle();
    assert(item('.page-menu', 'Slack')?.textContent?.includes('Read for Home') === true, 'The page menu offers the type too');
    button('Page menu').click();
    await settle();
    tiles[3].dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
    await settle();
    const slackItem = item('.group-rail__menu', 'Slack');
    assert(slackItem?.disabled === true && slackItem.textContent?.includes('Only for a slack.com address'), 'A page that isn\'t Slack can\'t be made Slack, and says why');
    item('.group-rail__menu', 'Remove from group')?.click();
    await settle();
    assert(element('.sh-confirm-dialog').textContent?.includes('The page closes'), 'Removing a plain page says it closes');
    assert(!browser.mounted(), 'The removal question covers the page, so the native page stays down');
    button('Remove page').click();
    await until(() => asked.length === 2, 'Remove page removes it');
    assert(asked[1] === 'remove docs', `The right page goes: ${asked[1]}`);
    element<HTMLButtonElement>('.group-rail__plus').click();
    await until(() => asked.length === 3, 'New page opens a page in the group, with no address to type first');
    assert(asked[2] === 'new g-team', `It opens in the group's session: ${asked[2]}`);
    const opened = { ...page, id: 'opened', spaceId: team.id, url: 'https://app.slack.com/client/T3/C1', title: '#ops (Channel) - Initech - Slack' };
    const status = { ...page, id: 'status', spaceId: team.id, url: 'https://status.example.com/', title: 'Status' };
    groupNow = { space: team, pages: [acme, north, side, docs], loose: [opened, status] };
    browser.render(opened);
    await settle();
    const loose = [...document.querySelectorAll<HTMLButtonElement>('.group-rail__page.is-loose')];
    assert(loose.map(tile => tile.getAttribute('aria-label')).join(' | ') === 'Initech · Not added | Status · Not added',
      `Pages opened here follow the group's, marked not added: ${loose.map(tile => tile.getAttribute('aria-label')).join(' | ')}`);
    assert(getComputedStyle(loose[0]).borderStyle === 'dashed' && loose[0].classList.contains('is-on'), 'A page not added is dashed, ringed while in front');
    assert(element('.group-rail__count').textContent === '4 of 8', 'Pages not added don\'t count against the limit');
    button('Add as Slack').click();
    await until(() => asked.length === 4, 'A Slack page is offered as Slack');
    assert(asked[3] === 'add opened slack', `It joins as a Slack page: ${asked[3]}`);
    browser.render(status);
    await settle();
    assert(document.querySelector('[aria-label="Pin page"]') === null, 'A page opened in a group has no Pin');
    button('Add to group').click();
    await until(() => asked.length === 5, 'Any other page is offered as plain');
    assert(asked[4] === 'add status plain', `It joins as a plain page: ${asked[4]}`);
    button('Close page').click();
    await until(() => browser.actions.includes('close status'), 'A page opened in a group can be closed');
    assert(browser.actions.at(-2) === 'select acme', `Closing it stays in the group, on its first page: ${browser.actions.slice(-2).join()}`);
    groupNow = { space: team, pages: Array.from({ length: 8 }, (_, index) => ({ ...docs, id: `p${index}` })), loose: [] };
    browser.render({ ...docs, id: 'p0' });
    await settle();
    assert(element<HTMLButtonElement>('.group-rail__plus').disabled && element('.group-rail__plus').getAttribute('title')?.includes('holds 8 pages') === true,
      'A full group greys New page and says why');
    const back = button('Back to Pull requests');
    assert(back.textContent === 'Pull requests' && (back.getAttribute('title') ?? '').startsWith('Back to Pull requests (Esc). Team chat keeps running'),
      `The way back names the place under the page: ${back.textContent} / ${back.getAttribute('title')}`);
    back.click();
    assert(browser.back() === 1, 'It hides the group');
  }
  finally {
    groupNow = null;
    browser.dispose();
  }
}

async function webHomeGroups() {
  const team = { id: 'g-team', name: 'Team chat', group: true as const };
  const reading = { id: 'g-read', name: 'Reading', group: true as const };
  const acme = { ...page, id: 'acme', spaceId: team.id, pinned: true, url: 'https://app.slack.com/client/T1/C1', title: '#release (Channel) - Acme - 2 new items - Slack', type: 'slack' as const };
  groupsNow = [{ space: team, pages: [acme], loose: [] }, { space: reading, pages: [], loose: [] }];
  const blank = { ...page, id: 'new', url: '', title: 'New page' };
  const visit = (url: string, title: string): RecentWebPage => ({ url, title, favicon: null, spaceId: 'default', visitedAt: new Date().toISOString() });
  const browser = mount(blank, [visit('https://northwind.slack.com/', 'Northwind'), visit('https://docs.example.com/release', 'Release checklist')]);
  const asked: string[] = [];
  Object.assign(window.bridge, {
    addBrowserGroup: async (name: string, pages: unknown) => { asked.push(`group ${name} ${JSON.stringify(pages)}`); return 'g-new'; },
    addBrowserGroupPage: async (id: string, url: string, type: string) => { asked.push(`add ${id} ${url} ${type}`); },
  });
  try {
    await until(() => document.querySelector('.web-groups') !== null && document.querySelector('#web-recent-title') !== null, 'The web home shows the groups above the history');
    assert(element('.web-groups__count').textContent === '2 of 5', 'It counts the groups against the limit');
    const card = button('Team chat group, 1 page · new messages');
    assert(card.querySelector('.group-row__icon.is-unread .group-tile') !== null && !/\d new/.test(card.textContent ?? ''), 'A group with new items is ringed, with no count of them');
    card.click();
    assert(browser.actions.at(-1) === 'open group g-team', 'A group\'s card opens the group');
    button('Reading group, No pages yet').click();
    assert(browser.actions.at(-1) === 'open group g-read', 'An empty group\'s card opens it too, for a New page there');
    button('Add Northwind to a group').click();
    await settle();
    const into = [...document.querySelectorAll<HTMLButtonElement>('.web-recent__add [role="menuitem"]')];
    const offered = into.map(item => item.querySelector('.page-menu__label')?.textContent).join(' | ');
    assert(offered === 'Team chat1 of 8 | Reading0 of 8 | New group…', `It offers each group with room, then a new one: ${offered}`);
    into[0].click();
    await until(() => asked.length === 1, 'Picking a group adds the page');
    assert(asked[0] === 'add g-team https://northwind.slack.com/ slack', `A Slack address joins as a Slack page: ${asked[0]}`);
    await until(() => browser.actions.includes('close new'), 'The new page closes once its page is in the group');
    element<HTMLButtonElement>('.web-groups__card.is-new').click();
    await until(() => document.querySelectorAll('.group-new__pick').length === 2, 'New group offers the pages visited lately');
    changeInput(element<HTMLInputElement>('.group-new input[placeholder="Team chat"]'), 'Release');
    for (const box of document.querySelectorAll<HTMLInputElement>('.group-new__pick input[type="checkbox"]')) box.click();
    await settle();
    assert(button('Northwind is Slack. Change the type').disabled === false && button('Release checklist is Plain').disabled, 'A ticked page shows its type; only a Slack address can change it');
    changeInput(element<HTMLInputElement>('[aria-label="Page address"]'), 'status.example.com');
    button('Add').click();
    await settle();
    assert(element('.group-new__head').textContent === 'Pages3 of 8', `A pasted address joins the ticked pages: ${element('.group-new__head').textContent}`);
    button('Create group').click();
    await until(() => asked.length === 2, 'Create group makes it with the ticked pages');
    assert(asked[1] === 'group Release [{"url":"https://status.example.com/","type":"plain"},{"url":"https://northwind.slack.com/","type":"slack"},{"url":"https://docs.example.com/release","type":"plain"}]',
      `Each page goes with its type: ${asked[1]}`);
    groupsNow = ['A', 'B', 'C', 'D', 'E'].map(name => ({ space: { id: `g-${name}`, name, group: true as const }, pages: [], loose: [] }));
    browser.render(blank);
    await settle();
    assert(element<HTMLButtonElement>('.web-groups__card.is-new').disabled, 'At five groups New group is greyed');
  }
  finally {
    groupsNow = [];
    browser.dispose();
  }
}

async function leavingGroup() {
  const fixture = createFixtureRoot();
  const team = { id: 'g-team', name: 'Team chat', group: true as const };
  const kept = { ...page, id: 'kept', spaceId: team.id, pinned: true, url: 'https://docs.example.com/', title: 'Docs' };
  const initech = { ...page, id: 'initech', spaceId: team.id, url: 'https://app.slack.com/client/T3/C1', title: '#ops (Channel) - Initech - Slack' };
  const status = { ...page, id: 'status', spaceId: team.id, url: 'https://status.example.com/', title: 'Status' };
  const blank = { ...page, id: 'blank', spaceId: team.id, url: '', title: 'New page' };
  const asked: string[] = [];
  const backTo: string[] = [];
  Object.assign(window.bridge, {
    addPageToGroup: async (id: string, type: string) => { asked.push(`add ${id} ${type}`); },
    closeInAppBrowserTab: async (id: string) => { asked.push(`close ${id}`); },
  });
  const render = (shown: string | null, loose: InAppBrowserTab[]) => flushSync(() => fixture.root.render(
    <LeaveGroup groups={[{ space: team, pages: [kept], loose }]} shown={shown} onBack={id => backTo.push(id)} onError={() => {}} />));
  try {
    render(team.id, [initech, status, blank]);
    await settle();
    assert(document.querySelector('.sh-confirm-dialog') === null, 'Nothing asks while the group is shown');
    render(null, [initech, status, blank]);
    await until(() => document.querySelector('.sh-confirm-dialog') !== null, 'Leaving a group with pages not added asks about them');
    assert(element('.sh-confirm-dialog__title').textContent === 'Add pages to Team chat?', `It names the group: ${element('.sh-confirm-dialog__title').textContent}`);
    const rows = [...document.querySelectorAll('.group-new__pick')].map(row => `${row.querySelector('.group-new__pick-text > span')?.textContent} ${row.querySelector('.type-chip')?.textContent}`).join(' | ');
    assert(rows === 'Initech Slack | Status Plain', `A New page with no address isn't listed; a Slack page starts as Slack: ${rows}`);
    assert(button('Add 2 pages') !== undefined, 'Every page starts ticked');
    document.querySelectorAll<HTMLInputElement>('.group-new__pick input[type="checkbox"]')[1].click();
    await settle();
    button('Add page').click();
    await until(() => asked.length === 3, 'The ticked page joins and the rest close');
    assert(asked.join() === 'add initech slack,close status,close blank', `Each page gets its answer: ${asked.join()}`);
    await until(() => document.querySelector('.sh-confirm-dialog') === null, 'The box closes');
    render(team.id, [status]);
    render(null, [status]);
    await until(() => document.querySelector('.sh-confirm-dialog') !== null, 'Leaving again asks again');
    button('Back to group').click();
    await until(() => document.querySelector('.sh-confirm-dialog') === null, 'Back to group closes the box');
    assert(backTo.join() === team.id && asked.length === 3, 'Back to group goes back with the pages still open');
    render(team.id, [blank]);
    render(null, [blank]);
    await until(() => asked.length === 4, 'A New page that never got an address closes without asking');
    assert(asked[3] === 'close blank' && document.querySelector('.sh-confirm-dialog') === null, 'Nothing asks about it');
  }
  finally { fixture.dispose(); }
}

export const run = () => runScenarios([
  ['The passkey picker, a site\'s sign-in box and the certificate warning show in the page area and answer through main', pageDialogs],
  ['A sign-in offers to save it in a bar, a changed one offers Update, and the key fills a saved one', passwords],
  ['The star bookmarks a page at once, and its box renames, moves and removes it', bookmarks],
  ['Beside the app, keys and Find follow focus, an app menu over the page pictures it, and the menu switches back', besideTheApp],
  ['The Bookmarks page opens folders, searches, opens in a space, edits, deletes, imports from Chrome, Firefox or a Safari file and makes folders', bookmarksPage],
  ['A site\'s question is a bar that pushes the page down; the site button shows and changes its answers', sitePermissions],
  ['The downloads button shows progress; its panel opens, cancels, retries, shows and opens files over a picture of the page', downloadsPanel],
  ['The address bar suggests open pages, history and a search, with the page pictured beneath; a loading page offers Stop', suggestions],
  ['The page menu freezes the page, closes on Escape, copies, prints, pops out and finds; the address resets zoom', pageMenu],
  ['History lists 30 days by day, searches, filters by space, opens visits in their space and clears a range', historyPage],
  ['With two spaces, a New page picks its space and the toolbar names it', spaces],
  ['Browser Find targets its page, stays above the native surface, and handles Escape and tab changes', browserFind],
  ['New pages focus the address field, search plain words, and enable page controls after navigation', blankPage],
  ['New pages list the pages opened lately, fold a long list, reopen a chosen page and clear', recentPages],
  ['A private page says so, has no Pin, Ask or Pop out, opens another, and its New page lists no History', privatePage],
  ['A group\'s pages sit in a rail with rings for new items, sign-ins and the page in front; type and remove work from it, and a page opened there is added from its toolbar', groupRail],
  ['Leaving a group asks which pages opened there to add, with their types, and closes the rest', leavingGroup],
  ['The web home lists the groups, opens one, even an empty one, adds a history page to a group and makes a group from ticked pages', webHomeGroups],
  ['Attach picture holds the page still to drag a box, scrolls to 3 screens, takes the visible part on Return, and Attach page text reads the page',
    attachPage],
]);
