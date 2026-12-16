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
import type { RunningTask } from '../agents/runningTaskModel';
import type { AppNotice } from '../notices/contracts';
import type { AgendaTargetDto, AssistantItemDto, AssistantReceiptDto, AssistantRowDto } from '../types';
import { workspaceAgentTaskRoute, workspaceIssueRoute, workspacePullRequestRoute, workspaceReviewTaskRoute, workspaceRoute } from '../workspaces/model';
import { settingsRoute } from '../settings/routes';
import {
  CONVERSATIONS_ROUTE, answeredOffers, arrivedOpen, conversationFromRoute, conversationRoute, createdDrafts, dayLabel, decisionOrder, endedTurns, inAnswerOrder, intentChoices,
  linkRefs, localDay, matchingConversations, taskPills,
  pageRoute, receiptPlace, reportActivity, refFromHref, refLabel, rowState, rowTitle, screenRef, takesSuggestion, timelineDays, waitingCards,
} from './model';

const target: AgendaTargetDto = { kind: 'PULL', workspaceId: 'ws', repo: 'owner/repository', number: 31402, id: null, connectionId: null, cloudId: null };

describe('screenRef', () => {
  it('names the top layer before the page under it', () => {
    expect(screenRef({ kind: 'pull', repo: 'Owner/Repository', number: 7 }, workspaceAgentTaskRoute('ws', 't1'), 'owner/repository')).toBe('pr:owner/repository#7');
    expect(screenRef({ kind: 'issue', repo: 'a/B', number: 3, workspaceId: 'ws' }, '#/home', null)).toBe('issue:ws:a/b#3');
    expect(screenRef({ kind: 'jira', connectionId: 'c', cloudId: 'cloud', issueId: '10042' }, '#/home', null)).toBe('jira:cloud:10042');
    expect(screenRef({ kind: 'work', workspaceId: 'ws', itemId: 'w-22' }, '#/home', null)).toBe('work:w-22');
    expect(screenRef({ kind: 'task', workspaceId: 'ws', taskId: 't9' }, '#/home', null)).toBe('task:t9');
  });

  it('reads pull request, task and review routes, and nothing elsewhere', () => {
    expect(screenRef(undefined, '#/pulls/Owner/repository/31402', null)).toBe('pr:owner/repository#31402');
    expect(screenRef(undefined, workspaceAgentTaskRoute('ws', 't1'), null)).toBe('task:t1');
    expect(screenRef(undefined, workspaceReviewTaskRoute('ws', 'r1'), null)).toBe('review:r1');
    expect(screenRef(undefined, workspacePullRequestRoute('ws', 12), 'Owner/Repository')).toBe('pr:owner/repository#12');
    expect(screenRef(undefined, workspaceIssueRoute('ws', 5), 'owner/repository')).toBe('issue:ws:owner/repository#5');
    expect(screenRef(undefined, workspacePullRequestRoute('ws', 12), null)).toBeNull();
    expect(screenRef(undefined, '#/home', 'owner/repository')).toBeNull();
  });
});

describe('refLabel', () => {
  it('shows numbers for pull requests and issues, and the kind otherwise', () => {
    expect(refLabel('pr:owner/repository#31402')).toBe('#31402');
    expect(refLabel('issue:ws:owner/repository#9')).toBe('#9');
    expect(refLabel('work:w-22')).toBe('work item');
    expect(refLabel('jira:cloud:10042')).toBe('Jira ticket');
  });
});

