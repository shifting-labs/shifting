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

import { zoomReference } from '../githubReference';
import type { GoalItemDto, UnifiedWorkItem, WorkItemContextLink } from './contracts';

/**
 * Opens a Jira ticket's development composer over the page, with an instruction the user reviews and sends; `replaces` starts
 * another attempt after that ended task. With `send`, as from an Epic's Run, the composer sends the instruction itself.
 */
export function startTicket(reference: string, instruction: string, replaces?: string, send = false): void {
  const [connectionId, cloudId, issueId] = reference.split(':');
  zoomReference({ kind: 'jira', connectionId, cloudId, issueId, start: true, draft: instruction, replaces, send });
}

/** Opens a goal item where the app shows it: a pull request, issue or ticket over the page, a task as its screen. */
export function openGoalItem(item: Pick<GoalItemDto, 'kind' | 'key'>, workspaceId: string, onOpenTask: (taskId: string) => void): void {
  if (item.kind === 'TASK') {
    onOpenTask(item.key);
    return;
  }
  if (item.kind === 'JIRA') {
    const [connectionId, cloudId, issueId] = item.key.split(':');
    zoomReference({ kind: 'jira', connectionId, cloudId, issueId });
    return;
  }
  const { repo, number } = numberedKey(item.key);
  zoomReference(item.kind === 'PULL_REQUEST' ? { kind: 'pull', repo, number, workspaceId } : { kind: 'issue', repo, number, workspaceId });
}

/** A pull request's or issue's key, `owner/repo#number`, as its repository and number. */
export function numberedKey(key: string): { repo: string; number: number } {
  const hash = key.lastIndexOf('#');
  return { repo: key.slice(0, hash), number: Number(key.slice(hash + 1)) };
}

/** Opens work linked to a work item. A resolved alias is local even if `catalog` was read before the target was imported or published. */
export function openContextLink(link: Pick<WorkItemContextLink, 'id' | 'targetId' | 'source' | 'reference'>, workspaceId: string, catalog: UnifiedWorkItem[]): void {
  const local = catalog.find(item => item.id === link.id)?.work;
  if (local || link.source === 'LOCAL' || link.id !== link.targetId) zoomReference({ kind: 'work', workspaceId, itemId: local?.id ?? link.id });
  else if (link.reference !== null) openGoalItem(link.reference, workspaceId, () => {});
}
