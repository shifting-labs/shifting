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
import { renderToStaticMarkup } from 'react-dom/server';
import { Check } from 'lucide-react';
import { describe, expect, it } from 'vitest';
import { Choices, HoldStatus } from '../assistant/Cards';
import type { WaitingCard } from '../assistant/model';
import type { ResultDigest } from '../assistant/results';
import type { AppNotice } from '../notices/contracts';
import { CommitsAndChecks, Delivered, MergeFacts, MoveUp, waitLeft } from './HomeCard';
import MyWorkCard from './MyWorkCard';
import { preparedStep } from './ownSteps';
import { handoffChip } from './SlackHandoffTalk';
import { BACK_MS, HOLD_MS, HoldContext, LINGER_MS, holdState, shownHolds, undoSeconds, type Held } from './hold';
import type { AgendaItemDto, AgentRuleRunDto, AssistantFinishedDto, EventReadDto, SlackCardDto, SlackHandoffDto, WaitingDto } from '../types';
import { finishedHistory, minutesText } from '../assistant/AssistantRows';
import { ruleRunHistory } from '../assistant/ResultCards';
import { pickHistory } from './PickParts';
import { areaFolder } from './today';
import { INITIAL_WINDOW, deadlineNext, decideGroup, decideQueue, holdChoices, isFyi, nextWindow, passedAfter, passedBefore, pinnedHead, queueHistory, shownTab, steppedQueue, targetKey,
  liveCard, sourcesOf, todayHead, todayProgress, upFrontQueue, updateKey, type WindowState } from './UpFront';
import { receiptEvent, taskContext, timelineRows } from './DecisionTimeline';
import { taskActivity, taskLog } from './taskActivity';
import { workKey } from './decisionWork';
import type { AttentionItem } from './attention';

const notice = (id: string, fields: Partial<AppNotice> = {}): AppNotice => ({
  delivery: 'INTERRUPT', deliveryReason: 'Waits on you.', report: null, id, kind: 'QUESTION', taskId: `task-${id}`, workspaceId: 'ws', turnId: 'turn',
  reviewId: null, title: 'Cache table statistics', pullRequest: null, pullRequestTitle: null, changes: null, message: 'Which tables?', repository: 'owner/repo',
  laneId: 'claude', occurredAt: '2026-11-24T08:00:00Z', ...fields,
});

const decision = (id: string, at: number, fields: Partial<AppNotice> = {}): WaitingCard => ({ key: id, group: 'decision', at, notice: notice(id, fields) });
const result = (id: string, at: number, lane: 'decide' | 'next' | 'fyi' | 'done', fields: Partial<AppNotice> = {}): WaitingCard =>
  ({ key: id, group: 'finished', at, lane, notice: notice(id, { kind: 'TURN_FINISHED', ...fields }) });

describe('Decide queue', () => {
  it('asks questions first, the soonest deadline first, then results to decide, next steps and news', () => {
    const cards: WaitingCard[] = [
      result('fyi', 1, 'fyi'),
      result('merge', 2, 'next'),
      result('findings', 3, 'decide', { reviewId: 'r1' }),
      decision('later', 4, { expiresAt: '2026-11-24T09:30:00Z' }),
      decision('sooner', 5, { expiresAt: '2026-11-24T09:00:00Z' }),
      result('stale-review', 6, 'next', { reviewId: 'r2' }),
    ];
    expect(decideQueue(cards).map(card => card.key)).toEqual(['sooner', 'later', 'findings', 'stale-review', 'merge', 'fyi']);
  });

  it('leaves done work and running tasks out', () => {
    expect(decideGroup(result('merged', 1, 'done'))).toBeNull();
    expect(decideGroup({ key: 'running:t', group: 'running', at: 1, task: {} as never })).toBeNull();
    expect(decideQueue([result('merged', 1, 'done')])).toEqual([]);
  });
});

const ask = (number: number, group: WaitingDto['group'], action: AgendaItemDto['action'], at: string | null, status: AgendaItemDto['status'] = 'open'): WaitingDto => ({
  group, checks: 'failing', fixable: false, chore: group === 'work' && action !== 'reply', item: {
    ref: `pr:owner/repo#${number}`, reason: group === 'people' ? 'asked' : 'unfinished', action, title: `Change ${number}`, why: 'riley asked for your review', at,
    workspaceId: 'ws', target: { kind: 'PULL', workspaceId: 'ws', repo: 'owner/repo', number, id: null, connectionId: null, cloudId: null }, where: null, area: null,
    size: 'S', upNextOf: null, explore: null, status, byYou: false, doneText: null, doneAt: null, finish: null,
  },
});

describe('Decide and Updates', () => {
  it('call one issue, ticket or pull request by the same key, and a task by none', () => {
    const target = { workspaceId: 'ws1', repo: null, number: null, id: null, connectionId: null, cloudId: null };
    expect(targetKey({ ...target, kind: 'ISSUE', repo: 'Owner/Repo', number: 77 })).toBe(updateKey({ type: 'issue', repo: 'owner/repo', number: 77 } as AttentionItem));
    expect(targetKey({ ...target, kind: 'JIRA', id: '10042', cloudId: 'cloud', connectionId: 'c1' }))
      .toBe(updateKey({ type: 'issue', repo: '', number: 0, jira: { cloudId: 'cloud', id: '10042' } } as AttentionItem));
    expect(updateKey({ type: 'task', repo: 'owner/repo', number: 0 } as AttentionItem)).toBeNull();
    expect(targetKey({ ...target, kind: 'WORK', id: 'w22' })).toBeNull();
  });
});

