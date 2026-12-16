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

import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { NO_AGENT_CAPABILITIES } from './capabilities';
import { LaunchFields, launchDefaults, launchReady } from './StartDevelopmentDialog';
import { developmentDefaults, laneDefaults, modelEffort } from '../settings/model';
import type { AgentModelSettingDto, ModelProviderDto } from '../types';

function provider(id: string, readiness: ModelProviderDto['readiness'], efforts: string[] = [], selectedEffort = ''): ModelProviderDto {
  return {
    id,
    label: id === 'claude' ? 'Claude' : 'Codex',
    readiness,
    version: null,
    diagnostic: '',
    capabilities: NO_AGENT_CAPABILITIES,
    models: [
      { id: `${id}-model`, name: 'GPT-5.6-Sol', description: '', efforts, defaultEffort: efforts[0] ?? null },
      { id: `${id}-mini`, name: 'GPT-5.6-Mini', description: '', efforts: efforts.slice(0, 1), defaultEffort: efforts[0] ?? null },
    ],
    selectedModel: `${id}-model`,
    selectedEffort,
  };
}

describe('start development dialog', () => {
  it.each([false, true])('uses the resolved Development model and effort regardless of readiness (workspace override: %s)', explicit => {
    const development: AgentModelSettingDto = { type: 'DEVELOPMENT', explicit, configId: 'claude', label: 'Claude',
      model: 'claude-mini', modelLabel: 'Opus', effort: 'max' };
    const agents: AgentModelSettingDto[] = [{ ...development, type: 'REVIEW', configId: 'codex', model: 'codex-model', effort: 'high' }, development];
    for (const readiness of ['READY', 'AUTHENTICATION_REQUIRED', 'TEMPORARILY_UNAVAILABLE', 'CLI_MISSING'] as const) {
      expect(developmentDefaults({ agents, providers: [provider('claude', readiness), provider('codex', 'READY')] }))
        .toEqual({ laneId: 'claude', model: 'claude-mini', effort: 'max' });
    }
    expect(developmentDefaults({ agents, providers: [provider('codex', 'READY')] }))
      .toEqual({ laneId: 'claude', model: 'claude-mini', effort: 'max' });
    expect(developmentDefaults({ agents: [], providers: [provider('claude', 'AUTHENTICATION_REQUIRED'), provider('codex', 'READY')] }).laneId).toBe('codex');
  });

  it('restores only runnable workspace choices and replaces an effort the model no longer offers', () => {
    const codex = provider('codex', 'READY');
    const claude = { ...provider('claude', 'READY', ['medium']), workspaceId: 'ws1' };
    const catalog = { agents: [], apiKeys: [], keyProviders: [], providers: [codex, claude] };
    const saved = { laneId: 'claude', model: 'claude-mini', effort: 'high' };
    expect(launchDefaults(catalog, 'ws1', saved)).toEqual({ ...saved, effort: 'medium' });
    expect(launchDefaults(catalog, 'ws1', { ...saved, serviceTier: 'removed' }).serviceTier).toBeUndefined();
    const defaults = developmentDefaults(catalog);
    expect(launchDefaults(catalog, 'ws2', saved)).toEqual(defaults);
    expect(launchDefaults(catalog, 'ws1', { ...saved, model: 'removed' })).toEqual(defaults);
    const restricted = { ...claude, capabilities: { ...claude.capabilities, permissionPolicies: [] } };
    for (const unavailable of [restricted, { ...claude, readiness: 'CLI_MISSING' as const }]) {
      expect(launchDefaults({ ...catalog, providers: [codex, unavailable] }, 'ws1', saved)).toEqual(defaults);
    }
  });

  it('seeds the lane\u2019s own model and effort, and keeps an effort only a model still offers', () => {
    expect(laneDefaults([provider('codex', 'READY', ['medium', 'high'], 'high')], 'codex')).toEqual({ model: 'codex-model', effort: 'high' });
    expect(laneDefaults([provider('codex', 'READY', ['medium', 'high'], 'ultra')], 'codex').effort).toBe('medium');
    expect(laneDefaults([provider('codex', 'READY')], 'codex')).toEqual({ model: 'codex-model', effort: '' });
    expect(laneDefaults([], 'codex')).toEqual({ model: '', effort: '' });

    const mini = provider('codex', 'READY', ['medium', 'high']).models[1];
    expect(modelEffort(mini, 'high')).toBe('medium');
    expect(modelEffort(mini, 'medium')).toBe('medium');
    expect(modelEffort(undefined, 'high')).toBe('');
  });

  it('confirms only once a runnable provider is chosen and says why the others are not', () => {
    const choice = (providers: ModelProviderDto[] | null, laneId: string, model = '', effort = '') => renderToStaticMarkup(
      <LaunchFields fieldClassName="sh-confirm-dialog__choice" providers={providers} laneId={laneId} model={model} effort={effort}
        onSelectLane={() => {}} onSelectModel={() => {}} onSelectEffort={() => {}} />);

    const ready = choice([provider('claude', 'CLI_MISSING'), provider('codex', 'READY', ['medium', 'high'])], 'codex', 'codex-model', 'high');
    expect(ready).toContain('<option value="claude" disabled="">Claude — Not installed</option>');
    expect(ready).toContain('<option value="codex" selected="">Codex</option>');
    expect(ready).toContain('<option value="codex-model" selected="">5.6 Sol</option>');
    expect(ready).toContain('<option value="high" selected="">High</option>');
    expect(launchReady([provider('codex', 'READY')], 'codex', 'codex-model')).toBe(true);

    expect(choice([provider('codex', 'READY')], 'codex', 'codex-model')).not.toContain('<span>Effort</span>');
    expect(launchReady(null, '', '')).toBe(false);
    expect(choice([], '')).toContain('No agent provider is available');
    expect(launchReady([provider('claude', 'AUTHENTICATION_REQUIRED'), provider('codex', 'READY')], 'claude', 'claude-model')).toBe(false);
  });
});
