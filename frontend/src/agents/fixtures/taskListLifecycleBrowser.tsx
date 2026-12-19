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
import '../../css/base.css';
import '../../css/agents.css';
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import type { AgentTaskDto, Bridge } from '../../types';
import type { WorkItemDto } from '../../workitems/contracts';
import { workspaceAgentTaskRoute } from '../../workspaces/model';
import type { WorkspaceAttention } from '../../workspaces/workspaceAttention';
import AgentHome from '../AgentHome';
import AgentTasksView, { useAgentTaskCreation } from '../AgentTasksView';
import { useTaskAttention } from '../attention';
import { UNCONFIRMED_REQUEST } from '../contracts';
import { createPreviewBridge, previewTask } from './previewBridge';
import { lastTaskStart } from '../taskStartPreferences';
import { workItemsByTask } from '../taskList';

const noop = () => {};
const attention: WorkspaceAttention = { candidates: [], handled: {}, applyHandled: noop, error: null, login: null, jiraConnected: false };

function makeBridge(workspaceId: string) {
  return { ...createPreviewBridge(workspaceId), getLinkedWorkspaceWork: async () => [], getRelatedWorkspaceRequest: async () => null,
    getBackportChains: async () => [], listAgentTaskActivity: async () => ({}) };
}

async function creationAfterDeparture(departure: 'unmount' | 'switch', replay: boolean) {
  const workspaceId = `departure-${departure}-${replay}`;
  const bridge = makeBridge(workspaceId);
  const live = () => bridge;
  const pending = Promise.withResolvers<AgentTaskDto>();
  const requests: Parameters<Bridge['createAgentTask']>[0][] = [];
  bridge.listAgentTasks = async () => [];
  bridge.createAgentTask = async request => {
    requests.push(request);
    if (replay && requests.length === 1) throw new Error(UNCONFIRMED_REQUEST);
    return pending.promise;
  };
  window.bridge = bridge as unknown as Bridge;
  let activeWorkspace = workspaceId;
  const opened: string[] = [];
  const onOpenTask = (id: string) => { opened.push(workspaceAgentTaskRoute(activeWorkspace, id)); };
  // The Tasks page can supply the full task callback; Home uses the task-id callback.
  const onOpenCreatedTask = replay ? (task: AgentTaskDto) => { opened.push(workspaceAgentTaskRoute(task.workspaceId, task.id)); } : undefined;
  let creation: ReturnType<typeof useAgentTaskCreation> | null = null;
  const currentCreation = () => { assert(creation !== null, 'The creation hook is mounted'); return creation; };
  function Composer({ id }: { id: string }) {
    creation = useAgentTaskCreation({ workspaceId: id, bridge: live, onOpenTask, onOpenCreatedTask });
    return <output>{creation.composer.draft}</output>;
  }
  const { host, root, dispose } = createFixtureRoot();
  try {
    flushSync(() => root.render(<Composer id={workspaceId} />));
    await until(() => creation?.composer.blocker === null && creation.composer.selection !== null, 'Creation settings load');
    flushSync(() => creation?.composer.onDraftChange('Start in the original workspace'));
    currentCreation().composer.onCreate();
    await until(() => requests.length === (replay ? 2 : 1), 'The creation request is pending');
    activeWorkspace = `${workspaceId}-next`;
    flushSync(() => root.render(departure === 'unmount' ? null : <Composer id={activeWorkspace} />));
    if (departure === 'switch') flushSync(() => creation?.composer.onDraftChange('Keep the next workspace draft'));
    pending.resolve(previewTask(workspaceId, requests[0].taskId));
    await settle();
    await settle();
    assert(opened.length === 0, 'A departed composer must not navigate when its task finishes');
    assert(lastTaskStart(workspaceId)?.agent.model === requests[0].defaults.model && !lastTaskStart(activeWorkspace),
      'A late acceptance remembers the original workspace and leaves the new one alone');
    if (departure === 'switch') assert(host.textContent === 'Keep the next workspace draft', 'The old completion must not clear the new workspace draft');
    if (replay) assert(JSON.stringify(requests[0]) === JSON.stringify(requests[1]), 'Reconciliation still replays the accepted identity');
  }
  finally { dispose(); }
}