describe('The whole queue', () => {
  const keys = (cards: ReturnType<typeof upFrontQueue>) => cards.map(card => card.key);

  it('puts people first, then the agents, then the user\'s own pull requests, then FYI lines, each the longest waiting first', () => {
    const waiting = [
      ask(12, 'work', 'merge', '2026-11-24T07:00:00Z'),
      ask(34, 'people', 'review', '2026-11-24T09:00:00Z'),
      ask(35, 'people', 're_review', '2026-11-23T09:00:00Z'),
      ask(9, 'people', 'reply', '2026-11-24T06:00:00Z', 'fyi'),
    ];
    const queue = upFrontQueue([result('fyi', 1, 'fyi'), decision('question', 2)], waiting, () => false);
    expect(keys(queue)).toEqual(['wait:pr:owner/repo#35', 'wait:pr:owner/repo#34', 'question', 'wait:pr:owner/repo#12', 'fyi', 'wait:pr:owner/repo#9']);
    expect(queue.filter(card => !isFyi(card)).length).toBe(4);
  });

  it('queues Slack conversations with people\'s asks, the longest waiting first', () => {
    const slack = (key: string, sentAt: string): SlackCardDto => ({ key, serverId: 'slack-1', channelId: 'C0REL', channelName: '#release', threadTs: '1796720000.000100', kind: 'MENTION', yours: false,
      group: null, handoff: null, posts: [{ ts: '1796720000.000100', authorId: 'U0PRIYA', authorName: 'Priya Shah', text: 'can you check?', permalink: 'https://example.slack.com/p',
        sentAt }] });
    const waiting = [ask(34, 'people', 'review', '2026-11-24T09:00:00Z'), ask(12, 'work', 'merge', '2026-11-24T07:00:00Z')];
    const queue = upFrontQueue([decision('question', 2)], waiting, () => false, null,
      [slack('slack:C0REL:2', '2026-11-24T10:00:00Z'), slack('slack:C0REL:1', '2026-11-24T08:00:00Z')]);
    expect(keys(queue)).toEqual(['slack:C0REL:1', 'wait:pr:owner/repo#34', 'slack:C0REL:2', 'question', 'wait:pr:owner/repo#12']);
    expect(queue.filter(card => !isFyi(card)).length).toBe(5);
  });

  it('brings a Slack card back to the front once its hand-off needs the user or answered', () => {
    const slack = (key: string, status: SlackHandoffDto['status'] | null): SlackCardDto => ({ key, serverId: 'slack-1', channelId: 'C0REL', channelName: '#release', threadTs: '1796720000.000100',
      kind: 'MENTION', yours: false, group: null, posts: [{ ts: '1796720000.000100', authorId: 'U0PRIYA', authorName: 'Priya Shah', text: 'can you check?',
        permalink: 'https://example.slack.com/p', sentAt: '2026-11-24T08:00:00Z' }],
      handoff: status === null ? null : { taskId: 't1', workspaceId: 'ws1', title: 'Hive 403 setting', agent: 'Claude Code', turnId: null, model: null, repository: 'acme/engine',
        branch: null, status, steps: [{ text: 'Reproduce it — fails', state: 'COMPLETED' }, { text: 'Time it', state: 'IN_PROGRESS' }], approvalId: null, answer: null,
        reason: null, questions: ['Is it a bug?'], plan: 'Reproduce it', letThemKnow: null, at: '2026-11-24T09:00:00Z', endedAt: null, replied: false, ticket: null } });
    const queue = upFrontQueue([decision('question', 2)], [], () => false, null, [slack('slack:C0REL:1', null), slack('slack:C0REL:2', 'ANSWERED')]);
    expect(keys(queue)).toEqual(['slack:C0REL:2', 'slack:C0REL:1', 'question']);
    const running = slack('slack:C0REL:3', 'RUNNING').handoff;
    expect(running === null ? '' : handoffChip(running, Date.parse('2026-11-24T09:06:00Z'))).toBe('Hive 403 setting · 1 of 2 · 6m');
  });

  it('queues a close the user asked to decide after people and agents, and never as news', () => {
    const close = { id: 'work-1', workspaceId: 'ws1', isEpic: false, title: 'Timestamp filter fails', kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY',
      state: 'DONE', revision: 3, links: [], contextLinks: [], history: [], createdAt: '2026-12-10T08:00:00Z', updatedAt: '2026-12-10T09:00:00Z', priority: 'NORMAL',
      blockedBy: [], closing: { rule: { mode: 'ASK', status: null, comment: true, includeUnmerged: false }, source: 'DEMO-412', stage: 'READY', detail: 'All linked work is done.', dismissed: false } } as const;
    const queue = upFrontQueue([decision('question', 2), result('fyi', 1, 'fyi')], [], () => false, null, [], [{ ...close, links: [], contextLinks: [], history: [], blockedBy: [] }]);
    expect(keys(queue)).toEqual(['question', 'close:work-1', 'fyi']);
    expect(queue.filter(card => !isFyi(card))).toHaveLength(2);
  });

  it('keeps a PR ask with the agent and leaves out a review while its agent works on it', () => {
    const waiting = [ask(34, 'people', 'review', null), ask(35, 'people', 'review', null)];
    const queue = upFrontQueue([decision('findings', 1, { pullRequest: 'Owner/Repo#34' })], waiting, target => target.number === 35);
    expect(keys(queue)).toEqual(['findings']);
    expect(keys(sourcesOf(queue[0]))).toEqual(['wait:pr:owner/repo#34', 'findings']);
    // Words sent from a card wait there for their answer, even once an agent works on it or its card speaks for it.
    expect(keys(upFrontQueue([decision('findings', 1, { pullRequest: 'Owner/Repo#34' })], waiting, target => target.number === 35, 'wait:pr:owner/repo#35')))
      .toEqual(['wait:pr:owner/repo#35', 'findings']);
  });

  it('keeps one place per PR through a new task, a reply, an alert, and an answer', () => {
    const pullRequest = 'Owner/Repo#34';
    const cards = [
      decision('a', 1, { taskId: 'dev' }),
      decision('b', 2, { taskId: 'dev', pullRequest, expiresAt: '2026-11-24T10:00:00Z' }),
      result('review', 3, 'fyi', { reviewId: 'review', pullRequest }),
      decision('other', 4, { workspaceId: 'different', pullRequest }),
    ];
    const queue = upFrontQueue(cards, [ask(34, 'people', 'reply', null)], () => true);
    expect(keys(queue)).toEqual(['b', 'other']);
    const [work] = queue;
    expect(keys(sourcesOf(work))).toEqual(['wait:pr:owner/repo#34', 'b', 'a', 'review']);
    expect(workKey(work)).toBe('pr:ws:owner/repo#34');
    const [review] = pinnedHead(queue, 'review');
    expect(review.key).toBe('review');
    expect(isFyi(review)).toBe(false);
    expect(keys(pinnedHead(queue, 'a'))).toEqual(['a', 'other']);
    const [remaining] = liveCard(work, new Set(['a']), source => source.key === 'b');
    expect(keys(sourcesOf(remaining))).toEqual(['wait:pr:owner/repo#34', 'review']);
    expect(keys(steppedQueue([remaining, queue[1]], [workKey(work)]))).toEqual(['other', 'wait:pr:owner/repo#34']);
  });

  it('snoozes a failed review with its original ask but keeps later pushes and unrelated requests', () => {
    const pullRequest = 'owner/repo#34';
    const review = result('failed', Date.parse('2026-11-24T10:00:00Z'), 'decide', { pullRequest, kind: 'FAILURE', reviewId: 'review' });
    const held = (at: string) => liveCard(upFrontQueue([review], [ask(34, 'people', 're_review', at)], () => false)[0], new Set(['failed']), () => false);
    expect(held('2026-11-24T09:00:00Z')).toEqual([]);
    expect(keys(held('2026-11-24T11:00:00Z'))).toEqual(['wait:pr:owner/repo#34']);
    const [work] = upFrontQueue([decision('q', 1, { pullRequest })], [ask(34, 'people', 'review', null)], () => false);
    expect(keys(liveCard(work, new Set(['q']), () => false))).toEqual(['wait:pr:owner/repo#34']);
  });

  it('keeps questions on a standalone task together and separates reminders and unrelated work', () => {
    const queue = upFrontQueue([decision('q', 1, { taskId: 'same' }), decision('q2', 2, { taskId: 'same' }),
      decision('bell', 3, { taskId: 'same', kind: 'REMINDER' }), decision('next', 4, { taskId: 'same', kind: 'NEXT_WORK' })], [], () => false);
    expect(keys(queue)).toEqual(['q', 'bell', 'next']);
    expect(keys(sourcesOf(queue[0]))).toEqual(['q', 'q2']);
    expect(workKey(queue[0])).toBe('task:same');
  });

  it('joins a task ask to its assigned PR and keeps another workspace separate', () => {
    const request = ask(34, 'people', 'reply', null);
    const task = { ...request, item: { ...request.item, ref: 'task:dev', target: { ...request.item.target, kind: 'TASK' as const, id: 'dev', repo: null, number: null } } };
    const queue = upFrontQueue([decision('first', 1, { taskId: 'dev', pullRequest: 'Owner/Repo#34' }),
      decision('second', 2, { workspaceId: 'another', taskId: 'other', pullRequest: 'owner/repo#34' })], [request, task], () => false);
    expect(queue).toHaveLength(2);
    expect(keys(sourcesOf(queue[0]))).toEqual(['wait:pr:owner/repo#34', 'wait:task:dev', 'first']);
  });

  it('shows a single agent reply when the thread has the same turn, without dropping a repeat later', () => {
    const turn = { id: 'finished:one', at: '2026-11-24T10:00:00Z', label: 'Dev agent', text: 'Fixed.' };
    const copy = { ...turn, id: 'talk:one', label: 'Dev agent · Private reply' };
    const next = { ...copy, id: 'talk:two', at: '2026-11-24T11:00:00Z' };
    expect(timelineRows([copy, next, turn, { ...turn, id: 'report:one' }])).toEqual([next, turn]);
  });

  it('shows plans, progress and command results without repeating the answer or exposing tool output', () => {
    const event = (sequence: number) => ({
      schemaVersion: 2 as const, eventId: String(sequence), sequence, taskId: 'task', turnId: 'turn', occurredAt: '2026-11-24T10:00:00Z',
      source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: String(sequence), providerEventId: null },
    });
    const rows = taskActivity([
      { ...event(1), type: 'plan_updated', payload: { items: [{ state: 'COMPLETED', text: 'Check callers' }] } },
      { ...event(2), type: 'assistant_message', payload: { phase: 'FINAL', messageKind: 'COMMENTARY', text: 'Two clients need the old name.' } },
      { ...event(3), type: 'assistant_message', payload: { phase: 'FINAL', messageKind: 'REASONING_SUMMARY', text: 'Internal' } },
      { ...event(4), type: 'command', payload: { state: 'COMPLETED', argv: ['npm', 'test'], output: 'Verbose output', exitCode: 0, truncated: false,
        cwd: null, durationMs: 20, actions: [], description: null } },
      { ...event(5), type: 'assistant_message', payload: { phase: 'FINAL', messageKind: 'ANSWER', text: 'Already in the task timeline.' } },
    ]);
    expect(rows.map(row => row.text)).toEqual(['1. Check callers', 'Two clients need the old name.', 'npm test · exit 0']);
  });

  it('lists the task log line by line for a question, naming reads, searches and failed commands', () => {
    const event = (sequence: number, type: string, payload: unknown) => ({ type, payload,
      schemaVersion: 2 as const, eventId: String(sequence), sequence, taskId: 'task', turnId: 'turn', occurredAt: '2026-11-24T10:00:00Z',
      source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: String(sequence), providerEventId: null },
    }) as Parameters<typeof taskLog>[0][number];
    const command = (argv: string[], exitCode: number, actions: unknown[]) =>
      ({ state: 'COMPLETED', argv, output: '', exitCode, truncated: false, cwd: null, durationMs: 5, actions, description: null });
    const lines = taskLog([
      event(1, 'assistant_message', { phase: 'FINAL', messageKind: 'COMMENTARY', text: 'Checking the cache key.' }),
      event(2, 'command', command(['cat', 'src/key.ts'], 0, [{ kind: 'READ', name: 'key.ts', path: 'src/key.ts', query: null }])),
      event(3, 'command', command(['rg', 'lockfileHash'], 1, [{ kind: 'SEARCH', name: null, path: null, query: 'lockfileHash' }])),
      event(4, 'command', command(['npm', 'test'], 1, [])),
    ]);
    expect(lines.map(({ kind, text, status, result }) => [kind, text, status, result])).toEqual([
      ['message', 'Checking the cache key.', undefined, undefined],
      ['read', 'src/key.ts', undefined, undefined],
      ['search', '“lockfileHash”', 'failed', 'exit 1'],
      ['command', 'npm test', 'failed', 'exit 1'],
    ]);
  });

  it('previews the original and follow-up messages and the decision for the selected task only', () => {
    const [card] = upFrontQueue([decision('current', 1, { pullRequest: 'owner/repo#42' })], [], () => false);
    const { event } = card;
    if (!event) throw new Error('Missing current event');
    const rows = [
      { ...event, taskId: 'other', id: 'resolved:other', text: 'Different task' },
      { ...event, id: 'request:second:1', text: 'Check the rollout too.' },
      { ...event, id: 'resolved:command', label: 'Allowed once', text: 'npm test' },
      { ...event, id: 'finished:second', text: 'Two clients still use it.' },
      { ...event, id: 'finished:first', text: 'The new name works.' },
      { ...event, id: 'resolved:answer', label: 'You answered', text: 'Keep the alias? Yes' },
      { ...event, id: 'request:first:1', text: 'Rename the setting.' },
    ];
    expect(taskContext(rows, event, []).map(row => row.text)).toEqual(['Rename the setting.', 'Check the rollout too.', 'Keep the alias? Yes', 'Two clients still use it.']);
    expect(taskContext(rows, event, ['Rename the setting.', 'Two clients still use it.']).map(row => row.id))
      .toEqual(['request:second:1', 'resolved:answer', 'finished:first']);
  });

  it('records one answer after Undo expires, and keeps later asks on the same PR distinct', () => {
    const askAt = (time: string) => {
      const { event } = upFrontQueue([], [ask(34, 'people', 'reply', time)], () => false)[0];
      if (event === undefined) throw new Error('Missing PR request');
      return event;
    };
    const event = askAt('2026-11-24T10:00:00Z');
    const next = askAt('2026-11-24T11:00:00Z');
    const held: Held = { key: 'question:1', at: Date.parse(event.at), doneAt: null, phase: 'held', event, error: null, open: false,
      pending: 'Sending', done: 'Sent', verdict: 'Which one?', by: 'Dev agent', itemKey: 'repo#34', options: ['One', 'Two'], chosen: 1, icon: Check };
    expect(receiptEvent(held)).toEqual([]);
    const [receipt] = receiptEvent({ ...held, phase: 'done', doneAt: held.at + 5000 });
    expect(receipt.text).toBe('Two');
    const [taskAnswer] = receiptEvent({ ...held, event: { ...event, id: 'question:turn' }, phase: 'done', doneAt: held.at + 5000 });
    expect(taskAnswer.text).toBe('Which one? Two');
    expect(timelineRows([event, receipt, next, event])).toEqual([next, receipt, event]);
    const [failure] = receiptEvent({ ...held, phase: 'failed', error: 'Offline', doneAt: held.at + 5000 });
    expect(failure.text).toContain('Offline');
    expect(failure.label).toBe('Action failed');
  });

  it('leaves a review new commits outdated on someone else\'s pull request to the agenda\'s ask', () => {
    const outdated = (mine: boolean): WaitingCard => ({ key: 'review', group: 'finished', at: 1, lane: 'next',
      notice: notice('review', { kind: 'TURN_FINISHED', reviewId: 'r1', pullRequest: 'Owner/Repo#34' }),
      digest: { review: { reviewedHead: 'a1', currentHead: 'b2', fixTask: null }, pull: { mine } } as ResultDigest });
    const waiting = [ask(34, 'people', 're_review', null)];
    expect(keys(upFrontQueue([outdated(false)], waiting, () => false))).toEqual(['wait:pr:owner/repo#34']);
    // Gone from the agenda, by Later or Dismiss, it does not come back as the review's card.
    expect(keys(upFrontQueue([outdated(false)], [], () => false))).toEqual([]);
    // On the user's own pull request, nobody else asks for it.
    expect(keys(upFrontQueue([outdated(true)], waiting, () => false))).toEqual(['review']);
  });

  it('keeps the card on screen first while new items arrive', () => {
    const before = upFrontQueue([decision('question', 2)], [], () => false);
    const after = upFrontQueue([decision('question', 2)], [ask(34, 'people', 'review', null)], () => false);
    expect(keys(after)[0]).toBe('wait:pr:owner/repo#34');
    expect(keys(pinnedHead(after, before[0].key))).toEqual(['question', 'wait:pr:owner/repo#34']);
    // Once the shown card leaves, the queue's own order leads again.
    expect(keys(pinnedHead(after, 'gone'))).toEqual(keys(after));
  });

  it('moves a card the user stepped past behind the rest, and starts over once every card was passed', () => {
    const queue = upFrontQueue([decision('first', 1), decision('second', 2), decision('third', 3)], [], () => false);
    expect(keys(steppedQueue(queue, []))).toEqual(['first', 'second', 'third']);
    expect(keys(steppedQueue(queue, ['first']))).toEqual(['second', 'third', 'first']);
    expect(keys(steppedQueue(queue, ['first', 'second']))).toEqual(['third', 'first', 'second']);
    // A passed card that left the queue changes nothing; passing them all is the queue's own order again.
    expect(keys(steppedQueue(queue, ['gone', 'second']))).toEqual(['first', 'third', 'second']);
    expect(keys(steppedQueue(queue, ['first', 'second', 'third']))).toEqual(['first', 'second', 'third']);
    // Stepping keeps count of what was passed, and past the last card it forgets them all so the next round steps too.
    expect(passedAfter(queue, [], 'first')).toEqual(['first']);
    expect(passedAfter(queue, ['first', 'gone'], 'second')).toEqual(['first', 'gone', 'second']);
    expect(passedAfter(queue, ['first', 'second'], 'third')).toEqual([]);
  });

  it('puts the nearest deadline next, never over the card on screen, and not once it was passed', () => {
    const timed = (id: string, at: number, expiresAt: string): WaitingCard => ({ ...decision(id, at), notice: notice(id, { expiresAt }) }) as WaitingCard;
    const [plain, other] = [decision('plain', 1), decision('other', 2)];
    const [late, soon] = [timed('late', 3, '2026-11-24T10:30:00Z'), timed('soon', 4, '2026-11-24T10:05:00Z')];
    expect(keys(deadlineNext([plain, other, late, soon], []))).toEqual(['plain', 'soon', 'other', 'late']);
    expect(keys(deadlineNext([soon, other, late], []))).toEqual(['soon', 'late', 'other']);
    // Stepping reaches every card: both deadlines, then the rest.
    expect(keys(deadlineNext([late, other, plain, soon], ['plain', 'soon']))).toEqual(['late', 'other', 'plain', 'soon']);
    expect(keys(deadlineNext([plain, other], []))).toEqual(['plain', 'other']);
    expect(deadlineNext([], [])).toEqual([]);
  });

  it('steps back to the last card passed, and from the first card to the last', () => {
    const queue = upFrontQueue([decision('first', 1), decision('second', 2), decision('third', 3)], [], () => false);
    expect(passedBefore(queue, ['first', 'second'])).toEqual({ head: 'second', passed: ['first'] });
    // A passed card that left the queue cannot come back.
    expect(passedBefore(queue, ['first', 'gone'])).toEqual({ head: 'first', passed: [] });
    expect(passedBefore(queue, [])).toEqual({ head: 'third', passed: ['first', 'second'] });
    expect(passedBefore(queue.slice(0, 1), [])).toBeNull();
    expect(passedBefore([], [])).toBeNull();
  });
});

