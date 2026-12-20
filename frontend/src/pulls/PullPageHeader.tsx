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
import { useContext, type ComponentProps } from 'react';
import { useTaskCardState } from '../agents/attention';
import { useAgentTask } from '../agents/lineage';
import { useRelatedPullRequests } from '../agents/RelatedPullRequests';
import RunNumbers, { NeedsDecision, useRunUsage } from '../agents/RunNumbers';
import { useRunningTasks } from '../agents/RunningTasks';
import { zoomReference } from '../githubReference';
import { pullRequestItem } from '../home/attention';
import { useAttentionVisit } from '../home/useAttentionVisit';
import type { PullRequestTaskLink } from '../types';
import { openInPlace, type PageTarget } from '../workListOpening';
import type { PaneToggle } from '../WorkHeader';
import { ZoomAsPage } from '../Zoom';
import type { AgentReviewDto } from './agent-review/contracts';
import { reviewStatus } from './agent-review/model';
import PullRequestHeader from './PullRequestHeader';
import { usePullRequestWorkspace } from './PullRequestWorkspace';

const STATUS = { 'Needs you': 'needs-you', Running: 'running', Failed: 'failed' } as const;

/**
 * The header over a pull request's own page. Its task is folded away, so the header says what that task is doing and unfolds it in the
 * page's place. A review's page has both sides and hands over its own `panes`.
 */
export default function PullPageHeader({ pr, developerTask, review, panes, leave, ...header }: {
  developerTask: PullRequestTaskLink | null;
  review: AgentReviewDto | null;
  panes?: { task: PaneToggle; pull: PaneToggle };
  /** Asks about unsaved work first. */
  leave: (act: () => void) => void;
} & Pick<ComponentProps<typeof PullRequestHeader>, 'pr' | 'detail' | 'workspaceId' | 'compact' | 'threads' | 'choices' | 'taskChoices' | 'actions' | 'refreshing' | 'onRefresh' | 'onDetailUpdate'>) {
  const asPage = useContext(ZoomAsPage);
  const workspaceId = usePullRequestWorkspace();
  useAttentionVisit(header.detail === null ? null : pullRequestItem(pr, 'updated', workspaceId ?? null));
  const developer = useTaskCardState(developerTask?.workspaceId ?? null, developerTask?.taskId ?? null);
  const { task } = useAgentTask(developerTask?.taskId ?? null, developerTask?.workspaceId ?? '');
  const related = useRelatedPullRequests(developerTask?.workspaceId, developerTask?.taskId);
  const reviewing = review !== null && reviewStatus(review).busy === true;
  const developing = developer?.label === 'Running';
  const usage = useRunUsage(developing && developerTask !== null ? developerTask.taskId : null);
  const run = useRunningTasks().find(candidate => candidate.status === 'RUNNING'
    && (developing ? candidate.id === developerTask?.taskId : reviewing && candidate.targetId === review?.id));
  const target: PageTarget | null = developerTask !== null ? { kind: 'task', workspaceId: developerTask.workspaceId, taskId: developerTask.taskId }
    : review !== null ? { kind: 'review', workspaceId: review.workspaceId, reviewId: review.id } : null;
  const openTask = () => { if (target !== null) leave(() => openInPlace(target, asPage)); };
  const status = developer !== null && developer.label in STATUS ? STATUS[developer.label as keyof typeof STATUS] : reviewing ? 'running' : null;
  return <PullRequestHeader key={`${pr.repo.toLowerCase()}#${pr.number}`} {...header} pr={pr} task={task} onOpenTask={openTask} related={related}
    panes={panes ?? { task: { shown: false, onToggle: openTask, disabled: target === null ? 'No task yet' : undefined, status }, pull: { shown: true } }}
    live={developer?.label === 'Needs you' ? <NeedsDecision onOpen={openTask} />
      : developing || reviewing ? <RunNumbers startedAt={run?.startedAt ?? null} usage={usage} model={run?.model} /> : null}
    onPickRelated={item => {
      if (item.pullRequest === null) {
        if (item.task !== null) zoomReference({ kind: 'task', workspaceId: item.task.workspaceId, taskId: item.task.taskId });
      }
      else if (item.repo.toLowerCase() !== pr.repo.toLowerCase() || item.pullRequest.number !== pr.number) {
        zoomReference({ kind: 'pull', repo: item.repo, number: item.pullRequest.number });
      }
    }} />;
}
