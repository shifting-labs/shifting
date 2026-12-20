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
import { zoomReference } from '../githubReference';
import { AGENDA_CHANGED } from '../home/useTodayAgenda';
import { saveHandled } from '../home/attention';
import type { WorkItemDto, UnifiedWorkItem } from '../workitems/contracts';
import { createPreviewBridge, PREVIEW_CATALOG } from '../agents/fixtures/previewBridge';
import { jiraRoute, type JiraConnection, type JiraIssueDetail } from '../jira/contracts';
import { jiraDetail, jiraIssue } from '../jira/fixtures/jira';
import { reviewDraftFixture } from '../pulls/agent-review/fixtures/review';
import { pr, prDetail } from '../pulls/fixtures/pullRequest';
import { isoDay } from '../recent/model';
import { workspaceFixture } from '../workspaces/fixtures/workspace';
import type { Bridge, InAppBrowserState, RepositoryIssueSnapshotDto, WorkspaceDto } from '../types';
import { assert, button, changeInput, element, settle, until, runScenarios } from './harness';
import '../index.css';

const connection: JiraConnection = {
  id: 'connection', authType: 'api_token', tokenEmail: 'alex@example.com', state: 'connected',
  account: { accountId: 'alex', displayName: 'Alex Chen', email: 'alex@example.com' },
  sites: [{ id: 'site', name: 'Engineering', url: 'https://example.atlassian.net' }],
  authorizationUrl: null, pairingCode: null, error: null, duplicateOf: null,
};
const ticket = { ...jiraIssue, body: 'Same failure as https://github.com/owner/repository/issues/25702 after the upgrade.' };
const issue: RepositoryIssueSnapshotDto['issues'][number] = {
  id: 925702, epicId: 'ISSUE:github.com:925702', number: 25702, title: 'Not an Avro data file', body: `Tracked in ${jiraIssue.url}`, author: 'alice', authorAvatarUrl: '',
  htmlUrl: 'https://github.com/owner/repository/issues/25702', labels: [], assignees: [], commentCount: 0,
  createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
};
const repository = { owner: 'owner', repo: 'repository' };

/** The element a pointer would hit at the middle of `element`, top layer included. */
function onTop(element: Element | null): boolean {
  if (element === null) return false;
  const box = element.getBoundingClientRect();
  return element.contains(document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2));
}

const middle = (rect: DOMRect) => (rect.top + rect.bottom) / 2;

const opened: string[] = [];
const lookups: string[] = [];
const posted: string[] = [];
let toggleAssistant: () => void = () => {};

/** The Jira page's own ticket sits in the page; a ticket opened from a link or a row is a layer beside it. */
const ticketLayer = () => [...document.querySelectorAll<HTMLDialogElement>('dialog.jira-detail')].find(dialog => dialog.closest('.app-shell') === null) ?? null;

