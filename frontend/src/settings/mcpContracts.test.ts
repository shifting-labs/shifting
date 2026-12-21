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
import { describe, expect, it } from 'vitest';
import { mcpArguments, mcpAuthorizationUrl, mcpEnvironment, mcpLaneId, parseMcpLanes, parseMcpServers } from './mcpContracts';

describe('MCP bridge', () => {
  it('returns the public server configuration and omits credentials', () => {
    const row = { id: 'sample', name: 'Notes', transport: 'HTTP', target: 'https://example.com/mcp', args: [],
      auth: 'BEARER', clientId: null, callbackPort: null, hasEnvironment: false, hasToken: true, hasClientSecret: false, allRepositories: false, workspaceIds: ['repo'] };
    expect(parseMcpServers([{ ...row, token: 'private', refreshToken: 'private', clientSecret: 'private', environment: { KEY: 'private' } }])).toEqual([row]);
    expect(() => parseMcpServers([{ ...row, allRepositories: 'true' }])).toThrow();
  });
  it('reads each account\'s answers and rejects a lane that could leave its path', () => {
    const lane = { laneId: 'claude-account-work', label: 'Claude · Work', agent: 'CLAUDE', unavailable: null,
      servers: [{ serverId: 'docs', state: 'FAILED', detail: 'Connection refused', tools: [] }] };
    expect(parseMcpLanes([lane])).toEqual([lane]);
    expect(() => parseMcpLanes([{ ...lane, servers: [{ ...lane.servers[0], state: 'MAYBE' }] }])).toThrow();
    for (const laneId of ['../settings', 'Claude', 'claude/x', '']) expect(() => mcpLaneId(laneId)).toThrow();
  });
  it('reads one argument per line without blank lines', () => {
    expect(mcpArguments('--catalog\n hive \n\n')).toEqual(['--catalog', 'hive']);
    expect(mcpArguments('')).toEqual([]);
  });
  it('reads environment variables as NAME=value lines', () => {
    expect(mcpEnvironment('DB_USER=analyst\n\n DB_PASSWORD=a=b \n')).toEqual({ DB_USER: 'analyst', DB_PASSWORD: 'a=b' });
    expect(() => mcpEnvironment('DB PASSWORD=x')).toThrow();
    expect(() => mcpEnvironment('=x')).toThrow();
  });
  it('opens only HTTPS or a loopback sign-in URL in the external browser', () => {
    for (const authorizationUrl of ['https://login.example.com/start', 'http://[::1]:4321/oauth']) {
      expect(mcpAuthorizationUrl({ authorizationUrl })).toBe(authorizationUrl);
    }
    for (const authorizationUrl of ['file:///tmp/auth', 'http://example.com/login', 'https://name:secret@example.com/']) {
      expect(() => mcpAuthorizationUrl({ authorizationUrl })).toThrow();
    }
  });
});
