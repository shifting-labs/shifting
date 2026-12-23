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
import '../../index.css';
import { assert, button, changeInput, controlTimers, element, runScenarios, settle, showPage, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { PREVIEW_CATALOG, previewTask } from '../../agents/fixtures/previewBridge';
import { forgetCached } from '../../dataCache';
import { ZOOM_REFERENCE } from '../../githubReference';
import { jiraConnection, jiraDetail, jiraIssue } from '../../jira/fixtures/jira';
import { jiraRoute, notifyJiraChanged, type JiraConnection, type JiraIssue, type JiraIssueDetail, type JiraQuery } from '../../jira/contracts';
import type { AgentEventEnvelope } from '../../agents/events';
import type { RunningTask } from '../../agents/runningTaskModel';
import { SmallCards } from '../../assistant/SmallCard';
import TaskPills from '../../assistant/TaskPills';
import type { AppNotice } from '../../notices/contracts';
import { pr, prDetail, timelineActivity, timelineComment } from '../../pulls/fixtures/pullRequest';
import type { AgentTaskDto, AuthoredIssueDto, Bridge, IssueStandingDto, IssueStatusDto, PullRequestDetailDto, PullRequestDto, UserProfileDto, WorkspaceDto, WorkspaceIssueDetailDto, WorkspaceIssueTimelineEventDto } from '../../types';
import type { Issue } from '../../workspaces/IssueRow';
import { resetFolds } from '../foldState';
import { HOLD_MS, forgetKept } from '../hold';
import WorkPage from '../WorkPage';

const ME: UserProfileDto = { login: 'morgan', name: 'Morgan', avatarUrl: '', htmlUrl: '', publicRepos: 1, followers: 0, following: 0, bio: null, location: null, company: null, email: null };
const WORKSPACE = { id: 'workspace-1', name: 'repository', monitoredOwner: 'owner', monitoredRepo: 'repository', displayOrder: 0,
  hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' } } as WorkspaceDto;

const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
const READY = { reviewDecision: 'APPROVED', mergeable: true, mergeableState: 'clean' } satisfies Partial<PullRequestDto>;

const row = (number: number, extra: Partial<PullRequestDto> = {}) => pr({
  id: number, repo: 'owner/repository', number, title: `Change ${number}`, htmlUrl: `https://github.com/owner/repository/pull/${number}`, author: 'morgan', updatedAt: ago(number),
  headSha: 'shown-head', workspaceId: 'workspace-1', ...extra,
});

const said = (actor: string, excerpt: string, minutes: number, event = 'commented'): NonNullable<PullRequestDto['latestActivity']> => ({ actor, event, timestamp: ago(minutes), excerpt, state: null, label: null, requestedReviewer: null });

type Options = {
  detail?: (number: number) => Partial<PullRequestDetailDto>;
  refresh?: (number: number, opened?: boolean) => Promise<Partial<PullRequestDetailDto>>;
  queued?: boolean;
  merge?: (number: number) => Promise<void>;
  tasks?: AgentTaskDto[];
  notices?: AppNotice[];
  bridge?: Partial<Bridge>;
};

function installBridge(rows: PullRequestDto[], options: Options = {}) {
  const calls: { operation: string; args: unknown[] }[] = [];
  const detail = (repo: string, number: number) => {
    const found = rows.find(each => each.number === number);
    return prDetail({ repo, number, title: found?.title ?? '', author: 'morgan', headSha: 'shown-head', createdAt: ago(3 * 24 * 60), additions: found?.additions ?? 0, deletions: found?.deletions ?? 0,
      updatedAt: found?.updatedAt ?? null, ciStatus: found?.ciStatus ?? 'NONE', mergeableState: found?.mergeableState ?? 'clean', ...options.detail?.(number) });
  };
  window.bridge = {
    getUserProfile: async () => ME,
    listWorkspaces: async () => [WORKSPACE],
    getWorkspace: async () => WORKSPACE,
    listHostingAccounts: async () => [],
    getModelSettings: async () => PREVIEW_CATALOG,
    fetchAttentionPrs: async () => ({ etag: null, prs: rows }),
    onPullRequestsSynced: () => () => {},
    fetchWorkspaceIssueAttention: async () => ({ etag: null, snapshot: null }),
    getWorkspaceHostingViewer: async () => ME.login,
    fetchAuthoredIssues: async () => [],
    listWorkItems: async () => [],
    listAgentTasks: async () => options.tasks ?? [],
    listAgentTaskActivity: async () => ({}),
    listJiraConnections: async () => [],
    listJiraAttention: async () => [],
    readAppNotices: async () => ({ notices: options.notices ?? [] }),
    onAppNotices: () => () => {},
    findStoredPullRequest: async (...args) => {
      calls.push({ operation: 'find', args });
      return rows.find(each => each.repo === args[0] && each.number === args[1]) ?? null;
    },
    refreshPullRequestDetailByRef: async (...args) => {
      calls.push({ operation: 'refresh', args });
      return { full: true, detail: { ...detail(args[0], args[1]), ...await options.refresh?.(args[1], args[3]) }, status: null };
    },
    fetchPullRequestDetailByRef: async (...args) => {
      calls.push({ operation: 'detail', args });
      return detail(args[0], args[1]);
    },
    fetchMergeMode: async (...args) => { calls.push({ operation: 'mode', args }); return { mergeQueue: options.queued ?? false }; },
    mergePr: async (...args) => {
      calls.push({ operation: 'merge', args });
      await options.merge?.(args[2]);
      return { merged: !options.queued, sha: options.queued ? null : 'merged-head', queued: !!options.queued, autoMergeEnabled: false, localQueued: false, message: '' };
    },
    refreshAllPullRequestDetailByRef: async (...args) => { calls.push({ operation: 'refresh all', args }); return detail(args[0], args[1]); },
    findStoredActivity: async (repo, number) => detail(repo, number).recentActivity,
    commentPr: async (...args) => { calls.push({ operation: 'comment', args }); return detail(args[0], args[1]); },
    replyToReviewComment: async (...args) => { calls.push({ operation: 'reply', args }); return prDetail({ ...detail(args[0], args[1]), recentActivity: [] }); },
    ...options.bridge,
  } as Partial<Bridge> as Bridge;
  return calls;
}

const mergeCalls = (calls: ReturnType<typeof installBridge>) => calls.filter(call => call.operation === 'merge');

/** The page with its five second waits under the test's own clock. */
async function mount(hash = '#/work', remembered = false, beside?: AppNotice[]) {
  forgetCached('');
  forgetKept('my-work-page');
  if (!remembered) ['shifting:jira-site', 'shifting:jira-filters', 'shifting:my-work-jira-hidden'].forEach(key => localStorage.removeItem(key));
  window.location.hash = hash;
  const view = createFixtureRoot();
  view.host.className = 'browser-workspace';
  view.host.style.cssText = 'position:fixed;inset:0;';
  const clock = Date.now;
  let skipped = 0;
  Date.now = () => clock() + skipped;
  const timers = controlTimers(HOLD_MS);
  // The hold asks for what is left of its wait, so the clock stands still between the click and the timer.
  const still = clock();
  Date.now = () => still + skipped;
  let opens = 0;
  const onOpen = () => { opens++; };
  window.addEventListener(ZOOM_REFERENCE, onOpen);
  // With `beside`, the tasks those notices are about show in the window's corner too.
  flushSync(() => view.root.render(<SmallCards><div className="app-content" style={{ height: '100%', minWidth: 0 }}><WorkPage github /></div>
    {beside !== undefined && <div className="ask-dock"><TaskPills notices={beside} onActive={() => {}} /></div>}</SmallCards>));
  await until(() => view.host.querySelector('.mw-row, .mw-none:not(:empty), .jira-start') !== null, 'The page draws');
  await settle();
  return {
    host: view.host,
    opens: () => opens,
    row: (number: number) => {
      const found = [...view.host.querySelectorAll<HTMLElement>('.mw-row')].find(each => each.querySelector('.mw-row__ref')?.textContent === `repository #${number}`);
      assert(found !== undefined, `Pull request ${number} has a row`);
      return found;
    },
    /** Lets every wait that is running now end. */
    pass: async () => { await settle(); skipped += HOLD_MS; assert(timers.tick() > 0, 'An action waits before it runs'); await settle(); },
    dispose: () => { window.removeEventListener(ZOOM_REFERENCE, onOpen); timers.restore(); Date.now = clock; view.dispose(); },
  };
}

const act = (each: HTMLElement) => element<HTMLButtonElement>('.mw-act', each, 'The row has its button');
const filter = (host: HTMLElement, name: string) => element<HTMLButtonElement>(`.mw-strip [aria-label^="${name}: "]`, host);
/** The choices of one of the filters, with its menu left open. */
async function choices(host: HTMLElement, name: string): Promise<HTMLButtonElement[]> {
  if (filter(host, name).getAttribute('aria-expanded') !== 'true') filter(host, name).click();
  await settle();
  return [...host.querySelectorAll<HTMLButtonElement>('.mw-filter__menu .jira-menu__item')];
}
async function choose(host: HTMLElement, name: string, choice: string): Promise<void> {
  const found = (await choices(host, name)).find(each => each.textContent?.startsWith(choice));
  assert(found !== undefined, `${name} offers ${choice}`);
  found.click();
  await settle();
}
/** The statuses on offer, each with how much is in it. */
async function statuses(host: HTMLElement): Promise<string> {
  const text = (await choices(host, 'Status')).slice(1).map(each => each.textContent).join();
  filter(host, 'Status').click();
  await settle();
  return text;
}
const finding = async (host: HTMLElement, words: string) => {
  if (host.querySelector('.mw-find') === null) { element<HTMLButtonElement>('.mw-strip__end button', host).click(); await settle(); }
  changeInput(element<HTMLInputElement>('.mw-find input', host), words);
  await settle();
};
const heads = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.mw-group__head')].map(each => each.textContent);

const MIXED = () => [
  row(1, { latestActivity: said('riley', 'Can the wait stop at 30 seconds?', 1) }), row(2, READY), row(3, { requestedReviewers: ['sam'] }), row(4, { draft: true }),
  row(5, { state: 'merged', mergedAt: ago(5) }), row(6, { state: 'closed', repo: 'owner/other' }),
];

async function groupsAndFiltersByStatus(): Promise<void> {
  installBridge(MIXED());
  const { host, row: line, dispose } = await mount();
  try {
    const counted = await statuses(host);
    assert(counted === 'Needs you1,Ready to merge1,In review1,Draft1,Merged1,Closed1', `The menu counts every status and leaves out those with nothing, such as Running: ${counted}`);
    assert(heads(host).join() === 'Needs you1,Ready to merge1,In review1,Draft1,Merged11 this week,Closed1', `The list follows the same order: ${heads(host).join()}`);
    assert(host.querySelectorAll('.mw-row').length === 4, 'Merged and closed work stays folded');
    assert(line(1).querySelector('.mw-row__note')?.textContent === 'riley Can the wait stop at 30 seconds?', 'A row says who asked what');
    await choose(host, 'Status', 'Merged');
    assert(heads(host).join() === 'Merged1' && line(5) !== undefined && host.querySelector('.mw-filter__menu') === null, 'The status picked shows alone and open');
    assert(filter(host, 'Status').textContent === 'Merged' && document.activeElement === filter(host, 'Status'), 'Its button says so, and has the focus back');
    button('Any status', host).click();
    await settle();
    assert(heads(host).length === 6 && filter(host, 'Status').textContent === 'Any status', 'Its ✕ shows every status');

    window.location.hash = '#/work?show=ready';
    await until(() => heads(host).join() === 'Ready to merge1', 'A count on Home opens just that group');
    button('Issues', host).click();
    await settle();
    assert(host.querySelector('.mw-row') === null && host.querySelector('.mw-none')?.textContent === 'Nothing here right now.', 'A tab with nothing says so');
    button('Pull requests', host).click();
    assert(host.querySelector('.mw-find') === null, 'The find box is away until it is wanted');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: '/', cancelable: true }));
    await settle();
    const box = element<HTMLInputElement>('.mw-find input', host);
    assert(document.activeElement === box, '/ opens it with the caret in it');
    changeInput(box, '#6');
    await settle();
    assert(heads(host).join() === 'Closed1' && host.querySelectorAll('.mw-row').length === 1, `Finding opens folded groups: ${heads(host).join()}`);
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(host.querySelector('.mw-find') === null && heads(host).length === 6, 'Escape puts it away with its words');

    await choose(host, 'Repository', 'owner/other');
    assert(host.querySelectorAll('.mw-row').length === 1 && filter(host, 'Repository').textContent === 'other', 'One repository leaves its own work');
    button('All repositories', host).click();
    await settle();
    assert(host.querySelectorAll('.mw-row').length === 4, 'Clearing brings the rest back');
  }
  finally { dispose(); }
}