describe('linkRefs', () => {
  const targets = { 'pr:owner/repository#31402': target };
  const link = (label: string) => `[${label}](https://shifting.invalid/ref?r=${encodeURIComponent('pr:owner/repository#31402')})`;

  it('links refs with a target, written as links or bare', () => {
    expect(linkRefs('Review [#31402](pr:owner/repository#31402) first.', targets)).toBe(`Review ${link('#31402')} first.`);
    expect(linkRefs('Review pr:owner/repository#31402.', targets)).toBe(`Review ${link('#31402')}.`);
    expect(refFromHref(`https://shifting.invalid/ref?r=${encodeURIComponent('pr:owner/repository#31402')}`)).toBe('pr:owner/repository#31402');
    expect(refFromHref('https://github.com/owner/repository/pull/31402')).toBeNull();
  });

  it('keeps only the label of a ref without a target, and leaves longer refs and code alone', () => {
    expect(linkRefs('See [the fix](pr:owner/repository#1).', targets)).toBe('See the fix.');
    expect(linkRefs('See pr:owner/repository#314021 and `pr:owner/repository#31402`.', targets)).toBe('See pr:owner/repository#314021 and `pr:owner/repository#31402`.');
    expect(linkRefs('Nothing to link.', {})).toBe('Nothing to link.');
  });
});

describe('waitingCards', () => {
  const notice = (id: string, kind: AppNotice['kind'], minute: number, fields: Partial<AppNotice> = {}): AppNotice => ({
    delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
    id, kind, taskId: id, workspaceId: 'ws', turnId: null, reviewId: null, title: id, pullRequest: null, pullRequestTitle: null, changes: null,
    message: '', repository: 'owner/repository', laneId: 'claude', occurredAt: `2026-10-17T09:${String(minute).padStart(2, '0')}:00Z`,
    ...fields,
  });
  const task = (id: string, status: RunningTask['status'], minute: number): RunningTask => ({
    id, workspaceId: 'ws', title: id, repository: 'owner/repository', kind: 'TASK', targetId: id, status, startedAt: `2026-10-17T09:${String(minute).padStart(2, '0')}:00Z`,
    expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
  });

  it('puts what waits on the user under Decision, a failed turn too, finished turns under Finished and running tasks under Running, newest first', () => {
    const cards = waitingCards([notice('approval:a', 'APPROVAL', 49), notice('done', 'TURN_FINISHED', 31), notice('failed', 'FAILURE', 58)],
      [task('t1', 'RUNNING', 50), task('t2', 'COMPLETED', 59)]);
    expect(cards.map(card => [card.key, card.group])).toEqual([['failed', 'decision'], ['running:t1', 'running'], ['approval:a', 'decision'], ['done', 'finished']]);
  });

  it('keeps independent pending approvals and questions for the same task', () => {
    const cards = waitingCards([notice('approval:a', 'APPROVAL', 20, { taskId: 't1' }), notice('approval:b', 'QUESTION', 21, { taskId: 't1' })],
      [task('t1', 'RUNNING', 22)]);
    expect(cards.map(card => card.key)).toEqual(['approval:b', 'approval:a']);
  });

  it('keeps only the newest result per task and leaves other tasks on the same pull request available to Decide', () => {
    const cards = waitingCards([
      notice('finished:old', 'TURN_FINISHED', 10, { taskId: 't1' }),
      notice('review:new', 'TURN_FINISHED', 40, { taskId: 'r1', pullRequest: 'Owner/Repository#7' }),
      notice('review:old', 'TURN_FINISHED', 30, { taskId: 'r2', pullRequest: 'owner/repository#7' }),
      notice('approval:q', 'QUESTION', 20, { taskId: 'r3', pullRequest: 'owner/repository#7' }),
    ], [task('t1', 'RUNNING', 15)]);
    expect(cards.map(card => card.key)).toEqual(['review:new', 'review:old', 'approval:q', 'running:t1']);
  });

  it('keeps a review’s result while its reviewer answers a question about it', () => {
    const cards = waitingCards([notice('finished:verdict', 'TURN_FINISHED', 10, { taskId: 'r1', reviewId: 'review' })], [task('r1', 'RUNNING', 20)]);
    expect(cards.map(card => card.key)).toEqual(['finished:verdict']);
  });
});

