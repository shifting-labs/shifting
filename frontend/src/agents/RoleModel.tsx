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
import { providerAvailable } from '../settings/model';
import type { AgentModelType, ModelSettingsDto } from '../types';
import ComposerModelControls from './ComposerModelControls';

const LABELS: Record<AgentModelType, string> = {
  DEVELOPMENT: 'Model and effort for the Assistant and new tasks',
  REVIEW: 'Model and effort for reviews',
  BROWSER: 'Model and effort for web pages',
  MESSAGES: 'Model and effort for messages',
};

/** The model one kind of agent answers with, changed here as in Settings → Models, which keeps it. Draws nothing until it is read. */
export default function RoleModel({ type }: { type: AgentModelType }) {
  const [settings, setSettings] = useState<ModelSettingsDto | null>(null);
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    let live = true;
    void window.bridge.getModelSettings().then(next => { if (live) setSettings(next); }, () => {});
    return () => { live = false; };
  }, []);
  const agent = settings?.agents.find(each => each.type === type);
  if (settings === null || agent === undefined) return null;
  const providers = settings.providers.filter(provider => provider.workspaceId == null && (provider.id === agent.configId || providerAvailable(provider.readiness)));
  const models = providers.find(provider => provider.id === agent.configId)?.models ?? [];
  const choose = (configId: string, model: string, effort: string | null) => {
    setSaving(true);
    // A failed save leaves the model that is still used on the button.
    void window.bridge.setAgentModel(type, configId, model, effort).then(setSettings, () => {}).finally(() => setSaving(false));
  };
  return <ComposerModelControls models={models} model={agent.model} effort={agent.effort} providers={providers} laneId={agent.configId} disabled={saving} modelLabel={LABELS[type]}
    onSelectProvider={id => {
      const next = providers.find(provider => provider.id === id);
      const model = next?.models.find(each => each.id === next.selectedModel) ?? next?.models[0];
      if (model !== undefined) choose(id, model.id, model.defaultEffort ?? null);
    }}
    onSelectModel={(model, effort) => choose(agent.configId, model, effort)} />;
}
