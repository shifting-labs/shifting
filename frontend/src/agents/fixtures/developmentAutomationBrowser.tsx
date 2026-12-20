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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { useCallback } from 'react';
import { flushSync } from 'react-dom';
import type { AgentStreamMessage, AgentTaskDto, AgentTurnDto, CreateAgentTaskRequest, PullRequestDto, StartAgentTurnRequest } from '../../types';
import { parseAgentEventSequence, type AgentEventEnvelope } from '../events';
import { itemStartDefaults, rememberTaskStart } from '../taskStartPreferences';
import { TaskComposer, useAgentTaskCreation } from '../AgentTasksView';
import { createPreviewBridge } from './previewBridge';
import { reviewDraftFixture } from '../../pulls/agent-review/fixtures/review';
import AgentTaskScreen from '../AgentTaskScreen';
import { runCiAutofixScenarios } from './ciAutofixBrowser';
import { CI_PROJECTION, CI_RUN } from './ciAutofix';
import { runDevelopmentDeliveryScenarios } from './developmentDeliveryBrowser';
import { LOCAL_COMMITS_ONLY } from '../developmentAutomation';
import { assert, changeInput, closeMenu, element, headerChoice, settle } from '../../fixtures/harness';
import type { WorktreeChangesDto, WorktreeChangesRequest } from '../../pulls/code-tests/contracts';
import { errorMessage } from '../../errorMessage';
import '../../css/base.css';
import '../../css/agents.css';


function installPullRequestBridge(bridge: ReturnType<typeof createPreviewBridge>): () => void {
  const originalBridge = Object.getOwnPropertyDescriptor(window, 'bridge');
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    ...bridge,
    fetchPullRequestDetailByRef: async () => { throw new Error('PR detail unavailable in this fixture'); },
    refreshPullRequestDetailByRef: async () => { throw new Error('PR detail unavailable in this fixture'); },
    refreshAllPullRequestDetailByRef: async () => { throw new Error('PR detail unavailable in this fixture'); },
    fetchPrDiffFiles: async (): Promise<[]> => [],
    fetchPrDiffCommits: async (): Promise<[]> => [],
    // Without a pull request the panel shows the task's own changes.
    readWorktreeChanges: async (_host: unknown, request: WorktreeChangesRequest): Promise<WorktreeChangesDto> => ({ branch: 'task', headSha: 'head', baseSha: 'base', baseLabel: 'main',
      scope: request.scope, selectedCommit: null, sourceFingerprint: null, commits: [], files: [], staged: [], unstaged: [], untracked: [], truncated: false }),
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: await window.bridge.fetchAttentionPrs?.().catch(() => []) ?? [] }),
    getUserProfile: async (): Promise<null> => null,
    findAgentReview: async (): Promise<null> => null,
    // The pull request panel loads the review comments staged for it.
    getReviewDraft: async (repo: string, number: number) => reviewDraftFixture({ repo, number }),
  } });
  return () => {
    if (originalBridge === undefined) delete (window as { bridge?: unknown }).bridge;
    else Object.defineProperty(window, 'bridge', originalBridge);
  };
}

