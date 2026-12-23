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
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import { pr, timelineActivity } from '../../pulls/fixtures/pullRequest';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, AreaOfferDto, Bridge, DiffFileDto, PicksDto, PlanDto, PlanGroupDto, RecapDto } from '../../types';
import { resetDeclined } from '../Aims';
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
  area: null, size: 'S', upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null, finish: null, ...extra,
});

/** The approved design's sample day: a first look at a new part, a piece of a plan, a change in a known area, and one already done. */
const SORT = pick('pr:owner/query-engine#4823', { reason: 'explore', explore: 'sibling', title: 'Keep the sort order after a join', target: pull('owner/query-engine', 4823),
  area: 'owner/query-engine:planner', why: '82 lines in planner, next to your join work', author: 'leo-brandt' });
const PIECE = pick('work:merge', { reason: 'unfinished', action: 'start', title: 'Merge small files one partition at a time', why: 'Next in Faster nightly compaction',
  where: 'Faster nightly compaction · 5/8', target: target('WORK', { id: 'merge' }), size: null });
const MIRROR = pick('pr:owner/mirror#497', { title: 'Close connections when a mirror is removed', target: pull('owner/mirror', 497), area: 'owner/mirror', why: 'In downloads, your busiest area', author: 'kenji-mori' });
const DONE = pick('pr:owner/query-engine#4790', { title: 'Reuse region size math in the array and map blocks', target: pull('owner/query-engine', 4790), status: 'done', doneText: 'Merged', doneAt: ago(0) });

const part = (name: string, level: number, extra: Partial<PlanGroupDto['parts'][number]> = {}) => ({ name, level, done: null, merged: 0, reviews: 0, today: false, fresh: false, ...extra });

const EPIC: PlanGroupDto = {
  key: 'epic:compaction', aim: false, title: 'Faster nightly compaction', last: 'Group files by partition', picks: [PIECE.ref], next: 'Allow writes during a run',
  parts: [...['List small files', 'Measure a run', 'Log each step', 'Pick which files to merge', 'Group files by partition'].map((name, index) => part(name, 3, { done: ago(20 - index * 4) })),
    part(PIECE.title, 0, { today: true }), part('Allow writes during a run', 0), part('Turn it on for every table', 0)],
};

const AIM: PlanGroupDto = {
  key: 'aim:owner/query-engine:planner', aim: true, title: 'Know everything about the query planner', last: 'Push filters into the scan', picks: [SORT.ref], next: 'Limits',
  parts: [part('Filter pushdown', 3, { merged: 1, reviews: 3 }), part('Join order', 2, { reviews: 4 }), part('Cost estimates', 1, { reviews: 2 }), part('Statistics', 1, { reviews: 1 }),
    part('Sort order', 0, { today: true }), ...['Limits', 'Grouping', 'Window functions', 'Subqueries'].map(name => part(name, 0))],
};

const OFFERS: AreaOfferDto[] = [{ area: 'owner/query-engine:planner', name: 'Query planner', reviews: 10, merged: 1 }, { area: 'owner/mirror', name: 'mirror', reviews: 9, merged: 0 },
  { area: 'owner/docs', name: 'docs', reviews: 1, merged: 0 }];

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

type View = { host: HTMLElement; marks: [string, string | null][]; held: string[]; saves: unknown[]; asked: string[]; rated: (boolean | null)[]; dispose: () => void };

/** The card in Home's frame, on a bridge that holds only what is stored. */
/** What the reader wrote about the first pick, and what the rules counted. */
const ABOUT: PlanDto['picks'] = {
  [SORT.ref]: {
    written: { why: 'Sort order is a part of the planner you have never opened. This change is small and stays inside that part, so it is an easy way in. It also builds on the join rules you reviewed last week.',
      what: 'When two tables are already sorted the right way, the join still sorts its result again. This keeps the order, so the second sort is skipped.',
      notes: [{ path: 'core/src/main/java/planner/JoinPlanner.java', text: 'Keeps the order when both sides agree' }, { path: 'core/src/main/java/planner/SortOrder.java', text: 'Decides when two orders match' }] },
    gains: [{ kind: 'PLAN', text: '5 of 9 parts known after this, up from 4' }, { kind: 'FILES', text: 'You changed 1 of its 3 files before' }, { kind: 'PERSON', text: 'leo-brandt has waited 2 days for a review' }],
  },
  [PIECE.ref]: { written: null, gains: [{ kind: 'UNBLOCKS', text: '2 more pieces wait for it' }, { kind: 'PLAN', text: '6 of 8 pieces done after this' }] },
};

