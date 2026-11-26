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

import React, { type ComponentProps } from 'react';
import type { LocalReviewThreads } from '../pulls/local-review/types';
import PullChanges, { DiffViewer, pullReviewThreads, type AgentReviewProjection, type CommitRange, type DiffAgentComment } from '../pulls/PullChanges';
import type { PendingReviewCommentChange } from '../pulls/ReviewDrafts';
import type { ReviewDraftDto } from '../pulls/agent-review/contracts';
import PullOverview from '../pulls/PullOverview';
import type { PullDetailUpdater } from '../pulls/pullDetail';
import { usePrivateThreads, type PrivateThreadSource } from '../pulls/PrivateThread';
import { useReviewCommentHistory } from '../pulls/useReviewCommentHistory';
import { canSubmitReview } from '../pulls/model';
import type { PullRequestDetailSource } from '../pulls/usePullRequestDetail';
import type {
  DiffCommitDto,
  DiffFileDto,
  InlineReviewCommentDto,
  PullRequestDetailDto,
  PullRequestDto,
} from '../types';

/**
 * The pull request explicitly assigned to this task, including a closed PR, or the task's branch PR.
 *
 * The branch match can return several rows over a task's life — an abandoned attempt, a merged
 * delivery, the current one. An open pull request is the one the task is working on; without one,
 * the merged pull request is what the task delivered, so the task stays linked to it. Only a closed,
 * unmerged row leaves the branch without a pull request, which is the state that offers a fresh
 * draft. Within each state the newest number wins.
 */
export function taskPullRequest(pullRequests: PullRequestDto[], linkedNumber?: number): PullRequestDto | null {
  const linked = pullRequests.find(pr => pr.number === linkedNumber);
  if (linked !== undefined) return linked;
  const newest = (matches: (pr: PullRequestDto) => boolean): PullRequestDto | null => pullRequests
    .filter(matches)
    .reduce<PullRequestDto | null>((best, pr) => (best === null || pr.number > best.number ? pr : best), null);
  return newest((pr) => pr.state !== 'merged' && pr.state !== 'closed') ?? newest((pr) => pr.state === 'merged');
}

/** Anchors and tracking queries still address the same hosted pull request. */
export function samePullRequest(href: string | null, pr: Pick<PullRequestDto, 'htmlUrl'>): boolean {
  if (href === null || !pr.htmlUrl) return false;
  const address = (url: string) => url.split('#')[0].split('?')[0].replace(/\/+$/, '').toLowerCase();
  return address(href) === address(pr.htmlUrl);
}

export type TaskPullRequestDetail = PullRequestDetailSource;

/** What a panel rendered without a live bridge — a static render, a preview, a test — has read. */
export const NO_PULL_REQUEST_DETAIL: TaskPullRequestDetail = {
  detail: null,
  loading: false,
  error: null,
  refresh: async () => {},
  update: () => {},
  replace: () => {},
};

export interface TaskPullRequestChanges {
  files: DiffFileDto[];
  commits: DiffCommitDto[];
  selectCommit: (sha: string) => void;
  loading: boolean;
  error: string | null;
}

export const NO_PULL_REQUEST_CHANGES: TaskPullRequestChanges = {
  files: [],
  commits: [],
  selectCommit: () => {},
  loading: false,
  error: null,
};

/**
 * The task's pull request, read in the panel beside the conversation.
 *
 * This mounts the same detail surface the full-width page mounts; the panel supplies its own
 * reads and leaves navigation alone, so opening a task's pull request never leaves the task.
 */
export function TaskPullRequestView({
  pr, workspaceId, detail, loading, error, onRefresh, onDetailUpdate, onDetailChange, localReview, privateThreads: source, conflictFix,
}: {
  pr: PullRequestDto;
  /** The development task this panel belongs to, which a request to fix conflicts goes to. */
  conflictFix?: ComponentProps<typeof PullOverview>['conflictFix'];
  localReview?: LocalReviewThreads;
  /** The task's private threads on this pull request's comments. */
  privateThreads?: PrivateThreadSource;
  workspaceId?: string;
  detail: PullRequestDetailDto | null;
  loading: boolean;
  error: string | null;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
  onDetailChange: (detail: PullRequestDetailDto) => void;
}): React.JSX.Element {
  const privateThreads = usePrivateThreads(useReviewCommentHistory(source, pr, workspaceId, true));
  if (detail === null) {
    return (
      <div className="agt-muted agt-panel__empty">
        {error ?? (loading ? 'Reading the pull request…' : `#${pr.number} ${pr.title}`)}
      </div>
    );
  }
  return (
    <>
      {error !== null && <div className="agt-note">{error}</div>}
      <PullOverview
        localReview={localReview}
        privateThreads={privateThreads}
        pr={pr}
        detail={detail}
        contributorsWorkspaceId={workspaceId}
        conflictFix={conflictFix}
        onRefresh={onRefresh}
        onDetailUpdate={onDetailUpdate}
        onDetailChange={onDetailChange}
      />
    </>
  );
}

