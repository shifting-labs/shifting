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
import type { WaitingDto } from '../types';

/**
 * What a request card asks the user, as one plain question or step that its main button answers. It follows the button: a step that
 * starts an agent asks whether an agent should, and one that only opens the item says what to do there.
 */
export function requestAsk({ item, group, fixable }: WaitingDto, { fyi = false, drafted = false, inThread = false, from = null, commits = 0, step }: {
  fyi?: boolean;
  /** Its button sends a reply the Assistant drafted. */
  drafted?: boolean;
  /** Its button opens the thread that waits for the user's words. */
  inThread?: boolean;
  /** Who wrote the words a reply answers. */
  from?: string | null;
  /** The commits pushed since the user's review, as far as they are stored. */
  commits?: number;
  step: { reviews: boolean; opensReview: boolean };
}): string {
  if (fyi) return 'You don’t need to do anything.';
  const to = from === null ? '' : ` to ${from}`;
  if (drafted) return `Send this reply${to}? You can change it first.`;
  if (inThread) return `Write a reply${to}.`;
  if (item.action === 'review' || item.action === 're_review') {
    if (step.opensReview) return 'An agent is reviewing this now. Open the review to follow it.';
    const whose = item.author == null ? 'the' : `${item.author}’s`;
    const what = item.action === 'review' ? 'pull request' : commits === 0 ? 'new changes' : commits === 1 ? 'new commit' : `${commits} new commits`;
    return step.reviews ? `Should an agent review ${whose} ${what}?` : `Open it and review ${whose} ${what}.`;
  }
  switch (item.action) {
    case 'merge': return 'Merge this pull request now?';
    case 'mark_ready': return 'Is this draft ready for others to review?';
    case 'rerun': return fixable ? 'Run the failed checks again, or let an agent fix them?' : 'Run the failed checks again?';
    case 'start': return `Should an agent start on this ${item.target.kind === 'JIRA' ? 'ticket' : item.target.kind === 'ISSUE' ? 'issue' : 'work'}?`;
    case 'open': return fixable ? 'Should an agent fix the merge conflict?' : 'Open it and fix the merge conflict.';
    case 'reply': return group === 'people' ? `Open it and reply${to}.` : fixable ? 'Should an agent fix what the review asks for?' : 'Open it and answer the review.';
  }
}
