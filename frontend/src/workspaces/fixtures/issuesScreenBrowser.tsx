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

import '../../css/tokens.css';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import type { Bridge, IssueStandingDto, IssueStatusDto, RepositoryIssueSnapshotDto, RepositoryMetadataDto, WorkspaceIssueDetailDto, WorkspaceIssueTimelineEventDto } from '../../types';
import type { WorkItemDecision, WorkItemDto } from '../../workitems/contracts';
import { lendEpicWorkspace, takeEpicStart } from '../epics';
import { workspaceRoute } from '../model';
import WorkspaceIssuesScreen from '../WorkspaceIssuesScreen';
import { assert, changeInput, settle, until, element, button, headerChoice } from '../../fixtures/harness';
import { handledEntry, issueAttentionItem, loadHandled, saveHandled, visibleAttention } from '../../home/attention';
import { refreshSnoozedItem } from '../../home/useSnoozedAttention';
import { LayerCovered } from '../../Zoom';
import { loadPinned } from '../../home/pinned';
import { errorMessage } from '../../errorMessage';
import { EMPTY_TIMELINE_PAYLOAD } from '../../pulls/model';

type Issue = RepositoryIssueSnapshotDto['issues'][number];


const standingOf = (status: IssueStatusDto): IssueStandingDto => ({ status, choices: [], milestone: null, parent: null, children: [], pullRequests: [] });

/** What the issue screen reads, from these cached issues. */
export function issueReads(issues: () => Issue[], repository = { owner: 'upstream', repo: 'app' }) {
  return {
    fetchWorkspaceIssue: async (_workspace: string, number: number) => issues().find(issue => issue.number === number) ?? null,
    fetchWorkspaceIssues: async (): Promise<RepositoryIssueSnapshotDto> => ({
      repositoryId: 40, repository, issues: issues(), page: 0, pageSize: 50, totalIssues: issues().length, hasMore: false, syncedAt: null,
    }),
    getWorkspaceMetadata: async (): Promise<RepositoryMetadataDto> => ({
      repositoryId: 40, repository, contributors: [], labels: [], topics: [], contributorsSyncedAt: null, labelsTopicsSyncedAt: null,
    }),
    fetchWorkspaceIssueDetail: async (_workspace: string, number: number): Promise<WorkspaceIssueDetailDto> => ({
      repositoryId: 40, issueNumber: number, timeline: [], currentType: null, availableTypes: [], refreshedAt: '2026-09-02T00:00:00Z',
      standing: standingOf(issues().some(issue => issue.number === number) ? { name: 'Open', category: 'open' } : { name: 'Closed', category: 'completed' }),
    }),
    recordRecentTouch: async () => {},
  };
}