async function filtersByWhenItLastChanged(): Promise<void> {
  const DAY = 24 * 60;
  installBridge([row(1, { updatedAt: ago(1) }), row(2, { updatedAt: ago(5 * DAY) }), row(3, { updatedAt: ago(20 * DAY) }), row(4, { updatedAt: ago(200 * DAY) })]);
  const { host, dispose } = await mount();
  const listed = () => [...host.querySelectorAll('.mw-row__ref')].map(each => each.textContent?.split('#')[1]).sort().join();
  try {
    assert(listed() === '1,2,3,4', 'Any time shows everything');
    for (const [label, expected] of [['Past week', '1,2'], ['Past month', '1,2,3'], ['Past 3 months', '1,2,3'], ['Any time', '1,2,3,4']]) {
      await choose(host, 'Last changed', label);
      assert(listed() === expected && filter(host, 'Last changed').textContent === label, `${label} leaves ${expected}, not ${listed()}`);
    }
    await choose(host, 'Last changed', 'Past week');
    assert(await statuses(host) === 'In review2', 'The counts follow the days picked');

    await choices(host, 'Last changed');
    element<HTMLButtonElement>('#mw-to', host).click();
    await settle();
    element<HTMLButtonElement>('.cal-mini [aria-label="Previous month"]', host).click();
    await settle();
    element<HTMLButtonElement>('.cal-mini__day:not(.is-outside)', host).click();
    await settle();
    assert(filter(host, 'Last changed').textContent?.startsWith('Until ') === true && host.querySelector('.mw-filter__menu') !== null, 'A day of its own takes the place of Past week, and the menu stays for the other end');
    assert(listed().includes('4') && !listed().includes('1'), `Only what changed by then is left: ${listed()}`);
    button('Any time', host).click();
    await settle();
    assert(listed() === '1,2,3,4', 'Its ✕ takes both ends back');
  }
  finally { dispose(); }
}

async function mergesOnceAfterItsWait(): Promise<void> {
  const calls = installBridge([row(42, READY)], { merge: async () => {} });
  const view = await mount();
  let refreshed = 0;
  const onRefresh = () => { refreshed++; };
  window.addEventListener('shifting:pr-attention-updated', onRefresh);
  try {
    const merge = () => act(view.row(42));
    merge().click();
    await settle();
    assert(merge().textContent === 'Undo' && view.row(42).querySelector('.mw-row__state')?.textContent === 'Merging', 'A click waits, with Undo in its place');
    merge().click();
    await settle();
    assert(merge().textContent === 'Merge' && calls.length === 0, 'Undo takes it back before anything is sent');
    merge().click();
    await view.pass();
    await until(() => refreshed > 0, 'A merge refreshes the list');
    assert(JSON.stringify(mergeCalls(calls).map(call => call.args)) === '[[42,"owner/repository",42,"default","shown-head","workspace-1"]]', `The merge names the commit shown and the workspace: ${JSON.stringify(mergeCalls(calls))}`);
    assert(merge().disabled && merge().textContent === 'Merge requested', 'It cannot be sent again');
    assert(calls.filter(call => call.operation === 'refresh').length === 2, 'The pull request is read again before and after');
    assert(view.opens() === 0 && view.host.querySelector('.mw-panel') === null, 'Merging opens nothing');
  }
  finally { window.removeEventListener('shifting:pr-attention-updated', onRefresh); view.dispose(); }
}

async function refusesWhatChangedAndRetries(): Promise<void> {
  let current: Partial<PullRequestDetailDto> = { headSha: 'new-head' };
  let reject = true;
  const calls = installBridge([row(43, READY)], { detail: () => current, merge: async () => { if (reject) throw new Error('Branch protection changed'); } });
  const view = await mount();
  const told = () => view.row(43).querySelector('[role="alert"]')?.textContent ?? '';
  const merge = async (says: string) => {
    act(view.row(43)).click();
    await view.pass();
    await until(() => told().includes(says), `The row says why: ${says}, not ${told()}`);
  };
  try {
    await merge('New commits arrived');
    current = { viewerCanWrite: false };
    await merge("You can't merge into owner/repository");
    assert(mergeCalls(calls).length === 0, 'Neither was sent');
    current = {};
    await merge('Branch protection changed');
    reject = false;
    act(view.row(43)).click();
    await view.pass();
    await until(() => act(view.row(43)).textContent === 'Merge requested', 'The same button tries again');
    assert(told() === '' && mergeCalls(calls).length === 2, 'The retry clears the refusal');
  }
  finally { view.dispose(); }
}

async function keepsEachPullsAccountAndRevision(): Promise<void> {
  let failed = true;
  const calls = installBridge([row(44, { ...READY, workspaceId: null, accountId: 7 }), row(45, { ...READY, headSha: null })], {
    queued: true,
    refresh: async (_number, opened) => { if (opened === true && failed) throw new Error('Could not load the pull request'); return {}; },
  });
  const view = await mount();
  try {
    act(view.row(44)).click();
    act(view.row(45)).click();
    await view.pass();
    await until(() => act(view.row(44)).textContent === 'Merge requested', 'A branch with a queue reports the request');
    assert(JSON.stringify(mergeCalls(calls).map(call => call.args)) === '[[44,"owner/repository",44,"when-ready","shown-head",{"accountId":7}]]', 'It goes through its own account');
    await until(() => view.row(45).querySelector('[role="alert"]')?.textContent === 'Could not load the pull request', 'One without a known commit fails on its own row');
    failed = false;
    act(view.row(45)).click();
    await view.pass();
    await until(() => mergeCalls(calls).length === 2, 'It loads its commit at the click');
    assert(JSON.stringify(mergeCalls(calls)[1].args) === '[45,"owner/repository",45,"when-ready","shown-head","workspace-1"]', 'And merges just that commit');
  }
  finally { view.dispose(); }
}

const THREAD = () => timelineActivity({ actor: 'riley', timestamp: ago(40) }, { path: 'src/client/RetryPolicy.java', line: 42, resolved: false,
  comments: [timelineComment({ remoteId: 99, actor: 'riley', body: 'Can the wait stop at 30 seconds?', timestamp: ago(40) })] });

async function repliesWhereItWasAsked(): Promise<void> {
  const calls = installBridge([row(46, { latestActivity: said('riley', 'Can the wait stop at 30 seconds?', 40, 'review_thread') })], { detail: () => ({ recentActivity: [THREAD()] }) });
  const view = await mount();
  try {
    act(view.row(46)).click();
    await until(() => view.host.querySelector('.mw-panel textarea') !== null, 'Reply opens the details with the question');
    await settle();
    const box = element<HTMLTextAreaElement>('.mw-panel textarea', view.host);
    assert(document.activeElement === box, 'The caret waits in the reply box');
    assert(view.host.querySelector('.mw-ask__text')?.textContent?.includes('Can the wait stop at 30 seconds?') === true, 'The question shows above it');
    assert(view.host.querySelector('.mw-posts')?.textContent === 'Posts on GitHub as morgan', 'It says where the words go');
    changeInput(box, 'Yes, it stops at 30 seconds now.');
    await settle();
    [...view.host.querySelectorAll<HTMLButtonElement>('.mw-panel .comment-box button, .mw-panel button')].findLast(each => each.textContent === 'Reply' && !each.disabled)?.click();
    await until(() => calls.some(call => call.operation === 'reply'), 'The reply is posted');
    assert(JSON.stringify(calls.find(call => call.operation === 'reply')?.args) === '["owner/repository",46,99,"Yes, it stops at 30 seconds now.","workspace-1"]', `It answers that comment: ${JSON.stringify(calls.find(call => call.operation === 'reply'))}`);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    assert(view.host.querySelector('.mw-panel') === null, 'Escape closes the details');
  }
  finally { view.dispose(); }
}

const ticket = (number: number, title: string, status: JiraIssue['status'], extra: Partial<JiraIssue> = {}): JiraIssue =>
  ({ ...jiraIssue, id: String(number), key: `ENG-${number}`, title, status, updatedAt: ago(number), ...extra });
const TO_DO = { id: 'todo', name: 'To do', category: 'new' } as const;
const IN_PROGRESS = { id: 'progress', name: 'In progress', category: 'indeterminate' } as const;
const IN_REVIEW = { id: 'review', name: 'In review', category: 'indeterminate' } as const;
const DONE = { id: 'done', name: 'Done', category: 'done' } as const;
const TASKED = (id: string, issue: string, number: number, state: string): AgentTaskDto => ({ ...previewTask('workspace-1', id), title: `Work on ${issue}`,
  jiraSource: { ...previewTask('workspace-1', id).jiraSource, cloudId: 'site', issueId: issue }, pullRequest: { number, title: `Work on ${issue}`, state, draft: false } }) as AgentTaskDto;

type Jira = { tickets: JiraIssue[]; connections?: JiraConnection[]; bridge?: Partial<Bridge>; tasks?: AgentTaskDto[]; rows?: PullRequestDto[]; comments?: JiraIssueDetail['comments'] };

function installJira({ tickets, connections = [jiraConnection], bridge, tasks, rows = [], comments }: Jira) {
  const calls: { operation: string; args: unknown[] }[] = [];
  const record = (operation: string, ...args: unknown[]) => { calls.push({ operation, args }); };
  const held = { tickets, connections };
  const detail = (id: string) => {
    const issue = held.tickets.find(each => each.id === id);
    assert(issue !== undefined, `Ticket ${id} is listed`);
    return { ...jiraDetail(issue), ...comments === undefined ? {} : { comments } };
  };
  installBridge(rows, { tasks, bridge: {
    listJiraConnections: async () => held.connections,
    listJiraBoards: async () => [{ id: 828, name: 'Connectors', type: 'scrum' }],
    listJiraSprints: async () => [{ id: 11, name: 'Sprint 31', state: 'active', startDate: null, endDate: null }, { id: 12, name: 'Sprint 32', state: 'future', startDate: null, endDate: null }],
    listJiraIssues: async (query, refresh) => { record('issues', query, refresh); return { issues: held.tickets, fetchedAt: ago(120), error: null, nextPageToken: null }; },
    getJiraIssue: async location => detail(location.issueId),
    transitionJiraIssue: async (location, id, fields, version) => {
      record('move', location.issueId, id, fields, version);
      const to = detail(location.issueId).transitions.find(each => each.id === id)?.to ?? DONE;
      held.tickets = held.tickets.map(each => each.id === location.issueId ? { ...each, status: to } : each);
      return detail(location.issueId);
    },
    commentJiraIssue: async (location, body) => { record('comment', location.issueId, body); return detail(location.issueId); },
    openInAppBrowser: async url => { record('open', url); },
    ...bridge,
  } });
  return { calls, held };
}

const ticketRow = (host: HTMLElement, key: string) => {
  const found = [...host.querySelectorAll<HTMLElement>('.mw-row')].find(each => each.querySelector('.mw-row__ref')?.textContent === key);
  assert(found !== undefined, `${key} has a row`);
  return found;
};
const statusButton = (host: HTMLElement, key: string) => element<HTMLButtonElement>('.jira-status-button', ticketRow(host, key), 'The ticket shows its status');
const picks = (host: HTMLElement, text: string) => {
  const found = [...host.querySelectorAll<HTMLButtonElement>('.jira-pop .jira-menu__item')].find(each => each.textContent?.includes(text));
  assert(found !== undefined, `The menu offers ${text}`);
  return found;
};

