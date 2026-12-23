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
import { CodeXml, Eye, LoaderCircle, RefreshCw } from 'lucide-react';
import type { PageTarget } from '../workListOpening';
import { errorMessage } from '../errorMessage';
import Toast from '../Toast';
import { findConversationReview } from '../agents/agentConversations';
import type { PullRequestTaskLink } from '../types';
import type { AgentReviewDto } from './agent-review/contracts';
import type { MoreChoice } from '../home/MoreMenu';
import StartPullTaskDialog, { type PullTaskLaunch } from './StartPullTaskDialog';

/** Starting a task on a pull request: one that develops it and one that reviews it, each while it has none and each from its own dialog. A closed pull request starts none. */
export function usePullRequestTaskActions({ repo, number, title, authored, open: accepting, workspaceId, loading, contextError, existingTask, review, onOpen, onRetryContext }: {
  repo: string | undefined;
  number: number | undefined;
  title: string | undefined;
  authored: boolean;
  open: boolean;
  workspaceId?: string;
  loading: boolean;
  contextError: string | null;
  existingTask: boolean;
  review: AgentReviewDto | null;
  onOpen: (target: PageTarget) => void;
  onRetryContext: () => void;
}): {
  choices: MoreChoice[];
  /** Why nothing can start here, for the details. */
  notes: ReactNode;
  /** What a start asks, and why one failed. The page draws it itself, as the header starts tasks with the details put away. */
  dialog: ReactNode;
} {
  const availability = useAgentAvailability(workspaceId);
  const [busy, setBusy] = useState<'development' | 'review' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [starting, setStarting] = useState<'development' | 'review' | null>(null);
  const operation = useRef(false);
  const generation = useRef(0);
  useEffect(() => {
    const current = ++generation.current;
    operation.current = false;
    setBusy(null);
    setError(null);
    setStarting(null);
    return () => { generation.current = current + 1; };
  }, [authored, workspaceId, repo, number]);

  const reviewOf = (link: PullRequestTaskLink | null, workspace: string, at: { repo: string; number: number }) =>
    // A reviewer started before publication can be linked only to the development task.
    findConversationReview(window.bridge, workspace, link?.taskId, at).then(linked => linked ?? review);
  const reviewTarget = (found: AgentReviewDto): PageTarget => ({ kind: 'review', workspaceId: found.workspaceId, reviewId: found.id });
  const taskTarget = (found: PullRequestTaskLink): PageTarget => ({ kind: 'task', workspaceId: found.workspaceId, taskId: found.taskId });

  /** Opens the task this pull request already has, which another window may have started, or asks how to start it. */
  const open = async (kind: 'development' | 'review') => {
    if (workspaceId === undefined || repo === undefined || number === undefined || operation.current) return;
    operation.current = true;
    setBusy(kind);
    setError(null);
    const current = generation.current;
    try {
      const link = await window.bridge.findPullRequestTask(workspaceId, repo, number);
      const found = kind === 'development' ? link && taskTarget(link) : await reviewOf(link, workspaceId, { repo, number }).then(value => value && reviewTarget(value));
      if (current !== generation.current) return;
      if (found !== null) onOpen(found);
      else if (kind === 'development' ? availability.development : availability.review) setStarting(kind);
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
  const start = async (kind: 'development' | 'review', { level, ...launch }: PullTaskLaunch) => {
    if (workspaceId === undefined || repo === undefined || number === undefined) return;
    const current = generation.current;
    const target = kind === 'development'
      ? taskTarget(await window.bridge.assignPullRequestAgent(workspaceId, repo, number, !authored, { ...launch, level }))
      : reviewTarget(await window.bridge.startAgentReview(workspaceId, repo, number, undefined, { ...launch, serviceTier: null }));
    // Leaving the PR suppresses navigation, not the task the click started.
    if (current !== generation.current) return;
    setStarting(null);
    onOpen(target);
  };
  const blocked = loading ? 'Loading workspace…' : contextError !== null ? `Workspace unavailable: ${contextError}`
    : workspaceId === undefined ? 'Add a workspace for this repository to use agent tasks' : null;
  const kinds = (['development', 'review'] as const).filter(kind => kind === 'development' ? availability.development && !existingTask : availability.review && review === null);
  const icon = (kind: 'development' | 'review') => busy === kind
    ? <span className="sh-spinner is-spinning"><LoaderCircle className="pr-task-spinner" size={16} aria-hidden="true" /></span>
    : kind === 'development' ? <CodeXml aria-hidden="true" /> : <Eye aria-hidden="true" />;
  return {
    choices: !accepting || loading ? [] : kinds.map(kind => ({ id: kind, label: kind === 'development' ? 'Start development' : 'Start a review', icon: icon(kind),
      hint: '', title: blocked ?? undefined, disabled: blocked !== null || busy !== null, run: () => { void open(kind); } })),
    notes: contextError !== null && <span className="pr-task-message" role="alert">{contextError}
      <button type="button" aria-label="Retry workspace lookup" title="Retry workspace lookup" onClick={onRetryContext}>
        <RefreshCw size={16} aria-hidden="true" />
      </button>
    </span>,
    dialog: <>
      {error !== null && <Toast text={error} onDismiss={() => setError(null)} />}
      {starting !== null && workspaceId !== undefined && repo !== undefined && number !== undefined && <StartPullTaskDialog key={starting} kind={starting} workspaceId={workspaceId} repo={repo} title={title ?? ''} number={number} authored={authored}
        onStart={launch => start(starting, launch)} onCancel={() => setStarting(null)} />}
    </>,
  };
}
