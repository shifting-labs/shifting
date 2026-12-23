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
import { createFixtureRoot } from './reactFixture';
import App from '../App';
import { createPreviewBridge } from '../agents/fixtures/previewBridge';
import { refreshRunningTasks } from '../agents/RunningTasks';
import type { RunningTask } from '../agents/runningTaskModel';
import { setPinned } from '../home/pinned';
import type { Bridge, WindowState, WorkspaceDto } from '../types';
import { saveWorkListOpening } from '../workListOpening';
import { workspaceFixture } from '../workspaces/fixtures/workspace';
import { assert, until, element, settle, workRow } from './harness';
import '../css/base.css';

const taskLayer = () => document.querySelector<HTMLElement>('[role="dialog"][aria-label="Task"]');
const recent = () => window.location.hash === '#/recent' ? document.querySelector('.rc-page h1') : null;

export async function run(): Promise<{ name: string }[]> {
  window.localStorage.clear();
  saveWorkListOpening('card');
  const workspace = workspaceFixture();
  const preview = createPreviewBridge(workspace.id);
  const taskId = preview.events[0].taskId;
  const title = 'Use MemoryContext in FixedPageSource';
  const missingTitle = 'Unavailable saved task';
  const pendingWorkspace = Promise.withResolvers<WorkspaceDto>();
  const workspaceReads: string[] = [];
  let windowChanged: (state: WindowState) => void = () => {};
  let tasks: RunningTask[] = [];
  const bridge = {
    ...preview,
    listHostingAccounts: async () => [],
    hasPat: async () => true,
    getInAppBrowserState: async () => ({ tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null }),
    onInAppBrowserPull: () => () => {},
    onInAppBrowserState: () => () => {},
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    onWindowState: listener => { windowChanged = listener; return () => {}; },
    listRunningTasks: async () => tasks,
    hideInAppBrowser: async () => {},
    setPrAttentionHandled: async () => {},
    onPrAttentionUpdated: () => () => {},
    onPrNotificationOpen: () => () => {},
    onCompanionOpenTask: () => () => {},
    onFindResult: () => () => {},
    stopFindInPage: async () => {},
    listJiraConnections: async () => [],
    listJiraAttention: async () => [],
    listWorkspaces: async () => [],
    fetchRecentChanges: async () => [],
    fetchRecent: async () => ({ day: null, rows: [], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 }),
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    onPullRequestsSynced: () => () => {},
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => { throw new Error('No profile in this navigation fixture'); },
    fetchPrs: async () => ({ pullRequests: [], page: 0, pageSize: 50, totalPullRequests: 0, openPullRequests: 0, hasMore: false }),
    getWorkspace: async (id: string) => {
      workspaceReads.push(id);
      if (id === 'missing-workspace') throw new Error('The saved task workspace is unavailable');
      return pendingWorkspace.promise;
    },
    getAgentTask: async (id: string, workspaceId: string) => ({ ...await preview.getAgentTask(id, workspaceId), title }),
  } satisfies Partial<Bridge>;
  window.bridge = bridge as unknown as Bridge;
  setPinned({ key: `task:${taskId}`, title, target: { kind: 'task', taskId, workspaceId: workspace.id } }, true);
  setPinned({ key: 'task:missing-task', title: missingTitle, target: { kind: 'task', taskId: 'missing-task', workspaceId: 'missing-workspace' } }, true);
  window.location.hash = '#/recent';
  const { root, dispose: disposeRoot } = createFixtureRoot();
  flushSync(() => root.render(<App />));
  const openPin = (label: string): void => {
    workRow(label, element('section[aria-label="Pinned"]'), `Saved pin is visible: ${label}`).click();
  };
  const closeTask = (): void => {
    const close = taskLayer()?.querySelector<HTMLButtonElement>('[aria-label="Close task"]');
    assert(close !== null && close !== undefined, 'The task dialog can close');
    close.click();
  };
  const assertOrigin = (): void => {
    assert(window.location.hash === '#/recent' && recent() !== null, 'Opening a pinned task retains Recent instead of navigating to Workspaces');
    assert(document.querySelector('.rc-page h1')?.textContent === 'Recent', 'The original page remains mounted');
  };
  // While its workspace loads the dialog has only a way out; then the task brings its own header.
  const assertHeader = (loaded: boolean) => {
    const header = element<HTMLElement>(loaded ? '.task-bar' : '.agt-screen-head', taskLayer() ?? document);
    const close = element<HTMLButtonElement>('[aria-label="Close task"]', header).getBoundingClientRect();
    assert(close.width > 0 && close.right <= header.getBoundingClientRect().right, 'Loading, loaded and failed task dialogs keep Close in their header');
  };
  try {
    await until(() => recent() !== null, 'Recent navigation did not settle');
    openPin(title);
    await until(() => taskLayer()?.querySelector('[role="status"]')?.textContent === 'Loading…', 'The saved task opens a loading dialog');
    assertHeader(false);
    assertOrigin();
    assert(workspaceReads.join() === workspace.id, 'The pin resolves its saved workspace');
    assert(!preview.commands.some(command => command.name === 'getAgentTask'), 'The task waits for its workspace');

    pendingWorkspace.resolve(workspace);
    await until(() => taskLayer()?.querySelector('.task-bar__title')?.textContent === title, 'The saved task title appears in its dialog');
    assertHeader(true);
    const taskReads = preview.commands.filter(command => command.name === 'getAgentTask');
    assert(taskReads.length > 0 && taskReads.every(command => JSON.stringify(command.args) === JSON.stringify([taskId, workspace.id])),
      'The task screen loads exactly the saved task and workspace IDs');
    assertOrigin();
    const running: RunningTask = { id: taskId, targetId: taskId, title, workspaceId: workspace.id, repository: 'owner/repo', kind: 'TASK', status: 'RUNNING',
      startedAt: new Date(Date.now() - 60_000).toISOString(), endedAt: null, expiresAt: null,
      pullRequestNumber: null, branch: null, parentId: null, model: null, issueNumber: null, jiraKey: null, waiting: false };
    tasks = [running];
    refreshRunningTasks();
    const mark = () => document.querySelector(`section[aria-label="Pinned"] [data-id="task:${taskId}"] > .slate-witem-row > .slate-witem-main > .slate-wstatus`);
    await until(() => mark()?.getAttribute('data-status') === 'running', 'The pinned task shows it is running');
    const turned = mark()?.getAnimations({ subtree: true }).map(each => each.effect instanceof KeyframeEffect && each.effect.target instanceof HTMLElement);
    assert(turned?.join() === 'true', 'A running mark turns a box around its icon: turning an svg itself redraws the whole page every frame');
    const loops = () => document.getAnimations().filter(each => each.effect?.getComputedTiming().iterations === Infinity).map(each => each.playState);
    const focus = (focused: boolean) => flushSync(() => windowChanged({ fullScreen: false, focused }));
    assert(loops().length > 1 && loops().every(state => state === 'running'), 'Running work moves in the window in front');
    focus(false);
    assert(loops().every(state => state === 'paused'), 'Running work holds still while another app is in front');
    const late = element<HTMLElement>('.browser-workspace').appendChild(document.createElement('span'));
    late.className = 'slate-spin';
    assert(loops().includes('running'), 'A spinner that appears behind another app starts to turn');
    await until(() => loops().every(state => state === 'paused'), 'A spinner that appears behind another app is held too');
    late.remove();
    focus(true);
    assert(loops().every(state => state === 'running'), 'Coming back sets running work going again');
    focus(false);
    tasks = [{ ...running, status: 'COMPLETED', endedAt: new Date().toISOString() }];
    refreshRunningTasks();
    await until(() => mark()?.getAttribute('data-status') !== 'running', 'The pinned result did not arrive');
    await settle();
    assert(mark()?.getAttribute('data-status') === 'unseen', 'A result stays unread while the window is in the background');
    windowChanged({ fullScreen: false, focused: true });
    await until(() => mark()?.hasAttribute('data-status') === false, 'Focusing the visible task card should take the dot away');
    closeTask();
    await until(() => taskLayer() === null, 'Closing the task returns to the original page');
    assertOrigin();

    openPin(missingTitle);
    await until(() => taskLayer()?.querySelector('[role="alert"]')?.textContent === 'The saved task workspace is unavailable',
      'An unavailable workspace displays its error in the task dialog');
    assertHeader(false);
    const error = taskLayer()?.querySelector<HTMLElement>('[role="alert"]');
    assert(error !== null && error !== undefined && error.getBoundingClientRect().height > 0, 'The workspace error is visible');
    assert(workspaceReads.join() === `${workspace.id},missing-workspace`, 'The second saved pin resolves its own workspace');
    assert(!preview.commands.some(command => command.name === 'getAgentTask' && command.args[0] === 'missing-task'), 'A workspace error does not load another task');
    assertOrigin();
    closeTask();
    await until(() => taskLayer() === null, 'The failed task dialog can close');
    assertOrigin();
    return [{ name: 'saved task pins load and report errors over the original page' }];
  }
  finally { disposeRoot(); }
}
