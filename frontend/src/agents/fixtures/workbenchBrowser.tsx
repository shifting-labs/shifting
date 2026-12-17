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
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { renderToStaticMarkup } from 'react-dom/server';
import { prepareAgentInput } from '../preparedInput';
import { installDesktopFixture } from '../../ide/fixtures/desktop';
import AgentTaskScreen from '../AgentTaskScreen';
import { AgentTaskBody } from '../AgentTaskBody';
import { NO_PULL_REQUEST_DETAIL } from '../TaskPullRequestPanel';
import { StartingAgentTask } from '../AgentTasksView';
import ReviewTaskScreen from '../ReviewTaskScreen';
import { TaskCard } from '../TaskCard';
import CherryPickTaskScreen from '../../commits/CherryPickTaskScreen';
import { LayerCovered, ZoomActions } from '../../Zoom';
import type { BriefSubject } from '../../artifacts/contracts';
import PullsScreen, { PullDetailHeader } from '../../pulls/PullsScreen';
import { reviewDraftFixture, reviewFixture } from '../../pulls/agent-review/fixtures/review';
import { pr, prDetail } from '../../pulls/fixtures/pullRequest';
import { PullRequestWorkspaceProvider } from '../../pulls/PullRequestWorkspace';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { loadHandled } from '../../home/attention';
import WorktreeChanges from '../../pulls/code-tests/WorktreeChanges';
import { initialAgentTaskState } from '../model';
import { createPreviewBridge, previewTask, TASK_BODY_NOOPS } from './previewBridge';
import type { TaskDiscussionDto } from '../discussions/contracts';
import type { AgentTaskDto, Bridge, RelatedPullRequestDto } from '../../types';
import type { CodeHostRef, WorktreeChangesDto, WorktreeChangesRequest } from '../../pulls/code-tests/contracts';
import { assert, button, changeInput, settle, element, until } from '../../fixtures/harness';
import '../../css/base.css';
// The Summary's frame is styled by the review's sheets, which the app loads after the pull request's.
import '../../css/agent-review.css';
import '../../css/review-summary.css';
// The Assistant bar's room in the window's top row, which the app loads with the bar.
import '../../css/assistant.css';

