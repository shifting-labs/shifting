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
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import type { BrowserWindow } from 'electron';
import { EventEmitter } from 'node:events';
import { allowsAppCall, registerAppPage } from './appPage';
import { BrowserTabs, browserBounds, cutPageText, gitHubLink, limitBrowserPermissions, pageFileName, pageKey, refusePageCalls, registerBrowserTabIpc, siteTitle, turnOnPasskeys } from './browserTabs';

const electron = vi.hoisted(() => ({
  views: [] as unknown[], handlers: new Map<string, (...args: unknown[]) => unknown>(), appForProtocol: vi.fn(), showMessageBox: vi.fn(), showMessageBoxSync: vi.fn(),
  configureWebAuthn: vi.fn(), cleared: [] as string[], copied: [] as string[], cookies: {} as Record<string, Partial<Electron.Cookie & Electron.CookiesSetDetails>[]>, touchId: true, promptTouchID: vi.fn(async () => {}), menus: [] as Electron.MenuItemConstructorOptions[][],
  /** Keeps a page's first load from finishing while it is set. */
  hold: null as Promise<void> | null,
}));
vi.mock('electron', async () => {
  const { EventEmitter } = await import('node:events');
  return {
    app: { getApplicationNameForProtocol: electron.appForProtocol, configureWebAuthn: electron.configureWebAuthn },
    screen: { getCursorScreenPoint: () => ({ x: 300, y: 200 }) },
    clipboard: { writeText: async (text: string) => { electron.copied.push(text); }, readText: async () => electron.copied.at(-1) ?? '', clear: () => { electron.copied.push(''); } },
    webContents: { fromFrame: (frame: { contents?: unknown }) => frame.contents,
      fromId: (id: number) => (electron.views as { webContents: { id: number } }[]).find(view => view.webContents.id === id)?.webContents },
    safeStorage: { isEncryptionAvailable: () => true, encryptString: (text: string) => Buffer.from(`k${text}`), decryptString: (data: Buffer) => data.toString().slice(1) },
    systemPreferences: { canPromptTouchID: () => electron.touchId, promptTouchID: electron.promptTouchID },
    Menu: { buildFromTemplate: (template: Electron.MenuItemConstructorOptions[]) => { electron.menus.push(template); return { popup: vi.fn() }; } },
    BrowserWindow: { fromWebContents: (): null => null, getFocusedWindow: (): null => null },
    dialog: { showMessageBox: electron.showMessageBox, showMessageBoxSync: electron.showMessageBoxSync },
    ipcMain: { handle: (channel: string, handler: (...args: unknown[]) => unknown) => electron.handlers.set(channel, handler), on: vi.fn() },
    session: { fromPartition: (partition: string) => ({
      clearStorageData: async (options?: { origin?: string }) => { electron.cleared.push(`storage ${partition}${options?.origin ? ` ${options.origin}` : ''}`); },
      clearCache: async () => { electron.cleared.push(`cache ${partition}`); },
      clearAuthCache: async () => { electron.cleared.push(`auth ${partition}`); },
      cookies: {
        get: async () => electron.cookies[partition] ?? [],
        set: async (details: Electron.CookiesSetDetails) => { (electron.cookies[partition] ??= []).push(details); },
      },
    }) },
    WebContentsView: class {
      webContents = Object.assign(new EventEmitter(), {
        id: electron.views.length + 1, url: '', title: '', destroyed: false, preventUnload: false, formValue: '', scrollY: 0, history: [] as Electron.NavigationEntry[],
        session: Object.assign(new EventEmitter(), { setPermissionCheckHandler: vi.fn(), setPermissionRequestHandler: vi.fn(), registerPreloadScript: vi.fn(), getPreloadScripts: () => [],
          webRequest: { onBeforeRequest: vi.fn() }, isPersistent: () => String(this.options?.webPreferences?.partition).startsWith('persist:') }),
        mainFrame: {}, send: vi.fn(), executeJavaScript: vi.fn(),
        isDestroyed: () => this.webContents.destroyed,
        getURL: () => this.webContents.url,
        getTitle: () => this.webContents.title,
        isLoadingMainFrame: () => false,
        navigationHistory: {
          canGoBack: () => true, canGoForward: () => true, goBack: vi.fn(), goForward: vi.fn(),
          getAllEntries: () => this.webContents.history, getActiveIndex: () => this.webContents.history.length - 1,
          restore: vi.fn(async ({ entries, index }: Electron.RestoreOptions) => {
            this.webContents.history = entries;
            this.webContents.url = entries[index ?? 0].url;
            this.webContents.emit('did-start-navigation', {}, this.webContents.url, false, true);
            this.webContents.emit('did-navigate');
          }),
        },
        loadURL: vi.fn(async (url: string) => {
          if (electron.hold) await electron.hold;
          this.webContents.url = url;
          this.webContents.history.push({ url, title: '' });
          this.webContents.emit('did-start-navigation', {}, url, false, true);
          this.webContents.emit('did-navigate');
        }),
        close: vi.fn((options?: { waitForBeforeUnload: boolean }) => {
          if (options?.waitForBeforeUnload && this.webContents.preventUnload) {
            const event = { preventDefault: vi.fn() };
            this.webContents.emit('will-prevent-unload', event);
            if (!event.preventDefault.mock.calls.length) return;
          }
          this.webContents.destroyed = true;
          this.webContents.emit('destroyed');
        }),
        reload: vi.fn(), reloadIgnoringCache: vi.fn(), openDevTools: vi.fn(), focus: vi.fn(), setWindowOpenHandler: vi.fn(), findInPage: vi.fn(), stopFindInPage: vi.fn(), setAudioMuted: vi.fn(),
        setZoomFactor: vi.fn(), print: vi.fn(), downloadURL: vi.fn(), copy: vi.fn(), inspectElement: vi.fn(),
        capturePage: vi.fn(async () => ({ isEmpty: () => this.webContents.url === '', toDataURL: () => 'data:image/png;base64,AAAA' })),
      });
      setVisible = vi.fn();
      getBounds = () => bounds;
      setBounds = vi.fn();
      setBackgroundColor = vi.fn();
      constructor(readonly options: Electron.WebContentsViewConstructorOptions) { electron.views.push(this); }
    },
  };
});
type MockView = {
  options: Electron.WebContentsViewConstructorOptions;
  webContents: EventEmitter & {
    id: number; url: string; title: string; formValue: string; scrollY: number; destroyed: boolean; preventUnload: boolean;
    loadURL: ReturnType<typeof vi.fn>; close: ReturnType<typeof vi.fn>; reload: ReturnType<typeof vi.fn>; focus: ReturnType<typeof vi.fn>;
    reloadIgnoringCache: ReturnType<typeof vi.fn>;
    findInPage: ReturnType<typeof vi.fn>; stopFindInPage: ReturnType<typeof vi.fn>;
    navigationHistory: { goBack: ReturnType<typeof vi.fn>; restore: ReturnType<typeof vi.fn> };
    history: Electron.NavigationEntry[]; setAudioMuted: ReturnType<typeof vi.fn>; setZoomFactor: ReturnType<typeof vi.fn>; print: ReturnType<typeof vi.fn>;
    setWindowOpenHandler: ReturnType<typeof vi.fn>;
    session: EventEmitter & { setPermissionCheckHandler: ReturnType<typeof vi.fn>; setPermissionRequestHandler: ReturnType<typeof vi.fn>; webRequest: { onBeforeRequest: ReturnType<typeof vi.fn> } };
  };
  setVisible: ReturnType<typeof vi.fn>; setBounds: ReturnType<typeof vi.fn>;
};
const view = (index: number) => electron.views[index] as MockView;
/** A click in the page, which lets it open one window or page. */
const clickIn = (contents: EventEmitter) => contents.emit('input-event', {}, { type: 'mouseDown' });
const bounds = { x: 48, y: 80, width: 800, height: 600 };
let directory: string;
let file: string;
let tabs: BrowserTabs;
let window: BrowserWindow;
let fullScreen: boolean;
let sender: { mainFrame: object; send: ReturnType<typeof vi.fn>; focus: ReturnType<typeof vi.fn>; getZoomFactor: ReturnType<typeof vi.fn<() => number>>; isDestroyed: () => boolean };
let contentView: { addChildView: ReturnType<typeof vi.fn>; removeChildView: ReturnType<typeof vi.fn> };
beforeEach(() => {
  electron.views.length = 0;
  electron.handlers.clear();
  electron.showMessageBoxSync.mockReset().mockReturnValue(0);
  electron.hold = null;
  electron.cleared.length = 0;
  electron.copied.length = 0;
  electron.touchId = true;
  electron.promptTouchID.mockReset().mockResolvedValue(undefined);
  electron.menus.length = 0;
  directory = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-browser-test-'));
  file = path.join(directory, 'browser-tabs.json');
  sender = { mainFrame: {}, send: vi.fn(), focus: vi.fn(), getZoomFactor: vi.fn().mockReturnValue(1), isDestroyed: () => false };
  contentView = { addChildView: vi.fn(), removeChildView: vi.fn() };
  fullScreen = false;
  window = {
    webContents: sender, contentView, isDestroyed: () => false, getContentBounds: () => ({ x: 0, y: 0, width: 1000, height: 800 }),
    isFullScreen: () => fullScreen, setFullScreen: (value: boolean) => { fullScreen = value; },
  } as unknown as BrowserWindow;
  tabs = new BrowserTabs(() => window, () => file);
});
afterEach(() => { vi.useRealTimers(); tabs.releaseWindow(); fs.rmSync(directory, { recursive: true, force: true }); });
function open(url: string): string {
  tabs.open(url);
  return tabs.getState().activeTabId as string;
}

it('focuses a local new page without loading until an address is submitted', async () => {
  tabs.newPage();
  const first = tabs.getState().activeTabId as string;
  expect(sender.focus).toHaveBeenCalled();
  expect(tabs.getState().tabs).toMatchObject([{ id: first, url: '', title: 'New page', pinned: false, loading: false }]);
  tabs.select(first);
  tabs.mount(first, bounds);
  tabs.reload(first);
  expect(electron.views).toHaveLength(0);
  expect(() => tabs.pin(first, true)).toThrow('Open a web address');
  expect(fs.existsSync(file)).toBe(false);
  await expect(tabs.navigate(first, '')).rejects.toThrow('Enter a web address');
  expect(electron.views).toHaveLength(0);
  await tabs.navigate(first, 'example.com');
  expect(electron.views).toHaveLength(1);
  expect(view(0).webContents.loadURL).toHaveBeenCalledWith('https://example.com/');
  expect(tabs.getState().tabs[0]).toMatchObject({ id: first, url: 'https://example.com/' });
  expect(contentView.addChildView).toHaveBeenLastCalledWith(view(0));
  tabs.hide();
  expect(tabs.getState().tabs).toHaveLength(1);
  tabs.pin(first, true);
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].url).toBe('https://example.com/');
});

it('drops a New page when leaving it, but not when its view is covered or selected again', () => {
  tabs.newPage();
  const first = tabs.getState().activeTabId as string;
  tabs.mount(first, bounds);
  tabs.unmount(first);
  tabs.select(first);
  expect(tabs.getState()).toMatchObject({ activeTabId: first, tabs: [{ id: first }] });
  tabs.newPage();
  const second = tabs.getState().activeTabId;
  expect(second).not.toBe(first);
  expect(tabs.getState().tabs).toMatchObject([{ id: second }]);
  tabs.hide();
  tabs.reopenClosed();
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [] });
  expect(electron.views).toHaveLength(0);
});

it('keeps History, Bookmarks and sites when switching away from an empty page', () => {
  const site = open('https://example.com/');
  tabs.openHistory();
  tabs.openBookmarks();
  tabs.newPage();
  tabs.select(site);
  expect(tabs.getState()).toMatchObject({ activeTabId: site, tabs: [{ id: site }, { history: true }, { bookmarks: true }] });
  tabs.newPrivatePage();
  tabs.hide();
  expect(tabs.getState().tabs).toHaveLength(3);
  expect(electron.cleared).toHaveLength(3);
});

it('only takes the address shortcut from the active page’s main frame', () => {
  const id = open('https://example.com/');
  const contents = view(0).webContents as unknown as Electron.WebContents;
  const address = (senderFrame: object) => tabs.shortcutFrom({ sender: contents, senderFrame } as Electron.IpcMainEvent, 'address');
  address({});
  expect(sender.focus).not.toHaveBeenCalled();
  address(contents.mainFrame);
  expect(sender.send).toHaveBeenLastCalledWith('inapp:address', id);
  expect(sender.focus).toHaveBeenCalledOnce();
  tabs.hide();
  address(contents.mainFrame);
  expect(sender.focus).toHaveBeenCalledOnce();
});

it('restores pinned pages before opening a local new page through trusted IPC', () => {
  fs.writeFileSync(file, JSON.stringify([{ id: 'saved', url: 'https://example.com/', title: 'Saved' }]));
  registerBrowserTabIpc(tabs, () => window);
  electron.handlers.get('inapp:new')?.({ sender, senderFrame: sender.mainFrame });
  expect(tabs.getState().tabs).toEqual([
    expect.objectContaining({ id: 'saved', pinned: true }), expect.objectContaining({ url: '', title: 'New page', pinned: false }),
  ]);
  expect(electron.views).toHaveLength(0);
});

it('saves a new page pinned while its first address is still loading', async () => {
  const url = 'https://example.com/first';
  let ready: () => void = () => {};
  electron.hold = new Promise<void>(resolve => { ready = resolve; });
  tabs.newPage();
  const id = tabs.getState().activeTabId as string;
  const navigating = tabs.navigate(id, url);
  tabs.pin(id, true);
  expect(view(0).webContents.url).toBe('');
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0]).toMatchObject({ id, url });
  ready();
  await navigating;
  expect(view(0).webContents.url).toBe(url);
});

it('denies sensitive permissions before loading an untrusted browser page', () => {
  open('https://example.com/');
  const contents = view(0).webContents;
  const check = contents.session.setPermissionCheckHandler.mock.calls[0][0];
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  for (const permission of ['clipboard-read', 'notifications', 'geolocation', 'media', 'fileSystem']) {
    expect(check(contents, permission, 'https://example.com', {})).toBe(false);
    const result = vi.fn();
    request(contents, permission, result, {});
    expect(result).toHaveBeenCalledOnce();
    expect(result).toHaveBeenCalledWith(false);
  }
  expect(contents.session.setPermissionRequestHandler.mock.invocationCallOrder[0]).toBeLessThan(contents.loadURL.mock.invocationCallOrder[0]);
});

it('allows local network access only for Okta sign-in pages', () => {
  open('https://example.com/');
  const contents = view(0).webContents;
  const check = contents.session.setPermissionCheckHandler.mock.calls[0][0];
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  const granted = (permission: string, url: string): boolean => {
    const result = vi.fn();
    request(contents, permission, result, { requestingUrl: url });
    expect(check(contents, permission, new URL(url).origin, {})).toBe(result.mock.calls[0][0]);
    return result.mock.calls[0][0];
  };
  for (const permission of ['local-network-access', 'local-network', 'loopback-network']) {
    expect(granted(permission, 'https://example.okta.com/app/github/sso/saml')).toBe(true);
    for (const url of ['https://example.com/', 'http://example.okta.com/', 'https://evilokta.com/', 'https://okta.com.example.com/']) {
      expect(granted(permission, url)).toBe(false);
    }
  }
  expect(granted('clipboard-read', 'https://example.okta.com/')).toBe(false);
});

it('lets every page write to the clipboard and go full screen', () => {
  open('https://example.com/');
  const contents = view(0).webContents;
  const check = contents.session.setPermissionCheckHandler.mock.calls[0][0];
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  for (const permission of ['clipboard-sanitized-write', 'fullscreen']) {
    expect(check(contents, permission, 'https://example.com', {})).toBe(true);
    const result = vi.fn();
    request(contents, permission, result, { requestingUrl: 'https://example.com/' });
    expect(result).toHaveBeenCalledWith(true);
  }
});

it('answers only registered app documents in their own top frame and accepts browser sign-in reports', () => {
  type Listener = (event: { sender: { session: object }; senderFrame?: object }, ...args: unknown[]) => unknown;
  const handlers = new Map<string, Listener>();
  const listeners = new Map<string, Listener>();
  const ipc = { handle: (channel: string, listener: Listener) => handlers.set(channel, listener), on: (channel: string, listener: Listener) => listeners.set(channel, listener) };
  refusePageCalls(ipc as unknown as Electron.IpcMain);
  const page = Object.assign(new EventEmitter(), { setPermissionCheckHandler: vi.fn(), setPermissionRequestHandler: vi.fn(), isPersistent: () => true });
  limitBrowserPermissions(page as unknown as Electron.Session);
  const senderFrame = { url: 'http://127.0.0.1:5173/#/home' };
  const sender = Object.assign(new EventEmitter(), { session: {}, mainFrame: senderFrame });
  const app = { sender, senderFrame };
  registerAppPage(sender as unknown as Electron.WebContents, 'http://127.0.0.1:5173', 'main');
  ipc.handle('terminal:open', () => 'opened');
  const heard = vi.fn();
  ipc.on('terminal:write', heard);
  ipc.on('browser:sign-in', heard);
  expect(handlers.get('terminal:open')?.(app)).toBe('opened');
  expect(() => handlers.get('terminal:open')?.({ sender, senderFrame: { ...senderFrame } })).toThrow();
  expect(() => handlers.get('terminal:open')?.({ sender: { ...sender }, senderFrame })).toThrow();
  expect(() => handlers.get('terminal:open')?.({ sender: { session: page } })).toThrow('Web pages can\'t make this call.');
  listeners.get('terminal:write')?.({ sender: { session: page } }, 'from the page');
  listeners.get('browser:sign-in')?.({ sender: { session: page } }, 'sign-in report');
  listeners.get('terminal:write')?.(app, 'from the app');
  senderFrame.url = 'http://127.0.0.1:5173/another-page';
  expect(() => handlers.get('terminal:open')?.(app)).toThrow();
  listeners.get('terminal:write')?.(app, 'from another document');
  expect(heard.mock.calls.map(call => call[1])).toEqual(['sign-in report', 'from the app']);
});

