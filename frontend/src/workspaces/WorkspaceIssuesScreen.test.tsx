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
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it, vi } from 'vitest';
import type { RepositoryMetadataDto, WorkspaceIssueDetailDto, WorkspaceIssueTimelineEventDto } from '../types';
import { IssueDevelopmentActions } from './IssueRow';
import IssueDetails, { issueAssigneeOptions } from './IssueDetails';
import { IssueMark, storedStatus } from './IssueStatus';
import { detailIsBehind, IssueOverview, issueParticipants, loadWorkspaceIssueDetail } from './WorkspaceIssuesScreen';
import { EMPTY_TIMELINE_PAYLOAD as payload } from '../pulls/model';


const issue = {
  id: 7,
  epicId: 'ISSUE:github.com:7',
  number: 7,
  title: 'Example issue',
  body: '### Description\n\nIssue details.',
  author: 'alice',
  authorAvatarUrl: 'https://avatars.example/alice',
  htmlUrl: 'https://github.com/owner/repo/issues/7',
  labels: ['correctness'],
  assignees: ['bob'],
  commentCount: 1,
  createdAt: '2026-08-20T10:00:00Z',
  updatedAt: '2026-08-21T10:00:00Z',
};

const timeline: WorkspaceIssueTimelineEventDto[] = [
  { remoteId: 1, event: 'assigned', actor: 'alice', timestamp: '2026-08-20T11:00:00Z', body: null, payload: { ...payload, assignee: 'bob' } },
  {
    remoteId: 2,
    event: 'commented',
    actor: 'carol',
    timestamp: '2026-08-21T10:00:00Z',
    body: 'I can reproduce this.',
    payload: { ...payload, actorAvatarUrl: 'https://avatars.example/carol', reactions: [{ content: '+1', count: 2 }] },
  },
  { remoteId: 4, event: 'unassigned', actor: 'alice', timestamp: '2026-08-21T11:00:00Z', body: null, payload: { ...payload, assignee: 'bob' } },
];

const metadata: RepositoryMetadataDto = {
  repositoryId: 1,
  repository: { owner: 'owner', repo: 'repo' },
  contributors: [],
  labels: [{ id: 1, name: 'correctness', color: 'd1242f' }],
  topics: [],
  contributorsSyncedAt: null,
  labelsTopicsSyncedAt: null,
};

