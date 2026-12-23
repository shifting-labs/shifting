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
import { AgentHomeView } from '../../agents/AgentHome';
import AttentionList from '../AttentionList';
import { pullRequestItem, type AttentionItem } from '../attention';
import { holdAttentionPrs } from '../attentionPrs';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { AgentReviewDto } from '../../pulls/agent-review/contracts';
import { reviewFixture, runningReviewFixture } from '../../pulls/agent-review/fixtures/review';
import { pr } from '../../pulls/fixtures/pullRequest';
import TodayList from '../TodayList';
import { todayKeys, type TodayScope } from '../today';
import type { TodayAgenda } from '../useTodayAgenda';
import type { AgendaDto, AgendaItemDto, ItemStartChoice, AgendaTargetDto, AimDto, PicksDto, PullRequestDto } from '../../types';
import { workspaceReviewTaskRoute } from '../../workspaces/model';
import { element, runScenarios, until, button as findButton } from '../../fixtures/harness';
import { PREVIEW_CATALOG } from '../../agents/fixtures/previewBridge';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { confirmStart, startItemFixture } from './startItem';

function assert(condition: boolean, message: string): void {
  if (!condition) throw new Error(message);
}

const target = (kind: AgendaTargetDto['kind'], extra: Partial<AgendaTargetDto>): AgendaTargetDto =>
  ({ kind, workspaceId: 'ws1', repo: null, number: null, id: null, connectionId: null, cloudId: null, ...extra });

const pick = (ref: string, extra: Partial<AgendaItemDto>): AgendaItemDto => ({
  ref, reason: 'asked', action: 'review', title: ref, why: '', at: null, workspaceId: 'ws1', target: target('WORK', { id: ref }), where: null,
  area: 'owner/repo:plugin/storage', size: 'M', upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null, finish: null, ...extra,
});

// The design's sample day: a re-review, the user's approved change, a focus pick, an explore pick, and an Epic's next item.
const ITEMS: AgendaItemDto[] = [
  pick('pr:owner/repo#34', { action: 're_review', title: 'Evict stale snapshot entries from the metadata cache', why: 'riley pushed 3 commits since your review',
    at: '2026-10-14T09:00:00Z', target: target('PULL', { repo: 'owner/repo', number: 34, id: '34' }) }),
  pick('pr:owner/gateway#612', { reason: 'unfinished', action: 'merge', title: 'Route reads by client tags', why: 'Approved, and checks pass', size: 'S',
    workspaceId: null, area: 'owner/gateway', target: target('PULL', { repo: 'owner/gateway', number: 612, id: '612', workspaceId: null }) }),
  pick('pr:owner/repo#41', { reason: 'focus', title: 'Parallelize manifest reads in storage plugins', why: 'In plugin/storage, your busiest area', size: 'L',
    target: target('PULL', { repo: 'owner/repo', number: 41, id: '41' }) }),
  pick('pr:owner/repo#57', { reason: 'explore', explore: 'sibling', title: 'Fix the cache key for views', why: '40 lines in plugin/metastore, next to your storage work', size: 'S',
    area: 'owner/repo:plugin/metastore', target: target('PULL', { repo: 'owner/repo', number: 57, id: '57' }) }),
  pick('work:w22', { reason: 'unfinished', action: 'start', title: 'Expose snapshot id in table metadata', why: 'Next in Snapshot metadata', size: null,
    where: 'Snapshot metadata · 3/6', area: null }),
];

const AGENDA: AgendaDto = {
  day: '2026-10-16', generatedAt: '2026-10-16T09:02:00Z', items: ITEMS, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {},
  calendar: { state: 'used', busyHours: 5.5, allDay: false, busy: [{ from: '10:00', to: '12:30' }, { from: '15:00', to: '18:00' }],
    free: [{ from: '09:00', to: '10:00' }, { from: '12:30', to: '15:00' }] },
};

// A drafted lesson of about 140 characters on a finish from minutes ago, and a longer kept one in plugin/storage: real-length text.
const DRAFT = 'Read snapshot ids from committed table metadata, never from the staged manifest copy, since a concurrent commit can replace it mid-read.';
const KEPT = 'Close every manifest reader in a finally block; a leaked reader keeps the snapshot pinned and blocks expiry for the whole catalog afterwards.';
const minutesAgo = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
const LESSONS = (): AgendaDto => ({
  ...AGENDA,
  items: [{ ...ITEMS[0], status: 'done', doneText: 'Merged', doneAt: minutesAgo(3), finish: { kind: 'shipped', effort: 7, lines: 420, rounds: 2, repairs: 1, daysOpen: 9,
    unblocked: null, area: { key: 'owner/repo:plugin/storage', before: 40, added: 7, level: 'regular', levelChanged: false }, story: [] } }, ...ITEMS.slice(1)],
  lesson: { subject: 'owner/repo#34', text: DRAFT, state: 'drafted' },
  lessons: { 'owner/repo:plugin/storage': { text: KEPT, from: '#12', at: '2026-10-13T12:00:00Z' } },
});

const ATTENTION: AttentionItem[] = [34, 48].map(number => pullRequestItem(pr({
  id: number, repo: 'owner/repo', number, title: number === 34 ? 'Evict stale snapshot entries from the metadata cache' : 'Bound the catalog cache by bytes',
  author: 'riley', createdAt: '2026-10-10T00:00:00Z', updatedAt: '2026-10-15T00:00:00Z',
}), 'assigned', 'ws1'));

type Mounted = { host: HTMLElement; marks: [string, string | null][]; starts: string[]; opened: string[]; render: (agenda: AgendaDto) => void; dispose: () => void };

