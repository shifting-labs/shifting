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
import { describe, expect, it } from 'vitest';
import { previewTask } from '../agents/fixtures/previewBridge';
import { jiraAttentionItem } from '../jira/attention';
import { jiraIssue } from '../jira/fixtures/jira';
import { pr } from '../pulls/fixtures/pullRequest';
import type { JiraActivity, JiraTaskSource } from '../jira/contracts';
import type { AppNotice } from '../notices/contracts';
import type { AuthoredIssueDto, PullRequestDto } from '../types';
import type { GoalItemDto, WorkItemDto } from '../workitems/contracts';
import { issueAttentionItem, pullRequestItem, type AttentionItem } from './attention';
import { isOwnWork, myWorkItems, taskDecisions, workRows } from './work';

const workspace = { id: 'ws1', name: 'Repository', repository: 'owner/repository' };

function mine(number: number, extra: Partial<PullRequestDto> = {}): AttentionItem {
  return pullRequestItem(pr({ repo: 'owner/repository', number, title: `Change ${number}`, author: 'me', state: 'open', ...extra }));
}

const build = (candidates: AttentionItem[], extra: Partial<Parameters<typeof myWorkItems>[0]> = {}) =>
  myWorkItems({ candidates, tasks: [], activity: {}, work: [], viewerLogin: 'me', ended: true, ...extra });

const places = (candidates: AttentionItem[], extra?: Partial<Parameters<typeof myWorkItems>[0]>) =>
  workRows(build(candidates, extra)).map(row => [row.ref, row.group, row.state.text, row.action]);

const notice = (taskId: string, kind: AppNotice['kind']): AppNotice => ({ delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null, id: `${kind}:${taskId}`, kind, taskId, workspaceId: 'ws1', turnId: null, reviewId: null,
  title: taskId, pullRequest: null, pullRequestTitle: null, changes: null, message: 'Keep the old path?', repository: 'owner/repository', laneId: 'claude', occurredAt: '2026-08-15T00:00:00Z' });

/** A task whose turn runs now. */
const runningTask = (id: string, number: number) => ({ ...previewTask('ws1', id), mutationClaim: { kind: 'TURN' as const, ownerId: 'turn', acquiredAt: '2026-08-15T00:03:00Z' },
  pullRequest: { number, title: `Change ${number}`, state: 'open', draft: false } });

