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
import type { McpLaneDto, McpLaneState, SlackWorkspaceDto } from '../types';
import { codexAccountRow, slackAccountRow } from './SlackConnections';

const AGENT = { laneId: 'claude', label: 'Claude', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
const WORKSPACE: SlackWorkspaceDto = { serverId: 'slack-1', profile: null, groups: [], agent: AGENT, on: true, codex: false };
const PROFILE = { userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' };

function lane(state: McpLaneState, detail: string | null = null): McpLaneDto {
  return { laneId: 'claude', label: 'Claude', agent: 'CLAUDE', unavailable: null, servers: [{ serverId: 'slack-1', state, detail, tools: [] }] };
}

describe('codexAccountRow', () => {
  const codex: SlackWorkspaceDto = { ...WORKSPACE, serverId: 'codex-slack-1', codex: true, agent: { ...AGENT, laneId: 'codex', label: 'Codex', claude: false } };

  it('connects, then names who is signed in and offers only Remove', () => {
    expect(codexAccountRow(codex, true, undefined)).toMatchObject({ title: 'Connecting', tile: 'busy', actions: [] });
    expect(codexAccountRow({ ...codex, profile: PROFILE }, false, undefined)).toEqual({
      title: 'Signed in as Sam Rivera', sub: 'Platform Co · with Codex · Slack app in Codex', tile: 'slack', actions: ['Remove'], signedIn: true,
    });
  });

  it('says to connect Slack in the Codex app when the read failed', () => {
    expect(codexAccountRow(codex, false, 'Slack returned nothing'))
      .toMatchObject({ title: 'Slack is not connected in Codex', tile: 'warn', actions: ['Try again', 'Remove'] });
  });
});

describe('slackAccountRow', () => {
  it('offers a sign-in before the account ever signed in', () => {
    expect(slackAccountRow(WORKSPACE, lane('SIGN_IN_NEEDED'), false)).toEqual({
      title: 'Not signed in', sub: 'Sign in through Claude to get Slack messages that need you on Home.', tile: 'slack', actions: ['Sign in', 'Remove'], signedIn: false,
    });
  });

  it('reads an ended sign-in with a known profile as expired', () => {
    expect(slackAccountRow({ ...WORKSPACE, profile: PROFILE }, lane('SIGN_IN_NEEDED'), false))
      .toMatchObject({ title: 'Sign-in expired', sub: 'Sam Rivera · Platform Co', tile: 'warn', actions: ['Reconnect', 'Sign out'] });
  });

  it('names the agent the workspace uses', () => {
    expect(slackAccountRow({ ...WORKSPACE, profile: { userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' },
      agent: { ...AGENT, laneId: 'claude-account-work', label: 'Claude · Work', explicit: true } }, { ...lane('CONNECTED'), laneId: 'claude-account-work' }, false))
      .toMatchObject({ title: 'Signed in as Sam Rivera', sub: 'Platform Co · with Claude · Work' });
  });

  it('names who is signed in once the profile is read', () => {
    expect(slackAccountRow(WORKSPACE, lane('CONNECTED'), false)).toMatchObject({ title: 'Signed in', tile: 'busy', signedIn: true });
    expect(slackAccountRow({ ...WORKSPACE, profile: PROFILE }, lane('CONNECTED'), false))
      .toMatchObject({ title: 'Signed in as Sam Rivera', sub: 'Platform Co · with Claude', tile: 'slack', actions: ['Reconnect', 'Sign out'] });
  });

  it('waits, fails and checks in words', () => {
    expect(slackAccountRow(WORKSPACE, lane('WAITING'), false)).toMatchObject({ title: 'Waiting for the browser', actions: ['Cancel'] });
    expect(slackAccountRow(WORKSPACE, lane('FAILED', 'connection refused'), false)).toMatchObject({ sub: 'connection refused', actions: ['Try again'] });
    expect(slackAccountRow(WORKSPACE, lane('CONNECTED'), true)).toMatchObject({ title: 'Checking Slack', actions: [] });
    expect(slackAccountRow(WORKSPACE, undefined, false)).toMatchObject({ title: 'Checking Slack' });
  });

  it('asks for a Claude account before anything else', () => {
    expect(slackAccountRow({ ...WORKSPACE, agent: { ...AGENT, laneId: 'codex', label: 'Codex', claude: false } }, undefined, false))
      .toMatchObject({ title: 'Slack needs a Claude account', sub: "Codex can't sign in to Slack. Choose a Claude account below.", actions: ['Remove'] });
    expect(slackAccountRow(WORKSPACE, { ...lane('UNKNOWN'), unavailable: 'Claude is not signed in' }, false))
      .toMatchObject({ title: 'Claude is not ready', sub: 'Claude is not signed in' });
  });
});
