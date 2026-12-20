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
import type { WorkStatusValue } from '@shifting/ui/slate';
import type { AgentReviewDto } from './agent-review/contracts';
import { openFindings, reviewStatus } from './agent-review/model';

/** A pull request's review task, as its details list it: what it is doing, or how much it found. */
export function reviewerOf(review: AgentReviewDto): { title: string; status: WorkStatusValue | null; says: string } {
  const view = reviewStatus(review);
  const found = openFindings(review).filter(finding => finding.state === 'OPEN').length;
  return {
    title: review.number === null ? 'Review' : `Review of #${review.number}`,
    status: view.busy ? 'running' : view.tone === 'danger' ? 'failed' : null,
    says: !view.busy && found > 0 ? `${found} finding${found === 1 ? '' : 's'}` : view.chip ?? view.label,
  };
}
