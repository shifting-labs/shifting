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

import { JiraIcon } from '@shifting/jira/renderer';
import { Button } from '@shifting/ui/slate';
import { CircleDot, ExternalLink, ListTodo, RefreshCw } from 'lucide-react';
import { useId } from 'react';
import { zoomReference } from '../githubReference';
import type { JiraTaskSource } from '../jira/contracts';
import MarkdownBody from '../pulls/MarkdownBody';
import ReferenceCard, { previewMarkdown, useHoverCard } from '../ReferenceCard';
import type { AgentIssueSourceDto } from '../types';
import type { TaskWorkItem } from './WorkItemPrompt';

type IssueContext = Pick<AgentIssueSourceDto, 'number' | 'repo' | 'title' | 'body' | 'url'>;
type TicketContext = Pick<JiraTaskSource, 'connectionId' | 'cloudId' | 'issueId' | 'key' | 'title'>;

/** Accepted source context stays available beside the draft without consuming transcript space. */
export function TaskSourceAttachment({ workspaceId, issue, jira, workItem, onRefresh, refreshing }: {
  workspaceId: string;
  issue?: IssueContext | null;
  jira?: TicketContext | null;
  workItem: TaskWorkItem | null;
  onRefresh?: () => void;
  refreshing?: boolean;
}) {
  if (issue) return <IssueAttachment workspaceId={workspaceId} source={issue} onRefresh={onRefresh} refreshing={refreshing} />;
  if (jira) {
    const { connectionId, cloudId, issueId, key, title } = jira;
    return <SourceLink icon={JiraIcon} label={key} title={title} action={`View ticket ${key}`}
      onOpen={() => zoomReference({ kind: 'jira', connectionId, cloudId, issueId })} />;
  }
  if (!workItem) return null;
  const { id, title } = workItem.work;
  return <SourceLink icon={ListTodo} label="Work item" title={title} action={`View work item: ${title}`}
    onOpen={() => zoomReference({ kind: 'work', workspaceId, itemId: id })} />;
}

function SourceLink({ icon: Icon, label, title, action, onOpen }: {
  icon: React.ComponentType<{ size: number }>;
  label: string;
  title: string;
  action: string;
  onOpen: () => void;
}) {
  return <div className="agt-issue-attachment">
    <button type="button" className="agt-issue-attachment__source" aria-label={action} title={title} onClick={onOpen}>
      <Icon size={16} aria-hidden="true" /><strong>{label}</strong><span>{title}</span><ExternalLink size={14} aria-hidden="true" />
    </button>
  </div>;
}

function IssueAttachment({ workspaceId, source, onRefresh, refreshing = false }: {
  workspaceId: string;
  source: IssueContext;
  onRefresh?: () => void;
  refreshing?: boolean;
}) {
  const previewId = useId();
  const hover = useHoverCard(0);
  const open = hover.anchor !== null;
  const openIssue = () => { hover.close(); zoomReference({ kind: 'issue', workspaceId, repo: source.repo, number: source.number }); };
  const openSource = () => { hover.close(); void window.bridge.openInAppBrowser(source.url); };
  return <div className="agt-issue-attachment" onFocus={hover.hold} onBlur={() => hover.hide()}>
    <button type="button" className="agt-issue-attachment__source" aria-label={`Open issue: ${source.repo}#${source.number}`}
      aria-haspopup="dialog" aria-expanded={open} aria-controls={open ? previewId : undefined}
      onMouseEnter={event => hover.show(event.currentTarget)} onMouseLeave={() => hover.hide()}
      onFocus={event => hover.show(event.currentTarget)} onClick={openIssue}
      onKeyDown={event => {
        if (event.key !== 'ArrowDown') return;
        event.preventDefault();
        hover.show(event.currentTarget, 0);
        window.requestAnimationFrame(() => document.getElementById(previewId)?.querySelector('button')?.focus());
      }}>
      <CircleDot size={16} aria-hidden="true" />
      <strong className="agt-issue-attachment__ref"><span>{source.repo}</span>#{source.number}</strong><span>{source.title}</span>
    </button>
    {onRefresh && <Button variant="ghost" size="icon-sm" type="button" className="agt-headbtn" title="Refresh issue" aria-label="Refresh issue" disabled={refreshing}
      onClick={onRefresh}><RefreshCw size={14} aria-hidden="true" /></Button>}
    <Button variant="ghost" size="icon-sm" type="button" className="agt-headbtn" title="View issue in browser" aria-label={`View issue: ${source.repo}#${source.number}`}
      onClick={openSource}><ExternalLink size={14} aria-hidden="true" /></Button>
    <ReferenceCard
      id={previewId}
      hover={hover}
      item={{ type: 'issue', repo: source.repo, number: source.number, title: source.title, author: null }}
      body={<MarkdownBody body={previewMarkdown(source.body) || 'No description.'} repository={source.repo} />}
      actions={<Button variant="outline" size="sm" type="button" className="sh-button" onClick={openSource}>
        View issue <ExternalLink size={14} aria-hidden="true" />
      </Button>}
    />
  </div>;
}