describe('Today’s card', () => {
  const picks = [34, 35, 36].map(number => ask(number, 'people', 'review', null).item);
  const head = (...args: Parameters<typeof todayHead>) => todayHead(...args)?.target.number;
  const none = () => false;

  it('steps a pick under way behind the next one, and leads with it again once its work ends', () => {
    expect(head(picks, none, null, item => item.target.number === 34)).toBe(35);
    expect(head(picks, none, null, none)).toBe(34);
    // With every pick under way, the first still shows.
    expect(head(picks, none, null, () => true)).toBe(34);
  });

  it('counts every answered pick and every one under way as handled', () => {
    const day = [
      { ...picks[0], status: 'done' as const },
      { ...picks[1], status: 'tomorrow' as const },
      { ...picks[2], status: 'less' as const },
      ...[37, 38, 39].map(number => ask(number, 'people', 'review', null).item),
    ];
    const progress = todayProgress(day, key => key === 'pick:pr:owner/repo#38', item => item.target.number === 37);
    expect(progress.open.map(item => item.target.number)).toEqual([37, 39]);
    expect(progress.handled).toBe(5);
    expect(progress.running).toBe(1);
  });

  it('keeps a held pick, then the one the user chose, ahead of one under way', () => {
    expect(head(picks, item => item.target.number === 36, 'pr:owner/repo#35', () => true)).toBe(36);
    expect(head(picks, none, 'pr:owner/repo#34', item => item.target.number === 34)).toBe(34);
  });
});

