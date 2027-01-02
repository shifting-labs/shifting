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
import { GitMerge } from 'lucide-react';
import { flushSync } from 'react-dom';
import '../../index.css';
import { assert, button, changeInput, controlTimers, element, otherKey, press, runScenarios, settle, showPage, takeBack, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { PREVIEW_CATALOG, previewTask } from '../../agents/fixtures/previewBridge';
import { forgetCached } from '../../dataCache';
import { ZOOM_REFERENCE } from '../../githubReference';
import { jiraConnection, jiraDetail, jiraIssue, jiraPage } from '../../jira/fixtures/jira';
import { TicketNotes } from '../../jira/JiraHost';
import { JiraTicketLayer } from '../../jira/JiraScreen';
import { jiraRoute, notifyJiraChanged, type JiraChange, type JiraChoice, type JiraConnection, type JiraIssue, type JiraIssueDetail, type JiraQuery, type JiraSprint } from '../../jira/contracts';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { AppNotice } from '../../notices/contracts';
import { pr, prDetail, timelineActivity, timelineComment } from '../../pulls/fixtures/pullRequest';
import { sendMerge } from '../../pulls/merges';
import type { AgentTaskDto, AuthoredIssueDto, Bridge, IssueStandingDto, IssueStatusDto, PullRequestDetailDto, PullRequestDto, UserProfileDto, WorkspaceDto, WorkspaceIssueDetailDto, WorkspaceIssueTimelineEventDto } from '../../types';
import type { Issue } from '../../workspaces/IssueRow';
import { ZoomAsPage } from '../../Zoom';
import { resetFolds } from '../foldState';
import { HOLD_MS, forgetHolds, forgetKept, hold } from '../hold';
import HoldToasts from '../HoldToasts';
import { forgetShown } from '../lastShown';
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
    return prDetail({ id: number, repo, number, title: found?.title ?? '', author: 'morgan', headSha: 'shown-head', createdAt: ago(3 * 24 * 60), additions: found?.additions ?? 0, deletions: found?.deletions ?? 0,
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
async function mount(hash = '#/work', remembered = false) {
  forgetCached('');
  forgetKept('my-work-page');
  forgetHolds();
  forgetShown();
  if (!remembered) ['shifting:jira-site', 'shifting:jira-lists', 'shifting:jira-pins', 'shifting:my-work-jira-hidden'].forEach(key => localStorage.removeItem(key));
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
  flushSync(() => view.root.render(<><div className="app-content" style={{ height: '100%', minWidth: 0 }}><WorkPage github /></div><TicketNotes /><HoldToasts onPage={route => { window.location.hash = route; }} /></>));
  await until(() => view.host.querySelector('.mw-row, .mw-none:not(:empty), .jira-news__row, .jira-news__none, .jira-start, .slate-state') !== null, 'The page draws');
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
    /** Some time goes by on the page's clock. */
    later: (ms: number) => { skipped += ms; },
    /** A row has said what its action did for as long as it does. */
    told: async () => { skipped += 900; await new Promise(resolve => setTimeout(resolve, 950)); },
    dispose: () => { window.removeEventListener(ZOOM_REFERENCE, onOpen); timers.restore(); Date.now = clock; view.dispose(); },
  };
}

const act = (each: HTMLElement) => element<HTMLButtonElement>('.mw-act', each, 'The row has its button');
/** What a step's button does when it is pressed now; while its action waits or runs its first words only keep its room. */
const offers = (step: HTMLButtonElement) => step.getAttribute('aria-label') ?? step.textContent;
const stateOf = (each: HTMLElement) => element('.mw-row__state', each).textContent;
const filter = (host: HTMLElement, name: string) => element<HTMLButtonElement>(`.mw-strip [aria-label^="${name}: "]`, host);
/** The choices of one of the filters, with its menu left open. */
async function choices(host: HTMLElement, name: string): Promise<HTMLButtonElement[]> {
  if (filter(host, name).getAttribute('aria-expanded') !== 'true') press(filter(host, name));
  await settle();
  return [...host.querySelectorAll<HTMLButtonElement>('.mw-filter__menu .slate-menu__item')];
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
    assert(heads(host).join() === 'Needs you1,Ready to merge1,In review1,Draft1,Merged1,Closed1', `The list follows the same order: ${heads(host).join()}`);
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

    await finding(host, 'nothing has these words');
    assert(host.querySelector('.mw-row, .mw-none') === null && host.querySelector('.mw-list .slate-state')?.textContent === 'Nothing matches “nothing has these words”Clear', `Words that nothing has say so, with a way back: ${host.querySelector('.mw-list')?.textContent}`);
    button('Clear', element('.mw-list', host)).click();
    await settle();
    assert(host.querySelector('.mw-find') === null && heads(host).length === 6, 'Which shows everything again');

    const ways = () => [...host.querySelectorAll<HTMLButtonElement>('.mw-list .slate-state button')];
    await choose(host, 'Repository', 'owner/other');
    assert(host.querySelectorAll('.mw-row').length === 1 && filter(host, 'Repository').textContent === 'other', 'One repository leaves its own work');
    await finding(host, 'change 1');
    assert(ways().map(each => each.textContent).join() === 'All repositories1,“change”1,Clear', `What hides the rest is named with what it would bring: ${ways().map(each => each.textContent).join()}`);
    ways()[0].click();
    await settle();
    const found = element<HTMLInputElement>('.mw-find input', host);
    assert(host.querySelectorAll('.mw-row').length === 1 && filter(host, 'Repository').textContent !== 'other' && found.value === 'change 1' && document.activeElement === found,
      `One way lets go of that one filter; the words and the caret stay: ${found.value}`);
    found.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    await choose(host, 'Repository', 'owner/other');
    button('All repositories', host).click();
    await settle();
    assert(host.querySelectorAll('.mw-row').length === 4, 'Clearing brings the rest back');
  }
  finally { dispose(); }
}

/** Nothing is called empty before it was read. What could not be read says why, until it was read once; a later read that fails says nothing. */
async function saysWhatItCouldNotRead(): Promise<void> {
  const rows = [row(1), row(2, READY)];
  installBridge(rows);
  const { fetchAttentionPrs, fetchWorkspaceIssueAttention } = window.bridge;
  let refuse = true, reads = 0;
  const refused = async () => { throw new Error('The helper on this Mac did not answer.'); };
  window.bridge.fetchAttentionPrs = async (...args) => { reads++; return refuse ? refused() : fetchAttentionPrs(...args); };
  window.bridge.fetchWorkspaceIssueAttention = refused;
  const { host, dispose } = await mount();
  const said = () => [...host.querySelectorAll('.mw-list .slate-state')].map(each => each.textContent).join(' | ');
  try {
    await until(() => said() === 'Couldn’t load your workThe helper on this Mac did not answer.Try again', `With nothing to show, the page says why: ${said()}`);
    refuse = false;
    button('Try again', host).click();
    await until(() => host.querySelectorAll('.mw-row').length === 2, 'Trying again reads it');
    assert(said() === 'Couldn’t load your issuesThe helper on this Mac did not answer.Try again', `What is still missing says so over the rest: ${said()}`);
    window.bridge.fetchWorkspaceIssueAttention = fetchWorkspaceIssueAttention;
    button('Try again', host).click();
    await until(() => said() === '', 'Until that is read too');
    refuse = true;
    const before = reads;
    window.dispatchEvent(new Event('shifting:pr-attention-updated'));
    await until(() => reads > before, 'A later read');
    await settle();
    assert(said() === '' && host.querySelectorAll('.mw-row').length === 2, `One that fails by itself changes nothing: ${said()}`);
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
    const merge = () => act(view.row(42)), states = () => stateOf(view.row(42));
    const box = merge().getBoundingClientRect(), same = () => { const { left, width } = merge().getBoundingClientRect(); return left === box.left && width === box.width; };
    merge().click();
    await settle();
    assert(offers(merge()) === 'Undo' && states() === 'Merging in 5s' && same(), `A click waits, with Undo in the same box: ${offers(merge())} ${states()}`);
    view.later(160);
    merge().click();
    await settle();
    assert(offers(merge()) === 'Undo', 'The second press of a double click still means Merge');
    await takeBack(merge());
    assert(offers(merge()) === 'Merge' && states() === 'Approved' && same() && calls.length === 0, `Undo takes it back before anything is sent: ${offers(merge())} ${states()}`);
    merge().click();
    await view.pass();
    await until(() => refreshed > 0, 'A merge refreshes the list');
    assert(JSON.stringify(mergeCalls(calls).map(call => call.args)) === '[[42,"owner/repository",42,"default","shown-head","workspace-1"]]', `The merge names the commit shown and the workspace: ${JSON.stringify(mergeCalls(calls))}`);
    assert(states() === 'Merged' && !merge().checkVisibility({ visibilityProperty: true }) && view.row(42).querySelector('.mw-row__state .lucide-check') !== null, `It says so, and nothing is left to press: ${states()}`);
    assert(calls.filter(call => call.operation === 'refresh').length === 2, 'The pull request is read again before and after');
    assert(view.opens() === 0 && view.host.querySelector('.mw-panel') === null, 'Merging opens nothing');
  }
  finally { window.removeEventListener('shifting:pr-attention-updated', onRefresh); view.dispose(); }
}

/** What waits on a click is one list for the window. A merge asked for on its card on Home shows in its row, with its Undo, and the row asks for no second one. */
async function showsAMergeAskedForOnHome(): Promise<void> {
  const calls = installBridge([row(42, READY), row(43, READY)], { merge: async number => { if (number === 43) throw new Error('Branch protection changed'); } });
  const view = await mount();
  const merge = () => act(view.row(42)), states = () => stateOf(view.row(42));
  const onHome = (number = 42) => hold(`wait:pr:owner/repository#${number}`, { pending: 'Merging', done: 'Merge requested', icon: GitMerge }, { pull: `owner/repository#${number}`, verdict: `Change ${number}`, itemKey: `repository#${number}`, by: 'Your pull request' },
    async () => { throw new Error('Branch protection changed'); });
  try {
    onHome();
    await until(() => states() === 'Merging in 5s', 'Its row says so');
    assert(offers(merge()) === 'Undo' && offers(act(view.row(43))) === 'Merge', `With Undo, and only that row: ${offers(merge())} ${offers(act(view.row(43)))}`);
    await takeBack(merge());
    assert(offers(merge()) === 'Merge' && states() === 'Approved', `Which takes back that very one: ${states()}`);
    onHome();
    await view.pass();
    await until(() => view.row(42).querySelector('.mw-row__note.is-error')?.textContent === 'Merging failed. Branch protection changed', 'Its row says why it failed');
    // Longer than a toast waits for something else to say it.
    await new Promise(resolve => setTimeout(resolve, 120));
    assert(away() === null && offers(merge()) === 'Merge', `And no toast says it too: ${away()}`);
    merge().click();
    await view.pass();
    await until(() => mergeCalls(calls).length === 1, 'From there it can be asked for again');

    act(view.row(43)).click();
    await view.pass();
    await until(() => view.row(43).querySelector('.mw-row__note.is-error') !== null, 'One asked for here fails');
    onHome(43);
    await settle();
    assert(stateOf(view.row(43)) === 'Merging in 5s' && offers(act(view.row(43))) === 'Undo', `Tried again on Home, the row says that, and offers no second one: ${stateOf(view.row(43))} ${offers(act(view.row(43)))}`);
  }
  finally { view.dispose(); }
}

/**
 * A merged row says so where it was for a moment, and longer while a hand is at work in the list. Then it goes, and the folded group it goes to lights up.
 * The details say the same as the row all the way.
 */
async function followsAMergeToItsGroup(): Promise<void> {
  const rows = [row(42, READY), row(43, { ...READY, updatedAt: ago(90) }), row(5, { state: 'merged', mergedAt: ago(5) })];
  installBridge(rows, { merge: async number => { rows[0] = row(number, { state: 'merged', mergedAt: ago(0) }); } });
  const view = await mount();
  const { host } = view;
  const listed = () => [...host.querySelectorAll('.mw-row:not([data-leaving]) .mw-row__ref')].map(each => each.textContent?.split('#')[1]).join();
  const lit = () => element('[data-row="merged"]', host).getAnimations().some(each => (each.effect as KeyframeEffect).getKeyframes().some(frame => String(frame.backgroundColor ?? '').includes('--selection-fill')));
  const move = () => view.row(43).dispatchEvent(new PointerEvent('pointermove', { bubbles: true }));
  try {
    await until(() => heads(host).join() === 'Ready to merge2,Merged1', 'Two can be merged');
    element<HTMLButtonElement>('.mw-row__hit', view.row(42)).click();
    await until(() => host.querySelector('.mw-panel .mw-step') !== null, 'The details offer the step too');
    const panel = () => element<HTMLElement>('.mw-panel__step', host);
    button('Merge', panel()).click();
    await settle();
    assert(stateOf(view.row(42)) === 'Merging in 5s' && panel().querySelector('.mw-says')?.textContent === 'Merging in 5s' && offers(act(view.row(42))) === 'Undo', 'Pressed in the details, both say when it merges');
    move();
    await view.pass();
    await until(() => stateOf(view.row(42)) === 'Merged' && host.querySelector('.mw-panel__step .mw-says')?.textContent === 'Merged', 'Both say that it did');
    assert(heads(host)[0] === 'Ready to merge2' && listed() === '42,43', `The row keeps its place meanwhile: ${heads(host).join()}`);
    move();
    await view.told();
    assert(listed() === '42,43' && stateOf(view.row(42)) === 'Merged' && !lit(), `And for as long as the hand works in the list: ${listed()} ${stateOf(view.row(42))}`);
    view.row(43).dispatchEvent(new PointerEvent('pointerout', { bubbles: true, relatedTarget: document.body }));
    await until(() => heads(host).join() === 'Ready to merge1,Merged2', 'Then it goes to its group');
    assert(listed() === '43' && lit(), `Which lights up: ${listed()}`);
  }
  finally { view.dispose(); }
}

/** A merge on the pull request's own page shows in its row and its details before anything is read again, and leaves nothing to do for one that still waits here. */
async function hearsOfAMergeOnItsPage(): Promise<void> {
  const merged = new Set<number>();
  const calls = installBridge([row(42, READY), row(43, READY)], { detail: number => merged.has(number) ? { state: 'merged', mergedAt: ago(0) } : {} });
  const view = await mount();
  const { host } = view;
  const mergesOnItsPage = (number: number) => sendMerge({ id: number, number }, async () => { merged.add(number); return { merged: true, sha: null, queued: false, autoMergeEnabled: false, localQueued: false, message: '' }; });
  try {
    element<HTMLButtonElement>('.mw-row__hit', view.row(43)).click();
    await until(() => host.querySelector('.mw-panel .mw-step') !== null, 'The details offer to merge it');
    const { fetchPullRequestDetailByRef: read } = window.bridge;
    window.bridge.fetchPullRequestDetailByRef = () => new Promise(() => {});
    await mergesOnItsPage(43); await settle();
    assert(heads(host).join() === 'Ready to merge1,Merged1' && element('.mw-panel .status-menu__button', host).textContent === 'Merged' && host.querySelector('.mw-panel .mw-step') === null,
      `Row and details know at once: ${heads(host).join()}, ${host.querySelector('.mw-panel .status-menu__button')?.textContent}`);
    assert(element('.mw-panel .mw-facts', host).textContent?.includes('Merged now') === true, `and when: ${host.querySelector('.mw-panel .mw-facts')?.textContent}`);
    window.bridge.fetchPullRequestDetailByRef = read;
    act(view.row(42)).click(); await settle();
    await mergesOnItsPage(42);
    await view.pass();
    await until(() => stateOf(view.row(42)) === 'Merged', `One that waited here has merged too: ${stateOf(view.row(42))}`);
    assert(mergeCalls(calls).length === 0 && view.row(42).querySelector('[role="alert"]') === null, 'It is not sent again, and is no failure');
  }
  finally { view.dispose(); }
}

/** A key where the keyboard is, as long as nobody holds it down. */
const key = (name: string, more: KeyboardEventInit = {}) => { (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true, ...more })); };

