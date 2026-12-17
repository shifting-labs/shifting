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
import type { AppNavigationTarget } from '../appNavigation';
import { createPreviewBridge } from '../agents/fixtures/previewBridge';
import { zoomReference } from '../githubReference';
import { prDetail } from '../pulls/fixtures/pullRequest';
import { JIRA_CHANGED, type JiraConnection } from '../jira/contracts';
import type { Bridge, InAppBrowserState, PullRequestRoute, WorkspaceDto } from '../types';
import { assert, settle, until, element, changeInput } from './harness';
import '../index.css';

const connected: JiraConnection = {
  id: 'connection', authType: 'api_token', tokenEmail: 'alex@example.com', state: 'connected',
  account: { accountId: 'alex', displayName: 'Alex Chen', email: 'alex@example.com' },
  sites: [{ id: 'site', name: 'Engineering', url: 'https://example.atlassian.net' }],
  authorizationUrl: null, pairingCode: null, error: null, duplicateOf: null,
};

const jiraButton = () => document.querySelector<HTMLButtonElement>('#browser-rail [aria-label="Jira"]');
const workspace: WorkspaceDto = {
  id: 'workspace', name: 'Example', hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, selectedRepositoryId: 1, selectedOwner: 'example', selectedRepo: 'app',
  monitoredRepositoryId: 1, monitoredOwner: 'example', monitoredRepo: 'app', topology: 'DIRECT', defaultBranch: 'main',
  upstreamRepositoryId: null, upstreamOwner: null, upstreamRepo: null, upstreamDefaultBranch: null,
  localRepositoryPath: '/fixture/app', lastCodeSyncAt: null, lastMetadataSyncAt: null, displayOrder: 0,
};

