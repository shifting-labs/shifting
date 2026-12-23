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

import '../../css/markdown-editor.css';
import { pr, timelineActivity, timelineComment, prDetail } from './pullRequest';
import { EMPTY_TIMELINE_PAYLOAD as payload, remotePullRequest } from '../model';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import type { AgentStreamMessage, AgentTaskDto, AgentTurnDto, Bridge, DiffCommitDto, DiffFileDto, InlineReviewCommentDto, LocalMergeDto, PullRequestDetailDto, PullRequestDto, PullRequestPageDto,
  PullRequestTaskLink, StartAgentTurnRequest } from '../../types';
import { SUMMARY_REQUEST, type TaskDiscussionDto } from '../../agents/discussions/contracts';
import PullOverview, { requestPullComment } from '../PullOverview';
import { MoreMenu } from '../../home/MoreMenu';
import PullRequestHeader from '../PullRequestHeader';
import { useScrolled } from '../../WorkHeader';
import { usePullRequestTaskActions } from '../PullRequestTaskActions';
import AgentReviewTab from '../agent-review/AgentReviewTab';
import PullDetails from '../PullDetails';
import PullsScreen, { ReviewDialog } from '../PullsScreen';
import MergeButton, { PullChecks } from '../MergeBox';
import ReviewTaskScreen from '../../agents/ReviewTaskScreen';
import { TaskPullRequestView } from '../../agents/TaskPullRequestPanel';
import type { AgentEventEnvelope } from '../../agents/events';
import { createPreviewBridge, previewTask } from '../../agents/fixtures/previewBridge';
import { taskStartKey } from '../../agents/taskStartPreferences';
import type { CodeHostRef } from '../code-tests/contracts';
import type { AgentReviewDto, ReviewDraftDto } from '../agent-review/contracts';
import { reviewDraftFixture, reviewFixture } from '../agent-review/fixtures/review';
import '../../css/base.css';
import '../../css/assistant.css';
import '../../css/tailwind.css';
import { assert, changeInput, closeMenu, controlTimers, element as fixtureElement, headerChoice, settle, textButton, until } from '../../fixtures/harness';
import { loadHandled } from '../../home/attention';
import { setCached } from '../../dataCache';
import { ZOOM_REFERENCE } from '../../githubReference';
import type { GoalItemDto, UnifiedWorkItem, WorkItemDto } from '../../workitems/contracts';


const file = (filename: string): DiffFileDto => ({ filename, status: 'modified', additions: 1, deletions: 1, patch: '@@ -1 +1 @@\n-old\n+new' });
const commits: DiffCommitDto[] = ['one', 'two'].map((sha, index): DiffCommitDto => ({ sha, parentSha: index === 0 ? 'base' : 'one', message: sha, author: null, authoredAt: null }));
const reviewDetail = (review: AgentReviewDto): PullRequestDetailDto => {
  assert(review.number !== null, 'This fixture requires a published review');
  return prDetail({
    id: 42, repo: review.repo, number: review.number, title: 'Review this retained pull request', htmlUrl: null, draft: true,
    mergeable: null, mergeableState: null, author: 'alice', updatedAt: null,
    body: 'Pull request implementation',
    deletions: 1,
    viewerCanWrite: false,
  });
};


/** A pull request tab, found by its accessible name. */
function view(label: string, scope: ParentNode = document): HTMLButtonElement {
  return fixtureElement<HTMLButtonElement>(`[role="tab"][aria-label^="${label}"]`, scope, `Missing ${label} view`);
}

export async function runMainScreen(keepMounted = false, explore = false, missingDiff: 'full' | 'status' | null = null): Promise<string> {
  const history = [...commits, ...Array.from({ length: 12 }, (_, index): DiffCommitDto => ({
    sha: `extra-${index}`, parentSha: index === 0 ? 'two' : `extra-${index - 1}`,
    message: `Additional change ${index + 1}`, author: null, authoredAt: null,
  }))];
  let detail: PullRequestDetailDto = prDetail({
    id: 7, repo: 'owner/repo', number: 7, title: 'Implementation', htmlUrl: null, draft: true,
    mergeable: null, mergeableState: null, author: 'alice', updatedAt: '2026-01-01T00:00:00Z',
    body: 'Original description',
    reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }], deletions: 1,
    viewerCanWrite: false,
  });
  const row = remotePullRequest(detail, 'bob');
  const comparisons: (string | undefined)[][] = [];
  let defaultReads = 0;
  let diffAvailable = missingDiff === null;
  let draft = reviewDraftFixture({ repo: detail.repo, number: detail.number, version: 0 });
  let poll: (() => void) | null = null;
  const originalTimeout = window.setTimeout;
  window.setTimeout = ((handler: TimerHandler, delay?: number, ...args: unknown[]) => {
    if (delay === 60_000 && typeof handler === 'function') {
      poll = () => handler(...args);
      return 1_000_000;
    }
    return originalTimeout(handler, delay, ...args);
  }) as typeof window.setTimeout;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPrs: async () => ({ pullRequests: [row], page: 0, pageSize: 50, totalPullRequests: 1, openPullRequests: 1, hasMore: false }),
    onPullRequestsSynced: () => () => {},
    listWorkspaces: async () => [],
    findAgentReview: async () => null,
    findPullRequestTask: async () => null,
    listAgentReviews: async () => [],
    listLocalReviewComments: async () => [],
    getReviewDraft: async () => draft,
    addReviewDraftComment: async (_repo, _number, version, comment) => {
      assert(version === draft.version, 'A staged comment must update the current saved draft');
      return draft = { ...draft, version: version + 1, items: [...draft.items, {
        ...comment, id: `manual-${version}`, source: 'MANUAL', findingId: null, findingRevision: null,
        included: true, published: false, publication: null,
      }] };
    },
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => missingDiff === 'status'
      ? { full: false as const, detail: null, status: { ciStatus: detail.ciStatus, mergeable: detail.mergeable, mergeableState: detail.mergeableState,
        checkRuns: detail.checkRuns, unavailableSections: detail.unavailableSections, viewerCanWrite: detail.viewerCanWrite } }
      : { full: true as const, detail, status: null },
    refreshAllPullRequestDetailByRef: async () => detail,
    fetchPrDiffFiles: async () => {
      defaultReads++;
      if (!diffAvailable) throw new Error('Pull request diff has not been refreshed');
      return [file('all.txt')];
    },
    fetchPrDiffCommits: async () => history,
    refreshPrDiffFiles: async (_repo, _number, base, head) => { comparisons.push([base, head]); return [file('selected.txt')]; },
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrs' | 'onPullRequestsSynced' | 'listWorkspaces' | 'listLocalReviewComments' | 'fetchPullRequestDetailByRef'
    | 'refreshPullRequestDetailByRef' | 'refreshAllPullRequestDetailByRef' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits'
    | 'refreshPrDiffFiles' | 'recordRecentTouch' | 'findAgentReview' | 'findPullRequestTask' | 'listAgentReviews' | 'getReviewDraft' | 'addReviewDraftComment'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  const button = (text: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>('button')].find(entry => entry.textContent?.includes(text));
    assert(found !== undefined, `Missing ${text} button`);
    return found;
  };
  const tick = async () => {
    const callback = poll;
    assert(callback !== null, 'Detail polling must schedule its next refresh');
    poll = null;
    callback();
    await settle();
  };
  try {
    flushSync(() => root.render(<PullsScreen repositoryScope={explore ? { workspaceId: 'workspace-1', repository: 'owner/repo' } : undefined} />));
    for (let attempts = 0; attempts < 45 && !host.textContent?.includes('Original description'); attempts++) await settle();
    assert(host.textContent?.includes('Original description') === true && host.querySelector('.attention-visit-status') === null
      && loadHandled()['pr:7'] === undefined,
    'A loaded PR must omit the visit label while its attention notification remains visible');
    view('Changes').click(); await settle();
    if (missingDiff !== null) {
      await until(() => host.textContent?.includes('Pull request diff has not been refreshed') === true, 'A missing snapshot must report the failed read');
      assert(defaultReads === 1, 'A failed read must wait for refresh instead of retrying in a loop');
      await tick();
      await until(() => defaultReads === 2, 'A completed detail refresh must retry the failed read even when its revision is unchanged');
      await settle();
      assert(Number(defaultReads) === 2 && host.textContent?.includes('Pull request diff has not been refreshed') === true, 'An unavailable snapshot must retain its error until another refresh');
      diffAvailable = true;
      await tick();
      await until(() => host.textContent?.includes('all.txt') === true && !host.textContent?.includes('Pull request diff has not been refreshed'), 'A rebuilt diff must replace the error without manual refresh');
      await tick();
      assert(Number(defaultReads) === 3, 'Successful snapshots must not reload on unchanged detail polls');
      return 'Missing diffs recover after detail refresh without losing successful snapshots';
    }
    if (explore) {
      assert(view('Code').getAttribute('aria-disabled') === 'false', 'Watched repositories must offer exploration before any task or review exists');
      view('Code').click(); await settle();
      assert(button('Create worktree to explore') !== undefined && host.textContent?.includes('additional memory'),
        'The Tears of time tab must offer explicit worktree creation and disclose memory use');
      return 'Watched PRs offer exploration before a review exists';
    }
    assert(view('Code').getAttribute('aria-disabled') === 'true', 'Unwatched repositories must not offer local code exploration');
    assert(view('Changes').getAttribute('aria-selected') === 'true', 'Changes is a direct view switch');
    const choice = fixtureElement<HTMLInputElement>('[aria-label="Select one: one"]', host, 'Main PR page must load its commit picker');
    assert(host.querySelector('[aria-label="Changes source"]') === null,
      'Published Changes must not offer a working-copy source selector');
    const tabs = host.querySelector('.pull-detail__views')?.getBoundingClientRect();
    const filesToggle = host.querySelector('.pull-changes__files-toggle')?.getBoundingClientRect();
    const collapse = host.querySelector('.pull-changes__bulk-toggle')?.getBoundingClientRect();
    assert(tabs !== undefined && filesToggle !== undefined && collapse !== undefined
      && filesToggle.top >= tabs.bottom && collapse.top >= tabs.bottom && filesToggle.left < collapse.left,
      'Changed files and Collapse all must start the Changes row beneath the tabs');
    assert(host.querySelectorAll('.pull-changes__toolbar').length === 1
      && host.querySelector('.pull-changes__toolbar')?.closest('.pull-detail__changes-tools') !== null,
      'The published diff must use one toolbar under the tabs');
    assert(host.querySelector('.pull-file-tree') === null, 'The side panel must start with its changed-file sidebar closed');
    const picker = fixtureElement<HTMLDetailsElement>('.pull-commit-picker', host, 'Published Changes must retain the commit picker');
    picker.open = true; await settle();
    const menu = picker.querySelector('.pull-commit-picker__menu')?.getBoundingClientRect();
    const pane = host.querySelector('.pull-detail')?.getBoundingClientRect();
    assert(menu !== undefined && pane !== undefined && menu.width > 100 && menu.left >= pane.left && menu.right <= pane.right,
      'The portaled commit picker must stay within the detail pane');
    const actions = fixtureElement('.pull-commit-picker__actions', host).getBoundingClientRect();
    const commitList = fixtureElement('.pull-commit-picker__list', host);
    assert(actions.bottom <= window.innerHeight && commitList.scrollHeight > commitList.clientHeight,
      'A long commit list must scroll while Save and Cancel remain visible');
    choice.click();
    await settle();
    assert(picker.open && comparisons.length === 0, 'Choosing a commit must keep the picker open without loading a comparison');
    textButton('Save', fixtureElement('.pull-commit-picker__actions', host)).click(); await settle();
    assert(Number(comparisons.length) === 1 && comparisons[0][0] === 'base' && comparisons[0][1] === 'one'
      && host.textContent?.includes('selected.txt') === true, 'Main PR commit selection must show the requested comparison');
    const add = fixtureElement<HTMLButtonElement>('[aria-label="Add a comment on new line 1"]', host, 'Reviewable PR must offer the shared inline composer');
    add.click();
    await settle();
    const input = fixtureElement<HTMLTextAreaElement>('.pull-diff-review textarea', host, 'Comment selection must open a composer');
    changeInput(input, 'Keep this pending review');
    await settle();
    button('Add to review').click();
    await settle();
    const checkSheet = async (submit: HTMLButtonElement) => {
      const focus = () => document.activeElement;
      submit.focus();
      submit.click(); await settle();
      const dialog = fixtureElement<HTMLDialogElement>('dialog.pr-sheet-overlay:modal', host, 'Review must block keyboard focus behind the sheet');
      const editor = fixtureElement<HTMLTextAreaElement>('[aria-label="Review comment"]', dialog);
      assert(focus() === editor && dialog.textContent?.includes('Keep this pending review'),
        'The sheet must focus the review body and include the staged comment');
      for (const shortcut of [{ key: 'f' }, { code: 'Digit5', altKey: true }]) {
        const event = new KeyboardEvent('keydown', { ...shortcut, metaKey: true, bubbles: true, cancelable: true });
        editor.dispatchEvent(event);
        assert(!event.defaultPrevented && focus() === editor, 'The PR list must leave shortcuts in the sheet alone');
      }
      submit.focus();
      assert(focus() === editor, 'The review opener must be inert while the sheet is open');
      dialog.requestClose(); await settle();
      assert(!dialog.isConnected && focus() === submit, 'Closing the sheet must return focus to Submit review');
    };
    await checkSheet(fixtureElement<HTMLButtonElement>('[aria-label="Submit review, 1 pending review comment"]', host, 'Inline review must stage one pending comment'));
    fixtureElement<HTMLButtonElement>('.pull-row[aria-pressed="true"]', host, 'The current PR must remain selected').click();
    await settle();
    view('Changes').click(); await settle();
    assert(host.querySelector('[aria-label="Submit review, 1 pending review comment"]') !== null,
      'Clicking the selected PR must retain its staged review comment');
    view('Changes').click(); await settle();

    detail = { ...detail, updatedAt: '2026-01-02T00:00:00Z', labels: [{ name: 'reviewed-label', color: 'aabbcc' }], recentActivity: [timelineActivity({ actor: 'alice', eventType: 'commented', timestamp: '2026-01-02T00:00:00Z', body: 'New timeline discussion', remoteId: 99 }, { ...payload, reactions: [{ content: '+1', count: 1, viewerHasReacted: false }] })] };
    await tick();
    assert(host.querySelector<HTMLInputElement>('[aria-label="Deselect one: one"]')?.checked === true && defaultReads === 1,
      'Discussion and reactions must not reset the selected commit or reload all changes');
    assert(host.querySelector('[aria-label="Submit review, 1 pending review comment"]') !== null,
      'Unrelated timeline updates must retain the pending review');
    assert(host.querySelector('.pulls-list')?.textContent?.includes('reviewed-label') === true,
      'The shared detail update must reconcile the visible list row');
    view('Overview').click();
    await settle();
    assert(host.textContent?.includes('New timeline discussion') === true, 'The overview must render the shared refreshed timeline');
    view('Changes').click();
    await settle();
    assert(host.querySelector<HTMLInputElement>('[aria-label="Deselect one: one"]')?.checked === true,
      'Returning to Changes must preserve the selected commit');
    detail = { ...detail, additions: 2 };
    await tick();
    assert(host.querySelector('[aria-label="Select one: one"]') !== null
      && host.querySelector('[aria-label="Submit review, 1 pending review comment"]') !== null,
    'Changed code must reset its obsolete range while keeping the staged review');

    view('Overview').click(); await settle();
    const zoom = fixtureElement<HTMLButtonElement>('[aria-label="Zoom pull request details"]', host, 'The list pane must offer the zoom action');
    zoom.click();
    await settle();
    assert(host.querySelector('.pull-detail.zoom-card') !== null && host.querySelector('.pull-detail.is-full') === null
      && host.querySelector('.zoom-scrim') !== null, 'Zoom must open a card over the list, not cover the window');
    assert(host.querySelector('.pull-detail.zoom-card .attention-visit-status') === null, 'The zoom header must omit the visit label');
    const zoomed = fixtureElement('.pull-detail.zoom-card', host);
    const submitSelector = '.work-head__tools button[aria-label="Submit review, 1 pending review comment"]';
    const submit = fixtureElement<HTMLButtonElement>(submitSelector, zoomed, 'The header must offer the staged review');
    view('Summary', zoomed).click(); await settle();
    assert(zoomed.querySelector(submitSelector) === submit, 'Summary must keep Submit review in the header');
    assert(submit.textContent === 'Submit1' && getComputedStyle(submit).backgroundColor === 'rgb(31, 136, 61)', `Submit is green: ${submit.textContent} ${getComputedStyle(submit).backgroundColor}`);
    // Open larger lives in the PR view's row; Changes inside the larger view opens its file sidebar.
    view('Changes', zoomed).click(); await settle();
    assert(host.querySelector('.pull-file-tree') !== null, 'Zoom must default the changed-file sidebar open');
    assert(zoomed.querySelector(submitSelector) === submit
      && zoomed.querySelectorAll('button[aria-label^="Submit review"]').length === 1,
      'Zoomed Changes must keep a single Submit review action');
    // The browser rail is fixed chrome painted above every layer, so a layer that reached under
    // it would be covered by the web page list instead of the page it was opened from.
    document.body.style.setProperty('--browser-rail-width', '220px');
    const railed = (selector: string) => host.querySelector(selector)?.getBoundingClientRect().left ?? -1;
    assert(railed('.pull-detail.zoom-card') >= 220 && railed('.zoom-scrim') >= 220,
      'A zoom layer must start where the browser rail ends');
    const dimmed = (x: number, y: number) => document.elementFromPoint(x, y)?.closest('.zoom-scrim') != null;
    assert(!dimmed(230, 10) && !dimmed(600, 10) && dimmed(230, 100),
      'The backdrop must leave the whole window row light, as it leaves the rail');
    const strip = getComputedStyle(fixtureElement('.zoom-scrim', host), '::before');
    assert(strip.top === '0px' && strip.height === '40px' && strip.left === '220px',
      'The backdrop must cover the page\'s own title in the window row, or it reads as the card\'s');
    document.body.style.removeProperty('--browser-rail-width');
    const full = fixtureElement<HTMLButtonElement>('[aria-label="Enter full screen"]', host, 'The zoom layer must offer full screen');
    full.click();
    await settle();
    assert(host.querySelector('.pull-detail.zoom-card.is-full') !== null && host.querySelector('.zoom-scrim') === null,
      'Full screen must drop the card and its backdrop');
    assert(host.querySelector('[aria-label="Exit full screen"]') !== null
      && host.querySelector('[aria-label="Close pull request details"]') !== null,
    'Full screen must keep both the way back to the card and the way out');
    assert(zoomed.querySelector(submitSelector) === submit, 'Full screen must keep Submit review at the end of the tabs');
    await checkSheet(submit);
    assert(host.querySelector('.pr-review-sheet') === null && host.querySelector('.pull-detail.zoom-card.is-full') === zoomed,
      'Escape must dismiss the sheet and keep the PR in full screen');
    if (keepMounted) {
      host.querySelector<HTMLInputElement>('[aria-label="Select one: one"]')?.click();
      await settle();
      return 'Compact Changes preview';
    }
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    assert(host.querySelector('.pull-detail.zoom-card') === null && host.querySelector('.pulls-list') !== null,
      'Escape must leave the zoom layer for the list, even from full screen');
    assert(host.querySelector('.pull-detail') !== null && loadHandled()['pr:7']?.label === 'Viewed',
      'Leaving zoom acknowledges the visit even when the PR remains in the regular detail pane');
    return 'Main PR page shares commit selection, timeline polling, row reconciliation, range invalidation, and the zoom layer';
  }
  finally {
    if (!keepMounted) { dispose(); }
    window.setTimeout = originalTimeout;
  }
}