describe('Holding an item', () => {
  it('offers the next push for a linked PR, the checks while they do not pass, and the end of the event under way', () => {
    const now = new Date(2026, 10, 24, 10, 15).getTime();
    const calendar = { state: 'used' as const, busyHours: 1, allDay: false, busy: [{ from: '10:00', to: '10:45' }], free: [] };
    const choices = holdChoices(true, 'failing', calendar, now);
    expect(choices.map(choice => choice.id)).toEqual(['tomorrow', 'push', 'checks', 'time']);
    const later = choices.find(choice => choice.id === 'time');
    expect(later?.label).toBe('After 10:45');
    expect(later?.time).toBe(new Date(2026, 10, 24, 10, 45).toISOString());
    expect(holdChoices(true, 'passing', null, now).map(choice => choice.id)).toEqual(['tomorrow', 'push']);
    expect(holdChoices(false, null, null, now).map(choice => choice.id)).toEqual(['tomorrow']);
  });
});

describe('A new decision while Today is open', () => {
  const onToday: WindowState = { ...INITIAL_WINDOW, tab: 'today' };

  it('waits ten seconds on Today instead of switching, then Decide shows', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    expect(counting.back).toEqual({ at: 1_000, paused: false });
    expect(shownTab(counting, 1)).toBe('today');
    expect(nextWindow(counting, 1, 1, false, 1_000 + BACK_MS - 1)).toBe(counting);
    const after = nextWindow(counting, 1, 1, false, 1_000 + BACK_MS);
    expect(after.back).toBeNull();
    expect(shownTab(after, 1)).toBe('decide');
  });

  it('pauses while the user asks about a pick and starts over once they leave it', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    const paused = nextWindow(counting, 1, 1, true, 5_000);
    expect(paused.back).toEqual({ at: 1_000, paused: true });
    // Asking keeps it paused well past the countdown.
    expect(nextWindow(paused, 1, 1, true, 60_000)).toBe(paused);
    const restarted = nextWindow(paused, 1, 1, false, 60_000);
    expect(restarted.back).toEqual({ at: 60_000, paused: false });
    expect(shownTab(restarted, 1)).toBe('today');
  });

  it('stops counting when the decision goes away, and does not start on Decide or with decisions already waiting', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    expect(nextWindow(counting, 1, 0, false, 2_000).back).toBeNull();
    expect(nextWindow({ ...INITIAL_WINDOW, tab: 'decide' }, 0, 1, false, 1_000).back).toBeNull();
    // Shown by default because one already waits: the next one simply joins Decide's queue.
    expect(nextWindow(INITIAL_WINDOW, 1, 2, false, 1_000).back).toBeNull();
  });

  it('marks Decide while new decisions arrive unseen on Today', () => {
    const seen = nextWindow(INITIAL_WINDOW, 2, 2, false, 1_000);
    expect(seen.seen).toBe(2);
    const today = nextWindow({ ...seen, tab: 'today' }, 2, 3, false, 2_000);
    expect(today.seen).toBe(2);
    expect(shownTab(today, 3)).toBe('today');
  });
});