async function createLocalTask(): Promise<{ name: string; error?: string }[]> {
  const workspaceId = 'workspace-new-task';
  const bridge = createPreviewBridge(workspaceId);
  const catalog = await bridge.getModelSettings();
  const codex = catalog.providers[0];
  bridge.getModelSettings = async () => ({ ...catalog, providers: [
    { ...codex, models: codex.models.map(model => ({ ...model, serviceTiers: [{ id: 'priority', name: 'Fast', description: '' }] })) },
    { ...codex, id: 'claude', label: 'Claude', models: [{ id: 'opus', name: 'Opus', description: '', efforts: ['high', 'max'], defaultEffort: 'high' }] },
  ] });
  rememberTaskStart({
    workspaceId, laneId: 'claude', model: 'opus', effort: 'max', automation: { level: 'REVIEW_FIX', ciLaneId: null },
    kind: 'ISSUE', itemSettings: { sourceId: 'issue-1', revision: null, completionRule: 'MERGED_DELIVERY',
      closeRule: null, updates: { commentOnPublish: true, commentOnClose: false } },
  });
  const { host, root, dispose } = createFixtureRoot();
  function Harness({ id }: { id: string }) {
    const live = useCallback(() => bridge, []);
    const creation = useAgentTaskCreation({ workspaceId: id, bridge: live, onOpenTask: () => {} });
    return <TaskComposer {...creation.composer} />;
  }
  const show = async (id: string) => {
    flushSync(() => root.render(<Harness key={id} id={id} />));
    await settle();
  };
  try {
    await show(workspaceId);
    const provider = element<HTMLButtonElement>('[aria-label="Provider: Claude"]', host, 'Tasks restores the last agent from an issue start');
    assert(host.querySelector('[aria-label="Model and effort for the new task"]')?.textContent === 'OpusMax', 'Tasks restores the chosen model and effort');
    provider.click(); await settle();
    const chooseCodex = [...host.querySelectorAll<HTMLButtonElement>('.agt-provider-picker__row button')].find(row => row.textContent?.startsWith('Codex'));
    assert(chooseCodex, 'Another agent can be selected before sending');
    chooseCodex.click(); await settle();
    element<HTMLButtonElement>('[aria-label="Fast mode"]', host, 'Fast mode available').click(); await settle();
    const chip = element<HTMLButtonElement>('.agt-auto-chip', host, 'Automation must be visible before Send is enabled');
    assert(chip.getAttribute('aria-label') === 'Automation: Auto-Review fix', 'The chip must show the previous workspace automation');
    assert(chip.querySelector('.lucide-message-square-check') !== null && chip.querySelectorAll('svg:not(.chev)').length === 1, 'The chip must draw only the last step that is on');
    chip.click();
    await settle();
    const draftPr = () => element<HTMLInputElement>('.agt-auto-card input[aria-label="Auto-Draft PR"]', host, 'A new task must list its automation steps');
    assert(element<HTMLInputElement>('.agt-auto-card input[aria-label="Auto-Review fix"]', host, 'Every step is listed').checked, 'The list marks the chosen step');
    assert(element<HTMLInputElement>('.agt-auto-card input[aria-label="Auto-Commit"]', host, 'Every step is listed').disabled, 'A new task cannot stop before its draft PR');
    draftPr().click();
    await settle();
    assert(chip.getAttribute('aria-label') === 'Automation: Auto-Draft PR' && chip.querySelector('.lucide-git-pull-request') !== null,
      'The first step must be Auto-Draft PR, which includes Auto-Commit');
    element<HTMLButtonElement>('.agt-auto-card__reset', host, 'A changed step must offer reset').click();
    await settle();
    assert(chip.getAttribute('aria-label') === 'Automation: Auto-CI fix' && host.querySelector('.agt-auto-card__reset') === null, 'Reset must return to the saved default');
    draftPr().click();
    await settle();
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host, 'Task composer must exist');
    changeInput(input, 'Inspect the change locally');
    await settle();
    const send = host.querySelector<HTMLButtonElement>('.agt-send');
    assert(send !== null && !send.disabled, 'Ready task at Auto-Draft PR must be sendable');
    send.click();
    await settle();
    const command = bridge.commands.find(command => command.name === 'createAgentTask');
    assert(command !== undefined, 'One composite task request must be submitted');
    const request = command.args[0] as CreateAgentTaskRequest;
    assert(request.defaults.developmentAutomation?.level === 'DRAFT_PR' && request.developmentAutomation?.level === 'DRAFT_PR',
      'The chosen step must be the task’s automation and its first turn’s');
    assert(bridge.commands.filter(command => command.name === 'createAgentTask').length === 1, 'A successful submit must not duplicate creation');
    assert(request.laneId === 'codex' && request.defaults.serviceTier === 'priority' && request.itemSettings === undefined, 'Direct tasks use the visible agent and speed without issue settings');
    const automation = () => host.querySelector('.agt-auto-chip')?.getAttribute('aria-label');
    assert(automation() === 'Automation: Auto-Draft PR', 'The retained composer keeps the accepted step');
    const defaults = itemStartDefaults(workspaceId, { kind: 'ISSUE', workspaceId, sourceId: 'issue-2', label: '#2',
      revision: null, completionRule: 'MERGED_DELIVERY', closeRule: null }, await bridge.getDevelopmentAutomation());
    assert(defaults.agent?.laneId === 'codex' && defaults.automation.level === 'DRAFT_PR' && defaults.publish,
      'Home sees the new workspace choice and still remembers issue updates');
    await show('another-workspace');
    assert(automation() === 'Automation: Auto-CI fix' && host.querySelector('[aria-label="Fast mode"]')?.getAttribute('aria-pressed') === 'false',
      'The other workspace keeps its defaults');
    await show(workspaceId);
    assert(automation() === 'Automation: Auto-Draft PR' && host.querySelector('[aria-label="Fast mode"]')?.getAttribute('aria-pressed') === 'true',
      'A fresh Tasks page restores the last successful start, including Fast mode');
    return [{ name: 'Direct tasks share agent and automation preferences with item starts, and Reset still uses Settings' }];
  }
  catch (error) { return [{ name: 'Local publication submission', error: errorMessage(error) }]; }
  finally { dispose(); }
}

async function createDeepSeekTask(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const settings = await bridge.getModelSettings();
  const laneId = 'deepseek-key-123';
  bridge.getModelSettings = async () => ({
    ...settings,
    providers: [...settings.providers, {
      ...settings.providers[0], id: laneId, label: 'DeepSeek · personal',
      models: [{ id: 'deepseek-flash', name: 'deepseek-flash', description: '', efforts: [], defaultEffort: null }],
      selectedModel: 'deepseek-flash', selectedEffort: '',
    }],
  });
  const { host, root, dispose } = createFixtureRoot();
  function Harness() {
    const live = useCallback(() => bridge, []);
    const creation = useAgentTaskCreation({ workspaceId: 'workspace-1',
      initialLaunch: { laneId, model: 'deepseek-flash', effort: null }, bridge: live, onOpenTask: () => {} });
    return <TaskComposer {...creation.composer} />;
  }
  flushSync(() => root.render(<Harness />));
  try {
    await settle();
    assert(host.querySelector('.agt-auto-chip')?.getAttribute('aria-label') === 'Automation: Auto-CI fix', 'DeepSeek must inherit the saved automation defaults');
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host, 'DeepSeek task composer must exist');
    changeInput(input, 'Fix failing checks');
    await settle();
    const send = host.querySelector<HTMLButtonElement>('.agt-send');
    assert(send !== null && !send.disabled, 'Ready DeepSeek task must be sendable with saved automation');
    send.click();
    await settle();
    const command = bridge.commands.find(item => item.name === 'createAgentTask');
    assert(command !== undefined, 'DeepSeek creation must submit one task');
    const request = command.args[0] as CreateAgentTaskRequest;
    assert(request.laneId === laneId && request.defaults.developmentAutomation?.level === 'CI_FIX'
      && request.developmentAutomation?.level === 'CI_FIX', 'DeepSeek must inherit the saved step for task and first turn');
    return [{ name: 'DeepSeek creation inherits saved automation for task and first turn' }];
  }
  catch (error) { return [{ name: 'DeepSeek automation submission', error: errorMessage(error) }]; }
  finally { dispose(); }
}