describe('My work', () => {
  it('puts each pull request in one group, with its state and its one next step', () => {
    expect(places([
      mine(1, { reviewDecision: 'APPROVED', mergeable: true, mergeableState: 'clean', updatedAt: '2026-08-15T00:09:00Z' }),
      mine(2, { reviewDecision: 'CHANGES_REQUESTED', updatedAt: '2026-08-15T00:08:00Z' }),
      mine(3, { ciStatus: 'FAILING', failingChecks: ['maven-checks'], updatedAt: '2026-08-15T00:07:00Z' }),
      mine(4, { requestedReviewers: ['ana'], updatedAt: '2026-08-15T00:06:00Z' }),
      mine(5, { draft: true, updatedAt: '2026-08-15T00:05:00Z' }),
      mine(6, { state: 'merged', mergedAt: '2026-08-15T00:04:00Z', updatedAt: '2026-08-16T00:00:00Z' }),
      mine(7, { state: 'closed', updatedAt: '2026-08-15T00:03:00Z' }),
      mine(8, { mergeable: false, mergeableState: 'dirty', updatedAt: '2026-08-15T00:02:00Z' }),
      mine(9, { reviewDecision: 'APPROVED', mergeable: true, mergeableState: 'clean', updatedAt: '2026-08-15T00:01:00Z',
        latestActivity: { ...feedback(), event: 'added_to_merge_queue' } }),
    ])).toEqual([
      ['repository #1', 'ready', 'Approved', 'merge'],
      ['repository #2', 'needs', 'Changes requested', 'reply'],
      ['repository #3', 'needs', '1 check failing', 'fix'],
      ['repository #4', 'review', 'Waiting on ana', null],
      ['repository #5', 'draft', 'Draft', 'ready'],
      ['repository #6', 'merged', 'Merged', null],
      ['repository #7', 'closed', 'Closed, not merged', null],
      ['repository #8', 'needs', 'Merge conflicts', 'fix'],
      ['repository #9', 'review', 'In the merge queue', null],
    ]);
  });

  it.each([
    [{ mergeable: null, mergeableState: null }, 'needs'],
    [{ mergeable: true, mergeableState: 'unknown' }, 'needs'],
    [{ mergeable: true, mergeableState: 'blocked' }, 'needs'],
    [{ mergeable: true, mergeableState: 'behind' }, 'needs'],
    [{ ciStatus: 'PENDING' as const }, 'review'],
  ])('never calls an approved pull request ready before a merge is confirmed: %j', (extra, group) => {
    expect(places([mine(1, { reviewDecision: 'APPROVED', ...extra })]).map(row => row[1])).toEqual([group]);
  });

  it.each(['commented', 'review_thread', 'reviewed'])('says what a reviewer wrote in a %s event, even after opening the pull request', event => {
    const [row] = workRows(build([mine(1, {
      latestActivity: { ...feedback(event), excerpt: 'Can the wait stop at 30 seconds?' }, viewedAt: '2026-08-15T00:02:00Z', headPushedAt: '2026-08-15T00:00:00Z',
    })]));
    expect(row).toMatchObject({ group: 'needs', state: { text: 'Feedback received', tone: 'amber' }, action: 'reply', at: '2026-08-15T00:01:00Z',
      note: { who: 'ana', text: 'Can the wait stop at 30 seconds?' } });
  });

  it.each([
    { latestActivity: feedback('commented', 'ME') },
    { latestActivity: feedback('commented', 'checks[bot]') },
    { latestActivity: feedback('commented', null) },
    { latestActivity: feedback('labeled') },
    { latestActivity: feedback('committed') },
    { latestActivity: feedback(), headPushedAt: '2026-08-15T00:02:00Z' },
    { latestActivity: feedback(), reviewedAt: '2026-08-15T00:02:00Z', handledAction: 'COMMENTED' as const },
  ])('leaves quiet or already answered activity in review: %j', extra => {
    expect(places([mine(1, extra)])).toEqual([['repository #1', 'review', 'Waiting on review', null]]);
  });

  it('puts a reviewer\'s words ahead of red checks and conflicts, as Today does, and keeps ready pull requests ready', () => {
    expect(places([
      mine(1, { latestActivity: feedback(), reviewDecision: 'APPROVED', ciStatus: 'FAILING', failingChecks: ['build'] }),
      mine(2, { latestActivity: feedback(), reviewDecision: 'APPROVED', mergeable: false, mergeableState: 'dirty' }),
      mine(3, { latestActivity: feedback(), reviewDecision: 'CHANGES_REQUESTED' }),
      mine(4, { latestActivity: feedback(), reviewDecision: 'APPROVED' }),
      mine(5, { latestActivity: feedback(), draft: true }),
    ]).map(row => row.slice(1, 3))).toEqual([
      ['needs', 'Feedback received'], ['needs', 'Feedback received'], ['needs', 'Changes requested'], ['ready', 'Approved'], ['draft', 'Draft'],
    ]);
  });

  it('lists work an agent is doing under Running until it asks for a decision, whatever its pull request asks', () => {
    const task = runningTask('task-1', 7);
    const input = { tasks: [{ task, workspace }] };
    const [running] = workRows(build([mine(7, { reviewDecision: 'CHANGES_REQUESTED' })], input));
    expect(running).toMatchObject({ group: 'run', state: { text: 'Changes requested' }, action: null, note: { who: 'Codex', live: true } });
    const [asking] = workRows(build([mine(7)], { ...input, decisions: taskDecisions([notice('task-1', 'QUESTION'), notice('task-1', 'FAILURE')]) }));
    expect(asking).toMatchObject({ group: 'needs', state: { text: 'Agent has a question' }, action: 'answer', note: { who: 'Claude', text: 'Keep the old path?' } });
  });

  it('names a ticket by its one pull request until the ticket itself asks for something', () => {
    const task = (id: string, state: string) => ({ ...previewTask('ws1', id), jiraSource: { ...jiraSource(), cloudId: jiraIssue.cloudId, issueId: jiraIssue.id },
      pullRequest: { number: 7, title: 'Change 7', state, draft: false } });
    const ticket = (activity: JiraActivity | null) => jiraAttentionItem({ ...jiraIssue, latestActivity: activity });
    const said = (text: string): JiraActivity => ({ kind: 'COMMENTED', at: '2026-08-15T00:04:00Z', actor: { accountId: 'someone', displayName: 'Ana Silva', avatarUrl: null },
      from: null, to: null, note: text, fields: [] });
    const merged = mine(7, { state: 'merged', mergedAt: '2026-08-15T00:03:00Z' });
    const open = { tasks: [{ task: task('task-1', 'open'), workspace }] };
    const done = { tasks: [{ task: task('task-1', 'merged'), workspace }] };
    expect(places([ticket(null), mine(7)], open)).toEqual([['repository #7', 'review', 'Waiting on review', null]]);
    expect(places([ticket(said('Same cause as ENG-2?')), mine(7)], open)).toEqual([[jiraIssue.key, 'needs', 'Question on the ticket', 'reply']]);
    expect(places([ticket(said('Thanks.')), mine(7)], open).map(row => row[1])).toEqual(['review']);
    expect(places([ticket(null), merged], done)).toEqual([[jiraIssue.key, 'needs', 'Ticket is behind', 'done']]);
    const moved: JiraActivity = { kind: 'STATUS_CHANGED', at: '2026-08-15T00:05:00Z', actor: null, from: null, to: null, note: null, fields: [] };
    expect(places([ticket(moved), merged], done).map(row => row[1])).toEqual(['review']);
    // Its own tab always lists the ticket, under its own name.
    expect(workRows(build([ticket(null), mine(7)], open), 'jira').map(row => [row.title, row.ref, row.group, row.pr?.number])).toEqual([[jiraIssue.title, jiraIssue.key, 'review', 7]]);
  });

  it('lets the most pressing pull request speak for work with several, and lists each of them once under Pull requests', () => {
    const items = build([ticketItem(), mine(7, { state: 'merged' }), mine(8, { ciStatus: 'FAILING' }), mine(9)], { work: [localWork('note', 'The ticket', [
      link('JIRA', `connection:${jiraIssue.cloudId}:${jiraIssue.id}`), ...[7, 8, 9].map(number => link('PULL_REQUEST', `owner/repository#${number}`)),
    ])] });
    expect(workRows(items).map(row => [row.title, row.group, row.pr?.number])).toEqual([[jiraIssue.title, 'needs', 8]]);
    expect(workRows(items, 'pr').map(row => [row.title, row.group]).sort()).toEqual([['Change 7', 'merged'], ['Change 8', 'needs'], ['Change 9', 'review']]);
  });

  it('offers a first task only where one can start', () => {
    const assigned = { ...issueAttentionItem(issue(11), 'owner/repository', 'ws1'), kind: 'assigned' as const };
    expect(places([assigned, ticketItem()], { authored: [authoredIssue('other/project', 12)] }).sort()).toEqual([
      [jiraIssue.key, 'nopr', jiraIssue.status.name, 'start'],
      ['project #12', 'nopr', 'Opened by you', null],
      ['repository #11', 'nopr', 'Open issue', 'start'],
    ].sort());
  });

  it('lists a ticket with the task and pull request delivering it once, and leaves others’ pull requests out', () => {
    const task = { ...previewTask('ws1', 'task-1'), jiraSource: { ...jiraSource(), cloudId: jiraIssue.cloudId, issueId: jiraIssue.id },
      pullRequest: { number: 7, title: 'Change 7', state: 'open', draft: false } };
    const ticket = jiraAttentionItem(jiraIssue);
    const items = myWorkItems({ candidates: [ticket, mine(7), pullRequestItem(pr({ repo: 'owner/repository', number: 8, author: 'ana' }))],
      tasks: [{ task, workspace }], activity: {}, work: [], viewerLogin: 'me' });
    expect(items.map(item => [item.source, item.label, item.prs.map(each => each.number)])).toEqual([['jira', jiraIssue.key, [7]]]);
    expect(items[0].keys).toEqual([ticket.key.toLowerCase(), 'pr:1', 'task:task-1']);
    expect(isOwnWork(ticket, 'me')).toBe(true);
    expect(isOwnWork(mine(7), 'me')).toBe(true);
    expect(isOwnWork(pullRequestItem(pr({ number: 8, author: 'ana' })), 'me')).toBe(false);
  });

  it('opens each pull request through its workspace or account, not the desktop sign-in', () => {
    const task = { ...previewTask('ws1', 'task-1'), pullRequest: { number: 7, title: 'Change 7', state: 'open', draft: false } };
    const hosted = { ...mine(9, { workspaceId: 'gitlab-workspace', accountId: 11 }), workspaceId: 'gitlab-workspace' };
    const items = myWorkItems({ candidates: [mine(8, { accountId: 11 }), hosted],
      tasks: [{ task, workspace }], activity: {}, work: [], viewerLogin: 'me' });
    expect(items.flatMap(item => item.prs.map(each => [each.number, each.workspaceId, each.accountId])).sort())
      .toEqual([[7, 'ws1', null], [8, null, 11], [9, 'gitlab-workspace', 11]]);
  });

  it('lists an issue assigned to the viewer only once when they also opened it', () => {
    const assigned = { ...issueAttentionItem(issue(11), 'owner/repository', 'ws1'), kind: 'assigned' as const };
    const items = myWorkItems({ candidates: [assigned], tasks: [], activity: {}, work: [], viewerLogin: 'me',
      authored: [authoredIssue('owner/repository', 11), authoredIssue('other/project', 12)] });
    expect(items.map(item => [item.label, item.authored ?? false, item.target.workspaceId])).toEqual([['repository#11', false, 'ws1'], ['project#12', true, null]]);
  });

  it('joins local work started from an issue or a ticket to that row, with its task and pull request, instead of listing it twice', () => {
    const assigned = { ...issueAttentionItem(issue(11), 'owner/repository', 'ws1'), kind: 'assigned' as const };
    const ticket = jiraAttentionItem(jiraIssue);
    const task = { ...previewTask('ws1', 'task-1'), title: 'Fix the issue' };
    const other = { ...previewTask('ws1', 'task-2'), title: 'Fix the ticket', pullRequest: { number: 7, title: 'Change 7', state: 'open', draft: false } };
    const items = myWorkItems({ candidates: [assigned, ticket], tasks: [{ task, workspace }, { task: other, workspace }], activity: {}, viewerLogin: 'me', work: [
      localWork('note-issue', 'Issue 11', [link('ISSUE', 'owner/repository#11'), link('TASK', 'task-1')]),
      localWork('note-ticket', 'The ticket', [link('JIRA', `connection:${jiraIssue.cloudId}:${jiraIssue.id}`), link('TASK', 'task-2'),
        link('PULL_REQUEST', 'owner/repository#7')]),
      localWork('note-alone', 'Write the release notes', []),
    ] });
    expect(items.map(item => [item.source, item.title, item.note?.id ?? null, item.task?.id ?? null, item.prs.map(each => each.number)]).sort()).toEqual([
      ['issue', 'Issue 11', 'note-issue', 'task-1', []],
      ['jira', ticket.title, 'note-ticket', 'task-2', [7]],
      ['local', 'Write the release notes', null, null, []],
    ]);
  });

  it('lists ended work only for My work, with how it ended and who worked on it', () => {
    const done = { ...previewTask('ws1', 'task-1'), state: 'COMPLETED', updatedAt: '2026-08-15T00:01:00Z' };
    const input: Parameters<typeof myWorkItems>[0] = { candidates: [mine(9, { state: 'merged', updatedAt: '2026-08-15T00:02:00Z' })], tasks: [{ task: done, workspace }],
      activity: {}, work: [], viewerLogin: 'me' };
    expect(myWorkItems(input)).toEqual([]);
    expect(myWorkItems({ ...input, ended: true }).map(item => [item.label, item.ended, item.repos, item.agents])).toEqual([
      ['repository#9', 'Merged', ['owner/repository'], []],
    ]);
  });

  it('leads a task with its own pull request when no row holds it, and drops it once that pull request merged', () => {
    const merged = { ...previewTask('ws1', 'task-1'), title: 'Backport a fix', pullRequest: { number: 9, title: 'Change 9', state: 'merged', draft: false } };
    const drafted = { ...previewTask('ws1', 'task-2'), title: 'Draft a fix', pullRequest: { number: 10, title: 'Change 10', state: 'open', draft: true } };
    const input: Parameters<typeof myWorkItems>[0] = { candidates: [], tasks: [merged, drafted].map(task => ({ task, workspace })), activity: {}, work: [], viewerLogin: 'me' };
    expect(myWorkItems(input).map(item => [item.source, item.title, item.prs[0].state, item.ended, item.task?.id ?? null])).toEqual([['pr', 'Change 10', 'draft', null, 'task-2']]);
    expect(myWorkItems({ ...input, ended: true }).map(item => [item.title, item.ended]).sort()).toEqual([['Change 10', null], ['Change 9', 'Merged']]);
  });
});