const held = (fields: Partial<Held> = {}): Held => ({
  key: 'card', pending: 'Approving', done: 'Approved', icon: Check, verdict: 'Run the migration on staging?', itemKey: 'repo#12', by: 'Claude', at: 10_000,
  phase: 'held', doneAt: null, error: null, open: false, ...fields,
});

describe('Hold and linger', () => {
  it('distinguishes an undoable merge, a pending request, acceptance and failure in My work', () => {
    const entry = ask(12, 'work', 'merge', null);
    const words = preparedStep(entry, 'repo#12', () => {})?.words;
    const render = (phase: Held['phase'], error: string | null = null) => renderToStaticMarkup(
      <MyWorkCard work={[]} steps={[entry]} holds={[held({ key: `wait:${entry.item.ref}`, phase, error, ...words })]}
        reload={() => {}} onRun={() => {}} onUndo={() => {}} onOpen={() => {}} onAll={() => {}} />,
    );
    expect(render('held')).toContain('>Undo</button>');
    const running = render('running');
    expect(running).toContain('aria-busy="true"');
    expect(running).toContain('Merging…');
    expect(running).not.toContain('Merged');
    expect(render('done')).toContain('>Merge requested</button>');
    const failed = render('failed', 'New commits need review');
    expect(failed).toContain('role="alert">New commits need review');
    expect(failed).toContain('>Merge</button>');
    expect(failed).not.toContain('Merged');
  });

  it('counts Undo down from five seconds while held', () => {
    expect(undoSeconds(held(), 10_000)).toBe(5);
    expect(undoSeconds(held(), 10_000 + 4_100)).toBe(1);
    expect(undoSeconds(held(), 10_000 + HOLD_MS + 500)).toBe(1);
  });

  it('lingers in the past tense, then is gone; an open row stays until folded', () => {
    const ran = held({ phase: 'done', doneAt: 20_000 });
    expect(holdState(held(), 12_000)).toBe('held');
    expect(holdState(ran, 20_000 + LINGER_MS)).toBe('lingering');
    expect(holdState(ran, 20_000 + LINGER_MS + 1)).toBe('gone');
    expect(holdState({ ...ran, open: true }, 20_000 + 10 * LINGER_MS)).toBe('lingering');
  });

  it('keeps every running or completed action in order until each row expires', () => {
    const old = held({ key: 'old', at: 1_000, phase: 'done', doneAt: 6_000 });
    const fresh = held({ key: 'fresh', at: 8_000 });
    const running = held({ key: 'running', at: 2_000, phase: 'running' });
    const later = held({ key: 'later', at: 3_000, phase: 'done', doneAt: 8_500 });
    expect(shownHolds([old, fresh, running, later], 9_000)).toEqual([old, running, later]);
    expect(shownHolds([old, later], 6_000 + LINGER_MS + 1)).toEqual([later]);
    expect(shownHolds([old, later], 8_500 + LINGER_MS + 1)).toEqual([]);
    expect(LINGER_MS).toBe(10_000);
  });

  it('says inside the card what it is about to do, the seconds left, and Undo, over a draining line', () => {
    const html = renderToStaticMarkup(<HoldStatus label="Sending: Only the recent tables" left={3} onUndo={() => {}} />);
    expect(html).toContain('role="status"');
    expect(html).toContain('title="Sending: Only the recent tables">Sending: Only the recent tables<');
    expect(html).toMatch(/Shifting acts in (<!-- -->)?3(<!-- -->)?s/);
    expect(html).toContain('title="Cancel it before Shifting acts"');
    expect(html).toMatch(/Undo (<!-- -->)?3(<!-- -->)?s/);
    expect(html).toContain('--left:60%');
  });
});

