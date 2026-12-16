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
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { ItemStartChoice, ItemStartOptions } from '../types';
import { itemStartDefaults, taskStartKey, rememberTaskStart } from './taskStartPreferences';

const automation = { level: 'DRAFT_PR' as const, ciLaneId: 'current-ci' };
const ticket: ItemStartOptions = {
  kind: 'JIRA', sourceId: 'another-ticket', label: 'DEMO-8', workspaceId: null, revision: null,
  completionRule: 'MERGED_DELIVERY', closeRule: null,
};
const start: ItemStartChoice = {
  kind: 'JIRA', workspaceId: 'ws1', laneId: 'claude', model: 'model-b', effort: 'medium',
  automation: { level: 'CI_FIX', ciLaneId: 'previous-ci' },
  itemSettings: {
    sourceId: 'original-ticket', revision: 19, completionRule: 'MERGED_DELIVERY',
    updates: { commentOnPublish: false, commentOnClose: true },
    closeRule: { mode: 'ASK', includeUnmerged: true, status: 'Team-specific status', comment: true },
  },
};

beforeEach(() => {
  const store = new Map<string, string>();
  vi.stubGlobal('window', { localStorage: { getItem: (key: string) => store.get(key) ?? null, setItem: (key: string, value: string) => store.set(key, value) } });
});
afterEach(() => { vi.unstubAllGlobals(); });

it('keeps the last agent across item types and restores source actions only for their own workspace and kind', () => {
  rememberTaskStart(start);
  const raw = window.localStorage.getItem(taskStartKey('ws1'));
  expect(raw).not.toMatch(/original-ticket|revision|Team-specific status|previous-ci/);
  expect(itemStartDefaults('ws2', ticket, automation)).toMatchObject({ agent: undefined, automation, publish: true, closed: false, rule: null });
  const issue = { ...ticket, kind: 'ISSUE' as const };
  expect(itemStartDefaults('ws1', issue, automation)).toMatchObject({
    agent: { laneId: 'claude', model: 'model-b', effort: 'medium' }, automation: { level: 'CI_FIX', ciLaneId: 'current-ci' },
    publish: false, closed: false, rule: null,
  });
  rememberTaskStart({ ...start, kind: 'ISSUE', laneId: 'codex', model: 'model-a', automation,
    itemSettings: { ...start.itemSettings, closeRule: null, updates: { commentOnPublish: true, commentOnClose: false } } });
  expect(itemStartDefaults('ws1', issue, automation)).toMatchObject({ publish: true, closed: false, rule: null });
  expect(itemStartDefaults('ws1', ticket, automation)).toMatchObject({
    agent: { laneId: 'codex', model: 'model-a' }, automation, publish: false, closed: true,
    rule: { mode: 'ASK', includeUnmerged: true, status: null, comment: false },
  });
  const custom = { mode: 'AUTO' as const, includeUnmerged: false, status: 'Resolved', comment: true };
  expect(itemStartDefaults('ws1', { ...ticket, closeRule: custom }, automation).rule).toEqual(custom);
});

it('prefills completion on new local work and leaves an edited item and remote work alone', () => {
  rememberTaskStart({ ...start, kind: 'WORK',
    itemSettings: { sourceId: 'work', revision: 1, completionRule: 'ACCEPTED_RESULT', closeRule: null, updates: null } });
  const local = { ...ticket, kind: 'WORK' as const, revision: 0 };
  expect(itemStartDefaults('ws1', local, automation).completion).toBe('ACCEPTED_RESULT');
  expect(itemStartDefaults('ws1', { ...local, revision: 3 }, automation).completion).toBe('MERGED_DELIVERY');
  expect(itemStartDefaults('ws1', ticket, automation).completion).toBe('MERGED_DELIVERY');
});

it('falls back to the current defaults when storage is damaged or unavailable', () => {
  window.localStorage.setItem(taskStartKey('ws1'), '{"agent":12,"level":"MERGE"}');
  expect(itemStartDefaults('ws1', ticket, automation)).toMatchObject({ agent: undefined, automation, rule: null });
  vi.stubGlobal('window', { get localStorage() { throw new Error('Storage blocked'); } });
  expect(() => rememberTaskStart(start)).not.toThrow();
  expect(itemStartDefaults('ws1', ticket, automation)).toMatchObject({ agent: undefined, automation, rule: null });
});
