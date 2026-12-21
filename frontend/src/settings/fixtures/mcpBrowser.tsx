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
import { useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ConversationComposer } from '../../agents/AgentConversation';
import McpServerPicker from '../../agents/McpServerPicker';
import { useTaskSuggestions } from '../../agents/useTaskSuggestions';
import { assert, button, changeInput, controlTimers, element, settle, until } from '../../fixtures/harness';
import type { Bridge, McpLaneDto, McpLaneState, McpServerDto } from '../../types';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import McpServersPage from '../McpServersPage';
import { WAIT_POLL_MS } from '../mcpLanes';
import '../../index.css';
import '../../css/settings-window.css';

const LONG_NAME = 'internal-platform-observability-metrics-and-traces';
const LONG_URL = 'https://mcp.platform-tools.internal.example.com:8443/v2/internal-platform-observability-metrics-and-traces/streamable-http';
const REFUSED = `Connection refused: ${LONG_URL} (ECONNREFUSED 10.20.30.40:8443). Check that the server is running and that this Mac can reach it.`;
const TOOLS = ['search_docs', 'get_page', 'list_spaces', 'get_space', 'search_titles', 'get_children', 'get_attachments', 'get_page_history',
  'compare_versions', 'list_labels', 'find_by_label', 'get_comments'];
const ACCOUNTS: [string, string, McpLaneDto['agent']][] = [
  ['claude', 'Claude', 'CLAUDE'], ['claude-account-work', 'Claude · Work', 'CLAUDE'], ['codex', 'Codex', 'CODEX'],
  ['deepseek-key-main', 'DeepSeek · main', 'DEEPSEEK'], ['antigravity', 'Antigravity', 'ANTIGRAVITY'],
];

