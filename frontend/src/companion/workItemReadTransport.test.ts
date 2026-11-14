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
import { expect, it } from 'vitest';
import { readProjection, readRoute } from './readTransport';
import { parseWorkItemRead } from './workItemReadTransport';

const work = { version: 1, generatedAt: 3, workspaceID: 'workspace', workItemID: 'work', title: 'Work', kind: 'DEVELOP', state: 'PLANNED', priority: 'NORMAL',
  revision: 7, updatedAt: 2, acceptanceCriteria: 'Criteria', completionRule: 'MERGED_DELIVERY', isEpic: false, source: { kind: 'local' },
  sourceLabel: 'Local work', sourceTitle: 'Work', sourceBody: '', sourceTruncated: false, author: null, labels: [], startAvailability: 'available',
  taskLinks: [], pullRequestLinks: [], contextLinks: [], epicID: null, blockedBy: [], truncated: false };

it('exports only bounded source-aware work detail using a fixed scoped route', () => {
  expect(parseWorkItemRead({ ...work, history: 'private', localPath: '/private/worktree' })).toEqual(work);
  expect(readRoute({ kind: 'workItem', workspaceID: 'workspace', workItemID: 'work' })).toBe('/read/workspaces/workspace/work-items/work');
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'workItem', workspaceID: 'workspace', workItemID: 'work' }, work), 'base64').toString())).toEqual(work);
  expect(() => readProjection({ kind: 'workItem', workspaceID: 'other', workItemID: 'work' }, work)).toThrow();
  expect(() => readProjection({ kind: 'workItem', workspaceID: 'workspace', workItemID: 'other' }, work)).toThrow();
});

it('preserves independently changing source identities and timestamps', () => {
  const issue = { kind: 'issue', issueID: 70, number: 7, updatedAt: 2000000000001 };
  expect(parseWorkItemRead({ ...work, source: issue })).toEqual({ ...work, source: issue });
  for (const source of [{ ...issue, updatedAt: 1.5 }, { ...issue, issueID: 0 }, { kind: 'jira', connectionID: 'connection', cloudID: 'cloud', issueID: '', updatedAt: 1 }]) {
    expect(() => parseWorkItemRead({ ...work, source })).toThrow();
  }
});

it('keeps the source author and labels within their bounds', () => {
  expect(parseWorkItemRead({ ...work, author: 'jules', labels: ['bug', 'crash'] })).toEqual({ ...work, author: 'jules', labels: ['bug', 'crash'] });
  expect(() => parseWorkItemRead({ ...work, labels: Array(17).fill('bug') })).toThrow();
  expect(() => parseWorkItemRead({ ...work, author: undefined })).toThrow();
});

it('rejects inconsistent start availability and oversized display sections', () => {
  for (const changed of [{ state: 'DONE' }, { state: 'DROPPED' }, { isEpic: true }, { source: null }, { revision: -1 },
    { taskLinks: [{ taskID: '11111111-1111-4111-8111-111111111111', state: 'OPEN', title: 'Existing' }] }, { acceptanceCriteria: 'a'.repeat(16385) },
    { contextLinks: Array.from({ length: 17 }, () => ({ workItemID: 'linked', title: 'Linked' })) }]) {
    expect(() => parseWorkItemRead({ ...work, ...changed })).toThrow();
  }
  const previous = { taskID: '11111111-1111-4111-8111-111111111111', state: 'COMPLETED', title: 'Earlier' };
  expect(parseWorkItemRead({ ...work, taskLinks: [previous] })).toEqual({ ...work, taskLinks: [previous] });
});
