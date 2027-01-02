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
import './fixtures/asMac';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import type { OpeningState, PullRequestDto, ReminderDto } from './types';
import { reminderNotice, type AppNotice } from './notices/contracts';
import { reviewFixture } from './pulls/agent-review/fixtures/review';

vi.mock('./notices/host', () => ({ NoticeHost: class {
    constructor(_window: unknown, read: () => Promise<unknown>, open: (notice: AppNotice) => Promise<void>) { desktop.readNotices = read; desktop.openNotice = open; }
    register = vi.fn(); attach = vi.fn(); start = desktop.startNotices; stop = vi.fn(); releaseWindow = vi.fn(); raise = vi.fn();
} }));

const desktop = vi.hoisted(() => ({
  ready: vi.fn(async () => true),
  restartBackend: vi.fn(async () => {}),
  startNotices: vi.fn(),
  listeners: new Map<string, () => Promise<void>>(),
  handlers: new Map<string, (event: unknown, ...args: unknown[]) => unknown>(),
  windows: [] as EventEmitter[],
  focusApp: vi.fn(),
  focusWindow: vi.fn(),
  restoreWindow: vi.fn(),
  showWindow: vi.fn(),
  notifications: [] as (EventEmitter & { close(): void })[],
  constructNotification: vi.fn(),
  show: vi.fn(),
  send: vi.fn(),
  userData: '',
  readNotices: async (): Promise<unknown> => [],
  openNotice: async (_notice: AppNotice): Promise<void> => {},
  openExternal: vi.fn(async () => {}),
}));

vi.mock('electron', async () => {
  const { EventEmitter } = await import('node:events');
  return {
    shell: { openExternal: desktop.openExternal },
    nativeTheme: { on: vi.fn(), themeSource: 'system', shouldUseDarkColors: false },
    app: {
      setName: vi.fn(), focus: desktop.focusApp, commandLine: { appendSwitch: vi.fn() }, requestSingleInstanceLock: () => true,
      on: (event: string, listener: () => Promise<void>) => desktop.listeners.set(event, listener),
      getAppPath: () => process.cwd(), getPath: () => desktop.userData, getVersion: () => 'test', setAboutPanelOptions: vi.fn(), isReady: () => true, getSystemLocale: () => 'en-GB',
    },
    systemPreferences: { getUserDefault: () => false },
    BrowserWindow: class extends EventEmitter {
      constructor() { super(); desktop.windows.push(this); }
      webContents = Object.assign(new EventEmitter(), { mainFrame: { url: 'http://127.0.0.1:5173/' }, send: desktop.send, setWindowOpenHandler: vi.fn(), focus: vi.fn(), isDestroyed: () => false });
      focus = desktop.focusWindow;
      isMinimized = () => false;
      restore = desktop.restoreWindow;
      show = desktop.showWindow;
      isFocused = () => false;
      setWindowButtonVisibility = vi.fn();
      isDestroyed = () => false;
      loadURL = vi.fn();
    },
    Notification: class extends EventEmitter {
      static isSupported() { return true; }
      constructor() {
        super();
        desktop.constructNotification();
        desktop.notifications.push(this);
      }
      show() { desktop.show(this); }
      close = vi.fn();
    },
    protocol: { registerSchemesAsPrivileged: vi.fn() },
    session: { defaultSession: { on: vi.fn(), setPermissionRequestHandler: vi.fn(), protocol: { handle: vi.fn() }, webRequest: { onHeadersReceived: vi.fn(), onBeforeRedirect: vi.fn(), onBeforeRequest: vi.fn() } } },
    globalShortcut: { register: () => true },
    ipcMain: {},
    Menu: { setApplicationMenu: vi.fn(), buildFromTemplate: vi.fn() },
    screen: { getPrimaryDisplay: () => ({ workAreaSize: { width: 1600, height: 1000 } }) },
    powerMonitor: { on: vi.fn() },
  };
});