describe('takesSuggestion', () => {
  const key = (name: string, fields: Partial<{ shiftKey: boolean; altKey: boolean; ctrlKey: boolean; metaKey: boolean }> = {}) =>
    ({ key: name, shiftKey: false, altKey: false, ctrlKey: false, metaKey: false, ...fields });

  it('takes Tab or → in an empty composer only, without modifiers', () => {
    expect(takesSuggestion(key('Tab'), '')).toBe(true);
    expect(takesSuggestion(key('ArrowRight'), '')).toBe(true);
    expect(takesSuggestion(key('ArrowRight'), 'what')).toBe(false);
    expect(takesSuggestion(key('ArrowRight', { metaKey: true }), '')).toBe(false);
    expect(takesSuggestion(key('Tab'), '  \n')).toBe(true);
    expect(takesSuggestion(key('Tab'), 'what is running?')).toBe(false);
    expect(takesSuggestion(key('Tab', { shiftKey: true }), '')).toBe(false);
    expect(takesSuggestion(key('Enter'), '')).toBe(false);
  });
});

describe('decisionOrder', () => {
  const notice = (id: string, minute: number, expiresAt?: string): AppNotice => ({
    delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
    id, kind: 'APPROVAL', taskId: id, workspaceId: 'ws', turnId: null, reviewId: null, title: id, pullRequest: null, pullRequestTitle: null, changes: null,
    message: '', repository: 'owner/repository', laneId: 'claude', occurredAt: `2026-10-17T09:${String(minute).padStart(2, '0')}:00Z`,
    ...(expiresAt === undefined ? {} : { expiresAt }),
  });

  it('puts the decision that expires soonest first, then the longest waiting', () => {
    const cards = waitingCards([notice('later', 30, '2026-10-17T09:36:00Z'), notice('sooner', 31, '2026-10-17T09:34:00Z'), notice('open', 10), notice('newer', 20)], []);
    expect(decisionOrder(cards).map(card => card.key)).toEqual(['sooner', 'later', 'open', 'newer']);
  });
});

describe('lists', () => {
  const row = (ref: string, kind: AssistantRowDto['kind'], at: string | null, fields: Partial<AssistantRowDto> = {}): AssistantRowDto => ({
    ref, kind, title: ref, key: null, state: null, ci: null, review: null, approvals: null, mine: false, mergeBlocked: false, youApproved: false, head: null, agent: null, epic: null,
    done: null, total: null, at, latest: null, target,
    ...fields,
  });
  const local = (day: number, hour: number): string => new Date(2026, 9, day, hour, 30).toISOString();

  it('puts each ref under the local day it last moved, the newest first, and the ones with no time last', () => {
    const rows = Object.fromEntries([row('pr:a#1', 'PULL', local(16, 9)), row('task:t1', 'TASK', local(17, 8)), row('work:w1', 'WORK', local(16, 23)),
      row('epic:e1', 'EPIC', null)].map(each => [each.ref, each]));
    expect(timelineDays(['pr:a#1', 'epic:e1', 'task:t1', 'pr:gone#2', 'work:w1'], rows)).toEqual([
      { day: '2026-10-17', refs: ['task:t1'] },
      { day: '2026-10-16', refs: ['work:w1', 'pr:a#1'] },
      { day: null, refs: ['epic:e1', 'pr:gone#2'] },
    ]);
    expect(timelineDays([], rows)).toEqual([]);
  });

  it('heads a day as Today, Yesterday or its date', () => {
    const now = new Date(2026, 9, 17, 0, 5).getTime();
    expect(localDay(now)).toBe('2026-10-17');
    expect(dayLabel('2026-10-17', now)).toBe('Today');
    expect(dayLabel('2026-10-16', now)).toBe('Yesterday');
    expect(dayLabel('2026-10-13', now)).toBe('Tue 13 Oct');
  });

  it('names where a row stands, a pull request by what it needs first', () => {
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'open', ci: 'failing', review: 'changes_requested' }))).toBe('Changes requested');
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'open', ci: 'failing', review: 'approved' }))).toBe('Checks failing');
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'open', ci: 'failing', mergeBlocked: true }))).toBe('Checks failing');
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'open', ci: 'passing', review: 'approved', mergeBlocked: true }))).toBe('Merge blocked');
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'open', ci: 'passing', review: 'approved' }))).toBe('Approved');
    expect(rowState(row('pr:a#1', 'PULL', null, { state: 'merged', review: 'approved' }))).toBe('Merged');
    expect(rowState(row('task:t1', 'TASK', null, { state: 'waiting' }))).toBe('Waiting');
    expect(rowState(row('work:w1', 'WORK', null, { state: 'planned' }))).toBe('Planned');
    // An Epic's done of total is a fact, so only its conclusion is a state.
    expect(rowState(row('epic:e1', 'EPIC', null, { done: 3, total: 6 }))).toBeNull();
    expect(rowState(row('epic:e1', 'EPIC', null, { state: 'concluded', done: 6, total: 6 }))).toBe('Concluded');
    expect(rowState(row('issue:ws:a#2', 'ISSUE', null))).toBeNull();
  });

  it('names where each kind of row lives in its tooltip', () => {
    expect(rowTitle(row('pr:owner/repository#31402', 'PULL', null, { key: '#31402', title: 'Retry commit' }))).toBe('owner/repository #31402 · Retry commit');
    expect(rowTitle(row('jira:c:1', 'JIRA', null, { key: 'ICE-7', title: 'Expire snapshots' }))).toBe('Jira ICE-7 · Expire snapshots');
    expect(rowTitle(row('task:t1', 'TASK', null, { agent: 'Claude Code', title: 'Expose ids' }))).toBe('Claude Code · Expose ids');
    expect(rowTitle(row('work:w1', 'WORK', null, { title: 'Add a column' }))).toBe('Work item · Add a column');
    expect(rowTitle(row('epic:e1', 'EPIC', null, { title: 'Write path' }))).toBe('Epic · Write path');
  });
});