async function movesTicketsFromTheList(): Promise<void> {
  let refuse = true;
  const { calls, held } = installJira({
    tickets: [ticket(1, 'Read nested types', TO_DO), ticket(2, 'Reduce metadata calls', IN_REVIEW), ticket(3, 'Keep column names', IN_PROGRESS), ticket(4, 'Handle empty partitions', DONE, { completedAt: ago(4) })],
    tasks: [TASKED('task-2', '2', 52, 'open'), TASKED('task-3', '3', 53, 'merged')],
    rows: [row(52, { requestedReviewers: ['sam'] }), row(53, { state: 'merged', mergedAt: ago(3) })],
  });
  const move = window.bridge.transitionJiraIssue;
  window.bridge.transitionJiraIssue = async (location, id, fields, version) => {
    if (id === 'done' && refuse) { calls.push({ operation: 'refused', args: [fields] }); throw new Error('A resolution is not allowed here.'); }
    return move(location, id, fields, version);
  };
  const view = await mount('#/jira');
  const { host } = view;
  const alert = () => ticketRow(host, 'ENG-1').querySelector('[role="alert"]')?.textContent ?? '';
  try {
    assert(button('Jira', host).getAttribute('aria-selected') === 'true', 'The Jira address opens its tab');
    const counted = await statuses(host);
    assert(counted === 'Needs you1,In review1,No pull request yet1,Done1', `Tickets stand in the same groups: ${counted}`);
    assert(ticketRow(host, 'ENG-3').querySelector('.mw-row__note')?.textContent === 'repository #53 is merged. The ticket still says In progress.', 'A ticket left behind says why it needs you');
    assert(ticketRow(host, 'ENG-2').querySelector('.mw-row__pull')?.textContent === 'repository #52 · Waiting on sam', 'A ticket in review names its pull request');
    const query = calls.filter(call => call.operation === 'issues').at(-1)?.args[0] as JiraQuery;
    assert(query.mine && query.boardId === null && query.sprintId === null && !query.completed, 'It starts with the tickets assigned to the viewer');

    statusButton(host, 'ENG-1').click();
    await until(() => host.querySelector('.jira-status-menu .jira-menu__item') !== null, 'The menu lists the moves Jira allows');
    picks(host, 'In progress').click();
    await until(() => statusButton(host, 'ENG-1').textContent === 'In progress', 'The ticket moves in the list');
    assert(JSON.stringify(calls.find(call => call.operation === 'move')?.args.slice(0, 3)) === '["1","start",{}]', 'Jira gets that move');

    statusButton(host, 'ENG-1').click();
    await until(() => host.querySelector('.jira-status-menu .jira-menu__item') !== null, 'It opens again');
    picks(host, 'Mark done').click();
    await settle();
    assert(host.querySelector('.jira-status-menu')?.textContent?.includes('Jira asks before Done') === true && calls.every(call => call.operation !== 'refused'), 'A move that needs more asks in the same menu');
    const resolution = element<HTMLSelectElement>('.jira-transition-form select', host);
    resolution.value = '1';
    resolution.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
    button('Mark done', element('.jira-transition-form', host)).click();
    await until(() => alert() === 'Jira said no: A resolution is not allowed here.', `The row says why Jira refused, not ${alert()}`);
    assert(statusButton(host, 'ENG-1').textContent === 'In progress', 'Its status goes back');
    refuse = false;

    act(ticketRow(host, 'ENG-3')).click();
    await settle();
    assert(act(ticketRow(host, 'ENG-3')).textContent === 'Undo', 'Moving to Done waits, with Undo');
    act(ticketRow(host, 'ENG-3')).click();
    await settle();

    element<HTMLButtonElement>('.jira-from .jira-chip-button', host).click();
    await settle();
    const board = element<HTMLSelectElement>('.jira-from__menu select', host);
    board.value = '828';
    board.dispatchEvent(new Event('change', { bubbles: true }));
    await until(() => calls.some(call => call.operation === 'issues' && (call.args[0] as JiraQuery).boardId === 828), 'A board picks its own tickets');
    held.tickets = [];
    button('Refresh tickets', host).click();
    await until(() => host.querySelector('.mw-none')?.textContent?.startsWith('No tickets for you in Connectors') === true, 'An empty board says which one');
    button('Show everyone’s', host).click();
    await until(() => calls.some(call => call.operation === 'issues' && !(call.args[0] as JiraQuery).mine && !(call.args[0] as JiraQuery).coassigned), 'It offers the others on that board');
  }
  finally { view.dispose(); }
}

async function readsAndAnswersATicket(): Promise<void> {
  const asked = ticket(7, 'Preserve partition filters', IN_PROGRESS, { latestActivity: { kind: 'COMMENTED', at: ago(7), actor: { accountId: 'sam', displayName: 'Sam Rivera', avatarUrl: null }, note: 'Should nulls match?' } as JiraIssue['latestActivity'] });
  const { calls } = installJira({ tickets: [{ ...asked, latestActivity: undefined }], bridge: {
    listJiraAttention: async () => [asked],
    refreshJiraIssueByKey: async (_connection, _cloud, key) => { if (key === 'OPS-404') throw new Error('No such ticket.'); return ticket(9001, 'Elsewhere', TO_DO, { key }); },
  } });
  const view = await mount('#/jira');
  const { host } = view;
  try {
    await until(() => ticketRow(host, 'ENG-7').querySelector('.mw-row__note')?.textContent === 'Sam Rivera Should nulls match?', 'A question on a ticket shows in its row');
    act(ticketRow(host, 'ENG-7')).click();
    await until(() => host.querySelector('.mw-panel .jira-comments textarea') !== null && document.activeElement === host.querySelector('.mw-panel .jira-comments textarea'), 'Reply opens the ticket with the caret in its comment box');
    assert(host.querySelector('.jira-beside')?.textContent?.includes('Alex Chen') === true, 'The ticket shows who has it');
    changeInput(element<HTMLTextAreaElement>('.mw-panel .jira-comments textarea', host), 'Yes, they match.');
    await settle();
    button('Comment', element('.mw-panel', host)).click();
    await until(() => calls.some(call => call.operation === 'comment'), 'The answer is posted on the ticket');
    assert(JSON.stringify(calls.find(call => call.operation === 'comment')?.args) === '["7","Yes, they match."]', 'With just those words');

    await finding(host, 'OPS-404');
    const box = element<HTMLInputElement>('.mw-find input', host);
    button('Find OPS-404 in Jira', host).click();
    await until(() => host.querySelector('.mw-elsewhere [role="alert"]')?.textContent === 'No such ticket.', 'A key Jira does not know says so');
    changeInput(box, 'https://example.atlassian.net/browse/OPS-9001');
    await settle();
    box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await until(() => view.opens() === 1, 'A link opens its ticket wherever it is');
    window.location.hash = jiraRoute({ connectionId: 'connection', cloudId: 'site', issueId: '7' });
    await until(() => view.opens() === 2, 'So does the address of a ticket');
  }
  finally { view.dispose(); }
}

async function connectsAndSignsInAgain(): Promise<void> {
  const pending: JiraConnection = { ...jiraConnection, id: 'new', state: 'pending', sites: [], authorizationUrl: 'https://auth.example.com/start' };
  const opened: string[] = [];
  const { held } = installJira({ tickets: [ticket(1, 'Read nested types', TO_DO)], connections: [], bridge: {
    getJiraConfig: async () => ({ configured: true }) as Awaited<ReturnType<Bridge['getJiraConfig']>>,
    connectJira: async () => { held.connections = [pending]; return pending; },
    refreshJiraConnection: async () => pending,
    reconnectJira: async () => ({ ...jiraConnection, state: 'pending', authorizationUrl: 'https://auth.example.com/again' }),
    disconnectJira: async () => { held.connections = []; },
    openInAppBrowser: async url => { opened.push(url); },
  } });
  const view = await mount('#/jira');
  const { host } = view;
  try {
    assert(host.querySelector('.jira-start h2')?.textContent === 'See your Jira tickets here' && host.querySelector('.mw-strip') === null, 'Without Jira the tab says what connecting brings');
    button('Connect Jira', host).click();
    await until(() => host.querySelector('.jira-start h2')?.textContent === 'Finish signing in to Jira', 'It waits for the browser');
    assert(opened.join() === 'https://auth.example.com/start', 'The sign-in page opens once');
    button('Cancel', host).click();
    await until(() => host.querySelector('.jira-start h2')?.textContent === 'See your Jira tickets here', 'Cancel goes back');

    held.connections = [{ ...jiraConnection, state: 'error' }];
    notifyJiraChanged();
    await until(() => host.querySelector('.jira-out')?.textContent?.startsWith('Jira signed you out. Tickets are from') === true && host.querySelector('.mw-row') !== null, 'Signed out keeps the last tickets');
    assert(statusButton(host, 'ENG-1').disabled, 'And nothing can be written');
    button('Sign in again', host).click();
    await until(() => opened.at(-1) === 'https://auth.example.com/again', 'One click signs in again');

    held.connections = [];
    notifyJiraChanged();
    await until(() => host.querySelector('.jira-start') !== null, 'Removing the account brings the first screen back');
    button('Hide this tab', host).click();
    await settle();
    assert([...host.querySelectorAll('[role="tab"]')].every(tab => tab.textContent !== 'Jira') && button('All', host).getAttribute('aria-selected') === 'true', 'Someone without Jira can put the tab away');
  }
  finally { view.dispose(); }
}

const pick = async (host: HTMLElement, name: string, value: string) => {
  const select = [...host.querySelectorAll('.jira-from__menu label')].find(each => each.textContent?.startsWith(name))?.querySelector('select');
  assert(select !== null && select !== undefined, `The menu has ${name}`);
  await until(() => [...select.options].some(option => option.value === value), `${name} lists ${value}`);
  select.value = value;
  select.dispatchEvent(new Event('change', { bubbles: true }));
  await settle();
};
const scopeButton = (host: HTMLElement) => element<HTMLButtonElement>('[aria-label="Choose the board and sprint"]', host);

async function picksWhereTicketsComeFrom(): Promise<void> {
  const moved: unknown[][] = [];
  const { calls } = installJira({ tickets: [ticket(1, 'Read nested types', TO_DO)], bridge: {
    moveJiraIssue: async (location, sprintId, boardId) => { moved.push([location.issueId, sprintId, boardId]); return jiraDetail(ticket(1, 'Read nested types', TO_DO)); },
  } });
  const reads = () => calls.filter(call => call.operation === 'issues').map(call => call.args[0] as JiraQuery);
  const scoped = (expected: string) => until(() => { const query = reads().at(-1); return query !== undefined && [query.boardId, query.sprintId, query.mine, query.coassigned].join() === expected; }, `The tickets are read for ${expected}`);
  let view = await mount('#/jira');
  try {
    await scoped(',,true,false');
    scopeButton(view.host).click();
    await settle();
    await pick(view.host, 'Sprint', '11');
    await scoped(',11,true,false');
    await pick(view.host, 'Board', '828');
    await scoped('828,11,true,false');
    await pick(view.host, 'Board', '');
    await scoped(',11,true,false');
    await pick(view.host, 'Board', '828');
    element<HTMLButtonElement>('[aria-label="Whose tickets: Assigned to me"]', view.host).click();
    await settle();
    picks(view.host, 'Assigned or co-assigned to me').click();
    await scoped('828,11,true,true');
  }
  finally { view.dispose(); }

  calls.length = 0;
  view = await mount('#/jira', true);
  try {
    await until(() => scopeButton(view.host).textContent === 'Connectors, Sprint 31', 'The page opens on the board and sprint last picked');
    assert(reads().length > 0 && reads().every(query => query.boardId === 828 && query.sprintId === 11 && query.coassigned), 'It reads nothing else first');
    element<HTMLButtonElement>('.mw-row__hit', ticketRow(view.host, 'ENG-1')).click();
    await until(() => view.host.querySelector('select[aria-label="Sprint"]') !== null, 'The ticket shows its sprint');
    const sprint = element<HTMLSelectElement>('select[aria-label="Sprint"]', view.host);
    assert(sprint.value === '11', 'The one it is listed in');
    sprint.value = 'backlog';
    sprint.dispatchEvent(new Event('change', { bubbles: true }));
    await until(() => JSON.stringify(moved) === '[["1",null,828]]', `It moves to the backlog of that board: ${JSON.stringify(moved)}`);
  }
  finally { view.dispose(); }
}

