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
import { flag, object, oneOf, optionalText, text } from '../pulls/wireParse';
import type { AutomationLevel, ItemStartChoice, ItemStartOptions } from '../types';
import type { CloseRule, CompletionRule } from '../workitems/contracts';
import { AUTOMATION_LEVELS } from './contracts';

type SourcePreferences = {
  commentOnPublish: boolean;
  commentOnClose: boolean;
  close: CloseRule['mode'] | 'OFF';
  includeUnmerged: boolean;
};

export type PreferredAgent = Pick<ItemStartChoice, 'laneId' | 'model' | 'effort'> & { serviceTier?: string | null };
type DirectStart = PreferredAgent & Pick<ItemStartChoice, 'workspaceId' | 'automation'>;
type Preferences = {
  agent: PreferredAgent;
  level: AutomationLevel;
  JIRA?: SourcePreferences;
  ISSUE?: SourcePreferences;
  WORK?: CompletionRule;
};

export const taskStartKey = (workspaceId: string) => `shifting.itemStart.${workspaceId}`;

function readSource(value: unknown): SourcePreferences | undefined {
  if (value === undefined) return undefined;
  const source = object(value);
  return {
    commentOnPublish: flag(source.commentOnPublish),
    commentOnClose: flag(source.commentOnClose),
    close: oneOf(source.close, ['OFF', 'ASK', 'AUTO'] as const, 'close mode'),
    includeUnmerged: flag(source.includeUnmerged),
  };
}

export function lastTaskStart(workspaceId: string): Preferences | undefined {
  try {
    const raw = window.localStorage.getItem(taskStartKey(workspaceId));
    if (raw === null) return undefined;
    const value = object(JSON.parse(raw));
    const agent = object(value.agent);
    return {
      agent: {
        laneId: text(agent.laneId), model: text(agent.model), effort: optionalText(agent.effort, 'effort'),
        serviceTier: optionalText(agent.serviceTier, 'service tier'),
      },
      level: oneOf(value.level, AUTOMATION_LEVELS, 'automation'),
      JIRA: readSource(value.JIRA),
      ISSUE: readSource(value.ISSUE),
      WORK: value.WORK === undefined ? undefined : oneOf(value.WORK, ['MERGED_DELIVERY', 'ACCEPTED_RESULT'] as const, 'completion'),
    };
  }
  catch { return undefined; }
}

/** Only a successful start establishes a preference. Keep identities, revisions and Jira workflow statuses on their own items. */
export function rememberTaskStart(choice: DirectStart | ItemStartChoice) {
  const { workspaceId, laneId, model, effort, automation } = choice;
  const serviceTier = 'serviceTier' in choice ? choice.serviceTier : undefined;
  const next: Preferences = { ...lastTaskStart(workspaceId), agent: { laneId, model, effort, serviceTier }, level: automation.level };
  if ('itemSettings' in choice) {
    const { updates, closeRule, completionRule } = choice.itemSettings;
    if (choice.kind === 'WORK') next.WORK = completionRule;
    else if (updates) {
      next[choice.kind] = { ...updates, close: closeRule?.mode ?? 'OFF', includeUnmerged: closeRule?.includeUnmerged ?? false };
    }
  }
  try { window.localStorage.setItem(taskStartKey(workspaceId), JSON.stringify(next)); }
  catch { /* A full or disabled store must not turn an accepted start into a retry. */ }
}

export function itemStartDefaults(workspaceId: string, source: ItemStartOptions, automation: ItemStartChoice['automation']) {
  const saved = workspaceId ? lastTaskStart(workspaceId) : undefined;
  const updates = source.kind === 'WORK' ? undefined : saved?.[source.kind];
  const level = saved?.level ?? automation.level;
  // An existing rule may name a particular Jira status or require a summary. A new item has neither.
  const rule: CloseRule | null = source.closeRule ?? (updates && updates.close !== 'OFF'
    ? { mode: updates.close, includeUnmerged: updates.includeUnmerged, status: null, comment: false } : null);
  return {
    agent: saved?.agent,
    automation: { ...automation, level: level === 'COMMIT' ? 'DRAFT_PR' as const : level },
    completion: source.kind === 'WORK' && source.revision === 0 ? saved?.WORK ?? source.completionRule : source.completionRule,
    publish: updates?.commentOnPublish ?? (source.kind === 'JIRA'),
    closed: updates?.commentOnClose ?? false,
    rule,
  };
}
