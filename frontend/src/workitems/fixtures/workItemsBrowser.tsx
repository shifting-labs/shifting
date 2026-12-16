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

import { createRoot } from 'react-dom/client';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import { prDetail } from '../../pulls/fixtures/pullRequest';
import { assert, changeInput, settle, until, element } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import type { EpicRecordDto, HostingProviderName, IssueCard, WorkItemDto, UnifiedWorkItem, WorkItemContextLink } from '../contracts';
import type { JiraConnection } from '../../jira/contracts';
import { confirmStart, startItemFixture } from '../../home/fixtures/startItem';
import { EPIC_START, takeEpicStart, type EpicStart } from '../../workspaces/epics';
import { LocalWorkItems } from '../WorkItemsScreen';
import WorkItemsPage from '../WorkItemsPage';
import JiraScreen from '../../jira/JiraScreen';
import { useTaskWorkItem, WorkItemPrompt } from '../../agents/WorkItemPrompt';
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import { GOALS_CHANGED } from '../changes';
import WorkspaceItemLayer from '../../workspaces/WorkspaceItemLayer';
import { issueReads } from '../../workspaces/fixtures/issuesScreenBrowser';
import { workItemRoute } from '../contracts';
import { WindowBar } from '../../AppSidebar';
import '../../css/base.css';
import '../../css/inapp-browser.css';
import '../../css/pulls.css';
import '../../css/reference-card.css';
import '../../css/assistant.css';

const workspace = workspaceFixture({
  id: 'workspace', name: 'Example', selectedOwner: 'example-org', selectedRepo: 'example-repo', monitoredOwner: 'example-org', monitoredRepo: 'example-repo',
  selectedRepositoryId: 1, monitoredRepositoryId: 1, hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, localRepositoryPath: '/managed/example-repo',
});
const now = '2026-10-07T00:00:00Z';
const jiraConnection: JiraConnection = { id: 'work', authType: 'oauth', tokenEmail: null, state: 'connected', account: null,
  sites: [{ id: 'site', name: 'Example', url: 'https://example.atlassian.net' }], authorizationUrl: null, pairingCode: null, error: null, duplicateOf: null };
function local(id: string, title: string, body: string): WorkItemDto {
  return { id, workspaceId: workspace.id, isEpic: false, contextLinks: [], title, acceptanceCriteria: body, kind: 'DEVELOP', completionRule: 'MERGED_DELIVERY', state: 'PLANNED', revision: 0,
    links: [], history: [], createdAt: now, updatedAt: now, priority: 'NORMAL', blockedBy: [] };
}
function projected(work: WorkItemDto): UnifiedWorkItem {
  return { id: work.id, source: 'LOCAL', title: work.title, description: work.acceptanceCriteria, status: 'PLANNED', closed: false, updatedAt: now, reference: null, work };
}
const tabs = () => [...document.querySelectorAll('[role="tab"]')].map(value => value.firstChild?.textContent).join('|');
const selectedTab = () => document.querySelector('[role="tab"][aria-selected="true"]')?.firstChild?.textContent;
const rows = () => [...document.querySelectorAll<HTMLElement>('.wi-rows .issues-row')];
// A repository with no open issues stored, for scenarios about local work.
const noIssues = {
  fetchWorkspaceIssues: async () => ({ repositoryId: 1, repository: { owner: 'example-org', repo: 'example-repo' }, issues: [], page: 0, pageSize: 50, totalIssues: 0,
    hasMore: false, syncedAt: new Date().toISOString() }),
  getWorkspaceMetadata: async () => ({ repositoryId: 1, repository: { owner: 'example-org', repo: 'example-repo' }, contributors: [], labels: [], topics: [],
    contributorsSyncedAt: null, labelsTopicsSyncedAt: null }),
} satisfies Partial<Bridge>;
const tab = (name: string) => { const value = [...document.querySelectorAll<HTMLButtonElement>('[role="tab"]')].find(each => each.firstChild?.textContent === name);
  assert(value !== undefined, `Missing tab ${name}`); value.click(); };
function button(text: string) {
  const value = [...document.querySelectorAll<HTMLButtonElement>('button')].find(value => value.textContent?.trim() === text);
  assert(value != null, `Missing button ${text}`); return value;
}
function type(selector: string, text: string) {
  const input = document.querySelector<HTMLInputElement | HTMLTextAreaElement>(selector);
  assert(input != null, `Missing ${selector} in ${document.querySelector('.wi-detail')?.textContent?.slice(0, 200) ?? 'no detail'}`);
  changeInput(input, text);
}

