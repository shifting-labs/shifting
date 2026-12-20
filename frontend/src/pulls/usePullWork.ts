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
import { useTaskCardState } from '../agents/attention';
import { useAgentTask } from '../agents/lineage';
import { useRelatedPullRequests } from '../agents/RelatedPullRequests';
import { relativeTime } from '@shifting/ui/relativeTime';
import { zoomReference } from '../githubReference';
import type { AgentTaskDto, PullRequestTaskLink } from '../types';
import type { PageTarget } from '../workListOpening';
import type { AgentReviewDto } from './agent-review/contracts';
import type { PullTask, PullWork } from './PullDetails';
import { reviewerOf } from './reviewerOf';
import type { usePullRequestTaskActions } from './PullRequestTaskActions';

const STATUS = { 'Needs you': 'needs-you', Running: 'running', Failed: 'failed' } as const;

/** A development task as a page lists it: what it is called and what it is doing. */
export function useDevelopmentTask(link: PullRequestTaskLink | null): { task: AgentTaskDto | null; row: Pick<PullTask, 'kind' | 'title' | 'status' | 'says'> | null } {
  const card = useTaskCardState(link?.workspaceId ?? null, link?.taskId ?? null);
  const { task } = useAgentTask(link?.taskId ?? null, link?.workspaceId ?? '');
  const status = card !== null && card.label in STATUS ? STATUS[card.label as keyof typeof STATUS] : null;
  return { task, row: link === null ? null : { kind: 'development', title: task?.title ?? 'Development task', status,
    says: status === 'running' ? 'Working' : status === null ? task === null ? null : relativeTime(task.updatedAt) : card?.label ?? null } };
}

/** The work around a pull request, for a page that is not its development task's own. */
export function usePullWork({ developerTask, review, reviewOpen, onShowReview, actions, onOpen }: {
  developerTask: PullRequestTaskLink | null;
  review: AgentReviewDto | null;
  /** Whether the review's conversation is beside the page; undefined where it has none here. */
  reviewOpen?: boolean;
  onShowReview?: () => void;
  actions: ReturnType<typeof usePullRequestTaskActions>;
  onOpen: (target: PageTarget) => void;
}): PullWork {
  const { task, row } = useDevelopmentTask(developerTask);
  const related = useRelatedPullRequests(developerTask?.workspaceId, developerTask?.taskId);
  const reviewer = review === null ? null : reviewerOf(review);
  return {
    tasks: [
      ...developerTask === null || row === null ? [] : [{ ...row, open: false, onOpen: () => onOpen({ kind: 'task', workspaceId: developerTask.workspaceId, taskId: developerTask.taskId }) }],
      ...review === null || reviewer === null ? [] : [{ kind: 'review' as const, ...reviewer, status: reviewOpen === true ? null : reviewer.status, open: reviewOpen === true,
        onOpen: onShowReview ?? (() => onOpen({ kind: 'review', workspaceId: review.workspaceId, reviewId: review.id })) }],
    ],
    start: actions.choices, notes: actions.notes, task, related,
    onPick: item => {
      if (item.pullRequest !== null) zoomReference({ kind: 'pull', repo: item.repo, number: item.pullRequest.number });
      else if (item.task !== null) zoomReference({ kind: 'task', workspaceId: item.task.workspaceId, taskId: item.task.taskId });
    },
  };
}