/** What a site answers after another one was picked is not shown. */
async function ignoresTheSiteLeftBehind(): Promise<void> {
  const other: JiraConnection = { ...jiraConnection, id: 'other', sites: [{ id: 'other-site', name: 'Engineering', url: 'https://another.atlassian.net' }] };
  const here = ticket(1, 'Read nested types', TO_DO);
  const there = ticket(2, 'Ticket on the other site', TO_DO, { connectionId: 'other', cloudId: 'other-site' });
  for (const answer of ['found', 'moved', 'refused'] as const) {
    const found = Promise.withResolvers<JiraIssue>();
    const move = Promise.withResolvers<JiraIssueDetail>();
    const reads: string[] = [];
    installJira({ tickets: [here], connections: [jiraConnection, other], bridge: {
      listJiraIssues: async query => { reads.push(query.connectionId); return { issues: [query.connectionId === 'other' ? there : here], fetchedAt: ago(1), error: null, nextPageToken: null }; },
      refreshJiraIssueByKey: () => found.promise,
      transitionJiraIssue: () => move.promise,
    } });
    const view = await mount('#/jira');
    const { host } = view;
    try {
      if (answer === 'found') {
        await finding(host, 'OPS-1');
        button('Find OPS-1 in Jira', host).click();
        await settle();
        await finding(host, '');
      }
      else {
        statusButton(host, 'ENG-1').click();
        await until(() => host.querySelector('.jira-status-menu .jira-menu__item') !== null, 'The menu lists the moves');
        picks(host, 'In progress').click();
      }
      await settle();
      scopeButton(host).click();
      await settle();
      await pick(host, 'Site', 'other/other-site');
      await until(() => host.querySelector('.mw-row__ref')?.textContent === 'ENG-2', 'The other site lists its own tickets');
      await settle();
      reads.length = 0;
      if (answer === 'found') found.resolve(ticket(9, 'Late', TO_DO));
      else if (answer === 'moved') move.resolve(jiraDetail({ ...here, status: IN_PROGRESS }));
      else move.reject(new Error('Too late.'));
      await settle();
      await settle();
      assert(view.opens() === 0 && [...host.querySelectorAll('.mw-row__ref')].map(each => each.textContent).join() === 'ENG-2' && host.querySelector('.mw-list [role="alert"]') === null, `Nothing of the old site shows once it ${answer}`);
      assert(!reads.includes('connection'), 'Nor is it read again');
    }
    finally { view.dispose(); }
  }
}

async function loadsMoreFinishedTickets(): Promise<void> {
  const finished = [1, 2, 3].map(number => ticket(number, `Finished ${number}`, DONE, { completedAt: ago(number) }));
  let fail = true;
  let slow: PromiseWithResolvers<void> | null = null;
  let broken = true;
  const { held } = installJira({ tickets: [], bridge: {
    listJiraIssues: async (query, refresh) => {
      if (broken) { if (refresh) throw new Error('Jira could not be reached.'); return { issues: [], fetchedAt: null, error: null, nextPageToken: null }; }
      if (!query.completed) return { issues: [ticket(7, 'Still open', TO_DO), finished[0]], fetchedAt: ago(1), error: null, nextPageToken: null };
      if (query.nextPageToken === undefined) return { issues: finished.slice(0, 1), fetchedAt: ago(1), error: null, nextPageToken: 'next/token + value' };
      assert(query.nextPageToken === 'next/token + value', 'The next page is asked for as Jira named it');
      if (fail) { fail = false; throw new Error('That page could not be loaded.'); }
      await slow?.promise;
      return { issues: finished, fetchedAt: ago(1), error: null, nextPageToken: null };
    },
  } });
  const view = await mount('#/jira');
  const { host } = view;
  const listed = () => [...host.querySelectorAll('.mw-row__ref')].map(each => each.textContent).join();
  const done = () => filter(host, 'Status').textContent === 'Done' ? choose(host, 'Status', 'Any status') : choose(host, 'Status', 'Done');
  const more = () => button('Load more tickets', host);
  try {
    await until(() => host.querySelector('.mw-none')?.textContent?.includes('Jira could not be reached.') === true, 'A failed first read says why');
    broken = false;
    held.connections = [{ ...jiraConnection, state: 'error' }];
    notifyJiraChanged();
    await until(() => host.querySelector('.jira-out') !== null, 'The account signs out');
    held.connections = [jiraConnection];
    notifyJiraChanged();
    await until(() => listed() === 'ENG-7' && host.querySelector('.jira-out') === null, `Signing in again reads the tickets: ${listed()}`);

    await done();
    await until(() => listed() === 'ENG-1' && !more().disabled, 'Done lists the newest finished tickets');
    more().click();
    await until(() => host.querySelector('.mw-list > [role="alert"]')?.textContent === 'That page could not be loaded.', 'A page that fails says so');
    assert(listed() === 'ENG-1' && !more().disabled, 'What was listed stays, to try again');
    slow = Promise.withResolvers<void>();
    more().click();
    await settle();
    assert(button('Loading…', host).disabled, 'One page is asked for once');
    await done();
    await until(() => listed() === 'ENG-7', 'Finished tickets fold again');
    slow.resolve();
    await settle();
    await settle();
    assert(listed() === 'ENG-7' && (await statuses(host)).includes('Done1'), 'A late page does not join a list left behind');
    slow = null;
    await done();
    await until(() => host.querySelector('.mw-more') !== null && !more().disabled, 'Done starts from its first page');
    more().click();
    await until(() => listed() === 'ENG-1,ENG-2,ENG-3' && host.querySelector('.mw-more') === null, 'The last page ends the list');
  }
  finally { view.dispose(); }
}

/** A failing pull request's own task fixes it, unless the user takes that back in time. */
async function startsAFixWithUndo(): Promise<void> {
  const fixed: string[] = [];
  const day = { day: '2026-01-01', generatedAt: ago(1), items: [], calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {},
    waiting: [{ group: 'work', checks: 'failing', fixable: true, chore: false, item: { ref: 'pr:owner/repository#1', reason: 'unfinished', action: 'open', title: 'Change 1', why: 'Checks failing', target: { kind: 'PULL', repo: 'owner/repository', number: 1 } } }] };
  installBridge([row(1, { ciStatus: 'FAILING' }), row(2, { ciStatus: 'FAILING' })], { bridge: {
    getAgendaToday: async () => day as unknown as Awaited<ReturnType<Bridge['getAgendaToday']>>,
    fixAgendaItem: async ref => { fixed.push(ref); return day as unknown as Awaited<ReturnType<Bridge['fixAgendaItem']>>; },
  }, detail: () => ({ checkRuns: ['failing', 'cancelled', 'successful'].map(category => ({ name: category, category })) as PullRequestDetailDto['checkRuns'] }) });
  const view = await mount();
  try {
    await until(() => act(view.row(1)).textContent === 'Fix it', 'A pull request with a task that can fix it offers that');
    assert(act(view.row(2)).textContent === 'See why', 'Another only shows why');
    assert(getComputedStyle(act(view.row(1))).fontWeight === '400', 'Its buttons are not bold');
    element<HTMLButtonElement>('.mw-row__hit', view.row(1)).click();
    await until(() => view.host.querySelector('.mw-panel')?.querySelectorAll('.merge-check').length === 2, 'The details list a cancelled check with the failing ones, as the list counts it');
    const panel = element<HTMLElement>('.mw-panel', view.host);
    assert(button('1 passed', panel) !== undefined && panel.querySelector('.mw-panel__step') === null, 'The rest are one line, and the fix stands by the checks alone');
    const checks = element<HTMLElement>('[aria-label="Checks"]', panel);
    button('Fix it', checks).click();
    await settle();
    assert(act(view.row(1)).textContent === 'Undo' && button('Undo', checks) !== undefined, 'The fix in the details waits as the row’s own button');
    button('Undo', checks).click();
    await settle();
    act(view.row(1)).click();
    await settle();
    assert(act(view.row(1)).textContent === 'Undo' && view.row(1).querySelector('.mw-row__state')?.textContent === 'Starting the fix', 'It waits, with Undo in its place');
    act(view.row(1)).click();
    await settle();
    assert(act(view.row(1)).textContent === 'Fix it' && fixed.length === 0, 'Undo takes it back before anything happens');
    act(view.row(1)).click();
    await view.pass();
    await until(() => act(view.row(1)).textContent === 'Fix started', `Then it says so: ${act(view.row(1)).textContent}`);
    assert(fixed.join() === 'pr:owner/repository#1', `It ran once: ${fixed.join()}`);
  }
  finally { view.dispose(); }
}

const check = (name: string, category: PullRequestDetailDto['checkRuns'][number]['category'], remoteId: number): PullRequestDetailDto['checkRuns'][number] =>
  ({ remoteId, name, status: 'completed', conclusion: null, detailsUrl: null, source: 'job', startedAt: ago(14), completedAt: ago(10), category });
const CONFLICTS = ['src/main/java/catalog/CatalogFactory.java', 'src/main/java/client/HttpClientProvider.java'];
const STUCK = () => [row(33, { title: 'Reuse one HTTP client for every catalog', mergeable: false, mergeableState: 'dirty', additions: 51, deletions: 8 }),
  row(31, { title: 'Read partition statistics in batches', ciStatus: 'FAILING', failingChecks: ['build', 'lint'], additions: 214, deletions: 38 })];
const WHOLE = (number: number): Partial<PullRequestDetailDto> => ({
  changedFiles: 4, labels: [{ name: 'performance', color: '8957e5' }],
  body: 'Every catalog builds its own HTTP client today, so 40 catalogs keep 40 connection pools open. This shares one client and gives each catalog its own limits, set where it already sets its timeouts.\n\nThe old settings still work. A catalog that sets none of them gets the shared limits.\n\nCloses #12',
  reviewers: [{ login: 'riley', avatarUrl: null, state: 'COMMENTED' }, { login: 'sam', avatarUrl: null, state: 'PENDING' }],
  recentActivity: [timelineActivity({ actor: 'morgan', eventType: 'review_requested', timestamp: ago(6 * 24 * 60 + 5) }, { requestedReviewer: 'sam' }),
    timelineActivity({ actor: 'riley', eventType: 'commented', remoteId: 7, timestamp: ago(5 * 24 * 60), body: 'The shared limits look right to me.' }, { actorBot: true })],
  checkRuns: [...Array.from({ length: 36 }, (_, index) => check(`test ${index}`, 'successful', 100 + index)), ...number === 31 ? [check('build', 'failing', 1), check('lint', 'failing', 2)] : []],
});

/** What the pull request's parts write and read, each call with what it was given. */
function installStuck(rows = STUCK(), bridge: Partial<Bridge> = {}) {
  const calls: { operation: string; args: unknown[] }[] = [];
  const record = (operation: string, answer: unknown = undefined) => async (...args: unknown[]) => { calls.push({ operation, args }); return answer; };
  const seen = installBridge(rows, { detail: WHOLE, bridge: {
    fetchPrConflicts: record('conflicts', { baseRef: 'main', files: CONFLICTS }),
    findPullRequestTask: record('task', { workspaceId: 'workspace-1', taskId: 'dev' }),
    getAgentTask: async () => ({ state: 'OPEN', checkoutRemovedAt: null, developmentContinuationUnfinished: false, mutationClaim: null, version: 3 }),
    startAgentTurn: record('turn', { state: 'RUNNING', knownUnsent: false }),
    fetchGitHubIssuePreview: async () => ({ title: 'Too many open connections with many catalogs', state: 'open' }),
    fetchRepoUsers: async () => ['riley', 'sam', 'kim'].map(login => ({ login, avatarUrl: null, bot: false })),
    fetchRepoTeams: async () => ['owner/query-team'],
    fetchRepoLabels: async () => [{ name: 'performance', color: '8957e5' }, { name: 'client', color: '1f6feb' }],
    updatePrReviewer: record('reviewer'), updatePrMetadata: record('metadata'), updatePrTitle: record('title'), updatePrDescription: record('description'),
    convertPrToDraft: record('draft'), closePr: record('close'), rerunFailedPrChecks: record('rerun'),
    fetchPrDiffFiles: record('files', CONFLICTS.map(filename => ({ filename, additions: 12, deletions: 3 }))),
    ...bridge,
  } as unknown as Partial<Bridge> });
  return { calls, seen };
}
const made = (calls: { operation: string; args: unknown[] }[], operation: string) => JSON.stringify(calls.filter(call => call.operation === operation).map(call => call.args));
const part = (host: HTMLElement, name: string) => element<HTMLElement>(`.mw-panel [aria-label="${name}"]`, host, `The details have ${name}`);

