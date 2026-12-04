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
import { Button } from '@shifting/ui/slate';
import { useEffect, useState } from 'react';
import { ArrowUpRight, Bot, ChevronRight, CircleDot, GitPullRequest, Maximize2, NotebookPen, type LucideIcon } from 'lucide-react';
import Avatar from '../Avatar';
import { SourceIcon } from '../cards/Card';
import { zoomReference } from '../githubReference';
import type { AppNotice } from '../notices/contracts';
import MarkdownBody from '../pulls/MarkdownBody';
import { CardHeader } from '../pulls/PullOverview';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { MergeFacts, Numbers } from './HomeCard';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import ReferenceCard, { previewMarkdown, stateChip, useHoverCard } from '../ReferenceCard';
import RepoAvatar from '../RepoAvatar';
import type { AgendaItemDto, AgendaTargetDto, PullRequestDto, PullRequestRoute } from '../types';
import { openTarget } from './TodayList';

/** An item a card links to, kept as data so a finished row can draw it again after the card is gone. */
export type RefItem = {
  kind: 'pr' | 'issue' | 'jira' | 'task' | 'local';
  /** The short key the chip leads with, such as "repo#34" or a Jira key. */
  key: string;
  title: string;
  target: AgendaTargetDto;
};

const TYPES: Record<RefItem['kind'], { name: string; icon?: LucideIcon }> = {
  pr: { name: 'Pull request', icon: GitPullRequest }, issue: { name: 'GitHub issue', icon: CircleDot }, jira: { name: 'Jira ticket' },
  task: { name: 'Agent task', icon: Bot }, local: { name: 'Local work item', icon: NotebookPen },
};

const none = { workspaceId: null, repo: null, number: null, id: null, connectionId: null, cloudId: null };

/** "repo#34" for "owner/repo#34": the owner adds nothing beside the title. */
export const repoKey = (repo: string, number: number): string => `${repo.slice(repo.lastIndexOf('/') + 1)}#${number}`;

/** The pull request a notice names, as "owner/repo#number". */
function noticePull(notice: AppNotice): { repo: string; number: number } | null {
  const at = notice.pullRequest?.lastIndexOf('#') ?? -1;
  return notice.pullRequest == null || at < 1 ? null : { repo: notice.pullRequest.slice(0, at), number: Number(notice.pullRequest.slice(at + 1)) };
}

/**
 * What a decision links to: its agent task, or its review, and the pull request it is about. A rule's or the Assistant's own offer
 * belongs to no item. The notice holds no issue or Jira ticket of its task, so a card links to those only through its pull request.
 */
export function noticeRefs(notice: AppNotice): RefItem[] {
  if (notice.taskId.startsWith('rule:') || notice.taskId.startsWith('decide:')) return [];
  const refs: RefItem[] = [];
  const pull = noticePull(notice);
  if (notice.reviewId === null) {
    refs.push({ kind: 'task', key: 'Task', title: notice.title, target: { ...none, kind: 'TASK', id: notice.taskId, workspaceId: notice.workspaceId } });
  }
  if (pull !== null) {
    refs.push({ kind: 'pr', key: repoKey(pull.repo, pull.number), title: notice.pullRequestTitle ?? '',
      target: { ...none, kind: 'PULL', repo: pull.repo, number: pull.number, workspaceId: notice.workspaceId } });
  }
  else if (notice.reviewId !== null) {
    refs.push({ kind: 'task', key: 'Review', title: notice.title, target: { ...none, kind: 'REVIEW', id: notice.reviewId, workspaceId: notice.workspaceId } });
  }
  if (notice.workItemId !== undefined) {
    refs.push({ kind: 'local', key: 'Work item', title: notice.title, target: { ...none, kind: 'WORK', id: notice.workItemId, workspaceId: notice.workspaceId } });
  }
  return refs;
}

/** What a pick links to: the item it was picked for. */
export function pickRefs(item: AgendaItemDto, key: string): RefItem[] {
  const { target } = item;
  const kind: RefItem['kind'] = target.kind === 'PULL' ? 'pr' : target.kind === 'ISSUE' ? 'issue' : target.kind === 'JIRA' ? 'jira'
    : target.kind === 'WORK' ? 'local' : 'task';
  const short = target.repo !== null && target.number !== null ? repoKey(target.repo, target.number) : key;
  return [{ kind, key: short, title: item.title, target }];
}

