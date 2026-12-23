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
import { GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft } from 'lucide-react';
import { pushedRows } from '../attentionUpdates';
import { heldAttentionPrs } from '../home/attentionPrs';
import type { PullRequestDto } from '../types';

type StatePullRequest = (Pick<PullRequestDto, 'state' | 'draft'> & { queued?: boolean }) | null;

export function pullRequestState(pullRequest: StatePullRequest): 'merged' | 'closed' | 'draft' | 'queued' | 'open' | null {
  return pullRequest === null ? null
    : pullRequest.state === 'merged' ? 'merged' : pullRequest.state === 'closed' ? 'closed'
      : pullRequest.draft ? 'draft' : pullRequest.queued ? 'queued' : 'open';
}

/** Without a stored pull request, keep the mark neutral until its state is known. */
export function PullRequestStateIcon({ pullRequest, size, className }: {
  pullRequest: StatePullRequest;
  size: number;
  className?: string;
}) {
  const state = pullRequestState(pullRequest);
  const Icon = state === 'merged' ? GitMerge : state === 'closed' ? GitPullRequestClosed : state === 'draft' ? GitPullRequestDraft : GitPullRequest;
  const label = state === null ? 'Pull request status unknown' : state === 'queued' ? 'In merge queue'
    : `${state[0].toUpperCase()}${state.slice(1)} pull request`;
  return <Icon className={['agt-pr-icon', state === null ? null : `is-${state}`, className].filter(Boolean).join(' ')} size={size} role="img" aria-label={label}>
    <title>{label}</title>
  </Icon>;
}

/** A pull request's stored row alone, kept current as syncs and attention updates land; it never asks GitHub. No number reads nothing. */
export function useStoredPullRequest(repo: string, number: number | null, workspaceId?: string, accountId?: number): PullRequestDto | null {
  const [pullRequest, setPullRequest] = useState<PullRequestDto | null>(null);
  useEffect(() => {
    if (number === null) return;
    let version = 0;
    const reload = () => {
      const request = ++version;
      void window.bridge.findStoredPullRequest(repo, number, accountId === undefined ? workspaceId : { accountId }).then(pr => {
        if (request === version) setPullRequest(pr);
      }).catch(() => {});
    };
    const name = repo.toLowerCase();
    const pushed = pushedRows(candidate => candidate.number === number && candidate.repo.toLowerCase() === name, heldAttentionPrs());
    const updated = (event: Event) => {
      const { rows, changed } = pushed(event);
      const pr = rows?.[0];
      if (workspaceId !== undefined || accountId !== undefined) {
        // Another server can have a pull request with the same path and number, so a pushed row only says when to read this one again.
        // One that the list leaves out is read on every push.
        if (changed || pr === undefined) reload();
        return;
      }
      if (pr === undefined) return;
      version++;
      setPullRequest(pr);
    };
    reload();
    const stopSync = window.bridge.onPullRequestsSynced(reload);
    window.addEventListener('shifting:pr-attention-updated', updated);
    return () => {
      version++;
      stopSync();
      window.removeEventListener('shifting:pr-attention-updated', updated);
    };
  }, [repo, number, workspaceId, accountId]);
  return number === null ? null : pullRequest;
}

/** A pull request's state icon from its stored row alone. */
export function StoredPullRequestIcon({ repo, number, workspaceId, accountId, size }: {
  repo: string;
  number: number;
  workspaceId?: string;
  /** A pull request outside any workspace: the connected account it is read through. */
  accountId?: number;
  size: number;
}) {
  return <PullRequestStateIcon pullRequest={useStoredPullRequest(repo, number, workspaceId, accountId)} size={size} />;
}