async function retryLocalTurn(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const userEvent = bridge.events.find(event => event.type === 'user_message');
  assert(userEvent?.turnId !== null && userEvent !== undefined, 'Fixture must identify a durable input');
  const savedAutomation = { ...LOCAL_COMMITS_ONLY, level: 'CI_FIX' as const };
  const localOnly = LOCAL_COMMITS_ONLY;
  const task = { ...await bridge.getAgentTask(userEvent.taskId, 'workspace-1'), interactive: true };
  task.defaults = { ...task.defaults, developmentAutomation: savedAutomation };
  const turn = { ...await bridge.getAgentTurn(userEvent.turnId), id: userEvent.turnId, state: 'FAILED', failureKind: 'AUTHENTICATION_REQUIRED' as const };
  assert(turn.settings !== null, 'Fixture must have accepted turn settings');
  turn.settings = { ...turn.settings, developmentAutomation: localOnly };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [userEvent], firstSequence: userEvent.sequence, lastSequence: userEvent.sequence, beforeCursor: null, afterCursor: null, latestSequence: userEvent.sequence });
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    listener({ subscriptionId: 'retry', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  const { host, root, dispose } = createFixtureRoot();
  const confirm = window.confirm;
  window.confirm = () => { throw new Error('The task screen must ask through its own dialog'); };
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    // The failed turn and provider readiness can arrive after the first paint.
    for (let attempt = 0; attempt < 30 && !Array.from(host.querySelectorAll('button')).some(button => button.textContent === 'Refresh login status'); attempt++) {
      await settle();
    }
    const refresh = Array.from(host.querySelectorAll('button')).find(button => button.textContent === 'Refresh login status');
    assert(refresh !== undefined, 'Failed authentication must offer a fresh readiness check');
    refresh.click();
    await settle();
    const retry = Array.from(host.querySelectorAll('button')).find(button => button.textContent === 'Retry last message…');
    assert(retry !== undefined && !retry.disabled, 'Successful readiness check must enable explicit retry');
    retry.click();
    await settle();
    const confirmRetry = document.querySelector<HTMLButtonElement>('dialog.sh-confirm-dialog .sh-button--primary');
    assert(confirmRetry?.textContent === 'Retry', 'Retry must be confirmed in the app dialog before it starts a turn');
    assert(bridge.commands.every(command => command.name !== 'startAgentTurn'), 'An unanswered question must start no turn');
    confirmRetry.click();
    await settle();
    const command = bridge.commands.find(command => command.name === 'startAgentTurn');
    assert(command !== undefined, 'Explicit retry must submit the durable input');
    const request = command.args[0] as StartAgentTurnRequest;
    assert(request.developmentAutomation?.level === 'COMMIT', 'Retry must retain the accepted local publication policy despite current default-on settings');
    return [{ name: 'Authentication retry retains accepted automation instead of current task defaults' }];
  }
  catch (error) { return [{ name: 'Authentication retry policy', error: errorMessage(error) }]; }
  finally { window.confirm = confirm; dispose(); }
}

async function multilineDraft(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const { host, root, dispose } = createFixtureRoot();
  function Harness() {
    const live = useCallback(() => bridge, []);
    const creation = useAgentTaskCreation({ workspaceId: 'workspace-1', bridge: live, onOpenTask: () => {} });
    return <TaskComposer {...creation.composer} />;
  }
  flushSync(() => root.render(<Harness />));
  try {
    await settle();
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Describe a task"]', host, 'Task composer must exist');
    const press = (shiftKey: boolean): void => {
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', shiftKey, bubbles: true, cancelable: true }));
    };
    changeInput(input, 'First line');
    await settle();
    const oneLine = input.clientHeight;
    assert(input.scrollWidth <= input.clientWidth, 'A draft must wrap instead of scrolling sideways');
    changeInput(input, 'First line\nSecond line\nThird line');
    await settle();
    assert(input.clientHeight > oneLine, `A multi-line draft must grow the composer, stayed at ${oneLine}px`);
    assert(input.scrollHeight <= input.clientHeight + 1, 'A grown composer must show the whole draft');
    press(true);
    await settle();
    assert(bridge.commands.filter(command => command.name === 'createAgentTask').length === 0, 'Shift+Enter must add a line rather than create the task');
    press(false);
    await settle();
    assert(bridge.commands.filter(command => command.name === 'createAgentTask').length === 1, 'Enter must still create the task');
    return [{ name: 'The task draft wraps onto new lines and grows the composer' }];
  }
  catch (error) { return [{ name: 'Multi-line task draft', error: errorMessage(error) }]; }
  finally { dispose(); }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return [...await createLocalTask(), ...await createDeepSeekTask(), ...await multilineDraft(), ...await retryLocalTurn(), ...await developerFeedback(), ...await continuationAdmission(), ...await stopPreservesTask(), ...await stopWaitingCi(), ...await pullRequestLookupPolicy(),
    ...await pullRequestLookupPolicy(true), ...await pausedPullRequestLookup(), ...await worktreeVersionRefresh(), ...await worktreeVersionRefresh(true), ...await runCiAutofixScenarios(), ...await runDevelopmentDeliveryScenarios()];
}

