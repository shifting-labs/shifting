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
import { describe, expect, it } from 'vitest';
import type { RunningTask } from '../agents/runningTaskModel';
import type { WorkItem } from '../home/work';
import type { AgentTaskDto } from '../types';
import { DockRunningCard, DockTabs, LANE_ROWS, MyWorkList, stepOf, workRow } from './DockViews';

const target = { workspaceId: 'w', repo: 'owner/repo', number: 52, id: null, connectionId: null, cloudId: null };
const work = (overrides: Partial<WorkItem>): WorkItem => ({
  key: 'issue:owner/repo#52', source: 'issue', label: 'repo#52', title: 'Views read stale cache entries', updatedAt: new Date(Date.now() - 3 * 86_400_000).toISOString(),
  target: { ...target, kind: 'ISSUE' }, task: null, running: null, prs: [], lane: 'needs', next: null, decision: null, keys: ['issue:owner/repo#52'], ended: null,
  repos: ['owner/repo'], agents: [], ...overrides,
});
const pr = { repo: 'owner/repo', number: 57, title: 'Fix the cache key for views', state: 'open' as const, row: null, workspaceId: 'w', accountId: null };

describe('My work in the dock', () => {
  it('leads a row with its open pull request and links the issue it came from and its task', () => {
    const row = workRow(work({ prs: [pr], next: 'riley left 2 comments', task: { id: 't1', workspaceId: 'w', title: 'Fix the view cache' } as AgentTaskDto }),
      new Set(['issue:owner/repo#52']));
    expect(row).toMatchObject({ type: 'pr', title: 'Fix the cache key for views', label: '#57', repo: 'owner/repo', event: 'riley left 2 comments', today: true, age: '3d' });
    expect(row.links.map(link => [link.kind, link.key, link.title])).toEqual([['issue', 'repo#52', 'Views read stale cache entries'], ['task', 'Task', 'Fix the view cache']]);
    expect(row.target).toMatchObject({ kind: 'PULL', repo: 'owner/repo', number: 57 });
  });

  it('shows work without a pull request as its own item, spinning while a task works on it', () => {
    const row = workRow(work({ running: { laneId: 'l', agent: 'Claude', text: 'reading code', since: '' } }), new Set());
    expect(row).toMatchObject({ type: 'issue', spinning: true, title: 'Views read stale cache entries', label: '#52', event: 'agent task at work · reading code', today: false });
    expect(row.links).toEqual([]);
    expect(workRow(work({ source: 'jira', label: 'DATA-342', repos: [], target: { ...target, kind: 'JIRA', number: null } }), new Set())).toMatchObject({ label: 'DATA-342', repo: 'Jira' });
  });

  it('links the local work started from the issue as its note, with no title when it repeats the row’s', () => {
    const note = { id: 'note-1', workspaceId: 'w1', title: 'Views read stale cache entries' };
    expect(workRow(work({ note }), new Set()).links.map(link => [link.kind, link.key, link.title, link.target.kind])).toEqual([['local', 'Note', '', 'WORK']]);
    expect(workRow(work({ note: { ...note, title: 'Cache notes' } }), new Set()).links[0].title).toBe('Cache notes');
  });

  it('shows a lane’s first four rows and the rest behind Show more', () => {
    const many = Array.from({ length: LANE_ROWS + 2 }, (_, index) => work({ key: `w${index}`, title: `Work ${index}` }));
    const html = renderToStaticMarkup(<MyWorkList items={many} today={new Set()} onOpen={() => {}} />);
    expect(html.match(/role="listitem"/g)).toHaveLength(LANE_ROWS);
    expect(html).toContain('<span>Needs you</span><span class="dock-work__count">6</span>');
    expect(html).toContain('aria-expanded="false">Show 2 more</button>');
    expect(renderToStaticMarkup(<MyWorkList items={many.slice(0, LANE_ROWS)} today={new Set()} onOpen={() => {}} />)).not.toContain('Show');
  });

  it('lists the lanes that hold work, what needs the user first, each with its count', () => {
    const html = renderToStaticMarkup(<MyWorkList items={[work({ key: 'a', lane: 'progress' }), work({ key: 'b' }), work({ key: 'c' })]} today={new Set()} onOpen={() => {}} />);
    expect(html.indexOf('aria-label="Needs you"')).toBeLessThan(html.indexOf('aria-label="In progress"'));
    expect(html).toContain('<span>Needs you</span><span class="dock-work__count">2</span>');
    expect(html).not.toContain('In review');
    expect(renderToStaticMarkup(<MyWorkList items={[]} today={new Set()} onOpen={() => {}} />)).toContain('Nothing of yours is open yet');
  });
});

describe('Running in the dock', () => {
  it('names the step a plan is on', () => {
    expect(stepOf([{ text: 'Read', state: 'COMPLETED' }, { text: 'Fix', state: 'IN_PROGRESS' }, { text: 'Test', state: 'PENDING' }])).toBe('step 2 of 3');
    expect(stepOf([{ text: 'Read', state: 'COMPLETED' }, { text: 'Fix', state: 'COMPLETED' }])).toBe('step 2 of 2');
    expect(stepOf([])).toBeNull();
    expect(stepOf(null)).toBeNull();
  });

  const task: RunningTask = { id: 't41', workspaceId: 'w', title: 'Parallelize manifest reads', repository: 'owner/repo', kind: 'TASK', targetId: 't41', status: 'RUNNING',
    startedAt: new Date(Date.now() - 14 * 60_000).toISOString(), expiresAt: null, pullRequestNumber: 41, branch: 'sh/parallel-reads', parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false };

  it.each([
    ['REVIEW', 'Review', 'eye'],
    ['TASK', 'Development', 'code-xml'],
    ['CHERRY_PICK', 'Development', 'code-xml'],
    ['CI_FIX', 'Development', 'code-xml'],
  ] as const)('shows the %s kind as %s on a task with a pull request', (kind, label, glyph) => {
    const html = renderToStaticMarkup(<DockRunningCard task={{ ...task, kind }} onOpen={() => {}} />);
    expect(html).toContain(`aria-label="${label} task"`);
    expect(html).toContain(`lucide-${glyph}`);
    expect(html).toContain('repo#41');
  });

  it('draws a task in full: its state, repository and time, what it does, its pull request and branch, and a box to message its agent', () => {
    const html = renderToStaticMarkup(<DockRunningCard task={task} onOpen={() => {}} />);
    expect(html).toContain('data-card="t41"');
    expect(html).toContain('>Running<');
    expect(html).toContain('title="Running for 14m"');
    expect(html).toContain('class="dock-run__title" title="Parallelize manifest reads"');
    expect(html).toContain('class="dock-run__now" title="Working">Working<');
    expect(html).toContain('repo#41');
    expect(html).toContain('sh/parallel-reads');
    expect(html).toContain('placeholder="Message the agent…"');
    expect(html).toContain('View conversation');
    expect(html).not.toContain('assistant-card__foot');
  });

  it('has My work and Finished as the panel’s tabs, with none pressed while it shows another view', () => {
    const html = renderToStaticMarkup(<DockTabs open="mywork" needsYou onPick={() => {}} />);
    expect([...html.matchAll(/data-tab="([a-z]+)"/g)].map(match => match[1])).toEqual(['mywork', 'finished']);
    expect(html).toMatch(/aria-pressed="true" class="upfront__tab is-on" title="[^"]+">My work/);
    expect(html).toContain('aria-label="Needs you has work"');
    expect(renderToStaticMarkup(<DockTabs open={null} needsYou={false} onPick={() => {}} />)).not.toContain('aria-pressed="true"');
  });
});