vi.mock('./backendSession', () => ({ backendUrl: 'http://127.0.0.1:9527', sessionToken: () => 'test-session' }));
vi.mock('./backendProcess', () => ({
  backendBase: () => 'http://127.0.0.1:9527',
  spawnBackend: async () => {}, waitForBackendReady: desktop.ready, startFailure: () => 'It stopped.', restartBackend: desktop.restartBackend, killBackend: vi.fn(),
}));

const pr: PullRequestDto = {
  id: 1, repo: 'owner/repo', number: 42, title: 'A monitored PR', author: 'someone', htmlUrl: '',
  createdAt: '2026-09-06T10:00:00Z', updatedAt: '2026-09-06T10:01:00Z', origin: 'OTHER',
  labels: [], labelColors: null, draft: false, viewedAt: null, reviewedAt: null, handledAction: null,
  requestedReviewers: [], ciStatus: 'FAILING', additions: 0, deletions: 0, commentCount: 0,
  state: 'open', mergeable: false, mergeableState: 'unstable', headPushedAt: null, headRef: 'branch', baseRef: null, changedFiles: null,
  monitoredAt: '2026-09-06T10:00:00Z', activityAt: '2026-09-06T10:01:00Z',
};
const prs = [pr, { ...pr, id: 2, number: 43 }];
const failure = 'The operation couldn’t be completed. (UNErrorDomain error 1.)';

beforeEach(async () => {
  vi.resetModules();
  // Each fresh main process wraps its own IPC registrations once.
  const { ipcMain } = await import('electron');
  Object.assign(ipcMain, { handle: (channel: string, handler: (event: unknown, ...args: unknown[]) => unknown) => { desktop.handlers.set(channel, handler); }, on: vi.fn() });
  vi.useFakeTimers();
  desktop.ready.mockReset().mockResolvedValue(true);
  desktop.startNotices.mockClear();
  desktop.restartBackend.mockClear();
  desktop.showWindow.mockClear();
  desktop.windows.length = 0;
  desktop.focusApp.mockClear();
  desktop.focusWindow.mockClear();
  desktop.restoreWindow.mockClear();
  desktop.notifications.length = 0;
  desktop.constructNotification.mockReset();
  desktop.show.mockReset();
  desktop.send.mockClear();
  desktop.openExternal.mockClear();
  desktop.userData = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-notifications-test-'));
  // A Mac whose work runs on itself, as every install from before the choice does.
  fs.writeFileSync(path.join(desktop.userData, 'work.json'), JSON.stringify({ where: 'mac' }));
  vi.stubGlobal('MAIN_WINDOW_VITE_DEV_SERVER_URL', 'http://127.0.0.1:5173');
  vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(url.endsWith('/prs/attention') ? prs : {}))));
  vi.spyOn(console, 'warn').mockImplementation(() => {});
});

afterEach(async () => {
  await desktop.listeners.get('before-quit')?.();
  vi.clearAllTimers();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  fs.rmSync(desktop.userData, { recursive: true, force: true });
});

async function start(): Promise<void> {
  await import('./main');
  await desktop.listeners.get('ready')?.();
  await vi.advanceTimersByTimeAsync(0);
}

function appEvent() {
  const sender = (desktop.windows.at(-1) as EventEmitter & { webContents: Electron.WebContents }).webContents;
  return { sender, senderFrame: sender.mainFrame };
}
const opening = () => desktop.handlers.get('opening:state')?.(appEvent()) as OpeningState;