/** ↑ and ↓ go from row to row and the details follow. What the list knows and what was read before stand there at once. */
async function goesDownTheListWithTheKeys(): Promise<void> {
  const rows = [row(1, { latestActivity: said('riley', 'Can the wait stop at 30 seconds?', 1), additions: 214, deletions: 38 }), row(2, READY), row(3, READY), row(4, { additions: 12, deletions: 3 })];
  installBridge(rows, { detail: number => ({ body: `What change ${number} is for.`, recentActivity: number === 1 ? [THREAD()] : [] }), merge: async number => { rows[number - 1] = row(number, { state: 'merged', mergedAt: ago(0) }); } });
  const stored = window.bridge.fetchPullRequestDetailByRef;
  let gate: PromiseWithResolvers<void> | null = null, refuse = false;
  const reads: number[] = [];
  window.bridge.fetchPullRequestDetailByRef = async (...args) => {
    reads.push(args[1]);
    await gate?.promise;
    if (refuse) throw new Error('The helper on this Mac did not answer.');
    return stored(...args);
  };
  const view = await mount();
  const { host } = view;
  const onRow = () => document.activeElement?.closest('.mw-row')?.querySelector('.mw-row__ref')?.textContent?.split('#')[1] ?? null;
  const panel = () => element<HTMLElement>('.mw-panel', host);
  const details = () => `${host.querySelector('.mw-panel h2')?.textContent}: ${host.querySelector('.mw-about')?.textContent ?? host.querySelector('.mw-ghost')?.getAttribute('aria-label') ?? ''}`;
  try {
    key('ArrowDown');
    await settle();
    assert(onRow() === '1' && host.querySelector('.mw-panel') === null, `The keys start at the first row, and open nothing: ${onRow()}`);
    key('ArrowUp');
    assert(onRow() === '1', 'They stay at the end of the list');
    element<HTMLButtonElement>('.mw-row__hit', view.row(1)).click();
    await until(() => details() === 'Change 1: What change 1 is for.', 'Its details open');
    const frame = panel();

    gate = Promise.withResolvers();
    key('ArrowDown');
    await settle();
    assert(onRow() === '2' && panel() === frame && view.row(2).matches('.is-on') && !view.row(1).matches('.is-on'), `The next row, in the next group, has the keys and the fill: ${onRow()}`);
    assert(details() === 'Change 2: ' && panel().querySelector('.mw-facts')?.textContent?.startsWith('Open') === true, `What the list knows is there at once, with nothing in the way: ${details()} ${panel().querySelector('.mw-facts')?.textContent}`);
    await until(() => details() === 'Change 2: Loading the details', 'Quiet lines show where the text will be once it takes a moment');
    key('ArrowUp');
    await settle();
    assert(details() === 'Change 1: What change 1 is for.' && reads.at(-1) === 1, `What was read before is there at once, and read again behind it: ${details()} ${reads.join()}`);
    gate.resolve(); gate = null;
    await settle();
    key('ArrowDown');
    await settle();
    assert(details() === 'Change 2: What change 2 is for.', 'So is what arrived after the user went on');

    // Held down, only the row moves until the key rests.
    reads.length = 0;
    key('ArrowDown', { repeat: true });
    key('ArrowDown', { repeat: true });
    await settle();
    assert(onRow() === '4' && view.row(4).matches('.is-on') && details().startsWith('Change 2') && reads.length === 0, `The rows go by and the details wait: ${onRow()} ${details()} ${reads.join()}`);
    await until(() => details() === 'Change 4: What change 4 is for.', 'They follow where it rests');
    assert(reads.join() === '4', `Rows passed by are not read: ${reads.join()}`);

    // ⌘↵ presses the row's own button, and the row that leaves gives the keys to the one that takes its place.
    key('ArrowUp');
    key('ArrowUp');
    await settle();
    // In a box over the page the keys are the box's, also while nothing in it has the keyboard.
    const had = document.activeElement as HTMLElement, box = document.body.appendChild(document.createElement('dialog'));
    box.showModal();
    for (const [name, metaKey] of [['Enter', true], ['Escape', false]] as const) document.body.dispatchEvent(new KeyboardEvent('keydown', { key: name, metaKey, bubbles: true, cancelable: true }));
    await settle();
    const under = `${stateOf(view.row(2))}, details ${host.querySelector('.mw-panel') === null ? 'closed' : 'open'}`;
    box.remove();
    had.focus();
    assert(under === 'Approved, details open', `What lies under a box hears none of its keys: ${under}`);
    key('Enter', { metaKey: true });
    await settle();
    assert(onRow() === '2' && stateOf(view.row(2)) === 'Merging in 5s', `The row's button was pressed: ${onRow()} ${stateOf(view.row(2))}`);
    await view.pass();
    await until(() => stateOf(view.row(2)) === 'Merged', 'It merges');
    await view.told();
    await until(() => heads(host).join() === 'Needs you1,Ready to merge1,In review1,Merged1', 'And goes to its group');
    await settle();
    assert(onRow() === '3' && details().startsWith('Change 2'), `The keys are on the row that took its place, and the details stay on what was merged: ${onRow()} ${details()}`);
    key('ArrowDown');
    await settle();
    assert(onRow() === '3' && details().startsWith('Change 3'), `The first press shows that one: ${onRow()} ${details()}`);

    // Words being written keep the keys, and closing gives them back to the row.
    refuse = true;
    key('ArrowUp');
    await until(() => host.querySelector('.mw-panel textarea') !== null, 'The first row asks for a reply');
    element<HTMLTextAreaElement>('.mw-panel textarea', host).focus();
    key('ArrowDown');
    await settle();
    assert(details().startsWith('Change 1') && document.activeElement?.tagName === 'TEXTAREA', 'In the reply the arrows move the caret');
    key('Escape');
    key('Escape');
    await settle();
    assert(host.querySelector('.mw-panel') === null && onRow() === '1', `Escape twice closes the details, back on the row: ${onRow()}`);

    // A first read that fails says why, once, with a way on.
    forgetShown();
    key('ArrowDown');
    document.activeElement?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await until(() => host.querySelector('.mw-panel [role="alert"]')?.textContent?.startsWith('Couldn’t load the details') === true, 'A read that fails says so');
    assert(details() === 'Change 3: ' && panel().querySelector('.mw-facts')?.textContent?.startsWith('Open') === true, `What the list knows stays over it: ${details()}`);
    refuse = false;
    button('Try again', panel()).click();
    await until(() => details() === 'Change 3: What change 3 is for.', 'Trying again reads it');
  }
  finally { view.dispose(); }
}