async function developerFeedback(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const restoreBridge = installPullRequestBridge(bridge);
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, mutationClaim: null,
    developmentContinuationUnfinished: false };
  const turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'COMPLETED', endedAt: '2026-01-01T12:00:00Z' };
  const pr: PullRequestDto = {
    id: 1, repo: 'acme/demo', number: 1, title: 'Development result', author: 'alice', htmlUrl: 'https://github.com/acme/demo/pull/1',
    createdAt: '', updatedAt: '', origin: 'AUTHORED', labels: [], labelColors: null, draft: true, viewedAt: null, reviewedAt: null,
    handledAction: null, requestedReviewers: [], ciStatus: null, additions: 1, deletions: 0, commentCount: 0,
    state: 'open', mergeable: null, mergeableState: null, headPushedAt: null, headRef: task.generatedBranch,
  };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.listAgentTaskPullRequests = async () => [pr];
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    listener({ subscriptionId: 'local-review', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  const complete = bridge.completeAgentTask;
  bridge.completeAgentTask = async (...args) => {
    const result = await complete(...args);
    task = { ...task, state: 'COMPLETED', version: task.version + 1 };
    return result;
  };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    assert(host.querySelector('.agt-auto-chip.is-locked') !== null, 'Developer feedback must retain publication controls');
    assert(!(await headerChoice('Mark complete', host)).disabled, 'Development keeps the normal completion action');
    closeMenu(); await settle();
    const input = host.querySelector<HTMLTextAreaElement>('textarea');
    assert(input !== null && !input.disabled, 'Development keeps its composer available after feedback');
    const message = 'Push the reviewed changes and update the PR description';
    changeInput(input, message);
    await settle();
    host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]')?.click();
    await settle();
    const sent = bridge.commands.find(command => command.name === 'startAgentTurn');
    assert(sent !== undefined && (sent.args[0] as StartAgentTurnRequest).message === message,
      'The developer must accept the authorized publication request');
    assert((sent.args[0] as StartAgentTurnRequest).developmentAutomation !== undefined,
      'Development must send its delivery settings after inline feedback');
    return [{ name: 'Developer feedback retains delivery and completion controls' }];
  }
  catch (error) { return [{ name: 'Developer feedback', error: errorMessage(error) }]; }
  finally {
    dispose();
    restoreBridge();
  }
}

async function stopPreservesTask(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, developmentContinuationUnfinished: true,
    mutationClaim: { kind: 'TURN', ownerId: event.turnId, acquiredAt: '2026-01-01T12:00:00Z' } };
  let turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'RUNNING' };
  const history = [event];
  let notify: (message: AgentStreamMessage) => void = () => {};
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [...history], firstSequence: history[0]?.sequence ?? null, lastSequence: history.at(-1)?.sequence ?? null, beforeCursor: null, afterCursor: null, latestSequence: history.at(-1)?.sequence ?? 0 });
  bridge.readAgentPendingApprovals = async () => [];
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    notify = listener;
    listener({ subscriptionId: 'stop-preserved', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  bridge.getAgentRuntimeStopImpact = async () => ({ taskId: task.id, generation: `task:${task.version}`,
    activeTurnId: turn.state === 'RUNNING' ? turn.id : null, liveProcess: true });
  let stops = 0;
  bridge.stopAgentRuntime = async (taskId, workspaceId, generation) => {
    assert(taskId === task.id && workspaceId === task.workspaceId && generation === `task:${task.version}`, 'Stop must target the freshly confirmed task generation');
    stops++;
    turn = { ...turn, version: turn.version + 1, state: 'INTERRUPTED', terminalReason: 'The request was interrupted' };
    task = { ...task, version: task.version + 1 };
    if (stops === 1) throw new Error('Shutdown remains unverified. Follow the process diagnostic before checking again.');
    task = { ...task, mutationClaim: null, developmentContinuationUnfinished: false };
    const stopped: AgentEventEnvelope = { ...event, eventId: 'stopped-preserved', sequence: event.sequence + 1, turnId: null, type: 'lifecycle',
      payload: { phase: 'DEVELOPMENT_AUTOMATION_UPDATED', message: 'Automation stopped. Your task and files are retained; send a message to continue.' } };
    history.push(stopped);
    notify({ subscriptionId: 'stop-preserved', taskId, kind: 'events', events: [stopped] });
    return task;
  };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    const input = element<HTMLTextAreaElement>('textarea', host, 'An active task must allow drafting the next message');
    changeInput(input, 'Continue with the smaller change');
    await settle();
    for (let attempt = 0; attempt < 2; attempt++) {
      const stop = attempt === 0 ? host.querySelector<HTMLButtonElement>('button[aria-label="Stop automation"]')
        : Array.from(host.querySelectorAll('button')).find(button => button.textContent === 'Stop automation…');
      assert(stop != null, 'The task must offer an explicit shutdown check');
      stop.click();
      await settle();
      const dialog = document.querySelector('dialog');
      assert(dialog?.textContent?.includes('keeps the task open') === true, 'Stop must explain task preservation');
      const confirm = Array.from(dialog.querySelectorAll('button')).find(button => button.textContent === 'Stop automation');
      assert(confirm !== undefined, 'The existing Stop confirmation must be required');
      confirm.click();
      await settle();
      if (attempt === 0) {
        assert(host.textContent?.includes('Could not verify shutdown') === true, 'An unresolved shutdown must remain blocked');
        assert(host.textContent?.includes('Follow the process diagnostic') === true, 'The backend diagnostic must remain visible');
        assert(host.querySelector('.agt-recovery .agt-spin') === null && host.querySelector('.work-live') === null, 'Blocked shutdown must not claim background progress');
        assert(host.querySelector('textarea') === null, 'Unverified writers must block new work');
      }
    }
    assert(task.state === 'OPEN' && task.terminalAt === null, 'Verified Stop must preserve this open task');
    assert(host.querySelector<HTMLTextAreaElement>('textarea')?.value === 'Continue with the smaller change', 'Verified Stop must restore the retained draft');
    assert(!bridge.commands.some(command => command.name === 'startAgentTurn' || command.name === 'markAgentTaskFailed' || command.name === 'createAgentTask'), 'Stop must not replay input, fail or replace the task');
    const send = host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]');
    assert(send !== null && !send.disabled, 'The user must be able to continue in the same task');
    host.querySelector<HTMLButtonElement>('.agt-auto-chip.is-locked')?.click();
    await settle();
    assert(host.querySelector('.agt-auto-card')?.textContent?.includes('Auto-Commit') === true && host.querySelector('.agt-auto-card input') === null,
      'A started task must show its publication automation read-only');
    host.querySelector<HTMLButtonElement>('.agt-auto-chip.is-locked')?.click();
    await settle();
    send.click();
    await settle();
    const requests = bridge.commands.filter(command => command.name === 'startAgentTurn');
    assert(requests.length === 1 && (requests[0].args[0] as StartAgentTurnRequest).message === 'Continue with the smaller change', 'Only the explicit new message may start a turn');
    return [{ name: 'Verified Stop preserves the task and draft while unresolved shutdown remains blocked' }];
  } catch (error) { return [{ name: 'Stop preserves the open task', error: errorMessage(error) }]; }
  finally { dispose(); }
}