export async function run(keepMounted = false, showChanges = false, zoomChanges = false): Promise<string> {
  const desktop = installDesktopFixture();
  const task: AgentTaskDto = { ...previewTask('workspace-1', 'task-1'), interactive: true, checkoutRemovedAt: null, mutationClaim: null };
  const requests: { host: CodeHostRef; request: WorktreeChangesRequest }[] = [];
  const publishedPr = pr({ id: 7, repo: 'owner/repo', number: 7, title: 'Published implementation', author: 'developer',
    htmlUrl: 'https://github.com/owner/repo/pull/7', updatedAt: '2026-09-26T00:00:00Z',
    draft: true, ciStatus: null, mergeable: null, mergeableState: null,
  });
  const publishedFiles = [{ filename: 'published.txt', status: 'added', additions: 1, deletions: 0, patch: '@@ -0,0 +1 @@\n+Published implementation' }];
  const briefs: BriefSubject[] = [];
  let linkPullRequest = () => {};
  const bridge = {
    findTaskAgentReview: async () => null,
    getBrief: async (_workspaceId, subject) => { briefs.push(subject); return { artifactId: null, writingSince: null, failure: null, pages: [] }; },
    getBriefRules: async () => ({ everywhere: '', repository: '', builtIn: [] }),
    listLocalReviewComments: async () => [],
    getAgentTask: async () => task,
    readWorktreeChanges: async (host, request) => {
      requests.push({ host, request });
      return { scope: request.scope, selectedCommit: request.commit ?? null, sourceFingerprint: 'working-copy', baseSha: 'base123', headSha: 'commit123', baseLabel: 'main', branch: 'feature', truncated: false,
        commits: [{ sha: 'commit123', parentSha: 'base123', message: 'Local implementation', author: 'developer', authoredAt: null }],
        staged: [], unstaged: ['notes.txt'], untracked: [],
        files: [{ filename: 'notes.txt', status: 'modified', additions: 1, deletions: 1, patch: '@@ -1 +1 @@\n-old\n+local' }] };
    },
    listCodeFiles: async () => {
      return { source: 'WORKING_COPY' as const, revision: 'commit123', truncated: false,
        sourceFingerprint: 'working-copy', targetRevision: null, savedExperiment: false,
        files: [{ path: 'notes.txt', changedInPr: true, addedInPr: false, onlyInWorkingCopy: false, uncommitted: true }] };
    },
    readCodeFile: async () => ({ path: 'notes.txt', content: 'local\n', contentHash: 'hash', editable: true,
      readOnlyReason: null, unavailableReason: null, prPatch: null, lineChanges: [] }),
    listCodeRuns: async () => [],
    getRelatedPullRequests: async (): Promise<RelatedPullRequestDto[]> => [{ relation: 'LINKED', direction: null, repo: 'acme/query-engine',
      pullRequest: { number: 48210, title: 'Cover dynamic filter pruning when the probe side is empty in connector tests', state: 'open', draft: false, checks: null, body: null },
      task: null }],
    fetchPullRequestDetailByRef: async () => { throw new Error('Details unavailable'); },
    refreshPullRequestDetailByRef: async () => { throw new Error('Details unavailable'); },
    refreshAllPullRequestDetailByRef: async () => { throw new Error('Refresh unavailable'); },
  } satisfies Pick<Bridge, 'findTaskAgentReview' | 'getBrief' | 'getBriefRules' | 'listLocalReviewComments' | 'getAgentTask' | 'readWorktreeChanges'
    | 'listCodeFiles' | 'readCodeFile' | 'listCodeRuns' | 'getRelatedPullRequests' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'refreshAllPullRequestDetailByRef'>;
  const originalBridge = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1400px;height:850px';
  const Harness = () => {
    const [tab, setTab] = useState<'pr' | 'files' | 'changes' | 'review' | 'code' | 'agents' | 'discussions'>('pr');
    const [linked, setLinked] = useState(false);
    linkPullRequest = () => setLinked(true);
    return <AgentTaskBody {...TASK_BODY_NOOPS} models={[]} state={{ ...initialAgentTaskState(), task, connection: 'open' }}
      panelOpen panelTab={tab} onSelectPanelTab={setTab} repository="owner/repo" pullRequests={linked ? [publishedPr] : []}
      pullRequestChanges={{ files: publishedFiles, commits: [], loading: false, error: null, selectCommit: () => {} }} />;
  };
  const click = (label: string): void => {
    const button = [...host.querySelectorAll<HTMLButtonElement>('button')].find(item => (item.textContent?.trim() === label || item.getAttribute('aria-label') === label) && !item.closest('[hidden]'));
    assert(button !== undefined, `Missing visible button: ${label}`);
    button.click();
  };
  try {
    flushSync(() => root.render(<Harness />));
    await settle();
    const views = element<HTMLElement>('[aria-label="Side panel"]', host);
    const tabs = [...views.querySelectorAll<HTMLButtonElement>('[role="tab"]')];
    assert(tabs.map(tab => tab.textContent).join(',') === 'Pull request,Changes,Summary,Code'
      && views.querySelector('button:not([role="tab"])') === null && !host.textContent?.includes('Developer'),
    'A task uses the same labels as the PR page and keeps actions outside its tabs');
    assert(tabs.filter(tab => tab.tabIndex === 0).length === 1 && tabs[0].tabIndex === 0, 'Only the current view is a Tab stop');
    tabs[0].focus();
    tabs[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true })); await settle();
    assert(document.activeElement === tabs[1] && tabs[1].tabIndex === 0 && tabs[0].getAttribute('tabindex') === '-1',
      'Right arrow moves focus and selection together');
    assert(host.querySelector('[role="tab"][aria-label="Changes"]')?.getAttribute('aria-selected') === 'true', 'Changes is a direct view switch');
    click('Summary'); await settle();
    assert(host.textContent?.includes('Review changes') === true, 'Local tasks must offer a separate reviewer before creating a PR');
    await until(() => briefs.length > 0, 'The Summary reads the brief of the task\'s work');
    assert(briefs.every(subject => subject.taskId === task.id && subject.pull === undefined) && button('Write brief', host) !== null && host.querySelector('.sm-brief') === null,
      'A task without a pull request is briefed as itself, and nothing is written until asked for');
    const summary = host.querySelector('.agt-panel .pull-detail__review');
    const frame = summary?.getBoundingClientRect();
    const panel = host.querySelector('.agt-panel')?.getBoundingClientRect();
    assert(summary !== null && frame !== undefined && panel !== undefined && frame.height > 400 && frame.width >= panel.width - 2
      && getComputedStyle(summary).overflowY === 'hidden', 'The Summary fills the panel and does not scroll, so the brief\'s page can sit in it');
    click('Changes'); await settle();
    const picker = element<HTMLSelectElement>('[aria-label="Change scope or commit"]', host, 'Local Changes must load without PR details');
    assert(host.querySelector('[aria-label="Changes source"]') === null && picker.closest('.tb-subrow') !== null,
      'Local Changes must keep its scope control in the Changes toolbar without a source selector');
    assert(host.querySelectorAll('.pull-changes__toolbar').length === 1, 'Changes must have exactly one toolbar');
    assert((picker.closest('.tb-subrow')?.getBoundingClientRect().height ?? 0) < 60, 'The Changes toolbar stays one row and leaves the panel to the diff');
    assert(host.querySelector('.pull-file-tree') === null, 'A task side panel must start with the changed-file sidebar closed');
    picker.value = 'UNCOMMITTED'; picker.dispatchEvent(new Event('change', { bubbles: true })); await settle();
    assert(requests.at(-1)?.request.scope === 'UNCOMMITTED', 'Uncommitted selection must read the task working copy');
    picker.value = 'commit:commit123'; picker.dispatchEvent(new Event('change', { bubbles: true })); await settle();
    assert(requests.at(-1)?.request.commit === 'commit123', 'Clicking a local commit must read its changed files');
    click('Code'); await settle();
    assert(host.querySelector('.pull-changes__toolbar') === null, 'Hidden Changes must not leave a toolbar in the header');
    const editor = host.querySelector<HTMLElement>('.ct-ide-surface');
    assert(editor !== null && desktop.opens === 1, 'Code must open one native editor without PR or review prerequisites');
    desktop.report({ files: ['notes.txt'], drafts: 0 }); await settle();
    click('Pull request'); await settle();
    assert(host.textContent?.includes('No pull request yet') === true, 'The PR destination must show its actual empty state');
    await until(() => host.querySelector('.rel-nopr .rel-row') !== null, 'The empty PR view lists the pull requests around the task');
    assert(host.querySelector('.agt-panel .tb-panel .tb-pr.is-none')?.textContent === 'No pull request yet' && host.querySelector('.agt-panel .tb-subrow') === null,
      'The bar says the task has no pull request of its own, with no row under it');
    host.querySelector<HTMLElement>('.rel-nopr .rel-row')?.click(); await settle();
    const back = host.querySelector<HTMLButtonElement>('.agt-panel .tb-back');
    assert(back?.textContent === 'This task' && host.querySelector('.rel-switcher')?.textContent?.includes('#48210') === true,
      'A related pull request picked without one of the task\'s own shows in the panel with the way back');
    button('Refresh pull request', host).click();
    await until(() => host.querySelector('.rel-view [role="alert"]')?.textContent?.includes('Refresh unavailable') === true,
      'A task without its own pull request can refresh a related one and see the failure');
    back.click(); await settle();
    assert(host.querySelector('.rel-nopr') !== null && host.querySelector('.agt-panel .tb-back') === null, 'Back returns to the task\'s empty PR view');
    assert(getComputedStyle(editor).display !== 'none' && editor.closest('[hidden]') !== null, 'The code editor must be hidden through its kept ancestor');
    click('Code'); await settle();
    assert(host.querySelector('.ct-ide-surface') === editor && desktop.opens === 1, 'Switching destinations must retain the editor and unsaved draft');
    assert(desktop.opens === 1, 'Switching destinations must not reopen the native editor');
    click('Summary'); await settle();
    assert(host.querySelector('.agt-panel .pull-detail__review') === summary && summary !== null && getComputedStyle(summary).display !== 'none',
      'Summary must remain mounted and become visible again');
    assert(host.querySelector('.ct-ide-surface')?.closest('[hidden]') !== null, 'Returning to Summary must hide the retained editor');
    click('Changes'); await settle();
    assert(host.querySelector<HTMLSelectElement>('[aria-label="Change scope or commit"]')?.value === 'commit:commit123', 'Returning to Changes must retain the selected commit');
    assert(requests.every(item => item.host.kind === 'task' && item.host.taskId === task.id), 'Local exploration must stay on the development worktree');
    const divider = element<HTMLElement>('[aria-label="Resize side panel"]', host, 'Task WorkBench must retain its resizable panel');
    const start = divider.getBoundingClientRect().left;
    divider.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0, clientX: start }));
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: start + 500 }));
    window.dispatchEvent(new MouseEvent('mouseup')); await settle();
    const pane = host.querySelector<HTMLElement>('.agt-panel');
    const metadata = host.querySelector<HTMLDetailsElement>('.wb-changes__details');
    assert(pane !== null && metadata !== null, 'The narrow panel must retain revision metadata');
    metadata.open = true; await settle();
    const bounds = metadata.querySelector('.wb-changes__details-body')?.getBoundingClientRect();
    assert(bounds !== undefined && bounds.width > 100 && bounds.left >= pane.getBoundingClientRect().left
      && bounds.right <= pane.getBoundingClientRect().right, 'Revision details must fit the narrow panel');
    metadata.open = false;
    if (!keepMounted) {
      const localReads = requests.length;
      flushSync(() => linkPullRequest()); await settle();
      assert(host.querySelector('.agt-panel .pull-diff-file')?.textContent?.includes('Published implementation') === true
        && host.querySelector('[aria-label="Change scope or commit"]') === null && requests.length === localReads,
      'A PR arriving while local Changes is open must immediately show only the published diff');
      assert(host.querySelector('[aria-label="Changes source"]') === null, 'Published Changes must not offer a source selector');
      click('Summary'); await settle();
      await until(() => briefs.at(-1)?.pull?.number === 7, 'A task with a pull request asks for that pull request\'s brief');
      assert(briefs.at(-1)?.taskId === task.id && briefs.at(-1)?.pull?.repo === 'owner/repo', 'The brief is still named by the task, so one written before the pull request is found');
      click('Code'); await settle();
      assert(host.querySelector('.ct-ide-surface') === editor && desktop.opens === 1,
        'Linking a PR and navigating its changes must preserve the task working-copy draft');
    }
    if (keepMounted && !showChanges) { click('Code'); await settle(); }
    if (keepMounted && zoomChanges) {
      const ZoomPreview = () => {
        const [toolbar, setToolbar] = useState<HTMLElement | null>(null);
        return <section className="pull-detail is-zoomed zoom-card is-full">
          <PullDetailHeader pr={null} detail={null} tab="changes"
            onChangesToolbar={setToolbar} onTab={() => {}} onRefresh={async () => {}} refreshing={false}
            onReviewSubmitted={() => {}} pendingComments={[]}
            zoom={{ full: true, toggle: () => {}, close: () => {} }} />
          <div className="pull-detail__body pull-detail__changes"><WorktreeChanges host={{ kind: 'task', taskId: task.id, workspaceId: task.workspaceId }}
            toolbarTarget={toolbar} defaultTreeOpen /></div>
        </section>;
      };
      flushSync(() => root.render(<ZoomPreview />)); await settle();
    }
    return 'Local WorkBench preserves commit selection, summary and unsaved code before a PR exists';
  }
  finally {
    if (!keepMounted) { dispose(); desktop.dispose(); Object.assign(window, { bridge: originalBridge }); }
  }
}