const settle = () => new Promise(resolve => setTimeout(resolve, 30));

/** One Today 420 px wide, over the Needs attention list that wears its Today tags. */
function mount(scope: TodayScope, agenda: AgendaDto = AGENDA, start: TodayAgenda['start'] = async () => {}): Mounted {
  const host = document.createElement('div');
  host.style.cssText = 'position:relative;left:0;top:0;transform:none;width:420px;max-height:none;padding:14px 16px;';
  document.body.append(host);
  const root = createRoot(host);
  const marks: [string, string | null][] = [];
  const starts: string[] = [];
  const opened: string[] = [];
  const bridge = window as unknown as { bridge: Record<string, unknown> };
  bridge.bridge = { ...bridge.bridge, ...startItemFixture('ws1'), openedPick: async (ref: string) => { opened.push(ref); },
    findStoredPullRequest: async (repo: string, number: number) => pr({ id: number, repo, number, draft: number === 57 }), onPullRequestsSynced: () => () => {},
    getWorkspace: async () => ({ hostingServer: { provider: 'GITHUB' } }) };
  const render = (value: AgendaDto) => {
    const today: TodayAgenda = {
      agenda: scope === 'workspace' ? { ...value, items: value.items.filter(item => item.workspaceId === 'ws1') } : value, error: null,
      mark: (ref, mark) => { marks.push([ref, mark]); }, gotIt: () => {}, start: (ref, choice) => { starts.push(ref); return start(ref, choice); }, hold: async () => {}, reload: () => {},
    };
    flushSync(() => root.render(<>
      <TodayList today={today} scope={scope} />
      <AttentionList candidates={ATTENTION} handled={{}} viewerLogin="viewer" onHandledChange={() => {}} onOpen={() => {}} todayKeys={todayKeys(today.agenda)} />
    </>));
  };
  render(agenda);
  return { host, marks, starts, opened, render, dispose: () => { flushSync(() => root.unmount()); host.remove(); } };
}

const button = (host: HTMLElement, label: string) => findButton(label, host);
const cards = (host: HTMLElement) => [...host.querySelectorAll<HTMLElement>('.today .assistant-card')];

/** Opens a pick as the list's one card from its line, unless it is the card already. */
function show(host: HTMLElement, ref: string): HTMLElement {
  const row = host.querySelector<HTMLButtonElement>(`.pick-row[data-pick="${ref}"]`);
  if (row !== null) flushSync(() => row.click());
  return element<HTMLElement>(`.assistant-card[data-pick="${ref}"]`, host, `${ref} opens as the card`);
}

function zoomed(run: () => void): unknown[] {
  const seen: unknown[] = [];
  const listener = (event: Event) => { seen.push((event as CustomEvent).detail); };
  window.addEventListener('shifting:zoom-reference', listener);
  try { run(); }
  finally { window.removeEventListener('shifting:zoom-reference', listener); }
  return seen;
}

