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
import { app, BrowserWindow, clipboard, dialog, ipcMain, Menu, nativeImage, session as sessions, shell, systemPreferences, webContents, WebContentsView, type IpcMainInvokeEvent, type NativeImage, type Rectangle, type Session, type WebContents } from 'electron';
import fs from 'node:fs';
import path from 'node:path';
import { randomUUID } from 'node:crypto';
import type { Bookmark, BookmarkFileImport, BookmarkSource, BrowserPasswordImport, BrowserSpace, InAppBrowserState, InAppBrowserTab, MarkedText, PasswordSource, PageType, PermissionChoice, RecentWebPage, SitePermission, SiteSettings, WebPageRead } from './types';
import { BrowserSpaces, FIRST_SPACE, partitionOf } from './browserSpaces';
import { allowsAppCall } from './appPage';
import { fitsType, GROUP_PAGE_LIMIT, isPageType, PAGE_TYPES, typeFor } from './browserGroups';
import { BrowserDownloads } from './browserDownloads';
import { BrowserPasswords, pwnedPasswords, type SavedLogin } from './browserPasswords';
import { bookmarkFile } from './bookmarkFile';
import { BrowserBookmarks } from './browserBookmarks';
import { chromeBookmarks, chromeProfiles } from './chromeBookmarks';
import { browserSecret, chromiumKey, passwordSources, profileLogins, sourceOf } from './chromiumPasswords';
import { firefoxBookmarks, firefoxProfiles } from './firefoxBookmarks';
import { askOwner } from './macOwner';
import { importedLogins } from './passwordCsv';
import { ASKED, BrowserPermissions, originOf } from './browserPermissions';
import { BrowserZoom, nextZoom } from './browserZoom';
import { LinkStatus } from './linkStatus';
import { openInOtherBrowser, otherBrowsers } from './otherBrowsers';
import { contextMenuEntries, type MenuEntry } from './pageContextMenu';
import { markdownLink } from './markdownLink';
import { DEFAULT_SLEEP_MINUTES, SHORT_MEMORY_SLEEP_MINUTES, SLEEP_MINUTES } from './pageSleep';
import { PrivateJsonFile, writePrivateJson } from './privateFile';
import { RecentWebPages, safeToKeep, type HistoryRange } from './recentWebPages';
import { signInAddress, withoutSecrets } from './webPageRules';
import { PAGE_NOTE, fileSize, pageTitle, type PageLink } from './agents/pageBlocks';
import { changePasswordAddress, faviconUrl, host, httpsFirst, isNewWebPage, normalizeWebAddress, onThisMac } from './webAddress';

type LivePageWatcher = (contents: WebContents, groupId: string, setIcon?: (icon: string | undefined) => void) => void;

type Tab = {
  state: InAppBrowserTab; view: WebContentsView | null; loadVersion: number; committedUrl: string; closing: false | 'user' | 'unused'; visit?: NodeJS.Timeout;
  reopen?: ClosedPage | null;
  /** A video or other element of the page is full screen, so the page fills the window. */
  fullScreen?: boolean;
  /** Opened to show GitHub's own page, so its pull request and issue links stay web pages. */
  githubWeb?: boolean;
  /** When the page was last in front. */
  usedAt: number;
  /** The user entered text or the page reported unsaved changes since the last navigation. */
  typed?: boolean;
  /** Sign-in windows the page opened that are still open. */
  popups?: Set<BrowserWindow>;
  /** A sleeping page's history, loaded again when it is picked. */
  asleep?: Electron.RestoreOptions | null;
};

/**
 * A github.com page Shifting shows itself: a pull request, also on its files, commits or checks tab, or an issue of a
 * `watched` repository. A link to a comment (with a #fragment) stays a web page.
 */
export function gitHubLink(url: string, watched: ReadonlySet<string>): boolean {
  try {
    const { protocol, hostname, pathname, hash } = new URL(url);
    if (protocol !== 'https:' || !['github.com', 'www.github.com'].includes(hostname.toLowerCase()) || hash) return false;
    const issue = /^\/([^/]+\/[^/]+)\/issues\/[1-9]\d*\/?$/.exec(pathname);
    return issue !== null ? watched.has(issue[1].toLowerCase()) : /^\/[^/]+\/[^/]+\/pull\/[1-9]\d*(?:\/(?:files|commits|checks))?\/?$/.test(pathname);
  }
  catch { return false; }
}

/** What a key does to the page in front; see the Keyboard shortcuts page. */
export type PageKey = 'fill' | 'bookmark' | 'find' | 'ask' | 'new' | 'close' | 'reload' | 'hard-reload' | 'back' | 'forward'
  | 'zoom-in' | 'zoom-out' | 'zoom-reset' | 'print' | 'inspect' | 'copy-link' | `page-${number}`;

/** The page key an input means, by physical key so ⌥ and keyboard layouts don't change it. */
export function pageKey(input: Pick<Electron.Input, 'type' | 'code' | 'meta' | 'shift' | 'control' | 'alt'>): PageKey | null {
  if (input.type !== 'keyDown') return null;
  const { code, meta, shift, control, alt } = input;
  if ((meta || control) && !alt && !shift && code === 'KeyF') return 'find';
  if (!meta || control) return null;
  // ⌘1–⌘9 belong to the column's places, so pages take ⌥⌘1–⌥⌘9.
  const digit = /^Digit([1-9])$/.exec(code)?.[1];
  if (alt) return shift ? null : code === 'ArrowLeft' ? 'back' : code === 'ArrowRight' ? 'forward' : code === 'KeyI' ? 'inspect' : code === 'Backslash' ? 'fill' : digit ? `page-${Number(digit)}` : null;
  if (shift) return code === 'KeyC' ? 'copy-link' : code === 'KeyR' ? 'hard-reload' : code === 'Equal' ? 'zoom-in' : code === 'KeyA' ? 'ask' : null;
  const keys: Record<string, PageKey> = {
    KeyT: 'new', KeyW: 'close', KeyR: 'reload', BracketLeft: 'back', BracketRight: 'forward',
    Equal: 'zoom-in', Minus: 'zoom-out', Digit0: 'zoom-reset', KeyP: 'print', KeyD: 'bookmark',
  };
  return keys[code] ?? null;
}
type SavedTab = Pick<InAppBrowserTab, 'id' | 'url' | 'title' | 'name' | 'favicon' | 'pinned' | 'spaceId' | 'type'> & { usedAt?: number };
type PageSettings = { sleepAfterMinutes: number | null; closeUnusedPages: boolean };
function savedPageSettings({ sleepAfterMinutes: minutes, closeUnusedPages }: Record<string, unknown>): PageSettings {
  return {
    sleepAfterMinutes: minutes === null || typeof minutes === 'number' && SLEEP_MINUTES.includes(minutes) ? minutes : DEFAULT_SLEEP_MINUTES,
    closeUnusedPages: closeUnusedPages !== false,
  };
}
/** A closed page and its back history, kept so ⇧⌘T can bring it back. */
type ClosedPage = Pick<InAppBrowserTab, 'title' | 'name' | 'favicon' | 'spaceId'> & Electron.RestoreOptions & { index: number };

/** The most of a page's selected text Ask quotes. */
const QUOTE_LIMIT = 2_000;
/** An isolated world of Shifting's own, apart from the sign-in preload's. */
const QUOTE_WORLD = 1_001;
const READ_WORLD = 1_002;
const SIGN_IN_PRELOAD = 'shifting-sign-in';
/** About six pages of a book: what Ask sends of one page, cut at a paragraph. */
export const PAGE_TEXT_LIMIT = 24_000;
/** Reads a page, but never one that holds a password field, nor a PDF; of any other page it gives what `found` returns. */
const readPageScript = (found: string) => `(() => {
  const visible = input => input.getClientRects().length > 0 && !input.disabled;
  const password = [...document.querySelectorAll('input[type="password"]')].some(visible);
  const pdf = document.contentType === 'application/pdf';
  if (password || pdf || !document.body) return { password, pdf };
  ${found}
})()`;
// ponytail: a page's first 200,000 characters cross from the page; Ask sends far fewer anyway.
/** For Ask: the page's visible text, up to a limit, with its headings. */
const READ_FOR_ASK = readPageScript(`
  const headings = [...document.querySelectorAll('h1, h2, h3')].map(heading => heading.innerText.trim().slice(0, 300)).filter(Boolean).slice(0, 500);
  return { password, pdf, text: document.body.innerText.slice(0, 200000), headings };`);
/** The most text a page attaches to a task, in characters. */
const PAGE_TEXT_MAX = 20 * 1024 * 1024;
/** The longest address a link brings along; the tool with which an agent opens one takes no longer name. */
const LINK_ADDRESS_MAX = 2_000;
// ponytail: a page's first 10,000 links count, so that a page can't send main an endless list.
/**
 * For a task: the visible text, only of the page's main part when most of it is there, so that it doesn't start with the site's menu; and the
 * links outside the site's own bars. A header or footer inside an article belongs to the article.
 */
const READ_FOR_TASK = readPageScript(`
  const shown = selector => [...document.querySelectorAll(selector)].filter(each => each.checkVisibility());
  const letters = text => text.replace(/\\s+/g, '').length;
  const whole = document.body.innerText;
  const articles = shown('article');
  const main = [...shown('main, [role="main"]'), ...(articles.length === 1 ? articles : [])].map(each => each.innerText)
    .find(text => letters(text) * 2 >= letters(whole));
  const bars = 'nav, [role="navigation"], [role="banner"], [role="contentinfo"], [role="menu"], [role="menubar"], [role="toolbar"], '
    + ':is(header, footer):not(:is(main, article, aside, section, [role="main"]) *)';
  const words = link => [link.innerText, link.ariaLabel, link.title, link.querySelector('img')?.alt]
    .map(text => (text ?? '').replace(/\\s+/g, ' ').trim().slice(0, 200).trimEnd()).find(Boolean) ?? '';
  const links = [...document.querySelectorAll('a[href]')].filter(link => /^https?:/.test(link.href) && link.href.length <= ${LINK_ADDRESS_MAX}
    && link.checkVisibility({ visibilityProperty: true }) && link.closest(bars) === null).slice(0, 10000);
  return { password, pdf, text: (main ?? whole).slice(0, ${PAGE_TEXT_MAX + 1}), links: links.map(link => [link.href, words(link)]) };`);
const PAGE_LOAD_MS = 10_000;
/** A picture runs at most this many screens tall: models shrink a taller one until its words can't be read. */
const PICTURE_SCREENS = 3;
/** The task composer's own limit for one picture. */
const PICTURE_BYTES = 10 * 1024 * 1024;

/** What a page attaches to a task: a picture, or its text with the links it shows, and where it came from. */
export type PageAttachment = { name: string; title: string; url: string } & ({ kind: 'picture'; png: Buffer } | { kind: 'text'; text: string; links: PageLink[] });

/** A file name from the page's title, else its host: "release.yml · Run #42" becomes "release-yml-run-42". */
export function pageFileName(title: string, url: string): string {
  const slug = (text: string) => text.toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40).replace(/-+$/, '');
  return slug(title) || slug(URL.parse(url)?.host ?? '') || 'page';
}

/** The line that tells the agent where a page's text came from: before the text itself, or naming the file it went to. */
export function textLine(page: Pick<PageAttachment, 'title' | 'url'>, file?: { path: string; bytes: number }): string {
  const from = `Text of “${pageTitle(page)}” from ${page.url}`;
  if (!file) return `${from}. ${PAGE_NOTE}`;
  return `${from}, saved as ${file.path} (${fileSize(file.bytes)}). Read the parts you need. ${PAGE_NOTE}`;
}

/** The line that tells the agent where a picture came from, and which attached picture it is. */
export function pictureLine(page: Pick<PageAttachment, 'title' | 'url' | 'name'>): string {
  return `Picture of “${pageTitle(page)}” from ${page.url}, attached as ${page.name}. ${PAGE_NOTE}`;
}

/** The page from where it is scrolled, up to 3 screens tall, in CSS pixels; only the screen when the debugger is taken, as by an inspector. */
async function tallPicture(contents: WebContents): Promise<{ image: NativeImage; width: number; height: number; screen: number }> {
  const debug = contents.debugger;
  if (!debug.isAttached()) {
    try {
      debug.attach('1.3');
      try {
        const metrics = await debug.sendCommand('Page.getLayoutMetrics') as { cssLayoutViewport: { pageX: number; pageY: number; clientWidth: number; clientHeight: number }; cssContentSize: { height: number } };
        const view = metrics.cssLayoutViewport;
        const height = Math.max(view.clientHeight, Math.min(view.clientHeight * PICTURE_SCREENS, metrics.cssContentSize.height - view.pageY));
        const { data } = await debug.sendCommand('Page.captureScreenshot', {
          format: 'png', captureBeyondViewport: true, clip: { x: view.pageX, y: view.pageY, width: view.clientWidth, height, scale: 1 },
        }) as { data: string };
        return { image: nativeImage.createFromBuffer(Buffer.from(data, 'base64')), width: view.clientWidth, height, screen: view.clientHeight };
      }
      finally { debug.detach(); }
    }
    catch (error) { console.warn('Unable to picture the page past the screen', error); }
  }
  const image = await contents.capturePage();
  const size: unknown = await contents.executeJavaScriptInIsolatedWorld(READ_WORLD, [{ code: '[innerWidth, innerHeight]' }]).catch(() => null);
  const [width, height] = Array.isArray(size) && size.every(value => typeof value === 'number' && value > 0) ? size as number[] : [image.getSize().width, image.getSize().height];
  return { image, width, height, screen: height };
}

/** The picked box, kept inside the held picture. */
function pickedArea(value: unknown, bounds: { width: number; height: number }): { x: number; y: number; width: number; height: number } {
  const { x, y, width, height } = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  if (![x, y, width, height].every(part => typeof part === 'number' && Number.isFinite(part))) throw new Error('Invalid area.');
  const left = Math.min(Math.max(x as number, 0), bounds.width);
  const top = Math.min(Math.max(y as number, 0), bounds.height);
  const area = { x: left, y: top, width: Math.min(width as number, bounds.width - left), height: Math.min(height as number, bounds.height - top) };
  if (area.width < 1 || area.height < 1) throw new Error('Pick a larger area.');
  return area;
}

/** How many closed pages ⇧⌘T can bring back, newest first. */
const CLOSED_PAGES = 10;

/** How long a page stays open before it counts as visited. */
const VISIT_MS = 2_000;
const SLEEP_CHECK_MS = 60_000;
const CLOSE_UNUSED_MS = 48 * 60 * 60_000;
/** How long Settings shows and copies passwords without asking again after the owner allowed one. */
const ALLOW_MS = 60_000;
/** How long a copied password stays on the clipboard. */
const CLIPBOARD_MS = 60_000;
/** How long an https address tried in place of an http one may take to answer before the page loads the http one. */
const HTTPS_WAIT_MS = 3_000;

const LOCAL_NETWORK_PERMISSIONS = new Set(['local-network-access', 'local-network', 'loopback-network']);

// Okta FastPass signs in through Okta Verify's localhost listener, which Chromium gates behind local network access.
// ponytail: okta.com hosts only; Okta custom sign-in domains still fall back to "Verify with something else".
function oktaLocalNetwork(permission: string, url: unknown): boolean {
  if (!LOCAL_NETWORK_PERMISSIONS.has(permission) || typeof url !== 'string') return false;
  try {
    const { protocol, hostname } = new URL(url);
    return protocol === 'https:' && hostname.endsWith('.okta.com');
  }
  catch { return false; }
}

// Copy buttons and video players need these; neither reaches beyond the page.
const PAGE_PERMISSIONS = new Set(['clipboard-sanitized-write', 'fullscreen']);

/** Decides the permissions a site asks the user for: notifications and location. */
type Asker = {
  check(contents: WebContents | null, permission: SitePermission, origin: string): boolean;
  request(contents: WebContents, permission: SitePermission, origin: string): Promise<boolean>;
  /** Shows Shifting's passkey picker over the page; false when the request comes from no page here. */
  pickPasskey(contents: WebContents | undefined, details: Electron.SelectWebauthnAccountDetails, callback: (credentialId?: string | null) => void): boolean;
};
// The browser registers itself; every page session and pop-out window shares the one set of answers.
let asker: Asker | null = null;

function allowed(permission: string, url: unknown): boolean {
  return PAGE_PERMISSIONS.has(permission) || oktaLocalNetwork(permission, url);
}

// ponytail: one question at a time; a page that keeps asking after Cancel still gets one sheet per try.
let askingExternal = false;

async function ask(contents: WebContents | null, options: Electron.MessageBoxOptions): Promise<number> {
  const window = (contents && BrowserWindow.fromWebContents(contents)) ?? BrowserWindow.getFocusedWindow();
  return (await (window ? dialog.showMessageBox(window, options) : dialog.showMessageBox(options))).response;
}

/** Links such as zoommtg: or slack: hand off to another app, so the user decides each one. */
async function confirmExternal(contents: WebContents | null, externalUrl: unknown, requestingUrl: unknown): Promise<boolean> {
  if (askingExternal || typeof externalUrl !== 'string') return false;
  // Only right after a click or key, as for a pop-up, so a page can't raise the question by itself or again after Cancel.
  if (contents === null || Date.now() - (lastInput.get(contents) ?? Number.NEGATIVE_INFINITY) >= ACTIVATION_MS) return false;
  lastInput.delete(contents);
  const name = app.getApplicationNameForProtocol(externalUrl);
  if (!name) return false;
  const site = URL.parse(String(requestingUrl))?.host || 'This page';
  askingExternal = true;
  try {
    return await ask(contents, {
      type: 'question', message: `Open ${name}?`, detail: `${site} wants to open this link in ${name}.`, buttons: ['Open', 'Cancel'], defaultId: 1, cancelId: 1,
    }) === 0;
  }
  finally { askingExternal = false; }
}

