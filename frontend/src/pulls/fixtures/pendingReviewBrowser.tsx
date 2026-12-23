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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { timelineActivity, timelineComment, prDetail } from './pullRequest';
import type { Bridge, DiffCommitDto, DiffFileDto, PullRequestDetailDto } from '../../types';
import { remotePullRequest } from '../model';
import PullsScreen, { ReviewDialog } from '../PullsScreen';
import { createPreviewBridge } from '../../agents/fixtures/previewBridge';
import { reviewDraftFixture, reviewFixture } from '../agent-review/fixtures/review';
import '../../css/base.css';
import { textButton, element as fixtureElement, assert, changeInput, settle, until } from '../../fixtures/harness';
import { DETAIL_REFRESH_INTERVAL } from '../usePullRequestDetail';
import type { AgentReviewDto, ReviewDraftDto, ReviewDraftItemDto } from '../agent-review/contracts';
import { errorMessage } from '../../errorMessage';
import { PullRequestWorkspaceProvider, routedPullRequestBridge } from '../PullRequestWorkspace';
import { usePendingReviewComments } from '../usePendingReviewComments';
import { reviewDraftChanged } from '../reviewDraftUpdates';

const review = reviewFixture({ id: 'pending-review', state: 'CLOSED', closedAt: '2026-09-07T00:00:00Z' });
const stored = prDetail({
  id: 9001, repo: review.repo, number: review.number, title: 'Sort by nested fields', htmlUrl: null,
  mergeable: null, mergeableState: null, author: 'alice', updatedAt: '2026-01-01T00:00:00Z',
  baseRef: 'master', headSha: 'two', body: 'Implementation',
  reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }], deletions: 1,
  recentActivity: [timelineActivity({ remoteId: 61, actor: 'alice', timestamp: null, body: 'Existing discussion' }, { path: 'src/Example.java', line: 1, originalLine: 1, side: 'RIGHT',
      comments: [timelineComment({ remoteId: 61, actor: 'alice', timestamp: null, body: 'Existing discussion', reviewId: 50 })] })],
});
const files: DiffFileDto[] = [{ filename: 'src/Example.java', status: 'modified', additions: 1, deletions: 1, patch: '@@ -1 +1 @@\n-old\n+new' }];
const commits: DiffCommitDto[] = [
  { sha: 'one', parentSha: 'base', message: 'one', author: null, authoredAt: null },
  { sha: 'two', parentSha: 'one', message: 'two', author: null, authoredAt: null },
];

/**
 * Saved review comments survive leaving the pull request.
 *
 * A background refresh used to drop it: the staged comments were keyed to the diff revision, and
 * GitHub restates a busy pull request's totals within seconds of opening it, so the comments were
 * gone by the time the reader came back from another tab.
 */
