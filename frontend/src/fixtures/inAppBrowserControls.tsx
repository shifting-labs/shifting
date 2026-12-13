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
import type { BrowserGroup } from '../BrowserGroup';
import { assert, button, changeInput, element, runScenarios, settle, until } from './harness';
import { createFixtureRoot } from './reactFixture';
import '../index.css';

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
      onBeside={on => { actions.push(`beside ${on}`); }} error={null} onError={onError} onBack={onBack}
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
    listChromeProfiles: async () => [{ dir: 'Default', name: 'Work' }, { dir: 'Profile 1', name: 'Personal' }],
    importChromeBookmarks: async dir => { actions.push(`import ${dir}`); return { added: 2 }; },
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
    assert(element('.inapp-browser__slot').textContent?.includes('New page') ?? false, 'A new page has a local start prompt');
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
    await until(() => document.querySelector('.web-recent') === null, 'Clear empties the list');
    assert(browser.actions[2] === 'clear since every' && (element('.inapp-browser__start').textContent?.includes('New page') ?? false), 'A cleared list returns the start prompt');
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
    assert(document.body.textContent?.includes('If this page isn\'t really github.com, change that password now.') === true, 'The warning says what to do');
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
    button('Import from Chrome…').click();
    await until(() => document.querySelector('dialog[open] input[type="radio"]') !== null, 'Import lists the Chrome profiles');
    button('Import', dialog()).click();
    await until(() => browser.actions.includes('import Default') && document.body.textContent?.includes('Added 2 bookmarks to Chrome · Work.') === true,
      'Import brings a profile over and says how many came');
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


async function groupToolbar() {
  const slack = { id: 'g-slack', name: 'Slack', group: true as const };
  const acme = { ...page, id: 'acme', spaceId: slack.id, pinned: true, url: 'https://app.slack.com/client/T1/C1', title: '#release (Channel) - Acme - Slack', type: 'slack' as const };
  const side = { ...page, id: 'side', spaceId: slack.id, pinned: true, url: 'https://slack.com/signin', title: 'Sign in | Slack', type: 'slack' as const };
  groupNow = { space: slack, pages: [acme, side] };
  const browser = mount(acme);
  const asked: string[] = [];
  Object.assign(window.bridge, {
    addBrowserGroupPage: async (id: string, url: string, type: string) => { asked.push(`add ${id} ${url} ${type}`); },
    removeBrowserGroupPage: async (id: string) => { asked.push(`remove ${id}`); },
  });
  try {
    assert(document.querySelector('.web-address') === null, 'A group page shows its tabs in place of the address bar');
    assert(document.querySelector('[aria-label="Pin page"], [aria-label="Unpin page"], [aria-label="Ask about this page"], [aria-label="Page menu"]') === null,
      'A group page has no Pin, Ask or page menu');
    const names = [...document.querySelectorAll('.group-tab__name')].map(name => name.textContent).join(', ');
    assert(names === 'Acme, Sign in to Slack, Settings', `Each tab is named for its workspace, or its sign-in, then Settings: ${names}`);
    assert(element('.group-tab.is-on [role="img"]').getAttribute('aria-label') === 'Live', 'The page in front is live');
    assert(document.querySelectorAll('[role="img"][aria-label="Signed out"]').length === 1, 'A page on Slack\'s sign-in says it is signed out');
    element<HTMLButtonElement>('.group-tab:not(.is-on) .group-tab__page').click();
    assert(browser.actions.at(-1) === 'select side', 'A tab opens its page');
    button('Add a page').click();
    await settle();
    const address = element<HTMLInputElement>('input[aria-label="Address"]');
    const picked = () => element('.group-add [role="radio"][aria-checked="true"]').textContent ?? '';
    changeInput(address, 'northwind.slack.com');
    await settle();
    assert(picked().startsWith('Slack'), `A Slack address starts as a Slack page: ${picked()}`);
    changeInput(address, 'status.example.com');
    await settle();
    assert(picked().startsWith('Plain'), `Any other address starts plain: ${picked()}`);
    const slackChoice = [...document.querySelectorAll<HTMLButtonElement>('.group-add [role="radio"]')].find(choice => choice.textContent?.startsWith('Slack'));
    assert(slackChoice?.disabled === true, 'Slack is offered only for a Slack address');
    button('Add page').click();
    await until(() => asked.length === 1, 'Add page adds the page');
    assert(asked[0].startsWith('add g-slack https://status.example.com') && asked[0].endsWith(' plain'), `It is added as a plain page: ${asked[0]}`);
    button('Remove Acme').click();
    await settle();
    assert(element('.sh-confirm-dialog').textContent?.includes('moves to checks every 15 minutes'), 'Removing a live page says it moves to checks');
    button('Remove page').click();
    await until(() => asked.length === 2, 'Remove page removes it');
    assert(asked[1] === 'remove acme', 'The right page goes');
    button('Back to app').click();
    assert(browser.back() === 1, 'Back to app hides the group');
  }
  finally {
    groupNow = null;
    browser.dispose();
  }
}

