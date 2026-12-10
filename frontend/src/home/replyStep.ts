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
import type { ActivityMember, CommandMember, TranscriptTurn } from '../agents/transcript';
import type { AgentReviewDto, ReviewMessageDto } from '../pulls/agent-review/contracts';
import { queued } from '../pulls/agent-review/model';

/** What the reviewer answering a private question is doing now. */
export type ReplyStep =
  | { kind: 'waiting' }
  | { kind: 'preparing' }
  | { kind: 'reading'; what: string }
  | { kind: 'running'; what: string }
  | { kind: 'thinking' }
  | { kind: 'writing' };

const running = (member: ActivityMember): member is Exclude<ActivityMember, { kind: 'file' }> =>
  member.kind !== 'file' && (member.state === 'STARTED' || member.state === 'PROGRESS');

const fileName = (path: string): string => path.slice(path.lastIndexOf('/') + 1) || path;

/** What a command that only reads names: its files or what it searches for. */
function readWhat(member: CommandMember): string {
  const named = member.actions.flatMap(action => action.path !== null ? [fileName(action.path)] : action.query !== null ? [`“${action.query}”`] : []);
  if (named.length === 0) return member.description ?? 'files';
  return named.length === 1 ? named[0] : `${named[0]} and ${named.length - 1} more`;
}

/**
 * The step of a question its reviewer is on: Waiting while it is queued, Preparing until its turn shows a step, then Reading, Running or
 * Writing by the step that is running, or Thinking between steps. Null once nothing works on it.
 */
export function replyStep(review: AgentReviewDto, question: ReviewMessageDto | undefined, turns: readonly TranscriptTurn[]): ReplyStep | null {
  if (question === undefined || question.author !== 'USER' || question.developerTaskId != null || review.state !== 'OPEN') return null;
  if (queued(review, question)) return { kind: 'waiting' };
  const active = review.activeTurn;
  if (active === null || active.id !== question.turnId || active.state !== 'ACCEPTED' && active.state !== 'RUNNING') return null;
  const turn = turns.find(each => each.turnId === question.turnId);
  if (turn === undefined || turn.blocks.length === 0 && turn.answer === null) return { kind: 'preparing' };
  const now = turn.blocks.flatMap(block => block.kind === 'activity' ? block.members : []).filter(running).at(-1);
  if (now === undefined) return { kind: 'thinking' };
  if (now.kind === 'tool') return /review_reply$/.test(now.name) ? { kind: 'writing' } : { kind: 'reading', what: now.description ?? 'the review' };
  return now.actions.length > 0 && now.actions.every(action => action.kind !== 'OTHER') ? { kind: 'reading', what: readWhat(now) }
    : { kind: 'running', what: now.description ?? now.command };
}

/** A step in words, as the talk and the composer say it. */
export function stepWords(step: ReplyStep): string {
  switch (step.kind) {
    case 'waiting': return 'Waiting for the reviewer';
    case 'preparing': return 'Preparing';
    case 'reading': return `Reading ${step.what}`;
    case 'running': return `Running ${step.what}`;
    case 'thinking': return 'Thinking';
    case 'writing': return 'Writing the answer';
  }
}

/** The newest question of a talk that no answer followed yet, if any. */
export function openQuestion(messages: readonly ReviewMessageDto[]): ReviewMessageDto | undefined {
  const last = messages.at(-1);
  return last?.author === 'USER' ? last : undefined;
}
