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
import { flag, list, object, optionalText, text } from '../pulls/wireParse';
import type { SlackViewDto } from '../types';
import { mcpLaneId, mcpServerId } from './mcpContracts';

export function parseSlackView(value: unknown): SlackViewDto {
  const row = object(value, 'Slack');
  const profile = row.profile == null ? null : object(row.profile, 'Slack profile');
  return {
    serverId: row.serverId == null ? null : mcpServerId(row.serverId),
    laneId: mcpLaneId(row.laneId),
    laneLabel: text(row.laneLabel, 'account'),
    claude: flag(row.claude, 'Claude account'),
    profile: profile === null ? null : {
      userId: text(profile.userId, 'Slack user'),
      name: text(profile.name, 'Slack name'),
      workspace: optionalText(profile.workspace, 'Slack workspace') ?? '',
    },
    groups: list(row.groups, 'groups').map(group => text(group, 'group')),
  };
}

/** The group handles the renderer sends, checked before they reach the backend, which normalizes them. */
export function slackGroups(value: unknown): string[] {
  const groups = list(value, 'groups').map(group => text(group, 'group'));
  if (groups.length > 20) throw new Error('Add at most 20 groups');
  return groups;
}