export async function markdownHistory() {
  const criteria = '### Description\nOriginal scope for `ExampleComponent` and #42.\n\n- Preserve **expected behavior**.\n\n'
    + '```text\n' + 'sample '.repeat(100) + '#42\n```\n\n| Check | Expected |\n| --- | --- |\n| Cleanup | Resources released |';
  const work: WorkItemDto = { ...local('markdown', 'Updated work title', '### Current context\nUpdated scope referencing #42 and unavailable #404.'), history: [
    { operationId: 'created', action: 'CREATED', detail: `Work item accepted: Original work title\nSuccess: ${criteria}\nCompletion: Merged delivery`, at: now },
    { operationId: 'receipt', action: 'RECEIPT', detail: 'Checks failed on #42: **unit-tests**', at: '2026-10-07T01:00:00Z' },
  ], links: [{ kind: 'PULL_REQUEST', key: 'example-org/example-repo#42', label: '#42', title: 'Delivered example fix', addedAt: now, state: 'MERGED', status: 'Merged',
    blocked: false, url: 'https://github.com/example-org/example-repo/pull/42', activity: null }] };
  const pull = prDetail({ repo: 'example-org/example-repo', number: 42, title: 'Fix example behavior', author: 'example-user',
    htmlUrl: 'https://github.com/example-org/example-repo/pull/42', body: '### Verification\nPreserves **example behavior**.' });
  const reads: number[] = [];
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    listUnifiedWorkItems: async () => [projected(work)], listWorkItems: async () => [work], listWorkspaces: async () => [workspace],
    fetchWorkspaceIssue: async () => { throw new Error('Not a cached issue'); },
    fetchGitHubIssuePreview: async (owner, repo, number) => {
      assert(`${owner}/${repo}` === 'example-org/example-repo', 'Bare references use the monitored repository, not the selected fork');
      if (number !== pull.number) throw new Error('Unavailable');
      return { title: pull.title ?? '', body: pull.body ?? '', author: pull.author ?? '', labels: [], updatedAt: now, state: 'open', pullRequest: true, htmlUrl: pull.htmlUrl ?? '', authorAvatarUrl: '' };
    },
    fetchPullRequestDetailByRef: async (repo, number) => {
      assert(repo === pull.repo, 'Pull references retain their repository'); reads.push(number);
      if (number !== pull.number) throw new Error('Unavailable');
      return pull;
    },
    listJiraConnections: async () => [],
    listWorkspaceJiraIssues: async () => ({ issues: [], fetchedAt: null, error: null, nextPageToken: null }),
  } satisfies Partial<Bridge> });
  window.location.hash = workItemRoute(workspace.id, work.id);
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  const root = createRoot(host);
  const zooms: ZoomedReference[] = [];
  const capture = (event: Event) => zooms.push((event as CustomEvent<ZoomedReference>).detail);
  window.addEventListener(ZOOM_REFERENCE, capture);
  try {
    root.render(<LocalWorkItems workspace={{ ...workspace, selectedOwner: 'fork' }} zoomedItemId={work.id} />);
    await until(() => host.querySelectorAll('a[href$="/pull/42"]').length === 3 && reads.includes(404), 'Description and history resolve pull titles');
    const description = element<HTMLElement>('.pr-description > .markdown-body', host);
    const history = element<HTMLElement>('.work-items__history', host);
    const details = [...history.querySelectorAll<HTMLElement>('.work-items__event-detail')];
    assert(details[0]?.textContent?.startsWith('Checks failed on ') === true && details[1]?.textContent?.includes('Original work title') === true,
      'History shows the latest event first and creation last');
    assert(work.history[0].operationId === 'created' && work.history[1].operationId === 'receipt', 'Displaying history does not mutate its saved order');
    assert(description.querySelector('h3')?.textContent === 'Current context', 'The current description renders Markdown');
    assert(history.querySelector('h3')?.textContent === 'Description' && history.textContent?.includes('Original work title') === true
      && !history.textContent?.includes('Updated scope'), 'Creation renders its original Markdown snapshot, not the edited description');
    assert(history.querySelector('li strong')?.textContent === 'expected behavior' && history.querySelector('code')?.textContent === 'ExampleComponent',
      'History renders lists, emphasis and inline code');
    assert(history.querySelector('pre')?.textContent?.includes('#42') === true && history.querySelector('pre a') === null, 'Fenced references stay literal code');
    assert([...host.querySelectorAll('a[href$="/pull/42"]')].every(link => link.textContent === `${pull.title} #42`), 'References display the title and number');
    assert(element<HTMLAnchorElement>('a[href$="/issues/404"]', description).textContent === '#404', 'Unavailable references retain their number');
    assert(reads.filter(number => number === pull.number).length === 1, 'Repeated references share their preview request');
    const pane = element<HTMLElement>('.pull-detail', host); pane.style.width = '360px'; await settle();
    assert(details.every(detail => detail.scrollWidth <= detail.clientWidth + 1) && pane.scrollWidth <= pane.clientWidth + 1,
      'Markdown tables and long code remain inside a narrow detail pane');
    const link = element<HTMLAnchorElement>('a[href$="/pull/42"]', history);
    link.scrollIntoView({ block: 'center' }); await settle();
    link.dispatchEvent(new MouseEvent('mouseover', { bubbles: true }));
    await until(() => document.querySelector('.ref-card__title')?.textContent === pull.title, 'Hover opens the pull request card');
    assert(document.querySelector('.ref-card h3')?.textContent === 'Verification' && document.querySelector('.ref-card strong')?.textContent === 'example behavior',
      'The hover card renders the pull description');
    link.click(); await settle();
    assert(JSON.stringify(zooms) === JSON.stringify([{ kind: 'pull', repo: pull.repo, number: pull.number }]), 'Clicking the reference opens the native pull detail');
    assert(document.querySelector('.ref-card') === null, 'Opening the reference closes the hover card');
    link.blur(); link.focus({ preventScroll: true });
    assert(link.isConnected && document.activeElement === link, 'The keyboard reference remains connected and focusable');
    // The hidden Electron window updates activeElement without dispatching native focus events.
    link.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    await until(() => document.querySelector('.ref-card__title')?.textContent === pull.title, 'Keyboard focus also opens the preview');
    link.blur();
    button('Delivered example fix').click();
    assert(JSON.stringify(zooms.at(-1)) === JSON.stringify({ kind: 'pull', repo: pull.repo, number: pull.number, workspaceId: workspace.id }),
      'The Development pull request opens the native pull detail');
    button('Push to remote…').click();
    await until(() => host.querySelector('.work-items__preview a[href$="/pull/42"]') !== null, 'The publication preview resolves the same references');
    return true;
  }
  finally { window.removeEventListener(ZOOM_REFERENCE, capture); root.unmount(); host.remove(); }
}

