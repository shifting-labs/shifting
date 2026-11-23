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
import { parseTaskRead, parseTaskStep, parseTaskTurns } from './taskReadTransport';

const task = { version: 1, generatedAt: 2, workspaceID: 'workspace', taskID: 'task', title: 'Task', repository: 'example/project', agent: 'Codex', state: 'OPEN', updatedAt: 1,
  taskVersion: 3, interactive: true, followUpAvailability: 'running',
  originalRequest: null, currentTurn: { turnID: 'current', state: 'RUNNING', createdAt: 1, startedAt: 1, elapsedMilliseconds: 1, cancellationRequested: false, request: null,
    plan: null, planTruncated: false, subagents: null, subagentsTruncated: false, activity: [], activityCount: 0 },
  latestResult: { turnID: 'previous', text: 'Earlier result', readyForDelivery: true, updatedAt: 1, expiresAt: 86400000, truncated: false,
    checks: { passed: 3, failed: 0, total: 3 }, lines: { added: 42, removed: 11 }, commits: 1, pullRequest: { repository: 'owner/repo', number: 62, title: 'Fix the test' },
    turns: 2, findings: null, summary: 'The test now passes.', suggestions: ['Open a pull request', 'Add a changelog line'] }, queuedInputs: [], queueTruncated: false,
  subagents: [], subagentsTruncated: false, decisions: [], decisionsUnavailable: false, truncated: false, relatedPullRequests: [] };
const decision = { decisionID: 'decision', taskID: 'task', turnID: 'current', kind: 'approval', title: 'Run command', detail: 'Exact authorization',
  requestedPermissions: ['command'], scope: null, sandboxed: true, command: 'true', availableDecisions: ['allowOnce', 'deny'], sourceDeadline: 3000, questions: [] };

it('keeps current turn separate from old results and drops unknown local fields', () => {
  expect(parseTaskRead({ ...task, privatePath: '/private/worktree', currentTurn: { ...task.currentTurn, session: 'private' } })).toEqual(task);
});

it('keeps result evidence the Mac could read and rejects impossible check counts', () => {
  const none = { ...task.latestResult, checks: null, lines: null, commits: null };
  expect(parseTaskRead({ ...task, latestResult: none })).toEqual({ ...task, latestResult: none });
  expect(() => parseTaskRead({ ...task, latestResult: { ...task.latestResult, checks: { passed: 3, failed: 1, total: 3 } } })).toThrow();
  expect(() => parseTaskRead({ ...task, latestResult: { ...task.latestResult, commits: -1 } })).toThrow();
  const review = { ...task.latestResult, findings: { total: 3, critical: 2, high: 0, medium: 0, low: 0 } };
  expect(parseTaskRead({ ...task, latestResult: review })).toEqual({ ...task, latestResult: review });
  expect(() => parseTaskRead({ ...task, latestResult: { ...review, findings: { total: 1, critical: 2, high: 0, medium: 0, low: 0 } } })).toThrow();
  expect(() => parseTaskRead({ ...task, latestResult: { ...task.latestResult, turns: undefined } })).toThrow();
  expect(() => parseTaskRead({ ...task, agent: undefined })).toThrow();
});

it('relays the result summary and suggestions within the phone limits, and none from a backend without them', () => {
  expect(parseTaskRead(task)).toEqual(task);
  const { summary: _summary, suggestions: _suggestions, ...older } = task.latestResult;
  expect(parseTaskRead({ ...task, latestResult: older })).toEqual({ ...task, latestResult: { ...older, summary: null, suggestions: [] } });
  for (const bad of [{ summary: '' }, { summary: 'x'.repeat(513) }, { suggestions: ['a', 'a'] }, { suggestions: ['a', 'b', 'c', 'd'] }, { suggestions: [''] },
    { suggestions: ['x'.repeat(257)] }]) {
    expect(() => parseTaskRead({ ...task, latestResult: { ...task.latestResult, ...bad } })).toThrow();
  }
});

it('shows a generic completed summary without inventing a source turn or delivery readiness', () => {
  const summary = { ...task.latestResult, turnID: null, readyForDelivery: null };
  expect(parseTaskRead({ ...task, latestResult: summary })).toEqual({ ...task, latestResult: summary });
});

