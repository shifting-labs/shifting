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

/** How a work-list row opens a pull request, issue or work item: as the page beside the list, like a task, or as a card over the page. */
export type WorkListOpening = 'page' | 'card';

/** What can open as the page beside the work list; tasks are pages already, and Jira tickets keep their card. */
export type PageTarget = Extract<ZoomedReference, { kind: 'pull' | 'issue' | 'work' }>;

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

/** A work-list row opens its item the way Appearance says. A link, a comment or anything else still opens a card, through zoomReference. */
export function openFromWorkList(target: ZoomedReference): void {
  if (readWorkListOpening() === 'page' && (target.kind === 'pull' || target.kind === 'issue' || target.kind === 'work')) {
    window.dispatchEvent(new CustomEvent<PageTarget>(OPEN_AS_PAGE, { detail: target }));
  }
  else zoomReference(target);
}
