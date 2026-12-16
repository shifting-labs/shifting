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
import type { RecentRowDto } from '../types';
import { Row, splitLine } from './RecentPage';
import { split } from '../agents/fixtures/splitLink';

const row: RecentRowDto = {
  id: 'pr:owner/repository#30835@2026-08-28',
  type: 'PULL_REQUEST',
  itemKey: 'pr:owner/repository#30835',
  number: 30835,
  title: 'Fix memory blob cache caching partial content with stale length',
  repo: 'owner/repository',
  workspaceId: null,
  mine: true,
  touchedAt: new Date(2026, 7, 28, 14, 14).toISOString(),
  actedAt: new Date(2026, 7, 28, 14, 14).toISOString(),
  reason: 'PUSHED',
  reasonLabel: 'Pushed 2',
  htmlUrl: 'https://github.com/owner/repository/pull/30835',
  subtitle: 'ezra-b',
  snippet: 'Nested field ordering is resolved per split here.',
  textId: 'pr:owner/repository#30835:comment:1',
  pullRequest: { state: 'open', draft: false, queued: false },
};

function render(props: Partial<Parameters<typeof Row>[0]> = {}) {
  return renderToStaticMarkup(
    <Row row={row} change={undefined} open={false} onToggle={() => {}} onOpen={() => {}} {...props} />,
  );
}

describe('a stream row', () => {
  it('keeps the key outside the truncating span so it survives the ellipsis', () => {
    const markup = render();
    expect(markup).toContain('<span class="rc-row__text">Fix memory blob cache');
    expect(markup).toContain('<span class="rc-row__key">repository#30835</span>');
    // The key must not sit inside the element that ellipsises.
    expect(markup).not.toMatch(/rc-row__text">[^<]*#30835/);
  });

  it('leads with what you did and draws the PR icon by status regardless of ownership', () => {
    const markup = render();
    expect(markup).toContain('<span class="rc-row__verb">Pushed to</span>');
    expect(markup).toContain('title="Pushed 2: Fix memory blob cache');
    expect(markup).toContain('agt-pr-icon is-open rc-glyph');
    expect(render({ row: { ...row, mine: false } })).toContain('agt-pr-icon is-open rc-glyph');
    expect(markup).toContain('<span class="rc-row__who">you</span>');
  });

  it.each([
    [{ state: 'open', draft: false, queued: true }, 'queued', 'In merge queue', 'git-pull-request'],
    [{ state: 'open', draft: true, queued: false }, 'draft', 'Draft pull request', 'git-pull-request-draft'],
    [{ state: 'closed', draft: false, queued: true }, 'closed', 'Closed pull request', 'git-pull-request-closed'],
    [{ state: 'merged', draft: false, queued: true }, 'merged', 'Merged pull request', 'git-merge'],
  ] as const)('renders the current PR status %j with its own icon and label', (pullRequest, state, label, icon) => {
    const markup = render({ row: { ...row, pullRequest } });
    expect(markup).toContain(`agt-pr-icon is-${state} rc-glyph`);
    expect(markup).toContain(`aria-label="${label}"`);
    expect(markup).toContain(`lucide-${icon}`);
  });

  it('keeps the icon neutral when cached PR status is unavailable', () => {
    const markup = render({ row: { ...row, pullRequest: null, reason: 'MERGED', reasonLabel: 'Merged' } });
    expect(markup).toContain('agt-pr-icon rc-glyph');
    expect(markup).toContain('aria-label="Pull request status unknown"');
  });

  it('shows the author and the repository on the line under the title', () => {
    const markup = render({ row: { ...row, mine: false } });
    expect(markup).toContain('alt="ezra-b"');
    expect(markup).toContain('<span class="rc-row__who">ezra-b</span>');
    expect(markup).toContain('<span class="rc-row__where">owner/repository</span>');
    // Your own rows show your face beside "you" once the account is known.
    expect(render({ me: { login: 'viewer', avatarUrl: 'https://example.com/viewer.png' } as Parameters<typeof Row>[0]['me'] })).toContain('alt="viewer"');
  });

  it('shows no author face on a row whose subtitle is not a person', () => {
    // A commit's subtitle is its sha and a task's is its lane.
    const markup = render({ row: { ...row, type: 'COMMIT', number: null, mine: false, subtitle: 'a1b2c3d' } });
    expect(markup).toContain('<span class="rc-row__where">owner/repository</span>');
    expect(markup).not.toContain('a1b2c3d');
  });

  it('shows a ticket key beside the title and its site under it, without a GitHub number or avatar', () => {
    const markup = render({ row: { ...row, type: 'JIRA', number: null, repo: null, mine: false, subtitle: 'ENG-7 · example.atlassian.net' } });
    expect(markup).toContain('<span class="rc-row__key">ENG-7</span>');
    expect(markup).toContain('<span class="rc-row__where">example.atlassian.net</span>');
    expect(markup).not.toMatch(/#\d/);
    expect(markup).not.toContain('<img');
  });

  it('leads with what changed when something moved since the last look', () => {
    const markup = render({
      change: {
        itemKey: row.itemKey,
        moved: true,
        wantsYou: false,
        summary: '2 new replies and CI went red since you read it',
      },
    });
    expect(markup).toContain('owner/repository · 2 new replies and CI went red since you read it');
    expect(markup).toContain('class="rc-row__changed"');
  });

  it('expands in place to the text the user wrote, with a copy that never navigates', () => {
    const markup = render({ open: true });
    expect(markup).toContain('What you wrote');
    expect(markup).toContain('Nested field ordering is resolved per split here.');
    expect(markup).toContain('Copy this text');
    expect(markup).toContain('Open the thread');
  });

  it('offers a title copy instead of an empty link when the row has no URL', () => {
    const markup = render({ row: { ...row, htmlUrl: null } });
    expect(markup).toContain('Copy title');
    expect(markup).not.toContain('Copy link');
    expect(markup).not.toContain('Open in browser');
  });

  it('offers nothing to expand into when the user wrote nothing here', () => {
    // The row still opens the item on click; there is just no panel to show.
    const markup = render({ open: true, row: { ...row, snippet: null, textId: null } });
    expect(markup).not.toContain('rc-wrote');
    expect(markup).not.toContain('aria-expanded');
  });
});

describe('a split on a stream row', () => {
  it('names the link on the line under the title and offers Pin on a task', () => {
    const task: RecentRowDto = { ...row, id: 'task:fix@1', type: 'TASK', itemKey: 'task:fix', number: null, title: 'Fix time-zone parsing', workspaceId: 'ws',
      reason: 'READ', reasonLabel: 'Read', pullRequest: null };
    expect(splitLine([split], task)).toBe('split from Add date filters to export');
    expect(splitLine([split], { ...task, itemKey: 'task:parent' })).toBe('waits on Fix time-zone parsing (#915)');
    expect(splitLine([split], { ...row, number: 915 })).toBe('unblocks #812');
    expect(splitLine([], task)).toBeNull();
    const markup = renderToStaticMarkup(<Row row={task} change={undefined} link={splitLine([split], task)} open={false} onToggle={() => {}} onOpen={() => {}} />);
    expect(markup).toContain('split from Add date filters to export');
    expect(markup).toContain('aria-label="Pin Fix time-zone parsing"');
  });
});
