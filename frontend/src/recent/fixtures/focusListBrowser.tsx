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
import AppSidebar from '../../AppSidebar';
import { noteOpened } from '../focus';
import type { AgentTaskDto, Bridge, RecentFilterQuery, RecentRowDto } from '../../types';
import type { RunningTask } from '../../agents/runningTaskModel';
import { setPinned } from '../../home/pinned';
import { refreshRunningTasks } from '../../agents/RunningTasks';
import { WorkList } from '../../WorkList';
import { OPEN_AS_PAGE } from '../../workListOpening';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { assert, button, changeInput, element, runScenarios, settle, textButton, until, workChipName, workRow } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import '../../index.css';

const HOUR = 3_600_000;
const ago = (hours: number) => new Date(Date.now() - hours * HOUR).toISOString();
const row = (id: string, hoursAgo: number, workspaceId = 'a', extra: Partial<RecentRowDto> = {}): RecentRowDto => ({
  id, type: 'PULL_REQUEST', itemKey: `pr:${id}`, number: 1, title: `Row ${id}`, repo: 'acme/lakehouse', workspaceId, mine: false, touchedAt: ago(hoursAgo), actedAt: ago(hoursAgo),
  reason: 'READ', reasonLabel: 'Read', htmlUrl: null, subtitle: null, snippet: null, textId: null, pullRequest: { state: 'OPEN', draft: false, queued: false }, ...extra,
});
const page = (rows: RecentRowDto[], nextCursor: string | null = null) =>
  ({ day: null, rows, nextCursor, endOfWindow: nextCursor === null, activeDays: [], retentionDays: 14 });

function bridge(fetchRecent: (query: RecentFilterQuery) => Promise<ReturnType<typeof page>>, extra: Partial<Bridge> = {}) {
  window.bridge = {
    fetchRecent,
    fetchRecentChanges: async () => [],
    getAppPreferences: async () => ({ theme: 'SYSTEM', taskRetentionDays: 7, recentRetentionDays: 14, prWarmCount: 30, autoMergeDelayMinutes: 60, focusWindowDays: 2 }),
    listRunningTasks: async () => [],
    getAgentTask: async (id: string) => ({ id, version: 1, archivedAt: null, pullRequest: null }) as unknown as AgentTaskDto,
    findStoredPullRequest: async () => null,
    onPullRequestsSynced: () => () => {},
    ...extra,
  } satisfies Partial<Bridge> as unknown as Bridge;
}

function Host({ workspaceId, opened }: { workspaceId: string | null; opened: string[] }) {
  return <WorkList workspace={workspaceId === null ? null : workspaceFixture({ id: workspaceId })} onOpenRecent={each => opened.push(each.id)} />;
}

const group = (name: string) => document.querySelector<HTMLElement>(`section[aria-label="${name}"]`);
const titles = (name: string) => [...group(name)?.querySelectorAll('.slate-witem-text') ?? []].map(each => each.textContent);
/** The tasks on a group's items, in order, by name. */
const links = (name: string) => [...group(name)?.querySelectorAll('.slate-wchip') ?? []].map(workChipName).join('|');
const menu = () => document.querySelector<HTMLElement>('.work-menu:popover-open');
const choices = () => [...menu()?.querySelectorAll('[role="menuitem"]') ?? []].map(item => item.textContent).join('|');
const sidebar = () => <AppSidebar workspace={null} onOpenRecent={() => {}} pane={{ width: 320, resizing: false, startResize: () => {} }} />;

/** Opens the filter from its icon and types into it. */
async function filterWork(text: string): Promise<HTMLInputElement> {
  const open = document.querySelector<HTMLInputElement>('[aria-label="Filter work"]');
  if (open === null) { button('Filter work (/)').click(); await settle(); }
  const input = element<HTMLInputElement>('[aria-label="Filter work"]');
  changeInput(input, text);
  await settle();
  return input;
}

