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
import { createRoot } from 'react-dom/client';
import '../../index.css';
import '../../css/upfront.css';
import type { RunningTask } from '../../agents/runningTaskModel';
import { assert, element, runScenarios, settle, until } from '../../fixtures/harness';
import { pr, timelineActivity } from '../../pulls/fixtures/pullRequest';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, Bridge, DiffFileDto, PlanGroupDto } from '../../types';
import { forgetCached } from '../../dataCache';
import { AskProvider } from '../askInCard';
import { resetFolds } from '../foldState';
import { Today } from '../TodayCard';
import type { TodayAgenda } from '../useTodayAgenda';

const DAY = 86_400_000;
const ago = (days: number) => new Date(Date.now() - days * DAY).toISOString();
const target = (kind: AgendaTargetDto['kind'], extra: Partial<AgendaTargetDto>): AgendaTargetDto =>
  ({ kind, workspaceId: 'ws1', repo: null, number: null, id: null, connectionId: null, cloudId: null, ...extra });
const pull = (repo: string, number: number) => target('PULL', { repo, number, id: String(number) });

const pick = (ref: string, extra: Partial<AgendaItemDto>): AgendaItemDto => ({
  ref, reason: 'focus', action: 'review', title: ref, why: '', at: null, workspaceId: 'ws1', target: target('WORK', { id: ref }), where: null,
  area: 'owner/query-engine:planner', size: 'S', upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null, finish: null, ...extra,
});

/** The approved design's sample day: a first look at a new part, a piece of a plan, a change in a known area, and one already done. */
const SORT = pick('pr:owner/query-engine#4823', { reason: 'explore', explore: 'sibling', title: 'Keep the sort order after a join', target: pull('owner/query-engine', 4823),
  why: '82 lines in planner, next to your join work', author: 'leo-brandt' });
const PIECE = pick('work:merge', { reason: 'unfinished', action: 'start', title: 'Merge small files one partition at a time', why: 'Next in Faster nightly compaction',
  where: 'Faster nightly compaction · 5/8', target: target('WORK', { id: 'merge' }), size: null });
const MIRROR = pick('pr:owner/mirror#497', { title: 'Close connections when a mirror is removed', target: pull('owner/mirror', 497), why: 'In downloads, your busiest area', author: 'kenji-mori' });
const DONE = pick('pr:owner/query-engine#4790', { title: 'Reuse region size math in the array and map blocks', target: pull('owner/query-engine', 4790), status: 'done', doneText: 'Merged', doneAt: ago(0) });

const EPIC: PlanGroupDto = {
  key: 'epic:compaction', title: 'Faster nightly compaction', last: 'Group files by partition', picks: [PIECE.ref], next: 'Allow writes during a run',
  parts: [...['List small files', 'Measure a run', 'Log each step', 'Pick which files to merge', 'Group files by partition'].map((name, index) => ({ name, done: ago(20 - index * 4), today: false })),
    { name: PIECE.title, done: null, today: true }, { name: 'Allow writes during a run', done: null, today: false }, { name: 'Turn it on for every table', done: null, today: false }],
};

const file = (filename: string, additions: number, deletions: number): DiffFileDto => ({ filename, status: 'modified', additions, deletions, patch: null });
const FILES = [file('core/src/main/java/planner/JoinPlanner.java', 12, 4), file('core/src/main/java/planner/SortOrder.java', 31, 6), file('core/src/main/java/planner/PlanPrinter.java', 3, 1),
  file('core/src/test/java/planner/TestJoinPlanner.java', 10, 7), file('core/src/test/java/planner/TestSortOrder.java', 8, 0)];

const BODY = `A join of two sorted tables loses its order today, so the planner adds a sort on top even when the rows already come out right.

This change:

- adds \`SortOrder.matches\`, which compares two orders column by column
- keeps the left side's order when both sides match
- leaves outer joins as they are, since empty rows can break the order`;

const AGENDA: AgendaDto = {
  day: '2026-12-23', generatedAt: ago(0), items: [SORT, PIECE, MIRROR, DONE], stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {},
  calendar: { state: 'used', busyHours: 1, allDay: false, busy: [{ from: '23:58', to: '23:59' }], free: [] },
};

type View = { host: HTMLElement; marks: [string, string | null][]; held: string[]; dispose: () => void };