/** A local review whose development task has since opened a pull request (taskPr) opens on that pull request. */
export async function runReviewWorkspace(local = false, taskPr = false): Promise<string> {
  const agent = createPreviewBridge('workspace-1', { replayThrough: Number.MAX_SAFE_INTEGER });
  const review = reviewFixture({ id: 'retained-review', state: 'CLOSED', closedAt: '2026-09-07T00:00:00Z', sourceTaskId: 'development-task',
    ...(local ? { number: null, sourceTaskId: 'development-task' } : {}) });
  review.task = { ...review.task, id: agent.events[0].taskId };
  const detail = local ? prDetail({}) : reviewDetail(review);
  const reviewReads: string[] = [];
  const codeSources: CodeHostRef[] = [];
  let historyReads = 0;
  let listReads = 0;
  let back = 0;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    getModelSettings: agent.getModelSettings,
    getAgentTurn: agent.getAgentTurn,
    getAgentReview: async id => {
      reviewReads.push(id);
      assert(id === review.id, 'Workspace reads must keep the exact retained review ID');
      return review;
    },
    findAgentReview: async () => { throw new Error('An exact retained review must not be replaced by the newest review'); },
    findPullRequestTask: async () => ({ workspaceId: review.workspaceId, taskId: 'development-task', taskState: 'OPEN', version: 1, linked: true }),
    getAgentTask: async () => previewTask(review.workspaceId, 'development-task'),
    listCodeFiles: async host => {
      codeSources.push(host);
      return { source: 'WORKING_COPY' as const, revision: review.runs[0].headSha,
        truncated: false, sourceFingerprint: null, targetRevision: null, savedExperiment: false, files: [] };
    },
    listCodeRuns: async () => [],
    readAgentReviewHistory: async (id, taskId, before, after) => {
      assert(id === review.id && taskId === review.task.id, 'Conversation history must stay scoped to the retained review and task');
      historyReads++;
      return agent.readAgentHistory(taskId, before, after);
    },
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPrs: async () => { listReads++; throw new Error('A review workspace must not load the PR list'); },
    fetchPullRequestDetailByRef: async (repo, number) => {
      if (local && taskPr && repo === review.repo && number === 77) return prDetail({ repo: review.repo, number: 77, title: 'Publish the reviewed fix' });
      assert(!local && repo === review.repo && number === review.number, 'A local review must never fetch a fake pull request');
      return detail;
    },
    getRelatedPullRequests: async (_workspaceId, taskId) => local && taskPr && taskId === 'development-task'
      ? [{ relation: 'THIS', direction: null, repo: review.repo, task: null,
        pullRequest: { number: 77, title: 'Publish the reviewed fix', state: 'open', draft: true, checks: null, body: null } }]
      : [],
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    fetchPrDiffFiles: async () => [file('reviewed.txt')],
    fetchPrDiffCommits: async () => commits,
    readWorktreeChanges: async (_host, request) => ({ scope: request.scope, selectedCommit: null, sourceFingerprint: 'review',
      baseSha: 'base', headSha: 'head', baseLabel: 'main', branch: 'feature', truncated: false,
      commits: [], staged: [], unstaged: [], untracked: [], files: [file('reviewed.txt')] }),
    listLocalReviewComments: async () => [],
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'getModelSettings' | 'getAgentTurn' | 'getAgentReview' | 'findAgentReview' | 'findPullRequestTask' | 'getAgentTask' | 'listCodeFiles' | 'listCodeRuns'
    | 'readAgentReviewHistory' | 'fetchAttentionPrs' | 'fetchPrs' | 'fetchPullRequestDetailByRef' | 'getRelatedPullRequests'
    | 'refreshPullRequestDetailByRef' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'readWorktreeChanges' | 'listLocalReviewComments' | 'recordRecentTouch'>;
  const originalBridge = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '1200px';
  host.style.height = '800px';
  try {
    flushSync(() => root.render(<ReviewTaskScreen workspaceId={review.workspaceId} reviewId={review.id} browserOpen={false}
      onBack={() => { back++; }} />));
    const loadingBack = host.querySelector<HTMLButtonElement>('button[aria-label="Back to tasks"]');
    assert(loadingBack !== null && loadingBack.title === 'Back to tasks' && loadingBack.textContent === '' && loadingBack.querySelector('svg.lucide-arrow-left') !== null,
      'The loading review task must expose an accessible back arrow');
    loadingBack.click();
    assert(back === 1, 'The loading review task back action must return to its task list');
    for (let attempt = 0; attempt < 20 && !host.textContent?.includes('I found one authentication regression.'); attempt++) await settle();
    const conversation = host.querySelector<HTMLElement>('[aria-label="Review agent conversation"]');
    const pane = host.querySelector<HTMLElement>('.pull-detail');
    assert(conversation?.textContent?.includes('I found one authentication regression.') === true,
      'The left workspace conversation must replay the review agent response');
    assert(pane !== null, 'The review workspace must show its side pane');
    if (taskPr) {
      await until(() => pane.textContent?.includes('Publish the reviewed fix') === true, 'A local review shows its development task\'s pull request');
    }
    if (!local || taskPr) {
      assert(pane.querySelector('[role="tab"][aria-label="Overview"]')?.getAttribute('aria-selected') === 'true',
      'A linked review, or a local one whose development task has a PR, must open its PR page beside the response by default');
      [...pane.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Changes')?.click(); await settle();
    }
    const firstView = pane?.querySelector('[role="tab"][aria-label="Changes"]');
    assert(firstView?.getAttribute('aria-selected') === 'true'
      && pane?.querySelector('.pull-diff-file') !== null && pane?.querySelector('.pull-file-tree') === null,
    'Local reviews and an explicitly opened WorkBench must start on Changes with the file tree closed');
    [...pane.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Summary')?.click(); await settle();
    assert(pane?.querySelector('.sm-review .rh__state') !== null && pane.querySelector('.sm-review [data-finding-id="finding-1"]') !== null,
      'The right PR pane must show the review’s own state and finding cards');
    assert(conversation.parentElement === pane.parentElement
      && Boolean(conversation.compareDocumentPosition(pane) & Node.DOCUMENT_POSITION_FOLLOWING),
    'Conversation and PR cards must be sibling panes in left-to-right order');
    assert(host.querySelector('.pulls-list') === null && listReads === 0 && host.querySelector('[aria-modal="true"]') === null,
      'The workspace layout must show neither a PR list nor a modal');
    assert(reviewReads.length >= (local ? 1 : 2) && reviewReads.every(id => id === review.id) && historyReads > 0,
      'Opening and loading the workspace must retain its exact review identity');
    assert(!host.textContent?.includes('Summary & comments') && host.querySelector('.agr-strip__tabs') === null,
      'Review cards must not restore Summary or Activity subtabs');
    const divider = host.querySelector<HTMLElement>('[aria-label="Resize side panel"]');
    assert(divider !== null && divider.nextElementSibling === pane && getComputedStyle(divider).cursor === 'col-resize',
      'The review workspace must use the same visible draggable separator as development tasks');
    const initialWidth = pane.getBoundingClientRect().width;
    const initialConversationWidth = conversation.getBoundingClientRect().width;
    const drag = async (distance: number) => {
      const startX = divider.getBoundingClientRect().left;
      divider.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0, clientX: startX }));
      await settle();
      assert(divider.classList.contains('is-resizing'), 'Dragging must show the shared active divider state');
      window.dispatchEvent(new MouseEvent('mousemove', { clientX: startX + distance }));
      await settle();
      window.dispatchEvent(new MouseEvent('mouseup'));
      await settle();
      assert(!divider.classList.contains('is-resizing') && document.body.style.cursor === '' && document.body.style.userSelect === '',
        'Releasing the divider must restore normal pointer and text selection');
    };
    await drag(80);
    const resizedWidth = pane.getBoundingClientRect().width;
    assert(Math.abs(initialWidth - resizedWidth - 80) < 1
      && Math.abs(conversation.getBoundingClientRect().width - initialConversationWidth - 80) < 1,
    `Dragging must resize the visible panes immediately, including when CSS constrained the starting width: PR ${initialWidth} -> ${resizedWidth}, conversation ${initialConversationWidth} -> ${conversation.getBoundingClientRect().width}`);
    pane.querySelector<HTMLButtonElement>('[role="tab"][aria-label="Overview"]')?.click(); await settle();
    const learningTab = [...pane.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Changes');
    assert(learningTab !== undefined, 'The resized PR must retain its learning tab');
    learningTab.click(); await settle();
    assert(Math.abs(pane.getBoundingClientRect().width - resizedWidth) < 1,
      'Changing PR tabs must retain the user-selected pane width');
    await drag(5000);
    assert(pane.style.getPropertyValue('width') === '360px', 'The shared pane minimum must keep the PR readable');
    await drag(-5000);
    assert(pane.style.getPropertyValue('width') === '1600px' && conversation.getBoundingClientRect().width > 0
      && pane.getBoundingClientRect().right <= host.getBoundingClientRect().right + 1,
    'The shared maximum and CSS bounds must retain the conversation without overflowing the workspace');
    const codeTab = [...pane.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Code');
    assert(codeTab !== undefined, 'A retained reviewer must offer Tears of time');
    codeTab.click(); await settle();
    assert(codeSources.length > 0 && codeSources.every(source => source.kind === 'review' && source.reviewId === review.id),
      'A reviewer workspace must keep its exact review worktree even when a matching development task exists');
    const files = pane.querySelector<HTMLElement>('[aria-label="Files"]');
    const fileList = files?.querySelector<HTMLElement>('.ct-files__list');
    assert(files !== null && fileList !== undefined && fileList !== null
      && fileList.getBoundingClientRect().top - files.getBoundingClientRect().top < 50,
    'Ended reviews must keep file filters compact and start the file list at the top of Tears of time');
    assert(pane.querySelector('[aria-label="Review of development changes"]') === null,
      'A reviewer workspace must not mount the development Summary or replace its conversation stream');
    if (!local) {
      // With a pull request, the review shares its header, and the window's Back leaves the page.
      assert(host.querySelectorAll('.work-head').length === 1 && host.querySelector('[aria-label="Back to tasks"]') === null, 'A linked review has its pull request\'s header beside its own bar');
      return 'Retained review workspace replays its conversation beside review cards';
    }
    const loadedBack = conversation.querySelector<HTMLButtonElement>('button[aria-label="Back to tasks"]');
    assert(loadedBack !== null && loadedBack.title === 'Back to tasks' && loadedBack.textContent === '' && loadedBack.querySelector('svg.lucide-arrow-left') !== null,
      'Local review task headers must retain the accessible back arrow');
    const header = loadedBack.closest<HTMLElement>('.agt-screen-head');
    // The conversation's header is the task bar's height, so its rule meets the panel bar's.
    assert(header !== null && getComputedStyle(header).gap === '4px' && getComputedStyle(header).paddingRight === '10px'
      && getComputedStyle(header).minHeight === '44px' && loadedBack.getBoundingClientRect().width === 34 && loadedBack.getBoundingClientRect().height === 34,
    `Local review task headers must share the task bar layout (${getComputedStyle(header ?? document.body).paddingRight} ${getComputedStyle(header ?? document.body).minHeight} ${loadedBack.getBoundingClientRect().width}x${loadedBack.getBoundingClientRect().height})`);
    loadedBack.click();
    assert(Number(back) === 2, 'The local review workspace back action must return to its task list');
    return 'Local review workspace keeps its reviewer conversation without fetching PR details';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runOpenReviewWorkspaceStream(): Promise<string> {
  const agent = createPreviewBridge('workspace-1', { replayThrough: Number.MAX_SAFE_INTEGER });
  const review = reviewFixture({ id: 'open-review' });
  review.task = { ...review.task, id: agent.events[0].taskId };
  const detail = reviewDetail(review);
  const sent = { ...agent.events[0], eventId: 'sent-after-remount', sequence: agent.events.length + 1, turnId: 'turn-after-remount',
    payload: { text: 'Check the new head again', attachments: [], deliveryKind: 'TURN' } } as AgentEventEnvelope;
  let delivered = false;
  // Main keeps one reader per renderer and review: a later subscription silently replaces the earlier one.
  const streams: { listener: (message: AgentStreamMessage) => void; live: boolean }[] = [];
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    getModelSettings: agent.getModelSettings,
    getAgentTurn: agent.getAgentTurn,
    getAgentReview: async () => review,
    findPullRequestTask: async () => null,
    readAgentReviewHistory: async (_id, taskId, before, after) => {
      const page = await agent.readAgentHistory(taskId, before, after);
      return delivered && before === undefined && after === undefined
        ? { ...page, events: [...page.events, sent], latestSequence: sent.sequence } : page;
    },
    subscribeAgentReview: async (_id, _after, listener) => {
      for (const stream of streams) stream.live = false;
      const stream = { listener, live: true };
      streams.push(stream);
      return () => { stream.live = false; };
    },
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    fetchPrDiffFiles: async () => [file('reviewed.txt')],
    fetchPrDiffCommits: async () => commits,
    listLocalReviewComments: async () => [],
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'getModelSettings' | 'getAgentTurn' | 'getAgentReview' | 'findPullRequestTask' | 'readAgentReviewHistory'
    | 'subscribeAgentReview' | 'fetchAttentionPrs' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef'
    | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'listLocalReviewComments' | 'recordRecentTouch'>;
  const originalBridge = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '1200px';
  host.style.height = '800px';
  const conversation = () => host.querySelector<HTMLElement>('[aria-label="Review agent conversation"]')?.textContent ?? '';
  try {
    flushSync(() => root.render(<ReviewTaskScreen workspaceId={review.workspaceId} reviewId={review.id} browserOpen={false} onBack={() => {}} />));
    for (let attempt = 0; attempt < 20 && !(conversation().includes('I found one authentication regression.') && streams.length > 0); attempt++) await settle();
    await settle();
    const pane = host.querySelector<HTMLElement>('.pull-detail');
    [...pane?.querySelectorAll<HTMLButtonElement>('button') ?? []].find(button => button.getAttribute('aria-label') === 'Changes')?.click(); await settle();
    [...pane?.querySelectorAll<HTMLButtonElement>('button') ?? []].find(button => button.getAttribute('aria-label') === 'Summary')?.click(); await settle();
    const cards = () => pane?.querySelector('.sm-review .rh__state') != null && pane.querySelector('.sm-review [data-finding-id]') !== null;
    assert(pane !== null && cards(), 'The open review must show its cards beside the conversation');
    // Leaving and returning to Summary remounts its cards while the conversation stays mounted.
    pane.querySelector<HTMLButtonElement>('[role="tab"][aria-label="Overview"]')?.click();
    await settle();
    [...pane.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Summary')?.click();
    await settle();
    assert(cards(), 'Returning to Summary must show the cards again');
    delivered = true;
    for (const stream of streams.filter(item => item.live)) {
      stream.listener({ subscriptionId: 'review-stream', taskId: review.task.id, kind: 'changed', sequence: sent.sequence, turnId: sent.turnId });
    }
    for (let attempt = 0; attempt < 40 && !conversation().includes('Check the new head again'); attempt++) await new Promise(resolve => setTimeout(resolve, 25));
    assert(conversation().includes('Check the new head again'), 'A message delivered after the cards remount must reach the conversation');
    assert(streams.length === 1, `The review workspace must open one review stream for both panes, opened ${streams.length}`);
    return 'Open review workspace keeps its conversation live after Summary remounts';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runOverlayChangesStream(): Promise<string> {
  const asked = reviewFixture({ id: 'asked-review' });
  // A question asked from a finding on Changes leaves the review running until its answer arrives.
  let review: AgentReviewDto = { ...asked, activeTurn: { id: 'turn-ask', state: 'RUNNING', startedAt: '2026-09-06T16:03:00Z', cancellationRequestedAt: null },
    task: { ...asked.task, mutationClaim: 'TURN' } };
  const detail = reviewDetail(review);
  const streams: { listener: (message: AgentStreamMessage) => void; live: boolean }[] = [];
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    getAgentReview: async () => review,
    subscribeAgentReview: async (_id, _after, listener) => {
      for (const stream of streams) stream.live = false;
      const stream = { listener, live: true };
      streams.push(stream);
      return () => { stream.live = false; };
    },
    findPullRequestTask: async () => null,
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    setPrAttentionHandled: async () => {},
    fetchMergeMode: async () => ({ mergeQueue: false }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    fetchPrDiffFiles: async () => [file('reviewed.txt')],
    fetchPrDiffCommits: async () => commits,
    listLocalReviewComments: async () => [],
    listReviewDiscussions: async () => [],
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'getAgentReview' | 'subscribeAgentReview' | 'findPullRequestTask' | 'fetchAttentionPrs'
    | 'setPrAttentionHandled' | 'fetchMergeMode' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'fetchPrDiffFiles'
    | 'fetchPrDiffCommits' | 'listLocalReviewComments' | 'listReviewDiscussions' | 'recordRecentTouch'>;
  const originalBridge = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '1200px';
  host.style.height = '800px';
  // A running review shows on the header's folded task side.
  const busy = () => host.querySelector('.work-head__status[data-status="running"]') !== null;
  const live = () => streams.filter(stream => stream.live);
  try {
    flushSync(() => root.render(<PullsScreen initialPr={{ repo: review.repo, number: review.number ?? 0 }} initialReviewId={review.id}
      repositoryScope={{ workspaceId: review.workspaceId, repository: review.repo }} onClose={() => {}} />));
    for (let attempt = 0; attempt < 30 && !busy(); attempt++) await settle();
    assert(host.querySelector('[role="tab"][aria-label="Overview"]')?.getAttribute('aria-selected') === 'true',
      'A review opened from the task list must start on its PR page');
    [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Changes')?.click();
    for (let attempt = 0; attempt < 30 && !(busy() && host.querySelector('.pull-diff-file') !== null && live().length === 1); attempt++) await settle();
    assert(busy() && host.querySelector('.pull-diff-file') !== null, 'Opening Changes must show the diff while the header still shows the running review');
    assert(live().length === 1, `Changes must follow the review it draws findings from, found ${live().length} live streams`);
    review = { ...asked, version: asked.version + 1 };
    for (const stream of live()) stream.listener({ subscriptionId: 'review-stream', taskId: review.task.id, kind: 'changed', sequence: 1, turnId: 'turn-ask' });
    for (let attempt = 0; attempt < 40 && busy(); attempt++) await new Promise(resolve => setTimeout(resolve, 25));
    assert(!busy(), 'An answer that arrives while Changes is shown must reach it without a tab switch');
    [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.getAttribute('aria-label') === 'Summary')?.click();
    for (let attempt = 0; attempt < 30 && streams.length < 2; attempt++) await settle();
    assert(streams.length === 2 && live().length === 1, `Summary must take the one review stream over from Changes, opened ${streams.length}, live ${live().length}`);
    return 'Review overlay follows its review on Changes';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runMergeWhenReady(): Promise<string> {
  const running = prDetail({
    headSha: 'displayed-head', ciStatus: 'PENDING', mergeableState: 'blocked', viewerCanWrite: true,
    checkRuns: [{ remoteId: 1, name: 'PR tests', status: 'in_progress', conclusion: null,
      detailsUrl: null, source: 'check_run', startedAt: null, completedAt: null, category: 'pending' }],
  });
  const passing: PullRequestDetailDto = { ...running, ciStatus: 'PASSING', mergeableState: 'clean', checkRuns: [{ ...running.checkRuns[0], status: 'completed', conclusion: 'success', category: 'successful' }] };
  const pr = remotePullRequest(running, 'bob');
  const { host, root, dispose } = createFixtureRoot();
  const originalBridge = window.bridge;
  const merges: Parameters<Bridge['mergePr']>[] = [];
  const removals: Parameters<Bridge['removePrFromMergeQueue']>[] = [];
  const cancellations: Parameters<Bridge['cancelLocalMerge']>[] = [];
  const timers = controlTimers(5_000);
  const waiting: LocalMergeDto = { state: 'WAITING', headSha: 'displayed-head', message: 'Waiting for checks. Keep Shifting running.' };
  let local: LocalMergeDto | null = null;
  let delayedStatus: Promise<LocalMergeDto | null> | undefined;
  let fallback = false;
  let merging = Promise.withResolvers<void>();
  let queue = true;
  let refreshes = 0;
  const bridge = {
    mergePr: async (...args) => {
      merges.push(args);
      await merging.promise;
      if (fallback) local = waiting;
      return { merged: args[3] === 'default', queued: queue, autoMergeEnabled: !queue && !fallback && args[3] === 'when-ready',
        localQueued: fallback, message: local?.message ?? '', sha: null };
    },
    fetchLocalMerge: async id => {
      assert(id === running.id, 'Only this PR’s local queue entry may be read');
      return delayedStatus ?? local;
    },
    cancelLocalMerge: async (...args) => { cancellations.push(args); local = null; },
    removePrFromMergeQueue: async (...args) => { removals.push(args); },
    fetchMergeMode: async () => ({ mergeQueue: queue }),
  } satisfies Pick<Bridge, 'mergePr' | 'removePrFromMergeQueue' | 'fetchMergeMode' | 'fetchLocalMerge' | 'cancelLocalMerge'>;
  Object.assign(window, { bridge: { ...originalBridge, ...bridge } });
  const render = (detail: PullRequestDetailDto, key: string) => flushSync(() => root.render(
    <MergeButton key={key} pr={pr} detail={detail} onRefresh={async () => { refreshes++; }} onDetailUpdate={() => {}} />,
  ));
  const button = (label: string) => [...host.querySelectorAll<HTMLButtonElement>('.merge-box__action button')].find(each => each.textContent?.trim() === label);
  try {
    render(running, 'queue');
    await until(() => button('Merge when ready') !== undefined, 'A queue repository must offer Merge when ready while checks run');
    assert(!button('Merge when ready')?.disabled && button('Merge when ready')?.dataset.variant === 'default', 'Behind the header\'s button, Merge when ready is the one primary action');
    button('Merge when ready')?.click();
    button('Merge when ready')?.click();
    await settle();
    assert(merges.length === 1 && JSON.stringify(merges[0]) === JSON.stringify([pr.id, running.repo, running.number, 'when-ready', running.headSha]),
      'Merge when ready must send the displayed head once even on a double click');
    assert(button('Enqueuing…')?.disabled === true && refreshes === 0, 'The box shows Enqueuing while the write runs');
    merging.resolve();
    await until(() => refreshes === 1, 'A successful write refreshes the pull request');
    assert(button('Queued')?.disabled === true && button('Merge when ready') === undefined,
      'Until GitHub reports the queue, the button stays disabled as Queued rather than offering the merge again');

    queue = false;
    render(running, 'auto');
    await until(() => button('Merge when ready') !== undefined, 'Without a queue, running checks offer auto-merge');
    button('Merge when ready')?.click();
    await settle();
    assert(Number(merges.length) === 2 && merges[1][3] === 'when-ready', 'Auto-merge uses the when-ready strategy');
    await until(() => button('Auto-merge on')?.disabled === true, 'Without a queue, the sent request reads Auto-merge on');

    render({ ...running, recentActivity: [timelineActivity({ eventType: 'auto_merge_enabled' })] }, 'scheduled');
    await settle();
    assert(host.textContent?.includes('Merges when checks pass') && button('Cancel') !== undefined, 'Scheduled auto-merge offers Cancel');
    button('Cancel')?.click();
    button('Cancel')?.click();
    await settle();
    assert(removals.length === 1 && JSON.stringify(removals[0]) === JSON.stringify([running.repo, running.number, true]),
      'Cancelling a waiting merge must disable auto-merge once rather than dequeue');

    fallback = true;
    const previousRefreshes = refreshes;
    render(running, 'fallback');
    await until(() => !!button('Merge when ready'), 'Running checks offer Merge when ready');
    button('Merge when ready')?.click();
    await until(() => button('Cancel')?.disabled === false, 'The local queue offers Cancel after GitHub declines auto-merge');
    assert(host.textContent?.includes('Queued in Shifting') && host.textContent.includes(waiting.message) && !host.textContent.includes('Auto-merge on'),
      'The box identifies who is waiting and says to keep Shifting running');
    assert(refreshes === previousRefreshes, 'Cancel is available without waiting for a remote refresh');
    const stale = Promise.withResolvers<LocalMergeDto>();
    delayedStatus = stale.promise;
    assert(timers.tick() === 1, 'One read follows the local queue');
    delayedStatus = undefined;
    button('Cancel')?.click();
    button('Cancel')?.click();
    await until(() => !!button('Merge when ready'), 'Cancellation releases the merge action');
    stale.resolve(waiting);
    await settle();
    assert(JSON.stringify(cancellations) === JSON.stringify([[pr.id, waiting.headSha]]) && removals.length === 1 && !button('Cancel') && timers.tick() === 0,
      'Cancel the exact local entry once, ignore stale replies and leave GitHub alone');

    local = waiting;
    render(passing, 'reopened');
    await until(() => button('Cancel')?.disabled === false, 'Reopening after checks pass still finds the local queue');
    assert(!button('Merge'), 'A queued PR cannot also be merged directly');
    local = { ...waiting, state: 'SENDING', message: 'Sending to GitHub…' };
    timers.tick();
    await until(() => button('Cancel')?.disabled === true && host.textContent?.includes('Sending to GitHub…') === true, 'Cancel is disabled once the merge is on its way');
    const before = refreshes;
    local = null;
    timers.tick();
    await until(() => refreshes === before + 1 && !button('Cancel'), 'The PR refreshes when GitHub takes over');
    assert(timers.tick() === 0, 'The local poll ends after handoff');

    local = waiting;
    render(running, 'failure');
    await until(() => !!button('Cancel'), 'A local entry is restored during CI');
    local = { ...waiting, state: 'STOPPED', message: 'Merge stopped because checks failed.' };
    timers.tick();
    await until(() => host.textContent?.includes('Merge stopped because checks failed.') === true, 'The box explains why the merge stopped');
    assert(!button('Cancel') && Number(merges.length) === 3 && timers.tick() === 0, 'Stopped merges are never resubmitted by polling');
    render({ ...running, headSha: 'new-head' }, 'failure');
    await settle();
    assert(!host.textContent?.includes('Merge stopped'), 'A new head does not inherit the older commit’s failure');

    local = null;
    fallback = false;
    merging = Promise.withResolvers<void>();
    render(passing, 'direct');
    await until(() => button('Merge') !== undefined, 'Without a queue, passing checks offer Merge');
    assert(!fixtureElement('.merge-box', host).checkVisibility(), 'What merging waits on stays behind the header\'s button');
    fixtureElement<HTMLButtonElement>('.merge-button > button', host).click(); await settle();
    assert(fixtureElement('.merge-box', host).checkVisibility() && host.textContent?.includes('checks passed') === true || host.textContent?.includes('check passed') === true, 'Pressed, it says what merging waits on');
    button('Merge')?.click();
    await settle();
    assert(Number(merges.length) === 3 && host.textContent?.includes(`Merge #${passing.number} into ${passing.baseRef}?`), 'Merge first asks in the box');
    assert(document.activeElement === button('Cancel'), 'The confirm starts on Cancel');
    button('Cancel')?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await settle();
    assert(button('Cancel') === undefined && Number(merges.length) === 3 && fixtureElement('.merge-box', host).checkVisibility(), 'Escape cancels the confirm without merging or closing');
    button('Merge')?.click();
    await settle();
    button('Merge')?.click();
    await settle();
    assert(Number(merges.length) === 4 && merges[3][3] === 'default', 'The second Merge merges directly');
    return 'Merge when ready schedules and cancels during CI, and direct merge asks first';
  }
  finally {
    merging.resolve();
    dispose();
    timers.restore();
    Object.assign(window, { bridge: originalBridge });
  }
}
export async function runMergeQueueRemoval(keepMounted = false): Promise<string> {
  const longName = 'ci / test (plugin/connector-elasticsearch-with-a-very-long-matrix-name, jdk 21, ubuntu-latest)';
  const detail: PullRequestDetailDto = { ...reviewDetail(reviewFixture()), draft: false, viewerCanWrite: true,
    recentActivity: [timelineActivity({ actor: 'github-merge-queue', eventType: 'removed_from_merge_queue', timestamp: '2026-10-17T07:39:43Z', remoteId: 71 }, { ...payload, mergeQueueRemoval: {
        reason: 'failed_checks', commitUrl: 'https://github.com/owner/repo/commit/queue-sha',
        failedChecks: [
          { name: 'core-ci / run-ci-tests (integration-6, standard)', url: 'https://github.com/owner/repo/actions/runs/1/job/2' },
          { name: 'run-e2e-test / e2e-tests', url: 'https://github.com/owner/repo/actions/runs/3/job/4' },
        ],
      } })],
    checkRuns: [
      { remoteId: 1, name: 'PR tests', status: 'completed', conclusion: 'success', detailsUrl: null, source: 'check_run', startedAt: null, completedAt: null, category: 'successful' as const },
      { remoteId: 77, name: longName, status: 'completed', conclusion: 'failure', detailsUrl: 'https://github.com/owner/repo/actions/runs/7/job/77',
        source: 'job', startedAt: '2026-10-17T07:00:00Z', completedAt: '2026-10-17T07:02:14Z', category: 'failing' as const },
    ],
  };
  const { host, root, dispose } = createFixtureRoot();
  const originalBridge = window.bridge;
  const opened: string[] = [];
  const logs: unknown[][] = [];
  const reruns: unknown[][] = [];
  Object.assign(window, { bridge: { ...originalBridge, openInAppBrowser: async (url: string) => { opened.push(url); },
    fetchMergeMode: async () => ({ mergeQueue: true }),
    rerunFailedPrChecks: async (...args: unknown[]) => { reruns.push(args); },
    getPrCheckLog: async (...args: unknown[]) => { logs.push(args); return { text: '[ERROR] Tests run: 214, Failures: 1\njava.lang.AssertionError: expected NONE but was ALL', unavailableReason: null }; } } });
  try {
    host.style.width = '360px';
    const props = { pr: remotePullRequest(detail, 'bob'), detail, onRefresh: async () => {} };
    flushSync(() => root.render(<><div style={{ display: 'flex', justifyContent: 'end' }}><MergeButton {...props} onDetailUpdate={() => {}} /></div><PullChecks {...props} /></>));
    await settle();
    fixtureElement<HTMLButtonElement>('.merge-button > button', host).click(); await settle();
    assert(host.textContent?.includes('Removed from queue') && host.textContent.includes('Checks failed on the queue branch'), 'The box names why GitHub removed the PR');
    assert(host.textContent?.includes('Checks failed on the merge-queue commit.') === false, 'Queue failures must not repeat the explanation above the failed checks');
    const toggle = host.querySelector<HTMLButtonElement>('.pr-queue-removal__toggle');
    assert(toggle !== null && toggle.textContent?.trim() === 'View failed checks (2)', 'Queue failures must offer a compact button with the failed count');
    const link = fixtureElement<HTMLAnchorElement>('.pr-queue-removal li a', host, 'Failed checks must offer direct job links');
    assert(!link.checkVisibility() && toggle.getAttribute('aria-expanded') === 'false', 'Failed checks must start collapsed');
    toggle.click();
    await settle();
    assert(link.checkVisibility() && toggle.getAttribute('aria-expanded') === 'true', 'View failed checks must expand the job links');
    link.click();
    await settle();
    assert(opened[0] === detail.recentActivity[0].payload.mergeQueueRemoval?.failedChecks[0].url,
      'Failed check links must open the exact merge-queue job in the embedded browser');

    const names = [...host.querySelectorAll('.merge-check__name')].map(each => each.textContent);
    assert(names[0] === longName, 'Failed checks come first');
    fixtureElement<HTMLButtonElement>('.merge-check.is-failing [aria-label="Show log"]', host).click();
    await until(() => host.querySelector('.merge-check__log mark') !== null, 'The log unfolds under its row with errors marked');
    assert(JSON.stringify(logs[0]) === JSON.stringify([detail.repo, detail.number, 77]), 'The log reads the job by its ID');
    fixtureElement<HTMLButtonElement>('[aria-label="Run the failed checks again"]', host).click();
    await settle();
    assert(reruns.length === 1 && host.querySelector('[aria-label="Rerun requested"]') !== null, 'The checks offer to run the failed ones again');
    const wide = [...host.querySelectorAll<HTMLElement>('.merge-box, .merge-box *, .pull-details__section, .pull-details__section *')].filter(each => each.scrollWidth > each.clientWidth + 9 && getComputedStyle(each).overflowX !== 'hidden' && getComputedStyle(each).overflowX !== 'auto');
    assert(fixtureElement<HTMLElement>('.merge-box', host).scrollWidth <= 360 && wide.length === 0, `Nothing in the box scrolls sideways at 360px (${wide.map(each => each.className).join(', ')})`);
    return 'Merge queue removal shows reasons and opens exact failed jobs';
  }
  finally {
    if (!keepMounted) {
      host.style.width = '';
      dispose();
      Object.assign(window, { bridge: originalBridge });
    }
  }
}
export async function runActionSheetDismissal(): Promise<string> {
  const detail = { ...reviewDetail(reviewFixture()), draft: false, viewerCanWrite: true };
  const pr = remotePullRequest(detail, 'bob');
  const { host, root, dispose } = createFixtureRoot();
  const originalBridge = window.bridge;
  let closes = 0;
  const empty: ReviewDraftDto = reviewDraftFixture({ repo: detail.repo, number: detail.number, version: 0, updatedAt: '2026-09-06T16:20:00Z' });
  Object.assign(window, { bridge: { ...originalBridge, getReviewDraft: async () => empty } });
  const close = () => { closes++; };
  try {
    {
      closes = 0;
      flushSync(() => root.render(<ReviewDialog pr={pr} detail={detail} review={null} onClose={close} onReviewSubmitted={() => {}} />));
      await settle();
      assert(document.activeElement === host.querySelector('textarea'), 'The sheet must retain its initial focus target');
      const header = host.querySelector('.pr-review-sheet__header')?.getBoundingClientRect();
      const closeButton = host.querySelector('[aria-label="Close review dialog"]')?.getBoundingClientRect();
      assert(header !== undefined && closeButton !== undefined && header.height < 100 && closeButton.width <= 40 && closeButton.height <= 40,
        'Sheet headers must keep the close button compact instead of stretching with the content');
      const dialog = fixtureElement<HTMLDialogElement>('dialog:modal', host);
      const handled = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
      handled.preventDefault();
      dialog.dispatchEvent(handled);
      fixtureElement('.pr-review-sheet', host).dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
      assert(closes === 0, 'Handled Escape and presses inside the sheet must not dismiss it');
      dialog.requestClose();
      assert(Number(closes) === 1 && dialog.open, 'The native cancel request must defer dismissal to the draft save handler');
      dialog.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
      assert(Number(closes) === 2, 'A backdrop press must dismiss the sheet');
    }
    return 'The review sheet preserves dismissal and busy behavior';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runReviewSheet(): Promise<string> {
  const draft: ReviewDraftDto = reviewDraftFixture({ version: 4, updatedAt: '2026-09-06T16:20:00Z',
    items: [{ id: 'item-1', source: 'AGENT_FINDING', findingId: 'finding-1', findingRevision: 1, path: 'src/Finding.java', side: 'RIGHT',
      commitId: reviewFixture().findings[0].validatedHeadSha,
      line: 12, startLine: null, body: 'Promoted finding text', included: true, published: false, publication: null }] });
  const review = reviewFixture({ draft });
  const detail: PullRequestDetailDto = prDetail({
    id: 9, repo: review.repo, number: review.number, title: 'Sheet', htmlUrl: null,
    mergeable: null, mergeableState: null, author: 'alice', updatedAt: null,
    deletions: 1,
  });
  const written: InlineReviewCommentDto = { path: 'src/Written.java', body: 'Written comment text', line: 3, side: 'RIGHT',
    startLine: null, startSide: null, commitId: review.observedHeadSha };
  const calls: string[] = [];
  const events: string[] = [];
  let closed = false;
  let publicationProblem: string | null = null;
  let diffHead = review.observedHeadSha;
  const submitted: ReviewDraftDto[] = [];
  let stored: ReviewDraftDto = draft;
  const manual = (comment: InlineReviewCommentDto, id = 'written'): ReviewDraftDto['items'][number] => ({
    ...comment, id, source: 'MANUAL', findingId: null, findingRevision: null, included: true, published: false, publication: null,
  });
  const bridge = {
    getReviewDraft: async () => { calls.push('load'); return stored; },
    checkReviewDraftDelivery: async () => ({ draft: stored, canRestore: false }),
    confirmReviewDraftReview: async (_repo, _number, version, posted) => {
      calls.push(`confirm v${version} ${posted ? 'posted' : 'missing'}`);
      return stored = { ...stored, body: posted ? '' : stored.body, event: posted ? 'COMMENT' : stored.event, reviewPublication: null, version: version + 1 };
    },
    saveReviewDraft: async (_repo, _number, version, body, event) => {
      calls.push(`save v${version} ${event} "${body}"`);
      return stored = { ...stored, body, event, version: version + 1 };
    },
    addReviewDraftComment: async (_repo, _number, version, comment) => {
      calls.push(`add v${version} ${comment.path}:${comment.line} ${comment.body}`);
      throw new Error('Comments must already be saved before review submission');
    },
    submitReviewDraft: async (_repo, _number, version, body, event) => {
      calls.push(`draft v${version} ${event} "${body}"`);
      if (publicationProblem !== null) throw new Error(publicationProblem);
      submitted.push(stored);
      return (stored = { ...stored, body: '', event: 'COMMENT', items: stored.items.map(item => ({ ...item, published: true })), version: version + 1 });
    },
    getAgentReview: async () => { calls.push('reload'); return { ...review, draft: stored }; },
    fetchPullRequestDetailByRef: async () => { calls.push('detail'); return detail; },
    fetchPrDiffFiles: async () => [
      { filename: 'src/Finding.java', status: 'modified', additions: 1, deletions: 0, patch: '@@ -1,2 +10,3 @@\n a\n b\n+int findingLine = 12;' },
      { filename: 'src/Written.java', status: 'modified', additions: 1, deletions: 0, patch: '@@ -1,2 +1,3 @@\n a\n b\n+int writtenLine = 3;' },
    ],
    fetchPrDiffCommits: async () => [{ sha: diffHead ?? 'head', parentSha: null, message: null, author: null, authoredAt: null }],
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0, following: 0,
      bio: null, location: null, company: null, email: null }),
  } satisfies Pick<Bridge, 'getReviewDraft' | 'checkReviewDraftDelivery' | 'confirmReviewDraftReview' | 'saveReviewDraft' | 'addReviewDraftComment' | 'submitReviewDraft' | 'getAgentReview'
    | 'fetchPullRequestDetailByRef' | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention'>;
  const originalBridge = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  // A submitted sheet stays mounted with its submit in flight, so each scenario needs a fresh one.
  let mounted = 0;
  const mount = (saved: ReviewDraftDto, withReview = true) => {
    stored = saved;
    Object.assign(window, { bridge: { ...bridge } });
    flushSync(() => root.render(
    <ReviewDialog key={++mounted} pr={remotePullRequest(detail, 'bob')}
    detail={detail} review={withReview ? { ...review, draft: saved } : null} onReviewChange={() => events.push('review')}
    onReviewSubmitted={(_value, event) => events.push(`submitted ${event}`)} onClose={() => { closed = true; }} />));
  };
  const submit = async () => {
    host.querySelector<HTMLButtonElement>('.pr-review-sheet__footer .is-primary')?.click();
    for (let attempt = 0; attempt < 10 && !closed && !host.querySelector('[role="alert"]'); attempt++) await settle();
  };
  try {
    mount({ ...draft, items: [manual({ ...written, commitId: 'older-commit' }), ...draft.items] });
    await settle();
    const cards = [...host.querySelectorAll('.pr-review-sheet__pending > .pr-inline-thread')];
    const footer = fixtureElement('.pr-review-sheet__footer', host);
    assert(footer.querySelector('.pr-review-sheet__count')?.textContent === '2 pending comments',
      'The footer counts both manual comments and promoted findings');
    host.querySelectorAll<HTMLInputElement>('input[name="review-event"]')[1].click();
    await settle();
    assert(footer.querySelector('.is-primary')?.textContent === 'Approve', 'The publish action must name the selected decision');
    assert(cards.length === 2 && cards[0].textContent?.includes('Written comment text') === true
      && cards[1].textContent?.includes('src/Finding.java') === true && cards[1].textContent.includes('Promoted finding text'),
    'The sheet must list added findings beside written comments as review cards');
    assert(cards[1].querySelector('.is-excerpt tr')?.textContent === '12+int findingLine = 12;'
      && cards[0].querySelector('.is-excerpt') === null,
    `A card shows its commented line only when the stored diff has the comment's revision: ${cards.map(card => card.textContent).join(' | ')}`);
    host.querySelector<HTMLInputElement>('input[type="radio"]')?.click();
    await settle();
    assert(footer.querySelector('.is-primary')?.textContent === 'Post review', 'Returning to Comment must undo the approval label');
    await submit();
    assert(closed && submitted[0].items[0].commitId === 'older-commit' && !calls.some(call => call.startsWith('add ')),
      `Saved selected-commit comments keep their original commit beside agent findings without being added twice: ${calls.join(' | ')}`);

    calls.length = 0;
    submitted.length = 0;
    closed = false;
    mount({ ...draft, items: [manual(written), ...draft.items] });
    host.querySelector<HTMLInputElement>('input[type="radio"]')?.click();
    await settle();
    await submit();
    assert(closed && calls.join(' | ') === 'load | save v4 COMMENT "" | draft v5 COMMENT "" | reload | detail',
      `Added findings must go out through the draft with the written comments, not the plain review: ${calls.join(' | ')}`);
    assert(stored.items.every(item => item.published) && events.includes('submitted COMMENT') && events.includes('review'),
      `Submitting must clear written comments and refresh the review and pull request: ${events.join(' | ')}`);
    assert(submitted[0].items[0].commitId === written.commitId && submitted[0].items.length === 2,
      'Submitting retains the saved comment revision and does not duplicate either comment');

    calls.length = 0;
    closed = false;
    diffHead = 'newer-commit';
    mount(draft);
    await settle();
    const olderFinding = host.querySelector('.pr-review-sheet__pending > .pr-inline-thread');
    assert(olderFinding?.querySelector('.is-excerpt') === null
      && olderFinding?.textContent?.includes(`commit ${draft.items[0].commitId?.slice(0, 7)}`) === true,
    'An older finding shows its saved commit and never previews current code at the old line number');
    await submit();
    assert(closed && calls.some(call => call.startsWith('draft ')), 'An advanced head does not block the pinned finding draft');

    calls.length = 0;
    events.length = 0;
    closed = false;
    publicationProblem = 'Comment publication is uncertain; check GitHub before retrying';
    mount({ ...draft, body: 'Keep my review summary.' });
    await submit();
    assert(!closed && host.querySelector('[role="alert"]')?.textContent === publicationProblem
      && host.querySelector<HTMLTextAreaElement>('textarea')?.value === 'Keep my review summary.'
      && !host.querySelector<HTMLButtonElement>('.pr-review-sheet__footer .is-primary')?.disabled
      && host.querySelector('.pr-review-sheet__pending')?.textContent?.includes('Promoted finding text') === true,
    'A publication failure keeps the summary and pending comments editable and shows the useful error without the Electron wrapper');
    assert(!events.some(event => event.startsWith('submitted ')), 'A refused review must not be reported as submitted');
    publicationProblem = null;
    diffHead = review.observedHeadSha;

    // A manual-only review uses the same saved draft, with each comment still pinned to the commit it was written on.
    calls.length = 0;
    events.length = 0;
    closed = false;
    submitted.length = 0;
    mount({ ...draft, version: 0, items: [manual(written), manual({ ...written, path: 'src/Older.java', commitId: 'older-commit' }, 'older')] }, false);
    await settle();
    await submit();
    assert(closed && calls.join(' | ')
      === 'load | save v0 COMMENT "" | draft v1 COMMENT "" | detail',
    `Without an agent review, written comments still go out through the durable draft: ${calls.join(' | ')}`);
    assert(submitted[0].items.length === 2 && submitted[0].items[0].commitId === written.commitId && submitted[0].items[1].commitId === 'older-commit'
      && stored.items.every(item => item.published), 'Both saved comment revisions are submitted exactly once and the refreshed draft marks them published');

    // Review text whose send has an unknown outcome stays as sent until the user checks GitHub.
    const textarea = () => host.querySelector<HTMLTextAreaElement>('textarea');
    const primary = () => host.querySelector<HTMLButtonElement>('.pr-review-sheet__footer .is-primary');
    const delivery = (label: string) => [...host.querySelectorAll<HTMLButtonElement>('.pr-review-sheet__review-delivery button')]
      .find(button => button.textContent === label);
    for (const posted of [false, true]) {
      closed = false;
      mount({ ...draft, body: 'Sent once', event: 'APPROVE', version: 4,
        reviewPublication: { state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: '2026-09-06T16:21:00Z' } }, false);
      await settle();
      assert(textarea()?.disabled === true && textarea()?.value === 'Sent once' && primary()?.disabled === true
        && host.querySelector('.pr-review-sheet__review-delivery')?.textContent?.includes('Delivery unconfirmed') === true,
      'Review text with an unknown outcome is shown as sent, locked, and cannot be submitted again');
      calls.length = 0;
      delivery(posted ? 'Confirmed posted' : 'Confirmed not posted')?.click();
      await settle();
      assert(calls.join(' | ') === `confirm v4 ${posted ? 'posted' : 'missing'}` && textarea()?.disabled === false
        && textarea()?.value === (posted ? '' : 'Sent once') && host.querySelector('.pr-review-sheet__review-delivery') === null,
      `Confirming unlocks the text, and a posted one is cleared: ${calls.join(' | ')}`);
    }
    await submit();
    assert(closed && calls.includes('draft v6 COMMENT ""'), `Text confirmed as posted is never submitted again: ${calls.join(' | ')}`);
    return 'Submit review sends every review through the draft and keeps text with an unknown outcome as sent';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

/**
 * Ordinary searches narrow loaded rows. Exact #numbers cross tabs and look up missing rows
 * without reloading the list or letting a late response change a newer search.
 */
export async function runListSearch(): Promise<string> {
  const detailFor = (number: number, title: string, author: string, state: string): PullRequestDetailDto => prDetail({
    id: number, repo: 'owner/repo', number, title, htmlUrl: null, state,
    mergeable: null, mergeableState: null, author,
    updatedAt: `2026-09-1${number % 9}T00:00:00Z`,
    body: '',
    reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }], deletions: 1,
    viewerCanWrite: false,
  });
  // 30682 is bob's to review, 31206 is his own, and 31215 is closed: three tabs, one loaded page.
  const page = [
    detailFor(30682, 'Requested of bob', 'voonhous', 'open'),
    detailFor(31206, 'Authored by bob', 'bob', 'open'),
    detailFor(31215, 'Closed work', 'lukasz', 'closed'),
  ];
  let listReads = 0;
  let numberReads = 0;
  const lookups: { repo: string; number: number; result: ReturnType<typeof Promise.withResolvers<PullRequestDto>> }[] = [];
  const originalBridge = window.bridge;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPrs: async () => {
      listReads++;
      return { pullRequests: page.map(detail => {
        const row = remotePullRequest(detail, 'bob');
        // The screen looks through every row's number each time it draws.
        return Object.defineProperty(row, 'number', { enumerable: true, get: () => { numberReads++; return detail.number; } });
      }), page: 0, pageSize: 50, totalPullRequests: page.length, openPullRequests: 2, hasMore: false };
    },
    onPullRequestsSynced: () => () => {},
    lookupPullRequest: (repo, number) => {
      const result = Promise.withResolvers<PullRequestDto>();
      lookups.push({ repo, number, result });
      return result.promise;
    },
    listWorkspaces: async () => [],
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPullRequestDetailByRef: async (_repo, number) => page.find(detail => detail.number === number) ?? page[0],
    refreshPullRequestDetailByRef: async (_repo, number) =>
      ({ full: true as const, detail: page.find(detail => detail.number === number) ?? page[0], status: null }),
    refreshAllPullRequestDetailByRef: async (_repo, number) => page.find(detail => detail.number === number) ?? page[0],
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrs' | 'onPullRequestsSynced' | 'listWorkspaces' | 'fetchAttentionPrs'
    | 'lookupPullRequest' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'refreshAllPullRequestDetailByRef' | 'recordRecentTouch'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width: 1400px; height: 900px; display: flex';
  const debounce = controlTimers(250);
  // The title span carries the number too; the assertions read the title alone.
  const titles = () => [...host.querySelectorAll('.pulls-list .pull-row__title')]
    .map(row => (row.textContent ?? '').replace(/\s*#\d+$/, '').trim());
  /** The strip shows as many filters as the measured pane fits; the rest live in the ⋯ menu. */
  const pickTab = async (label: string) => {
    const tab = () => [...host.querySelectorAll<HTMLButtonElement>('.pulls-tab')].find(entry => entry.textContent === label);
    if (tab() === undefined) {
      host.querySelector<HTMLButtonElement>('.pulls-tab-more')?.click();
      await settle();
    }
    // The first width measurement can move Review onto the strip while the menu opens, leaving Reviewed in the menu.
    const target = tab() ?? [...host.querySelectorAll<HTMLButtonElement>('.pulls-filter-menu__item')]
      .find(entry => entry.querySelector('.pulls-filter-menu__label')?.textContent === label);
    assert(target !== undefined, `The filters must offer ${label}`);
    target.click();
    await settle();
  };
  const type = async (value: string) => {
    const input = fixtureElement<HTMLInputElement>('.pulls-search input', host, 'The list must offer a search box');
    changeInput(input, value);
    await settle();
    debounce.tick();
    await settle();
  };
  try {
    const render = () => flushSync(() => root.render(<PullsScreen
      repositoryScope={{ workspaceId: 'workspace', repository: 'owner/repo' }} />));
    render();
    await until(() => titles().length > 0, 'Open must show its pull requests by default');
    assert(host.querySelector('.pulls-tab')?.textContent === 'Open'
      && host.querySelector('.pulls-tab[aria-selected="true"]')?.textContent === 'Open', 'Open must be the first and initially selected tab');
    assert(titles().join('|') === 'Authored by bob|Requested of bob', `Open must show all open pull requests, but found ${titles().join('|')}`);
    const more = fixtureElement<HTMLButtonElement>('.pulls-tab-more', host);
    more.click(); await settle();
    const shortcuts = [...host.querySelectorAll('.pulls-filter-menu__item')].map(item => ({
      label: fixtureElement('.pulls-filter-menu__label', item).textContent,
      hint: fixtureElement('.pulls-filter-menu__key', item).textContent,
    }));
    assert(shortcuts.some(({ label, hint }) => label === 'Reviewed' && hint === '⌥⌘5'), 'Reviewed must advertise Option-Command-5');
    more.click(); await settle();
    for (const { label, hint } of shortcuts) {
      assert(hint !== null && /^⌥⌘[1-6]$/.test(hint), 'Filter hints must include Option and Command');
      window.dispatchEvent(new KeyboardEvent('keydown', { metaKey: true, altKey: true, code: `Digit${hint.at(-1)}`, cancelable: true }));
      await settle();
      assert(host.querySelector('.pulls-tab[aria-selected="true"]')?.textContent === label, `The displayed ${hint} must select ${label}`);
    }
    await settle();
    const drawn = numberReads;
    changeInput(fixtureElement<HTMLInputElement>('.pulls-search input', host), 'r');
    await settle();
    assert(drawn > 0 && numberReads === drawn, 'Typing must not redraw the screen before the search runs');
    debounce.tick(); await settle();
    assert(numberReads > drawn, 'The search must redraw the screen once typing pauses');
    await pickTab('Review');
    assert(fixtureElement<HTMLInputElement>('.pulls-search input', host).value === '', 'Selecting a filter must empty the search box');
    assert(titles().join('|') === 'Requested of bob', `Review must open on the requested pull request, not ${titles().join('|')}`);
    const reads = listReads;

    await type('30');
    assert(titles().join('|') === 'Requested of bob', `A plain number prefix must match 30682, not ${titles().join('|')}`);
    await type('@voon');
    assert(titles().join('|') === 'Requested of bob', `An @author prefix must match voonhous, not ${titles().join('|')}`);
    await type('requested');
    assert(titles().join('|') === 'Requested of bob', `A title term must still match, and found ${titles().join('|')}`);
    // The search narrows the selected filter; bob's own #31206 is My work, not Review.
    await type('312');
    assert(titles().length === 0, `A search must stay inside the selected filter, but found ${titles().join('|')}`);

    await pickTab('My work');
    await type('312');
    assert(titles().join('|') === 'Authored by bob', `My work must search its own rows, and found ${titles().join('|')}`);
    await type('#30682');
    assert(titles().join('|') === 'Requested of bob', 'An exact number must cross the selected tab');
    await type('#31215');
    assert(titles().join('|') === 'Closed work', 'An exact number must include closed PRs');
    await type('@bob #28755');
    assert(lookups.length === 0, 'Loaded numbers and ordinary searches must not request a lookup');

    await type('#28755');
    assert(Number(lookups.length) === 1 && lookups[0].repo === 'owner/repo' && lookups[0].number === 28755,
      'A missing exact number must look up only the scoped repository');
    assert(host.querySelector('[role="status"]')?.textContent === 'Looking up #28755…', 'Lookup progress must replace the empty state');
    lookups[0].result.resolve(remotePullRequest(detailFor(28755, 'Older merged work', 'alice', 'merged'), 'bob'));
    await until(() => titles().includes('Older merged work'), 'The looked-up pull request must appear');
    assert(titles().join('|') === 'Older merged work', 'The fetched result must appear even when merged');
    await type('#2875');
    assert(Number(lookups.length) === 2 && titles().length === 0, 'A longer loaded number must not suppress an exact lookup');
    lookups[1].result.reject(new Error('Pull request not found'));
    await until(() => host.querySelector('.pulls-sync-error') !== null, 'Lookup failures must be visible');
    assert(host.querySelector('.pulls-sync-error')?.textContent?.includes('Pull request not found') === true, 'Lookup failures must be visible');

    await type('#28756');
    assert(Number(lookups.length) === 3, 'A new exact number must start a new lookup');
    await type('');
    lookups[2].result.resolve(remotePullRequest(detailFor(28756, 'Abandoned search', 'bob', 'open'), 'bob'));
    await settle();
    assert(!titles().includes('Abandoned search'), 'A late lookup must not populate the list after clearing the search');
    assert(listReads === reads, `Searching must not reload the list, but it read ${listReads - reads} more pages`);

    await type('');
    await until(() => titles().length === 1, 'Clearing the search must restore the selected filter');
    assert(titles().join('|') === 'Authored by bob', 'Clearing the search must restore the selected filter');
    const broadcast = () => window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', {
      detail: page.map(detail => remotePullRequest(detail, 'bob')),
    }));
    broadcast(); await settle();
    page.push(detailFor(32000, 'Newly discovered', 'bob', 'open'));
    broadcast(); await until(() => titles().includes('Newly discovered'), 'A newly discovered PR must enter the current list without reopening it');
    const afterDiscovery = listReads;
    for (let tick = 0; tick < 3; tick++) {
      render();
      broadcast(); await settle();
      assert(listReads === afterDiscovery, 'Unchanged attention snapshots must not reload after a parent renders the same workspace');
    }
    return 'Search resolves exact PR numbers, filters local text, and shows newly discovered PRs';
  }
  finally {
    dispose();
    debounce.restore();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runListLoadingRace(trigger: 'sync' | 'attention'): Promise<string> {
  const detail: PullRequestDetailDto = { ...reviewDetail(reviewFixture()), repo: 'owner/repo', number: 7, id: 7,
    reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }] };
  const row = remotePullRequest(detail, 'bob');
  const page = (title: string, repo = row.repo): PullRequestPageDto => ({
    pullRequests: [{ ...row, repo, title }], page: 0, pageSize: 50, totalPullRequests: 1, openPullRequests: 1, hasMore: false,
  });
  const requests: { workspaceId: string | undefined; result: ReturnType<typeof Promise.withResolvers<PullRequestPageDto>> }[] = [];
  let synced = () => {};
  const originalBridge = window.bridge;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPrs: (workspaceId) => {
      const result = Promise.withResolvers<PullRequestPageDto>();
      requests.push({ workspaceId, result });
      return result.promise;
    },
    onPullRequestsSynced: callback => { synced = callback; return () => {}; },
    listWorkspaces: async () => [],
    findAgentReview: async () => null,
    findPullRequestTask: async () => null,
    listAgentReviews: async () => [],
    listLocalReviewComments: async () => [],
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPullRequestDetailByRef: async (repo) => ({ ...detail, repo }),
    refreshPullRequestDetailByRef: async (repo) => ({ full: true as const, detail: { ...detail, repo }, status: null }),
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrs' | 'onPullRequestsSynced' | 'listWorkspaces' | 'findAgentReview'
    | 'findPullRequestTask' | 'listAgentReviews' | 'listLocalReviewComments' | 'fetchAttentionPrs'
    | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'recordRecentTouch'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  let mountedKey: string | null = null;
  const mount = (key: string, repository = row.repo) => {
    flushSync(() => root.render(<PullsScreen key={key} repositoryScope={{ workspaceId: repository, repository }} />));
    // Detail reconciliation must not mask which list response supplied the row.
    if (mountedKey !== key) flushSync(() => host.querySelector<HTMLButtonElement>('[aria-label="Toggle pull request details"]')?.click());
    mountedKey = key;
  };
  const loading = () => host.querySelector('.pulls-list__rows > .hp-loading:not(.pulls-list__loading)') !== null;
  const titles = () => [...host.querySelectorAll('.pull-row__title')].map(node => node.textContent).join('|');
  const update = () => {
    if (trigger === 'sync') synced();
    else window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail: [{ ...row, id: requests.length + 100 }] }));
  };
  try {
    for (const fails of [false, true]) {
      for (const initialFirst of [false, true]) {
        requests.length = 0;
        mount(`${fails}-${initialFirst}`);
        await settle();
        assert(requests.length === 1 && loading(), 'The initial request must block the list while pending');
        update();
        assert(Number(requests.length) === 2, 'The background event must supersede the initial request');
        if (initialFirst) {
          requests[0].result.resolve(page('Stale initial row'));
          await settle();
          assert(loading(), 'A superseded response must not finish the current load');
        }
        if (fails) requests[1].result.reject(new Error('List read failed'));
        else requests[1].result.resolve(page('Current row'));
        await settle();
        assert(!loading(), 'The latest request must finish loading on success or failure');
        if (!initialFirst) {
          requests[0].result.resolve(page('Stale initial row'));
          await settle();
        }
        assert(!titles().includes('Stale initial row'), 'A late initial response must not replace the current result');
        if (fails) {
          assert(host.querySelector('[role="alert"]')?.textContent?.includes('List read failed') === true, 'A failed replacement must show its error');
          update();
          requests[2].result.resolve(page('Current row'));
          await settle();
        }
        assert(!loading() && titles().includes('Current row') && host.querySelector('[role="alert"]') === null,
          'A successful current response must display rows and clear any prior load error');
      }
    }
    requests.length = 0;
    mount('workspace-switch');
    await settle();
    update();
    mount('workspace-switch', 'owner/other');
    await settle();
    assert(requests.length === 3 && requests[2].workspaceId === 'owner/other', 'Changing workspace must start a new list load');
    requests[0].result.resolve(page('Old workspace row'));
    requests[1].result.reject(new Error('Old workspace failure'));
    await settle();
    assert(loading() && titles() === '' && host.querySelector('[role="alert"]') === null,
      'Old workspace completions must not stop loading, display rows or report errors in the new workspace');
    requests[2].result.resolve(page('New workspace row', 'owner/other'));
    await settle();
    assert(!loading() && titles().includes('New workspace row'), 'The new workspace must finish its own load');
    return 'Latest list reads finish loading, recover from failure and isolate workspaces';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

/** Refreshes must retain loaded rows as well as a selected pull request opened from a page or link. */
export async function runSelectionStability(): Promise<string> {
  const detailFor = (number: number, title: string, updatedAt: string): PullRequestDetailDto & { title: string } => ({ ...prDetail({
    id: number, repo: 'owner/repo', number, title, htmlUrl: null,
    mergeable: null, mergeableState: null, author: 'alice', updatedAt,
    body: '',
    reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }], deletions: 1,
    viewerCanWrite: false,
  }), title });
  const newest = detailFor(3, 'Newest after sync', '2026-09-14T06:00:00Z');
  const first = detailFor(1, 'First on page zero', '2026-09-14T01:00:00Z');
  const older = detailFor(2, 'Older from page one', '2026-09-10T00:00:00Z');
  const sibling = detailFor(4, 'Unselected from page one', '2026-09-09T00:00:00Z');
  const details = [newest, first, older, sibling];
  const originalBridge = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width: 1400px; height: 900px; display: flex';
  const open = () => details.find(detail => host.querySelector('.pull-detail')?.textContent?.includes(detail.title))?.title;

  const scenario = async (link: boolean) => {
    let pageZero = [first];
    const synced: (() => void)[] = [];
    const navigations: number[] = [];
    const bridge = {
      getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
        following: 0, bio: null, location: null, company: null, email: null }),
      fetchPrs: async (_workspaceId, page) => ({
        pullRequests: (page === 0 ? pageZero : [older, sibling]).map(detail => remotePullRequest(detail, 'bob')),
        page, pageSize: 50, totalPullRequests: 3, openPullRequests: 3, hasMore: page === 0 && !link,
      }),
      onPullRequestsSynced: listener => { synced.push(listener); return () => {}; },
      listWorkspaces: async () => [],
      fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
      // The linked pull request resolves after the first row's detail, whose row update used to abandon it.
      fetchPullRequestDetailByRef: async (_repo, number) => {
        if (number === older.number) await new Promise(resolve => window.setTimeout(resolve, 100));
        return details.find(detail => detail.number === number) ?? first;
      },
      refreshPullRequestDetailByRef: async (_repo, number) =>
        ({ full: true as const, detail: details.find(detail => detail.number === number) ?? first, status: null }),
      refreshAllPullRequestDetailByRef: async (_repo, number) => details.find(detail => detail.number === number) ?? first,
      recordRecentTouch: async () => {},
    } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPrs' | 'onPullRequestsSynced' | 'listWorkspaces' | 'fetchAttentionPrs'
      | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'refreshAllPullRequestDetailByRef' | 'recordRecentTouch'>;
    Object.assign(window, { bridge });
    // Each render passes a new callback, as the workspace page does.
    const render = () => flushSync(() => root.render(<PullsScreen key={String(link)} initialPr={link ? { repo: older.repo, number: older.number } : undefined}
      onSelectPullRequest={reference => navigations.push(reference.number)} />));
    render();
    if (link) {
      // The link resolves after page zero renders; its wait must never paint another pull request.
      let intruder: string | undefined;
      await until(() => {
        const shown = open();
        if (shown !== undefined && shown !== older.title) intruder = shown;
        return shown === older.title;
      }, 'A linked pull request must open');
      assert(intruder === undefined, `A linked pull request must open alone, but ${intruder} showed first`);
    } else {
      await until(() => host.querySelector('.pulls-list')?.textContent?.includes(older.title) === true, 'The next list page must load the older pull request');
      const row = [...host.querySelectorAll<HTMLElement>('.pulls-list button, .pulls-list [role="option"]')]
        .find(element => element.textContent?.includes(older.title));
      assert(row !== undefined, 'The next list page must load the older pull request');
      row.click();
      await until(() => open() === older.title, 'A scrolled-to pull request must open');
    }
    assert(open() === older.title, `${link ? 'A linked' : 'A scrolled-to'} pull request must open, not ${open()}`);
    const siblingRow = [...host.querySelectorAll('.pull-card')].find(element => element.textContent?.includes(sibling.title));
    const removed: Node[] = [];
    const observer = new MutationObserver(records => records.forEach(record => removed.push(...record.removedNodes)));
    const list = fixtureElement<Element>('.pulls-list__rows', host, 'The list must remain mounted beside the detail pane');
    observer.observe(list, { childList: true });
    navigations.length = 0;
    (await headerChoice('Refresh', host)).click();
    pageZero = [newest, first];
    synced.forEach(listener => listener());
    await until(() => host.querySelector('.pulls-list')?.textContent?.includes(newest.title) === true, 'Sync must list the newest pull request');
    await settle();
    observer.disconnect();
    if (!link) assert(siblingRow !== undefined && siblingRow.isConnected && !removed.includes(siblingRow),
      'Sync must keep unselected rows from later pages mounted throughout the refresh');
    assert(open() === older.title && navigations.length === 0,
      `Refresh and sync must keep ${older.title} open, not ${open()} (navigated to ${navigations.join(', ')})`);
    // The host renders when another page's route is set, before its hashchange; rewriting the route then cancels that navigation.
    render();
    await settle();
    assert(navigations.length === 0, `A host render must not rewrite the route (navigated to ${navigations.join(', ')})`);
  };

  try {
    await scenario(false);
    await scenario(true);
    return 'Refresh and sync keep a pull request opened from a later page or a link';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runCheckStatusSync(): Promise<string> {
  const check = { remoteId: 1, name: 'PR tests', status: 'completed', conclusion: 'success', detailsUrl: null, source: 'check_run', startedAt: null, completedAt: null, category: 'successful' as const };
  let detail = prDetail({
    repo: 'owner/repo', htmlUrl: null, author: 'alice', viewerCanWrite: false,
    reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }], ciStatus: 'PASSING', checkRuns: [check],
  });
  const row = { ...remotePullRequest(detail, 'bob'), ciStatus: 'FAILING' as const };
  let refreshes = 0;
  let listReads = 0;
  const synced: (() => void)[] = [];
  const originalBridge = window.bridge;
  const bridge = {
    getUserProfile: async () => ({ login: 'bob', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPrs: async () => {
      listReads++;
      return { pullRequests: [row], page: 0, pageSize: 50, totalPullRequests: 1, openPullRequests: 1, hasMore: false };
    },
    onPullRequestsSynced: listener => { synced.push(listener); return () => {}; },
    listWorkspaces: async () => [],
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => { refreshes++; return { full: true as const, detail, status: null }; },
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'fetchPrs' | 'onPullRequestsSynced' | 'listWorkspaces'
    | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'recordRecentTouch'>;
  Object.assign(window, { bridge });
  const detailTimer = controlTimers(60_000);
  const checkTimer = controlTimers(30_000);
  const { host, root, dispose } = createFixtureRoot();
  const badge = () => host.querySelector('.pull-row__ci')?.textContent;
  const summary = () => host.querySelector('.pull-details__section[aria-label="Checks"] .work-count')?.textContent;
  try {
    flushSync(() => root.render(<PullsScreen />));
    // A pane without room for the details beside its page waits to be asked for them.
    await until(() => host.querySelector('[aria-label$=" details"][aria-pressed]') !== null, 'The header offers the details');
    await settle();
    host.querySelector<HTMLButtonElement>('[aria-label="Show details"]')?.click();
    await until(() => refreshes === 1 && summary() === '1/1', 'The selected PR must load passing checks');
    assert(badge()?.includes('Passed'), 'A full detail read must replace the stale failed list badge');

    synced.forEach(listener => listener());
    await until(() => listReads === 2, 'A background sync must reload the list');
    await settle();
    assert(badge()?.includes('Passed') && summary() === '1/1',
      'A stale list summary must not undo the selected detail check status');

    flushSync(() => window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail: [row] })));
    assert(badge()?.includes('Passed'), 'An attention update must preserve the selected detail check status while it refreshes');
    await until(() => listReads === 3 && refreshes === 2, 'Attention changes must refresh the selected PR and discover list updates');
    await settle();
    assert(badge()?.includes('Passed') && summary() === '1/1',
      'The list and selected detail must agree after an attention update');

    // A visit to a workspace's pull request and My work's refresh say only that something changed, with no rows.
    const thrown: string[] = [];
    const caught = (event: ErrorEvent) => { thrown.push(event.message); };
    window.addEventListener('error', caught);
    const readsBeforeBare = listReads;
    flushSync(() => window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated')));
    flushSync(() => window.dispatchEvent(new Event('shifting:pr-attention-updated')));
    window.removeEventListener('error', caught);
    await settle();
    assert(thrown.length === 0 && listReads === readsBeforeBare && badge()?.includes('Passed'), `An update without rows must change nothing: ${thrown.join('; ')}`);

    detail = { ...detail, ciStatus: 'PENDING', checkRuns: [{ ...check, status: 'in_progress', conclusion: null, category: 'pending' as const }] };
    assert(detailTimer.tick() === 1, 'Settled checks must schedule a detail poll');
    await until(() => summary() === '0/1', 'A full detail poll must display the rerunning checks');
    assert(badge()?.includes('Running'), 'The list badge must follow rerunning checks from a full detail poll');

    detail = { ...detail, ciStatus: 'PASSING', checkRuns: [check] };
    assert(checkTimer.tick() === 1, 'Running checks must schedule a check poll');
    await until(() => summary() === '1/1', 'A full refresh response must display completed checks');
    assert(badge()?.includes('Passed'), 'The list badge must turn green with the detail checks without a list refresh');

    const readsBeforeHiding = listReads;
    const refreshesBeforeHiding = refreshes;
    fixtureElement<HTMLButtonElement>('[aria-label="Toggle pull request details"]', host).click();
    await settle();
    assert(summary() === undefined && listReads === readsBeforeHiding,
      'Hiding the detail pane must not reload the list');
    flushSync(() => window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail: [row] })));
    assert(badge()?.includes('Failed'), 'A hidden detail pane must not override incoming attention status');
    synced.forEach(listener => listener());
    await until(() => listReads === readsBeforeHiding + 1, 'Background sync must continue with the detail pane hidden');
    await settle();
    assert(badge()?.includes('Failed') && refreshes === refreshesBeforeHiding,
      'A hidden detail pane must accept list status without polling its stale detail');
    return 'List and detail check status stay in sync across full refreshes';
  }
  finally {
    dispose();
    checkTimer.restore();
    detailTimer.restore();
    Object.assign(window, { bridge: originalBridge });
  }
}

export async function runCheckLogs(): Promise<string> {
  const detail = reviewDetail(reviewFixture());
  detail.ciStatus = 'FAILING';
  detail.checkRuns = [{ remoteId: 301, name: 'Unit tests', status: 'completed', conclusion: 'failure',
    detailsUrl: 'https://github.com/owner/repo/actions/runs/101/job/301', source: 'job',
    startedAt: null, completedAt: null, category: 'failing' }];
  type CheckLog = Awaited<ReturnType<Bridge['getPrCheckLog']>>;
  const requests: ReturnType<typeof Promise.withResolvers<CheckLog>>[] = [];
  const opened: string[] = [];
  Object.assign(window, { bridge: {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'bob' }),
    openInAppBrowser: async (url: string) => { opened.push(url); },
    getPrCheckLog: (repo: string, number: number, jobId: number) => {
      assert(repo === detail.repo && number === detail.number && jobId === 301, 'Log requests must use the PR and Actions job ID, not the check-run ID');
      const request = Promise.withResolvers<CheckLog>();
      requests.push(request);
      return request.promise;
    },
  } });
  const { host, root, dispose } = createFixtureRoot();
  const render = () => flushSync(() => root.render(<PullChecks key={detail.number} pr={remotePullRequest(detail, 'bob')} detail={{ ...detail }} onRefresh={async () => {}} />));
  const button = (text: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>('.merge-check button')].find(entry => entry.getAttribute('aria-label') === text);
    assert(found !== undefined, `Missing ${text} button`);
    return found;
  };
  const click = (text: string) => flushSync(() => button(text).click());
  try {
    render();
    await settle();
    assert(requests.length === 0, 'Displaying failed checks must not download logs');
    click('Open in browser');
    assert(opened[0] === detail.checkRuns[0].detailsUrl, 'The browser action must open the selected check URL');
    click('Show log');
    assert(button('Loading…').disabled && host.querySelector('[role="status"]')?.textContent === 'Loading log…', 'Loading must be visible and prevent duplicate requests');
    const log = '<script>untrusted log</script>\r\n[ERROR] Assertion failed\r\n'
      + 'Caused by: java.io.IOException: connection closed\r\n    at Worker.call(Worker.java:42)\r\n'
      + '    Suppressed: TimeoutException: timed out\r\n[error] cannot find symbol\r\n'
      + 'FATAL FAILURE panic traceback mismatch segmentation fault\r\n[INFO] errorCount=0 failedChecks=0\r\n';
    requests[0].resolve({ text: log, unavailableReason: null });
    await settle();
    assert(host.querySelector('.merge-check__log pre')?.textContent === log
      && host.querySelector('.merge-check__log script') === null, 'Highlighting must preserve every log character and keep HTML-looking content as text');
    const highlighted = [...host.querySelectorAll('.merge-check__log mark')].map(mark => mark.textContent);
    assert(highlighted.join('|') === 'ERROR|Assertion|failed|Caused by:|IOException|Suppressed:|TimeoutException|timed out|error|cannot find symbol|FATAL|FAILURE|panic|traceback|mismatch|segmentation fault',
      'Diagnostic keywords and exception names must be highlighted case-insensitively without highlighting unrelated words or stack frames');
    click('Hide log');
    assert(host.querySelector('.merge-check__log') === null, 'Hide must collapse the excerpt');
    click('Show log');
    assert(Number(requests.length) === 1 && host.querySelector('.merge-check__log pre') !== null, 'Reopening must reuse the loaded log');
    detail.number++;
    render();
    assert(host.querySelector('.merge-check__log') === null, 'Switching PR must clear the previous excerpt');
    click('Show log');
    requests[1].resolve({ text: '', unavailableReason: 'Log expired' });
    await settle();
    assert(host.querySelector('.merge-check__log [role="alert"]')?.textContent === 'Log expired'
      && host.querySelector('.merge-check__log pre') === null, 'An unavailable log without annotations must show its reason without claiming the log is empty');
    click('Retry log');
    const annotation = 'GitHub annotation: The self-hosted runner lost communication with the server.\n';
    requests[2].resolve({ text: annotation, unavailableReason: 'Log expired' });
    await settle();
    assert(host.querySelector('.merge-check__log pre')?.textContent === annotation
      && host.querySelector('.merge-check__log [role="alert"]')?.textContent === 'Log expired',
    'Missing logs must preserve failure annotations beside the unavailable reason');
    click('Retry log');
    assert(Number(requests.length) === 4 && button('Loading…').disabled && host.querySelector('.merge-check__log pre')?.textContent === annotation,
      'Annotations must remain visible while retrying the unavailable log');
    requests[3].reject(new Error('Network timeout'));
    await settle();
    assert(host.querySelector('.merge-check__log pre')?.textContent === annotation
      && host.querySelector('.merge-check__log [role="alert"]')?.textContent === 'Network timeout',
    'A failed retry must retain the previously fetched annotations');
    click('Retry log');
    requests[4].resolve({ text: '', unavailableReason: 'Log not ready' });
    await settle();
    assert(host.querySelector('.merge-check__log pre')?.textContent === annotation
      && host.querySelector('.merge-check__log [role="alert"]')?.textContent === 'Log not ready',
    'An unavailable retry without new annotations must preserve the previously fetched evidence');
    click('Retry log');
    requests[5].resolve({ text: '', unavailableReason: null });
    await settle();
    assert(host.querySelector('.merge-check__log pre')?.textContent === 'This job returned an empty log.'
      && host.querySelector('.merge-check__log [role="alert"]') === null, 'A successful retry must clear the error and handle an empty log');
    click('Hide log');
    click('Show log');
    assert(Number(requests.length) === 6, 'A successfully retried log must be reused when reopened');
    detail.checkRuns = [{ ...detail.checkRuns[0], completedAt: '2026-01-01T00:00:00Z' }];
    render();
    click('Show log');
    requests[6].resolve({ text: annotation, unavailableReason: 'Log expired' });
    await settle();
    detail.number++;
    render();
    assert(host.querySelector('.merge-check__log') === null, 'Switching PR must clear annotations and download errors');
    click('Show log');
    detail.checkRuns = [{ ...detail.checkRuns[0], remoteId: 302, detailsUrl: 'https://github.com/owner/repo/actions/runs/101/job/302' }];
    render();
    requests[7].resolve({ text: annotation, unavailableReason: 'Late response for the previous attempt' });
    await settle();
    assert(host.querySelector('.merge-check__log') === null, 'A previous attempt must not populate the replacement row');
    return 'Open failed CI in the browser, load and retry inline logs, and discard stale attempts';
  }
  finally {
    dispose();
  }
}