it('keeps the privileged window on its own page through navigations and server redirects', () => {
  const contents = new EventEmitter();
  const open = vi.fn();
  registerAppPage(contents as unknown as Electron.WebContents, 'http://127.0.0.1:5173', 'main', open);
  const preventDefault = vi.fn();
  contents.emit('will-navigate', { url: 'http://127.0.0.1:5173/#/work', preventDefault });
  expect(preventDefault).not.toHaveBeenCalled();
  for (const url of ['http://127.0.0.1:51730/', 'http://127.0.0.1:5173/another-page', 'https://example.com/']) {
    contents.emit('will-navigate', { url, preventDefault });
    expect(open).toHaveBeenLastCalledWith(url);
  }
  contents.emit('will-redirect', { url: 'https://example.com/', isMainFrame: true, preventDefault });
  expect(preventDefault).toHaveBeenCalledTimes(4);
  // A mail's frame keeps what it was given, and a link in it opens no other app.
  contents.emit('will-frame-navigate', { url: 'about:srcdoc', isMainFrame: false, preventDefault });
  expect(preventDefault).toHaveBeenCalledTimes(4);
  contents.emit('will-frame-navigate', { url: 'https://example.com/sign-in', isMainFrame: false, preventDefault });
  expect(open).toHaveBeenLastCalledWith('https://example.com/sign-in');
  contents.emit('will-frame-navigate', { url: 'ssh://example.com', isMainFrame: false, preventDefault });
  expect(preventDefault).toHaveBeenCalledTimes(6);
  expect(open).toHaveBeenLastCalledWith('https://example.com/sign-in');
});

it.each([
  ['notices', 'file:///example/notices.html', 'notices:dismiss', 'ide:save'],
  ['editor', 'shifting-ide://app/ide/index.html', 'ide:save', 'notices:dismiss'],
] as const)('limits %s to its own bridge', (surface, url, allowed, unrelated) => {
  const senderFrame = { url };
  const sender = Object.assign(new EventEmitter(), { mainFrame: senderFrame });
  registerAppPage(sender as unknown as Electron.WebContents, url, surface);
  const event = { sender, senderFrame } as unknown as Electron.IpcMainEvent;
  expect(allowsAppCall(event, allowed)).toBe(true);
  for (const channel of [unrelated, 'terminal:open', 'app:update-install', 'remote:sign-in']) expect(allowsAppCall(event, channel)).toBe(false);
});

it('asks before a page opens a link in another app, only after a click, with Cancel first', async () => {
  open('https://calendar.google.com/');
  const contents = view(0).webContents;
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  const opens = async (externalURL: string, click = true): Promise<boolean> => {
    if (click) clickIn(contents);
    const result = vi.fn();
    request(contents, 'openExternal', result, { externalURL, requestingUrl: 'https://calendar.google.com/r/week' });
    await vi.waitFor(() => expect(result).toHaveBeenCalledOnce());
    return result.mock.calls[0][0];
  };
  electron.appForProtocol.mockReset().mockReturnValue('zoom.us');
  electron.showMessageBox.mockReset().mockResolvedValueOnce({ response: 0 }).mockResolvedValueOnce({ response: 1 });
  expect(await opens('zoommtg://zoom.us/join?confno=1')).toBe(true);
  expect(electron.showMessageBox).toHaveBeenCalledWith(expect.objectContaining({
    message: 'Open zoom.us?', detail: 'calendar.google.com wants to open this link in zoom.us.', defaultId: 1, cancelId: 1,
  }));
  expect(await opens('zoommtg://zoom.us/join?confno=2')).toBe(false);
  // Without a click, or again on the same click, a page can't raise the question.
  electron.showMessageBox.mockReset();
  expect(await opens('zoommtg://zoom.us/join?confno=3', false)).toBe(false);
  clickIn(contents);
  electron.showMessageBox.mockResolvedValueOnce({ response: 1 });
  expect(await opens('zoommtg://zoom.us/join?confno=4', false)).toBe(false);
  expect(await opens('zoommtg://zoom.us/join?confno=5', false)).toBe(false);
  expect(electron.showMessageBox).toHaveBeenCalledOnce();

  let answer: (value: { response: number }) => void = () => {};
  electron.showMessageBox.mockReset().mockReturnValueOnce(new Promise(resolve => { answer = resolve; }));
  const first = vi.fn();
  clickIn(contents);
  request(contents, 'openExternal', first, { externalURL: 'slack://open', requestingUrl: 'https://example.com/' });
  expect(await opens('slack://open')).toBe(false);
  answer({ response: 0 });
  await vi.waitFor(() => expect(first).toHaveBeenCalledWith(true));
  expect(electron.showMessageBox).toHaveBeenCalledOnce();

  electron.appForProtocol.mockReturnValue('');
  electron.showMessageBox.mockReset();
  expect(await opens('nothing-handles-this://x')).toBe(false);
  expect(electron.showMessageBox).not.toHaveBeenCalled();
});

it('asks which passkey signs in from a pop-out window in a macOS sheet', async () => {
  open('https://github.com/login');
  const { session } = view(0).webContents;
  expect(session.listenerCount('select-webauthn-account')).toBe(1);
  const accounts = [{ credentialId: 'first', name: 'octocat' }, { credentialId: 'second', displayName: 'Mona' }];
  const choose = async (response: number | Error) => {
    if (response instanceof Error) electron.showMessageBox.mockReset().mockRejectedValueOnce(response);
    else electron.showMessageBox.mockReset().mockResolvedValueOnce({ response });
    const callback = vi.fn();
    session.emit('select-webauthn-account', {}, { relyingPartyId: 'github.com', accounts, frame: null }, callback);
    await vi.waitFor(() => expect(callback).toHaveBeenCalledOnce());
    return callback.mock.calls[0][0];
  };
  expect(await choose(1)).toBe('second');
  expect(electron.showMessageBox).toHaveBeenCalledWith(expect.objectContaining({
    message: 'Choose a passkey', detail: 'Sign in to github.com as:', buttons: ['octocat', 'Mona', 'Cancel'], cancelId: 2,
  }));
  expect(await choose(2)).toBeUndefined();
  expect(await choose(new Error('No window'))).toBeUndefined();
});

it('offers sites passkeys only once they are on', () => {
  const hidden = (index: number) => view(index).options.webPreferences?.disableBlinkFeatures;
  open('https://example.com/off');
  expect(hidden(0)).toBe('WebAuth');
  electron.configureWebAuthn.mockImplementationOnce(() => { throw new Error('Not entitled'); });
  expect(() => turnOnPasskeys('TEAM.webauthn')).toThrow('Not entitled');
  open('https://example.com/failed');
  expect(hidden(1)).toBe('WebAuth');
  turnOnPasskeys('TEAM.webauthn');
  expect(electron.configureWebAuthn).toHaveBeenLastCalledWith({ touchID: { keychainAccessGroup: 'TEAM.webauthn' } });
  open('https://example.com/on');
  expect(hidden(2)).toBeUndefined();
});

it('preserves each live page/history across switch, hide and renderer reload; ignores stale layout', () => {
  const first = open('https://example.com/one');
  tabs.mount(first, bounds);
  view(0).webContents.formValue = 'unsent work';
  view(0).webContents.scrollY = 240;
  const second = open('https://example.com/two');
  tabs.mount(second, bounds);
  tabs.unmount(first);
  tabs.mount(first, bounds);
  tabs.setBounds(first, { ...bounds, x: 0 });
  expect(contentView.addChildView).toHaveBeenCalledTimes(2);
  expect(contentView.addChildView).toHaveBeenLastCalledWith(view(1));
  tabs.select(first);
  tabs.mount(first, bounds);
  tabs.back(first);
  expect(view(0).webContents.navigationHistory.goBack).toHaveBeenCalledOnce();
  tabs.hide();
  expect(tabs.getState().activeTabId).toBeNull();
  tabs.select(first);
  tabs.mount(first, bounds);
  contentView.removeChildView.mockClear();
  tabs.rendererNavigated({ isSameDocument: true, isMainFrame: true });
  tabs.rendererNavigated({ isSameDocument: false, isMainFrame: false });
  expect(contentView.removeChildView).not.toHaveBeenCalled();
  tabs.rendererNavigated({ isSameDocument: false, isMainFrame: true });
  expect(contentView.removeChildView.mock.calls).toEqual([[view(0)]]);
  expect(tabs.getState().activeTabId).toBe(first);
  tabs.mount(first, bounds);
  expect(view(0).webContents.formValue).toBe('unsent work');
  expect(view(0).webContents.scrollY).toBe(240);
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).webContents.close).not.toHaveBeenCalled();
  expect(view(1).webContents.close).not.toHaveBeenCalled();
  expect(sender.focus).toHaveBeenCalled();
});

it('reuses the link address renderer between hovers and releases it when idle or its window closes', () => {
  vi.useFakeTimers();
  const id = open('https://example.com/');
  tabs.mount(id, bounds);
  const hover = (url: string) => view(0).webContents.emit('update-target-url', {}, url);
  hover('https://example.com/first');
  const address = view(1);
  hover('');
  expect(address.setVisible).toHaveBeenLastCalledWith(false);
  vi.advanceTimersByTime(5_000);
  hover('https://example.com/second');
  vi.advanceTimersByTime(10_000);
  expect(electron.views).toHaveLength(2);
  expect(address.setVisible).toHaveBeenLastCalledWith(true);
  expect(address.webContents.destroyed).toBe(false);

  tabs.unmount(id);
  vi.advanceTimersByTime(10_000);
  expect(contentView.removeChildView).toHaveBeenCalledWith(address);
  expect(address.webContents.destroyed).toBe(true);
  expect(view(0).webContents.destroyed).toBe(false);

  tabs.mount(id, bounds);
  hover('https://example.com/third');
  tabs.releaseWindow();
  expect(view(2).webContents.destroyed).toBe(true);
});

it('keeps a DOM focus choice when remounting after companion entrance', () => {
  const id = open('https://example.com/draft');
  tabs.mount(id, bounds);
  const contents = view(0).webContents;
  contents.formValue = 'unsent work';
  expect(contents.focus).toHaveBeenCalledOnce();
  tabs.unmount(id);
  tabs.mount(id, bounds, false);
  tabs.setBounds(id, { ...bounds, width: 800 });
  expect(contents.focus).toHaveBeenCalledOnce();
  expect(contents.formValue).toBe('unsent work');
  expect(contents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).setVisible).toHaveBeenLastCalledWith(true);
  tabs.unmount(id);
  tabs.mount(id, bounds);
  expect(contents.focus).toHaveBeenCalledTimes(2);
});

it('minimizes pinned pages and fully closes them only after unpinning', () => {
  const first = open('https://example.com/one');
  tabs.pin(first, true);
  const second = open('https://example.com/two');
  expect(tabs.getState().tabs.map(tab => tab.url)).toEqual(['https://example.com/one', 'https://example.com/two']);
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  tabs.open('https://example.com/one');
  expect(tabs.getState().activeTabId).toBe(first);
  expect(electron.views).toHaveLength(2);
  tabs.mount(first, bounds);
  view(0).webContents.formValue = 'unsent work';
  tabs.close(first);
  expect(tabs.getState().activeTabId).toBeNull();
  expect(tabs.getState().tabs[0]).toMatchObject({ id: first, pinned: true });
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].id).toBe(first);
  expect(view(0).setVisible).toHaveBeenLastCalledWith(false);
  expect(view(0).webContents.close).not.toHaveBeenCalled();
  tabs.select(second);
  tabs.mount(second, bounds);
  tabs.close(first);
  expect(tabs.getState().activeTabId).toBe(second);
  expect(view(1).setVisible).toHaveBeenLastCalledWith(true);
  tabs.select(first);
  tabs.mount(first, bounds);
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).webContents.formValue).toBe('unsent work');
  tabs.pin(first, false);
  expect(view(0).webContents.close).not.toHaveBeenCalled();
  tabs.close(first);
  expect(view(0).webContents.close).toHaveBeenCalledOnce();
  expect(view(1).webContents.close).not.toHaveBeenCalled();
  expect(tabs.getState().activeTabId).toBeNull();
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toEqual([expect.objectContaining({ id: second, pinned: false })]);
  tabs.close(second);
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toEqual([]);
  expect(tabs.getState()).toMatchObject({ tabs: [], activeTabId: null });
});

it('pins, unpins, copies and closes a sleeping page from its icon without opening it', async () => {
  registerBrowserTabIpc(tabs, () => window);
  const behind = open('https://example.com/behind');
  const front = open('https://example.com/front');
  tabs.pin(front, true);
  tabs.sleepUnused(Date.now() + 2 * 60 * 60_000);
  const menu = (id: string) => {
    electron.handlers.get('inapp:tab-menu')?.({ sender, senderFrame: sender.mainFrame }, id);
    return electron.menus.at(-1)?.filter(item => item.type !== 'separator').map(item => item.label);
  };
  const pick = (label: string) => (electron.menus.at(-1)?.find(item => item.label === label)?.click as () => void)();
  expect(menu(behind)).toEqual(['Open page', 'Pin page', 'Copy link', 'Close page']);
  pick('Pin page');
  expect(tabs.getState().tabs[0]).toMatchObject({ id: behind, pinned: true, asleep: true });
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].pinned).toBe(true);
  expect(menu(behind)).toEqual(['Open page', 'Unpin page', 'Copy link']);
  pick('Copy link');
  expect(electron.copied).toEqual(['https://example.com/behind']);
  await vi.waitFor(() => expect(sender.send).toHaveBeenLastCalledWith('inapp:copied', 'Link copied'));
  menu(behind);
  pick('Unpin page');
  expect(tabs.getState().tabs[0]).toMatchObject({ id: behind, pinned: false, asleep: true });
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].pinned).toBe(false);
  expect(tabs.getState().activeTabId).toBe(front);
  expect(menu(behind)).toContain('Close page');
  pick('Close page');
  expect(electron.views).toHaveLength(2);
  expect(tabs.getState()).toMatchObject({ activeTabId: front, tabs: [{ id: front }] });
  expect(menu(front)).toEqual(['Unpin page', 'Copy link', 'Minimize page']);
  pick('Minimize page');
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [{ id: front }] });
  expect(menu(front)).toEqual(['Open page', 'Unpin page', 'Copy link']);
  pick('Open page');
  expect(tabs.getState().activeTabId).toBe(front);
});

it('omits pinning for blank and private pages and offers mute controls when relevant', async () => {
  tabs.newPage();
  tabs.showTabMenu(tabs.getState().activeTabId as string);
  expect(electron.menus.at(-1)?.map(item => item.label)).toEqual(['Close page']);
  tabs.newPrivatePage();
  const id = tabs.getState().activeTabId as string;
  await tabs.navigate(id, 'https://example.com/private');
  view(0).webContents.emit('audio-state-changed', { audible: true });
  tabs.showTabMenu(id);
  const labels = () => electron.menus.at(-1)?.filter(item => item.type !== 'separator').map(item => item.label);
  expect(labels()).toEqual(['Mute page', 'Copy link', 'Close page']);
  (electron.menus.at(-1)?.find(item => item.label === 'Mute page')?.click as () => void)();
  expect(view(0).webContents.setAudioMuted).toHaveBeenCalledWith(true);
  tabs.showTabMenu(id);
  expect(labels()).toContain('Unmute page');
});

it('returns to the app when the open page closes, leaving other pages alone', () => {
  const pinned = open('https://slack.example/client/T1');
  tabs.pin(pinned, true);
  const opened = open('https://github.example/pull/30682');
  tabs.mount(opened, bounds);
  tabs.close(opened);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [{ id: pinned }] });
  expect(view(1).webContents.close).toHaveBeenCalledOnce();
  expect(contentView.addChildView).toHaveBeenCalledOnce();
});

it('keeps an unsaved page attached on Stay and removes it only after Leave', () => {
  const id = open('https://example.com/draft');
  tabs.mount(id, bounds);
  const contents = view(0).webContents;
  contents.formValue = 'unsent work';
  contents.preventUnload = true;
  electron.showMessageBoxSync.mockReturnValueOnce(0).mockReturnValueOnce(1);
  tabs.close(id);
  expect(contents.close).toHaveBeenCalledWith({ waitForBeforeUnload: true });
  expect(electron.showMessageBoxSync).toHaveBeenCalledWith(window, expect.objectContaining({ buttons: ['Stay', 'Leave'], defaultId: 0, cancelId: 0 }));
  expect(tabs.getState()).toMatchObject({ activeTabId: id, tabs: [{ id, error: null }] });
  expect(contents.destroyed).toBe(false);
  expect(contents.formValue).toBe('unsent work');
  expect(view(0).setVisible).toHaveBeenLastCalledWith(true);
  expect(contentView.removeChildView).not.toHaveBeenCalled();
  tabs.close(id);
  expect(contents.destroyed).toBe(true);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [] });
  expect(contentView.removeChildView).toHaveBeenCalledWith(view(0));
});

it('keeps a background draft on Stay without changing the active page', () => {
  const first = open('https://example.com/draft');
  view(0).webContents.preventUnload = true;
  const second = open('https://example.com/other');
  tabs.mount(second, bounds);
  tabs.close(first);
  expect(tabs.getState().tabs).toHaveLength(2);
  expect(tabs.getState().activeTabId).toBe(second);
  expect(contentView.removeChildView).not.toHaveBeenCalled();
  electron.showMessageBoxSync.mockReturnValueOnce(1);
  tabs.close(first);
  expect(tabs.getState()).toMatchObject({ activeTabId: second, tabs: [{ id: second }] });
});