/** The card in Home's frame, on a bridge that holds only what is stored. */
function mount({ agenda = AGENDA, plan = [EPIC], tasks = [], width = 912 }: { agenda?: AgendaDto; plan?: PlanGroupDto[]; tasks?: RunningTask[]; width?: number } = {}): View {
  localStorage.removeItem('shifting.home-folds');
  resetFolds();
  forgetCached('seed:plan');
  const host = document.createElement('main');
  host.className = 'home-main';
  host.style.cssText = `position:relative;display:block;width:${width}px;height:auto;overflow:visible;padding:0;margin:16px;`;
  document.body.append(host);
  const root = createRoot(host);
  const marks: [string, string | null][] = [];
  const held: string[] = [];
  const base = window.bridge;
  window.bridge = { getPlan: async () => plan, listWorkspaces: async () => [], onPullRequestsSynced: () => () => {}, listRunningTasks: async () => tasks,
    getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }), cardThread: async () => null, openedPick: async () => {},
    findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number, title: number === 4823 ? SORT.title : MIRROR.title, author: number === 4823 ? 'leo-brandt' : 'kenji-mori',
      createdAt: ago(4), additions: 64, deletions: 18 }),
    findStoredPullRequestDescription: async () => ({ body: BODY, changedFiles: FILES.length, commits: 2 }),
    fetchPrDiffFiles: async () => FILES,
    findStoredActivity: async () => [timelineActivity({ actor: 'kenji-mori', eventType: 'commented', timestamp: ago(2), body: 'Does this still hold when one side is empty?', remoteId: 1 })],
    listWorkItems: async () => [{ id: 'merge', acceptanceCriteria: '- A run over 10,000 partitions stays under its memory limit\n- A stopped run continues at the next partition' }],
  } as unknown as Bridge;
  const today: TodayAgenda = { agenda, error: null, mark: (ref, mark) => { marks.push([ref, mark]); }, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {} };
  flushSync(() => root.render(<AskProvider enabled viewer={{ login: 'you', avatarUrl: null }}>
    <section className="upfront"><div className="upfront__stack"><div className="upfront__body is-today">
      <Today today={today} picks={agenda.items} tasks={tasks} now={Date.now()} hold={(key, words) => { held.push(`${key} ${words.pending}`); }} undo={() => {}} heldOf={() => null} heldRow={null} ran={() => false}
        recap={null} rate={() => {}} work={[]} date="Wed 23 Dec" quiet={false} onWeek={() => {}} onDecide={() => {}} onPlan={() => {}} />
    </div></div></section>
  </AskProvider>));
  return { host, marks, held, dispose: () => { flushSync(() => root.unmount()); host.remove(); window.bridge = base; } };
}

const text = (root: ParentNode, selector: string) => root.querySelector(selector)?.textContent ?? null;
const step = (host: HTMLElement, title: string) => {
  const found = [...host.querySelectorAll<HTMLButtonElement>('button.home-plan__step')].find(each => each.textContent?.startsWith(title));
  assert(found !== undefined, `The plan has ${title}`);
  return found;
};

async function leadsWithThePickAndItsPlan(): Promise<void> {
  const view = mount();
  try {
    await until(() => view.host.querySelectorAll('.home-today__files > li').length === 4, 'The files arrive');
    await until(() => text(view.host, '.home-plan section:first-child .home-plan__head span') === EPIC.title, 'The plan arrives');
    assert(text(view.host, '.home-today__title') === SORT.title && text(view.host, '.home-today__label .rule-source') === 'New to you', 'The first pick leads, tagged with why it is here');
    // The largest file first, by its own name; the tests share a line.
    assert([...view.host.querySelectorAll('.home-today__files > li')].map(each => each.textContent).join('|') === '1SortOrder.java+31−6|2JoinPlanner.java+12−4|3PlanPrinter.java+3−1|2 test files+18−7',
      `The files read in order: ${text(view.host, '.home-today__files')}`);
    const steps = [...view.host.querySelectorAll('.home-plan__step')].map(each => `${each.classList.contains('is-past') ? '✓' : each.classList.contains('is-next') ? '…' : '•'} ${each.textContent}`);
    assert(JSON.stringify(steps) === JSON.stringify([`✓ ${EPIC.last}`, `• ${PIECE.title}`, `… ${EPIC.next}`, `• ${SORT.title}`, `• ${MIRROR.title}`, `✓ ${DONE.title}`]), `The plan reads behind, today, ahead: ${steps.join(', ')}`);
    assert(text(view.host, '.home-plan__bar') === '5 of 8 pieces done' && view.host.querySelectorAll('.home-plan__segs > .is-known-3').length === 5, 'The bar counts the pieces');
    assert(text(view.host, '.home-today__count') === '1 of 4 done', `The header counts the day: ${text(view.host, '.home-today__count')}`);
  }
  finally { view.dispose(); }
}