/** Opens a linked item in the app's own page for it, zoomed over the page: its pull request, issue, ticket, work item, task or review. */
export function openRef({ target }: RefItem): void {
  const { kind, id, workspaceId } = target;
  if (kind === 'TASK' && id !== null && workspaceId !== null) zoomReference({ kind: 'task', workspaceId, taskId: id });
  else if (kind === 'REVIEW' && id !== null && workspaceId !== null) zoomReference({ kind: 'review', workspaceId, reviewId: id });
  else openTarget(target);
}

/**
 * The linked items as chips: a type icon, the key, the title; a pull request adds its author's avatar and, on hover, its description, plus
 * its repository's avatar and size unless the card shows those itself. A click opens the item here.
 */
export function RefChips({ refs, onOpen, compact = false }: {
  refs: RefItem[];
  onOpen: (ref: RefItem) => void;
  /** The card is the pull request's own: its key carries the repository's avatar and its size sits under its title. */
  compact?: boolean;
}) {
  if (refs.length === 0) return null;
  return <div className="upfront-refs">{refs.map(ref => <RefChip key={`${ref.kind}:${ref.key}:${ref.target.id ?? ref.target.number ?? ''}`} item={ref}
    onOpen={onOpen} compact={compact} />)}</div>;
}

function RefChip({ item, onOpen, compact }: { item: RefItem; onOpen: (ref: RefItem) => void; compact: boolean }) {
  const { repo, number } = item.target;
  if (item.kind === 'pr' && repo !== null && number !== null) return <PullChip item={item} repo={repo} number={number} onOpen={onOpen} compact={compact} />;
  const type = TYPES[item.kind];
  const Icon = type.icon;
  return (
    <button type="button" className={`upfront-ref is-${item.kind}`} title={`${type.name} ${item.key}${item.title === '' ? '' : ` · ${item.title}`}. Click to open it here.`}
      onClick={event => { event.stopPropagation(); onOpen(item); }}>
      {Icon === undefined ? <SourceIcon source="jira" size={12} /> : <Icon size={12} className="upfront-ref__icon" aria-hidden="true" />}
      <span className="upfront-ref__key">{item.key}</span>
      {item.title !== '' && <span className="upfront-ref__title">{item.title}</span>}
      <Maximize2 size={11} className="upfront-ref__open" aria-hidden="true" />
    </button>
  );
}

/** What a stored pull request's last detail read kept beyond its row; undefined while reading, null when no detail read stored it. */
type Brief = { body: string; changedFiles: number | null; commits: number | null };

export const routeOf = (workspaceId?: string, accountId?: number): PullRequestRoute | undefined => accountId !== undefined ? { accountId } : workspaceId;

/** Reads the brief from what is stored, so a card never reaches the host or marks the pull request viewed; a newer row reads it again. */
function useStoredBrief(repo: string, number: number, workspaceId: string | undefined, accountId: number | undefined, updatedAt: string | undefined) {
  const [brief, setBrief] = useState<Brief | null>();
  useEffect(() => {
    let current = true;
    Promise.resolve().then(() => window.bridge.findStoredPullRequestDescription(repo, number, routeOf(workspaceId, accountId)))
      .then(stored => {
        if (current) setBrief(stored?.body == null ? null : { body: stored.body, changedFiles: stored.changedFiles ?? null, commits: stored.commits ?? null });
      })
      .catch(() => { if (current) setBrief(null); });
    return () => { current = false; };
  }, [repo, number, workspaceId, accountId, updatedAt]);
  return brief;
}