async function picksAreCardsThatFit(): Promise<void> {
  const view = mount('global');
  try {
    assert(cards(view.host).length === 1 && view.host.querySelectorAll('.pick-row').length === 4, `One pick shows as a card, the other four as lines: ${cards(view.host).length}`);
    const rows = [...view.host.querySelectorAll('.pick-row__sub')].map(row => row.textContent);
    // The repository's avatar, here its initial while no image loads, stands for the owner.
    assert(rows[0] === 'Unfinished · Ogateway#612 · Approved, and checks pass' && view.host.querySelector('.pick-row__sub > .repo-avatar[aria-label="owner/gateway"]') !== null,
      `A line says its kind, key and why: ${rows[0]}`);
    const first = show(view.host, ITEMS[0].ref);
    assert(first.querySelector('.pick-why')?.textContent === ITEMS[0].why, 'A pick says why without opening');
    assert(first.querySelector('.assistant-card__side')?.textContent?.startsWith('waiting ') === true, 'An ask says how long someone waited');
    const kinds: (string | null | undefined)[] = [];
    const subjects: (string | null | undefined)[] = [];
    const openPr: boolean[] = [];
    for (const item of ITEMS) {
      const card = show(view.host, item.ref);
      await settle();
      kinds.push(card.querySelector('.assistant-state')?.textContent);
      subjects.push(card.querySelector('.assistant-card__line [role="img"]')?.getAttribute('aria-label'));
      openPr.push([...card.querySelectorAll('button')].some(each => each.textContent === 'Open PR'));
      assert(item.reason === 'asked' || !card.querySelector('.assistant-card__side')?.textContent?.includes('waiting'), 'Only an ask says how long someone waited');
    }
    assert(JSON.stringify(kinds) === '["Re-review","Unfinished","Your focus","Explore","Unfinished"]', `Each pick's badge says what it is: ${JSON.stringify(kinds)}`);
    assert(JSON.stringify(subjects) === '["Open pull request","Open pull request","Open pull request","Draft pull request","Work item"]',
      `Each pick's line opens with what it is and, for a pull request, its state: ${JSON.stringify(subjects)}`);
    assert(openPr.join() === 'true,false,true,true,false', 'Only a pick whose button acts in place, such as Review, also offers Open PR');
    const shown = [show(view.host, ITEMS[0].ref)];
    const opened = zoomed(() => button(shown[0], 'Open PR').click());
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'pull', repo: 'owner/repo', number: 34, workspaceId: 'ws1' }]), `Open PR opens the pull request: ${JSON.stringify(opened)}`);
    assert(view.marks.length === 0 && view.starts.length === 0, 'Opening marks and starts nothing');
    assert(JSON.stringify(view.opened) === JSON.stringify([ITEMS[0].ref]), `Opening tells the picks which one, once: ${JSON.stringify(view.opened)}`);

    const long = 'Migrate every connector to a shared context and keep the old settings readable '.repeat(3);
    view.render({ ...AGENDA, items: ITEMS.map((item, index) => index === 2 ? { ...item, title: long, where: `${long}· 0/8` } : item) });
    const card = show(view.host, ITEMS[2].ref);
    assert(card.scrollWidth <= card.clientWidth + 1 && view.host.scrollWidth <= view.host.clientWidth + 1,
      `A long title wraps inside its card at 420px: ${card.clientWidth} of ${card.scrollWidth}`);
    const title = element<HTMLElement>('.pick-title', card, 'Missing the long title');
    assert(title.getBoundingClientRect().height <= 42, `A title stops at two lines: ${title.getBoundingClientRect().height}px`);

    // A long day: the count closes set aside picks too, like the Today pill, and the segments narrow so Why these stays inside 420px.
    view.render({ ...AGENDA, items: Array.from({ length: 20 }, (_, index) => ({ ...ITEMS[index % ITEMS.length], ref: `pick-${index}`,
      status: index < 4 ? 'done' as const : index < 17 ? 'tomorrow' as const : 'open' as const })) });
    const progress = element<HTMLElement>('.today-progress', view.host, 'Missing the header progress');
    assert(progress.textContent === '17/20' && progress.title === '4 done · 13 set aside · 3 open', `The header counts what is no longer open: ${progress.textContent} (${progress.title})`);
    const why = button(view.host, 'Why these').getBoundingClientRect();
    const head = element<HTMLElement>('.today-head', view.host, 'Missing the header').getBoundingClientRect();
    assert(why.right <= head.right + 1 && why.width >= 60, `Why these fits the header: ${why.right} of ${head.right}, ${why.width}px wide`);

    // A large finish from minutes ago: its card, story and the area it grew, still inside 420px.
    const minutesAgo = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();
    view.render({ ...AGENDA, items: [{ ...ITEMS[0], status: 'done', doneText: 'Merged', doneAt: minutesAgo(3), finish: { kind: 'shipped', effort: 12, lines: 2400, rounds: 3,
      repairs: 2, daysOpen: 40, unblocked: null, area: { key: `owner/repo:${'plugin/storage-with-a-very-long-folder-name/'.repeat(3)}`, before: 118, added: 12, level: 'go_to',
        levelChanged: true }, story: ['opened', 'round', 'round', 'round', 'round', 'round', 'merged'].map((kind, index) => ({ kind: kind as 'opened' | 'round' | 'merged',
        at: minutesAgo((7 - index) * 60 * 24), round: kind === 'round' ? index : 0 })) } }, ...ITEMS.slice(1)] });
    const done = element<HTMLElement>('.assistant-card.is-done', view.host, 'A recent large finish shows its card');
    assert(done.querySelectorAll('.done-story__node').length === 7 && done.querySelector('.done-area__level')?.textContent === 'Go-to', 'The card tells the story and the new level');
    assert(done.scrollWidth <= done.clientWidth + 1 && view.host.scrollWidth <= view.host.clientWidth + 1,
      `The finish card fits 420px: ${done.clientWidth} of ${done.scrollWidth}`);
  }
  finally { view.dispose(); }
}

async function marksWithoutOpening(): Promise<void> {
  const view = mount('global');
  try {
    const opened = zoomed(() => {
      button(show(view.host, ITEMS[1].ref), 'Tomorrow').click();
      button(show(view.host, ITEMS[2].ref), 'Less like this').click();
    });
    assert(opened.length === 0, 'Marking must not open the item');
    view.render({ ...AGENDA, items: ITEMS.map(item => item.ref === 'pr:owner/gateway#612' ? { ...item, status: 'tomorrow' as const, byYou: true } : item) });
    const line = element<HTMLElement>('.pick-line.is-tomorrow', view.host, 'A pick set aside stays as a line');
    assert(line === view.host.querySelectorAll('.today-picks__item')[1].firstElementChild, 'The line keeps the pick\'s place');
    button(line, 'Undo').click();
    assert(JSON.stringify(view.marks) === JSON.stringify([['pr:owner/gateway#612', 'TOMORROW'], ['pr:owner/repo#41', 'LESS'], ['pr:owner/gateway#612', null]]),
      `Marks must reach the list: ${JSON.stringify(view.marks)}`);
  }
  finally { view.dispose(); }
}

async function startsWorkFromItsPick(): Promise<void> {
  let refuse = true;
  const started = { ...AGENDA, items: ITEMS.map(item => item.ref === 'work:w22' ? { ...item, status: 'done' as const, doneText: 'Started' } : item) };
  const view = mount('global', AGENDA, async (_ref, choice) => {
    if (refuse) throw new Error("The development agent isn't ready; check Settings → Models");
    assert(choice.itemSettings.completionRule === 'ACCEPTED_RESULT' && choice.itemSettings.closeRule === null && choice.itemSettings.updates === null, 'Local work waits for acceptance without remote actions');
    view.render(started);
  });
  try {
    const startButton = () => button(show(view.host, 'work:w22'), 'Start');
    const opened = zoomed(() => startButton().click());
    await until(() => view.host.textContent?.includes('Finish local work') === true, 'Only local completion choices are shown');
    assert(view.starts.length === 0 && !view.host.querySelector('.start-item__updates'), 'A local item stays private until confirmation');
    await confirmStart(view.host);
    await settle();
    assert(opened.length === 0 && JSON.stringify(view.starts) === '["work:w22"]', `Start begins the task without opening the item: ${JSON.stringify(view.starts)}`);
    const refusal = view.host.querySelector('.pick-refusal');
    assert(refusal?.textContent === "The development agent isn't ready; check Settings → Models", `What refused it shows in the pick: ${refusal?.textContent}`);
    refuse = false;
    startButton().click();
    await until(() => view.host.textContent?.includes('Finish local work') === true, 'Retry opens the settings');
    select('Finish local work', 'ACCEPTED_RESULT');
    await settle();
    await confirmStart(view.host);
    await settle();
    assert(view.host.querySelector('[data-pick="work:w22"]') === null && view.host.querySelector('.pick-line.is-done')?.textContent?.includes('Started') === true
      && cards(view.host).length === 1, 'Once started, the pick reads done as a line and the next open pick is the card');
  }
  finally { view.dispose(); }
}

