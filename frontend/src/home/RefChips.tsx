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
import { Bot, CircleDot, GitPullRequest, Maximize2, NotebookPen, type LucideIcon } from 'lucide-react';
import Avatar from '../Avatar';
import { SourceIcon } from '../cards/Card';
import { zoomReference } from '../githubReference';
import type { AppNotice } from '../notices/contracts';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import type { AgendaItemDto, AgendaTargetDto } from '../types';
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

/** The linked items as chips: a type icon, the author's avatar on a pull request, the key, the title; a click opens the item here. */
export function RefChips({ refs, onOpen }: { refs: RefItem[]; onOpen: (ref: RefItem) => void }) {
  if (refs.length === 0) return null;
  return <div className="upfront-refs">{refs.map(ref => <RefChip key={`${ref.kind}:${ref.key}:${ref.target.id ?? ref.target.number ?? ''}`} item={ref} onOpen={onOpen} />)}</div>;
}

function RefChip({ item, onOpen }: { item: RefItem; onOpen: (ref: RefItem) => void }) {
  const type = TYPES[item.kind];
  const Icon = type.icon;
  return (
    <button type="button" className={`upfront-ref is-${item.kind}`} title={`${type.name} ${item.key}${item.title === '' ? '' : ` · ${item.title}`}. Click to open it here.`}
      onClick={event => { event.stopPropagation(); onOpen(item); }}>
      {Icon === undefined ? <SourceIcon source="jira" size={12} /> : <Icon size={12} className="upfront-ref__icon" aria-hidden="true" />}
      {item.kind === 'pr' && item.target.repo !== null && item.target.number !== null
        && <PullAuthor repo={item.target.repo} number={item.target.number} workspaceId={item.target.workspaceId ?? undefined} accountId={item.target.accountId ?? undefined} />}
      <span className="upfront-ref__key">{item.key}</span>
      {item.title !== '' && <span className="upfront-ref__title">{item.title}</span>}
      <Maximize2 size={11} className="upfront-ref__open" aria-hidden="true" />
    </button>
  );
}

/** The pull request author's face, from its stored row; nothing until the row is read. */
function PullAuthor({ repo, number, workspaceId, accountId }: { repo: string; number: number; workspaceId?: string; accountId?: number }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  if (pull?.author == null) return null;
  return <Avatar login={pull.author} avatarUrl={pull.authorAvatarUrl} size={16} className="upfront-ref__avatar" />;
}