function installBridge(overrides: Partial<Bridge> = {}) {
  opened.length = 0; lookups.length = 0; posted.length = 0;
  let browser: InAppBrowserState = { tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null };
  let showBrowser: (state: InAppBrowserState) => void = () => {};
  const setBrowser = (next: InAppBrowserState) => { browser = next; showBrowser(next); };
  const detail = (): JiraIssueDetail => {
    const saved = jiraDetail(ticket);
    return { ...saved, comments: [...saved.comments, ...posted.map((body, index) => ({ ...saved.comments[0], id: `posted-${index}`, body }))] };
  };
  const bridge = {
    ...createPreviewBridge('workspace'),
    // The app re-checks its agents once at startup; a failed re-check would leave it with none.
    refreshModelSettings: async () => PREVIEW_CATALOG,
    listHostingAccounts: async () => [],
    hasPat: async () => true,
    getInAppBrowserState: async () => browser,
    onInAppBrowserPull: () => () => {},
    onInAppBrowserState: (listener: (state: InAppBrowserState) => void) => { showBrowser = listener; return () => {}; },
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    onWindowState: () => () => {},
    onAssistantToggle: (listener: () => void) => { toggleAssistant = listener; return () => { toggleAssistant = () => {}; }; },
    openInAppBrowser: async (url: string) => {
      opened.push(url);
      setBrowser({ tabs: [{ id: 'jira', url, title: 'ENG-1007', canGoBack: false, canGoForward: false, loading: false, pinned: false, name: null, favicon: null, error: null, audible: false, muted: false, spaceId: 'default', type: 'plain', history: false, zoom: 1 }], spaces: [{ id: 'default', name: 'Work' }], linksSpace: null, activeTabId: 'jira' });
    },
    hideInAppBrowser: async () => setBrowser({ ...browser, activeTabId: null }),
    mountInAppBrowser: async () => {},
    setInAppBrowserBounds: async () => {},
    unmountInAppBrowser: async () => {},
    setPrAttentionHandled: async () => {},
    onPrAttentionUpdated: () => () => {},
    onPrNotificationOpen: () => () => {},
    onCompanionOpenTask: () => () => {},
    onFindResult: () => () => {},
    onInAppBrowserFind: () => () => {}, onInAppBrowserFill: () => () => {}, onInAppBrowserBookmark: () => () => {}, setInAppBrowserAppFocus: async () => {}, onInAppBrowserAsk: () => () => {}, onInAppBrowserAttach: () => () => {}, getWebDownloads: async () => [], onWebDownloads: () => () => {},
    stopFindInPage: async () => {},
    listJiraConnections: async () => [connection],
    refreshJiraIssueByKey: async (_connection: string, _cloud: string, key: string) => {
      lookups.push(key);
      return ticket;
    },
    // Home: the first ready render shows it before the route is applied, and the Home scenario reads its rows.
    listJiraAttention: async () => [ticket],
    fetchAttentionPrs: async () => [],
    onPullRequestsSynced: () => () => {},
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: await window.bridge.fetchAttentionPrs?.().catch(() => []) ?? [] }),
    getUserProfile: async () => { throw new Error('No profile in this fixture'); },
    fetchPrs: async () => ({ pullRequests: [], page: 0, pageSize: 50, totalPullRequests: 0, openPullRequests: 0, hasMore: false }),
    listJiraBoards: async () => [{ id: 828, name: 'Connectors', type: 'scrum' }],
    listJiraSprints: async () => [{ id: 11, name: 'Connector reliability', state: 'active', startDate: null, endDate: null }],
    listJiraIssues: async () => ({ issues: [ticket], fetchedAt: ticket.updatedAt, error: null, nextPageToken: null }),
    recordJiraRecentTouch: async () => {},
    getJiraIssue: async () => detail(),
    commentJiraIssue: async (_location: unknown, body: string) => {
      posted.push(body);
      return detail();
    },
    listWorkspaces: async () => [{ id: 'workspace', name: 'Repository', hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, monitoredOwner: 'owner', monitoredRepo: 'repository' } as WorkspaceDto],
    fetchWorkspaceIssueAttention: async () => ({ etag: null, snapshot: null }),
    fetchWorkspaceIssue: async () => issue,
    fetchWorkspaceIssues: async () => ({ repositoryId: 40, repository, issues: [issue], page: 0, pageSize: 50, totalIssues: 1, hasMore: false, syncedAt: null }),
    getWorkspaceMetadata: async () => ({ repositoryId: 40, repository, contributors: [], labels: [], topics: [], contributorsSyncedAt: null, labelsTopicsSyncedAt: null }),
    fetchWorkspaceIssueDetail: async () => ({ repositoryId: 40, issueNumber: issue.number, timeline: [], currentType: null, availableTypes: [], refreshedAt: issue.updatedAt, standing: null }),
    recordRecentTouch: async () => {},
    ...overrides,
  } satisfies Partial<Bridge>;
  window.bridge = bridge as unknown as Bridge;
}

async function withApp(hash: string, scenario: () => Promise<void>, bridge: Partial<Bridge> = {}): Promise<void> {
  window.localStorage.clear();
  saveHandled({});
  installBridge(bridge);
  window.location.hash = hash;
  const { root, dispose: disposeRoot } = createFixtureRoot();
  flushSync(() => root.render(<App />));
  try { await scenario(); }
  finally { disposeRoot(); await settle(); }
}

async function workItemFilters(state: string, compact: boolean): Promise<void> {
  assert(element('.wi-tabs').getBoundingClientRect().right <= element('.wi-sync').getBoundingClientRect().left,
    `${state}: all sources fit before Sync`);
  const filters = element('.wi-filters');
  const oneRow = () => assert(filters.scrollHeight <= 56 && filters.scrollWidth <= filters.clientWidth + 1,
    `${state}: work item filters wrap or overflow (${filters.scrollWidth}×${filters.scrollHeight} in ${filters.clientWidth}px)`);
  oneRow();
  assert(onTop(element('.wi-search', filters)) && onTop(element('[aria-label="State"]', filters)), `${state}: search and state stay visible`);
  if (compact) {
    const open = button('Filters', filters);
    assert(onTop(open), `${state}: Filters stays in reach`);
    open.click();
    await settle();
    const trigger = open.getBoundingClientRect();
    const popup = element(':popover-open', filters).getBoundingClientRect();
    assert(popup.top >= trigger.bottom && Math.abs(popup.right - trigger.right) <= 1, `${state}: Filters opens below its button`);
  }
  assert(onTop(element('[aria-label="Epic"]', filters)), `${state}: Epic is in reach`);
  const kind = element<HTMLSelectElement>('select[aria-label="Kind"]', filters);
  kind.selectedIndex = 1;
  kind.dispatchEvent(new Event('change', { bubbles: true }));
  await settle();
  oneRow();
  filters.querySelector<HTMLElement>(':popover-open')?.hidePopover();
  await settle();
  const clear = button('Clear filters', element('.wi-list'));
  assert(onTop(clear), `${state}: the empty result offers Clear filters`);
  clear.click();
  await settle();
  assert(kind.value === '' && document.activeElement === element('.wi-search input', filters),
    `${state}: clearing filters resets Kind and refocuses search`);
  oneRow();
}