describe('opens', () => {
  const receipt = (id: string, at: string, outcome: AssistantReceiptDto['outcome'], operation: AssistantReceiptDto['operation'] = 'OPEN'): AssistantItemDto => ({
    id, conversationId: 'c1', at, kind: 'RECEIPT', text: id, targets: {}, notReady: false, list: null, draft: null, report: null,
    receipt: { operation, outcome, detail: null, target, page: null, turnId: null, fix: null, words: 'open it' },
  });

  it('names the route of each page the assistant may open', () => {
    expect(pageRoute('settings/models')).toBe(settingsRoute('models'));
    expect(pageRoute('settings/workflow')).toBe('#/settings/agents/workflow');
    expect(pageRoute('settings/rules')).toBe('#/settings/agents/rules');
    expect(pageRoute('settings/skills')).toBe('#/settings/agents/rules');
    expect(pageRoute('pulls')).toBe('#/pulls');
    expect(pageRoute('settings')).toBe('#/settings');
    expect(pageRoute('settings/ws-account')).toBeNull();
    expect(pageRoute('terminal')).toBeNull();
    expect(pageRoute('workspaces/ws1')).toBe(workspaceRoute('ws1'));
    expect(pageRoute('workspaces/ws1/tasks')).toBe(workspaceRoute('ws1', 'tasks'));
    expect(pageRoute('workspaces/ws1/terminal')).toBeNull();
  });

  it('follows only the newest done open that came in after the panel opened, once', () => {
    const opened = Date.parse('2026-10-17T09:00:00Z');
    const items = [receipt('old', '2026-10-17T08:59:00Z', 'DONE'), receipt('first', '2026-10-17T09:00:05Z', 'DONE'), receipt('refused', '2026-10-17T09:00:06Z', 'REFUSED'),
      receipt('started', '2026-10-17T09:00:07Z', 'DONE', 'START_TASK'), receipt('second', '2026-10-17T09:00:08Z', 'DONE')];
    expect(arrivedOpen(items, opened, new Set())?.id).toBe('second');
    expect(arrivedOpen(items, opened, new Set(['second']))?.id).toBe('first');
    expect(arrivedOpen(items.slice(0, 1), opened, new Set())).toBeNull();
    const phone = { ...receipt('phone', '2026-10-17T09:01:00Z', 'DONE'), key: 'companion:request-id' };
    expect(arrivedOpen([...items, phone], opened, new Set())?.id).toBe('second');
    expect(arrivedOpen([phone], opened, new Set())).toBeNull();
  });
});

