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
import { afterEach, expect, it } from 'vitest';
import type { ModelProviderDto } from '../types';
import AgentSetup from './AgentSetup';

const provider = (id: string, label: string, readiness: ModelProviderDto['readiness'], diagnostic: string) =>
  ({ id, label, readiness, diagnostic, capabilities: {}, models: [], selectedModel: '', selectedEffort: '' }) as unknown as ModelProviderDto;

afterEach(() => { delete (globalThis as { window?: unknown }).window; });

it('leaves out why Codex can’t start while it’s still to download, and keeps other agents’ reasons', () => {
  (globalThis as { window?: unknown }).window = { bridge: {} };
  const html = renderToStaticMarkup(<AgentSetup checking={false} busy={false} onCheck={() => {}} onChange={() => {}} onError={() => {}} onBusy={() => {}} models={{
    agents: [], apiKeys: [], keyProviders: [], providers: [
      provider('codex', 'Codex', 'CLI_MISSING', 'Codex CLI is not available: Unable to start process: /Parts/Codex.bundle/Contents/Resources/codex/bin/codex'),
      provider('claude', 'Claude Code', 'AUTHENTICATION_REQUIRED', 'Claude sign-in required'),
    ] }} />);
  expect(html).not.toContain('Unable to start process');
  expect(html).toContain('Claude sign-in required');
});