export async function taskReviewerSync(): Promise<string> {
  const workspaceId = 'workspace-1';
  const bridge = createPreviewBridge(workspaceId);
  const taskId = bridge.events[0].taskId;
  const row = pr({ repo: 'owner/project', number: 7 });
  const original = window.bridge;
  const getTask = bridge.getAgentTask;
  bridge.getAgentTask = async (id, workspace) => ({ ...await getTask(id, workspace), interactive: true });
  bridge.listAgentTaskPullRequests = async () => [row];
  let detail = prDetail({ repo: row.repo, number: row.number });
  let writes = 0;
  window.bridge = { ...original, ...bridge,
    findTaskAgentReview: async () => null,
    findAgentReview: async () => null,
    findPullRequestTask: async () => null,
    getRelatedPullRequests: async () => [],
    getReviewDraft: async () => reviewDraftFixture({ repo: row.repo, number: row.number }),
    getWorkspaceHostingViewer: async () => null,
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async (_repo, _number, _checksOnly, opened) => opened
      ? { full: true, detail, status: null }
      : { full: false, detail: null, status: { ciStatus: detail.ciStatus, checkRuns: [], mergeable: true, mergeableState: 'clean', unavailableSections: [], viewerCanWrite: true } },
    fetchRepoUsers: async () => [{ login: 'alice', avatarUrl: null, bot: false }],
    fetchRepoTeams: async () => [],
    updatePrReviewer: async (repo, number, login, requested, route) => {
      assert(repo === row.repo && number === row.number && route === workspaceId && requested, 'The larger view edits the same workspace PR');
      writes++;
      detail = { ...detail, reviewers: [{ login, avatarUrl: null, state: 'PENDING' }] };
    },
  };
  const { host, root, dispose } = createFixtureRoot();
  function Task() {
    const [larger, setLarger] = useState(false);
    return <>
      <LayerCovered.Provider value={larger}>
        <PullRequestWorkspaceProvider workspaceId={workspaceId} repository={row.repo}>
          <AgentTaskScreen workspaceId={workspaceId} taskId={taskId} bridge={bridge} onBack={() => {}} onOpenPullRequest={() => setLarger(true)} />
        </PullRequestWorkspaceProvider>
      </LayerCovered.Provider>
      {larger && <PullsScreen initialPr={row} repositoryScope={{ workspaceId, repository: row.repo }} onClose={() => setLarger(false)} />}
    </>;
  }
  try {
    flushSync(() => root.render(<Task />));
    const reviewers = () => host.querySelector('.agt-panel .pr-meta__chip')?.textContent;
    await until(() => reviewers() === 'Reviewers', 'The task initially has no requested reviewers');
    const composer = element<HTMLTextAreaElement>('[aria-label="Message the agent"]', host);
    changeInput(composer, 'Keep this draft');
    button('Open the pull request larger', host).click();
    await until(() => host.querySelector('.is-zoomed .pr-meta__chip') !== null, 'The larger PR opens over the task');
    const overlay = element('.is-zoomed', host);
    button('Add reviewers', overlay).click();
    await until(() => overlay.querySelector('[role="option"][aria-label="alice"]') !== null, 'The reviewer picker loads');
    button('alice', overlay).click(); await settle();
    button('Save changes', overlay).click();
    await until(() => overlay.querySelector('.pr-meta__chip')?.textContent?.includes('alice') === true, 'The larger PR shows the saved reviewer');
    button('Close pull request details', overlay).click();
    await until(() => !overlay.isConnected, 'The larger PR closes back to the mounted task');
    await until(() => reviewers()?.includes('alice') === true, 'Returning to the task must show the reviewer saved in the larger PR');
    assert(writes === 1 && composer.isConnected && composer.value === 'Keep this draft', 'Refreshing the pane must preserve the task draft and never repeat a write');
    return 'Reviewer saved in the larger view reaches the task panel';
  }
  finally { dispose(); window.bridge = original; }
}