function select(label: string, value: string): void {
  const field = [...document.querySelectorAll<HTMLSelectElement>('dialog label select')].find(each => each.parentElement?.querySelector('span')?.textContent === label);
  if (!field) throw new Error(`Missing field ${label}`);
  field.value = value;
  field.dispatchEvent(new Event('change', { bubbles: true }));
}

function sourcePick(jira: boolean) {
  return pick(jira ? 'jira:cloud:1' : 'issue:ws1:owner/repo#7', {
    action: 'start', title: 'Keep the selected filters when the results refresh', workspaceId: jira ? null : 'ws1',
    target: jira ? target('JIRA', { id: '1', workspaceId: null, cloudId: 'cloud', connectionId: 'site' }) : target('ISSUE', { repo: 'owner/repo', number: 7 }),
  });
}

function mountSource(jira: boolean, choices: ItemStartChoice[]) {
  const item = sourcePick(jira);
  const view = mount('global', { ...AGENDA, items: [item] }, async (_ref, choice) => { choices.push(choice); });
  window.bridge.itemStartOptions = async () => ({ kind: jira ? 'JIRA' : 'ISSUE', sourceId: item.ref, label: jira ? 'DEMO-7' : 'owner/repo#7',
    workspaceId: item.workspaceId, revision: null, completionRule: 'MERGED_DELIVERY', closeRule: null });
  window.bridge.listWorkspaces = async () => [workspaceFixture({ id: 'ws1' }), workspaceFixture({ id: 'ws2', name: 'Web', monitoredRepo: 'web' })];
  window.bridge.getModelSettings = async workspaceId => ({ ...PREVIEW_CATALOG, providers: [...PREVIEW_CATALOG.providers,
    { ...PREVIEW_CATALOG.providers[0], id: 'claude', label: 'Claude', workspaceId, selectedEffort: 'medium' }] });
  button(show(view.host, item.ref), 'Start').click();
  return view;
}

async function configuresRemoteSources() {
  for (const jira of [true, false]) {
    const choices: ItemStartChoice[] = [];
    const view = mountSource(jira, choices);
    try {
      await until(() => view.host.querySelector('dialog[open] select') !== null, 'Start opens settings');
      if (jira) {
        assert(button(view.host, 'Start task').disabled && view.starts.length === 0, 'No repository is silently chosen for a ticket');
        button(view.host, 'Cancel').click();
        await settle();
        assert(view.starts.length === 0 && !view.host.querySelector('dialog'), 'Cancel has no side effects');
        button(view.host, 'Start').click();
        await until(() => view.host.querySelector('dialog[open] select') !== null, 'The dialog opens again');
        select('Workspace', 'ws2');
      }
      await until(() => view.host.querySelector('dialog .sh-button--primary:enabled') !== null, 'The workspace agent can start');
      const checks = view.host.querySelectorAll<HTMLInputElement>('dialog input[type=checkbox]');
      assert(checks[0].checked === jira && !checks[1].checked, 'Jira keeps its publication default and issue comments are opt-in');
      checks[0].click();
      checks[1].click();
      select('Agent provider', 'claude');
      await settle();
      select('Automation', 'CI_FIX');
      select(jira ? 'Move ticket to Done' : 'Close issue', 'AUTO');
      await settle();
      const last = element<HTMLInputElement>('dialog section label:last-child input', view.host);
      assert(!last.checked, 'Abandoned PRs do not close work by default');
      if (jira) last.click();
      await confirmStart(view.host);
      await until(() => choices.length === 1, 'Only confirmation submits the selection');
      const [choice] = choices;
      assert(choice.workspaceId === (jira ? 'ws2' : 'ws1') && choice.laneId === 'claude' && choice.effort === 'medium' && choice.automation.level === 'CI_FIX'
        && choice.itemSettings.closeRule?.mode === 'AUTO' && !!choice.itemSettings.closeRule.includeUnmerged === jira && choice.itemSettings.updates?.commentOnPublish === !jira && choice.itemSettings.updates.commentOnClose,
        `Start binds the chosen agent, workspace and source actions: ${JSON.stringify(choice)}`);
    }
    finally { view.dispose(); }
  }
}