async function saysWhatStopsAPull(): Promise<void> {
  const { calls, seen } = installStuck();
  const view = await mount();
  const { host } = view;
  try {
    assert(act(view.row(33)).textContent === 'See why', 'Without an offer from Home the row says why');
    act(view.row(33)).click();
    await until(() => host.querySelectorAll('.mw-stuck .merge-box__file').length === 2, 'Its details list the files that conflict');
    assert(view.opens() === 0 && window.location.hash === '#/work', 'It leaves My work where it is');
    assert(part(host, 'Conflicts').textContent?.startsWith('Conflicts with main') === true && made(calls, 'conflicts') === '[["owner/repository",33,"workspace-1"]]', `They are read once, in its workspace: ${made(calls, 'conflicts')}`);
    assert(![...host.querySelectorAll('.mw-panel button')].some(each => each.textContent === 'See why'), 'Nothing in the details leads to themselves');
    const opened = seen.filter(call => call.operation === 'detail');
    assert(opened.length === 1 && opened[0].args[3] === true && seen.every(call => call.operation !== 'refresh'), 'Looking reads what is stored and leaves it unviewed');
    button('Fix conflicts', part(host, 'Conflicts')).click();
    await until(() => part(host, 'Conflicts').textContent?.includes('Sent to the developer') === true, 'One click asks its own task');
    const [turn] = calls.filter(call => call.operation === 'turn').map(call => call.args[0] as { taskId: string; message: string; idempotencyKey: string });
    assert(turn.taskId === 'dev' && turn.idempotencyKey.startsWith('conflict-fix:') && turn.message.includes(`- ${CONFLICTS[0]}`), 'The request names the files');

    act(view.row(31)).click();
    await until(() => host.querySelectorAll('.mw-panel .merge-check').length === 2, 'The checks that failed are named, first');
    assert(host.querySelector('.mw-stuck') === null && part(host, 'Checks').getBoundingClientRect().top < part(host, 'About').getBoundingClientRect().top, 'They stand above what the change is about');
    assert(host.querySelectorAll('.mw-panel .merge-check').length === 2 && button('36 passed', part(host, 'Checks')) !== undefined, 'The ones that passed are a count');
    await until(() => part(host, 'Checks').querySelector('.sh-btn') !== null, 'They can be fixed');
    button('Fix', part(host, 'Checks')).click();
    await until(() => calls.filter(call => call.operation === 'turn').length === 2, 'That asks its task too');
    assert((calls.filter(call => call.operation === 'turn')[1].args[0] as { idempotencyKey: string }).idempotencyKey.startsWith('checks-fix:'), 'In the user’s own name');
    element<HTMLButtonElement>('[aria-label="Run the failed checks again"]', host).click();
    await until(() => made(calls, 'rerun') === '[["owner/repository",31,"workspace-1"]]', `They can be run again: ${made(calls, 'rerun')}`);
  }
  finally { view.dispose(); }
}