async function stopWaitingCi(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a completed turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, mutationClaim: null,
    developmentContinuationUnfinished: true,
    developmentCi: { ...CI_PROJECTION, status: 'ACTIVE', activity: 'WATCHING_CI', attemptsUsed: 0, canMessage: false } };
  const turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), state: 'COMPLETED', endedAt: '2026-01-01T12:00:00Z' };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  bridge.readAgentPendingApprovals = async () => [];
  bridge.getCiAutofixRun = async () => ({ ...CI_RUN, status: 'ACTIVE', activity: 'WATCHING_CI', attemptsUsed: 0, canMessage: false });
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    listener({ subscriptionId: 'waiting-ci', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  bridge.getAgentRuntimeStopImpact = async () => ({ taskId: task.id, generation: `task:${task.version}`, activeTurnId: null, liveProcess: false });
  let releaseStop: (task: AgentTaskDto) => void = () => {};
  const stopped = new Promise<AgentTaskDto>(resolve => { releaseStop = resolve; });
  let stops = 0;
  bridge.stopAgentRuntime = async () => { stops++; return stopped; };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    assert(host.querySelector('.work-live') === null && host.querySelector('.agt-stop-square') === null,
      'CI waiting must not show a running agent spinner or square Stop');
    assert(host.querySelector('.agt-auto-pill__label')?.textContent === 'Waiting for CI', 'Waiting CI needs its own automation pill');
    const input = element<HTMLTextAreaElement>('textarea[aria-label="Message the agent"]', host, 'Waiting CI must allow drafting');
    changeInput(input, 'Continue with another change');
    await settle();
    const stop = host.querySelector<HTMLButtonElement>('button[aria-label="Stop automation"]');
    assert(stop?.title === 'Stop automation · your draft is kept', 'The pill’s stop must say the draft is kept');
    stop.click();
    await settle();
    const cancel = Array.from(document.querySelectorAll<HTMLButtonElement>('dialog button')).find(button => button.textContent === 'Cancel');
    assert(cancel !== undefined, 'Stopping must remain cancellable');
    cancel.click();
    await settle();
    assert(stops === 0 && input.value === 'Continue with another change', 'Cancelling must preserve monitoring and the draft');
    stop.click();
    await settle();
    const confirm = Array.from(document.querySelectorAll<HTMLButtonElement>('dialog button')).find(button => button.textContent === 'Stop automation');
    assert(confirm !== undefined, 'Waiting CI must use the existing stop confirmation');
    confirm.click();
    await settle();
    assert(Number(stops) === 1 && host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]')?.disabled === true,
      'Send must wait for verified shutdown');
    task = { ...task, version: task.version + 1, developmentContinuationUnfinished: false,
      developmentCi: { ...CI_PROJECTION, status: 'FINISHED', activity: 'FINISHED', finishReason: 'CANCELLED', canMessage: false } };
    releaseStop(task);
    await settle();
    assert(host.querySelector('.agt-auto-pill') === null, 'Stopped automation must remove its pill');
    assert(input.value === 'Continue with another change', 'Stopping must preserve the draft');
    assert(!bridge.commands.some(command => command.name === 'startAgentTurn'), 'Stopping must not submit the draft automatically');
    const send = host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]');
    assert(send !== null && !send.disabled, 'Verified shutdown must enable Send');
    send.click();
    await settle();
    const requests = bridge.commands.filter(command => command.name === 'startAgentTurn');
    assert(requests.length === 1 && (requests[0].args[0] as StartAgentTurnRequest).message === 'Continue with another change',
      'The explicit Send must deliver the retained draft exactly once');
    return [{ name: 'Waiting CI is distinct from agent execution and verified stop enables the retained draft' }];
  }
  catch (error) { return [{ name: 'Stop waiting CI and continue', error: errorMessage(error) }]; }
  finally { dispose(); }
}

