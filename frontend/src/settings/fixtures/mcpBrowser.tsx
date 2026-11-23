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
import { useState } from 'react';
import { createRoot } from 'react-dom/client';
import McpServerPicker from '../../agents/McpServerPicker';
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

  return true;
}

async function waitFor(condition: () => boolean, message: string) {
  for (const started = Date.now(); !condition() && Date.now() - started < 5000;) await new Promise(resolve => window.setTimeout(resolve, 50));
  assert(condition(), message);
}
