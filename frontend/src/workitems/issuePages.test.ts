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
import type { IssueCard, IssueCardPage } from './contracts';
import { appendNew, cardsOf, keepReading } from './issuePages';

const card = (id: number, title = `Issue ${id}`): IssueCard => ({
  id, number: id, title, body: '', author: 'mira-k', authorAvatarUrl: '', htmlUrl: `https://github.com/acme/web/issues/${id}`, labels: [], assignees: [],
  commentCount: 0, createdAt: '2026-08-21T10:00:00Z', updatedAt: '2026-08-21T10:00:00Z', epicId: `ISSUE:github.com:${id}`, workspaceId: 'web', repository: 'acme/web',
});
const page = (issues: IssueCard[]): IssueCardPage => ({ issues, page: 0, totalIssues: issues.length, hasMore: false, syncedAt: null });

describe('issue pages', () => {
  it('appends only the rows a next page adds', () => {
    expect(appendNew([card(7)], [card(7), card(8)]).map(value => value.id)).toEqual([7, 8]);
  });

  it('keeps the issue being read when a reread no longer lists it', () => {
    const current = page([card(8), card(7)]);
    const fresh = page([card(8, 'Renamed')]);
    const reading = (id: number | null) => (issue: IssueCard) => issue.id === id;

    expect(keepReading(current, fresh, reading(7)).issues.map(value => [value.id, value.title])).toEqual([[8, 'Renamed'], [7, 'Issue 7']]);
    expect(keepReading(current, fresh, reading(8))).toBe(fresh);
    expect(keepReading(current, fresh, reading(null))).toBe(fresh);
  });

  it('names the workspace and repository on every card of a workspace page', () => {
    const { workspaceId: _workspaceId, repository: _repository, ...issue } = card(7);
    const cards = cardsOf('web', { repositoryId: 1, repository: { owner: 'acme', repo: 'web' }, issues: [issue], page: 0, pageSize: 50, totalIssues: 1, hasMore: false, syncedAt: null });

    expect(cards.issues[0]).toMatchObject({ workspaceId: 'web', repository: 'acme/web', number: 7 });
  });
});