async function upNextAndCaughtUp(): Promise<void> {
  const next = pick('pr:owner/repo#48', { title: 'Bound the catalog cache by bytes', why: 'alex asked for your review', upNextOf: 'pr:owner/repo#34',
    target: target('PULL', { repo: 'owner/repo', number: 48, id: '48' }) });
  const finished = [{ ...ITEMS[0], status: 'done' as const, doneText: 'Review submitted' }, next, ...ITEMS.slice(1)];
  const view = mount('global', { ...AGENDA, items: finished });
  try {
    const label = element<HTMLElement>('.today-pick__label', view.host, 'An Up next says so above its card');
    assert(label.textContent === 'Up nextsame area as #34', `Up next names the finish it followed: ${label.textContent}`);
    assert(view.host.querySelectorAll('.today-picks__item')[1].querySelector('.today-pick.is-up-next') !== null, 'Up next sits right under the pick it followed');
    const card = element<HTMLElement>('.today-pick.is-up-next .assistant-card', view.host, 'The Up next card');
    const words = element<HTMLElement>('.today-pick__label-name', label, 'The Up next words');
    assert(words.getBoundingClientRect().bottom <= card.getBoundingClientRect().top,
      `The card leaves the Up next label whole: ${words.getBoundingClientRect().bottom} > ${card.getBoundingClientRect().top}`);
    const marked = [...view.host.querySelectorAll<HTMLElement>('.atn-section .item-row')].map(each => each.querySelector('.today-tag') !== null);
    assert(JSON.stringify(marked) === JSON.stringify([false, true]), `Only an open pick also in Needs attention wears the Today tag: ${JSON.stringify(marked)}`);
    view.render({ ...AGENDA, items: finished.map((item, index) => ({ ...item, status: index === 3 ? 'tomorrow' as const : 'done' as const })) });
    const caught = element<HTMLElement>('.today-caught', view.host, 'A list with nothing open ends in All caught up');
    assert(caught.textContent === 'All caught up51', `All caught up counts what got done and what waits: ${caught.textContent}`);
  }
  finally { view.dispose(); }
}

async function sheetChangesThePicks(): Promise<void> {
  let picks: PicksDto = { aims: [{ area: 'owner/repo:plugin/storage', sentence: 'Know storage well', parts: [] }], personalized: true, areas: [
    { key: 'owner/repo:plugin/storage', folder: 'plugin/storage', name: 'Storage plugins', muted: false },
    { key: 'owner/repo:docs', folder: 'docs', name: null, muted: false },
    { key: 'owner/repo:core/planner', folder: 'core/planner', name: null, muted: true },
  ], less: [{ ref: 'pr:owner/repo#590', title: 'Bump client dependencies', area: 'owner/repo:build', at: '2026-10-15T00:00:00Z' }],
  resting: ['owner/repo:plugin/metastore'] };
  const calls: string[] = [];
  const answer = async () => picks;
  const bridge = window as unknown as { bridge: Record<string, unknown> };
  bridge.bridge = { ...bridge.bridge, getPicks: answer,
    savePicks: async (aims: AimDto[], muted: string[], personalized: boolean) => {
      calls.push(`save ${aims.map(aim => aim.sentence).join('+')}|${muted.join('+')}|${personalized}`);
      picks = { ...picks, personalized, areas: picks.areas.map(area => ({ ...area, muted: muted.includes(area.key) })) };
      return picks;
    },
    undoLess: async (ref: string) => { calls.push(`undo ${ref}`); picks = { ...picks, less: [] }; return picks; },
    resetPicks: async () => { calls.push('reset'); return picks; } };
  const view = mount('global');
  try {
    button(view.host, 'Why these').click();
    await settle();
    const sheet = element<HTMLElement>('[role="dialog"][aria-label="Aims and picks"]', document.body, 'Why these opens the sheet over the window');
    assert(sheet.textContent?.includes('Yours, close to done') === true && !sheet.textContent.includes('Someone waits on you'),
      'The sheet says the three reasons in plain words; what asks something of the user waits in Decide');
    const points = element<HTMLDetailsElement>('.picks-sheet__points', sheet, 'The sheet has the points behind the reasons');
    assert(!points.open, 'The points start folded, so the controls stay near the top');
    flushSync(() => element<HTMLElement>('summary', points, 'The points open from their name').click());
    await settle();
    assert(points.open && points.querySelectorAll('.picks-sheet__point').length === 11, 'Opened, the points list every fact');
    assert(points.querySelector('.picks-sheet__point')?.textContent === 'The next ready item of an Epic30', 'Each fact says its points');
    assert(sheet.scrollWidth <= sheet.clientWidth, 'The points fit the sheet without a sideways scroll');
    assert(sheet.textContent?.includes('Explore resting in plugin/metastore') === true, 'An area resting from explore picks is listed with what was learned');
    assert([...sheet.querySelectorAll('.picks-sheet__area-path')].map(each => each.textContent).join() === 'docs,core/planner', 'An aim is not one of the areas to mute');
    flushSync(() => [...sheet.querySelectorAll<HTMLButtonElement>('.picks-sheet__chip')][0].click());
    await settle();
    flushSync(() => button(sheet, 'Undo').click());
    await settle();
    flushSync(() => button(sheet, 'Personalized picks').click());
    await settle();
    assert(sheet.querySelectorAll('.picks-sheet__off').length === 2, 'With personal picks off, Focus and Explore say Off');
    assert(JSON.stringify(calls) === JSON.stringify(['save Know storage well|owner/repo:core/planner+owner/repo:docs|true', 'undo pr:owner/repo#590',
      'save Know storage well|owner/repo:docs+owner/repo:core/planner|false']), `The sheet's changes reach the backend: ${JSON.stringify(calls)}`);
    sheet.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    assert(document.querySelector('.picks-sheet') === null, 'Esc closes the sheet');
  }
  finally { view.dispose(); }
}

function setValue(field: HTMLTextAreaElement, value: string): void {
  Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')?.set?.call(field, value);
  field.dispatchEvent(new Event('input', { bubbles: true }));
}