/** Picks a choice in the View menu, which opens on a press as Radix menus do. */
async function chooseView(choice: string): Promise<void> {
  button('View options').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true, button: 0, pointerType: 'mouse' }));
  await settle();
  const item = [...document.querySelectorAll<HTMLElement>('[role="menuitemradio"]')].find(each => each.textContent === choice);
  assert(item !== undefined, `The View menu offers ${choice}`);
  item.click();
  await settle();
}

async function hiddenScopeChange() {
  // A window behind other apps is hidden; opening another workspace there must still show that workspace's items.
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
  const reads: (string | null)[] = [];
  bridge(async ({ workspace }) => {
    reads.push(workspace ?? null);
    return page(workspace === 'b' ? [row('b1', 1, 'b')] : [row('a1', 1), row('b1', 1, 'b')]);
  });
  const fixture = createFixtureRoot();
  const render = (workspaceId: string | null) => flushSync(() => fixture.root.render(<Host workspaceId={workspaceId} opened={[]} />));
  try {
    render(null);
    await until(() => titles('Focus').includes('Row a1'), 'Every workspace\'s items show outside a workspace');
    render('b');
    assert(!titles('Focus').includes('Row a1'), 'Another scope\'s rows never show while the new ones are read');
    await until(() => titles('Focus').includes('Row b1'), 'A hidden window still reads the open workspace');
    assert(JSON.stringify(reads) === '[null,"b"]', `One read per scope: ${JSON.stringify(reads)}`);
  }
  finally {
    fixture.dispose();
    Reflect.deleteProperty(document, 'visibilityState');
  }
}

async function windowAndLastHours() {
  const queries: RecentFilterQuery[] = [];
  bridge(async query => {
    queries.push(query);
    return query.cursor === undefined ? page([row('a1', 1), row('m3', 20)], 'older') : page([row('b2', 46), row('m3', 40)]);
  }, { fetchRecentChanges: async () => [{ itemKey: 'pr:m3', moved: true, wantsYou: false, summary: '2 new replies' }] });
  const opened: string[] = [];
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<Host workspaceId={null} opened={opened} />));
    await until(() => titles('Focus').length === 3, 'Focus lists the window\'s work');
    const today = new Date().toISOString().slice(0, 10);
    assert(queries.length === 2 && queries[1].cursor === 'older' && queries[0].to !== undefined && queries[0].from !== undefined && queries[0].from < today,
      `Focus reads day by day back to the window's start: ${JSON.stringify(queries)}`);
    assert(JSON.stringify(titles('Focus')) === '["Row m3","Row a1","Row b2"]',
      `What others moved comes first, then the newest, the window's last hours included: ${titles('Focus').join()}`);
    assert(group('Retiring') === null, 'There is no Retiring group');
    noteOpened(row('z9', 80, 'a', { title: 'Row z9' }));
    await until(() => titles('Focus')[0] === 'Row z9', 'What you just opened from ⌘K tops Focus at once');
    workRow('Row b2').click();
    assert(opened.join() === 'b2', 'A row opens its item');
  }
  finally { fixture.dispose(); }
}