it('allows another close after a thrown close or a renderer crash interrupts closing', () => {
  const id = open('https://example.com/draft');
  const contents = view(0).webContents;
  contents.close.mockImplementationOnce(() => { throw new Error('Unable to close'); });
  expect(() => tabs.close(id)).toThrow('Unable to close');
  expect(tabs.getState().activeTabId).toBe(id);
  contents.close.mockImplementationOnce(() => {});
  tabs.close(id);
  expect(contents.close).toHaveBeenCalledTimes(2);
  contents.emit('render-process-gone');
  expect(tabs.getState().tabs[0].error).toContain('stopped unexpectedly');
  tabs.close(id);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [] });
});

it('restores the displayed address when Stay cancels a navigation', async () => {
  const id = open('https://example.com/draft');
  const contents = view(0).webContents;
  contents.loadURL.mockImplementationOnce(async () => {
    const event = { preventDefault: vi.fn() };
    contents.emit('will-prevent-unload', event);
    expect(event.preventDefault).not.toHaveBeenCalled();
    throw Object.assign(new Error('Cancelled'), { code: 'ERR_ABORTED' });
  });
  await tabs.navigate(id, 'https://example.com/other');
  expect(tabs.getState().tabs[0]).toMatchObject({ url: 'https://example.com/draft', loading: false, error: null });
});

it('searches only the active live page and ignores results from inactive or closed pages', () => {
  const first = open('https://example.com/one');
  const second = open('https://example.com/two');
  const options = { forward: true, findNext: true };
  tabs.find(first, 'needle', options);
  expect(view(0).webContents.findInPage).not.toHaveBeenCalled();
  tabs.find(second, 'needle', options);
  expect(view(1).webContents.findInPage).toHaveBeenCalledWith('needle', options);
  expect(() => tabs.find(second, '', options)).toThrow('Invalid page search');
  expect(() => tabs.find(second, 'needle', { forward: true })).toThrow('Invalid page search');
  sender.send.mockClear();
  const result = { activeMatchOrdinal: 2, matches: 4 };
  view(0).webContents.emit('found-in-page', {}, result);
  expect(sender.send).not.toHaveBeenCalled();
  view(1).webContents.emit('found-in-page', {}, result);
  expect(sender.send).toHaveBeenCalledWith('find:result', { ...result, tabId: second });
  tabs.stopFind(first);
  expect(view(0).webContents.stopFindInPage).toHaveBeenCalledWith('clearSelection');
  tabs.close(second);
  sender.send.mockClear();
  view(1).webContents.emit('found-in-page', {}, result);
  expect(sender.send).not.toHaveBeenCalled();
  expect(() => tabs.stopFind(second)).not.toThrow();
  expect(() => tabs.stopFind('missing')).not.toThrow();
  expect(view(1).webContents.stopFindInPage).not.toHaveBeenCalled();
});

it('routes Find from the native page to the app and leaves other key events alone', () => {
  const id = open('https://example.com/one');
  const contents = view(0).webContents;
  const input = { type: 'keyDown', key: 'f', code: 'KeyF', meta: true, shift: false, control: false, alt: false, isAutoRepeat: false };
  for (const keys of [input, { ...input, meta: false, control: true }, { ...input, key: 'F' }]) {
    const event = { preventDefault: vi.fn() };
    contents.emit('before-input-event', event, keys);
    expect(event.preventDefault).toHaveBeenCalledOnce();
    expect(sender.focus).toHaveBeenCalled();
    expect(sender.send).toHaveBeenLastCalledWith('inapp:find', id);
  }
  sender.send.mockClear();
  for (const keys of [{ ...input, alt: true }, { ...input, type: 'keyUp' }, { ...input, meta: false }, { ...input, key: 'j', code: 'KeyJ' }]) {
    const event = { preventDefault: vi.fn() };
    contents.emit('before-input-event', event, keys);
    expect(event.preventDefault).not.toHaveBeenCalled();
  }
  contents.emit('before-input-event', { preventDefault: vi.fn() }, { ...input, isAutoRepeat: true });
  expect(sender.send).not.toHaveBeenCalled();
  tabs.hide();
  sender.send.mockClear();
  const event = { preventDefault: vi.fn() };
  contents.emit('before-input-event', event, input);
  expect(event.preventDefault).not.toHaveBeenCalled();
  expect(sender.send).not.toHaveBeenCalled();
});

it('restores a minimized pin in a new app instance until explicitly unpinned', () => {
  const id = open('https://example.com/pinned');
  tabs.pin(id, true);
  tabs.close(id);
  tabs.releaseWindow();
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [expect.objectContaining({ id, url: 'https://example.com/pinned', pinned: true })] });
  expect(electron.views).toHaveLength(1);
  tabs.select(id);
  expect(view(1).webContents.loadURL).toHaveBeenCalledWith('https://example.com/pinned');
  tabs.pin(id, false);
  tabs.close(id);
  expect(view(1).webContents.close).toHaveBeenCalledOnce();
  tabs.releaseWindow();
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [] });
});

it('drops a pinned Lab page an earlier release saved, and keeps every other pin', () => {
  const lab = 'http://127.0.0.1:45000/lab-01234567-89ab-cdef-0123-456789abcdef';
  const others = ['http://127.0.0.1:45000/lab-notes', 'http://127.0.0.1:45000/', 'https://example.com/lab-01234567-89ab-cdef-0123-456789abcdef/',
    'http://127.0.0.1:45000/lab-01234567-89ab-cdef-0123-456789abcdef0/'];
  fs.writeFileSync(file, JSON.stringify([lab, `${lab}/`, `${lab}/Resources`, `${lab}?page=1`, ...others].map((url, index) => ({ id: `${index}`, url, title: 'Page' }))));
  expect(tabs.getState().tabs.map(tab => tab.url)).toEqual(others);
  // The next save leaves them out of the file too.
  tabs.rename(tabs.getState().tabs[0].id, 'Notes');
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toHaveLength(others.length);
});

it('opens Cmd/middle-click links in distinct background tabs without replacing or blurring the current page', () => {
  const first = open('https://example.com/source');
  tabs.mount(first, bounds);
  view(0).webContents.formValue = 'unsent draft';
  view(0).webContents.scrollY = 240;
  const request = view(0).webContents.setWindowOpenHandler.mock.calls[0][0];
  for (let i = 0; i < 2; i++) {
    clickIn(view(0).webContents);
    expect(request({ url: 'https://example.com/linked', disposition: 'background-tab' })).toEqual({ action: 'deny' });
  }
  const state = tabs.getState();
  expect(state.activeTabId).toBe(first);
  expect(state.tabs.map(tab => tab.url)).toEqual(['https://example.com/source', 'https://example.com/linked', 'https://example.com/linked']);
  expect(new Set(state.tabs.map(tab => tab.id)).size).toBe(3);
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).webContents.formValue).toBe('unsent draft');
  expect(view(0).webContents.scrollY).toBe(240);
  expect(contentView.removeChildView).not.toHaveBeenCalled();
  expect(sender.focus).not.toHaveBeenCalled();
  expect(view(1).webContents.loadURL).toHaveBeenCalledWith('https://example.com/linked');
  expect(view(1).setVisible).toHaveBeenLastCalledWith(false);
  tabs.select(state.tabs[1].id);
  tabs.mount(state.tabs[1].id, bounds);
  expect(contentView.addChildView).toHaveBeenLastCalledWith(view(1));
  expect(view(1).webContents.loadURL).toHaveBeenCalledOnce();
});

it('selects a new foreground tab for Cmd-Shift-click without navigating the original', () => {
  const first = open('https://example.com/source');
  tabs.mount(first, bounds);
  const request = view(0).webContents.setWindowOpenHandler.mock.calls[0][0];
  clickIn(view(0).webContents);
  expect(request({ url: 'https://example.com/linked', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  const state = tabs.getState();
  expect(state.activeTabId).toBe(state.tabs[1].id);
  expect(state.tabs[0]).toMatchObject({ id: first, url: 'https://example.com/source' });
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).webContents.close).not.toHaveBeenCalled();
  tabs.mount(state.tabs[1].id, bounds);
  expect(contentView.addChildView).toHaveBeenLastCalledWith(view(1));
});

it('opens a sized window.open as a small window, other targets in place, and denies unsafe or closed-page requests', () => {
  const first = open('https://example.com/source');
  const request = view(0).webContents.setWindowOpenHandler.mock.calls[0][0];
  clickIn(view(0).webContents);
  expect(request({ url: 'https://accounts.example.com/sign-in', disposition: 'new-window' })).toMatchObject({
    // The page chooses nothing of how it looks: one without a frame, kept on top, could lie over the address bar.
    action: 'allow', overrideBrowserWindowOptions: { width: 520, height: 680, parent: window, frame: true, titleBarStyle: 'default', alwaysOnTop: false, closable: true, transparent: false },
  });
  expect(tabs.getState().tabs).toEqual([expect.objectContaining({ id: first, url: 'https://example.com/source' })]);
  clickIn(view(0).webContents);
  request({ url: 'https://example.com/same-tab', disposition: 'other' });
  expect(tabs.getState().tabs).toEqual([expect.objectContaining({ id: first, url: 'https://example.com/same-tab' })]);
  for (const url of ['file:///etc/passwd', 'https://user:password@example.com/']) {
    clickIn(view(0).webContents);
    expect(request({ url, disposition: 'background-tab' })).toEqual({ action: 'deny' });
  }
  expect(tabs.getState().tabs).toHaveLength(1);
  tabs.close(first);
  clickIn(view(0).webContents);
  expect(request({ url: 'https://example.com/linked', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  expect(tabs.getState().tabs).toHaveLength(0);
});

it('shows the site icon for pages that declare none, until the page declares one', () => {
  open('https://slack.example/client/T1');
  expect(tabs.getState().tabs[0].favicon).toBe('https://slack.example/favicon.ico');
  view(0).webContents.emit('page-favicon-updated', {}, ['https://cdn.example/icon.png']);
  expect(tabs.getState().tabs[0].favicon).toBe('https://cdn.example/icon.png');
});

it('persists committed same-title URLs and restores pages lazily, with private file permissions', () => {
  const first = open('https://example.com/one');
  tabs.pin(first, true);
  view(0).webContents.title = 'Same title';
  view(0).webContents.emit('page-title-updated');
  view(0).webContents.emit('did-start-navigation', {}, 'https://example.com/#updated', true, true);
  view(0).webContents.emit('page-title-updated');
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].url).toBe('https://example.com/one');
  view(0).webContents.url = 'https://example.com/#updated';
  view(0).webContents.emit('did-navigate-in-page');
  view(0).webContents.emit('page-favicon-updated', {}, ['javascript:bad', 'https://example.com/favicon.ico']);
  expect(fs.statSync(file).mode & 0o777).toBe(0o600);
  const second = open('https://example.com/open');
  tabs.releaseWindow();
  expect(view(0).webContents.close).toHaveBeenCalledOnce();
  expect(view(1).webContents.close).toHaveBeenCalledOnce();
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [expect.objectContaining({
    id: first, pinned: true, url: 'https://example.com/#updated', title: 'Same title', favicon: 'https://example.com/favicon.ico', loading: false,
  }), expect.objectContaining({ id: second, pinned: false, url: 'https://example.com/open' })] });
  expect(electron.views).toHaveLength(2);
  tabs.select(first);
  expect(electron.views).toHaveLength(3);
  expect(view(2).webContents.loadURL).toHaveBeenCalledWith('https://example.com/#updated');
});

it('reads a file an earlier release saved, which held pinned pages only', () => {
  fs.writeFileSync(file, JSON.stringify([{ id: 'one', url: 'https://example.com/', title: 'Pinned', name: null, favicon: null }]));
  expect(tabs.getState().tabs).toEqual([expect.objectContaining({ id: 'one', pinned: true })]);
});

it('keeps no New page without an address, nor an open sign-in step or one-time code, unless pinned', () => {
  open('https://example.com/kept');
  tabs.newPage();
  open('https://accounts.example.com/signin');
  const code = open('https://example.com/callback?code=secret');
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toEqual([expect.objectContaining({ url: 'https://example.com/kept' })]);
  tabs.pin(code, true);
  expect(JSON.parse(fs.readFileSync(file, 'utf8')).map((tab: { url: string }) => tab.url)).toEqual(['https://example.com/kept', 'https://example.com/callback?code=secret']);
});

it('moves pages within and between groups, and saves the order', () => {
  const one = open('https://example.com/one');
  const two = open('https://example.com/two');
  const three = open('https://example.com/three');
  tabs.move(three, one, false);
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([three, one, two]);
  tabs.move(three, null, false);
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([one, two, three]);
  tabs.move(two, null, true);
  expect(tabs.getState().tabs.map(tab => [tab.id, tab.pinned])).toEqual([[one, false], [three, false], [two, true]]);
  expect(JSON.parse(fs.readFileSync(file, 'utf8')).map((tab: { id: string; pinned: boolean }) => [tab.id, tab.pinned]))
    .toEqual([[one, false], [three, false], [two, true]]);
  tabs.newPage();
  const blank = tabs.getState().activeTabId as string;
  expect(() => tabs.move(blank, null, true)).toThrow('Open a web address before pinning this page.');
  expect(() => tabs.move(one, 7, false)).toThrow('Invalid page move.');
  expect(() => tabs.move(one, 'gone', false)).toThrow('The browser tab is closed.');
});

it('reopens the last closed page with its back history, newest first', async () => {
  const first = open('https://example.com/one');
  await tabs.navigate(first, 'https://example.com/one/next');
  const second = open('https://example.com/two');
  tabs.close(first);
  tabs.close(second);
  tabs.reopenClosed();
  const reopened = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.find(tab => tab.id === reopened)?.url).toBe('https://example.com/two');
  tabs.reopenClosed();
  await vi.waitFor(() => expect(view(3).webContents.navigationHistory.restore).toHaveBeenCalledWith({
    index: 1, entries: [{ url: 'https://example.com/one', title: '' }, { url: 'https://example.com/one/next', title: '' }],
  }));
  expect(tabs.getState().tabs.find(tab => tab.id === tabs.getState().activeTabId)?.url).toBe('https://example.com/one/next');
  tabs.reopenClosed();
  expect(electron.views).toHaveLength(4);
});

it('lets a page out of view sleep after the chosen time and brings it back where it was when picked', async () => {
  const id = open('https://example.com/one');
  await tabs.navigate(id, 'https://example.com/one/next');
  const front = open('https://example.com/front');
  const start = Date.now();
  tabs.sleepUnused(start + 59 * 60_000);
  expect(view(0).webContents.destroyed).toBe(false);
  tabs.sleepUnused(start + 61 * 60_000);
  expect(view(0).webContents.destroyed).toBe(true);
  expect(tabs.getState().tabs.map(tab => [tab.id, tab.asleep])).toEqual([[id, true], [front, false]]);
  tabs.select(id);
  await vi.waitFor(() => expect(view(2).webContents.navigationHistory.restore).toHaveBeenCalledWith({
    index: 1, entries: [{ url: 'https://example.com/one', title: '' }, { url: 'https://example.com/one/next', title: '' }],
  }));
  expect(tabs.getState().tabs[0]).toMatchObject({ url: 'https://example.com/one/next', asleep: false });
  tabs.sleepUnused(Date.now() + 10 * 60 * 60_000);
  expect([view(1).webContents.destroyed, view(2).webContents.destroyed]).toEqual([true, false]);
  tabs.close(front);
  tabs.reopenClosed();
  await vi.waitFor(() => expect(view(3).webContents.navigationHistory.restore).toHaveBeenCalledWith({ index: 0, entries: [{ url: 'https://example.com/front', title: '' }] }));
});

it('keeps a page awake while it plays sound, may notify, was typed in or has a sign-in window open', async () => {
  const later = () => Date.now() + 2 * 60 * 60_000;
  open('https://example.com/sound');
  view(0).webContents.emit('audio-state-changed', { audible: true });
  open('https://example.com/form');
  view(1).webContents.emit('input-event', {}, { type: 'char', modifiers: [] });
  open('https://example.com/copied');
  view(2).webContents.emit('input-event', {}, { type: 'char', modifiers: ['meta'] });
  open('https://example.com/sign-in');
  const popup = Object.assign(new EventEmitter(), {
    webContents: Object.assign(new EventEmitter(), { mainFrame: { origin: 'https://accounts.example.com' }, setWindowOpenHandler: vi.fn() }),
    isDestroyed: () => false, setTitle: vi.fn(),
  });
  view(3).webContents.emit('did-create-window', popup);
  const chat = open('https://chat.example.com/');
  const request = view(4).webContents.session.setPermissionRequestHandler.mock.calls[0][0];
  const asked = new Promise<boolean>(resolve => request(view(4).webContents, 'notifications', resolve, { requestingUrl: 'https://chat.example.com/' }));
  tabs.answerPermission(chat, 'allow');
  expect(await asked).toBe(true);
  open('https://example.com/front');
  tabs.sleepUnused(later());
  expect([0, 1, 2, 3, 4].map(index => view(index).webContents.destroyed)).toEqual([false, false, true, false, false]);
  view(1).webContents.emit('did-navigate');
  popup.emit('closed');
  tabs.sleepUnused(later());
  expect([1, 3].map(index => view(index).webContents.destroyed)).toEqual([true, true]);
});

it('sleeps pages sooner while the Mac is short on memory, and asks only when one could', async () => {
  vi.useFakeTimers();
  try {
    let short = false;
    const asked = vi.fn(async () => short);
    tabs = new BrowserTabs(() => window, () => file, undefined, asked);
    const first = electron.views.length;
    open('https://example.com/one');
    open('https://example.com/front');
    await vi.advanceTimersByTimeAsync(9 * 60_000);
    expect(asked).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(3 * 60_000);
    expect(asked).toHaveBeenCalled();
    expect(view(first).webContents.destroyed).toBe(false);
    tabs.setSleepAfter(null);
    short = true;
    await vi.advanceTimersByTimeAsync(2 * 60_000);
    expect(view(first).webContents.destroyed).toBe(false);
    tabs.setSleepAfter(240);
    await vi.advanceTimersByTimeAsync(60_000);
    expect([view(first).webContents.destroyed, view(first + 1).webContents.destroyed]).toEqual([true, false]);
  }
  finally { vi.useRealTimers(); }
});

