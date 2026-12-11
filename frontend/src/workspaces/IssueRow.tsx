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

import { Button, LabelChip, nearestLabelColor } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { CircleDot, Flag, ListTodo, Play } from 'lucide-react';
import type { ReactNode } from 'react';
import Avatar from '../Avatar';
import { CommentIcon } from '../pulls/PullsScreen';
import type { IssueDevelopmentTaskDto, RepositoryIssueSnapshotDto } from '../types';
import { issueDevelopmentAction } from './issueDevelopment';

export type Issue = RepositoryIssueSnapshotDto['issues'][number];

export function IssueDevelopmentActions({ issue, onStart, onViewTask, onToggleEpic, changingEpic = false }: {
  issue: Issue;
  onStart?: (number: number) => void;
  onViewTask?: (link: IssueDevelopmentTaskDto) => void;
  onToggleEpic?: () => void;
  changingEpic?: boolean;
}) {
  const action = issueDevelopmentAction(issue);
  return <span className="issues-development-actions">
    {action === 'view' && onViewTask !== undefined && <Button variant="ghost" size="icon-sm" className="pulls-toolbar-button" type="button" title="View task" aria-label="View task"
      onClick={() => { if (issue.developmentTask != null) onViewTask(issue.developmentTask); }}><ListTodo size={16} aria-hidden="true" /></Button>}
    {action === 'start' && onStart !== undefined && <Button variant="ghost" size="icon-sm" className="pulls-toolbar-button" type="button" disabled={changingEpic}
      title="Use agent to develop" aria-label="Start development" onClick={() => onStart(issue.number)}><Play size={16} aria-hidden="true" /></Button>}
    {onToggleEpic !== undefined && <Button variant="ghost" size="icon-sm" className={`pulls-toolbar-button${issue.isEpic ? ' is-active' : ''}`} type="button"
      disabled={changingEpic} onClick={onToggleEpic} aria-pressed={issue.isEpic === true}
      title={issue.isEpic ? 'Unmark as Epic' : 'Mark as Epic'} aria-label={issue.isEpic ? 'Unmark as Epic' : 'Mark as Epic'}>
      <Flag size={16} aria-hidden="true" />
    </Button>}
  </span>;
}

export function EpicBadge() {
  return <span className="issues-epic-badge"><Flag size={12} aria-hidden="true" />Epic</span>;
}

/** The list card issues and work items share: a state icon, the title and key, labels, assignees, then a meta line and actions. */
export function ListCard({ selected, onPick, state, tone, title, labels, assignees = [], openLabel, meta, actions }: {
  selected: boolean;
  onPick: () => void;
  state: ReactNode;
  /** Quiet for local work, info for a ticket; an open issue's green otherwise. */
  tone?: 'quiet' | 'info';
  title: ReactNode;
  labels?: ReactNode;
  assignees?: string[];
  openLabel: string;
  meta: ReactNode;
  actions?: ReactNode;
}) {
  return (
    // The gaps around the row's buttons open the item too; keyboard users reach it through the title button.
    <div className={`pull-row issues-row${selected ? ' is-selected' : ''}`}
      onClick={event => { if (!(event.target instanceof Element && event.target.closest('button'))) onPick(); }}>
      <button type="button" className="issues-row__select" aria-pressed={selected} onClick={onPick}>
      <span className="pull-row__title">
        <span className={`pull-row__state issues-row__state${tone ? ` is-${tone}` : ''}`} aria-hidden="true">{state}</span>
        <span>{title}</span>
      </span>
      </button>
      {labels}
      {assignees.length > 0 && (
        <span className="pull-row__stats issues-row__stats">
          <span className="issues-row__assignees">Assigned to {assignees.join(', ')}</span>
        </span>
      )}
      <div className="issues-row__footer">
        <button type="button" className="issues-row__select" aria-label={openLabel} onClick={onPick}>
          <span className="pull-row__meta">{meta}</span>
        </button>
        {actions}
      </div>
    </div>
  );
}

export function IssueRow({ issue, repository, labelColors, labelFilter, onFilterLabel, selected, onPick, actions }: {
  issue: Issue;
  repository: string;
  labelColors: Record<string, string>;
  labelFilter: string;
  onFilterLabel: (label: string) => void;
  selected: boolean;
  onPick: () => void;
  actions: ReactNode;
}) {
  const owner = repository.split('/')[0] ?? repository;
  return <ListCard selected={selected} onPick={onPick} state={<IssueIcon />} openLabel={`Open issue #${issue.number}`}
    title={<>{issue.title} <small>#{issue.number}</small> {issue.isEpic && <EpicBadge />}</>}
    labels={issue.labels.length > 0 && (
      <span className="pull-row__labels">
        {issue.labels.map(label => <button type="button" key={label}
          aria-label={`Filter by label ${label}`} aria-pressed={labelFilter === label} onClick={() => onFilterLabel(label)}>
          <LabelChip size="sm" color={nearestLabelColor(labelColors[label])}>{label}</LabelChip>
        </button>)}
      </span>
    )}
    assignees={issue.assignees}
    meta={<>
      <Avatar login={owner} size={16} />
      <span className="pull-row__meta-name" title={repository}>{repository}</span>
      <span>·</span>
      <Avatar login={issue.author} avatarUrl={issue.authorAvatarUrl} size={16} />
      <span className="pull-row__meta-name" title={issue.author}>{issue.author}</span>
      <span>·</span>
      <span className="pull-row__meta-time">{relativeTime(issue.updatedAt)}</span>
      <span>·</span>
      <span className="pull-row__comments"><CommentIcon />{issue.commentCount}</span>
    </>}
    actions={actions} />;
}

export function IssueIcon() {
  return <CircleDot size={16} aria-hidden="true" />;
}
