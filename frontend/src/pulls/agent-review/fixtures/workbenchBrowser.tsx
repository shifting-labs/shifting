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
import type { AgentReviewDto, ReviewDraftItemDto } from '../contracts';
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../../fixtures/reactFixture';
import type { AgentTaskDto, Bridge } from '../../../types';
import { parseAgentTask } from '../../../agents/contracts';
import taskFixture from '../../../agents/fixtures/agent-contracts-v1.json';
import { textButton, element as fixtureElement, assert, changeInput, settle } from '../../../fixtures/harness';
import DevelopmentLearningPanel from '../../../agents/DevelopmentLearningPanel';
import { useLocalReviewThreads } from '../../local-review/useLocalReviewThreads';
import ReviewFindingCard from '../ReviewFindingCard';
import { useFindingActions } from '../useFindingActions';
import { findingReviewText } from '../model';
import { reviewDraftFixture, reviewFixture } from './review';
import WorktreeChanges from '../../code-tests/WorktreeChanges';
import type { WorktreeChangesDto } from '../../code-tests/contracts';
import { errorMessage } from '../../../errorMessage';
import '../../../css/base.css';
import '../../../css/markdown-editor.css';
import '../../../css/pulls.css';
import '../../../css/agent-review.css';
import '../../../css/review-summary.css';

const base = 'a'.repeat(40);
const head = 'b'.repeat(40);
const changes: WorktreeChangesDto = {
  branch: 'developer-branch', baseSha: base, headSha: head, baseLabel: 'main', scope: 'ALL', selectedCommit: null,
  sourceFingerprint: 'working-copy', truncated: false, staged: ['staged.ts'], unstaged: ['dirty.ts'], untracked: ['new.ts'],
  commits: [{ sha: head, parentSha: base, message: 'Handle missing configuration\n\nKeep the existing default.', author: 'Developer', authoredAt: null }],
  files: [{ filename: 'working.ts', status: 'modified', additions: 1, deletions: 1, patch: '@@ -1 +1 @@\n-old\n+new' }],
};

