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
import type { ComponentProps } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it, vi } from 'vitest';
import { exactTime } from '@shifting/ui/displayText';
import Avatar from '../Avatar';
import { deadline, runBrowserFixture } from '../fixtures/browserFixture';
import { DiffViewer } from '../pulls/PullChanges';
import type { GitCommitDto } from '../types';
import HistoryView, { nextCommitRenderLimit } from './HistoryView';

describe('workspace commit history', () => {
  it('clears the previous commit diff when the next read fails and recovers after refresh', async () => {
    expect(await runBrowserFixture<string>({
      prefix: 'shifting-history-diff-', entry: 'src/commits/fixtures/historyDiffBrowser.tsx', global: 'HistoryDiffTests',
    })).toBe('Failed commit reads never show another commit’s files and refresh retries the selected commit');
  }, deadline(40_000));

  it('shows the empty state without range controls or hints', () => {
    const html = history();

    expect(html).toContain('No commits on this ref.');
    expect(html).not.toContain('select range');
    expect(html).not.toContain('SHA not on this branch');
    expect(html).not.toContain('Click a commit to see its diff');
  });

  it('hides commits the toolbar search does not match', () => {
    const html = history({ commits: [commit({ authorAvatarUrl: null, committerAvatarUrl: null })], filter: 'kafka' });

    expect(html).toContain('No commits match “kafka”.');
    expect(html).not.toContain('cmt-commit-row');
  });

  it('renders commit history in scroll-loaded batches', () => {
    const commits = Array.from({ length: 51 }, (_, index) => commit({
      sha: `commit-${index}`, title: `Commit ${index}`, authorAvatarUrl: null, committerAvatarUrl: null,
    }));
    const render = (checked: ReadonlySet<string>, filter?: string) => history({ commits, checked, filter });
    const html = render(new Set());

    expect(html).toContain('width:400px');
    expect(html).toContain('flex-basis:400px');
    expect(html).toContain('title="51 commits">51</span>');
    expect(html).toContain('Showing 50 of 51 commits · scroll to load more');
    expect(html).toContain('Commit 49');
    expect(html).not.toContain('Commit 50');
    expect(render(new Set(['commit-50']))).toContain('Commit 50');
    expect(render(new Set(['commit-50']), 'Commit')).toContain('Commit 50');
  });

  it('loads one more commit batch near the bottom', () => {
    expect(nextCommitRenderLimit(50, 50, 120, 239)).toBe(100);
    expect(nextCommitRenderLimit(50, 50, 120, 240)).toBe(50);
    expect(nextCommitRenderLimit(100, 100, 120, 0)).toBe(120);
    expect(nextCommitRenderLimit(120, 120, 120, 0)).toBe(120);
    expect(nextCommitRenderLimit(100, 50, 120, 0)).toBe(100);
  });

  it('uses the pull-request diff viewer without review controls', () => {
    const html = renderToStaticMarkup(<DiffViewer files={[{
      filename: 'src/App.java',
      status: 'modified',
      additions: 1,
      deletions: 1,
      patch: '@@ -1 +1 @@\n-old\n+new',
    }]} />);

    expect(html).toContain('pull-changes__files-toggle');
    expect(html).not.toContain('class="pull-file-tree"');
    expect(html).toContain('pull-diff-file');
    expect(html).not.toContain('pull-file-tree__resize');
    expect(html).not.toContain('Leave a review comment');
    expect(html).not.toContain('Add to review');
  });

  it('shows the message of a commit that has one, a long one with its first lines', () => {
    const render = (body: string) => history({ commits: [commit({ body, author: 'percy-r', committer: 'percy-r',
      authoredAt: '2026-09-20T10:00:00Z', committedAt: '2026-09-20T10:00:00Z' })] });

    const short = render('Why this change\n\nBecause the old one was wrong.');
    expect(short).toContain('<p class="cmt-head__body">Why this change\n\nBecause the old one was wrong.</p>');
    expect(short).not.toContain('cmt-head__more');

    // All of it is on the page, so Find reaches what the fold hides from the eye.
    const long = render('One\nTwo\nThree\nFour');
    expect(long).toContain('<p class="cmt-head__body is-short">One\nTwo\nThree\nFour</p>');
    expect(long).toContain('class="cmt-head__more" aria-expanded="false">More</button>');

    // Whitespace-only counts as no body.
    expect(render('')).not.toContain('cmt-head__body');
    expect(render('   \n  ')).not.toContain('cmt-head__body');
  });

  it('offers select-all and fold on each day header', () => {
    const html = history({ commits: [commit({ author: 'percy-r', committer: 'percy-r',
      authoredAt: '2026-09-20T10:00:00Z', committedAt: '2026-09-20T10:00:00Z' })] });

    expect(html).toContain('Select all commits on this day');
    expect(html).toContain('Hide the commits on this day');
    // Nothing is checked yet, so the day offers to fill rather than clear.
    // The day carries the same box as its rows, not an icon of one.
    expect(html).toContain('class="cmt-day-check"');
    expect(html).toContain('type="checkbox"');
    expect(html).not.toContain('lucide-square');
    // The day starts open, so the chevron points down and the rows are rendered.
    expect(html).toContain('lucide-chevron-down');
    expect(html).toContain('aria-expanded="true"');
    expect(html).toContain('cmt-commit-row');
  });

  it('says a commit in two lines, with the number of its pull request as the way there', () => {
    const authorAvatarUrl = `/api/avatars/${'a'.repeat(64)}`;
    const committerAvatarUrl = `/api/avatars/${'b'.repeat(64)}`;
    const html = history({ commits: [commit({ title: 'Improve commit browsing (#42)', author: 'percy-r', authorAvatarUrl,
      committer: 'ezra-b', committerAvatarUrl, authoredAt: '2026-08-10T00:00:00Z', pullRequestNumber: 42, pullRequestTitle: 'Improve commit browsing' })],
    checked: new Set(['0123456789abcdef']) });

    // The number stands beside the title, not at its end too, and is the only jump.
    expect(html).toContain('>Improve commit browsing</button>');
    expect(html).toContain('aria-label="Open pull request #42">#42</button>');
    expect(html).not.toContain('cmt-commit-other');
    // The page can't read a kept picture by itself: the letter stands until main brings it.
    expect(html).not.toContain('/api/avatars/');
    expect(html).toContain('aria-label="percy-r" role="img">P</span>');
    expect(html).toContain('title="percy-r wrote it, ezra-b committed it">percy-r · committed by ezra-b</span>');
    expect(html).toContain('class="cmt-head__title">Improve commit browsing</h2>');
    expect(html).toContain('aria-label="Copy full commit SHA 0123456789abcdef"');
    expect(html).toContain('<button type="button" class="cmt-commit-sha"');
    expect(html).toContain('cmt-commit-row has-box is-selected is-viewed');
    expect(html).toContain('0123456');
  });

  it('shows the title of a pull request that says something else, and no host as the one who committed', () => {
    const html = history({ commits: [commit({ title: 'Read limits once (#42)', committer: 'GitHub', pullRequestNumber: 42, pullRequestTitle: 'Speed up the scheduler' })] });

    expect(html).toContain('class="cmt-commit-other" title="Speed up the scheduler">Speed up the scheduler</span>');
    expect(html).toContain('>example-author</span>');
    expect(html).not.toContain('committed by');
  });

  it('shows every box once a commit is picked', () => {
    const commits = [commit({ authorAvatarUrl: null })];
    expect(history({ commits })).toContain('class="cmt-commit-list"');
    expect(history({ commits, checked: new Set(['0123456789abcdef']) })).toContain('class="cmt-commit-list is-choosing"');
  });

  it('keeps yesterday’s committed day after midnight and shows the exact local time on hover', ({ onTestFinished }) => {
    onTestFinished(() => { vi.useRealTimers(); });
    vi.setSystemTime(new Date('2026-09-11T00:04:00'));
    const committedAt = new Date('2026-09-10T22:20:15');
    const html = history({ commits: [commit({ title: 'Separate the Git timestamps', authorAvatarUrl: null, committer: 'example-committer',
      committerAvatarUrl: null, authoredAt: '2026-08-13T10:00:00Z', committedAt: committedAt.toISOString() })] });

    expect(html).toContain('<span>Thu, Sep 10</span>');
    expect(html).not.toContain('Aug 13');
    expect(html).toContain('>1h</time>');
    expect(html).toContain(`title="${exactTime(committedAt)}"`);
    expect(html).not.toContain('Sep 11');
    expect(html).not.toContain('>28d</time>');
  });

  it('keeps the initial fallback in the avatar slot', () => {
    const html = renderToStaticMarkup(<Avatar login="" avatarUrl={null} size={14} />);

    expect(html).toContain('avatar--fallback');
    expect(html).toContain('width:14px');
    expect(html).toContain('height:14px');
    expect(html).toContain('>?</span>');
  });

  it('keeps commit avatars local when no cached image exists', () => {
    const render = (author: string) => history({ commits: [commit({ sha: 'fedcba9876543210', title: 'Keep history local', author,
      authorAvatarUrl: null, committer: author, committerAvatarUrl: null })] });

    const displayName = render('Example Author');
    expect(displayName).toContain('avatar--fallback');
    expect(displayName).not.toContain('github.com');

    const login = render('example-author');
    expect(login).toContain('avatar--fallback');
    expect(login).not.toContain('github.com');
    expect(login).toContain('<span class="cmt-commit-who">example-author</span>');
  });
});

function history(props: Partial<ComponentProps<typeof HistoryView>> = {}): string {
  return renderToStaticMarkup(<HistoryView workspaceId="workspace-id" branch="main" logRef="main" isUpstream={false}
    canRewrite commits={[]} loading={false} failure={null} onReadAgain={async () => {}} checked={new Set()} onChangeChecked={() => {}}
    onHistoryRewritten={() => {}} onOpenPullRequest={() => {}} {...props} />);
}

function commit(overrides: Partial<GitCommitDto> = {}): GitCommitDto {
  return { sha: '0123456789abcdef', title: 'Improve commit browsing', body: '', author: 'example-author', committer: 'example-author',
    authoredAt: '2026-08-22T00:00:00Z', committedAt: '2026-08-22T00:00:00Z', ...overrides };
}
