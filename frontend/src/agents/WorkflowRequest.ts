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

import type { AgentTurnDto } from '../types';
import type { ReviewRequest } from './InstructionCard';

/**
 * The answer the Assistant sent for the user to a question a turn ended with, and why; only a turn saved as the Assistant's own
 * continuation reads as one, so a typed lookalike stays the user's message.
 */
export function assistantAnswer(turn: AgentTurnDto | undefined, prompt: string): { answer: string; because: string } | null {
  if (turn?.workflowRequest !== 'ASSISTANT_CONTINUATION') return null;
  const answer = /^ByteQuay · Decided for the user: (.+)$/m.exec(prompt)?.[1];
  const because = /^The user handed this decision to ByteQuay's Assistant, which answered it from the user's own requests in this task: (.+)$/m.exec(prompt)?.[1];
  return answer === undefined || because === undefined ? null : { answer, because };
}

/** Prompt text selects a preview only after saved workflow metadata identifies the turn. */
export function workflowRequest(turn: AgentTurnDto | undefined, prompt: string): ReviewRequest | null {
  switch (turn?.workflowRequest) {
    case 'CHERRY_PICK':
      if (prompt.startsWith('Build and test this cherry-picked range')) return {
        action: 'Build and test',
        topic: /^Target branch: (.+)$/m.exec(prompt)?.[1] ?? 'Cherry-picked range',
      };
      // The rebase onto a moved target runs on the cherry-pick's own task.
      if (/^Work branch: /m.test(prompt)) return {
        action: 'Resolve rebase',
        topic: /^Work branch: (.+)$/m.exec(prompt)?.[1] ?? 'Conflicting commit',
      };
      return {
        action: 'Resolve cherry-pick',
        topic: /^Subject: (.+)$/m.exec(prompt)?.[1] ?? 'Conflicting commit',
      };
    case 'REBASE':
      return {
        action: 'Resolve rebase',
        topic: /^Work branch: (.+)$/m.exec(prompt)?.[1] ?? 'Conflicting commit',
      };
    case 'CONTEXT_BUILD':
      if (prompt.startsWith('Check the code')) return {
        action: 'Check specifications', topic: 'Candidate gaps',
      };
      if (prompt.startsWith('Reproduce one spec check candidate')) return {
        action: 'Verify specification gap', topic: 'Reproduction test',
      };
      if (prompt.startsWith('Learn repository memory')) return {
        action: 'Learn repository memory', topic: 'Maintainer guidance',
      };
      return null;
    default:
      return null;
  }
}
