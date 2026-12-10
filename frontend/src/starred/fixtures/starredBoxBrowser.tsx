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
import StarredBox from '../StarredBox';
import type { ZoomedReference } from '../../githubReference';
import type { Bridge, StarredList, StarredPage, WorkspaceDto } from '../../types';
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

function bridge(removed: string[]) {
  window.bridge = {
    listWorkspaces: async () => [{ id: 'w1', monitoredOwner: 'owner', monitoredRepo: 'payments-service', hostingServer: { provider: 'GITHUB' } } as WorkspaceDto],
    unstarPage: async (key: string) => { removed.push(key); },
  } satisfies Partial<Bridge> as unknown as Bridge;
}

const press = (key: string) => document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));

async function cardsKeysAndRemoval() {
  const removed: string[] = [];
  const opened: Array<ZoomedReference | string> = [];
  bridge(removed);
  const fixture = createFixtureRoot();
  try {
    flushSync(() => fixture.root.render(<StarredBox list={list(pull, null, workspace, slack)} onOpen={link => opened.push(link)} onClose={() => {}} />));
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
    flushSync(() => fixture.root.render(<StarredBox list={list()} onOpen={() => {}} onClose={() => {}} />));
    await settle();
    assert(element('.starred-box__empty').textContent?.includes('Click the star next to a page’s title') === true, 'With nothing starred the box says how to star a page');
  }
  finally { fixture.dispose(); }
}

export const run = () => runScenarios([
  ['The box keeps slots, opens by number, moves with arrows, removes with Backspace and grays what waits', cardsKeysAndRemoval],
  ['With nothing starred the box says how to star a page', empty],
]);
