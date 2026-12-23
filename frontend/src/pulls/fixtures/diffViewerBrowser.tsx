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
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import { assert, settle, until } from '../../fixtures/harness';
import type { DiffFileDto } from '../../types';
import { DiffViewer, type AgentReviewProjection } from '../PullChanges';
import { reviewDraftFixture, reviewFixture } from '../agent-review/fixtures/review';
import { errorMessage } from '../../errorMessage';
import { pr, timelineActivity, timelineComment } from './pullRequest';

export async function run(): Promise<{ name: string; error?: string }[]> {
  return [...await runLayout(), ...await runFindingNavigation(), ...await runReviewComments()];
}

async function runLayout(): Promise<{ name: string; error?: string }[]> {
  const name = 'Portal controls and layout-specific file-tree choices survive refresh and hidden tabs';
  const host = document.createElement('div');
  const header = document.createElement('header');
  document.body.append(header, host);
  const root = createRoot(host);
  let files: DiffFileDto[] = ['first.ts', 'second.ts'].map(filename => ({
    filename, status: 'modified', additions: 1, deletions: 1, patch: '@@ -1 +1 @@\n-old\n+new',
  }));
  let expanded = false;
  let toolbarTarget: HTMLElement | null = null;
  let toolbarVisible = true;
  let sourceClicks = 0;
  const render = () => flushSync(() => root.render(<DiffViewer files={files}
    defaultTreeOpen={expanded} toolbarTarget={toolbarTarget} toolbarVisible={toolbarVisible}
    toolbarStart={<button aria-label="Choose source" onClick={() => { sourceClicks++; }}>Choose source</button>} />));
  const treeOpen = () => host.querySelector('nav[aria-label="Changed files"]') !== null;
  const click = async (selector: string) => {
    const button = (toolbarTarget ?? host).querySelector<HTMLButtonElement>(selector);
    assert(button !== null, `Missing ${selector}`);
    button.click();
    await settle();
  };
  const refresh = async () => { files = files.map(file => ({ ...file })); render(); await settle(); };
  try {
    render();
    assert(!treeOpen() && host.querySelector('.pull-changes__toolbar') !== null,
      'The compact view must start folded and render inline without a header target');
    assert(host.querySelectorAll('.pull-diff-code').length === 2, 'Small diffs must retain their expanded file bodies');
    toolbarTarget = header;
    render();
    assert(header.querySelectorAll('.pull-changes__toolbar').length === 1
      && host.querySelector('.pull-changes__toolbar') === null,
    'Providing a target must move the toolbar into that header without duplicating it');
    await click('button[aria-label="Choose source"]');
    assert(sourceClicks === 1, 'The supplied toolbar control must remain interactive in the portal');

    expanded = true;
    render();
    assert(treeOpen(), 'Entering an expanded view must open its file tree by default');
    expanded = false;
    render();
    assert(!treeOpen(), 'Returning to compact must restore its folded default');
    await click('.pull-changes__files-toggle');
    await refresh();
    assert(treeOpen(), 'Refreshing files must retain the compact view manual open choice');
    expanded = true;
    render();
    assert(treeOpen(), 'An untouched expanded view must still use its open default');
    await click('.pull-changes__files-toggle');
    await refresh();
    assert(!treeOpen(), 'Refreshing files must retain the expanded view manual closed choice');
    expanded = false;
    render();
    assert(treeOpen(), 'Leaving expanded view must restore the independent compact choice');
    expanded = true;
    render();
    assert(!treeOpen(), 'Re-entering expanded view must restore its independent manual choice');

    await click('.pull-changes__bulk-toggle');
    assert(host.querySelector('.pull-diff-code') === null, 'The portaled collapse control must still operate on the diff');
    toolbarVisible = false;
    render();
    assert(header.childElementCount === 0 && host.querySelector('.pull-changes__toolbar') === null,
      'Hiding a kept tab must remove its toolbar from the shared header and the body');
    toolbarVisible = true;
    render();
    assert(header.querySelectorAll('.pull-changes__toolbar').length === 1
      && host.querySelector('.pull-diff-code') === null && !treeOpen(),
    'Showing the tab must restore one toolbar while preserving file and tree choices');
    toolbarTarget = null;
    render();
    assert(header.childElementCount === 0 && host.querySelector('.pull-changes__toolbar') !== null,
      'Removing the target must clean the old header and restore inline controls');

    const patch = `@@ -0,0 +1,300 @@\n${Array.from({ length: 300 }, (_, index) => `+line ${index}`).join('\n')}`;
    files = Array.from({ length: 13 }, (_, index) => ({ filename: `File${index}.ts`, status: 'added', additions: 300, deletions: 0, patch }));
    render(); await settle();
    assert(host.querySelectorAll('[data-diff-row]').length === 300, 'A large patch workload must initially render only the selected file');
    await click('.pull-changes__files-toggle');
    await click('button[aria-label^="File12.ts,"]');
    assert(host.querySelectorAll('.pull-diff-code').length === 1
      && host.querySelector('[data-file-card="File12.ts"] .pull-diff-code') !== null,
    'Picking a collapsed file must mount its patch and release the previous patch');
    await click('button[aria-label="Expand all file diffs"]');
    assert(host.querySelectorAll('[data-diff-row]').length === 3900, 'Explicitly expanding all files must still reveal every changed line');
    await click('button[aria-label="Collapse all file diffs"]');
    assert(host.querySelector('.pull-diff-code') === null, 'All patches remain collapsible after expansion');
    return [{ name }];
  }
  catch (error) { return [{ name, error: errorMessage(error) }]; }
  finally { flushSync(() => root.unmount()); host.remove(); header.remove(); }
}

