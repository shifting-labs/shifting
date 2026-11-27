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
import { assert, button, changeInput, element, settle } from '../../fixtures/harness';
import type { Bridge, McpServerDto } from '../../types';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';
import McpServersPage from '../McpServersPage';

export async function run() {
  const workspace = workspaceFixture({ id: 'repo-a', selectedRepo: 'project' });
  let servers: McpServerDto[] = [];
  let scope: string | undefined;
  let chosen: string[] = [];
  const bridge: Partial<Bridge> = {
    // IPC hands back fresh rows on every read.
    getMcpServers: async workspaceId => { scope = workspaceId; return servers.map(row => ({ ...row })); },
    saveMcpServer: async (_id, input) => {
      servers = [{ ...input, id: 'sample', hasEnvironment: false, error: null, status: 'AUTH_REQUIRED', tools: [] }];
      return servers;
    },
    authenticateMcpServer: async () => { servers[0] = { ...servers[0], status: 'CONNECTED', tools: ['find_notes'] }; },
    // Connecting finishes in the backend after the request returns, as a real reconnect does.
    changeMcpConnection: async () => {
      servers[0] = { ...servers[0], status: 'CONNECTING', tools: [] };
      window.setTimeout(() => { servers[0] = { ...servers[0], status: 'CONNECTED', tools: ['find_notes'] }; }, 100);
      return servers;
    },
  };
  Object.defineProperty(window, 'bridge', { value: bridge, configurable: true });
  function View() {
    const [selected, select] = useState<string[]>([]);
    return <><McpServersPage workspaces={[workspace]} currentWorkspaceId={workspace.id} />
      <McpServerPicker workspaceId={workspace.id} selected={selected} disabled={false} onChange={ids => { chosen = ids; select(ids); }} /></>;
  }
  createRoot(document.body.appendChild(document.createElement('main'))).render(<View />);
  await settle();
  button('Add server').click(); await settle();
  const editor = element('dialog[open]');
  changeInput(element('input', editor), 'Notes');
  changeInput(element('input[type=url]', editor), 'https://example.com/mcp');
  await settle();
  button('Add server', editor).click(); await settle();
  assert(servers[0]?.allRepositories === false && servers[0]?.workspaceIds.join() === workspace.id, 'Selection stays private to the chosen repository');
  button('Authenticate').click(); await settle();
  assert(document.body.textContent?.includes('Connected'), 'Settings shows the completed sign-in');
  button('MCP servers, 0 selected').click(); await settle();
  const picker = element('[aria-label="MCP servers for this conversation"]');
  assert(scope === workspace.id, 'The picker asks for the current repository');
  element<HTMLInputElement>('input[type=checkbox]', picker).click(); await settle();
  assert(chosen.join() === 'sample', 'A connected server can be enabled for this conversation');
  element<HTMLInputElement>('input[type=checkbox]', picker).click(); await settle();
  assert(chosen.length === 0, 'Removing the last grant returns an explicit empty selection');

  // A failed or signed-out server is fixed from the picker, without a trip to Settings.
  const picker2 = () => element('[aria-label="MCP servers for this conversation"]');
  const reopen = async () => {
    button('MCP servers, 0 selected').click(); await settle();
    button('MCP servers, 0 selected').click(); await settle();
  };
  servers[0] = { ...servers[0], status: 'ERROR', tools: [] };
  await reopen();
  button('Retry Notes', picker2()).click();
  await waitFor(() => element<HTMLInputElement>('input[type=checkbox]', picker2()).disabled === false, 'Retry keeps reading until the server connects');
  servers[0] = { ...servers[0], status: 'AUTH_REQUIRED', tools: [] };
  await reopen();
  button('Sign in Notes', picker2()).click();
  await waitFor(() => element<HTMLInputElement>('input[type=checkbox]', picker2()).disabled === false, 'Signing in from the picker enables the server');
  document.body.click();

  // /mcp opens the same picker from either composer instead of sending the words.
  const sent: string[] = [];
  function TaskConversation() {
    const [draft, setDraft] = useState('');
    const [open, setOpen] = useState(false);
    return <ConversationComposer value={draft} onChange={setDraft} onSend={() => sent.push(draft)} onStop={() => {}} onSteer={() => {}} onQueue={() => {}}
      running={false} sending={false} disabled={false} sendEnabled steerEnabled={false} queueEnabled={false} models={[]} model={null} connection="open"
      mcp={<McpServerPicker workspaceId={workspace.id} selected={[]} onChange={() => {}} disabled={false} open={open} onOpenChange={setOpen} />}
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
  assert(conversation.querySelector('[aria-label="MCP servers for this conversation"]') !== null, '/mcp opens the task\'s MCP picker');
  assert(message.value === '' && sent.length === 0, '/mcp leaves nothing to send');
  const draft = element<HTMLTextAreaElement>('textarea[aria-label="New task"]', conversation);
  draft.focus();
  changeInput(draft, '/m'); await settle();
  assert(element('[role="option"]', conversation).textContent?.startsWith('/mcp'), 'Typing / in a new task offers /mcp');
  draft.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })); await settle();
  assert(opened === 1 && draft.value === '', '/mcp in a new task opens the picker and clears the draft');
  return true;
}

async function waitFor(condition: () => boolean, message: string) {
  for (const started = Date.now(); !condition() && Date.now() - started < 5000;) await new Promise(resolve => window.setTimeout(resolve, 50));
  assert(condition(), message);
}