async function filterAndRunning() {
  const task = { id: 't1', workspaceId: 'a', title: 'Bump Parquet to 1.15', repository: 'acme/lakehouse', kind: 'TASK', targetId: 't1', status: 'RUNNING',
    startedAt: ago(1), expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false } satisfies RunningTask;
  bridge(async () => page([row('a1', 1, 'a', { title: 'Cache Parquet footers' }), row('b2', 2, 'a', { title: 'Reject invalid table properties' }),
    row('t1', 1, 'a', { type: 'TASK', itemKey: 'task:t1', title: 'Bump Parquet to 1.15' })]), { listRunningTasks: async () => [task] });
  const fixture = createFixtureRoot();
  flushSync(() => fixture.root.render(sidebar()));
  try {
    await until(() => titles('Focus').length === 2, 'Focus lists the window\'s work');
    assert(document.querySelector('.app-sidebar [role="tablist"]') === null && element('.app-sidebar__traffic').nextElementSibling?.classList.contains('work-list') === true
      && element('.slate-wnav-title').textContent === 'Work' && document.querySelector('[aria-label="Filter work"]') === null,
    'The work list starts with its heading, its filter behind an icon');
    assert(group('Working') !== null && !titles('Focus').includes('Bump Parquet to 1.15'), 'A running task shows under Working, not again under Focus');

    const filter = await filterWork('parquet');
    assert(document.activeElement === filter, 'The filter icon opens a focused field');
    assert(JSON.stringify(titles('Focus')) === '["Cache Parquet footers"]' && titles('Working').includes('Bump Parquet to 1.15'),
      `Typing narrows every section: ${titles('Focus').join()}`);
    await filterWork('parquet orc');
    assert(group('Focus') === null && group('Working') === null && element('.slate-wnav-empty').textContent?.includes('parquet orc') === true,
      'Every word must match; nothing left says so');
    const escape = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
    filter.dispatchEvent(escape);
    await settle();
    // Handled here, the Escape leaves an open card alone.
    assert(escape.defaultPrevented && document.querySelector('[aria-label="Filter work"]') === null && titles('Focus').length === 2, 'Escape clears the filter and closes it');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: '/', bubbles: true, cancelable: true }));
    await settle();
    assert(document.activeElement === document.querySelector('[aria-label="Filter work"]'), '/ opens the filter from anywhere outside a field');
  }
  finally { fixture.dispose(); }
}

async function rowMenus() {
  const archived: string[] = [];
  window.localStorage.removeItem('shifting.attention.pinned.v1');
  bridge(async () => page([
    row('p1', 1, 'a', { title: 'Cache Parquet footers', htmlUrl: 'https://github.com/acme/lakehouse/pull/1' }),
    row('t2', 2, 'a', { type: 'TASK', itemKey: 'task:t2', title: 'Summarize open review comments' }),
    row('b3', 3, 'a', { title: 'Reject invalid table properties', number: 3 }),
  ]), {
    getAgentTask: async (id: string) => ({ id, version: 4, archivedAt: null, pullRequest: null }) as unknown as AgentTaskDto,
    findStoredPullRequest: async () => null,
    onPullRequestsSynced: () => () => {},
    archiveAgentTask: async (id: string, _workspaceId: string, version: number) => { archived.push(`${id}@${version}`); return {} as AgentTaskDto; },
  });
  const fixture = createFixtureRoot();
  flushSync(() => fixture.root.render(sidebar()));
  const more = (name: string) => button(`More actions for ${name}`);
  try {
    await until(() => titles('Focus').length === 3, 'Focus lists the rows');
    assert(group('Pinned') === null, 'Pinned stays out of the list while nothing is pinned');
    const inset = (selector: string) => element(selector, group('Focus') ?? document).getBoundingClientRect().left;
    assert(inset('.slate-witem-icon') === inset('.slate-wnav-gtitle'), `Focus's heading and its row icons line up: ${inset('.slate-witem-icon')}`);
    more('Cache Parquet footers').click(); await settle();
    assert(choices() === 'Pin|Open on GitHub|Copy link|Remove from list', `A pull request's menu: ${choices()}`);
    assert(document.activeElement?.textContent === 'Pin', `The open menu takes focus: ${document.activeElement?.textContent}`);
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
    assert(document.activeElement === more('Cache Parquet footers'), 'Closing the menu gives focus back to …');
    workRow('Summarize open review comments').dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })); await settle();
    assert(menu()?.getAttribute('aria-label') === 'Summarize open review comments menu', 'Right-click opens the row\'s menu');
    assert(choices() === 'Pin|Archive|Delete task…', `A task's menu: ${choices()}`);
    textButton('Archive', menu() ?? document).click();
    await until(() => !titles('Focus').includes('Summarize open review comments'), 'An archived task leaves Focus');
    assert(archived.join() === 't2@4', `Archive sends the task's version: ${archived.join()}`);
    more('Cache Parquet footers').click(); await settle();
    textButton('Pin', menu() ?? document).click();
    await until(() => titles('Pinned').includes('Cache Parquet footers'), 'Pin moves the row to Pinned');
    assert(!titles('Focus').includes('Cache Parquet footers'), 'A pinned row leaves Focus');
    more('Reject invalid table properties').click(); await settle();
    textButton('Remove from list', menu() ?? document).click();
    await until(() => !titles('Focus').includes('Reject invalid table properties'), 'Remove from list takes the row off Focus');
    assert(window.localStorage.getItem('shifting:focus-removed')?.includes('pr:b3') === true, 'The removal is kept across restarts');
  }
  finally {
    fixture.dispose();
    window.localStorage.removeItem('shifting.attention.pinned.v1');
    window.localStorage.removeItem('shifting:focus-removed');
  }
}