async function closeKeepsIssue(): Promise<void> {
  const writes: string[] = [];
  let issues = [7, 8, 9].map((number): Issue => ({
    id: 7000 + number, epicId: `ISSUE:github.com:${7000 + number}`, number, title: `Issue ${number}`, body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: `https://github.com/upstream/app/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
  }));
  const repository = { owner: 'upstream', repo: 'app' };
  const metadata: RepositoryMetadataDto = {
    repositoryId: 40, repository, contributors: [], labels: [], topics: [], contributorsSyncedAt: null, labelsTopicsSyncedAt: null,
  };
  let refreshes = 0;
  const reads = issueReads(() => issues, repository);
  window.bridge = {
    ...reads,
    refreshWorkspaceIssueDetail: async (workspace: string, number: number) => { refreshes++; return reads.fetchWorkspaceIssueDetail(workspace, number); },
    getWorkspaceMetadata: async () => metadata,
    commentWorkspaceIssue: async (_workspace: string, number: number, body: string): Promise<WorkspaceIssueTimelineEventDto> => {
      writes.push(`comment #${number}: ${body}`);
      return { remoteId: 99, event: 'commented', actor: 'alice', timestamp: '2026-09-03T00:00:00Z', body, payload: EMPTY_TIMELINE_PAYLOAD };
    },
    // The backend drops a closed issue from the open list, so a reload no longer contains it.
    closeWorkspaceIssue: async (_workspace: string, number: number) => {
      writes.push(`close #${number}`);
      issues = issues.filter(issue => issue.number !== number);
    },
  } as unknown as Bridge;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  const composer = () => {
    const found = element<HTMLElementTagNameMap['textarea']>('textarea', host, 'Missing issue composer');
    return found;
  };
  const type = (value: string) => {
    const field = composer();
    changeInput(field, value);
  };
  // The page beside the pane opens another issue by naming it.
  const open = (number: number, synced = 1) => flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app"
    initialIssueNumber={number} synced={synced} />));
  try {
    open(7, 0);
    // The issue loads before its title row draws; a slow runner takes more than one frame.
    await until(() => host.querySelector('.work-head.is-beside h1')?.textContent === 'Issue 7 #7' && host.querySelector('.issue-overview h1') === null,
      'In a page\'s pane the issue\'s title is in its header');
    assert(host.querySelector('[aria-label="Close issue details"]') === null && button('Open on its own page', host) !== null, 'The pane has nothing to close, and leads to the issue\'s own page');
    open(7); await settle();
    assert(refreshes === 1, `The page's Sync rereads the open issue from its provider: ${refreshes}`);
    assert(host.querySelector('.attention-visit-status') === null && loadHandled()['issue:workspace-1:upstream/app#7'] === undefined,
      'Viewing an issue retains its notification without a visit label while its detail stays open');
    type('Fixed in #30786'); await settle();
    const close = host.querySelector<HTMLButtonElement>('.pr-composer__close');
    assert(close?.textContent === 'Close with comment', 'A typed draft turns Close into Close with comment');
    close.click(); await settle();
    assert(writes.join() === 'comment #7: Fixed in #30786,close #7', 'Closing with a draft posts it before closing');
    assert(host.querySelector('.issues-detail h1')?.textContent?.trim() === 'Issue 7 #7' && host.querySelector('.status-menu__button')?.textContent === 'Closed',
      'The closed issue stays open and shows its new state');
    assert(composer().value === '' && host.querySelector('.pr-composer__close') === null, 'The posted draft clears and a closed issue offers no close');
    assert(host.querySelector('.attention-visit-status') === null,
      'Completed issue actions do not add a visit label to the toolbar');
    open(8); await settle();
    assert(loadHandled()['issue:workspace-1:upstream/app#7']?.label === 'Updated state · Posted 1 comment', 'Leaving the issue acknowledges the completed visit');
    type('Draft for #8'); await settle();
    open(9); await settle();
    assert(composer().value === '', 'A draft never follows the reader to another issue');
    assert(loadHandled()['issue:workspace-1:upstream/app#8']?.label === 'Viewed', 'Unsent draft text does not count as a posted comment');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

async function commentsUsePostResponse(): Promise<void> {
  const issues = [7, 8].map((number): Issue => ({
    id: 7000 + number, epicId: `ISSUE:github.com:${7000 + number}`, number, title: `Issue ${number}`, body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: `https://github.com/upstream/app/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
  }));
  const created: WorkspaceIssueTimelineEventDto = {
    remoteId: 99, event: 'commented', actor: 'alice', timestamp: '2026-09-03T00:00:00Z', body: 'A confirmed comment', payload: EMPTY_TIMELINE_PAYLOAD,
  };
  const detail = (number: number, timeline: WorkspaceIssueTimelineEventDto[] = []): WorkspaceIssueDetailDto => ({
    repositoryId: 40, issueNumber: number, timeline, currentType: null, availableTypes: [], refreshedAt: '2026-09-02T00:00:00Z', standing: standingOf({ name: 'Open', category: 'open' }),
  });
  let post = Promise.withResolvers<WorkspaceIssueTimelineEventDto>();
  let refresh = Promise.withResolvers<WorkspaceIssueDetailDto>();
  const reconciliation = Promise.withResolvers<WorkspaceIssueDetailDto>();
  let reconcile = false;
  const writes: string[] = [];
  let reads = 0;
  let refreshes = 0;
  const cachedReads = issueReads(() => issues);
  window.bridge = {
    ...cachedReads,
    fetchWorkspaceIssues: async () => ({ ...await cachedReads.fetchWorkspaceIssues(), syncedAt: new Date().toISOString() }),
    fetchWorkspaceIssueDetail: async (_workspace: string, number: number) => {
      reads++;
      return reconcile && number === 7 ? reconciliation.promise : detail(number);
    },
    refreshWorkspaceIssueDetail: () => { refreshes++; return refresh.promise; },
    commentWorkspaceIssue: (_workspace: string, number: number, body: string) => { writes.push(`${number}: ${body}`); return post.promise; },
  } as unknown as Bridge;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  const composer = () => element<HTMLTextAreaElement>('.pr-composer textarea', host);
  const comments = () => [...host.querySelectorAll('.issue-comment .markdown-body')].map(comment => comment.textContent);
  const submit = async (body: string) => {
    changeInput(composer(), body); await settle();
    button('Comment', host).click(); await settle();
  };
  // The zoom keeps its own Refresh; in a page's pane the page's Sync rereads instead.
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={7} onClose={() => {}} />));
    await settle();
    await submit(created.body ?? '');
    assert(button('Posting…', host).disabled && composer().disabled && comments().length === 0,
      'Posting waits for server acknowledgement without showing an unconfirmed comment');
    post.reject(new Error('The comment was rejected.')); await settle();
    assert(composer().value === created.body && !composer().disabled && host.querySelector('.pr-composer [role="alert"]')?.textContent === 'The comment was rejected.',
      'A failed post preserves the draft and permits retry');

    post = Promise.withResolvers<WorkspaceIssueTimelineEventDto>();
    button('Comment', host).click(); await settle();
    (await headerChoice('Refresh', host)).click(); await settle();
    refresh.resolve(detail(7, [created])); await settle();
    assert(comments().join() === created.body && button('Posting…', host).disabled,
      'A concurrent refresh may see the comment before its POST finishes');
    refresh = Promise.withResolvers<WorkspaceIssueDetailDto>();
    (await headerChoice('Refresh', host)).click(); await settle();
    const readsBeforePost = reads;
    const refreshesBeforePost = refreshes;
    reconcile = true;
    post.resolve(created); await settle();
    assert(composer().value === '' && !composer().disabled && comments().join() === created.body,
      'The POST response clears the draft and displays the confirmed comment exactly once while reconciliation remains pending');
    assert(reads === readsBeforePost + 1 && refreshes === refreshesBeforePost && (await headerChoice('Refresh', host)).disabled,
      'The stored detail reload runs in the background without delaying the composer or starting another remote refresh');
    refresh.resolve(detail(7)); await settle();
    assert(comments().join() === created.body, 'An older in-flight refresh cannot erase the confirmed comment');
    reconcile = false;
    reconciliation.resolve({ ...detail(7, [{ ...created, remoteId: 98, body: 'Earlier discussion' }, created]), currentType: 'Bug', availableTypes: ['Bug'] });
    await settle();
    assert(comments().join('|') === 'Earlier discussion|A confirmed comment' && !(await headerChoice('Refresh', host)).disabled
      && [...host.querySelectorAll('.issue-chip')].some(chip => chip.textContent === 'Bug'),
    'The background reload restores complete history and metadata without duplicating the confirmed comment');

    post = Promise.withResolvers<WorkspaceIssueTimelineEventDto>();
    await submit('Reply belongs to issue 7');
    // A second issue opens while the first comment is still posting.
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={8} onClose={() => {}} />)); await settle();
    changeInput(composer(), 'Draft for issue 8'); await settle();
    const readsAfterNavigation = reads;
    post.resolve({ ...created, remoteId: 100, body: 'Reply belongs to issue 7' }); await settle();
    assert(host.querySelector('.issues-detail h1')?.textContent?.trim() === 'Issue 8 #8'
      && composer().value === 'Draft for issue 8' && comments().length === 0 && reads === readsAfterNavigation,
    'A late POST response neither changes the selected issue nor its timeline and draft');
    assert(writes.join('|') === '7: A confirmed comment|7: A confirmed comment|7: Reply belongs to issue 7',
      'The composer sends only explicit submissions and retries');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

async function commandOnlyCommentReloadsDetail(): Promise<void> {
  const issue: Issue = {
    id: 7007, epicId: 'ISSUE:github.com:7007', number: 7, title: 'Issue 7', body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: 'https://github.com/upstream/app/issues/7', labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
  };
  let reads = 0;
  let posted = false;
  window.bridge = {
    ...issueReads(() => [issue]),
    fetchWorkspaceIssueDetail: async (): Promise<WorkspaceIssueDetailDto> => {
      reads++;
      return { repositoryId: 40, issueNumber: 7, currentType: null, availableTypes: [], refreshedAt: '2026-09-02T00:00:00Z', standing: standingOf({ name: 'Open', category: 'open' }),
        timeline: posted ? [{ remoteId: 100, event: 'system', actor: 'alice', timestamp: null, body: 'Command applied', payload: EMPTY_TIMELINE_PAYLOAD }] : [] };
    },
    commentWorkspaceIssue: async (): Promise<WorkspaceIssueTimelineEventDto> => {
      posted = true;
      return { remoteId: null, event: 'system_note', actor: null, timestamp: null, body: null, payload: EMPTY_TIMELINE_PAYLOAD };
    },
  } as unknown as Bridge;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={7} onClose={() => {}} />));
    await settle();
    const readsBeforePost = reads;
    changeInput(element<HTMLTextAreaElement>('.pr-composer textarea', host), '/label correctness'); await settle();
    button('Comment', host).click(); await settle();
    assert(reads === readsBeforePost + 1 && host.querySelector('.pr-timeline')?.textContent?.includes('Command applied')
      && element<HTMLTextAreaElement>('.pr-composer textarea', host).value === '',
    'A provider command without a comment ID reloads detail to display its resulting state');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

async function zoomsOneIssue(): Promise<void> {
  const issues = [7, 8].map((number): Issue => ({
    id: 7000 + number, epicId: `ISSUE:github.com:${7000 + number}`, number, title: `Issue ${number}`, body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: `https://github.com/upstream/app/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
  }));
  window.bridge = {
    ...issueReads(() => issues),
  } as unknown as Bridge;
  let closed = 0;
  const baseHost = document.createElement('div'); document.body.append(baseHost);
  const baseRoot = createRoot(baseHost);
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  try {
    flushSync(() => baseRoot.render(<LayerCovered.Provider value={true}><WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={8} /></LayerCovered.Provider>));
    await settle();
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app"
      initialIssueNumber={8} onClose={() => { closed += 1; root.unmount(); }} />));
    await settle();
    assert(host.querySelector('.pulls-list') === null, 'The zoom layer shows one issue, never the list');
    const card = host.querySelector<HTMLElement>('.issues-detail.zoom-card');
    assert(card?.querySelector('h1')?.textContent?.trim() === 'Issue 8 #8',
      'The zoom layer shows the issue it was opened on, not the first row of the list');
    const box = card.getBoundingClientRect();
    assert(box.top > 0 && box.left > 0 && box.bottom < window.innerHeight && box.height > 200,
      `The card leaves the page visible around it, not ${JSON.stringify(box.toJSON())}`);
    const body = card.querySelector<HTMLElement>('.pull-detail__body');
    assert(body !== null && body.getBoundingClientRect().bottom <= Math.ceil(box.bottom),
      'The issue body scrolls inside the card instead of running past it');
    (await headerChoice('Pin to the work list', card)).click(); await settle();
    assert(loadPinned().some(item => item.key === 'upstream/app#8' && item.target.kind === 'issue' && item.target.workspaceId === 'workspace-1'),
      'The issue pin keeps its workspace route');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await settle();
    assert(closed === 1, 'Escape leaves the zoom layer');
    assert(baseHost.querySelector('.issues-detail') !== null && loadHandled()['issue:workspace-1:upstream/app#8']?.label === 'Viewed',
      'Leaving zoom handles the issue while the original detail stays mounted');
  }
  finally { flushSync(() => { root.unmount(); baseRoot.unmount(); }); host.remove(); baseHost.remove(); }
}