export async function relatedPullRequestRoutes(): Promise<string> {
  const task = { ...previewTask('source', 'task-1'), interactive: true };
  const own = pr({ repo: 'owner/project', number: 7 });
  let ownRefreshes = 0;
  const pullRequest = { number: 42, title: 'Fix the parser', state: 'open', draft: false, checks: null, body: null };
  const items: RelatedPullRequestDto[] = [
    { repo: 'upstream/project', relation: 'STARTED_FROM_HERE', direction: 'UPSTREAM', pullRequest,
      task: { workspaceId: 'destination', taskId: 'task-2', title: 'Fix the parser', state: 'FINISHED' } },
    { repo: 'other/project', relation: 'LINKED', direction: null, pullRequest, task: null },
    { repo: 'Owner/Project', relation: 'MENTIONED', direction: null, pullRequest, task: null },
  ];
  const reads: Parameters<Bridge['fetchPullRequestDetailByRef']>[] = [];
  const opens: Parameters<Bridge['refreshPullRequestDetailByRef']>[] = [];
  const refreshes: Parameters<Bridge['refreshAllPullRequestDetailByRef']>[] = [];
  let refreshed: ReturnType<typeof Promise.withResolvers<void>>;
  const viewers: (string | undefined)[] = [];
  const users: Parameters<Bridge['fetchRepoUsers']>[] = [];
  const teams: Parameters<Bridge['fetchRepoTeams']>[] = [];
  const writes: Parameters<Bridge['updatePrReviewer']>[] = [];
  const zooms: ZoomedReference[] = [];
  const listen = (event: Event) => zooms.push((event as CustomEvent<ZoomedReference>).detail);
  window.addEventListener(ZOOM_REFERENCE, listen);
  const originalBridge = window.bridge;
  window.bridge = { ...originalBridge,
    findTaskAgentReview: async () => null,
    getRelatedPullRequests: async () => items,
    getWorkspace: async id => workspaceFixture({ id, monitoredOwner: 'upstream' }),
    getWorkspaceHostingViewer: async id => { viewers.push(id); return null; },
    getUserProfile: async () => { viewers.push(undefined); throw new Error('No desktop profile in this fixture'); },
    fetchPullRequestDetailByRef: async (...args) => { reads.push(args); return prDetail({ repo: args[0], number: args[1] }); },
    refreshPullRequestDetailByRef: async (...args) => {
      opens.push(args);
      return { full: true, status: null, detail: prDetail({ repo: args[0], number: args[1], reviewers: [{ login: 'bob', avatarUrl: null, state: 'PENDING' }] }) };
    },
    refreshAllPullRequestDetailByRef: async (...args) => {
      refreshes.push(args);
      await refreshed.promise;
      return prDetail({ repo: args[0], number: args[1], title: 'Fresh details' });
    },
    fetchRepoUsers: async (...args) => { users.push(args); return [{ login: 'alice', avatarUrl: null, bot: false }]; },
    fetchRepoTeams: async (...args) => { teams.push(args); return []; },
    updatePrReviewer: async (...args) => { writes.push(args); },
  };
  const { host, root, dispose } = createFixtureRoot();
  try {
    flushSync(() => root.render(<PullRequestWorkspaceProvider workspaceId="source" repository="owner/project">
      <AgentTaskBody {...TASK_BODY_NOOPS} models={[]} state={{ ...initialAgentTaskState(), task, connection: 'open' }}
        panelOpen panelTab="pr" repository="owner/project" pullRequests={[own]} onOpenPullRequest={() => {}}
        pullRequestDetail={{ ...NO_PULL_REQUEST_DETAIL, refresh: async () => { ownRefreshes++; } }} />
    </PullRequestWorkspaceProvider>));
    for (const [item, workspaceId] of [[items[0], 'destination'], [items[1], undefined], [items[2], 'source']] as const) {
      await settle();
      element('.rel-switcher', host).click();
      const row = `.rel-popover .rel-row__repo[title="${item.repo}"]`;
      await until(() => host.querySelector(row) !== null, 'The task lists its related pull requests');
      element(row, host).click();
      await until(() => host.querySelector('.pr-meta__chip')?.textContent?.includes('bob') === true, 'A related PR replaces cached reviewers on open');
      const opened = opens.at(-1);
      assert(opened?.[0] === item.repo && opened[1] === pullRequest.number && opened[3] && opened[4] === workspaceId,
        'The linked PR refreshes its reviewers through its own account');
      element<HTMLButtonElement>('.pr-meta__chip', host).click();
      await until(() => host.querySelector('[role="option"][aria-label="alice"]') !== null, 'The reviewer list loads');
      assert(users.at(-1)?.[0] === item.repo && users.at(-1)?.[1] === workspaceId && teams.at(-1)?.[0] === item.repo && teams.at(-1)?.[1] === workspaceId,
        `Reviewers for ${item.repo} must use ${workspaceId ?? 'no workspace'}, got ${users.at(-1)?.[1]} and ${teams.at(-1)?.[1]}`);
      const read = reads.at(-1);
      assert(read?.[0] === item.repo && read[1] === pullRequest.number && read[2] === workspaceId && viewers.at(-1) === workspaceId,
        'The detail, viewer and picker must use the same route');
      button('alice', host).click(); await settle();
      button('Save changes', host).click(); await settle();
      const saved = writes.at(-1);
      assert(saved?.[0] === item.repo && saved[1] === pullRequest.number && saved[2] === 'alice' && saved[3] && saved[4] === workspaceId,
        'The save must go to the displayed pull request and account');
      assert(button('Pull request #42', host).getAttribute('aria-selected') === 'true', 'The selected tab names the displayed pull request');
      const refresh = button('Refresh pull request', host);
      refreshed = Promise.withResolvers<void>();
      refresh.click(); await settle();
      const request = refreshes.at(-1);
      assert(request?.[0] === item.repo && request[1] === pullRequest.number && request[2] === workspaceId && ownRefreshes === 0,
        'Refresh must reload only the displayed pull request through its own account');
      assert(refresh.disabled && refresh.getAttribute('aria-busy') === 'true', 'Refresh shows the linked request in progress');
      refreshed.resolve();
      await until(() => !refresh.disabled && host.querySelector('.rel-view')?.textContent?.includes('Fresh details') === true,
        'The linked view displays the refresh result');
      button('Open the pull request larger', host).click();
      const zoom = zooms.at(-1);
      assert(zoom?.kind === 'pull' && zoom.repo === item.repo && zoom.number === pullRequest.number && zoom.workspaceId === workspaceId, 'Open larger keeps the same route');
      element<HTMLButtonElement>('.tb-back', host).click();
    }
    await settle();
    assert(button('Pull request #7', host).getAttribute('aria-selected') === 'true', 'Back restores the original pull request');
    button('Refresh pull request', host).click();
    assert(ownRefreshes === 1 && refreshes.length === 3, 'Back restores the task refresh action');
    return 'Related pull request reads and writes use the displayed repository';
  }
  finally { dispose(); window.bridge = originalBridge; window.removeEventListener(ZOOM_REFERENCE, listen); }
}