function mount({ agenda = AGENDA, plan = [AIM, EPIC], offers = [], about = {}, tasks = [], recap = null, width = 912 }: { agenda?: AgendaDto; plan?: PlanGroupDto[]; offers?: AreaOfferDto[]; about?: PlanDto['picks']; tasks?: RunningTask[]; recap?: RecapDto | null; width?: number } = {}): View {
  localStorage.removeItem('shifting.home-folds');
  localStorage.removeItem('shifting.aims-declined');
  resetFolds();
  resetDeclined();
  forgetCached('seed:plan');
  const host = document.createElement('main');
  host.className = 'home-main';
  host.style.cssText = `position:relative;display:block;width:${width}px;height:auto;overflow:visible;padding:0;margin:16px;`;
  document.body.append(host);
  const root = createRoot(host);
  const marks: [string, string | null][] = [];
  const held: string[] = [];
  const saves: unknown[] = [];
  const asked: string[] = [];
  const rated: (boolean | null)[] = [];
  const picks: PicksDto = { aims: [], personalized: true, less: [], resting: [], areas: [{ key: 'owner/query-engine:planner', folder: 'planner', name: 'Query planner', muted: false },
    { key: 'owner/mirror', folder: 'mirror', name: null, muted: false }] };
  const base = window.bridge;
  window.bridge = { getPlan: async () => ({ groups: plan, offers, picks: about }), getPicks: async () => picks,
    savePicks: async (...args: unknown[]) => { saves.push(args); return picks; },
    suggestAimParts: async (area: string, sentence: string) => { asked.push(`${area} ${sentence}`); return ['Filter pushdown', 'Join order', 'Cost estimates', 'Sort order', 'Limits', 'Window functions'].map(name => ({ name, paths: [name] })); },
    listWorkspaces: async () => [], onPullRequestsSynced: () => () => {}, listRunningTasks: async () => tasks,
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
        recap={recap} rate={worth => { rated.push(worth); }} work={[]} date="Wed 23 Dec" quiet={false} onWeek={() => {}} onDecide={() => {}} onPlan={() => {}} />
    </div></div></section>
  </AskProvider>));
  return { host, marks, held, saves, asked, rated, dispose: () => { flushSync(() => root.unmount()); host.remove(); window.bridge = base; } };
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
    await until(() => text(view.host, '.home-plan__title') === AIM.title, 'The plan arrives');
    assert(text(view.host, '.home-today__title') === SORT.title && text(view.host, '.home-today__label .rule-source') === 'New to you', 'The first pick leads, tagged with why it is here');
    // The largest file first, by its own name; the tests share a line.
    assert([...view.host.querySelectorAll('.home-today__files > li')].map(each => each.textContent).join('|') === '1SortOrder.java+31−6|2JoinPlanner.java+12−4|3PlanPrinter.java+3−1|2 test files+18−7',
      `The files read in order: ${text(view.host, '.home-today__files')}`);
    const steps = [...view.host.querySelectorAll('.home-plan__step')].map(each => `${each.classList.contains('is-past') ? '✓' : each.classList.contains('is-next') ? '…' : '•'} ${each.textContent}`);
    assert(JSON.stringify(steps) === JSON.stringify([`✓ ${AIM.last}`, `• ${SORT.title}`, `… ${AIM.next}`, `✓ ${EPIC.last}`, `• ${PIECE.title}`, `… ${EPIC.next}`, `• ${MIRROR.title}`, `✓ ${DONE.title}`]), `The plan reads behind, today, ahead: ${steps.join(', ')}`);
    const bars = [...view.host.querySelectorAll('.home-plan__bar')];
    assert(bars.map(each => each.textContent).join() === '4 of 9 parts known,5 of 8 pieces done' && bars[1].querySelectorAll('.is-known-3').length === 5, 'The bars count parts and pieces');
    assert([...bars[0].querySelectorAll('i')].map(each => each.className.trim()).join() === 'is-known-3,is-known-2,is-known-1,is-known-1,is-today,,,,', 'A part’s shade says how well the user knows it');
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
    [...view.host.querySelectorAll<HTMLButtonElement>('.home-plan__bar')].forEach(each => each.click());
    await settle();
    const listed = [...view.host.querySelectorAll('.home-plan__parts')].map(list => [...list.children].map(each => each.textContent));
    assert(listed[0].slice(0, 6).join() === 'Filter pushdown1 merged, 3 reviews,Join order4 reviews,Cost estimates2 reviews,Statistics1 review,Sort orderToday,LimitsNext', `An aim’s parts say what the user did there: ${listed[0].join(', ')}`);
    const parts = listed[1];
    assert(parts.length === 8 && parts[5] === `${PIECE.title}Today` && parts[6] === 'Allow writes during a runNext', `The bar opens its pieces: ${parts.join(', ')}`);
  }
  finally { view.dispose(); }
}

