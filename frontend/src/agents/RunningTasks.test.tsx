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
import { WorkList } from '../WorkList';
import { runningTaskRoute } from './RunningTasks';
import { parseRunningTasks, runningTaskQueries, settledBranch, taskTree, unreadResult, visibleRunningTasks, type RunningTask } from './runningTaskModel';

// The list reads its tasks from the shared poll, which a server render never starts.
const live = vi.hoisted(() => ({ tasks: [] as RunningTask[] }));
vi.mock('./RunningTasks', async importOriginal => ({
  ...await importOriginal<typeof import('./RunningTasks')>(), useRunningTasks: () => live.tasks, useAllRunningTasks: () => live.tasks,
}));

const now = Date.parse('2026-10-01T10:00:00Z');
const task: RunningTask = {
  id: 'one', workspaceId: 'ws-1', title: 'Fix the connector', repository: 'owner/repo', kind: 'TASK', targetId: 'one',
  status: 'RUNNING', startedAt: new Date(now).toISOString(), expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false,
};

function nav(tasks: RunningTask[], shown: string | null = null): string {
  live.tasks = tasks;
  return renderToStaticMarkup(<WorkList workspace={null} shown={shown} onOpenRecent={() => {}} />);
}

/** One item or task chip by its id, up to the next one. */
function row(markup: string, id: string): string {
  const start = markup.indexOf(`data-id="${id}"`);
  expect(start, `${id} is listed`).toBeGreaterThan(-1);
  return markup.slice(start, markup.indexOf('data-id=', start + 1) >>> 0);
}

const ids = (markup: string) => [...markup.matchAll(/data-id="([^"]+)"/g)].map(match => match[1]);