export async function run(): Promise<{ name: string; error?: string }[]> {
  const agent = createPreviewBridge(review.workspaceId, { replayThrough: Number.MAX_SAFE_INTEGER });
  let detail = stored;
  let reviewedReads = 0;
  // The review has no draft yet, so the sheet loads one; every review leaves through it.
  let saved: ReviewDraftDto = reviewDraftFixture({ repo: stored.repo, number: stored.number, version: 0, updatedAt: '2026-09-07T00:00:00Z' });
  let nextId = 0;
  let failAdd = true;
  let failNextRead = false;
  let submittedItems: ReviewDraftItemDto[] = [];
  const submissions: Parameters<Bridge['submitReviewDraft']>[] = [];
  let polls: (() => void)[] = [];
  const originalTimeout = window.setTimeout;
  window.setTimeout = ((handler: TimerHandler, delay?: number, ...args: unknown[]) => {
    if (delay === DETAIL_REFRESH_INTERVAL && typeof handler === 'function') {
      polls.push(() => handler(...args));
      return 1_000_000;
    }
    return originalTimeout(handler, delay, ...args);
  }) as typeof window.setTimeout;
  const stubs = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    readAgentReviewHistory: async (_id, taskId, before, after) => agent.readAgentHistory(taskId, before, after),
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    refreshAllPullRequestDetailByRef: async () => detail,
    fetchPrDiffFiles: async () => files,
    fetchPrDiffCommits: async () => commits,
    refreshPrDiffFiles: async () => files,
    readWorktreeChanges: async (host, request) => {
      assert(host.kind === 'review' && host.reviewId === review.id, 'Reviewed changes must read the separate reviewer worktree');
      reviewedReads++;
      return { branch: 'reviewer', baseSha: 'base', headSha: 'local-only', baseLabel: 'master', scope: request.scope,
        selectedCommit: null, sourceFingerprint: 'local-only', truncated: false, staged: [], unstaged: ['local.txt'], untracked: [],
        files: [{ filename: 'local.txt', status: 'modified', additions: 1, deletions: 0, patch: '@@ -0,0 +1 @@\n+Unpublished reviewer edit' }], commits: [] };
    },
    getAgentReview: async () => submissions.length === 0 ? review : { ...review, draft: saved },
    findAgentReview: async () => review,
    findPullRequestTask: async () => null,
    listWorkspaces: async () => [],
    listLocalReviewComments: async () => [],
    listCodeFiles: async () => ({ source: 'WORKING_COPY', revision: 'one', truncated: false,
      sourceFingerprint: null, targetRevision: null, savedExperiment: false, files: [] }),
    listCodeRuns: async () => [],
    listAgentReviews: async () => [review],
    subscribeAgentReview: async () => () => {},
    fetchMergeMode: async () => ({ mergeQueue: false }),
    getReviewDraft: async () => { if (failNextRead) { failNextRead = false; throw new Error('Reload unavailable'); } return saved; },
    saveReviewDraft: async (_repo, _number, version, body, event) => (saved = { ...saved, body, event, version: version + 1 }),
    addReviewDraftComment: async (_repo, _number, version, comment) => {
      if (failAdd) throw new Error('Could not save this comment');
      assert(version === saved.version, 'Adding a comment must use the current saved version');
      if (nextId === 0) failNextRead = true;
      return (saved = { ...saved, version: version + 1, items: [...saved.items, { ...comment, id: `manual-${++nextId}`,
        source: 'MANUAL', findingId: null, findingRevision: null, included: true, published: false, publication: null }] });
    },
    editReviewDraftComment: async (_repo, _number, version, id, body, included) => {
      assert(version === saved.version, 'Editing a comment must use the current saved version');
      return (saved = { ...saved, version: version + 1, items: saved.items.map(item => item.id === id ? { ...item, body, included } : item) });
    },
    removeReviewDraftComment: async (_repo, _number, version, id) => {
      assert(version === saved.version, 'Removing a comment must use the current saved version');
      return (saved = { ...saved, version: version + 1, items: saved.items.filter(item => item.id !== id) });
    },
    submitReviewDraft: async (...request) => {
      submissions.push(request); submittedItems = saved.items;
      return (saved = { ...saved, body: '', event: 'COMMENT', version: saved.version + 1,
        items: saved.items.map(item => ({ ...item, published: true })) });
    },
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'readAgentReviewHistory' | 'fetchAttentionPrs' | 'fetchPullRequestDetailByRef'
    | 'refreshPullRequestDetailByRef' | 'refreshAllPullRequestDetailByRef' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits'
    | 'refreshPrDiffFiles' | 'readWorktreeChanges' | 'getAgentReview' | 'findAgentReview' | 'findPullRequestTask' | 'listWorkspaces'
    | 'listLocalReviewComments' | 'listCodeFiles' | 'listCodeRuns' | 'listAgentReviews' | 'subscribeAgentReview'
    | 'fetchMergeMode' | 'getReviewDraft' | 'saveReviewDraft' | 'addReviewDraftComment' | 'editReviewDraftComment'
    | 'removeReviewDraftComment' | 'submitReviewDraft' | 'recordRecentTouch'>;
  const previous = window.bridge;
  Object.assign(window, { bridge: { ...agent, ...stubs } });
  const { host, root, dispose } = createFixtureRoot('main');
  host.style.cssText = 'height: 900px; width: 1600px';
  const button = (text: string) => {
    const found = host.querySelector<HTMLButtonElement>(`[role="tab"][aria-label^="${text}"]`)
      ?? [...host.querySelectorAll<HTMLButtonElement>('button')].find(entry => entry.textContent?.includes(text));
    assert(found !== undefined, `Missing ${text} button`);
    return found;
  };
  const named = (text: string) => host.querySelector(`[role="tab"][aria-label^="${text}"]`) !== null
    || [...host.querySelectorAll<HTMLButtonElement>('button')].some(entry => entry.textContent?.includes(text));
  /** The staged comment counted in the toolbar and drawn on the line it was written on. */
  const staged = async (): Promise<boolean> => {
    for (let attempt = 0; attempt < 30; attempt++) {
      if (host.querySelector('[aria-label^="Submit review, 1 pending"]') !== null
        && host.textContent?.includes('Keep this pending review') === true) return true;
      await settle();
    }
    return false;
  };
  // The detail poll, answered the way a busy pull request answers it.
  const refreshed = async (value: PullRequestDetailDto) => {
    detail = value;
    assert(polls.length > 0, 'Detail polling must schedule its next refresh');
    const due = polls;
    polls = [];
    for (const callback of due) callback();
    for (let attempt = 0; attempt < 10 && polls.length === 0; attempt++) await settle();
    assert(polls.length > 0, 'The detail refresh must finish and schedule the next poll');
  };
  const render = () => flushSync(() => root.render(<PullsScreen initialPr={{ repo: review.repo, number: review.number }} initialReviewId={review.id}
    repositoryScope={{ workspaceId: review.workspaceId, repository: review.repo }} reviewWorkspace={{}} />));
  try {
    render();
    for (let attempt = 0; attempt < 60 && !named('Changes'); attempt++) await settle();
    button('Changes').click(); await settle();
    assert(host.querySelector('[aria-label="Changes source"]') === null,
      'A linked PR must expose a single Changes view without a source selector');
    for (let attempt = 0; attempt < 30 && host.querySelector('[aria-label="Add a comment on new line 1"]') === null; attempt++) await settle();
    const add = fixtureElement<HTMLButtonElement>('[aria-label="Add a comment on new line 1"]', host, 'The diff must offer the inline comment gutter');
    add.click();
    await settle();
    const input = fixtureElement<HTMLTextAreaElement>('.pull-diff-review textarea', host, 'Selecting a line must open a composer');
    changeInput(input, 'Keep this pending review');
    await settle();
    button('Add to review').click(); await settle();
    assert(input.value === 'Keep this pending review' && !input.disabled && saved.items.length === 0
      && host.textContent?.includes('Could not save this comment'), 'A failed save must retain the inline editor and explain retry');
    failAdd = false;
    button('Add to review').click(); await settle();
    assert(await staged(), 'Adding an inline comment must save it on the diff');
    assert(saved.items[0]?.body === 'Keep this pending review' && submissions.length === 0,
      'Add to review must save locally before the editor closes without publishing');
    const codeLines = saved.items[0]?.codeLines;
    assert(codeLines?.length === 1 && codeLines[0].lineNumber === 1 && codeLines[0].prefix === '+' && codeLines[0].text === 'new',
      'Adding from Changes must stage the exact diff lines with the comment');
    button('Summary').click(); await settle();
    const draftRow = fixtureElement('.pull-detail__review .sm-row.is-quiet', host, 'Summary must fold the draft comments into one row');
    assert(draftRow.textContent?.includes('My draft review') && draftRow.textContent.includes('1 comment')
      && host.querySelector('.pull-detail__review [aria-label="Pending review comments"]') === null,
    'Summary must count the saved manual comment and keep its card folded until asked for');
    fixtureElement<HTMLButtonElement>('[aria-label="Show my draft comments"]', draftRow).click(); await settle();
    const summaryDraft = fixtureElement('.pull-detail__review [aria-label="Pending review comments"]', host);
    assert(summaryDraft.textContent?.includes('Keep this pending review'), 'Summary must show the same manual comment saved from Changes');
    const excerpt = summaryDraft.querySelector('table.is-excerpt tbody tr.is-add');
    assert(excerpt?.querySelector('.is-line')?.textContent === '1' && excerpt.querySelector('.is-source code')?.textContent === 'new',
      'Summary must show the numbered addition for the saved comment’s revision');
    const showSavedCommit = (commitId: string, lines?: ReviewDraftItemDto['codeLines']) => {
      saved = { ...saved, version: saved.version + 1, items: saved.items.map(item => ({ ...item, commitId, codeLines: lines })) };
      reviewDraftChanged(window.bridge, { repo: saved.repo, number: saved.number, route: review.workspaceId, draft: saved });
    };
    showSavedCommit('older-commit', codeLines); await settle();
    assert(summaryDraft.querySelector('table.is-excerpt tbody tr.is-add .is-source code')?.textContent === 'new',
      'A saved excerpt stays with the comment after the current diff moves on');
    showSavedCommit('older-commit'); await settle();
    assert(summaryDraft.querySelector('table.is-excerpt') === null && summaryDraft.textContent?.includes('Keep this pending review')
      && summaryDraft.querySelector('summary .lrc__title.is-path code')?.textContent === 'Example.java:1',
    'Summary keeps the text and line anchor without borrowing code from a different revision');
    showSavedCommit('two', codeLines); await settle();
    textButton('Edit', summaryDraft).click(); await settle();
    assert(fixtureElement<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]', summaryDraft).value === 'Keep this pending review',
      'Summary must edit the saved manual comment');
    textButton('Cancel', summaryDraft).click(); await settle();
    flushSync(() => root.render(<p>Another page</p>)); await settle();
    render();
    for (let attempt = 0; attempt < 60 && !named('Changes'); attempt++) await settle();
    button('Changes').click(); await settle();
    assert(await staged(), 'Leaving the PR and reopening it must restore saved comments');
    fixtureElement<HTMLButtonElement>('[aria-label="Add a comment on new line 1"]', host).click(); await settle();
    changeInput(fixtureElement<HTMLTextAreaElement>('.pull-diff-review textarea', host), 'Remove this extra comment'); await settle();
    button('Add to review').click(); await settle();
    const rows = [...host.querySelectorAll('.is-pending-review')];
    assert(rows.length === 2, 'The saved version must support another comment after the failed reload');
    textButton('Edit', rows[0]).click(); await settle();
    const retainedEdit = fixtureElement<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]', rows[0]);
    changeInput(retainedEdit, 'Unfinished edit'); await settle();
    textButton('Discard', rows[1]).click(); await settle();
    assert(fixtureElement<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]', host).value === 'Unfinished edit',
      'Removing another comment must preserve an unsaved edit across saved-draft reloads');
    textButton('Cancel', rows[0]).click(); await settle();

    assert(reviewedReads === 0 && !host.textContent?.includes('Unpublished reviewer edit'),
      'A different reviewer working copy must not replace the published diff');

    button('Overview').click();
    await settle();
    button('Code').click();
    for (let attempt = 0; attempt < 30 && host.querySelector('.pull-detail__code') === null; attempt++) await settle();
    button('Changes').click(); await settle();
    assert(await staged(), 'A trip through the other panel tabs must keep the staged review');

    // GitHub restates a busy pull request's totals on the next refresh, which used to reach the
    // staged review through the diff revision.
    await refreshed({ ...detail, additions: 2, updatedAt: '2026-01-02T00:00:00Z' });
    assert(await staged(), 'A background detail refresh must keep the staged review');

    const range = fixtureElement<HTMLInputElement>('[aria-label="Select two: two"]', host, 'The diff must offer its commit picker');
    fixtureElement<HTMLElement>('.pull-commit-picker > summary', host).click(); await settle();
    range.click();
    await settle();
    textButton('Save', fixtureElement('.pull-commit-picker__actions', host)).click(); await settle();
    assert(await staged(), 'Narrowing the diff to selected commits must keep the staged review');

    button('Overview').click(); await settle();
    button('Reply').click(); await settle();
    const reply = fixtureElement<HTMLTextAreaElement>('[aria-label="Reply to review thread"]', host, 'Existing review threads must offer a reply editor');
    changeInput(reply, 'Include this reply in my review'); await settle();
    button('Add to review').click(); await settle();
    assert(submissions.length === 0 && host.textContent?.includes('Include this reply in my review'),
      'Adding a reply must keep it local and visible in its thread');
    // Submit review sits in the Changes toolbar.
    button('Changes').click(); await settle();
    assert(host.querySelector('[aria-label^="Submit review, 2 pending"]') !== null, 'Replies must count toward the pending review');
    button('Overview').click(); await settle();
    const thread = host.querySelector('.pr-inline-thread');
    assert(thread?.querySelector(':scope > summary .pull-diff-pending__badge')?.textContent === 'Pending',
      'Pending replies must mark the existing thread header');
    const pendingMessage = thread?.querySelector('.lrc-message:last-of-type');
    assert(pendingMessage?.querySelector('.user-avatar-trigger strong')?.textContent === 'bob'
      && pendingMessage.querySelector('.lrc-message__menu') === null, 'Pending replies must use the normal author row without a Remove menu');
    button('Reply').click(); await settle();
    const extraReply = fixtureElement<HTMLTextAreaElement>('[aria-label="Reply to review thread"]', host, 'The thread can stage another reply');
    changeInput(extraReply, 'Remove only this reply'); await settle();
    button('Add to review').click(); await settle();
    const remove = host.querySelector<HTMLButtonElement>('.lrc__foot [aria-label="Remove pending reply 2"]');
    assert(remove !== null && remove.nextElementSibling?.textContent?.trim() === 'Resolve', 'Remove must sit beside Resolve');
    remove.click(); await settle();
    assert(host.textContent?.includes('Include this reply in my review') && !host.textContent?.includes('Remove only this reply')
      && submissions.length === 0, 'Removing a pending reply must preserve the other reply without publishing');
    button('Summary').click(); await settle();
    button('Changes').click(); await settle();
    host.querySelector<HTMLButtonElement>('[aria-label^="Submit review"]')?.click(); await settle();
    const submit = host.querySelector<HTMLButtonElement>('.pr-review-sheet__footer .is-primary');
    assert(submit !== null && !submit.disabled, 'WorkBench Summary must open the shared review dialog with the staged comment');
    const card = fixtureElement<Element>('.pr-review-sheet__pending .pr-thread-comment', host, 'The pending comment must appear in the review sheet');
    const edit = fixtureElement<HTMLButtonElement>('.pr-review-sheet__edit', card, 'Pending comments must offer Edit beside Remove');
    edit.click(); await settle();
    let editor = card.querySelector<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]');
    assert(editor !== null && editor.value === 'Keep this pending review' && submit.disabled,
      'Editing must start with the saved body and block submission of the old text');
    changeInput(editor, 'Discard this edit'); await settle();
    [...card.querySelectorAll<HTMLButtonElement>('.pull-diff-review button')].find(button => button.textContent === 'Cancel')?.click(); await settle();
    assert(card.textContent?.includes('Keep this pending review') && !submit.disabled, 'Cancel must keep the original comment');
    edit.click(); await settle();
    editor = card.querySelector<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]');
    assert(editor !== null, 'The comment editor must reopen');
    changeInput(editor, ' \n '); await settle();
    assert(card.querySelector<HTMLButtonElement>('[data-variant="default"]')?.disabled, 'Blank comment edits cannot be saved');
    const editedBody = 'Updated pending review\n\n```suggestion\ntry (writer) { finish(); }\n```';
    changeInput(editor, editedBody); await settle();
    textButton('Preview', card).click(); await settle();
    assert(card.querySelector('.pull-diff-review__preview')?.textContent?.includes('try (writer) { finish(); }'),
      'Preview must preserve suggestion blocks');
    card.querySelector<HTMLButtonElement>('[data-variant="default"]')?.click(); await settle();
    assert(card.querySelector('textarea') === null && card.textContent?.includes('Updated pending review') && !submit.disabled,
      'Save must update the pending card without leaving the sheet');
    assert(submissions.length === 0, 'Opening and staging review comments must not publish them');
    submit.click(); await settle();
    assert(Number(submissions.length) === 1, 'The explicit submit action must publish the review exactly once');
    const [repo, number, version, , event, headSha] = submissions[0];
    assert(repo === detail.repo && number === detail.number && version === saved.version - 1 && event === 'COMMENT' && headSha === stored.headSha && submittedItems.length === 2
      && submittedItems[0].path === files[0].filename && submittedItems[0].side === 'RIGHT' && submittedItems[0].line === 1
      && submittedItems[0].commitId === 'two' && submittedItems[0].body === editedBody
      && submittedItems[1].replyToCommentId === 61 && submittedItems[1].body === 'Include this reply in my review',
    'Submitting from WorkBench must preserve the PR, revision, line, and staged comment');
    assert(host.querySelector('.pr-review-sheet') === null && host.querySelector('[aria-label^="Submit review, 2 pending"]') === null,
      'Successful submission must close the dialog and clear the staged comment');
    assert(host.querySelector('.pull-detail__changes .pull-diff-code') !== null && host.textContent?.includes(stored.title ?? ''),
      'The pull request and its diff stay visible after submitting the review');
    return [{ name: 'Saved review comments survive leaving the pull request' }];
  }
  catch (error) { return [{ name: 'Saved review comments survive leaving the pull request', error: errorMessage(error) }]; }
  finally {
    window.setTimeout = originalTimeout;
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runDraftCommentEdit(): Promise<string> {
  let draft: ReviewDraftDto = reviewDraftFixture({ repo: stored.repo, number: stored.number, body: 'Review summary', version: 4,
    updatedAt: '2026-09-07T00:00:00Z', items: [{ id: 'draft-comment', source: 'AGENT_FINDING', findingId: 'finding-1', findingRevision: 1,
      path: files[0].filename, side: 'RIGHT', line: 1, startLine: null, commitId: 'two', body: 'Original finding', included: true,
      published: false, publication: null }] });
  let currentReview: AgentReviewDto = reviewFixture({ draft });
  let submittedBody: string | null = null;
  const edits: Parameters<Bridge['editReviewDraftComment']>[] = [];
  let saveError: string | null = 'The draft changed. Try again.';
  let finishSave = () => {};
  let confirmationError: string | null = 'Could not update the pending review. Try again.';
  let finishConfirmation = () => {};
  const confirmations: Parameters<Bridge['confirmReviewDraftCommentNotPosted']>[] = [];
  let published = 0;
  let closed = false;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => { throw new Error('No viewer available'); },
    betterWords: async (text, repo, workspaceId) => {
      assert(text === 'Original finding' && repo === currentReview.repo && workspaceId === currentReview.workspaceId,
        'Better words must rewrite the outgoing comment with its repository and workspace');
      return 'Edited finding';
    },
    fetchPrDiffFiles: async () => files,
    fetchPrDiffCommits: async () => commits,
    getAgentReview: async () => currentReview,
    getReviewDraft: async () => draft,
    checkReviewDraftDelivery: async () => { throw new Error('Offline'); },
    editReviewDraftComment: async (...request) => {
      edits.push(request);
      await new Promise<void>(resolve => { finishSave = resolve; });
      if (saveError !== null) throw new Error(saveError);
      const [, , version, id, body, included] = request;
      assert(version === draft.version, 'Editing must use the displayed draft version');
      draft = { ...draft, version: version + 1, items: draft.items.map(item => item.id === id ? { ...item, body, included } : item) };
      return draft;
    },
    confirmReviewDraftCommentNotPosted: async (...request) => {
      confirmations.push(request);
      await new Promise<void>(resolve => { finishConfirmation = resolve; });
      if (confirmationError !== null) throw new Error(confirmationError);
      const [repo, number, version, itemId] = request;
      assert(repo === stored.repo && number === stored.number && version === draft.version && itemId === draft.items[0].id,
        'Confirmation must identify the current saved comment and version');
      draft = { ...draft, version: version + 1, items: draft.items.map(item => item.id === itemId ? { ...item, publication: null } : item) };
      return draft;
    },
    saveReviewDraft: async (_repo, _number, version, body, event) => {
      assert(version === draft.version, 'Submitting must use the version returned by the comment edit');
      draft = { ...draft, body, event, version: version + 1 };
      return draft;
    },
    submitReviewDraft: async (_repo, _number, version, body) => {
      assert(version === draft.version && draft.items[0].body === 'Edited finding', 'Submission must use the saved comment');
      published++;
      submittedBody = body;
      return (draft = { ...draft, body: '', event: 'COMMENT', version: version + 1,
        items: draft.items.map(item => ({ ...item, published: true })) });
    },
    fetchPullRequestDetailByRef: async () => stored,
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'getAgentReview' | 'getReviewDraft' | 'editReviewDraftComment'
    | 'saveReviewDraft' | 'submitReviewDraft' | 'fetchPullRequestDetailByRef' | 'betterWords' | 'confirmReviewDraftCommentNotPosted' | 'checkReviewDraftDelivery'>;
  const previous = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot('main');
  const render = () => root.render(<ReviewDialog pr={remotePullRequest(stored, 'bob')} detail={stored} review={currentReview}
    onReviewChange={value => { currentReview = value; render(); }} onReviewSubmitted={() => {}} onClose={() => { closed = true; }} />);
  const button = (selector: string) => {
    const element = host.querySelector<HTMLButtonElement>(selector);
    assert(element !== null, `Missing ${selector}`);
    return element;
  };
  try {
    flushSync(render); await settle();
    button('.pr-review-sheet__edit').click(); await settle();
    const input = host.querySelector<HTMLTextAreaElement>('[aria-label="Edit pending review comment"]');
    assert(input !== null && input.value === draft.items[0].body, 'Saved draft comments must open in the same editor');
    button('.pr-review-sheet__pending .pr-better-words').click(); await settle();
    assert(input.value === 'Edited finding' && edits.length === 0, 'Better words must update only the editor until Save');
    button('[aria-label="Close review dialog"]').click(); await settle();
    assert(!closed && input.value === 'Edited finding', 'Closing must not silently discard an active comment edit');
    button('.pr-review-sheet__pending .pull-diff-review [data-variant="default"]').click(); await settle();
    assert(input.disabled && button('.pr-review-sheet__footer .is-primary').disabled && Number(edits.length) === 1,
      'Saving must block duplicate edits and review submission');
    finishSave(); await settle();
    assert(!input.disabled && input.value === 'Edited finding' && host.querySelector('[role="alert"]')?.textContent === saveError,
      'A failed save must retain editable text and show the error');
    saveError = null;
    button('.pr-review-sheet__pending .pull-diff-review [data-variant="default"]').click(); await settle();
    finishSave(); await settle();
    assert(host.querySelector('[aria-label="Edit pending review comment"]') === null
      && host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('Edited finding') && published === 0,
      'Saving a draft edit updates its card without publishing');
    assert(draft.items[0].commitId === 'two' && draft.items[0].path === files[0].filename && draft.items[0].line === 1
      && currentReview.findings[0].body !== 'Edited finding', 'Editing must preserve the anchor and leave the agent finding unchanged');
    currentReview = { ...currentReview, findings: currentReview.findings.map(finding => ({ ...finding,
      state: 'RESOLVED', revision: finding.revision + 1, body: 'The agent changed its conclusion', stateReason: 'Discussed locally' })) };
    flushSync(render); await settle();
    assert(host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('Edited finding')
      && !host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('The agent changed its conclusion')
      && !button('.pr-review-sheet__footer .is-primary').disabled,
      'Resolving or revising the agent finding must not change the saved comment or block submission');

    draft = { ...draft, version: draft.version + 1, items: draft.items.map((item): ReviewDraftItemDto => ({ ...item, publication: {
      state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: draft.updatedAt,
    } })) };
    currentReview = { ...currentReview, draft };
    flushSync(render); await settle();
    assert(host.textContent?.includes('Couldn’t check GitHub') && !host.textContent.includes('Return all to pending'),
      'An offline check must leave manual confirmation available without offering a bulk restore');
    const confirm = () => textButton('Confirmed not posted', host, 'Unconfirmed comments must offer explicit recovery');
    const summary = fixtureElement<HTMLTextAreaElement>('[aria-label="Review comment"]', host, 'Review summary must remain editable');
    changeInput(summary, 'Review summary with retries'); await settle();
    assert(button('.pr-review-sheet__footer .is-primary').disabled && confirmations.length === 0 && published === 0,
      'An uncertain comment must never be retried on opening the sheet');
    confirm().click(); confirm().click(); await settle();
    assert(confirm().disabled && Number(confirmations.length) === 1, 'Confirmation must prevent duplicate requests while saving');
    finishConfirmation(); await settle();
    assert(host.textContent?.includes(confirmationError) && !confirm().disabled && button('.pr-review-sheet__footer .is-primary').disabled,
      'Failed confirmation must keep the comment unconfirmed and allow retrying the local action');
    confirmationError = null;
    confirm().click(); await settle(); finishConfirmation(); await settle();
    assert(host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('Pending')
      && !host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('Delivery unconfirmed')
      && !button('.pr-review-sheet__footer .is-primary').disabled && published === 0 && Number(confirmations.length) === 2,
      'Confirmation must restore a pending comment without publishing it');
    assert(summary.value === 'Review summary with retries' && draft.items[0].body === 'Edited finding' && draft.items[0].commitId === 'two',
      'Recovery must preserve unsaved review prose, the saved comment, and its original commit');
    button('.pr-review-sheet__footer .is-primary').click(); await settle();
    assert(Number(published) === 1 && closed && submittedBody === 'Review summary with retries', 'Explicit submission must publish the saved edit and preserve review prose');
    return 'Saved draft comments support editing, retry and explicit submission';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runConfirmedPublication(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  try {
    for (const summary of [false, true]) {
      const finding = { ...reviewFixture().findings[0], state: 'OPEN' as const };
      const uncertain: NonNullable<ReviewDraftDto['reviewPublication']> = { state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: finding.updatedAt };
      const draft: ReviewDraftDto = reviewDraftFixture({ repo: stored.repo, number: stored.number, body: 'Review summary',
        event: summary ? 'APPROVE' : 'COMMENT', reviewPublication: summary ? uncertain : null, version: 4, updatedAt: finding.updatedAt,
        items: summary ? [] : [{ id: 'confirmed-finding', source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision,
          path: files[0].filename, side: 'RIGHT', line: 1, startLine: null, commitId: 'two', body: finding.body, included: true,
          published: false, publication: uncertain }] });
      let currentReview: AgentReviewDto = reviewFixture({ findings: [finding], draft });
      let savedReview = currentReview;
      let reads = 0;
      let checks = 0;
      const confirm = () => {
        const updated: ReviewDraftDto = { ...draft, body: summary ? '' : draft.body, event: 'COMMENT', reviewPublication: null, version: draft.version + 1,
          postedSummaryFindingIds: summary ? [finding.id] : [],
          items: draft.items.map(item => ({ ...item, published: true, publication: { ...uncertain, state: 'PUBLISHED' } })) };
        savedReview = { ...savedReview, draft: updated, findings: [{ ...finding, state: 'RESOLVED', version: finding.version + 1 }] };
        return updated;
      };
      const bridge = {
        getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => { throw new Error('No viewer available'); },
        fetchPrDiffFiles: async () => files,
        fetchPrDiffCommits: async () => commits,
        getAgentReview: async () => { reads++; return savedReview; },
        getReviewDraft: async () => savedReview.draft ?? draft,
        checkReviewDraftDelivery: async () => {
          checks++;
          return { draft: summary ? confirm() : draft, canRestore: false };
        },
        confirmReviewDraftCommentPosted: async () => confirm(),
      } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'getAgentReview' | 'getReviewDraft'
        | 'confirmReviewDraftCommentPosted' | 'checkReviewDraftDelivery'>;
      Object.assign(window, { bridge });
      const render = () => root.render(<ReviewDialog key={String(summary)} pr={remotePullRequest(stored, 'bob')} detail={stored}
        review={currentReview} onReviewChange={value => { currentReview = value; render(); }} onReviewSubmitted={() => {}} onClose={() => {}} />);
      flushSync(render); await settle();
      if (summary) {
        assert(fixtureElement<HTMLTextAreaElement>('textarea', host).value === '' && textButton('Post review', host).disabled
          && host.textContent?.includes('GitHub confirmed delivery'), 'An automatically confirmed review must clear its text and verdict and explain the result');
      }
      else {
        assert(reads === 0 && currentReview.findings[0].state === 'OPEN', 'An uncertain send must leave its finding open');
        textButton('Confirmed posted', host).click(); await settle();
      }
      assert(checks === 1, 'Opening the sheet must check all unconfirmed deliveries once');
      assert(Number(reads) === 1 && String(currentReview.findings[0].state) === 'RESOLVED' && currentReview.findings[0].version === finding.version + 1,
        `Confirming a posted ${summary ? 'review summary' : 'comment'} must refresh the resolved finding, not only the draft`);
      assert(currentReview.draft?.version === draft.version + 1 && host.textContent?.includes('Confirmed posted') === false,
        'The refreshed review must preserve the confirmed publication and clear its recovery controls');
    }
    return 'Confirmed publications refresh resolved findings for comments and review summaries';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runDeliveryChecks(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  const uncertain = { state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: review.createdAt } as const;
  try {
    for (const action of ['restore', 'move', 'stale']) {
      const move = action !== 'restore';
      let draft = reviewDraftFixture({ items: ['first', 'second'].map((id): ReviewDraftItemDto => ({
        id, source: 'MANUAL', findingId: null, findingRevision: null, path: files[0].filename, side: 'RIGHT', line: 1, startLine: null,
        commitId: move ? 'one' : 'two', body: id, included: true, published: false, publication: null,
      })) });
      const checks: Parameters<Bridge['checkReviewDraftDelivery']>[] = [];
      let finish = () => {};
      let sends = 0;
      const bridge = {
        getReviewDraft: async () => draft,
        getUserProfile: async () => { throw new Error('No viewer'); },
        fetchPrDiffFiles: async () => files,
        fetchPrDiffCommits: async () => commits,
        saveReviewDraft: async (_repo, _number, version, body, event) => (draft = { ...draft, version: version + 1, body, event }),
        submitReviewDraft: async () => {
          sends++;
          draft = { ...draft, version: draft.version + 1, items: draft.items.map(item => ({ ...item, publication: uncertain })) };
          throw new Error('GitHub API request failed with status 500.');
        },
        checkReviewDraftDelivery: async (...args) => {
          checks.push(args);
          const [, , version, id, restore, target] = args;
          if (version !== draft.version || id !== draft.id) throw new Error('Wrong draft or version');
          if (checks.length === 1) {
            await new Promise<void>(resolve => { finish = resolve; });
            draft = { ...draft, version: version + 1, items: draft.items.map(item => item.id === 'first'
              ? { ...item, published: true, publication: { ...uncertain, state: 'PUBLISHED' } } : item) };
          }
          // A delayed GitHub result might make a formerly missing comment ambiguous during a restore.
          if (restore && !move && checks.length === 2) return { draft, canRestore: false };
          if (restore) {
            draft = { ...draft, version: version + 1, items: draft.items.map(item => item.published
              ? item : { ...item, publication: null, commitId: target ?? item.commitId }) };
          }
          const moveToHead = action === 'stale' ? 'newer-head' : move ? stored.headSha : null;
          return { draft, canRestore: !restore, moveToHead: restore ? null : moveToHead };
        },
      } satisfies Pick<Bridge, 'getReviewDraft' | 'getUserProfile' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits'
        | 'saveReviewDraft' | 'submitReviewDraft' | 'checkReviewDraftDelivery'>;
      Object.assign(window, { bridge });
      flushSync(() => root.render(<ReviewDialog key={action} pr={remotePullRequest(stored, 'bob')} detail={stored}
        onClose={() => {}} onReviewSubmitted={() => {}} />));
      const post = () => textButton('Post review', host);
      await until(() => !post().disabled, 'The draft must load before submission');
      post().click();
      await until(() => checks.length > 0, 'An uncertain submission must check GitHub automatically');
      await settle();
      assert(checks.length === 1 && checks[0][4] === false && checks[0][5] === undefined && host.textContent?.includes('Checking delivery on GitHub')
        && !host.textContent.includes('status 500') && post().disabled, 'Check the entire batch once and replace the raw submission error');
      finish();
      if (action === 'stale') {
        await until(() => host.textContent?.includes('Refresh this pull request') === true, 'A new head requires another look');
        assert(!host.textContent?.includes('Move to current commit') && !host.textContent?.includes('Return all to pending')
          && post().disabled && sends === 1, 'A move cannot target a commit the user has not seen');
        continue;
      }
      const recovery = move ? 'Move to current commit' : 'Return all to pending';
      await until(() => host.textContent?.includes(recovery) === true, 'Offer one recovery action for missing comments');
      const summary = fixtureElement<HTMLTextAreaElement>('[aria-label="Review comment"]', host);
      changeInput(summary, 'Keep this local edit'); await settle();
      assert(!host.textContent?.includes('Confirmed posted') && !host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('first')
        && post().disabled && checks.length === 1, 'A confirmed comment must disappear, with no manual decisions or duplicate checks');
      textButton(recovery, host).click(); await settle();
      if (!move) {
        assert(host.textContent?.includes('Confirmed posted') && !host.textContent.includes('pending again') && post().disabled,
          'A restore that still has an uncertain result must keep submission locked and offer a manual check');
        textButton('Check again', host).click(); await settle();
        textButton(recovery, host).click(); await settle();
      }
      assert(checks.map(args => args[4]).join(',') === (move ? 'false,true' : 'false,true,false,true')
        && checks.at(-1)?.[5] === (move ? stored.headSha : undefined) && sends === 1, 'Only the explicit move may name a new commit. No check may resend');
      assert(draft.items[0].published && draft.items[1].publication === null && draft.items[1].commitId === stored.headSha
        && summary.value === 'Keep this local edit' && !post().disabled && host.textContent?.includes(move ? 'Moved the pending comments' : 'pending again'),
        'Recover only the missing comment, preserve unsaved prose and leave posting to the user');
    }
    return 'Review delivery checks never resend comments';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runApprovalCommitBinding(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  const submissions: Parameters<Bridge['submitReviewDraft']>[] = [];
  let writes = 0;
  let draft: ReviewDraftDto = reviewDraftFixture({ repo: stored.repo, number: stored.number, event: 'APPROVE', version: 0, updatedAt: review.createdAt });
  const bridge = {
    saveReviewDraft: async (_repo, _number, version, body, event) => { writes++; return (draft = { ...draft, body, event, version: version + 1 }); },
    submitReviewDraft: async (...request) => {
      submissions.push(request);
      return (draft = { ...draft, version: draft.version + 1 });
    },
    getAgentReview: async () => ({ ...review, draft }),
    getReviewDraft: async () => draft,
    fetchPullRequestDetailByRef: async () => stored,
  } satisfies Pick<Bridge, 'saveReviewDraft' | 'submitReviewDraft' | 'getAgentReview' | 'getReviewDraft' | 'fetchPullRequestDetailByRef'>;
  Object.assign(window, { bridge });
  const render = (key: string, headSha: string | null) => flushSync(() => root.render(<ReviewDialog key={key}
    pr={remotePullRequest(stored, 'bob')} detail={{ ...stored, headSha }} review={{ ...review, draft }}
    onReviewChange={() => {}} onReviewSubmitted={() => {}} onClose={() => {}} />));
  const submit = async () => {
    const button = host.querySelector<HTMLButtonElement>('.pr-review-sheet__footer .is-primary');
    assert(button !== null && !button.disabled, 'The approval submission must be available');
    button.click();
    await settle();
  };
  try {
    render('viewed', 'viewed-head'); await settle();
    render('viewed', 'new-head'); await settle();
    await submit();
    assert(JSON.stringify(submissions) === JSON.stringify([[stored.repo, stored.number, 1, '', 'APPROVE', 'viewed-head']]),
      'A later detail refresh must not move an approval from the commit shown when its dialog opened');

    render('missing', null); await settle();
    await submit();
    assert(writes === 1 && submissions.length === 1 && host.querySelector('[role="alert"]')?.textContent?.includes('Refresh the pull request') === true,
      'A review with no viewed commit must explain recovery without saving or publishing');
    render('missing', 'later-head'); await settle();
    await submit();
    assert(writes === 1 && submissions.length === 1, 'A head discovered after opening must not silently become the reviewed commit');
    return 'Approvals stay bound to the viewed commit';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runDelayedDraftClose(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  const pending = Promise.withResolvers<ReviewDraftDto>();
  const writes: string[] = [];
  let closes = 0;
  const bridge = {
    getReviewDraft: () => pending.promise,
    saveReviewDraft: async (_repo, _number, version, body, event) => {
      writes.push(body);
      return reviewDraftFixture({ repo: stored.repo, number: stored.number, version: version + 1, body, event });
    },
  } satisfies Pick<Bridge, 'getReviewDraft' | 'saveReviewDraft'>;
  Object.assign(window, { bridge });
  const render = (key: string) => flushSync(() => root.render(<ReviewDialog key={key}
    pr={remotePullRequest(stored, 'bob')} detail={stored} onReviewSubmitted={() => {}} onClose={() => { closes++; }} />));
  const close = async () => { textButton('Close', host).click(); await settle(); };
  try {
    render('loading'); await settle();
    const editor = fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Review comment"]', host);
    changeInput(editor, 'Keep this review'); await settle();
    await close();
    assert(closes === 0 && writes.length === 0 && editor.value === 'Keep this review', 'An unknown saved draft must not silently discard typed text');
    assert(host.textContent?.includes('close without saving') === true, 'The user must be told how to keep or explicitly discard their text');
    pending.resolve(reviewDraftFixture({ repo: stored.repo, number: stored.number, body: '' }));
    await settle();
    await close();
    assert(Number(closes) === 1 && writes.join() === 'Keep this review', 'Once loaded, closing must save the original text');

    const existing = Promise.withResolvers<ReviewDraftDto>();
    Object.assign(window, { bridge: { ...bridge, getReviewDraft: () => existing.promise } });
    render('existing'); await settle();
    changeInput(fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Review comment"]', host), 'New local prose'); await settle();
    existing.resolve(reviewDraftFixture({ repo: stored.repo, number: stored.number, body: 'Previously saved prose' })); await settle();
    await close();
    assert(Number(closes) === 1 && Number(writes.length) === 1, 'A late conflicting saved draft must preserve both versions until explicit discard');
    assert(host.querySelector('[role="alert"]')?.textContent?.includes('Copy your text') === true
      && fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Review comment"]', host).value === 'New local prose',
    'A loaded draft conflict must explain how to retain edits instead of waiting for another load');
    textButton('Close without saving', host).click(); await settle();
    assert(Number(closes) === 2, 'Discarding edits must remain an explicit available action');
    return 'Unloaded review drafts never silently discard edits';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runReviewBodyPreview(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  const bridge = {
    getReviewDraft: async () => reviewDraftFixture({ repo: stored.repo, number: stored.number, body: '' }),
  } satisfies Pick<Bridge, 'getReviewDraft'>;
  Object.assign(window, { bridge });
  try {
    flushSync(() => root.render(<ReviewDialog pr={remotePullRequest(stored, 'bob')} detail={stored} onReviewSubmitted={() => {}} onClose={() => {}} />));
    await settle();
    const editor = fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Review comment"]', host);
    changeInput(editor, '> quoted\n\nIs there a **real** use case?'); await settle();
    textButton('Preview', host).click(); await settle();
    const preview = fixtureElement('.pr-review-sheet .pull-diff-review__preview', host);
    assert(editor.hidden && preview.querySelector('blockquote')?.textContent?.trim() === 'quoted'
      && preview.querySelector('strong')?.textContent === 'real', 'Preview must render the review text as Markdown');
    textButton('Write', host).click(); await settle();
    assert(!editor.hidden && host.querySelector('.pr-review-sheet .pull-diff-review__preview') === null && editor.value.startsWith('> quoted'),
      'Write must bring back the same text');
    return 'Review text previews as Markdown';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}

export async function runSharedDraftViews(): Promise<string> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot('main');
  const target = { repo: stored.repo, number: stored.number };
  let draft = reviewDraftFixture({ ...target, version: 1 });
  const otherDraft = reviewDraftFixture({ ...target, version: 8, body: 'Separate repository review' });
  const first = { path: 'src/Example.java', side: 'RIGHT' as const, line: 1, startLine: null, startSide: null, body: 'From Changes', commitId: 'two' };
  const bridge = {
    getReviewDraft: async (_repo, _number, route) => route === 'other-workspace' ? otherDraft : draft,
    addReviewDraftComment: async (_repo, _number, version, item) => {
      assert(version === draft.version && item.expectedDraftId === draft.id, 'Each surface must add against the opened draft and saved version');
      const comment: ReviewDraftItemDto = { ...item, id: `comment-${version}`, source: 'MANUAL', findingId: null, findingRevision: null,
        included: true, published: false, publication: null };
      draft = { ...draft, items: [...draft.items, comment], version: version + 1 };
      return draft;
    },
    saveReviewDraft: async (_repo, _number, version, body, event) => {
      assert(version === draft.version, 'The review editor must use the same draft version');
      draft = { ...draft, body, event, version: version + 1 };
      return draft;
    },
  } satisfies Pick<Bridge, 'getReviewDraft' | 'addReviewDraftComment' | 'saveReviewDraft'>;
  Object.assign(window, { bridge });
  const views: Record<string, ReturnType<typeof usePendingReviewComments>> = {};
  function View({ name }: { name: string }) {
    const state = usePendingReviewComments(target);
    views[name] = state;
    return <div data-view={name}>{state.draft?.body}{state.comments.map(comment => <div key={comment.draftItemId}>{comment.body}</div>)}</div>;
  }
  try {
    flushSync(() => root.render(<>
      <PullRequestWorkspaceProvider workspaceId={review.workspaceId}><View name="changes" /><View name="ide" /></PullRequestWorkspaceProvider>
      <PullRequestWorkspaceProvider workspaceId="other-workspace"><View name="other" /></PullRequestWorkspaceProvider>
    </>));
    await settle();
    const firstIdeEdit = views.ide.onChange;
    await views.changes.onChange({ kind: 'add', comment: first }); await settle();
    await firstIdeEdit({ kind: 'add', comment: { ...first, line: 2, body: 'From the IDE' } }); await settle();
    const home = routedPullRequestBridge(window.bridge, review.workspaceId);
    await home.saveReviewDraft(target.repo, target.number, draft.version, 'From Home', 'COMMENT'); await settle();
    for (const name of ['changes', 'ide']) {
      assert(host.querySelector(`[data-view="${name}"]`)?.textContent === 'From HomeFrom ChangesFrom the IDE',
        'Both views must show the same summary and both comments after editing from different places');
    }
    assert(host.querySelector('[data-view="other"]')?.textContent === 'Separate repository review',
      'An equally named repository read through another route keeps its own draft');
    draft = { ...draft, id: 'another-repository', version: 0, body: '' };
    for (const attempt of [1, 2]) {
      const failure = await Promise.resolve().then(() => views.ide.onChange({ kind: 'add', comment: first })).then(() => '', error => String(error));
      assert(failure.includes('different repository'), 'A changed account cannot adopt the open draft, including on retry ' + attempt);
      await settle();
    }
    assert(draft.version === 0, 'Neither attempt writes to the replacement draft');
    return 'Home, Changes and the IDE share one pending review';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: previous });
  }
}