export async function contextLinks() {
  const reference = { kind: 'ISSUE' as const, key: 'example-org/example-repo#42', label: '#42', title: 'Published context owner', addedAt: now };
  let work: WorkItemDto = { ...local('owner', reference.title, 'Retained acceptance criteria.'), revision: 4, epicId: 'LOCAL:parent', blockedBy: ['blocker'],
    contextLinks: [{ targetId: 'ISSUE:github.com:50', title: 'Before publication' }, { targetId: 'removed', title: 'Removed reference' }],
    links: [{ ...reference, state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null },
      { kind: 'TASK', key: 'attempt', label: 'Task', title: 'Existing attempt', addedAt: now, state: 'ENDED', status: 'Completed', blocked: false, url: null, activity: null }] };
  const retained = JSON.stringify({ links: work.links, epicId: work.epicId, blockedBy: work.blockedBy });
  const related: UnifiedWorkItem[] = [projected(local('local-reference', 'Local design notes', 'Details.')),
    { id: 'ISSUE:github.com:43', source: 'ISSUE', title: 'GitHub regression request', description: 'Details.', status: 'Open', closed: false, updatedAt: now,
      reference: { ...reference, key: 'other/repository#43', label: '#43', title: 'GitHub regression request' }, work: null },
    { id: 'JIRA:connection:site:7', source: 'JIRA', title: 'Jira compatibility request', description: 'Details.', status: 'In progress', closed: false, updatedAt: now,
      reference: { kind: 'JIRA', key: 'connection:site:7', label: 'SH-7', title: 'Jira compatibility request', addedAt: now }, work: null },
    { ...projected(local('published-reference', 'Published local reference', 'Details.')), source: 'ISSUE', reference: { ...reference, key: 'example-org/example-repo#50', label: '#50' } }];
  const owner = (): UnifiedWorkItem => ({ ...projected(work), source: 'ISSUE', reference });
  const contextCount = () => work.contextLinks.length;
  const requests: string[] = [];
  const catalogReads: boolean[] = [];
  let failRead = true;
  let failWrite = false;
  let importedVisible = false;
  const summaries = (): WorkItemContextLink[] => work.contextLinks.map(link => {
    const target = related.find(item => item.id === (link.targetId === 'ISSUE:github.com:50' ? 'published-reference' : link.targetId));
    return { targetId: link.targetId, id: target?.id ?? link.targetId, source: target?.source ?? 'LOCAL', title: target?.title ?? link.title,
      status: target?.status ?? 'Unavailable', available: target !== undefined,
      reference: target?.reference?.kind === 'ISSUE' || target?.reference?.kind === 'JIRA' ? { ...target.reference, kind: target.reference.kind } : null };
  });
  const mutate = (revision: number, targetId: string, remove: boolean) => {
    assert(revision === work.revision, 'Context changes use the current work revision');
    if (failWrite) { failWrite = false; throw new Error('Work changed; refresh before editing context.'); }
    requests.push(`${remove ? 'unlink' : 'link'} ${targetId}`);
    const title = related.find(item => item.id === targetId)?.title ?? '';
    work = { ...work, revision: work.revision + 1,
      contextLinks: remove ? work.contextLinks.filter(link => link.targetId !== targetId) : [...work.contextLinks, { targetId, title }] };
    return work;
  };
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    listUnifiedWorkItems: async (_workspace, localOnly = false) => {
      catalogReads.push(localOnly);
      return [owner(), ...related.map(item => !importedVisible && item.id === 'published-reference'
        ? { ...item, id: 'ISSUE:github.com:50', work: null } : item)].filter(item => !localOnly || item.work !== null);
    }, listWorkItems: async () => [work],
    listWorkItemContextLinks: async () => { if (failRead) { failRead = false; throw new Error('Context lookup failed'); } return summaries(); },
    linkWorkItemContext: async (_workspace, id, revision, targetId) => { assert(id === 'owner', 'The retained owner receives links'); return mutate(revision, targetId, false); },
    unlinkWorkItemContext: async (_workspace, _id, revision, targetId) => mutate(revision, targetId, true),
  } satisfies Partial<Bridge> });
  window.location.hash = workItemRoute(workspace.id, work.id);
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  const root = createRoot(host);
  const zooms: ZoomedReference[] = [];
  const capture = (event: Event) => zooms.push((event as CustomEvent<ZoomedReference>).detail);
  const openContext = (title: string) => {
    const link = [...document.querySelectorAll<HTMLButtonElement>('.work-items__context-links > .work-items__dev-row .work-items__link')]
      .find(value => value.textContent === title);
    assert(link !== undefined, `Missing context link ${title}`); link.click();
  };
  window.addEventListener(ZOOM_REFERENCE, capture);
  try {
    root.render(<LocalWorkItems workspace={workspace} zoomedItemId={work.id} />);
    await until(() => document.querySelector('.work-items__context-links [role="alert"]') !== null, 'Failed lookup is visible');
    assert(catalogReads.every(localOnly => localOnly), 'Opening local work does not load the remote catalog');
    assert(document.querySelector('[aria-label="Unlink Before publication"]') !== null, 'Saved links can still be removed when lookup fails');
    button('Retry').click();
    await until(() => document.querySelector('.work-items__context-links')?.textContent?.includes('Published local reference') === true, 'Retry resolves current titles');
    assert(document.querySelector('.work-items__context-links')?.textContent?.includes('Unavailable') === true, 'Unavailable targets retain their saved label');
    openContext('Published local reference');
    assert(JSON.stringify(zooms.at(-1)) === JSON.stringify({ kind: 'work', workspaceId: workspace.id, itemId: 'published-reference' }), 'Resolved local context opens its retained detail even before the catalog catches up');
    importedVisible = true;
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id })); await settle(); await settle();
    button('Link work item').click(); await settle();
    assert(catalogReads.includes(false), 'Opening the context picker loads remote work on demand');
    const picker = () => document.querySelector('.work-items__context-picker');
    assert(!picker()?.textContent?.includes(work.title) && !picker()?.textContent?.includes('Published local reference'), 'Picker excludes self and resolved aliases already linked');
    type('[aria-label="Search work to link"]', 'SH-7'); await settle();
    assert(picker()?.querySelectorAll('.work-items__dev-row').length === 1 && picker()?.textContent?.includes('Jira compatibility request') === true, 'Search matches source keys');
    type('[aria-label="Search work to link"]', ''); await settle();
    failWrite = true;
    document.querySelector<HTMLButtonElement>('[aria-label="Link Local design notes"]')?.click();
    await until(() => document.querySelector('.work-items__context-links')?.textContent?.includes('Work changed; refresh') === true, 'Revision errors keep the picker available');
    assert(contextCount() === 2, 'Rejected writes do not add a local phantom link');
    for (const title of ['Local design notes', 'GitHub regression request', 'Jira compatibility request']) {
      document.querySelector<HTMLButtonElement>(`[aria-label="Link ${title}"]`)?.click();
      await until(() => [...document.querySelectorAll('.work-items__context-links > .work-items__dev-row .work-items__link')].some(value => value.textContent === title), `${title} is linked`);
    }
    assert(picker()?.textContent?.includes('No other work items to link.') === true, 'Linked candidates leave the picker');
    button('Done linking').click(); await settle();
    openContext('Local design notes'); openContext('GitHub regression request'); openContext('Jira compatibility request');
    assert(JSON.stringify(zooms.slice(-3)) === JSON.stringify([
      { kind: 'work', workspaceId: workspace.id, itemId: 'local-reference' },
      { kind: 'issue', workspaceId: workspace.id, repo: 'other/repository', number: 43 },
      { kind: 'jira', connectionId: 'connection', cloudId: 'site', issueId: '7' },
    ]), `Each source opens the correct native detail: ${JSON.stringify(zooms.slice(-3))}`);
    document.querySelector<HTMLButtonElement>('[aria-label="Unlink Published local reference"]')?.click();
    await until(() => !document.querySelector('[aria-label="Unlink Published local reference"]'), 'Unlink removes the saved alias');
    document.querySelector<HTMLButtonElement>('[aria-label="Unlink Removed reference"]')?.click();
    await until(() => !document.querySelector('[aria-label="Unlink Removed reference"]'), 'Unavailable context can be removed');
    assert(requests.includes('unlink ISSUE:github.com:50') && requests.includes('unlink removed'), 'Unlink uses saved keys, even after target publication or removal');
    assert(JSON.stringify({ links: work.links, epicId: work.epicId, blockedBy: work.blockedBy }) === retained, 'Context changes preserve source/attempt ownership, Epic membership and blockers');
    assert(contextCount() === 3 && related.length === 4, 'Unlink leaves the target work items intact');
    return true;
  }
  finally { window.removeEventListener(ZOOM_REFERENCE, capture); root.unmount(); host.remove(); }
}

