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
import { createRoot } from 'react-dom/client';
import { assert, element, settle } from '../../fixtures/harness';
import { RunningTaskList, TaskResultReader, useRunningTasks } from '../RunningTasks';
import { saveSidebarRowStyle } from '../sidebarRowStyle';
import type { RunningTask } from '../runningTaskModel';
import { OPEN_AS_PAGE } from '../../workListOpening';
import '../../index.css';

function RunningTasks() {
  return <div className="app-sidebar__task-sections"><RunningTaskList tasks={useRunningTasks()} /></div>;
}

export async function run() {
  const host = document.createElement('div');
  host.className = 'app-sidebar';
  host.style.height = '650px';
  document.body.append(host);
  const started = Date.now();
  let now = Date.parse('2026-10-01T10:00:00Z');
  Date.now = () => now;
  const task: RunningTask = { id: 'one', workspaceId: 'ws-2', title: 'Fix timestamp encoding in the connector', repository: 'owner/repo',
    kind: 'TASK', targetId: 'one', status: 'RUNNING', startedAt: new Date(now).toISOString(), expiresAt: null,
    pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false };
  let snapshot: RunningTask[] = [];
  let fail = false;
  let pending: ((tasks: RunningTask[]) => void) | null = null;
  let delayRead = false;
  Object.assign(window, { bridge: { listRunningTasks: () => {
    if (fail) return Promise.reject(new Error('Temporarily unavailable'));
    if (delayRead) return new Promise<RunningTask[]>(resolve => { pending = resolve; });
    return Promise.resolve(snapshot);
  } } });
  const timers = new Map<number, () => void>();
  let timerId = 0;
  const originalTimeout = window.setTimeout;
  window.setTimeout = ((callback: () => void) => {
    const id = ++timerId + 1000000; timers.set(id, callback); return id;
  }) as typeof window.setTimeout;
  const originalClear = window.clearTimeout;
  window.clearTimeout = id => { if (typeof id === 'number') timers.delete(id); originalClear(id); };
  const root = createRoot(host);
  root.render(<RunningTasks />);
  await settle();
  assert(!host.textContent?.includes('Working'), 'Empty sidebar should hide Working');
  const refresh = async () => { window.dispatchEvent(new Event('focus')); await settle(); };
  snapshot = [task]; await refresh();
  const row = () => host.querySelector<HTMLButtonElement>('.app-sidebar__running-item');
  assert(row()?.getAttribute('aria-label')?.includes('Running'), 'Running task should appear');
  const shimmer = row()?.querySelector('.app-sidebar__shimmer');
  const running = element('.app-sidebar__running-status', host);
  assert(running.getAttribute('aria-label') === 'Running' && shimmer !== null && shimmer !== undefined, 'A running task has a static alternative to the shimmer');
  assert(running.checkVisibility() === window.matchMedia('(prefers-reduced-motion: reduce)').matches && shimmer.checkVisibility() !== running.checkVisibility(),
    'Exactly one running signal is visible with either motion preference');
  assert(getComputedStyle(shimmer).animationName === 'app-sidebar-shimmer'
    && getComputedStyle(shimmer.firstElementChild as Element).animationName === 'app-sidebar-shimmer-text', 'The shimmer should run on transforms only');
  row()?.click();
  assert(window.location.hash === '#/workspaces/ws-2/tasks/agent/one', 'Click should navigate to the owning workspace');
  const button = host.querySelector<HTMLButtonElement>('[aria-controls="working-tasks"]');
  assert(button?.textContent === 'Working', 'Sidebar heading should say Working');
  button?.click(); await settle(); assert(row() === null, 'Section should collapse');
  button?.click(); await settle(); assert(row() !== null, 'Section should expand');
  now += 60_000;
  const eightHours = 8 * 60 * 60 * 1000;
  snapshot = [{ ...task, status: 'COMPLETED', expiresAt: new Date(now + eightHours).toISOString() }]; await refresh();
  assert(row()?.querySelector('[role="status"]')?.getAttribute('aria-label') === 'Finished', 'Completion should replace the running indicator');
  const list = element('.app-sidebar__task-sections', host);
  const icon = element('.app-sidebar__running-item > span:first-child', list).getBoundingClientRect();
  const title = element('.task-row__l1 > .app-sidebar__label', list).getBoundingClientRect();
  const status = element('.app-sidebar__running-status', list);
  const rightInset = () => list.getBoundingClientRect().right - status.getBoundingClientRect().right;
  const inset = rightInset();
  assert(title.left >= icon.right && title.left - icon.left <= 18, 'The task icon and gap leave room for the title');
  list.style.overflowY = 'scroll';
  assert(rightInset() === inset && Math.abs(inset - (icon.left - list.getBoundingClientRect().left)) <= 2,
    'The two edges stay balanced when the scrollbar appears');
  list.style.overflowY = '';
  fail = true; await refresh();
  assert(row() !== null, 'Failed reads must preserve the last snapshot');
  now += eightHours - 1; await refresh();
  assert(row() !== null, 'Completion should remain for the full eight hours');
  now += 1;
  for (const callback of [...timers.values()]) callback();
  await settle();
  assert(host.textContent === '', 'Deadline should hide the section even without a successful poll');
  fail = false; snapshot = [{ ...task, startedAt: new Date(now).toISOString() }]; await refresh();
  assert(row()?.getAttribute('aria-label')?.includes('Running'), 'A new run should reappear without the old deadline');
  delayRead = true;
  window.dispatchEvent(new Event('focus')); await settle();
  root.unmount();
  const resolvePending = pending as ((tasks: RunningTask[]) => void) | null;
  resolvePending?.(snapshot); await settle();
  assert(host.textContent === '', 'An in-flight response must not restore an unmounted section');
  // Every view in the window shares one read: two lists mounted together still cost one request each time.
  let reads = 0;
  Object.assign(window, { bridge: { listRunningTasks: () => { reads += 1; return Promise.resolve(snapshot); } } });
  const shared = createRoot(host);
  shared.render(<><RunningTasks /><RunningTasks /></>);
  await settle();
  const mounted = reads;
  await refresh();
  assert(mounted === 1 && reads === 2 && host.querySelectorAll('.app-sidebar__running-item').length === 2,
    `Two lists should share one read and both show it: ${mounted} read on mount, ${reads} after a refresh`);
  shared.unmount();

  // A finished task split from another folds under it into one line; the row menu archives the branch and it leaves the sidebar.
  const archived: string[] = [];
  const parent: RunningTask = { ...task, id: 'parent', targetId: 'parent', title: 'Add date filters to export', status: 'COMPLETED',
    expiresAt: new Date(now + eightHours).toISOString(), endedAt: new Date(now - 120_000).toISOString(), model: 'Opus 5.5', pullRequestNumber: null, issueNumber: 31 };
  const child: RunningTask = { ...parent, id: 'child', targetId: 'child', title: 'Fix time-zone parsing', parentId: 'parent', model: 'GPT-5.6 Codex',
    pullRequestNumber: 915, issueNumber: null, jiraKey: 'DEMO-7' };
  snapshot = [parent, child];
  Object.assign(window, { bridge: {
    listRunningTasks: () => Promise.resolve(snapshot),
    findStoredPullRequest: () => Promise.resolve(null),
    onPullRequestsSynced: () => () => {},
    getAgentTask: (id: string) => Promise.resolve({ id, version: 3, archivedAt: null }),
    archiveAgentTask: (id: string, _workspaceId: string, version: number, value: boolean) => {
      archived.push(`${id}@${version}:${String(value)}`);
      snapshot = snapshot.filter(each => each.id !== id);
      return Promise.resolve({});
    },
  } });
  const nested = createRoot(host);
  nested.render(<RunningTasks />);
  await settle();
  const rows = () => [...host.querySelectorAll<HTMLElement>('.task-row')];
  const facts = (element: Element | undefined) => [...element?.querySelectorAll('.task-row__fact') ?? []].map(fact => fact.textContent).join('|');
  assert(rows().length === 2 && rows()[1].classList.contains('task-finished') && rows()[1].textContent === '1 finished',
    `A finished task under its source folds into one line (${rows().map(each => each.textContent).join(' / ')})`);
  const time = (row: Element) => element('.task-row__time', row);
  assert(facts(rows()[0]) === 'Opus 5.5|31' && time(rows()[0]).textContent === '2m' && getComputedStyle(time(rows()[0])).display === 'none',
    `Line 2 names the model, pull request and issue; line 1 keeps the time since it changed out of sight (${facts(rows()[0])})`);
  rows()[1].querySelector('button')?.click(); await settle();
  assert(rows()[1].style.getPropertyValue('--task-depth') === '1' && facts(rows()[1]) === 'GPT-5.6 Codex|915|DEMO-7', 'The finished line opens the task in place, one step in');
  saveSidebarRowStyle('compact'); await settle();
  assert(rows().every(row => row.querySelector('.task-row__l2') === null && getComputedStyle(time(row)).display === 'none')
    && rows()[0].classList.contains('is-compact'), 'Single line drops the second line at once, and its time also waits for the pointer');
  const disclosure = element<HTMLButtonElement>('.task-row__fold', rows()[0]);
  const position = disclosure.getBoundingClientRect().left;
  element('.app-sidebar__running-item', rows()[0]).focus();
  const more = element('.task-row__menu', rows()[0]);
  assert(getComputedStyle(disclosure).visibility === 'visible' && disclosure.getBoundingClientRect().left === position
    && more.getBoundingClientRect().right <= position, 'Focus reveals More beside the existing disclosure without moving or hiding it');
  disclosure.focus();
  assert(document.activeElement === disclosure, 'The disclosure stays reachable from the keyboard');
  disclosure.click(); await settle();
  assert(rows().length === 1, 'Single line folds a branch directly');
  disclosure.click(); await settle();
  saveSidebarRowStyle('full'); await settle();
  assert(facts(rows()[0]) === 'Opus 5.5|31', 'Full brings the second line back');
  const fold = rows()[0].querySelector<HTMLButtonElement>('.task-row__fold');
  assert(fold?.textContent === '1' && fold.getAttribute('aria-expanded') === 'true', 'A task with tasks under it shows their count');
  fold.click(); await settle();
  assert(rows().length === 1, 'Folding leaves the first row');
  fold.click(); await settle();
  assert([...host.querySelectorAll('.task-row__popup')].every(popup => popup.getClientRects().length === 0), 'Closed menus draw nothing');
  rows()[0].querySelector<HTMLButtonElement>('.task-row__menu')?.click(); await settle();
  assert(getComputedStyle(time(rows()[0])).display !== 'none', 'An open menu shows its row\'s time, as the pointer does');
  const items = [...rows()[0].querySelectorAll<HTMLButtonElement>('.task-row__popup [role="menuitem"]')];
  assert(items.map(item => item.textContent).join('|') === 'Pin|Rename|Fold nested tasks|Mark complete|Archive 1 finished under it|Archive with the 1 under it|Delete task…',
    `Row menu (${items.map(item => item.textContent).join('|')})`);
  const popup = element('.task-row__popup:popover-open', rows()[0], 'The row menu opens in the top layer').getBoundingClientRect();
  const trigger = element('.task-row__menu', rows()[0]).getBoundingClientRect();
  assert(Math.round(popup.top - trigger.bottom) === 2
    && Math.round(popup.right) === Math.round(trigger.right), `The row menu opens under its button (${popup.top},${popup.right} vs ${trigger.bottom},${trigger.right})`);
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  assert(element('.task-row__menu', rows()[0]).getAttribute('aria-expanded') === 'false', 'Escape closes the menu');
  rows()[0].dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })); await settle();
  assert(element('.task-row__menu', rows()[0]).getAttribute('aria-expanded') === 'true', 'Right-click on the row opens the same menu');
  items.find(item => item.textContent === 'Archive with the 1 under it')?.click(); await settle(); await settle();
  assert(archived.join() === 'parent@3:true,child@3:true', `Archive takes the task and the one under it (${archived.join()})`);
  assert(host.textContent === '', 'Archived tasks leave the sidebar at once');
  nested.unmount();

  // Delete asks first, naming what goes, then takes the task and its pin.
  const deleted: string[] = [];
  const solo: RunningTask = { ...parent, id: 'solo', targetId: 'solo', title: 'Export query history as CSV', pullRequestNumber: null, issueNumber: null };
  snapshot = [solo];
  window.localStorage.setItem('shifting.attention.pinned.v1', JSON.stringify([{ key: 'task:solo', title: solo.title, target: { kind: 'task', workspaceId: 'ws-2', taskId: 'solo' } }]));
  Object.assign(window, { bridge: {
    listRunningTasks: () => Promise.resolve(snapshot),
    getAgentTask: (id: string) => Promise.resolve({ id, version: 3, archivedAt: null, title: solo.title, generatedBranch: 'shifting/export-csv', developmentCi: null }),
    deleteAgentTask: (id: string, workspaceId: string) => { deleted.push(`${id}@${workspaceId}`); snapshot = []; return Promise.resolve(); },
  } });
  const deleting = createRoot(host);
  deleting.render(<RunningTasks />);
  await settle();
  element('.task-row__menu', rows()[0]).click(); await settle();
  [...rows()[0].querySelectorAll<HTMLButtonElement>('[role="menuitem"]')].find(item => item.textContent === 'Delete task…')?.click(); await settle(); await settle();
  const dialog = element('[role="dialog"], dialog', document, 'Delete asks first');
  assert(dialog.textContent?.includes('Delete this task?') === true && dialog.textContent.includes('shifting/export-csv'), `The dialog names what goes (${dialog.textContent})`);
  [...dialog.querySelectorAll<HTMLButtonElement>('button')].find(each => each.textContent === 'Delete task')?.click(); await settle(); await settle();
  assert(deleted.join() === 'solo@ws-2', `Confirming deletes the task (${deleted.join()})`);
  assert(window.localStorage.getItem('shifting.attention.pinned.v1') === '[]', 'A deleted task loses its pin');
  deleting.unmount();

  // A task that opened a pull request is drawn as it, from the stored row, through completion.
  const opened: RunningTask = { ...task, id: 'snapshot', targetId: 'snapshot', title: 'Retry the snapshot read', pullRequestNumber: 3152, startedAt: new Date(now).toISOString() };
  snapshot = [opened];
  Object.assign(window, { bridge: {
    listRunningTasks: () => Promise.resolve(snapshot),
    findStoredPullRequest: () => Promise.resolve({ repo: 'owner/repo', number: 3152, title: 'Retry stale snapshot reads in the scanner', state: 'OPEN', draft: false,
      htmlUrl: 'https://github.com/owner/repo/pull/3152' }),
    onPullRequestsSynced: () => () => {},
  } });
  // Read fresh: an earlier assert narrowed location.hash to the route it checked.
  const hash = (): string => window.location.hash;
  const pulls = createRoot(host);
  pulls.render(<RunningTasks />);
  await settle(); await settle();
  assert(row()?.getAttribute('aria-label') === 'Retry stale snapshot reads in the scanner, pull request #3152, Running, owner/repo'
    && row()?.querySelector('.agt-pr-icon.is-open') !== null, `The row is the pull request (${row()?.getAttribute('aria-label')})`);
  const pages: unknown[] = [];
  const asPage = (event: Event) => pages.push((event as CustomEvent).detail);
  window.addEventListener(OPEN_AS_PAGE, asPage);
  const before = hash();
  row()?.click();
  window.removeEventListener(OPEN_AS_PAGE, asPage);
  assert(JSON.stringify(pages) === JSON.stringify([{ kind: 'pull', repo: 'owner/repo', number: 3152, workspaceId: 'ws-2' }]) && hash() === before,
    `It opens the pull request as the page beside the list (${JSON.stringify(pages)}, ${hash()})`);
  element('.task-row__menu', rows()[0]).click(); await settle();
  const pullItems = [...rows()[0].querySelectorAll<HTMLButtonElement>('[role="menuitem"]')];
  assert(pullItems.map(item => item.textContent).join('|') === 'Pin|Open on GitHub|Copy link|Open its task|Archive the task'
    && pullItems.at(-1)?.getAttribute('aria-disabled') === 'true', `Its menu reaches the pull request and the task (${pullItems.map(item => item.textContent).join('|')})`);
  pullItems.find(item => item.textContent === 'Open its task')?.click(); await settle();
  assert(hash() === '#/workspaces/ws-2/tasks/agent/snapshot', `Open its task goes to the task (${hash()})`);
  snapshot = [{ ...opened, status: 'COMPLETED', endedAt: new Date(now).toISOString(), expiresAt: new Date(now + eightHours).toISOString() }]; await refresh();
  assert(row()?.getAttribute('aria-label')?.includes('pull request #3152, Finished'), 'A finished pull request stays in Working');
  saveSidebarRowStyle('detailed'); await settle(); await settle();
  const linked = element('.work-pull .task-row.is-linked .app-sidebar__running-item', host);
  assert(linked.textContent?.includes(opened.title) && element('.work-pull .nav-row__body', host).textContent?.includes('Retry stale snapshot reads'),
    'The PR and its differently named development task are visible together');
  now += 7 * 3_600_000;
  linked.click(); await settle();
  assert(hash() === '#/workspaces/ws-2/tasks/agent/snapshot', 'The linked task name opens its task directly');
  now += eightHours - 1;
  await refresh();
  assert(row() !== null, 'A repeated click renews the clock even if the route is unchanged');
  now += 1;
  for (const callback of [...timers.values()]) callback();
  await settle();
  assert(row() === null, 'The pull request leaves Working eight hours after its last access');
  saveSidebarRowStyle('full');
  pulls.unmount();

  // Results from before the list first kept opened times count as opened, so this part runs after the real clock.
  now = started + 3_600_000;
  const watched: RunningTask = { ...task, id: 'watched', targetId: 'watched', title: 'Cache warmup on start', startedAt: new Date(now).toISOString() };
  const elsewhere: RunningTask = { ...watched, id: 'elsewhere', targetId: 'elsewhere', title: 'Drop the old cache key' };
  snapshot = [watched, elsewhere];
  const dots = createRoot(host);
  dots.render(<><TaskResultReader /><RunningTasks /></>);
  await settle();
  const named = (title: string) => element(`.app-sidebar__running-item[aria-label^="${title},"]`, host, `${title} has a row`);
  const mark = (title: string) => named(title).querySelector('.task-row__l1 > [role="status"]');
  const dotColor = (token: string) => {
    const swatch = document.createElement('span');
    swatch.style.background = `var(${token})`;
    host.append(swatch);
    const color = getComputedStyle(swatch).backgroundColor;
    swatch.remove();
    return color;
  };
  named('Cache warmup on start').click(); await settle();
  now += 60_000;
  const done = (each: RunningTask): RunningTask => ({ ...each, status: 'COMPLETED', endedAt: new Date(now).toISOString(), expiresAt: new Date(now + eightHours).toISOString() });
  snapshot = [done(watched), done(elsewhere)]; await refresh(); await settle();
  assert(mark('Cache warmup on start')?.getAttribute('aria-label') === 'Finished' && mark('Cache warmup on start')?.querySelector('svg') !== null,
    `A result that arrives on the open page is read as it comes: ${mark('Cache warmup on start')?.outerHTML}`);
  const blue = mark('Drop the old cache key');
  assert(blue?.classList.contains('is-unread') === true && blue.getAttribute('aria-label') === 'Finished, not opened yet'
    && getComputedStyle(blue).width === '8px' && getComputedStyle(blue).backgroundColor === dotColor('--info-text'),
  `One that arrives elsewhere has a blue dot: ${blue?.outerHTML}`);
  named('Drop the old cache key').click(); await settle();
  assert(mark('Drop the old cache key')?.getAttribute('aria-label') === 'Finished', 'Opening it turns the dot into the check');

  // The work list opens a page over the current task without changing its route.
  dots.render(<><TaskResultReader layer={{ kind: 'issue', workspaceId: 'ws-2', repo: 'owner/repo', number: 9 }} /><RunningTasks /></>);
  await settle();
  now += 60_000;
  snapshot = [done(elsewhere)]; await refresh(); await settle();
  assert(mark(elsewhere.title)?.classList.contains('is-unread'), 'A later result stays blue while another page covers its task');
  dots.render(<><TaskResultReader /><RunningTasks /></>);
  await settle();
  assert(mark(elsewhere.title)?.getAttribute('aria-label') === 'Finished', 'Returning to the task reads that result');

  const asks: RunningTask = { ...watched, id: 'asks', targetId: 'asks', title: 'Pick a cache size', status: 'WAITING', parentId: watched.id };
  const split = { ...elsewhere, parentId: watched.id };
  window.location.hash = '#/home';
  now += 60_000;
  snapshot = [watched, asks, done(split)]; await refresh();
  const yellow = mark(asks.title);
  assert(yellow?.classList.contains('is-waiting') && getComputedStyle(yellow).width === '8px'
    && getComputedStyle(yellow).backgroundColor === dotColor('--warning'), 'A task waiting for the user has the amber dot');
  named(asks.title).click(); await settle();
  assert(mark(asks.title)?.classList.contains('is-waiting'), 'Opening a question does not answer it');
  const finished = () => element('.task-finished__open', host);
  const folded = () => element('.task-row__fold', host);
  const dot = (row: Element) => row.querySelector('.task-row__dot');
  const bounds = (item: Element) => item.getBoundingClientRect();
  const summaryDot = dot(finished());
  assert(summaryDot?.classList.contains('is-unread') && bounds(summaryDot).right > bounds(finished()).right - 24,
    'The finished line shows the unread dot at its right edge');
  folded().click(); await settle();
  assert(dot(folded())?.classList.contains('is-waiting'), 'A folded branch shows a question ahead of unread results');
  snapshot = [watched, done(split)]; await refresh();
  assert(dot(folded())?.classList.contains('is-unread'), 'A folded branch shows remaining unread results once the question is gone');
  folded().click(); await settle();
  finished().click(); await settle();
  assert(mark(split.title)?.classList.contains('is-unread'), 'Expanding the finished line does not read the result');
  folded().click(); await settle();
  dots.render(<><TaskResultReader layer={{ kind: 'task', workspaceId: split.workspaceId, taskId: split.id }} /><RunningTasks /></>);
  await settle();
  assert(dot(folded()) === null, 'Opening the task in a card clears its dot even while the branch is folded');
  dots.unmount();
  window.setTimeout = originalTimeout;
  window.clearTimeout = originalClear;
  return true;
}