async function zoomReadsOnlyItsIssue(): Promise<void> {
  const issue = (number: number): Issue => ({
    id: 7000 + number, epicId: `ISSUE:github.com:${7000 + number}`, number, title: `Issue ${number}`, body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: `https://github.com/upstream/app/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z',
  });
  // The zoomed issue is past the stored first page, so it is read on its own.
  const read = Promise.withResolvers<Issue>();
  let stored = [issue(7)];
  let syncs = 0;
  window.bridge = {
    ...issueReads(() => stored),
    fetchWorkspaceIssue: () => read.promise,
    refreshWorkspaceIssues: async () => { syncs++; throw new Error('No full sync'); },
  } as unknown as Bridge;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={90} onClose={() => {}} />));
    await settle();
    // The stored page is reread while the issue is still on its way.
    stored = [issue(7), issue(8)];
    document.dispatchEvent(new Event('visibilitychange')); await settle();
    read.resolve(issue(90)); await settle(); await settle();
    const title = host.querySelector('.issues-detail h1')?.textContent?.trim();
    assert(title === 'Issue 90 #90', `The zoom keeps the issue it read while the stored page changed: ${title ?? host.textContent}`);
    assert(syncs === 0, 'The zoom never syncs every open issue, even from a never-synced store');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

/** The status button changes the issue on its server, which may close it or open it again; a duplicate first names what it repeats. */
async function changesStatus(): Promise<void> {
  const issue: Issue = {
    id: 7007, epicId: 'ISSUE:github.com:7007', number: 7, title: 'Issue 7', body: 'Details', author: 'alice', authorAvatarUrl: '',
    htmlUrl: 'https://github.com/upstream/app/issues/7', labels: ['bug'], assignees: ['bob'], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z', status: 'Todo',
  };
  const choices = [['Todo', 'planned'], ['In review', 'started'], ['Done', 'completed'], ['Duplicate', 'duplicate']].map(([name, category]) => ({ name, category }));
  let status = choices[0];
  let refuse = false;
  const writes: string[] = [];
  const detail = async (): Promise<WorkspaceIssueDetailDto> => ({ repositoryId: 40, issueNumber: 7, timeline: [], currentType: null, availableTypes: [], refreshedAt: '2026-09-02T00:00:00Z',
    standing: { status, choices, milestone: null, parent: null, children: [], pullRequests: [{ repository: 'upstream/app', number: 12, title: 'The fix', url: 'https://github.com/upstream/app/pull/12', state: 'open' }] } });
  window.bridge = {
    ...issueReads(() => [issue]),
    fetchWorkspaceIssueDetail: detail, refreshWorkspaceIssueDetail: detail,
    updateWorkspaceIssueStatus: async (_workspace: string, number: number, name: string, duplicateOf: number | null) => {
      if (refuse) throw new Error('You cannot set this status');
      writes.push(`${number}: ${name}${duplicateOf === null ? '' : ` of ${duplicateOf}`}`);
      status = choices.find(choice => choice.name === name) ?? status;
      return (await detail()).standing;
    },
  } as unknown as Bridge;
  const host = document.createElement('div'); host.style.cssText = 'position:relative;width:1300px;height:800px;display:grid'; document.body.append(host);
  const root = createRoot(host);
  const shown = () => host.querySelector('.status-menu__button')?.textContent;
  const pick = async (name: string) => {
    button('Status: ' + shown(), host).click(); await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.status-menu__list button')].find(item => item.textContent === name)?.click(); await settle();
  };
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={7} />));
    await until(() => shown() === 'Todo' && host.querySelector('.pull-details') !== null, 'An issue opens on its own step, with its details beside it');
    button('Hide details', host).click(); await settle();
    assert(/bob\|bug\|.*#12$/.test([...host.querySelectorAll('.issue-chip')].map(chip => chip.textContent).join('|')), 'Put away, the details leave one line under the title');
    button('Show details', host).click(); await settle();
    assert(host.querySelector('.issue-chip') === null && host.querySelector('.pull-details') !== null, 'They come back with the same button');
    await pick('In review');
    assert(writes.join() === '7: In review' && shown() === 'In review' && host.querySelector('.pr-composer__close') !== null, `A step moves the open issue: ${writes.join()}`);
    await pick('Duplicate');
    assert(writes.length === 1, 'A duplicate waits for the issue it repeats');
    changeInput(element<HTMLInputElement>('.status-menu input', host), '#41'); await settle();
    element<HTMLButtonElement>('.status-menu [role="option"]', host).click(); await settle();
    assert(writes.at(-1) === '7: Duplicate of 41' && shown() === 'Duplicate' && host.querySelector('.pr-composer__close') === null, `A duplicate closes the issue and names the other: ${writes.join()}`);
    await pick('Todo');
    assert(shown() === 'Todo' && host.querySelector('.pr-composer__close') !== null, 'An open step opens it again');
    refuse = true;
    await pick('Done');
    assert(shown() === 'Todo' && host.querySelector('[role="alert"]')?.textContent?.includes('You cannot set this status') === true, 'A refusal says why and keeps the step');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}

async function epicTabs(): Promise<void> {
  const issues = [24, 25].map((number): Issue => ({
    id: 7000 + number, epicId: `ISSUE:github.com:${7000 + number}`, number, title: number === 24 ? 'Migrate every connector to MemoryContext' : 'Not an Epic', body: 'Follows #23', author: 'alice',
    authorAvatarUrl: '', htmlUrl: `https://github.com/upstream/app/issues/${number}`, labels: [], assignees: [], commentCount: 0,
    createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z', isEpic: number === 24, developmentTask: null,
  }));
  let received = 0;
  const decisions: number[] = [];
  const work = (id: string, title: string, state: WorkItemDto['state'], links: WorkItemDto['links'] = []): WorkItemDto => ({
    id, workspaceId: 'workspace-1', isEpic: false, contextLinks: [], title, kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY', state, revision: 0, links,
    history: [], createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z', priority: 'NORMAL', blockedBy: [], epicId: 'ISSUE:github.com:7024',
    epicRank: 0 });
  window.bridge = {
    ...issueReads(() => issues),
    listWorkItems: async () => [work('a', 'Port the Hive reader', 'DONE'),
      work('b', 'Port the Delta reader', 'WORKING', [{ kind: 'TASK', key: 'task-9', label: 'Task', title: 'Port Delta', state: 'IDLE', status: 'Idle',
        blocked: false, url: null, activity: null, addedAt: null }]),
      { ...work('c', 'Port the Iceberg reader', 'PLANNED'), revision: received }],
    decideWorkItem: async (_workspace: string, id: string, command: WorkItemDecision): Promise<WorkItemDto> => {
      decisions.push(command.expectedRevision);
      // A receipt lands while the user decides, so the first try names a revision that moved on.
      if (decisions.length === 1) {
        received = 1;
        throw new Error(`Work item changed: ${id}`);
      }
      return { ...work(id, 'Port the Iceberg reader', 'DROPPED'), revision: 2 };
    },
  } as unknown as Bridge;
  // The workspace on screen lends what needs the user; a task of this Epic waits on them.
  lendEpicWorkspace('workspace-1', { needsYou: new Set(['TASK task-9']), epicTitles: new Map(), repository: 'upstream/app' });
  let closed = 0;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  const tabs = (): HTMLButtonElement[] => [...host.querySelectorAll<HTMLButtonElement>('.epic-tabs button')];
  // Read again after each click, so an earlier assertion cannot narrow it.
  const overviewHidden = (): boolean | undefined => host.querySelector<HTMLElement>('.issue-overview')?.closest<HTMLElement>('.pull-columns')?.hidden;
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={24} onClose={() => { closed += 1; }} openOnWork />));
    await settle(); await settle();
    const labels = tabs().map(tab => tab.textContent?.trim()).join('|');
    assert(labels === 'Overview|Work1/3', `The card's tabs name the issue and its work's progress: ${labels}`);
    assert(tabs()[1].getAttribute('aria-pressed') === 'true' && host.querySelector('.epic-view') !== null && overviewHidden() === true,
      'Opened from the drawer, an Epic shows its work, with its issue behind the other tab');
    const waiting = [...host.querySelectorAll<HTMLElement>('.epic-row')].find(row => row.textContent?.includes('Port the Delta reader'));
    assert(waiting?.textContent?.includes('waiting on you') === true, 'The workspace on screen tells the tab what waits on the user');
    tabs()[0].click(); await settle();
    assert(host.querySelector('.epic-view') === null && overviewHidden() === false && tabs()[0].getAttribute('aria-pressed') === 'true',
      'The issue tab shows the issue in the same card');
    tabs()[1].click(); await settle();
    window.location.hash = '';
    element<HTMLButtonElement>('[aria-label="Run Port the Iceberg reader"]', host).click(); await settle();
    const start = takeEpicStart('workspace-1');
    assert(start !== null && 'itemId' in start && start.itemId === 'c' && start.draft === 'Port the Iceberg reader' && start.send === true
      && window.location.hash === workspaceRoute('workspace-1'),
      `Run hands work without a source to its workspace to start at once, opening the workspace when another page is on screen: ${JSON.stringify(start)} ${window.location.hash}`);
    element<HTMLButtonElement>('[aria-label="Drop Port the Iceberg reader"]', host).click(); await settle();
    button('Drop', element('dialog.sh-confirm-dialog')).click();
    await settle(); await settle();
    assert(decisions.join(',') === '0,1' && host.querySelector('.epic-view__error') === null,
      `A decision a receipt made stale goes again at the current revision: ${decisions.join(',')}`);
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })); await settle();
    assert(closed === 1, 'Escape leaves the Epic from either tab');

    // Opened anywhere else, the Epic's issue shows first and its work is one tab away; an issue that is no Epic has no tabs.
    flushSync(() => root.render(<WorkspaceIssuesScreen key="elsewhere" workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={24} onClose={() => {}} />));
    await settle(); await settle();
    assert(tabs().length === 2 && tabs()[0].getAttribute('aria-pressed') === 'true' && host.querySelector('.epic-view') === null && overviewHidden() === false,
      'An Epic opened elsewhere shows its issue first');
    tabs()[1].click(); await settle();
    assert(host.querySelector('.epic-view') !== null, 'Its Work tab is there too');
    flushSync(() => root.render(<WorkspaceIssuesScreen key="plain" workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={25} onClose={() => {}} />));
    await settle(); await settle();
    assert(host.querySelector('.issue-overview') !== null && tabs().length === 0, 'An issue that is no Epic has no tabs');
  }
  finally { lendEpicWorkspace('workspace-1', null); window.location.hash = ''; flushSync(() => root.unmount()); host.remove(); }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const scenarios: [string, () => Promise<void>][] = [
    ['Closing an issue keeps it in view and acknowledges the visit once the reader leaves', closeKeepsIssue],
    ['Issue comments finish on acknowledgement and survive overlapping reads and navigation', commentsUsePostResponse],
    ['A command-only issue comment reloads its resulting state', commandOnlyCommentReloadsDetail],
    ['An issue reference zooms that issue over the page it came from', zoomsOneIssue],
    ['A zoomed issue reads only itself and survives a reread', zoomReadsOnlyItsIssue],
    ['An issue takes the status its server offers, and its details fold to one line', changesStatus],
    ['An Epic switches between its issue and its work in one card', epicTabs],
    ['A closed issue reminder opens the latest read-only preview', closedIssueReminder],
  ];
  const results: { name: string; error?: string }[] = [];
  for (const [name, scenario] of scenarios) {
    try {
      await settle(); saveHandled({});
      await scenario();
      results.push({ name });
    }
    catch (error) { results.push({ name, error: errorMessage(error) }); }
  }
  return results;
}

