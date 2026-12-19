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
import type { RunningTask } from '../agents/runningTaskModel';
import { zoomReference } from '../githubReference';
import { setPinned } from '../home/pinned';
import { prDetail } from '../pulls/fixtures/pullRequest';
import type { Bridge, InAppBrowserState, InAppBrowserTab } from '../types';
import { saveWorkListOpening } from '../workListOpening';
import { workspaceFixture } from '../workspaces/fixtures/workspace';
import { workspaceAgentTaskRoute } from '../workspaces/model';
import { assert, button, changeInput, element, settle, until, workRow } from './harness';
import '../index.css';

const cards = () => [...document.querySelectorAll<HTMLElement>('.zoom-card')];
const pages = () => cards().filter(card => card.classList.contains('is-page'));
const floating = () => cards().filter(card => !card.classList.contains('is-page'));
const recent = () => window.location.hash === '#/recent' && document.querySelector('.rc-page h1') !== null;
const escape = () => window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));

/** The work list opens pull requests and tasks as the page beside it, links still open cards, and Card brings back the card for the list too. */
export async function run(): Promise<{ name: string }[]> {
  window.localStorage.clear();
  const workspace = workspaceFixture();
  const preview = createPreviewBridge(workspace.id);
  const repo = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
  const titles: Record<number, string> = { 7: 'Cache parsed manifests between builds', 8: 'Retry slow mirror downloads', 9: 'Mirror downloads time out' };
  const detail = (number: number) => prDetail({ repo, number, title: titles[number], htmlUrl: `https://github.com/${repo}/pull/${number}` });
  const web: InAppBrowserTab = { id: 'docs', url: 'https://example.com/docs', title: 'Docs', name: null, favicon: null, pinned: false, canGoBack: false,
    canGoForward: false, loading: false, error: null, audible: false, muted: false, spaceId: 'default', type: 'plain', history: false, zoom: 1 };
  const browserState = (activeTabId: string | null) => ({ tabs: [web], activeTabId, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null });
  let browserChanged: (state: InAppBrowserState) => void = () => {};
  const taskId = preview.events[0].taskId;
  const running = (id: string, title: string, kind: RunningTask['kind'], pullRequestNumber: number | null): RunningTask => ({ id, targetId: id, title, kind, pullRequestNumber,
    workspaceId: workspace.id, repository: repo, status: 'RUNNING', startedAt: new Date().toISOString(), endedAt: null, expiresAt: null, branch: null, parentId: null,
    model: null, issueNumber: null, jiraKey: null, waiting: false });
  const stubs = {
    ...preview,
    listRunningTasks: async () => [running(taskId, 'Explain the overflow check', 'TASK', null), running('review-1', 'Check the retry limits', 'REVIEW', 12),
      running('pick-1', 'Backport the retry fix', 'CHERRY_PICK', null)],
    listHostingAccounts: async () => [],
    hasPat: async () => true,
    getSetupPreferences: async () => ({ step: 'COMPLETE' as const, assistantEnabled: false }),
    getInAppBrowserState: async () => ({ tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null }),
    onInAppBrowserState: (listener: (state: InAppBrowserState) => void) => { browserChanged = listener; return () => {}; },
    mountInAppBrowser: async () => {},
    setInAppBrowserBounds: async () => {},
    unmountInAppBrowser: async () => {},
    setInAppBrowserAppFocus: async () => {},
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    hideInAppBrowser: async () => browserChanged(browserState(null)),
    setPrAttentionHandled: async () => {},
    setPrAttentionPinned: async () => {},
    stopFindInPage: async () => {},
    listJiraConnections: async () => [],
    listJiraAttention: async () => [],
    listWorkspaces: async () => [workspace],
    getWorkspace: async () => workspace,
    fetchRecentChanges: async () => [],
    fetchRecent: async () => ({ day: null, rows: [], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 }),
    fetchAttentionPrs: async () => [],
    getUserProfile: async () => { throw new Error('No profile in this fixture'); },
    getWorkspaceHostingViewer: async () => null,
    fetchWorkspaceHostingAttention: async () => ({ login: null, pullRequests: [] }),
    fetchPrs: async () => ({ pullRequests: [], page: 0, pageSize: 50, totalPullRequests: 0, openPullRequests: 0, hasMore: false }),
    findStoredPullRequest: async () => null,
    findAgentReview: async () => null,
    findPullRequestTask: async () => null,
    listAgentReviews: async () => [],
    listLocalReviewComments: async () => [],
    fetchPullRequestDetailByRef: async (_repo: string, number: number) => detail(number),
    refreshPullRequestDetailByRef: async (_repo: string, number: number) => ({ full: true as const, detail: detail(number), status: null }),
    refreshAllPullRequestDetailByRef: async (_repo: string, number: number) => detail(number),
    fetchPrDiffFiles: async () => [],
    fetchPrDiffCommits: async () => [],
    recordRecentTouch: async () => {},
  };
  // Anything else the App asks for on the way: listeners subscribe to nothing, reads fail as an offline backend's would.
  window.bridge = new Proxy(stubs, {
    get: (target, key) => key in target ? target[key as keyof typeof target]
      : typeof key === 'string' && key.startsWith('on') ? () => () => {} : async () => { throw new Error(`No ${String(key)} in this fixture`); },
  }) as unknown as Bridge;
  for (const number of [7, 8]) {
    setPinned({ key: `${repo}#${number}`, title: titles[number], reference: `#${number}`, target: { kind: 'pull', repo, number, workspaceId: workspace.id } }, true);
  }
  setPinned({ key: `${repo}#9`, title: titles[9], reference: '#9', target: { kind: 'issue', repo, number: 9, workspaceId: workspace.id } }, true);
  window.location.hash = '#/recent';
  const { root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<App />));
  const pinnedRow = (number: number) => workRow(titles[number], element('section[aria-label="Pinned"]'));
  const openPin = (number: number) => pinnedRow(number).click();
  const shown = (number: number) => pages().length === 1 && pages()[0].closest(`[aria-label="${number === 9 ? 'Issue' : 'Pull request'} ${repo} #${number}"]`) !== null;
  const besideList = () => {
    const page = pages()[0].getBoundingClientRect();
    const list = element('.app-sidebar').getBoundingClientRect();
    assert(Math.abs(page.left - list.right) < 1 && page.top === 0 && page.right === window.innerWidth && page.bottom === window.innerHeight,
      `The page fills the space beside the list (${JSON.stringify(page)}, list ends at ${list.right})`);
    const row = pinnedRow(8).getBoundingClientRect();
    assert(!element('.app-shell').inert && element('.app-content').inert && document.querySelector('[aria-modal="true"]') === null
      && document.elementFromPoint(row.left + row.width / 2, row.top + row.height / 2)?.closest('.app-sidebar') !== null,
      'The work list stays usable while the page under it waits');
  };
  try {
    await until(recent, 'Recent did not open');

    openPin(7);
    await until(() => shown(7), 'A pinned pull request opens as the page beside the work list');
    besideList();
    assert(document.querySelector('.zoom-scrim') === null && document.querySelector('[aria-label="Enter full screen"]') === null,
      'A page has no backdrop and no full-screen toggle');
    assert(recent(), 'Opening a page leaves the route as it was');
    escape(); await settle();
    assert(shown(7), 'Escape leaves a page alone');

    openPin(9);
    await until(() => shown(9), 'A pinned issue opens as the page too');
    besideList();

    openPin(8);
    await until(() => shown(8), 'Another row replaces the page instead of stacking a second one');

    zoomReference({ kind: 'pull', repo, number: 7, workspaceId: workspace.id });
    await until(() => floating().length === 1 && document.querySelector('.zoom-scrim') !== null && shown(8), 'A link still opens a card over the page');
    assert(pages()[0].closest('[inert]') && !element('.app-sidebar').closest('[inert]'), 'The card only blocks the page underneath');
    escape();
    await until(() => floating().length === 0 && shown(8), 'Escape closes the card and keeps the page');

    zoomReference({ kind: 'pull', repo, number: 7, workspaceId: workspace.id });
    await until(() => document.querySelector('[aria-label="Enter full screen"]') !== null, 'The pull request can expand');
    element<HTMLButtonElement>('[aria-label="Enter full screen"]').click();
    await until(() => floating()[0]?.classList.contains('is-full'), 'The card expands');
    assert(pages()[0].closest('[inert]') !== null && element('.app-sidebar').closest('[inert]') === null,
      'Expanding keeps the previous page inactive and makes the list usable');
    openPin(9);
    await until(() => floating().length === 0 && shown(9), 'A work-list row replaces the expanded pull request');
    besideList();

    // A web page opened from a card covers the app but leaves the work list beside it, and that list stays usable.
    zoomReference({ kind: 'pull', repo, number: 7, workspaceId: workspace.id });
    await until(() => floating().length === 1, 'The card opens again');
    browserChanged(browserState(web.id));
    await until(() => document.querySelector('.inapp-browser') !== null, 'A web page opens over the card');
    const row = pinnedRow(8);
    const box = row.getBoundingClientRect();
    assert(row.closest('[inert]') === null && document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2)?.closest('.app-sidebar') !== null,
      'The work list beside a web page takes clicks and scrolling while a card is under the page');
    openPin(8);
    await until(() => document.querySelector('.inapp-browser') === null && floating().length === 0 && shown(8), 'A row picked there leaves the page and the card for its own');

    element<HTMLButtonElement>('.window-bar [aria-label="Back"]').click();
    await until(() => pages().length === 0 && recent(), 'Back returns to the page under it');

    // Tasks in Working open over the page as pull requests do, with the list still holding every workspace's work.
    for (const [title, label] of [['Explain the overflow check', 'Task'], ['Check the retry limits', 'Review'], ['Backport the retry fix', 'Cherry-pick']]) {
      workRow(title).click();
      await until(() => pages().length === 1 && pages()[0].ariaLabel === label, `${title} opens as the page beside the list`);
      besideList();
      assert(recent(), `${title} leaves the route as it was: ${window.location.hash}`);
      assert(workRow(title).ariaCurrent !== null, `${title} is marked while it shows`);
    }
    workRow('Explain the overflow check').click();
    await until(() => pages()[0]?.ariaLabel === 'Task' && pages()[0].querySelector('.agt-compose__input') !== null, 'The task is ready for its next turn');
    zoomReference({ kind: 'pull', repo, number: 7, workspaceId: workspace.id });
    await until(() => floating().length === 1, 'A card opens over the task');
    zoomReference({ kind: 'task', workspaceId: workspace.id, taskId });
    await until(() => floating().length === 0 && pages()[0]?.ariaLabel === 'Task', 'A link back to the task returns to its page instead of stacking a second copy');
    button('Close task', pages()[0]).click();
    await until(() => pages().length === 0 && recent(), 'Closing the task returns to the page under it');

    saveWorkListOpening('card');
    openPin(7);
    await until(() => floating().length === 1 && pages().length === 0 && document.querySelector('.zoom-scrim') !== null, 'With Card, the row opens a card');

    const card = floating()[0];
    const toggle = element<HTMLButtonElement>('.work-toggle');
    const reachable = (control: Element) => {
      const box = control.getBoundingClientRect();
      return control.contains(document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2));
    };
    const checkCard = (folded: boolean, right: number) => {
      const list = document.querySelector('.app-sidebar');
      assert((list === null) === folded && reachable(toggle) && toggle.ariaExpanded === String(!folded), 'The toggle tracks the list');
      const left = (list ?? element('.browser-rail')).getBoundingClientRect().right;
      const box = card.getBoundingClientRect();
      assert(box.left > left && box.right < right, 'The floating pull request stays inside the middle pane');
      for (const layer of [element('.zoom-scrim'), element('.pulls-page--overlay')]) {
        const bounds = layer.getBoundingClientRect();
        assert(Math.abs(bounds.left - left) <= 1 && Math.abs(bounds.right - right) <= 1, 'The backdrop and dialog stop at both dividers');
      }
      if (list) assert(reachable(button('Filter work (/)', list)), 'The list takes clicks alongside the card');
      const title = element('.tb-title', card);
      const titleText = element('span:first-child', title);
      assert(titleText.textContent === titles[7] && reachable(titleText), 'The Pull request tab shows the title in the top bar');
      assert(title.scrollWidth <= title.clientWidth + 1 && reachable(title), 'The pull request number and menu arrow fit');
      // Copy link lives in the title's ⋯ menu, and the title does not repeat the number the bar shows.
      assert(reachable(button('More', element('.pr-overview__actions', card))) && card.querySelector('.pr-title__number') === null,
        'The title\'s actions stay in reach without repeating the number');
      const views = element('.pull-detail__views', card);
      assert(views.getBoundingClientRect().top >= element('.pull-detail__bar', card).getBoundingClientRect().bottom, 'Views sit below the title actions');
      for (const label of ['Pull request', 'Changes', 'Summary', 'Code']) {
        const control = element(`[role="tab"][aria-label^="${label}"]`, views);
        assert(reachable(control) && control.textContent === label && control.clientHeight >= 32, label + ' is visible and in reach');
      }
      for (const label of ['Refresh pull request', 'Submit review', 'Enter full screen', 'Close pull request details']) {
        const control = button(label, card);
        assert(reachable(control) && (label === 'Submit review' || control.querySelector('svg')?.checkVisibility()), label + ' is in reach');
      }
    };
    await until(() => card.querySelector('[aria-label="Submit review"]') !== null, 'The pull request toolbar loads');
    checkCard(false, window.innerWidth);
    browserChanged(browserState(web.id));
    await until(() => document.querySelector('.inapp-browser') !== null, 'The web page opens');
    button('Show beside the app').click(); await settle();
    const edge = element('.inapp-browser-overlay.is-beside').getBoundingClientRect().left;
    checkCard(false, edge);
    toggle.click(); await settle();
    checkCard(true, edge);
    toggle.click(); await settle();
    checkCard(false, edge);
    const title = element<HTMLButtonElement>('button.tb-title', card);
    title.click(); await settle();
    assert(title.ariaExpanded === 'true' && reachable(element('.tb-menu [role="menuitem"]', card)), 'The title opens its menu');
    title.click(); await settle();
    assert(title.getAttribute('aria-expanded') === 'false', 'The title menu closes');
    button('Submit review', card).click();
    await until(() => document.querySelector('.pr-review-sheet') !== null, 'The review sheet opens');
    const sheet = element('.pr-review-sheet');
    const close = button('Close review dialog', sheet);
    assert(reachable(close) && sheet.getBoundingClientRect().right <= edge + 1, 'The docked browser leaves the review form and Close in reach');
    close.click(); await settle();
    assert(!sheet.isConnected, 'Close dismisses just the review form');
    checkCard(false, edge);
    button('Filter work (/)').click(); await settle();
    const input = element<HTMLInputElement>('[aria-label="Filter work"]');
    changeInput(input, 'mirror'); await settle();
    assert(document.activeElement === input && reachable(input) && card.isConnected, 'Filtering keeps the floating card open');
    button('Summary', card).click(); await settle();
    const summary = button('Summary', card);
    assert(summary.ariaSelected === 'true' && summary.tabIndex === 0, 'The selected view changes');
    summary.focus();
    summary.dispatchEvent(new KeyboardEvent('keydown', { key: 'Home', bubbles: true, cancelable: true }));
    await settle();
    const overview = element('[role="tab"][aria-label^="Pull request"]', card);
    assert(overview === document.activeElement && overview.ariaSelected === 'true' && summary.getAttribute('tabindex') === '-1', 'Home moves selection and focus to the first view');
    openPin(9);
    await until(() => !card.isConnected && floating().length === 1, 'Selecting an issue replaces the previous card');
    assert(reachable(input) && element('.inapp-browser-overlay').getBoundingClientRect().left === edge, 'The list and browser stay in place');
    // In its own workspace, a task belongs to the Tasks tab.
    window.location.hash = `#/workspaces/${workspace.id}`;
    await until(() => cards().length === 0 && document.querySelector('[aria-label="Workspace navigation"]') !== null, 'The workspace opens');
    changeInput(element<HTMLInputElement>('[aria-label="Filter work"]'), ''); await settle();
    workRow('Explain the overflow check').click();
    await until(() => window.location.hash === workspaceAgentTaskRoute(workspace.id, taskId) && cards().length === 0, 'Inside its workspace the task opens in Tasks');
    return [{ name: 'work-list rows open pull requests, issues and tasks as pages, or cards when chosen' }];
  }
  finally { dispose(); }
}