async function taskMembership(surface: 'home' | 'tasks') {
  const workspaceId = `membership-${surface}`;
  const first = { ...previewTask(workspaceId, 'first'), title: 'First existing task', mutationClaim: null };
  const added = { ...previewTask(workspaceId, 'added'), title: 'Task created elsewhere', mutationClaim: null };
  let tasks = [first];
  let fail = false;
  let calls = 0;
  const bridge = makeBridge(workspaceId);
  bridge.listAgentTasks = async () => { calls++; if (fail) throw new Error('Read failed'); return tasks; };
  window.bridge = bridge as unknown as Bridge;
  let refresh = noop;
  function Surface() {
    const taskAttention = useTaskAttention([{ id: workspaceId, name: '', repository: 'octo/app' }]);
    refresh = taskAttention.refresh;
    const props = { workspaceId, bridge, taskAttention, onOpenTask: noop, onOpenReview: noop };
    return surface === 'home' ? <AgentHome {...props} repository="octo/app" attention={attention} onShowAll={noop} /> : <AgentTasksView {...props} />;
  }
  const { host, root, dispose } = createFixtureRoot();
  const has = (title: string) => host.textContent?.includes(title) === true;
  try {
    flushSync(() => root.render(<Surface />));
    await until(() => has(first.title), `${surface}: initial tasks load`);
    tasks = [first, added];
    refresh();
    await until(() => has(added.title), `${surface}: polling adds tasks created elsewhere`);
    fail = true;
    tasks = [];
    const before = calls;
    refresh();
    await until(() => calls > before, 'The failed refresh was attempted');
    await settle();
    assert(has(first.title) && has(added.title), `${surface}: a failed refresh preserves the loaded tasks`);
    fail = false;
    tasks = [added];
    refresh();
    await until(() => !has(first.title) && has(added.title), `${surface}: polling removes deleted tasks`);
    tasks = [];
    refresh();
    await until(() => !has(first.title) && !has(added.title), `${surface}: a successfully loaded empty list clears the last task`);
  }
  finally { dispose(); }
}