it('opens the window at once and shows the work once the backend and its appearance are there', async () => {
  let ready!: (value: boolean) => void;
  desktop.ready.mockImplementationOnce(() => new Promise<boolean>(resolve => { ready = resolve; }));
  let appearance!: (value: Response) => void;
  vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>(resolve => { appearance = resolve; }));
  await import('./main');
  const startup = desktop.listeners.get('ready')?.();
  expect(desktop.windows).toHaveLength(1);
  // It comes up with its first frame.
  expect(desktop.showWindow).not.toHaveBeenCalled();
  desktop.windows[0].emit('ready-to-show');
  await vi.advanceTimersByTimeAsync(0);
  expect(desktop.showWindow).toHaveBeenCalledOnce();
  await desktop.listeners.get('activate')?.();
  expect(desktop.focusWindow).toHaveBeenCalledOnce();
  expect(desktop.windows).toHaveLength(1);
  expect(opening()).toMatchObject({ ready: false, failure: null });

  ready(true);
  await vi.advanceTimersByTimeAsync(0);
  expect(fetch).toHaveBeenCalledWith('http://127.0.0.1:9527/api/settings/app', expect.anything());
  expect(opening().ready).toBe(false);
  appearance(new Response(JSON.stringify({ theme: 'DARK' })));
  await startup;
  expect(opening()).toMatchObject({ ready: true, failure: null });
  expect(desktop.send).toHaveBeenCalledWith('opening:changed');
  // The next start's window opens in this theme, and knows an update by the version.
  expect(JSON.parse(fs.readFileSync(path.join(desktop.userData, 'last-start.json'), 'utf8'))).toEqual({ theme: 'DARK', version: 'test' });

  desktop.windows[0].emit('closed');
  await desktop.listeners.get('activate')?.();
  expect(desktop.windows).toHaveLength(2);
});

it('leaves a window closed during the start closed, until the Dock asks for it', async () => {
  let ready!: (value: boolean) => void;
  desktop.ready.mockImplementationOnce(() => new Promise<boolean>(resolve => { ready = resolve; }));
  await import('./main');
  const startup = desktop.listeners.get('ready')?.();
  await vi.advanceTimersByTimeAsync(0);
  desktop.windows[0].emit('closed');
  ready(true);
  await startup;
  expect(desktop.windows).toHaveLength(1);
  await desktop.listeners.get('activate')?.();
  expect(desktop.windows).toHaveLength(2);
});

it.each([false, true])('starts nothing after quitting during startup (backend ready: %s)', async backendReady => {
  let ready!: (value: boolean) => void;
  desktop.ready.mockImplementationOnce(() => new Promise<boolean>(resolve => { ready = resolve; }));
  await import('./main');
  const startup = desktop.listeners.get('ready')?.();
  await desktop.listeners.get('before-quit')?.();
  ready(backendReady);
  await startup;
  await desktop.listeners.get('activate')?.();
  expect(desktop.windows).toHaveLength(1);
  expect(opening().ready).toBe(false);
  expect(desktop.startNotices).not.toHaveBeenCalled();
  expect(vi.getTimerCount()).toBe(0);
});

it('takes ⌃Tab from a web page, with the keys that follow, and leaves the window its own', async () => {
  await import('./main');
  await desktop.listeners.get('ready')?.();
  const window = desktop.windows[0] as EventEmitter & { isFocused: () => boolean; webContents: EventEmitter & { focus: ReturnType<typeof vi.fn>; sendInputEvent: ReturnType<typeof vi.fn> } };
  window.isFocused = () => true;
  window.webContents.sendInputEvent = vi.fn();
  const created = desktop.listeners.get('web-contents-created') as unknown as (event: unknown, contents: EventEmitter) => void;
  const page = new EventEmitter();
  created({}, page);
  created({}, window.webContents);
  const press = (contents: EventEmitter, input: Partial<Electron.Input> = {}) => {
    const event = { preventDefault: vi.fn() };
    contents.emit('before-input-event', event, { type: 'keyDown', key: 'Tab', code: 'Tab', control: true, meta: false, alt: false, shift: false, isAutoRepeat: false, ...input });
    return event.preventDefault.mock.calls.length > 0;
  };
  desktop.send.mockClear();
  expect(press(page)).toBe(true);
  expect(window.webContents.sendInputEvent.mock.calls).toEqual([[{ type: 'keyDown', keyCode: 'Control', modifiers: ['control'] }]]);
  expect(window.webContents.focus).toHaveBeenCalledOnce();
  expect(desktop.send).toHaveBeenLastCalledWith('used-last:press', 1);
  expect(press(page, { shift: true })).toBe(true);
  expect(desktop.send).toHaveBeenLastCalledWith('used-last:press', -1);
  desktop.send.mockClear();
  // A held key repeats nothing, and the window's own page hears its own keys.
  expect(press(page, { isAutoRepeat: true })).toBe(true);
  expect(press(window.webContents)).toBe(false);
  expect(desktop.send).not.toHaveBeenCalled();
});