/** The sessions web pages run in, each recorded when its permissions are limited. */
const pageSessions = new WeakSet<Session>();

/** The app's own pages get their bridges. A browser tab may only report a sign-in or a keyboard shortcut. */
export function refusePageCalls(ipc: Electron.IpcMain): void {
  const handle = ipc.handle.bind(ipc);
  const on = ipc.on.bind(ipc);
  ipc.handle = (channel, listener) => handle(channel, (event, ...args) => {
    if (!allowsAppCall(event, channel)) throw new Error('Web pages can\'t make this call.');
    return listener(event, ...args);
  });
  ipc.on = (channel, listener) => on(channel, (event, ...args) => {
    const report = channel === 'browser:sign-in' || channel === 'browser:search' || channel === 'browser:address';
    if (report ? pageSessions.has(event.sender.session) : allowsAppCall(event, channel)) listener(event, ...args);
  });
}

/** Electron grants browser permissions by default; remote pages get only the few that stay inside the page. */
export function limitBrowserPermissions(session: Session): void {
  pageSessions.add(session);
  // A private page refuses notifications and location without asking, since an answer would have to be kept.
  const asks = session.isPersistent();
  session.setPermissionCheckHandler((contents, permission, origin) => {
    const site = originOf(origin);
    return allowed(permission, origin) || (asks && ASKED.includes(permission as SitePermission) && site !== null && asker?.check(contents, permission as SitePermission, site) === true);
  });
  session.setPermissionRequestHandler((contents, permission, callback, details) => {
    const site = originOf(details.requestingUrl);
    if (ASKED.includes(permission as SitePermission) && !asks) return callback(false);
    if (ASKED.includes(permission as SitePermission) && site !== null && asker) {
      return void asker.request(contents, permission as SitePermission, site).then(callback, () => callback(false));
    }
    if (permission !== 'openExternal') return callback(allowed(permission, details.requestingUrl));
    const externalUrl = 'externalURL' in details ? details.externalURL : undefined;
    void confirmExternal(contents, externalUrl, details.requestingUrl).then(callback, () => callback(false));
  });
  // Every tab shares the session, so it gets one listener. Without one, a site with several passkeys, such as two
  // GitHub accounts, fails the sign-in.
  if (session.listenerCount('select-webauthn-account') > 0) return;
  session.on('select-webauthn-account', (_event, details, callback) => {
    const contents = details.frame ? webContentsOf(details.frame) : undefined;
    if (asker?.pickPasskey(contents, details, callback)) return;
    // A pop-out window has no page in the rail to draw on, so it asks in a macOS sheet.
    const { relyingPartyId, accounts } = details;
    const buttons = [...accounts.map(account => account.name || account.displayName || 'Passkey'), 'Cancel'];
    void ask(null, { type: 'question', message: 'Choose a passkey', detail: `Sign in to ${relyingPartyId} as:`, buttons, defaultId: 0, cancelId: accounts.length })
      .then(response => callback(accounts[response]?.credentialId), () => callback());
  });
}

// Electron has no pop-up blocker, so this is its rule: like Chromium's user activation, a click or key lets the page open
// one window or page within 5 seconds.
const ACTIVATION_MS = 5_000;
const ACTIVATING = new Set(['mouseDown', 'rawKeyDown', 'keyDown', 'touchStart', 'gestureTap']);
/** When each page or window last had a click or key, for asks a page may make only after one. */
const lastInput = new WeakMap<WebContents, number>();

/** A key that types into the page, or ⌘V; a shortcut key such as j or k counts too, which only keeps a page awake longer. */
function typing(input: Electron.InputEvent): boolean {
  const command = input.modifiers?.some(key => key === 'meta' || key === 'command' || key === 'cmd' || key === 'control' || key === 'ctrl') ?? false;
  if (input.type === 'char') return !command;
  return input.type === 'rawKeyDown' && command && (input as Electron.KeyboardInputEvent).keyCode?.toLowerCase() === 'v';
}

/** Whether the page was just clicked or typed in; asking uses that input up. */
export function userActivation(contents: WebContents): () => boolean {
  let at = Number.NEGATIVE_INFINITY;
  contents.on('input-event', (_event, input) => {
    if (!ACTIVATING.has(input.type)) return;
    at = Date.now();
    lastInput.set(contents, at);
  });
  return () => {
    const active = Date.now() - at < ACTIVATION_MS;
    at = Number.NEGATIVE_INFINITY;
    return active;
  };
}

/** An ordinary window, with its title bar and its close button, whatever the page asked for. */
const PLAIN_WINDOW = {
  frame: true, titleBarStyle: 'default', transparent: false, opacity: 1, hasShadow: true, alwaysOnTop: false, closable: true, movable: true, minimizable: true,
  focusable: true, modal: false, skipTaskbar: false, kiosk: false, simpleFullscreen: false,
} satisfies Electron.BrowserWindowConstructorOptions;

/** A window with no address bar names its site in the title bar; the page's own title could name any site. */
export function titleBySite(window: BrowserWindow): void {
  const showSite = () => { if (!window.isDestroyed()) window.setTitle(siteTitle(window.webContents.mainFrame.origin)); };
  window.on('page-title-updated', event => { event.preventDefault(); showSite(); });
  window.webContents.on('did-navigate', showSite);
  showSite();
}

/** A private page's sign-in windows share its session, so they end with it. */
function closePopups(tab: { popups?: Set<BrowserWindow> }): void {
  for (const popup of tab.popups ?? []) if (!popup.isDestroyed()) popup.close();
}

/** The title-bar name for a window showing this origin; an opaque or odd origin names no site. */
export function siteTitle(origin: string): string {
  const url = URL.parse(origin);
  if (url === null || (url.protocol !== 'https:' && url.protocol !== 'http:')) return 'Unknown site';
  return url.protocol === 'https:' || onThisMac(origin) ? url.host : `Not secure · ${url.host}`;
}

function webContentsOf(frame: Electron.WebFrameMain): WebContents | undefined {
  return webContents.fromFrame(frame);
}

let passkeys = false;

/** The browser's only passkeys are Touch ID ones in the app's own keychain group; pages opened before this have none. */
export function turnOnPasskeys(keychainAccessGroup: string): void {
  app.configureWebAuthn({ touchID: { keychainAccessGroup } });
  passkeys = true;
}

/**
 * Every web page shares one profile. Until passkeys are on, Chromium still offers them to sites but never answers the
 * request, so a sign-in waits forever. Hiding them makes a site ask for a password or another way instead.
 */
export function browserPreferences(partition: string, withPasskeys = passkeys): Electron.WebPreferences {
  return {
    contextIsolation: true, nodeIntegration: false, sandbox: true, partition,
    // A page's alert lies on Shifting's own window and names no site. From the second on, the user can end them; without this the next one always came.
    safeDialogs: true, safeDialogsMessage: 'This web page keeps showing messages. Stop them?',
    // ponytail: hides the API that sites check for first; a site that skips the check still waits.
    ...(withPasskeys ? {} : { disableBlinkFeatures: 'WebAuth' }),
  };
}

/** A private session lives in memory only, so its partition name has no `persist:`. */
function privatePartition(): string {
  return `inapp-private-${randomUUID()}`;
}

