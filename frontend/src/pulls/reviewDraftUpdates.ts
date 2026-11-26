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
import type { Bridge, PullRequestRoute } from '../types';
import type { ReviewDraftDto } from './agent-review/contracts';
import { latestReviewDraft } from './agent-review/model';

const CHANGED = 'bytequay:review-draft-changed';
type DraftUpdate = { repo: string; number: number; route: PullRequestRoute | undefined; draft?: ReviewDraftDto; submitted?: true };
const drafts = new WeakMap<Bridge, Map<string, ReviewDraftDto>>();

export function reviewDraftChanged(bridge: Bridge, update: DraftUpdate): void {
  if (update.draft !== undefined) {
    rememberReviewDraft(bridge, reviewDraftKey(update.route, update.repo, update.number), update.draft);
  }
  window.dispatchEvent(new CustomEvent(CHANGED, { detail: update }));
}

export function onReviewDraftChanged(listener: (update: DraftUpdate) => void): () => void {
  const received = (event: Event) => listener((event as CustomEvent<DraftUpdate>).detail);
  window.addEventListener(CHANGED, received);
  return () => window.removeEventListener(CHANGED, received);
}

export function reviewDraftRouteKey(route: PullRequestRoute | undefined): string | number | undefined {
  return typeof route === 'object' ? route.accountId : route;
}

export function reviewDraftKey(route: PullRequestRoute | undefined, repo: string | null, number: number | null): string {
  return JSON.stringify([reviewDraftRouteKey(route), repo?.toLowerCase(), number]);
}

export function cachedReviewDraft(bridge: Bridge, key: string): ReviewDraftDto | null {
  return drafts.get(bridge)?.get(key) ?? null;
}

/** Keep recent accepted snapshots for navigation and transient read failures. Writes still read or validate the saved version. */
export function rememberReviewDraft(bridge: Bridge, key: string, draft: ReviewDraftDto): ReviewDraftDto {
  let cache = drafts.get(bridge);
  if (cache === undefined) {
    cache = new Map();
    drafts.set(bridge, cache);
  }
  const previous = cache.get(key);
  if (previous !== undefined && latestReviewDraft(previous, draft) === previous) return previous;
  cache.delete(key);
  cache.set(key, draft);
  if (cache.size > 32) {
    const oldest = cache.keys().next().value;
    if (oldest !== undefined) cache.delete(oldest);
  }
  return draft;
}