async function changesAPullInTheDetails(): Promise<void> {
  const { calls } = installStuck();
  const view = await mount();
  const { host } = view;
  const field = (selector: string, value: string) => changeInput(element<HTMLInputElement>(selector, host), value);
  try {
    element<HTMLButtonElement>('.mw-row__hit', view.row(33)).click();
    await until(() => host.querySelector('.mw-panel .pull-details') !== null, 'The details show');
    await settle();
    assert(part(host, 'About').textContent?.includes('Every catalog builds its own HTTP client') === true, 'They say what the change is about');
    assert(part(host, 'Reviewers').textContent?.includes('No answer for 6 days') === true, `A reviewer who has not answered shows for how long: ${part(host, 'Reviewers').textContent}`);
    await until(() => part(host, 'Linked').textContent?.includes('Too many open connections') === true, 'The issue it closes is linked');

    button('Edit title', host).click();
    await settle();
    field('.mw-panel .pr-title-editor textarea', 'Share one HTTP client');
    await settle();
    button('Save', element('.pr-title-editor', host)).click();
    await until(() => host.querySelector('.mw-panel h2')?.textContent === 'Share one HTTP client', 'A new title shows');
    assert(made(calls, 'title') === '[["owner/repository",33,"Share one HTTP client","workspace-1"]]', `It is sent through the workspace: ${made(calls, 'title')}`);

    button('Edit description', host).click();
    await settle();
    field('.mw-panel .pr-description-editor textarea', 'One client for all.');
    await settle();
    button('Save', element('.pr-description-editor', host)).click();
    await until(() => made(calls, 'description') === '[["owner/repository",33,"One client for all.","workspace-1"]]', `So is the description: ${made(calls, 'description')}`);
    await until(() => part(host, 'About').textContent?.includes('One client for all.') === true, 'It shows in place');

    button('Add reviewers', host).click();
    await until(() => host.querySelectorAll('.pr-people-picker [role="option"]').length === 4, 'People and teams are offered');
    document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(host.querySelector('.pr-people-picker') === null && host.querySelector('.mw-panel') !== null, 'Escape closes the list, not the details');
    button('Add reviewers', host).click();
    await until(() => host.querySelectorAll('.pr-people-picker [role="option"]').length === 4, 'They are offered again');
    [...host.querySelectorAll<HTMLButtonElement>('.pr-people-picker [role="option"]')].find(each => each.getAttribute('aria-label') === 'kim')?.click();
    await settle();
    button('Save changes', host).click();
    await until(() => part(host, 'Reviewers').textContent?.includes('kim') === true && host.querySelector('.pr-people-picker') === null, 'Someone new is asked');
    button('Ask riley to review again', host).click();
    await until(() => calls.filter(call => call.operation === 'reviewer').length === 2, 'Another look is asked for');
    assert(made(calls, 'reviewer') === '[["owner/repository",33,"kim",true,"workspace-1"],["owner/repository",33,"riley",true,"workspace-1"]]', `Each names one person: ${made(calls, 'reviewer')}`);

    await until(() => !button('Add labels', host).disabled, 'One change is saved at a time');
    button('Add labels', host).click();
    await until(() => host.querySelectorAll('.pr-people-picker [role="option"]').length === 2, 'Labels are offered');
    [...host.querySelectorAll<HTMLButtonElement>('.pr-people-picker [role="option"]')].find(each => each.getAttribute('aria-label') === 'client')?.click();
    await until(() => part(host, 'Labels').textContent?.includes('client') === true, 'A label is added');
    assert(made(calls, 'metadata') === '[["owner/repository",33,{"labels":["performance","client"]},"workspace-1"]]', `It keeps the others: ${made(calls, 'metadata')}`);

    button('Status: Open', host).click();
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.status-menu__list [role="menuitemradio"]')].find(each => each.textContent === 'Draft')?.click();
    await until(() => made(calls, 'draft') === '[["owner/repository",33,"workspace-1"]]', 'Its status is changed where it shows');

    [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .home-fold__row')].find(each => each.textContent?.startsWith('Files'))?.click();
    await until(() => host.querySelectorAll('.mw-panel .home-files > li').length === 2, 'The changed files open in place');
    [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .home-fold__row')].find(each => each.textContent?.startsWith('Activity'))?.click();
    await until(() => host.querySelector('.mw-panel .decision-timeline')?.textContent?.includes('The shared limits look right to me.') === true, 'So does what happened on it');
    const body = element<HTMLElement>('.mw-panel__body', host);
    host.style.right = 'auto';
    for (const width of [1200, 900, 480]) {
      host.style.width = `${width}px`;
      await settle();
      assert(body.scrollWidth <= body.clientWidth, `Nothing runs past the edge at ${width}px: ${body.scrollWidth}/${body.clientWidth}`);
    }
    assert(view.opens() === 0, 'None of it left My work');
  }
  finally { view.dispose(); }
}

/** The list hears of new commits and checks before the stored details do. */
async function readsAgainWhatTheListKnowsBetter(): Promise<void> {
  const { seen } = installStuck([row(33, { updatedAt: ago(1), mergeableState: 'dirty' })]);
  const stored = window.bridge.fetchPullRequestDetailByRef;
  window.bridge.fetchPullRequestDetailByRef = async (...args) => ({ ...await stored(...args), updatedAt: ago(600), mergeableState: 'clean', body: 'Old words' });
  const view = await mount();
  try {
    element<HTMLButtonElement>('.mw-row__hit', view.row(33)).click();
    await until(() => view.host.querySelector('.mw-panel .mw-stuck') !== null && part(view.host, 'About').textContent?.includes('Every catalog') === true, 'The newer details take the place of the stored ones');
    const reads = seen.filter(call => call.operation === 'refresh');
    assert(JSON.stringify(reads.map(call => call.args)) === '[["owner/repository",33,null,null,"workspace-1"]]', `The host is asked once, and not as if it was opened: ${JSON.stringify(reads)}`);
  }
  finally { view.dispose(); }
}

const STEPS: IssueStatusDto[] = [{ name: 'Todo', category: 'planned' }, { name: 'In progress', category: 'started' }, { name: 'Done', category: 'completed' }];
const issueOf = (number: number, extra: Partial<Issue> = {}): Issue => ({
  id: number, epicId: `ISSUE:github.com:${number}`, number, title: 'Too many open connections with many catalogs', author: 'lee', authorAvatarUrl: '', htmlUrl: `https://github.com/owner/repository/issues/${number}`,
  body: 'With 40 catalogs the server keeps about 4,000 sockets open and the proxy starts to refuse new ones. A shared client with a limit for each catalog would be enough for us.\n\nSteps:\n\n1. Add 40 catalogs.\n2. Run one query on each.\n3. Count the open sockets.',
  labels: ['bug', 'client'], assignees: ['morgan'], commentCount: 2, createdAt: ago(61 * 24 * 60), updatedAt: ago(number), status: 'In progress', ...extra,
});
const wrote = (actor: string, body: string, minutes: number, remoteId: number, bot = false): WorkspaceIssueTimelineEventDto => {
  const { eventType, ...event } = timelineActivity({ actor, eventType: 'commented', remoteId, timestamp: ago(minutes), body }, { actorBot: bot });
  return { ...event, event: eventType };
};

/** Issues as the workspace stores them: a closed one is no longer stored, and is read from its server. */
function installIssues({ issues = [issueOf(12)], refreshedAt = ago(1), rows = [], tasks = [], bridge = {} }: { issues?: Issue[]; refreshedAt?: string; rows?: PullRequestDto[]; tasks?: AgentTaskDto[]; bridge?: Partial<Bridge> } = {}) {
  const calls: { operation: string; args: unknown[] }[] = [];
  const held = { issues, all: issues };
  const standing: IssueStandingDto = { status: STEPS[1], choices: STEPS, milestone: null, parent: null, children: [],
    pullRequests: [{ repository: 'owner/repository', number: 33, title: 'Reuse one HTTP client for every catalog', url: 'https://github.com/owner/repository/pull/33', state: 'open' }] };
  let stored: WorkspaceIssueDetailDto = { repositoryId: 1, issueNumber: 12, currentType: null, availableTypes: [], refreshedAt, standing, timeline: [
    wrote('morgan', 'I will look at it this week.', 9 * 24 * 60, 1), wrote('lee', 'Is a limit for each catalog still planned? We would use it right away.', 120, 2), wrote('stale', 'This issue has been quiet.', 60, 3, true)] };
  const record = (operation: string, args: unknown[]) => { calls.push({ operation, args }); };
  const patch = (number: number, next: Partial<Issue>) => { held.issues = held.issues.map(each => each.number === number ? { ...each, ...next } : each); };
  const seen = installBridge(rows, { tasks, detail: WHOLE, bridge: {
    fetchWorkspaceIssueAttention: async () => ({ etag: null, snapshot: { repositoryId: 1, repository: { owner: 'owner', repo: 'repository' }, issues: held.issues, page: 0, pageSize: 50, totalIssues: held.issues.length, hasMore: false, syncedAt: null } }),
    fetchWorkspaceIssue: async (_workspace, number) => held.issues.find(each => each.number === number) ?? null,
    fetchWorkspaceIssuePreview: async (...args) => {
      record('preview', args);
      const found = held.all.find(each => each.number === args[1]) ?? issueOf(args[1]);
      return { ...found, state: 'closed', pullRequest: false };
    },
    fetchWorkspaceIssueDetail: async () => stored,
    refreshWorkspaceIssueDetail: async (...args) => { record('refresh', args); stored = { ...stored, refreshedAt: ago(0) }; return stored; },
    getWorkspaceMetadata: async () => ({ repositoryId: 1, repository: { owner: 'owner', repo: 'repository' }, contributors: [], labels: [{ name: 'bug', color: 'd73a4a' }, { name: 'client', color: '1f6feb' }], topics: [], contributorsSyncedAt: null, labelsTopicsSyncedAt: null }),
    fetchRepoUsers: async () => ['kim', 'morgan'].map(login => ({ login, avatarUrl: null, bot: false })),
    fetchRepoLabels: async () => ['bug', 'client', 'performance'].map(name => ({ name, color: '1f6feb' })),
    commentWorkspaceIssue: async (...args) => {
      record('comment', args);
      const created = wrote('morgan', args[2], 0, 50);
      stored = { ...stored, timeline: [...stored.timeline, created] };
      return created;
    },
    updateWorkspaceIssueStatus: async (...args) => {
      record('status', args);
      const status = STEPS.find(each => each.name === args[2]) ?? STEPS[0];
      const next = { ...standing, status };
      stored = { ...stored, standing: next };
      if (status.category === 'completed') held.issues = held.issues.filter(each => each.number !== args[1]);
      else if (held.issues.some(each => each.number === args[1])) patch(args[1], { status: status.name });
      else held.issues = [...held.issues, { ...issueOf(args[1]), status: status.name }];
      return next;
    },
    updateWorkspaceIssueMetadata: async (...args) => { record('metadata', args); patch(args[1], { assignees: args[2], labels: args[3] }); return { assignees: args[2], labels: args[3] }; },
    fetchPrConflicts: async () => ({ baseRef: 'main', files: CONFLICTS }),
    findPullRequestTask: async () => ({ workspaceId: 'workspace-1', taskId: 'dev' }),
    getAgentTask: async () => ({ state: 'OPEN', checkoutRemovedAt: null, developmentContinuationUnfinished: false, mutationClaim: null, version: 3 }),
    openInAppBrowser: async (...args) => { record('browser', args); },
    ...bridge,
  } as Partial<Bridge> });
  return { calls, seen };
}

async function readsAndAnswersAnIssue(): Promise<void> {
  const { calls } = installIssues();
  const view = await mount();
  const { host } = view;
  try {
    assert(act(view.row(12)).textContent === 'Start task', 'An issue without a task offers to start one');
    element<HTMLButtonElement>('.mw-row__hit', view.row(12)).click();
    await until(() => host.querySelector('.mw-panel [aria-label="Newest comment"] .mw-ask') !== null, 'Its details show what was said last');
    const facts = element<HTMLElement>('.mw-facts', host);
    assert(facts.querySelector('.status-menu__button')?.textContent === 'In progress' && button('Start task', facts) !== undefined && facts.textContent?.includes('Opened 2 months ago') === true, `Where it stands is first, with its next step: ${facts.textContent}`);
    assert(part(host, 'About').textContent?.includes('about 4,000 sockets open') === true && button('Show all', part(host, 'About')) !== undefined, 'It says what it is about, the rest behind a link');
    const newest = part(host, 'Newest comment');
    assert(newest.querySelector('.mw-ask__head > span')?.textContent === 'lee' && !newest.textContent?.includes('has been quiet'), 'A person’s words come before a bot’s');
    assert(part(host, 'Linked').textContent?.includes('Reuse one HTTP client') === true && part(host, 'Labels').textContent?.includes('client') === true && part(host, 'Assignees').textContent?.includes('morgan') === true, 'What it is tied to and who it is for follow');
    assert(calls.length === 0, `All of it was stored: ${JSON.stringify(calls)}`);

    const box = element<HTMLTextAreaElement>('textarea[aria-label="Reply to lee"]', newest, 'The box names who it answers');
    assert(button('Comment', newest).disabled, 'Nothing is sent without words');
    changeInput(box, 'Yes, it is in the next release.');
    await settle();
    button('Comment', newest).click();
    await until(() => part(host, 'Newest comment').querySelector('.mw-ask__head > span')?.textContent === 'morgan', 'The comment shows as the newest');
    assert(made(calls, 'comment') === '[["workspace-1",12,"Yes, it is in the next release."]]', `It is posted once: ${made(calls, 'comment')}`);
    assert(part(host, 'Newest comment').querySelector<HTMLTextAreaElement>('textarea')?.value === '', 'Words that were sent leave the box');

    button('Activity', host).click();
    await until(() => host.querySelectorAll('.mw-panel .issue-comment').length === 4, 'What happened opens in place');
    const body = element<HTMLElement>('.mw-panel__body', host);
    host.style.right = 'auto';
    for (const width of [1200, 900, 480]) {
      host.style.width = `${width}px`;
      await settle();
      assert(body.scrollWidth <= body.clientWidth, `Nothing runs past the edge at ${width}px: ${body.scrollWidth}/${body.clientWidth}`);
    }
    assert(view.opens() === 0, 'None of it left My work');
  }
  finally { view.dispose(); }
}

async function changesAnIssueInTheDetails(): Promise<void> {
  let refuse = false;
  const { calls } = installIssues();
  const save = window.bridge.updateWorkspaceIssueMetadata;
  window.bridge.updateWorkspaceIssueMetadata = async (...args) => { if (refuse) throw new Error('You cannot change this issue.'); return save(...args); };
  const view = await mount();
  const { host } = view;
  const listed = () => [...host.querySelectorAll('.mw-row__ref')].some(each => each.textContent === 'repository #12');
  const pick = async (list: string, name: string) => {
    await until(() => host.querySelector(`.mw-panel [aria-label="${list}"]:enabled`) !== null, 'One change is saved at a time');
    button(list, host).click();
    await until(() => host.querySelector('.pr-people-picker [role="option"]') !== null, `${list} offers choices`);
    [...host.querySelectorAll<HTMLButtonElement>('.pr-people-picker [role="option"]')].find(each => each.getAttribute('aria-label') === name || each.textContent?.includes(name))?.click();
  };
  const status = async (from: string, to: string) => {
    await until(() => host.querySelector(`.mw-panel [aria-label="Status: ${from}"]:enabled`) !== null, `It is ${from}`);
    button(`Status: ${from}`, host).click();
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.status-menu__list [role="menuitemradio"]')].find(each => each.textContent === to)?.click();
    await until(() => host.querySelector(`.mw-panel [aria-label="Status: ${to}"]`) !== null, `It becomes ${to}`);
  };
  try {
    element<HTMLButtonElement>('.mw-row__hit', view.row(12)).click();
    await pick('Add labels', 'performance');
    await until(() => part(host, 'Labels').textContent?.includes('performance') === true, 'A label is added');
    await pick('Add assignees', 'kim');
    await until(() => part(host, 'Assignees').textContent?.includes('kim') === true, 'Someone else is assigned');
    assert(made(calls, 'metadata') === '[["workspace-1",12,["morgan"],["bug","client","performance"]],["workspace-1",12,["morgan","kim"],["bug","client","performance"]]]', `Each keeps the others: ${made(calls, 'metadata')}`);
    refuse = true;
    await pick('Add labels', 'bug');
    await until(() => host.querySelector('.mw-panel .mw-error')?.textContent === 'Could not update the issue. You cannot change this issue.', 'A refused change says why');
    assert(part(host, 'Labels').textContent?.includes('bug') === true, 'It leaves the labels as they were');

    await status('In progress', 'Todo');
    assert(listed(), 'Another step keeps it in the list');
    await status('Todo', 'Done');
    await until(() => !listed(), 'A closed issue leaves the list');
    await settle();
    assert(host.querySelector('.mw-panel h2')?.textContent === 'Too many open connections with many catalogs', 'Its details stay, so the click can be taken back');
    assert(![...host.querySelectorAll('.mw-panel button')].some(each => each.textContent === 'Start task'), 'Nothing starts on a closed issue');
    await status('Done', 'In progress');
    await until(listed, 'Opened again, it is back in the list');
    assert(made(calls, 'status') === '[["workspace-1",12,"Todo",null],["workspace-1",12,"Done",null],["workspace-1",12,"In progress",null]]', `Each change is sent once: ${made(calls, 'status')}`);
    element<HTMLButtonElement>('[aria-label="Close the details"]', host).click();
    await settle();
    assert(host.querySelector('.mw-panel') === null, 'They still close');
  }
  finally { view.dispose(); }
}

/** The list hears of a change before the stored events do, and an issue of a repository nobody watches is stored nowhere. */
async function readsWhatIsNotStored(): Promise<void> {
  const authored: AuthoredIssueDto = { repo: 'other/library', number: 5, title: 'Name the limit in the error', htmlUrl: 'https://github.com/other/library/issues/5', labels: [], assignees: [], commentCount: 0, createdAt: ago(900), updatedAt: ago(300) };
  const { calls } = installIssues({ refreshedAt: ago(600), bridge: {
    fetchAuthoredIssues: async () => [authored],
    fetchGitHubIssuePreview: async (...args) => {
      calls.push({ operation: 'read', args });
      return { ...issueOf(5, { title: authored.title, htmlUrl: authored.htmlUrl, labels: ['good first issue'], body: 'The error should say which limit was hit.' }), state: 'open', pullRequest: false };
    },
  } });
  const view = await mount();
  const { host } = view;
  try {
    element<HTMLButtonElement>('.mw-row__hit', view.row(12)).click();
    await until(() => calls.some(call => call.operation === 'refresh'), 'Older events are read again');
    await settle();
    assert(made(calls, 'refresh') === '[["workspace-1",12]]', `Once: ${made(calls, 'refresh')}`);

    const other = [...host.querySelectorAll<HTMLElement>('.mw-row')].find(each => each.querySelector('.mw-row__ref')?.textContent === 'library #5');
    assert(other !== undefined, 'An issue opened elsewhere is listed');
    element<HTMLButtonElement>('.mw-row__hit', other).click();
    await until(() => host.querySelector('.mw-panel [aria-label="About"]')?.textContent?.includes('which limit was hit') === true, 'Its details are read from GitHub');
    assert(made(calls, 'read') === '[["other","library",5]]', `By its repository: ${made(calls, 'read')}`);
    assert(host.querySelector('.mw-panel textarea, .mw-panel [aria-label="Add labels"], .mw-panel [aria-label="Assignees"], .mw-panel .status-menu') === null, 'It can only be read, and says nothing it does not know');
    button('Open', element('.mw-panel__bar', host)).click();
    await until(() => made(calls, 'browser') === '[["https://github.com/other/library/issues/5"]]', `Open leads to its page: ${made(calls, 'browser')}`);
  }
  finally { view.dispose(); }
}

const SHARING = () => ({ ...previewTask('workspace-1', 'dev'), title: 'Share the HTTP client', issueSource: { issueId: 12, number: 12 }, pullRequest: { number: 33, title: 'Reuse one HTTP client for every catalog', state: 'open', draft: false } }) as unknown as AgentTaskDto;

/** An issue's own tab lists it by its name; its pull request, and what stops that, are in its details. */
async function showsThePullAnIssueWaitsOn(): Promise<void> {
  installIssues({ rows: [STUCK()[0]], tasks: [SHARING()] });
  const view = await mount();
  const { host } = view;
  try {
    button('Issues', host).click();
    await until(() => host.querySelector('.mw-row') !== null, 'The issue is listed');
    element<HTMLButtonElement>('.mw-row__hit', view.row(12)).click();
    await until(() => host.querySelectorAll('.mw-stuck .merge-box__file').length === 2 && host.querySelector('.mw-panel [aria-label="Newest comment"]') !== null, 'What stops its pull request shows with the issue');
    assert(element('.mw-stuck', host).getBoundingClientRect().top < part(host, 'About').getBoundingClientRect().top, 'What needs the user is first');
    assert(host.querySelectorAll('.mw-panel h2').length === 1 && element('.mw-panel h2', host).textContent?.startsWith('Too many') === true, 'The issue is what it is about');
    const linked = part(host, 'Linked').textContent ?? '';
    assert(!linked.includes('Reuse one HTTP client') && linked.includes('Share the HTTP client'), `The pull request above is not listed again: ${linked}`);
  }
  finally { view.dispose(); }
}

/** With the work list open, or a web page beside the app, a title still reads and nothing runs past the edge. */
async function fitsANarrowWindow(): Promise<void> {
  const long = 'Push down aggregations over nested columns when every partition has statistics for the projected fields';
  installBridge([row(1, { title: long, latestActivity: said('riley', long, 1) }), row(2, { title: long, ...READY }), row(3, { title: long, requestedReviewers: ['sam', 'riley'], updatedAt: ago(300 * 24 * 60) })]);
  const view = await mount();
  try {
    for (const width of [1100, 900, 760, 480]) {
      view.host.style.right = 'auto';
      view.host.style.width = `${width}px`;
      for (const open of [false, true]) {
        if (open) element<HTMLButtonElement>('.mw-row__hit', view.row(1)).click();
        await settle();
        const list = element<HTMLElement>('.mw-list', view.host);
        const state = `${width}px${open ? ' with details' : ''}`;
        assert(list.scrollWidth <= list.clientWidth, `The list scrolls sideways at ${state}: ${list.scrollWidth}/${list.clientWidth}`);
        for (const each of view.host.querySelectorAll<HTMLElement>('.mw-row')) {
          const title = element('.mw-row__title .mw-cut', each).getBoundingClientRect().width;
          assert(title >= 120, `A title reads at ${state}, not ${Math.round(title)}px of it`);
          const edge = each.getBoundingClientRect().right;
          assert([...each.children].every(part => part.getBoundingClientRect().right <= edge + 1), `A row keeps its parts inside at ${state}`);
        }
        if (open) element<HTMLButtonElement>('.mw-row__hit', view.row(1)).click();
      }
    }
  }
  finally { view.dispose(); }
}

const ASKED: AppNotice = {
  delivery: 'INTERRUPT', deliveryReason: '', id: 'question:turn-1', kind: 'QUESTION', taskId: 'task-47', workspaceId: 'workspace-1', turnId: 'turn-1', reviewId: null, title: 'Cap the retry delay',
  pullRequest: 'owner/repository#47', pullRequestTitle: 'Stop doubling the retry wait', changes: null, laneId: 'claude', occurredAt: ago(18), repository: 'owner/repository',
  message: 'The wait now stops at 30 seconds.', check: { read: 'read-1' },
  report: { delivery: 'INTERRUPT', deliveryReason: '', state: 'WAITING', noticeId: 'question:turn-1', target: null, sourceTurnId: 'turn-1', outcome: null, evidence: [], ruleActions: [], assessment: 'Riley’s comment is fixed and answered.' },
} as unknown as AppNotice;
const RUNS: RunningTask = { id: 'task-47', workspaceId: 'workspace-1', title: ASKED.title, repository: 'owner/repository', kind: 'TASK', targetId: 'task-47', status: 'WAITING', startedAt: ago(40), expiresAt: null,
  pullRequestNumber: 47, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false };
const TASK_47 = { ...previewTask('workspace-1', 'task-47'), title: ASKED.title, pullRequest: { number: 47, title: 'Stop doubling the retry wait', state: 'open', draft: false } } as AgentTaskDto;

/** My work with an agent's notice on #47, and what the user does with it. */
function installAsk(notice: AppNotice, options: string[], bridge: Partial<Bridge> = {}) {
  const calls: { operation: string; args: unknown[] }[] = [];
  installBridge([row(47, { title: 'Stop doubling the retry wait', additions: 64, deletions: 9 })], { tasks: [TASK_47], notices: [notice], bridge: {
    listRunningTasks: async () => [RUNS],
    readNoticeDigests: async () => [{ noticeId: notice.id, host: 'GitHub', pull: null, review: null, options, asked: 'Fix what riley asked for, then tell me what is left.',
      report: 'The wait now stops at 30 seconds, and the log names the client.\n\nThe tests pass.', answer: 'The wait now stops at 30 seconds, and the log names the client.\n\nThe tests pass.' }],
    readAgentHistory: async () => ({ events: [], firstSequence: null, lastSequence: null, beforeCursor: null, afterCursor: null, latestSequence: 0 }),
    readAgentPendingApprovals: async () => [{ approvalId: 'a1', taskId: 'task-47', turnId: 'turn-1', occurredAt: ago(1), expiresAt: new Date(Date.now() + 12 * 60_000).toISOString(), title: 'Pull a test image',
      detail: '{"command":"docker pull registry.example.com/mirror-test:12","description":"It needs the network to download one test image."}', approvalKind: 'COMMAND', scope: [], sandboxed: false,
      availableDecisions: ['ALLOW_ONCE', 'ALLOW_FOR_TASK', 'DENY'], actionable: true }],
    getAssistantSuggestion: async () => null,
    sendWordsToTask: async (...args: unknown[]) => { calls.push({ operation: 'send', args }); return { queued: false }; },
    resolveAgentApproval: async (...args: unknown[]) => { calls.push({ operation: 'resolve', args }); return {}; },
    removeAppNotice: async (...args: unknown[]) => { calls.push({ operation: 'remove', args }); },
    ...bridge,
  } as unknown as Partial<Bridge> });
  return calls;
}

const tasksPill = (host: HTMLElement) => element<HTMLButtonElement>('.task-pill', host, 'The tasks show beside the bar');
/** Opens the task's own card in the corner. */
async function openCorner(host: HTMLElement): Promise<HTMLElement> {
  await until(() => host.querySelector('.task-pill') !== null, 'The task shows in the corner');
  tasksPill(host).click();
  await settle();
  element<HTMLButtonElement>('.task-pop__row', host, 'It is listed').click();
  await until(() => host.querySelector('.task-pop[aria-label="Cap the retry delay"]') !== null, 'Its card opens');
  await settle();
  return element<HTMLElement>('.task-pop', host);
}
const said47 = (card: ParentNode) => [...card.querySelectorAll('.small-card__words > p')].map(each => each.textContent).join(' | ');

async function answersAnAgentInTheDetails(): Promise<void> {
  const show = showPage();
  let moved = true;
  const calls = installAsk(ASKED, ['Ask riley to review #47 again.'], { sendWordsToTask: async (...args: unknown[]) => {
    calls.push({ operation: 'send', args });
    return { queued: false, moved: moved ? 'sam pushed a commit after this was asked' : null };
  } } as Partial<Bridge>);
  const view = await mount('#/work', false, [ASKED]);
  const { host } = view;
  const card = () => element('.mw-panel .small-card', host, 'The details show what the agent asks');
  const sent = () => calls.filter(call => call.operation === 'send').map(call => call.args);
  try {
    await until(() => view.row(47).querySelector('.mw-act')?.textContent === 'Answer', 'The row offers to answer');
    act(view.row(47)).click();
    await until(() => host.querySelectorAll('.mw-panel .assistant-drawer').length === 2, 'What was asked and answered is behind it');
    assert(document.activeElement === card().querySelector('textarea'), 'Answer puts the caret in its field');
    assert(card().querySelector('.small-card__line')?.textContent === 'Claude needs your decision18m ago', `It says who asks since when: ${card().querySelector('.small-card__line')?.textContent}`);
    assert(said47(card()) === 'Ask riley to review #47 again? | Riley’s comment is fixed and answered.', `The step it proposes is the question: ${said47(card())}`);
    assert(card().getBoundingClientRect().top > element('.mw-facts', host).getBoundingClientRect().bottom, 'It is under where the pull request stands');
    const fold = [...card().querySelectorAll<HTMLButtonElement>('.assistant-drawer__head')][1];
    const [label, arrow] = [element('.assistant-drawer__label', fold), element<SVGElement>('.assistant-drawer__chevron', fold)].map(each => each.getBoundingClientRect());
    const edge = element('textarea', card()).getBoundingClientRect();
    assert(Math.abs(label.left - edge.left) <= 1 && Math.abs(arrow.right - edge.right) <= 1, `Its label starts where the question does and its arrow is at the end: ${label.left} ${edge.left} ${arrow.right} ${edge.right}`);
    fold.click();
    await settle();
    assert(card().querySelector('.assistant-drawer__body')?.textContent?.includes('the log names the client') === true, 'A fold opens under itself');

    let corner = await openCorner(host);
    assert(corner.querySelector('.small-card') === null && corner.querySelector('.small-card__beside')?.textContent === 'Its question is open in the detailsAnswer it', `The corner does not ask it twice: ${corner.textContent}`);
    button('Answer it', corner).click();
    await settle();
    assert(host.querySelector('.task-pop') === null && document.activeElement === card().querySelector('textarea'), 'It goes to the field there');

    button('Go ahead', card()).click();
    await settle();
    assert(card().textContent === 'You decidedUndo · 5sAsk riley to review #47 again?Go aheadClaude gets your answer in 5s', `The answer waits: ${card().textContent}`);
    button('Undo · 5s', card()).click();
    await settle();
    assert(sent().length === 0 && button('Go ahead', card()) !== null, 'Undo takes it back before anything is sent');

    // Its card closes before the wait ends, and the answer still goes.
    button('Go ahead', card()).click();
    await settle();
    element<HTMLButtonElement>('[aria-label="Close the details"]', host).click();
    await view.pass();
    assert(JSON.stringify(sent().map(([task, words, , read]) => [task, words, read])) === '[["task-47","Ask riley to review #47 again.","read-1"]]', `It sends the agent's own words, on the read shown: ${JSON.stringify(sent())}`);
    corner = await openCorner(host);
    assert(corner.querySelector('[role="alert"]')?.textContent === 'sam pushed a commit after this was asked. Nothing was sent.', `With the details closed, the corner asks it, and says why nothing went: ${corner.textContent}`);
    moved = false;
    button('Send anyway', corner).click();
    await view.pass();
    assert(sent().length === 2 && sent()[1][3] === undefined, 'The next one goes anyway');
    assert(corner.querySelector('.small-card')?.textContent?.startsWith('Sent') === true && corner.querySelector('.small-card textarea') === null, `Sent, it does not ask again: ${corner.querySelector('.small-card')?.textContent}`);
  }
  finally { view.dispose(); show(); }
}

async function answersATaskFromItsCard(): Promise<void> {
  const show = showPage();
  try {
    // Several answers: the first is picked, and the user's own words take its place.
    const asks = { ...ASKED, id: 'question:turn-2', message: 'Keep the old wait behind a setting, or remove it?' };
    let calls = installAsk(asks, ['Keep it behind a setting', 'Remove it']);
    let view = await mount('#/work', false, [asks]);
    try {
      const corner = await openCorner(view.host);
      await until(() => corner.querySelectorAll('[role="radio"]').length === 2, 'It offers both answers');
      assert(said47(corner).startsWith(asks.message) && corner.querySelector('[role="radio"][aria-checked="true"]')?.textContent?.startsWith('Keep it behind a setting') === true, 'Its own question leads, with its pick chosen');
      assert(![...corner.querySelectorAll('button')].some(each => each.textContent === 'Open task'), 'The arrow over it already opens the task');
      const field = element<HTMLTextAreaElement>('textarea', corner);
      changeInput(field, 'Keep it until March');
      await settle();
      assert(corner.querySelector('[role="radio"][aria-checked="true"]') === null, 'Typing unpicks them');
      field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true }));
      await settle();
      assert(corner.querySelector('.small-card')?.textContent?.startsWith('You answered in your own wordsUndo · 5s') === true, `⌘↵ sends them: ${corner.querySelector('.small-card')?.textContent}`);
      await view.pass();
      assert(calls.find(call => call.operation === 'send')?.args[1] === 'Keep it until March', 'With just those words');
    }
    finally { view.dispose(); }

    const approval = { ...ASKED, id: 'approval:a1', kind: 'APPROVAL' as const, expiresAt: new Date(Date.now() + 12 * 60_000).toISOString() };
    calls = installAsk(approval, []);
    view = await mount('#/work', false, [approval]);
    try {
      const corner = await openCorner(view.host);
      await until(() => corner.querySelector('.home-approval__what') !== null, 'It shows what would run');
      assert(said47(corner) === 'Let Claude run a command outside the sandbox? | It needs the network to download one test image.', `An approval asks in one line, with why: ${said47(corner)}`);
      button('Allow once', corner).click();
      await settle();
      assert(calls.length === 0 && corner.querySelector('.small-card textarea, .small-card .is-primary') === null, 'It waits with Undo, and nothing else can be clicked');
      await view.pass();
      assert(JSON.stringify(calls[0]?.args.slice(0, 2)) === '["a1","ALLOW_ONCE"]' || JSON.stringify(calls[0]?.args.slice(0, 2)) === '["a1","ALLOW"]', `Then it is allowed: ${JSON.stringify(calls)}`);
    }
    finally { view.dispose(); }

    const finished = { ...ASKED, id: 'finished:turn-3', kind: 'TURN_FINISHED' as const, delivery: 'PASSIVE' as const, report: null };
    calls = installAsk(finished, []);
    view = await mount('#/work', false, [finished]);
    try {
      const corner = await openCorner(view.host);
      await until(() => corner.querySelector('.assistant-drawer') !== null, 'The report is behind its first sentence');
      assert(corner.querySelector('.small-card__line')?.textContent?.startsWith('Claude finished') === true, `It says who finished: ${corner.textContent}`);
      changeInput(element<HTMLTextAreaElement>('textarea', corner), 'Now cap the log too');
      await settle();
      assert(button('Send', corner) !== null && ![...corner.querySelectorAll('button')].some(each => each.textContent === 'Mark read'), 'Words for the next change can be sent');
      changeInput(element<HTMLTextAreaElement>('textarea', corner), '');
      await settle();
      button('Mark read', corner).click();
      await view.pass();
      assert(JSON.stringify(calls) === '[{"operation":"remove","args":["finished:turn-3",true]}]', `Mark read lets the report go, once: ${JSON.stringify(calls)}`);
    }
    finally { view.dispose(); }
  }
  finally { show(); }
}

