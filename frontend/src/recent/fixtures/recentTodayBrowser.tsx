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
import RecentToday from '../RecentToday';
import type { Bridge, RecentRowDto } from '../../types';
import { assert, runScenarios, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';

const row = (id: string, workspaceId: string): RecentRowDto => ({
  id, type: 'PULL_REQUEST', itemKey: `pr:${id}`, number: 1, title: `Row ${id}`, repo: 'owner/repo', workspaceId, mine: false, touchedAt: '2026-12-08T10:00:00Z',
  reason: 'READ', reasonLabel: 'Read', htmlUrl: null, subtitle: null, snippet: null, textId: null, pullRequest: { state: 'OPEN', draft: false, queued: false },
});

async function hiddenScopeChange() {
  // A window behind other apps is hidden; opening another workspace there must still show that workspace's items.
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
  const reads: (string | null)[] = [];
  window.bridge = {
    fetchRecent: async ({ workspace }) => {
      reads.push(workspace ?? null);
      return { day: null, rows: workspace === 'b' ? [row('b1', 'b')] : [row('a1', 'a'), row('b1', 'b')], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 };
    },
  } satisfies Partial<Bridge> as unknown as Bridge;
  const fixture = createFixtureRoot();
  const render = (workspaceId: string | null) => flushSync(() => fixture.root.render(<RecentToday workspaceId={workspaceId} onOpenRow={() => {}} onAll={() => {}} />));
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

export const run = () => runScenarios([
  ['A workspace change reads its own items even while the window is hidden', hiddenScopeChange],
]);
