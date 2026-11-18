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
import { pr } from '../pulls/fixtures/pullRequest';
import type { DoneItemDto, PullRequestDto } from '../types';
import { pullRequestItem } from './attention';
import { doneSummary, standupText } from './done';
import { myWorkItems, type WorkItem } from './work';

const TODAY = '2026-11-02';

function done(kind: DoneItemDto['kind'], title: string, number: number | null): DoneItemDto {
  return { kind, title, repo: number === null ? null : 'owner/trino', number, workspaceId: null, id: number === null ? 't1' : null, author: null, at: '2026-11-02T03:00:00Z' };
}

function mine(number: number, extra: Partial<PullRequestDto>): WorkItem[] {
  return myWorkItems({
    candidates: [pullRequestItem(pr({ repo: 'owner/trino', number, title: `Change ${number}`, author: 'me', state: 'open', ...extra }))],
    tasks: [], activity: {}, work: [], viewerLogin: 'me',
  });
}

function work(extra: Partial<WorkItem>): WorkItem {
  return {
    key: extra.title ?? '', source: 'local', label: '', title: '', updatedAt: '2026-11-02T00:00:00Z',
    target: { kind: 'WORK', workspaceId: 'ws1', repo: null, number: null, id: 'w1', connectionId: null, cloudId: null },
    task: null, running: null, prs: [], lane: 'progress', next: null, decision: null, keys: [], ended: null, repos: [], agents: [], ...extra,
  };
}

describe('stand-up notes', () => {
  it('lists what merged, what finished, what is in progress and what was reviewed', () => {
    const items = [
      done('MERGED', 'Fix the parser', 1234),
      done('APPROVED', 'Add a metric', 123),
      done('TASK_DONE', 'Investigate a flaky test', null),
      done('REVIEWED', 'Rename a column', 1236),
      done('CHANGES_REQUESTED', 'Drop a cache', 333),
      done('MERGED_BY_YOU', 'Bump a library', 99),
    ];
    const ticket = { source: 'jira' as const, label: 'ENG-1235', title: 'Support views', task: previewTask('ws1', 'task-1') };
    const inProgress = [
      ...mine(1235, { draft: true, ciStatus: 'FAILING' }),
      ...mine(1237, { requestedReviewers: ['ana'] }),
      work({ title: 'Write the design', task: previewTask('ws1', 'task-2') }),
      work({ ...ticket, prs: [{ repo: 'owner/trino', number: 234, title: 'Support views', state: 'draft', row: null, workspaceId: null, accountId: null }] }),
      // Nobody started it, someone else owns it, or all it delivered has ended: none of these is in progress.
      work({ source: 'jira', label: 'ENG-9', title: 'Untouched ticket' }),
      work({ source: 'issue', label: 'trino#7', title: 'Opened for others', authored: true }),
      work({ ...ticket, label: 'ENG-8', prs: [{ repo: 'owner/trino', number: 200, title: 'Done already', state: 'merged', row: null, workspaceId: null, accountId: null }] }),
    ];

    expect(standupText(TODAY, TODAY, items, inProgress)).toBe(`Today:
Merged:

* Fix the parser trino#1234

Done:

* Investigate a flaky test

Work in progress:

* Draft Change 1235 trino#1235
   * Making CI green
* Sent Change 1237 trino#1237
* Developing Write the design
* Draft Support views ENG-1235 trino#234

Reviewed:

* Approved Add a metric trino#123
* Rename a column trino#1236
* Requested changes on Drop a cache trino#333
* Merged Bump a library trino#99`);
  });

  it('names an earlier day and leaves out how things stand now', () => {
    const items = [done('MERGED', 'Fix the parser', 1234)];
    const inProgress = mine(1237, { requestedReviewers: ['ana'] });

    expect(standupText('2026-11-01', TODAY, items, inProgress)).toBe('Yesterday:\nMerged:\n\n* Fix the parser trino#1234');
    expect(standupText('2026-10-30', TODAY, [], inProgress)).toBe('Fri 30 Oct:\nNothing finished');
  });
});

describe('a span of finished work', () => {
  it('sums up what merged, what was reviewed, what closed and what was done, each pull request or issue a link', () => {
    const items: DoneItemDto[] = [
      { ...done('MERGED', 'Expose snapshot id in table metadata', 12), repo: 'owner/repo' },
      { ...done('APPROVED', 'Evict stale snapshot entries', 34), repo: 'owner/repo', author: 'riley' },
      { ...done('CHANGES_REQUESTED', 'Cache tag lookups per connection', 618), repo: 'owner/gateway', author: 'sam' },
      { ...done('ISSUE_CLOSED', 'Snapshot ids missing from the table metadata', 81), repo: 'owner/repo' },
      done('TASK_DONE', 'Write the storage plugin migration notes', null),
    ];
    expect(doneSummary('This week:', items)).toBe(`This week:
Merged:

* Expose snapshot id in table metadata [repo#12](https://github.com/owner/repo/pull/12)

Reviewed:

* Approved Evict stale snapshot entries [repo#34](https://github.com/owner/repo/pull/34)
* Requested changes on Cache tag lookups per connection [gateway#618](https://github.com/owner/gateway/pull/618)

Issues closed:

* Snapshot ids missing from the table metadata [repo#81](https://github.com/owner/repo/issues/81)

Done:

* Write the storage plugin migration notes`);
  });
});
