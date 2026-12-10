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
import { assert, button, runScenarios, settle, until } from '../../fixtures/harness';
import type { Bridge, McpLaneDto, ModelSettingsDto, SlackAgentDto, SlackViewDto, SlackWorkspaceDto } from '../../types';
import { NO_AGENT_CAPABILITIES } from '../../agents/capabilities';
import { SlackConnections } from '../SlackConnections';
import '../../css/base.css';

const MESSAGES: SlackAgentDto = { laneId: 'claude', label: 'Claude', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
const PLATFORM: SlackWorkspaceDto = { serverId: 'slack-1', profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' }, groups: ['@platform-team'],
  agent: MESSAGES, on: true, codex: false };
const PARTNER: SlackWorkspaceDto = { serverId: 'slack-2', profile: { userId: 'U0SAM2', name: 'Sam Rivera', workspace: 'Partner Co' }, groups: [],
  agent: MESSAGES, on: true, codex: false };
const VIEW: SlackViewDto = { laneId: 'claude', laneLabel: 'Claude', claude: true, shown: true, workspaces: [], checkedAt: null };

const provider = (id: string, label: string, models: string[][]) => ({
  id, label, readiness: 'READY' as const, version: '1', diagnostic: '', capabilities: NO_AGENT_CAPABILITIES,
  models: models.map(([model, name]) => ({ id: model, name, description: '', efforts: ['low', 'high'], defaultEffort: 'high' })),
  selectedModel: models[0][0], selectedEffort: 'high',
});
const MODELS: ModelSettingsDto = {
  checkedAt: '2026-12-10T01:00:00Z',
  agents: [],
  providers: [provider('claude', 'Claude', [['haiku', 'Haiku'], ['sonnet', 'Sonnet']]), provider('claude-account-work', 'Claude · Work', [['sonnet', 'Sonnet']]),
    provider('codex', 'Codex', [['gpt-6', 'GPT-6']])],
  apiKeys: [], keyProviders: [],
};

function lanes(serverIds: string[], laneId: string): McpLaneDto[] {
  return [{ laneId, label: laneId, agent: 'CLAUDE', unavailable: null, servers: serverIds.map(serverId => ({ serverId, state: 'CONNECTED' as const, detail: null, tools: [] })) }];
}

const CODEX: SlackAgentDto = { laneId: 'codex', label: 'Codex', model: 'gpt-6', modelLabel: 'GPT-6', explicit: true, claude: false };

type Calls = { added: number; signIns: string[]; agents: unknown[][]; switches: unknown[][]; removed: number; shows: boolean[]; codex: unknown[]; codexReady: boolean };

function mount(start: SlackViewDto) {
  let view = start;
  const calls: Calls = { added: 0, signIns: [], agents: [], switches: [], removed: 0, shows: [], codex: [], codexReady: false };
  const change = (next: SlackViewDto) => { view = next; return Promise.resolve(next); };
  const workspace = (serverId: string, update: Partial<SlackWorkspaceDto>) =>
    ({ ...view, workspaces: view.workspaces.map(entry => entry.serverId === serverId ? { ...entry, ...update } : entry) });
  window.bridge = {
    getSlack: () => Promise.resolve(view),
    getModelSettings: () => Promise.resolve(MODELS),
    getMcpLanes: (serverIds?: string[], laneId?: string) => Promise.resolve(lanes(serverIds ?? [], laneId ?? 'claude')),
    // A Codex workspace reads who the user is through the Slack app, which fails until the Codex app connected it.
    readSlackProfile: (serverId: string) => !serverId.startsWith('codex-') ? Promise.resolve(view)
      : calls.codexReady ? change(workspace(serverId, { profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' } }))
        : Promise.reject(new Error('Slack could not be read: Slack returned nothing')),
    addSlackCodexWorkspace: (agent: { configId: string; model: string }) => {
      calls.codex.push(agent);
      return change({ ...view, workspaces: [...view.workspaces, { serverId: 'codex-slack-1', profile: null, groups: [], agent: CODEX, on: true, codex: true }] });
    },
    addSlackWorkspace: () => {
      calls.added++;
      return change({ ...view, workspaces: [...view.workspaces, { serverId: 'slack-1', profile: null, groups: [], agent: MESSAGES, on: true, codex: false }] });
    },
    signInMcpServer: (serverId: string, laneId: string) => { calls.signIns.push(`${serverId} ${laneId}`); return Promise.resolve(); },
    chooseSlackAgent: (serverId: string, agent: { configId: string; model: string } | null) => {
      calls.agents.push([serverId, agent]);
      return change(workspace(serverId, { agent: agent === null ? MESSAGES
        : { laneId: agent.configId, label: 'Claude · Work', model: agent.model, modelLabel: 'Sonnet', explicit: true, claude: true } }));
    },
    turnSlackWorkspace: (serverId: string, on: boolean) => { calls.switches.push([serverId, on]); return change(workspace(serverId, { on })); },
    removeSlack: () => { calls.removed++; return change({ ...view, workspaces: [] }); },
    showSlack: (shown: boolean) => { calls.shows.push(shown); return change({ ...view, shown }); },
    saveSlackGroups: (serverId: string, groups: string[]) => change(workspace(serverId, { groups })),
  } as unknown as Bridge;
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<SlackConnections onOpenModels={() => {}} />));
  return { host, calls, dispose };
}

let current: { dispose: () => void } | null = null;

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['Add Slack makes the first workspace and starts its sign-in', async () => {
      const { host, calls } = current = mount(VIEW);
      await until(() => host.textContent?.includes('Slack is not added') === true, 'Slack starts out not added');
      button('Add Slack', host).click();
      await until(() => calls.signIns.length === 1, 'The sign-in starts');
      assert(calls.added === 1 && calls.signIns[0] === 'slack-1 claude', 'The new workspace signs in with the Messages account');
    }],
    ['each workspace picks a Claude agent and can be switched off', async () => {
      const { host, calls } = current = mount({ ...VIEW, workspaces: [PLATFORM, PARTNER] });
      await until(() => host.textContent?.includes('Signed in as Sam Rivera') === true, 'Each workspace shows who is signed in');
      assert(host.textContent?.includes('Partner Co · with Claude') === true, 'The row names the agent');
      button('Agent for Partner Co', host).click(); await settle();
      const options = [...document.querySelectorAll<HTMLButtonElement>('[role="option"]')];
      assert(options.some(option => option.textContent?.includes('Default')), 'Default is offered');
      assert(!options.some(option => option.textContent?.includes('GPT-6')), 'Only Claude accounts are offered');
      const work = options.find(option => option.textContent?.includes('Sonnet') && option.textContent.includes('Work'));
      assert(work !== undefined, 'Another Claude account is offered'); work.click();
      await until(() => calls.agents.length === 1, 'The choice is saved');
      assert(JSON.stringify(calls.agents[0]) === JSON.stringify(['slack-2', { configId: 'claude-account-work', model: 'sonnet' }]), 'The chosen account and model are saved');
      await until(() => button('Agent for Partner Co', host).textContent?.includes('Sonnet · Claude · Work') === true, 'The pill names the new agent');
      button('Check Platform Co for messages', host).click();
      await until(() => calls.switches.length === 1, 'The switch is saved');
      assert(JSON.stringify(calls.switches[0]) === JSON.stringify(['slack-1', false]), 'Platform Co is switched off');
      await until(() => host.textContent?.includes('Off · Platform Co') === true, 'The row says the workspace is off');
    }],
    ['Remove asks first, then removes every workspace', async () => {
      const { host, calls } = current = mount({ ...VIEW, workspaces: [PLATFORM] });
      await until(() => host.textContent?.includes('Remove Slack') === true, 'Remove is offered');
      button('Remove', host).click(); await settle();
      const removed = () => calls.removed;
      assert(removed() === 0, 'Nothing is removed before the confirmation');
      const confirm = [...document.querySelectorAll<HTMLButtonElement>('.sh-confirm-dialog button')].find(entry => entry.textContent?.trim() === 'Remove');
      assert(confirm !== undefined, 'The confirmation names the action'); confirm.click();
      await until(() => host.textContent?.includes('Slack is not added') === true, 'Slack is gone');
      assert(removed() === 1, 'Every workspace is removed once');
    }],
    ['Show Slack hides Slack and shows it again without a sign-in', async () => {
      const { host, calls } = current = mount({ ...VIEW, workspaces: [PLATFORM] });
      await until(() => host.textContent?.includes('Slack is in the left column') === true, 'Slack shows');
      button('Show Slack', host).click();
      await until(() => host.textContent?.includes('You stay signed in') === true, 'Hidden says the sign-ins stay');
      assert(host.textContent?.includes('Signed in as Sam Rivera') === true, 'The workspace stays signed in');
      button('Show Slack', host).click();
      await until(() => calls.shows.length === 2, 'Both changes are saved');
      assert(JSON.stringify(calls.shows) === JSON.stringify([false, true]), 'Hidden, then shown');
      assert(calls.signIns.length === 0 && calls.removed === 0, 'Nothing signs in or is removed');
    }],
    ['Add with Codex reads Slack through the Codex app and says when Slack is not connected there', async () => {
      const { host, calls } = current = mount(VIEW);
      await until(() => host.textContent?.includes('Slack is not added') === true, 'Slack starts out not added');
      button('Add with Codex', host).click();
      await until(() => calls.codex.length === 1, 'The Codex workspace is added');
      assert(JSON.stringify(calls.codex[0]) === JSON.stringify({ configId: 'codex', model: 'gpt-6' }), 'It uses the Codex account');
      await until(() => host.textContent?.includes('Slack is not connected in Codex') === true, 'The row says Slack is not connected in Codex');
      assert(host.querySelector('.setw-error') === null, 'The failed read shows on the row, not over the page');
      assert(calls.signIns.length === 0, 'Nothing signs in here');
      calls.codexReady = true;
      button('Try again', host).click();
      await until(() => host.textContent?.includes('Signed in as Sam Rivera') === true, 'The row names who is signed in');
      assert(host.textContent?.includes('with Codex · Slack app in Codex') === true, 'The row says it goes through the Codex app');
      assert(!host.textContent?.includes('Add with Codex'), 'The one Codex account already reaches a workspace');
      button('Agent for Slack', host).click(); await settle();
      const options = [...document.querySelectorAll<HTMLButtonElement>('[role="option"]')];
      assert(options.some(option => option.textContent?.includes('GPT-6')), 'Codex models are offered');
      assert(!options.some(option => option.textContent?.includes('Default') || option.textContent?.includes('Haiku')), 'Only Codex accounts are offered');
    }],
  ], () => { current?.dispose(); current = null; });
}