export async function runStartChosenCommits(): Promise<string> {
  const { host, root, dispose } = createFixtureRoot();
  const commit = (letter: string, message: string): DiffCommitDto => ({ sha: letter.repeat(40), parentSha: null, message, author: 'Alice', authoredAt: null });
  const started: Array<string[] | undefined> = [];
  const original = window.bridge;
  window.bridge = { ...original,
    getModelSettings: createPreviewBridge('workspace').getModelSettings,
    fetchPrDiffCommits: async () => [commit('a', 'Add the parser'), commit('b', 'Reset the parser'), commit('c', 'Fix the parser')],
    startAgentReview: async (_workspaceId, _repo, _number, commits) => { started.push(commits); return reviewFixture(); },
  };
  try {
    flushSync(() => root.render(<AgentReviewTab detail={prDetail({})} workspaceId="workspace" viewer={null} review={null} onReviewChange={() => {}}
      onNavigateToChanges={() => {}} focusFindingId={null} />));
    await until(() => host.querySelector('.pull-commit-picker') !== null, 'Start review offers the pull request commits');
    const start = [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Start review');
    assert(start !== undefined, 'Missing Start review');
    const picker = host.querySelector<HTMLDetailsElement>('details.pull-commit-picker');
    assert(picker !== null, 'Missing commit picker');
    const scope = () => host.querySelector('.sm-row.is-start .sm-start__name .sm-muted')?.textContent;
    const initialScope = scope();
    assert(initialScope != null && initialScope !== '', 'Start review names what it will cover');
    picker.open = true; await settle();
    host.querySelector<HTMLInputElement>('input[aria-label^="Select bbbbbbb"]')?.click();
    await settle();
    assert(picker.open && scope() === initialScope,
      'Draft commit choices must leave the Start review scope unchanged');
    start.click();
    await until(() => started.length === 1 && !start.disabled, 'Start with the saved all-commits selection');
    assert(started[0] === undefined, 'Starting a review must ignore an unsaved commit choice');
    textButton('Save', fixtureElement('.pull-commit-picker__actions', host)).click(); await settle();
    assert(scope() === '1 of 3 commits', 'The scope names the chosen commits');
    start.click();
    await until(() => started.length === 2 && !start.disabled, 'Start the review');
    picker.open = true; await settle();
    host.querySelector<HTMLButtonElement>('.pull-commit-picker__all')?.click();
    await settle();
    assert(picker.open && scope() === '1 of 3 commits',
      'Staging all commits must preserve the saved review scope');
    textButton('Save', fixtureElement('.pull-commit-picker__actions', host)).click(); await settle();
    start.click();
    await until(() => started.length === 3, 'Start the review again');
    assert(JSON.stringify(started) === JSON.stringify([undefined, ['b'.repeat(40)], undefined]), `Start sends only saved commit choices: ${JSON.stringify(started)}`);
    return 'Start review covers the chosen commits';
  }
  finally {
    dispose(); window.bridge = original;
  }
}

/** The tasks that can be started, as a menu. */
function TaskActions(props: Parameters<typeof usePullRequestTaskActions>[0]) {
  const { choices, dialog } = usePullRequestTaskActions(props);
  return <><MoreMenu options={choices} />{dialog}</>;
}

export async function runAssignedPrActions(): Promise<string> {
  const { host, root, dispose } = createFixtureRoot();
  type Started = { confirmed: boolean; launch: Parameters<typeof window.bridge.assignPullRequestAgent>[4] };
  const assigned: Started[] = [];
  const reviewed: Parameters<typeof window.bridge.startAgentReview>[] = [];
  const count = (items: unknown[]): number => items.length;
  let linkedReviewReads = 0;
  let route = '';
  let answer: { resolve: (value: { workspaceId: string; taskId: string }) => void; reject: (failure: Error) => void } | undefined;
  const review = reviewFixture();
  const taskReview = reviewFixture({ id: 'development-review', sourceTaskId: 'development-task', number: null });
  const original = window.bridge;
  window.localStorage.removeItem(taskStartKey('workspace'));
  window.bridge = { ...original,
    ...createPreviewBridge('workspace'),
    getDevelopmentAutomation: async () => ({ autoCommit: true, level: 'DRAFT_PR', ciLaneId: null }),
    findPullRequestTask: async () => null,
    findAgentReview: async () => null,
    findTaskAgentReview: async (workspaceId, taskId) => {
      assert(workspaceId === 'workspace' && taskId === 'development-task', 'Find the reviewer belonging to this development task');
      linkedReviewReads++;
      return taskReview;
    },
    assignPullRequestAgent: async (_workspaceId, _repo, _number, confirmed, launch) => {
      assigned.push({ confirmed, launch });
      return new Promise((resolve, reject) => { answer = { resolve, reject }; });
    },
    startAgentReview: async (...args) => { reviewed.push(args); return review; },
  };
  const render = (authored: boolean, workspaceId?: string, existing: AgentReviewDto | null = null, key = 'pr', existingTask = false) => {
    flushSync(() => root.render(<TaskActions key={key} repo="owner/repo" number={7} title="Retry slow downloads" authored={authored} open
      workspaceId={workspaceId} loading={false} contextError={null} existingTask={existingTask} review={existing} onRetryContext={() => {}}
      onOpen={target => { route = target.kind === 'task' ? `task/${target.taskId}` : target.kind === 'review' ? `review/${target.reviewId}` : target.kind; }} />));
  };
  const menuItem = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')]
    .find(item => item.querySelector('.atn-menu__text')?.textContent === name);
  const button = (name: string): HTMLButtonElement => {
    if (menuItem(name) === undefined) flushSync(() => host.querySelector<HTMLButtonElement>('button[aria-label="More"]')?.click());
    const item = menuItem(name);
    assert(item !== undefined, `Missing ${name}`);
    return item;
  };
  const dialog = () => host.querySelector('dialog');
  const dialogButton = (name: string): HTMLButtonElement => {
    const element = [...host.querySelectorAll<HTMLButtonElement>('dialog button')].find(candidate => candidate.textContent === name);
    assert(element !== undefined, `Missing dialog button ${name}`);
    return element;
  };
  const field = (name: string) => [...host.querySelectorAll('dialog label')].find(label => label.querySelector('span')?.textContent === name)?.querySelector('select') ?? null;
  const ask = async (name: string) => {
    button(name).click();
    await until(() => dialog() !== null && !dialogButton(name).disabled, `${name} asks which agent takes it`);
  };
  try {
    render(true);
    assert(button('Start development').querySelector('.lucide-code-xml') !== null && button('Start a review').querySelector('.lucide-eye') !== null, 'Development has the code icon and Review the eye');
    assert(button('Start development').disabled && button('Start a review').disabled, 'Opening either task requires a workspace');
    render(true, 'workspace');
    await settle();
    await ask('Start development');
    assert(count(assigned) === 0 && dialog()?.textContent?.includes('Retry slow downloads #7') === true && field('Agent provider') !== null && field('Automation')?.value === 'DRAFT_PR',
      'Nothing starts before the dialog, which names the pull request and fills in the saved automation');
    const automation = field('Automation');
    assert(automation !== null, 'An own pull request says how far its task goes');
    automation.value = 'CI_FIX';
    automation.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
    dialogButton('Start development').click();
    await settle();
    const launch = assigned[0]?.launch;
    assert(count(assigned) === 1 && !assigned[0].confirmed && launch?.level === 'CI_FIX' && launch.model !== '' && count(reviewed) === 0, `One task starts as chosen, never a review: ${JSON.stringify(assigned)}`);
    assert(dialogButton('Starting…').disabled && dialogButton('Cancel').disabled, 'A start in flight cannot be sent twice');
    answer?.reject(new Error('The agent is busy'));
    await settle();
    assert(dialog()?.querySelector('[role="alert"]')?.textContent === 'The agent is busy' && !dialogButton('Start development').disabled, 'A refused start says why and can be tried again');
    dialogButton('Start development').click();
    await settle();
    answer?.resolve({ workspaceId: 'workspace', taskId: 'assigned-task' });
    await settle();
    assert(route === 'task/assigned-task' && dialog() === null, `Open the assigned conversation with its PR: ${route}`);
    // A task there already is listed beside the page, not offered again.
    window.bridge.findPullRequestTask = async () => ({ workspaceId: 'workspace', taskId: 'development-task' });
    render(true, 'workspace', null, 'completed', true);
    await settle();
    const another = button('Start a review');
    assert(menuItem('Start development') === undefined, 'An existing development task is not offered twice');
    another.click();
    await settle();
    assert(route.endsWith(`review/${taskReview.id}`) && linkedReviewReads === 1 && count(reviewed) === 0 && dialog() === null,
      'The development task\'s own reviewer opens instead of starting another');
    window.bridge.findTaskAgentReview = async () => null;
    window.bridge.findPullRequestTask = async () => null;
    render(true, 'workspace', null, 'own-new-review');
    await settle();
    await ask('Start a review');
    assert(field('Automation') === null && dialog()?.textContent?.includes('Nothing is posted until you send it.') === true, 'A review has nothing to automate');
    dialogButton('Start a review').click();
    await settle();
    assert(count(reviewed) === 1 && reviewed[0][4]?.model !== undefined && count(assigned) === 2 && route === `review/${review.id}`, 'A review starts on the chosen model and assigns no developer');
    render(false, 'workspace', review, 'other');
    await settle();
    await ask('Start development');
    assert(field('Automation') === null && dialog()?.textContent?.includes('nothing is pushed unless you ask') === true && count(assigned) === 2,
      'Someone else\'s pull request says what its task will not do');
    dialogButton('Cancel').click();
    await settle();
    assert(dialog() === null && count(assigned) === 2 && !button('Start development').disabled, 'Cancel creates nothing');
    await ask('Start development');
    dialogButton('Start development').click();
    await settle();
    assert(count(assigned) === 3 && assigned[2].confirmed && assigned[2].launch?.level === undefined, 'The dialog is the confirmation for someone else\'s pull request');
    answer?.resolve({ workspaceId: 'workspace', taskId: 'other-task' });
    await settle();
    assert(String(route) === 'task/other-task', `Open the confirmed task: ${route}`);
    window.bridge.findPullRequestTask = async () => ({ workspaceId: 'workspace', taskId: 'other-linked-task' });
    render(false, 'workspace', review, 'other-linked');
    await settle();
    button('Start development').click();
    await settle();
    assert(dialog() === null && String(route) === 'task/other-linked-task' && count(assigned) === 3, 'A linked task opens without asking');
    window.bridge.findPullRequestTask = async () => null;
    render(true, 'workspace', null, 'stale');
    await settle();
    await ask('Start development');
    assert(field('Automation')?.value === 'CI_FIX', 'The next task starts from the last choices');
    dialogButton('Start development').click();
    await settle();
    route = '';
    render(true, 'workspace', null, 'replacement');
    answer?.resolve({ workspaceId: 'workspace', taskId: 'old-selection' });
    await settle();
    assert(route === '' && dialog() === null, 'A late assignment cannot navigate away from a different PR');
    let resolveLookup: ((value: null) => void) | undefined;
    window.bridge.findPullRequestTask = () => new Promise(resolve => { resolveLookup = resolve; });
    render(true, 'workspace', null, 'leave-before-lookup');
    await settle();
    button('Start development').click();
    flushSync(() => root.render(<div>Home</div>));
    resolveLookup?.(null);
    await settle();
    assert(dialog() === null && count(assigned) === 4 && host.textContent === 'Home', 'Leaving before the dialog starts nothing');
    window.bridge.findPullRequestTask = async () => { throw new Error('Task lookup failed'); };
    render(true, 'workspace', null, 'lookup-error');
    await settle();
    button('Start a review').click();
    await settle();
    assert(document.querySelector('.sh-toast')?.textContent === 'Task lookup failed' && !button('Start a review').disabled && count(reviewed) === 1,
      'A failed lookup reports the error and allows retry without starting a duplicate');
    return 'Open distinct development and review task conversations';
  }
  finally {
    dispose();
    window.localStorage.removeItem(taskStartKey('workspace'));
    window.bridge = original;
  }
}

export async function runPullRequestEpic(): Promise<string> {
  const { host, root, dispose } = createFixtureRoot();
  const original = window.bridge;
  const epicId = 'ISSUE:github.com:55';
  const LONG = 'Report memory through MemoryContext from every connector page source and table function processor';
  const work = (id: string, state: WorkItemDto['state'], extra: Partial<WorkItemDto> = {}): UnifiedWorkItem => ({ id, title: id, work: {
    id, title: id, state, epicId, epicRank: 0, priority: 'NORMAL', blockedBy: [], links: [], createdAt: '2026-10-01T00:00:00Z', ...extra } } as UnifiedWorkItem);
  window.bridge = { ...original,
    // A task assigned from the PR page later takes the PR's lookup; the work still names the PR.
    findPullRequestTask: async () => ({ workspaceId: 'workspace', taskId: 'assigned-task' }),
    listUnifiedWorkItems: async () => [
      work('This work', 'WORKING', { links: [{ kind: 'TASK', key: 'development-task' }, { kind: 'PULL_REQUEST', key: 'owner/repo#7' }] as GoalItemDto[] }),
      work('Ready work', 'PLANNED'),
      work('Waiting work', 'PLANNED', { blockedBy: ['This work'] }),
      work('Done work', 'DONE'),
      work('Dropped work', 'DROPPED'),
      { id: epicId, title: LONG, work: null, reference: { kind: 'ISSUE', key: 'owner/repo#55', label: '#55' } } as UnifiedWorkItem,
    ],
  };
  const detail = prDetail({ repo: 'owner/repo', number: 7, author: 'viewer' });
  const zoomed: unknown[] = [];
  const onZoom = (event: Event): void => { zoomed.push((event as CustomEvent).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  try {
    host.style.width = '320px';
    flushSync(() => root.render(<PullDetails pr={pr({ repo: 'owner/repo', number: 7, origin: 'AUTHORED' })} detail={detail} workspaceId="workspace" over={false}
      work={{ tasks: [], start: [], task: null, related: { items: [] }, onPick: () => {} }} onRefresh={async () => {}} onDetailUpdate={() => {}} />));
    await until(() => host.querySelector('[title^="Open Epic"]') !== null, 'The Epic of the PR\'s task is found');
    const epic = fixtureElement<HTMLButtonElement>('[title^="Open Epic"]', host);
    assert(epic.textContent === `${LONG}1/4`, `The Epic is named with its progress, dropped work left out: ${epic.textContent}`);
    assert(epic.getBoundingClientRect().right <= host.getBoundingClientRect().right && fixtureElement('small', epic).checkVisibility(), 'A long Epic title is cut before its progress');
    epic.click();
    assert(JSON.stringify(zoomed) === JSON.stringify([{ kind: 'issue', workspaceId: 'workspace', repo: 'owner/repo', number: 55 }]), `The Epic opens over the page: ${JSON.stringify(zoomed)}`);
    return 'Name the Epic of a PR beside its page';
  }
  finally {
    window.removeEventListener(ZOOM_REFERENCE, onZoom);
    dispose();
    window.bridge = original;
  }
}

export async function runReactionSpacing(): Promise<string> {
  const original = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  const reactions = [{ content: '+1' as const, count: 2, viewerHasReacted: false }];
  const detail: PullRequestDetailDto = { ...reviewDetail(reviewFixture()), body: 'Adds a connector.', recentActivity: [
    timelineActivity({ eventType: 'commented', body: 'Happy to have you on board.', remoteId: 81 }, { reactions }),
    timelineActivity({}, { path: 'owner.txt', line: 1, comments: [timelineComment({ reactions })] }),
  ] };
  window.bridge = { ...original,
    getWorkspaceHostingViewer: async () => 'viewer',
    fetchWorkspaceHostingAttention: async () => ({ login: 'viewer', pullRequests: [] }),
    getUserProfile: async () => { throw new Error('No viewer in this fixture'); },
    setPrReaction: async () => { throw new Error('This check only measures'); },
  };
  try {
    flushSync(() => root.render(<PullOverview pr={remotePullRequest(detail, 'viewer')} detail={detail} onRefresh={async () => {}} onDetailUpdate={() => {}} />));
    await settle();
    const measured = [...host.querySelectorAll<HTMLElement>(':is(.lrc-message, .pr-comment-card) > .pr-reactions')].map(row => {
      const message = row.parentElement as HTMLElement;
      const text = fixtureElement(':is(.lrc-message__body, .pr-comment-card__body) .markdown-body', message, 'A comment has its text').getBoundingClientRect();
      const chips = [...row.children].map(chip => chip.getBoundingClientRect());
      assert(new Set(chips.map(chip => Math.round(chip.height))).size === 1 && chips.length === 2,
        `The reaction and the add button must be one height: ${chips.map(chip => chip.height)}`);
      return { above: chips[0].top - text.bottom, below: message.getBoundingClientRect().bottom - chips[0].bottom };
    });
    assert(measured.length === 2, `A comment card and a review thread must both show reactions, not ${measured.length}`);
    assert(measured.every(({ above, below }) => Math.abs(above - 8) < 1 && below >= 8 && below <= 16),
      `Reactions must sit 8px under their comment, with no extra space below: ${JSON.stringify(measured)}`);
    return 'Reactions keep an even gap above and below';
  }
  finally {
    dispose();
    window.bridge = original;
  }
}

/** The header is the window's top right: the Assistant's bar rests over it as its mark, and the header's controls end before it. */
export async function runAskBarRoom(): Promise<string> {
  const original = window.bridge;
  const detail = prDetail({ id: 7, repo: 'owner/repo', number: 7, title: 'Implementation', htmlUrl: null, draft: false, mergeable: null, mergeableState: null,
    author: 'alice', updatedAt: '2026-01-01T00:00:00Z', body: 'Original description', deletions: 1, viewerCanWrite: false });
  // Crowded, the bar also holds a running Developer task and Submit review for a pending comment.
  let crowded = false;
  const workspace = workspaceFixture({ id: 'workspace', monitoredOwner: 'owner', monitoredRepo: 'repo' });
  window.bridge = {
    getWorkspaceHostingViewer: async () => 'bob',
    fetchWorkspaceHostingAttention: async () => ({ login: 'bob', pullRequests: [] }),
    getUserProfile: async () => { throw new Error('No viewer in this fixture'); },
    fetchPrs: async () => ({ pullRequests: [remotePullRequest(detail, 'bob')], page: 0, pageSize: 50, totalPullRequests: 1, openPullRequests: 1, hasMore: false }),
    onPullRequestsSynced: () => () => {},
    listWorkspaces: async () => crowded ? [workspace] : [],
    findAgentReview: async () => null,
    findTaskAgentReview: async () => null,
    findPullRequestTask: async () => crowded ? { workspaceId: workspace.id, taskId: 'development-task' } : null,
    getAgentTask: async () => ({ ...previewTask(workspace.id, 'development-task'), developmentContinuationUnfinished: true }),
    listAgentTaskActivity: async () => ({}),
    getRelatedPullRequests: async () => [],
    listAgentReviews: async () => [],
    listLocalReviewComments: async () => [],
    getReviewDraft: async () => reviewDraftFixture({ repo: detail.repo, number: detail.number, version: 0, items: crowded ? [{ id: 'item-1', source: 'MANUAL',
      findingId: null, findingRevision: null, path: 'src/Main.java', side: 'RIGHT', commitId: null, line: 3, startLine: null, body: 'Pending comment',
      included: true, published: false, publication: null }] : [] }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    refreshAllPullRequestDetailByRef: async () => detail,
    recordRecentTouch: async () => {},
    fetchPrDiffFiles: async () => [],
    fetchPrDiffCommits: async () => [],
    refreshPrDiffFiles: async () => [],
  } satisfies Partial<Bridge> as unknown as Bridge;
  // The app's shell around the page, with the Assistant's bar resting at the top right.
  const shell = document.createElement('div');
  shell.className = 'browser-workspace';
  shell.innerHTML = '<main class="app-content" style="height: 100vh"></main><div class="ask-dock"><div class="ask-bar"><div class="ask-bar__island"></div></div></div>';
  document.body.append(shell);
  const content = shell.firstElementChild as HTMLElement;
  const root = createRoot(content);
  const bar = () => fixtureElement<HTMLElement>('.work-head__row', content, 'The details pane is open');
  // How the two bars meet: the room the pane's bar leaves, the Assistant bar's width, and the gap between the pane's last button and it.
  const meeting = () => {
    const ask = fixtureElement('.ask-bar', shell).getBoundingClientRect();
    const end = Math.max(...[...bar().querySelectorAll('button')].filter(button => button.checkVisibility()).map(button => button.getBoundingClientRect().right));
    return `${getComputedStyle(bar()).paddingRight} ${ask.width} ${Math.round(ask.left - end)}`;
  };
  try {
    // A 1040px page leaves the list 400px and the pane 640px; a 1400px page leaves the pane 1000px.
    content.style.width = '1040px';
    flushSync(() => root.render(<PullsScreen />));
    await until(() => content.querySelector('.work-head__number') !== null, 'The pull request opens in the details pane');
    await until(() => meeting().startsWith('56px 32 '), 'A 640px pane has the bar rest as its mark').catch(() => assert(false, `A 640px pane has the bar rest as its mark: ${meeting()}`));
    assert(Number(meeting().split(' ')[2]) >= 12, `The pane's buttons end before the mark: ${meeting()}`);
    content.style.width = '1400px';
    await settle();
    assert(meeting().startsWith('56px 32 ') && Number(meeting().split(' ')[2]) >= 12, `A wide pane keeps the mark too, so the title has the room: ${meeting()}`);
    // With room the details stand beside the cards; without it they wait, and lie over them once asked for. Each choice is kept.
    const details = () => content.querySelector<HTMLElement>('.pull-details');
    const cards = () => fixtureElement('.pull-columns__page', content).getBoundingClientRect();
    const toggle = async () => { fixtureElement<HTMLButtonElement>('.work-head__details button', content).click(); await settle(); };
    await until(() => details() !== null, 'A page with room has its details beside it');
    assert(Math.abs((details()?.getBoundingClientRect().left ?? 0) - cards().right) <= 1, 'The details stand beside the cards');
    await toggle();
    assert(details() === null, 'The header\'s button puts the details away');
    content.style.width = '1040px';
    await settle(); await settle();
    assert(details() === null, 'A narrow page keeps its whole width');
    await toggle();
    assert(details()?.classList.contains('is-over') === true && (details()?.getBoundingClientRect().left ?? 0) < cards().right, 'Asked for, they lie over the cards');
    await toggle();
    content.style.width = '1400px';
    await settle(); await settle();
    assert(details() === null, 'A wide page remembers they were put away');
    await toggle();
    const view = async (name: string) => { fixtureElement<HTMLButtonElement>(`[role="tab"][aria-label="${name}"]`, content).click(); await settle(); };
    await view('Changes');
    assert(content.querySelector('[role="tab"][aria-label="Changes"]')?.getAttribute('aria-selected') === 'true' && details() === null, 'Only Overview opens the details by itself');
    await view('Overview');
    assert(details() !== null, 'Back on Overview they stand beside it again');
    // With a running task and a comment to send, the header still ends before the mark.
    flushSync(() => root.unmount());
    crowded = true;
    const crowdedRoot = createRoot(content);
    flushSync(() => crowdedRoot.render(<PullsScreen />));
    try {
      await until(() => content.querySelector('.work-head__number') !== null, 'The pull request opens in the details pane');
      const submit = () => [...content.querySelectorAll<HTMLButtonElement>('.work-head__tools button')].find(button => button.ariaLabel?.startsWith('Submit review'));
      await until(() => content.querySelector('.pull-details [data-status="running"]') !== null && submit() !== undefined, 'The details show the run, and the header ends in Submit review');
      await until(() => meeting().startsWith('56px 32 '), 'A busy pane has the bar rest as its mark')
        .catch(() => assert(false, `A busy pane has the bar rest as its mark: ${meeting()}`));
      assert(Number(meeting().split(' ')[2]) >= 12, `The crowded pane's buttons end before the mark: ${meeting()}`);
      submit()?.click();
      await until(() => content.querySelector('[aria-label="Close review dialog"]') !== null, 'Submit review opens the review sheet');
      const close = fixtureElement<HTMLElement>('[aria-label="Close review dialog"]', content);
      const box = close.getBoundingClientRect();
      const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
      assert(hit === close, `The Assistant's mark must not cover the review sheet's close button: ${hit?.outerHTML.slice(0, 80)}`);
    }
    finally { flushSync(() => crowdedRoot.unmount()); }
    return 'The header makes room for the Assistant';
  }
  finally {
    flushSync(() => root.unmount());
    shell.remove();
    window.bridge = original;
  }
}

export async function runTitleEdit(): Promise<string> {
  const original = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  let detail: PullRequestDetailDto = { ...reviewDetail(reviewFixture()), viewerCanWrite: true,
    title: 'Fix leaked temp tables on JDBC rollback (ENG-8689: TestPostgreSqlRollbacks.testRollbackMerge)' };
  const writes: { repo: string; number: number; title: string; answer: ReturnType<typeof Promise.withResolvers<void>> }[] = [];
  window.bridge = { ...original,
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => { throw new Error('No viewer in this fixture'); },
    updatePrTitle: (repo, number, title) => {
      const answer = Promise.withResolvers<void>();
      writes.push({ repo, number, title, answer });
      return answer.promise;
    },
  };
  const render = () => flushSync(() => root.render(<PullRequestHeader key={detail.number} pr={remotePullRequest(detail, 'viewer')} beside compact={false} refreshing={false}
    detail={detail} onRefresh={async () => {}} onDetailUpdate={(repo, number, update) => {
      if (repo === detail.repo && number === detail.number) { detail = update(detail); render(); }
    }} />));
  const edit = async () => { (await headerChoice('Edit title', host)).click(); await settle(); };
  const button = (label: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>('button')]
      .find(value => value.getAttribute('aria-label') === label || value.textContent === label);
    assert(found !== undefined, `Missing ${label}`);
    return found;
  };
  const input = () => {
    const found = fixtureElement<HTMLTextAreaElement>('[aria-label="Pull request title"]', host, 'Title editor must be open');
    return found;
  };
  const type = async (value: string) => {
    changeInput(input(), value);
    await settle();
  };
  try {
    render(); await settle();
    const heading = fixtureElement<HTMLElement>('.work-head__title', host);
    const tools = fixtureElement<HTMLElement>('.work-head__tools', host);
    assert(heading.textContent === `${detail.title} #${detail.number}` && heading.getBoundingClientRect().top >= tools.getBoundingClientRect().bottom - 1
      && heading.scrollWidth <= heading.clientWidth, 'The whole title shows under the header\'s controls, ending in its number');
    await edit();
    assert(input().value === detail.title && document.activeElement === input(), 'Editing must focus and prefill the current title');
    const editorBounds = input().getBoundingClientRect();
    const rowBounds = host.querySelector('.work-head__row')?.getBoundingClientRect();
    assert(editorBounds.width > 200 && rowBounds !== undefined && editorBounds.right <= rowBounds.right + 1,
      'The inline editor must fit the title\'s row in a narrow pane');
    assert(editorBounds.height >= 84 && getComputedStyle(input()).fontSize === '16px'
      && input().scrollHeight <= input().clientHeight, 'The taller editor must show the whole title in a smaller font');
    assert(button('Save').disabled, 'Unchanged titles must not write');
    await type('A longer title '.repeat(20));
    assert(input().getBoundingClientRect().height > editorBounds.height && input().scrollHeight <= input().clientHeight,
      'The title editor must grow to show longer text');
    await type(detail.title);
    await type('   ');
    assert(button('Save').disabled, 'Blank titles must not write');
    await type('Cancel this edit');
    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    assert(host.querySelector('textarea[aria-label="Pull request title"]') === null && writes.length === 0, 'Escape must cancel without writing');
    await edit();
    await type('  Updated\ntitle  ');
    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', isComposing: true, bubbles: true }));
    await settle();
    assert(writes.length === 0, 'IME composition must not save the title');
    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    assert(Number(writes.length) === 1 && writes[0].title === 'Updated title' && writes[0].repo === detail.repo
      && writes[0].number === detail.number && input().disabled, 'Save must trim and send one write for this PR');
    writes[0].answer.reject(new Error('Permission denied'));
    await settle();
    assert(input().value === '  Updated title  ' && host.querySelector('[role="alert"]')?.textContent?.includes('Permission denied') === true,
      'Rejected edits must retain the draft and show the failure');
    button('Save').click(); await settle();
    writes[1].answer.resolve(); await settle();
    assert(detail.title === 'Updated title' && host.querySelector('.work-head__title > span')?.textContent === 'Updated title'
      && host.querySelector('.pr-title-editor') === null, 'Successful saves must update the shared detail and close editing');
    await edit();
    await type('Stale draft');
    detail = { ...detail, title: 'Changed elsewhere' }; render();
    button('Save').click(); await settle();
    assert(Number(writes.length) === 2 && host.querySelector('[role="alert"]')?.textContent?.includes('changed while you were editing') === true,
      'A refreshed title must not be overwritten by a stale edit');
    button('Cancel').click(); await settle();
    await edit();
    await type('Late save'); button('Save').click(); await settle();
    detail = { ...detail, number: detail.number + 1, title: 'Another PR' }; render();
    writes[2].answer.resolve(); await settle();
    assert(host.querySelector('.work-head__title > span')?.textContent === 'Another PR' && host.querySelector('.pr-title-editor') === null,
      'A late save must not affect another PR');
    detail = { ...detail, viewerCanWrite: false }; render();
    await headerChoice('Copy link', host);
    assert(![...document.querySelectorAll('.atn-menu__text')].some(text => text.textContent === 'Edit title'), 'Another author requires write permission');
    closeMenu();
    return 'Inline title edits preserve drafts and scope writes to the selected PR';
  }
  finally {
    dispose();
    window.bridge = original;
  }
}

/** A pull request beside its task, on a page `length` px tall. */
function PageBesideTask({ detail, length }: { detail: PullRequestDetailDto; length: number }) {
  const { scrolled, onScrollCapture } = useScrolled('overview');
  return <div className="pull-detail" style={{ height: 500 }} onScrollCapture={onScrollCapture}>
    <PullRequestHeader pr={remotePullRequest(detail, 'viewer')} beside compact={scrolled} refreshing={false} detail={detail} onRefresh={async () => {}} onDetailUpdate={() => {}} />
    <div className="pull-detail__body"><div style={{ height: length }} /></div>
  </div>;
}

export async function runHeaderFold(): Promise<string> {
  const { host, root, dispose } = createFixtureRoot();
  const detail = reviewDetail(reviewFixture());
  const page = () => fixtureElement<HTMLElement>('.pull-detail__body', host);
  const folded = () => host.querySelector('.work-head.is-compact') !== null;
  const scroll = async (top: number) => { page().scrollTop = top; for (let frame = 0; frame < 4; frame++) await settle(); };
  try {
    flushSync(() => root.render(<PageBesideTask detail={detail} length={0} />)); await settle();
    const height = page().clientHeight;
    const jumped: string[] = [];
    for (let room = 10; room <= 300; room += 10) {
      flushSync(() => root.render(<PageBesideTask detail={detail} length={height + room} />));
      await scroll(room);
      if (page().scrollTop < Math.min(room, 24)) jumped.push(`${room}px → ${page().scrollTop}`);
      await scroll(0);
      assert(!folded(), `The header must unfold at the top of a page with ${room}px to scroll`);
    }
    assert(jumped.length === 0, `Folding the header must not send a short page back to its top: ${jumped.join(', ')}`);
    await scroll(300);
    assert(folded(), 'A long page must still fold the header');
    return 'The header folds only where the page keeps its place';
  }
  finally { dispose(); }
}

export async function runDescriptionEdit(mode: 'layout' | 'editing'): Promise<number> {
  const original = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  let detail: PullRequestDetailDto = { ...reviewDetail(reviewFixture()), viewerCanWrite: true, body: 'Original description' };
  const writes: { repo: string; number: number; body: string; answer: ReturnType<typeof Promise.withResolvers<void>> }[] = [];
  window.bridge = { ...original,
    getUserProfile: async () => { throw new Error('No viewer in this fixture'); },
    updatePrDescription: (repo, number, body) => {
      const answer = Promise.withResolvers<void>();
      writes.push({ repo, number, body, answer });
      return answer.promise;
    },
  };
  const render = () => flushSync(() => root.render(<PullOverview pr={remotePullRequest(detail, 'viewer')}
    detail={detail} onRefresh={async () => {}} onDetailUpdate={(repo, number, update) => {
      if (repo === detail.repo && number === detail.number) { detail = update(detail); render(); }
    }} />));
  const card = () => fixtureElement('.pr-description', host);
  const input = () => fixtureElement<HTMLTextAreaElement>('[aria-label="Pull request description"]', card());
  const click = async (label: string) => { textButton(label, card()).click(); await settle(); };
  const type = async (value: string) => { changeInput(input(), value); await settle(); };
  const draft = '<!-- Template note -->\n## Updated description\n\nKeep **bold text** and `code`.\n\n- [ ] Run checks\n';
  try {
    render(); await settle();
    await click('Edit description');
    assert(input().value === detail.body && document.activeElement === input(), 'Editing must focus and prefill the description');
    assert(textButton('Save', card()).disabled, 'An unchanged description must not write');
    const bounds = input().getBoundingClientRect();
    const editorBounds = fixtureElement('.pr-description-editor', card()).getBoundingClientRect();
    const cardBounds = card().getBoundingClientRect();
    assert(bounds.height >= Math.min(360, innerHeight * 0.5) && getComputedStyle(input()).resize === 'vertical',
      'The description editor must start taller and remain resizable');
    assert(Math.abs(editorBounds.width - cardBounds.width) <= 2 && bounds.right < cardBounds.right
      && cardBounds.right <= host.getBoundingClientRect().right && (innerWidth < 900 || editorBounds.width > 780),
    'The editor must use the full description card width and fit narrow panes');
    await type('Long description line\n'.repeat(80));
    assert(input().getBoundingClientRect().height > bounds.height
      && input().getBoundingClientRect().height <= innerHeight * 0.7 + 1, 'Long descriptions must grow within the viewport limit');
    await type(draft);
    await click('Preview');
    const preview = fixtureElement('.pull-diff-review__preview', card());
    const previewBounds = preview.getBoundingClientRect();
    assert(previewBounds.height >= Math.min(360, innerHeight * 0.5) && previewBounds.right <= cardBounds.right,
      'The preview must retain the editing space and fit the description card');
    if (mode === 'layout') return writes.length;
    assert(preview.querySelector('h2')?.textContent === 'Updated description'
      && preview.querySelector('strong')?.textContent === 'bold text'
      && !preview.textContent?.includes('Template note') && input().hidden,
    'Preview must render the unsaved Markdown and hide template comments');
    assert(writes.length === 0, 'Preview must not write the draft');
    await click('Write');
    assert(input().value === draft && !input().hidden, 'Switching back to Write must preserve the exact Markdown draft');
    await click('Preview');
    await click('Save');
    assert(Number(writes.length) === 1 && writes[0].repo === detail.repo && writes[0].number === detail.number
      && writes[0].body === draft, 'Save from Preview must send the exact draft to this PR');
    writes[0].answer.reject(new Error('Permission denied'));
    await settle();
    assert(input().value === draft && card().querySelector('[role="alert"]')?.textContent?.includes('Permission denied'),
      'A failed save must retain the draft and show its error');
    await click('Preview');
    await click('Save');
    writes[1].answer.resolve();
    await settle();
    assert(detail.body === draft && card().querySelector('.pr-description-editor') === null,
      'Successful saves must update the description and close the editor');
    await click('Edit description');
    await type('  \n');
    await click('Preview');
    assert(card().querySelector('.pull-diff-review__preview')?.textContent === 'Nothing to preview',
      'An empty draft must explain the empty preview');
    await click('Cancel');
    await click('Edit description');
    assert(input().value === draft && !input().hidden, 'Cancel must discard unsaved text and reopen the saved description in Write');
    return writes.length;
  }
  finally {
    dispose();
    window.bridge = original;
  }
}

export async function runPrivateThreads(answeredBy: 'task' | 'review' | 'history' | 'closed-history' = 'task', taskPanel = false): Promise<string> {
  setCached('private-thread-drafts:8', undefined);
  const at = '2026-10-01T00:00:00Z';
  const detail: PullRequestDetailDto = prDetail({
    id: 8, repo: 'owner/repo', number: 8, title: 'Resolve owners', htmlUrl: null,
    mergeable: null, mergeableState: null, author: 'alice', createdAt: at, updatedAt: at,
    body: 'Resolves owners.',
    deletions: 1,
    recentActivity: [
      timelineActivity({ actor: 'carol', eventType: 'commented', timestamp: at, body: 'Should this cache be keyed by id?', remoteId: 81 }, payload),
      timelineActivity({ actor: 'alice', eventType: 'commented', timestamp: at, body: 'Good point, checking.', remoteId: 82 }, payload),
    ],
  });
  const task: AgentTaskDto = { ...previewTask('workspace-1', 'development-task'), checkoutRemovedAt: null };
  const retained = answeredBy === 'history' || answeredBy === 'closed-history';
  const review = reviewFixture({ repo: 'owner/repo', number: 8, workspaceId: 'workspace-1',
    ...(answeredBy === 'closed-history' ? { state: 'CLOSED', closedAt: at } : {}) });
  const taskReview = reviewFixture({ id: 'newer-local-review', repo: detail.repo, number: null, sourceTaskId: task.id,
    createdAt: '2026-10-02T00:00:00Z' });
  const asked: { taskId: string; reviewId: string | null; key: string; question: string }[] = [];
  const pending = (taskId: string, key: string): TaskDiscussionDto => ({ id: 'thread-1', taskId, turnId: 'review-comment', quote: key, occurrence: 1,
    resolved: false, pending: true, providerLane: 'codex', version: 1, createdAt: at, updatedAt: at, comment: { repo: 'owner/repo', number: 8, key }, replyDraft: null, replyDraftError: null,
    messages: [{ id: 'hidden', author: 'USER', body: SUMMARY_REQUEST, createdAt: at, error: null }] });
  const history: TaskDiscussionDto[] = retained ? [{ ...pending(review.task.id, 'issue_comment:81'), pending: false,
    messages: [
      { id: 'earlier-question', author: 'USER', body: 'Why did we keep the original cache?', createdAt: at, error: null },
      { id: 'earlier-answer', author: 'AGENT', body: 'The original cache avoids duplicate owner lookups.', createdAt: at, error: null },
    ] }] : [];
  const original = window.bridge;
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    fetchPrDiffFiles: async () => [file('owner.txt')],
    fetchPrDiffCommits: async () => commits,
    findAgentReview: async () => answeredBy === 'review' ? review : null,
    findTaskAgentReview: async () => retained ? taskReview : null,
    listAgentReviews: async () => retained || answeredBy === 'review' ? [review] : [],
    findPullRequestTask: async () => answeredBy !== 'review'
      ? { workspaceId: task.workspaceId, taskId: task.id, taskState: 'OPEN', version: 1, linked: true } : null,
    getAgentTask: async () => task,
    listTaskDiscussions: async () => [],
    askTaskDiscussionComment: async request => {
      asked.push({ taskId: request.taskId, reviewId: null, key: request.key, question: request.question });
      return pending(request.taskId, request.key);
    },
    listReviewDiscussions: async reviewId => {
      assert(reviewId === review.id, 'Comment history must come from the original PR review, not the newer local review');
      return [...history];
    },
    askReviewCommentThread: async (reviewId, key, question) => {
      asked.push({ taskId: review.task.id, reviewId, key, question });
      if (retained) {
        history[0] = { ...history[0], version: history[0].version + 1, pending: true,
          messages: [...history[0].messages, { id: 'follow-up', author: 'USER', body: question, createdAt: at, error: null }] };
        return history[0];
      }
      return pending(review.task.id, key);
    },
    listLocalReviewComments: async () => [],
    listWorkspaces: async () => [],
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    setPrAttentionHandled: async () => {},
    fetchMergeMode: async () => ({ mergeQueue: false }),
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'fetchPrDiffFiles'
    | 'fetchPrDiffCommits' | 'findAgentReview' | 'findTaskAgentReview' | 'listAgentReviews' | 'findPullRequestTask' | 'getAgentTask' | 'listTaskDiscussions' | 'askTaskDiscussionComment'
    | 'listReviewDiscussions' | 'askReviewCommentThread' | 'listLocalReviewComments' | 'listWorkspaces' | 'fetchAttentionPrs'
    | 'setPrAttentionHandled' | 'fetchMergeMode' | 'recordRecentTouch'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '1200px';
  host.style.height = '800px';
  let offered = false;
  // The page's own header is above its view; the task's panel tells the header it sits under.
  const threads = () => taskPanel ? offered : host.querySelector('.work-head') !== null;
  const askButtons = () => [...host.querySelectorAll<HTMLButtonElement>('.pr-ask-agent')].filter(button => button.textContent === 'Ask');
  try {
    // The Assistant's Comment opens a pull request this way, to write in its comment box.
    if (!taskPanel) requestPullComment('Owner/Repo', 8);
    flushSync(() => root.render(taskPanel
      ? <TaskPullRequestView pr={remotePullRequest(detail, 'alice')} workspaceId="workspace-1" detail={detail}
        loading={false} error={null} onRefresh={async () => {}} onDetailUpdate={() => {}} onDetailChange={() => {}} onPrivateThreads={choice => { offered = choice !== null; }}
        privateThreads={{ workspaceId: task.workspaceId, threads: new Map(), busy: false, busyReason: '', disabledReason: null,
          ask: async (key, question) => { asked.push({ taskId: task.id, reviewId: null, key, question }); },
          resolve: async () => {}, retry: async () => {}, draftReply: async () => '' }} />
      : <PullsScreen initialPr={{ repo: 'owner/repo', number: 8 }}
        repositoryScope={{ workspaceId: 'workspace-1', repository: 'owner/repo' }} onClose={() => {}} />));
    for (let attempt = 0; attempt < 30 && !(threads() && host.textContent?.includes('Should this cache be keyed by id?') && askButtons().length === 1); attempt++) await settle();
    assert(taskPanel || document.activeElement === host.querySelector('.pr-composer textarea'), 'A pull request opened to comment on has its comment box focused');
    assert(threads() && host.textContent?.includes('Should this cache be keyed by id?') === true,
      `A pull request with a ${answeredBy} to answer must let the header show and hide its private threads`);
    const asks = askButtons();
    assert(asks.length === 1, `Only carol's comment may offer Ask, not the viewer's own; found ${asks.length}`);
    if (retained) {
      await until(() => host.querySelector('.pr-private-chip') !== null, 'The original review discussion must load alongside the development task');
      const chip = host.querySelector<HTMLButtonElement>('.pr-private-chip');
      assert(chip !== null && chip.textContent?.includes('1 reply'), 'A newer task and local review must retain the original question’s history chip');
      chip.click();
    }
    else asks[0].click();
    await settle();
    if (retained) {
      assert(host.textContent?.includes('Why did we keep the original cache?')
        && host.textContent?.includes('The original cache avoids duplicate owner lookups.'),
      'Opening a retained private thread must show its original question and answer');
      if (answeredBy === 'closed-history' && !taskPanel) {
        const people = [...host.querySelectorAll<HTMLButtonElement>('.pr-private-people [aria-pressed]')];
        assert(people.map(person => `${person.textContent}:${person.getAttribute('aria-pressed')}`).join() === 'Dev agent:true,Reviewer:false' && asks[0].disabled === false
          && host.textContent?.includes('read-only') !== true, `The ended review stays readable, and the task's agent can go on: ${people.map(person => person.outerHTML).join()}`);
        return 'The pull-request page keeps a closed review’s answers, and asks the task’s agent next';
      }
      if (answeredBy === 'closed-history') {
        assert(asks[0].disabled && host.querySelector('[aria-label="Private question to the agent"]') === null
          && host.textContent?.includes('read-only'), 'A closed review’s retained history must open without offering a follow-up');
        return 'The pull-request page retains closed review history read-only';
      }
    }
    const field = host.querySelector<HTMLTextAreaElement>('[aria-label="Private question to the agent"]');
    const both = host.querySelector('.pr-private-people') !== null;
    assert(field !== null && both === !taskPanel
      && host.textContent?.includes(`on carol’s comment · only the ${both ? 'agents see' : 'agent sees'} this`) === true,
      `Ask must bring carol’s private thread forward, with both agents on the user’s own pull request: ${both}`);
    if (retained) { changeInput(field, 'Which lookup does it avoid?'); await settle(); }
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
    await settle();
    const expected = answeredBy === 'task'
      ? { taskId: task.id, reviewId: null, key: 'issue_comment:81', question: '' }
      : { taskId: review.task.id, reviewId: review.id, key: 'issue_comment:81', question: retained ? 'Which lookup does it avoid?' : '' };
    assert(JSON.stringify(asked) === JSON.stringify([expected]), `The ${answeredBy} must answer the page's question: ${JSON.stringify(asked)}`);
    if (retained) {
      assert(host.textContent?.includes('The original cache avoids duplicate owner lookups.'), 'A follow-up must retain the original conversation');
      return 'The pull-request page restores earlier Ask history and follows up through its original review';
    }
    return answeredBy === 'task'
      ? 'The pull-request page hosts its development task’s private threads on other people’s comments'
      : 'The pull-request page hosts its review’s private threads on other people’s comments';
  }
  finally {
    dispose();
    window.bridge = original;
  }
}

/** Fix on the pull request's own page, which has no task of its own to send the comment to. */
export async function runFixComments(): Promise<string> {
  const repo = 'fix-tests/comments';
  const comment = (remoteId: number, actor: string, body: string) =>
    timelineActivity({ actor, eventType: 'commented', timestamp: null, body, remoteId }, payload);
  const own = (number: number, over: Partial<PullRequestDetailDto> = {}): PullRequestDetailDto => prDetail({ id: 9000 + number, repo, number,
    title: `Pull request ${number}`, author: 'alice', htmlUrl: `https://github.com/${repo}/pull/${number}`,
    recentActivity: [comment(1, 'carol', 'Add a test for strings.'), comment(2, 'alice', 'Looking into it.'), comment(3, 'dave', 'Rename this helper.')], ...over });
  const details = new Map([own(1), own(2, { state: 'merged' }), own(3, { author: 'bob' })].map(detail => [detail.number, detail]));
  const catalog = await createPreviewBridge('workspace-1').getModelSettings();
  let link: PullRequestTaskLink | null = { workspaceId: 'workspace-1', taskId: 'finished-task' };
  let assignFails = true;
  const assigned: unknown[][] = [];
  const turns: StartAgentTurnRequest[] = [];
  const opened: unknown[] = [];
  const original = window.bridge;
  const bridge = {
    getWorkspaceHostingViewer: async () => 'alice',
    fetchWorkspaceHostingAttention: async () => ({ login: 'alice', pullRequests: [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPullRequestDetailByRef: async (_repo: string, number: number) => {
      const detail = details.get(number);
      assert(detail !== undefined, `Unexpected pull request ${number}`);
      return detail;
    },
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    listWorkspaces: async () => [],
    findAgentReview: async () => null,
    findTaskAgentReview: async () => null,
    listAgentReviews: async () => [],
    findPullRequestTask: async () => link,
    getAgentTask: async (taskId: string) => ({ ...previewTask('workspace-1', taskId), state: taskId === 'finished-task' ? 'COMPLETED' : 'OPEN',
      checkoutRemovedAt: null, mutationClaim: null, developmentContinuationUnfinished: false }),
    assignPullRequestAgent: async (...request: Parameters<Bridge['assignPullRequestAgent']>) => {
      assigned.push(request);
      if (assignFails) throw new Error('The Mac could not fetch the pull request’s code');
      link = { workspaceId: 'workspace-1', taskId: 'fix-task' };
      return link;
    },
    startAgentTurn: async (request: StartAgentTurnRequest) => {
      turns.push(request);
      return { state: 'RUNNING', knownUnsent: false } as AgentTurnDto;
    },
    listTaskDiscussions: async () => [],
    listLocalReviewComments: async () => [],
    fetchMergeMode: async () => ({ mergeQueue: false }),
    setPrAttentionHandled: async () => {},
    recordRecentTouch: async () => {},
    getModelSettings: async () => catalog,
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPullRequestDetailByRef' | 'fetchAttentionPrs'
    | 'listWorkspaces' | 'findAgentReview' | 'findTaskAgentReview' | 'listAgentReviews' | 'findPullRequestTask' | 'getAgentTask' | 'assignPullRequestAgent'
    | 'startAgentTurn' | 'listTaskDiscussions' | 'listLocalReviewComments' | 'fetchMergeMode' | 'setPrAttentionHandled' | 'recordRecentTouch' | 'getModelSettings'>;
  Object.assign(window, { bridge });
  const onZoom = (event: Event) => { opened.push((event as CustomEvent).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1250px;height:850px';
  const show = async (number: number) => {
    flushSync(() => root.render(<PullsScreen key={number} initialPr={{ repo, number }}
      repositoryScope={{ workspaceId: 'workspace-1', repository: repo }} onClose={() => {}} />));
    await until(() => buttons('Ask').length === 2, `Both reviewers' comments must load on #${number}`);
  };
  const buttons = (label: string) => [...host.querySelectorAll<HTMLButtonElement>('button')].filter(button => button.textContent?.trim() === label);
  const dialog = () => host.querySelector<HTMLDialogElement>('dialog.sh-confirm-dialog');
  try {
    await show(1);
    await until(() => buttons('Fix').length === 2 && buttons('Fix').every(button => !button.disabled),
      'Other people’s comments on your own open pull request offer a fix, and your own do not');

    // The last task is completed, so a fix starts another, on an agent chosen first.
    buttons('Fix')[0].click();
    await until(() => dialog()?.querySelector('select') != null, 'Without an open task, choose the agent that starts one');
    assert(dialog()?.textContent?.includes('carol’s comment') === true && Number(assigned.length) === 0, 'Nothing starts before the choice');
    const confirm = fixtureElement<HTMLButtonElement>('dialog .sh-button--primary', host);
    assert(confirm.getBoundingClientRect().width > 60 && confirm.textContent === 'Start task', 'The comment header must not restyle the dialog');
    buttons('Cancel').at(-1)?.click();
    await until(() => dialog() === null && buttons('Fix').length === 2, 'Cancel starts nothing and offers the fix again');
    assert(Number(assigned.length) === 0 && turns.length === 0, 'Cancel neither creates a task nor sends the comment');

    buttons('Fix')[0].click();
    await until(() => dialog()?.querySelector('select') != null, 'The choice opens again');
    buttons('Start task')[0].click();
    await until(() => host.textContent?.includes('could not fetch the pull request') === true, 'A task that could not start says why on its comment');
    assert(dialog() === null && Number(turns.length) === 0 && buttons('Fix').length === 2, 'A failed start sends nothing and can be tried again');

    assignFails = false;
    buttons('Fix')[0].click();
    await until(() => dialog()?.querySelector('select') != null, 'A retry asks again');
    buttons('Start task')[0].click();
    await until(() => buttons('Open task').length === 1, 'A sent comment offers its task');
    const [workspaceId, requestedRepo, number, otherAuthor, launch] = assigned[1];
    assert(workspaceId === 'workspace-1' && requestedRepo === repo && number === 1 && otherAuthor === false
      && typeof (launch as { laneId?: unknown }).laneId === 'string', `The task starts on the chosen agent (${JSON.stringify(assigned[1])})`);
    assert(Number(turns.length) === 1 && turns[0].taskId === 'fix-task' && turns[0].idempotencyKey.startsWith('review-fix:')
      && turns[0].message.startsWith('# Review comment fix request\n\nAuthor: carol\n') && turns[0].message.endsWith('> Add a test for strings.'),
    `The new task gets the comment as the reviewer's words (${JSON.stringify(turns)})`);
    buttons('Open task')[0].click();
    assert(JSON.stringify(opened) === JSON.stringify([{ kind: 'task', workspaceId: 'workspace-1', taskId: 'fix-task' }]), 'Open task opens the task it started');

    // The task is open now, so the next comment goes straight to it.
    await until(() => buttons('Fix').some(button => !button.disabled), 'The other comment still offers its fix');
    buttons('Fix')[0].click();
    await until(() => buttons('Open task').length === 2, 'The next comment is sent in one click');
    assert(dialog() === null && Number(assigned.length) === 2 && Number(turns.length) === 2 && turns[1].taskId === 'fix-task'
      && turns[1].message.endsWith('> Rename this helper.'), 'The open task is reused without asking');

    for (const [hidden, why] of [[2, 'A merged pull request'], [3, 'Someone else’s pull request']] as const) {
      await show(hidden);
      await settle();
      assert(buttons('Fix').length === 0, `${why} offers no fix`);
    }

    // The header's task buttons stay when the details are put away, so what they ask and why they fail must show without them.
    link = null;
    await show(1);
    await settle();
    host.querySelector<HTMLButtonElement>('[aria-label="Hide details"]')?.click(); await settle();
    assert(host.querySelector('.pull-details') === null, 'The details are put away');
    for (const label of ['Start development', 'Start a review']) {
      fixtureElement<HTMLButtonElement>(`.task-buttons [aria-label="${label}"]`, host).click();
      await until(() => dialog()?.querySelector('select') != null, `${label} asks which agent takes it without the details open`);
      buttons('Cancel').at(-1)?.click();
      await until(() => dialog() === null, 'Cancel closes the question');
    }
    bridge.findPullRequestTask = async () => { throw new Error('Task lookup failed'); };
    fixtureElement<HTMLButtonElement>('.task-buttons [aria-label="Start a review"]', host).click();
    await until(() => document.querySelector('.sh-toast')?.textContent === 'Task lookup failed', 'A start that failed says why without the details open');
    return 'Fix starts or reuses the development task of your own pull request';
  }
  finally {
    window.removeEventListener(ZOOM_REFERENCE, onZoom);
    dispose();
    window.bridge = original;
  }
}


export async function runPreparePrivateThreads(mode: 'ready' | 'failure' | 'model' | 'workspace' | 'switch' = 'ready'): Promise<string> {
  const repo = `comment-tests/${mode}`;
  const number = 810;
  const localId = number + ['ready', 'failure', 'model', 'workspace', 'switch'].indexOf(mode) * 10;
  setCached(`private-thread-drafts:${localId}`, undefined);
  const review = reviewFixture({ repo, number, workspaceId: 'workspace-1', runs: [], findings: [] });
  const detail: PullRequestDetailDto = { ...reviewDetail(review), id: localId, recentActivity: [
    timelineActivity({ actor: 'carol', eventType: 'commented', timestamp: null, body: 'The caller already handles this exception.', remoteId: 8101 }, payload),
  ] };
  const nextDetail: PullRequestDetailDto = { ...detail, id: localId + 1, number: number + 1, title: 'Another pull request', recentActivity: [
    timelineActivity({ actor: 'dave', eventType: 'commented', timestamp: null, body: 'Please check the next PR.', remoteId: 8102 }, payload),
  ] };
  const repository = { owner: 'comment-tests', repo: mode };
  const workspace = workspaceFixture({
    id: 'workspace-1', name: 'repo', selectedRepositoryId: 1, selectedOwner: repository.owner, selectedRepo: repository.repo,
    monitoredRepositoryId: 1, monitoredOwner: repository.owner, monitoredRepo: repository.repo, hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, localRepositoryPath: '/managed/repo',
  });
  let watched = false;
  const cacheKey = `private-thread-drafts:${localId}`;
  const original = window.bridge;
  let prepared: AgentReviewDto | null = null;
  let prepareCount = 0;
  let reviewCount = 0;
  let readyModel = mode !== 'model';
  let release: (() => void) | null = null;
  const asked: { reviewId: string; key: string; question: string }[] = [];
  const saved: TaskDiscussionDto[] = [];
  const catalog = await createPreviewBridge('workspace-1').getModelSettings();
  const bridge = {
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    fetchPullRequestDetailByRef: async (_repo: string, requested: number) => requested === number ? detail : nextDetail,
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    listWorkspaces: async () => watched ? [workspace] : [],
    searchRepositories: async query => {
      assert(query === repo, 'Repository setup must look up the comment’s own repository');
      return [{ id: 1, repository, fullName: repo, description: null, visibility: 'public', fork: false,
        defaultBranch: 'main', upstream: null, existingWorkspaceId: null }];
    },
    previewWatch: async () => ({ selectedRepositoryId: 1, selectedRepository: repository, visibility: 'public', topology: 'DIRECT' as const, recommendedTopology: 'DIRECT' as const, forkModeAvailable: false,
      upstreamRepositoryId: null, upstreamRepository: null, monitoredRepositoryId: 1, monitoredRepository: repository,
      defaultBranch: 'main', developmentBase: 'origin/main', pushRemote: 'origin', pushRepository: repository,
      pushWritable: true, forkRequired: false, pullRequestBase: repository, fingerprint: 'routing', existingWorkspaceId: null }),
    watchRepository: async command => {
      assert(command.selectedRepositoryId === 1 && command.previewFingerprint === 'routing', 'Watch must use the confirmed repository');
      watched = true;
      return workspace;
    },
    findAgentReview: async (_workspace: string, _repo: string, requested: number) => requested === number ? prepared : null,
    listAgentReviews: async (_workspace: string, _repo: string, requested: number) => prepared !== null && requested === number ? [prepared] : [],
    findPullRequestTask: async () => null,
    listLocalReviewComments: async () => [],
    listReviewDiscussions: async () => [...saved],
    fetchMergeMode: async () => ({ mergeQueue: false }),
    setPrAttentionHandled: async () => {},
    recordRecentTouch: async () => {},
    getModelSettings: async () => readyModel ? catalog : { ...catalog, providers: [] },
    prepareReviewWorktree: async (workspaceId: string, requestedRepo: string, requestedNumber: number) => {
      prepareCount++;
      assert(workspaceId === 'workspace-1' && requestedRepo === repo && requestedNumber === number, 'Prepare must target only the selected PR');
      if (mode === 'failure' && prepareCount === 1) throw new Error('Could not fetch the PR branch');
      await new Promise<void>(resolve => { release = resolve; });
      prepared = review;
      return review;
    },
    startAgentReview: async () => { reviewCount++; throw new Error('Asking a comment must never start a full review'); },
    askReviewCommentThread: async (reviewId: string, key: string, question: string) => {
      asked.push({ reviewId, key, question });
      const at = '2026-10-01T00:00:00Z';
      const thread: TaskDiscussionDto = { id: 'prepared-thread', taskId: review.task.id, turnId: 'review-comment', quote: key,
        occurrence: 1, resolved: false, pending: false, providerLane: 'codex', version: asked.length, createdAt: at, updatedAt: at,
        comment: { repo, number, key }, replyDraft: null, replyDraftError: null, messages: [...(saved[0]?.messages ?? []),
          { id: `q${asked.length}`, author: 'USER', body: question, createdAt: at, error: null },
          { id: `a${asked.length}`, author: 'AGENT', body: 'The exception is handled by the caller.', createdAt: at, error: null }] };
      saved.splice(0, saved.length, thread);
      return thread;
    },
  } satisfies Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'fetchPullRequestDetailByRef' | 'fetchAttentionPrs' | 'listWorkspaces' | 'findAgentReview' | 'listAgentReviews'
    | 'findPullRequestTask' | 'listLocalReviewComments' | 'listReviewDiscussions' | 'fetchMergeMode' | 'setPrAttentionHandled'
    | 'recordRecentTouch' | 'getModelSettings' | 'prepareReviewWorktree' | 'startAgentReview' | 'askReviewCommentThread'
    | 'searchRepositories' | 'previewWatch' | 'watchRepository'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1250px;height:850px';
  const mount = (selected = number) => flushSync(() => root.render(<PullsScreen initialPr={{ repo, number: selected }}
    repositoryScope={mode === 'workspace' ? undefined : { workspaceId: 'workspace-1', repository: repo }} onClose={() => {}} />));
  const field = () => {
    const input = fixtureElement<HTMLTextAreaElement>('[aria-label="Private question to the agent"]', host, 'The private question must remain editable');
    return input;
  };
  const type = (value: string) => {
    const input = field();
    changeInput(input, value);
  };
  const send = () => field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
  const sendWhenReady = async () => {
    await until(() => host.querySelector('.pr-private-compose .agr-composer [data-variant="default"]:enabled') !== null,
      `The private question must be ready to send (${mode})`);
    send();
  };
  try {
    mount();
    await until(() => host.querySelector('.pr-ask-agent') !== null, `Ask must be visible without a task or review (${mode})`);
    host.querySelector<HTMLButtonElement>('.pr-ask-agent')?.click();
    await until(() => host.querySelector('textarea') !== null && !host.textContent?.includes('Loading PR context…'), 'The inline composer must open');
    type('Does their explanation address my concern?');
    await settle();
    assert(prepareCount === 0 && asked.length === 0 && reviewCount === 0, 'Opening and typing must not prepare or invoke an agent');
    assert(host.querySelector('.pr-private-fold__body')?.textContent?.includes('The caller already handles this exception.'), 'The source comment must remain visible');
    if (mode === 'workspace') {
      assert(host.textContent?.includes(`Watch ${repo} to ask the agent about its code.`), 'Missing workspace must be explained');
      assert([...host.querySelectorAll('button')].some(button => button.textContent === 'Watch repository'), 'Repository setup must be actionable');
      send(); await settle();
      assert(prepareCount === 0 && field().value.includes('my concern'), 'Setup must block sending without losing the question');
      const watch = [...host.querySelectorAll('button')].find(button => button.textContent === 'Watch repository');
      watch?.click();
      await until(() => document.querySelector('.modal-preview__confirm') !== null, 'Setup must open the existing watch confirmation');
      assert(!watched && prepareCount === 0, 'Opening setup must not watch the repository or create agent context');
      document.querySelector<HTMLButtonElement>('.modal-preview__confirm')?.click();
      await until(() => document.querySelector('.modal') === null && !host.textContent?.includes(`Watch ${repo}`)
        && !host.textContent?.includes('Loading PR context…'), 'Confirmed setup must refresh the PR without navigating away');
      assert(watched && field().value === 'Does their explanation address my concern?', 'Successful setup must preserve the question');
    }
    await sendWhenReady();
    if (mode === 'failure' || mode === 'model') {
      await until(() => host.textContent?.includes(mode === 'failure' ? 'Could not fetch the PR branch' : 'Choose a Review model') === true,
        'Failed setup must appear beside the question');
      assert(field().value === 'Does their explanation address my concern?', 'Failure must keep the exact question');
      if (mode === 'model') {
        assert(prepareCount === 0 && host.querySelector('a[href="#/settings/agents/models"]') !== null, 'Model setup must precede preparation and link to settings');
        readyModel = true;
        flushSync(() => root.render(null));
        mount();
        await until(() => host.querySelector('[aria-label="Private question to the agent"]') !== null
          && !host.textContent?.includes('Loading PR context…'), 'Returning from settings must reopen the draft');
        assert(field().value === 'Does their explanation address my concern?', 'Navigation to model setup must preserve the draft');
      }
      await sendWhenReady();
    }
    await until(() => release !== null, `The first question must prepare a working copy (${mode})`);
    assert(host.textContent?.includes('Preparing PR context…'), 'Preparation must show progress in the private composer');
    assert(asked.length === 0 && reviewCount === 0, 'Preparation must not start a review or send before context is ready');
    if (mode === 'switch') {
      mount(number + 1);
      await until(() => host.textContent?.includes('Please check the next PR.') === true, 'The second PR must open while the first prepares');
    }
    const finish = release as (() => void) | null;
    assert(finish !== null, 'Preparation resolver must exist');
    finish();
    await until(() => asked.length === 1, 'Prepared context must receive the first question exactly once');
    assert(asked[0].key === 'issue_comment:8101' && asked[0].question === 'Does their explanation address my concern?', 'The original comment must receive the question');
    if (mode === 'switch') {
      assert(!host.textContent?.includes('The exception is handled by the caller.'), 'A late answer must not enter the next PR');
      assert(host.textContent?.includes('Please check the next PR.'), 'Late preparation must not change the selected PR');
      return 'Late preparation remains bound to its original PR';
    }
    await until(() => host.textContent?.includes('The exception is handled by the caller.') === true, 'The first answer must appear inline');
    flushSync(() => root.render(null));
    mount();
    await until(() => host.textContent?.includes('The exception is handled by the caller.') === true, 'Saved discussion must reopen after navigation');
    type('Which caller?'); await settle(); await sendWhenReady();
    await until(() => asked.length === 2, 'Follow-up must reuse the prepared discussion');
    assert(Number(prepareCount) === (mode === 'failure' ? 2 : 1) && reviewCount === 0, 'Follow-ups must reuse context without starting a review');
    assert(saved[0].messages.length === 4, 'The discussion must retain both exchanges');
    return `Private comment ${mode} flow prepares once, keeps drafts and reuses its discussion`;
  }
  finally {
    dispose(); window.bridge = original;
    setCached(cacheKey, undefined);
  }
}