async function runFindingNavigation(): Promise<{ name: string; error?: string }[]> {
  const name = 'Old findings open their inline or file-end cards on the current diff';
  const host = document.createElement('div');
  document.body.append(host);
  let root = createRoot(host);
  const patch = `@@ -0,0 +1,300 @@\n${Array.from({ length: 300 }, (_, index) => `+line ${index + 1}`).join('\n')}`;
  let files: DiffFileDto[] = Array.from({ length: 13 }, (_, index) => ({
    filename: `File${index}.ts`, status: 'added', additions: 300, deletions: 0, patch,
  }));
  const base = reviewFixture();
  const finding = { ...base.findings[0], path: 'File12.ts', side: 'RIGHT' as const, startLine: 290, endLine: 290,
    range: 'R290', excerpt: ['line 290'], state: 'RESOLVED' as const, validatedHeadSha: 'old-head' };
  let projection: AgentReviewProjection = { review: { ...base, findings: [finding] }, viewer: null, headSha: 'new-head',
    navigation: null, onReviewChange: () => {}, onOpenInReview: () => {} };
  const render = () => flushSync(() => root.render(<DiffViewer files={files} agentReview={projection} />));
  const navigate = async (token: number) => {
    projection = { ...projection, navigation: { findingId: finding.id, path: finding.path, side: finding.side,
      startLine: finding.startLine, endLine: finding.endLine, token } };
    render(); await settle();
    await until(() => {
      const card = host.querySelector<HTMLElement>('[data-finding-id]');
      const scroll = host.querySelector('.pull-changes__scroll');
      if (!card || !scroll) return false;
      const offset = card.getBoundingClientRect().top - scroll.getBoundingClientRect().top;
      return Math.abs(offset - 96) < 1 && card.querySelector('details')?.open === true;
    }, 'Navigation must open the resolved card and scroll it into view');
    assert(!host.textContent?.includes('This finding does not match'), 'An old revision must not produce a navigation error');
  };
  try {
    render(); await settle();
    const scroll = host.querySelector<HTMLElement>('.pull-changes__scroll');
    assert(scroll !== null, 'The diff must mount its scroll container');
    // Short enough that a card at the very end of the diff can still scroll up to the navigation offset.
    scroll.style.height = '240px';
    scroll.style.overflow = 'auto';
    assert(host.querySelector('[data-finding-id]') === null, 'The finding starts in an unmounted file in a large diff');
    await navigate(1);
    assert(host.querySelector('[data-finding-id]')?.closest('tr.is-review-finding') !== null
      && host.querySelectorAll('.is-review-target').length === 1, 'Unchanged saved code must anchor and highlight the old finding inline');
    scroll.scrollTo({ top: 0, behavior: 'instant' });
    projection = { ...projection, review: { ...projection.review, findings: [{ ...finding }] } };
    render(); await settle();
    assert(Math.abs(scroll.scrollTop) < 1, `Refreshing the review must not repeat an old navigation request (scroll top ${scroll.scrollTop})`);
    const painted = () => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(done))));
    files = files.map(file => ({ ...file }));
    render(); await painted(); await settle();
    assert(Math.abs(scroll.scrollTop) < 1, `Neither must a reloaded diff (scroll top ${scroll.scrollTop})`);
    flushSync(() => root.unmount());
    root = createRoot(host);
    render(); await painted(); await settle();
    assert(host.querySelector('[data-finding-id]') === null, 'Coming back to Changes must not open the old finding’s file again');
    const again = host.querySelector<HTMLElement>('.pull-changes__scroll');
    assert(again !== null, 'The diff must mount its scroll container again');
    again.style.height = '240px';
    again.style.overflow = 'auto';

    files = files.map(file => file.filename === finding.path ? { ...file, patch: patch.replace('+line 290\n', '+changed code\n') } : file);
    await navigate(2);
    assert(host.querySelector('[data-finding-id]')?.closest('[aria-label="Review findings outside the visible lines"]') !== null
      && host.querySelector('.is-review-target') === null, 'Changed code must move the card below its file without highlighting the old line');
    assert(host.querySelector('[data-finding-id] .is-excerpt')?.textContent?.includes('line 290') === true,
      'The fallback card must retain the reviewed code');

    files = files.filter(file => file.filename !== finding.path);
    await navigate(3);
    assert(host.querySelector('[data-finding-id]')?.closest('[aria-label="Review findings on files outside this diff"]') !== null,
      'Navigation must still reach the card if its file leaves the diff');
    return [{ name }];
  }
  catch (error) { return [{ name, error: errorMessage(error) }]; }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

