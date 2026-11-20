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
import { describe, expect, it } from 'vitest';
import type { AssistantItemDto } from '../types';
import { chipState, chipTitle, clockLength, readWork } from './TaskChips';

const item = (id: string, kind: AssistantItemDto['kind'], text: string, at: string, more: Partial<AssistantItemDto> = {}): AssistantItemDto =>
  ({ id, conversationId: 'c', at, kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null, ...more });

const started = item('r', 'RECEIPT', 'Started', '2026-11-20T10:00:05Z', { receipt: { operation: 'START_TASK', outcome: 'DONE', detail: null, page: null, turnId: 't1', fix: null,
  words: null, target: { kind: 'TASK', workspaceId: 'w', repo: 'owner/repo', number: null, id: 'task', connectionId: null, cloudId: null } } });

describe('task chips', () => {
  it('label the work by its pull request, issue or agent title before the request itself', () => {
    const task = { title: 'Check CI on #11245', titleSource: 'AGENT', pullRequest: null, issueSource: null };
    expect(chipTitle('Check whether CI passed', { ...task, pullRequest: { number: 7, title: 'Trim field names', state: 'open', draft: false } })).toBe('Trim field names');
    expect(chipTitle('Check whether CI passed', task)).toBe('Check CI on #11245');
    expect(chipTitle('@contribute owner/repository bug\nmore', { ...task, titleSource: 'PROVISIONAL' })).toBe('owner/repository bug');
    expect(chipTitle('x'.repeat(80), null)).toBe(`${'x'.repeat(59)}…`);
  });

  it('read the latest request, the task it started and how it ended', () => {
    const work = readWork({ items: [item('u0', 'USER', 'Old', '2026-11-20T09:00:00Z', { receipt: null }), item('u1', 'USER', 'Fix it', '2026-11-20T10:00:00Z'), started,
      item('f', 'FAILURE', 'The model is not ready.', '2026-11-20T10:01:00Z')] });
    expect(work).toMatchObject({ prompt: 'Fix it', task: { id: 'task', workspaceId: 'w', turnId: 't1' }, failed: 'The model is not ready.', asks: false });
    expect(work !== null && work.last - work.since).toBe(60_000);
    expect(readWork({ items: [] })).toBeNull();
    expect(chipState({ running: false }, work, undefined)).toBe('failed');
    expect(chipState({ running: false }, work, { status: 'WAITING' } as never)).toBe('waiting');
    expect(chipState({ running: true }, null, undefined)).toBe('running');
    expect(chipState({ running: false }, null, undefined)).toBe('done');
  });

  it('time work as a clock does', () => {
    expect(clockLength(65_000)).toBe('1:05');
    expect(clockLength(3_725_000)).toBe('1:02:05');
  });
});
