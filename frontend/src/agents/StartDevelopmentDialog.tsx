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
import { useEffect, useState } from 'react';
import { developmentDefaults, displayModelName, effortLabel, laneDefaults, laneLabel, laneModels, modelEffort, providerAvailable, providerStatusLabel } from '../settings/model';
import type { TaskLaunch } from './AgentTasksView';
import type { ModelProviderDto, ModelSettingsDto } from '../types';
import type { PreferredAgent } from './taskStartPreferences';

export function itemStartProviders(providers: ModelProviderDto[], workspaceId: string) {
  return providers.filter(provider => provider.capabilities.permissionPolicies.includes('AUTO')
    && (provider.workspaceId == null || provider.workspaceId === workspaceId));
}

/** A provider can lose access to the workspace or change its catalog between starts. */
export function launchDefaults(settings: ModelSettingsDto, workspaceId: string, preferred?: PreferredAgent): PreferredAgent {
  if (!preferred || !launchReady(itemStartProviders(settings.providers, workspaceId), preferred.laneId, preferred.model)) {
    return developmentDefaults(settings);
  }
  const model = laneModels(settings.providers, preferred.laneId).find(option => option.id === preferred.model);
  const serviceTier = model?.serviceTiers?.find(tier => tier.id === preferred.serviceTier && tier.name.toLowerCase() === 'fast')?.id;
  return { ...preferred, effort: preferred.effort === null ? null : modelEffort(model, preferred.effort) || null, serviceTier };
}

/** Other launchers use Development settings directly. Item starts may have a more recent workspace choice. */
export function useLaunchChoice(workspaceId: string, preferred?: PreferredAgent) {
  const [catalog, setCatalog] = useState<{ workspaceId: string; providers: ModelProviderDto[] } | null>(null);
  const providers = catalog?.workspaceId === workspaceId ? catalog.providers : null;
  const [laneId, setLaneId] = useState('');
  const [model, setModel] = useState('');
  const [effort, setEffort] = useState('');

  useEffect(() => {
    if (!workspaceId) return;
    setCatalog(null);
    let active = true;
    void window.bridge.getModelSettings(workspaceId)
      .then(settings => {
        if (!active) return;
        const initial = launchDefaults(settings, workspaceId, preferred);
        setCatalog({ workspaceId, providers: settings.providers });
        setLaneId(initial.laneId);
        setModel(initial.model);
        setEffort(initial.effort ?? '');
      })
      // An unreadable catalog offers nothing to choose, which the empty list already says.
      .catch(() => { if (active) setCatalog({ workspaceId, providers: [] }); });
    return () => { active = false; };
  }, [workspaceId, preferred]);

  return {
    providers,
    laneId,
    model,
    effort,
    onSelectLane: (lane: string) => {
      const defaults = laneDefaults(providers ?? [], lane);
      setLaneId(lane);
      setModel(defaults.model);
      setEffort(defaults.effort);
    },
    onSelectModel: (next: string) => {
      setModel(next);
      setEffort(current => modelEffort(laneModels(providers, laneId).find(option => option.id === next), current));
    },
    onSelectEffort: setEffort,
    launch: { laneId, model, effort: effort === '' ? null : effort } satisfies TaskLaunch,
  };
}

/** A choice can start only on a provider that is set up, with a model it offers. */
export function launchReady(providers: ModelProviderDto[] | null, laneId: string, model: string): boolean {
  return providers?.some(provider => provider.id === laneId && providerAvailable(provider.readiness)) === true
    && laneModels(providers, laneId).some(option => option.id === model);
}

type LaunchFieldsProps = {
  providers: ModelProviderDto[] | null;
  laneId: string;
  model: string;
  effort: string;
  onSelectLane: (laneId: string) => void;
  onSelectModel: (model: string) => void;
  onSelectEffort: (effort: string) => void;
};

/** Provider, model and effort selects; a provider that is not set up stays listed, disabled, with its status. */
export function LaunchFields({ providers, laneId, model, effort, onSelectLane, onSelectModel, onSelectEffort, fieldClassName }: LaunchFieldsProps & {
  fieldClassName: string;
}) {
  const models = laneModels(providers, laneId);
  const efforts = models.find(option => option.id === model)?.efforts ?? [];
  return <>
    {providers === null && <p>Loading providers…</p>}
    {providers !== null && providers.length === 0 && (
      <p role="alert">No agent provider is available. Check them in Workspace settings.</p>
    )}
    {providers !== null && providers.length > 0 && (
      <label className={fieldClassName}>
        <span>Agent provider</span>
        <select value={laneId} onChange={event => onSelectLane(event.target.value)}>
          {!providers.some(provider => provider.id === laneId) && <option value={laneId} disabled>Choose an agent</option>}
          {providers.map(provider => {
            const available = providerAvailable(provider.readiness);
            return (
              <option key={provider.id} value={provider.id} disabled={!available}>
                {provider.label || laneLabel(provider.id)}
                {available ? '' : ` — ${providerStatusLabel(provider.readiness, false).label}`}
              </option>
            );
          })}
        </select>
      </label>
    )}
    {models.length > 0 && (
      <label className={fieldClassName}>
        <span>Model</span>
        <select value={model} onChange={event => onSelectModel(event.target.value)}>
          {!models.some(option => option.id === model) && <option value={model} disabled>Choose a model</option>}
          {models.map(option => <option key={option.id} value={option.id}>{displayModelName(option.name)}</option>)}
        </select>
      </label>
    )}
    {efforts.length > 0 && (
      <label className={fieldClassName}>
        <span>Effort</span>
        <select value={effort} onChange={event => onSelectEffort(event.target.value)}>
          {effort === '' && <option value="">Default</option>}
          {efforts.map(option => <option key={option} value={option}>{effortLabel(option)}</option>)}
        </select>
      </label>
    )}
  </>;
}
