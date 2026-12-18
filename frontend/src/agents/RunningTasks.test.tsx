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
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PinnedTaskBranch, pinIsWorking, RunningTaskList, runningTaskRoute, SidebarRowPreview } from './RunningTasks';
import { hasUnreadResult, parseRunningTasks, rollup, runningTaskQueries, settledBranch, taskTree, unreadResult, visibleRunningTasks, type RunningTask } from './runningTaskModel';

const now = Date.parse('2026-10-01T10:00:00Z');
const task: RunningTask = {
  id: 'one', workspaceId: 'ws-1', title: 'Fix the connector', repository: 'owner/repo', kind: 'TASK', targetId: 'one',
  status: 'RUNNING', startedAt: new Date(now).toISOString(), expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
};

describe('Working sidebar', () => {
  // Rows show the time since a run started or last changed, read from the clock.
  beforeEach(() => { vi.spyOn(Date, 'now').mockReturnValue(now); });
  afterEach(() => { vi.restoreAllMocks(); });

  it('keeps pins and quick visits within the request size even when both lists are full', () => {
    expect(runningTaskQueries(undefined, [])).toEqual(['']);
    const ids = Array.from({ length: 200 }, (_, i) => String(i).padStart(36, '0'));
    const pulls = ids.map((_, i) => `owner/repo#${i + 1}`);
    const queries = runningTaskQueries(ids, pulls);
    expect(queries.every(query => query.length <= 6000)).toBe(true);
    expect(queries.flatMap(query => new URLSearchParams(query).getAll('pinned'))).toEqual(ids);
    expect(queries.flatMap(query => new URLSearchParams(query).getAll('pull'))).toEqual(pulls);
  });

  it('hides empty sections and places newer running tasks above recent completions', () => {
    expect(renderToStaticMarkup(<RunningTaskList tasks={[]} />)).toBe('');
    const older = { ...task, id: 'old', startedAt: new Date(now - 60_000).toISOString() };
    const eightHours = 8 * 60 * 60 * 1000;
    const done: RunningTask = { ...task, id: 'done', status: 'COMPLETED', expiresAt: new Date(now + eightHours).toISOString() };
    const items = visibleRunningTasks([done, older, task], now);
    expect(items.map(item => item.id)).toEqual(['one', 'old', 'done']);
    const html = renderToStaticMarkup(<RunningTaskList tasks={items} />);
    expect(html).toContain('aria-label="Working tasks" aria-expanded="true"');
    expect(html).toContain('>Working</span>');
    expect(html).toContain('is-completed');
    expect(html).toContain('Finished');
    expect(html).toContain('Fix the connector, Development, Running, owner/repo');
    expect(html).toContain('<span class="app-sidebar__label is-working">Fix the connector</span>');
    expect(html).toContain('<span class="task-row__time app-sidebar__label">now</span>');
    expect(html).toContain('class="app-sidebar__running-status" role="status" aria-label="Running"');
    expect(visibleRunningTasks([done], now + eightHours - 1)).toHaveLength(1);
    expect(visibleRunningTasks([done], now + eightHours)).toEqual([]);
    expect(visibleRunningTasks([task], now + eightHours)).toEqual([task]);
  });

  it('puts a split and its review under the same PR in Detailed only', () => {
    const split = { ...task, id: 'split', parentId: task.id, pullRequestNumber: 7 };
    const review = { ...task, id: 'review', kind: 'REVIEW' as const, pullRequestNumber: 7 };
    expect(taskTree([task, split, review])).toHaveLength(2);
    const tree = taskTree([task, split, review], { groupPulls: true });
    expect(tree).toHaveLength(1);
    expect(tree[0].children.map(node => node.task)).toEqual([split, review]);
    const pinned = taskTree([task, split, review], { groupPulls: true, leftOut: new Set([review.id]) });
    expect(pinned[0].children.map(node => node.task)).toEqual([split]);
  });

  it('nests a split task under its source, folds finished ones into a line and rolls up a branch', () => {
    const parent: RunningTask = { ...task, id: 'parent', targetId: 'parent', status: 'COMPLETED', endedAt: new Date(now - 120_000).toISOString(),
      model: 'Opus 5.5', pullRequestNumber: 812, issueNumber: 31 };
    const live: RunningTask = { ...task, id: 'live', targetId: 'live', parentId: 'parent', model: 'GPT-5.6 Codex', jiraKey: 'DEMO-7' };
    const done: RunningTask = { ...task, id: 'done', targetId: 'done', parentId: 'parent', status: 'COMPLETED' };
    const deep: RunningTask = { ...task, id: 'deep', targetId: 'deep', parentId: 'live', status: 'WAITING' };
    const orphan: RunningTask = { ...task, id: 'orphan', targetId: 'orphan', parentId: 'gone' };
    const tree = taskTree([parent, live, done, deep, orphan]);
    expect(tree.map(node => node.task.id)).toEqual(['parent', 'orphan']);
    expect(tree[0].children.map(node => node.task.id)).toEqual(['live', 'done']);
    expect(settledBranch(tree[0])).toBe(false);
    expect(settledBranch(tree[0].children[1])).toBe(true);
    expect(rollup(tree[0])).toEqual({ total: 3, running: 1, needsYou: 1 });

    const html = renderToStaticMarkup(<RunningTaskList tasks={[parent, live, done, deep]} />);
    expect(html).toContain('style="--task-depth:1"');
    expect(html).toContain('style="--task-depth:2"');
    expect(html).toContain('>1 finished</span>');
    expect(html).toContain('aria-label="Fold 3 tasks under it"');
    expect(html).toContain('<span class="task-row__time app-sidebar__label">2m</span>');
    for (const fact of ['>Opus 5.5</span>', '812</span>', '31</span>', 'DEMO-7</span>']) expect(html).toContain(fact);
    // A pinned task and the tasks under it are drawn in Pinned instead.
    expect(renderToStaticMarkup(<RunningTaskList tasks={[parent, live]} leftOut={new Set(['parent'])} />)).toBe('');
  });

  it('lists a task that opened a pull request as that pull request through completion', () => {
    const opened: RunningTask = { ...task, pullRequestNumber: 812 };
    expect(renderToStaticMarkup(<RunningTaskList tasks={[opened]} />)).toContain('aria-label="Fix the connector, pull request #812, Running, owner/repo"');
    expect(renderToStaticMarkup(<RunningTaskList tasks={[{ ...opened, status: 'FAILED' }]} />)).toContain('pull request #812, Failed');
    // Finishing keeps the pull request in Working until its deadline.
    expect(renderToStaticMarkup(<RunningTaskList tasks={[{ ...opened, status: 'COMPLETED' }]} />)).toContain('pull request #812, Finished');
    // A review's pull request is someone else's, so the review keeps its own row.
    const review: RunningTask = { ...task, kind: 'REVIEW', pullRequestNumber: 7, status: 'COMPLETED' };
    expect(renderToStaticMarkup(<RunningTaskList tasks={[review]} />)).toContain('Review, Finished');
  });

  it('draws a pinned task past its eight hours with the tasks split from it under it', () => {
    const pinned: RunningTask = { ...task, id: 'pinned', targetId: 'pinned', status: 'COMPLETED', expiresAt: new Date(now - 60_000).toISOString() };
    const fix: RunningTask = { ...task, id: 'fix', targetId: 'fix', title: 'Fix time-zone parsing', parentId: 'pinned' };
    const other: RunningTask = { ...task, id: 'other', targetId: 'other', title: 'Cache warmup on start' };
    const html = renderToStaticMarkup(<PinnedTaskBranch pinned={pinned} tasks={[fix, other]} />);
    expect(html.match(/class="task-row[ "]/g)).toHaveLength(2);
    // Never opened since it finished, it keeps its blue dot in Pinned too.
    expect(html).toContain('aria-label="Fix the connector, Development, Finished, not opened yet, owner/repo"');
    expect(html).toContain('style="--task-depth:1"');
    expect(html).toContain('Fix time-zone parsing');
    expect(html).not.toContain('Cache warmup on start');
  });

  it('previews each row style as it looks at rest: full with its second line, single line without', () => {
    const full = renderToStaticMarkup(<SidebarRowPreview rowStyle="full" />);
    expect(full).toContain('task-row__l2');
    expect(full).toContain('>Opus 5.5</span>');
    expect(full).not.toContain('task-row__time');
    const compact = renderToStaticMarkup(<SidebarRowPreview rowStyle="compact" />);
    expect(compact).not.toContain('task-row__l2');
    expect(compact).not.toContain('task-row__time');
    expect(compact).toContain('is-compact');
    expect(compact).toContain('Filter dates');
    const detailed = renderToStaticMarkup(<SidebarRowPreview rowStyle="detailed" />);
    expect(detailed).toContain('Filter exports by date');
    expect(detailed.match(/is-linked/g)).toHaveLength(2);
    expect(detailed).toContain('Check time zones');
    // The sidebar draws full rows until the user picks otherwise.
    expect(renderToStaticMarkup(<RunningTaskList tasks={[{ ...task, model: 'Opus 5.5' }]} />)).toContain('task-row__l2');
  });

  it('keeps failure, stop, approval and recovery statuses distinct', () => {
    const tasks = (['FAILED', 'STOPPED', 'WAITING', 'BLOCKED'] as const).map(status => ({ ...task, id: status, status }));
    const html = renderToStaticMarkup(<RunningTaskList tasks={tasks} />);
    for (const label of ['Failed', 'Stopped', 'Needs you', 'Needs recovery']) expect(html).toContain(label);
    expect(html).not.toContain('Finished');
    expect(html).toContain('<span class="task-row__dot is-waiting" role="status" aria-label="Needs you"></span>');
  });

  it('marks a result with a blue dot until the task is opened after it ended, then with the check', () => {
    const ended = new Date(now - 60_000).toISOString();
    const done: RunningTask = { ...task, status: 'COMPLETED', endedAt: ended };
    const week = 7 * 24 * 3_600_000;
    expect(unreadResult(done, new Map(), now)).toBe(true);
    expect(unreadResult(done, new Map([['one', now - 120_000]]), now)).toBe(true);
    expect(unreadResult(done, new Map([['one', now - 60_000]]), now)).toBe(false);
    // Results from before the times were first kept, or older than they are kept, count as opened.
    expect(unreadResult(done, new Map([['since', now]]), now)).toBe(false);
    expect(unreadResult(done, new Map(), now + week)).toBe(false);
    for (const status of ['RUNNING', 'WAITING', 'FAILED', 'STOPPED'] as const) expect(unreadResult({ ...done, status }, new Map(), now)).toBe(false);

    const html = renderToStaticMarkup(<RunningTaskList tasks={[done]} />);
    expect(html).toContain('<span class="task-row__dot is-unread" role="status" aria-label="Finished, not opened yet"></span>');
    expect(html).toContain('Fix the connector, Development, Finished, not opened yet, owner/repo');
  });

  it('keeps a folded group unread until the last nested result is opened', () => {
    const done: RunningTask = { ...task, status: 'COMPLETED', endedAt: new Date(now).toISOString() };
    const tree = taskTree([done, { ...done, id: 'two', parentId: 'one' }, { ...done, id: 'three', parentId: 'two' }]);
    const opened = new Map([['one', now], ['two', now]]);
    expect(hasUnreadResult(tree, opened, now)).toBe(true);
    opened.set('three', now);
    expect(hasUnreadResult(tree, opened, now)).toBe(false);
  });

  it('marks a review with its icon instead of the word', () => {
    const html = renderToStaticMarkup(<RunningTaskList tasks={[{ ...task, kind: 'REVIEW', title: 'Review owner/repository#31710' }]} />);
    expect(html).toContain('lucide-eye');
    expect(html).toContain('>owner/repository#31710</span>');
    expect(html).toContain('aria-label="owner/repository#31710, Review, Running, owner/repo"');
  });

  it.each(['TASK', 'CHERRY_PICK', 'CI_FIX'] as const)('shows the Development icon for %s', kind => {
    const html = renderToStaticMarkup(<RunningTaskList tasks={[{ ...task, kind }]} />);
    expect(html).toContain('lucide-code-xml');
  });

  it('lights a pinned task, review or pull request only while its work runs', () => {
    const review: RunningTask = { ...task, id: 'review-task', kind: 'REVIEW', targetId: 'review-1', pullRequestNumber: 7 };
    expect(pinIsWorking({ kind: 'task', workspaceId: 'ws-1', taskId: 'one' }, [task])).toBe(true);
    expect(pinIsWorking({ kind: 'task', workspaceId: 'ws-1', taskId: 'one' }, [{ ...task, status: 'WAITING' }])).toBe(false);
    expect(pinIsWorking({ kind: 'review', workspaceId: 'ws-1', reviewId: 'review-1' }, [review])).toBe(true);
    expect(pinIsWorking({ kind: 'pull', repo: 'Owner/Repo', number: 7 }, [review])).toBe(true);
    expect(pinIsWorking({ kind: 'pull', repo: 'owner/other', number: 7 }, [review])).toBe(false);
    expect(pinIsWorking({ kind: 'issue', repo: 'owner/repo', number: 7, workspaceId: 'ws-1' }, [review])).toBe(false);
  });

  it('opens each kind in its owning workspace', () => {
    expect(runningTaskRoute(task)).toBe('#/workspaces/ws-1/tasks/agent/one');
    expect(runningTaskRoute({ ...task, kind: 'REVIEW', targetId: 'review-1', workspaceId: 'ws-2' })).toBe('#/workspaces/ws-2/tasks/review/review-1');
    expect(runningTaskRoute({ ...task, kind: 'CHERRY_PICK', targetId: 'pick-1' })).toBe('#/workspaces/ws-1/tasks/cherry/pick-1');
    expect(runningTaskRoute({ ...task, kind: 'CI_FIX', targetId: '42' })).toBe('#/workspaces/ws-1/prs/42');
  });

  it('validates the IPC boundary and strips fields outside the sidebar contract', () => {
    expect(parseRunningTasks([{ ...task, runtimePath: '/private/path' }])).toEqual([task]);
    expect(parseRunningTasks([{ ...task, slack: 'Looks into the failing export' }])[0].slack).toBe('Looks into the failing export');
    for (const input of [null, [{}], [{ ...task, status: 'IDLE' }], [{ ...task, startedAt: 'invalid' }], [{ ...task, expiresAt: 500 }],
      [{ ...task, kind: 'CI_FIX', targetId: 'invalid' }], [{ ...task, pullRequestNumber: 0 }], [{ ...task, branch: ' ' }], [{ ...task, branch: undefined }],
      [{ ...task, parentId: ' ' }], [{ ...task, issueNumber: 0 }], [{ ...task, slack: ' ' }], [{ ...task, endedAt: 'invalid' }], [{ ...task, waiting: undefined }]]) {
      expect(() => parseRunningTasks(input)).toThrow();
    }
  });
});