function ticketItem(): AttentionItem {
  return jiraAttentionItem(jiraIssue);
}

function link(kind: GoalItemDto['kind'], key: string): GoalItemDto {
  return { kind, key, label: key, title: key, state: 'WORKING', status: 'Open', blocked: false, url: null, activity: null, addedAt: '2026-08-15T00:00:00Z' };
}

function localWork(id: string, title: string, links: GoalItemDto[]): WorkItemDto {
  return { id, workspaceId: 'ws1', isEpic: false, contextLinks: [], title, kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY', state: 'WORKING',
    revision: 0, priority: 'NORMAL', blockedBy: [], links, history: [], createdAt: '2026-08-15T00:00:00Z', updatedAt: '2026-08-15T00:00:00Z' };
}

function feedback(event = 'commented', actor: string | null = 'ana'): NonNullable<PullRequestDto['latestActivity']> {
  return { event, actor, timestamp: '2026-08-15T00:01:00Z', state: event === 'reviewed' ? 'COMMENTED' : null, label: null, requestedReviewer: null };
}

function issue(number: number) {
  return { id: number, epicId: `ISSUE:github.com:${number}`, number, title: `Issue ${number}`, body: '', author: 'ana', authorAvatarUrl: '', htmlUrl: '', labels: [], assignees: ['me'],
    commentCount: 0, createdAt: '2026-08-15T00:00:00Z', updatedAt: '2026-08-15T00:02:00Z' };
}

function authoredIssue(repo: string, number: number): AuthoredIssueDto {
  return { repo, number, title: `Issue ${number}`, htmlUrl: `https://github.com/${repo}/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-08-15T00:00:00Z', updatedAt: '2026-08-15T00:01:00Z' };
}

function jiraSource(): JiraTaskSource {
  return { connectionId: jiraIssue.connectionId, cloudId: jiraIssue.cloudId, issueId: jiraIssue.id, key: jiraIssue.key, title: jiraIssue.title,
    body: '', updatedAt: jiraIssue.updatedAt, url: jiraIssue.url, initialTurnId: null, instructions: '' };
}