async function taskSources() {
  const workspaceId = 'task-sources';
  const updatedAt = new Date().toISOString();
  const older = new Date(Date.now() - 5 * 86400000).toISOString();
  const issue: AgentTaskDto = { ...previewTask(workspaceId, 'issue'), title: 'Retry requests', updatedAt,
    issueSource: { host: 'github.com', repo: 'owner/app', number: 7, issueId: 37, title: 'Handle timeouts', body: '', updatedAt,
      url: 'https://github.com/owner/app/issues/7', instructions: '', initialTurnId: null },
    pullRequest: { number: 20, title: 'Retry on timeout', state: 'open', draft: false } };
  const jira: AgentTaskDto = { ...previewTask(workspaceId, 'jira'), title: 'Profile imports', updatedAt: older,
    jiraSource: { connectionId: 'connection', cloudId: 'site', issueId: '42', key: 'ENG-42', title: 'Reduce import latency '.repeat(12),
      body: '', url: 'https://example.atlassian.net/browse/ENG-42', updatedAt, initialTurnId: null, instructions: '' } };
  const local = { ...previewTask(workspaceId, 'local'), title: 'Update the parser', updatedAt: older };
  const archived = { ...previewTask(workspaceId, 'archived'), title: 'Initial attempt', updatedAt: older, archivedAt: older };
  const work: WorkItemDto = {
    id: 'work', title: 'Support new formats', workspaceId, isEpic: false, kind: 'DEVELOP', state: 'WORKING', acceptanceCriteria: '',
    completionRule: 'MERGED_DELIVERY', revision: 1, priority: 'NORMAL', contextLinks: [], history: [], blockedBy: [], createdAt: older, updatedAt,
    links: [local, archived, issue].map(task => ({ kind: 'TASK', key: task.id, label: 'Task', title: task.title, state: 'WORKING',
      status: 'Running', blocked: false, url: null, activity: null, addedAt: task.createdAt })),
  };
  const bridge = makeBridge(workspaceId);
  bridge.listAgentTasks = async () => [issue, jira, local, archived, { ...previewTask(workspaceId, 'plain'), title: 'No origin' }];
  window.bridge = bridge as unknown as Bridge;
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '720px';
  const opened: string[] = [];
  const targets: ZoomedReference[] = [];
  const onZoom = (event: Event) => { targets.push((event as CustomEvent<ZoomedReference>).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  function Surface({ home, items }: { home: boolean; items: WorkItemDto[] }) {
    const taskAttention = useTaskAttention([{ id: workspaceId, name: '', repository: 'owner/app' }]);
    const props = { workspaceId, bridge, taskAttention, workByTask: workItemsByTask(items), onOpenTask: (id: string) => opened.push(id), onOpenReview: noop };
    return home ? <AgentHome {...props} repository="owner/app" attention={attention} onShowAll={noop} /> : <AgentTasksView {...props} />;
  }
  try {
    flushSync(() => root.render(<Surface home={false} items={[work]} />));
    await until(() => host.querySelectorAll('.agt-item-source').length === 3, 'Only tasks with a source show a link');
    const card = element('.agt-item-card', host);
    const source = element('button.agt-item-source', card);
    assert(source.innerText.includes('Issue #7') && source.innerText.includes('Handle timeouts'), 'The issue takes precedence over a work link');
    assert(card.querySelectorAll('.card-link').length === 1 && card.querySelector('.card-key')?.textContent === '#20', 'The result PR stays separate');
    source.click();
    const ticket = element('.agt-item-row button.agt-item-source:has(.is-jira)', host);
    const title = element('.agt-item-source__title', ticket);
    assert(ticket.innerText.includes('ENG-42') && title.clientWidth > 0 && title.scrollWidth > title.clientWidth, 'Long ticket titles truncate after the key');
    ticket.click();
    button('Open Work item · Support new formats', host).click();
    const [a, b, c] = targets;
    assert(a.kind === 'issue' && a.workspaceId === workspaceId && a.repo === 'owner/app' && a.number === 7, 'Opens the issue in its workspace');
    assert(b.kind === 'jira' && b.connectionId === 'connection' && b.cloudId === 'site' && b.issueId === '42', 'Opens the Jira ticket');
    assert(c.kind === 'work' && c.workspaceId === workspaceId && c.itemId === work.id && opened.length === 0, 'Opens the work without opening any task');
    button('Select Retry requests', host).click();
    await settle();
    element('.agt-item-row .agt-item-source:has(.is-jira)', host).click();
    await settle();
    assert(button('Deselect Profile imports', host) && targets.length === 3, 'Source clicks select tasks during multi-select');
    element('[data-task-list="archived"]', host).click();
    await settle();
    assert(host.querySelector('.agt-item-source')?.textContent?.includes(work.title), 'Archived attempts keep their source');
    flushSync(() => root.render(<Surface home items={[work]} />));
    await until(() => host.querySelectorAll('.agt-open-card .agt-item-source').length === 3, 'Open tasks shows the same sources');
    flushSync(() => root.render(<Surface home items={[]} />));
    assert(!host.textContent?.includes(work.title), 'Removing the task link clears the local work item');
  }
  finally { window.removeEventListener(ZOOM_REFERENCE, onZoom); dispose(); }
}

async function retainedComposer() {
  const workspaceId = 'retained-composer';
  const bridge = makeBridge(workspaceId);
  const pending = Promise.withResolvers<AgentTaskDto>();
  const requests: Parameters<Bridge['createAgentTask']>[0][] = [];
  const opened: string[] = [];
  bridge.listAgentTasks = async () => [];
  bridge.createAgentTask = async request => {
    requests.push(request);
    return requests.length === 1 ? pending.promise : previewTask(workspaceId, request.taskId);
  };
  window.bridge = bridge as unknown as Bridge;
  const { host, root, dispose } = createFixtureRoot();
  const show = (active: boolean) => flushSync(() => root.render(<div style={{ display: active ? 'contents' : 'none' }}>
    <AgentTasksView workspaceId={workspaceId} bridge={bridge} active={active} onOpenTask={noop} onOpenReview={noop}
      onOpenCreatedTask={task => { opened.push(task.id); }} />
  </div>));
  const send = async (message: string) => {
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host);
    changeInput(input, message);
    await until(() => !button('Send — creates the task', host).disabled, 'The retained composer is ready to send');
    button('Send — creates the task', host).click();
  };
  try {
    show(true);
    await until(() => host.querySelector('textarea[aria-label="Describe a task"]') !== null, 'The retained composer loads');
    await until(() => host.querySelector('.agt-auto-chip') !== null, 'The workspace automation loads');
    element<HTMLButtonElement>('.agt-auto-chip', host).click(); await settle();
    element<HTMLInputElement>('.agt-auto-card input[aria-label="Auto-Draft PR"]', host).click(); await settle();
    await send('Finish after opening an existing task');
    await until(() => requests.length === 1, 'Creation is pending before the user opens another task');
    assert(!lastTaskStart(workspaceId), 'Pending sends do not change the last successful choice');
    show(false);
    pending.resolve(previewTask(workspaceId, requests[0].taskId));
    await until(() => host.querySelector('textarea[aria-label="Describe a task"]') !== null, 'The hidden composer settles its completed request');
    assert(opened.length === 0, 'A hidden composer cannot replace the existing task the user opened');
    show(true);
    assert(element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host).value === '', 'The settled composer clears its accepted draft');
    await send('Create while this composer stays visible');
    await until(() => opened.length === 1, 'A visible composer opens its accepted task');
    assert(opened[0] === requests[1].taskId, 'Only the visible creation takes over navigation');
    assert(requests[1].developmentAutomation?.level === 'DRAFT_PR' && lastTaskStart(workspaceId)?.level === 'DRAFT_PR',
      'The retained Tasks page sends again with the previous selection');
    await until(() => host.querySelector('.agt-auto-chip') !== null, 'The Tasks page is ready for another draft');
    bridge.createAgentTask = async () => { throw new Error('Cannot create task'); };
    element<HTMLButtonElement>('.agt-auto-chip', host).click(); await settle();
    element<HTMLInputElement>('.agt-auto-card input[aria-label="Auto-Review fix"]', host).click(); await settle();
    await send('Try another step');
    await until(() => host.textContent?.includes('Cannot create task') === true, 'The rejected send returns to the composer');
    assert(lastTaskStart(workspaceId)?.level === 'DRAFT_PR', 'A failed start keeps the last successful choice');
  }
  finally { dispose(); }
}