/** A pull request's chip: its author's avatar, key and title, plus its repository's avatar and size unless compact; hovering it shows its description. */
function PullChip({ item, repo, number, onOpen, compact }: { item: RefItem; repo: string; number: number; onOpen: (ref: RefItem) => void; compact: boolean }) {
  const workspaceId = item.target.workspaceId ?? undefined;
  const accountId = item.target.accountId ?? undefined;
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  const brief = useStoredBrief(repo, number, workspaceId, accountId, pull?.updatedAt);
  const hover = useHoverCard();
  const slash = repo.indexOf('/');
  const open = () => { hover.close(); onOpen(item); };
  return (
    <span className="upfront-ref__hover" onMouseEnter={event => hover.show(event.currentTarget)} onMouseLeave={() => hover.hide()}>
      <button type="button" className="upfront-ref is-pr" aria-label={`Pull request ${item.key}${item.title === '' ? '' : `: ${item.title}`}. Opens it here.`}
        onClick={event => { event.stopPropagation(); open(); }}>
        <GitPullRequest size={12} className="upfront-ref__icon" aria-hidden="true" />
        {!compact && slash > 0 && <RepoAvatar owner={repo.slice(0, slash)} repo={repo.slice(slash + 1)} size={14} radius={3} />}
        {pull?.author != null && <Avatar login={pull.author} avatarUrl={pull.authorAvatarUrl} size={16} className="upfront-ref__avatar" />}
        <span className="upfront-ref__key">{item.key}</span>
        {item.title !== '' && <span className="upfront-ref__title">{item.title}</span>}
        {!compact && <PullSize pull={pull} brief={brief} className="upfront-ref__size" />}
        <Maximize2 size={11} className="upfront-ref__open" aria-hidden="true" />
      </button>
      {hover.anchor !== null && (
        <ReferenceCard hover={hover} item={{ type: 'pr', repo, number, title: pull?.title ?? item.title, author: pull?.author ?? null,
          authorAvatarUrl: pull?.authorAvatarUrl, createdAt: pull?.createdAt, updatedAt: pull?.updatedAt, labels: pull?.labels,
          chip: pull === null ? null : stateChip(pull.state, pull.draft) }}
          body={<BriefBody brief={brief} repo={repo} workspaceId={workspaceId} accountId={accountId} />}
          actions={<Button variant="ghost" size="sm" className="sh-button sh-button--ghost" type="button" onClick={open}>Open <ArrowUpRight aria-hidden="true" /></Button>} />
      )}
    </span>
  );
}

/** The size of the pull request a card is about, on the line under its title; nothing for any other item. */
export function PullSizeLine({ target }: { target: AgendaTargetDto }) {
  const { repo, number } = target;
  if (target.kind !== 'PULL' || repo === null || number === null) return null;
  return <StoredPullSize repo={repo} number={number} workspaceId={target.workspaceId ?? undefined} accountId={target.accountId ?? undefined} />;
}

function StoredPullSize({ repo, number, workspaceId, accountId }: { repo: string; number: number; workspaceId?: string; accountId?: number }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  // ponytail: the card's compact chip reads the same brief for its hover; one more local read per shown card.
  const brief = useStoredBrief(repo, number, workspaceId, accountId, pull?.updatedAt);
  return <PullSize pull={pull} brief={brief} className="upfront-pick__size" />;
}

/**
 * A pull request's description as its last detail read stored it, folded under what the change does and, once open, drawn as the card
 * its own page draws; nothing for any other item, or while no read has stored one.
 */
export function PullDescription({ target }: { target: AgendaTargetDto }) {
  const { repo, number } = target;
  if (target.kind !== 'PULL' || repo === null || number === null) return null;
  return <StoredDescription repo={repo} number={number} workspaceId={target.workspaceId ?? undefined} accountId={target.accountId ?? undefined} />;
}

function StoredDescription({ repo, number, workspaceId, accountId }: { repo: string; number: number; workspaceId?: string; accountId?: number }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  const brief = useStoredBrief(repo, number, workspaceId, accountId, pull?.updatedAt);
  // Text that links to code reads it from the host, so only the user's click may draw it.
  const [open, setOpen] = useState(false);
  if (brief == null || brief.body.trim() === '') return null;
  const body = <MarkdownBody body={brief.body} repository={repo} />;
  return (
    <details className="sheet__more" onToggle={event => setOpen(event.currentTarget.open)}>
      <summary><ChevronRight size={12} aria-hidden="true" />PR description</summary>
      {open && (
        <article className="pr-card pr-description sheet__described">
          <CardHeader actor={pull?.author ?? 'Unknown author'} avatarUrl={pull?.authorAvatarUrl} timestamp={pull?.createdAt ?? null} />
          {workspaceId !== undefined ? <WorkspacePullRequestScope workspaceId={workspaceId}>{body}</WorkspacePullRequestScope>
            : <AccountPullRequestScope accountId={accountId}>{body}</AccountPullRequestScope>}
        </article>
      )}
    </details>
  );
}