async function continuationAdmission(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, developmentContinuationUnfinished: true };
  let turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'COMPLETED' };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  let notify: (message: AgentStreamMessage) => void = () => {};
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    notify = listener;
    listener({ subscriptionId: 'continuation', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    const input = host.querySelector<HTMLTextAreaElement>('textarea');
    assert(input !== null && !input.disabled, 'A reloaded owned task must keep its composer editable');
    changeInput(input, 'Use the smaller change');
    await settle();
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    assert(!bridge.commands.some(command => command.name === 'startAgentTurn'), 'Reload and Enter must not start competing work');
    assert((await headerChoice('Mark complete', host)).disabled, 'Complete must wait for automation');
    closeMenu(); await settle();
    const stop = element<HTMLButtonElement>('button[aria-label="Stop automation"]', host, 'Owned task must offer Stop automation through the existing stop flow');
    stop.click();
    await settle();
    assert(document.body.textContent?.includes('keeps the task open') === true, 'Stop must explain that the task is preserved');
    const cancel = Array.from(document.querySelectorAll('button')).find(button => button.textContent === 'Cancel');
    assert(cancel !== undefined, 'Existing stop confirmation must remain cancellable');
    cancel.click();
    await settle();
    task = { ...task, version: task.version + 1, developmentContinuationUnfinished: false };
    turn = { ...turn, version: turn.version + 1, developmentResult: { readyForDelivery: false, message: 'Which change should I use?', asks: true } };
    notify({ subscriptionId: 'continuation', taskId: task.id, kind: 'events', events: [{ ...event,
      eventId: 'automation-settled', sequence: event.sequence + 1, turnId: null, type: 'lifecycle',
      payload: { phase: 'DEVELOPMENT_AUTOMATION_UPDATED', message: 'Waiting for your response' } }] });
    await settle();
    assert(input.placeholder === 'Waiting for your response…', 'Released ownership must ask for the durable answer in the composer');
    assert(input.value === 'Use the smaller change', 'Ownership changes must preserve the composer draft');
    const send = host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]');
    assert(send !== null && !send.disabled, 'The user must be able to answer normally after ownership release');
    send.click();
    await settle();
    assert(bridge.commands.filter(command => command.name === 'startAgentTurn').length === 1, 'An answer must start exactly one ordinary turn');
    return [{ name: 'Continuation ownership blocks competing work and releases the normal answer composer' }];
  }
  catch (error) { return [{ name: 'Continuation admission', error: errorMessage(error) }]; }
  finally { dispose(); }
}

