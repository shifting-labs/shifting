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
import StarButton, { STARRED_FULL } from '../StarButton';
import StarredBox from '../StarredBox';
import type { ZoomedReference } from '../../githubReference';
import type { Bridge, StarCard, StarredList, StarredPage, WorkspaceDto } from '../../types';
import { assert, button, element, runScenarios, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { workspaceRoute } from '../../workspaces/model';
import '../../index.css';

const DAY = 86_400_000;
const ago = (days: number) => new Date(Date.now() - days * DAY).toISOString();
const star = (fields: Omit<StarredPage, 'starredAt' | 'openedAt'>, openedDaysAgo = 0): StarredPage =>
  ({ ...fields, starredAt: ago(20), openedAt: ago(openedDaysAgo) });

const pull = star({ key: 'pull:owner/repo#4821', target: { kind: 'pull', repo: 'owner/repo', number: 4821 }, title: 'Retry flaky checkout step',
  meta: 'owner/repo #4821', author: { login: 'octo', avatarUrl: null }, state: 'merged' });
const workspace = star({ key: 'workspace:w1', target: { kind: 'workspace', workspaceId: 'w1' }, title: 'payments-service', meta: 'Workspace · owner' }, 12);
const slack = star({ key: 'page:slack', target: { kind: 'page', page: 'slack' }, title: 'Slack', meta: 'Example workspace' }, 41);
const list = (...slots: Array<StarredPage | null>): StarredList => ({ slots: [...slots, ...Array(8 - slots.length).fill(null)] });

function bridge(removed: string[], extra: Partial<Bridge> = {}) {
  window.bridge = {
    listWorkspaces: async () => [{ id: 'w1', monitoredOwner: 'owner', monitoredRepo: 'payments-service', hostingServer: { provider: 'GITHUB' } } as WorkspaceDto],
    unstarPage: async (key: string) => { removed.push(key); },
    findStoredPullRequest: async () => null,
    getAgentTask: async () => { throw new Error('unreachable in this fixture'); },
    getTeams: async () => [],
    refreshStarredPage: async () => {},
    ...extra,
  } satisfies Partial<Bridge> as unknown as Bridge;
}

const press = (key: string) => document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));

async function cardsKeysAndRemoval() {
  const removed: string[] = [];
  const opened: Array<ZoomedReference | string> = [];
  bridge(removed);
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarredBox list={list(pull, null, workspace, slack)} pending={null} onOpen={link => opened.push(link)} onClose={() => {}} />));
    await settle();
    const titles = [...document.querySelectorAll('.starred-card__title')].map(each => each.textContent);
    assert(JSON.stringify(titles) === '["Retry flaky checkout step","payments-service","Slack"]', `Cards keep their slots: ${titles.join()}`);
    assert(document.querySelectorAll('.starred-slot').length === 5, 'An empty slot shows as Empty');
    assert(element('.starred-box__count').textContent === '3 of 8', 'The head counts the stars');
    assert(document.activeElement === button('Retry flaky checkout step'), 'The first card has focus when the box opens');
    assert(element('.starred-mark__badge').classList.contains('is-merged'), 'A pull request card shows its state on the author\'s avatar');
    await until(() => button('payments-service').querySelector('.starred-mark__tile') === null, 'A workspace card shows its repository\'s avatar once workspaces are read');

    const fade = (title: string) => getComputedStyle(button(title).parentElement as HTMLElement).getPropertyValue('--fade').trim();
    assert(fade('Retry flaky checkout step') === '0' && Number(fade('payments-service')) > 0.2 && fade('Slack') === '1',
      `A card grays after a week without a visit: ${fade('Retry flaky checkout step')}, ${fade('payments-service')}, ${fade('Slack')}`);
    assert(button('Slack').querySelector('[title^="Last opened"]')?.getAttribute('title') === 'Last opened 41 days ago', 'The hover says how long since the last visit');

    press('3');
    assert(opened[0] === workspaceRoute('w1'), `3 opens the third slot's page: ${JSON.stringify(opened)}`);
    press('1');
    assert(typeof opened[1] === 'object' && (opened[1] as ZoomedReference).kind === 'pull', 'A pull request opens over the page');
    press('2');
    assert(opened.length === 2, 'An empty slot\'s key does nothing');

    press('ArrowRight');
    assert(document.activeElement === button('payments-service'), 'Right moves past an empty slot to the next card');
    press('Backspace');
    assert(removed.join() === 'workspace:w1' && document.activeElement === button('Slack'), 'Backspace removes the chosen card and moves to the next');
  }
  finally { fixture.dispose(); }
}

