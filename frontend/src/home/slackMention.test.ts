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
import { answerParts, handoffLine, stepParts } from './SlackHandoffTalk';
import { mentionAt, mentionPeople, offersAssistant, peopleIn, withMentions } from './slackMention';
import type { SlackHandoffDto } from '../types';

describe('the reply box\'s @ list', () => {
  it('offers the Assistant only for an @ alone at the start of the box', () => {
    expect(mentionAt('@', 1)).toEqual({ start: 0, query: '', alone: true });
    expect(mentionAt('@As', 3)).toEqual({ start: 0, query: 'as', alone: true });
    expect(mentionAt('thanks @mo', 10)).toEqual({ start: 7, query: 'mo', alone: false });
    expect(mentionAt('@as and more', 3)?.alone).toBe(false);
    expect(mentionAt('mail@example', 12)).toBeNull();
    expect(offersAssistant('ass')).toBe(true);
    expect(offersAssistant('mo')).toBe(false);
  });

  it('lists each person once by any word of their name and mentions them as Slack does', () => {
    const people = peopleIn([{ authorId: 'U0MORGAN', authorName: 'Morgan Ellis-Fairbanks' }, { authorId: 'U0JORDAN', authorName: 'Jordan Mbeki' },
      { authorId: 'U0MORGAN', authorName: 'Morgan Ellis-Fairbanks' }]);
    expect(people).toEqual([{ id: 'U0MORGAN', name: 'Morgan Ellis-Fairbanks' }, { id: 'U0JORDAN', name: 'Jordan Mbeki' }]);
    expect(mentionPeople(people, 'mb')).toEqual([{ id: 'U0JORDAN', name: 'Jordan Mbeki' }]);
    expect(mentionPeople(people, '')).toHaveLength(2);
    expect(withMentions('@Sam and @Sam Rivera, see this', [{ id: 'U0SAM', name: 'Sam' }, { id: 'U0RIVERA', name: 'Sam Rivera' }]))
      .toBe('<@U0SAM> and <@U0RIVERA>, see this');
  });
});

describe('a hand-off\'s answer and status', () => {
  const handoff: SlackHandoffDto = { taskId: 't1', workspaceId: 'ws1', title: 'Hive 403 setting', agent: 'Codex CLI', turnId: 'turn-1', model: null,
    repository: 'acme/engine', branch: null, status: 'RUNNING', approvalId: null, answer: null, reason: null, questions: ['Is it a bug?'], plan: 'Reproduce it',
    letThemKnow: null, at: '2026-12-09T10:00:00Z', endedAt: null, replied: false, ticket: null,
    steps: [{ text: 'Reproduce the hang — hangs 15 min', state: 'COMPLETED' }, { text: 'Time a scan', state: 'IN_PROGRESS' }, { text: 'Write the answer', state: 'PENDING' }] };
  const now = Date.parse('2026-12-09T10:06:00Z');

  it('splits the answer from its evidence, and keeps a message without the shape whole', () => {
    expect(answerParts('Done.\n\n## Answer\n1. Yes.\n2. A bug.\n\n## Evidence\n- ran the repro')).toEqual({ answer: '1. Yes.\n2. A bug.', evidence: '- ran the repro' });
    expect(answerParts('It is a bug.')).toEqual({ answer: 'It is a bug.', evidence: null });
    expect(stepParts('Try the setting — no hang')).toEqual({ step: 'Try the setting', result: 'no hang' });
    expect(stepParts('Write the answer')).toEqual({ step: 'Write the answer', result: null });
  });

  it('says who has the question and how far it is', () => {
    expect(handoffLine(handoff, false, now).text).toBe('Dev agent, running · 1 of 3 · 6m');
    expect(handoffLine(handoff, true, now).text).toBe('Assistant, handing off · now');
    expect(handoffLine({ ...handoff, status: 'NEEDS_YOU' }, false, now).text).toBe('Dev agent asks · 6m');
    expect(handoffLine({ ...handoff, status: 'ANSWERED', endedAt: '2026-12-09T10:24:00Z' }, false, now).text).toBe('Dev agent answered · 24m');
    expect(handoffLine({ ...handoff, status: 'FAILED', steps: [] }, false, now).text).toBe('Couldn’t start');
  });
});