/** The whole task screen, because opening and closing a utility tab is the wrapper's state, not the body's. */
export async function utilityTabs(): Promise<string> {
  const bridge = createPreviewBridge('workspace-1');
  const answer = bridge.events.find(event => event.type === 'assistant_message' && event.payload.phase === 'FINAL');
  assert(answer?.turnId != null, 'The fixture must hold a finished answer');
  const at = '2026-08-20T10:02:00Z';
  const discussion: TaskDiscussionDto = { id: 'd1', taskId: answer.taskId, turnId: answer.turnId, quote: 'authentication regression',
    occurrence: 1, resolved: false, pending: false, providerLane: 'codex', version: 1, createdAt: at, updatedAt: at, comment: null, replyDraft: null, replyDraftError: null,
    messages: [{ id: 'm1', author: 'USER', body: 'Which one?', createdAt: at, error: null },
      { id: 'm2', author: 'AGENT', body: 'The token refresh.', createdAt: at, error: null }] };
  // Only an interactive task has discussions, and its Summary asks the page bridge for a review.
  const getTask = bridge.getAgentTask;
  bridge.getAgentTask = async (taskId, workspaceId) => ({ ...await getTask(taskId, workspaceId), interactive: true });
  const getTurn = bridge.getAgentTurn;
  bridge.getAgentTurn = async turnId => ({ ...await getTurn(turnId), id: turnId });
  bridge.listTaskDiscussions = async () => [discussion];
  const originalBridge = window.bridge;
  Object.defineProperty(window, 'bridge', { configurable: true, value: { ...bridge, findTaskAgentReview: async (): Promise<null> => null,
    readWorktreeChanges: async (): Promise<WorktreeChangesDto> => ({ scope: 'ALL', selectedCommit: null, sourceFingerprint: 'working-copy',
      baseSha: 'base', headSha: 'head', baseLabel: 'main', branch: 'feature', truncated: false,
      commits: [], staged: [], unstaged: [], untracked: [], files: [] }),
  } });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1400px;height:850px';
  const footer = async (): Promise<HTMLButtonElement> => {
    for (let frame = 0; frame < 60; frame++) {
      const row = host.querySelector<HTMLButtonElement>('.agt-disc-row');
      if (row !== null) return row;
      await settle();
    }
    throw new Error('The answer never showed its discussion footer');
  };
  const panel = () => host.querySelector('.agt-panel')?.getAttribute('aria-label');
  const tab = () => host.querySelector('[aria-label="Side panel"] [aria-label="Discussions"]') !== null;
  try {
    flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={answer.taskId} bridge={bridge} onBack={() => {}} />));
    await footer();
    prepareAgentInput(answer.taskId, 'Selected test failure: expected 7, actual 6'); await settle();
    prepareAgentInput(answer.taskId, 'Please investigate this failure.'); await settle();
    assert([...host.querySelectorAll<HTMLTextAreaElement>('textarea')].some(input => input.value ===
      'Selected test failure: expected 7, actual 6\n\nPlease investigate this failure.'),
    'Code tools must append to the existing composer without replacing its draft');
    assert(!bridge.commands.some(command => /startAgentTurn|queueAgentInput|steerAgentTurn/.test(command.name)),
      'Preparing selected evidence must never submit an agent command');
    const attentionKey = `task:${answer.taskId}`;
    assert(host.querySelector('.attention-visit-status') === null, 'An opened task must not show a Viewed label');
    assert(loadHandled()[attentionKey] === undefined, 'The task must stay in attention while its detail remains open');
    host.querySelector<HTMLButtonElement>('[aria-label="Show or hide the side panel"]')?.click(); await settle();
    assert(panel() === 'Changes' && !tab(), 'The panel must default to Changes without showing an unopened Discussions tab');
    (await footer()).click(); await settle();
    assert(panel() === 'Discussions' && tab(), 'A discussion footer must open its tab');
    host.querySelector<HTMLButtonElement>('[aria-label="Side panel"] [aria-label="Changes"]')?.click(); await settle();
    assert(panel() === 'Changes' && tab(), 'An opened tab must stay while another view shows');
    (await footer()).click(); await settle();
    host.querySelector<HTMLButtonElement>('[aria-label="Close Discussions"]')?.click(); await settle();
    assert(panel() === 'Changes' && !tab(), 'Closing the showing tab must remove it and return to the view it covered');
    (await footer()).click(); await settle();
    assert(panel() === 'Discussions' && tab(), 'The footer must reopen a closed tab');
    assert(loadHandled()[attentionKey] === undefined, 'Switching task utility tabs must not consume its notification');
    flushSync(() => root.render(null)); await settle();
    assert(loadHandled()[attentionKey]?.label === 'Viewed', 'Leaving a task detail must acknowledge the displayed revision as Viewed');
    return 'Discussions opens from the conversation and closes back to the covered view';
  }
  finally {
    dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge });
  }
}