async function closedIssueReminder(): Promise<void> {
  let preview = { title: 'Closed issue title', body: 'Latest closed issue description', author: 'alice', labels: ['fixed'],
    updatedAt: '2026-09-25T10:00:00Z', state: 'closed', pullRequest: false, htmlUrl: 'https://github.com/upstream/app/issues/99', authorAvatarUrl: '' };
  const repository = { owner: 'upstream', repo: 'app' };
  let previewReads = 0;
  window.bridge = {
    fetchWorkspaceIssues: async (): Promise<RepositoryIssueSnapshotDto> => ({ repositoryId: 40, repository, issues: [], page: 0, pageSize: 50, totalIssues: 0, hasMore: false, syncedAt: null }),
    fetchWorkspaceIssue: async (): Promise<null> => null,
    fetchWorkspaceIssueDetail: async (): Promise<WorkspaceIssueDetailDto> => ({ repositoryId: 40, issueNumber: 99, timeline: [{ remoteId: 5, event: 'commented', actor: 'bob', timestamp: '2026-09-25T10:00:00Z', body: 'Fixed by the new reader', payload: EMPTY_TIMELINE_PAYLOAD }],
      currentType: null, availableTypes: [], refreshedAt: '2026-09-25T10:00:00Z', standing: standingOf({ name: 'Closed', category: 'completed' }) }),
    fetchWorkspaceIssuePreview: async (workspaceId: string, number: number) => {
      assert(workspaceId === 'workspace-1' && number === 99, 'The fallback reads the exact original issue');
      previewReads++; return preview;
    },
    getWorkspaceMetadata: async (): Promise<RepositoryMetadataDto> => ({ repositoryId: 40, repository, contributors: [], labels: [], topics: [], contributorsSyncedAt: null, labelsTopicsSyncedAt: null }),
    recordRecentTouch: async () => {},
  } as unknown as Bridge;
  const reminder = issueAttentionItem({ id: 7099, epicId: 'ISSUE:github.com:7099', number: 99, title: 'Original title', body: 'Original body', author: 'alice', authorAvatarUrl: '',
    htmlUrl: 'https://github.com/upstream/app/issues/99', labels: [], assignees: ['bob'], commentCount: 7, createdAt: '2026-09-01T00:00:00Z', updatedAt: '2026-09-02T00:00:00Z' },
  'upstream/app', 'workspace-1');
  saveHandled({ [reminder.key]: handledEntry(reminder, 'snooze', Date.now() - 1000, '1 hour') });
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  try {
    flushSync(() => root.render(<WorkspaceIssuesScreen workspaceId="workspace-1" repository="upstream/app" initialIssueNumber={99}
      onClose={() => root.unmount()} />));
    await settle();
    assert(host.querySelector('.issues-detail h1')?.textContent?.trim() === `${preview.title} #99` && host.textContent?.includes(preview.body),
      'The closed issue displays the latest title and description');
    assert(host.querySelector('span.status-menu__button.is-merged')?.textContent === 'Closed' && host.textContent?.includes('fixed') && host.textContent.includes('Fixed by the new reader'),
      'The preview preserves the latest source state, labels and conversation');
    assert(host.querySelector('.pr-composer, [aria-label="Issue type"]') === null && ![...host.querySelectorAll('button')].some(item => /Start (task|development)/.test(item.textContent ?? ''))
      && host.querySelector('[aria-label="Add labels"], [aria-label="Add assignees"]') === null,
      'The read-only preview offers no source mutations or development');
    assert(await headerChoice('Pin to the work list', host) !== null && host.querySelector('.attention-visit-status') === null,
      'Closed issue previews retain pinning without a visit label');
    preview = { ...preview, title: 'Updated closed issue', body: 'Description changed after closure', updatedAt: '2026-09-26T10:00:00Z' };
    (await headerChoice('Refresh', host)).click(); await settle();
    assert(previewReads === 2 && host.textContent?.includes(preview.body), 'Manual refresh updates the closed issue preview');
    host.querySelector<HTMLButtonElement>('[aria-label="Close issue details"]')?.click(); await settle();
    assert(loadHandled()['issue:workspace-1:upstream/app#99']?.label === 'Viewed' && loadHandled()['issue:workspace-1:upstream/app#99']?.seenUpdatedAt === preview.updatedAt,
      'Closing acknowledges the exact latest preview that was read');
    const latestReminder = await refreshSnoozedItem(reminder, window.bridge);
    assert(visibleAttention([latestReminder], loadHandled(), Date.now()).length === 0,
      'The handled closed preview matches the retained reminder, including its source state and comment count');
  }
  finally { flushSync(() => root.unmount()); host.remove(); }
}
