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
import { FocusSection, useFocusRows } from '../FocusList';
import { dayLabel, noteOpened } from '../focus';
import type { AgentTaskDto, Bridge, RecentFilterQuery, RecentRowDto } from '../../types';
import type { RunningTask } from '../../agents/runningTaskModel';
import { setPinned } from '../../home/pinned';
import { refreshRunningTasks } from '../../agents/RunningTasks';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { assert, button, changeInput, element, runScenarios, settle, textButton, until } from '../../fixtures/harness';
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
    ...extra,
  } satisfies Partial<Bridge> as unknown as Bridge;
}

function Host({ workspaceId, opened }: { workspaceId: string | null; opened: string[] }) {
  const { focus, retiring, now } = useFocusRows(workspaceId, () => false);
  return <>
    <FocusSection label="Focus" items={focus} now={now} onOpenRow={each => opened.push(each.id)} />
    <FocusSection label="Retiring" items={retiring} now={now} onOpenRow={each => opened.push(each.id)} />
  </>;
}

const titles = (label: string) => [...document.querySelectorAll(`[aria-label="${label} navigation"] .app-sidebar__label`)].map(each => each.textContent);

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
    await until(() => document.querySelector('[aria-label="Row a1"]') !== null, 'Every workspace\'s items show outside a workspace');
    render('b');
    assert(document.querySelector('[aria-label="Row a1"]') === null, 'Another scope\'s rows never show while the new ones are read');
    await until(() => document.querySelector('[aria-label="Row b1"]') !== null, 'A hidden window still reads the open workspace');
    assert(JSON.stringify(reads) === '[null,"b"]', `One read per scope: ${JSON.stringify(reads)}`);
  }
  finally {
    fixture.dispose();
    Reflect.deleteProperty(document, 'visibilityState');
  }
}

