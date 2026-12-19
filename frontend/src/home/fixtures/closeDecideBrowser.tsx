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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, button, runScenarios, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import { GOALS_CHANGED } from '../../workitems/changes';
import type { WorkItemDto } from '../../workitems/contracts';
import { CloseDecideCard } from '../CloseDecideCard';

const WORK: WorkItemDto = {
  id: 'work-1', workspaceId: 'ws1', isEpic: false, title: 'Cache parsed manifests between builds', kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY',
  state: 'DONE', revision: 3, contextLinks: [], history: [], createdAt: '2026-12-10T08:00:00Z', updatedAt: '2026-12-10T09:00:00Z', priority: 'NORMAL', blockedBy: [],
  links: [{ kind: 'ISSUE', key: 'owner/project#6311', label: '#6311', title: 'Manifests parse twice', state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null, addedAt: null }],
  closing: { rule: { mode: 'ASK', status: null, comment: true, includeUnmerged: false }, source: '#6311', stage: 'READY', detail: 'All linked work is done.', dismissed: false },
};

function show(stubs: Partial<Bridge>) {
  window.bridge = { ...window.bridge, ...stubs } as Bridge;
  const fixture = createFixtureRoot();
  flushSync(() => fixture.root.render(<CloseDecideCard work={WORK} />));
  return fixture;
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['Close closes the issue and Not now puts the card off, each reading the work again after', async () => {
      const calls: string[] = [];
      const changed: unknown[] = [];
      const listen = (event: Event) => changed.push((event as CustomEvent).detail);
      window.addEventListener(GOALS_CHANGED, listen);
      const fixture = show({
        closeWorkItemSource: async (workspaceId: string, id: string) => { calls.push(`close ${workspaceId} ${id}`); return WORK; },
        dismissWorkItemClose: async (workspaceId: string, id: string) => { calls.push(`dismiss ${workspaceId} ${id}`); return WORK; },
      });
      try {
        button('Close #6311', fixture.host).click();
        await until(() => changed.length === 1, 'Close reads the work again');
        button('Not now', fixture.host).click();
        await until(() => changed.length === 2, 'Not now reads the work again');
        assert(calls.join(', ') === 'close ws1 work-1, dismiss ws1 work-1' && changed.every(detail => detail === 'ws1'), `What each did: ${calls.join(', ')}`);
      }
      finally {
        window.removeEventListener(GOALS_CHANGED, listen);
        fixture.dispose();
      }
    }],
    ['says why a close was refused, over buttons that work again', async () => {
      const fixture = show({ closeWorkItemSource: async () => { throw new Error('Resource not accessible by personal access token.'); } });
      try {
        button('Close #6311', fixture.host).click();
        await until(() => fixture.host.querySelector('[role="alert"]')?.textContent === 'Resource not accessible by personal access token.', 'The refusal shows');
        await settle();
        assert(!button('Close #6311', fixture.host).disabled && !button('Not now', fixture.host).disabled, 'Both buttons work again');
      }
      finally { fixture.dispose(); }
    }],
  ]);
}