export async function run(): Promise<{ name: string; error?: string }[]> {
  const results: { name: string; error?: string }[] = [];
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:620px;height:700px;display:flex;flex-direction:column;background:white';
  const task: AgentTaskDto = { ...parseAgentTask(taskFixture.task), id: 'developer-task', state: 'OPEN', interactive: true,
    mutationClaim: null, checkoutRemovedAt: null, developmentContinuationUnfinished: false };
  const review = reviewFixture({ number: null, sourceTaskId: task.id, draft: null, pullRequest: null, messages: [] });
  const button = (label: string) => textButton(label, host, `Missing ${label}`);
  const offers = (label: string) => [...host.querySelectorAll('button, a')].some(item => item.textContent === label);
  // A finding's More menu is drawn only while open, and a disabled item leaves it open.
  const menuItem = async (label: string, card: ParentNode = host) => {
    if (card.querySelector('.sm-menu') === null) { fixtureElement<HTMLButtonElement>('[aria-label="More actions"]', card).click(); await settle(); }
    const found = [...card.querySelectorAll<HTMLButtonElement>('.sm-menu [role="menuitem"]')].find(item => item.textContent === label);
    assert(found !== undefined, `Missing ${label} in More actions`);
    return found;
  };
  const install = (bridge: Partial<Bridge>) => Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  const scenario = async (name: string, run: () => Promise<void>) => {
    try { await run(); results.push({ name }); }
    catch (cause) { results.push({ name, error: errorMessage(cause) }); }
    finally { flushSync(() => root.render(null)); }
  };
  try {
    await scenario('Starts a local reviewer for uncommitted work only after an explicit click', async () => {
      const starts: string[] = [];
      const scopes: string[] = [];
      install({ findTaskAgentReview: async () => null, readWorktreeChanges: async (_host, selection) => {
        scopes.push(selection?.scope ?? 'ALL'); return { ...changes, commits: [] }; },
        startTaskAgentReview: async (workspaceId, taskId) => { starts.push(`${workspaceId}/${taskId}`); return review; },
        subscribeAgentReview: async () => () => {}, getAgentReview: async () => review });
      function Summary() {
        const localReview = useLocalReviewThreads(null);
        return <DevelopmentLearningPanel task={task} repository="" refreshKey={0} refining={false} disabledReason={null} localReview={localReview}
          bridge={window.bridge} review={{ workspaceId: task.workspaceId, onNavigateToChanges: () => {} }} />;
      }
      flushSync(() => root.render(<Summary />));
      await settle();
      const scope = host.querySelector('.agr-task-review .sm-row > .sm-muted');
      assert(starts.length === 0 && scope?.textContent === `main → ${head.slice(0, 7)}`
        && scope.getAttribute('title') === 'Includes committed, staged, unstaged, and new files in this working copy.' && scopes[0] === 'ALL',
        'Opening Summary must include local edits without starting a review until the user clicks');
      const changed = fixtureElement('[aria-label="What changed"]', host);
      const start = button('Review changes');
      assert(start.closest('.agr-task-review .sm-row') !== null && !changed.contains(start)
        && (changed.compareDocumentPosition(start) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0, 'Review changes must sit in the Review row below What changed');
      start.click(); await settle();
      assert(Number(starts.length) === 1 && starts[0] === `${task.workspaceId}/${task.id}`, 'Review must target the source developer task');
      assert(host.querySelector('.agr-task-review .rh .sm-local') !== null && host.querySelectorAll('.fc').length === review.findings.length
        && [...host.querySelectorAll('.fc__id')].every(id => id.getAttribute('title') === 'Local · never posted'),
        'The review must show its findings as local cards');
      assert(host.querySelectorAll('.agr-changed').length === 1 && host.querySelector('[data-review-card$=":purpose"]') === null,
        'The developer\'s What changed must stay the only one once a reviewer exists');
      const card = fixtureElement('.fc', host);
      const post = await menuItem('Post now', card);
      assert(!offers('Add to review') && post.disabled && post.title === 'Private local review' && (await menuItem('Edit text before posting', card)).disabled,
        'A local-only review must not offer GitHub publication');
    });
    await scenario('Reviewer questions and explicit developer fixes stay in separate conversations', async () => {
      const discussionReview = { ...review, messages: reviewFixture().messages.map(message => ({ ...message, findingId: review.findings[0].id })) };
      const questions: string[] = [];
      const fixes: Parameters<Bridge['startAgentTurn']>[0][] = [];
      let fail = true;
      install({ askAgentReview: async (reviewId) => { questions.push(reviewId); return discussionReview; },
        getAgentTask: async () => task,
        startAgentTurn: async request => { fixes.push(request); if (fail) { fail = false; throw new Error('Try again'); }
          return { id: 'fix-turn' } as Awaited<ReturnType<Bridge['startAgentTurn']>>; },
        // A refused start falls back to the queue, which refuses an idle task the way the backend does.
        queueAgentInput: async request => { throw new Error(`Task has no active turn to queue behind: ${request.taskId}`); } });
      function Surface() {
        const [value, setValue] = useState<AgentReviewDto>(discussionReview);
        const { actions, busy } = useFindingActions({ review: value, onReviewChange: setValue, onNavigate: () => {} });
        return <ReviewFindingCard review={value} finding={value.findings[0]} viewerLogin="me" viewerAvatarUrl={null}
          actions={actions} busy={busy} />;
      }
      flushSync(() => root.render(<Surface />)); await settle();
      button('Ask').click(); await settle();
      const question = fixtureElement<HTMLTextAreaElement>('textarea', host, 'Reviewer question composer must open');
      changeInput(question, 'Why does this fail?'); await settle(); button('Ask reviewer').click(); await settle();
      assert(questions[0] === review.id && fixes.length === 0, 'A question must go only to the reviewer');
      (await menuItem('Request fix')).click(); await settle(); button('Send to developer').click(); await settle();
      assert(host.textContent?.includes('Try again') === true, 'A failed fix request must preserve its composer');
      button('Send to developer').click(); await settle();
      assert(Number(fixes.length) === 2 && fixes[0].taskId === task.id && fixes[1].idempotencyKey === fixes[0].idempotencyKey,
        'Fixes must go to the developer and retain their identity across retry');
      assert(fixes[0].message.includes(review.findings[0].validatedHeadSha) && host.textContent?.includes('Sent to developer') === true,
        'The fix must retain its reviewed revision and confirm accepted delivery');
      assert(fixes[0].message.includes(review.findings[0].id) && fixes[0].message.includes('list_local_review_comments')
        && discussionReview.messages.every(message => !fixes[0].message.includes(message.body))
        && !fixes[0].message.includes(review.findings[0].evidence[1].excerpt), 'The developer must receive a lookup for the finding instead of a discussion and evidence dump');
    });
    await scenario('Consecutive adds and Post now use the saved draft while the review projection is stale', async () => {
      const stale = reviewFixture();
      let draft = reviewDraftFixture({ version: 0 });
      let refuseSecondAdd = true;
      const posts: string[] = [];
      install({
        getAgentReview: async () => stale,
        getReviewDraft: async (repo, number, route) => {
          assert(repo === stale.repo && number === stale.number && route === stale.workspaceId, 'Draft reads must use the same workspace and PR as the write');
          return draft;
        },
        addReviewDraftFinding: async (_repo, _number, expectedVersion, _reviewId, findingId) => {
          assert(expectedVersion === draft.version, 'Adding a finding must use the saved draft version');
          if (refuseSecondAdd && findingId === stale.findings[1].id) {
            refuseSecondAdd = false;
            throw new Error('Could not save this finding');
          }
          const finding = stale.findings.find(item => item.id === findingId);
          assert(finding !== undefined && finding.path !== null && finding.side !== null && finding.endLine !== null, 'The finding needs a code anchor');
          draft = { ...draft, version: draft.version + 1, items: [...draft.items, {
            id: `outgoing-${finding.id}`, source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision, commitId: finding.validatedHeadSha,
            path: finding.path, side: finding.side, line: finding.endLine, startLine: finding.startLine, body: findingReviewText(finding),
            included: true, published: false, publication: null,
          }] };
          return draft;
        },
        publishReviewDraftComment: async (_repo, _number, expectedVersion, itemId) => {
          assert(expectedVersion === draft.version, 'Posting a finding must use the saved draft version');
          posts.push(itemId);
          draft = { ...draft, version: draft.version + 1, items: draft.items.map(item => item.id === itemId ? { ...item, published: true } : item) };
          return draft;
        },
      });
      function Surface() {
        const [value, setValue] = useState<AgentReviewDto>(stale);
        const { actions, busy } = useFindingActions({ review: value, onReviewChange: setValue, onNavigate: () => {} });
        return <>{value.findings.map(finding => <ReviewFindingCard key={finding.id} review={value} finding={finding} place="inline"
          defaultOpen viewerLogin="me" viewerAvatarUrl={null} actions={actions} busy={busy} />)}</>;
      }
      const card = (index: number) => fixtureElement<HTMLElement>(`[data-finding-id="${stale.findings[index].id}"]`, host);
      const chip = (index: number) => card(index).querySelector('.sm-chip')?.textContent;
      flushSync(() => root.render(<Surface />)); await settle();
      textButton('Add to review', card(0)).click(); await settle();
      assert(chip(0) === 'In my review', 'The first saved comment must appear without a refreshed review projection');
      textButton('Add to review', card(1)).click(); await settle();
      assert(host.querySelectorAll('[role="alert"]').length === 1 && card(1).querySelector('[role="alert"]')?.textContent === 'Could not save this finding',
        'A failed add must show its error only on the selected finding');
      const seeded = await window.bridge.addReviewDraftFinding(stale.repo, stale.number, draft.version, stale.id, stale.findings[1].id, stale.workspaceId);
      textButton('Add to review', card(1)).click(); await settle();
      assert(chip(1) === 'In my review' && card(1).querySelector('[role="alert"]') === null && draft.version === seeded.version,
        'A freshly seeded comment must appear without adding it twice, clearing the previous error');
      (await menuItem('Edit text before posting', card(2))).click(); await settle();
      const outgoing = () => fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Text to post"]', card(2));
      changeInput(outgoing(), 'My outgoing text.'); await settle();
      // Another surface can stage and edit the same comment while this composer is open.
      const third = stale.findings[2];
      const savedBody = 'The independently edited comment.';
      const prepared = await window.bridge.addReviewDraftFinding(stale.repo, stale.number, draft.version, stale.id, third.id, stale.workspaceId);
      draft = { ...prepared, version: prepared.version + 1, body: 'Keep my review summary.',
        items: prepared.items.map(item => item.findingId === third.id ? { ...item, body: savedBody } : item) };
      textButton('Post now', card(2)).click(); await settle();
      assert(posts.length === 0 && draft.items[2].body === savedBody && outgoing().value === 'My outgoing text.'
        && card(2).textContent?.includes('The saved comment changed.'), 'A stale composer must preserve both versions of the comment and report the conflict');
      changeInput(outgoing(), savedBody); await settle();
      textButton('Post now', card(2)).click(); await settle();
      assert(Number(posts.length) === 1 && posts[0] === `outgoing-${third.id}` && chip(2) === 'Posted' && card(2).querySelector('textarea') === null,
        'The third finding must post exactly once and show its published state');
      assert(draft.items.filter(item => !item.published).map(item => item.findingId).join() === stale.findings.slice(0, 2).map(item => item.id).join()
        && draft.body === 'Keep my review summary.', 'Posting must retain the first two staged findings and the review summary');
    });
    await scenario('A failed GitHub post reloads its unconfirmed delivery and preserves the comment', async () => {
      // Post now sends the finding's text at once; Edit text before posting sends from its composer.
      for (const edited of [false, true]) {
        const stale = reviewFixture();
        let current: AgentReviewDto = stale;
        let posts = 0;
        install({
          getReviewDraft: async () => current.draft ?? reviewDraftFixture({ version: 0 }),
          addReviewDraftFinding: async () => {
            const finding = current.findings[0];
            assert(finding.path !== null && finding.side !== null && finding.endLine !== null, 'The outgoing finding needs a code anchor');
            const draft: NonNullable<AgentReviewDto['draft']> = reviewDraftFixture({ repo: current.repo,
              updatedAt: finding.updatedAt, items: [{ id: 'outgoing', source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision,
                commitId: finding.validatedHeadSha, path: finding.path, side: finding.side, line: finding.endLine, startLine: finding.startLine,
                body: finding.body, included: true, published: false, publication: null }] });
            current = { ...current, draft };
            return draft;
          },
          publishReviewDraftComment: async () => {
            posts++;
            assert(current.draft !== null, 'Posting must first save the outgoing comment');
            current = { ...current, draft: { ...current.draft, version: 3, items: current.draft.items.map((item): ReviewDraftItemDto => ({ ...item, publication: {
              state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: current.createdAt,
            } })) } };
            throw new Error('Network connection lost');
          },
          getAgentReview: async () => stale,
        });
        const Surface = () => {
          const [value, setValue] = useState<AgentReviewDto>(current);
          const { actions, busy } = useFindingActions({ review: value, onReviewChange: setValue, onNavigate: () => {} });
          return <ReviewFindingCard review={value} finding={value.findings[0]} viewerLogin="me" viewerAvatarUrl={null}
            actions={actions} busy={busy} />;
        };
        flushSync(() => root.render(<Surface key={String(edited)} />)); await settle();
        (await menuItem(edited ? 'Edit text before posting' : 'Post now')).click(); await settle();
        if (edited) { button('Post now').click(); await settle(); }
        assert(host.textContent?.includes('Network connection lost') === true && host.textContent.includes('GitHub did not confirm this comment'),
          'The network error and saved uncertain delivery must both be visible immediately');
        assert(host.querySelector('.sm-chip')?.textContent === 'Unconfirmed' && host.querySelector('.sm-chip.is-posted') === null && !offers('View on GitHub'),
          'A failed post must never claim success');
        if (edited) {
          assert(button('Post now').disabled && !button('Cancel').disabled, 'An uncertain post must block resending while allowing the composer to close');
          button('Cancel').click(); await settle();
        }
        assert((await menuItem('Post now')).disabled && (await menuItem('Edit text before posting')).disabled
          && !offers('Remove') && !offers('Add to review') && !button('Ask').disabled,
          'Uncertain outgoing comments must block resending and editing while retaining their private discussion');
        assert(posts === 1 && host.querySelector('.fc__comment')?.textContent?.includes('descends by the first path segment')
          && current.draft?.items[0].body === current.findings[0].body,
          'Failure must preserve the outgoing text without retrying the GitHub write');
      }
    });
    await scenario('Published and withdrawn findings keep their private reviewer conversation open', async () => {
      const finding = { ...review.findings[0], state: 'WITHDRAWN' as const, outdated: true, stateReason: 'Fixed by the latest commit' };
      assert(finding.path !== null && finding.side !== null && finding.endLine !== null, 'The published finding needs a code anchor');
      const published = reviewFixture({ findings: [finding], messages: reviewFixture().messages.map(message => ({ ...message, findingId: finding.id })), draft: reviewDraftFixture({
        repo: review.repo, updatedAt: finding.updatedAt,
        items: [{ id: 'published-item', source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision,
          commitId: finding.validatedHeadSha, path: finding.path, side: finding.side, line: finding.endLine, startLine: finding.startLine,
          body: finding.body, included: true, published: true, publication: null }],
      }) });
      const questions: Parameters<Bridge['askAgentReview']>[] = [];
      install({ askAgentReview: async (...args) => { questions.push(args); return published; } });
      function Surface() {
        const [value, setValue] = useState<AgentReviewDto>(published);
        const { actions, busy } = useFindingActions({ review: value, onReviewChange: setValue, onNavigate: () => {} });
        return <ReviewFindingCard review={value} finding={value.findings[0]} viewerLogin="me" viewerAvatarUrl={null}
          actions={actions} busy={busy} />;
      }
      flushSync(() => root.render(<Surface />)); await settle();
      const folded = fixtureElement<HTMLDetailsElement>('.fc > details', host);
      assert(!folded.open && host.querySelector('.sm-chip.is-withdrawn')?.textContent === 'Withdrawn', 'A withdrawn finding must fold to one row');
      fixtureElement('.fc__head', host).click(); await settle();
      assert(folded.open && host.querySelector('.sm-chip.is-posted')?.textContent === 'Posted', 'The finding must retain its publication status');
      for (const message of ['Why was this withdrawn?', 'Which check confirmed the fix?']) {
        assert(!button('Ask why').disabled, 'Publication and withdrawal must not disable private questions');
        button('Ask why').click(); await settle();
        const input = fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Ask the reviewer about this finding"]', host, 'The private question composer must open');
        changeInput(input, message); await settle(); button('Ask reviewer').click(); await settle();
        assert(JSON.stringify(questions.at(-1)?.slice(0, 4)) === JSON.stringify([published.id, finding.id, finding.revision, message])
          && questions.at(-1)?.[4]?.startsWith('review-ask:') === true, 'Each question must keep the original private finding identity and revision');
        assert(host.querySelector('textarea') === null, 'Sending must close the composer and allow another question');
      }
      assert(questions.length === 2 && host.querySelectorAll('.fc .sm-msg').length === published.messages.length,
        'Repeated questions must preserve the existing private conversation');
      assert(!offers('Add to review') && (await menuItem('Post now')).disabled && (await menuItem('Edit text before posting')).disabled
        && !(await menuItem('Copy conversation')).disabled, 'Continuing discussion must not offer to repost the finding, and its conversation can still be copied');
    });
    await scenario('Local diff selection rejects stale responses and preserves commit inspection', async () => {
      const pending: Array<{ scope: string; resolve: (value: WorktreeChangesDto) => void }> = [];
      install({ readWorktreeChanges: async (_host, request) => {
        if (request.scope === 'ALL') return changes;
        return new Promise(resolve => pending.push({ scope: request.scope, resolve }));
      } });
      flushSync(() => root.render(<WorktreeChanges host={{ kind: 'task', taskId: task.id, workspaceId: task.workspaceId }} />));
      await settle();
      const select = host.querySelector<HTMLSelectElement>('select');
      assert(select !== null && host.textContent?.includes('1 staged · 1 unstaged · 1 new files') === true,
        'The task diff must expose all uncommitted categories');
      select.value = 'UNCOMMITTED'; select.dispatchEvent(new Event('change', { bubbles: true })); await settle();
      select.value = `commit:${head}`; select.dispatchEvent(new Event('change', { bubbles: true })); await settle();
      pending.find(item => item.scope === 'COMMIT')?.resolve({ ...changes, scope: 'COMMIT', selectedCommit: head, sourceFingerprint: null,
        files: [{ ...changes.files[0], filename: 'committed.ts' }] }); await settle();
      pending.find(item => item.scope === 'UNCOMMITTED')?.resolve({ ...changes, scope: 'UNCOMMITTED',
        files: [{ ...changes.files[0], filename: 'stale-dirty.ts' }] }); await settle();
      assert(host.textContent?.includes('committed.ts') === true && !host.textContent?.includes('stale-dirty.ts'),
        'A late dirty response must not replace the selected commit');
      assert(host.textContent?.includes('Keep the existing default.') === true, 'The selected commit body must be visible');
      const details = host.querySelector<HTMLDetailsElement>('.wb-changes__details');
      const scroll = host.querySelector<HTMLElement>('.pull-changes__scroll');
      assert(details !== null && !details.open && scroll !== null, 'Commit metadata must start folded in the toolbar');
      const top = scroll.getBoundingClientRect().top;
      assert(top - host.getBoundingClientRect().top < 90, 'The compact toolbar must leave the panel height for changed files');
      details.querySelector('summary')?.click(); await settle();
      assert(details.open && scroll.getBoundingClientRect().top === top, 'Opening commit details must not push files down');
      details.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle();
      assert(!details.open, 'Escape must dismiss the metadata disclosure');
      assert(host.scrollWidth <= host.clientWidth + 1, 'The controls and diff must fit the panel');
    });
    await scenario('Reassessed findings open the validated revision instead of their original run', async () => {
      const requests: Parameters<Bridge['readWorktreeChanges']>[1][] = [];
      const finding = { ...review.findings[0], revision: 2, validatedHeadSha: head };
      const updatedReview: AgentReviewDto = { ...review, findings: [finding], runs: [...review.runs, { ...review.runs[0],
        id: 'updated-run', ordinal: 2, headSha: head, mergeBaseSha: base, steps: [{ number: 2, kind: 'VALIDATE' as const,
          repair: false, investigation: null, validation: { investigationStep: 1, candidates: [{ candidate: 1,
            outcome: 'SUPPORTED' as const, conclusion: 'Still present', evidenceRefs: [], counterevidence: '', findingId: finding.id,
            findingRevision: finding.revision, request: null }], coverage: { complete: true, omissions: [], warnings: [], recordedAt: '' }, newCandidates: [], selectedFindingIds: [finding.id], selectionExplanation: 'Still present.' } }],
      }] };
      install({ readWorktreeChanges: async (_host, request) => { requests.push(request); return { ...changes, scope: request.scope }; } });
      flushSync(() => root.render(<WorktreeChanges host={{ kind: 'review', reviewId: review.id }} review={updatedReview}
        reviewNavigation={{ findingId: finding.id, path: finding.path ?? '', side: 'RIGHT', startLine: 1, endLine: 1, token: 1 }} />));
      await settle();
      assert(requests.at(-1)?.head === head && requests.at(-1)?.base === base,
        'The finding must use the later validation snapshot while retaining its original identity');
    });
    return results;
  }
  finally {
    dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: previous });
  }
}