it('keeps the sleep choice and refuses other times', () => {
  expect(tabs.sleepAfter()).toBe(60);
  tabs.setSleepAfter(null);
  expect(() => tabs.setSleepAfter(5)).toThrow('Pick one of the times.');
  expect(new BrowserTabs(() => window, () => file).sleepAfter()).toBeNull();
  open('https://example.com/kept');
  open('https://example.com/front');
  tabs.sleepUnused(Date.now() + 24 * 60 * 60_000);
  expect(view(0).webContents.destroyed).toBe(false);
});

const DAY = 24 * 60 * 60_000;

it('closes sleeping pages after 48 hours away and lets Reopen bring back the page and its history', async () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  const start = Date.now();
  const id = open('https://example.com/one');
  await tabs.navigate(id, 'https://example.com/two');
  const front = open('https://example.com/front');
  tabs.sleepUnused(start + 2 * DAY - 1);
  expect(tabs.getState().tabs.map(tab => [tab.id, tab.asleep])).toEqual([[id, true], [front, false]]);
  tabs.sleepUnused(start + 2 * DAY);
  expect(tabs.getState()).toMatchObject({ activeTabId: front, tabs: [{ id: front }] });
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toEqual([expect.objectContaining({ id: front })]);
  expect(electron.views).toHaveLength(2);
  tabs.reopenClosed();
  expect(view(2).webContents.navigationHistory.restore).toHaveBeenCalledWith({
    index: 1, entries: [{ url: 'https://example.com/one', title: '' }, { url: 'https://example.com/two', title: '' }],
  });
});

it('counts time since leaving the page across restarts, ignoring background updates', () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  const start = Date.now();
  const first = open('https://example.com/first');
  const second = open('https://example.com/second');
  tabs.hide();
  vi.setSystemTime(start + DAY);
  tabs.select(first);
  vi.setSystemTime(start + 3 * DAY);
  view(1).webContents.emit('page-title-updated');
  tabs.releaseWindow();
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([first]);
  expect(electron.views).toHaveLength(2);
  tabs.reopenClosed();
  expect(tabs.getState().tabs.at(-1)?.url).toBe('https://example.com/second');
  expect(tabs.getState().activeTabId).not.toBe(second);
  tabs.hide();
  tabs.releaseWindow();
  vi.setSystemTime(start + 5 * DAY);
  expect(tabs.getState().tabs).toEqual([]);
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toEqual([]);
});

it('gives existing pages with no saved visit two days once, keeping pins and live pages', () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  const start = Date.now();
  fs.writeFileSync(file, JSON.stringify([
    { id: 'a', url: 'https://example.com/a', title: 'A', pinned: false },
    { id: 'b', url: 'https://example.com/b', title: 'B', pinned: true },
    { id: 'c', url: 'https://app.slack.com/client/T1', title: 'C', type: 'slack', pinned: false },
  ]));
  const ids = () => tabs.getState().tabs.map(tab => tab.id);
  expect(ids()).toEqual(['a', 'b', 'c']);
  tabs.releaseWindow();
  vi.setSystemTime(start + DAY);
  expect(ids()).toEqual(['a', 'b', 'c']);
  tabs.releaseWindow();
  vi.setSystemTime(start + 2 * DAY);
  expect(ids()).toEqual(['b', 'c']);
  expect(electron.views).toHaveLength(3);
});

it('closes unused pages even with sleep off, leaving drafts, audio, private pages and the active page alone', async () => {
  tabs.setSleepAfter(null);
  const expired = open('https://example.com/ordinary');
  open('https://example.com/draft');
  view(1).webContents.emit('input-event', {}, { type: 'char', modifiers: [] });
  open('https://example.com/music');
  view(2).webContents.emit('audio-state-changed', { audible: true });
  open('https://example.com/unsaved');
  view(3).webContents.preventUnload = true;
  tabs.newPrivatePage();
  await tabs.navigate(tabs.getState().activeTabId as string, 'https://example.com/private');
  const front = open('https://example.com/front');
  const ids = tabs.getState().tabs.map(tab => tab.id);
  tabs.sleepUnused(Date.now() + 2 * DAY);
  tabs.sleepUnused(Date.now() + 3 * DAY);
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual(ids.filter(id => id !== expired));
  expect(tabs.getState().activeTabId).toBe(front);
  expect(view(0).webContents.close).toHaveBeenCalledWith({ waitForBeforeUnload: true });
  expect(view(3).webContents.close).toHaveBeenCalledOnce();
  expect(electron.showMessageBoxSync).not.toHaveBeenCalled();
});

it('stores the choice to close unused pages independently of sleeping', () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  registerBrowserTabIpc(tabs, () => window);
  const event = { sender, senderFrame: sender.mainFrame };
  expect(electron.handlers.get('inapp:close-unused')?.(event)).toBe(true);
  expect(() => electron.handlers.get('inapp:close-unused:set')?.(event, 'no')).toThrow('Invalid');
  electron.handlers.get('inapp:close-unused:set')?.(event, false);
  tabs.setSleepAfter(30);
  const id = open('https://example.com/keep');
  tabs.hide();
  vi.setSystemTime(Date.now() + 3 * DAY);
  tabs.sleepUnused();
  expect(tabs.getState().tabs).toMatchObject([{ id, asleep: true }]);
  tabs.releaseWindow();
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.closesUnusedPages()).toBe(false);
  expect(tabs.getState().tabs).toMatchObject([{ id }]);
  tabs.setCloseUnusedPages(true);
  expect(tabs.sleepAfter()).toBe(30);
  tabs.sleepUnused();
  expect(tabs.getState().tabs).toEqual([]);
});

it('keeps nothing of a private page, refuses its questions and keeps its links private', async () => {
  vi.useFakeTimers();
  open('https://example.com/kept');
  tabs.newPrivatePage();
  const id = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.find(tab => tab.id === id)).toMatchObject({ private: true, title: 'New private page', url: '' });
  await tabs.navigate(id, 'https://bank.example.com/statement');
  const contents = view(1).webContents;
  expect(view(1).options.webPreferences).toMatchObject({ partition: expect.stringMatching(/^inapp-private-/), disableBlinkFeatures: 'WebAuth' });
  await vi.advanceTimersByTimeAsync(5_000);
  expect(tabs.recentPages().map(page => page.url)).not.toContain('https://bank.example.com/statement');
  expect(JSON.parse(fs.readFileSync(file, 'utf8')).map((tab: { url: string }) => tab.url)).toEqual(['https://example.com/kept']);
  tabs.setZoom(id, 'in');
  expect(tabs.getState().tabs.find(tab => tab.id === id)?.zoom).toBe(1.1);
  expect(tabs.siteSettings()).toEqual([]);
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  const check = contents.session.setPermissionCheckHandler.mock.calls[0][0];
  expect(await new Promise(resolve => request(contents, 'notifications', resolve, { requestingUrl: 'https://bank.example.com/' }))).toBe(false);
  expect(check(contents, 'geolocation', 'https://bank.example.com')).toBe(false);
  expect(tabs.getState().tabs.find(tab => tab.id === id)?.ask).toBeUndefined();
  const frame = Object.assign((contents as unknown as { mainFrame: object }).mainFrame, { url: 'https://bank.example.com/statement' });
  tabs.signedIn({ sender: contents, senderFrame: frame } as unknown as Electron.IpcMainEvent, { username: 'dev', password: 'a long secret' });
  expect(tabs.getState().tabs.find(tab => tab.id === id)?.passwordOffer).toBeUndefined();
  expect(() => tabs.pin(id, true)).toThrow('can\'t be pinned');
  expect(() => tabs.page(id)).toThrow('stays in the browser');
  await expect(tabs.readPage(id, true)).rejects.toThrow('Ask is off');
  clickIn(contents);
  contents.setWindowOpenHandler.mock.calls[0][0]({ url: 'https://bank.example.com/other', disposition: 'foreground-tab' });
  const linked = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.find(tab => tab.id === linked)).toMatchObject({ private: true });
  expect(view(2).options.webPreferences?.partition).toBe(view(1).options.webPreferences?.partition);
  tabs.open('https://bank.example.com/other');
  expect(tabs.getState().tabs.find(tab => tab.id === tabs.getState().activeTabId)?.private).toBeUndefined();
});

it('ends the private session with the last private page, and the next one starts afresh', () => {
  tabs.newPrivatePage();
  const first = tabs.getState().activeTabId as string;
  void tabs.navigate(first, 'https://a.example.com/');
  tabs.newPrivatePage();
  const second = tabs.getState().activeTabId as string;
  void tabs.navigate(second, 'https://b.example.com/');
  const partition = view(0).options.webPreferences?.partition as string;
  tabs.close(first);
  expect(electron.cleared).toEqual([]);
  tabs.close(second);
  expect(electron.cleared).toEqual([`storage ${partition}`, `cache ${partition}`, `auth ${partition}`]);
  tabs.reopenClosed();
  expect(tabs.getState().tabs).toEqual([]);
  tabs.newPrivatePage();
  void tabs.navigate(tabs.getState().activeTabId as string, 'https://c.example.com/');
  expect(view(2).options.webPreferences?.partition).toMatch(/^inapp-private-/);
  expect(view(2).options.webPreferences?.partition).not.toBe(partition);
  open('https://example.com/kept');
  tabs.closePrivatePages();
  expect(tabs.getState().tabs.map(tab => tab.url)).toEqual(['https://example.com/kept']);
  expect(electron.cleared.slice(3)).toEqual([`storage ${view(2).options.webPreferences?.partition}`, `cache ${view(2).options.webPreferences?.partition}`,
    `auth ${view(2).options.webPreferences?.partition}`]);
});

it('never counts a pinned page as closed', () => {
  const id = open('https://example.com/pinned');
  tabs.pin(id, true);
  tabs.close(id);
  tabs.reopenClosed();
  expect(tabs.getState().tabs).toHaveLength(1);
});

it('marks a page playing sound and mutes it', () => {
  const id = open('https://example.com/video');
  view(0).webContents.emit('audio-state-changed', { audible: true });
  expect(tabs.getState().tabs[0]).toMatchObject({ audible: true, muted: false });
  tabs.mute(id, true);
  expect(view(0).webContents.setAudioMuted).toHaveBeenCalledWith(true);
  expect(tabs.getState().tabs[0]).toMatchObject({ audible: true, muted: true });
  expect(() => tabs.mute(id, 'yes')).toThrow('Invalid mute state.');
});

it('lists a page once it stays in view, never the redirects before it or a page in the background', () => {
  vi.useFakeTimers();
  const visited = () => tabs.recentPages().map(page => page.url);
  const go = (index: number, url: string) => {
    view(index).webContents.url = url;
    view(index).webContents.emit('did-navigate');
  };
  const first = open('https://example.com/start');
  vi.advanceTimersByTime(1_500);
  go(0, 'https://example.com/redirect');
  vi.advanceTimersByTime(1_500);
  go(0, 'https://example.com/home');
  view(0).webContents.title = 'Home';
  view(0).webContents.emit('page-title-updated');
  vi.advanceTimersByTime(1_500);
  expect(visited()).toEqual([]);
  vi.advanceTimersByTime(500);
  expect(tabs.recentPages()).toEqual([expect.objectContaining({ url: 'https://example.com/home', title: 'Home', favicon: 'https://example.com/favicon.ico' })]);

  const second = open('https://example.com/second');
  go(0, 'https://example.com/background');
  vi.advanceTimersByTime(2_000);
  expect(visited()).toEqual(['https://example.com/second', 'https://example.com/home']);
  tabs.select(first);
  vi.advanceTimersByTime(2_000);
  expect(visited()).toEqual(['https://example.com/background', 'https://example.com/second', 'https://example.com/home']);
  tabs.select(second);
  tabs.hide();
  vi.advanceTimersByTime(2_000);
  expect(visited()[0]).toBe('https://example.com/background');

  open('https://example.com/unreachable');
  view(2).webContents.emit('did-fail-load', {}, -105, 'ERR_NAME_NOT_RESOLVED', 'https://example.com/unreachable', true);
  vi.advanceTimersByTime(2_000);
  expect(visited()).toHaveLength(3);
  tabs.newPage();
  vi.advanceTimersByTime(2_000);
  expect(visited()).toHaveLength(3);
  expect(() => tabs.clearRecentPages({ since: 'soon', spaceId: null })).toThrow('Invalid history range.');
  tabs.clearRecentPages({ since: null, spaceId: null });
  expect(visited()).toEqual([]);
});

it('keeps a renamed page named while its own title changes, and restores the name', () => {
  const id = open('https://slack.example/client/T1');
  tabs.pin(id, true);
  tabs.rename(id, '  Slack dev  ');
  view(0).webContents.title = 'dev (Channel) - apache';
  view(0).webContents.emit('page-title-updated');
  expect(tabs.getState().tabs[0]).toMatchObject({ name: 'Slack dev', title: 'dev (Channel) - apache' });
  expect(() => tabs.rename(id, 7)).toThrow('Invalid page name');
  tabs.releaseWindow();
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.getState().tabs[0]).toMatchObject({ name: 'Slack dev', title: 'dev (Channel) - apache' });
  tabs.rename(id, '   ');
  expect(tabs.getState().tabs[0].name).toBeNull();
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))[0].name).toBeNull();
});

it('reports failures/crashes per tab, detaches errors and clears the error when retrying', () => {
  const first = open('https://example.com/one');
  tabs.mount(first, bounds);
  view(0).webContents.emit('did-fail-load', {}, -3, 'ERR_ABORTED', '', true);
  view(0).webContents.emit('did-fail-load', {}, -105, 'ERR_NAME_NOT_RESOLVED', '', false);
  expect(tabs.getState().tabs[0].error).toBeNull();
  view(0).webContents.emit('did-fail-load', {}, -105, 'ERR_NAME_NOT_RESOLVED', 'https://example.com/one', true);
  expect(tabs.getState().tabs[0].error).toContain('ERR_NAME_NOT_RESOLVED');
  expect(view(0).setVisible).toHaveBeenLastCalledWith(false);
  tabs.reload(first);
  expect(tabs.getState().tabs[0].error).toBeNull();
  expect(view(0).setVisible).toHaveBeenLastCalledWith(true);
  expect(view(0).webContents.reload).toHaveBeenCalledOnce();
  const second = open('https://example.com/two');
  tabs.mount(second, bounds);
  view(0).webContents.emit('render-process-gone');
  expect(tabs.getState().activeTabId).toBe(second);
  expect(tabs.getState().tabs[0].error).toContain('stopped unexpectedly');
  expect(tabs.getState().tabs[1].error).toBeNull();
  expect(view(1).setVisible).toHaveBeenLastCalledWith(true);
});

it('skips unsafe and duplicate saved entries without loading pages', () => {
  fs.writeFileSync(file, JSON.stringify([
    { id: 'one', url: 'https://example.com', title: 'Page', favicon: 'javascript:alert(1)' },
    { id: 'one', url: 'https://other.example', title: 'Duplicate' },
    { id: 'two', url: 'file:///etc/passwd', title: 'Invalid' },
  ]));
  expect(tabs.getState().tabs).toEqual([expect.objectContaining({ id: 'one', favicon: null })]);
  expect(electron.views).toHaveLength(0);
});

it('requires the app main frame for every browser IPC and validates/clamps native bounds', () => {
  registerBrowserTabIpc(tabs, () => window);
  const id = open('https://example.com');
  for (const handler of electron.handlers.values()) {
    expect(() => handler({ sender: {}, senderFrame: sender.mainFrame }, id, bounds)).toThrow('only available from the app');
    expect(() => handler({ sender, senderFrame: {} }, id, bounds)).toThrow('only available from the app');
  }
  const good = { sender, senderFrame: sender.mainFrame };
  electron.handlers.get('inapp:mount')?.(good, id, bounds);
  expect(() => electron.handlers.get('inapp:mount')?.(good, id, bounds, 'false')).toThrow('Invalid browser focus restoration');
  expect(contentView.addChildView).toHaveBeenLastCalledWith(view(0));
  expect(electron.handlers.get('inapp:state')?.(good)).toEqual(tabs.getState());
  expect(() => browserBounds({ ...bounds, x: Infinity }, window)).toThrow('Invalid browser bounds');
  expect(() => browserBounds({ ...bounds, width: NaN }, window)).toThrow('Invalid browser bounds');
  expect(() => browserBounds({ ...bounds, x: '0' }, window)).toThrow('Invalid browser bounds');
  expect(browserBounds({ x: -10, y: 799.7, width: 10000, height: 10000 }, window)).toEqual({ x: 0, y: 800, width: 1000, height: 0 });
});

it('reports rejected loads but ignores an older request after newer navigation or close', async () => {
  const id = open('https://example.com/start');
  view(0).webContents.loadURL.mockRejectedValueOnce(new Error('Network disconnected'));
  await tabs.navigate(id, 'https://example.com/unreachable');
  expect(tabs.getState().tabs[0].error).toBe('Network disconnected');
  let rejectOld: (error: Error) => void = () => {};
  view(0).webContents.loadURL.mockImplementationOnce(() => new Promise<void>((_resolve, reject) => { rejectOld = reject; }));
  const old = tabs.navigate(id, 'https://example.com/slow');
  await tabs.navigate(id, 'https://example.com/new');
  rejectOld(new Error('Late failure'));
  await old;
  expect(tabs.getState().tabs[0]).toMatchObject({ url: 'https://example.com/new', error: null });
  view(0).webContents.loadURL.mockImplementationOnce(() => new Promise<void>((_resolve, reject) => { rejectOld = reject; }));
  const closing = tabs.navigate(id, 'https://example.com/closing');
  tabs.close(id);
  rejectOld(new Error('Closed during load'));
  await closing;
  expect(tabs.getState().tabs).toEqual([]);
});