async function tasksAsPulls() {
  window.localStorage.removeItem('shifting.attention.pinned.v1');
  const running = { id: 't6', workspaceId: 'a', title: 'Plan wide joins', repository: 'acme/lakehouse', kind: 'TASK', targetId: 't6', status: 'RUNNING', startedAt: ago(1),
    expiresAt: null, pullRequestNumber: 77, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false } satisfies RunningTask;
  const review = (id: string, title: string, status: RunningTask['status'], number: number): RunningTask =>
    ({ ...running, id, targetId: id, kind: 'REVIEW', title: `Review: ${title}`, status, pullRequestNumber: number });
  const ciFix = (id: string, number: number): RunningTask =>
    ({ ...running, id, targetId: String(number), kind: 'CI_FIX', title: `Get CI green on #${number}`, status: 'COMPLETED', pullRequestNumber: number });
  // #42 has a Recent row but no development task. #77 has both. #9 has neither.
  const reviews = [review('r1', 'Check partition selection', 'COMPLETED', 42), review('r2', 'Retry stale snapshot reads again', 'RUNNING', 77),
    review('r3', 'Speed up planning', 'COMPLETED', 77), review('r4', 'Add ORC bloom filters', 'COMPLETED', 9), ciFix('c1', 77), ciFix('c2', 9)];
  // A finished review with no pull request, whose work ends again later.
  let trimEnded = ago(1);
  const trim = (): RunningTask => ({ ...review('r5', 'Trim stale snapshots', 'COMPLETED', 1), pullRequestNumber: null, endedAt: trimEnded });
  const pulls: Record<string, { number: number; title: string }> = { t5: { number: 3152, title: 'Retry stale snapshot reads' }, t6: { number: 77, title: 'Speed up planning for wide joins' } };
  bridge(async () => page([
    row('t5', 2, 'a', { type: 'TASK', itemKey: 'task:t5', title: 'Retry the snapshot read', repo: 'contributor/copy' }),
    row('t6', 1, 'a', { type: 'TASK', itemKey: 'task:t6', title: 'Plan wide joins' }),
    row('p77', 1, 'a', { title: 'Speed up planning for wide joins', number: 77 }),
    row('p42', 1, 'a', { title: 'Check partition selection', number: 42 }),
  ]), {
    listRunningTasks: async () => [running, ...reviews, trim()],
    // A host that predates repository names on linked PRs still knows which repository the fork monitors.
    getWorkspace: async id => workspaceFixture({ id, topology: 'FORK', selectedRepo: 'copy', monitoredOwner: 'acme', monitoredRepo: 'lakehouse' }),
    getAgentTask: async (id: string) => ({ id, version: 1, archivedAt: null,
      pullRequest: pulls[id] === undefined ? null : { ...pulls[id], state: 'OPEN', draft: false } }) as unknown as AgentTaskDto,
    findStoredPullRequest: async () => null,
    onPullRequestsSynced: () => () => {},
  });
  const fixture = createFixtureRoot();
  const opened: RecentRowDto[] = [];
  flushSync(() => fixture.root.render(<AppSidebar workspace={null} onOpenRecent={row => opened.push(row)} pane={{ width: 320, resizing: false, startResize: () => {} }} />));
  // Every row in Working, pull requests and the tasks under them.
  const workingNames = () => [...group('Working')?.querySelectorAll('.slate-witem-text, .slate-wchip') ?? []]
    .map(each => each.classList.contains('slate-wchip') ? workChipName(each) : each.textContent).toSorted().join('|');
  const tasksUnder = (id: string) => [...document.querySelectorAll(`[data-id="${id}"] .slate-wchip`)].map(workChipName).join('|');
  try {
    await until(() => titles('Focus').includes('Retry stale snapshot reads'), 'A task that opened a pull request shows as that pull request');
    assert(JSON.stringify(titles('Focus')) === '["Retry stale snapshot reads"]', `Focus leaves out task rows and the pull request Working lists: ${titles('Focus').join()}`);
    workRow('Retry stale snapshot reads', group('Focus') ?? document).click();
    assert(opened[0]?.repo === 'acme/lakehouse' && opened[0].number === 3152 && opened[0].workspaceId === 'a', 'The fork task opens its upstream pull request');
    assert(tasksUnder('working:pr:a:acme/lakehouse#77') === 'Get CI green on #77|Retry stale snapshot reads again|Speed up planning|Plan wide joins',
      `Working lists the pull request the task opened, with every task on it: ${tasksUnder('working:pr:a:acme/lakehouse#77')}`);
    assert(workingNames() === ['Add ORC bloom filters', 'Check partition selection', 'Get CI green on #77', 'Get CI green on #9', 'Plan wide joins', 'Pull request #42',
      'Pull request #77', 'Pull request #9', 'Retry stale snapshot reads again', 'Speed up planning', 'Trim stale snapshots'].join('|'),
    `A review stays in Working even if its PR has a Recent row: ${workingNames()}`);
    button('More actions for Trim stale snapshots').click(); await settle();
    textButton('Remove from list', menu() ?? document).click();
    await until(() => !workingNames().includes('Trim stale snapshots'), 'A finished review can be removed from Working');
    trimEnded = new Date(Date.now() + 1000).toISOString();
    refreshRunningTasks();
    await until(() => workingNames().includes('Trim stale snapshots'), 'It comes back once its work ends again');
    button('More actions for Retry stale snapshot reads').click(); await settle();
    assert(choices() === 'Pin|Open on GitHub|Copy link|Open its task|Remove from list', `Its menu reaches the task too: ${choices()}`);
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();

    setPinned({ key: 'acme/lakehouse#9', title: 'Add ORC bloom filters', reference: '#9', target: { kind: 'pull', repo: 'acme/lakehouse', number: 9, workspaceId: 'a' } }, true);
    await until(() => !workingNames().includes('#9'), 'Pinning a pull request takes its tasks out of Working');
    assert(links('Pinned') === 'Add ORC bloom filters|Get CI green on #9', `They hang from it under Pinned: ${links('Pinned')}`);
    workRow('Retry stale snapshot reads again').dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })); await settle();
    assert(textButton('Remove from list', menu() ?? document).getAttribute('aria-disabled') === 'true', 'A running review stays until it finishes');
    textButton('Pin', menu() ?? document).click();
    await until(() => !workingNames().includes('Retry stale snapshot reads again'), 'A pinned review leaves Working');
    assert(document.querySelector('[data-id="pinned:review:r2"] .slate-wstatus[data-status="running"]') !== null, 'It works on under Pinned');
  }
  finally {
    fixture.dispose();
    window.localStorage.removeItem('shifting.attention.pinned.v1');
  }
}