describe('A question’s options', () => {
  const options = [{ label: 'Only the recent tables' }, { label: 'All tables' }];

  it('fill the picked one and label the recommended one', () => {
    const html = renderToStaticMarkup(<Choices options={options} label="Which tables?" value={1} recommended={0} disabled={false} onChange={() => {}} />);
    expect(html).toContain('class="assistant-choice is-picked"');
    expect(html.match(/Recommended/g)).toHaveLength(1);
  });

  it('are Slate choices on Home, each over what it means', () => {
    const html = renderToStaticMarkup(<HoldContext.Provider value={{ hold: () => {} }}>
      <Choices options={[{ label: 'Only the recent tables', title: 'Faster, and misses old data' }, options[1]]} label="Which tables?" value={1} recommended={0} disabled={false}
        onChange={() => {}} />
    </HoldContext.Provider>);
    expect(html).toContain('<span class="slate-choice-title">Only the recent tables</span><span class="slate-choice-desc">Faster, and misses old data</span>');
    expect(html).toMatch(/aria-checked="true"[^>]*data-checked=""[^>]*><span class="slate-choice-dot" aria-hidden="true"><\/span><span class="slate-choice-body"><span class="slate-choice-title">All tables</);
    expect(html.match(/Recommended/g)).toHaveLength(1);
  });
});