async function localTaskChanges() {
  const workspaceId = 'local-task-changes';
  const first = { ...previewTask(workspaceId, 'first'), version: 1, title: 'Locally changed task', mutationClaim: null };
  let tasks: AgentTaskDto[] = [first];
  let pending: PromiseWithResolvers<AgentTaskDto[]> | null = null;
  let calls = 0;
  let archived: AgentTaskDto | null = null;
  let created: AgentTaskDto | null = null;
  const bridge = makeBridge(workspaceId);
  bridge.listAgentTasks = async () => { calls++; return pending?.promise ?? tasks; };
  bridge.archiveAgentTask = async (_id, _workspace, version, value) => {
    assert(version === first.version, 'Archive sends the currently displayed task version');
    archived = { ...first, version: 2, archivedAt: value ? new Date().toISOString() : null };
    tasks = [archived];
    return archived;
  };
  bridge.deleteAgentTask = async () => { tasks = []; };
  bridge.createAgentTask = async request => {
    created = { ...previewTask(workspaceId, request.taskId), title: request.message, mutationClaim: null };
    tasks = [created];
    return created;
  };
  window.bridge = bridge as unknown as Bridge;
  let refresh = noop;
  function Surface() {
    const taskAttention = useTaskAttention([{ id: workspaceId, name: '', repository: 'octo/app' }]);
    refresh = taskAttention.refresh;
    return <AgentTasksView workspaceId={workspaceId} bridge={bridge} taskAttention={taskAttention} onOpenTask={noop} onOpenReview={noop} />;
  }
  const { host, root, dispose } = createFixtureRoot();
  const hasTask = (title: string) => host.querySelector(`[aria-label="Select ${title}"]`) !== null;
  const releaseRead = () => pending?.resolve(tasks);
  const holdRead = async () => {
    pending = Promise.withResolvers<AgentTaskDto[]>();
    const before = calls;
    refresh();
    await until(() => calls > before, 'The older list read has started');
    return pending;
  };
  const tab = (label: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>('[role="tab"]')].find(candidate => candidate.textContent?.startsWith(label));
    assert(found !== undefined, `Missing ${label} tab`);
    found.click();
  };
  try {
    flushSync(() => root.render(<Surface />));
    await until(() => hasTask(first.title), 'The initial task loads');
    let held = await holdRead();
    button(`Archive task: ${first.title}`, host).click();
    await until(() => archived !== null && !hasTask(first.title), 'Archiving immediately removes the active task');
    held.resolve([first]); pending = null;
    await settle();
    assert(!hasTask(first.title), 'A read started before archive cannot restore the old active task');
    // Even a later stale task payload must not replace a newer local version.
    tasks = [first]; refresh();
    await settle();
    assert(!hasTask(first.title), 'A lower server version cannot undo the local archive');
    tab('Archived');
    await until(() => hasTask(first.title), 'The locally archived task remains in Archived');
    held = await holdRead();
    button(`Delete task: ${first.title}`, host).click();
    await settle();
    button('Delete task', host).click();
    await until(() => !hasTask(first.title), 'Deleting removes the archived task');
    held.resolve(archived === null ? [] : [archived]); pending = null;
    await settle();
    assert(!hasTask(first.title), 'A read started before delete cannot resurrect the task');
    tab('Active');
    held = await holdRead();
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host);
    changeInput(input, 'New locally created task');
    await until(() => !button('Send — creates the task', host).disabled, 'Creation is ready');
    button('Send — creates the task', host).click();
    await until(() => created !== null && hasTask('New locally created task'), 'Creation immediately adds the new task');
    held.resolve([]); pending = null;
    await settle();
    assert(hasTask('New locally created task'), 'An older empty read cannot remove the newly created task');
    tasks = []; refresh();
    await until(() => !hasTask('New locally created task'), 'A later authoritative empty read can remove a task deleted elsewhere');
  }
  finally { releaseRead(); dispose(); }
}

export async function run() {
  window.localStorage.clear();
  return runScenarios([
    ['creation finishes after unmount', () => creationAfterDeparture('unmount', false)],
    ['creation finishes after workspace switch', () => creationAfterDeparture('switch', false)],
    ['creation replay finishes after unmount', () => creationAfterDeparture('unmount', true)],
    ['creation replay finishes after workspace switch', () => creationAfterDeparture('switch', true)],
    ['hidden retained composer settles without navigating', retainedComposer],
    ['Tasks adopts additions, deletions and empty polls', () => taskMembership('tasks')],
    ['Home adopts additions, deletions and empty polls', () => taskMembership('home')],
    ['task sources open independently from the list', taskSources],
    ['local create, archive and delete survive older polls', localTaskChanges],
  ]);
}
