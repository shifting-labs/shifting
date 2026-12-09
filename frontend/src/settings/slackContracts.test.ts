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
import { parseSlackView, slackGroups } from './slackContracts';

describe('parseSlackView', () => {
  it('reads a signed-out view and a known profile', () => {
    expect(parseSlackView({ serverId: null, laneId: 'claude', laneLabel: 'Claude', claude: true, profile: null, groups: [] }))
      .toEqual({ serverId: null, laneId: 'claude', laneLabel: 'Claude', claude: true, profile: null, groups: [] });
    expect(parseSlackView({ serverId: 'slack-1', laneId: 'claude-account-work', laneLabel: 'Claude · Work', claude: true,
      profile: { userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' }, groups: ['@platform-team'] }).profile)
      .toEqual({ userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' });
  });

  it('refuses what the backend would never send', () => {
    expect(() => parseSlackView({ serverId: '../x', laneId: 'claude', laneLabel: 'Claude', claude: true, profile: null, groups: [] })).toThrow();
    expect(() => parseSlackView({ serverId: null, laneId: 'claude', laneLabel: 'Claude', claude: 'yes', profile: null, groups: [] })).toThrow();
  });
});

describe('slackGroups', () => {
  it('passes handles through and caps their number', () => {
    expect(slackGroups(['@platform-team', 'release-crew'])).toEqual(['@platform-team', 'release-crew']);
    expect(() => slackGroups(Array.from({ length: 21 }, (_, index) => `@g${index}`))).toThrow('at most 20');
    expect(() => slackGroups('@platform-team')).toThrow();
  });
});