async function pageHeaders(): Promise<void> {
  const detail = prDetail({});
  const today = isoDay(new Date());
  await withApp('#/work-items', async () => {
    await until(() => document.querySelector('.wi-head h1') !== null, 'Work items opens');
    const toggle = () => element<HTMLButtonElement>('.window-bar .work-toggle');
    const origin = toggle().getBoundingClientRect();
    const font = getComputedStyle(element('.wi-head h1')).font;
    const pages = [
      ['work-items', '.wi-head h1', '.wi-tabs [role="tab"]', '.wi-sync', '.wi-new button'],
      ['home', '.home-top .upfront__tab'],
      ['work', '.home-top .mw-filters .atn-head__label'],
      ['assistant', '.assistant-page__head .assistant-zoom__mark', '.assistant-page__title'],
      ['calendar', '.cal-top h1', '.cal-seg [role="tab"]', '.cal-step'],
      ['jira', '.jira-header h1', '.jira-tabs button', '[aria-label="Refresh tickets"]'],
      ['recent', '.rc-head h1'],
      ['workspaces', '.ws-head h1'],
      ['pulls', '.pulls-toolbar [role="tab"]', '[aria-label="Sync pull requests"]', '[aria-label="Toggle pull request details"]', '.work-head__tools [aria-label="More"]'],
    ];
    const browserEdge = () => element('.inapp-browser-overlay.is-beside').getBoundingClientRect().left;
    const check = async ([page, selector, ...actions]: string[], edge?: number) => {
      window.location.hash = `#/${page}`;
      const beside = edge !== undefined;
      await until(() => [selector, ...actions].every(item => document.querySelector(item)?.checkVisibility()), `${page} opens`);
      for (const action of ['open', 'fold', 'unfold']) {
        if (action !== 'open') toggle().click();
        await settle();
        // A pull request's header rests the Ask bar as its mark over 300 ms (assistant.css); what's checked is where it comes to rest.
        await Promise.all(document.getAnimations().filter(animation => animation instanceof CSSTransition).map(animation => animation.finished.catch(() => undefined)));
        const state = `${page}${beside ? ' beside browser' : ''}, ${action}`;
        const folded = action === 'fold';
        if (beside) assert(browserEdge() === edge, `${state}: the browser edge moved from ${edge} to ${browserEdge()}`);
        assert((document.querySelector('.app-sidebar') === null) === folded, `${state}: the toggle changes the work list`);
        const box = toggle().getBoundingClientRect();
        assert(box.x === origin.x && box.y === origin.y && onTop(toggle()), `${state}: the toggle stays in reach at the same spot`);
        const first = element(selector);
        const gap = first.getBoundingClientRect().left - element('.window-bar [aria-label="Forward"]').getBoundingClientRect().right;
        assert(folded ? Math.abs(gap - 12) <= 1 : gap >= 12, `${state}: gap after Forward is ${gap}px`);
        if (first.matches('h1')) assert(getComputedStyle(first).font === font, `${state}: title font differs from Work items`);
        if (page === 'work-items') await workItemFilters(state, beside && !folded);
        if (page === 'calendar') {
          const date = element('.cal-title');
          assert(onTop(date) && date.scrollWidth <= date.clientWidth + 1, `${state}: date needs ${date.scrollWidth}px, got ${date.clientWidth}px`);
        }
        const right = beside ? [element('.inapp-browser__back-to-app'), button('Show over the app'), button('Close page')] : [element('.ask-bar')];
        for (const control of [first, ...actions.map(item => element(item)), ...right]) {
          const name = control.ariaLabel || control.className || control.tagName;
          const center = middle(control.getBoundingClientRect());
          assert(onTop(control), `${state}: ${name} must be visible and unobstructed`);
          assert(Math.abs(center - middle(box)) <= 1, `${state}: ${name} center is ${center}, expected ${middle(box)}`);
        }
      }
    };
    for (const page of pages) await check(page);
    await window.bridge.openInAppBrowser('https://example.com/');
    await until(() => document.querySelector('.inapp-browser') !== null, 'The browser opens');
    button('Show beside the app').click();
    await until(() => document.querySelector('.browser-workspace.is-beside') !== null, 'The browser moves beside the app');
    const edge = browserEdge();
    for (const page of pages) await check(page, edge);
  }, {
    listWorkspaces: async () => [workspaceFixture(), workspaceFixture({
      id: 'other', hostingServer: { provider: 'GITLAB', webBaseUrl: 'https://gitlab.example.com', apiBaseUrl: 'https://gitlab.example.com/api/v4' },
    })],
    listRetiredWorkspaces: async () => [], listCherryPickExecutions: async () => [],
    listEveryWorkItem: async () => [],
    listEveryIssue: async () => ({ issues: [], page: 0, totalIssues: 123456, hasMore: false, syncedAt: issue.updatedAt }),
    fetchRecentChanges: async () => [],
    fetchRecent: async () => ({ day: null, rows: [], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 }),
    listRunningTasks: async () => [],
    listAssistantConversations: async () => [],
    getCalendarDays: async () => ({ today, days: [] }),
    getCalendarSources: async () => ({ work: true, reminders: true, accounts: [] }),
    getCalendarMeetings: async () => ({ meetings: [], problems: [] }),
    getGoogleStatus: async () => ({ connector: { state: 'READY', step: 0, failure: null }, accounts: [], signIn: null }),
    getReminders: async () => [], getWeeklyReportMarks: async () => [], listCalendarConversations: async () => [],
    getAgendaToday: async () => ({ day: today, generatedAt: new Date().toISOString(), items: [], calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {} }),
    fetchPrs: async () => ({ pullRequests: [pr({})], page: 0, pageSize: 50, totalPullRequests: 1, openPullRequests: 1, hasMore: false }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true, detail, status: null }),
    refreshAllPullRequestDetailByRef: async () => detail,
    captureInAppPage: async () => null,
    listLocalReviewComments: async () => [], listAgentReviews: async () => [],
    getReviewDraft: async () => reviewDraftFixture({ repo: detail.repo, number: detail.number, version: 0 }),
  });
}