describe('the conversation as it reads', () => {
  const item = (id: string, kind: AssistantItemDto['kind'], fields: Partial<AssistantItemDto> = {}): AssistantItemDto => ({
    id, conversationId: 'c1', at: '2026-10-17T07:00:00Z', kind, text: id, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null, ...fields,
  });
  const task = (id: string): AgendaTargetDto => ({ ...target, kind: 'TASK', repo: null, number: null, id });
  const started = (id: string, taskId: string, turnId: string | null) => item(id, 'RECEIPT', {
    receipt: { operation: 'START_TASK', outcome: 'DONE', detail: null, target: task(taskId), page: null, turnId, fix: null, words: null },
  });
  const reported = (id: string, taskId: string, noticeId: string) => item(id, 'REPORT', { report: { delivery: 'INTERRUPT', deliveryReason: 'Your approval is required.', state: 'APPROVAL_REQUIRED', sourceTurnId: null, assessment: null, outcome: null, evidence: [], ruleActions: [], noticeId, target: task(taskId) } });
  const ids = (items: AssistantItemDto[]) => items.map(each => each.id);

  it('shows a message sent during a reply right above its own answer, and one still waiting at the end', () => {
    expect(ids(inAnswerOrder([item('u1', 'USER'), item('u2', 'USER'), item('l1', 'LIST'), item('r1', 'REPLY'), item('r2', 'REPLY')])))
      .toEqual(['u1', 'l1', 'r1', 'u2', 'r2']);
    expect(ids(inAnswerOrder([item('u1', 'USER'), item('u2', 'USER'), item('u3', 'USER'), item('f1', 'FAILURE'), item('r2', 'REPLY')])))
      .toEqual(['u1', 'f1', 'u2', 'r2', 'u3']);
    // A retried failure answers the same message again, and a report or a card's receipt stays where it came.
    expect(ids(inAnswerOrder([item('u1', 'USER'), item('f1', 'FAILURE'), item('k1', 'REPORT'), item('r1', 'REPLY'), item('u2', 'USER'), item('r2', 'REPLY')])))
      .toEqual(['u1', 'f1', 'k1', 'r1', 'u2', 'r2']);
  });

  it('folds earlier outcomes by work identity while preserving every live decision', () => {
    const before = reported('before', 't1', 'finished:old');
    const latest = reported('latest', 't1', 'finished:new');
    if (latest.report !== null) latest.report.target.repo = 'owner/repository';
    const pending = reported('pending', 't1', 'approval:a1');
    const notice: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'Approval required.', report: null, id: 'approval:a1', kind: 'APPROVAL',
      taskId: 't1', workspaceId: 'ws', turnId: null, reviewId: null, title: 'Approval', pullRequest: null, pullRequestTitle: null, changes: null,
      message: 'Approve this request.', repository: 'owner/repository', laneId: 'codex', occurredAt: before.at };
    const groups = reportActivity([before, pending, latest, reported('other', 't2', 'finished:other')], [notice]);
    expect([...groups.keys()]).toEqual(['latest', 'other']);
    expect(groups.get('latest')).toEqual([before]);
    expect([...groups.values()].flat()).not.toContain(pending);
  });

  it('keeps the newest work state when an older continuation receipt arrives later', () => {
    const progress = { ...reported('progress', 't1', 'running:new'), at: '2026-10-17T07:03:00Z' };
    const earlier = { ...reported('earlier', 't1', 'finished:earlier'), at: '2026-10-17T07:01:00Z' };
    const lateReceipt = { ...reported('late-receipt', 't1', 'continued:previous'), at: '2026-10-17T07:02:00Z' };
    if (progress.report !== null) progress.report.state = 'PROGRESS';
    if (lateReceipt.report !== null) lateReceipt.report.outcome = 'CONTINUED';
    const arrivalOrder = [progress, lateReceipt, earlier];
    const groups = reportActivity(arrivalOrder, []);
    expect([...groups.keys()]).toEqual(['progress']);
    expect(ids(groups.get('progress') ?? [])).toEqual(['earlier', 'late-receipt']);
    expect(ids(arrivalOrder)).toEqual(['progress', 'late-receipt', 'earlier']);
  });

  it('ends a receipt’s turn once a later report says how it ended or another turn of its task started', () => {
    const items = [started('s1', 't1', 'turn-1'), reported('k1', 't1', 'approval:a1'), reported('k2', 't1', 'stuck:turn-1:1'), started('s2', 't2', 'turn-2'),
      started('s3', 't1', 'turn-3'), reported('k3', 't2', 'finished:turn-2'), started('s4', 't1', null)];
    expect([...endedTurns(items)].sort()).toEqual(['s1', 's2']);
    expect([...endedTurns(items.slice(0, 3))]).toEqual([]);
  });
});

