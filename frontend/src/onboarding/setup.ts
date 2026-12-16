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
import type { ModelProviderDto, SetupStep } from '../types';
import { providerRemedy } from '../settings/model';

export const SETUP_CHANGED = 'shifting:setup-changed';
export const OPEN_SETUP = 'shifting:open-setup';
export const SETUP_STEPS: { id: Exclude<SetupStep, 'COMPLETE'>; label: string; title: string; description?: string }[] = [
  { id: 'APPEARANCE', label: 'Appearance', title: 'Choose your appearance', description: 'You can change these choices in Settings.' },
  { id: 'GITHUB', label: 'Code hosting', title: 'Connect GitHub or GitLab' },
  { id: 'AGENT', label: 'Connect an agent', title: 'Connect an agent', description: 'Use an installed CLI or add an API key.' },
  { id: 'DEFAULTS', label: 'Default agent', title: 'Choose a default model' },
  { id: 'AUTOMATION', label: 'Automation', title: 'Task automation', description: 'Automation applies to new tasks and uses your model allowance.' },
  { id: 'FEATURES', label: 'Assistant', title: 'Assistant permissions', description: 'Each message uses your default Development agent.' },
];

/** Version diagnostics carry the release's configured minimum; do not maintain another version here. */
export function setupCommand(provider: ModelProviderDto): string | null {
  if (provider.readiness === 'UNSUPPORTED') {
    return provider.diagnostic.match(/npm install --global @openai\/codex@[\w.+-]+/)?.[0]
      ?? (provider.diagnostic.includes('claude update') ? 'claude update' : null);
  }
  // The row's Install button runs this one.
  if (provider.id === 'antigravity' && provider.readiness === 'CLI_MISSING') return null;
  return providerRemedy(provider.readiness, provider.id).command;
}
