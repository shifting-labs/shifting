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
import { parseTaskRead } from './taskReadTransport';

const task = { version: 1, generatedAt: 2, workspaceID: 'workspace', taskID: 'task', title: 'Task', repository: 'example/project', state: 'OPEN', updatedAt: 1,
  taskVersion: 3, interactive: true, followUpAvailability: 'running',
  goal: null, currentPrompt: null, currentTurn: { turnID: 'current', state: 'RUNNING', createdAt: 1, startedAt: 1, elapsedMilliseconds: 1, cancellationRequested: false },
  latestResult: { turnID: 'previous', text: 'Earlier result', readyForDelivery: true, updatedAt: 1, truncated: false }, queuedInputs: [], queueTruncated: false,
  subagents: [], subagentsTruncated: false, decisions: [], decisionsUnavailable: false, truncated: false };
const decision = { decisionID: 'decision', taskID: 'task', turnID: 'current', kind: 'approval', title: 'Run command', detail: 'Exact authorization',
  requestedPermissions: ['command'], scope: null, sandboxed: true, command: 'true', availableDecisions: ['allowOnce', 'deny'], sourceDeadline: 3000, questions: [] };

it('keeps current turn separate from old results and drops unknown local fields', () => {
  expect(parseTaskRead({ ...task, privatePath: '/private/worktree', currentTurn: { ...task.currentTurn, session: 'private' } })).toEqual(task);
});

it('shows a generic completed summary without inventing a source turn or delivery readiness', () => {
  const summary = { ...task.latestResult, turnID: null, readyForDelivery: null };
  expect(parseTaskRead({ ...task, latestResult: summary })).toEqual({ ...task, latestResult: summary });
});

it('rejects decisions for another task, old turn, expired deadline, or duplicate identity', () => {
  for (const altered of [{ ...decision, taskID: 'other' }, { ...decision, turnID: 'previous' }, { ...decision, sourceDeadline: 2 }]) {
    expect(() => parseTaskRead({ ...task, decisions: [altered] })).toThrow();
  }
  expect(() => parseTaskRead({ ...task, decisions: [decision, decision] })).toThrow();
  expect(() => parseTaskRead({ ...task, currentTurn: null, decisions: [decision] })).toThrow();
  expect(parseTaskRead({ ...task, decisions: [decision] })).toEqual({ ...task, decisions: [decision] });
});

it('rejects authorization beyond the complete display budget rather than shortening it', () => {
  expect(() => parseTaskRead({ ...task, decisions: [{ ...decision, detail: 'x'.repeat(65537) }] })).toThrow();
  expect(() => parseTaskRead({ ...task, decisions: [{ ...decision, availableDecisions: ['allowForTask', 'deny'] }] })).toThrow();
  expect(() => parseTaskRead({ ...task, decisions: [{ ...decision, kind: 'question' }] })).toThrow();
});

it('validates the observed task version and refuses inconsistent follow-up availability', () => {
  const idle = { ...task, currentTurn: null, followUpAvailability: 'available' };
  expect(parseTaskRead(idle)).toEqual(idle);
  for (const changed of [{ taskVersion: -1 }, { taskVersion: 1.5 }, { taskVersion: Number.MAX_SAFE_INTEGER + 1 }, { interactive: false },
    { state: 'COMPLETED' }, { state: 'FAILED' }, { currentTurn: task.currentTurn }, { queueTruncated: true }, { followUpAvailability: 'unknown' }]) {
    expect(() => parseTaskRead({ ...idle, ...changed })).toThrow();
  }
});
