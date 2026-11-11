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
import { expect, it } from 'vitest';
import { readProjection, readRequests, readRoute } from './readTransport';

const taskID = 'd8d2cb88-1636-48bd-8221-e45d0d3fdf9e';
const reference = { kind: 'task', workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, taskID, workItemID: null,
  number: null, title: 'Check the retry behavior', state: 'RUNNING' };
const today = { version: 1, generatedAt: 2, day: '2026-01-02', state: 'READY', enabled: true, agendaGeneratedAt: 1, summary: 'Your stored plan', failure: null,
  items: [{ id: 'today-item', title: 'Check the retry behavior', action: 'Review', reason: 'The stored plan calls for a review.', status: 'open', doneText: null,
    reference, truncated: false }],
  attention: [{ id: 'notice', title: 'Permission needed', message: 'Open the task to review the exact request.', state: 'APPROVAL_REQUIRED', occurredAt: 1,
    expiresAt: 300001, reference, truncated: false }], truncated: false };
const conversation = { id: taskID, title: 'Current chat', updatedAt: 1, expiresAt: 86400000, runningReplyID: null };
const message = { id: 'message', kind: 'REPLY', text: 'A bounded reply', at: 1, truncated: false, navigation: null, references: [reference],
  proposal: null, result: null, report: null };
const messagesQuery = { kind: 'messages' as const, conversationID: conversation.id, limit: 30 };
const projectMessages = (messages: unknown[]) => JSON.parse(Buffer.from(readProjection(messagesQuery,
  { version: 1, generatedAt: 2, truncated: false, conversation, messages }), 'base64').toString()).messages;

it('routes Today through one fixed read and strips runtime and future private fields', () => {
  const signed = { payload: 'YQ==', signature: 'YQ==' };
  expect(readRequests([{ request: signed, query: { kind: 'assistantToday', url: '/execute' } }])).toEqual([{ request: signed, query: { kind: 'assistantToday' } }]);
  expect(readRoute({ kind: 'assistantToday' })).toBe('/assistant/today');
  const encoded = readProjection({ kind: 'assistantToday' }, { ...today, providerSession: 'private',
    items: [{ ...today.items[0], execute: true, reference: { ...reference, credentials: 'private' } }],
    attention: [{ ...today.attention[0], toolLog: 'private', approvalToken: 'private' }] });
  expect(JSON.parse(Buffer.from(encoded, 'base64').toString())).toEqual(today);
});

it('rejects excessive cards, unknown state and mixed or incomplete reference scope', () => {
  for (const patch of [{ items: Array(21).fill(today.items[0]) }, { attention: Array(21).fill(today.attention[0]) }, { state: 'GUESS' },
    { day: 'yesterday' }, { summary: 'x'.repeat(8193) }]) {
    expect(() => readProjection({ kind: 'assistantToday' }, { ...today, ...patch })).toThrow();
  }
  for (const patch of [{ hostingAccountID: null }, { taskID: 'not-a-task' }, { workItemID: 'also-work' }, { kind: 'pullRequest', taskID: null, number: 7, hostingRepositoryID: null },
    { kind: 'workItem', taskID: null, workItemID: 'work', number: 7 }, { workspaceID: '' }]) {
    expect(() => readProjection({ kind: 'assistantToday' }, { ...today, items: [{ ...today.items[0], reference: { ...reference, ...patch } }] })).toThrow();
  }
});

it('preserves scoped task, work and PR references with structured proposal and outcome facts', () => {
  const work = { ...reference, kind: 'workItem', taskID: null, workItemID: 'work', hostingAccountID: null, hostingRepositoryID: null };
  const pr = { ...reference, kind: 'pullRequest', taskID: null, number: 7 };
  const proposal = { kind: 'DRAFT', body: 'The proposed work', repository: 'example/project', workspaceID: 'workspace', workItemID: 'work', truncated: false };
  const result = { operation: 'START_TASK', outcome: 'REFUSED', detail: 'The task requires a ready provider.' };
  const report = { state: 'RESULT_READY', assessment: 'The stored result is ready.', outcome: 'Ready to inspect.', offer: 'PUSH', sourceTurnID: 'turn' };
  const values = [{ ...message, kind: 'DRAFT', proposal, references: [work] }, { ...message, kind: 'RECEIPT', result, references: [pr] }, { ...message, kind: 'REPORT', report }];
  expect(projectMessages(values.map(value => ({ ...value, fullHistory: 'private' })))).toEqual(values);
});

it('keeps actions out of structured results and rejects mixed message kinds or over-limit references', () => {
  const result = { operation: 'START_TASK', outcome: 'DONE', detail: null, command: 'private', originalPrompt: 'private' };
  expect(projectMessages([{ ...message, kind: 'RECEIPT', result }])[0].result).toEqual({ operation: 'START_TASK', outcome: 'DONE', detail: null });
  expect(() => projectMessages([{ ...message, result }])).toThrow();
  expect(() => projectMessages([{ ...message, kind: 'RECEIPT', result: { ...result, outcome: 'ACCEPTED' } }])).toThrow();
  expect(() => projectMessages([{ ...message, references: Array(11).fill(reference) }])).toThrow();
  expect(() => projectMessages([{ ...message, kind: 'DRAFT', proposal: { kind: 'RULE', body: '', repository: null, workspaceID: null, workItemID: null, truncated: false } }])).toThrow();
});