async function groupSettings() {
  const slack = { id: 'g-slack', name: 'Slack', group: true as const };
  const acme = { ...page, id: 'acme', spaceId: slack.id, pinned: true, url: 'https://app.slack.com/client/T1/C1', title: '#release (Channel) - Acme - Slack', type: 'slack' as const };
  groupNow = { space: slack, pages: [acme] };
  const workspace = (team: string, name: string, live: boolean) => ({ team, name, url: `https://${name.toLowerCase()}.slack.com/`, live, mentions: [] as { id: string; handle: string }[],
    everyMinutes: 15, dms: 'EVERY_MESSAGE' as const, mpims: 'MENTIONS' as const, channels: {} as Record<string, { reach: 'EVERY_MESSAGE' | 'MENTIONS' | 'CATCH_UP' | 'OFF'; days: string[] }>,
    checkedAt: null as string | null });
  const acmeView = { ...workspace('T1', 'Acme', true), mentions: [{ id: 'S1', handle: 'release-crew' }] };
  const changes: string[] = [];
  const browser = mount(acme);
  Object.assign(window.bridge, {
    getSlackGroupSettings: async () => [acmeView, workspace('T2', 'Globex', false)],
    listSlackGroupChannels: async (team: string) => team === 'T1'
      ? [{ id: 'C1', name: 'release', private: false }, { id: 'C2', name: 'random', private: false }, { id: 'C3', name: 'oncall', private: true }] : [],
    updateSlackGroupSettings: async (team: string, change: unknown) => {
      changes.push(`${team} ${JSON.stringify(change)}`);
      const channels = (change as { channels?: Record<string, { reach: 'EVERY_MESSAGE' | 'MENTIONS' | 'CATCH_UP' | 'OFF'; days: string[] }> }).channels ?? {};
      Object.assign(acmeView.channels, channels);
    },
  });
  try {
    assert(browser.mounted(), 'The page shows first');
    button('Settings').click();
    await until(() => document.querySelector('.sgs-trow [aria-label="Select release"]') !== null, 'Settings reads the workspaces and channels');
    assert(!browser.mounted(), 'The native page comes down while Settings shows');
    assert(element('.group-tab.is-on').textContent === 'Settings', 'Settings is the tab in front');
    assert(element('.sgs-workspace.is-on').textContent?.includes('Live'), 'A workspace with a page is live');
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
    assert(bareButtons(), 'Settings\' buttons keep no native frame');
    element<HTMLButtonElement>('.group-tab__page').click();
    await settle();
    assert(document.querySelector('.sgs') === null && browser.mounted(), 'Picking a page shows it again');
  }
  finally {
    groupNow = null;
    browser.dispose();
  }
}

export const run = () => runScenarios([
  ['The passkey picker, a site\'s sign-in box and the certificate warning show in the page area and answer through main', pageDialogs],
  ['A sign-in offers to save it in a bar, a changed one offers Update, and the key fills a saved one', passwords],
  ['The star bookmarks a page at once, and its box renames, moves and removes it', bookmarks],
  ['Beside the app, keys and Find follow focus, an app menu over the page pictures it, and the menu switches back', besideTheApp],
  ['The Bookmarks page opens folders, searches, opens in a space, edits, deletes, imports from Chrome and makes folders', bookmarksPage],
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
  ['A group page shows its group\'s tabs with how each stands, adds a page with a warning when it isn\'t Slack, and removes one', groupToolbar],
  ['A Slack group\'s Settings tab takes the page\'s place, shows each workspace\'s schedule and saves channel rules one at a time or many', groupSettings],
  ['Attach picture holds the page still to drag a box, scrolls to 3 screens, takes the visible part on Return, and Attach page text reads the page',
    attachPage],
]);