export function run() {
  return runScenarios([
    ['answers an agent in the details', answersAnAgentInTheDetails],
    ['answers a task from its card', answersATaskFromItsCard],
    ['starts a fix with Undo', startsAFixWithUndo],
    ['says what stops a pull request, with its fix', saysWhatStopsAPull],
    ['changes a pull request in the details', changesAPullInTheDetails],
    ['reads again what the list knows better', readsAgainWhatTheListKnowsBetter],
    ['reads and answers an issue', readsAndAnswersAnIssue],
    ['changes an issue in the details', changesAnIssueInTheDetails],
    ['reads an issue that is not stored', readsWhatIsNotStored],
    ['shows the pull request an issue waits on', showsThePullAnIssueWaitsOn],
    ['fits a narrow window', fitsANarrowWindow],
    ['moves tickets from the list', movesTicketsFromTheList],
    ['reads and answers a ticket', readsAndAnswersATicket],
    ['connects Jira and signs in again', connectsAndSignsInAgain],
    ['picks the board, sprint and person tickets come from', picksWhereTicketsComeFrom],
    ['ignores answers from the site left behind', ignoresTheSiteLeftBehind],
    ['loads more finished tickets', loadsMoreFinishedTickets],
    ['groups and filters by status', groupsAndFiltersByStatus],
    ['filters by when it last changed', filtersByWhenItLastChanged],
    ['merges once after its wait, with Undo', mergesOnceAfterItsWait],
    ['refuses what changed and retries', refusesWhatChangedAndRetries],
    ['keeps each pull request’s account and commit', keepsEachPullsAccountAndRevision],
    ['replies where it was asked', repliesWhereItWasAsked],
  ]);
}

