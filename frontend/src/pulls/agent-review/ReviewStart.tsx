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
import { Button } from '@shifting/ui/slate';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { RotateCcw, Search } from 'lucide-react';
import { AgentSetupNotice, usableAgentProviders, useAgentAvailability } from '../../agents/availability';
import { ModelPicker } from '../../agents/ModelPicker';
import { ProviderPicker } from '../../agents/ProviderPicker';
import { errorMessage } from '../../errorMessage';
import { laneDefaults } from '../../settings/model';
import type { ModelProviderDto, PullRequestDetailDto } from '../../types';
import type { AgentReviewDto, ReviewModelSelection } from './contracts';
import { Tile } from './parts';
import { recordReviewAttentionAction } from './useFindingActions';

export default function ReviewStart({ workspaceId, detail, commits, commitPicker, scope, onReviewChange }: {
  workspaceId: string;
  detail: PullRequestDetailDto;
  commits?: string[];
  commitPicker: ReactNode;
  scope: ReactNode;
  onReviewChange: (review: AgentReviewDto) => void;
}) {
  const globalAvailability = useAgentAvailability();
  const workspaceAvailability = useAgentAvailability(workspaceId);
  const [catalog, setCatalog] = useState<{ providers: ModelProviderDto[]; defaults: ReviewModelSelection | null } | null>(null);
  const [override, setOverride] = useState<ReviewModelSelection | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [reload, setReload] = useState(0);
  const [starting, setStarting] = useState(false);
  const submitting = useRef(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  useEffect(() => {
    let live = true;
    setError(null);
    void Promise.all([
      globalAvailability.settings ?? window.bridge.getModelSettings(),
      workspaceAvailability.settings ?? window.bridge.getModelSettings(workspaceId),
    ])
      .then(([global, workspace]) => {
        if (!live) return;
        const review = global.agents.find(agent => agent.type === 'REVIEW');
        setCatalog({
          providers: usableAgentProviders(workspace, workspaceId).filter(provider => provider.capabilities.permissionPolicies.includes('AUTO')),
          defaults: review === undefined ? null : { laneId: review.configId, model: review.model, effort: review.effort || null, serviceTier: null },
        });
      })
      .catch(failure => { if (live) setError(errorMessage(failure)); });
    return () => { live = false; };
  }, [workspaceId, reload, globalAvailability.settings, workspaceAvailability.settings]);
  const selected = override ?? catalog?.defaults ?? null;
  const providers = catalog?.providers ?? [];
  const provider = providers.find(item => item.id === selected?.laneId);
  const ready = provider?.models.some(model => model.id === selected?.model) === true;
  const start = async () => {
    if (!ready || selected === null || submitting.current) return;
    submitting.current = true;
    setStarting(true);
    setError(null);
    try {
      const review = await window.bridge.startAgentReview(workspaceId, detail.repo, detail.number, commits, selected);
      recordReviewAttentionAction(review, 'prompt');
      if (mounted.current) onReviewChange(review);
    }
    catch (failure) { if (mounted.current) setError(errorMessage(failure)); }
    finally {
      submitting.current = false;
      if (mounted.current) setStarting(false);
    }
  };
  return <>
    <div className="sm-row is-start">
      <Tile tone="neutral" size="lg"><Search size={15} strokeWidth={1.5} aria-hidden="true" /></Tile>
      <div className="sm-start__txt">
        <div className="sm-start__name"><span>Review</span><span className="sm-muted sm-small">{scope}</span></div>
        {catalog === null ? <span className="sm-muted sm-small" role="status">{error === null ? 'Loading review settings…' : 'Review settings could not be loaded.'}</span>
          : <div className="sm-start__ctl" role="group" aria-label="Review configuration" title={override === null ? 'Using global review settings' : 'For this review only'}>
            {commitPicker}
            <ProviderPicker providers={providers} selectedId={selected?.laneId ?? ''} disabled={starting || providers.length === 0}
              onSelect={laneId => {
                const defaults = laneDefaults(providers, laneId);
                setOverride({ laneId, model: defaults.model, effort: defaults.effort || null, serviceTier: null });
              }} />
            <ModelPicker models={provider?.models ?? []} provider={provider?.label} selectedModel={selected?.model ?? ''}
              selectedEffort={selected?.effort ?? undefined} selectedServiceTier={selected?.serviceTier} ariaLabel="Review model and effort"
              disabled={starting || provider === undefined} onSelect={(model, effort, serviceTier) => {
                if (selected !== null) setOverride({ ...selected, model, effort, serviceTier });
              }} />
            {override !== null && <button type="button" className="sm-ib" disabled={starting} onClick={() => setOverride(null)}
              aria-label="Use global review settings" title="Use global review settings">
              <RotateCcw size={14} strokeWidth={1.5} aria-hidden="true" />
            </button>}
          </div>}
      </div>
      <Button variant="outline" size="sm" type="button" className="sm-btn is-lg" disabled={!ready || starting} onClick={() => { void start(); }}>
        {starting ? 'Starting…' : 'Start review'}
      </Button>
    </div>
    {(error !== null || (catalog !== null && !ready)) && <div className="sm-rows__more">
      {catalog !== null && !ready && (providers.length === 0 ? <AgentSetupNotice workspaceId={workspaceId} />
        : <span className="sm-muted sm-small">Choose an available provider and model to start this review.</span>)}
      {error !== null && <div className="sm-error" role="alert">{error}
        {catalog === null && <> <button type="button" className="sm-tl" onClick={() => setReload(value => value + 1)}>Retry</button></>}
      </div>}
    </div>}
  </>;
}