export async function run() {
  const workspace = workspaceFixture({ id: 'repo-a', selectedRepo: 'project' });
  let servers: McpServerDto[] = [{ id: 'observability', name: LONG_NAME, transport: 'HTTP', target: LONG_URL, args: [], auth: 'BEARER', clientId: null,
    callbackPort: null, hasEnvironment: false, hasToken: true, hasClientSecret: false, allRepositories: false, workspaceIds: [workspace.id] }];
  let savedSecret: string | undefined;
  // What each account would answer for each server; the fake agents change it as the person signs in and out.
  const states = new Map<string, McpLaneState>([['observability claude', 'FAILED'], ['observability codex', 'SIGN_IN_NEEDED']]);
  let signInFailure: string | null = null;
  const state = (serverId: string, laneId: string) => states.get(`${serverId} ${laneId}`) ?? 'CONNECTED';
  const calls: string[] = [];
  let scope: string | undefined;
  let chosen = ['removed-server'];
  const lanes = (serverIds: string[], only?: string): McpLaneDto[] => ACCOUNTS.filter(([laneId]) => only === undefined || laneId === only)
    .map(([laneId, label, agent]) => ({ laneId, label, agent, unavailable: null, servers: serverIds.map(serverId => {
      const found = agent === 'ANTIGRAVITY' ? 'UNKNOWN' : state(serverId, laneId);
      return { serverId, state: found, detail: found === 'FAILED' ? REFUSED : found === 'SIGN_IN_NEEDED' ? signInFailure : null, tools: found === 'CONNECTED' ? TOOLS : [] };
    }) }));
  const bridge: Partial<Bridge> = {
    // IPC hands back fresh rows on every read.
    getMcpServers: async workspaceId => { scope = workspaceId; return servers.map(row => ({ ...row })); },
    saveMcpServer: async (_id, { clientSecret, ...input }) => {
      savedSecret = clientSecret;
      servers = [...servers, { ...input, id: 'docs', hasEnvironment: false, hasToken: false, hasClientSecret: clientSecret !== undefined }];
      states.set('docs claude', 'SIGN_IN_NEEDED');
      return servers;
    },
    removeMcpServer: async id => { calls.push(`remove ${id}`); servers = servers.filter(server => server.id !== id); return servers; },
    getMcpLanes: async (serverIds, laneId) => lanes(serverIds ?? servers.map(server => server.id), laneId),
    signInMcpServer: async (serverId, laneId) => { calls.push(`sign in ${serverId} ${laneId}`); states.set(`${serverId} ${laneId}`, 'WAITING'); },
    cancelMcpSignIn: async (serverId, laneId) => { states.set(`${serverId} ${laneId}`, 'SIGN_IN_NEEDED'); return lanes([serverId], laneId); },
    signOutMcpServer: async (serverId, laneId) => { calls.push(`sign out ${serverId} ${laneId}`); states.set(`${serverId} ${laneId}`, 'SIGN_IN_NEEDED'); return lanes([serverId], laneId); },
  };
  Object.defineProperty(window, 'bridge', { value: bridge, configurable: true });
  const noSideways = (what: string) => assert(document.documentElement.scrollWidth <= document.documentElement.clientWidth, `${what} fits without scrolling sideways`);

  createRoot(document.body.appendChild(document.createElement('main'))).render(<McpServersPage workspaces={[workspace]} currentWorkspaceId={workspace.id} />);
  await until(() => document.querySelector('.mcp-chip') !== null, 'The list shows each server\'s answers from the agents');
  const chips = [...document.querySelectorAll('.mcp-chip')].map(chip => chip.getAttribute('title'));
  assert(chips.join('|') === `2 accounts connected|Codex needs a sign-in|Claude: ${REFUSED}|Antigravity: not checked yet`, `Chips sum up the accounts: ${chips.join('|')}`);
  noSideways('A long server name and address');

  // A new server opens on its own page, where each account signs in by itself.
  button('Add server').click(); await settle();
  let editor = element('dialog[open]');
  changeInput(element('input', editor), 'docs-search');
  changeInput(element('input[type=url]', editor), 'https://mcp.example.com/docs/mcp');
  button('Advanced', editor).click(); await settle();
  const secret = element<HTMLInputElement>('input[type=password]', editor);
  assert(secret.disabled, 'A client secret waits for the client ID it belongs to');
  changeInput(element('input.is-mono', editor), 'registered-client');
  await settle();
  changeInput(secret, 'client-secret-value');
  await settle();
  button('Add server', editor).click();
  await until(() => document.querySelector('h1')?.textContent === 'docs-search', 'Adding a server opens its page');
  assert(servers[1].allRepositories && servers[1].auth === 'OAUTH', 'A new server signs in through the browser and serves every repository');
  assert(savedSecret === 'client-secret-value' && servers[1].clientId === 'registered-client', 'The client secret is sent with its client ID');
  assert(document.body.textContent?.includes('Client secretSaved') === true, 'The server page says a client secret is saved, never what it is');
  await until(() => document.body.textContent?.includes('Sign-in needed') === true, 'Each account says whether it needs a sign-in');
  assert(document.body.textContent?.includes('Not supported'), 'Antigravity cannot sign in through the browser');
  const timers = controlTimers(WAIT_POLL_MS);
  try {
    button('Sign in Claude').click();
    await until(() => document.body.textContent?.includes('Waiting for the browser') === true, 'A sign-in waits for the browser');
    assert(calls.includes('sign in docs claude'), 'Sign in asks the account\'s own agent');
    states.set('docs claude', 'SIGN_IN_NEEDED');
    timers.tick(); await settle();
    timers.tick();
    await until(() => document.querySelector('button[aria-label="Sign in Claude"]') !== null, 'An unsaved sign-in stops polling after one retry');
    button('Sign in Claude').click();
    await until(() => document.body.textContent?.includes('Waiting for the browser') === true, 'Sign-in can be started again');
    states.set('docs claude', 'CONNECTED');
    timers.tick();
    await until(() => document.querySelector('button[aria-label="Sign out Claude"]') !== null, 'The page notices when the browser sign-in finishes');
  }
  finally { timers.restore(); }
  button('12 tools').click(); await settle();
  assert(document.querySelectorAll('.mcp-tool').length === 12, 'The tools fold open');
  button('Sign out Claude').click();
  await until(() => calls.includes('sign out docs claude') && document.querySelector('button[aria-label="Sign in Claude"]') !== null, 'Sign out asks the agent');

  // The server whose agent failed: its reason stays on one line, and Reconnect asks again.
  button('MCP servers').click(); await settle();
  const failing = [...document.querySelectorAll<HTMLButtonElement>('.mcp-row')].find(row => row.textContent?.includes(LONG_NAME));
  assert(failing !== undefined, 'The list keeps the long server');
  failing.click(); await settle();
  assert(document.body.textContent?.includes(REFUSED), 'The failure reason is shown');
  noSideways('A long failure reason');
  states.set('observability claude', 'CONNECTED');
  button('Reconnect Claude').click();
  await until(() => document.querySelector('button[aria-label="Reconnect Claude"]') === null, 'Reconnect checks the account again');
  assert(!document.querySelector('button[aria-label="Sign out Claude"]'), 'A header-token server has no sign-in to sign out of');
  button('Edit').click(); await settle();
  editor = element('dialog[open]');
  assert(editor.textContent?.includes('Saved. Enter a new one to replace it.'), 'Edit keeps the saved token');
  button('Cancel', editor).click(); await settle();
  button('Remove').click(); await settle();
  button('Remove server', element('dialog[open]')).click();
  await until(() => calls.includes('remove observability') && document.querySelector('h1')?.textContent === 'MCP servers', 'Remove goes back to the list');

  // The composer shows only what the task's account can use.
  const picks = document.body.appendChild(document.createElement('section'));
  function Picker() {
    const [selected, select] = useState(chosen);
    return <McpServerPicker workspaceId={workspace.id} laneId="codex" selected={selected} disabled={false} onChange={ids => { chosen = ids; select(ids); }} />;
  }
  createRoot(picks).render(<Picker />);
  await settle();
  button('MCP servers, 1 selected', picks).click();
  await until(() => picks.querySelector('.agt-mcp-state .is-spin') === null && picks.querySelector('.agt-mcp-pick') !== null, 'The picker asks the task\'s account');
  const picker = element('[aria-label="MCP servers for this task"]', picks);
  assert(scope === workspace.id, 'The picker asks for the current repository');
  assert(picker.textContent?.includes('Codex') && picker.textContent.includes('12 tools'), 'The picker names the account and its tools');
  element<HTMLInputElement>('input[type=checkbox]', picker).click(); await settle();
  assert(chosen.join() === 'removed-server,docs', 'Picking a server preserves the existing selection');
  button('Clear unavailable selections', picker).click(); await settle();
  assert(chosen.join() === 'docs', 'Clearing unavailable selections keeps the connected server');
  element<HTMLInputElement>('input[type=checkbox]', picker).click(); await settle();
  assert(chosen.length === 0, 'Removing the last pick returns an explicit empty selection');
  document.body.click();

  const claude = document.body.appendChild(document.createElement('section'));
  createRoot(claude).render(<McpServerPicker workspaceId={workspace.id} laneId="claude" selected={[]} onChange={ids => { chosen = ids; }} disabled={false} />);
  await settle();
  const polling = controlTimers(WAIT_POLL_MS);
  try {
    button('MCP servers, 0 selected', claude).click();
    await until(() => claude.querySelector('[aria-label="Sign in docs-search"]') !== null, 'Claude needs to sign in from the composer');
    button('Sign in docs-search', claude).click();
    await until(() => claude.textContent?.includes('Waiting') === true, 'The picker waits for Claude');
    states.set('docs claude', 'SIGN_IN_NEEDED');
    signInFailure = 'Claude could not sign in to docs-search: client authentication failed';
    window.dispatchEvent(new Event('focus'));
    await until(() => claude.textContent?.includes('client authentication failed') === true, 'The picker shows why Claude could not finish after the browser returned');
    const check = element<HTMLInputElement>('input[type=checkbox]', claude);
    assert(check.disabled, 'A browser callback alone does not make the server usable');

    button('Sign in docs-search', claude).click();
    await until(() => claude.textContent?.includes('Waiting') === true, 'Retry starts a new sign-in');
    window.dispatchEvent(new Event('focus'));
    await settle();
    assert(check.disabled && !claude.textContent?.includes('client authentication failed'), 'The previous failure clears while Claude finishes');
    signInFailure = null;
    states.set('docs claude', 'SIGN_IN_NEEDED');
    polling.tick(); await settle();
    assert(claude.textContent?.includes('Waiting'), 'One fresh process missing the sign-in does not end the browser poll');
    states.set('docs claude', 'CONNECTED');
    polling.tick();
    await until(() => claude.textContent?.includes('12 tools') === true, 'The open picker finds the tools after the browser closes');
    check.click(); await settle();
    assert(chosen.join() === 'docs', 'The signed-in server can be selected without reopening the composer');
  }
  finally { polling.restore(); }

  // /mcp opens the same picker from either composer instead of sending the words.
  const sent: string[] = [];
  function TaskConversation() {
    const [draft, setDraft] = useState('');
    const [open, setOpen] = useState(false);
    return <ConversationComposer value={draft} onChange={setDraft} onSend={() => sent.push(draft)} onStop={() => {}} onSteer={() => {}} onQueue={() => {}}
      running={false} sending={false} disabled={false} sendEnabled steerEnabled={false} queueEnabled={false} models={[]} model={null} connection="open"
      mcp={<McpServerPicker workspaceId={workspace.id} laneId="codex" selected={[]} onChange={() => {}} disabled={false} open={open} onOpenChange={setOpen} />}
      onOpenMcp={() => setOpen(true)} />;
  }
  let opened = 0;
  function NewTask() {
    const [draft, setDraft] = useState('');
    const input = useRef<HTMLTextAreaElement>(null);
    const suggestions = useTaskSuggestions({ draft, onDraftChange: setDraft, workspaceId: workspace.id, inputRef: input, disabled: false, backport: false,
      artifacts: false, onOpenMcp: () => { opened += 1; } });
    return <div>{suggestions.list}<textarea aria-label="New task" ref={input} value={draft} {...suggestions.inputProps} /></div>;
  }
  const conversation = document.body.appendChild(document.createElement('section'));
  createRoot(conversation).render(<><TaskConversation /><NewTask /></>);
  await settle();
  const message = element<HTMLTextAreaElement>('textarea[aria-label="Message the agent"]', conversation);
  message.focus();
  changeInput(message, '/m'); await settle();
  assert(element('[role="option"]', conversation).textContent?.startsWith('/mcp'), 'Typing / in a task offers /mcp');
  message.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })); await settle();
  assert(conversation.querySelector('[aria-label="MCP servers for this task"]') !== null, '/mcp opens the task\'s MCP picker');
  assert(message.value === '' && sent.length === 0, '/mcp leaves nothing to send');
  const draft = element<HTMLTextAreaElement>('textarea[aria-label="New task"]', conversation);
  draft.focus();
  changeInput(draft, '/m'); await settle();
  assert(element('[role="option"]', conversation).textContent?.startsWith('/mcp'), 'Typing / in a new task offers /mcp');
  draft.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })); await settle();
  assert(opened === 1 && draft.value === '', '/mcp in a new task opens the picker and clears the draft');
  return true;
}
