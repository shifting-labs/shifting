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
import { flushSync } from 'react-dom';
import { NO_AGENT_CAPABILITIES } from '../../../agents/capabilities';
import { AgentAvailabilityProvider } from '../../../agents/availability';
import { assert, button, runScenarios, settle, until } from '../../../fixtures/harness';
import { createFixtureRoot } from '../../../fixtures/reactFixture';
import type { Bridge, ModelProviderDto, ModelSettingsDto } from '../../../types';
import { prDetail } from '../../fixtures/pullRequest';
import AgentReviewTab from '../AgentReviewTab';
import type { AgentReviewDto, ReviewModelSelection } from '../contracts';
import { runningReviewFixture } from './review';
import '../../../css/base.css';
import '../../../css/agents.css';
import '../../../css/agent-review.css';
import '../../../css/review-summary.css';

const PROVIDERS: ModelProviderDto[] = [
  { id: 'claude', label: 'Claude Code', readiness: 'READY', diagnostic: '', capabilities: NO_AGENT_CAPABILITIES,
    selectedModel: 'standard', selectedEffort: 'medium', models: [
      { id: 'standard', name: 'Standard', description: '', efforts: ['medium', 'high'], defaultEffort: 'medium' },
    ] },
  { id: 'codex', label: 'Codex', readiness: 'READY', diagnostic: '', capabilities: NO_AGENT_CAPABILITIES,
    selectedModel: 'base', selectedEffort: 'high', models: [
      { id: 'base', name: 'Base', description: '', efforts: ['high'], defaultEffort: 'high' },
      { id: 'advanced', name: 'Advanced', description: '', efforts: ['high', 'max'], defaultEffort: 'high',
        serviceTiers: [{ id: 'priority', name: 'Fast', description: 'Faster responses' }] },
    ] },
];
const GLOBAL_SELECTION: ReviewModelSelection = { laneId: 'claude', model: 'standard', effort: 'medium', serviceTier: null };

