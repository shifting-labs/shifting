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
import { flushSync } from 'react-dom';
import ResourcesPage from './ResourcesPage';
import type { ResourceDiskDto, ResourceTaskDto, ResourceTasksDto } from './contracts';
import type { ResourceNow } from './sampler';
import type { MacApp, MacNow } from './thisMac';
import { assert, settle, element, until } from '../fixtures/harness';
import '../css/base.css';

const GB = 1024 ** 3;
const MB = 1024 ** 2;
const day = (offset: number) => new Date(Date.now() + offset * 86_400_000).toISOString();

function task(id: string, state: ResourceTaskDto['state'], title: string, extra: Partial<ResourceTaskDto> = {}): ResourceTaskDto {
  return {
    id, workspaceId: 'ws', title, repository: 'acme/payments-platform-service', agent: 'Claude', kind: 'TASK', state, worktree: `/Users/someone/.shifting/workspaces/ws/worktrees/${id}`,
    worktreeOwnerId: null, finishedAt: null, deleteAfter: null, workedMillis: 0, inputTokens: 0, cachedInputTokens: 0, outputTokens: 0, cost: null, unpriced: false,
    pageSeconds: 0, editorSeconds: 0, terminalSeconds: 0, uncommitted: false, unpushed: 0, ...extra,
  };
}

const TASKS: ResourceTasksDto = {
  tasks: [
    task('t1', 'RUNNING', 'Fix the flaky retry test in PaymentScheduler when the system clock skips a second during daylight saving changes', {
      workedMillis: 134 * 60_000, inputTokens: 3_100_000, cachedInputTokens: 2_400_000, outputTokens: 180_000, cost: 12.4, pageSeconds: 22 * 60, editorSeconds: 12 * 60, terminalSeconds: 240,
    }),
    task('t2', 'WAITING', 'Upgrade Jackson to 2.19 and fix the deserialization warnings', { agent: 'Codex', workedMillis: 65 * 60_000, inputTokens: 1_900_000, outputTokens: 110_000, unpriced: true }),
    task('t3', 'OPEN', 'Split OrderService into separate read and write paths', { workedMillis: 220 * 60_000, inputTokens: 5_200_000, outputTokens: 310_000, cost: 18.75 }),
    task('t4', 'FINISHED', 'Add keyboard shortcuts to the review queue', { finishedAt: day(-2), deleteAfter: day(5), unpushed: 2 }),
    task('t5', 'FINISHED', 'Remove the deprecated v1 billing endpoints', { finishedAt: day(-1), deleteAfter: day(6) }),
  ],
  days: Array.from({ length: 7 }, (_, index) => ({ day: new Date(Date.now() - (6 - index) * 86_400_000).toISOString().slice(0, 10), seconds: [7800, 6300, 10920, 2400, 900, 9060, 3660][index] })),
};

const DISK: ResourceDiskDto = {
  measuring: false, measuredAt: new Date().toISOString(),
  tasks: [
    { taskId: 't1', worktreeBytes: 2.3 * GB, buildBytes: 1.4 * GB, editorBytes: 140 * MB, staleEditorBytes: 0, clearableEditorBytes: 0, runtimeBytes: 8 * MB },
    { taskId: 't3', worktreeBytes: 2.6 * GB, buildBytes: 1.7 * GB, editorBytes: 150 * MB, staleEditorBytes: 30 * MB, clearableEditorBytes: 420 * MB, runtimeBytes: 4 * MB },
    { taskId: 't4', worktreeBytes: 0.9 * GB, buildBytes: 0.4 * GB, editorBytes: 0, staleEditorBytes: 0, clearableEditorBytes: 0, runtimeBytes: 2 * MB },
    { taskId: 't5', worktreeBytes: 2.4 * GB, buildBytes: 1.5 * GB, editorBytes: 0, staleEditorBytes: 0, clearableEditorBytes: 0, runtimeBytes: 2 * MB },
  ],
  repositoryBytes: 9.7 * GB, databaseBytes: 412 * MB, appDataBytes: 200 * MB, oldFolders: 3, oldFolderBytes: 12.1 * GB, freeBytes: 112 * GB, volumeBytes: 994 * GB,
  webCacheBytes: 1.3 * GB, editorStorageBytes: { t1: 40 * MB },
};