export async function run() {
  window.location.hash = '#/workspaces/workspace/issues';
  let publications = 0;
  const publicationCount = () => publications;
  const issueReads: string[] = [];
  let syncs = 0;
  const stored = () => ({ repositoryId: 1, repository: { owner: 'example-org', repo: 'example-repo' }, page: 0, pageSize: 50, totalIssues: 1, hasMore: false, syncedAt: now,
    issues: [{ id: 4400, epicId: 'ISSUE:github.com:4400', number: 44, title: 'Retry a stalled sync', body: '', author: 'alice', authorAvatarUrl: '',
      htmlUrl: 'https://github.com/example-org/example-repo/issues/44', labels: ['bug'], assignees: [], commentCount: 2, createdAt: now, updatedAt: now }] });
  const seed = projected(local('seed', 'Improve work item context', '## Outcome\nAgents retain the request, acceptance criteria and prior attempts.\n\n- Preserve local privacy\n- Keep one identity after publication'));
  let items: UnifiedWorkItem[] = [seed,
    { id: 'github', source: 'ISSUE', title: 'Handle interrupted agent sessions', description: 'An existing GitHub request.', status: 'Open', closed: false, updatedAt: now,
      reference: { kind: 'ISSUE', key: 'example-org/example-repo#42', label: '#42', title: 'Handle interrupted agent sessions', addedAt: now }, work: null },
    { id: 'jira', source: 'JIRA', title: 'Add repository onboarding guidance', description: 'An existing Jira request.', status: 'In progress', closed: false, updatedAt: now,
      reference: { kind: 'JIRA', key: 'connection:site:7', label: 'SH-7', title: 'Add repository onboarding guidance', addedAt: now }, work: null }];
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    ...startItemFixture(workspace.id),
    listUnifiedWorkItems: async (_workspace, localOnly = false) => localOnly ? items.filter(value => value.work !== null) : items,
    listWorkItems: async () => [],
    fetchWorkspaceIssues: async (_workspace, page, _size, filter) => { issueReads.push(`${page}:${filter?.q ?? ''}`); return stored(); },
    refreshWorkspaceIssues: async () => { syncs++; return stored(); },
    getWorkspaceMetadata: async () => { throw new Error('Metadata is not synchronized'); },
    listJiraConnections: async () => [jiraConnection],
    createWorkItem: async (_workspace, request) => { const work = local(request.id, request.title, request.acceptanceCriteria); items = [...items, projected(work)]; return work; },
    publishWorkItem: async (_workspace, id, request) => {
      assert(request.source === 'ISSUE' && request.expectedRevision === 0, 'Publication uses the selected destination and preview revision');
      publications++; const item = items.find(value => value.id === id); assert(item?.work != null, 'The local item exists before publication');
      const reference = { kind: 'ISSUE' as const, key: 'example-org/example-repo#43', label: '#43', title: item.title, addedAt: now };
      const work: WorkItemDto = { ...item.work, links: [{ ...reference, state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null }] };
      items = items.map(value => value.id === id ? { ...value, source: 'ISSUE', reference, work } : value);
      return work;
    },
    decideWorkItem: async (_workspace, id, command) => {
      const item = items.find(value => value.id === id); assert(item?.work != null, 'The decided item exists');
      const work: WorkItemDto = { ...item.work, state: command.action === 'DROP' ? 'DROPPED' : 'WORKING', revision: item.work.revision + 1 };
      items = items.map(value => value.id === id ? { ...value, closed: work.state === 'DROPPED', work } : value);
      return work;
    },
    setWorkItemCloseRule: async (_workspace, id, _revision, rule) => {
      closeRules.push(rule?.mode ?? 'OFF'); const item = items.find(value => value.id === id); assert(item?.work != null, 'The ruled item exists'); return item.work;
    },
    draftWork: async (_workspace, destination) => {
      drafts.push(destination);
      await new Promise<void>(resolve => { pending.resolve = resolve; });
      return { message: 'Drafted a local item. Choose Create to make it.', draft: { destination: 'LOCAL', title: 'Timestamp filter fails', description: 'Fix it.', repositories: [] } };
    },
    listWorkspaces: async () => [workspace],
  } satisfies Partial<Bridge> });
  const closeRules: string[] = [];
  const drafts: string[] = [];
  const pending: { resolve?: () => void } = {};
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  createRoot(host).render(<WorkItemsPage workspace={workspace} jira={<JiraScreen workspace={workspace} />} />); await settle(); await settle();
  const state = async (value: string) => { const select = element<HTMLSelectElement>('[aria-label="State"]'); select.value = value; select.dispatchEvent(new Event('change', { bubbles: true })); await settle(); };
  assert(tabs() === 'All|Local|GitHub|Jira', `One row of source tabs: ${tabs()}`);
  assert(selectedTab() === 'All' && rows().length === 2, 'All lists the work and the repository\'s open issues together');
  const filters = [...document.querySelectorAll('.wi-filters select')].map(value => value.getAttribute('aria-label')).join('|');
  assert(filters === 'State|Label|Assignee|Kind|Epic', `One filter bar, with no Repository inside a repository: ${filters}`);
  assert(syncs === 1 && document.querySelector('.wi-head')?.textContent?.includes('Synced') === true, 'An old stored copy syncs once on opening, and the header says when');
  tab('GitHub'); await settle(); await settle();
  assert(selectedTab() === 'GitHub' && rows().length === 1 && rows()[0].textContent?.includes('Retry a stalled sync #44') === true
    && document.querySelector('.issues-search, .pulls-list') === null, 'GitHub lists the issues with the shared card under the page\'s own filter bar');
  type('[aria-label="Search work items"]', '#44'); await settle(); await settle();
  assert(issueReads.at(-1) === '0:#44', `The search goes to the stored issues, not only the loaded rows: ${issueReads.join()}`);
  type('[aria-label="Search work items"]', ''); await settle(); await settle();
  tab('Jira'); await settle(); await settle();
  assert(document.querySelector('.jira-screen .jira-header') !== null && selectedTab() === 'Jira', 'Jira keeps the original screen under its tab');
  button('New').click(); await settle();
  button('Jira ticket').click();
  await until(() => selectedTab() === 'All' && document.querySelector('.wi-form [role="radio"][aria-checked="true"]')?.textContent === 'Jira ticket',
    'New on the Jira tab opens the shared form with Jira selected');
  button('Cancel').click(); await settle();
  assert(document.activeElement === button('New'), 'Cancel returns to the creation menu trigger');
  tab('Jira'); await settle(); await settle();
  button('New').click(); await settle();
  button('Draft with agent').click();
  await until(() => selectedTab() === 'All' && document.activeElement?.getAttribute('aria-label') === 'Describe the work',
    'Drafting from Jira waits until the composer is visible before focusing it');
  button('New').click(); await settle();
  assert(document.activeElement === button('Draft with agent'), 'New starts at the first action');
  document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true, cancelable: true }));
  assert(document.activeElement === button('GitHub issueexample-org/example-repo'), 'The menu supports arrow keys');
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
  assert(document.activeElement === button('New') && document.querySelector('.wi-menu') === null, 'Escape closes the menu and refocuses New');
  window.location.hash = '#/workspaces/workspace/issues/42'; await settle(); await settle();
  assert(selectedTab() === 'GitHub', 'Direct GitHub issue links select GitHub');
  tab('Local'); await settle(); await settle();
  assert(rows().length === 1 && rows()[0].textContent?.includes('Improve work item context') === true, 'Local lists only work kept on this Mac');
  type('[aria-label="Search work items"]', 'no such work'); await settle();
  assert(rows().length === 0 && document.querySelector('.wi-detail') === null, 'Empty results do not ask for an impossible selection');
  button('Clear filters').click(); await settle();
  assert(rows().length === 1 && selectedTab() === 'Local', 'Clear filters restores results in the current source');
  button('New').click(); await settle();
  button('Local work item').click(); await settle();
  host.style.width = '640px'; host.style.height = '616px'; await settle();
  assert(button('Save locally').getBoundingClientRect().bottom <= host.getBoundingClientRect().bottom
    && element('.wi-composer').getBoundingClientRect().top >= button('Save locally').getBoundingClientRect().bottom,
    'In a compact workspace the form actions fit above the draft composer');
  host.style.width = ''; host.style.height = '100vh'; await settle();
  type('.wi-form input[placeholder="What should change?"]', 'Investigate repeated refreshes');
  type('.wi-form textarea', 'Reproduce repeated refreshes. Done when one request is active per workspace.'); await settle();
  button('Save locally').click(); await settle(); await settle(); await settle();
  assert(publicationCount() === 0 && items.length === 4, 'Creation remains local and never calls publication');
  await until(() => document.querySelector('.wi-detail .pull-detail')?.textContent?.includes('one request is active per workspace') === true, 'Full context survives creation and selection');
  const savedId = items[3].id;
  button('Push to remote…').click(); await settle();
  assert(publicationCount() === 0 && document.querySelector('.work-items__publish')?.textContent?.includes('one request is active per workspace'), 'Preview is reviewable before the explicit remote action');
  button('Create GitHub issue').click(); await settle(); await settle();
  assert(publicationCount() === 1 && items[3].id === savedId && items[3].source === 'ISSUE', 'Explicit publication keeps the same local identity');
  await until(() => document.querySelector('.wi-detail .pr-meta')?.textContent?.includes('Local + GitHub #43') === true, 'The pushed item says where it is visible');

  button('New').click(); await settle();
  button('GitHub issueexample-org/example-repo').click(); await settle();
  type('.wi-form input[placeholder="What should change?"]', 'Document the refresh limit');
  button('Create GitHub issue').click(); await settle(); await settle(); await settle();
  assert(publicationCount() === 2 && closeRules.length === 1 && closeRules[0] === 'ASK', 'New issue creates a real issue and asks before closing it');

  element<HTMLTextAreaElement>('[aria-label="Describe the work"]');
  type('[aria-label="Describe the work"]', 'Customers cannot filter by timestamp; track it locally');
  element<HTMLButtonElement>('.wi-composer .agt-send').click();
  await until(() => !!pending.resolve && !!document.querySelector('.wi-talk [role="status"]'), 'The agent is drafting');
  assert(element('.wi-form input[placeholder="What should change?"]').matches(':disabled')
    && button('Save locally').disabled && !button('Cancel').disabled, 'A pending draft cannot overwrite edits, and Cancel remains available');
  pending.resolve?.();
  await until(() => document.querySelector<HTMLInputElement>('.wi-form input[placeholder="What should change?"]')?.value === 'Timestamp filter fails',
    'The agent drafts the form from the words');
  assert(drafts.length === 1 && drafts[0] === 'LOCAL', 'The draft starts with the chosen destination');
  assert(document.querySelector('.wi-talk')?.textContent?.includes('Drafted a local item') === true && publicationCount() === 2, 'Nothing is created until Create');

  tab('All'); await settle(); await settle();
  window.location.hash = workItemRoute(workspace.id, 'seed'); await settle(); await settle();
  await until(() => document.querySelector('.wi-detail')?.textContent?.includes('Agents retain the request') === true, 'Direct work-item links open the item');
  let start: EpicStart | null = null;
  const capture = () => { start = takeEpicStart(workspace.id); };
  window.addEventListener(EPIC_START, capture);
  button('Start development').click();
  await confirmStart(document.body);
  window.removeEventListener(EPIC_START, capture);
  assert(JSON.stringify(start).includes('"itemId":"seed"') && JSON.stringify(start).includes('"sourceId":"seed"'), 'Development is bound to the retained work item instead of a copied title');
  assert(JSON.stringify(start).includes('"send":true'), 'Start development starts the agent without asking the user to send a generated prompt');
  button('Close locally').click(); await settle(); await settle();
  window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id })); await settle(); await settle();
  assert(!rows().some(row => row.textContent?.includes('Improve work item context')), 'Closed work leaves Open');
  await state('closed');
  assert(rows().length === 1 && rows()[0].textContent?.includes('Improve work item context') === true, 'The Closed state lists it');
  return { sources: 4, publications: publicationCount(), count: items.length };
}

