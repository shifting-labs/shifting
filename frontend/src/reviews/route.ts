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
import { pullRequestFromRoute, pullRequestRoute } from '../githubReference';

/** The run over the reviews asked of the user, on its first one that waits. */
export const REVIEWS = '#/reviews';
/** Its end, once none waits. */
export const REVIEWS_DONE = '#/reviews/done';

/** The run, on one pull request. */
export function reviewRoute({ repo, number }: { repo: string; number: number }): string {
  const slash = repo.indexOf('/');
  return pullRequestRoute({ owner: repo.slice(0, slash), repo: repo.slice(slash + 1), number }).replace('#/pulls/', `${REVIEWS}/`);
}

/** The pull request a route of the run names; null on its start and its end. */
export const reviewFromRoute = (hash: string): { repo: string; number: number } | null =>
  hash.startsWith(`${REVIEWS}/`) ? pullRequestFromRoute(hash.replace(`${REVIEWS}/`, '#/pulls/')) : null;
