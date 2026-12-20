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
import type { WorkLineageNode } from '@shifting/ui/slate';
import type { AgentTaskDto } from '../types';
import { modelName } from './AgentConversation';
import { zoomReference, type ZoomedReference } from '../githubReference';

/** What started the work, and the page it has in the app. */
export type WorkInput = WorkLineageNode & { target?: Extract<ZoomedReference, { kind: 'issue' | 'jira' }> };

/** What started a task, as Slate's lineage names it: the issue or Jira ticket it was started from, each opening over the page as it does elsewhere. */
export function taskInputs(task: AgentTaskDto): WorkInput[] {
  const issue = task.issueSource;
  const jira = task.jiraSource;
  const workspaceId = task.workspaceId;
  const opens = (target: NonNullable<WorkInput['target']>) => ({ target, onOpen: () => zoomReference(target) });
  return [
    ...issue == null ? [] : [{ kind: 'issue' as const, label: `#${issue.number}`, title: issue.title,
      ...opens({ kind: 'issue', workspaceId, repo: issue.repo, number: issue.number }),
      preview: { title: issue.title, meta: issue.repo, opens: 'Opens the issue' } }],
    ...jira == null ? [] : [{ kind: 'jira' as const, label: jira.key, title: jira.title,
      ...opens({ kind: 'jira', connectionId: jira.connectionId, cloudId: jira.cloudId, issueId: jira.issueId }),
      preview: { title: jira.title, opens: 'Opens the ticket' } }],
  ];
}

/** The task behind a card, read once from the local backend, with its model named as its lane's catalog names it. */
export function useAgentTask(taskId: string | null, workspaceId: string): { task: AgentTaskDto | null; model: string | null } {
  const [read, setRead] = useState<{ task: AgentTaskDto | null; model: string | null }>({ task: null, model: null });
  useEffect(() => {
    if (taskId === null) return;
    let live = true;
    void (async () => {
      const task = await window.bridge.getAgentTask(taskId, workspaceId);
      const id = task.defaults.model;
      const lanes = id === null ? null : await window.bridge.getModelSettings(workspaceId).catch(() => null);
      const models = lanes?.providers.find(lane => lane.id === task.laneId)?.models ?? [];
      if (live) setRead({ task, model: id === null ? null : modelName(models, id) });
    })().catch(() => { /* the card reads without it */ });
    return () => { live = false; };
  }, [taskId, workspaceId]);
  return read;
}