async function saysWhyAndWhereToStartOnceWritten(): Promise<void> {
  const view = mount({ about: ABOUT });
  try {
    const written = ABOUT[SORT.ref]?.written;
    await until(() => text(view.host, '.home-today__why') === written?.why, 'The written why takes the place of the rule’s line');
    assert(view.host.querySelector('.home-today__ai') !== null, 'It is marked as written by AI');
    assert([...view.host.querySelectorAll('.home-today__gains > li')].map(each => each.textContent).join('|') === ABOUT[SORT.ref]?.gains.map(gain => gain.text).join('|'), 'The gains show as counted');
    assert(text(view.host, '.home-today__work > p') === written?.what, 'It says what the change does');
    await until(() => view.host.querySelectorAll('.home-today__files > li').length === 4, 'The files show');
    const rows = [...view.host.querySelectorAll('.home-today__files > li')].map(each => each.textContent);
    assert(rows[0]?.startsWith('1JoinPlanner.javaKeeps the order when both sides agree') && rows[1]?.startsWith('2SortOrder.javaDecides when') && rows[2]?.startsWith('3PlanPrinter.java+'),
      `The file to start from is first, with its note: ${rows.join(', ')}`);
    step(view.host, PIECE.title).click();
    await until(() => text(view.host, '.home-today__title') === PIECE.title, 'The next pick leads');
    assert(text(view.host, '.home-today__why') === PIECE.why && view.host.querySelector('.home-today__ai') === null, 'A pick nobody read keeps the rule’s own line');
    assert(view.host.querySelectorAll('.home-today__gains > li').length === 2, 'Its gains are counted all the same');
  }
  finally { view.dispose(); }
}

/** The day once its picks are handled: a review sent, a piece finished and one pick set aside. */
const FINISHED = {
  agenda: { ...AGENDA, items: [{ ...SORT, status: 'done' as const, doneText: 'Review submitted' }, { ...PIECE, status: 'done' as const, doneText: 'Done' }, { ...MIRROR, status: 'tomorrow' as const }, DONE] },
  plan: [{ ...AIM, parts: AIM.parts.map(each => each.name === 'Sort order' ? { ...each, level: 1, reviews: 1, fresh: true } : each) },
    { ...EPIC, parts: EPIC.parts.map(each => each.name === PIECE.title ? { ...each, level: 3, done: ago(0), today: false, fresh: true } : each) }],
  recap: { day: { day: '2026-12-23', worth: null, finished: [], grew: [], lesson: { subject: 'owner/query-engine#4823', text: 'Compare sort orders column by column, not by their size.', state: 'drafted' as const } },
    week: null, thisWeek: null, stories: {} },
};

