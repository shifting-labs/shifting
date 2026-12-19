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
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { WaitingDto } from '../types';
import { fixStep } from './ownSteps';
import { reviewPull } from './TodayList';

// An open review whose pull request has moved on, so Review updates it as well.
vi.mock('../pulls/agent-review/model', async original => ({
  ...await original<typeof import('../pulls/agent-review/model')>(), reviewRunning: () => false, reviewStatus: () => ({ status: 'newcommits' }),
}));

const entry = { group: 'work', checks: 'failing', fixable: true, chore: false,
  item: { ref: 'pr:owner/repo#7', action: 'reply', target: { kind: 'PULL', repo: 'owner/repo', number: 7, workspaceId: 'ws1' } } } as unknown as WaitingDto;

describe('The words a card adds for the agent its step starts', () => {
  afterEach(() => { vi.unstubAllGlobals(); });

  it('reach the review it starts and the run its update begins; with none, Review calls exactly as before', async () => {
    const calls: unknown[][] = [];
    vi.stubGlobal('window', { bridge: {
      startAgentReview: async (...args: unknown[]) => { calls.push(['start', ...args]); return { id: 'review-1' }; },
      updateAgentReview: async (...args: unknown[]) => { calls.push(['update', ...args]); return { id: 'review-1' }; },
    } });
    await reviewPull('ws1', 'owner/repo', 7, 'Mostly the cache eviction');
    await reviewPull('ws1', 'owner/repo', 7);
    expect(calls).toEqual([['start', 'ws1', 'owner/repo', 7, undefined, undefined, 'Mostly the cache eviction'], ['update', 'review-1', 'Mostly the cache eviction'],
      ['start', 'ws1', 'owner/repo', 7], ['update', 'review-1']]);
  });

  it('go with the fix to its task; with none, the fix sends only its item', async () => {
    const calls: unknown[][] = [];
    const reload = vi.fn();
    vi.stubGlobal('window', { bridge: { fixAgendaItem: async (...args: unknown[]) => { calls.push(args); return {}; } } });
    await fixStep(entry, reload, 'Keep the old tag order').run();
    await fixStep(entry, reload).run();
    await fixStep(entry, reload, undefined, 'Keep the flag').run();
    expect(calls).toEqual([['pr:owner/repo#7', 'Keep the old tag order'], ['pr:owner/repo#7'], ['pr:owner/repo#7', undefined, 'Keep the flag']]);
    expect(reload).toHaveBeenCalledTimes(3);
  });
});