describe('createdDrafts', () => {
  it('names the work of each draft a receipt says the user created', () => {
    const receipt = (id: string, operation: AssistantReceiptDto['operation'], work: string | null): AssistantItemDto => ({
      id, conversationId: 'c1', at: '2026-10-17T07:00:00Z', kind: 'RECEIPT', text: id, targets: {}, notReady: false, list: null, draft: null, report: null,
      receipt: { operation, outcome: 'DONE', detail: null, target: work === null ? null : { ...target, kind: 'WORK', id: work }, page: null, turnId: null, fix: null, words: null },
    });
    expect([...createdDrafts([receipt('c1', 'CREATE_EPIC', 'w1'), receipt('c2', 'CREATE_WORK_ITEM', 'w2'), receipt('c3', 'CREATE_EPIC', null)])]).toEqual(['w1']);
  });
});

describe('answeredOffers', () => {
  it('names each offered rule, preference, Slack message and comment a receipt answered, saved or not', () => {
    const item = (id: string, kind: AssistantItemDto['kind'], key: string | null): AssistantItemDto => ({
      id, conversationId: 'c1', at: '2026-11-06T07:00:00Z', kind, text: id, targets: {}, notReady: false, list: null, draft: null, report: null, key,
      receipt: kind === 'RECEIPT' ? { operation: 'SAVE_RULE', outcome: 'DONE', detail: null, target: null, page: 'settings/rules', turnId: null, fix: null, words: null } : null,
    });
    expect([...answeredOffers([item('o1', 'RULE', null), item('r1', 'RECEIPT', 'rule-offer:o1'), item('u1', 'USER', 'rule-offer:o2'), item('r2', 'RECEIPT', 'other'),
      item('p1', 'PREFERENCE', null), item('r3', 'RECEIPT', 'preference-offer:p1'), item('s1', 'SLACK', null), item('r4', 'RECEIPT', 'slack-offer:s1'),
      item('m1', 'COMMENT', null), item('r5', 'RECEIPT', 'comment-offer:m1')])])
      .toEqual(['o1', 'p1', 's1', 'm1']);
  });
});

describe('task pills', () => {
  const notice = (id: string, kind: AppNotice['kind'], taskId: string, minute: number): AppNotice => ({
    delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
    id, kind, taskId, workspaceId: 'ws', turnId: null, reviewId: null, title: id, pullRequest: null, pullRequestTitle: null, changes: null,
    message: '', repository: 'owner/repository', laneId: 'claude', occurredAt: `2026-10-17T09:${String(minute).padStart(2, '0')}:00Z`,
  });
  const task = (id: string, status: RunningTask['status']): RunningTask => ({
    id, workspaceId: 'ws', title: id, repository: 'owner/repository', kind: 'TASK', targetId: id, status, startedAt: '2026-10-17T09:00:00Z',
    expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
  });

  it('shows work and what waits on the user, and an ended task only while its report is unread', () => {
    const pills = taskPills([task('t1', 'RUNNING'), task('t2', 'RUNNING'), task('t3', 'WAITING'), task('t4', 'COMPLETED'), task('t5', 'COMPLETED'), task('t6', 'FAILED')],
      [notice('approval:a', 'APPROVAL', 't2', 10), notice('finished:old', 'TURN_FINISHED', 't2', 5), notice('finished:t4', 'TURN_FINISHED', 't4', 20),
        notice('failed:t6', 'FAILURE', 't6', 30)]);
    expect(pills.map(pill => [pill.task.id, pill.state, pill.notice?.id ?? null])).toEqual([
      ['t1', 'working', null], ['t2', 'waiting', 'approval:a'], ['t3', 'waiting', null], ['t4', 'done', 'finished:t4'], ['t6', 'failed', 'failed:t6'],
    ]);
  });
});

