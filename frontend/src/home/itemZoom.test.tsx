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
import { pr, prDetail, timelineActivity } from '../pulls/fixtures/pullRequest';
import type { PullRequestDetailDto } from '../types';
import { ItemZoom, issuePeek, jiraPeek, pullPeek, took, type Peek } from './ItemZoom';
import type { JiraIssueDetail } from '@bytequay/jira/contracts';

const run = (name: string, category: PullRequestDetailDto['checkRuns'][number]['category'], startedAt: string, completedAt: string) => ({
  remoteId: null, name, status: 'completed', conclusion: null, detailsUrl: null, source: null, startedAt, completedAt, category,
});

const detail = prDetail({
  repo: 'owner/repo', number: 63, title: 'Retry manifest commits on conflict', author: 'riley', headRef: 'riley/commit-backoff',
  additions: 21, deletions: 5, changedFiles: 2, body: 'Replaces the linear retry delay.<!-- template -->',
  reviewers: [{ login: 'sam', avatarUrl: null, state: 'APPROVED' }],
  checkRuns: [run('unit', 'successful', '2026-11-24T08:00:00Z', '2026-11-24T08:03:00Z'), run('integration', 'failing', '2026-11-24T08:00:00Z', '2026-11-24T08:06:00Z'),
    run('lint', 'successful', '2026-11-24T08:00:00Z', '2026-11-24T08:00:40Z')],
});
const none = () => {};

describe('A pull request in the zoom', () => {
  it('reads its facts and checks from what ByteQuay stored', () => {
    const peek = pullPeek('owner/repo', 63, null, detail, '', none);
    expect(peek?.key).toBe('repo#63');
    expect(peek?.state).toEqual({ label: 'Open', tone: 'open' });
    expect(peek?.meta.map(meta => [meta.label, meta.value])).toEqual([
      ['Author', 'riley'], ['Branch', 'riley/commit-backoff'], ['Checks', '2 of 3 pass'], ['Changes', '+21 −5 · 2 files'], ['Review', 'approved by sam'],
    ]);
    expect(peek?.body?.text).toBe('Replaces the linear retry delay.');
    expect(peek?.list?.label).toBe('Checks');
    expect(peek?.list?.rows.map(row => [row.text, row.tone, row.meta])).toEqual([['unit', 'open', '3m'], ['integration', 'danger', '6m'], ['lint', 'open', '40s']]);
    expect(peek?.open.label).toBe('Open in GitHub');
  });

  it('lists the commits pushed since the viewer’s review first', () => {
    const pushed = prDetail({ ...detail, recentActivity: [
      timelineActivity({ eventType: 'committed', body: 'Evict on commit\n\nlong text', timestamp: '2026-11-23T09:00:00Z' }),
      timelineActivity({ eventType: 'committed', body: 'Older commit', timestamp: '2026-11-20T09:00:00Z' }),
    ] });
    const peek = pullPeek('owner/repo', 63, pr({ repo: 'owner/repo', number: 63, reviewedAt: '2026-11-22T00:00:00Z' }), pushed, '', none);
    expect(peek?.list?.label).toBe('New commits');
    expect(peek?.list?.rows.map(row => row.text)).toEqual(['Evict on commit']);
  });

  it('shows its stored row alone until a detail read stores the rest, and nothing without either', () => {
    const peek = pullPeek('owner/repo', 7, pr({ repo: 'owner/repo', number: 7, draft: true, additions: 3, deletions: 1 }), null, '', none);
    expect(peek?.state).toEqual({ label: 'Draft', tone: 'muted' });
    expect(peek?.meta.map(meta => meta.label)).toEqual(['Author', 'Branch', 'Changes']);
    expect(peek?.body).toBeNull();
    expect(peek?.list).toBeNull();
    expect(pullPeek('owner/repo', 7, null, null, '', none)).toBeNull();
    expect(pullPeek('owner/repo', 7, null, prDetail({ mergedAt: '2026-11-20T00:00:00Z' }), '', none)?.state?.label).toBe('Merged');
  });
});