/** The Jira tab's list has the same keys, in the order it shows its tickets. */
async function goesDownTheTicketsWithTheKeys(): Promise<void> {
  installJira({ tickets: [ticket(1, 'Read nested types', TO_DO), ticket(2, 'Reduce metadata calls', IN_REVIEW), ticket(3, 'Keep column names', IN_PROGRESS)],
    news: { 1: [change('COMMENT', 1, { actor: SAM, text: 'Should nulls match?' })] } });
  const view = await mount('#/jira');
  const { host } = view;
  const on = () => document.activeElement?.closest<HTMLElement>('.jira-news__row')?.dataset.ticket ?? null;
  const shown = () => host.querySelector('.mw-panel h2')?.textContent ?? null;
  try {
    await until(() => listed(host) === 'ENG-1,ENG-3,ENG-2', `What changed comes first, then by status: ${listed(host)}`);
    key('ArrowDown');
    await settle();
    assert(on() === 'ENG-1' && shown() === null && host.querySelector('.jira-news__dot.is-on') !== null, `The keys start at the first ticket: ${on()}`);
    ticketRow(host, 'ENG-1').querySelector<HTMLButtonElement>('.jira-news__hit')?.click();
    await until(() => shown() === 'Read nested types' && host.querySelector('.jira-news__dot.is-on') === null, 'Its details open, and it is looked at');
    key('ArrowDown');
    await settle();
    assert(on() === 'ENG-3' && shown() === 'Keep column names', `The next one in the next group: ${on()} ${shown()}`);
    key('ArrowDown', { repeat: true });
    await settle();
    assert(on() === 'ENG-2' && shown() === 'Keep column names', 'Held down, the details wait');
    await until(() => shown() === 'Reduce metadata calls', 'And follow');
    key('Escape');
    await settle();
    assert(shown() === null && on() === 'ENG-2', `Escape closes them, and the keys stay on the ticket: ${on()}`);
    await finding(host, 'nothing has these words');
    assert(host.querySelector('.mw-list')?.textContent === 'Nothing matches “nothing has these words”Clear', `Words that no ticket has say so, with a way back: ${host.querySelector('.mw-list')?.textContent}`);
    button('Clear', element('.mw-list', host)).click();
    await until(() => listed(host) === 'ENG-1,ENG-3,ENG-2', 'Which lists them again');
  }
  finally { view.dispose(); }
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
    await until(() => told().startsWith(`Merging failed. ${says}`), `The row says why: ${says}`);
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
    await until(() => stateOf(view.row(43)) === 'Merged', 'The same button tries again');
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
    await until(() => stateOf(view.row(44)) === 'Merge requested', 'A branch with a queue reports the request');
    assert(JSON.stringify(mergeCalls(calls).map(call => call.args)) === '[[44,"owner/repository",44,"when-ready","shown-head",{"accountId":7}]]', 'It goes through its own account');
    await until(() => view.row(45).querySelector('[role="alert"]')?.textContent === 'Merging failed. Could not load the pull request', 'One without a known commit fails on its own row');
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

/** What the reply box, or a question in the details, says of a reply on its way or sent. */
const replies = (host: HTMLElement) => host.querySelector('.mw-panel .comment-box .card-acting')?.textContent ?? [...host.querySelectorAll('.mw-panel .mw-ask__head > [role="status"]')].map(each => each.textContent).join();
/** What waits or ended while nothing on the page shows it. */
const away = () => document.querySelector('.hold-toast:not([data-leaving])')?.textContent ?? null;

/** A reply waits with Undo and keeps its words. Then its question says that it was sent, and the box goes on to the next one. */
async function repliesWhereItWasAsked(): Promise<void> {
  const first = THREAD(), other = timelineActivity({ actor: 'sam', eventType: 'commented', remoteId: 7, timestamp: ago(90), body: 'Does this need a config flag?' });
  const rows = [row(46, { latestActivity: said('riley', 'Can the wait stop at 30 seconds?', 40, 'review_thread') })];
  let activity = [first, other];
  const calls = installBridge(rows, { detail: () => ({ recentActivity: activity }),
    bridge: { replyToReviewComment: async (...args) => {
      calls.push({ operation: 'reply', args });
      if (calls.filter(call => call.operation === 'reply').length === 1) throw new Error('GitHub did not answer in time');
      return prDetail({ repo: args[0], number: args[1], recentActivity: [other] });
    } } });
  const view = await mount();
  const { host } = view;
  const field = () => element<HTMLTextAreaElement>('.mw-panel textarea', host);
  const sent = () => calls.filter(call => call.operation === 'reply').map(call => call.args);
  const send = () => { [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .comment-box__actions > button')].find(each => each.textContent === 'Reply')?.click(); };
  try {
    // Details that take their time leave the keyboard where the user went meanwhile.
    const { fetchPullRequestDetailByRef } = window.bridge;
    let arrive = () => {};
    window.bridge.fetchPullRequestDetailByRef = async (...args) => { await new Promise<void>(done => { arrive = done; }); return fetchPullRequestDetailByRef(...args); };
    act(view.row(46)).focus();
    act(view.row(46)).click();
    await settle();
    button('Find in my work', host).click();
    await settle();
    arrive();
    await until(() => host.querySelector('.mw-panel textarea') !== null, 'The details come');
    await new Promise(resolve => setTimeout(resolve, 20));
    assert(document.activeElement === host.querySelector('.mw-find input'), `The caret stays in Find: ${document.activeElement?.tagName} ${document.activeElement?.getAttribute('aria-label')}`);
    key('Escape');
    element<HTMLButtonElement>('[aria-label="Close the details"]', host).click();
    await settle();
    window.bridge.fetchPullRequestDetailByRef = fetchPullRequestDetailByRef;
    forgetShown();

    act(view.row(46)).click();
    await until(() => host.querySelector('.mw-panel textarea') !== null, 'Reply opens the details with the question');
    await settle();
    assert(document.activeElement === field() && field().getAttribute('aria-label') === 'Reply to riley · RetryPolicy.java:42', 'The caret waits in the reply box');
    act(view.row(46)).focus();
    act(view.row(46)).click();
    await new Promise(resolve => setTimeout(resolve, 20));
    assert(document.activeElement === field(), `Pressed again, it is back there: ${document.activeElement?.tagName}`);
    assert(host.querySelector('.mw-ask__text')?.textContent?.includes('Can the wait stop at 30 seconds?') === true, 'The question shows above it');
    assert(host.querySelector('.mw-posts')?.textContent === 'Posts on GitHub as morgan', 'It says where the words go');
    changeInput(field(), 'Yes, it stops at 30 seconds now.');
    await settle();
    send();
    send();
    await settle();
    assert(replies(host) === 'Sending reply5sUndo' && field().disabled && field().value === 'Yes, it stops at 30 seconds now.' && sent().length === 0, `It waits with its words in the box: ${replies(host)}`);
    await takeBack(button('Undo', host));
    assert(replies(host) === '' && !field().disabled && field().value === 'Yes, it stops at 30 seconds now.' && document.activeElement === field(), 'Undo gives the words back, with the caret after them');

    send();
    await view.pass();
    await until(() => host.querySelector('.mw-panel .mw-error')?.textContent === 'GitHub did not answer in time', 'One that failed says why');
    assert(field().value === 'Yes, it stops at 30 seconds now.' && !field().disabled && away() === null, 'And keeps the words, to send again');
    send();
    await view.pass();
    await until(() => replies(host) === 'Reply sent', `Its question says that the reply was sent: ${replies(host)}`);
    assert(JSON.stringify(sent().at(-1)) === '["owner/repository",46,99,"Yes, it stops at 30 seconds now.","workspace-1"]' && sent().length === 2, `It answers that comment, once: ${JSON.stringify(sent())}`);
    assert([...host.querySelectorAll('.mw-panel .mw-ask__head > span:first-child')].map(each => each.textContent).join() === 'riley,sam', 'The question keeps its place');
    assert(field().getAttribute('aria-label') === 'Reply to sam' && field().value === '' && host.querySelector('.mw-panel .mw-error') === null, `The box goes on to the next one: ${field().getAttribute('aria-label')}`);

    const box = field();
    box.focus();
    // A window that is hidden has no system focus, so it says nothing of it.
    box.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    changeInput(box, 'No, the new limit is');
    await settle();
    activity = [other, timelineActivity({ actor: 'kim', timestamp: ago(1) }, { path: 'src/client/RetryPolicy.java', line: 60, resolved: false, comments: [timelineComment({ remoteId: 120, actor: 'kim', body: 'And this one?', timestamp: ago(1) })] })];
    rows[0] = row(46, { updatedAt: ago(0) });
    window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail: [...rows] }));
    await until(() => host.querySelector('.mw-panel .mw-ask__text')?.textContent?.includes('And this one?') === true, 'Someone asks something else meanwhile');
    assert(field() === box && document.activeElement === box && box.value === 'No, the new limit is' && box.getAttribute('aria-label') === 'Reply to sam', `The box stays with whom the user writes to: ${field().getAttribute('aria-label')}, ${document.activeElement?.tagName}`);

    const ask = (who: string) => [...host.querySelectorAll<HTMLElement>('.mw-panel .mw-ask')].find(each => each.querySelector('.mw-ask__head > span')?.textContent === who);
    const picked = () => host.querySelector('.mw-panel .mw-ask.is-on .mw-ask__head > span')?.textContent;
    box.blur();
    ask('kim')?.click();
    await until(() => document.activeElement === field() && field().getAttribute('aria-label') === 'Reply to kim · RetryPolicy.java:60', 'A press on a question answers that one');
    assert(picked() === 'kim' && field().placeholder === 'Reply to kim · RetryPolicy.java:60' && ask('kim')?.querySelector('.mw-ask__pick')?.getAttribute('aria-label') === field().placeholder && field().value === '', `It has the fill, and the box says which line it is about: ${picked()} ${field().placeholder}`);
    const pick = element<HTMLButtonElement>('.mw-ask__pick', ask('sam'));
    assert(pick.tabIndex === 0 && pick.getAttribute('aria-pressed') === 'false', 'The keyboard reaches the others');
    pick.click();
    await until(() => document.activeElement === field() && field().getAttribute('aria-label') === 'Reply to sam' && field().value === 'No, the new limit is', 'Its words wait where they were written');
    assert(ask('riley')?.querySelector('.mw-ask__pick') === null, 'One that is answered is not picked again');
  }
  finally { view.dispose(); }
}