async function viewAndHandoff() {
  const realNow = Date.now;
  let now = realNow();
  Date.now = () => now;
  const task = (number: number, title: string, pullRequestTitle: string, hours: number): RunningTask => ({
    id: `dev-${number}`, targetId: `dev-${number}`, workspaceId: 'a', repository: 'acme/lakehouse', title, kind: 'TASK', pullRequestNumber: number,
    pullRequestTitle, startedAt: ago(hours + 1), endedAt: ago(hours), expiresAt: ago(hours - 8), status: 'COMPLETED', parentId: null,
    branch: null, model: 'Opus 5.5', issueNumber: null, jiraKey: null, waiting: false,
  });
  const working = task(812, 'Add date filters to export', 'Filter reports by date', 7);
  const review: RunningTask = { ...working, kind: 'REVIEW', id: 'review-812', targetId: 'review-812', title: 'Check time zone handling' };
  const pinned = task(24, 'Remove duplicate reads', 'Cache table metadata', 70);
  const focused = task(128, 'Retry failed requests', 'Handle expired sessions', 17);
  const older = task(93, 'Check column names', 'Validate imported CSV files', 46);
  const tasks = [working, review, pinned, focused, older];
  bridge(async () => page([]), {
    listRunningTasks: async (_ids, pulls) => tasks.filter(task => task !== pinned || pulls?.includes('acme/lakehouse#24')),
    findStoredPullRequest: async () => null,
    onPullRequestsSynced: () => () => {},
  });
  setPinned({ key: 'acme/lakehouse#24', title: 'Cache table metadata', reference: '#24',
    target: { kind: 'pull', workspaceId: 'a', repo: 'acme/lakehouse', number: 24 } }, true);
  const fixture = createFixtureRoot();
  const names = ['Pinned', 'Working', 'Focus'];
  try {
    window.localStorage.removeItem('shifting.sidebar-row-style');
    flushSync(() => fixture.root.render(<AppSidebar workspace={null} onOpenRecent={() => {}} pane={{ width: 260, resizing: false, startResize: () => {} }} />));
    await until(() => names.every(name => group(name)?.querySelector('.slate-wchip') !== null), 'All three sections put tasks on their pull requests');
    assert(links('Working') === 'Add date filters to export|Check time zone handling', 'One PR leads both the development and review task');
    assert(links('Pinned') === pinned.title && links('Focus') === `${focused.title}|${older.title}`, `Each section names its linked tasks: ${links('Focus')}`);
    const body = element('.slate-wnav-body');
    assert(body.scrollWidth <= body.clientWidth, 'Task chips fit a narrow sidebar');
    await filterWork('expired requests');
    assert(links('Focus') === focused.title && titles('Focus').length === 1, 'A search can match the PR and its linked task together');
    button('Close filter').click(); await settle();
    await chooseView('Compact');
    assert(names.every(name => !group(name)?.querySelector('.slate-wchip, .slate-witem-meta'))
      && window.localStorage.getItem('shifting.sidebar-row-style') === 'compact', 'Compact, from the View menu, applies to every section and is kept');
    // How far a row's text stops from the row's right edge.
    const spare = (name: string) => {
      const main = workRow(name);
      return main.getBoundingClientRect().right - element('.slate-witem-body', main).getBoundingClientRect().right;
    };
    const edge = body.getBoundingClientRect().right - element('.slate-witem-body', workRow('Handle expired sessions')).getBoundingClientRect().right;
    assert(spare('Handle expired sessions') === 4 && edge === 11,
      `An idle row's text stops 11px from the list's edge, its scrollbar's track included: ${spare('Handle expired sessions')} and ${edge}`);
    workRow('Handle expired sessions').focus();
    assert(spare('Handle expired sessions') === 34, `The text makes room for the … button: ${spare('Handle expired sessions')}`);
    review.endedAt = new Date(now).toISOString();
    refreshRunningTasks();
    await until(() => links('Working') === review.title, 'A compact pull request shows a dot for the review that just finished');
    const more = button('More actions for Filter reports by date');
    const dot = workRow(review.title);
    assert(more.getBoundingClientRect().right <= dot.getBoundingClientRect().left, 'The … button sits beside the dot, never over it');
    assert(spare('Filter reports by date') === 34, `A row with a dot keeps room for it: ${spare('Filter reports by date')}`);
    const reached: unknown[] = [];
    const reach = (event: Event) => { reached.push((event as CustomEvent).detail); };
    window.addEventListener(OPEN_AS_PAGE, reach);
    workRow('Filter reports by date').click(); await settle();
    assert(links('Working') === review.title, 'Opening the pull request leaves its review unread');
    dot.click(); await settle();
    window.removeEventListener(OPEN_AS_PAGE, reach);
    assert(JSON.stringify(reached.map(each => (each as { kind: string }).kind)) === '["pull","review"]' && links('Working') === '',
      `The row opens the pull request; its dot opens the review and clears: ${JSON.stringify(reached)}`);
    await chooseView('Repository');
    assert(element('nav.slate-wnav').dataset.mode === 'repo' && group('acme/lakehouse') !== null && group('Working') === null
      && window.localStorage.getItem('shifting.work-nav-mode') === 'repo', 'Repository groups the work by its repository instead');
    await chooseView('Sections');
    await chooseView('Detailed');
    now += HOUR;
    refreshRunningTasks();
    await until(() => group('Working') === null && links('Focus').includes(review.title),
      'At exactly eight hours the entire PR moves into Focus with both task names');
    assert(titles('Focus').filter(title => title === 'Filter reports by date').length === 1, 'The PR still appears just once');
    workRow('Filter reports by date').click(); await settle();
    refreshRunningTasks(); await settle();
    assert(group('Working') === null && links('Focus').includes(working.title), 'Opening the PR leaves it in Focus');
    for (const each of [working, review]) each.expiresAt = new Date(now + 8 * HOUR).toISOString();
    refreshRunningTasks();
    await until(() => links('Working').includes(working.title) && !links('Focus').includes(working.title), 'A change to the PR returns its whole group to Working');
    const split = { ...task(813, 'Export archived reports', 'Support archived reports', 0), parentId: working.id };
    tasks.push(split);
    setPinned({ key: 'acme/lakehouse#812', title: 'Old report title', reference: '#812',
      target: { kind: 'pull', workspaceId: 'a', repo: 'acme/lakehouse', number: 812 } }, true);
    refreshRunningTasks();
    await until(() => links('Working').includes(split.title), 'A split with its own PR remains visible even when the parent PR is pinned');
    assert(titles('Pinned').includes('Filter reports by date') && links('Pinned').includes(review.title),
      'The pinned group uses the current PR title and keeps its own linked tasks');
    const standalone = { ...task(100, 'Review the preflight checks', '', 9), id: 'before-pr', targetId: 'early-review', kind: 'REVIEW' as const,
      pullRequestNumber: null, pullRequestTitle: null };
    tasks.push(standalone);
    refreshRunningTasks();
    await until(() => titles('Focus').includes(standalone.title), 'A review without a PR also reaches Focus');
    const pages: unknown[] = [];
    const asPage = (event: Event) => { pages.push((event as CustomEvent).detail); };
    window.addEventListener(OPEN_AS_PAGE, asPage);
    workRow(standalone.title, group('Focus') ?? document).click(); await settle();
    window.removeEventListener(OPEN_AS_PAGE, asPage);
    assert(JSON.stringify(pages) === '[{"kind":"review","reviewId":"early-review","workspaceId":"a"}]' && titles('Focus').includes(standalone.title),
      'The review opens its own conversation and stays in Focus');
  }
  finally {
    fixture.dispose();
    Date.now = realNow;
    window.localStorage.removeItem('shifting.sidebar-row-style');
    window.localStorage.removeItem('shifting.work-nav-mode');
    window.localStorage.removeItem('shifting.attention.pinned.v1');
  }
}

export const run = () => runScenarios([
  ['Density and grouping come from the View menu, and the eight-hour handoff keeps the linked tasks together', viewAndHandoff],
  ['A pull request shows once, with the task that opened it and its reviews and CI fixes under it', tasksAsPulls],
  ['Every row has one menu, from … or right-click, to pin, archive or reach it', rowMenus],
  ['A workspace change reads its own items even while the window is hidden', hiddenScopeChange],
  ['The work list starts with its heading, and its filter narrows every section', filterAndRunning],
  // Last: what it opens stays noted for the rest of the page's life.
  ['Focus reads the window, puts moved work first, keeps its last hours and tops what you just opened', windowAndLastHours],
]);
