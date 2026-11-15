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
import { RelatedPrSwitcher } from '../RelatedPullRequests';
import type { RelatedPullRequestDto } from '../../types';
import { assert, settle } from '../../fixtures/harness';
import '../../css/base.css';

const pr = (number: number, title: string, state = 'open', draft = false): RelatedPullRequestDto['pullRequest'] =>
  ({ number, title, state, draft, checks: { passed: 39, failed: 0, pending: 2, skipped: 3 }, body: null });
const items: RelatedPullRequestDto[] = [
  { relation: 'THIS', direction: null, repo: 'acme/query-engine-internal', pullRequest: pr(912, 'Backport: Fix dynamic filter pruning when the probe side is empty'), task: null },
  { relation: 'STARTED_FROM_HERE', direction: 'UPSTREAM', repo: 'query-engine/query-engine',
    pullRequest: pr(48210, 'Cover dynamic filter pruning when the probe side is empty in connector tests', 'open', true), task: null },
  { relation: 'STARTED_FROM_HERE', direction: 'DOWNSTREAM', repo: 'acme/query-engine-analytics', pullRequest: null,
    task: { workspaceId: 'analytics', taskId: 'running-task', title: 'Check dynamic filter pruning in the analytics fork after the backport', state: 'RUNNING' } },
  { relation: 'MENTIONED', direction: null, repo: 'query-engine/query-engine', pullRequest: pr(47755, 'Fix dynamic filter pruning when the probe side is empty', 'merged'), task: null },
  { relation: 'MENTIONED', direction: null, repo: 'query-engine/query-engine', pullRequest: pr(47612, 'Add dynamic filter metrics to EXPLAIN ANALYZE output', 'merged'), task: null },
  { relation: 'MENTIONED', direction: null, repo: 'query-engine/query-engine', pullRequest: pr(47801, 'Remove deprecated dynamic filter session properties'), task: null },
  { relation: 'MENTIONED', direction: null, repo: 'acme/query-engine-internal', pullRequest: pr(897, 'Backport: Skip dynamic filter collection for broadcast joins', 'closed'), task: null },
];

export async function run() {
  const host = document.createElement('main');
  host.style.cssText = 'width:360px;margin:20px';
  document.body.append(host);
  const root = createRoot(host);
  const picked: RelatedPullRequestDto[] = [];
  try {
    flushSync(() => root.render(<RelatedPrSwitcher items={items} current={{ repo: 'acme/query-engine-internal', number: 912 }}
      ownRepo="acme/query-engine-internal" onPick={item => picked.push(item)} />));
    await settle();
    const switcher = host.querySelector<HTMLButtonElement>('.rel-switcher');
    assert(switcher?.textContent === '#912+5', `The switcher names the PR on screen and counts the others (${switcher?.textContent})`);
    switcher.click(); await settle();
    const heads = [...host.querySelectorAll('.rel-group__head > span:first-child')].map(head => head.textContent);
    assert(heads.join(',') === 'This task,Started from here,Mentioned', `Groups in order, empty ones hidden (${heads.join(',')})`);
    assert(host.querySelectorAll('.rel-group:last-child .rel-row').length === 2 && host.textContent?.includes('Show 2 more') === true, 'Long Mentioned folds to two rows');
    assert(host.querySelector('.rel-row.is-current')?.textContent?.includes('#912') === true, 'The PR on screen is marked');
    const running = [...host.querySelectorAll('.rel-row')].find(row => row.textContent?.includes('analytics'));
    assert(running?.textContent?.includes('Running') === true && running.querySelector('.rel-row__title.is-task') !== null, 'A linked task without a PR shows as running');
    const rows = [...host.querySelectorAll<HTMLElement>('.rel-row')];
    const wide = rows.filter(row => row.scrollWidth > row.clientWidth + 1);
    assert(wide.length === 0, `Rows never scroll sideways in a 360px panel (${wide.length})`);
    rows[0].focus();
    rows[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    assert(document.activeElement === rows[1], 'Arrow keys move between rows');
    rows[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); await settle();
    assert(picked.at(-1)?.pullRequest?.number === 48210 && host.querySelector('.rel-popover') === null, 'Enter picks the row and closes the list');
    return [{ name: 'related pull requests switcher and list' }];
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}
