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
import { useAsyncAction } from '../useAsyncAction';
import { useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import AddRepoModal from '../AddRepoModal';
import { useAgentAvailability } from '../agents/availability';
import { useTaskDiscussions } from '../agents/discussions/useTaskDiscussions';
import { commentFixPrompt, requestTaskFix } from '../agents/taskFix';
import { settingsRoute } from '../settings/routes';
import type { AgentTaskDto, PullRequestDto } from '../types';
import type { AgentReviewDto } from './agent-review/contracts';
import { privateThreadSource, reviewThreadBridge, type PrivateThreadSource } from './PrivateThread';
import { prepareReviewer } from './prepareReviewer';
import { useReviewCommentHistory } from './useReviewCommentHistory';

function WatchCommentRepository({ repo, onWatched }: { repo: string; onWatched: () => void }) {
  const [repositoryId, setRepositoryId] = useState<number | null>(null);
  const { busy, error, run } = useAsyncAction();
  const watch = () => run(async () => {
    const repositories = await window.bridge.searchRepositories(repo, 30);
    const match = repositories.find(candidate => candidate.fullName.toLowerCase() === repo.toLowerCase());
    if (!match) throw new Error(`Could not find ${repo}. Check your access and try again.`);
    setRepositoryId(match.id);
  });
  const added = () => { setRepositoryId(null); onWatched(); };
  return <>
    <button type="button" disabled={busy} onClick={() => { void watch(); }}>{busy ? 'Loading repository…' : 'Watch repository'}</button>
    {error !== null && <span role="alert">{error}</span>}
    {repositoryId !== null && createPortal(<AddRepoModal initialRepositoryId={repositoryId} onAdded={added}
      onOpenWorkspace={added} onClose={() => setRepositoryId(null)} />, document.body)}
  </>;
}

/** Comment discussions can prepare their working copy on the first question, without running a review. */
export function usePullCommentThreads({ pr, fixable, workspaceId, review, task, loading, error, active, onReviewChange, onReload }: {
  pr: Pick<PullRequestDto, 'repo' | 'number'> | null;
  /** The viewer's own open pull request, whose comments its development task can fix. */
  fixable: boolean;
  workspaceId: string | undefined;
  review: AgentReviewDto | null;
  task: AgentTaskDto | null;
  loading: boolean;
  error: string | null;
  active: boolean;
  onReviewChange: (review: AgentReviewDto) => void;
  onReload: () => void;
}): PrivateThreadSource | undefined {
  const scope = pr === null ? null : `${workspaceId ?? ''}:${pr.repo.toLowerCase()}#${pr.number}`;
  const current = useRef(scope);
  current.current = scope;
  const preparing = useRef(new Set<string>());
  const [preparingScope, setPreparingScope] = useState<string | null>(null);
  const availability = useAgentAvailability(workspaceId);
  const fixKeys = useRef(new Map<string, string>());
  // Wait for task discovery before choosing where a new discussion belongs.
  const threadReview = task !== null || loading || review?.replay !== undefined || review?.number === null ? null : review;
  const host = task !== null ? { taskId: task.id, workspaceId: task.workspaceId }
    : threadReview === null ? null : { taskId: threadReview.task.id, workspaceId: threadReview.workspaceId };
  const discussions = useTaskDiscussions(host, {
    active,
    bridge: threadReview === null ? undefined : reviewThreadBridge(threadReview.id),
    disabledReason: threadReview?.state === 'CLOSED' ? 'This review has ended, so its threads are read-only' : null,
  });
  const source = pr === null ? undefined : privateThreadSource(discussions, pr,
    threadReview === null ? undefined : 'The agent is answering another question on this review', workspaceId);
  const contextReason = loading ? 'Loading PR context…' : error !== null ? `PR context unavailable: ${error}` : null;
  const sendDisabledReason = contextReason
    ?? (host === null && workspaceId === undefined && pr !== null ? `Watch ${pr.repo} to ask the agent about its code.` : null);
  const preparedSource: PrivateThreadSource | undefined = pr === null || scope === null || source === undefined
    || (task === null && (review?.replay !== undefined || review?.number === null)) ? undefined : {
    ...source,
    agent: task !== null ? 'DEVELOPER' : 'REVIEWER',
    taskId: host?.taskId ?? null,
    busy: source.busy || preparingScope === scope,
    busyReason: preparingScope === scope ? 'Preparing PR context…' : source.busyReason,
    sendDisabledReason,
    sendingLabel: preparingScope === scope ? 'Preparing PR context…' : undefined,
    setup: error !== null ? <button type="button" onClick={onReload}>Retry context lookup</button>
      : !loading && host === null && workspaceId === undefined ? <WatchCommentRepository key={scope} repo={pr.repo} onWatched={onReload} /> : undefined,
    modelSettingsHref: settingsRoute('models'),
    fixDisabledReason: contextReason ?? (workspaceId === undefined ? `Watch ${pr.repo} to start a development task on it.` : null),
    fix: !fixable || !availability.any ? undefined : async (comment, launch) => {
      if (workspaceId === undefined) throw new Error(`Watch ${pr.repo} to start a development task on it.`);
      // Read again on each click: an earlier comment may have started the task, and a completed one takes no more turns.
      const found = await window.bridge.findPullRequestTask(workspaceId, pr.repo, pr.number);
      let target = found !== null && (await window.bridge.getAgentTask(found.taskId, found.workspaceId)).state !== 'COMPLETED' ? found : null;
      if (target === null) {
        if (launch === undefined) return 'choose-agent';
        target = await window.bridge.assignPullRequestAgent(workspaceId, pr.repo, pr.number, false, launch);
        if (current.current === scope) onReload();
      }
      const message = commentFixPrompt(comment);
      await requestTaskFix(window.bridge, fixKeys.current, message, target.taskId, target.workspaceId, message);
      return target;
    },
    ask: async (key, question, to, shared = []) => {
      if (sendDisabledReason !== null) throw new Error(sendDisabledReason);
      if (preparing.current.has(scope)) throw new Error('Preparing PR context…');
      if (host !== null) return source.ask(key, question, to, shared);
      if (workspaceId === undefined) throw new Error('Watch this repository to ask the agent.');
      preparing.current.add(scope);
      setPreparingScope(scope);
      try {
        const prepared = await prepareReviewer(workspaceId, pr.repo, pr.number);
        if (current.current === scope) onReviewChange(prepared);
        await window.bridge.askReviewCommentThread(prepared.id, key, question, ...shared.length === 0 ? [] : [shared]);
        if (current.current === scope) await discussions.refresh();
      }
      finally {
        preparing.current.delete(scope);
        setPreparingScope(value => value === scope ? null : value);
      }
    },
  };
  // Only the user's own pull request: its first question to the dev agent makes the task, as its page's button does.
  const startDeveloper = !fixable || task !== null || loading || pr === null || workspaceId === undefined ? undefined
    : async (key: string, question: string, shared: string[]) => {
      const { taskId, workspaceId: owner } = await window.bridge.assignPullRequestAgent(workspaceId, pr.repo, pr.number, false);
      await window.bridge.askTaskDiscussionComment({ taskId, workspaceId: owner, repo: pr.repo, number: pr.number, key, question, ...shared.length === 0 ? {} : { shared } });
      if (current.current === scope) onReload();
    };
  return useReviewCommentHistory(preparedSource, pr, workspaceId, active, startDeveloper);
}
