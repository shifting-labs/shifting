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
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { assert, button, element, runScenarios, settle } from '../../fixtures/harness';
import type { Bridge, ModelSettingsDto } from '../../types';
import { PullRequestWorkspaceProvider } from '../../pulls/PullRequestWorkspace';
import { settingsRoute } from '../../settings/routes';
import { AgentHomeView } from '../AgentHome';
import { AgentTaskList, type TaskComposerProps } from '../AgentTasksView';
import { NO_AGENT_CAPABILITIES } from '../capabilities';
import { AgentAvailabilityProvider, useAgentAvailability } from '../availability';
import ProviderSignInDialog, { type SignInBridge } from '../ProviderSignInDialog';

async function readinessAndScope() {
  const { host, root, dispose } = createFixtureRoot();
  let reads = 0;
  let probes = 0;
  let settings: ModelSettingsDto = {
    agents: ['DEVELOPMENT', 'REVIEW'].map(type => ({ type: type as 'DEVELOPMENT' | 'REVIEW', explicit: true, configId: 'codex', label: 'Codex', model: 'sol', modelLabel: 'Sol' })),
    providers: [{ id: 'codex', label: 'Codex', readiness: 'CLI_MISSING', diagnostic: '', selectedModel: 'sol', selectedEffort: '',
      capabilities: { ...NO_AGENT_CAPABILITIES, permissionPolicies: ['AUTO'] }, models: [{ id: 'sol', name: 'Sol', description: '', efforts: [] }] }],
    apiKeys: [], keyProviders: [],
  };
  window.bridge = {
    getModelSettings: async () => { reads += 1; return settings; },
    refreshModelSettings: async () => { probes += 1; return settings; },
  } as Pick<Bridge, 'getModelSettings' | 'refreshModelSettings'> as Bridge;
  function Actions({ workspaceId }: { workspaceId?: string }) {
    const availability = useAgentAvailability(workspaceId);
    return <section data-scope={workspaceId ?? 'global'}>{availability.development && <button>Start development</button>}<span>Saved task history</span></section>;
  }
  try {
    flushSync(() => root.render(<AgentAvailabilityProvider><Actions /><Actions workspaceId="work" /></AgentAvailabilityProvider>));
    assert(host.querySelector('button') === null, 'New actions must stay hidden before readiness loads');
    await settle();
    assert(probes === 1 && host.querySelector('button') === null, 'Missing CLI must hide new actions after one startup check');
    settings = { ...settings, providers: [{ ...settings.providers[0], readiness: 'READY' }] };
    window.dispatchEvent(new Event('shifting:models-changed'));
    await settle();
    assert(host.querySelectorAll('button').length === 2, 'Saving a usable agent must unlock global and workspace actions');
    settings = { ...settings, providers: [{ ...settings.providers[0], workspaceId: 'work' }] };
    window.dispatchEvent(new Event('shifting:models-changed'));
    await settle();
    assert(host.querySelector('[data-scope="global"] button') === null && host.querySelector('[data-scope="work"] button') !== null,
      'Repository-only accounts must not unlock global features');
    settings = { ...settings, providers: [{ ...settings.providers[0], readiness: 'AUTHENTICATION_REQUIRED' }] };
    const beforeFocus = reads;
    window.dispatchEvent(new Event('focus'));
    await settle();
    assert(reads > beforeFocus && probes === 1, 'Focus must reread readiness without repeating expensive CLI checks');
    assert(host.querySelector('button') === null && host.textContent?.includes('Saved task history'), 'Lost authentication hides starts and preserves history');
    const failed: ModelSettingsDto = { ...settings, providers: [{ ...settings.providers[0], workspaceId: null, readiness: 'TEMPORARILY_UNAVAILABLE' }] };
    settings = failed;
    const beforeRecheck = probes;
    window.bridge.refreshModelSettings = async () => { probes += 1; return { ...failed, providers: [{ ...failed.providers[0], readiness: 'READY' }] }; };
    window.dispatchEvent(new Event('focus'));
    await settle();
    assert(probes - beforeRecheck === 2 && host.querySelectorAll('button').length === 2,
      'A check that failed must be run again for each scope, so a slow CLI at startup does not block starts until Settings opens');
  }
  finally { dispose(); }
}