/** Developer and Reviewer change the conversation only: the screen a switch opens keeps the panel tab the user was on. */
export async function agentSwitch(published = false, utility = false): Promise<string> {
  const bridge = createPreviewBridge('workspace-1');
  const taskId = bridge.events[0].taskId;
  const review = reviewFixture({ id: 'review-1', workspaceId: 'workspace-1', sourceTaskId: published ? null : taskId });
  const publishedPr = pr({ repo: review.repo, number: review.number });
  if (published) bridge.listAgentTaskPullRequests = async () => [publishedPr];
  const getTask = bridge.getAgentTask;
  bridge.getAgentTask = async (id, workspaceId) => ({ ...await getTask(id, workspaceId), interactive: true });
  const originalBridge = window.bridge;
  Object.defineProperty(window, 'bridge', { configurable: true, value: { ...bridge,
    findTaskAgentReview: async () => published ? null : review,
    findAgentReview: async () => review,
    getReviewDraft: async (): ReturnType<Bridge['getReviewDraft']> => reviewDraftFixture({ repo: publishedPr.repo, number: publishedPr.number }),
    fetchPullRequestDetailByRef: async () => { throw new Error('Details unavailable'); },
    refreshPullRequestDetailByRef: async () => { throw new Error('Details unavailable'); },
    fetchPrDiffFiles: async (): ReturnType<Bridge['fetchPrDiffFiles']> => [],
    fetchPrDiffCommits: async (): ReturnType<Bridge['fetchPrDiffCommits']> => [],
    readWorktreeChanges: async (): Promise<WorktreeChangesDto> => ({ scope: 'ALL', selectedCommit: null, sourceFingerprint: 'working-copy',
      baseSha: 'base', headSha: 'head', baseLabel: 'main', branch: 'feature', truncated: false,
      commits: [], staged: [], unstaged: [], untracked: [], files: [] }),
  } });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1400px;height:850px';
  const link = (name: string) => [...host.querySelectorAll<HTMLButtonElement>('.tb-link')].find(button => button.textContent?.trim().startsWith(name));
  const zooms: unknown[] = [];
  const listen = (event: Event) => zooms.push((event as CustomEvent).detail);
  window.addEventListener(ZOOM_REFERENCE, listen);
  try {
    // The reviewer's bar: Reviewer is the screen you are on, so only Developer is a link, and it opens over the review.
    flushSync(() => root.render(<PullDetailHeader pr={null} detail={null} tab={utility ? null : 'overview'} review={review} developerTask={{ workspaceId: review.workspaceId, taskId }} agent="reviewer" onTab={() => {}}
      onRefresh={async () => {}} onReviewSubmitted={() => {}} refreshing={false} pendingComments={[]} />));
    await settle();
    assert(link('Reviewer') === undefined && link('Developer') !== undefined, 'The review task links Developer and not itself');
    link('Developer')?.click(); await settle();
    assert(JSON.stringify(zooms) === JSON.stringify([{ kind: 'task', workspaceId: 'workspace-1', taskId }]), 'Developer opens the development task over the review');
    flushSync(() => root.render(<AgentTaskScreen key="developer" workspaceId="workspace-1" taskId={taskId} bridge={bridge} onBack={() => {}} onOpenPullRequest={() => {}} />));
    for (let frame = 0; frame < 60 && host.querySelector('[aria-label="Show or hide the side panel"], [aria-label="Hide side panel"]') === null; frame++) await settle();
    host.querySelector<HTMLButtonElement>('[aria-label="Show or hide the side panel"]')?.click(); await settle();
    assert(host.querySelector('[aria-label="Side panel"]') !== null && host.textContent?.includes('Developer') === false,
      'The development task has no Developer switch: it is the screen you are on');
    const opened = host.querySelector('[aria-label="Side panel"] [role="tab"][aria-selected="true"]')?.getAttribute('aria-label') ?? '';
    assert(published ? opened.startsWith('Pull request') : opened === 'Changes', `The development task opens on its pull request, or on Changes without one (${opened})`);
    if (published) {
      const switcher = host.querySelector('.agt-panel .tb-panel .rel-switcher-host');
      assert(switcher?.nextElementSibling?.getAttribute('aria-label') === 'Open the pull request larger', 'Open larger sits beside the PR switcher');
    }
    const reviewer = () => host.querySelector<HTMLButtonElement>('.tb-reviewer');
    for (let frame = 0; frame < 30 && reviewer() === null; frame++) await settle();
    assert(reviewer() !== null, 'Reviewer must stay reachable from the top bar, including PR-only reviews');
    const top = reviewer()?.getBoundingClientRect().top;
    const scroll = host.querySelector<HTMLElement>('.agt-panel__scroll, .pull-detail__body');
    scroll?.scrollTo(0, scroll.scrollHeight); await settle();
    assert(reviewer()?.getBoundingClientRect().top === top, 'The top bar must stay fixed above scrolling content');
    if (published) {
      // Resize the real task panel within a wide window, while the dock stays at the window edge.
      const pane = element<HTMLElement>('.agt-panel', host);
      const shell = document.createElement('div');
      shell.className = 'browser-workspace';
      shell.innerHTML = '<div class="ask-dock"><div class="ask-bar"></div></div>';
      host.before(shell);
      shell.append(host);
      host.style.width = '100vw';
      try {
        for (const [frame, width, field] of [['ws-frame', 422, 300], ['zoom-card', 422, 300], ['zoom-card is-full', 900, 300],
          ['zoom-card is-full', 422, 32], ['zoom-card is-full', 362, 32], ['zoom-card is-full', 304, 32]] as const) {
          host.className = frame;
          pane.style.width = `${width}px`;
          await settle();
          const dock = element<HTMLElement>('.ask-bar', shell);
          assert(parseFloat(getComputedStyle(dock).getPropertyValue('--ask-rest')) === field, `Assistant width in ${frame} at ${width}px`);
          if (!frame.includes('is-full')) continue;
          const panel = pane.getBoundingClientRect();
          const views = [...pane.querySelectorAll('.pull-detail__view')];
          assert(views.length === 4 && new Set(views.map(view => view.getBoundingClientRect().top)).size === 1,
            `All four views share one row at ${width}px`);
          const controls = pane.querySelectorAll<HTMLButtonElement>('.tb-panel button, .pull-detail__views button');
          assert(controls.length >= 8, 'The narrow pane keeps the four views and PR controls');
          for (const control of controls) {
            const rect = control.getBoundingClientRect();
            assert(rect.width > 0 && rect.left >= panel.left && rect.right <= panel.right
              && control.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)),
            `${control.ariaLabel ?? control.title} must receive clicks at ${width}px`);
          }
        }
      }
      finally { shell.before(host); shell.remove(); }
    }
    reviewer()?.click(); await settle();
    assert(JSON.stringify(zooms.at(-1)) === JSON.stringify({ kind: 'review', workspaceId: 'workspace-1', reviewId: review.id }),
      'Reviewer opens the review task over the development task instead of leaving it');
    return 'Developer and Reviewer open over each other';
  }
  finally {
    window.removeEventListener(ZOOM_REFERENCE, listen);
    dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge });
  }
}

