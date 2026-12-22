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
import { RULE_NOTICE, type AppNotice } from '../notices/contracts';
import type { AgentRuleAction } from '../types';

/** What a rule's card asks and shows, in words for someone who never read what the rule's levels mean. */
export type RuleAsk = {
  rule: string;
  /** Yes opens the rule in Settings, where the click that authorizes it stays; else yes moves it up to Suggest here. */
  activates: boolean;
  question: string;
  /** Where the rule stands: it only watches, or it already prepares work for the user to check. */
  stands: string;
  agreed: number;
  answered: number;
  /** What the user did each time that the rule would have done. */
  record: string;
  now: string;
  then: string;
};

type Words = {
  /** A built-in rule's question; a rule the user wrote is asked about by its name, since its scope can be narrower than these words. */
  question?: string;
  did: string;
  now: string;
  then: string;
};

const ASKS_BEFORE_PUSH = 'The task asks before it pushes, unless Decide for me allows it.';

// By the step the backend names, then the rule's job. `suggest` leaves Watch for Suggest, `activate` leaves Suggest for Act, and `act`
// leaves Watch for Act, for a rule that has no Suggest.
const WORDS: Record<string, Partial<Record<AgentRuleAction, Words>>> = {
  suggest: {
    REVIEW: { question: 'Should an agent prepare a review when someone asks for yours?', did: 'you reviewed the pull request yourself',
      now: 'It only takes notes. You start every review.', then: 'It prepares reviews and keeps what it finds as drafts for you to check.' },
    TASK: { question: 'Should an agent start on issues assigned to you?', did: 'you started a task yourself',
      now: 'It only takes notes. You start every task.', then: 'It starts tasks that only commit on this Mac, for you to check.' },
  },
  activate: {
    REVIEW: { question: 'Should an agent keep preparing reviews without asking you to check each one?', did: 'you used its review as written',
      now: 'It prepares reviews and asks you to check each one.', then: 'It prepares reviews by itself. Nothing is posted until you post it.' },
  },
  act: {
    FIX: { question: 'Should an agent start fixing failed checks and conflicts on your pull requests by itself?', did: 'you pushed to the branch yourself',
      now: 'It only takes notes. You start every fix.', then: `It sends each fix to the pull request’s task. ${ASKS_BEFORE_PUSH}` },
    CHECK: { question: 'Should Shifting send finished work back to its task when it breaks your rules?', did: 'you asked for changes yourself',
      now: 'It only takes notes. You ask for every change.',
      then: `It checks finished work against your pull request rules and sends back what fails, twice at most for each task. ${ASKS_BEFORE_PUSH}` },
    MERGE: { question: 'Should Shifting merge your approved pull requests by itself once checks pass?', did: 'you merged it yourself',
      now: 'It only takes notes. You merge every pull request.', then: 'It merges your pull request once it is approved and checks pass. A merge can’t be undone.' },
    ALLOW: { did: 'you allowed the request yourself',
      now: 'It only takes notes. You answer every request.', then: 'It allows the requests that match the rule, without asking you.' },
  },
};

/** The card of a rule whose record lets it do more, whose task is `rule:<id>:<step>:<job>`; null for a step the app has no words for. */
export function ruleAsk(notice: AppNotice): RuleAsk | null {
  const [rule, step, job] = notice.taskId.slice(RULE_NOTICE.length).split(':');
  const words = WORDS[step]?.[job as AgentRuleAction];
  const counted = /(\d+) of (\d+) times/.exec(notice.message);
  if (words === undefined || counted === null) return null;
  const own = step === 'suggest' ? `Should “${notice.title}” start preparing work for you?` : `Should “${notice.title}” start working by itself?`;
  return {
    rule, activates: step !== 'suggest', stands: step === 'activate' ? 'asks you to check its work now' : 'only watching now',
    question: rule.startsWith('builtin-') ? words.question ?? own : own,
    agreed: Number(counted[1]), answered: Number(counted[2]), record: `${counted[1]} of the last ${counted[2]} times, ${words.did}.`,
    now: words.now, then: words.then,
  };
}