async function aStepTakesTheCard(): Promise<void> {
  const view = mount();
  try {
    await until(() => view.host.querySelector('.home-plan__bar') !== null, 'The plan arrives');
    step(view.host, PIECE.title).click();
    await until(() => text(view.host, '.home-today__title') === PIECE.title, 'The clicked pick leads');
    assert(step(view.host, PIECE.title).getAttribute('aria-current') === 'true' && step(view.host, SORT.title).getAttribute('aria-current') === null, 'The plan marks the pick that leads');
    assert(text(view.host, '.home-today__label .rule-source') === 'Next piece', 'A piece of a plan says so');
    await until(() => text(view.host, '.home-today__work .markdown-body')?.includes('10,000 partitions') === true, 'It shows what the work asks for');
    element<HTMLButtonElement>('.home-plan__bar', view.host).click();
    await settle();
    const parts = [...view.host.querySelectorAll('.home-plan__parts > li')].map(each => each.textContent);
    assert(parts.length === 8 && parts[5] === `${PIECE.title}Today` && parts[6] === 'Allow writes during a runNext', `The bar opens its pieces: ${parts.join(', ')}`);
  }
  finally { view.dispose(); }
}

async function foldsHoldTheLongParts(): Promise<void> {
  const view = mount();
  try {
    const rows = () => [...view.host.querySelectorAll<HTMLButtonElement>('.home-fold__row')];
    await until(() => rows().length === 2, 'The description and the activity fold');
    assert(rows()[1].textContent === 'Activitykenji-mori commented 2d ago. Nobody has reviewed it yet', `The closed activity says the newest event: ${rows()[1].textContent}`);
    rows().forEach(row => row.click());
    await until(() => view.host.querySelectorAll('.home-fold__body li code').length > 0, 'The description opens as Markdown');
    assert(view.host.querySelector('.home-fold__description .pr-card') === null, 'It has no box of its own');
    await until(() => text(view.host, '.decision-timeline')?.includes('Does this still hold') === true, 'The activity opens with its words');
    assert(!text(view.host, '.decision-timeline')?.includes('A join of two sorted'), 'The activity does not say the description again');
  }
  finally { view.dispose(); }
}

const REVIEWING = { id: 'review-1', kind: 'REVIEW', status: 'RUNNING', title: SORT.title, workspaceId: 'ws1', targetId: 'review-1', repository: 'owner/query-engine', pullRequestNumber: 4823,
  startedAt: ago(0) } as unknown as RunningTask;

async function fitsANarrowWindow(): Promise<void> {
  const view = mount({ width: 440 });
  try {
    await until(() => view.host.querySelector('.home-plan__bar') !== null && view.host.querySelectorAll('.home-today__files > li').length === 4, 'The card fills');
    const lead = element('.home-today__pick', view.host).getBoundingClientRect();
    const plan = element('.home-plan', view.host).getBoundingClientRect();
    assert(plan.top >= lead.bottom - 1 && Math.abs(plan.width - lead.width) < 2, 'The plan follows the pick');
    const wide = [...view.host.querySelectorAll<HTMLElement>('.home-today *')].filter(each => each.getBoundingClientRect().right > view.host.getBoundingClientRect().right + 1);
    assert(wide.length === 0, `Nothing runs past the card: ${wide.map(each => each.className).join(', ')}`);
  }
  finally { view.dispose(); }
}

async function standsAloneWithoutAPlan(): Promise<void> {
  const view = mount({ plan: [] });
  try {
    await until(() => view.host.querySelectorAll('.home-today__files > li').length === 4, 'The card fills');
    assert(text(view.host, '.home-plan section .home-plan__head') === 'Today' && view.host.querySelector('.home-plan__bar') === null, 'With no plan the picks list as Today');
  }
  finally { view.dispose(); }
}

export const run = () => runScenarios([
  ['leads with the pick and its plan', leadsWithThePickAndItsPlan],
  ['a step takes the card', aStepTakesTheCard],
  ['folds hold the long parts', foldsHoldTheLongParts],
  ['fits a narrow window', fitsANarrowWindow],
  ['stands alone without a plan', standsAloneWithoutAPlan],
]);

let shown: View | null = null;

/** Leaves one state on screen for a screenshot. */
export async function preview(name: 'day' | 'open' | 'piece' | 'running' | 'narrow'): Promise<void> {
  shown?.dispose();
  shown = mount({ width: name === 'narrow' ? 440 : 912, tasks: name === 'running' ? [REVIEWING] : [] });
  await settle();
  await settle();
  if (name === 'piece') step(shown.host, PIECE.title).click();
  if (name === 'open') shown.host.querySelectorAll<HTMLButtonElement>('.home-fold__row, .home-plan__bar').forEach(each => each.click());
  await settle();
  await settle();
}