it('says why a start failed, and starts the backend again on Try again', async () => {
  desktop.ready.mockResolvedValueOnce(false);
  await start();
  expect(opening()).toMatchObject({ ready: false, failure: 'It stopped.' });
  expect(desktop.startNotices).not.toHaveBeenCalled();
  desktop.handlers.get('opening:try-again')?.(appEvent());
  expect(opening()).toMatchObject({ ready: false, failure: null });
  await vi.advanceTimersByTimeAsync(0);
  expect(desktop.restartBackend).toHaveBeenCalledOnce();
  expect(opening().ready).toBe(true);
  expect(desktop.startNotices).toHaveBeenCalledOnce();
  // Nothing of the failed start goes on asking.
  await vi.advanceTimersByTimeAsync(20_000);
  expect(desktop.ready).toHaveBeenCalledTimes(2);
});

it('starts background features once after a backend becomes ready beyond the startup deadline', async () => {
  desktop.ready.mockResolvedValueOnce(false).mockResolvedValueOnce(false).mockResolvedValue(true);
  const { IdeViews } = await import('./ideViews');
  const queries = vi.spyOn(IdeViews.prototype, 'startQueries').mockImplementation(() => {});
  await start();
  expect(desktop.windows).toHaveLength(1);
  expect(opening().failure).toBe('It stopped.');
  expect(desktop.startNotices).not.toHaveBeenCalled();
  expect(queries).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(5000);
  expect(desktop.startNotices).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(5000);
  expect(desktop.startNotices).toHaveBeenCalledOnce();
  expect(queries).toHaveBeenCalledOnce();
  expect(fetch).toHaveBeenCalledWith('http://127.0.0.1:9527/api/settings/sync/trigger', expect.objectContaining({ method: 'POST' }));
  expect(fetch).toHaveBeenCalledWith('http://127.0.0.1:9527/prs/attention', expect.anything());
  await vi.advanceTimersByTimeAsync(15_000);
  expect(desktop.startNotices).toHaveBeenCalledOnce();
  expect(queries).toHaveBeenCalledOnce();
  expect(desktop.ready).toHaveBeenCalledTimes(3);
});

it('does not restart background features if readiness returns during quit', async () => {
  desktop.ready.mockResolvedValueOnce(false);
  let ready: (value: boolean) => void = () => { throw new Error('Readiness check has not started'); };
  desktop.ready.mockImplementationOnce(() => new Promise<boolean>(resolve => { ready = resolve; }));
  const { IdeViews } = await import('./ideViews');
  const queries = vi.spyOn(IdeViews.prototype, 'startQueries').mockImplementation(() => {});
  await start();
  await vi.advanceTimersByTimeAsync(5000);
  await desktop.listeners.get('before-quit')?.();
  ready(true);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(desktop.startNotices).not.toHaveBeenCalled();
  expect(queries).not.toHaveBeenCalled();
  expect(desktop.ready).toHaveBeenCalledTimes(2);
});