it('requires a bounded result deadline without changing current task controls', () => {
  for (const expiresAt of [undefined, null, -1, 1.5, true, 253402300800000]) {
    expect(() => parseTaskRead({ ...task, latestResult: { ...task.latestResult, expiresAt } })).toThrow();
  }
  expect(parseTaskRead({ ...task, latestResult: null })).toEqual({ ...task, latestResult: null });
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

it('keeps a bounded plan inside its active turn and discloses omissions', () => {
  const plan = [{ text: 'Inspect the change', state: 'COMPLETED' }, { text: 'Check the result', state: 'IN_PROGRESS' }];
  const planned = { ...task, currentTurn: { ...task.currentTurn, plan } };
  expect(parseTaskRead(planned)).toEqual(planned);
  expect(parseTaskRead({ ...task, currentTurn: null, plan })).toEqual({ ...task, currentTurn: null });
  const shortened = { ...planned, truncated: true, currentTurn: { ...planned.currentTurn, planTruncated: true } };
  expect(parseTaskRead(shortened)).toEqual(shortened);
  expect(() => parseTaskRead({ ...shortened, truncated: false })).toThrow();
  expect(() => parseTaskRead({ ...shortened, currentTurn: { ...shortened.currentTurn, plan: null } })).toThrow();
  expect(() => parseTaskRead({ ...planned, state: 'COMPLETED' })).toThrow();
  for (const invalid of [Array.from({ length: 33 }, () => plan[0]), [{ text: '🧭'.repeat(501), state: 'PENDING' }],
    [{ text: 'Check', state: 'UNKNOWN' }]]) {
    expect(() => parseTaskRead({ ...planned, currentTurn: { ...planned.currentTurn, plan: invalid } })).toThrow();
  }
  expect(() => parseTaskRead({ ...planned, currentTurn: { ...planned.currentTurn, state: 'COMPLETED' } })).toThrow();
});

it('keeps original input separate from confirmed guidance and validates disclosed UTF-8 bounds', () => {
  const originalRequest = { turnID: 'first', text: 'Original request', truncated: false, label: { action: 'Fix conflicts', topic: 'sample/app#12 · onto main' } };
  const request = { kind: 'steer', text: 'Latest confirmed guidance', truncated: false };
  const withInput = { ...task, originalRequest, currentTurn: { ...task.currentTurn, request } };
  expect(parseTaskRead(withInput)).toEqual(withInput);
  expect(parseTaskRead({ ...withInput, goal: 'inferred', currentPrompt: 'old' })).toEqual(withInput);
  for (const invalid of [{ ...request, kind: 'unknown' }, { ...request, text: '🧭'.repeat(4097) }, { ...request, truncated: true }]) {
    expect(() => parseTaskRead({ ...withInput, currentTurn: { ...task.currentTurn, request: invalid } })).toThrow();
  }
  expect(() => parseTaskRead({ ...withInput, originalRequest: { ...originalRequest, truncated: true } })).toThrow();
  expect(parseTaskRead({ ...withInput, truncated: true, originalRequest: { ...originalRequest, truncated: true } })).toBeDefined();
});

it('keeps live subagents inside the current turn and rejects fabricated or undisclosed child identity', () => {
  const child = { id: 'reviewer', parentID: null, label: 'Review the change', state: 'RUNNING', observedAt: 1 };
  const active = { ...task, currentTurn: { ...task.currentTurn, subagents: [child] } };
  expect(parseTaskRead(active)).toEqual(active);
  const stopped = { ...active, currentTurn: { ...active.currentTurn, subagents: [{ ...child, state: 'STOPPED' }] } };
  expect(parseTaskRead(stopped)).toEqual(stopped);
  for (const subagents of [[child, child], [{ ...child, parentID: child.id }], [{ ...child, state: 'WAITING' }],
    [{ ...child, observedAt: -1 }], [{ ...child, label: '🧭'.repeat(501) }], Array.from({ length: 33 }, (_, i) => ({ ...child, id: `child-${i}` }))]) {
    expect(() => parseTaskRead({ ...active, currentTurn: { ...active.currentTurn, subagents } })).toThrow();
  }
  const shortened = { ...active, currentTurn: { ...active.currentTurn, subagentsTruncated: true } };
  expect(() => parseTaskRead(shortened)).toThrow();
  expect(parseTaskRead({ ...shortened, truncated: true })).toEqual({ ...shortened, truncated: true });
  expect(() => parseTaskRead({ ...shortened, truncated: true, currentTurn: { ...shortened.currentTurn, subagents: null } })).toThrow();
  expect(parseTaskRead({ ...active, currentTurn: null })).toEqual({ ...task, currentTurn: null });
});

it('passes a running turn\'s step titles and rejects unknown kinds or too many steps', () => {
  const step = { kind: 'run', target: 'mvn -pl engine test', state: 'running', at: 5 };
  const running = { ...task, currentTurn: { ...task.currentTurn, activity: [step, { kind: 'edit', target: 'src/Batch.java', state: 'done', at: 3 }], activityCount: 12 } };
  expect(parseTaskRead(running)).toEqual(running);
  expect(parseTaskRead({ ...running, currentTurn: { ...running.currentTurn, activity: [{ ...step, output: 'BUILD OUTPUT' }] } }))
    .toEqual({ ...running, currentTurn: { ...running.currentTurn, activity: [step] } });
  expect(() => parseTaskRead({ ...running, currentTurn: { ...running.currentTurn, activity: [{ ...step, kind: 'shell' }] } })).toThrow();
  expect(() => parseTaskRead({ ...running, currentTurn: { ...running.currentTurn, activity: Array(9).fill(step) } })).toThrow();
});

it('relays the related pull requests in the Mac\'s order and rejects unknown relations, states, bounds or rows', () => {
  const own = { relation: 'THIS', repository: 'example/project', number: 12, title: 'Fix the parser', state: 'merged', draft: false,
    taskID: null, taskWorkspaceID: null, taskState: null };
  const started = { relation: 'STARTED_FROM_HERE', repository: 'example/client', number: null, title: 'Update the client', state: null, draft: false,
    taskID: 'started', taskWorkspaceID: 'client', taskState: 'RUNNING' };
  expect(parseTaskRead({ ...task, relatedPullRequests: [own, { ...started, direction: 'UPSTREAM' }] })).toEqual({ ...task, relatedPullRequests: [own, started] });
  for (const changed of [{ relation: 'OTHER' }, { state: 'opened' }, { number: 0 }, { number: 1.5 }, { title: 'x'.repeat(2001) }, { repository: 'x'.repeat(1601) },
    { taskID: 'has space' }, { taskWorkspaceID: '' }, { taskState: 'x'.repeat(33) }, { taskState: undefined }, { draft: null }]) {
    expect(() => parseTaskRead({ ...task, relatedPullRequests: [{ ...own, ...changed }] })).toThrow();
  }
  expect(parseTaskRead({ ...task, relatedPullRequests: Array(30).fill(own) })).toEqual({ ...task, relatedPullRequests: Array(30).fill(own) });
  expect(() => parseTaskRead({ ...task, relatedPullRequests: Array(31).fill(own) })).toThrow();
  expect(() => parseTaskRead({ ...task, relatedPullRequests: undefined })).toThrow();
});

const turn = { turnID: 'turn', state: 'completed', startedAt: 1, endedAt: 2, request: { text: 'Add a benchmark', label: null },
  steps: [{ id: 4, kind: 'edit', tool: null, target: 'src/CatalogCache.java', state: 'done', at: 1, durationMs: null, added: 7, removed: 3 }], stepCount: 5,
  answer: 'Reads now run in parallel.', files: [{ path: 'src/CatalogCache.java', added: 7, removed: 3 }], fileCount: 1, truncated: false, stoppedByYou: false };
const turns = { version: 1, generatedAt: 2, workspaceID: 'workspace', taskID: 'task', turns: [turn], earlier: true, truncated: false };

it('relays a page of turns and drops fields it does not know', () => {
  expect(parseTaskTurns({ ...turns, privatePath: '/private', turns: [{ ...turn, session: 'private' }] })).toEqual(turns);
  expect(() => parseTaskTurns({ ...turns, turns: [{ ...turn, stepCount: 0 }] })).toThrow();
  expect(() => parseTaskTurns({ ...turns, turns: [turn, turn] })).toThrow();
  expect(() => parseTaskTurns({ ...turns, turns: [{ ...turn, steps: [{ ...turn.steps[0], kind: 'secret' }] }] })).toThrow();
});

it('relays the details of one step within the drawn cut', () => {
  const step = { version: 1, generatedAt: 2, workspaceID: 'workspace', taskID: 'task', turnID: 'turn', step: 4, kind: 'run', state: 'failed', head: './mvnw verify',
    lines: [{ kind: 'err', number: null, text: '[ERROR] Missing a Javadoc comment.' }], numbered: false, earlier: 211, later: 0, exitCode: 1, durationMs: 64000,
    added: null, removed: null, deniedAt: null, rows: [], rowCount: 0, attempt: null, attempts: null, nextAt: null };
  expect(parseTaskStep({ ...step, cwd: '/private/worktree' })).toEqual(step);
  expect(() => parseTaskStep({ ...step, lines: Array(41).fill(step.lines[0]) })).toThrow();
  expect(() => parseTaskStep({ ...step, lines: [{ kind: 'out', number: null, text: 'x'.repeat(801) }] })).toThrow();
  const sub = { id: 4, kind: 'search', tool: null, target: '"readAll(" in plugin/storage', state: 'done', at: 1, durationMs: null, added: null, removed: null };
  expect(parseTaskStep({ ...step, kind: 'subagent', rows: [sub], rowCount: 3 })).toEqual({ ...step, kind: 'subagent', rows: [sub], rowCount: 3 });
  expect(() => parseTaskStep({ ...step, kind: 'subagent', rows: [sub, sub], rowCount: 1 })).toThrow();
});
