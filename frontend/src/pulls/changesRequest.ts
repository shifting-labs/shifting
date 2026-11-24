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
import type { ReviewNavigationTarget } from './agent-review/AgentReviewTab';

// ponytail: one pending request at a time, as a comment request; asking for another pull request's finding replaces it.
let pending: { key: string; target: ReviewNavigationTarget | null } | null = null;

const pullKey = (repo: string, number: number) => `${repo.toLowerCase()}#${number}`;

/** Has the next PR drawn for this pull request open its Changes at a finding, as Home's review card's View in Changes asks. */
export function requestPullChanges(repo: string, number: number, target: Omit<ReviewNavigationTarget, 'token'>): void {
  pending = { key: pullKey(repo, number), target: { ...target, token: Date.now() } };
}

/** Has the next PR drawn for this pull request open on its Changes, at its top. */
export function requestPullFiles(repo: string, number: number): void {
  pending = { key: pullKey(repo, number), target: null };
}

/** What this pull request's Changes was asked to show, once: a finding, or null for its top; undefined when nothing waits. */
export function takePullChanges(repo: string, number: number): ReviewNavigationTarget | null | undefined {
  if (pending === null || pending.key !== pullKey(repo, number)) return undefined;
  const { target } = pending;
  pending = null;
  return target;
}