async function workspaceComposers() {
  const { host, root, dispose } = createFixtureRoot();
  let settings: ModelSettingsDto = { agents: [], providers: [], apiKeys: [], keyProviders: [] };
  let fail = false;
  window.bridge = {
    getModelSettings: async () => { if (fail) throw new Error('Unavailable'); return settings; },
    refreshModelSettings: async () => settings,
    getLinkedWorkspaceWork: async () => [],
  } as Pick<Bridge, 'getModelSettings' | 'refreshModelSettings' | 'getLinkedWorkspaceWork'> as Bridge;
  const composer: TaskComposerProps = {
    workspaceId: 'work', laneId: 'codex', providers: [], models: [], selection: null, draft: '', blocker: null,
    onDraftChange: () => {}, onSelectProvider: () => {}, onSelectModel: () => {}, onCreate: () => {},
  };
  const repository = 'group/subgroup/repository';
  const server = { provider: 'GITLAB' as const, webBaseUrl: 'https://gitlab.example.com', apiBaseUrl: 'https://gitlab.example.com/api/v4' };
  const notices = () => [...host.querySelectorAll<HTMLAnchorElement>('.agt-dock a')].filter(link => link.getAttribute('href') === settingsRoute('ws-agents', 'work'));
  try {
    flushSync(() => root.render(<AgentAvailabilityProvider><PullRequestWorkspaceProvider workspaceId="work" server={server} repository={repository}>
      <AgentHomeView {...composer} repository={repository} tasks={[]} onOpenTask={() => {}} onOpenReview={() => {}} onShowAll={() => {}} />
      <AgentTaskList {...composer} repository={repository} tasks={[]} loading={false} error={null} onOpenTask={() => {}} />
    </PullRequestWorkspaceProvider></AgentAvailabilityProvider>));
    await settle();
    assert(notices().length === 2 && host.querySelector('textarea') === null, 'Home and Tasks explain agent setup and link to this workspace settings');
    assert(host.querySelector('.agt-start') === null, 'Unavailable agents do not offer task suggestions');

    settings = { ...settings, providers: [{ id: 'codex', label: 'Codex', readiness: 'READY', diagnostic: '', selectedModel: 'sol', selectedEffort: '',
      capabilities: { ...NO_AGENT_CAPABILITIES, permissionPolicies: ['AUTO'] }, models: [{ id: 'sol', name: 'Sol', description: '', efforts: [] }] }] };
    window.dispatchEvent(new Event('shifting:models-changed'));
    await settle();
    assert(host.querySelectorAll('textarea[aria-label="Describe a task"]').length === 2 && notices().length === 0,
      'Both composers appear once the workspace has a usable agent');

    fail = true;
    window.dispatchEvent(new Event('focus'));
    await settle();
    assert(notices().length === 2 && host.querySelector('textarea') === null, 'A catalog failure leaves an actionable setup link instead of an empty dock');
  }
  finally { dispose(); }
}

async function cancelSignIn() {
  for (const opening of [true, false]) {
    const view = createFixtureRoot();
    const ready = Promise.withResolvers<{ terminalId: string; scrollback: string }>();
    const canceled: string[] = [];
    let detached = false;
    const bridge: SignInBridge = {
      openProviderSignIn: () => ready.promise,
      openProviderInstall: () => ready.promise,
      cancelProviderSignIn: async laneId => { canceled.push(laneId); },
      writeReviewTerminal: () => {}, resizeReviewTerminal: () => {},
      onReviewTerminalEvent: () => () => { detached = true; },
      openInAppBrowser: async () => undefined,
    };
    const SignIn = () => {
      const [open, setOpen] = useState(true);
      return open ? <ProviderSignInDialog laneId="claude" providerName="Claude" bridge={bridge} onClose={() => setOpen(false)} /> : null;
    };
    try {
      flushSync(() => view.root.render(<SignIn />));
      await settle();
      if (!opening) {
        ready.resolve({ terminalId: 'login', scrollback: '' });
        await settle();
        element<HTMLDialogElement>('dialog', view.host).dispatchEvent(new Event('cancel', { cancelable: true }));
      }
      else button('Cancel', view.host).click();
      await settle();
      assert(canceled.join() === 'claude' && detached && view.host.querySelector('dialog') === null,
        'Cancel and Escape stop the lane sign-in and detach the terminal, even while it is opening');
      ready.resolve({ terminalId: 'login', scrollback: '' });
      await settle();
      assert(view.host.querySelector('dialog') === null && canceled.length === 1, 'A late launch must not reopen the canceled dialog');
    }
    finally { view.dispose(); }
  }
}

async function signInLink() {
  const view = createFixtureRoot();
  const opened: string[] = [];
  const link = `https://accounts.example.com/o/oauth2/auth?client_id=${'c'.repeat(180)}&state=abc`;
  const bridge: SignInBridge = {
    openProviderSignIn: async () => ({ terminalId: 'login', scrollback: `Open this link in a browser:\r\n\r\n  ${link}\r\n\r\nThen paste the code: ` }),
    openProviderInstall: async () => ({ terminalId: 'login', scrollback: '' }),
    cancelProviderSignIn: async () => undefined,
    writeReviewTerminal: () => {}, resizeReviewTerminal: () => {}, onReviewTerminalEvent: () => () => {},
    openInAppBrowser: async url => { opened.push(url); },
  };
  try {
    flushSync(() => view.root.render(<ProviderSignInDialog laneId="antigravity" providerName="Antigravity" bridge={bridge} onClose={() => {}} />));
    await settle();
    const screen = element<HTMLElement>('.xterm-screen', view.host);
    const rows = [...view.host.querySelectorAll('.xterm-rows > div')];
    const first = rows.findIndex(row => row.textContent?.includes('https://accounts'));
    assert(first >= 0 && rows[first + 1]?.textContent?.startsWith('c') === true, 'The sign-in link wraps onto the next row');
    const box = screen.getBoundingClientRect();
    const cell = { width: box.width / (rows[first].textContent ?? '').length, height: box.height / rows.length };
    // A click on the wrapped part, far from where the address starts.
    const at = { clientX: box.left + cell.width * 10.5, clientY: box.top + cell.height * (first + 1.5), bubbles: true, button: 0 };
    screen.dispatchEvent(new MouseEvent('mousemove', at));
    await settle();
    for (const type of ['mousedown', 'mouseup', 'click']) screen.dispatchEvent(new MouseEvent(type, at));
    await settle();
    assert(opened.join('\n') === link, `Clicking a wrapped link opens the whole address in Shifting; opened ${JSON.stringify(opened)}`);
  }
  finally { view.dispose(); }
}

export async function run() {
  return runScenarios([
    ['Readiness changes and scope preserve history and gate new work', readinessAndScope],
    ['GitLab workspace Home and Tasks explain unavailable composers', workspaceComposers],
    ['Cancel and Escape stop pending and active provider sign-ins', cancelSignIn],
    ['A link in the sign-in terminal opens in Shifting when clicked', signInLink],
  ]);
}
