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
import { Plus } from 'lucide-react';
import type { ModelOptionDto, ModelProviderDto } from '../types';
import { ModelPicker } from './ModelPicker';
import { ProviderPicker } from './ProviderPicker';

/** Adds a picture to a message; its title says why when the model takes none. */
export function AttachButton({ title, enabled, onAttach }: { title: string; enabled: boolean; onAttach?: () => void }) {
  return <button type="button" className="agt-compose__chip is-icon agt-attach" aria-label="Attach an image" title={title} disabled={!enabled || onAttach === undefined}
    onClick={onAttach}><Plus size={16} aria-hidden="true" /></button>;
}

/** What an agent runs on: its provider, then its model and effort. */
export default function ComposerModelControls({ models, model, effort, serviceTier, provider = '', providers, laneId, onSelectProvider, onOpenSettings, onSelectModel, disabled, modelLabel }: {
  models: ModelOptionDto[];
  model: string | null;
  effort?: string | null;
  serviceTier?: string | null;
  provider?: string;
  providers?: ModelProviderDto[];
  laneId?: string;
  onSelectProvider?: (laneId: string) => void;
  onOpenSettings?: (laneId: string) => void;
  onSelectModel?: (model: string, effort: string | null, serviceTier: string | null) => void;
  disabled: boolean;
  modelLabel: string;
}) {
  return <>
    {providers !== undefined && laneId !== undefined && onSelectProvider !== undefined && <ProviderPicker
      providers={providers} selectedId={laneId} onSelect={onSelectProvider} onOpenSettings={onOpenSettings} disabled={disabled} />}
    <ModelPicker ariaLabel={modelLabel} disabled={models.length === 0 || disabled || onSelectModel === undefined}
      models={models} provider={provider} selectedModel={model ?? ''} selectedEffort={effort ?? undefined} selectedServiceTier={serviceTier}
      onSelect={onSelectModel ?? (() => {})} />
  </>;
}