describe('An issue in the zoom', () => {
  it('lists the comments its last detail read kept', () => {
    const issue = { epicId: 'e', id: 1, number: 29, title: 'Snapshot ids missing', body: 'Older tables.', author: 'riley', authorAvatarUrl: '', htmlUrl: 'https://github.com/owner/repo/issues/29',
      labels: ['catalog', 'data'], assignees: [], commentCount: 2, createdAt: '2026-11-12T00:00:00Z', updatedAt: '2026-11-20T00:00:00Z' };
    const peek = issuePeek('owner/repo', 'w', issue, { repositoryId: 1, issueNumber: 29, currentType: null, availableTypes: [], refreshedAt: null, timeline: [
      { remoteId: 1, event: 'commented', actor: 'sam', timestamp: '2026-11-20T00:00:00Z', body: 'Dashboards read the 4 recent ones.', payload: timelineActivity().payload },
      { remoteId: 2, event: 'labeled', actor: 'sam', timestamp: '2026-11-20T00:00:00Z', body: null, payload: timelineActivity().payload },
    ] });
    expect(peek?.meta.map(meta => [meta.label, meta.value])).toEqual([['Author', 'riley'], ['Labels', 'catalog · data'], ['Opened', '12 Nov']]);
    expect(peek?.list).toEqual({ label: 'Comments · 2', rows: [expect.objectContaining({ text: 'sam: Dashboards read the 4 recent ones.' })] });
    expect(issuePeek('owner/repo', 'w', null, null)).toBeNull();
  });
});

describe('A Jira ticket in the zoom', () => {
  it('reads its status, people and links from the cached ticket', () => {
    const status = (name: string, category: string) => ({ id: name, name, category });
    const related = { id: '2', key: 'DATA-301', title: 'Snapshot id backfill', type: 'Story', status: status('Done', 'done'), priority: null, assignee: null };
    const detail = { issue: { id: '1', key: 'DATA-318', url: 'https://example.atlassian.net/browse/DATA-318', connectionId: 'c', cloudId: 'x', title: 'View cache correctness',
      body: 'Make view results cache-safe.', type: 'Story', status: status('In Progress', 'indeterminate'), assignee: { accountId: 'a', displayName: 'riley', avatarUrl: null },
      labels: [], priority: { id: 'p', name: 'High' }, parent: null, hasChildren: false, isEpic: false, updatedAt: '2026-11-24T00:00:00Z', completedAt: null, dueDate: null,
      task: { id: 't', workspaceId: 'w' }, workspace: null },
    links: [{ id: 'l', relation: 'blocks', issue: related }] } as unknown as JiraIssueDetail;
    const peek = jiraPeek(detail);
    expect(peek.state).toEqual({ label: 'In Progress', tone: 'run' });
    expect(peek.meta.map(meta => [meta.label, meta.value])).toEqual([['Assignee', 'riley'], ['Priority', 'High'], ['Type', 'Story']]);
    expect(peek.list?.rows.map(row => [row.text, row.meta])).toEqual([['DATA-301 Snapshot id backfill', 'blocks'], ['Agent task', 'agent']]);
    expect(peek.open.label).toBe('Open in Jira');
  });
});

describe('The zoom', () => {
  it('says how long a check took', () => {
    expect(took('2026-11-24T08:00:00Z', '2026-11-24T08:00:40Z')).toBe('40s');
    expect(took('2026-11-24T08:00:00Z', '2026-11-24T08:03:10Z')).toBe('3m');
    expect(took(null, '2026-11-24T08:00:40Z')).toBe('');
  });

  it('draws the head, facts, description and list, with its ways out', () => {
    const peek = pullPeek('owner/repo', 63, null, detail, '', none) as Peek;
    const html = renderToStaticMarkup(<ItemZoom peek={peek} on onClose={none} />);
    expect(html).toContain('aria-label="Pull request repo#63"');
    expect(html).toContain('title="Retry manifest commits on conflict"');
    expect(html).toContain('>Open</span>');
    expect(html).toContain('View in Changes');
    expect(html).toContain('title="Open in GitHub (outside ByteQuay)"');
    expect(html).toContain('title="Close (Esc)"');
    expect(html).toContain('>Checks</span>');
    expect(html.match(/role="listitem"/g)).toHaveLength(3);
  });
});