export async function finishLocalWork() {
  let work = local('finish', 'Finish the connector cleanup', 'Keep the original completion rule.');
  const decisions: string[] = [];
  let failFinish = true;
  let pauseFinish = true;
  const pending: { resolve?: () => void } = {};
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    ...noIssues,
    listUnifiedWorkItems: async () => [{ ...projected(work), status: work.state, closed: work.state === 'DONE' || work.state === 'DROPPED' }],
    listWorkItems: async () => [work],
    listJiraConnections: async () => [],
    decideWorkItem: async (_workspace, id, command) => {
      assert(id === work.id && command.expectedRevision === work.revision, 'Decisions use the retained item and current revision');
      assert(command.action === 'FINISH' || command.action === 'REOPEN' || command.action === 'DROP', 'Only explicit lifecycle actions are sent');
      decisions.push(command.action);
      if (command.action === 'FINISH') {
        assert(command.completionRule === undefined, 'Finishing does not replace the completion rule');
        if (failFinish) { failFinish = false; throw new Error('Unable to save finished status'); }
        if (pauseFinish) { await new Promise<void>(resolve => { pending.resolve = resolve; }); pauseFinish = false; }
      }
      work = { ...work, state: command.action === 'FINISH' ? 'DONE' : command.action === 'DROP' ? 'DROPPED' : 'WORKING', revision: work.revision + 1,
        history: [...work.history, { operationId: command.operationId, action: command.action, detail: command.detail, at: now }] };
      return work;
    },
  } satisfies Partial<Bridge> });
  window.location.hash = workItemRoute(workspace.id, work.id);
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  const root = createRoot(host);
  const status = () => document.querySelector('.work-items .pr-state')?.textContent?.trim();
  const rows = () => document.querySelectorAll('.wi-rows .issues-row');
  const state = async (value: string) => { const select = element<HTMLSelectElement>('[aria-label="State"]'); select.value = value; select.dispatchEvent(new Event('change', { bubbles: true })); await settle(); };
  const refresh = async () => { window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id })); await settle(); await settle(); };
  try {
    root.render(<WorkItemsPage workspace={workspace} />); await settle(); await settle();
    const pane = element<HTMLElement>('.work-items .pull-detail');
    const width = pane.style.width; pane.style.width = '360px'; await settle();
    const bounds = pane.getBoundingClientRect();
    assert([...pane.querySelectorAll('.pull-detail__header-actions button')].every(control => {
      const rectangle = control.getBoundingClientRect(); return rectangle.left >= bounds.left && rectangle.right <= bounds.right;
    }), 'All detail actions remain inside a narrow work-item pane');
    pane.style.width = width; await settle();
    button('Mark finished').click();
    await until(() => document.querySelector('[role="alert"]')?.textContent === 'Unable to save finished status', 'Save failures are visible');
    assert(rows().length === 1 && !button('Mark finished').disabled, 'A failed finish leaves work open and can be retried');
    button('Mark finished').click(); await settle();
    assert(button('Mark finished').disabled && button('Close locally').disabled, 'Lifecycle actions are disabled while finishing');
    button('Mark finished').click(); await settle();
    assert(decisions.length === 2 && rows().length === 1, 'Pending clicks do not send duplicate decisions or show unsaved completion');
    assert(pending.resolve !== undefined, 'The finish request is waiting'); pending.resolve();
    await until(() => status() === 'Finished', 'Successful completion shows Finished');
    await refresh();
    assert(rows().length === 0, 'Finished work leaves Open');
    assert(document.querySelector('[role="alert"]') === null, 'Retry clears the failed save error');
    assert([...document.querySelectorAll('button')].every(value => value.textContent?.trim() !== 'Mark finished'), 'Finished work does not offer completion again');
    assert(document.querySelector('.work-items__history')?.textContent?.includes('Marked this finished') === true, 'History names the completion action');
    assert(element<HTMLSelectElement>('[aria-label="Done when"]').value === 'MERGED_DELIVERY', 'The completion rule remains unchanged');
    await state('done');
    assert(rows().length === 1, 'Done lists the finished item');
    button('Reopen local work').click();
    await until(() => status() === 'Working', 'Finished work can be reopened');
    await refresh(); await state('open');
    assert(rows().length === 1, 'Reopened work is open again');
    button('Close locally').click();
    await until(() => status() === 'Closed', 'Closing still records the separate Closed state');
    await refresh();
    assert(rows().length === 0, 'Closed work leaves Open');
    await state('closed');
    assert(rows().length === 1, 'The Closed state lists closed work');
    button('Mark finished').click();
    await until(() => status() === 'Finished', 'Closed work can be marked Finished directly');
    await refresh();
    assert(rows().length === 0, 'Finishing closed work moves it from Closed');
    await state('done');
    assert(rows().length === 1, 'and into Done');
    assert(decisions.join(',') === 'FINISH,FINISH,REOPEN,DROP,FINISH', 'Only the intended lifecycle decisions were sent');
    return true;
  }
  finally { root.unmount(); host.remove(); }
}