/** One of everything the page shows, with names as long as real ones. */
export async function showPreview(): Promise<void> {
  const long = 'Push down aggregations over nested columns when every partition has statistics for the projected fields';
  const running = (id: string, number: number, title: string): AgentTaskDto => ({ ...previewTask('workspace-1', id), title, mutationClaim: { kind: 'TURN', ownerId: 'turn', acquiredAt: ago(6) },
    pullRequest: { number, title, state: 'open', draft: false } });
  installBridge([
    row(24, { title: 'Stop doubling the retry wait after an hour', latestActivity: said('riley', 'Can the wait stop at 30 seconds? Ten minutes is long for a client that polls.', 24, 'review_thread'), reviewDecision: 'CHANGES_REQUESTED', additions: 214, deletions: 38 }),
    row(31, { title: long, ciStatus: 'FAILING', failingChecks: ['build', 'lint'] }),
    row(33, { title: 'Reuse one HTTP client for every catalog', mergeable: false, mergeableState: 'dirty' }),
    row(35, { title: 'Read partition statistics in batches' }),
    row(42, { title: 'Improve query planning', ...READY }), row(43, { title: 'Reduce repeated metadata reads', ...READY }),
    ...Array.from({ length: 9 }, (_, index) => row(60 + index, { title: index === 0 ? long : `Keep column order in the reader, part ${index}`, requestedReviewers: ['sam', 'riley', 'kim', 'lee'].slice(0, index % 5) })),
    row(80, { title: 'Add query diagnostics', draft: true }), row(81, { title: 'Try the new planner rule', draft: true }),
    ...Array.from({ length: 12 }, (_, index) => row(1000 + index * 1500, { title: `Handle empty result sets ${index}`, state: 'merged', mergedAt: ago(1000 + index * 1500) })),
    row(9000, { title: 'Split the scheduler', state: 'closed' }),
  ], {
    tasks: [running('task-1', 35, 'Read partition statistics in batches')],
    detail: number => number === 24 ? { recentActivity: [THREAD(), timelineActivity({ actor: 'sam', eventType: 'commented', remoteId: 7, timestamp: ago(90), body: 'Does this need a config flag, or is the new limit fine for everyone?' })],
      reviewers: [{ login: 'riley', avatarUrl: null, state: 'CHANGES_REQUESTED' }, { login: 'sam', avatarUrl: null, state: 'PENDING' }] as PullRequestDetailDto['reviewers'],
      checkRuns: Array.from({ length: 14 }, (_, index) => ({ name: `check ${index}`, category: 'successful' })) as PullRequestDetailDto['checkRuns'] } : {},
  });
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const view = await mount();
  element<HTMLButtonElement>('.mw-row__hit', view.row(24)).click();
  await until(() => view.host.querySelector('.mw-panel textarea') !== null, 'The details show');
  await settle();
}

/** A pull request that is stuck beside the list: on conflicts, on its checks while someone is asked to review, or with everything open. */
export async function showStuck(which: 'conflicts' | 'checks' | 'open'): Promise<void> {
  asking?.();
  document.body.innerHTML = '';
  const hide = showPage();
  installStuck();
  localStorage.removeItem('shifting.home-folds');
  resetFolds();
  const view = await mount();
  asking = () => { view.dispose(); hide(); };
  element<HTMLButtonElement>('.mw-row__hit', view.row(which === 'checks' ? 31 : 33)).click();
  await until(() => view.host.querySelector(which === 'checks' ? '.mw-panel .merge-check' : '.mw-stuck .merge-box__file') !== null, 'The details show');
  await settle();
  if (which === 'checks') button('Add reviewers', view.host).click();
  if (which === 'open') {
    view.host.querySelectorAll<HTMLButtonElement>('.mw-panel .home-fold__row').forEach(each => each.click());
    await settle();
    const body = element<HTMLElement>('.mw-panel__body', view.host);
    body.scrollTop = body.scrollHeight;
  }
  await settle();
}

/** An issue beside the list: at its top, at its end with its activity open, or with a pull request that is stuck. */
export async function showIssue(which: 'top' | 'end' | 'pull'): Promise<void> {
  asking?.();
  document.body.innerHTML = '';
  const hide = showPage();
  installIssues({ issues: [issueOf(12), issueOf(14, { title: 'Say which limit was hit', status: 'Todo' })], ...which === 'pull' ? { rows: [STUCK()[0]], tasks: [SHARING()] } : {} });
  localStorage.removeItem('shifting.home-folds');
  resetFolds();
  const view = await mount();
  asking = () => { view.dispose(); hide(); };
  if (which === 'pull') { button('Issues', view.host).click(); await settle(); }
  element<HTMLButtonElement>('.mw-row__hit', view.row(12)).click();
  await until(() => view.host.querySelector('.mw-panel [aria-label="Newest comment"] .mw-ask') !== null, 'The details show');
  if (which === 'end') {
    button('Activity', view.host).click();
    await until(() => view.host.querySelector('.mw-panel .issue-comment') !== null, 'What happened shows');
    const body = element<HTMLElement>('.mw-panel__body', view.host);
    body.scrollTop = body.scrollHeight;
  }
  await settle();
}

/** The Jira tab with a ticket beside it, signed out, or before an account is connected. */
export async function showJira(which: 'list' | 'out' | 'start'): Promise<void> {
  document.body.innerHTML = '';
  const long = 'Push down aggregations over nested columns when every partition has statistics for the projected fields';
  installJira({
    connections: which === 'start' ? [] : [{ ...jiraConnection, state: which === 'out' ? 'error' : 'connected' }],
    tickets: [ticket(11, 'Keep column names after a rename', IN_PROGRESS, { assignee: { accountId: 'me', displayName: 'Alex Chen', avatarUrl: null } }), ticket(12, long, IN_REVIEW), ticket(13, 'Reduce repeated metadata reads', IN_REVIEW),
      ticket(14, 'Read nested types', TO_DO), ticket(15, long, TO_DO, { type: 'Bug' }), ticket(16, 'Support an upper bound', IN_PROGRESS), ticket(17, 'Handle empty partitions', DONE, { completedAt: ago(17) })],
    tasks: [TASKED('task-11', '11', 51, 'merged'), TASKED('task-12', '12', 52, 'open'), TASKED('task-13', '13', 53, 'open'), { ...TASKED('task-16', '16', 56, 'open'), mutationClaim: { kind: 'TURN', ownerId: 'turn', acquiredAt: ago(6) } }],
    rows: [row(51, { state: 'merged', mergedAt: ago(3) }), row(52, { requestedReviewers: ['sam'] }), row(53, { reviewDecision: 'CHANGES_REQUESTED', latestActivity: said('riley', 'Can this read one partition at a time?', 13, 'review_thread') }), row(56)],
  });
  const view = await mount('#/jira');
  if (which === 'list') {
    element<HTMLButtonElement>('.mw-row__hit', ticketRow(view.host, 'ENG-12')).click();
    await until(() => view.host.querySelector('.mw-panel .jira-comments textarea') !== null, 'The ticket shows');
  }
  await settle();
}

let asking: (() => void) | undefined;

/** What an agent asks: in the details, in the corner, in both, with several answers, for approval, once it finished, or while it works. */
export async function showAsk(which: 'details' | 'corner' | 'both' | 'answers' | 'sent' | 'approval' | 'finished' | 'working'): Promise<void> {
  asking?.();
  document.body.innerHTML = '';
  const hide = showPage();
  const id = which === 'approval' ? 'approval:a1' : `${which === 'finished' ? 'finished' : 'question'}:${which}`;
  const notice: AppNotice = { ...ASKED, id, ...which === 'approval' ? { kind: 'APPROVAL', expiresAt: new Date(Date.now() + 12 * 60_000).toISOString() } : which === 'finished' ? { kind: 'TURN_FINISHED', delivery: 'PASSIVE', report: null }
    : which === 'answers' ? { message: 'Keep the old wait behind a setting, or remove it?' } : {} };
  const step = (sequence: number, argv: string, state: string): AgentEventEnvelope => ({ schemaVersion: 2, eventId: `step-${sequence}`, sequence, taskId: 'task-47', turnId: 'turn-1', occurredAt: ago(20 - sequence),
    source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: `step-${sequence}`, providerEventId: null }, type: 'command',
    payload: { state, argv: [argv], output: null, exitCode: state === 'COMPLETED' ? 0 : null, truncated: false, cwd: '.', durationMs: null, actions: [{ kind: 'OTHER', name: null, path: null, query: null }], description: null } } as AgentEventEnvelope);
  const working = which === 'working';
  const events = [step(1, 'git log -3', 'COMPLETED'), step(2, 'mvn -pl client test', 'COMPLETED'), step(3, 'git push', working ? 'STARTED' : 'COMPLETED')];
  installAsk(notice, which === 'answers' ? ['Keep it behind a setting', 'Remove it'] : ['Ask riley to review #47 again.'], {
    readAppNotices: async () => ({ notices: working ? [] : [notice] }), listRunningTasks: async () => [{ ...RUNS, status: working ? 'RUNNING' : which === 'finished' ? 'COMPLETED' : 'WAITING', startedAt: ago(4) }],
    readAgentHistory: async () => ({ events, firstSequence: 1, lastSequence: 3, beforeCursor: null, afterCursor: null, latestSequence: 3 }),
  } as unknown as Partial<Bridge>);
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const view = await mount('#/work', false, working ? [] : [notice]);
  asking = () => { view.dispose(); hide(); };
  if (['details', 'both', 'answers', 'sent'].includes(which)) {
    await until(() => view.row(47).querySelector('.mw-act') !== null, 'The row says what the agent asks');
    act(view.row(47)).click();
  }
  if (which === 'sent') { await until(() => view.host.querySelector('.mw-panel .is-primary') !== null, 'It asks'); button('Go ahead', view.host).click(); }
  if (!['details', 'answers', 'sent'].includes(which)) await openCorner(view.host);
  await settle();
  (document.activeElement as HTMLElement | null)?.blur();
}