describe('A card’s own facts on Home', () => {
  it('empties the ring from when the agent asked, and has none when the times make no wait', () => {
    const at = (minutes: number) => new Date(Date.UTC(2026, 10, 24, 9, minutes)).toISOString();
    expect(waitLeft(at(0), at(15), Date.parse(at(0)))).toBe(1);
    expect(waitLeft(at(0), at(15), Date.parse(at(12)))).toBeCloseTo(0.2);
    expect(waitLeft(at(0), at(15), Date.parse(at(20)))).toBe(0);
    expect(waitLeft(at(15), at(15), Date.parse(at(15)))).toBeNull();
    expect(waitLeft('unknown', at(15), Date.parse(at(0)))).toBeNull();
  });

  it('shows a record as a number only when it counts, between where the rule is and where it would go', () => {
    const html = renderToStaticMarkup(<MoveUp record="Agreed 12 of 12 times." from="Watch" to="Suggest" about={{ Act: 'Only after you activate it' }} />);
    expect(html).toContain('<span class="home-levels__count">12/12</span>');
    expect(html).toContain('aria-current="step"><span class="home-levels__name">Watch<small>Now</small>');
    expect(html).toContain('class="is-next"><span class="home-levels__name">Suggest');
    expect(html).toContain('Only after you activate it');
    expect(renderToStaticMarkup(<MoveUp record="Agreed with you 5 times in a row." from="Suggest" to="Act" />)).not.toContain('home-levels__count');
  });

  it('leaves out what is not stored', () => {
    expect(renderToStaticMarkup(<><MergeFacts facts={[]} /><CommitsAndChecks commits={[]} checks={[]} /><Delivered checked={[]} /></>)).toBe('');
    const checks = renderToStaticMarkup(<CommitsAndChecks commits={[]} checks={['catalog-tests']} onAsk={() => {}} />);
    expect(checks).toContain('aria-label="Ask about catalog-tests"');
    expect(checks).not.toContain('Newest commits');
    expect(renderToStaticMarkup(<Delivered checked={['All 212 client tests']} />)).not.toContain('Changed');
    // What was not checked has its own row, with an ask about it.
    const unchecked = renderToStaticMarkup(<Delivered checked={[]} notChecked={['A live connection that drops halfway']} onAsk={() => {}} />);
    expect(unchecked).toContain('Not checked</dt><dd>A live connection that drops halfway</dd>');
    expect(unchecked).toContain('aria-label="Ask about what was not checked"');
    expect(unchecked).not.toContain('is-checked');
  });
});