describe('Working sidebar', () => {
  // Unread results are read against the clock.
  beforeEach(() => { vi.spyOn(Date, 'now').mockReturnValue(now); });
  afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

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
    expect(nav([])).not.toContain('aria-label="Working"');
    const older = { ...task, id: 'old', startedAt: new Date(now - 60_000).toISOString() };
    const eightHours = 8 * 60 * 60 * 1000;
    const done: RunningTask = { ...task, id: 'done', status: 'COMPLETED', expiresAt: new Date(now + eightHours).toISOString() };
    const items = visibleRunningTasks([done, older, task], now);
    expect(items.map(item => item.id)).toEqual(['one', 'old', 'done']);
    const html = nav(items);
    expect(html).toContain('aria-label="Working"');
    expect(html).toContain('<span class="slate-wnav-gtitle">Working</span><span class="slate-wnav-gcount">3</span>');
    expect(ids(html)).toEqual(['task:one', 'task:old', 'task:done']);
    expect(row(html, 'task:one')).toContain('<span class="slate-witem-text slate-shimmer">Fix the connector</span>');
    expect(row(html, 'task:one')).toContain('data-status="running" role="img" aria-label="Running"');
    expect(row(html, 'task:done')).toContain('data-status="unseen" role="img" aria-label="Done, not looked at yet"');
    expect(visibleRunningTasks([done], now + eightHours - 1)).toHaveLength(1);
    expect(visibleRunningTasks([done], now + eightHours)).toEqual([]);
    expect(visibleRunningTasks([task], now + eightHours)).toEqual([task]);
  });

  it('sets a split task in under its source at full size, as the pull request it opened once it opens one', () => {
    const parent: RunningTask = { ...task, id: 'parent', targetId: 'parent', status: 'COMPLETED', endedAt: new Date(now - 120_000).toISOString(),
      model: 'Opus 5.5', issueNumber: 31 };
    const live: RunningTask = { ...task, id: 'live', targetId: 'live', parentId: 'parent', jiraKey: 'DEMO-7', pullRequestNumber: 915 };
    const done: RunningTask = { ...task, id: 'done', targetId: 'done', parentId: 'parent', status: 'COMPLETED' };
    const deep: RunningTask = { ...task, id: 'deep', targetId: 'deep', parentId: 'live', status: 'WAITING' };
    const orphan: RunningTask = { ...task, id: 'orphan', targetId: 'orphan', parentId: 'gone' };
    const tree = taskTree([parent, live, done, deep, orphan]);
    expect(tree.map(node => node.task.id)).toEqual(['parent', 'orphan']);
    expect(tree[0].children.map(node => node.task.id)).toEqual(['live', 'done']);
    expect(settledBranch(tree[0])).toBe(false);
    expect(settledBranch(tree[0].children[1])).toBe(true);

    const html = nav([parent, live, done, deep]);
    // Nothing folds: each level is one indent in, a question two levels down included.
    expect(ids(html)).toEqual(['task:parent', 'working:pr:ws-1:owner/repo#915', 'task:live', 'task:deep', 'task:done']);
    expect(html.match(/<ul class="slate-witem-kids" aria-label="Sub-tasks">/g)).toHaveLength(2);
    expect(row(html, 'task:parent')).toContain('<span class="slate-witem-input" title="Started from #31">');
    // The sub-task that opened #915 shows as that pull request, with itself as its Dev chip and what started it.
    const pull = row(html, 'working:pr:ws-1:owner/repo#915');
    expect(pull).toMatch(/<span>#915<\/span><span class="slate-witem-input" title="Started from DEMO-7">.*?DEMO-7<\/span><\/span><span>from Dev<\/span>/);
    expect(row(html, 'task:live')).toContain('aria-label="Dev · Fix the connector · Running"');
    // One with no pull request yet is itself, on its branch.
    expect(row(html, 'task:deep')).toContain('lucide-git-branch');
    expect(row(html, 'task:deep')).toContain('<span>no PR yet · from Dev</span>');
    expect(row(html, 'task:deep')).toContain('data-status="needs-you"');
    expect(row(html, 'task:done')).toContain('data-status="unseen"');
    expect(nav([parent, { ...live, status: 'FAILED' }])).toContain('data-status="failed"');

    // A task on the sub-task's pull request joins it there as a chip, out of Working's own list.
    const review: RunningTask = { ...task, id: 'review', targetId: 'review', kind: 'REVIEW', title: 'Review: Port the reset rules', pullRequestNumber: 915 };
    expect(ids(nav([parent, live, review]))).toEqual(['task:parent', 'working:pr:ws-1:owner/repo#915', 'task:live', 'task:review']);
  });

  it('puts the tasks on a pull request on its chips, named by their part in it', () => {
    const opened: RunningTask = { ...task, pullRequestNumber: 812, pullRequestTitle: 'Retry stale snapshot reads', issueNumber: 31 };
    const review: RunningTask = { ...task, id: 'review', targetId: 'review', kind: 'REVIEW', title: 'Review: Retry stale snapshot reads', pullRequestNumber: 812,
      pullRequestTitle: 'Retry stale snapshot reads', status: 'COMPLETED' };
    const html = nav([opened, review]);
    expect(ids(html)).toEqual(['working:pr:ws-1:owner/repo#812', 'task:one', 'task:review']);
    const pull = row(html, 'working:pr:ws-1:owner/repo#812');
    expect(pull).toContain('aria-label="open pull request"');
    // The light runs through its title while any of its tasks does.
    expect(pull).toContain('<span class="slate-witem-text slate-shimmer">Retry stale snapshot reads</span>');
    expect(nav([{ ...opened, status: 'COMPLETED' }, review])).not.toContain('slate-shimmer');
    // Your own pull request names what started the work.
    expect(pull).toMatch(/repo<\/span><span>#812<\/span><span class="slate-witem-input" title="Started from #31">/);
    expect(row(html, 'task:one')).toMatch(/^data-id="task:one" class="slate-wchip" title="Dev · Fix the connector · Running"/);
    // A review named after its pull request is just the Review.
    expect(row(html, 'task:review')).toContain('aria-label="Review · Done, not looked at yet"');
    expect(html).not.toContain('Review #812');
    expect(nav([{ ...opened, status: 'FAILED' }])).toContain('data-status="failed"');
    expect(nav([{ ...opened, status: 'COMPLETED' }])).toContain('data-status="unseen"');
    // A review's pull request is someone else's: it heads the review without a task of yours.
    const other = nav([{ ...review, pullRequestNumber: 7, pullRequestTitle: null, title: 'Review: Check the parser' }]);
    expect(ids(other)).toEqual(['working:pr:ws-1:owner/repo#7', 'task:review']);
    expect(row(other, 'working:pr:ws-1:owner/repo#7')).toContain('>Pull request #7<');
    expect(row(other, 'working:pr:ws-1:owner/repo#7')).not.toContain('slate-witem-input');
    expect(row(other, 'task:review')).toContain('aria-label="Review · Check the parser · Done, not looked at yet"');
  });

  it('marks the row whose task or pull request is on screen, and only that one', () => {
    const opened: RunningTask = { ...task, pullRequestNumber: 812, pullRequestTitle: 'Retry stale snapshot reads' };
    const review: RunningTask = { ...task, id: 'review', targetId: 'review', kind: 'REVIEW', title: 'Review: Retry stale snapshot reads', pullRequestNumber: 812 };
    const marked = (html: string) => ids(html).filter(id => /data-selected=""|aria-current="page"/.test(row(html, id)));
    expect(marked(nav([opened, review]))).toEqual([]);
    // An open task marks its pull request's row too, and its own chip says which task it is.
    expect(marked(nav([opened, review], 'task:one'))).toEqual(['working:pr:ws-1:owner/repo#812', 'task:one']);
    expect(marked(nav([opened, review], 'review:review'))).toEqual(['working:pr:ws-1:owner/repo#812', 'task:review']);
    expect(marked(nav([opened, review], 'pr:owner/repo#812'))).toEqual(['working:pr:ws-1:owner/repo#812']);
    expect(row(nav([opened, review], 'task:one'), 'task:one')).toContain('aria-current="page"');
  });

  it('draws a pinned task past its eight hours with the tasks split from it under it', () => {
    const values = new Map([['shifting.attention.pinned.v1', JSON.stringify([{ key: 'task:pinned', title: 'Fix the connector',
      target: { kind: 'task', workspaceId: 'ws-1', taskId: 'pinned' } }])]]);
    vi.stubGlobal('window', { localStorage: { getItem: (key: string) => values.get(key) ?? null, setItem: () => {} } });
    const pinned: RunningTask = { ...task, id: 'pinned', targetId: 'pinned', status: 'COMPLETED', expiresAt: new Date(now - 60_000).toISOString() };
    const fix: RunningTask = { ...task, id: 'fix', targetId: 'fix', title: 'Fix time-zone parsing', parentId: 'pinned' };
    const other: RunningTask = { ...task, id: 'other', targetId: 'other', title: 'Cache warmup on start' };
    const html = nav([pinned, fix, other]);
    const pins = html.slice(html.indexOf('aria-label="Pinned"'), html.indexOf('aria-label="Working"'));
    // Never opened since it finished, it keeps its blue dot in Pinned too, and its split leaves Working to sit under it.
    expect(row(pins, 'task:pinned')).toContain('data-status="unseen"');
    expect(ids(pins)).toEqual(['task:pinned', 'task:fix']);
    expect(row(pins, 'task:fix')).toContain('data-status="running"');
    expect(ids(html.slice(html.indexOf('aria-label="Working"')))).toEqual(['task:other']);
  });

  it('shows a status as a dot: amber needs you, red failed and unseen; nothing once seen or stopped', () => {
    const html = nav((['FAILED', 'STOPPED', 'WAITING', 'BLOCKED'] as const).map(status => ({ ...task, id: status, status })));
    expect(row(html, 'task:FAILED')).toContain('data-status="failed" role="img" aria-label="Failed, not looked at yet"');
    expect(row(html, 'task:STOPPED')).toContain('<span class="slate-wstatus" aria-hidden="true"></span>');
    for (const status of ['WAITING', 'BLOCKED']) expect(row(html, `task:${status}`)).toContain('data-status="needs-you" role="img" aria-label="Needs your decision"');
    expect(html).not.toContain('lucide-circle-check');
  });

  it('marks a result or a failure with a dot until the task is opened after it ended', () => {
    const ended = new Date(now - 60_000).toISOString();
    const done: RunningTask = { ...task, status: 'COMPLETED', endedAt: ended };
    const week = 7 * 24 * 3_600_000;
    expect(unreadResult(done, new Map(), now)).toBe(true);
    expect(unreadResult({ ...done, status: 'FAILED' }, new Map(), now)).toBe(true);
    expect(unreadResult(done, new Map([['one', now - 120_000]]), now)).toBe(true);
    expect(unreadResult(done, new Map([['one', now - 60_000]]), now)).toBe(false);
    // Results from before the times were first kept, or older than they are kept, count as opened.
    expect(unreadResult(done, new Map([['since', now]]), now)).toBe(false);
    expect(unreadResult(done, new Map(), now + week)).toBe(false);
    for (const status of ['RUNNING', 'WAITING', 'STOPPED', 'BLOCKED'] as const) expect(unreadResult({ ...done, status }, new Map(), now)).toBe(false);
  });

  it('marks each kind of task with its own icon, a review with the eye', () => {
    const on = { pullRequestNumber: 7, pullRequestTitle: 'Check the parser' };
    const html = nav([{ ...task, ...on }, { ...task, ...on, id: 'review', kind: 'REVIEW', title: 'Review owner/repository#31710' },
      { ...task, ...on, id: 'pick', kind: 'CHERRY_PICK' }, { ...task, ...on, id: 'fix', kind: 'CI_FIX', targetId: '7' }]);
    expect(row(html, 'task:one')).toContain('lucide-code-xml');
    expect(row(html, 'task:review')).toContain('lucide-eye');
    expect(row(html, 'task:review')).toContain('title="Review · owner/repository#31710 · Running"');
    expect(row(html, 'task:pick')).toContain('lucide-list-checks');
    expect(row(html, 'task:fix')).toContain('lucide-wrench');
  });

  it('names the issue, Jira issue, Slack thread or Home prompt a task started from', () => {
    const html = nav([task, { ...task, id: 'issue', issueNumber: 5 }, { ...task, id: 'jira', jiraKey: 'ENG-7' }, { ...task, id: 'slack', slack: 'Looks into the failing export' },
      { ...task, id: 'home', home: 'add a metadata table for snapshot ids' }]);
    expect(row(html, 'task:issue')).toMatch(/title="Started from #5"><svg[^>]*lucide-circle-dot[^>]*>.*?<\/svg><span>#5</);
    expect(row(html, 'task:jira')).toMatch(/title="Started from ENG-7"><svg[^>]*lucide-ticket[^>]*>.*?<\/svg><span>ENG-7</);
    expect(row(html, 'task:slack')).toMatch(/title="Started from Looks into the failing export"><svg[^>]*lucide-hash[^>]*>.*?<\/svg><span>Slack</);
    expect(row(html, 'task:home')).toMatch(/title="Started from add a metadata table for snapshot ids"><svg[^>]*lucide-sparkle[^>]*>.*?<\/svg><span>Home</);
    // A task started from its composer names no input.
    expect(row(html, 'task:one')).not.toContain('slate-witem-input');
  });

  it('draws detailed rows unless Compact was chosen, reading the old Single line as Compact', () => {
    const values = new Map<string, string>();
    vi.stubGlobal('window', { localStorage: { getItem: (key: string) => values.get(key) ?? null, setItem: () => {} } });
    const onPull = { ...task, pullRequestNumber: 7 };
    expect(nav([onPull])).toContain('data-density="detailed"');
    for (const [stored, density] of [['full', 'detailed'], ['detailed', 'detailed'], ['compact', 'compact']]) {
      values.set('shifting.sidebar-row-style', stored);
      const html = nav([onPull]);
      expect(html).toContain(`data-slot="work-nav" data-mode="sections" data-density="${density}"`);
      expect(ids(html)).toEqual(['working:pr:ws-1:owner/repo#7', 'task:one']);
      // Compact folds the tasks into one dot, which opens the task it is about; with nothing to say there is none.
      expect(html.includes('slate-witem-dot')).toBe(density === 'compact');
      expect(ids(nav([{ ...onPull, status: 'STOPPED' }]))).toEqual(density === 'compact' ? ['working:pr:ws-1:owner/repo#7'] : ['working:pr:ws-1:owner/repo#7', 'task:one']);
    }
    values.set('shifting.work-nav-mode', 'repo');
    expect(nav([onPull])).toContain('data-mode="repo"');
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
    expect(parseRunningTasks([{ ...task, home: 'add a metadata table for snapshot ids' }])[0].home).toBe('add a metadata table for snapshot ids');
    for (const input of [null, [{}], [{ ...task, status: 'IDLE' }], [{ ...task, startedAt: 'invalid' }], [{ ...task, expiresAt: 500 }],
      [{ ...task, kind: 'CI_FIX', targetId: 'invalid' }], [{ ...task, pullRequestNumber: 0 }], [{ ...task, branch: ' ' }], [{ ...task, branch: undefined }],
      [{ ...task, parentId: ' ' }], [{ ...task, issueNumber: 0 }], [{ ...task, slack: ' ' }], [{ ...task, home: ' ' }], [{ ...task, endedAt: 'invalid' }], [{ ...task, waiting: undefined }]]) {
      expect(() => parseRunningTasks(input)).toThrow();
    }
  });
});