export async function localEpicScrolling() {
  const parent = { ...local('parent', 'Private connector cleanup', 'Coordinate connector fixes.'), isEpic: true };
  const record: EpicRecordDto = { id: 'LOCAL:parent', children: [], synced: [], former: [], childrenReadAt: null, childrenTruncated: false, offered: false,
    concludedAt: null, outcome: '', breakingDown: false, breakdownError: null, breakdownNote: null, story: null, proposals: [{
      id: 'proposal', title: 'Update connector behavior', description: Array.from({ length: 24 }, (_, index) =>
        `### Step ${index + 1}\n\nRead the existing behavior, update the connector, and verify the result.`).join('\n\n'),
      doneWhen: 'Every proposed change has been verified.', background: null, evidence: null, reproduceSteps: null,
    }] };
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    getWorkspace: async () => workspace,
    listUnifiedWorkItems: async () => [projected(parent)],
    listWorkItems: async () => [parent],
    getEpic: async () => record,
    refreshEpicChildren: async () => record,
    listJiraConnections: async () => [],
  } satisfies Partial<Bridge> });
  window.location.hash = workItemRoute(workspace.id, parent.id);
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  const root = createRoot(host);
  const checkScroll = async (surface: string) => {
    const header = element('.pull-detail__header');
    const headerTop = header.getBoundingClientRect().top;
    const body = element<HTMLElement>('.pull-detail__body', document, `${surface}: the Work tab has a scrollable body`);
    const end = element('.epic-proposal__section:last-child');
    assert(body.scrollHeight > body.clientHeight, `${surface}: the expanded proposal exceeds the available height`);
    assert(end.getBoundingClientRect().bottom > body.getBoundingClientRect().bottom, `${surface}: the final section starts below the viewport`);
    body.scrollTop = body.scrollHeight;
    await settle();
    const visible = body.getBoundingClientRect();
    const finalSection = end.getBoundingClientRect();
    assert(body.scrollTop > 0 && finalSection.top >= visible.top && finalSection.bottom <= visible.bottom,
      `${surface}: scrolling reveals the full final section`);
    assert(header.getBoundingClientRect().top === headerTop, `${surface}: scrolling keeps the header in place`);
  };
  try {
    root.render(<LocalWorkItems workspace={workspace} zoomedItemId={parent.id} />);
    await until(() => document.querySelector('.epic-proposal__text') !== null, 'The local Epic loads its suggestion');
    element<HTMLButtonElement>('.epic-proposal__text').click(); await settle();
    await checkScroll('Detail pane');

    root.render(<WorkspaceItemLayer target={{ kind: 'work', workspaceId: workspace.id, itemId: parent.id }} onClose={() => undefined} />);
    await until(() => document.querySelector('.zoom-card .epic-proposal__text') !== null, 'The local Epic opens in its modal');
    element<HTMLButtonElement>('.epic-proposal__text').click(); await settle();
    await checkScroll('Modal');
    element<HTMLButtonElement>('[aria-label="Enter full screen"]').click(); await settle();
    element<HTMLElement>('.pull-detail__body').scrollTop = 0;
    await settle();
    await checkScroll('Full screen');
    return true;
  }
  finally { root.unmount(); host.remove(); }
}

