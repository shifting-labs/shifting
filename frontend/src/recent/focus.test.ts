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
import type { RecentRowDto } from '../types';
import { DAY, focusDays, focusRows, leftLabel, matchesFilter, pullKey, shownAbove, type FocusRow } from './focus';
import { recentItemTarget } from './routes';

const HOUR = 3_600_000;
const now = Date.parse('2026-12-09T12:00:00Z');
const ago = (hours: number) => new Date(now - hours * HOUR).toISOString();
const row = (id: string, hoursAgo: number, extra: Partial<RecentRowDto> = {}) =>
  ({ id, itemKey: `pr:${id}`, type: 'PULL_REQUEST', repo: 'acme/lakehouse', number: Number(id.replace(/\D/g, '') || 1), title: id, touchedAt: ago(hoursAgo), actedAt: ago(hoursAgo), reason: 'COMMENTED', ...extra } as RecentRowDto);
const task = (id: string, endedHoursAgo: number, extra: Partial<RunningTask> = {}): RunningTask => ({
  id, workspaceId: 'a', title: 'Retry the snapshot read', repository: 'acme/lakehouse', kind: 'TASK', targetId: id, status: 'COMPLETED',
  startedAt: ago(endedHoursAgo + 1), endedAt: ago(endedHoursAgo), expiresAt: ago(endedHoursAgo - 8), pullRequestNumber: null, branch: null,
  parentId: null, model: null, issueNumber: null, jiraKey: null, waiting: false, ...extra,
});
const run = (rows: RecentRowDto[], options: Partial<Parameters<typeof focusRows>[0]> = {}) => {
  const { focus, retiring } = focusRows({ rows, opens: [], tasks: [], moved: new Map(), days: 2, now, hide: () => false, ...options });
  return { focus: focus.map(item => item.row.id), retiring: retiring.map(item => item.row.id) };
};

