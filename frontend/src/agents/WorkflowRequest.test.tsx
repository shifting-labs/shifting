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

import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it } from 'vitest';
import { TurnView } from './AgentConversation';
import { parseAgentTurn } from './contracts';
import contracts from './fixtures/agent-contracts-v1.json';
import { assistantAnswer, workflowRequest } from './WorkflowRequest';
import type { AgentTurnDto } from '../types';
import type { TranscriptTurn } from './transcript';

const base = parseAgentTurn(contracts.turn);
const cases = [
  ['CHERRY_PICK', 'Resolve only this cherry-pick.\nSubject: Fix scan', 'Resolve cherry-pick', 'Fix scan'],
  ['REBASE', 'Resolve only this rebase conflict.\nWork branch: topic', 'Resolve rebase', 'topic'],
  ['CONTEXT_BUILD', 'Check the code in directory x', 'Check specifications', 'Candidate gaps'],
  ['CONTEXT_BUILD', 'Reproduce one spec check candidate', 'Verify specification gap', 'Reproduction test'],
  ['CONTEXT_BUILD', 'Learn repository memory for a/b', 'Learn repository memory', 'Maintainer guidance'],
] as const;

function render(durable: AgentTurnDto | undefined, users: TranscriptTurn['users']) {
  return renderToStaticMarkup(<TurnView
    turn={{ turnId: base.id, ordinal: 2, blocks: [], answer: null, startedAt: null, endedAt: null, outcome: null, users }}
    first={false} open={false} now={0} models={[]} durableTurns={durable === undefined ? {} : { [base.id]: durable }}
    activityChoice={{}} previews={{}} agentLabels={{}} onToggle={() => {}} onToggleActivity={() => {}} />);
}

it.each(cases)('folds the %s workflow request to its row over the sent prompt', (kind, prompt, action, topic) => {
  const durable = parseAgentTurn({ ...contracts.turn, workflowRequest: kind });
  const user: TranscriptTurn['users'][number] = { id: 'request', text: prompt, attachments: [], delivery: 'TURN', at: '' };
  const html = render(durable, [user]);
  expect(html).toContain(`class="agt-instruction__action">${action}<`);
  expect(html).toContain(`title="${topic}">${topic}</span>`);
  expect(html).toContain('aria-expanded="false"');
  expect(html).toContain('class="agt-instruction__content" hidden=""');
  expect(html).toContain(`<pre>${prompt}</pre>`);
  expect(html).not.toContain('agt-user__bubble');
  for (const delivery of ['STEER', 'QUEUED'] as const) {
    expect(render(durable, [{ ...user, delivery }])).not.toContain('agt-instruction');
    expect(render(durable, [user, { ...user, id: 'followup', delivery }])).toContain('agt-user__bubble');
  }
  for (const ordinary of [base, undefined]) {
    expect(render(ordinary, [user])).toContain('agt-user__bubble');
    expect(workflowRequest(ordinary, prompt)).toBeNull();
  }
});

it('keeps unknown helper prompts readable and rejects unknown workflow kinds', () => {
  expect(workflowRequest({ ...base, workflowRequest: 'CONTEXT_BUILD' }, 'A new helper request')).toBeNull();
  expect(parseAgentTurn(contracts.turn).workflowRequest).toBeNull();
  expect(() => parseAgentTurn({ ...contracts.turn, workflowRequest: 'USER' })).toThrow();
});

it('shows the answer the Assistant sent for the user as its own row, with a way to mark it wrong', () => {
  const prompt = ['ByteQuay · Decided for the user: Rebase now', 'Your question: The fix is merged on main. Rebase onto it now?',
    'The user handed this decision to ByteQuay\'s Assistant, which answered it from the user\'s own requests in this task: You asked to make the check pass.',
    'Go on with that answer only.'].join('\n');
  const durable = parseAgentTurn({ ...contracts.turn, workflowRequest: 'ASSISTANT_CONTINUATION' });
  expect(assistantAnswer(durable, prompt)).toEqual({ answer: 'Rebase now', because: 'You asked to make the check pass.' });
  const html = render(durable, [{ id: 'answer', text: prompt, attachments: [], delivery: 'TURN', at: '' }]);
  expect(html).toContain('class="agt-instruction__action">Decided for you<');
  expect(html).toContain('Rebase now · You asked to make the check pass.');
  expect(html).toContain('>Wrong</span>');
  expect(html).not.toContain('agt-user__bubble');

  // A typed lookalike, or another continuation of the Assistant's, stays a message.
  expect(assistantAnswer(base, prompt)).toBeNull();
  expect(assistantAnswer(durable, 'ByteQuay · Complete the original request')).toBeNull();
  expect(render(durable, [{ id: 'other', text: 'ByteQuay · Complete the original request', attachments: [], delivery: 'TURN', at: '' }]))
    .toContain('agt-user__bubble');
});
