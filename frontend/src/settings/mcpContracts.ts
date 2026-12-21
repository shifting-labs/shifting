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
import { flag, list, object, oneOf, optionalCount, optionalText, text } from '../pulls/wireParse';
import type { McpLaneDto, McpServerDto } from '../types';

export function mcpServerId(value: unknown): string {
  if (typeof value !== 'string' || !/^[a-zA-Z0-9_-]+$/.test(value)) throw new Error('Invalid MCP server ID');
  return value;
}

export function mcpLaneId(value: unknown): string {
  if (typeof value !== 'string' || !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(value)) throw new Error('Invalid agent account');
  return value;
}

export function mcpAuthorizationUrl(value: unknown): string {
  const url = new URL(text(object(value).authorizationUrl, 'MCP sign-in URL'));
  const local = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
  if ((url.protocol !== 'https:' && !(local && url.protocol === 'http:')) || url.username || url.password) {
    throw new Error('The MCP server returned an invalid sign-in URL.');
  }
  return url.href;
}

/** One argument per line; blank lines and stray edge spaces from the text box are not arguments. */
export function mcpArguments(text: string): string[] {
  return text.split('\n').map(line => line.trim()).filter(line => line !== '');
}

/** One NAME=value per line; the value may itself contain = signs. */
export function mcpEnvironment(text: string): Record<string, string> {
  const environment: Record<string, string> = {};
  for (const line of text.split('\n').map(entry => entry.trim()).filter(entry => entry !== '')) {
    const split = line.indexOf('=');
    const name = line.slice(0, split);
    if (split < 1 || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) throw new Error(`Enter "${line.slice(0, 40)}" as NAME=value.`);
    environment[name] = line.slice(split + 1);
  }
  return environment;
}

function strings(value: unknown, field: string) {
  return list(value, field).map(item => text(item, field));
}

export function parseMcpServers(value: unknown): McpServerDto[] {
  return list(value, 'MCP servers').map(entry => {
    const row = object(entry, 'MCP server');
    return {
      id: mcpServerId(row.id), name: text(row.name, 'name'), target: text(row.target, 'target'),
      transport: oneOf(row.transport, ['HTTP', 'STDIO'] as const, 'transport'), args: strings(row.args, 'args'),
      auth: oneOf(row.auth, ['NONE', 'BEARER', 'OAUTH'] as const, 'authentication'), clientId: optionalText(row.clientId, 'client ID'),
      callbackPort: optionalCount(row.callbackPort, 'callback port'),
      hasEnvironment: flag(row.hasEnvironment, 'saved environment'), hasToken: flag(row.hasToken, 'saved token'),
      hasClientSecret: flag(row.hasClientSecret, 'saved client secret'),
      allRepositories: flag(row.allRepositories, 'all repositories'), workspaceIds: strings(row.workspaceIds, 'workspaces'),
    };
  });
}

export function parseMcpLanes(value: unknown): McpLaneDto[] {
  return list(value, 'MCP accounts').map(entry => {
    const row = object(entry, 'MCP account');
    return {
      laneId: mcpLaneId(row.laneId), label: text(row.label, 'account'), agent: oneOf(row.agent, ['CLAUDE', 'CODEX', 'DEEPSEEK', 'ANTIGRAVITY'] as const, 'agent'),
      unavailable: optionalText(row.unavailable, 'unavailable'),
      servers: list(row.servers, 'servers').map(item => {
        const server = object(item, 'server');
        return {
          serverId: mcpServerId(server.serverId), state: oneOf(server.state, ['CONNECTED', 'SIGN_IN_NEEDED', 'WAITING', 'FAILED', 'UNKNOWN'] as const, 'state'),
          detail: optionalText(server.detail, 'detail'), tools: strings(server.tools, 'tools'),
        };
      }),
    };
  });
}