async function endsWithWhatTheDayGave(): Promise<void> {
  const view = mount(FINISHED);
  try {
    await until(() => view.host.querySelectorAll('.home-plan__title').length === 1, 'The plan arrives');
    assert(text(view.host, '.home-today__title') === 'That was today’s plan' && text(view.host, '.home-today__moved') === 'Your aim moved.', 'It says how far the aims moved');
    const lists = [...view.host.querySelectorAll('.home-today__gains')].map(list => [...list.children].map(each => each.textContent).join('|'));
    assert(lists[0] === `Sort order is now a part you know${AIM.title}|6 of 8 pieces done${EPIC.title}|leo-brandt has your review${SORT.title}`, `What the day gave, each under its plan: ${lists[0]}`);
    assert(lists[1] === `${MIRROR.title}|${AIM.next}${AIM.title}`, `What was set aside comes before what is next: ${lists[1]}`);
    assert(view.host.textContent?.includes('Compare sort orders column by column') === true, 'The lesson is there to keep');
    button('Worth it', view.host).click();
    await settle();
    assert(view.rated.join() === 'true', 'Worth it answers');
    assert(view.host.querySelectorAll('.home-plan__segs > .is-today').length === 2, 'The bars outline what today added');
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
  const view = mount({ width: 440, about: ABOUT });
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

async function theFirstDayOffersAnAim(): Promise<void> {
  const view = mount({ plan: [], offers: OFFERS });
  try {
    const ask = () => view.host.querySelector('[aria-label="What do you want to get better at?"]');
    await until(() => ask() !== null, 'With no aim the plan offers one');
    assert([...view.host.querySelectorAll('.home-plan__idea')].map(each => each.textContent).join('|') === 'OQuery planner10 reviews, 1 mergedChoose|Omirror9 reviewsChoose',
      `The two areas the user works in most: ${[...view.host.querySelectorAll('.home-plan__idea')].map(each => each.textContent).join('|')}`);
    button('Choose Query planner', view.host).click();
    const dialog = () => element<HTMLDialogElement>('dialog[open]', view.host, 'The aim opens');
    await until(() => view.host.querySelectorAll('.aim-parts > li:not(.is-add)').length === 6, 'The suggested parts arrive');
    assert(view.asked.join() === 'owner/query-engine:planner Know everything about the query planner', `The model was asked once: ${view.asked.join()}`);
    button('Remove Limits', dialog()).click();
    await settle();
    button('Add', dialog()).click();
    await settle();
    const name = element<HTMLInputElement>('.aim-parts input', dialog());
    changeInput(name, 'Subqueries');
    name.form?.requestSubmit();
    await settle();
    changeInput(element<HTMLInputElement>('input[maxlength="120"]', dialog()), 'Be the person to ask about the planner');
    await settle();
    button('Save', dialog()).click();
    await until(() => view.host.querySelector('dialog') === null, 'Saved, the dialog closes');
    const names = ['Filter pushdown', 'Join order', 'Cost estimates', 'Sort order', 'Window functions'];
    assert(JSON.stringify(view.saves) === JSON.stringify([[[{ area: 'owner/query-engine:planner', sentence: 'Be the person to ask about the planner',
      parts: [...names.map(each => ({ name: each, paths: [each] })), { name: 'Subqueries', paths: [] }] }], [], true]]), `It saves what the user left: ${JSON.stringify(view.saves)}`);
    button('Not now', view.host).click();
    await settle();
    assert(ask() === null, 'Not now puts the offer away');
  }
  finally { view.dispose(); }
}

async function offersThePicksAreaAsOneMoreAim(): Promise<void> {
  const view = mount({ plan: [AIM], offers: OFFERS.slice(1) });
  try {
    await until(() => view.host.querySelector('.home-plan__offer') !== null, 'A pick outside the aims offers its area');
    assert(text(view.host, '[aria-label="Outside your aims"] .home-plan__head') === 'Outside your aims' && text(view.host, '.home-plan__offer p') === 'Make mirror an aim?9 reviews in the last two weeks',
      `It says which area, and what the user did there: ${text(view.host, '.home-plan__offer')}`);
    button('No', view.host).click();
    await settle();
    assert(view.host.querySelector('.home-plan__offer') === null, 'No puts it away');
  }
  finally { view.dispose(); }
}

export const run = () => runScenarios([
  ['leads with the pick and its plan', leadsWithThePickAndItsPlan],
  ['a step takes the card', aStepTakesTheCard],
  ['folds hold the long parts', foldsHoldTheLongParts],
  ['fits a narrow window', fitsANarrowWindow],
  ['stands alone without a plan', standsAloneWithoutAPlan],
  ['says why and where to start once written', saysWhyAndWhereToStartOnceWritten],
  ['ends with what the day gave', endsWithWhatTheDayGave],
  ['the first day offers an aim', theFirstDayOffersAnAim],
  ['offers the pick’s area as one more aim', offersThePicksAreaAsOneMoreAim],
]);

let shown: View | null = null;

/** Leaves one state on screen for a screenshot. */
export async function preview(name: 'day' | 'open' | 'piece' | 'running' | 'narrow' | 'first' | 'outside' | 'aim' | 'finished'): Promise<void> {
  shown?.dispose();
  shown = mount({ width: name === 'narrow' ? 440 : 912, tasks: name === 'running' ? [REVIEWING] : [], about: name === 'running' || name === 'first' ? {} : ABOUT,
    ...name === 'first' || name === 'aim' ? { plan: [], offers: OFFERS } : name === 'outside' ? { plan: [AIM], offers: OFFERS.slice(1) } : name === 'finished' ? FINISHED : {} });
  await settle();
  await settle();
  if (name === 'aim') button('Choose Query planner', shown.host).click();
  if (name === 'piece') step(shown.host, PIECE.title).click();
  if (name === 'open') shown.host.querySelectorAll<HTMLButtonElement>('.home-fold__row, .home-plan__bar').forEach(each => each.click());
  await settle();
  await settle();
}
