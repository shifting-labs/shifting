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
import { useAgentAvailability } from '../agents/availability';
import { useEffect, useRef, useState } from 'react';
import { Button } from '@shifting/ui/slate';
import { Eye, GitBranch, LoaderCircle, RefreshCw } from 'lucide-react';
import { workspaceAgentTaskRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { errorMessage } from '../errorMessage';
import { findConversationReview } from '../agents/agentConversations';
import { ConfirmDialog } from '../ConfirmDialog';
import type { AgentReviewDto } from './agent-review/contracts';
import { MoreMenu, type MoreChoice } from '../home/MoreMenu';

export default function PullRequestTaskActions({ repo, number, authored, workspaceId, loading, contextError, existingTask, review, more = [], onNavigate, onRetryContext }: {
  repo: string;
  number: number;
  authored: boolean;
  workspaceId?: string;
  loading: boolean;
  contextError: string | null;
  existingTask: boolean;
  review: AgentReviewDto | null;
  /** The header's other actions; they share this ⋯ with the task action that isn't shown. */
  more?: MoreChoice[];
  onNavigate: (route: string) => void;
  onRetryContext: () => void;
}) {
  const availability = useAgentAvailability(workspaceId);
  const [busy, setBusy] = useState<'development' | 'review' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const operation = useRef(false);
  const generation = useRef(0);
  useEffect(() => {
    const current = ++generation.current;
    operation.current = false;
    setBusy(null);
    setError(null);
    setConfirming(false);
    return () => { generation.current = current + 1; };
  }, [authored, workspaceId, repo, number]);

  const open = async (kind: 'development' | 'review', confirmedOtherAuthor = false) => {
    if (workspaceId === undefined || operation.current) return;
    operation.current = true;
    setBusy(kind);
    setError(null);
    const current = generation.current;
    try {
      let route: string;
      // Leaving the PR suppresses navigation, not the task creation requested by the click.
      const link = await window.bridge.findPullRequestTask(workspaceId, repo, number);
      if (kind === 'development') {
        if (link === null && !availability.development) return;
        if (link === null && !authored && !confirmedOtherAuthor) {
          if (current === generation.current) setConfirming(true);
          return;
        }
        const task = link ?? await window.bridge.assignPullRequestAgent(workspaceId, repo, number, confirmedOtherAuthor);
        route = workspaceAgentTaskRoute(task.workspaceId, task.taskId);
      }
      else {
        // A reviewer started before publication can be linked only to the development task.
        const linkedReview = await findConversationReview(window.bridge, workspaceId, link?.taskId, { repo, number });
        if (linkedReview === null && review === null && !availability.review) return;
        const task = linkedReview ?? review ?? await window.bridge.startAgentReview(workspaceId, repo, number);
        route = workspaceReviewTaskRoute(task.workspaceId, task.id);
      }
      if (current === generation.current) onNavigate(route);
    }
    catch (failure) {
      if (current === generation.current) setError(errorMessage(failure));
    }
    finally {
      if (current === generation.current) {
        operation.current = false;
        setBusy(null);
      }
    }
  };
  const blocked = loading ? 'Loading workspace…' : contextError !== null ? `Workspace unavailable: ${contextError}`
    : workspaceId === undefined ? 'Add a workspace for this repository to use agent tasks' : null;
  const kinds = (['development', 'review'] as const).filter(kind => kind === 'development' ? availability.development || existingTask : availability.review || review !== null);
  // One filled action: Review on someone else's pull request, Development on your own; the other waits behind ⋯.
  const [shown, ...hidden] = [...kinds].sort((left, right) => Number(right === (authored ? 'development' : 'review')) - Number(left === (authored ? 'development' : 'review')));
  const assigned = (kind: 'development' | 'review') => kind === 'development' ? existingTask : review !== null;
  const label = (kind: 'development' | 'review') => kind === 'development' ? 'Development' : 'Review';
  const icon = (kind: 'development' | 'review') => busy === kind
    ? <span className="sh-spinner is-spinning"><LoaderCircle className="pr-task-spinner" size={16} aria-hidden="true" /></span>
    : kind === 'development' ? <GitBranch aria-hidden="true" /> : <Eye aria-hidden="true" />;
  const title = (kind: 'development' | 'review') => blocked ?? (kind === 'development'
    ? existingTask ? 'Open assigned development task' : 'Create development task'
    : review !== null ? 'Open assigned review task' : 'Start review task');
  const choices: MoreChoice[] = [
    ...hidden.map(kind => ({ id: kind, label: label(kind), icon: icon(kind), hint: assigned(kind) ? 'Assigned' : '',
      disabled: blocked !== null || busy !== null, run: () => { void open(kind); } })),
    ...more,
  ];
  return <>
    {shown !== undefined && <Button type="button" size="sm" aria-label={label(shown)}
      aria-description={assigned(shown) ? 'Task assigned' : undefined} title={title(shown)}
      disabled={blocked !== null || busy !== null} onClick={() => { void open(shown); }}>
      {icon(shown)}{label(shown)}{assigned(shown) && <AssignedDot />}
    </Button>}
    {choices.length > 0 && <MoreMenu options={choices} />}
    {busy !== null && <span className="pr-task-message" role="status">{busy === 'development' ? 'Opening development task…' : 'Opening review task…'}</span>}
    {contextError !== null && <span className="pr-task-message" role="alert">{contextError}
      <button type="button" aria-label="Retry workspace lookup" title="Retry workspace lookup" onClick={onRetryContext}>
        <RefreshCw size={16} aria-hidden="true" />
      </button>
    </span>}
    {error !== null && <span className="pr-task-message" role="alert">{error}</span>}
    {confirming && <ConfirmDialog title="Work on someone else's PR?" confirmLabel="Create task"
      onConfirm={() => { setConfirming(false); void open('development', true); }} onCancel={() => setConfirming(false)}>
      <p>The agent works on its own local branch. Nothing is pushed unless you ask.</p>
    </ConfirmDialog>}
  </>;
}

/** Marks an action whose task already exists; its accessible description says so too. */
function AssignedDot() {
  return <span className="size-2 rounded-full bg-success" data-assigned aria-hidden="true" />;
}