it('reads task notices and ringing reminders, and opens the matching task, conversation or day', async () => {
  const task: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null, id: 'question', kind: 'QUESTION', taskId: 'task', workspaceId: 'workspace', turnId: 'turn', reviewId: null,
    repository: 'owner/repo', laneId: 'codex', title: 'A question', pullRequest: null, pullRequestTitle: null, changes: null, message: 'Please answer', occurredAt: '2026-10-12T00:00:00Z' };
  const conversation = { artifact: { id: 'conversation', workspaceId: 'workspace', title: 'Explain snapshots', working: false, updatedAt: '2026-10-12T00:00:00Z' },
    offers: [], pages: [], questions: [], pendingApprovals: [] };
  const ringing: ReminderDto = { id: 'r1', title: 'Reply on retry backoff', note: '', link: null, at: '2026-12-09T03:30:00Z', alarmMinutes: 0, repeat: 'NEVER',
    notifyMac: true, notifyPhone: true, snoozedUntil: null, doneAt: null };
  const fetcher = vi.fn(async (url: string) => new Response(JSON.stringify(url.endsWith('/agent/notices') ? [task]
    : url.endsWith('/artifacts/conversation') ? conversation : url.endsWith('/reminders/ringing') ? [ringing] : [])));
  vi.stubGlobal('fetch', fetcher);
  await start();
  fetcher.mockClear();
  const reminder = reminderNotice(ringing);
  expect(await desktop.readNotices()).toEqual([task, reminder]);
  expect(fetcher).toHaveBeenCalledTimes(2);
  expect(fetcher).toHaveBeenCalledWith('http://127.0.0.1:9527/agent/notices', expect.objectContaining({ headers: expect.any(Object) }));
  expect(fetcher).toHaveBeenCalledWith('http://127.0.0.1:9527/api/calendar/reminders/ringing', expect.objectContaining({ headers: expect.any(Object) }));
  fetcher.mockClear();
  await desktop.openNotice(reminder);
  expect(fetcher).not.toHaveBeenCalled();
  expect(desktop.send).toHaveBeenLastCalledWith('calendar:open-day', expect.stringMatching(/^2026-12-0[89]$/));
  await desktop.openNotice(task);
  expect(fetcher).toHaveBeenCalledWith('http://127.0.0.1:9527/agent/tasks/task?workspaceId=workspace', expect.objectContaining({ headers: expect.any(Object) }));
  expect(desktop.send).toHaveBeenCalledWith('notices:open-task', { taskId: 'task', workspaceId: 'workspace', turnId: 'turn', reviewId: null, workItemId: null, artifact: false });
  expect(desktop.openExternal).not.toHaveBeenCalled();
  await desktop.openNotice({ ...task, id: 'next', kind: 'NEXT_WORK', turnId: null, workItemId: 'work-2' });
  expect(desktop.send).toHaveBeenLastCalledWith('notices:open-task', { taskId: 'task', workspaceId: 'workspace', turnId: null, reviewId: null, workItemId: 'work-2', artifact: false });
  // A timed-out Artifacts question names its conversation, which must still exist.
  await desktop.openNotice({ ...task, id: 'artifact:question-1', taskId: 'conversation', turnId: null });
  expect(fetcher).toHaveBeenCalledWith('http://127.0.0.1:9527/api/workspaces/workspace/artifacts/conversation', expect.objectContaining({ headers: expect.any(Object) }));
  expect(desktop.send).toHaveBeenLastCalledWith('notices:open-task', { taskId: 'conversation', workspaceId: 'workspace', turnId: null, reviewId: null, workItemId: null, artifact: true });
});

it('keeps the held notices while the backend answers that nothing changed', async () => {
  const task: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null, id: 'question', kind: 'QUESTION', taskId: 'task', workspaceId: 'workspace', turnId: 'turn', reviewId: null,
    repository: 'owner/repo', laneId: 'codex', title: 'A question', pullRequest: null, pullRequestTitle: null, changes: null, message: 'Please answer', occurredAt: '2026-10-12T00:00:00Z' };
  const fetcher = vi.fn(async (url: string, init?: RequestInit) => url.endsWith('/reminders/ringing') ? new Response('[]')
    : new Headers(init?.headers).get('If-None-Match') === '"v1"' ? new Response(null, { status: 304 }) : new Response(JSON.stringify([task]), { headers: { ETag: '"v1"' } }));
  vi.stubGlobal('fetch', fetcher);
  await start();
  expect(await desktop.readNotices()).toEqual([task]);
  expect(await desktop.readNotices()).toEqual([task]);
  const read = fetcher.mock.calls.filter(([url]) => url.endsWith('/agent/notices')).at(-1);
  expect(new Headers(read?.[1]?.headers).get('If-None-Match')).toBe('"v1"');
});