it('closes a page that closed itself, and a pinned one loads again in a new native view when chosen', () => {
  const destroy = (index: number) => {
    const contents = view(index).webContents;
    contents.destroyed = true;
    Object.defineProperty(view(index), 'webContents', { value: undefined });
    contents.emit('destroyed');
  };
  const id = open('https://example.com/signed-in');
  tabs.mount(id, bounds);
  destroy(0);
  expect(tabs.getState()).toMatchObject({ tabs: [], activeTabId: null });
  expect(contentView.removeChildView).toHaveBeenLastCalledWith(view(0));
  tabs.reopenClosed();
  expect(tabs.getState().tabs[0]).toMatchObject({ url: 'https://example.com/signed-in', error: null });

  const pinned = tabs.getState().tabs[0].id;
  tabs.pin(pinned, true);
  tabs.mount(pinned, bounds);
  destroy(1);
  expect(tabs.getState()).toMatchObject({ tabs: [{ id: pinned, pinned: true, error: null }], activeTabId: null });
  tabs.select(pinned);
  expect(electron.views).toHaveLength(3);
  expect(view(2).webContents.loadURL).toHaveBeenCalledWith('https://example.com/signed-in');
});


it.each([
  [0.8, { x: 39, y: 65, width: 511, height: 319 }],
  [1, { x: 49, y: 81, width: 639, height: 399 }],
  [1.25, { x: 61, y: 101, width: 799, height: 500 }],
] as const)('keeps native page bounds inside the CSS slot at renderer zoom %s without reloading', (zoom, expected) => {
  const slot = { x: 48.25, y: 80.5, width: 640.2, height: 400.4 };
  const id = open('https://example.com/page');
  sender.getZoomFactor.mockReturnValue(zoom);
  tabs.mount(id, slot);
  expect(view(0).setBounds).toHaveBeenLastCalledWith(expected);
  expect(expected.x).toBeGreaterThanOrEqual(slot.x * zoom);
  expect(expected.y).toBeGreaterThanOrEqual(slot.y * zoom);
  expect(expected.x + expected.width).toBeLessThanOrEqual((slot.x + slot.width) * zoom);
  expect(expected.y + expected.height).toBeLessThanOrEqual((slot.y + slot.height) * zoom);
  sender.getZoomFactor.mockReturnValue(1);
  tabs.setBounds(id, slot);
  expect(view(0).setBounds).toHaveBeenLastCalledWith({ x: 49, y: 81, width: 639, height: 399 });
  sender.getZoomFactor.mockReturnValue(zoom);
  tabs.setBounds(id, slot);
  expect(view(0).setBounds).toHaveBeenLastCalledWith(expected);
  expect(electron.views).toHaveLength(1);
  expect(view(0).webContents.loadURL).toHaveBeenCalledOnce();
  expect(view(0).webContents.close).not.toHaveBeenCalled();
});

function spacesFile(): string {
  return path.join(directory, 'browser-spaces.json');
}

it('starts with one Work space that keeps the session pages used before spaces', () => {
  open('https://example.com/');
  expect(tabs.getState()).toMatchObject({ spaces: [{ id: 'default', name: 'Work' }], linksSpace: null });
  expect(tabs.getState().tabs[0].spaceId).toBe('default');
  expect(view(0).options.webPreferences?.partition).toBe('persist:inapp-browser');
  expect(tabs.page(tabs.getState().tabs[0].id)).toEqual({ url: 'https://example.com/', partition: 'persist:inapp-browser' });
});

it('opens each space in its own session, links in the space Settings picks, else the last used', () => {
  tabs.addSpace('  Personal ');
  const personal = tabs.getState().spaces[1];
  expect(personal.name).toBe('Personal');
  expect(fs.statSync(spacesFile()).mode & 0o777).toBe(0o600);
  tabs.newPage(personal.id);
  const blank = tabs.getState().activeTabId as string;
  void tabs.navigate(blank, 'https://example.com/');
  expect(view(0).options.webPreferences?.partition).toBe(`persist:inapp-browser-${personal.id}`);
  tabs.open('https://example.com/');
  expect(tabs.getState().tabs).toHaveLength(1);
  tabs.open('https://example.com/', 'default');
  expect(tabs.getState().tabs.map(tab => tab.spaceId)).toEqual([personal.id, 'default']);
  tabs.open('https://example.com/other');
  expect(tabs.getState().tabs[2].spaceId).toBe('default');
  tabs.setLinksSpace(personal.id);
  tabs.open('https://example.com/third');
  expect(tabs.getState().tabs[3].spaceId).toBe(personal.id);
  expect(JSON.parse(fs.readFileSync(spacesFile(), 'utf8')).linksSpace).toBe(personal.id);
  expect(() => tabs.setLinksSpace('gone')).toThrow('This space no longer exists.');
});

it('lets only a New page change its space, and keeps a page inside its space when moved', () => {
  tabs.addSpace('Personal');
  const personal = tabs.getState().spaces[1].id;
  const work = open('https://example.com/work');
  tabs.newPage();
  const blank = tabs.getState().activeTabId as string;
  tabs.setTabSpace(blank, personal);
  expect(tabs.getState().tabs.find(tab => tab.id === blank)?.spaceId).toBe(personal);
  expect(() => tabs.setTabSpace(work, personal)).toThrow('Only a New page can change its space.');
  expect(() => tabs.move(work, blank, false)).toThrow('A page stays in its space.');
  tabs.newPage();
  expect(tabs.getState().tabs.find(tab => tab.id === tabs.getState().activeTabId)?.spaceId).toBe(personal);
});

it('deletes a space after closing its pages and clearing its sign-ins, and keeps at least one', async () => {
  tabs.addSpace('Personal');
  const personal = tabs.getState().spaces[1].id;
  const kept = open('https://example.com/work');
  tabs.open('https://example.com/personal', personal);
  const gone = tabs.getState().activeTabId as string;
  tabs.mount(gone, bounds);
  tabs.setLinksSpace(personal);
  await tabs.removeSpace(personal);
  expect(view(1).webContents.close).toHaveBeenCalledOnce();
  expect(electron.cleared).toEqual([`storage persist:inapp-browser-${personal}`, `cache persist:inapp-browser-${personal}`]);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, linksSpace: null, spaces: [{ id: 'default' }] });
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([kept]);
  await expect(tabs.removeSpace('default')).rejects.toThrow('Keep at least one space.');
  expect(() => tabs.renameSpace('default', ' ')).toThrow('Name the space.');
  tabs.renameSpace('default', 'Main');
  expect(tabs.getState().spaces).toEqual([{ id: 'default', name: 'Main' }]);
});

