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
import { zoomReference } from '../githubReference';
import { setPinned } from '../home/pinned';
import { prDetail } from '../pulls/fixtures/pullRequest';
import type { Bridge } from '../types';
import { saveWorkListOpening } from '../workListOpening';
import { workspaceFixture } from '../workspaces/fixtures/workspace';
import { assert, element, settle, until } from './harness';
import '../index.css';

const cards = () => [...document.querySelectorAll<HTMLElement>('.zoom-card')];
const pages = () => cards().filter(card => card.classList.contains('is-page'));
const floating = () => cards().filter(card => !card.classList.contains('is-page'));
const recent = () => window.location.hash === '#/recent' && document.querySelector('.rc-page h1') !== null;
const escape = () => window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));

/** The work list opens pull requests as the page beside it, links still open cards, and Card brings back the card for the list too. */
export async function run(): Promise<{ name: string }[]> {
  window.localStorage.clear();
  const workspace = workspaceFixture();
  const preview = createPreviewBridge(workspace.id);
  const repo = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
  const titles: Record<number, string> = { 7: 'Cache parsed manifests between builds', 8: 'Retry slow mirror downloads', 9: 'Mirror downloads time out' };
  const detail = (number: number) => prDetail({ repo, number, title: titles[number], htmlUrl: `https://github.com/${repo}/pull/${number}` });
  const stubs = {
    ...preview,
    listHostingAccounts: async () => [],
    hasPat: async () => true,
    getSetupPreferences: async () => ({ step: 'COMPLETE' as const, assistantEnabled: false }),
    getInAppBrowserState: async () => ({ tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null }),
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    hideInAppBrowser: async () => {},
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
  const openPin = (number: number) => element<HTMLButtonElement>(`[aria-label="Pinned navigation"] button[aria-label="${titles[number]}"]`).click();
  const shown = (number: number) => pages().length === 1 && pages()[0].closest(`[aria-label="${number === 9 ? 'Issue' : 'Pull request'} ${repo} #${number}"]`) !== null;
  const besideList = () => {
    const page = pages()[0].getBoundingClientRect();
    const list = element('.app-sidebar').getBoundingClientRect();
    assert(Math.abs(page.left - list.right) < 1 && page.top === 0 && page.right === window.innerWidth && page.bottom === window.innerHeight,
      `The page fills the space beside the list (${JSON.stringify(page)}, list ends at ${list.right})`);
    const row = element(`[aria-label="Pinned navigation"] button[aria-label="${titles[8]}"]`).getBoundingClientRect();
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
    assert(element('.app-shell').inert, 'The card covers the work list as before');
    escape();
    await until(() => floating().length === 0 && shown(8), 'Escape closes the card and keeps the page');

    element<HTMLButtonElement>('.window-bar [aria-label="Back"]').click();
    await until(() => pages().length === 0 && recent(), 'Back returns to the page under it');

    saveWorkListOpening('card');
    openPin(7);
    await until(() => floating().length === 1 && pages().length === 0 && document.querySelector('.zoom-scrim') !== null, 'With Card, the row opens a card');
    return [{ name: 'work-list rows open pull requests and issues as pages, or cards when chosen' }];
  }
  finally { dispose(); }
}