export async function unsavedExit(): Promise<string> {
  const desktop = installDesktopFixture();
  const bridge = createPreviewBridge('workspace-1');
  const taskId = bridge.events[0].taskId;
  const getTask = bridge.getAgentTask;
  bridge.getAgentTask = async (id, workspaceId) => ({ ...await getTask(id, workspaceId), interactive: true, checkoutRemovedAt: null, mutationClaim: null });
  const originalBridge = window.bridge;
  Object.defineProperty(window, 'bridge', { configurable: true, value: { ...bridge, findTaskAgentReview: async (): Promise<null> => null,
    readWorktreeChanges: async (): Promise<WorktreeChangesDto> => ({ scope: 'ALL', selectedCommit: null, sourceFingerprint: 'working-copy',
      baseSha: 'base', headSha: 'head', baseLabel: 'main', branch: 'feature', truncated: false,
      commits: [], staged: [], unstaged: [], untracked: [], files: [] }),
  } });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:1400px;height:850px';
  let exits = 0;
  try {
    flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={taskId} bridge={bridge} onBack={() => { exits++; }} />));
    await until(() => host.querySelector('[aria-label="Show or hide the side panel"]') !== null, 'The task loaded');
    button('Show or hide the side panel', host).click(); await settle();
    button('Code', host).click();
    await until(() => host.querySelector('.ct-ide-surface') !== null && desktop.opens > 0, 'The native editor opened');
    assert(desktop.opens === 1, `The native editor opens once (opened ${desktop.opens} times)`);
    const editor = host.querySelector('.ct-ide-surface');
    desktop.report({ files: ['src/main.go', 'README.md'], drafts: 1 }); await settle();
    button('Back to tasks', host).click(); await settle();
    const confirmation = element<HTMLDialogElement>('dialog:modal', host);
    assert([...confirmation.querySelectorAll('li code')].map(item => item.textContent).join(',') === 'src/main.go,README.md'
      && confirmation.textContent?.includes('1 unsent text draft remains') && exits === 0,
    'A blocked exit must name each unsaved file and distinguish text drafts');
    button('Cancel', confirmation).click(); await settle();
    assert(host.querySelector('dialog:modal') === null && host.querySelector('.ct-ide-surface') === editor && exits === 0,
      'Cancelling keeps the same editor and task open');
    desktop.report({ files: [], drafts: 2 }); await settle();
    button('Back to tasks', host).click(); await settle();
    const draftsOnly = element<HTMLDialogElement>('dialog:modal', host);
    assert(draftsOnly.querySelector('li') === null && draftsOnly.textContent?.includes('2 unsent text drafts remain')
      && !draftsOnly.textContent?.includes('files'), 'Text drafts alone must not be described as changed files');
    button('Cancel', draftsOnly).click(); await settle();
    desktop.report({ files: [], drafts: 0 }); await settle();
    button('Back to tasks', host).click(); await settle();
    assert(Number(exits) === 1 && host.querySelector('dialog:modal') === null, 'Reverted or saved edits must allow leaving without confirmation');
    return 'Blocked exits list unsaved files and text drafts; clean editors leave without confirmation';
  }
  finally { dispose(); desktop.dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge }); }
}