/** With the details closed, or on another row, a reply that waits is a toast with Undo, and it is sent all the same. */
async function sendsAReplyWhileTheDetailsAreAway(): Promise<void> {
  let thread = THREAD();
  const calls = installBridge([row(46, { latestActivity: said('riley', 'Can the wait stop at 30 seconds?', 40, 'review_thread') })], { detail: () => ({ recentActivity: [thread] }) });
  const view = await mount();
  const { host } = view;
  try {
    act(view.row(46)).click();
    await until(() => host.querySelector('.mw-panel textarea') !== null, 'The details open');
    changeInput(element<HTMLTextAreaElement>('.mw-panel textarea', host), 'Yes, now it does.');
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .comment-box__actions > button')].at(-1)?.click();
    await settle();
    assert(away() === null, 'The box says it while it shows');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await until(() => host.querySelector('.mw-panel') === null && away() === 'Sending replyrepository #465sUndo', `Escape closes the details, and Undo comes along: ${away()}`);
    await view.pass();
    await until(() => away()?.startsWith('Reply sent') === true, 'The toast says that it was sent');
    assert(calls.filter(call => call.operation === 'reply').length === 1, 'It was, once');
    element<HTMLButtonElement>('.mw-row__hit', view.row(46)).click();
    await until(() => replies(host) === 'Reply sent', 'Its question says so too');
    assert(host.querySelector('.mw-panel textarea') === null, 'And asks for nothing more');

    // Someone writes in the thread before the next one goes, so it stops, and the toast leads back to its box.
    const first = thread.payload.comments;
    const wrote = (id: number, body: string, minutes: number) => { thread = timelineActivity({ actor: 'riley', timestamp: ago(40) }, { ...thread.payload, comments: [...first, timelineComment({ remoteId: id, actor: 'riley', body, timestamp: ago(minutes) })] }); };
    wrote(100, 'And after a restart?', 20);
    forgetShown();
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    element<HTMLButtonElement>('.mw-row__hit', view.row(46)).click();
    await until(() => host.querySelector('.mw-panel textarea') !== null, 'Asked again in the same thread, it can be answered again');
    changeInput(element<HTMLTextAreaElement>('.mw-panel textarea', host), 'Then too.');
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .comment-box__actions > button')].at(-1)?.click();
    await settle();
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await until(() => away() !== null, 'It waits with the details closed');
    wrote(101, 'Never mind.', 1);
    await view.pass();
    await until(() => away()?.includes('changed after you read it. Nothing was sent') === true, `The toast says why it stopped: ${away()}`);
    button('Show it', document.body).click();
    await until(() => host.querySelector<HTMLTextAreaElement>('.mw-panel textarea')?.value === 'Then too.' && away() === null, 'Show it opens its details, with the words in the box');
    assert(window.location.hash === '#/work', `The link is followed once, so it leads there again: ${window.location.hash}`);
    assert(calls.filter(call => call.operation === 'reply').length === 1, 'It was not sent');

    const asked = () => host.querySelector('.mw-panel .mw-ask__text')?.textContent ?? '';
    const words = () => host.querySelector<HTMLTextAreaElement>('.mw-panel textarea')?.value;
    const again = async () => { [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .comment-box__actions > button')].at(-1)?.click(); await settle(); await view.pass(); };
    await until(() => asked().includes('Never mind.'), `What changed shows over the box: ${asked()}`);
    wrote(102, 'Or do tell me.', 0);
    await again();
    await until(() => asked().includes('Or do tell me.'), `With the details open too: ${asked()}`);
    assert(words() === 'Then too.' && host.querySelector('.mw-panel .mw-error') !== null, 'Under it are the words and why they were not sent');
    thread = { ...thread, payload: { ...thread.payload, resolved: true } };
    await again();
    await until(() => host.querySelector('.mw-panel .mw-ask__head')?.textContent?.includes('Resolved') === true, 'It stops once more, and says that someone closed the thread');
    assert(words() === 'Then too.' && asked().includes('Or do tell me.') && replies(host) === '', 'The question stays with the words written for it');
    await again();
    await until(() => replies(host) === 'Reply sent', 'Read as it stands, it can be answered');
    assert(calls.filter(call => call.operation === 'reply').length === 2 && host.querySelector('.mw-panel .mw-error') === null, 'Which is sent once');
  }
  finally { view.dispose(); }
}

const ANA = { accountId: 'ana', displayName: 'Ana Silva', avatarUrl: null };
const SAM = { accountId: 'sam', displayName: 'Sam Rivera', avatarUrl: null };
const KENJI = { accountId: 'kenji', displayName: 'Kenji Mori', avatarUrl: null };
const MINE = { accountId: 'alex', displayName: 'Alex Chen', avatarUrl: null };
const ticket = (number: number, title: string, status: JiraIssue['status'], extra: Partial<JiraIssue> = {}): JiraIssue =>
  ({ ...jiraIssue, id: String(number), key: `ENG-${number}`, title, status, assignee: MINE, updatedAt: ago(number), ...extra });
const TO_DO = { id: 'todo', name: 'To do', category: 'new' } as const;
const IN_PROGRESS = { id: 'progress', name: 'In progress', category: 'indeterminate' } as const;
const IN_REVIEW = { id: 'review', name: 'In review', category: 'indeterminate' } as const;
const DONE = { id: 'done', name: 'Done', category: 'done' } as const;
const TASKED = (id: string, issue: string, number: number, state: string): AgentTaskDto => ({ ...previewTask('workspace-1', id), title: `Work on ${issue}`,
  jiraSource: { ...previewTask('workspace-1', id).jiraSource, cloudId: 'site', issueId: issue }, pullRequest: { number, title: `Work on ${issue}`, state, draft: false, repo: 'owner/repository' } }) as AgentTaskDto;
const SPRINTS: JiraSprint[] = [{ id: 11, name: 'Sprint 31', state: 'active', startDate: null, endDate: ago(-3 * 24 * 60), boardId: 828 }, { id: 12, name: 'Sprint 32', state: 'future', startDate: null, endDate: null, boardId: 828 },
  { id: 10, name: 'Sprint 30', state: 'closed', startDate: null, endDate: ago(20 * 24 * 60), boardId: 828 }];
const change = (kind: JiraChange['kind'], minutes: number, extra: Partial<JiraChange> = {}): JiraChange =>
  ({ id: `${kind}-${minutes}`, kind, at: ago(minutes), actor: ANA, field: null, from: null, to: null, text: null, ...extra });

type Jira = {
  tickets: JiraIssue[]; connections?: JiraConnection[]; bridge?: Partial<Bridge>; tasks?: AgentTaskDto[]; rows?: PullRequestDto[]; comments?: JiraIssueDetail['comments'];
  /** What happened on each ticket, by its id. */
  news?: Record<string, JiraChange[]>;
};

/** A Jira that keeps what it is told. */
function installJira({ tickets, connections = [jiraConnection], bridge, tasks, rows = [], comments, news = {} }: Jira) {
  const calls: { operation: string; args: unknown[] }[] = [];
  const record = (operation: string, ...args: unknown[]) => { calls.push({ operation, args }); };
  const held = { tickets, connections, news, looked: {} as Record<string, string>, values: {} as Record<string, Record<string, JiraChoice[]>> };
  const detail = (id: string): JiraIssueDetail => {
    const issue = held.tickets.find(each => each.id === id);
    assert(issue !== undefined, `Ticket ${id} is listed`);
    const whole = jiraDetail(issue);
    return { ...whole, ...comments === undefined ? {} : { comments }, assignees: [MINE, ANA, KENJI], transitions: [...whole.transitions, { id: 'stop', name: 'Stop progress', to: TO_DO, fields: [] }],
      fields: whole.fields.map(field => ({ ...field, values: held.values[id]?.[field.id] ?? field.values })), changes: (held.news[id] ?? []).filter(each => each.kind !== 'COMMENT') };
  };
  const change = (id: string, next: Partial<JiraIssue>) => { held.tickets = held.tickets.map(each => each.id === id ? { ...each, ...next, updatedAt: new Date().toISOString() } : each); return detail(id); };
  const looks = (ids: string[]) => ids.map(issueId => ({ issueId, lookedAt: held.looked[issueId] ?? ago(24 * 60), changes: held.news[issueId] ?? [] }));
  installBridge(rows, { tasks, bridge: {
    listJiraConnections: async () => held.connections,
    findJiraBoards: async (_place, words) => { record('boards', words); return [{ id: 828, name: 'Connectors', type: 'scrum' }]; },
    findJiraPeople: async (_place, words) => { record('people', words); return [SAM]; },
    listJiraSprints: async () => SPRINTS,
    listJiraIssues: async (_place, query, refresh) => { record('issues', query, refresh); return jiraPage(held.tickets.filter(each => !query.completed || each.status.category === 'done'), { sprints: [SPRINTS[0]], teams: [{ id: 'team-1', name: 'ENG-Platform' }] }); },
    readJiraNews: async (_place, ids) => looks(ids),
    markJiraSeen: async (_place, ids) => { record('seen', ids); const before = looks(ids); ids.forEach(id => { held.looked[id] = new Date().toISOString(); }); return before; },
    getJiraIssue: async location => detail(location.issueId),
    transitionJiraIssue: async (location, id, fields, version) => {
      record('move', location.issueId, id, fields, version);
      return change(location.issueId, { status: detail(location.issueId).transitions.find(each => each.id === id)?.to ?? DONE });
    },
    updateJiraIssue: async (location, fields, version) => {
      record('fields', location.issueId, fields, version);
      const { editableFields, assignees } = detail(location.issueId);
      for (const [id, value] of Object.entries(fields)) {
        const values = (Array.isArray(value) ? value : value === null ? [] : [value]).map(each => ({ id: String(each), name: editableFields.find(field => field.id === id)?.allowedValues.find(choice => choice.id === each)?.name ?? assignees.find(person => person.accountId === each)?.displayName ?? String(each) }));
        (held.values[location.issueId] ??= {})[id] = values;
        change(location.issueId, id === 'priority' ? { priority: values[0] ?? null } : id === 'assignee' ? { assignee: assignees.find(person => person.accountId === value) ?? null } : id === 'duedate' ? { dueDate: value as string | null } : {});
      }
      return detail(location.issueId);
    },
    moveJiraIssue: async (location, sprintId, version) => {
      record('sprint', location.issueId, sprintId, version);
      (held.values[location.issueId] ??= {}).customfield_10 = SPRINTS.filter(each => each.id === sprintId).map(each => ({ id: String(each.id), name: each.name }));
      return change(location.issueId, {});
    },
    commentJiraIssue: async (location, body) => { record('comment', location.issueId, body); return detail(location.issueId); },
    openInAppBrowser: async url => { record('open', url); },
    ...bridge,
  } });
  return { calls, held, detail };
}

const ticketRow = (host: HTMLElement, key: string) => element<HTMLElement>(`.jira-news__row[data-ticket="${key}"]`, host, `${key} has a row`);
const ticketStep = (host: HTMLElement, key: string) => element<HTMLButtonElement>('.jira-news__step button', ticketRow(host, key), `${key} has its button`);
const statusButton = (host: HTMLElement, key: string) => element<HTMLButtonElement>('.jira-status-button', ticketRow(host, key), 'The ticket shows its status');
const listed = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.jira-news__row')].map(each => each.dataset.ticket).join();
/** The groups of the list, each with its tickets. */
const grouped = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.jira-news__group')].map(each => `${each.getAttribute('aria-label')}: ${listed(each)}`).join('; ');
const picks = (host: HTMLElement, text: string) => {
  const found = [...host.querySelectorAll<HTMLButtonElement>('.jira-pop .slate-menu__item')].find(each => each.textContent?.includes(text));
  assert(found !== undefined, `The menu offers ${text}`);
  return found;
};
const field = (host: HTMLElement, id: string) => element<HTMLElement>(`.jira-field-row[data-field="${id}"]`, host, `The ticket shows ${id}`);
const toast = () => document.querySelector('.sh-toast');

async function movesTicketsFromTheList(): Promise<void> {
  let refuse = true;
  const { calls } = installJira({
    tickets: [ticket(1, 'Read nested types', TO_DO), ticket(2, 'Reduce metadata calls', IN_REVIEW), ticket(3, 'Keep column names', IN_PROGRESS), ticket(4, 'Handle empty partitions', DONE, { completedAt: ago(4) })],
    tasks: [TASKED('task-2', '2', 52, 'open'), TASKED('task-3', '3', 53, 'merged')],
    rows: [row(52, { requestedReviewers: ['sam'] }), row(53, { state: 'merged', mergedAt: ago(3) })],
  });
  const move = window.bridge.transitionJiraIssue;
  let gate: PromiseWithResolvers<void> | null = Promise.withResolvers<void>();
  window.bridge.transitionJiraIssue = async (location, id, fields, version) => {
    if (id === 'done' && refuse) { calls.push({ operation: 'refused', args: [fields] }); throw new Error('A resolution is not allowed here.'); }
    await gate?.promise;
    return move(location, id, fields, version);
  };
  const view = await mount('#/jira');
  const { host } = view;
  const alert = () => ticketRow(host, 'ENG-1').querySelector('[role="alert"]')?.textContent ?? '';
  try {
    assert(button('Jira', host).getAttribute('aria-selected') === 'true', 'The Jira address opens its tab');
    await until(() => grouped(host) === 'What changed: ENG-3; In review: ENG-2; To do: ENG-1; Done: ', `What waits on the viewer comes first, then the rest by status: ${grouped(host)}`);
    assert(ticketRow(host, 'ENG-3').querySelector('.jira-news__line')?.textContent === 'repository #53 is merged. The ticket still says In progress.', 'A ticket left behind says why it needs you');
    assert(ticketRow(host, 'ENG-2').querySelector('.mw-row__pull')?.textContent === 'repository #52 · Waiting on sam', 'A ticket in review names its pull request');
    const query = calls.filter(call => call.operation === 'issues').at(-1)?.args[0] as JiraQuery;
    assert(query.mine && query.sprints === 'ACTIVE' && query.boardId === null && !query.completed, 'It starts with the viewer’s own tickets in the active sprints');

    statusButton(host, 'ENG-1').click();
    await until(() => host.querySelector('.jira-status-menu .slate-menu__item') !== null, 'The menu lists the moves Jira allows');
    picks(host, 'In progress').click();
    await settle();
    assert(statusButton(host, 'ENG-1').textContent === 'In progress' && calls.every(call => call.operation !== 'move'), 'The ticket moves before Jira answers');
    assert(toast()?.textContent === 'ENG-1 is now In progress', `And says so: ${toast()?.textContent}`);
    gate.resolve(); gate = null;
    await until(() => toast()?.querySelector('button') !== null, 'Once Jira has it and offers a way back, it can be undone');
    assert(JSON.stringify(calls.find(call => call.operation === 'move')?.args.slice(0, 3)) === '["1","start",{}]', 'Jira gets that move');
    toast()?.querySelector('button')?.click();
    await until(() => statusButton(host, 'ENG-1').textContent === 'To do' && calls.filter(call => call.operation === 'move').at(-1)?.args[1] === 'stop', 'Undo moves it back in Jira');

    statusButton(host, 'ENG-1').click();
    await until(() => host.querySelector('.jira-status-menu .slate-menu__item') !== null, 'It opens again');
    picks(host, 'Mark done').click();
    await settle();
    assert(host.querySelector('.jira-status-menu')?.textContent?.includes('Jira asks before Done') === true && calls.every(call => call.operation !== 'refused'), 'A move that needs more asks in the same menu');
    const resolution = element<HTMLSelectElement>('.jira-transition-form select', host);
    resolution.value = '1';
    resolution.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
    button('Mark done', element('.jira-transition-form', host)).click();
    await until(() => alert() === 'Jira said no: A resolution is not allowed here.', `The row says why Jira refused, not ${alert()}`);
    assert(statusButton(host, 'ENG-1').textContent === 'To do', 'Its status goes back');
    refuse = false;

    assert(ticketStep(host, 'ENG-3').textContent === 'Move to Done', 'The step that ends it stands in its row');
    ticketStep(host, 'ENG-3').click();
    await settle();
    assert(offers(ticketStep(host, 'ENG-3')) === 'Undo' && ticketRow(host, 'ENG-3').querySelector('.jira-news__step small')?.textContent === 'Moving to Done in 5s', 'Moving to Done waits, with Undo');
    await takeBack(ticketStep(host, 'ENG-3'));
    assert(calls.filter(call => call.operation === 'move').length === 2, 'Undo takes it back before Jira hears of it');
  }
  finally { view.dispose(); }
}

/** The point of the tab: what others changed, on which ticket, without opening one. */
async function saysWhatChanged(): Promise<void> {
  const hide = showPage();
  const every = window.setInterval;
  let minute = () => {};
  window.setInterval = ((run: () => void, delay?: number) => { if (delay === 60_000 && String(run).includes('tick')) minute = run; return every(run, delay); }) as typeof window.setInterval;
  const { calls, held } = installJira({
    tickets: [ticket(1, 'Read nested types', TO_DO), ticket(2, 'Reduce metadata calls', IN_REVIEW), ticket(3, 'Keep column names', IN_PROGRESS), ticket(4, 'Support an upper bound', IN_PROGRESS)],
    news: {
      1: [change('COMMENT', 40, { actor: SAM, text: 'Should **nulls** match [the old reader](https://example.com)?' }), change('PRIORITY', 50, { from: 'Medium', to: 'High' }), change('DUE', 51, { to: '2027-01-09' })],
      2: [change('PRIORITY', 20, { from: 'High', to: 'Low', actor: KENJI })],
      3: [change('STATUS', 10, { from: 'To do', to: 'In progress', actor: MINE }), change('OTHER', 12, { field: 'description' })],
      4: [change('SPRINT', 3 * 24 * 60, { to: 'Sprint 31' })],
    },
  });
  const view = await mount('#/jira');
  const { host } = view;
  const kinds = () => [...host.querySelectorAll('.jira-news__kind')].map(each => each.textContent).join();
  const lines = (key: string) => [...ticketRow(host, key).querySelectorAll('.jira-news__line')].map(each => each.textContent).join(' | ');
  const dot = (key: string) => ticketRow(host, key).querySelector('.jira-news__dot.is-on') !== null;
  try {
    await until(() => grouped(host) === 'What changed: ENG-2,ENG-1; In progress: ENG-3,ENG-4; Done: ', `Only what others changed since the last look is news, the newest first: ${grouped(host)}`);
    assert(lines('ENG-1') === 'Sam Rivera Should nulls match the old reader? | Ana Silva raised the priority Medium → High and set the due date to Jan 9, 2027' || lines('ENG-1').startsWith('Sam Rivera Should nulls match the old reader? | Ana Silva raised the priority Medium → High and set the due date to Jan 9'), `A row says who did what: ${lines('ENG-1')}`);
    assert(lines('ENG-2') === 'Kenji Mori lowered the priority High → Low', `And which way a priority went: ${lines('ENG-2')}`);
    assert(kinds() === 'Comments1,Priority2,Planning1', `Each kind says how many tickets it touched: ${kinds()}`);
    assert(dot('ENG-1') && dot('ENG-2') && !dot('ENG-3'), 'A dot marks what is new');
    assert(ticketStep(host, 'ENG-1').textContent === 'Reply', 'A comment offers an answer');

    host.querySelectorAll<HTMLButtonElement>('.jira-news__kind')[1].click();
    await settle();
    assert(grouped(host) === 'What changed: ENG-2,ENG-1' && lines('ENG-1').startsWith('Ana Silva raised'), `A kind shows only its own changes: ${grouped(host)}`);
    host.querySelectorAll<HTMLButtonElement>('.jira-news__kind')[1].click();
    button('Changes since you last looked', host).click();
    await settle();
    picks(host, 'in the past 7 days').click();
    await until(() => grouped(host).startsWith('What changed: ENG-2,ENG-1,ENG-4;'), `A week back shows older changes too: ${grouped(host)}`);
    button('Changes in the past 7 days', host).click();
    await settle();
    picks(host, 'since you last looked').click();
    await settle();

    element<HTMLButtonElement>('.jira-news__hit', ticketRow(host, 'ENG-2')).click();
    await until(() => !dot('ENG-2') && calls.some(call => call.operation === 'seen' && JSON.stringify(call.args) === '[["2"]]'), 'Opening a ticket is a look');
    assert(grouped(host).startsWith('What changed: ENG-2,ENG-1;'), 'It stays where it was until the viewer leaves');

    held.news[4] = [change('COMMENT', 0, { actor: SAM, text: 'Ready for you.' }), ...held.news[4]];
    minute();
    await until(() => host.querySelector('.jira-news__waiting') !== null, 'What comes in while the viewer reads waits behind a button');
    assert(grouped(host).startsWith('What changed: ENG-2,ENG-1;') && host.querySelector('.jira-news__waiting')?.textContent === '1 new change', 'No row moves under the pointer');
    element<HTMLButtonElement>('.jira-news__waiting button', host).click();
    await until(() => grouped(host).startsWith('What changed: ENG-4,ENG-2,ENG-1;') && host.querySelector('.jira-news__waiting') === null, `It joins the list when asked for: ${grouped(host)}`);

    button('Mark all as seen', host).click();
    await until(() => grouped(host).startsWith('What changed: ;'), 'Everything is seen at once');
    assert(toast()?.textContent === '3 marked as seenUndo', `And can be taken back: ${toast()?.textContent}`);
    toast()?.querySelector('button')?.click();
    await until(() => grouped(host).startsWith('What changed: ENG-4,ENG-2,ENG-1;'), 'Undo brings it back');
    const seen = () => calls.filter(call => call.operation === 'seen').length;
    assert(seen() === 1, 'Jira’s reader never heard of it');

    // The toast's own time, which the test lets run out.
    const timers = controlTimers(6_000);
    const markAll = async (says: string) => {
      button('Mark all as seen', host).click();
      await until(() => grouped(host).startsWith('What changed: ;') && toast()?.textContent === `${says}Undo`, `It says how many: ${toast()?.textContent}`);
      return toast();
    };
    try {
      (await markAll('3 marked as seen'))?.dispatchEvent(new PointerEvent('pointerover', { bubbles: true }));
      await settle();
      timers.tick();
      toast()?.querySelector('button')?.click();
      await until(() => grouped(host).startsWith('What changed: ENG-4,ENG-2,ENG-1;') && seen() === 1, 'Undo works for as long as the hand keeps it there');
      await markAll('3 marked as seen');
      timers.tick();
      await until(() => toast() === null && seen() === 2, 'Once it is gone, Jira’s reader hears of it');
      const one = async (text: string) => {
        held.news[4] = [change('COMMENT', 0, { id: text, at: new Date().toISOString(), actor: SAM, text }), ...held.news[4]];
        minute();
        await until(() => host.querySelector('.jira-news__waiting') !== null, 'One more change comes in');
        element<HTMLButtonElement>('.jira-news__waiting button', host).click();
        await until(() => grouped(host).startsWith('What changed: ENG-4;'), `and joins the list: ${grouped(host)}`);
        return markAll('1 marked as seen');
      };
      assert(await one('Anything left?') !== await one('Merged, thanks.') && seen() === 3, 'The same words again are a new line, with all of its time, and the first can’t be taken back any more');
    }
    finally { timers.restore(); }
  }
  finally { view.dispose(); window.setInterval = every; hide(); }
}

/** Every field Jira lets the viewer change, where it stands. */
async function changesFieldsInPlace(): Promise<void> {
  const { calls, held } = installJira({ tickets: [ticket(1, 'Read nested types', IN_PROGRESS)], news: { 1: [change('PRIORITY', 30, { from: 'Medium', to: 'High' })] } });
  const sent = () => calls.filter(call => call.operation === 'fields').map(call => JSON.stringify(call.args[1])).join();
  const view = await mount('#/jira');
  const { host } = view;
  const value = (id: string) => element<HTMLButtonElement>('.jira-value', field(host, id));
  const type = async (id: string, words: string) => {
    value(id).click();
    await settle();
    const input = element<HTMLInputElement>('.jira-value__input', field(host, id));
    changeInput(input, words);
    await settle();
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
  };
  try {
    element<HTMLButtonElement>('.jira-news__hit', ticketRow(host, 'ENG-1')).click();
    await until(() => host.querySelectorAll('.jira-field-row').length === 5, 'The ticket leads with five fields');
    assert([...host.querySelectorAll('.jira-field-row__name')].map(each => each.textContent).join() === 'Assignee,Priority,Sprint,Points,Due date', 'Those people change most');
    assert([...host.querySelectorAll('.jira-fold')].map(each => each.textContent).join() === '3 more fields,2 empty fields', `The rest is folded: ${[...host.querySelectorAll('.jira-fold')].map(each => each.textContent).join()}`);
    await until(() => value('priority').querySelector('s')?.textContent === 'Medium' && value('priority').classList.contains('is-fresh'), 'What changed since the last look keeps its old value beside it');

    value('priority').click();
    await settle();
    picks(host, 'Medium').click();
    await until(() => value('priority').textContent?.startsWith('Medium') === true && ticketRow(host, 'ENG-1').querySelector('.is-priority')?.textContent === 'Medium', 'A pick shows at once, in the row too');
    await until(() => sent() === '{"priority":"3"}', `Jira gets just that field: ${sent()}`);
    await until(() => toast()?.textContent === 'ENG-1: priority is now MediumUndo', `It says what changed: ${toast()?.textContent}`);

    await type('customfield_11', '8');
    await until(() => sent().endsWith('{"customfield_11":"8"}') && value('customfield_11').textContent === '8', `Points are typed: ${sent()}`);
    assert(document.activeElement === value('customfield_11'), `and the keyboard is on their button again, not ${document.activeElement?.tagName}`);
    value('customfield_10').click();
    await until(() => host.querySelector('.jira-field-menu')?.textContent?.includes('Sprint 32') === true, 'The sprints that are not over are offered');
    assert(host.querySelector('.jira-field-menu')?.textContent?.includes('Sprint 30') === false, 'A closed one is not');
    picks(host, 'Sprint 32').click();
    await until(() => calls.some(call => call.operation === 'sprint' && call.args[1] === 12), 'The ticket joins that sprint');

    button('2 empty fields', host).click();
    await settle();
    value('fixVersions').click();
    await settle();
    picks(host, '1.8').click();
    await settle();
    picks(host, '1.9').click();
    await until(() => sent().endsWith('{"fixVersions":["18"]},{"fixVersions":["18","19"]}'), `Several picks go one after another: ${sent()}`);
    value('fixVersions').click();
    await settle();
    element<HTMLButtonElement>('.jira-field-row__pin', field(host, 'fixVersions')).click();
    await settle();
    assert([...host.querySelectorAll('.jira-field-row__name')].map(each => each.textContent).slice(0, 6).at(-1) === 'Fix versions', 'A pinned field joins the first ones');

    // Someone else sets the same field first.
    const update = window.bridge.updateJiraIssue;
    let late = true;
    window.bridge.updateJiraIssue = async (location, fields, version) => {
      if (late) { late = false; held.values['1'].customfield_11 = [{ id: '3', name: '3' }]; throw new Error('The ticket changed in Jira. Refresh and try again.'); }
      return update(location, fields, version);
    };
    await type('customfield_11', '13');
    await until(() => field(host, 'customfield_11').querySelector('[role="alert"]')?.textContent?.includes('set 3 meanwhile. You picked 13.') === true, `Two values are both named: ${field(host, 'customfield_11').textContent}`);
    assert(toast() === null && value('customfield_11').textContent === '3', 'Until then nothing claims to be saved');
    button('Use 13', field(host, 'customfield_11')).click();
    await until(() => sent().endsWith('{"customfield_11":"13"}') && value('customfield_11').textContent === '13', 'The viewer’s own wins when they say so');

    window.bridge.updateJiraIssue = async () => { throw new Error('Only a lead can change this.'); };
    await type('duedate', '2027-02-01');
    await until(() => field(host, 'duedate').querySelector('[role="alert"]')?.textContent === 'Jira said no: Only a lead can change this.', 'A refusal says why, at the field');
    assert(value('duedate').textContent === 'None', 'And the old value is back');
  }
  finally { view.dispose(); }
}

async function readsAndAnswersATicket(): Promise<void> {
  let offline = true;
  const { calls } = installJira({ tickets: [ticket(7, 'Preserve partition filters', IN_PROGRESS)], news: { 7: [change('COMMENT', 7, { actor: SAM, text: 'Should nulls match?' }), change('STATUS', 3 * 24 * 60, { from: 'To do', to: 'In progress' })] },
    comments: [{ id: 'c1', parentId: null, author: SAM, body: 'Should nulls match?', created: ago(7), updated: ago(7), mine: false, editableText: null }], bridge: {
      refreshJiraIssueByKey: async (_connection, _cloud, key) => { if (key === 'OPS-404') throw new Error('No such ticket.'); return ticket(9001, 'Elsewhere', TO_DO, { key }); },
    } });
  const post = window.bridge.commentJiraIssue;
  const keys: string[] = [];
  window.bridge.commentJiraIssue = async (location, body, operationId, parentId, mentions) => { keys.push(operationId); if (offline) throw new Error('Jira could not be reached.'); return post(location, body, operationId, parentId, mentions); };
  const view = await mount('#/jira');
  const { host } = view;
  const entries = () => [...host.querySelectorAll('.jira-activity .slate-tl-item, .jira-looked')].map(each => each.classList.contains('jira-looked') ? '—' : each.querySelector('.slate-tl-actor')?.textContent).join();
  try {
    await until(() => ticketRow(host, 'ENG-7').textContent?.includes('Sam Rivera Should nulls match?') === true, 'A comment on a ticket shows in its row');
    ticketStep(host, 'ENG-7').click();
    const box = () => element<HTMLTextAreaElement>('textarea[aria-label="Add a comment"]', host);
    await until(() => host.querySelector('.mw-panel .slate-tl') !== null && document.activeElement === box(), 'Reply opens the ticket with the caret in its comment box');
    await until(() => entries() === 'Sam Rivera,—,Ana Silva,Sam Rivera', `Comments and changes are one line, with where the viewer stopped reading: ${entries()}`);
    button('Changes', element('.jira-activity', host)).click();
    await settle();
    assert(entries().startsWith('Ana Silva'), `Changes alone: ${entries()}`);
    button('All', element('.jira-activity', host)).click();
    changeInput(box(), 'Yes, they match.');
    await settle();
    button('Comment', element('.jira-composer', host)).click();
    await until(() => host.querySelector('.jira-said__failed')?.textContent?.startsWith('Not sent. Jira could not be reached.') === true, 'A comment that fails keeps its words');
    assert(box().value === '', 'The box is free again at once');
    offline = false;
    button('Try again', host).click();
    await until(() => calls.some(call => call.operation === 'comment') && host.querySelector('.jira-said__failed') === null, 'The answer is posted on the ticket');
    assert(JSON.stringify(calls.find(call => call.operation === 'comment')?.args) === '["7","Yes, they match."]' && new Set(keys).size === 1, 'With just those words, under one name, so it is never posted twice');

    await finding(host, 'OPS-404');
    const search = element<HTMLInputElement>('.mw-find input', host);
    button('Find OPS-404 in Jira', host).click();
    await until(() => host.querySelector('.mw-elsewhere [role="alert"]')?.textContent === 'No such ticket.', 'A key Jira does not know says so');
    changeInput(search, 'https://example.atlassian.net/browse/OPS-9001');
    await settle();
    search.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await until(() => view.opens() === 1, 'A link opens its ticket wherever it is');
    window.location.hash = jiraRoute({ connectionId: 'connection', cloudId: 'site', issueId: '7' });
    await until(() => view.opens() === 2, 'So does the address of a ticket');
  }
  finally { view.dispose(); }
}

async function connectsAndSignsInAgain(): Promise<void> {
  const pending: JiraConnection = { ...jiraConnection, id: 'new', state: 'pending', sites: [], authorizationUrl: 'https://auth.example.com/start', pairingCode: 'ABCD1234' };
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
    const copy = getComputedStyle(element('.jira-start__code button', host));
    assert(copy.borderStyle === 'none' && copy.backgroundColor === 'rgba(0, 0, 0, 0)', `Its copy button is an icon alone: ${copy.border} ${copy.backgroundColor}`);
    assert(opened.join() === 'https://auth.example.com/start', 'The sign-in page opens once');
    button('Cancel', host).click();
    await until(() => host.querySelector('.jira-start h2')?.textContent === 'See your Jira tickets here', 'Cancel goes back');

    held.connections = [{ ...jiraConnection, state: 'error' }];
    notifyJiraChanged();
    await until(() => host.querySelector('.jira-out')?.textContent?.startsWith('Jira signed you out. Tickets are from') === true && host.querySelector('.jira-news__row') !== null, 'Signed out keeps the last tickets');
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

const menuButton = (host: HTMLElement, name: string) => element<HTMLButtonElement>(`.jira-list-bar [aria-label^="${name}: "]`, host);

async function picksWhoseTicketsAndWhichSprints(): Promise<void> {
  const { calls } = installJira({ tickets: [ticket(1, 'Read nested types', TO_DO), ticket(2, 'Reduce metadata calls', TO_DO, { assignee: ANA }), ticket(3, 'Keep column names', TO_DO, { assignee: KENJI }), ticket(4, 'Support an upper bound', TO_DO, { assignee: null })] });
  const reads = () => calls.filter(call => call.operation === 'issues').map(call => call.args[0] as JiraQuery);
  const asked = (expected: string) => until(() => { const query = reads().at(-1); return query !== undefined && [query.mine, query.sprints, query.sprintIds.join('+'), query.boardId, query.people.join('+'), query.team].join() === expected; }, `The tickets are read for ${expected}, not ${JSON.stringify(reads().at(-1))}`);
  let view = await mount('#/jira');
  try {
    await asked('true,ACTIVE,,,,');
    button('My team', view.host).click();
    await asked('false,ANY,11,,,');
    await until(() => listed(view.host) === 'ENG-1,ENG-2,ENG-3', `My team is whoever has a ticket in the viewer’s sprints, and a ticket without anyone is nobody’s: ${listed(view.host)}`);
    assert(menuButton(view.host, 'Who is on my team').textContent === '3 people', 'It says how many that is');
    menuButton(view.host, 'Who is on my team').click();
    await settle();
    [...view.host.querySelectorAll<HTMLButtonElement>('.jira-list-menu [role="checkbox"]')].find(each => each.textContent?.startsWith('KMKenji Mori'))?.click();
    await until(() => listed(view.host) === 'ENG-1,ENG-2' && menuButton(view.host, 'Who is on my team').textContent === '2 people', 'Someone unticked is left out');
    changeInput(element<HTMLInputElement>('[aria-label="Add someone else"]', view.host), 'sam');
    await until(() => [...view.host.querySelectorAll('.jira-list-menu .slate-menu__item')].some(each => each.textContent?.includes('Sam Rivera')), 'Someone else is found by name');
    picks(view.host, 'Sam Rivera').click();
    await asked('false,ACTIVE,,,alex+ana+sam,');
    menuButton(view.host, 'Who is on my team').click();
    await settle();

    menuButton(view.host, 'Which sprints').click();
    await settle();
    assert(view.host.querySelector('.jira-list-menu')?.textContent === 'Active sprintsSprint 31ends in 3 daysBacklogAny sprint', `A few places to look, not every board: ${view.host.querySelector('.jira-list-menu')?.textContent}`);
    picks(view.host, 'Backlog').click();
    await asked('false,BACKLOG,,,alex+ana+sam,');
    menuButton(view.host, 'Which sprints').click();
    await settle();
    changeInput(element<HTMLInputElement>('[aria-label="Find another sprint or board"]', view.host), 'conn');
    await until(() => [...view.host.querySelectorAll('.jira-list-menu .slate-menu__item')].some(each => each.textContent === 'Connectors'), 'A board is found by name');
    picks(view.host, 'Connectors').click();
    button('Everyone', view.host).click();
    await asked('false,ACTIVE,,828,,');
  }
  finally { view.dispose(); }

  calls.length = 0;
  view = await mount('#/jira', true);
  try {
    await until(() => menuButton(view.host, 'Which sprints').textContent === 'Connectors' && button('Everyone', view.host).getAttribute('aria-checked') === 'true', 'The page opens on what was last picked');
    assert(reads().length > 0 && reads().every(query => query.boardId === 828 && !query.mine), 'It reads nothing else first');
    menuButton(view.host, 'Which sprints').click();
    await until(() => view.host.querySelector('.jira-list-menu')?.textContent?.includes('Sprint 31') === true, 'Its menu still names the active sprints');
  }
  finally { view.dispose(); }
}

/** What a site answers after another one was picked is not shown. */
async function ignoresTheSiteLeftBehind(): Promise<void> {
  const other: JiraConnection = { ...jiraConnection, id: 'other', sites: [{ id: 'other-site', name: 'Engineering', url: 'https://another.atlassian.net' }] };
  const here = ticket(1, 'Read nested types', TO_DO);
  const there = ticket(2, 'Ticket on the other site', TO_DO, { connectionId: 'other', cloudId: 'other-site' });
  for (const answer of ['found', 'listed'] as const) {
    const found = Promise.withResolvers<JiraIssue>();
    const late = Promise.withResolvers<void>();
    let slow = false;
    const reads: string[] = [];
    installJira({ tickets: [here], connections: [jiraConnection, other], bridge: {
      listJiraIssues: async place => {
        reads.push(place.connectionId);
        if (place.connectionId === 'connection' && slow) { await late.promise; return jiraPage([ticket(9, 'Late', TO_DO)]); }
        return jiraPage([place.connectionId === 'other' ? there : here]);
      },
      refreshJiraIssueByKey: () => found.promise,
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
        slow = true;
        button('Check Jira now', host).click();
      }
      await settle();
      button('More for Jira', host).click();
      await settle();
      picks(host, 'another.atlassian.net').click();
      await until(() => listed(host) === 'ENG-2', 'The other site lists its own tickets');
      await settle();
      reads.length = 0;
      if (answer === 'found') found.resolve(ticket(9, 'Late', TO_DO));
      else late.resolve();
      await settle();
      await settle();
      assert(view.opens() === 0 && listed(host) === 'ENG-2' && host.querySelector('.mw-list [role="alert"]') === null, `Nothing of the old site shows once it is ${answer}`);
      assert(!reads.includes('connection'), 'Nor is it read again');
    }
    finally { view.dispose(); }
  }
}

async function loadsMoreFinishedTickets(): Promise<void> {
  const finished = [1, 2, 3].map(number => ticket(number, `Finished ${number}`, DONE, { completedAt: ago(number) }));
  let fail = true;
  let broken = true;
  const { held } = installJira({ tickets: [], bridge: {
    listJiraIssues: async (_place, query, refresh, nextPageToken) => {
      if (broken) { if (refresh) throw new Error('Jira could not be reached.'); return jiraPage([], { fetchedAt: null }); }
      if (!query.completed) return jiraPage([ticket(7, 'Still open', TO_DO), finished[0]]);
      if (nextPageToken === undefined) return jiraPage(finished.slice(0, 2), { nextPageToken: 'next/token + value' });
      assert(nextPageToken === 'next/token + value', 'The next page is asked for as Jira named it');
      if (fail) { fail = false; throw new Error('That page could not be loaded.'); }
      return jiraPage(finished);
    },
  } });
  const view = await mount('#/jira');
  const { host } = view;
  const done = () => element<HTMLButtonElement>('[aria-label="Done"] > .jira-news__head', host);
  try {
    await until(() => host.querySelector('.slate-state')?.textContent === 'Couldn’t load your ticketsJira could not be reached.Try again', 'A failed first read says why');
    broken = false;
    held.connections = [{ ...jiraConnection, state: 'error' }];
    notifyJiraChanged();
    await until(() => host.querySelector('.jira-out') !== null, 'The account signs out');
    held.connections = [jiraConnection];
    notifyJiraChanged();
    await until(() => listed(host) === 'ENG-7' && host.querySelector('.jira-out') === null, `Signing in again reads the tickets: ${listed(host)}`);

    done().click();
    await until(() => listed(host) === 'ENG-7,ENG-1,ENG-2', `Done lists the finished tickets: ${listed(host)}`);
    await until(() => !button('Load older ones', host).disabled, 'And offers older ones');
    button('Load older ones', host).click();
    await until(() => host.querySelector('[aria-label="Done"] > .slate-state')?.textContent === 'Couldn’t load more ticketsThat page could not be loaded.Try again', 'A page that fails says so');
    assert(listed(host) === 'ENG-7,ENG-1,ENG-2', 'What was listed stays, to try again');
    button('Try again', host).click();
    await until(() => listed(host) === 'ENG-7,ENG-1,ENG-2,ENG-3' && ![...host.querySelectorAll('button')].some(each => each.textContent === 'Load older ones'), 'The last page ends the list');
    done().click();
    await until(() => listed(host) === 'ENG-7', 'Finished tickets fold again');
  }
  finally { view.dispose(); }
}

/** A check of Jira brings its first page only; the tickets loaded after it must not leave with it. */
async function keepsWhatWasLoaded(): Promise<void> {
  const open = [7, 8].map(number => ticket(number, `Open ${number}`, TO_DO));
  const reads: (string | undefined)[] = [];
  installJira({ tickets: [], bridge: { listJiraIssues: async (_place, _query, refresh, nextPageToken) => {
    if (!refresh) return jiraPage([], { fetchedAt: null });
    reads.push(nextPageToken);
    return nextPageToken === undefined ? jiraPage(open.slice(0, 1), { nextPageToken: 'second' }) : jiraPage(open);
  } } });
  const view = await mount('#/jira');
  try {
    await until(() => listed(view.host) === 'ENG-7' && !button('Load more tickets', view.host).disabled, 'The first page shows');
    button('Load more tickets', view.host).click();
    await until(() => listed(view.host) === 'ENG-7,ENG-8', 'The second joins it');
    button('Check Jira now', view.host).click();
    await until(() => reads.length === 3 && button('Check Jira now', view.host).ariaDisabled !== 'true', 'Jira is asked again');
    assert(listed(view.host) === 'ENG-7,ENG-8' && reads.join() === ',second,', `Both pages are still there: ${listed(view.host)}`);
  }
  finally { view.dispose(); }
}

/** A failing pull request's own task fixes it, unless the user takes that back in time. */
async function startsAFixWithUndo(): Promise<void> {
  const fixed: string[] = [];
  const day = { day: '2026-01-01', generatedAt: ago(1), items: [], calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {},
    waiting: [{ group: 'work', checks: 'failing', fixable: true, chore: false, failsAgain: false, item: { ref: 'pr:owner/repository#1', reason: 'unfinished', action: 'open', title: 'Change 1', why: 'Checks failing', target: { kind: 'PULL', repo: 'owner/repository', number: 1 } } }] };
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
    const inChecks = element<HTMLButtonElement>('.mw-step', checks);
    assert(offers(act(view.row(1))) === 'Undo' && offers(inChecks) === 'Undo' && checks.querySelector('.mw-says')?.textContent === 'Starting the fix in 5s', 'The fix in the details waits as the row’s own button');
    await takeBack(inChecks);
    act(view.row(1)).click();
    await settle();
    assert(offers(act(view.row(1))) === 'Undo' && stateOf(view.row(1)) === 'Starting the fix in 5s', 'It waits, with Undo in its place');
    await takeBack(act(view.row(1)));
    assert(act(view.row(1)).textContent === 'Fix it' && fixed.length === 0, 'Undo takes it back before anything happens');
    act(view.row(1)).click();
    await view.pass();
    await until(() => stateOf(view.row(1)) === 'Fix started', 'Then it says so');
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

/** What is half written about a pull request in its details is there again after another row was read. */
async function keepsWhatIsHalfWritten(): Promise<void> {
  // They stay until the app quits, so no other scenario may open these.
  const rows = [row(81, { title: 'Share one client' }), row(82, { title: 'Read in batches' })];
  installBridge(rows, { detail: number => ({ ...WHOLE(number), recentActivity: [timelineActivity({ actor: ME.login, eventType: 'commented', remoteId: 71, timestamp: ago(80), body: 'My own words.' }), THREAD()] }) });
  const view = await mount();
  const { host } = view;
  const named = ['Pull request description', 'Edit comment', 'Reply to review thread'], boxes = () => named.flatMap(name => [...host.querySelectorAll<HTMLTextAreaElement>(`.mw-panel textarea[aria-label="${name}"]`)]);
  /** Its details, with what happened on it. */
  const open = async (number: number) => {
    element<HTMLButtonElement>('.mw-row__hit', view.row(number)).click();
    const fold = () => [...host.querySelectorAll<HTMLButtonElement>('.mw-panel .home-fold__row')].find(each => each.textContent?.startsWith('Activity'));
    await until(() => host.querySelector('.mw-panel h2')?.textContent === rows.find(each => each.number === number)?.title && fold() !== undefined, `The details of ${number} show`);
    if (fold()?.ariaExpanded !== 'true') fold()?.click();
    await until(() => host.querySelector('.mw-panel .decision-timeline .lrc') !== null, 'and its activity');
  };
  try {
    await open(81);
    button('Edit description', host).click(); await settle();
    element<HTMLButtonElement>('.mw-panel .pr-comment-card .pr-card-actions__trigger', host).click(); await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.pr-card-actions.is-open button')].find(each => each.textContent === 'Edit')?.click(); await settle();
    element<HTMLButtonElement>('.mw-panel .lrc__ask', host).click(); await settle();
    assert(boxes().length === 3, `All three are open: ${boxes().map(each => each.ariaLabel).join()}`);
    for (const box of boxes()) { changeInput(box, `Half of ${box.ariaLabel}`); await settle(); }
    await open(82);
    assert(boxes().length === 0, 'Another pull request has none of them');
    await open(81);
    assert(boxes().map(each => each.value).join() === named.map(each => `Half of ${each}`).join(), `They are as they were left: ${boxes().map(each => each.value).join() || 'gone'}`);
  }
  finally { view.dispose(); }
}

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
    await until(() => !button('Save changes', host).disabled, 'A label is ticked');
    button('Save changes', host).click();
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
    assert(part(host, 'About').textContent?.includes('about 4,000 sockets open') === true && /^\d+ more lines?$/.test(part(host, 'About').querySelector('.slate-tl-pill')?.textContent ?? ''), 'It says what it is about, the rest behind a pill');
    const newest = part(host, 'Newest comment');
    assert(newest.querySelector('.mw-ask__head > span')?.textContent === 'lee' && !newest.textContent?.includes('has been quiet'), 'A person’s words come before a bot’s');
    assert(part(host, 'Linked').textContent?.includes('Reuse one HTTP client') === true && part(host, 'Labels').textContent?.includes('client') === true && part(host, 'Assignees').textContent?.includes('morgan') === true, 'What it is tied to and who it is for follow');
    assert(calls.length === 0, `All of it was stored: ${JSON.stringify(calls)}`);

    const box = element<HTMLTextAreaElement>('textarea[aria-label="Reply to lee"]', newest, 'The box names who it answers');
    assert(button('Comment', newest).disabled, 'Nothing is sent without words');
    changeInput(box, 'Yes, it is in the next release.');
    await settle();
    button('Comment', newest).click();
    await settle();
    assert(replies(host) === 'Sending reply5sUndo' && made(calls, 'comment') === '[]', `It waits first: ${replies(host)}`);
    await view.pass();
    await until(() => replies(host) === 'Reply sent', 'What it answers stays, and says that it was sent');
    assert(part(host, 'Newest comment').querySelector('.mw-ask__head > span')?.textContent === 'lee', 'It is still lee’s question');
    assert(made(calls, 'comment') === '[["workspace-1",12,"Yes, it is in the next release."]]', `It is posted once: ${made(calls, 'comment')}`);
    changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Write a comment"]', part(host, 'Newest comment'), 'Words that were sent leave the box, for more'), 'It ships on Monday.');
    await settle();
    button('Comment', part(host, 'Newest comment')).click();
    await settle();
    assert(replies(host) === 'Sending comment5sUndo', `More words wait the same way: ${replies(host)}`);
    await takeBack(button('Undo', part(host, 'Newest comment')));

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
    await until(() => host.querySelector('.pr-people-picker__error')?.textContent === 'You cannot change this issue.', 'A refused change says why in the list');
    assert(part(host, 'Labels').textContent?.includes('bug') === true && host.querySelector('.mw-panel .mw-error') === null, 'It leaves the labels as they were, and says so once');
    button('Add labels', host).click();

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
    element<HTMLButtonElement>('.mw-panel__bar [aria-label="Open the whole page"]', host).click();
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
          assert(each.offsetHeight <= 62, `A row is at most two lines at ${state}, not ${each.offsetHeight}px`);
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
    readNoticeDigests: async () => [{ noticeId: notice.id, host: 'GitHub', pull: null, review: null, options, asked: 'Stop doubling the retry wait.', message: 'Fix what riley asked for, then tell me what is left.',
      report: 'The wait now stops at 30 seconds, and the log names the client.\n\nThe tests pass.', answer: 'The wait now stops at 30 seconds, and the log names the client.\n\nThe tests pass.' }],
    readAgentHistory: async () => ({ events: [], firstSequence: null, lastSequence: null, beforeCursor: null, afterCursor: null, latestSequence: 0 }),
    readAgentPendingApprovals: async () => [{ approvalId: 'a1', taskId: 'task-47', turnId: 'turn-1', occurredAt: ago(1), expiresAt: new Date(Date.now() + 12 * 60_000).toISOString(), title: 'Pull a test image',
      detail: 'docker pull registry.example.com/mirror-test:12', approvalKind: 'COMMAND', scope: [], sandboxed: false,
      availableDecisions: ['ALLOW_ONCE', 'ALLOW_FOR_TASK', 'DENY'], actionable: true }],
    getAssistantSuggestion: async () => null,
    sendWordsToTask: async (...args: unknown[]) => { calls.push({ operation: 'send', args }); return { queued: false }; },
    resolveAgentApproval: async (...args: unknown[]) => { calls.push({ operation: 'resolve', args }); return {}; },
    removeAppNotice: async (...args: unknown[]) => { calls.push({ operation: 'remove', args }); },
    ...bridge,
  } as unknown as Partial<Bridge> });
  return calls;
}

const said47 = (card: ParentNode) => [...card.querySelectorAll('.small-card__words > p')].map(each => each.textContent).join(' | ');

async function answersAnAgentInTheDetails(): Promise<void> {
  const show = showPage();
  let moved = true, hear: Parameters<Bridge['onAppNotices']>[0] = () => {};
  const calls = installAsk(ASKED, ['Ask riley to review #47 again.'], { onAppNotices: hears => { hear = hears; return () => {}; }, sendWordsToTask: async (...args: unknown[]) => {
    calls.push({ operation: 'send', args });
    return { queued: false, moved: moved ? 'sam pushed a commit after this was asked' : null };
  } } as Partial<Bridge>);
  const view = await mount('#/work', false);
  const { host } = view;
  const card = () => element('.mw-panel .small-card', host, 'The details show what the agent asks');
  const sent = () => calls.filter(call => call.operation === 'send').map(call => call.args);
  try {
    await until(() => view.row(47).querySelector('.mw-act')?.textContent === 'Answer', 'The row offers to answer');
    act(view.row(47)).click();
    await until(() => host.querySelectorAll('.mw-panel .assistant-drawer').length === 2, 'What was asked and answered is behind it');
    assert(document.activeElement === card().querySelector('textarea'), 'Answer puts the caret in its field');
    // A notice that comes later, of whatever task, brings every one of them anew.
    button('Find in my work', host).click();
    await settle();
    for (const next of [ASKED, { ...ASKED, id: 'question:next' }, ASKED]) {
      hear({ notices: [{ ...next }] } as Parameters<typeof hear>[0]);
      await settle();
      assert(document.activeElement === host.querySelector('.mw-find input'), `The caret stays where the user went: ${next.id} ${document.activeElement?.tagName}`);
    }
    key('Escape');
    await settle();
    assert(card().querySelector('.small-card__line')?.textContent === 'Claude needs your decision18m ago', `It says who asks since when: ${card().querySelector('.small-card__line')?.textContent}`);
    assert(said47(card()) === 'Ask riley to review #47 again? | Riley’s comment is fixed and answered.', `The step it proposes is the question: ${said47(card())}`);
    const message = element('.assistant-drawer', card()).textContent ?? '';
    assert(message.startsWith('Your last message') && message.includes('Fix what riley asked for'), `Its first fold is the message it follows: ${message}`);
    assert(card().getBoundingClientRect().top > element('.mw-facts', host).getBoundingClientRect().bottom, 'It is under where the pull request stands');
    const fold = [...card().querySelectorAll<HTMLButtonElement>('.assistant-drawer__head')][1];
    const [label, arrow] = [element('.assistant-drawer__label', fold), element<SVGElement>('.assistant-drawer__chevron', fold)].map(each => each.getBoundingClientRect());
    const edge = element('textarea', card()).getBoundingClientRect();
    assert(Math.abs(label.left - edge.left) <= 1 && Math.abs(arrow.right - edge.right) <= 1, `Its label starts where the question does and its arrow is at the end: ${label.left} ${edge.left} ${arrow.right} ${edge.right}`);
    fold.click();
    await settle();
    assert(card().querySelector('.assistant-drawer__body')?.textContent?.includes('the log names the client') === true, 'A fold opens under itself');

    button('Go ahead', card()).click();
    await settle();
    assert(card().textContent === 'You decidedAsk riley to review #47 again?Go aheadClaude gets your answer in5sUndo', `The answer waits: ${card().textContent}`);
    await takeBack(button('Undo', card()));
    assert(sent().length === 0 && button('Go ahead', card()) !== null, 'Undo takes it back before anything is sent');

    // Its card closes before the wait ends, and the answer still goes.
    button('Go ahead', card()).click();
    await settle();
    element<HTMLButtonElement>('[aria-label="Close the details"]', host).click();
    await view.pass();
    assert(JSON.stringify(sent().map(([task, words, , read]) => [task, words, read])) === '[["task-47","Ask riley to review #47 again.","read-1"]]', `It sends the agent's own words, on the read shown: ${JSON.stringify(sent())}`);
    act(view.row(47)).click();
    await until(() => host.querySelector('.mw-panel [role="alert"]')?.textContent === 'sam pushed a commit after this was asked. Nothing was sent.', 'Opened again, the details say why nothing went');
    moved = false;
    button('Send anyway', card()).click();
    await view.pass();
    assert(sent().length === 2 && sent()[1][3] === undefined, 'The next one goes anyway');
    assert(card().textContent?.startsWith('Sent') === true && card().querySelector('textarea') === null, `Sent, it does not ask again: ${card().textContent}`);
  }
  finally { view.dispose(); show(); }
}

/** Opens the details of the pull request whose agent asks, at what it asks. */
async function openAsked(view: Awaited<ReturnType<typeof mount>>): Promise<HTMLElement> {
  await until(() => view.row(47).querySelector('.mw-act')?.textContent === 'Answer', 'The row offers to answer');
  act(view.row(47)).click();
  await until(() => view.host.querySelector('.mw-agent') !== null, 'The details show what it asks');
  return element<HTMLElement>('.mw-agent', view.host);
}

async function answersWithItsChoicesOrAnApproval(): Promise<void> {
  const show = showPage();
  try {
    // Several answers: the first is picked, and the user's own words take its place.
    const asks = { ...ASKED, id: 'question:turn-2', message: 'Keep the old wait behind a setting, or remove it?' };
    let calls = installAsk(asks, ['Keep it behind a setting', 'Remove it']);
    let view = await mount('#/work', false);
    try {
      const asked = await openAsked(view);
      await until(() => asked.querySelectorAll('[role="radio"]').length === 2, 'It offers both answers');
      assert(said47(asked).startsWith(asks.message) && asked.querySelector('[role="radio"][aria-checked="true"]')?.textContent?.startsWith('Keep it behind a setting') === true, 'Its own question leads, with its pick chosen');
      const field = element<HTMLTextAreaElement>('textarea', asked);
      changeInput(field, 'Keep it until March');
      await settle();
      assert(asked.querySelector('[role="radio"][aria-checked="true"]') === null, 'Typing unpicks them');
      field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true }));
      await settle();
      assert(asked.querySelector('.small-card')?.textContent?.startsWith('You answered in your own words') === true && button('Undo', asked) !== undefined, `⌘↵ sends them: ${asked.querySelector('.small-card')?.textContent}`);
      await view.pass();
      assert(calls.find(call => call.operation === 'send')?.args[1] === 'Keep it until March', 'With just those words');
    }
    finally { view.dispose(); }

    const approval = { ...ASKED, id: 'approval:a1', kind: 'APPROVAL' as const, expiresAt: new Date(Date.now() + 12 * 60_000).toISOString() };
    calls = installAsk(approval, []);
    view = await mount('#/work', false);
    try {
      const asked = await openAsked(view);
      await until(() => asked.querySelector('.home-approval__what') !== null, 'It shows what would run');
      assert(said47(asked) === 'Let Claude run a command outside the sandbox?', `An approval asks in one line: ${said47(asked)}`);
      button('Allow once', asked).click();
      await settle();
      assert(calls.length === 0 && asked.querySelector('.small-card textarea, .small-card .is-primary') === null, 'It waits with Undo, and nothing else can be clicked');
      await view.pass();
      assert(JSON.stringify(calls[0]?.args.slice(0, 2)) === '["a1","ALLOW_ONCE"]' || JSON.stringify(calls[0]?.args.slice(0, 2)) === '["a1","ALLOW"]', `Then it is allowed: ${JSON.stringify(calls)}`);
    }
    finally { view.dispose(); }

    view = await mount('#/work', false);
    try {
      const enter = () => (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
      await until(() => view.row(47).querySelector('.mw-act')?.textContent === 'Answer', 'The row offers to answer');
      act(view.row(47)).click();
      await until(() => view.host.querySelector('.mw-agent .assistant-button.is-primary') !== null, 'The details show what would run');
      act(view.row(47)).focus(); otherKey(); enter(); act(view.row(47)).click();
      await until(() => document.activeElement?.textContent === 'Allow once', 'Return on it leads to the button in the details');
      assert(!enter(), 'which the same key does not press at once, before anybody has read what would run');
    }
    finally { view.dispose(); }
  }
  finally { show(); }
}