const NOW: ResourceNow = {
  cores: 10, memoryBytes: 32 * GB, cpu: 31, usedBytes: 11 * GB,
  tasks: {
    t1: { cpu: 19.3, memoryBytes: 4.1 * GB, processes: [
      { name: 'mvn -pl payments-core verify -Dsurefire.rerunFailingTestsCount=2 -DskipITs', cpu: 14.2, memoryBytes: 2.3 * GB },
      { name: 'Java language server', cpu: 1.6, memoryBytes: 1.1 * GB }, { name: 'Claude Code', cpu: 3.1, memoryBytes: 410 * MB },
      { name: 'Editor', cpu: 0.4, memoryBytes: 320 * MB }, { name: 'Terminal · zsh', cpu: 0, memoryBytes: 10 * MB },
    ] },
    t2: { cpu: 0.5, memoryBytes: 1.9 * GB, processes: [{ name: 'Codex', cpu: 0, memoryBytes: 360 * MB }] },
  },
  app: { backend: { name: 'Backend', cpu: 3.6, memoryBytes: 870 * MB }, windows: { name: 'App windows', cpu: 1.9, memoryBytes: 640 * MB }, web: { name: 'Web pages', cpu: 0.8, memoryBytes: 520 * MB },
    groups: { name: 'Slack pages', cpu: 0.4, memoryBytes: 264 * MB } },
};

const app = (name: string, kind: MacApp['kind'], cpu: number, processes: number, memoryGb: number, sub: string): MacApp => ({ name, kind, cpu, processes, memoryBytes: memoryGb * GB, sub });
const MAC: MacNow = {
  cores: 16, load: [843, 875, 499], cpu: { apps: 41, system: 17, idle: 42 },
  memory: { totalBytes: 128 * GB, appBytes: 86.1 * GB, wiredBytes: 12 * GB, compressedBytes: 1.5 * GB, cachedBytes: 22.3 * GB, freeBytes: 6.1 * GB, availableBytes: 28.4 * GB },
  pressure: 'normal', swapUsedBytes: 2.1 * GB, disk: { freeBytes: 135 * GB, totalBytes: 994 * GB }, processCount: 2271,
  apps: [
    app('macOS', 'macos', 9.8, 612, 8.9, 'WindowServer · kernel_task · diagnosticd ×3 · fseventsd'),
    app('Claude', 'app', 22.1, 236, 31.4, 'java ×12 · node ×18 · zsh ×46 · Claude Helper ×9 and a long tail of other helper processes that must cut'),
    app('Simulator', 'app', 6, 38, 2.4, 'SimRenderServer ×2 · SpringBoard · backboardd ×2'),
    app('Xcode', 'app', 1.9, 12, 3.2, 'xcodebuild · SWBBuildService'),
    app('Shifting', 'shifting', 1.7, 41, 4.2, 'java · Electron Helper ×8 · claude ×2'),
    app('Terminal', 'app', 1.6, 14, 0.2, 'top · zsh ×6'),
    ...Array.from({ length: 9 }, (_, index) => app(`helper-${index}`, 'program', 0.1, 1, 0.05, `helper-${index}`)),
  ],
  open: null,
};

const trashed: string[] = [];
let stops = 0;