async function pullRequestLookupPolicy(initiallyRunning = false): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const restoreBridge = installPullRequestBridge(bridge);
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, mutationClaim: null };
  let turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'COMPLETED', endedAt: '2026-01-01T12:00:00Z' };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  let notify: (message: AgentStreamMessage) => void = () => {};
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    notify = listener;
    listener({ subscriptionId: 'observations', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  const lookups = (): number => bridge.commands.filter(command => command.name === 'listAgentTaskPullRequests' && command.args[2] === true).length;
  if (initiallyRunning) {
    turn = { ...turn, state: 'RUNNING', endedAt: null };
    task = { ...task, mutationClaim: { kind: 'TURN', ownerId: turn.id, acquiredAt: '' } };
    const list = bridge.listAgentTaskPullRequests;
    bridge.listAgentTaskPullRequests = async (...args) => {
      await list(...args);
      return [{
        id: 7, repo: 'acme/demo', number: 7, title: 'Existing PR', author: 'alice', htmlUrl: 'https://github.com/acme/demo/pull/7',
        createdAt: '', updatedAt: '', origin: 'AUTHORED', labels: [], labelColors: null, draft: false, viewedAt: null, reviewedAt: null,
        handledAction: null, requestedReviewers: [], ciStatus: null, additions: 1, deletions: 0, commentCount: 0,
        state: 'open', mergeable: null, mergeableState: null, headPushedAt: null, headRef: task.generatedBranch,
      }];
    };
  }
  let sequence = event.sequence;
  const emit = (phase: 'TURN_STARTED' | 'TURN_COMPLETED' | 'DEVELOPMENT_AUTOMATION_UPDATED') => {
    const current = ++sequence;
    notify({ subscriptionId: 'observations', taskId: task.id, kind: 'events', events: [{ ...event,
      eventId: `observation-${current}`, sequence: current, turnId: phase === 'DEVELOPMENT_AUTOMATION_UPDATED' ? null : turn.id,
      type: 'lifecycle', payload: { phase, message: 'Task changed' } }] });
  };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    if (initiallyRunning) {
      for (let frame = 0; frame < 30 && host.querySelector('.work-head__number') === null; frame++) await settle();
      assert(host.querySelector('.work-head__number')?.textContent?.includes('#7') === true, 'The PR must appear in the header before the active turn stops');
      assert(host.querySelector('[aria-label="Hide the pull request"]') !== null && host.querySelector('.agt-panel') !== null,
        'Opening an active PR task must automatically show its linked PR panel');
      assert(!host.textContent?.includes('Create a pull request'), 'An existing PR must never be presented as new work');
      assert(lookups() === 0, 'An active turn must load the saved link without remote branch discovery');
      assert(!bridge.commands.some(command => command.name === 'startAgentTurn'), 'Opening the task must not submit a prompt');
      return [{ name: 'An active task immediately shows its linked PR without starting work' }];
    }
    const settled = lookups();
    assert(settled > 0, 'A settled task must look up its branch pull requests once');
    const input = element<HTMLTextAreaElement>('textarea', host, 'Composer must exist');
    changeInput(input, 'Keep this draft');
    task = { ...task, version: task.version + 1 };
    emit('DEVELOPMENT_AUTOMATION_UPDATED');
    await settle();
    assert(lookups() === settled, 'Typing and unrelated task version changes must not reach GitHub');

    turn = { ...turn, id: 'next-development-turn', version: turn.version + 1, state: 'RUNNING', endedAt: null };
    task = { ...task, version: task.version + 1, mutationClaim: { kind: 'TURN', ownerId: turn.id, acquiredAt: '' } };
    emit('TURN_STARTED');
    await settle();
    assert(lookups() === settled, 'An active provider must not trigger a fresh lookup');
    task = { ...task, version: task.version + 1, developmentContinuationUnfinished: true };
    emit('DEVELOPMENT_AUTOMATION_UPDATED');
    await settle();
    assert(lookups() === settled, 'Marker changes while a provider runs must not reach GitHub');

    turn = { ...turn, version: turn.version + 1, state: 'COMPLETED', endedAt: '2026-01-01T12:01:00Z' };
    task = { ...task, version: task.version + 1, mutationClaim: null };
    emit('TURN_COMPLETED');
    await settle();
    const afterTurn = lookups();
    assert(afterTurn > settled, 'A settled latest turn must refresh the task pull requests');
    task = { ...task, version: task.version + 1, developmentContinuationUnfinished: false };
    emit('DEVELOPMENT_AUTOMATION_UPDATED');
    await settle();
    assert(lookups() > afterTurn, 'Final automation settlement without another turn must refresh the task PR list');
    assert(input.value === 'Keep this draft', 'Lookups must preserve the composer draft');

    const afterAutomation = lookups();
    for (let click = 0; click < 3; click++) {
      element<HTMLButtonElement>('[aria-label$=" the changes"], [aria-label$=" the pull request"]', host, 'The side panel toggle must exist').click();
      await settle();
    }
    assert(lookups() === afterAutomation, 'Showing and hiding the side panel must not re-read GitHub');

    // The panel is open on its last click; a re-check must refresh under it, not blank it.
    bridge.listAgentTaskPullRequests = () => new Promise<PullRequestDto[]>(() => {});
    turn = { ...turn, id: 'later-development-turn', version: turn.version + 1, endedAt: '2026-01-01T12:02:00Z' };
    emit('TURN_COMPLETED');
    await settle();
    assert(host.textContent?.includes('Checking for a pull request') !== true,
      'A later lookup must leave the answered panel alone');
    return [{ name: 'Task pull requests are looked up only on settled turns and settled automation markers' }];
  }
  catch (error) { return [{ name: 'Task pull request lookup', error: errorMessage(error) }]; }
  finally {
    dispose();
    restoreBridge();
  }
}

async function pausedPullRequestLookup(): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const restoreBridge = installPullRequestBridge(bridge);
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  const task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, mutationClaim: null };
  const turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'COMPLETED', endedAt: '2026-01-01T12:00:00Z' };
  bridge.getAgentTask = async () => task;
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    listener({ subscriptionId: 'observations', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  const pr: PullRequestDto = {
    id: 7, repo: 'acme/demo', number: 7, title: 'Existing PR', author: 'alice', htmlUrl: 'https://github.com/acme/demo/pull/7',
    createdAt: '', updatedAt: '', origin: 'AUTHORED', labels: [], labelColors: null, draft: false, viewedAt: null, reviewedAt: null,
    handledAction: null, requestedReviewers: [], ciStatus: null, additions: 1, deletions: 0, commentCount: 0,
    state: 'open', mergeable: null, mergeableState: null, headPushedAt: null, headRef: task.generatedBranch,
  };
  let remoteLookups = 0;
  bridge.listAgentTaskPullRequests = async (_taskId, _workspaceId, refresh) => {
    if (refresh !== true) return [pr];
    if (++remoteLookups === 1) throw new Error(`GitHub secondary API rate limit reached; retry after ${new Date().toISOString()}`);
    return [pr];
  };
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    for (let frame = 0; frame < 30 && remoteLookups === 0; frame++) await settle();
    assert(remoteLookups === 1, 'A settled task must check GitHub for its pull request');
    await settle();
    assert(host.querySelector('.work-head__number')?.textContent?.includes('#7') === true, 'The saved pull request must stay on screen');
    assert(!host.textContent?.includes('Could not refresh'), 'A paused background check must not show an error under its pull request');
    const lookups = (): number => remoteLookups;
    for (let wait = 0; wait < 40 && lookups() === 1; wait++) await new Promise(resolve => setTimeout(resolve, 50));
    assert(lookups() === 2, 'The check must run again once GitHub\'s pause ends');
    return [{ name: 'A paused background pull request check stays quiet and retries after the pause' }];
  }
  catch (error) { return [{ name: 'Paused pull request check', error: errorMessage(error) }]; }
  finally {
    dispose();
    restoreBridge();
  }
}