async function empty() {
  bridge([]);
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarredBox list={list()} pending={null} onOpen={() => {}} onClose={() => {}} />));
    await settle();
    assert(element('.starred-box__empty').textContent?.includes('Click the star next to a page’s title') === true, 'With nothing starred the box says how to star a page');
  }
  finally { fixture.dispose(); }
}

async function fullThenUndo() {
  const replaced: Array<[number, string, string | undefined]> = [];
  window.bridge = {
    listWorkspaces: async () => [],
    getAgentTask: async () => { throw new Error('offline'); },
    refreshStarredPage: async () => {},
    replaceStarredPage: async (slot: number, card: StarCard | StarredPage) => { replaced.push([slot, card.title, 'starredAt' in card ? card.starredAt : undefined]); },
  } satisfies Partial<Bridge> as unknown as Bridge;
  const eight = list(...Array.from({ length: 8 }, (_, index) => star({ key: `task:w1:${index}`, target: { kind: 'task', workspaceId: 'w1', taskId: String(index) }, title: `Task ${index}`, meta: 'Task' })));
  const circle: StarCard = { target: { kind: 'circle', accountId: 1, circleId: 'c1' }, title: 'Platform reviewers', meta: 'Circle · 6 people' };
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarredBox list={eight} pending={circle} onOpen={() => {}} onClose={() => {}} />));
    await settle();
    assert(element('.starred-box__head h2').textContent === 'Starred is full' && element('.starred-box__pending').textContent?.includes('Remove one to add') === true,
      'A ninth star opens the box asking to remove one');
    assert(getComputedStyle(button('Remove Task 2 from Starred')).opacity === '1', 'Every card shows its × while a page waits');
    button('Remove Task 2 from Starred').click();
    await until(() => element('.starred-box__pending').textContent?.includes('in place of Task 2') === true, 'Removing one adds the waiting page in its place');
    assert(JSON.stringify(replaced[0]) === '[2,"Platform reviewers",null]', `The waiting page takes the removed card's slot: ${JSON.stringify(replaced)}`);
    button('Undo').click();
    await until(() => element('.starred-box__head h2').textContent === 'Starred is full', 'Undo asks again');
    assert(replaced[1]?.[0] === 2 && replaced[1][1] === 'Task 2' && replaced[1][2] === eight.slots[2]?.starredAt, 'Undo puts the card back as it was');
  }
  finally { fixture.dispose(); }
}

async function starButton() {
  let listener: ((list: StarredList) => void) | null = null;
  const starred: StarCard[] = [];
  const visits: StarCard[] = [];
  window.bridge = {
    visitStarredPage: async card => { visits.push(card); },
    listStarredPages: async () => list(),
    onStarredPagesChanged: callback => { listener = callback; return () => { listener = null; }; },
    starPage: async card => { starred.push(card); return { full: starred.length > 1 }; },
  } satisfies Partial<Bridge> as unknown as Bridge;
  const full: StarCard[] = [];
  const onFull = (event: Event) => full.push((event as CustomEvent<StarCard>).detail);
  window.addEventListener(STARRED_FULL, onFull);
  const card: StarCard = { target: { kind: 'page', page: 'calendar' }, title: 'Calendar', meta: 'Week view' };
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarButton card={card} />));
    await settle();
    assert(button('Star').getAttribute('aria-pressed') === 'false', 'An unstarred page shows an empty star');
    button('Star').click();
    await until(() => starred.length === 1, 'Clicking the star stars the page');
    flushSync(() => listener?.(list(star({ ...card, key: 'page:calendar' }))));
    assert(button('Star').getAttribute('aria-pressed') === 'true' && button('Star').classList.contains('is-starred'), 'A starred page shows a filled star');
    await until(() => visits.length === 1, 'A starred page on screen counts as a visit');
    fixture.host.style.display = 'none';
    await settle();
    fixture.host.style.display = '';
    await until(() => visits.length === 2, 'Showing the page again counts another visit');
    await settle();
    assert(visits.length === 2 && visits[1].title === 'Calendar', `Each showing counts once: ${visits.length}`);
    flushSync(() => listener?.(list()));
    button('Star').click();
    await until(() => full.length === 1, 'With all eight taken, starring opens the box with the page waiting');
  }
  finally {
    window.removeEventListener(STARRED_FULL, onFull);
    fixture.dispose();
  }
}