export async function localEpic() {
  const epicId = 'LOCAL:parent';
  window.location.hash = workItemRoute(workspace.id, 'parent');
  const parent = local('parent', 'Private connector cleanup', 'Coordinate connector fixes without publishing an issue.');
  let items = [projected(parent), projected({ ...local('existing', 'Fix the Hive parser', 'Retain slash field names.'), epicId: 'LOCAL:other' }),
    projected({ ...local('other', 'Earlier local Epic', ''), isEpic: true })];
  let record: EpicRecordDto = { id: epicId, children: [], synced: [], former: [], childrenReadAt: null, childrenTruncated: false, offered: false,
    concludedAt: null, outcome: '', proposals: [], breakingDown: false, breakdownError: null, breakdownNote: null, story: null };
  const calls: string[] = [];
  const workItems = () => items.flatMap(item => item.work === null ? [] : [item.work]);
  const bridge: Partial<Bridge> = {
    ...noIssues,
    listUnifiedWorkItems: async () => items,
    listWorkItems: async () => workItems(),
    setLocalWorkItemEpic: async (_workspace, id, isEpic) => {
      calls.push(`mark ${id} ${isEpic}`);
      items = items.map(item => item.work === null ? item : { ...item, work: { ...item.work,
        ...(item.id === id ? { isEpic } : {}), ...(!isEpic && item.work.epicId === epicId ? { epicId: null } : {}) } });
    },
    assignWorkItemEpic: async (_workspace, itemId, target) => {
      calls.push(`assign ${itemId} ${target}`);
      const item = workItems().find(item => item.id === itemId); assert(item !== undefined, 'The assigned item exists');
      const joined = { ...item, epicId: target };
      items = items.map(value => value.id === itemId ? { ...value, work: joined } : value);
      return { item: joined, movedFrom: item.epicId ?? null };
    },
    createWorkItem: async (_workspace, request) => {
      calls.push(`create ${request.title} ${request.epicId}`);
      const work = { ...local(request.id, request.title, request.acceptanceCriteria), epicId: request.epicId };
      items = [...items, projected(work)]; return work;
    },
    getEpic: async () => record,
    refreshEpicChildren: async (_workspace, id) => { calls.push(`read ${id}`); return record; },
    searchGoalCandidates: async () => [],
    concludeEpic: async (_workspace, id, outcome) => { calls.push(`conclude ${id}`); record = { ...record, concludedAt: now, outcome }; return record; },
    publishWorkItem: async (_workspace, id) => {
      calls.push(`publish ${id}`);
      const item = items.find(item => item.id === id); assert(item?.work != null, 'The published Epic exists');
      const reference = { kind: 'ISSUE' as const, key: 'example-org/example-repo#50', label: '#50', title: item.title, addedAt: now };
      const work: WorkItemDto = { ...item.work, links: [{ ...reference, state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null }] };
      items = items.map(value => value.id === id ? { ...value, source: 'ISSUE', reference, work } : value);
      return work;
    },
    listJiraConnections: async () => [],
  };
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  const host = document.createElement('main'); host.style.cssText = 'height:100vh'; document.body.append(host);
  const root = createRoot(host);
  root.render(<WorkItemsPage workspace={workspace} />); await settle(); await settle();
  await until(() => document.querySelector('[aria-label="Mark as Epic"]') !== null, 'The linked item opens in the detail');
  button('Mark as Epic').click();
  await until(() => document.querySelector('.epic-view__title')?.textContent === parent.title, 'Marking a local item opens its Work tab');
  assert(calls.includes('mark parent true') && calls.includes(`read ${epicId}`) && !calls.some(call => call.startsWith('publish')), 'Marking and reading the Epic stay local');
  assert(document.querySelector('[aria-label="Start development of Private connector cleanup"]') === null, 'An Epic is not offered as an executable task');
  assert([...document.querySelectorAll('button')].every(value => value.textContent?.trim() !== 'Start development'), 'The parent detail cannot start development');
  button('Add existing').click(); await settle();
  const result = element<HTMLElement>('.epic-view__results .goal-result', document, 'Existing local work is available to add');
  assert(result.textContent?.includes('Fix the Hive parser') === true && !document.querySelector('.epic-view__results')?.textContent?.includes('Earlier local Epic'), 'Epics cannot be nested');
  result.querySelector<HTMLButtonElement>('button')?.click(); await settle(); await settle();
  assert(calls.includes(`assign existing ${epicId}`) && document.querySelector('.epic-view__notice')?.textContent?.includes('Moved here') === true, 'Existing local work moves into this Epic');
  type('.epic-view__new input', 'Add an Iceberg regression test');
  document.querySelector<HTMLFormElement>('.epic-view__new')?.requestSubmit(); await settle(); await settle();
  assert(calls.includes(`create Add an Iceberg regression test ${epicId}`), 'Quick add creates a child under the stable local Epic ID');

  window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id })); await settle(); await settle();
  button('New').click(); await settle();
  button('Local work item').click(); await settle();
  const epicSelect = [...document.querySelectorAll<HTMLSelectElement>('.wi-form select')].find(select => select.options[0]?.text === 'No epic');
  assert(epicSelect !== undefined && [...epicSelect.options].some(option => option.value === epicId && option.text === parent.title), 'The creation form offers local Epics without relying on Home');
  button('Cancel').click(); await settle();
  window.location.hash = workItemRoute(workspace.id); await settle();
  window.location.hash = workItemRoute(workspace.id, 'parent'); await settle(); await settle();
  await until(() => document.querySelector('.epic-tabs') !== null, 'The local Epic opens again');
  button('Push to remote…').click(); await settle();
  assert(document.querySelector('.work-items__publish') !== null && !calls.some(call => call.startsWith('publish')), 'Pushing opens the preview even when the Epic Work tab was selected');
  button('Create GitHub issue').click(); await settle(); await settle();
  assert(items.find(item => item.id === 'parent')?.work?.isEpic === true && workItems().filter(item => item.epicId === epicId).length === 2, 'Publication preserves the Epic marker and children');
  const workTab = element<HTMLButtonElement>('.epic-tabs button:last-child', document, 'The published local Epic retains its Work tab');
  workTab.click(); await settle();
  assert(document.querySelector('.epic-view__counts')?.textContent?.includes('0 of 2 done') === true, 'Publication keeps progress under the local identity');

  const promptHost = document.createElement('div'); document.body.append(promptHost); const promptRoot = createRoot(promptHost);
  let zoomed: ZoomedReference | null = null;
  const onZoom = (event: Event) => { zoomed = (event as CustomEvent<ZoomedReference>).detail; };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  function ExistingWorkPrompt() {
    const source = useTaskWorkItem(workspace.id, { itemId: 'existing' });
    return <WorkItemPrompt source={source}><span>Fallback prompt</span></WorkItemPrompt>;
  }
  promptRoot.render(<ExistingWorkPrompt />);
  await until(() => promptHost.querySelector('.agt-work-request__epic a') !== null, 'The task request resolves its local parent after publication');
  (promptHost.querySelector('.agt-work-request__epic a') as HTMLAnchorElement).click();
  assert(JSON.stringify(zoomed) === JSON.stringify({ kind: 'work', workspaceId: workspace.id, itemId: 'parent' }), 'The task opens the local Epic instead of its published issue');
  promptRoot.unmount(); promptHost.remove();
  window.location.hash = workItemRoute(workspace.id, 'existing'); await settle(); await settle();
  const parentLink = [...document.querySelectorAll<HTMLButtonElement>('.work-items__dev-row button')].find(value => value.textContent?.includes(parent.title));
  assert(parentLink !== undefined, 'A child shows its local Epic'); zoomed = null; parentLink.click();
  assert(JSON.stringify(zoomed) === JSON.stringify({ kind: 'work', workspaceId: workspace.id, itemId: 'parent' }), 'The child detail opens its local Epic after publication');
  window.removeEventListener(ZOOM_REFERENCE, onZoom);
  assert(document.querySelector<HTMLButtonElement>('[aria-label="Mark as Epic"]')?.disabled === true, 'A child cannot itself become an Epic');

  items = items.map(item => item.work?.epicId === epicId ? { ...item, work: { ...item.work, state: 'DONE' } } : item);
  window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id }));
  window.location.hash = workItemRoute(workspace.id, 'parent'); await settle(); await settle();
  button('Conclude Epic').click(); await settle(); button('Conclude').click(); await settle(); await settle();
  assert(calls.includes(`conclude ${epicId}`) && document.querySelector('.epic-view__concluded') !== null, 'Local Epics conclude with an outcome');
  assert(document.querySelector('.epic-view__concluded')?.textContent?.includes('GitHub') === false, 'Concluding a local Epic does not offer an unrelated remote close action');
  document.querySelector<HTMLButtonElement>('[aria-label="Unmark as Epic"]')?.click(); await settle(); await settle();
  assert(document.querySelector('dialog')?.textContent?.includes('2 work items leave the Epic') === true, 'Unmarking previews the local membership changes');
  button('Unmark').click(); await settle(); await settle();
  assert(calls.includes('mark parent false') && workItems().filter(item => item.epicId === epicId).length === 0 && items.length === 4, 'Unmarking preserves all work and removes only the grouping');
  assert(document.querySelector('.epic-tabs') === null && document.querySelector('[aria-label="Mark as Epic"]') !== null, 'Unmarked work returns to its normal detail');
  root.unmount(); host.remove();
  return true;
}