async function expandedIssueBesideWorkList(): Promise<void> {
  await withApp('#/home', async () => {
    await until(() => document.querySelector('.browser-workspace.is-full-screen') !== null, 'The window is full screen');
    const toggle = element<HTMLButtonElement>('.window-bar .work-toggle');
    toggle.click();
    await until(() => document.querySelector('.app-sidebar') === null, 'The work list folds');
    zoomReference({ kind: 'issue', repo: 'owner/repository', number: issue.number, workspaceId: 'workspace' });
    await until(() => document.querySelector('.issues-detail.zoom-card h1') !== null, 'The issue opens');
    const card = element('.issues-detail.zoom-card');
    button('Enter full screen', card).click();
    await until(() => card.classList.contains('is-full'), 'The issue expands');

    const check = (folded: boolean, right: number) => {
      const list = document.querySelector('.app-sidebar');
      assert((list === null) === folded && onTop(toggle), 'The work-list toggle stays reachable and changes the list');
      const left = (list ?? element('.browser-rail')).getBoundingClientRect().right;
      const dialog = card.closest('[role="dialog"]');
      assert(dialog && dialog.ariaModal !== 'true', 'The expanded issue shares the window with navigation');
      for (const pane of [card, dialog]) {
        const box = pane.getBoundingClientRect();
        assert(Math.abs(box.left - left) <= 1 && Math.abs(box.right - right) <= 1,
          'The expanded issue and its hit area must fit between navigation and the right edge');
      }
      assert(onTop(element('h1', card)) && onTop(button('Exit full screen', card)), 'The issue title and controls stay in reach');
      if (list) assert(onTop(element('[aria-label="Filter work (/)"]', list)), 'The visible work list accepts input');
      assert(element('.app-content').closest('[inert]') !== null, 'The page under the issue waits');
    };
    await until(() => onTop(button('Exit full screen', card)), 'The Assistant rests as its mark, clear of the card\'s controls');
    check(true, window.innerWidth);
    toggle.click(); await settle();
    check(false, window.innerWidth);

    await window.bridge.openInAppBrowser(issue.htmlUrl);
    await until(() => document.querySelector('.inapp-browser') !== null, 'The browser opens');
    button('Show beside the app').click();
    await until(() => document.querySelector('.inapp-browser-overlay.is-beside') !== null, 'The browser docks');
    const edge = element('.inapp-browser-overlay').getBoundingClientRect().left;
    check(false, edge);
    toggle.click(); await settle();
    check(true, edge);
    toggle.click(); await settle();
    check(false, edge);
    button('Exit full screen', card).click(); await settle();
    assert(onTop(element('[aria-label="Filter work (/)"]')) && onTop(card) && onTop(button('Enter full screen', card)),
      'Restoring the floating card keeps the list and card controls usable');
  }, { getWindowState: async () => ({ fullScreen: true, focused: true }) });
}