export async function run(): Promise<{ name: string }[]> {
  let connections = [connected];
  let navigate: (target: AppNavigationTarget) => void = () => {};
  let notificationOpens: Parameters<Bridge['onPrNotificationOpen']>[0] = () => {};
  let browserChanged: (state: InAppBrowserState) => void = () => {};
  let browser: InAppBrowserState = { tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null };
  const docs = { id: 'docs', url: 'https://example.com/docs', title: 'Docs', name: null, favicon: null, pinned: false,
    canGoBack: false, canGoForward: false, loading: false, error: null, audible: false, muted: false, spaceId: 'default', type: 'plain' as const, history: false, zoom: 1 };
  let browserHidden = 0;
  let deferBrowserHide = false;
  let finishStartup: (connected: boolean) => void = () => {};
  const startup = new Promise<boolean>(resolve => { finishStartup = resolve; });
  const pullReads: number[] = [];
  const readPull = async (repo: string, number: number, route?: PullRequestRoute) => {
    assert(typeof route === 'object', 'A notification preview must retain its hosting account');
    pullReads.push(route.accountId);
    return prDetail({ id: route.accountId, repo, number, title: `Account ${route.accountId} request`, viewerCanWrite: false });
  };
  const bridge = {
    ...createPreviewBridge('workspace'),
    listHostingAccounts: async () => [],
    hasPat: () => startup,
    onAppNavigation: callback => { navigate = callback; return () => { navigate = () => {}; }; },
    getInAppBrowserState: async () => browser,
    getRecentWebPages: async () => [],
    newInAppBrowserPage: async (spaceId = 'default') => {
      const tab = { ...docs, id: 'new', url: '', title: 'New page', spaceId };
      browser = { ...browser, tabs: [...browser.tabs, tab], activeTabId: tab.id };
      browserChanged(browser);
    },
    onInAppBrowserPull: () => () => {},
    onInAppBrowserState: callback => { browserChanged = callback; return () => { browserChanged = () => {}; }; },
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    onWindowState: () => () => {},
    hideInAppBrowser: async () => {
      browserHidden++;
      if (!deferBrowserHide) { browser = { ...browser, activeTabId: null }; browserChanged(browser); }
    },
    mountInAppBrowser: async () => {},
    setInAppBrowserBounds: async () => {},
    unmountInAppBrowser: async () => {},
    onInAppBrowserFind: () => () => {}, onInAppBrowserFill: () => () => {}, onInAppBrowserBookmark: () => () => {}, setInAppBrowserAppFocus: async () => {}, onInAppBrowserAsk: () => () => {}, onInAppBrowserAttach: () => () => {}, getWebDownloads: async () => [], onWebDownloads: () => () => {},
    setPrAttentionHandled: async () => {},
    onPrAttentionUpdated: () => () => {},
    onPrNotificationOpen: callback => { notificationOpens = callback; return () => { notificationOpens = () => {}; }; },
    onCompanionOpenTask: () => () => {},
    onFindResult: () => () => {},
    stopFindInPage: async () => {},
    listJiraConnections: async () => connections,
    listJiraAttention: async () => [],
    listWorkspaces: async () => [],
    listRetiredWorkspaces: async () => [],
    getWorkspace: async () => workspace,
    getWorkspaceSettings: async () => { throw new Error('No workspace settings in this navigation fixture'); },
    getAppVersion: async () => ({ version: '0.0.0' }),
    getAppPreferences: async () => ({ taskRetentionDays: 14, recentRetentionDays: 14, prWarmCount: 10 as const, autoMergeDelayMinutes: 0, focusWindowDays: 2, theme: 'SYSTEM' as const }),
    listCherryPickExecutions: async () => [],
    fetchRecentChanges: async () => [],
    // One row in the work list, opening a page this fixture already serves.
    fetchRecent: async () => ({ day: null, rows: [{ id: 'c1', type: 'COMMIT', itemKey: 'commit:c1', number: null, title: 'Tidy manifest writer', repo: 'acme/lakehouse',
      workspaceId: 'workspace', mine: true, touchedAt: new Date().toISOString(), actedAt: new Date().toISOString(), reason: 'READ', reasonLabel: 'Read', htmlUrl: null, subtitle: null, snippet: null,
      textId: null, pullRequest: null }], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 }),
    fetchAttentionPrs: async () => [],
    onPullRequestsSynced: () => () => {},
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: await window.bridge.fetchAttentionPrs?.().catch(() => []) ?? [] }),
    getUserProfile: async () => { throw new Error('No profile in this navigation fixture'); },
    fetchPrs: async () => ({ pullRequests: [], page: 0, pageSize: 50, totalPullRequests: 0, openPullRequests: 0, hasMore: false }),
    fetchPullRequestDetailByRef: readPull,
    refreshPullRequestDetailByRef: async (repo, number, _checks, _opened, route) => ({ full: true, detail: await readPull(repo, number, route), status: null }),
    findAgentReview: async () => null, findPullRequestTask: async () => null, listLocalReviewComments: async () => [],
    fetchPrDiffFiles: async () => [], fetchPrDiffCommits: async () => [],
  } satisfies Partial<Bridge>;
  window.bridge = bridge as unknown as Bridge;
  window.history.replaceState({ fixture: true }, '', '#/recent');
  const { root, dispose: disposeRoot } = createFixtureRoot();
  flushSync(() => root.render(<App />));
  try {
    navigate('home');
    await settle();
    assert(window.location.hash === '#/recent', 'Native navigation waits until onboarding and startup are complete');
    finishStartup(true);
    await until(() => jiraButton() !== null && window.location.hash === '#/recent' && document.querySelector('.app-sidebar__history') !== null,
      'Jira navigation did not settle');
    const back = () => element<HTMLButtonElement>('.window-bar [aria-label="Back"]', document, `Back button is present at ${window.location.hash}`);
    const forward = () => element<HTMLButtonElement>('.window-bar [aria-label="Forward"]', document, `Forward button is present at ${window.location.hash}`);
    const at = (hash: string, canGoBack: boolean, canGoForward: boolean) => until(() =>
      window.location.hash === hash && back().disabled === !canGoBack && forward().disabled === !canGoForward,
    `History controls did not update for ${hash}`);
    await at('#/recent', false, false);
    assert(window.location.protocol === 'file:', 'Native history works in the packaged renderer scheme');
    assert(JSON.stringify(window.history.state) === '{"fixture":true}', 'App startup preserves history state without a navigation stamp');
    window.location.hash = '#/workspaces';
    await at('#/workspaces', true, false);
    window.location.hash = '#/recent';
    await at('#/recent', true, false);
    back().click();
    await at('#/workspaces', true, true);
    forward().click();
    await at('#/recent', true, false);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: '[', metaKey: true }));
    await at('#/workspaces', true, true);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ']', metaKey: true }));
    await at('#/recent', true, false);
    back().click();
    await at('#/workspaces', true, true);
    window.location.hash = '#/pulls';
    await at('#/pulls', true, false);
    window.history.replaceState({ fixture: 'replaced' }, '', '#/recent');
    await at('#/recent', true, false);
    back().click();
    await at('#/workspaces', true, true);
    forward().click();
    await at('#/recent', true, false);

    const places = [...document.querySelectorAll('[aria-label="Places"] button')].map(button => button.getAttribute('aria-label'));
    assert(JSON.stringify(places) === JSON.stringify(['Home', 'Workspaces', 'Recent', 'Pull requests', 'Work items', 'Circles', 'Calendar', 'Jira']), 'The places keep their order, Jira last');
    element<HTMLButtonElement>('[aria-label="Show names"]').click();
    await settle();
    const label = jiraButton()?.querySelector('.app-sidebar__label');
    assert(label !== null && label !== undefined && getComputedStyle(label).display !== 'none'
      && label.getBoundingClientRect().right <= (jiraButton()?.getBoundingClientRect().right ?? 0), 'The Jira label fits the popped-out column');
    element<HTMLButtonElement>('[aria-label="Hide names"]').click();
    await settle();

    const change = async (next: JiraConnection[], event = JIRA_CHANGED) => {
      connections = next;
      window.dispatchEvent(new Event(event));
      await settle();
    };
    await change([]);
    assert(jiraButton() === null, 'Removing the last connection hides Jira');
    await change([{ ...connected, state: 'pending' }]);
    assert(jiraButton() === null, 'Pending connections do not expose Jira');
    await change([{ ...connected, sites: [] }]);
    assert(jiraButton() === null, 'A connection without a site does not expose Jira');
    await change([connected]);
    assert(jiraButton() !== null, 'Connecting a site exposes Jira immediately');
    await change([], 'focus');
    assert(jiraButton() === null, 'Window focus reloads connection visibility');
    await change([connected]);

    const icon = jiraButton()?.querySelector('svg');
    const column = document.querySelector('#browser-rail');
    assert(icon !== null && icon !== undefined && column !== null, 'Folded, Jira keeps its icon');
    const columnBounds = column.getBoundingClientRect();
    assert(getComputedStyle(icon).fill === 'none', 'The Jira icon stays an outline');
    assert([...column.querySelectorAll('.app-sidebar__label')].every(part => getComputedStyle(part).display === 'none'), 'The folded column shows no names');
    for (const control of column.querySelectorAll<HTMLElement>('[aria-label="Places"] button')) {
      const box = control.getBoundingClientRect();
      assert(box.height === 34 && box.left >= columnBounds.left && box.right <= columnBounds.right, `${control.ariaLabel} is an icon button inside the folded column`);
      const bounds = control.querySelector('svg')?.getBoundingClientRect();
      assert(bounds?.width === 18 && bounds.height === 18 && bounds.left === box.left + (box.width - bounds.width) / 2
        && bounds.top === box.top + (box.height - bounds.height) / 2, `${control.ariaLabel} uses a centered 18px icon`);
    }

    const go = async (target: AppNavigationTarget, hash = `#/${target}`) => {
      navigate(target);
      await until(() => window.location.hash === hash, `Native navigation did not reach ${hash}`);
      await settle();
    };
    // ⌘1–⌘9 open the places by where they sit in the column.
    for (const [place, page, label] of [[1, 'home', 'Home'], [2, 'workspaces', 'Workspaces'], [6, 'teams', 'Circles'], [4, 'pulls', 'Pull requests']] as const) {
      await go(place, `#/${page}`);
      const item = element<HTMLButtonElement>(`#browser-rail [aria-label="${label}"]`);
      assert(item.getAttribute('aria-current') === 'page', `${label} is selected after ⌘${place}`);
      assert(item.title === `${label} (⌘${place})`, `${label} exposes its shortcut in the folded column`);
    }
    await go('shortcuts', '#/settings/app/shortcuts');
    assert(document.querySelector('.setw-page h1')?.textContent === 'Keyboard shortcuts', 'Help opens the shortcut reference in Settings');
    for (const folded of [true, false]) {
      element<HTMLButtonElement>('.window-bar .work-toggle').click();
      await settle();
      const title = element('.setw-page h1').getBoundingClientRect();
      const nav = forward().getBoundingClientRect();
      assert((document.querySelector('.app-sidebar') === null) === folded, `The settings list should be ${folded ? 'hidden' : 'visible'}`);
      assert(title.left >= nav.right + 12 && Math.abs(title.top + title.height / 2 - nav.top - nav.height / 2) <= 1,
        `Settings stays beside the window controls: title ${JSON.stringify(title)}, Forward ${JSON.stringify(nav)}`);
    }
    const search = element<HTMLInputElement>('[aria-label="Search account and settings"]');
    search.focus();
    navigate(3);
    await until(() => window.location.hash === '#/recent', 'Native navigation also works while an input is focused');
    await settle();
    await go('settings', '#/settings');
    assert(document.querySelector('.setw-page h1')?.textContent === 'Keyboard shortcuts', 'Settings reopens the last section outside a workspace');
    assert(document.querySelector('#browser-rail') === null && document.querySelector('[aria-label="Search account and settings"]') !== null,
      'Settings takes the whole left side: its own nav, and no column of places');
    await go(3, '#/recent');
    navigate('work-list');
    await until(() => document.querySelector('.app-sidebar') === null, 'The work list hides');
    await go('settings', '#/settings');
    assert(document.querySelector('[aria-label="Search account and settings"]') !== null, 'Settings shows its nav even while the work list is hidden');
    await go(3, '#/recent');
    assert(document.querySelector('.app-sidebar') === null && document.querySelector('#browser-rail') !== null,
      'Leaving Settings brings the column back and keeps the work list hidden');
    navigate('work-list');
    await until(() => document.querySelector('.app-sidebar') !== null, 'The work list comes back');

    const dialog = document.createElement('dialog');
    document.body.append(dialog);
    dialog.showModal();
    navigate('home');
    navigate('new-page');
    await settle();
    assert(window.location.hash === '#/recent' && dialog.open && browser.activeTabId === null, 'Native navigation cannot dismiss or cover a modal form');
    dialog.close();
    dialog.remove();
    const customModal = document.createElement('section');
    customModal.setAttribute('aria-modal', 'true');
    customModal.textContent = 'Review draft';
    document.body.append(customModal);
    navigate('home');
    await settle();
    assert(window.location.hash === '#/recent', 'Native navigation also protects custom modal review forms');
    customModal.hidden = true;
    await go('home');
    customModal.remove();

    const referenceLayer = document.createElement('section');
    referenceLayer.setAttribute('aria-modal', 'true');
    referenceLayer.setAttribute('data-navigation-layer', '');
    referenceLayer.textContent = 'Pull request details';
    document.body.append(referenceLayer);
    await go(3, '#/recent');
    const reviewForm = document.createElement('section');
    reviewForm.setAttribute('aria-modal', 'true');
    reviewForm.textContent = 'Unfinished review';
    referenceLayer.append(reviewForm);
    navigate('home');
    await settle();
    assert(window.location.hash === '#/recent', 'A modal form inside a reference layer still blocks navigation');
    reviewForm.remove();
    await go('home');
    referenceLayer.remove();

    await go(3, '#/recent');
    navigate('new-page');
    await until(() => document.activeElement?.getAttribute('aria-label') === 'Web address', '⌘T opens a new page and focuses the address bar');
    assert(window.location.hash === '#/recent' && browser.tabs.length === 1, 'The new page keeps the current app route');
    await go('work');
    assert(document.querySelector('[aria-label="All my work"]') !== null && document.querySelector('.inapp-browser') === null
      && browser.tabs[0]?.id === 'new', '⌘M shows All my work and keeps the new page open');

    await go(3, '#/recent');
    browser = { ...browser, tabs: [docs], activeTabId: docs.id };
    browserChanged(browser);
    await until(() => document.querySelector('.inapp-browser') !== null, 'The browser appears over the app');
    const overlay = element<HTMLElement>('.inapp-browser-overlay').getBoundingClientRect();
    const workList = element<HTMLElement>('.app-sidebar').getBoundingClientRect();
    assert(Math.abs(overlay.left - workList.right) <= 1, 'The page opens beside the work list, not over it');
    assert(element<HTMLElement>('.app-sidebar').closest('[inert]') === null && element<HTMLElement>('.app-content').inert, 'The work list stays in reach while the page covers the app');
    const shown = browserHidden;
    element<HTMLButtonElement>('.app-sidebar [aria-label="Tidy manifest writer"]').click();
    await settle();
    assert(browserHidden > shown, 'Picking something in the work list brings the app back');
    await until(() => window.location.hash === '#/workspaces/workspace/commits', 'The row opens its page');
    window.location.hash = '#/recent';
    await until(() => window.location.hash === '#/recent', 'Recent opens again');
    browser = { ...browser, activeTabId: 'docs' };
    browserChanged(browser);
    await until(() => document.querySelector('.inapp-browser') !== null, 'The browser shows again');
    const hiddenBefore = browserHidden;
    await go(3, '#/recent');
    await until(() => document.querySelector('.inapp-browser') === null, 'Navigating to the current app page hides the browser');
    assert(browserHidden > hiddenBefore && browser.tabs.length === 1, 'Leaving the native browser preserves its tab');

    window.location.hash = '#/workspaces/workspace/commits';
    await until(() => document.querySelector('[aria-label="Workspace navigation"]') !== null, 'The workspace opens before Settings');
    navigate('settings');
    await until(() => window.location.hash === '#/settings/workspace/workspace/repository', 'Native Settings selects the current workspace');
    await settle();
    window.location.hash = '#/workspaces/workspace/commits';
    await until(() => document.querySelector('[aria-label="Workspace navigation"]') !== null, 'The workspace reopens');
    element<HTMLButtonElement>('#browser-rail .account-button').click();
    const settingsItem = () => [...document.querySelectorAll<HTMLButtonElement>('.account-menu:popover-open .account-menu__item')]
      .find(item => item.textContent?.startsWith('Settings'));
    await until(() => settingsItem() !== undefined, 'Your photo opens your menu, with Settings in it');
    settingsItem()?.click();
    await until(() => window.location.hash === '#/settings/workspace/workspace/repository', 'Your menu and native Settings share the workspace destination');

    await go(3, '#/recent');
    await go('new-task', '#/workspaces');
    await go(3, '#/recent');
    navigate('switch-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') !== null, 'Outside a workspace, Switch task opens every workspace\'s tasks');
    assert(window.location.hash === '#/recent', 'The all-workspace switcher stays on the current page');
    navigate('switch-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') === null, 'Repeating Switch task closes the all-workspace switcher');
    window.location.hash = '#/workspaces/workspace/commits';
    await until(() => document.querySelector('[aria-label="Workspace navigation"]') !== null, 'Task shortcuts have a current workspace');
    navigate('new-task');
    await until(() => window.location.hash === '#/workspaces/workspace/tasks'
      && document.activeElement?.getAttribute('aria-label') === 'Describe a task', 'New task opens and focuses the workspace composer');
    let draft = element<HTMLTextAreaElement>('[aria-label="Describe a task"]');
    changeInput(draft, 'Keep this unfinished task request');
    await settle();
    draft.blur();
    navigate('new-task');
    await until(() => document.activeElement === draft, 'Repeating New task focuses the existing composer');
    assert(draft.value === 'Keep this unfinished task request', 'Repeating New task preserves the draft');
    assert(!bridge.commands.some(command => command.name === 'createAgentTask'), 'Opening the composer does not start an agent');

    element<HTMLButtonElement>('[data-task-list="archived"]').click();
    await until(() => document.querySelector('[aria-label="Describe a task"]') === null, 'Archived hides the composer');
    navigate('new-task');
    await until(() => document.querySelector('[data-task-list="active"]')?.getAttribute('aria-selected') === 'true'
      && document.activeElement?.getAttribute('aria-label') === 'Describe a task', 'New task selects Active and focuses the composer');
    draft = element<HTMLTextAreaElement>('[aria-label="Describe a task"]');
    assert(draft.value === 'Keep this unfinished task request', 'Returning from Archived preserves the unsent draft');

    const taskDialog = document.createElement('dialog');
    document.body.append(taskDialog);
    taskDialog.showModal();
    navigate('new-task');
    navigate('switch-task');
    await settle();
    assert(taskDialog.open && document.querySelector('[aria-label="All tasks"]') === null && document.activeElement !== draft,
      'Task commands leave an active modal and its focus in place');
    taskDialog.close();
    taskDialog.remove();
    const readBeforeSwitch = bridge.commands.filter(command => command.name === 'listAgentTasks').length;
    navigate('switch-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') !== null, 'Switch task opens the existing task overview');
    await until(() => bridge.commands.filter(command => command.name === 'listAgentTasks').length > readBeforeSwitch,
      'Switch task reads the current workspace tasks');
    assert(bridge.commands.filter(command => command.name === 'listAgentTasks').at(-1)?.args[0] === workspace.id,
      'The switcher stays within the current workspace');
    assert(!bridge.commands.some(command => command.name === 'createAgentTask'), 'The switcher starts no task');
    navigate('switch-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') === null, 'Repeating Switch task closes its overview');
    assert(draft.value === 'Keep this unfinished task request', 'Opening and closing the switcher keeps the composer draft');
    await go(3, '#/recent');
    zoomReference({ kind: 'task', workspaceId: workspace.id, taskId: 'task-from-recent' });
    await until(() => document.querySelector('[aria-label="Task"][data-navigation-layer]') !== null,
      'A task detail layer opens over a global page');
    navigate('switch-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') !== null, 'Switch task uses the visible task layer workspace');
    assert(bridge.commands.filter(command => command.name === 'listAgentTasks').at(-1)?.args[0] === workspace.id,
      'Switching from a task layer keeps that task workspace');
    await until(() => document.querySelector('.agt-overview .agt-card__open') !== null, 'The switcher lists an existing task');
    element<HTMLButtonElement>('.agt-overview .agt-card__open').click();
    await until(() => window.location.hash === `#/workspaces/workspace/tasks/agent/${bridge.events[0].taskId}`
      && document.querySelector('[aria-label="All tasks"]') === null, 'Selecting a switcher card opens that workspace task');

    window.location.hash = '#/workspaces/workspace';
    await until(() => document.querySelector('.agt-home [aria-label="Describe a task"]') !== null, 'Workspace Home has its own composer');
    const homeDraft = element<HTMLTextAreaElement>('.agt-home [aria-label="Describe a task"]');
    changeInput(homeDraft, 'Keep the Home draft');
    await settle();
    element<HTMLButtonElement>('.agt-open-tasks__head .agt-link').click();
    await until(() => document.querySelector('[aria-label="All tasks"]') !== null, 'Home opens its local overview');
    navigate('new-task');
    await until(() => document.querySelector('[aria-label="All tasks"]') === null && document.activeElement === homeDraft,
      'New task closes the Home overview and focuses the same composer');
    assert(window.location.hash === '#/workspaces/workspace' && homeDraft.value === 'Keep the Home draft',
      'New task keeps Home mounted with its unsent draft');

    await go(3, '#/recent');
    const reference = { repo: 'team/project', number: 7 };
    const pullLayers = () => [...document.querySelectorAll<HTMLElement>('[aria-label="Pull request team/project #7"]')];
    notificationOpens({ ...reference, accountId: 11 });
    await until(() => pullLayers()[0]?.textContent?.includes('Account 11 request') === true, 'First account preview did not load');
    notificationOpens({ ...reference, accountId: 22 });
    await until(() => pullLayers().length === 2 && pullLayers()[1]?.textContent?.includes('Account 22 request') === true,
      'Matching repository paths on different accounts must open their own previews');
    const firstLayer = pullLayers()[0];
    notificationOpens({ ...reference, accountId: 11 });
    await settle();
    assert(pullLayers().length === 2 && pullLayers()[1] === firstLayer, 'Reopening the same account preserves its existing preview');
    assert(pullReads.includes(11) && pullReads.includes(22), 'Both previews must read through their own account routes');
    window.location.hash = '#/workspaces/workspace';
    await until(() => document.querySelector('.agt-home [aria-label="Describe a task"]') !== null, 'Workspace Home returns after account previews');

    deferBrowserHide = true;
    browser = { ...browser, activeTabId: 'docs' };
    browserChanged(browser);
    await until(() => document.querySelector('.inapp-browser') !== null, 'The browser covers Home before switching tasks');
    navigate('switch-task');
    await settle();
    assert(document.querySelector('[aria-label="All tasks"]') === null, 'The switcher waits for the native browser to hide');
    browser = { ...browser, activeTabId: null };
    browserChanged(browser);
    await until(() => document.activeElement?.matches('.agt-overview .agt-card__open') === true,
      'The switcher focuses a task after the browser releases the app');
    assert(!bridge.commands.some(command => command.name === 'createAgentTask'), 'Task shortcuts never sent either draft');
    return [{ name: 'connected-site navigation loads, updates and fits the collapsed sidebar' },
      { name: 'native navigation reaches app pages, protects modal forms and preserves browser tabs and workspace context' },
      { name: 'task shortcuts focus an unsent draft and open the current workspace switcher' },
      { name: 'notification previews keep matching pull requests from separate hosting accounts distinct' }];
  }
  finally { disposeRoot(); }
}
