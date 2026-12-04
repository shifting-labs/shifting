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
import type { ReactNode } from 'react';
import { LabelChip } from '@shifting/ui/slate';
import { CircleDot, GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft, Laptop, Square, type LucideIcon } from 'lucide-react';
import { JiraIcon } from '@shifting/jira/renderer';
import { pullRequestState, useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { AccountPullRequestScope, WorkspacePullRequestScope, useHostingPresentation } from '../pulls/PullRequestWorkspace';
import { HostMark } from '../RepoAvatar';
import type { AgendaTargetDto, PullRequestDto } from '../types';

type Target = Pick<AgendaTargetDto, 'kind' | 'repo' | 'number' | 'workspaceId' | 'accountId'>;

/** A pull request or issue's host scope, which says whether it lives on GitHub or GitLab. */
function HostScope({ target, children }: { target: Target; children: ReactNode }) {
  return target.workspaceId != null ? <WorkspacePullRequestScope workspaceId={target.workspaceId}>{children}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={target.accountId ?? undefined}>{children}</AccountPullRequestScope>;
}

/** The host's mark and the key as that host writes it: a GitLab merge request is `group/project!45`, everything else `#45`. */
function HostKey({ target, text }: { target: Target; text: string }) {
  const gitlab = useHostingPresentation().server?.provider === 'GITLAB';
  const key = gitlab && target.kind === 'PULL' ? text.replace(/#(\d+)$/, '!$1') : text;
  return <><HostMark gitlab={gitlab} muted size={14} className="item-key__mark" /><span className="item-key__text">{key}</span></>;
}

/**
 * Where an item lives: its provider's mark, then its key in the provider's own form, always together and always muted. The mark is never
 * coloured, so it never competes with the item's state.
 */
export function ItemKey({ target, text }: { target: Target; text: string }) {
  if ((target.kind === 'PULL' || target.kind === 'ISSUE') && target.repo !== null) {
    return <span className="item-key"><HostScope target={target}><HostKey target={target} text={text} /></HostScope></span>;
  }
  const Mark = target.kind === 'JIRA' ? null : Laptop;
  return (
    <span className="item-key">
      {Mark === null ? <JiraIcon size={14} className="item-key__mark" aria-label="Jira" role="img" />
        : <Mark size={14} className="item-key__mark" aria-label="On this Mac" role="img" />}
      <span className="item-key__text">{text}</span>
    </span>
  );
}

type State = { word: string; icon: LucideIcon; tone: 'open' | 'draft' | 'merged' | 'closed' | 'todo' };

const PULL_STATES: Record<string, State> = {
  open: { word: 'Open', icon: GitPullRequest, tone: 'open' },
  queued: { word: 'Queued', icon: GitPullRequest, tone: 'open' },
  draft: { word: 'Draft', icon: GitPullRequestDraft, tone: 'draft' },
  merged: { word: 'Merged', icon: GitMerge, tone: 'merged' },
  closed: { word: 'Closed', icon: GitPullRequestClosed, tone: 'closed' },
};

/** What an item is and its state, by shape: git shapes for pull and merge requests, circles for issues and local items, squares for tickets. */
function StateMark({ state, withWord }: { state: State | null; withWord: boolean }) {
  if (state === null) return null;
  const Icon = state.icon;
  return withWord
    ? <span className={`item-state is-${state.tone}`}><Icon size={12} aria-hidden="true" />{state.word}</span>
    : <span className={`item-state is-${state.tone} is-icon`} role="img" aria-label={state.word} title={state.word}><Icon size={16} aria-hidden="true" /></span>;
}

/** A pull or merge request's state, from its stored row; nothing until the row is read. */
function PullState({ repo, number, target, withWord }: { repo: string; number: number; target: Target; withWord: boolean }) {
  const pull = useStoredPullRequest(repo, number, target.workspaceId ?? undefined, target.accountId ?? undefined);
  const state = pull === null ? null : pullRequestState(pull);
  return <StateMark state={state === null ? null : PULL_STATES[state] ?? null} withWord={withWord} />;
}

/**
 * An item's state: the icon with its word in a small tinted badge on a card, the icon alone in a row with the word on hover. A pull request
 * row already loaded is used as it is, with no read of its own.
 */
export function ItemState({ target, withWord = true, pull }: { target: Target; withWord?: boolean; pull?: Pick<PullRequestDto, 'state' | 'draft'> | null }) {
  if (target.kind === 'PULL' && pull != null) {
    const state = pullRequestState(pull);
    return <StateMark state={state === null ? null : PULL_STATES[state] ?? null} withWord={withWord} />;
  }
  if (target.kind === 'PULL') {
    return target.repo === null || target.number === null ? null : <PullState repo={target.repo} number={target.number} target={target} withWord={withWord} />;
  }
  const state: State | null = target.kind === 'ISSUE' || target.kind === 'WORK' ? { word: 'Open', icon: CircleDot, tone: 'open' }
    : target.kind === 'JIRA' ? { word: 'Ticket', icon: Square, tone: 'todo' } : null;
  return <StateMark state={state} withWord={withWord} />;
}

/** Labels shown beside an item's key; more than this many fold into a count. */
const SHOWN_LABELS = 3;

/** A pull request's labels, from its stored row. */
function PullLabels({ repo, number, target }: { repo: string; number: number; target: Target }) {
  const labels = useStoredPullRequest(repo, number, target.workspaceId ?? undefined, target.accountId ?? undefined)?.labels ?? [];
  return <>
    {labels.slice(0, SHOWN_LABELS).map(label => <LabelChip key={label} size="sm" className="item-line__label">{label}</LabelChip>)}
    {labels.length > SHOWN_LABELS && <span className="item-line__more" title={labels.slice(SHOWN_LABELS).join(', ')}>+{labels.length - SHOWN_LABELS}</span>}
  </>;
}

/** A card's second line: what the item is and its state, where it lives (which opens it), and its labels. */
export function ItemLine({ target, text, onOpen, children }: { target: Target; text: string; onOpen?: () => void; children?: ReactNode }) {
  const key = <ItemKey target={target} text={text} />;
  return (
    <div className="item-line">
      <ItemState target={target} />
      {onOpen === undefined ? key : <button type="button" className="item-line__open" title={`${text} · Open it here`} onClick={onOpen}>{key}</button>}
      {target.kind === 'PULL' && target.repo !== null && target.number !== null && <PullLabels repo={target.repo} number={target.number} target={target} />}
      {children}
    </div>
  );
}