async function freshAndGone() {
  const refreshed: Array<[string, string]> = [];
  const task = star({ key: 'task:w1:t9', target: { kind: 'task', workspaceId: 'w1', taskId: 't9' }, title: 'Write the release notes', meta: 'Task' });
  const oldWorkspace = star({ key: 'workspace:w2', target: { kind: 'workspace', workspaceId: 'w2' }, title: 'old-service', meta: 'Workspace · owner' });
  const circle = star({ key: 'circle:1:c1', target: { kind: 'circle', accountId: 1, circleId: 'c1' }, title: 'Reviewers', meta: 'Circle · 2 people' });
  const openPull = { ...pull, state: 'open' as const };
  bridge([], {
    findStoredPullRequest: async () => ({ repo: 'owner/repo', number: 4821, title: 'Retry flaky checkout step', author: 'octo', authorAvatarUrl: null, state: 'merged', draft: false }) as never,
    getAgentTask: async () => { throw new Error('agent task not found: t9'); },
    getTeams: async () => [{ accountId: 1, circles: [{ id: 'c1', name: 'Platform reviewers', members: [{}, {}, {}] }] }] as never,
    refreshStarredPage: async (key, changes) => { refreshed.push([key, JSON.stringify({ gone: changes.gone, title: changes.card?.title, meta: changes.card?.meta, state: changes.card?.state })]); },
  });
  const opened: Array<ZoomedReference | string> = [];
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarredBox list={list(openPull, task, oldWorkspace, circle)} pending={null} onOpen={link => opened.push(link)} onClose={() => {}} />));
    await until(() => refreshed.length === 4, `Opening the box reads each card's page on this Mac: ${refreshed.length}`);
    const got = Object.fromEntries(refreshed);
    assert(JSON.parse(got['pull:owner/repo#4821']).state === 'merged', 'A pull request card takes its stored state');
    assert(JSON.parse(got['task:w1:t9']).gone === true, 'A deleted task is marked gone');
    assert(JSON.parse(got['workspace:w2']).gone === true, 'A removed workspace is marked gone');
    assert(JSON.parse(got['circle:1:c1']).title === 'Platform reviewers' && JSON.parse(got['circle:1:c1']).meta === 'Circle · 3 people', 'A circle card takes its current name');

    flushSync(() => fixture.root.render(<StarredBox list={list({ ...task, gone: true })} pending={null} onOpen={link => opened.push(link)} onClose={() => {}} />));
    assert(element('.starred-card.is-gone .starred-card__meta').textContent === 'Task deleted', 'A gone card says what happened');
    button('Write the release notes').click();
    assert(opened.length === 0 && getComputedStyle(button('Remove Write the release notes from Starred')).opacity === '1', 'A gone card opens nothing and keeps its × in view');
  }
  finally { fixture.dispose(); }
}

export const run = () => runScenarios([
  ['Opening the box brings each card what this Mac knows and marks gone pages', freshAndGone],
  ['A ninth star waits for a card to be removed, takes its slot, and Undo puts the card back', fullThenUndo],
  ['The page star stars the page, counts each showing as a visit, and asks for room when all eight are taken', starButton],
  ['The box keeps slots, opens by number, moves with arrows, removes with Backspace and grays what waits', cardsKeysAndRemoval],
  ['With nothing starred the box says how to star a page', empty],
]);