async function keepsEditsAndDiscardsTheDraftedLesson(): Promise<void> {
  const calls: string[] = [];
  const bridge = window as unknown as { bridge: Record<string, unknown> };
  bridge.bridge = { ...bridge.bridge, keepLesson: async (keep: boolean, text: string | null) => {
    calls.push(keep ? `keep ${text}` : 'discard');
    return { subject: 'owner/repo#34', text: text ?? DRAFT, state: keep ? 'kept' : 'discarded' };
  } };
  const view = mount('global', LESSONS());
  const done = () => element<HTMLElement>('.assistant-card.is-done', view.host, 'The fresh finish shows its card');
  try {
    for (const width of ['420px', '760px']) {
      view.host.style.width = width;
      assert(element('.done-lesson__text', done()).textContent === DRAFT, 'The done card shows the drafted lesson');
      assert(done().scrollWidth <= done().clientWidth + 1 && view.host.scrollWidth <= view.host.clientWidth + 1, `The draft wraps inside its card at ${width}`);
      show(view.host, ITEMS[2].ref);
      const line = element<HTMLElement>('.pick-lesson', view.host, 'A pick in the area recalls its kept lesson');
      const text = element<HTMLElement>('.pick-lesson__text', line);
      assert(line.getBoundingClientRect().height <= 18, `The kept lesson stays one line at ${width}: ${line.getBoundingClientRect().height}px`);
      assert(text.scrollWidth > text.clientWidth, `A long kept lesson is clamped at ${width}`);
      assert(line.title === `${KEPT}\nkept from #12 · Oct 13`, `Its tooltip has the whole lesson and where it came from: ${line.title}`);
    }
    view.host.style.width = '420px';
    flushSync(() => button(done(), 'Edit').click());
    const field = element<HTMLTextAreaElement>('.done-lesson__input', done(), 'Edit opens the lesson in a field');
    assert(field.value === DRAFT, 'The field starts with the draft');
    assert(field.getBoundingClientRect().height <= 46, `The field grows to two lines at most: ${field.getBoundingClientRect().height}px`);
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    assert(done().querySelector('.done-lesson__input') === null && calls.length === 0, 'Esc goes back to the draft and keeps nothing');
    flushSync(() => button(done(), 'Edit').click());
    const short = element<HTMLTextAreaElement>('.done-lesson__input', done());
    setValue(short, 'Close every reader you open.');
    await settle();
    assert(short.getBoundingClientRect().height <= 28, `A short lesson is one line tall: ${short.getBoundingClientRect().height}px`);
    flushSync(() => button(done(), 'Save').click());
    await settle();
    assert(JSON.stringify(calls) === JSON.stringify(['keep Close every reader you open.']), `Save keeps the lesson in the user's words: ${JSON.stringify(calls)}`);
    const kept = element<HTMLElement>('.done-lesson__kept', done(), 'A kept lesson stays as a gain row');
    assert(kept.textContent === 'Lesson kept from #34', `The row says where it came from: ${kept.textContent}`);
    view.render(LESSONS());
    await settle();
    flushSync(() => button(done(), 'Discard').click());
    await settle();
    assert(calls[1] === 'discard' && done().querySelector('.done-lesson, .done-lesson__kept') === null, 'Discard leaves nothing behind');
  }
  finally { view.dispose(); }
}

async function rerunsChecksAndOpensFromItsTitle(): Promise<void> {
  const failing = pick('pr:owner/repo#70', { reason: 'unfinished', action: 'rerun', title: 'Retry deletes with the write limit', why: '3 checks failed on your last push',
    target: target('PULL', { repo: 'owner/repo', number: 70, id: '70' }) });
  const view = mount('global', { ...AGENDA, items: [failing] });
  const reruns: unknown[][] = [];
  const bridge = window as unknown as { bridge: Record<string, unknown> };
  bridge.bridge = { ...bridge.bridge, rerunFailedPrChecks: async (...args: unknown[]) => { reruns.push(args); } };
  try {
    const card = cards(view.host)[0];
    const opened = zoomed(() => {
      element<HTMLElement>('.pick-open', card, 'The title is a button').click();
      element<HTMLElement>('.pick-number', card, 'The number is a button').click();
    });
    assert(opened.length === 2 && JSON.stringify(opened[1]) === JSON.stringify({ kind: 'pull', repo: 'owner/repo', number: 70, workspaceId: 'ws1' }),
      `The title and the number open the pull request: ${JSON.stringify(opened)}`);
    const number = element<HTMLElement>('.pick-number', card, 'The number shows');
    const line = element<HTMLElement>('.assistant-card__line', card, 'The kind line shows');
    assert(line.getBoundingClientRect().height <= 20 && getComputedStyle(number).borderTopWidth === '0px',
      `The number reads as a link on the kind's line: ${line.getBoundingClientRect().height}px, border ${getComputedStyle(number).borderTopWidth}`);
    const rerun = button(card, 'Rerun checks');
    const none = zoomed(() => rerun.click());
    await settle();
    assert(none.length === 0 && JSON.stringify(reruns) === JSON.stringify([['owner/repo', 70, 'ws1']]), `Rerun checks reruns them without opening: ${JSON.stringify(reruns)}`);
    const runs = element<HTMLElement>('[title="Its checks are rerunning."]', card, 'A Running badge says what runs');
    assert(runs.querySelector('.assistant-state__spin') !== null && rerun.disabled, 'The Running badge spins while its checks rerun');
  }
  finally { view.dispose(); }
}

