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
let pending: { key: string; target: ReviewNavigationTarget } | null = null;

const pullKey = (repo: string, number: number) => `${repo.toLowerCase()}#${number}`;

/** Has the next PR drawn for this pull request open its Changes at a finding, as Home's review card's View in Changes asks. */
export function requestPullChanges(repo: string, number: number, target: Omit<ReviewNavigationTarget, 'token'>): void {
  pending = { key: pullKey(repo, number), target: { ...target, token: Date.now() } };
}

/** The finding this pull request's Changes was asked to show, once; null when none waits. */
export function takePullChanges(repo: string, number: number): ReviewNavigationTarget | null {
  if (pending === null || pending.key !== pullKey(repo, number)) return null;
  const { target } = pending;
  pending = null;
  return target;
}

let summary: { key: string; findingId: string } | null = null;

/** Has the next PR drawn for this pull request open its Summary at a finding, as Home's finding card's Open in Summary asks. */
export function requestPullSummary(repo: string, number: number, findingId: string): void {
  summary = { key: pullKey(repo, number), findingId };
}

/** The finding this pull request's Summary was asked to show, once; null when none waits. */
export function takePullSummary(repo: string, number: number): string | null {
  if (summary === null || summary.key !== pullKey(repo, number)) return null;
  const { findingId } = summary;
  summary = null;
  return findingId;
}