/**
 * The pull request's diff in the panel — the same diff the full-width page renders.
 *
 * This mounts `PullChanges` rather than the bare `DiffViewer` underneath it, so reviewing a task's
 * own pull request beside its conversation offers what reviewing anyone else's does: the commit
 * range picker, the inline comment gutter, and the review threads already on the diff. Without the
 * detail there is nothing to hang threads on, so it falls back to the plain viewer.
 */
export function TaskChangesView({
  pr, detail, changes, workspaceId, commitRange, reviewDraft, pendingComments, agentReview, toolbarTarget, toolbarStart, defaultTreeOpen, toolbarVisible,
  onCommitRangeChange, onPendingCommentsChange, onRefresh, onDetailUpdate, onDetailChange, onAskAgent, onAskAgentDisabled, localReview,
}: {
  pr: PullRequestDto | null;
  agentReview?: AgentReviewProjection;
  toolbarTarget?: HTMLElement | null;
  toolbarStart?: React.ReactNode;
  defaultTreeOpen?: boolean;
  toolbarVisible?: boolean;
  localReview?: LocalReviewThreads;
  detail: PullRequestDetailDto | null;
  changes: TaskPullRequestChanges;
  workspaceId?: string;
  commitRange: CommitRange;
  reviewDraft?: ReviewDraftDto | null;
  pendingComments: InlineReviewCommentDto[];
  onAskAgent?: (comment: DiffAgentComment) => Promise<void>;
  onAskAgentDisabled?: string | null;
  onCommitRangeChange: (range: CommitRange) => void;
  onPendingCommentsChange: PendingReviewCommentChange;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
  onDetailChange: (detail: PullRequestDetailDto) => void;
}): React.JSX.Element {
  if (pr === null) {
    return <div className="agt-muted agt-panel__empty">No changes yet — this task&apos;s branch has no pull request.</div>;
  }
  const pullRequestReview = localReview === undefined ? undefined : { ...localReview,
    threads: localReview.threads.filter(thread => thread.repo.toLowerCase() === pr.repo.toLowerCase() && thread.number === pr.number),
  };
  const loadFileContent = (path: string, baseSha?: string, headSha?: string) =>
    window.bridge.refreshPrDiffFileContent(pr.repo, pr.number, path, baseSha, headSha, workspaceId);
  const diff = { toolbarTarget, toolbarStart, defaultTreeOpen, toolbarVisible,
    files: changes.files, commits: changes.commits, loading: changes.loading, commitRange, onCommitRangeChange,
    localReview: pullRequestReview, agentReview, onAskAgent, onAskAgentDisabled };
  return (
    <>
      {changes.error !== null && <div className="agt-note" role="alert">{changes.error}</div>}
      {detail === null ? (
        <DiffViewer {...diff} loadFileContent={loadFileContent}
          review={{ repo: pr.repo, number: pr.number, workspaceId, canReview: false, reviewDraft, pendingComments, onPendingCommentsChange, onDetailChange }} />
      ) : (
        <PullChanges
          {...diff}
          repo={detail.repo} number={detail.number} workspaceId={workspaceId}
          canReview={canSubmitReview(pr, detail)}
          reviewThreads={pullReviewThreads(pr, detail, workspaceId, onRefresh, onDetailUpdate)}
          reviewDraft={reviewDraft}
          pendingComments={pendingComments}
          onPendingCommentsChange={onPendingCommentsChange}
          onDetailChange={onDetailChange}
        />
      )}
    </>
  );
}

/**
 * The PR tab before the branch has one.
 *
 * Check again is the only button in the panel: it re-reads the branch from the provider, which is how a
 * pull request opened outside this task reaches the panel between turns.
 */
export function NoPullRequestView({ branch, onCheck, checking = false }: {
  branch: string | null;
  /** Absent in a static render, and while the task is busy enough that a lookup would be stale. */
  onCheck?: () => void;
  checking?: boolean;
}): React.JSX.Element {
  return (
    <div className="agt-nopr">
      <div className="agt-nopr__title">No pull request yet</div>
      {branch !== null && <span className="agt-nopr__branch" title={branch}>{branch}</span>}
      <button
        type="button"
        className="agt-nopr__check"
        disabled={onCheck === undefined || checking}
        title="Reads this branch's pull requests again. ByteQuay also reads them when the task opens and after every turn."
        onClick={onCheck}
      >
        {checking ? 'Checking…' : 'Check again'}
      </button>
    </div>
  );
}