describe('the bar\'s choices', () => {
  it('answers a question, goes on with the task on its page, and starts a task otherwise, the guess first', () => {
    expect(intentChoices('why does Home load slowly?', null)).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('How are old snapshots expired', 'pr:owner/repository#12')).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('make Home read its cards together', null)).toEqual(['TASK', 'ANSWER']);
    expect(intentChoices('cover the empty case too', 'task:t1')).toEqual(['THIS_TASK', 'TASK', 'ANSWER']);
    expect(intentChoices('did the tests pass?', 'task:t1')).toEqual(['ANSWER', 'THIS_TASK', 'TASK']);
    // A word that only starts like a question word is not one.
    expect(intentChoices('whatever works, ship it', null)).toEqual(['TASK', 'ANSWER']);
  });

  it('answers a meeting lookup even without a question mark, including on a task page', () => {
    expect(intentChoices('Do I have meeting today', null)).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('Any meetings today', 'task:t1')).toEqual(['ANSWER', 'THIS_TASK', 'TASK']);
    expect(intentChoices('Show me my next meeting', null)).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('Check my calendar', null)).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('Please check if I have any meetings today', null)).toEqual(['ANSWER', 'TASK']);
    expect(intentChoices('Fix the meeting scheduler', null)).toEqual(['TASK', 'ANSWER']);
  });

  it('matches past conversations by the start of a title word, skipping short and common words', () => {
    const summary = (id: string, title: string) => ({ id, title, updatedAt: '2026-12-11T09:00:00Z', running: false });
    const all = [summary('c1', 'Home page loads slowly'), summary('c2', 'Upload retries on client errors'), summary('c3', 'What does the cache keep?')];
    expect(matchingConversations('the home cards are slow', all).map(each => each.id)).toEqual(['c1']);
    expect(matchingConversations('why does it load', all).map(each => each.id)).toEqual(['c1']);
    expect(matchingConversations('retries', all).map(each => each.id)).toEqual(['c2']);
    expect(matchingConversations('is it ok', all)).toEqual([]);
  });
});

describe('conversation routes', () => {
  it('opens a conversation, the list, or nothing of the Assistant\'s', () => {
    expect(conversationRoute('c1')).toBe('#/assistant/c1');
    expect(conversationFromRoute(conversationRoute('a b'))).toBe('a b');
    expect(conversationFromRoute(CONVERSATIONS_ROUTE)).toBeNull();
    expect(conversationFromRoute('#/assistant/c1/more')).toBeUndefined();
    expect(conversationFromRoute('#/home')).toBeUndefined();
  });
});

describe('receiptPlace', () => {
  const receipt = (page: string | null, opened: AgendaTargetDto | null): AssistantReceiptDto => ({
    operation: 'OPEN', outcome: 'DONE', detail: null, target: opened, page, turnId: null, fix: null, words: null,
  });

  it('opens a calendar summary, then an app page, then the item it acted on', () => {
    expect(receiptPlace(receipt('calendar/summary/week/2026-12-07', target))).toEqual({ summary: ['week', '2026-12-07'] });
    expect(receiptPlace(receipt('settings/models', target))).toEqual({ hash: settingsRoute('models') });
    expect(receiptPlace(receipt(null, target))).toEqual({ target });
    expect(receiptPlace(receipt('nowhere', null))).toBeNull();
  });
});