const reviewOf34 = (overrides: Partial<AgentReviewDto> = {}): AgentReviewDto =>
  reviewFixture({ ...overrides, id: 'review-34', workspaceId: 'ws1', repo: 'owner/repo', number: 34 });

const reviewTask = (status: RunningTask['status']): RunningTask => ({ id: 'task-review-34', workspaceId: 'ws1', title: ITEMS[0].title, repository: 'owner/repo',
  kind: 'REVIEW', targetId: 'review-34', status, startedAt: new Date().toISOString(), expiresAt: status === 'RUNNING' ? null : new Date(Date.now() + 60_000).toISOString(),
  pullRequestNumber: 34, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false });

/** Review starts the agent review from the card, which works in amber until it ends; an open review behind new commits runs again on them. */
async function reviewStartsFromItsPick(): Promise<void> {
  const previous = (window as unknown as { bridge: Record<string, unknown> }).bridge;
  const started: unknown[][] = [];
  const updated: string[] = [];
  let answer = reviewOf34(runningReviewFixture());
  let running: RunningTask[] = [];
  (window as unknown as { bridge: Record<string, unknown> }).bridge = { ...previous, listRunningTasks: async () => running,
    startAgentReview: async (...args: unknown[]) => { started.push(args); return answer; },
    updateAgentReview: async (id: string) => { updated.push(id); return reviewOf34(runningReviewFixture()); } };
  const view = mount('global');
  const hash = window.location.hash;
  const reread = async () => { window.dispatchEvent(new Event('focus')); await settle(); };
  try {
    const card = () => cards(view.host)[0];
    const plain = getComputedStyle(card()).backgroundColor;
    button(card(), 'Re-review').click();
    await settle();
    assert(JSON.stringify(started) === JSON.stringify([['ws1', 'owner/repo', 34]]) && updated.length === 0, `Re-review starts the review of its pull request: ${JSON.stringify(started)}`);
    const pills = () => [...card().querySelectorAll('.assistant-state')].map(pill => pill.textContent);
    assert(card().classList.contains('is-working') && pills().includes('Reviewing') && card().querySelector('.assistant-state__spin') !== null
      && getComputedStyle(card()).backgroundColor !== plain, `The card works at once: amber and a spinning Reviewing pill: ${card().className}`);

    running = [reviewTask('RUNNING')];
    await reread();
    assert(card().classList.contains('is-working'), 'The running list takes over from the click');
    const number = element('.pick-number', card());
    const fold = button(card(), 'Fold');
    assert(number.clientWidth >= number.scrollWidth && fold.getBoundingClientRect().right <= card().getBoundingClientRect().right,
      'The Reviewing badge leaves the pull request number and Fold visible inside the card');
    flushSync(() => fold.click());
    const folded = element<HTMLElement>(`.pick-row[data-pick="${ITEMS[0].ref}"]`, view.host, 'Fold leaves the working pick a line');
    const plainRow = element<HTMLElement>(`.pick-row[data-pick="${ITEMS[1].ref}"]`, view.host, 'The other picks stay lines');
    assert(cards(view.host).length === 0 && folded.classList.contains('is-working') && getComputedStyle(folded).backgroundColor !== getComputedStyle(plainRow).backgroundColor,
      `A folded pick keeps its yellow while its review runs: ${folded.className}`);
    show(view.host, ITEMS[0].ref);
    await settle();
    button(card(), 'Open review').click();
    assert(window.location.hash.replace(/^#/, '') === workspaceReviewTaskRoute('ws1', 'review-34').replace(/^#/, ''), `Open review opens the running review: ${window.location.hash}`);

    running = [reviewTask('COMPLETED')];
    await reread();
    assert(!card().classList.contains('is-working') && !pills().includes('Reviewing') && card().textContent?.includes('Re-review') === true,
      'Once its review ends, the card is a pick again');

    answer = reviewOf34({ observedHeadSha: 'e'.repeat(40) });
    button(card(), 'Re-review').click();
    await settle();
    assert(JSON.stringify(updated) === '["review-34"]' && card().classList.contains('is-working'), `An open review behind new commits runs again on them: ${JSON.stringify(updated)}`);
    running = [reviewTask('RUNNING')];
    await reread();
    running = [reviewTask('COMPLETED')];
    await reread();

    window.location.hash = hash;
    answer = reviewOf34();
    button(card(), 'Re-review').click();
    await settle();
    assert(window.location.hash.replace(/^#/, '') === workspaceReviewTaskRoute('ws1', 'review-34').replace(/^#/, '') && !card().classList.contains('is-working'),
      `With nothing new to review, Re-review opens the finished review: ${window.location.hash}`);
  }
  finally {
    view.dispose();
    window.location.hash = hash;
    (window as unknown as { bridge: Record<string, unknown> }).bridge = previous;
  }
}

/** The list is pushed whenever any pull request changes; a card reads its own row when it opens, and again only when that row changed. */
async function readsOnlyAChangedPullAgain(): Promise<void> {
  // The open card is about 34.
  const [own, other] = [34, 700].map(number => pr({ id: number, repo: 'owner/repo', number }));
  const listed = [own, other];
  holdAttentionPrs(listed, 'v1');
  const mounted = mount('global');
  try {
    await settle();
    const { bridge } = window;
    const reads: number[] = [];
    window.bridge = { ...bridge, findStoredPullRequest: (repo, number, route) => { reads.push(number); return bridge.findStoredPullRequest(repo, number, route); } };
    const readAfter = async (detail: PullRequestDto[]) => {
      reads.length = 0;
      window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail }));
      await settle();
      return [...new Set(reads)].join();
    };
    const same = await readAfter([...listed]);
    assert(same === '', `A push that changed no row since the card opened reads nothing again: ${same}`);
    const elsewhere = await readAfter([own, { ...other, ciStatus: 'FAILING' }]);
    assert(elsewhere === '', `A change to a pull request no card shows reads nothing again: ${elsewhere}`);
    const changed = await readAfter([{ ...own, ciStatus: 'FAILING' }, other]);
    assert(changed === '34', `A changed pull request is read again: ${changed}`);
    await readAfter([other]);
    const unlisted = await readAfter([other]);
    assert(unlisted === '34', `A pull request the list leaves out is always read again: ${unlisted}`);
  }
  finally {
    mounted.dispose();
    holdAttentionPrs([], null);
  }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([['reads only a changed pull request again', readsOnlyAChangedPullAgain], ['picks are cards that fit', picksAreCardsThatFit], ['marks without opening', marksWithoutOpening],
    ['starts work from its pick', startsWorkFromItsPick], ['configures remote sources', configuresRemoteSources], ['Up next and All caught up', upNextAndCaughtUp], ['the sheet changes the picks', sheetChangesThePicks],
    ['keeps, edits and discards the drafted lesson', keepsEditsAndDiscardsTheDraftedLesson], ['reruns checks and opens from its title', rerunsChecksAndOpensFromItsTitle],
    ['review starts from its pick', reviewStartsFromItsPick]]);
}

