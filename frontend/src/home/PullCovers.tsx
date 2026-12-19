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
import { Layers, MessageCircleQuestion } from 'lucide-react';
import { Choice, ChoiceGroup } from '@shifting/ui/slate';
import { plainLine } from '../agents/markdown';
import type { PullDecisionDto } from '../types';

/** "a, b and c". */
export const listed = (parts: readonly string[]): string =>
  parts.length < 2 ? parts.join('') : `${parts.slice(0, -1).join(', ')} and ${parts[parts.length - 1]}`;

/** What the card's answer settles besides itself, on one line over its buttons. */
export function CoversLine({ decision }: { decision?: PullDecisionDto }) {
  if (decision === undefined || decision.covers.length === 0) return null;
  return <p className="request-read" title="One answer settles all of it"><Layers size={14} aria-hidden="true" /><span>Also covers {listed(decision.covers)}.</span></p>;
}

/** The question the pull request's task had open, which the card's fix carries along with the answer picked here, if any. */
export function OpenQuestion({ decision, picked, disabled, onPick }: {
  decision?: PullDecisionDto; picked: string | null; disabled: boolean; onPick: (answer: string) => void;
}) {
  const question = decision?.question ?? null;
  if (question === null) return null;
  return <div className="request-question">
    <p className="request-read"><MessageCircleQuestion size={14} aria-hidden="true" /><span>The agent also asked: {plainLine(question.text)}</span></p>
    {question.options.length > 0 && <ChoiceGroup aria-label="Answers to the agent’s question" value={picked ?? ''} disabled={disabled} onValueChange={onPick}>
      {question.options.map(option => <Choice key={option} value={option} title={option} />)}
    </ChoiceGroup>}
  </div>;
}

/** Words to the pull request's task, with what it was not asked yet, so one answer tells it everything the card stood for. */
export const withAlso = (words: string, also: string | null | undefined): string => also == null ? words : `${words}\n\nThe pull request also needs this. ${also}`;
