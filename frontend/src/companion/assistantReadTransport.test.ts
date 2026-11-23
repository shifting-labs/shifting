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
const subject = { kind: 'pullRequest', state: 'open', ref: 'owner/repo#41', title: 'Retry storage reads', workspaceID: 'workspace', number: 41, taskID: null,
  workItemID: null };
const option = { id: 'allowOnce', label: 'Allow once', done: 'Allowed once', confirm: null, undoable: false, opens: false };
const dismiss = { id: 'dismiss', label: 'Dismiss', done: 'Dismissed', confirm: null, undoable: true, opens: false };
const card = { id: `decision:${taskID}`, kind: 'approval', subject, taskID, deadline: 300001, since: 1, verdict: 'Claude wants to run the catalog tests.',
  command: './mvnw test -pl :catalog', facts: [{ icon: 'globe', text: 'network access', tone: 'warn', mono: false }], options: [option], dismiss, context: [],
  draft: null };
const home = { version: 1, generatedAt: 2, day: '2026-01-02', summary: 'Storage reader work is close.', picksDone: 1, picksTotal: 5, doneToday: 2, cards: [card],
  rows: [{ id: `row:${taskID}`, taskID, title: 'Add retry budget', step: 'Editing StorageClient.java', startedAt: 1,
    stuck: { since: 1, action: { ...option, id: 'stop', label: 'Stop this turn', done: 'Stopped' } } }],
  recap: { id: 'recap:2026-01-02', title: 'Today', at: 2, lines: [{ kind: 'shipped', text: 'Shipped #58' }], button: { ...dismiss, label: 'Got it', done: 'Got it' } },
  lines: [{ kind: 'shipped', text: 'Merged owner/repo#36 · Cache manifest lists', fact: '11 days, 3 review rounds', subject: { ...subject, state: 'merged', title: null } }],
  focus: { id: 'pick:pr:owner/repo#44', kind: 'Re-review', subject, since: 1, title: 'Retry storage reads', why: 'riley pushed fixes', icon: 'eye',
    button: { ...option, id: 'review', label: 'Re-review', done: 'Re-review started' } },
  picks: [{ id: 'pick:issue:owner/repo#61', kind: 'Issue', subject: null, title: 'Manifest reads time out', why: 'reported twice this week', upNext: false }] };
const conversation = { id: taskID, title: 'Current chat', updatedAt: 1, expiresAt: 86400000, runningReplyID: null };
const message = { id: 'message', kind: 'REPLY', text: 'A bounded reply', at: 1, truncated: false, navigation: null, references: [reference],
  proposal: null, result: null, report: null };
const messagesQuery = { kind: 'messages' as const, conversationID: conversation.id, limit: 30 };
const projectMessages = (messages: unknown[]) => JSON.parse(Buffer.from(readProjection(messagesQuery,
  { version: 1, generatedAt: 2, truncated: false, conversation, messages }), 'base64').toString()).messages;

it('routes Home through one fixed read and strips what an option does and future private fields', () => {
  const signed = { payload: 'YQ==', signature: 'YQ==' };
  expect(readRequests([{ request: signed, query: { kind: 'assistantHome', url: '/execute' } }])).toEqual([{ request: signed, query: { kind: 'assistantHome' } }]);
  expect(readRoute({ kind: 'assistantHome' })).toBe('/assistant/home');
  const encoded = readProjection({ kind: 'assistantHome' }, { ...home, providerSession: 'private',
    cards: [{ ...card, approvalToken: 'private', options: [{ ...option, reason: 'dropped', act: { approvalId: 'private' } }], answer: { id: 'answer' } }] });
  expect(JSON.parse(Buffer.from(encoded, 'base64').toString())).toEqual(home);
});

it('passes a re-review card through, and an ask with no known time', () => {
  for (const passed of [{ ...home, cards: [{ ...card, kind: 'rereview' }] }, { ...home, cards: [{ ...card, kind: 'review', since: null }] }]) {
    expect(JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, passed), 'base64').toString())).toEqual(passed);
  }
});

it('rejects excessive cards, unknown kinds and tones, unsafe option ids and over-long text', () => {
  for (const patch of [{ cards: Array(25).fill(card) }, { picks: Array(13).fill(home.picks[0]) }, { rows: Array(21).fill(home.rows[0]) },
    { cards: [{ ...card, kind: 'guess' }] }, { cards: [{ ...card, facts: [{ ...card.facts[0], tone: 'loud' }] }] },
    { cards: [{ ...card, options: [option, option, option, option] }] }, { cards: [{ ...card, options: [{ ...option, id: 'allow once' }] }] },
    { cards: [{ ...card, verdict: 'x'.repeat(401) }] }, { cards: [{ ...card, subject: { ...subject, state: 'stale' } }] },
    { cards: [{ ...card, subject: { ...subject, title: 'x'.repeat(401) } }] }, { cards: [{ ...card, subject: { ...subject, title: undefined } }] },
    { cards: [{ ...card, taskID: 'not-a-task' }] },
    { day: 'yesterday' }, { summary: 'x'.repeat(401) }, { version: 2 }]) {
    expect(() => readProjection({ kind: 'assistantHome' }, { ...home, ...patch })).toThrow();
  }
});

it('rejects mixed or incomplete reference scope', () => {
  for (const patch of [{ hostingAccountID: null }, { taskID: 'not-a-task' }, { workItemID: 'also-work' }, { kind: 'pullRequest', taskID: null, number: 7, hostingRepositoryID: null },
    { kind: 'workItem', taskID: null, workItemID: 'work', number: 7 }, { workspaceID: '' }]) {
    expect(() => projectMessages([{ ...message, references: [{ ...reference, ...patch }] }])).toThrow();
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