export async function run() {
  window.bridge = {
    getResourcesNow: async () => NOW,
    getMacNow: async (open: { app: string } | null) => ({ ...MAC, open: open ? { name: open.app, processes: [
      { pid: 41, name: 'java · mvn -T 2 -pl :payments-core verify', cpu: 3.2, memoryBytes: 1.6 * GB },
      { pid: 42, name: 'Claude Helper (Renderer)', cpu: 2.3, memoryBytes: 1.9 * GB },
    ] } : null }),
    getResourceDisk: async () => DISK,
    refreshResourceDisk: async () => undefined,
    getResourceTasks: async () => TASKS,
    reportResourceFocus: async () => undefined,
    closeTaskEditor: async () => false,
    clearWebCache: async () => undefined,
    clearEditorData: async () => 1,
    trashTaskWorktree: async (taskId: string) => { trashed.push(taskId); },
    showWorktree: async () => undefined,
    listOldWorkspaceFolders: async () => [],
    trashOldWorkspaceFolder: async () => undefined,
    getAgentRuntimeStopImpact: async () => { stops++; return { generation: 'g1' }; },
    stopAgentRuntime: async () => ({}),
  } as unknown as typeof window.bridge;
  localStorage.removeItem('shifting.resources-tab');
  const host = document.createElement('div');
  host.style.height = '100vh';
  document.body.style.margin = '0';
  document.body.append(host);
  flushSync(() => createRoot(host).render(<ResourcesPage />));
  await until(() => document.querySelectorAll('.rs-row').length > 0, 'Tasks never showed');
  await settle();
  const page = element<HTMLElement>('.rs-page');
  const text = page.textContent ?? '';
  assert(text.includes('31%') && text.includes('11.0 GB'), 'CPU and memory totals are missing');
  assert(text.includes('112 GB free on this Mac'), 'Free space is missing');
  assert(text.includes('1h 01m'), 'Your time today is missing');
  assert([...document.querySelectorAll('.rs-gbtn')].map(button => button.textContent).join('|') === 'Running2|Open1|Finished2|Shifting5', 'Groups are wrong');
  assert(document.querySelectorAll('.rs-row').length === 2 + 1 + 5, 'Finished tasks must start folded');
  assert(text.includes('$12.40') && text.includes('—'), 'A priced task shows its cost; an unpriced one a dash');
  assert(text.includes('Old workspace folders') && text.includes('Web page cache') && text.includes('Editor data of closed tasks'), 'Clean-up rows are missing');
  checkLayout();

  element<HTMLButtonElement>('button[aria-label^="Show details of Fix the flaky"]').click();
  await settle();
  const detail = element<HTMLElement>('.rs-detail');
  assert((detail.textContent ?? '').includes('Java language server') && (detail.textContent ?? '').includes('Build output'), 'Details are missing');
  assert((detail.textContent ?? '').includes('Task page 22m'), 'Your time split is missing');

  element<HTMLButtonElement>('button[aria-label="Stop this task"]').click();
  await until(() => document.querySelector('dialog[open]') !== null, 'Stop asks first');
  assert(stops === 1, 'Stop reads its impact first');
  [...document.querySelectorAll<HTMLButtonElement>('dialog[open] button')].find(button => button.textContent === 'Cancel')?.click();
  await settle();

  [...document.querySelectorAll<HTMLButtonElement>('.rs-crow button')].find(button => button.closest('.rs-crow')?.textContent?.includes('Worktrees of finished'))?.click();
  await until(() => document.querySelector('dialog[open] .rs-dlist') !== null, 'The Trash dialog did not open');
  const dialog = element<HTMLDialogElement>('dialog[open]').getBoundingClientRect();
  assert(dialog.left >= 16 && dialog.right <= innerWidth - 16, 'Resource cards must not stretch a confirmation to the window edges');
  const boxes = [...document.querySelectorAll<HTMLInputElement>('dialog[open] input[type="checkbox"]')];
  assert(boxes.length === 2 && !boxes[0].checked && boxes[1].checked, 'A worktree with unpushed commits starts unticked');
  assert((document.querySelector('dialog[open]')?.textContent ?? '').includes('2 commits not pushed'), 'The warning is missing');
  [...document.querySelectorAll<HTMLButtonElement>('dialog[open] button')].find(button => button.textContent === 'Move to Trash')?.click();
  await until(() => trashed.length === 1, 'Moving to the Trash did not happen');
  assert(trashed[0] === 't5', 'Only the ticked worktree moves');

  await showTab('This Mac');
  const mac = element<HTMLElement>('.rs-page').textContent ?? '';
  assert(mac.includes('Overloaded') && mac.includes('843') && mac.includes('on 16 cores') && mac.includes('15 min 499'), 'Load is missing');
  assert(mac.includes('58%') && mac.includes('macOS17%'), 'The CPU split is missing');
  assert(mac.includes('Pressure normal') && mac.includes('28.4 GB') && mac.includes('available of 128 GB · swap 2.1 GB used'), 'Memory is missing');
  assert(mac.includes('free of 994 GB'), 'Free disk is missing');
  const names = () => [...document.querySelectorAll('.rs-ar.rs-row .rs-title')].map(title => title.textContent);
  assert(names()[0] === 'Claude' && names().length === 12, 'Apps sort by CPU and show twelve at first');
  assert(names().includes('ShiftingThis app'), 'Shifting is marked as this app');
  [...document.querySelectorAll<HTMLButtonElement>('.rs-more button')].find(button => button.textContent === 'Show 3 more apps')?.click();
  await until(() => names().length === 15, 'Show more did not show every app');
  [...document.querySelectorAll<HTMLButtonElement>('.rs-ar .rs-sort')].find(button => button.textContent === 'Processes')?.click();
  await until(() => names()[0] === 'macOS', 'Sorting by processes did not reorder');
  element<HTMLButtonElement>('button[aria-label="Show the busiest processes of Claude"]').click();
  await until(() => (document.querySelector('.rs-procs')?.textContent ?? '').includes('java · mvn -T 2'), 'The busiest processes never showed');
  checkLayout();
  return { groups: true, details: true, trash: true, mac: true };
}

