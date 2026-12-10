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
import type { ActivityMember, TranscriptTurn } from '../agents/transcript';
import type { AgentReviewDto, ReviewMessageDto } from '../pulls/agent-review/contracts';
import { reviewFixture } from '../pulls/agent-review/fixtures/review';
import { openQuestion, replyStep, stepWords } from './replyStep';

const review = reviewFixture();
const question: ReviewMessageDto = { id: 'm1', findingId: 'f1', author: 'USER', body: 'Are you sure?', targetRevision: 1, turnId: 't1', queuedInputId: null,
  createdAt: '2026-12-11T10:00:00Z' };
const working: AgentReviewDto = { ...review, state: 'OPEN', activeTurn: { id: 't1', state: 'RUNNING', startedAt: '2026-12-11T10:00:01Z', cancellationRequestedAt: null } };
const turn = (members: ActivityMember[]): TranscriptTurn => ({ turnId: 't1', ordinal: 1, users: [], answer: null, startedAt: null, endedAt: null, outcome: null,
  blocks: members.length === 0 ? [] : [{ kind: 'activity', id: 'a', members, startedAt: '2026-12-11T10:00:02Z', endedAt: null }] });
const command = (command: string, actions: { kind: 'READ' | 'LIST_FILES' | 'SEARCH' | 'OTHER'; path?: string; query?: string }[], state: 'PROGRESS' | 'COMPLETED' = 'PROGRESS'): ActivityMember => ({
  kind: 'command', id: command, command, state, output: null, exitCode: null, truncated: false, cwd: null, durationMs: null, description: null,
  actions: actions.map(action => ({ kind: action.kind, path: action.path ?? null, query: action.query ?? null })) });
const tool = (name: string): ActivityMember => ({ kind: 'tool', id: name, name, state: 'STARTED', summary: '', durationMs: null, description: null });

describe('What the reviewer is doing about a question', () => {
  it('follows its turn: preparing, reading, running, thinking, writing', () => {
    const step = (members: ActivityMember[] | null) => {
      const found = replyStep(working, question, members === null ? [] : [turn(members)]);
      return found === null ? null : stepWords(found);
    };
    expect(step(null)).toBe('Preparing');
    expect(step([])).toBe('Preparing');
    expect(step([command('cat a/PlanNodeStatsEstimate.java', [{ kind: 'READ', path: 'a/PlanNodeStatsEstimate.java' }])])).toBe('Reading PlanNodeStatsEstimate.java');
    expect(step([command('rg isAtMost', [{ kind: 'SEARCH', query: 'isAtMost' }, { kind: 'READ', path: 'b/Rule.java' }])])).toBe('Reading “isAtMost” and 1 more');
    expect(step([command('mvn -Dtest=TestPushLimit test', [{ kind: 'OTHER' }])])).toBe('Running mvn -Dtest=TestPushLimit test');
    expect(step([command('cat a.java', [{ kind: 'READ', path: 'a.java' }], 'COMPLETED')])).toBe('Thinking');
    expect(step([tool('mcp__shifting__review_get_context')])).toBe('Reading the review');
    expect(step([tool('shifting/review_reply')])).toBe('Writing the answer');
  });

  it('waits while queued, and has no step for an answered question, someone else’s turn or the dev agent', () => {
    expect(replyStep({ ...working, queuedInputIds: ['q1'] }, { ...question, turnId: null, queuedInputId: 'q1' }, [])).toEqual({ kind: 'waiting' });
    expect(replyStep({ ...working, activeTurn: { id: 't2', state: 'RUNNING', startedAt: null, cancellationRequestedAt: null } }, question, [])).toBeNull();
    expect(replyStep({ ...working, activeTurn: null }, question, [])).toBeNull();
    expect(replyStep(working, { ...question, developerTaskId: 'task-own' }, [])).toBeNull();
    expect(replyStep(working, { ...question, author: 'AGENT' }, [])).toBeNull();
    expect(openQuestion([question, { ...question, id: 'm2', author: 'AGENT' }])).toBeUndefined();
    expect(openQuestion([question])).toBe(question);
  });
});