describe('the work list\'s Focus', () => {
  it('keeps two days of work, newest first, and retires the last three hours of it', () => {
    expect(run([row('a1', 1), row('b2', 30), row('c3', 46), row('d4', 50)])).toEqual({ focus: ['a1', 'b2'], retiring: ['c3'] });
  });

  it('follows the window the user set', () => {
    expect(run([row('a1', 30), row('b2', 100)], { days: 1 })).toEqual({ focus: [], retiring: [] });
    expect(run([row('a1', 30), row('b2', 100)], { days: 7 })).toEqual({ focus: ['a1', 'b2'], retiring: [] });
  });

  it('counts each item once, at its latest touch', () => {
    expect(run([row('a1', 47), row('a1', 2, { id: 'a1' })])).toEqual({ focus: ['a1'], retiring: [] });
  });

  it('keeps a row\'s place while you only open or read it, and moves it when you act on it', () => {
    const read = (id: string, hoursAgo: number, joinedHoursAgo: number) => row(id, hoursAgo, { reason: 'READ', actedAt: ago(joinedHoursAgo) });
    // b2, read today since 5 hours ago and yesterday too, stays below a1; opening a1 or b2 now moves neither.
    const rows = [row('a1', 2), read('b2', 0.1, 5), read('b2', 30, 30)];
    expect(run(rows, { opens: [{ row: row('b2', 0.1), at: now }, { row: row('a1', 2), at: now }] })).toEqual({ focus: ['a1', 'b2'], retiring: [] });
    // Reading keeps it listed past the window of the day it joined.
    expect(run([read('b2', 1, 47)])).toEqual({ focus: ['b2'], retiring: [] });
    // A comment on b2, kept as the day's actedAt however late it was read after, tops it.
    expect(run([...rows, row('b2', 0.1, { actedAt: ago(1) })])).toEqual({ focus: ['b2', 'a1'], retiring: [] });
    // Opened twice before the backend records it, an item keeps its first click.
    expect(run([row('a1', 2)], { opens: [{ row: row('o9', 0), at: now - 3 * HOUR }, { row: row('o9', 0), at: now }] })).toEqual({ focus: ['a1', 'o9'], retiring: [] });
  });

  it('brings back a task that replied and an item opened from ⌘K before the backend records it', () => {
    const replied = row('t1', 47, { type: 'TASK', itemKey: 'task:t1' });
    const opened = row('o9', 0, { touchedAt: ago(80) });
    expect(run([replied, row('a1', 5)], { tasks: [task('t1', 1)], opens: [{ row: opened, at: now }] }))
      .toEqual({ focus: ['o9', 't1', 'a1'], retiring: [] });
  });

  it('brings back work others moved, from when the list saw it, and keeps it until you look', () => {
    expect(run([row('a1', 1), row('b2', 47)], { moved: new Map([['pr:b2', now - HOUR / 2]]) })).toEqual({ focus: ['b2', 'a1'], retiring: [] });
    expect(run([row('b2', 60)], { moved: new Map([['pr:b2', now - 47 * HOUR]]) })).toEqual({ focus: ['b2'], retiring: [] });
    const opened = row('o9', 90);
    expect(run([row('b2', 47)], { moved: new Map([['pr:b2', now - HOUR]]), opens: [{ row: opened, at: now }] })).toEqual({ focus: ['o9', 'b2'], retiring: [] });
  });

  it('leaves out a removed row until something newer happens on it', () => {
    const removed = new Map([['pr:a1', now - HOUR]]);
    expect(run([row('a1', 2), row('b2', 3)], { removed })).toEqual({ focus: ['b2'], retiring: [] });
    expect(run([row('a1', 0.5), row('b2', 3)], { removed })).toEqual({ focus: ['a1', 'b2'], retiring: [] });
    expect(run([row('a1', 2)], { removed, opens: [{ row: row('a1', 2), at: now }] })).toEqual({ focus: ['a1'], retiring: [] });
  });

  it('leaves out a task once it is archived or deleted', () => {
    const taskRow = row('t1', 1, { type: 'TASK', itemKey: 'task:t1' });
    expect(run([taskRow, row('a1', 2)], { facts: new Map([['t1', { gone: true, pullRequest: null }]]) })).toEqual({ focus: ['a1'], retiring: [] });
  });

  it('lists a task that opened a pull request as that pull request, merged with the pull request\'s own row', () => {
    const taskRow = row('t1', 2, { type: 'TASK', itemKey: 'task:t1', title: 'Retry the snapshot read', workspaceId: 'a' });
    const pullRequest = { repo: 'acme/lakehouse', number: 3152, title: 'Retry stale snapshot reads', state: 'OPEN', draft: false };
    const facts = new Map([['t1', { gone: false, pullRequest }]]);
    const shown = (rows: RecentRowDto[]) => focusRows({ rows, opens: [], tasks: [], moved: new Map(), facts, days: 2, now, hide: () => false }).focus
      .map(item => [item.row.type, item.row.itemKey, item.row.title, item.row.number, item.taskId]);
    expect(shown([taskRow, row('a1', 5)])).toEqual([['PULL_REQUEST', 'pr:a:acme/lakehouse#3152', 'Retry stale snapshot reads', 3152, 't1'], ['PULL_REQUEST', 'pr:a1', 'a1', 1, undefined]]);
    const own = row('p3152', 1, { itemKey: 'pr:99', title: 'Retry stale snapshot reads in the scanner' });
    expect(shown([taskRow, own])).toEqual([['PULL_REQUEST', 'pr:99', 'Retry stale snapshot reads in the scanner', 3152, 't1']]);
    expect(shown([own, taskRow])).toEqual([['PULL_REQUEST', 'pr:99', 'Retry stale snapshot reads in the scanner', 3152, 't1']]);
    // Archived, the task leaves, but the pull request it opened is work of its own.
    facts.set('t1', { gone: true, pullRequest });
    expect(shown([taskRow])).toEqual([['PULL_REQUEST', 'pr:a:acme/lakehouse#3152', 'Retry stale snapshot reads', 3152, 't1']]);
  });

  it('opens a fork task’s upstream pull request once, even after its own Recent row arrives', () => {
    const taskRow = row('t1', 1, { type: 'TASK', itemKey: 'task:t1', repo: 'contributor/copy', workspaceId: 'a', number: null });
    const pullRequest = { repo: 'upstream/project', number: 42, title: 'Fix the parser', state: 'open', draft: false };
    const facts = new Map([['t1', { gone: false, pullRequest }]]);
    const target = { kind: 'pull', repo: 'upstream/project', number: 42, workspaceId: 'a' };
    const options = { tasks: [], moved: new Map(), facts, days: 2, now, hide: () => false };
    const [first] = focusRows({ ...options, rows: [taskRow], opens: [] }).focus;
    expect(recentItemTarget(first.row)).toEqual(target);

    const upstream = row('p42', 2, { itemKey: 'pr:99', repo: 'upstream/project', workspaceId: 'a', title: pullRequest.title });
    const { focus } = focusRows({ ...options, rows: [taskRow, upstream], opens: [{ row: first.row, at: now }] });
    expect(focus.map(item => recentItemTarget(item.row))).toEqual([target]);
    expect(focus[0]).toMatchObject({ taskId: 't1', row: { itemKey: 'pr:99' } });
  });

  it('keeps one current name and workspace per linked task when Recent has several days for the same pull request', () => {
    const pullRequest = { repo: 'acme/lakehouse', number: 42, title: 'Fix the parser', state: 'open', draft: false };
    const facts = new Map(['t1', 't2', 'archived'].map(id => [id, { gone: id === 'archived', pullRequest }]));
    const source = (id: string, hours: number, title: string) => row(id, hours, { type: 'TASK', itemKey: `task:${id}`, title, workspaceId: 'a' });
    const rows = [source('t1', 1, 'Retry the read'), source('t2', 2, 'Adjust tests'), source('t1', 24, 'Old name'),
      source('archived', 0, 'Off the list'), row('p42', 4, { title: 'Fix parser retries' }), row('p42', 20, { title: 'Former title' })];
    for (const ordered of [rows, rows.toReversed()]) {
      const { focus } = focusRows({ rows: ordered, opens: [], tasks: [], moved: new Map(), facts, days: 2, now, hide: () => false });
      expect(focus).toHaveLength(1);
      expect(focus[0].row.title).toBe('Fix parser retries');
      expect(focus[0].taskId).toBe('t1');
      expect(focus[0].linkedTasks).toEqual([
        { id: 't1', title: 'Retry the read', workspaceId: 'a' },
        { id: 't2', title: 'Adjust tests', workspaceId: 'a' },
      ]);
    }
  });

  it('hands a settled task without a Recent touch to Focus at its deadline, then retires it from its last activity', () => {
    const settled = task('t1', 80, { expiresAt: ago(0) });
    const options = { rows: [], opens: [], tasks: [settled], moved: new Map(), days: 2, now, hide: () => false };
    expect(focusRows({ ...options, now: now - 1 }).focus).toEqual([]);
    const { focus } = focusRows(options);
    expect(focus).toHaveLength(1);
    expect(focus[0].leavesAt).toBe(now + 40 * HOUR);
    expect(recentItemTarget(focus[0].row)).toBe('#/workspaces/a/tasks/agent/t1');
    expect(run([], { tasks: [settled], now: now + 37 * HOUR })).toEqual({ focus: [], retiring: ['t1'] });
    expect(run([], { tasks: [settled], now: now + 40 * HOUR })).toEqual({ focus: [], retiring: [] });
    expect(run([], { tasks: [settled], facts: new Map([['t1', { gone: true, pullRequest: null }]]) }).focus).toEqual([]);
  });

  it('hands a pull request and its settled tasks to Focus together and prefers its own Recent row', () => {
    const pull = { pullRequestNumber: 42, pullRequestTitle: 'Fix the parser' };
    const dev = task('t1', 10, pull);
    const review = task('r1', 9, { ...pull, kind: 'REVIEW', title: 'Check the parser' });
    const ci = task('c1', 9, { ...pull, kind: 'CI_FIX', title: 'Repair tests' });
    const options = { rows: [], opens: [], tasks: [review, dev, ci], moved: new Map(), days: 2, now, hide: () => false };
    const { focus } = focusRows(options);
    expect(focus).toHaveLength(1);
    expect(focus[0].row.title).toBe(pull.pullRequestTitle);
    expect(focus[0].linkedTasks).toEqual([{ id: dev.id, title: dev.title, workspaceId: dev.workspaceId }]);
    expect(recentItemTarget(focus[0].row)).toEqual({ kind: 'pull', repo: dev.repository, number: 42, workspaceId: 'a' });
    const own = row('p42', 20, { itemKey: 'pr:100', title: 'Fix parser retries', workspaceId: 'a' });
    const real = focusRows({ ...options, rows: [own] }).focus;
    expect(real.map(item => item.row)).toEqual([own]);
    expect(real[0].activeAt).toBe(now - 9 * HOUR);
    expect(run([], { tasks: [review], removed: new Map([['running:r1', now - HOUR]]) }).focus).toEqual([]);
  });

  it('leaves out a pull request that Working lists for its task', () => {
    expect(shownAbove(row('p3152', 1), [], new Set(), new Set([pullKey('ACME/Lakehouse', 3152)]))).toBe(true);
    expect(shownAbove(row('p3153', 1), [], new Set(), new Set([pullKey('acme/lakehouse', 3152)]))).toBe(false);
    const pull = row('p3152', 1, { workspaceId: 'a' });
    expect(shownAbove(pull, [], new Set(), new Set([pullKey('acme/lakehouse', 3152, 'b')]))).toBe(false);
    expect(shownAbove(pull, [], new Set(), new Set([pullKey('acme/lakehouse', 3152, 'a')]))).toBe(true);
  });

  it('leaves out what Pinned and Working already show', () => {
    const pinned = [{ key: 'acme/lakehouse#2', title: 'b2', target: { kind: 'pull' as const, repo: 'ACME/lakehouse', number: 2 } }];
    const taskRow = row('t1', 1, { type: 'TASK', itemKey: 'task:t1' });
    expect(run([row('a1', 1), row('b2', 1), taskRow], { hide: each => shownAbove(each, pinned, new Set(['t1'])) })).toEqual({ focus: ['a1'], retiring: [] });
  });

  it('groups rows by local day, newest first, and only today needs no line', () => {
    const at = (day: number, hour: number) => new Date(2026, 11, day, hour).getTime();
    const item = (id: string, activeAt: number) => ({ row: row(id, 0), activeAt, moved: false, leavesAt: activeAt + 2 * DAY }) as FocusRow;
    const days = focusDays([item('a1', at(9, 11)), item('b2', at(9, 1)), item('c3', at(8, 23)), item('d4', at(7, 9))], at(9, 12));
    expect(days.map(day => [day.label, day.today, day.items.map(each => each.row.id)])).toEqual([
      ['Today', true, ['a1', 'b2']],
      ['Yesterday', false, ['c3']],
      [new Date(at(7, 9)).toLocaleDateString([], { weekday: 'short', month: 'short', day: 'numeric' }), false, ['d4']],
    ]);
    expect(focusDays([item('c3', at(8, 23))], at(9, 12))[0].today).toBe(false);
  });

  it('filters by every word typed, across title, number and repository', () => {
    expect(matchesFilter('parquet 2207', 'Read Parquet footers', 2207, 'acme/lakehouse')).toBe(true);
    expect(matchesFilter('parquet orc', 'Read Parquet footers', 2207)).toBe(false);
    expect(matchesFilter('  ', 'anything')).toBe(true);
  });

  it('says how long a retiring item has', () => {
    expect(leftLabel(2 * HOUR + 10 * 60_000)).toBe('2h left');
    expect(leftLabel(40 * 60_000)).toBe('40m left');
    expect(leftLabel(10_000)).toBe('1m left');
  });
});
