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
import { assert, button, changeInput, element, settle, textButton } from '../../fixtures/harness';
import { TaskResultReader } from '../RunningTasks';
import type { RunningTask } from '../runningTaskModel';
import { OPEN_AS_PAGE } from '../../workListOpening';
import { WorkList } from '../../WorkList';
import '../../index.css';

function RunningTasks() {
  return <WorkList workspace={null} onOpenRecent={() => {}} />;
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
  const item = (id: string) => host.querySelector<HTMLElement>(`[data-id="${id}"]`);
  // An item's row, or a task's chip, which is its own row.
  const rowOf = (id: string) => {
    const at = item(id);
    return at?.classList.contains('slate-wchip') === true ? at : at?.querySelector<HTMLElement>(':scope > .slate-witem-row > .slate-witem-main') ?? null;
  };
  const dotOf = (id: string) => rowOf(id)?.querySelector(':scope > .slate-wstatus')?.getAttribute('data-status') ?? null;
  const working = () => host.querySelector<HTMLElement>('section[aria-label="Working"]');
  const menu = () => document.querySelector<HTMLElement>('.work-menu:popover-open');
  const choices = () => [...menu()?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]') ?? []];
  const names = () => choices().map(each => each.textContent).join('|');
  // What the list asked to open over the page; App is not here to show it.
  const pages: unknown[] = [];
  const asPage = (event: Event) => pages.push((event as CustomEvent).detail);
  window.addEventListener(OPEN_AS_PAGE, asPage);
  const lastPage = () => JSON.stringify(pages.at(-1));
  const taskPage = (taskId: string) => JSON.stringify({ kind: 'task', taskId, workspaceId: 'ws-2' });
  const hash = (): string => window.location.hash;
  window.location.hash = '#/home';
  const root = createRoot(host);
  root.render(<RunningTasks />);
  await settle();
  assert(working() === null && !host.textContent?.includes('Working'), 'Empty sidebar should hide Working');
  const refresh = async () => { window.dispatchEvent(new Event('focus')); await settle(); };
  snapshot = [task]; await refresh();
  const row = () => rowOf('task:one');
  assert(dotOf('task:one') === 'running', 'Running task should appear');
  const spinner = element('.slate-wstatus[data-status="running"]', row() ?? host);
  assert(spinner.getAttribute('aria-label') === 'Running' && spinner.checkVisibility(), 'A running task shows its spinner in either motion preference');
  assert(row()?.querySelector('.slate-shimmer')?.textContent === task.title, 'A running light sweeps across a running name');
  row()?.click();
  assert(lastPage() === taskPage('one') && hash() === '#/home', `Click opens the task over the page you are on (${lastPage()}, ${hash()})`);
  window.location.hash = '#/workspaces/ws-2/prs';
  pages.length = 0;
  row()?.click();
  assert(hash() === '#/workspaces/ws-2/tasks/agent/one' && lastPage() === undefined, `In its own workspace it opens in Tasks (${hash()})`);
  window.location.hash = '#/workspaces/ws-1';
  row()?.click();
  assert(hash() === '#/workspaces/ws-1' && lastPage() === taskPage('one'), `From another workspace it leaves you there (${hash()})`);
  const heading = element<HTMLButtonElement>('.slate-wnav-ghead', working() ?? host);
  assert(heading.textContent === 'Working1', `Sidebar heading should say Working and count its items (${heading.textContent})`);
  heading.click(); await settle(); assert(row() === null, 'Section should collapse');
  heading.click(); await settle(); assert(row() !== null, 'Section should expand');
  now += 60_000;
  const eightHours = 8 * 60 * 60 * 1000;
  snapshot = [{ ...task, status: 'COMPLETED', expiresAt: new Date(now + eightHours).toISOString() }]; await refresh();
  assert(row() !== null && dotOf('task:one') === null, 'Completion takes the spinner away; a result already seen shows no mark');
  const list = element('.slate-wnav-body', host);
  const icon = element('.slate-witem-icon', row() ?? host).getBoundingClientRect();
  const title = element('.slate-witem-text', row() ?? host).getBoundingClientRect();
  const status = element('.slate-wstatus', row() ?? host);
  const rightInset = () => list.getBoundingClientRect().right - status.getBoundingClientRect().right;
  const inset = rightInset();
  assert(title.left >= icon.right && title.left - icon.left <= 28, 'The task icon and gap leave room for the title');
  list.style.overflowY = 'scroll';
  assert(rightInset() === inset && Math.abs(inset - (icon.left - list.getBoundingClientRect().left)) <= 2,
    `The two edges stay balanced when the scrollbar appears (${inset} on the right, ${icon.left - list.getBoundingClientRect().left} on the left)`);
  list.style.overflowY = '';
  fail = true; await refresh();
  assert(row() !== null, 'Failed reads must preserve the last snapshot');
  now += eightHours - 1; await refresh();
  assert(row() !== null, 'Completion should remain for the full eight hours');
  now += 1;
  for (const callback of [...timers.values()]) callback();
  await settle();
  assert(row() === null && working() === null, 'Deadline should hide the section even without a successful poll');
  fail = false; snapshot = [{ ...task, startedAt: new Date(now).toISOString() }]; await refresh();
  assert(dotOf('task:one') === 'running', 'A new run should reappear without the old deadline');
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
  assert(mounted === 1 && reads === 2 && host.querySelectorAll('[data-id="task:one"]').length === 2,
    `Two lists should share one read and both show it: ${mounted} read on mount, ${reads} after a refresh`);
  shared.unmount();

  // A task split from another sits under it, one level in, as the pull request it opened; the row menu renames it and archives the branch,
  // which leaves the sidebar.
  const archived: string[] = [];
  const renamed: string[] = [];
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
    renameAgentTask: (id: string, _workspaceId: string, version: number, value: string) => { renamed.push(`${id}@${version}:${value}`); return Promise.resolve({}); },
    archiveAgentTask: (id: string, _workspaceId: string, version: number, value: boolean) => {
      archived.push(`${id}@${version}:${String(value)}`);
      snapshot = snapshot.filter(each => each.id !== id);
      return Promise.resolve({});
    },
  } });
  const nested = createRoot(host);
  nested.render(<RunningTasks />);
  await settle();
  const childPull = 'working:pr:ws-2:owner/repo#915';
  assert(item('task:parent')?.contains(item(childPull)) === true && item(childPull)?.contains(item('task:child')) === true
    && item('task:child')?.classList.contains('slate-wchip') === true, `The sub-task shows under its source as its pull request, with itself as its chip (${item('task:parent')?.textContent})`);
  // Each fact is its own part; the repository's starts with its tinted initial.
  const facts = (meta: Element | null | undefined) => [...meta?.children ?? []].map(each => each.textContent).join('|');
  assert(facts(rowOf('task:parent')?.querySelector('.slate-witem-meta')) === 'Rrepo|#31|no PR yet',
    `The meta row names the repository, the issue it started from and that it has no pull request (${facts(rowOf('task:parent')?.querySelector('.slate-witem-meta'))})`);
  const childMeta = rowOf(childPull)?.querySelector<HTMLElement>('.slate-witem-meta');
  assert(facts(childMeta) === 'Rrepo|#915|DEMO-7|from Dev', `The sub-task's pull request names its number, ticket and where it came from (${facts(childMeta)})`);
  // The sub-task is drawn at the root's sizes; only the indent sets it apart.
  const parentRow = rowOf('task:parent')?.getBoundingClientRect();
  const childRow = rowOf(childPull)?.getBoundingClientRect();
  const sized = (id: string) => [...rowOf(id)?.querySelectorAll('.slate-witem-icon svg, .slate-witem-text, .slate-witem-meta') ?? []]
    .map(each => each instanceof SVGElement ? each.getBoundingClientRect().width : getComputedStyle(each).fontSize).join();
  assert(parentRow !== undefined && childRow !== undefined && childRow.left - parentRow.left === 24 && sized('task:parent') === sized(childPull),
    `One 24px indent, the same sizes (${childRow?.left} vs ${parentRow?.left}; ${sized(childPull)} vs ${sized('task:parent')})`);
  const chip = rowOf('task:child')?.getBoundingClientRect();
  const metaEnd = childMeta === null || childMeta === undefined ? Infinity : childMeta.getBoundingClientRect().right - parseFloat(getComputedStyle(childMeta).paddingRight);
  assert(chip !== undefined && chip.width === 56 && chip.height === 24 && metaEnd + 8 <= chip.left && childRow !== undefined && chip.bottom <= childRow.bottom,
    `The chip sits at the end of the meta row, clear of its text (${chip?.width}x${chip?.height}, text ends ${metaEnd}, chip starts ${chip?.left})`);
  assert(document.querySelectorAll('.work-menu').length === 1 && menu() === null, 'Closed menus draw nothing');
  const more = () => button(`More actions for ${parent.title}`, host);
  more().click(); await settle();
  assert(names() === 'Pin|Rename|Mark complete|Archive 1 finished under it|Archive with the 1 under it|Delete task…', `Row menu (${names()})`);
  assert(document.activeElement === choices()[0], 'The open menu takes focus');
  const popup = element('.work-menu:popover-open', document, 'The row menu opens in the top layer').getBoundingClientRect();
  const trigger = more().getBoundingClientRect();
  assert(Math.round(popup.top - trigger.bottom) === 2
    && Math.round(popup.right) === Math.round(trigger.right), `The row menu opens under its button (${popup.top},${popup.right} vs ${trigger.bottom},${trigger.right})`);
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  assert(menu() === null && document.activeElement === more(), 'Escape closes the menu and gives focus back to …');
  more().click(); await settle();
  more().click(); await settle();
  assert(menu() === null, 'The … closes its own menu');
  choicesFrom(rowOf('task:parent'), 'contextmenu');
  await settle();
  assert(names().startsWith('Pin|Rename|'), 'Right-click on the row opens the same menu');
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  rowOf('task:parent')?.focus();
  rowOf('task:parent')?.dispatchEvent(new KeyboardEvent('keydown', { key: 'F10', shiftKey: true, bubbles: true, cancelable: true })); await settle();
  assert(names().startsWith('Pin|Rename|'), 'Shift+F10 opens the menu from the keyboard');
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  choicesFrom(rowOf('task:child'), 'contextmenu'); await settle();
  const fromChip = element('.work-menu:popover-open', document, 'A chip opens its task\'s menu').getBoundingClientRect();
  assert(names() === 'Pin|Rename|Mark complete|Archive|Delete task…' && chip !== undefined && Math.round(fromChip.top - chip.bottom) === 2,
    `A sub-task's own menu comes from right-click on its chip, under the chip (${names()})`);
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  rowOf('task:child')?.click();
  assert(lastPage() === taskPage('child'), `Its chip opens the sub-task (${lastPage()})`);
  choicesFrom(element('.slate-wnav-ghead', working() ?? host), 'contextmenu'); await settle();
  assert(names() === 'Archive finished (2)', `The Working heading keeps its menu (${names()})`);
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  more().click(); await settle();
  textButton('Rename', menu() ?? host).click(); await settle();
  const field = element<HTMLInputElement>('.work-rename:popover-open input', document, 'Rename opens a field');
  const box = field.getBoundingClientRect();
  const over = rowOf('task:parent')?.getBoundingClientRect();
  assert(document.activeElement === field && field.value === parent.title && over !== undefined && Math.abs(box.left - over.left) <= 1 && Math.abs(box.top - over.top) <= 1,
    'The field lies over the row with the name to change, focused');
  changeInput(field, 'Filter exports by date');
  field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })); await settle(); await settle();
  assert(renamed.join() === 'parent@3:Filter exports by date' && document.querySelector('.work-rename:popover-open') === null,
    `Enter saves the name once and closes the field (${renamed.join()})`);
  more().click(); await settle();
  textButton('Archive with the 1 under it', menu() ?? host).click(); await settle(); await settle();
  assert(archived.join() === 'parent@3:true,child@3:true', `Archive takes the task and the one under it (${archived.join()})`);
  assert(item('task:parent') === null && working() === null, 'Archived tasks leave the sidebar at once');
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
  assert(host.querySelector('section[aria-label="Pinned"] [data-id="task:solo"]') !== null && working() === null, 'A pinned task shows under Pinned, not again in Working');
  button(`More actions for ${solo.title}`, host).click(); await settle();
  assert(names() === 'Unpin|Rename|Mark complete|Archive|Delete task…', `A pinned task's menu unpins it (${names()})`);
  textButton('Delete task…', menu() ?? host).click(); await settle(); await settle();
  const dialog = element('[role="dialog"], dialog', document, 'Delete asks first');
  assert(dialog.textContent?.includes('Delete this task?') === true && dialog.textContent.includes('shifting/export-csv'), `The dialog names what goes (${dialog.textContent})`);
  [...dialog.querySelectorAll<HTMLButtonElement>('button')].find(each => each.textContent === 'Delete task')?.click(); await settle(); await settle();
  assert(deleted.join() === 'solo@ws-2', `Confirming deletes the task (${deleted.join()})`);
  assert(window.localStorage.getItem('shifting.attention.pinned.v1') === '[]', 'A deleted task loses its pin');
  deleting.unmount();

  // A task that opened a pull request hangs under it, read from the stored row, through completion.
  const opened: RunningTask = { ...task, id: 'snapshot', targetId: 'snapshot', title: 'Retry the snapshot read', pullRequestNumber: 3152, startedAt: new Date(now).toISOString() };
  snapshot = [opened];
  Object.assign(window, { bridge: {
    listRunningTasks: () => Promise.resolve(snapshot),
    findStoredPullRequest: () => Promise.resolve({ repo: 'owner/repo', number: 3152, title: 'Retry stale snapshot reads in the scanner', state: 'OPEN', draft: false,
      origin: 'AUTHORED', author: 'me', htmlUrl: 'https://github.com/owner/repo/pull/3152' }),
    onPullRequestsSynced: () => () => {},
  } });
  const pull = 'working:pr:ws-2:owner/repo#3152';
  const pulls = createRoot(host);
  pulls.render(<RunningTasks />);
  await settle(); await settle();
  assert(rowOf(pull)?.querySelector('.slate-witem-text')?.textContent === 'Retry stale snapshot reads in the scanner'
    && rowOf(pull)?.querySelector('[aria-label="open pull request"]') !== null && dotOf('task:snapshot') === 'running',
  `The row is the pull request, with its task under it (${rowOf(pull)?.textContent})`);
  rowOf(pull)?.click();
  assert(lastPage() === JSON.stringify({ kind: 'pull', repo: 'owner/repo', number: 3152, workspaceId: 'ws-2' }),
    `It opens the pull request as the page beside the list (${lastPage()})`);
  button('More actions for Retry stale snapshot reads in the scanner', host).click(); await settle();
  assert(names() === 'Pin|Open on GitHub|Copy link|Open its task|Archive the task' && choices().at(-1)?.getAttribute('aria-disabled') === 'true',
    `Its menu reaches the pull request and the task (${names()})`);
  textButton('Open its task', menu() ?? host).click(); await settle();
  assert(lastPage() === taskPage('snapshot'), `Open its task opens the task (${lastPage()})`);
  pages.length = 0;
  snapshot = [{ ...opened, status: 'COMPLETED', endedAt: new Date(now).toISOString(), expiresAt: new Date(now + eightHours).toISOString() }]; await refresh();
  assert(rowOf(pull) !== null && dotOf('task:snapshot') === null, 'A finished pull request stays in Working');
  const linked = rowOf('task:snapshot');
  assert(linked?.getAttribute('aria-label') === `Dev · ${opened.title}`, `The pull request's Dev chip names its differently named task (${linked?.getAttribute('aria-label')})`);
  now += 7 * 3_600_000;
  linked?.click(); await settle();
  assert(lastPage() === taskPage('snapshot'), 'The linked task name opens its task directly');
  now += 3_600_000 - 1;
  await refresh();
  assert(rowOf(pull) !== null, 'The pull request stays in Working for the full eight hours');
  now += 1;
  for (const callback of [...timers.values()]) callback();
  await settle();
  assert(rowOf(pull) === null, 'Opening its task does not keep it there longer');
  pulls.unmount();

  // Results from before the list first kept opened times count as opened, so this part runs after the real clock.
  now = started + 3_600_000;
  const watched: RunningTask = { ...task, id: 'watched', targetId: 'watched', title: 'Cache warmup on start', startedAt: new Date(now).toISOString() };
  const elsewhere: RunningTask = { ...watched, id: 'elsewhere', targetId: 'elsewhere', title: 'Drop the old cache key' };
  snapshot = [watched, elsewhere];
  window.location.hash = '#/workspaces/ws-2/tasks';
  const dots = createRoot(host);
  dots.render(<><TaskResultReader /><RunningTasks /></>);
  await settle();
  const dotColor = (token: string) => {
    const swatch = document.createElement('span');
    swatch.style.background = `var(${token})`;
    host.append(swatch);
    const color = getComputedStyle(swatch).backgroundColor;
    swatch.remove();
    return color;
  };
  const drawn = (id: string, token: string) => {
    const dot = rowOf(id)?.querySelector(':scope > .slate-wstatus > i');
    return dot !== null && dot !== undefined && getComputedStyle(dot).width === '8px' && getComputedStyle(dot).backgroundColor === dotColor(token);
  };
  rowOf('task:watched')?.click(); await settle();
  now += 60_000;
  const done = (each: RunningTask, status: RunningTask['status'] = 'COMPLETED'): RunningTask =>
    ({ ...each, status, endedAt: new Date(now).toISOString(), expiresAt: new Date(now + eightHours).toISOString() });
  snapshot = [done(watched), done(elsewhere)]; await refresh(); await settle();
  assert(dotOf('task:watched') === null, `A result that arrives on the open page is read as it comes: ${rowOf('task:watched')?.outerHTML}`);
  assert(dotOf('task:elsewhere') === 'unseen' && drawn('task:elsewhere', '--label-blue'), `One that arrives elsewhere has a blue dot: ${rowOf('task:elsewhere')?.outerHTML}`);
  const broken: RunningTask = { ...watched, id: 'broken', targetId: 'broken', title: 'Drop the stale index' };
  snapshot = [done(watched), done(elsewhere), done(broken, 'FAILED')]; await refresh();
  assert(dotOf('task:broken') === 'failed' && drawn('task:broken', '--destructive'), 'A failure nobody has looked at has a red dot');
  rowOf('task:broken')?.click(); await settle();
  assert(dotOf('task:broken') === null && dotOf('task:elsewhere') === 'unseen', 'Opening a failure takes its own dot away');
  rowOf('task:elsewhere')?.click(); await settle();
  assert(dotOf('task:elsewhere') === null, 'Opening a result takes its dot away');

  // The work list opens a page over the current task without changing its route.
  dots.render(<><TaskResultReader layer={{ kind: 'issue', workspaceId: 'ws-2', repo: 'owner/repo', number: 9 }} /><RunningTasks /></>);
  await settle();
  now += 60_000;
  snapshot = [done(elsewhere)]; await refresh(); await settle();
  assert(dotOf('task:elsewhere') === 'unseen', 'A later result stays blue while another page covers its task');
  dots.render(<><TaskResultReader /><RunningTasks /></>);
  await settle();
  assert(dotOf('task:elsewhere') === null, 'Returning to the task reads that result');

  const asks: RunningTask = { ...watched, id: 'asks', targetId: 'asks', title: 'Pick a cache size', status: 'WAITING', parentId: watched.id };
  const split = { ...elsewhere, parentId: watched.id };
  window.location.hash = '#/home';
  now += 60_000;
  snapshot = [watched, asks, done(split)]; await refresh();
  assert(item('task:watched')?.contains(item('task:asks')) === true && dotOf('task:asks') === 'needs-you' && drawn('task:asks', '--label-amber'),
    'A sub-task waiting for the user shows under its task with the amber dot');
  rowOf('task:asks')?.click(); await settle();
  assert(dotOf('task:asks') === 'needs-you', 'Opening a question does not answer it');
  assert(dotOf('task:elsewhere') === 'unseen', 'A sub-task\'s unread result keeps its dot');
  dots.render(<><TaskResultReader layer={{ kind: 'task', workspaceId: split.workspaceId, taskId: split.id }} /><RunningTasks /></>);
  await settle();
  assert(dotOf('task:elsewhere') === null, 'Opening the task in a card clears its dot');
  dots.unmount();
  window.setTimeout = originalTimeout;
  window.clearTimeout = originalClear;
  return true;
}

function choicesFrom(target: Element | null, type: 'contextmenu') {
  assert(target !== null, `Nothing to ${type}`);
  target.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true }));
}
