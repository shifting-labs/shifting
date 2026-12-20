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
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { InlineReviewCommentDto } from '../types';
import { reviewDraftFixture, reviewFixture } from './agent-review/fixtures/review';
import { prDetail, pr as pull, timelineActivity } from './fixtures/pullRequest';
import { remotePullRequest } from './model';
import PullRequestHeader, { LineDelta, overviewActions, usePullStatus } from './PullRequestHeader';
import PullRequestViews from './PullRequestViews';
import { PullRequestWorkspaceProvider } from './PullRequestWorkspace';
import { SubmitReviewButton, waitingComments } from './PullsScreen';

const detail = (overrides: Parameters<typeof prDetail>[0] = {}) => prDetail({ repo: 'owner/repo', number: 42, title: 'Keep the draft when switching tabs', state: 'open',
  author: 'riley', baseRef: 'main', headRef: 'fix/keep-draft', viewerCanWrite: true, ...overrides });
function markup(props: Partial<ComponentProps<typeof PullRequestHeader>> = {}): string {
  const value = props.detail === undefined ? detail() : props.detail;
  return renderToStaticMarkup(<PullRequestHeader pr={value === null ? pull({ repo: 'owner/repo', number: 42, title: 'Stored title' }) : remotePullRequest(value)} beside compact={false} refreshing={false} onRefresh={async () => {}} onDetailUpdate={() => {}} {...props} detail={value} />);
}

afterEach(() => { vi.unstubAllGlobals(); });

