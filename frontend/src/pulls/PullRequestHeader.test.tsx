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
import type { InlineReviewCommentDto, RelatedPullRequestDto } from '../types';
import { reviewDraftFixture, reviewFixture } from './agent-review/fixtures/review';
import { prDetail, pr as pull, timelineActivity } from './fixtures/pullRequest';
import { remotePullRequest } from './model';
import PullRequestHeader, { overviewActions, useDraftToggle } from './PullRequestHeader';
import { PullRequestWorkspaceProvider } from './PullRequestWorkspace';
import { PullDetailViews, SubmitReviewButton, waitingComments } from './PullsScreen';

const detail = (overrides: Parameters<typeof prDetail>[0] = {}) => prDetail({ repo: 'owner/repo', number: 42, title: 'Keep the draft when switching tabs', state: 'open',
  author: 'riley', baseRef: 'main', headRef: 'fix/keep-draft', viewerCanWrite: true, ...overrides });
const related = (relation: RelatedPullRequestDto['relation'], number: number): RelatedPullRequestDto => ({ relation, direction: null, repo: 'owner/repo', task: null,
  pullRequest: { number, title: `Pull request ${number}`, state: 'open', draft: false, checks: null, body: null } });
function markup(props: Partial<ComponentProps<typeof PullRequestHeader>> = {}): string {
  const value = props.detail === undefined ? detail() : props.detail;
  return renderToStaticMarkup(<PullRequestHeader pr={value === null ? pull({ repo: 'owner/repo', number: 42, title: 'Stored title' }) : remotePullRequest(value)} compact={false} task={null}
    related={{ items: [] }} onPickRelated={() => {}} refreshing={false} onRefresh={async () => {}} onDetailUpdate={() => {}} {...props} detail={value} />);
}

afterEach(() => { vi.unstubAllGlobals(); });