async function runReviewComments(): Promise<{ name: string; error?: string }[]> {
  const name = 'Review comments: one card per posted finding, a list, a stepper and resolved checks';
  const host = document.createElement('div');
  document.body.append(host);
  const root = createRoot(host);
  const originalBridge = window.bridge;
  Object.defineProperty(window, 'bridge', { configurable: true, value: { getUserProfile: async () => ({ login: 'alex-kim', avatarUrl: null }) } });
  const path = 'src/Cache.java';
  const files: DiffFileDto[] = [{ filename: path, status: 'modified', additions: 6, deletions: 0,
    patch: `@@ -0,0 +1,6 @@\n${Array.from({ length: 6 }, (_, index) => `+line ${index + 1}`).join('\n')}` }];
  const base = reviewFixture();
  const posted = { ...base.findings[0], path, side: 'RIGHT' as const, startLine: 3, endLine: 3, range: 'R3', excerpt: ['line 3'], walkthrough: 'Step one.' };
  const mine = { ...base.findings[1], path, side: 'RIGHT' as const, startLine: 5, endLine: 5, range: 'R5', excerpt: ['line 5'] };
  const review = { ...base, findings: [posted, mine], messages: [], draft: reviewDraftFixture({ items: [{ id: 'item-1', replyToCommentId: null,
    source: 'AGENT_FINDING', findingId: posted.id, findingRevision: posted.revision, commitId: null, path, side: 'RIGHT', line: 3, startLine: null,
    body: posted.body, included: true, published: true, publication: { state: 'PUBLISHED', remoteReviewId: 1, remoteCommentId: 501, url: null, at: posted.updatedAt } }] }) };
  const thread = (remoteId: number, line: number, resolved: boolean, body: string) => timelineActivity({ remoteId },
    { path, line, startLine: null, side: 'RIGHT', resolved, comments: [timelineComment({ remoteId: remoteId * 100 + 1, body })] });
  const opened: string[] = [];
  const reviewThreads = { activities: [thread(5, 3, false, 'Use replace here.'), thread(6, 1, true, 'Invalidate first.')], pr: pr({}),
    unavailable: false, onRefresh: async () => {}, onDetailUpdate: () => {} };
  const at = (key: string) => host.querySelector<HTMLElement>(`[data-comment-key="${key}"]`);
  const button = (selector: string) => {
    const value = host.querySelector<HTMLButtonElement>(selector);
    assert(value !== null, `Missing ${selector}`);
    return value;
  };
  const click = async (selector: string) => { button(selector).click(); await settle(); };
  const step = () => host.querySelector('.pull-changes__comment-count')?.textContent?.trim();
  try {
    flushSync(() => root.render(<DiffViewer files={files} reviewThreads={reviewThreads}
      agentReview={{ review, viewer: null, navigation: null, onReviewChange: () => {}, onOpenInReview: id => { opened.push(id); } }} />));
    await settle();
    assert(at(`finding:${posted.id}`) === null && host.querySelectorAll(`[data-finding-id="${posted.id}"]`).length === 1,
      'A posted finding must be drawn once, as the GitHub thread it became');
    const origin = button('[data-comment-key="thread:5"] .pull-diff-origin');
    assert(origin.textContent === `From your review ${posted.label}`, `The thread must say which finding it came from: ${origin.textContent}`);
    origin.click(); await settle();
    assert(opened.join() === posted.id && at('thread:5')?.querySelector('details')?.open === true, 'The chip must open the finding without folding the thread');
    assert(at('thread:5')?.querySelector('.pull-diff-notes > summary')?.textContent?.includes('Private notes') === true,
      'The finding’s walkthrough must fold under Private notes on its thread');
    assert(at(`finding:${mine.id}`)?.classList.contains('is-private-finding') === true, 'A finding not on GitHub must look like the viewer’s own');

    assert(at('thread:6') === null, 'A resolved thread must take no row');
    await click('.pull-diff-code__resolved[aria-label="Show 1 resolved comment on line 1"]');
    assert(at('thread:6')?.querySelector('details')?.open === true, 'The check on its line must show the resolved thread open');
    await click('.pull-diff-code__resolved[aria-label="Hide 1 resolved comment on line 1"]');
    assert(at('thread:6') === null, 'The check must hide it again');
    assert(host.querySelector('.pull-diff-file__comments')?.textContent?.includes('2 open') === true, 'The file must say how many comments are open');
    await click('.pull-diff-file__comments > button');
    assert(at('thread:6') !== null, 'Show resolved must show the file’s resolved comments');
    await click('.pull-diff-file__comments > button');
    assert(at('thread:6') === null, 'Hide resolved must take them off again');

    assert(step() === '2 open', `The stepper must count open comments: ${step()}`);
    await click('button[aria-label="Next comment"]');
    await until(() => step() === '1 of 2 open' && at('thread:5')?.classList.contains('is-current-comment') === true,
      'Next must go to the first open comment and mark it');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'n', bubbles: true })); await settle();
    assert(step() === '2 of 2 open' && at(`finding:${mine.id}`)?.classList.contains('is-current-comment') === true, 'N must go to the next open comment');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'N', shiftKey: true, bubbles: true })); await settle();
    assert(step() === '1 of 2 open', 'Shift N must go back');

    await click('.pull-changes__comment-count');
    assert(host.querySelector('nav[aria-label="Review comments"]') !== null && host.querySelectorAll('.pull-comment-list__row').length === 2,
      'The count must open the comment list on its open comments');
    await click('.pull-comment-list__filters button:nth-child(2)');
    const rows = host.querySelectorAll<HTMLButtonElement>('.pull-comment-list__row');
    assert(rows.length === 1 && rows[0].textContent?.includes('Invalidate first.') === true, 'Resolved must list only the resolved thread');
    rows[0].click(); await settle();
    assert(at('thread:6')?.classList.contains('is-current-comment') === true && step() === '1 of 1 resolved',
      'Picking a resolved comment must show it in place and step through the resolved list');
    return [{ name }];
  }
  catch (error) { return [{ name, error: errorMessage(error) }]; }
  finally { flushSync(() => root.unmount()); host.remove(); Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge }); }
}