export async function run(): Promise<{ name: string; error?: string }[]> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  const errors: string[] = [];
  const onError = (event: ErrorEvent) => errors.push(event.message);
  window.addEventListener('error', onError);
  host.style.cssText = 'width: 620px; margin: 20px auto';
  const detail = prDetail({ repo: 'owner/repository', htmlUrl: 'https://github.com/owner/repository/pull/42' });
  const requests: Parameters<Bridge['startAgentReview']>[] = [];
  const received: AgentReviewDto[] = [];
  let providers = PROVIDERS;
  let finish: (review: AgentReviewDto) => void = () => {};
  let fail: (failure: Error) => void = () => {};
  const catalog = (workspaceId?: string): ModelSettingsDto => ({
    agents: [{ type: 'REVIEW', explicit: true, configId: workspaceId === undefined ? 'claude' : 'codex',
      label: workspaceId === undefined ? 'Claude Code' : 'Codex', model: workspaceId === undefined ? 'standard' : 'base',
      modelLabel: workspaceId === undefined ? 'Standard' : 'Base', effort: workspaceId === undefined ? 'medium' : 'high' }],
    providers, apiKeys: [], keyProviders: [],
  });
  const bridge = {
    getModelSettings: async (workspaceId?: string) => catalog(workspaceId),
    refreshModelSettings: async (_refresh, workspaceId) => catalog(workspaceId),
    fetchPrDiffCommits: async () => [],
    startAgentReview: (...args) => {
      requests.push(args);
      return new Promise<AgentReviewDto>((resolve, reject) => { finish = resolve; fail = reject; });
    },
  } satisfies Pick<Bridge, 'getModelSettings' | 'refreshModelSettings' | 'fetchPrDiffCommits' | 'startAgentReview'>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  const mount = async (withAvailability = false) => {
    const content = <AgentReviewTab workspaceId="workspace-1" detail={detail} review={null} viewer={null}
      onReviewChange={review => received.push(review)} onNavigateToChanges={() => {}} focusFindingId={null} />;
    flushSync(() => root.render(withAvailability ? <AgentAvailabilityProvider>{content}</AgentAvailabilityProvider> : content));
    try { await until(() => host.querySelector('[aria-label="Review model and effort"]') !== null, 'Load review configuration'); }
    catch { throw new Error(`Load review configuration: ${errors.join('; ')} ${host.textContent}`); }
  };
  const click = async (label: string) => {
    const target = button(label, host);
    assert(!target.disabled, `${label} must be enabled`);
    target.click(); await settle();
  };
  const provider = async (name: string) => {
    const trigger = host.querySelector<HTMLButtonElement>('[aria-label^="Provider:"]');
    assert(trigger !== null && !trigger.disabled, 'Provider selection is available');
    trigger.click(); await settle();
    const option = [...host.querySelectorAll<HTMLButtonElement>('.agt-provider-picker__row button')]
      .find(candidate => candidate.querySelector('span')?.textContent === name);
    assert(option !== undefined && !option.disabled, `${name} provider is available`);
    option.click(); await settle();
  };
  const menu = async (label: string) => {
    const target = [...host.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')]
      .find(candidate => candidate.querySelector('span')?.textContent === label);
    assert(target !== undefined && !target.disabled, `${label} menu is available`);
    target.click(); await settle();
  };
  const selection = (expected: ReviewModelSelection) => {
    const request = requests.at(-1);
    assert(request?.[0] === 'workspace-1' && request[1] === 'owner/repository' && request[2] === 42,
      'Start targets the displayed pull request');
    const actual = request[4];
    assert(actual?.laneId === expected.laneId && actual.model === expected.model
      && actual.effort === expected.effort && actual.serviceTier === expected.serviceTier,
    'Start carries the selected provider, model, effort, and service tier');
  };
  try {
    return await runScenarios([
      ['An untouched review uses global Review settings instead of repository defaults', async () => {
        await mount();
        assert(!host.textContent?.includes('Review configuration') && !host.textContent?.includes('Using global review settings')
          && !host.textContent?.includes('For this review only'), 'The configuration row has no heading or explanatory labels');
        assert(!host.textContent?.includes('No agent review yet') && !host.textContent?.includes('exact head into a managed worktree'),
          'The compact controls replace the empty introduction');
        assert(host.querySelector('[aria-label="Provider: Claude Code"]') !== null, 'Show the global review provider');
        host.style.width = '390px'; await settle();
        const form = host.querySelector('.sm-row.is-start')?.getBoundingClientRect();
        const pickers = [...host.querySelectorAll('.sm-start__ctl > .agt-picker')];
        assert(form !== undefined && pickers.length === 2 && pickers.every(picker => {
          const bounds = picker.getBoundingClientRect();
          return bounds.left >= form.left && bounds.right <= form.right;
        }), 'Provider and model controls wrap inside a narrow review pane');
        const pane = host.querySelector('.sm-center')?.getBoundingClientRect();
        for (const label of ['Provider: Claude Code', 'Review model and effort']) {
          await click(label);
          const popover = host.querySelector('.agt-picker__card')?.getBoundingClientRect();
          assert(pane !== undefined && popover !== undefined && popover.left >= pane.left && popover.right <= pane.right,
            `${label} menu must remain visible within a narrow review pane`);
          await click(label);
        }
        host.style.width = '620px'; await settle();
        await click('Start review');
        selection(GLOBAL_SELECTION);
        assert(button('Starting…', host).disabled, 'Starting is disabled while the request is pending');
        button('Starting…', host).click(); await settle();
        assert(requests.length === 1, 'A second click cannot start another review');
        const review = runningReviewFixture();
        finish(review); await settle();
        assert(received[0] === review, 'Adopt the started review');
      }],
      ['Provider, model, effort and fast mode apply to this review and survive a failed start', async () => {
        await mount();
        await provider('Codex');
        await click('Review model and effort');
        await menu('Model');
        await click('Advanced');
        await menu('Effort');
        await click('Max');
        await click('Review model and effort');
        await click('Fast mode');
        assert(button('Fast mode', host).getAttribute('aria-pressed') === 'true', 'Fast mode is selected');
        const custom = { laneId: 'codex', model: 'advanced', effort: 'max', serviceTier: 'priority' };
        await click('Start review');
        selection(custom);
        fail(new Error('Provider is temporarily unavailable')); await settle();
        assert(host.querySelector('[role="alert"]')?.textContent?.includes('Provider is temporarily unavailable'), 'Show the start failure');
        await click('Start review');
        selection(custom);
        assert(requests.length === 2, 'Retry sends one request with the retained configuration');
        finish(runningReviewFixture()); await settle();
      }],
      ['Reset restores global settings without changing saved defaults', async () => {
        await mount();
        await provider('Codex');
        const reset = button('Use global review settings', host);
        assert(reset.textContent?.trim() === '' && reset.querySelector('svg') !== null && reset.title === 'Use global review settings',
          'Reset uses an accessible icon button with a tooltip');
        await click('Use global review settings');
        assert(host.querySelector('[aria-label="Provider: Claude Code"]') !== null
          && host.querySelector('[aria-label="Use global review settings"]') === null, 'Reset returns to global settings and hides the reset icon');
        await click('Start review');
        selection(GLOBAL_SELECTION);
        finish(runningReviewFixture()); await settle();
        assert(catalog().agents[0].configId === 'claude' && catalog('workspace-1').agents[0].configId === 'codex',
          'The global and repository defaults stay unchanged');
      }],
      ['An unavailable global provider can be replaced before starting', async () => {
        providers = PROVIDERS.map(value => value.id === 'claude' ? { ...value, readiness: 'AUTHENTICATION_REQUIRED' }
          : { ...value, selectedEffort: '', models: [{ ...value.models[0], efforts: [], defaultEffort: null }] });
        await mount();
        assert(button('Start review', host).disabled, 'An unavailable default cannot start a review');
        await provider('Codex');
        await click('Start review');
        selection({ laneId: 'codex', model: 'base', effort: null, serviceTier: null });
        finish(runningReviewFixture()); await settle();
      }],
      ['A refreshed provider catalog unlocks the default without reopening the review', async () => {
        providers = PROVIDERS.map(value => value.id === 'claude' ? { ...value, readiness: 'AUTHENTICATION_REQUIRED' } : value);
        await mount(true);
        assert(button('Start review', host).disabled, 'The initial unavailable global default is blocked');
        providers = PROVIDERS;
        window.dispatchEvent(new Event('shifting:models-changed'));
        await until(() => !button('Start review', host).disabled, 'Refreshed readiness unlocks Start review');
        await click('Start review');
        selection(GLOBAL_SELECTION);
        finish(runningReviewFixture()); await settle();
      }],
    ], () => {
      flushSync(() => root.render(null));
      requests.length = 0;
      received.length = 0;
      providers = PROVIDERS;
      errors.length = 0;
      host.style.width = '620px';
    });
  }
  finally {
    window.removeEventListener('error', onError);
    dispose();
    Object.defineProperty(window, 'bridge', { configurable: true, value: previous });
  }
}