async function pageBesideTheApp(): Promise<void> {
  await withApp('#/home', async () => {
    await until(() => document.querySelector('main.app-content') !== null, 'The app shows');
    await window.bridge.openInAppBrowser('https://jira.example.com/browse/ENG-1007');
    await until(() => document.querySelector('.inapp-browser') !== null, 'A page opens over the app');
    const app = () => element<HTMLElement>('main.app-content');
    assert(app().inert, 'Over the app, the app waits behind the page');
    // Full size beside the folded column, the page's toolbar, a window drag area, runs under the window row. Electron takes drag areas
    // in page order, so one after a button that covers it turns the button's clicks into window drags.
    if (document.querySelector('.browser-workspace.is-banded') === null) element<HTMLButtonElement>('.work-toggle').click();
    element<HTMLButtonElement>('.inapp-browser__size').click();
    await until(() => document.querySelector('.browser-workspace.is-banded .inapp-browser-overlay:not(.is-zoomed)') !== null, 'The page fills the app');
    for (const control of element('.window-bar').querySelectorAll('button')) {
      const box = control.getBoundingClientRect();
      const drags = [...document.querySelectorAll('*')].filter(other => (control.compareDocumentPosition(other) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0
        && getComputedStyle(other).getPropertyValue('-webkit-app-region') === 'drag' && (({ left, right, top, bottom }) =>
          left < box.right && right > box.left && top < box.bottom && bottom > box.top)(other.getBoundingClientRect()));
      assert(drags.length === 0, `${control.getAttribute('aria-label')} takes clicks, not a later drag area: ${drags.map(other => other.className).join()}`);
    }
    const toolbar = element('.inapp-browser__toolbar');
    const line = toolbar.getBoundingClientRect().bottom - parseFloat(getComputedStyle(toolbar).borderBottomWidth);
    const edge = element('.browser-rail').getBoundingClientRect().top;
    assert(Math.abs(line - edge) < 0.1 && Math.abs(middle(element('.inapp-browser__back-to-app').getBoundingClientRect())
      - middle(element('.window-bar [aria-label="Back"]').getBoundingClientRect())) <= 1,
      `The page's toolbar is the row's height, so its line meets the column's edge and its buttons line up: line at ${line}, edge at ${edge}`);
    if (button('Show beside the app').disabled) element<HTMLButtonElement>('.work-toggle').click();
    await until(() => !button('Show beside the app').disabled, 'With the work list folded, both sides fit');
    button('Show beside the app').click();
    await until(() => document.querySelector('.browser-workspace.is-beside') !== null, 'The page moves beside the app');
    const page = () => element('.inapp-browser-overlay').getBoundingClientRect();
    const sides = `app ${JSON.stringify(app().getBoundingClientRect())}, page ${JSON.stringify(page())}, window ${window.innerWidth}`;
    assert(!app().inert && app().getBoundingClientRect().right <= page().left + 1 && Math.round(page().right) === window.innerWidth,
      `The app is live on the left and the page on the right: ${sides}`);
    assert(page().width >= 480 && app().getBoundingClientRect().width >= 560, `Both sides keep their minimums: ${sides}`);
    assert(window.localStorage.getItem('shifting.browser.beside') === '1', 'The choice is remembered');
    assert(document.querySelector('.inapp-browser__size') === null, 'The zoom view has no place beside the app');
    const before = Math.round(page().width);
    element('[aria-label="Resize the page beside the app"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }));
    await until(() => Math.round(page().width) === before + 10, 'The edge widens the page');
    zoomReference({ kind: 'issue', repo: 'owner/repository', number: issue.number, workspaceId: 'workspace' });
    const card = () => document.querySelector<HTMLElement>('.issues-detail.zoom-card');
    await until(() => card() !== null, 'An issue opens as a layer');
    await settle();
    assert(document.querySelector('.browser-workspace.is-beside .inapp-browser') !== null, 'The page stays open beside the layer');
    assert(Math.round(card()?.getBoundingClientRect().right ?? 0) <= Math.round(page().left) + 1,
      `The layer ends where the page starts: layer ${JSON.stringify(card()?.getBoundingClientRect())}, page ${JSON.stringify(page())}`);
    button('Show over the app').click();
    await until(() => document.querySelector('.browser-workspace.is-beside') === null && app().inert, 'The page goes back over the app');
  });
}

async function ticketLinksOverThePage(): Promise<void> {
  // Each way back from a layer or a web page asks Today, Lately and Growth to read again.
  let returns = 0;
  const returned = () => { returns += 1; };
  const count = () => returns;
  window.addEventListener(AGENDA_CHANGED, returned);
  try { await withApp(jiraRoute({ connectionId: 'connection', cloudId: 'site', issueId: ticket.id }), async () => {
    const zoomCard = () => document.querySelector('.issues-detail.zoom-card');
    await until(() => document.querySelector('dialog.jira-detail .md-reference') !== null, 'The ticket opened with its GitHub reference');
    const ticketDialog = document.querySelector<HTMLDialogElement>('dialog.jira-detail');
    assert(ticketDialog !== null && ticketDialog.matches(':modal') && onTop(ticketDialog), 'The ticket starts as the top layer');

    ticketDialog.querySelector<HTMLAnchorElement>('.md-reference')?.click();
    await until(() => zoomCard()?.querySelector('h1')?.textContent?.includes('Not an Avro data file') ?? false, 'The issue zoomed from the ticket');
    assert(onTop(zoomCard()), 'An issue opened from a ticket is drawn above that ticket');
    assert(document.querySelector('dialog:modal') === null, 'The ticket no longer blocks the issue above it');
    assert(document.querySelector('dialog.jira-detail') === ticketDialog, 'The ticket waits under the issue');

    zoomCard()?.querySelector<HTMLAnchorElement>(`a[href="${jiraIssue.url}"]`)?.click();
    await until(() => ticketLayer()?.matches(':modal') ?? false, 'The Jira link opened the ticket natively');
    assert(lookups.join() === 'ENG-1007' && opened.length === 0, 'The link resolved its key instead of opening the web page');
    assert(onTop(ticketLayer()) && zoomCard() !== null, 'The ticket is drawn above the issue, which stays behind it');
    const look = (dialog: Element | null, selector: string) => {
      const element = dialog?.querySelector(selector);
      return element ? `${getComputedStyle(element).borderTopWidth} ${getComputedStyle(element).borderRadius}` : null;
    };
    // The modal can match before its ticket body renders on a busy machine.
    await until(() => ['.sh-iconbtn', 'textarea'].every(selector => look(ticketLayer(), selector) !== null && look(ticketLayer(), selector) === look(ticketDialog, selector)),
      'A ticket opened from a link looks like the Jira page ticket');
    const reply = ticketLayer()?.querySelector<HTMLTextAreaElement>('textarea');
    assert(reply !== null && reply !== undefined, 'The ticket layer takes comments');
    changeInput(reply, 'Tracked from the issue');
    await settle();
    [...ticketLayer()?.querySelectorAll('button') ?? []].find(button => button.textContent === 'Comment')?.click();
    await until(() => ticketLayer()?.textContent?.includes('Tracked from the issue') ?? false, 'The comment posted from the ticket layer');

    ticketLayer()?.querySelector<HTMLButtonElement>('button[aria-label="Open ENG-1007 in Jira"]')?.click();
    await until(() => document.querySelector('.inapp-browser-overlay') !== null, 'The Jira web page opened from the ticket');
    assert(onTop(document.querySelector('.inapp-browser')) && document.querySelector('dialog:modal') === null, 'The web page is drawn above every layer');
    document.querySelector<HTMLButtonElement>('.inapp-browser__back-to-app')?.click();
    await until(() => document.querySelector('.inapp-browser-overlay') === null, 'Returned from the Jira web page');
    assert(ticketLayer()?.matches(':modal') && onTop(ticketLayer()) && zoomCard() !== null, 'Returning keeps the ticket above the issue');
    assert(count() === 1, `Coming back from the web page reads the agenda again: ${count()}`);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    assert(zoomCard() !== null, 'Escape is not answered by a layer under the top one');

    ticketLayer()?.querySelector<HTMLAnchorElement>('.md-reference')?.click();
    await until(() => onTop(zoomCard()), 'The issue came back to the top');
    assert(document.querySelectorAll('.issues-detail.zoom-card').length === 1 && document.querySelector('dialog:modal') === null,
      'Reopening an open issue brings it forward instead of opening it twice');

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await until(() => zoomCard() === null, 'Escape closed the issue');
    assert(ticketLayer()?.matches(':modal') && onTop(ticketLayer()), 'Escape leaves only the top layer');
    assert(count() === 2, `Closing a layer reads the agenda again, once: ${count()}`);

    ticketLayer()?.querySelector<HTMLButtonElement>('button[aria-label="Close ticket"]')?.click();
    await until(() => ticketLayer() === null, 'The ticket layer closed');
    assert(document.querySelector('dialog.jira-detail') === ticketDialog && ticketDialog.matches(':modal') && onTop(ticketDialog),
      'Closing every layer restores the same page ticket on top');
    await until(() => ticketDialog.textContent?.includes('Tracked from the issue') ?? false, 'The page ticket shows a comment posted in a layer above it');
  }); }
  finally { window.removeEventListener(AGENDA_CHANGED, returned); }
}

async function assistantOverTicket(): Promise<void> {
  await withApp(jiraRoute({ connectionId: 'connection', cloudId: 'site', issueId: ticket.id }), async () => {
    const ticketDialog = () => document.querySelector<HTMLDialogElement>('dialog.jira-detail');
    const field = () => document.querySelector<HTMLTextAreaElement>('.ask-bar__field textarea');
    await until(() => ticketDialog()?.matches(':modal') ?? false, 'The ticket opened');
    toggleAssistant();
    await until(() => field() !== null && document.activeElement === field(), 'Command-J put the caret in the bar over the ticket');
    assert(onTop(field()) && document.querySelector('dialog:modal') === null, 'The bar is drawn above the ticket, which waits closed');
    // Command-J again would point at the page, so Esc puts the bar back.
    field()?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await until(() => field() === null, 'Esc put the bar back');
    assert(ticketDialog()?.matches(':modal') && onTop(ticketDialog()), 'The ticket is back on top');
  });
}

async function localWorkAndTasksOverEpic(): Promise<void> {
  await withApp('#/home', async () => {
    await until(() => document.querySelector('.home-top') !== null, 'Home is ready');
    const workspace: WorkspaceDto = { id: 'workspace', name: 'Repository', hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' },
      monitoredOwner: 'owner', monitoredRepo: 'repository', selectedOwner: 'owner', selectedRepo: 'repository',
      topology: 'DIRECT', localRepositoryPath: '/managed/repository', defaultBranch: 'master', upstreamDefaultBranch: null, upstreamOwner: null, upstreamRepo: null,
      selectedRepositoryId: 40, monitoredRepositoryId: 40, upstreamRepositoryId: null, lastCodeSyncAt: null, lastMetadataSyncAt: null, displayOrder: 0 };
    const work: WorkItemDto = { id: 'local-work', workspaceId: workspace.id, isEpic: false, contextLinks: [], epicId: `ISSUE:github.com:${issue.id}`, title: 'Retain Arrow memory context',
      acceptanceCriteria: 'Keep memory accounting in the retained context.', kind: 'DEVELOP', completionRule: 'MERGED_DELIVERY', state: 'WORKING', revision: 0,
      history: [], createdAt: issue.createdAt, updatedAt: issue.updatedAt, priority: 'NORMAL', blockedBy: [], links: [
        { kind: 'TASK', key: 'old-attempt', label: 'Task', title: 'Investigate Arrow allocations', state: 'ENDED', status: 'Completed', blocked: false, url: null, activity: null, addedAt: issue.createdAt },
        { kind: 'TASK', key: 'current-attempt', label: 'Task', title: 'Implement Arrow accounting', state: 'WORKING', status: 'Running', blocked: false, url: null, activity: null, addedAt: issue.updatedAt },
      ] };
    const unlinked: WorkItemDto = { ...work, id: 'unlinked', title: 'Check unlinked memory context', links: [] };
    window.bridge.getWorkspace = async () => workspace;
    window.bridge.fetchWorkspaceIssue = async () => ({ ...issue, isEpic: true });
    window.bridge.fetchWorkspaceIssues = async () => ({ repositoryId: 40, repository, issues: [{ ...issue, isEpic: true }], page: 0, pageSize: 50, totalIssues: 1, hasMore: false, syncedAt: null });
    window.bridge.listWorkItems = async () => [work, unlinked];
    window.bridge.listUnifiedWorkItems = async () => [work, unlinked].map<UnifiedWorkItem>(item => ({ id: item.id, title: item.title, description: item.acceptanceCriteria,
      source: 'LOCAL', status: item.state, closed: false, updatedAt: item.updatedAt, reference: null, work: item }));
    const loadedTasks: string[] = [];
    const getTask = window.bridge.getAgentTask;
    window.bridge.getAgentTask = async (id, workspaceId) => { loadedTasks.push(id); return getTask(id, workspaceId); };
    zoomReference({ kind: 'issue', repo: 'owner/repository', number: issue.number, workspaceId: workspace.id });
    const epicLayer = () => document.querySelector<HTMLElement>('.issues-detail.zoom-card');
    await until(() => epicLayer()?.querySelector('.epic-tabs') != null, 'Epic opens');
    const epicCard = epicLayer(); assert(epicCard !== null, 'Epic card exists');
    const workTab = [...epicCard.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.trim().startsWith('Work'));
    assert(workTab !== undefined, 'Epic has Work tab'); workTab.click();
    await until(() => document.querySelectorAll('.epic-row').length === 2, 'Epic lists both local work items');
    const rows = [...document.querySelectorAll<HTMLElement>('.epic-row')];
    const linkedRow = rows.find(row => row.querySelector('.item-row__title > span')?.textContent === work.title);
    const unlinkedRow = rows.find(row => row.querySelector('.item-row__title > span')?.textContent === unlinked.title);
    assert(linkedRow !== undefined && unlinkedRow !== undefined, 'Both rows have titles');
    const localLayer = () => document.querySelector<HTMLElement>('.zoom-card[aria-label="Local work item"]');
    const taskLayer = () => document.querySelector<HTMLElement>('.zoom-card[aria-label="Task"]');
    unlinkedRow.click();
    await until(() => localLayer()?.textContent?.includes(unlinked.title) ?? false, 'An unlinked card opens its own context');
    localLayer()?.querySelector<HTMLButtonElement>('[aria-label="Close work item"]')?.click(); await settle();
    linkedRow.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await until(() => localLayer()?.textContent?.includes(work.acceptanceCriteria) ?? false, 'Keyboard opens linked local work, not its task');
    assert(onTop(localLayer()) && !onTop(epicLayer()) && window.location.hash === '#/home', 'Local context zooms over the retained Epic');
    localLayer()?.querySelector<HTMLButtonElement>('[aria-label="Enter full screen"]')?.click(); await settle();
    assert(localLayer()?.classList.contains('is-full') && onTop(element('[aria-label="Filter work (/)"]')),
      'The work list stays usable above the older card when local detail expands');
    const workCard = localLayer(); assert(workCard !== null, 'Work card exists');
    const viewTask = [...workCard.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'View task');
    assert(viewTask !== undefined, 'Work detail offers its current task'); viewTask.click();
    await until(() => taskLayer()?.querySelector('.agt-screen') != null && loadedTasks.includes('current-attempt'), 'Current task page opens over work');
    assert(onTop(taskLayer()) && !onTop(localLayer()) && onTop(element('[aria-label="Filter work (/)"]')),
      'The task covers the previous detail and leaves the list usable');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle();
    assert(taskLayer() === null && localLayer() !== null && epicLayer() !== null && onTop(localLayer()), 'Escape closes only the task');
    assert(localLayer()?.classList.contains('is-full') && onTop(element('[aria-label="Filter work (/)"]')), 'Escape restores the expanded detail and list');
    localLayer()?.querySelector<HTMLButtonElement>('[aria-label="Close work item"]')?.click(); await settle();
    const links = linkedRow.querySelectorAll<HTMLButtonElement>('.epic-row__task');
    assert(links.length === 2 && links[0].textContent?.includes('Completed') && links[1].textContent?.includes('Running'), 'Card names both past and current linked tasks');
    links[0].click();
    await until(() => taskLayer()?.querySelector('.agt-screen') != null && loadedTasks.includes('old-attempt'), 'Past task link opens the correct task page');
    assert(localLayer() === null && onTop(taskLayer()) && window.location.hash === '#/home', 'Task link does not bubble into opening local work or navigate');
    taskLayer()?.querySelector<HTMLButtonElement>('[aria-label="Close task"]')?.click(); await settle();
    assert(onTop(epicLayer()), 'Closing the task returns to the Epic');
  });
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const results = await runScenarios([
    ['links open tickets, issues and web pages on top of whatever opened them', ticketLinksOverThePage],
    ['the bar takes the caret above a Jira ticket', assistantOverTicket],
    ['Local Epic cards and task links retain the underlying layers', localWorkAndTasksOverEpic],
    ['an expanded issue follows the work list with and without a docked browser', expandedIssueBesideWorkList],
    ['a page shows beside the app, which stays live, and goes back over it', pageBesideTheApp],
    ['page headers stay aligned and clear of the window buttons when the work list folds and unfolds', pageHeaders],
  ]);
  return results;
}