async function windowAndRetiring() {
  const queries: RecentFilterQuery[] = [];
  bridge(async query => {
    queries.push(query);
    return query.cursor === undefined ? page([row('a1', 1), row('m3', 20)], 'older') : page([row('b2', 46), row('m3', 40)]);
  }, { fetchRecentChanges: async () => [{ itemKey: 'pr:m3', moved: true, wantsYou: false, summary: '2 new replies' }] });
  const opened: string[] = [];
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<Host workspaceId={null} opened={opened} />));
    await until(() => titles('Retiring').length === 1, 'The window\'s last three hours show under Retiring');
    const today = new Date().toISOString().slice(0, 10);
    assert(queries.length === 2 && queries[1].cursor === 'older' && queries[0].to !== undefined && queries[0].from !== undefined && queries[0].from < today,
      `Focus reads day by day back to the window's start: ${JSON.stringify(queries)}`);
    assert(JSON.stringify(titles('Focus')) === '["Row m3","Row a1"]', `What others moved comes first, then the newest: ${titles('Focus').join()}`);
    assert(element('[aria-label="Retiring navigation"] .app-sidebar__meta').textContent === '2h left', 'A retiring row says how long it has');
    assert(element('[aria-label="Focus navigation"]').firstElementChild?.classList.contains('nav-row') === true, 'Today\'s rows need no line above them');
    noteOpened(row('z9', 80, 'a', { title: 'Row z9' }));
    await until(() => titles('Focus')[0] === 'Row z9', 'What you just opened from ⌘K tops Focus at once');
    button('Row b2').click();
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
  flushSync(() => fixture.root.render(<AppSidebar workspace={null} onOpenRecent={() => {}} pane={{ width: 320, resizing: false, startResize: () => {} }} />));
  try {
    await until(() => titles('Focus').length === 2, 'Focus lists the window\'s work');
    const time = () => element('[aria-label="Focus navigation"] .app-sidebar__meta');
    assert(getComputedStyle(time()).display === 'none', 'A Focus row keeps its time out of sight');
    assert(document.querySelector('.app-sidebar [role="tablist"]') === null
      && element('.app-sidebar__traffic').nextElementSibling?.classList.contains('work-filter') === true, 'The work list starts with its filter, no icons above it');
    assert(document.querySelector('[aria-label="Running tasks"]') !== null && !titles('Focus').includes('Bump Parquet to 1.15'),
      'A running task shows under Running, not again under Focus');

    const filter = element<HTMLInputElement>('[aria-label="Filter your work"]');
    changeInput(filter, 'parquet');
    await settle();
    assert(JSON.stringify(titles('Focus')) === '["Cache Parquet footers"]' && document.querySelector('[aria-label="Running tasks"]') !== null,
      `Typing narrows every section: ${titles('Focus').join()}`);
    assert(element('.work-filter__count').textContent === '2', 'The box counts what still shows');
    changeInput(filter, 'parquet orc');
    await settle();
    assert(document.querySelector('section[aria-label="Focus"]') === null && element('.app-sidebar__empty').textContent?.includes('parquet orc') === true,
      'Every word must match; nothing left says so');
    filter.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(filter.value === '' && titles('Focus').length === 2, 'Escape clears the filter');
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
  flushSync(() => fixture.root.render(<AppSidebar workspace={null} onOpenRecent={() => {}} pane={{ width: 320, resizing: false, startResize: () => {} }} />));
  const rowOf = (name: string) => element(`[aria-label="Focus navigation"] .nav-row:has([aria-label="${name}"])`);
  const items = (name: string) => [...rowOf(name).querySelectorAll('[role="menuitem"]')].map(item => item.textContent).join('|');
  try {
    await until(() => titles('Focus').length === 3, 'Focus lists the rows');
    assert(element('section[aria-label="Pinned"]').textContent === 'Pinned', 'Only the heading shows when nothing is pinned');
    const inset = (selector: string) => element(selector).getBoundingClientRect().left - element('.app-sidebar').getBoundingClientRect().left;
    const icon = inset('.app-sidebar__focus .app-sidebar__item > span:first-child');
    assert(icon > 0 && icon <= 12 && icon === inset('.app-sidebar__focus .app-sidebar__pinned-heading > span'),
      `Focus and its row icons share the compact sidebar inset: ${icon}`);
    button('More for Cache Parquet footers').click(); await settle();
    assert(items('Cache Parquet footers') === 'Pin|Open on GitHub|Copy link|Remove from list', `A pull request's menu: ${items('Cache Parquet footers')}`);
    assert(document.activeElement?.textContent === 'Pin', `The open menu takes focus: ${document.activeElement?.textContent}`);
    assert(getComputedStyle(element('.app-sidebar__meta', rowOf('Cache Parquet footers'))).display !== 'none', 'An open menu shows its row\'s time');
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
    assert(document.activeElement === button('More for Cache Parquet footers'), 'Closing the menu gives focus back to ⋯');
    rowOf('Summarize open review comments').dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })); await settle();
    assert(button('More for Summarize open review comments').getAttribute('aria-expanded') === 'true', 'Right-click opens the row\'s menu');
    assert(items('Summarize open review comments') === 'Pin|Archive|Delete task…', `A task's menu: ${items('Summarize open review comments')}`);
    textButton('Archive', rowOf('Summarize open review comments')).click();
    await until(() => !titles('Focus').includes('Summarize open review comments'), 'An archived task leaves Focus');
    assert(archived.join() === 't2@4', `Archive sends the task's version: ${archived.join()}`);
    button('More for Cache Parquet footers').click(); await settle();
    textButton('Pin', rowOf('Cache Parquet footers')).click();
    await until(() => document.querySelector('[aria-label="Pinned navigation"] [aria-label="Cache Parquet footers"]') !== null, 'Pin moves the row to Pinned');
    assert(!titles('Focus').includes('Cache Parquet footers'), 'A pinned row leaves Focus');
    button('More for Reject invalid table properties').click(); await settle();
    textButton('Remove from list', rowOf('Reject invalid table properties')).click();
    await until(() => !titles('Focus').includes('Reject invalid table properties'), 'Remove from list takes the row off Focus');
    assert(window.localStorage.getItem('shifting:focus-removed')?.includes('pr:b3') === true, 'The removal is kept across restarts');
  }
  finally {
    fixture.dispose();
    window.localStorage.removeItem('shifting.attention.pinned.v1');
    window.localStorage.removeItem('shifting:focus-removed');
  }
}

