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
import { zoomReference, type ZoomedReference } from './githubReference';
import { workspaceAgentTaskRoute, workspaceCherryPickRoute, workspaceLocationFromRoute, workspaceReviewTaskRoute } from './workspaces/model';

/** How a work-list row opens what it names: as the page beside the list, or as a card over the page. */
export type WorkListOpening = 'page' | 'card';

/** What can open as the page beside the work list; Jira tickets keep their card. */
export type PageTarget = Exclude<ZoomedReference, { kind: 'jira' }>;

/** App's one listener shows the target as the page, as ZOOM_REFERENCE's shows a card. */
export const OPEN_AS_PAGE = 'shifting:open-as-page';

const KEY = 'shifting.work-list-opening';

export function readWorkListOpening(): WorkListOpening {
  try { return window.localStorage.getItem(KEY) === 'card' ? 'card' : 'page'; }
  catch { return 'page'; }
}

export function saveWorkListOpening(value: WorkListOpening): void {
  try { window.localStorage.setItem(KEY, value); }
  catch { /* Storage is optional; rows keep opening as pages. */ }
}

/** The page a task, review or cherry-pick has in its workspace; null for anything else. */
export function taskPageRoute(target: ZoomedReference): string | null {
  switch (target.kind) {
    case 'task': return workspaceAgentTaskRoute(target.workspaceId, target.taskId);
    case 'review': return workspaceReviewTaskRoute(target.workspaceId, target.reviewId);
    case 'cherry-pick': return workspaceCherryPickRoute(target.workspaceId, target.executionId);
    default: return null;
  }
}

/**
 * A work-list row opens its item the way Appearance says, over the page you are on, so a row never moves you to another workspace. A task
 * of the workspace already open shows in its Tasks tab. A link, a comment or anything else still opens a card, through zoomReference.
 */
export function openFromWorkList(target: ZoomedReference): void {
  const route = taskPageRoute(target);
  if (route !== null && 'workspaceId' in target && workspaceLocationFromRoute(window.location.hash)?.workspaceId === target.workspaceId) window.location.hash = route;
  else if (readWorkListOpening() === 'page' && target.kind !== 'jira') window.dispatchEvent(new CustomEvent<PageTarget>(OPEN_AS_PAGE, { detail: target }));
  else zoomReference(target);
}

/** A pull request's page and its task's stand in for each other, so folding one side open reads as the same page. A card opens a card over it. */
export function openInPlace(target: PageTarget, asPage: boolean): void {
  if (asPage) window.dispatchEvent(new CustomEvent<PageTarget>(OPEN_AS_PAGE, { detail: target }));
  else zoomReference(target);
}