export function run() {
  return runScenarios([
    ['answers an agent in the details', answersAnAgentInTheDetails],
    ['answers with its choices, or an approval', answersWithItsChoicesOrAnApproval],
    ['starts a fix with Undo', startsAFixWithUndo],
    ['says what stops a pull request, with its fix', saysWhatStopsAPull],
    ['changes a pull request in the details', changesAPullInTheDetails],
    ['keeps what is half written in the details', keepsWhatIsHalfWritten],
    ['reads again what the list knows better', readsAgainWhatTheListKnowsBetter],
    ['reads and answers an issue', readsAndAnswersAnIssue],
    ['changes an issue in the details', changesAnIssueInTheDetails],
    ['reads an issue that is not stored', readsWhatIsNotStored],
    ['shows the pull request an issue waits on', showsThePullAnIssueWaitsOn],
    ['fits a narrow window', fitsANarrowWindow],
    ['moves tickets from the list', movesTicketsFromTheList],
    ['reads and answers a ticket', readsAndAnswersATicket],
    ['connects Jira and signs in again', connectsAndSignsInAgain],
    ['says what changed on which ticket', saysWhatChanged],
    ['changes a ticket’s fields in place', changesFieldsInPlace],
    ['picks whose tickets and which sprints', picksWhoseTicketsAndWhichSprints],
    ['ignores answers from the site left behind', ignoresTheSiteLeftBehind],
    ['loads more finished tickets', loadsMoreFinishedTickets],
    ['keeps the tickets loaded so far', keepsWhatWasLoaded],
    ['groups and filters by status', groupsAndFiltersByStatus],
    ['filters by when it last changed', filtersByWhenItLastChanged],
    ['says what it could not read', saysWhatItCouldNotRead],
    ['merges once after its wait, with Undo', mergesOnceAfterItsWait],
    ['shows a merge asked for on Home', showsAMergeAskedForOnHome],
    ['follows a merge to its group', followsAMergeToItsGroup],
    ['hears of a merge on its page', hearsOfAMergeOnItsPage],
    ['goes down the list with the keys', goesDownTheListWithTheKeys],
    ['goes down the tickets with the keys', goesDownTheTicketsWithTheKeys],
    ['refuses what changed and retries', refusesWhatChangedAndRetries],
    ['keeps each pull request’s account and commit', keepsEachPullsAccountAndRevision],
    ['replies where it was asked', repliesWhereItWasAsked],
    ['sends a reply while the details are away', sendsAReplyWhileTheDetailsAreAway],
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
const PEOPLE = [MINE, ANA, KENJI, SAM];
/** The Jira tab as someone's morning finds it: with a ticket beside it, as a team, on its own page, signed out, or before Jira is connected. */
export async function showJira(which: 'list' | 'team' | 'page' | 'out' | 'start'): Promise<void> {
  document.body.innerHTML = '';
  document.body.style.background = 'var(--background)';
  const { held } = installJira({
    connections: which === 'start' ? [] : [{ ...jiraConnection, state: which === 'out' ? 'error' : 'connected' }],
    tickets: [
      ticket(412, 'Nightly sync fails on one slow mirror', IN_PROGRESS, { type: 'Bug', updatedAt: ago(42), dueDate: '2027-01-09', body: 'One mirror answers slowly and the whole nightly sync is marked failed. Try again with a growing wait, and name the mirror in the log.', parent: { id: '300', key: 'ENG-300', title: 'Reliable sync', type: 'Epic' } }),
      ticket(431, 'Compaction leaves empty files behind', IN_PROGRESS, { type: 'Bug', priority: { id: '3', name: 'Medium' }, updatedAt: ago(180) }),
      ticket(447, 'Say how old a cached table list is', TO_DO, { priority: { id: '3', name: 'Medium' }, updatedAt: ago(300) }),
      ticket(398, 'Show mirror names in the sync log', IN_REVIEW, { type: 'Task', priority: { id: '4', name: 'Low' }, updatedAt: ago(1300) }),
      ticket(440, 'Sync stops when a mirror changes its certificate, and says nothing about it in the log or on the status page', IN_PROGRESS, { type: 'Bug', updatedAt: ago(1500) }),
      ticket(436, 'Group small files before a compaction', IN_PROGRESS, { type: 'Task', priority: { id: '3', name: 'Medium' }, updatedAt: ago(1600) }),
      ticket(420, 'Report the row count of each snapshot', IN_REVIEW, { priority: { id: '3', name: 'Medium' }, updatedAt: ago(1700) }),
      ticket(451, 'Keep the last good snapshot when a refresh fails', TO_DO, { type: 'Bug', updatedAt: ago(2900) }), ticket(455, 'Warn before a dropped table name is reused', TO_DO, { type: 'Task', priority: { id: '4', name: 'Low' }, updatedAt: ago(4400) }),
      ticket(401, 'Handle empty partitions', DONE, { completedAt: ago(5000), updatedAt: ago(5000) }),
    ].map((each, index) => which === 'team' ? { ...each, assignee: PEOPLE[index % PEOPLE.length] } : each),
    news: {
      412: [change('COMMENT', 42, { actor: SAM, text: 'Support hears about this one every Monday. Is a date known?' }), change('PRIORITY', 120, { from: 'Medium', to: 'High' }), change('DUE', 121, { to: '2027-01-09' }), change('STATUS', 26 * 60, { actor: MINE, from: 'To do', to: 'In progress' }), change('SPRINT', 72 * 60, { actor: KENJI, to: 'Sprint 31' })],
      431: [change('COMMENT', 180, { text: 'Is this the same cause as ENG-412? If so I will close mine.' })],
      447: [change('SPRINT', 300, { actor: KENJI, to: 'Sprint 31' })],
    },
    comments: [{ id: 'c2', parentId: null, author: SAM, body: 'Support hears about this one every Monday. Is a date known?', created: ago(42), updated: ago(42), mine: false, editableText: null },
      { id: 'c1', parentId: null, author: KENJI, body: 'The slow mirror does not always answer 503. Sometimes it does not answer at all.', created: ago(28 * 60), updated: ago(28 * 60), mine: false, editableText: null },
      { id: 'c3', parentId: 'c1', author: MINE, body: 'Good to know. I will treat a timeout the same way.', created: ago(27 * 60), updated: ago(27 * 60), mine: true, editableText: 'Good to know. I will treat a timeout the same way.' }],
    tasks: [TASKED('task-412', '412', 482, 'open'), TASKED('task-398', '398', 456, 'merged'), TASKED('task-420', '420', 460, 'open')],
    rows: [row(482, { title: 'Retry slow mirror downloads with a capped backoff', reviewDecision: 'CHANGES_REQUESTED', updatedAt: ago(200) }), row(456, { state: 'merged', mergedAt: ago(1300) }), row(460, { requestedReviewers: ['sam'] })],
  });
  held.looked = { 398: ago(24 * 60) };
  if (which === 'page') {
    held.tickets = held.tickets.map(each => each.id === '412' ? { ...each, task: { id: 'task-412', workspaceId: 'workspace-1' }, workspace: { id: 'workspace-1', name: 'repository' } } : each);
    const read = window.bridge.getJiraIssue;
    const related = (id: number, title: string, status: JiraIssue['status']) => ({ id: String(id), key: `ENG-${id}`, title, type: 'Subtask', status, priority: null, assignee: MINE });
    window.bridge.getJiraIssue = async (...args) => ({ ...await read(...args), reporter: SAM, children: [related(413, 'Wait longer after each failed try', DONE), related(414, 'Name the mirror in the log', IN_REVIEW), related(415, 'Try it on the staging mirrors', TO_DO)],
      links: [{ id: 'l1', relation: 'blocks', issue: related(460, 'Mirror health page for support', TO_DO) }, { id: 'l2', relation: 'relates to', issue: related(398, 'Show mirror names in the sync log', IN_REVIEW) }],
      richTextFields: [{ id: 'context', name: 'Additional context', body: 'Support hears about it most Mondays, after the weekend’s full sync.' }] });
    window.bridge.getAgentTask = async () => TASKED('task-412', '412', 482, 'open');
    const page = createFixtureRoot();
    page.host.className = 'browser-workspace';
    page.host.style.cssText = 'position:fixed;inset:0;';
    flushSync(() => page.root.render(<ZoomAsPage.Provider value><JiraTicketLayer location={{ connectionId: 'connection', cloudId: 'site', issueId: '412' }} onClose={() => {}} /></ZoomAsPage.Provider>));
    await until(() => page.host.querySelector('.jira-activity .slate-tl') !== null, 'The ticket’s page shows');
    await settle();
    return;
  }
  const view = await mount('#/jira');
  if (which === 'team') {
    button('My team', view.host).click();
    await until(() => view.host.querySelector('.jira-news__kind') !== null, 'The team’s changes show');
  }
  if (which === 'list') {
    element<HTMLButtonElement>('.jira-news__hit', ticketRow(view.host, 'ENG-412')).click();
    await until(() => view.host.querySelector('.mw-panel .slate-tl') !== null, 'The ticket shows');
  }
  await settle();
}

let asking: (() => void) | undefined;

/** What an agent asks in the details: its own question, with several answers, once one was sent, or for approval. */
export async function showAsk(which: 'details' | 'answers' | 'sent' | 'approval'): Promise<void> {
  asking?.();
  document.body.innerHTML = '';
  const hide = showPage();
  const notice: AppNotice = { ...ASKED, id: which === 'approval' ? 'approval:a1' : `question:${which}`, ...which === 'approval' ? { kind: 'APPROVAL', expiresAt: new Date(Date.now() + 12 * 60_000).toISOString() }
    : which === 'answers' ? { message: 'Keep the old wait behind a setting, or remove it?' } : {} };
  installAsk(notice, which === 'answers' ? ['Keep it behind a setting', 'Remove it'] : ['Ask riley to review #47 again.']);
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  const view = await mount('#/work', false);
  asking = () => { view.dispose(); hide(); };
  await openAsked(view);
  if (which === 'sent') { await until(() => view.host.querySelector('.mw-panel .is-primary') !== null, 'It asks'); button('Go ahead', view.host).click(); }
  await settle();
  (document.activeElement as HTMLElement | null)?.blur();
}