/** Switches the page's Shifting | This Mac switch and waits for that tab to draw. */
export async function showTab(label: 'Shifting' | 'This Mac') {
  [...document.querySelectorAll<HTMLButtonElement>('.rs-tabs button')].find(button => button.textContent === label)?.click();
  await until(() => document.querySelector(label === 'This Mac' ? '.rs-apps .rs-row' : '.rs-table .rs-row') !== null, `${label} never showed`);
  await settle();
  return true;
}

export function checkLayout() {
  const page = element<HTMLElement>('.rs-body');
  assert(page.scrollWidth <= page.clientWidth + 1, 'The page scrolls sideways');
  const tiles = [...document.querySelectorAll<HTMLElement>('.rs-tile')].map(tile => tile.getBoundingClientRect());
  if (innerWidth === 700 || innerWidth === 620) {
    assert(tiles.length === 4 && tiles[0].top === tiles[1].top && tiles[2].top === tiles[3].top && tiles[2].top > tiles[0].top,
      'The four summaries must share two rows on a narrow settings page');
    assert(tiles[0].left === tiles[2].left && tiles[1].left === tiles[3].left, 'Summary columns must line up');
  }
  for (const tile of document.querySelectorAll<HTMLElement>('.rs-tile')) {
    assert(tile.scrollWidth <= tile.clientWidth + 1, 'A summary overflows into its neighbour');
  }
  const scroller = element<HTMLElement>('.rs-scroll');
  const table = element<HTMLElement>('[role="table"]', scroller);
  if (table.offsetWidth > scroller.clientWidth) {
    assert(scroller.tabIndex === 0 && getComputedStyle(scroller).overflowX === 'auto', 'Wide tables must be scrollable by keyboard');
    const previous = scroller.scrollLeft;
    scroller.scrollLeft = scroller.scrollWidth;
    assert(table.getBoundingClientRect().right <= scroller.getBoundingClientRect().right + 1, 'The final column must be reachable');
    scroller.scrollLeft = previous;
  }
  for (const sort of table.querySelectorAll<HTMLElement>('.rs-sort')) {
    assert(sort.scrollWidth <= sort.clientWidth + 1, `The ${sort.textContent} sort control overflows its column`);
  }
  for (const card of document.querySelectorAll<HTMLElement>('.rs-card')) {
    assert(card.scrollWidth <= card.clientWidth + 1, 'A card overflows sideways');
  }
  for (const title of document.querySelectorAll<HTMLElement>('.rs-row .rs-title, .rs-row .rs-sub')) {
    assert(title.getBoundingClientRect().height <= 20, 'A long title wraps instead of cutting');
  }
  return true;
}