// Earlier releases could pin a page of the Lab, which every launch served at an address of its own. Nothing serves one now.
const LAB_PAGE = /^http:\/\/127\.0\.0\.1:\d+\/lab-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?=[/?#]|$)/;

/**
 * Copies the cookies one session sends to an address into another, so a page moved between them stays signed in.
 * ponytail: only the cookies sent to that address; a site that signs in on another of its hosts asks again there.
 */
async function copyCookies(from: string, to: string, url: string): Promise<void> {
  const target = sessions.fromPartition(to);
  const cookies = await sessions.fromPartition(from).cookies.get({ url });
  await Promise.all(cookies.map(cookie => target.cookies.set({
    url: `${cookie.secure ? 'https' : 'http'}://${(cookie.domain ?? '').replace(/^\./, '')}${cookie.path ?? '/'}`,
    name: cookie.name, value: cookie.value, path: cookie.path, secure: cookie.secure, httpOnly: cookie.httpOnly, sameSite: cookie.sameSite,
    expirationDate: cookie.expirationDate, ...(cookie.hostOnly ? {} : { domain: cookie.domain }),
  }).catch(error => console.warn(`Unable to copy the cookie ${cookie.name}`, error))));
}

/** A page for a group: its address, and a type that fits it. */
function groupPage(address: unknown, type: unknown): { url: string; type: PageType } {
  const url = normalizeWebAddress(address);
  if (!isPageType(type)) throw new Error('Pick the page\'s type.');
  if (!fitsType(type, url)) throw new Error(`Only a ${PAGE_TYPES[type].label} address can be a ${PAGE_TYPES[type].label} page.`);
  return { url, type };
}

function restoredTabs(value: unknown): SavedTab[] {
  if (!Array.isArray(value)) return [];
  const ids = new Set<string>();
  return value.flatMap((item: unknown) => {
    if (!item || typeof item !== 'object') return [];
    const tab = item as Record<string, unknown>;
    if (typeof tab.id !== 'string' || !tab.id || ids.has(tab.id) || typeof tab.title !== 'string') return [];
    try {
      const url = normalizeWebAddress(tab.url);
      if (LAB_PAGE.test(url)) return [];
      ids.add(tab.id);
      const name = typeof tab.name === 'string' ? tab.name.trim() : '';
      // Earlier releases saved pinned pages only, without the flag, all in the session the first space keeps.
      const spaceId = typeof tab.spaceId === 'string' ? tab.spaceId : FIRST_SPACE;
      const type = isPageType(tab.type) ? tab.type : 'plain';
      const usedAt = typeof tab.usedAt === 'number' && Number.isSafeInteger(tab.usedAt) && tab.usedAt >= 0 && tab.usedAt <= Date.now() ? tab.usedAt : undefined;
      return [{ id: tab.id, url, title: tab.title, name: name === '' ? null : name, favicon: faviconUrl(tab.favicon), pinned: tab.pinned !== false, spaceId, type, usedAt }];
    }
    catch { return []; }
  });
}

export function browserBounds(value: unknown, window: BrowserWindow): Rectangle {
  if (!value || typeof value !== 'object') throw new Error('Invalid browser bounds.');
  const target = value as Record<string, unknown>;
  for (const key of ['x', 'y', 'width', 'height']) {
    if (typeof target[key] !== 'number' || !Number.isFinite(target[key])) throw new Error('Invalid browser bounds.');
  }
  const size = window.getContentBounds();
  // DOM rectangles use CSS pixels; native views use DIPs, independent of display scale.
  const zoom = window.webContents.getZoomFactor();
  const left = (target.x as number) * zoom;
  const top = (target.y as number) * zoom;
  const x = Math.min(size.width, Math.max(0, Math.ceil(left)));
  const y = Math.min(size.height, Math.max(0, Math.ceil(top)));
  return {
    x, y,
    width: Math.max(0, Math.min(size.width, Math.floor(left + Math.max(0, target.width as number) * zoom)) - x),
    height: Math.max(0, Math.min(size.height, Math.floor(top + Math.max(0, target.height as number) * zoom)) - y),
  };
}

/** Live page ownership stays in main; mounting only presents an existing tab. */
export class BrowserTabs {
  private tabs = new Map<string, Tab>();

  /** Each open page's renderer process. */
  processIds(live = false): number[] {
    return [...this.tabs.values()].flatMap(tab => tab.view && !tab.view.webContents.isDestroyed() && (!live || this.live(tab)) ? [tab.view.webContents.getOSProcessId()] : []);
  }
  private restored = false;
  private readonly pageSettings = new PrivateJsonFile(() => path.join(path.dirname(this.storagePath()), 'browser-pages.json'), 'browser page settings', savedPageSettings);
  /** The still picture an area is picked on, in the page's CSS pixels, until the area is picked or picking stops. */
  private held: { tabId: string; image: NativeImage; scale: number; width: number; height: number; screen: number; title: string; url: string } | null = null;
  /** A picture or text taken from a page, until a task's composer takes it. */
  private pageAttachment: PageAttachment | null = null;
  /** The password file imported last, which only Move to Trash may touch. */
  private importedFile: string | null = null;
  /** Until when Settings shows and copies passwords without asking again, after the owner allowed one. */
  private allowedUntil = 0;
  /** One macOS box at a time, each for its own request: an answer about one password never stands for another. */
  private ownerQueue: Promise<unknown> = Promise.resolve();
  /** The session every private page shares; a new one starts when the last private page closes. */
  private privateSession = privatePartition();
  private activeTabId: string | null = null;
  private surface: { id: string; bounds: Rectangle; allowFocusRestore: boolean } | null = null;
  private attached: WebContentsView | null = null;
  private readonly recent = new RecentWebPages(() => path.join(path.dirname(this.storagePath()), 'browser-recent.json'));
  private closed: ClosedPage[] = [];
  private readonly spaces = new BrowserSpaces(() => path.join(path.dirname(this.storagePath()), 'browser-spaces.json'));
  private lastSpaceId: string | null = null;
  private readonly linkStatus = new LinkStatus();
  readonly downloads = new BrowserDownloads(() => path.join(path.dirname(this.storagePath()), 'browser-downloads.json'), list => {
    const window = this.window();
    if (window && !window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send('inapp:downloads', list);
  });
  /** The window went full screen for a page's video, so it leaves full screen with it. */
  private pageMadeFullScreen = false;
  private readonly zoom = new BrowserZoom(() => path.join(path.dirname(this.storagePath()), 'browser-zoom.json'));

  private readonly permissions = new BrowserPermissions(() => path.join(path.dirname(this.storagePath()), 'browser-permissions.json'));
  readonly passwords = new BrowserPasswords(() => path.join(path.dirname(this.storagePath()), 'browser-passwords.json'));
  /** Shifting Passwords, the small app that reads another browser's Keychain key and asks for Touch ID or the Mac's password. */
  keyHelper: string | null = null;
  /** The github.com repositories the app watches, as lower-case owner/repo; only their issues have a page in it. */
  watched: ReadonlySet<string> = new Set();
  readonly bookmarks = new BrowserBookmarks(() => path.join(path.dirname(this.storagePath()), 'browser-bookmarks.json'));
  private readonly passkeyAnswers = new Map<string, (credentialId: string | null) => void>();
  private readonly loginAnswers = new Map<string, (answer: { username?: string; password?: string; save?: boolean; loginId?: string }) => void | Promise<void>>();
  /** Certificates the user chose to trust, by site and fingerprint, until Shifting quits. */
  private readonly certExceptions = new Set<string>();
  /** A sign-in a page just sent, waiting for the save bar's answer; its password stays in main. */
  private readonly offers = new Map<string, { origin: string; username: string; password: string }>();
  /** A page's open question, answered by its bar. */
  private readonly asking = new Map<string, (allowed: boolean) => void>();
  /** "Allow this time": until the page closes or leaves the site. */
  private readonly allowedOnce = new Map<string, Set<string>>();
  /** Focus is in the app beside a page, so the app keeps ⌘[ and ⌘]. */
  private appFocused = false;
  /** Sites whose https failed in place of http, until Shifting quits. */
  private readonly httpOnly = new Set<string>();
  /** A page's https address tried in place of the http one it asked for, by its contents id, until it answers. */
  private readonly upgrades = new Map<number, { http: string; https: string; timer: ReturnType<typeof setTimeout> }>();
  private readonly sleepCheck: ReturnType<typeof setInterval>;
  /** Hears of each page Shifting reads as its page process starts. */
  private liveWatcher: LivePageWatcher | null = null;

  constructor(private readonly window: () => BrowserWindow | null, private readonly storagePath: () => string, private readonly onPresent: () => void = () => {},
    private readonly shortOnMemory: () => Promise<boolean> = async () => false) {
    asker = {
      check: (contents, permission, origin) => this.permitted(contents, permission, origin),
      request: (contents, permission, origin) => this.requestPermission(contents, permission, origin),
      pickPasskey: (contents, details, callback) => this.pickPasskey(contents, details, callback),
    };
    this.sleepCheck = setInterval(() => void this.checkUnused(), SLEEP_CHECK_MS).unref();
  }

  /** Shifting reads the Slack pages: each one's contents go to the reader as they are made. */
  watchLivePages(watch: LivePageWatcher): void {
    this.liveWatcher = watch;
    for (const tab of this.tabs.values()) this.watchLivePage(tab);
  }

  private watchLivePage(tab: Tab): void {
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed() || !this.live(tab)) return;
    const setIcon = (icon: string | undefined) => {
      if (tab.view?.webContents !== contents || contents.isDestroyed() || tab.state.workspaceIcon === icon) return;
      tab.state.workspaceIcon = icon;
      this.emit();
    };
    this.liveWatcher?.(contents, tab.state.spaceId, this.inGroup(tab) ? setIcon : undefined);
  }

  /** Quitting: no page sleeps from here on. It closes no page. */
  dispose(): void {
    clearInterval(this.sleepCheck);
  }

  /** Minutes a page may stay out of view before it sleeps; null never. */
  sleepAfter(): number | null {
    return this.pageSettings.read().sleepAfterMinutes;
  }

  setSleepAfter(minutes: unknown): void {
    if (minutes !== null && (typeof minutes !== 'number' || !SLEEP_MINUTES.includes(minutes))) throw new Error('Pick one of the times.');
    this.pageSettings.write({ ...this.pageSettings.read(), sleepAfterMinutes: minutes });
  }

  closesUnusedPages(): boolean {
    return this.pageSettings.read().closeUnusedPages;
  }

  setCloseUnusedPages(enabled: unknown): void {
    if (typeof enabled !== 'boolean') throw new Error('Invalid close unused pages setting.');
    this.pageSettings.write({ ...this.pageSettings.read(), closeUnusedPages: enabled });
  }

  /** The Mac is asked about its memory only while a page could sleep sooner for it. */
  private async checkUnused(): Promise<void> {
    const now = Date.now();
    const soon = this.sleepAfter() !== null && [...this.tabs.values()].some(tab => this.unused(tab, now, SHORT_MEMORY_SLEEP_MINUTES));
    this.sleepUnused(now, soon && await this.shortOnMemory().catch(() => false));
  }

  private unused(tab: Tab, now: number, minutes: number): boolean {
    return tab.state.id !== this.activeTabId && now - tab.usedAt >= minutes * 60_000 && this.maySleep(tab);
  }

  /** Closing still runs when sleep is off, and includes pages that already freed their process. */
  sleepUnused(now = Date.now(), shortOnMemory = false): void {
    const closed = this.closeExpired(now);
    if (closed) this.saveQuietly();
    const picked = this.sleepAfter();
    const minutes = picked !== null && shortOnMemory ? Math.min(picked, SHORT_MEMORY_SLEEP_MINUTES) : picked;
    let slept = false;
    for (const tab of this.tabs.values()) {
      if (minutes === null || !this.unused(tab, now, minutes)) continue;
      this.sleep(tab);
      slept = true;
    }
    if (slept || closed) this.emit();
  }

  /** Save and publish sleeping pages' removals together. A running page gets a chance to refuse closing. */
  private closeExpired(now: number): boolean {
    if (!this.closesUnusedPages()) return false;
    let removed = false;
    for (const tab of this.tabs.values()) {
      const { id, pinned, spaceId } = tab.state;
      if (id === this.activeTabId || now - tab.usedAt < CLOSE_UNUSED_MS || pinned || tab.state.private || this.spaces.isGroup(spaceId)) continue;
      if (tab.view) {
        if (!this.maySleep(tab)) continue;
        try { this.close(id, 'unused'); }
        catch (error) { console.warn('Unable to close an unused page', error); }
        continue;
      }
      const origin = originOf(tab.state.url);
      if (this.live(tab) || (origin && this.permitted(null, 'notifications', origin))) continue;
      this.forgetTab(tab, this.closedPage(tab));
      removed = true;
    }
    return removed;
  }

  /** Sleeping would lose sound, notifications, text not sent yet, an open question or a sign-in window's opener. */
  private maySleep(tab: Tab): boolean {
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed() || tab.closing || tab.fullScreen || tab.typed || (tab.popups?.size ?? 0) > 0) return false;
    if (this.live(tab)) return false;
    if (tab.state.audible || contents.isLoadingMainFrame() || tab.state.passwordWarning) return false;
    const id = tab.state.id;
    if (this.asking.has(id) || this.offers.has(id) || this.passkeyAnswers.has(id) || this.loginAnswers.has(id)) return false;
    const origin = originOf(contents.getURL());
    return origin === null || !this.permitted(contents, 'notifications', origin);
  }

  private sleep(tab: Tab): void {
    const contents = tab.view?.webContents;
    if (!contents) return;
    const page = this.closedPage(tab);
    tab.asleep = page && { entries: page.entries, index: page.index };
    // Without its view the tab isn't the page's any more, so its destroyed handler doesn't read this as the page closing itself.
    tab.view = null;
    clearTimeout(tab.visit);
    tab.visit = undefined;
    this.answered(contents.id);
    contents.close();
  }

  /** A site with several Touch ID passkeys in this space: the user picks one in Shifting's picker. */
  private pickPasskey(contents: WebContents | undefined, details: Electron.SelectWebauthnAccountDetails, callback: (credentialId?: string | null) => void): boolean {
    const tab = this.tabOf(contents ?? null);
    if (!tab) return false;
    this.passkeyAnswers.get(tab.state.id)?.(null);
    const space = this.spaces.list().find(other => other.id === tab.state.spaceId);
    tab.state.passkeyPick = {
      site: details.relyingPartyId,
      space: this.spaces.list().length > 1 ? space?.name ?? null : null,
      accounts: details.accounts.map(account => ({ id: account.credentialId, name: account.name || account.displayName || 'Passkey', detail: account.displayName ?? '' })),
    };
    this.passkeyAnswers.set(tab.state.id, credentialId => {
      this.passkeyAnswers.delete(tab.state.id);
      tab.state.passkeyPick = null;
      this.emit();
      callback(credentialId);
    });
    this.emit();
    return true;
  }

  /** The picked passkey, or null for "use another way". */
  answerPasskey(id: string, credentialId: unknown): void {
    const tab = this.requireTab(id);
    const offered = tab.state.passkeyPick?.accounts.some(account => account.id === credentialId) ?? false;
    this.passkeyAnswers.get(id)?.(offered ? credentialId as string : null);
  }

  /** A site's name-and-password box (HTTP authentication), answered in Shifting's dialog. */
  private askLogin(tab: Tab, url: string, info: Electron.AuthInfo, callback: (username?: string, password?: string) => void): void {
    this.loginAnswers.get(tab.state.id)?.({});
    // The address that asked, not the page. Passwords keeps https sign-ins only, so an http box neither offers nor saves one.
    const origin = info.isProxy ? null : originOf(url);
    const secure = origin?.startsWith('https:') === true;
    tab.state.loginPrompt = {
      host: info.host, realm: info.realm, proxy: info.isProxy, secure,
      saved: secure && origin !== null ? this.passwords.forOrigin(origin).map(login => ({ id: login.id, name: login.username })) : [],
    };
    this.loginAnswers.set(tab.state.id, async answer => {
      this.loginAnswers.delete(tab.state.id);
      tab.state.loginPrompt = null;
      this.emit();
      if (answer.loginId !== undefined) {
        const login = secure && origin !== null ? this.passwords.forOrigin(origin).find(saved => saved.id === answer.loginId) : undefined;
        if (!login) return callback();
        await this.ownerCheck(`sign in to ${info.host}`).then(allowed => allowed ? callback(login.username, this.passwords.password(login.id)) : callback(), () => callback());
        return;
      }
      if (answer.username === undefined || answer.password === undefined) return callback();
      if (answer.save && secure && origin !== null && !tab.state.private) {
        try { this.passwords.save(origin, answer.username, answer.password); }
        catch (error) { console.warn('Unable to save the sign-in', error); }
      }
      callback(answer.username, answer.password);
    });
    this.emit();
  }

  /** The sign-in dialog's answer: a name and password, a saved sign-in, or nothing to cancel. */
  answerLogin(id: string, answer: unknown): void {
    const { username, password, save, loginId } = answer && typeof answer === 'object' ? answer as Record<string, unknown> : {};
    const reply = this.loginAnswers.get(this.requireTab(id).state.id);
    if (!reply) return;
    if (typeof loginId === 'string') return void reply({ loginId });
    if (typeof username === 'string' && typeof password === 'string') return void reply({ username, password, save: save === true });
    void reply({});
  }

  /** Continues past a certificate warning: that one certificate is trusted for that site until Shifting quits. */
  continueWithCertificate(id: string): void {
    const tab = this.requireTab(id);
    const warning = tab.state.certError;
    if (!warning) return;
    this.certExceptions.add(`${warning.host} ${warning.fingerprint}`);
    tab.state.certError = null;
    this.reload(id);
  }

  private tabOf(contents: WebContents | null): Tab | undefined {
    return contents ? [...this.tabs.values()].find(tab => tab.view?.webContents === contents) : undefined;
  }

  private permitted(contents: WebContents | null, permission: SitePermission, origin: string): boolean {
    const saved = this.permissions.get(origin)[permission];
    if (saved !== 'ask') return saved === 'allow';
    const tab = this.tabOf(contents);
    return tab !== undefined && (this.allowedOnce.get(tab.state.id)?.has(`${permission} ${origin}`) ?? false);
  }

  /** Asks in a bar under the toolbar; a newer question replaces an older one, which is refused. */
  private requestPermission(contents: WebContents, permission: SitePermission, origin: string): Promise<boolean> {
    const saved = this.permissions.get(origin)[permission];
    const tab = this.tabOf(contents);
    if (saved !== 'ask' || !tab) return Promise.resolve(saved === 'allow');
    if (this.permitted(contents, permission, origin)) return Promise.resolve(true);
    this.asking.get(tab.state.id)?.(false);
    tab.state.ask = { permission, origin };
    this.emit();
    return new Promise(resolve => this.asking.set(tab.state.id, allow => {
      this.asking.delete(tab.state.id);
      tab.state.ask = null;
      this.emit();
      resolve(allow);
    }));
  }

  /** The bar's answer: kept for the site, kept until the page closes, or not kept at all. */
  answerPermission(id: string, choice: unknown): void {
    const tab = this.requireTab(id);
    const ask = tab.state.ask;
    if (!ask || !['allow', 'once', 'block', 'dismiss'].includes(String(choice))) return;
    if (choice === 'allow' || choice === 'block') this.permissions.set(ask.origin, ask.permission, choice);
    if (choice === 'once') {
      const once = this.allowedOnce.get(id) ?? new Set<string>();
      once.add(`${ask.permission} ${ask.origin}`);
      this.allowedOnce.set(id, once);
    }
    this.asking.get(id)?.(choice === 'allow' || choice === 'once');
  }

  sitePermissions(origin: unknown): Record<SitePermission, PermissionChoice> {
    const site = originOf(origin);
    if (site === null) throw new Error('Only web pages have site permissions.');
    return this.permissions.get(site);
  }

  setSitePermission(origin: unknown, permission: unknown, choice: unknown): void {
    this.permissions.set(origin, permission, choice);
  }

  /** Sites with their own answers or zoom, for Settings. */
  siteSettings(): SiteSettings[] {
    const sites = new Map(this.permissions.list().map(site => [site.origin, site]));
    for (const [host, zoom] of Object.entries(this.zoom.sites())) {
      const origin = `https://${host}`;
      sites.set(origin, { ...(sites.get(origin) ?? { origin, ...this.permissions.get(origin) }), zoom });
    }
    return [...sites.values()].sort((left, right) => left.origin.localeCompare(right.origin));
  }

  /** Forgets a site's answers and zoom. */
  resetSite(origin: unknown): void {
    const site = originOf(origin);
    if (site === null) throw new Error('Only web pages have site settings.');
    this.permissions.reset(site);
    this.zoom.forget(new URL(site).host);
    for (const tab of this.tabs.values()) this.applyZoom(tab);
  }

  getState(): InAppBrowserState {
    this.restore();
    const saved = new Set(this.bookmarks.list().items.flatMap(item => item.url ? [item.url] : []));
    return { tabs: [...this.tabs.values()].map(tab => ({ ...tab.state, bookmarked: saved.has(tab.state.url), asleep: /^https?:/i.test(tab.state.url) && !tab.view })),
      activeTabId: this.activeTabId,
      spaces: this.spaces.list(), linksSpace: this.spaces.linksSpace() };
  }

  recentPages(): RecentWebPage[] {
    return this.recent.list();
  }

  clearRecentPages(range: unknown): void {
    const { since, spaceId } = range && typeof range === 'object' ? range as Record<string, unknown> : {};
    if ((since !== null && (typeof since !== 'string' || Number.isNaN(Date.parse(since)))) || (spaceId !== null && typeof spaceId !== 'string')) {
      throw new Error('Invalid history range.');
    }
    this.recent.clear({ since, spaceId } as HistoryRange);
  }

  /** A picture of the live page, shown in its place while a panel covers it; null when nothing is drawn. */
  async capture(id: string): Promise<string | null> {
    const contents = this.requireTab(id).view?.webContents;
    if (!contents || contents.isDestroyed()) return null;
    const image = await contents.capturePage();
    return image.isEmpty() ? null : image.toDataURL();
  }

  /** Holds the page still for picking: a picture from where it is scrolled, up to 3 screens tall, shown as JPEG to save the trip. */
  async holdPicture(id: string): Promise<{ picture: string; width: number; height: number; screen: number }> {
    const tab = this.requireTab(id);
    const contents = tab.view?.webContents;
    const address = tab.committedUrl || tab.state.url;
    if (!contents || contents.isDestroyed() || !/^https?:/i.test(address)) throw new Error('Open a web page first.');
    const { image, width, height, screen } = await tallPicture(contents);
    if (image.isEmpty()) throw new Error('Nothing on this page could be pictured.');
    this.held = { tabId: id, image, scale: image.getSize().width / width, width, height, screen, title: tab.state.title, url: withoutSecrets(address) };
    return { picture: `data:image/jpeg;base64,${image.toJPEG(85).toString('base64')}`, width, height, screen };
  }

  /** Crops the held picture to the picked area, in its CSS pixels, or takes its first screen, and keeps it for a task. */
  pictureArea(id: string, area: unknown): { name: string; bytes: number } {
    const held = this.held;
    if (!held || held.tabId !== id) throw new Error('Pick the area again.');
    const box = area === null ? { x: 0, y: 0, width: held.width, height: Math.min(held.screen, held.height) } : pickedArea(area, held);
    const image = held.image.crop({
      x: Math.round(box.x * held.scale), y: Math.round(box.y * held.scale),
      width: Math.max(1, Math.round(box.width * held.scale)), height: Math.max(1, Math.round(box.height * held.scale)),
    });
    let png = image.toPNG();
    // A sharp picture that is too big drops to one pixel per CSS pixel, which a model still reads.
    if (png.length > PICTURE_BYTES && held.scale > 1) png = image.resize({ width: Math.round(box.width) }).toPNG();
    if (png.length > PICTURE_BYTES) throw new Error('This picture is too big to attach. Pick a smaller part.');
    this.held = null;
    const name = `${pageFileName(held.title, held.url)}.png`;
    this.pageAttachment = { kind: 'picture', png, name, title: held.title, url: held.url };
    return { name, bytes: png.length };
  }

  /** Reads a page's text and links for a task, by Ask's rules: never a sign-in page, and a PDF has no text to give. */
  async pageText(id: string): Promise<{ name: string; characters: number }> {
    const tab = this.requireTab(id);
    const address = tab.committedUrl || tab.state.url;
    if (!/^https?:/i.test(address)) throw new Error('Open a web page first.');
    if (signInAddress(address)) throw new Error('Sign-in pages are never read.');
    if (/\.pdf(?:[?#]|$)/i.test(new URL(address).pathname)) throw new Error('A PDF\'s text can\'t be read here. Attach a picture of it instead.');
    const found = await this.readIn(tab, READ_FOR_TASK);
    if (found === null) throw new Error('This page could not be read.');
    const { password, pdf, text, links } = found;
    if (password === true) throw new Error('Sign-in pages are never read.');
    if (pdf === true) throw new Error('A PDF\'s text can\'t be read here. Attach a picture of it instead.');
    const clean = typeof text === 'string' ? text.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim() : '';
    if (!clean) throw new Error('This page has no text to attach.');
    if (clean.length > PAGE_TEXT_MAX) throw new Error('This page\'s text is over 20 MB. Attach a picture of the part you need.');
    const url = withoutSecrets(tab.committedUrl || address);
    const title = tab.view?.webContents.getTitle() || tab.state.title;
    const name = `${pageFileName(title, url)}.txt`;
    this.pageAttachment = { kind: 'text', text: clean, links: pageLinks(links, url), name, title, url };
    return { name, characters: clean.length };
  }

  /** Lets go of the held picture when picking stops. */
  dropPicture(): void {
    this.held = null;
  }

  /** The picture or text a page attached, given once. */
  takePageAttachment(kind: PageAttachment['kind']): PageAttachment | null {
    const taken = this.pageAttachment;
    if (taken?.kind !== kind) return null;
    this.pageAttachment = null;
    return taken;
  }

  /** The macOS print sheet, which also saves as PDF. */
  print(id: string): void {
    const contents = this.requireTab(id).view?.webContents;
    if (contents && !contents.isDestroyed()) contents.print({}, () => {});
  }

  /** Zooms the page in, out or back to the default; the site keeps the level. */
  setZoom(id: string, direction: unknown): void {
    if (direction !== 'in' && direction !== 'out' && direction !== 'reset') throw new Error('Invalid zoom.');
    const tab = this.requireTab(id);
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed() || !tab.state.url) return;
    const level = direction === 'reset' ? this.zoom.defaultZoom() : nextZoom(tab.state.zoom, direction);
    // ponytail: a private page's zoom lasts until it loads another page, rather than being kept for its site.
    if (tab.state.private) {
      tab.state.zoom = level;
      contents.setZoomFactor(level);
      return this.emit();
    }
    this.zoom.setSite(contents.getURL(), level);
    this.applyZoom(tab);
  }

  defaultZoom(): number {
    return this.zoom.defaultZoom();
  }

  /** The zoom of every site without its own, applied to open pages at once. */
  setDefaultZoom(level: unknown): void {
    this.zoom.setDefault(level);
    for (const tab of this.tabs.values()) this.applyZoom(tab);
    this.emit();
  }

  private applyZoom(tab: Tab): void {
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed()) return;
    tab.state.zoom = this.zoom.forSite(contents.getURL());
    contents.setZoomFactor(tab.state.zoom);
    this.emit();
  }

  /**
   * Clears history from a time on, and site data and cached files for all time, which is all Electron can clear, in
   * one space or every space. Saved passwords and passkeys stay.
   */
  async clearBrowsingData(request: unknown): Promise<void> {
    const { since, spaceId, history, siteData, cache } = request && typeof request === 'object' ? request as Record<string, unknown> : {};
    if ((since !== null && (typeof since !== 'string' || Number.isNaN(Date.parse(since)))) || (spaceId !== null && !this.spaces.has(spaceId))
      || typeof history !== 'boolean' || typeof siteData !== 'boolean' || typeof cache !== 'boolean') throw new Error('Invalid data to clear.');
    if (history) this.recent.clear({ since, spaceId } as HistoryRange);
    const targets = spaceId === null ? this.spaces.list().map(space => space.id) : [spaceId as string];
    await Promise.all(targets.map(id => sessions.fromPartition(partitionOf(id))).flatMap(session => [
      ...(siteData ? [session.clearStorageData()] : []), ...(cache ? [session.clearCache()] : []),
    ]));
  }

  /** Signs out of the page's site in its space by clearing that site's cookies and storage, then reloads it. */
  async clearSiteData(id: string): Promise<void> {
    const tab = this.requireTab(id);
    const origin = originOf(tab.committedUrl || tab.state.url);
    if (origin === null) throw new Error('Only web pages have site data.');
    await sessions.fromPartition(this.partition(tab)).clearStorageData({ origin });
    this.reload(id);
  }

  /** Only the page in front may hand the keyboard back to the app. */
  shortcutFrom(event: Electron.IpcMainEvent, shortcut: 'search' | 'address'): void {
    const window = this.window();
    const tab = this.tabOf(event.sender);
    if (!tab || tab.state.id !== this.activeTabId || !event.senderFrame || event.senderFrame !== event.sender.mainFrame || !window || window.isDestroyed() || window.webContents.isDestroyed()) return;
    window.webContents.focus();
    if (shortcut === 'address') window.webContents.send('inapp:address', tab.state.id);
    else window.webContents.send('inapp:search');
  }

  /** A page sent a sign-in form. Only its own top frame on https counts, whatever the message says. */
  signedIn(event: Electron.IpcMainEvent, data: unknown): void {
    const tab = this.tabOf(event.sender);
    const origin = event.senderFrame && event.senderFrame === event.sender.mainFrame ? originOf(event.senderFrame.url) : null;
    const { username, password } = data && typeof data === 'object' ? data as Record<string, unknown> : {};
    if (!tab || origin === null || typeof username !== 'string' || typeof password !== 'string' || !password) return;
    // A fake page may well be plain http, so this looks at every page; the warning stays as the page moves on, since fake
    // pages often send you on to the real site.
    const [savedFor] = this.passwords.reusedOn(origin, password);
    if (savedFor) {
      this.offers.delete(tab.state.id);
      tab.state.passwordOffer = null;
      tab.state.passwordWarning = { origin, savedFor };
      this.emit();
      return;
    }
    if (tab.state.private || !origin.startsWith('https:') || !this.passwords.offers() || this.passwords.isNever(origin)) return;
    const match = this.passwords.match(origin, username, password);
    if (match === 'same') {
      const login = this.passwords.forOrigin(origin).find(saved => saved.username === username);
      if (login) this.passwords.used(login.id);
      return;
    }
    this.offers.set(tab.state.id, { origin, username, password });
    tab.state.passwordOffer = { origin, username, update: match === 'changed' };
    this.emit();
  }

  /** The save bar's answer: save (with the name as edited), never for this site, or not now. */
  answerPassword(id: string, choice: unknown, username?: unknown): void {
    const tab = this.requireTab(id);
    const offer = this.offers.get(id);
    this.offers.delete(id);
    tab.state.passwordOffer = null;
    if (offer && choice === 'save') this.passwords.save(offer.origin, typeof username === 'string' ? username : offer.username, offer.password);
    if (offer && choice === 'never') this.passwords.setNever(offer.origin, true);
    this.countLogins(tab);
    this.emit();
  }

  /** The wrong-site warning's answer: this site is fine, change the password on the saved site, or not now. */
  answerPasswordWarning(id: string, choice: unknown): void {
    const tab = this.requireTab(id);
    const warning = tab.state.passwordWarning;
    tab.state.passwordWarning = null;
    if (warning && choice === 'trust') this.passwords.trust(warning.origin);
    if (warning && choice === 'change') this.openFrom(tab, changePasswordAddress(warning.savedFor));
    this.emit();
  }

  /** The saved names for the page's own site, without their passwords. */
  pageLogins(id: string): SavedLogin[] {
    const origin = originOf(this.requireTab(id).committedUrl);
    return origin?.startsWith('https:') ? this.passwords.forOrigin(origin) : [];
  }

  /** Fills a saved sign-in into the page once macOS allows it, only on exactly the site it was saved for; a cancel fills nothing. */
  async fill(id: string, loginId: unknown): Promise<void> {
    const tab = this.requireTab(id);
    const login = this.passwords.list().find(saved => saved.id === loginId);
    const contents = tab.view?.webContents;
    if (!login || !contents || contents.isDestroyed() || originOf(contents.getURL()) !== login.origin) throw new Error('This sign-in is for another site.');
    if (!await this.ownerCheck(`fill your password for ${new URL(login.origin).host}`)) return;
    if (contents.isDestroyed() || originOf(contents.getURL()) !== login.origin) return;
    contents.send('browser:fill', { username: login.username, password: this.passwords.password(login.id) });
    tab.typed = true;
    if (!tab.state.private) this.passwords.used(login.id);
  }

  /**
   * Shows a saved password in Settings once the owner allows it. Allowing one lets Settings show and copy without asking again
   * for a minute; null when they cancelled.
   */
  async revealPassword(loginId: unknown, verb: 'show' | 'copy' = 'show'): Promise<{ password: string; allowedUntil: number } | null> {
    const login = this.passwords.list().find(saved => saved.id === loginId);
    if (!login) throw new Error('This sign-in is no longer saved.');
    // Whether to ask is decided at this request's turn, so a second click while the box is up rides on the first answer.
    const expired = () => Date.now() >= this.allowedUntil;
    if (!await this.ownerCheck(`${verb} your password for ${new URL(login.origin).host}`, expired)) return null;
    if (expired()) this.allowedUntil = Date.now() + ALLOW_MS;
    return { password: this.passwords.password(login.id), allowedUntil: this.allowedUntil };
  }

  async copyPassword(loginId: unknown): Promise<{ allowedUntil: number } | null> {
    const shown = await this.revealPassword(loginId, 'copy');
    if (shown === null) return null;
    await clipboard.writeText(shown.password);
    // The password leaves the clipboard after a minute, unless something else was copied since.
    const copied = shown.password;
    setTimeout(() => { void clipboard.readText().then(text => { if (text === copied) clipboard.clear(); }, () => {}); }, CLIPBOARD_MS).unref();
    return { allowedUntil: shown.allowedUntil };
  }

  /** Lock now: the next show or copy asks again. */
  lockPasswords(): void {
    this.allowedUntil = 0;
  }

  /** Reads a Chrome or Apple Passwords export the user picks. */
  async importPasswords(): Promise<{ added: number; skipped: number; file: string } | null> {
    const window = this.window();
    const options: Electron.OpenDialogOptions = { properties: ['openFile'], filters: [{ name: 'Passwords', extensions: ['csv'] }], buttonLabel: 'Import' };
    const picked = await (window && !window.isDestroyed() ? dialog.showOpenDialog(window, options) : dialog.showOpenDialog(options));
    if (picked.canceled || !picked.filePaths[0]) return null;
    const { logins, skipped } = importedLogins(fs.readFileSync(picked.filePaths[0], 'utf8'));
    const result = this.passwords.import(logins);
    this.importedFile = picked.filePaths[0];
    for (const tab of this.tabs.values()) this.countLogins(tab);
    this.emit();
    return { added: result.added, skipped: result.skipped + skipped, file: path.basename(picked.filePaths[0]) };
  }

  /** Reads a bookmarks file the user picks: Safari's Export Browsing Data .zip, or the .html any browser exports. */
  async importBookmarkFile(): Promise<BookmarkFileImport | null> {
    const window = this.window();
    const options: Electron.OpenDialogOptions = { properties: ['openFile'], filters: [{ name: 'Bookmarks', extensions: ['zip', 'html', 'htm'] }], buttonLabel: 'Import' };
    const picked = await (window && !window.isDestroyed() ? dialog.showOpenDialog(window, options) : dialog.showOpenDialog(options));
    if (picked.canceled || !picked.filePaths[0]) return null;
    const file = picked.filePaths[0];
    const { bookmarks, more } = await bookmarkFile(file);
    // Only Safari saves a .zip; an .html could come from any browser, so its folder takes the file's name.
    const folder = /\.zip$/i.test(file) ? 'Safari' : path.basename(file).replace(/\.html?$/i, '');
    const { added } = this.bookmarks.import(folder, bookmarks);
    this.bookmarksChanged();
    this.importedFile = file;
    return { added, folder, file: path.basename(file), more };
  }

  /** Moves the file imported last to the Trash, as it holds passwords or other exported data in plain text. */
  async trashImportedFile(): Promise<void> {
    const file = this.importedFile;
    this.importedFile = null;
    if (file !== null && fs.existsSync(file)) await shell.trashItem(file);
  }

  /** The Chrome-family profiles on this Mac with saved passwords. */
  passwordSources(): PasswordSource[] {
    return this.keyHelper === null ? [] : passwordSources();
  }

  /** Imports one profile's saved passwords. macOS asks the user first, naming the helper; only counts come back. */
  async importBrowserPasswords(id: unknown): Promise<BrowserPasswordImport> {
    if (this.keyHelper === null) throw new Error('This copy of Shifting can\'t read other browsers. Import a CSV file instead.');
    const source = sourceOf(id);
    const secret = await browserSecret(this.keyHelper, source.service, source.name);
    const key = chromiumKey(secret);
    secret.fill(0);
    try {
      const found = profileLogins(source.folder, key);
      const result = this.passwords.import(found.logins);
      for (const tab of this.tabs.values()) this.countLogins(tab);
      this.emit();
      return { name: source.name, added: result.added, already: result.skipped, notHttps: found.notHttps, unreadable: found.unreadable };
    }
    finally { key.fill(0); }
  }

  /**
   * Whether the Mac's owner allows a password to leave the store: macOS's own box through the Mac helper, with Touch ID, an Apple
   * Watch or the Mac's password. Without the helper, Electron can ask for Touch ID alone, so a Mac without it refuses rather than
   * let a password out unasked.
   */
  private ownerCheck(reason: string, needed: () => boolean = () => true): Promise<boolean> {
    const helper = this.keyHelper;
    const asked = this.ownerQueue.then(() => !needed() ? true
      : helper !== null ? askOwner(helper, reason)
        : !systemPreferences.canPromptTouchID() ? Promise.reject(new Error('This Mac has no Touch ID, so Shifting can\'t use saved passwords here.'))
          : systemPreferences.promptTouchID(reason).then(() => true, () => false));
    this.ownerQueue = asked.catch(() => false);
    return asked;
  }

  private countLogins(tab: Tab): void {
    const origin = originOf(tab.committedUrl);
    tab.state.logins = origin?.startsWith('https:') ? this.passwords.forOrigin(origin).length : 0;
  }

  /**
   * A page's plain http address loads over https when its site has it, as in Chrome: a page load that fetches, only in the rail's
   * pages. The site sending it back to http keeps that site on http; failing, or not answering in time, loads the http address.
   */
  private tryHttpsFirst(session: Session): void {
    session.webRequest.onBeforeRequest({ urls: ['http://*/*'] }, (details, callback) => {
      const id = details.webContentsId;
      if (details.resourceType !== 'mainFrame' || id === undefined) return callback({});
      const upgrade = this.upgrades.get(id);
      if (upgrade && host(upgrade.http) === host(details.url)) {
        this.fallBack(id, false);
        return callback({});
      }
      const https = details.method === 'GET' && !this.httpOnly.has(host(details.url)) && this.tabOf(webContents.fromId(id) ?? null) ? httpsFirst(details.url) : null;
      if (!https) return callback({});
      this.answered(id);
      this.upgrades.set(id, { http: details.url, https, timer: setTimeout(() => this.fallBack(id, true), HTTPS_WAIT_MS) });
      callback({ redirectURL: https });
    });
  }

  /** The https address tried in place of http answered, or the page went elsewhere. */
  private answered(id: number): void {
    clearTimeout(this.upgrades.get(id)?.timer);
    this.upgrades.delete(id);
  }

  /** The https address failed: its site stays on http, and the page loads the http address unless it already is. */
  private fallBack(id: number, load: boolean): boolean {
    const upgrade = this.upgrades.get(id);
    if (!upgrade) return false;
    this.answered(id);
    this.httpOnly.add(host(upgrade.http));
    // The tab's own load, so the error the replaced https load reports later is ignored.
    const tab = load ? this.tabOf(webContents.fromId(id) ?? null) : undefined;
    if (tab) void this.load(tab, upgrade.http);
    return true;
  }

  /** Every space's pages get the sign-in preload, in Electron's isolated world; a session refuses the same one twice. */
  private preloadSignIns(session: Session): void {
    if (session.getPreloadScripts().some(script => script.id === SIGN_IN_PRELOAD)) return;
    session.registerPreloadScript({ type: 'frame', id: SIGN_IN_PRELOAD, filePath: path.join(__dirname, 'webPagePreload.js') });
  }

  /** What a script finds in the page; one that slept, or wasn't opened since launch, loads quietly first. Null when it doesn't load in time. */
  private async readIn(tab: Tab, code: string): Promise<Record<string, unknown> | null> {
    let contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed()) {
      const history = tab.asleep ?? undefined;
      this.createView(tab);
      contents = tab.view?.webContents;
      if (!contents) return null;
      const loading = loaded(contents, PAGE_LOAD_MS);
      void this.load(tab, tab.committedUrl || tab.state.url, history);
      if (!await loading) return null;
    }
    else if (contents.isLoadingMainFrame() && !await loaded(contents, PAGE_LOAD_MS)) return null;
    // It can have loaded as the site's sign-in instead, when the user's own ended there.
    if (signInAddress(tab.committedUrl)) return { password: true };
    // A page whose own script hangs never answers.
    const late = new Promise<null>(resolve => { setTimeout(resolve, PAGE_LOAD_MS, null); });
    const found: unknown = await Promise.race([contents.executeJavaScriptInIsolatedWorld(READ_WORLD, [{ code }]), late]).catch(() => null);
    return found && typeof found === 'object' ? found as Record<string, unknown> : null;
  }

  /**
   * What Ask sends of one page: its address without secrets, its title, and its visible text when it may be read. Sign-in pages are never
   * read. A page not opened since launch loads quietly first; one that doesn't load in time sends its address.
   */
  async readPage(id: string, withText: unknown): Promise<WebPageRead> {
    const tab = this.requireTab(id);
    if (tab.state.private) throw new Error('Ask is off on private pages.');
    const address = tab.committedUrl || tab.state.url;
    if (!/^https?:/i.test(address)) throw new Error('This page has no web address.');
    const page = { url: withoutSecrets(address), title: tab.state.title };
    if (withText !== true) return { ...page, read: 'LEFT_OUT' };
    if (signInAddress(address)) return { ...page, read: 'SIGN_IN' };
    if (/\.pdf(?:[?#]|$)/i.test(new URL(address).pathname)) return { ...page, read: 'PDF' };
    if (tab.state.error || tab.state.certError) return { ...page, read: 'NOT_LOADED' };
    const found = await this.readIn(tab, READ_FOR_ASK);
    if (found === null) return { ...page, read: 'NOT_LOADED' };
    const { password, pdf, text, headings } = found;
    if (password === true) return { ...page, read: 'SIGN_IN' };
    if (pdf === true) return { ...page, read: 'PDF' };
    const cut = cutPageText(typeof text === 'string' ? text : '', Array.isArray(headings) ? headings.filter(value => typeof value === 'string') : []);
    return { ...page, title: tab.view?.webContents.getTitle() || page.title, ...cut };
  }

  /**
   * The text selected on the page, for Ask; read in an isolated world so the page can't change the answer's shape. The address comes with it:
   * Electron runs a script only once a page has loaded, and that can be the page after the one Ask was asked on.
   */
  async selection(id: string): Promise<MarkedText> {
    const contents = this.requireTab(id).view?.webContents;
    const none: MarkedText = { text: '', url: '' };
    if (!contents || contents.isDestroyed()) return none;
    const found = await contents.executeJavaScriptInIsolatedWorld(QUOTE_WORLD, [{ code: '({ text: String(getSelection() ?? ""), url: location.href })' }])
      .catch(() => none) as Record<keyof MarkedText, unknown> | null;
    return typeof found?.text === 'string' && typeof found.url === 'string' ? { text: found.text.trim().slice(0, QUOTE_LIMIT), url: found.url } : none;
  }

  /** Bookmarks the page in the folder used last, or finds its bookmark; the star then shows it. */
  bookmarkPage(id: string): Bookmark {
    const tab = this.requireTab(id);
    if (!/^https?:/i.test(tab.state.url)) throw new Error('Only web pages can be bookmarked.');
    const bookmark = this.bookmarks.addPage(tab.state.url, tab.state.name ?? tab.state.title, tab.state.favicon);
    this.emit();
    return bookmark;
  }

  /** Bookmarks changed elsewhere, so each page's star is drawn again. */
  bookmarksChanged(): void {
    this.emit();
  }

  /** Shows the History page, reusing an open one. */
  openHistory(): void {
    this.openOwnPage('history', 'History');
  }

  /** Shows the Bookmarks page, reusing an open one. */
  openBookmarks(): void {
    this.openOwnPage('bookmarks', 'Bookmarks');
  }

  private openOwnPage(page: 'history' | 'bookmarks', title: string): void {
    this.restore();
    const open = [...this.tabs.values()].find(tab => tab.state[page]);
    if (open) return this.select(open.state.id);
    const id = randomUUID();
    const tab = this.tab({ id, url: '', title, name: null, favicon: null, pinned: false, spaceId: this.space(null) });
    tab.state[page] = true;
    this.tabs.set(id, tab);
    this.select(id);
  }

  /**
   * Opens a link in the given space, else in the one Settings picks for links, else in the last space used. A pull
   * request or issue link goes to Shifting's own page unless `web` asks for GitHub's.
   */
  open(address: unknown, space?: unknown, web?: unknown): void {
    const url = normalizeWebAddress(address);
    if (web !== true && gitHubLink(url, this.watched)) return this.sendGitHubLink(url, null);
    this.restore();
    const spaceId = this.space(space, this.spaces.linksSpace());
    const existing = [...this.tabs.values()].find(tab => tab.state.url === url && tab.state.spaceId === spaceId && !tab.state.private);
    if (existing) {
      if (web === true) existing.githubWeb = true;
      return this.select(existing.state.id);
    }
    this.addTab(url, false, spaceId, web === true);
  }

  /** Opens, as a new page in its space, what the page tried to open without a click; the click on the notice is the user's. */
  openBlockedPopup(id: string): void {
    const tab = this.requireTab(id);
    const url = tab.state.blockedPopup;
    if (!url) return;
    tab.state.blockedPopup = null;
    this.openFrom(tab, url);
    this.emit();
  }

  /** The app decides whether it can show the pull request or issue; if not, it opens the link again as a web page. */
  private sendGitHubLink(url: string, tabId: string | null): void {
    const window = this.window();
    if (window && !window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send('inapp:github-link', { url, tabId });
  }

  /** Whether a page's move to `url` goes to the app instead. GitHub also repeats a page's own address once it has loaded. */
  private leavesPage(tab: Tab, url: string, from: string): boolean {
    if (tab.githubWeb || !gitHubLink(url, this.watched)) return false;
    const path = URL.canParse(from) ? new URL(from).pathname : '';
    // The form for a new issue moves to the issue it made; going back to the form would invite a second one.
    return path !== new URL(url).pathname && !/\/issues\/new(?:\/|$)/.test(path);
  }

  /** A New page in a space, or in a group, where it uses the group's sign-ins but stays out of it until it is added. */
  newPage(space?: unknown): void {
    this.restore();
    this.addTab('', false, typeof space === 'string' && this.spaces.isGroup(space) ? space : this.space(space));
  }

  /** A page whose sign-ins, site data and history go when the last private page closes. */
  newPrivatePage(): void {
    this.restore();
    this.addTab('', false, this.space(null), false, true);
  }

  /** What a page opens itself: a private page's links stay private; others open in the page's space. */
  private openFrom(tab: Tab, url: string): void {
    if (tab.state.private) this.addTab(url, false, tab.state.spaceId, false, true);
    else this.open(url, tab.state.spaceId);
  }

  private partition(tab: Tab): string {
    return tab.state.private ? this.privateSession : partitionOf(tab.state.spaceId);
  }

  /** A New page picks its space before its first address; a loaded page's sign-ins can't move to another session. */
  setTabSpace(id: string, space: unknown): void {
    const tab = this.requireTab(id);
    const spaceId = this.spaces.existing(space);
    if (tab.state.url || tab.view || tab.state.private) throw new Error('Only a New page can change its space.');
    if (this.spaces.isGroup(spaceId)) throw new Error('A page joins a group from inside the group.');
    tab.state.spaceId = spaceId;
    this.lastSpaceId = spaceId;
    this.emit();
  }

  /** The address and session a popped-out window of this page uses. */
  page(id: string): { url: string; partition: string } {
    const tab = this.requireTab(id);
    // A window of its own would outlive the private session.
    if (tab.state.private) throw new Error('A private page stays in the browser.');
    return { url: tab.committedUrl || tab.state.url, partition: partitionOf(tab.state.spaceId) };
  }

  addSpace(name: unknown): void {
    this.spaces.add(name);
    this.emit();
  }

  renameSpace(id: unknown, name: unknown): void {
    this.spaces.rename(id, name);
    this.emit();
  }

  setLinksSpace(id: unknown): void {
    this.spaces.setLinksSpace(id);
    this.emit();
  }

  /** Closes the space's pages and signs out of every site in it before the space goes. */
  async removeSpace(id: unknown): Promise<void> {
    const spaceId = this.spaces.existing(id);
    const group = this.spaces.isGroup(spaceId);
    if (!group && this.spaces.list().filter(space => !space.group).length === 1) throw new Error('Keep at least one space.');
    this.restore();
    if (group && [...this.tabs.values()].some(tab => tab.state.spaceId === spaceId && this.inGroup(tab))) throw new Error('Remove the group\'s pages first.');
    for (const tab of [...this.tabs.values()].filter(other => other.state.spaceId === spaceId && !other.state.private)) {
      this.forgetTab(tab);
      if (tab.view && !tab.view.webContents.isDestroyed()) tab.view.webContents.close();
    }
    this.closed = this.closed.filter(page => page.spaceId !== spaceId);
    try { this.recent.clear({ since: null, spaceId }); }
    catch (error) { console.warn('Unable to forget the space\'s history', error); }
    this.saveQuietly();
    this.emit();
    const removed = sessions.fromPartition(partitionOf(spaceId));
    await Promise.all([removed.clearStorageData(), removed.clearCache()]);
    this.spaces.remove(spaceId);
    if (this.lastSpaceId === spaceId) this.lastSpaceId = null;
    this.emit();
  }

  /** Makes a group with up to 8 pages, each of its own type, and shows the first; a group may start empty. */
  addGroup(name: unknown, pages: unknown): string {
    if (!Array.isArray(pages)) throw new Error('Invalid group pages.');
    if (pages.length > GROUP_PAGE_LIMIT) throw new Error(`A group holds ${GROUP_PAGE_LIMIT} pages at most.`);
    const wanted = pages.map((page: unknown) => {
      const { url, type } = page && typeof page === 'object' ? page as Record<string, unknown> : {};
      return groupPage(url, type);
    });
    this.restore();
    const group = this.spaces.add(name, true);
    const ids = wanted.map(page => this.putGroupPage(group.id, page));
    this.saveQuietly();
    if (ids.length > 0) this.select(ids[0]);
    else this.emit();
    return group.id;
  }

  /** A group's pages are pinned and stay in the group, up to 8 of them. */
  addGroupPage(groupId: unknown, address: unknown, type: unknown): void {
    this.restore();
    const group = this.spaces.list().find(space => space.id === groupId && space.group);
    if (!group) throw new Error('This group no longer exists.');
    const page = groupPage(address, type);
    this.checkRoom(group);
    const id = this.putGroupPage(group.id, page);
    this.saveQuietly();
    this.select(id);
  }

  /** A page opened in a group joins it as a page of the given type; until then, leaving the group closes it. */
  addToGroup(id: string, type: unknown): void {
    const tab = this.requireTab(id);
    const group = this.spaces.list().find(space => space.id === tab.state.spaceId && space.group);
    if (!group || tab.state.private) throw new Error('This page isn\'t in a group.');
    if (tab.state.pinned) return;
    const url = tab.committedUrl || tab.state.url;
    if (!url) throw new Error('Open a web address first.');
    const page = groupPage(url, type);
    this.checkRoom(group);
    tab.state.pinned = true;
    this.setPageType(id, page.type);
    this.saveQuietly();
    this.emit();
  }

  /**
   * Moves a page from a space into a group, signed in as it was: its space's cookies for its address are copied into
   * the group's sign-ins, and it loads again there. The space keeps its copy, so its other pages stay signed in.
   */
  async moveToGroup(id: string, groupId: unknown): Promise<void> {
    const tab = this.requireTab(id);
    const group = this.spaces.list().find(space => space.id === groupId && space.group);
    if (!group) throw new Error('This group no longer exists.');
    if (tab.state.private) throw new Error('A private page can\'t join a group.');
    if (this.spaces.isGroup(tab.state.spaceId)) throw new Error('This page is in a group already.');
    const url = tab.committedUrl || tab.state.url;
    if (!url) throw new Error('Open a web address first.');
    this.checkRoom(group);
    await copyCookies(this.partition(tab), partitionOf(group.id), url);
    const page = this.putGroupPage(group.id, { url, type: typeFor(url) });
    this.select(page);
    this.drop(tab);
  }

  private checkRoom(group: BrowserSpace): void {
    if ([...this.tabs.values()].filter(tab => tab.state.spaceId === group.id && this.inGroup(tab)).length >= GROUP_PAGE_LIMIT) {
      throw new Error(`${group.name} holds ${GROUP_PAGE_LIMIT} pages, the most a group can. Remove one to add another.`);
    }
  }

  private putGroupPage(groupId: string, { url, type }: { url: string; type: PageType }): string {
    const id = randomUUID();
    const tab = this.tab({ id, url, title: '', name: null, favicon: null, pinned: true, spaceId: groupId, type });
    this.tabs.set(id, tab);
    // A page Shifting reads loads now, as at launch, whether or not it is shown.
    if (this.live(tab)) {
      this.createView(tab);
      void this.load(tab, url);
    }
    return id;
  }

  /**
   * What Shifting does with a page. A view keeps the timers and the reader it was made with, so a page that starts or
   * stops being read loads again where it was, in a new view.
   */
  setPageType(id: string, type: unknown): void {
    if (!isPageType(type)) throw new Error('Pick the page\'s type.');
    const tab = this.requireTab(id);
    if (tab.state.private) throw new Error('A private page is never read.');
    const url = tab.committedUrl || tab.state.url;
    if (!url) throw new Error('Open a web address first.');
    if (!fitsType(type, url)) throw new Error(`Only a ${PAGE_TYPES[type].label} address can be a ${PAGE_TYPES[type].label} page.`);
    if (tab.state.type === type) return;
    const wasLive = this.live(tab);
    tab.state.type = type;
    delete tab.state.workspaceIcon;
    this.saveQuietly();
    const view = tab.view && !tab.view.webContents.isDestroyed() ? tab.view : null;
    if (wasLive !== this.live(tab) && (view || this.live(tab))) {
      const shown = view !== null && this.attached === view;
      if (shown) this.detach();
      if (view) this.sleep(tab);
      const history = tab.asleep ?? undefined;
      this.createView(tab);
      void this.load(tab, tab.state.url, history);
      if (shown) this.present();
    }
    this.emit();
  }

  /** The only way a group's page closes; its workspace stays signed in, in the group's session. */
  removeGroupPage(id: string): void {
    const tab = this.requireTab(id);
    if (!this.inGroup(tab)) throw new Error('This page isn\'t in a group.');
    this.drop(tab);
  }

  /** Closes a page that was removed or moved, so Reopen closed page doesn't bring it back. */
  private drop(tab: Tab): void {
    tab.reopen = null;
    if (tab.view && !tab.view.webContents.isDestroyed()) {
      tab.closing = 'user';
      tab.view.webContents.close();
      return;
    }
    this.removeTab(tab);
  }

  /**
   * A link from a group's page or a page Shifting reads: the app's own address stays in the page; another address of
   * its type, such as a Slack file, opens in a window with the page's sign-ins; anything else opens as an ordinary
   * page, where links open.
   */
  private linkFromTyped(tab: Tab, url: string): Electron.WindowOpenHandlerResponse {
    const kind = PAGE_TYPES[tab.state.type];
    if (kind.inPage(url)) void this.navigate(tab.state.id, url).catch(() => {});
    else if (kind.live && kind.fits(url)) return { action: 'allow', overrideBrowserWindowOptions: this.popupOptions() };
    else this.open(url);
    return { action: 'deny' };
  }

  private space(requested: unknown, preferred: string | null = null): string {
    for (const id of [requested, preferred, this.lastSpaceId]) if (this.spaces.has(id) && !this.spaces.isGroup(id)) return id;
    // BrowserSpaces always keeps one ordinary space.
    return (this.spaces.list().find(space => !space.group) ?? this.spaces.list()[0]).id;
  }

  /** The running pages of a type, for that type's reader to show a conversation in. */
  typedPages(type: PageType): { id: string; contents: WebContents }[] {
    return [...this.tabs.values()].flatMap(tab => !tab.state.private && tab.state.type === type && tab.view && !tab.view.webContents.isDestroyed()
      ? [{ id: tab.state.id, contents: tab.view.webContents }] : []);
  }

  /** One of a group's own pages. A page opened in a group isn't, until it is added: it is pinned then. */
  private inGroup(tab: Tab): boolean {
    return !tab.state.private && tab.state.pinned && this.spaces.isGroup(tab.state.spaceId);
  }

  /** A page joins a group by being added and leaves it by being removed, never by a pin. */
  private checkGroupPin(tab: Tab, pinned: boolean): void {
    if (this.spaces.isGroup(tab.state.spaceId) && pinned !== tab.state.pinned) throw new Error(pinned ? 'Add the page to its group instead.' : 'A group\'s pages stay pinned.');
  }

  /** A page Shifting reads: it loads at launch, never sleeps and keeps its timers while hidden. One that browsed away isn't read. */
  private live(tab: Tab): boolean {
    return !tab.state.private && PAGE_TYPES[tab.state.type].live && fitsType(tab.state.type, tab.committedUrl || tab.state.url);
  }

  select(id: string): void {
    this.restore();
    const tab = this.requireTab(id);
    if (this.activeTabId !== id) this.unmountSurface();
    this.setActive(tab);
    if (!this.spaces.isGroup(tab.state.spaceId)) this.lastSpaceId = tab.state.spaceId;
    if (tab.state.url && (!tab.view || tab.view.webContents.isDestroyed())) {
      const history = tab.asleep ?? undefined;
      this.createView(tab);
      void this.load(tab, tab.state.url, history);
    }
    this.visit(tab);
    this.emit();
  }

  pin(id: string, pinned: boolean): void {
    if (typeof pinned !== 'boolean') throw new Error('Invalid pinned state.');
    if (pinned && this.requireTab(id).state.private) throw new Error('A private page can\'t be pinned.');
    if (pinned && !this.requireTab(id).state.url) throw new Error('Open a web address before pinning this page.');
    this.checkGroupPin(this.requireTab(id), pinned);
    this.persist(id, { pinned });
  }

  /** A page keeps the name the user gave it while its own title changes underneath. */
  rename(id: string, name: unknown): void {
    if (typeof name !== 'string') throw new Error('Invalid page name.');
    this.persist(id, { name: name.trim() || null });
  }

  /** Moves a page before another one, or to the end of its group, pinning or unpinning it on the way. */
  move(id: string, before: unknown, pinned: unknown): void {
    if (typeof pinned !== 'boolean' || (before !== null && typeof before !== 'string')) throw new Error('Invalid page move.');
    const tab = this.requireTab(id);
    if (pinned && !tab.state.url) throw new Error('Open a web address before pinning this page.');
    if (before === id) return;
    const target = before === null ? null : this.requireTab(before);
    if (tab.state.private || target?.state.private) throw new Error('Private pages stay with the private pages.');
    if (target && target.state.spaceId !== tab.state.spaceId) throw new Error('A page stays in its space.');
    this.checkGroupPin(tab, pinned);
    const order = [...this.tabs.values()].filter(other => other !== tab);
    const at = target ? order.indexOf(target) : order.length;
    order.splice(at, 0, tab);
    const previous = { tabs: this.tabs, pinned: tab.state.pinned };
    tab.state = { ...tab.state, pinned };
    this.tabs = new Map(order.map(other => [other.state.id, other]));
    try { this.save(); }
    catch (error) {
      this.tabs = previous.tabs;
      tab.state = { ...tab.state, pinned: previous.pinned };
      throw error;
    }
    this.emit();
  }

  mute(id: string, muted: unknown): void {
    if (typeof muted !== 'boolean') throw new Error('Invalid mute state.');
    const tab = this.requireTab(id);
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed()) return;
    contents.setAudioMuted(muted);
    tab.state.muted = muted;
    this.emit();
  }

  /** Brings back the last closed page with its back history. */
  reopenClosed(): void {
    this.restore();
    const page = this.closed.pop();
    if (!page) return;
    const id = randomUUID();
    const tab = this.tab({ id, url: page.entries[page.index].url, title: page.title, name: page.name, favicon: page.favicon, pinned: false, spaceId: this.space(page.spaceId) });
    this.tabs.set(id, tab);
    this.createView(tab);
    void this.load(tab, tab.state.url, { entries: page.entries, index: page.index });
    this.select(id);
  }

  private persist(id: string, update: Partial<Pick<Tab['state'], 'pinned' | 'name'>>): void {
    const tab = this.requireTab(id);
    const previous = tab.state;
    tab.state = { ...previous, ...update };
    try { this.save(); }
    catch (error) { tab.state = previous; throw error; }
    this.emit();
  }

  /** A native menu stays above the web view even when the work list is hidden. */
  showTabMenu(id: string): void {
    const tab = this.tabs.get(id);
    const window = this.window();
    if (!tab || tab.closing || !window || window.isDestroyed()) return;
    const { pinned, url, audible, muted, spaceId } = tab.state;
    const items: Electron.MenuItemConstructorOptions[] = [];
    const add = (label: string, action: () => void) => {
      items.push({ label, click: () => {
        // A page can close while its native menu is open.
        if (this.tabs.get(id) !== tab || tab.closing) return;
        try { action(); }
        catch (error) {
          void dialog.showMessageBox(window, { type: 'error', message: 'Unable to update the page.', detail: error instanceof Error ? error.message : String(error) });
        }
      } });
    };
    if (id !== this.activeTabId) add('Open page', () => this.select(id));
    if (url && !tab.state.private && !this.spaces.isGroup(spaceId)) add(pinned ? 'Unpin page' : 'Pin page', () => this.pin(id, !pinned));
    if (audible || muted) add(muted ? 'Unmute page' : 'Mute page', () => this.mute(id, !muted));
    if (url) add('Copy link', () => this.runKey('copy-link', tab));
    if (!pinned || id === this.activeTabId) {
      if (items.length) items.push({ type: 'separator' });
      add(pinned ? 'Minimize page' : 'Close page', () => this.close(id));
    }
    Menu.buildFromTemplate(items).popup({ window });
  }

  close(id: string, reason: 'user' | 'unused' = 'user'): void {
    const tab = this.tabs.get(id);
    if (!tab || tab.closing) return;
    if (tab.state.pinned) {
      if (this.activeTabId === id) this.hide();
      return;
    }
    tab.reopen = tab.state.private ? null : this.closedPage(tab);
    if (tab.view && !tab.view.webContents.isDestroyed()) {
      tab.closing = reason;
      try { tab.view.webContents.close({ waitForBeforeUnload: true }); }
      catch (error) { tab.closing = false; throw error; }
      return;
    }
    this.removeTab(tab);
  }

  private removeTab(tab: Tab): void {
    this.forgetTab(tab, tab.reopen);
    this.saveQuietly();
    this.emit();
  }

  private forgetTab(tab: Tab, reopen?: ClosedPage | null): void {
    // Closing the open page returns to the app; the rail is a set of pages, not a tab strip.
    if (this.activeTabId === tab.state.id) {
      this.unmountSurface();
      this.activeTabId = null;
    }
    this.tabs.delete(tab.state.id);
    this.removeQuestions(tab.state.id);
    if (reopen) {
      this.closed.push(reopen);
      if (this.closed.length > CLOSED_PAGES) this.closed.shift();
    }
    if (tab.state.private) closePopups(tab);
    if (tab.state.private && ![...this.tabs.values()].some(other => other.state.private)) this.endPrivate();
  }

  /** Closes every private page at once, which ends the private session. */
  closePrivatePages(): void {
    for (const tab of [...this.tabs.values()].filter(other => other.state.private)) {
      this.forgetTab(tab);
      if (tab.view && !tab.view.webContents.isDestroyed()) tab.view.webContents.close();
    }
    this.emit();
  }

  /** The private session's sign-ins, site data and cache go, and the next private page starts a new one. */
  private endPrivate(): void {
    const ended = sessions.fromPartition(this.privateSession);
    this.privateSession = privatePartition();
    void Promise.all([ended.clearStorageData(), ended.clearCache(), ended.clearAuthCache()])
      .catch(error => console.warn('Unable to clear the private pages\' data', error));
  }

  /** A closed page's open questions are answered no. */
  private removeQuestions(id: string): void {
    this.asking.get(id)?.(false);
    this.allowedOnce.delete(id);
    this.offers.delete(id);
    this.passkeyAnswers.get(id)?.(null);
    void this.loginAnswers.get(id)?.({});
  }

  private closedPage(tab: Tab): ClosedPage | null {
    const { title, name, favicon, spaceId } = tab.state;
    const url = tab.committedUrl || tab.state.url;
    const history = tab.view && !tab.view.webContents.isDestroyed() ? tab.view.webContents.navigationHistory : null;
    const entries = history?.getAllEntries() ?? tab.asleep?.entries ?? [];
    const index = history?.getActiveIndex() ?? tab.asleep?.index ?? -1;
    if (/^https?:/i.test(entries[index]?.url ?? '')) return { title, name, favicon, spaceId, entries, index };
    return url ? { title, name, favicon, spaceId, entries: [{ url, title }], index: 0 } : null;
  }

  hide(): void {
    this.unmountSurface();
    this.setActive(null);
    this.emit();
  }

  /** Count time away from a page from when it leaves the front, even if the window closes. */
  private setActive(next: Tab | null): void {
    const previous = this.activeTabId ? this.tabs.get(this.activeTabId) : undefined;
    const now = Date.now();
    if (previous) previous.usedAt = now;
    if (next) next.usedAt = now;
    this.activeTabId = next?.state.id ?? null;
    if (previous && previous !== next && isNewWebPage(previous.state)) this.forgetTab(previous);
    if ([previous, next].some(tab => tab?.state.url && !tab.state.private)) this.saveQuietly();
  }

  mount(id: string, target: unknown, allowFocusRestore: unknown = true): void {
    if (typeof allowFocusRestore !== 'boolean') throw new Error('Invalid browser focus restoration');
    const window = this.window();
    if (!window || window.isDestroyed()) return;
    const bounds = browserBounds(target, window);
    if (this.activeTabId !== id || !this.tabs.has(id)) return;
    this.surface = { id, bounds, allowFocusRestore };
    this.present();
  }

  setBounds(id: string, target: unknown): void {
    if (this.surface?.id === id) this.mount(id, target, this.surface.allowFocusRestore);
  }

  unmount(id: string): void {
    if (this.surface?.id === id) this.unmountSurface();
  }

  /** Renderer reload drops layout, never the live website or its history. */
  rendererNavigated({ isSameDocument, isMainFrame }: { isSameDocument: boolean; isMainFrame: boolean }): void {
    // Hash navigation keeps React mounted, so the open page's slot will not mount it again.
    if (isSameDocument || !isMainFrame) return;
    this.unmountSurface();
  }

  releaseWindow(): void {
    this.linkStatus.close();
    this.unmountSurface();
    this.setActive(null);
    const hadPrivate = [...this.tabs.values()].some(tab => tab.state.private);
    const views = [...this.tabs.values()].map(tab => tab.view);
    this.tabs.clear();
    this.restored = false;
    for (const view of views) if (view && !view.webContents.isDestroyed()) view.webContents.close();
    if (hadPrivate) this.endPrivate();
  }

  async navigate(id: string, address: unknown, web?: unknown): Promise<void> {
    const url = normalizeWebAddress(address);
    const tab = this.requireTab(id);
    if (web === true) tab.githubWeb = true;
    else if (!tab.githubWeb && gitHubLink(url, this.watched)) return this.sendGitHubLink(url, id);
    if (!tab.view || tab.view.webContents.isDestroyed()) this.createView(tab);
    await this.load(tab, url);
  }

  back(id: string): void {
    const contents = this.requireTab(id).view?.webContents;
    if (contents && !contents.isDestroyed() && contents.navigationHistory.canGoBack()) contents.navigationHistory.goBack();
  }

  forward(id: string): void {
    const contents = this.requireTab(id).view?.webContents;
    if (contents && !contents.isDestroyed() && contents.navigationHistory.canGoForward()) contents.navigationHistory.goForward();
  }

  find(id: string, text: string, options: Electron.FindInPageOptions): void {
    if (typeof text !== 'string' || !text || !options || typeof options !== 'object'
      || typeof options.forward !== 'boolean' || typeof options.findNext !== 'boolean') throw new Error('Invalid page search.');
    const tab = this.requireTab(id);
    const contents = tab.view?.webContents;
    if (this.activeTabId === id && !tab.state.error && contents && !contents.isDestroyed()) contents.findInPage(text, options);
  }

  stopFind(id: string): void {
    const contents = this.tabs.get(id)?.view?.webContents;
    if (contents && !contents.isDestroyed()) contents.stopFindInPage('clearSelection');
  }

  /**
   * A page key pressed while Shifting's own controls have focus and a page is in front. ⌘F stays with the app, whose
   * Find bar handles it.
   */
  appKey(input: Electron.Input): boolean {
    const key = pageKey(input);
    // ⌥⌘← and ⌥⌘→ go through here from everywhere in the app, or a tab strip or list with the focus would take the arrow as well.
    if (input.alt && (key === 'back' || key === 'forward')) {
      if (!input.isAutoRepeat) this.stepApp(key === 'back' ? -1 : 1);
      return true;
    }
    // Beside the app with focus in it, the app keeps the keys it uses itself; ⌘W or ⌘R would otherwise close or reload Shifting.
    if (this.appFocused && (key === 'back' || key === 'forward')) return false;
    const tab = this.activeTabId === null ? undefined : this.tabs.get(this.activeTabId);
    if (!key || key === 'find' || !tab) return false;
    if (!input.isAutoRepeat) this.runKey(key, tab);
    return true;
  }

  /** Whether focus is in the app beside a page rather than on the page's side. */
  setAppFocused(focused: unknown): void {
    if (typeof focused !== 'boolean') throw new Error('Invalid choice.');
    this.appFocused = focused;
  }

  /** A trackpad swipe between pages, when macOS is set to swipe with three fingers. */
  swipe(direction: string): void {
    if (direction === 'right') this.stepApp(-1);
    if (direction === 'left') this.stepApp(1);
  }

  /** Back and Forward are the app's, which goes through the page's own steps before it leaves the page. */
  private stepApp(direction: -1 | 1): void {
    const window = this.window();
    if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
    window.webContents.send('inapp:step', { direction, inPage: this.activeTabId !== null && !this.appFocused });
  }

  /** Pages in the order the rail shows them: space by space, pinned before open. */
  private railOrder(): Tab[] {
    const tabs = [...this.tabs.values()];
    return [
      ...this.spaces.list().flatMap(space => [true, false].flatMap(pinned => tabs.filter(tab => !tab.state.private && tab.state.spaceId === space.id && tab.state.pinned === pinned))),
      ...tabs.filter(tab => tab.state.private),
    ];
  }

  private runKey(key: PageKey, tab: Tab): void {
    const window = this.window();
    const contents = tab.view && !tab.view.webContents.isDestroyed() ? tab.view.webContents : null;
    const page = key.startsWith('page-') ? Number(key.slice(5)) : 0;
    if (page) {
      const order = this.railOrder();
      const target = page === 9 ? order.at(-1) : order[page - 1];
      if (target) this.select(target.state.id);
      return;
    }
    switch (key) {
      case 'bookmark':
        if (!/^https?:/i.test(tab.state.url) || !window || window.isDestroyed() || window.webContents.isDestroyed()) return;
        this.bookmarkPage(tab.state.id);
        window.webContents.focus();
        window.webContents.send('inapp:bookmark-box', tab.state.id);
        return;
      case 'find':
      case 'fill':
        if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
        window.webContents.focus();
        window.webContents.send(`inapp:${key}`, tab.state.id);
        return;
      case 'ask':
        if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
        window.webContents.focus();
        window.webContents.send('inapp:ask', { tabId: tab.state.id, quote: '', link: null, url: tab.committedUrl, toggle: true });
        return;
      case 'new': return tab.state.private ? this.newPrivatePage() : this.newPage(tab.state.spaceId);
      case 'close': return this.close(tab.state.id);
      case 'reload': return this.reload(tab.state.id);
      case 'hard-reload': return contents ? contents.reloadIgnoringCache() : this.reload(tab.state.id);
      case 'back': return this.stepApp(-1);
      case 'forward': return this.stepApp(1);
      case 'zoom-in': return this.setZoom(tab.state.id, 'in');
      case 'zoom-out': return this.setZoom(tab.state.id, 'out');
      case 'zoom-reset': return this.setZoom(tab.state.id, 'reset');
      case 'print': return this.print(tab.state.id);
      case 'inspect': return contents?.openDevTools({ mode: 'detach' });
      case 'copy-link': if (tab.state.url) this.copy(tab.committedUrl || tab.state.url);
    }
  }

  /** Copies from ⇧⌘C or one of macOS's own menus. The window then says so, as after a copy of its own. */
  private copy(text: string, what = 'Link copied'): void {
    void clipboard.writeText(text).then(() => {
      const window = this.window();
      if (window && !window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send('inapp:copied', what);
    });
  }

  /** Save Link As and Save Image As always ask where. */
  private saveAs(contents: WebContents, url: string): void {
    this.downloads.askFor(url);
    contents.downloadURL(url);
  }

  private runMenu(action: string, tab: Tab, clicked: Electron.ContextMenuParams): void {
    const contents = tab.view?.webContents;
    if (!contents || contents.isDestroyed()) return;
    const [kind, value = ''] = action.split(/:(.*)/s);
    const search = `https://www.google.com/search?q=${encodeURIComponent(clicked.selectionText.trim())}`;
    switch (kind) {
      case 'open-link': return this.addTab(clicked.linkURL, false, tab.state.spaceId, false, tab.state.private === true);
      case 'open-link-background': return this.addTab(clicked.linkURL, true, tab.state.spaceId, false, tab.state.private === true);
      case 'open-link-private': return this.addTab(clicked.linkURL, false, tab.state.spaceId, false, true);
      case 'open-link-space': return this.open(clicked.linkURL, value);
      case 'open-link-browser': return void openInOtherBrowser(clicked.linkURL, value).catch(error => console.warn('Unable to open the link elsewhere', error));
      case 'copy-link': return this.copy(clicked.linkURL);
      case 'copy-link-markdown': return this.copy(markdownLink(clicked.linkText, clicked.linkURL), 'Markdown link copied');
      case 'save-link': return this.saveAs(contents, clicked.linkURL);
      case 'copy-image': return contents.copyImageAt(clicked.x, clicked.y);
      case 'save-image': return this.saveAs(contents, clicked.srcURL);
      case 'copy-image-address': return this.copy(clicked.srcURL, 'Image address copied');
      case 'copy': return contents.copy();
      case 'cut': tab.typed = true; return contents.cut();
      case 'paste': tab.typed = true; return contents.paste();
      case 'search': return this.addTab(search, false, tab.state.spaceId, false, tab.state.private === true);
      case 'look-up': return contents.showDefinitionForSelection();
      case 'attach-picture':
      case 'attach-text': {
        const window = this.window();
        if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
        window.webContents.focus();
        window.webContents.send('inapp:attach', { tabId: tab.state.id, kind: kind === 'attach-picture' ? 'picture' : 'text' });
        return;
      }
      case 'ask':
      case 'ask-link': {
        const window = this.window();
        if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
        window.webContents.focus();
        window.webContents.send('inapp:ask', { tabId: tab.state.id, quote: kind === 'ask' ? clicked.selectionText.trim().slice(0, QUOTE_LIMIT) : '', link: kind === 'ask-link' ? withoutSecrets(clicked.linkURL) : null,
          url: clicked.pageURL });
        return;
      }
      case 'spell': return contents.replaceMisspelling(value);
      case 'add-word': return void contents.session.addWordToSpellCheckerDictionary(clicked.misspelledWord);
      case 'back': return this.back(tab.state.id);
      case 'forward': return this.forward(tab.state.id);
      case 'reload': return this.reload(tab.state.id);
      case 'print': return this.print(tab.state.id);
      case 'inspect': return contents.inspectElement(clicked.x, clicked.y);
    }
  }

  stop(id: string): void {
    const contents = this.requireTab(id).view?.webContents;
    if (contents && !contents.isDestroyed()) contents.stop();
  }

  reload(id: string): void {
    const tab = this.requireTab(id);
    if (!tab.state.url) return;
    if (!tab.view || tab.view.webContents.isDestroyed()) {
      this.createView(tab);
      void this.load(tab, tab.state.url);
      return;
    }
    tab.state.error = null;
    tab.state.loading = true;
    this.present();
    this.emit();
    tab.view.webContents.reload();
  }

  private addTab(url: string, background: boolean, spaceId: string, githubWeb = false, privately = false): void {
    const id = randomUUID();
    const tab = this.tab({ id, url, title: url ? '' : privately ? 'New private page' : 'New page', name: null, favicon: null, pinned: false, spaceId });
    tab.githubWeb = githubWeb;
    if (privately) tab.state.private = true;
    this.tabs.set(id, tab);
    if (!url && !this.attached) {
      // A local New page takes keystrokes in the window, even when another native view had focus.
      const window = this.window();
      if (window && !window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.focus();
    }
    if (background) {
      this.saveQuietly();
      this.createView(tab);
      void this.load(tab, url);
    }
    else this.select(id);
  }

  private tab({ usedAt = Date.now(), ...saved }: Omit<SavedTab, 'type'> & { type?: PageType }): Tab {
    return {
      state: { ...saved, type: saved.type ?? 'plain', loading: false, canGoBack: false, canGoForward: false, error: null, audible: false, muted: false, history: false, zoom: 1 },
      view: null, loadVersion: 0, committedUrl: saved.url, closing: false, usedAt,
    };
  }

  private restore(): void {
    if (this.restored) return;
    this.restored = true;
    let missingTime = false;
    try {
      for (const saved of restoredTabs(JSON.parse(fs.readFileSync(this.storagePath(), 'utf8')))) {
        missingTime ||= saved.usedAt === undefined;
        const spaceId = this.spaces.isGroup(saved.spaceId) ? saved.spaceId : this.space(saved.spaceId);
        this.tabs.set(saved.id, this.tab({ ...saved, spaceId, pinned: saved.pinned || spaceId === saved.spaceId && this.spaces.isGroup(spaceId) }));
      }
    }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to restore browser pages', error);
    }
    // Give pages saved before we tracked visits one full window, without starting it over on every launch.
    if (this.closeExpired(Date.now()) || missingTime) this.saveQuietly();
    // Shifting reads these pages, so they load at launch instead of waiting to be picked.
    for (const tab of this.tabs.values()) {
      if (!this.live(tab)) continue;
      this.createView(tab);
      void this.load(tab, tab.state.url);
    }
  }

  /**
   * Pages come back after a restart in rail order. A New page with no address does not, nor does an open page on a
   * sign-in step or an address holding a one-time code; a page the user pinned always does.
   */
  private save(): void {
    const saved: SavedTab[] = [...this.tabs.values()].filter(tab => !tab.state.private)
      .map(({ state: { id, url, title, name, favicon, pinned, spaceId, type }, committedUrl, usedAt }) => ({ id, url: committedUrl || url, title, name, favicon, pinned, spaceId, type, usedAt }))
      // A page opened in a group but never added closes when the group is left, so it never comes back.
      .filter(tab => tab.url && (tab.pinned || !this.spaces.isGroup(tab.spaceId) && safeToKeep(tab.url)));
    writePrivateJson(this.storagePath(), saved);
  }

  // ponytail: rewrites the whole file on each title or address change; fine for a rail of pages.
  private saveQuietly(): void {
    try { this.save(); }
    catch (error) { console.warn('Unable to save browser pages', error); }
  }

  /** Only a page that loaded and stayed in view counts as visited, so a background page or a passing redirect never does. */
  private visit(tab: Tab): void {
    if (tab.state.private) return;
    tab.visit ??= setTimeout(() => {
      tab.visit = undefined;
      const contents = tab.view?.webContents;
      if (this.tabs.get(tab.state.id) !== tab || this.activeTabId !== tab.state.id || tab.state.error !== null
        || !contents || contents.isDestroyed() || contents.isLoadingMainFrame()) return;
      this.recent.add({ url: contents.getURL(), title: tab.state.title, favicon: tab.state.favicon, spaceId: tab.state.spaceId });
    }, VISIT_MS);
  }

  private requireTab(id: string): Tab {
    this.restore();
    const tab = this.tabs.get(id);
    if (!tab) throw new Error('The browser tab is closed.');
    return tab;
  }

  private emit(): void {
    const state = this.getState();
    const window = this.window();
    if (window && !window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send('inapp:state', state);
  }

  private unmountSurface(): void {
    this.surface = null;
    this.detach();
  }

  private detach(): void {
    const view = this.attached;
    this.attached = null;
    this.linkStatus.hide();
    const window = this.window();
    if (view) {
      view.setVisible(false);
      if (window && !window.isDestroyed()) window.contentView.removeChildView(view);
    }
    if (view && window && !window.isDestroyed()) window.webContents.focus();
  }

  private present(): void {
    const window = this.window();
    const tab = this.surface && this.surface.id === this.activeTabId ? this.tabs.get(this.surface.id) : null;
    if (!window || window.isDestroyed() || !tab?.view || tab.view.webContents.isDestroyed() || tab.state.error || !this.surface) {
      this.detach();
      return;
    }
    const { width, height } = window.getContentBounds();
    tab.view.setBounds(tab.fullScreen ? { x: 0, y: 0, width, height } : this.surface.bounds);
    if (this.attached === tab.view) return;
    this.detach();
    window.contentView.addChildView(tab.view);
    tab.view.setVisible(true);
    this.onPresent();
    this.attached = tab.view;
    if (this.surface.allowFocusRestore) tab.view.webContents.focus();
  }

  private createView(tab: Tab): void {
    const webPreferences = browserPreferences(this.partition(tab), passkeys && !tab.state.private);
    // A hidden page's timers slow down; a page Shifting reads must answer Slack's pings on time.
    if (this.live(tab)) webPreferences.backgroundThrottling = false;
    const view = new WebContentsView({ webPreferences });
    tab.view = view;
    this.watchLivePage(tab);
    tab.asleep = null;
    tab.typed = false;
    view.setVisible(false);
    view.setBackgroundColor('#00000000');
    const contents = view.webContents;
    limitBrowserPermissions(contents.session);
    this.downloads.watch(contents.session);
    this.preloadSignIns(contents.session);
    this.tryHttpsFirst(contents.session);
    const current = () => this.tabs.get(tab.state.id) === tab && tab.view === view;
    const update = () => {
      if (!current() || contents.isDestroyed()) return;
      const url = contents.getURL();
      if (/^https?:/i.test(url)) tab.state.url = url;
      tab.state.title = contents.getTitle();
      tab.state.canGoBack = contents.navigationHistory.canGoBack();
      tab.state.canGoForward = contents.navigationHistory.canGoForward();
      tab.state.step = Math.max(contents.navigationHistory.getActiveIndex(), 0);
      tab.state.loading = tab.state.error === null && contents.isLoadingMainFrame();
      this.saveQuietly();
      this.visit(tab);
      this.emit();
    };
    contents.on('did-start-navigation', (_event, url, inPlace, mainFrame) => {
      if (!current() || !mainFrame) return;
      tab.state.certError = null;
      if (!inPlace) {
        tab.state.certException = false;
        tab.state.blockedPopup = null;
      }
      // A question and an "allow this time" belong to the site the page showed.
      if (!inPlace && originOf(url) !== originOf(tab.committedUrl)) {
        this.asking.get(tab.state.id)?.(false);
        this.allowedOnce.delete(tab.state.id);
      }
      tab.state.error = null;
      tab.state.loading = true;
      if (!inPlace) tab.state.favicon = null;
      // The address changes when the new page commits: a page sending itself to a slow site must not show that site over its own.
      this.present();
      this.emit();
    });
    const committed = () => {
      if (!current() || contents.isDestroyed()) return;
      // Each new address must stay open on its own, not on the time the one before it spent.
      clearTimeout(tab.visit);
      tab.visit = undefined;
      const url = contents.getURL();
      if (/^https?:/i.test(url)) {
        tab.committedUrl = url;
        // Pages that declare no icon link never raise page-favicon-updated, so ask for the site default.
        tab.state.favicon ??= faviconUrl(new URL('/favicon.ico', url).href);
        this.applyZoom(tab);
        this.countLogins(tab);
      }
      update();
    };
    contents.on('did-navigate', committed);
    contents.on('did-navigate', () => { if (current()) tab.typed = false; });
    contents.on('input-event', (_event, input) => { if (current() && typing(input)) tab.typed = true; });
    contents.on('did-navigate', () => this.answered(contents.id));
    // A new load is never the hook's own redirect, so it ends the try; otherwise its timer could load the old address over it.
    contents.on('did-start-navigation', (_event, _url, inPlace, mainFrame) => {
      if (mainFrame && !inPlace) this.answered(contents.id);
    });
    // A redirect to another https address means the site answered; one back to http is the request hook's to judge.
    contents.on('did-redirect-navigation', (_event, url, _inPlace, mainFrame) => {
      if (mainFrame && url.startsWith('https:') && url !== this.upgrades.get(contents.id)?.https) this.answered(contents.id);
    });
    // A pull request or issue link on a page goes to Shifting's page instead of GitHub's.
    contents.on('will-navigate', event => {
      if (!current() || !this.leavesPage(tab, event.url, tab.committedUrl) || !this.pressed(tab, contents)) return;
      event.preventDefault();
      this.sendGitHubLink(event.url, tab.state.id);
    });
    // GitHub moves between its pages without loading one, so that move is caught after it happens and undone.
    contents.on('did-navigate-in-page', (_event, url, isMainFrame) => {
      const from = tab.committedUrl;
      committed();
      if (!current() || !isMainFrame || !this.leavesPage(tab, url, from) || !this.pressed(tab, contents)) return;
      this.sendGitHubLink(url, tab.state.id);
      if (contents.navigationHistory.canGoBack()) contents.navigationHistory.goBack();
    });
    contents.on('did-start-loading', update);
    contents.on('did-stop-loading', update);
    contents.on('page-title-updated', update);
    contents.on('context-menu', (_event, params) => {
      if (!current()) return;
      const entries = contextMenuEntries(params, { spaces: this.spaces.list().filter(space => !space.group), spaceId: tab.state.spaceId, browsers: otherBrowsers(), private: tab.state.private === true });
      const item = (entry: MenuEntry): Electron.MenuItemConstructorOptions => entry === 'separator' ? { type: 'separator' } : {
        label: entry.label, enabled: entry.enabled ?? true,
        ...(entry.submenu ? { submenu: entry.submenu.map(item) } : { click: () => this.runMenu(entry.action, tab, params) }),
      };
      const window = this.window();
      Menu.buildFromTemplate(entries.map(item)).popup(window && !window.isDestroyed() ? { window } : {});
    });
    contents.on('update-target-url', (_event, url) => {
      const window = this.window();
      if (!url || !current() || this.attached !== view || !window || window.isDestroyed() || tab.fullScreen) return this.linkStatus.hide();
      this.linkStatus.show(window, view.getBounds(), url);
    });
    contents.on('page-favicon-updated', (_event, urls) => {
      if (!current()) return;
      tab.state.favicon = urls.map(faviconUrl).find(url => url !== null) ?? null;
      this.saveQuietly();
      this.emit();
    });
    // A pinch or ⌘-scroll zooms the page itself; keep that level for the site.
    contents.on('zoom-changed', (_event, direction) => {
      if (current()) this.setZoom(tab.state.id, direction);
    });
    contents.on('audio-state-changed', ({ audible }) => {
      if (!current()) return;
      tab.state.audible = audible;
      this.emit();
    });
    contents.on('did-fail-load', (_event, code, description, url, mainFrame) => {
      if (!current() || !mainFrame || code === -3) return;
      // An https address tried in place of http fails over to http, without an error or certificate page.
      if (this.fallBack(contents.id, true)) return;
      if (/^https?:/i.test(url)) tab.state.url = url;
      // Chromium's certificate errors are -200 to -299; the warning page shows what certificate-error saw.
      if (code > -300 && code <= -200 && pendingCert && pendingCert.url === url) tab.state.certError = pendingCert.warning;
      this.fail(tab, `Unable to load this page: ${description}`);
    });
    let pendingCert: { url: string; warning: NonNullable<InAppBrowserTab['certError']> } | null = null;
    contents.on('certificate-error', (event, url, error, certificate, callback, isMainFrame) => {
      if (!current() || !isMainFrame) return callback(false);
      const site = host(url);
      if (this.certExceptions.has(`${site} ${certificate.fingerprint}`)) {
        event.preventDefault();
        tab.state.certException = true;
        return callback(true);
      }
      pendingCert = { url, warning: { host: site, error, issuer: certificate.issuerName, validUntil: new Date(certificate.validExpiry * 1000).toISOString(), fingerprint: certificate.fingerprint } };
      callback(false);
    });
    // Without preventDefault Electron cancels the sign-in itself.
    contents.on('login', (event, details, info, callback) => {
      if (!current()) return;
      event.preventDefault();
      this.askLogin(tab, details.url, info, callback);
    });
    contents.on('will-prevent-unload', event => {
      if (!current()) return;
      // A background cleanup must never prompt, or keep trying a page that reported unsaved changes.
      if (tab.closing === 'unused') {
        tab.closing = false;
        tab.typed = true;
        return;
      }
      const window = this.window();
      if (!window || window.isDestroyed()) { tab.closing = false; return; }
      // The decision must be synchronous so this event can permit the pending unload.
      const response = dialog.showMessageBoxSync(window, {
        type: 'question', message: 'Leave this page?', detail: 'Changes you made may not be saved.', buttons: ['Stay', 'Leave'], defaultId: 0, cancelId: 0,
      });
      if (response === 1) event.preventDefault();
      else {
        tab.closing = false;
        tab.state.url = tab.committedUrl;
        tab.state.loading = false;
        this.emit();
      }
    });
    contents.on('destroyed', () => {
      if (!current()) return;
      // Electron clears view.webContents when it is destroyed; retries need a new native view.
      tab.view = null;
      if (tab.closing) this.removeTab(tab);
      // Shifting marks every close of its own, and quitting destroys no view, so the page called window.close(), as a
      // sign-in's last page does. Electron honors that where Chrome would not, and the page is gone, so it closes.
      else this.close(tab.state.id);
    });
    contents.on('render-process-gone', () => {
      if (!current()) return;
      tab.closing = false;
      this.fail(tab, 'This page stopped unexpectedly. Reload to try again.');
    });
    // Taking the key here keeps it from the page and from the menu, whose ⌘W and ⌘R would close or reload Shifting.
    contents.on('before-input-event', (event, input) => {
      const key = pageKey(input);
      if (!key || !current() || this.activeTabId !== tab.state.id) return;
      event.preventDefault();
      if (!input.isAutoRepeat) this.runKey(key, tab);
    });
    contents.on('enter-html-full-screen', () => {
      if (!current()) return;
      tab.fullScreen = true;
      const window = this.window();
      if (window && !window.isDestroyed() && !window.isFullScreen()) {
        this.pageMadeFullScreen = true;
        window.setFullScreen(true);
      }
      this.present();
    });
    contents.on('leave-html-full-screen', () => {
      if (!current()) return;
      tab.fullScreen = false;
      const window = this.window();
      if (this.pageMadeFullScreen && window && !window.isDestroyed()) window.setFullScreen(false);
      this.pageMadeFullScreen = false;
      this.present();
    });
    contents.on('found-in-page', (_event, result) => {
      if (!current() || this.activeTabId !== tab.state.id) return;
      const window = this.window();
      if (!window || window.isDestroyed() || window.webContents.isDestroyed()) return;
      window.webContents.send('find:result', { activeMatchOrdinal: result.activeMatchOrdinal, matches: result.matches, tabId: tab.state.id });
    });
    const activated = userActivation(contents);
    contents.setWindowOpenHandler(({ url, disposition }) => {
      if (!current()) return { action: 'deny' };
      try { url = normalizeWebAddress(url); }
      catch { return { action: 'deny' }; }
      if (!activated()) {
        // ponytail: the latest one only, as Chrome's list would hold several; a page that keeps trying repaints only on a new address.
        if (tab.state.blockedPopup !== url) {
          tab.state.blockedPopup = url;
          this.emit();
        }
        return { action: 'deny' };
      }
      const typed = this.inGroup(tab) || PAGE_TYPES[tab.state.type].live;
      if (!tab.githubWeb && gitHubLink(url, this.watched)) this.sendGitHubLink(url, null);
      // Chromium supplies tab dispositions for modified clicks and target="_blank".
      else if ((disposition === 'background-tab' || disposition === 'foreground-tab') && typed) return this.linkFromTyped(tab, url);
      else if (disposition === 'background-tab' || disposition === 'foreground-tab') this.addTab(url, disposition === 'background-tab', tab.state.spaceId, false, tab.state.private === true);
      // A window.open with a size, such as "Sign in with Google", is a small window that keeps its opener and closes itself.
      else if (disposition === 'new-window') return { action: 'allow', overrideBrowserWindowOptions: this.popupOptions() };
      else void this.navigate(tab.state.id, url).catch(() => {});
      return { action: 'deny' };
    });
    contents.on('did-create-window', popup => this.watchPopup(popup, tab));
  }

  /** The user just clicked or typed in this page, in front of them. Without that a page could bring up a pull request of its choice over and over. */
  private pressed(tab: Tab, contents: WebContents): boolean {
    return this.activeTabId === tab.state.id && Date.now() - (lastInput.get(contents) ?? Number.NEGATIVE_INFINITY) < ACTIVATION_MS;
  }

  private popupOptions(): Electron.BrowserWindowConstructorOptions {
    const parent = this.window();
    // Over a full-screen Shifting, a fullscreenable child opens full screen too, and closing it drops Shifting out of its Space
    // still screen-sized, with its window buttons under the menu bar.
    // Electron takes what a window looks like from the page's own words, unless it's said here: one without a frame, kept on top, could lie over
    // the address bar and show another site's name.
    return { width: 520, height: 680, minWidth: 320, minHeight: 320, fullscreenable: false, ...(parent && !parent.isDestroyed() ? { parent } : {}), show: true, ...PLAIN_WINDOW };
  }

  /** A sign-in window's own links: a new window again, or a page in the rail in its opener's space. */
  private watchPopup(popup: BrowserWindow, tab: Tab): void {
    (tab.popups ??= new Set()).add(popup);
    popup.once('closed', () => tab.popups?.delete(popup));
    titleBySite(popup);
    const activated = userActivation(popup.webContents);
    popup.webContents.setWindowOpenHandler(({ url, disposition }) => {
      if (!activated()) return { action: 'deny' };
      try { url = normalizeWebAddress(url); }
      catch { return { action: 'deny' }; }
      if (disposition === 'new-window') return { action: 'allow', overrideBrowserWindowOptions: this.popupOptions() };
      if (this.inGroup(tab)) this.open(url);
      else this.addTab(url, disposition === 'background-tab', tab.state.spaceId, false, tab.state.private === true);
      return { action: 'deny' };
    });
    popup.webContents.on('did-create-window', nested => this.watchPopup(nested, tab));
  }

  private fail(tab: Tab, message: string): void {
    tab.state.error = message;
    tab.state.loading = false;
    this.present();
    this.emit();
  }

  private async load(tab: Tab, url: string, history?: Electron.RestoreOptions): Promise<void> {
    const version = ++tab.loadVersion;
    tab.state.history = false;
    tab.state.bookmarks = false;
    tab.state.error = null;
    tab.state.loading = true;
    tab.state.url = url;
    this.present();
    this.emit();
    try {
      const contents = tab.view?.webContents;
      await (history ? contents?.navigationHistory.restore(history) : contents?.loadURL(url));
    }
    catch (error) {
      if (this.tabs.get(tab.state.id) !== tab || tab.loadVersion !== version || (error as { code?: string }).code === 'ERR_ABORTED') return;
      this.fail(tab, error instanceof Error ? error.message : 'Unable to load this page.');
    }
  }
}

/**
 * A long page's first part, cut at a paragraph near the limit, with the last heading it reaches; a short one whole. Blank runs fold, since
 * what counts is the words.
 */
export function cutPageText(text: string, headings: string[], limit = PAGE_TEXT_LIMIT): Pick<WebPageRead, 'read' | 'text' | 'stopsAt'> {
  const clean = text.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  if (clean.length <= limit) return { read: 'WHOLE', text: clean };
  const paragraph = clean.lastIndexOf('\n', limit);
  const part = clean.slice(0, paragraph > limit / 2 ? paragraph : limit).trimEnd();
  let stopsAt: string | undefined;
  let at = -1;
  for (const heading of headings) {
    const found = part.lastIndexOf(heading);
    if (found > at) [at, stopsAt] = [found, heading];
  }
  return { read: 'PART', text: part, ...(stopsAt === undefined ? {} : { stopsAt }) };
}

/** An address without the heading it opens at. Some sites name the page itself after the #, as #/ or #!. */
const wholePage = (address: string): string => /^[^#]*#[!/]/.test(address) ? address : address.split('#', 1)[0];

/** The links a page shows as a task gets them: each address once, without secrets, and none to a sign-in step or to the page itself. */
function pageLinks(found: unknown, page: string): PageLink[] {
  const links = new Map<string, string>();
  for (const [address, words] of Array.isArray(found) ? found as [unknown, unknown][] : []) {
    let url: string;
    try { url = wholePage(withoutSecrets(normalizeWebAddress(address))); }
    catch { continue; }
    if (url.length > LINK_ADDRESS_MAX || url === wholePage(page) || signInAddress(url)) continue;
    // A picture often links to where the words beside it lead, so the first words name an address.
    if (!links.get(url)) links.set(url, typeof words === 'string' ? words : '');
  }
  return [...links].map(([url, text]) => ({ url, text }));
}

/** Whether the page finished loading in time; a failed load or the time running out is false. */
function loaded(contents: WebContents, ms: number): Promise<boolean> {
  return new Promise(resolve => {
    const done = (ok: boolean) => {
      clearTimeout(timer);
      contents.off('did-stop-loading', stop);
      contents.off('did-fail-load', fail);
      resolve(ok);
    };
    const stop = () => done(true);
    const fail = (_event: unknown, code: number, _description: string, _url: string, mainFrame: boolean) => { if (mainFrame && code !== -3) done(false); };
    const timer = setTimeout(() => done(false), ms);
    contents.on('did-stop-loading', stop);
    contents.on('did-fail-load', fail);
  });
}

export function registerBrowserTabIpc(tabs: BrowserTabs, window: () => BrowserWindow | null): void {
  const trusted = (event: IpcMainInvokeEvent) => {
    const current = window();
    if (!current || current.isDestroyed() || event.sender !== current.webContents || event.senderFrame !== current.webContents.mainFrame) {
      throw new Error('Browser controls are only available from the app.');
    }
  };
  ipcMain.handle('inapp:state', event => { trusted(event); return tabs.getState(); });
  ipcMain.handle('inapp:recent', event => { trusted(event); return tabs.recentPages(); });
  ipcMain.handle('inapp:recent:clear', (event, range: unknown) => { trusted(event); tabs.clearRecentPages(range); });
  ipcMain.handle('inapp:data:clear', (event, request: unknown) => { trusted(event); return tabs.clearBrowsingData(request); });
  ipcMain.handle('inapp:site:clear', (event, id: string) => { trusted(event); return tabs.clearSiteData(id); });
  ipcMain.handle('inapp:history', event => { trusted(event); tabs.openHistory(); });
  ipcMain.handle('inapp:bookmarks', event => { trusted(event); tabs.openBookmarks(); });
  ipcMain.handle('inapp:app-focus', (event, focused: unknown) => { trusted(event); tabs.setAppFocused(focused); });
  ipcMain.handle('inapp:capture', (event, id: string) => { trusted(event); return tabs.capture(id); });
  ipcMain.handle('inapp:picture:hold', (event, id: string) => { trusted(event); return tabs.holdPicture(id); });
  ipcMain.handle('inapp:picture:area', (event, id: string, area: unknown) => { trusted(event); return tabs.pictureArea(id, area); });
  ipcMain.handle('inapp:picture:drop', event => { trusted(event); tabs.dropPicture(); });
  ipcMain.handle('inapp:page-text', (event, id: string) => { trusted(event); return tabs.pageText(id); });
  ipcMain.handle('inapp:print', (event, id: string) => { trusted(event); tabs.print(id); });
  ipcMain.handle('inapp:zoom', (event, id: string, direction: unknown) => { trusted(event); tabs.setZoom(id, direction); });
  ipcMain.handle('inapp:popup:open', (event, id: string) => { trusted(event); tabs.openBlockedPopup(id); });
  ipcMain.handle('inapp:zoom:default', event => { trusted(event); return tabs.defaultZoom(); });
  ipcMain.handle('inapp:zoom:default:set', (event, level: unknown) => { trusted(event); tabs.setDefaultZoom(level); });
  ipcMain.handle('inapp:sleep', event => { trusted(event); return tabs.sleepAfter(); });
  ipcMain.handle('inapp:sleep:set', (event, minutes: unknown) => { trusted(event); tabs.setSleepAfter(minutes); });
  ipcMain.handle('inapp:close-unused', event => { trusted(event); return tabs.closesUnusedPages(); });
  ipcMain.handle('inapp:close-unused:set', (event, enabled: unknown) => { trusted(event); tabs.setCloseUnusedPages(enabled); });
  ipcMain.handle('inapp:open', (event, url: unknown, space: unknown, web: unknown) => { trusted(event); tabs.open(url, space, web); });
  ipcMain.handle('inapp:new', (event, space: unknown) => { trusted(event); tabs.newPage(space); });
  ipcMain.handle('inapp:new-private', event => { trusted(event); tabs.newPrivatePage(); });
  ipcMain.handle('inapp:close-private', event => { trusted(event); tabs.closePrivatePages(); });
  ipcMain.handle('inapp:space', (event, id: string, space: unknown) => { trusted(event); tabs.setTabSpace(id, space); });
  ipcMain.handle('inapp:spaces:add', (event, name: unknown) => { trusted(event); tabs.addSpace(name); });
  ipcMain.handle('inapp:spaces:rename', (event, id: unknown, name: unknown) => { trusted(event); tabs.renameSpace(id, name); });
  ipcMain.handle('inapp:spaces:remove', (event, id: unknown) => { trusted(event); return tabs.removeSpace(id); });
  ipcMain.handle('inapp:spaces:links', (event, id: unknown) => { trusted(event); tabs.setLinksSpace(id); });
  ipcMain.handle('inapp:groups:add', (event, name: unknown, pages: unknown) => { trusted(event); return tabs.addGroup(name, pages); });
  ipcMain.handle('inapp:groups:add-page', (event, groupId: unknown, url: unknown, type: unknown) => { trusted(event); tabs.addGroupPage(groupId, url, type); });
  ipcMain.handle('inapp:groups:add-open-page', (event, id: string, type: unknown) => { trusted(event); tabs.addToGroup(id, type); });
  ipcMain.handle('inapp:groups:move', (event, id: string, groupId: unknown) => { trusted(event); return tabs.moveToGroup(id, groupId); });
  ipcMain.handle('inapp:page-type', (event, id: string, type: unknown) => { trusted(event); tabs.setPageType(id, type); });
  ipcMain.handle('inapp:groups:remove-page', (event, id: string) => { trusted(event); tabs.removeGroupPage(id); });
  ipcMain.handle('inapp:select', (event, id: string) => { trusted(event); tabs.select(id); });
  ipcMain.handle('inapp:pin', (event, id: string, pinned: boolean) => { trusted(event); tabs.pin(id, pinned); });
  ipcMain.handle('inapp:rename', (event, id: string, name: unknown) => { trusted(event); tabs.rename(id, name); });
  ipcMain.handle('inapp:move', (event, id: string, before: unknown, pinned: unknown) => { trusted(event); tabs.move(id, before, pinned); });
  ipcMain.handle('inapp:mute', (event, id: string, muted: unknown) => { trusted(event); tabs.mute(id, muted); });
  ipcMain.handle('inapp:reopen', event => { trusted(event); tabs.reopenClosed(); });
  ipcMain.handle('inapp:tab-menu', (event, id: string) => { trusted(event); tabs.showTabMenu(id); });
  ipcMain.handle('inapp:close', (event, id: string) => { trusted(event); tabs.close(id); });
  ipcMain.handle('inapp:hide', event => { trusted(event); tabs.hide(); });
  ipcMain.handle('inapp:mount', (event, id: string, target: unknown, allowFocusRestore: unknown = true) => { trusted(event); tabs.mount(id, target, allowFocusRestore); });
  ipcMain.handle('inapp:bounds', (event, id: string, target: unknown) => { trusted(event); tabs.setBounds(id, target); });
  ipcMain.handle('inapp:unmount', (event, id: string) => { trusted(event); tabs.unmount(id); });
  ipcMain.handle('inapp:back', (event, id: string) => { trusted(event); tabs.back(id); });
  ipcMain.handle('inapp:forward', (event, id: string) => { trusted(event); tabs.forward(id); });
  ipcMain.handle('inapp:reload', (event, id: string) => { trusted(event); tabs.reload(id); });
  ipcMain.handle('inapp:stop', (event, id: string) => { trusted(event); tabs.stop(id); });
  ipcMain.handle('inapp:selection', (event, id: string) => { trusted(event); return tabs.selection(id); });
  ipcMain.handle('inapp:read', (event, id: string, withText: unknown) => { trusted(event); return tabs.readPage(id, withText); });
  ipcMain.handle('inapp:passkey', (event, id: string, credentialId: unknown) => { trusted(event); tabs.answerPasskey(id, credentialId); });
  ipcMain.handle('inapp:login', (event, id: string, answer: unknown) => { trusted(event); tabs.answerLogin(id, answer); });
  ipcMain.handle('inapp:cert:continue', (event, id: string) => { trusted(event); tabs.continueWithCertificate(id); });
  // Pages report a sent sign-in form; the sender is checked inside, since any page can send this.
  ipcMain.on('browser:sign-in', (event, data: unknown) => tabs.signedIn(event, data));
  ipcMain.on('browser:search', event => tabs.shortcutFrom(event, 'search'));
  ipcMain.on('browser:address', event => tabs.shortcutFrom(event, 'address'));
  ipcMain.handle('inapp:password:answer', (event, id: string, choice: unknown, username: unknown) => { trusted(event); tabs.answerPassword(id, choice, username); });
  ipcMain.handle('inapp:password:warning', (event, id: string, choice: unknown) => { trusted(event); tabs.answerPasswordWarning(id, choice); });
  ipcMain.handle('inapp:password:logins', (event, id: string) => { trusted(event); return tabs.pageLogins(id); });
  ipcMain.handle('inapp:password:fill', (event, id: string, loginId: unknown) => { trusted(event); return tabs.fill(id, loginId); });
  ipcMain.handle('passwords:list', event => {
    trusted(event);
    return { logins: tabs.passwords.list(), never: tabs.passwords.never(), trusted: tabs.passwords.trustedSites(), offers: tabs.passwords.offers() };
  });
  ipcMain.handle('passwords:check-up', event => { trusted(event); return tabs.passwords.checkUp(); });
  ipcMain.handle('bookmarks:list', event => { trusted(event); return tabs.bookmarks.list(); });
  ipcMain.handle('bookmarks:folder', (event, title: unknown, parentId: unknown) => { trusted(event); return tabs.bookmarks.addFolder(title, parentId); });
  ipcMain.handle('bookmarks:edit', (event, id: unknown, changes: unknown) => { trusted(event); tabs.bookmarks.edit(id, changes); tabs.bookmarksChanged(); });
  ipcMain.handle('bookmarks:remove', (event, id: unknown) => { trusted(event); const pages = tabs.bookmarks.remove(id); tabs.bookmarksChanged(); return pages; });
  ipcMain.handle('inapp:bookmark', (event, id: string) => { trusted(event); return tabs.bookmarkPage(id); });
  const bookmarkSources = (): BookmarkSource[] => [
    ...chromeProfiles().map(profile => ({ id: `chrome/${profile.dir}`, name: `Chrome · ${profile.name}` })),
    ...firefoxProfiles(),
  ];
  ipcMain.handle('bookmarks:sources', event => { trusted(event); return bookmarkSources(); });
  ipcMain.handle('bookmarks:import', (event, id: unknown) => {
    trusted(event);
    const source = bookmarkSources().find(entry => entry.id === id);
    if (!source) throw new Error('Those bookmarks are no longer on this Mac.');
    const nodes = source.id.startsWith('firefox/') ? firefoxBookmarks(source.id) : chromeBookmarks(source.id.slice('chrome/'.length));
    const result = tabs.bookmarks.import(source.name, nodes);
    tabs.bookmarksChanged();
    return result;
  });
  ipcMain.handle('bookmarks:import-file', event => { trusted(event); return tabs.importBookmarkFile(); });
  // macOS keeps Safari's bookmarks from other apps, so they come through Safari's own export.
  ipcMain.handle('bookmarks:open-safari', event => { trusted(event); return shell.openPath('/Applications/Safari.app').then(failed => { if (failed) throw new Error('Safari could not be opened.'); }); });
  ipcMain.handle('passwords:check-leaks', event => { trusted(event); return tabs.passwords.checkLeaks(pwnedPasswords); });
  ipcMain.handle('passwords:trusted:remove', (event, origin: unknown) => { trusted(event); tabs.passwords.untrust(origin); });
  ipcMain.handle('passwords:reveal', (event, id: unknown) => { trusted(event); return tabs.revealPassword(id); });
  ipcMain.handle('passwords:copy', (event, id: unknown) => { trusted(event); return tabs.copyPassword(id); });
  ipcMain.handle('passwords:lock', event => { trusted(event); tabs.lockPasswords(); });
  ipcMain.handle('passwords:edit', (event, id: unknown, username: unknown, password: unknown) => { trusted(event); tabs.passwords.edit(id, username, password); });
  ipcMain.handle('passwords:remove', (event, id: unknown) => { trusted(event); tabs.passwords.remove(id); });
  ipcMain.handle('passwords:never:remove', (event, origin: unknown) => { trusted(event); tabs.passwords.setNever(origin, false); });
  ipcMain.handle('passwords:offers', (event, offers: unknown) => { trusted(event); tabs.passwords.setOffers(offers); });
  ipcMain.handle('passwords:import', event => { trusted(event); return tabs.importPasswords(); });
  ipcMain.handle('passwords:sources', event => { trusted(event); return tabs.passwordSources(); });
  ipcMain.handle('browser:trash-import', event => { trusted(event); return tabs.trashImportedFile(); });
  // Safari's passwords leave only through the Passwords app's own export.
  ipcMain.handle('passwords:open-apple', event => { trusted(event); return shell.openPath('/System/Applications/Passwords.app').then(failed => { if (failed) throw new Error('The Passwords app could not be opened.'); }); });
  ipcMain.handle('passwords:import-browser', (event, id: unknown) => { trusted(event); return tabs.importBrowserPasswords(id); });
  ipcMain.handle('inapp:permission:answer', (event, id: string, choice: unknown) => { trusted(event); tabs.answerPermission(id, choice); });
  ipcMain.handle('inapp:site', (event, origin: unknown) => { trusted(event); return tabs.sitePermissions(origin); });
  ipcMain.handle('inapp:site:set', (event, origin: unknown, permission: unknown, choice: unknown) => { trusted(event); tabs.setSitePermission(origin, permission, choice); });
  ipcMain.handle('inapp:sites', event => { trusted(event); return tabs.siteSettings(); });
  ipcMain.handle('inapp:site:reset', (event, origin: unknown) => { trusted(event); tabs.resetSite(origin); });
  ipcMain.handle('inapp:downloads', event => { trusted(event); return tabs.downloads.list(); });
  ipcMain.handle('inapp:downloads:cancel', (event, id: string) => { trusted(event); tabs.downloads.cancel(id); });
  ipcMain.handle('inapp:downloads:retry', (event, id: string) => { trusted(event); tabs.downloads.retry(id); });
  ipcMain.handle('inapp:downloads:open', (event, id: string) => { trusted(event); return tabs.downloads.open(id); });
  ipcMain.handle('inapp:downloads:show', (event, id: string) => { trusted(event); tabs.downloads.show(id); });
  ipcMain.handle('inapp:downloads:settings', event => { trusted(event); return tabs.downloads.settings(); });
  ipcMain.handle('inapp:downloads:ask', (event, ask: unknown) => {
    trusted(event);
    if (typeof ask !== 'boolean') throw new Error('Invalid choice.');
    tabs.downloads.update({ ask });
  });
  ipcMain.handle('inapp:downloads:folder', event => {
    trusted(event);
    const current = window();
    const options: Electron.OpenDialogOptions = { properties: ['openDirectory', 'createDirectory'], defaultPath: tabs.downloads.settings().folder, buttonLabel: 'Save Here' };
    return (current ? dialog.showOpenDialog(current, options) : dialog.showOpenDialog(options)).then(picked => {
      if (picked.canceled || !picked.filePaths[0]) return null;
      tabs.downloads.update({ folder: picked.filePaths[0] });
      return picked.filePaths[0];
    });
  });
  ipcMain.handle('inapp:navigate', (event, id: string, url: unknown, web: unknown) => { trusted(event); return tabs.navigate(id, url, web); });
}