describe('the header of a pull request', () => {
  it('names it once beside a task, between whose it is and where it stands', () => {
    const check = { remoteId: 1, name: 'build', status: 'completed', conclusion: 'success', detailsUrl: null, source: null, startedAt: null, completedAt: null };
    const html = markup({ detail: detail({ checkRuns: [{ ...check, category: 'successful' }, { ...check, remoteId: 2, category: 'failing' }] }) });
    expect(html.match(/<h1/g)).toHaveLength(1);
    expect(html).toContain('>Keep the draft when switching tabs</span><span class="work-head__number"> #42</span></h1>');
    const places = ['riley', 'owner/repo', '<h1', 'status-menu__button is-open', '>main</bdi>', 'fix/keep-draft', 'title="1 failed, 1 passed"'].map(part => html.indexOf(part));
    expect(places).toEqual([...places].sort((left, right) => left - right));
    expect(places).not.toContain(-1);
    expect(html).toContain('aria-label="Copy branch name fix/keep-draft"');
  });

  it('leads a page of its own with what it is at, its repository and its name, and leaves the title to the page', () => {
    const html = markup({ beside: false, views: <i>views</i>, details: { shown: false, status: 'running', onToggle: () => {} } });
    expect(html).not.toContain('<h1');
    expect(html).toMatch(/aria-label="Open pull request".*<span>repo<\/span>.*class="work-head__here" title="Keep the draft when switching tabs"/);
    expect(html).not.toContain('>owner<');
    expect(html).toContain('aria-label="Show details" title="Show details" aria-pressed="false"');
    expect(html).toContain('class="slate-wstatus work-head__status" data-status="running"');
    expect(html.indexOf('<i>views</i>')).toBeGreaterThan(html.indexOf('Show details'));
  });

  it('folds to one line of title beside a task once the page is scrolled', () => {
    const html = markup({ compact: true });
    expect(html).toContain('class="work-head is-beside is-compact"');
    expect(html).not.toContain('work-head__facts');
    expect(html).toContain('Keep the draft when switching tabs');
  });

  it('shows the stored title while the rest is read, and Queued while it waits to merge', () => {
    expect(markup({ detail: null })).toContain('>Stored title</span>');
    expect(markup({ detail: detail({ recentActivity: [timelineActivity({ eventType: 'added_to_merge_queue' })] }) })).toMatch(/status-menu__button is-queued"[^>]*>.*?Queued<\/span>/);
  });

  it('opens the workspace on screen from the repository only when that workspace watches it', () => {
    const value = detail();
    const header = (repository: string) => renderToStaticMarkup(<PullRequestWorkspaceProvider workspaceId="workspace" repository={repository}>
      <PullRequestHeader pr={remotePullRequest(value)} detail={value} beside compact={false} refreshing={false}
        onRefresh={async () => {}} onDetailUpdate={() => {}} /></PullRequestWorkspaceProvider>);
    const link = 'title="Open the owner/repo workspace"';
    expect(header('OWNER/REPO')).toContain(link);
    expect(header('other/repo')).not.toContain(link);
  });

  it('offers what can be done to the pull request itself', () => {
    expect(overviewActions('Open', true)).toEqual([]);
    expect(overviewActions('Merged', true)).toEqual(['learn', 'replay']);
    expect(overviewActions('Closed', true)).toEqual(['learn']);
    expect(overviewActions('Merged', false)).toEqual([]);
  });

  it('lets whoever may change the pull request give it another status, except a merged one', () => {
    const button = 'aria-label="Status: Open" aria-haspopup="menu"';
    expect(markup({ detail: detail({ viewerCanWrite: true }) })).toContain(button);
    expect(markup({ detail: detail({ viewerCanWrite: false, author: 'someone' }) })).not.toContain(button);
    expect(markup({ detail: detail({ viewerCanWrite: true, state: 'merged' }) })).toMatch(/<span class="status-menu__button is-merged">/);
  });

  it.each([
    ['open', false, 'draft', ['convertPrToDraft']],
    ['open', true, 'open', ['markPrReadyForReview']],
    ['open', false, 'closed', ['closePr']],
    ['closed', false, 'open', ['reopenPr']],
    ['closed', true, 'open', ['reopenPr', 'markPrReadyForReview']],
    ['closed', false, 'draft', ['reopenPr', 'convertPrToDraft']],
  ])('moves a pull request that is %s (draft: %s) to %s', async (state, draft, to, expected) => {
    const calls: string[] = [];
    const write = (name: string) => async (repo: string, number: number) => { calls.push(name); expect([repo, number]).toEqual(['owner/repo', 42]); };
    vi.stubGlobal('window', { bridge: Object.fromEntries(['convertPrToDraft', 'markPrReadyForReview', 'closePr', 'reopenPr'].map(name => [name, write(name)])) });
    let value = { ...detail(), state, draft };
    const onRefresh = vi.fn(async () => {});
    const captured: { set?: (choice: { id: string }) => void } = {};
    function Capture() {
      captured.set = usePullStatus(value, (_repo, _number, change) => { value = change(value) as typeof value; }, onRefresh).set;
      return null;
    }
    renderToStaticMarkup(<Capture />);
    captured.set?.({ id: to });
    await vi.waitFor(() => expect(onRefresh).toHaveBeenCalledOnce());
    expect(calls).toEqual(expected);
    expect(value).toMatchObject(to === 'closed' ? { state: 'closed' } : { state: 'open', draft: to === 'draft' });
  });
});

describe('the views under the header', () => {
  const views = (props: Partial<ComponentProps<typeof PullRequestViews>> = {}) => renderToStaticMarkup(<PullRequestViews tab="overview" changes="files" onTab={() => {}} {...props} />);
  const comment: InlineReviewCommentDto = { path: 'a.java', body: 'Please simplify this', line: 18, side: 'RIGHT', startLine: null, startSide: null, commitId: 'head-sha' };

  it('names each view with how much it holds, and ends in the lines changed', () => {
    const html = views({ counts: { overview: 24, changes: 0 }, end: <LineDelta additions={473} deletions={58} /> });
    expect(html).toContain('role="tablist" aria-label="Pull request views"');
    expect(html).toContain('aria-selected="true" aria-label="Overview"');
    expect(html).toContain('Overview<span class="work-count">24</span>');
    expect(html.match(/work-count/g)).toHaveLength(1);
    for (const view of ['Changes', 'Summary', 'Code']) expect(html).toContain(`aria-selected="false" aria-label="${view}"`);
    expect(html).toContain('<span>+473</span><span>−58</span>');
    expect(views({ tab: 'code', codeDisabled: 'Watch this repository to explore its code' })).toContain('aria-label="Code" aria-disabled="true" title="Watch this repository to explore its code"');
  });

  it('keeps a conversation\'s own tabs among the views where they share a row', () => {
    const html = views({ tab: null, children: <button type="button" aria-pressed="true">Subagents 2</button> });
    expect(html).toContain('>Subagents 2</button>');
    expect(html.match(/aria-selected="true"/g)).toBeNull();
  });

  it('counts promoted findings in Submit review alongside manual comments', () => {
    const promoted = reviewFixture({ draft: reviewDraftFixture({ items: [{ id: 'item-1', source: 'AGENT_FINDING', findingId: 'finding-1', findingRevision: 1,
      commitId: reviewFixture().findings[0].validatedHeadSha, path: 'a.java', side: 'RIGHT', line: 131, startLine: 118, body: 'text', included: true, published: false, publication: null }] }) });
    expect(waitingComments([], promoted)).toBe(1);
    expect(waitingComments([comment], null)).toBe(1);
    expect(waitingComments([], reviewFixture())).toBe(0);
    const button = (pendingComments: InlineReviewCommentDto[]) => renderToStaticMarkup(<SubmitReviewButton pr={remotePullRequest(detail())} detail={detail()} pendingComments={pendingComments} onReviewSubmitted={() => {}} />);
    expect(button([comment])).toContain('aria-label="Submit review, 1 pending review comment"');
    expect(button([comment])).toContain('data-variant="default"');
    expect(button([])).toContain('aria-label="Submit review"');
    expect(button([])).toContain('data-variant="default"');
  });
});