export function workspaceTodayFits(minimumWidth: number, besidePage: boolean): Promise<{ name: string; error?: string }[]> {
  return runScenarios([[`workspace Today fits at ${window.innerWidth}px`, async () => {
    const host = document.createElement('div');
    // Leave room for the app rail and the expanded repository sidebar.
    host.style.cssText = 'margin-left:460px;height:100vh';
    document.body.append(host);
    const root = createRoot(host);
    const today: TodayAgenda = {
      agenda: { ...AGENDA, items: [{ ...ITEMS[0], action: 'review' }, ...ITEMS.slice(2)] }, error: null,
      mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {},
    };
    try {
      flushSync(() => root.render(<AgentHomeView repository="owner/repo" workspaceId="ws1" laneId="codex" providers={[]} tasks={[]} models={[]}
        selection={null} draft="" blocker={null} onDraftChange={() => {}} onSelectProvider={() => {}} onSelectModel={() => {}} onCreate={() => {}}
        onOpenTask={() => {}} onOpenReview={() => {}} onShowAll={() => {}} today={today} />));
      await settle();
      const home = element('.agt-home', host);
      const card = element('.today--card', home);
      const pickCard = element('.assistant-card.is-pick', card);
      const line = element('.assistant-card__line', pickCard);
      assert((card.closest('.agt-today') !== null) === besidePage, 'Today is beside the page on wide windows and inline on narrow ones');
      assert(card.clientWidth >= minimumWidth, `Today is ${card.clientWidth}px wide, expected at least ${minimumWidth}px`);
      assert(line.getBoundingClientRect().left + line.scrollWidth <= pickCard.getBoundingClientRect().right,
        'The open pick’s metadata and fold button fit the card');
      assert(home.scrollWidth <= home.clientWidth + 1, 'Workspace Home fits without horizontal scrolling');

      element<HTMLButtonElement>('[aria-label="Fold Today"]', card).click();
      await settle();
      const icon = element<HTMLButtonElement>('.agt-today.is-folded [aria-label="Show Today"]', home, 'Folded, Today is an icon in the corner');
      assert(home.querySelector('.today--card') === null, 'Folded, Today draws no card');
      const iconBox = icon.getBoundingClientRect();
      assert(iconBox.width <= 32 && iconBox.right <= home.getBoundingClientRect().right, `The folded icon is ${iconBox.width}px wide, inside the page`);
      assert(home.scrollWidth <= home.clientWidth + 1, 'Folded Today fits without horizontal scrolling');
      icon.click();
      await settle();
      assert(home.querySelector('.today--card') !== null && window.localStorage.getItem('sh.home.todayFolded') === null, 'Show Today opens the card again');
    }
    finally {
      flushSync(() => root.unmount());
      host.remove();
      window.localStorage.removeItem('sh.home.todayFolded');
    }
  }]]);
}

let preview: Mounted | null = null;

/** Draws one Today over its Needs attention for a screenshot, the pick under review open as its card. */
export async function showPreview(scope: TodayScope | 'start'): Promise<void> {
  preview?.dispose();
  document.body.style.margin = '0';
  document.body.style.background = 'var(--background)';
  if (scope === 'start') {
    preview = mountSource(true, []);
    await until(() => document.querySelector('dialog[open] select') !== null, 'The workspace picker opens');
    select('Workspace', 'ws2');
    await until(() => document.querySelector('dialog .sh-button--primary:enabled') !== null, 'Agent settings load');
    select('Move ticket to Done', 'ASK');
    await settle();
    return;
  }
  // One pick is under review, so the amber working card shows beside the others.
  const bridge = window as unknown as { bridge: Record<string, unknown> };
  bridge.bridge = { ...bridge.bridge, listRunningTasks: async () => [{ ...reviewTask('RUNNING'), targetId: 'review-41', title: ITEMS[2].title, pullRequestNumber: 41 }] };
  // The global Today shows the lessons: a draft on a fresh finish, and the kept lesson on a storage pick.
  preview = mount(scope, scope === 'global' ? LESSONS() : AGENDA);
  show(preview.host, ITEMS[2].ref);
  // A hidden window paints no frames, so a timer lets layout settle instead.
  await new Promise(resolve => setTimeout(resolve, 50));
}