async function worktreeVersionRefresh(conflictAfterRefresh = false): Promise<{ name: string; error?: string }[]> {
  const bridge = createPreviewBridge('workspace-1');
  const event = bridge.events[0];
  assert(event.turnId !== null, 'Fixture must identify a turn');
  let task: AgentTaskDto = { ...await bridge.getAgentTask(event.taskId, 'workspace-1'), interactive: true, mutationClaim: null,
    developmentContinuationUnfinished: false };
  let turn: AgentTurnDto = { ...await bridge.getAgentTurn(event.turnId), id: event.turnId, state: 'COMPLETED', endedAt: '2026-01-01T12:00:00Z' };
  let taskReads = 0;
  let accepted = 0;
  const requests: StartAgentTurnRequest[] = [];
  bridge.getAgentTask = async () => { taskReads++; return task; };
  bridge.getAgentTurn = async () => turn;
  bridge.readAgentHistory = async () => ({ events: [event], firstSequence: event.sequence, lastSequence: event.sequence, beforeCursor: null, afterCursor: null, latestSequence: event.sequence });
  let notify: (message: AgentStreamMessage) => void = () => {};
  bridge.subscribeAgentTask = async (taskId, _after, listener) => {
    notify = listener;
    listener({ subscriptionId: 'worktree-update', taskId, kind: 'state', state: 'open' });
    return () => {};
  };
  bridge.startAgentTurn = async request => {
    requests.push(request);
    if (conflictAfterRefresh && requests.length === 1) task = { ...task, version: task.version + 1 };
    if (request.expectedTaskVersion !== task.version) throw new Error(`Task version changed: ${task.id}`);
    accepted++;
    turn = { ...turn, id: 'after-worktree-update', state: 'RUNNING', endedAt: null };
    task = { ...task, version: task.version + 1, mutationClaim: { kind: 'TURN', ownerId: turn.id, acquiredAt: '' } };
    return turn;
  };
  let sequence = event.sequence;
  const emit = () => {
    const events = parseAgentEventSequence([{ ...event, eventId: `worktree-${++sequence}`, sequence, turnId: null,
      type: 'lifecycle', payload: { phase: 'WORKTREE_UPDATED', message: 'WORKTREE_INTERNAL_REFRESH_SIGNAL' } }], sequence - 1);
    const message: AgentStreamMessage = { subscriptionId: 'worktree-update', taskId: task.id, kind: 'events', events };
    notify(message);
    return message;
  };
  const { host, root, dispose } = createFixtureRoot();
  const name = conflictAfterRefresh ? 'A racing worktree update preserves the input and requires an explicit retry'
    : 'Worktree save and run lifecycle updates refresh the version before Send without changing the draft';
  flushSync(() => root.render(<AgentTaskScreen workspaceId="workspace-1" taskId={task.id} bridge={bridge} />));
  try {
    await settle();
    const input = element<HTMLTextAreaElement>('textarea', host, 'The idle task must expose its composer');
    const draft = 'Keep this draft after saving\nthen explain the test result.';
    changeInput(input, draft); await settle();
    const initialReads = taskReads;
    task = { ...task, version: task.version + 2 };
    emit(); await settle();
    assert(taskReads > initialReads && input.value === draft, 'A background save must refresh the authoritative task and preserve the draft');
    const afterSaveReads = taskReads;
    task = { ...task, version: task.version + 1, mutationClaim: { kind: 'LOCAL_RUN', ownerId: 'run-1', acquiredAt: '' } };
    emit(); await settle();
    assert(taskReads > afterSaveReads && input.value === draft, 'A local run claim must reach the existing projection refresh');
    const afterClaimReads = taskReads;
    task = { ...task, version: task.version + 1, mutationClaim: null };
    const released = emit(); await settle();
    assert(taskReads > afterClaimReads && input.value === draft, 'Releasing a failed or completed run must preserve the draft and refresh its version');
    const afterReleaseReads = taskReads;
    notify(released); await settle();
    assert(taskReads === afterReleaseReads && requests.length === 0, 'Replayed worktree signals must neither reread nor submit the draft');
    assert(!host.textContent?.includes('WORKTREE_INTERNAL_REFRESH_SIGNAL'), 'Task-level worktree signals must stay out of the conversation');
    const send = host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]');
    assert(send !== null && !send.disabled, 'The released task must allow the retained message to be sent');
    const expectedVersion = task.version;
    send.click(); await settle();
    assert(Number(requests.length) === 1 && requests[0].expectedTaskVersion === expectedVersion && requests[0].message === draft,
      'Send must use the newly observed version and unchanged message exactly once');
    if (conflictAfterRefresh) {
      assert(Number(accepted) === 0 && input.value === draft && host.textContent?.includes('Your input is preserved; try again.') === true,
        'A newer racing mutation must preserve the draft and explain the explicit retry');
      assert(!host.textContent?.includes(`Task version changed: ${task.id}`), 'A task UUID must not be presented as a meaningful version');
      const retryVersion = task.version;
      host.querySelector<HTMLButtonElement>('button[aria-label="Send message"]')?.click(); await settle();
      assert(Number(requests.length) === 2 && requests[1].expectedTaskVersion === retryVersion && requests[1].idempotencyKey === requests[0].idempotencyKey,
        'Only another explicit Send may retry with the refreshed version and retained request identity');
    }
    assert(Number(accepted) === 1 && String(input.value) === '', 'The accepted message must clear once without duplicate submission');
    return [{ name }];
  }
  catch (error) { return [{ name, error: errorMessage(error) }]; }
  finally { dispose(); }
}