it('opens completed reviews through their review route and checks their task and workspace', async () => {
  const review = reviewFixture();
  const notice: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null, id: 'review-finished', kind: 'TURN_FINISHED', taskId: review.task.id, workspaceId: review.workspaceId,
    turnId: 'turn', reviewId: review.id, repository: review.repo, laneId: 'codex', title: 'Review finished', pullRequest: 'owner/repo#42', pullRequestTitle: 'Improve recovery',
    changes: { update: false, commits: 2, files: 3, additions: 42, deletions: 12 }, message: 'Ready', occurredAt: '2026-10-12T00:00:00Z' };
  const fetcher = vi.fn(async () => new Response(JSON.stringify(review)));
  vi.stubGlobal('fetch', fetcher);
  await start();
  fetcher.mockClear(); desktop.send.mockClear();
  await desktop.openNotice(notice);
  expect(fetcher).toHaveBeenCalledTimes(1);
  expect(fetcher).toHaveBeenCalledWith(`http://127.0.0.1:9527/api/agent-review/${review.id}`, expect.objectContaining({ headers: expect.any(Object) }));
  expect(desktop.send).toHaveBeenCalledWith('notices:open-task', { taskId: review.task.id, workspaceId: review.workspaceId, turnId: 'turn', reviewId: review.id,
    workItemId: null, artifact: false });
  expect(desktop.openExternal).not.toHaveBeenCalled();
  desktop.send.mockClear();
  for (const mismatch of [{ id: 'other' }, { workspaceId: 'other' }, { task: { ...review.task, id: 'other' } }]) {
    fetcher.mockResolvedValueOnce(new Response(JSON.stringify({ ...review, ...mismatch })));
    await expect(desktop.openNotice(notice)).rejects.toThrow('no longer matches');
  }
  expect(desktop.send).not.toHaveBeenCalled();
});

it.each(['minimized', 'closed'])('opens the clicked PR once when the window was %s', async state => {
  const target = { ...pr, accountId: 12, workspaceId: 'workspace' };
  vi.mocked(fetch).mockImplementation(async url => new Response(JSON.stringify(String(url).endsWith('/prs/attention') ? [target] : {})));
  desktop.show.mockImplementation((notification: EventEmitter) => notification.emit('show'));
  await start();
  if (state === 'closed') desktop.windows[0].emit('closed');
  else Object.assign(desktop.windows[0], { isMinimized: () => true });
  desktop.showWindow.mockClear();
  desktop.notifications[0].emit('click');
  await vi.advanceTimersByTimeAsync(0);

  expect(desktop.windows).toHaveLength(state === 'closed' ? 2 : 1);
  expect(desktop.restoreWindow).toHaveBeenCalledTimes(state === 'minimized' ? 1 : 0);
  if (process.platform === 'darwin') expect(desktop.focusApp).toHaveBeenCalledWith({ steal: true });
  expect(desktop.showWindow).toHaveBeenCalled();
  expect(desktop.focusWindow).toHaveBeenCalled();
  expect(desktop.send).toHaveBeenCalledWith('prs:notification-open');
  const pending = () => desktop.handlers.get('prs:notification:pending')?.(appEvent());
  expect(pending()).toEqual({ repo: pr.repo, number: pr.number, workspaceId: 'workspace', accountId: 12 });
  expect(pending()).toBeNull();
});