describe('the header of a pull request', () => {
  it('names it once, then its state, author, repository, branches and checks on one line', () => {
    const check = { remoteId: 1, name: 'build', status: 'completed', conclusion: 'success', detailsUrl: null, source: null, startedAt: null, completedAt: null };
    const html = markup({ detail: detail({ checkRuns: [{ ...check, category: 'successful' }, { ...check, remoteId: 2, category: 'failing' }] }) });
    expect(html.match(/<h1/g)).toHaveLength(1);
    expect(html).toContain('>Keep the draft when switching tabs</span><span class="work-head__number"> #42</span></h1>');
    const facts = html.slice(html.indexOf('work-head__facts'));
    const places = ['data-state="open"', 'riley', 'owner/repo', '<code>main</code>', 'fix/keep-draft', 'title="1 failed, 1 passed"'].map(part => facts.indexOf(part));
    expect(places).toEqual([...places].sort((left, right) => left - right));
    expect(places).not.toContain(-1);
    expect(facts).toContain('aria-label="Copy branch name fix/keep-draft"');
  });

  it('shows the stored title while the rest is read, and Queued while it waits to merge', () => {
    expect(markup({ detail: null })).toContain('>Stored title</span>');
    expect(markup({ detail: detail({ recentActivity: [timelineActivity({ eventType: 'added_to_merge_queue' })] }) })).toMatch(/data-slot="state-badge"[^>]*>.*?Queued<\/span>/);
  });

  it('opens the workspace on screen from the repository only when that workspace watches it', () => {
    const value = detail();
    const header = (repository: string) => renderToStaticMarkup(<PullRequestWorkspaceProvider workspaceId="workspace" repository={repository}>
      <PullRequestHeader pr={remotePullRequest(value)} detail={value} compact task={null} related={{ items: [] }} onPickRelated={() => {}} refreshing={false}
        onRefresh={async () => {}} onDetailUpdate={() => {}} /></PullRequestWorkspaceProvider>);
    const link = 'title="Open the owner/repo workspace"';
    expect(header('OWNER/REPO')).toContain(link);
    expect(header('other/repo')).not.toContain(link);
  });

  it('says where the work came from only when there is something to say', () => {
    expect(markup()).not.toContain('rel-chip');
    const html = markup({ detail: detail({ body: 'Fixes #7' }), related: { items: [related('THIS', 42), related('LINKED', 9)] } });
    expect(html).toContain('aria-label="Related work: #7, 2 pull requests"');
  });

  it('folds either side with its own icon, which says what a press does', () => {
    const html = markup({ panes: { task: { shown: false, status: 'running', onToggle: () => {} }, pull: { shown: true } } });
    expect(html).toContain('aria-label="Show the task" title="Show the task" aria-pressed="false"');
    expect(html).toContain('class="slate-wstatus work-head__status" data-status="running"');
    expect(html).toMatch(/aria-label="The pull request" title="The pull request" aria-pressed="true" aria-disabled="true"/);
    expect(markup({ panes: { task: { shown: false, disabled: 'No task yet' }, pull: { shown: true } } })).toMatch(/aria-label="No task yet"[^>]* disabled=""/);
  });

  it('offers what can be done to the pull request itself', () => {
    expect(overviewActions('Draft', true, false)).toEqual(['draft']);
    expect(overviewActions('Open', true, false)).toEqual(['draft']);
    expect(overviewActions('Closed', true, false)).toEqual([]);
    expect(overviewActions('Draft', false, false)).toEqual([]);
    expect(overviewActions('Merged', true, true)).toEqual(['learn', 'replay']);
    expect(overviewActions('Closed', true, true)).toEqual(['learn']);
  });

  it.each([true, false])('switches the draft state and applies it before refreshing (draft: %s)', async draft => {
    const markPrReadyForReview = vi.fn(async () => {});
    const convertPrToDraft = vi.fn(async () => {});
    const onDetailUpdate = vi.fn();
    const onRefresh = vi.fn(async () => { expect(onDetailUpdate).toHaveBeenCalledOnce(); });
    vi.stubGlobal('window', { bridge: { markPrReadyForReview, convertPrToDraft } });
    const captured: { click?: () => void; label?: string } = {};
    function Capture() {
      const view = useDraftToggle({ ...detail(), draft }, onDetailUpdate, onRefresh);
      captured.click = view.choice.run;
      captured.label = view.choice.label;
      return null;
    }
    renderToStaticMarkup(<Capture />);
    expect(captured.label).toBe(draft ? 'Ready for review' : 'Convert to draft');
    captured.click?.();
    await vi.waitFor(() => expect(onRefresh).toHaveBeenCalledOnce());
    expect(draft ? markPrReadyForReview : convertPrToDraft).toHaveBeenCalledWith('owner/repo', 42);
    expect(draft ? convertPrToDraft : markPrReadyForReview).not.toHaveBeenCalled();
    const [, , update] = onDetailUpdate.mock.calls[0];
    expect(update({ ...detail(), draft }).draft).toBe(!draft);
  });
});

describe('the views under the header', () => {
  const views = (props: Partial<ComponentProps<typeof PullDetailViews>> = {}) => renderToStaticMarkup(<PullDetailViews pr={remotePullRequest(detail())} tab="overview" onTab={() => {}} {...props} />);
  const comment: InlineReviewCommentDto = { path: 'a.java', body: 'Please simplify this', line: 18, side: 'RIGHT', startLine: null, startSide: null, commitId: 'head-sha' };

  it('names each view and keeps the next action at their end', () => {
    const html = views({ next: <button type="button">Review</button> });
    expect(html).toContain('role="tablist" aria-label="Pull request views"');
    expect(html).toContain('aria-selected="true" aria-label="Pull request #42"');
    for (const view of ['Changes', 'Summary', 'Code']) expect(html).toContain(`aria-selected="false" aria-label="${view}"`);
    expect(html).toContain('<div class="pull-detail__next"><button type="button">Review</button></div>');
    expect(views()).not.toContain('pull-detail__next');
    expect(views({ tab: 'code', codeAvailable: false })).toContain('aria-label="Code" aria-disabled="true" title="Watch this repository to explore its code"');
  });

  it('keeps a review with no comments beside the diff tools', () => {
    expect(views({ submit: <button type="button">Submit review</button> })).not.toContain('Submit review');
    expect(views({ tab: 'files', submit: <button type="button">Submit review</button> })).toMatch(/pull-detail__changes-toolbar"><\/div><button type="button">Submit review/);
  });

  it('keeps task utilities among the tabs', () => {
    const html = views({ tab: null, agentTab: <button type="button" aria-pressed="true">Subagents 2</button> });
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
    expect(button([])).toContain('data-variant="outline"');
  });
});
