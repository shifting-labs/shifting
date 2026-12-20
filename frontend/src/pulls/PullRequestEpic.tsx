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
import { useEffect, useState } from 'react';
import { epicLink, findWorkItem } from '../agents/WorkItemPrompt';
import { zoomReference } from '../githubReference';
import type { UnifiedWorkItem, WorkItemDto } from '../workitems/contracts';
import { epicWork } from '../workspaces/epics';

export type PullRequestEpic = { workspaceId: string; epic: UnifiedWorkItem; label: string; work: WorkItemDto[] };

/** The Epic whose work this pull request delivers; null when it has none. */
export function usePullRequestEpic(workspaceId: string | undefined, repo: string, number: number): PullRequestEpic | null {
  const key = `${workspaceId ?? ''}:${repo}#${number}`;
  const [found, setFound] = useState<{ key: string; value: PullRequestEpic } | null>(null);
  useEffect(() => {
    if (workspaceId === undefined) return;
    let active = true;
    void Promise.resolve().then(async () => {
      const items = await window.bridge.listUnifiedWorkItems(workspaceId);
      const pull = `${repo.toLowerCase()}#${number}`;
      // Epic work names its pull request once Shifting follows it; before that, and only then, the task that opened it tells.
      const delivering = items.find(item => item.work?.epicId && item.work.links.some(link => link.kind === 'PULL_REQUEST' && link.key === pull));
      const task = delivering === undefined ? await window.bridge.findPullRequestTask(workspaceId, repo, number) : null;
      const source = delivering !== undefined ? findWorkItem(items, { itemId: delivering.id }) : task === null ? null : findWorkItem(items, { taskId: task.taskId });
      const epicId = source?.item.work?.epicId;
      if (!active || !source?.epic || !epicId) return;
      setFound({ key, value: { workspaceId, epic: source.epic, label: [source.epic.reference?.label, source.epic.title].filter(Boolean).join(' · '),
        work: epicWork(items.flatMap(item => item.work === null ? [] : [item.work]), epicId) } });
    }).catch(() => {});
    return () => { active = false; };
  }, [key, workspaceId, repo, number]);
  return found?.key === key ? found.value : null;
}

export function openEpic(value: PullRequestEpic): void {
  const link = epicLink(value.workspaceId, value.epic);
  if (link !== null) zoomReference(link.target);
}