it('keeps each delivered PR notification until it is clicked, dismissed or replaced by a newer update', async () => {
  let rows = prs;
  vi.mocked(fetch).mockImplementation(async url => new Response(JSON.stringify(String(url).endsWith('/prs/attention') ? rows : {})));
  await start();
  await vi.advanceTimersByTimeAsync(5000);
  expect(desktop.notifications).toHaveLength(2);
  const [first, second] = desktop.notifications;
  first.emit('show');
  second.emit('show');
  second.emit('close');

  rows = rows.map(row => ({ ...row, commentCount: 1 }));
  await vi.advanceTimersByTimeAsync(5000);
  expect(desktop.notifications).toHaveLength(4);
  const [, , newer, other] = desktop.notifications;
  newer.emit('show');
  other.emit('show');
  expect(first.close).toHaveBeenCalledOnce();
  expect(second.close).not.toHaveBeenCalled();
  first.emit('close');
  other.emit('click');

  rows = rows.map(row => ({ ...row, commentCount: 2 }));
  await vi.advanceTimersByTimeAsync(5000);
  for (const next of desktop.notifications.slice(4)) next.emit('show');
  expect(newer.close).toHaveBeenCalledOnce();
  expect(other.close).not.toHaveBeenCalled();
});

it.each(['failed event', 'show throws', 'constructor throws'])('pauses native delivery after %s while attention updates keep polling', async mode => {
  if (mode === 'show throws') desktop.show.mockImplementation(() => { throw new Error(failure); });
  if (mode === 'constructor throws') desktop.constructNotification.mockImplementation(() => { throw new Error(failure); });
  await start();
  if (mode === 'failed event') {
    expect(desktop.notifications).toHaveLength(2);
    for (const notification of desktop.notifications) notification.emit('failed', {}, failure);
  }
  const attempts = desktop.constructNotification.mock.calls.length;
  expect(attempts).toBe(mode === 'failed event' ? 2 : 1);
  desktop.send.mockClear();
  vi.mocked(fetch).mockClear();

  await vi.advanceTimersByTimeAsync(60_000);

  expect(desktop.constructNotification).toHaveBeenCalledTimes(attempts);
  expect(console.warn).toHaveBeenCalledTimes(1);
  expect(console.warn).toHaveBeenCalledWith(expect.stringContaining('paused until restart'), expect.anything());
  expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).endsWith('/prs/attention'))).toHaveLength(12);
  // Unchanged rows are not sent to the page again.
  expect(desktop.send.mock.calls.filter(([channel]) => channel === 'prs:attention-updated')).toHaveLength(0);
  expect(fs.existsSync(path.join(desktop.userData, 'pr-notifications.json'))).toBe(false);

  // A fresh app session retries undelivered activity and only persists a successful show.
  await desktop.listeners.get('before-quit')?.();
  vi.resetModules();
  desktop.constructNotification.mockReset();
  desktop.show.mockImplementation((notification: EventEmitter) => notification.emit('show'));
  await start();
  expect(desktop.constructNotification).toHaveBeenCalledTimes(2);
  const state = JSON.parse(fs.readFileSync(path.join(desktop.userData, 'pr-notifications.json'), 'utf8'));
  expect(Object.keys(state.delivered)).toHaveLength(2);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(desktop.constructNotification).toHaveBeenCalledTimes(2);
});

it('answers a page that already holds the polled list without its rows', async () => {
  // The backend knows one version at a time, and says so to anyone who names it.
  let version = 'v1';
  vi.mocked(fetch).mockImplementation(async (url, init) => {
    if (!String(url).endsWith('/prs/attention')) return new Response('{}');
    return new Headers(init?.headers).get('If-None-Match') === version ? new Response(null, { status: 304 })
      : new Response(JSON.stringify(prs), { headers: { ETag: version } });
  });
  await start();
  const read = (etag: string | null) => desktop.handlers.get('prs:attention')?.(appEvent(), etag);
  expect(desktop.send).toHaveBeenCalledWith('prs:attention-updated', expect.objectContaining({ ids: [1, 2], etag: 'v1' }));
  await expect(read(null)).resolves.toEqual({ etag: 'v1', prs });
  await expect(read('v0')).resolves.toEqual({ etag: 'v1', prs });
  await expect(read('v1')).resolves.toEqual({ etag: 'v1', prs: null });

  // A write that changed no row moves the version; the rows the page holds are still the current ones.
  version = 'v2';
  await vi.advanceTimersByTimeAsync(5_000);
  await expect(read('v1')).resolves.toEqual({ etag: 'v1', prs: null });
});