describe('The rule behind a card', () => {
  const read: EventReadDto = {
    subject: 'owner/repo#34', newest: 'c1', at: '2026-11-24T09:00:00Z', needsYou: true, happening: 'riley asks whether the cache is safe to drop',
    why: 'You are asked directly', actions: [{ kind: 'REPLY', text: 'Yes, nothing reads it now.', thread: null }],
  };

  it('names Read what people ask only on an item it read, with the reply it drafted', () => {
    expect(queueHistory(undefined, 'riley asked for your review', false)).toBeNull();
    expect(queueHistory(read, 'riley asked for your review', true)).toEqual({ rule: 'Read what people ask', level: 'Suggest', steps: [
      { label: 'What happened', text: 'riley asks whether the cache is safe to drop' },
      { label: 'Why', text: 'You are asked directly' },
      { label: 'What it did', text: 'Drafted the reply below for you to edit and send' },
      { label: 'Your answer', text: 'Waiting for you' },
    ] });
    expect(queueHistory({ ...read, happening: '', why: '' }, 'riley asked for your review', false)?.steps).toEqual([
      { label: 'What happened', text: 'riley asked for your review' },
      { label: 'Your answer', text: 'Waiting for you' },
    ]);
  });

  it('says why Today’s picks chose a pick, from its newest read when there is one, and what the user did with it', () => {
    const pick = { ...ask(12, 'work', 'review', null).item, reason: 'focus' as const, area: 'owner/repo:plugin/storage', why: 'You changed plugin/storage 6 times this week' };
    expect(pickHistory(pick)).toEqual({ rule: 'Today’s picks', level: 'Suggest', steps: [
      { label: 'What happened', text: 'You changed plugin/storage 6 times this week' },
      { label: 'Why', text: `Your focus: In the area you work in most lately · ${areaFolder('owner/repo:plugin/storage')}` },
      { label: 'Your answer', text: 'Not done yet' },
    ] });
    expect(pickHistory(pick, { ...read, happening: 'sam pushed 2 commits' }).steps[0].text).toBe('sam pushed 2 commits');
    expect(pickHistory({ ...pick, status: 'done', doneText: 'Reviewed' }).steps.at(-1)).toEqual({ label: 'Your answer', text: 'Reviewed' });
  });

  it('tells a rule’s run by its level, and leaves out the answer an action the user authorized has none of', () => {
    const run: AgentRuleRunDto = {
      subject: 'owner/repo#4021', title: 'Cache block reads', occurredAt: '2026-11-24T09:00:00Z', verdict: 'PENDING', suggestion: true, skipped: null,
      authorization: null, outcome: 'RESULT_READY',
    };
    const suggested = ruleRunHistory(run, 'Prepare reviews');
    expect(suggested.level).toBe('Suggest');
    expect(suggested.steps.slice(1)).toEqual([
      { label: 'Why', text: 'It prepares the work for you to check' },
      { label: 'What it did', text: 'Finished; the result is ready' },
      { label: 'Your answer', text: 'Waiting for you' },
    ]);
    expect(ruleRunHistory({ ...run, suggestion: false, outcome: null, verdict: 'DISAGREED' }, 'Prepare reviews').steps.slice(1)).toEqual([
      { label: 'Why', text: 'It only records what it would have done' },
      { label: 'Your answer', text: 'You did not, in time' },
    ]);
    expect(ruleRunHistory({ ...run, skipped: 'Daily limit' }, 'Prepare reviews').steps[2]).toEqual({ label: 'What it did', text: 'Skipped: Daily limit' });
    // A rule that starts work only watched where the user is growing: that is its why, and it did nothing to report.
    const growing = 'You’re growing in plugin/storage (Contributor, rising), so it only watched';
    expect(ruleRunHistory({ ...run, suggestion: false, outcome: null, verdict: 'AGREED', skipped: growing }, 'Prepare reviews').steps.slice(1)).toEqual([
      { label: 'Why', text: growing },
      { label: 'Your answer', text: 'You agreed' },
    ]);
    const acted = ruleRunHistory({ ...run, suggestion: false, outcome: 'MERGED', authorization: { ruleId: 'merge', ruleName: 'Merge when ready', ruleVersion: 3 } },
      'Merge when ready');
    expect(acted.level).toBe('Act');
    expect(acted.steps.map(step => step.label)).toEqual(['What happened', 'Why', 'What it did']);
  });
});

describe('What the Assistant did, in Finished', () => {
  const decided: AssistantFinishedDto = {
    id: 'approval-push', kind: 'DONE', rule: 'Decide for me', level: 'Act', did: 'Allowed the push', what: 'Rename the retry setting', key: 'owner/repo#4021',
    because: 'You asked to push once the tests pass.', answer: null, at: '2026-11-24T09:00:00Z', decided: true, wrong: false, waitRemovedSeconds: 360,
  };

  it('says what happened, why, what it did, and whether the user marked a decision wrong', () => {
    expect(finishedHistory(decided)).toEqual({ rule: 'Decide for me', level: 'Act', steps: [
      { label: 'What happened', text: 'Rename the retry setting · owner/repo#4021' },
      { label: 'Why', text: 'You asked to push once the tests pass.' },
      { label: 'What it did', text: 'Allowed the push' },
      { label: 'Your answer', text: 'Not marked wrong' },
    ] });
    expect(finishedHistory({ ...decided, wrong: true }).steps.at(-1)).toEqual({ label: 'Your answer', text: 'You marked it wrong' });
  });

  it('says a wait in minutes, or hours and minutes', () => {
    expect([minutesText(20), minutesText(960), minutesText(4500)]).toEqual(['under a minute', '16 min', '1 h 15 min']);
  });

  it('explains a rule’s work by its level, with nothing to mark wrong', () => {
    const prepared = { ...decided, id: 'builtin-prepare-reviews:pr:7', rule: 'Prepare reviews', level: 'Suggest' as const, did: 'Prepared a review', key: null, because: null,
      decided: false };
    expect(finishedHistory(prepared).steps).toEqual([
      { label: 'What happened', text: 'Rename the retry setting' },
      { label: 'Why', text: 'It prepares the work for you to check' },
      { label: 'What it did', text: 'Prepared a review' },
    ]);
  });
});