describe('WorkspaceIssuesScreen', () => {
  it('keeps View task available for an Epic with previous development and prevents another launch', () => {
    const actions = (value: typeof issue & { isEpic?: boolean; developmentTask?: { taskId: string; workspaceId: string } }) => renderToStaticMarkup(
      <IssueDevelopmentActions issue={value} onStart={() => {}} onViewTask={() => {}} onToggleEpic={() => {}} />);
    expect(actions(issue)).toContain('Start development');
    expect(actions({ ...issue, isEpic: true })).not.toContain('Start development');
    const linked = actions({ ...issue, isEpic: true, developmentTask: { taskId: 'completed-task', workspaceId: 'fork-workspace' } });
    expect(linked).toContain('View task');
    expect(linked).toContain('Unmark as Epic');
    expect(linked).not.toContain('Start development');
  });

  it('refreshes a missing local detail snapshot before displaying its type', async () => {
    const local: WorkspaceIssueDetailDto = {
      repositoryId: 1,
      issueNumber: 7,
      timeline: [],
      currentType: null,
      availableTypes: [],
      refreshedAt: null,
      standing: null,
    };
    const remote = {
      ...local,
      currentType: 'Bug',
      availableTypes: ['Task', 'Bug'],
      refreshedAt: '2026-09-05T10:00:00Z',
    };
    const bridge = {
      fetchWorkspaceIssueDetail: vi.fn().mockResolvedValue(local),
      refreshWorkspaceIssueDetail: vi.fn().mockResolvedValue(remote),
    };

    await expect(loadWorkspaceIssueDetail(bridge, 'workspace-1', 7)).resolves.toEqual(remote);
    expect(bridge.fetchWorkspaceIssueDetail).toHaveBeenCalledWith('workspace-1', 7);
    expect(bridge.refreshWorkspaceIssueDetail).toHaveBeenCalledWith('workspace-1', 7);
  });

  it('renders the PR discussion style with GitHub issue metadata and activity', () => {
    const participants = issueParticipants(issue, timeline);
    const html = renderToStaticMarkup(<IssueOverview issue={issue} metadata={metadata} timeline={timeline} participants={participants}
      repository="owner/repo" workspaceId="workspace-1" timelineLoading={false}
      onClose={async () => {}} onComment={async () => {}} />);

    expect(html).toContain('class="pr-overview issue-overview"');
    expect(html).toContain('class="pr-card pr-description"');
    expect(html).toContain('<h3>Description</h3>');
    expect(html).toContain('I can reproduce this.');
    expect(html).toContain('assigned <strong>bob</strong>');
    expect(html).toContain('unassigned <strong>bob</strong>');
    expect(html).not.toContain('issue-rail');
    expect(html).not.toContain('aria-label="Add reaction"');
    expect(html).toContain('class="pr-composer"');
    expect(html).toContain('>Close issue</button>');
    expect(html).toMatch(/pr-better-words" type="button" disabled="" aria-busy="false" aria-label="Better words"/);
  });

  it('lists in its details who the issue is for and what it is tied to', () => {
    const progress = { name: 'In progress', category: 'started' };
    const html = renderToStaticMarkup(<IssueDetails issue={issue} repository="owner/repo" workspaceId="workspace-1" readOnly={false} metadata={metadata} participants={issueParticipants(issue, timeline)}
      issueType={{ current: 'Task', available: ['Task', 'Bug'] }} over={false} work={{ tasks: [], start: [] }} onMetadataChange={async () => {}} onTypeChange={async () => {}} onLinked={() => {}}
      standing={{ status: progress, choices: [], milestone: '1.8', parent: null,
        children: [{ repository: 'owner/repo', number: 9, title: 'A part of it', url: 'https://github.com/owner/repo/issues/9', status: progress }],
        pullRequests: [{ repository: 'owner/repo', number: 12, title: 'The fix', url: 'https://github.com/owner/repo/pull/12', state: 'draft' }] }} />);

    expect([...html.matchAll(/<section class="pull-details__section" aria-label="([^"]+)"/g)].map(match => match[1]))
      .toEqual(['Assignees', 'Participants', 'Task', 'Labels', 'Linked work items', 'Linked pull requests', 'Properties']);
    expect(html).toContain('A part of it<small>repo #9 · In progress</small>');
    expect(html).toContain('The fix<small>repo #12 · closes this issue</small>');
    expect(html).toContain('<dd>1.8</dd>');
    expect(html).toContain('data-type="task"');
    expect(html).toContain('value="Task" selected=""');
  });

  it('reads a stored detail again when the issue changed after it, or when it never held a status', () => {
    const standing = { status: { name: 'Open', category: 'open' }, choices: [], milestone: null, parent: null, children: [], pullRequests: [] };
    const read = { refreshedAt: '2026-09-05T10:00:00Z', standing };
    expect(detailIsBehind(read, '2026-09-05T09:00:00Z')).toBe(false);
    expect(detailIsBehind(read, '2026-09-05T11:00:00Z')).toBe(true);
    expect(detailIsBehind({ ...read, standing: null }, '2026-09-05T09:00:00Z')).toBe(true);
  });

  it('draws a stored issue by its step, and one without steps as open', () => {
    const mark = (name: string | null) => renderToStaticMarkup(<IssueMark status={storedStatus(name)} />);
    expect(new Set(['Backlog', 'Todo', 'In progress', 'In review'].map(mark)).size).toBe(4);
    expect(mark(null)).toBe(mark('Backlog'));
  });

  it('uses the pull-request heading treatment for issue-form sections', () => {
    const css = readFileSync(resolve(process.cwd(), 'src/css/pulls.css'), 'utf8');
    const headingRule = css.match(/:root \.slate-prose \.markdown-body :is\(h1, h2\),[^{]*\{[^}]*\}/)?.[0] ?? '';

    expect(headingRule).toContain(':root .issue-overview .pr-description .markdown-body h3');
    expect(headingRule).toContain('border-bottom: 1px solid var(--border)');
    expect(headingRule).toContain('font-size: var(--font-size-h4)');
  });

  it('deduplicates participants and keeps the best avatar', () => {
    const participants = issueParticipants(issue, [
      ...timeline,
      { remoteId: 3, event: 'assigned', actor: 'BOB', timestamp: null, body: null, payload: { ...payload, actorAvatarUrl: 'https://avatars.example/bob' } },
    ]);

    expect(participants).toEqual([
      { login: 'alice', avatarUrl: 'https://avatars.example/alice' },
      { login: 'bob', avatarUrl: 'https://avatars.example/bob' },
      { login: 'carol', avatarUrl: 'https://avatars.example/carol' },
    ]);
  });

  it('pins selected assignees before cached repository users', () => {
    const options = issueAssigneeOptions(
      ['bob', 'carol'],
      [
        { login: 'alice', avatarUrl: '/api/avatars/alice', bot: false },
        { login: 'CAROL', avatarUrl: '/api/avatars/carol', bot: false },
      ],
    );

    expect(options.map(option => `${option.login}:${option.selected}`))
      .toEqual(['bob:true', 'carol:true', 'alice:false']);
    expect(options[0]?.avatarUrl).toBeNull();
    expect(options[1]?.avatarUrl).toBe('/api/avatars/carol');
  });

  it('says once that sub-issues were added, though each also mentions the issue', () => {
    const about = (event: string, actor: string, number: number, at: string): WorkspaceIssueTimelineEventDto => ({ remoteId: number * 10 + event.length, event, actor, timestamp: at, body: null,
      payload: { ...payload, sourceTitle: `Part ${number}`, sourceUrl: `https://github.com/owner/repo/issues/${number}`, sourceNumber: number } });
    const numbers = [21, 22, 23, 24];
    const html = renderToStaticMarkup(<IssueOverview issue={issue} metadata={metadata} participants={[]}
      timeline={[...numbers.map(number => about('cross-referenced', 'alice', number, '2026-08-21T11:00:00Z')), ...numbers.map(number => about('sub_issue_added', 'alice', number, '2026-08-21T11:01:00Z')),
        about('cross-referenced', 'bob', 30, '2026-08-21T12:00:00Z'), { ...about('closed', 'bob', 1, '2026-08-21T13:00:00Z'), payload }]}
      repository="owner/repo" workspaceId="workspace-1" timelineLoading={false} onClose={async () => {}} onComment={async () => {}} />);

    const lines = html.split('data-slot="timeline-item"').slice(1).map(line => line.replace(/<svg.*?<\/svg>/gs, '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' '));
    expect(lines).toHaveLength(3);
    expect(html).not.toContain('lucide-git-pull-request-closed"');
    expect(lines[0]).toContain('alice added 4 sub-issues');
    expect(lines[0]).toMatch(/#21 Part 21 #22 Part 22 #23 Part 23 Show 1 more/);
    expect(lines[1]).toContain('bob mentioned this in Part 30');
  });

  it('links cross-referenced timeline events to the source preview', () => {
    const crossReference: WorkspaceIssueTimelineEventDto = {
      remoteId: 3,
      event: 'cross-referenced',
      actor: 'bob',
      timestamp: '2026-08-21T11:00:00Z',
      body: null,
      payload: {
        ...payload,
        sourceTitle: 'Related pull request',
        sourceUrl: 'https://github.com/owner/repo/pull/8',
        sourceNumber: 8,
      },
    };

    const html = renderToStaticMarkup(<IssueOverview issue={issue} metadata={metadata} timeline={[crossReference]} participants={[]}
      repository="owner/repo" workspaceId="workspace-1" timelineLoading={false}
      onClose={async () => {}} onComment={async () => {}} />);

    expect(html).toContain('mentioned this in <a class="md-reference is-pull"');
    expect(html).toContain('href="https://github.com/owner/repo/pull/8"');
    expect(html).toContain('Related pull request</a>');
  });
});