/** Home without a Jira account: no Jira anywhere, and GitHub pages every watched repository's open issues, a tracked one listed as its work. */
export async function homeIssues() {
  window.location.hash = '#/work-items';
  const other = workspaceFixture({ ...workspace, id: 'other', monitoredOwner: 'example-org', monitoredRepo: 'other-repo', monitoredRepositoryId: 2, selectedRepositoryId: 2 });
  const issue = (number: number, repo: string, minute: number): IssueCard => ({ id: number * 1000 + repo.length, epicId: `ISSUE:github.com:${number}`, number,
    title: `Issue ${number} of ${repo}`, body: '', author: 'alice', authorAvatarUrl: '', htmlUrl: `https://github.com/example-org/${repo}/issues/${number}`,
    labels: [], assignees: [], commentCount: 0, createdAt: now, updatedAt: `2026-10-07T00:${String(minute).padStart(2, '0')}:00Z`,
    workspaceId: repo === 'example-repo' ? workspace.id : other.id, repository: `example-org/${repo}` });
  const tracked: UnifiedWorkItem = { id: 'tracked', source: 'ISSUE', title: 'Issue 1 of example-repo', description: '', status: 'Open', closed: false, updatedAt: now,
    reference: { kind: 'ISSUE', key: 'example-org/example-repo#1', label: '#1', title: '', addedAt: now }, work: local('tracked', 'Issue 1 of example-repo', ''),
    workspaceId: workspace.id, repositories: ['example-org/example-repo'], provider: 'GITHUB' };
  const ticket: UnifiedWorkItem = { id: 'ticket', source: 'JIRA', title: 'Support ticket', description: '', status: 'To Do', closed: false, updatedAt: now,
    reference: { kind: 'JIRA', key: 'connection:site:7', label: 'SH-7', title: 'Support ticket', addedAt: now }, work: null };
  const cached = { id: 9009, epicId: 'ISSUE:github.com:9009', number: 9, title: 'Issue 9 of other-repo', body: 'Cached description', author: 'alice', authorAvatarUrl: '',
    htmlUrl: 'https://github.com/example-org/other-repo/issues/9', labels: [], assignees: [], commentCount: 0, createdAt: now, updatedAt: now };
  const pages = [[issue(1, 'example-repo', 50), issue(9, 'other-repo', 40), issue(2, 'example-repo', 30)], [issue(3, 'example-repo', 20)]];
  const reads: string[] = [];
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    ...issueReads(() => [cached], { owner: 'example-org', repo: 'other-repo' }),
    listEveryWorkItem: async () => [tracked, ticket],
    listWorkspaces: async () => [workspace, other],
    listJiraConnections: async () => [],
    listRunningTasks: async () => [],
    listEveryIssue: async (provider: HostingProviderName, page: number, size: number) => {
      reads.push(`${provider} ${page} ${size}`);
      return { issues: pages[page] ?? [], page, totalIssues: 4, hasMore: page < pages.length - 1, syncedAt: now };
    },
  } satisfies Partial<Bridge> });
  // The app's own shell, so the header can leave the Assistant bar its room.
  const shell = document.createElement('div'); shell.className = 'browser-workspace'; document.body.append(shell);
  const host = document.createElement('main'); host.className = 'app-content'; host.style.cssText = 'height:100vh'; shell.append(host);
  const root = createRoot(host);
  root.render(<WorkItemsPage workspace={null} />); await settle(); await settle(); await settle();
  assert(getComputedStyle(element('.wi-head')).paddingRight === '324px', `Home's header ends before the Assistant bar: ${getComputedStyle(element('.wi-head')).paddingRight}`);
  // With the work list hidden the page reaches under the window row, so its header moves up into the row, after the row's last button.
  shell.classList.add('is-banded'); shell.style.setProperty('--browser-rail-width', '0px');
  const bar = document.createElement('div'); shell.append(bar);
  const barRoot = createRoot(bar);
  barRoot.render(<WindowBar fullScreen={false} folded onToggleWorkList={() => {}} canGoBack canGoForward={false} onBack={() => {}} onForward={() => {}} />); await settle();
  const forward = element('[aria-label="Forward"]').getBoundingClientRect();
  const middle = (box: DOMRect) => (box.top + box.bottom) / 2;
  const title = element('.wi-head h1').getBoundingClientRect();
  const sources = element('.wi-head [role="tablist"]').getBoundingClientRect();
  assert(title.left - forward.right === 12 && [title, sources].every(box => Math.abs(middle(box) - middle(forward)) <= 1),
    `The title and tabs sit in the row after its buttons (title at ${title.left}, ${middle(title)}; tabs at ${middle(sources)}; Forward ends ${forward.right}, ${middle(forward)})`);
  barRoot.unmount(); bar.remove(); shell.classList.remove('is-banded'); shell.style.removeProperty('--browser-rail-width');
  const counts = () => [...document.querySelectorAll('[role="tab"]')].map(value => value.textContent).join('|');
  const titles = () => rows().map(row => row.textContent ?? '');
  assert(tabs() === 'All|Local|GitHub' && counts() === 'All5|Local|GitHub4',
    `No Jira tab without an account; every stored open issue counts once, a tracked one as its work, and a zero count hides: ${tabs()} ${counts()}`);
  assert(![...element<HTMLSelectElement>('[aria-label="Create in"]').options].some(option => option.value === 'JIRA'), 'The composer offers no Jira');
  button('New').click(); await settle();
  assert(![...document.querySelectorAll('[role="menuitem"]')].some(item => item.textContent?.includes('Jira')), 'New offers no Jira ticket');
  button('New').click(); await settle();
  tab('GitHub'); await settle();
  assert(counts() === 'All5|Local|GitHub4', `Counts stay with their tabs: ${counts()}`);
  assert(titles().length === 3 && titles().filter(row => row.includes('Issue 1 of')).length === 1, `A tracked issue shows once, as its work: ${titles().join(' / ')}`);
  assert(titles().some(row => row.includes('Issue 9 of other-repo')) && titles().some(row => row.includes('Issue 2 of example-repo')), 'Issues of every watched repository');
  button('Load more issues').click(); await settle(); await settle();
  assert(titles().length === 4 && titles().some(row => row.includes('Issue 3 of example-repo')) && document.querySelector('.issues-load-more') === null,
    'Load more reads the next page, then stops');
  assert(reads.join(',') === 'GITHUB 0 50,GITHUB 1 50', `Pages are read one at a time: ${reads.join(',')}`);
  const chips = [...document.querySelectorAll('.wi-filters select')].map(value => value.getAttribute('aria-label')).join('|');
  assert(chips === 'State|Repository|Label|Assignee|Kind|Epic', `Every repository adds a Repository filter: ${chips}`);
  rows().find(row => row.textContent?.includes('Issue 9 of other-repo'))?.click();
  await until(() => document.querySelector('.wi-detail .issues-page--pane .issue-overview h1')?.textContent?.trim() === 'Issue 9 of other-repo #9',
    'An issue opens in the issue view its repository uses');
  assert(document.querySelector('.wi-detail .issues-list') === null && document.querySelector('.wi-detail')?.textContent?.includes('Cached description') === true,
    'The pane shows that one issue, not another list');
  const zooms: ZoomedReference[] = [];
  const capture = (event: Event) => zooms.push((event as CustomEvent<ZoomedReference>).detail);
  window.addEventListener(ZOOM_REFERENCE, capture);
  tab('All'); await settle();
  rows().find(row => row.textContent?.includes('Support ticket'))?.click(); await settle();
  window.removeEventListener(ZOOM_REFERENCE, capture);
  assert(zooms.length === 1 && zooms[0].kind === 'jira', 'A ticket no work holds opens in its own Jira view');
  button('New').click(); await settle();
  const menuItem = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')].find(item => item.textContent?.startsWith(name));
  menuItem('Epic')?.click(); await settle(); await settle();
  button('Create yourself').click(); await settle();
  const epicSources = [...document.querySelectorAll('[aria-label="Create the Epic from"] button')].map(value => value.textContent).join('|');
  assert(epicSources === 'Local|GitHub issue', `Create Epic offers no Jira ticket: ${epicSources}`);
  element<HTMLButtonElement>('[aria-label="Close Create Epic"]').click(); await settle();
  button('New').click(); await settle();
  menuItem('Local work item')?.click(); await settle(); await settle();
  const createAs = [...document.querySelectorAll('[role="radiogroup"][aria-label="Create as"] [role="radio"]')].map(value => value.textContent).join('|');
  assert(createAs === 'Local work item|GitHub issue', `New work offers no Jira ticket: ${createAs}`);
  root.unmount(); shell.remove();
  return true;
}