/** The size of the pull request a card is about as numbers, each once known; nothing for any other item. */
export function PullNumbers({ target }: { target: AgendaTargetDto }) {
  const { repo, number } = target;
  if (target.kind !== 'PULL' || repo === null || number === null) return null;
  return <StoredNumbers repo={repo} number={number} workspaceId={target.workspaceId ?? undefined} accountId={target.accountId ?? undefined} />;
}

function StoredNumbers({ repo, number, workspaceId, accountId }: { repo: string; number: number; workspaceId?: string; accountId?: number }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  const brief = useStoredBrief(repo, number, workspaceId, accountId, pull?.updatedAt);
  const files = brief?.changedFiles ?? null;
  const commits = brief?.commits ?? null;
  const items = [
    ...files === null ? [] : [{ value: String(files), name: files === 1 ? 'file' : 'files' }],
    // A row not yet filled from its detail counts no lines.
    ...pull === null || pull.additions + pull.deletions === 0 ? []
      : [{ value: `+${pull.additions}`, name: 'added', tone: 'add' as const }, { value: `−${pull.deletions}`, name: 'removed', tone: 'del' as const }],
    ...commits === null ? [] : [{ value: String(commits), name: commits === 1 ? 'commit' : 'commits' }],
  ];
  return items.length === 0 ? null : <Numbers label="Size of the change" items={items} />;
}

/** What the stored row of a pull request says a merge has: its review decision, its checks and no conflicts. */
export function StoredMergeFacts({ target, checks }: { target: AgendaTargetDto; checks: string | null }) {
  const { repo, number } = target;
  if (target.kind !== 'PULL' || repo === null || number === null) return null;
  return <MergeRow repo={repo} number={number} workspaceId={target.workspaceId ?? undefined} accountId={target.accountId ?? undefined} checks={checks} />;
}

function MergeRow({ repo, number, workspaceId, accountId, checks }: { repo: string; number: number; workspaceId?: string; accountId?: number; checks: string | null }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  return <MergeFacts facts={[
    ...pull?.reviewDecision === 'APPROVED' ? [{ name: 'Approved' }] : [],
    ...checks === 'passing' ? [{ name: 'Checks pass' }] : [],
    ...pull?.mergeable === true ? [{ name: 'No conflicts' }] : [],
  ]} />;
}

/** The change's size: files, lines added and removed, and commits, each once known. A row not yet filled from its detail counts no lines. */
function PullSize({ pull, brief, className }: { pull: PullRequestDto | null; brief: Brief | null | undefined; className: string }) {
  const files = brief?.changedFiles ?? null;
  const commits = brief?.commits ?? null;
  const lines = pull !== null && pull.additions + pull.deletions > 0;
  if (files === null && commits === null && !lines) return null;
  return (
    <span className={className}>
      {files !== null && <span>{files} {files === 1 ? 'file' : 'files'}</span>}
      {lines && <><span className="is-add">+{pull.additions}</span><span className="is-del">−{pull.deletions}</span></>}
      {commits !== null && <span>{commits} {commits === 1 ? 'commit' : 'commits'}</span>}
    </span>
  );
}

/** The hover card's body: the description as the last detail read stored it. */
function BriefBody({ brief, repo, workspaceId, accountId }: { brief: Brief | null | undefined; repo: string; workspaceId?: string; accountId?: number }) {
  if (brief === undefined) return <span className="ref-card__muted">Loading description…</span>;
  if (brief === null) return <span className="ref-card__muted">Open the pull request to load its description.</span>;
  const markdown = previewMarkdown(brief.body);
  if (markdown === '') return <span className="ref-card__muted">No description.</span>;
  const body = <MarkdownBody body={markdown} repository={repo} />;
  return workspaceId !== undefined ? <WorkspacePullRequestScope workspaceId={workspaceId}>{body}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={accountId}>{body}</AccountPullRequestScope>;
}
