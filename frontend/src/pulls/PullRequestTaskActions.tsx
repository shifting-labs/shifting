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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import { CodeXml, Eye, LoaderCircle, RefreshCw } from 'lucide-react';
import type { PageTarget } from '../workListOpening';
import { errorMessage } from '../errorMessage';
import { findConversationReview } from '../agents/agentConversations';
import { ConfirmDialog } from '../ConfirmDialog';
import type { AgentReviewDto } from './agent-review/contracts';
import type { MoreChoice } from '../home/MoreMenu';

/**
 * Starting a task on a pull request. While the task its viewer would start does not exist, that is the page's one filled button: Review on
 * someone else's pull request, Start development on your own. The other, and one that exists, wait in the header's menu.
 */
export function usePullRequestTaskActions({ repo, number, authored, open: accepting, workspaceId, loading, contextError, existingTask, review, onOpen, onRetryContext }: {
  repo: string | undefined;
  number: number | undefined;
  authored: boolean;
  /** A closed pull request offers its tasks in the menu alone. */
  open: boolean;
  workspaceId?: string;
  loading: boolean;
  contextError: string | null;
  existingTask: boolean;
  review: AgentReviewDto | null;
  onOpen: (target: PageTarget) => void;
  onRetryContext: () => void;
}): { button: ReactNode; choices: MoreChoice[]; notes: ReactNode } {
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
    if (workspaceId === undefined || repo === undefined || number === undefined || operation.current) return;
    operation.current = true;
    setBusy(kind);
    setError(null);
    const current = generation.current;
    try {
      let target: PageTarget;
      // Leaving the PR suppresses navigation, not the task creation requested by the click.
      const link = await window.bridge.findPullRequestTask(workspaceId, repo, number);
      if (kind === 'development') {
        if (link === null && !availability.development) return;
        if (link === null && !authored && !confirmedOtherAuthor) {
          if (current === generation.current) setConfirming(true);
          return;
        }
        const task = link ?? await window.bridge.assignPullRequestAgent(workspaceId, repo, number, confirmedOtherAuthor);
        target = { kind: 'task', workspaceId: task.workspaceId, taskId: task.taskId };
      }
      else {
        // A reviewer started before publication can be linked only to the development task.
        const linkedReview = await findConversationReview(window.bridge, workspaceId, link?.taskId, { repo, number });
        if (linkedReview === null && review === null && !availability.review) return;
        const task = linkedReview ?? review ?? await window.bridge.startAgentReview(workspaceId, repo, number);
        target = { kind: 'review', workspaceId: task.workspaceId, reviewId: task.id };
      }
      if (current === generation.current) onOpen(target);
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
  const own = authored ? 'development' : 'review';
  const assigned = (kind: 'development' | 'review') => kind === 'development' ? existingTask : review !== null;
  const label = (kind: 'development' | 'review') => kind === 'development' ? assigned(kind) ? 'Open development' : 'Start development' : assigned(kind) ? 'Open review' : 'Review';
  const icon = (kind: 'development' | 'review') => busy === kind
    ? <span className="sh-spinner is-spinning"><LoaderCircle className="pr-task-spinner" size={16} aria-hidden="true" /></span>
    : kind === 'development' ? <CodeXml aria-hidden="true" /> : <Eye aria-hidden="true" />;
  const title = (kind: 'development' | 'review') => blocked ?? (kind === 'development'
    ? existingTask ? 'Open assigned development task' : 'Create development task'
    : review !== null ? 'Open assigned review task' : 'Start review task');
  const offered = accepting && !loading && kinds.includes(own) && !assigned(own);
  return {
    button: offered && <Button type="button" size="sm" title={title(own)} disabled={blocked !== null || busy !== null} onClick={() => { void open(own); }}>{icon(own)}{label(own)}</Button>,
    // The header's own icon shows the development task, or the review while there is no other.
    choices: kinds.filter(kind => (!offered || kind !== own) && !(assigned(kind) && (kind === 'development' || !existingTask))).map(kind => ({ id: kind, label: label(kind), icon: icon(kind), hint: '',
      disabled: blocked !== null || busy !== null, run: () => { void open(kind); } })),
    notes: <>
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
    </>,
  };
}