export async function taskHeaderLayout(): Promise<string> {
  const originalBridge = window.bridge;
  Object.assign(window, { bridge: {
    getLinkedWorkspaceWork: async () => [], getRelatedWorkspaceRequest: async () => null, getBackportChains: async () => [],
  } });
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width:480px;height:400px';
  const task = { ...previewTask('workspace-1', 'header-task'), mutationClaim: null,
    title: 'Investigate and repair the very long task title without moving the action controls' };
  const layout = (label: string, topbar = false): HTMLElement => {
    const header = element<HTMLElement>('.agt-screen-head', host);
    const group = element<HTMLElement>('.agt-screen-head__actions', header);
    const style = getComputedStyle(header);
    // The task screen's half of the top bar is 44px tall; the other screens keep the compact 40px header.
    assert(style.gap === '4px' && style.paddingRight === (topbar ? '10px' : '8px') && style.minHeight === (topbar ? '44px' : '40px') && getComputedStyle(group).gap === '4px',
      `${label}: task headers must use the same compact layout`);
    assert(header.scrollWidth <= header.clientWidth, `${label}: the header must not overflow`);
    for (const button of header.querySelectorAll<HTMLElement>('.agt-headbtn')) {
      const target = getComputedStyle(button);
      // The top bar's controls match the panel half's 34px buttons; other headers keep the compact 28x26 targets.
      assert(target.width === (topbar ? '34px' : '28px') && target.height === (topbar ? '34px' : '26px'), `${label}: icon controls must keep the same target size`);
    }
    return header;
  };
  try {
    const previews = [
      ['Starting', <StartingAgentTask draft="Fix the header" images={[]} laneId="codex" providers={[]} models={[]} selection={null} />],
      ['Review loading', <ReviewTaskScreen workspaceId="workspace-1" reviewId="review-1" browserOpen={false} onBack={() => {}} />],
      ['Cherry-pick loading', <CherryPickTaskScreen executionId="execution-1" onBack={() => {}} />],
      ['Thumbnail', <TaskCard task={task} events={[]} providers={[]} width={294} now={0} onOpen={() => {}} />],
    ] as const;
    for (const [label, preview] of previews) {
      host.innerHTML = renderToStaticMarkup(preview);
      const header = layout(label);
      if (label === 'Thumbnail') assert(header.querySelector('button, input, [tabindex]') === null, 'A thumbnail header must remain noninteractive');
    }
    host.replaceChildren();
    const renamed: string[] = [];
    const invoked: string[] = [];
    flushSync(() => root.render(<AgentTaskBody {...TASK_BODY_NOOPS} models={[]} state={{ ...initialAgentTaskState(), task, connection: 'open' }}
      onBack={() => invoked.push('back')} onRename={title => renamed.push(title)} onArchive={() => {}}
      headerAction={<ZoomActions full={false} toggle={() => invoked.push('zoom')} close={() => invoked.push('close')} label="task" className="agt-headbtn" />} />));
    await settle();
    for (const width of [480, 800]) {
      host.style.width = `${width}px`;
      await settle();
      const header = layout(`Development at ${width}px`, true);
      const controls = [...element<HTMLElement>('.agt-screen-head__actions', header).children];
      for (let index = 1; index < controls.length; index++) {
        assert(Math.abs(controls[index].getBoundingClientRect().left - controls[index - 1].getBoundingClientRect().right - 4) < 1,
          'Status and fragment-supplied controls must stay together');
      }
      const lastControl = controls.at(-1);
      assert(lastControl !== undefined && Math.abs(header.getBoundingClientRect().right - lastControl.getBoundingClientRect().right - 10) < 1,
        'The final action must stay ten pixels from the pane edge');
    }
    host.style.width = '480px';
    const title = element<HTMLButtonElement>('.tb-title', host);
    flushSync(() => title.click());
    const rename = element<HTMLButtonElement>('.tb-title-host [role="menuitem"]', host);
    const bounds = rename.getBoundingClientRect();
    assert(document.elementFromPoint(bounds.left + bounds.width / 2, bounds.top + bounds.height / 2) === rename,
      'The task title menu stays clickable below the header');
    assert(getComputedStyle(rename).fontWeight === getComputedStyle(document.body).fontWeight, 'Menu items use regular weight under a medium-weight title');
    flushSync(() => title.click());
    flushSync(() => title.dispatchEvent(new MouseEvent('dblclick', { bubbles: true })));
    const input = element<HTMLInputElement>('input[aria-label="Task name"]', host);
    const actions = element<HTMLElement>('.agt-screen-head__actions', host);
    const chip = element<HTMLElement>('.tb-state', host).getBoundingClientRect();
    assert(document.activeElement === input && input.getBoundingClientRect().right <= chip.left && chip.right <= actions.getBoundingClientRect().left - 3,
      'Renaming in a narrow pane must keep focus and leave the state chip and actions in the bar');
    flushSync(() => changeInput(input, 'Tighten the header'));
    flushSync(() => input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })));
    await settle();
    assert(renamed.length === 1 && renamed[0] === 'Tighten the header', 'Enter must still commit a renamed task exactly once');
    for (const label of ['Back to tasks', 'Enter full screen', 'Close task']) {
      const control = element<HTMLButtonElement>(`button[aria-label="${label}"]`, host);
      control.focus();
      assert(document.activeElement === control, `${label}: the shared header must retain keyboard focus`);
      control.click();
    }
    assert(invoked.join(',') === 'back,zoom,close', 'Back and fragment zoom controls must keep their own actions');
    return 'Shared task headers keep compact geometry, editable titles and accessible actions';
  }
  finally { dispose(); Object.assign(window, { bridge: originalBridge }); }
}