async function dayLines() {
  window.localStorage.removeItem('shifting:focus-folded-days');
  bridge(async () => page([row('n1', 0, 'a', { title: 'Retry flaky catalog lookups', number: 11 }),
    row('d1', 26, 'a', { title: 'Trim memory used by sort buffers', number: 12 }), row('d2', 26, 'a', { title: 'Show split counts', number: 13 })]));
  const fixture = createFixtureRoot();
  flushSync(() => fixture.root.render(<AppSidebar workspace={null} onOpenRecent={() => {}} pane={{ width: 320, resizing: false, startResize: () => {} }} />));
  const day = dayLabel(Date.now() - 26 * HOUR, Date.now());
  const line = () => element<HTMLButtonElement>('[aria-label="Focus navigation"] .focus-day');
  try {
    await until(() => titles('Focus').length === 3, 'Focus lists today and an earlier day');
    assert(document.querySelectorAll('.focus-day').length === 1 && line().getAttribute('aria-label') === day
      && getComputedStyle(element('.focus-day__label', line())).display === 'none', 'An earlier day starts with a short line whose name waits for the pointer');
    line().click(); await settle();
    assert(JSON.stringify(titles('Focus')) === '["Retry flaky catalog lookups"]' && line().getAttribute('aria-label') === `${day}, 2 hidden`
      && element('.focus-day__label', line()).textContent === `${day} · 2` && getComputedStyle(element('.focus-day__label', line())).display !== 'none',
      `A folded day shows its name and count: ${line().textContent}`);
    assert(window.localStorage.getItem('shifting:focus-folded-days')?.includes(new Date(Date.now() - 26 * HOUR).toDateString()) === true, 'The fold is kept across restarts');
    const filter = element<HTMLInputElement>('[aria-label="Filter your work"]');
    changeInput(filter, 'split'); await settle();
    assert(JSON.stringify(titles('Focus')) === '["Show split counts"]', `A filter opens folded days so matches show: ${titles('Focus').join()}`);
    changeInput(filter, ''); await settle();
    assert(titles('Focus').length === 1, 'Clearing the filter folds the day again');
    line().click(); await settle();
    assert(titles('Focus').length === 3 && line().getAttribute('aria-expanded') === 'true', 'Clicking the line opens the day');
  }
  finally {
    fixture.dispose();
    window.localStorage.removeItem('shifting:focus-folded-days');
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
  // Reviews and CI fixes of the pull request Focus lists (#3152), of the one Running lists (#77), and of one with no row (#9).
  const reviews = [review('r1', 'Retry stale snapshot reads', 'COMPLETED', 3152), review('r2', 'Retry stale snapshot reads again', 'RUNNING', 3152),
    review('r3', 'Speed up planning', 'COMPLETED', 77), review('r4', 'Add ORC bloom filters', 'COMPLETED', 9), ciFix('c1', 3152), ciFix('c2', 9)];
  // A finished review with no pull request, whose work ends again later.
  let trimEnded = ago(1);
  const trim = (): RunningTask => ({ ...review('r5', 'Trim stale snapshots', 'COMPLETED', 1), pullRequestNumber: null, endedAt: trimEnded });
  const pulls: Record<string, { number: number; title: string }> = { t5: { number: 3152, title: 'Retry stale snapshot reads' }, t6: { number: 77, title: 'Speed up planning for wide joins' } };
  bridge(async () => page([
    row('t5', 2, 'a', { type: 'TASK', itemKey: 'task:t5', title: 'Retry the snapshot read', repo: 'contributor/copy' }),
    row('t6', 1, 'a', { type: 'TASK', itemKey: 'task:t6', title: 'Plan wide joins' }),
    row('p77', 1, 'a', { title: 'Speed up planning for wide joins', number: 77 }),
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
  const runningNames = () => [...document.querySelectorAll('[aria-label="Running task navigation"] .app-sidebar__running-item')]
    .map(each => each.getAttribute('aria-label')?.split(', ')[0]).toSorted().join('|');
  try {
    await until(() => titles('Focus').includes('Retry stale snapshot reads'), 'A task that opened a pull request shows as that pull request');
    assert(JSON.stringify(titles('Focus')) === '["Retry stale snapshot reads"]', `Focus leaves out task rows and the pull request Running lists: ${titles('Focus').join()}`);
    button('Retry stale snapshot reads', element('[aria-label="Focus navigation"]')).click();
    assert(opened[0]?.repo === 'acme/lakehouse' && opened[0].number === 3152 && opened[0].workspaceId === 'a', 'The fork task opens its upstream pull request');
    assert(document.querySelector('[aria-label="Running tasks"] [aria-label^="Plan wide joins, pull request #77"]') !== null, 'Running lists the working task as its pull request');
    assert(runningNames() === 'Add ORC bloom filters|Get CI green on #9|Plan wide joins|Retry stale snapshot reads again|Trim stale snapshots',
      `A finished review or CI fix leaves Running once its pull request has a row; a running one, or one with no row, stays: ${runningNames()}`);
    button('More for Review: Trim stale snapshots').click(); await settle();
    textButton('Remove from list', element('.task-row:has([aria-label="More for Review: Trim stale snapshots"])')).click();
    await until(() => !runningNames().includes('Trim stale snapshots'), 'A finished review can be removed from Running');
    trimEnded = new Date(Date.now() + 1000).toISOString();
    refreshRunningTasks();
    await until(() => runningNames().includes('Trim stale snapshots'), 'It comes back once its work ends again');
    button('More for Retry stale snapshot reads').click(); await settle();
    const items = [...element('[aria-label="Focus navigation"]').querySelectorAll('[role="menuitem"]')].map(item => item.textContent).join('|');
    assert(items === 'Pin|Open on GitHub|Copy link|Open its task|Remove from list', `Its menu reaches the task too: ${items}`);

    setPinned({ key: 'acme/lakehouse#9', title: 'Add ORC bloom filters', reference: '#9', target: { kind: 'pull', repo: 'acme/lakehouse', number: 9, workspaceId: 'a' } }, true);
    await until(() => runningNames() === 'Plan wide joins|Retry stale snapshot reads again|Trim stale snapshots', 'Pinning a pull request takes its finished review and CI fix out of Running');
    button('More for Review: Retry stale snapshot reads again').click(); await settle();
    assert(textButton('Remove from list', element('.task-row:has([aria-label="More for Review: Retry stale snapshot reads again"])'))
      .getAttribute('aria-disabled') === 'true', 'A running review stays until it finishes');
    textButton('Pin', element('.task-row:has([aria-label="More for Review: Retry stale snapshot reads again"])')).click();
    await until(() => runningNames() === 'Plan wide joins|Trim stale snapshots', 'A pinned review leaves Running');
    assert(document.querySelector('[aria-label="Pinned navigation"] [aria-label="Review: Retry stale snapshot reads again, working"]') !== null, 'It works on under Pinned');
  }
  finally {
    fixture.dispose();
    window.localStorage.removeItem('shifting.attention.pinned.v1');
  }
}

export const run = () => runScenarios([
  ['A pull request shows once, in place of the task that opened it and its finished reviews and CI fixes', tasksAsPulls],
  ['Earlier days start with a short line that folds and keeps its fold', dayLines],
  ['Every row has one menu, from ⋯ or right-click, to pin, archive or reach it', rowMenus],
  ['A workspace change reads its own items even while the window is hidden', hiddenScopeChange],
  ['The work list starts with its filter, which narrows every section', filterAndRunning],
  // Last: what it opens stays noted for the rest of the page's life.
  ['Focus reads the window, puts moved work first, retires its last hours and tops what you just opened', windowAndRetiring],
]);