it('opens no window or page the user did not just click or type for, one per click, as a pop-up blocker does', () => {
  vi.useFakeTimers();
  try {
    open('https://example.com/source');
    const contents = view(0).webContents;
    const request = contents.setWindowOpenHandler.mock.calls[0][0];
    const signIn = { url: 'https://accounts.example.com/sign-in', disposition: 'new-window' };
    expect(request(signIn)).toEqual({ action: 'deny' });
    expect(request({ url: 'https://example.com/ad', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
    expect(request({ url: 'https://github.com/o/r/pull/1', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
    contents.emit('input-event', {}, { type: 'mouseMove' });
    expect(request(signIn)).toEqual({ action: 'deny' });
    clickIn(contents);
    expect(request(signIn)).toMatchObject({ action: 'allow' });
    expect(request(signIn)).toEqual({ action: 'deny' });
    contents.emit('input-event', {}, { type: 'rawKeyDown' });
    vi.advanceTimersByTime(5_001);
    expect(request(signIn)).toEqual({ action: 'deny' });
    expect(tabs.getState().tabs).toHaveLength(1);
    expect(sender.send.mock.calls.filter(([channel]) => channel === 'inapp:github-link')).toEqual([]);
    // The address bar offers the last one blocked; a click on it opens that address as a page in the same space.
    const [source] = tabs.getState().tabs;
    expect(source.blockedPopup).toBe('https://accounts.example.com/sign-in');
    tabs.openBlockedPopup(source.id);
    expect(tabs.getState().tabs.map(tab => [tab.url, tab.spaceId])).toEqual([
      ['https://example.com/source', 'default'], ['https://accounts.example.com/sign-in', 'default'],
    ]);
    expect(tabs.getState().tabs[0].blockedPopup).toBeNull();
    // A new page forgets what the last one tried.
    request({ url: 'https://example.com/ad', disposition: 'new-window' });
    contents.emit('did-start-navigation', {}, 'https://example.com/next', false, true);
    expect(tabs.getState().tabs[0].blockedPopup).toBeNull();
  }
  finally { vi.useRealTimers(); }
});

it('makes a group whose pages stay pinned, only hide when closed, and leave only when removed', async () => {
  const group = tabs.addGroup('Slack', [{ url: 'https://app.slack.com/client', type: 'slack' }]);
  const state = tabs.getState();
  expect(state.spaces).toContainEqual({ id: group, name: 'Slack', group: true });
  expect(state.tabs).toEqual([expect.objectContaining({ id: state.activeTabId, url: 'https://app.slack.com/client', pinned: true, spaceId: group, type: 'slack' })]);
  expect(view(0).options.webPreferences?.partition).toBe(`persist:inapp-browser-${group}`);
  const page = state.activeTabId as string;
  tabs.close(page);
  expect(tabs.getState()).toMatchObject({ activeTabId: null, tabs: [{ id: page }] });
  expect(view(0).webContents.close).not.toHaveBeenCalled();
  expect(() => tabs.pin(page, false)).toThrow('A group\'s pages stay pinned.');
  expect(() => tabs.move(page, null, false)).toThrow('A group\'s pages stay pinned.');
  await expect(tabs.removeSpace(group)).rejects.toThrow('Remove the group\'s pages first.');
  tabs.removeGroupPage(page);
  expect(tabs.getState().tabs).toEqual([]);
  tabs.reopenClosed();
  expect(tabs.getState().tabs).toEqual([]);
  await tabs.removeSpace(group);
  expect(electron.cleared).toEqual([`storage persist:inapp-browser-${group}`, `cache persist:inapp-browser-${group}`]);
  expect(tabs.getState().spaces).toEqual([{ id: 'default', name: 'Work' }]);
  expect(() => tabs.addGroup('Chat', [{ url: 'example.com', type: 'chat' }])).toThrow('Pick the page\'s type.');
  expect(tabs.getState().spaces).toHaveLength(1);
  expect(() => tabs.removeGroupPage(open('https://example.com/'))).toThrow('This page isn\'t in a group.');
});

it('gives each page of a group its own type, Slack only for a Slack address, and reads only Slack pages', () => {
  const group = tabs.addGroup('Team chat', [{ url: 'acme.slack.com', type: 'slack' }, { url: 'https://example.com/', type: 'plain' }]);
  expect(tabs.getState().tabs.map(tab => [tab.url, tab.pinned, tab.spaceId, tab.type])).toEqual([
    ['https://acme.slack.com/', true, group, 'slack'], ['https://example.com/', true, group, 'plain']]);
  // The Slack page loads at once and keeps its timers; the plain one waits until it is picked.
  expect(electron.views).toHaveLength(1);
  expect(view(0).options.webPreferences?.backgroundThrottling).toBe(false);
  expect(() => tabs.addGroupPage(group, 'https://example.com/x', 'slack')).toThrow('Only a Slack address can be a Slack page.');
  expect(() => tabs.addGroup('Other', [{ url: 'example.com', type: 'slack' }])).toThrow('Only a Slack address');
  expect(tabs.getState().spaces.map(space => space.name)).toEqual(['Work', 'Team chat']);
  const empty = tabs.addGroup('Docs', []);
  expect(tabs.getState().tabs.filter(tab => tab.spaceId === empty)).toEqual([]);
  tabs.addGroupPage(empty, 'https://example.com/docs', 'plain');
  expect(tabs.getState().tabs.at(-1)).toMatchObject({ spaceId: empty, pinned: true, type: 'plain' });
  expect(view(1).options.webPreferences?.backgroundThrottling).toBeUndefined();
});

it('keeps a workspace icon on its live tab without replacing the site favicon or saving it with the page', () => {
  const icons: ((icon: string | undefined) => void)[] = [];
  tabs.watchLivePages((_contents, _group, setIcon) => { if (setIcon) icons.push(setIcon); });
  tabs.addGroup('Team chat', [{ url: 'https://app.slack.com/client/T1/C1', type: 'slack' }]);
  const icon = 'https://avatars.slack-edge.com/team.png';
  icons[0](icon);
  view(0).webContents.emit('page-favicon-updated', {}, ['https://app.slack.com/favicon.ico']);
  const [tab] = tabs.getState().tabs;
  expect(tab).toMatchObject({ workspaceIcon: icon, favicon: 'https://app.slack.com/favicon.ico' });
  expect(fs.readFileSync(file, 'utf8')).not.toContain(icon);
  tabs.setPageType(tab.id, 'plain');
  icons[0](icon);
  expect(tabs.getState().tabs[0].workspaceIcon).toBeUndefined();
  tabs.setPageType(open('https://app.slack.com/client/T2/C1'), 'slack');
  expect(icons).toHaveLength(1);
});

it('keeps a group to 8 pages and you to 5 groups', () => {
  const pages = (count: number) => Array.from({ length: count }, (_, index) => ({ url: `https://example.com/${index}`, type: 'plain' }));
  expect(() => tabs.addGroup('Too many', pages(9))).toThrow('A group holds 8 pages at most.');
  const full = tabs.addGroup('Full', pages(8));
  expect(() => tabs.addGroupPage(full, 'https://example.com/9', 'plain')).toThrow('Full holds 8 pages, the most a group can.');
  for (const name of ['Two', 'Three', 'Four', 'Five']) tabs.addGroup(name, []);
  expect(() => tabs.addGroup('Six', [])).toThrow('You have 5 groups, the most you can keep.');
  expect(tabs.getState().spaces.filter(space => space.group)).toHaveLength(5);
});

it('opens a page in a group with its sign-ins, adds it with a type, and never keeps one left unadded', async () => {
  const group = tabs.addGroup('Team chat', [{ url: 'https://example.com/docs', type: 'plain' }]);
  const docs = tabs.getState().activeTabId as string;
  tabs.newPage(group);
  const opened = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.find(tab => tab.id === opened)).toMatchObject({ url: '', spaceId: group, pinned: false, type: 'plain' });
  expect(() => tabs.addToGroup(opened, 'plain')).toThrow('Open a web address first.');
  await tabs.navigate(opened, 'https://app.slack.com/client/T1/C1');
  const last = () => view(electron.views.length - 1);
  const contents = last().webContents;
  expect(last().options.webPreferences?.partition).toBe(`persist:inapp-browser-${group}`);
  expect(JSON.parse(fs.readFileSync(file, 'utf8')).map((tab: { id: string }) => tab.id)).toEqual([docs]);
  // Its links open as more pages in the group, with its sign-ins, not added either.
  const handler = contents.setWindowOpenHandler.mock.calls[0][0] as (details: { url: string; disposition: string }) => { action: string };
  clickIn(contents);
  expect(handler({ url: 'https://example.com/out', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  const child = tabs.getState().tabs.find(tab => tab.url === 'https://example.com/out');
  expect(child).toMatchObject({ spaceId: group, pinned: false });
  expect(() => tabs.pin(opened, true)).toThrow('Add the page to its group instead.');
  expect(() => tabs.addToGroup(opened, 'chat')).toThrow('Pick the page\'s type.');
  tabs.addToGroup(opened, 'slack');
  expect(tabs.getState().tabs.find(tab => tab.id === opened)).toMatchObject({ pinned: true, type: 'slack' });
  expect(last().options.webPreferences?.backgroundThrottling).toBe(false);
  expect(JSON.parse(fs.readFileSync(file, 'utf8')).map((tab: { id: string }) => tab.id)).toEqual([docs, opened]);
  tabs.close(child?.id as string);
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([docs, opened]);
  // A group with only unadded pages left can be removed; they close with it.
  const scratch = tabs.addGroup('Scratch', []);
  tabs.newPage(scratch);
  await tabs.removeSpace(scratch);
  expect(tabs.getState().tabs.map(tab => tab.id)).toEqual([docs, opened]);
  const full = tabs.addGroup('Full', Array.from({ length: 8 }, (_, index) => ({ url: `https://example.com/${index}`, type: 'plain' })));
  tabs.newPage(full);
  const extra = tabs.getState().activeTabId as string;
  await tabs.navigate(extra, 'https://example.com/9');
  expect(() => tabs.addToGroup(extra, 'plain')).toThrow('Full holds 8 pages, the most a group can.');
});

it('moves a page into a group signed in, copying the cookies its space sends to its address', async () => {
  const group = tabs.addGroup('Team chat', []);
  const page = open('https://app.slack.com/client/T1/C1');
  electron.cookies['persist:inapp-browser'] = [
    { name: 'd', value: 'session', domain: '.slack.com', hostOnly: false, path: '/', secure: true, httpOnly: true, sameSite: 'lax', expirationDate: 2_000_000_000 },
    { name: '__Host-x', value: 'y', domain: 'app.slack.com', hostOnly: true, path: '/', secure: true, httpOnly: false, sameSite: 'strict' },
  ];
  await tabs.moveToGroup(page, group);
  expect(electron.cookies[`persist:inapp-browser-${group}`]).toEqual([
    { url: 'https://slack.com/', name: 'd', value: 'session', path: '/', secure: true, httpOnly: true, sameSite: 'lax', expirationDate: 2_000_000_000, domain: '.slack.com' },
    { url: 'https://app.slack.com/', name: '__Host-x', value: 'y', path: '/', secure: true, httpOnly: false, sameSite: 'strict', expirationDate: undefined },
  ]);
  const state = tabs.getState();
  expect(state.tabs.map(tab => [tab.url, tab.spaceId, tab.pinned, tab.type])).toEqual([['https://app.slack.com/client/T1/C1', group, true, 'slack']]);
  expect(state.activeTabId).toBe(state.tabs[0].id);
  expect(view(1).options.webPreferences?.partition).toBe(`persist:inapp-browser-${group}`);
  expect(electron.cookies['persist:inapp-browser']).toHaveLength(2);
  tabs.reopenClosed();
  expect(tabs.getState().tabs).toHaveLength(1);
  await expect(tabs.moveToGroup(state.tabs[0].id, group)).rejects.toThrow('This page is in a group already.');
  tabs.newPrivatePage();
  await expect(tabs.moveToGroup(tabs.getState().activeTabId as string, group)).rejects.toThrow('A private page can\'t join a group.');
  delete electron.cookies['persist:inapp-browser'];
  delete electron.cookies[`persist:inapp-browser-${group}`];
});

it('reads any page set to Slack, in a group or not, and stops when it is set back to plain', () => {
  const page = open('https://app.slack.com/client/T1/C1');
  expect(view(0).options.webPreferences?.backgroundThrottling).toBeUndefined();
  expect(() => tabs.setPageType(open('https://example.com/'), 'slack')).toThrow('Only a Slack address can be a Slack page.');
  tabs.select(page);
  tabs.setPageType(page, 'slack');
  // The page loads again where it was, in a view that keeps its timers.
  expect(view(0).webContents.close).toHaveBeenCalled();
  expect(view(2).options.webPreferences?.backgroundThrottling).toBe(false);
  expect(tabs.getState().tabs[0]).toMatchObject({ id: page, type: 'slack', pinned: false, spaceId: 'default' });
  expect(tabs.typedPages('slack').map(found => found.id)).toEqual([page]);
  tabs.setPageType(page, 'plain');
  expect(view(3).options.webPreferences?.backgroundThrottling).toBeUndefined();
  expect(tabs.typedPages('slack')).toEqual([]);
  expect(() => tabs.setPageType(page, 'chat')).toThrow('Pick the page\'s type.');
});

it('keeps groups out of where ordinary pages and links go', async () => {
  const group = tabs.addGroup('Slack', []);
  expect(() => tabs.setLinksSpace(group)).toThrow('Links open in a space, not a group.');
  tabs.open('https://example.com/');
  expect(tabs.getState().tabs.at(-1)?.spaceId).toBe('default');
  tabs.newPage();
  const blank = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.at(-1)?.spaceId).toBe('default');
  expect(() => tabs.setTabSpace(blank, group)).toThrow('A page joins a group from inside the group.');
  await expect(tabs.removeSpace('default')).rejects.toThrow('Keep at least one space.');
  tabs.open('https://example.com/menu');
  const menu = view(1).webContents;
  menu.emit('context-menu', {}, { linkURL: 'https://example.com/x', mediaType: 'none', selectionText: '', isEditable: false, editFlags: {}, x: 0, y: 0 });
  expect(JSON.stringify(electron.menus.at(-1))).not.toContain('Slack');
});

it('loads Slack pages at launch with their type and never lets them sleep', () => {
  const group = tabs.addGroup('Team chat', [{ url: 'https://app.slack.com/client', type: 'slack' }, { url: 'https://example.com/', type: 'plain' }]);
  tabs.hide();
  tabs.releaseWindow();
  electron.views.length = 0;
  tabs = new BrowserTabs(() => window, () => file);
  const state = tabs.getState();
  expect(state.tabs.map(tab => [tab.url, tab.spaceId, tab.pinned, tab.type, tab.asleep])).toEqual([
    ['https://app.slack.com/client', group, true, 'slack', false], ['https://example.com/', group, true, 'plain', true]]);
  expect(electron.views).toHaveLength(1);
  expect(view(0).webContents.loadURL).toHaveBeenCalledWith('https://app.slack.com/client');
  tabs.sleepUnused(Date.now() + 10 * 60 * 60_000);
  expect(tabs.getState().tabs[0].asleep).toBe(false);
});

it('reads a saved page without a type, or with one it doesn\'t know, as plain', () => {
  fs.writeFileSync(file, JSON.stringify([
    { id: 'a', url: 'https://app.slack.com/client/T1', title: 'Acme', pinned: true, spaceId: 'default' },
    { id: 'b', url: 'https://example.com/', title: 'B', pinned: true, spaceId: 'default', type: 'chat' },
  ]));
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.getState().tabs.map(tab => tab.type)).toEqual(['plain', 'plain']);
  expect(electron.views).toHaveLength(0);
});

it('opens a group page\'s links outside the group, keeping Slack\'s own app in the page and its files in a signed-in window', () => {
  const group = tabs.addGroup('Slack', [{ url: 'https://app.slack.com/client', type: 'slack' }]);
  const page = tabs.getState().activeTabId as string;
  const handler = view(0).webContents.setWindowOpenHandler.mock.calls[0][0] as (details: { url: string; disposition: string }) => { action: string };
  clickIn(view(0).webContents);
  expect(handler({ url: 'https://example.com/out', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  expect(tabs.getState().tabs.find(tab => tab.url === 'https://example.com/out')?.spaceId).toBe('default');
  clickIn(view(0).webContents);
  expect(handler({ url: 'https://files.slack.com/files-pri/T1-F1/a.png', disposition: 'foreground-tab' })).toMatchObject({ action: 'allow' });
  clickIn(view(0).webContents);
  expect(handler({ url: 'https://app.slack.com/client/T1/C1', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  expect(view(0).webContents.loadURL).toHaveBeenLastCalledWith('https://app.slack.com/client/T1/C1');
  expect(tabs.getState().tabs.filter(tab => tab.spaceId === group).map(tab => tab.id)).toEqual([page]);
});

it('opens a link from a page and a reopened page in that page\'s space, and drops pages of a deleted space on restore', () => {
  tabs.addSpace('Personal');
  const personal = tabs.getState().spaces[1].id;
  tabs.open('https://example.com/personal', personal);
  const handler = view(0).webContents.setWindowOpenHandler.mock.calls[0][0] as (details: { url: string; disposition: string }) => unknown;
  clickIn(view(0).webContents);
  handler({ url: 'https://example.com/child', disposition: 'background-tab' });
  expect(tabs.getState().tabs.map(tab => tab.spaceId)).toEqual([personal, personal]);
  tabs.close(tabs.getState().tabs[0].id);
  tabs.reopenClosed();
  expect(tabs.getState().tabs.find(tab => tab.id === tabs.getState().activeTabId)?.spaceId).toBe(personal);
  tabs.releaseWindow();
  const saved = JSON.parse(fs.readFileSync(file, 'utf8')) as { spaceId: string }[];
  fs.writeFileSync(file, JSON.stringify(saved.map(tab => ({ ...tab, spaceId: 'gone' }))));
  tabs = new BrowserTabs(() => window, () => file);
  expect(tabs.getState().tabs.every(tab => tab.spaceId === 'default')).toBe(true);
});

it('reads a spaces file that is damaged or names no space as one Work space', () => {
  fs.writeFileSync(spacesFile(), JSON.stringify({ spaces: [{ id: '../escape', name: 'Bad' }, { id: 'ok', name: ' ' }], linksSpace: 'ok' }));
  expect(tabs.getState()).toMatchObject({ spaces: [{ id: 'default', name: 'Work' }], linksSpace: null });
});

it('opens one History page, which becomes a web page once an address opens in it', async () => {
  tabs.openHistory();
  const history = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs[0]).toMatchObject({ id: history, url: '', title: 'History', history: true });
  open('https://example.com/');
  tabs.openHistory();
  expect(tabs.getState()).toMatchObject({ activeTabId: history, tabs: [{ history: true }, { history: false }] });
  expect(JSON.parse(fs.readFileSync(file, 'utf8'))).toHaveLength(1);
  await tabs.navigate(history, 'https://example.com/from-history');
  expect(tabs.getState().tabs[0]).toMatchObject({ id: history, url: 'https://example.com/from-history', history: false });
});

it('opens one Bookmarks page beside History, which becomes a web page once an address opens in it', async () => {
  tabs.openHistory();
  tabs.openBookmarks();
  const bookmarks = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.map(tab => [tab.title, Boolean(tab.history), Boolean(tab.bookmarks)])).toEqual([['History', true, false], ['Bookmarks', false, true]]);
  tabs.openHistory();
  tabs.openBookmarks();
  expect(tabs.getState()).toMatchObject({ activeTabId: bookmarks });
  expect(tabs.getState().tabs).toHaveLength(2);
  await tabs.navigate(bookmarks, 'https://example.com/from-bookmarks');
  expect(tabs.getState().tabs[1]).toMatchObject({ url: 'https://example.com/from-bookmarks', bookmarks: false });
});

it('keeps each visit with its space and forgets a deleted space\'s history', async () => {
  vi.useFakeTimers();
  tabs.addSpace('Personal');
  const personal = tabs.getState().spaces[1].id;
  open('https://example.com/work');
  vi.advanceTimersByTime(2_000);
  tabs.open('https://example.com/personal', personal);
  vi.advanceTimersByTime(2_000);
  expect(tabs.recentPages().map(page => [page.url, page.spaceId])).toEqual([
    ['https://example.com/personal', personal], ['https://example.com/work', 'default'],
  ]);
  await tabs.removeSpace(personal);
  expect(tabs.recentPages().map(page => page.url)).toEqual(['https://example.com/work']);
});

it('zooms a site in steps, keeps its level for the next page on that site, and resets to the default', async () => {
  const id = open('https://docs.example.com/a');
  expect(tabs.getState().tabs[0].zoom).toBe(1);
  tabs.setZoom(id, 'in');
  tabs.setZoom(id, 'in');
  expect(tabs.getState().tabs[0].zoom).toBe(1.25);
  expect(view(0).webContents.setZoomFactor).toHaveBeenLastCalledWith(1.25);
  await tabs.navigate(id, 'https://docs.example.com/b');
  expect(tabs.getState().tabs[0].zoom).toBe(1.25);
  await tabs.navigate(id, 'https://other.example.com/');
  expect(tabs.getState().tabs[0].zoom).toBe(1);
  view(0).webContents.emit('zoom-changed', {}, 'out');
  expect(tabs.getState().tabs[0].zoom).toBe(0.9);
  tabs.setDefaultZoom(1.1);
  expect(tabs.defaultZoom()).toBe(1.1);
  tabs.setZoom(id, 'reset');
  expect(tabs.getState().tabs[0].zoom).toBe(1.1);
  await tabs.navigate(id, 'https://docs.example.com/c');
  expect(tabs.getState().tabs[0].zoom).toBe(1.25);
  expect(JSON.parse(fs.readFileSync(path.join(directory, 'browser-zoom.json'), 'utf8'))).toEqual({ default: 1.1, sites: { 'docs.example.com': 1.25 } });
  expect(() => tabs.setDefaultZoom(1.05)).toThrow('Pick one of the zoom levels.');
  expect(() => tabs.setZoom(id, 'sideways')).toThrow('Invalid zoom.');
});

it('pictures the live page for a panel to cover, and prints it', async () => {
  tabs.newPage();
  const blank = tabs.getState().activeTabId as string;
  expect(await tabs.capture(blank)).toBeNull();
  const id = open('https://example.com/');
  expect(await tabs.capture(id)).toBe('data:image/png;base64,AAAA');
  tabs.print(id);
  expect(view(0).webContents.print).toHaveBeenCalledOnce();
});

const key = (code: string, modifiers: Partial<Record<'meta' | 'shift' | 'control' | 'alt', boolean>> = { meta: true }) =>
  ({ type: 'keyDown' as const, code, meta: false, shift: false, control: false, alt: false, ...modifiers });

it('reads page keys by the physical key', () => {
  expect([
    pageKey(key('KeyW')), pageKey(key('KeyR', { meta: true, shift: true })), pageKey(key('BracketLeft')),
    pageKey(key('Digit3', { meta: true, alt: true })), pageKey(key('Digit0')),
    pageKey(key('Equal', { meta: true, shift: true })), pageKey(key('KeyI', { meta: true, alt: true })), pageKey(key('KeyC', { meta: true, shift: true })),
    pageKey(key('Backslash', { meta: true, alt: true })), pageKey(key('KeyD')),
    pageKey(key('ArrowLeft', { meta: true, alt: true })), pageKey(key('ArrowRight', { meta: true, alt: true })),
  ]).toEqual(['close', 'hard-reload', 'back', 'page-3', 'zoom-reset', 'zoom-in', 'inspect', 'copy-link', 'fill', 'bookmark', 'back', 'forward']);
  // ⌘← and ⌥← move the caret, and with ⇧ they select.
  expect([{ meta: true }, { alt: true }, { meta: true, shift: true }, { meta: true, alt: true, shift: true }].map(modifiers => pageKey(key('ArrowLeft', modifiers)))).toEqual([null, null, null, null]);
  // ⌘L opens the starred pages, from a web page too.
  expect([pageKey(key('KeyL')), pageKey(key('KeyL', {})), pageKey(key('KeyJ')), pageKey(key('KeyT', { meta: true, shift: true })), pageKey({ ...key('KeyW'), type: 'keyUp' })])
    .toEqual([null, null, null, null, null]);
  // ⌘1–⌘9 open the column's places, and ⌃Tab goes through all that was used last, so they pass the page by.
  expect([pageKey(key('Digit3')), pageKey(key('Tab', { control: true }))]).toEqual([null, null]);
});

it('runs page keys from the page and from the app, never closing or reloading Shifting', async () => {
  const one = open('https://example.com/one');
  const two = open('https://example.com/two');
  tabs.pin(two, true);
  const press = (code: string, modifiers?: Partial<Record<'meta' | 'shift' | 'control' | 'alt', boolean>>, from = view(1).webContents) => {
    const event = { preventDefault: vi.fn() };
    from.emit('before-input-event', event, { ...key(code, modifiers), key: '', isAutoRepeat: false });
    return event.preventDefault.mock.calls.length > 0;
  };
  expect(press('KeyR')).toBe(true);
  expect(view(1).webContents.reload).toHaveBeenCalledOnce();
  expect(press('KeyR', { meta: true, shift: true })).toBe(true);
  expect(view(1).webContents.reloadIgnoringCache).toHaveBeenCalledOnce();
  expect(press('KeyC', { meta: true, shift: true })).toBe(true);
  expect(electron.copied).toEqual(['https://example.com/two']);
  await vi.waitFor(() => expect(sender.send).toHaveBeenLastCalledWith('inapp:copied', 'Link copied'));
  press('Digit1', { meta: true, alt: true });
  expect(tabs.getState().activeTabId).toBe(two);
  press('Digit2', { meta: true, alt: true });
  expect(tabs.getState().activeTabId).toBe(one);
  press('Digit1', { meta: true, alt: true }, view(0).webContents);
  expect(tabs.getState().activeTabId).toBe(two);
  expect(tabs.appKey({ ...key('KeyL'), key: 'l', isAutoRepeat: false } as Electron.Input)).toBe(false);
  expect(tabs.appKey({ ...key('KeyF'), key: 'f', isAutoRepeat: false } as Electron.Input)).toBe(false);
  expect(tabs.appKey({ ...key('KeyT'), key: 't', isAutoRepeat: false } as Electron.Input)).toBe(true);
  expect(tabs.getState().tabs.at(-1)?.url).toBe('');
  // Beside the app with focus in it, the app keeps ⌘[ and ⌘]; ⌘W still closes the page, not Shifting.
  tabs.setAppFocused(true);
  expect(tabs.appKey({ ...key('BracketLeft'), key: '[', isAutoRepeat: false } as Electron.Input)).toBe(false);
  expect(tabs.appKey({ ...key('KeyW'), key: 'w', isAutoRepeat: true } as Electron.Input)).toBe(true);
  tabs.setAppFocused(false);
  expect(tabs.appKey({ ...key('BracketLeft'), key: '[', isAutoRepeat: true } as Electron.Input)).toBe(true);
  // Back and Forward are the app's to go, whose steps the page's own are part of.
  tabs.select(one);
  sender.send.mockClear();
  press('BracketLeft', undefined, view(0).webContents);
  tabs.swipe('left');
  tabs.setAppFocused(true);
  tabs.swipe('right');
  tabs.setAppFocused(false);
  expect(sender.send.mock.calls.filter(([channel]) => channel === 'inapp:step')).toEqual([
    ['inapp:step', { direction: -1, inPage: true }], ['inapp:step', { direction: 1, inPage: true }], ['inapp:step', { direction: -1, inPage: false }]]);
  // ⌥⌘← and ⌥⌘→ do the same from a page, from the app beside it, and with no page open; a held key goes one step.
  sender.send.mockClear();
  const arrow = (code: string, isAutoRepeat = false) => tabs.appKey({ ...key(code, { meta: true, alt: true }), key: code, isAutoRepeat } as Electron.Input);
  press('ArrowLeft', { meta: true, alt: true }, view(0).webContents);
  tabs.setAppFocused(true);
  expect([arrow('ArrowRight'), arrow('ArrowRight', true)]).toEqual([true, true]);
  tabs.setAppFocused(false);
  tabs.hide();
  expect(arrow('ArrowLeft')).toBe(true);
  expect(sender.send.mock.calls.filter(([channel]) => channel === 'inapp:step')).toEqual([
    ['inapp:step', { direction: -1, inPage: true }], ['inapp:step', { direction: 1, inPage: false }], ['inapp:step', { direction: -1, inPage: false }]]);
  expect(() => tabs.setAppFocused('yes')).toThrow('Invalid choice.');
  tabs.hide();
  expect(tabs.appKey({ ...key('KeyW'), key: 'w', isAutoRepeat: false } as Electron.Input)).toBe(false);
});

it('fills the window with a page\'s full-screen video and leaves full screen with it', () => {
  const id = open('https://example.com/video');
  tabs.mount(id, bounds);
  view(0).webContents.emit('enter-html-full-screen');
  expect(fullScreen).toBe(true);
  expect(view(0).setBounds).toHaveBeenLastCalledWith({ x: 0, y: 0, width: 1000, height: 800 });
  view(0).webContents.emit('leave-html-full-screen');
  expect(fullScreen).toBe(false);
  expect(view(0).setBounds).toHaveBeenLastCalledWith(bounds);
});

it('knows github.com pull request pages and issues of watched repositories, but not a link to one of their comments', () => {
  const shown = (url: string) => gitHubLink(url, new Set(['o/r']));
  expect(['https://github.com/o/r/pull/1', 'https://www.github.com/o/r/pull/12/files', 'https://github.com/o/r/pull/3/checks/', 'https://github.com/o/r/pull/4?w=1',
    'https://github.com/other/repo/pull/5', 'https://github.com/O/R/issues/6'].map(shown)).toEqual([true, true, true, true, true, true]);
  expect(['https://github.com/o/r/pull/1#discussion_r5', 'http://github.com/o/r/pull/1', 'https://github.example.com/o/r/pull/1', 'https://github.com/o/r/pull/0',
    'https://github.com/other/repo/issues/1', 'https://github.com/o/r/issues/1#issuecomment-5', 'https://github.com/o/r/issues/new', 'https://github.com/o/r/pull/1/commits/abc'].map(shown))
    .toEqual([false, false, false, false, false, false, false, false]);
});

it('keeps an issue page open while GitHub repeats its address, and the form for a new issue after it made one', () => {
  const links = () => sender.send.mock.calls.filter(([channel]) => channel === 'inapp:github-link').map(([, link]) => link.url);
  tabs.watched = new Set(['o/r']);
  open('https://github.com/o/r/issues');
  const contents = view(0).webContents;
  const at = (url: string) => { contents.url = url; contents.emit('did-navigate', {}, url); };
  const move = (url: string) => { contents.url = url; contents.emit('did-navigate-in-page', {}, url, true); };
  at('https://github.com/o/r/issues/1#issuecomment-5');
  move('https://github.com/o/r/issues/1');
  at('https://github.com/o/r/pull/2');
  move('https://github.com/o/r/pull/2');
  at('https://github.com/o/r/issues/new?template=bug.md');
  move('https://github.com/o/r/issues/3');
  expect(links()).toEqual([]);
  expect(contents.navigationHistory.goBack).not.toHaveBeenCalled();
  move('https://github.com/other/repo/issues/4');
  expect(links()).toEqual([]);
  clickIn(contents);
  move('https://github.com/o/r/issues/5');
  expect(links()).toEqual(['https://github.com/o/r/issues/5']);
  expect(contents.navigationHistory.goBack).toHaveBeenCalledOnce();
});

it('sends pull request links to the app, unless a page was opened to show GitHub\'s own', async () => {
  const pulls = () => sender.send.mock.calls.filter(([channel]) => channel === 'inapp:github-link').map(([, link]) => link);
  tabs.open('https://github.com/o/r/pull/1');
  expect(tabs.getState().tabs).toHaveLength(0);
  expect(pulls()).toEqual([{ url: 'https://github.com/o/r/pull/1', tabId: null }]);
  const id = open('https://github.com/o/r');
  const contents = view(0).webContents;
  const click = { url: 'https://github.com/o/r/pull/2', preventDefault: vi.fn() };
  // A page that goes there by itself is a web page like any other.
  contents.emit('will-navigate', click);
  expect(click.preventDefault).not.toHaveBeenCalled();
  clickIn(contents);
  contents.emit('will-navigate', click);
  expect(click.preventDefault).toHaveBeenCalledOnce();
  contents.emit('did-navigate-in-page', {}, 'https://github.com/o/r/pull/3', true);
  expect(contents.navigationHistory.goBack).toHaveBeenCalledOnce();
  await tabs.navigate(id, 'https://github.com/o/r/pull/4');
  const request = contents.setWindowOpenHandler.mock.calls[0][0];
  clickIn(contents);
  expect(request({ url: 'https://github.com/o/r/pull/5', disposition: 'foreground-tab' })).toEqual({ action: 'deny' });
  expect(pulls().map(link => [link.url, link.tabId])).toEqual([
    ['https://github.com/o/r/pull/1', null], ['https://github.com/o/r/pull/2', id], ['https://github.com/o/r/pull/3', id],
    ['https://github.com/o/r/pull/4', id], ['https://github.com/o/r/pull/5', null],
  ]);
  expect(tabs.getState().tabs).toHaveLength(1);
  tabs.open('https://github.com/o/r/pull/6', undefined, true);
  const web = tabs.getState().activeTabId as string;
  expect(tabs.getState().tabs.find(tab => tab.id === web)?.url).toBe('https://github.com/o/r/pull/6');
  const onGitHub = { url: 'https://github.com/o/r/pull/7', preventDefault: vi.fn() };
  view(1).webContents.emit('will-navigate', onGitHub);
  expect(onGitHub.preventDefault).not.toHaveBeenCalled();
  await tabs.navigate(id, 'https://github.com/o/r/pull/8', true);
  expect(tabs.getState().tabs.find(tab => tab.id === id)?.url).toBe('https://github.com/o/r/pull/8');
});

it('right-clicks into a menu for what was clicked, and runs what is picked', async () => {
  open('https://example.com/');
  const contents = view(0).webContents as unknown as EventEmitter & { downloadURL: ReturnType<typeof vi.fn>; inspectElement: ReturnType<typeof vi.fn> };
  const params = { linkURL: 'https://example.com/next', linkText: 'Next [1]', srcURL: '', mediaType: 'none', selectionText: '', isEditable: false,
    misspelledWord: '', dictionarySuggestions: [], editFlags: {}, x: 10, y: 20, pageURL: 'https://example.com/' };
  contents.emit('context-menu', {}, params);
  const pick = (label: string) => (electron.menus.at(-1)?.find(entry => entry.label === label)?.click as () => void)();
  pick('Copy link as Markdown');
  expect(electron.copied).toEqual(['[Next \\[1\\]](https://example.com/next)']);
  await vi.waitFor(() => expect(sender.send).toHaveBeenLastCalledWith('inapp:copied', 'Markdown link copied'));
  pick('Save link as…');
  expect(contents.downloadURL).toHaveBeenCalledWith('https://example.com/next');
  pick('Open link in background');
  expect(tabs.getState().tabs.map(tab => tab.url)).toEqual(['https://example.com/', 'https://example.com/next']);
  expect(tabs.getState().activeTabId).toBe(tabs.getState().tabs[0].id);
  pick('Inspect');
  expect(contents.inspectElement).toHaveBeenCalledWith(10, 20);
  contents.emit('context-menu', {}, { ...params, linkURL: 'https://example.com/callback?code=abc&page=2' });
  pick('Ask about this link');
  expect(sender.send).toHaveBeenCalledWith('inapp:ask', { tabId: tabs.getState().tabs[0].id, quote: '', link: 'https://example.com/callback?page=2', url: 'https://example.com/' });
  // The words stay those of the page they were marked on, also when the tab goes on to another before the menu is answered.
  contents.emit('context-menu', {}, { ...params, linkURL: '', selectionText: ' 10 MB ' });
  void tabs.navigate(tabs.getState().tabs[0].id, 'https://example.org/issues/31');
  pick('Ask about this');
  expect(sender.send).toHaveBeenLastCalledWith('inapp:ask', { tabId: tabs.getState().tabs[0].id, quote: '10 MB', link: null, url: 'https://example.com/' });
});

it('asks for notifications in a bar, and keeps the answer for the site, for the page, or not at all', async () => {
  const id = open('https://chat.example.com/');
  const contents = view(0).webContents;
  const check = contents.session.setPermissionCheckHandler.mock.calls[0][0];
  const request = contents.session.setPermissionRequestHandler.mock.calls[0][0];
  const ask = (permission = 'notifications') => new Promise<boolean>(resolve => request(contents, permission, resolve, { requestingUrl: 'https://chat.example.com/team' }));
  const once = ask();
  expect(tabs.getState().tabs[0].ask).toEqual({ permission: 'notifications', origin: 'https://chat.example.com' });
  tabs.answerPermission(id, 'once');
  expect(await once).toBe(true);
  expect(tabs.getState().tabs[0].ask).toBeNull();
  expect(check(contents, 'notifications', 'https://chat.example.com')).toBe(true);
  expect(await ask()).toBe(true);
  contents.emit('did-start-navigation', {}, 'https://other.example.com/', false, true);
  expect(check(contents, 'notifications', 'https://chat.example.com')).toBe(false);
  const replaced = ask();
  const location = ask('geolocation');
  expect(await replaced).toBe(false);
  tabs.answerPermission(id, 'block');
  expect(await location).toBe(false);
  expect(await ask('geolocation')).toBe(false);
  const kept = ask();
  tabs.answerPermission(id, 'allow');
  expect(await kept).toBe(true);
  expect(tabs.sitePermissions('https://chat.example.com/any')).toEqual({ notifications: 'allow', geolocation: 'block' });
  expect(check(null, 'notifications', 'https://chat.example.com')).toBe(true);
  tabs.setZoom(id, 'in');
  expect(tabs.siteSettings()).toEqual([{ origin: 'https://chat.example.com', notifications: 'allow', geolocation: 'block', zoom: 1.1 }]);
  tabs.resetSite('https://chat.example.com');
  expect(tabs.getState().tabs[0].zoom).toBe(1);
  expect(tabs.siteSettings()).toEqual([]);
  const closing = ask();
  tabs.close(id);
  expect(await closing).toBe(false);
});

it('clears history from a time on, and site data and cached files for all time, in one space or every space', async () => {
  vi.useFakeTimers();
  tabs.addSpace('Personal');
  const personal = tabs.getState().spaces[1].id;
  open('https://example.com/kept');
  vi.advanceTimersByTime(2_000);
  await tabs.clearBrowsingData({ since: null, spaceId: personal, history: true, siteData: true, cache: false });
  expect(tabs.recentPages()).toHaveLength(1);
  expect(electron.cleared).toEqual([`storage persist:inapp-browser-${personal}`]);
  electron.cleared.length = 0;
  await tabs.clearBrowsingData({ since: new Date(0).toISOString(), spaceId: null, history: true, siteData: false, cache: true });
  expect(tabs.recentPages()).toEqual([]);
  expect(electron.cleared).toEqual(['cache persist:inapp-browser', `cache persist:inapp-browser-${personal}`]);
  await expect(tabs.clearBrowsingData({ since: 'yesterday', spaceId: null, history: true, siteData: false, cache: false })).rejects.toThrow('Invalid data to clear.');
  await expect(tabs.clearBrowsingData({ since: null, spaceId: 'gone', history: true, siteData: false, cache: false })).rejects.toThrow('Invalid data to clear.');
});

it('bookmarks a web page once, fills its star, and empties it when the bookmark goes', () => {
  const id = open('https://wiki.example.com/release');
  expect(tabs.getState().tabs[0].bookmarked).toBe(false);
  const bookmark = tabs.bookmarkPage(id);
  expect(bookmark).toMatchObject({ url: 'https://wiki.example.com/release', parentId: null });
  expect(tabs.bookmarkPage(id).id).toBe(bookmark.id);
  expect(tabs.getState().tabs[0].bookmarked).toBe(true);
  tabs.bookmarks.remove(bookmark.id);
  tabs.bookmarksChanged();
  expect(tabs.getState().tabs[0].bookmarked).toBe(false);
  tabs.newPage();
  expect(() => tabs.bookmarkPage(tabs.getState().activeTabId as string)).toThrow('Only web pages can be bookmarked.');
});

it('signs out of one site in the page\'s space and reloads it', async () => {
  const id = open('https://mail.example.com/inbox');
  await tabs.clearSiteData(id);
  expect(electron.cleared).toEqual(['storage persist:inapp-browser https://mail.example.com']);
  expect(view(0).webContents.reload).toHaveBeenCalledOnce();
  tabs.newPage();
  await expect(tabs.clearSiteData(tabs.getState().activeTabId as string)).rejects.toThrow('Only web pages have site data.');
});

it('offers to save a sign-in from a page\'s own https top frame, then fills it there after Touch ID', async () => {
  const id = open('https://wiki.example.com/login');
  const contents = view(0).webContents as unknown as EventEmitter & { mainFrame: object; send: ReturnType<typeof vi.fn>; session: { registerPreloadScript: ReturnType<typeof vi.fn> } };
  expect(contents.session.registerPreloadScript).toHaveBeenCalledWith(expect.objectContaining({ type: 'frame', filePath: expect.stringMatching(/webPagePreload\.js$/) }));
  const send = (frame: object, url: string, data: unknown) => tabs.signedIn({ sender: contents, senderFrame: Object.assign(frame, { url }) } as unknown as Electron.IpcMainEvent, data);
  send({}, 'https://wiki.example.com/login', { username: 'dev', password: 'secret' });
  send(contents.mainFrame, 'http://wiki.example.com/login', { username: 'dev', password: 'secret' });
  send(contents.mainFrame, 'https://wiki.example.com/login', { username: 'dev', password: '' });
  expect(tabs.getState().tabs[0].passwordOffer).toBeUndefined();
  send(contents.mainFrame, 'https://wiki.example.com/login', { username: 'dev', password: 'secret' });
  expect(tabs.getState().tabs[0].passwordOffer).toEqual({ origin: 'https://wiki.example.com', username: 'dev', update: false });
  tabs.answerPassword(id, 'save', 'dev@example.com');
  expect(tabs.getState().tabs[0]).toMatchObject({ passwordOffer: null, logins: 1 });
  send(contents.mainFrame, 'https://wiki.example.com/login', { username: 'dev@example.com', password: 'secret' });
  expect(tabs.getState().tabs[0].passwordOffer).toBeNull();
  send(contents.mainFrame, 'https://wiki.example.com/login', { username: 'dev@example.com', password: 'changed' });
  expect(tabs.getState().tabs[0].passwordOffer?.update).toBe(true);
  tabs.answerPassword(id, 'dismiss');
  const [login] = tabs.pageLogins(id);
  expect(login).toMatchObject({ origin: 'https://wiki.example.com', username: 'dev@example.com' });
  await tabs.fill(id, login.id);
  expect(electron.promptTouchID).toHaveBeenCalledWith('fill your password for wiki.example.com');
  expect(contents.send).toHaveBeenCalledWith('browser:fill', { username: 'dev@example.com', password: 'secret' });
  await tabs.navigate(id, 'https://other.example.com/');
  await expect(tabs.fill(id, login.id)).rejects.toThrow('This sign-in is for another site.');
  expect((await tabs.revealPassword(login.id))?.password).toBe('secret');
  tabs.lockPasswords();
  electron.touchId = false;
  await expect(tabs.revealPassword(login.id)).rejects.toThrow('This Mac has no Touch ID');
  await tabs.navigate(id, 'https://wiki.example.com/login');
  await expect(tabs.fill(id, login.id)).rejects.toThrow('This Mac has no Touch ID');
  electron.touchId = true;

  // With the Mac helper, macOS's own box asks: Touch ID or the Mac password, so a Mac without Touch ID still can.
  const folder = fs.mkdtempSync(path.join(os.tmpdir(), 'owner-helper-'));
  const helper = (exit: number) => {
    const file = path.join(folder, `helper-${exit}`);
    fs.writeFileSync(file, `#!/bin/sh\n[ "$1" = "--authenticate" ] || exit 9\necho "$2" >> "${folder}/asked"\nexit ${exit}\n`, { mode: 0o755 });
    return file;
  };
  const asked = () => fs.existsSync(path.join(folder, 'asked')) ? fs.readFileSync(path.join(folder, 'asked'), 'utf8').trim().split('\n') : [];
  try {
    tabs.keyHelper = helper(3);
    expect(await tabs.revealPassword(login.id)).toBeNull();
    expect(await tabs.copyPassword(login.id)).toBeNull();
    expect(electron.copied).not.toContain('secret');
    tabs.keyHelper = helper(0);
    expect((await tabs.revealPassword(login.id))?.password).toBe('secret');
    expect((await tabs.copyPassword(login.id))?.allowedUntil).toBeGreaterThan(Date.now());
    expect(asked()).toEqual(['show your password for wiki.example.com', 'copy your password for wiki.example.com', 'show your password for wiki.example.com']);
    // A copied password leaves the clipboard after a minute.
    vi.useFakeTimers({ toFake: ['setTimeout'] });
    try {
      await tabs.copyPassword(login.id);
      expect(electron.copied.at(-1)).toBe('secret');
      await vi.advanceTimersByTimeAsync(60_000);
      expect(electron.copied.at(-1)).toBe('');
    }
    finally { vi.useRealTimers(); }
    tabs.lockPasswords();
    await tabs.revealPassword(login.id);
    expect(asked()).toHaveLength(4);
    // A fill and a show at once each get their own box: an answer about one never stands for the other.
    tabs.lockPasswords();
    await tabs.navigate(id, 'https://wiki.example.com/login');
    await Promise.all([tabs.fill(id, login.id), tabs.revealPassword(login.id)]);
    expect(asked().slice(4)).toEqual(['fill your password for wiki.example.com', 'show your password for wiki.example.com']);
    // Two clicks on Show while the box is up ask once.
    tabs.lockPasswords();
    await Promise.all([tabs.revealPassword(login.id), tabs.revealPassword(login.id)]);
    expect(asked()).toHaveLength(7);
    await tabs.navigate(id, 'https://wiki.example.com/login');
    contents.send.mockClear();
    tabs.keyHelper = helper(3);
    await tabs.fill(id, login.id);
    expect(contents.send).not.toHaveBeenCalledWith('browser:fill', expect.anything());
    expect(asked().at(-1)).toBe('fill your password for wiki.example.com');
  }
  finally {
    tabs.keyHelper = null;
    fs.rmSync(folder, { recursive: true, force: true });
  }
});

it('never offers for a site marked never, or with saving turned off', () => {
  const id = open('https://wiki.example.com/');
  const contents = view(0).webContents as unknown as EventEmitter & { mainFrame: object };
  const send = () => tabs.signedIn({ sender: contents, senderFrame: Object.assign(contents.mainFrame, { url: 'https://wiki.example.com/' }) } as unknown as Electron.IpcMainEvent,
    { username: 'dev', password: 'secret' });
  send();
  tabs.answerPassword(id, 'never');
  send();
  expect(tabs.getState().tabs[0].passwordOffer).toBeNull();
  tabs.passwords.setNever('https://wiki.example.com', false);
  tabs.passwords.setOffers(false);
  send();
  expect(tabs.getState().tabs[0].passwordOffer).toBeNull();
});

it('warns, in place of saving, when a page is sent a password saved for another site, until the warning is answered', () => {
  tabs.passwords.save('https://github.com', 'dev', 'correct horse');
  const id = open('http://github-login.example.com/');
  const contents = view(0).webContents as unknown as EventEmitter & { mainFrame: object };
  const send = (url: string, password: string) => tabs.signedIn({ sender: contents, senderFrame: Object.assign(contents.mainFrame, { url }) } as unknown as Electron.IpcMainEvent,
    { username: 'dev', password });
  send('http://github-login.example.com/', 'correct horse');
  expect(tabs.getState().tabs[0]).toMatchObject({ passwordWarning: { origin: 'http://github-login.example.com', savedFor: 'https://github.com' } });
  tabs.answerPasswordWarning(id, 'dismiss');
  expect(tabs.getState().tabs[0].passwordWarning).toBeNull();
  send('https://login.example.org/', 'correct horse');
  expect(tabs.getState().tabs[0]).toMatchObject({ passwordOffer: null, passwordWarning: { savedFor: 'https://github.com' } });
  tabs.answerPasswordWarning(id, 'change');
  expect(tabs.getState().tabs.map(tab => tab.url)).toContain('https://github.com/.well-known/change-password');
  send('https://login.example.org/', 'correct horse');
  tabs.answerPasswordWarning(id, 'trust');
  send('https://login.example.org/', 'correct horse');
  expect(tabs.getState().tabs[0]).toMatchObject({ passwordWarning: null, passwordOffer: { origin: 'https://login.example.org' } });
});

it('loads a plain http page over https, and the http page when https fails, sends it back or stays silent', () => {
  open('https://start.example.com/');
  const contents = view(0).webContents;
  const hook = contents.session.webRequest.onBeforeRequest.mock.lastCall?.[1] as (details: object, callback: (response: object) => void) => void;
  const request = (url: string, details: object = {}) => {
    let response: object | undefined;
    hook({ url, resourceType: 'mainFrame', method: 'GET', webContentsId: contents.id, ...details }, answer => { response = answer; });
    return response;
  };
  const loads = () => contents.loadURL.mock.calls.map(([url]) => url as string);
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  try {
    expect(request('http://docs.example.org/image', { resourceType: 'image' })).toEqual({});
    expect(request('http://docs.example.org/form', { method: 'POST' })).toEqual({});
    expect(request('http://jenkins/job')).toEqual({});
    // A load error, a certificate one included, loads the http page, without an error page, and the site stays on http.
    expect(request('http://docs.example.org/guide')).toEqual({ redirectURL: 'https://docs.example.org/guide' });
    contents.emit('did-fail-load', {}, -200, 'ERR_CERT_COMMON_NAME_INVALID', 'https://docs.example.org/guide', true);
    expect(loads().at(-1)).toBe('http://docs.example.org/guide');
    expect(tabs.getState().tabs[0].error).toBeNull();
    expect(request('http://docs.example.org/next')).toEqual({});
    // The https page sending it back to http keeps the site on http.
    expect(request('http://plain.example.org/')).toEqual({ redirectURL: 'https://plain.example.org/' });
    expect(request('http://plain.example.org/')).toEqual({});
    expect(request('http://plain.example.org/more')).toEqual({});
    // No answer in time loads the http page; an answer, or another page started, ends the wait.
    expect(request('http://slow.example.org/')).toEqual({ redirectURL: 'https://slow.example.org/' });
    vi.advanceTimersByTime(3_000);
    expect(loads().at(-1)).toBe('http://slow.example.org/');
    request('http://fast.example.org/');
    contents.emit('did-navigate');
    request('http://left.example.org/');
    contents.emit('did-start-navigation', {}, 'https://elsewhere.example.org/', false, true);
    vi.advanceTimersByTime(3_000);
    expect(loads()).not.toContain('http://fast.example.org/');
    expect(loads()).not.toContain('http://left.example.org/');
  }
  finally { vi.useRealTimers(); }
});

it('picks a passkey in Shifting\'s picker for a page in the rail', () => {
  const id = open('https://github.com/login');
  const contents = view(0).webContents;
  const pick = (choice: () => void) => {
    const callback = vi.fn();
    contents.session.emit('select-webauthn-account', {}, {
      relyingPartyId: 'github.com', frame: { contents }, accounts: [{ credentialId: 'first', name: 'octocat', displayName: 'The Octocat' }, { credentialId: 'second', displayName: 'Mona' }],
    }, callback);
    expect(electron.showMessageBox).not.toHaveBeenCalled();
    choice();
    return callback;
  };
  electron.showMessageBox.mockReset();
  expect(pick(() => {
    expect(tabs.getState().tabs[0].passkeyPick).toEqual({ site: 'github.com', space: null, accounts: [
      { id: 'first', name: 'octocat', detail: 'The Octocat' }, { id: 'second', name: 'Mona', detail: 'Mona' }] });
    tabs.answerPasskey(id, 'second');
  })).toHaveBeenCalledWith('second');
  expect(tabs.getState().tabs[0].passkeyPick).toBeNull();
  expect(pick(() => tabs.answerPasskey(id, 'made-up'))).toHaveBeenCalledWith(null);
  expect(pick(() => tabs.close(id))).toHaveBeenCalledWith(null);
});

it('asks for an internal site\'s name and password in Shifting\'s dialog, saving it or using a saved one', async () => {
  const id = open('https://ci.example.com/job');
  const contents = view(0).webContents;
  const info = { isProxy: false, scheme: 'basic', host: 'ci.example.com', port: 443, realm: 'Jenkins' };
  const login = () => {
    const event = { preventDefault: vi.fn() };
    const callback = vi.fn();
    contents.emit('login', event, { url: 'https://ci.example.com/job' }, info, callback);
    expect(event.preventDefault).toHaveBeenCalledOnce();
    return callback;
  };
  const typed = login();
  expect(tabs.getState().tabs[0].loginPrompt).toEqual({ host: 'ci.example.com', realm: 'Jenkins', proxy: false, secure: true, saved: [] });
  tabs.answerLogin(id, { username: 'ci-viewer', password: 'nightly', save: true });
  expect(typed).toHaveBeenCalledWith('ci-viewer', 'nightly');
  const saved = login();
  const [stored] = tabs.getState().tabs[0].loginPrompt?.saved ?? [];
  expect(stored.name).toBe('ci-viewer');
  tabs.answerLogin(id, { loginId: stored.id });
  await vi.waitFor(() => expect(saved).toHaveBeenCalledWith('ci-viewer', 'nightly'));
  expect(electron.promptTouchID).toHaveBeenCalledWith('sign in to ci.example.com');
  const cancelled = login();
  tabs.answerLogin(id, null);
  expect(cancelled).toHaveBeenCalledWith();
  // The same host over plain http is another site: it sees no https sign-in, and what is typed there is not kept.
  const plain = vi.fn();
  contents.emit('login', { preventDefault: vi.fn() }, { url: 'http://ci.example.com/job' }, { ...info, port: 80 }, plain);
  expect(tabs.getState().tabs[0].loginPrompt).toMatchObject({ secure: false, saved: [] });
  tabs.answerLogin(id, { username: 'ci-admin', password: 'plain', save: true });
  expect(plain).toHaveBeenCalledWith('ci-admin', 'plain');
  login();
  expect(tabs.getState().tabs[0].loginPrompt?.saved.map(saved => saved.name)).toEqual(['ci-viewer']);
});

it('names a sign-in window by its site, never by what the page calls itself', () => {
  expect(siteTitle('https://accounts.example.com')).toBe('accounts.example.com');
  expect(siteTitle('http://ci.example.com:8080')).toBe('Not secure · ci.example.com:8080');
  expect(siteTitle('http://localhost:3118')).toBe('localhost:3118');
  expect(siteTitle('null')).toBe('Unknown site');
});

it('stops at an untrusted certificate, and trusts that one certificate for the site once the user continues', () => {
  const id = open('https://repo.internal.example.com/');
  const contents = view(0).webContents;
  const certificate = { fingerprint: 'sha256/abc', issuerName: 'Example Internal CA', validExpiry: 1_796_000_000 };
  const error = () => {
    const event = { preventDefault: vi.fn() };
    const callback = vi.fn();
    contents.emit('certificate-error', event, 'https://repo.internal.example.com/', 'net::ERR_CERT_DATE_INVALID', certificate, callback, true);
    return { event, callback };
  };
  const first = error();
  expect(first.callback).toHaveBeenCalledWith(false);
  contents.emit('did-fail-load', {}, -201, 'ERR_CERT_DATE_INVALID', 'https://repo.internal.example.com/', true);
  expect(tabs.getState().tabs[0].certError).toEqual({ host: 'repo.internal.example.com', error: 'net::ERR_CERT_DATE_INVALID', issuer: 'Example Internal CA',
    validUntil: new Date(1_796_000_000_000).toISOString(), fingerprint: 'sha256/abc' });
  tabs.continueWithCertificate(id);
  expect(contents.reload).toHaveBeenCalledOnce();
  const again = error();
  expect(again.event.preventDefault).toHaveBeenCalledOnce();
  expect(again.callback).toHaveBeenCalledWith(true);
  expect(tabs.getState().tabs[0]).toMatchObject({ certError: null, certException: true });
  const other = { ...certificate, fingerprint: 'sha256/other' };
  const changed = vi.fn();
  contents.emit('certificate-error', { preventDefault: vi.fn() }, 'https://repo.internal.example.com/', 'net::ERR_CERT_AUTHORITY_INVALID', other, changed, true);
  expect(changed).toHaveBeenCalledWith(false);
});

it('sends a page\'s address alone, without secrets, when its text is left out or must not be read', async () => {
  const id = open('https://ci.example.com/job?code=abc123&view=log#access_token=xyz');
  view(0).webContents.title = 'Nightly';
  view(0).webContents.emit('did-navigate');
  expect(await tabs.readPage(id, false)).toEqual({ url: 'https://ci.example.com/job?view=log', title: 'Nightly', read: 'LEFT_OUT' });
  const signIn = open('https://sso.example.com/login');
  expect(await tabs.readPage(signIn, true)).toMatchObject({ url: 'https://sso.example.com/login', read: 'SIGN_IN' });
  const pdf = open('https://docs.example.com/files/notes.pdf');
  expect(await tabs.readPage(pdf, true)).toMatchObject({ read: 'PDF' });
  tabs.newPage();
  await expect(tabs.readPage(tabs.getState().activeTabId as string, true)).rejects.toThrow('no web address');
});

/** What the page answers when Shifting reads it. */
const answer = (index: number, read: () => Promise<unknown>) => {
  const script = vi.fn(read);
  Object.assign(view(index).webContents, { executeJavaScriptInIsolatedWorld: script });
  return script;
};

it('gives a task a page\'s links once each, without secrets, sign-in steps, other schemes or the page itself', async () => {
  const id = open('https://wiki.demo.example/upload-limits?code=abc#sizes');
  view(0).webContents.title = 'Upload limits';
  view(0).webContents.emit('did-navigate');
  answer(0, async () => ({ password: false, pdf: false, text: 'The largest upload is 10 MB. ', links: [
    ['https://demo.atlassian.net/browse/DEMO-7#comment-1', ''],
    ['https://wiki.demo.example/upload-limits#sizes', 'Sizes'],
    ['https://wiki.demo.example/upload-limits', 'Upload limits'],
    ['https://demo.atlassian.net/browse/DEMO-7', 'Uploads fail over 10 MB'],
    ['https://demo.atlassian.net/browse/DEMO-7', 'the same again'],
    ['https://files.demo.example/log?page=2&access_token=xyz', 'The log'],
    ['https://files.demo.example/log?page=2&access_token=other', 'The log'],
    ['https://sso.demo.example/start', 'Sign in'], ['https://wiki.demo.example/logout?next=/', 'Log out'],
    ['mailto:ana@demo.example', 'Mail'], ['https://ana:secret@demo.example/', 'Signed in'], ['https://', 'Broken'], [7, 'No address'],
    [`https://demo.example/${'x'.repeat(2_000)}`, 'Too long'],
    ['https://app.demo.example/#/uploads/1', 'First'], ['https://app.demo.example/#/uploads/2', 'Second'], ['https://app.demo.example/#!/uploads', ''],
  ] }));
  expect(await tabs.pageText(id)).toEqual({ name: 'upload-limits.txt', characters: 28 });
  expect(tabs.takePageAttachment('text')).toEqual({ kind: 'text', name: 'upload-limits.txt', title: 'Upload limits', url: 'https://wiki.demo.example/upload-limits#sizes',
    text: 'The largest upload is 10 MB.', links: [
      { url: 'https://demo.atlassian.net/browse/DEMO-7', text: 'Uploads fail over 10 MB' },
      { url: 'https://files.demo.example/log?page=2', text: 'The log' },
      { url: 'https://app.demo.example/#/uploads/1', text: 'First' },
      { url: 'https://app.demo.example/#/uploads/2', text: 'Second' },
      { url: 'https://app.demo.example/#!/uploads', text: '' },
    ] });
});

it('waits for a page that is still loading to read it, but not for ever', async () => {
  const id = open('https://wiki.demo.example/slow');
  view(0).webContents.emit('did-navigate');
  const script = answer(0, async () => ({ password: false, pdf: false, text: '10 MB', links: [] }));
  Object.assign(view(0).webContents, { isLoadingMainFrame: () => true });
  const reading = tabs.pageText(id);
  view(0).webContents.emit('did-stop-loading');
  expect(await reading).toEqual({ name: 'wiki-demo-example.txt', characters: 5 });
  expect(tabs.takePageAttachment('text')).toMatchObject({ text: '10 MB' });
  vi.useFakeTimers();
  const refused = expect(tabs.pageText(id)).rejects.toThrow('This page could not be read.');
  await vi.advanceTimersByTimeAsync(10_000);
  await refused;
  expect(script).toHaveBeenCalledOnce();
  expect(tabs.takePageAttachment('text')).toBeNull();
});

it('loads a sleeping page to read it for a task, unless it wakes at a sign-in', async () => {
  const asleep = (url: string) => {
    const id = open(url);
    view(electron.views.length - 1).webContents.emit('did-navigate');
    open('https://front.demo.example/');
    tabs.sleepUnused(Date.now() + 2 * 60 * 60_000);
    expect(tabs.getState().tabs.find(tab => tab.id === id)?.asleep).toBe(true);
    return id;
  };
  const limits = tabs.pageText(asleep('https://wiki.demo.example/upload-limits'));
  const woken = electron.views.length - 1;
  answer(woken, async () => ({ password: false, pdf: false, text: '10 MB', links: [] }));
  view(woken).webContents.emit('did-stop-loading');
  await limits;
  expect(tabs.takePageAttachment('text')).toMatchObject({ url: 'https://wiki.demo.example/upload-limits', text: '10 MB', links: [] });

  const ended = asleep('https://wiki.demo.example/private');
  for (const read of [() => expect(tabs.pageText(ended)).rejects.toThrow('Sign-in pages are never read.'),
    async () => expect(await tabs.readPage(ended, true)).toMatchObject({ read: 'SIGN_IN' })]) {
    const reading = read();
    const { webContents } = view(electron.views.length - 1);
    const script = answer(electron.views.length - 1, async () => ({ text: 'Sign in with your work account' }));
    webContents.url = 'https://sso.demo.example/start';
    webContents.emit('did-navigate');
    webContents.emit('did-stop-loading');
    await reading;
    expect(script).not.toHaveBeenCalled();
    webContents.url = 'https://wiki.demo.example/private';
    webContents.emit('did-navigate');
    tabs.sleepUnused(Date.now() + 2 * 60 * 60_000);
  }
});

it('cuts a long page at a paragraph and names the last heading it reaches', () => {
  expect(cutPageText('  Intro\n\n\n\nBody   \n', [])).toEqual({ read: 'WHOLE', text: 'Intro\n\nBody' });
  const page = ['Overview', 'a'.repeat(30), 'Pull requests', 'b'.repeat(30), 'Checks', 'c'.repeat(30)].join('\n');
  expect(cutPageText(page, ['Overview', 'Pull requests', 'Checks'], 90)).toEqual({
    read: 'PART', text: ['Overview', 'a'.repeat(30), 'Pull requests', 'b'.repeat(30)].join('\n'), stopsAt: 'Pull requests',
  });
  expect(cutPageText('x'.repeat(100), [], 40)).toEqual({ read: 'PART', text: 'x'.repeat(40) });
});

it('names a page\'s file after its title, else its host', () => {
  expect(pageFileName('release.yml · Run #42', 'https://ci.example.com/runs/42')).toBe('release-yml-run-42');
  expect(pageFileName('', 'https://ci.example.com/runs/42')).toBe('ci-example-com');
  expect(pageFileName('Ünïcode Café: notes', 'https://example.com/')).toBe('unicode-cafe-notes');
  expect(pageFileName('!!!', 'not an address')).toBe('page');
  expect(pageFileName(`${'a'.repeat(39)} b`, 'https://example.com/')).toBe('a'.repeat(39));
});
